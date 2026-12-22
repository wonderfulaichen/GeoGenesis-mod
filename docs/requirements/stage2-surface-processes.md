---
编号: R003
状态: 实施中（S2.1/S2.2/P1 已落地；W1~W3 已于 2026-12-13 随后处理阶段默认进生产，见 §〇.0）
建立: 2026-12-11
最后核实: 2026-12-20
---

# 第二阶段：地表过程（风/水侵蚀与物理化学风化）设计

> **本文是什么**：2026-12-11 用户把地形分成两阶段后，针对第二阶段的设计记录。
> 用户已认可本方向（「这方向可以。做记录防止仅靠记忆导致失忆」）。截至 2026-12-13，
> W1~W3 各过程已编码并随后处理阶段默认开（见 §〇.0）；参数、顺序与取舍仍以逐轮确认和实测为准。
>
> **与权威文档的关系**：需求口径仍以
> [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../../audit/geology/GeoGenesis-需求对齐基线-20261121.md)
> 为准；水文事实以 [`docs/reference/HYDROLOGY.md`](../reference/HYDROLOGY.md) 为准；
> 本文只记录第二阶段的设计增量。冲突时以那两处为准并回来改本文。
>
> **2026-12-15 更新**：XS 微侵蚀层已删除（配置键 `erosionXSEnabled`、引擎 r1 十字笔刷、
> 独立出生流与相关诊断参数全部移除；默认产出逐位不变）。下文历史 A/B 中出现的
> XS 数字/标签均为当时记录，不再对应当前生产。

---

## 〇.0 收敛口径（2026-12-13，最高优先级，覆盖下文“实验臂/默认关”的旧表述）

> 用户纠正：**“无论水侵蚀、风侵蚀等任何内容都是共同在一个环境下作用地形。
> 牛轭湖、小溪等等这些都是现象。你要搞清楚什么是现象，什么是变化计算。”**

1. **后处理是一个阶段**：同一份共享环境（`SurfaceTile`：地形/材料/气候/水面/掩膜/汇流场），
   一套变化计算按固定顺序作用：**风化供料 → 水蚀（含粒度/溶质）→ 水文（同一 P 上的湖/河/水场）
   → 风蚀（含湿岸，读同一环境）→ 盆地沉积 → 材料落地**。每个阶段只读冻结的上游、写自己的输出。
2. **现象是输出，不是子系统**：湖/池塘 = 盆地水量平衡；小溪/支流 = 确定性骨架追踪；
   河型（宽深/凹凸岸/蛇曲）= 断面与中心线几何；盐滩/溶潭 = 盆地分类；
   沙席/砾石滞留/裸岩 = 材料粒度的落地方。**不得为某个现象新写检测器/窗口扫描**。
3. **默认整体作用**：`worldgen/surface/PostProcess.ON` 默认开（整段只在 A/B 时
   `-Dgeogenesis.postProcess=false`）；单过程 override 只在排查变量时用
   `-Dgeogenesis.<name>=false` 关闭，**不是交付形态**，文档与汇报不按“现象/开关清单”组织。
4. **高度与材料是必然结果**：侵蚀/沉积/风蚀/溶质都改高度或材料；没有“只算材料不改地形”的开关。

---

## 〇、用户口径（2026-12-11）

> 「地形形成分 2 阶段。一是板块、大陆、岛屿等本身地形自然起伏变化阶段，二是风侵蚀、
> 水侵蚀等气候对地形物理或者化学作用出现的后处理阶段。我们前面做的内容其实只是第一阶段。
> 接下来我认为可以去补充完善第二阶段了。」

拆解：

1. **第一阶段 = 基础地表 `B`**：板块、大陆、岛屿、陆架与局部地貌形态。用户判断「基础地形内容
   还算比较完善」，本设计**不改这一层**。
2. **第二阶段 = 后处理**：风、水等气候营力对地形的物理/化学改造。它消费 `B`，产出
   侵蚀后地表 `P` 与表层材料状态。
3. 第二阶段不是「再加一类地貌噪声」，而是**有物质来源与去向的过程链**：
   风化供料 → 搬运 → 沉积/输出，并接受确定性、无限世界、有界依赖的既有硬约束。

### 〇.1 计划修正（2026-12-12，最高优先级）

> 用户明确：**没有要求显式做沉积/冲积扇/三角洲；这些应在完整侵蚀-水文一体化里自然出现。**
> 之前把计划缩成“补沉积/做扇/调 settle”是跑偏；以下修正覆盖本文所有旧沉积路线。

1. **主目标 = 完整侵蚀-水文一体化**：水与地形在同一环境里共同演化（SimpleHydrology 型）；
   水量/水面/流向/侵蚀/沉积/湖面溢流都由同一套水状态产生。
2. **不做显式沉积规划器、不做供应级联沉积器、不做显式扇/三角洲形状**。
   沉积是侵蚀/水搬运过程的一部分；河流、谷地、湖面、冲积地貌是自然结果。
3. **settle 尾段、FTG 4 邻域、C-only、I2-lite 都只是诊断/失败候选**，不是计划主线；
   不再调 settle 参数，不再用“沉积图”作为侵蚀验收。
4. **现有独立水文只是回退**：主路径是生产 `ErosionEngine`/`ParticleTile` 的统一 Drop 粒子
   （§〇.2）；独立水文保留到粒子水/湖掩膜验证通过。
5. **下一步唯一主线 = 在生产侵蚀链上迭代升级**（终止落回、长寿命/跨 tile 接力、水层、材料），
   不另造独立模拟器/平行水场；参考项目只用于机制校准。
6. 本文 §5.7/§5.8a/§5.8b 中任何“沉积规划/扇/三角洲/settle 候选”的表述，
   **以本节为准，均降级为历史诊断**。

### 〇.2 参考研究修正（2026-12-12，最高优先级）

> 用户再次纠正：SimpleHydrology 的**河/湖/海/地形侵蚀都是同一套 Drop 粒子**实现的。
> 之前 I1b 把水文当独立水场投影、I2 再把水面注入侵蚀，是错误路线；相关
> `HydrologyWaterProjector`、`HydrologyWaterProjectionProbe`、`I2WaterSteeringProbe`、
> `ErosionEngine.waterDepthE`、`ParticleTile.buildWithWater` 已**全部删除**。
> 本节覆盖 §〇.1 的 I1b/I2 表述。

**SH 的真实机制（`source/water.h` + `world.h`）**：

1. 唯一场：`height / discharge / momentum`；没有独立水面/湖面/水量求解器。
2. 每个 Drop：`volume + sediment + speed + age`。
3. `c_eq=(1+entrainment·erf(0.4·discharge))·(height-h2)`；侵蚀/沉积直接改 `height`。
4. **`age>maxAge` 或 `volume<minVol` 时 `cell.height += sediment`**（余沙就地落回）。
5. 河/湖/海只是 `height+discharge` 的表现；水滴在洼地终止/落沙，湖与冲积自然出现。

**我们生产的真实缺口（V2 144² 陆窗 W0 账本）**：

- 侵蚀 238.07，沉积 71.12（29.9%），**终止余沙 166.95（70.1%）被丢弃**：
  `END` 147.01 / 边界 19.94。
- 液滴寿命仅 20/30/20（SH `maxAge=500`）⇒ 泥沙走不远，终止即丢。
- 所以此前加水面/加沉积补丁都不会出现 SH 的效果；缺的是**终止落回 + 长寿命搬运**。

> ⚠ **独立 SH 复现已删除（2026-12-12）**：`ShReferenceProbe` 从 B 独立重跑一套粒子，
> 违反“禁止另造重复轮子”；以下数字只作**机制校准历史**，不是生产实现、也不是效果证据。

**SH 参考复现（历史，已删除）**：

- 侵蚀 75.10，沉积 62.89 + 终止落回 0.29 = **83.7% 留在地图**，边界损失 13.22。
- 曾叠加 SoilMachine 水层、Meandering 曲率项、SoilMachine 粒度；这些机制现在只在
  生产 `ErosionEngine`/`ParticleTile` 里迭代时才会保留，不再有独立复现。

**为什么之前只有坡上有侵蚀（2026-12-12 核查）**：

- `ErosionEngine.spawnAt` 有 `SLOPE_MIN_SKIP=0.002` 的**撒点坡度闸门**：
  `slopeE<=0.001` 时 `prob=0`，平坦/缓坡格**根本不生成液滴**；0.001~0.003 才按
  smoothstep 概率撒点。
- 液滴进入平坦区后，`STALL` 转 `tracking`，而 `tracking` 分支**跳过笔刷** ⇒
  既不侵蚀也不沉积。
- 参考项目对照：SH `World::erode` 对每个 land cell 都撒 Drop（只排除 `height<0.1`），
  没有坡度闸门；SoilMachine 水粒子也是随机撒。SH 平坦区同样因 `height-h2≈0`
  很少有深切，但**仍会沉积/走水**，不像我们连点都不撒。
- 这个闸门是 2026-08-13 为修“平坦区随机漫步液滴在 chunk 边界造成 3~8 块墙”加的；
  代码注释明确记录降到 0.0015 会复发。**不能直接删**，必须同时改平坦区的确定性行为。

**P1 生产升级臂（2026-12-12 起为生产默认）**：

- ⚠ 下面这组“诊断臂”数字是设为默认前的 A/B 记录；现在默认已启用 P1。
- 只在现有 `ErosionEngine`/`ParticleTile` 内改：
  `spawnAllLand`（**每层不同平坦区撒点概率下限**：C20/M30/F45，均 ≤50%）+
  `flatDeposit`（梯度≈0 不再随机漫步，直接终止落回）+ footprint 终止落回；
  **寿命保持 20/30/20、不跨 tile，遵守生产原有无缝 halo 约束**；保留旧门控。
- **不套 `erf(0.4·dis)`**：直接全撒 + erf 曾把侵蚀从 31 推到 240、99% 格子变化、
  平坦区大片噪声；SH 的 `discharge` 量纲/密度与我们不同，不能直接搬。
- V2 高起伏窗（owner 22530,-1930，80²，无缝 tile 内）：
  - 基线：侵蚀 31.068 / 沉积 14.280 / 终止丢弃 16.788（boundary 2.248 / end 14.539）。
  - 无缝 P1（C20/M30/F45）：侵蚀 36.983 / 沉积 16.621 / 终止落回 20.362
    （boundary 3.082 / end 17.280）。
  - A/B：`mean|Δ|=0.000998 e`、`max|Δ|=0.011763 e`（≈2.8 block）、
    改动格 3,978/6,400（**62.16%**）；总 delta -7.282 → -2.413。
  - boundary 仅 2.248→3.082，仍在原 40wu halo 内；没有跨 tile 接力、没有 grid。
  - P3 水层（同 P1 + SoilMachine flood/seep/cascade）：地形与 P1 完全一致，
    `wet=4,698 / total=73.28 / maxDepth=0.07790`（水层只记录水，不额外切地形）。
  - 图：`build/sh-terminal/overview.png`（左=生产基线，中=P1 地形，右=变化叠地形）。
  - ⚠ 曾有一组 53.997/26.680 的数字，是清理 P2 relay 时误删默认
    `setHardnessProvider` 的无效结果；硬度恢复后默认 SHA 回到 `a9f11665…`。

**P1 已设为生产默认（2026-12-12，用户目检接受）**：

- `ProcessContext.FLAT_COVERAGE_DEFAULT` 默认开；`-Dgeogenesis.erosionFlatCoverage=false`
  是退回旧基线的实验臂（坡度闸门 + 终止丢弃）。
- 生产默认 `ParticleTile.build` 已按该开关启用 `flatCoverage`，不是探针私有路径。
- ⚠ **更正（2026-12-13）**：P1 的“footprint 终止落回”**没有**进生产默认 ——
  `TERMINAL_DEPOSIT_DEFAULT` 仍是 `false`（W0.5 于 2026-12-11 撤回），生产默认在平坦区
  终止即丢弃余沙。P1 的终止落回数字是 `ShTerminalDepositProbe`（`terminalDeposit=true`）的
  实验臂结果；用户目检接受的 `overview-p1.png` 与哈希 `d3a134e6…` 都是“覆盖 + 丢弃”臂。
  要开启落回须显式 `-Dgeogenesis.erosionTerminalDeposit=true`（会改地形基线，需单独 A/B）。
- identity 固定写入 `|flatCoverage=on|off`；两种策略不共用磁盘缓存。
- `CACHE_SCHEMA_VERSION`：P1 219→**220**，W1 降水 220→**221**，后处理整合 221→**222**
  （默认产出变化，旧预览缓存必须失效；现值以代码常量为准，2026-12-13 为 222）。
- 对拍：
  - 新默认（P1）：`deltaSha=770af9634fded78e8cb66094cea590354d30db78186f396b8da0c1b49fc6f58f`
  - 旧基线（`-Dgeogenesis.erosionFlatCoverage=false`）：
    `deltaSha=a9f11665954e95f7181490525da0c7c2fadde21edf3725e9d2550b50ca6d3ccb`
- 视觉验收不再用游戏内全管线预览：独立 `runPreview` 走 `sampleCellCoarse` 不含侵蚀；
  游戏内精确预览每像素跑完整 chunk+水文，过慢。

**P1 视觉验收路径（2026-12-12 补，替代“用游戏预览看 P1”）**：

- 独立 `runPreview` 的 `LargeAreaSampler` 走 `sampleCellCoarse` —— **不含侵蚀**，
  所以它渲染再久也看不到 P1，不能当 P1 验收。
- 游戏内精确预览每个纹理像素都走 `getChunkCells`（含水文 region 求解），
  P1 下加载时间不可接受；也不适合当 P1 的快速目检入口。
- 新增诊断 `runP1RegionRenderProbe`：只消费生产 `ProcessRuntime.exactP`
  （4-owner + 10wu 混合结果），**不跑水文**，直接把区域画成 PNG。
  - P1 条（现默认）：`gradlew runP1RegionRenderProbe -PprobeArgs="22500,-2050,192,p1"`
  - 旧基线条：同上再加 `-Dgeogenesis.erosionFlatCoverage=false`，tag 改 `base`
  - 输出：`build/p1-region/overview-base.png` / `overview-p1.png`
  - 参数用逗号分隔（空格形式会被 Windows 路径拆坏）。
- 192² @ (22500,-2050)：base `mean|Δ|=0.001487 / max=0.046920 / 83.25%`；
  P1 `0.001650 / 0.048964 / 90.00%`；净侵蚀 `-36.010 → -41.642 e`。
- 该探针只做渲染，不改生产；P1 是否默认仍由用户看这两张图裁定。

**W1 降水→侵蚀撒点（2026-12-12，用户目检接受，默认开）**：

- 默认开；`-Dgeogenesis.erosionClimate=false` 退回旧撒点。只在 `ErosionEngine.spawnAt`
  用降水调制撒点概率（`0.35 + 1.30·rain`，clamp 到 1），**不改单滴侵蚀/沉积公式**。
- 降水按 146² tile 缓冲做 9×9 粗采 + 双线性（`ParticleTile.climateGrid`），
  不逐液滴跑气候链。
- 湿润窗 192² @ (22500,-2050)，precip 0.491~0.766（mean 0.567）：
  净侵蚀 `-41.642 → -43.055 e`，mean|Δ| `0.001650 → 0.001692`。
- 干旱窗 192² @ (14500,7500)，precip 0.010~0.039（mean 0.020）：
  净侵蚀 `-217.476 → -67.307 e`，mean|Δ| `0.006001 → 0.001877`，
  max|Δ| `0.056544 → 0.021154`。
- 当时默认（2026-12-12，尚无后处理阶段；P1 + 降水撒点）：`deltaSha=d3a134e6…`；
  旧臂（`-Dgeogenesis.erosionClimate=false`）：`deltaSha=770af963…`。
  现整体默认（后处理阶段开）为 `1cee464e…`，`-Dgeogenesis.postProcess=false` 回 `d3a134e6…`。
- 图：`build/p1-region/overview-climate-compare.png`（湿润）、
  `overview-dry-climate-compare.png`（干旱）。干旱窗沟谷明显变浅，湿润窗变化较小。

**W1 水文气候 A/B（2026-12-12，诊断，默认关）**：

- `ModelHydrologyProvider` 增加 `-Dgeogenesis.hydrologyClimate=true`：region 5×5 粗采
  降水均值映射到 `LakeWaterBalance.Climate`（均值 0.5 保持 0.004 基线）。
- 探针 `runHydrologyClimateProbe`：单次 `HydrologyPipeline` 窗口，不走 provider 预热。
- 结果：湿润窗 128wu 河道 90→91；极湿窗 1→1；干旱窗 0→0。**没有可见的河/湖变化**，
  不设默认、不升缓存。
- 原因：region 均值把空间差异抹平；当前河网密度主要由地形/阈值决定，降水不是限制项。
  若要让气候真正影响水文，下一步必须做**逐格降水/产流**，不是继续调 region 均值。

**S2.5a SurfaceTile 生产共享状态（2026-12-12；现随后处理阶段默认开，不改产出）**：

- 默认随后处理阶段开（`PostProcess.on("geogenesis.surfaceTile")`）；仅 A/B 用
  `-Dgeogenesis.surfaceTile=false` 关闭。`ParticleTile.buildInternal` 在生产 tile 上构建只读
  `SurfaceTile`（48wu owner）：地形 `pre+delta`、岩性/层位/材料、温度/湿度/降水、
  海面/海掩膜、supply；水/河湖由水文写回。
- `ProcessRuntime.surfaceAt(x,z)` 暴露该共享状态；`SurfaceCellAdapter` 往返
  `runSurfaceCellRoundTripProbe` PASS（e/height/material/climate/rock/water 全 0 差异）。
- 当时（2026-12-12）单独接入不改产出：默认与 `-Dgeogenesis.surfaceTile=true` 的 `deltaSha`
  均为 `d3a134e6…`；整体后处理默认现为 `1cee464e…`，`postProcess=false` 才是 `d3a134e6…`。
- 探针 `runSurfaceTileProductionProbe` 输出 `build/surface-tile-prod/surface.png`；
  48² @ (22500,-2050)：sea=0/land=2304/material=2304，precip 0.509~0.594。
- 这是后处理联动的底座：后续水文/风蚀/材料都读写这一份状态，不再各建平行字段。

**S2.5b 水文写回 SurfaceTile（2026-12-12，代码已接，运行验证待快速夹具）**：

- `GeoGenesisTerrain.applyHydrologyValley` 在列循环后调用 `writeSurfaceWater`：
  把 `lakePlan/fillWater/waterSurfaceY/carvedGroundY` 写回同一 48wu `SurfaceTile` 的
  `waterDepth/waterSurfaceY/waterKind/sea|lake|channelMask`；只读已完成的 tile，不触发生成。
- 多个 block 列落到同一 wu 格时取更深水面与更强类型（sea > lake > river）。
- 当时默认关（`-Dgeogenesis.surfaceTile=true` 才写）；2026-12-13 起随后处理阶段默认开，
  仅 A/B 用 `-Dgeogenesis.surfaceTile=false` 关闭。整段关闭（`postProcess=false`）的旧基线
  仍为 `d3a134e6…`。
- ⚠ 运行验证未完成：单个生产 chunk 的水文冷启动实测 >5 分钟（已知 region 求解成本），
  不适合做快速门禁。下一步先补“小合成水文夹具”验证写回映射，再接风蚀读湿区掩膜。

**S2.5b 快速夹具（2026-12-12）**：`runSurfaceWaterWritebackProbe` 用合成
`HydrologyBlockCarvedColumn` 验证 block→wu 映射、海/湖/河/干列、同格深浅聚合与掩膜，
**PASS**；不跑真实 region，绕开冷启动。

**S2.5c 风蚀 v2（2026-12-13；SoilMachine 风粒子机制；现随后处理阶段默认开）**：

- 机制按 `参考/survey/SoilMachine/source/particle/wind.h` 重写（第一版只有风向平移 +
  小弹道，每步接触沉积，图上只有格点斑点）：
  - **3D 速度 + 贴地投影**：接触时 `v ← mix(v, v − (v·n)n, friction)`，飞行受重力
    ⇒ 粒子顺坡爬升、翻过山脊后腾空、在背风侧落回；
  - **接触只侵蚀，飞行才沉降**（`suspension` 按粒度：sand 0.20 / silt 0.06 / clay 0.03），
    一半落上一格、一半落当前格；
  - **粒子绑定一种搬运粒度**：出发地没有可蚀粒度就立即失效；只从含该粒度的地面起沙。
- 与参考的三处差异（本项目约束）：① **不做参考式逐层改高 + cascade**：只把每格净质量
  变化按“厚度=高度”回灌到同一条 delta 管线（`ParticleTile.applyWindHeights`，128² 全域写，
  避免 owner 边界的混合稀释带）。**风蚀改地形是必然结果，不是开关**；② 接触捕获：落到
  不可蚀/湿/水面时卸下载荷（参考里这种粒子滑到出界、载荷消失；无限世界必须守恒）；
  ③ halo + 全局粒子集（见下）。
- **全局粒子集 + 只写回 owner**：粒子身份 =（世界种子, 世界格, 序号），按世界行优先序处理，
  与 tile 无关 ⇒ 相邻 tile 对重叠区模拟同一批粒子、同一次序；单粒输运距离取三角分布、
  封顶 `reach = 20 = halo/2`，保证因果锥落在相关 tile 的仿真域内。一格的侵蚀/沉积
  只由拥有它的 tile 写回一次（跨 tile 精确守恒）。实测：把 owner 平移 12 格重跑，
  **2304/2304 格逐位相同（maxDiff 1e-16）**；owner 边带/内部带 |Δ| 比 0.97~0.98（无网格偏置）。
  邻居 scratch 对同一 owner 的预测平均差 1.2e-3（= 格内细粒质量的 ~0.6%）——这是
  「跨域边缺少更上游信息」的二阶差，不是 owner 缝。
- **共享环境格子化（性能）**：冷态 `base.sample`/`sampleTerrain` 实测 0.6~1.0 ms/点，
  128² 域逐格采样要 12 s。改为：地形取 pre+delta（逐格）；气候 9×9 节点双线性；
  岩性 = 层号逐格（细尺度）+ 构造取 16wu 块中心（粗尺度）+ 陆/海按格子自己的海拔；
  风逐格（纯函数）。单 tile 风蚀 12 s → **~0.03~0.11 s**（3×3 owner、3 组参数共 ~3 s）。
  近似代价（20736 格）：降水 meanAbs 0.0003、温度 0.0014、湿度 0.0047；岩性 0 格不同；
  风化层厚度 meanRel 0.4%（max 5.5%）；主导粒度 0 格不同。
- **修掉两个真 bug**：
  ① `buildSurface` 曾把 `TileGeometry.Owner.originX()`（128² 提取区起点 = 锚点 −40）
     当成 48wu owner 原点 ⇒ SurfaceTile 落在 `[x−40, x+8)`，而 `surfaceTileIfCached`
     按 `[x, x+48)` 查 ⇒ 真实水文写回会抛 `out of tile`。已改为锚点 `owner.x()/z()`。
  ② 岩性只按块中心采样时，海岸块中心在海上 ⇒ 海底岩性铺到陆地格，图上出现 16 格宽
     黏土斑块。已改为「层号逐格 + 构造块中心 + 陆海口径逐格」。
- 生产钩子：当时 `-Dgeogenesis.windErosion=true`（默认关）；现随后处理阶段默认开，
  仅 A/B 用 `-Dgeogenesis.windErosion=false` 关闭。风蚀开启时自动启用 surfaceTile，在
  `ParticleTile` 构建 SurfaceTile 之后执行一次；identity 追加 `|wind=on`。生产钩子与
  诊断手动臂 `materialHash` 逐位相同（`64204bf725b00371`）。
- 干旱窗 3×3 owner @ (14500,7500)（144wu = 288 块；precip 0.010~0.028、wind 0.40~0.55）：
  **默认参数＝深时档（48 粒/格、容量 0.10、strength 0.30）**：水蚀 delta 是深时量级，
  微风档（24/0.05/0.05）在方块量化下不可见、时间尺度也对不上。微风档实测：
  changed=17426/20736（陆地 17430），
  meanAbs(land)=0.0182、maxAbs=0.1499；owner removed=1217.9 / deposited=1205.2
  （净流出 12.7）；全域守恒 removed=7560.45 = deposited 7256.88 + toWater 21.58
  + exported 282.00，残差 2e-10。subtle / strong 两档 meanAbs(land)=0.0104 / 0.0287。
  **高度变化**（净质量→高度）：mean|dh|=0.018 / 0.010 / 0.029 块，max=0.15 / 0.12 / 0.18，
  方块台阶（floor 跨整数）占陆地 1.8% / 1.1% / 2.9%。
  深时档 + 供沙开（砂岩沙席 ~1 块）：meanAbs(land)=0.167、height mean|dh|=0.116 块、
  max=0.70，方块台阶 11.3%；更重档 11.7%，已饱和（容量不再是限制）。
  深时档仍低于 1 块均值 ⇒ 方块台阶是沿等高线的散点，不是连续沙丘；再放大需另行标定。
- 图：`build/wind-erosion/wind-k3c.png`（3 组参数 × before / 干湿×风驱动 / after 材料类别 /
  红=沉积 蓝=吹蚀）。风带沿地形脊谷连续，跨 owner 边界无网格。
- **已默认化**（2026-12-13 起随后处理阶段开）；材料也已由 S2.5d `SurfaceCover` +
  `GeoGenesisGenerator.coverBlock` 映射到原版表层方块，游戏内可见。
  （上面“仍不默认化/尚未映射”是 2026-12-13 之前的历史判断。）
- 生产接线位置（修正 2026-12-12 的判断）：风蚀**不需要** tile-complete 钩子 —— 它在
  SurfaceTile 构建时执行，此时河湖掩膜未知（只有海面），干湿由降水决定；跨 tile 靠
  halo + 全局粒子集。真需要「等水文写回后再跑」的只有“河湖湿岸抑制风蚀”（影响可忽略）
  和“材料 → 方块投影”（单格局部过程，可在 chunk 内做），都不需要 36-chunk 完成信号。

**S2.5d 材料 → 表层方块（2026-12-13，应用落地层，默认随后处理阶段开）**：- **分工**：群系仍决定植被基线（草/灰化土/砾石丘陵/沙/岩）；只有<b>露土</b>群系
  （SAND/STONE，即沙漠/恶地/石质）才由材料粒度决定露出的覆盖物。
  `SurfaceCover`（`worldgen/surface`，纯 Java）给类别，`GeoGenesisGenerator.coverBlock`
  做唯一的类别→原版方块映射（不新建方块）：
  | 类别 | 方块 | 语义 |
  |---|---|---|
  | SAND | `sand`（恶地 `red_sand`） | 沙席 |
  | SILT | `coarse_dirt` | 粉砂席/黄土 |
  | CLAY | `clay` | 干湖/黏土坪 |
  | GRAVEL | `gravel` | 砾石滞留面（deflation lag） |
  | BARE_ROCK | 该列地层岩块 | 吹穿/未风化 |
  | VEGETATED | 群系基线（草/灰化土…） | 不动 |
- 阈值集中在 `SurfaceCover`（`MIN_SAND/MIN_FINE/MIN_GRAVEL/TIE`）；主导粒度份额接近时用
  逐格确定性键抖动 ⇒ 不出沿份额等值线的边界。
- **材料投影**：`CellGenerator.extractFromTile` 在施加侵蚀增量后，从已完成的 owner
  `SurfaceTile` 取材料写回 `Cell.material`（每行缓存最近 owner；未启用共享状态时零变化）。
  落块层此后只认 `Cell.material`。
- **荒漠供沙（设计口径 + 已实现的数据规则）**：沙只来自 ① 砂岩/花岗质基岩的风化；
  ② 风再搬运的集中。规则落在两处、都是数据表不是群系硬编码：
  - `RockType.sandYield()`（SANDSTONE 1.0 / GRANITE 0.6 / GNEISS 0.45 / ANDESITE 0.3 /
    SCHIST 0.25 / BASALT 0.2 / SHALE 0.1 / LIMESTONE 0.02）；
  - `WeatheringField.sample` 的干区风成砂席：`厚度 = maxRegolith × 干燥度 × sandYield × 0.25`，
    粒度按风选（砂 0.85 / 粉砂 0.12 / 黏土 0.03），湿区不生效。
  - 当时开关 `-Dgeogenesis.drySandSupply=true`（默认关）；现随后处理阶段默认开，
    仅 A/B 用 `=false` 关闭（关闭时逐位等于旧口径）。
    打开后砂岩干旱区约 1 块沙席、花岗 ~0.7、页岩 ~0.3、石灰岩几乎 0 ⇒ 沙漠不再一律铺沙，
    黏土/碳酸盐岩区露砾石滞留/黏土/裸岩。
- 默认随后处理阶段开（应用落地层）；仅 A/B 用 `-Dgeogenesis.surfaceCover=false` 关闭。
  只改表层方块，不改高度/水文/侵蚀产出；
  整段关闭（`postProcess=false`）时 `deltaSha` 仍 `d3a134e6…`。
- 干窗 3×3 @ (14500,7500) 方块层统计（land=17430）：
  - 风蚀前：`SAND=16721 SILT=709`；
  - 风蚀默认（24 粒/格、strength 0.05）：`SAND=14879 SILT=584 CLAY=1 GRAVEL=1941
    BARE_ROCK=25`，**改类 2245 格（12.9%）**；
  - subtle / strong：改类 1134（6.5%）/ 3575（20.5%）。
  ⇒ 风蚀在方块层表现为“沙席被吹成砾石滞留面/裸岩条带，沙在背风侧集中”，
  就是沙漠 pavement 的观感。
- 图：`build/wind-erosion/s25d.png`（首行 before/驱动场；每组一行 after 方块 + 红蓝变化）。
- 未定项：湿润区是否也露出材料（草皮下土壤）——当前保持群系植被，等用户裁定；
  若荒漠显得太“裸”，下一步调干区供沙（会改地形基线，需单独 A/B）。

**S2.5e 盆地沉积（2026-12-13，默认随后处理阶段开）**：

- `GeoGenesisTerrain.applyHydrologyValley` 在雕刻后、共享状态写回前调用 `depositSediment`：
  湖底/河床沉积物**同时改床高与材料**（高度是必然结果，不是开关）。
- 厚度：湖 = 水深 × 35%、上限 0.6 块；河 = 水深 × 20%、上限 0.3 块；海列与 ≤0.5 块浅水
  不沉积。加积保证至少留 ~1 块水柱（采不到“填平湖”）。
- 材料按厚度加权并入床面：湖 = 粉砂 0.45 / 黏土 0.50；河 = 沙 0.55 / 砾 0.40。
  共享 `SurfaceTile` 的水深同步减去沉积厚度（`writeColumn` 用 `sedimentThickness`）。
- 默认随后处理阶段开；仅 A/B 用 `-Dgeogenesis.basinSediment=false` 关闭。`identity` 记 on/off。
- 夹具：`runSurfaceWaterWritebackProbe` 新增几何/材料/加积检查（湖 cap 0.6、河 0.3、
  浅水/海 0、床面材料配比、床高 +0.6、贴水面不再加积），**PASS**。
- 未做：海洋沉积；沉积物来源与风蚀/水蚀的逐粒耦合（当前是列级加积规则）。
  河口三角洲是侵蚀-水文-沉积的**输出现象**，当前该窗口尚未自然出现，不单列模块实现。

**W1-B 粒度沿程分选（2026-12-13，默认随后处理阶段开）**：
- 机制（借 SoilMachine 侵蚀链 + geotransport 沿程衰减，全部在现有 `ErosionEngine` 液滴内）：
  - 每个液滴带一份**按粒度分开的载荷**（砾/砂/粉砂/黏土），每格带一份按粒度分开的松散层；
  - **起动分选**：侵蚀按「厚度 × 起动性」（`MOBILITY = 0.30/1.00/1.45/0.55`）取料 ——
    砂/粉砂先走，砾石与黏土滞后（坡面被剥蚀后剩砾石滞留面/裸岩）；
  - **沿程磨损**：每步砾石→砂 1.5%、砂→粉砂(3/4)+黏土(1/4) 1.0%（参考 `water.h:83-84` 的
    `EROSIONRATE/ERODES` 侵蚀链，改为连续比例）；
  - **沉降分选**：沿程沉积按「载荷 × 沉降性」（`SETTLING = 2.2/1.0/0.45/0.18`）落，
    粗的先落、细的走得远（geotransport `path.cu` 的 `att *= exp(-decay·dt)`）；终止落回不分选；
  - **溶质**：基岩被蚀掉的部分里，可溶份额 = `0.35 × 溶质潜力` 记为溶质随水输出，
    不变成碎屑（石灰岩暖湿区最多）；只记去向、不改高度。
- **高度不归账本管**：搬走多少/放下多少仍由原液滴公式决定（`delta` 逐位不变）；
  账本只决定「哪一层被搬走、落下的是什么」。局部级联（`cascadeLocal`）搬表层时配比跟着走。
- 接线：`ParticleTile` 在引擎跑之前按 146² 缓冲铺每格来源配比（逐格岩层号 + 16wu 构造 +
  气候节点插值，与共享环境同一口径）；引擎跑完后 `SurfaceInput` 的材料改读**账本终态**
  （剥穿风化层 = `SurfaceMaterial.EMPTY` → 落块层露基岩）。
- 默认随后处理阶段开（水蚀的一部分）；仅 A/B 用 `-Dgeogenesis.grainTransport=false` 关闭
  （届时自动启用 surfaceTile；需要 regolith 侵蚀）。
  `identity` 追加 `|grain=on`，不与未开的缓存共用。
- 验证（生产 `ParticleTile`，k=2×2 owner）：
  - **高度逐位不变**：同 owner 开/关账本 `deltaSha` 都是 `d5e27489…`；默认 owner 集合
    当时（2026-12-12）默认 owner 集合三臂（默认/`surfaceTile`/`grain`）都是 `d3a134e6…`；
    整体后处理默认现为 `1cee464e…`，`postProcess=false` 回 `d3a134e6…`；
  - **守恒**：`期初松散层 + 基岩碎屑 = 期末 + 输出`，残差 1e-7（0.0000%）；
  - 高起伏窗（22464,−2064）：沿程沉积按液滴步数 5→30，砾石份额 0.365→0.167、
    粉砂 0.173→0.328、黏土 0.024→0.075，`meanRank` 0.86→1.31（**单调变细**）；
    侵蚀格砾石 0.257→0.325、粉砂 0.245→0.180（变粗）；37.2% 的格改类
    （砂→砾石滞留/裸岩），剥穿 3.4%；
  - 干旱窗（14496,7488）＋`drySandSupply`：期初 76.8 e/owner（风成砂席），
    期末 43.9，剥穿 28.5%，覆盖从全 SAND 变为「分水岭留沙 + 水系沿线砾石/裸岩」
    （45% 改类）；不开供沙时 76.6% 剥穿（干区风化潜力只有 0.25 块，水蚀平均搬 0.16 块）
    ⇒ **供沙与粒度必须一起评估**。
- 图：`build/grain-transport/{hill,dry,drysand}.png`（前=风化潜力 / 后=水蚀分选 / 变化）。
- 未做：沉积物反馈到侵蚀硬度（松散沉积仍按基岩硬度参与下一轮）；材料平滑
  （份额分选保持逐格精确，方块层有少量单格斑点）。

**W1-C 空间降水 → 产流（2026-12-13，默认随后处理阶段开）**：
- 借 wegener 的 **Budyko 归一化径流系数**（`MacroHydro.java:6779-6803`）：
  `PET = (0.08+0.62·S((T+6)/36))·(1.12−0.20·S(P/0.80))`、`phi = 0.40·PET/P`、
  `raw = 1/(1+phi)`、`C = clamp(raw/rawRef, 0.25, 1.25)`；本项目把温度映射为
  `T = 15 + 15·t`、参考气候取 **P=0.5 / t=0**，`factor = (P/0.5)·C` 夹到 [0, 1.55]。
  **参考气候处 factor 严格 = 1.0** ⇒ 平均气候下河网不动，只有偏离参考处增减产流。
- 接线（全部在现有水文管线内，不另造水场）：
  - `LakeWaterBalance.solve(..., runoffWeight)`：汇水格数口径不变（`fed`/盆地规模判据不动），
    换算水量时用 `Σ 倍率`；
  - `RiverNetwork.build(..., runoffWeight)`：源项 = `runoffPerCell × 倍率`；成河门槛不变；
  - 耦合轮的 `captureOut` 与边界入流同口径加权；
  - `ModelHydrologyProvider` 按 32 块粗格采气候 + 双线性（每 region 约 24² 次采样，
    逐格采样要 12 万次气候链不可接受）；`runoffWeight` 索引口径与 `WindowOutlets` 一致。
- 默认随后处理阶段开；仅 A/B 用 `-Dgeogenesis.hydrologyRunoff=false` 关闭。
  region 缓存指纹含该键，不与关闭臂共用。CONTINUOUS 河型 + 倍率直接拒绝（只支持 D8）。
- 探针：`runHydrologyRunoffProbe`（同窗口、同 JVM 跑 uniform 与 spatial 两遍生产管线；
  判据 = 参考气候 factor=1.0、干窗河道减少、湿窗增加）。
- 未做：湖泊蒸发也空间化（当前 evaporation 仍是均匀 0.002）；`WorldBasinFlow`（世界图
  证书路径）未接倍率（生产 `HIER=false` 不走它）；共享边界/大泽的收支仍是均匀口径。
- 实测 A/B（`runHydrologyRunoffProbe`，同窗口同 JVM 两臂；已含温度项）：
  - 湿窗（45000,−4100，倍率 0.88–1.55、均值 1.08）：河道 303→312（+9，新增 66 / 消失 23，
    温度抬高 PET 后比只按降水的 +26 温和），湖格 14324 不变（该窗湖泊均已蓄满至 sill）；
  - 极旱窗（29000,15000，温度修正前口径倍率 0.005–0.019、均值 0.010）：河道 9→0
    （1939 个干河床掩码格消失；含温度后只会更干，结论不变）。
  ⇒ 极端窗口效果剧烈、平均气候几乎不动。若要让极旱区仍保留少量季节性河道，
  可给 `factor` 加下限（当前无下限，`P→0` 时倍率 →0）。

**W2 弯道断面不对称（2026-12-13，默认随后处理阶段开）**：
- 借 Meandering-rivers 的曲率定义（`meanders-channel.cpp:74-92`，κ = (r'×r'')/|r'|³）
  与「凸岸/凹岸」概念；只改现有 `SegmentIndex` 的**断面深度目标**，不改中心线、
  不改水面、不填高（内弯只是少挖，床面仍在侵蚀后地形之下）。
- 骨架折线逐节点曲率存进段索引（2 个/段，按段参数 t 插值）；列命中时按
  「偏移方向 × 曲率符号」判定内/外弯：内弯少挖（保底 0.75 格，不断水）、
  外弯加深（最多 +0.9 块）；横向形状 `4r(1−r)`（中心与岸缘为 0，无中心折痕/岸缘阶跃）。
- 默认随后处理阶段开；仅 A/B 用 `-Dgeogenesis.riverBend=false` 关闭。
- 夹具 `runRiverBendProbe`：合成正弦弯道（λ=64、振幅 6、半宽 3）打印断面试件与
  内/外弯均值深度，验证符号与幅度；`SegmentIndex.ofSegments` 与 `curvatures` 与生产同源。
- 已知限制：生产骨架的 meander 振幅只有 0.6 块（当初为消除折线感、不是造蛇曲）
  ⇒ κ 小、不对称只有 0.1~0.2 块的量级；要做**明显曲流**必须先有更大的中心线侧移，
  该侧移已在「W2 后半 中心线侧移」接入（同一生产骨架，不靠逐格偏移补）。

**W1-A 风蚀湿岸阻尼（2026-12-13，风蚀的一部分，默认随后处理阶段开）**：
- 风蚀在 tile 构建时执行、早于水文写回，拿不到河湖掩膜；但侵蚀核自己的汇流场 `dis`
  是高召回河道代理（W0.6 实测 top10% recall 0.974、precision 0.16）。
- 做法：把 146² 汇流场发布进共享环境（`SurfaceTile.discharge` 与 `SurfaceHalo.Column.discharge`），
  风蚀的可蚀度按 `smoothstep(WET_DIS0=4, WET_DIS1=10, dis)` 乘 `(1 − 湿岸权重)`。
  **只降起沙、不做水面捕获** —— 水面捕获仍只认海面，避免把非河道格误当水体吞沙。
- 关闭时 `dis` 不收集、权重恒 0 ⇒ 逐位不变（生产钩子 materialHash 仍 `42f83915…`）。
  打开时 `identity` 追加 `|wetbank=on`。
- 湿岸已并入风蚀（不是独立开关）：风蚀开启即收集汇流场并阻尼；A/B 用
  `-Dgeogenesis.windErosion=false` 关整段风蚀。
- 实测（14500,7500 平坦干沙窗，light 档）：meanAbs(land) 0.04294 → 0.04285，几乎不变 ——
  该窗绝大多数格 `dis < 4`（平坦区液滴早停），湿岸阻尼只作用在少数汇聚格。
- 高起伏窗（22464,−2064，3×3 owner，light 档）：总侵蚀 528.25 → **487.36（−7.7%）**，
  沉积 523.46→482.77、输出 4.78→4.59；`toWater` 恒 0（只降起沙、不做水面捕获）。
  探针分栏显示谷底格（dis≥4）是**沉积**区（|Δ| 0.0029 vs 其余 0.0012），
  说明“湿岸”在风蚀里主要压的是起沙、不是负载搬运。

**W3a 干盐滩（2026-12-13，默认随后处理阶段开）**：
- 借 wegener `SaltPlayas` / `MacroHydro.nearDryLakeInfo` 的判据思想（极旱 + 封闭洼地 ⇒
  盐滩而不是湖）；闭合证明仍用本项目自己的盆地机制（优先洪泛 `equilibrium`/`resolved`）。
- 现状（要修的伪影）：`assumeFullWhenUnfed` 的兜底让“没有来水信息”的内流盆按满湖发布
  ⇒ 干燥区出现湖。W3a 在 `LakeWaterBalance` 里加一条：**无上游（`fed=false`，恰是兜底的
  作用域）+ 平均产流倍率 < 0.08（≈降水 0.16）+ ≥4 格**的盆地判为**干盐滩** ——
  不发布水面，但仍登记为盆地（`basinId` 照写）⇒ 河网的「湖即汇」照旧在盆边界截流。
  有上游的盆仍交给加权水量平衡（水不够会自然 liquidate，连盆都不登记）。
- 盐滩依赖空间产流场（倍率场即干燥度）：默认随后处理阶段开 ⇒ 两者一起生效；
  若只 A/B 打开 `dryPlayas` 而关掉 `hydrologyRunoff`，不产生效果是**有意的**
  （没有空间干燥度就没有盐滩）。
- 夹具 `runPlayaProbe`（29×29 合成内流盆：全窗潜在湖格、无非湖出口 ⇒ 正是“满湖兜底”作用域；
  直接调生产 `LakeWaterBalance.solve`）：
  - 关闭：参考 841 湖格；极旱（倍率 0.05）**仍 841 湖格** = 伪影；
  - 打开：参考 841 湖格（不误伤）；极旱 **0 湖格 / 1 干盐滩 / 1 干盆**。
- 未做：盐壳/压平（原版无盐方块，只做“不发布水”）；喀斯特/冰斗亚类的专属地形形态。
  池塘是盆地水量平衡的**输出现象**（小盆即池塘），不单列分类成形项。

**W2 后半 中心线侧移（2026-12-13，默认随后处理阶段开）**：
- 参考口径：Meandering-rivers 是**中心线迁移**，不是逐格偏移（逐格方案 2026-12-12 已失败删除）。
- 位置：`DeterministicSkeleton.shape()` 产出的亚格折线之后、`OutletLakePrefix.attach` 之前
  —— 只动几何；trace/格路径、纵向水位、宽度律、拓扑全部不变。
- 实现（`RiverMeanderMigration`，纯几何）：
  - 沿弧长加一条有界正弦侧移（波长 36 块、最大 3.2 块），相位由折线起点确定性哈希；
  - **两端 48 块内渐隐** ⇒ 源头/汇口（JOIN）/湖口/河口端点坐标逐位不变；
  - **坡度自由度**：0.18~0.45 块/块的坡度把幅度 smoothstep 收到 0（窄谷/急坡不动）；
  - **走廊守卫**：侧移后床面（管线 bed 双线性）抬升超过 0.6~1.2 块按 smoothstep 收幅；
  - **自交守卫**：非相邻点间距 <1.6 块 ⇒ **整段回退原折线**（不逐格打补丁）；
  - 太短的折线（<8 节点）不迁移。
- 默认随后处理阶段开；仅 A/B 用 `-Dgeogenesis.riverMeander=false` 关闭（原表返回，逐位不变）。
- 验证：`runRiverMeanderProbe` 先合成自检（平坦床必须动、谷壁床必须明显收幅、
  端点钉死、位移 ≤ 振幅、关闭逐位不变），再在开关两态各导出生产骨架折线全部节点，
  供逐点对比（端点/位移/弯曲度）。
  - 合成：平坦床 maxDev=3.199 / Σ|偏移|=511；谷壁床 Σ|偏移|=46（走廊守卫收掉 ~91%）；
    关闭臂与输入逐位相同。
  - 生产窗（block 45000,−4100；47 条折线 / 6619 节点）：两臂节点数相同、
    **端点哈希逐位相同**（`b74366db…`）；**4429 节点移动（67%）**，
    最大位移 **3.2001 块**（振幅上限内）、平均 0.877 块；
    弯曲度总和 50.68→51.94（+2.5%）、总长 +3.3%；管线结果两臂相同（迁移在管线之后）。
  - 结论：W2 的断面不对称现在有 3 块级的弯道可用（κ ≈0.1/块 ⇒ 断面深浅差 ~0.3–0.6 块）。
- 未做：区域性大曲流/中心线输运耦合（需要更长窗口与沉积输运）。牛轭湖是截弯后由
  骨架与盆地自然产生的**输出现象**（W4 仅作连通性验证），不是独立子系统，不写窗口检测。

**W3b 喀斯特溶潭（2026-12-13，默认随后处理阶段开）**：
- 借 wegener `KarstTarns` 的判据思想（碳酸盐 + 温湿 + 圈闭洼地）与喀斯特含水层渗漏
  （`MacroHydro.cellChannelLoss` 的 `karstLeak`）；闭合仍由本项目的优先洪泛盆地机制证明。
- 判据：组内碳酸盐格占比 ≥ 0.5、平均产流倍率 ≥ 0.35（湿润）、面积 ≥ 8 格。
- 行为：水位 = **min(水量平衡水位, 盆底 + 4.5)**（只降不升，天然干盆不会被抬成水），
  且 **不产生地表溢流**（surplus 走地下，不注入下游、不造假溢流）；
  盆地类型记进 `LakeWaterBalance.Basin.Kind { LAKE, PLAYA, TARN }`（盐滩也改用它标记）。
- 岩性口径：`ProcessContext.rockTypeAt`（层号逐格 + 构造 16wu 块中心缓存 + 陆/海按基础海拔），
  与共享环境同一函数；provider 只在开关打开时按格采样（385² 窗口约 0.2–0.5 秒）。
- 默认随后处理阶段开（盆地分类是水量平衡的一部分）；仅 A/B 用 `-Dgeogenesis.karstTarn=false` 关闭。
- 夹具 `runPlayaProbe`（29×29 合成深碗，中心 62、鞍口 70；直接调生产 `LakeWaterBalance.solve`）：
  - 关闭：参考/极旱/碳酸盐湿润/非碳酸盐全部 841 湖格（旧行为）；
  - 打开：参考 841 LAKE；极旱 0 湖 + 1 PLAYA；碳酸盐湿润 **373 湖 + 1 TARN，
    水位 66.5（=盆底+4.5）、地表溢流 0**；非碳酸盐仍 841 LAKE（不误伤）。两态 PASS。
- 未做：真实窗口的碳酸盐湖对拍（当前探针窗未找到碳酸盐富集的内流盆）；
  冰斗的**专属成形**（终碛坝几何 + LGM 温度门控）——注意：**池塘与小溪本身不是待做项**，
  它们已经由既有盆地求解（小盆=池塘）与确定性骨架（小溪/支流）自然产生，
  不需要也不允许再写“窗口检测/追踪”这类平行实现；缺的只是喀斯特/冰斗等亚类的专属地形形态。

**C 冷启动性能（2026-12-13）**：

- 现象：世界创建卡在 `Preparing level`；jstack 显示结构环 `findBiomeHorizontal` →
  `getNoiseBiome` → `sampleCellLight` → `applyCachedTileDelta` → `exactP`：**每个群系点都触发
  整块 48wu 侵蚀 tile**。冷态单 tile 的 B 输入（146² 逐点）采样约 27 秒，结构环要查上千点
  ⇒ 启动可达数十分钟（`I2OneWayCouplingProbe` 记录的 1,396,172ms 同源）。
- 修复 1（根因）：`GeoGenesisTerrain.sampleCellLight` 改为**只读 B 场**（确定性、零 tile 触发），
  精确 P 只属于 chunk 生产管线。A/B 复现旧行为用 `-Dgeogenesis.biomeExactP=true`。
- 修复 2（并行，历史口径 2026-12-13）：当时 `CellGenerator.processWorkers` 按核数自适应
  （`max(4, min(12, cores-4))`，`-Dgeogenesis.processWorkers=N` 可覆盖）；现行默认见
  `ComputeBudget.processWorkers()`（`max(2, min(4, cores/2-1))`），不要再按本段旧数值配置；
  `BInputBlockCache.copy` 改为先算未占用槽、回头补等待槽，避免相邻 tile 在共享 32×32 槽上排队
  （20 核机器原来只用到 <1 核）。
- 修复 3（碳酸盐惰性）：`carbonateGrid` 只在盆地格被读取（盆地格必为陆地），改用
  `rockTypeAtLand` 跳过每格完整 `sampleE`；可读值逐位不变。
- 修复 4（批量采样快路径）：`ProcessRuntime.exactPIfReady` —— footprint tile 全部已完成时
  直接组装（与 `requestExact` 同一 `assembleBase + blend + assemble` 公式，逐位相同），
  不建 Subscription/CompletableFuture；水文窗口 353² 点批量读 P 不再每点一套 future，
  tile 未就绪时回退原路径。
- 实测（同一 `tree-smoke` 世界，seed=123456789、view-distance=4、20 核、12 worker）：
  - 单 tile 冷构建约 27 秒 CPU（`ErosionDeltaHashProbe` 单 owner 墙钟 39 秒，含 JVM 启动）；
  - 首个 region `(0,0)`：**836,433ms → 204,934ms**（约 4×）；
  - 后续 region：82,439 / 12,752 / 10,536 ms（tile 复用后迅速下降）；
  - 出生点 `Done`：**787.9s（约 13.1 分钟）**；修复前同一测试 20 分钟超时且卡在结构环。
  - 独立预览单 chunk（seed=12345，22500,-2050 附近陆地区域）：
    **486,464ms → 203,794ms**（火山几何/陆上门控按格记忆化，约 2.4×）；
    B 采样缓存 20 位无收益（233,774ms）⇒ 剩余主体是 region 内 tile 构建
    （侵蚀粒子/初始化），不是 B 采样缓存。
- 剩余：首 region 冷算仍约 3.4 分钟（窗口内约 256 个 tile 的构建/侵蚀粒子），
  这是 V2 地形采样本身的成本，属 B 轮（核心采样优化）。
- **水文列磁盘缓存（2026-12-13）**：每 chunk 的 `HydrologyBlockCarvedColumn`（region 求解
  的最终产物，约 4KB/256 列压缩）按 `ProcessContext.identity()` + `riversEnabled` 的
  SHA-256 落盘；游戏 `buildTerrain`、独立预览、配置屏预览三条入口启用，探针默认不写盘。
  实测单 chunk：**冷 202.7s → 热 18.0s（11.2×）**；往返守门 A 冷算 / B 同种子缓存读
  256 个 Cell **mismatch=0**（222.1s → 25.4s）。
  目录默认 `config/geogenesis/hydro_cache`（CWD），`-Dgeogenesis.hydroCache=false` 关闭、
  `-Dgeogenesis.hydroCacheDir` 覆盖；列语义变化时必须递增 `HydrologyColumnDiskCache.VERSION`。
  冷启动已从“卡死/数十分钟”降到“冷算分钟级、重复访问秒级”。

**B 轮 tile 内核优化（2026-12-13，纯记忆化/去重，产出逐位不变）**：

- 先量分段：`TileStageProbe`（`gradlew runTileStageProbe`，走生产 `ParticleTile.build`）
  单 tile **5.56s = B 输入 4.18s + 侵蚀核 1.08s + 表面装配 0.30s** ⇒ 瓶颈不在粒子循环，
  在 B 输入（146² 逐点 `sampleE`）。
- JFR 归因（`-Pjfr` 录制 `build/tile-stage.jfr`）暴露的重复计算：
  1. 构造采样把 `continentalAt` 调到**邻近板块种子坐标**（每点最多 72 次），
     每个种子都要扫 5×5 陆核格点、上百个瓣 ⇒ 同一种子在整块 tile 内反复重算；
  2. `sampleLayout` 与 `oceanTectonics` 对同一世界点各做一次完整构造采样
     （域扭曲噪声 + 全部种子大陆值）；
  3. `TectonicField.cellConst` 的 `AtomicReferenceArray.set` 触发
     `VarHandleReferences$Array.reflectiveTypeCheck`（JFR 约 20%）；
  4. `plateContAt` 每个采样点都对板块种子重跑一次 `CrustPropertyField.sample`；
  5. 构造对循环里重复取 `ca/cb`、重算 `cnx/clen/magSum/速度/sn`。
- 改动（全部是“同一确定性函数 + 同一输入”的复用）：
  - `V2InfiniteCrustField`：种子大陆值、同点构造采样、同点陆核值三组**逐线程精确坐标
    直接映射缓存**；键为 double 原始位，碰撞只重算。`setSeaFloor` 改变内海下限时
    递增 `cacheEpoch`，旧条目整体作废（线程本地缓存无法跨线程清空）。
  - `TectonicField`：`cellSlots` 改静态类型 `CellConst[]` + `VarHandle`
    `getAcquire/setRelease`（保持原子发布语义，去掉运行时元素类型检查）；
    `CellConst` 增 `continental` 字段，把种子处生产陆壳占比随格点常量一起缓存；
    删除成对循环里的重复几何/速度计算。
- 实测（同 owner，`runErosionDeltaHashProbe` 同参数）：
  - 单 tile（同 owner，冷缓存）：**5.56s → 2.40s**（B 输入 **4.18s → 1.08s**，约 3.9×）；
  - 4 tile 连续（共享 `BInputBlockCache`，新列比例逐块下降）：平均约 **1.15–1.61s/块**，
    B 输入平均约 **0.53s/块**，侵蚀核约 0.51s/块；
  - `deltaSha=1cee464e…` 与优化前**逐位一致**（纯加速，无产出变化）。
- 仍未解决：`V2InfiniteCrustField` 构造期分位标定（512×256 × 2 遍）约 **18–19s**，
  是预览/进世界固定启动成本；并行标定试过（19.4s→4.5s）但会改变产出，
  已撤回。要做必须先完成大陆/构造场共享缓存的线程安全审计，不能只加 `parallel()`。

**CPU 效率第二轮（2026-12-14，产出逐位不变）**：

- 现象：加载时 CPU 被吃满，机器无法做其他事；墙钟变快但总 CPU 反而随 worker 数暴涨。
- 根因与修复：
  1. **`Long` 装箱**：地形热缓存全是 `ConcurrentHashMap<Long,…>`，每点/每瓣装箱一次，
     JFR 分配采样中占 **92.8%**。新增 `LongObjectCache`（原始 `long` 键、4 路组相联线程本地表 +
     共享表兜底），并把 `ContinentField`、V2 大陆/弧岛/热点岛瓣场、`VolcanoRecipe` 换过去。
  2. **`cellConst` 槽位哈希缺陷**：`(cx*C1)^(cz*C2)` 让 `(1,-1)`/`(-1,1)` 这类对称格落同一槽、
     反复互相覆盖 ⇒ **918 万次 miss**，每次重建 `CellConst`。改 64 位混合哈希 + 1024 槽后
     miss 降到约 **1500**，构造期 **19.4s→5.5s**。
  3. **冷键惊群**：`LongObjectCache` 的 loader 改原子 `computeIfAbsent`，同一格只允许一个
     worker 构建，避免 N 个 worker 同时重跑昂贵大陆/瓣场。
  4. **逐次分配**：`MorphNoise.PerlinRidge/Billow.spectral()` 原来每次 `clone()`（占分配约 12%），
     改只读引用；`TectonicField.sample` 的窗口/速度数组改逐线程 scratch；
     `GrainTracker` 松散层从 `float[4][cells]` 改 `float[cells*4]` 交错布局（同格 4 粒度同 cache line）。
  5. **并发过拐点**：同一 768² 区域 324 tiles，8 worker = 93s CPU / 35.8s 墙钟；
     16 worker = 156s CPU / 20.7s 墙钟（墙钟仅快 1.73×，CPU 多 68%）。多出的核心在抢
     内存带宽/SMT，不是有效计算。**历史口径（2026-12-14）**：当时默认 `processWorkers` 为
     `max(2, min(8, cores-2))`，`B-P-tile` 线程为 `NORM_PRIORITY-1`。**2026-12-17 起现行口径**
     由 `ComputeBudget` 统一：`processWorkers=max(2,min(4,cores/2-1))`，`previewWorkers` 与
     `hydroSolveThreads` 各最多 2，全部 `NORM_PRIORITY-2`；`-Dgeogenesis.processWorkers=N`
     仍可覆盖。
- 实测：单 tile 分配首块 **392MB→137MB**、后续 **111MB→28–30MB**；默认 8 worker 下
  384² 区域（100 tiles）**CPU 17.4s / 墙钟 13.1s**；同区域 16 worker **CPU 60.8s / 8.6s**
  （墙钟仅快 1.52×，CPU 多 3.5×）。`deltaSha=1cee464e…` 逐位不变。

**P3 水层不默认化（2026-12-12 裁定）**：现有 P3 图是片状积水 + 零散斑点，
不是连续河道；`ParticleTile.water` 只保留为诊断状态。统一水要先解决水路由，
不能用这版水层冒充生产水面。

**Meander 单格外侧项尝试（2026-12-12，失败，已删除）**：

- 在 `simulateDrop` 里按曲率把 30% 侵蚀/沉积给弯道外侧 1 格；
- 生产 A/B：base eroded 36.98 / meander 37.26，改动 45.67%、max 0.0129 e；
- 图上河道/右下出现 **1-cell 棋盘/斑点**，与单格终止落回同类伪影；
- 代码、`MeanderProbe`、Gradle 任务已删除。结论：**不要用单格外侧偏移做 Meander**；
  若后续要做，必须按 Meandering-rivers 的中心线迁移（复用现有
  `RiverCenterlines`/`DeterministicSkeleton.applyMeander`），不能逐格偏移。

**P2 双 tile 粒子接力（2026-12-12，诊断，未通过）**：

> ⚠ **未通过**：tile-boundary relay 在 runtime 图上产生明显的 48×48 棋盘/网格；
> 改到 128 extraction 边界则出现大片边界淤积带。两种边界都不接受，**不得当生产方案**。
> 下面的 boundary=0 / 地形差只证明“状态能传过去”，不证明接缝质量。

- **代码已全部删除（2026-12-12）**：曾加过 `RelayDrop/ExitSink`、`buildRelay`、
  `P2RelayProbe`、`ProcessRuntime.exactPRelayDiagnostic` 及对应 Gradle 任务；它们
  破坏生产原生 seamless tile（40wu halo + 10wu blend），产生 48×48 棋盘/边界堆积，
  已全部回滚。下面是历史证据，仅用于说明“为什么不能走 relay”。
- `P2RelayProbe` 手工串 A→B（都在现有生产 `ParticleTile` 上）：
  - A 出口 8,791 drops，volume 8,538.7，sediment 15.11；
  - B 无接力：boundary=14.753；B 接力：**boundary=0.000**，出口继续带沙；
  - B 相对无接力臂改动 50.55%，`max|Δ|=0.0401 e`（≈9.5 block）；
  - B 又发出 13,619 drops（含本地），说明跨 tile 状态确实保住。
  - A→B→C 三 tile 继续：C 基线 boundary=7.2709；C 接力 boundary=0.0000，
    C 继续发出 17,647 drops；C 相对基线改动 47.78%、`max|Δ|=0.01474 e`、
    sum -7.6594→-9.4030。说明跨两道提取边界仍不丢状态。
  - 图：`build/p2-relay/overview.png`（B 无接力 / B 收 A 接力 / 变化叠地形）。
- **runtime 一环探针（2026-12-12）**：`ProcessRuntime.exactPRelayDiagnostic` 同步构建
  目标 8 邻 ring + 目标（`ParticleTile.buildRelay`），同点对比 P1 无 relay：
  `eP` 0.235785 → 0.234893（Δ -0.000892 e，约 -0.138 block），9 tiles 耗时 **33,179 ms**。
  但中心 tile 地形对照图显示效果明显：左上大面积红色淤积/抬高、谷道蓝色下切，
  `build/p2-runtime/overview.png`。说明单点差分小不代表 tile 级无效果。
  功能成立，但按点同步建 9 tile 太慢，不能直接进生产 `exactP`；且图上有明显
  48×48 棋盘网格（owner 边界 relay）——这是架构接缝问题，不是缓存/调参能修的。
  下一步必须改用**连续区域窗口**或**依赖有序 runtime**，不能继续在 tile 边界打补丁。
- **边界**：这是手工 A→B→C / 诊断 runtime 验证，尚未接进生产 `ProcessRuntime` flight；
  出口 drops 数量很大（A 8,791 / B 13,619 / C 17,647），生产接线前要加有界缓存/
  依赖窗口/聚合，不能无限堆。
- 生产默认：`exitSink/incoming` 均 null，默认 delta SHA 仍 `a9f11665…`。

**修正后的主线**：

1. 生产 P 改为 SH 统一 Drop 粒子：终止余沙落回；`discharge/momentum` 驱动；
   水滴自身形成河/湖/海，不再把独立水文作为主路径。
2. SoilMachine 水层/材料、Meandering 曲率项作为粒子模型的一部分，不做独立沉积规划。
3. 现有 `HydrologyPipeline` 仅作回退，直到统一粒子的水/湖掩膜能重建现有水面。
4. 无限世界：长寿命 Drop 会跨 tile，必须做**跨 tile 粒子接力**
   （`pos/speed/volume/sediment/age` 完整交接），否则 40 格 halo 会丢长途泥沙；
   具体接力/有界接力方案待定。
5. 生产默认未改：`ShReferenceProbe`/`ShTerminalDepositProbe` 是诊断；
   `ErosionEngine` 的 `terminalSingleCell` 默认 false，默认 delta SHA 仍 `a9f11665…`。

---

## 一、阶段边界与不可回归项

| 项 | 规则 |
|---|---|
| 第一阶段产出 | `B` 的 V2 链（`V2BaseProvider → V2InfiniteTerrain → V2InfiniteCrustField → V2ContinentLobeFields`）**不动**；不改 `MorphTerrainSampler.terrainSample` 的地形公式 |
| 已认可窗口 | 用户认可的 V2 出图窗口与 `verifyV2` 全项必须继续 PASS |
| 现有水蚀 | 保留 `process/ParticleTile` + `ErosionEngine` 作为唯一生产水蚀，不另起第二条侵蚀链 |
| 水文 | 目标是一体化后不再单独跑水文；当前 model 链暂作回退（见 §〇.1），不另造河网 |
| 方块 | 不新建方块/物品；表层材料只能映射到原版方块 |
| 参考 | 只借机制/公式/量级/观感，不复制代码；引用给路径 + 行号（许可证见 §四） |
| 验收 | 预览/探针必须走生产路径；「渲染图 = 实机」 |

**禁止事项**：

- 不把已排除编译的 `V2InfiniteTileTerrain` 试验后处理链接回生产（与现有侵蚀双算）。
- 不把全图分位、全图连通域、整图顺序液滴当作无限世界运行期方案。
- 不以加宽 halo/羽化代替跨 tile 守恒证明。

---

## 二、现状核查（2026-12-11，HEAD `01dcc64a`，`CACHE_SCHEMA_VERSION=217`）

### 2.1 生产后处理链

```
BaseWorldSampler.sampleE（B）
  → ProcessContext.sampleBase（含 v2 的 yB 钳制）
  → ParticleTile.buildInput（146² 输入）
  → ErosionEngine（液滴 + cascade）
  → ParticleTile.limitedDelta（tanh 限幅）
  → ProcessRuntime（四 tile 混合 + 缓存/回压）
  → CellGenerator.applyProcessDelta（e/height 更新 + 重分类）
  → GeoGenesisTerrain.getChunkCells
  → applyHydrologyValley（水文计划 + 雕刻/放水）
  → GeoGenesisGenerator.fillTerrainColumn（落块）
```

关键位置：

- 侵蚀 tile 几何：owner 48wu、halo 40wu、输入 146²（`process/TileGeometry.java:9-19`）。
- 侵蚀内核：`worldgen/erosion/ErosionEngine.java:522-784`（单滴）、`:696-763`（侵蚀/沉积）、
  `:786-842`（`cascadeLocal`）、`:846-959`（侵蚀/沉积平滑）。
- 装配：`ProcessContext.java:144-157`；v2 分支直接 `eB + delta`，不做 e 软顶。
- 混合：`ProcessRuntime.java:469-489`（10wu smoothstep，四 tile footprint）。
- 预算：`CellGenerator.java:136-137`（4 workers / 512 queue / 1024 completed）。
- 配置默认：`erosionEnabled=true`、`erosionStrength=1.0`
  （`GeoGenesisConfig.java:560-581`）。

### 2.2 现有水蚀的真实能力与边界

**已具备**：

- 多尺度液滴、岩性抗蚀（`RockType.resistance()`）、坡度门控、世界坐标哈希播种。
- 挖蚀与**回填**：液滴携带 `sed`，容量不足时沉积（`ErosionEngine.java:696-747`）。
- 局部重力塌落：`cascadeLocal` 只做邻域 settling，**不是热扩散/休止角模型**
  （`ErosionEngine.java:786-842`；热扩散已于 2026-07-31 删除，见 `:961-962`）。

**未闭合的账**（不能宣称整链质量守恒）：

| 环节 | 现状 | 后果 |
|---|---|---|
| 液滴终止与提前退出 | 自然结束及多处提前 `return` 没有统一余沙结算；生产默认 `segLen=0`，分段清零代码不执行（`ErosionEngine.java:610-618`，探针显式传入时才生效） | 这些是现有数值损失，不能直接当作已确认的物理出口 |
| 侵蚀/沉积平滑 | 仅海平面以上、有阈值与限幅，非守恒变换 | 局部体积变化不可归因 |
| `ParticleTile.limitedDelta` | `0.22*tanh(v/0.22)`，非线性限幅 | 单点有界，但总量不保 |
| tile 混合 | 四 tile 双线性/smoothstep | 混合本身不是通量交换 |
| 海侧输入 | 输入钳到 `max(eB,-0.05)`（`ParticleTile.java:113`） | 海底真实深度不参与液滴；最终装配又加真实 `eB` |
| 边界 | 无 tile 级出/入通量账本 | 跨 tile 输运只能靠 halo 近似 |

⇒ **结论**：现有水蚀是「局部笔刷内守恒 + 局部塌落」的视觉模型，不是可审计的物质输运模型。
第二阶段若要求「侵蚀/搬运/沉积/风化各自有质量边界」，必须新增显式账本，不能复用 `delta` 标量冒充。

### 2.3 水文：骨架吃的是 `P`，不是 `B`

- 生产骨架默认 `HYDRO_BED_ERODED=true`（`HydrologyPipeline.java:178-179`），
  bedSource 调 `pipelineHeightAtBlock(..., true)`（`:424-426`），映射到
  `ProcessModelTerrainInput.processHeightAtBlock`（`ProcessModelTerrainInput.java:73-103`）。
- 若要把气候只接给液滴、暂不改水文，必须显式固定水文输入（例如验证期用
  `-Dgeogenesis.hydroBedEroded=false` 走 `B`），或证明 `P` 逐位不变；
  不能默认「只接液滴」就不会影响河湖。
- `GeoGenesisTerrain.java:492-512` 的 `originalHeights` 是**侵蚀前快照**，只用于列计划的
  `originalGroundY` 与雕刻对照；**不代表河网按 B 求解**。
- 历史注释「河流在前、侵蚀在后」与代码相反（`GeoGenesisTerrain.java:554-557`、
  `GeoGenesisGenerator.java:1000-1008`）。
- 现有曲流只是 shape 层 X/Z 偏移（默认 amp=0.6、波长 24，
  `ModelHydrologyProvider.java:1846-1853`），`DeterministicSkeleton.java:3906-3911`
  明确「只动 X/Z，不碰 level/parent/lake」。
- 拓扑是严格 D8 无环（`DeterministicSkeleton.java:1155-1171,3052-3059`）；
  `selfApproachRadius` 默认 0（`ModelHydrologyProvider.java:1849-1850`），
  启用自贴近会判 DEAD_END（`DeterministicSkeleton.java:3401-3417`）。

⇒ 任何改变「骨架吃什么地形」的改动都会改河网/湖面，必须单独作为高回归风险项对拍，
不能混在「加一点沉积」里悄悄上线。

### 2.4 气候：生产有空间气候，水文却用固定常数

- 生产气候：`BaseWorldSampler.java:75-76` 建 `PrecipField(terrain::height, ...)`；
  `:161-173,251-257` 计算温湿与降水；`PrecipField.java:182-211` 含风、地形雨、雨影、焚风、海湿。
- 水文湖泊水量平衡用固定 `LakeWaterBalance.Climate(0.004, 0.002, 0.3)`
  （`ModelHydrologyProvider.java:207-209`），径流只该常数（`LakeWaterBalance.java:392`）。
- `GeoGenesisTerrain.java:326-331` 把 `riverDistance` 硬置 ∞，绿洲环断（既有已知缺陷）。

⇒ 这是「气候层生产、水文层常数」的双口径。第二阶段可以把空间气候变成侵蚀/产流输入，
但**接水文**会改流量、成河门槛与湖面，应作为独立阶段，不与坡面侵蚀同批。

### 2.5 岩性、土壤与表层

- 岩性：`StratumField` 生成层序与 `rockTypeId`；`RockType.resistance()` 已是侵蚀真实输入
  （`ProcessContext.java:137-143`、`ParticleTile.java:40-43`）。
- 土壤：**没有独立物理状态**（无厚度/含水/化学风化度）；`SoilInfluence` 只影响群系
  （`BiomeClassifier.java:315-320`、`SoilInfluence.java:145`），表层方块由落块规则选取
  （`GeoGenesisGenerator.java:1124-1186,1299-1307`）。
- 结论：第二阶段需要新增「可搬运表层库存」的最小状态；不能把现有群系代理当土壤质量。

### 2.6 死线与易误读项

| 项 | 事实 |
|---|---|
| `V2InfiniteTileTerrain` / `V2ChosenScaleTilePreview` / `V2DropletErosion` | 已从编译排除（`forge-1.20.1-47.4.10-mdk/build.gradle:197,228-236`） |
| `V2ReferenceErosion` / `V2ReferenceCoastal` | 仍编译，但唯一调用方是已排除的 `V2InfiniteTileTerrain` / `V2ReferenceElevation`；生产零调用 |
| `P1CellRenderProbe` 冻结输入 | 明确要求 `erosionEnabled=false` 且 `riverEnabled=false`（`:251-254`），**只守第一阶段资产**，不能当第二阶段验收 |
| `CellGenerator` 的 `landE/typeWeightsAt/sampleWu/erodedHeight` | 诊断专用，不是生产入口 |

---

## 三、参考融合

### 3.1 本地快照（2026-12-11 归档，详见 `参考/INDEX.md`）

| 参考 | 本地位置 | 快照 | 许可 |
|---|---|---|---|
| SoilMachine | `参考/survey/SoilMachine/` | `74d4498`（2023-05-06） | README 声明 MIT；快照无独立 LICENSE 正文 |
| MicroClimate | `参考/survey/MicroClimate/` | `8fa73f2`（2020-08-05） | 仓库根未发现项目许可 |
| Meandering-rivers | `参考/hydrology/Meandering-rivers/` | `f5a8ef3`（2024-02-05） | MIT |
| Wegener v0.5.0 | `参考/terrain/wegener-v0.5.0/` | `595b491f`（2026-12-06） | MIT；与 v0.4.0 并列，不覆盖 |
| planet-simulation | `参考/terrain/planet-simulation/` | 本地旧快照 1.4.5.3 | 旧快照未声明；**上游 v1.6.5.6 为 PolyForm Noncommercial 1.0.0**，未替换 |

### 3.2 借什么 / 不借什么

| 参考 | 借 | 不借 |
|---|---|---|
| **SoilMachine** | ①「表层有按厚度计的类型化层栈」：取走多少、携带什么、在哪里沉积（`source/layermap.h:37-62,230-307`）；②风粒子的起搬/输运/回落**概念**（`source/particle/wind.h:94-136`）；③水粒子终止结算的接口位置（`source/particle/water.h:123-145`） | 全图可变层栈、越界即丢、`solubility` 当化学风化、与 LBM 脱节的风粒子；`flood()` 只在条件满足时部分回填且有单位/丢沙问题；`density`/`abrasion`/`abrades` 未实现，不能引用为正确实现 |
| **Meandering-rivers** | ①带符号曲率与宽度缩放曲率（`Code/Source/meanders-channel.cpp:74-97`）；②上游曲率的指数衰减加权（`:259-319`，等距重采样时可近似为上游距离卷积）；③等弧长重采样；④首尾衰减 + 坡度抑制（`:141-175`） | 逐时间步迁移、随机决口/改道、`EnsureCoherentFlow` 地形改写、按 chunk 独立裁弯；参考**不解泥沙输运**。卷积对非等距点列失真，长距离指数可能下溢，窗口也远大于有效衰减尺度；实现时应直接用当前点与上游点的弧长差 |
| **MicroClimate** | 风平流温湿、温湿受经验源汇调制（`include/terrain.h:125-145`、`include/source.h:32-70`） | 二维水平压力修正、周期边界与阻风掩膜，不是三维地形绕流；“雨”只是大气湿度汇，**没有地表降水通量**，也没有坡面日照、土壤水库、冻融或风侵蚀 |
| **Wegener v0.5.0** | ①Manning 宽深关系（`hydro/Discharge.java:17-24,59-83`）；②Q 通量账与显式渗漏/蒸发损失（`hydro/MacroHydro.java:7559-7677,6806-6827`）；③简化干旱指数的径流系数（`hydro/MacroHydro.java:6779-6803`）；④固定小窗 Priority-Flood 淹没（`erosion/GreatMarshes.java:1591-1637`） | 第二套水文、参考定量参数、解析填方冒充有预算沉积；其湖盆体积与地形沉积不守恒，守恒门禁已由项目自身移除 |
| **Wegener v0.4** | ①沉积选址：坡折/山前/河口减速（`erosion/MacroErosion.java:1637,1682`）；②池塘「采样圈闭 + 外廓封顶」思路（`erosion/Ponds.java:41-44,1129-1178`）；③海岸五类连续权重（`erosion/CoastalDynamics.java:62-176`） | 其圈闭是 24 点采样、漏点靠装饰阶段垫岸，不是严格闭合证明；体积守恒已降级为探针；海岸塑形直接改高度带 |
| **planet-simulation** | ①「先成形、再侵蚀」的职责划分（`planet.js.txt:345-450`）；②入海后只在浅水沉沙、不堆岸上土包（`:534-543`） | 全图分位定海平面/高度重映射、全图连通域清理、整图顺序液滴、极区硬边界 |

### 3.3 许可纪律

- `planet-simulation` 上游已是 **PolyForm Noncommercial 1.0.0**：只可读架构思想，绝不复制代码/数据/图表。
- `SoilMachine` 的 README 声明 MIT，但本地与上游都没有独立许可证正文，GitHub `license=null` 且 `/license` 返回 404：不能把它当作已由平台确认的 MIT 授权；落地前若要用到具体实现，需取得可核实授权并更新 `THIRD-PARTY-NOTICES.md`。
- `MicroClimate` 无项目许可：只作机制阅读，不移植。
- 所有实现独立编写；引用必须给「文件 + 行号」。

---

## 四、目标架构

### 4.1 管线

```
第一阶段 B（V2 基底 + 岩性）         ← 不动
        │
        ├─ 冻结输入：B、岩性、气候、水文计划所需快照
        ▼
第二阶段 A：统一 SurfaceTile 环境（水量/水面/流向/材料/掩膜）
        │   风化供料、水蚀、搬运、沉积在同一环境共同演化
        │   河/湖水面由同一水量场闭合，不再另跑独立水文阶段
        │   （过渡期：现有独立水文仅作回退，见 §〇.1）
        ▼
最终：地面 Y、权威水面、表层材料 → MC 落块 / 精确预览 / 导出
```

### 4.2 分层职责

| 层 | 负责 | 不负责 |
|---|---|---|
| 纯 Java 核心 | 风化/侵蚀/搬运/沉积的数学、材料库存、账本、确定性采样 | Forge 配置、MC 方块、区块缓存 |
| 流式运行层 | tile 所有权、支持域、边通量、缓存/回压/取消 | 另写过程公式；按缓存状态决定权威结果 |
| 应用层 | Y/方块映射、表层方块选择、预览/导出 | 另造侵蚀或水文 |

### 4.3 质量与边界口径

1. **控制体**：以 tile owner 区为控制体；每个过程输出「库存变化 + 边界通量 + 状态转换」。
   出界、蒸发、溶解必须分别记为通量或状态转换，不能把它们作为未说明的残差免责，也不能由平滑或限幅静默吞掉。
2. **支持域**：每个过程声明最大影响距离；跨 tile 只读 halo 必须覆盖该距离。
   多步过程要证明总影响距离，不能靠加宽 halo 掩盖。
3. **所有权**：世界坐标确定性归属；边界格只允许一个 owner 写，邻 tile 以只读/通量形式参与。
4. **确定性**：随机性只用「世界种子 + 稳定特征 ID」哈希；查询顺序、缓存冷热不得改变结果。
5. **不回溯**：第二阶段不把最终雕刻高度反算回气候/水文输入，避免循环依赖。

---

## 五、分批路线（建议顺序）

### W0 账本：先量清现有水蚀（★ 2026-12-11 已实现）

**目标**：不改画面，给现有 `ErosionEngine` 增加可核对的过程分解。

- 分解项：原地挖蚀、回填、`cascadeLocal` 搬运、生命周期结束余沙、平滑/限幅差额、
  tile 边界出/入。
- 产出：每 tile/每窗口的「挖填账」与差额归因；同一输入下现有高度、河湖、落块**逐位不变**。
- 验收：`runErosionLedgerProbe`（逐位对拍 + 账本闭合 + 重复/逆序）；
  另有 `runErosionDeltaHashProbe` 做 HEAD A/B。
- 这一步不升 `CACHE_SCHEMA_VERSION`（产出不变）；W0 只观测并归因现有损失，不能把这些损失直接裁定为「出界/溶解」；若后续要改变边界或状态转换，按产出变更重新对拍。

**实现（2026-12-11）**：

- `worldgen/erosion/ErosionLedger.java`：单次调用的旁路账本；生产传 `null`。
- `ErosionEngine`：笔刷按 `sed` 前后差记毛取料/回填；`cascadeLocal` 记毛输送；
  每个液滴退出点按 BOUNDARY/DIRECTION/SPEED/END 记终止悬浮沙；平滑前后记缓冲区和。
- `ParticleTile`：发布前 tanh 限幅的 raw/applied 和。
- `ErosionLedgerProbe`：逐 tile 开/关账本 delta **逐位相同**，重复与逆序构建一致；
  输出 `build/erosion-ledger/per-tile.csv` 与 `summary.txt`（tag 写进 `run.txt`，不拼路径）。
- `ErosionDeltaHashProbe`：固定 9 个 owner 的 delta SHA；当前代码与 HEAD
  （`01dcc64a`，临时 stash 主源码）均为 `5d70c8ca…`，证明账本未改产出。
- 顺带修正 `ProcessRuntimeCheck` 两个过期断言（自 2026-11-21 起限幅是 tanh 软饱和，
  不是硬钳制）；该检查仍有「real nonzero P negative control」在 HEAD 即失败，
  属默认参数漂移，与 W0 无关。

**首轮实测（`v2-512`，seed `9139912035078620160`，中心 45000,-4100 wu，3×3 owner）**：

| 量 | 值 | 占毛侵蚀 |
|---|---:|---:|
| 毛侵蚀（笔刷取料） | 1226.74 | 100% |
| 回填（笔刷放料） | 108.62 | 8.9% |
| 净移出地图 | 1118.12 | 91.1% |
| 终止悬浮沙丢弃 | 1118.12 | 91.1% |
| ├ 自然结束 | 1017.64 | 83.0% |
| └ 缓冲边界 | 100.48 | 8.2% |
| cascade 毛输送 | 0.05 | ~0% |
| 侵蚀平滑 | −0.16 | ~0% |
| tanh 限幅差额 | +3.99 | 0.3% |

⇒ 该窗口的现有水蚀几乎全是「取料后丢弃」：回填不到 9%，cascade 与平滑几乎不动。
这不是质量守恒模型，W1/W2 若要做沉积与冲积，必须先把「悬浮沙去哪」定义成
可落地的通量或状态转换，而不是继续加大侵蚀强度。

### W0.5 终止余沙结算实验（2026-12-11，默认已撤回）

**开关**：默认**关**（与既有产出一致）；`-Dgeogenesis.erosionTerminalDeposit=true` 打开实验臂。
只改终止余沙去向，不改液滴数量、笔刷强度或轨迹。策略已写入
`ProcessContext` 身份（`terminal=interiorDeposit+boundaryOutflux`），预览缓存 **218**
同时隔离实验臂与默认臂（`cacheSchemaHash` 已加入策略项）。

> **2026-12-11 用户判定「效果一般」**：参考式终止回填把数值截止点当成水动力终点，
> 在斜坡/随机终止点沉积，削弱约 9–10% 侵蚀并压低地形起伏。默认撤回；W0.5 只保留为
> 诊断开关和反例记录。下一版设计见 §W0.6。
**策略（按参考修正）**：

- **内部终止**（步数耗尽 / 速度门控 / 方向退化）→ 把余沙沿当前笔刷 footprint 均匀铺回，
  落在最后有效格；不按侵蚀权重，避免二次放大；锁定/越界格跳过，按实际写入记账。
- **缓冲边界退出** → **不沉积**，记为 `boundaryOut`（开放边界通量），不堆在 tile 边缘。
- 依据：SimpleHydrology 在年龄/体积终止时 `cell->height += sediment`（`source/water.h:74-82`），
  越界则丢弃（`:139-141`）；planet-simulation 只在入海时沉 50%（`planet.js.txt:540-543`），
  寿命结束不回收。首轮点式沉积单格峰值 11.4 格，已改为笔刷铺展。

**探针**：`runErosionTerminalSettlementProbe`（同 JVM 内跑“丢弃/沉积”两臂）；
输出固定目录 `build/erosion-terminal/`：`per-tile.csv`、`summary.txt`、
`settlement-diff.png`（最终高度差，含侵蚀反馈）、`terrain-off.png` / `terrain-on.png`；
tag 只写进 `run.txt`，不拼进路径。

**实测（同一 V2 3×3 窗口）**：

| 量 | 丢弃臂 | 沉积臂（内部沉积 + 边界出口） |
|---|---:|---:|
| 毛侵蚀 | 1226.74 | 1114.50（−9.1%） |
| 终止悬浮沙 | 1118.12（91.1%） | 993.84 |
| 内部终止沉积 | 0 | 881.04 |
| 边界 outflux | 100.48（8.2%） | 109.70（8.8%） |
| 非边界丢弃 | 1017.64（83.0%） | 3.10（0.28%） |
| 单格最大沉积 | 0 | 0.003294e ≈ 0.51 格（e=0.2） |
| 臂内闭合差 | −0.00046 | −0.000017 |

- 两臂最终高度差 `mapDelta(on−off)=+1005.32e`；按全 tile 面积折算约 **+1.0 格**平均抬升，
  差异集中在谷地（`settlement-diff.png`），94% 的 owner 区格点被改动。
- **反馈必须计入**：沉积垫高谷底 → 后续坡度变小 → 毛侵蚀下降 9.1%。
  因此 `mapDelta` 不是“纯沉积量”，而是“沉积 + 侵蚀反馈”的合计。
- 对比：若连边界退出也沉积（首轮全量版），毛侵蚀 −10.8%、mapDelta +1107e，
  但会在 tile 边缘堆沙；按 SimpleHydrology 的越界语义，边界应记 outflux。
- 默认关闭时 delta SHA 为丢弃臂 `5d70c8ca…`；设为默认后的新基线为 `c7c5ce03…`（9 owner）。
- **6×6 中型窗口复核（288wu，36 owner）**：内部沉积 2321.96e、边界 outflux 246.51e、
  非边界丢弃 7.30e；毛侵蚀 3205.76→2885.31（−10.0%）；`mapDelta=+2680.13e`，
  按全 tile 面积约 **+0.7 格**平均；单格峰值仍 0.51 格；闭合差 +0.00095。
  画面：谷底被填、切沟变浅；未出现单点尖峰或 tile 边缘堆沙。

**待裁定 / 待办**：

1. ~~是否设为第二阶段默认~~ → **已撤回**（2026-12-11，用户判定效果一般）；仅保留实验开关；
2. 边界 outflux 是永久记为出口，还是以后由流式运行层移交给邻 tile；
3. ~~沉积量是否计入材料库存，供 W2 冲积扇/三角洲消费~~ → **取消**：不再做显式
   沉积/扇/三角洲阶段；沉积由完整侵蚀-水文一体化自然产生（§〇.1）。

### W0.6 第二阶段整体系统分析（2026-12-11，待裁定）

> 用户纠正：不能只看沉积一角；必须把第二阶段作为一个完整系统分析后再设计。
> 下面先做系统盘点与交互分析，余沙子问题见 §W0.6a。

#### 1. 系统边界

```
第一阶段 B（V2 基底 + 岩性）                    ← 不动
        │
        ├─ 输入：B、岩性、气候、水文计划、材料库存
        ▼
第二阶段：风化供料 → 水蚀 → 水文/水位 → 沉积 → 风沙/海岸
        │
        ▼
输出：最终地面 Y、权威水面、表层材料 → 落块/群系/预览
```

#### 2. 现状矩阵

| 子系统 | 当前实际 | 设计职责 | 缺口 / 风险 |
|---|---|---|---|
| **水蚀** | `ErosionEngine` 三尺度 C/M/F（XS 已于 2026-12-15 删除）；`sed` 沿路径；`cascadeLocal`；tanh 限幅 + 双平滑；岩性硬度 | 造型：宏观谷地/中脊/细沟 | 终止余沙无产业出口；无材料库存；尺度策略未分化；边界 outflux 只记账；class javadoc 仍写已删除的 `localCharge` |
| **水文** | model 唯一链；骨架默认吃 **P**（`HYDRO_BED_ERODED=true`）；D8 无环；端口/湖/水位；曲流仅 X/Z 0.6 偏移 | 河网/湖/权威水位 | 气候用固定常数（`LakeWaterBalance.Climate(0.004,0.002,0.3)`）；`riverDistance` 硬置 ∞；若沉积在水文后改 P，会改河床/湖口 |
| **气候** | `PrecipField` 有风/地形雨/雨影/焚风/海湿；`BaseWorldSampler` 产出温湿降水 | 驱动水蚀/风化/风沙 | 只进群系/基底，不进水文/水蚀；无微气候/土壤水/降水通量；`CellGenerator` 气候对象是死线 |
| **岩性/材料** | `StratumField` 层序 + `RockType.resistance()` 进水蚀；土壤只进群系/表层方块 | 硬度、材料来源、成土 | **无 regolith/soil 库存**；风化/风沙/沉积无处记账；材料→方块仍是群系/坡度规则 |
| **风化** | 无 | 物理/化学风化供料 | 参考项目也没有化学风化；需自研；不能把 `solubility` 当化学 |
| **风** | `WindField` 只进降水；地形无风蚀 | 风沙搬运/沉积 | 无起沙阈值/供沙/背风沉积；SoilMachine 风粒子有概念但非守恒、与 LBM 脱节 |
| **沉积** | 仅水蚀沿路径 `delta<0` + `cascadeLocal`；无显式沉积规划 | 由完整侵蚀-水文一体化自然产生；不设独立沉积阶段 | 当前水场不完整；不能靠 supply 规划/显式扇补丁替代一体化 |
| **海岸** | V2 岸线 = 最终高度过零；无海岸动力学 | 沙岸/崖岸/礁盘/潮滩/三角洲 | 会改已验收岸线；参考 CoastalDynamics 直接改高度带，风险最高 |
| **热/坡** | `cascadeLocal` 局部 settling；`thermalDiffuse` 已删除 | 休止角/热塌落 | 无独立 talus/热扩散；Wegener talus 是解析近似 |
| **运行层** | owner 48wu / halo 40wu / 146² 输入 / 10wu blend；两份 `BaseWorldSampler` | 有界缓存/背压/取消 | 新过程若延长支持域，必须重新证明 halo；边界通量协议未定 |
| **应用层** | `fillTerrainColumn` 按群系/坡度/水选表层；岩性层水平 | 方块/群系映射 | 无“材料→方块”显式映射；沉积物无法区分沙/砾/土/裸岩 |

#### 3. 交互与顺序（关键）

```
B ──→ 气候（风/温/湿）──→ 降水/风化潜力
 │                          │
 ├─→ 岩性/材料 ──→ 风化供料（regolith/溶质）
 │                          │
 └──────────────→ 统一水量场 + 侵蚀/沉积共同演化（同一 SurfaceTile）
                            │   河/湖/水位是同一水场的一部分，不另设沉积规划
                            ▼
              风沙/海岸（气候 + 干湿 + 材料）→ 最终 Y/水/材料
                            │
                          落块/群系
```

必须先定的顺序问题：

1. **水文吃 B 还是 P？** 现状吃 P（`HydrologyPipeline.java:178-179,424-426`）。
   若沉积在水文之后改 P，河床/湖口会与计划不一致；若改吃 B，侵蚀河谷与河网会错位。
2. **气候是否进水蚀/水文？** 现状都不进；接水蚀会沿 P 改水文，接水文会改流量/成河门槛/湖面。
3. **风化在水蚀前还是后？** 风化改材料/硬度，若在水蚀前会改 P；若只做材料库存，可先不改高度。
4. **风沙/海岸放在哪？** 二者都依赖干湿/材料/岸线，必须在水蚀/沉积之后，且用掩膜避开河湖。
5. **反馈环**：气候→水蚀→P→水文→水位→沉积→P。必须规定“每阶段只读冻结上游”，
   否则查询顺序/缓存冷热会改结果，破坏无限世界确定性。

#### 4. 核心矛盾（整体层面的，不是单点）

1. **模块图是断开的**：气候只到群系，水蚀只到 P，水文只到水；直接往中间塞模块会互相打架。
2. **终端余沙只是水蚀子问题**：它取决于“水文/沉积/材料”的完整订单，不能单独裁定。
3. **尺度未分化**：C/M/F 职责不同（宏观谷地/中脊/细沟），统一沉积策略会破坏造型。
4. **材料层缺失**：没有 regolith/soil 库存，风化、风沙、沉积都没有账本；先加材料状态是很多模块的前提。
5. **参考项目不能整体照搬**：SimpleHydrology 单尺度、planet-simulation 有限整图、Wegener 自有水文；
   只能借机制，且必须过本项目的确定性/有界/无缝约束。
6. **既有设计资产**：多尺度液滴、世界坐标 hash、`dis`/动量、`STALL` 溢流跟踪、
   `erosionYieldToRiver`、tanh 限幅/平滑、两份 BaseWorldSampler、缓存身份——这些是再设计的基线，不是可推翻项。

#### 5. S2.0 设计决定（开发方，2026-12-11）

> 甲方已给出需求；以下技术选择由开发方负责并写成可执行设计，
> 用生产路径逐阶段验证，不再逐项询问。

##### 5.1 三个先行问题

| 问题 | 决定 | 理由 |
|---|---|---|
| **水文吃 B 还是 P** | **吃 P；沉积后置且受掩膜** | 河网必须看到侵蚀后地形；若吃 B，侵蚀切出的谷与河网错位。沉积在水文之后，**禁止写入水道/湖/水格**，禁止把地面抬到相邻水面以上；同一代不重算水位。 |
| **风化首版** | **只做材料库存，不改高度** | 风化主产物是 regolith/溶质；先验证供料与账本，避免小幅度高度噪声干扰造型。S2.2 才让水蚀消费 regolith。 |
| **沉积优先级** | **谷底 + 山前扇 → 湖口/河口 → 海岸** | 谷底/扇只需 supply + 坡度/`dis`，风险最低；湖口/河口依赖水文掩膜；海岸改已验收岸线，最后。 |

补充决定：

- **风沙/海岸排到 S2.5**；本阶段不做可见风成/海蚀地貌。
- **材料进入落块**：是，但只映射原版方块（沙/砾/土/裸岩），不新建方块。
- **余沙**：默认不写高度；supply 只作账本/诊断，**不交给独立沉积规划**；C/M/F
  的供沙在完整水场中自然搬运/沉降。
- **气候接水文**：目标是一体化同一水场；过渡期可先固定同一份 P 对拍产流/湖泊收支，
  但不再把“独立沉积/水文阶段”当目标。

##### 5.2 共享状态：SurfaceColumn / SurfaceTile

最小字段（纯 Java 核心，不含 MC 类型）：

| 字段 | 含义 | 生产者 → 消费者 |
|---|---|---|
| `groundE` / `groundY` | 地面高度（B→P→沉积） | 基底/水蚀/沉积 → 水文/落块 |
| `waterSurfaceY` / `waterKind` | 权威水面与水体类型（河/湖/海） | 水文 → 沉积/落块 |
| `rockTypeId` / `layer` | 基岩岩性/层位 | 岩性 → 水蚀/风化/落块 |
| `regolithThickness` | 可搬运风化层厚度 | 风化 → 水蚀/风沙 |
| `grain`（sand/silt/clay/gravel） | 风化层粒度组分 | 风化/水蚀 → 沉积/落块 |
| `supplyC/M/F` / `supplyWeathering` | 各尺度/风化的供沙预算（只作账本/诊断） | 水蚀/风化 → 材料/水场演化 |
| `temperature` / `humidity` / `precip` / `wind` | 气候标量（只读） | 气候 → 风化/风沙/水文 |
| `masks`（channel/lake/sea/locked） | 保护掩膜 | 水文/应用 → 沉积/风沙 |

实现形态：`SurfaceTile` 用 SoA 数组（owner 48wu + halo 40wu），
应用层负责 `SurfaceColumn → Cell/方块`；核心不引用 MC/Forge。

##### 5.2.1 统一环境（用户 2026-12-11 补充，硬约束）

> 后处理内容不能各自独立计算；山海河川、气候等都是同一个环境里的复杂作用。

- 每个 tile 只维护**一份 `SurfaceTile` 环境**：`groundE/Y`、`waterSurfaceY/kind`、
  `material/grain`、`temperature/humidity/precip/wind`、`masks`、`supply` 全在同一状态里。
- 风化、水蚀、水文、沉积、风沙/海岸都是这份环境上的**过程**；禁止各自复制一份
  影子地形/水面/气候/材料，禁止各模块自己重新生成 B/P。
- 模块之间只通过共享字段与**冻结顺序**耦合；每个过程读到的上游是同一环境里
  已经写好的状态，不是私有副本。
- `SurfaceTile` 的 halo 只是同一环境的邻域视图；不是第二个世界。
- **一体化目标（用户 2026-12-11 补充）**：优先让侵蚀与水文在同一环境里共享
  water volume/water surface/流向/泥沙；显式分离只作回退。详见 §5.8d。
- 海底 M0/M1/M2 也必须在同一环境上读写海底高度/水深/材料/掩膜，不能另建海洋小世界。

##### 5.3 过程顺序（每阶段只读冻结上游）

```
B（只读基底，一次性装入共享环境）
  → 统一 SurfaceTile 环境
  → 风化供料（S2.1，写材料）
  → 水蚀（S2.2，写 groundE + supply）
  → 水文（S2.3，读 groundE，写 waterSurface/kind + masks）
  → 沉积（S2.4，读 supply + masks，写 groundE/material）
  → 风沙/海岸（S2.5，读气候/材料/masks，写 groundE/material）
  → 落块/群系
```

硬不变量：

0. **单一环境**：同一 tile 的所有后处理共享一份 `SurfaceTile`；禁止模块私有地形/水面/气候副本。
1. 每阶段只读冻结上游；禁止读本阶段下游的输出。
2. 沉积不得写 `channel/lake/sea` 格，不得把地面抬到相邻水面以上；
   被拒绝的候选必须记账（不是静默丢弃）。
3. supply 只作账本/诊断；**不允许独立沉积规划**；沉积属于同一水量场下的侵蚀-搬运-沉降过程。
4. 确定性：世界种子 + 稳定 ID；查询顺序/缓存冷热不得改结果。
5. 有界支持：新增过程必须声明影响半径并证明在 halo 内；否则先扩 halo 再上线。
6. 缓存身份包含过程策略；不同策略不得共用磁盘缓存。

##### 5.3.1 流式与游戏性（用户 2026-12-11 重申）

- **无限世界**：任何步骤只允许**有界局部数据**；禁止全图/全流域累积、全球连通域、
  整图顺序模拟。级联/输送必须有界步数、边界 outflux、查询顺序无关。
- **游戏性优先**：不要求现实地理一比一。允许简化、风格化与经验参数，
  只要可解释、确定、视觉成立。
- 之前的 V2 陆块场、morph 类型、三尺度侵蚀、确定性水文骨架都是**游戏尺度的可解释近似**，
  不是现实复刻；一体化同标准，不搞“全球汇水/真实产沙率”的教条。
- **不设“视觉上像冲积扇/谷底/河口”的显式沉积目标**；这些是完整水-侵蚀共同演化的
  自然结果。账本用于“可解释、可对拍”，不是追求物理精确。
- 不允许为了观感在坡面/坡折做独立局部沉积补丁；沉积必须来自同一水量场下的
  有界搬运/沉降，不能退化成随机终止点回填。

##### 5.4 S2.0 交付

- 本文的字段/顺序/不变量与 `SurfaceColumn`/`SurfaceTile` 接口定义；
- **不改行为代码**，`P` 与现有产出不变；
- S2.1 起才写材料/风化，先验证 `P` SHA 不变。

#### 5.5 S2.1 实现记录（★ 2026-12-11，材料 only）

**新增**：

- `worldgen/surface/SurfaceMaterial.java`：`regolithBlocks` + sand/silt/clay/gravel 份额 + `solutePotential`。
- `worldgen/surface/WeatheringField.java`：气候 + 岩性 → 稳态风化层潜力。
- `BaseColumn.material`、`Cell.material`、`MorphCellAdapter` 拷贝；**高度/侵蚀/水文均不读**。

**模型（首版标定，非参考数值）**：

- 物理：冻融 `freeze·wet` + 干热热机械破碎 `(1−wet)·(1−|t|)·0.35` + 雪 0.05。
- 化学：石灰岩 `warmWet`（快）；其他岩性 `0.50·warmWet`（硅酸盐水解，慢）。
- 潜力 `0.65·physical + 0.55·chemical`；`MAX_REGOLITH=9` 块、`BASE=2` 块，
  按 `1−RockType.resistance()` 收缩。
- 粒度按岩性基准 + 化学溶蚀把粗粒转向粉砂/黏土；`solutePotential=0.8·chemical`。
- **这是“可维持厚度/潜力”，不是时间积分速率**；S2.2 才消费 regolith。

**验证（2026-12-11）**：

- `runWeatheringFieldProbe`：V2 96wu 暖湿窗口，land 83%，regolith mean **0.526** 块、
  max 0.900；页岩 0.819、玄武岩 0.417；粒度 sand/silt/clay/gravel = 0.192/0.352/0.355/0.100；
  溶质 max 0.149；无 NaN、粒度闭合、海洋 regolith=0。
- 高度不变：`runErosionDeltaHashProbe` 默认臂 `5d70c8ca…`；
  `runP1CellRenderProbe` 双 SHA `0584ed82…` / `42899fb8…` 不变。
- `verifyBaseCore` PASS、`verifyV2` PASS。
- **未升缓存**：材料未进入高度/落块/预览磁盘序列化；但以后材料进落块时必须升。

**待标定**：暖湿区平均 0.5 块偏薄；等 S2.2 水蚀真正消费 regolith 后再按“可蚀穿/不可蚀穿”
和表层方块比例回调 `MAX_REGOLITH`/权重，不在材料-only 阶段凭观感拍值。

#### 5.6 S2.2 实现记录（★ 2026-12-11，默认开启）

**模型**：

- `ProcessContext.sampleRegolith` 在 16wu 网格上采样 `BaseColumn.material`，
  用 `HeightCurve.eFromHeightF` 把“块厚度”换成 e；风化层抗蚀性按粒度：
  `0.05·sand + 0.10·silt + 0.15·clay + 0.05·gravel`。
- `ErosionEngine` 建 regolith 粗网格 + 逐格厚度数组；液滴中心格仍有 regolith 时用风化层
  抗蚀性，耗尽后回退基岩硬度。笔刷取料按格扣减 regolith，并记 `regolithEroded`（按 C/M/F）。
- **默认开启**；`-Dgeogenesis.regolithErosion=false` 回退纯基岩硬度。
- 身份 `ProcessContext.identity` 加 `regolith=on/off`；缓存 **219**（`cacheSchemaHash` 加策略项）。

**实测（同一 V2 窗口，off/on 两臂）**：

| 窗口 | 毛侵蚀变化 | regolith 供给 | 占 on 侵蚀 | 高度差(全缓冲区) | 最大单格差 |
|---|---:|---:|---:|---:|---:|
| 3×3（144wu） | +5.30% | 319.80e | 24.76% | −55.37e（约 −0.06 格平均） | 1.52 格 |
| 6×6（288wu） | +5.69% | 931.46e | 27.49% | −151.00e（约 −0.04 格平均） | 1.84 格 |

- 按尺度供给：288wu 下 C/M/F = 515.73 / 269.50 / 146.23（XS 已删除）。
- 哈希：关闭臂 `5d70c8ca…`（与 S2.1 前一致）；默认开启 `a9f11665…`（9 owner）。
- `runP1CellRenderProbe` 双 SHA 不变（P1 明确 `erosionEnabled=false`）。
- **注意**：regolith 账本是按 tile 重叠缓冲区累加，不是全局预算；S2.4 需要按控制体/汇水段
  重新分摊，不能直接把 931e 当全图供给。
- 视觉：两臂地形几乎一致（平均差异 <0.1 格），说明 S2.2 是材料耦合而非可见地貌；
  可见沉积要等 S2.4。

**水文对拍（2026-12-11，601² / radius 300，非正典）**：

- 正典中心 `(-140,137)`：湖格 **0→0**；河道格 **64→108**（0.02%→0.03%），
  两幅 canonical 图几乎一致。绝对变化仅 +44 格，未出现断流/漏湖/假坝。
- 陆地区域 `(1632,2304)`：湖/河均 **0→0**（该窗口本身无河湖，不能作判据）。
- 正典 1401² 全图因耗时过长被中止，未作为结论；上述 601² 是同 seed/中心/配置的
  off/on 相对对拍，已注明非正典半径。
- 结论：S2.2 对水文有可测但很小的耦合（+44 河道格），没有改变湖量；后续 S2.4
  沉积必须在同一份水文掩膜上做，避免二次改河床。

#### 5.7 S2.4b 有界下坡级联诊断（2026-12-11，不改高度）

**实现**：`SupplyCascadeProbe`，每格 supply 最多 12 步最陡下降；
坡折（来向 >0.80、当前 ≤0.35）或真洼地且 `dis≥5.0` 才沉积；
沉积按 6 格半径高斯铺开；边缘/无汇记 outflux。全部为局部 N 步，符合流式。

**首轮（V2 144wu，中心 45000,-4100）**：

| 量 | 值 |
|---|---:|
| 供给 | 204.55e |
| 沉积 | 66.60e（**32.6%**） |
| outflux | 137.95e（**67.4%**） |
| 沉积格 / 单格峰值 | 3,282 / **0.103e**（约 16 格） |
| 坡折事件 / 洼地事件 | 343 / 7,764 |
| `dis` 供给格 p50/p90/p95 | 1.50 / 4.95 / 9.20 |

**观察与结论**：

- 红色沉积仍偏在**平台/脊缘**，不是谷底；outflux 67% 偏高。
- 仅“坡度低 + dis 高”不足以区分平台边缘与谷底：高原边缘的坡折也会被当成汇。
- 下一轮必须加至少一项：① **下降高度门槛**（源到沉积点必须下降 ≥ 若干格，
  强制供给先下山）；② 直接消费水文发布的**河道/湖掩膜**，只在水道/谷底沉积。
- 本轮不改高度、不改默认；delta 哈希仍 `a9f11665…`。

#### 5.8 S2.4c 下降门槛 + 沿程薄沉积（2026-12-11，诊断，不改高度）

在 S2.4b 上增加：

- **累计下降门槛** `DROP_MIN=12` 格：源到沉积点必须已下降 ≥12 格；
- 步数 12→**24**（支持域仍 < halo 40wu）；
- 下山且高汇聚后，沿路径每步薄沉积 **12%**，坡折/洼地再额外沉积；
- 仍要求 `dis≥5.0`、真洼地/坡折、6 格高斯铺开、边缘 outflux。

**结果（V2 144wu）**：

| 量 | 值 |
|---|---:|
| 供给 | 204.55e |
| 沉积 | 54.98e（**26.9%**） |
| outflux | 149.57e（**73.1%**） |
| 沉积格 / 单格峰值 | 8,219 / **0.0742e**（约 11 格） |
| 坡折 / 洼地事件 | 39 / 3,303 |

**观察**：红色沉积已从脊顶移到**低坡/海岸边缘**，但仍有 73% 供给 outflux，
单格峰值约 11 格；离“谷底扇”还有距离。

**诊断高度 A/B（2026-12-11）**：

- 把 `deposit` 加到 `delta` 后重新映射高度：8,219 格变化，
  **最大 10.7 格、平均 1.0 格**；`terrain-before/after/height-diff` 已输出。
- 画面差异克制，diff 主要沿坡面/沟道，不是大面积抬升；可作为候选观感基线。
- **生产阻塞**：本诊断用窗口级 24 步，而 `ParticleTile` 的输入缓冲只有 9 格 pad；
  直接搬进 tile 会越界。下一步必须二选一：
  ① 生产级 tile-local 用 ≤8 步（支持域 8 < pad 9），接受较短输送；
  ② 新建 208² 沉积缓冲（owner 128 + 40 halo），才配得上 24 步，但需另做邻 tile
  高度/供给采样与边界协议。两者都符合流式，①先行更稳。

> ⚠ **上面 ①/② 已被 §5.8a 纠正**：FTG 式沉积落点只有 2×2 格，
> 24 步 + 1 格 = 25 < 128² extraction 的 40 格 halo，不需要 208²；
> 该段保留为“圆核假设下”的历史判断，不得当作当前方案。

#### 5.8a 参考系纠正：S2.4 后处理沉积（历史诊断，计划已取消）

> ⚠ **2026-12-12 计划修正（§〇.1）**：本节连同下面的 S2.4b/c、FTG 双线性、settle 尾段
> 都是失败/历史诊断；**显式沉积规划器、供应级联器、扇/三角洲形状设计已取消**。
> 主目标改为完整侵蚀-水文一体化；以下内容只用于说明“为什么没走这条路”，不再实施。

> 本节纠正上一轮把 Wegener 冲积扇 `fanU` 当作沉积足迹来源的错误。
> **本项目的侵蚀/沉积基座是 SimpleHydrology + FreeTerraForged-1.21.1 + SoilMachine，
> 不是 Wegener。** 现有 `ErosionEngine` 是既定设计资产，后处理阶段只做整合补全，
> 不重写侵蚀核。

**三个参考各自提供什么（只借机制，不复制实现）**：

| 参考 | 实际代码事实 | 对本项目的用法 |
|---|---|---|
| **SimpleHydrology** | `source/water.h:74-82`：液滴到 `maxAge` 或 `volume<minVol` 时把 `sediment` 加到当前格高度；`:119-142`：出界直接丢弃 `volume`，不做边界回填。 | 终端/边界**记账口径**：终端余沙默认不写高度；边界 outflux。已有 `settleTerminal`/`ErosionLedger` 继续用。 |
| **FreeTerraForged-1.21.1** | `densityfunction/tile/filter/Erosion.java:106-116`：沉积按液滴连续位置的 **4 邻域双线性权重** 写入四个角；`:177-190`：`erosionMask` 保护格；`:43-74`：侵蚀是后处理 filter 链的一环。 | 沉积原语：**4 邻域双线性局部落点**，不是半径核/扇；掩膜保护河湖海岸；后处理顺序按 filter 链思想。 |
| **SoilMachine** | `source/particle/water.h:75-121`：`map.add(ipos, ...)` 在当前格增减，随后 `Particle::cascade` 做热坡松弛；`source/particle/particle.h:24-99`：8 邻域按高差/休止角转移。 | 局部沉积后的**热坡/滑塌松弛**；与现有 `cascadeLocal` 同源，不另造 talus。 |

**关键结论（纠正此前判断）**：

1. **6 格高斯/圆形核是诊断误入**：它只存在于 `SupplyCascadeProbe`，不是生产路径。
   S2.4b/c 的圆包与“单格 11 格峰值”不能作为设计依据；该核应废弃，**不得进入生产**。
2. **不需要 208² 缓冲**：FTG 式双线性沉积足迹只有 **2×2 格**；24 步级联 + 1 格落点
   = 25 < `ParticleTile` 128² extraction 自带的 **40 格 halo**。
   此前“9 格 pad 不够 / 需要 208²”是把 brush pad 当成了级联支持域，结论撤回。
3. **后处理不是重写侵蚀**：现有 `ErosionEngine` 已有 SimpleHydrology 型
   `c_eq/sed` + 笔刷双向增减（`ErosionEngine.java:840-910`）和 SoilMachine 型
   `cascadeLocal`（`:955 起`）；S2.4 只在此基础上补“沉积选址 + 掩膜 + 落点方式”。

**已取消：不采用显式沉积规划（2026-12-12）**：

> 原“沉积规划器 / supply 级联 / FTG 落点 / 扇与三角洲选址”方案**撤销**，不再实施。
> 依据 §〇.1：这些地貌应在完整侵蚀-水文一体化中自然出现，不需要显式设计。
> 下面 FTG 2×2 与 settle 的记录只保留为失败诊断，不是计划步骤。

- FTG 2×2 静态/动态试验：圆包消失但出现 1.204e/183.2 格、0.572e/88.3 格尖峰；
  病因是“整格 supply 当一颗液滴”，**不能把聚合 supply 一次倾倒**。
- 该诊断已回退 HEAD；`build/supply-cascade/` 仅作失败证据。

2. **settle 尾段实验已删除（2026-12-12）**：曾加 settleSteps/settleMask 与
   SedimentContinuityProbe；288wu A/B 地形几乎无差距，证明它只是尾段补丁，
   不是完整侵蚀-水文一体化。代码、探针、任务和缓存开关均已删除；默认 SHA
   仍 a9f11665…。W0 的 91.1% 终止丢弃事实保留在 §八，但不再用 settle 解决。

#### 5.8b 侵蚀系统完整分析（2026-12-11，用户纠正后重做）

> 用户纠正：**改进侵蚀不能只看沉积，必须做完整分析。**
> 前面把问题缩成 settle/沉积是跑偏；本节覆盖侵蚀全链，不新增实验。

**范围**：播种 → 轨迹/方向 → 容量与侵蚀/沉积 → 笔刷 → cascade → 平滑 → 限幅 →
边界/终止 → 材料/岩性/regolith → 气候/水文接口 → 运行层/无缝/性能。

**代码与账本事实**：

- W0 V2 窗口：毛侵蚀 **1226.74**、回填 **108.62（8.9%）**、终止丢弃 **1118.12（91.1%）**；
  `cascade` 仅 0.05、平滑 −0.16、tanh 限幅 +3.99（0.3%）。
  ⇒ 当前主要形态是“取料后丢弃”，不是“侵蚀/沉积平衡”。
- `SEG_LEN_C/M/F=0` ⇒ `segCount=1`，段间接力分支不执行；
  `SEG_LEN` 注释里的“20 步接力”在默认配置下是**死语义**。
- `erodeSpeed/depositSpeed` 只声明/传参，`simulateDrop` 方法体未读取；
  实际双向都用 `effD=0.1`。`ERODE_C/M/F`、`DEPOSIT_C/M/F` 的“分尺度速率”目前
  **不影响产出**。
- 类 javadoc 仍写 `localCharge` 正反馈；代码自 2026-11-07 已删除该键，
  当前容量只有 `flowGate + depthBoost`。这是“注释说谎”。
- `tracking` 段跳过笔刷与 cascade：液滴在洼地只续流、不沉积；余沙仍走终止丢弃。
- 播种有**陆地门控**：`startH < seaNorm` 直接 return；海底只由陆地液滴流入，
  不是独立海底侵蚀系统。
- `disExtra=0`：dis 只由 20/30/20 步蚀刻段累积，没有延长流线；
  水文是下游独立阶段，不在这里补河网。
- 边界/终止：`settleTerminal` 默认 `terminalDeposit=false`；边界走 outflux。
- 无缝：1wu 世界坐标 hash 播种 + 3×3 Sobel 方向；raw extraction 重叠带本来就有差
  （settle=0 已 3,668 格/max 0.0372e），生产靠 `extractFromTile` 的 10wu blend。
- 运行层：每 tile 146² 输入 / 128² 提取；两份 `BaseWorldSampler`；侵蚀是 per-tile
  纯函数，但 B 输入有两份实例的覆盖风险。

**完整矩阵（按侵蚀链顺序）**：

| 子系统 | 现状 / 证据 | 缺口 / 风险 | 改进候选 | 验收 |
|---|---|---|---|---|
| **多尺度参数** | C/M/F 半径 7/4/2，寿命 20/30/20，密度 120/60/40；但速率参数未读取，实际 `effD=0.1` 双向 | “三尺度”目前只靠几何/寿命/密度分化；C/M/F 速率语义是假的 | ① 先把注释/常量改成事实；② 若要真分化，逐尺度 A/B `erode/deposit`，不直接改默认 | 产出 SHA + 分尺度账本 |
| **寿命/段接力** | `SEG_LEN=0`，单段 20/30/20；终止丢弃 91.1% | 泥沙没有跨段时间；`SEG_LEN` 接力是死代码；“长程搬运”不存在 | ① 删除死段注释/分支；② 若要长寿命，用有界 settle 尾段（已实验，默认0）或按尺度延长，严格 ≤40 halo | 账本闭合 + 边界 outflux |
| **轨迹/方向** | 3×3 Sobel + 惯性 0.005 + 重力 2.5；平坦区确定性噪声；速度上限 | 方向/速度参数未系统 A/B；平地/浅洼轨迹可能随机化 | 参数敏感性探针；不改默认，先量 | 同 seed 重复/逆序；seam |
| **容量/沉积** | `c_eq=(1+10·flowGate)·heightDrop+depthBoost`；`effD=0.1`；`tracking` 跳过笔刷 | 容量只依赖 flowGate/落差/水深；无气候、无材料粒度、无输运级配；tracking 不沉积 | 先保留；若接气候/材料，必须单独 A/B；tracking 沉积需有界 | 沉积图 + 账本 |
| **笔刷** | C/M/F 径向权重；侵蚀/沉积共用 `delta`；岩性只调侵蚀；regolith 先耗 | 笔刷各向同性；沉积与侵蚀共用 footprint；粒度不参与 | 保持；若做各向异性/粒度，先出诊断，不进默认 | 单格峰值/纹理图 |
| **cascade** | 每步 8 邻按高度排序 + 距离加权 settling；`tracking` 跳过 | 实测 cascade 仅 0.05e（几乎不动）；参数 `strength` 语义待核 | 先确认是否被 STALL/tracking 绕过；若要热坡，单独探针 | cascade 账本 |
| **平滑/限幅** | 双平滑：侵蚀场 land 平滑；沉积区只削孤峰（>0.003e，blend≤0.6）；tanh 0.22 在 ParticleTile | 平滑会改侵蚀/沉积幅度；tanh 在 tile 输出端，非引擎内；限幅 +3.99e | 保持；限幅/平滑差额已记账；不要用提高强度掩盖 | 限幅/平滑账本 |
| **边界/终止** | 出界 `settleTerminal`，默认丢弃；边界 outflux | 91% 终止丢弃是设计/数值截止，不是已证实 bug | 默认保持；settle/terminal 只作实验臂 | 边界账本 |
| **材料/岩性** | `RockType.resistance` 调侵蚀；regolith 先耗、耗尽回退基岩；S2.2 默认开 +5.3% | 材料只影响抗蚀，不参与沉积级配/供沙预算；无土壤水 | 先保持；材料→沉积/风沙是后续 | P1/P2 SHA + 材料统计 |
| **气候** | `PrecipField` 有风/地形雨/雨影；但液滴不读温湿降水 | 气候只到群系/材料，不进侵蚀；无干旱/暴雨差异 | 气候→侵蚀要单独 A/B（先固定 P，避免同时改水文） | 气候 A/B 图 |
| **水文接口** | 水文独立阶段吃 P；侵蚀不知道水道/湖/海掩膜 | 沉积可能改河床/湖口；不能用水文指标反推侵蚀 | 保持阶段分离；水文只做下游验收，不混入侵蚀验收 | 水文单独对拍 |
| **运行/无缝/性能** | 1wu 播种、owner48/halo40、每 tile 纯函数；两份 BaseWorldSampler | raw seam 基线存在；两份 sampler 可能覆盖不一致；性能未按尺度归因 | 先做 blended seam + 两份 sampler 一致性；profiler 分尺度 | seam/重复/性能账本 |
| **验证/事实** | `ProcessRuntimeCheck` 有 HEAD 即失败项；无单元测试；探针多 | 部分断言/注释已过期，门禁可能名存实亡 | 先修 `localCharge` 注释、死参数/死段注释、过期断言 | 门禁 PASS |

**结论（不是“沉积坏了”）**：

1. **生产侵蚀核心是完整的**：多尺度液滴、笔刷、cascade、平滑、岩性/regolith、确定性播种都在；
   没有证据表明需要重写侵蚀核。
2. **真正的问题是“语义/接线”和“生命周期”**：
   - 分尺度速率是死参数，三尺度实际只靠几何/寿命分化；
   - `SEG_LEN` 接力是死代码，泥沙在寿命结束被丢弃；
   - `localCharge` 注释与代码不符；
   - tracking 跳过笔刷，洼地余沙没有沉积出口；
   - dis 只覆盖蚀刻段，河网语义偏弱。
3. **优先级**（先事实、后一体化；性能最后）：
   - **P0（不改产出）**：修 `localCharge` 注释、死段/死参数注释、`ProcessRuntimeCheck` 过期断言；
     明确“分尺度速率当前未接线”，不再让文档说谎。
   - **P1（一体化核心）**：I1b 真水量场（water volume/surface + 共享流向）；
     不做 settle 调参、不做 tracking 沉积补丁、不做显式扇/三角洲。
   - **P2（同环境耦合）**：让侵蚀/水文/材料/气候读写同一份 `SurfaceTile`/`Cell` 投影；
     不再按“沉积/风沙独立模块”拆分。
   - **P3（运行层）**：效果经用户目检认可后，才做 blended seam、两份 sampler 一致性、
     冷启动/缓存/性能归因。
4. **不再用水文湖/河数反推侵蚀**；水文是下游显式生成阶段，只做独立对拍。

#### 5.8c 海底侵蚀/沉积：开放设计项（2026-12-11，未实现）

> 用户口径：海底还没想好，海洋侵蚀知识不足；参考项目是给开发方借鉴思路并设计。
> 因此海底**不塞进 P0 事实修复**，单独做设计候选，先不动已验收的海洋地形。
>
> ⚠ 2026-12-12 计划修正：海底也必须并入同一水量场/`SurfaceTile` 环境；
> 下面 M0~M3 只是旧候选，待 I1b 水场成立后重审。**不做独立海底沉积规划/显式海底扇**。

**参考项目实际能提供什么**：

| 参考 | 可借 | 不能借 / 风险 |
|---|---|---|
| **SimpleHydrology** | 终端/边界泥沙口径（`water.h:74-82,119-142`）；液滴陆地出生门控（海平面以下不独立撒点） | 没有海底侵蚀系统；不能直接给海底撒液滴 |
| **FreeTerraForged** | 海洋 floor/shelf/beach 的形状与掩膜（`ArchipelagoPopulator.java:46-58,224-243`、`BeachDetect.java:20`）；侵蚀 filter 是整张高度图 | 没有海洋专属侵蚀参数；不能把陆地 `Erosion` 原样搬下海 |
| **SoilMachine** | 水粒子 `map.add/remove` + 材料层 + `cascade`（`water.h:75-121`、`particle.h:24-99`） | 没有海底流场/波浪/浊流；粒子是通用重力水 |
| **geotransport** | 沿流线积分的通量输运（`path.cu:104-137`）；最适合“给定流场后的海底沉积物羽流/扇” | 只是输运求解器；需要我们自己提供海底流场，且它不是侵蚀模型 |
| **Meandering / MicroClimate / planet-simulation** | 河道/气候/整图参考 | 不是海底侵蚀依据，不混用 |

**设计候选（按风险从低到高）**：

- **M0 海底只做“接收沉积”**：陆地液滴带来的泥沙到海后，在**陆架/上坡**按现有 `settle`/边界口径沉积；
  不独立侵蚀海底、不改深海。优点：不动已验收海洋地形；缺点：深海基本静态。
- **M1 海底输运诊断图**：用海底坡度 + 深度 + 到岸距离构造一个有界“底流代理场”，
  只输出**输运通量/候选沉积图**，不改高度；用来找海底峡谷/扇的位置。
- **M2 有界海底侵蚀/沉积**：在 M1 的流场上做局部液滴/通量输运；
  只在陆架坡折、海底峡谷、弧前/海山等**高坡度/高输运**格开启；
  低速率、边界 outflux、`sea/locked` 掩膜；默认关，单独 A/B。
- **M3 海底材料/类型**：钙质/硅质软泥、火山碎屑、浊积扇等只映射原版表层材料；
  不新建方块，不先做。

**设计约束**：

1. 海底优先**沉积**而不是侵蚀：深海底侵蚀在游戏尺度难解释，先做陆源泥沙入海与陆架/坡折沉积。
2. 任何海底改动必须避开已验收的海洋地形；先掩膜/锁定，再动高度。
3. 流场必须**有界、确定、可解释**：海底坡度、深度、到岸距离、`dis` 或低频底流代理；
   不做全球洋流/连通域。
4. 不显式设计峡谷/扇形状；它们应由“坡度 + 流场 + 沉积”自然涌现，像 SimpleHydrology/SoilMachine 的扇一样。
5. 海底侵蚀与陆地侵蚀**分开验收**：陆地看 delta/账本/接缝；海底看海底坡度、沉积厚度、海陆掩膜。

**建议顺序**：先 M0 + M1（只诊断、不改高度），确认陆源泥沙是否已经在陆架沉积、海底输运图是否合理；
再决定是否做 M2。当前不实现，不升缓存。

#### 5.8d 侵蚀—水文一体化：历史、可行性与分阶段（2026-12-11）

> 用户补充：**水文与侵蚀显式分离，是之前无法实现 SimpleHydrology 完整
> 侵蚀+水文一体的退而求其次；如果能一体化，最好。**
> SoilMachine 是 SimpleHydrology 的后续衍生；geotransport 是同作者衍生；
> Meandering-rivers 是另一套水文参考。

**参考事实**：

- **SimpleHydrology** 的 `Drop` 同时携带 `volume`、`sediment`、`speed`、`discharge/momentum`
  并直接改高度；没有独立的“先侵蚀、再另跑水文”阶段。它的水文是液滴/水量场的一部分。
- **SoilMachine** 是同一脉络的衍生：水粒子有 `volume/sediment`，`map.add/remove` 同时改
  水层/土层，`cascade` 做松弛；也是侵蚀+水/材料一体。
- **geotransport** 是同一作者的概率通量输运：给定流场后解水量/泥沙通量；
  可作为一体化后的流量/输运求解器。
- **Meandering-rivers** 是独立的河道迁移/曲率模型，不是 SH 的衍生；只能供水文形态参考。

**当前代码的断点（2026-12-11 当时判断；截至 2026-12-13 已有变化，见下）**：

- `ErosionEngine` 已有 `wat`、`dis`、`momX/momY`，但它们是**液滴副产物**：
  `dis` 是流量代理，不是权威水量/水面；`wat` 是单滴蒸发量，没有全局水量场。
- 水文阶段是独立的 `HydrologyPipeline`（D8/湖/水位/端口），不读 `ErosionEngine` 的水量场。
- `SurfaceTile` 当时只有设计、没有实现；**现已落地并进生产**（S2.5a，后处理阶段默认开），
  水文写回、风蚀、材料都读写这一份共享环境。

**一体化需要补的状态（不是小改）**：

1. **水量/水面**：每格 water volume / water surface Y（河/湖/海统一），不能只有 `dis` 代理。
2. **流向/通量**：由水量场/坡度/动量产生，而不是另起一套 D8；geotransport 可作通量求解器。
3. **湖/溢流**：一体化后湖面必须由水量场闭合/溢流得到；不能再由独立湖求解器“补”。
4. **材料/泥沙**：水、沙、粒径、regolith 同环境；SoilMachine 的层栈/粒径可参考。
5. **流式**：水量场/湖面必须局部有界；跨 tile 端口/边界协议必须确定。

**分阶段路线（以 §〇.1 为准）**：

- **I0 共享环境骨架**：`SurfaceTile` SoA（已落地）+ 只读适配。
- **I1 诊断对照**：把 `ErosionEngine` 的 `dis` 与水文水面写进同一 `SurfaceTile`；
  只用于判断 `dis` 是否可当水场（已试，结论：**不能**）。
- **I1b 真水量场原型（已删除，2026-12-12）**：曾是独立水场桥接；违反“不另造轮子”，
  以 §〇.2 的生产统一 Drop 粒子为准。
- **I2 单向耦合（已删除）**：曾把独立水场水面注入侵蚀；以生产 `ParticleTile` SH 升级臂为准。
- **I3 一体化替换**：生产统一粒子能重建现有河/湖且更自然后，独立水文降为回退；
  不再把 settle/显式沉积作为中间方案。

**I0 已落地（2026-12-11）**：

- 新增 `worldgen/surface/SurfaceTile.java`：纯 Java SoA，字段含
  `groundE/Y`、`waterVolume/waterSurfaceY/waterKind`、岩性/层位、regolith/粒度、
  温度/湿度/降水/风、channel/lake/sea/locked 掩膜、C/M/F/weathering supply。
- 新增 `SurfaceTileProbe`：只读适配 `ParticleTile + BaseWorldSampler`，
  V2 48² 窗口输出 sea=90、land=2214、material=2283、supply=34.29e、
  regolithMean=0.497；无生产写入。
- `verifyBaseCore` PASS（核心 137 文件独立编译，白名单 62）；默认侵蚀 SHA 仍
  `a9f11665…`，生产默认/缓存不变。
- 当前 waterVolume=0、channel/lake masks=false；这是 I1 要补的内容。

**I1/I2-lite 已试（2026-12-11，修正后结果）**：

- **先纠正一个假阴性**：旧探针把 wu 坐标直接当 block 传给水文
  （`horizontalScale=2.0` 时错位半个世界），得到“dis 与河道几乎不重叠”的假结果。
  已改为 `centerBlock=wu·hs`、`radiusBlocks=wu·hs`、`k=i*nx+j`，并统一
  `ProcessContext.assemble` 高度映射。
- 修正后同一 48² V2 窗口：hydrology **sea=90、lake=0、channel=38**；
  `SurfaceTile` bed 与 hydrology bed 仅 1,141 格有差，**mean 0.039、max 0.859 格**
  ⇒ I2-lite 的共享地形输入已对齐。
- `dis` 在 channel 上均值 **16.11**，channel 外 **2.36**；
  top10% 覆盖 channel 的 **97.4%**（recall 0.974），precision **0.160**。
- **结论**：`dis` 不是权威 water surface，但它是**高召回率的河道代理**；
  precision 低是“高 dis 的非河道格”多。I2-lite 只能证明共享环境/投影可行，
  **不能把 dis 当水面，也不能用“dis 候选筛选”替代真正一体化**。
- **下一步**：按 §〇.1 做 **I1b 真水量场**（water volume/surface + 共享流向）；
  不调 settle、不做显式沉积/扇，也不把 I2-lite 当目标。

**I2-lite 生产路径核查（2026-12-12）**：

- `CellGenerator` 生产路径：`HydrologyPipeline.run(gen, tp, request)` 内部走
  `ProcessModelTerrainInput.borrow(gen)`，**与侵蚀共用同一个 `ProcessRuntime`**。
- 48² V2 实测：2,304/2,304 格 `hydrology bed == Cell.height`，
  `bedVsCellHeight mean/max = 0.000000` ⇒ 生产输入本来就是同一份 P，不是独立地形。
- 采样时 `Cell` 尚未有水（lakeMask=0、riverNetDischarge=0）；水文结果由
  `GeoGenesisTerrain.applyHydrologyValley` 写回同一批 `Cell` 的
  `riverSurfaceY/lakeMask` ⇒ 生产输出也落在同一环境。
- **结论**：生产已有的共享环境是 **`Cell`**；`SurfaceTile` 是第二套表示。
  不能再把 `SurfaceTile` 做成平行权威状态。下一步应做 `SurfaceTile ↔ Cell`
  适配/往返校验，明确“核心 `SurfaceTile` 权威、应用 `Cell` 投影”或反向；
  在职责确定前，不把 SurfaceTile 强接生产，也不复制水文求解器。

**SurfaceTile ↔ Cell 往返校验（2026-12-12）**：

- 新增 `terrain/SurfaceCellAdapter`：只搬字段，不另算地形；明确
  `SurfaceTile` 为核心权威、`Cell` 为应用投影。
- 首次往返暴露两处字段损失并已修复：
  - `Cell.riverSurfaceY` 无水体格曾被投影成 groundY ⇒ 改为原样保留；
  - `SurfaceMaterial.solutePotential` 未进 SurfaceTile ⇒ `SurfaceTile` 增加字段并贯通。
- V2 48²、2,304 格往返：`eBad/heightBad/materialBad/climateBad/rockBad/waterBad`
  全部 **0**，`eMax/hMax/climateMax = 0`。
- `SurfaceCellAdapter` 属应用层投影，已加入 `verify-base-core` 白名单并带理由；
  `verifyBaseCore` PASS：核心 137 文件 / 白名单 63 文件。
- 适配器本身仍只用于诊断/校验（2026-12-12 当时）；但 `SurfaceTile` 已由 S2.5a 接进生产
  （后处理阶段默认开），`Cell` 仍是落块层的运行时权威，两者职责见 S2.5a/S2.5d。

**I2 单向生产投影 A/B（2026-12-12）**：

- 源：生产 `GeoGenesisTerrain.getChunkCells(chunk 1406,-129)`（侵蚀+水文写回后的真实 Cell）。
- 路径：`Cell → readCell → SurfaceTile → writeCell → Cell`，256 格。
- 结果：`eBad/heightBad/materialBad/climateBad/rockBad/waterBad` 全部 **0**，
  `eMax/hMax/waterMax = 0` ⇒ 生产水文输出经共享环境投影无损。
- **性能警告**：该冷启动 chunk 实测 `hydro=1,396,172ms`（约 23 分钟），
  日志显示 `region(43,-4)=188s`、`region(44,-4)=51s`；探针未走生产 prewarm/缓存，
  不能当作生产稳态耗时，但说明冷区求解成本极高。后续任何生产接线必须先做
  prewarm/缓存/索引命中验证，不能在主线程冷启动。
- 当前仍不把 `SurfaceTile` 写进生产；I2 只证明“单向投影无损”。

> ⚠ **历史/代码已删除（2026-12-12）**：以下 I1b 桥接与 I2 水面试驾
> 已被判定为“独立水场再投影”的跑偏路线，相关代码全部删除；以 §〇.2 为准。

**I1b 真水量场桥接（2026-12-12，诊断，不改默认）**：

- **先否掉一个独立求解器原型**：本日另写 `SurfaceWaterField`（priority-flood +
  runoff + 湖收支 + 河深）。在 V2 湖窗实测 **lake=0、河网直线化、top10% `dis`
  召回仅 0.106**，明显差于现有水文；已删除，避免形成第二条更差的水文链。
- **结论**：现有 `HydrologyPipeline.Result` 本身已经是逐格
  `bed/level/depth/waterSurface/discharge/parent/channel/lake/sea` 的水量场；
  缺的不是“再写一个求解器”，而是**把它变成共享环境状态**。I1b 因此改为桥接：
  现有水场 → `SurfaceTile`，求解器替换留到 I3。
- `SurfaceTile` 补齐共享水状态：`waterVolume`（block³，深度×格面积）、
  `waterDepth`、`waterSurfaceY`、`waterKind`、`flowX/flowZ`、`discharge`、
  `cellBlocks/cellArea`；`Column` 同步暴露。
- 新增 `hydrology/HydrologyWaterProjector`：按水文 `k=i*nx+j` 与任意窗口
  `gridOriginBlock` 映射到 `SurfaceTile`；湖/海用 hydrology 的水面，河道因
  hydrology 的 `depth` 只覆盖湖，改用**同一套** `RiverCenterlines` 的
  Leopold–Maddock 深度律（`depthForPublic`，Q + 当地坡度）补真实水深。
- 探针 `HydrologyWaterProjectionProbe`（V2 canonical 湖窗，radius=300 blocks，
  step=2，SurfaceTile 48²）：
  hydrology `sea=0 lake=13,522 channel=2,271`；投影后 `lake=470 river=104`，
  湖水量 **2,151.3**、河水量 **440.3** block³，`maxDepth=2.291`，
  `max|bed-groundY|=0.000000`，`invalidSurface=0`。
  输出 `build/hydrology-water-field/water.png`（湖/河/海色）与 `summary.txt`。
- 边界：这是**桥接**不是一体化；侵蚀尚未读这份水，湖/河仍由现有水文求解器产出。
  下一步 I2 只做单向耦合（侵蚀读水面/水深或掩膜），不改生产默认；I3 才谈替换。

**I2 单向水面试驾 A/B（2026-12-12，诊断，不改默认）**：

- `ErosionEngine` 增加可选 `waterDepthE`（与 `flat` 同量纲）；**不改变任何方法签名**，
  由 `setWaterDepthE` 注入，避免破坏 `ErosionScratchProbe`/`GuideErosionBench` 的反射签名。
  流动面 = `flat + waterDepthE`：方向 Sobel、`dh`、`nH0`、速度项都读水面；
  笔刷仍只改地形。真实水场启用时关闭旧的 `-h0` depthBoost（水深已在流动面里）。
- `ParticleTile.buildWithWater` 把共享 `SurfaceTile` 的 `waterSurfaceY/groundY`
  经 `ProcessContext.eFromHeight` 换成 146² e 水深；水场窗口外为 0。
- 探针 `I2WaterSteeringProbe`：同一基线 P，一条臂不读水，另一条臂读基线 P 解出的水场
  （hydrology radius=300/step=2），单向无反馈。
- V2 湖窗 48² 实测：water lake=470 / river=104，lakeVol=2,151.3 / riverVol=440.3，
  maxDepth=2.291；`max|hydrologyBed-groundY|=0.0534` block（水文窗口采样与 P 的
  粗差，已小到不影响 A/B 定性）。
  A/B：`mean|Δdelta|=0.000906 e`、`max|Δdelta|=0.018529 e`（≈4.4 block）、
  改动格 1,403/2,304（60.89%）；总 delta 基线 -1.693、耦合 -2.807（多蚀 1.114 e）。
  `build/i2-water-steering/diff.png`：湖底/出口偏蓝（更多侵蚀）、湖缘偏红（更少侵蚀），
  是“水面控制流向 + 平湖面抑制平衡浓度”的直接结果。
- **判断**：单向耦合已产生真实但**局地**的差异；是否足够可见，要看游戏/预览目检，
  不能拿探针数字当验收。若仍然“几乎无差距”，缺的就不是水场本身，而是
  **泥沙在水中的寿命/落淤**（当前 91% 侵蚀物在液滴寿命末端被丢弃）；但修正它
  必须作为完整侵蚀-水文的一部分，不得回退成 settle/显式沉积规划。
- 生产默认：`waterDepthE == null` ⇒ 逐位退回原路径；默认 delta SHA 仍
  `a9f11665…`；`verifyBaseCore` PASS（137/64）。

**硬约束**：

- 不直接删除现有 `HydrologyPipeline`；先做 A/B 回退。
- 不把 `dis` 当权威水面；必须补 water volume/surface。
- 一体化不能破坏无限世界/流式/无接缝；湖面/溢流必须有界闭合。
- 先证明“水量场能解释现有河/湖”，再谈“用一体化替代”。

当前状态（2026-12-12 当时）：**SH 统一粒子参考复现已落地（诊断，§〇.2）**；I1b/I2 独立水场/水面投影代码已删除。
截至 2026-12-13：P1（覆盖 + 降水撒点）与水蚀后处理均已默认进生产，SH 的机制已并入
`ErosionEngine` 液滴链；跨 tile 长途接力仍属开放项，不另建独立 SH 实现。

#### 5.7a S2.4a 供给图记录（2026-12-11，诊断，不改高度）

**实现**：`ErosionEngine` 增加可选逐格 `supplyOut`（笔刷正向取料累加）；
`ParticleTile` 仅在 `collectSupply=true` 时复制中心区；`SupplyMapProbe` 输出
`build/supply-map/`（`supply.png` / `slope.png` / `sinks.png` / `summary.txt`）。

**实测（V2 144wu，中心 45000,-4100）**：

- 陆地 70.7%；供给非零 **18,437 格**，总供给 **204.55e**。
- 坡度 p50/p90 = **0.525 / 1.209 块/wu**。
- 低坡（≤0.35 块/wu）仅 **1,725 格**，承载供给 **10.19e = 总供给的 5.0%**。
- 候选汇（低坡且本地有供给）与低坡格完全相同 ⇒ 95% 的供给产生在坡面上，
  不在本地低坡。

**设计含义（2026-12-12 修正）**：

> 本节 S2.4b/c 及“提议沉积图”是失败诊断，**不采用**；不再以“视觉上像冲积扇/谷底”
> 作为目标。沉积/谷地形态应由完整侵蚀-水文一体化自然产生，不单独规划。
> 以下仅保留当时的供给观测，供理解为何不走这条路。

1. “找本地低坡就沉积”只能处理 5%，其余 95% 会无处可去；这不是完整方案。
2. 有界局部下坡级联/供应倾倒会产生尖峰/圆包，不能作为生产沉积器。
3. 输送支持域/边界 outflux 的约束仍有效，但不再用于显式沉积规划。
4. 不再出“提议沉积图”作为验收；下一步是 I1b 真水量场。

#### 6. 实施边界（开发方）

1. 不改第一阶段 `B`；不新建方块/物品。
2. 不引全图统计/全局连通域/整图顺序液滴。
3. 每阶段必须有生产路径探针/账本；改产出必升缓存并对拍。
4. 先修 `localCharge` 陈旧注释、`riverDistance` 硬置 ∞、`ProcessRuntimeCheck` 过期断言，
   再动行为。

#### 7. 先修的事实问题

- `ErosionEngine` 类 javadoc 的 `localCharge` 已不存在（2026-11-07 删除键），先改注释再改行为。
- `GeoGenesisTerrain.java:326-331` 把 `riverDistance` 硬置 ∞，绿洲环断。
- `ProcessRuntimeCheck` 的「real nonzero P negative control」在 HEAD 即失败（默认参数漂移）。
- `P1CellRenderProbe` 冻结输入明确 `erosionEnabled=false`/`riverEnabled=false`，只能守第一阶段。

---

#### W0.6a 余沙子问题（历史子案例，已不采用）

> ⚠ 2026-12-12：本节 A/B/C 候选（沉积预算、settle、路径加权）全部是旧路线，
> 已被 §〇.1/§5.8d 取代；不实施显式沉积规划，settle 也已目检判定无差距。
> 仅保留“为什么不能照搬参考”的事实分析。

##### 设计事实（为什么不能照搬参考）

- 本引擎是**多尺度造型器**，不是单尺度液滴泥沙模型：
  C（R=7/LIFE=20/ERODE 0.100/DEPOSIT 0.010）= 宏观谷地；
  M（R=4/LIFE=30/0.120/0.015）= 中脊/冲沟；
  F（R=2/LIFE=20/0.150/0.020）= 细沟。
- `sed` 是沿路径的局部载沙量：`delta=0.1*(c_eq−sed)`，
  `c_eq=(1+10·flowGate)·heightDrop + depthBoost`。C 尺度回填率只有取料率的 1/10，
  ⇒ 20 步截止时大部分仍悬浮，这是参数设计的自然结果，不是“粒子死亡”。
- `STALL` **不是沉积机制**：它把液滴从洼地切到 `tracking`（跳过笔刷/cascade，
  沿 `dis`/动量继续走），目的是跨过洼地继续刻蚀，不是把余沙倒在那里。
- `dis` 是引擎已有的汇流/动量场；`flowGate=ld/(ld+4)` 已把侵蚀强度与汇聚程度绑定。
- 无缝约束：1wu 世界坐标 hash 播种、owner 48wu/halo 40wu、10wu blend；
  任何延长寿命/支持域的做法都必须重新证明不越 halo。
- **陈旧注释**：类 javadoc 仍写 `localCharge` 正反馈，但代码自 2026-11-07 已删除该键；
  当前容量公式只有 flowGate + depthBoost。再设计前必须先修正这条“注释说谎”。

##### 为什么参考式回填不合适

- SimpleHydrology 的 Drop 是单尺度、`maxAge=500`、`depositionRate=0.1`；
  终止回填是长寿命液滴的偶发终点。
- 我们的 C 液滴 20 步是**宏观刻蚀的计算截止**，不是水力终点；把它当“粒子死亡”回填，
  等于把数值截断变成随机沉积：斜坡、山脊、随机终点都会加高，抹平设计起伏。
- 实测 −9~10% 毛侵蚀、+0.7~1.0 格平均抬升、94% 格点变化，效果一般。

##### 候选设计

**A. 沉积预算 + 独立沉积层（推荐战略）**

- 终端余沙不写高度；账本输出每 tile/每汇水段的 `supply`。
- W2 用 supply + 我们的地形类型/水文/`dis`/坡度，在冲积扇、谷底、湖口、河口、山麓放置沉积。
- 优点：保留引擎造型；沉积有地质选址；不随机垫高。
- 代价：可见效果推迟到 W2；需要预算与规划器。

**B. C 尺度输运-沉降两阶段（可选的引擎内局部机制）**

- 侵蚀阶段不变；C 液滴到寿命后进入有界 settle 段（无侵蚀），沿用方向/`dis`/动量；
  仅当 `sed>c_eq` 时按 `DEPOSIT_C` 沉降；遇到洼地/`tracking` 汇点则沉淀余沙；边界记 outflux。
- M/F 短 settle 或不 settle。
- 优点：复用既有机制，沉积沿流路到汇点；缺点：延长支持域，需 halo 证明；仍可能在山坡沉降。

**C. 路径加权沉积（备选）**

- 记录最后 N 个位置，仅在低坡/高 `dis` 的路径点分配；否则 outflux。
- 支持域不变，但需要路径缓存和权重；仍不如 A 有地质选址。

**推荐**：A 为战略；若要引擎内立即见效，只对 C 做 B 的小步试验，不做全局终止回填。

##### 验收

- 终端余沙默认不写高度（A）或仅 C settle（B）；产出变化必须升缓存并对拍。
- 沉积选址必须能说出：供沙来自哪、为什么在这里减速、是否堵河/堵湖口。
- 边界 outflux 必须显式记账；不允许 tile 边缘堆沙。
- 先修 `localCharge` 陈旧注释，再改行为。

### W1 局地气候 + 供料 + 风沙

- 复用现有风/温/降水；首版局地输入从 `B` 与有界邻域派生，不读本轮 `P`。
- 物理风化：近冻结区 + 有水 → 少量母岩转为可搬运碎屑（冻融供料），不直接画冲沟。
- 风沙：只搬**已有的干燥松散细料**；受风向、起搬阈值、背风减速控制；
  湿地/裸硬岩不起沙。首版只改表层材料与微量高度，不做大沙丘。
- 化学风化：可溶岩溶蚀作为独立候选，记录固相损失与溶质去向；
  不把溶掉的岩石算成砂，不默认生成天坑/暗河。
- 空间降水接入**侵蚀液滴**与接入**水文产流**分开对拍；后者会改河湖，单独开关。

### W2 河段形态（改为一体化自然结果，不做显式沉积）

> ⚠ 2026-12-12 计划修正：本节原“冲积扇/三角洲/供沙沉积”方案撤销。
> 河段形态、谷地加积、湖口/河口地貌应由 I1b 水量场 + 侵蚀共同演化自然产生；
> 不设显式沉积规划器，也不单独做扇/三角洲形状。

- 先固定源头/汇流点/跨区端口/湖口/纵向水位，只让低坡、宽谷段试验曲率内外弯差异。
- 有余量再做有界侧移；窄谷、急坡、端口附近渐隐；挤出走廊/自交/断水即回退原段。
- 沉积/加积不是独立步骤：由同一水量场下的侵蚀-搬运-沉降自然产生；只做掩膜与边界记账。
- 不与 W1 同批上线；需单独的「河网/湖面对拍」。

> ⚠ 2026-12-13 收敛：本节“窗口检测/按现象立子系统”的路线**已作废**（违反 §〇.0）。
> 池塘/小溪/盐滩/喀斯特等是同一水文权威 + 侵蚀/沉积的**输出**：小盆=池塘、确定性骨架=小溪、
> 盆地分类=盐滩/溶潭，已随 W3a/W3b 默认进生产；**不得再写窗口扫描/追踪检测器**。
> 下文仅作历史思路留档。

### W3 水体细类（历史路线，已被 §〇.0 覆盖）

- ~~池塘/小溪/盐滩/喀斯特/冰斗接入同一水文权威，逐类证明洼地闭合。~~
  现状：这些现象由同一水文权威自然产生——小盆地水量平衡→池塘/盐滩/溶潭，
  确定性骨架 trace→小溪/支流；闭合由生产 `equilibrium`/`resolved` 证明，不另写检测器。
- Wegener 的池塘只是「24 点采样圈闭 + 外廓封顶 + 装饰阶段垫岸」，不是闭合证明；
  其工程结构仅作机制参考，本项目闭合/水量证据已由现有盆地求解给出。
- ~~窗口：池塘 3×3、小溪 5×5 步上限、湿地 73×73×14。~~ 已删除：按现象写窗口检测
  违反 §〇.0，且生产盆地/骨架已覆盖这些输出。
- 冰斗依赖雪线/温度/降水（已有）；盐滩依赖极旱与封闭洼地；喀斯特依赖碳酸盐岩性
  ——后两者已落地（W3a/W3b），冰斗专属形态（终碛坝）仍未做。

### W4 高风险收尾

> 2026-12-23：W4 海岸过程已单独收敛为方案稿 [`R009 海岸过程设计`](R009-coastal-process.md)；
> 用户前置约束：**不要独立计算**，必须在同一风蚀/水蚀/水文/沉积共享环境中共同作用。
> 本节以下原口径保留为历史背景。

- 牛轭湖是截弯后由骨架 + 盆地自然产生的**输出现象**，只作连通性验证项，
  不新建“牛轭湖子系统”、不按 chunk 独立裁；真正需要全局视角的是截弯连通性判定。
- 海岸动力学（沙岸/崖岸/礁盘/潮滩 + 海蚀形态；河口形态由一体化自然产生）：
  会改已验收的海岸高度带，必须单独立项、单独出图、单独裁定；不显式设计三角洲。
- 深层洞穴/地热/熔岩流按玩法优先级另排。

---

## 六、验收

### 6.1 第一阶段守护

- `verifyV2` 全项 PASS；用户认可的 V2 窗口重出图一致。
- `runP1CellRenderProbe` 保留为历史回归（其冻结输入排除侵蚀/水文），
  **不作为第二阶段验收**。

### 6.2 第二阶段验收

| 维度 | 方法 |
|---|---|
| 生产路径 | 精确预览 / 探针 / 实机读同一结果；大范围 `sampleCellCoarse` 不含侵蚀，不能当验收 |
| 账本 | `runErosionLedgerProbe`：每窗口输出挖填量、边界通量、闭合差；`runErosionDeltaHashProbe`：固定 owner 的 delta SHA 与 HEAD 对拍 |
| 接缝 | 同坐标冷/热缓存、正反查询顺序、真实边界带（不是窗口深处） |
| 水文 | 断流、漏湖、假坝、河床高于两岸、湖岸干圈 |
| 性能 | `[WGP]` 全流程诊断；对比 W0 前后同窗口耗时 |
| 视觉 | 湿润山地、干旱盆地、低坡曲流、跨区汇口、海岸五类窗口 |

### 6.3 缓存与对拍

- 任何改变地形/水文/落块产出的改动必须升 `PreviewDisplay.CACHE_SCHEMA_VERSION`
  与 `ProcessContext` 的 `v2-envelope-*` 身份，并与用户认可的标准图对拍。
- W0 设计为产出不变，不升缓存；若最终改变产出，按上条执行。

---

## 七、开放问题与建议（需用户裁定；以下为开发方建议，尚未写成裁定）

1. **表层材料是否影响落块**：只影响沙/砾/土/裸岩的表层选择，还是允许改变地形高度？
   - 建议：**影响落块；只有物质净增减才改高度**。同一高度可按表层组成选择裸岩/砂/砾/土；
     风化把母岩转成碎屑时首版不改高程；碎屑被搬走或沉积进来，才进 `P`。
2. **风沙目标**：只做表层纹理与微量搬运，还是允许形成沙丘/黄土等可见地形？
   - 建议：**允许小型背风沙丘，暂不做区域性黄土覆盖**。沙丘是能验证「供砂—搬运—减速落下」全链的
     最小可见样例；黄土另需细尘来源与远距离沉降，不能复用局部搬砂规则再叠噪声。
3. **质量守恒强度**：严格闭合（所有残差必须归因），还是允许「出界/溶解」作为可解释差额？
   - 建议：**控制体内严格对账，控制体可以开放**。出界是输出通量，溶解是固相转溶质，
     蒸发记水账；它们不是「允许的残差」。W0 先如实记录现有损失，不为账面好看补沙或改地形；
     `Δe` 总和在明确面积、高程换算与材料计量前不能直接称质量。
4. **气候接入水文**：本阶段是否允许改流量/成河门槛/湖面？还是只接侵蚀液滴？
   - 建议：**应该接，但分两阶段验收**。先做「固定同一份 `P`，只比较产流与湖泊收支」的诊断对拍；
     再看「气候改变 `P` 后的全链结果」。只接液滴不等于不影响水文：当前水文默认吃 `P`，
     必须显式固定 `B`/`P` 口径，不能假设隔离。
5. **海岸动力学**：是否接受改已验收海岸高度带；若接受，何时单独立项？
   - 建议：**可以局部改，单独立项**。先只读出图（波浪暴露/岩性/供沙/河口/浅滩），
     首个塑形实验只选一个因果清楚的过程（如岩岸削蚀与岸平台），不要一次上齐五类。
     允许试验窗口里岸线因最终高度过海平面而移动；不改 `B`、海平面或陆架公式；
     专门复查热点岛—大陆海槛、环礁通海口与河口是否被截断。
6. **参考代码使用边界**：SoilMachine 无许可证正文、MicroClimate 无许可，是否只作机制阅读？
   - 建议：**全部只借机制、独立实现**。SoilMachine 是 README 声明 MIT、无独立许可证正文
     （GitHub `license=null`、`/license` 404），不应写成「没有许可声明」；MicroClimate 未发现项目许可；
     `planet-simulation` 新版明确非商业许可。即使 Meandering-rivers 与 Wegener 有 MIT，
     本项目继续遵守不搬代码、常量表、资源与测试图的约定。

---

## 八、本轮已完成 / 未完成

> ⚠ **2026-12-12 计划修正（§〇.1）**：本节保留历史结果，但其中的
> S2.4 沉积规划、FTG/settle 尾段、C-only、冲积扇/三角洲都不是当前计划。
> 当前主线只有：完整侵蚀-水文一体化 → I1b 真水量场；性能优化等效果认可后再做。

**已完成（2026-12-11）**：

- 只读核查生产链、侵蚀账本边界、水文高程口径、气候/土壤现状（证据见 §二）。
- 归档三个新参考 + Wegener v0.5.0 对照快照，登记 `参考/INDEX.md`。
- 本文设计记录与文档库登记。
- **W0 账本已实现并验证**：`ErosionLedger` + `ErosionEngine`/`ParticleTile` 旁路累加；
  `runErosionLedgerProbe` 逐位对拍 PASS；`runErosionDeltaHashProbe` 与 HEAD SHA 相同；
  未升 `CACHE_SCHEMA_VERSION`，未改地形/水文/落块产出。
- **W0.5 终止结算实验已完成，默认已撤回**：用户判定“效果一般”；参考式回填
  把数值截止当水力终点，−9~10% 侵蚀、+0.7~1.0 格平均抬升，未采用。
  `-Dgeogenesis.erosionTerminalDeposit=true` 仅保留为实验臂；默认产出回到
  丢弃臂 `5d70c8ca…`。缓存 **218** 仅用于隔离实验臂（`cacheSchemaHash` 已加策略项）。
- **W0.6 整体系统分析已完成，S2.0 设计决定已记录（开发方）**：第二阶段现状矩阵
  （水蚀/水文/气候/材料/风化/风/沉积/海岸/热坡/运行层/应用层）、交互顺序与反馈环、
  S2.0~S2.5 分阶段路线；已定：水文吃 P + 共享 SurfaceColumn/SurfaceTile。
  ⚠ 2026-12-12 修正：**不再设“沉积先谷底/山前扇”的显式阶段**；沉积是完整
  侵蚀-水文一体化的一部分，不单独规划。
  余沙窄分析保留为 W0.6a。
- **S2.1 材料/风化供料已实现（材料 only）**：`SurfaceMaterial`/`WeatheringField` 接入
  `BaseColumn/Cell`；暖湿窗口 regolith mean 0.526 块；高度哈希/P1 双 SHA 不变；
  `verifyBaseCore`/`verifyV2` PASS。
- **S2.2 regolith 侵蚀已实现并设为默认**：风化层先耗、耗尽回退基岩硬度；
  144wu +5.30%（regolith 占 24.76%），288wu +5.69%（27.49%）；默认哈希 `a9f11665…`，
  关闭臂 `5d70c8ca…`；缓存 **219**；P1 双 SHA 不变。水文 601² off/on：湖 0→0、
  河道 64→108（+44 格），两图几乎一致；正典 1401² 因耗时中止，未作结论。
- **S2.4a 供给图已完成（诊断，不改高度）**：`SupplyMapProbe` 输出逐格毛侵蚀 supply；
  V2 144wu 供给 204.55e、18,437 格非零；低坡（≤0.35 块/wu）仅 1,725 格、承载 10.19e（5.0%）。
  ⇒ 当时推断“S2.4b 必须做有界沿流路输送”；后续证明这是失败路线（圆核/尖峰），
  已按 §〇.1 取消，不再作为计划。
- **S2.4b/S2.4c 有界级联诊断已完成（不改高度）**：S2.4b 12 步/坡折+洼地+dis≥5
  沉积 32.6%、仍偏脊缘；S2.4c 加下降 12 格门槛、24 步、沿程 12% 薄沉积，
  沉积 26.9%、outflux 73.1%、单格峰值 0.074e。
  **但两者用的 6 格圆核是诊断误入，圆包/峰值不可作为设计依据；已按 §5.8a 废弃。**
- **S2.4 后处理基座（历史记录，不采用）**：回到 SimpleHydrology +
  FreeTerraForged-1.21.1 + SoilMachine；现有 `ErosionEngine` 的侵蚀/笔刷/`sed` 算法
  不改，只加默认 0 的实验尾段。沉积落点仍按 FTG `Erosion.java:106-116` 的
  **4 邻域双线性**作为参考原语，加 `erosionMask` 式河/湖/海保护；
  终端余沙按 SimpleHydrology `water.h:74-82,119-142` 记账、默认不写高度；
  松弛复用现有 SoilMachine 型 `cascadeLocal`。2×2 落点 + 24 步 = 25 < 40 halo，
  **不需要 208² 缓冲**；此前的 pad 9/208² 结论撤回。
- **FTG 2×2 诊断试跑（失败，不采用）**：圆核消失，但聚合 supply 一次倾倒
  造成尖峰——静态高度 1.204e/183.2 格，加动态 `hWork` 仍 0.572e/88.3 格。
  说明 FTG 双线性只能用于**小量、逐液滴**的落点，不能独立做“供应级联沉积器”。
- **settle 尾段实验已删除（2026-12-12）**：`SEG_LEN_C/M/F=0` 与 91% 终止丢弃
  是旧侵蚀生命周期事实；settle 尾段、C-only、尺度掩码及对应探针/缓存开关
  已全部删除。288wu 目检“几乎无差距”，它不能替代完整侵蚀-水文一体化。
  默认 SHA 仍 `a9f11665…`，不再保留 settle 调参入口。
- **P0 事实修复已完成（2026-12-11，零产出变化）**：`ErosionEngine` 类 javadoc 删除
  不存在的 `localCharge` 正反馈；明确 `SEG_LEN_C/M/F=0`/`DIS_EXTRA_C=0` 是当前
  禁用语义；标注 `erodeSpeed/depositSpeed` 与 `ERODE_*/DEPOSIT_*` 当前未读取、
  实际 `effD=RELAX_RATE=0.1`。`ProcessRuntimeCheck` 对齐 S2.2 regolith 策略并改用
  V2 活跃陆地窗口，**PROCESS RUNTIME ALL PASS**；默认 delta SHA 仍 `a9f11665…`。
- **统一环境硬约束已记录**：§5.2.1/§5.3 明确同一 tile 只有一份 `SurfaceTile`；
  风化/水蚀/水文/沉积/风沙/海底都在同一环境上按冻结顺序作用，禁止模块私有
  地形/水面/气候副本或另建海洋小世界。
- **侵蚀-水文一体化目标已记录（§5.8d）**：显式分离是过去无法做 SimpleHydrology
  完整一体的退路，不是理想架构；SoilMachine/geotransport 同源衍生，Meandering
  是独立水文参考。当前缺 water volume/surface/闭合湖面；分 I0 共享骨架 →
  I1 水量场原型 → I2 单向耦合 → I3 一体化替换，现有独立水文先保留为回退。
- **I0 共享环境骨架已落地（2026-12-11）**：新增 `SurfaceTile`（地形/水面/材料/气候/
  掩膜/supply 同状态）与只读适配 `SurfaceTileProbe`；V2 48² 输出 sea=90/land=2214/
  material=2283/supply=34.29e/regolithMean=0.497；`verifyBaseCore` PASS；
  默认侵蚀 SHA 仍 `a9f11665…`，生产默认未接。
- **I1/I2-lite 共享环境对照（2026-12-11，已纠正假阴性）**：旧探针把 wu 当 block、
  索引转置，误得“dis 与河道不重叠”。修正 `wu·hs → block` 与 `k=i*nx+j` 后，
  48² V2 窗口 hydrology sea=90/channel=38；SurfaceTile bed 与 hydrology bed
  mean 0.039、max 0.859 格（共享地形输入对齐）；`dis` 在 channel 均值 16.11
  vs 外部 2.36，top10% recall **0.974**、precision 0.160。`dis` 不是水面，
  但是高召回河道代理；I2-lite 可共享环境，不能宣称完全一体化。
- **I2-lite 生产路径核查（2026-12-12）**：`HydrologyPipeline.run(gen)` 借用
  `gen` 的同一 `ProcessRuntime`；48² V2 的 2,304/2,304 格
  `bed == Cell.height`（mean/max 0）；水文结果由 `applyHydrologyValley`
  写回同一批 `Cell`。生产共享环境本来就是 `Cell`，`SurfaceTile` 是第二套表示；
  下一步先做 `SurfaceTile ↔ Cell` 适配/职责划分，不建平行权威状态。
- **SurfaceTile ↔ Cell 往返已无损（2026-12-12）**：新增 `SurfaceCellAdapter`
  （核心 SurfaceTile 权威、Cell 应用投影）；补齐 `riverSurfaceY` 与
  `solutePotential` 两处字段损失后，48²/2,304 格往返全部 0 差异；
  `verifyBaseCore` PASS（核心 137 / 白名单 63）。仍只用于诊断，未接生产默认。
- **I2 单向生产投影通过（2026-12-12）**：生产 `getChunkCells(chunk 1406,-129)`
  的 Cell → SurfaceTile → Cell，256 格 e/height/material/climate/rock/water
  全部 0 差异。性能警告：该冷启动 chunk `hydro=1,396,172ms`（region 43,-4
  188s、44,-4 51s），探针未走 prewarm/缓存，不能当生产稳态；生产接线前必须先
  验证冷启动/缓存/主线程预算。

**未完成（有意）**：

- ~~W1 气候/风沙、W2 河段形态、W3 水体细类待逐项确认后实施。~~
  （2026-12-13 更新：W1~W3 已随后处理阶段默认进生产，见 §〇.0；W4 仅海岸动力学待确认，
  牛轭湖等属现象输出、不单列子系统。）
- `GeoGenesisTerrain.java:326-331` 的 `riverDistance` 仍硬置 ∞；两份
  `BaseWorldSampler` 的覆盖一致性仍是运行层待办。

### 8.1 二次复核修正（2026-12-11）

只读复核五个参考的实际调用后，修正/补充如下：

- **SoilMachine**：层栈是「按厚度计的类型化高度层」，不是质量库存；`density` 不参与，
  `height()` 还把水层算进去；`flood()` 只在条件满足时部分回填且有单位/丢沙问题，
  不再是「余料回收」的正面例子。风沙确实能改可见高度，但其 LBM 风场与风粒子脱节，
  且存在「先扣后加」的顺序性损失，不能当正确实现引用。
- **Meandering-rivers**：等弧长重采样下，其上游卷积可等价为按上游距离衰减的卷积
  （反转填充不是独立数学错误）；真正缺陷是非等距失真、常数因子下溢、窗口远大于有效衰减长度。
  截弯返回的 `oxbowPts` 被局部丢弃，**没有成为水体**。可用的只有曲率/迁移势/重采样，
  且只能作用于 `Shaped.x/z`，端点/端口/JOIN 必须钉死。
- **MicroClimate**：「雨」只是大气湿度汇，没有地表降水通量；辐射是固定高斯带；
  没有土壤水、冻融、风蚀；周期边界与阻风掩膜不是地形绕流。只能借风平流温湿的机制思想，
  不能作为降水/土壤/风蚀的可行性依据。
- **Wegener v0.5.0**：Manning 是断面律，Budyko 是径流系数，Priority-Flood 是局部圈闭；
  三者都不等于全链质量守恒。其 Q 账有显式损失，但湖盆体积与地形沉积不守恒（尤其 0069 已移除守恒门禁）。
  另外，Wegener 自身是 `B → 水文 → 侵蚀` 的单向链，**不是「水文吃 P」**；这与 GeoGenesis 当前默认相反。
- **planet-simulation**：最新版仍依赖整图分位、连通域、BFS 与整图侵蚀；`outline` 路径只是绕过部分全局步骤，
  不是无限世界方案。其许可证已明确为非商业，商业项目只能读思想，不能复制/移植。

教训：**「有字段/有注释/有演示」不等于「该能力已实现且可用于生产」**。后续引用参考必须先追实际调用链。

---

## 九、维护纪律

1. 每实现一项，把 §五 对应条目的状态改为「★现行（commit / 参数文档 §）」，并回改 `参考/INDEX.md` 的效力。
2. 引用参考必须写文件 + 行号；不得把参考代码搬进 `src/`。
3. 与需求基线、`HYDROLOGY.md` 冲突时，以那两处为准并显式写明覆盖关系。
4. 缓存版本、参数值等易变数字以代码常量为准，本文不写死。

---

*建立 2026-12-11；方向经用户认可。2026-12-13 更新：W1~W3 已实施并随后处理阶段默认开
（见 §〇.0），本文持续迭代；参数与版本等易变值以代码常量为准。*
