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
| 2026-11-23 | 扩充 R002 地形 V2 全面重设计工作章程，补充研究参考、推荐架构/地质因果方向、无限生成候选、Minecraft 尺度窗口、验证建议和推荐阶段；同步需求索引、台账摘要及 docs 文件数；具体地形模型仍标为待评审方案 | `docs/requirements/terrain-v2-redesign.md`、`docs/requirements/INDEX.md`、`docs/CHANGELOG-DOCS.md`、`docs/README.md` | 用户要求基于已给参考继续补充完善，并允许网上查资料；因此形成有来源的建议路线，但未将具体算法或尺度细节写成用户裁定，未改代码 |
| 2026-11-23 | R002 记录板块骨架工程决定与首轮图：主线采用 0.45 受限抖动格点 Voronoi，规则格点只作诊断对照；记录两份参考对职责/观感的影响及无限世界约束下不复用整图方法；搜索半径为 5×5 | `docs/requirements/terrain-v2-redesign.md`、`docs/requirements/INDEX.md`、`docs/CHANGELOG-DOCS.md` | 按用户要求由开发方承担具体技术选型，并把参考项目真正落实到设计，同时保持实现独立、无限确定；尺度后续由验证结果驱动调整 |
| 2026-11-23 | R002 记录板块运动学诊断层：平面刚体运动（平移+局部旋转）成为主线候选并保留平移 A/B 基线；精确对偶 Voronoi 边按整数格点对规范化；汇聚/张裂/走滑按 `vrel·n` 与 `vrel·t` 定义并逐边着色；三联点每条边独立保留；修正"radius-5"注释为实际半径 3；新增 `V2PlateKinematicsCheck` 入门禁 | `docs/requirements/terrain-v2-redesign.md`、`docs/requirements/INDEX.md`、`docs/CHANGELOG-DOCS.md`、`forge-.../build.gradle` | 用户指出上一轮是"效果显示得不对"而非否决模型；本轮先修展示错误（像素锯齿边界、撞色、固定箭头长度），再落实沿走向变化的运动学与可复算的边拓扑 |
| 2026-11-23 | R002 记录地壳属性候选层：独立连续大陆性、成熟度代理、厚度与密度；记录多尺度绝对坐标采样、固定色标的四通道图与边界法线剖面；参数及物性量均明确为未裁定原型候选，未改变海岸/海陆口径 | `docs/requirements/terrain-v2-redesign.md`、`docs/CHANGELOG-DOCS.md`、`forge-.../src/v2/` | 按已批准的地壳属性层范围实现纯 Java 候选并完成多个观察窗口的首轮诊断；本轮只记录实现事实和未验收状态，防止候选数值被误读为永久规格 |
| 2026-11-23 | R002 记录统一基础高程候选层：多尺度背景起伏 + 连续地壳浮力贡献合成抽象 `baseE`，固定色标分量图、最终 `e=0` 诊断等高线和自动法线剖面；明确参考项目仅借鉴分层思想、无限世界不采用全图统计；V2/生产与 Minecraft 仍隔离 | `docs/requirements/terrain-v2-redesign.md`、`docs/CHANGELOG-DOCS.md`、`forge-.../src/v2/`、`forge-.../build.gradle` | 用户批准继续纯 Java 下一阶段并明确“未许可不得接入 MC”；据此完成候选实现与 V2 门禁记录，参数/图像待用户验收，不修改生产地形 |
| 2026-11-24 | R002 方案稿纳入 Git 后，修正 `docs/README.md` 的跟踪文件数与效力说明 | `docs/README.md`、`docs/CHANGELOG-DOCS.md` | 与实际版本库状态保持一致 |
