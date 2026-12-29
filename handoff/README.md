# handoff/ —— 交接与归档记录（按时间倒序）

> ⚠ **这里全部是历史记录，不是现状**。 本表中的“现行”“有效”仅表示该交接记录的结论当时成立或仍可参考，**不代表当前代码现状**；当前事实看 `docs/`、`audit/` 与 `AGENTS.md`。当前事实看仓库根的 [`../docs/reference/HYDROLOGY.md`](../docs/reference/HYDROLOGY.md) 与 [`AGENTS.md`](../AGENTS.md)。
>
> 每份交接都是**当时那一刻**的快照。里面的 HEAD、schema 版本、探针计数、覆盖率都会过期；
> 大多数文件已在开头自行标注失效或被后续段落推翻。**引用前先读它的开头**。
>
> ### ⚠ 分支口径变更（2026-11-06）：`main` 就是主线
>
> 2026-10-25 起主线一直是 `feat/hydrology-target`，`main` 长期停在 2026-09-30 的
> sim 线且与主线分叉。2026-11-06 已收口：`main` 强推对齐主线、本地分支改名 `main`、
> GitHub 默认分支切到 `main`，并删除远端 `feat/hydrology-target`。
>
> ⇒ **以下这类历史表述自 2026-11-06 起全部失效，不要再照做**：
> `main` 是旧的 / 不含定稿 · `git checkout feat/hydrology-target` 是必须的 ·
> 「分支领先 `origin/main` N 个提交未推送」。
> 涉及的文件：`handoffs/GeoGenesis-20261103-CSharp-port.md`、`handoffs/GeoGenesis-20261103-final.md`、
> `handoffs/GeoGenesis-20261103-state.md`，以及 10-29～11-05 各份 HEAD/推送状态行。
> 这些文件本身**不改**（历史快照），一律以本说明为准。

> ### ⚠ 提交 SHA 全量变化（2026-11-06，第二次）
>
> 为清除提交尾注里的 co-author 署名，`main` 做了两次 `git filter-branch`：
> **只改提交信息，589 个提交的树内容逐字节不变**（前后 HEAD tree 均为
> `cbf162955933ca59d0ead019860a211f2afc2ac6`），但**所有 SHA 都变了**。
>
> - 本目录的 `*.md` 与 `research/*.md` 里引用的 SHA **已就地改成新值**；
> - `attachments/**` 是冻结证据（含 `final-head.txt`、出图清单里同时当文件名的 SHA），
>   **刻意保留旧 SHA**，旧值反查见
>   [`audit/git-sha-remap-20261106.txt`](../audit/git-sha-remap-20261106.txt)；
> - 旧 SHA（`attachments/**` 与 `_archive/**` 里那些）在本地/远端都已无法解析，
>   属预期，不是仓库损坏 —— 拿映射表比对即可。

## 目录结构（2026-12-21 按主题分类）

> - `handoffs/` — 按时间的冷启动/换对话交接（GeoGenesis-YYYYMMDD-*）
> - `specialists/` — 专项记录（水文/侵蚀/骨架/segment/跨域/预览同源等主题实验）
> - `research/` — 研究（legacy 河流机制）
> - `attachments/` — 各次交接引用的日志/CSV/指标/图（冻结证据）
> - `archive/` — 已归档的失效快照（见文末归档区）
> - 本目录只放 `README.md`；其余文档全部归入上述子目录。

## 最近一次（若你是接手的新对话，从这里开始）
| **[handoffs/GeoGenesis-20261228-湿地积水坑形态修复交接.md](handoffs/GeoGenesis-20261228-湿地积水坑形态修复交接.md)** | ★ **最新冷启动交接**：沼泽积水坑形态修正（SCHEMA 241：20/10/5 wu 三尺度、种子洼深 0.5 blocks / 最小面积 4 blocks；正典图候选 lake 199415 / river 47408 / sea 1822）＋棕榈顶干修复；含 9 个未提交文件、证据附件（`attachments/wetland-pools-20261228/`）、全量门禁 PASS（39m34s / 60 tasks）、runbook / 坑 / 待办与未验证项 | 🕘 交接快照；HEAD `64d630e2`、9 个改动未提交，引用前先跑 §5.1 状态检查 |
| **[handoffs/GeoGenesis-20261223-W4海岸交接.md](handoffs/GeoGenesis-20261223-W4海岸交接.md)** | ★ **上一份冷启动交接**：结构/群系收尾、文档治理、R005 q=0.9 废弃、R009 W4 海岸方案（统一环境、不独立计算）；含 HEAD `4a8632e5`、当前门禁/文档守卫状态、W4a~W4d 下一步与 SoilMachine/geotransport 研究任务 | 🕘 交接快照；引用前先跑 §5 状态检查 |
| **[handoffs/GeoGenesis-20261221-配置面板与文档整理交接.md](handoffs/GeoGenesis-20261221-配置面板与文档整理交接.md)** | ★ **更早冷启动交接**：世界高度配置化、性能页/缓存页、树预览内嵌与优化、配置面板 15 页签分组、文档/文件保守整理；含当前未提交状态、runbook、风险/回滚、7 项待办与未验证项 | 🕘 交接快照；HEAD `89c80f88`、约 108 改动未提交，引用前先跑 §5 状态检查 |

| 文件 | 内容 | 状态 |
|---|---|---|
| **[handoffs/GeoGenesis-20261213-preview-same-source.md](handoffs/GeoGenesis-20261213-preview-same-source.md)** | ★ **独立预览窗口 ↔ 配置屏预览同源统一**：独立窗口精确档改接 `CellCache/TerrainQueue → getChunkCells`（含侵蚀+水文），大范围档改接 `ProgressiveSampler`；参数/缓存键/磁盘缓存与游戏内统一，游戏内窗口仅一行委托。提交 `7cd530f1`；同源探针 PASS（256 格）；冷区 region 首次约 30 分钟，未优化 | ✅ 最新记录（代码已提交） |
| **[handoffs/GeoGenesis-20261211-换对话交接.md](handoffs/GeoGenesis-20261211-换对话交接.md)** | ★ **最新换对话交接**：V2 陆块场统一（热点/弧岛并入同一合成）、陆架桥、浅滩硬断修复、热点链去规则化；缓存 217 / `v2-envelope-37`；参考库分类与项目清理（36GB→7.66GB）；下一步候选见缺口清单 | ✅ **最新**；新对话先读本文与 `audit/reference/GeoGenesis-参考项目缺口清单-20261210.md` |
| **[handoffs/GeoGenesis-20261208-V2自然过渡交接.md](handoffs/GeoGenesis-20261208-V2自然过渡交接.md)** | ★ **V2 全链自然过渡完成**。用户口径「整个世界含海陆交界都像地形类型那样自然过渡」；6 处机械/规律过渡修复（map 增益软下限、复合选择器 3 倍频 RMS、水线斜率连续、权重软饱和等）；两提交 `bde29cd9`/`6144e26b`，缓存 203 / `v2-envelope-23`，P1 双 SHA 不变、门禁 ALL PASS | 🕘 历史快照（后续 5.24~5.28 已超越）；轮次记录仍在本文 |
| **[handoffs/GeoGenesis-20261122-阶段三交接.md](handoffs/GeoGenesis-20261122-阶段三交接.md)** | ★ **阶段三统一基底完成**。大陆多尺度骨架进入连续壳物性、岸线只由最终高度过零；含两提交（`56a2970`/`d6a7706`）、常量现值、验证结果与阶段四待办 | 🕘 历史快照；V2 分支已超越，现状看最新交接与 `docs/` |
| **[handoffs/GeoGenesis-20261121-阶段二交接.md](handoffs/GeoGenesis-20261121-阶段二交接.md)** | **2026-11-21 阶段二「板块运动模型 v2」交接**：文档对齐、核心纯度检查重写、阶段一诊断结论、方案 C 三步、验收口径 | 🕘 **历史快照；已被阶段三超越**：方案 C 已实施、CACHE 现 176、阶段三已开工（`56a2970` / `d6a7706`）。现状看 `docs/` 与最新 git 提交 |
| **[../docs/decisions/ADR-001-岸线由最终高度过零.md](../docs/decisions/ADR-001-岸线由最终高度过零.md)** | ★ **2026-11-22 阶段三 C3 裁定**：大陆多尺度骨架进入连续壳物性，岸线只由最终高度过零决定 | ✅ **最新裁定**；见 `docs/decisions/` 与 `git log` |
| **[../audit/geology/GeoGenesis-需求对齐基线-20261121.md](../audit/geology/GeoGenesis-需求对齐基线-20261121.md)** | ★★ **当前唯一需求口径**（配合上行交接一起读）：目标（地质可信 + MC 尺度 + 无限世界）、H1–H13 硬约束、三层架构、分层链条、5 阶段实施、**每份旧文档的效力表** | ✅ 现行权威；与任何旧文档冲突以此为准 |
| **[../audit/geology/GeoGenesis-模组结构核查-20261118.md](../audit/geology/GeoGenesis-模组结构核查-20261118.md)** | ★ **2026-11-18 模组结构核查（取代 11-12 版）**：构造→高度三条活通道确认（CrustField 海床 / TectonicTrend 陆地趋势 / OceanFeatures 洋中脊海山弧沟，全默认开单读取点）；CellGenerator 死区残留清单；类型可达 10/17（+VOLCANO/SEAMOUNT/SUBMARINE_RIDGE）；**新发现双分类路径口径冲突**——侵蚀重分类 `classifyTerrain` 用高度硬阈值，与 schema153 包络口径冲突，chunk 里是类型最终定论（地堑谷底 SUBMARINE_RIDGE 可能翻回 OCEAN）；`trenchDepth` 死参数。AGENTS.md 结构事实一节已同步改写 | ✅ 现行；只读核查，P1 PASS（`2dd0cecd…`/`5dd95cec…`）；**§4.2 不一致已随 schema154 修复**（`TerrainClass.oceanFromFeatures` 统一口径 + `OceanFeaturesProbe` 新增合成回归/逐格同源判据入门禁） |
| **[specialists/GeoGenesis-ocean-ridge-20261118.md](specialists/GeoGenesis-ocean-ridge-20261118.md)** | ★ **2026-11-18 洋中脊修复收尾交接**（衔接分界线 + 轴谷宽度，两条均已修复验证）。schema152 `8c5cf46` 统一纹理（脊带内外共用 CrustField 丘陵场）；schema153 `79d11f6` 轴谷收窄 `RIFT_HALF` 60→25 对齐真实 MAR；`d288bf8` 归档 Mimosa 12 处 medium 归类（诊断探针，零处进 jar）。含冷启动必需的门禁/P1 SHA/铁律/回滚 | ✅ 现行；`runWorldgenGate` 12m55s 全绿、P1 陆侧 SHA `5dd95cec…` 逐位不变；schema153 实机目检待用户复核 |
| **[../audit/geology/GeoGenesis-SimpleTectonics复刻记录-20261113.md](../audit/geology/GeoGenesis-SimpleTectonics复刻记录-20261113.md)** | ★ **2026-11-13 SimpleTectonics 纯 Java 复刻完成（形态基准，交接包 §7.2 落地）**：`tectreplica/` 8 类 + `runTectReplicaProbe`；同种子双跑 SHA 逐位一致；5000 步形态与参考截图同构（陆块/裂谷/山链/绿大陆蓝海）。**核心教学：area int 截断与热场 8-bit 量化是动力学承重墙，误"修"即毁形态（两次实测）**；世界寿命有限（无阻尼→板块万步级离场），基准口径 5000 步 | ✅ 现行；正典 SHA `f585313d…`（seed 9139912035078620160）；桥接为下一独立课题（未开始） |
| **[handoffs/GeoGenesis-20261112-deadcode-cleanup.md](handoffs/GeoGenesis-20261112-deadcode-cleanup.md)** | ★ **2026-11-12 冷启动交接：CellGenerator 死代码清理 S1–S6（已完成并验证）**。构造决定海陆的 shellS 实验**未验收**；**§7.1 决策已于 2026-11-13 落地（见其 §十）**：快照存标签 `exp-tectonic-shellS-20261112`（commit `a471904c`）后回退，基准回到 metadata `9ffcee45`；参考项目已搬到 `参考/SimpleTectonics/`；§7.2 复刻已完成（见上行审计记录） | ✅ 现行；其 §八 验证清单 2026-11-13 全过；含 Mimosa commit-hook 拦截口径与「直调探针前必须先重编译」两条环境坑 |
| **[handoffs/GeoGenesis-20261111-backup-cleanup.md](handoffs/GeoGenesis-20261111-backup-cleanup.md)** | ★ **外部备份与遗留分支清理记录**：offrepo(3.19GB) / morph-p0 / preserved-candidate / theseus worktree 四个外部备份的**全量按内容对拍**结果与抢救集、Theseus PR 被误关的来龙去脉与收编、本地冗余分支与标签的删除依据、**保留项（旧链 bundle 与两个标签）及其用途**、网络抖动时的处理纪律 | ✅ **现行**；删除不可逆，回退点全在仓库与远端；`build/` 下的 bundle **不在版本库**，换机器即丢 |
| **[specialists/theseus-tech-proposal-ARCHIVED-20261111.md](specialists/theseus-tech-proposal-ARCHIVED-20261111.md)** | **Theseus 提案的归档说明**：PR #1 因 base 分支删除被误关、PR #2 只是恢复脚手架；4 个文档/探针已逐字节收编进 `main`，PR #2 / 远端分支 / worktree 均已清理。提案里的栅格边界方案**从未落地** | ✅ 现行；归档只读，**不是规格**，不要当设计依据 |
| **[handoffs/GeoGenesis-20261111.md](handoffs/GeoGenesis-20261111.md)** | ★ **最新冷启动交接：配置面板重设计收尾（统一相机 / 两段式运镜 / 收拢遮罩 / 单滚轮 / 小窗口页签 2→11） + README 重写 + 第三方许可核查 + 世界类型翻译键**。含 6 个提交的证据表、实测门禁结果、17 条「改 X 看 Y」文件地图、10 条踩坑与回滚、10 项待办（含归属）、接手自检清单 | ✅ **现行**；交接建立时 `HEAD=654d7fb`、本地领先远端 1 且工作区有 1 处未提交口径修正 ⇒ **SHA/未推送数会过期，用前先跑 §2.1** |
| [handoffs/GeoGenesis-20261105-bp.md](handoffs/GeoGenesis-20261105-bp.md) | **2026-11-05 隔离 B→P 接线、验证与海岸沟纹交接**：四类职责、114文件基线/8内核用例、exactP局部图、接缝与内核来源证据、fresh复现限制及精选附件。最新裁定：**这些沟纹先保留，不用修了** | 本地未提交快照，待主代理复核；**未接 model/F/MC/preview**；骨架暂停；文档交接完成即停，不提交推送 |
| **[handoffs/GeoGenesis-20261104-preeorder.md](handoffs/GeoGenesis-20261104-preeorder.md)** | ★ **2026-11-04 交接：预侵蚀（低配沟壑）评估与终止**。判定预侵蚀不能作为粒子侵蚀的低配替代品（落点重叠、叠加只加深；L3 近零开销只在离线成立；生产无折线沟壑数据源）；含 9 条被证伪的形态路线清单与共同根因、诊断工具链（commit `74f4cf2`）位置、推荐改用现成开关 `erosionRidgeEnabled` / `erosionDropsMul`。`src/main` 零改动 | ✅ 现行（结论未被推翻）；分支已于 2026-11-06 推送（161 提交），`origin/main` 已对齐本分支；⚠ §7 的 `erosionRidgeEnabled` 已随骨架暂停删除，该节已加失效补记，见 `audit/geology/GeoGenesis-旧侵蚀路径清理清单-20261106.md` §7 |
| **[handoffs/GeoGenesis-20261103-state.md](handoffs/GeoGenesis-20261103-state.md)** | ★ **2026-11-03 状态交接（沙箱地形冷启动首选）**：当前状态 / 半成品清单 / 环境依赖 / 关键文件地图 / runbook / 7 条踩过的坑与回滚 / 待办归属 / 术语口径 / 接手自检清单。与下面两份的关系：本文讲"现在是什么状态"，final 讲"定稿结论与否决记录"，CSharp-port 讲"怎么移植" | ✅ 现行；工作区干净、与远端一致 |
| [handoffs/GeoGenesis-20261103-CSharp-port.md](handoffs/GeoGenesis-20261103-CSharp-port.md) | 定稿地形的 **C# 移植说明**（给下游开发者）：数据契约与可用的 C# 读取代码、坐标映射陷阱、5 层算法拆解（7376 行）、23 处 Java 反射的替换方案、float/回绕/floor 等跨语言坑、圆锥光照验证判据。开头含重新 clone 注意事项 | ✅ 现行；面向 C# 复现 |
| [handoffs/GeoGenesis-20261103-final.md](handoffs/GeoGenesis-20261103-final.md) | **2026-11-03 定稿交接：`morph-coastal` 地形数据（SHA `7BE04183…`）+ 青色水面色带渲染器**。含两个"水占比"口径必须分开写（高度 35.81% vs 标签 66.93%）、光照反向事故与圆锥守卫、B1 接入连续高度链的实测失败与清理、56000 块窗口四周皆海陆块旁证、复现步骤、§7.1 历史重写说明 | ✅ 现行定稿；`src/main` 零改动；**沙箱产物，未接生产、未跑 Minecraft** |
| [handoffs/GeoGenesis-20261031.md](handoffs/GeoGenesis-20261031.md) | **2026-10-31 冷启动交接：地形形态过渡四层（单条双族→十组→真实边界三向→18配方+完整沙箱1401）**。8 个提交按功能分组已入库；含 7 个提交各自可独立编译的验证、runbook、7 条实际踩过的坑、接生产的 6 项前置条件 | ✅ 现行；`src/main` 自 `5996807` 逐字节未变；**未接生产、未跑 Minecraft** |
| [specialists/terrain-morph-final-20261031.md](specialists/terrain-morph-final-20261031.md) | 五大类10组独立形态过渡定稿：综合效果与A/B/C采样实测，选A固定240块；B/C仅留实验；横纹不再处理 | 独立原型定稿；未接整幅地形，基准未改 |
| [specialists/skeleton-overlay-failed-20261030.md](specialists/skeleton-overlay-failed-20261030.md) | 2026-10-30 骨架侵蚀「后置叠加」验证**失败**：delta 从生产 ±5 块放大到 ±188 格（37 倍）；局部七类窗口暴露放射星（海岸带）、山地抹平、幅度失控。根因=接入点错误（骨架应在地形流水线内，不是后处理）。**用户决定：等沙箱地形正式接入生产后再验证骨架** | ✅ 现行；`src/main` 零改动；实验代码已清理 |
| [specialists/segment-field-conclusions-20261030.md](specialists/segment-field-conclusions-20261030.md) | 2026-10-30 `RefNoise.Erosion`（线段距离场）放射星调查：**用户假说「多线段共用格心」证实**，但修掉共用格心就失去锐度（锐度与星芒同源）。八轮尝试全否决，最终改用骨架侵蚀 | ✅ 现行（结论有效） |
| [specialists/erosion-operator-conclusions-20261030.md](specialists/erosion-operator-conclusions-20261030.md) | 2026-10-30 侵蚀算子改进的**否决性结论**：方案 A/B/C、低地骨架、软化 RefNoise、DirectionWarped —— 全部实测否决 | ✅ 现行 |
| [specialists/erosion-operator-review-20261030.md](specialists/erosion-operator-review-20261030.md) | 2026-10-30 侵蚀算子实现评审：生产 2 套（`ErosionEngine` 液滴 / `RidgeValleyErosion` 条纹）结构详解、5 个已知缺陷、5 条改进提案 | ⚠ 缺陷清单有效；**提案 P1（低地骨架）已被实测否决** |
| [handoffs/GeoGenesis-20261030-b.md](handoffs/GeoGenesis-20261030-b.md) | 2026-10-30 下午轮：浅海群岛三步法 + 海岸剖面重构（沙箱）；丘陵 `DALES_LO` 去高频（**用户认可**）；4 轮翻转实验否决记录 | ✅ 现行；`src/main` 零改动，沙箱未提交 |
| [handoffs/GeoGenesis-20261030.md](handoffs/GeoGenesis-20261030.md) | 2026-10-30 冷启动交接：地形升级沙箱入库（`33a508d`），**群岛/弧岛实验全部回退**；`src/main` 零改动；用户明确叫停"自行发挥" | ✅ 现行（仅 §6.1 四个决策点待用户裁定） |
| [handoffs/GeoGenesis-20261029.md](handoffs/GeoGenesis-20261029.md) | 2026-10-29 冷启动交接：端口开关默认相反的真 bug、死代码清理、源头抽稀 0.7、三提交未推送。**当日晚 schema 119 已经用户实机认可见证并定为现行标准图**（口径见 `attachments/baseline-schema119-metadata-20261029.txt`） | ✅ 截至 2026-10-29 有效（仅"待推送"仍未决） |
| [handoffs/GeoGenesis-handoff-20261026.md](handoffs/GeoGenesis-handoff-20261026.md) | 2026-10-26 冷启动交接：不可变用户要求、半成品边界、旧机制可继承经验、runbook | ⚠ 其 §1 的 HEAD/schema 已过期；结论性纠偏仍有效 |

## 2026-10-22 ~ 10-26 专项记录

| 文件 | 主题 | 状态 |
|---|---|---|
| [archive/20261221-GeoGenesis-hydrology-20261022.md](archive/20261221-GeoGenesis-hydrology-20261022.md) | 分层水文评估阶段的整体状态 | ❌ 已被 §〇bf 之后的记录覆盖 |
| [archive/20261221-GeoGenesis-hydrology-20261022-b.md](archive/20261221-GeoGenesis-hydrology-20261022-b.md) | 同期续记（含 §4.3 的连通性审计） | ❌ §4.3 声称的审计值经复测不成立 |
| [handoffs/GeoGenesis-m2-handoff-start-20261022.md](handoffs/GeoGenesis-m2-handoff-start-20261022.md) | M2 接力起点容错 | 记录有效，问题本身未修 |
| [specialists/GeoGenesis-join-attribution-20261022.md](specialists/GeoGenesis-join-attribution-20261022.md) | JOIN 归因分离（15.5% 是绕回自己） | 归因有效 |
| [specialists/GeoGenesis-selfjoin-fixA-20261022.md](specialists/GeoGenesis-selfjoin-fixA-20261022.md) | 修复 A 实测：变差 ⇒ 默认关闭 | 否决记录，防重犯 |
| [specialists/GeoGenesis-fixB-frameescape-20261022.md](specialists/GeoGenesis-fixB-frameescape-20261022.md) | 修复 B：机制找到但修不动 | 未修 |
| [archive/20261221-GeoGenesis-spill-rise-audit-20261022.md](archive/20261221-GeoGenesis-spill-rise-audit-20261022.md) | 洼地出口三个假设全部否证 | 否证记录 |
| [specialists/GeoGenesis-legacy-vs-model-crossregion-20261022.md](specialists/GeoGenesis-legacy-vs-model-crossregion-20261022.md) | legacy 与 model 跨区行为对照 | 参考价值 |
| [archive/20261221-GeoGenesis-multiphysics-contract-20261022.md](archive/20261221-GeoGenesis-multiphysics-contract-20261022.md) | 多物理契约（1—7 节） | ❌ 1—7 节是历史，不是当前未修列表 |
| [specialists/GeoGenesis-cross-region-dup-20261025.md](specialists/GeoGenesis-cross-region-dup-20261025.md) | 跨 region 重复发布 | ⚠ 开头已自标失效；A1/A2/A3 均未实施 |

## 研究

| 文件 | 内容 | 状态 |
|---|---|---|
| [research/legacy-river-mechanism-20261026.md](research/legacy-river-mechanism-20261026.md) | 已移除的 legacy 河流机制研究：可继承经验与被撤回的结论 | 有效；**不整体恢复旧链** |

## 2026-10-30 ~ 11-09 专项记录（2026-11-22 补登记）

> 这 9 份此前漏登记，违反本文件"逐份状态表"纪律；现补齐。均为历史快照。

| 文件 | 内容 | 状态 |
|---|---|---|
| [archive/20261221-plan-sandbox-spline-transition-20261030.md](archive/20261221-plan-sandbox-spline-transition-20261030.md) | 沙箱样条过渡计划 | 🕘 历史方案稿 |
| [specialists/coast-distribution-audit-20261101.md](specialists/coast-distribution-audit-20261101.md) | 海岸分布审计（用户设计定稿转述） | ⚠ 用户裁定有效；细节见现行需求基线 |
| [archive/20261221-theseus-tech-proposal-20261102.md](archive/20261221-theseus-tech-proposal-20261102.md)（历史提案，未落地；另见归档说明） | Theseus 技术方案（归档版另见 `-ARCHIVED-20261111`） | 🕘 历史提案 |
| [archive/20261221-GeoGenesis-config-panel-redesign-20261108.md](archive/20261221-GeoGenesis-config-panel-redesign-20261108.md) | 配置面板重设计（`status: in-progress`） | 🕘 当时进行中，现状看代码 |
| [specialists/GeoGenesis-sandbox-lod-analysis-20261108.md](specialists/GeoGenesis-sandbox-lod-analysis-20261108.md) | 沙盘 LOD 分析 | ⚠ 分析结论有效，数值会漂移 |
| [specialists/GeoGenesis-yardsite-diff-audit-20261108.md](specialists/GeoGenesis-yardsite-diff-audit-20261108.md) | yardsite 参考项目差异审计 | 🕘 历史快照 |
| [specialists/yardsite-research-20261108.md](specialists/yardsite-research-20261108.md) | yardsite 研究 | 🕘 历史快照 |
| [specialists/GeoGenesis-preview-unified-redesign-20261109.md](specialists/GeoGenesis-preview-unified-redesign-20261109.md) | 预览统一重设计（`status: done`） | 🕘 当时已完成，现状看代码 |
| [archive/20261221-GeoGenesis-preview-unified-redesign-plan-20261109.md](archive/20261221-GeoGenesis-preview-unified-redesign-plan-20261109.md) | 预览统一重设计计划 | 🕘 历史方案稿 |

## 出图基准检查点

| 路径 | 内容 | 状态 |
|---|---|---|
| [attachments/full-morph-20261031/](attachments/full-morph-20261031/) | 完整沙箱六臂 1401² 同窗口并排大图（基准/仅台地改动/新形态过渡 × 有无群岛）+ 差图 + 三臂归因 | ✅ 现行；主对比 `pair-islands.png`；基准两臂 SHA 内置硬对拍 |
| [attachments/recipe-junctions-20261031/](attachments/recipe-junctions-20261031/) | 18 配方 20 场景局部图（5 真实 + 10 大类三向 + 4 复合 + 1 子配方），原生 601² + 三条剖面 | ✅ 现行；`index.html` 为总入口 |
| [attachments/real-boundary-local-20261031/](attachments/real-boundary-local-20261031/) | 真实 Voronoi 边界几何 + 三向局部验证（含观测普查与几何 12 项判据） | ✅ 现行；限制见其 provenance |
| [attachments/hills-plateau-reference-range-20261031/](attachments/hills-plateau-reference-range-20261031/) | 台地 Terrace 值域修正（1.05→0.9）的换档检查与空间对照 | ✅ 现行 |
| [attachments/morph-final-20261031/](attachments/morph-final-20261031/) | A/B/C 三方案性能实测（perf.csv）与十组定稿资产 manifest | ✅ 现行；B/C 未采用 |
| [attachments/revert-baseline-20261030/](attachments/revert-baseline-20261030/) | 回退群岛/弧岛后的三臂基线图 + 冻结 TOML | ✅ 现行基础地形沙箱基线 |
| [migration-checkpoint-20261025/](migration-checkpoint-20261025/) | 迁移入库时的目标/基线 PNG、provenance、`TARGET.md` | 只作历史基准；参数与源码来源须重核 |

## 归档区（2026-12-21 保守归档）

> 以下 8 份已移入 `archive/`，正文原样保留（历史快照/否决记录/未落地提案），
> 文件名加 `20261221-` 前缀；上表对应行链接已指向新位置。归档判据：索引已明确标 ❌被覆盖 / 否决记录 / 历史方案稿 / 提案从未落地。

| 归档文档 | 状态 |
|---|---|
| `archive/20261221-GeoGenesis-hydrology-20261022.md` | ❌ 已被 §〇bf 之后的记录覆盖 |
| `archive/20261221-GeoGenesis-hydrology-20261022-b.md` | ❌ §4.3 审计值复测不成立 |
| `archive/20261221-GeoGenesis-multiphysics-contract-20261022.md` | ❌ 1—7 节是历史 |
| `archive/20261221-GeoGenesis-spill-rise-audit-20261022.md` | 否证记录（防重犯） |
| `archive/20261221-theseus-tech-proposal-20261102.md` | 🕘 历史提案，从未落地 |
| `archive/20261221-GeoGenesis-preview-unified-redesign-plan-20261109.md` | 🕘 方案稿（完成记录仍在顶层） |
| `archive/20261221-plan-sandbox-spline-transition-20261030.md` | 🕘 历史方案稿 |
| `archive/20261221-GeoGenesis-config-panel-redesign-20261108.md` | 🕘 当时 in-progress，现状看代码 |

## attachments/

`attachments/` 是各次交接引用的日志、CSV、指标与一份缺陷复现探针源码。
其中 2026-10-12 的 7 份来自更早的共享湖域/预热实验，**本次整理未移动它们**，以免破坏既有相对引用；
它们不构成对当前实现的 ALL PASS 证明。

---
*索引建立于 2026-10-28 文档整理；本文件只登记，不改写任何原文档内容。*
