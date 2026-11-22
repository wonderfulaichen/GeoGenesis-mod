# GeoGenesis 交接 — 2026-11-22（阶段三统一基底）

> **性质**：阶段三完成快照。本文记"这一轮改了什么、为什么、留下了什么待办"，
> 现状以 [`docs/`](../docs/README.md) 与最新 git 提交为准。
> 上一阶段见 [阶段二交接](GeoGenesis-20261121-阶段二交接.md)（已按其顶部补记视为历史）。

## 一、一句话结论

阶段三把"大陆多尺度骨架"重新接回高度链的**物理基底**：
`ContinentField.productionShell()` → 连续壳物性（厚度/密度）→ 浮力基底 + 独立 H0；
**任何 `c` 阈值都不划海陆**，海岸线 = 最终高度穿越 `e=0` 的位置。
裁定全文见 [ADR-001](../docs/decisions/ADR-001-岸线由最终高度过零.md)。

## 二、提交与产物

| 提交 | 内容 |
|---|---|
| `56a2970` | `feat(terrain): add unified crust base for phase three`——新增 H0 / 连续壳物性 / 统一基底，A/B 报告与 36000wu 全览 |
| `d6a7706` | `fix(terrain): 大陆多尺度骨架接入连续壳物性，岸线只由最终高度过零决定`——修正职责错配与两个渲染缺陷 |

**关键常量现值**（2026-11-22，以代码为准）：
- `CACHE_SCHEMA_VERSION = 176`（阶段二 168 → 阶段三 169–176 逐步 bump；每次产出变更都有归因）
- `UNIFIED_BUOYANCY_SEA_LEVEL (B0) = 0.103121`、`UNIFIED_E_PER_BUOYANCY = 8.0`
- 陆壳目标物性 `thickness 0.34 / density 0.60`；大陆壳占比窗口 `[-0.55, 0.55]`

## 三、改了什么（大白话）

1. **大陆骨架回来了**：以前大陆场几乎不参与高度，海岸是平滑线；现在核晶格 + 地体 +
   海道 + 四层扭曲 + FBM 的多尺度形状，通过"这里的壳有多厚多轻"进入浮力基底。
2. **类型不再被分布管高度**：以前 `continental01` 既选分布又缩放高度（越权）；
   现在它只说物性，陆地高度由 Morph 类型层做局部形态。
3. **修了两个渲染缺陷**：海洋抬升溢出海面长出的"刀片假岛"；加守护后深海被压成平板。
   现在海床守护只钳抬升、不钳压深。
4. **构造场同源**：`TectonicField` 与统一基底用同一份 `TerrainParams`，
   "板块陆洋属性"和"基底大陆性"不再来自两套大陆场。

## 四、验证

- `compileJava` / `compileDiagnosticsJava` / `verifyBaseCore --offline` PASS（核心独立编译）
- `runTectonicTrendProbe` / `runVolcanoShapeProbe` / `runOceanFeaturesProbe` /
  `runPlateKinematicsGateProbe` 全 **ALL PASS**
- `runWorldgenGate --offline --continue`：仅 `runP1CellRenderProbe` 固定 SHA 红
  （地形产出按计划改变，门槛未动）；之前的 Centerline / Lifecycle 两项这次通过
- 生产渲染图：[P1 局部](../build/phase3-unified-base-final/p1-window-production.png)、
  [36000wu 全局](../build/phase3-unified-base-final/global-final2/world-overview.png)
  （`build/` 不进版本库，图在生成它的机器上）

## 五、待办 / 口径

- 全局图陆地约 39%（目标 36%）、大陆间狭长海道偏多。**按用户 2026-11-22 口径：
  "做游戏地形不是模拟软件，尺度服从游戏性"，不追求与阶段二旧图逐项一致。**
- 阶段四（逐种构造响应：碰撞造山 → 俯冲 → 张裂 → 走滑，一次一种 + 生产路径 A/B 图）
  待用户下达开工指令。
- 水文、海洋细类、海岸 5 类本阶段一律未动。
