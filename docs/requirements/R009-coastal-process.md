---
编号: R009
状态: 📋 方案稿（W4 海岸过程；待用户确认后实施；本轮不改代码）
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
   - 输入：已有 `windX/windZ`（生产风场）、`precipitation`（间接湿度）、`seaMask`/水面、
     `groundY` 与局地海面高差、局部开敞度（在有限半径内对 `seaMask` 的连续性采样）；
   - 做法：风速映射 + 水域深度/离岸开敞度平滑（smoothstep），不是风向/距离量化，
     不使用全局统计；
   - 范围：仅作为“暴露海岸的能量强度”，内陆为 0（smoothstep 渐隐，无硬阈值）；
   - 实现位置：`SurfaceInput` 逐格派生或 `SurfaceTile` 增加只读派生访问器；
     **不新增全局缓存**，若需邻域曝光，半径必须 ≤ 现有提取 halo（40wu），
     保证每 tile 计算同一世界坐标结果一致。
2. **`shoreWetness` / `coastalBand`（海岸带湿润/过渡权重，0..1）**
   - 由 `seaMask`、`waterDepth`、`groundY - seaY`、坡度（`groundE` 差分）平滑组合；
   - 给水蚀/风蚀做“湿岸阻尼 / 水陆过渡”输入；不是新水面、不改变水文水位。
3. **`hardness` / `regolith` / 岩性**：直接复用现有 `rockTypeId`/`regolith`/`hardness`，
   不新增抗蚀参数。

> ⚠ 这三个量是**输入条件**，不是地形结果；不写目标高度、不盖形状、不做类型标签。

### 3.2 水蚀阶段（`ErosionEngine`）：沿用同一液滴/同一账本

- 在 `ErosionEngine` 现有 `precipitation`、`hardness`、`regolith` 同一接口旁增加
  `marineEnergy` 只读输入（类似降雨门控的连续因子），只作用于**水陆边界带**：
  - 高 `waveEnergy` + 裸露硬岩/低 regolith → 提高海岸侵蚀与物质搬运（同一 `delta`/ledger）；
  - 低能量海湾 + 细粒/浅水 → 不额外侵蚀，允许原有搬运/沉积自然堆积；
  - 进入液滴模拟后仍走原有 `sed`、`GrainTracker.exchange`、`cascadeLocal`，
    不写独立海岸塑形公式、不改落点/顺序以外的东西。
- 侵蚀物质按现有粒度账本进入 sand/silt/clay/gravel；不凭空增加供给。
- 海岸侵蚀是**同一水蚀粒子**的一部分，只是其能量门控受海岸驱动量调制。

### 3.3 风蚀阶段（`WindErosion`）：沿用现有风沙粒子与湿岸逻辑

- `WindErosion` 已读共享环境的风、降水、湿度、`surface` 材料与海面捕获；
- 只把 `shoreWetness`（湿岸/海水）接入已有湿岸阻尼与水面捕获，不另写“沙丘生成器”：
  - 干滩/后滨的沙在现有风沙输运中自然再分配；
  - 湿岸/浅水继续按已有“落水就地卸载”规则保存质量；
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
