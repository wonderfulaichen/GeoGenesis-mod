---
编号: R008
状态: 🔨 P2/P3 已落地（实机修复高度/底座/树木避让；地表单体结构与要塞环探针；门控配置化；实机方块验收与单体整平；湿地群系可达性与浅水水面）
建立: 2026-12-21
最后核实: 2026-12-22
---

# R008 结构生成与放置接管（盘点 + 设计 + P2）

> **定位**：对应 [C001 用户需求总表](../C001-用户需求与设计口径总表.md) 六大核心职责里的
> 「结构生成（建筑放置位置）」。**建筑本体继续复用原版结构生成，未新增方块/物品**。

## 一、盘点方法

- 探针：`gradlew runStructureAuditProbe -PprobeArgs="seed,sizeBlocks[,centerX,centerZ]"`，
  纯 Java 读取原版 `client-extra.jar`（`worldgen/structure_set` / `structure` /
  `tags/worldgen/biome`），还原原版随机散布候选点，在 `GeoGenesisTerrain` + `BiomeClassifier`
  上输出地形画像与门控判定。
- 只读、不生成区块；`concentric_rings`（要塞）与 `pillager_outposts` 村庄排除区未建模。
- 采样：seed 12345、2、42（4096 块见方）；暗林等局部窗口用第三/四参数指定中心。

## 二、盘点发现

### 2.1 陆地结构落在陡坡 / 山地（原版只看群系）

seed 42 / 4096：`villages` 4 个 `biomeOK` 中 2 个坡度超过 0.17/0.39；`trail_ruins` 唯一点在
陡坡（0.858）；`desert_pyramids`/`jungle_temples` 各 1 个落在山地。原版 jigsaw 的
`terrain_adaptation` 会在陡坡强行整平/埋入，观感与地质地形冲突。

### 2.2 海洋结构缺海底几何条件

`ocean_ruins`/`shipwrecks` 原版通过群系标签后可落在起伏海底（seed 42 海底坡度最高 0.32+）；
需要的是「必须水下 + 海底坡度条件」，而不是按地形名称或硬编码水深上限拒绝（原版结构标签
本就包含深海海水，深海海底废墟是合法生成）。

### 2.3 缺失群系（2026-12-22 二次审计）

原版全部 33 个结构的 `biomes` 标签并集共需 **60 个群系**。2026-12-21 先补了
`dark_forest`（→林地府邸）与 `deep_dark`（→远古城市），2026-12-22 又按结构标签补齐 13 个
主世界群系：

`bamboo_jungle`、`cherry_grove`、`eroded_badlands`、`flower_forest`、`ice_spikes`、
`mangrove_swamp`、`old_growth_birch_forest`、`old_growth_pine_taiga`、
`old_growth_spruce_taiga`、`stony_shore`、`sunflower_plains`、
`windswept_gravelly_hills`、`wooded_badlands`。

分类来源均走既有气候/地形/岩性/噪声机制，并为变体加稀有门控，不硬改普通地形：
- 丘陵雨林→竹林；亚高山温带林→樱花林；丘陵沙漠（噪声）→侵蚀恶地；台地恶地（噪声）→疏林恶地；
- 钙质母质森林→花林、钙质平原→向日葵平原/草甸；极冷冰原→冰刺平原（稀有）；
- 热湖泊→红树林沼泽；高原森林→老龄桦林；高原/丘陵针叶林→老龄松/云杉林；
- 冷非冻海滩→石岸；风袭丘陵（噪声）→风袭砾石丘陵。

**当前仍缺 8 个**：
- 下界/末地 7 个（`nether_wastes`、`crimson_forest`、`warped_forest`、`soul_sand_valley`、
  `basalt_deltas`、`end_highlands`、`end_midlands`）——本生成器只管主世界，不影响主世界结构；
- `mushroom_fields`——孤岛类稀有群系，当前地形系统无对应语义，**明确不伪造**。

## 三、设计（2026-12-22 按用户纠偏重构）

### 3.1 原则

- **不按结构名称/地形类型名写死**：删除 `MOUNTAINS/VOLCANO/SUBMARINE_RIDGE` 等黑名单；
- 门控输入改为原版结构自身元数据：`structure.type()`、`terrain_adaptation`、`step`、
  `ShipwreckStructure.is_beached`，由应用层 `StructurePlacementAdapter.traitsOf()` 提取；
- 只做几何/物理条件（是否水下、坡度、最低水深）；**不设水深上限**；
- 地表自适应结构按坡度分档给规模百分比，用原版 `JigsawStructure.CODEC` 复制更小 `size` 的临时副本生成完整连通的小规模结构，再挂回原注册结构；
- 地下/埋藏结构（`bury` / `underground_*` / `strongholds`）不参与地表坡度门控。

### 3.2 分层

- **核心（纯 Java）**：
  - `StructurePlacementRules`：`Traits` → `Domain`（`LAND_ADAPTIVE / OCEAN_FLOOR / BEACH / BURIED / UNMANAGED`）+ 阈值；
  - `StructureSuitability`：`Traits + Profile → Verdict(allowed, reason, scalePercent)`。
- **应用层**：
  - `StructurePlacementAdapter`：采样候选点（中心 + ±8/±16 共 9 点 `sampleCellLight`），
    调用核心判定；通过后复用原版 `Structure.generate`；
  - `scaledJigsaw`：按 `scalePercent` 用原版 `JigsawStructure.CODEC` 复制更小 `size` 的临时副本；不改注册表、不裁剪 pieces，生成后把 pieces 挂回原结构；
  - 挂在覆写的 `GeoGenesisGenerator.createStructures`（无 Mixin）；开关
    `-Dgeogenesis.structurePlacementGate=false`（默认开）。

### 3.3 已落地规则

| Domain | 触发元数据 | 判定 |
|---|---|---|
| `LAND_ADAPTIVE` | `jigsaw` + `beard_thin/beard_box` + 地表 step（村庄、掠夺者前哨等） | 非水/非湖；MC 体素尺度三档（2026-12-22 按用户反馈放宽）：平均≤0.58 且最大≤0.80（约 30°/39°）→ 100%；≤0.80/≤1.00（约 39°/45°）→ 75%；≤1.00/≤1.20（约 45°/50°）→ 55%；超过才拒绝。**30° 仍按完整规模生成**。规模用原版 `JigsawStructure.CODEC` 复制更小 `size` 的临时副本生成，保证结构完整连通 |
| `OCEAN_FLOOR` | `ocean_ruin`、`ocean_monument`、非搁浅 `shipwreck` | 必须水域/非湖；水深 ≥1.5（无上限）；海底平均坡度≤0.35、最大≤0.65（约 19°/33°，MC 尺度放宽）；不禁任何地形名 |
| `BEACH` | `is_beached=true` 的 `shipwreck`、`buried_treasure` | 非水/非湖；平均坡度≤0.45、最大≤0.75（约 24°/37°） |
| `LAND_SURFACE` | 非 jigsaw + `step=surface_structures` + 无 `terrain_adaptation`（沙漠神殿/丛林神庙/雪屋/沼泽小屋/林地府邸等） | 非水/非湖；平均坡度≤0.40、最大≤0.65（约 22°/33°，无 beard，比村庄保守）；不缩放（无 jigsaw size）。`ruined_portal` 因单 type 含地下/山体/海底/地表多 setup，保持 `UNMANAGED` |
| `BURIED` | `step=underground_*`/`strongholds` 或 `terrain_adaptation=bury/encapsulate`（含 `step=surface` 但 `bury` 的要塞） | 放行（地表坡度不参与，交给原版 bury/地下生成） |
| `UNMANAGED` | 其它结构 | 放行（不臆测） |

### 3.4 配置化（2026-12-22）

- 配置屏新增「结构放置」页（`PanelLayout.Tab.STRUCTURES`，域 `ConfigKeyCatalog.Domain.STRUCTURE`），
  3 个键位于 TOML `Structures` 段：
  - `structurePlacementGateEnabled`（默认 true）：门控总开关；关闭后交回原版放置；
  - `structureSlopeTolerance`（默认 1.0，0.25–2.0）：统一乘在各类结构坡度上限上（越小越严格）；
  - `structureOceanMinDepth`（默认 1.5，0–16）：海洋结构最小水深。
- 纯 Java 消费点为 `StructureGateTuning`（`StructurePlacementRules.forTraits` 实时读取），
  应用层 `GeoGenesisGenerator.refreshStructureGate()` 在世界加载与配置屏「应用」时灌入；
  `-Dgeogenesis.structurePlacementGate=false` 仍作为 A/B 强制关闭开关保留。
- 新键已登记 `GeoGenesisConfig`（`[BOTH]`）、`ConfigKeyCatalog`、`KeyText`、`DomainPanel` 分组；
  只影响新生成区块。`runConfigKeyGuardProbe`（92 键 LIVE）与
  `runConfigPanelCoverageProbe`（16 页签 / STRUCTURE 3 键）均 PASS。

## 四、验证记录

### 4.1 实机反馈修复（2026-12-22 晚）

- **高度**：`getBaseHeight` / `getBaseColumn` 改用 `floor(h)+1`（MC first-free 口径），
  与 `fillTerrainColumn` 的 `surfaceY = floor(groundY)` 对齐。旧 `round(h)` 在 h 小数
  ≥0.5 时会比真实地表高 1 格；改成 `round(h)+1` 仍会错半格，故直接按 floor。
- **村庄底座**：自定义生成器没有 `NoiseBasedChunkGenerator` 的 `Beardifier`，原版
  `beard_thin/beard_box` 从未生效。`fillFromNoise` 取完 `Cell[]` 后新增
  `applySurfaceStructureFoundations`：只取 `step=surface_structures` 且
  `terrain_adaptation != NONE` 的结构中 `projection=RIGID` 的 `PoolElementStructurePiece`，
  目标地面 `box.minY + groundLevelDelta - 1`（即模板底部所在地表 Y），按 piece 包围盒
  内权重 1、外 12 格 smoothstep 收敛到目标地面；水/湖列跳过，道路（TERRAIN_MATCHING）
  与地下结构不参与。
- **树压村庄**：`placeCustomTrees` 收集当前 chunk ±1 范围内 3×3 chunk 的
  `STRUCTURE_REFERENCES`，用 `WorldGenRegion.getChunk(..., require=false)` 安全解析 start
  （越界返回 null，不触发异常），对 start 去重后取各 piece 的实际包围盒；树的完整
  bbox 与任一 piece 相交就跳过整棵树。不用 start 的 inflated bbox（避免村庄外多一圈
  无树带）；树冠跨 chunk 也能避让邻 chunk 的结构。
- **诊断**：`-Dgeogenesis.structureDebug=true` 时输出 `[STRUCTURE] foundation/trees`，
  便于实机核对 `boxes / modified / maxDelta / placed / avoided`。
- **验证**：用 `--quickPlaySingleplayer` 进入全新 seed 42 测试世界并传送到村庄
  (-3768, -4040)。`chunk(-236,-253)` 日志：`foundation boxes=35 modified=256 maxDelta=0.88`、
  `trees boxes=141 placed=0 avoided=2`；截图目检房屋落在完整石质底座上、村内无树穿插，
  村外森林保留。`compileJava` / `compileDiagnosticsJava` / `runStructurePlacementGateProbe` /
  `runBiomeAdditionProbe` / `runConfigKeyGuardProbe` / `verifyBaseCore` 全部通过。

### 4.2 既有验证记录

- `gradlew build` → `BUILD SUCCESSFUL`。
- `gradlew runVillage3DProbe` → 生成 `build/village3d/village_compare.png`（100/75/55/拒绝四档，原版 jigsaw 实际 pieces）与 `village_slope_profile.png`（坡度角度剖面）。
- `runStructurePlacementGateProbe` → `STRUCTURE GATE PASS`（元数据→域、坡度三档、
  太陡拒绝、bury/underground 放行、海洋无水深上限/无地形名黑名单、beached 分支）。
- `runBiomeAdditionProbe` → `BIOME ADDITION PASS`（深暗带 + 暗林 + 13 个新群系逐个合成回归 +
  真实气候扫描出现暗林）。
- 结构审计（2026-12-22 最新规则）：
  - seed 42 / 4096（放宽后）：`villages` 4 个 biomeOK 全部按 100% 放行；
    `trail_ruins` 唯一点（坡度 0.858）按 `bury` 放行；`ocean_ruins` 65/80 放行；
    `shipwrecks` 46/59 放行；`ancient_cities` 65/112 个 `deep_dark` 候选放行；
    `pillager_outpost` 1 个按缓坡 75% 放行。
  - seed 2 / 4096（放宽后）：`villages` 2 个均按 100% 放行；`ocean_ruins` 80/80 放行；
    `shipwrecks` 53/56 放行（3 个仍因海底坡度过陡/过浅拒绝）；`trail_ruins` 4/4 放行；
    `ancient_cities` 72/111 放行。
  - 暗林区域窗口（seed 42 / 8192 / 中心 -3200,-9600）：`woodland_mansions` 2 个 `dark_forest`
    候选通过（群系补齐后仍可命中）。
- 相关既有检查：`verifyBaseCore`（核心 171 文件独立编译 / 白名单 66）、
  `runWorldSeedLifecycleProbe`、`runBiomeFormProbe`、`runCaveShapeProbe`、
  `runCaveBiomeProbe`、`runConfigKeyGuardProbe` 全部 PASS。
- ✅ 全量 `runWorldgenGate` 于 2026-12-22 全部 PASS（31 任务/6m39s；详见 §4.4）。

### 4.3 P3 扩面（2026-12-22 晚）

- **规则扩面**：新增 `LAND_SURFACE` 域（阈值 avg≤0.40 / max≤0.65，陆上放行、不缩放），
  覆盖无 `terrain_adaptation` 的非 jigsaw 地表单体结构（沙漠神殿/丛林神庙/雪屋/沼泽小屋/
  林地府邸）；`stronghold`（JSON 为 `step=surface_structures` + `terrain_adaptation=bury`）
  改归 `BURIED`，不再走地表坡度门控；`ruined_portal` 多 setup 复合类型保持放行。
- **要塞环探针**：`StructurePlacementAuditProbe` 支持 `concentric_rings`：按原版
  `ChunkGeneratorStructureState.generateRingPositions` 的随机序列（含 `fork()` 消耗）
  复刻 ring 锚点，再在本项目群系分类器上按 `findBiomeHorizontal` 的 quart 网格在 ±112 格内
  找 `preferred_biomes`（取搜索路径首个命中，属审计近似；未命中按原版退回环锚点）。
- **验证**：
  - `runStructurePlacementGateProbe` → `STRUCTURE GATE PASS`（补 5 类地表单体结构
    缓坡放行/陡坡拒绝/水域拒绝、stronghold→BURIED、ruined_portal→UNMANAGED）。
  - 审计 seed 2 / 4096：`desert_pyramids` 1/1 放行、`jungle_temples` 5/5 放行、
    `villages` 3/3 放行（100%×2、75%×1）、`strongholds` 128 个 ring 候选全部按 BURIED 放行；
    seed 42 / 4096：`strongholds` 128 个 ring 候选全部放行。
  - `compileJava` / `compileDiagnosticsJava` 通过。
- 仍未接管：`ruined_portal`（多 setup 复合）、`mineshaft`/`fortress` 等地下结构（走 BURIED/原生）；
  `mushroom_fields` 等稀有群系仍按原口径不伪造。

### 4.4 门禁恢复（2026-12-22）

- `runLifecycleChainProbe` 原 91.0% 失败项经分解全部是「溢流湖出口下泄后进入另一座内流湖」：
  旧分类按首个湖是否有溢出来判缺陷，把已经到达内流湖（合法终端，水在第二座湖就地消纳）
  的链误计为「溢流湖无出口」。已新增独立合法终端 `overflowToEndorheic`，不改变任何阈值；
  修正后 seed 9139912035078620160 / 窗口 (-34600,-31000) 合法终止率 14073/14073 = 100.0%，
  `runLifecycleChainProbe` PASS。
- `runP1CellRenderProbe` 的冻结输入 `tools/p1-frozen-input.toml` 落后于现行 spec（缺本批
  `Structures` 段及既有 `Performance` 段）；用 Forge 自身 `ConfigAlignProbe` 对齐补齐后，
  P1 高度资产 SHA 逐位不变，`P1 CELL PASS`。
- 最终 `runWorldgenGate`：BUILD SUCCESSFUL（31 actionable tasks，全部探针/核心纯度/配置覆盖通过）。

### 4.5 实机方块验收与 LAND_SURFACE 整平（2026-12-22 夜）

- **验收工具**：新增独立验收客户端配置 `gradlew runStructureInspect`
  （`StructureBlockAcceptance`，隔离支线、不打包进生产 jar）。
  自动新建世界（`-PinspectSeed=`，默认 2）或加载已有存档（`-PinspectWorld=<levelId>`），
  用原版 `findNearestMapStructure` 找目标结构（`-PinspectTargets=` 可过滤，
  默认 `desert_pyramid,jungle_pyramid,igloo,swamp_hut,mansion`），
  把结构 bbox 内 chunk 强制 `ChunkStatus.FULL`，读取真实 `BlockState` 与
  `GeoGenesisTerrain` Cell 高度，输出每结构的 `terrainTop relief / contact / gapColumns /
  maxGap / noBlockAbove` 与 gap 列方块样本到工作目录 `structure-inspect-report.txt`。
  `gapColumns` 包含中空房间/穹顶/屋顶，必须结合 `terrainTop` 高差与方块样本判断是否悬空。
- **发现问题**：P3 的 `LAND_SURFACE` 结构没有原版 beard，且最初只给 jigsaw 结构做了
  底座整平，导致沙漠神殿 footprint 地表高差 12 格、林地府邸高差 11 格，出现半埋/悬空；
  坡地上雪屋、丛林神庙也有同类问题。
- **修复**：`GeoGenesisGenerator.applySurfaceStructureFoundations` 扩展到
  `LAND_SURFACE` 单件结构：对每个 `StructureStart` 用其 bbox 的 3×3 网格取确定性 B 高度
  （`sampleHeightNonBlocking`，不读 chunk 缓存）floor 均值作为统一目标地面，权重 1 /
  外 12 格 smoothstep 整平；水/湖列仍跳过。目标值只依赖结构 bbox 与种子，跨 chunk 一致。
- **实机方块结果（seed 2，整平后重生成区域）**：
  - 沙漠神殿：`terrainTop min=118 avg=118 max=118 relief=0`，
    `columns=441 contact=441 gapColumns=0 noBlockAbove=0`，`pieceY=[119..133]`；
  - 丛林神庙：`terrainTop 全 147 relief=0`，`columns=174 contact=174 gapColumns=6
    noBlockAbove=0`；6 列为中空室内/顶棚，接触列均落在地表；
  - 林地府邸：`terrainTop 全 149 relief=0`，`columns=1213`；`leaves=456/logs=6366`
    经模板扫描确认来自府邸模板自身的 dark_oak 原木/树叶（模板 73 个，含
    dark_oak_log=24、dark_oak_leaves=3），不是树穿插；
  - 雪屋（rad 40，chunk(399,-669)）：`terrainTop 全 147 relief=0`，
    `columns=56 contact=34 gapColumns=6 maxGap=2 noBlockAbove=16`，6 列为雪屋穹顶内部，
    `pieceY=[147..151]`；
  - 沼泽小屋：seed 2 / 42 / 12345 审计均 `swamp_huts biomeOK=0`，实机搜索也找不到。
    根因不是门控拒绝，而是当前 `BiomeClassifier` 的 `SWAMP`/`MANGROVE_SWAMP` 只在
    `TerrainClass.LAKE` 分支产生，而 `TerrainClass.LAKE` 属于当前结构性不可达类型
    （`dominantFromWeights` 从 ordinal 8 的 `PLAIN` 起搜索，LAKE ordinal 5），
    全仓无赋值点 ⇒ 沼泽群系实际不生成，沼泽小屋无落点。这是既有群系可达性问题，
    本轮未伪造沼泽群系；要实机出现沼泽小屋需另行设计湿地群系/地形类型。
- **验证**：`compileJava` / `compileAcceptanceJava` / `compileDiagnosticsJava`、
  `runStructurePlacementGateProbe`、`runBiomeAdditionProbe`、`runConfigKeyGuardProbe`
  （92 LIVE）、`runConfigPanelCoverageProbe`（16 页签 / STRUCTURE 3 键）、
  `verifyBaseCore`（核心 172 文件）全部 PASS；完整 `runWorldgenGate` BUILD SUCCESSFUL（31 actionable tasks，6m59s），确认整平改动与既有门禁兼容。

### 4.6 湿地群系可达性与浅水水面（2026-12-23）

- **根因**：`SWAMP`/`MANGROVE_SWAMP` 只从不可达的 `TerrainClass.LAKE` 产生，沼泽群系
  与沼泽小屋实际不存在。按参考 FreeTerraForged 的“低地 + 成斑块”观感与 Wegener 的
  “湿地需真实水面”结论，分两步补齐：
- **B 场湿地潜力（核心）**：`BaseWorldSampler.wetlandPotential` 计算连续
  `wetland ∈ [0,1]`：低海拔陆上平原（`e < 0.28` + `PLAIN` 权重）× 高湿/高降水 ×
  非严寒 × **域扭曲 + 两级噪声**（宽 `wetlandNoise` Simplex 505 控制分布、细
  `wetlandDetailNoise` Simplex 506 破碎边缘）斑块；经 `BaseColumn`/`MorphCellAdapter`
  传入 `Cell.wetland`。`BiomeClassifier.wetlandVariant` 在 `wetland >= 0.03` 时映射
  `temperature > 0.50 → MANGROVE_SWAMP`，否则 `SWAMP`。不改高度，`runP1CellRenderProbe`
  仍 PASS；预览磁盘缓存新增 `wetland` 字段（VERSION 5，`SCHEMA_VERSION` 224）。
- **浅水水面（完整管线）**：`GeoGenesisTerrain.applyWetlandWater` 在
  `riversEnabled` 时对 `wetland >= 0.45` 的内陆低地列下挖 1 格（`>=0.75` 为 2 格），
  写入 `riverType=1`/`riverSurfaceY` 复用既有落块水柱；`writeWetlandSurface` 同步
  `SurfaceTile` 水面/深度/类型，保持 3D 预览与实机一致。保留 `riversEnabled=false`
  的冻结 P1 高度资产不变。
- **验证（seed 42）**：
  - 气候扫描（200 wu 网格，land=2359）：`swamp=35`（1.5%）、`mangrove_swamp=45`（1.9%），
    `wetland>=0.45` 20 格；`runBiomeAdditionProbe` PASS（含合成沼泽/红树林/非湿地对照）。
  - 预览图（`runPreviewMapProbe ... x wetland`）：3072 块总览中沼泽从“连续低地带”
    变为大小不一的散布斑块，符合低地湿润区成斑块的地理观感。
  - 结构审计 seed42 / 中心 (-8000,-10000) / 4096：`swamp_huts` 60 候选、`biomeOK=5`、
    门控 `accepted=5`。
  - 实机方块（`runStructureInspect -PinspectOriginX=-8000 -PinspectOriginZ=-10000`）：
    命中 `swamp_hut` chunk(-522,-668) locate(-8352,-10688)，`terrainTop` 全 120 /
    relief=0；4 根 `oak_log` 立柱从 y=121 落到 y=120 沙地，地板 y=123，水面 y=121；
    周围 ±64 格：`water=8261`、`lily_pad=323`、`seagrass=839`、`sugar_cane=15`
    ⇒ 睡莲/海草/甘蔗三类原版沼泽水生内容均已在实机方块中存在（甘蔗为稀有边缘特征）。
  - 完整 `runWorldgenGate` 在最终代码上 BUILD SUCCESSFUL（31 actionable tasks，7m27s）。

### 4.7 海滩群系可达性（2026-12-23）

- **根因**：`TerrainClass.BEACH` 当前结构性不可达 ⇒ `BiomeClassifier` 的 `case BEACH`
  分支实际是死代码，`beach`/`snowy_beach`/`stony_shore` 群系不出现；
  审计 `buried_treasures biomeOK=0`，搁浅沉船同样依赖海滩落点。
- **修复**：不改高度、不复活 `TerrainClass.BEACH`；`BiomeClassifier.beachVariant` 在
  群系层用 B 场几何判定：`terrainType == PLAIN` 且 `e ∈ (0, 0.03]` 判定为海岸带，
  按 `temperature` 映射 `<-0.6 → SNOWY_BEACH`、`<-0.2 → STONY_SHORE`、否则 `BEACH`；
  放在 `pickLandKey` 最前（优先于湿地/变体）。`surfaceOf` 为 `BEACH` 返回 SAND
  （`SNOWY_BEACH` 已有；`STONY_SHORE` 已有 GRAVEL）。`SCHEMA_VERSION 225`。
- **验证（seed 42）**：
  - `runBiomeAdditionProbe` 合成：`beach` / `snowy_beach` / `stony_shore` / 内陆 e=0.05
    对照全部 PASS；真实扫描（200wu 网格，land=2359）：`beach=15`、`snowy_beach=8`、
    `stony_shore=2`（海滩族不泛滥）。
  - 结构审计 seed42 / 4096：`buried_treasures` 681 候选、`biomeOK=4`、门控
    `accepted=4`（`biome=beach`）；`shipwrecks` 110 个海洋候选仍全部放行；
    `shipwreck_beached` 本窗口无候选（随机散布密度低，不影响分类）。
  - 完整 `runWorldgenGate` 在最终代码上 BUILD SUCCESSFUL（31 actionable tasks，8m12s）。

## 五、后续

- 实机目检剩余地表结构（沙漠神殿/丛林神庙/雪屋/沼泽小屋/林地府邸）在缓坡与陡坡上的观感；
  沼泽群系可达性与浅水已补（§4.6），后续可继续观察甘蔗/沼泽树密度；
- P3 后续：评估 `ruined_portal` 是否按 setup 细分；必要时补其他原版结构的 3D 预览；
- 配置化已完成（见 §3.4）；后续若需要更细粒度阈值（按结构类别分别调），可再拆键；
- P4：模组结构接管（用户已明确暂缓）。
