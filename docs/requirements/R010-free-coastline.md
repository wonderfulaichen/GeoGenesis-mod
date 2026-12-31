---
编号: R010
状态: ✅ 默认自由海岸 + P0/P1/P2/P3 落地 + 死代码清理（2026-12-23，SCHEMA 230；旧固定海岸保留 `-Dgeogenesis.freeCoast=false` 作 A/B/回滚臂）
建立: 2026-12-23
最后核实: 2026-12-23
---

# R010 自由海岸线：删除固定海岸锚/浅滩地板

> **用户裁定（2026-12-23 原话）**：
> 「不行，这完全不自然啊。不应该存在真的海岸线，现实里面的海岸线其实就是按海平面填水去定的海岸线。
> 你这感觉就是有代码弄了人为限制。请把关于地形的相关代码都检查一遍，水文也是，因为会改变地形。」

## 一、审计结论（含 `src/v2` 与水文）

### 1. 直接进入生产高度的“人为海岸线”

| 位置 | 作用 | 状态 |
|---|---|---|
| `src/v2/.../V2InfiniteTerrain.java:398-409` `ramp(c)` | 把大陆值 `c` 固定映射为 `深海 −4500m → 陆架 −900m → 海岸 +40m → 内陆 +560m`；海岸锚 `COAST_C=0.56` | **生产 v2-512 默认路径**；海岸线= c 等值线 + 固定剖面 |
| `V2InfiniteTerrain.java:361-383` `bankFloor()` | 按 `shelfMaskAt/bankValueAt` 把岛/陆外围海床抬到固定浅滩地板 `−880m/−380m`，硬上限 `−200/−80m` | **生产**；平坦浅台/桌面边来源 |
| `V2InfiniteTerrain.java:342-350` `shelfRelief()` | 只在固定陆架带加 ±420m 纹理 | **生产**；作用于固定陆架 |
| `V2BaseProvider.java:166-174` `toE()` | 海侧按 `7358m→0.32e` 标定，但 `ramp` 深海只到 `−4500m` → 实际只到 `≈−0.196e`（Y≈38） | **生产**；深海被压浅、水线斜率差 4.7 倍 |
| `MorphTerrainSampler.java:569-580` 海床守护 | `headroomToSea=max(0,-base.eBase()-0.02)`；用 `baseE` 而非最终 `e` 钳制正向海底增量 | **生产**；近岸平等值线平顶/浅环 |

### 2. 死代码 / 不进入当前高度，但需清理防回流

- `MorphOceanAssembler` 的三段海岸 `coastalProfile`、`cliffFactor`、`worldDistToCoast`、`cpShore≈0.444`、`COAST_RAMP_WU=200`、`shoreWidthWU/shoreShape/oceanDetail/shallowDetail/oceanBlocks`：
  已被 `withUnifiedHeight(this::sampleE)` 旁路（`heightBlocks/e` 直接返回最终 e），当前不改高度；
  但任何绕过绑定的新调用点会立刻恢复独立海岸模板。
- `Cell.coastCoord = (continent+1)/2`（`MorphTerrainSampler.java:668`）：被传入 `CellGenerator.classifyTerrain`，
  但该形参在方法体内**完全未使用**；独立海岸字段已死。
- `TerrainParams.coastlineWarpAmp/Scale/Octaves/...`：全仓无生产读取（假旋钮）。
- `V2ReferenceCoastal` 的整网格海岸清理（removeSpecks/fillInlandSeas/carveCoastalLandforms/applyNearShoreShelf）：
  只在 `V2InfiniteTileTerrain` 预览/探针路径，不进生产 chunk 高度。

### 3. 水文

- `GeoGenesisGenerator.fillTerrainColumn:1274-1277`：`groundY < seaLevel` 就灌海；
- `GeoGenesisTerrain.writeSurfaceWater:638`：`originalGroundY <= seaLevel` 判海；
- `ModelHydrologyProvider` 的 `shoreHit` 是**湖口/河道岸边**归属，不是海岸线雕刻；
- `WindowOutlets` / `DeterministicSkeleton` / `WaterSurfaceUnifier` 均按地形高度判海。
⇒ **水文没有独立海岸线**；它只是雕刻被地形基底给定形状的地面。

## 二、实验臂（默认关）

- 开关：`V2InfiniteTerrain.FREE_COAST` **默认开**；`-Dgeogenesis.freeCoast=false`
  保留旧固定海岸臂（A/B/回滚）。
- 打开后：
  1. 旁路 `ramp(c)` 固定锚点与 `bankFloor/shelfRelief` 浅滩地板；
  2. 基面高度 = 两段线性 `(c=0, −7358m) → (c=0.56, 0m) → (c=1, +560m)`
     + e 空间独立多尺度起伏（4000/1200/300 块，±0.18/0.07/0.025e）；
  3. 海水仍按现有 `groundY < seaLevel` 灌注；海岸线只是高度场与 0m 的交点。
- 缓存隔离：`ProcessContext.baseIdentity` 固定写入 `|coast=free|anchored`；
  `PreviewCacheKeys` post 位 `256L`（free）；`SCHEMA_VERSION` 升 `228`。
- **2026-12-23 用户剖面反馈修正**：`HeightCurve.COAST_SLOPE_BAND_E` 0.10→0.02。
  旧 0.10e 过渡带内 `slope` 从 127 抬向 413，`dY/de` 多出负项，在 e≈−0.05 处
  比海侧斜率还低 ⇒ 沿岸固定宽浅台（剖面 dY 突然降到 0.2~0.4 格/wu）。
  收窄后剖面恢复为海岸折点 + 正常海坡（dY≈−0.9~−1.2）；海岸仍由高度场 0 穿越。
  独立起伏改在 **e 空间**（4000/1200/300 块，0.18/0.07/0.025e）；旧版按米加，
  海侧被 `7358m→0.32e` 压缩 4.7 倍 ⇒ 海床几乎无起伏、岸线仍贴 c≈0.55。
  现在剖面海岸 c 在 0.548~0.611 变化，不再固定。
- 默认产出切换：`deltaSha` 旧臂 `05636248…` → 自由海岸 `b53921f1…`（227）；
  228 后自由海岸为 `29f22710…`，旧臂为 `a84be80c…`（band 修正对两臂都生效）。
- 228 验证：`runWorldgenGate` **PASS**（9m15s，32 任务）、`verifyBaseCore` PASS（核心 171 文件/白名单 66）、
  `verifyV2Purity` PASS。

## 三、A/B 结果（同 seed / 同窗口 / 仅开关不同）

- seed `9139912035078620160`，窗口 block `(-23830,-8736)`（剖面修正后岸线东移，改用此窗），`192×192`，`getChunkCells` 生产链（含水文）。
- 高度范围（228）：A（关）`52.1~147.2`；B（开）`36.1~153.7`（旧臂海面下仅 11 格且大片浅青；自由臂海床可到 36 格深）。
- 第二窗口（群岛/浅滩岸，block `(-16320,-12480)`）：
  - A（关）高度 `53.2~149.7`（海面下只有约 10 格：bankFloor 把宽平浅滩抬住）；
  - B（开）高度 `25.7~144.6`（海床约 37 格深，随高度场自由起伏；岸线更碎）。
- 图：两窗口 ELEVATION A/B（228 修正后）已在 artifact
  `http://127.0.0.1:3425/a/ps5lm3rooleiushuqhur4v3kti/`；本地
  `build/coastal-process/{preview-off,preview-free,preview2-off,preview2-free}/`。
- 默认产出：自由海岸 `deltaSha=b53921f1…`；旧臂 `-Dgeogenesis.freeCoast=false` 仍
  `05636248…`；`verifyV2Purity` PASS；`runWorldgenGate` **PASS**（8m27s，含 P1/PlateKinematics/
  Volcano/OceanFeatures/Biome/Structure/CoastalDriver 等 32 任务），`verifyBaseCore` PASS。

## 三·补、剖面证据（2026-12-23 用户要求多位置剖面）

`runFreeCoastProfileProbe -PprobeArgs=-8200,-8060,-6300,-6160,20`，第二窗口 8 条 z 剖面（x 步长 1）：

| 指标 | 修正前（band 0.10 + 米制起伏） | 修正后（band 0.02 + e 空间起伏） |
|---|---|---|
| 海岸处 `landW(c)` 分布 | 0.537 ~ 0.567（几乎钉在 0.55） | 0.548 ~ 0.611（随剖面变化） |
| `e≈−0.05` 处 `dY`（格/wu） | −0.19 ~ −0.88（最小明显变平） | −0.33 ~ −1.26（恢复连续海坡，河口岸除外） |
| `Y 55~63` 浅水带宽度 | 4~22 px（在平坦区被拉宽） | 6~20 px（仅河口/湾头变宽） |
| 浅台视觉 | 沿岸固定宽浅色带 | 浅带窄、宽度随岸形变化，外海显著更深 |

说明：`landW(c)` 仍集中在 0.55 附近，是因为 c 仍是大陆骨架；但海岸 x 不再由 c 等值线决定，
而是 `ramp(c)+reliefE = 0` 的交点，所以同一 c 在不同位置可落在海或陆。

## 三·补二、为什么反复出现“人为痕迹”（2026-12-23 第二轮审计）

用户指出第二窗口红圈内沿岸仍有明显浅色带。剖面与代码归因如下：

| 现象 | 量化（第二窗口，block） | 直接来源 |
|---|---|---|
| 沿岸亮青色带宽度近乎均匀 | Y 50~63 这 13 格深度带，横向 20~52 格（典型 ≈30 格） | ① 海侧高度≈**线性**：`freeRamp(c)` 两段线性 + `HeightCurve` 海侧恒斜率 127 格/e；独立起伏幅度（4000/1200/300 块 → 海侧仅 ±23/9/3 格）远小于基坡 ⇒ 等深线几乎平行岸线；② `HypsoPalette` 在 Y=50→62.999 跳亮到青色，把最后 13 格放大成“亮带” |
| 岸线处坡度突变 | 海侧 dY≈0.4~1.3 格/wu，陆侧 63→90 格段 0.8~3.7 格/wu（常为 2~3 倍） | `HeightCurve` 海 127 vs 陆 413 格/e；`COAST_SLOPE_BAND_E=0.02` 只有 2.5 格高度，且 `Y=e·slope(e)` 的导数在 e≈−0.01 处掉到 ~91 格/e（低于海侧 127）⇒ 岸边仍有一道小台阶 |
| 陆地离岸约 10 格处有隐形折点 | `freeRamp` 在 `c=0.56` 处导数从 −13139 m/c 跳到 +1273 m/c（米制 10.3 倍，e 制 2.2 倍） | 两段线性在固定 c 处有折点；`reliefE` 又把真正 e=0 交点推离 c=0.56 ⇒ 折点等高线不再与岸线重合，滑到岸上/海里 |
| 深海是均匀深蓝平板 | 剖面 Y→22 后 dY 降到 0.04 格/wu（≈0.02 格/格） | `HeightCurve` 可用海深仅 (63−20)/127=0.339e，而 `SEA_DEPTH_E=0.32`（占 94%），且 `smoothMin` 膝 8 格 ⇒ 大片海床贴近 Y 20~22 的饱和地板 |
| 深海基本没有侵蚀/沉积形态 | 全岛/陆架外几乎无变化 | `ErosionEngine` 只在海平面以上播种（`startH < seaNorm return`）；`ParticleTile.input(eB)=max(eB,−0.05)` 把 **e<−0.05（深于 6.35 格）的整个海床钳成平面** 再送进侵蚀/水文核；`CoastalDrivers.shoreWetness` 只在海平面 ±6 格（`SHORE_BAND_BLOCKS=6`）起作用 ⇒ 深水海床从未进入同一过程链 |
| 海陆局部形态混合按 c 不按高度 | — | `MorphTerrainSampler` 用 `landWeight=continental01()`（V2 即地壳值 c）混合 landLocal/oceanLocal、控 morphGate；这是 c 等值线，不是最终高度/海平面 |

### 根因总结（为什么“这么多”）

1. **高度 = 少量解析场 + 分段线性/固定阈值补丁**：每修一处就加一个 smoothstep 带或 clamp；
   这些阈值都是 e 空间的固定数，而 e→Y 在海岸两侧斜率差 3.25 倍，于是每个阈值都会变成一条
   固定宽度的可见带（岸边浅台、岸坡折点、6 格湿岸带、深海地板）。
2. **海洋没有接入同一过程链**：陆地有 Morph 局部地形 + 水蚀/风蚀；海洋只有低幅解析起伏
   （oceanLocal ≈ 0.008e ≈ 1 格），侵蚀输入又被钳成平面 ⇒ 海床天生是“平滑坡面 + 平板”。
3. **固定 c 折点与配色硬跳变放大**：`freeRamp` 的 c=0.56 折点制造一条与真实岸线错位的等高折痕；
   `HypsoPalette` 50→62.999 的亮青色跳变把 13 格浅水带视觉放大成“画出来的条带”。

### 建议修复顺序（待确认）

- [ ] A. 去掉 `freeRamp` c=0.56 折点（改 C¹ 单调曲线，导数连续）并修 `HeightCurve` 过渡带导数下凹
  （按斜率积分而不是 `e·slope(e)`），消除岸边/岸上两条折痕；
- [ ] B. 解除 `ParticleTile.input` 的 −0.05 海底钳制（陆地播种门控已能阻止水下出生），
  让河流入海后继续在真实海床上搬运/沉积；同步 `shoreWetness` 用真实高度；
- [ ] C. 给深海留余量：降 `SEA_DEPTH_E` 或抬高海床地板下界，让深海有 10~20 格起伏空间；
  海底补中尺度起伏/类型局部（仍在现有 Morph/OceanFeatures 链内，不新建模块）；
- [ ] D. 海陆局部混合权重改由最终高度（eBase 对海平面）而非 c 决定，消除按 c 的过渡带；
- [ ] E. 以上改完再评估 `HypsoPalette` 是否需要缓一缓（不靠改色掩盖几何问题）。

## 三·补三、P0+P1：统一高度尺度（2026-12-23 实施）

用户裁定「像 Gaea/World Creator 那样无限、性能好；单位统一 wu、模块化」后，先做 P0+P1：

| 层 | 改动 | 效果 |
|---|---|---|
| 高度换算 | `HeightCurve.naturalSurfaceFromE` 改为**斜率积分**：`Y=sea+e·sSea+(sLand−sSea)·∫0^e w(t)dt`，过渡带 ±0.12e | 导数恒 ≥127、无下凹；远离海岸仍是 127/413 格/e，岸边不再“先陡后缓”折点 |
| 自由基面 | 新增 `V2InfiniteTerrain.freeBaseE(c)`：e 空间 C¹ 三次 Hermite，锚点 `−0.20e`(深海)→`0`(c=0.56)→`0.1145e`(内陆)，端点斜率 0.40/0.30/0.17 | 删除 c=0.56 的 10.3× 斜率折点；深海/内陆均非平台；生产直接走 e，**不再经过米制分段压缩** |
| 独立起伏 | `freeReliefE` 改为单个 6-octave fBm（基波长 **4000wu**、lac 2.2、pers **0.70**、总幅 **0.38e**）；两级域扭曲（1500wu/450wu）已于 SCHEMA 265 移除 | 覆盖 4000→~78wu；高持续度让 170/78wu 档仍有约 4/3 格海底起伏；每点噪声调用从约 30 次降到约 14 次；海陆同尺度，海床不再是平面 |
| 缓存 | `SCHEMA_VERSION=229`；free/anchored identity 不变 | 预览缓存隔离 |

**剖面证据（8 条 z，第二窗口）**：海岸 `landW(c)` 由 0.47~0.51 变为 **0.23~0.42**，
不再集中在单一 c 等值线；`Y 50~63` 浅带宽度 **14~58wu** 且随位置变化；深海窗口高度
31.8~44.5（约 13 格起伏，不再贴 Y20 地板）。

**性能**：`runTileStageProbe` 4 个相邻 tile：avg input 458ms / kernel 554ms / build
1,140ms（146² 侵蚀 tile，含新六档起伏）；未见输入阶段突破原有量级。

**回归修复**：512 大窗口 `runPreviewMapProbe` 触发 `ModelHydrologyProvider.applyLakeMorphology`
越界 —— `domain.index()` 对湖域窗口外的列返回 −1 后直接索引 `wet()[-1]`。已改为先判
`index<0` 跳过（`cut()` 对域外本就返回 0，正常路径逐位不变）。修后 512 窗口（1024 chunks）
完整生成，e=-0.134..0.407 / Y=40.6..225.8；第一窗口 Y=44.1..143.4。

**验证（229 默认 / P0+P1）**：`runWorldgenGate` PASS（7m38s，32 任务）、`verifyBaseCore` PASS、
`verifyV2Purity` PASS；`deltaSha=5fcfecb3…`。

## 三·补四、P2：海床接入同一过程链 + 入海逐步衰减（2026-12-23，SCHEMA 230）

用户指出「以前设计的是入海会逐步衰减」，核查发现旧代码**并未实现**：
只有 `spawnAt` 的水下不播种门控，容量公式里的 `depthBoost=max(0,-h0)·0.03`
反而让深水容量更高；`ParticleTile.input` 还把 `e<−0.05` 的整个海床钳成平面。
本轮按用户口径修正：

| 项 | 改动 |
|---|---|
| 海床输入 | `ParticleTile.input(eB)` 删除 `max(eB,−0.05)`，真实海床进入侵蚀核（`ProcessContext.ALGORITHM` 同步改写，缓存 **230**） |
| 入海衰减 | `ErosionEngine.simulateDrop` 增加 `seaNorm` 参数；容量 `c_eq` 乘 `seaAtten = seaFade × exp(-max(0,seaNorm-h0)/0.08)`，其中 `seaFade` 每在水下走一步 ×0.92。删除 `depthBoost`（不再深水增强）；容量下降后 `sed>c_eq` 按原 delta 公式自动落淤，不新建模块 |
| 海陆局部权重 | `MorphTerrainSampler` 的 V2 `landWeight` 改由高度域派生：`smoothstep(-0.06, 0.12, base.eBase())`（不再读 c）；`seamountDepthChecker` 同步用该高度权重；非 V2 仍用 `continental01`（P1 冻结不变） |
| 验证 | 8 条剖面 coast `landW` 0.29~0.32（稳定由高度决定）；`deltaSha` 229 `5fcfecb3…` → 230 `8c1a1216…`；`runWorldgenGate` PASS（7m15s）、`verifyBaseCore`/`verifyV2Purity` PASS、`runProcessRuntimeCheck` ALL PASS |
| 探针修正 | `CoastalDriverProbe` 接缝判据原拿 ~200 样本的 seam p99 比 ~2万样本的 inner p99；改为同秩分位参考（`1−0.01·n_seam/n_inner`），非放宽阈值 |

## 三·补五、P3 多窗口自然度门禁 + 死代码清理（2026-12-23）

### P3 探针
新增 `runTerrainNaturalnessProbe`（已纳入 `runWorldgenGate`）：3 个种子（canonical/12345/42），
每个自动找海岸窗口并取 2 个，共 6 个窗口 × 40×40 网格（步长 4wu），只读生产
`MorphTerrainSampler.sampleE + HeightCurve`，检查：

| 判据 | 阈值 | 当前实测 |
|---|---|---|
| 海床触底饱和（Y≤20.5 占海格） | ≤0.15 | 0.0000 |
| 深海低坡占比（e<−0.06 内 ∥∇Y∥<0.05 块/wu） | ≤0.20 | 0.055 |
| 跨岸浅带宽度离散系数 CV（Y≥50 至岸） | ≥0.25 | 0.768（372 条） |
| 海岸两侧坡度比中位数（陆/海） | ≤4.0 | 1.11 |
| 侵蚀核海床输入未被重新钳平 | 直接断言 `input(-0.2)==-0.2` | PASS |
| P 层深水侵蚀衰减（V2 `ProcessRuntime.exactP`） | 深水 `deltaE ≤ 0.01` 且 `≤ 0.25×` 同窗陆地 `deltaE` | 深水 0.00000 / 陆地 0.01226 |
| P 层 owner 边界接缝（x=44976wu 两侧 ±1e-4wu） | `|ΔeP| < 1e-4` | 7.127e-8 |

**2026-12-24 补强**：`runProcessRuntimeCheck` 已纳入 `runWorldgenGate`（此前只单跑）；
`TerrainNaturalnessProbe` 增加上述 P 层检查，探针内先关风蚀后处理以隔离水蚀过程链
（与 `ProcessRuntimeCheck` 同口径），深水点取冻结种子窗口内最深样点，陆地阴性对照取同一活跃
tile `(45000.5,-4100.5)wu`，防止“全为 0”让衰减判据空过。

### 死代码清理
- `MorphOceanAssembler`：删除已退役的三段海岸 `coastalProfile`/`cliffFactor`/
  `worldDistToCoast`/`shoreWidthWU`/`shoreShape`/`oceanDetail`/`shallowDetail` 及
  `enableCoastalDetail`/`enableShallowDetail`；只保留生产 `withUnifiedHeight` 路径与
  旧诊断线性参考（`OceanLayerProbe`/`OceanABProbe` 同步去掉调用）。
- `coastCoord`：从 `Cell`、`BaseColumn`、`MorphCellAdapter`、`MorphTerrainSampler` 删除；
  `CellGenerator.classifyTerrain` 删除死形参，相关探针更新。
- `TerrainParams.coastlineWarp*`（5 个死参数）删除；`GeoGenesisConfig`/探针构造同步。
- 清理后默认产出逐位不变：`deltaSha` 仍为 `8c1a1216…`，`runP1CellRenderProbe` PASS。
- 验证：`runWorldgenGate` PASS（8m33s，33 任务，含新 `runTerrainNaturalnessProbe`）、
  `verifyBaseCore`/`verifyV2Purity`/`runDocGuard` PASS。

## 三·补六、剩余固定海床地板/守护清理（2026-12-23，接 P3）

| 位置 | 旧实现 | 新实现 |
|---|---|---|
| `V2ContinentLobeFields.seaFloor` | 三处 `val = Math.max(val, seaFloor)`：内海被压成固定 rawCrust 平台/折点 | `softSeaFloor(val, floor)`：C¹ 软地板；低于地板按 25% 斜率保留原始起伏（不是常数平板），±0.06 内三次 Hermite 过渡 |
| `MorphTerrainSampler` 海床守护 | `headroom = max(0, -base.eBase() - 0.02) + emergeAllow`，只看 baseE，忽略 landWeight/landLocal | **仅 V2** 先算 `preOceanE = base + landMix*landLocal`（最终 e 去掉 oceanLocal），允许海洋正部 = `max(0, -preOceanE - 0.02)/seaWeight + emergeAllow`，按最终 e 余量软收束；非 V2 保留旧口径（P1 冻结资产逐位不变） |

验证：`deltaSha` 仍为 `8c1a1216…`（默认窗口未触发；已由 P3 多窗口覆盖），
P3 `runTerrainNaturalnessProbe` PASS；`runWorldgenGate` PASS（8m14s，33 任务）；`runP1CellRenderProbe` PASS。
W4 四窗口在新基线重出见 R009 §5.5（w2 旧窗已全海，换 `(3200,-10400)`）。

## 四、待用户裁定后（切默认时）

- [x] 1. `FREE_COAST` 默认改开（旧 `ramp/bankFloor/shelfRelief` 保留在 `-Dgeogenesis.freeCoast=false` 臂）；
- [x] 2. 升 `SCHEMA_VERSION=227`、identity 写 `|coast=free|anchored`；
- [x] 3. `runWorldgenGate` PASS（227：8m27s；228：9m15s）+ `verifyBaseCore`/`verifyV2Purity` PASS；P1 冻结资产未受影响；
- [ ] 4. 清理 `MorphOceanAssembler` 退役海岸分支（保留按高度分类）、`coastCoord`、`coastlineWarp*` 死参数；
- [ ] 5. 处理 `V2ContinentLobeFields` 的 `seaFloor` 固定内海地板与 `MorphTerrainSampler` 的海床守护（改为按最终 e 的余量）；
- [ ] 6. 用户实机/生产图复核后再宣布验收；W4 四窗口 A/B 需在新 B 基线上重出。

## 三·补七、移除自由起伏两级域扭曲（2026-12-31，SCHEMA 265）

用户目检 4096×4096 blocks 大陆预览图指出地形有明显“被扭曲带动”的带状现象。根因：
SCHEMA 229 在 `V2InfiniteTerrain.freeReliefE` 加的两级域扭曲位移幅度（450wu=900 blocks /
130wu=260 blocks）相对波长（1500wu=3000 blocks / 450wu=900 blocks）过大，坐标映射被拉弯。

修复：删除 `freeReliefE` 的两级 warp 及 `freeWarpX/freeWarpZ` 与 `FREE_WARP_*` 常量，
自由起伏直接采样 6-octave fBm（`FREE_RELIEF_E=0.38`、`FREE_RELIEF_WU=4000wu`、lac 2.2、
pers 0.70 不变）。`PreviewCacheKeys.SCHEMA_VERSION` / `MODEL_OUTPUT_VERSION` 升 265。

验证：同口径重出 4096 blocks 预览图（seed 9139912035078620160、中心 (-540,1137)），
原图带状扭曲消失，海岸/山系恢复自然形态（`build/previewmap/elevation-265-1400.jpg`）。
`runDocGuard` / `verifyV2ParameterRegistry` 待重跑。

**性能修复（同批，随 SCHEMA 265）**：用户反馈实机加载变慢。实测单 region 水文求解
55.4s 中 `buildWetlandPools` 占 ~15.2s（两遍 shore flood 合计 ~30s）；SCHEMA 260 追加的
第二遍 `buildShoreFlood` 把岸顶压水面 + 湿地坑全量重算，且非湿地大面积区域（洼深全 0）
也照跑 706×706 块 Dijkstra。改为：① 第一遍只需求 `surfaceAt`（给 `buildRiverMonotoneCap`），
`surfaceOnly` 跳过 `capRiverTops`/`buildWetlandPools`（15.4s→~0.04s）；② `buildWetlandPools`
先扫洼深，全窗无洼直接返回（非湿地 region 13.6s→~0.07s）；③ `resolve` 缓存过程高度，
避免池循环二次 `processHeightAtBlock`。同窗实测 region 求解 55.4s→36.9s→23.6s
（`(942,712)` 窗 region(1,1) 26.7s，region(2,1) 13.7s）。
