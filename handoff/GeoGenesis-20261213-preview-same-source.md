# 独立预览窗口 ↔ 配置屏预览：同源统一记录（2026-12-13）

> 状态：**已实施并提交**（`7cd530f1`，分支 `redesign/terrain-v2`）。
> 本文是当时快照；后续若改 `TerrainPreview` / `PreviewDisplay`，以代码与最新提交为准。

## 一、用户口径

- 两个预览窗口**都是应用层**；运行层是同一个，运行层负责计算，应用层只负责显示。
- 游戏内配置屏的 `PreviewDisplay` 是基准；**独立窗口是错的一方**，不能反过来改游戏内窗口。
- 独立窗口不得自己另造采样器/地形链；必须复用运行层的生产数据。

## 二、改造前的事实（为什么会分裂）

| 维度 | 独立窗口 `TerrainPreview` | 游戏内 `PreviewDisplay` |
|---|---|---|
| 采样 | 恒 `LargeAreaSampler → sampleCellCoarse`（纯噪声，无侵蚀/水文） | 精确档 `ChunkWorkUnit → getChunkCells`（侵蚀 + 水文）；大范围才粗 |
| 参数 | `GeoGenesisConfig.INSTANCE.defaultParams()`（spec 默认值，不读 TOML） | `resolvePreviewParams()`（存档/编辑中的 TOML）+ 世界 profile/morphBase |
| 缓存 | 无磁盘缓存 | `CellCache` + `PreviewDiskCache`（schema 222） |
| LOD | `L` 只改缩放上限，采样管线不变 | `scale > 16` 才切粗档 |

根因：`3bd8001c`（2026-09-11）把 Swing 从 `PreviewWorker`（`sampleCell`/`sampleCellLight` 双路径）
迁到 `LargeAreaSampler`，精确路径被删；之后 2026-11-08 的交接又把独立窗口排除在统一之外。

## 三、本次改动

- `config/GameConfigSnapshot`（新增，main）：
  独立窗口读 `run/config/geogenesis-common.toml`，走 `SPEC.setConfig + buildParams`，
  与游戏内同参数口径；`TerrainProbeConfig` 改为委托，探针 API 不变。
- `client/preview/PreviewCacheKeys`（新增）：
  抽出原 `PreviewDisplay.cacheSchemaHash` 完整公式（参数/配置指纹/水文策略/算法/
  高度剖面/侵蚀开关/后处理位/schema 222），两个窗口共用；`PreviewDisplay` 只保留
  一行委托，缓存键逐位不变。
- `client/preview/TerrainPreview`：
  - 精确档（`scale ≤ 16`）：`CellCache + TerrainPool + TerrainQueue → getChunkCells`，
    与游戏内 `PlanePainter.paintAvailableChunks` 同一条生产链；
  - 大范围档（`scale > 16`）：`ProgressiveSampler.reset(..., false)`，与
    `PlanePainter.paintLargeArea` 同一个类、同一 LOD 阈值；
  - 共享 `PreviewDiskCache`（同 seed + 同 cacheKey），启动读历史、关窗同步落盘；
  - 默认 `scale=1.0`，与游戏内默认 1:1 对齐；`L` 在精确/大范围之间跳转。
- `build.gradle`：`runPreview` 的 `workingDir = run`，使 `config/` 与
  `config/geogenesis/preview_cache` 和游戏内同路径。
- `diagnostics/PreviewSameSourceProbe`（新增）：
  让生产 `TerrainQueue` 跑完后，把 `CellCache` 的 chunk 与 `getChunkCells` 逐字段对拍
  （`e / height / material / terrainType / lakeMask / riverType / riverSurfaceY`）。

## 四、验证

- `compileJava`、`compileDiagnosticsJava`、`verifyBaseCore`、`CONFIG KEY GUARD`：PASS。
- `runPreviewUnifiedProbe`：PASS。
- `runPreview` 冒烟：配置从 `run/config/...` 读取成功；采样线程进入
  `getChunkCells → exactP`。
- `runPreviewSameSourceProbe`：**PREVIEW SAME SOURCE PASS**，256 格逐字段一致；
  `cacheKey=7892635940879530642`、`schema=222`、`firstMismatch=-`。

## 五、已知成本与未做项

- **冷区精确档很慢**：同源探针在 `(0,0)` 实测单个水文 region 首次求解约 30 分钟
  （`region (0,0) 1,831,449ms`），整个窗口 4 个 chunk 约 67 分钟
  （`chunk(1,1) total=4,022,753ms`）。这是游戏内精确预览本来就有的运行层成本，
  本次只是如实继承；**不是本次改造引入的 bug**。大范围档仍快速。
- 未做同 seed/同坐标的截图逐像素对比；数据层已逐字段证明一致，渲染代码照
  `PlanePainter` 同一套映射编写。
- `PreviewSameSourceProbe` 因冷区成本未纳入 `runWorldgenGate`，按需运行。
- 未优化水文 cold solve；若要让精确预览可用，需单独立项处理运行层性能。

## 六、怎么复现 / 使用

```bash
# 独立窗口（默认 1:1 精确档；冷区首屏慢，按 L 切大范围）
gradlew.bat runPreview --args=12345

# 同源守门（冷区会跑完整水文 region，耗时数十分钟；先有热缓存再跑更快）
gradlew.bat runPreviewSameSourceProbe --args="12345,0,0,1"
```

- 大范围档：`L` 键；精确档：`L` 再按一次或滚轮缩放到 `≤16` 块/像素。
- 坡度阴影：`H`；水文叠加：`R`；分辨率：`X`。
