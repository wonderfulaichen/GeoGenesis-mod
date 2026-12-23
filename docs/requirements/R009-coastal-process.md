---
编号: R009
状态: 🚧 实施中（2026-12-23：W4a–W4c 已落地；W4d 多窗口 A/B 已在 SCHEMA 230 新基线重出，待用户看图裁定）
建立: 2026-12-23
最后核实: 2026-12-23
---

# R009 海岸过程设计（W4：统一环境内的多重作用）

> **用户前置约束（2026-12-23 原话）**：
> 「不要独立计算，就像现实地形是在一个风侵蚀、水侵蚀等复杂多重环境下作用的。」
>
> 本文把 R003 `§W4 高风险收尾` 收敛成可实施方案：**海岸不是独立模块、不是独立地形生成器、
> 不是海岸类型检测器**；它只是在现有统一环境里，为已有水蚀/风蚀/水文/沉积/材料变化
> 提供一组连续的海岸边界条件，让海岸形态作为多重过程共同作用的**输出现象**自然产生。

---

## 一、总原则（硬约束）

1. **一个环境**：所有过程读写同一份 `SurfaceTile`（地形/水面/材料/气候/风/汇流/掩膜），
   禁止为海岸新建平行高度场、平行水面、平行材料账本或独立 tile 缓存。
2. **不独立计算**：不新增 `CoastalDynamics.apply(height)` 式的独立塑形 pass；不按“沙岸 /
   崖岸 / 礁盘 / 潮滩 / 海蚀柱”等目标形状/目标高度反向盖地形；不写海岸类型权重表。
3. **现象是输出**：沙滩、海蚀崖、海蚀平台、沙嘴、潮坪、潟湖、三角洲等只能由
   水蚀 + 风蚀 + 水文 + 沉积 + 材料粒度的共同作用产生；文档与汇报不按“现象/开关清单”组织。
4. **同一变化计算**：海岸作用只通过现有 `ErosionEngine`、`WindErosion`、水文/盆地沉积、
   `GrainTracker` 和 `SurfaceBlockClassifier` 的输入/调制生效；高度变化必须回灌同一条
   `delta` / 高度管线并计入同一物质账本。
5. **确定性、无限流式**：只允许局部函数 + 有界 halo；不依赖全局统计、不依赖 chunk 顺序、
   不依赖缓存命中。
6. **不新增方块/物品**：只用原版方块；表面变化由材料粒度/坡度/水读现有分类器落块。

---

## 二、当前生产链（方案立足点）

`docs/requirements/stage2-surface-processes.md §〇.0` 已确定统一顺序：

```
风化供料 → 水蚀（粒度/溶质） → 水文（湖/河/水场） → 风蚀（含湿岸）
→ 盆地沉积 → 材料落地
```

对应生产代码：

| 环节 | 现状 |
|---|---|
| 水蚀 | `ParticleTile.buildInternal` 先跑 `ErosionEngine`（`spawnAt` → 液滴搬运；`regolith`、`hardness`、`precipitation`、`GrainTracker` 粒度账本） |
| 共享环境 | `ParticleTile.buildSurface` 构建 `SurfaceTile`：`groundE/groundY`、`waterVolume/waterSurfaceY/waterKind`、`seaMask`、`windX/windZ`、`precipitation/humidity/temperature`、`rockTypeId/rockLayer`、`regolith/sand/silt/clay/gravel`、`discharge`、`flow`、`supply*` |
| 风蚀 | `WindErosion.apply(surface, ..., netMass)` 逐粒搬运 sand/silt/clay，净质量变化由 `applyWindHeights` 回灌同一 `delta` 场 |
| 水文 | `ModelHydrologyProvider` / `GeoGenesisTerrain.writeSurfaceWater` 写河湖水面、掩膜、groundY；`LakeWaterBalance` 分类 lake/playa/tarn |
| 材料落地 | `SurfaceBlockClassifier` 读 `SurfaceVisualInput`（坡度、近水、湿度、材料粒度）选原版方块 |
| 生物群系 | `BiomeClassifier` 走 B 场（`sampleCellLight`），海滩群系由 `beachVariant` 几何重映射，不走完整水文 |

**缺口**：目前海岸只有“最终高度过零点”与 `beachVariant` 群系/沙地着色，缺少
**波浪能量对已有侵蚀/搬运/沉积过程的调制**；海岸地形没有真实过程响应。

---

## 三、方案：把海岸作为现有过程的边界条件

### 3.1 只增加“只读驱动量”，不新增权威地形层

在现有 `SurfaceInput` / `SurfaceTile` 构建时，从**已有字段**派生连续的沿岸驱动场
（不增加独立求解、不写自己的高度/材料）：

1. **`waveEnergy`（波浪/风浪能量，0..1）**
   - 输入：已有 `windX/windZ`（生产风场 → 归一化风速）、`seaMask`/水面、局部开敞度
     （有限半径内对水陆的连续性采样）；不用风向做 fetch（避免背风岸恒为 0），
     不使用全局统计；
   - 实现（W4a/W4b 最终口径）：`smoothstep(0.10, 0.65, |wind|) ×
     smoothstep(0.04, 0.45, 16 方向 × 4 半径[6,14,24,36wu] 的水陆软判别均值)`；
     半径 ≤ 提取 halo（40wu）；湾内低、开敞海岸/海面高、内陆 36wu 外为 0；
   - 实现位置：纯 Java `CoastalDrivers`，由 `ParticleTile` 在构建共享环境时派生并写入
     `SurfaceTile`；**不新增全局缓存**，保证每 tile 计算同一世界坐标结果一致。
2. **`shoreWetness`（海岸带湿润/过渡权重，0..1）**
   - 由 B 场近海程度（8 方向 × 半径 4/9wu 水陆软判别）与 `|groundY − seaY|` 高度带
     （海平面上下 6 格 smoothstep 渐隐）相乘；海面浅水与低岸同时覆盖；
   - 给水蚀/风蚀做“湿岸阻尼 / 水陆过渡”输入；不是新水面、不改变水文水位；
   - **W4a 实测取舍**：未纳入坡度项——坡度差分在崖壁格间跳变大（相邻格湿岸权重可跳
     0.6~0.7），去掉后只保留连续的高度带与近海程度，崖壁仍由 `waveEnergy` 表达暴露度。
3. **`hardness` / `regolith` / 岩性**：直接复用现有 `rockTypeId`/`regolith`/`hardness`，
   不新增抗蚀参数。

> ⚠ 这三个量是**输入条件**，不是地形结果；不写目标高度、不盖形状、不做类型标签。

### 3.2 水蚀阶段（`ErosionEngine`）：沿用同一液滴/同一账本

- 在 `ErosionEngine` 现有 `precipitation`、`hardness`、`regolith` 同一接口旁增加
  `marineEnergy` 只读输入（146² 网格，对齐 `flat`），只作用于**水陆边界带**：
  - `marineEnergy = waveEnergy × shoreWetness`（B 高度判水陆，世界对齐 8wu 格点 +
    逐格风/高度 ⇒ 跨 tile 同值）；
  - 在 `simulateDrop` 的 `delta > 0`（侵蚀侧）分支、硬度调制之后乘
    `1 + MARINE_GAIN × marine`（`MARINE_GAIN=1.5`）；沉积侧不动；
  - 高 `waveEnergy` + 裸露硬岩/低 regolith → 提高海岸侵蚀与物质搬运（同一 `delta`/ledger）；
  - 低能量海湾 + 细粒/浅水 → 不额外侵蚀，允许原有搬运/沉积自然堆积；
  - 进入液滴模拟后仍走原有 `sed`、`GrainTracker.exchange`、`cascadeLocal`，
    不写独立海岸塑形公式、不改落点/顺序。
- 侵蚀物质按现有粒度账本进入 sand/silt/clay/gravel；不凭空增加供给。
- 海岸侵蚀是**同一水蚀粒子**的一部分，只是其能量门控受海岸驱动量调制。

### 3.3 风蚀阶段（`WindErosion`）：沿用现有风沙粒子与湿岸逻辑

- `WindErosion` 已读共享环境的风、降水、湿度、`surface` 材料与海面捕获；
- 只把 `shoreWetness`（湿岸/海水）接入已有湿岸阻尼，不另写“沙丘生成器”：
  - 在 `Domain.fill` 里与汇流场湿岸权重相乘合成阻尼：
    `damp = 1 − (1 − wetness(discharge)) × (1 − shoreWetness)`，只降低 `erodible`；
  - owner 内读 `SurfaceTile.shoreWetness`，halo 读 `SurfaceHalo.Column.shoreWetness`
    （由 146² post-delta 湿润网格提供，与 owner 同口径）；
  - 干滩/后滨的沙在现有风沙输运中自然再分配；湿岸/浅水继续按已有“落水就地卸载”
    规则保存质量；水面捕获逻辑不变；
- 风蚀净质量变化继续 `applyWindHeights` 回灌同一条 `delta`；
  不调风蚀强度去硬凑“想要的沙丘高度”。

### 3.4 水文/沉积/材料与落块：只消费结果

- 水文仍只由现有 `ModelHydrologyProvider`/`LakeWaterBalance`/`SurfaceTile` 水面负责；
  v1 **不新增独立潮汐/波浪水面求解器**。若后续需要潮间带，必须作为现有水面高度的
  统一调制，不能在海岸模块里另造水位。
- 沉积继续走 `LakeWaterBalance`/盆地沉积/`GrainTracker`；不显式设计三角洲/沙嘴/障壁岛。
- 落块继续走 `SurfaceBlockClassifier`：它已经读 `nearWater/slope/material/humidity`；
  海岸侵蚀/沉积改变材料与坡度后，沙滩/砾石/裸岩/崖壁自然由它选原版方块。
- 群系继续走 `BiomeClassifier`（B 场）：`beachVariant` 的 `e ∈ (0,0.03]` 阈值只在
  W4 实机 A/B 后按生产结果微调，**不新增“海岸类型”检测器**。

### 3.5 时序（仍在现有后处理链内，不加新阶段）

```
B 场 → SurfaceInput（风/气候/海面/材料）
  → 派生 waveEnergy / shoreWetness（只读）
  → ErosionEngine（水蚀：降水 + 硬度 + 风化层 + marineEnergy）
  → buildSurface（SurfaceTile 初态）
  → WindErosion（风蚀：风 + 湿岸 + 现有水面捕获）
  → applyWindHeights → 同一 delta/账本
  → ModelHydrologyProvider / writeSurfaceWater / writeSurfaceGround
  → SurfaceBlockClassifier / 群系 / 结构门控 / 植被
```

**没有 new stage**；只是现有各阶段多读一个连续的共享环境输入。

---

## 四、参考项目怎么用（只借机制，不照搬）

| 参考 | 借鉴 | **不照搬** |
|---|---|---|
| Wegener `erosion/CoastalDynamics.java` | 用风浪能、开敞度、岩性抗蚀、河流供沙的连续权重来决定海岸作用强度；海岸不是二分类型 | 它独立的 `apply(height)` 目标高度塑形、32 格独立缓存、各类海岸目标形状（障壁岛/沙嘴/沙丘/潮坪几何）；本项目禁止独立计算/独立缓存 |
| SimpleHydrology / SoilMachine | 水/风统一粒子搬运与材料粒度账本 | 不新造第二个粒子世界；全部走现有 `ErosionEngine`/`WindErosion` |
| `参考/analysis` 群系/海岸资料 | 海岸带连续过渡、河口/沙滩/潮间带生态观感 | 不按现象写检测器或窗口扫描 |

### 4.1 SoilMachine 源码研究（MIT，同作者，2026-12-23）

源码位置：`参考/survey/SoilMachine/source/`。关键事实：

| 机制 | SoilMachine 做法 | 与本项目的关系 |
|---|---|---|
| **统一地图** | `layermap.h`：每个格子是 RLE 土层链（`type/size/floor/saturation`），水蚀粒子和风蚀粒子都读写同一 `Layermap`；主循环交替跑 `NWATER` / `NWIND` 粒子（`SoilMachine.cpp`） | 与本项目 `SurfaceTile` + “水蚀 kernel → 风蚀”同向；强化“不是独立海岸仿真”的依据 |
| **水蚀** | `particle/water.h`：`WaterParticle` 有 `volume/sediment`；`c_eq = solubility*(height差)`，按 `equrate` 侵蚀/沉积；`erodes/erosionrate` 形成**侵蚀链**；`flood/seep/cascade` 处理余水和重力塌落 | 这些能力本项目已有对应：`ErosionEngine` 平衡浓度、`GrainTracker` 磨损链（砾→砂→粉砂/黏土）、`cascadeLocal`；**不重复实现**。可借“侵蚀链”思想检查我们粒度转换是否完整 |
| **风蚀** | `particle/wind.h`：粒子携带一种粒度，贴地/飞行两种状态；接触取料、飞行沉降，`suspension` 按粒度控制沉降；与 `LbmWind` 风场分离 | 本项目 `WindErosion` 已实现同类机制（接触侵蚀/飞行沉降/粒度绑定/湿岸阻尼），并已接 `SurfaceTile`；W4 只增加海岸湿岸输入，不另写风沙系统 |
| **材料/土层** | 多层土柱含孔隙率、饱和度、水位（`saturation` / Air 层）；`cascade` 用“水位差”而非裸高度差 | 本项目目前只有表层材料 + `regolithBlocks`，没有多层孔隙/饱和水；W4 v1 **不引入完整多层土柱**（会变成新的平行状态）。若未来做海滩地下水/潮间带，应以 `SurfaceTile` 材料字段扩展，而不是海岸专用层 |
| **频率场** | `frequency` 记录近期水/风作用强度，用于摩擦/蒸发/风蚀门控，是一张局部历史代理 | 本项目已有 `discharge`/`precipitation`/`windX/Z` 共享场，**不再新增历史频率场** |

**结论**：SoilMachine 证明“水/风/材料同图、粒子共享账本”的路线正确；本项目已具备核心对应物。
W4 应只把海岸能量作为现有粒子的输入条件，不新增 SoilMachine 式的第二套图层/粒子系统。
可另立小项（不属于 W4）：评估多层孔隙/饱和水是否值得做；当前不做。

### 4.2 geotransport 源码研究（MIT，同作者，2026-12-23）

源码位置：`参考/hydrology/geotransport-main/source/geotransport/`。关键事实：

- `path.cu` 是**随机线性输运估计**：从随机格内位置出发，`source` 作为源强、`flow` 作为速度场，
  沿流线用 `__stepsize` 积分；进入新格时把 `S * att` 累加到 `flux`；`decay` 按真实时间
  衰减（`att *= exp(-dlambda*decay)`），最后 `__normalize` 用格面积/法向流量归一。
- 它是“源→通量”的无状态 Monte-Carlo 估计器，粒子的历史只存在于一次积分内；
  README 明确**不解决洼地**，依赖速度场本身结构良好。
- `gradient.cu` 用中心差分 + 边界 NaN 回退求地形梯度，是流场/侵蚀的输入原语。

**对本项目的取舍**：

1. **不替换 `ErosionEngine`**：现有液滴引擎已经承担水蚀/沉积、粒度账本、确定性 hash、
   tile owner/halo；geotransport 的 GPU 随机估计是另一条数值路线，直接替换会违反
   “不另造轮子”，也会破坏既有 P/账本口径。
2. **借“源项 + 流场 + 衰减”的记账思路**：把海岸波浪作用视为对现有水蚀/风蚀的
   **源强/能量门控**，让已有 `ErosionEngine` 的流场/搬运和 `GrainTracker` 的沉降/磨损
   完成输运；只增加“海岸供沙/侵蚀源”这一个连续输入，不新增 flux 求解器。
3. **借守恒/归一意识**：任何 waveEnergy 引起的侵蚀/沉积都必须落在同一 `delta` 与
   `ErosionLedger`/`GrainTracker` 账上；不做“影子沉积图”。
4. **不搬 CUDA/全局网格**：本项目无限流式、tile owner/halo；geotransport 的全域 tensor
   扫描不能直接用于生产，最多作为离线诊断/对照。

### 4.3 研究结论对 W4 的约束

- W4a 的 `waveEnergy`/`shoreWetness` 必须只是**现有过程的只读输入**，不是新的地形/水位/
  材料权威；
- 材料变化只走现有 `GrainTracker`（含已有砾→砂→粉砂/黏土磨损链），不新增粒度类别；
- 不引入多层土柱/孔隙水/独立潮汐求解器；若未来需要，另立需求并以 `SurfaceTile` 扩展；
- 不引入 geotransport 式全局 flux 求解器；只借鉴“源项→现有流场→衰减/沉降”的记账思想；
- 所有海岸输出必须能由 A/B 生产图与账本闭合解释，不能靠“目标形状”反推。

---

## 五、A/B 验收与边界（先方案，后出图）

### 5.1 A/B 窗口（生产路径出图，不用调试配色）

选同一随机种子、若干固定窗口：

1. 开阔高风浪 + 硬岩海岸（看海蚀崖/海蚀平台是否自然、不出现台阶/直线）；
2. 低波能海湾 + 细粒沉积（看沙滩/浅滩/潮坪是否自然，不出现被盖上去的几何块）；
3. 河流入海/低缓海岸（看河口由水文 + 沉积自然产生，不显式设计三角洲）；
4. 冷区/岩岸与热带岸（看与 `beachVariant` 群系、落块、结构门控的衔接）。

输出：每窗口 A（关 W4）/B（开 W4）生产渲染图 + 高度差/材料变化统计 + 账本闭合；
**先看图再决定是否进入默认生产**。

### 5.2 硬性校验

- 同一 `ErosionLedger`/`GrainTracker` 质量闭合；海岸不能凭空造沙/吞沙；
- 跨 tile 接缝：冷/热缓存、正反查询顺序、owner 边界带一致；
- 无硬阈值/无量化边界/无最近邻配对；边界必须 smoothstep/连续权重；
- `runWorldgenGate` 全绿；`verifyBaseCore` 纯 Java 边界不破；
- 改变产出的最终版本必须升 `PreviewCacheKeys.SCHEMA_VERSION` 与 `ProcessContext` 身份；
- `[WGP]` 全流程性能：不允许引入独立网格缓存或逐格多轮采样导致冷启动显著变慢。

### 5.3 分步落地（确认方案后）

- **W4a**：只读驱动场 `waveEnergy`/`shoreWetness` + 探针统计（先不接产出，确认有界、连续、跨 tile 一致）；
- **W4b**：接入 `ErosionEngine` 现有能量门控 + 账本对拍；
- **W4c**：接入 `WindErosion` 湿岸/后滨材料再分配；
- **W4d**：生产多窗口 A/B 出图 → 用户看图裁定 → 调阈值/默认开关（仅 A/B 用
  `-Dgeogenesis.coastalProcess=false`，不是交付形态）。

### 5.4 W4a 实施记录（2026-12-23，已完成）

- 实现：
  - `SurfaceTile` 新增只读数组 `waveEnergy` / `shoreWetness` 与读写访问器；
  - 新增纯 Java `worldgen/surface/CoastalDrivers.java`：从 `SurfaceTile` 已有字段
    （风、post-delta `groundY`）与 B 场（`SurfaceInput.bAt` 双线性，侵蚀前高度）派生两个
    0..1 连续量；
  - `ParticleTile.buildSurface` 在填完共享环境后调用 `CoastalDrivers.derive(...)`；
  - `waveEnergy = smoothstep(0.10, 0.65, |wind|) × smoothstep(0.04, 0.45, 16 方向 ×
    4 半径[6,14,24,36wu] 的水陆软判别均值)`（W4b 起取代最初的“上风向 fetch”：
    后者使背风岸恒为 0；现口径与 R009 §3.1 的“局部开敞度”一致）；
  - `shoreWetness = smoothstep(0.04, 0.40, 近海程度) × (1 − smoothstep(0, 6 blocks, |groundY − seaY|))`；
  - **B 场只用于判水陆**（开敞度/近海程度），不含 delta ⇒ 同一世界点在任意 tile 里取值
    一致；格子自身高度用本 tile 的 post-delta `groundY`。
- 探针 `CoastalDriverProbe`（`runCoastalDriverProbe`，已纳入 `runWorldgenGate`）：
  - 默认窗口 `owner=(-8160,-7200)` 2×2（W4b/W4c 后复测）：`windSpeed≈0.44`，
    `waveEnergy max=0.731`、`shoreWetness max=1.000`；陆地侧 `wave mean=0.182 /
    max=0.707`、`shoreWetness mean=0.035 / max=0.999`、`marine max=0.693`；
    `wave` 相邻步长 inner p99=0.069/max=0.163，seam p99=0.102/max=0.106；
    `wet` inner p99=0.306/max=0.612，seam p99=0.385/max=0.434（大跳变来自真实陡崖
    高度差，不是阈值/接缝）；两次构建逐位一致；合成全陆/全海断言通过；
  - 低风窗口 `owner=(-8160,-9120)` 同样 PASS（W4a 初测 `wave max=0.153`）。
- 默认视觉产出不变（W4a 提交时）：`runErosionDeltaHashProbe` 仍为 `5c5cad41…`
  （R005 移除后的基线）；`verifyBaseCore` PASS（`CoastalDrivers` 纯 Java）。
  未升 `SCHEMA_VERSION`（W4a 无产出变化）；W4b/W4c 起升 `226` 并写入 `|coastal=` identity。

### 5.5 W4b/W4c 实施记录（2026-12-23）

- 开关：`ProcessContext.COASTAL_PROCESS_DEFAULT`（默认开；`-Dgeogenesis.coastalProcess=false`
  仅 A/B 关闭），写入 `ProcessContext.identity()` 的 `|coastal=on|off`；
  `PreviewCacheKeys.SCHEMA_VERSION` 升 `226` 并在 post 位加 `128L`。
- W4b（水蚀）：
  - `ParticleTile` 用世界对齐 8wu B 格点（`coastalSeaField`，缓冲内读 `pre`、缓冲外经
    B 采样器取同坐标值）构造 `CoastalDrivers.SeaField`；`marineGrid` 生成 146²
    `marineEnergy = waveEnergy × shoreWetness`（B 高度，侵蚀前阶段）；
  - `ErosionEngine.setMarineEnergy` 在 `simulateDrop` 的 `delta > 0` 分支、硬度调制后
    乘 `1 + 1.5 × marine`；沉积侧、落点、顺序、`GrainTracker`、`cascadeLocal` 不变；
  - `SurfaceTile` 的驱动改用同一 SeaField，保证发布值与侵蚀核同源。
- W4c（风蚀）：
  - `SurfaceHalo.Column` 新增 `shoreWetness`；`ParticleTile` 生成 146² post-delta
    湿润网格（`shoreWetnessGrid`，同一 SeaField），owner 读 `SurfaceTile`、halo 读网格；
  - `WindErosion.Domain.fill` 把 `shoreWetness` 与汇流场湿岸权重合并：
    `damp = 1 − (1 − wetness(discharge)) × (1 − shoreWetness)`，只降低 `erodible`；
    水面捕获/落水卸载逻辑不变。
- 验证：
  - `runWorldgenGate` PASS（7m58s）；`verifyBaseCore` PASS；
  - 账本 `runErosionLedgerProbe`（窗口 96wu @ -8136,-7176）关/开均 PASS，
    closure=0.000376 / 0.000412，eroded=398.67 / 402.60（+1.0%）；
  - `runErosionDeltaHashProbe`：关闭臂 `5c5cad41…`（与 W4a 前基线逐位一致）；
    开启臂 `05636248…`（W4b+W4c 后的新基线）；
  - A/B 窗口（`runCoastalProcessProbe`，2×2 owner，96×96wu）：
    | 窗口 | 位置 | wind/precip/relief | delta max diff | height max diff | 变化单元 |
    |---|---|---|---|---|---|
    | w1 高风硬岩岸 | (-12000,-4320) | 0.96 / 0.50 / 96.6 | 0.0117 | 2.57 块 | 54.9% |
    | w2 低风海岸 | (-8160,-9120) | 0.22 / 0.02 / 24.6 | 0.0018 | 0.44 块 | 46.5% |
    | w3 低缓高风岸 | (6240,-4320) | 0.92 / 0.42 / 24.4 | 0.0188 | 3.50 块 | 65.0% |
    | w4 干风海岸 | (-12000,4320) | 0.94 / 0.05 / 47.1 | 0.0099 | 1.98 块 | 56.9% |
    变化集中在海岸带（蓝=侵蚀下切，红=抬升/沉积或风蚀减弱），低能岸响应明显弱于
    高风/干风岸；`ab-w*on-w*off.png` 三联图见 `build/coastal-process/`。
  - **SCHEMA 230 新基线重出（2026-12-23，P0–P2 后）**：同 seed、同 2×2 owner；
    旧 w2 `(-8160,-9120)` 因岸线移位已全为海（sea=9216/land=0），改用仍含海岸的
    `(3200,-10400)` 补测：

    | 窗口 | 位置 | delta max diff | height max diff | 变化单元 | 备注 |
    |---|---|---|---|---|---|
    | w1 高风硬岩岸 | (-12000,-4320) | 0.004281 | 1.15 块 | 63.4% | 仍有岸带响应 |
    | w2 低能海岸（替换窗） | (3200,-10400) | 0.000292 | 0.08 块 | 48.7% | wave max 0.136 / wet max 1.0，响应弱但非零 |
    | w3 低缓高风岸 | (6240,-4320) | 0.001631 | 0.44 块 | 55.3% | 岸线移位后坡度/岩性不同 |
    | w4 干风海岸 | (-12000,4320) | 0.003524 | 0.95 块 | 61.8% | 仍有岸带响应 |

    新基线幅度较旧表变小（旧 w1 2.57 / w3 3.50 / w4 1.98 块）是 P2 `seaAtten`
    入海逐步衰减与海床真实入核后的预期结果；效应仍集中在海岸带，无全窗连锁失控。
    三联图：`build/coastal-process/ab-w1on-w1off.png`、`ab-new2on-new2off.png`、
    `ab-w3on-w3off.png`、`ab-w4on-w4off.png`。
  - 说明：变化的“单元占比”包含液滴轨迹改变带来的下游连锁小差异（meanAbs ≈ 1e-4 e），
    主要形态变化仍在海岸带；W4d 待用户看图后决定 `MARINE_GAIN` / 湿岸阻尼是否调整。
  - **W4d 图像口径修正（2026-12-23，用户指出）**：初版 A/B 高度取自
    `SurfaceTile.groundY`，而深海格继承侵蚀核 B 下限 `ParticleTile.input(eB)=max(eB,-0.05)`
    （v2-512 对应 Y≈54.4），在图上被压成一张平面；且初版未画海面，平坦海床被误读为
    “被硬钳制的地面”。现 `CoastalProcessProbe` 改为游戏同源 `raw B + delta`
    （w4 最低点 54.41→51.92），A/B 三联图按 seaLevel 上色海面。
    ⚠ 该 `-0.05` 下限是侵蚀核输入口径，**不影响 `Cell.height` 落块**（`CellGenerator`
    用 raw B + delta），但会进入 `SurfaceTile` 的深海 `groundY` 与依赖它的预览/表层分类；
    列为既存技术债，是否给 `SurfaceTile` 保留一份 raw 海床深度需另行决策。
  - **再修正（用户二次指出“长弧线/桌面”）**：`GeoPalette.RELIEF` 图层不绘制水面，
    整个海面被映射成同一绿色 ⇒ 看起来像“桌子”；同一窗口的 `ELEVATION` 层显示海面为蓝色、
    海底有深度（`getChunkCells` 高度 40.8~153.5，不是平面）。页面完整生产链预览已改用
    `ELEVATION`。**海岸线本身的平滑弧**在 A/B 两臂一致，属 B 场大陆 FBM
    （`continentWarp=0`、scale=4000、6 octave，最高频约 125 块），不是 W4 造成；
    若要加碎岸细节需单独改 B 岸线并面对 P1 冻结高度基线，不与 W4 混做。

---

## 六、开放问题（实施前默认选择）

1. **是否引入潮汐**：v1 推荐**否**，只做风浪能量 + 现有水面/沉积；潮间带如需
   必须接入现有水文水位统一调制，避免第二套水场。
2. **波浪开敞度半径**：限制在现有 halo（≤40wu）内从 `seaMask` 采样并平滑；
   超半径不读取，保证无限流式跨 tile 一致。
3. **群系阈值**：`beachVariant` 的 `BEACH_MAX_E=0.03` 在 W4 A/B 后根据生产结果校准；
   不变成海岸类型探测器。
4. **不显式实现**：三角洲、沙嘴、障壁岛、潮沟、海蚀柱等形状目标；只让过程输出，
   通过 A/B 图判断是否需要调过程参数（不是加现象模块）。
