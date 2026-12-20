# GeoGenesis 模组结构核查（2026-11-18）

> ⚠ **效力声明（2026-12-20）**：本文为 2026-11-18 只读核查快照；构造活通道、死区残留、
> 类型可达 10/17 等结论仍可参考，但其中的 schema/线号/文件名数字会过期，现行以
> [`docs/requirements/terrain-v2-redesign.md`](../../docs/requirements/terrain-v2-redesign.md) §〇 与代码为准。
> 下文保留原文，不作删改。


> **本文只记结构事实，不改代码。** 取代 [`archive/20261221-GeoGenesis-模组结构核查-20261112.md`](../archive/20261221-GeoGenesis-模组结构核查-20261112.md)
> ——该版五条结论中 **两条已被 2026-11-13~17 的接线工作推翻**（§〇逐条复核）。
> 每条结论都有 `文件:行号`；标「已核实调用点」的是逐跳确认过，不是读注释推断。
> 行号为 2026-11-18 工作区快照（HEAD = `0b2b591`），后续提交会使行号漂移，**结论以符号名为准**。
>
> 验证状态：`runP1CellRenderProbe` PASS（2026-11-18 实测，见 §六）。
> 背景：2026-11-18 接手洋中脊交接包后做本轮核查，直接诱因是接手者被
> AGENTS.md 的 11-12 旧口径误导（把已接线的火山误判为"未接线"）。

---

## 〇、20261112 版五条结论的复核结果

| # | 11-12 旧结论 | 2026-11-18 现状 |
|---|---|---|
| 1 | 构造对地形高度**零贡献** | ❌ **已推翻**。现有三条活通道（§一）：CrustField 海床基准（11-13 桥接 S2）· TectonicTrend 陆地趋势（11-16 阶段五）· OceanFeatures 洋中脊/海山/弧沟（11-17 阶段六/七） |
| 2 | `CellGenerator` 有一整套死场 | ⚠ **大部分已删**（11-12 死代码清理 S1-S6），残留死区缩小但仍在（§二） |
| 3 | 每世界两份 `BaseWorldSampler` | ✅ **仍成立**（构造点行号已变，§三） |
| 4 | 类型与高度是兄弟，不存在「类型→高度」 | ⚠ **需改写**（§四.3）：「类型→高度」仍不存在，但新增了两条**同源耦合**——趋势→类型（`biasByTrend`）、几何→类型（`volcanoGate` / `oceanFeat` 权重竞争） |
| 5 | 海侧类型按 `e` 阈值、陆侧按 Voronoi argmax | ✅ **仍成立**，且新增第三层分裂：**侵蚀重分类用高度硬阈值**（§四.2，本轮新发现；**已于 schema154 修复**） |

---

## 一、构造→高度：三条活通道（全部已核实调用点）

### 1.1 海床基准 —— CrustField（桥接 S2，schema130，2026-11-13）

| 项 | 内容 | 证据 |
|---|---|---|
| 场 | `CrustField.of(sample, x, z, seed)` 静态 O(1) 解析地壳场（age/κ/thickness/ρ/buoyancy → eBase），**无实例字段** | `MorphTerrainSampler.java:248,258,322` |
| 消费 ① | 海床 deep 锚来源：Perlin → eBase（`setCrustProfile` 注入） | `MorphOceanAssembler.java:79,99,105`；开关读取 `MorphTerrainSampler.java:146` |
| 消费 ② | 海山中心深度门控（必须 eBase ≤ −0.20 才生成） | `MorphTerrainSampler.java:247-248` |
| 开关 | `geogenesis.crustOceanEBase` 默认开，**全仓仅一处读取**（铁律合规） | `MorphTerrainSampler.java:140,146` |
| 陆侧 | **零改动**（S2 落地时逐位不变是验收硬指标） | 提交 `3f83a88` 说明 |

### 1.2 洋中脊 / 海山 / 弧沟 —— OceanFeatures（阶段六/七，schema136→153）

| 项 | 内容 | 证据 |
|---|---|---|
| 构造 | `TECTONIC_FEATURES` 默认开时 `new OceanFeatures()`（**11-12 版审计说"全仓无 new"已失效**） | `MorphTerrainSampler.java:109-110,241` |
| 求值 | `oceanFeatureAt` → `oceanFeatures.compute(x, z, min(eBase,0), eBase, tect, tectonic.oceanProfile(ts))` | `MorphTerrainSampler.java:317-325` |
| 洋中脊 | 构造资格（`smoothstep(0.18,0.42,−stress)`）× 确定性横剖面 `RidgeProfile.height(distRaw, valleyScale)`；`distRaw` 必须用**未平滑**距离（地堑半宽 25wu 会被 blurDist 抹平） | `OceanFeatures.java:217,233,239` |
| 海山 | `seamountCompute`（域扭曲去圆化 + 共享 VolcanicShape 形状） | `OceanFeatures.java:278` |
| 弧沟 | `tectonic.oceanProfile` 传入 `arcProf`：**正部=火山弧隆起 / 负部=海沟窄槽**，深海门控 `arcFade`，计入 `total`（高度已接线）；**无专属 TerrainClass**（弧不产生独立类型） | `OceanFeatures.java:280-326`；`TectonicField.oceanProfile` |
| 并入点 | 特征增量进 `crustProfile` 的 **deep 锚**（不在 sampleE 顶层叠加），防露头靠 `clamp(shallowEff=−7格)` | `MorphTerrainSampler.java:304`（schema139 修正三） |

⚠ 已知既存特性（**非缺陷勿"修"**）：`eLand≈0` 且 `oceanW` 软加权处，任何正值海床特征可把"类型场说是海"的格子抬出水面——探针差分归因实测弧 1 例 / 洋中脊 21 例。彻底消除需改"海陆判定双场决定"的用户既定架构。`OceanFeatures.java:310-317`。

### 1.3 陆地趋势 —— TectonicTrend（阶段五，schema135，2026-11-16）

| 项 | 内容 | 证据 |
|---|---|---|
| 类 | `worldgen/terrain/tectonic/TectonicTrend`，持有 `TectonicField` | `TectonicTrend.java:41,103` |
| 常量 | `CONV_PEAK=0.17`（会聚隆起）/ `DIV_TROUGH=−0.025`（张裂凹陷）/ `TREND_WU` **现为 380**（本文成文时为 1800）。⚠ 提交信息里的 −0.06 是初版，**以代码常量为准** | `TectonicTrend.java:85` |
| 注入 | `MorphTerrainSampler` 持有 `trend`，作 `TrendFn` 传进 `MorphLandField` 构造器 | `MorphTerrainSampler.java:88,125`；`MorphLandField.java:128,182` |
| 进高度 | `e = GROUND_E + covered·E_SPAN·(1−trend/MAX_LAND_HI_E) + trend`（**共用高度预算**，非朴素加法；trend=0 走独立分支保证逐位不变） | `MorphLandField.java:319-345` |
| 进类型 | `biasByTrend(merged, trend)` 票槽同源偏置（趋势高处山地/高原权重升，Σw 仍=1） | `MorphLandField.java:331,533` |
| 开关 | `geogenesis.tectonicTrend` 默认开，全仓仅一处读取（铁律合规） | `MorphTerrainSampler.java:128-130` |

### 1.4 陆上火山 —— VolcanoRecipe（阶段六归位，schema137/138，2026-11-17）

| 项 | 内容 | 证据 |
|---|---|---|
| 生产路径 | `MorphAssembly.volcano()` → `MorphLandField.volcanoRecipe` → `edifice(x, z, VOLCANO_MIN_LAND, volcanoLandProbe)` | `MorphLandField.java:108,311-317` |
| 类型 | `volcanoGate = min(1, edifice/VOLCANO_TYPE_GATE)` 进 `Sample` → `MorphTerrainSampler` 陆分支把 `1.5×smoothstep(0.10,0.45,gate)` 作为 VOLCANO 权重进 typeWeights 竞争（票槽归一化 Σ=1） | `MorphTerrainSampler.java:437-452` |
| 形态 | 堆积基底（apron 3.4R）+ 火口 + 冲沟 + 裙摆——用户目检定稿（schema138） | `MorphLandField.java:295-317` 注释；`VolcanoRecipe.java` |
| 陆上门控 | 火山中心 `continent.sample > 0.004`（`volcanoLandProbe` 注入，全可见线） | `MorphTerrainSampler.java:225-227` |
| 运行时佐证 | `VolcanoShapeProbe` 断言每座锥顶 `sampleE > 0`（门禁在跑） | `MorphTerrainSampler.java:226` 注释 |

⚠ **`LandFeatures` 类本身在生产零构造**（`new LandFeatures` 仅探针）——它800wu 网格的"外挂特征层"方案被用户裁定为架构错误（尺度与类型系统不匹配），陆侧接线在 schema137 **有意撤销**。但它的海洋兄弟 `OceanFeatures` 在生产。别把"LandFeatures 没接线"当成"火山没接线"。

### 1.5 三条通道的开关总表

| 开关 | 默认 | 读取点 | 关闭效果 |
|---|---|---|---|
| `geogenesis.crustOceanEBase` | 开 | `MorphTerrainSampler.java:146`（全仓唯一） | 海床 deep 回退旧 Perlin |
| `geogenesis.tectonicTrend` | 开 | `MorphTerrainSampler.java:128-130`（全仓唯一） | 逐位复现 schema134 |
| `geogenesis.tectonicFeatures` | 开 | `MorphTerrainSampler.java:109-110`（全仓唯一；`MorphAssembly.java:145` 转发同一常量） | 逐位复现 schema135（火山/海山/洋中脊全关） |

三个开关都符合四铁律（单一默认值 + 单一读取点 + 注释同源）。

---

## 二、`CellGenerator` 死区残留（11-12 清理 S1-S6 之后）

### 2.1 已删除（对比 11-12 版审计 §1.2/§1.3）

`tectonic` / `strata` / `deform` / `precipField` / `eqEntries`(131072 槽) / `oasisNoise` /
`applyTectonicWeights` / `TECTONIC_ENABLED` / `STRATA_ENABLED` / `DEFORM_ENABLED`
——全部确认已不存在于 `CellGenerator`（grep 逐符号核实）。

### 2.2 仍死着的残留（构造 + 播种，生产零读取）——已核实调用点

| 对象 | 声明/构造 | 判定依据 |
|---|---|---|
| `continent` (ContinentField) | `:37` / `:76` / 播种 `:179` | 唯一读点 `landFactorAt:339`，而该方法**全仓零调用** |
| `landFactorAt` + `lfEntries` 缓存 | `:315` / `:273` | 零调用者（唯一用途"火山中心在陆上吗"已被 `volcanoLandProbe` 的 ContinentField 直判取代，见 :334-338 注释自陈） |
| `terrainEQuick` | `:282` | 零调用者（唯一引用是 `PrecipField.java:81` 的 javadoc 提及） |
| `climateRegion` | `:46` / `:85` / 播种 `:184` | 除 `seed()` 外零引用 |
| `tempWarp` / `humidityNoise` / `regionWarp` | `:43,44,48` | 零读取（旧读者 `temperatureAt`/`regionMoisture`/`ditheredTerrain` 三方法已删） |

⇒ **活的气候链在 `BaseWorldSampler`**：`tempWarp/humidityNoise/regionWarp/oasisNoise`（`:15`）被 `:142,147-148,168,176-177` 读取，产出 `c.temperature/c.humidity`（经 `MorphCellAdapter:22` 拷入 Cell）。改气候去 `CellGenerator` 仍然没效果。

---

## 三、两份 `BaseWorldSampler`（结论 3 仍成立，行号已变）

| 实例 | 构造点 | 服务 |
|---|---|---|
| A（chunk 采样） | `CellGenerator.java:52`（字段）+ `:175`（**全限定名构造**——grep `new BaseWorldSampler` 会漏掉它！） | `sample:225` / `extractFromTile` / `terrainE` 等 |
| B（侵蚀 B 输入） | `ProcessContext.java:72` | 侵蚀 tile |

⇒ 任何地形改动仍必须两份都覆盖。**查找这个类时务必连 FQN 写法一起搜。**

---

## 四、类型系统现状

### 4.1 `TerrainClass` 17 值 → 生产可达 **10** 个（11-12 版说 7 个）

| 可达（10） | 判据位置 |
|---|---|
| `OCEAN` / `DEEP_OCEAN` / `CONTINENTAL_SHELF` | `MorphTerrainSampler.java:389-391`（e 阈值 −0.08 / −0.18） |
| `SEAMOUNT` / `SUBMARINE_RIDGE` | `:401,404`（权重竞争）+ `CellGenerator.java:585-586`（重分类硬阈值） |
| `PLAIN` / `HILLS` / `PLATEAU` / `MOUNTAINS` | 18 配方投影 + `:426-428`（alpha 台地）+ argmax `:453-456` |
| `VOLCANO` | `:439-440`（volcanoGate 权重竞争） |

| 不可达（7） | 原因 |
|---|---|
| `VOLCANIC_FIELD` | 唯一赋点 `CellGenerator.volcanoClass:531`，其入参 `landFeat` 生产恒 null（§4.3）；VolcanoRecipe 只产 `VOLCANO` 权重 |
| `LAKE` / `RIVER` / `BEACH` | 无任何赋值/权重注入点（RIVER 的"永不命中"注释 `BiomeClassifier.java:120,129` 至今为真）；且 `dominantFromWeights` 从 `PLAIN.ordinal()=8` 起搜（`TerrainClass.java:58-66`），ordinal 5/6/7 结构性不可达 |
| `PEAK` / `BASIN` / `SNOW` | 用户决策不再独立分类（`CellGenerator.java:591-596` 注释），无注入点 |

### 4.2 ★★ 新发现：双分类路径口径不一致（本轮最值钱的一条）

生产 chunk 里每个格子要过**两次**分类，两次判据不同：

```
① 初始分类（schema153 新口径）  MorphTerrainSampler.sampleColumn:379-460
   海洋：ridgeEnvelope（带成员资格，谷底也算脊）加权竞争     :395-405
② 侵蚀重分类（schema136 旧口径） CellGenerator.applyProcessDelta:433-446
   → classifyTerrain:584-586
   海洋：oceanFeat.ridge（高度增量）硬阈值 >0.05 / seamount >0.02
```

- 装配顺序：`GeoGenesisTerrain.generateChunkBody:507`（sample = 加权分类）→ `:515 extractFromTile`
  对**全部 256 格无条件**跑 `applyTileDelta` → `applyProcessDelta`（含 delta=0 的海洋格，无提前返回）
  → `classifyTerrain` 是 `cell.terrainType` 的**最终定论**。
- 陆地侧无害：`classifyTerrain:597-598` 落到 `dominantFromWeights(typeWeights)`，读同一份权重。
- **海洋侧有害**：`SUBMARINE_RIDGE`(ordinal 3) / `SEAMOUNT`(ordinal 4) 在 `dominantFromWeights` 的
  搜索范围之外，只能靠 ：584-586 的硬阈值判——而那用的是 schema153 明确废掉的**高度**口径。
- 静态推算：地堑最深处（valleyScale→1，RIFT_DEPTH=0.090）轴部高度 ≈(0.15−0.09)×segment×beads×constitution
  ≈ 0.044×constitution < 0.05 ⇒ **最深的谷段在侵蚀重分类后翻回 OCEAN/DEEP_OCEAN**，
  而 schema153 的包络修复只在直接调 `sampleColumn` 的探针里生效。
- ✅ **已修复（schema154，2026-11-18）**：两端共用
  `TerrainClass.oceanFromFeatures(e, oceanFeat, weightsOut)`——深度带权重 1.0、
  海山/洋中脊经 smoothstep 升到 1.5 的权重竞争（采样侧逐位不变，重分类侧按预期改判）。
  `OceanFeaturesProbe` 新增两条守护判据（已入门禁）：① 合成谷底回归
  （包络=1、高度增量 0.04 < 旧阈值 0.05 ⇒ 必须判 `SUBMARINE_RIDGE`，旧口径会判
  `DEEP_OCEAN`）；② 扫描窗内每格 `classifyTerrain` 重算必须等于 `sampleColumn`
  结果（实测重分类校验数万格、分叉 0）。
  ⚠ **P1 对高度 SHA 不敏感**（productionCellSha/landCellSha/metadataSha 均逐位不变）
  ⇒ 这类类型口径缺陷只有新判据能抓，见 §六。

### 4.3 `landFeat` 生产恒 null + 一处注释说谎

- `Cell.landFeat` 在 `src/main` **零赋值点**（grep 已核实）；`MorphCellAdapter` 只拷
  `oceanFeat`（`:31`）。⇒ `CellGenerator.volcanoClass(landFeat)`（`:515-533`）整条
  陆上火山硬分类是死路，VOLCANO 靠 typeWeights 竞争活着（§1.4）。
- ⚠ `BaseColumn.java:20` 注释声称「`Cell.landFeat`/`oceanFeat` 由 `MorphCellAdapter` 拷贝」——
  **前半句为假**（只拷 oceanFeat）。与 11-12 版抓到的 `PreviewDisplay:421,438,443`
  "火山类型丢失已修复" 同类：注释跑在实现前面。

### 4.4 海陆判据与浅海阈值（结论 5 仍成立 + 旧 §3.4 更新）

| 层 | 判据 | 证据 |
|---|---|---|
| 类型（海） | e 阈值 −0.08 / −0.18 | `MorphTerrainSampler.java:389-391` |
| 类型（陆） | 配方权重 argmax（不读 e；trend/gate 作偏置后仍不读 e） | `:426-456` |
| 海床剖面 | 深海=CrustField eBase / 浅海=**常数深度面**（≈oceanDepth/9）/ 海岸 0——旧"块 −2/−9 的 sea()"已随三段剖面重构消失 | `MorphOceanAssembler.java:30,47,335` |
| 落块层 | 绝对 Y vs `terrain.seaLevel()` | `GeoGenesisGenerator.java:987,1051` |

⇒ 「同一个浅海，多个口径」的家族仍在（类型 −0.08 ≈ −10 格 vs 剖面常数面），岸线拼接处仍无平滑。

### 4.5 类型与几何的关系（旧结论 4 改写）

- 「类型→高度」活路径：**仍不存在**。`typeWeights` 从几何/趋势投影而来，从不反馈 e。
- 新增同源耦合（都不经 typeWeights 反向）：
  趋势→类型（`MorphLandField.biasByTrend:331,533`）、几何→类型（`volcanoGate` `:437`、
  `oceanFeat` 权重 `:401,404`）。
- `MorphTerrainSampler:179` 旧注释「分类只提供语义，绝不反馈高度」已不在原行号；
  schema153 的现行口径是「**分类与几何必须同源**」（ridge 用包络即为此）——
  但 §4.2 的重分类路径违反了这条口径。

---

## 五、其余新发现

| # | 发现 | 证据 |
|---|---|---|
| 1 | `TerrainParams.trenchDepth` 是**死参数**：记录组件声明后全 `src/main` 零消费者（frozenParams 里还打印 −48）。✅ **已删除（schema154，2026-11-18）**：record 组件 + `defaults()` + 两处 config 构造 + 探针引用全部清除 | `TerrainParams.java:108`（原）；grep 全仓唯一出现 |
| 2 | `TerrainClass.java:4` javadoc 仍写「12 地形类型」——实际 17 个（11-12 版已抓，**至今未修**） | `TerrainClass.java:4` |
| 3 | `configFingerprint` 仍只覆盖 4 个侵蚀键——改 `horizontalScale`/`seaLevel`/构造开关仍靠手动升 schema | `GeoGenesisConfig.java:753-769` |
| 4 | `CACHE_SCHEMA_VERSION=153`，注释清单 `:641` 起（129→153 全程留痕） | `PreviewDisplay.java:817` |
| 5 | 弧/沟的高度增量已接线（`total` → deep 锚），但没有专属类型——"海沟在类型图上不可见"是**现状**不是丢失 | `OceanFeatures.java:280-326` |

---

## 六、P1 基线（2026-11-18 实测留档）

```
productionCellSha=2dd0cecd5dea62f26d8deea94f0c41866b8c442d31cf995bbd8865453d777428
landCells=585461 landCellSha=5dd95cec86eac1112feacaa63737ea67f267c1ee77cb873bc1ef1a515b7705a8
cellMetadataSha=f4d69f7536c276c84931aa34aca9a123c1fea1e99dd9618fea03442b00531ca5
P1 CELL PASS: HS=2, no external erosion/hydrology, markers roundtrip
```
与 `handoff/specialists/GeoGenesis-ocean-ridge-20261118.md` §5 的 EXPECTED 一致。陆侧 SHA 自 schema139 起未再变。

⚠ **schema154 修复实测：上面三个 SHA 逐位不变**——P1 对拍的是高度/元数据，
**不覆盖侵蚀重分类后的 `terrainType`**。所以"P1 PASS"不能证明类型口径正确；
这类缺陷的守护只能靠判据型探针（见 §4.2 的 `OceanFeaturesProbe` 新增判据）。
今后凡改 `classifyTerrain` / `typeWeights` 语义，必须同时看该探针，不能只看 P1。

---

## 七、AGENTS.md 需更正的条目（本次已同步改）

| AGENTS.md 旧说法 | 事实 |
|---|---|
| 「构造对地形高度零贡献……是新建一层」 | 三条通道已在生产（§一） |
| 「`CellGenerator` 上挂着一整套死场……8 场+4 噪声+131072 缓存」 | 大半已删；残留清单见 §二 |
| 「`LandFeatures`/`OceanFeatures`/`VolcanicShape` 全仓无 `new`，火山海山洋中脊弧沟海沟在生产中全部不存在」 | OceanFeatures/VolcanoRecipe 在生产；LandFeatures 撤销是有意架构裁定（§1.4） |
| 「`TerrainClass` 生产只产出 7 个值」 | 10 个（§4.1）；VOLCANIC_FIELD 等仍不可达 |
| 「`landFeat`/`oceanFeat` 生产恒 null」 | oceanFeat 已修（schema139）；landFeat 仍恒 null（§4.3） |

> ⚠ 核查阶段（`f67c14c`）为只读、未改生产代码；后续提交按本文 §4.2 / §五.1 修复了
> 双分类口径与死参数（schema154），修复证据见对应小节与 §六。
> §4.2 的修复属**类型层**改动：P1 高度 SHA 逐位不变，守护靠 `OceanFeaturesProbe`
> 新增的合成回归 + 逐格同源校验（已纳入 `runWorldgenGate`）。
