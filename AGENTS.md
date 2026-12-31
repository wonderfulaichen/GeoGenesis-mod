# AGENTS.md — GeoGenesis Mod

> Minecraft Forge 1.20.1 模组，自定义 `ChunkGenerator` + `BiomeSource`，程序化生成地形，按气候驱动生物群系。
>
> **本文是项目级规则与速览**（稳定内容）。**水文系统的全部当前事实见 [`docs/reference/HYDROLOGY.md`](docs/reference/HYDROLOGY.md)**。
> 历史开发笔记（逐日「当前工作焦点」，1100+ 行）已归档到 `_archive/hydrology/AGENTS-historical-2026-10-05.md`（只读）。
>
> ⚠️ **历史教训**：那份旧 `AGENTS.md` 因为混入大量逐日笔记，长期落后于代码
> （曾写「`CACHE_SCHEMA_VERSION` 当前 69」而代码已到 72；写「域扭曲已启用 40」而实际回退为 0）。
> ⇒ **本文只写稳定内容；会变的数字一律写「以代码常量为准」并指路。**

## 开发场配置

- Gradle / JDK 装在 D 盘。运行 Gradle 需要 **Java 21**。
- Gradle wrapper：`gradlew.bat`（Windows）/ `gradlew`（Unix）。
- 工作区 = 仓库根 `D:\Office software\Development Project\GeoGenesis-mod`（**不是** mdk 目录）。

## 关键命令

```bash
gradlew.bat build              # 编译 + 打包 jar
gradlew.bat runClient          # 启动 Minecraft 客户端
gradlew.bat runServer          # 启动服务器
gradlew.bat runData            # 数据生成（输出到 src/generated/resources/）
gradlew.bat runPreview --args=12345   # 独立预览窗口（纯 Java，不启动 MC）
gradlew.bat runWorldgenGate    # 纯 Java 世界生成门禁（纳入的探针任一 FAIL 即构建失败）
gradlew.bat runMcRuntimeGate   # MC 运行时整链门禁（headless dedicated server，seed 42，3x3 FULL）
gradlew.bat runConfigEffectProbeAll # 全部配置键有效性（默认 8 子批并行；~7min）
gradlew.bat runFullGate        # 三门禁合集：runWorldgenGate + runMcRuntimeGate + runConfigEffectProbeAll
gradlew.bat verifyBaseCore     # 纯 Java 核心纯度检查（核心不得依赖 MC/Forge；已入门禁）
```

### ★ 实机性能诊断（查"加载变慢"用这个）

```toml
# config/geogenesis-common.toml
worldgenProfilerEnabled = true      # 打开全流程诊断
worldgenProfilerEveryChunks = 200   # 每 200 块打一次滚动汇总
```

输出看 `logs/latest.log` 的 `[WGP]` 行，或运行目录下 `geogenesis-wgp.txt`（UTF-8，避免终端 GBK 乱码）。

**为什么必须用它**：既有的 `[PERF-TERRAIN]` / `[PERF] fillFromNoise` 只在**超阈值**（50/100ms）时打印
⇒ 快的块完全没有记录、看不到分布；且 `applyBiomeDecoration`（树/草/矿）与 `applyCarvers`（洞穴）
**此前零插桩**。profiler 输出 次数/总耗时/均/P50/P95/max/占比 + 最慢块 Top8。
**默认关闭、零开销、产出逐位不变**（不消费随机数）。

**tile 级分段**：`gradlew runTileStageProbe`（生产 `ParticleTile.build`，`-Pjfr` 可同时录 JFR）
打印 B 输入 / 侵蚀核 / 表面装配三段耗时。2026-12-13 实测：单 tile 5.56s → 2.40s，
B 输入 4.18s → 1.08s。2026-12-14 CPU 效率轮：JFR 分配 92.8% 来自 `Long` 装箱，
换 `LongObjectCache`；`cellConst` 对称坐标哈希冲突造成 918 万 miss，修后构造期 19.4s→5.5s；
单 tile 分配首块 392MB→137MB、后续 111MB→28–30MB。`deltaSha=1cee464e…` 逐位不变（当时基线；schema 251 后当前值 `53295cd9…`）。

**并发口径**：`gradlew runRegionCpuProbe -PprobeArgs="cx cz size [workers]"` 打印
提交 tile / 进程 CPU / 墙钟 / 并行度。实测 16 worker 已过收益拐点（768²：8 worker 93s CPU、
16 worker 156s CPU，墙钟只快 1.73×）。2026-12-17 起所有后台计算预算由纯 Java
`ComputeBudget` 统一：默认 `processWorkers = max(2, min(4, cores/2-1))`（14 核=4），
预览/沙盘采样与 `ModelHydrologyProvider` 预热各最多 2，全部 `NORM_PRIORITY-2`；
配置页「性能」页可写 `previewWorkers/hydroSolveThreads/processWorkers/previewChunksPerScan`；
前三个键的 `0` 表示自动（`previewWorkers/hydroSolveThreads=max(1,min(2,cores/4))`，
`processWorkers=max(2,min(4,cores/2-1))`），`previewChunksPerScan` 默认 `128`（范围 16–512，非自动）。
系统属性 `-Dgeogenesis.previewWorkers` / `-Dgeogenesis.modelSolveThreads` / `-Dgeogenesis.processWorkers`
仍可覆盖（用于 A/B）。
⚠ 侵蚀平滑禁止再使用 `IntStream.parallel()` / `ForkJoinPool.commonPool`：多个 tile 同时在
`ProcessRuntime`/`TerrainPool` 上运行时会在 14 核机器上叠加 13 个公共池线程，已实测吃满全部核心；
侵蚀 tile 级并行由上层线程池负责，平滑阶段保持当前线程顺序执行。

⚠ `V2InfiniteCrustField` 构造期分位标定仍约 5–6s（原 18–19s）；**不能直接 `parallel()`**：
曾实测 19.4s→4.5s 但 `deltaSha` 改变（共享缓存竞态未审计），已撤回；动它必须先做
大陆/构造场线程安全审计，并以 `runErosionDeltaHashProbe` 守住当前 `deltaSha`（schema 251 = `53295cd9…`）。

**整链口径（2026-12-14，详见 R005/R006）**：
- `gradlew runFullChainProbe -PprobeArgs="seed cx cz n"` 汇总生产 `getChunkCells` 的
  SAMPLE/EXTRACT/HYDRO：25 chunks 冷启动中水文 28.1s、侵蚀 1.4s、采样 0.6s。
- `runHydroPlanProbe` 证明水文首 chunk 约 23s 是 **9 个 region 的侵蚀 tile 并集（676 个）**，
  不是水文公式；3×3 邻区 pass1 的端口依赖整个 region 汇流，不能只算边界带。
- 已落地（逐位不变）：`ContinentField.shellValue` 由内向外 + 保守剪枝（创建世界冷启动
  30.4s→26.2s，−13.7%，`-Dgeogenesis.shellPrune=false` 可关）、`prewarmTiles` 前并行预填
  B block（768² wall −10.7%，`-Dgeogenesis.prefetchB=false` 可关）。
- 侵蚀侧：`runSpawnContributionProbe`（Phase 0 逐滴测量）保留为诊断；
  **q=0.9 均匀留样/regolith 分层实验已按用户 2026-12-23 裁定废弃**，
  `SpawnPolicy`/`SpawnPolicies`/`SpawnKeepAbProbe`/`-Dgeogenesis.spawnKeepC` 已删除，
  生产始终全量保留（R005 仅留 Phase 0 记录）。
- `runOnDemandBProbe`：按需 `exactP` 的 B 缓存 evaluations 等于唯一格数（无重复计算），
  B 非瓶颈；tile 内部 CPU 热点是 `GrainTracker.erode`。
- 调度设计见 [`docs/requirements/R006-streaming-scheduler.md`](docs/requirements/R006-streaming-scheduler.md)（📋 方案稿，未实现）。
  ⚠ 不要在没有实测前重提“扩散式/相邻优先调度”：B 缓存已无重复，对 B 无收益。


## ★ 三层架构（2026-11-21 重申；动结构前必读）

> 用户要求：「**要将能分离 MC 的内容都尽量放到纯 Java 环境。**
> 模组有核心层、应用层。核心层就类似一个支持流式地形建模的软件，MC 就是应用层、是投影落地的。」
>
> 完整表述见 [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](audit/geology/GeoGenesis-需求对齐基线-20261121.md) §一·五；
> 原始依据见 [`audit/geology/GeoGenesis-R0-core-boundary-20261105.md`](audit/geology/GeoGenesis-R0-core-boundary-20261105.md) §2。

| 层 | 负责 | 不负责 |
|---|---|---|
| **纯 Java 世界核心** | 大陆/地貌、气候、地质材料、物理侵蚀、水文数学、洞穴几何、矿脉规则、阶段结果 | Forge 全局配置、MC 注册对象、UI、存档、MC 区块 |
| **流式运行层** | 区域依赖、共享计算、有界缓存、背压、取消、完成发布 | 另写地形公式；按缓存状态决定权威内容 |
| **应用层** | MC 坐标/高度映射、材料/群系映射、落块/注册/配置/存档；预览与导出 | 另造侵蚀/水文；重做原版已有结构装饰 |

依赖方向 **应用 → 运行层 → 核心**。核心可保留结果透明的局部缓存。

**守护方式：`gradlew verifyBaseCore`（已纳入 `runWorldgenGate`）。**
不拆 Gradle 多模块；用「自动扫描 worldgen/ + 应用层白名单 + 真实编译」守边界。
2026-12-28 实测（legacy-320 分支移除 + `SurfaceBlockProjector`/`ColumnFacts` 后）：核心 167 文件可仅用普通 Java 库独立编译通过，白名单 62 个。

⚠ **已登记技术债**（白名单里标「⚠」的项，迁完应删除）：
`Cell → Climate → ForgeConfigSpec` 链已于 2026-12-25 解耦——`Climate`/`ClimateZone` 改读纯 Java
`ClimateThresholds` 快照（应用层 `ClimateConfigAdapter`/`ClimateConfigEvents` 注入），
`Cell`/`Climate`/`ClimateZone` 已移出白名单。**剩余**：`CellGenerator`/`GeoGenesisTerrain` 仍直读
Forge 配置（白名单 ⚠ 项），待后续迁到适配端；`hydrology/**` 整体属运行层，内部深度互耦，待独立验证。

## 架构速览

| 文件 | 作用 |
|------|------|
| `GeoGenesisMod.java` | `@Mod("geogenesis")` 入口，注册 CODEC；`onClientSetup` 注册预览配置屏 + 颜色重载监听 |
| `GeoGenesisGenerator.java` | 主生成器。`fillFromNoise` 是地形产线入口；`ensureEngine` 注入共享地形到 BiomeSource；`applyCarvers` 调 `CaveCarver`；构造器注入 `VanillaDecorationFilter::filter`（剔除破坏岩层的原版装饰）；`spawnOriginalMobs` 委托原版；`placeCustomTrees` 落自定义树（树底穿过可替换覆盖物取实心地表） |
| `worldgen/generator/VanillaDecorationFilter.java` | 注入给 `ChunkGenerator` 的**过滤版 `generationSettingsGetter`**：① 剔除 9 个会打散 `StratumField` 岩层的原版"岩块团块"特征；② `oreOverrideVanilla=true` 时额外剔除 18 个 `minecraft` 金属矿特征（零 Mixin）。⚠ **多模组兼容**：只剔 `minecraft` 命名空间 |
| `worldgen/terrain/CellGenerator.java` | 地形门面：`sample` 委派 `MorphCellAdapter`，`extractFromTile` 施加侵蚀增量。★ 侵蚀 tile：owner 48wu / halo 40（见 `process/TileGeometry.java`）。✅ 2026-12-25 批次 B-2 已清掉 11-12 残留死字段/方法（`landFactorAt`/`lfEntries`/`terrainEQuick`/`climateRegion` 等），现只保留活链路 |
| `worldgen/core/BaseWorldSampler.java` | ★ **真正的地形采样核心**：持有**唯一生产在用**的 `MorphTerrainSampler` / `TectonicField` / `StratumField` / `PrecipField` / `ClimateRegion`。生产链**共享同一份实例**：`CellGenerator` 创建（`CellGenerator:195`，全限定名构造，搜 `new BaseWorldSampler` 会漏掉）并传入 `ProcessContext`（`ProcessContext:195` 共享重载）；预览 3D 面板与诊断可另建独立实例（单参构造回退）；★ 湿地丘-洼 `wetlandHollow`（`WETLAND_POOLS`，默认开）供块级逃逸高程积水（见 [`docs/reference/HYDROLOGY.md`](docs/reference/HYDROLOGY.md) §二·补4） |
| `worldgen/terrain/UnifiedBaseField.java` + `CrustPropertyField.java` + `BackgroundReliefField.java` | ★ **阶段三统一基底**：大陆多尺度骨架（`ContinentField.productionShell`）→ 连续壳物性（厚度/密度）→ 浮力基底 + 独立 H0。海岸由最终高度过零决定，无 `c` 阈值。详见 [`docs/decisions/ADR-001`](docs/decisions/ADR-001-岸线由最终高度过零.md) |
| `worldgen/terrain/morph/**` | 陆地形态生产链：`MorphCatalog`(18 条目) + `MorphAssembly`(45 票槽/山形遮罩/台地覆盖) + `MorphLandField`(1024wu tile LRU，陆地类型高度) + `MorphOceanAssembler`(海岸剖面/Sea 分类；⚠ 旧三段剖面已于 schema160 退役，生产高度走统一基底) + `MorphKernel` |
| `worldgen/terrain/StratumField.java` | 地层/岩性（纯数据层）。生产实例在 `BaseWorldSampler:45`，不在 `CellGenerator` |
| `worldgen/terrain/TectonicField.java` + `TectonicDeformation.java` | 构造骨架（Voronoi 板块 + 连续加权投票应力）。★ **构造→高度已有三条活通道**（2026-11-13~17 接线，详见结构事实 §一与 [`audit/geology/GeoGenesis-模组结构核查-20261118.md`](audit/geology/GeoGenesis-模组结构核查-20261118.md)）：`CrustField` 海床基准 / `TectonicTrend` 陆地趋势 / `OceanFeatures` 洋中脊·海山·弧沟。`elevationOffset` 仍探针专用；形变 `TectonicDeformation.offset` 仍未接生产 |
| `worldgen/terrain/HeightCurve.java` | `e ↔ Y` 的唯一生产换算（`heightFromE`）。⚠ 陆侧吃 `verticalScale`（默认 v2 约 413 格/e），海侧不吃（127 格/e），两者不对称；预览已委托同一 `HeightCurve`（`PlanePainter`/`PreviewDisplay`/`TerrainPreview`） |
| `worldgen/terrain/TerrainScale.java` | ★ **高度路径阈值统一契约（纯 Java）**：`COAST_SLOPE_BAND_E`、`SEA_ATTEN_DEPTH_E/PER_STEP`、`SHORE_BAND_BLOCKS`、`SEABED_MARGIN_E`、`MORPH_GATE_*`、`LAND_WEIGHT_*_E`、`INLAND_SEA_FLOOR_OFFSET_RAW` 等集中登记；名字带 `_E`/`_BLOCKS`/`_RAW` 单位。新增高度/水文/侵蚀阈值先登记于此，禁止在业务类里写裸数字；`verifyTerrainScale`（已入 `runWorldgenGate`）静态守卫受管文件的 `*_E`/e 阈值常量必须引用 `TerrainScale`/`MorphScale`（纯 morph 内核对保持零父包依赖，用 `MorphScale`），带自测负控 |
| `worldgen/terrain/HeightProfile.java` + `worldgen/generator/WorldHeightSettings.java` | 世界纵向范围（世界底/顶、海平面、自然地表边界）。2026-12-17 起 `seaLevel/minY/maxY` 是 `MORPH_ONLY` 真实新建世界设置（0=自动对齐），应用层 `PerformanceSettings`/`WorldProfileDatapack` 写入 `dimension_type` + world preset 数据包；已有世界只读存档中的 profile。★ 2026-12-25 起 legacy-320 分支已删除，所有 profile 统一 V2 高度映射（大陆 `worldMaxY` 预算 + 海岸斜率积分 + 地表包络收束） |
| `worldgen/erosion/ErosionEngine.java` | 液滴水力侵蚀（SimpleHydrology 型，物质守恒）+ `cascadeLocal` 塌落。★ 2026-12-26：`erodeSpeed` 参数量化还原为 `effD = RELAX_RATE * (erodeSpeed / 基准尺度速率)`，让 `erosionStrength`/`erosionErodeMul` 真正生效；默认（1.0/1.0）逐位不变 |
| `worldgen/hydrology/**` | **水文：见 [`docs/reference/HYDROLOGY.md`](docs/reference/HYDROLOGY.md)**（生产唯一链 / 正典规格 / 铁律）|
| `worldgen/cave/CaveShape.java` + `CaveCarver.java` | 洞穴几何（零 MC 依赖纯函数）+ MC 适配器。三层配合：空腔 + 层调制 + 隧道 |
| `worldgen/ore/OreVeins.java` | 矿脉纯函数：成矿带 2D 门控 + 宿主岩/深度带 + 3D 等值面。⚠ per-ore 旋钮 = `Ore.richness`，**矿量 ∝ richness²** |
| `worldgen/climate/**` | 零依赖气候分类（Köppen 简版 / 纬度 / Whittaker / 成土母质）+ `BiomeClassifier`（`classify(Cell)→BiomeClass`）|
| `worldgen/surface/visual/**` | 地表视觉与树木形态（R004）：`GrowthTreeLayout`（8 向像素线枝条/沿枝叶簇/小叶梢/顶冠半格中心封顶）、`StaticTreeLayout`+`TreeGrammar`（A/B 回退）、`CrownShapes`、`LeafDistances`（6 邻域距离 1..7）、`TreeForm`+`BiomeFormResolver`（群系+气候树态）、`TreeSpecies`/`TreeStage`；预览与生产共用 `TreeLayouts.defaultLayout()` |
| `client/preview/**` | 预览 UI（`PreviewDisplay` 游戏内 / `TerrainPreview` Swing / `GeoPalette` 配色中枢 / `ColorMap` 连续色带）。两个窗口都是**应用层**：精确档共用 `CellCache + TerrainQueue → getChunkCells`，大范围共用 `ProgressiveSampler`；参数与缓存键见 `GameConfigSnapshot` / `PreviewCacheKeys`。配置屏 15 页签按「模组内容 / 系统与预览」分组，统一 `UiKit.card` 卡片风格；树木页含面板内 3D 缩略预览（共享固定纹理、场景缓存、只在变化时重绘）；配置屏 `PreviewDisplay` 的缓存统计/清理与预览磁盘历史加载在后台线程，禁止在渲染线程遍历磁盘；独立 `TerrainPreview` 同步加载/落盘是刻意例外 |

## ★ 原版复用边界（动笔写新世界生成内容前先读）

> **本项目已四次重复实现原版已有之物**（岩块团块 / 金属矿 / 紫水晶洞 / 化石）。
> 完整审计见 `audit/reference/原版复用对照审计-2026-09-16.md`（2026-10-28 从被忽略的 `docs/analysis/` 复制入库）。

**判据（决定性）**：`applyBiomeDecoration` 委托 `super`（原版实现）
⇒ **只要某特征在该群系的 `BiomeGenerationSettings` 里，它就一定在生成**。
查证方法：读原版 datapack `data/minecraft/worldgen/biome/<biome>.json` 的 `features[]`。

### 已确认「原版免费提供」——不要再自研
- 植被：树 / 草 / 花 / 藤蔓 / 甘蔗 / 西瓜 / 南瓜 / 发光地衣
- 洞穴装饰：钟乳石 / 石笋 / 洞穴藤蔓 / 发光浆果 / 苔藓（我们只负责**选洞穴群系**）
- 岩浆湖、水/岩浆泉、`disk_sand/clay/gravel`、`underwater_magma`
- 地牢 `monster_room(_deep)`、沙漠水井 `desert_well`
- **★ 原版结构（村庄 / 要塞 / 废弃矿井 / 古城 / 传送门遗迹…）**：`createStructures` /
  `createReferences` / `createState` 在 1.20.1 **均非抽象** ⇒ 我们继承了默认实现，**结构一直在生成**
- **紫水晶洞 `amethyst_geode`**（`LOCAL_MODIFICATIONS` 槽）与 **化石 `fossil_*`**
- `freeze_top_layer`（按群系温度铺雪 / 水面结冰）—— 与本项目海拔雪线互补，二者并存

### 已确认「必须自研」
- 地形本体：`ContinentField` / `MorphTerrainSampler`（`morph/**`：`MorphCatalog` + `MorphAssembly` +
  `MorphLandField` + `MorphOceanAssembler`）/ `CellGenerator` / `HeightCurve`
  > ⚠ **已删除**：`TerrainCharacterField`、`TypeNoiseProvider`、`TypeLandShape`、`SeaBedDetail`
  > （连同整条样条链）随 legacy 地形链一并移除，现仅残留在注释与 `_archive/` 中。
- 地质系统：`StratumField` / `TectonicField` + `TectonicDeformation`
  > ⚠ **2026-11-17 阶段六已接线**：`OceanFeatures`（海山/洋中脊/弧沟，`MorphTerrainSampler:241` 构造）
  > 与陆上火山（`VolcanoRecipe` 覆盖族 → `MorphLandField` overlay）**在生产**。
  > `LandFeatures` 类本身的生产接线是 schema137 **有意撤销**（外挂特征层尺度与类型系统不匹配，
  > 用户裁定为架构错误）——"LandFeatures 没接线" ≠ "火山没接线"。
  > `VolcanicShape` 形状数学被 `OceanFeatures` / `VolcanoRecipe` 共用，在产。
- 侵蚀 `ErosionEngine`（物理粒子，唯一生产路径；入口 `process/ParticleTile.java`）· 水文 `hydrology/*`
  ⚠ 脊-谷条纹骨架 `RidgeValleyErosion` 已于 2026-11-06 按用户裁定暂停并归档到
  `_archive/ridge-skeleton/`（现状：生产只有粒子侵蚀，无骨架层）
- 洞穴几何 `CaveShape` / `CaveCarver`（原版 carver 需 `NoiseChunk`，我们无 `NoiseSettings`）
  · 洞穴群系 `CaveBiomeSelector`
- 气候分类 `climate/*` · 噪声原语 `noise/*`（**有意的重复**：为"零 MC 依赖"，让探针/预览脱离 MC 运行）· 预览 UI

### 复用机制（怎么减 / 怎么加 / 怎么接）
- **减**：`VanillaDecorationFilter` —— 构造器注入**过滤版** `generationSettingsGetter`，
  原版管线自动跳过，**无需重写装饰循环**
- **加**：同一注入点也能**追加**原版特征
- **接**：原版留空/默认处委托原版 API（例：`spawnOriginalMobs`；但 `applyCarvers` **接不了**）

> **用户约束（2026-09-16）**：**不新建任何方块/物品** ⇒ 一切方案只用原版内容或删自研代码。

## ★ 地形与类型系统的结构事实（2026-11-18 核查，动地形前必读）

> 完整证据（含 `文件:行号`）见 [`audit/geology/GeoGenesis-模组结构核查-20261118.md`](audit/geology/GeoGenesis-模组结构核查-20261118.md)
> （**取代 20261112 版**——其五条中两条已被 11-13~17 的构造接线推翻）。
> 此处只列**会让人改错地方的**五条。

1. **构造→高度已有三条活通道**（2026-11-13~17 接线，开关全默认开、各全仓单读取点）：
   ① 海床基准 `CrustField.eBase`（桥接 S2，经 `MorphOceanAssembler` deep 锚）；
   ② 陆地趋势 `TectonicTrend`（会聚 0.17e / 张裂 −0.025e，与类型系统**共用高度预算**，
   经 `MorphLandField` 注入）；③ 洋中脊/海山/弧沟 `OceanFeatures`（构造资格 × 确定性剖面，
   进 deep 锚）。
   ⇒ 改构造效果沿这三条查；`elevationOffset` 仍是探针专用。
   ⚠ "加高程偏置"路线仍是**被否决的**（连锁增强地形雨），预算式 `e = GROUND_E +
   covered·E_SPAN·(1−trend/0.95) + trend` 才是正解。

2. **`CellGenerator` 死区残留**：✅ 2026-12-25 批次 B-2 已清掉（`landFactorAt`/`lfEntries`/`terrainEQuick`/`climateRegion` 等）。
   活的气候链在 `BaseWorldSampler`；不要在 `CellGenerator` 里另铺气候/大陆计算。

3. **生产链共享一份 `BaseWorldSampler`**：`CellGenerator` 创建（**全限定名构造**，搜 `new BaseWorldSampler`
   会漏掉）并注入 `ProcessContext`（`ProcessContext:195` 共享重载）；预览 3D 面板与诊断可另建独立实例。
   ⇒ 改地形覆盖共享构造即可；独立实例由同一构造参数驱动。

4. **类型与几何同源，但「类型→高度」仍不存在**：`typeWeights` 由几何/趋势投影而来，
   从不反馈 `e`。现有同源耦合：趋势→类型（`biasByTrend`）、几何→类型
   （`volcanoGate` / `oceanFeat` 权重竞争）。

5. **海陆类型判据不同源（★ 2026-11-18 核查发现，海洋侧已于 schema154 修复）**：
   海侧 `e` 阈值（−0.08/−0.18）、陆侧 argmax 之外，曾有**第三层分裂**——侵蚀重分类
   （`CellGenerator.classifyTerrain`）的海洋分支用高度硬阈值（ridge>0.05 / seamount>0.02），
   与 schema153 的包络口径冲突 ⇒ 地堑谷底 `SUBMARINE_RIDGE` 被翻回 `OCEAN`。
   **现已统一**：两端共用 `TerrainClass.oceanFromFeatures`（包络/权重式），
   `OceanFeaturesProbe` 新增合成谷底回归 + 逐格同源校验守护（在门禁内）。
   ⚠ P1 高度 SHA **测不到**这类类型口径问题（schema154 后三 SHA 逐位不变）——
   改 `classifyTerrain`/`typeWeights` 必须看该探针。
   另：落块层用绝对 Y vs `seaLevel()`，多口径家族仍在（陆侧无此问题）。

**类型产出真相**：`TerrainClass` 17 个值，生产可达 **10 个**
（11-12 版的 7 个 + `VOLCANO`/`SEAMOUNT`/`SUBMARINE_RIDGE`，2026-11-17 阶段六起）。
仍不可达 7 个：`VOLCANIC_FIELD`（唯一赋点吃恒 null 的 landFeat）、`RIVER`/`LAKE`/`BEACH`
（无注入点 + argmax 从 ordinal 8 起搜，结构性不可达）、`PEAK`/`BASIN`/`SNOW`
（用户决策不独立分类）。⇒ 下游对应分支勿当现状依据。
`Cell.landFeat` 在 src/main **仍恒 null**（`BaseColumn:20` 注释声称它被拷贝是**假的**，
`MorphCellAdapter` 只拷 `oceanFeat`——schema139 已修 oceanFeat 这一半）。

## ★ 地物放置铁律（2026-12-13 用户裁定）

> 用户原话：「放置地物的前提是最终地形已经确定，这就说明地物放置的位置必然是已经确定无缝且已知的。」

**侵蚀 + 水文雕刻之后才是地物阶段**，因此：
1. 树/草/矿/结构装饰的基高、坡向、水深只能读**最终**状态（最终高度图或已完成的 `Cell`）；
   **禁止**读 pre-carve 的 `SurfaceTile.groundY`，也**禁止**按"tile 是否缓存命中"决定放不放。
2. 锚点归属**唯一 chunk**（谁生成谁放置），树冠/枝允许通过 `WorldGenLevel` 跨 chunk 写入；
   **禁止**为了"整棵树塞进同一 tile"而制造无树带，也**禁止**按 chunk 裁剪树冠。
3. 跨 chunk 一致性的正解是「同一确定性函数 + 同一最终输入」，不是每个 chunk 各算一半再裁。

## ⛔ 地质系统硬约束（违反会导致「平行带」伪影，已回归三次）

> 完整推导与历史见旧文档 `_archive/hydrology/AGENTS-historical-2026-10-05.md`。此处只列**禁令**。

1. **`dist`（到板块边界距离）只能用于衰减，绝不能作噪声坐标** ——
   其等值线平行于 Voronoi 边界且绕板闭合成同心环 ⇒ 必然产生平行波纹带。
   守门探针：`runTectonicWaveProbe`（判据 = 法向/切向各向异性比值）。
2. **禁止对噪声做值域量化**（`Math.floor/round` on noise）—— 量化把连续噪声切成阶梯，
   阶梯等值线是一族嵌套闭合曲线 ⇒ "密集波浪状平行细线 / 同心环梯田"。
   同理 `1-|x|` 这类 V 型折痕须用**圆化绝对值** `sqrt(x²+r²)−r`。
3. **禁止用「最近邻配对」定义参与地形合成的场** —— 配对不变区域内场是分片常数，
   配对切换处沿直线网阶跃 ⇒ "笔直长线段 + Y 形交汇"。
   探针铁证：分片常数场的 `P50|∇| ≈ 0`（实测 `7.9e-17`）。
   正解 = **连续加权投票** `stress = Σ w_i·(v_i·û_i) / Σ w_i`（窗口半径须 ≥2 格）。
4. **任何在 `reach` 处硬切换的模糊/混合，必须 smoothstep 渐隐** ——
   `if (v >= REACH) return v; else return blurred(v);` 两分支数值不等
   ⇒ 沿 `v = REACH` 等值线产生阶跃。
5. **原版装饰会把「岩块团块」塞进水平岩层 ⇒ 必须过滤**（见 `VanillaDecorationFilter`）。
   ★ 新增群系 / 改 `BiomeClassifier` 时，**必须复核过滤器仍覆盖新群系的团块特征**。
6. **折叠类算子的禁令**：`|2n−1|` 禁用于地形噪声（频率翻倍 + 梯度恒定 + 折痕等值线成对）。
   正解 = 去掉折叠，地貌语义交给噪声自身多频叠加。

### 可视化守门工具（★ 关键方法论）
```bash
gradlew runTerrainStripePngProbe -PprobeArgs="seed size step ox oz"
```
输出 `build/stripe/`：`hillshade.png`（人眼所见）、`eLand_highpass.png`（去趋势，弱纹理显形）、
`comp_deform.png`、`type_*.png` / `typeHP_*.png`。
- **★ [F] 逐分量梯度排查**：对每个输入分量单独求 `|∇|`，打印 `P99.9/P50` **长尾比**
  （平滑场 ~3~8；含折痕线的场极大）。**这是定位"折痕属于哪个场"的最快路径。**
- **⚠️ 看图陷阱**：`|∇|` 图上**平滑脊的两翼天然呈亮线**（极值在 `d=σ` 处）
  ⇒ "图上有线"**不等于**"有折痕"。判据须配合长尾比 + **线宽**（折痕 1~2px；平滑脊翼 ~35px）。
- **⚠️ 探针不够用**：阈值型探针全 PASS 时用户仍可能看到明显伪影 ——
  它们测"幅度/各向异性"，测不出"值域量化/配对阶跃"。**最终依据只能是渲染图。**

### 缓存版本（改地形产出必做）
**改动地形/水文产出必须升 `PreviewDisplay.CACHE_SCHEMA_VERSION`**，否则预览**静默复用旧磁盘缓存**
→ 表现为"改了没生效"。**当前值以代码常量为准**（常量上方的注释清单是唯一留痕处）。

## ⛔ 开关（`-D`）四条铁律 —— 2026-10-29 用整条左侧水系换来的

> **事故**：`geogenesis.boundaryPorts` 被两处读取，Provider 默认**开**、骨架默认**关**。
> 游戏正常启动不带 `-D` ⇒ 端口半接线，1401² 生产图左带河道 24824→10771，
> **左侧水系成片消失**（还伴随平行直线束）。它毁掉的是"已认可标准图"，且
> `docs/reference/HYDROLOGY.md` 里早就把它记成"开关不一致（未修）"却无人量化 —— 见 §〇bu。

1. **同一属性名，必须只有一个默认值。** 新增/修改开关前先全仓 `grep` 该属性名，
   确认**每一处读取**的默认口径完全一致。两种惯用法只许选一种：
   - 默认**开**：`!"false".equals(System.getProperty(KEY))`
   - 默认**关**：`Boolean.getBoolean(KEY)` 或 `"true".equals(System.getProperty(KEY))`
   `Boolean.getBoolean(KEY)` 与 `!"false".equals(...)` 放在同一属性上 = **必然的半接线 bug**。
2. **一个属性只表达一件事。** 两个默认值不同 / 语义不同 ⇒ **拆成两个键**
   （例：`channelMinCells` 世界 150 与骨架 40 已拆为 `skeletonSourceCells`）。
3. **注释里的"默认开/关"必须与代码同源。** 改默认值时，同一提交内改掉所有相关注释；
   违反后果见 §〇bu（`PORT_EGRESS`、`meander`、`v2 typed 接力` 三处注释曾长期反向说谎）。
4. **默认值一变 ⇒ 必须升 `CACHE_SCHEMA_VERSION` 并重出 1401² 生产图对拍。**
   对拍必须与"用户认可的标准图"比，不能拿自己上一次的产出当基准。

### ★ 出图对照的正确口径（2026-12-26 重立：用户选定 A）
> ⚠ **schema 251（2026-12-29 格点缓存键去碰撞）后地形产出已变化**，以下 schema 238 标准图数字/PNG 仅作历史基线；
> 已同口径重出 **schema 251 候选图（待用户认可）**：中心 `(-540, 1137)`、PNG `c7896aed…`、
> 湖格 49333 (2.51%) / 河道格 59398 (3.03%)（chunks 8190 / 716.3s；湖数下降含 schema 249 湖泊规则改动）。
> ⚠ **schema 252（2026-12-29 水面严格 `y < level` 对齐原版）**：海平面 63 的最高水方块由 63 改为 **62**
> （水顶面 Y=63.0，与 MC `FluidStatus.at(y)` 同口径）；河/湖/湿地/岸顶约束与 `getBaseColumn` 同步 strict。
> 已同口径重出 **schema 252 候选图（待用户认可）**：中心 `(-540, 1137)`、PNG `c7896aed…`、
> 湖格 49333 (2.51%) / 河道格 59398 (3.03%)（chunks 8190 / 610.5s；指标与 schema 251 相同）。
> ⚠ **schema 253（2026-12-29 结构底座/植被修复）**：`applySurfaceStructureFoundations` 跳过
> 水文水体列（海洋/湖泊/湿地/河流）并在整平后刷新 `SurfaceTile.groundY/groundE`；FEATURES 阶段
> `WaterSafeStructureManager` 过滤覆盖内陆水文水体的 `SURFACE_STRUCTURES` start（海洋结构放行）；
> 自研树布局相对锚点最大水平伸展约束 ≤16 blocks（不按 chunk 边界筛树、无网格线），浅水树禁止进入河道，
> `placeCustomTrees` 增加 `WorldGenRegion.ensureCanWrite` 守卫，消除 61 条 far-chunk setBlock 错误。
> ⚠ **schema 254（2026-12-30 连续水面量化 / 海面干滩修复）**：`TerrainScale.waterTopBlock` 改为最近整数顶面
> 量化 `floor(P+0.5)-1`（整数水面仍为 `L-1`，与 `y < level` 一致）；修复此前 `ceil(P)-1` 在整点上方极小浮值
> 跳一整格（63.0 海面 → 62、63.05 河口 → 63），河水向海面/滩地溢流并截断河道的问题。海洋列只在放得下
> 海面最高水块时成立（贴海面干滩按沙面着色）；岸顶约束/洪泛表代表水面对齐 `waterSurfaceForTopBlock`。
> 已同口径重出 **schema 254 候选图（待用户认可）**：中心 `(-540, 1137)`、PNG `e19223d0…`、
> 湖格 49314 (2.51%) / 河道格 59398 (3.03%)（chunks 8190 / 648.4s；产水河格与 schema 251/252 相同，
> 湖格少 19 为贴海面干滩不再计湿/灌水）。
> ⚠ **schema 255（2026-12-30 河口 XZ 连通）**：新增 `ModelTerrainInput.seaMaskLevel()`
> （整数海平面 L → 最高水块 `L-1`，地面严格低于它才放得下海面水块）；`WindowOutlets` 排水终端、
> `WorldDrainage`、骨架窗外续流、`decideColumn` 的海床/湿地判据统一用它，海面水位仍保留 `seaLevel()`。
> 修复河网把旧岸线（干滩 `height<63`）当海而提前截止、河口在水平方向被干沙隔断的问题。>
> 已同口径重出 **schema 255 候选图（待用户认可）**：中心 `(-540, 1137)`、PNG `2e44135c…`、
> 湖格 49310 (2.51%) / 河道格 59678 (3.04%)（chunks 8190 / 650.6s；个人检视处的河口已连到海）。
> ⚠ **schema 256（2026-12-30 河流纵向单调）**：`ModelHydrologyProvider` 新增 `riverCap`（每粗格河道
> 侵蚀地面最小、沿 `parent` 链向下游传播取最小），`decideColumn` 在 `containedSurface` 后取
> `min(surface, riverCap)`（仅本区段索引命中河列；初值排除粗格湖/贴岸并入湖床，防湖床拖低河道）；
> 修掉逐列跟随侵蚀微起伏造成的下游抬升，保持河水 ≤ 本列侵蚀地面。探针内区窗 `colRises=0/topRises=0`、
> 跨区窗 `topRises=0/containViol=0`；`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=256
> （当时未重出标准图；最新候选见 schema 258）。
> ⚠ **schema 257（2026-12-30 河口入海过渡）**：新增 `RiverMouthTransition` 模块统一河口口径：
> 按 `parent` 到海距离（`RIVER_MOUTH_TAPER_BLOCKS=16 blocks`，湖为屏障）渐隐河床目标深度，
> 河口水面恒 ≥ 海平面，下切/连接器补切后的发布水面统一归一到海平面口径；只动河口段，不改骨架/宽度。
> `runRiverMouthTransitionProbe`（已入 `runWorldgenGate`）实测河口床面 `61.0→61.999999`、与海床台阶
> `1.74→0.016 blocks`，257 个低海面河口列 `mismatch=0`；`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=257
> （当时未重出标准图；最新候选见 schema 258）。
> ⚠ **schema 258（2026-12-30 河面连续性）**：`riverCap` 从粗格 parent 链改为 **SegmentIndex 段级统一**：
> 每段取覆盖格侵蚀地面 E 最小值、按 Trace 源→口段序 running-min，并传播 JOIN/bridge；
> `decideColumn` 仅本区段命中列应用 `Hit.riverCap`（同段所有列共享；邻区几何列不套，防边界带深挖湖岸墙），
> 修复相邻河格/跨河宽 1–3 blocks 水台阶并保持 `LakeShoreWallProbe` 四窗 PASS。
> `runRiverSurfaceContinuityProbe`（入 `runWorldgenGate`）实机两窗 `crossSpread=0/pathRises=0`；
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=258；已重出 schema 258 候选图（待用户认可）：中心 `(-540,1137)`、
> PNG `f73defc8…`、湖格 49310 (2.51%) / 河道格 59867 (3.05%)、chunks 8190 / 731.3s
> （湖格与 255 相同，河道格 +189）。
> ⚠ **schema 259（2026-12-30 河口宽度形态）**：新增纯 Java `RiverMouthMorphology`：对 `MOUTH_SEA` 折线
> 在末端 `RIVER_MOUTH_WIDEN_BLOCKS=32 blocks` 内按 smoothstep 向 ×`RIVER_MOUTH_WIDEN_FACTOR=2.0`
> 展宽（基准 = 河口前 `2×32=64 blocks` 内最大半宽；短折线回看整条，源头仍 ×1），
> 受节点 `widthLimits` / `maxHalf=6 blocks` 钳制；
> 接入 `RiverWidthProfile.buildDetailed` 的最终硬 pin 之前 ⇒ 端口/JOIN 宽度契约优先，`pipe==null` 跳过。
> `runRiverMouthMorphologyProbe`（入 `runWorldgenGate`）生产 region(0,0) `mouths=13/widened=13/limitViolations=0`；
> `runRiverWidthProfileContractProbe` 176 PASS；`runWorldgenGate` PASS（37m15s / 56 tasks）；
> `runMcRuntimeGate` ALL CHECKS PASS（7m53s；`waterTopBad=0`，湖岸 `exposedSides=0`）；
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=259；已重出 schema 259 候选图（待用户认可）：中心 `(-540,1137)`、
> PNG `47c4734c…`、湖格 49247 (2.51%) / 河道格 62522 (3.19%)、chunks 8190 / 754.5s
> （较 258 河道格 +2655）；生产 WaterView 目检 13/13 河口展宽、逐行宽度跳变 0。
> ⚠ **schema 260（2026-12-31 河湖一体回水）**：用户实机 `(384,106,722)` 河湖接口高度错位。取证：
> 湖格 `(385,722)` 水面 104.568、邻河格 `(385,721)` 水面 103.433，同窗 6 对 1 块落差墙。根因：
> `ShoreFloodBuilder.riverTop` 预测河顶漏了 `riverCap`，贴岸洪泛把河格当高岸排除，`decideColumn`
> 随后应用 cap 压出落差。修复：第二遍 shore flood 的 `riverTop` 纳入 `riverCap`；`exposed` 允许低于
> 湖面的河列越过更高水邻；`decideColumn` 保留河床雕刻并只把发布水面抬到湖面（`riverLakeBackwater`）。
> 焦点水面 `103.433→104.568`、`carved=102.323`；`LakeShoreWallProbe` 新增 `user-385-721` 默认回归窗，
> 该窗湖/河墙 0。`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=260；本轮未重出 1401² 标准图（最新候选仍
> schema 259 `47c4734c…`）。
> ⚠ **schema 261（2026-12-31 跨 region 河面接缝）**：用户实机 `(889,82,1025)` 附近河面高度错位。
> 生产 Cell 探针 `RiverLocalStepProbe` 实测 `(900..904,1023)` 水面 `74.002` 对 `(900..904,1024)`
> `78.288`，4.2858 blocks 断崖正落在 region 分界 `z=1024`。根因：`decideColumn` 邻区段命中列
> 只取 half/depth、未取邻区 `Hit.riverCap`。修复：邻区段命中记录 `neighborRiverCap`（`h2.riverCap`
> 优先，缺失回退邻区粗格 cap），`!ownSegRiver` 时应用；湖岸 4 邻粗格有湖时豁免（避免旧边界湖岸墙回归）。
> 同窗 `pairs>0.05` 199→0。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=261；本轮未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
> ⚠ **schema 262（2026-12-31 短河近湖过滤）**：用户要求移除长度很短且距湖不远的河流（约64格内）。
> `DeterministicSkeleton.filterShortNearLake`（骨架构建后、shape 前，仅 `!HIER`）以
> `TerrainScale.RIVER_SHORT_NEAR_LAKE_MAX_BLOCKS=64 blocks` 为阈值：trace 长度与到最近湖格距离
> 均 ≤64 blocks 才移除，并重建 rivers/ports/exitSeeds；region(1,1) traces 53→42（dropped=11）。
> `(942,712)` 异常为单条湖出口长河 `poly#2`（fromOutlet，shape 190节点）紧弯重叠，不属短河过滤范围；
> 该点窗内无湖，相邻列水面 63.0/64.2/65.0/65.3 来自同折线不同弧长段，待后续单独处理。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=262；本轮未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
> ⚠ **schema 263（2026-12-31 内陆河床海床下限 / 942,712 体素水墙）**：用户指出 `(942,712)` 是
> 「河道边缘一格高的水、水面没达成 MC 体素化平面平衡」，要求按立体水柱分析。`RiverLocalStepProbe`
> 水柱图显示侵蚀地面 65–66，低水列恒 63.0（top 62）、高水列 64.9–65.2（top 64），相邻列 2 格水墙。
> 根因不是 262 猜的「同折线不同弧长段」：目标水深把内陆河床切到 `seaMaskLevel()`（海面最高水块 62）
> 以下，落块层 `SurfaceColumnWater.plan` 只看床面就把整列判海洋并灌到海平面 ⇒ 63.0/64.9 交替。
> 修复：`surface > mappedSeaLevel` 时深度钳制为 `bed ≥ seaMaskLevel()+1e-6`；河面=海平面的海床/河口列
> （depth=0）不受影响。实测 `(942,712)` 窗 `seaLevelMisclassified 4→0`、`topGap≥2 232→0`、最大相邻
> 水面差 2.19→0.65 blocks；`(900,1024)` 与 `(385,721)` 定点窗 PASS。新增诊断属性
> `-Dgeogenesis.decideWatch=x,z`（打印命中段/cap/回水/水面）。`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=263；
> 本轮未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
> ⚠ **schema 264（2026-12-31 短河近水体过滤含海）**：用户指出 SCHEMA 262 短河过滤「入海的河流没算进去」。
> `DeterministicSkeleton.filterShortNearWater` 把距离掩码扩为 `lakeMask ∪ seaMask`：trace 长度与到最近
> 湖/海的块距均 ≤ `TerrainScale.RIVER_SHORT_NEAR_WATER_MAX_BLOCKS=64 blocks`（常量改名）才移除；
> 入海短河海距 0，长度 ≤64 blocks 即移除。实测 region(1,1) `[SHORT-WATER] dropped=19`（原近湖 11，
> 新增 8 条入海/近海短河），邻区(-96,416) dropped=1；`(385,721)` 定点窗 PASS。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=264；本轮未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
> ⚠ **schema 265（2026-12-31 移除自由起伏两级域扭曲）**：用户目检 4096×4096 blocks 大陆预览图，发现地形
> 有明显“被扭曲带动”的带状现象。根因是 SCHEMA 229 在 `V2InfiniteTerrain.freeReliefE` 加的两级域扭曲
> 位移（450wu=900 blocks / 130wu=260 blocks）相对波长（1500wu=3000 blocks / 450wu=900 blocks）过大。
> 删除两级 warp 及 `freeWarpX/freeWarpZ`/`FREE_WARP_*`，自由起伏直接采样 6-octave fBm。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION`=265；4096 预览图 `build/previewmap/elevation-265-1400.jpg` 已重出确认；
> 未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
> 同批性能：用户反馈实机加载变慢，实测 SCHEMA 260 第二遍全量 `buildShoreFlood` + 非湿地也跑
> `buildWetlandPools` 使单 region 求解 55.4s；改第一遍 `surfaceOnly`（跳过岸顶/湿地坑）、
> 无洼深 region 直接跳过湿地 Dijkstra、`resolve` 缓存过程高度后 55.4s→23.6s（`(942,712)` 窗
> region(1,1) 26.7s、region(2,1) 13.7s）。
> 续（同轮 A 方案零产出并行预取）：`ShoreFloodBuilder.prefetchGround()` 用共享低优先级 ForkJoinPool
> （默认 `min(8, max(2, cores/2))` 线程，`-Dgeogenesis.wetlandGroundThreads=N` 可调）对 `ground[]`
> 中 `NaN` 槽并行调用与串行 `resolve` 相同的 `input.processHeightAtBlock`，只写各自下标，产出逐位不变
> （FullChainProbe 同窗 `cellHash=e17be8bfc6388514` 不变，冷区 42.9s→29.7s，`POOL-TIME resolve` 15.7s→3.8s）。
> ⚠ **schema 266（2026-12-31 结构生成修复）**：① `StructurePlacementAdapter` 新增覆盖范围群系校验
> （每个 piece 中心+四角地表群系须属于 `structure.biomes()`；原版只在起始点采样一次）；
> ② `applySurfaceStructureFoundations` 跳过会被 FEATURES `WaterSafeStructureManager` 过滤的内陆水体
> 冲突 start，消除“只有整平底座没有结构”的空平台；③ 多底座重叠区目标高度改按权重连续混合，
> 修复相邻列在底座目标之间跳变使 `terrain_matching` 道路出现 2+ 格断崖。水文列未变，
> `MODEL_OUTPUT_VERSION` 保持 265，`PreviewCacheKeys.SCHEMA_VERSION=266`。
> ⚠ **schema 267（2026-12-31 统一单一气候源）**：删除 `applyBiomeClimateOverlay` 视觉专用气候，
> 把原 overlay 的纬度尺度（1000 wu）、湿度纬向降水廓线并入 `BaseWorldSampler.sample` 物理气候：
> 温度/湿度/降水同时驱动地形、风化/侵蚀、水文与群系/地表上色（`latitudeScale` 默认 6000→1000 wu）；
> `CellGenerator.sample`/`SurfaceColumn` 不再二次叠加气候。展示/地表/植被/预览与物理过程共用同一气候源。
> 同轮修正 desert 群系/上色（参考 wegener ClimateZone 的 DESERT minTemp 14.5 / TEMPERATE_STEPPE 分温）：
> 仅温度 ≥ `ClimateThresholds.tempHot()` 的干热区落 `minecraft:desert` 并铺 sand/red_sand/terracotta；
> 温凉干旱区落 `plains`/`windswept_hills`（coarse_dirt/草），不再生成沙漠村庄；干热区抑制 SOIL 草皮。
> `PreviewCacheKeys.SCHEMA_VERSION=267`；`MODEL_OUTPUT_VERSION` 保持 265。
- **现行标准图（历史基线）**（用户 2026-12-26 选定 A，原话「我选A」）：`PNG 275f2b4f…`、中心 **`(-540, 1137)`**、
  seed `9139912035078620160`、r = 700（schema 238，V2 地形）；sea 1822 / lake 184316 / river 47408 /
  dry 1729255（陆地 99.9%；河道分量 155 / 最大 6224 / 湖 52 / 海岸 216）。
  口径：`gradlew runCanonicalViewProbe -Dhydro.viaProvider=true`（**只有这一个 `-D`**，不带 probeArgs = 默认中心），
  配置 `run/config/geogenesis-common.toml`（SHA `e04136b9…`）。
  元数据与完整口径见 `handoff/attachments/baseline-schema238-metadata-20261226.txt`。
- 判"水文坏了"的**首选量化**：与上文件数字比（river 47408 / 河道分量 155 / 最大 6224 / lake 184316 / sea 1822），
  并配合对照图看；对拍两臂必须口径完全相同（只差被测项）。
- **已被取代**：schema 119 标准图 `2309e45f…`（river 52286 / lake 104341 / 左带河道 23064，中心 `(-140,137)`）
  在 V2 地形下旧中心 54.5% 是海（左带约 74% 是海），**不可用现行代码复现**；其"左带河道跌破 ~11000 ⇒
  端口半接线"判据只适用于旧视图，已失效，只能作历史参照。
  更早的 `20bde1c8…`（抽稀前口径，产出须显式 `-Dgeogenesis.boundaryPorts=true`）与 `ab404ad7…`（旧默认
  半接线几何，从来不是标准图，旧文档多处误当基准，已在 `docs/reference/HYDROLOGY.md` §〇bt/§〇bu 标注）
  同样只是历史。
- 任何"正典大图"记录**必须写明该臂的完整 JVM 属性**（"一个都不带"也要写明），否则无法复现。
- 选址工具：`gradlew runStandardViewSurveyProbe -PprobeArgs="seed,cx,cz,half,step,tag"`（只看侵蚀前基底高度 B，
  仅用于选址、不作效果证据；不带参数时用 ViewSpec 当前中心）。
- ⚠ 改 `ViewSpec.CENTER_X/Z`（或 SEED）的副作用：默认用 `ViewSpec` 窗口的诊断探针会跟着换窗。
  2026-12-26 中心改到 A 时 `CenterlineCrossSectionProbe`（门禁内，对照已退出生产的 legacy
  `RiverCenterlines.build`）在 A 窗 r=400 出 ③=1 / ⑦ 2→5 红、旧窗同参 ALL PASS ⇒ 门禁任务已把窗口
  固定到验证窗 `(-140,137)`（未改判据）。下次改标准窗口先跑一遍 `runWorldgenGate` 看有没有别的探针跟窗。

## 调试开关与探针铁律

- **探针 = `diagnostics/**/*Probe.java` 独立 main 工具（不启动 MC）。**
  改侵蚀/河流/水文后必须跑对应探针验证。
  ⚠ **不要写死探针数量** —— 增删频繁（2026-11-06 一天内就归档了 60 个 Java 探针
  + 42 个 `.py` 驱动）。要现数用：
  `git ls-files 'forge-1.20.1-47.4.10-mdk/src/diagnostics/**/*.java' | wc -l`
  （2026-12-26 实测：646 个 tracked `.java`，其中 510 个是 `*Probe`/`*Check`）。
- **探针进程无 Forge 环境，配置恒为默认值**；用户调过参数时，探针须解析
  `run/config/geogenesis-common.toml` 才能复现游戏行为。
- **邻居 tile 连带生成极慢**：用单 tile 直取的探针专用方法，勿走会 fire-and-forget
  生成 8 邻居的常规入口。
- ⚠ **带判据的探针必须使进程以非零状态退出**（`System.exit(非零)` 或未捕获异常让 `JavaExec` 失败），
  否则 Gradle 报 `BUILD SUCCESSFUL`、门禁名存实亡。2026-12-26 实测：646 个诊断 `.java` 里
  **164 个文件**出现 `System.exit`（其余多以抛异常承载失败，如 `P1CellRenderProbe`/`ProcessRuntimeCheck`）。现数：
  `git grep -l 'System\.exit' -- 'forge-1.20.1-47.4.10-mdk/src/diagnostics/**/*.java' | wc -l`
- ⚠ **不要用受 `.gitignore` 过滤的搜索工具判断"文件是否存在"** ——
  权威做法是 `git status --ignored` 或显式路径列目录。
- ★ **配置键必须真的影响产出**：`gradlew runConfigKeyGuardProbe` 已纳入 `runWorldgenGate`。
  它静态扫描 `GeoGenesisConfig` 的全部键，凡**只被 `client/` 读**（假开关）或
  **整个 `src/main` 无人读**（死键）都会 FAIL。新增配置键时不必登记，只要它真的被
  生产代码读就自动通过；反之加键却没人读，门禁立刻红。
  确属"不该驱动产出"的已知项，写进 `tools/config-key-guard-allowlist.txt`（**必须带理由**）；
  该条目一旦变活或键被删，门禁同样红 —— 防止白名单腐烂成永久豁免。
  ⚠ 不要用 `-x runConfigKeyGuardProbe` 跳过它。
- Windows 下含中文的提交信息用 `git commit -F file.txt`（UTF-8）。

## 已清理的废弃代码

**不存在**（曾存在，已删）：`CellGrid` · `CellRiverSystem` · `FlowAccumulationSystem` ·
`GlobalRiverSystem` · `GridRiverSystem` · `ParticleRiverSystem` · `RegionHydrologyCache/Data/Solver` ·
`RiverBrushSystem` · `RiverPieces` · `SimpleHydrologyEngine/System` · `UnifiedRiverSystem` ·
`ValleyTracingRiverSystem` · `MaterialMapper` · `TerrainCache` · `TerrainCellNoise` ·
`HeightmapPreview` · `GeologySystem` · `BaseRiverGenerator` · `LandForms.java` · `TerrainType.java` ·
`BiomeMapper.java` · `GeodeShape.java` · `LandShape.java` · `worldgen/river/*`（RTF 全套）。

**2026-11-06 新增**（旧侵蚀路径清理，源码在 `_archive/` 可查）：
`RidgeValleyErosion` · `RidgeConfigAdapter` · `CellModelTerrainInput` ·
`CellGenerator` 旧 tile 管线（`getOrGenTile` / `generateErosionTile` / `ErosionTileResult` /
`erosionTileCache` / `blendTileDelta` / `erodeTile*` 常量 / `rockResistanceAt`）；
`GeoGenesisConfig` 的 9 个 `erosionRidge*` 键与预览面板的「骨架模拟侵蚀」开关。
明细见 `audit/geology/GeoGenesis-旧侵蚀路径清理清单-20261106.md` §7。

**2026-12-13 新增**（代码环境盘点第一批，零调用/失效入口）：
`WaterField`（平行水场，规则 #10 点名的违反案例，实际仍留在 main）· `LargeAreaSampler` ·
`MorphSingleShaper` · `Size` · `TectonicTypeDistribution`；以及 6 个 mainClass 已不存在的
Gradle 任务（`runBench` / `runDiag` / `runHydroPhysicsAudit` / `runLakeDomainSpreadProbe` /
`runV2LobeMicroProbe` / `runShapeProbe`，`runProbe` 改为说明注释）。
同批修复：OreVeins 列缓存线程/跨种子安全、tectonic 缓存有界、装饰过滤缓存世代、
预览地形交接泄漏、CellGenerator 与 ProcessContext 共享 BaseWorldSampler。

**⚠ 但 `hydrology/riverline/MidpointDisplacement` 不能删**：其 `generate()` 全仓零调用（死方法），
但 `Node` / `ElevationSampler` 是**生产类型**，被 `RiverLineNetwork` 大量使用。
💣 隐藏耦合：`RiverTrace.nodeCount()` 仍消费 `RiverLineParams.fractalLevels`
⇒ 照注释去"清理旧参数"会**静默改变生产产出**。

历史备份见 `backups/`（若存在）。

### 2026-10-29 清理（同批消除"注释说谎"）
- 删除 `ModelHydrologyProvider.collectIncomingTyped` / `collectIncomingWires`：
  零调用，但注释写着"生产内部用" ⇒ 会让读者以为外部 `List<Integer>` API 仍在用。
  真正的生产入口是 `assembleIncomingWires`。
- 删除 `DeterministicSkeleton.auditedDownstream` / `joinAudited`：零调用的旧版布尔审计链，
  已被 `auditEvidence`（带证据载荷）取代。其"v1 缺陷 ④：JOIN 不等于通向水体"的知识
  已并入 `auditEvidence` 的 javadoc，未丢失。
- `solveHier` 的 else 分支注释曾写"接力：本区粗层主干源头 + 邻区粗层主干端口"，
  而代码传的是 `List.of()`（**恒空**）。已改为如实说明"当前不做跨区接力"，
  并标注 `hierIncomingSeeds` 仅被 `SharedLakeSeamProbe` 反射调用。
- `geogenesis.channelMinCells` 一属性两义（世界排水默认 150 / 骨架源门限默认 40）
  ⇒ 骨架侧拆出独立键 `geogenesis.skeletonSourceCells`（默认仍 40，产出零变）。
- 删 `TerrainCharacterField.BlendResult.lo/hi`：自 v8 起恒 0.0，但 `DiscontinuityProbe`
  仍用它反推 `typeWeighted=(eLand-lo)/range` ⇒ range=0 ⇒ 图层恒 0.5，
  **探针打印一整列假梯度统计**。字段已删除，探针改为只输出真实量。

**教训**：死代码本身不可怕，**"死代码 + 声称它在生产路径上"的注释**才可怕 ——
它会让人修错地方。删死代码时先把注释里的领域知识搬进仍在用的方法。

## 测试

- 无单元测试文件（`src/test/` 为空）。`gameTestServer` run config 存在但未使用。
- 验证靠：探针 + 三道门禁 + `runClient` 目检 + `runPreview` 看地形分布：
  - `runWorldgenGate`：纯 Java 核心/流式层门禁（2026-12-30 实测 37m15s / 56 tasks；含 `runLakeShoreWallProbe` 五窗口湖/河判、`runRiverMouthTransitionProbe` 河口判、`runRiverSurfaceContinuityProbe` 河面连续性判、`runRiverMouthMorphologyProbe` 河口宽度形态判、`runRiverWidthProfileContractProbe` 河宽契约判；任务数以实际输出为准）；
  - `runMcRuntimeGate`：headless dedicated server 运行时整链门禁（`level-type=geogenesis:geogenesis`，
    seed 42，主窗口 9 个 chunk 强制 FULL，检查 `fillTerrainColumn` / decoration / carvers / structures /
    最终水位与沉积后的 Cell 高度对齐；结构起点扫窗口周边 9×9 区块（`STRUCTURE_STARTS` 即可），
    **结构 piece 覆盖水顶的列单列 `waterTopStructure`**（原版结构在 terrain 之后生成，村庄道路会合法覆盖水顶），
    只有非结构覆盖的水顶缺口计 `waterTopBad`；**另加湖岸窗口做方块级读回**（`geogenesis.runtimeGate.extraWindows`，
    坐标以 `build.gradle` 的 `mcRuntimeGate` 为准：湖列计划水块的 4 邻同 Y 不得是可穿透且**不含流体**的方块
    ——海草等含水植物不是液体方块但里面是水，不算外露）；
    报告 `build/runtime-gate/runtime-gate-report.txt`；冻结 randomTick/生物/昼夜/天气；
    任一子项失败进程即非零退出）；
  - `runConfigEffectProbeAll`：全部 92 个配置键 A/B 有效性（默认 8 个独立 JVM 子批；
    世界高度 3 键经 `WorldHeightSettings`、结构 3 键经 `StructureGateTuning/Adapter` 专门验证；
    ~6m50s）；
  - `runFullGate`：以上三者合集。
  （探针数量不写死，现数命令见「调试开关与探针铁律」第一条。）

## 用户规则

1. **确认机制**：需求模糊 / 逻辑冲突 / 多种技术选型时**先问再干**；关键决策必须确认。
2. **知识沉淀**：关键想法、技术改进、重要参考 → 整理为笔记，主动询问是否需要输出文档。
   每完成一个任务/对话做记录。
3. **先案后码**：复杂功能先出技术方案，等回复确认再编码。简单具体指令直接执行。
4. **工程规范**：模块化、单一职责、单函数 ≤80 行、公共逻辑抽离、跨模块依赖接口、做好文件管理。
5. **安全与 Git**：生成项目必配 `.gitignore`（排除依赖/环境/IDE 配置）。
   禁止硬编码密钥，统一用环境变量。
6. **★ 渲染图 = 游戏实机**：预览出图必须走**生产路径**，否则图不可作为验收依据
   （水文的具体做法见 [`docs/reference/HYDROLOGY.md`](docs/reference/HYDROLOGY.md) §三）。
7. **★ 不要频繁问**：能自行判断的就自行判断并执行，不要每一步都来问。
   只在**真正的取舍**（有明确的不同后果、且需要业务偏好）时才问。
8. **★ 水文的三条用户口径**（2026-10-09 第三次重申，**最高优先级**）：
   - ① **参照图是 model 链跑的**（不是 legacy）；**legacy 的湖泊也不完全对**
   - ② **河流必须做成确定性骨架**（宽度等细节后续解决）—— 理由：只有确定性骨架才能**无限世界生成**；
     判据首选「骨架是否正确/连续/位置对」，**不要**先纠结宽度
   - ③ **model 链是 legacy 链的升级版**（取代关系，非平行方案）
     ⇒ legacy 的既有优点（如跨区机制）**必须被 model 继承**
   > 详见 [`docs/reference/HYDROLOGY.md`](docs/reference/HYDROLOGY.md) §〇。**这三条推翻了我此前多次的错误表述，不得再用旧说法。**
9. **★ 调试不得污染视觉判断**（2026-12-06 用户再次强调，此前已说过一次）：
   任何调试开关 / 诊断插桩都**不能改变画面本身**（地形、配色、海陆分布、光照）。
   A/B 对比图必须**只有被测的那一项有差异**；把整片地变成海、关闭大半地形再对比，
   结论无效。诊断可以改数值计算，但不能让"看图的判断"失真。
10. **★★ 禁止另造重复的基础轮子**（2026-12-12 用户多次强调，最高优先级）：
    这是**迭代升级**项目，不是改朝换代。所有地形/侵蚀/水文/沉积/材料改进必须在
    **现有生产链**上做：`ErosionEngine`、`ParticleTile`、`ProcessRuntime`、
    `CellGenerator`、`SurfaceTile`（共享环境）；`HydrologyPipeline` 只作回退。
    - **禁止**新建独立模拟器、平行水场、平行地形链、平行侵蚀引擎或整段重写。
    - 参考项目（SimpleHydrology / SoilMachine / Meandering-rivers / geotransport）
      只用于**机制校准**：读公式/量级/观感，把机制接进现有引擎；不得成为第二条生产实现。
    - 诊断探针可以新建，但必须**消费生产输出**（`ParticleTile`/`CellGenerator`），
      不得自己从 B 重跑一套地形再拿来当效果证据。
    - 违反案例（已删除，不得重犯）：独立 `WaterField` 水场、`HydrologyWaterProjector`
      把水文投影成平行水场、`I2WaterSteeringProbe` 水面注入、`ShReferenceProbe`
      从 B 独立重跑 SH 粒子。它们的问题不是“算错了”，而是**另造了轮子**。
11. **★ 精度 / 窗口必须写单位**（2026-12-24 用户要求）：任何方案、文档、讨论里出现精度、步长、
    窗口、半径等数字时，必须明确写出单位（`MC block` / `wu` / 水文格 等），禁止只写「2格」这类
    歧义表述；示例：「STEP = 2 blocks（= 1 wu）」「粗格 pass1 每格 16 blocks（= 8 wu）」。
12. **★ 判断现象必须沿链路取证，不能只看渲染图就下结论**（2026-12-26 用户纠正）：
    渲染图上的现象（大湖成团、暗带、无河、水边难看）首先是地形、门限、设计宽度的**结果**。
    先沿 地形 → 侵蚀 → 水文求解 → 列发布 → Cell → 落块 逐段查证归属（取证探针
    `runHydrologyEvidenceProbe`，可给焦点坐标出列计划 / 粗格剖面 / 中尺度图），再决定是不是问题、改哪一段。
    量"水边好不好看"必须用尺子（湖岸水墙用 `LakeShoreWallMetrics`，门禁 `runLakeShoreWallProbe`），
    并且**每个湖格用自己的水位**去量。

## 文档地图

| 位置 | 内容 |
|---|---|
| **`docs/`** | ★★ **全仓文档总索引（唯一入口）**：[`docs/README.md`](docs/README.md) 登记全部含文档位置（含 `audit/`/`handoff/`/`_archive/` 与原本地工具目录；`.openbitfun` 已于 2026-12-20 归档）的职责、规模、状态；同时是官方文档区宪章（四分类 + 状态词表 + 横幅模板 + 登记纪律）。**用户口径唯一入口**：[`docs/C001-用户需求与设计口径总表.md`](docs/C001-用户需求与设计口径总表.md)（§零速查）+ [`docs/C001-APPENDIX-用户原话全录.md`](docs/C001-APPENDIX-用户原话全录.md)（逐字原文）；**文档维护与技能归类统一入口**：[`docs/guides/DOC-MAINTENANCE.md`](docs/guides/DOC-MAINTENANCE.md)。文档结构变更看 `docs/CHANGELOG-DOCS.md` |
| `docs/PROJECT-LAYOUT.md` | ★ **项目完整目录地图**（2026-11-22 全盘普查）：189,059 文件按顶层分布、71 个 build 实验目录、MDK/参考/工具缓存逐目录说明与清理四原则。要看"项目文件夹里都是什么"看它 |
| **`audit/geology/GeoGenesis-需求对齐基线-20261121.md`** | ★ **冻结需求对齐基线**：目标（地质可信 + MC 尺度 + 无限世界）、12 条硬约束、分层链条、5 阶段实施、每份旧文档的效力表；H1–H13 与阶段划分仍有效。**用户口径以 `docs/C001-用户需求与设计口径总表.md` 为准**，与任何旧文档冲突时以 C001 为准 |
| `README.md` | 仓库门面：特性 · 安装 · 使用（快捷键/预览操作）· 构建 · 门禁 · 许可。★ 2026-11-11 重写：开发向目录地图与历史纠错注记已移入 `_archive/readme-2026-notes-20261111.md`，**不再复述代码结构与数值** |
| `docs/reference/HYDROLOGY.md` | ★ **水文唯一事实来源**：§〇 用户口径 · §二 生产唯一链 · §三 铁律 · §四 正典规格 · §〇b* 最近实施记录 · §七 接手须知 |
| `_archive/ARCHITECTURE.md` | ⚠ **2026-11-21 起已加失效横幅**：本文描述 legacy 链（`TypeLandShape`/`SeaBedDetail`/`eFromC` 样条），**均已删除**；只作历史架构背景，当前地形链见需求对齐基线与结构核查 |
| `AGENTS.md`（本文件）| 项目规则、架构速览、硬约束、用户规则 |
| `forge-.../CHANGELOG.md` | 版本发布记录 |
| `audit/` | ★ **需要版本保护的审计/需求台账**。**先看 `audit/README.md` 的分组索引**（构造/地形主线 · 性能否定结论 · 沙盘预览），每份都标了「现行 / 部分有效 / 已被取代」 |
| `handoff/` | 交接与专项记录（**全部是历史快照**，见其 `README.md` 的逐份状态表）|
| `_archive/hydrology/` | 历史水文文档（只读，结论多已被推翻）|
| `_archive/hydrology/HYDROLOGY-history-20261028.md` | `docs/reference/HYDROLOGY.md` 移出的 61 段逐日实验记录（编号与主文件一致）|
| `docs/_local-legacy/` | 2026-11-22 前的本地工作笔记（⚠ 被 `.gitignore` 忽略，**不进版本库**；含约 1.5 MB 聊天记录，勿当规格）。旧笔记里的 `用户需求记录.md` 是 `audit/` 副本的旧拷贝，**只看 audit 版** |
| `参考/` | 参考项目源码与调研（⚠ 被忽略）|

> ⚠ **`docs/reference/HYDROLOGY.md` 的分工（2026-10-28 整理后）**：主文件只写当前事实与用户裁定；
> 逐日实验流水移入 `_archive/hydrology/HYDROLOGY-history-20261028.md`，
> 主文件为每个已归档编号保留一行「结论 + 指针」，**编号不变**，按 `§〇` + 编号的引用仍可定位。
> 引用归档段前必须确认该结论是否已被后续段落推翻。
