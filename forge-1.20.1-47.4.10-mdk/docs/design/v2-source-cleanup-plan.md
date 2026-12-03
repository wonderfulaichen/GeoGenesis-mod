# V2 源集整理方案

> 日期：2026-12-03
> 状态：待执行
> 触发：项目代码环境混乱 —— V2 源集 46 个在编文件里有 31 个不参与任何运行时路径

---

## 一、现状（已核实）

### 1.1 规模

| 类别 | 数量 |
|---|---|
| `src/v2/java` 下 `.java` 总数 | 78 |
| 已被 `build.gradle` 排除（归档） | 32 |
| **实际参与编译** | **46** |
| 其中：从入口 `V2InfiniteTileTerrain` 可达 | **15** |
| 其中：**不可达（平行候选/遗留）** | **31** |

### 1.2 真正在跑的 15 个文件

```
入口/装配
  V2InfiniteTileTerrain      瓦片后处理 + 采样入口
  V2InfiniteTerrain          点函数地形（基底 + uplift + 细节噪声）
  V2ChosenScaleTilePreview   出图探针

地形层
  V2InfiniteCrustField       地壳值（复合瓣大陆 + 分位标定）
  V2ContinentLobe            单瓣几何（纯函数）
  V2ContinentLobeFields      陆核格 + 聚合簇 + 复合瓣
  V2InfiniteUpliftField      构造抬升（连续场驱动）

后处理层
  V2ReferenceErosion         液滴侵蚀
  V2ReferenceCoastal         碎屑清理 / 内陆海 / 海岸地貌 / 陆架
  V2ReferencePlanet          噪声与 PRNG 原语
  V2ZeroContour              零等值线工具

预览层（非生产）
  V2PreviewFrame / V2PreviewMetadata / V2PreviewOutput / V2PreviewPainting
```

### 1.3 不可达的 31 个（要处理）

**平行候选（V2 早期设计的模块，已被 Infinite 链取代）**
```
V2BandedBaseField        分段基底候选
V2ContinentCoreField     大陆核候选
V2BaseHeightField        基底高度候选
V2CrustField             地壳场候选（被 V2InfiniteCrustField 取代）
V2BackgroundReliefField  背景起伏
V2RoughnessField         山体粗糙度
V2ReferenceElevation     参考高程候选
V2ReferencePostProcess   全图后处理（tile 版已内联）
V2DropletErosion         自身侵蚀（生产用 V2ReferenceErosion）
V2FieldSamples / V2ScalarField / V2MetreToE   小工具
```

**对应的探针/预览/校验（21 个）**
```
V2BandProbe  V2BaseGradientProbe  V2CoreCoverageCheck  V2CoreMarginProbe
V2CrustFieldPreview  V2DiscontinuityProbe  V2DropletErosionProbe
V2FieldContractCheck  V2InfiniteCrustProbe  V2InfiniteTerrainProbe
V2InfiniteTileProbe  V2MetreMappingCheck  V2NoiseParityProbe
V2PlateScalePreview  V2PngPreview  V2ReferenceElevationProbe
V2ReferenceParityProbe  V2ReferenceShapePreview  V2TectonicPairContractCheck
```

### 1.4 混乱的具体表现

1. **31 个死文件参与编译** —— 每次 `compileV2PreviewJava` 都在编它们，IDE 里满屏"没人用的类"
2. **同名概念三套** —— 地壳有 `V2CrustField` / `V2InfiniteCrustField`；基底有
   `V2BandedBaseField` / `V2BaseHeightField` / `V2InfiniteTerrain.baseElevation`
3. **`build.gradle` 里两套排除机制** —— `v2ArchivedSources`（32 个）+ 现在又有 31 个
   该排没排，读者无法判断"到底哪些在跑"
4. **诊断树里还有 3 个 V2 探针**，与 v2 源集里的探针职责重叠

---

## 二、整理方案

### 原则

> **只保留一条链，其余全部归档。**
> 归档 = 从编译中排除 + 文件移动到 `_archive/terrain-v2/`（保留设计历史，MIT/自有代码都不丢）。
> 不删除任何文件内容。

### 步骤 1：把 31 个死文件并入归档清单

在 `build.gradle` 的 `v2ArchivedSources` 中追加这 31 个文件名。
效果：`compileV2PreviewJava` 只编 15 个文件，编译时间与 IDE 噪音立刻下降。

### 步骤 2：把 31 个文件移动到 `_archive/terrain-v2/candidates/`

保留原包路径结构（`com/geogenesis/worldgen/terrain/v2/`），便于将来查阅。
附一份 `README.md` 说明每个文件为什么被归档、被谁取代。

### 步骤 3：合并两套排除机制

归档后 `v2ArchivedSources` 会变成 63 项。改为**按目录**排除更清晰：

```gradle
sourceSets {
    v2Preview {
        java.srcDirs = ['src/v2/java']
        // 归档目录不参与编译（文件仍留在仓库里供查阅）
        java.exclude 'com/geogenesis/worldgen/terrain/v2/archived/**'
    }
}
```

把 63 个归档文件统一移到 `src/v2/java/.../v2/archived/` 子目录，
`build.gradle` 里那 63 行清单直接删掉。

### 步骤 4：清理诊断树里重叠的 V2 探针（3 个）

`src/diagnostics/java/.../terrain/` 下的 `V2ShadowSamplerProbe` /
`V2PlateLayoutComparePreview` / `V2ContinentAbProbe` —— 逐个确认：
- 若依赖已归档的类 → 一并归档
- 若仍有用 → 保留并说明

### 步骤 5：写一份 `docs/reference/V2-ARCHITECTURE.md`

把"15 个在跑的文件 + 各自职责 + 数据流"写清楚，作为唯一事实来源。
以后接手的人不用再靠读代码猜哪些是活的。

### 步骤 6：验收

| 检查 | 期望 |
|---|---|
| `gradlew compileV2PreviewJava` | PASS，且只编 15 个文件 |
| `gradlew runV2ChosenScaleTilePreview` | 出图与整理前**逐位一致** |
| `gradlew verifyV2` | PASS |
| `gradlew verifyBaseCore` | PASS（不受影响） |
| `build.gradle` 中 `v2ArchivedSources` 清单 | 已删除，改用目录排除 |

**⚠ 产出必须逐位不变** —— 本次只做代码组织，不改任何地形逻辑。
出图 SHA 必须与整理前一致，否则说明误动了运行路径。

---

## 三、不做什么

- 不改任何地形算法/参数
- 不做 wegener 借鉴（那是另一件事，等代码整理完再单独规划）
- 不删除任何文件（只移动 + 排除编译）
- 不动 `src/main` 生产链

---

## 四、执行顺序

1. 记录当前出图 SHA（基线）
2. 移动 31 个死文件到 `archived/` 子目录
3. 改 `build.gradle` 为目录排除，删掉 63 行清单
4. 处理诊断树 3 个重叠探针
5. 编译 + 出图 + 比对 SHA
6. 写 `V2-ARCHITECTURE.md`
7. 提交（单个 commit，可整体回退）
