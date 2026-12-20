# GeoGenesis 2026-12-21 交接：世界高度 / 性能配置 / 缓存 / 树预览 / 文档整理

> 交接人：ZCode（本会话）
> 交接日期：2026-12-21
> 接手方：三个月后的自己 / 另一个 AI agent；假设**不能**随时问原作者
> 语境有效期：已完全脱手，按本文件 + 仓库证据冷启动
> 工作区：`D:\Office software\Development Project\GeoGenesis-mod`
> 分支 / HEAD（`2026-12-21` 核实）：`redesign/terrain-v2` / `89c80f88`
> 工作区状态：约 108 个路径有改动；其中 `.openbitfun/` 8 个 tracked plan 为 staged deletion；**尚未提交、尚未推送**。

## 1. 背景与目标

- 用户反馈一系列配置面板与实机问题：世界高度无入口、树仍是原版、地表纹理未落地、缓存删不干净、CPU 占满、树页崩溃、文档分类混乱。
- 本轮目标：在现有生产链上补齐配置与视觉，不另造平行引擎；把性能/缓存/树预览统一到配置面板；修阻塞与崩溃；把文档按现行/历史/归档重新标注。
- 做成标准：编译与门禁 PASS；配置面板 15 页签分组；关键改动有文档落点；不删除用户数据；不动 `run/`。
- 明确不做：不改世界生成数值公式（除 `HeightProfile` 支持自定义纵向范围）、不新建方块/物品、不重写生产链、不改存档中已有世界的 profile。

## 2. 当前状态

| 模块 | 状态 | 说明 |
|---|---|---|
| 世界高度配置 | 已实现，未实机验证 | `seaLevel/minY/maxY` 为 `MORPH_ONLY`；新建世界经 `WorldProfileDatapack` 覆盖 `dimension_type` + world preset；`WorldPackApplier` 在「完成」时挂载。已有世界仍读存档 `height_profile`。 |
| 配置面板 | 代码完成，门禁 PASS；实机未复测 | 15 页签按 `模组内容 / 系统与预览` 分组；统一 `UiKit.card`；世界高度剖面移到下方固定区；气候页补群系分布两键。 |
| 性能配置 | 已实现 | `RUNTIME` 轴 4 键：`previewWorkers/hydroSolveThreads/processWorkers/previewChunksPerScan`；`ComputeBudget` 统一默认；预览线程改配置后点「应用」立即 resize。 |
| 缓存页 | 已实现，后台统计/清理 | 三张统计卡 + 三项清理；统计与磁盘删除走后台线程；`PreviewDisplay` 磁盘历史加载改为低优先级 daemon + 世代号防过期。 |
| 树预览 | 已实现，最新修复未实机复测 | 树木页内嵌 160×160 缩略图；共享固定纹理 `geogenesis:tree3d_inline`，不再释放后上传；场景缓存 + 软渲染优化。 |
| 树/地表实机接线 | 已实现，未实机目检 | 全群系自研树接管 + `SurfaceBlockClassifier` 实机落块 + `SurfaceTile.groundY/groundE` 回写 + 跨 tile `nearWater`。 |
| 性能阻塞 | 部分修复 | 去掉 `TerrainPool.shutdown()` 的 2s await；禁止侵蚀平滑 `commonPool`；`processWorkers` 默认降为最多 4。首次打开配置屏/点应用仍会同步构造 terrain（约 5s），未改。 |
| 文档整理 | 已落盘 | 补 R004 登记、状态行、死链、历史横幅；源码注释/lang 口径同步；`docs/CHANGELOG-DOCS.md` 有台账。 |
| 工程清理 | 已执行保守清理 | `.openbitfun/` 已归档到 `build/_oneoff-archive/openbitfun-20261220/`，8 个 tracked plan 已从 git 暂存移除；MDK `build/` 下 53 个缺失 tracked 证据已从 HEAD 恢复。 |
| Git 状态 | 未提交 | 约 108 改动 + 8 staged deletions；没有 commit/push。 |

- **半成品断点**：`GeoGenesisConfigScreen.rebuildPreview()` 仍在渲染线程同步创建 `CellGenerator`/`GeoGenesisTerrain`，日志曾观察到约 5s 阻塞；要做成完全非阻塞需后台构造 terrain 并显示加载状态。
- **已知坑**：`Minecraft.setScreen()` 会触发旧屏 `removed()`，纹理释放与旧屏渲染可能同帧交错，树缩略图因此改成共享固定纹理、不主动释放；不要再改回 per-panel 释放。
- **已知口径缺口**：游戏内只读页目前仍从全局配置构建 `paramPanel`，未实现“显式显示当前存档 profile”的只读视图。

## 3. 环境与依赖

| 项 | 版本 / 值 | 获取或安装方式 |
|---|---|---|
| 工作区 | `D:\Office software\Development Project\GeoGenesis-mod` | 主仓；不要用旧 worktree `...\.zcode\worktrees\022c\GeoGenesis-mod` |
| MDK | `D:\Office software\Development Project\GeoGenesis-mod\forge-1.20.1-47.4.10-mdk` | Gradle 工程根 |
| Java | 21（实测 `21.0.11+10-LTS`） | Eclipse Adoptium；Gradle 需要 Java 21 |
| Gradle | wrapper `gradlew.bat` | 仓库内 wrapper；离线启动用 `.\gradlew.bat runClient --offline` |
| Minecraft / Forge | `1.20.1` / `47.4.10` | Forge MDK |
| 关键配置 | `forge-1.20.1-47.4.10-mdk\run\config\geogenesis-common.toml` | 本地运行配置；**不删** |
| 用户数据 | `forge-1.20.1-47.4.10-mdk\run\config\geogenesis\`、`run\saves\`、`run\logs\`、`run\crash-reports\` | 用户明确要求全部保留 |
| 文档索引 | `docs/README.md`（人类总索引）、`docs/INDEX.md`（插件登记簿） | 新增文档必须登记 |
| 外部服务 / 账号 | 无 | 无 secrets 写入本文件 |

- 网络 / 环境限制：本会话用 `--offline` 启动过客户端；Gradle 依赖已本地缓存。
- 本机特有：`GRADLE_USER_HOME=D:\.gradle`；Java/Gradle 在 D 盘。
- 全局规则见 `C:\Users\qq274\.zcode\AGENTS.md` 与本仓 `AGENTS.md`：简体中文、先结论、不新建方块/物品、不造平行引擎、渲染图=生产路径。

## 4. 关键文件地图

| 路径 | 作用 | 改动时注意 |
|---|---|---|
| `AGENTS.md` | 项目稳定规则、架构速览、并发口径 | 只写稳定事实；会变的数字写“以代码为准” |
| `docs/README.md` / `docs/INDEX.md` | 全仓文档地图 / 插件登记簿 | 新增文档先登记；状态词表统一 |
| `docs/CHANGELOG-DOCS.md` | 文档变更台账 | 结构/状态变更必须留痕 |
| `docs/PROJECT-LAYOUT.md` | 目录快照 + 2026-12-20 审计补记 | 数字是快照，现值以当前盘点为准 |
| `docs/requirements/R004-surface-visual-vegetation.md` | 地表/树/配置面板/树预览主要记录 | 最近变更在 §8.13~§8.15 |
| `docs/requirements/terrain-v2-redesign.md` | R002 现状核对 | §〇 是 2026-12-17/18 代码核对，优先于历史段落 |
| `docs/reference/HYDROLOGY.md` | 水文历史基线 | `build/...` 证据路径部分已缺失，保留为历史索引 |
| `src/main/java/com/geogenesis/config/ConfigKeyCatalog.java` | 配置键轴/域/可见性唯一事实源 | `Axis.RUNTIME` 4 键；`PREVIEW_ONLY` 仅历史兼容 |
| `src/main/java/com/geogenesis/config/GeoGenesisConfig.java` | Forge 配置定义 | 世界高度 3 键为 `MORPH_ONLY`；性能 4 键为 `RUNTIME` |
| `src/main/java/com/geogenesis/worldgen/process/ComputeBudget.java` | 纯 Java 后台线程预算 | 默认公式写在这里；应用层通过 `PerformanceSettings` 注入配置 |
| `src/main/java/com/geogenesis/config/PerformanceSettings.java` | 配置 → 核心注入 | 同步性能键与世界高度键 |
| `src/main/java/com/geogenesis/worldgen/generator/WorldHeightSettings.java` | 纯 Java 世界纵向设置 | `minY/maxY` 按 16 对齐；生成 `HeightProfile.custom(...)` |
| `src/main/java/com/geogenesis/worldgen/terrain/HeightProfile.java` | 世界纵向 profile | `custom:` ID 可往返；已有世界从存档读取 |
| `src/main/java/com/geogenesis/client/WorldProfileDatapack.java` | 生成 `dimension_type` + world preset 数据包 | 新世界才应用 |
| `src/main/java/com/geogenesis/client/WorldPackApplier.java` | 把数据包挂到 CreateWorldScreen | 在 `doDone()` 调用 |
| `src/main/java/com/geogenesis/client/GeoGenesisConfigScreen.java` | 配置屏容器、应用/完成、面板映射 | `rebuildPreview()` 仍是同步阻塞点 |
| `src/main/java/com/geogenesis/config/PanelLayout.java` | 15 页签与 `Tab.Group` | 分组顺序/面板映射唯一事实源 |
| `src/main/java/com/geogenesis/client/preview/CachePanel.java` | 缓存统计/清理卡片 | 统计不得放渲染线程 |
| `src/main/java/com/geogenesis/client/preview/PreviewDisplay.java` | 游戏内预览、磁盘历史、缓存清理 | 清理走 `DISK_IO`；历史加载独立 daemon；独立 `TerrainPreview` 同步落盘是例外 |
| `src/main/java/com/geogenesis/client/preview/TreesPanel.java` | 树木页内嵌缩略图 | 共享固定纹理，不要恢复释放逻辑 |
| `src/main/java/com/geogenesis/client/preview/tree3d/SoftRenderer.java` | 3D 软渲染 | 禁用 `commonPool`；增量重心坐标 |
| `src/main/java/com/geogenesis/client/preview/tree3d/VoxelScene.java` | 体素场景 | 64-bit 坐标 key，避免 Pos 装箱 |
| `src/main/java/com/geogenesis/worldgen/erosion/ErosionEngine.java` | 侵蚀平滑 | 当前线程顺序执行，禁止再改回并行流 |

## 5. 操作 runbook

### 启动与编译

```bat
cd /d "D:\Office software\Development Project\GeoGenesis-mod\forge-1.20.1-47.4.10-mdk"
.\gradlew.bat compileJava compileDiagnosticsJava verifyBaseCore runConfigPanelCoverageProbe runNavRailLayoutProbe runConfigKeyGuardProbe --console=plain
```

预期输出：各任务 `BUILD SUCCESSFUL`；`verifyBaseCore` 打印 `BASE CORE PASS`；配置覆盖/导航/键守卫均 PASS。`2026-12-21` 实测全过。

### 启动客户端

```bat
cd /d "D:\Office software\Development Project\GeoGenesis-mod\forge-1.20.1-47.4.10-mdk"
.\gradlew.bat runClient --offline
```

预期：进入 MC；创建世界中配置 GeoGenesis → 自定义 → 配置屏；逐页点击不崩溃；树木页显示缩略图；缓存页统计从“统计中...”变为文件数/体积。

### 必做冒烟

1. 配置屏点「树木生成」：不应崩溃；缩略图可见；切换树种/阶段/随机与拖拽旋转可用。
2. 配置屏点「缓存」：不应卡死；统计后台刷新；三个清理按钮可用。
3. 配置屏调整世界底/海平面/世界顶 → 点「应用」看下方剖面；点「完成」返回创建世界，新世界应带自定义 `dimension_type`。
4. 性能页把 `previewWorkers` 改成 `2` → 点应用，日志应打印预览线程数变更（若实现未打印，以实际线程池为准）。
5. 实机新世界检查：树为自研树、地表为分类器输出、非旧版纹理。

### 常用状态检查

```bat
cd /d "D:\Office software\Development Project\GeoGenesis-mod"
git status --short | wc -l
git diff --name-only --diff-filter=D -- forge-1.20.1-47.4.10-mdk/build | wc -l
git ls-files .openbitfun
```

当前预期：约 108 改动；build 缺失 tracked 数 `0`；`.openbitfun` 无 tracked 输出。

### 常见故障

| 现象 | 原因 | 处理 |
|---|---|---|
| 点击树木页崩溃 `Image is not allocated` | 旧实现释放了 `NativeImage` 后仍上传 | 保持 `TreesPanel` 共享固定纹理；不要在关闭时释放 |
| 缓存页卡死 | 渲染线程遍历 `hydro_cache` | 统计/清理保持在后台；不要同步 `Files.walk` |
| CPU 占满 | 侵蚀平滑再次用 `commonPool` 或线程预算被调大 | 检查 `ErosionEngine` 与 `ComputeBudget`；性能页调低线程 |
| 世界高度改了没生效 | 改的是已有世界或只点了「应用」未点「完成」 | 仅新世界生效；应用后需点「完成」让 `WorldPackApplier` 挂数据包 |
| 配置面板打不开/页签错位 | `PanelLayout.Tab` 与 `panelFor` 不一致 | 检查 `GeoGenesisConfigScreen.panelFor()` 与 `runNavRailLayoutProbe` |
| `--offline` 报依赖缺失 | 本地缓存不全 | 去掉 `--offline` 联网拉取，或确认 `D:\.gradle` 缓存 |

## 6. 风险与回滚

- 不可逆操作：本轮没有 `git commit/push`；但 `.openbitfun` 的 8 个 tracked plan 已 `git rm --cached`（staged deletion），一旦提交就从版本库移除。本地目录已归档到 `build/_oneoff-archive/openbitfun-20261220/`，未物理删除。
- 数据影响面：`run/` 未动；`config/geogenesis/presets/`、`seeds.json`、`hydro_cache/`、`preview_cache/` 保留。MDK `build/` 53 个 tracked 证据已恢复。
- 回滚：
  - 撤销 `.openbitfun` 取消跟踪：`git restore --staged .openbitfun`；再从 `build/_oneoff-archive/openbitfun-20261220/` 移回（若需要）。
  - 恢复某个文档：`git restore --source=HEAD -- <path>`；但本轮多数改动是期望改动，勿整体 `git reset --hard`。
  - 若新世界高度数据包导致世界创建失败：回到创建世界界面，选默认 GeoGenesis 预设且不改高度；或删除 `height_profile` 字段回退 `legacy-320`。
- 禁止：不要 `git clean -fdx` 清理 `build/`、`run/`、`.mimosa/`；里面有证据/用户数据/工具状态。

## 7. 待办与决策点

| # | 事项 | 优先级 | 卡在谁身上 | 备注 |
|---|---|---|---|---|
| 1 | 是否提交当前 108 个改动 + 8 staged deletions | 高 | 用户 | 本轮没有 commit/push |
| 2 | 实机验证新世界高度 `dimension_type` 数据包 | 高 | 接手方 | `WorldPackApplier` 代码完成，未在 MC 里跑过新世界 |
| 3 | 实机验证树页缩略图与缓存页 | 高 | 接手方 | 编译/门禁过，最新纹理修复后未再跑 `runClient` |
| 4 | `rebuildPreview()` 改为后台构造 terrain | 中 | 接手方 | 当前仍约 5s 渲染线程阻塞 |
| 5 | 游戏内只读页显示当前存档 profile 而非全局配置 | 中 | 接手方 | 当前 `paramPanel` 从全局配置回读 |
| 6 | 历史 `build/...` 证据路径中未 tracked 的缺失文件 | 低 | 用户 | 已加历史说明；是否恢复/归档需用户决定 |
| 7 | `.openbitfun` staged deletion 是否提交 | 中 | 用户 | 用户批注“早过时了”；本地已归档 |

## 8. 未验证项

- 新建世界自定义 `HeightProfile` 的 `dimension_type` 数据包在 MC 实机是否完全生效（代码与 JSON 生成已验证，实机未跑）。
- 最新树缩略图共享纹理修复后，树木页在实机是否仍不崩溃（编译通过，未再跑客户端）。
- 缓存页后台统计/清理在实机大目录上的刷新体验（代码完成，未实机复测）。
- 全群系自研树与地表分类器在实机新世界/未生成区块的视觉效果（代码接线完成，未目检）。
- `previewWorkers` 改值后点应用是否立即重建线程池（代码有 resize 逻辑，实测日志口径未确认）。
