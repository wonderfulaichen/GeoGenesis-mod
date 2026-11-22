# 文档变更台账

> 每次文档**结构或效力**发生变化时记一行（改错别字、补链接不必记）。
> 目的：替代散落在各 README 里的历史横幅堆叠，让"为什么这份文档变 ⚠ 了"可追溯。

## 记录

| 日期 | 变更 | 涉及文件 | 原因 |
|---|---|---|---|
| 2026-11-22 | 建立 docs/ 官方治理区（宪章 + 4 分类 INDEX + ADR-001 + 本台账）；旧本地笔记 64 个文件移入 `docs/_local-legacy/` 并继续 gitignore | `docs/**`、`.gitignore` | 文档堆积失控，用户要求建仓库内 docs 体系防"屎山" |
| 2026-11-22 | 新增 ADR-001：岸线只由最终高度过零决定，覆盖需求基线 §四 C3 旧"待裁定"口径 | `docs/decisions/ADR-001-岸线由最终高度过零.md` | 阶段三 `d6a7706` 落地该裁定，需留痕 |
| 2026-11-22 | `docs/README.md` 升级为**全仓文档总索引**：登记全部 13 个含文档位置（含此前无登记的 `.codebuddy`/`.openbitfun`/`.prism`/`.zcode`/`参考`/`_shots`），分"受版本保护"与"本地工作区"两表 | `docs/README.md`、`README.md`、`AGENTS.md` | 用户指出 audit/ 等目录同样是文档，上一版只治理 docs/ 形成新孤岛 |
| 2026-11-22 | 总索引新增 C 表：根目录/MDK 的一次性文件登记（`debug-agent.log`、各类 `*.log`/`*.txt`、`_extracted_edits/` 等），按"有引用保留 / 零引用可清理"分类；**仅登记未移动未删除** | `docs/README.md` | 用户指出项目文件夹仍有一次性文件未整理完；证据文件不可贸然删除 |
| 2026-11-22 | 新增 **`docs/PROJECT-LAYOUT.md`**：全盘递归普查结果（189,059 文件按顶层分布、71 个 build 实验目录逐类、MDK/参考/工具缓存逐目录说明、清理四原则） | `docs/PROJECT-LAYOUT.md`、`docs/README.md` | 用户要求"完完整整翻一遍项目根目录"；此前只登记 md，漏了构建产物/缓存/运行数据这个大头 |
| 2026-11-22 | 生成 `build/README-EXPERIMENTS.md`：71 个 build 实验目录按 7 主题逐项登记（文件数 + 文档引用状态），零遗漏 | `build/README-EXPERIMENTS.md`（本地不进 git）、`docs/PROJECT-LAYOUT.md` | 用户追问"不打算整理分类一下吗"；受引用路径约束不做物理移动，先做到位分类登记 |
| 2026-11-22 | 生成 `mdk/build/README-EXPERIMENTS.md`：**348 个子目录**按 8 类登记（11 个 Gradle 必需勿动 + 7 类一次性实验），零遗漏；PROJECT-LAYOUT 补 mdk/run 说明 | `forge-1.20.1-47.4.10-mdk/build/README-EXPERIMENTS.md`（本地不进 git）、`docs/PROJECT-LAYOUT.md` | 用户指出 mdk 目录同样很乱；它才是真正的大头（44,797 文件 / 348 子目录） |
| 2026-11-22 | PROJECT-LAYOUT 新增"根目录 9 个文件逐个分类"：7 个正经项目文件 + 2 个就地保留的一次性证据（`debug-agent.log` 含 SHA256 取证、`geogenesis-width-count.txt`） | `docs/PROJECT-LAYOUT.md` | 用户问"根目录应该有些能整理分类的吧"；逐文件核实引用后确认不宜物理移动 |
| 2026-11-22 | 清理 `.prism/tmp`（9 个 `write_*.tmp`）+ `.prism/search`（2 个索引缓存）：零文档点名，移入 `build/_oneoff-archive/prism-*-20261122/`（未直接删除）；PROJECT-LAYOUT 更新三个 AI 工具目录的引用数/清理结论 | `build/_oneoff-archive/`、`docs/PROJECT-LAYOUT.md` | 用户指出 `.openbitfun`/`.prism`/`.codebuddy` 可整理；核实后只清 prism 临时垃圾，另两个保留（有引用/检索价值） |
| 2026-11-22 | 根目录 `HYDRO-REFERENCE-RESEARCH-20261014.md` 归档：原文移入 `_archive/hydrology/`（唯一引用在同目录，链接不受影响），根目录留指针；修 README 对 ARCHITECTURE 的过时"配置键表"引用 | `HYDRO-REFERENCE-RESEARCH-20261014.md`、`_archive/hydrology/`、`README.md`、`docs/PROJECT-LAYOUT.md` | 用户点名根目录散落文档；逐个核实后只有这份"调研快照、非事实源"可归档，其余三份（HYDROLOGY/THIRD-PARTY/ARCHITECTURE）因唯一事实源/许可/引用必须在根 |
| 2026-11-22 | 合并/去重：`.openbitfun/worktrees/terrain-upgrade/`（16MB / 691 文件整份项目旧快照，44 个 md 与正式目录同名、0 tracked、`.git` 指针失效）移入 `build/_oneoff-archive/`；`.openbitfun/` 753→62 文件、16MB→1.1MB | `.openbitfun/`、`build/_oneoff-archive/`、`docs/PROJECT-LAYOUT.md` | 用户问"可合并的应当合并"；逐一核实后确认两份许可核查/plan vs 完成记录是有意分档（不合并），只有这份旧快照是纯重复 |
| 2026-11-22 | **根目录布局重构**：根只留 `README/AGENTS/.gitignore/THIRD-PARTY-NOTICES` 4 文件；`HYDROLOGY.md`→`docs/reference/`（加效力降级声明）、`ARCHITECTURE.md`→`_archive/`、调研指针删除、2 个一次性数据→`build/_oneoff-archive/`；全仓 44 处引用路径同步更新 | 根目录、`docs/reference/`、`_archive/`、`build/_oneoff-archive/`、34+ md | 用户："根目录不该放长篇文档，分清楚什么放根、什么挪走"；按标准项目布局执行 |
