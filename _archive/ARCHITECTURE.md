# GeoGenesis Architecture

> ---
> ## 🚫 2026-11-21 效力声明：本文**不是当前地形链的现状描述**
>
> 本文成文于 2026-07-13，最后一次修订 2026-11-06。它描述的
> **`TypeLandShape` / `SeaBedDetail` / `eFromC` 样条海洋深度 / legacy 地形链**
> 已全部移除，现仅残留在 `_archive/` 与注释中。
>
> **当前地形链以以下文档为准，本文只作历史与架构背景阅读：**
>
> | 主题 | 权威文档 |
> |---|---|
> | 需求与实施阶段 | [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../audit/geology/GeoGenesis-需求对齐基线-20261121.md) |
> | 项目规则 / 硬约束 / 架构速览 | [`AGENTS.md`](../AGENTS.md) |
> | 代码结构事实（构造→高度三条活通道等） | [`audit/geology/GeoGenesis-模组结构核查-20261118.md`](../audit/geology/GeoGenesis-模组结构核查-20261118.md) |
> | 水文 | [`../docs/reference/HYDROLOGY.md`](../docs/reference/HYDROLOGY.md) |
> | 现行架构速览 / 决策记录 | [`docs/README.md`](../docs/README.md) / [`docs/decisions/`](../docs/decisions/INDEX.md) |
>
> **本文中已知失效的具体条目**（不逐条改写，避免制造第三份"半新半旧"的描述）：
> - `TypeLandShape` / `SeaBedDetail` / `LandShape` → **已删除**
> - 海洋深度"完全由 `HeightCurve.eFromC(c)` 样条控制" → 已被 `CrustField` + `UnifiedBaseField` 统一基底取代（岸线只看最终高度过零，见 [ADR-001](../docs/decisions/ADR-001-岸线由最终高度过零.md)）
> - 地形产线入口描述 → 现为 `MorphTerrainSampler` / `MorphLandField` / `MorphOceanAssembler` / `CellGenerator` / `BaseWorldSampler`（2026-11-22 起基底另有 `UnifiedBaseField` / `CrustPropertyField` / `BackgroundReliefField`）
>
> 下文保留原文**不作删改**，作为历史记录。
> ---
>
> **本文档与当前代码同步（2026-07-13 更新）**。描述「鼓包范式 + 旧 droplet 侵蚀」的旧版（LandForms / TerrainType / Continent / TerrainBlender / HydraulicErosion / TileLakeSolver）已彻底废弃，请以本版为准。
>
> ---
> ### ⚠️ 2026-09-11 事实校正（**本节优先于下文所有相冲突叙述**）
>
> 下文多处已与代码不符。以下每条均经**源码实地核查**（非依据文档自述），完整核查见
> `docs/05-分析诊断/05-全身体检报告-health-check.md`：
>
> 1. **`ErosionSystem` 不存在。** `erosion/ErosionSystem.java`、`ErosionAgent.java`、`Thermal.java`、
>    `Coastal.java`、`Glacial.java`、`Wind.java` **均不存在**。实际只有 `ErosionEngine.java`
>    （液滴水力侵蚀，物质守恒）。`RidgeValleyErosion.java`（脊谷骨架）已于 2026-11-06
>    按用户裁定暂停并归档到 `_archive/ridge-skeleton/`，不在生产路径上。
>    **"多营力侵蚀"从未实现** → 下文「多营力侵蚀」整节作废。
> 2. **`worldgen/river/` RTF 河网整体已删除**（2026-08-28 被 D8 汇流场范式取代）：
>    `RiverNetwork` / `RTFRiverGenerator` / `ValleyRiverCarver` / `RiverCarver` / `RiverWarp` /
>    `Network` / `Rivermap` / `RiverConfig` / `RiverSample` 均不存在 →
>    下文「河流系统（RTF 范式）」整节作废。
>    **现行河流见 `worldgen/hydrology/`**（`riverline/RiverLineNetwork` + `flowaccum/FlowField`）。
> 3. **`RiverField` / `RiverSettings` / `HydraulicErosion` / `TileLakeSolver` 不存在**（旧方案，早已删除）。
> 4. **`TileCache`（256 tiles / 30s TTL）不是本项目的** —— 那是参考项目 **FreeTerraForged** 的设计。
>    本项目为 `GeoGenesisTerrain` 的 chunk Cell 缓存（容量 **4096**，2026-09-11 起为**真 LRU**）
>    + `CellGenerator` 的侵蚀 tile 缓存（容量 **256**，**真 LRU**，**无 TTL**）。
> 5. **`LandShape` 的"省权重 softmax"未实现**：实际为 `TypeLandShape` 的 Voronoi + 高斯权重；
>    `GeoGenesisConfig` 的 `province*` / `craton*` / `belt*` 系列参数**全为零调用的死配置**。
> 6. **`cascadeLocal` 并非"没有安息角"**：其高差阈值等价于**固定 ≈38.7° 安息角**
>    （SimpleHydrology `maxdiff=0.01 × mapscale=80`）；真正差距是角度**不随物质/气候分异**。
>
> ---
>
> **✅ 当前进度（2026-07-13）**：地形引擎已整体重写为**地质过程范式**（单一连续场 `e(x,z)`，大陆性 `c` 是单一连续噪声，海陆仅是对同一场的条件切分）。阶段 1（统一场地形管线）、阶段 2（河谷刻蚀，原 `RiverField` 粗格点河网方案，已废弃）、阶段 3（多营力局部侵蚀 ErosionSystem）**均已编码并接线**，BUILD SUCCESSFUL。气候→群系已接游戏（BiomeClassifier 按 `TerrainClass × Climate` 选原版群系）。`runClient`/`runPreview` 目检待做。河流系统现行方案见下方「河流系统」章节（`RiverNetwork`/`FlowRiverBuilder`）。
>
> **⚠️ 已知不一致**：`GeoGenesisGenerator` 的世界高度（`WORLD_MIN_Y/MIN_Y`、`WORLD_MAX_Y/MAX_Y`、`SEA_LEVEL`）目前**硬编码**，`GeoGenesisConfig` 的 `World Height` 段（seaLevel/minY/maxY）**暂未驱动 generator**（仅注入 HeightCurve 做 e→Y 映射）。~~River / Erosion 参数当前仅代码 `defaults()`，**未暴露到 Forge Config**。~~
> **⚠️ 更正（2026-09-16 核查）：此句已过时** —— `riverEnabled` 已在 `GeoGenesisConfig`
> （`GeoGenesisConfig.java:473`；被 `GeoGenesisTerrain.java:64` 消费，且
> `ParameterConfigPanel.java:168` 有 UI 绑定）；**`Erosion` 段有 12 个键**
> （`erosionEnabled` / `erosionRoutingAdaptive` / `erosionYieldToRiver` / `erosionXSEnabled` /
> `erosionStrength` / `erosionDropsMul` / `erosionErodeMul` / `erosionLocalChargeWeight` /
> `erosionCascadeStrength` / `erosionMomentumTransfer` / `erosionIterations` / `erosionLrate`；
> 以 `builder.push("Erosion")` 段为准，不抄行号）。
> ⚠ 2026-11-06：原列在此处的 `erosionRidgeEnabled` / `erosionRidgeStrength` 等 9 个
> `erosionRidge*` 键已随骨架滤镜一并删除（源码归档在 `_archive/ridge-skeleton/`）。
> 另：上面「`World Height` 段暂未驱动 generator」一句**经复核仍成立**
> （`WORLD_MIN_Y/MAX_Y/SEA_LEVEL` 仍是 `static final` 硬编码，`getSeaLevel()` 返回常量）。

## Overview

Minecraft Forge 1.20.1 地形生成模组。自定义 `ChunkGenerator` + `BiomeSource`，程序化生成大陆 / 地形 / 河流 / 湖泊 / 气候，并按气候驱动生物群系。

**核心设计**：地形逻辑集中在 `worldgen/terrain/` 下的**零 MC 依赖引擎** `GeoGenesisTerrain`（可在纯 Java 跑通，便于预览 / 测试），`GeoGenesisGenerator` 仅负责把引擎结果写进 chunk block，`GeoGenesisBiomeSource` 复用同一份引擎结果选群系。

## Package Structure（当前）

```
com.geogenesis
├── GeoGenesisMod.java              # @Mod 入口：DeferredRegister 注册 generator/biomesource CODEC [ACTIVE]
├── client/                         # 客户端：配置屏、预览、Forge 事件
│   ├── GeoGenesisClient.java       # MOD 总线：Config 工厂 + RegisterPresetEditorsEvent + 注册配色重载监听器
│   ├── GeoGenesisForgeEvents.java  # FORGE 总线：游戏内按 G 打开预览屏
│   ├── GeoGenesisConfigScreen.java # 游戏内预览/配置屏（三页标签：地形/气候/参数 + 右侧工具栏）
│   ├── ParamSlider.java            # 通用参数滑块（含重置按钮 + tooltip）
│   ├── TerrainConfigPanel.java     # ⚠ 2026-09-18：实际位于 `client/preview/`，非 `client/`
│   ├── ParameterConfigPanel.java   # 参数页（⚠ 原写 `BasicParamsPanel`，**已不存在**）：噪声/尺度/海平面/雪线等基础参数滑块
│   └── preview/                    # 渲染/热力图/叠加/控制面板（15 图层 + 图例，含降水）
│       ├── LargeAreaSampler.java    # ★ 大范围采样器（固定采样数 + 步长缩放，开销与视野无关）
│       ├── chunk/                   # 精确管线引擎（CellCache + TerrainQueue + TerrainPool，4 线程 + 磁盘缓存）
│       ├── TerrainPreview.java      # 独立 Swing 预览窗口（大范围 + 坡度阴影 + 图例滚动）
│       ├── PreviewDisplay.java      # 游戏内预览控件
│       ├── ~~PreviewColor.java~~    # ⚠ **已不存在**：着色已并入 GeoPalette / PreviewDisplay
│       ├── ColorMap.java            # 零依赖连续色带（Lab 插值 + bake LUT）
│       ├── GeoPalette.java          # 零依赖配色中枢
│       ├── GeoGenesisColorReloadListener.java # MC 资源重载：JSON 覆盖 GeoPalette
│       └── mixer/                   # 调音台式多因素控制系统（Factor/MixerPanel/...）
├── config/
│   └── GeoGenesisConfig.java       # Forge COMMON 配置（地质过程参数，见下方配置表）[ACTIVE]
└── worldgen/
    ├── climate/                    # 零依赖分类（不持颜色，不 import MC）
    │   ├── BiomeClassifier.java     # pickKey(Cell)→ResourceKey<Biome>（TerrainClass×Climate switch）[ACTIVE]
    │   ├── Climate.java             # 温度/湿度数据载体（替代旧 BasicClimate/PreClimate）[ACTIVE]
    │   ├── ClimateZone.java         # Köppen 简版 classify(Cell)→Zone{A/B/C/D/E}
    │   └── Latitude.java            # latitude01(worldZ) 纬度带
    ├── generator/                  # MC 侧接入层
    │   ├── GeoGenesisGenerator.java  # ChunkGenerator：fillFromNoise 写 block + fillRiverColumn；createState 注入 [ACTIVE]
    │   └── GeoGenesisBiomeSource.java# BiomeSource：按 Cell 气候选原版群系（接 terrain）[ACTIVE]
    ├── terrain/                    # ★ 零 MC 依赖地形引擎（核心，地质过程范式）
    │   ├── GeoGenesisTerrain.java    # 引擎门面：缓存 Cell 网格 + generateChunk（侵蚀→河流装配）[ACTIVE]
    │   ├── Cell.java                 # 单格数据（c/e/eLand/terrainType/provinceWeights/climate/river*）[ACTIVE]
    │   ├── CellGenerator.java        # 统一连续场采样 + 实现 HeightProvider + 连续分类 [ACTIVE]
    │   ├── ContinentField.java       # 大陆场 c∈[0,1]：FBM Simplex + Warp [ACTIVE]
    │   ├── ~~LandShape.java~~        # ⚠ 2026-09-18 核查：**该文件不存在**（实际为 `TypeLandShape.java`）⇒ 原标 [ACTIVE] 是错的
    │   ├── SeaBedDetail.java         # 零均值海床细节（替代旧 OceanField 平台）[ACTIVE]
    │   ├── HeightCurve.java          # 单条 cubic Hermite Spline：eFromC / heightFromE（非对称）/ eFromHeightF [ACTIVE]
    │   ├── TerrainClass.java         # 12 类地形枚举（OCEAN/DEEP_OCEAN/LAKE/RIVER/BEACH/PLAIN/HILLS/PLATEAU/MOUNTAINS/PEAK/BASIN/SNOW）[ACTIVE]
    │   ├── TerrainParams.java        # record：全部地质过程参数载体 [ACTIVE]
    │   ├── Size.java                 # 尺度载体（horizontalScale）
    │   └── SplineUtil.java           # 样条工具（cubic Hermite）
    ├── river/                      # ❌ 不存在（RTF 已删除，见文首校正 #2/#3）
    ├── erosion/                    # 侵蚀（⚠️ 2026-09-11 校正：实际仅 2 个文件）
    │   ├── ErosionEngine.java        # 液滴水力侵蚀（SimpleHydrology 型，物质守恒）+ cascadeLocal 塌落 [ACTIVE]
    │   └── RidgeValleyErosion.java   # ❌ 已删（2026-11-06 归档到 _archive/ridge-skeleton/，骨架暂停）
    │   # ❌ 从未存在/已删：ErosionSystem | ErosionAgent | Thermal | Coastal | Glacial | Wind | ErosionSettings
    ├── hydrology/                  # ★ 现行河流实现（2026-08-28 D8 汇流场范式）
    │   ├── riverline/RiverLineNetwork.java   # D8 派生河线 + Leopold-Maddock 宽深 + PAVA 单调水面 + 瀑布/湖泊 [ACTIVE]
    │   ├── flowaccum/FlowField.java          # D8 流向 + 汇流累积（region 网格 + margin 纯函数）[ACTIVE]
    │   └── HydrologyBlockCarver.java          # 邻近段 IDW 雕刻（只下挖 + 灌水门控）[ACTIVE]
    └── noise/                      # 噪声原语（27 个文件：NoiseEngine 封装 + 各类噪声）
```

> **已清理的废弃代码**：`LandForms`/`TerrainType`（旧鼓包范式高度工厂）、`Continent`/`SimpleContinent`（旧大陆分类）、`TerrainBlender`（旧区域混合）、`BasicClimate`/`PreClimate`（合并入 `Climate`）、`BiomeMapper`/`GeoLevels`（合并入 `BiomeClassifier`/`GeoGenesisGenerator`）、`HydraulicErosion`/`TileLakeSolver`（旧 droplet 河流，被 `RiverField` 取代）、整套旧 `worldgen/erosion/` 多类型粒子系统（被局部算子框架取代）。详见 `docs/06-历史归档/`。

## Core Pipeline

### 地形引擎（`GeoGenesisTerrain`，零 MC 依赖）

```
new GeoGenesisTerrain(CellGenerator)        // GeoGenesisGenerator.ensureEngine
  ├─ ContinentField.sample(x,z)  →  c ∈ [0,1]   （单一连续噪声场，FBM Simplex + Warp）
  ├─ CellGenerator.sample(x,z):                          ← 统一连续场中枢
  │     cBiased    = clamp(c - continentBias, 0, 1)      （正=更多海，负=更多陆）
  │     eOcean     = min(HeightCurve.eFromC(cBiased) + seabed, 0)   （海洋基面，样条定深）
  │     eLand      = TypeLandShape.sample(...)            （Voronoi 类型场 + 过程形态 + 海岸衰减）
  │                 # ⚠️ 2026-09-11 校正：类名是 TypeLandShape（非 LandShape）；"省权重 softmax"未实现
  │     landW      = smoother(clamp((cBiased - threshold)/(coastWidth*1.5), 0, 1))
  │     e          = lerp(eOcean, eLand, landW)          （单一 e 场，海岸 C0 连续，无硬切）
  │     terrainType= classify(e, eLand, provinceWeights) （实测 e<0 → 海洋）
  ├─ extractFromTile(cells)        ← 侵蚀 tile（ErosionEngine 液滴水力 + 脊谷骨架）施加 delta
  │                                 # ⚠️ 2026-09-11：原 ErosionSystem 不存在，见文首校正 #1
  └─ applyHydrologyValley(cells)   ← 水文雕刻（D8 河网 + 湖泊/瀑布）回写 cell.height
对外 API:
  double   sampleHeight(blockX, blockZ)     // 任意 block 高度（= cell.height）
  Cell     sampleCell(blockX, blockZ)       // 单格完整数据（带 chunk 级缓存）
  Cell[]   getChunkCells(cx, cz)            // 单 chunk 的 Cell 数组
  Cell[][] getRegionCells(bx, bz, w, h)     // 预览区域（逐格采样）
```

**海洋深度模型**：深度完全由 `HeightCurve.eFromC(c)` 样条控制点决定（x=大陆性 c，y=深度），之上叠加 `SeaBedDetail` 零均值微起伏（`eOcean = min(...,0)` 保证细节不过海平面）。**严禁** `e = c` 线性映射或 `if(e>0) e=c`（c≈0.5 时 e=0.5→Y=191 异常）。详见 `docs/01-架构设计/02-海洋河流架构-ocean-river-architecture.md`（其 §2.1 旧 `e=c` 写法已作废，以本段为准）。

### 世界生成（`GeoGenesisGenerator.fillFromNoise`）

```
fillFromNoise(executor, blender, randomState, structureManager, chunk)
  ├─ ensureEngine(worldSeed)   # 首次调用构建 GeoGenesisTerrain 并 setTerrain 注入共享 BiomeSource
  ├─ Cell[] cells = terrain.getChunkCells(chunkX, chunkZ)
  └─ for each (x,z) in 16×16:
        Cell cell = cells[cx][cz]
        if (cell.riverMask && cell.terrainType == RIVER)
            → fillTerrainColumn: 按 riverFloorY..riverSurfaceY 灌水（水面≈谷壁高度，使高山河谷也可见水）
              ⚠ 2026-09-18：原写 `fillRiverColumn`，该方法**不存在**，实际为 `fillTerrainColumn`
        else:
            top = cell.height
            ├─ top <= SEA_LEVEL 且 cell.isWater()  → 海洋/湖：沙/砾石水底 + 注水
            ├─ top >  SEA_LEVEL + 1                → 地表：BEACH→SAND 否则 GRASS；其下 DIRT + STONE
            └─ 地下 → STONE/DEEPSLATE（y<0），基岩封底
  └─ return CompletableFuture.completedFuture(chunk)
```

设计要点：高度 / 河流 / 气候全部由 `GeoGenesisTerrain` 计算，`GeoGenesisGenerator` 只做「按高度填 block」。地形引擎与 MC 解耦，故预览屏可直接调用 `sampleCell`/`getRegionCells` 复用同一套逻辑。

### 群系选择（气候 → 原版群系）

`GeoGenesisBiomeSource` 复用 Generator 注入的同一份 `GeoGenesisTerrain`，在 `getNoiseBiome` 中把 biome 坐标转 block 坐标后 `sampleCell`，经 `BiomeClassifier.pickKey(cell)` 映射到 `ResourceKey<Biome>`：

```
GeoGenesisGenerator.ensureEngine
  └─ 构建 GeoGenesisTerrain 单例 → setTerrain 注入共享 GeoGenesisBiomeSource
GeoGenesisBiomeSource.getNoiseBiome(x, y, z, sampler)
  └─ terrain.sampleCell(blockX, blockZ) → Cell（terrainType + climate）
  └─ BiomeClassifier.pickKey(cell) → ResourceKey<Biome>
  └─ HolderGetter<Biome>.getOrThrow(key) → Holder<Biome>   # 动态注册表，运行时解析
```

`BiomeClassifier.pickKey` 按 `TerrainClass × Climate` 直接 switch：

| TerrainClass | 群系（按气候） |
|------|------|
| `DEEP_OCEAN` | `deep_cold_ocean` |
| `OCEAN` | 冷区 `cold_ocean`，否则 `ocean` |
| `LAKE` | `swamp` |
| `RIVER` | `river` |
| `BEACH` | 冷区 `snowy_beach`，否则 `beach` |
| `PLAIN` | 冷区 `snowy_plains`；干旱 `savanna`；否则 `plains` |
| `HILLS` | 冷区 `windswept_hills`；干旱 `windswept_savanna`；否则 `forest` |
| `PLATEAU` | 冷区 `snowy_plains`；干旱 `savanna_plateau`；否则 `birch_forest` |
| `MOUNTAINS` | 冷区 `stony_peaks`；否则 `jungle` |
| `PEAK` | 冷区 `frozen_peaks`；否则 `jagged_peaks` |
| `BASIN` | 干旱 `desert`；否则 `meadow` |
| `SNOW` | `snowy_plains` |

> ⚠️ **群系解析铁律（曾崩溃）**：1.20.1 群系是动态注册表，禁止用 `ForgeRegistries.BIOMES.getValue` / `BuiltInRegistries` 静态解析 `Holder<Biome>`。必须经由 `RegistryOps.retrieveGetter(Registries.BIOME)` 在 BiomeSource CODEC 解码时取 `HolderGetter<Biome>`，运行时再 `getOrThrow(Biomes.XXX)`。详见 `docs/06-历史归档/00-设计陷阱与经验教训-design-pitfalls.md`。

## ~~多营力侵蚀（局部算子，2026-07-13）~~ ❌ 作废（2026-09-11）

> 经源码核查：`ErosionSystem` / `ErosionAgent` / `Thermal` / `Coastal` / `Glacial` / `Wind`
> **均不存在**，本节描述的系统**从未落地**。实际仅 `ErosionEngine`（液滴水力侵蚀 + 塌落）；
> `RidgeValleyErosion`（脊谷骨架）已于 2026-11-06 归档，不再存在。详见文首「2026-09-11 事实校正」#1。以下原文仅作历史留痕：

`worldgen/erosion/` 复活为**全新局部算子框架**（非旧粒子系统）：

- `ErosionSystem` 按固定顺序组合 `Thermal → Coastal → Glacial → Wind` 四个 `ErosionAgent`，作用于 chunk 级 e 网格（含 `ERODE_PAD=2` 邻域），原地修改后写回 `Cell` 并重分类。
- **全部局部算子**：每个 agent 仅访问 `(i,j)` 的 pad 邻域，不超越 chunk 边界 → 跨 chunk 无缝、无 flow-accumulation 的 border 断裂（旧粒子系统的根本缺陷）。
- `Thermal`（坡积软化）/ `Coastal`（海岸冲刷）为 v1 主效；`Glacial`/`Wind` 已实现，留作气候门控 follow-up。
- 调用约定：`GeoGenesisTerrain.generateChunk` 在采样之后、**河流刻蚀之前**调用 `erosion.apply`，避免侵蚀回填河谷。
- v1 默认强度（见 `ErosionSettings.defaults()`）：Thermal/Coastal 生效，Glacial/Wind 弱或留桩。

## ~~河流系统（RTF 范式：几何河网 + 河谷雕刻，2026-08-26 整体重构）~~ ❌ 作废（2026-09-11）

> 经源码核查：`worldgen/river/` RTF 全套（`RiverNetwork` / `RTFRiverGenerator` / `ValleyRiverCarver` /
> `RiverCarver` / `RiverWarp` / `Network` / `Rivermap` / `RiverConfig` / `RiverSample`）**已删除**
> （2026-08-28 被 D8 汇流场范式取代）。**现行河流实现见 `worldgen/hydrology/`**：
> `riverline/RiverLineNetwork`（D8 派生河线 + Leopold-Maddock 宽深幂律 + PAVA 加权单调水面 + 瀑布/湖泊）
> + `flowaccum/FlowField`（D8 流向 / 汇流累积）+ `HydrologyBlockCarver`（邻近段 IDW 雕刻）。
> 详见文首「2026-09-11 事实校正」#2。以下原文仅作 2026-08-26 阶段的历史留痕：

`worldgen/river/` 为 **RTF（FreeTerraForged）范式**：几何河网 + Zone1-4 平滑河谷雕刻 + `waterTable` 预计算水面。取代此前三轮 D8 全追踪（路线不合理/各流各的/河床断裂/破坏性切地形的全部根源）。

- **拓扑（`RTFRiverGenerator`，几何线段树）**：root 从 region 中心沿随机角度走 `terrainEQuick` 到海岸（`distanceToOcean`）→ 起点内陆 5%~50%、终点海岸 → **主河必到海**（构造保证）；fork 在父河 t∈[0.25,0.9] 分叉、夹角 ±FORK_ANGLE、长度 0.44×父长、源点高于汇合点门控（100% 下坡）+ 3 候选下坡偏置 → **树状汇流天然连通**。
- **雕刻（`ValleyRiverCarver`，纯函数）**：`finalHeight = min(carved, origHeight)`，四段连续函数（`Zone1 河床 = water − depth×smoothstep(1−d²/w²)` / `Zone2 岸阶 = lerp(water, valleyFloor, smoothstep)` / `Zone3 谷底 = water + bankHeight` / `Zone4 淡出 = lerp(valleyFloor, origHeight, smoothstep)`）→ **根治垂直崖、河床断裂、悬河、破坏性切槽**。
- **水面（`RiverNetwork.waterLevel`）**：`waterTable = clamp(1 − cAt/COAST_C, 0, 1)`（1=海岸）；`waterLevel = seaLevelY + rise×(1−waterTable)^1.5` —— 纯位置函数 → **汇口/湖口零落差、无逐节点 jitter**；海岸贴海平面、内陆平滑抬升。
- **采样（`RiverNetwork.sampleRiver`）**：region(512wu) plate 缓存（`RTFRiverGenerator.generateRivers` 确定性）→ 合并本 region + 8 邻 region 段 → bbox 快筛 + warped 距离 → 取「雕刻后地面最低」段（RTF min 语义，重叠区深河胜出）。
- **游戏落地**：`GeoGenesisTerrain.generateChunk` 内 `applyRiverValley` 把河谷雕刻**回写 `cell.height`**（预览/后续采样/落块一致）；`fillFromNoise` 只按 `rs.waterSurfaceY()` 灌水（`groundY < water − 0.5`，Streams `isStreamBed`）。
- **湖/河口**：`lakeMultiplier`（waterTable 高 + 中游段）把 Zone1 展宽 1~2.6× → 近海岸平坦区湖式/河口喇叭（`RiverSegmentType.LAKE`，`isLakeAt` 判定）。

> ⚠️ D8 追踪整套（`FlowField`/`FlowRiverBuilder`/`RiverGrid`/`RiverNode`/`GroundwaterField`/`LakeBuilder`/`ProfileSmoother`/`FractalParams`）与旧硬切雕刻已删除（2026-08-26）。参考：`参考/sources/FreeTerraForged/.../rivermap/`（BaseRiverGenerator/SimpleRiverGenerator/River/RiverWarp/UpliftRiverCarver/RiverConfig/RiverCarverSettings）。

## Configuration（`GeoGenesisConfig.COMMON`）

> River 参数由 `GeoGenesisConfig`「River Network」段暴露（2026-08-26 RTF 参数集），预览进程无 Forge 配置时走 `GeoGenesisTerrain` 构造默认值。

| 段 | Key | 默认 | 说明 |
|----|-----|------|------|
| Continent Field | `continentScale` | 1500.0 | 大陆噪声尺度（blocks），频率=1/scale |
| | `continentWarp` | 0.2 | 域扭曲强度 |
| | `continentThreshold` | 0.5 | 海陆阈值 c（landW 原点） |
| | `continentBias` | 0.0 | 海陆比偏置，**正=更多海，负=更多陆**（范围[-0.5,0.5]） |
| Ocean Spline | `deepOceanLoc`/`shelfLoc`/`shallowLoc`/`coastLoc` | 0.10/0.25/0.42/0.48 | 海洋样条控制点 x（c 空间位置） |
| | `deepOceanDepth`/`shelfDepth`/`shallowDepth` | -0.85/-0.25/-0.06 | 海洋样条控制点 y（深度 e） |
| | `deepOceanDeriv`/`shelfDeriv`/`shallowDeriv`/`coastDeriv` | 0.0 | 控制点导数（样条切线） |
| Coast & Seabed | `coastWidth` | 0.30 | 海岸过渡宽度（c-space，实际带宽=coastWidth*1.5） |
| | `seabedDetail` | 0.03 | 海床细节振幅（e 单位，范围[0,0.2]） |
| Province Weights | `provinceScale` | 2000.0 | 省权重噪声尺度 |
| | `cratonWeight`/`beltWeight`/`plateauWeight`/`basinWeight` | 1.0/1.0/1.0/0.8 | 克拉通/造山带/高原/盆地 省权重 |
| Land Process | `plainBase`/`plainRough` | 0.01/0.04 | 平原基准/起伏 |
| | `hillsLow`/`hillsHigh` | 0.10/0.25 | 丘陵起伏范围 |
| | `beltRidgePower`/`beltFoothill`/`beltPeak` | 1.5/0.15/0.95 | 造山带脊幂/山麓/峰高 |
| | `plateauBase`/`plateauTop`/`plateauSteps`/`plateauStepStrength` | 0.55/0.72/3/0.6 | 高原台地基面/顶/阶梯数/阶强 |
| | `basinBase` | 0.02 | 盆地基准 |
| World Height | `seaLevel` | 63 | 海平面（Y） |
| | `minY` | -64 | 世界底（Y） |
| | `maxY` | 320 | 最大地形高度（Y） |
| River Network | `riverEnabled` | true | 河网总开关 |
| | ⚠️ **（2026-09-16 更正）** ~~`riverRootCount` / `riverBedWidth` / `riverBedDepth` / `riverBankWidth` / `riverBankHeight` / `riverValleySize` / `riverFade`~~ | — | **这些键已不存在** —— 它们是 RTF 河网时代的参数，随 `worldgen/river/*` 于 2026-08-28 删除而移除。**现存只有 `riverEnabled`**；河网自身的参数改由 `hydrology/riverline/RiverLineParams.defaults()` 承载（不进 Forge Config） |

> **配置同步铁律**：增删 `GeoGenesisConfig` 字段，必须同步 `TerrainParams(defaults)` + `GeoGenesisGenerator(configParams)` + `GeoGenesisConfigScreen.buildParams` + `run/config/geogenesis-common.toml`（改默认值后必须同步 toml，否则用户看不到变化）。

## 关键陷阱（速查）

| # | 陷阱 | 对策 |
|---|------|------|
| 1 | 新建噪声节点未 `seed()` → NPE | 每 field 的 `seed()` 遍历所有内部节点（`Noises.seedAll`） |
| 2 | CODEC 用 `Codec.unit(x).stable()` 作 dispatch 元素 → WorldPreset 崩溃 | 必须用 `RecordCodecBuilder.create`（≥1 字段） |
| 3 | e→Y 映射用均匀线性（e=0→Y=128）→ 海岸巨型悬崖 | `heightFromE(e)` 以 e=0 锚定 seaLevel，非对称映射 |
| 4 | 海洋分支 `if(e>0) e=c` → c≈0.5 时 Y=191 | `eOcean = min(HeightCurve.eFromC(cBiased)+seabed, 0)` |
| 5 | landW 以 `c/coastWidth` 为原点 → 陆地分支恒=1 垂直悬崖 | `smoother(clamp((cBiased-threshold)/(coastWidth*1.5),0,1))` |
| 6 | 群系 `BuiltInRegistries` 静态解析 → 运行期 null | `HolderGetter<Biome>` 运行时 `getOrThrow` |
| 7 | `getBaseColumn` 未 override → 编译错 | Forge backport 抽象方法，必须实现 |
| 8 | 改 Config 默认值未同步 toml | 否则用户看不到变化 |

完整陷阱与历史教训见 `docs/06-历史归档/00-设计陷阱与经验教训-design-pitfalls.md`。

## Performance Notes

- 地形引擎 chunk 级缓存：`GeoGenesisTerrain` 按 chunk 网格（16×16）缓存 `Cell[]`，容量 **4096**、**真 LRU**（2026-09-11 起，`LinkedHashMap(accessOrder=true)`），跨 chunk 共享，无 tile 边界断裂。
- 侵蚀 tile 缓存：`CellGenerator`，容量 **256**、**真 LRU**（按 `lastAccess` 淘汰最久未访问者），**无 TTL**；含 `CacheStats` 命中率埋点（`chunkCacheStats()` / `tileCacheStats()`）。
  - ⚠️ 2026-09-11 校正：原述「256 上限，LRU 半清」与「`TileCache` + 30s TTL」均**失实**（后者是 FreeTerraForged 的设计，不是本项目的）。
- `getBaseHeight` / `getBaseColumn` 走**非阻塞两级降级**（2026-09-11 修复）：已生成 chunk 取缓存精确值；未生成则廉价重算 —— **绝不触发冷侵蚀 tile**（原实现单次可达 ~2.2s）。
- 侵蚀（`ErosionEngine`）与河网（`RiverLineNetwork`）均为确定性纯函数、跨 chunk 无缝，热路径无注册表查找。
- 预览 `getRegionCells` 直接采样 `CellGenerator`（纯 Java，不启动 MC），复用与游戏同一套地形逻辑。

## 参考项目（World-Preview-TFC）

地形预览参考实现见 `参考/archived/World-Preview-TFC-main`：它用后台独立服务器真实调用 `ChunkGenerator`/`BiomeSource` 采样，逐 chunk 段渐进显现（计算期间仅显示 "loading"）。我们的预览（`PreviewDisplay` + `TerrainPreview`）采用 `GeoGenesisTerrain.sampleCell` 直接采样 + 真实进度回调，实现更细的进度反馈。
