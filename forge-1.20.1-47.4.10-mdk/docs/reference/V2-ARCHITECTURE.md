# V2 地形链架构（唯一事实来源）

> ⚠ **2026-12-06 起部分失效**：本文描述的是旧 tile 后处理链（`V2InfiniteTileTerrain`
> + uplift + 细节噪声），这些类已归档；现行 V2 链是「基底 ramp + 站点类型放置 +
> 各类型高度上下限」，见 [`PARAMETERS-V2.md`](PARAMETERS-V2.md) §5.12 与 `AGENTS.md`
> 的三层架构。本文只作历史架构背景，**不要按它改代码**。
>
> 日期：2026-12-03
> 状态：历史（2026-12-06 标注失效）
> 适用范围：`forge-1.20.1-47.4.10-mdk/src/v2/java/com/geogenesis/worldgen/terrain/v2/`
> （2026-12-25 批次 B-3 起该目录仅保留 8 个生产类；本文所述旧 tile 链等 74 个归档文件
> 已移出源码树，存于 `_archive/terrain-v2/src/`）

---

## 一、一句话

V2 是一条**纯 Java 点函数地形链**：地壳值 → 构造抬升 → 基底高度 → 细节噪声，再经**瓦片后处理**
（侵蚀 / 分位重映射 / 海岸地貌 / 陆架）出最终高度。**不依赖 Minecraft/Forge**。

---

## 二、现行源码树保留的 8 个生产文件

> 2026-12-25 批次 B-3 后，`src/v2/java/.../v2/` 仅保留 8 个生产类：
> `V2ArcIslandFields`、`V2ContinentLobe`、`V2ContinentLobeFields`、`V2HotspotIslandFields`、
> `V2InfiniteCrustField`、`V2InfiniteTerrain`、`V2InfiniteUpliftField`、`V2ReferencePlanet`。
> 下文所述旧 tile 后处理链等其余 74 个文件已移出源码树，归档于 `_archive/terrain-v2/src/`，
> 说明见 `_archive/terrain-v2/README.md`。

### 2.1 入口与装配（3）

| 文件 | 职责 |
|---|---|
| `V2InfiniteTileTerrain` | **主入口**。按 4000×2000 瓦片缓存；每瓦片采样 512×256（+8 格 halo）跑后处理；`height(x,z)` 双线性插值 |
| `V2InfiniteTerrain` | **点函数地形**。`height()` = 基底 + uplift + 细节噪声；无状态、任意坐标可独立求值 |
| `V2ChosenScaleTilePreview` | 出图探针（500×500 / 可传参调尺寸与格距） |

### 2.2 地形层（4）

| 文件 | 职责 | 关键参数 |
|---|---|---|
| `V2InfiniteCrustField` | **地壳值**（0~1，>0.5 偏陆壳）。复合瓣大陆场 + 海岸噪声 + 域扭曲 + 分位标定 | 陆核格距 `DEFAULT_CONTINENT_GRID = 11500` |
| `V2ContinentLobeFields` | **陆核场**：格点 → 一组瓣（主瓣+2副瓣+半岛+内海），3×3 聚合簇 | `EXIST=0.92`（8% 格点是大洋盆） |
| `V2ContinentLobe` | **单瓣几何**（纯函数）：旋转 + 扁率 + 收尖 → 椭圆范数 → 瓣值 | `LOBE_M_MIN=0.2`（窄瓣光滑下限） |
| `V2InfiniteUpliftField` | **构造抬升**（米）。读生产 `TectonicField.sample()` 的连续场 | 造山 4000m / 海沟 3600m / 宽肩 1500m |

### 2.3 后处理层（4）

| 文件 | 职责 |
|---|---|
| `V2ReferenceErosion` | 液滴水力侵蚀（5×5 笔刷，写操作限制在 core 区） |
| `V2ReferenceCoastal` | `removeSpecks` 碎屑清理 / `fillInlandSeas` 填内陆海 / `carveCoastalLandforms` 海岸地貌 / `applyNearShoreShelf` 陆架 |
| `V2ReferencePlanet` | Simplex3 噪声 + Mulberry32 PRNG 原语 |
| `V2ZeroContour` | 零等值线辅助 |

### 2.4 预览层（4，非生产）

`V2PreviewFrame` / `V2PreviewMetadata` / `V2PreviewOutput` / `V2PreviewPainting`

---

## 三、数据流

```
                    ┌─────────────────────────────┐
   TectonicField ──►│ V2InfiniteUpliftField       │ 构造抬升（连续场驱动）
   (生产板块骨架)    └──────────────┬──────────────┘
                                    │ uplift (米)
                                    ▼
  ┌──────────────────┐      ┌──────────────────────┐
  │ V2ContinentLobe* │─────►│ V2InfiniteCrustField │ 地壳值 c ∈ [0,1]
  │ (陆核复合瓣)      │      └──────────┬───────────┘
  └──────────────────┘                 │ c
                                       ▼
                          ┌──────────────────────────┐
                          │ V2InfiniteTerrain.height │ 点函数高度（米）
                          │   baseElevation(c)        │  ← 4 段 smoothstep
                          │   + uplift                │
                          │   + 细节噪声              │
                          └────────────┬─────────────┘
                                       │
                                       ▼
                     ┌──────────────────────────────────┐
                     │ V2InfiniteTileTerrain             │
                     │  采样 512×256(+halo) → 后处理序：  │
                     │   1. 液滴侵蚀                     │
                     │   2. 分位重映射（共享高度表）      │
                     │   3. 碎屑清理                     │
                     │   4. 填内陆海                     │
                     │   5. 海岸地貌                     │
                     │   6. 近岸陆架                     │
                     │   7. 极端高度压缩                 │
                     └────────────────┬─────────────────┘
                                      │ 瓦片缓存（24 个）
                                      ▼
                              height(x, z) 最终高度
```

---

## 四、必知的坑（都踩过）

| 坑 | 表现 | 现状 |
|---|---|---|
| **tile 缓存键碰撞** | 整块纯色矩形（查错 tile → 格坐标越界 → clamp 到边缘） | 已修：32+32 位无损打包 |
| **内陆海 X 环绕** | tile 当环面 → 左右边界虚拟连通 → 开放水域被误填平 | 已修：越界即 `touchesBorder` |
| **分位表空档** | 直方图无样本的桶 → 一段高度映射成同值 → 纯色块 | 已修：空档线性插值 |
| **`shift()` 懒计算** | 在 tile 采样中途触发 → 缓存状态不一致 | 已修：构造期预计算 |
| **两处采样窗口不一致** | 陆地占比漂移（39% → 31%） | 已修：统一 16000×8000 |
| **基底锚点被误改** | 浅海被压成深海 | 已修：锚点沿用 `−4500/−160/40/560` |

---

## 五、验证入口

| 命令 | 用途 |
|---|---|
| `gradlew runV2ChosenScaleTilePreview` | **出图**（当前唯一出图入口） |
| `gradlew runV2UpliftContinuityProbe` | **uplift 连续性验收**（分片场 P50\|∇\|≈0 ⇒ FAIL） |
| `gradlew verifyV2` | 编译 + 纯度守卫 + 连续性验收 |
| `gradlew verifyV2Purity` | V2 源码禁 import MC/Forge/Mojang |

### 当前基线（2026-12-03）

```
land = 45.51%   p50 = -2739m   p99 = 3610m
relief.png sha256 = f9c4dc1894f92f2e555873dd0084e4489185b387815fd8a18abaceb45d346aab
uplift 连续性：活跃区 P50|∇|=4.59，零梯度 0.01%  → PASS
```

> ⚠ 改任何地形逻辑后，这个 SHA 会变。**改完后必须重新记录基线并说明为什么变。**

---

## 六、改动守则

1. **改地形产出 ⇒ 必须重出图并与基线对比**，说明差异原因
2. **新增文件前先确认**：是不是已有文件能承担？（本目录曾堆到 78 个文件，
   只有 15 个在跑 —— 别再重复这个错误；2026-12-25 已收敛为 8 个生产类）
3. **探针不许留在生产链目录**：一次性诊断用完就删，或放 `src/diagnostics`
4. **改 `shift()` / `calibrateHeightMap()` 的采样窗口必须两处同步**
