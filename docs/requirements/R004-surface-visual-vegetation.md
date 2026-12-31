---
编号: R004
状态: 实施中（V1 2D / V2A 3D 渲染器 / V2B 小片林 / 生长式形态已落地；地表视觉分类器与全群系自研树已接 MC 世界生成；配置屏树木页含内嵌 3D 缩略图；2026-12-21 树形/叶簇/青年树/底部叶/预览 i18n 验收；2026-12-27 分枝像素线/叶簇末端/树顶/树底修复（§8.18）；2026-12-28 坡度/湿地高度/风蚀暴露修订（§8.21）；气候两极化/水潭同源/湖泊可见深度（§8.22）；湖泊河流汇入规则纠偏（§8.23））
建立: 2026-12-12
最后核实: 2026-12-28
---

# 地表方块与植被形态系统设计

> 最近变更索引：§8.13 实机接线收尾 → §8.14 配置面板/性能/缓存重构 → §8.15 树木 3D 预览与性能优化 → §8.16 树形/叶簇/青年树/预览 i18n 修订（2026-12-21）→ §8.17 湖泊双层渲染（2026-12-24）→ §8.18 分枝像素线/叶簇末端/树顶/树底修复（2026-12-27）→ §8.19 树形态/2×2 投影修复（2026-12-28）→ §8.20 填水缺口/树距/材质分层（2026-12-28）→ §8.21 坡度/湿地高度/风蚀暴露（2026-12-28）→ §8.22 气候两极化/水潭同源/湖泊可见深度（2026-12-28）→ §8.23 湖泊河流汇入规则纠偏（2026-12-28）；旧 §8.12.4 为其之前的 HUD/种子框修复记录。

> **本文是什么**：记录用户 2026-12-12 提出的“地表纹理 + 随机树木”新系统方向。
> **明确边界（用户已纠正）**：
> - **不新建任何方块/物品**，只用现有游戏方块（含 blockstate 变体）。
> - 地表“纹理”指**基于现有方块的材质选择/摆放**（陡坡露石、物质迁移后的砂砾/黏土等），
>   不是新增方块或每格独立贴图。
> - 树木系统指**枝干、树叶方块的摆放形态**更合理；原版树是“竖直原木 + 顶部树叶球”，
>   形态太差，所以要自建形态生成；不是新增树木方块。
>
> **与权威文档的关系**：需求口径以
> [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../../audit/geology/GeoGenesis-需求对齐基线-20261121.md)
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
- 2026-12-17 已核对：`channel/lake/sea` 掩膜、水位/水深已由水文写回
  （`GeoGenesisTerrain.writeSurfaceWater`），雕刻/沉积后的 `groundY/groundE` 也回写到
  `SurfaceTile`（`writeSurfaceGround`）；`nearWater` 支持 `TileLookup` 跨 tile 只读查询；
  `delta` 仍未作为独立沉积量字段暴露（`ALLUVIUM` 仍以低坡+近水+细粒近似，provisional）；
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
- **V3 MC 接线**：✅ 2026-12-13 首接试点；**2026-12-17 用户反馈实机仍是原版树后已扩为全量**：
  `GeoGenesisGenerator.applyBiomeDecoration` 在原版 `super` 之后调用 `placeCustomTrees`；
  `VanillaDecorationFilter` 现在覆盖 26 个原版有树群系并剔除全部 21 个原版 `trees_*`
  placed_feature（此前仅 `forest`/`birch_forest` + 2 个特征），自研树用同一
  `TreeLayout`/`TreePlacementScanner` 接管；`SurfaceTile` **只读已完成缓存**，未命中跳过（禁止 `surfaceAt` 在区块生成线程补建，避免卡死）。
  （已生成的旧区块不会回溯改树，需新世界或未生成区块。）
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

### 8.6 方块级地形 3D（2026-12-15，补「粗 3D → 方块级」）

- **运行层** `BlockTerrainSceneFactory`（纯 Java，复用 `VoxelScene`/`SoftRenderer`）：
  - `SurfaceTile` 的每个 wu 格按 `cellBlocks × cellBlocks` 拆成 1 方块柱；柱顶高度用相邻格
    `groundY` 双线性插值后取整，坡面呈 MC 阶梯，不再是一格一块平板；
  - 地下：表土 2 层（按地表类别取 dirt/sand/coarse_dirt/gravel）+ 岩性（`rockBlock`），
    越深越暗且每 4 格一条水平明暗带，剖切后能读出层理；
  - 水面按实际 `waterSurfaceY` 填充（浅水补 1 格），水面/水体分色；树沿用生产
    `TreePlacementScanner` + `TreeLayout`，直接 merge 进同一场景。
  - 实测（5000,-5000）：24 格窗口 34,150 方块 / 7,297 面 / 装配 66ms；
    32 格窗口 84,362 方块 / 12,376 面 / 装配 101ms。
- **应用层** `BlockPreviewPanel`：`SwingWorker` 异步加载生产 tile；窗口 16/24/32 格（`-`/`=`）、
  `WASD` 平移窗口、拖拽旋转、滚轮缩放、左键拾取（地表分类/表土/地下 depth/岩性/水面/树）、
  右键两点剖切、`O` 正交、`C` 清除、`R` 重载；状态栏显示窗口坐标/方块/面/Y 范围/加载与渲染耗时。
- **接入**：`TreePreviewWindow` 第三视图「方块地形」；`TerrainPreview` 底部「方块 3D」按钮
  + **画布双击定位**（2D block 坐标 ÷ `horizontalScale` → wu，交给生产 tile 加载器）。
  游戏内配置屏仍从「树木 3D」进入同一窗口切换视图，不新增 MC 主线程负载。
- **探针**：`runBlockTerrainProbe -PprobeArgs="cx,cz,size,px"` 输出
  `build/blockterrain/block_terrain{,_ortho,_cut}.png` + `summary.txt`；自检 pickCenter 命中、
  剖切面数必须低于全量面数，否则非零退出。

### 8.7 2D 俯视渲染升级（2026-12-15，对齐 2026-11-03 定稿渲染器）

> 起因：此前误用 `TerrainStripePngProbe.hillshade` 的 `hypoColor`（e 归一化、浅蓝岸线），
> 不是用户定稿的「青色水面色带渲染器」。定稿见
> [`handoff/handoffs/GeoGenesis-20261103-final.md`](../../handoff/handoffs/GeoGenesis-20261103-final.md) §4.1
> 与 `tools/cmp-render-versions.py`。

- **唯一配色** `HypsoPalette`（主源集）：
  - 按**世界高度 Y（方块）绝对分档**：`STOPS = [-64, 0, 50, 62.999, 63, 95, 150, 220, 320]`，
    `COLORS = [(12,37,72), (24,64,102), (42,103,135), (90,175,182) ← 62.999 青色浅滩,
    (73,123,69), (119,150,85), (148,128,93), (153,150,140), (245,245,245)]`；
  - `Y=62.999` 青色 `(90,175,182)` 是定稿视觉签名，`Y=63` 立刻切陆地绿；
    海岸线由色阶硬切换表达，**不另画暗色描边**；
  - 探针、2D 地图渲染、`GeoPalette` 图例 LUT 全部调用它。
- **唯一渲染器** `TerrainMapRenderer`（纯 Java，零 MC 依赖）：
  - 游戏内 `PlanePainter` 与独立 `TerrainPreview` 都调用同一 `paint(...)`；
    两者只提供像素源（chunk 缓存 / `ProgressiveSampler` 网格）、可选叠加层和写入目标；
  - 颜色、光照全部在渲染器内部完成；游戏内只保留过滤/选中/细胞边界/tile 边界叠加回调；
  - `MapRelief` 与定稿同式：法线 `(−dh/dx, 1, −dh/dz)`、光源 `(−0.5,−0.35,1.0)`、
    `lit = clip((−gx·Lx − gz·Lz + Lz)/sqrt(gx²+gz²+1),0,1)`、
    亮度 `0.42 + 0.72·lit`；高度直接用 `c.height`（Y 方块）；
    1:1 精确档**不平滑**，只有缩小视图（`blocksPerPixel > 1`）才做 3×3 抗锯齿；
  - 大范围档与精确档只是像素源不同，**输出同源**；原先大范围档无阴影的问题一并消失。
- **验证**：`runPreviewMapProbe` 直接调用 `TerrainMapRenderer`：
  - `build/previewmap/elevation.png`（大范围 `ProgressiveSampler`，2048 格）：
    出现定稿的青色浅滩环 + 深蓝海 + 绿/褐陆地 + 地形阴影；
  - `build/previewmap-precise/elevation.png`（`precise` 参数，游戏内同一 `getChunkCells` 链，
    256 格）：平滑无阶梯/无横纹；
  - 探针进程无 Forge Bootstrap 时 BIOME 图层跳过（依赖 MC 注册表），其余图层 PASS。


### 8.8 配置面板完善（2026-12-15，参考 yardsite / FreeTerraForged / wegener）

- **说明页签（wegener 手册式）**：新增 `GuidePanel` + `PanelLayout.Tab.GUIDE`，4 页分页正文
  （总览 / 参数页导览 / 预览操作 / 数据与缓存），页底「前往：<页签>」按钮直接跳转；
  不新增配置键，`ConfigPanelCoverageProbe` 保持 PASS。
- **群系调色（yardsite 式）**：`BiomesPanel` 选中群系后显示调色编辑器——原色/现色 swatch、
  R/G/B 三条可拖条、「恢复原色 / 全部恢复」；颜色实时写 `GeoPalette.biomeColorOverrides`
  并 `forceRefresh`；`BiomeColorStore` 按 ordinal 持久化到
  `config/geogenesis/biome_colors.json`（开发环境 `run/config/...`），只影响预览/沙盘。
  `BiomeEntryWidget` 改为渲染时读实时颜色；`GeoPalette.discrete/colorForBiome` 优先取覆盖色。
- **重置视角（yardsite 式）**：`PreviewDisplay.resetView()` 回中心/1:1，沙盘同时复位相机；
  「显示与色带」页新增按钮行（`ROW_COUNT 9→10`）。
- **语言键补漏**：扫描 `client/**` 引用的 168 个 `geogenesis.*` 键，补上此前缺失的
  `display.tree3d(.tooltip)`（旧版界面会直接显示 key）与新增 `display.reset_view(.tooltip)`。
- 验证：`compileJava compileDiagnosticsJava` 通过；`runConfigPanelCoverageProbe` PASS。

### 8.9 后处理预览补全：悬停信息 / 风场 / 树木生成配置（2026-12-15）

> 起因：用户指出「预览画面的悬停信息显示功能呢？」并进一步要求预览温度、湿度、风向等
> 后处理内容，以及树木生成配置 + 3D 预览。核查发现悬停并非没写，而是**在配置屏里从未被调用**。

- **悬停信息丢失的根因（真实 bug）**：`PreviewDisplay.drawHoverInfo` 只在
  `if (standaloneHud)` 块内调用；配置屏 `setStandaloneHud(false)` 后平面视图不再画悬停。
  ⇒ 新增 `PreviewDisplay.drawPlaneHover(...)` 公开出口，由 `GeoGenesisConfigScreen`
  在「未被导航栏/内容面板盖住」的地图区域调用；沙盘常驻浮层继续走 `SandboxHud`。
- **悬停内容补全**（`HoverLines`）：坐标/群系/地形类型、温/湿/大陆性、**降水**、纬度、起伏、
  **风向/风速**（八方位 + 归一化风速）、湖泊；Cell 尚未入缓存时也显示坐标（Y=—）与风场，
  不再整块消失。`PlanePainter`/`SandboxHud` 共用同一 `HoverLines`。
- **风场预览**（不另造风场）：
  - `CellGenerator.windAt(wu)` 转调 `BaseWorldSampler.windAt → PrecipField.windAt`；
    `GeoGenesisTerrain.windAtBlock(block)` 做块→wu 换算。与降水/侵蚀读同一份 `WindField`。
  - 游戏内「显示与色带」页新增「风向箭头」开关（`PreviewDisplay.showWindArrows`）：
    按屏幕网格采样，箭头指向**风的去向**，长度/颜色随风速；不改变底色与图层。
  - 独立预览（Swing）按 `W` 切换同一箭头叠加，状态栏显示 `风=ON/OFF`；两边都是叠加层，
    不是第二条风场实现。
- **树木生成配置（生产链）**：
  - 新增 4 个 `[BOTH]` 键：`customTreesEnabled` / `treeDensityMul` /
    `treeLineOffsetE` / `treeSlopeLimit`，归入新 `Domain.TREES` 与「树木生成」页签。
  - 核心 `TreeTuning`（纯 Java）持有快照；应用层 `GeoGenesisGenerator.refreshCustomTrees`
    从 `GeoGenesisConfig` 灌入，并在世界加载/点「应用」时刷新。
  - `TreeSpecies` 消费：密度乘倍率（clamp 1）、树线加偏移、坡度上限替换硬编码 0.55；
    默认值（1 / 0 / 0.55）与旧产出逐位等价。
  - `TreesPanel` 由目录驱动渲染 4 行 + 「打开树木 / 方块地形 3D 预览」按钮，
    与「显示与色带」页的树木窗口是同一实现。
- **验证**：`compileJava compileDiagnosticsJava` 通过；`runConfigPanelCoverageProbe` PASS
  （TREES 4 键）；`runConfigKeyGuardProbe` PASS（74 LIVE / 0 UNREAD）；
  `runNavRailLayoutProbe` 13/13 页签 PASS；`verifyBaseCore` PASS（164 文件，TreeTuning 纯 Java）。

### 8.10 配置面板本地化与控制有效性修正（2026-12-15）

> 用户反馈：悬停读数仍是 `temp/hum/cont/precip/lat/relief` 英文缩写；配置面板还有控件没有实际效果（死配置）。

- **悬停文案本地化**：`HoverLines` 改为从语言文件取标签（温度/湿度/大陆性/降水/纬度/起伏），
  英文缩写不再直接暴露；新增风/水体/八方位语言键，末行由裸 `—` 改为「水体：无/河流/湖泊」。
  语言缺失时回退中文，保证界面不会显示裸 key。
- **色带选择恢复有效**：2D 定稿渲染器此前只调用 `HypsoPalette.colorY`，导致「色带」页的科学色带
  选择只改图例、不改地图（死控件）。现在默认仍走定稿 `HypsoPalette` 逐像素精确式；
  用户显式选择其它科学色带时才走 `GeoPalette.colorElevationY` 的当前 LUT，图例与地图同源。
- **色带「重置为默认」**：原实现只触发重绘（几何/色带都不变）。现在真正恢复定稿默认色带
  （`elevation`，青色水面 62.999），并同步列表选中态和预览重画；tooltip 同步改为真实语义。
- **预览标尺三键接通**：`seaLevel/minY/maxY` 原只驱动本面板高度条，`PreviewDisplay` 仍用
  HeightProfile 的字段。新增 `PreviewDisplay.setPreviewHeightScale`，在滑块/标记变化时同步
  预览高度条/图例；仍明确标注「不驱动世界生成」。
- **显示帧时间**：配置屏 `standaloneHud=false` 时该开关此前无消费者；新增非独立 HUD 路径的
  帧时间绘制，开关恢复有效。
- **文案/细节**：诊断页删掉已不存在的高海拔/高起伏阈值警告，改为准确的 profiler 说明；
  缓存统计的 `cells` 改为本地化「格」；`resetHeightBounds` 由空操作改为真正回到 profile 高度界。
- 验证：`compileJava compileDiagnosticsJava` 通过；语言键扫描（客户端 `geogenesis.*` 具体键）
  `zh_cn/en_us` 缺失 0；`runConfigPanelCoverageProbe`、`runConfigKeyGuardProbe`、
  `runNavRailLayoutProbe`（13/13）、`verifyBaseCore` 全 PASS。

### 8.11 高程光照与预设页控件修正（2026-12-15）

> 用户反馈：高程效果与定稿仍有偏差；预设页控件也有 bug。

- **高程光照归一化（根因）**：定稿 `tools/cmp-render-versions.py` 的光向量是
  `(-0.5,-0.35,1.0) / norm`；旧 `MapRelief` 直接用未归一化分量点积 ⇒ 平坦地
  `lit=1.0`（定稿 `0.853`），整体偏亮、山影变浅。
  - 已改为归一化 `LX/LY/LZ`，并按定稿 `np.uint8` 的截断取整；
  - **逐像素验证**：用定稿 `morph-coastal.f64be` 生成图像与
    `height-morph-coastal-d47de74.png` 对比，公式 MAE=0；Java 取整路径 MAE=0.24、
    最大 1 级（肉眼不可辨）。
- **高程图水域叠色**：定稿 PNG 只有 Hypso 色带 + 光照，旧实现额外叠亮蓝河湖线 ⇒ 色差。
  现在默认关闭，并在「显示与色带」页提供「高程图叠加水域」开关（游戏内/独立预览共用
  `GeoPalette.isHydrologyOnElevation`，不再各一套）；需要看水系时可打开。
- **缩小视图平滑**：`TerrainMapRenderer` 不再对 `blocksPerPixel > 1` 自动做 3×3 平滑，
  避免磨钝定稿的沟谷梯度；`MapRelief.smooth` 参数保留给显式调用。
- **预设页种子输入（真实控件 bug）**：
  - 旧实现每帧用当前种子回写输入框，清空/改写时被立刻重置（像“输入框卡死”）；
  - 增加 `lastSeedForBox`：用户编辑时不回写；↻ 随机或收藏行等**外部换种子**时强制同步；
  - `EditBox` 加过滤器，只接受整数（含负号），最长 20 位；
  - **UI 控件**：↻ / ★ 由原生 MC 方块按钮改为面板自绘圆角图标按钮，种子框与按钮间距
    2px→6px（长种子不再贴边）；
  - **输入防抖**：种子值先落字段，停顿 350ms 再重建地形实例（旧实现每敲一位就同步
    `rebuildPreview`，输入长种子会连续卡顿/丢焦点）；「应用/完成」前强制 flush；
  - 参考 FTF：用户预设卡片点击后进入选中态，标题行出现「重命名 / 复制 / 删除」；
    卡片内易误触的 ✕ 已移除。重命名拒绝空名/重名；复制自动避让重名。
- 验证：`compileJava compileDiagnosticsJava` 通过；配置覆盖/键守卫/核心纯度见最终门禁；
  `runPreviewMapProbe` 陆地窗口（`-5000,3000`）仍能出图，青色浅滩/海岸/光照与定稿同式。

### 8.12 配置内容补全：风场页（对照 FTF Climate 分页，2026-12-15）

> 用户指出此前只是在修控件，没有按参考项目补配置内容。本轮按
> `参考/survey/FreeTerraForged-1.21.1/.../PresetEditorPage.java` 的
> 「气候/风与降水同域、每控件有说明」思路，新增真实配置域；不是只加界面。

- **新页「风场」**：6 个键全部 `[BOTH]`，由 `BaseWorldConfigAdapter → WindField.Params`
  注入 `BaseWorldSampler → PrecipField`；降水、侵蚀风蚀、预览风向箭头共用同一份参数：
  | 键 | 默认 | 作用 |
  |---|---|---|
  | `windCoriolisF` | 1.0 | 科氏力，越大风越贴等压线 |
  | `windFrictionAngleDeg` | 25 | 近地面摩擦偏转角 |
  | `windSpeedGain` | 1.0 | 风速增益 |
  | `windItczHalfWidth` | 0.12 | ITCZ 梯度风→地转风过渡半宽 |
  | `windAnomalyAmp` | 0.15 | 天气系统气压异常振幅 |
  | `windAnomalyScale` | 900 | 天气系统空间尺度（频率=1/scale） |
- **默认值不变**：`WindField.Params.defaults()` 的 6 个值与上表完全一致；不拖滑块时
  生产输出逐位不变。预览风向箭头/悬停风速随配置实时变化。
- **参考映射（本轮实际读过的文件）**：
  - FTF `PresetListPage.java`：预设选择/创建/重命名/复制/删除 → 预设页已有选中 +
    重命名/复制/删除；保存当前配置走左侧「保存」；未加 FTF 的 datapack 导出（本项目无产物）。
  - FTF `PresetEditorPage.java` / `Preview2D.java`：种子+随机、缩放、渲染模式、控件 tooltip
    → 种子/随机/滚轮缩放/图层切换/KeyText 已对应。
  - wegener `GeologyHandbookScreen.java`：分页手册 + 目录跳页 → `GuidePanel` 已对应。
  - **不照搬** FTF 的 Surface/Structure/Underground/Island 分页：这些在原项目有独立生产
    消费者，我们的生成器没有相应可配置链；照搬会变成项目明令禁止的假配置。
- **验证**：`compileJava compileDiagnosticsJava` PASS；`runConfigPanelCoverageProbe`
  PASS（WIND 6 键）；`runConfigKeyGuardProbe` PASS（80 LIVE / 0 UNREAD）；
  `runNavRailLayoutProbe` PASS；`verifyBaseCore` PASS。

#### 8.12.1 预览类别补全（对照 FTF Surface/Climate 预览模式）

- 新增两个真实预览图层（不是配置假键）：
  - `SURFACE`「地表风化层」：`Cell.material.dominantGrain()` → 裸岩/砂/粉砂/黏土/砾石 5 类；
  - `SNOW`「积雪」：`Cell.isSnow` → 无雪/积雪 2 类。
- 两者进入 `GeoPalette.PreviewLayer`、离散调色板、图例、`PreviewMapProbe` 与 `PaletteProbe`
  （新增 `[7] SURFACE 5/5 SNOW 2/2` 自检）；游戏内图层循环与独立预览 `[ ]` 都能选到。
- 风场配置页的 6 个键与风向箭头/悬停风速同源；预览类别现在覆盖高程、温度、湿度、降水、
  大陆性、起伏、纬度、气候带、群系、地表风化层、积雪、地形类型、河流/流量、岩层/岩性、矿脉。

#### 8.12.2 矿脉图与图层类别选择（2026-12-15）

- **`VEIN_MAP` 死图层修复**：此前无颜色、无 id 映射（恒品红/0），等于摆设。
  现在用生产 `OreVeins.columnProspective(wx,wz)` 的 2D 成矿带门控，显示
  「非成矿带 / 成矿带」两色（真实数据，不伪造矿种；矿种由 3D 脉体判定）。
  图例、英文回退与 `PaletteProbe` 的 `VEIN 2/2` 自检已接入。
- **`LayerPanel` 图层类别面板**（参考 FTF `PresetEditorPage` 的 render mode 列表）：
  按「地表 / 地形与地质 / 气候 / 水文」分组，直接列出全部 17 个预览图层并高亮当前项；
  点击即切换（替代只能靠导航栏 `< >` 逐个翻）。接入「显示与色带」页的 CompositePanel。
- **预览类别现状**：高程、温度、湿度、降水、大陆性、起伏、纬度、气候带、群系、
  地表风化层、积雪、地形类型、成矿带、河流/流量、河流类型、岩层、岩性（+风场箭头/悬停）。
- 验证：`compileJava compileDiagnosticsJava` PASS；`runPaletteProbe` ALL PASS
  （SURFACE 5/5、SNOW 2/2、VEIN 2/2）；配置覆盖/键守卫/导航栏 PASS。

#### 8.12.3 wegener 参考图对齐（2026-12-15，含用户批注修正）

> 用户批注明确：① 海洋也要显示气候数据（参考图只是没画海洋）；② “合并类别”指合并
> 预览类目，不是把群系枚举合并成 10 类；③ 未要求图层标题横幅。

- **气候图**：海洋与陆地使用同一套数据色带，不再强制深蓝；`S_PRECIPITATION`
  改为干端橙黄→湿端绿/青/蓝。**所有专题类别恢复“地形底图 + 颜色叠加”**：
  `TerrainUnderlay.SHADE` 下气候/离散类别都叠 `MapRelief` 地形阴影，地形起伏透出；
  需要纯数据图时可在「显示」页切到 OFF。
- **群系**：保留原始 35 类，撤销 `BIOME_ZONE` 合并；详细群系仍可在群系页查看/调色。
- **预览类目合并**：`LayerPanel` 合并为 7 个类目 —— 地形 / 气候 / 群系 / 地表 /
  水文 / 地质 / 成矿；点击类目在其子图层间循环，当前子图层显示在类目名后。
- **VEIN_MAP**：真实 `OreVeins.columnProspective` 成矿带图；不再是无色死图层。
- **无标题横幅**：按用户批注已移除（未要求）。
- 验证：`compileJava compileDiagnosticsJava` PASS；`runPaletteProbe` PASS
  （SURFACE 5/5、SNOW 2/2、VEIN 2/2）；`runPreviewMapProbe` 降水图保留连续色带。

#### 8.13 2026-12-17 实机接线收尾：地表分类器 + 全群系自研树

- **自研树反原版根因**：旧 `VanillaDecorationFilter` 仅 `forest`/`birch_forest` 两个试点群系、
  仅过滤 `trees_birch_and_oak`/`trees_birch` 两个特征 ⇒ 其他群系仍是原版树。现已扩到
  1.20.1 全部 26 个有树群系与 21 个 `trees_*` placed_feature；`placeCustomTrees` 只读
  已完成 `SurfaceTile` 缓存，**不**用 `surfaceAt` 在区块生成线程补建（2026-12-17 卡死修复）。
- **地表分类器实机落地**：`GeoGenesisGenerator.fillTerrainColumn` 使用生产 `SurfaceTile` →
  `SurfaceVisualAdapter` → `SurfaceBlockClassifier`（与 3D 预览同源），覆盖普通陆地并扩展
  接管水域/河流/海滩/陡坡/积雪（生成侧水判据与分类器不一致时回退旧水床规则）；新增
  `SurfaceVisualSampler`（每 wu 格缓存一次分类结果）。
- **A 线回写补齐**：`GeoGenesisTerrain.writeSurfaceGround` 在水文雕刻+沉积+自然地表钳制后
  把最终 `Cell.height/e` 写回共享 `SurfaceTile`；`SurfaceVisualAdapter` 新增
  `TileLookup` 跨 tile `nearWater` 判定，生产 sampler 以只读方式查邻 tile（不触发生成）。
  `SurfaceTile` 顶注释同步更新（风蚀/覆盖默认开的口径）。
- **文档校准**：§4.2 过期的「channel/lake 掩膜恒 false」已改为水文写回事实；§六 V3 由
  2 群系试点改为全量接管；`ModelHydrologyProvider`/`LakeWaterBalance` 的「默认关」旧注释
  改为 `PostProcess.on` 默认开口径。
- 验证：`compileJava` 通过；实机树/地表效果待进新世界或未生成区块目检。

#### 8.12.4 配置屏 HUD 与种子框修复（2026-12-15）

- **种子框浮现地图**：`PresetsPanel.setWidgetsVisible` 原先只在 `panelOpen` 分支调用；
  收起面板/切页后 `seedBox` 仍 `visible=true`，浮在蓝色地图上。现在配置屏每帧按
  `panelOpen && !dialogActive && tab==PRESETS` 强制同步可见性，隐藏时同时 `setFocused(false)`。
- **提示卡跳位/重叠**：「平面视图操作」原先定位在 `legendCardRect()` 下方，图例高度随层类别
  变化 ⇒ 提示卡上下跳。现固定在地图区左上角（面板展开时避开内容面板，收起时避开按钮列）。
- **帧时间压图例**：配置屏不再在 `x+w,y+64` 画 `0 ms`；帧时间改画在提示卡/进度条下方的固定位置
  （`PreviewDisplay.drawFrameTimeAt`），不再与图例重叠。
#### 8.14 2026-12-17~18 配置面板重构：性能页、缓存页、分类与示意图布局

- **统一卡片与分组**：15 个页签按 `PanelLayout.Tab.Group` 分成「模组内容」
  （预设/世界与尺度/气候/风场/地形形态/侵蚀与河流/洞穴/矿物/树木生成）与
  「系统与预览」（显示与色带/性能/诊断/缓存/群系/说明）。导航栏两组间加分隔线，
  内容面板标题前缀显示分组名。所有设置页统一 `UiKit.card(...)` 圆角卡片 + 绿色强调条。
- **补上漏掉的控件**：`biomeLocalWeight` / `biomeWindVariantThreshold` 属于气候域，
  此前只在目录里登记却没被气候页渲染；现在气候页新增「群系分布」卡片承载这两个键。
- **性能页**：新增 `RUNTIME` 轴与 `Domain.PERFORMANCE`，4 个真实键
  `previewWorkers / hydroSolveThreads / processWorkers / previewChunksPerScan`（0=自动）。
  纯 Java `ComputeBudget` 统一预算并注入核心；预览线程数改配置后点「应用」立即
  `TerrainPool.resize()` 生效，水文/侵蚀线程在重建预览或重新进入世界后生效。
- **缓存页**：分「内存缓存 / 预览磁盘缓存 / 水文磁盘缓存」三张统计卡，提供
  「清空预览缓存 / 清空水文缓存 / 全部清空」。统计在后台低优先级线程每 2 秒刷新一次，
  渲染线程只读快照；清空磁盘目录也在后台线程执行，避免遍历/删除时卡死。
  `PreviewDiskCache.clearAll()` 删除所有 seed 的 `.bin`/`.tmp`，`HydrologyColumnDiskCache.clearAll()`
  删除整套 `hydro_cache`。
- **示意图布局**：世界高度剖面从滚动配置区移到下方固定示意图区，与尺度示意左右并排；
  高度剖面只读、随滑块实时更新。`WorldHeightBar` 支持半宽自适应边距。
- **渲染线程非阻塞审计**：`TerrainPool.shutdown()` 去掉 `awaitTermination(2s)`；
  `PreviewDisplay.loadDiskHistory()` 改为低优先级后台加载并用世代号丢弃过期结果；
  缓存清理与磁盘统计全部后台化。已知剩余阻塞：首次打开配置屏/点「应用」仍会在渲染线程
  同步创建 `CellGenerator`/`GeoGenesisTerrain`（V2 场初始化约 5s），待后续做异步构建。
- 验证：`compileJava / compileDiagnosticsJava / verifyBaseCore / runConfigPanelCoverageProbe /
  runNavRailLayoutProbe` PASS（15 页签全尺寸可见；89 键全覆盖）。

#### 8.15 2026-12-18 树木 3D 预览：面板内缩略图与性能优化

- **面板内预览**：树木页在滑块下方卡片中嵌入 160×160 缩略 3D 树，使用与全屏
  `Tree3DPreviewScreen` 相同的 `TreeSceneFactory` + `SoftRenderer`。提供「树种 / 阶段 / 随机」
  三个按钮与拖拽旋转；原「打开树木 / 方块地形 3D 预览」大图入口保留。
- **纹理生命周期崩溃修复**：早期实现中 `NativeImage` 在屏幕切换时被释放，旧面板仍上传
  图像导致 `IllegalStateException: Image is not allocated`。改为进程内共享固定纹理
  `geogenesis:tree3d_inline`（约 100KB），不主动释放，避免任何返回路径上传失效图像。
- **性能优化**：
  - `VoxelScene` 内部改用 64-bit 紧凑坐标 key，消除 `solid()`/`tagAt()` 热路径上的 `Pos` 装箱；
  - `SoftRenderer` 的 `emitQuad` 不再为每顶点创建临时数组，三角形光栅化改为预计算倒数 +
    增量重心坐标（去掉每像素两次除法），面数/三角形数保持 821/1642；
  - `TreeSceneFactory.scene(tree,false)` 跳过缩略图不需要的拾取标签字符串；
  - 树木页缓存 `VoxelScene`/包围盒，只在树种、阶段、随机种子变化时重建树场景；拖拽旋转
    只重新光栅化。
- **实测**：160×160 缩略图单次 5.33ms → 4.65ms（渲染段 3.42 → 2.58ms），
  480×480 大图 10.35ms → 5.37ms（渲染段 8.80 → 3.76ms）。拖动旋转不再叠加布局/场景重建。
- 验证：`compileJava / compileDiagnosticsJava` PASS。

#### 8.16 2026-12-21 树形/叶簇/青年树/预览 i18n 修订（用户验收通过）

- **青年树保留枝杈**：撤回上一版 `youngDome`（连续穹顶砍掉主枝、像原版树），
  `branchCrown` 恢复 `maxDepth = radius >= 4 ? 2 : 1`；幼树/青年树走「主干 + 主枝 + 二叉分叉」，
  成树/老树才叠加中央穹顶（白桦竖长柱形、橡树圆冠等）。
- **叶簇改沿枝分布**：主枝按树种 `CrownStyle` 生长（主枝长度/上扬角/叶簇椭球比例/顶冠宽度/
  垂挂叶概率），末梢为主团 + 2 个偏移小团，用 `CrownShapes.cluster` 的 3D 噪声撕边，
  不再是一整颗实心球；沿枝也按概率挂小叶簇（缩小版 `leafPuff`）。
- **树种轮廓差异**：新增 `CrownStyle` 表（橡/桦/云杉/丛林/金合欢/深色橡木/红树/樱花），
  含垂枝（丛林/樱花）、支柱根（红树成树/老树）、云杉分层锥冠与叶尖、金合欢伞冠。
- **底部不生叶**：统一兜底 `minLeafY = baseY + max(2, round(height*0.30))`，
  低于此线的叶块剔除；`LeafDistances` 继续保证 `distance 1..7` 与 6 邻域可达。
- **主枝方向表修正**：旧 `DIRS` 不是按角度排序，按角度下标取方向会让主枝挤在同一侧；
  改为按角度圆周排序的 `ANGULAR_DIRS` 与 4 正方向 `CARDINAL`（伞骨/板根/支柱根共用）。
- **树木预览 i18n**：`TreesPanel` 的卡片标题/按钮/拖拽提示/树种名/阶段名改走
  `geogenesis.trees.*` 语言键（中英各 18 条），缺键回退中文；不再出现 `OAK / 成熟` 混排。
- **验证**：`runTree3DProbe` 全树种 + 四阶段出图；`runTreeConnectivityProbe`
  384 棵树 / 0 孤立块 / 0 超距叶 PASS；`verifyBaseCore` PASS；用户实机验收通过。

#### 8.17 2026-12-24 湖泊渲染：普通地表 + 水平水面

- **用户口径**：湖泊不是“涂成水色的地表”，而是「普通地表 + 水平面」。
- **旧行为**：`GeoPalette.applyHydrology` 在光照前把湖色混到地表色上，随后
  `MapRelief` 用湖床 `cell.height` 做坡度光照 ⇒ 湖床的细微起伏/下切被当成水面
  明暗，湖内出现竖向暗线（如 world x=45163 的入湖河槽单列下切）。
- **新行为**：`TerrainMapRenderer.paint` 对 `lakeMask` 分两层渲染：
  1. 湖床按普通地表/专题色正常着色并接受 `MapRelief` 地形光照；
  2. 光照之后叠加水平水面 `GeoPalette.applyLakePlane(groundShadedRgb, depth)`：
     水面用水平法线受光（`MapRelief.flatLightFactor()`，不继承湖床坡度），
     按水深（`riverSurfaceY - height`，MC block）从半透明渐变到较实，浅水仍能
     看到湖床，深水更接近纯水色。
- **范围**：仅 `lakeMask` 走双层；河流保持原叠加逻辑；高程图层仍受
  「高程图叠加水域」开关控制。`TerrainMapRenderer` 的 overlay 仍在光照前应用
  （避免大范围档复用 `Cell` 实例导致引用失效）。
- **验证**：256×256 blocks 生产精确图：湖内 x=234 列亮度残差由 `-5.49`
  降到 `-1.95`（约 −65%），湖面呈均匀水平色，湖床仍可见；`compileJava` PASS。

#### 8.18 2026-12-27 分枝像素线 / 叶簇末端 / 树顶 / 树底修复（用户实机验收）

- **背景**：12-21 树形升级后，枝条斜向每步补 x/z 两块 + 竖向补块 ⇒ 2 格粗阶梯带（用户圈图：方块放置不符合像素风格）；枝端/树顶原木裸露；树底概率悬空 1 格。
- **保留**：12-21 的枝杈结构、沿枝叶簇、`TreeForm`/`BiomeFormResolver` 群系形态（**不改**成 12-15 的密冠实心球；不回退 4 向限制）。
- **分枝像素线**（`GrowthTreeLayout.growBranch`）：主枝保持 8 向按角度圆周均分 + 抖动（`ANGULAR_DIRS`）；每步只落 **1 个原木**（`x += dx; z += dz` 可同时非 0 角接，`y = y0 + round(s * rise)`），
  去掉斜向 L 拐角补块与竖向补块；斜向枝条原木 `axis` 交替 x/z。枝条 1 格粗、像像素线段，不再出现 2 格粗阶梯带。
- **叶簇/末端**：沿枝 55% 概率 `leafPuff` 保留；末梢改**沿枝方向拉长的 ellipsoid 小叶梢**（`CrownShapes.cluster`，沿枝轴 1.35×、横向 0.85×、竖向 0.85×），主簇中心贴近枝端上方，再前伸一小簇盖住枝端正面；不再叠圆球团，不额外硬塞顶叶/前叶。
- **树顶封叶**：非锥/柱冠形主干最后一格让给顶冠叶团（`trunk` skipLast）；`CrownShapes.layerCentered` 支持半格中心，2×2 干以树干几何中心 `(tx+0.5, tz+0.5)` 生成顶冠（不靠加大半径）；顶层不留噪声空洞。8 树种成树顶层原木叶覆盖自检 `uncoveredTop=0`。
- **树底贴地**：`GeoGenesisGenerator.placeCustomTrees` 对 `WORLD_SURFACE - 1` 向下穿过 `canBeReplaced()` 覆盖物（草/花/雪层等）取真正实心地表；覆盖物下是空气/水/邻树冠则跳过。
- **验证**：`runTree3DProbe` PASS、`runTreeConnectivityProbe` PASS（384 棵 / 0 孤立 / 0 坏叶距）、`runForest3DProbe` PASS、`verifyBaseCore` PASS、`runDocGuard` PASS；旧存档已生成区块需新世界/未探索区块才生效。
- **2026-12-28 补丁**：`GrowthTreeLayout.trunk` 的 `skipLast` 不再抽掉 `PALM` 的顶端主干格。此前棕榈顶芯叶在 `topY+1`、叶环在 `topY` 一圈放射，抽掉 `topY` 原木后叶环与原木只对角相邻（6 邻域不可达）⇒ `LeafDistances` 裁掉整圈叶（`palm leafBlocks=0`，`runBiomeFormProbe` 红）；恢复该格后 `runBiomeFormProbe` PASS。

#### 8.19 2026-12-28 实机两 bug 修复：树形态/群系生态 + 地表投影去 2×2 方格（SCHEMA 242）

- **用户实机反馈**：① 内陆沼泽出现“椰子树”形态树（并非沿海）；② 方块应用落地出现规则 2×2 方格（红叉标注）。
- **树 bug 根因**：`GeoGenesisGenerator.placeCustomTrees` 的树形态群系采样写死 `new BlockPos(bx, 64, bz)`。截图地表 `Y≈162`，`Y=64` 落在 `DEEP_DARK_MIN_DEPTH=72` 以下的深暗带/洞穴群系覆盖层 ⇒ 返回 `minecraft:deep_dark`（或洞穴群系），`BiomeFormResolver` 精确/标签映射全 miss，跌入气候兜底 `nearWater && t>0.50 && sand>0.40 → palm`（palette 为 JUNGLE）；且棕榈门控只有“8 邻有水”，没有沿海约束。另 `TreePlacementScanner` 按 wu 格候选，树锚点 `floor(wu*hs)` 固定在 2×2 网格上。
- **树修复**：① 群系采样改 `level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz)`（当前地表高度），不再读固定 `Y=64`；② `SurfaceVisualInput` 新增 `nearSea`（8 邻 `seaMask || waterKind==WATER_SEA`，由 `SurfaceVisualAdapter.nearSea` 计算），`BiomeFormResolver.climateFormId` 的 palm 条件改 `ground.nearSea() && t>0.50 && sand>0.40`（内陆河/湖/沼泽水边不置位）；③ `TreePlacement` 新增 `anchorBlockX/Z`，`StaticTreeLayout.blockAnchor` 在 wu 格内按 seed 确定性取一个方块列，`GeoGenesisGenerator.placeCustomTrees` 改用块级锚点（不再钉在 2×2 网格）。
- **群系侧（配合）**：`BiomeClassifier.wetlandVariant` 热带湿地一律 `mangrove_swamp` 改为仅滨海低地才 `mangrove_swamp`（`cell.e ∈ (0, TerrainScale.COASTAL_WETLAND_MAX_E=0.08]`，约 `BEACH_MAX_E` 2.7 倍）；内陆热带湿地（如 Y≈162、e≈0.24 的高地沼泽）回 `swamp`；`pickKey` 的 `case LAKE` 热分支同判据。
- **2×2 根因**：高度本身逐 block 连续采样（`generateChunkBody` 每块 `sample(toWu(block))`、`ParticleTile.at` 双线性），不是 2×2 高度复制。2×2 来自应用层把 1wu 格的 `SurfaceTile` 按 `floor(block/hs)` 读取/缓存：`GeoGenesisGenerator.SurfaceVisualSampler` 每 wu 格分类一次（2×2 共享 Decision：顶/填充块、雪、水床）；`CellGenerator.applySurfaceMaterial` 用 `floor(wu)` 读材料。核心设计（wu 坐标系 + 可调 `horizontalScale`，默认 2.0 = 1wu 2 方块）无问题，错在应用层投影把 wu 格当像素复制。
- **2×2 修复**：① `SurfaceTile` 增连续 wu 双线性读取（`groundEAt/groundYAt/waterDepthAt/regolithBlocksAt/sandAt/siltAt/clayAt/gravelAt/solutePotentialAt/temperatureAt/humidityAt/precipitationAt`，端点钳制到本 tile）；② `SurfaceVisualAdapter.sampleBlock(tile, blockX, blockZ, hs, snowLineE, TileLookup)` 以 `wu=block/hs` 连续采样（连续量双线性、离散量岩性/水种/掩膜最近邻、坡度用连续 `groundY` 差分）；③ `SurfaceBlockClassifier.classifyAtBlock(in, blockX, blockZ)` 的逐格决胜抖动按 block 坐标（波长仍 7wu）；旧 `classify(in)` 保持原口径；④ 新增纯 Java `SurfaceBlockProjector` 作为 **wu 核心场 → block 投影的唯一生产入口**（`sample`/`decision`，`GeoGenesisGenerator.SurfaceVisualSampler` 只留 tile 只读缓存 + 注入雪线并委托它；以后应用层不再各自写 wu 整格取样/缓存）；⑤ `CellGenerator.applySurfaceMaterial` 改双线性读取；`SurfaceVisualAdapter.sample(int,int)` javadoc 注明仅限树生态/预览/探针，生产落块必须用 `sampleBlock/SurfaceBlockProjector`。核心高度/水文/侵蚀公式不变。
- **树群系入口收口**：`GeoGenesisGenerator.surfaceBiomeId(level, bx, bz)` 成为树形态/地物读群系的唯一入口（内部读 `WORLD_SURFACE` 高度，禁止固定 Y）；`placeCustomTrees` 的形态采样、接管群系校验与 `chunkHasPilotBiome` 全部改调它。核心层/应用层边界不变（`SurfaceBlockProjector` 为纯 Java 核心文件）。
- **新增回归守门**：`runSurfaceBlockProjectorProbe`（已并入 `runWorldgenGate`）在合成 `SurfaceTile` 上验证 `SurfaceTile` 连续 wu 双线性与 `SurfaceBlockProjector` 在 1wu 内不同 block 得到不同材质值（`sand≈.33/clay≈.67`，不得共享同一 wu 格值）；`runBiomeFormProbe` 增“内陆近水不落 palm / 海岸热沙落 palm”回归。
- **验证**：`compileJava`/`compileDiagnosticsJava` PASS；`verifyBaseCore`（核心 165 / 白名单 62）/`verifyTerrainScale`/`runConfigKeyGuardProbe`/`runBiomeFormProbe`（含 inland near-water 不落 palm、coastal 落 palm 回归）/`runBiomeAdditionProbe`（滨海/内陆两例回归）/`runSurfaceBlockProjectorProbe`（新增）/`runTreeConnectivityProbe`（384/0/0）/`runTree3DProbe`/`runSurfaceVisualProbe` PASS；`runWorldgenGate` 各探针任务全部 PASS（27m11s；唯一红为新增 `TerrainScale.COASTAL_WETLAND_MAX_E` 未登记机器核对表，已在 `PARAMETERS-V2.md` §八 补行并单跑 `verifyV2ParameterRegistry` PASS；新增 `runSurfaceBlockProjectorProbe` 单独复跑 PASS）；`runMcRuntimeGate` PASS（ALL CHECKS PASS，chunks failed=0，lakeShore water=2040 exposed=0；抽取 `SurfaceBlockProjector` 后重跑 PASS 5m50s）；`runDocGuard` PASS（tracked_docs=23 ids=37 dead_links=0）；`PreviewCacheKeys.SCHEMA_VERSION=242`。旧存档已生成区块不重算，需新世界/未探索区块。

#### 8.20 2026-12-28 填水缺口、树距/叠罗汉/根系与材质取色分层（SCHEMA 245→246）

- **用户实机反馈**（SCHEMA 244 后）：① 河道中出现与水面齐平的长条干梁（填水缺口，坐标约 `(-1023, 93, 982)`）；② 树冠大量重叠、树长在别的树顶上（叠罗汉）、沼泽树根底座太弱；③ `gravel` 像石头颜色大面积团铺、裸岩不随高度显岩层层次。
- **填水缺口根因与修复**：`ProductionSurfaceProbe`（走完整 `getChunkCells` + 水文写回 + `SurfaceColumnWater` 的生产 block 分类探针）实测该窗 `unfillableWaterCols=787`，787 列全部是 `sameFloor`（连续 `groundY < riverSurfaceY`，但同一整数层 → 落 0 格水），且全部来自 `applyLakeColumn`（lake/pool 列）——这些列原本已压床，但随后 `depositSediment` 把床高加回上限 `waterSurfaceY - 0.75`（如水面 88.8、床抬到 88.05，`floor` 又回到 88）。修法：新增 `GeoGenesisTerrain.alignFloodedWaterColumns` 放到 `depositSediment` **之后**执行，凡 `riverType != 0` 且连续水面高于地面的列确保 `floor(height) < floor(riverSurfaceY)`。修复后同窗口 `unfillableWaterCols: 787 → 0`，实际水柱 `3549 → 4336`（+787），`WATER_BED` 同步 1:1。
- **树木重叠/叠罗汉/根系**：① `TreePlacementScanner` 由按 wu 格独立抽概率改为**确定性优先级 + 冠幅最小间距贪心竞争**（`MIN_DISTANCE_FACTOR=1.25`、下限 4.5 blocks，空间分桶，邻域外扩 `MAX_SEARCH_RADIUS_BLOCKS=16 blocks`），入选后按 `anchorBlockX/Z` 归属唯一窗口/chunk；`BiomeFormProbe` 新增回归：整窗扫描锚点集合 == 4 个子窗口扫描并集且互不重复，最小中心距 ≥4.4 blocks。② 原版 `Heightmap.OCEAN_FLOOR` 按 `blocksMotion()` 判定，**包含原木/树根**——旧 `findTreeBase` 会把先长树的树干当实心地表（叠罗汉）。改为 `isTreeGroundBlock`（排除 `RotatedPillarBlock`/`LeavesBlock`/植物/菌类/台阶地毯等）向下找自然地面，落块前 `hasNearbyTrunk` 拒绝锚点 3×3 列 4 blocks 内已有树干，落块循环禁止树体覆盖已有 `RotatedPillarBlock`。③ 沼泽橡/柳加 `oak_log` L 形基部根盘（`swampRootFlare`），红树气根用 `mangrove_roots` 外展扎入泥层（`waterlogged=false` 防陆地造水）。
- **材质取色与岩层分层**：实测原版贴图均值 `gravel(131,127,126)`≈`stone(125,125,125)`。`SurfaceBlockClassifier`：① 裸岩 `rockBlock` 经 `StratumField.seqAt(in.rockSeqPacked, rockLayer+海拔层偏移)` 读真实打包岩层序列，崖壁随高度分带出不同岩层；页岩出露 `deepslate→stone`，石灰岩 `diorite→calcite`；② 碎石坡按岩性在同色系灰岩块（gravel/stone/andesite/tuff/calcite）中空间混配；③ 类别分数接近（比值 >0.74）时用空间相关噪声做次类软过渡；④ `coarse_dirt` 仅干旱低湿度薄土使用，薄湿土给 `dirt`。
- **验证**：`BiomeFormProbe`（含树距/跨 chunk 回归）/`TreeConnectivityProbe`/`Tree3DProbe`/`verifyBaseCore`（核心 167/白名单 62）PASS；`runLakeShoreWallProbe` 默认四窗 PASS；`runMcRuntimeGate` PASS（ALL CHECKS PASS，lakeShore water=2040 exposed=0，chunks failed=0）。`PreviewCacheKeys.SCHEMA_VERSION=246`。旧存档已生成区块不重算。

#### 8.21 2026-12-28 坡度阈值、湿地群系高度门槛与风蚀暴露（SCHEMA 247）

- **用户实机反馈**：① 坡度判定偏松，“有一点角度就变方块”；② 群系不看地形高度，沼泽出现在山腰而非低谷；③ 怀疑风场侵蚀/降雨侵蚀等细节没有分析高度影响。
- **坡度阈值重标定**（`SurfaceBlockClassifier`）：`SLOPE_LOW=0.14` 保持；碎石坡 `0.38→0.55`（约 29°）、裸岩陡崖 `0.65→0.85`（约 40°）；土壤覆盖从 `0.55` 起随坡度缓降、`1.15` 归零，不再一有角度就归零。标准窗 A 实测 `SCREE 9.99%→4.74%`、`SOIL 57.25%→59.72%`；tile slope P50 0.233 与 trueCell P50 0.233 一致，确认输入坡度本身无虚高。
- **湿地群系高度门槛**（`BaseWorldSampler.wetlandPotential`）：旧判据用绝对 `e<0.28`，V2 高度映射下 `e=0.25` 约等于 `Y=121`（海平面 63，+58 blocks），把山腰算成低地。现改为：① 近海低地——海平面以上 `0~25 blocks` 满幅、`25~40 blocks` smoothstep 渐隐；② 高位局部洼地——`±16 wu`（默认 32 blocks）四向邻域均值比本格高 `2~6 blocks` 且本格距海 `≤30~45 blocks` 才补低地权重；③ 平坦度——`±2 wu`（默认 8 blocks 跨度）高差坡度 `0.18~0.45` 渐隐。`BiomeAdditionProbe` 实测 `swampHeight: n=94 avg=83.9 max=101.2 high(>120)=0`（修改前 avg=93.1 max=122.3），并新增 `check(highWet==0)` 守门。
- **风蚀高度暴露**（`WindErosion.applyWindExposure`）：在 `fill` 末尾按迎风 `up2/up4` 高差 + 局部脊线 `crest` 计算暴露度，`erodible[i] *= 0.55 + 0.90*exposure`——迎风坡/山脊加强、背风坡遮蔽；`groundAt` 处理 halo 越界。降雨侵蚀审计确认原本已有 `PrecipField` 迎风抬升/雨影与坡度出生门，非“无高度影响”。
- **运行时门禁结构口径**（`RuntimeChainAcceptance`）：主窗口按 seed 42 历史沼泽小屋锚定，湿地判据更新后该小屋不再生成 ⇒ `structureStarts=0`。门禁改为向窗口周边 9×9 区块扫到 `STRUCTURE_STARTS`（`nearbyStarts=90 / validNonEmpty=90`）；结构 piece 覆盖水顶的列单列 `waterTopStructure`（本次 7 列，均为村庄道路 `dirt_path`），只有未被结构覆盖且顶块为空/非水的列才计 `waterTopBad`。`runMcRuntimeGate` PASS：`waterPlanned=66 waterTopOk=59 waterTopBad=0 waterTopStructure=7`，两个湖岸附加窗 `lakeCells=902/408`、`lakeShore waterBlocks=2000 exposedSides=0`。
- **验证**：`runBiomeAdditionProbe`（含 `highWet==0`）/`runBiomeFormProbe`/`runSurfaceBlockProjectorProbe`/`runTreeConnectivityProbe`/`runLakeShoreWallProbe` PASS；`runMcRuntimeGate` PASS（5m37s）。`PreviewCacheKeys.SCHEMA_VERSION=247`。旧存档已生成区块不重算，需新世界/未探索区块。

#### 8.22 2026-12-28 群系气候两极化、沼泽水潭同源与湖泊可见深度（SCHEMA 248）

- **用户实机反馈**：① 群系分布仍不合理，怀疑温度/湿度没有“两极变化分布”；② 沼泽的水潭不跟着沼泽群系；③ 部分四周几十格地形的最低谷没有湖。
- **气候两极化实测与修复**：
  - `ClimateBiomeProbe` 旧默认窗（±1536 blocks）实测：温度十分位图整片为 9（`temp≥0.8`）、湿度 7~9，群系标签全是 `j/J/s`（热带雨林/季雨林/热带草原）；温度纬向剖面到 `z≈8000 wu` 才 `temp≈-0.77`。根因：物理气候 `latitudeScale=6000 wu`（极地约 18850 blocks 外）在出生点周边恒为赤道热区；湿度本身不含纬向降水廓线（只有降水含 `LatPrecipProfile`），且赤道 ×1.4 后被 0.70 归一饱和。
  - ★ **解耦设计**：直接把物理 `latitudeScale/humidity` 改掉会连带改变降水→风化→侵蚀→河道（实测 `runMcRuntimeGate` seed42 主窗 `waterPlanned=0`、中心线探针 ⑦ 孤立团 0→2）。最终采用 **`BaseWorldSampler.applyBiomeClimateOverlay(BaseColumn,x,z)`**：只在 `CellGenerator.sample` 生成 `Cell`（群系/预览/地表分类/群系源）时用独立 `BIOME_LATITUDE_SCALE=1000 wu` 重算 `temperature/humidity/precipitation/biomeType/snowLineE/snow`，并在 `humidity` 叠加 `1.25*(LatPrecipProfile.at(lat)-0.75)`（ITCZ 湿→副热带干→中纬湿→极地干）；**侵蚀/水文消费的 `BaseWorldSampler.sample` 仍保持原 6000 wu 物理气候与降水/风化/regolith** ⇒ 地形、水文、旧资产逐位不变。
  - 结果：新默认窗群系标签从全热带变为 `f / , / D / j / J` 混合；`runBiomeAdditionProbe` 扫描同 seed 群系 top 出现 `snowy_plains(1439) / desert(483) / sparse_jungle(428) / grove(263) / jungle(225) / badlands(206) / windswept_hills / savanna / dark_forest / bamboo_jungle / beach / meadow`，**BIOME ADDITION PASS**。
- **沼泽水潭与沼泽群系同源**：旧 `wetlandPoolGate` 用 `smoothstep(0.05,0.30,wetland)`，而沼泽群系阈值是 `wetland>=0.03`，且闸门按 16wu 粗格双线性二次采样 ⇒ 群系是沼泽但无水潭/边界错位。现抽出 `BaseWorldSampler.WETLAND_BIOME_THRESHOLD=0.03`，`BiomeClassifier` 与 `BaseWorldSampler.wetlandPoolGate` 共用（闸门 `0.03→0.15` 平滑满幅）。`WetlandPoolProbe` 实测湿地窗 `wetland>=0.03` 66.7% 格、湖/坑随新闸门产出（图见 `build/wetland-probe/`）。
- **湖泊缺失诊断与最小可见深度**：
  - `LakeWaterBalance.Result` 增加 `dryDepth/dryArea/dryBalance/dryPlaya` 细分计数，`[HYDRO-MODEL]` 日志追加 `dryWhy=[depth=… area=… balance=… playa=…]`。
  - 已知坐标窗 `(-1023,982)` 周边实测 `dry` 全部为 `depth`（`area/balance/playa = 0`）：33 个封闭洼地只有 2 个有湖；2 个“深度≥1 且面积≥11 但无湖”的洼地都在河道上（`riverType=1`），其余为深度 0.05~0.8 blocks 的浅洼。
  - 新增 `runMissingLakeAuditProbe`（生产 Cell + priority-flood，列出无湖洼地中心/面积/深度/`riverType`）供坐标核实。
  - ~~实际湖深不足 1 block 时抬到最低可见深度~~：该兜底已在 SCHEMA 249 撤回（绕过水量平衡、违背河流来水规则），见 §8.23。
- **验证（2026-12-28 最终）**：`runBiomeAdditionProbe`/`runBiomeFormProbe`/`runCenterlineCrossSectionProbe`（验证窗 `(-140,137)` 恢复 ALL PASS，旧/新河格 29→31、孤立团 0→0、断口 0）/`runP1CellRenderProbe`（高度 SHA 不变）/`runConfigPanelCoverageProbe`/`runMcRuntimeGate`（`waterPlanned=66 waterTopOk=63 waterTopBad=0 waterTopStructure=3`，extraWindow + lakeShore PASS）PASS；`runWorldgenGate` + `runConfigEffectProbeAll` 全量 PASS（36m46s）。`PreviewCacheKeys.SCHEMA_VERSION=248`。旧存档已生成区块不重算。


#### 8.23 2026-12-28 湖泊规则纠偏：必须有河流汇入（SCHEMA 249）

- **用户实机纠正**：湖泊不能随便判定，必须要有河流汇入，并按河流大小/条数决定湖泊填水区域；实机看到湖泊与河流脱离，质疑是否另造独立湖。核对确认旧口径确实违反规则，且 SCHEMA 248 加的最低可见深度兜底也违背水量平衡。
- **根因**：① `HydrologyPipeline.buildDischarge` 入湖账本 `capture` 给盆地内每格计入 `localRunoff` ⇒ 无河盆地也有 inflow 并算出湖面；② `LakeWaterBalance.assumeFullWhenUnfed` 默认 true ⇒ 无来水盆地按满湖发布；③ 248 的 `lowest + MIN_VISIBLE_DEPTH` 抬水位兜底绕过水量平衡。
- **改法**：① 撤回最低可见深度兜底；② `capture` 只计盆地外河道格（`res.channel()`）流入盆地的 `res.discharge()`，不再计盆地内本地径流；无河道来水 ⇒ `inflow=0` ⇒ 干涸；③ 生产 `HydrologyPipeline` 构造 `LakeWaterBalance` 时 `.assumeFullWhenUnfed(false)`；④ 有河道来水时仍走 `solveLevel`：`requiredArea = inflow/(evaporation*cellArea)`，流量越大/来水河道越多 ⇒ 湖面越大。
- **验证**：截图坐标附近（seed `9139912035078620160`，center `(-920,1000)`，192² blocks）改后仍有 2 个湖（66 格、38 格），各有 8/5 个相邻河道格且河面同层；区域日志新增 `dryWhy.balance` 干盆地，确认无河来水洼地不再成湖。`PreviewCacheKeys.SCHEMA_VERSION=249`。

#### 8.24 2026-12-29 结构底座保水与树木跨 chunk 写入修复（SCHEMA 253）

- **用户实机反馈**：结构、地物（植被）、河流、地表方块纹理互相重叠混乱，原贯通河流被地表方块盖掉截断。
- **根因 ①（结构底座改写水文列）**：`applySurfaceStructureFoundations` 在 `getChunkCells`（含侵蚀/水文）后按结构 rigid piece 整平 12 blocks 内 `Cell.height`，但旧跳过条件只有 `isWater()`（e<0 海洋）与不可达 `terrainType==LAKE`，未排除 `riverType/lakeMask/isLake`，并把河床抬到 `riverSurfaceY` 之上 ⇒ `SurfaceColumnWater` 不再灌水、`fillTerrainColumn` 在河面上铺地表方块截断河流；同时只改 height 不改 `cell.e`/`SurfaceTile.groundY/groundE`，结构周边坡度/纹理用旧值。
- **修复 ①**：`Cell.isHydrologyWater()` 统一判海洋/湖泊/湿地/河流；`applySurfaceStructureFoundations` 跳过这些列（返回修改计数），修改陆地高度后同步 `cell.e` 并调用 `GeoGenesisTerrain.refreshSurfaceGround` 更新 `SurfaceTile.groundY/groundE`。`HeightProfileProbe` 增加水体保护契约检查。
- **根因 ②（自研树超宽跨 chunk 写入）**：大形态树布局水平伸展实测最高 29 blocks（banyan29 / baobab27 / jungle22 / dark_oak&willow17 / cherry16），而 MC FEATURES 的 `WorldGenRegion` 只允许中心 chunk ±1 邻 chunk 写入，日志出现 61 条 `Detected setBlock in a far chunk ... status: minecraft:features`，树冠/枝方块被静默拒绝 → 缺块/断冠。
- **修复 ②**：`GrowthTreeLayout.growBranch` 在布局阶段围绕各自锚点限制枝展（`MAX_BRANCH_REACH=10.0 blocks`，叶簇自然外延后实测最大 14 blocks ≤16）；**不按 chunk 边界剔除或裁剪树木**，锚点在区块间仍均匀分布，无网格状无树带。`placeCustomTrees` 增加 `WorldGenRegion.ensureCanWrite` 防御；`TreeLayout.density` 禁止允许浅水的 swamp_oak/mangrove/willow 进入 `channel/WATER_RIVER` 河列。`BiomeFormProbe` 增加全形态×全阶段×64 seeds 伸展 ≤16 与河道密度 0 回归。
- **补充（结构件本体压河）**：`applyBiomeDecoration` 用 `WaterSafeStructureManager` 包装原 `StructureManager`，对 `SURFACE_STRUCTURES` 的 `StructureStart` 检查 piece footprint 内是否存在 `Cell.isInlandHydrologyWater()`（不含海洋）；冲突则整座结构不放置（按 `StructureStart` 缓存、跨 chunk 一致）。
- **验证**：快速探针（BiomeForm/HeightProfile/TreeConnectivity/Tree3D/SurfaceWaterWriteback/SurfaceBlockProjector/verifyBaseCore/verifyTerrainScale）PASS；P0/P2 后 `runFullGate` PASS（46m06s / 61 tasks：WorldgenGate + McRuntimeGate ALL CHECKS PASS + ConfigEffect ALL PASS）；加入结构跨水过滤后重跑 `runMcRuntimeGate` PASS（main window PASS、lakeShore water=26748 exposed=0、ALL CHECKS PASS）、`runStructurePlacementGateProbe`/`runHeightProfileProbe` PASS；全门禁日志 far-chunk setBlock 错误 0。`PreviewCacheKeys.SCHEMA_VERSION=253`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=253`。

#### 8.25 2026-12-30 连续水面量化与海面干滩修复（SCHEMA 254）

- **用户实机反馈**：河道水面不平、部分水面贴着 U 形河道，河口似乎仍停在旧海平面高度；地表方块（大片灰色黏土/砾石）盖住河道/河口，河水像被截断。
- **根因 ①（整点上方整格跳变）**：schema 252 引入 `waterTopBlock(P)=ceil(P)-1`；整数海面 63.0 → 最高水块 62，但河口连续水面 63.05 只高 0.05 格却 → 63，方块层比海面高整格。河水最高块 63 压在 62.x 干滩（实心顶 62、顶面 63）上方，游戏流体 tick 横向溢流铺满滩地；`WaterSurfaceUnifier` 又把 `max(riverSurfaceY, seaLevel)` 当海面，实际放水计划声明的 1928 列（`ProductionSurfaceProbe sameFloor`）同层放不下水块。
- **根因 ②（海面列判据与实际水块不同源）**：`ocean = groundY < seaLevel(63)` 把高度 `[62,63)` 的陆侧同层干滩算作海洋；`Sea level 63` 实际最高水块 62，这些列 `waterTopBlock(sea)=62 <= floor(ground)=62` 放不出水块，却被视觉分类器按近水冲积铺成黏土/砾石（截图灰色干斑），`ShoreFloodBuilder.resolve` 也把它们当 SEA，河面岸顶约束跳过它们，岸边无法压住高出的河面。
- **修复**：
  1. `TerrainScale.waterTopBlock(P)` 改最近整数顶面量化 `floor(P+0.5)-1`：整数 63.0 仍为 62（`y<level` 原版口径），63.05 也落 62；连续水面误差限制在半格内，消除整点上方 1 格台阶。新增 `waterSurfaceForTopBlock(T)=T+1.0`（最近整数量化同层区间内部；旧 `T+1e-9` 会量化成 `T-1`），`capRiverTops` 与 `ShoreFloodBuilder.levelOfTop` 改用。
  2. `SurfaceColumnWater` / `WaterSurfaceUnifier` 海洋列改为 `seaTopBlock > floor(groundY)`（真正放得下水块）；海底/海面列水面固定海平面，不再取 `max(河面,海面)`；干滩 `ocean=false/water=false`。
  3. `ShoreFloodBuilder.resolve` 海列同步 `seaTop > floor(ground)`，干滩按干邻参与 `capRiverTops`；`LakeShoreWallMetrics` 同口径。
  4. `SurfaceBlockClassifier.decide`：`!underwater && groundE<0`（海面同层干滩）直接分类 `ALLUVIUM` + `minecraft:sand`（预览与落块共用分类器）；`GeoGenesisGenerator.naturalChoice` 无分类器回退同铺 `SAND`。河道列由 `applyRiverColumn` / `applyLakeColumn` / `alignFloodedWaterColumns` 在高水块体层内压床，河道水块与滩地实心块同层，不再横向溢流。
- **验证**：`HeightProfileProbe`（最近整数量化契约）、`RiverCrossSectionProbe`、`SurfaceBlockProjectorProbe` PASS；`runWorldgenGate` PASS（32m16s，52 tasks；含 `LakeShoreWallProbe` 四窗湖/河墙 0）；`runMcRuntimeGate` ALL CHECKS PASS（7m05s；主窗 `waterPlanned=66 waterTopOk=66 waterTopBad=0`，湖岸 `waterBlocks=24530 exposedSides=0`）；`ProductionSurfaceProbe` 256² `unfillableWaterCols=0`（1928→0），干滩 top block 由黏土/砾石转 `sand`（452→2337）；1401² 标准图候选：中心 `(-540, 1137)`、PNG `e19223d0…`、湖格 49314 (2.51%) / 河道格 59398 (3.03%)、chunks 8190 / 648.4s。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=254`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=254`。

#### 8.26 2026-12-30 河口 XZ 连通：水文海格掩码对齐真实海水块（SCHEMA 255）

- **用户实机反馈**：河流在到达海洋前被一段沙洲截断，未在水平（XZ）方向连通到海。
- **根因**：水柱量化已改为“实际海面水块需 `floor(ground) < waterTopBlock(sea)`（海平面 63 时 `ground < 62`）”，但水文侧海格/排水终端/骨架入海口仍沿用旧阈值 `ground < 63`。截图处河道 `(338,240)` 在旧海格 `(336,240,高度62.855)` 即判为 `MOUTH_SEA` 提前终止；北侧 `z=226..239` 是高度 `62.04~63.05` 的滩地/低沙洲，渲染侧按新口径不放海水块变成干沙，河网因提前结束没有在 XZ 上穿过这段滩地，形成水平断口。
- **修复**：
  1. `ModelTerrainInput.seaMaskLevel()`：整数海平面 L 返回 `TerrainScale.waterTopBlock(L)`（L−1），供所有“是否海格/能否放海水”判断；`seaLevel()` 仍作连续海面水位（海洋水面/岸高/水量平衡边界）。
  2. `WindowOutlets.build` 增加 `drainLevel` 重载（旧签名等价 `drainLevel=seaLevel`）；`HydrologyPipeline` 传入 `seaMaskLevel()` 作为真实海格/排水终端阈值（窗外 `exterior` 水位下限仍 `seaLevel`）。
  3. `ModelHydrologyProvider`：`worldDrainage()`、窗口外续流 `OutsideContinuation`、`decideColumn` 海床/湿地池门槛改用 `seaMaskLevel()`；`WorldDrainage`、`DeterministicSkeleton` 因此沿真实下坡把河段延伸到渲染色海水块。
- **验证**：生产探针复测原在 `(338,240)` 截止的河道经 `(327,237)` 接上海面水块（水顶统一 62，全窗水单一连通分量）；`ProductionSurfaceProbe` `unfillableWaterCols=0`；`runWorldgenGate` PASS（31m45s，52 tasks；`LakeShoreWallProbe` 四窗湖/河墙 0）；`runMcRuntimeGate` ALL CHECKS PASS（6m45s；主窗 66 水列 `waterTopBad=0`，湖岸 `exposedSides=0`）；1401² 标准图候选：中心 `(-540, 1137)`、PNG `2e44135c…`、湖格 49310 (2.51%) / 河道格 59678 (3.04%)、chunks 8190 / 650.6s。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=255`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=255`。

#### 8.27 2026-12-30 河流纵向单调下降：河道水面单调上限 riverCap（SCHEMA 256）
> ⚠ 历史记录：本节 `riverCap` 为粗格 parent 链口径；schema 258（§8.29）已改为 SegmentIndex 段级统一，
> 当前代码以 §8.29 为准。

- **用户实机反馈**：河流部分路段出现下坡后又微上坡再下坡，怀疑此前微起伏打破平滑或噪声干扰单调性。
- **取证（生产探针）**：沿粗格 `parent` 比对 1406 对上下游河格：`pipe.waterSurface` 原始抬升 0、双线性插值抬升 0
  （水顶块也 0）；最终列 `riverSurfaceY` 抬升 55 次 >0.001 blocks、3 次跨整格，最大 0.2147 blocks，且 `rs==eroded`。
  根因不是噪声/抖动，而是 `RiverCrossSection.containedSurface(eroded, surface)=min(eroded, surface)` 逐列把水面
  压到侵蚀河床高度；侵蚀后河床带高频微起伏，水面随之起伏。
- **修复**：`RegionData` 增 `riverCap[]`；`solveProduction` 调 `buildRiverMonotoneCap`：遍历本区完整求解窗口
  （含 HALO）中 `SegmentIndex.nearest` 覆盖、`eroded ≥ seaMask`、非粗格湖、非贴岸并入湖的方块取每粗格
  最小侵蚀地面，再沿 `parent` 森林从上游向下游传播取最小；`decideColumn` 在 `containedSurface` 后取
  `surface = min(surface, riverCap[k])`，**仅对本区段索引命中的河列生效**（边界带仅由邻区段索引给出的
  河列保持原逐列 `containedSurface`，不跨区借 cap，避免邻区口径差造新抬升）。湖床低点若混入 cap 会把
  下游河道整体拉低并形成湖岸落差墙，故初值显式排除粗格湖与贴岸并入湖。仍保证 `surface ≤ eroded`。
  新增默认开开关 `-Dgeogenesis.riverMonotoneCap=false` 仅供 A/B。
- **验证**：生产探针 seed `9139912035078620160`：内区窗 `(700,300)` pairs 66 `colRises=0/topRises=0/containViol=0`；
  `(-800,800)` pairs 892 全 0；跨区窗 `(510,522)` pairs 1810 `topRises=0/containViol=0`，仅边界带 38 对
  0.002–0.274 blocks 亚格起伏（邻区段几何本区无命中）。`runLakeShoreWallProbe` 四窗 PASS（湖/河落差墙 0）；
  `runWorldgenGate` PASS（32m49s，52 tasks）；`runMcRuntimeGate` ALL CHECKS PASS（7m04s；主窗
  `waterPlanned=66 waterTopOk=66 waterTopBad=0`，湖岸 `waterBlocks=24530 exposedSides=0`）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=256`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=256`。

#### 8.28 2026-12-30 河口入海平滑收尾与统一口径（SCHEMA 257）

- **用户追问**：schema 256 只修了河面纵向单调，“河道本体（下切/河宽）”与“河道入海如何平滑结束”尚未处理。
- **取证**：`decideColumn` 河列下切在 `eroded >= seaMaskLevel` 时用 `wetBed` 且保留至少 1 格下切，
  `eroded < seaMaskLevel` 直接 `depth=0`，中间无深度渐隐；且河面按 `riverSurfaceY` 算 `waterTopBlock`
  下切，落块层却可能因地面低于海面水块阈值判为海洋列并按 `seaLevel` 灌水，存在 carve/fill 口径错位。
  实测河口 `(327,237)`：`eroded=62.266` 被切到 `61.000`（depth1.266），相邻海床在 `60.24~61.98`，
  台阶约 1.74 blocks。
- **模块化修复**：新增纯 Java `RiverMouthTransition`（唯一数值契约，零 MC 依赖）：
  1. `seaFlowDistance(sea,lake,parent,n,step)`：沿 `parent` 链到海的累计距离（MC block；海格=0，
     不能到海/下游经湖=NaN；湖作屏障，避免入湖河段被误当成入海河口）。
  2. `fade(dist)`：`TerrainScale.RIVER_MOUTH_TAPER_BLOCKS=16 blocks` 内 smoothstep（河口0→上游1）。
  3. `surface(surface,seaLevel,fade)`：海连通河面恒 ≥ 海平面；低河面并入海面，高河面按 fade 平滑降到海面。
  4. `targetDepth(base,fade)`：河床目标水深按同一 fade 渐隐，保留 0.5 blocks 正目标让 `wetBed`
     仍能切出一格连通水柱。
  5. `finalSurface(surface,carved,seaLevel)`：凡最终床面低于海面水块层，发布水面归一为海平面；
     在 `decideColumn` 与连接器补切之后的发布前各调用一次，彻底统一下切/灌水口径。
- **接入**：`ModelHydrologyProvider` 新增默认开开关 `-Dgeogenesis.riverMouthTransition=false` 仅 A/B；
  `solveProduction` 预计算 `mouthDistance[]` 存入 `RegionData`；`decideColumn` 河列分支应用河口水面/深度；
  连接器与 `applyLakeMorphology` 之后、发布前统一归一 `ColumnPlan` 水面。不改骨架/宽度主规则。
- **验证**：新增 `runRiverMouthTransitionProbe`（已纳入 `runWorldgenGate`）：合成自测 + 生产河口窗
  （seed `9139912035078620160`，中心 `(327,237)`，64²）257 个低海面河口列 `mismatch=0 / belowSeaSurface=0`；
  焦点 `eroded=62.266` 下切床面 `61.999999`，与相邻海床 `61.984` 台阶约 `0.016 blocks`（旧 `1.74`）；
  `runWorldgenGate` PASS（30m44s，53 tasks；含河口探针、`LakeShoreWallProbe` 四窗墙 0）；
  `runMcRuntimeGate` ALL CHECKS PASS（6m39s；主窗 `waterPlanned=66 waterTopOk=66 waterTopBad=0`，
  湖岸 `waterBlocks=24530 exposedSides=0`）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=257`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=257`。

#### 8.29 2026-12-30 河面连续性：段级统一 cap 与真实流向传播（SCHEMA 258）

- **用户实机反馈**：截图位置 `(280, 76, 320)` 和 `(628, 97, 697)` 上下游河格仍有水面抬升；质疑此前检查口径。
- **根因（生产探针复核）**：schema 256 的 `riverCap` 按**粗格各自 parent 链**计算并应用到块级；同一河段
  横断面/相邻粗格的 parent 链不同，cap 可差 2–3 blocks（实测 `(276,312)` cap `72.595` vs `(277,313)`
  cap `74.591`；`(612,700)` cap `96.382` vs `(614,701)` `95.912`）。粗格 parent 配对检查通过（`parRises=0`），
  但真实相邻河格/折线段序出现明显水台阶。旧检查只测粗格父链，没有覆盖同一 SegmentIndex 断面与
  Trace 源→口段序，属于检查口径不足。
- **模块化修复**：
  1. `SegmentIndex` 增段级 `riverCap` 与 `polyStart`（每折线段区间）、JOIN 边（`joinUpPoly/joinDownPoly/joinDownK`）。
  2. `buildRiverMonotoneCap` 改为每段收集覆盖格侵蚀地面 `E` 的段内最小值 `segLocal`；
     `computePolylineMonotoneCaps` 按骨架 `Trace` 源→口顺序（段号递增）running-min；
     JOIN 下游接收段后缀继承上游末段 cap；缝合 bridge 段（`BRIDGE_NEIGHBOR_BLOCKS=4.0 blocks`）
     继承邻近折线段较小 cap 并向两端下游传播。曾试过 parent 中点投票判向 + raw 并入 localMin：
     parent 偏移点会投反（poly17 被倒灌，湖边 `(-1093,1019)` 水面从 84.1 被拖到 70.28、墙 14 blocks），
     已删除这两项错误逻辑。
  3. `decideColumn` 仅在本区段命中（`ownSegRiver`）时应用 `Hit.riverCap`（同一 SegmentIndex 段
     覆盖的所有列共享同一水面 cap；邻区段几何列不套 cap，避免边界带被邻区低值下切过深造成湖岸墙），
     本区段缺失 cap 时才回退本区粗格 `riverCap`。
- **验证**：新增回归探针 `runRiverSurfaceContinuityProbe`（已入 `runWorldgenGate`）：按 Trace 源→口段序
  与同段列检查；实机两窗 `(280,320)`/`(628,697)` 均 `crossSpread=0 / pathRises=0`；湖边
  `(-1093,1019)` `eroded=84.108`、发布水面 `84.108`、下切 `82.975`（旧误拖 70.28/墙14块已消失）；
  边界带 `(-1019,987)` 水面 `83.797`/下切 `82.722`；`LakeShoreWallProbe` 四窗 PASS。
  `runWorldgenGate` PASS（34m44s，54 tasks；含 `runRiverSurfaceContinuityProbe` 两窗 PASS 与
  `LakeShoreWallProbe` 四窗 PASS）；`runMcRuntimeGate` ALL CHECKS PASS（6m38s；主窗
  `waterPlanned=66 waterTopOk=66 waterTopBad=0`，湖岸 `waterBlocks=24530 exposedSides=0`）；
  1401² 标准图候选：中心 `(-540,1137)`、PNG `f73defc8…`、湖格 49310 (2.51%) / 河道格 59867 (3.05%)、
  chunks 8190 / 731.3s（湖格与 schema 255 相同，河道格 +189）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=258`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=258`。

#### 8.30 2026-12-30 河口宽度形态：入海末端平滑展宽（SCHEMA 259）

- **问题**：schema 257/258 已把河口水深/水面收尾做平滑，但河宽仍按“末端天然宽度”直接结束
  （A 方案），入海处常见细河突然断在海岸，缺少可见的河口/三角湾宽度过渡。
- **模块化实现**：新增纯 Java `RiverMouthMorphology`（`worldgen/hydrology/model/`），只负责宽度形态：
  1. `flareFactor(arcFromSource, arcLength)`：过渡带长度取
     `min(TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS=32 blocks, 折线总弧长)`；从过渡带起点到末端
     （`Trace.end == MOUTH_SEA`）按 smoothstep 把倍率从 1 抬到
     `TerrainScale.RIVER_MOUTH_WIDEN_FACTOR=2.0`，短折线源头仍保持 ×1；
  2. `applySeaMouth(...)`：先取河口前 `2 × 32 = 64 blocks` 弧长内的最大半宽为基准（短折线回看全折线），
     逐节点 `target = baseHalf × factor`，同时受该节点 `widthLimits` 与 `maxHalf=6 blocks` 钳制，
     只抬高、不降低既有宽度；不直接用末端原值，避免入海口末格 Q 被海格清零时“越展越窄”。
- **接入顺序（契约优先）**：`RiverWidthProfile.buildDetailed` 在 `propagateDownstream` /
  `applyJoinAndPins` / `reconcileConfluences` / `constrainUpstreamTails` 之后、最终硬 pin 写回之前调用。
  这样端口/JOIN 的精确宽度约定仍然最后写回；河口展宽只抬高末端，不会被上游≤下游扫描压回。
  `pipe == null`（无水文输入）时跳过，保持原“全最小可见宽”；不修改骨架、水位、湖泊接口规则。
- **回归探针**：
  - `runRiverMouthMorphologyProbe`（已入 `runWorldgenGate`）：纯函数端点/中点/短折线/上限钳制自测 +
    合成 MOUTH_SEA 折线经 `RiverWidthProfile.buildDetailed` 的真实接入检查 + 生产 region(0,0) seed 9139
    实测 `mouths=13 widened=13 maxEndHalf=6.0000 limitViolations=0`；
  - `runRiverWidthProfileContractProbe`（已入 `runWorldgenGate`）：176 PASS；原合成用例中测源头/汇流/pin
    的终点改为 `DEAD_END` 以隔离河口展宽，河口展宽本身由新探针覆盖；
  - `runRiverMouthTransitionProbe`：同窗 `mouthCols=568 mismatch=0 belowSeaSurface=0 focusHeight=62.0000`
    （较 257 的 257 列增加，因为展宽后更多河口列落入低海面检查口径）；
  - `runRiverSurfaceContinuityProbe`：两窗 `crossSpread=0 / pathRises=0`；`runLakeShoreWallProbe` PASS。
- **门禁**：`runWorldgenGate` PASS（37m15s / 56 tasks；含两个新增探针）；
  `runMcRuntimeGate` ALL CHECKS PASS（7m53s；`waterPlanned=66 waterTopOk=66 waterTopBad=0`，
  湖岸 `waterBlocks=24530 exposedSides=0`）。
- **生产路径目检**：`WaterViewProbe` 的 `CellGenerator` 由旧 `HeightProfile.range` 改为
  `HeightProfile.v2()`（与当前生产一致），并支持逗号分隔参数；以 seed 9139、中心 `(128,128)`、r=350
  走 `getChunkCells` 出图 `build/waterview/water_view.png`。探针 13/13 入海口末端相对 32 blocks
  上游展宽（ratio 2.2–4.5，受 `maxHalf=6 blocks`/limits 截断者封顶），WaterView 逐行宽度跳变 0 处。
  已重出 **1401² schema 259 标准图候选（待用户认可）**：中心 `(-540,1137)`、PNG `47c4734c…`、
  湖格 49247 (2.51%) / 河道格 62522 (3.19%)、chunks 8190 / 754.5s（较 258 河道格 +2655）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=259`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=259`。

#### 8.31 2026-12-31 河湖一体回水：贴岸河列水面抬到湖面（SCHEMA 260）

- **用户实机反馈**：坐标 `(384,106,722)` 河流与湖泊连接处高度错位（1 块水面台阶）。
- **取证**：生产证据探针 `runHydrologyEvidenceProbe`（seed 9139，窗口 128²，焦点 384,722）显示：
  湖格 `(385,722)` 水面 `104.568`，紧邻河格 `(385,721)` `eroded=104.878 / carved=101.000 / 发布水面=103.433`
  （`planLake=false fill=true`），同窗 `干墙=0 / 落差墙=6 对 6 块（最大 1 块）`。
- **根因（预测与决策漂移）**：`ShoreFloodBuilder.riverTop()` 预测贴岸河顶时只算
  `containedSurface + bankLowering`，**未纳入 schema 256/258 的 `riverCap`** ⇒ 该河格预测顶面 `104`
  （不低于湖顶 `104`）被贴岸洪泛排除；随后 `decideColumn` 真正应用 `riverCap` 把河面压到 `103.433`，
  于是比湖面低一层。另 `exposed()` 规则②用“更高水邻”拒绝河列候选，会把整条低于湖面的入湖河段级联挡在湖外。
- **修复**：
  1. `solveProduction` 保持原顺序先算 `riverCap`，再以 `riverCap` 重建**第二遍** `shore flood`
     （`ShoreFloodBuilder.riverTop` 与 `decideColumn` 同式应用 `h.riverCap` / 粗格 cap 回退）；
  2. `ShoreFloodBuilder.exposed()`：当候选 `b` 本身已是低于湖面的河列（`river[b]==1 && solid[b]<top`）
     时，不再因更高水邻按规则②拒绝——升高它只会缩小既有落差，不新增外露；
  3. `decideColumn` 贴岸洪泛命中但 `eroded >= shore - LAKE_EDGE_EPS` 的河列：不改成湖列（会保留原地形
     无法放水），而是记录 `riverLakeBackwater=shore`，在河列分支保留河道雕刻并只把发布水面抬到湖面。
- **验证**：焦点 `(385,721)` 发布水面 `103.433 → 104.568`、`carved=102.323`；
  `runHydrologyEvidenceProbe` 同窗 `干墙=0 / 落差墙=0`；`runLakeShoreWallProbe` 新增默认窗口
  `9139912035078620160,385,721,64,user-385-721`（湖1730格/河247格，湖/河墙均0），全部五窗 PASS（14m42s）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=260`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=260`。
  本轮未重出 1401² 标准图，最新候选仍为 schema 259 `47c4734c…`。

#### 8.32 2026-12-31 跨 region 河面接缝：邻区段命中应用 riverCap（SCHEMA 261）

- **用户实机反馈**：`(889,82,1025)` 附近河面上下游高度错位（前一处 `(385,721)` 已修）。
- **取证**：新增轻量生产 Cell 探针 `runRiverLocalStepProbe`（只采窗口 `getChunkCells`，不额外求解
  region）。在 `(896,1025)` 窗 `half=20` 实测 `pairs>0.05=199`，最大差 **4.2858 blocks**：
  `(900..904,1023)` 水面 `74.002`，紧邻 `(900..904,1024)` 水面 `78.288`；断崖正好落在
  region 分界 `z=1024`（z=1 / z=2）。
- **根因**：`decideColumn` 邻区河段命中（`ownSegRiver=false`）只更新 `half/depth`，未取邻区
  `Hit.riverCap`；本区侧被段级 cap 压到 `74.002`，邻区侧保持未 cap 的 eroded 水位 `78.288`。
- **修复**：邻区段命中时保存 `neighborRiverCap`（优先 `h2.riverCap`，缺失回退邻区粗格
  `rr.riverCap()[ti*nn+tj]`），河列分支在 `!ownSegRiver` 时应用该 cap；**湖岸 4 邻粗格有湖时豁免**
  （否则旧边界 `(-1019,987)` 会回归 3 对 1 块湖岸落差墙，由湖面/贴岸洪泛裁决）。
- **验证**：同一 `(896,1025)` 窗重跑 `RiverLocalStepProbe`：`pairs>0.05` **199 → 0**，最大相邻
  水面差 4.2858 → 0；`(900,1024)` 与 `(900,1023)` 均对齐到 `74.002`。定点湖岸回归
  `runLakeShoreWallProbe`（`user-385-721` + `old-boundary -1019,987`）PASS（4m34s，两窗湖/河墙均 0）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=261`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=261`。
  本轮未重出 1401² 标准图，最新候选仍为 schema 259 `47c4734c…`。

#### 8.33 2026-12-31 短河近湖过滤 + `(942,712)` 异常取证（SCHEMA 262）

- **用户反馈**：`(942,70,712)` 水面与河道奇怪；另建议移除“河流长度很短、距离湖泊不远”的河流（约64格内）。
- **实现**：`DeterministicSkeleton.filterShortNearLake`（`!HIER`，骨架构建后、shape 前）：
  - 阈值 `TerrainScale.RIVER_SHORT_NEAR_LAKE_MAX_BLOCKS = 64 blocks`；
  - trace 长度（cell 中心连线 × STEP）与到最近湖格距离（`lakeMask` 4 邻 BFS × STEP）**都 ≤64 blocks**
    才整条移除；重建 `rivers/ports/exitSeeds`；日志 `[SHORT-LAKE] dropped=…`；`Result.droppedByShortLake` 留痕；
  - 实测 region(1,1) traces 53→42（dropped=11）；`runLakeShoreWallProbe` 用户窗 `385,721` 仍 PASS（2m02s）。
- **`(942,712)` 取证**：生产 `Cell` 窗内海0/湖0/河359/陆665；相邻列水面 `63.0/64.2/65.0/65.3` 多层。
  `-Dgeogenesis.skelDump=942,712,32` 只有 1 条 `poly#2` 经过：`end=MOUTH_SEA, fromOutlet=true`，
  源 `(960,726)`、入海口 `(852,684)`、shape 190 节点——是**湖出口长河**，不属于短河；其紧弯折返 +
  宽河面使相邻列落入同一折线不同弧长段（不同水面），形成阶梯状观感。未在本轮处理（需单独改紧弯宽度/水面）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=262`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=262`。
  本轮未重出 1401² 标准图，最新候选仍为 schema 259 `47c4734c…`。

#### 8.34 2026-12-31 内陆河床海床下限：修 942,712 体素水墙（SCHEMA 263）

- **用户纠正**：`(942,712)` 的问题是“河道边缘还有一格高的水、水面没达成 MC 体素化平面平衡”，
  要求按立体空间分析，不能只看连续高度。
- **取证**：`RiverLocalStepProbe` 升级为水柱顶面/床面/侵蚀地面图 + 多窗口。窗内侵蚀地面 65–66，
  低水列水面恒 `63.0`（top 62）、高水列 `64.9–65.2`（top 64），相邻列 2 格水墙。
  新增 `-Dgeogenesis.decideWatch` 证明两列在段 cap / 湖面回水后均为 65 级，63.0 产生于更晚的落块口径
  ⇒ 8.33 里“同折线不同弧长段”的解释不成立。
- **根因**：`RIVER_CROSS_SECTION` 的目标水深把内陆河床切到 `seaMaskLevel()`（海面最高水块 62）以下；
  `SurfaceColumnWater.plan` 只看床面（`seaTopBlock > floor(groundY)`）就把整列判为海洋并灌到海平面，
  与 `riverSurfaceY` 无关 ⇒ 同一河道内 63.0 / 64.9 交替。
- **修复**：`surface > mappedSeaLevel` 时深度钳制为 `bed ≥ seaMaskLevel()+1e-6`；河面=海平面的
  海床/河口列（`eroded < seaMaskLevel`，depth=0）不受影响。
- **验证**：`(942,712)` 窗 367 河格 `seaLevelMisclassified 4→0`、`topGap≥2 232→0`，最大相邻连续
  水面差 2.19→0.65 blocks；`(900,1024)` 接缝窗、`(385,721)` 湖岸窗 PASS；`runRiverMouthTransitionProbe`
  PASS（`mouthCols=498 mismatch=0 belowSeaSurface=0 maxAdjacentBedStep=0.9866 focusHeight=62.0`）。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=263`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=263`。
  本轮未重出 1401² 标准图，最新候选仍为 schema 259 `47c4734c…`。

#### 8.35 2026-12-31 短河近水体过滤含海（SCHEMA 264）

- **用户批注**：对“移除长度很短、距离湖泊不远的河流（约64格内）”补充“入海的河流你好像没有算进去啊？”。
- **实现**：`DeterministicSkeleton.filterShortNearWater` 把距离掩码扩为 `lakeMask ∪ seaMask`，
  trace 总长度与到最近湖/海的块距都 ≤ `TerrainScale.RIVER_SHORT_NEAR_WATER_MAX_BLOCKS=64 blocks`
  时整条移除（常量由 `RIVER_SHORT_NEAR_LAKE_MAX_BLOCKS` 改名；`filterShortNearLake` 保留为仅湖委托）；
  入海短河嘴部邻海 ⇒ 海距 0，长度 ≤64 blocks 即移除；日志改 `[SHORT-WATER]`。
- **实测**：region(1,1) `dropped=19`（原仅近湖 11，新增 8 条入海/近海短河）；邻区(-96,416) `dropped=1`；
  `runRiverLocalStepProbe` 用户窗 `(385,721)` PASS。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=264`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=264`。
  本轮未重出 1401² 标准图，最新候选仍为 schema 259 `47c4734c…`。

#### 8.36 2026-12-31 移除自由起伏两级域扭曲（SCHEMA 265）

- **用户反馈**：4096×4096 blocks 大陆预览图中地形有明显“被扭曲带动”的带状现象，要求去掉。
- **根因**：SCHEMA 229（`76de317b`）给 `V2InfiniteTerrain.freeReliefE` 加的两级域扭曲，
  位移幅度 450wu=900 blocks / 130wu=260 blocks，相对波长 1500wu=3000 blocks / 450wu=900 blocks
  过大，坐标映射被明显拉弯。
- **修复**：删除两级 warp、`freeWarpX/freeWarpZ` 与 `FREE_WARP_*` 常量，`freeReliefE` 直接采样
  6-octave fBm（`FREE_RELIEF_E=0.38`、`FREE_RELIEF_WU=4000wu`、lac 2.2、pers 0.70 不变）。
- **验证**：同口径重出 4096 预览图 `build/previewmap/elevation-265-1400.jpg`，带状扭曲消失。
- **版本**：`PreviewCacheKeys.SCHEMA_VERSION=265`、`ModelHydrologyProvider.MODEL_OUTPUT_VERSION=265`。
  本轮未重出 1401² 标准图，最新候选仍为 schema 259 `47c4734c…`。

#### 8.37 2026-12-31 统一单一气候源（SCHEMA 267）

- **用户口径纠正**：物理气候确定地形形态；视觉只是对同一地形形态位置上什么色/方块；
  群系是按固定规律上色的区域。不存在“物理气候一套、视觉/群系气候另一套”。SCHEMA 248 的
  `applyBiomeClimateOverlay` 是错误架构，本次删除。
- **修复**：把 overlay 的纬度尺度（1000 wu）与湿度 ITCZ 廓线并入 `BaseWorldSampler.sample`
  物理气候；`TerrainParams.latitudeScale`/配置默认 `6000→1000 wu`；`CellGenerator.sample`、
  `ProcessContext.sampleSurfaceColumn`、`SurfaceTile` 全部直接消费同一物理气候；删除
  `visualClimate`/`physicalPrecipitation` 等双口径字段。
- **desert 群系/配色对齐（参考 wegener `ClimateZone` 的 DESERT minTemp 14.5 vs TEMPERATE_STEPPE）**：
  `WhittakerType.DESERT` 只是“干旱”群区，不再一律映射 `minecraft:desert`；只有
  `temperature ≥ ClimateThresholds.tempHot()` 的干热区落 `desert` 并铺 sand/red_sand/terracotta
  （`SurfaceBlockClassifier.dryBlock` 同用 `tempHot`，干热区抑制草皮/土壤），温凉干旱区落
  `plains`（HILLS→`windswept_hills`，coarse_dirt/草），不再在草坡上生成沙漠村庄。
- **验证**：`runBiomeFormProbe`、`runSurfaceBlockProjectorProbe`、`runBiomeAdditionProbe`、
  `runConfigKeyGuardProbe`、`runFullChainProbe`（cellHash=cadb1284e249964d，25.5s）、
  `runProductionSurfaceProbe`（截图点 (-569,574) 192/512 blocks：SOIL 44.84%、DRY 5.44%、
  主方块 grass_block/dirt 为主，不再是大片 sand 沙漠丘）均 PASS。
- **出图**：`build/production-surface/production_surface_color.png`（512 blocks 真实方块上色 + 地形光照）。
