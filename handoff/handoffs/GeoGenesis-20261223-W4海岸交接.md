---
编号: HANDOFF-20261223-W4
状态: 🕘 交接快照（2026-12-23）
建立: 2026-12-23
---

# GeoGenesis 2026-12-23 交接：结构/群系收尾、文档治理、W4 海岸方案

> 本文是换对话/上下文压缩用的冷启动快照；**当前事实仍以 `C001`、`docs/`、代码与门禁为准**。
> 本文件的 HEAD/数字会过期，接手前先跑 §5 状态检查。

## 1. 当前分支与提交

- 分支：`redesign/terrain-v2`
- HEAD：`7644a325 feat(coastal): W4b/W4c 海岸驱动接入水蚀与风蚀`
- 远端：`origin/redesign/terrain-v2` 已同步（本文建立时工作区干净）
- 最近相关提交（由新到旧）：
  - `7644a325` W4b/W4c 水蚀+风蚀接入（`-Dgeogenesis.coastalProcess=false` A/B 关闭臂）
  - `944f6ee0` W4a 只读海岸驱动 + `CoastalDriverProbe`（纳入门禁）
  - `4a8632e5` R009 方案稿
  - `ce769b4e` 按用户裁定废弃 R005 q=0.9 侵蚀留样优化
  - `44ae302f` 文档维护闭环与 `runDocGuard`
  - `82d2546d` 文档维护与技能归类统一入口
  - `9ba431da` C001-APPENDIX 用户原话全录
  - `919cfb4e` C001 反复口径整理
  - `717a4c0d` 海滩群系可达性
  - `47e19a2c` 湿地多尺度斑块化
  - `1b545f89` 湿地群系可达性与浅水水面

## 2. 本轮已完成并验证

### 2.1 结构与群系

- R008 P3 地表单体结构：`LAND_SURFACE` 门控 + footprint 均值整平；沙漠神殿/丛林神庙/林
  地府邸/雪屋实机 `terrainTop relief=0`，沼泽小屋 4 根 oak_log 立柱落地。
- 湿地群系：`Cell.wetland`（B 场，域扭曲 + 两级噪声）→ `swamp`/`mangrove_swamp`；
  完整管线 `applyWetlandWater` 1~2 格浅水，`writeWetlandSurface` 同步 `SurfaceTile`；
  实机 ±64 格 water=8261、lily_pad=323、seagrass=839、sugar_cane=15。
- 海滩群系：`BiomeClassifier.beachVariant` 用 `PLAIN + e∈(0,0.03] + 温度` 重映射，
  `surfaceOf` 补 `BEACH→SAND`；审计 `buried_treasures` 已命中。
- 最近一次有效全量门禁：`runWorldgenGate` PASS（31 任务；R005 移除后为 8m15s）。
- 注意：`PreviewCacheKeys.SCHEMA_VERSION` 已到 `225`；改地形/群系产出必须继续 bump。

### 2.2 用户裁定（不可违反）

- **q=0.9 侵蚀留样优化不值得使用**：已删 `SpawnPolicy`/`SpawnPolicies`/
  `SpawnKeepAbProbe`/`spawnKeepC`/`spawnRegolithKeep`/`runSpawnKeepAbProbe`；
  生产始终全量保留。
- **海岸不能独立计算**：用户 2026-12-23 原话「不要独立计算，就像现实地形是在一个风侵蚀、
  水侵蚀等复杂多重环境下作用的」。已写入 C001 §零与 R009 方案。
- 其他长期口径：现象是输出不是子系统；不另造轮子；渲染图=实机；不新增方块/物品；
  调试不污染视觉；专业取舍由我决定并执行，不要每步问。

### 2.3 文档治理

- `docs/C001-用户需求与设计口径总表.md`：§零速查（含多重过程、q=0.9 裁定）+ 主题表。
- `docs/C001-APPENDIX-用户原话全录.md`：168 条用户原话/批注，按来源文件+行号。
- `docs/guides/DOC-MAINTENANCE.md`（D033）：维护统一入口、技能归类、分类决策树。
- `docs/INDEX.md`：D001–D036；`tools/doc-guard.py` + `gradlew runDocGuard` 守黑户/死链/
  编号/C001+APPENDIX/旧清单作废标注。当前 `DOC GUARD PASS`（36 ids / 0 dead links）。

## 3. W4 海岸过程（W4a–W4c 已落地，W4d 图已出，待用户看图裁定）

- 方案：[`docs/requirements/R009-coastal-process.md`](../../docs/requirements/R009-coastal-process.md)
- 核心：**不建独立海岸模块/类型检测器/目标形状**；只在现有
  `SurfaceTile`/`ErosionEngine`/`WindErosion`/水文/沉积/材料管线增加只读连续驱动
  `waveEnergy`/`shoreWetness`，海岸形态作为多过程输出现象。
- 已落地：
  - W4a：`CoastalDrivers`（局部开敞度 16 方向×4 半径 6..36wu × 风速；近海程度×6 格高度带），
    `SurfaceTile.waveEnergy/shoreWetness`，`CoastalDriverProbe` 纳入 `runWorldgenGate`。
  - W4b：世界对齐 8wu B 格点 SeaField；`marineGrid = wave×wet`；
    `ErosionEngine.setMarineEnergy` 在侵蚀侧乘 `1+1.5×marine`。
  - W4c：`WindErosion` 湿岸阻尼并入 `shoreWetness`；`SurfaceHalo.Column` 扩字段；
    146² post-delta 湿润网格。
  - 开关 `-Dgeogenesis.coastalProcess=false`（默认开）；`|coastal=` identity；
    `SCHEMA_VERSION 226`。
  - 验证：`runWorldgenGate` PASS(7m58s)、`verifyBaseCore` PASS、账本关/开 PASS；
    deltaSha 关=`5c5cad41…` / 开=`05636248…`。
- W4d A/B 图：artifact `http://127.0.0.1:3425/a/w4sssblhmw7phuk5465fskhoo4/`
  （四窗口三联图 + 统计）；本地输出 `build/coastal-process/ab-w*on-w*off.png`。
- 下一步：等用户看图裁定响应强度（`MARINE_GAIN=1.5`、湿岸阻尼、海岸带宽度），
  必要时调参；之后按 R009 §6 校准 `beachVariant` 阈值并做实机验证。

## 4. 参考项目研究（用户 2026-12-23 指定，已完成）

> 「再研究一下参考项目 [SoilMachine](../../参考/survey/SoilMachine/)
> [geotransport-main](../../参考/hydrology/geotransport-main/)，毕竟我很多侵蚀等机制是从这些
> 得来的，这些也是同作者的后续更完善的作品。」

结论已写入 [`docs/requirements/R009-coastal-process.md`](../../docs/requirements/R009-coastal-process.md) §4.1–§4.3：

1. **SoilMachine**：水/风粒子共用同一 RLE 土层 map、侵蚀链、风沙接触/飞行沉降；
   与本项目 `SurfaceTile` + `GrainTracker` + `ErosionEngine`/`WindErosion` 同构。
   可借“侵蚀链/守恒/同图”思想；不搬有限 256² 网格、完整多层孔隙水与 GUI 主循环。
2. **geotransport**：随机线性输运估计（source/flow/decay/flux），沿流线积分；
   README 明确不解决洼地。**不替换**现有液滴引擎/CUDA 全局 tensor；
   只借“源项 + 现有流场 + 衰减/沉降 + 归一记账”的思想。
3. **对 W4 的约束**：不新增第二套粒子/水位/材料权威；waveEnergy/shoreWetness 只作
   现有过程的只读输入；材料只走现有 `GrainTracker`；所有变化进同一 delta/账本。

## 5. 接手自检

```bash
git status --short --branch
git log --oneline -5
python -I tools/doc-guard.py
gradlew runWorldgenGate        # 约 8 分钟；最近一次 PASS
```

若 `runDocGuard` 报黑户/死链，先按 `docs/guides/DOC-MAINTENANCE.md` 修，不要绕过。
