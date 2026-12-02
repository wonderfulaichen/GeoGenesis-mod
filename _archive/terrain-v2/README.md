# terrain-v2 归档说明（2026-12-02）

这里不是物理移动的源码副本：Mimosa 禁止通过 Bash 移动 `.java` 源文件，因此这些被取代的
V2 类仍留在 `forge-1.20.1-47.4.10-mdk/src/v2/java/com/geogenesis/worldgen/terrain/v2/`，
但已被 `build.gradle` 的 `v2ArchivedSources` **从 V2 源集编译中排除**，不再参与任何构建、
预览或门禁。保留文件只为设计历史追溯。

## 被排除的类（2026-12-02 骨架统一）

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

## 替代关系

- 板块骨架唯一实现：`src/main/java/com/geogenesis/worldgen/terrain/TectonicField.java`
  （新增 `Parameters`、`PlateRef`、`PairSample`、每板角速度；默认参数逐位不变）。
- 当前 V2 运行时：`V2InfiniteTerrain` / `V2InfiniteTileTerrain` /
  `V2InfiniteUpliftField` 消费生产 `TectonicField.samplePair(...)`，不再实例化
  `V2PlateField`。
- 板块尺度裁定：2600 格（1300wu，HS=2），2026-12-02 用户选定。

## 不在此归档范围

V2 的大陆分布/地壳/基底/参考后处理设计候选仍保留并参与编译（例如
`V2InfiniteCrustField`、`V2CrustField`、`V2BandedBaseField`、`V2RoughnessField`、
`V2ReferenceCoastal`、`V2ReferenceErosion`、`V2ReferencePostProcess`）。
它们是后续 Stage 2/3/4 的设计移植输入，**不是重复骨架**，不能按本清单删除。
