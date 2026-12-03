# 地形参数登记表（V2）

> 日期：2026-12-03
> 状态：现行（覆盖 V2 在跑的 15 个文件）
> 依据：`docs/reference/TERRAIN-PRINCIPLES.md` 的 **P2 参数登记制**
>
> **来源类别**四选一：
> `原版对照` = Minecraft 原版；`用户指定` = 用户明确要求；
> `地理常识` = 地质/地理量级区间；`原型标定` = 测试确定（**须附日志**）
>
> ⚠ 本文只登记**影响地形产出**的常量。纯实现细节（缓存大小、搜索半径）标为 `实现`。

---

## 一、世界尺度（`V2InfiniteTerrain` / `V2InfiniteTileTerrain`）

| 名称 | 含义 | 单位 | 范围 | 默认值 | 来源 | 验收项 |
|---|---|---|---|---|---|---|
| `PLATE_SPACING_BLOCKS` | 板块间距 | 格 | >0 | 3600 | 用户指定（尺度 A/B 裁定） | 板块密度观感 |
| `DEFAULT_HORIZONTAL_SCALE` | wu→格 换算 | — | >0 | 2.0 | 用户指定 | 与生产 `HS` 一致 |
| `TILE_WIDTH` | 后处理瓦片宽 | 格 | >0 | 4000 | 原型标定 | 接缝连续（已修键碰撞） |
| `TILE_HEIGHT` | 后处理瓦片高 | 格 | >0 | 2000 | 原型标定 | 同上 |
| `GRID_WIDTH` / `GRID_HEIGHT` | 每瓦片采样格 | 格 | — | 512 / 256 | 原型标定（对齐参考项目整图分辨率） | 采样密度 |
| `HALO_CELLS` | 侵蚀 halo | 格 | — | 8 | 原型标定 | 接缝无断崖 |
| `HEIGHT_BINS` | 分位表桶数 | — | — | 1400 | 实现 | — |
| `CACHE_LIMIT` | 瓦片缓存数 | 个 | — | 24 | 实现 | — |

> ⚠ `TILE_WIDTH/HEIGHT` + `GRID_*` 这组值是**「全图后处理」架构的产物**。
> 按 P7（无装饰层）与 D6（单一真相），它们属于待移除项（见路线图阶段 1）。

---

## 二、地壳/大陆（`V2InfiniteCrustField` / `V2ContinentLobeFields`）

| 名称 | 含义 | 单位 | 范围 | 默认值 | 来源 | 验收项 |
|---|---|---|---|---|---|---|
| `DEFAULT_CONTINENT_GRID` | 陆核格距（一格≈一块大陆） | 格 | >0 | 11500 | **借鉴 wegener `PANGAEA_GRID`** | 大陆尺寸观感 |
| `DEFAULT_DRIFT_BLOCKS` | **古陆场按板块速度漂移的量**（地壳成因链核心） | 格/单位速度 | ≥0 | 1500 | 借鉴 wegener `DRIFT`，待我方 A/B 标定 | 大陆随板块移动（`runV2CrustProvenanceProbe`） |
| `LAND_TARGET` | 目标陆地占比 | 比例 | 0–1 | 0.45 | 用户指定（35–45%） | 实测陆占比 |
| `CALIBRATION_SHARE` | 标定余量 | 比例 | 0–1 | 0.97 | 原型标定 | — |
| `SEA_VALUE` | 分位扣减 | — | — | 0.008 | 原型标定 | — |
| `BLOCKS_PER_DEGREE` | 1° 对应块数 | 格 | — | 4000/360 ≈ 11.11 | 参考项目换算 | 响应宽度 |
| `COAST_AMPLITUDE` | 海岸噪声幅度 | — | — | 0.36 | 借鉴 wegener | 海岸碎边观感 |
| `COAST_WAVELENGTH` | 海岸噪声波长 | 格 | — | 140° ≈ 1556 | 借鉴 wegener | 海岸尺度 |
| `COAST_OCTAVES` | 海岸噪声倍频 | — | — | 6 | 借鉴 wegener | — |
| `WARP_AMPLITUDE` / `WARP_WAVELENGTH` | 域扭曲 | 格 | — | ≈355 / 1556 | 借鉴 wegener | — |

### 海洋地貌响应（`V2InfiniteUpliftField`）

> ⚠ **尺度来源 = 游戏性裁定，不是地球真实尺寸**（用户 2026-12-03 明确纠正：
> 「2000 米谁玩啊？不是让你按现实尺寸套」）。
> 锚点是项目已裁定的板块尺度 `PLATE_SPACING = 2400 wu`（= 4800 格）。

| 名称 | 含义 | 单位 | 默认值 | 来源 | 验收项 |
|---|---|---|---|---|---|
| `OCEAN_RIDGE_WIDTH_BLOCKS` | 洋中脊隆起衰减尺度 | 格 | 700（≈1/7 板块间距） | 游戏性裁定 | 玩家驶出几区块能感知海深变化 |
| `OCEAN_RIDGE_HEIGHT_M` | 洋中脊轴部抬升 | 米 | 600 | 游戏性裁定 | — |
| `OCEAN_RIDGE_AXIAL_DEPTH_M` | 洋中脊轴谷深度 | 米 | 250 | 游戏性裁定 | — |
| `OCEAN_RIDGE_AXIAL_WIDTH_BLOCKS` | 轴谷半宽 | 格 | 90 | 游戏性裁定 | — |
| `OCEAN_TRENCH_DEPTH_M` | 深海沟深度 | 米 | 900 | 游戏性裁定 | 海沟可见 |
| `OCEAN_TRENCH_WIDTH_BLOCKS` | 海沟衰减尺度 | 格 | 150 | 游戏性裁定 | — |
| `OCEAN_ARC_OFFSET_BLOCKS` | 火山弧与海沟间距 | 格 | 320 | 游戏性裁定 | 弧带可见 |
| `OCEAN_ARC_HEIGHT_M` | 火山弧抬升 | 米 | 700 | 游戏性裁定 | — |
| `OCEAN_ARC_WIDTH_BLOCKS` | 火山弧宽度 | 格 | 180 | 游戏性裁定 | — |
| `OCEAN_RESPONSE_REACH_BLOCKS` | 海洋响应最远距离 | 格 | 3600（≈1.5 板块间距） | 游戏性裁定 | — |

### 海洋长波起伏（`V2InfiniteTerrain.oceanBathymetry`）

| 名称 | 含义 | 单位 | 默认值 | 来源 |
|---|---|---|---|---|
| 长波波长 | 洋盆间的深浅差尺度 | 格 | 1500 | 游戏性裁定 |
| 长波幅度 | 洋盆深度差 | 米 | ±420 | 游戏性裁定 |
| 中波波长/幅度 | 次级海底起伏 | 格/米 | 600 / ±180 | 游戏性裁定 |

### 构造反馈（阶段 2，`V2InfiniteCrustField.tectonicFeedback`）

| 名称 | 含义 | 单位 | 默认值 | 来源 | 验收项 |
|---|---|---|---|---|---|
| `COLL_THICKEN` | 陆陆碰撞带地壳增厚幅度 | — | 0.35 | 借鉴 wegener 0.55 的 6 成 | 碰撞带陆地率 > 全球 |
| `COLL_CENTER_BLOCKS` | 增厚钟形峰值距边界 | 格 | 600 | 借鉴 wegener 560 | 同上 |
| `COLL_WIDTH_BLOCKS` | 增厚钟形宽度 | 格 | 3000 | 借鉴 wegener 3300 | 同上 |
| `COLL_REACH_BLOCKS` | 增厚最远作用距离（剪枝） | 格 | 9000 | 原型标定 | — |
| `ANDES_THICKEN` | 俯冲陆缘增厚幅度 | — | 0.18 | 借鉴 0.28 的 6 成 | 同上 |
| `ANDES_CENTER_BLOCKS` | 安第斯增厚峰值位置 | 格 | 1100 | 借鉴 1080 | — |
| `ANDES_WIDTH_BLOCKS` | 安第斯增厚宽度 | 格 | 2250 | 借鉴 wegener | — |
| `ANDES_REACH_BLOCKS` | 安第斯增厚最远距离 | 格 | 7000 | 原型标定 | — |
| `OPEN_THIN` | 张裂带地壳减薄幅度 | — | 0.5 | 借鉴 1.0 的 5 成 | 张裂带陆地率 < 全球 |
| `FEEDBACK_STRENGTH` | 构造反馈总倍率（0=关闭） | — | 1.0 | 原型标定 | A/B 开关 |

### 山麓缓坡裙（阶段 2，`V2InfiniteUpliftField`）

| 名称 | 含义 | 单位 | 默认值 | 来源 |
|---|---|---|---|---|
| `FOOT_SKIRT_AMPLITUDE` | 山麓裙幅度 | 米 | 450 | 借鉴 wegener COLL_FOOT_SHARE≈0.20 的一半 |
| `FOOT_SKIRT_CENTER` | 山麓裙峰值位置 | 度 | 8.0 | 原型标定 |
| `FOOT_SKIRT_WIDTH` | 山麓裙宽度 | 度 | 5.0 | 原型标定 |

### 复合瓣参数（`V2ContinentLobeFields`，全部借鉴 wegener）

| 名称 | 含义 | 默认值 | 来源 |
|---|---|---|---|
| `EXIST` | 格点有陆核概率（其余=大洋盆） | 0.92 | 借鉴 wegener |
| `JITTER` | 陆核位置抖动（×格距） | 0.70 | 借鉴 wegener |
| `R_MIN` / `R_MAX` | 陆核半径（×格距，u² 重尾） | 0.24 / 0.55 | 借鉴 wegener |
| `AGG_CELL` / `AGG_PROB` / `AGG_PULL` / `AGG_MAX` | 3×3 聚合簇 | 3 / 0.65 / 0.30 / 0.30 | 借鉴 wegener |
| `LOBES` | 副瓣数 | 2 | 借鉴 wegener |
| `LOBE_DIST_MIN` / `LOBE_DIST_MAX` | 副瓣偏移（×主瓣半径） | 0.6 / 1.1 | 借鉴 wegener |
| `LOBE_R_MIN` / `LOBE_R_MAX` | 副瓣半径（×主瓣半径） | 0.35 / 0.70 | 借鉴 wegener |
| `PEN_PROB` | 半岛出现概率 | 0.55 | 借鉴 wegener |
| `PEN_R_MIN` / `PEN_R_MAX` | 半岛尺度（×主瓣） | 0.35 / 0.55 | 借鉴 wegener |
| `PEN_EL_MIN` / `PEN_EL_MAX` | 半岛扁率 | 0.45 / 0.60 | 借鉴 wegener |
| `SEA_PROB` | 内海出现概率 | 0.45 | 借鉴 wegener |
| `SEA_R_MIN` / `SEA_R_MAX` | 内海半径（×主瓣） | 0.24 / 0.42 | 借鉴 wegener |
| `SEA_DEPTH` | 内海压深度系数 | 0.32（代码内联） | 借鉴 wegener |
| `TAPER_MAX` | 收尖上限 | 0.75 | 借鉴 wegener |
| `LOBE_M_MIN` | 窄瓣光滑下限 | 0.2 | 借鉴 wegener |
| `LOBE_KINK` | 瓣值转折 | −0.45 | 借鉴 wegener |

> ⚠ **整块「复合瓣」是 P7 未满足项**（装饰层，无构造成因）。见路线图阶段 1。

---

## 三、构造抬升（`V2InfiniteUpliftField`）

| 名称 | 含义 | 单位 | 默认值 | 来源 | 验收项 |
|---|---|---|---|---|---|
| `RESPONSE_REACH_DEGREES` | 响应最远距离 | 度 | 14.0 | 参考项目 | 山带宽度 |
| `VEL_MIN_WEIGHT` | 连续速度场归一分母下界（`TectonicField`） | — | 0.01 | 原型标定 | 速度场连续（跳变<25%） |
| 造山幅值 | 陆陆碰撞核心 | 米 | 4000 | **参考项目响应表** | 山脉高度 |
| 宽肩 | 山体厚度 | 米 | 1500（@4~6°） | 参考项目 | 山系厚度 |
| 海沟 | 俯冲侧下陷 | 米 | 3600 | 参考项目 | 海沟存在 |
| 弧 | 俯冲侧抬升 | 米 | 3900 | 参考项目 | 岛弧存在 |
| 洋脊 | 离散边界抬升 | 米 | 1900 | 参考项目 | 洋中脊 |
| 裂谷 | 陆内张裂下陷/肩 | 米 | −1000 / +450 | 参考项目 | 裂谷形态 |
| 剪切 | 走滑带 | 米 | 380 | 参考项目 | 走滑带 |

> ⚠ 幅值是**参考项目的绝对数值**，未按 P2 重新标定来源类别。
> 建议后续改为 `原型标定` 并补日志，或按我方地貌目标重新定值。

---

## 四、基底高度（`V2InfiniteTerrain.baseElevation`）

| 锚点 | 含义 | 单位 | 默认值 | 来源 |
|---|---|---|---|---|
| `abyss` | 深海基准 | 米 | −4500 | 用户指定（沿用改造前） |
| `shelf` | 陆架/浅海 | 米 | −160 | 用户指定（沿用改造前） |
| `coast` | 海岸以上陆地起点 | 米 | 40 | 用户指定（沿用改造前） |
| `inland` | 内陆 | 米 | 560 | 用户指定（沿用改造前） |
| 段界 | smoothstep 边界 | c 值 | 0.30/0.45/0.52/1.00 | 原型标定 |

> ⚠ **这四个锚点是不可擅改的用户数值**。2026-12-03 曾误换成 wegener 的
> `−4500/−700/0/40/560`，导致陆地从 39% 掉到 31%，已改回。

---

## 五、噪声尺度（`V2InfiniteTerrain`）

| 名称 | 含义 | 单位 | 默认值 | 来源 |
|---|---|---|---|---|
| `BASE_NOISE_WAVELENGTH` | 基底/内陆/盆地噪声波长 | 格 | 500 | 参考项目 |
| `DETAIL_WAVELENGTH` | 细节起伏波长 | 格 | 125 | 参考项目 |
| `COAST_DETAIL_WAVELENGTH` | 近岸细节波长 | 格 | 50 | 参考项目 |
| `RIDGE_WAVELENGTH` | 山脊纹理波长 | 格 | 286 | 参考项目 |
| `SHEAR_WAVELENGTH` | 剪切纹理波长 | 格 | 800 | 参考项目 |

---

## 六、待办（P2 未完成部分）

- [ ] 抬升幅值（§三）补标定日志，或重新定值
- [ ] 复合瓣参数（§二下）在引入构造成因后整体复核
- [ ] 侵蚀/海岸后处理参数（`V2ReferenceErosion` / `V2ReferenceCoastal`）
      —— 第三方实现，待我方自研设计取代时一并登记
- [ ] 登记表与代码的一致性检查工具（类似 wegener 的 `PARAMETERS.md` 核对）

---

## 七、与 Wegener 参数的关系

**只借机制，不借数值。** 已借的：
- 陆核格距 11500（`PANGAEA_GRID`）
- 复合瓣几何全套参数
- 海岸噪声幅度/波长

**明确不借的**：
- 其基面锚点（−40/56.3/62.5/66/67，Y 坐标体系，与我方米制不同）
- 其板块格距 8500（我方 3600，尺度已裁定）
- 其抬升幅值（168–214 格等，Y 坐标体系）

> ⚠ Wegener 自身有单位不一致（注释 1 格≈1.7km vs 文档 0.83km），
> 其绝对数值**不可直接搬运**。
