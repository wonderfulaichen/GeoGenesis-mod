# docs/ —— 受版本保护的官方文档区

> **本目录纳入 git，是项目文档的正式入口。** 建立于 2026-11-22，用来治理
> "文档堆积如山、没有规划"的问题：先定规矩，再放文档，避免继续长成屎山。

## ★ 全仓文档地图（唯一入口）

> **本文件是全仓所有文档的唯一总索引**：不管文档物理上在哪个目录，
> 都在这里登记"是什么、能不能当规格、受不受版本保护"。
> 新建任何文档前先看这张表，确定它该放哪。
>
> ★ 2026-12-10：新增 [`docs/INDEX.md`](INDEX.md) 作为**「文档库」插件的扫描入口**
> （插件只认 `docs/INDEX.md`；未登记即判黑户）。本 README 仍是全仓人类可读地图，
> 两者同步维护：新增文档时在 INDEX 登记，并在此表确认位置。
> 参考项目库（`参考/`，不进 git）的入口是 [`../参考/INDEX.md`](../参考/INDEX.md)。
> `_local-legacy/`（本地笔记，不进 git）由 [`doc_registry.json`](doc_registry.json) 委托其自身 INDEX 登记。
> ★ **用户口径唯一现行入口**：[`C001-用户需求与设计口径总表.md`](C001-用户需求与设计口径总表.md)
> ——用户历次需求/裁定按主题收敛成一份，每条带来源与日期；新口径直接更新它，别再散落。
> 逐字原话全录见 [`C001-APPENDIX-用户原话全录.md`](C001-APPENDIX-用户原话全录.md)。
> ★ **文档维护与技能归类统一入口**：[`guides/DOC-MAINTENANCE.md`](guides/DOC-MAINTENANCE.md)
> ——职责总表、`doc-archive` 技能边界、分类决策树、落笔/巡检清单都收在这一份。
> ★ 最近配置面板/树预览/性能/缓存改动集中记录在 [`requirements/R004-surface-visual-vegetation.md`](requirements/R004-surface-visual-vegetation.md) §8.13~§8.15。

### A. 受版本保护（进 git，可当依据/历史证据）

| 位置 | 规模 | 放什么 | 能不能当现状 |
|---|---|---|---|
| **本目录 `docs/`** | 数量以 [`INDEX.md`](INDEX.md) 为准 | 官方宪章 + 四类现行文档（架构/需求/指南/决策）+ `reference/`（长篇参考文档）+ `C001` 用户口径总表与 `C001-APPENDIX` 原话全录（权威入口）+ `guides/DOC-MAINTENANCE.md`（维护统一入口）；`requirements/terrain-v2-redesign.md` 为 V2 工作章程（§〇 现状核对：V2 整体层已接生产，世界高度可配置）；`requirements/stage2-surface-processes.md` 为第二阶段地表过程设计（W1~W3 已随后处理阶段默认进生产，`PostProcess.ON` 默认开；见其 §〇.0）；`requirements/R005-erosion-sampling-upgrade.md` 为侵蚀采样/加速升级方案稿（Phase 1 q=0.9 默认关实验臂已编码）；`requirements/R006-streaming-scheduler.md` 为流式运行层智能调度设计（方案稿，未编码）；`requirements/R007-mod-takeover-modularization.md` 为模组接管系统与统一模块化架构设想（方案稿，未编码）；`requirements/R004-surface-visual-vegetation.md` 为地表/树/配置面板主要现行记录（含性能页/缓存页/树预览） | ✅ 现行事实入口 / 📋 方案稿 |
| 根目录 **4 份文件** | 4 | `README.md` 门面 · `AGENTS.md` 规则 · `.gitignore` · `THIRD-PARTY-NOTICES.md` 法律 | ✅ 根只放门面/规则/法律/构建项 |
| `docs/reference/HYDROLOGY.md` | 1 | 水文历史基线（⚠ 2026-11-22 效力降级：10 月文档，数值多为快照，详见其横幅） | ⚠ 用户口径/铁律有效，数值以代码为准 |
| [`audit/`](../audit/README.md) | 35 md + 245 附件（快照，现值以当前盘点为准） | 审计/需求台账，带效力标注（现行/部分有效/已被取代） | ✅ 按效力列 |
| [`handoff/`](../handoff/README.md) | 44 顶层 md / 58 全目录 md + 1524 附件（快照，现值以当前盘点为准） | 交接快照（历史，不是现状） | 🕘 历史 |
| [`_archive/`](../_archive/) | 27 md + 150 归档文件（快照，现值以当前盘点为准） | 已删除代码/过期主文档（含 `ARCHITECTURE.md`、`HYDRO-REFERENCE-RESEARCH`）的归档 | ❌ 不得当现状 |
| `forge-.../CHANGELOG.md` | 1 | Forge MDK 自带版本记录 | 🕘 非本项目内容 |
| [`forge-.../docs/`](../forge-1.20.1-47.4.10-mdk/docs/INDEX.md) | 12 md | V2 地形重设计的技术文档：参数登记（PARAMETERS-V2）、工程纪律、历史方案/审计；有自己的 INDEX 登记簿 | ✅ 参数/纪律现行 · 🕘 方案/审计为历史 |

### B. 本地工作区（被 gitignore，无版本保护，⚠ 不得当规格）

| 位置 | 规模 | 放什么 | 状态 |
|---|---|---|---|
| `docs/_local-legacy/` | 64 文件 | 2026-11-22 前的本地工作笔记（含 1.5MB 聊天记录） | 🕘 历史，不进 git |
| `.codebuddy/` | 150 md | CodeBuddy 代理的逐日记忆 / 106 个半成品计划 | 🕘 工具本地数据 |
| ~~`.openbitfun/`~~ | 已归档 | 2026-12-20 因过时归档至 `build/_oneoff-archive/openbitfun-20261220/`；原 8 个追踪 plan 已从版本控制移除 | 🕘 已归档，非规格 |
| `.prism/` | 6 md + `adrs.json` | Prism 的 ADR 库与计划 | 🕘 工具本地数据 |
| `.zcode/` | 3 md | ZCode 会话计划 | 🕘 过程记录 |
| `参考/` | 102 md + 大量源码 | 参考项目源码/调研。★ 2026-12-10 重整：`参考/INDEX.md` 是唯一登记簿（12 sources / 6 river / 5 archived / 4 现行 analysis + 许可证矩阵 + 效力），`analysis/` 11 份过时方案已归档。许可证纪律：只借鉴思想不复制代码 | 🕘 外部参考，见 [参考/INDEX.md](../参考/INDEX.md) |
| `_shots/` | 1 md + 截图 | 历史对照图归档（"实测证据、大部分已过期"） | 🕘 证据，非规格 |
| `build/`（md 输出） | 6 md | 构建/诊断临时输出 | ❌ 临时产物 |

### C. 根目录 / MDK 的一次性文件（全部已被 gitignore）

> 这些是肉眼可见的"项目文件夹没整理完"的来源。全部**不进 git**。
> 分两类：**有文档引用 = 过程证据，保留**；**零引用 = 可清理**（需用户确认后才动）。

| 文件/目录 | 引用 | 处置建议 |
|---|---|---|
| 根 `debug-agent.log`（80MB） | 27 处文档引用，含 SHA256 取证 | **保留**（历史证据；注意它混了三轮运行，不能整块当单次统计） |
| 根 `geogenesis-width-count.txt`（17KB） | 2 处引用 | **保留**（诊断输出） |
| MDK `geogenesis-wgp.txt` / `geogenesis-width-count.txt`（6.5MB） | 5 / 2 处引用 | **保留**（性能诊断/宽度统计） |
| `_shots/`、`backups/`、MDK 自带 `CREDITS.txt`/`LICENSE.txt`/`README.txt`/`changelog.txt` | 有 README 或模板自带 | **保留** |
| `logs/`、`river_check/`、`sca_smoke/`、`.vscode/`、`.mimosa/` | 0–3 处（多为"忽略它"式提及） | 工具本地数据，**保留目录本身** |
| `_extracted_edits/`（19 个 `.java.txt` 编辑残留） | 0 | **可清理**（已无引用） |
| MDK 根 `build-process-*.log`（5 个）、`prof.txt`、`r3.txt`、`run.txt`、`run_client_{out,err}.txt` | 0 | **可清理**（一次性构建/运行输出） |

> ⚠ **清理需用户确认**：以上"可清理"项仅做登记，未移动、未删除。
> 清理时一律**先移入 `build/_oneoff-archive/`**（build 已被 gitignore），确认无用后再删。

> **一句话**：**现行事实**看 `docs/` + `audit/` + 根 `README.md` / `AGENTS.md` / `THIRD-PARTY-NOTICES.md`，水文看 `docs/reference/HYDROLOGY.md`；
> **历史**看 `handoff/` + `_archive/`；**本地工具数据/一次性文件**（B、C 表）一律不得当规格。
>
> ★ **要完整看清项目里 189,059 个文件都在哪（含 71 个 build 实验目录、MDK 运行数据、
> 工具缓存），看 [PROJECT-LAYOUT.md](PROJECT-LAYOUT.md)**——本文只登记文档，那份逐目录全展开。

## 四个分类

| 子目录 | 放什么 | 入口 |
|---|---|---|
| `architecture/` | 现行架构：三层边界、地形链、水文链指针 | [INDEX](architecture/INDEX.md) |
| `requirements/` | 需求与设计裁定；权威口径仍以 `audit/geology/GeoGenesis-需求对齐基线-20261121.md` 为准，本目录只放其后的增量裁定 | [INDEX](requirements/INDEX.md) |
| `guides/` | 操作向：构建、门禁、出图、预览操作、如何写探针、如何更新文档 | [INDEX](guides/INDEX.md) |
| `decisions/` | 决策记录（ADR）：背景 → 裁定 → 后果 → 日期 | [INDEX](decisions/INDEX.md) |
| `reference/` | 长篇参考文档（如水文历史基线，⚠ 带效力声明） | [INDEX](reference/INDEX.md) |

## 统一状态词表（所有带状态的索引都用这五个）

| 状态 | 含义 |
|---|---|
| `✅ 现行` | 描述当前代码/当前口径，可直接采信 |
| `⚠ 部分有效` | **必须点名哪些章节有效、哪些已失效**，否则不许引用 |
| `❌ 已被 X 取代` | 被 X 替代，仅作历史对照；X 必须是可点击的文档链接 |
| `🕘 历史快照` | 当时的事实，数字/行号会过期，引用前重跑验证 |
| `📋 方案稿` | 设计提案，未必已实现，不能当现状 |

## 三条纪律

1. **新增文档必须登记**：在本目录对应子目录的 `INDEX.md` 加一行，并在
   [CHANGELOG-DOCS.md](CHANGELOG-DOCS.md) 记一笔。不登记等于不存在。
2. **写死的实测数字必须带日期 + "以代码为准"**：例如"2026-11-22 实测 108 文件，
   现值跑 `verifyBaseCore` 确认"。禁止把会变的数字裸写进正文。
3. **状态变化先改索引再改正文**：某文档从 `✅` 变 `⚠`/`❌` 时，先在
   `INDEX.md` 改状态，再给文档正文加横幅，最后更新变更台账。

## 失效横幅模板（照抄，不要自创格式）

```markdown
> ⚠ **效力声明（YYYY-MM-DD）**：本文描述的 X 已于 YYYY-MM-DD 被删除/取代。
> 现行事实见 [权威文档](../path/to/doc.md)。
> 下文保留原文，不作删改，作为历史记录。
```

## 开工前怎么读

1. 先读 [`C001-用户需求与设计口径总表.md`](C001-用户需求与设计口径总表.md) §零（用户反复重申口径），
   再读 [`../audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../audit/geology/GeoGenesis-需求对齐基线-20261121.md)（H1–H13 与阶段划分）。
2. 涉及新建/更新/归档文档时，先读 [`guides/DOC-MAINTENANCE.md`](guides/DOC-MAINTENANCE.md)（维护与技能归类统一入口）；
   再按主题看本目录对应分类的 INDEX。
3. 水文看 [`reference/HYDROLOGY.md`](reference/HYDROLOGY.md)，项目规则看 [`../AGENTS.md`](../AGENTS.md)。
