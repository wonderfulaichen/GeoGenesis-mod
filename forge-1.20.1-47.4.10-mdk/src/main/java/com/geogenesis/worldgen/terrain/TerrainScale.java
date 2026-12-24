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
 * e 阈值是否仍对应预期物理深度（可用 {@code V2ReliefRidgeProbe} 等探针换算检查）。</p>
 */
public final class TerrainScale {

    private TerrainScale() { }

    // ---- 高度曲线（HeightCurve）----

    /** 海岸斜率过渡带半宽（e）：e∈[−band,+band] 内海侧斜率平滑过渡到陆侧斜率。 */
    public static final double COAST_SLOPE_BAND_E = 0.12;

    /** 海侧接近海床下限时的软收束膝宽（MC block）。 */
    public static final double SEA_FLOOR_KNEE_BLOCKS = 8.0;

    /** 陆侧接近地表上界时的峰顶渐近余量（MC block）。 */
    public static final double PEAK_RESERVE_BLOCKS = 32.0;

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
}
