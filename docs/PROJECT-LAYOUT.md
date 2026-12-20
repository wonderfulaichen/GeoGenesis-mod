# 项目完整目录地图（2026-12-11 清理后；原普查 2026-11-22）

> **2026-12-20 审计补记**：本文数字是 2026-11-22 当时快照，现值以当前 `find`/`docs/README.md` 为准。
> 已发现 MDK `build/` 下 53 个已跟踪证据文件在主工作树缺失、`run/` 文件数增长、`.mimosa/hook-state` 重新增长；
> 这些属于需用户单独确认的恢复/归档项，本轮整理不执行任何恢复、移动或删除。


> 本文回答一个具体问题：**项目文件夹里的文件到底都是什么？**
> 2026-11-22 首次全盘普查（189,059 文件）；**2026-12-11 执行 A+B 清理**：
> 删除 356 项（2026-11-09 及更早的构建实验目录、`v2-preview` 旧候选、
> `.mimosa/hook-state` 缓存、`preview_cache/*.tmp`、`_extracted_edits`），
> 释放 **26.34 GB**，总量降到 **71,469 文件 / 7.66 GB**（不含 `.git`；89 个旧测试存档归档经确认后已删除，释放 2.6GB）。
> 删除明细见 `build/_oneoff-archive/deleted-20261211.txt`。
>
> 统计口径：`find` 排除 `.git`，数字是当时快照，**会随开发漂移**。

## 一、总量分布（2026-12-11 清理后）

| 顶层 | 文件数 | 大小 | 性质 | 进 git |
|---|---:|---:|---|---|
| 根 `build/` | 11,983 | 2.4 GB | 保留：`_oneoff-archive` + V2 输出 + 少量被文档引用的实验目录 | ❌ 忽略 |
| `forge-1.20.1-47.4.10-mdk/` | 37,519 | 3.58 GB | 模组源码 + Gradle/MC 环境（build 3.2G + run 0.24G；test 存档已归档） | 部分 |
| `参考/` | 8,484 | 514 MB | 参考项目源码/调研，已分类为 terrain/hydrology/preview/survey/archive/analysis | ❌ 忽略 |
| `handoff/` | 2,162 | 976 MB | 交接快照 + 1,524 附件（证据，已入 git） | ✅ 大部分 |
| `audit/` | 283 | 37.5 MB | 审计台账 + 冻结附件 | ✅ 全 |
| `_shots/` | 89 | 47 MB | 历史对照截图（证据，非规格） | ❌ 忽略 |
| `logs/` | 56 | 7.4 MB | 运行日志压缩包 | ❌ 忽略 |
| `_archive/` | 177 | 4.2 MB | 已删代码/过期文档归档 | ✅ 全 |
| `backups/` | 42 | 2.7 MB | 3 个清理前代码快照 | ❌ 忽略 |
| `docs/` | 77 | 2.5 MB | 官方文档区（含 `_local-legacy/` 63 份本地笔记） | 部分 |
| `.codebuddy/` | 152 | 1.9 MB | CodeBuddy 代理记忆/计划 | ❌ 忽略 |
| ~~`.openbitfun/`~~ | 已归档 | 1.1 MB | 2026-12-20 归档至 `build/_oneoff-archive/openbitfun-20261220/` | ❌ 已归档，非规格 |
| `tools/` | 45 | 0.5 MB | 离线渲染/校验脚本 | ✅ 脚本 |
| `.mimosa/` | 324 | 1.7 MB | 扫描报告/台账（`hook-state` 缓存已清） | ❌ 忽略 |
| `.prism/` / `.zcode/` / 零散 | <25 | 0.1 MB | 工具 ADR/会话计划/IDE | ❌ 忽略 |

> 已清理：`_extracted_edits/`（19 个编辑残留）、`.mimosa/hook-state`（83,565 缓存文件）、
> 2026-11-09 及更早的 294 个构建实验目录、`mdk/build/v2-preview`（5.9GB）。

## 二、逐目录说明

### 1. 源码与配置（真正的项目主体）

`forge-1.20.1-47.4.10-mdk/`（54,189 文件）：
- `src/main/`（636）：生产代码——worldgen 核心/生成/气候/水文/客户端预览
- `src/diagnostics/`（862）：诊断探针（`*Probe`/`*Check`，独立 main，不进 jar）
- `src/acceptance/`（3）、`src/test/`（空）、`src/generated/`（空）、`src/isolatedBiomeKey/`（空）
- `build.gradle` / `settings.gradle` / `gradle.properties` / `gradlew*`：Gradle 构建入口
- `tools/`（53 个 `.py`/`.ps1`）：离线渲染、A/B 对照、校验脚本
- `CHANGELOG.md` / `CREDITS.txt` / `LICENSE.txt` / `README.txt` / `changelog.txt`：MDK 自带，保留
- `build/`（348 个子目录 + 539 个直接文件）：Gradle 编译/探针输出，**临时产物**
- `logs/`、`run/`（config/saves/screenshots/crash-reports 等）：本地运行数据，**临时**
- `terrain-dumps/`：诊断 dump，**临时**
- 根目录临时输出：`build-process-*.log`（5）、`prof.txt`、`r3.txt`、`run.txt`、
  `run_client_{out,err}.txt`、`geogenesis-wgp.txt`、`geogenesis-width-count.txt`（6.5MB）
  ——其中 `geogenesis-wgp.txt`/width-count 有文档引用，其余零引用（见 docs/README C 表）

### 2. 文档与证据（受版本保护）

- 根目录 6 份 md：`README` / `AGENTS` / `HYDROLOGY` / `ARCHITECTURE`（⚠ 失效横幅）/
  `HYDRO-REFERENCE-RESEARCH` / `THIRD-PARTY-NOTICES`
- `docs/`（71）：官方区 7（宪章/四类 INDEX/ADR/台账）+ `_local-legacy/` 64（本地笔记）
- `audit/`（280）：33 md + 245 冻结附件（SHA 映射、R0/ridge 证据包）
- `handoff/`（2,161）：55 md + 1,524 追踪附件（实验图片/场数据/log，逐份状态见其 README）
- `_archive/`（174）：12 个子目录——已删代码（探针 68 Java / 脚本 48 Python / 旧 tile 管线 26 Java）、
  水文历史、过期主文档；**只读，不能当现状**

### 3. 历史实验输出（仓库根 `build/`，67,500 文件）

71 个子目录，全是 2026-11-04~11-07 的离线实验产物。按主题：
- **湖泊/水系**：`lake-option-a/b`、`lake-morphology-128/pins`、`lake-full-audit`、
  `lake-inlet-physics`、`lake-interface-decoupled`、`lake-receiving-candidate`、
  `hydro-retention`、`hydro-stage`、`water-cache-readonly`、`shallow-water-readonly`
- **性能/缓存**：`fp-run1/2`、`fp-test/2/3`、`cache-runtime-ab`、`basecache-*`、`slow-*`、`startup-evidence`
- **R 系列/r 阶段**：`r1`、`r2`、`r2b`、`r3`、`r3b`、`r4`、`r4b`
- **realgame/UNLOCK**：`realgame-*`、`before-unlocked-live`、`pre-unlock`、`mc-integrate`
- **窗口/索引/其他**：`window-outlets-*`、`window-samplecache-ab`、`cross-index-*`、`bounded-b*`、
  `peek-assemble`、`traceone-*`、`m2/m3/m3b`、`seed-identity-readonly`、`git-backup-20261106-rewrite` 等

各自的 PNG/CSV/log/JSON 是当时判据的原始证据。**已被文档引用的（如 `performance-20261106-locked-out`）
保留；其余是过程产物，可整体压缩后留档或清理——需用户确认，本文不擅自删。**

> ★ **本地分类索引**：`build/README-EXPERIMENTS.md`（在 build/ 内，不进 git）把 71 个目录
> 按 7 个主题（水文湖泊 / 性能缓存 / R系列里程碑 / 实机UNLOCK / 清理证据 / 诊断调查 / 其他）
> 逐项登记了文件数与文档引用状态。71 个全登记、零遗漏；**只分类登记，未移动未删除**。

### mdk 的 `build/`（44,797 文件，348 子目录）

`forge-1.20.1-47.4.10-mdk/build/` 与仓库根 `build/` 是两回事，这里更大：
- **Gradle 必需**（`classes` / `resources` / `libs` / `tmp` / `build` / `createMcpToSrg` /
  `downloadMcpConfig` 等 11 个）：清理后需重新 build，**勿动**。
- **一次性实验**（其余 337 个）：192 个带日期戳的检查/实验 + 构造/边界、水文/河流、
  地形/侵蚀/形态、群系/气候/矿脉、快照/对拍/证据、其他，共 7 类。
- 根目录 539 个直接文件：269 `.txt` + 222 `.log` + 19 `.png` + 13 `.py` + 其他。

> ★ **本地分类索引**：`forge-1.20.1-47.4.10-mdk/build/README-EXPERIMENTS.md`（不进 git）
> 把 348 个子目录全部分类登记（零遗漏），并单独圈出 11 个 Gradle 必需目录。
> `mdk/run/`（3,935 文件：config/saves/screenshots/logs/crash-reports/hs_err_pid*.log）
> 是本地游戏运行数据，全部临时，不要进版本库。

### 4. 外部参考与本地工具数据（不得当规格）

- `参考/`（约 8,000 文件）：2026-12-10 物理分类为
  `terrain/`（planet-simulation、wegener、worldgen-master、SimpleTectonics）、
  `hydrology/`（6 项，原 river/）、`preview/`（yardsite、diorama）、
  `survey/`（FTF/TF/RTG/MOBIDICpy/novoatlas/骨架侵蚀 + `papers/`）、
  `archive/`（5 项，原 archived/）、`analysis/`（4 现行 + `archive/` 11 归档）、
  `_tool-cache/`；★ `参考/INDEX.md` 是唯一登记簿（含许可证矩阵与效力）。
  （原 11-22 普查的 `sources/` 4,785、`river/` 531 等数字已随重排失效，以 INDEX 为准。）
- `.prism/`（**2026-11-22 清理后 8 文件**）：6 plan + `adrs.json`（ADR 库）+ 1 索引缓存。
  原 `tmp/`（9 个 `write_*.tmp`）与 `search/`（2 个索引缓存）零引用，
  已移入 `build/_oneoff-archive/prism-{tmp,search}-20261122/`（未直接删除，工具会重建）。
  ⚠ `.prism` 被 7 处文档提及但都是"本地工具数据"式目录级说明，无具体文件依赖。
- `.codebuddy/`（152）：42 逐日 memory（2026-07~08）+ 106 plans + 2 handover。
  ⚠ 整体忽略；逐日 memory 有检索价值，**未清理**。
- ~~`.openbitfun/`~~（**2026-12-20 归档**：整个目录移入 `build/_oneoff-archive/openbitfun-20261220/`，原 8 个强制追踪 plan 已 `git rm --cached` 移除）：归档前 62 文件 / 1.1MB，`plans/` 61 plan。
  ⚠ 被 26 处文档提及，多为"过程计划非规格"式说明；未追踪的 53 个 plan 保留原状。
  **已归档**：原 `worktrees/terrain-upgrade/` 是 16MB / 691 文件的整份项目旧快照
  （44 个 md 与正式目录同名、0 文件被追踪、`.git` 指针已失效），
  2026-11-22 移入 `build/_oneoff-archive/openbitfun-worktree-terrain-upgrade-20261122/`（未删除）。
- `.mimosa/`（55,740）：安全扫描 Finding ledger/history/hook-state/reports，**纯工具缓存**；
  hook-state 文件名超 NTFS 260 字符上限，不要手工删。
- `.zcode/`（3）：ZCode 会话计划（含 `.zcode/plans/`），本地忽略。
- `.vscode/`（1）、`.mimosa` 嵌套副本：IDE/工具配置
- `_shots/`（89）：历史对照图 + README（"实测证据、大部分已过期"）
- `backups/`（42）：3 个清理前快照
- `_extracted_edits/`（19）、`river_check/`（1）、`sca_smoke/`（1）：编辑残留/一次性 smoke 测试
- 根 `debug-agent.log`（80MB）：27 处文档引用的历史证据（混三轮运行，不可当单次统计）；
  `geogenesis-width-count.txt`（17KB）：诊断输出，有引用

## 二·补、根目录布局（2026-11-22 重构后）

> 用户裁定："根目录不该放长篇文档，分清楚什么放根、什么挪走。"
> 已按标准项目布局执行：**根目录只剩 4 个文件**。

| 位置 | 内容 | 为什么在根 |
|---|---|---|
| `README.md` | 项目门面（特性/安装/使用/构建） | 任何项目的第一入口 |
| `AGENTS.md` | 项目规则与速览 | 开发工具需要它在根自动发现 |
| `.gitignore` | git 忽略规则 | git 机制要求 |
| `THIRD-PARTY-NOTICES.md` | 第三方许可声明 | 法律声明必须显眼 |

**已迁出根目录**（全仓引用路径已同步更新）：

| 原位置 | 新位置 | 原因 |
|---|---|---|
| `HYDROLOGY.md`（91KB） | `docs/reference/HYDROLOGY.md` | 长篇参考文档不是门面；且已在文首加"2026-11-22 效力降级"声明（10 月数值多为快照） |
| `ARCHITECTURE.md`（28KB，失效横幅） | `_archive/ARCHITECTURE.md` | 描述已删的 legacy 链，历史架构归档案 |
| `HYDRO-REFERENCE-RESEARCH-...md`（542B 指针） | 删除（原文已在 `_archive/hydrology/`） | 纯冗余指针，无保留价值 |
| `debug-agent.log`（80MB）、`geogenesis-width-count.txt`（17KB） | `build/_oneoff-archive/` | 一次性数据（取证副本/诊断输出），不进 git，需要时可取回 |

> 迁移后全仓 34 处 HYDROLOGY 引用、10 处 ARCHITECTURE 引用已更新为相对新路径；
> `handoff/` 快照只改链接路径、不改结论；冻结证据（`attachments/`、`_archive/`）未动。

## 三、清理原则（想动手前读）

1. **受版本保护的第 2 类一律不动**（含 `attachments/` 冻结证据）。
2. **第 3 类 `build/` 实验产物**：先按目录压缩成 `build/_archive-<主题>.zip`，确认无引用后再删原目录；
   有文档点名引用的目录（如 `performance-20261106-locked-out`）保留原样。
3. **第 4 类工具缓存**：`.mimosa/` 等由工具自己管理，**不要手动删**（hook-state 文件名超 NTFS 260 字符上限，
   手工清理易触发 git fatal）。
4. **根目录一次性文件**：零引用的（`build-process-*.log`、`prof.txt`、`r3.txt`、`run*.txt`、
   `_extracted_edits/`）可移入 `build/_oneoff-archive/`；有引用的（`debug-agent.log`、`geogenesis-wgp.txt`、
   width-count）保留。
5. 任何清理都**先在 `build/` 内归档**，不直接 `rm`；`build/` 本身被 gitignore，不影响版本库。
