# terrain-v2 归档说明

2026-12-25 批次 B-3 起，被取代的 V2 类已**物理移出源码树**，统一存放在本目录的
[`src/`](src/) 下（74 个文件，保留原文件名）。`forge-1.20.1-47.4.10-mdk/src/v2/java/com/geogenesis/worldgen/terrain/v2/`
仅保留 **8 个生产类**：`V2ArcIslandFields`、`V2ContinentLobe`、`V2ContinentLobeFields`、
`V2HotspotIslandFields`、`V2InfiniteCrustField`、`V2InfiniteTerrain`、`V2InfiniteUpliftField`、
`V2ReferencePlanet`。归档文件不参与任何构建、预览或门禁。

> ★ **当前活着的 8 个生产文件清单、数据流、必知的坑 → 见
> [`docs/reference/V2-ARCHITECTURE.md`](../../forge-1.20.1-47.4.10-mdk/docs/reference/V2-ARCHITECTURE.md)**（唯一事实来源）。
> 本文只记录"哪些被归档、被谁取代"。

---

## 第一批：重复板块骨架（2026-12-02）

- 重复板块骨架：`V2PlateField`、`PlateCandidate`、`PlateEdge`、`PlateEdgeSet`、
  `PlateJunction`、`PlatePair`、`V2PlateTopology`、`BoundaryKinematics`、
  `V2BoundaryModeAllocator`、`V2PlateCrustField`、`V2PlatePalette`。
- 依赖上述骨架的旧响应原型：`V2OrogenicResponseField`、`V2SubductionField`、
  `V2DivergenceResponseField`、`V2TectonicHeightField`。
- 旧预览/检查：`V2PlatePreview`、`V2BoundaryPreview`、`V2CrustPreview`、
  `V2BaseHeightPreview`、`V2OrogenicResponsePreview`、`V2SubductionPreview`、
  `V2DivergenceResponsePreview`、`V2TectonicCompositePreview`、
  `V2PlateContractCheck`、`V2PlateKinematicsCheck`、`V2CrustContractCheck`、
  `V2BaseHeightContractCheck`、`V2OrogenicResponseContractCheck`、
  `V2SubductionContractCheck`、`V2DivergenceResponseContractCheck`、
  `V2TectonicCompositeContractCheck`、`V2PreviewDraw`。

**替代关系**：板块骨架唯一实现改为生产
`src/main/java/com/geogenesis/worldgen/terrain/TectonicField.java`；
`V2InfiniteUpliftField` 消费其 `sample()` 连续场。

---

## 第二批：平行候选 / 遗留（2026-12-03 源集整理）

> 背景：v2 源集共 78 个文件，46 个参与编译，但只有 15 个在运行时路径上。
> 本批归档的是"与 Infinite 链重复或被其取代"的 31 个文件。

### 基底候选 —— 活的是 `V2InfiniteTerrain.baseElevation()`
| 归档文件 | 被谁取代 |
|---|---|
| `V2BandedBaseField` | `V2InfiniteTerrain.baseElevation()`（4 段 smoothstep） |
| `V2BaseHeightField` | 同上 |
| `V2BackgroundReliefField` | 已内联为 `baseElevation` 的 interior/basin 噪声项 |

### 大陆核候选 —— 活的是 `V2ContinentLobeFields`
| 归档文件 | 被谁取代 |
|---|---|
| `V2ContinentCoreField` | `V2ContinentLobeFields` + `V2ContinentLobe`（复合瓣） |

### 地壳候选 —— 活的是 `V2InfiniteCrustField`
| 归档文件 | 被谁取代 |
|---|---|
| `V2CrustField` | `V2InfiniteCrustField`（接复合瓣大陆） |

### 侵蚀 / 粗糙度候选
| 归档文件 | 被谁取代 |
|---|---|
| `V2DropletErosion` | `V2ReferenceErosion`（当前唯一侵蚀实现） |
| `V2RoughnessField` | 已内联为 `V2InfiniteTerrain.height()` 的 ridged 调制 |

### 参考链候选 —— tile 版已内联
| 归档文件 | 被谁取代 |
|---|---|
| `V2ReferenceElevation` | `V2InfiniteTerrain.height()` |
| `V2ReferencePostProcess` | `V2InfiniteTileTerrain` 内的后处理序列 |

### 小工具（无运行时引用）
`V2FieldSamples`、`V2ScalarField`、`V2MetreToE`

### 对应探针 / 预览 / 校验
`V2BandProbe`、`V2BaseGradientProbe`、`V2CoreCoverageCheck`、`V2CoreMarginProbe`、
`V2CrustFieldPreview`、`V2DiscontinuityProbe`、`V2DropletErosionProbe`、
`V2FieldContractCheck`、`V2InfiniteCrustProbe`、`V2InfiniteTerrainProbe`、
`V2InfiniteTileProbe`、`V2MetreMappingCheck`、`V2NoiseParityProbe`、
`V2PlateScalePreview`、`V2PngPreview`、`V2ReferenceElevationProbe`、
`V2ReferenceParityProbe`、`V2ReferenceShapePreview`、`V2TectonicPairContractCheck`

**对应 Gradle 任务已一并删除**（指向已归档类会 ClassNotFound）。

---

## 第三批：2026-12-25 批次 B-3 移出源码树

本批把源码树中所有不再参与编译的 V2 文件物理归档到本目录 [`src/`](src/)，共 74 个：

- 上述第一、二批列出的 66 个历史归档文件；
- 7 个此前仍在 `v2Preview` 源集编译、但无生产/诊断引用的辅助类：
  `V2PreviewFrame`、`V2PreviewMetadata`、`V2PreviewOutput`、`V2PreviewPainting`、
  `V2ReferenceCoastal`、`V2ReferenceErosion`、`V2ZeroContour`；
- 1 个 4 行迁移占位：`V2HotspotChainField`（v2 版；现行 `V2HotspotChainField` 在 `src/main`）。

`build.gradle` 已删除 `v2ArchivedSources` 排除清单与 `v2Preview` 的归档排除；
`verifyV2ParameterRegistry` / `verifyV2Purity` 直接扫描 `src/v2/java` 剩余的 8 个生产类。
行为零变化（`verifyV2`、P1 三 SHA 与 V2 `deltaSha` 不变）。

---

## 整理守则

1. 归档 = 把文件 `git mv` 到 `_archive/terrain-v2/src/`，并同步 `build.gradle` / 本文 / `V2-ARCHITECTURE.md`
2. **归档前后出图 SHA 必须一致**（只做代码组织，不改地形逻辑）
3. 新文件先确认是否已有文件能承担 —— 本目录曾堆到 78 个文件只有 15 个在跑

---

## 第三批：legacy-320 旧地壳模型诊断（2026-12-25）

`CrustField.of` / `oceanLocalDelta` / `OCEAN_PLATEAU_MODEL` 旧米制平台模型已随
legacy-320 分支删除；依赖它的 7 个诊断同步移出源码树、对应 `build.gradle` 任务已删除：

- `CrustFieldProbe`、`FieldAnomalyProbe`、`OceanABProbe`、`OceanLayerProbe`、
  `RidgeDecomposeProbe`、`RidgeDotProbe`、`RidgeViewProbe`。

**替代关系**：现行海洋局部层由 `CrustField.oceanLocalDeltaV2` + `OceanFeatures`
（`runV2OceanComponentProbe` / `runOceanFeaturesProbe` / `runV2EnvelopeLayoutProbe` 等）观测。
