package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.noise.NoiseUtil;

/**
 * 海洋深度样条（offset.json 式 cubic Hermite）。
 *
 * 大陆性 c ∈ [-1,1] 仅作 x 坐标，深度/高度 e 完全由控制点 value 决定。
 * 样条覆盖 e ∈ [-1, +1]（深海→高空），海洋侧为负（c<0）、陆地侧为正（c>0），c=0 为海岸锚点。对齐 MC 原版 Continentalness。
 *
 * 提供 {@code eFromHeightF} 的单调二分逆解（MC 用）。
 */
public final class HeightCurve {

    private final double[] locations;
    private final double[] values;
    private final double[] derivatives;
    private final HeightProfile profile;

    // 世界高度上下限 + 海平面（非对称映射：e=0 → seaLevel）
    private final double minY;
    private final double maxY;
    private final double seaLevelY;
    private final double verticalScale;
    /** 实际峰顶占 maxY 的比例（余量避免触顶世界构建上限） */
    private final double peakFraction;

    /**
     * v2 预设沿用旧斜率所需的两个基准（★ 不读预览滑块 minY/maxY —— 那三个键不驱动世界）：
     * 旧世界顶 320 / 旧世界底 −64。默认参数下与 legacy 曲线逐值同斜率：
     * 陆侧 257×0.92 ≈ 236.44 格/e，海侧 127 格/e。
     */
    private static final double LEGACY_REFERENCE_MAX_Y = 320.0;
    private static final double LEGACY_REFERENCE_MIN_Y = -64.0;
    /** v2 海侧软收束宽度（格）：接近海床下限时 C¹ 过渡，不出现平顶。 */
    private static final double SEA_FLOOR_KNEE_BLOCKS = 8.0;
    /** v2 逆映射的上端点：取「距峰顶上界 0.01 格」处的 e（曲线渐近，永不真正到达）。 */
    private static final double NATURAL_TOP_EPSILON = 0.01;

    public HeightCurve(TerrainParams p, double minWorldY, double maxWorldY) {
        this(p, HeightProfile.legacy((int) minWorldY, (int) maxWorldY, p.seaLevel()), true, p.seaLevel());
    }

    public HeightCurve(TerrainParams p, HeightProfile profile) {
        this(p, profile, !profile.naturalSurfaceBounds(), p.seaLevel());
    }

    private HeightCurve(TerrainParams p, HeightProfile profile, boolean legacyParamsSeaLevel,
                        int paramsSeaLevel) {
        this.profile = profile;
        this.minY = profile.worldMinY();
        this.maxY = profile.worldMaxY();
        this.seaLevelY = legacyParamsSeaLevel ? paramsSeaLevel : profile.seaLevelY();
        this.verticalScale = p.verticalScale();
        this.peakFraction = p.peakHeightFraction();
        this.locations = p.oceanLocations();
        this.values = p.oceanValues();
        this.derivatives = p.oceanDerivatives();
    }

    /**
     * 由大陆性 c ∈ [-1,1] 映射到归一化高度 e ∈ [-1,1]。
     * 海洋侧（c < coastLoc≈-0.04）e ≈ 负值（深度由值决定）；
     * 陆地侧 c>0 最终 e 由 eLand 决定。
     */
    public double eFromC(double c) {
        return SplineUtil.splint(locations, values, derivatives, c);
    }

    /**
     * 反解 {@link #heightFromE(double)} 的世界高度映射。
     * 超出可映射范围的高度钳到对应端点；陆侧触顶平台返回开始触顶的最小 e。
     */
    public double eFromHeightF(double worldY) {
        if (profile.naturalSurfaceBounds()) return invertNaturalSurface(worldY);
        double surfaceMin = profile.surfaceMinY();
        if (worldY <= seaLevelY) {
            double range = seaLevelY - surfaceMin;
            if (range <= 0.0 || worldY <= surfaceMin) return -1.0;
            return -1.0 + (worldY - surfaceMin) / range;
        }

        double range = (maxY - seaLevelY) * peakFraction;
        if (range <= 0.0) return 1.0;
        double scaledE = Math.max(0.0, Math.min(1.0, (worldY - seaLevelY) / range));
        return scaledE / Math.max(1.0e-9, verticalScale);
    }

    /**
     * 由 e 映射到世界高度 Y。
     *
     * <p><b>legacy 预设</b>（非对称映射，带垂直缩放）：e ∈ [-1,0] → [minY, seaLevel]；
     * e ∈ [0,+1] → [seaLevel, maxY]。海洋侧不受 VS 影响，陆地侧 e 乘以 VS 后钳位到 [0,1]。</p>
     *
     * <p><b>v2 预设</b>（{@link #naturalSurfaceFromE}）：普通高度沿用旧斜率，
     * 只在接近海床下限 / 峰顶上界时连续收束 —— 线性拉伸会把陆地整体变陡 43%、
     * 把深海压到只剩 15 格深，那不是「给出上下界」的本意。</p>
     */
    public double heightFromE(double e) {
        if (profile.naturalSurfaceBounds()) return naturalSurfaceFromE(e);
        if (e <= 0.0) {
            double t = NoiseUtil.clamp(-e, 0.0, 1.0); // 0→海平面, 1→世界底
            return seaLevelY - t * (seaLevelY - profile.surfaceMinY());
        } else {
            double t = NoiseUtil.clamp(e * verticalScale, 0.0, 1.0);
            // Keep legacy floating-point operation order so frozen world hashes remain exact.
            return seaLevelY + t * (maxY - seaLevelY) * peakFraction;
        }
    }

    /**
     * v2 预设的自然地表换算（处处连续、严格单调、C¹）：
     * <ul>
     *   <li><b>海侧</b>：海平面 → 海床下限，斜率 = 旧海侧（127 格/e）；
     *       接近下限处用 smoothMin 软收束 ⇒ 深海落在 Y≈21~22，永不低于下限。</li>
     *   <li><b>陆侧</b>：斜率 = 旧陆侧（(320−海平面)×峰顶比例×VS，默认 236.44 格/e）；
     *       超过旧峰顶（e=1.0 处的旧曲线高度，默认 Y≈299）后按 {@code 1−e^(−x)} 渐近逼近
     *       上界 ⇒ 构造带里的高山能继续往上长，但永不触顶、没有平顶。</li>
     * </ul>
     * <p>因为普通段与 legacy 同斜率，所有按 e 标定的量（雪线 0.70e ≈ Y 229、侵蚀 ±0.22e…）
     * 在新预设下的<b>格数含义不变</b>。</p>
     */
    /**
     * ★ 2026-12-08（用户口径：海陆交界也要像类型过渡一样自然）：
     * 水线斜率连续化。旧行为海侧 127 格/e、陆侧 236 格/e，在 e=0 处<b>导数跳变 86%</b>
     * ⇒ 沿岸一条坡度折痕（C¹ 断裂）。现在 |e| &lt; {@link #COAST_SLOPE_BAND_E}
     * 内用 smoothstep 把斜率从海侧值 C¹ 过渡到陆侧值；两端斜率与旧式逐位一致，
     * 远离海岸的高度不变。仅 v2 预设（naturalSurfaceBounds）。
     */
    private double naturalSurfaceFromE(double e) {
        double band = COAST_SLOPE_BAND_E;
        if (e > -band && e < band) {
            double t = (e + band) / (2.0 * band);
            double w = t * t * (3.0 - 2.0 * t);
            double slope = legacySeaSlope()
                    + (legacyLandSlope() - legacySeaSlope()) * w;
            return seaLevelY + e * slope;
        }
        if (e <= -band) {
            double depth = -e * legacySeaSlope();
            double maxDepth = seaLevelY - profile.surfaceMinY();
            double knee = Math.min(SEA_FLOOR_KNEE_BLOCKS, 0.5 * Math.max(1.0e-9, maxDepth));
            return seaLevelY - TectonicField.smoothMin(depth, maxDepth, knee);
        }
        double linear = e * legacyLandSlope();
        double knee = landKneeBlocks();
        if (linear <= knee) return seaLevelY + linear;
        double room = profile.surfaceMaxY() - (seaLevelY + knee);
        return seaLevelY + knee + room * (1.0 - Math.exp(-(linear - knee) / room));
    }

    /** 水线两侧斜率过渡带半宽（e 单位；0.10e ≈ 近岸 12~24 格）。 */
    private static final double COAST_SLOPE_BAND_E = 0.10;

    /** 旧海侧斜率（格/e）：海平面 → 旧世界底。 */
    private double legacySeaSlope() {
        return Math.max(1.0e-9, seaLevelY - LEGACY_REFERENCE_MIN_Y);
    }

    /** 旧陆侧斜率（格/e）：与 legacy 曲线同式（峰顶比例与 VS 仍是真实参数）。 */
    private double legacyLandSlope() {
        return verticalScale * (LEGACY_REFERENCE_MAX_Y - seaLevelY) * peakFraction;
    }

    /**
     * 陆侧开始向上界收束的高度（格）：取「旧理论峰顶」= e=1.0 处的线性高度
     * （默认 ≈ Y 299）。旧世界在 e=1.0 触顶 320（乘峰顶比例后 ≈299）；v2 把这一段
     * 当作「余量起点」，超过它之后按指数渐近逼近新上界 400。
     * VS 调大到旧峰顶顶穿新上界时，退让到上界余量的 80%。
     */
    private double landKneeBlocks() {
        double legacyPeak = legacyLandSlope(); // e=1.0 处的线性高度（默认 ≈ 236 格）
        return Math.min(legacyPeak, 0.8 * Math.max(1.0, profile.surfaceMaxY() - seaLevelY));
    }

    /** v2 逆映射的上端点：曲线渐近上界，取距上界 {@value #NATURAL_TOP_EPSILON} 格处的 e。 */
    private double naturalTopE() {
        double slope = legacyLandSlope();
        if (!(slope > 1.0e-9)) return TerrainParams.MAX_LAND_HI_E;
        double knee = landKneeBlocks();
        double room = Math.max(NATURAL_TOP_EPSILON, profile.surfaceMaxY() - (seaLevelY + knee));
        double linear = knee + room * Math.log(room / NATURAL_TOP_EPSILON);
        return linear / slope;
    }

    /**
     * v2 的逆映射（{@link #eFromHeightF} 用）：二分求 {@link #naturalSurfaceFromE} 的反函数。
     * 低于海床下限 → −1；达到峰顶上界 → {@link #naturalTopE()}。
     */
    private double invertNaturalSurface(double worldY) {
        if (worldY <= profile.surfaceMinY()) return -1.0;
        if (worldY >= profile.surfaceMaxY()) return naturalTopE();
        double lo = -1.0;
        double hi = naturalTopE();
        for (int i = 0; i < 64; i++) {
            double mid = (lo + hi) * 0.5;
            if (naturalSurfaceFromE(mid) < worldY) lo = mid;
            else hi = mid;
        }
        return (lo + hi) * 0.5;
    }

    /** 海平面 e 值（coastLoc 处的 spline 值 ≈ 0） */
    public double seaE() {
        return eFromC(locations.length >= 4 ? locations[3] : 0.48);
    }

    /** 海平面世界 Y */
    public double seaLevelY() {
        return seaLevelY;
    }

    public HeightProfile profile() {
        return profile;
    }

    /** 最终自然地表契约；地下空间和玩家建筑不经过此方法。 */
    public double clampNaturalSurface(double worldY) {
        return profile.clampNaturalSurface(worldY);
    }
}
