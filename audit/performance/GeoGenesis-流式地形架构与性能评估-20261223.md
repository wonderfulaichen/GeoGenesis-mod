---
状态: 现行评估（2026-12-24 按代码复核修正；数值随代码变化，以探针重跑为准）
建立: 2026-12-23
最后核实: 2026-12-24（代码逐项复核 §2.1/§2.2，修正已落地项与过期数字）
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

### 1.2 整链（**legacy 口径**；生产 v2 口径见 §4.1/§5.2，2026-12-24 注）

| 项 | 数值 |
|---|---|
| 冷启动总耗时 | **39,413 ms** |
| 首 chunk | sample 267 ms / extract 1,120 ms / **hydro 37,513 ms** |
| 25 chunk 平均 | sample 20.8 ms / extract 54.5 ms / **hydro 1,501 ms** |
| hydro region 日志 | (87,-9) 25,018 ms；(88,-9) 5,644 ms；(87,-8) 5,168 ms；(88,-8) 1,638 ms |
| 热缓存重读 | 0 ms（chunk cache hit path） |

结论（仅 legacy 口径）：**最大瓶颈是水文 region 首次求解**；B 采样与 P tile 侵蚀不是首要瓶颈。
`runTerrainNaturalnessProbe`（3 种子 × 2 海岸窗口 ≈ 14.6k 样点）整任务约 65–75s，也说明逐点 B 采样 + 多种子标定在预览/诊断场景仍偏重。
⚠ 2026-12-24 复核：生产 profile 是 `HeightProfile.v2()`，本表数字不得当作当前生产口径；v2 实测与粗代理 A/B 见 §4.1、§5.2。

## 二、结构判断：够不够「软件级流式地形建模」？

**结论：够支撑「无限流式管线」骨架，但还不够「软件级地形建模系统」。**
P0–P3 已消除最危险的一类「固定海岸模板/固定地板/硬钳制」错误，但仍不是一张干净统一的节点式高度场流水线；
如果继续在现有结构上零散加阈值，同类痕迹仍会复发。

### 2.1 已经扎实的部分（应保留）

1. B 高度是纯函数（seed + 坐标），可无限按需采样；`CellGenerator` 与 `ProcessContext` 共享同一份 `BaseWorldSampler`。
2. P 层 tile-local 确定性侵蚀 + owner/halo + `ProcessRuntime` 预算/缓存；预览与实机共用 `getChunkCells`。
3. `SurfaceTile` 统一共享环境，材料/风蚀/海岸驱动挂同一投影。
4. R010 后高度链连续：C¹ 自由基面、斜率积分 `HeightCurve`、6-octave 域扭曲起伏、入海逐步衰减、高度派生海陆权重、内海软地板、按最终 e 的海床守护。
5. 门禁：`verifyBaseCore`、P1 冻结资产、R010 P3 多种子自然度探针（含 P 层衰减/接缝）、
   `runProcessRuntimeCheck`、`runWorldgenGate`（含水文确定性与水量收支/岩层/矿/海岸驱动等判据任务）。

### 2.2 结构性缺口（2026-12-24 按代码复核后的现状）

1. **高度阈值已首步收口，但尚未全量登记**
   `TerrainScale`（纯 Java）已集中登记 `COAST_SLOPE_BAND_E`、`SEA_ATTEN_DEPTH_E/PER_STEP`、
   `SHORE_BAND_BLOCKS`、`SEABED_MARGIN_E`、`MORPH_GATE_*`、`LAND_WEIGHT_*_E`、
   `INLAND_SEA_FLOOR_OFFSET_RAW` 等，`HeightCurve`/`ErosionEngine`/`CoastalDrivers`/
   `MorphTerrainSampler`/`V2InfiniteCrustField` 已改为引用（全仓 15 处）。
   但仍有未登记常量（2026-12-24 已把 V2 自由海岸基面的 `FREE_COAST_C`、`FREE_ABYSS_E`、
   `FREE_INLAND_E`、`FREE_SLOPE_*` 迁入 `TerrainScale`；其他高度路径裸常量仍需继续排查），
   且新增阈值仍可能绕过契约 ⇒ **继续要求“先登记再使用”**，这不是未开始的事。
2. **地质基底：构造骨架、V2 物性、岩性边界与洋壳年龄岩序已同源**
   `BaseWorldSampler` 在 `usesV2BaseProvider()` 时用 `TectonicField.Parameters.v2ReferenceParameters()`，
   且高度与 `StratumField` 共享同一实例（2026-12-25）。
   V2 路径的 `age01` 已改为 `CrustField.ageProxy01(ts)`（V2 扭曲构造样本），`continental01`
   取 V2 实际陆壳，经 `CrustPropertyField.fromAge` 得 thickness/density（SCHEMA 233 默认开）；
   岩性/地层/侵蚀硬度的构造样本也已改走 V2 扭曲板界（SCHEMA 234 默认开）。
   洋壳非汇聚岩序与洋壳层厚已映射 V2 年龄（SCHEMA 235）；陆壳岩序按构造 `btype`
   （地质上陆壳不由洋壳年龄决定），剥蚀出露层号 `rockLayer` 仍由独立低频噪声给出。
3. **过程链仍是顺序单向，但“泥沙/材料”并非空白**
   B → 水蚀 → 水文 → 材料/风蚀顺序执行，水文不反馈侵蚀（结构未变）。
   已有：`ErosionLedger` 质量账本（W0，只读诊断）、`GrainTracker` 粒度记账（只改材料）、
   `basinSediment` 河湖床加积（默认开，改床高+材料）、`WindErosion`（默认开，改高度+材料）。
   仍缺：终端余沙默认丢弃（`-Dgeogenesis.erosionTerminalDeposit=true` 为实验臂，
   用户已判“效果一般”）；当前 144wu V2 陆窗实测侵蚀 `158.02e` / 沉积 `49.75e` /
   终端 `108.27e`（**68.5%**，2026-12-24 `runErosionLedgerProbe`）；旧文 91.1% 是
   P1 flatCoverage 之前的数字。tile 接缝仍是 halo + blend，没有严格局部算子无缝证明。
4. **水文冷启动仍是最大单项，但已切了 2.2× 粗代理默认**
   生产 v2 单 chunk 同日实测：回退基线 `135.8s`（hydro 133.9s），粗代理 `61.8s`
   （hydro 59.7s）⇒ **2.20×**；2026-12-24 W4 四窗口目检后粗代理已切默认（SCHEMA 232，
   `-Dgeogenesis.hydroCoarseNeighbors=false` 可回退）。W4：w1/w3/w4 逐像素一致，
   w2 差异 3–9/36864 像素（≤0.02%，最大通道差 2/255）；256×256 精确图 0.28% 像素差（§5.4/§5.5）。
   生产 `namespace != null` 时 `schedulePreheat` **主动返回**（demand-only，不向邻区 fan-out），
   2026-12-24 加固为 `COARSE_NEIGHBORS` 也返回：最终 region solve 本身取 8 邻 pass-1，
   预热 4 邻只会重复计算；粗代理下预热还会误走细格 pass-1。仍缺：按 chunk 的延迟 SLO、
   LOD/异步预算；首 chunk 仍是 60s 级，未到“软件级秒级首块”。
5. **门禁已部分补全，剩余缺口要说准确**
   已在 `runWorldgenGate`：`runProcessRuntimeCheck`（P 层运行时契约）、P3 P 层
   （入海衰减/海床输入/owner 接缝）、`runHydrologyDeterminismProbe`、`runLifecycleChainProbe`
   （水量收支）、`runStratumProbe`/`runOre*`（岩层/矿）、`runCoastalDriverProbe`、
   `runP1CellRenderProbe`（高度 SHA）、`runErosionLedgerProbe`（2026-12-24 入 gate，
   V2 陆窗；开关账本 delta 逐位相同 + 账本闭合 + 重复/逆序一致）、
   `runSurfaceWaterWritebackProbe`（水面写回 + 盆地沉积几何/材料夹具）。
   仍缺：终端沉积臂（W0.5 默认关）的验收、生产 chunk 级地表材料映射验收、
   tile 接缝不变量、按 chunk 的性能预算探针。

## 三、推荐路线

1. **（先）水文 region 求解性能**（进行中）：粗格 B 代理已默认开（2026-12-24 W4 目检后，
   SCHEMA 232；约 2.2×；`=false` 回退，§5.2/§5.4/§5.5）；
   下一步把本区 fine pass-1（约 196 tile）降为粗骨架 + 局部细雕刻；
   同时补按 chunk 的延迟 SLO/性能预算探针。
2. **门禁补全**（2026-12-24 已完成 P 层 + 泥沙账本 + 水面/盆地沉积夹具）：
   `ProcessRuntimeCheck`、P3 深水衰减/陆地阴性/owner 接缝、`runErosionLedgerProbe`、
   `runSurfaceWaterWritebackProbe` 已入 gate；剩终端沉积臂、生产 chunk 级地表材料映射、
   tile 接缝不变量、性能预算探针。
3. **单位与阈值收口**（2026-12-24 已完成 `TerrainScale` 首步 + V2 自由海岸 6 个基面常量迁入）：
   继续排查未登记常量，逐步把年龄/岩性与构造骨架之外的物性统一到 V2 来源，
   禁止新增散落 e 常量。
4. **过程耦合深化**：终端余沙去向/长期输运、侵蚀↔水文反馈、tile 接缝不变量；
   在现有 `ErosionEngine`/`HydrologyPipeline`/`ParticleTile` 上演进，不另造引擎。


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

### 5.1 实现（2026-12-24 起默认开；`-Dgeogenesis.hydroCoarseNeighbors=false` 回退）

- 新增 `CoarseHydroProxy`（`hydrology/model/`）：对请求矩形按粗格步长（默认
  `16 blocks` = `8 wu`，可配 `-Dgeogenesis.hydroCoarseNeighborStep`）采样
  `coarseBaseHeightAtBlock` 再双线性插值；纯函数、零 P tile。
- `ModelHydrologyProvider.neighborPass1`：开启时邻区 pass-1 走
  `solvePass1Coarse` —— 仍是 `STEP = 2 blocks`（= 1 wu）的细格 `HydrologyPipeline`
  网格结构（n=353），但床面用粗代理、碳酸盐标记按粗格最近邻放大；骨架只走
  `DeterministicSkeleton.build` 轻量路径（CoreBounds + 粗床面 OutsideContinuation，
  不做塑形/宽度 profile），并单独缓存 `P1_COARSE_CACHE`（上限 32，避免 16 个邻区反复淘汰）。
- 本区 pass-1、最终 region 求解与 3×3 columns 判定不变；默认开（W4 目检后切换），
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

⚠ 绝对耗时受机器热态影响很大：2026-12-24 复测默认臂（同 seed/chunk，1×1 v2）
`total=135.8s`、`hydro=133.9s`（四 region 71.0 / 45.8 / 11.5 / 5.5s）；
同日粗代理 ON 为 `total=61.8s`、`hydro=59.7s`（四 region 22.7 / 16.3 / 15.8 / 4.8s）
⇒ 同次 A/B **2.20×**。但该窗 `cellHash` 不同（默认 `1f325170…` / 粗代理 `b2e16268…`），
与此前“1×1/5×5 cellHash 相同”不通用：粗代理确实会改局部河网，切默认前必须重做
生产图/W4 视觉 A/B，不能只看性能数字。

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
- 2026-12-24 W4 四窗口目检后已切默认开（`SCHEMA_VERSION=232`）；回退臂
  `-Dgeogenesis.hydroCoarseNeighbors=false` 保留；四窗口数据见 §5.5。

### 5.5 W4 四窗口生产图 A/B（2026-12-24 切默认前）

`PreviewMapProbe` precise（逐 chunk `getChunkCells`，生产 V2 profile），192×192 blocks，
seed `9139912035078620160`；仅粗代理开关不同，其余参数与默认一致：

| 窗口 | 位置 | elevation 差异 px | surface 差异 px | terrain_type 差异 px | 最大通道差 |
|---|---|---|---:|---:|---:|
| w1 高风硬岩岸 | (-12000,-4320) | 0/36864 | 0 | 0 | 0 |
| w2 低能海岸 | (3200,-10400) | 3/36864 (0.01%) | 9 (0.02%) | 7 (0.02%) | 2/255 |
| w3 低缓高风岸 | (6240,-4320) | 0/36864 | 0 | 0 | 0 |
| w4 干风海岸 | (-12000,4320) | 0/36864 | 0 | 0 | 0 |

- 结合 §5.4 的 256×256 窗（0.28% 像素差，差异仅在局部河缘）：粗代理对画面是像素级微差，
  不产生新痕迹；rivers/水面边缘有轻微位移属预期（邻区端口/出口种子近似）。
- 决策：**切默认开**；性能收益（同日 2.20×，625→196 P tile）远大于视觉微差。
  回退臂 `-Dgeogenesis.hydroCoarseNeighbors=false` 保留，切默认需升预览 schema（已升 232）。

## 六、性能优化现状（2026-12-24 收口）

> 回答“最近性能优化到什么地步”。绝对秒数受机器热态影响很大，只有同日成对测量可比。

### 6.1 当前数字（2026-12-24 同日）

| 项 | 实测 |
|---|---|
| v2 1 chunk 粗代理（2026-12-24 起默认） | `61.8s`（**hydro 59,705ms**；四 region 22.7 / 16.3 / 15.8 / 4.8s） |
| v2 1 chunk 回退基线（`=false`） | `135.8s`（sample 215ms / extract 1,658ms / **hydro 133,924ms**；四 region 71.0 / 45.8 / 11.5 / 5.5s）⇒ **2.20×** |
| tile 四连建 | `2.21 / 1.39 / 1.16 / 0.70s`；avg input 446 / kernel 752 / build 1,365ms；alloc 首 136MB、后续 29MB |
| `ProcessContext` 初始化 | ≈5.0s（2026-12-14 CPU 轮前 19.4s） |
| 门禁 | `runWorldgenGate` 9m46s（其中 P3 1m28s、ProcessRuntimeCheck 52s） |

### 6.2 已落地优化

- **2026-12-14 CPU 效率轮**：`LongObjectCache` 消除 `Long` 装箱（JFR 分配占比 92.8%）、
  `cellConst` 对称坐标哈希冲突修复（918 万 miss）；构造期 19.4→5.5s，首 tile 分配
  392→137MB、后续 111→29MB（`deltaSha` 逐位不变）。
- **2026-12-24 水文冷启动零产出轮**：`prewarmTiles` 按 `TileGeometry.footprint` 精确选 owner
  （100→81，整组 676→625）、`BInputBlockCache.prefetch` 跳过已完整有效 block、
  `OceanFeatures` 海山中心深度有界缓存、`GrainTracker` 标量/分箱（保持原除法顺序）。
- **粗格 B 代理 `CoarseHydroProxy`**（16 blocks = 8 wu 粗采 + 双线性，**已默认开**）：
  625→196 P tile；同日 1 chunk 2.20×；256×256 精确图 1.9×、0.28% 像素差；W4 四窗口
  3/4 逐像素一致、w2 ≤0.02%（§5.4/§5.5）。
- **preheat 决策**：生产 namespaced 会话保持 demand-only（最终 region solve 已取 8 邻 pass-1；
  本轮再加 `COARSE_NEIGHBORS` 守卫，避免粗代理下误跑细格 pass-1）。

### 6.3 瓶颈与结论

- 最大瓶颈仍是**水文**：4 个 region 的 8 邻 pass-1 + 侵蚀 tile 并集，不是某条公式慢。
- 默认 4 worker；16 worker 曾把 74–76s 降到 42.2s（墙钟 1.76×），但 CPU 效率下降，未改默认。
- tile 内部 `GrainTracker.erode` 约占 50% 热点；首 tile 仍约 2.2s。
- 粗代理 1×1 `cellHash` 与回退基线不同（`b2e16268…` vs `1f325170…`），说明它会改局部河网；
  W4 四窗口目检已通过（3/4 逐像素一致、w2 ≤0.02%），因此已切默认，保留 `=false` 回退臂。
- 结论：默认路径首 chunk 已从 135.8s 降到 61.8s（同日 2.20×），但仍为 60s 级，
  未到“软件级秒级首块”；下一步是本区 fine pass-1 降本（约 196 tile）与延迟 SLO/预算。

- 图与三联对比：`build/coarse-w4/w{1..4}-{elevation,surface}-abdiff.png`
  （左 OFF / 中 ON / 右 diff×4）；artifact 页面
  `http://127.0.0.1:3425/a/ldxam47q7asmb3q7yjfla6u6b4/`。
- 验证：切默认后 `runWorldgenGate` **PASS（8m32s）**、`verifyV2`/`runDocGuard` PASS。
- 切默认后默认路径复测（同 seed/chunk，1×1 v2）：`total=45.2s`（hydro 43.4s），
  `cellHash=b2e16268d545a3bd`，与粗代理 ON 臂逐位一致（确认 switch 生效）。

### 5.6 已否决：邻区整区改用粗代理（2026-12-24，实验已回退）

> 目的（下一步②的捷径）：1 chunk 在 region 角触发 3 个惰性邻区 `regionFor`，尝试把
> 边界列合并的邻区换成“粗 pass1 组装的 RegionData”（lake/waterSurface + 粗骨架
> `SegmentIndex`），不跑完整邻区 fine region。**已实测并否决，代码回退、不留开关。**

| 测试 | 基线 | 邻区粗代理 |
|---|---|---|
| 1 chunk 2811,-258（`runFullChainProbe v2`） | 45.2s（hydro 43.4s，4 region） | **15.7s**（hydro 13.9s，1 region）；`cellHash` `b2e16268…`→`e20f720b…` |
| 256×256 @(45056,-4096) precise（跨 region 四角） | 1m00s | 1m01s（**无加速**） |
| 256×256 elevation 差异 | — | 2336/65536 = **3.56%**，maxCh **66/255** |
| 256×256 surface 差异 | — | 2511/65536 = **3.83%**，maxCh **171/255** |
| 256×256 terrain_type 差异 | — | 2534/65536 = **3.87%**，maxCh **154/255** |

否决理由：
1. **只是把邻区工作量推迟，不是消除**：1 chunk 省掉 3 邻区，但相邻 chunk 加载后它们仍要作为
   目标 region 求解；256×256 覆盖 4 region 后两臂均需解 4 个 region，耗时相同（1m vs 1m01s）。
2. **视觉不可接受**：边界列合并读邻区 `pipe.lake()/waterSurface` 与骨架段；粗代理床面是
   未侵蚀 B（粗格 16 blocks=8 wu），河流路径与湖缘在缝带偏移 ⇒ 3.8% 像素差、最大通道差 171，
   差异沿河道/湖缘成片（见 `build/coarse-region-ab/{elevation,surface}-abdiff.png`）。

结论：下一步要降 196 tile，必须降**每个 region 自身**的 fine pass-1 成本（粗骨架 + 局部细雕刻），
不能靠邻区近似跳过。

### 5.7 已否决：本区走廊细雕刻原型（2026-12-24，实验已回退）

> 目的：不再跳邻区，而是在每个 region 自身 pass-1 上做“粗扫描定走廊 + 只细采走廊 P tile”。
> 实现：粗 `CoarseHydroProxy` 扫描（零 P tile）→ 掩码 = coarse `channel ∪ lake ∪ 海岸过渡带`
> 膨胀 3 格 → 只预热/细采掩码命中的 P tile，其余用粗代理床面，跑同一管线。
> 实测（seed 9139912035078620160，1 chunk 2811,-258，V2）：

| 项 | 默认 | 走廊细雕刻 |
|---|---:|---:|
| region (87,-9) owners | 49 内 | **54** / 64 |
| region (88,-9) owners | 49 内 | **41** / 64 |
| region (87,-8) owners | 49 内 | **63** / 64 |
| region (88,-8) owners | 49 内 | **48** / 64 |
| 1 chunk hydro / total | 43.4s / 45.2s | **50.6s / 52.4s**（更慢） |
| `cellHash` | `b2e16268…` | `f32f6907…` |

否决理由：
1. **走廊掩码覆盖几乎全部 tile**：河网/湖泊/岸线本身分布全 region，膨胀 3 格后再加
   footprint 邻 tile，41–63 / 64 个 owner 被选中，几乎省不下 P tile；还多付一次粗扫描
   （每 region +0.5s 级）与混合床面误差。
2. 产出 `cellHash` 变且混合床面（走廊外为未侵蚀 B）改变流路；没有收益却引入回归风险。

结论：本区 49 tile 不能靠“空间跳过”降；要降成本得从 P tile 本身（kernel）或接受改模型。

### 6.4 B 采样 bitwise 优化（2026-12-25，默认生效，无产出变化）

> 接“下一步转向 P tile 自身成本”。JFR 定位 tile 构建热点在 **B 采样**与 **GrainTracker**：
> `TectonicField.sample` 约 21%、`V2ContinentLobeFields.value`+`Lobe.valueAt` 约 25–28%、
> `ThreadLocalMap.getEntryAfterMiss` 在 hotspot/arc 逐格查 `LongObjectCache` 时 14–16%、
> `GrainTracker.erode/deposit/exchange` 约 24–29%。本轮只做不改变产出顺序/语义的优化。

1. `V2HotspotIslandFields` / `V2ArcIslandFields`：`LongObjectCache.Local` 提到 25（或 9）格
   循环之外。原先每格 `lobesOf` 调 `cache.get(key)` → 每源每点 25 次 `ThreadLocal.get`；
   改后每源每点 1 次，JFR `ThreadLocalMap.getEntryAfterMiss` 14–16% → **<2%**。
2. `TectonicField`：成对边界投票的**窗口几何常量**（种子几何、sn、类型 gate、速度均值）
   按 `(baseX,baseZ)` 缓存在 `SampleScratch`；`continentalAt` 碰撞门仍逐对按原顺序调用
   （不缓存——尝试缓存它会让 V2EnvelopeContractProbe 的“正序 vs 远跳穿插”失败）。
   JFR `TectonicField.sample` 21.2% → **约 10%**。

**已验证并回退的尝试**（只记录，不留代码）：
- `V2ContinentLobe.outsideReach` 盒剪枝 + 由近→远 ring 遍历：`V2EnvelopeContractProbe` 报
  `正序vs远跳穿插 不一致=260`（顺序无关 FAIL）⇒ 全部回退。
- `ContinentField` / `V2ContinentLobeFields` 的周期清缓存检查（每 64 miss 查一次 CHM.size）：
  同样触发 `V2EnvelopeContractProbe` 顺序 FAIL ⇒ 回退（保留原每次 miss 查）。
- 邻区整区粗代理、本区走廊细雕刻：见 §5.6/§5.7，均已回退。

**逐位守卫**：`runP1CellRenderProbe` PASS；`runV2EnvelopeContractProbe` PASS（顺序/类型/动态范围）；
`runErosionDeltaHashProbe` V2 9-owner `deltaSha=31b85c8743efaaa88baf88a52a42eefbef2125ce97c1baee2827ddb48aa419bb`
（与优化前相同）；`runTectonicContinuityProbe`/`runTectonicWaveProbe` PASS。
（tile stage 墙钟/avgInput 受机器热态与 kernel 波动影响大，最终以同次 JFR 份额与逐位守卫为准。）

**验证（最终保留版本）**：`runWorldgenGate` PASS（9m31s）、`verifyV2` PASS（含
`V2EnvelopeContractProbe`）、`runDocGuard` PASS；`runP1CellRenderProbe` PASS（冻结高度 SHA 不变）、
`runErosionDeltaHashProbe` V2 9-owner `deltaSha=31b85c87…` 不变。

## 七、主线性整合：V2 高度节点单一化（2026-12-25）

> 主目标仍是「软件级流式地形建模」：统一节点式高度场，不再让两条高度链并存、零散加阈值。
> 本轮先做**零产出**的结构清理（`deltaSha=31b85c87…`、P1、V2EnvelopeContractProbe 逐位不变）：

- `MorphTerrainSampler.terrainSample` 在 **V2 生产路径不再调用** `UnifiedBaseField.sample`
  （旧 `BackgroundReliefField + CrustField.base` 的 baseE 被 V2BaseProvider 完全忽略，纯丢弃计算）；
  不取 legacy `unifiedBase` 物性，物性/age 由 `CrustPropertyField.fromAge(V2 实际陆壳占比,
  CrustField.ageProxy01(ts))` 从活跃 V2 链派生（SCHEMA 233），加 `V2BaseProvider` 的 `baseE/crust/layout`。
  `terrainComponents` 仅诊断时补全旧 background/crust 分量，输出与之前一致；
  `volcanoLandProbe` 改为 `v2.sample(x,z,null).baseE()`。
- 现在 V2 高度节点链是单一路径：
  `V2InfiniteCrustField → V2BaseProvider(freeBaseE + freeReliefE + layout) → CrustField.oceanLocalDeltaV2/OceanFeatures → MorphLandField → MorphOceanAssembler`（归档候选 `V2CrustField` 不参与生产）；
  legacy `UnifiedBaseField` 只服务非 V2（P1 冻结）与诊断。

### 整合清单与收口状态（2026-12-25 用户确认按方案一正式收口当前主线）

> **收口裁定（2026-12-25）**：用户选择方案一——§7.1（物性/岩性来源）、§7.3（高度阈值契约与静态守卫）、
> §7.4（门禁与不变量）在本主线内完成并全部通过门禁；**§7.2 剩余的“上游/流域侵蚀产沙 → 现有水文盆地/河床沉积”
> 耦合正式归口到用户后续计划的水文升级阶段**（完整接口方案见下 §7.2 第 5 条与上方第 2 条；本轮不做无意义的半接）。
> 因此当前主线整合任务到此结束；后续若启动水文升级，直接按 §7.2 接口方案接入，无需重查原型。
> 本清单禁止后续再零散加阈值或另开平行链。

1. **物性/岩性来源（已完成）**：物性/年龄（SCHEMA 233）、岩性构造采样（SCHEMA 234）与洋壳年龄岩序/层厚
   （SCHEMA 235）均已统一到 V2 链；剩余只有陆壳剥蚀出露层号 `rockLayer` 仍为独立噪声
   （可视为剥蚀历史输入，非构造物性重复）。
2. **过程链耦合**：B → 侵蚀 → 水文 → 材料/风蚀仍单向；终端余沙默认丢弃（§7.2 已定位
   主因在寿命自然结束而非跨界出流；续流落淤与旧笔刷铺回两条原型均已实测否决，见 §7.2 记录）。
   剩余正解方向：在现有水文盆地/河床沉积（`GeoGenesisTerrain.depositSediment` / 水文雕刻列）
   上接入**上游/流域侵蚀产沙量**（替代当前只按水深算固定上限的 `sedimentThicknessRaw`），
   不延长粒子行程（受 halo=40wu 与 2× 核成本约束）。侵蚀↔水文长周期反馈待用户水文升级计划。
3. **高度阈值契约（已完成收口 + 守卫，2026-12-25 §7.3）**：受管 12 个高度路径核心文件的
   `*_E`/e 阈值常量已收口至 `TerrainScale` 或本包契约 `MorphScale`；新增 `verifyTerrainScale`
   静态守卫纳入 `runWorldgenGate`（带自测负控）。详见 §7.3。
4. **门禁/视觉不变量**：§7.4 本轮已补生产 chunk 材料映射（含河湖列非空泛与正/逆序逐位一致）、
   x/z 双向 tile 接缝、旧终止沉积铺回臂质量闭合入门禁（§7.4 记录）。性能预算只落**耗时记录**
   （genTime/kernelMs）而不写墙钟硬阈值——避免不同 CPU 把机器差异误报成回归。

### 7.1 物性/岩性整合（2026-12-25 首步：共享构造骨架）

- **核查修正**：`V2CrustField` 虽然文件里有 age/thickness/density，但它在 `build.gradle`
  `v2ArchivedSources` 的归档清单里（注释：“地壳候选，活的是 V2InfiniteCrustField”），
  **不参与生产编译**。因此不能把它当现成 V2 来源接进生产（那是复活平行候选），已回退该尝试。
- 已落地（零产出）：`BaseWorldSampler` 不再另建第二份 `TectonicField`，改为
  `terrain.tectonicField()` —— 高度侧与岩性/地层侧（`StratumField`）共享**同一实例**；
  参数/布局同源，也省掉一套 cellConst/窗口缓存。`P1`/`V2Envelope`/`deltaSha=31b85c87…` 不变。
- 下一步物性整合的正道：从**活跃的 V2 链**派生 age/物性（`V2InfiniteCrustField` 当前只暴露
  `crust()`；age 需从 V2 构造/板块或 lobe 几何派生），或把 `V2CrustField` 背后的场合并进
  `V2InfiniteCrustField` 而不是重新启用归档类；先设计 age 定义，再做 W4/精确图 A/B。
- **已落地（2026-12-25，SCHEMA 233，默认开）**：`CrustPropertyField.fromAge` 拆出纯映射；
  `CrustField.ageProxy01(TectonicField.Sample)` 抽出构造年龄代理（靠近板块边界→年轻、
  板块内部→老），`CrustField.of` 复用；V2 生产路径 `MorphTerrainSampler.terrainSample`
  改为 `CrustPropertyField.fromAge(overridden.continental01(), CrustField.ageProxy01(ts))`，
  seamount checker/诊断属性同步。开关 `geogenesis.v2CrustProperties` 默认开
  （`=false` 保留 legacy 物性回退臂），`ProcessContext.baseIdentity` 与
  `PreviewCacheKeys` post 位隔离两臂。
  - A/B：① 256² @(45056,-4096) 跨接缝陆窗：elevation 4.155% maxCh49 / surface 6.596%
    maxCh174 / terrain_type 5.293% maxCh157；② 192² @(3200,-10400) 海岸/海洋窗：
    elevation 99.596% maxCh136 / surface 84.817% maxCh182 / terrain_type 82.145% maxCh133
    （深海丘陵幅度随 age 变化故逐像素高变化；off/on 目检海岸线形状一致、无新痕迹）。
  1 chunk `cellHash` `b2e16268…`→`db3c4aa4…`；V2 `deltaSha` 新基线
  `46f88bb035f5982b28f4468b5d224675a1ab8811b399494d9c7b3f4b585c44e26`。
  - 门禁修正：`TerrainNaturalnessProbe` 选窗由粗格端点（距岸可达数百 wu，160wu 窗
    可能全海/全陆，种子 42 曾无混合窗）改为沿翻转粗边二分求岸线点再取窗（10 步≈0.8wu）；
    判据阈值不变，新窗 sea 0.13–0.55、P deep/land/seam 全 PASS。
- **岩性/地层构造采样对齐 V2 扭曲板界（2026-12-25，SCHEMA 234，默认开）**：
  `MorphTerrainSampler.productionTectonicSample(x,z)` 统一入口，V2 模式取
  `v2Base.oceanTectonics(x,z)`（V2 域扭曲板界，与高度/地壳同源），非 V2 仍取
  `tectonic.sample(x,z)`（P1 逐位不变）。`BaseWorldSampler.sampleTerrain` 与
  `tectonicSample` 改走该入口 ⇒ `StratumField` 岩性序列、侵蚀硬度网格、共享环境
  岩性一致；此前岩性沿未扭曲的直线 Voronoi 边界，与 V2 高度板界错位。
  开关 `geogenesis.v2RockTectonic` 默认开（`=false` 回退），`ProcessContext`/`PreviewCacheKeys`
  隔离两臂。新增只读探针 `RockWarpProbe`（纳入 `runWorldgenGate`）：31×31@4000wu 网格
  实测 btypeDiff=59、rockDiff=27（陆 9/海 18）；边界细扫 31×31@256wu btypeDiff=64、
  rockDiff=31；`v2RockTectonic=false` 时差异为 0。
- **洋壳岩序/层厚映射 V2 年龄（2026-12-25，SCHEMA 235，默认开）**：
  `StratumField.rockTypeIdV2` / `packSequenceV2` 共用 `sequenceForV2`：陆壳仍按构造环境
  `btype`（造山/裂谷/克拉通），非汇聚洋壳按 V2 年龄 `ageProxy01` 选序列
  （`age01 < 0.35` → 洋脊纯玄武岩 `RIDGE`，否则 → 深海灰岩盖层+玄武岩 `ABYSSAL`；
  汇聚洋壳仍 `SUBDUCTION`）；洋壳层厚随年龄 `0.65×~1.35×` 缩放，陆壳层厚不变。
  `BaseWorldSampler` 新增统一出口 `rockTypeFor` / `rockSequenceFor`；`sampleTerrain`、
  `ProcessContext.rockTypeAt/rockTypeAtLand`、`ParticleTile` 共享环境岩性与侵蚀硬度
  全部改走 `base.rockTypeFor`（旧 `ProcessContext.rockTypeId` 静态旧序列入口删除，
  避免多口径分叉）；顺手删除 `BaseWorldSampler` 已无人读取的 `tectonic` 死字段，
  `MorphTerrainSampler.crustProperties(x,z)` 公共读取改为返回当前模式实际生产物性，
  修正 SCHEMA 233 后两处“V2 物性仍走 legacy”的过期注释。
  开关 `geogenesis.v2RockSequence` 默认开（`=false` 回退 btype 序列），
  `ProcessContext`/`PreviewCacheKeys` 隔离两臂。新增 `RockSequenceProbe` 纳入门禁：
  - 合成+层厚：年轻/老洋壳序列与陆壳独立性通过；洋壳平均层厚级别（0–31 级）
    young 10.37 → old 19.56，陆壳打包与 legacy 逐位相同。
  - 生产一致性（41×41 @1200wu）：1681 点 `packMismatch=0`、陆壳 `landDiff=0`，
    海洋 877 点中 `seaDiff=76`；开关 `=false` 时海/陆差异全 0。
  - 广域洋壳年龄分布（41×41 @8000wu，±160,000wu）：非汇聚海洋 665 点中年轻洋壳 69 点
    （**10.38%**，汇聚海洋另 125 点）→ 玄武岩带比例合理、无退化。
  - 预览精确 256² @block(104096,-112064)（`PreviewMapProbe` 增出 `rock_type`/`rock_layer`）：
    elevation 3.83%/maxCh134（diff 仅零星岸线/点）、terrain_type 3.55%/142、surface 11.28%/88、
    rock_layer 2.95%/82、rock_type 59.00%/164（非汇聚洋壳由 btype 多边形玄武岩大块重排为
    年龄玄武岩脊带+沉积盖层，陆壳岩性不变）。
  - **V2 `deltaSha` 基线补记（2026-12-25 §7.3 复核时补测）**：SCHEMA 235 洋壳岩性/抗蚀改变后，
    该 9-owner 窗口 `deltaSha` 由 SCHEMA 234 的 `46f88bb0…` 变为
    `e6ee1b9fc8e27bec50fbdb657a30d78aea4ccb5d1e70a24615c2083f5c5f87b2`
    （补证：`-Dgeogenesis.v2RockSequence=false` 仍精确回到 `46f88bb0…`）。上轮交付漏记此项，此处补正。
  A/B：边界 chunk (6084,-7480) `cellHash=c7ea69b5…`→OFF `77ccd683…`；
  精确图 256² @block(104096,-112064)：elevation 25.8% 像素/maxCh156（diff 图仅零星
  河/岸/应力小点，轮廓一致）、surface 30.5%/158（岩性材料斑块沿板界移动）、
  terrain_type 23.8%/143；目检无新痕迹。V2 `deltaSha` 该窗口不变 `46f88bb0…`
  （9-owner 窗口未跨岩性差异点，门禁另由 RockWarpProbe 守）。
- `StratumField` 岩序目前只消费 `TectonicField.Sample.btype()` + 海陆/剥蚀层，已与高度共用
  同一构造实例；进一步把岩性映射到 V2 陆壳物性（age/thickness）属于地质模型扩展，需单独立项。

### 7.2 过程链闭环：终端余沙定位与「续流落淤」否决实验（2026-12-25）

- **主因定位**（`runErosionLedgerProbe` 144wu V2 陆窗，中心 `(22530,-1930)wu`，9 owner）：
  毛侵蚀累计 `157.9692e`、内沉积 `49.7294e`、终止余沙 `108.2398e`（占毛侵蚀 **68.52%**）。
  构成：跨界出流 `11.4332e`、**寿命自然结束 96.8067e（占终止余沙 89.5%）**、direction/speed 终止为 0。
  `SEG_LEN_C=DIS_EXTRA_C=0`，故不是 disOnly 段丢沙，而是液滴走满 `LIFE` 步数仍背沙后被默认删除。
- **旧笔刷铺回（`terminalDeposit=true`）**：同一窗口改 98.1% 格、最大单格高度差 1.133 MC block，
  把余沙均匀撒在坡腰随机停点（用户此前判“效果一般”的根因）。
- **新原型：寿命末续流落淤（已否决并回退代码、不留开关）**：
  设计为走满寿命后追加 N 步“只沉积不侵蚀”（`delta>0` 截 0、跳过 disT/mom/cascade，平坦停滞强铺笔刷），
  结果三臂实测（质量闭合三臂均通过，残差 ≤1.3e-3）：
  - 陆窗 `extra=40`：残余终止余沙 108.24→28.57（−73.6%，其中 boundary 24.04 / end 4.54），
    最大高度差 0.946 MC block，但核耗时 **2.19×**（18,187ms vs 8,317ms / 9 owner）。
  - 陆窗 `extra=80`：残余 25.50（boundary 24.66 / end 0.84），收益饱和（再减仅 3 个百分点），
    核耗时仍 **2.02×**。
  - 海岸/丘陵窗 `(45000,-4100)wu` `extra=40`：残余 1374.42→670.24（boundary 486.52 / end 183.72），
    **最大单格高度差 21.78 MC block（劣于旧笔刷 19.03）**，差值图在山坡上堆出大片白色沉积斑，
    核耗时 **1.99×**。
  - 否决根因：① 普通寿命 20 步本就按 halo=40wu 设计，`20+40=60wu` 越出 halo，跨界流失主导残余
    且破坏“相邻 tile 缓冲内算同一滴”的前提；② 沿轨迹连续负 delta 沉积在流速/坡度变化处积成白斑，
    并反向改变后续液滴坡度与轨迹（反馈放大）。证据图与 summary 留档本地
    `build/terminal-reroute-rejected/`（`build` 不进版本库）。
- **下一步正解方向与接口方案（2026-12-25 定为挂到“水文升级”窗口执行）**：
  粒子寿命/halo 约束内的问题不应靠延长轨迹闭合；泥沙丢失应改为**流域产沙 → 现有水文河道/湖泊沉积**
  耦合（现有 `sedimentThicknessRaw` 只按水深给 0.3/0.6 MC block 上限，完全不看侵蚀产沙）。
  经核查，若在 `GeoGenesisTerrain` 局部硬做会踩跨 chunk 邻域或本列代替上游的坑；正确接法：
  1. **产沙来源（model 水文内部，无第二套汇流）**：`ModelHydrologyProvider` 已持有
     `HydrologyPipeline.Result.parent` 树与 `discharge()` 累积数组；在 region solve 内沿既有
     `parent` 树把每格的净侵蚀产沙（P 相对 B 的移除量，单位 MC block/e 注明）向上游累加一次
     （与 `discharge` 同一累加方向、同一 coarse 网格），得到每个水文格的流域累计产沙。
  2. **发布字段**：给 `HydrologyBlockCarvedColumn` 增加 `sedimentSupply`（保留旧 12 参兼容构造器
     传 0，减少调用点破坏），在 `publishColumn(plans[idx], original)` 处（全仓唯一发布点）填值。
     **必须同步升 `HydrologyColumnDiskCache` 缓存版本**，避免旧磁盘列把默认 0 当真值；
     开关开启时同步进 `PreviewCacheKeys` 与 `ProcessContext` identity。
  3. **沉积消费**：`GeoGenesisTerrain.depositSediment` 与 `sedimentThicknessRaw` 共用同一厚度函数
     （目前一个写床高、一个写 `SurfaceTile` 水深，必须同参计算防床高/水深漂移）：把当前几何厚度乘以
     无量纲产沙因子 `f(supply / supplyRef)`，因子 smoothstep 限制在 `[0.25, 2.0]`，仍受
     `maxBed = waterSurfaceY − 0.75 MC block` 水柱保护。因子对 river/lake 类型再乘不同权重。
  4. **实验与验收纪律**：先做默认关 `geogenesis.basinErosionSupply`（`=true` 实验），
     不改用户未确认的水文几何/岸线；`off` 臂因子恒 1（现有盆地沉积逐位不变）。验收必须跑
     河湖窗 A/B（含 `rock/terrain_type/surface` 与 W4 四窗口）、`SurfaceWaterWritebackProbe`
     （同步更新期望公式）、`HydrologyDeterminismProbe` 与全量门禁；默认切换由目检和守恒判据决定。
  5. **本轮未直接做的原因**：该改动触碰 model 水文发布列结构与磁盘缓存版本，正好属于用户此前
     “水文升级等后续我再计划”的范围；不为在当前主线里硬凑闭环而擅自改水文数据格式。

### 7.4 §7.4 门禁补强落地（2026-12-25，零生产代码改动、无 schema 变化）

- **生产 chunk 级材料映射与顺序无关**：新增 `ProductionMaterialProbe` 纳入 `runWorldgenGate`。
  默认窗 = seed `9139912035078620160`、相邻 chunk `(2811,-258)` 与 `(2812,-258)`（V2 profile，
  同一水文 region 内，实测 `lake`/`channel` 活跃）。直接消费 `GeoGenesisTerrain.getChunkCells`：
  - 每格 `Cell.material` 非空、有限，`sand/silt/clay/gravel/solute` ∈ [0,1]、份额和为 0 或 1、
    `regolithBlocks ≥ 0`；`rockLayer`/`rockTypeId` 合法且 `seqAt(rockSeqPacked, rockLayer) == rockTypeId`；
  - 两个独立实例分别正序/逆序请求同两 chunk，要求全部材料 6 个分量、`height`、`rockSeqPacked`、
    `riverType`/`isLake` **逐位相同**（守“材料不依赖缓存命中/生成顺序”）。
  - 防非空泛断言：干陆数 >0、河湖列数 >0、有风化层格数 >0。实测 512 格全为干陆、
    河湖列 97 格、`regolith>0` 512 格、`orderMismatch=0`、`packMismatch=0`，两实例全链总耗时约 92s。
- **x/z 双向 tile 接缝**：`TerrainNaturalnessProbe` 原来只测 x=44976wu 单点，现改为围绕 owner 边界
  `(x=44976wu, z=-4128wu)`（均在 48wu 网格上）两侧 ±1e-4wu、各测 4 个位置。阈值 `<1e-4` 不变；
  实测 `maxJumpX=9.013e-7`、`maxJumpZ=5.874e-7`。
- **终止沉积臂入门禁**：`runErosionTerminalSettlementProbe` 纳入 `runWorldgenGate`（默认无参窗口
  `(45000,-4100)wu` 144wu）。只判 off/on 两臂账本闭合（阈值仍原 `max(0.05, eroded×1%)`）与构建不崩，
  **不改变默认 `terminalDeposit=false`**；默认窗实测 closureOn `−4.27e-4` PASS。

### 7.3 高度阈值契约收口与静态守卫（2026-12-25 落地，零产出变化）

- **`TerrainScale` 新增登记**：`BACKGROUND_RELIEF_AMPLITUDE_E=0.08`、`V2_LAND_PEAK_E=0.92`、
  `V2_SEA_DEPTH_E=0.32`、`V2_OCEAN_FLOOR_E=-(63−20)/127`（前两项 MC block，斜率 MC block/e）、
  `FREE_RELIEF_E=0.38`、`V2_TRENCH_KNEE_E=0.05`（均带 `_E` 单位与注释）。
- **迁移引用（数值表达式不变、Java 编译期常量折叠）**：
  - `CrustField`：`V2_SEABED_MARGIN` 改名 `V2_SEABED_MARGIN_E` 并引用 `TerrainScale.SEABED_MARGIN_E`；
    `V2_OCEAN_FLOOR_E` 改引用 `TerrainScale.V2_OCEAN_FLOOR_E`；`V2_METERS_PER_E` 分母改
    `TerrainScale.V2_LAND_PEAK_E`；`oceanLocalDeltaV2` 内联软膝 `0.03`/`0.05` 改用
    `TerrainScale.SEABED_SOFT_SAT_E` / `V2_TRENCH_KNEE_E`。
  - `V2BaseProvider`：`LAND_PEAK_E`/`SEA_DEPTH_E` 改引用 `TerrainScale.V2_LAND_PEAK_E` / `V2_SEA_DEPTH_E`。
  - `V2InfiniteTerrain`：`METRES_PER_E` 分母改用 `TerrainScale.V2_LAND_PEAK_E`，
    `FREE_RELIEF_E` 引用 `TerrainScale.FREE_RELIEF_E`（`PARAMETERS-V2.md` 中名字与值不变）。
  - `BackgroundReliefField.AMPLITUDE_E` 改引用 `TerrainScale.BACKGROUND_RELIEF_AMPLITUDE_E`。
  - **尊重 `morph` 包隔离**：`MorphLandField`（纯 morph 内核，只 import `java.*`，不反向依赖
    `terrain` 父包）的软膝迁到本包契约 `MorphScale.E_SOFT_KNEE_E`（0.02），业务类改名为
    `E_SOFT_KNEE_E` 引用 `MorphScale`。
- **`verifyTerrainScale` 静态守卫（已入 `runWorldgenGate`）**：
  - 受管 12 个 e 高度路径文件（`HeightCurve`/`CrustField`/`BackgroundReliefField`/`UnifiedBaseField`/
    `ErosionEngine`/`CoastalDrivers`/`MorphTerrainSampler`/`MorphLandField`/`MorphOceanAssembler`/
    `V2BaseProvider`/`V2InfiniteTerrain`/`V2InfiniteCrustField`）中，`static final double|float`
    且名字以 `_E` 结尾（除显式豁免的单位换算比例 `METERS_PER_E`/`METRES_PER_E`/`V2_METERS_PER_E`）
    或属于已知 e 阈值别名（`E_SOFT_KNEE`/`SEABED_MARGIN`/`V2_SEABED_MARGIN`/`SEA_SOFT`）的常量，
    RHS 必须引用 `TerrainScale.` 或 `MorphScale.`，否则任务失败。
  - **自测负控**：每次运行先断言 4 条内置规则测试（裸 `_E` 拒绝、`TerrainScale` 引用通过、
    `MorphScale` 引用通过、`E_SOFT_KNEE` 裸值拒绝、普通 `EPS` 忽略），守卫逻辑坏掉会直接报错。
- **逐位不变验证**：`runP1CellRenderProbe` PASS 且 `productionCellSha=0584ed82…`、
  `landCellSha=42899fb8…`、`cellMetadataSha=1bb3195d…` 全部不变；`runV2EnvelopeContractProbe` PASS；
  默认 V2 `deltaSha` 保持 SCHEMA 235 新基线 `e6ee1b9f…`（`v2RockSequence=false` 对照精确回到
  `46f88bb0…`，差分证明 TerrainScale 迁移零产出影响）。

