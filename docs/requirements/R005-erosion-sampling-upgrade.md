---
编号: R005
状态: 📋 方案稿（讨论中，未编码）
建立: 2026-12-14
最后核实: 2026-12-14
---

# 侵蚀采样与加速升级设计（Phase 0/1）

> **本文是什么**：记录 2026-12-14 关于“侵蚀 kernel 如何真正降低计算量”的讨论结论与下一步设计口径。
> 本文是方案稿，不是现行规格；未改任何生产代码，也不改变当前 `deltaSha=1cee464e…`。
>
> **与权威文档的关系**：需求口径以
> [`audit/GeoGenesis-需求对齐基线-20261121.md`](../../audit/GeoGenesis-需求对齐基线-20261121.md)
> 为准；第二阶段地表过程见 [`R003`](stage2-surface-processes.md)。
> 与旧文档冲突时，本文只登记冲突与选项，不擅自覆盖。
>
> **用户已明确的边界**：
> - 不照搬参考项目；只借思路，做结构化、模块化整合。
> - 一步步升级架构，不做釜底抽薪式重写。
> - 不能减效果；重叠/混合会把边界细节抹平，**不作为方案**。
> - 不靠硬件条件优化；低端机也必须可玩。

---

## 〇、结论摘要

1. 当前 kernel 的主要成本不是“除法/装箱”这类常数因子，而是 **液滴数 × 步数 × 笔刷格数** 的固有工作量。
2. K1 实测：`zeroDelta` 只占笔刷循环 **0.03%**；brush 占 spawn **86–88%**；C 尺度占 brush **约 80%**；cascade 只有 6–7%。
3. K2 倒数化 A/B 是负结果：`deltaSha` 不变，但 kernel/brush 时间无可测下降；已撤回。
4. 继续降 CPU 不能靠 tile 变大、缓存或线程数；应把参考项目/图形学里的 **采样、加速、数据布局、形态生成** 思想拆成模块，接到现有 `ErosionEngine` 的接缝上。
5. 首选下一步不是改 kernel，而是 **Phase 0 贡献分布测量 + Phase 1 SpawnPolicy 契约**；先证明“少采样能保持效果”，再动实现。

---

## 一、当前事实（K1 插桩，2026-12-14）

### 1.1 实测口径

- 探针：`gradlew runTileStageProbe`（生产 `ParticleTile.build`，开启 `-Dgeogenesis.erosionDiag=true`）。
- 样本：seed=9139912035078620160，owner `44976,-4128` 起连续 4 个 tile。
- 数据为带诊断计时的 wall，**不是纯 CPU**；比例用于定位，不作为绝对性能承诺。

### 1.2 结果

| 指标 | tile1 | tile2 | tile3 | tile4 |
|---|---:|---:|---:|---:|
| kernel wall (ms) | 836 | 708 | 572 | 223 |
| brush wall (ms) | 669 | 599 | 484 | 179 |
| brush / spawn | 85% | 86% | 87% | 86% |
| C brush / brush | 80% | 80% | 80% | 79% |
| zeroDelta / brushLoops | 120/402872 | 103/416062 | 67/277184 | 1/106572 |
| brush cells | 35.5M | 36.6M | 24.4M | 9.3M |

### 1.3 解释

- `zeroDelta` 早退没有价值：比例约 **0.03%**。
- `div/mod` 下沉（`bz=bi/bufSize`、`bx=bi%bufSize` 移进 `locked != null`）已做，但墙钟在噪声内；它只是清理。
- K2 倒数化（1 次除法替代 4 次）A/B：`deltaSha` 不变，时间无下降；C2 很可能已做公共子表达式优化，已撤回。
- grain-off 上限：brush 669→283ms、kernel 836→452ms，但 `deltaSha` 变为 `93b5117a…`，说明粒度记账经风蚀影响高度，不能直接关闭。
- 因此：**精确优化已接近上限**；下一步必须从“采样/加速”降低总样本量或每样本成本，而不是继续抠常数。

---

## 二、可借鉴思想矩阵

> 只借机制/公式/量级/数据结构；不复制代码。参考项目路径见 [`参考/INDEX.md`](../../参考/INDEX.md)。

| 来源 | 可借思想 | 接到当前链的哪里 | 不能照搬的原因 |
|---|---|---|---|
| **图形学 / path tracing** | 重要性采样、分层/蓝噪声、俄罗斯轮盘、control variate、自适应采样、层次加速 | `SpawnPolicy` / `TransportPolicy` / `BrushPolicy` | 图形学是随机采样估计图像；地形要求确定性、无缝、可复现，必须把随机性换成世界坐标 hash/低差异序列 |
| **图形学流体（PIC/FLIP）** | 粒子沉积到网格、网格输运、再把速度/质量插回粒子 | `BrushPolicy` / `TransportPolicy` | 会改侵蚀模型；只能作为远期 A/B，不是第一步 |
| **SoilMachine** | 粒子预算、土层库存、水力/风力搬运的组织方式 | `MaterialPolicy`（GrainTracker） | 它的数值/尺度针对自己的地形；不能整套替换 |
| **geotransport** | 连续速度场 + 流线积分、中心差分 | `TransportPolicy` 或 control variate 的粗层 | 明确不解决洼地；无水面求解；不能当完整侵蚀方案 |
| **Meandering-rivers** | 曲率驱动的中心线迁移、截弯 | 河道形态模块，不是山坡侵蚀核 | 有限时序模拟，不能直接接入无限世界 |
| **FreeTerraForged** | 河网拓扑先行、细胞网络 | `SpawnPolicy` 的“哪里值得高密度采样”先验 | 不求解水面；不能照搬细胞网络 |

### 2.1 四种最相关的图形学工具

1. **重要性采样**：按贡献概率采样，样本带权重；期望不变，方差取决于权重分布。
2. **分层/低差异采样**：同样样本数下方差更低，避免团簇/空洞；适合 1wu 撒点。
3. **Control variate**：用便宜、确定性的粗模型做基线，粒子只估计修正量；比单纯少撒点更稳。
4. **自适应采样/层次加速**：先粗后细，只在高方差/高曲率区加密；对应多分辨率侵蚀，不是全局降采样。

---

## 三、架构接缝（模块化，不重写）

原则：**策略在 tile/区域级选一次，热循环内仍是直接调用**；默认走当前路径；每个模块可单独 A/B、单独回退。

| 模块 | 当前锚点 | 职责 | 默认实现 | 升级候选 |
|---|---|---|---|---|
| `SpawnPolicy` | `ErosionEngine` 撒点循环（`hash(gx*131+7,gz*131+11)`） | 决定某世界单元是否撒、撒几个、权重 | `HashUniformSpawnPolicy`（当前） | 重要性 + 分层 + 自适应 |
| `TransportPolicy` | `simulateDrop` | 液滴方向/速度/寿命/终止 | 当前 SH 随机游走 | 流线、惯性、control variate |
| `BrushPolicy` | `buildBrush` + 笔刷循环 | 单步侵蚀/沉积 footprint | 当前圆盘笔刷 | 多分辨率、可分离近似、自适应核 |
| `MaterialPolicy` | `GrainTracker` | 粒度/材料记账 | 当前 4 类全量 | 粒子预算、LOD 记账、近似 |
| `DomainPolicy` | 48wu tile + halo 40 | 区域分解、跨边界 | 当前 tile | 区域模拟 + ghost particle（无混合） |
| `Acceleration` | B/hardness/regolith/水文场 | 粗场、缓存、空间索引 | 当前缓存 | 层次网格、稀疏采样、control variate |

> **禁止**：把模块做成每滴一次虚调用；不要在热循环里引入策略分支。策略对象在 tile 构建前选定，内部用 final/直接调用。

---

## 四、Phase 0：贡献分布测量口径

目标：在改采样前，先回答“少采样是否可行、能少多少、会不会产生可见噪声”。

### 4.1 每滴贡献

对每个液滴（按尺度 C/M/F/XS 分开）累计：

- `dropBrushAbs = Σ |weigh|`（笔刷实际施加量绝对值和）；
- `dropBrushNet = Σ weigh`（带符号净侵蚀/沉积）；
- `dropSteps`、`dropBrushCells`；
- 出生点上下文：坡度、降水、硬度、regolith 厚度、海陆、地形类型；
- 终止原因（边界/方向/速度/END/STALL）。

派生指标：

- **贡献集中度**：Gini、top-1%/5%/10% 液滴贡献占比；
- **有效样本量** `ESS = (Σw)² / Σw²`（用于重要性采样权重设计）；
- **分层贡献**：按坡度/降水/硬度/海陆分桶的贡献占比；
- **空间自相关**：贡献在 16×16 / 48×48 单元内的聚集程度。

### 4.2 预测重要性采样收益

若 `top-k` 贡献占比高且贡献与可观测场（坡度/降水/硬度）相关，则重要性采样收益大；若贡献均匀或与可观测场弱相关，则收益有限，应转向 control variate / 层次采样。

### 4.3 测量实现约束

- 只读计数，默认关闭（`-Dgeogenesis.erosionDiag=true` 或独立探针）；
- 不改变液滴顺序、随机数消费、笔刷数值；
- 生产路径 `ledger=null` 时不产生开销；
- 统计结果写入 `build/`，不入库。

---

## 五、Phase 1：SpawnPolicy 契约

### 5.1 接口职责

输入（只读）：

- 世界单元 `(gx, gz)`、尺度 `scale`（C/M/F/XS）；
- 基础密度 `baseDensity`（当前 `DROPS_* / 256 * dropsMul`）；
- 上下文：坡度、降水、硬度、regolith、海陆/地形类型（由调用方提供，避免策略内部重复采样）；
- 确定性 hash 盐/种子。

输出：

```text
SpawnDecision {
    boolean spawn;
    float weight;      // 1.0 = 当前一个液滴；>1 表示代表更多面积
    float offsetX;     // [0,1) 单元内偏移
    float offsetZ;
}
```

约束：

- **纯函数**：同一 `(seed, gx, gz, scale, context)` 必须返回同一结果；
- **tile 无关**：不得依赖 tile 原点、缓存命中、线程、调用顺序；
- **无跨调用可变状态**（只允许只读缓存）；
- **不消费全局随机数**；所有随机量来自世界坐标 hash 或低差异序列；
- 默认 `HashUniformSpawnPolicy` 必须逐位复现当前撒点。

### 5.2 默认实现（当前行为）

- `spawn = hash01(hash(gx,gz,saltScale)) < baseDensity`；
- `weight = 1`；
- `offset = hash01` 的两个分量；
- 后续 `spawnAt` 的坡度/降水概率门控保持原样。

### 5.3 重要性采样实现（候选）

- `p = clamp(baseDensity * f(slope, precip, hardness, regolith, land), pMin, pMax)`；
- `spawn = hash01(...) < p`；
- `weight = baseDensity / p`（使 `E[weight * 1_spawn] = baseDensity`）；
- 笔刷侵蚀/沉积量按 `weight` 缩放；
- `weight` 设上限（如 4–8），避免单个液滴代表过大面积导致可见斑点；
- 与现有坡度/降水门控合并时，必须只乘一次概率，不能双重门控。

### 5.4 分层/低差异采样（候选）

- 将世界划分为固定 `N×N` 单元（如 4×4 或 8×8）；
- 每个单元内用确定性低差异序列（Halton/Sobol 的坐标哈希变体）产生 `N²` 个候选；
- 候选仍由世界坐标决定，不依赖 tile；
- 目标：同样液滴数下覆盖更均匀；或同样覆盖下减少液滴；
- 不能引入全局计数器/顺序依赖。

### 5.5 权重与效果

- 权重只改变“一个样本代表多少面积”，不改变单滴物理公式；
- 总侵蚀期望守恒是硬约束；
- 权重的方差必须可测（ESS、top-k、空间聚集），否则会以“少采样”换“可见噪声”；
- 与 `GrainTracker` 的交互：权重缩放侵蚀/沉积量后，粒度记账也必须按同一权重缩放，不能只改高度。

---

## 六、A/B 验收（不能只看 deltaSha）

### 6.1 必须看的指标

1. **渲染 A/B**：同一 seed、同一区域、同一光向/色标的 hillshade；重点看河谷密度、坡面细节、海岸/湖岸。
2. **侵蚀/沉积场分布**：均值、P50/P90/P99、空间自相关、河谷骨架密度。
3. **坡度/曲率分布**：A/B 的 KS 或 Wasserstein 距离；不能只看全局均值。
4. **河网/汇流一致性**：与现有水文骨架的重合度（IoU/中心线距离），避免“少采样把河网打断”。
5. **材料/粒度分布**：`SurfaceMaterial` 的砂/粉砂/黏土/砾石比例，按海陆/坡度分桶。
6. **多 seed**：至少 3–5 个 seed，不能只挑一个好看的结果。
7. **性能**：kernel CPU/wall、tile/区域 CPU、分配、液滴数、ESS；目标不是“墙钟更快” alone，而是总 CPU 降且效果不退化。

### 6.2 通过条件

- 渲染图无可指认的退化（河谷断裂、斑点、平原纹理丢失、海岸锯齿）；
- 分布指标在预设容差内（容差需在 Phase 0 用基线多 seed 统计确定）；
- 低端机（2–4 worker）不出现新的卡死/内存峰值；
- 任一条件不满足就回退，不硬推。

---

## 七、分阶段路线

| 阶段 | 内容 | 产出 | 风险 |
|---|---|---|---|
| **Phase 0** | 贡献分布/相关性测量 | 报告 + 是否值得做重要性采样的结论 | 无产出变化 |
| **Phase 1** | `SpawnPolicy` 抽象 + 默认实现 + 重要性/分层候选（默认关） | A/B 图 + 指标 | 权重方差、可见噪声 |
| **Phase 2** | control variate / 自适应采样（粗场 + 粒子修正） | A/B 图 + 指标 | 粗场选型、过渡痕迹 |
| **Phase 3** | `BrushPolicy` 多分辨率/可分离候选 | A/B 图 + 指标 | 细部形态变化 |
| **Phase 4** | `DomainPolicy` 区域模拟 + ghost particle（无混合） | 架构方案 + A/B | 工程量大、跨区确定性 |

> Phase 4 不是“重叠/混合”；是液滴跨边界状态交接，边界处是同一颗液滴的连续轨迹。若做不到无混合，就不做。

---

## 八、开放问题

1. “效果不退化”的验收口径：视觉 A/B 为主，还是需要分布指标硬阈值？
2. 重要性采样的权重上限取多少，才能兼顾方差与 CPU？
3. 分层采样用世界坐标 hash 还是低差异序列？如何在无限世界保持 tile 无关？
4. control variate 的粗场选谁：现有水文 discharge、坡向、MorphLandField 类型场，还是低分辨率侵蚀？
5. `GrainTracker` 的权重缩放是否会引入材料偏差？是否需要单独的粒度 A/B？
6. Phase 4 的 ghost particle 是否值得投入，还是 Phase 1–3 已足够？

---

## 九、证据与参考

- K1 探针：`gradlew runTileStageProbe`（`TileStageProbe`，`-Dgeogenesis.erosionDiag=true`）。
- 当前 kernel：`forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/erosion/ErosionEngine.java`（撒点、`simulateDrop`、`buildBrush`、`cascadeLocal`）。
- 粒度记账：`.../erosion/GrainTracker.java`。
- 生产装配：`.../process/ParticleTile.java`、`.../process/ProcessRuntime.java`、`.../terrain/CellGenerator.java`。
- 参考索引：[`参考/INDEX.md`](../../参考/INDEX.md)。
- 相关需求：[`R003`](stage2-surface-processes.md)、[`R004`](R004-surface-visual-vegetation.md)。
