# forge-.../docs/ —— V2 地形技术文档登记簿

> 本文件是 MDK 内 `docs/` 的唯一登记簿。本目录是 V2 地形重设计的技术文档区，
> 与仓库根 [`docs/`](../../docs/README.md) 并存：根 `docs/` 管项目级文档宪章与
> 全仓地图，本目录管 V2 地形链的专项技术资料。
> 分类：reference=是什么（参数/纪律） / design=为什么（方案/审计，多为历史）。

## 现行文档（✅）

| 编号 | 文档 | 内容 | 状态 |
|---|---|---|---|
| M-D01 | [reference/PARAMETERS-V2.md](reference/PARAMETERS-V2.md) | V2 地形参数登记：世界尺度/地壳/构造/地貌/类型映射；§5.15 逐轮修复记录；缓存身份以文末为准 | ✅ 现行（数值以代码为准） |
| M-D02 | [reference/TERRAIN-PRINCIPLES.md](reference/TERRAIN-PRINCIPLES.md) | 地形工程纪律（借鉴 wegener 原则，改写为本项目事故与现状） | ✅ 现行 |

## 历史/部分有效（🕘 / ⚠）

| 编号 | 文档 | 内容 | 状态 |
|---|---|---|---|
| M-H01 | [reference/V2-ARCHITECTURE.md](reference/V2-ARCHITECTURE.md) | 旧 tile 后处理链架构（类已归档） | ⚠ 部分失效：仅作历史背景，现行见 M-D01 §5.12 + 根 AGENTS.md |
| M-H02 | [design/my-mistakes-selfcheck.md](design/my-mistakes-selfcheck.md) | 开发过程自查笔记 | 🕘 历史快照 |
| M-H03 | [design/wegener-adoption-roadmap.md](design/wegener-adoption-roadmap.md) | Wegener 借鉴路线图 | 🕘 历史快照 |
| M-H04 | [design/v2-continent-morphology-plan.md](design/v2-continent-morphology-plan.md) | V2 大陆形态改造方案（借鉴 wegener） | 🕘 历史方案 |
| M-H05 | [design/v2-integration-plan.md](design/v2-integration-plan.md) | V2 整体层接入生产链技术方案 | 🕘 历史方案 |
| M-H06 | [design/stage1-crust-provenance-plan.md](design/stage1-crust-provenance-plan.md) | 阶段 1 地壳成因链方案 | 🕘 历史方案 |
| M-H07 | [design/stage2-tectonic-feedback-plan.md](design/stage2-tectonic-feedback-plan.md) | 阶段 2 构造反馈方案 | 🕘 历史方案 |
| M-H08 | [design/v2-position-and-completeness-audit.md](design/v2-position-and-completeness-audit.md) | V2 定位与完善度评估 | 🕘 历史审计 |
| M-H09 | [design/v2-vs-reference-layer-audit.md](design/v2-vs-reference-layer-audit.md) | V2 vs 参考项目分层对照 | 🕘 历史审计 |
| M-H10 | [design/v2-source-cleanup-plan.md](design/v2-source-cleanup-plan.md) | V2 源集整理方案 | 🕘 历史方案 |

## 纪律

- 新增文档在此登记，改动现行文档须同步核实文内"缓存身份/日期"。
- 本目录文档枚举（12 份：2 现行 + 10 历史）于 2026-12-08 对照文件清单核实。
- 全仓地图与状态词表见根 [`docs/README.md`](../../docs/README.md)。
