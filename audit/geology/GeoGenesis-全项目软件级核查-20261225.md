# GeoGenesis 全项目“软件级地形建模”核查（2026-12-25）

> 范围：`forge-1.20.1-47.4.10-mdk/src/main`、`src/v2`、`src/diagnostics`（静态阅读为主）。
> 不含用户已确认归口到后续“水文升级”的 §7.2 产沙耦合实现；但水文现有代码作为结构现状一并核查。
> 方法：三路并行只读扫描（高度链/重复实现、单位量程/阈值、分层/状态/门禁/文档）+ 主代理逐条回读源码复核。
> 本轮未改代码、未重新跑全量门禁；最近一次全量门禁为 `b9545465`（11m46s PASS）。

## 一、结论（先给判断）

**没有达到“整个项目已经统一化、模块化的地形建模软件级”。**
**核心高度链（地形高度主路径）已基本统一，工程外围仍有明确结构欠账。**

| 维度 | 评级 | 一句话判断 |
|---|---|---|
| 高度链唯一性 | **基本达标（B+）** | 生产 V2 高度主链单一路径；`HeightCurve` 是唯一 e↔Y 换算；预览已委托生产曲线；但 `PrecipField` 绕缓存、V2 站点布局未扭曲、`CrustField` 两套海洋局部层仍在 |
| 分层与核心纯度 | **部分达标（B-/C+）** | 172 个核心文件独立编译、无真实 MC/Forge import（白名单 67 个）；但 `Cell → Climate → ForgeConfigSpec` 技术债仍在，`GeoGenesisTerrain` 应用门面放在核心包，水文 49 文件 2.55 万行整体豁免验证 |
| 单位 / 量程一致性 | **部分达标（C+）** | e↔Y 与多数边界换算统一；Morph `_BLOCKS`→`_WU`、`TerrainParams`/水文 `STEP` 单位注释、legacy/V2 米↔e 已收口（2026-12-25）；仍有约 300 处裸阈值不在 `TerrainScale` |
| 模块化 / 可维护性 | **未达标（C-）** | 75 个方法超过 80 行（最长 607 行）；5,617 行 `ModelHydrologyProvider`、4,740 行 `DeterministicSkeleton`、3,525 行 `PreviewDisplay`、2,285 行 `TectonicField`、2,162 行 `GeoGenesisGenerator`；死代码与 v2 归档残留仍在源码树 |
| 确定性与缓存一致性 | **部分达标（B-/C+）** | 纯函数、缓存、`ProcessRuntime` 同步总体扎实；`sampleHeightNonBlocking` 缓存依赖、`surfaceTileIfCached` 材料投影、`TectonicField.setSeed` ThreadLocal 缓存、`LongObjectCache.clear` 原子性均已修复；剩余全局静态可变状态（批次 B） |
| 门禁 / 文档可信度 | **部分达标（B-/C+）** | 门禁 33 个依赖覆盖面不小且有自测负控；但 `verifyV2` 不在主门禁、MC 落块/装饰/洞穴适配层无门禁、`AGENTS.md`/`PARAMETERS-V2.md`/`HYDROLOGY.md` 多处数值过期 |

**总体判断**：最近 7.1/7.3/7.4 的方向是对的（统一高度节点、岩性来源、阈值守卫、门禁补强），没有再造平行高度链；但**离“以后升级不会再拆墙换墙”还差一轮结构性收口**，估计还需 **3 批 / 约 4–6 个推进回合**（见 §五）。不建议现在宣布整个项目达到软件级。

---

## 二、已经达标 / 值得保持的部分

1. **生产高度链单一路径**（不含 legacy P1 冻结臂）：
   `GeoGenesisGenerator.fillFromNoise → GeoGenesisTerrain.getChunkCells → CellGenerator.sample/extractFromTile → BaseWorldSampler → MorphTerrainSampler.terrainSample → V2BaseProvider/V2InfiniteTerrain → CrustField/MorphLandField/MorphOceanAssembler → HeightCurve`。
   生产 `CellGenerator` 只建一份 `BaseWorldSampler`（`CellGenerator.java:216`），并传入 `ProcessContext`（`:128`、`ProcessContext.java:195-199`）；旧文档“每世界两份”已不成立。
2. **e↔Y 换算统一**：`HeightCurve.heightFromE` / `eFromHeightF` / `clampNaturalSurface` 被 `CellGenerator`、`GeoGenesisTerrain`、`BaseWorldSampler`、`MorphTerrainSampler`、`ProcessContext` 共用；预览 `PreviewDisplay`/`PlanePainter`/`TerrainPreview` 已委托 `HeightCurve`，**不再有两份复制公式**。
3. **核心纯度机制有效**：`verifyBaseCore` 实际核心闭包 **172 文件**、白名单 **67 文件**（18 显式 + 49 `hydrology/**`）；非白名单核心文件无真实 MC/Forge import（`com.mojang` 仅 DFU 序列化，允许）；`verifyV2Purity` 当前 0 违规。
4. **V2 缓存与并发基础较稳**：`BaseWorldSampler` 原子发布缓存、`TectonicField` `VarHandle` 发布 + `ThreadLocal` scratch、`ProcessRuntime` 用 `synchronized(gate)` 保护完成表/请求表；诊断计时与地形输出分离；生产无 `Math.random`。
5. **门禁与守卫有真实抓手**：`runWorldgenGate` 33 个依赖；`verifyTerrainScale` 有 5 条自测负控；`ProductionMaterialProbe` 做生产材料与正/逆序逐位一致；`RockSequenceProbe`/`RockWarpProbe` 守住岩性两处口径；精确预览走生产 `getChunkCells`。

---

## 三、问题清单（按严重度）

### P0：会破坏“确定性/最终地形唯一”或核心边界

1. **地物放置高度随缓存命中变化（直接违反地物放置铁律）—— ✅ 2026-12-25 已修复**
   - 原缺陷：`GeoGenesisTerrain.sampleHeightNonBlocking` 已缓存 chunk 返回含侵蚀/水文雕刻的最终 `Cell.height`，
     未缓存返回 B 高度；`sampleCellLight` 还有 `-Dgeogenesis.biomeExactP` 缓存依赖实验臂。
   - 修复：`sampleHeightNonBlocking` 一律走 `CellGenerator.sampleHeightNonBlocking` 的确定性 B 面高度，
     删除缓存分支与 tier 计数、删除 `biomeExactP`/`applyCachedTileDelta`；`getBaseHeight/getBaseColumn`
     注释与契约同步。结构底座仍由 `fillFromNoise` 以同一 B 目标确定性整平。
   - 验证：`ProductionMaterialProbe` 扩展为 64 个放置点冷态/已缓存/直采逐位一致、冷查询零 chunk 生成、
     且窗口内最终地形 64/64 与 B 不同（防空过）；`P1CellRenderProbe` 三个 SHA 即可 → 不变。
2. **`Cell → Climate → ForgeConfigSpec` 核心边界技术债 —— ✅ 2026-12-25 已解耦**
   - 原缺陷：`Cell` 持有 `Climate`，`Climate`/`ClimateZone` 直读 `GeoGenesisConfig`/`ConfigSafe`（Forge），
     `verifyBaseCore` 只能白名单放行；`Climate` javadoc 还误称零依赖。
   - 修复：新增纯 Java `ClimateThresholds` 不可变快照（13 阈值 + 默认回退值）；`Climate`/`ClimateZone`
     只读快照、删除 `loadFromConfig` 与 Forge import；应用层新增 `ClimateConfigAdapter.snapshot()/sync()`
     与 `ClimateConfigEvents`（`ModConfigEvent.Loading/Reloading`），并接入 `GeoGenesisMod`、
     配置屏 `doApply()` 与 `BaseWorldConfigAdapter.snapshot()` 兜底同步。
   - 结果：`Cell`/`Climate`/`ClimateZone` 从 `verifyBaseCore` 白名单移除，核心闭包 172→**176 文件**、
     白名单 67→**64**；默认/探针输出逐位不变（P1 三 SHA、V2 `deltaSha=e6ee1b9f…`）。
   - 剩余边界债：`CellGenerator`/`GeoGenesisTerrain` 仍直读 Forge 配置（白名单 ⚠ 项），
     `RecordSerializer`/`CaveCarver`/`BiomeClassifier` 属应用适配。
3. **自定义世界高度范围会被写死的 V2 剖面常量算错 —— ✅ 2026-12-25 已修复**
   - 原缺陷：`TerrainScale.V2_OCEAN_FLOOR_E` 写死 `-(63-20)/127`；`HeightCurve.legacySeaSlope` 写死 `-64`；
     `V2BaseProvider.SEA_DEPTH_E=0.32` 固定；`MorphOceanAssembler` 用固定 236/127 块/e 换算。
   - 修复：`TerrainScale` 增 `seaSlopeBlocksPerE(profile)=seaLevel-worldMin`、
     `v2OceanFloorE(profile)=-(seaLevel-surfaceMin)/seaSlope`；`HeightCurve` 海侧斜率走 profile；
     `CrustField.oceanLocalDeltaV2` 增带 `oceanFloorE` 重载，`MorphTerrainSampler` 用 profile 派生值
     （含 seamount checker）；`V2BaseProvider` 增 profile 构造并按可用海深比例派生 `seaDepthE`；
     `MorphOceanAssembler.withHeightBlocks` 用当前 `HeightCurve.heightFromE(e)-seaLevelY`。
   - 默认 v2-512 精确不变（127、-43/127、0.32 逐位保持）；`HeightProfileProbe` 增自定义
     `sea=80/surfaceMin=37` 派生与 `MorphTerrainSampler` 生产采样窗口检查（finite/包络/海陆存在）。
4. **V2 高度用扭曲板界，站点类型布局却用未扭曲板界 —— ✅ 2026-12-25 已修复**
   - 原缺陷：`sampleLayout`/`tectonicLayout` 用 `crust.sampleWarpedTectonics`，`siteLayout` 用未扭曲
     `tectonic.sample`；`V2SiteTypeSelector` 生产默认走它。
   - 量化：41×41（步长 2000 块）网格 1681 点 `siteLayout` vs 扭曲版：43.2% 点位有差异、
     19.6% 差异 >0.05、116 点主导类型变化、maxAbs=1.0。
   - 修复：`V2InfiniteTerrain.SITE_LAYOUT_WARPED` 默认开（`=false` 回退未扭曲），`siteLayout` 用
     `crust.sampleWarpedTectonics`；精确 256²/192² A/B：高地窗 elevation 45.1%/terrain_type 33.4%
     （差值仅河谷/边线）、rift 窗 elevation 96.1%/terrain_type 88.8%（整体色阶微移，无新峭壁/破面），
     目检轮廓一致；`SCHEMA_VERSION` 235→236，`ProcessContext`/`PreviewCacheKeys` 隔离两臂。
5. **`PrecipField` 绕过 `BaseWorldSampler` 的 e 缓存 —— ✅ 2026-12-25 已修复**
   - 原缺陷：`BaseWorldSampler` 把 `terrain::height` 传给 `PrecipField`，绕过自身 `sampleE` 缓存重复求值。
   - 修复：改接 `this::height`（复用 `BaseWorldSampler.sampleE` 缓存）；`PrecipField` 构造期不回调 height，
     `sampleCache` 构造末赋值；输出逐位不变（P1 三 SHA / `deltaSha=e6ee1b9f…` / V2Envelope 不变）。

### P1：结构债——重复实现、单位混乱、巨型类、全局状态

6. **`CrustField` 两套海洋局部层实现并存且已有分叉**
   - 6 参 `oceanLocalDelta(ts, age, continental, wx, wz, seed)`（`CrustField.java:290-323`）内联噪声并乘 `oceanGate`；
   - 7 参 `oceanLocalDelta(ts, wx, wz, seed, age)`（`:399-429`）复用 `oceanReliefE` 但**没有 `oceanGate`**；非 V2 海山检查器走 7 参（`MorphTerrainSampler.java:396-399`），生产非 V2 高度走 6 参（`:582`），两处同概念公式已分叉。
   - 另有 legacy `CrustField.of`（`:459-584`）与 V2 `base` 并存，`OCEAN_PLATEAU_MODEL` 等常量只服务诊断；`METERS_PER_E=11000`（`:168`）与 `V2_METERS_PER_E=4500/0.92≈4891`（`:344`）同一 `e` 符号物理米制不同。
7. **单位标签与真实量程不符（Morph 最严重）**
   - ~~`MorphBoundaryGeometry.java:58-63` `WARP_DISPLACEMENT_BLOCKS=100 / BAND_TOTAL_BLOCKS=240 / BAND_HALF_BLOCKS=120 / HALO_BLOCKS=120`，以及 `MorphLandField.java:74-85` `TILE_BLOCKS=1024 / QUERY_RADIUS=728 / MAX_SEG_BLOCKS=2.0`，实际都直接作用在 **wu 坐标**上~~ ✅ 2026-12-25 已收口：
     改名 `WARP_DISPLACEMENT_WU`/`BAND_TOTAL_WU`/`BAND_HALF_WU`/`HALO_WU` 与 `TILE_WU`/`QUERY_RADIUS_WU`/`MAX_SEG_WU`，
     同步 `MorphBoundaryGeometry`/`MorphLandField`/`MorphGeometryTransform`/`MorphRegionPartition` 的坐标注释为 wu
     （并注明 1 wu = horizontalScale block，默认 2）；行为逐位不变。
   - ~~`MorphOceanAssembler.java:23-34` 仍写 `OCEAN_DEPTH=63`、`BLOCKS_PER_E_LAND=236`、`BLOCKS_PER_E_SEA=127`；`MorphTerrainSampler.java:227` `2200/11000*127` 写死旧剖面~~ ✅ 2026-12-25 已收口：
     `MorphOceanAssembler` 私有常量改名 `LEGACY_OCEAN_DEPTH_BLOCKS`/`LEGACY_BLOCKS_PER_E_LAND`，公共 `BLOCKS_PER_E_SEA` 保留 API
     但注明“仅 legacy 诊断路径，生产绑定 heightBlocksFromE 后不读”；删除未使用的死常量 `MorphTerrainSampler.ACTIVE_SHELF_DROP_BLOCKS`。
   - ~~`TerrainParams.java:29,120-124` 的噪声尺度注释写“块”，实际按 wu 使用；`defaults()` 默认仍是 legacy 320 口径~~ ✅ 2026-12-25 已收口（文档口径，数值不变）：
     噪声尺度注释改 wu（并修正 continentScale 默认 4000 说明）；`defaults()` 增 javadoc 明确其为 legacy-320 兼容默认，
     仅服务旧存档/旧探针/未注入 profile 的回退；新世界纵向范围由 `HeightProfile`（默认 v2-512）给出。
   - ~~`ModelHydrologyProvider.java:155` 注释写 `STEP` 是 wu，实际按 blocks~~ ✅ 2026-12-25 已收口：
     `STEP` 注释改为 MC block（默认 2 blocks = 1 wu，hs=2），删除重复错误注释并同步窗口布局说明。
   - ~~`CrustField` legacy `METERS_PER_E=11000` 与 V2 `V2_METERS_PER_E≈4891` 并存且注释易混~~ ✅ 2026-12-25 已收口：
     legacy 常量改名 `LEGACY_METERS_PER_E` 并注明仅 legacy `oceanLocalDelta`/`of` 路径使用；V2 路径用 `V2_METERS_PER_E`；
     `verifyTerrainScale` 单位豁免名单同步登记。
8. **阈值治理仍窄，`TerrainScale` 的“全部高度阈值”声明不成立**
   - `verifyTerrainScale` 只扫 12 个文件的 `static final *_E` 声明；关键字扫描在这 12 个文件里仍有约 45 处内联数字阈值（`smoothstep/smoothMin/softPos/clamp` 等），全仓约 300 处（52 文件）。
   - 典型未收口：`CrustField.java:300,317,371,378,427,557` 重复 `smoothstep(0.30,0.70,continental01)` / `(0.15,0.75,age)`；`OceanFeatures.java:203-553` 11+ 处内联 e 阈值；`V2InfiniteCrustField.java:39,56,86,353-356,489-510` 的 raw/e 阈值；`V2TypeHeightRange.java` 表；`BiomeClassifier.java:159-162,254-258,490` 的雪线/海滩 e 阈值；`V2HotspotChainField`、`LandFeatures` 的 e 常量；`CoastalDrivers` 的若干无量纲窗；`CellGenerator`/`ProcessContext` 的 0.97/0.98 软顶重复。
   - `TerrainParams.MAX_LAND_HI_E=0.95` 与 `MorphScale.LAND_E_CAP=0.95` 双写；`MorphScale.E_SOFT_KNEE_E=0.02` 与 `TerrainScale.E_SOFT_KNEE_E=0.02` 双写；`verifyV2ParameterRegistry` 只扫 `src/v2/java` 且只查名字是否出现，不看数值/单位/是否仍在用。
   - ✅ 2026-12-25 已先加跨契约一致性守卫：`verifyTerrainScale` 除扫描外，校验
     `MorphScale.E_SOFT_KNEE_E == TerrainScale.E_SOFT_KNEE_E` 与 `MorphScale.LAND_E_CAP == TerrainParams.MAX_LAND_HI_E`
     （不相等直接红）；其余裸阈值收口仍待后续。
9. **巨型类与超长函数（与“单函数 ≤80 行”规则冲突）**
   - 近似统计：**75 个方法 >80 行**；最长：`DeterministicSkeleton.java:2884` 607 行、`HydrologyPipeline.java:392` 502 行、`GeoGenesisConfig.java:462` 465 行、`TectonicField.java:1074` 438 行、`HydrologyPipeline.java:457` 436 行、`ModelHydrologyProvider.java:2614` 418 行、`ErosionEngine.java:891` 304 行、`GeoGenesisGenerator.java:1249` 292 行、`MorphTerrainSampler.java:526` 165 行、`GeoGenesisTerrain.java:743` 139 行、`CrustField.java:459` 126 行。
   - 大类：`ModelHydrologyProvider` 5,617 行、`DeterministicSkeleton` 4,740、`PreviewDisplay` 3,525、`GeoGenesisConfigScreen` 2,301、`TectonicField` 2,285、`GeoGenesisGenerator` 2,162、`ErosionEngine` 1,448、`MorphLandField` 1,322、`GeoGenesisTerrain` 976、`MorphTerrainSampler` 861、`ParticleTile` 872。
   - 包职责混合：`GeoGenesisTerrain`（核心 `terrain` 包）同时承担 chunk 缓存、P 运行时生命周期、水文实验调度、表面水写回、盆地沉积、湿地/地面写回、预加载；`morph` 包混有纯内核（`MorphScale`/`MorphLandField`/配方）与集成桥（`V2BaseProvider`/`MorphTerrainSampler`/`MorphCellAdapter`）；`hydrology` 49 文件 2.55 万行整体豁免核心验证，内部深度互耦。
10. **全局静态可变状态削弱多实例/多世界隔离**
    - `CaveShape.java:108-138,177-179,484-490`、`CaveBiomeSelector.java:165` 静态种子/配置/调试倍率；`OreVeins.java:294-311,327-377,404-408,701-703` 静态 seed/config/cache；`GeoGenesisGenerator.java:104,485,653-672` 静态世界参数/自定义树开关；`WorldHeightSettings.java:20-22` 静态 minY/maxY/sea；`VanillaDecorationFilter.java:164-166,204,231` 静态缓存与开关；`GeoGenesisTerrain.java:113` `public static volatile RIVER_CUT_NONNEGATIVE`；`ContinuousRiverNetwork.java:525-1382` 约 10 个 `public static volatile` 行为开关；`LakeWaterBalance`/`DirectionRule` 静态旋钮。
    - 同进程多世界/预览与服务器并存时可能互相污染（全局静态状态仍在，批次 B 处理）。
    - ~~`TectonicField.setSeed` 未清 `ThreadLocal` 的 `pairValid` 窗口缓存；`LongObjectCache.clear()` 非原子~~ ✅ 2026-12-25 已修复：
      `TectonicField` 增 `seedEpoch`，`SampleScratch` 增 `pairEpoch`，`ensurePairCache` 校验世代、`setSeed` 递增；
      `LongObjectCache` 共享表改 volatile 引用并先换新表再递增 `epoch`，读端按 `(epoch, map)` 快照同步本地表。
      新增 `CoreCacheConsistencyProbe`（已入 `runWorldgenGate`）：`setSeed` 后同窗口采样与新建同种子实例逐位一致，
      并发读者在 `clear` 返回后不再读到旧值。
    - ~~`CellGenerator.extractFromTile` 的材料投影依赖 `projectableSurface`（`surfaceTileIfCached`）~~ ✅ 2026-12-25 已修复：
      `ProcessRuntime.Sample` 新增随结果返回的 `SurfaceTile surface`（main owner，与本次精确 P 同一组装），
      `extractFromTile` 直接消费、不再查 `completed` LRU；`remember` 不把 `SurfaceTile` 引用存入有界点缓存
      （避免长期运行持有已淘汰 tile）；`ProcessRuntimeCheck` 增 `completedTiles=1` 跨 tile 边界回归
      （旧查询 `surfaceTileIfCached` 为 null，新 `exactP` 仍返回 main surface）。
11. ~~**死代码 / 残留 / 归档仍留在源码树**~~ ✅ 2026-12-25 批次 B-2/B-3 已清理
    - **已处理**：删除 `MacroClimateHint`、`RuneErosionFilter`（连同 `RuneErosionCheck` 与两份 Rune license）、
      `WorldChannelGeometry`（+Probe）、`SurfaceCellAdapter`（+2 探针）、`LandFeatures`（+2 探针）与 `Cell.landFeat`；
      `CellGenerator` 删除死字段/方法（`tempFreq/tempWarp/humidityNoise/climateRegion/regionWarp`、
      `landFactorAt`/`lfEntries`/`clearEqCache`、`terrainEQuick`、`elevationTempDrop/elevationMoistureDrop/continentMoisture`、
      `volcanoClass`、`cfgDbl/cfgBool`、`clamp/saturate/smoothstep`）并把 `classifyTerrain` 收敛为单一 7 参签名；
      `GeoGenesisTerrain` 删除恒写无穷大的 `fillRiverDistance` 与死常量 `LAKE_ESCAPE_LEVEL`；
      `MorphTerrainSampler` 删除未用 `V2HotspotChainField` import；31 个诊断迁移 `terrainEQuick`→`terrainE`；
      V2 归档 74 文件（66 历史归档 + 7 编译死辅助类 + `V2HotspotChainField` 占位）`git mv` 至 `_archive/terrain-v2/src/`，
      `src/v2/java` 仅保留 8 个生产类，`build.gradle` 删除 `v2ArchivedSources` 排除清单。验证：`verifyBaseCore` PASS（核心 164 / 白名单 62）、
      `verifyV2` PASS、`runDocGuard` PASS、`runWorldgenGate` PASS（13m38s，42 tasks）。
    - 原始发现（保留作证据）：生产零引用 main 类：`MacroClimateHint`（无任何引用）、`RuneErosionFilter`（仅 `RuneErosionCheck` 验证，且被 `verifyBaseCore` 自检持续跑）、`WorldChannelGeometry`（仅探针）、`SurfaceCellAdapter`（仅探针）；`LandFeatures` 无生产实例化（仅 `CellGenerator` 旧签名/注释）。
    - `CellGenerator` 死字段/死方法：`tempFreq/tempWarp/humidityNoise/climateRegion/regionWarp`（`:38-44,82-91,222-225` 只赋值/播种不读）、`landFactorAt`/`lfEntries`/`clearEqCache`、`terrainEQuick`（仅诊断）、`elevationTempDrop/elevationMoistureDrop/continentMoisture`（与 `BaseWorldSampler` 重复且零调用）、`cfgDbl/cfgBool`、`LAKE_ESCAPE_LEVEL`、`fillRiverDistance` 恒写无穷大（oasis 距离永久禁用）。
    - `Cell.landFeat` 全仓无赋值（`MorphCellAdapter` 只拷 `oceanFeat`；`BaseColumn` 注释声称两者都拷是假的）；`CellGenerator.volcanoClass/classifyTerrain` 的 `landFeat` 分支因此是死分支。
    - `src/v2/java` 82 文件中 **66 个归档排除项**（不参与 main/v2Preview 编译），仅 16 个生产文件；其中 `V2PreviewFrame/Metadata/Output/Painting`、`V2ReferenceCoastal/Erosion`、`V2ZeroContour` 等 7 个仍被编译但无生产/诊断引用；`V2HotspotChainField.java`（v2 版）只是 4 行迁移占位注释。
    - `MorphTerrainSampler` 有未使用 import `V2HotspotChainField`；`CrustField.of` legacy 模型仅诊断；`MorphOceanAssembler` 旧插值路径仅诊断。
12. ~~**门禁覆盖缺口**~~ ◐ 2026-12-25 批次 C 已补核心可接入项：
    - ✅ `verifyV2`（Envelope/LayerConsistency/Uplift/Registry/Purity）已纳入 `runWorldgenGate`；
      ✅ 预览一致性 `runPreviewUnifiedProbe`/`runPreviewSameSourceProbe` 已纳入；
      ✅ 新增 `runWorldStateIsolationProbe`（静态世界状态 A→B→恢复逐位一致）入主门禁；
      ✅ `P1CellRenderProbe` 与 `ProcessRuntimeCheck` 靠抛异常让 `JavaExec` 失败，AGENTS 探针铁律已改为
        「非零退出（`System.exit(非零)` 或未捕获异常）」，措辞与实现对齐；`src/test` 仍为空、靠探针。
    - ⚠ 仍需 MC 运行时引导的整链门禁（`fillTerrainColumn`/树特征放置、`applyBiomeDecoration` MC 侧、
      `CaveCarver`/`applyCarvers`、`StructurePlacementAdapter`/`createStructures` 集成、生产窗完整
      `sedimentThickness/depositSediment`、`ConfigEffectProbe` 全键）**未纳入**：前几项需真实 MC
      bootstrap（probe JVM 无 Forge 引导），`ConfigEffectProbe` 默认轻量键全跑仍过慢（十余分钟级）。
      生产窗 `SurfaceWaterWritebackProbe`/`ProductionMaterialProbe`/`StructurePlacementGateProbe`/
      `OreFilterBehaviorProbe`/`CaveShapeProbe` 已在门禁内覆盖纯 Java/可离线部分。
13. ~~**文档与代码事实不一致（部分已过时）**~~ ✅ 2026-12-25 批次 C 已同步主要条目（下文保留原始发现作证据）：
    AGENTS 计数（核心 165/白名单 62）、`BaseWorldSampler` 生产共享一份、`HeightCurve` 预览委托、
    诊断 652/517/165；PARAMETERS-V2 的 `LAND_TARGET` 0.38、`COAST_AMPLITUDE` 0.20、斜率 413/Y≈476、
    `PEN_*`/`LOBE_BLEND`/`HS_TRAIL`/已删开关；HYDROLOGY schema 236 / `modelStep=2` / docs 版本保护说明；
    `Climate` 与 `BaseColumn` 注释、Morph 单位与 `STEP` 单位、cascade 默认 0.5、`intlandResolved` 拼写。
    原始发现（证据）：
    - `AGENTS.md:105` 写核心 104/白名单 62，实际 172/67；`:121,200-203` 写“每世界两份 `BaseWorldSampler`”，实际共享一份（仅预览面板/诊断另建）；`:126` 写“HeightCurve 预览两份复制”，实际已委托；`:314-323` 写诊断 446/340/101，实际 655 文件/520 `*Probe|*Check`/166 含 `System.exit`。
    - `PARAMETERS-V2.md`：`LAND_TARGET` 0.45（代码 0.38）、`COAST_AMPLITUDE` 0.36（代码 0.20）、陆侧斜率/峰顶仍写 236.44/Y≈299（代码 v2 为 413 格/e、Y≈476）、`PLATE_SPACING` 仍写 2400wu（V2 `V2_REFERENCE` 为 1800wu）、`V2_SITE_TYPES/v2TypeBias/v2ContinentRadiusScale` 等已不存在/改名；未登记 `TerrainScale` 常量。
    - `HYDROLOGY.md`：顶部 schema 223 / 下文 232（当前 235）；`modelStep` 写 4（代码 2）；`hydrologyModelPipelineEnabled` 已无读取；`docs/` 被忽略的说法已过期（24 个受版本保护文档）。
    - 其它：`Climate.java` “零依赖”；`BaseColumn.java:33-35` `landFeat` 注释；`MorphBoundaryGeometry/MorphLandField` `_BLOCKS` 单位；`ModelHydrologyProvider.java:155` `STEP` 单位；`ParticleErosionConfigAdapter` 默认 cascade 0.8 与 `GeoGenesisConfig` 0.5/注释 0.3 不一致；`geogenesis.intlandResolved` 拼写错误（`ModelHydrologyProvider.java:535` 实验键列表）。

---

## 四、为什么仍会“拆墙换墙”（机制分析）

1. **同一概念存在多个实现入口**：`CrustField` 6/7 参海洋层、`MorphScale`/`TerrainScale` 双 e 契约、`Cell`/`BaseColumn` 双列载体、legacy/V2 双高度臂、预览 B-only/精确档双采样。改动若只覆盖一条路径，就会出现“改了这边、那边没变”。
2. **阈值没有单一事实源**：`TerrainScale` 只覆盖 12 文件的静态 `_E` 常量；内联 `smoothstep`/`smoothMin`、`OceanFeatures`、`V2InfiniteCrustField`、`V2TypeHeightRange`、`BiomeClassifier` 等大量阈值在守卫盲区。
3. **巨型类与超长函数**：`TectonicField.sample` 438 行、`MorphTerrainSampler.terrainSample` 165 行、`GeoGenesisTerrain.applyHydrologyValley` 139 行、`GeoGenesisGenerator` 单函数 292 行，任何局部修改都要同时推理多个子系统，正是历史上“边界/量程/缓存”类回归的温床。
4. **核心与配置/运行层未完全解耦**：`Climate` 读 Forge 配置、`GeoGenesisTerrain` 同时是核心门面与应用装配、`hydrology` 整包豁免验证；一旦改动跨边界，编译门禁不能提前报警。
5. **确定性契约存在“例外路径”**：`sampleHeightNonBlocking` 的缓存分支与 `surfaceTileIfCached` 材料投影已修复；目前仅保留 `sampleCellLight` 的 B-only 口径（需在应用层明确其用途）。
6. **文档/参数台账滞后**：`AGENTS`/`PARAMETERS-V2`/`HYDROLOGY` 仍留有多个过期数值与类名，下一轮开发按文档会改错位置（本轮核查就发现多处）。

---

## 五、建议收口路线（若用户要求达到“软件级”再开功能）

> 以下不含已归口水文升级的 §7.2 产沙耦合；水文自身巨型类/静态开关建议与水文升级合并处理，避免二次拆墙。

### 批次 A：确定性/边界 P0（约 2 回合，先案后码 + A/B）
1. ~~解决 `sampleHeightNonBlocking` 缓存依赖~~ ✅ 2026-12-25 已完成：确定性 B 面放置高度契约（缓存无关），
   删除 `biomeExactP`/`applyCachedTileDelta`，`ProductionMaterialProbe` 守冷/缓存/直采同值与零 chunk 生成。
2. ~~自定义 `HeightProfile` 推导~~ ✅ 2026-12-25 已完成：`TerrainScale.seaSlopeBlocksPerE/v2OceanFloorE`
   按 profile 派生；`HeightCurve`/`CrustField`/`MorphTerrainSampler`/`V2BaseProvider`/`MorphOceanAssembler`
   接入；默认 v2-512 数值逐位不变，`HeightProfileProbe` 覆盖自定义 sea=80 窗口。
3. ~~对齐 V2 `siteLayout` 与 `sampleLayout` 的扭曲板界，并修正 `PrecipField` 缓存同源回调~~ ✅ 2026-12-25 已完成：
   `siteLayout` 扭曲默认开（SCHEMA 236，A/B 目检通过）；`PrecipField` 改走 `BaseWorldSampler.height` 缓存。
4. ~~`Cell → Climate → ForgeConfigSpec` 解耦~~ ✅ 2026-12-25 已完成：`ClimateThresholds` 快照 +
   `ClimateConfigAdapter`/`ClimateConfigEvents`；`Cell`/`Climate`/`ClimateZone` 移出白名单（核心 176/白名 64）。
   剩余 `CellGenerator`/`GeoGenesisTerrain` 读 Forge 配置待后续迁移。
5. ~~清理 `TectonicField.setSeed` ThreadLocal 缓存、`LongObjectCache.clear` 原子性、`surfaceTileIfCached` 材料投影契约~~ ✅ 2026-12-25 已完成：
   `TectonicField.seedEpoch`/`SampleScratch.pairEpoch`；`LongObjectCache` volatile 换表 + epoch 快照；
   `ProcessRuntime.Sample` 随 `exactP` 携带 main owner `SurfaceTile`，`CellGenerator.extractFromTile` 不再查 completed LRU；
   `ProcessRuntimeCheck` + `CoreCacheConsistencyProbe` 入 `runWorldgenGate`。

### 批次 B：模块化/单位 P1（约 2–3 回合）
1. ~~拆巨型类/长函数：优先 `TectonicField.sample`、`MorphTerrainSampler.terrainSample`、`ErosionEngine.simulateDrop`、`GeoGenesisTerrain.applyHydrologyValley`、`GeoGenesisGenerator` 单函数、`ModelHydrologyProvider.decideColumn`/`HydrologyPipeline`（后两者可并入水文升级）；目标公共方法 ≤80 行、每类单一职责。~~ ◐ 2026-12-25 核心层已完成（B-5）：
   `TectonicField.sample` 拆为 `findSeedNeighbours`/`boundaryGeometry`/`classifyBoundary`/`samplePairVotes`（`pairWeight`/`accumulatePair`/`summarizeVotes`）/`buildSample`；
   `MorphTerrainSampler.terrainSample` 拆为 `sampleBaseStage`/`computeLandStage`/`guardSeaBed`；
   `ErosionEngine.runErosionOnFlat` 拆为 `prepareRegolith`/`buildAllBrushes`/`runDropsForIteration`，`simulateDrop` 拆为 `DropCtx`/`DropState`/`advanceDrop`/`postMoveDrop`/`modulateErosion`/`applyBrush`；
   `GeoGenesisTerrain.applyHydrologyValley` 拆为 `loadHydrologyColumns`/`applyLakeColumn`/`applyRiverColumn`/`clampNaturalSurfaceCells`；
   `GeoGenesisGenerator.fillTerrainColumn`/`chooseSurface` 拆出 `prepareColumnRock`/`columnStateAt`/`subSurfaceState`/`visualChoice`/`naturalChoice`；
   `OceanFeatures.compute` 拆出 `ridgeContribution`/`arcContribution`；`CrustField.of` 拆出 `plateauEBase`；`MorphLandField.sample` 拆出 `composeE`。
   剩余超 80 行公共方法仅 `GeoGenesisConfig`/`ConfigKeyCatalog`/`ParticleTile.buildInternal`/`spawnAt`/`placeCustomTrees`/`MorphTerrainSampler` 构造器；`hydrology/**` 与 `client/**` 长函数留待水文升级/后续。行为零变化（`deltaSha=e6ee1b9f…`、`P1CellRenderProbe`/`ProcessRuntimeCheck` 不变）；`runWorldgenGate` PASS（13m02s，42 tasks）。
2. ~~单位收口：Morph 的 `_BLOCKS` 常量改名 `_WU` 或按 `hs` 换算；`TerrainParams` 噪声尺度注释改 wu；`ModelHydrologyProvider.STEP` 注释改 blocks；统一 legacy/V2 米↔e 说明；把 `TerrainParams` 默认与新世界 `HeightProfile` 解耦~~ ✅ 2026-12-25 已完成：
   Morph `_BLOCKS`→`_WU`（MorphBoundaryGeometry/MorphLandField）+ 坐标注释统一；MorphOceanAssembler legacy 常量改名并标注；
   删除死常量 `ACTIVE_SHELF_DROP_BLOCKS`；`TerrainParams` 噪声尺度注释改 wu 且 `defaults()` 标注 legacy-320 兼容；
   `ModelHydrologyProvider.STEP` 改 MC block；`CrustField` `LEGACY_METERS_PER_E` 与 `V2_METERS_PER_E` 分开口径；
   `verifyTerrainScale` 增 2 组跨契约一致性校验。行为零变化（P1 三 SHA、V2 deltaSha 不变）。
3. ~~阈值治理：把 `OceanFeatures`、`V2InfiniteCrustField`、`V2InfiniteTerrain`、`V2TypeHeightRange`、`BiomeClassifier`、`LandFeatures`、`CoastalDrivers` 等纳入 `TerrainScale` 或各自显式契约，`verifyTerrainScale` 扩文件范围并增加跨契约一致性检查（如 `MorphScale.E_SOFT_KNEE_E == TerrainScale.E_SOFT_KNEE_E`、`LAND_E_CAP == MAX_LAND_HI_E`）；`verifyV2ParameterRegistry` 扩到 `src/main` 并核对值/单位。~~ ✅ 2026-12-25 已完成（B-4）：
   `TerrainScale` 收口 OceanFeatures e 阈值（`SEAMOUNT_DEPTH_MIN_E`/`OCEAN_FADE_*`/`RIDGE_FADE_*`/`ARC_FADE_*`/`RIDGE_AMP_*`/`ARC_*`/`V2_ARC_*`）、`BEACH_MAX_E`、V2 陆架/地壳 raw 阈值（`V2_SHELF_BREAK_*_C`/`V2_COAST_AMPLITUDE_RAW`/`V2_COLL_THICKEN_RAW` 等）；
   `MorphScale` 收口 `V2TypeHeightRange` 标量（`TYPE_*_H`/`TYPE_*_RAW`）；`OceanFeatures`/`BiomeClassifier`/`CoastalDrivers`/`V2InfiniteTerrain`/`V2InfiniteCrustField` 改同源别名并删除 7 个未使用死常量；
   `verifyTerrainScale` 扩到 15 文件并校验 2 组数值跨契约 + 35 组别名同源（含 `_H` 后缀）；`verifyV2ParameterRegistry` 扩到 `src/main` 契约类 + 8 个 V2 生产类，共 202 常量逐行核对源码值/单位（`PARAMETERS-V2.md` §八 机器核对表）。行为零变化（`deltaSha=e6ee1b9f…`、`V2Envelope` PASS）；`runWorldgenGate` PASS（14m02s，42 tasks）。
4. ~~删除死代码/残留：`MacroClimateHint`、`RuneErosionFilter`（连同自检迁移/删除）、`WorldChannelGeometry`、`SurfaceCellAdapter`、`CellGenerator` 死字段/死方法、`Cell.landFeat` 及死分支、`LandFeatures` 或明确归档、v2 归档 66 文件与 7 个编译死文件移出源码树；`MorphTerrainSampler` 未用 import。~~ ✅ 2026-12-25 已完成（B-2 + B-3）：
   删除 5 个零引用 main 类与 6 个对应诊断/自检 + 2 份 Rune license；`CellGenerator` 清死字段/方法并合并 `classifyTerrain` 为单一 7 参；
   `GeoGenesisTerrain` 删 `fillRiverDistance`/`LAKE_ESCAPE_LEVEL`；`Cell.landFeat` 移除；31 个诊断 `terrainEQuick`→`terrainE`；
   V2 74 个非生产文件 `git mv` 至 `_archive/terrain-v2/src/`，`src/v2/java` 仅留 8 个生产类，`build.gradle` 去 `v2ArchivedSources`。
   验证：`verifyBaseCore` PASS（164 文件/白名单 62）、`verifyV2` PASS、`runDocGuard` PASS、`runWorldgenGate` PASS（13m38s，42 tasks）。
5. ~~全局静态状态实例化/快照化：`CaveShape`/`OreVeins` 配置/种子、`ContinuousRiverNetwork` 开关、`GeoGenesisGenerator` 世界参数、`WorldHeightSettings`、`VanillaDecorationFilter` 缓存等，至少保证同进程多世界/预览隔离；`SpawnSelection` 时间戳只留应用层并标注。~~ ✅ 2026-12-25 已完成（B-6）：
   ① `CaveShape`/`OreVeins`/`CaveBiomeSelector`/`WorldHeightSettings`/`VanillaDecorationFilter`/`StructureGateTuning`/`ContinuousRiverNetwork`/`SpawnSelection` 均提供 `snapshot()/restore()`；② 生成器世界参数抽成纯 Java `WorldRuntimeParams`（params/heightProfile/morphBase + 快照），`GeoGenesisGenerator` 改委托并保留 `snapshotWorldParams()/restoreWorldParams()`（含 customTreesEnabled）；③ 应用层聚合 `com.geogenesis.config.WorldStateSnapshot.capture()/restore()/isolate()`（AutoCloseable 作用域，异常也恢复），供预览/多世界/探针隔离；④ `SpawnSelection.Pending.createdAtMs` 明确标注仅应用层一次性交接过期用，非确定性世界状态；⑤ 新增 `WorldStateIsolationProbe`（入 `runWorldgenGate`）：状态 A → 切换 B → 恢复 A 后 cave/ore/caveBiome 指纹逐位一致，作用域关闭自动恢复。局限：`WORLD_LIFECYCLE` 地形实例引用与 hydrology 内部深耦合状态未实例化，待水文升级一并处理；`runWorldgenGate` PASS（13m29s，43 tasks）。

### 批次 C：门禁/文档 P2（约 1 回合）
1. ~~`verifyV2`（Envelope/LayerConsistency/Uplift/Registry/Purity）纳入 `runWorldgenGate`；补 MC 落块/装饰/洞穴适配/结构适配/生产沉积/预览一致性的最小门禁；`P1CellRenderProbe`/`ProcessRuntimeCheck` 统一 `System.exit` 或更新 AGENTS 铁律措辞。~~ ◐ 2026-12-25 已完成可离线项（C-1）：
   `runWorldgenGate` 增 `verifyV2`、`runPreviewUnifiedProbe`、`runPreviewSameSourceProbe`、`runWorldStateIsolationProbe`；
   AGENTS 探针铁律改为「非零退出（`System.exit(非零)` 或未捕获异常）」。MC 运行时整链门禁与 `ConfigEffectProbe` 全键留作后续（见 §12 局限）。
2. ~~同步 `AGENTS.md`、`PARAMETERS-V2.md`、`HYDROLOGY.md`、`audit/README.md` 的过期计数/数值/开关名（本轮核查已列出具体条目）；给 `Climate`、`BaseColumn`、Morph 单位注释纠错；修 `geogenesis.intlandResolved` 拼写与 cascade 默认注释。~~ ✅ 2026-12-25 已完成（C-2）：
   AGENTS 计数与 `BaseWorldSampler`/`HeightCurve`/诊断统计；PARAMETERS-V2 关键数值与已删开关；
   HYDROLOGY schema 236 / `modelStep=2` / docs 保护说明；`Climate`/`BaseColumn`/Morph/`ModelHydrologyProvider.STEP`
   均已在 A/B 批次清零；`intlandResolved` 拼写与 cascade 默认 0.5 注释已修。
3. 验收口径：以上批次全部完成后，再跑一次全量门禁 + W4/精确图目检；以“无重复高度/单位入口、无缓存依赖输出、无 >80 行核心公共函数、无生产零引用类、无文档数值漂移”作为软件级收口清单。
   ◐ 2026-12-25 批次 A/B/C 完成后：批次 A 消除缓存依赖放置高度与 `Cell→Climate` 配置耦合；B 清死代码/归档、
   单位收口、阈值契约与机器核对、核心长函数拆分、静态状态快照化；C 把 `verifyV2`/预览一致性/静态隔离接入主门禁并同步主要文档。
   剩余未做：§7.2 产沙耦合（归口水文升级）、水文巨型类拆分、`hydrology/**` 独立验证、MC 运行时整链门禁与 `ConfigEffectProbe` 全键。

---

## 六、本次未验证 / 局限

- 本轮只做静态代码核查，没有重新执行全量门禁/探针；`b9545465` 的门禁通过结果来自上一轮实际运行，不代表本报告所有发现都被现有门禁覆盖。
- V2 `siteLayout` 未扭曲 vs 高度扭曲的实际观感影响未出图量化；`PrecipField` 绕过缓存的实际性能损耗未做 JFR 量化；`MorphOceanAssembler` 旧路径在生产是否仍有隐藏调用未完全追踪（已确认主路径绑定 `unifiedHeight`，`sea()` 仅诊断）。
- 未逐条审查 655 个诊断探针与全部 128 个 `-D` 开关的运行时效果；未做多世界/并发压力测试；未审查 `src/acceptance` 与 UI 细节。
- 结论中的“约 300 处裸阈值 / 75 个长函数”为启发式扫描统计，用于量级判断；逐条修复时需按文件复核。

---

## 七、2026-12-25 追加：legacy-320 分支移除

用户裁定开发阶段不保留旧存档/旧探针兼容，`legacy-320` 分支彻底删除：

- `HeightProfile`：删 `LEGACY_ID/LEGACY_DEFAULT/legacy()/isV2()` 与 `naturalSurfaceBounds`
  字段；`fromId("legacy-320")` 改为 `IllegalArgumentException`；所有 profile（含 `custom:`）
  统一 V2 高度映射。顺带修复原 `isV2()` 仅匹配 `v2-512`、导致自定义 profile 高度走 V2 曲线
  但基底/类型布局走旧生产分支的混配。
- `MorphTerrainSampler` 固定 `V2BaseProvider`，删除 `ProductionBaseProvider`、`useV2`、
  `baseProvider` 系统属性、`TECTONIC_TREND`/`CRUST_OCEAN_EBASE` 死开关；`MorphCatalog`
  固定 C¹ 配方窗口；`MorphOceanAssembler` 删除未绑定 unifiedHeight 的线性 fallback。
- `HeightCurve`/`ProcessContext`/`GeoGenesisTerrain`/`GeoGenesisGenerator` 删除旧斜率/旧软化/
  旧 profile 默认回退；`CrustField` 删除旧米制平台模型；`MorphOceanAssembler`/`MorphTerrainSampler`
  注释与量纲同步。
- 归档 7 个依赖旧模型的诊断到 `_archive/terrain-v2/src/` 并删对应 Gradle task；
  同步修正门禁探针到 V2 口径：`CenterlineCrossSectionProbe`/`ProcessRuntimeCheck`/`VolcanoShapeProbe`
  改用 `HeightProfile.v2()`，`ProcessRuntimeCheck` 移除旧 softcap 断言并改用 V2 活跃陆地点，
  `VolcanoShapeProbe` 的 1 座沉水假火山由 `MorphLandField.VOLCANO_MIN_LAND` 0.004→0.06 修复。
- `P1CellRenderProbe` 改用 `v2-512`；同轮修 V2 火山陆门控（`VOLCANO_MIN_LAND` 0.004→0.06，
  火山须落在 `landWeight≈0.65` 以上，移除 1 座被 morphGate 压成浅海的假火山；`runVolcanoShapeProbe`
  20 座、覆盖 2.63%<3% PASS），并重锚（第 8 次）：`productionCellSha=0ad9bb05…`、
  `landCellSha=5bf33113…`（landCells=712396）；旧基准 `0584ed82…`/`42899fb8…` 随分支作废。
- `PreviewCacheKeys.SCHEMA_VERSION` 236→237；`verifyBaseCore` 核心 164 / 白名单 62。

验证：`compileJava`/`compileDiagnosticsJava` PASS；`verifyBaseCore`/`verifyTerrainScale`/
`verifyV2`/`runHeightProfileProbe`/`runErosionDeltaHashProbe`（`deltaSha=e6ee1b9f…` 不变）/
`runP1CellRenderProbe`（新基准）PASS；`runWorldgenGate` PASS（16m10s，50 tasks）。

---

## 八、2026-12-26 追加：Batch D 运行时整链与全键配置门禁

### D-1 headless MC 运行时整链门禁（`runMcRuntimeGate`）

- 新增 `src/acceptance/java/com/geogenesis/acceptance/RuntimeChainAcceptance.java` + Gradle
  run config `mcRuntimeGate`（headless dedicated server，`build/runtime-gate` 生成目录；
  `level-type=geogenesis:geogenesis`、`level-seed=42`、`view-distance=3`）。
- 流程：server ready → 在 server tick 中逐个强制 3x3 chunk（中心 (-522,-668)）到 `ChunkStatus.FULL`
  → 读回真实方块与 `GeoGenesisTerrain.getChunkCells` 校验：
  2304 列地形顶面非空气、装饰/原木/树叶/植物计数、地表下 8 格以下洞穴空气、计划水位/含水植物匹配、
  `getAllStarts()` 有效非空结构 start。
- 实测 PASS（2m03s，启动时冻结 `randomTickSpeed`/生物/昼夜/天气）：chunks=9 failed=0，
  columns=2304 surfaceAir=0，above=2828 logs=233 leaves=2246 plants=232，caveAir=1772，
  water=42/42，structureStarts=1 validNonEmptyStarts=1；报告
  `build/runtime-gate/runtime-gate-report.txt`。失败路径已验证：任一条件不满足退出码 1，
  Gradle `runMcRuntimeGate` FAILED。
- 局限：当前只测 seed 42 / 3x3 / 默认 `v2-512`（未在运行时 gate 内再建自定义 profile 世界）；
  装饰/结构检查为读回统计与 start 校验，不等价于完整结构底座/树冠跨 chunk 的长程验收；
  `runWorldgenGate` 仍保持纯 Java；`runFullGate` 聚合三门禁。

### D-2 全键配置有效性（`runConfigEffectProbeAll`）

- `ConfigEffectProbe` 支持 `--batch=i/n` 切片；新增 `ConfigEffectBatchRunner`，默认
  `min(8, max(2, cores/2))` 个独立 JVM 子批并行运行 `--all --batch=i/N`，任一子批非零即失败。
- 92 个键 / 8 批实测 PASS（6m50s）：75 个改值改变产出、4 个 MC 运行时静态证据、
  1 个枚举、6 个 PREVIEW_ONLY/DIAGNOSTIC、6 个专门验证。
  验证：`runConfigEffectProbeAll` PASS；`runWorldgenGate` PASS（15m22s，50 tasks）；
  `runMcRuntimeGate` PASS（2m03s）；`runErosionDeltaHashProbe` 仍 `e6ee1b9f…`；
  `runP1CellRenderProbe` 新基准不变；`runDocGuard` PASS。
- 本轮暴露并修复：
  1. `minY/maxY/seaLevel`：生产由 `PerformanceSettings.sync() → WorldHeightSettings` 派生 profile，
     原探针只测 TerrainParams/Sampler 指纹；补专门验证（改值后 `WorldHeightSettings.current()` 必须变化）。
  2. `structurePlacementGateEnabled/structureSlopeTolerance/structureOceanMinDepth`：消费点在
     `GeoGenesisGenerator.refreshStructureGate()` 的 MC 适配器；补专门验证（模拟同一注入并校验
     `StructurePlacementAdapter.enabled()` / `StructureGateTuning.snapshot()` 变化）。
  3. `erosionErodeMul`（以及同路径 `erosionStrength` 的速率部分）是**真实假开关**：
     `ParticleTile` 传入的 `erodeSpeed` 在 `ErosionEngine.simulateDrop/postMoveDrop` 中从未读取，
     `ParticleErosionConfigAdapter.snapshot()` 虽然已变化但输出逐位相同。修法：
     `postMoveDrop` 用 `effD = RELAX_RATE * (erodeSpeed / ERODE_scale)`；默认
     `strength=1, erodeMul=1` 时比值恒 1.0，`effD=0.1f` 逐位不变（`deltaSha=e6ee1b9f…` 验证）。
