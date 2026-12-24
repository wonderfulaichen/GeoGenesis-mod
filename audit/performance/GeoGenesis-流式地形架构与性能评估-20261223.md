---
状态: 现行评估（2026-12-23 实测；数值随代码变化，以探针重跑为准）
建立: 2026-12-23
最后核实: 2026-12-23（含性能调查续）
---

# GeoGenesis 流式地形架构与性能评估（2026-12-23）

> 触发：用户问「现在模组的设计结构足够支撑软件级流式地形建模吗？不想再出现刚才说的人为痕迹/设计错误」。
> 本文件只记录实测数字、结构判断与后续路线；实现细节以 R010 / R009 / R005 / R006 为准。

## 一、性能实测（SCHEMA 230 默认，R010 P0–P3 后）

### 1.1 tile 分段（`runTileStageProbe`，4 个相邻 48wu tile）

| 项 | 数值 |
|---|---|
| `ProcessContext` 初始化（含 V2 标定） | ≈ 4,998 ms（CPU 2,031 ms） |
| 首 tile build | 2,152 ms（input 1,020 / kernel 907），alloc 142 MB |
| 后续 tile build | ≈ 1,086 ms（input 243 / kernel 710），alloc 30 MB |
| 4 tile 平均 | input 466 ms / kernel 619 ms / build 1,230 ms |

### 1.2 整链（`runFullChainProbe`，seed 9139912035078620160，chunk 2811,-258，5×5 = 25 chunks）

| 项 | 数值 |
|---|---|
| 冷启动总耗时 | **39,413 ms** |
| 首 chunk | sample 267 ms / extract 1,120 ms / **hydro 37,513 ms** |
| 25 chunk 平均 | sample 20.8 ms / extract 54.5 ms / **hydro 1,501 ms** |
| hydro region 日志 | (87,-9) 25,018 ms；(88,-9) 5,644 ms；(87,-8) 5,168 ms；(88,-8) 1,638 ms |
| 热缓存重读 | 0 ms（chunk cache hit path） |

结论：**当前最大瓶颈是水文 region 首次求解（冷启动 25s 级别 → 首 chunk 39s）**；B 采样与 P tile 侵蚀不是首要瓶颈。
`runTerrainNaturalnessProbe`（3 种子 × 2 海岸窗口 ≈ 14.6k 样点）整任务约 65–75s，也说明逐点 B 采样 + 多种子标定在预览/诊断场景仍偏重。

## 二、结构判断：够不够「软件级流式地形建模」？

**结论：够支撑「无限流式管线」骨架，但还不够「软件级地形建模系统」。**
P0–P3 已消除最危险的一类「固定海岸模板/固定地板/硬钳制」错误，但仍不是一张干净统一的节点式高度场流水线；
如果继续在现有结构上零散加阈值，同类痕迹仍会复发。

### 2.1 已经扎实的部分（应保留）

1. B 高度是纯函数（seed + 坐标），可无限按需采样；`CellGenerator` 与 `ProcessContext` 共享同一份 `BaseWorldSampler`。
2. P 层 tile-local 确定性侵蚀 + owner/halo + `ProcessRuntime` 预算/缓存；预览与实机共用 `getChunkCells`。
3. `SurfaceTile` 统一共享环境，材料/风蚀/海岸驱动挂同一投影。
4. R010 后高度链连续：C¹ 自由基面、斜率积分 `HeightCurve`、6-octave 域扭曲起伏、入海逐步衰减、高度派生海陆权重、内海软地板、按最终 e 的海床守护。
5. 门禁：`verifyBaseCore`、P1 冻结资产、R010 P3 多种子自然度探针、`runWorldgenGate`（33 任务）。

### 2.2 结构性缺口（按严重度）

1. **高度仍以 e 为事实单位，阈值散落各模块**
   仍有 `HeightCurve ±0.12`、`ErosionEngine seaAtten 0.08/0.92`、`CoastalDrivers SHORE_BAND_BLOCKS=6`、
   `SEABED_MARGIN=0.02`、`morphGate 0.45/1.05`、`seaFloor shift−0.02`、`FREE_COAST_C=0.56` 等固定 e/raw 常量。
   单个都连续，但一旦改高度曲线/尺度就可能重新变成固定带。需要 central `TerrainScale`/单位契约，禁止高度路径新增散落魔法阈值。
2. **地质基底仍是混合来源**
   高度/陆壳权重来自 V2，但年龄/密度/岩性等 `CrustPropertyField` 仍来自生产链；海洋特征与岩性尚未完全由 V2 陆壳/洋壳成因链统一派生。
3. **过程链分段单向，不是完整耦合模拟**
   B → 侵蚀 → 水文 → 表面材料/风蚀顺序执行；水文不反馈侵蚀；侵蚀液滴寿命 20/30/20 步，终端泥沙大多丢弃（已有账本 ~91%）；
   tile 接缝靠 halo + legacy blend，不是严格局部算子无缝证明；W4 海岸驱动是只读驱动而非完整水动力场。
4. **流式性能未达软件级**
   水文 region 首次求解 25s/首 chunk 39s，且无粗网格预计算/LOD、无面向 chunk 的异步预算/预热（当前 has `schedulePreheat` 但在默认 namespace 下可能不启用）；
   B 采样逐点成本偏高；tile 首块 2.15s、后续 1.09s/48wu tile；缺少按 chunk 的延迟 SLO 与性能门禁。
5. **门禁偏 B 层**（2026-12-24 已部分补全）
   P3 只检查 B 高度几何；P 层侵蚀衰减、泥沙账本、水文/材料、tile 接缝未进门禁；`ProcessRuntimeCheck` 尚未纳入 `runWorldgenGate`。
   → 2026-12-24：`runProcessRuntimeCheck` 已入门禁，P3 增加深水衰减 / 陆地阴性对照 / owner 边界接缝检查；
   泥沙账本、水文/材料仍待补。

## 三、推荐路线

1. **（先）水文 region 求解性能**：分段计时定位 25s 去向（B 采样 / D8 / 湖泊 / 骨架 / 缓存等待），优先粗网格缓存、按需降采样、异步预热/预算；目标首 chunk 不再出现 30s 级卡顿。
2. **门禁补全**（2026-12-24 部分完成：P 层衰减/海床输入/接缝 + `ProcessRuntimeCheck` 入门禁）：`ProcessRuntimeCheck` 纳入 gate；P3 扩展 P 层（入海衰减、海床输入、tile 接缝）与账本；加性能预算探针。
3. **单位与阈值收口**（2026-12-24 已完成 `TerrainScale` 首步）：central `TerrainScale`/阈值表；逐步把 V2 之外的岩性与年龄统一到 V2 来源；禁止新增散落 e 常量。
4. **过程耦合深化**：泥沙长期输运/守恒、侵蚀↔水文反馈、tile 接缝不变量；在现有 `ErosionEngine`/`HydrologyPipeline` 上演进，不另造引擎。


## 四、性能调查续（2026-12-23 当天）

### 4.1 先纠正口径：FullChainProbe 缺省跑的是 legacy profile

`runFullChainProbe` 原来用 `new CellGenerator(tp, minY, maxY, true)`（`HeightProfile.legacy`），
而新世界生产走 `HeightProfile.v2()`。已给探针加可选第五参 `v2`
（`gradlew runFullChainProbe -PprobeArgs="seed cx cz n v2"`），缺省仍 legacy 供旧基线对照。
两个 profile 的成本结构不同，不能混用：

| profile（seed 9139912035078620160，chunk 2811,-258，1×1，4 worker） | 冷启动总耗时 | 水文 | 备注 |
|---|---:|---:|---|
| legacy（旧口径） | 33.3 s（优化前）→ 30.8 s（优化后） | 32.1 → 29.6 s | 海区，`reaches/lake/channel=0` |
| **v2（生产口径）** | **81.9 s（优化前）→ 77.5 s（优化后）** | **80.1 → 75.8 s** | 陆地/河湖活跃；本次是 region 角上的最坏块（触碰 2×2 region） |

v2 该 chunk 的 4 个 region 求解日志（4 worker）：
`(87,-9) 39.4s reaches=33 lake=4 channel=1535`；
`(88,-9) 25.6s reaches=18 lake=3400 channel=431`；
`(87,-8) 6.4s reaches=59 channel=2344`；
`(88,-8) 3.2s reaches=16 lake=984 channel=979`。
合计约 74s，与单 chunk hydro 对齐。

### 4.2 为什么 1 个 chunk 会拉起 625 个 P tile

`stutterDiag` 实测（v2、1×1 chunk）：
- 唯一 P tile owner = **625 个**（4×4 个邻区的并集）；
- tile 构建总 CPU **223.4 s**：平均 build **357 ms**（input 3.9 / **kernel 258.4** / **buildOther 95.0**），最慢 1600 ms；
- 16 条 pass1 管线（4 个 region × 各自 8 邻区，重叠后 16 个）：
  `prewarmMs` 合计 12.7s、`outletsMs` 合计 58.3s、`surfaceMs` 0.8s、`skeletonMs` 1.8s；
- 根因链：chunk 贴 region 边界 → 惰性邻区 `regionFor` 解 4 个 region → 每个 region 的
  `solveProduction` 先算本区 pass1 再取 8 邻区 pass1（跨区出口种子）→ 每个 pass1 又整窗
  采样 353² 个 P 点、预热 81~100 个 owner tile → 并集 625 tile。**这是水文模型口径决定的
  冷启动成本，不是某一条公式慢**。

JFR 热点（v2）：
- `GrainTracker.erode/deposit/exchange` ≈ **49%** 采样（`erode` 与 `deposit` 各占约 1/4；
  V2 陆地水滴活跃时每 tile 的粒度账本远重于海区）；
- `V2ContinentLobeFields.value` 5.2% · `TectonicField.sample` 5.1% · ThreadLocal 4.8% ·
  `CoastalDrivers.waveEnergy` + `hypot` + `shoreWetness` ≈7% · `WindErosion` ≈5%；
- legacy 口径的 JFR 几乎不含 grain（海区无侵蚀），但 `OceanFeatures.seamountCompute` 的
  中心深度检查对每个近邻海山中心重复调用完整 V2/旧壳搜索，`ContinentField.shellValue`
  的 ThreadLocal + cell 查询占 legacy 采样 >44%。

### 4.3 已落地的零产出改动（均不改变任何输出）

1. `ProcessRuntime.prewarmTiles`：owner 集合改为与 `TileGeometry.footprint` 精确同源
   （主格 `[a,a+48)` + 边界 10wu 邻格，而不是旧渲染 halo `[a-40,a+87]` 求交），
   352wu 窗 100→81 tile；整组 676→625。只预填 pending owner（已完成/在途不重复预填）。
2. `BInputBlockCache.prefetch`：已有 block 按请求矩形的有效位检查，整块有效直接跳过。
3. `OceanFeatures.seamountCompute`：海山中心深度检查按中心坐标做有界纯缓存
   （seed/setter 清空）；消除每世界点重复的 V2 + 旧壳属性搜索。
4. `GrainTracker`：常量改字面量、液滴载荷改标量字段、步号分箱缓存（保持原除法顺序）。
5. `FullChainProbe` 增加可选 `v2` profile 参数（诊断，不参与生产）。

### 4.4 A/B：worker 数（v2，单 chunk 最坏块）

| `-Dgeogenesis.processWorkers` | 冷启动总耗时 | 说明 |
|---:|---:|---|
| 4（默认） | 74–76 s | tile CPU 223s / 4 ≈ 56s + 串行预热/采样 |
| 16 | **42.2 s** | 墙钟 −46%，但 CPU 效率下降 |

结论：只靠加 worker 无法到「软件级秒级首块」，但默认 4 偏保守；配置页已可写
`processWorkers`，是否把默认上限提到 8 属于产品取舍（后台 CPU vs 首块延迟），需明确决定。

### 4.5 下一步（按杠杆排序）

1. **砍掉 neighbor pass1 的整区 P tile 需求**：hierarchical/粗层 pass1 或让跨区端口
   只要边界带（R006 方向）。当前 1 chunk → 625 tile 是最大结构浪费（约 10× 于当前 chunk 需要）。
2. **GrainTracker 批处理/职责分离**：它是 V2 陆地 tile kernel 的 ~50% 热点；若要跳过它必须
   同步决定「风蚀高度 / 表层材料」是否允许与水文 bed 解耦（会改基线，需用户裁定）。
3. **默认并发预算取舍**：测 6/8 worker 的墙钟与 CPU/温度，再决定默认值；不要直接上 16。
4. **B 采样重复项**：V2 mode 仍同时采样生产 `UnifiedBaseField`（为 age/properties）与 V2 瓣场；
   统一属性来源后才有下一轮 B 提速。


## 五、第一步实现与 A/B（2026-12-24）：邻区 pass-1 粗格 B 代理

### 5.1 实现（默认关，`-Dgeogenesis.hydroCoarseNeighbors=true` 才启用）

- 新增 `CoarseHydroProxy`（`hydrology/model/`）：对请求矩形按粗格步长（默认
  `16 blocks` = `8 wu`，可配 `-Dgeogenesis.hydroCoarseNeighborStep`）采样
  `coarseBaseHeightAtBlock` 再双线性插值；纯函数、零 P tile。
- `ModelHydrologyProvider.neighborPass1`：开启时邻区 pass-1 走
  `solvePass1Coarse` —— 仍是 `STEP = 2 blocks`（= 1 wu）的细格 `HydrologyPipeline`
  网格结构（n=353），但床面用粗代理、碳酸盐标记按粗格最近邻放大；骨架只走
  `DeterministicSkeleton.build` 轻量路径（CoreBounds + 粗床面 OutsideContinuation，
  不做塑形/宽度 profile），并单独缓存 `P1_COARSE_CACHE`（上限 32，避免 16 个邻区反复淘汰）。
- 本区 pass-1、最终 region 求解与 3×3 columns 判定不变；开关默认关，
  策略指纹包含 `hydroCoarseNeighbors`/`hydroCoarseNeighborStep` 两键。
- 清理：`FullChainProbe` 可选输出 `cellHash`（height/riverType/riverSurfaceY，
  SHA-256 前 16 hex）用于水文 A/B；`runFullChainProbe -PprobeArgs="...,v2"` 选生产 profile。

### 5.2 实测（seed 9139912035078620160，生产 V2 profile）

| 项 | 基线 OFF | 粗代理 ON |
|---|---:|---:|
| 1 chunk 2811,-258 冷启动（同机当日） | 115.1–120.5 s（HEAD 版本同 119.8 s，机器热态） | **51.5–53.4 s** |
| 同 chunk P tile 数（stutterDiag） | 625 | **196** |
| 区域求解统计 `reaches/lake/channel` | (33,4,1535)/(18,3400,431)/(59,0,2344)/(16,984,979) | 大多同值；前两者 reaches 34/17 与 18/17 仅诊断级差 |
| 1×1 chunk `cellHash` | `a6a94d3aab180005` | **`a6a94d3aab180005`（逐位一致）** |
| 5×5 跨区窗口（2813,-260）`cellHash` | `d09014ba7d5c2c0a` | **`d09014ba7d5c2c0a`（逐位一致）** |

（较早热态下的 1 chunk 基线为 77.5s；同机当日基线复测整体变慢约 1.5×，但 ON/OFF
相对关系稳定：约 **2.2× 加速**。粗代理骨架 16 邻区并集仍拉 196 个本区 P tile，
因为 4 个 region 各自 fine pass-1 是正视求解成本。开启粗代理跑完整 `runWorldgenGate`
33 任务 PASS（8m16s）。默认 OFF 路径 `deltaSha=8c1a1216…`、P1/ProcessRuntime PASS。）

### 5.3 当前限制与下一步

- 粗代理邻区 `Pass1` 的 `widths` 为空（只求端口/出口种子），`agreedOutletHalves`
  等宽度继承对邻区退化为无；当前测试窗口输出哈希一致，但需在 1401² 生产图/W4
  四窗口做视觉 A/B 后才能切默认。
- 粗骨架端口/出口仅为粗代理近似（本次 1 chunk 运行共 54 次粗 pass 调用：
  634 traces / 10 ports / 10 exits）；跨区端口敏感窗口还需追加 A/B。
- 下一步若切默认：把 `COARSE_NEIGHBORS` 默认改为开并升预览 schema；若继续深挖：
  按 wegener 路线把本区 fine pass-1（196 tile）进一步降到 coarse 骨架 + 局部细雕刻。


### 5.4 生产精确渲染 A/B 图（2026-12-24 补）

窗口：`PreviewMapProbe` precise 模式（逐 chunk `getChunkCells`），seed `9139912035078620160`，
中心 block `(45056,-4096)`，`256×256 blocks`（跨 x/z region 缝），生产 V2 profile。

- OFF（`hydroCoarseNeighbors` 未开）：`runPreviewMapProbe` 全任务 **1m59s**；
  ON（`-Dgeogenesis.hydroCoarseNeighbors=true`）：**1m02s**（约 1.9×）。
- 12 个图层逐像素差异 170–185 / 65536（约 **0.28%**）；`elevation` 最大通道差 **21/255**；
  差异集中在 block `x=44954..45015, z=-4103..-4031` 的一小段河道（约 1 px 水缘/阴影偏移），
  目检接近无差别。
- 产物（已入库）：
  [整窗 A/B/差异](attachments/coarse-neighbor-ab-20261224/ab-surface.png) ·
  [河道差异放大](attachments/coarse-neighbor-ab-20261224/ab-surface-zoom.png) ·
  [高度 A/B](attachments/coarse-neighbor-ab-20261224/ab-elevation.png) ·
  [高度差异放大](attachments/coarse-neighbor-ab-20261224/ab-elevation-zoom.png)。
- 开关仍保持默认关闭，等待看图确认后再决定切换生产基线。
