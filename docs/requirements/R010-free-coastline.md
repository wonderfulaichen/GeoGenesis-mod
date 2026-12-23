---
编号: R010
状态: ✅ 默认已切自由海岸 + 剖面浅台修正（2026-12-23；旧固定海岸保留 `-Dgeogenesis.freeCoast=false` 作 A/B/回滚臂）
建立: 2026-12-23
最后核实: 2026-12-23
---

# R010 自由海岸线：删除固定海岸锚/浅滩地板

> **用户裁定（2026-12-23 原话）**：
> 「不行，这完全不自然啊。不应该存在真的海岸线，现实里面的海岸线其实就是按海平面填水去定的海岸线。
> 你这感觉就是有代码弄了人为限制。请把关于地形的相关代码都检查一遍，水文也是，因为会改变地形。」

## 一、审计结论（含 `src/v2` 与水文）

### 1. 直接进入生产高度的“人为海岸线”

| 位置 | 作用 | 状态 |
|---|---|---|
| `src/v2/.../V2InfiniteTerrain.java:398-409` `ramp(c)` | 把大陆值 `c` 固定映射为 `深海 −4500m → 陆架 −900m → 海岸 +40m → 内陆 +560m`；海岸锚 `COAST_C=0.56` | **生产 v2-512 默认路径**；海岸线= c 等值线 + 固定剖面 |
| `V2InfiniteTerrain.java:361-383` `bankFloor()` | 按 `shelfMaskAt/bankValueAt` 把岛/陆外围海床抬到固定浅滩地板 `−880m/−380m`，硬上限 `−200/−80m` | **生产**；平坦浅台/桌面边来源 |
| `V2InfiniteTerrain.java:342-350` `shelfRelief()` | 只在固定陆架带加 ±420m 纹理 | **生产**；作用于固定陆架 |
| `V2BaseProvider.java:166-174` `toE()` | 海侧按 `7358m→0.32e` 标定，但 `ramp` 深海只到 `−4500m` → 实际只到 `≈−0.196e`（Y≈38） | **生产**；深海被压浅、水线斜率差 4.7 倍 |
| `MorphTerrainSampler.java:569-580` 海床守护 | `headroomToSea=max(0,-base.eBase()-0.02)`；用 `baseE` 而非最终 `e` 钳制正向海底增量 | **生产**；近岸平等值线平顶/浅环 |

### 2. 死代码 / 不进入当前高度，但需清理防回流

- `MorphOceanAssembler` 的三段海岸 `coastalProfile`、`cliffFactor`、`worldDistToCoast`、`cpShore≈0.444`、`COAST_RAMP_WU=200`、`shoreWidthWU/shoreShape/oceanDetail/shallowDetail/oceanBlocks`：
  已被 `withUnifiedHeight(this::sampleE)` 旁路（`heightBlocks/e` 直接返回最终 e），当前不改高度；
  但任何绕过绑定的新调用点会立刻恢复独立海岸模板。
- `Cell.coastCoord = (continent+1)/2`（`MorphTerrainSampler.java:668`）：被传入 `CellGenerator.classifyTerrain`，
  但该形参在方法体内**完全未使用**；独立海岸字段已死。
- `TerrainParams.coastlineWarpAmp/Scale/Octaves/...`：全仓无生产读取（假旋钮）。
- `V2ReferenceCoastal` 的整网格海岸清理（removeSpecks/fillInlandSeas/carveCoastalLandforms/applyNearShoreShelf）：
  只在 `V2InfiniteTileTerrain` 预览/探针路径，不进生产 chunk 高度。

### 3. 水文

- `GeoGenesisGenerator.fillTerrainColumn:1274-1277`：`groundY < seaLevel` 就灌海；
- `GeoGenesisTerrain.writeSurfaceWater:638`：`originalGroundY <= seaLevel` 判海；
- `ModelHydrologyProvider` 的 `shoreHit` 是**湖口/河道岸边**归属，不是海岸线雕刻；
- `WindowOutlets` / `DeterministicSkeleton` / `WaterSurfaceUnifier` 均按地形高度判海。
⇒ **水文没有独立海岸线**；它只是雕刻被地形基底给定形状的地面。

## 二、实验臂（默认关）

- 开关：`V2InfiniteTerrain.FREE_COAST` **默认开**；`-Dgeogenesis.freeCoast=false`
  保留旧固定海岸臂（A/B/回滚）。
- 打开后：
  1. 旁路 `ramp(c)` 固定锚点与 `bankFloor/shelfRelief` 浅滩地板；
  2. 基面高度 = 两段线性 `(c=0, −7358m) → (c=0.56, 0m) → (c=1, +560m)`
     + e 空间独立多尺度起伏（4000/1200/300 块，±0.18/0.07/0.025e）；
  3. 海水仍按现有 `groundY < seaLevel` 灌注；海岸线只是高度场与 0m 的交点。
- 缓存隔离：`ProcessContext.baseIdentity` 固定写入 `|coast=free|anchored`；
  `PreviewCacheKeys` post 位 `256L`（free）；`SCHEMA_VERSION` 升 `228`。
- **2026-12-23 用户剖面反馈修正**：`HeightCurve.COAST_SLOPE_BAND_E` 0.10→0.02。
  旧 0.10e 过渡带内 `slope` 从 127 抬向 413，`dY/de` 多出负项，在 e≈−0.05 处
  比海侧斜率还低 ⇒ 沿岸固定宽浅台（剖面 dY 突然降到 0.2~0.4 格/wu）。
  收窄后剖面恢复为海岸折点 + 正常海坡（dY≈−0.9~−1.2）；海岸仍由高度场 0 穿越。
  独立起伏改在 **e 空间**（4000/1200/300 块，0.18/0.07/0.025e）；旧版按米加，
  海侧被 `7358m→0.32e` 压缩 4.7 倍 ⇒ 海床几乎无起伏、岸线仍贴 c≈0.55。
  现在剖面海岸 c 在 0.548~0.611 变化，不再固定。
- 默认产出切换：`deltaSha` 旧臂 `05636248…` → 自由海岸 `b53921f1…`（227）；
  228 后自由海岸为 `29f22710…`，旧臂为 `a84be80c…`（band 修正对两臂都生效）。
- 228 验证：`runWorldgenGate` **PASS**（9m15s，32 任务）、`verifyBaseCore` PASS（核心 171 文件/白名单 66）、
  `verifyV2Purity` PASS。

## 三、A/B 结果（同 seed / 同窗口 / 仅开关不同）

- seed `9139912035078620160`，窗口 block `(-23830,-8736)`（剖面修正后岸线东移，改用此窗），`192×192`，`getChunkCells` 生产链（含水文）。
- 高度范围（228）：A（关）`52.1~147.2`；B（开）`36.1~153.7`（旧臂海面下仅 11 格且大片浅青；自由臂海床可到 36 格深）。
- 第二窗口（群岛/浅滩岸，block `(-16320,-12480)`）：
  - A（关）高度 `53.2~149.7`（海面下只有约 10 格：bankFloor 把宽平浅滩抬住）；
  - B（开）高度 `25.7~144.6`（海床约 37 格深，随高度场自由起伏；岸线更碎）。
- 图：两窗口 ELEVATION A/B（228 修正后）已在 artifact
  `http://127.0.0.1:3425/a/ps5lm3rooleiushuqhur4v3kti/`；本地
  `build/coastal-process/{preview-off,preview-free,preview2-off,preview2-free}/`。
- 默认产出：自由海岸 `deltaSha=b53921f1…`；旧臂 `-Dgeogenesis.freeCoast=false` 仍
  `05636248…`；`verifyV2Purity` PASS；`runWorldgenGate` **PASS**（8m27s，含 P1/PlateKinematics/
  Volcano/OceanFeatures/Biome/Structure/CoastalDriver 等 32 任务），`verifyBaseCore` PASS。

## 三·补、剖面证据（2026-12-23 用户要求多位置剖面）

`runFreeCoastProfileProbe -PprobeArgs=-8200,-8060,-6300,-6160,20`，第二窗口 8 条 z 剖面（x 步长 1）：

| 指标 | 修正前（band 0.10 + 米制起伏） | 修正后（band 0.02 + e 空间起伏） |
|---|---|---|
| 海岸处 `landW(c)` 分布 | 0.537 ~ 0.567（几乎钉在 0.55） | 0.548 ~ 0.611（随剖面变化） |
| `e≈−0.05` 处 `dY`（格/wu） | −0.19 ~ −0.88（最小明显变平） | −0.33 ~ −1.26（恢复连续海坡，河口岸除外） |
| `Y 55~63` 浅水带宽度 | 4~22 px（在平坦区被拉宽） | 6~20 px（仅河口/湾头变宽） |
| 浅台视觉 | 沿岸固定宽浅色带 | 浅带窄、宽度随岸形变化，外海显著更深 |

说明：`landW(c)` 仍集中在 0.55 附近，是因为 c 仍是大陆骨架；但海岸 x 不再由 c 等值线决定，
而是 `ramp(c)+reliefE = 0` 的交点，所以同一 c 在不同位置可落在海或陆。

## 四、待用户裁定后（切默认时）

- [x] 1. `FREE_COAST` 默认改开（旧 `ramp/bankFloor/shelfRelief` 保留在 `-Dgeogenesis.freeCoast=false` 臂）；
- [x] 2. 升 `SCHEMA_VERSION=227`、identity 写 `|coast=free|anchored`；
- [x] 3. `runWorldgenGate` PASS（227：8m27s；228：9m15s）+ `verifyBaseCore`/`verifyV2Purity` PASS；P1 冻结资产未受影响；
- [ ] 4. 清理 `MorphOceanAssembler` 退役海岸分支（保留按高度分类）、`coastCoord`、`coastlineWarp*` 死参数；
- [ ] 5. 处理 `V2ContinentLobeFields` 的 `seaFloor` 固定内海地板与 `MorphTerrainSampler` 的海床守护（改为按最终 e 的余量）；
- [ ] 6. 用户实机/生产图复核后再宣布验收；W4 四窗口 A/B 需在新 B 基线上重出。
