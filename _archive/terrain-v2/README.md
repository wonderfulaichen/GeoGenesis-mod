# terrain-v2 归档说明

这里不是物理移动的源码副本：Mimosa 禁止通过 Bash 移动 `.java` 源文件，因此这些被取代的
V2 类仍留在 `forge-1.20.1-47.4.10-mdk/src/v2/java/com/geogenesis/worldgen/terrain/v2/`，
但已被 `build.gradle` 的 `v2ArchivedSources` **从 V2 源集编译中排除**，不再参与任何构建、
预览或门禁。保留文件只为设计历史追溯。

> ★ **当前活着的 15 个文件清单、数据流、必知的坑 → 见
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

## 整理守则

1. 归档 = 加入 `v2ArchivedSources` + 从 `build.gradle` 删除对应 run 任务
2. **归档前后出图 SHA 必须一致**（只做代码组织，不改地形逻辑）
3. 新文件先确认是否已有文件能承担 —— 本目录曾堆到 78 个文件只有 15 个在跑
