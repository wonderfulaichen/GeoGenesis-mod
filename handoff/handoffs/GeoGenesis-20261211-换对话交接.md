---
编号: HANDOFF-20261211
状态: 现行
建立: 2026-12-11
最后核实: 2026-12-11
---

# 换对话交接（2026-12-11）

## Task
继续 GeoGenesis（Minecraft Forge 1.20.1 模组）的 V2 地形开发。分支 `redesign/terrain-v2`，最新提交 `01dcc64a`（已推送）。当前没有半成品改动；下一项从 `audit/reference/GeoGenesis-参考项目缺口清单-20261210.md` 的候选批次里挑（推荐先做 A 地表水细类的「池塘」），或先实机验收当前 217 版本。

## Context
- 项目是"纯 Java 世界核心 + 流式运行层 + MC 应用层"三层架构，V2 地形链为
  `MorphTerrainSampler → V2BaseProvider → V2InfiniteTerrain(ramp/shelfRelief/bankFloor)
  → V2InfiniteCrustField(crust/lobeValue/bankValueAt/shelfMaskAt) → V2ContinentLobeFields(统一陆块场)`。
- 2026-12-10~11 这一轮完成了：浅滩剪枝硬断崖修复 + 外缘自然化、热点链去规则化、
  **陆块场统一**（热点/弧岛并入同一合成）、陆架桥、参考库物理分类、项目清理（36GB→7.66GB）。
- 缓存身份：`PreviewDisplay.CACHE_SCHEMA_VERSION = 217`，`ProcessContext |base=v2-envelope-37`。
- 门禁：`verifyV2` 全 PASS、`runP1CellRenderProbe` PASS（landCellSha `42899fb8…`）。

## 必读文档（按顺序）
1. `AGENTS.md` — 项目规则、硬约束、用户规则（最高优先级）
2. `audit/geology/GeoGenesis-需求对齐基线-20261121.md` — 唯一需求口径
3. `docs/reference/HYDROLOGY.md` — 水文唯一事实源
4. `forge-1.20.1-47.4.10-mdk/docs/reference/PARAMETERS-V2.md` — 参数与逐轮修复（§5.23~5.28 是本轮）
5. `audit/reference/GeoGenesis-参考项目缺口清单-20261210.md` — 下一步候选与优先级
6. `docs/INDEX.md`（文档库插件登记簿）· `docs/PROJECT-LAYOUT.md`（清理后目录地图）

## 用户工作方式（硬规则，必须遵守）
1. **看图发现的问题**：先用诊断探针**找准图中位置**→**查清病因（数值闭合）**→ 把「位置+病因+证据」汇报 → **用户确认后才改代码**。多次强调，违反会被严厉纠正。
2. **先案后码**：复杂改动先出技术方案，等确认再编码；简单具体指令直接执行。
3. **不要频繁问**：能自行判断的自行判断；只在真正的取舍（有明确不同后果、需要业务偏好）时问。
4. **回复一律中文**；代码/标识符保持原文。
5. **不新建方块/物品**；一切只用原版内容或删自研代码。
6. **渲染=实机**：预览出图必须走生产路径，否则不可作为验收依据。
7. **改地形产出必须升缓存**（CACHE_SCHEMA_VERSION + `v2-envelope-*`），并与用户认可的标准图对拍。
8. **用户说「提交/推送」才提交/推送**；提交信息中文用 `git commit -F file`（UTF-8）。

## Current state
- 工作区干净，无未提交改动；分支领先 origin 0（已同步）。
- 最近 13 轮改动摘要（详见 PARAMETERS-V2 §5.24~§5.28 与 `handoff/handoffs/GeoGenesis-20261208-V2自然过渡交接.md`）：
  1. 海洋大形：热点链 + 岛弧链峰出水 + 洋中脊连续化（distRaw/convRaw）
  2. 岛架带宽固定 180~420 格；热点/弧岛统一为「小型陆块尺寸类」；环礁（外盘−内海负瓣）
  3. 浅滩剪枝硬断崖修复（`bankPruneReach` 含带保守上界；环礁不再写死 extent）+ 外缘自然化（`bankEdgeWarp` 620/266 格、±0.34 带）
  4. 热点链去规则化：格心 ±0.4 格距抖动、每座岛按自身位置板速 3 次固定点迭代（链弯曲）、逐段间距抖动、横向散布 ±0.15 链距
  5. **陆块场统一**：`V2HotspotIslandFields`/`V2ArcIslandFields` 实现 `V2ContinentLobeFields.WorldLobeSource`，与大陆/群岛共用同一 `value(lx,lz,wx,wz)`（top-two smoothMax、内海 `SEA_DEPTH=0.32`、海床下限）；删除 `lobeValue` 的 `max(land, isl×海洋门控)`；`bankValueAt` 统一 smoothMax
  6. **陆架桥**：`shelfMaskAt`（统一场尾部邻近度 raw∈[-0.20,-0.02]，~300 格）+ `bankFloor` 两层地板（`SHELF_BRIDGE_FLOOR_M=-900/260`，岛平台 −380±500）⇒ 岛—陆之间 −4465m→−1517/−1020/−967 连续海槛
  7. 参考库物理分类 + INDEX + 文档库插件入口 `docs/INDEX.md` + 项目清理（A+B 释放 26.34GB；旧测试存档删除 2.6GB）
- 出图：`build/v2-envelope/hotspot-chain-33/`（当前标准窗口 16000wu）、`build/v2-content/compare-adjacency-20261210.png`
- 诊断工具：`V2ShelfTransectProbe`（沿线 c/bank/baseM/Y + 三路分解）、`V2EnvelopeLayoutProbe`（出图）、`V2ContentOverlayProbe`（三类岛叠加）、`debugBankTrace/debugBankParts/debugContinentValue/debugHotspotValue/debugArcValue`

## What was tried（避免重走）
- 给 bank `edgeDistance` 加噪声扭曲（bankEdgeWarp）单独做 → 只解决"椭圆直边"，**解决不了剪枝盒硬断崖**；必须先修 `bankPruneReach`。
- 把陆架桥一次做到 480 格 → 全图浅滩过宽（用户不接受），收窄到 ~300 格才合理。
- 热点链只改格心抖动/间距 → 链仍直；必须逐点重采样板速（wegener `hotspotSite` 思路）。
- 环礁内海曾用独立 0.62 系数 → 统一后改用 `SEA_DEPTH=0.32` + 瓣 `refR×0.5` 补深。

## Decisions
- 板块骨架只借 `参考/terrain/planet-simulation`（用户 2026-11-14 裁定）；wegener 只借**地貌细类机制**，不借板块骨架。
- 岛屿/群岛/热点/弧岛必须**同一套生成机制**（用户明确纠正："做成小号大陆≠独立场"）。
- 兼容性优先：允许历史快照（`handoff/**`、`_archive/**`、`analysis/archive/**`）保留旧路径，不追改。
- 删除类操作（构建实验、存档、缓存）必须先给清单/分级，用户确认后执行；删除清单留痕 `build/_oneoff-archive/deleted-*.txt`。

## Acceptance criteria（下一步任务）
- [ ] 新内容有探针/出图证据（生产路径），并说明位置与病因（若为修 bug）
- [ ] `verifyV2` + `runP1CellRenderProbe` 通过；地壳/海陆逐位不变（若只改高度层）
- [ ] 地形产出改动 → 升 `CACHE_SCHEMA_VERSION` / `v2-envelope-*` 并与标准图对拍
- [ ] 文档同步：`PARAMETERS-V2` 新 §、`handoff/` 轮次、`CHANGELOG-DOCS`（结构变更时）
- [ ] 用户看图确认后才提交/推送

## Constraints
- 禁止硬编码密钥；禁止新建方块/物品；禁止用非生产路径渲染当验收。
- 不要物理移动被文档硬引用的现行参考源（已分类完成，路径稳定）。
- `handoff/attachments`（976MB）已被 git 跟踪，**不要删除/改写历史**。
- 探针带判据必须 `System.exit(非零)`；不要写死探针数量。
- 缓存版本、参数值等易变数字以代码常量为准，文档只写"以代码为准"。

## 下一步候选（缺口清单 §三）
- **A 地表水细类**（推荐先「池塘」最小可验收）→ B 海岸 5 类 + 海蚀形态 → C 深层洞穴 → D 地热/熔岩流。
- 可选：热点 `HS_GRID` 11000→更小让热点链更常见；岛弧链也按边界曲率去规则化。
