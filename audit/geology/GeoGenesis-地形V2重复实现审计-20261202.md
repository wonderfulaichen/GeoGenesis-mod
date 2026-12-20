# 地形 V2 与生产链重复实现审计

- **状态**：📋 审计记录（2026-12-02）
- **建立**：2026-12-02
- **范围**：`forge-1.20.1-47.4.10-mdk/src/v2/java/com/geogenesis/worldgen/terrain/v2/**` 与 `src/main/java/com/geogenesis/worldgen/**`
- **效力**：供下一轮「骨架统一 + 设计移植」方案引用。**本文不是删除 V2 的授权**，也不修改任何代码/生产链/缓存版本。
- **前提**：生产「有这个类」**不等于**生产设计已达标。V2 的存在理由就是生产现有板块/地形效果不被用户接受，才重新设计一遍。

---

## 一、前提与用户裁定

### 1.1 2026-12-02 用户原话

> 「我之前不是有写过必须按照生产去设计吗？肯定要统一好啊。现在明显是重复造轮子的。」
>
> 「你不要忘记了我们做 v2 就是现在生产的板块等地形效果一般，才重构一遍的。所以不要这么简单就处理了。」

因此本审计的结论必须同时满足两条：

1. **不能保留两套并行地形模型**——同一职责最终只能有一套实现。
2. **不能因为「生产已有某个类」就把 V2 的重构设计删掉/退回生产现状**——生产现状正是被重构的对象。

### 1.2 与需求对齐基线的关系

[`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](GeoGenesis-需求对齐基线-20261121.md) 已记录用户原话：

> 「第一阶段不改生产高度……**不得在探针内另写一份近似的扭曲或板块算法。**」（基线 §三，2026-11-21）

这条直接判定了 `V2PlateField` / `V2PlateTopology` / `BoundaryKinematics` 的性质：**它们是生产 `TectonicField` 的重复实现，不能作为 V2 的地形骨架**。但它**不**判定「生产现有板块尺度/响应幅值已经达标」——那正是 V2 要重构的部分。

---

## 二、生产现状逐层评估

> 结论先行：生产在「层」的覆盖上是完整的，但「设计/观感」多数不是用户接受的状态。下表每层都必须写出已知问题，不能只写「已实现」。

| 层 | 生产实现（证据） | 能力 | 已知效果问题 / 用户反馈证据 |
|---|---|---|---|
| 大陆分布 | `ContinentField`（核晶格 `CORE_SPACING=2100wu` `:63`、3×3 群、群间海道、四层域扭曲 `:132`、5 锚壳值→c `:279`） | 椭圆核 + 地体 + 海道 + 连续 c | 生产整体地形效果被用户判定为「一般」；R002 2026-11-28 记录「此前路线错误：一直在板块边界驱动的架构上打补丁」——大陆分布虽有核，但高度/构造响应仍由板块边界主导，观感不是参考式「大陆核决定陆地、板块只叠山」。 |
| 地壳物性 | `CrustPropertyField`（`continental01/age01/thickness/density` `:56-66`；`CONTINENT_LO=-0.55` `:28`） | 连续、与板块身份解耦、跨边界可连续 | 生产是**物理浮力基底**（`CrustField.base` 的厚度×密度差），不是参考的「深海 −4500m / 陆架 −160~+40 / 陆地 40~+560 / 高原 +1150 / 盆地 −300」分段语义；参考的「低平原 + 长尾高山」分布生产没有。 |
| 背景起伏 H0 | `BackgroundReliefField`（四层 16000/8000/4000/2000，振幅 0.08e `:8`） | 独立、零均值、连续 | 本身可用；但生产链里它只是薄薄一层，无法单独产生参考的山地量级。 |
| 统一基底 | `UnifiedBaseField`（`crustE + backgroundE` `:14-19`） | 连续浮力基底，海岸由最终高度过零 | 与参考的分段基底/近岸细节不同；生产没有「陆地高度分位重映射」，因此即使基底正确，也长不出参考的大片白色雪山。 |
| 板块骨架 | `TectonicField`（`PLATE_SPACING=2400wu` `:51`、jitter 0.7 `:53`、warp 500wu `:80`；`Sample` `:580`；`sample()` `:731`） | 确定性 Voronoi、连续 `dist/convRaw/stress/strength*`、每板常量速度 | ① 2400wu = 4800 格（HS=2），与沙箱用户裁定 700wu「小板块，能看到多块」相差大；本次板块对照实测 31,500 格窗口只有 **40** 个生产板块（V2 为 655 个，边界密度 3.61×）。② `Sample` 不返回最近两板的种子/速度/两板陆性/法向向量（内部变量 `:746-748, 766-770, 824-827, 1084-1087` 算完即丢）；V2 参考响应表无法只靠 `Sample` 复刻。③ 生产响应幅值是游戏化小量级（见下），不是参考的 4000m 造山/3600m 海沟。 |
| 陆地构造趋势 | `TectonicTrend`（会聚/碰撞/张裂权重预算） | 连续、与类型系统共用高度预算 | 会聚约 0.17e 量级；用户要的参考山地是「基底数倍到数十倍」的 4000m 级。生产为避免地形雨连锁，走权重调制而非直接抬升，量级被压得很低。 |
| 海洋构造特征 | `OceanFeatures` + `TectonicField.oceanProfile`（海沟窄槽 + 离轴弧，`oceanProfile` 见 `TectonicField.java:1204`） | 连续、点函数、海山/洋中脊/弧沟 | 形态机制已有，但幅值/尺度是生产标定（`TRENCH_NOTCH_DEPTH/ARC_HEIGHT` 等），不是参考的 3600/3900m；也没有参考的「沟—弧—造山带」一体大幅值组合。 |
| 陆地形态 | `MorphLandField` / `MorphCatalog` / `MorphAssembly` | 18 配方、票槽、台地/火山覆盖、1024 块 tile | 配方化局部形态强，但它是「基底之上的局部表达」；用户此前明确否决过「外挂特征层尺度与类型系统不匹配」的接法（schema137 撤销）。 |
| 海岸装配 | `MorphOceanAssembler`（连续岸剖面、`shoreWidth`/`cliffFactor`、`sea()` 分类 `:842`） | 点函数连续海岸、陆缘锚 | 没有整网格级处理：小陆块清理、封闭海填充、岬湾/峡湾/溺谷、邻岸浅滩环。参考海岸的「碎边 + 岛链/群岛」生产没有等价物。 |
| 侵蚀 | `ErosionEngine`（`runErosionOnFlat` `:281-301`，1wu/格、48wu owner + 40wu halo、多尺度+级联+discharge/硬度） | 纯 Java、确定性 tile、物质闭环（但无终末泥沙回填保证） | 参考侵蚀是 5×5/48 步单尺度液滴 + 无 tile 的整网格；生产是多尺度+级联+岩性硬度的另一套语义。参考图级一致的侵蚀不能直接由生产引擎复现。 |
| 噪声原语 | `noise/Simplex3`、`Seeded`、`Warp`、`Ridge`、`MorphNoise.PerlinRidge` | 纯 Java 核心（部分节点依赖 `com.mojang.serialization.Codec`） | 与 V2 `V2ReferencePlanet.Simplex3` 同算法族但**置换表/偏移不同**（生产 `Seed` 用 `hashInt` Fisher-Yates、`compute` 先 `+0.5`；V2 用 `Mulberry32`、不加 0.5）⇒ 不能逐位替换；`V2NoiseParityProbe` 若保留，必须保留 V2 噪声或新增兼容模式。 |

---

## 三、V2 设计意图与差异

> V2 不是「生产类的另一个副本」这么简单：其中一部分是**纯重复**（同一机制、同一职责），另一部分是**重构候选**（换了设计，目标是替换生产旧实现）。

| 层 | V2 类（证据） | V2 改了什么 | 为什么改 | 与生产的关键差异 |
|---|---|---|---|---|
| 板块骨架 | `V2PlateField`（1300 格、jitter 0.45；刚体旋转 `angularFraction=0.6`）、`PlateCandidate`、`V2PlateTopology`、`BoundaryKinematics` | 小板块、每板平移+局部旋转、精确对偶边/三联点 | 用户要「小板块，能看到多块」；参考项目相对运动沿边界变化 | 生产 4800 格/板内常量速度；V2 1300 格/沿边界变化。**这是重复实现，但尺度/运动学是重构方向。** |
| 大陆分布 | `V2InfiniteCrustField`（2500 块群格、5~7 核、核半径 400、0.32 域扭曲、海岸噪声、海峡、`LAND_TARGET=0.45`） | 群聚核 + 参考海岸噪声 + 海平面面积标定 | 参考「大陆核决定陆地」的架构；生产旧链是边界驱动 | 生产 `CORE_SPACING=2100wu`、945~2810wu 核、5 锚壳值、陆占比 0.339；V2 是块单位 + 参考分位。**设计候选，不是纯重复。** |
| 地壳物性 | `V2CrustField`（多尺度陆性/成熟度代理）、`V2PlateCrustField` | 连续大陆性/成熟度/厚度/密度，明确不绑定板块身份 | 基线 §2.1 要求地壳独立于板块；生产 `PlateMaterial` 语义仍绑定板块 | V2 是重写；但 `V2PlateCrustField` 用板块归属 + 种子噪声，属于过渡实现 |
| 基础高度 | `V2BandedBaseField` / `V2InfiniteTerrain.baseElevation`（−4500 深海、−160~+40 陆架、40~560 陆地、+1150 高原、−300 盆地、近岸 `exp(-|e|/500)·120m`） | 参考逐段基底 + 近岸细节 | 参考图的海岸碎边/陆地高度分布 | 生产 `UnifiedBaseField` 是连续浮力；**V2 分段基底是设计候选，生产没有等价物** |
| 构造响应 | `V2InfiniteUpliftField`（4000m 造山 + 1500m 宽肩、3600m 海沟、3900m 弧、1900m 洋脊、−1000/+450 裂谷；最近两板） | 参考响应表 + 大幅值 + 宽肩 | 生产响应幅值太小，山不成形 | **幅值与响应表是 V2 真正独有的设计**；但「最近两板」违反基线 H6，迁移时必须改成生产连续场 |
| 山体粗糙度 | `V2RoughnessField`（按 uplift 幅度淡入的乘性 ridged 噪声 + 域扭曲） | uplift 越大越粗糙 | 参考山体纹理；纯解析剖面像「画上去的带子」 | 生产没有 `factor(uplift)` API；这是 V2 独有机制 |
| 海岸/后处理 | `V2ReferenceCoastal`（小陆块清理、封闭海、岬湾/峡湾/溺谷、邻岸浅滩） | 整网格海岸清理/雕刻 | 参考海岸的岛链/碎边 | 生产 `MorphOceanAssembler` 只有连续剖面，无整网格步骤；V2 独有 |
| 高度分布 | `V2ReferencePostProcess`（海平面面积分位、陆地高度分位重映射 `{0:0,0.1:40,…,0.995:4500}`） | 全图/共享表分位标定 | 参考的大片雪山与 34% 陆地占比 | 生产 `HeightCurve` 是固定样条，没有分位重映射；V2 独有 |
| 侵蚀 | `V2ReferenceErosion` / `V2DropletErosion` | 参考 5×5/48 步液滴、整网格 | 参考图级侵蚀观感 | 生产 `ErosionEngine` 是多尺度+级联+岩性硬度；机制不同、参数不同 |
| 噪声 | `V2ReferencePlanet.Simplex3`/`Mulberry32` | 参考逐位置换/无 0.5 偏移 | `V2NoiseParityProbe` 逐位对拍参考 | 与生产 `noise/Simplex3` 不能逐位互换 |
| 预览/门禁 | `V2PreviewPainting`、`V2PreviewOutput`、各 `V2*ContractCheck` | 独立预览配色/沙箱/契约 | V2 原型阶段观察 | 与生产预览/`TerrainStripePngProbe` 是两套；预览铁律要求走生产路径 |

---

## 四、重复判定（三类）

> 判定标准：**同一职责 + 同一机制** = 纯重复；**同一职责 + 不同设计** = 设计替代；**同一职责 + 只有一套骨架但 V2 改进了尺度/运动学** = 骨架重复，需升级而非回退。

### A. 纯原语重复（可统一到生产实现）

| V2 类 | 生产对应 | 判定依据 | 建议方向 |
|---|---|---|---|
| `V2BackgroundReliefField` | `BackgroundReliefField` | 波长 16000/8000/4000/2000、权重 1/0.5/0.25/0.125 完全同构，振幅 0.10 vs 0.08 | 统一到生产；删除 V2 副本 |
| `V2PreviewPainting` / `V2PreviewOutput` / `V2PreviewFrame` | 生产预览 `GeoPalette`/`TerrainStripePngProbe.hillshade` | 同一「人眼所见」渲染职责 | 统一到生产预览路径；V2 预览类删除或并入 diagnostics |
| `V2ReferencePlanet.Simplex3`（仅当不要求参考逐位） | `noise/Simplex3` | 同算法族，但置换/偏移不同 | 若放弃 `V2NoiseParityProbe` 逐位目标 → 统一；若保留参考图一致 → 必须保留 V2 噪声或给生产加兼容模式（二选一，需在下一轮方案裁定） |
| `V2ReferenceErosion` / `V2DropletErosion`（仅当接受生产侵蚀语义） | `ErosionEngine` | 都是液滴侵蚀，但尺度/参数/级联/硬度/discharge 不同 | 若参考图级侵蚀不是验收硬目标 → 统一到生产；否则保留 V2 配方并明确「不是生产侵蚀」 |

### B. 骨架重复（只留一套骨架，但必须用 V2 的尺度/运动学升级生产）

| V2 类 | 生产对应 | 性质 | 处置方向 |
|---|---|---|---|
| `V2PlateField`、`PlateCandidate`、`PlateEdge`、`PlateEdgeSet`、`PlateJunction`、`PlatePair`、`V2PlateTopology`、`BoundaryKinematics` | `TectonicField` | 同一职责的两套 Voronoi 板块骨架；V2 的 1300 格/旋转运动是重构方向，生产的 4800 格/常量速度是待升级现状 | **只保留 `TectonicField` 一套骨架**；把 V2 验证过的小板块尺度、旋转运动学、精确边/三联点需求作为 `TectonicField` 的升级项。不是「退回生产现状」。 |
| `V2PlateCrustField` | `TectonicField.Sample` + `CrustPropertyField` | 用板块归属 + 种子噪声得到大陆性，属于过渡实现 | 统一到「连续地壳物性」；板块归属不再携带陆洋标签（基线 §2.2） |
| `V2PlateKinematicsCheck` / `V2PlateContractCheck` / `V2PlatePreview` / `V2BoundaryPreview` | 生产/诊断探针 | 验证的是重复骨架自身 | 骨架统一后重写为「直接采样 `TectonicField`」的契约/预览 |

> ⚠ **关键点**：骨架统一不等于接受生产 4800 格现状。用户此前既说过生产 2400wu「大小基本合适，再放大 20%」，也在沙箱裁定过 700wu「小板块，能看到多块」——两者冲突尚未最终裁定（基线 §四 C1）。下一轮方案必须先解决「骨架用哪个尺度」，不能默认沿用 4800 格。

### C. 设计替代（V2 是重构候选，生产旧实现是待替换对象）

| V2 类 | 生产旧实现 | 为什么不能删 V2 | 迁移方向 |
|---|---|---|---|
| `V2ContinentCoreField` / `V2InfiniteCrustField`（大陆分布） | `ContinentField` | 生产虽有核晶格，但整体高度链仍被用户判定「一般」；V2 的群聚/海岸噪声/分位标定/岛链槽是重构方向 | 把 V2 的大陆分布设计并入生产 `ContinentField`（作为替代/模式），而不是保留平行类 |
| `V2CrustField`（连续地壳） | `CrustPropertyField` / `PlateMaterial` | 生产 `PlateMaterial` 仍把陆洋挂板块；V2 明确解耦 | 用 V2 的连续地壳语义替换生产内部，删除 `PlateMaterial` 的陆洋标签 |
| `V2BandedBaseField`（分段基底） | `UnifiedBaseField` | 生产是浮力基底，没有参考分段/高原/盆地/近岸细节 | 在 `UnifiedBaseField`/`CrustField.base` 内部增加参考分段模式（A/B），不是并存两套高度 |
| `V2InfiniteUpliftField`（响应表） | `TectonicTrend` + `TectonicField.oceanProfile` + `OceanFeatures` | 生产幅值太小、山不成形 | 把参考幅值/剖面并入生产响应层；但必须去掉「最近两板」配对，改为生产连续场（基线 H6） |
| `V2RoughnessField` | 生产无等价 API | 参考山体纹理是用户要的观感 | 抽成生产响应的乘性调制工具，接到 uplift 输出上 |
| `V2ReferenceCoastal`（网格海岸） | `MorphOceanAssembler` | 生产没有整网格清理/峡湾/溺谷 | 在生产 tile 后处理中增加对应步骤（或保留为独立后处理阶段） |
| `V2ReferencePostProcess` / `V2InfiniteTileTerrain`（分位标定/重映射） | `HeightCurve` 固定样条 | 生产没有分位重映射，长不出参考雪山分布 | 在生产 tile 管线中增加「共享高度表」机制；不能全图统计 |
| `V2InfiniteTerrain` / `V2InfiniteTileTerrain`（配方装配） | `MorphTerrainSampler` | V2 是参考配方装配，生产是另一条链 | 最终只保留一条装配链；把 V2 配方作为生产链的一个模式/阶段，而不是平行世界 |

---

## 五、V2 真正独有的机制（生产没有等价物）

以下内容**不能**用「生产已有某类」否定；它们是下一轮「设计移植」的输入：

1. **参考构造响应表与幅值**：4000m 造山 + 1500m 宽肩、3600m 海沟、3900m 弧、1900m 洋脊、−1000/+450 裂谷（`V2InfiniteUpliftField`）。生产当前是 0.17e/0.085e 量级，山不成形。
2. **分段基础高程**：深海 −4500m、陆架 −160~+40m、陆地 40~+560m、高原 +1150m、盆地 −300m、近岸 `exp(-|e|/500)·120m`（`V2BandedBaseField` / `V2InfiniteTerrain.baseElevation`）。
3. **陆地高度分位重映射**：`{0:0, 0.1:40, 0.25:150, 0.5:420, 0.75:950, 0.9:1800, 0.97:3000, 0.995:4500}` 与海平面面积分位标定（`V2ReferencePostProcess`、`V2InfiniteTileTerrain` 共享高度表）。
4. **整网格海岸处理**：小陆块清理、封闭海填充、岬湾/峡湾/溺谷、邻岸浅滩环（`V2ReferenceCoastal`）；岛链/群岛由 `V2ContinentCoreField` 的 chain/micro-continent 槽（参考 islet pass）生成。
5. **乘性山体粗糙度**：按 uplift 幅度淡入的 ridged 噪声 + 响应坐标域扭曲（`V2RoughnessField`）。
6. **参考噪声逐位实现**：`V2ReferencePlanet.Simplex3`/`Mulberry32`，仅当 `V2NoiseParityProbe` 的对拍目标仍保留时才有意义。
7. **无限 tile 共享高度表**：`V2InfiniteTileTerrain` 的全局共享表（避免 tile 边界断层），可作为生产 tile 后处理的机制参考。
8. **`V2MetreToE`（2026-12-02 裁定）**：陆 4500m→e0.92、海 7358m→e−0.55，`toE(0)=0`。它只在「继续以参考米为中间高度单位」时成立；若最终直接用生产 e，则不需要该映射。下一轮方案需重新裁定其去留。

---

## 六、结论与下一轮方案入口

1. **目标状态只有一条生产链**：
   `ContinentField → CrustPropertyField → BackgroundReliefField → UnifiedBaseField → 构造响应（TectonicField/TectonicTrend/OceanFeatures）→ MorphLandField/MorphOceanAssembler → ErosionEngine → 气候/水文/落块`。
2. **链上的设计由 V2 重构结果替换**，不是退回生产现状：
   - 骨架：保留 `TectonicField` 一套，但按 V2 的小板块/旋转运动学升级（尺度冲突需先裁定）。
   - 响应：保留生产的连续场架构，但把 V2 的幅值/剖面/宽肩/粗糙度并入。
   - 基底/海岸/高度分布：把 V2 的分段基底、分位重映射、海岸清理/岛链并入生产对应阶段。
   - 地壳：用连续地壳替换 `PlateMaterial` 的陆洋标签。
3. **迁移顺序建议（供下一轮方案评审，不在本轮执行）**：
   1. `TectonicField` 增加只读配对 API（种子/速度/两板陆性/法向；内部量已存在，不改现有产出）；
   2. 骨架尺度/运动学裁定 → 升级 `TectonicField`（A/B 图验收）；
   3. 响应表接入生产（幅值/宽肩/海沟弧/洋脊裂谷），去掉最近邻配对；
   4. 基底/海岸/高度分布逐步并入生产 tile 管线；
   5. 删除 V2 平行类、重写 `verifyV2` 为生产路径诊断；
   6. 接入 `MorphTerrainSampler.sampleE`、升缓存、跑门禁/实机。
4. **本轮不执行任何删除/迁移/接入**。V2 工作树中的实现保留，作为设计移植的参照；删除必须发生在对应设计被生产实现并经图验收之后。

### 6.5 工程约束（源集/门禁调查结论）

- **V2 源集是 JDK-only**：`v2Preview.compileClasspath = files()`（`build.gradle:128-132`），当前 V2 完全看不到 `src/main` 的任何类（包括 `ErosionEngine`、`TectonicField`）。若要让 V2 消费生产骨架，必须改依赖方向：
  - 路线 A：V2 搬进 `src/main`（生产可直接引用；但 `verifyBaseCore` 会把 73 个文件默认纳入核心扫描，需白名单策略）。
  - 路线 A'（推荐折中）：只把模型/场类搬进 main 核心，Preview/Probe/Check 留在 diagnostics；生产 jar 不打包探针，`verifyBaseCore` 只检查纯模型。
  - 路线 B（V2 源集加 main 依赖）只能实现「V2 复用生产」，无法让生产消费 V2（方向相反会形成 Gradle 循环依赖）。
- **`verifyBaseCore` 是物理路径扫描**，不是 source-set 扫描；若只把 `src/v2/java` 加进 `sourceSets.main.java.srcDirs` 而不移动文件，纯度门禁仍看不到 V2。
- **`verifyV2` 的 10 个检查均直接构造重复类**：删 `V2PlateField`/`V2CrustField`/`V2BaseHeightField`/`V2TectonicHeightField` 等会让 9/10 检查编译失败；只有 `V2MetreMappingCheck` 可独立存活。它们不在 `runWorldgenGate` 里，所以删类不会让生产门禁自动变红，但会失去 V2 契约覆盖。
- **未来接入后 `runWorldgenGate` 的风险分类**（静态推断）：
  - 确定失败：`runP1CellRenderProbe`（1401² 高度 SHA 冻结）。
  - 编译失败或测死代码：`TectonicWaveProbe`、`TerrainGrainProbe`、`TectonicContinuityProbe`、`StratumProbe`、`PlateKinematicsGateProbe`（直接构造 `TectonicField`/`TectonicDeformation`）。
  - 高概率运行失败：`VolcanoShapeProbe`、`OceanFeaturesProbe`（走生产 morph 链，海陆/类型变化）；`ForkFeasibilityProbe`、`LifecycleChainProbe`、`CenterlineCrossSectionProbe`（固定水文窗口）。
  - 不受地形产出影响：`CaveShapeProbe`、`OreVeinProbe`、`OreOverrideProbe`、`OreFilterBehaviorProbe`、`ConfigKeyGuardProbe`、`ConfigPanelCoverageProbe`、`verifyBaseCore`。
- **当前没有生产侧 V2 适配层**：`src/main` 对 `...terrain.v2` 零引用；唯一跨接是 diagnostics 里的 `V2ShadowSamplerProbe` / `V2PlateLayoutComparePreview`（只读统计）与 `V2MetreToE`（尚无生产调用方）。

---

## 七、证据附录

### 7.1 板块对照（2026-12-02，seed 12345）

- 窗口：31,500 格，700 px，45 格/px；`runV2PlateLayoutComparePreview`。
- V2：655 个板块、间距 1,300 格、边界像素 45,827。
- 生产：40 个板块、间距 2,400wu = 4,800 格、边界像素 12,710。
- 边界密度比 **3.61×**（名义间距比 4,800/1,300 = 3.69）。
- 图：`build/v2-preview/plate-layout-compare/{v2-owner,tectonic-owner,boundaries}.png`、`summary.json`。
- 结论：两套板块不仅实现不同，**尺度差 3.7×（面积 13.6×）**，且位置基本无关。

### 7.2 影子采样（2026-12-02）

- 点函数模式：±16,000 格、512 格步长、3,969 采样；V2 陆地 39.76%、陆地米制 p50=554.9 / p99=4,194.6 / max=9,544.5；生产陆地 30.61%、e p50=0.193；海陆符号一致率 57.5%、Pearson 0.065。
- tile 模式：±3,000 格、128 格步长、2,209 采样；V2 陆地 42.19%、陆地米制 p50=400 / p99=3,456 / max=4,720；生产陆地在同一窗口仅 4.8%（该窗口压在海域）。
- 当前实际配置：`HS=2.0`、`peakFraction=0.600`、`verticalScale=1.0` ⇒ 陆侧 154.2 格/e、海侧 127 格/e（不是代码 `defaults()` 的 236）。
- 产物：`build/v2-preview/shadow/{point,tile}/summary.json`、`samples.tsv`。

### 7.3 门禁状态（本审计建立时）

- `gradlew verifyV2`：全项 PASS（含 `V2MetreMappingCheck`；既有 V2 指纹未因诊断重构变化）。
- `gradlew verifyBaseCore`：PASS（独立 JVM，无 MC/Forge）。
- `git diff --check`：无空白错误。

### 7.4 工作树提醒

V2 目录下大量文件在 `redesign/terrain-v2` 分支**尚未提交**（`git status` 可见 modified/untracked）。本审计按当前工作树核对，不保证与 HEAD 一致；下一轮方案必须先把「哪些 V2 文件要保留、哪些是实验残留」与工作树状态分开，避免把未提交实验当成正式设计。

### 7.5 复现命令

```bash
# 板块对照
gradlew.bat runV2PlateLayoutComparePreview

# 影子采样（点函数 / tile）
gradlew.bat runV2ShadowSamplerProbe
gradlew.bat runV2ShadowSamplerProbe -PshadowArgs=--tile,--half=3000

# 门禁
gradlew.bat verifyV2
gradlew.bat verifyBaseCore
```

---

## 八、本轮改动声明

- 本轮（审计轮）**只新增/修改文档**：本文件、`audit/README.md` 登记行、`docs/CHANGELOG-DOCS.md` 记录、`docs/requirements/terrain-v2-redesign.md` §10 指针。
- **未修改** `src/main`、`src/v2`、`build.gradle`、生产高度、缓存版本、Minecraft/Forge 接线。
- 工作树中先于本轮的未提交改动（影子采样探针、`V2MetreToE`、诊断只读入口、合成预览阻尼修复）保持不变，见 §7.4。

## 九、Stage 1 执行记录（2026-12-02，审计后追加）

审计后的 Stage 1「骨架统一 + 尺度裁定」已执行（详见 R002 §10.5）：

- **唯一骨架**：`TectonicField` 新增 `Parameters` / `PlateRef` / `PairSample` / `samplePair` / 每板角速度；默认参数保持 2400wu/0.7/500/1000/0，`verifyBaseCore` + `runPlateKinematicsGateProbe` 通过（默认速度 min=0.155/max=1.038 未变）。
- **V2 改接**：`V2InfiniteUpliftField` 消费 `TectonicField.samplePair`；`V2InfiniteTerrain` / `V2InfiniteTileTerrain` 注入生产骨架；响应宽度从压缩的 11.11 格/度改为参考设计尺度 500 格/度。
- **尺度**：用户明确 2026-12-02「1300 格偏小，尺寸未定」；此前“2600 格裁定”是误读，已撤回。开发方推荐 **3600 格（1800wu）**，三档 2400/3600/4800 图见 `build/v2-preview/plate-scale-ab/`，待用户确认。
- **高度**：用户重申 1wu=2 格、世界高度上限默认 **512**、山体峰顶 300+ 允许；当前生产 `WORLD_MAX_Y=320`，切换属接入阶段；V2 预览按 512 折算峰顶约 Y332。
- **tile 缺陷**：3600 格 tile 图出现矩形绿色补丁/直线截断，属 `V2InfiniteTileTerrain` 接缝/填充问题，登记为 Stage 4 必修项；修复前 tile 图不作验收依据。
- **重复层处理**：`V2PlateField`、`PlateCandidate`、`PlateEdge*`、`PlateJunction`、`PlatePair`、`V2PlateTopology`、`BoundaryKinematics`、`V2BoundaryModeAllocator`、`V2PlateCrustField`、`V2PlatePalette`、旧响应原型及依赖它们的旧预览/检查，已从 `v2Preview` 源集排除；文件保留原地作设计历史，说明见 `_archive/terrain-v2/README.md`。Mimosa 禁止 Bash 移动源码，未物理搬移。
- **仍存债**：最近两板配对（H6）留到 Stage 2；V2 的噪声/侵蚀/海岸尚未接生产原语；生产 `sampleE`/缓存/MC 未动。
- **注意**：Stage 1 修改了 `src/main/TectonicField` 与 `build.gradle`（审计轮之后的执行轮），审计正文 §八 的“未修改”仅指审计轮本身。
