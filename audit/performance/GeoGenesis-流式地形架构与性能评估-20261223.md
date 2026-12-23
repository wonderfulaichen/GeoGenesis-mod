---
状态: 现行评估（2026-12-23 实测；数值随代码变化，以探针重跑为准）
建立: 2026-12-23
最后核实: 2026-12-23
---

# GeoGenesis 流式地形架构与性能评估（2026-12-23）

> 触发：用户问「现在模组的设计结构足够支撑软件级流式地形建模吗？不想再出现刚才说的人为痕迹/设计错误」。
> 本文件只记录实测数字、结构判断与后续路线；实现细节以 R010 / R009 / R005 / R006 为准。

## 一、性能实测（SCHEMA 230 默认，R010 P0–P3 后）

### 1.1 tile 分段（`runTileStageProbe`，4 个相邻 48wu tile）

| 项 | 数值 |
|---|---|
| `ProcessContext` 初始化（含 V2 标定） | ≈ 4,998 ms（CPU 2,031 ms） |
| 首 tile build | 2,152 ms（input 1,020 / kernel 907），alloc 142 MB |
| 后续 tile build | ≈ 1,086 ms（input 243 / kernel 710），alloc 30 MB |
| 4 tile 平均 | input 466 ms / kernel 619 ms / build 1,230 ms |

### 1.2 整链（`runFullChainProbe`，seed 9139912035078620160，chunk 2811,-258，5×5 = 25 chunks）

| 项 | 数值 |
|---|---|
| 冷启动总耗时 | **39,413 ms** |
| 首 chunk | sample 267 ms / extract 1,120 ms / **hydro 37,513 ms** |
| 25 chunk 平均 | sample 20.8 ms / extract 54.5 ms / **hydro 1,501 ms** |
| hydro region 日志 | (87,-9) 25,018 ms；(88,-9) 5,644 ms；(87,-8) 5,168 ms；(88,-8) 1,638 ms |
| 热缓存重读 | 0 ms（chunk cache hit path） |

结论：**当前最大瓶颈是水文 region 首次求解（冷启动 25s 级别 → 首 chunk 39s）**；B 采样与 P tile 侵蚀不是首要瓶颈。
`runTerrainNaturalnessProbe`（3 种子 × 2 海岸窗口 ≈ 14.6k 样点）整任务约 65–75s，也说明逐点 B 采样 + 多种子标定在预览/诊断场景仍偏重。

## 二、结构判断：够不够「软件级流式地形建模」？

**结论：够支撑「无限流式管线」骨架，但还不够「软件级地形建模系统」。**
P0–P3 已消除最危险的一类「固定海岸模板/固定地板/硬钳制」错误，但仍不是一张干净统一的节点式高度场流水线；
如果继续在现有结构上零散加阈值，同类痕迹仍会复发。

### 2.1 已经扎实的部分（应保留）

1. B 高度是纯函数（seed + 坐标），可无限按需采样；`CellGenerator` 与 `ProcessContext` 共享同一份 `BaseWorldSampler`。
2. P 层 tile-local 确定性侵蚀 + owner/halo + `ProcessRuntime` 预算/缓存；预览与实机共用 `getChunkCells`。
3. `SurfaceTile` 统一共享环境，材料/风蚀/海岸驱动挂同一投影。
4. R010 后高度链连续：C¹ 自由基面、斜率积分 `HeightCurve`、6-octave 域扭曲起伏、入海逐步衰减、高度派生海陆权重、内海软地板、按最终 e 的海床守护。
5. 门禁：`verifyBaseCore`、P1 冻结资产、R010 P3 多种子自然度探针、`runWorldgenGate`（33 任务）。

### 2.2 结构性缺口（按严重度）

1. **高度仍以 e 为事实单位，阈值散落各模块**
   仍有 `HeightCurve ±0.12`、`ErosionEngine seaAtten 0.08/0.92`、`CoastalDrivers SHORE_BAND_BLOCKS=6`、
   `SEABED_MARGIN=0.02`、`morphGate 0.45/1.05`、`seaFloor shift−0.02`、`FREE_COAST_C=0.56` 等固定 e/raw 常量。
   单个都连续，但一旦改高度曲线/尺度就可能重新变成固定带。需要 central `TerrainScale`/单位契约，禁止高度路径新增散落魔法阈值。
2. **地质基底仍是混合来源**
   高度/陆壳权重来自 V2，但年龄/密度/岩性等 `CrustPropertyField` 仍来自生产链；海洋特征与岩性尚未完全由 V2 陆壳/洋壳成因链统一派生。
3. **过程链分段单向，不是完整耦合模拟**
   B → 侵蚀 → 水文 → 表面材料/风蚀顺序执行；水文不反馈侵蚀；侵蚀液滴寿命 20/30/20 步，终端泥沙大多丢弃（已有账本 ~91%）；
   tile 接缝靠 halo + legacy blend，不是严格局部算子无缝证明；W4 海岸驱动是只读驱动而非完整水动力场。
4. **流式性能未达软件级**
   水文 region 首次求解 25s/首 chunk 39s，且无粗网格预计算/LOD、无面向 chunk 的异步预算/预热（当前 has `schedulePreheat` 但在默认 namespace 下可能不启用）；
   B 采样逐点成本偏高；tile 首块 2.15s、后续 1.09s/48wu tile；缺少按 chunk 的延迟 SLO 与性能门禁。
5. **门禁偏 B 层**
   P3 只检查 B 高度几何；P 层侵蚀衰减、泥沙账本、水文/材料、tile 接缝未进门禁；`ProcessRuntimeCheck` 尚未纳入 `runWorldgenGate`。

## 三、推荐路线

1. **（先）水文 region 求解性能**：分段计时定位 25s 去向（B 采样 / D8 / 湖泊 / 骨架 / 缓存等待），优先粗网格缓存、按需降采样、异步预热/预算；目标首 chunk 不再出现 30s 级卡顿。
2. **门禁补全**：`ProcessRuntimeCheck` 纳入 gate；P3 扩展 P 层（入海衰减、海床输入、tile 接缝）与账本；加性能预算探针。
3. **单位与阈值收口**：central `TerrainScale`/阈值表；逐步把 V2 之外的岩性与年龄统一到 V2 来源；禁止新增散落 e 常量。
4. **过程耦合深化**：泥沙长期输运/守恒、侵蚀↔水文反馈、tile 接缝不变量；在现有 `ErosionEngine`/`HydrologyPipeline` 上演进，不另造引擎。
