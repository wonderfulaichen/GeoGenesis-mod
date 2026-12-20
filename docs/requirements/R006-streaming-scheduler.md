---
编号: R006
状态: 📋 方案稿（设计，未编码）
建立: 2026-12-14
最后核实: 2026-12-17
---

# 流式运行层智能调度设计（借鉴 CPU 调度）

> **本文是什么**：2026-12-14 关于"能否借鉴 CPU 智能调度，把世界生成里可并行的阶段并行、可异构的分开执行"的设计稿。
> 只做设计，不改生产代码；所有阶段划分与依赖均依据当前代码，不凭印象。
>
> **已有实测**（同日）：`FullChainProbe` 25 chunks 冷启动 = 水文 28.1s、侵蚀 1.4s、采样 0.6s；
> 28.1s 里 27s 是"未占 CPU 的等待"；JFR 显示 tile 线程在算 `ContinentField.shellValue`，
> 主线程在等 region future。

---

## 一、现状：阶段与依赖（依据 `fillFromNoise` 实测）

```
ensureEngine
  → getChunkCells(chunk)
       ① sample          B 场逐格采样（地形链；JFR 最大单点 ContinentField.shellValue）
       ② extractFromTile 侵蚀 tile（ParticleTile：B 输入 + 液滴 kernel + 装配）
       ③ applyHydrologyValley
            a) calculateColumns  水文列计划（读 originalHeights = ①的侵蚀前高度）
            b) fillRiverDistance 逐格河距
            c) 写回 cell.height  读 cell.height（②侵蚀后）+ 列计划
  → 落块 fillTerrainColumn
  → CaveCarver.carve
```

**关键事实**：`HydrologyBlockCarvedColumn` 只含 `originalGroundY`（①）与自身 `erosion`；
③c 才读 ②的 `cell.height`。⇒ **③a/b 不依赖 ②，理论上可与 ② 并行**。

现状是串行：①→②→③a→③b→③c。若 ③a 提前/并行，可省 ② 的 1s 级时间；
但 28s 的水文冷启动若本身是等待，则并行不会缩短它。

## 二、待验证的争用假设

观察：水文段 28s、27s 未占 CPU；JFR 同时有 8 个 `B-P-tile` 线程在跑，且大量 park 在
`BInputBlockCache` 的 `ReentrantLock` 与 `LongObjectCache` 的 ThreadLocal 查询。

三个候选解释，必须用实验区分（不改生产）：

1. **缓存互等**：tile 的 B 输入缓存与水文的地形采样共享 `BaseWorldSampler`/`LongObjectCache`，
   一方持冷键、另一方等同一键。
2. **线程池互等（历史假设）**：水文 region 求解与 tile 构建共用有界池/`commonPool`，互相占满。⚠ 2026-12-17 起侵蚀平滑已禁用 `commonPool`，线程预算由 `ComputeBudget` 统一；此条仅作当时待验证假设保留。
3. **真实计算**：水文 region 求解确实需要 28s，JFR 的 27s 停顿是观测口径（本线程 CPU 只算主线程）。

**验证一**：只跑 `calculateColumns`（先 256 次 `sample` 得到 originalHeights），不建 tile；
若 <2s ⇒ 排除解释 3，争用成立。
**验证二**：同区域先建完 tile 再跑水文、与先水文再建 tile，对比总时间；
若顺序影响总时间 ⇒ 争用或池互等成立。
**验证三**：把水文求解与 tile 放到两个独立执行器各跑一次，对比。

> 结论未出前，本文只写"可并行性"与"调度接口"，不承诺收益。

## 二·一、S0 实测结论（2026-12-14）

**实验一（只跑 `calculateColumns`，不建 tile）**：25 chunks 中首个 23.4s、其余 6–8ms；
首 chunk `tilesBuilt=676`、后续 0。owner 范围 = 26×26、覆盖 1248wu。

**实验二（cell 窗口批量预取）**：整链 26.4s vs 26.2s，无收益，已回退（`deltaSha` 不变）。

**定性**：

- 23s ≠ 争用、≠ 水文公式；它 = **9 个相邻 region 的侵蚀 tile 并集**。
  单 region 窗口 `RADIUS=352` → 704wu ≈ 15×15；3×3 region 中心间隔 512wu、
  窗口重叠，并集 1248wu = **26×26 = 676 tiles**。`solveProduction` 只记 1.3s 是因为
  它只算管线，地形 tile 是在 provider 采样时被拉起的。
- `typedIncomingPorts` 对 8 邻逐个跑完整 pass1：端口来自骨架，骨架依赖整个 region
  的汇流 ⇒ **不能只算邻区边界带**（会改端口与跨区河道；该 3×3 合并是修"缝上断半截"
  的有意设计）。
- 因此不改水文效果时，只剩"降每 tile 成本"；改 region 窗口/精度会改结果，需正典图 A/B。
- JFR 缓存查询占 40% 采样，但窗口预取实测无收益 ⇒ 该比例不等于 CPU 时间，
  后续需要按线程 CPU 采样才能继续定位。

**对 S1 的影响**：水文与侵蚀并行只能省侵蚀的 ~1s（4%），不作为主方向。
**状态**：后续搁置，待再议。

## 二·二、按需路径的 B 缓存与“扩散式”评估（2026-12-14）

`gradlew runOnDemandBProbe -PprobeArgs="seed cx cz chunks threads"` 用生产 `exactP`
并发请求 8×8 chunks（4 线程）：

```
wallMs=5982 cpuMs=2046
B: requests=341056 hits=256956 evaluations=84100 hitRate=75.3% blockWaits=1
```

- `requests = hits + evaluations` ⇒ **每个唯一 B 格只算一次**，75.3% 是“重复请求命中率”，
  不是重复计算。**B 缓存已无浪费**。
- `blockWaits=1`、`tryLockNanos` 仅 4 次 ⇒ B 无锁争用。
- 因此**扩散式/相邻优先调度对 B 采样无收益**；对侵蚀液滴也不成立（同一坐标在不同
  tile 模拟域的行为不同，结果不可复用）。
- JFR `ExecutionSample`：`GrainTracker.erode`（346）> `ThreadLocal.getEntry`（218）
  > `V2ContinentLobe.valueAt`（178）> `GrainTracker.deposit`（114）。tile 内部 CPU
  热点是粒度记账，不是 B 采样。
- `ThreadPark`：调用线程与 `B-P-tile` 都在 `ForkJoinPool.managedBlock`（等 tile future），
  即 wall/CPU 差来自 future 等待链，不是采样争用。

> 结论：不实现“扩散式调度”。要继续降创建世界时间，只剩 GrainTracker 热路径或
> region 窗口/精度（会改水文结果）——均未做，等再议。

## 三、借鉴 CPU 调度：哪些是同一个东西

| CPU 概念 | 本项目的对应 | 现状 |
|---|---|---|
| 指令依赖 DAG | 阶段依赖图（①→②/③a→③c→落块） | 串行，无图 |
| 就绪队列 | 可执行的 tile/region 任务 | 有：`ProcessRuntime` 有界队列 + 背压 |
| 关键路径优先 | 先算"卡住落块"的水文/侵蚀 | 无优先级区分（prewarm 让出 demand 是雏形） |
| 异构执行单元 | 水文（长、含 IO/锁）、tile（中）、落块（短） | 同一池 |
| 超线程/乱序 | 不同 chunk 的同一阶段并行 | 由 MC 的 executor 并行，层内无序 |
| 缓存局部性 | B block 预填（已做：768² −10.7%） | 有 |
| 分支预测 | 预取下一 chunk 的 region/B | 预热曾尝试，因争用撤下 |

## 四、模块化接口（设计，未实现）

原则：**阶段判定在任务提交时做一次；热循环内不查调度器**。每个模块可单独 A/B、单独回退。

```text
Stage        枚举：SAMPLE / EROSION / HYDRO_PLAN / HYDRO_WRITE / PLACE / CARVE
StageNode    一个可执行单元：stage + 键（chunk/owner/region）+ 依赖键集合 + 估计成本
StageGraph   只读依赖图：ready(stage) / dependsOn(stage) / criticalPath()
Scheduler    就绪队列 + 优先级（关键路径优先）+ 并行度上限 + 背压；不实现物理
Executor    每异构类一个执行器（CPU 密 / 长任务 / 短落块），线程数与优先级独立
Observer     只读计时/队列深度，供调优，不参与决策
```

约束：

- 依赖图必须由**代码事实**生成（谁读谁的结果），不是手写阶段表；
- 调度只改变**执行顺序**，不改变任何阶段的计算与写入；
- 任一阶段可单独关闭调度（回退到串行），产出逐位不变；
- 不允许按"缓存是否命中"改变权威内容（既有铁律）。

## 五、分阶段落地

| 阶段 | 内容 | 产出/验收 |
|---|---|---|
| **S0** | 验证 §二 的三个实验 | 结论：28s 是争用还是计算 |
| **S1** | 水文列计划提前到侵蚀之前或并行（仅顺序调整） | 同 chunk 冷启动时间；`deltaSha` 与正典图不变 |
| **S2** | 独立执行器：水文长任务与 tile 分开；缓存/锁分区 | 冷启动、稳态、JFR park 计数 |
| **S3** | `StageGraph` + 关键路径优先级 + 自适应并行度 | 多 seed/区域；低端机 2/4 worker 不变差 |
| **S4** | chunk 级预取（下一 chunk 的 region/B），只在空闲/低优先级 | 赶路场景的 `[WGP]` 与帧时间 |

> 每一步都要求：产出逐位不变（`deltaSha=1cee464e…`）或经用户看图确认；不允许用"少算"换时间。

## 六、与既有约束的关系

- **不砍粒子模拟**：调度只改阶段的执行顺序/线程，不改侵蚀核、不改液滴数。
- **不换地形机制**：不改 B 场、水文公式、落块规则。
- **不靠硬件堆**：并行度上限与优先级是调度策略，不假设更多核；低端机必须不变差。
- **效果验收**：产物逐位不变优先；若某步必须改数值，先出 A/B 并由用户判定生产渲染图。

## 七、待确认

1. §二 三个实验的结论（争用 vs 计算）。
2. S1 的顺序调整是否允许（不改数值，只改调用顺序）。
3. S2 的异构执行器数量/线程数是否按现行 `ComputeBudget` 同口径：`processWorkers=max(2,min(4,cores/2-1))`，预览/水文预热最多 2。
4. S3 的优先级是否需要用户可配置，还是固定"关键路径优先"。
