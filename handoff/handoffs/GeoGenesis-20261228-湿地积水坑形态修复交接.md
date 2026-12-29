---
编号: HANDOFF-20261228-WETLAND
状态: 交接快照（2026-12-28，含未提交改动）
建立: 2026-12-28
---

# GeoGenesis 2026-12-28 交接：沼泽积水坑形态修复（SCHEMA 241）+ 棕榈顶干修复

> 本文是换对话/上下文压缩用的冷启动快照；**当前事实以 `docs/`、代码与门禁为准**。
> 本文件中的 HEAD / 未提交文件 / 数字会随提交过期；接手前先跑 §5.1 状态检查。

## 1. 背景与目标

- 用户是提出需求的美术生，助手是负责设计与实现的乙方；用户不懂代码，技术取舍由乙方给出判断并执行，不要每步问（见 `AGENTS.md` §用户规则）。
- 本轮任务来自用户的沼泽反馈：沼泽水潭不能是“在地表换方块/包水膜”，必须像湖泊一样，由**地形洼地**形成**密集、大小深浅不一的积水坑**（C001 §四，用户 2026-12-27 原话）。
- 上一提交 `3fa12673` 已把旧 `applyWetlandWater` 水膜删除，换成“地形洼坑 + minimax 逃逸高程积水（WETLAND_POOLS，SCHEMA 240）”，但实机/正典图检查发现：坑里绝大多数是 **1~2 blocks 单格散点**，像蓝色噪点，不是自然坑塘。本轮目标就是修这个形态问题。
- 同时延续上一轮树木修复的要求：分枝必须是 1 格粗像素线、枝端/树顶不裸露原木、树底贴地；本轮在全量门禁中发现 `palm` 树生成 0 叶，作为阻塞项一并修复。
- **明确不做**：不改河网/湖泊/海岸基线几何，不改 `StratumField`/侵蚀/高度公式，不新增方块/物品，不新建平行水场/地形模拟器，不重算已生成的旧存档区块。
- 做成的标准：沼泽坑分布为“密集、大小深浅不一”的坑塘而非单格噪点；河/湖/海基线不漂移；岸墙探针无新增水墙；全量门禁 PASS；最后由用户实机看图认可。

## 2. 当前状态

| 模块 | 状态 | 说明 |
| --- | --- | --- |
| 沼泽洼坑尺度修正 | 已验证，**未提交** | `BaseWorldSampler.wetlandHollow` 改 20/10/5 wu（40/20/10 blocks）；沼泽内窗 411 分量→96、P50 2→10 blocks、1~2 格散点 240→0 |
| 积水过滤（种子洼深 + 最小面积） | 已验证，**未提交** | `ModelHydrologyProvider.ShoreFloodBuilder#buildWetlandPools` 加 `POOL_SEED_MIN_HOLLOW=0.5`、`POOL_MIN_AREA=4` |
| 正典图 A 候选 | 已重出，**待用户认可** | schema 241 候选 PNG `1ff7ce37…`：lake 199415（+15099 vs schema238）、river 47408 / sea 1822 不变；尚未替换基线 PNG |
| 棕榈顶干修复 | 已验证，**未提交** | `GrowthTreeLayout.trunk` 不再抽掉 `PALM` 顶端主干；修前 `runBiomeFormProbe` 红（palm leafBlocks=0），修后 PASS |
| 全量门禁 | PASS | `runFullGate` 39m34s / 60 tasks；`runTreeConnectivityProbe`、`runTree3DProbe` 另行 PASS |
| 文档同步 | 已改，**未提交** | `docs/reference/HYDROLOGY.md` §二·补4 + §标准图候选注；`docs/CHANGELOG-DOCS.md` 2026-12-28 行；`docs/requirements/R004-surface-visual-vegetation.md` §8.18 补丁；`runDocGuard` PASS |

### 2.1 当前 Git 状态（2026-12-28 建立时实测）

- 分支：`redesign/terrain-v2`
- HEAD：`64d630e2 docs: 同步湿地积水坑与树木修复口径（R004 §8.18 / C001 / AGENTS / CHANGELOG）`
- 远端：`origin/redesign/terrain-v2`；分支领先 `origin/redesign/terrain-v2` **45 commits**（未 push）
- 未提交文件（9 个，均为本轮代码/文档改动；另有本交接文档与附件、handoff/README.md 索引更新未提交）：
  - `docs/CHANGELOG-DOCS.md`
  - `docs/reference/HYDROLOGY.md`
  - `docs/requirements/R004-surface-visual-vegetation.md`
  - `forge-1.20.1-47.4.10-mdk/build.gradle`
  - `forge-1.20.1-47.4.10-mdk/src/diagnostics/java/com/geogenesis/worldgen/hydrology/WetlandPoolProbe.java`
  - `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/client/preview/PreviewCacheKeys.java`
  - `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/core/BaseWorldSampler.java`
  - `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/hydrology/model/ModelHydrologyProvider.java`
  - `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/surface/visual/GrowthTreeLayout.java`
- 最近相关提交（由新到旧）：
  - `64d630e2` 文档同步（R004 §8.18 / C001 / AGENTS / CHANGELOG）
  - `3fa12673` 湿地积水坑按地形洼坑蓄水 + 树形两修（SCHEMA 240）
  - `fb872c10` 标准图 A 形态基线 + 一键对拍脚本 + 实验路径探针清单
  - `1077644c` 河面岸顶约束消除河道 1 块直立干墙（SCHEMA 239）

### 2.2 本轮实际改了什么（可对照 diff）

1. 湿地洼坑尺度（`BaseWorldSampler.java`）
   - `poolBig/Mid/Small` 旧波长 `16/8/3 wu`（32/16/6 blocks）→ 新 `20/10/5 wu`（40/20/10 blocks）。
   - `wetlandHollow` 新幅度/阈值：`4.2*poolBowl(big,-0.10,0.32) + 2.4*poolBowl(mid,-0.25,0.30) + 1.5*poolBowl(small,-0.25,0.30)`；上限 8.1 blocks，再受“海平面 +1.5 blocks”room 截断。
   - 原因：3 wu 高频小坑天然尺度只有 1~2 blocks，在侵蚀微起伏上会产出大量单格水点；已写进 `wetlandHollow` javadoc。
2. 积水过滤（`ModelHydrologyProvider.java`）
   - 积水种子条件由 `poolH > 0` 改为 `poolH >= POOL_SEED_MIN_HOLLOW(0.5)`；浅洼边缘仍由盆地扩张一并纳入。
   - 组分安全取消新增 `qt < POOL_MIN_AREA(4)` ⇒ 整组分取消并进 `blockedKeys`（不施加 dry 洼深），清掉 1~3 格孤立水点。
   - **注意**：`qt < POOL_MIN_AREA` 必须放在组分 BFS 之后；我们曾误放在 BFS 之前（`qt=1`），结果全部池被取消，别重犯。
3. 缓存/身份：`PreviewCacheKeys.SCHEMA_VERSION` 240→241（javadoc 已补 241 说明）；`ModelPolicyIdentity` / `EXPERIMENT_KEYS` 已含 `geogenesis.wetlandPools`（上一提交已有）。开关 `-Dgeogenesis.wetlandPools=false` 仍为关闭臂（默认开）。
4. 诊断：`WetlandPoolProbe` 新增 `gradientStats`、`poolSizeHistogram`、`writeMap`（4× 块级 PNG）；`build.gradle` 新增 `runWetlandPoolProbe` 任务（此前 probe javadoc 写了命令但 task 不存在）。
5. 棕榈修复（`GrowthTreeLayout.java`）：`trunk` 的 `skipLast` 对 `PALM` 不再抽掉最后一格主干。根因：棕榈叶羽在 `topY` 一圈放射、顶芯叶在 `topY+1`；抽掉 `topY` 原木后叶环与主干只剩斜邻接（6 邻域不可达），`LeafDistances` 把整圈叶裁掉 → `palm leafBlocks=0`。

### 2.3 本轮验证证据摘要（实测，见附件）

- 沼泽内窗（seed `9139912035078620160`，中心 `(-300,850)`，192² blocks，region 内部）：
  - 旧 16/8/3 wu：全窗湖/坑 7151 格、431 分量、P50=2 blocks / P90=11 / max=5132、1~2 格散点 254；`wetland>=0.03` 内 411 分量 / P50=2 / 240 个 ≤2 格、均深 0.96 blocks。
  - 新 20/10/5 wu + 过滤：全窗 7221 格、95 分量、P50=11 / P90=62 / max=4959、1~2 格散点 0；分量直方图 3-5/6-15/16-31/32-63/64-255/>=256 = 17/45/13/11/8/1；`wetland>=0.03` 内 3193 湖格（13.8% of 23108）、96 分量 / P50=10 / P90=62；均深 1.03 blocks / max 4.74。总水面积基本持平，单格噪点清除。
- 岸墙：`runLakeShoreWallProbe` 默认四窗 **PASS**；沼泽内窗 湖 7221 格 / 河 1978 格 墙 `0/0`（`OK`）。原跨区沼泽窗（中心 `(-1048,-88)`，跨 region 边界 x=-1024）：湖 8808 格 墙 `0/0`；河 552 格 干墙 `3/4`，与关闭臂基线相同、非本轮引入（该窗历史上就不作门禁窗）。
- 侵蚀 SHA：`runErosionDeltaHashProbe` = `e6ee1b9fc8e27bec50fbdb657a30d78aea4ccb5d1e70a24615c2083f5c5f87b2`（与基线一致，未变）。
- 正典图 A（`runCanonicalViewProbe -Dhydro.viaProvider=true`，同一 seed/中心/配置，chunks=8190，耗时 12m53s）：
  - 新候选 PNG `1ff7ce37ce138b8e2ccece64b9cbc9f74a4a361928672c40b9ad364d55a1da26`（`build/hydro-reassessment/canonical-1798389219942/canonical.png`）
  - `lake=199415`（10.16%）vs 用户认可基线 schema 238 的 `184316`（+15099，dry 同步 −15099）；`river=47408`、`sea=1822` 逐数不变。
  - `tools/standard-view-check.py --png` 结果：`DIFF 与标准图不一致`，`diff pixels: 15099`，仅新增 lake（无 river/sea 变化）。`docs/reference/HYDROLOGY.md` §标准图已加候选注，**未改基线 PNG**。
- 门禁：
  - `runFullGate` PASS（`BUILD SUCCESSFUL in 39m 34s`，60 tasks）：`runWorldgenGate`、`runMcRuntimeGate`（`ALL CHECKS PASS`，lakeShore water=2040 exposed=0，chunks failed=0）、`runConfigEffectProbeAll`（`ALL PASS`）；缓存探针输出 `schema=241`。
  - `runBiomeFormProbe` PASS（含 palm 修复后复测）；`runTreeConnectivityProbe` PASS（`trees=384 isolatedBlocks=0 badLeafDistance=0`）；`runTree3DProbe` PASS；`runDocGuard` PASS（建立本交接前 `tracked_docs=23 ids=37 dead_links=0`，加本文后重新跑）。
- 实机：已启动 `runClient`（日志 `forge-1.20.1-47.4.10-mdk/build/runclient-wetland2.log`）；**新坑形态的用户实机看图尚未在本文建立前完成**。旧存档已生成区块不会重算，必须新世界或未探索区块。

### 2.4 半成品断点

- 没有写到一半的代码；改动均已编译并通过探针/全量门禁。
- 唯一未完成的是**用户实机验收与提交决定**；此外正典图候选尚未被用户选为新基线（基线仍是 schema 238 的 `275f2b4f…`）。

## 3. 环境与依赖

| 项 | 版本 / 值 | 获取或安装方式 |
| --- | --- | --- |
| 工作区（仓库根） | `D:\Office software\Development Project\GeoGenesis-mod` | Git 仓库；分支 `redesign/terrain-v2` |
| Gradle 子项目 | `D:\Office software\Development Project\GeoGenesis-mod\forge-1.20.1-47.4.10-mdk` | Gradle wrapper 在此目录（仓库根**没有** `gradlew`） |
| 运行时 | OpenJDK `21.0.11` Temurin / `21.0.11+10-LTS` | `D:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot`（错误日志路径与 `java -version` 实测一致）；必须是 Java 21 |
| 构建工具 | Gradle wrapper `gradlew.bat`（Windows）/ `gradlew`（Git Bash） | 在 `forge-1.20.1-47.4.10-mdk` 内执行；本机构建缓存已可用 |
| 关键配置文件 | `forge-1.20.1-47.4.10-mdk\run\config\geogenesis-common.toml`；建立本文时 SHA256 `e04136b9f0dd8962e7ab16aa452d83a91cff50a8fd9f88bdc458acf7a13d706e` | 探针/游戏默认读取；正典图口径要求不动该文件 |
| 存档 / 日志 | `forge-1.20.1-47.4.10-mdk\run\saves\`、`run\logs\latest.log`、`build\runclient-wetland2.log`（本次 `runClient` 重定向日志） | 游戏运行产物 |
| 环境变量 | 本轮无需额外环境变量/密钥 | 无 secrets；不使用外部账号/网络服务 |
| 网络限制 | 未验证离线依赖缓存是否足够；本机本轮无新增 Gradle 依赖，构建直接成功 | 如需联网，按本机 Gradle 默认配置处理 |

本机特有问题：

- Windows + Git Bash；命令行路径用双引号包住含空格的 `Office software` / `Development Project`。
- 控制台把部分中文输出成 `?`（GBK/UTF-8 混用）；**证据看日志文件内容，不要按控制台乱码判断**，脚本/文档都以 UTF-8 落盘。
- 根目录 `build/` 与 `forge-.../build/` 都存在；本轮所有 Gradle 产物在 `forge-.../build/`，但 `AGENTS.md` 里部分旧路径说法按仓库根写，实际执行以 `forge-...` 子目录为准。
- Git 提交中文信息：Windows 用 `git commit -F file.txt`（UTF-8 文件）；本轮未提交。

## 4. 关键文件地图

| 路径（相对仓库根） | 作用 | 改动时要注意 |
| --- | --- | --- |
| `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/core/BaseWorldSampler.java` | `wetlandHollow`：三档碗形洼坑、16wu 粗格湿地闸门、坡度闸门、海平面余量 | 改波长/阈值/幅度后必须升 `SCHEMA_VERSION`、重跑 `WetlandPoolProbe` 与正典图；别把 3wu 高频小坑带回来 |
| `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/hydrology/model/ModelHydrologyProvider.java` | `ShoreFloodBuilder#buildWetlandPools`（minimax Dijkstra、种子、盆地扩张、水安全取消）、`decideColumn` 的 pool/plain 发布 | `POOL_SEED_MIN_HOLLOW` / `POOL_MIN_AREA` 位置不能乱（面积检查必须在 BFS 后）；改池规则要查 `ShoreFloodTable.poolAt`/`blockedKeys` 与 `ColumnPlan.pool`/`plain(groundDrop)` |
| `.../worldgen/hydrology/model/ModelTerrainInput.java`、`ProcessModelTerrainInput.java` | 地形高度与水坑洼深分离：`processHeightAtBlock`/`pipelineHeightAtBlock` 不吃洼深；`wetlandHollowAtBlock` 单独提供洼深 | 若把洼深并入高度会改变河/湖/海基线，`deltaSha` 与正典图 river/sea 会漂；禁止 |
| `.../worldgen/terrain/CellGenerator.java`、`GeoGenesisTerrain.java`、`Cell.java`、`.../process/ProcessContext.java` | 生产列采样/侵蚀高度；旧的 `applyWetlandWater`/`writeWetlandSurface`/`Cell.wetlandWater` 已删 | `CellGenerator.erodedHeight`/`applyTileDelta` 同样不吃洼深（保持基线）；调试用 `wetlandHollowAtBlock` |
| `.../client/preview/PreviewCacheKeys.java` | `SCHEMA_VERSION = 241`（本轮 240→241）与历史变更注释 | 改地形/水文产出必须继续 bump；否则预览静默复用旧磁盘缓存 |
| `.../worldgen/hydrology/model/ModelPolicyIdentity.java` | 策略身份键含 `geogenesis.wetlandPools` | 增删开关必须同步这里与 `EXPERIMENT_KEYS` |
| `src/diagnostics/java/com/geogenesis/worldgen/hydrology/WetlandPoolProbe.java`、`build.gradle`（`runWetlandPoolProbe` task） | 沼泽窗统计（分布/gap/分量/坡度/面积直方图）+ 4× 块级 PNG 地图 | 探针只读生产 `getChunkCells`，不另算模拟；地图输出在 `build/wetland-probe/` |
| `.../worldgen/surface/visual/GrowthTreeLayout.java` | 8 向像素线分枝、沿枝叶簇、末端小叶梢、顶冠封顶、树底（与 `GeoGenesisGenerator` 配合）；本轮修棕榈顶干 `skipLast` | 改 `trunk` 顶格小心 `PALM`：棕榈需要保留 `topY` 顶干，否则 `LeafDistances` 整圈裁叶；改树的产出也会影响 `runBiomeFormProbe`/Tree 探针 |
| `.../worldgen/surface/visual/CrownShapes.java`、`TreeFormRegistry.java`、`BiomeFormResolver.java` | 叶团半格中心、群系/气候树态与 `palm` 注册形态 | `palm` 形态参数 `CrownKind.PALM`、高度 10..17、冠幅 4.8 |
| `.../worldgen/generator/GeoGenesisGenerator.java` | `placeCustomTrees` 树底穿透可替换覆盖物取实心地表 | 树底修复在上一提交；旧存档已生成区块不更新 |
| `docs/reference/HYDROLOGY.md` §二·补4、§标准图 | 湿地唯一事实来源：三段实现、参数、取消规则、实测、标准图候选口径 | 下一位接手先读本节；改参数后同步本节与 CHANGELOG |
| `docs/requirements/R004-surface-visual-vegetation.md` §8.18 | 树木 2026-12-27/28 修改与验证记录（含棕榈补丁） | 上轮树形要求（8 向像素线/末端封叶/顶冠半格中心/树底）均在此 |
| `docs/C001-用户需求与设计口径总表.md` | 用户口径总表（沼泽按地形洼地蓄水、枝条像素线、末端封顶、树底贴地等） | 与旧文档冲突以 C001 为准 |
| `AGENTS.md` | 项目规则/铁律/命令/文档地图 | 开关四条铁律、探针非零退出、`runDocGuard`、回归门禁口径 |
| `tools/doc-guard.py` | 文档黑户/死链/编号守卫 | 增改文档后必跑 `python -I tools/doc-guard.py` |
| `handoff/README.md` | handoff 目录索引，规定「本目录只放 README，其余放子目录」 | 新增交接文档要登记到「最近一次」及其它表 |
| `handoff/attachments/wetland-pools-20261228/` | 本次证据附件（见 §5.4） | 冻结证据，不要覆盖；新的验证追加新目录 |

## 5. 操作 runbook

### 5.1 接手状态检查

```bash
cd "D:/Office software/Development Project/GeoGenesis-mod"
git status --short --branch
git log --oneline -6
python -I tools/doc-guard.py
```

预期（2026-12-28 建立时）：分支 `redesign/terrain-v2`，9 个 M 文件（见 §2.1），`origin/... [ahead 45]`，`DOC GUARD PASS`。不要假定数字永远不变，以实际输出为准。

### 5.2 编译与关键探针（全部在 Gradle 子项目目录执行）

```bash
cd "D:/Office software/Development Project/GeoGenesis-mod/forge-1.20.1-47.4.10-mdk"
./gradlew compileJava compileDiagnosticsJava
./gradlew runWetlandPoolProbe -PprobeArgs="9139912035078620160,-300,850,192"
./gradlew runWetlandPoolProbe -PprobeArgs="9139912035078620160,-300,850,192,hollow"
./gradlew runLakeShoreWallProbe
./gradlew runLakeShoreWallProbe -PprobeArgs="9139912035078620160,-300,850,192,swamp-int"
./gradlew runErosionDeltaHashProbe
./gradlew runBiomeFormProbe
./gradlew runTreeConnectivityProbe
./gradlew runTree3DProbe
```

预期输出（实测值，细节见附件）：

- `runWetlandPoolProbe` 沼泽内窗：`湖/坑 全窗` 约 7221 格 / 95 分量 / P50=11 blocks；`湖/坑 wetland>=0.03` 约 3193 格 / 96 分量 / P50=10；面积直方图 1/2=0、3-5=17、6-15=45、16-31=13、32-63=11、64-255=8、>=256=1；输出 `build/wetland-probe/map--396_754-192.png`。控制台中文乱码只看数字。
- `runLakeShoreWallProbe` 默认四窗：结尾 `PASS LakeShoreWallProbe`（stdA-riv 湖 85 格 / 河 3725 格；若窗口配置变了以实际输出判）。
- 沼泽内窗：`OK ... center=(-300,850) size=192 ... 湖 7221 格 墙 0/0，河 1978 格 墙 0/0`。
- `runErosionDeltaHashProbe`：`deltaSha=e6ee1b9fc8e27bec50fbdb657a30d78aea4ccb5d1e70a24615c2083f5c5f87b2`。
- `runBiomeFormProbe`：`BIOME FORM PASS`；`runTreeConnectivityProbe`：`trees=384 isolatedBlocks=0 badLeafDistance=0` / `TREE CONNECTIVITY PASS`；`runTree3DProbe`：`TREE 3D PASS`。

注意：`runLakeShoreWallProbe -PprobeArgs="9139912035078620160,-1048,-88,192,swamp"`（原跨区沼泽窗）**会以失败退出**：河 552 格干墙 `3/4` 与关闭臂基线相同，非本轮引入；不要把它当回归判据。回归判据用默认四窗 + `swamp-int`。

### 5.3 正典图与全量门禁

```bash
cd "D:/Office software/Development Project/GeoGenesis-mod/forge-1.20.1-47.4.10-mdk"
./gradlew runCanonicalViewProbe -Dhydro.viaProvider=true
python -I ../tools/standard-view-check.py --png build/hydro-reassessment/canonical-<timestamp>/canonical.png
./gradlew runFullGate
```

- `runCanonicalViewProbe` 本机本次耗时 `12m53s`（chunks=8190），输出目录 `build/hydro-reassessment/canonical-<epochMillis>/`；新候选应为 `lake=199415 / river=47408 / sea=1822`，PNG SHA `1ff7ce37…`。如果机器负载不同，耗时可能变化；不要中途误杀。
- `standard-view-check.py --png` 当前对比基线 schema238 会打印 `DIFF`、`diff pixels 15099 {'lake->dry':15099}`；这是预期（新池格）。若要重新生成参考，按 `docs/reference/HYDROLOGY.md` 的「现行标准图」口径。
- `runFullGate` = `runWorldgenGate` + `runMcRuntimeGate` + `runConfigEffectProbeAll`；本次 `39m34s / 60 tasks`，成功标志是日志出现 `BUILD SUCCESSFUL`，`runMcRuntimeGate` 日志中含 `RUNTIME GATE PASS` / `ALL CHECKS PASS`。建议后台运行并看日志。

**申请提交前**：`git diff --check`、`python -I tools/doc-guard.py`、`git status --short` 全检查；Windows 提交信息用 UTF-8 文件 + `git commit -F <file>`。本轮 9 个文件当前未提交，是否拆成两个提交（湿地 + 棕榈）由用户/接手方决定。

### 5.4 证据附件

- `../attachments/wetland-pools-20261228/runFullGate-pass-20261228.log`：本轮全量门禁完整日志（含三子门禁与 `BUILD SUCCESSFUL in 39m 34s`）。
- `../attachments/wetland-pools-20261228/lake-shore-wall-default-20261228.log`：默认四窗岸墙 PASS 日志。
- `../attachments/wetland-pools-20261228/erosion-and-wall-probes-20261228.log`：侵蚀 SHA + 沼泽两窗（含原跨区窗基线 3/4 干墙、内窗 OK 的原始日志）。
- `../attachments/wetland-pools-20261228/tree-postpalm.log`：棕榈修复后 `TreeConnectivity`/`Tree3D` PASS 日志。
- `../attachments/wetland-pools-20261228/wetland-pool-probe-20261228.log`：新形态沼泽窗统计日志（控制台中文有 `?` 乱码，数字可读）。
- `../attachments/wetland-pools-20261228/canonical-schema241.png` / `canonical-schema241-metrics.txt`：schema241 正典候选图与指标。
- `../attachments/wetland-pools-20261228/wetland-map-interior-192.png`：新形态沼泽内窗 4× 块级图（灰=地、蓝=湖/坑、青=河）。

### 5.5 启动游戏 / 常见故障

- 启动客户端：

```bash
cd "D:/Office software/Development Project/GeoGenesis-mod/forge-1.20.1-47.4.10-mdk"
./gradlew runClient
```

在会话中建议后台重定向日志（如 `> build/runclient-wetland2.log 2>&1`）；游戏窗口打开后仍可用终端做别的任务。看沼泽必须**新世界或未探索区块**。

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 找不到 `gradlew` | 在仓库根执行 | `cd forge-1.20.1-47.4.10-mdk` 后再跑 |
| 日志报 Java 版本不对 | 用了非 Java 21 | 确认 `java -version` 为 21.0.11 Temurin，遵循本机 JDK 安装 |
| 预览中沼泽还是旧样子 | 预览磁盘缓存仍复用旧 schema | 确认 `PreviewCacheKeys.SCHEMA_VERSION=241`；清预览缓存或看新世界；重出正典图 |
| `runBiomeFormProbe` 报 `palm ... leafBlocks=0` | 棕榈顶干被 `skipLast` 抽掉，叶环斜接不可达 | `trunk` 对 `PALM` 保留顶格（本轮已修）；重跑 probe |
| 沼泽水池全部消失成一片 | `POOL_MIN_AREA` 检查误放在 BFS 前（`qt=1`） | 放到 BFS 后；重跑 probe |
| 沼泽内窗出现大量 1~2 格散点 | 3wu 高频小坑或种子阈值过低 | 保持 20/10/5 wu 与 `POOL_SEED_MIN_HOLLOW=0.5`/`POOL_MIN_AREA=4`；看 `WetlandPoolProbe` 直方图 |
| `runFullGate` 看起来“完成”但实际失败 | 外层 shell 重定向后用 `echo EXIT=$?`/`tail` 会掩盖 Gradle 非零退出 | 必须打开日志查 `BUILD SUCCESSFUL` / `BUILD FAILED`；关键探针自身失败会 `System.exit(1)` |
| 控制台中文变 `?` | Windows 终端编码与日志编码差异 | 不以控制台显示为准；读 UTF-8 日志文件 / 用 `python -I` 处理 |
| 旧世界看不到改变 | MC 已生成 chunk 存档，不会重算 | 新建世界或去未探索区块；不要修改旧存档来“修”它 |

## 6. 风险、坑与回滚

- **不可逆/高影响操作**：不要覆盖 `handoff/attachments/baseline-schema238-A.png` 或把 schema241 候选擅自当基线；不要 `git reset --hard` 丢弃 9 个未提交文件；不要改 `run/saves/` 已有世界（尤其用户玩过的存档）。
- **数据影响面**：`BaseWorldSampler.wetlandHollow` 改的是所有新生成世界的湿地微地形与池水分布；`PreviewCacheKeys` 升到 241 后旧预览缓存失效。河网/湖面/海/侵蚀产出仍逐位不变（`deltaSha=e6ee1b9f…`，river 47408/sea 1822），这是本批红线。
- **回滚步骤**：
  - 想只撤本轮改动（当前未提交）：先备份 `git diff > /tmp/wetland-241.patch`，再按需 `git checkout -- <路径>` 恢复单个文件；或全部恢复 9 个路径（会连带撤销文档同步与棕榈修复，先与用户确认）。本交接建立的附件与文档不受影响。
  - 若只回退某个实验值：改回 `BaseWorldSampler` 的 16/8/3 参数与移除 `POOL_SEED_MIN_HOLLOW`/`POOL_MIN_AREA`；但会恢复单格噪点并需再次全量门禁。
  - 上一可用提交是 `64d630e2`（代码+文档已提交）；基线标准图 schema238 PNG `275f2b4f…` 仍保留。
- 踩过的坑（必须记住）：
  1. **不要把洼深并入 `processHeightAtBlock`/`pipelineHeightAtBlock`/`erodedHeight`**：上一提交刻意分离；一旦并入，河/湖/海基线和 `deltaSha` 全漂。
  2. **`POOL_MIN_AREA` 在 BFS 后检查**，否则所有池被取消（实测过全窗只剩 1 个既有湖，862 池格变成单分量）。
  3. **`PALM` 保留 `topY` 主干**：`skipLast` 会影响所有非 CONE/COLUMN 冠形；棕榈叶环靠 `topY` 水平邻接主干，靠 `topY+1` 顶芯封顶。
  4. 既有偏低层水位的安全取消/粗格邻接取消、跨 region 边界整组分取消都不能随意删；默认四窗 + 内窗都有墙判据。
  5. 原跨区沼泽窗河干墙 3/4 是既有基线现象，不要当本轮回归；但若看到 **湖墙** 或新窗口新增墙必须查。
  6. `AGENTS.md` 说工作区=仓库根，但 Gradle wrapper 实际在 `forge-1.20.1-47.4.10-mdk/`；`build/` 产物也分两处，交接附件以 `handoff/attachments/` 所在为准。
  7. 不要用你看不到内容的 `.mimosa` 等隐藏目录判断文件是否存在；git 状态/显式路径更可靠。
  8. 不要绕过 `tools/doc-guard.py` 或 `runConfigKeyGuardProbe`；新增文档/配置键都有守卫。
- **性能**：`runFullGate` ~40 分钟，`runCanonicalViewProbe` 本机 12m53s；不要同时开多个 Gradle 构建，以免 CPU 争用/日志混淆。`runWetlandPoolProbe` 单窗约 1~2 分钟（region solve 为主）。

## 7. 待办与决策点

| # | 事项 | 优先级 | 卡在谁身上 | 备注 |
| --- | --- | --- | --- | --- |
| 1 | 用户实机查看新沼泽水坑（新建世界/未探索区块），确认形态是否满意 | P0 | 用户 | 代码与门禁已 PASS；不改变旧存档 chunk；不满意则调 `wetlandHollow` 尺度/幅度与过滤下限，再重跑探针/门禁 |
| 2 | 决定是否提交本轮 9 个未提交文件（建议一条 `feat(wetland): ...（SCHEMA 241）；修棕榈顶干`，或拆湿地/棕榈两个提交） | P0 | 用户 | 未获用户指示前不要 commit；提交前 `git diff --check` + `runDocGuard` |
| 3 | 决定是否把 schema241 候选正典图 `1ff7ce37…`（lake 199415 / river 47408 / sea 1822）立为新标准基线 | P1 | 用户 | 当前基线仍是 schema238 PNG `275f2b4f…`；用户认可后更新 `docs/reference/HYDROLOGY.md`/附件基线元数据并重跑对拍 |
| 4 | 可选：为沼泽窗补一条 `McRuntimeGate` 额外窗口做真实服务器方块级水柱/岸墙读回 | P2 | 接手方/用户 | 现有 `McRuntimeGate` 窗口在 seed42，未覆盖本沼泽中心；本次只用 `getChunkCells` + `LakeShoreWallProbe` + canonical provider 验证 |
| 5 | 可选：原跨区沼泽窗河干墙 `3/4`（基线既有）是否另开任务治理 | P3 | 用户/接手方 | 非本轮引入；`docs/reference/HYDROLOGY.md` §二·补4 已记录 |
| 6 | 若用户后续要求改旧世界 | — | 用户 | 已生成区块不会自动更新；需新世界/未探索区块，不做存档迁移（未在本轮范围） |

## 8. 未验证项

- **新沼泽水坑的实机主观效果未验收**：用户只看到了 schema240 的散点问题；本轮已出块级地图与正典图候选，并启动过 `runClient`，但本文建立前没有用户确认新形态“好看/符合预期”。
- **新湿地池的 MC 真实落块读回未单测**：`runMcRuntimeGate` 的固定窗口（seed 42 等）不在本次沼泽中心，且其 extra lakeShore 窗口也不是湿地池；目前通过的是 `getChunkCells` 生产 Cell + `LakeShoreWallProbe` + 正典图 provider 统计。若需要绝对把握，按待办 #4 加窗口再跑 runtime gate。
- **原跨区沼泽窗最终参数下的完整形态统计未重跑**：本轮只验证其岸墙（湖 0/0、河干墙 3/4 基线），未重跑该窗 `WetlandPoolProbe` 的面积/深度分布；内窗分布已充分实测。
- **离线/低网环境复现未验证**：本机构建使用已有 Gradle 缓存/环境；全新机器是否需联网下载依赖未测试。
- **性能耗时波动未归因**：本轮 canonical 12m53s、fullgate 39m34s 是本机本次实测；与历史 7m15s/28m53s 的差异可能来自机器负载或其他任务并行，未做专门性能对比。
