package com.geogenesis.worldgen.terrain;

/**
 * 高度路径统一尺度与阈值契约（纯 Java 核心）。
 *
 * <p>高度/水文/侵蚀/海岸的阈值以前散落在各模块里（同一物理量在不同类各写一份数字）。
 * 一旦调整 {@link HeightCurve} 或世界高度尺度，这些固定 e/raw 值会悄悄变成新的硬边。
 * 现统一收口到本类：<b>所有高度路径阈值必须在这里声明，并在名字/注释中写明单位</b>
 * （{@code _E} = e 单位，{@code _BLOCKS} = MC block，{@code _RAW} = 原始地壳比值，
 * 无后缀 = 无量纲权重/比值）。新增阈值不要再在业务类里直接写裸数字。</p>
 *
 * <p>本类只做“契约声明”，不改变任何默认数值；改高度曲线/尺度时必须同步复核这里的
 * e 阈值是否仍对应预期物理深度（可用 {@code V2ReliefRidgeProbe} 等探针换算检查）。
 * 静态守卫 {@code gradlew verifyTerrainScale}（已入 {@code runWorldgenGate}）禁止受管高度文件
 * 再定义非 {@code TerrainScale}/{@code MorphScale} 契约来源的 {@code *_E} 常量（带自测负控）。</p>
 */
public final class TerrainScale {

    private TerrainScale() { }

    /**
     * 水面高度（连续平面 Y）→ 最高水方块 Y。
     *
     * <p>整数水面与 MC 原版 {@code Aquifer$FluidStatus.at(y)} 同口径：{@code y < level}
     * 才是水，所以整数水面 63.0 的最高水方块是 62（水顶面在 Y=63.0），不是 63。</p>
     *
     * <p>连续水面按<b>最近整数顶面</b>量化：{@code topFace = floor(P + 0.5)}、
     * 最高水方块 = {@code topFace - 1}。此前用 {@code ceil(P) - 1} 会在整点上方
     * 极小浮值处整格跳变（63.0 → 62，而 63.05 → 63），导致河口连续水面只比海面高
     * 0.05 格却在方块层高出 1 格、向相邻海面/滩地溢流并盖住河道；最近整数化把
     * 误差均匀限制在半格内，与水面/地形双方块量化一致。</p>
     */
    public static int waterTopBlock(double surface) {
        return (int) Math.floor(surface + 0.5) - 1;
    }

    /**
     * 最高水方块 Y → 与它同层（{@code waterTopBlock(P) == topBlock}）的连续代表水面。
     *
     * <p>最近整数量化下有效区间是 {@code [T + 0.5, T + 1.5)}；取区间内部整数
     * {@code T + 1.0}，避免旧的 {@code T + 1e-9} 落在区间外被量化成 {@code T - 1}。</p>
     */
    public static double waterSurfaceForTopBlock(int topBlock) {
        return topBlock + 1.0;
    }

    // ---- 高度曲线（HeightCurve）----

    /** 海岸斜率过渡带半宽（e）：e∈[−band,+band] 内海侧斜率平滑过渡到陆侧斜率。 */
    public static final double COAST_SLOPE_BAND_E = 0.12;

    /** 海侧接近海床下限时的软收束膝宽（MC block）。 */
    public static final double SEA_FLOOR_KNEE_BLOCKS = 8.0;

    /** 陆侧接近地表上界时的峰顶渐近余量（MC block）。 */
    public static final double PEAK_RESERVE_BLOCKS = 32.0;

    // ---- 背景基底起伏（BackgroundReliefField）----

    /** 旧背景起伏幅度（e）；仅 legacy 基底使用。 */
    public static final double BACKGROUND_RELIEF_AMPLITUDE_E = 0.08;

    // ---- 液滴侵蚀（ErosionEngine）----

    /** 入海侵蚀容量随水深衰减的特征深度（e）：{@code exp(-depth/e)}，岸线=1、深水→0。 */
    public static final double SEA_ATTEN_DEPTH_E = 0.08;

    /** 入海后每步（≈1wu）侵蚀容量再乘的逐步衰减系数（无量纲）。 */
    public static final double SEA_ATTEN_PER_STEP = 0.92;

    // ---- 海岸只读驱动（CoastalDrivers）----

    /** 水陆判别软带（e），避免二值海岸线在驱动场里产生阶跃。 */
    public static final double SEA_SOFT_E = 0.002;

    /** 湿岸高度带（MC block）：海平面上下该范围内渐隐。 */
    public static final double SHORE_BAND_BLOCKS = 6.0;

    /** 河口过渡带长度（MC block）：入海前该长度内河床深度渐隐、水面对齐海面。 */
    public static final double RIVER_MOUTH_TAPER_BLOCKS = 16.0;

    /** 河口展宽过渡带长度（MC block）：入海前该长度内河宽平滑放大到末端倍率。 */
    public static final double RIVER_MOUTH_WIDEN_BLOCKS = 32.0;

    /** 河口末端半宽倍率（无单位）：相对同一折线展宽前的末端宽度，沿程 smoothstep 渐入。 */
    public static final double RIVER_MOUTH_WIDEN_FACTOR = 2.0;

    /** 短河近水体移除阈值（MC block）：trace 总长度与到最近湖格/海格的距离都不超过该值则移除。 */
    public static final double RIVER_SHORT_NEAR_WATER_MAX_BLOCKS = 64.0;

    // ---- Morph / V2 陆海权重（MorphTerrainSampler）----

    /** 海床守护余量（e）：洋侧特征抬升软上限 = {@code -eLand - margin}。 */
    public static final double SEABED_MARGIN_E = 0.02;

    /** 海床守护 softMin 的软饱和宽度（e）。 */
    public static final double SEABED_SOFT_SAT_E = 0.03;

    /** V2 输出侧 {@code max(0,·)} 的软正部膝宽（e）。 */
    public static final double E_SOFT_KNEE_E = 0.02;

    /** V2 陆海局部权重由 base.eBase 派生的 smoothstep 下界（e）。 */
    public static final double LAND_WEIGHT_LO_E = -0.06;

    /** V2 陆海局部权重由 base.eBase 派生的 smoothstep 上界（e）。 */
    public static final double LAND_WEIGHT_HI_E = 0.12;

    /** morphGate 下界（landWeight，无量纲）。 */
    public static final double MORPH_GATE_LO = 0.45;

    /** morphGate 上界：legacy 生产口径（landWeight，无量纲）。 */
    public static final double MORPH_GATE_HI_LEGACY = 0.85;

    /** morphGate 上界：V2 放宽口径（landWeight，无量纲）。 */
    public static final double MORPH_GATE_HI_V2 = 1.05;

    // ---- V2 内海底（V2InfiniteCrustField）----

    /** 内海底相对分位标定 shift 的下移偏移（rawCrust 比值，无量纲）。 */
    public static final double INLAND_SEA_FLOOR_OFFSET_RAW = 0.02;

    // ---- V2 自由海岸基面（V2InfiniteTerrain.freeBaseE）----
    // 2026-12-24 从 V2InfiniteTerrain 迁入：自由基面是高度路径的一部分，阈值必须在这里登记。

    /** 自由高度曲线海/陆过零点（raw 地壳比值 c；仅作连续曲线锚点，不是地形模板）。 */
    public static final double FREE_COAST_C = 0.56;

    /** 自由基面深海锚点（e）：给海床起伏留余量。 */
    public static final double FREE_ABYSS_E = -0.20;

    /** 自由基面内陆锚点（e）：给 Morph 留高度余量。 */
    public static final double FREE_INLAND_E = 0.1145;

    /** C¹ Hermite 海侧端点斜率（de/dc）。 */
    public static final double FREE_SLOPE_SEA = 0.40;

    /** C¹ Hermite 海岸处公共斜率（de/dc）：两段在 c=FREE_COAST_C 一阶连续。 */
    public static final double FREE_SLOPE_COAST = 0.30;

    /** C¹ Hermite 内陆端点斜率（de/dc）。 */
    public static final double FREE_SLOPE_INLAND = 0.17;

    /** 自由海岸独立起伏总幅度（e）。 */
    public static final double FREE_RELIEF_E = 0.38;

    // ---- V2 参考剖面与米↔e 映射锚点 ----

    /** V2 陆地参考峰值对应 e（与 4500 MC block 高度米值配对，单位 e）。 */
    public static final double V2_LAND_PEAK_E = 0.92;

    /** V2 参考深海深度对应 e（与 7358m 配对，单位 e）。 */
    public static final double V2_SEA_DEPTH_E = 0.32;

    /**
     * v2-512 默认剖面的海床下限（e）：(海平面 63 − 自然地表下界 20) / 海侧斜率 127
     * （前两项单位 MC block，斜率 MC block/e）。仅作默认参考/旧接口回退；
     * 生产按当前 {@link HeightProfile} 用 {@link #v2OceanFloorE(HeightProfile)} 派生。
     */
    public static final double V2_OCEAN_FLOOR_E = -(63.0 - 20.0) / 127.0;

    /**
     * 当前剖面海侧斜率（MC block/e）：e=-1 锚定在世界底，故斜率 = seaLevel − worldMinY。
     * 默认 v2-512（63 − (−64)=127）与旧口径逐位相同；自定义世界底/海平面时自动重算。
     */
    public static double seaSlopeBlocksPerE(HeightProfile profile) {
        double slope = profile.seaLevelY() - profile.worldMinY();
        return slope > 1.0e-9 ? slope : 1.0e-9;
    }

    /**
     * 当前剖面海床下限（e）：{@code −(seaLevel − surfaceMinY) / seaSlopeBlocksPerE}。
     * 默认 v2-512 精确等于 {@link #V2_OCEAN_FLOOR_E}；自定义剖面据此收束海沟，防止触底平底。
     */
    public static double v2OceanFloorE(HeightProfile profile) {
        double depthBlocks = profile.seaLevelY() - profile.surfaceMinY();
        if (depthBlocks <= 0.0 || profile.worldMinY() > profile.seaLevelY()) {
            return V2_OCEAN_FLOOR_E;
        }
        return -depthBlocks / seaSlopeBlocksPerE(profile);
    }

    /** V2 海沟目标深度软收束膝宽（e），对应 smoothMin 的 k 参数。 */
    public static final double V2_TRENCH_KNEE_E = 0.05;

    // ---- 海洋特征（OceanFeatures）----
    // 2026-12-25 批次 B-4：由 OceanFeatures 迁入，禁止在业务类里再写裸 e 阈值。

    /** 海山中心水深门槛（e）：eOcean 高于此值（不够深）则跳过该海山。 */
    public static final double SEAMOUNT_DEPTH_MIN_E = -0.20;

    /** 海洋特征总淡入下界（e）：与上界构成 1-smoothstep 曲线，深海满值、近岸归零。 */
    public static final double OCEAN_FADE_LO_E = -0.05;
    /** 海洋特征总淡入上界（e）：海岸线处归零，避免抬出海平面。 */
    public static final double OCEAN_FADE_HI_E = 0.0;

    /** 洋中脊淡入下界（e）：低于此值全幅（深海）。 */
    public static final double RIDGE_FADE_LO_E = -0.25;
    /** 洋中脊淡入上界（e）：高于此值无脊（浅海）。 */
    public static final double RIDGE_FADE_HI_E = -0.08;

    /** 火山弧淡入下界（e）：低于此值满值。 */
    public static final double ARC_FADE_LO_E = -0.16;
    /** 火山弧淡入上界（e）：高于此值归零。 */
    public static final double ARC_FADE_HI_E = -0.10;

    /** 海山抬升幅度下限（e）。 */
    public static final double SEAMOUNT_AMP_MIN_E = 0.08;
    /** 海山抬升幅度变化范围（e）：幅度 ∈ [MIN, MIN+RANGE]。 */
    public static final double SEAMOUNT_AMP_RANGE_E = 0.08;

    /** 洋中脊脊轴到海平面的最小余量（e）。 */
    public static final double RIDGE_SEA_MARGIN_E = 0.06;
    /** 洋中脊软钳制宽度（e），对应 smoothMin 的 k 参数。 */
    public static final double RIDGE_SOFT_CAP_E = 0.04;
    /** 火山弧弧顶到海平面的最小余量（e）。 */
    public static final double ARC_SEA_MARGIN_E = 0.02;
    /** 火山弧软饱和过渡宽度（e），对应 smoothMin 的 k 参数。 */
    public static final double ARC_SOFT_SAT_E = 0.03;

    /** v2 弧高（e）：旧 0.10 只在水下，v2 取 0.62 才能在深海汇聚带抬出链峰（当前未使用，保留契约登记）。 */
    public static final double V2_ARC_HEIGHT_E = 0.62;
    /** v2 岛弧离散火山岛峰高（e）。 */
    public static final double V2_ARC_ISLAND_PEAK_E = 0.62;
    /** v2 弧峰最大出水高度（e）。 */
    public static final double V2_ARC_EMERGE_MAX_E = 0.18;

    // ---- 群系（BiomeClassifier）----

    /** 海滩群系高度上限（e）：低海拔陆上平原 e ∈ (0, 0.03] + PLAIN 归入海滩变体。 */
    public static final double BEACH_MAX_E = 0.03;

    /**
     * 滨海（红树林）湿地高度上限（e）：热带湿地仅 e ∈ (0, 0.08] 且临海低地才归入
     * {@code mangrove_swamp}；更高的内陆热带湿地保持普通 {@code swamp}。
     * 约 BEACH_MAX_E 的 2.7 倍，覆盖河口/滨海低地湿地（2026-12-28 实机：内陆高地沼泽被叫红树林）。
     */
    public static final double COASTAL_WETLAND_MAX_E = 0.08;

    // ---- V2 地壳/基底 raw c 阈值（V2InfiniteTerrain.ramp 旧米制锚点）----
    // 注：生产自由海岸走 FREE_* 常量；以下为 legacy ramp(c) 与诊断路径保留的显式契约。

    /** 活动陆缘陆架坡折（raw c 比值）。 */
    public static final double V2_SHELF_BREAK_ACTIVE_C = 0.52;
    /** 被动陆缘陆架坡折（raw c 比值）。 */
    public static final double V2_SHELF_BREAK_PASSIVE_C = 0.34;
    /** 旧 ramp(c) 陆坡起点（raw c 比值）。 */
    public static final double V2_SLOPE_C0 = 0.04;

    // ---- V2 地壳标定/构造反馈（V2InfiniteCrustField）----

    /** 陆核分位标定目标陆地占比（0..1 比例）。 */
    public static final double V2_LAND_TARGET_RATIO = 0.38;
    /** 海岸噪声幅度（raw c 比值）。 */
    public static final double V2_COAST_AMPLITUDE_RAW = 0.20;
    /** 分位扣减（raw c 比值）。 */
    public static final double V2_SEA_VALUE_RAW = 0.008;
    /** 标定余量（0..1 比例）。 */
    public static final double V2_CALIBRATION_SHARE = 0.97;
    /** 陆陆碰撞带地壳增厚幅度（raw c 比值）。 */
    public static final double V2_COLL_THICKEN_RAW = 0.35;
    /** 俯冲陆缘增厚幅度（raw c 比值）。 */
    public static final double V2_ANDES_THICKEN_RAW = 0.18;
    /** 张裂带地壳减薄幅度（raw c 比值）。 */
    public static final double V2_OPEN_THIN_RAW = 0.5;
    /** 拉张减薄正部圆化膝宽（convRaw 单位，无量纲）。 */
    public static final double V2_DIVERGENCE_KNEE = 0.12;
    /** 俯冲项 softPos 膝宽（强度单位，无量纲）。 */
    public static final double V2_SUBDUCTION_KNEE = 0.08;
    /** 地壳值 tanh 映射斜率（raw c 单位）。 */
    public static final double V2_CRUST_TANH_SLOPE = 3.3333333;
    /** 构造反馈总强度倍率（无量纲；0=关闭）。 */
    public static final double V2_FEEDBACK_STRENGTH = 1.0;
}
