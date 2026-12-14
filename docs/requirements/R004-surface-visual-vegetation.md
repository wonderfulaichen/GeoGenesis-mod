---
编号: R004
状态: 实施中（V1 2D / V2A 3D 渲染器 / V2B 小片林 / 生长式形态 / MC 试点接线已落地；游戏内视觉验收进行中）
建立: 2026-12-12
最后核实: 2026-12-13
---

# 地表方块与植被形态系统设计

> **本文是什么**：记录用户 2026-12-12 提出的“地表纹理 + 随机树木”新系统方向。
> **明确边界（用户已纠正）**：
> - **不新建任何方块/物品**，只用现有游戏方块（含 blockstate 变体）。
> - 地表“纹理”指**基于现有方块的材质选择/摆放**（陡坡露石、物质迁移后的砂砾/黏土等），
>   不是新增方块或每格独立贴图。
> - 树木系统指**枝干、树叶方块的摆放形态**更合理；原版树是“竖直原木 + 顶部树叶球”，
>   形态太差，所以要自建形态生成；不是新增树木方块。
>
> **与权威文档的关系**：需求口径以
> [`audit/GeoGenesis-需求对齐基线-20261121.md`](../../audit/GeoGenesis-需求对齐基线-20261121.md)
> 为准；地表过程见 [`R003`](stage2-surface-processes.md)；本文只记录视觉/植被增量。
> 与旧规则冲突时，本文只登记冲突与选项，不擅自覆盖。

---

## 〇、目标与硬边界

1. **地表方块系统**：
   - 陡坡露石、岩层/岩性可见；
   - 物质被物理迁移后，地表方块随之变化（砂/砾/粉砂/黏土、沉积区、冲刷区）；
   - 气候（温度/湿度/降水）、水（河/湖/海）、坡度共同决定方块选择；
   - **只用现有原版方块 + blockstate 变体**，不新增方块/物品。
2. **植被/树木形态系统**：
   - 随机但符合生态的树木生成；
   - 形态真实：主干锥度/倾斜、分枝、冠层、根系、枯枝、年龄差异；
   - **用现有原版原木/树叶/根方块摆放**，通过布局而不是新增方块来表现形态；
   - 原版树 feature 的固定形态不够用，需要自建形态生成，不套 vanilla placer。
3. **并行**：侵蚀/气候后处理与地表方块/植被可以两条线并行，但必须共享同一套
   `SurfaceTile`/`Cell` 状态，不能另造地形、气候或侵蚀。
4. **3D 树木预览**（2026-12-13 已确认）：纯 Java 软渲染，单树检查器 + 小片林；
   `runPreview` 与游戏内 `GeoGenesisConfigScreen` 共用同一渲染器。详见 §八。

> ⚠ **对上一轮回答的纠正**：把目标缩成“vanilla block palette + vanilla tree placer”
> 是理解太表象；提出新增方块/纹理方案更是跑偏。本文只在**现有方块**内设计
> “选什么方块、怎么摆”，不新增内容。

---

## 一、现状与为什么原版不够

### 1.1 项目已有

- `SurfaceMaterial`：`regolithBlocks / sand / silt / clay / gravel`（B 阶段材料状态）。
- `StratumField`：岩层/岩性；`RockType` 提供抗蚀性与岩性身份。
- `ErosionEngine`：`delta`（侵蚀/沉积）、`regolith` 消耗、`cascade`；P1 诊断已有
  `spawnAllLand/flatDeposit/terminalDeposit`。
- `SurfaceTile`：`groundY/E`、材料、气候、`waterKind`、`channel/lake/sea` 掩膜。
- `VanillaDecorationFilter`：目前只剔除 9 个岩块团块 + 可选 18 个原版金属矿；
  **没有接管树木**。

### 1.2 原版的限制（不是“不能用”，是“形态/选择太粗”）

- **地表方块**：原版方块够用，但默认生成很少按坡度/材料/水做细分；
  陡坡往往还是草/土，沉积区没有砂砾/黏土分选。问题在**选择规则**，不在缺方块。
- **树木**：原版 `TreeFeature` + 固定 trunk/foliage placer，形态基本是
  “竖直原木 + 顶部树叶”，分枝/锥度/冠形变化很小。
  ⇒ 需要用现有原木/树叶方块做**自定义摆放**，而不是只换 placer 参数。
- **树木方块边界**：树木只能用**树木方块**——原木/木头/树叶（红树可加
  `mangrove_roots`）；**不得用台阶/楼梯/栅栏/圆石/泥土/砂岩等非树木方块**
  去拼枝干或树冠。斜枝只能用**整块原木的阶梯式摆放**，不是楼梯方块。
- **blockstate 能力**：原木 `axis`（X/Y/Z）、树叶 `distance/persistent`、
  雪 `snowy`；不使用台阶/楼梯的 `half/shape` 之类。原木不能任意角度旋转，
  所以树枝只能是轴向段 + 阶梯式整原木，不做斜模型。

### 1.3 项目旧约束（继续遵守）

- 2026-09-16 用户约束：**不新建任何方块/物品**。
- 本文所有方案都只使用原版方块；不讨论新增方块/纹理路线。

---

## 二、地表方块系统

### 2.1 输入状态（只读契约）

视觉系统只消费生产输出，不自己重算地形/气候/侵蚀：

| 字段 | 来源 | 用途 |
|---|---|---|
| `groundY / groundE` | `SurfaceTile` | 坡度、坡向、海拔 |
| `slope / aspect` | 由 groundY 差分得到 | 陡坡露石、阳坡/阴坡 |
| `regolithBlocks` | `SurfaceMaterial` | 风化层厚度；薄层露岩 |
| `sand/silt/clay/gravel` | `SurfaceMaterial` | 沉积物类型/分选 |
| `rockTypeId / rockLayer` | `BaseColumn` / `StratumField` | 露岩颜色/岩性 |
| `temperature/humidity/precipitation` | `SurfaceTile` | 土壤/植被/雪线/干旱 |
| `waterKind/channel/lake/sea` | `SurfaceTile` | 水床、河岸、湖岸 |
| `delta / depositionMask` | `ParticleTile`（P1） | 冲刷/沉积区 |
| `material transport` | 已接：W1-B 粒度沿程分选（`grainTransport`，随后处理阶段默认开） | 砂/粉砂/黏土真实搬运 |

> **依赖（2026-12-13 更新）**：物质物理迁移已由 W1-B 粒度账本（ SoilMachine 型携带/分选/
> 写回，`ErosionEngine`/`GrainTracker`）落地，材料落地由 S2.5d `SurfaceCover` +
> `GeoGenesisGenerator.coverBlock` 映射到原版表层方块，二者均随后处理阶段默认开。
> R003 S2.5d 的方块层实测见该文档；本文下面的分类/形态方案仍需按此真实材料输入复核。

### 2.2 地表分类与现有方块映射（建议）

| 类 | 判据（建议） | 现有方块（只选原版） |
|---|---|---|
| `CLIFF` 露岩/峭壁 | 坡度高、regolith 薄、硬岩 | `stone` / `deepslate` / `granite` / `diorite` / `andesite` / `tuff` / `calcite` / `basalt` / `blackstone` / `sandstone` / `red_sandstone` / `terracotta`（按 `rockType` 与气候） |
| `SCREE` 岩屑坡 | 陡坡脚、粗粒、gravel 高 | `gravel` / `stone` / `andesite` / `tuff` / `blackstone` |
| `ALLUVIUM` 冲积 | 低坡、河道/湖岸、delta>0 | `sand` / `red_sand` / `gravel` / `clay` / `mud` / `packed_mud` / `dirt` / `coarse_dirt` |
| `SOIL` 土壤 | 稳定缓坡、湿润、regolith 厚 | `grass_block` / `dirt` / `podzol` / `mycelium` / `moss_block` |
| `DRY` 干旱 | 低降水、高温 | `sand` / `red_sand` / `coarse_dirt` / `terracotta` |
| `SNOW/ICE` 寒冻 | 低温/高海拔/雪线 | `snow_block` / `powder_snow` / `ice` / `packed_ice` / `blue_ice` |
| `WATER_BED` 水床 | channel/lake/sea | `sand` / `gravel` / `clay` / `dirt` |

- 分类阈值必须 **smoothstep 渐隐**，不能硬切换（项目铁律 4）。
- 同类内部用材料比例/局部噪声做**方块混合**，不是单一色块。
- blockstate 变体只用于自然状态：原木 `axis`、雪 `snowy`、树叶 `distance/persistent`；
  **不使用台阶/楼梯/栅栏等装饰方块**，也不新增方块。
- 分类必须由物理状态驱动；禁止“为了好看”独立叠一层装饰噪声。

### 2.3 放置规则

- 坡度 → 露岩：坡度越高、regolith 越薄，越倾向 `CLIFF/SCREE`；
  但用 smoothstep 过渡，避免出现“等高线式”硬边。
- 沉积 → 分选：`delta>0`/低坡/水边，按 `sand/gravel/clay` 比例选方块；
  细粒（clay/silt）放低能区，粗粒（gravel/sand）放河道/岸线。
- 冲刷 → 粗化：`delta<0`/高坡，细粒被带走，倾向岩面/砾石。
- 气候 → 土壤/有机/雪：温度/湿度/降水决定 `SOIL/DRY/SNOW`。
- 水 → 水床/岸线：`waterKind`/掩膜决定 `WATER_BED` 与岸线材料。
- **不做**：脱离侵蚀/水/气候的“纯装饰纹理层”；那会变成第二个假地形。

### 2.4 视觉表达的上限

- 现有方块 + blockstate 能表达“类别 + 局部混合 + 层理/朝向”，
  但表达不了“每格独立贴图”。
- 若用户对贴图质量还有要求，只能在现有方块贴图层面做 resource pack
  （仍不新增方块）；这属于资源包/客户端层，不改变世界生成。
- 当前阶段先做**方块选择/摆放**，不把资源包作为前置依赖。

### 2.5 性能与缓存

- 分类/映射按 chunk 批量计算，按 `SurfaceTile` 缓存；
- 不逐格查 Forge 配置；核心保持纯 Java；
- 预览/游戏内用同一分类函数，避免两套口径；
- 地形/侵蚀改产出时升 `CACHE_SCHEMA_VERSION`，视觉缓存单独版本化。

---

## 三、植被/树木形态系统

### 3.1 目标

- 不是“在原版树上加随机高度”，而是**用现有原木/树叶方块做形态摆放**：
  - 主干：高度、锥度、倾斜、分叉；
  - 枝：数量、角度、长度、层级；用原木 `axis` + 阶梯式布局表现斜枝；
  - 冠：形状、层数、密度、偏冠；用树叶簇而不是一个实心球；
  - 根/板根、枯枝、年龄差异；只用树木方块：原木/木头/树叶；
    红树可用 `mangrove_roots`，其余树种不用泥土/圆石等非树木方块；
  - 树种间形态差异明显。
- 生态：树种、密度、聚类、间距、林线、河岸带、干旱/岩石屏障。
- 确定性：世界坐标/seed 驱动，无限世界可复现；不依赖 chunk 生成顺序。

### 3.2 可用原版方块（不新增）

- 原木/木头：`oak/spruce/birch/jungle/acacia/dark_oak/mangrove/cherry` 的
  `log/wood`；**不用 `stripped_*` 做活树/枯枝**（那不是自然生成方块）。
- 树叶：对应 `leaves`（含 `azalea_leaves/flowering_azalea_leaves`）。
- 根/基座：只用树木方块——红树用 `mangrove_roots`；其他树种用基部原木，
  不用 `rooted_dirt/mud/moss_block` 这些非树木方块。
- 枝干角度：原木只能 `axis=X/Y/Z`，斜枝用**阶梯式水平/竖直原木段**；
  不用新方块，也不做任意角度模型。

### 3.3 生态选择（输入）

| 因子 | 来源 | 作用 |
|---|---|---|
| 温度/湿度/降水 | `SurfaceTile` | 树种适宜度、阔叶/针叶、干旱 |
| 海拔/坡度/坡向 | groundY 差分 | 林线、陡坡裸岩、阳坡 |
| 土壤粒度/regolith | `SurfaceMaterial` | 肥沃度、扎根深度 |
| 离水距离/水掩膜 | `SurfaceTile` | 河岸带、湿地 |
| 竞争/间距 | 局部邻域 | 密度、聚类、抑制 |

建议输出：树种表 + 适宜度曲线 + 密度函数 + 最小间距 + 聚类噪声 + 边缘衰减。

### 3.4 形态生成（阶段 A：静态骨架）

- 按 `TreeStage`（SAPLING / YOUNG / MATURE / OLD）参数化：高度、冠幅、干宽（成树/老树才用
  2×2）、分枝数、叶稀疏度、枯枝概率；老树更高、冠稀疏、部分枝为枯枝（只放原木不挂叶）。
- 每棵树用 **确定性 grammar**：
  `seed = hash(worldX, worldZ, species)`；
  参数：`height, taper, leanX/Z, branchCount, branchAngle, branchLength,
  canopyLayers, canopyRadius, rootFlare`。
- 主干：竖直原木段；倾斜用阶梯式（每 N 格水平偏移 1 格）。
- 分枝：从主干不同高度出发，水平/竖直原木段组合；末端放树叶簇。
- 冠层：多个树叶簇/层，边缘稀疏，避免实心球。
- 根：基部原木；红树可用 `mangrove_roots`；其他树种不用泥土/圆石。
- 枯枝/老干：只用普通原木（不用 `stripped_*`），少量或不生成。
- 跨 chunk：树冠/枝可能跨边界；用 feature 的放置半径或世界坐标写入，
  保持边界两侧一致；禁止按 chunk 随机切断。
- 性能：每棵树 O(枝/叶节点数)，按 chunk 预算；不做全局光照/竞争迭代
  （除非后续确认；阶段 B 的生长式见 §3.6）。

### 3.5 放置与兼容

- 若替换原版树：必须扩展 `VanillaDecorationFilter` 移除对应 `minecraft` 树特征，
  或只在新群系/新 feature 中加；否则双生成。
- `applyBiomeDecoration` 当前委托 `super`；自定义树必须进入
  `BiomeGenerationSettings`（代码或 datapack），不能靠重写整个装饰循环。
- 新群系/新 feature 需复核 `VanillaDecorationFilter` 的岩块团块过滤仍覆盖。
- **生存标准（硬约束）**：树叶必须像原版一样可 decay——
  用 `distance`（按到最近原木的距离，1..7）、`persistent=false`；
  树干被砍后树叶自然消退并掉树苗/木棍；不能整树 `persistent=true`。
  叶簇必须保证在存活时距最近原木不超过 decay 距离，否则树自己会落叶。
- **生存标准（硬约束）**：所有方块必须是正常生存方块（正常掉落、可砍伐、
  无 block entity/自定义 renderer）；树枝必须连回主干，不允许悬空原木段；
  除红树外不替代水/泥土/石头等非树木方块。
- 树木生成不能改地形高度/水面/气候；只读 `SurfaceTile`。

### 3.6 形态生成路线（已确认：C→B，2026-12-13）

- **阶段 A（先做）**：静态程序化骨架——每棵树按生态 + 参数化 grammar 一次生成，
  成本可控、确定性好、先保证布局/落块/预览链路跑通。
- **阶段 B（再做）**：生长式离线生成（参考 TinyEngine 程序 6 的「营养流 + 二叉分裂」，
  见 §8.3）。关键区别：**一次性长成，不引入时间轴**——`feed` 从根分配、长度/半径随
  深度衰减、超阈值分裂、分裂方向由「后代叶重心 + 噪声」决定；仍然是
  `seed = hash(wx, wz, species)` 的确定性纯函数。
- **不做**：光照竞争/土壤水/年龄演替的时间轴生长模拟——需要邻域迭代与跨 tick 状态，
  与无限世界/流式冲突。
- **方块化改造（阶段 B 必须做）**：连续方向量化成**轴向阶梯原木**；粗干用 2×2 原木
  （仅深色橡木/云杉/丛林大树）；叶簇只挂末梢；布局完成后统一 BFS 算 `leafDistance`。

### 3.7 树布局契约（冻结项）

预览、V1 探针与 MC feature **必须消费同一个**布局实现，禁止预览/生产两套（规则 10）：

```java
// 纯 Java，worldgen/surface/visual
public interface TreeLayout {
    TreeSpecies select(SurfaceVisualInput ground);
    double density(SurfaceVisualInput ground);
    default TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed) {
        return layout(ground, species, seed, TreeStages.select(ground, seed));
    }
    TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed,
                         TreeStage stage);
}

public record TreePlacement(int anchorWx, int anchorWz, TreeSpecies species,
                            TreeStage stage, int baseY,
                            List<TreeBlock> blocks, TreeStats stats) {}

// 原木 leafDistance = 0；树叶为 BFS 到最近原木的 6 邻域步数（1..7）
public record TreeBlock(int x, int y, int z, String block, String axis, int leafDistance) {}
```

- `leafDistance` 在**布局层**算好（`persistent=false`），落块层只消费，不再自行计算。
- 跨 chunk：由应用层放置器遍历「可能影响该 chunk 的树锚点」（按最大冠幅/树高外扩），
  逐棵布局后裁剪到 chunk；禁止按 chunk 随机切断。
- 树种选择与密度也属于布局层；feature 不再单独判断。
- 阶段 A 的静态实现与阶段 B 的生长实现都实现同一 `TreeLayout`，替换时不动上层。
- **连通性硬校验**：`runTreeConnectivityProbe`（8 树种 × 4 阶段 × 12 样本）要求每个树方块
  （叶/枝/根）都能经 6 邻域走到主干，且叶 `leafDistance∈[1,7]`；不满足即非零退出。

---

## 四、并行工程

### 4.1 两条线

| 线 | 负责 | 不负责 |
|---|---|---|
| **A 核心后处理** | `ErosionEngine`、`ParticleTile`、`ProcessRuntime`、`CellGenerator`、气候 | 地表方块选择/树木摆放 |
| **B 视觉/植被** | 地表分类 → 原版方块映射；树种生态/形态/放置；预览 | 改地形/侵蚀/气候公式；另造数据源 |

### 4.2 只读契约

`SurfaceVisualInput`（`worldgen/surface/visual/`，纯 Java）已落地，从 `SurfaceTile` 逐格适配：
- 已接字段：`groundY/E、slope/aspect、regolith、sand/silt/clay/gravel、rockTypeId/rockLayer、
  temperature/humidity/precipitation、snowLineE、waterDepth/waterKind、channel/lake/sea、nearWater`；
- 待 A 线补：`delta`（P1 冲刷/沉积，当前只在 `ParticleTile` 内）、`channel/lake` 掩膜
  （水文尚未写回 `SurfaceTile`，当前恒 false）；
- B 线只依赖该接口，不自己重算地形/气候/侵蚀；需要新字段时先在契约登记，由 A 线在
  现有引擎内补。
- 树布局契约见 §3.7（`TreeLayout`/`TreePlacement`/`TreeBlock.leafDistance`），同样由
  预览与 feature 共用。

### 4.3 Git / 工作区（2026-12-13 现状）

- 视觉线分支：`feature/surface-visual`，worktree `.zcode/.zcode/worktrees/022c/GeoGenesis-mod`，
  基点 `redesign/terrain-v2` @ `b8c59364`；
- B 线改 `worldgen/surface/visual/**`、`client/preview/**`、应用层材料/群系映射、装饰 feature；
  **不改** `worldgen/erosion`、`worldgen/process`、`BaseWorldSampler`；
- A 线（`SurfaceTile` 补 `delta`/水文掩膜/`snowLineE` 等）在现有引擎内做，B 线不碰；
- 合并顺序：契约定稿 → 3D 预览工具 → 生长式 B → A 线 P1/P2 落定 → 视觉线在新 P 上重验；
- A/B 隔离：视觉开关不能改地形、气候、海陆分布、水面（用户规则 9）；
- 缓存：A 线地形产出变化升 schema；B 线预览缓存独立版本。

---

## 五、已确认的取舍（2026-12-13）

1. **树木范围**：V3 之前不接 MC；接入时先做 **1~2 个群系试点**，不一次替换全部原版树。
2. **树种映射**：先按 §3.3 的气候/水/海拔默认表；V1 预览出图后按观感迭代。
3. **树叶 decay**：已定——`distance` 1..7、`persistent=false`；树干被砍后交给原版
   decay 机制自然落叶/掉树苗，不自建掉落逻辑。
4. **形态生成**：已确认 **C→B**（先静态骨架，再生长式离线；不做时间轴生长），见 §3.6。
5. **首批试点窗口/群系**：V3 再定；V1/V2 的窗口坐标可配（探针/预览参数），
   优先选有陡坡+河谷+多气候的窗口便于目检。

---

## 六、实施阶段（2026-12-13 已确认顺序）

- **V0（本文）**：方向、契约、方块映射表、树种/形态表。✅ 完成。
- **V1 纯 Java 2D 预览**：从生产 `SurfaceTile` 读状态，输出地表方块分类/树种分布/树形剖面；
  不启 MC。🔨 草稿已起（`SurfaceVisualProbe`）。
- **V1.5 契约冻结 + 生长式 A/B**：✅ 契约与 `LeafDistances` 已落地；`GrowthTreeLayout`
  为默认（分枝/二级枝/末梢叶簇/2×2 巨树/板根/云杉顶尖），`-Dgeogenesis.treeLayout=static`
  回退 `StaticTreeLayout`；树种尺寸上调到 14~38 格，密度按冠幅下调（3/R）。
- **V2A 3D 单树检查器**：✅ 已落地（`VoxelScene` + `SoftRenderer` + `TreePreviewWindow`；
  `runPreview` 底部「树木 3D」按钮 / `T` 键；可旋转/缩放/R 重生成/1-8 切树种；
  诊断 `runTree3DProbe` 出 4 树种 × 4 视角 PNG）。
- **V2B 小片林 + 配置屏**：✅ `runPreview` 内「单树 / 小片林」切换：小片林异步加载
  生产 `SurfaceTile` 的 24 格窗口（地形柱体 + 树群），`WASD` 换邻 tile、`R` 重载；
  诊断 `runForest3DProbe` 出 PNG。✅ 游戏内：`GeoGenesisConfigScreen`「显示」页新增
  「树木 3D 预览」按钮 → `Tree3DPreviewScreen`（同一 `SoftRenderer`，DynamicTexture
  按需重绘；拖拽/滚轮/`1-8` 树种/`G` 阶段/`R` 重生成）。
- **V3 MC 试点**：✅ 已接线（2026-12-13）。`GeoGenesisGenerator.applyBiomeDecoration` 在
  原版 `super` 之后调用 `placeCustomTrees`；试点群系 `forest` / `birch_forest` 由
  `VanillaDecorationFilter` 精确剔除原版树（`trees_birch_and_oak` / `trees_birch`），
  自研树用同一 `TreeLayout`/`TreePlacementScanner` 接管。
  **放置按原版顺序**：锚点只扫当前 chunk（每棵树只放一次，天然无重复），基高取
  **最终高度图**（`WORLD_SURFACE`，水文雕刻之后）；树冠/枝允许跨 chunk 写入
  （FEATURES 的 `WorldGenRegion` 半径内），不做"整棵树塞进同一 `SurfaceTile`"的限制，
  因此没有 tile 边界无树带。`SurfaceTile` 只用于树种生态输入。
  落块用原版 log/leaves，树叶写 `distance` 1..7 + `persistent=false`，满足 decay 硬约束。
  默认随后处理阶段开；`-Dgeogenesis.customTrees=false` 或 `erosionEnabled=false`
  时退回原版树（过滤与落块同源）。
- **V4 扩展/整合**：树种/群系/方块映射扩展；性能、缓存；与侵蚀 P1/P2 最终地形重验。

> 顺序相对早期建议有一处调整：**3D 渲染器先于生长式**——渲染器是形态迭代的工具，
> 先做出来，B 阶段每次改动都能立刻看 3D 效果。

---

## 七、验收

- **不新增方块/物品**；只用现有原版方块与 blockstate。
- **树木只用树木方块**：原木/木头/树叶（红树可加 `mangrove_roots`）；
  不得用台阶/楼梯/栅栏/圆石/泥土/砂岩等拼枝干或树冠。
- **生存标准**：所有方块正常掉落、可砍伐；树叶按 `distance` 自然 decay、
  砍树干后掉树苗/木棍；树枝连回主干，无悬空原木；无 block entity/自定义 renderer；
  除红树外不替代水/泥土/石头等非树木方块。
- **地表只用完整自然地形方块**；不用台阶/楼梯/栅栏等装饰方块。
- 视觉系统不得改地形、气候、海陆分布、水面；A/B 只允许视觉层差异。
- 同一 seed/坐标确定性；跨 chunk 树冠/地表分类一致。
- 生产路径：预览/游戏内使用同一 `SurfaceVisualInput` 与分类函数。
- 性能：按 chunk 预算；不允许逐格全局统计/邻域迭代（除非后续明确）。
- 地表分类必须能追溯到 `SurfaceTile` 的物理字段，不能是独立装饰噪声。
- **单一实现**：预览、V1 探针、游戏内 3D 与 MC feature 共用同一 `TreeLayout` 与地表分类
  函数；预览不得另造树生成/分类（规则 10）。
- `leafDistance` 由布局层给出（1..7），落块层不重算；预览与实机逐格一致。
- 3D 预览不得改地形/气候/水面；A/B 只允许视觉层差异。

## 八、3D 树木预览（2026-12-13 已确认）

### 8.1 技术选型

- **纯 Java 软渲染**（z-buffer + 方块面），零新依赖，输出 `BufferedImage`；
  不做 JavaFX/LWJGL（依赖重、集成复杂）。
- 方块面剔除：6 邻域内部面不画；透视（单树）与伪等距（小片林）两种相机；
  方向光 + 环境光；阴影 V1 不做实时 shadow map，后续可加地面平面投影。
- 性能边界：单树 <1k 方块；小片林 8×8 格约 10 万面。**静止缓存、交互重绘**，
  不做每帧重算。

### 8.2 接入点

- `runPreview`：`TerrainPreview` 新增「树木 3D」视图模式（复用现有输入/相机交互）；
- `GeoGenesisConfigScreen`（游戏内配置屏）：同一渲染器输出 `BufferedImage` →
  `NativeImage` 纹理显示；只在参数/交互变化时重绘，不能每帧（MC 主线程预算）。
- 数据只读生产 `SurfaceTile` + §3.7 的 `TreeLayout`；不重算地形/侵蚀/气候。

### 8.3 参考项目与借鉴边界

- **TinyEngine 程序 6**（C++/OpenGL）：营养流 + 二叉分裂、叶密度方向、末梢叶粒子、
  正交投影 shadow map。仓库根目录 **无 LICENSE 文件** ⇒ 只借鉴算法思想，不复制代码/资源。
  - 已落地借鉴：末梢叶簇（hash 确定偏移）、**shadow map → 预览地面投影阴影**；
  - 待落地借鉴：`feed/conservearea` 的枝条主次分配（主枝长、次枝短）、
    `leafdensity` 的方向避让、`taper` 的等效（末端短枝 + 小叶簇）。
- **territory**（C++/OpenGL3，MPL 2.0，资源目录不开放）：体素世界 + SimpleHydrology；
  - 已落地借鉴：3D 预览的相机/缩放/视图交互；**透视/伪等距切换、DDA 拾取、两点剖切、
    视锥剔除、共面贪心合并**（均扩展现有 `SoftRenderer`/`VoxelScene`，不另造渲染器，见 §8.5）；
  - 树/叶颜色参数化受「不新增方块/不改材质」约束，只能在树种/阶段/密度上表达。
- **观感上限**：方块树 ≠ 粒子树。形态可以接近，质感必然方块化；不新增方块/不把
  resource pack 作为前置依赖。

### 8.4 交互

- 单树检查器：拖拽旋转、滚轮缩放、`R` 重生成、`1-8` 树种、`G` 阶段；
  左键拾取（坐标 + 树种/阶段/干叶）、右键两点剖切（A→B，`C` 清除）、`O` 正交/透视；
- 小片林：拖拽/滚轮、`WASD` 邻 tile、`R` 重载；左键拾取（地表分类/树种/水面/阴影）、
  右键两点剖切、`O` 正交、`C` 清除；
- 游戏内配置屏复用同一交互映射（同一 `SoftRenderer`）。

### 8.5 预览增强（2026-12-15，借鉴 territory，扩展现有渲染管线）

- **运行层**（纯 Java：`SoftRenderer` / `VoxelScene` / 场景工厂）：
  - **共面贪心合并**：替换逐方块 6 面循环，同色同平面合并矩形；OAK 成树 1700→618 面，
    小片林 27296→9348 面；
  - **视锥粗剔除**：方块中心完全在视锥外（含方块对角线余量）才跳过，保守不裁可见像素；
  - **剖切盒 `ClipBox`**：盒内方块不绘制且对相邻面视为空气（可看树冠内部/地形剖面）；
  - **DDA 射线拾取 `SoftRenderer.pick`**：屏幕坐标反投影 + 体素步进，返回首个实体方块
    （参考 territory `View::intersect`）；
  - **正交/透视**：沿用已有 `Camera.ortho`，新增 `Camera.withOrtho` 保持画面比例；
  - `VoxelScene.tags`：方块标签（树种/阶段/干叶、地表分类、水面、阴影），只供拾取显示。
- **应用层**（只做输入与显示）：`TreePreviewWindow`（单树）/ `Forest3DPanel`（小片林）/
  `Tree3DPreviewScreen`（游戏内）接左键拾取、右键两点剖切、`O` 正交、`C` 清剖切，状态栏显示结果。
- **2D 地形渲染口径**：沿用既定 `TerrainStripePngProbe.hillshade` / `V2PreviewPainting.hypsometric`
  规则（测高配色 + 法线光照 `(−0.5,−0.3,1)` + relief 陆 0.35/海 0.22 + 海岸描边 `0x1A2E3A`
  + 真实块距梯度），不另造配色。
