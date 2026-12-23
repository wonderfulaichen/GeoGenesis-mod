---
编号: IDX-ROOT
状态: 现行
建立: 2026-12-10
最后核实: 2026-12-20
---

# docs 文档库索引（插件登记簿）

> 本文件是根 `docs/` 的唯一登记簿，也是「文档库」插件的扫描入口（它只认 `docs/INDEX.md`）。
> 子目录（`architecture/`、`decisions/`、`guides/`、`reference/`、`requirements/`）各有一份 INDEX，
> 根表登记其索引与主要文档；`_local-legacy/` 由 `docs/doc_registry.json` 委托其自己的 INDEX 登记。
>
> **日期口径**：`最后核实` = 最后一次对照现实核实内容的日期；未逐篇复核的文档按最后修改日期登记。
> 插件 stale 阈值 90 天（`doc_registry.json`）。
>
> 参考项目库（`参考/`，不进 git，按用途分为 terrain/hydrology/preview/survey/archive/analysis）
> 的入口是 [`../参考/INDEX.md`](../参考/INDEX.md)，并列在本表。

## 现行文档（官方文档区）

| 编号 | 文档 | 位置 | 最后核实 | 说明 |
|---|---|---|---|---|
| D001 | [文档总索引（全仓入口）](README.md) | docs/ | 2026-12-10 | 全仓 13 个含文档位置登记 + 官方文档区宪章 |
| D002 | [项目完整目录地图](PROJECT-LAYOUT.md) | docs/ | 2026-12-10 | 189k 文件按顶层分布、build 实验目录、各工具缓存说明 |
| D003 | [文档变更台账](CHANGELOG-DOCS.md) | docs/ | 2026-12-10 | 文档结构/效力变更逐条留痕 |
| D004 | [水文唯一事实源](reference/HYDROLOGY.md) | docs/reference/ | 2026-12-10 | 水文生产链、正典规格、铁律、用户口径 |
| D005 | [reference 子索引](reference/INDEX.md) | docs/reference/ | 2026-12-08 | reference 目录分类索引 |
| D006 | [V2 地形重设计工作章程](requirements/terrain-v2-redesign.md) | docs/requirements/ | 2026-12-20 | V2 整体层已接生产（`v2-512`）；§〇 为 2026-12-17 代码现状核对；2026-12-18 起世界高度可配置 |
| D007 | [requirements 子索引](requirements/INDEX.md) | docs/requirements/ | 2026-12-08 | 需求类文档索引 |
| D008 | [ADR-001 岸线由最终高度过零](decisions/ADR-001-岸线由最终高度过零.md) | docs/decisions/ | 2026-12-08 | 岸线驱动量的架构裁定 |
| D009 | [decisions 子索引](decisions/INDEX.md) | docs/decisions/ | 2026-12-08 | ADR 索引 |
| D010 | [guides 子索引](guides/INDEX.md) | docs/guides/ | 2026-12-08 | 使用/操作指南索引 |
| D011 | [architecture 子索引](architecture/INDEX.md) | docs/architecture/ | 2026-12-08 | 架构文档索引 |
| D012 | [参考库索引（参考/）](../参考/INDEX.md) | 参考/ | 2026-12-10 | 参考项目唯一登记簿：terrain/hydrology/preview/survey/archive/analysis + 许可证矩阵 + 效力（参考目录不进 git） |
| D026 | [R003 第二阶段地表过程设计](requirements/stage2-surface-processes.md) | docs/requirements/ | 2026-12-20 | 第二阶段整体系统分析与设计：现状矩阵、交互顺序、路线；W1~W3 已随后处理阶段默认进生产（`PostProcess.ON`，见 §〇.0），W0.5 终止结算仍为实验（默认关） |
| D027 | [R005 侵蚀采样与加速升级设计](requirements/R005-erosion-sampling-upgrade.md) | docs/requirements/ | 2026-12-17 | Phase 0 结论 + Phase 1 最小步 q=0.9 实测（−13.7% CPU、高度 max 差 2.19 块，默认关）；含综合验收口径 |
| D028 | [R006 流式运行层智能调度设计](requirements/R006-streaming-scheduler.md) | docs/requirements/ | 2026-12-17 | 借鉴 CPU 调度的阶段依赖图、可并行/异构判定、待验证争用假设、模块化接口与 S0~S4；设计稿，未编码 |
| D029 | [R004 地表方块与植被形态系统](requirements/R004-surface-visual-vegetation.md) | docs/requirements/ | 2026-12-21 | 地表分类器/全群系树已接 MC 世界生成；配置面板 15 页签分组、性能页/缓存页、面板内 3D 缩略树预览；2026-12-21 树形/叶簇/青年树/底部叶/预览 i18n 验收通过 |
| D030 | [R007 模组接管系统与统一模块化架构](requirements/R007-mod-takeover-modularization.md) | docs/requirements/ | 2026-12-21 | 用户设想：核心=无限流式地形建模软件；可配置接管系统（群系/植被/结构放置）统一适配其它模组；统一模块化；§2.5 群系/气候驱动树态方向已获认可，P1/P2 实施中 |
| D031 | [C001 用户需求与设计口径总表](C001-用户需求与设计口径总表.md) | docs/ | 2026-12-23 | ✅ 现行权威：§零速查 11 条 + 主题表；用户口径唯一入口，逐字原文见 D034 |
| D032 | [R008 结构生成与放置接管](requirements/R008-structure-placement-takeover.md) | docs/requirements/ | 2026-12-23 | 结构放置元数据驱动门控 + 缺失群系补齐 + P3 扩面/配置化/实机方块验收 + 湿地/海滩群系可达性与浅水水面 |
| D033 | [DOC-MAINTENANCE 文档维护与技能归类说明](guides/DOC-MAINTENANCE.md) | docs/guides/ | 2026-12-23 | 文档维护统一入口：职责总表、技能归类（`doc-archive`）、分类决策树、落笔/巡检清单 |
| D034 | [C001-APPENDIX 用户原话全录](C001-APPENDIX-用户原话全录.md) | docs/ | 2026-12-23 | 全仓 156 份已跟踪 md 中 166 条用户原话/批注，按 49 份来源文件与行号分组，不去重 |
| D035 | [docs 文档库登记簿](INDEX.md) | docs/ | 2026-12-23 | 本文件自身：文档库插件扫描入口、编号唯一登记簿 |
| D036 | [R009 海岸过程设计（W4）](requirements/R009-coastal-process.md) | docs/requirements/ | 2026-12-23 | 统一环境内的海岸过程方案稿：不独立计算、不建类型检测器；只给现有水蚀/风蚀/水文/沉积增只读海岸驱动 |
| D037 | [R010 自由海岸线](requirements/R010-free-coastline.md) | docs/requirements/ | 2026-12-23 | 海岸线必须是海平面灌水线：默认自由海岸；P0+P1/P2/P3 全部落地 + 死代码清理（MorphOceanAssembler 海岸分支/coastCoord/coastlineWarp*） |

## V2 地形技术文档（forge-1.20.1-47.4.10-mdk/docs/）

| 编号 | 文档 | 位置 | 最后核实 | 说明 |
|---|---|---|---|---|
| D013 | [MDK docs 索引](../forge-1.20.1-47.4.10-mdk/docs/INDEX.md) | forge-.../docs/ | 2026-12-08 | MDK 内第二套 docs 的登记簿 |
| D014 | [PARAMETERS-V2 参数与逐轮修复记录](../forge-1.20.1-47.4.10-mdk/docs/reference/PARAMETERS-V2.md) | forge-.../docs/reference/ | 2026-12-10 | V2 地形常量、§5.x 逐轮修复（含 §5.23~5.28） |
| D015 | [TERRAIN-PRINCIPLES 地形原则](../forge-1.20.1-47.4.10-mdk/docs/reference/TERRAIN-PRINCIPLES.md) | forge-.../docs/reference/ | 2026-12-10 | 借鉴 wegener 的地形设计原则 |
| D016 | [V2-ARCHITECTURE V2 架构](../forge-1.20.1-47.4.10-mdk/docs/reference/V2-ARCHITECTURE.md) | forge-.../docs/reference/ | 2026-12-08 | V2 分层与生产链说明 |
| D017 | [wegener 采纳路线图](../forge-1.20.1-47.4.10-mdk/docs/design/wegener-adoption-roadmap.md) | forge-.../docs/design/ | 2026-12-10 | 参考机制移植顺序 |
| D018 | [V2 vs 参考分层审计](../forge-1.20.1-47.4.10-mdk/docs/design/v2-vs-reference-layer-audit.md) | forge-.../docs/design/ | 2026-12-10 | 逐层对照与缺口 |
| D019 | [V2 大陆形态方案](../forge-1.20.1-47.4.10-mdk/docs/design/v2-continent-morphology-plan.md) | forge-.../docs/design/ | 2026-12-10 | 大陆/岛弧形态设计 |
| D020 | [阶段1 地壳成因方案](../forge-1.20.1-47.4.10-mdk/docs/design/stage1-crust-provenance-plan.md) | forge-.../docs/design/ | 2026-12-10 | 地壳成因链阶段方案 |
| D021 | [阶段2 构造反馈方案](../forge-1.20.1-47.4.10-mdk/docs/design/stage2-tectonic-feedback-plan.md) | forge-.../docs/design/ | 2026-12-08 | 构造反馈闭环方案 |
| D022 | [V2 接入方案](../forge-1.20.1-47.4.10-mdk/docs/design/v2-integration-plan.md) | forge-.../docs/design/ | 2026-12-08 | V2 接入生产的分步计划 |
| D023 | [V2 定位与完整性审计](../forge-1.20.1-47.4.10-mdk/docs/design/v2-position-and-completeness-audit.md) | forge-.../docs/design/ | 2026-12-08 | V2 在架构中的定位与完整度 |
| D024 | [V2 源码清理方案](../forge-1.20.1-47.4.10-mdk/docs/design/v2-source-cleanup-plan.md) | forge-.../docs/design/ | 2026-12-08 | 死代码/重复实现清理计划 |
| D025 | [自我纠错清单](../forge-1.20.1-47.4.10-mdk/docs/design/my-mistakes-selfcheck.md) | forge-.../docs/design/ | 2026-12-08 | 过往错误与检查项 |

## 使用纪律

1. 新文档必须在本表登记（或登记到对应子目录 INDEX 并在本表登记该 INDEX），否则插件判为黑户。
2. `参考/` 由 [`参考/INDEX.md`](../参考/INDEX.md) 独立登记（该目录不进 git）。
3. 文档路径移动时，同步改本表与 `docs/CHANGELOG-DOCS.md`。