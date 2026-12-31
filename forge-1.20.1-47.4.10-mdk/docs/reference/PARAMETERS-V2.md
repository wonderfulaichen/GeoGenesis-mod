# 地形参数登记表（V2）

> 日期：2026-12-03
> 状态：现行（覆盖 V2 在跑的 8 个生产类 + 主契约类；机器核对表见 §八）
> 依据：`docs/reference/TERRAIN-PRINCIPLES.md` 的 **P2 参数登记制**
>
> **来源类别**四选一：
> `原版对照` = Minecraft 原版；`用户指定` = 用户明确要求；
> `地理常识` = 地质/地理量级区间；`原型标定` = 测试确定（**须附日志**）
>
> ⚠ 本文只登记**影响地形产出**的常量。纯实现细节（缓存大小、搜索半径）标为 `实现`。
>
> ⚠ **2026-12-25 legacy-320 分支已删除**：下文 §5.16–§5.18 等历史记录中的
> “生产/legacy 对照”、`CrustField.oceanLocalDelta`、`ProductionBaseProvider`、
> `-Dgeogenesis.baseProvider=v2` 与旧 P1 SHA（`0584ed82…`/`42899fb8…`）均为历史留档，
> 不再代表可切换路径。现行唯一生产链是 V2；P1 新基准为
> `productionCellSha=0ad9bb05f0e547cce75f1d25931e38573c42d710dd0477106ad67fb200d15053`、
> `landCellSha=5bf33113f01879b0c6a55ebb35c20759afc47ad9d90e651dd249416eabaa417b`（landCells=712396）。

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
| `DEFAULT_CONTINENT_GRID` | 陆核格距（一格≈一块大陆） | 格 | >0 | 9000 | **用户裁定 2026-12-08**（板块保持 3600，缩小大陆） | 大陆尺寸观感 |
| `LOBE_BLEND` | 前两大陆瓣 smoothMax 的过渡宽度（rawCrust） | raw | ≥0 | 0.10 | 消除 max 中垂线折痕 | 瓣接缝 |
| `INLAND_SEA_FLOOR_OFFSET` | 内海下限相对海面值的偏移（rawCrust，低于海面） | 比值 | ≥0 | 0.02 | 内海负瓣不得压到深渊带 | 内海深洞 |
| `SHELF_BREAK_ACTIVE` | 活动陆缘的陆架坡折（地壳值，越大陆架越窄） | 比值 | 0–1 | 0.52 | Wegener `SHELF_CB_ACTIVE` | 陆架宽度 |
| `SHELF_BREAK_PASSIVE` | 被动陆缘的陆架坡折（越大陆架越窄） | 比值 | 0–1 | 0.34 | Wegener `SHELF_CB_PASSIVE` | 陆架宽度 |
| `SLOPE_C0` | 陆坡起点（地壳值） | 比值 | 0–1 | 0.04 | Wegener `SLOPE_C0` | 陆坡范围 |
| `COAST_C` | 海岸对应的地壳值 | 比值 | 0–1 | 0.56 | Wegener 陆架段终点 | 海岸位置 |
| `PASSIVE_LO_WU` | 被动陆缘判定的近端距离 | wu | ≥0 | 1500 | Wegener `PASSIVE_LO` | 陆架宽度 |
| `PASSIVE_HI_WU` | 被动陆缘判定的远端距离 | wu | ≥0 | 3800 | Wegener `PASSIVE_HI` | 陆架宽度 |
| `DEFAULT_DRIFT_BLOCKS` | **古陆场按板块速度漂移的量**（地壳成因链核心） | 格/单位速度 | ≥0 | 1500 | 借鉴 wegener `DRIFT`，待我方 A/B 标定 | 大陆随板块移动（`runV2CrustProvenanceProbe`） |
| `LAND_TARGET` | 目标陆地占比 | 比例 | 0–1 | 0.38 | 用户指定（35–45%） | 实测陆占比 |
| `CALIBRATION_SHARE` | 标定余量 | 比例 | 0–1 | 0.97 | 原型标定 | — |
| `SEA_VALUE` | 分位扣减 | — | — | 0.008 | 原型标定 | — |
| `BLOCKS_PER_DEGREE` | 1° 对应块数 | 格 | — | 4000/360 ≈ 11.11 | 参考项目换算 | 响应宽度 |
| `COAST_AMPLITUDE` | 海岸噪声幅度 | raw | — | 0.20 | 借鉴 wegener | 海岸碎边观感 |
| `COAST_WAVELENGTH` | 海岸噪声波长 | 格 | — | 140° ≈ 1556 | 借鉴 wegener | 海岸尺度 |
| `COAST_OCTAVES` | 海岸噪声倍频 | — | — | 6 | 借鉴 wegener | — |
| `WARP_AMPLITUDE` / `WARP_WAVELENGTH` | 域扭曲 | 格 | — | ≈355 / 1556 | 借鉴 wegener | — |

### 海洋地貌响应（`V2InfiniteUpliftField`）

> ⚠ **尺度来源 = 游戏性裁定，不是地球真实尺寸**（用户 2026-12-03 明确纠正：
> 「2000 米谁玩啊？不是让你按现实尺寸套」）。
> 锚点是项目已裁定的板块尺度 `PLATE_SPACING_BLOCKS`（当前值见 §八 机器核对表）。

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
| `DIVERGENCE_KNEE` | 拉张减薄正部的圆化膝宽（convRaw 单位） | — | 0.12 | 2026-12-06 起 C∞ softPos 消除 convRaw=0 折痕（**2026-12-25 与代码对齐：旧值 0.02 已过时**） |
| `DIVERGENCE_REACH_BLOCKS` | 拉张减薄的软作用半径（到离散边界距离） | 格 | 350 | 2026-12-06 第六轮：隔离远场配对平均的翻转伪影（见 §5.13） |
| `FEEDBACK_STRENGTH` | 构造反馈总倍率（0=关闭） | — | 1.0 | 原型标定 | A/B 开关 |

### 复合/台地窗口（V2 专用，2026-12-06 第七轮，见 §5.14）

| 名称 | 含义 | 默认值 | 说明 |
|---|---|---|---|
| `Entry.smoothAlpha` | 复合条目 alpha 走 smoothstep | V2 true / 生产 false | 消除 selector 等值线折痕 |
| `Terrace.smoothWindows` | 阶地整窗单段 smoothstep | V2 true / 生产 false | 同时把索引改为 `indexBySpacing`（修 0.3 硬跳变） |

> ★ **2026-12-06 修复「地形缝合线」**：减薄强度的输入从 `strengthDiv`
> （「最近那条离散边界」的强度）改为**局部离散度** `max(0, −convRaw)`。
> 实证（`V2CrustStepProbe` / `V2SlopeSectionProbe`）：`strengthDiv` 在某处
> **1~2 格内 0 → 0.59**（另一条离散配对进入类型分箱，加权平均分母突变），
> 经「地壳→基底」的陡映射（近岸 ~1100 米 / 单位 c）放大成 **10~40 格的地形硬边**
> ——这是当时圈出的硬边之一。`convRaw` 是全对加权平均，同断面平滑
> （−0.176 → −0.207）；裂谷仍拉薄地壳，只是强度连续变化。
> **注（2026-12-06 第四次圈图后校正）**：用户红线标在「造山带外缘」的集中坡折，
> 主因是类型化距离 `distConv` 的弱票上界混合把 760 格包络压窄，与本条无关；
> 见 §5.10。本条修复仍然有效，两者都保留。
> **注（2026-12-06 第六轮再校正）**：`convRaw` 只在**有边界参与主导**时平滑；
> 远离边界（本例 532wu）时全部权重都很小，两组远场票的权重比可在 ~1wu 内翻转，
> 使 convRaw 从 −0.65 跳到 +0.75。因此本条不足以单独保证连续，必须叠加
> §5.13 的离散边界软距离门。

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
| `PEN_R_MIN` / `PEN_R_MAX` | 半岛尺度（×主瓣） | 0.42 / 0.62 | 借鉴 wegener |
| `PEN_EL_MIN` / `PEN_EL_MAX` | 半岛扁率 | 0.60 / 0.72 | 借鉴 wegener |
| `SEA_PROB` | 内海出现概率 | 0.45 | 借鉴 wegener |
| `SEA_R_MIN` / `SEA_R_MAX` | 内海半径（×主瓣） | 0.24 / 0.42 | 借鉴 wegener |
| `SEA_DEPTH` | 内海压深度系数 | 0.32（代码内联） | 借鉴 wegener |
| `TAPER_MAX` | 收尖上限 | 0.75 | 借鉴 wegener |
| `ISLAND_SITE_PROB` | 小型陆块格点概率（其余为大陆尺寸类） | 0.40 | 同一生成机制，尺寸有大有小（2026-12-09） |
| `ISLAND_COUNT_MIN` / `ISLAND_COUNT_MAX` | 每个小型陆块群的岛数 | 3 / 6 | 同左 |
| `ISLAND_R_MIN` / `ISLAND_R_MAX` | 小型陆块半径（×格距，约 315~1260 格） | 0.035 / 0.140 | 同左 |
| `ISLAND_SPREAD` | 岛群内部散布半径（×格距） | 0.26 | 同左 |
| `ISLAND_BANK_BAND_OF_R` | 岛架浅滩带宽（×陆核半径） | 0.8 | 与大陆陆架同量级（2026-12-09） |
| `ISLAND_BANK_BAND_MIN` / `ISLAND_BANK_BAND_MAX` | 岛架浅滩带宽夹逼（格） | 180 / 420 | 小岛仍可辨、大岛不夸张 |
| `ARC_SITE_GRID` / `ARC_SITE_PROB` | 弧岛格点间距（块）/ 成岛概率 | 2600 / 0.55 | 与群岛同一套复合瓣与尺寸（2026-12-10） |
| `ARC_R_MIN` / `ARC_R_MAX` | 弧岛陆核半径（块） | 315 / 900 | 同群岛量级 |
| `ARC_CONV_LO` / `ARC_CONV_HI` | 弧岛汇聚度门控窗 | 0.15 / 0.55 | 只决定有无，不描边 |
| `ARC_BANK_BAND_OF_R` / `ARC_BANK_BAND_MIN` / `ARC_BANK_BAND_MAX` | 弧岛浅滩带宽（×半径 / 夹逼块） | 0.8 / 180 / 420 | 同群岛模型 |
| `HS_R_MIN` / `HS_R_MAX` | 热点陆块半径（块） | 900 / 1300 | 同群岛量级 |
| `HS_SHRINK` / `HS_SINK` | 越老半径收缩 / refR 下沉 | 0.11 / 0.30 | 最新出水、老锥沉没 |
| `HS_BANK_BAND_OF_R` / `HS_BANK_BAND_MIN` / `HS_BANK_BAND_MAX` | 热点浅滩带宽（×半径 / 夹逼块） | 0.8 / 180 / 420 | 同群岛模型 |
| `BANK_EDGE_WL` | 浅滩外缘扰动主波长（格） | 620.0 | 外缘自然化（2026-12-10，见 §5.26） |
| `BANK_EDGE_AMPL` | 浅滩外缘扰动幅度（×带宽，两级噪声合计峰值≈1） | 0.34 | 同左；剪枝半径按 `(1+该值)` 预留 |
| `ISLAND_SHELF_FLOOR_M` | 岛架平台把海床抬到的深度（米） | -380.0 | 游戏性可读性 |
| `SHELF_RELIEF_M` | 大陆架起伏幅度（米，±） | 420.0 | 陆基不要平板 |
| `ISLAND_SHELF_RELIEF_M` | 岛架浅滩地板自身起伏（米） | 500.0 | 同左 |
| `SHELF_BRIDGE_FLOOR_M` / `SHELF_BRIDGE_RELIEF_M` | 陆架桥面深度 / 起伏（米） | −900 / 260 | 岛—陆之间连续浅海（2026-12-10，见 §5.28） |
| `SHELF_RELIEF_WAVELENGTH` | 陆架起伏波长（格） | 450.0 | 同左 |
| `SHELF_RELIEF_OCTAVES` | 陆架起伏倍频数 | 4 | 同左 |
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
| `BASE_NOISE_WAVELENGTH` | ~~基底/内陆/盆地噪声波长~~ **已停用**：内陆/盆地改用 `INTERIOR_WAVELENGTH_RATIO`（见下） | 格 | 500 | 参考项目（旧口径，常量已删除） |
| ~~`INTERIOR_WAVELENGTH_RATIO`~~ | **已删除**（2026-12-04）：内陆起伏/盆地是噪声层，不符「板块定分布」口径，整体层噪声全部移除 | 比值 | 1.04 | 参考项目（已废弃） |
| ~~`DETAIL_WAVELENGTH`~~ | **已删除**（height() 平行路径移除后无使用者） | 格 | 125 | 参考项目 |
| ~~`COAST_DETAIL_WAVELENGTH`~~ | **已删除**（同上） | 格 | 50 | 参考项目 |
| ~~`RIDGE_WAVELENGTH`~~ | **已删除**：山脊属局部形态，归地形类型 | 格 | 286 | 参考项目 |
| ~~`SHEAR_WAVELENGTH`~~ | **已删除**（无使用者） | 格 | 800 | 参考项目 |

### 5.1 陆侧背景起伏 H0（2026-12-03）

| 名称 | 含义 | 单位 | 默认值 | 来源 |
|---|---|---|---|---|
| `LAND_BACKGROUND_WAVELENGTH_RATIO` | H0 波长 ÷ 大陆格距 | 比值 | 0.52 | 参考项目（wegener λ6000/11500 ≈ 0.52，改为与格距联动） |
| `LAND_BACKGROUND_AMPLITUDE_M` | H0 振幅（单侧） | 米 | 208 | **地理常识 + 自定**：约占我们陆地基底跨度（海岸 40→内陆 560）的 40% |
| `LAND_BACKGROUND_FLOOR_M` | 负向软饱和下限 | 米 | 66 | 参考项目（wegener `intraplate()` 同款手法，防内陆穿零成积水斑） |

**为什么必须有这一层**：上面几项噪声都乘了地壳门控 `smooth(0.5,0.65,c)`，
起伏强弱由地壳值决定。但地幔对流动力地形（非洲超级隆起、刚果/巴黎盆地型
克拉通内坳陷）与板块、地壳厚薄**没有因果关系**，不能由地壳值推出来。
wegener 在 `MacroTerrain.java:430-460` 的 `intraplate()` 里明确论证过同一件事；
worldgen-master 在 `elevation.rs:141-147` 也给陆侧加了独立 `base_noise * 500`。
planet-simulation 没有这一层（基底全由 crust 分段决定），这是它不如前两者之处。


### 5.3 构造带：只表达布局（2026-12-04 设计纠正；2026-12-06 第五次纠正定稿）

**用户口径**：构造带只确定「类型放在哪里」与「各类型在该处的高度上下限」；
所有陆上起伏由地形类型（Morph）生成。

完整 uplift 响应表（4500 米级）与后来的「轻量构造带」（基底 +0.17e / −0.025e）
都已退役：2026-12-06 同窗 A/B 证明，**基底构造带高度就是那条沿构造等值线、
均匀抬升的楔形带的骨架**（关掉后 A 段只剩 79.3→84.9）。现在整体层只保留基面
`ramp(c)`（陆坡/陆架/内陆），构造只输出 0..1 连续布局：

| 名称 | 含义 | 默认值 |
|---|---|---|
| `BELT_REACH_BLOCKS` | 构造布局半宽（超出归零） | 760 格 |
| `LAYOUT_CONV_REF` / `LAYOUT_DIV_REF` | 强度归一参考 | 0.20 / 0.20 |
| `SITE_FULL_FRACTION` | 站点固定邻域「满强」比例 | 0.60 |
| `LAYOUT_ROUND` | 布局饱和软钳制半宽 | 0.02 |

> 历史：`BELT_CONV_PEAK_E = 0.17`、`BELT_DIV_TROUGH_E = −0.025`、汇聚/拉张渐入门限、
> 裂谷内陆门控，均已随基底构造带一起删除（2026-12-06）。不要再按旧表找这些常量；
> 旧的「陆侧整体层最高 1391.5 米」也不再成立。

**2026-12-05 保留的修正**：裂谷改用拉张距离（`distDivDirect`）、造山用
`distConvDirect`，各自贴自己的边界且不做弱票上界混合（真实空间退场，见 §5.10）。
布局现在只供 §5.12 的站点软份额（类型放置）与各类型高度上下限（输出映射）读取。

**2026-12-04 用户口径重申**：整体层 = 板块因果（地壳分布 + 连续布局），**不是噪声**。
H0 / 内陆起伏 / 盆地三层噪声已全部移除（内陆丘陵/高原/盆地由地形类型负责）。
宽度教训（保留防重蹈）：不要自设 cos²(dist/reach) 距离窗 —— 距离场等值线
忠实复制 Voronoi 直线几何，会画出直边矩形条（实测教训）。

### 5.4 动态高度范围：输出侧一次保序映射（2026-12-05，阶段 4a）

> ⚠ **2026-12-06 第五次纠正后已被 §5.12 取代**：全局增益 `V2LandEnvelope.reliefGain`
> 不再用于默认链路（它会沿饱和的 760 格包络给整条带统一乘 1.6，读作“被钳制”）。
> 本节保留作历史标定记录；现行口径见 §5.12 的「各类型高度上下限」。

**用户口径**（2026-12-04/05）：整体层用连续构造环境决定「每处各类型可用的高度上下限」；
保留 Morph 配方、台地细节和几何过渡，只在输出侧做一次保序映射；火山纳入有效范围；
陆侧构造带不再作为第二套山体高度额外相加。

实现（`morph/V2LandEnvelope`，仅 v2 模式；生产分支逐位不变）：

```
landLocal = gate × [ gain × relief × MORPH_LOCAL_SCALE × budget
                   + min(gain, VOLCANO_GAIN_MAX) × volcanoEdifice ]
gain      = 1 + 0.60·orogen + 0.25·collision − 0.50·rift
budget    = LAND_E_CAP − reliefBaseE            （reliefBaseE = 不含构造带的基面）
```

> ★ 2026-12-06 增益下调（1.60/0.50/0.65 → 0.60/0.25/0.50，即 gain 2.6 → 1.6）：
> 用户放大验收发现 gain 2.6 时，覆盖层/权重带的半透明混叠被放大成刺眼的「幽灵纹理」。
> 1.6 仍能拉开带内外高差（契约探针要求带内 P90 ≥ 带外 +30 格，实测 +67），
> 但混叠幅度回到旧版量级。下表为 2026-12-05 的 gain 2.6 标定档，留作参照。

| 名称 | 含义 | 默认值 |
|---|---|---|
| `GAIN_OROGEN` | 造山带核心起伏范围放大 | 0.60（gain 1.6） |
| `GAIN_COLLISION` | 陆陆碰撞带额外放大 | 0.25 |
| `GAIN_RIFT` | 裂谷核心起伏压缩 | 0.50（gain 0.50） |
| `VOLCANO_GAIN_MAX` | 火山山体放大上限（保持用户验收尺度） | 1.50 |
| `MIN_GAIN` | 增益下界（防极端叠加压没起伏） | 0.25 |

**为什么是「乘数」而不是「加高度」**：增益是正的乘数 ⇒ 山脊仍是山脊、谷地仍是谷地
（严格保序）；同一份山地配方在带内长得更高、在板内被限制在较低范围。
火山与类型起伏乘同一个 gain（放大封顶 1.5），并受同一个岸线门控 ⇒ 火山在有效范围内。

**标定依据**（`MorphEntryRangeProbe` 实测 h 值域；下表格数按默认参数 peakFraction 0.92
v2 默认 512 剖面约 413 格/e 计，用户配置改了峰高比例时按比例缩放，增益本身是比例不受影响）：

| 配方 | h 中位 | h P99 | 板内 Y | 造山带核心 Y |
|---|---|---|---|---|
| 平原 | 0.038 | 0.079 | 96 / 103 | 146 / 164 |
| 丘陵 | 0.195 | 0.345 | 122 / 146 | 213 / 277 |
| 山地 | 0.239 | 0.49 | 129 / 170 | 232 / 331 |

带基底 +0.17e（≈40 格）已含在带内一列；台地覆盖极值约 Y≈395。
板内山地与谷地只差二三十格 ⇒ 山脉只在造山带里长大；峰顶由 HeightCurve 渐近收束，永不触顶。

### 5.5 v2 高度换算：旧斜率 + 上下界收束（2026-12-06）

**为什么改**：此前 v2-512 的 e↔Y 是线性拉伸（陆侧 337 格/e、海侧 43 格/e）——
普通地形整体变陡 43%，而典型深海（e≈−0.34）只剩 15 格深。用户只要求
「海床不低于 20、海平面 63、峰顶不高于 400」，不是要改普通地形的坡度。

现在的口径（`HeightCurve.naturalSurfaceFromE`）：

- **海侧**：沿用旧斜率 127 格/e（海平面 → 旧世界底 −64），接近海床下限（20）
  处用 smoothMin 软收束（`SEA_FLOOR_KNEE_BLOCKS`=8 格）⇒ 深海 Y≈21~22。
- **陆侧**：沿用 v2-512 斜率（(512−海平面)×峰顶比例×VS，默认约 413 格/e），理论峰顶 Y≈476；
  接近 `surfaceMaxY` 时按 `1−exp(−x)` 渐近收束（默认从 e≈0.82 开始）。
- 因普通段与 legacy 同斜率，所有按 e 标定的量（雪线 0.70e ≈ Y229、侵蚀 ±0.22e…）
  在新预设下的格数含义不变。
- v2 预设下 `CellGenerator.softCapLandE` / `ProcessContext.assemble` 的「0.93e 压顶」
  自动停用（曲线已自限）；legacy 存档行为不变。

### 5.2 响应宽度与陆地高度重映射（2026-12-03）

| 名称 | 含义 | 单位 | 默认值 | 来源 |
|---|---|---|---|---|
| `DEGREES_PER_PLATE` | 参考星球一块板跨多少度，用于把 reach 折算成板间距比例 | 度 | 40 | 参考项目（360°/9 块板） |
| `BIN_METRES` | 陆地高度直方图分箱宽度 | 米 | 10 | 实现细节（1400 箱覆盖 14000 米） |
| `CALIBRATION_SPAN_X` | 分位重映射标定窗口 X 尺寸 | 格 | 16000 | 与 `V2InfiniteCrustField.computeShift()` 同口径 |
| `CALIBRATION_SPAN_Z` | 分位重映射标定窗口 Z 尺寸 | 格 | 8000 | 同上 |
| `CALIBRATION_GRID_X` | 标定采样网格 X 点数 | 点 | 128 | 实现细节（8192 样本，局部可复算） |
| `CALIBRATION_GRID_Z` | 标定采样网格 Z 点数 | 点 | 64 | 同上 |

**响应宽度为什么改了**：此前 `RESPONSE_BLOCKS_PER_DEGREE` 固定为地壳场的压缩度数
（≈11.11 格/度），令 reach = 14° × 11.11 ≈ **155 格**，只有板间距的 4%。
图上表现为「1~2 像素的白色细线」，即长期未解决的「造山带偏细」。
现在改为 `reach = 14° × (板间距/40°) = 0.35 × 板间距`，板间距 3600 格时 reach ≈ 1260 格。
这是**单位错配的修正**（参考的度数基被乘到了另一个压缩过的度数基上），不是观感调参。

**陆地高度重映射为什么必须有**：参考链是
`基底+抬升 → 侵蚀 → 陆地高度按分位重映射 → 后处理`（`planet.js.txt:365-380`）。
V2 的 tile 管线有这一步，但生产接入走的点函数 `baseHeightMetres` 原本漏了它 ——
原始抬升最高约 9962 米直接落地，半个大陆越过雪线变成白色雪原。
重映射把陆地高度按排名分位压到固定表 `{0:0, .1:40, .25:150, .5:420, .75:950, .9:1800, .97:3000, .995:4500}` 米，
这正是参考图「白色只在少数山脊顶部」的来源。

---

### 5.6 站点级类型布局：山地跟造山带（2026-12-05，阶段 4b）

> ⚠ **2026-12-06 已被 §5.9 取代（默认关闭）**：同窗 A/B 证明「按站点硬换条目」
> 会在带缘形成整片同类型省份，省界读作「分离感」。现在的默认链路是 §5.9 的
> **配方质量偏置**；本节参数只在 `-Dgeogenesis.v2SiteTypes=true` 时生效，仅作对照。

**为什么不能逐点改权重**（2026-12-04 两次被用户否决）：按构造包络逐点重分配 recipe
权重 ⇒ ① 沿包络等值线生硬分界（原生 120 块过渡带只覆盖同类配方，覆盖不了平原↔山地）；
② 多条配方 raw 同时非零时 `MorphKernel` 会把山体与台地纹理糊成一片、低地消失。

**现在的做法**：每个 Voronoi 站点（Morph 的格 ≈1200wu）在<b>建 tile 时</b>选一次最终
条目，格内所有点共用 ⇒ 类型切换只发生在格边界、走原生 ±120 权重带。站点的随机数用
票槽下标 `u=(slot+0.5)/45`（与条目无关的均匀量，不引入新噪声、不依赖查询窗口或顺序）。

| 名称 | 含义 | 默认值 |
|---|---|---|
| `SITE_REACH_FRACTION` | 站点固定邻域半径 ÷ 区域尺度（1200wu ⇒ 336wu ≈ 672 格） | 0.28 |
| `MOUNTAIN_SHARE_OROGEN` | 造山带站点抽到山地的份额 | 0.60 |
| `MOUNTAIN_SHARE_COLLISION` | 碰撞带山地份额（再被碰撞抑制项压低） | 0.30 |
| `PLATEAU_SHARE_OROGEN` | 造山带高原份额 | 0.12 |
| `PLATEAU_SHARE_COLLISION` | 碰撞带高原份额（「高原跟碰撞」主项） | 0.45 |
| `COLLISION_MOUNTAIN_SUPPRESS` | 碰撞越强、山地让位给高原越多 | 0.55 |
| `RIFT_PULLBACK` | 裂谷把残余台地/山地压回谷底的份额 | 0.85 |
| `INTERIOR_DAMP` | 板内抽到山地的站点改丘陵族的比例 | 0.50 |

**为什么要「固定邻域」**：构造带真实半宽只有 760 格，比 Morph 的格（1200wu = 2400 格）
窄得多；只按格心距判「带内/带外」，带从格角穿过时整格都不触发 ⇒ 山带断成串珠。
邻域取 0.28×区域尺度（满强区 ≈ 带核心），保证窄带被连续格链覆盖。

**实测（局部窗口 A，真实 toml，2026-12-06 修复地壳硬边后）**：
带内主导山地 48.3%、带外 19.8%；山地权重比 2.37；
带内 Y P90 173.2 vs 带外 106.2（+67 格），峰顶 267.1 vs 174.7。

### 5.7 地壳反馈「硬边」修复（2026-12-06，用户圈图验收）

**症状**：用户在全览/局部图上圈出多处「地形类型之间的硬切缝合线」。

**定位**（`V2SlopeSectionProbe` + `V2CrustStepProbe`）：
- 硬切处 `eBase` 在 1~2 格内跳 10~16 格，`coveredHeight` 反而连续 ⇒ 不是类型混合；
- 二分对照组：只有「漂移+构造反馈」同时开才跳；
- 内部打印：`strengthDiv`（最近离散边界的强度）在 1~2 格内 **0 → 0.59**，
  经「地壳→基底」陡映射（近岸 ~1100 米/单位 c）放大成 10~40 格高差。

**修复**（`V2InfiniteCrustField.tectonicFeedback`）：
裂谷拉薄改用**局部离散度** `max(0, −convRaw)`（全对加权平均、无类型分箱，同断面平滑
−0.176→−0.207）。实测两处断面最大单步 crust 变化：0.47 → 0.006 / 0.18 → 0.08。

**判定口径**：后续凡是「把点值强度乘进地壳/基底」的项，都必须确认该强度场在
1~5 格尺度上连续；`strengthConv/strengthDiv` 这类「最近边界」量不可直接乘入，
除非先做空间平滑。

### 5.8 长折线修复：V2 的 C¹ 过渡窗口（2026-12-06，用户第二次圈图）

**症状**：高度图上出现横贯大陆的<b>长弧线</b>。它不是高差台阶（断面 `max|ΔY|` 只有
0.17 格/格），而是<b>坡度折痕</b>——斜率在 1 格内反号，被山体阴影照成一条线。

**定位**（`V2SlopeSectionProbe` + `MorphAlphaKinkProbe`）：
- 折线处 `dom=9`（复合配方）、`w1≈1.0`、覆盖层 `alpha=0` ⇒ 不是格边界、不是覆盖层；
- 沿同一条线打印 `DALES_GEO` 的 raw：z≈7788.9 处斜率由 −0.0007 变 +0.0011（反号）
  ⇒ 折痕就在配方内部；
- 根因：参考配方 `Billow` 是 `1−|perlin|`（零值线 V 折），dales 又用
  `PowerCurve(·,0.5)` 把"二次趋零"还原成 `|n|`（尖点）。`MorphNoise` 类注释
  早已登记「参考的 PerlinRidge/Billow 折痕照实复刻，若要圆化应另开节点」。

**修复（全部 v2-only；生产 `smoothWindows/smoothOverlay=false` ⇒ P1 SHA 逐位不变）**：

| 位置 | 原口径（生产） | V2 口径 |
|---|---|---|
| `HillsRecipe.dales` 选择器 | `Clamped(0.3,0.6)+Mapped`（线性） | `Smoothstep(0.3,0.6)` |
| `HillsRecipe.dales` 混合 | `Blend(0.4,0.75)`（线性） | `Blend(Smoothstep(0.4,0.75))` |
| `Billow` 绝对值 | `|n|` | `sqrt(n²+r²)−r`（`BILLOW_ROUND`=0.02） |
| dales `PowerCurve` 输出 | `v^0.5`（0 处斜率∞） | 再套一次 `sqrt(v²+r²)−r` |
| `MorphLandField` 覆盖层 alpha | 线性窗口 | `smoothstep(blendLow, blendHigh)` |

**实证**：同一断面折痕从「斜率 −0.06 → +0.17 格/格（1 格内反号）」变为
「−0.007 → +0.16 平滑过渡」；3 格/像素放大图上直边消失。

**★ 2026-12-06 第五次纠正后已圆化**：`PerlinRidge`（HILLS_2 振幅包络 / BADLANDS /
M1 山地脊线）在 V2 走 `PerlinRidge.ofScaleRounded(..., RIDGE_ROUND=0.02)`
（`sqrt(n²+r²)−r`），消除 `1−|n|` 在噪声零值线上的直边条带/三角面；
生产链 `round=0` 照实复刻，P1 逐位不变。台地 valley 仍用参考原式（本轮未改）。

**缓存身份**：`CACHE_SCHEMA_VERSION` 190→**191**；`ProcessContext`
`v2-envelope-10`→**v2-envelope-11**（仅 V2 圆化生效，生产逐位不变）。

---

### 5.9 恢复「多地形类型平滑衔接」：配方质量偏置（2026-12-06，用户第三次圈图/纠偏）

> ⚠ **2026-12-06 第五次纠正后已被 §5.12 取代**：逐点 `v2TypeBias` 不再用于默认链路
> （沿包络逐点改权重仍会留下结构性边界）。质量迁移改到**站点级一次决定**（§5.12），
> 格内不变、格界走原生 ±120 权重带。本节保留作历史记录。

**用户口径（原话）**：

> 「我说的旧版是我们之前处于细胞分布机制的版本。之前是细胞分布，现在换成了板块、
> 造山带等机制了而已。我们之前不是已经实现了多地形类型平滑衔接功能的吗？」

**定位（同窗 A/B，全部 500² / 中心 (4200,8400) / 20 格每像素 / 同种子）**：

| 组 | 开关 | 观感 |
|---|---|---|
| `1-after-4a` | 4b 之前 | 山地/丘陵/平原交错，边界自然 |
| `14-bg-nosite` | `-Dgeogenesis.v2SiteTypes=false` | 与 4b 之前一致 ⇒ **硬换条目是分离感的来源** |
| `14-bg-site` | 默认（阶段 4b） | 带内连成大片「山地省」「高原省」，省界像拼上去的 |

⇒ 结论：**衔接机制没坏，是 4b 的「站点硬换条目」绕过了它**。旧版的平滑来自
`MorphLandField.biasByTrend`（2026-11-16 阶段五）：会聚带把低地条目的**权重**
按比例迁给山地/高原，权重连续变化 ⇒ 地形在每个尺度上都渐变。V2 此前把 trend 关掉
（`trend = (TECTONIC_TREND && !v2Mode) ? … : null`），改用硬换条目，才丢了衔接。

**现在的做法**（`MorphLandField.setTypeBias` → `biasToHighland` / `biasToLowland`）：

- 只改 **18 条目权重**（质量迁移），**不替换站点条目** ⇒ 不存在类型省份/省界；
- 正份额：低地 → 山地 70% / 高原 30%（与旧版 `biasByTrend` 同一分配）；
- 负份额：山地/台地 → 丘陵 1/2 各半（「裂谷压低山地」，谷底不做玻璃板平地）；
- 强度来自 `V2BaseProvider.biasLayout`：与整体层构造带**同一个 760 格包络**
  （2026-12-06 起同用直算距离 `distConvDirect`，见 §5.10），不复用宽包络——
  宽包络会把山地成分漏到带外，触发契约探针「带外主导山地 ≤20%」；
- 生产模式不装该回调（`typeBiasFn == null`）⇒ 生产逐位不变、P1 SHA 不动。

| 名称 | 含义 | 默认值 |
|---|---|---|
| `V2_TYPE_BIAS` | v2 类型偏置总开关（⚠ 2026-12-25 已删除，旧 `-Dgeogenesis.v2TypeBias` 无代码读取） | 已移除 |
| `V2_TYPE_BIAS_MAX` | 带心最多迁给山地/高原的低地质量份额 | 0.50 |
| `V2_TYPE_BIAS_MAX_ROUND` | `max(orogen, collision)` 的圆化半宽（0..1 布局单位） | 0.02 |
| `V2_RIFT_BIAS_MAX` | 裂谷最多迁回丘陵的山地/台地份额 | 0.35 |
| `V2_SITE_TYPES` | 阶段 4b 硬换条目（⚠ 2026-12-25 已删除；现由 `V2SiteTypeSelector` 站点软份额取代） | 已移除 |

**验证**（2026-12-06 实测）：同窗三图对照 `compare-final-20261206.png`（A 硬换条目 /
B 无类型耦合 / C 权重偏置）；`runV2EnvelopeContractProbe` 全 PASS ——
顺序/窗口无关 676 点 0 不一致；带内山地权重 0.5115 / 带外 0.1882（比值 2.72，
带外主导山地 16.49%）；带内 Y P90 190.2 vs 带外 129.0（+61.2 格）；
边界/平顶 0。`runWorldgenGate` 全绿且 P1 双 SHA 复验不变
（productionCellSha=`0584ed82…`、landCellSha=`42899fb8…`、bitDifferent=0）；
`verifyV2` 全绿（契约 / 层一致性 / uplift 连续性 / 参数登记 / 纯度）。

---

### 5.10 造山带外缘集中坡折：类型化距离的弱票上界混合（2026-12-06，用户第四次圈图）

**用户口径（原话）**：

> 「无效，没解决我说的问题。我说的是造山带边缘啊。你没发现我画的这些不自然的红线
> 是在造山带边缘吗？我说的是这个没有达到平滑过渡。」

**定位方法**：扩展 `V2SlopeSectionProbe`，沿生产采样把最终 Y 拆成可加四项
（`Yramp + Ybelt + Ymorph + Yocean`，全用同一 `HeightCurve` 做累积差分），
并同时打印生产同一点的 `distConv / distRaw / distConvDirect`（块）与逐项退场宽度。

**北侧断面实测**（(2645,8090)→(2605,8145)，221 点，用户 TOML）：

| 量 | 断面起点 | 断面终点 |
|---|---|---|
| 真实到边界距离 `distRaw` | 402 格 | 517 格（沿断面走了 ~115 格） |
| 生产布局用的 `distConv` | 371 格 | **805 格**（多走了 290 格，约 3.8×） |
| 构造项 `beltE` | 0.0882 | **0**（真实 ~510 格处归零） |

⇒ `760` 格是**名义**半宽；`distConv` 在弱票区被
`satC = sumC/(sumC+1e-9)` 向 `SAT_DIST_CAP=2000wu` 混合，边缘被提前收窄，
最后 15% 幅值压进 ~24 格。基底与 Morph 局部项（gain / 类型偏置）共用这份布局距离，
所以两者在同一段一起收尾 ⇒ 视觉上一条「切出来的长肩线」。

**修复**（`TectonicField.Sample` + V2 两处包络）：

- 新增 `distConvDirect` / `distDivDirect`：同一组权重、同一次采样的
  `distC/sumC` 直算平均，只对「无汇聚/离散票」取 `TYPE_DIST_INF`，
  **不做**向 2000 的上界混合；
- `V2InfiniteTerrain.beltMetres` 与 `V2InfiniteUpliftField.layoutOf / siteLayoutOf`
  的距离包络改读直算字段（带心幅值、760 格 reach、门控全部不变）；
- 旧消费者（`TectonicTrend`、地壳反馈 `distCollision/distConv`）继续读原字段
  ⇒ 生产模式逐位不变，只有 V2 产出改变。

**验证（同种子、同 TOML、同断面）**：

| 断面 | 指标 | 修复前 | 修复后 |
|---|---|---|---|
| 北侧细断面 | 构造项 90–10% 退场宽 | 94 格 | **293 格**（s50=154、s1=409） |
| 北侧细断面 | 构造项最大坡度 | 10.0° | **2.7°** |
| 北侧细断面 | 合计最大坡度 | 17.3° | **6.0°** |
| 红线主法线（用户原标注） | 构造项 90–10% 退场宽 | ~100 格量级 | **459 格**（s50=331、s1=679） |
| 红线主法线 | 构造项最大坡度 | — | **3.0°** |
| 红线主法线 | 合计最大坡度 | 19.0° | **9.1°** |
| 南侧（反向） | 构造项 90–10% 退场宽 | —（旧断面在 ~50 格内完成） | **418 格**，最大 2.5° |
| 东侧 | 构造项 90–10% 退场宽 | —（旧断面 ~60 格内完成） | **487 格**，最大 2.7° |

同坐标外缘 Y：南侧抬高 2~9 格、东侧抬高 4~7 格后与带外低地连续接合；
北侧原 17.3° 的集中段变为 6.0° 的缓坡，用户原标注的主法线由 19.0° 降到 9.1°。
`V2EnvelopeContractProbe` 全 PASS
（带内/带外山地权重 0.5121/0.1904=2.69，带外主导山地 15.99%，
Y P90 差 57.2 格，边界/平顶 0）；500² 同窗统计几乎不变
（陆地 p50 100.5→101.8，带外主导山地 17.06%→16.67%）。

**缓存身份**：`PreviewDisplay.CACHE_SCHEMA_VERSION` 187→**188**；
`ProcessContext` 的 V2 基底身份 `v2-envelope-7`→**v2-envelope-8**。

**注**：§5.7 的 `strengthDiv→convRaw` 修复修的是另一条**地壳反馈**硬边（1~2 格内跳变），
不是这次红线的主因；两者都已保留。

---

### 5.11 第二轮排查：剩余裸 max 的圆化（2026-12-06，用户「还有其他类似边界」）

**排查方法**：

1. 以 500² 同窗图为中心，出四张 600² / 4 格每像素放大图
   （`build/v2-envelope/sweep-{nw,ne,sw,se}`），逐张看 height + rough；
2. 对可疑地形（西侧盆地边缘、裂谷谷壁、东北碰撞带）跑
   `V2SlopeSectionProbe`，按「基底 / Morph / 合计」拆坡度。

**结果**：没有发现新的「整条肩线」级别边界。西侧盆地边缘合计最大坡度 6.8°
（构造项仅 1.7°）；裂谷谷壁是连续坡度（约 20°~30° 的自然谷壁），`eBase` 逐点平滑；
东北碰撞带在 rough 图上基本全黑（无折痕）。原先红线的同类问题已由 §5.10 全局修复
（所有造山/裂谷带共用同一距离口径）。

**代码审计发现的两处裸 max**（项目硬规则禁止直接进地形）：

| 位置 | 原写法 | 现写法 | 圆化半宽 |
|---|---|---|---|
| `V2InfiniteCrustField` 拉张减薄正部 | `Math.max(0, −convRaw)` | `TectonicField.smoothPos(−convRaw, DIVERGENCE_ROUND)` | 0.02 |
| `MorphTerrainSampler.v2TypeBias` | `Math.max(orogen, collision)` | `TectonicField.smoothMax(…, V2_TYPE_BIAS_MAX_ROUND)` | 0.02 |

**实测影响**：裂谷过零断面（x=3400..3800, z=8100）修复前后 `eBase` 前 5 位一致，
Y 最大差 0.02 格；碰撞-造山过渡断面（z=7300，401 点）`max|ΔY|=0.05` 格
⇒ 两处原本都**不是**可见边界，本次属「消除规则隐患」的预防性修复，
不改变带心标定。若后续在别的种子/窗口出现同类折痕，优先检查这两处是否还有别的裸 max。

**缓存身份**：`CACHE_SCHEMA_VERSION` 188→**189**；`ProcessContext` `v2-envelope-8`→**9**。

---

### 5.12 构造只定「类型放置 + 各类型高度上下限」（2026-12-06 第五次纠正，现行）

**用户口径**：

> 「构造带这些是用来确定类型放置的位置的，地形类型会根据构造带在放置不同位置
> 有不同的地形类型高度上下限。」
> 「应该像我们的类型平滑过渡机制一样，软钳制而不是生硬地去控制。」
> （阶段 4 计划）「陆侧构造带不再作为第二套山体高度额外相加；类型在
> `MorphLandField` 的稳定站点上选择，用固定邻域覆盖窄带；不恢复逐点重分配。」

**为什么改**：2026-12-06 同窗 A/B 证明，旧链路（基底 `beltMetres` +0.17e +
`V2LandEnvelope` 全局增益 1.6 + 逐点 `v2TypeBias` 0.5）三条通道共用同一个
760 格布局包络；在布局 `saturate(convRaw/0.20)` 饱和的大片区域里三项都恒定最大，
把原本 `h≈0.03` 的低平类型场抬成一条沿构造等值线、均匀、像被钳制的山前带。
把三通道全关后，同一断面只剩 79.3→84.9（+5.6 格），带消失。

#### 5.12.1 站点软份额（类型放置）

- 每个稳定 Voronoi 站点（tile 构建时）仍从票槽得到一个**基条目**；
- 构造布局只给一个**连续迁移份额** `shift`（造山/碰撞为正、裂谷为负），
  用 `smoothstep`/`smoothMin` 软钳制（不再用 `min`/`saturate` 硬切）；
- 在站点上对 18 维权重**做一次** `biasToHighland` / `biasToLowland` 质量迁移，
  得到该站点的**混合权重向量**（不是硬换条目，也不是逐点改）；
- 格内固定；格边界仍走原生 **±120 格 `MorphBoundaryGeometry.progress` 平滑带**
  ——与旧 Voronoi 类型过渡同一机制，所以不会出现“省界”。

站点构造强度用固定邻域口径（`V2BaseProvider.siteLayout`，半径
`SITE_REACH_FRACTION×regionScale`），保证 760 格窄带被连续格链覆盖。

#### 5.12.2 各类型高度上下限（输出侧一次保序映射）

每个条目的基准高度范围 `[lo0_i, hi0_i]`（`h` 单位 = `coveredHeight`；
由 `runMorphEntryRangeProbe` 的 p01/p99 标定，源数据 `e → (e−0.02)/1.5`）：

| 条目 | `lo0` | `hi0` | 条目 | `lo0` | `hi0` |
|---|---|---|---|---|---|
| 0 PLAIN_GEO | 0.0013 | 0.0788 | 9 STEPPE+DALES | 0.0000 | 0.2419 |
| 1 STEPPE | −0.0089 | 0.0325 | 10 STEPPE+HILLS1 | 0.0000 | 0.3157 |
| 2 DALES_GEO | 0.0093 | 0.2905 | 11 STEPPE+HILLS2 | 0.0000 | 0.3019 |
| 3 HILLS1_GEO | 0.0960 | 0.3543 | 12 DALES+HILLS1 | 0.0184 | 0.3201 |
| 4 HILLS2 | 0.0678 | 0.3362 | 13 DALES+HILLS2 | 0.0184 | 0.3101 |
| 5 PLAIN+STEPPE | 0.0000 | 0.0704 | 14 HILLS1+HILLS2 | 0.0868 | 0.3344 |
| 6 PLAIN+DALES | 0.0075 | 0.2437 | 15 PLATEAU_REF | 0.0108 | 0.3344 |
| 7 PLAIN+HILLS1 | 0.0084 | 0.3131 | 16 BADLANDS | 0.0250 | 0.3678 |
| 8 PLAIN+HILLS2 | 0.0089 | 0.2956 | 17 M1_GEO | 0.0731 | 0.4900 |

**映射**（在 `MorphTerrainSampler` 的 v2 分支，替代全局 gain）：

```
lo0 = Σ w_i·lo0_i,  hi0 = Σ w_i·hi0_i        // 基准范围（按条目权重加权）
lo  = Σ w_i·lo_i(layout), hi = Σ w_i·hi_i(layout)   // 该处该类型的上下限
h'  = lo + (h − lo0)·(hi − lo)/(hi0 − lo0)   // 一次保序仿射映射
```

- `lo_i/hi_i` 由构造布局连续调整：
  - **造山**：抬高「山地/丘陵/复合」的 `hi`（平原/草原几乎不动）；
  - **碰撞**：优先抬高「高原」的 `hi`；
  - **裂谷**：压低「山地/高原」的 `hi`（谷底不抬 `lo`）；
  - 调整量本身用 `smoothstep`/`smoothMin` 软收，不做硬饱和。
- 端点用 `smoothMin/smoothMax` 软钳制，避免出现平台边。
- 火山 `volcanoEdifice` 纳入同一上限（不再用独立 gain）。

#### 5.12.3 删除/停用的旧通道

| 旧通道 | 处理 |
|---|---|
| `V2InfiniteTerrain.beltMetres`（基底 +0.17e / −0.025e） | **默认归零**（整体层不再加第二套山体高度） |
| `V2LandEnvelope.reliefGain`（1.6 / 0.5） | **默认停用**（由 §5.12.2 的上下限映射取代） |
| `MorphTerrainSampler.v2TypeBias`（逐点 0.5 / 0.35） | **默认停用**（由 §5.12.1 的站点软份额取代） |
| `saturate(convRaw/0.20)` | 改 `smoothMin` + `smoothPos` 软钳制 |

`V2InfiniteUpliftField` 的布局与 `distConvDirect/distDivDirect` 仍保留：
站点份额和高度上下限都读它；§5.10 的直算距离修复继续有效。

#### 5.12.4 已标定参数（2026-12-06 第一版）

| 名称 | 含义 | 值 |
|---|---|---|
| `SITE_REACH_FRACTION` | 站点固定邻域 ÷ 区域尺度 | **1.0**（约一个 Morph 格距；0.28 时份额几乎不生效） |
| `SHARE_HIGHLAND_MAX` | 造山/碰撞站点最多迁给山地/高原的低地质量 | 0.35 |
| `SHARE_RIFT_MAX` | 裂谷最多迁回丘陵的山地/台地质量 | 0.28 |
| `SHARE_ROUND` | 份额软钳制半宽 | 0.04 |
| `OROGEN_GAIN` | 满强度造山抬高类型上限（h 单位） | 0.42 |
| `COLLISION_GAIN` | 满强度碰撞抬高类型上限 | 0.30 |
| `RIFT_GAIN` | 满强度裂谷压低类型上限 | 0.20 |
| `MIN_SPAN` / `CAP_ROUND` | 范围最小跨度 / 端点软收半宽 | 0.05 / 0.02 |
| `LAYOUT_ROUND` | 布局饱和软钳制半宽 | 0.02 |

**首轮验证（默认参数）**：`runV2EnvelopeContractProbe` 四项全 PASS ——
顺序/窗口无关 676 点 0 不一致；带内山地权重 0.4749 / 带外 0.2505（比值 1.90，
带外主导山地 16.23%）；带内 Y P90 161.7 vs 带外 129.5（+32.2 格）；边界/平顶 0。
用户 TOML 的 A 段（x=2630）：红线处 Y 由旧 122.6 / 全关 84.9 变为 95.2，
构造项坡度 0°、Morph 最大 5.3°（旧合计 18°）——不再有 22 格基底楔形。

**缓存身份**：`CACHE_SCHEMA_VERSION` 189→**190**；`ProcessContext`
`v2-envelope-9`→**v2-envelope-10**。

---

### 5.13 第六轮：远场构造票翻转造成的「假裂谷断崖」（2026-12-06，用户第六次圈图）

**用户圈图**（`build/v2-envelope/rr-wide`，2200wu 同窗）：四处「被钳制」的直边——
左下台阶、左上山→丘梯级、中右带小湖的三角平台、右缘海岸/陆架直边。
此前的台地/平坦 PLAIN/PerlinRidge 判断都**不是**用户所指。

**定位工具（本轮新增）**：

1. `V2CrustJumpScanProbe`（`runV2CrustJumpScanProbe`）——在 2D 窗口逐点比较相邻
   `crust`，自动列出最大单步跳变。第一次扫（x 4900..5700 / z 10400..11150 wu，
   步长 2wu）就抓到 **543 处 |Δcrust|>0.05、406 处 >0.10、1814 处 >0.02**，
   全部沿同一条斜直边分布（x≈5476..5518，z≈10606..10636）。
2. `V2CrustStepProbe` 增加**内部反馈分项**（`V2InfiniteCrustField.feedbackDiagnostics`，
   与生产共用 `feedbackTerms`，只读不写）。关键读数（z=10628wu）：
   - 断崖两侧 `crust` 0.408 → 0.895，`Y` +32 格；
   - 到最近构造边界 **532wu（1065 格）**，`strengthConv/Collision/Div` 全为 0，
     `distDiv=2000wu`（无离散边界）；
   - 但 `convRaw` 在 **约 1wu** 内从 **−0.6487 翻到 +0.75**；
   - ⇒ `divergence=smoothPos(−convRaw)` 从 0.6487 → 0，`dCrust` 从 −0.324 → 0。

**根因**：`convRaw` 是「窗口内全部种子对」的加权平均，本身**没有"必须靠近边界"的约束**。
远离所有边界时，各对权重都很小且量级相近；两组 sn 相反的远场票，其权重比在
~1wu 内即可完成交叉（交叉宽度 ∝ σ²/prox，prox 越大越窄）⇒ 平均值翻转 1.4。
这不是裂谷，是**远场票平均的伪影**；它经地壳→高度映射放大成 32 格断崖与直边平台。

**修复**：`divergence` 再乘一个到**离散边界**的 C∞ 高斯软门：

```
divergence = smoothPos(−convRaw, DIVERGENCE_ROUND)
             × exp(−(distDiv·horizontalScale / DIVERGENCE_REACH_BLOCKS)²)
DIVERGENCE_REACH_BLOCKS = 350
```

`distDiv` 是 `TectonicField.Sample` 已有的「到最近离散边界距离」，带 `satD` 平滑饱和
（无边界时平滑趋于 2000wu，不会硬跳）。真裂谷边界（几十~几百格）仍满幅；
离边界 350 格≈0.37、700 格≈0.018、无离散边界（→4000 格）≈0。
门函数无阈值硬切，符合项目硬规则。

**验证**：

| 项目 | 修复前 | 修复后 |
|---|---|---|
| 同窗 `|Δcrust|>0.05` 相邻对（2wu 步长） | 543 | **0** |
| 同窗 `|Δcrust|>0.10` | 406 | **0** |
| 同窗 `|Δcrust|>0.02` | 1814 | **0** |
| z=10628 断面 crust（x 5499→5510） | 0.41→0.89 断崖 | **0.8334 平滑** |
| 700² 同窗出图（`rr-gate` vs `rr-wide`） | 三角平台/直海岸/湖 | **全部消失，海岸自然** |
| 陆地占比 | 79.11% | 84.37% |
| 陆地坡度 >45° / >60° | 0.11% / 0.07% | **0.00% / 0.00%** |
| `V2FeedbackProbe` | PASS | **PASS**（碰撞 0.833 > 全球 0.572 > 张裂 0.491；差 0.125→0.342） |

`rr-gate` 的契约仍 PASS（非有限值 0、越界 0）。

**缓存身份**：`CACHE_SCHEMA_VERSION` 191→**192**；`ProcessContext`
`v2-envelope-11`→**v2-envelope-12**。

**给后续的判据**：凡「把点值强度乘进地壳/基底」的项，除了 1~5 格连续性，
还必须确认该强度**只由附近边界主导**；全对加权平均在场远离边界时不可信
（权重都小，比值可极快翻转）。同类候选：`compression/margin` 已由
`strengthCollision/subduction` 的 `soft=exp(−prox/40)` 天然局域化，
但若未来改回用 `convRaw` 类量，必须同样加距离门。

---

### 5.14 第七轮：Y 形折痕（复合 alpha + 台地阶地，2026-12-06 用户第七次圈图）

**症状**：用户圈出的 Y 形折痕（顶点在 ≈(4535, 9940)wu，两支沿东北/西南展开），
以及同一区域若干细小直折线。断面 `max|ΔY|` 只有 0.2~0.5 格/格，是**折痕**不是断崖。

**排查工具（本轮新增）**：
- `V2CreaseScanProbe`（`runV2CreaseScanProbe`）：2D 窗口按二阶差分
  `|Y(x+1)−2Y(x)+Y(x−1)|/step²` 找折痕，输出坐标 + 曲率 + 该点 18 条目权重。
- `MorphAlphaKinkProbe` 扩展：`entry=-1` 扫全部条目 raw 的曲率；
  `entry=-2` 用 `MorphKernel.stages()` 把 `sampleLand` 拆成
  `[rawMixed, afterTerrace, afterErosion, amp, bias, value, out]` 逐段比曲率。

**两个独立病因**：

1. **共享台地阶地的索引错位（主因）**
   - `MorphKernel` 的 `Terrace` 用 `indexBySpacing=false`（`floor(v*4)`，带宽 0.25），
     而台阶值间隔是 `1.05/3 = 0.35`。第 3 带窗口上界 0.805 越过带边界 0.75：
     带内末点输出 ≈0.751，跨过 v=0.75 立即返回末级 1.05 ⇒ **0.3 的硬跳变**。
   - 台地权重只有 8.9% 时仍按比例混入 ⇒ 0.027 h ≈ 6 格，沿 v=0.75 等值线成 Y 形折痕。
   - 这正是 `PlateauRecipe` 在 2026-11-21 用 `indexBySpacing=true` 修过的同一个 bug；
     kernel 那次 A/B 的测点被覆盖层（alpha=1）遮住，误判为"无影响"（注释已更正）。
   - 修复（仅 V2）：`Terrace` 增 `smoothWindows`；V2 走
     `indexBySpacing=true` + **单段 smoothstep**（整窗 0..1 平滑抬升，C¹），
     台地形态保留、陡坎消失。

2. **复合 alpha 的线性窗口**
   - `MorphLandRecipe.alpha` / `Entry.alpha` 用 `clamp((selector−0.375)/0.25)` 线性窗口，
     两端导数从 0 突变为常数 ⇒ 沿 selector 等值线留折痕。
   - 修复（仅 V2）：`Entry.smoothAlpha` + `MorphLandRecipe.alpha` 套 smoothstep。

**★ 试过但撤销的修法**：站点边界距离改 `smoothMin(8wu)`（想消折线顶点中轴线的
梯度折转）。实测**在站点边界上产生串珠状点线**（`rr-gate2`/`rr-gate3` 新增，
`rr-gate` 无）—— 逐段链式软 min 会让距离沿边界周期起伏。已完整撤销
（`MorphLandField` 恢复硬 `min`，`weights/signedDistance/bandDistance` 签名复原）。

**验证**：
- 折痕顶点断面逐段曲率（z=10392 线段）：修复前 `afterTerrace` 段 0.0019（其余段 ≤0.00005），
  修复后全段 ≤0.00008 —— 台地硬跳来源消失。
- `V2CreaseScanProbe` 同窗（4400..4800×9800..10400，步长 2wu）：
  修复前最大曲率 0.257 @ (4792,10392)（就是台地硬跳点）；修复后**该点从排名中消失**，
  窗内最大值降为 0.165 @ (4586,9862)。
- 但 (4586,9862)/(4534,9942) 一带仍有 0.13~0.17 的**弱边界**：逐段分解显示它**不在**
  台地/侵蚀段，而在复合 raw 的 alpha 过渡（PLAIN_GEO ↔ HILLS2 的纹理强度渐变）。
  V2 已把 alpha 改成 smoothstep（高度 C¹）；若用户仍嫌这条纹理过渡太"硬"，
  下一步是**加宽 alpha 窗口**（`ALPHA_LO/HI` 从 0.375/0.625 放宽）或对纹理强度单独平滑，
  属视觉偏好决策，需另行裁定。
- `rr-gate4` 同窗图：原 Y 形折痕的"锐利小陡坎"消失；站点边界**无**串珠点线
  （对照 `rr-gate3`——那版被试后撤销的 smoothMin 引入了串珠伪影）。
- `runP1CellRenderProbe`：`0584ed82…` / `42899fb8…` **逐位不变**（修复仅 V2 分支）。
  ⚠ 本轮曾因 `preBad` 重构误返 `[1]`（漏掉山顶侵蚀纹理）导致 P1 漂移
  （`32241209…`），已改为 `[2]` 并复验。
- `runWorldgenGate` 全绿（含 P1、verifyBaseCore、构造/水文/矿脉等全部探针）。

**缓存身份**：`CACHE_SCHEMA_VERSION` 192→**193**；`ProcessContext`
`v2-envelope-12`→**v2-envelope-13**。

---

## 5.15 软钳制（2026-12-07，用户口径：不能硬钳制）

> 背景：用户圈出的直线“折痕/接缝”与硬钳制边界对应。原则：值域只在渐近意义上有界
> （`tanh` / logistic 软正部），不再出现「触顶后恒等」的段；膝宽按空间尺度取，
> 且远场误差 ≤2%。

| 常量 | 值 | 位置 | 含义 |
|---|---|---|---|
| `DIVERGENCE_KNEE` | 0.12 | `V2InfiniteCrustField` | 张裂减薄正部的膝宽（convRaw 单位）；取代 `smoothPos(·,0.02)` 的硬钳 |
| `GATE_CENTER` | −0.15 | `V2InfiniteCrustField` | 陆核门控 tanh 的中心（rawLobe 单位） |
| `GATE_SLOPE` | 5.0 | `V2InfiniteCrustField` | 陆核门控 tanh 斜率；陆上 ≈0.92~0.99，深海 ≈0 |
| `SUBDUCTION_KNEE` | 0.08 | `V2InfiniteCrustField` | 俯冲项 `softPos(strengthConv−collision)` 的膝宽 |
| `CRUST_TANH_SLOPE` | 3.3333333 | `V2InfiniteCrustField` | 地壳值 tanh 映射斜率（零处斜率与原 smoothstep 一致）；两端永不等于 0/1 |
| `LAYOUT_KNEE` | 0.05 | `V2InfiniteUpliftField` | 布局软 0..1 收束的膝宽（softplus 差式）；0.02 时等价于硬钳，0.05 时内部 `v∈[0.05,1]` 与恒等差 <0.005 |

配套（非常量）：`MorphKernel.CLAMP_KNEE`（复合条目软正部，V2）、
`MorphTerrainSampler.E_SOFT_KNEE`（输出侧 max(0,·)）、`V2TypeHeightRange.softCap`
（softplus 差式双向收束）、`MorphLandField.E_SOFT_KNEE`、`feedbackEnvelope` 的 tanh 渐隐、
`precursorContinental` 的 tanh 映射、`morphGate` 窗放宽到 1.05（V2）。

**2026-12-07 补（用户圈出的残余直线，剖面实证）**：旧 `saturate`
（`1 − softPos(1 − softPos(v))`）在 `v<0` 时返**负值**，而 `BaseTerrainProvider.Layout`
的 `clamp01` 把负值硬截为 0 ⇒ `convRaw=0` 等值线两侧形成「恒 0 平台」，边界上曲率跳变，
经 `V2TypeHeightRange` 上限放大成可见直线。已改 softplus 差式
`k·(softplus(v/k) − softplus((v−1)/k))`（值域严格 (0,1)，无负尾、无平台），
并删除 `Math.min(1,·)` 冗余硬截。同窗口剖面 `t=−1.40` 处 `mapHi` 的 d2 由 3.9e-4
降到 1.2e-5，高通图上的连续直线消失（只剩噪声纹理）。
同时修正 `softCap` 旧式：原式在靠近下界处整体抬升（`v=lo` 偏移 ≈0.7k），
现改为对称 softplus 差式，内部真正恒等。

**实测效果**：同窗（60wu，中心 4520,9868）检测直线 1 的阴影对比（法向梯度 p90）
由 **4.6 → 2.1**（软钳制一轮，−54%）；残余直线经上述 saturate 修复后**消失**。
P1 双 SHA 未变（`0584ed82…` / `42899fb8…`）。

**2026-12-07 再补（500wu 局部图上的细“裂纹/闭合小环”）**：`Terrace` 在
`smoothWindows && indexBySpacing`（仅 V2）下用 `floor((v−inMin)/spacing)` 取「下方台阶」，
但斜坡窗口以该台阶**下沿**为中心、一半跨进下一档 ⇒ index 在 `v=k·spacing` 切换时两侧
公式不等，输出跳 `spacing/2`。剖面实证：`source` 由 0.300016 平滑降到 0.299993 时，
`terrace` 输出由 0.450040 跳到 0.300000（Δ=0.15），乘台地权重后高度阶跃 0.0015h
（≈0.25 格）——阴影上就是细裂纹，闭合小环是其等值线。修法：取**最近**台阶
（`+0.5`）、窗口完全落在该档内；`MorphNoise` 与 `MorphNoiseEval` 两条路径同步。
生产 `smoothWindows=false` 走原分支，P1 逐位不变。

**缓存身份**：输出已变，`CACHE_SCHEMA_VERSION`（196）与 `ProcessContext`
V2 基底身份（`v2-envelope-16`）已递增。

**2026-12-07 三补（500wu 图上“贯穿长直线”的最终归因：诊断阴影的终止线 clamp）**：
把同一高度场换光照方向重渲（仅改 `-PlightX/-PlightY`），直线从
`(507,263)–(780,430)` 移到 `(553,183)–(873,501)` ⇒ 直线随光照移动，**不在高度场里**。
根因是诊断 hillshade 的 `sh = 0.35 + 0.85·clamp(dd, 0, 1)`：`dd=0` 的明暗终止线外侧
被压成恒 0.35 平台，边界即一条随光照移动的长线。改为无 clamp 的
`sh = 0.55 + 0.45·dd` 后，500wu 图最长非标签线状分量由 **6622 px 降到 804 px**
（其余为自然纹理/短边）。该修改只在 `diagnostics/**`，不影响产出、不升缓存。

另：排查中实测 3D `Simplex3` 在 `z=0` 平面（coast/warp 取样面）存在真断点
（1e-5 wu 步长跳 `3.7e-3`，`max/p99≈374`）；但其经地壳→高度后的幅度仅
`~0.006` 格，与上述长线无关。2D 噪声替换会改变海岸图案并使 V2 契约
「带内外 Y 差 ≥30 格」降到 27.9 ⇒ **已回退**。2026-12-24 已改为面附近平滑归零
（见 §5.31），不再替换 2D 噪声。

**2026-12-07 四补（用户第二轮圈图：①lobe 弧线 + ⑧→⑨ landlocal 双线）**：
先按「C¹ 坡度折转」重做判据 —— 沿法向剖面把步长从 0.4wu 细到 0.05wu，
比较二阶差分 d2 的缩放：平滑（C²）d2∝步长²（比值≈4）、坡度折转（C¹）d2∝步长（≈2）、
值跳变（C⁰）d2 恒定（≈1）。判定结果：
- 折痕 A（lobe 弧线，drift 坐标）：lobe/crust/ebase/h/landlocal/e/y 全部 r≈3.7~4.0
  ⇒ **平滑**。弧线是 8-bit 截断量化在平滑场上的等值带拥挤（|∇| 极小处带距收缩），
  不是地形折痕。
- 折痕 B（landlocal 双线，B2 剖面 t=−41.1）：全部 r≈3.7~4.0 ⇒ **平滑**；
  t=−24.7 处 crust/ebase/coast 有值跳变（r≈1.5）但 y 基本平滑（r≈3.18）——
  即 3D Simplex3 z=0 的已知值跳变，经地壳→高度后幅度 ~0.002~0.004 格。
- 同判据复核 E 线（t≈−39.4，coast 真跳变）：y 的 d2 不随步长缩小 ⇒ 确为
  Simplex3 z=0 值跳变线；幅度 0.0025 格（C⁰ 值跳），游戏内不可见。

**修复 1（诊断污染）**：`V2StageRenderProbe.write()/writeFixed()` 的 8-bit 截断量化为
假折痕源（违反「调试不得污染视觉判断」）⇒ 两处加 Bayer 4×4 有序抖动（±0.5 LSB，
只改呈现不改数值）；拼图缩略图改 LANCZOS 重采样。抖动后锯齿等值带消失。

**修复 2（V2 圆化断线）**：`MorphCatalog.hills1()/hills2()` 构造 `HillsRecipe` 时未传
`smoothRecipeWindows` —— 191 记录的「HILLS_2 PerlinRidge |n| 圆化（仅 V2）」实际恒不生效
（生产口径被带进 V2）。实测证据：B2 剖面双线处 `ridge≈0.817/0.819`（值域顶
0.7286..0.8273）＝两条 |n| 零线交叉。现与 `dales()` 同式传入
`smoothRecipeWindows(=v2Mode)`；生产 `false` 逐位不变（P1 双 SHA 通过）。

**2026-12-07 五补（用户圈图：⑩region→⑪hMapped 对比指出「过渡带被钳制」）**：
按用户指认补齐完整阶段链（此前漏了 MorphLandField 装配段与类型映射段）：
新增图层 mask / 覆盖 alpha / 覆盖前 region / 旧覆盖族 / hMapped / 局部增益 k。
- 覆盖层排除：全窗 mask≈0.39~0.42（阈值 0.55/0.78），覆盖 alpha **恒 0**；
  `TectonicTypeDistribution`（构造重分配配方权重）2026-12-04 已停用、无调用。
- **定位（mapk 图层实证）**：`V2TypeHeightRange.map` 的仿射增益
  `k = (hi−lo)/(hi0−lo0)` 在全窗从 **1.9（造山侧）降到 0.78（裂谷侧）**，
  其过渡带与用户圈区逐点重合 ⇒ 过渡带的整条局部起伏被按 0.78 等比压平。
  这与文档批评过的旧版「全局增益 1.6/0.5 把类型场压成均匀钳制带」是同一机制，
  只是从常数增益变成空间变化增益。
- **修复（两轮）**：
  ① 增益下限从 0 提升到 1；初版用 `max(1,k)` —— 用户圈图指出 ⑪b 生效增益上
     **k=1 处被硬切换切出一条直线**（违反"不能做生硬的机制"）；
  ② 改为 C∞ 软下限 `gain = 1 + softPos(k−1, GAIN_KNEE=0.15)`：k≫1≈k（造山拉伸），
     k<1≈1（不压缩），k≈1 平滑过渡。保序性不变。
- 缓存 198 / `v2-envelope-18`；生产不经过 `V2TypeHeightRange`，P1 逐位不变。

**2026-12-08 六补（用户口径：整个世界都要像类型过渡一样自然——禁止机械/规律过渡）**：
全面审计 V2 主链的"机械"点后，修两处：

1. **复合选择器多倍频（V2）**：`MorphCatalog.buildComposites` 的选择器原为
   `Perlin(600, 1 倍频)` —— alpha 等值线是横贯 300+wu 的平滑长条，过渡带读作
   "规律带"。V2 改为 3 倍频（600/300/150）并归一化回单倍频幅度（×0.5/0.875），
   过渡带宽不变、边界变为有机不规则。生产 1 倍频原样 ⇒ P1 逐位不变。
2. **HeightCurve 水线斜率连续化（仅 v2 预设）**：旧式海侧 127 格/e、陆侧
   236 格/e，在 e=0（水线）处导数跳变 86% ⇒ 沿岸一条坡度折痕。现 |e|<0.10
   内用 smoothstep 把斜率从海侧值 C¹ 过渡到陆侧值；两端斜率与旧式一致，
   远离海岸高度不变。

审计未发现问题的点（已核对）：`siteEnvelope`（cos² 平段，C¹）、
`V2InfiniteCrustField/InfiniteTerrain.smooth`（smoothstep，端点导数 0）、
`composeUnifiedE`（线性混合）、`feedbackEnvelope`（tanh 渐隐）、
`site weights`（跨站点单步最大跳变 0.006，连续混合）。
`MorphNoise` 的 `clamp(signal·amp,0,1)`（Billow/PerlinRidge 倍频间权重反馈的硬钳）：
按用户指正——该硬钳的边界是一条沿 |n|≈0.293 的<b>规律等值线</b>，属"机械机制"类
（此前用 C⁰/C¹ 判据测不到，判据不适用）⇒ 已改 C∞ 软饱和
`softSaturate01(x, WEIGHT_KNEE=0.10)`（softplus 差式，仅 V2 round>0；生产原样）。

**2026-12-08 六补续（归一化纠正）**：多倍频选择器初版按**峰值**归一（×0.571）
导致 alpha 统计偏小、几乎全 0（整窗退化为纯 PLAIN）；改按 **RMS** 归一
（×0.875：3 倍频 σ≈0.573×0.35 vs 单倍频 0.5×0.35），恢复 alpha 分布与类型平衡，
同时保留多倍频带来的有机边界细节。缓存 203 / `v2-envelope-23`。

**缓存身份（当时）**：`CACHE_SCHEMA_VERSION=204`、`ProcessContext`
V2 基底身份 `v2-envelope-24`（复合选择器多倍频 RMS 归一 + 水线斜率连续化 +
权重反馈软饱和 + v2 海洋局部层恢复）。

## 5.16 海洋局部层恢复（2026-12-08，用户看图发现 V2 海底无地形）

**现象**：`build/v2-envelope/coast8000/height.png` 中 8000wu 海底全是深蓝平滑面，
没有海山、洋中脊、海沟或深海丘陵。

**根因**：v2 链路把海洋局部层在两边同时关掉了，而替代它的层已退出高度：
1. `MorphTerrainSampler` 构造条件 `TECTONIC_FEATURES && !v2Mode` ⇒ v2 下
   `OceanFeatures` 为 `null`（洋中脊/海山/弧沟消失）；
2. `terrainSample` 在 v2 下 `ts = null`、`crustDelta = 0` ⇒
   `CrustField.oceanLocalDelta` 也不跑（岛链/海沟/深海丘陵消失）；
3. 2026-12-04 Step 2 之所以关闭它们，是让 `V2InfiniteUpliftField` 接管
   「海沟/弧/洋中脊」；但 2026-12-06 第五次纠正让整体层退出高度
   （`V2InfiniteTerrain.sampleLayout` 的 `metres = ramp`），接管已不存在。
   结果：海洋高度只剩 `ramp(c)`（深海 −4500 → 陆架 −160）的平滑基底。

**修复（仅 v2 模式；生产路径逐位不变）**：
- `MorphTerrainSampler` 构造改为两模式共用 `OceanFeatures`；
  v2 分支的海山深度门控用 **V2 同源基底**（`V2BaseProvider.sample().baseE()`）
  与 **V2 crust 作为 `continental01`**，避免把海山撒到 V2 陆地上
  （生产 eBase 的大陆位置与 V2 独立，影子实测符号一致率 60.4%）。
- `terrainSample` 恢复 `tectonic.sample(x, z)` 与 `CrustField.oceanLocalDelta`；
  v2 的 `ts` 来自共享的 `TectonicField(V2_REFERENCE)`，`landWeight` 来自
  `V2BaseProvider` ⇒ 海洋特征与 V2 板块边界/大陆同源。
- `age01` 仍取生产年龄场（V2 无等价物，只调沉积物厚度，不决定陆海）。

**验证**：
- `runP1CellRenderProbe`：`productionCellSha=0584ed82…`、
  `landCellSha=42899fb8…`、`landCells=572736` **逐位不变**；
- `verifyV2` / `verifyBaseCore` / `runWorldgenGate` 全项 PASS；
- 重出 `coast8000`：洋中脊脊带、海山鼓包、深海丘陵纹理可见，契约
  「非有限值 0 / 越界 0」保持 PASS。

**缓存**：204 / `v2-envelope-24`。

## 5.17 海洋层第二轮：去岛链宽带 + 同源扭曲 + 深度映射修正（2026-12-08）

**用户反馈**：`coast8000` 海底形态不自然 —— 右上宽而平的浅色带、沿板界的近直线/Y 结。

**归因**（新探针 `runV2OceanComponentProbe`，同窗 8000wu，n=240）：
- 海洋平顶点 **555/27422（2.02%）**，主因 **555/555 都是 `crustLocal`**；
- 代表剖面 (7108–7268, 6270)：`base=−0.336`、`crustLocal 0.36–0.48e`、
  `featureLocal=0`，被海床守护统一钉在 **−0.02000**；
- `distRaw` 沿 x 线性变化 ⇒ 板界未扭曲（`V2_REFERENCE` 的 `warpAmplitudeWu=0`）。

**四个根因**：
1. `CrustField.oceanLocalDelta` 的 250wu κ 岛链带把整条汇聚边界抬向 islandTarget，
   在 V2 深基底上超量后被 `SEABED_MARGIN=0.02` 守护截到 −0.02e ⇒ 宽平台；
2. 生产的米→e 是 11000m/e，V2 是 4891m/e，直接沿用放大 2.25 倍；
3. 海床守护 `smoothMin(excess,0,knee)` 在超量≫膝宽时恒返回 0 ⇒ 精确钉死；
4. V2 深海 e≈−0.336 已贴着 v2-512 海床下限 −0.339，负向特征没有空间。

**修复（仅 v2 路径；生产逐位不变）**：
- 新增 `CrustField.oceanLocalDeltaV2`：去掉岛链宽带，只保留
  深海丘陵（400m，500/250/125wu 三倍频）+ 窄海沟（2000m，30wu，
  按剩余海深软收束）；米→e 用 V2 口径 4891m/e。
- `V2BaseProvider.SEA_DEPTH_E` **0.55 → 0.32**：原值超出 v2-512 可用深度
  （(63−20)/127≈0.339e），使深海整体触底；0.32 让参考深度占满可用海深
  并留出局部特征余量。
- 海洋特征改用与 V2 地壳同源扭曲采样：
  `V2InfiniteTerrain.warpedTectonicSample` → `V2BaseProvider.oceanTectonics`
  → `MorphTerrainSampler` v2 分支的 `ts`。V2_REFERENCE 关闭了生产域扭曲，
  此前海洋层拿未扭曲板界 ⇒ Voronoi 直线/Y。
- `MorphTerrainSampler` 新增 `v2Base` 字段；海山深度门控同步改用
  V2 局部层口径（`oceanLocalDeltaV2` + 扭曲 `ts`）。

**复测**：
- 平顶点 **555 → 0**；海洋 e 分位 p50 −0.329 → **−0.205**、
  p05 −0.340 → **−0.235** ⇒ 深海不再触底，出现真实起伏；
- P1 双 SHA **逐位不变**（`0584ed82…` / `42899fb8…`）；
- `verifyV2` / `verifyBaseCore` / `runWorldgenGate` 全 PASS；
- `coast8000` 重出图：宽平带、直线/Y 消失，洋中脊带/海山/丘陵呈弯曲有机形态。

**缓存**：205 / `v2-envelope-25`。

## 5.18 大陆格距 11500 → 9000（2026-12-08 用户裁定）

**用户口径**：板块间距保持 **3600 格不动**；大陆相对板块差距过大
（现实大陆/板块直径比约 0.55~0.9），且陆地占比 41% 偏高 ⇒ 大陆格距改为 **9000 格**。

**A/B 依据**（板块 3600，同窗 12000wu）：

| 大陆格距 | `LAND_TARGET` | 实测陆地 | 主瓣直径 | 大陆/板块直径比 |
|---:|---:|---:|---|---|
| 11500（旧） | 0.38 | 41.50% | 5520–12650 | 1.5–3.5× |
| 6500 | 0.32 | 26.12% | 3120–7150 | 0.87–1.99× |
| 5000 | 0.30 | 22.82% | 2400–5500 | 0.67–1.53× |
| 6500 | 0.36 | 29.61% | 3120–7150 | 0.87–1.99× |
| **9000（裁定）** | 0.38 | coast8000 窗口 43.2% | 4320–9900 | 1.2–2.75× |

**改动**：`V2InfiniteCrustField.DEFAULT_CONTINENT_GRID` 11500 → **9000**。
诊断覆盖保留（默认值分别对应新常量）：
`-Dgeogenesis.v2ContinentGridBlocks`、`-Dgeogenesis.v2LandTarget` —— 全仓各只在一个方法读取，
默认不设时逐位走新常量（旧 `-Dgeogenesis.v2ContinentRadiusScale` 已删除）。

**验证**：P1 双 SHA 不变（`0584ed82…` / `42899fb8…`）；
`verifyV2` / `verifyBaseCore` / `runWorldgenGate` 全 PASS；
coast8000 窗口陆地从 52.2% 降至 **43.2%**，海洋特征（洋中脊/海山/丘陵）形态保持。

**缓存**：206 / `v2-envelope-26`。

## 5.19 V2 群岛：按“小号大陆”实现（2026-12-08）

**用户口径**：岛屿本质与大陆相同，只是尺寸不同 ⇒ 直接复用大陆的陆瓣、海岸噪声与
过零判据，不另造岛体/出水系统。

**实现**：`V2ContinentLobeFields` 增加两层微陆，均使用同一个
`V2ContinentLobe.Lobe`、同一个 `value()` 最大值合成和同一套海岸噪声：

1. **卫星微瓣**：主陆核外缘 5~8 枚（概率 0.65），分布在多个方向，让近岸有零散小岛；
2. **独立微陆格点**：`MICRO_GRID=2400` 格、概率 0.45、每格 1~3 枚小瓣，
   外海群岛由它产生。

微瓣 `refR` 取自身半径的一半，保证小陆核能独立过零成岛；没有单独的岛体高度场，
`MorphTerrainSampler` 不需要特殊出水通道。先前的独立加性群岛实验
（`V2ArchipelagoField`）已删除。

**参数（首版）**：

| 参数 | 值 |
|---|---|
| `MICRO_GRID` | 2400 格 |
| `MICRO_PROB` | 0.45 |
| 微瓣半径 | 0.022~0.050 × 大陆格距（约 200~450 格） |
| 卫星微瓣 | 主瓣外缘 1.25~1.55r，5~8 枚，概率 0.65 |
| 微瓣 `refR` | 自身半径 × 0.5 |

**观察**：
- 4000wu 窗口出现多颗带自然岸线的小岛；
- 12000wu 窗口呈现成组/成串群岛，不再是点阵或圆环；
- 岛屿地形继承大陆的平原/丘陵/海滩分类；岛弧与热点链尚未实现。

**缓存**：207 / `v2-envelope-27`。

## 5.20 大陆架/陆坡：按 Wegener 的被动/活动陆缘机制（2026-12-08）

**用户反馈**：岛屿像凭空浮在深蓝上、没有陆基；整体看不到大陆架等应有的地理内容。

**参考核对**：
- **Wegener**（`MacroTerrain.java:139-144, 1770-1773`）：
  `SHELF_CB_ACTIVE=0.52 / SHELF_CB_PASSIVE=0.34`，`SLOPE_C0=0.04`，
  `PASSIVE_LO/HI=1500/3800`（离板界距离）——陆架坡折随被动/活动陆缘连续插值，
  被动陆缘陆架宽、活动陆缘窄；陆坡从地壳值 0.04 就开始。
- **worldgen**（`elevation.rs:334-404`）：按“离岸距离”做 chamfer 陆架，
  近岸浅、向外加深；但其全图 BFS 不能直接用于无限点采样。
- **planet-simulation**：没有独立陆架段，主要靠 coast 噪声；不作为陆架依据。

**实现**（V2，`V2InfiniteTerrain`）：
- `sampleLayout` 一次采样构造场，取 `passive = smoothstep(1500, 3800, ts.dist())`；
- `ramp(c, passive)`：
  `cb = lerp(0.34, 0.52, passive)`，
  `abyss → shelf` 用 `smooth(0.04, cb, c)`，`shelf → coast` 用 `smooth(cb, 0.56, c)`；
- 陆架深度锚点 `-900m`（V2 海深映射后约 5 格；旧的 -160m 只有约 1 格，不可见）。

**效果**：
- 大陆与岛屿外围出现成片浅色陆架，岛体坐在浅平台上，不再直接贴深蓝；
- 陆坡从深海到陆架连续过渡，海岸不再是一条“深蓝切绿色”的边；
- 岛与大陆共用同一套陆瓣/陆架逻辑，没有独立岛基。

**验证**：P1 SHA 不变；`verifyV2` / `verifyBaseCore` PASS。

**缓存**：207 / `v2-envelope-27`。

## 5.21 造山带被"中性带"切断 + 幽灵距离：布局距离/强度改用几何口径（2026-12-09）

**用户反馈**：`layout.png` 红圈处绿色造山带呈**透镜状断开、两段错开**，且"明显颜色突变、不平滑"。

**定位（1wu 步长剖面 + 逐对权重打印）**：

1. **第一层（强度）**：红圈处 `strengthConv≈0.126`、`strengthDiv≈0.798` 恒定，
   但 `convRaw`（带符号净平均）从 −0.055 连续变到 +0.046 —— 穿过 0。
   `layoutOf` 旧式 `orogen = saturate(convRaw/REF)·land·convEnv` 把净平均当强度，
   汇聚票与离散票相互抵消 ⇒ 造山带沿 `convRaw=0` 被切成两段。
2. **第二层（距离，真正让画面"突变"的）**：`distConvDirect = distC/sumC` 是**权重平均**。
   当本地没有任何汇聚边界时 `sumC` 可低到 1e-13，一个 `w<1e-5` 的远场"幽灵对"
   就能主导平均 ⇒ 距离在 1wu 内从 137 跳到 341；亮绿透镜本身就是幽灵距离画出来的。
3. **第三层（剪枝）**：唯一一条真实汇聚边界对在 `excess` 越过 `w<1e-6` 阈值时被
   `continue` 整条丢掉 ⇒ `distConvMin` 从 268 变 `TYPE_DIST_INF`，再次硬跳。

**修复**（`TectonicField` + `V2InfiniteUpliftField`）：

- `Sample` 新增 `convPos/convNeg`：`Σw·max(0,sn)/Σw` 与非负对称量（纯边界上等于 `convRaw`）；
- `distConvDirect/distDivDirect` 改为**逐对几何最小值**：
  `min(0.5·prox + excess)`，在**权重剪枝之前**累加（只读几何量，不动生产累加器）；
  `excess` 天然惩罚"非最近两枚种子"的远场对，min 与权重尺度无关；
- 布局带强度用 `convPos/convNeg`，并按 `convPos/(convPos+convNeg)` **软分配**，
  避免两带叠加成第三种颜色。

**验证**：
- 用户红圈椭圆内：`oro` 最大梯度 **0.134 → 0.031**（4.3×），`col` 0.083 → 0.020（4×）；
  剖面 `orogen` 连续，`dConv` 249→286 无 INF 跳变；
- `verifyV2` / `verifyV2ParameterRegistry` / `verifyBaseCore` PASS；
- P1 双 SHA 逐位不变（只改 V2 消费的类型化距离字段，生产累加器零改动）。

**顺带修正**：`V2UpliftContinuityProbe.checkCoastWall` 的采样窗按新海岸位置东移
（大陆格距 9000 后原窗口全落在大陆内部，`tested=0` 空转误报）。

**缓存**：208 / `v2-envelope-28`。

## 5.22 群岛 = 陆地生成机制的小尺寸类（2026-12-09）

**用户口径（两次纠正）**：
1. 第一版把岛做成"大陆海岸外的卫星瓣"——概念就错了：那是另造一种岛。
2. 正解：**用生成大陆的同一套机制，产出大小两种陆地尺寸类**。群岛不是特殊对象，
   只是同一套 Lobe / 海岸 / 陆架 / 气候产出的小尺寸陆地。

**实现**（`V2ContinentLobeFields.buildLobes`）：
- 每个存在陆核的格点先判尺寸类：`ISLAND_SITE_PROB=0.40` 走**小型陆块群**，
  其余走原大陆路径；
- 小型陆块群：3~6 枚独立小陆块，半径 `0.035~0.140×格距`（约 315~1260 格），
  在格内按 `ISLAND_SPREAD=0.26×格距` 散布；
- ★ **复合瓣组装与大陆共用**（`addCompositeLandmass`）：主瓣 + 副瓣 + 半岛，
  `refR=r`。单瓣必圆，复合瓣才有岬角/海湾/不规则轮廓——解决"岛是圆点"的机械感；
- **海岸噪声、陆架坡折（`ramp(c,passive)`）、气候/类型分类全部沿用**，
  因此小陆块和大陆有同样自然的海岸、浅海陆架与地形类型；
- **岛架浅滩地板（游戏性优先，2026-12-09）**：每枚小型陆块另存一组平台掩膜瓣
  （不进地壳合成），高度层在掩膜内把海床抬到 `ISLAND_SHELF_FLOOR_M=-380m`
  基准（叠加 `ISLAND_SHELF_RELIEF_M=500m` 起伏、硬限 -80m）。
  只改高度、不改地壳 ⇒ 不影响全局海陆标定与岛屿分布。
  这是**为可读性加的**，不是照搬现实岛架宽度。2026-12-09 第二轮改为
  **主瓣按岛体实际几何延伸完整包围**（见 §5.23）。
- 原独立卫星瓣代码已删除（不再有"挂在海岸上"的岛）。

**验证**：
- 10000wu 大范围图出现成对岛/沿岸小岛，且都带浅色陆架；
- `verifyV2` / `V2ParameterRegistry` / `verifyBaseCore` PASS；P1 双 SHA 不变；
- 连续性探针的活跃区排除内陆饱和台面（560m 设计平台），避免把设计平坦误判为分片。

**缓存**：209 / `v2-envelope-29`。

## 5.23 岛架包围圈与带宽（2026-12-09 第二、三轮）

**用户圈图**：
1. "部分岛屿的大陆架变窄了；正常来说岛屿应该都在大陆架的包围圈里"；
2. 改成 2×extent 包围后："有点太大太宽了，对比大陆不自然，按游戏性可观测性重新调"。

**根因**（`V2ContinentLobeFields` 旧平台掩膜）：
- 第一版用 2~3 个**随机偏移瓣**取最大值，偏移最大 `0.8×瓣半径`、单瓣半径最小
  `0.77×岛半径`，再叠扁率 `el=0.55~1.0` ⇒ 某些随机组合盖不到岛的一侧，浅滩缺口；
- 第二版改成主瓣 `2.0×extent` 后虽然闭环，但掩膜线性衰减到 R 才归零 ⇒
  **可见浅滩带 ≈ extent**，大岛浅滩比岛还宽，与大陆架（数百格）量级不符。

**最终实现**（带宽与岛半径解耦）：
- `addCompositeLandmass` 返回岛体相对陆核中心的最大几何延伸 `extent`；
- `bankCache` 不再存独立掩膜瓣，而是存每座岛的**岛体瓣本身**（主瓣/副瓣/半岛）
  与带宽 `band`；
- `bankValue` 对每瓣取 `edgeDistance=(q−1)·r`（瓣内为负、瓣外为正），
  在 `0..band` 内 `smoothstep` 衰减为 0..1 权重；多瓣取 max
  ⇒ 浅滩紧贴**真实不规则轮廓**，四周均匀；
- 带宽 `ISLAND_BANK_BAND_OF_R=0.8×陆核半径`，夹在
  `ISLAND_BANK_BAND_MIN/MAX=180/420 格` —— 与大陆陆架同量级
  （8000wu 图 17.8 blocks/px 下约 10~24 px），小岛仍可辨、大岛不夸张；
- 高度层 `bankFloor` 直接使用归一后的 0..1 权重（旧的 `ISLAND_BANK_BLEND`
  除法已删除）。

**验证**：8000wu 图逐岛目检浅滩闭环且带宽与大陆架相当；`verifyV2` /
`V2ParameterRegistry` / `verifyBaseCore` PASS；P1 双 SHA 不变。

**缓存**：211 / `v2-envelope-31`。

---

## 5.24 海洋大形：岛弧链峰出水 + 热点链（2026-12-09）

**用户口径**：借鉴 wegener 查漏补缺，先做海洋大形；「设计得自然，像之前做岛屿一样」。

### 岛弧（`OceanFeatures` v2 分支；生产非 v2 走原路径）
| 常量 | 含义 | 初值 |
|---|---|---|
| `V2_ARC_HEIGHT` | 弧峰高（e） | 0.62 |
| `V2_ARC_CHAIN_MIN` | 沿走向链调制下限（谷段弧高比例） | 0.16 |
| `V2_ARC_OFFSET` / `V2_ARC_SIGMA` | 弧轴离边界偏移/宽度（与 `TectonicField` 同源） | 210 / 55 wu |
| `V2_ARC_OFFSET_WOBBLE` | 弧轴沿走向摆动（防两条平行出水线） | 95 wu |
| `V2_ARC_SIGMA_MIN` / `MAX` | 弧宽沿走向变化（×σ） | 0.55 / 1.55 |
| `V2_ARC_PEAK_TEX` | 峰顶短波纹理（±比例） | 0.35 |
| `V2_ARC_EMERGE_MAX` | 链峰最大出水高度（e，≈23 格） | 0.18 |
| 链噪声 | 两频段叠加（620 / 1500 wu），世界坐标 2D 采样（不用会跳变的 alongCoord） | 内置 |

机制：`alongCoord` 上两频段噪声 → `chain∈[0.28,1]`；弧轴偏移/宽度随 `arcWobble` 摆动；
`arcDelta` 上限从「−eOcean−0.02」改为「−eOcean+0.18」，只有链峰越过海平面时
`FeatureResult.emerge` 才给海床守护放行量。**只露峰顶**，谷段仍是水下弧脊。

### 热点链（`V2HotspotChainField`，main 层；仅 v2 创建）
| 常量 | 含义 | 初值 |
|---|---|---|
| `HS_GRID` / `HS_PROB` | 热点格距 / 概率 | 11000 wu / 0.55 |
| `HS_COUNT` / `HS_TRAIL` | 链长（座）/ 间距 | 6 / 2600 wu |
| `HS_RADIUS_MIN` / `MAX` | 主锥底半径 | 260 / 620 wu |
| `HS_PEAK_E` / `HS_SUBSIDE_E` | 最新锥峰高 / 每老一座下沉 | 0.85 / 0.18 e |
| `HS_EMERGE_E` | 最新锥允许出水（j=0；j=1 为 0.47×、j=2 为 0.20×） | 0.30 e |
| `HS_DIR_WOBBLE` / `HS_SIDE_WOBBLE` | 链方向 / 横向摆动 | 0.35 rad / 0.22 |
| `HS_MIN_WATER_E` | 中心基面浅于此则跳过（陆上热点后续批次） | −0.10 e |

自然化：链方向 = 热点处板块速度 + 低频弯曲；每座间距/横向偏移/半径/峰高独立抖动；
主锥带 3 个寄生锥（j≤1）；域扭曲幅度 0.65×半径；`j≥3` 用 GUYOT 平顶剖面。

**验证**：8000wu 海洋窗口出图目检（弧链峰出水、热点链 6 座、老锥沉没）；
`verifyV2` / `runP1CellRenderProbe`（非 v2 双 SHA 不变）/ registry 待跑。

**缓存**：212 / `v2-envelope-32`。

## 5.25 热点/弧岛统一尺寸类 + 环礁 + 坐标修正（2026-12-10）

**用户口径**：热点岛、弧岛也必须与群岛「同一套生成机制与尺寸」（复合瓣 + 岛架浅滩），
不是火山锥/弧带出水；尺寸按游戏性可观测性设计。

**实现**：
- `V2HotspotIslandFields`（新）：热点格沿板块速度排 6 座复合瓣陆块，r 900~1300；
  j≥2 改为 **外盘 − 内海负瓣** 环礁（中央潟湖），j≥4 `refR` 放大 1.5× 沉没；
- `V2ArcIslandFields`（重写）：汇聚带 2600wu 格点撒 1~2 座复合瓣，r 315~900；
- 两者浅滩都用群岛同一套 `edgeDistance + band`（180~420）；
- **坐标修正**：热点/弧岛改用「未扭曲（warp）、未漂移（drift）」的世界坐标查询——
  此前它们和大陆一样走 `lx = wx − drift·vel` 且用 warped 坐标，被整条移到设计
  位置之外（图上完全看不到）；
- **海洋门控**：大陆 lobe 高（> 0.05~0.30）时热点/弧岛平滑淡出，避免热点链
  正好落在陆核带时与大陆重叠；
- 删除 `OceanFeatures` 的 VolcanicShape 热点锥与弧带出水（弧只保留水下剖面）。

**已知限制**：热点格距 11000 与大陆格距 9000 同量级，约一半热点格落在陆缘/大陆上，
被海洋门控淡出 ⇒ 图上热点链并不常见。若要"海洋中经常能看到热点链"，需要把
`HS_GRID` 缩小（如 6000）并降低概率，属下一轮可选项。

**缓存**：214 / `v2-envelope-34`。

---

## 5.26 浅滩剪枝硬断崖修复 + 外缘自然化（2026-12-10）

**用户圈图**：岛架浅滩平台外缘出现「机械规律化的切线」；其中一处（overview 像素
≈(420,845)，wu≈(44468,1424) / block≈(88936,2848)）经三条 z 剖面确认是**硬断**：
同一条竖线上 bank 0.913/0.883/0.624 → 0（10 格内），基面 −627/−910/−1749 m →
−3444/−4337/−4498 m（掉 2800~3400 米）。

**病因（数值闭合）**：`V2HotspotIslandFields` 环礁（j≥2）分支写死
`extent = r × 1.15`，未覆盖两个扰动瓣（最远 `0.8r+0.55r = 1.35r`）；而
`bankValue` 的轴对齐剪枝盒用 `|x−cx| > extent+band`，盒边 x=cx+1480。断点处
权重来自扰动瓣 (r=497, el=0.76)：距瓣体仅 ~96 格、`t=0.182 → w=0.913`。
⇒ 盒边界从权重 0.91 直接切 0。方向恒为 x=const（三条不同 z 的剖面同一条竖线）。

**修复**：
1. **剪枝半径**改为 `bankPruneReach`（`V2ContinentLobeFields`）：对每个瓣取
   `中心距 + (r+band)·max(1/el, el·(1+taper))`，覆盖长轴 `band/el` 与 taper
   宽端的带外扩；`band` 传入时已乘 `(1+BANK_EDGE_AMPL)`。三处 `bankValue`
   剪枝一律改用它（热点环礁不再写死 extent）。
2. **外缘自然化**：三处 `bankValue` 的 `edgeDistance` 加低频域扭曲
   `bankEdgeWarp`（620 格主级 + 266 格次极、±0.34 带宽的域扭曲），
   浅滩外缘不再沿完美椭圆展开。**只进高度层 `bankFloor` 掩膜**，不进地壳
   合成 ⇒ 海陆分布/岛屿位置逐位不变。

**验证**（同窗口剖面）：原硬断点已变为平滑衰减 —— bank 0.99→0.20 跨 ~200 格，
单步最大下降 0.056（修复前单步 0.913→0）；Y 55.9→38.7 渐变。

**缓存**：215 / `v2-envelope-35`。

**另**：`V2UpliftContinuityProbe.checkCoastWall` 的窗口按当前海岸重锚
（半岛 3 瓣弯曲使 `crust=0.5` 线移到 block x≈−5546；旧窗口 x −5500..−5100
测不到 crossing），判据不变。

---

## 5.27 热点链排布去规则化（2026-12-10）

**用户圈图**：四条用红线标出的岛链全部是**热点岛链**（叠加图确认：红=热点岛、
黄=弧岛、蓝=小陆块，四条线只命中红）。问题：链呈等距、同尺寸、方向恒定的直线，
且相邻链近似平行 ⇒ 「太规律」。

**病因**（`V2HotspotIslandFields.build` 旧实现）：
- 链方向只在热点**格心**用 `atan2(plateVel)` 采一次，整链恒定；
- 岛位 = `hx + ux·trail_j + px·side_j`，`trail_j = j×HS_TRAIL×(0.85~1.15)` —
  沿同一条直线，间距近线性；
- 横向散布仅 `±0.09×HS_TRAIL`（约 ±234 格）；
- 格心无抖动（`hx=(gx+0.5)×HS_GRID`）⇒ 链锚在规则格网上。

**参考设计**（wegener `terrain/macro/MacroTerrain.java` `hotspotSite` 2382-2412）：
- 热点格心 `±0.4×HS_GRID` 抖动；
- 每座火山位置用**它自己所在点的板块速度**做 3 次不动点迭代
  （`pos = site + vel(pos)·HS_TRAIL·t`）⇒ 链随区域速度场弯曲。

**实现**：
1. 格心加 `±0.4×HS_GRID` 抖动（`hash01(id,40/41)`）；
2. 每座岛方向取自身位置的板速（3 次固定点），链整体保留 `±0.175 rad` 随机偏转；
3. 间距改**逐段积分**：每段 `HS_TRAIL×(0.82~1.18)`；
4. 横向散布 `±0.09 → ±0.15×HS_TRAIL`；
5. 环礁/沉没/尺寸变化保留。

**验证**：`hotspot-chain-29`（前）vs `hotspot-chain-30`（后）同窗口对比 —— 原四条
直链变为带弧度、间距和大小不等的岛列，链与链不再平行。`verifyV2` 全 PASS、
`runP1CellRenderProbe` PASS。

**缓存**：216 / `v2-envelope-36`。

---

## 5.28 陆块场统一 + 陆架桥（2026-12-10）

**用户纠正**：「做成小号大陆，没说要独立」「要与大陆同理去设计岛屿、群岛等各项内容」。
「独立场」是实现错误，不是设计取舍。

**病因（架构级）**：
- 大陆 / 群岛（小陆块）在同一个 `V2ContinentLobeFields`，同一 `value()`（top-two
  smoothMax）与同一 `c→海岸` 管线；
- 但热点岛 / 弧岛是**两个独立场类**，由 `V2InfiniteCrustField.lobeValue` 用
  `max(land, isl×海洋门控)` 拼入，`bankValueAt` 又是三路硬 max。后果：
  ① 岛—陆之间两套 lobe 尾部都衰减成负 → `c≈0.007`、基面 −4500m 深渊；
  ② 浅滩是岛专属，岛平台外缘直接接大陆陆坡 → 「两个独立平台」的缝；
  ③ 岛落在大陆上被门控淡出，而不是自然融合。

**实现（统一）**：
1. `V2ContinentLobeFields` 新增 `WorldLobeSource` 接口（`evaluate` 输出
   `[best1,best2,seaCut]` + `bankValue`）与统一 `value(lx,lz,wx,wz)` /
   `bankValue(lx,lz,wx,wz)`：大陆/群岛瓣在漂移坐标、热点/弧岛瓣在世界坐标，
   **同一套** `lobe.valueAt`、top-two smoothMax、内海 `SEA_DEPTH=0.32` 与海床下限；
   bank 跨源用同一 `smoothMax`（不再三路硬 max）。
2. `V2HotspotIslandFields` / `V2ArcIslandFields` 实现该接口；`lobeValue` 改为
   直接调用统一 `value`（删除 `max` + 海洋门控）；`bankValueAt` 改为统一 bank。
3. 环礁内海瓣改用统一内海规则：`SEA_DEPTH=0.32`，内海瓣 `refR×0.5` 补压低量
   （不再单独用 0.62 系数）。
4. **陆架桥**（`V2InfiniteTerrain.bankFloor` + `V2InfiniteCrustField.shelfMaskAt`）：
   按统一陆块场尾部邻近度（raw ∈ [-0.20,-0.02]，约 300 格陆裙）把岛—陆之间
   抬成连续浅海陆架（`SHELF_BRIDGE_FLOOR_M=-900`、`SHELF_BRIDGE_RELIEF_M=260`），
   再叠加岛平台（−380±500，上限 −80）。只改高度层，不改 `c`/海陆分布。

**验证**：用户圈的那处（热点岛 vs 大陆）接合剖面：基面从
−3647/−4465/−4462m（深渊）→ −1517/−1020/−967/−848m 连续海槛；对比图显示岛浅滩环
与大陆陆架连成一片。`verifyV2` 全 PASS、`runP1CellRenderProbe` PASS。

**缓存**：217 / `v2-envelope-37`。

**风险/可调**：热点落在大陆上会成为自然高地（门控删除后的预期行为）；
陆架桥宽度由 `shelfMaskAt` 映射区间控制（先 480 格过宽 → 收到 ~300 格）。

## 5.29 第二阶段 W0/W0.5：侵蚀过程账本 + 终止余沙结算（2026-12-11）

**W0（诊断，不改产出）**：`ErosionLedger` 旁路记录笔刷毛取料/回填、cascade 毛输送、
液滴终止悬浮沙（按 BOUNDARY/DIRECTION/SPEED/END）、两段平滑前后缓冲区和、发布前
tanh 限幅差额。生产调用传 `null`；`runErosionLedgerProbe` 验证开关账本前后 delta
逐位相同，`runErosionDeltaHashProbe` 与 HEAD 对拍。

**W0.5（实验，默认已撤回）**：

- 实验臂 `-Dgeogenesis.erosionTerminalDeposit=true`：内部终止把余沙沿当前笔刷
  footprint 均匀铺回最后有效格；缓冲边界退出不沉积，记 `boundaryOut`。
- 默认**关**（与既有产出一致）；2026-12-11 用户判定“效果一般”，仅保留为实验/反例。
  默认值唯一读取点在 `ProcessContext.TERMINAL_DEPOSIT_DEFAULT`。
- 依据：SimpleHydrology `source/water.h:74-82`（终止回填）/`:139-141`（越界丢弃）；
  planet-simulation `planet.js.txt:540-543`（只在入海沉 50%）。点式沉积单格峰值 11.4 格，
  已改为笔刷铺展。
- 身份：`ProcessContext.identity` 增加 `terminal=discard`（默认）或
  `terminal=interiorDeposit+boundaryOutflux`（实验臂）；缓存 **218**
  （`PreviewDisplay.CACHE_SCHEMA_VERSION` + `cacheSchemaHash` 的策略项）。

**首轮实测**：

| 窗口 | 内部沉积 | 边界 outflux | 非边界丢弃 | 毛侵蚀变化 | 平均地面 |
|---|---:|---:|---:|---:|---:|
| V2 3×3（144wu） | 881.04e | 109.70e | 3.10e | −9.1% | +1.0 格 |
| V2 6×6（288wu） | 2321.96e | 246.51e | 7.30e | −10.0% | +0.7 格 |

- 单格最大沉积 0.003294e ≈ 0.51 格（e=0.2）；臂内闭合 ≤ 0.001。
- 默认（丢弃）哈希 `5d70c8ca…`；实验臂（沉积）`c7c5ce03…`
  （9 owner，seed 9139912035078620160）。默认产出与 W0 前一致。
- 探针 `runErosionTerminalSettlementProbe` 输出固定目录 `build/erosion-terminal/`
  （`terrain-off/on.png`、`settlement-diff.png`、`per-tile.csv`、`summary.txt`；
  tag 只写入 `run.txt`，不拼进路径）。

**注意**：沉积反馈会改后续液滴轨迹（谷底垫高 → 坡度变缓），因此 `mapDelta` 是
「沉积 + 侵蚀反馈」的合计，不是纯沉积量；边界 outflux 目前只记账，尚未移交给邻 tile。

## 5.30 第二阶段 S2.2：regolith 侵蚀（2026-12-11，默认开启）

**模型**：

- regolith 厚度来自 S2.1 `SurfaceMaterial.regolithBlocks`；`ProcessContext.sampleRegolith`
  用 `HeightCurve.eFromHeightF` 换成 e，按 16wu 网格双线性（与硬度网格同域）。
- 风化层抗蚀性 = `0.05·sand + 0.10·silt + 0.15·clay + 0.05·gravel`；
  中心格仍有 regolith 时用该值，耗尽后回退 `RockType.resistance()` 基岩硬度。
- 笔刷取料逐格扣减 regolith；`ErosionLedger.regolithEroded` 按 C/M/F/XS 记账。

**开关/身份/缓存**：

- 默认开；`-Dgeogenesis.regolithErosion=false` 回退纯基岩硬度。
- `ProcessContext.identity`：`regolith=on|off`；`cacheSchemaHash` 同步隔离。
- `CACHE_SCHEMA_VERSION = 219`。
- 哈希（9 owner，seed 9139912035078620160）：关闭 `5d70c8ca…`；默认 `a9f11665…`。

**实测（V2，off/on 同窗口）**：

| 窗口 | 毛侵蚀变化 | regolith 供给 | 高度差 | 最大单格 |
|---|---:|---:|---:|---:|
| 144wu | +5.30% | 319.80e（24.76%） | −55.37e ≈ −0.06 格平均 | 1.52 格 |
| 288wu | +5.69% | 931.46e（27.49%） | −151.00e ≈ −0.04 格平均 | 1.84 格 |

- 供给按尺度：288wu C/M/F/XS = 515.73/269.50/146.23/0（XS 默认关）。
- **供给是 tile 重叠缓冲区累加，不是全局预算**；S2.4 需按控制体重算。
- 水文 601² 同窗对拍（radius 300，非正典）：湖 0→0、河道 64→108（+44 格），
  两图几乎一致；正典 1401² 因耗时中止，未作为结论。
- 探针 `runRegolithErosionProbe`（固定输出 `build/regolith-erosion/`）。

## 5.31 Simplex3 面跳变修复（2026-12-24，用户红圈竖线）

**现象**：256 格精确图在 world block x≈45000（wu 22500）出现贯穿竖线，
全图层统一约 −2% 亮度，定位为高度场 C⁰ 跳变经 `MapRelief` 坡度光照放大。

**根因**：`V2ReferencePlanet.Simplex3` 的标准 3D simplex 半径 0.6 使非共享角在
simplex 面上仍有贡献；相邻分支换角产生 ~1e-4 噪声跳变。`freeReliefE` 及其两级
扭曲固定以 `z=0` 采样，使跳变面退化为 x/整数、y/整数、x−y/整数 的直线；
x=22500wu 恰为 15×1500wu（第一级扭曲波长），故出现整条竖线。

**修法**：不改种子、不改频率、不换 2D 噪声；在 `Simplex3.noise` 内按重心间隙
把 corner1/corner2 贡献平滑归零（面上两分支只剩共享角，离面 ≥`FACE_FADE`
与原实现逐位一致）。

| 名称 | 含义 | 单位 | 范围 | 默认值 | 来源 | 验收项 |
|---|---|---|---|---|---|---|
| `FACE_FADE` | simplex 面附近非共享角贡献渐隐宽度 | simplex 噪声坐标（非 wu） | >0 | 0.004 | 原型标定（覆盖 450wu 级噪声每格步长 ~0.0011） | 面两侧连续、远离面逐位不变 |

**验证**：
- `V2ReliefRidgeProbe`：x=22500 处 `w1x` 跳变 `-0.1311638→-0.1318453` 变为
  连续（0.001wu 步进 ~1.5e-6）；`freeReliefE` 0.001wu 步进 ~2.5e-7。
- `runV2SlopeSectionProbe`（22499→22501wu，21 步）：Y 67.16→67.32 平滑，
  最大坡度 2.6°，无折痕。
- `runV2CreaseScanProbe`（22490→22510wu）：二阶差分 >0.02 的点 0 个。
- 出图：B-only 与全链精确图 x=70–76 列亮度连续，原 x=72 暗列消失。
- 缓存：`PreviewCacheKeys.SCHEMA_VERSION` 230→231。

## 5.32 自由海岸高度曲线与内海软地板（2026-12-24 登记补全）

> 这些常量自 R010 自由海岸默认化起已生效；本次按 `verifyV2ParameterRegistry`
> 要求补齐登记（值均来自代码常量，单位按用户规则写全）。
>
> 2026-12-24：`FREE_COAST_C` / `FREE_ABYSS_E` / `FREE_INLAND_E` /
> `FREE_SLOPE_SEA` / `FREE_SLOPE_COAST` / `FREE_SLOPE_INLAND` 已迁入
> `TerrainScale`（高度阈值统一契约），数值不变；本表保留作参数索引。

| 名称 | 含义 | 单位 | 默认值 | 来源 / 验收 |
|---|---|---|---|---|
| `FREE_COAST_C` | 自由高度曲线海/陆过零点（仅作连续曲线锚点，不是地形模板） | 地壳比值 c | 0.56 | 用户裁定自由海岸；验收看实际 height=0 岸线 |
| `FREE_ABYSS_E` | 自由基面深海锚点 | e | −0.20 | R010；约 31 格水深，给海床起伏留余量 |
| `FREE_INLAND_E` | 自由基面内陆锚点 | e | 0.1145 | R010；约 560 m 等效，给 Morph 留余量 |
| `FREE_SLOPE_SEA` | C¹ Hermite 海侧端点斜率（de/dc） | e / c | 0.40 | R010；深海不压成平板 |
| `FREE_SLOPE_COAST` | C¹ Hermite 海岸处公共斜率（de/dc） | e / c | 0.30 | R010；两段在 c=0.56 一阶连续 |
| `FREE_SLOPE_INLAND` | C¹ Hermite 内陆端点斜率（de/dc） | e / c | 0.17 | R010；内陆不封顶成平台 |
| `FREE_RELIEF_E` | 独立多尺度起伏总幅度 | e | 0.38 | R010/P1；6-octave fBm 振幅谱 |
| `FREE_RELIEF_WU` | 独立起伏基波长 | wu | 4000 | R010/P1；1wu=2 格 |
| `FREE_RELIEF_OCTAVES` | 独立起伏倍频数 | 个 | 6 | R010/P1 |
| `FREE_RELIEF_LACUNARITY` | 独立起伏频率倍率 | 比值 | 2.2 | R010/P1 |
| `FREE_RELIEF_PERSISTENCE` | 独立起伏振幅持续度 | 比值 | 0.70 | R010/P1；保留 170/78wu 细节 |
| `FREE_WARP_WU_1` / `FREE_WARP_WU_2` | 两级域扭曲波长 | wu | 1500 / 450 | R010/P1；打散规则平行条带 |
| `FREE_WARP_WU_AMPLITUDE_1` / `FREE_WARP_WU_AMPLITUDE_2` | 两级域扭曲幅度 | wu | 450 / 130 | R010/P1 |
| `SEA_FLOOR_SLOPE` | `V2ContinentLobeFields.softSeaFloor` 低于内海地板时的保留斜率（C¹ 软地板） | 比值 | 0.25 | 2026-12-23 内海软地板；替代硬 `max` 平台 |

---

## 八、机器核对表（2026-12-25 批次 B-4）

> 本表由 `verifyV2ParameterRegistry` 逐行解析：每行必须能在源码中找到同名常量，
> 且数值与单位必须与代码一致；扫描范围为 `src/v2/java` 8 个生产类，以及
> `TerrainScale` / `MorphScale` / `V2TypeHeightRange` / `V2BaseProvider` / `TerrainParams`
> 契约类。纯实现常量（缓存大小、预览布局、种子等）见任务内 `implOnly` 白名单。
> 单位词表：`e`、`block`、`wu`、`m`、`Ma`、`h`、`raw`、`e/c`、`block/deg`、`ratio`、`count`。

<!-- v2-registry:begin -->
| 常量 | 值 | 单位 |
|---|---|---|
| `TerrainScale.COAST_SLOPE_BAND_E` | 0.12 | e |
| `TerrainScale.SEA_FLOOR_KNEE_BLOCKS` | 8 | block |
| `TerrainScale.PEAK_RESERVE_BLOCKS` | 32 | block |
| `TerrainScale.BACKGROUND_RELIEF_AMPLITUDE_E` | 0.08 | e |
| `TerrainScale.SEA_ATTEN_DEPTH_E` | 0.08 | e |
| `TerrainScale.SEA_ATTEN_PER_STEP` | 0.92 | ratio |
| `TerrainScale.SEA_SOFT_E` | 0.002 | e |
| `TerrainScale.SHORE_BAND_BLOCKS` | 6 | block |
| `TerrainScale.RIVER_MOUTH_TAPER_BLOCKS` | 16 | block |
| `TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS` | 32 | block |
| `TerrainScale.RIVER_MOUTH_WIDEN_FACTOR` | 2.0 | ratio |
| `TerrainScale.RIVER_SHORT_NEAR_WATER_MAX_BLOCKS` | 64 | block |
| `TerrainScale.SEABED_MARGIN_E` | 0.02 | e |
| `TerrainScale.SEABED_SOFT_SAT_E` | 0.03 | e |
| `TerrainScale.E_SOFT_KNEE_E` | 0.02 | e |
| `TerrainScale.LAND_WEIGHT_LO_E` | -0.06 | e |
| `TerrainScale.LAND_WEIGHT_HI_E` | 0.12 | e |
| `TerrainScale.MORPH_GATE_LO` | 0.45 | ratio |
| `TerrainScale.MORPH_GATE_HI_LEGACY` | 0.85 | ratio |
| `TerrainScale.MORPH_GATE_HI_V2` | 1.05 | ratio |
| `TerrainScale.INLAND_SEA_FLOOR_OFFSET_RAW` | 0.02 | raw |
| `TerrainScale.FREE_COAST_C` | 0.56 | raw |
| `TerrainScale.FREE_ABYSS_E` | -0.2 | e |
| `TerrainScale.FREE_INLAND_E` | 0.1145 | e |
| `TerrainScale.FREE_SLOPE_SEA` | 0.4 | e/c |
| `TerrainScale.FREE_SLOPE_COAST` | 0.3 | e/c |
| `TerrainScale.FREE_SLOPE_INLAND` | 0.17 | e/c |
| `TerrainScale.FREE_RELIEF_E` | 0.38 | e |
| `TerrainScale.V2_LAND_PEAK_E` | 0.92 | e |
| `TerrainScale.V2_SEA_DEPTH_E` | 0.32 | e |
| `TerrainScale.V2_OCEAN_FLOOR_E` | -0.33858267716535434 | e |
| `TerrainScale.V2_TRENCH_KNEE_E` | 0.05 | e |
| `TerrainScale.SEAMOUNT_DEPTH_MIN_E` | -0.2 | e |
| `TerrainScale.OCEAN_FADE_LO_E` | -0.05 | e |
| `TerrainScale.OCEAN_FADE_HI_E` | 0 | e |
| `TerrainScale.RIDGE_FADE_LO_E` | -0.25 | e |
| `TerrainScale.RIDGE_FADE_HI_E` | -0.08 | e |
| `TerrainScale.ARC_FADE_LO_E` | -0.16 | e |
| `TerrainScale.ARC_FADE_HI_E` | -0.1 | e |
| `TerrainScale.SEAMOUNT_AMP_MIN_E` | 0.08 | e |
| `TerrainScale.SEAMOUNT_AMP_RANGE_E` | 0.08 | e |
| `TerrainScale.RIDGE_SEA_MARGIN_E` | 0.06 | e |
| `TerrainScale.RIDGE_SOFT_CAP_E` | 0.04 | e |
| `TerrainScale.ARC_SEA_MARGIN_E` | 0.02 | e |
| `TerrainScale.ARC_SOFT_SAT_E` | 0.03 | e |
| `TerrainScale.V2_ARC_HEIGHT_E` | 0.62 | e |
| `TerrainScale.V2_ARC_ISLAND_PEAK_E` | 0.62 | e |
| `TerrainScale.V2_ARC_EMERGE_MAX_E` | 0.18 | e |
| `TerrainScale.BEACH_MAX_E` | 0.03 | e |
| `TerrainScale.COASTAL_WETLAND_MAX_E` | 0.08 | e |
| `TerrainScale.V2_SHELF_BREAK_ACTIVE_C` | 0.52 | raw |
| `TerrainScale.V2_SHELF_BREAK_PASSIVE_C` | 0.34 | raw |
| `TerrainScale.V2_SLOPE_C0` | 0.04 | raw |
| `TerrainScale.V2_LAND_TARGET_RATIO` | 0.38 | ratio |
| `TerrainScale.V2_COAST_AMPLITUDE_RAW` | 0.2 | raw |
| `TerrainScale.V2_SEA_VALUE_RAW` | 0.008 | raw |
| `TerrainScale.V2_CALIBRATION_SHARE` | 0.97 | ratio |
| `TerrainScale.V2_COLL_THICKEN_RAW` | 0.35 | raw |
| `TerrainScale.V2_ANDES_THICKEN_RAW` | 0.18 | raw |
| `TerrainScale.V2_OPEN_THIN_RAW` | 0.5 | raw |
| `TerrainScale.V2_DIVERGENCE_KNEE` | 0.12 | raw |
| `TerrainScale.V2_SUBDUCTION_KNEE` | 0.08 | raw |
| `TerrainScale.V2_CRUST_TANH_SLOPE` | 3.3333333 | ratio |
| `TerrainScale.V2_FEEDBACK_STRENGTH` | 1 | ratio |
| `MorphScale.GROUND_E` | 0.02 | e |
| `MorphScale.E_SPAN` | 1.5 | e |
| `MorphScale.E_SOFT_KNEE_E` | 0.02 | e |
| `MorphScale.TREND_PEAK` | 0.17 | e |
| `MorphScale.LAND_E_CAP` | 0.95 | e |
| `MorphScale.TYPE_OROGEN_GAIN_H` | 0.42 | h |
| `MorphScale.TYPE_COLLISION_GAIN_H` | 0.3 | h |
| `MorphScale.TYPE_RIFT_GAIN_H` | 0.2 | h |
| `MorphScale.TYPE_GAIN_KNEE_H` | 0.15 | h |
| `MorphScale.TYPE_MIN_SPAN_H` | 0.05 | h |
| `MorphScale.TYPE_CAP_ROUND_H` | 0.02 | h |
| `MorphScale.TYPE_STRENGTH_ROUND_RAW` | 0.02 | raw |
| `V2TypeHeightRange.OROGEN_GAIN` | 0.42 | h |
| `V2TypeHeightRange.COLLISION_GAIN` | 0.3 | h |
| `V2TypeHeightRange.RIFT_GAIN` | 0.2 | h |
| `V2TypeHeightRange.GAIN_KNEE` | 0.15 | h |
| `V2TypeHeightRange.MIN_SPAN` | 0.05 | h |
| `V2TypeHeightRange.CAP_ROUND` | 0.02 | h |
| `V2TypeHeightRange.STRENGTH_ROUND` | 0.02 | raw |
| `V2BaseProvider.LAND_PEAK_M` | 4500 | m |
| `V2BaseProvider.LAND_PEAK_E` | 0.92 | e |
| `V2BaseProvider.SEA_DEPTH_M` | 7358 | m |
| `V2BaseProvider.SEA_DEPTH_E` | 0.32 | e |
| `V2InfiniteTerrain.PLATE_SPACING_BLOCKS` | 3600 | block |
| `V2InfiniteTerrain.DEFAULT_HORIZONTAL_SCALE` | 2 | ratio |
| `V2InfiniteTerrain.BELT_REACH_BLOCKS` | 760 | block |
| `V2InfiniteTerrain.SHELF_BREAK_ACTIVE_C` | 0.52 | raw |
| `V2InfiniteTerrain.SHELF_BREAK_PASSIVE_C` | 0.34 | raw |
| `V2InfiniteTerrain.SLOPE_C0` | 0.04 | raw |
| `V2InfiniteTerrain.COAST_C` | 0.56 | raw |
| `V2InfiniteTerrain.PASSIVE_LO_WU` | 1500 | wu |
| `V2InfiniteTerrain.PASSIVE_HI_WU` | 3800 | wu |
| `V2InfiniteTerrain.ISLAND_SHELF_FLOOR_M` | -380 | m |
| `V2InfiniteTerrain.SHELF_RELIEF_M` | 420 | m |
| `V2InfiniteTerrain.ISLAND_SHELF_RELIEF_M` | 500 | m |
| `V2InfiniteTerrain.SHELF_BRIDGE_FLOOR_M` | -900 | m |
| `V2InfiniteTerrain.SHELF_BRIDGE_RELIEF_M` | 260 | m |
| `V2InfiniteTerrain.SHELF_RELIEF_WAVELENGTH` | 450 | block |
| `V2InfiniteTerrain.SHELF_RELIEF_OCTAVES` | 4 | count |
| `V2InfiniteTerrain.FREE_RELIEF_E` | 0.38 | e |
| `V2InfiniteTerrain.FREE_RELIEF_WU` | 4000 | wu |
| `V2InfiniteTerrain.FREE_RELIEF_OCTAVES` | 6 | count |
| `V2InfiniteTerrain.FREE_RELIEF_LACUNARITY` | 2.2 | ratio |
| `V2InfiniteTerrain.FREE_RELIEF_PERSISTENCE` | 0.7 | ratio |
| `V2InfiniteTerrain.FREE_WARP_WU_1` | 1500 | wu |
| `V2InfiniteTerrain.FREE_WARP_WU_2` | 450 | wu |
| `V2InfiniteTerrain.FREE_WARP_WU_AMPLITUDE_1` | 450 | wu |
| `V2InfiniteTerrain.FREE_WARP_WU_AMPLITUDE_2` | 130 | wu |
| `V2InfiniteCrustField.BLOCKS_PER_DEGREE` | 11.11111111111111 | block/deg |
| `V2InfiniteCrustField.LAND_TARGET` | 0.38 | ratio |
| `V2InfiniteCrustField.INLAND_SEA_FLOOR_OFFSET` | 0.02 | ratio |
| `V2InfiniteCrustField.COAST_AMPLITUDE` | 0.2 | ratio |
| `V2InfiniteCrustField.COAST_WAVELENGTH` | 1555.5555555555554 | block |
| `V2InfiniteCrustField.COAST_OCTAVES` | 6 | count |
| `V2InfiniteCrustField.WARP_AMPLITUDE` | 355.55555555555554 | block |
| `V2InfiniteCrustField.WARP_WAVELENGTH` | 1555.5555555555554 | block |
| `V2InfiniteCrustField.SEA_VALUE` | 0.008 | raw |
| `V2InfiniteCrustField.CALIBRATION_SHARE` | 0.97 | ratio |
| `V2InfiniteCrustField.DEFAULT_CONTINENT_GRID` | 9000 | block |
| `V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS` | 1500 | block |
| `V2InfiniteCrustField.COLL_THICKEN` | 0.35 | ratio |
| `V2InfiniteCrustField.COLL_CENTER_BLOCKS` | 600 | block |
| `V2InfiniteCrustField.COLL_WIDTH_BLOCKS` | 3000 | block |
| `V2InfiniteCrustField.COLL_REACH_BLOCKS` | 9000 | block |
| `V2InfiniteCrustField.ANDES_THICKEN` | 0.18 | ratio |
| `V2InfiniteCrustField.ANDES_CENTER_BLOCKS` | 1100 | block |
| `V2InfiniteCrustField.ANDES_WIDTH_BLOCKS` | 2250 | block |
| `V2InfiniteCrustField.ANDES_REACH_BLOCKS` | 7000 | block |
| `V2InfiniteCrustField.OPEN_THIN` | 0.5 | ratio |
| `V2InfiniteCrustField.DIVERGENCE_KNEE` | 0.12 | raw |
| `V2InfiniteCrustField.GATE_CENTER` | -0.15 | raw |
| `V2InfiniteCrustField.GATE_SLOPE` | 5 | raw |
| `V2InfiniteCrustField.SUBDUCTION_KNEE` | 0.08 | raw |
| `V2InfiniteCrustField.CRUST_TANH_SLOPE` | 3.3333333 | ratio |
| `V2InfiniteCrustField.FEEDBACK_STRENGTH` | 1 | ratio |
| `V2InfiniteCrustField.DIVERGENCE_REACH_BLOCKS` | 350 | block |
| `V2InfiniteUpliftField.LAYOUT_CONV_REF` | 0.2 | ratio |
| `V2InfiniteUpliftField.LAYOUT_DIV_REF` | 0.2 | ratio |
| `V2InfiniteUpliftField.SITE_FULL_FRACTION` | 0.6 | ratio |
| `V2InfiniteUpliftField.LAYOUT_KNEE` | 0.05 | ratio |
| `V2ContinentLobeFields.EXIST` | 0.92 | ratio |
| `V2ContinentLobeFields.JITTER` | 0.7 | ratio |
| `V2ContinentLobeFields.R_MIN` | 0.24 | ratio |
| `V2ContinentLobeFields.R_MAX` | 0.55 | ratio |
| `V2ContinentLobeFields.AGG_CELL` | 3 | count |
| `V2ContinentLobeFields.AGG_PROB` | 0.65 | ratio |
| `V2ContinentLobeFields.AGG_PULL` | 0.3 | ratio |
| `V2ContinentLobeFields.AGG_MAX` | 0.3 | ratio |
| `V2ContinentLobeFields.LOBES` | 2 | count |
| `V2ContinentLobeFields.LOBE_DIST_MIN` | 0.6 | ratio |
| `V2ContinentLobeFields.LOBE_DIST_MAX` | 1.1 | ratio |
| `V2ContinentLobeFields.LOBE_R_MIN` | 0.35 | ratio |
| `V2ContinentLobeFields.LOBE_R_MAX` | 0.7 | ratio |
| `V2ContinentLobeFields.PEN_PROB` | 0.55 | ratio |
| `V2ContinentLobeFields.PEN_R_MIN` | 0.42 | ratio |
| `V2ContinentLobeFields.PEN_R_MAX` | 0.62 | ratio |
| `V2ContinentLobeFields.PEN_EL_MIN` | 0.6 | ratio |
| `V2ContinentLobeFields.PEN_EL_MAX` | 0.72 | ratio |
| `V2ContinentLobeFields.SEA_PROB` | 0.45 | ratio |
| `V2ContinentLobeFields.SEA_R_MIN` | 0.24 | ratio |
| `V2ContinentLobeFields.SEA_R_MAX` | 0.42 | ratio |
| `V2ContinentLobeFields.TAPER_MAX` | 0.75 | ratio |
| `V2ContinentLobeFields.ISLAND_SITE_PROB` | 0.4 | ratio |
| `V2ContinentLobeFields.ISLAND_COUNT_MIN` | 3 | ratio |
| `V2ContinentLobeFields.ISLAND_COUNT_MAX` | 6 | ratio |
| `V2ContinentLobeFields.ISLAND_R_MIN` | 0.035 | ratio |
| `V2ContinentLobeFields.ISLAND_R_MAX` | 0.14 | ratio |
| `V2ContinentLobeFields.ISLAND_SPREAD` | 0.26 | ratio |
| `V2ContinentLobeFields.ISLAND_BANK_BAND_OF_R` | 0.8 | ratio |
| `V2ContinentLobeFields.ISLAND_BANK_BAND_MIN` | 180 | block |
| `V2ContinentLobeFields.ISLAND_BANK_BAND_MAX` | 420 | block |
| `V2ContinentLobeFields.BANK_EDGE_WL` | 620 | block |
| `V2ContinentLobeFields.BANK_EDGE_AMPL` | 0.34 | ratio |
| `V2ContinentLobeFields.SEA_FLOOR_KNEE` | 0.06 | ratio |
| `V2ContinentLobeFields.SEA_FLOOR_SLOPE` | 0.25 | ratio |
| `V2ContinentLobeFields.LOBE_BLEND` | 0.1 | raw |
| `V2ContinentLobeFields.SEA_DEPTH` | 0.32 | ratio |
| `V2ContinentLobe.LOBE_M_MIN` | 0.2 | ratio |
| `V2ContinentLobe.LOBE_KINK` | -0.45 | ratio |
| `V2HotspotIslandFields.HS_GRID` | 11000 | block |
| `V2HotspotIslandFields.HS_PROB` | 0.55 | ratio |
| `V2HotspotIslandFields.HS_COUNT` | 6 | count |
| `V2HotspotIslandFields.HS_TRAIL` | 2600 | block |
| `V2HotspotIslandFields.HS_R_MIN` | 900 | block |
| `V2HotspotIslandFields.HS_R_MAX` | 1300 | block |
| `V2HotspotIslandFields.HS_SHRINK` | 0.11 | ratio |
| `V2HotspotIslandFields.HS_SINK` | 0.3 | ratio |
| `V2HotspotIslandFields.HS_BANK_BAND_OF_R` | 0.8 | ratio |
| `V2HotspotIslandFields.HS_BANK_BAND_MIN` | 180 | block |
| `V2HotspotIslandFields.HS_BANK_BAND_MAX` | 420 | block |
| `V2ArcIslandFields.ARC_SITE_GRID` | 2600 | block |
| `V2ArcIslandFields.ARC_SITE_PROB` | 0.55 | ratio |
| `V2ArcIslandFields.ARC_R_MIN` | 315 | block |
| `V2ArcIslandFields.ARC_R_MAX` | 900 | block |
| `V2ArcIslandFields.ARC_CONV_LO` | 0.15 | ratio |
| `V2ArcIslandFields.ARC_CONV_HI` | 0.55 | ratio |
| `V2ArcIslandFields.ARC_BANK_BAND_OF_R` | 0.8 | ratio |
| `V2ArcIslandFields.ARC_BANK_BAND_MIN` | 180 | block |
| `V2ArcIslandFields.ARC_BANK_BAND_MAX` | 420 | block |
| `V2ReferencePlanet.CALIBRATION_SHARE` | 0.97 | ratio |
| `V2ReferencePlanet.SEA_VALUE` | 0.008 | raw |
| `V2ReferencePlanet.FACE_FADE` | 0.004 | ratio |
| `TerrainParams.MAX_LAND_HI_E` | 0.95 | e |
<!-- v2-registry:end -->

---

## 六、待办（P2 未完成部分）

- [ ] 抬升幅值（§三）补标定日志，或重新定值
- [ ] 复合瓣参数（§二下）在引入构造成因后整体复核
- [ ] 侵蚀/海岸后处理参数（`V2ReferenceErosion` / `V2ReferenceCoastal`）
      —— 第三方实现，待我方自研设计取代时一并登记
- [x] 登记表与代码的一致性检查工具（2026-12-25 批次 B-4：`verifyV2ParameterRegistry` 扩展为值/单位核对）

---

## 七、与 Wegener 参数的关系

**只借机制，不借数值。** 已借的：
- 陆核格距机制（借鉴 wegener；**现值 9000**，2026-12-08 用户裁定由 11500 缩小）
- 复合瓣几何全套参数
- 海岸噪声幅度/波长

**明确不借的**：
- 其基面锚点（−40/56.3/62.5/66/67，Y 坐标体系，与我方米制不同）
- 其板块格距 8500（我方 3600，尺度已裁定）
- 其抬升幅值（168–214 格等，Y 坐标体系）

> ⚠ Wegener 自身有单位不一致（注释 1 格≈1.7km vs 文档 0.83km），
> 其绝对数值**不可直接搬运**。
