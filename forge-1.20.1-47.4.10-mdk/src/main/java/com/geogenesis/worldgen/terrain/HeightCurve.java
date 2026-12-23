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
     * v2 预设的陆地斜率基准（★ 2026-12-16 口径修正）：
     * 旧版复用了 legacy 320 世界的斜率，导致 512 世界实际峰顶只有约 200–270。
     * 现在直接按 {@code worldMaxY=512} 的高度预算缩放，e=1 处的理论峰顶
     * = 海平面 + (512−63)×peakFraction（默认 0.92 ≈ 476，0.60 ≈ 332）。
     * 接近地表上限 496 时仍用指数渐近收束，不触顶、不平顶。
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
     * <p><b>v2 预设</b>（{@link #naturalSurfaceFromE}）：海侧沿用旧斜率，
     * 陆侧按 512 世界高度预算；只在接近海床下限 / 峰顶上界时连续收束。</p>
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
     *   <li><b>海侧</b>：远离海岸处斜率 = 旧海侧（127 格/e）；接近海床下限时用
     *       smoothMin 软收束，深海落在 Y≈21~22，永不低于下限。
     *       ★ 2026-12-23：海岸过渡带内斜率连续抬升，深海被平滑加深最多约 5 格。</li>
     *   <li><b>陆侧</b>：远离海岸处斜率 = {@code (worldMaxY − 海平面) × peakFraction × VS}
     *       （★ 2026-12-16 从 legacy 320 预算改为 512 预算；默认 ≈413 格/e，
     *       e=0.88 的自然峰顶约 Y=427）。接近 496 上界后按 {@code 1−e^(−x)} 渐近，
     *       构造带里的高山能继续往上长，但永不触顶、没有平顶。</li>
     * </ul>
     * <p>⚠ 改口径后，按 e 标定的雪线/侵蚀格数含义会被拉伸；这是“512 世界 + 300+
     * 峰顶”口径的预期结果，需同步升缓存版本并重出图。</p>
     */
    /**
     * ★ 2026-12-08（用户口径：海陆交界也要像类型过渡一样自然）：
     * 水线斜率连续化。旧行为海侧 127 格/e、陆侧 236 格/e，在 e=0 处<b>导数跳变 86%</b>
     * ⇒ 沿岸一条坡度折痕（C¹ 断裂）。现在斜率在海岸带内连续过渡；两端斜率与旧式
     * 逐位一致，远离海岸的高度不变。仅 v2 预设（naturalSurfaceBounds）。
     * ★ 2026-12-23（P0）：过渡带扩到 ±0.12e，并改为对斜率积分（见下）。
     */
    /**
     * ★ 2026-12-23（P0 统一高度尺度）：斜率连续积分，而不是 {@code e * slope(e)}。
     *
     * <p>旧式在 |e|&lt;band 内直接乘当前斜率，导数会多出 {@code e·d(slope)/de} 一项，
     * 在 e≈−0.01 处掉到 91 格/e（低于海侧 127）——即使用 band=0.02 仍留一道浅台，
     * 正是用户圈出的沿岸条带来源之一。现在把斜率写成 e 的光滑函数并<b>积分</b>：
     * {@code Y(e)=seaLevel + e·sSea + (sLand−sSea)·∫0^e w(t)dt}，
     * 导数严格等于 {@code sSea + (sLand−sSea)·w(e)}，没有负项、不会下凹。</p>
     *
     * <p>过渡带在 e 空间加宽到 ≈±0.12e（约 17 格水深 / 44 格陆地高度），斜率从
     * 127 平滑升到 413 格/e；海岸线两侧不再有“先陡后缓”的折点。</p>
     */
    private double naturalSurfaceFromE(double e) {
        double raw = seaLevelY + e * legacySeaSlope()
                + (landSlope() - legacySeaSlope()) * coastSlopeIntegral(e);
        if (raw < seaLevelY) {
            double depth = seaLevelY - raw;
            double maxDepth = seaLevelY - profile.surfaceMinY();
            double knee = Math.min(SEA_FLOOR_KNEE_BLOCKS, 0.5 * Math.max(1.0e-9, maxDepth));
            return seaLevelY - TectonicField.smoothMin(depth, maxDepth, knee);
        }
        double over = raw - seaLevelY;
        double knee = landKneeBlocks();
        if (over <= knee) return raw;
        double room = profile.surfaceMaxY() - (seaLevelY + knee);
        return seaLevelY + knee + room * (1.0 - Math.exp(-(over - knee) / room));
    }

    /** 海岸斜率过渡带（e）：下界 → 全海侧斜率，上界 → 全陆侧斜率。 */
    private static final double COAST_SLOPE_LO_E = -0.12;
    private static final double COAST_SLOPE_HI_E = 0.12;
    /** smootherstep 在 u=0.5 处的积分值（∫0^0.5 (6u^5−15u^4+10u^3)du）。 */
    private static final double SMOOTH_HALF_INTEGRAL = 0.078125;

    /**
     * 斜率权函数 {@code w(t)} 从 0 到 e 的积分（e 单位）。
     * <p>w = smootherstep((t−LO)/(HI−LO))；e≤LO 时为负常数（∫LO^0），
     * e≥HI 后按 1 继续累加。两端与旧式斜率逐位一致，过渡带内导数 ≥ 127。</p>
     */
    private double coastSlopeIntegral(double e) {
        double width = COAST_SLOPE_HI_E - COAST_SLOPE_LO_E;
        if (e <= COAST_SLOPE_LO_E) return -width * SMOOTH_HALF_INTEGRAL;
        if (e >= COAST_SLOPE_HI_E) {
            return width * (0.5 - SMOOTH_HALF_INTEGRAL) + (e - COAST_SLOPE_HI_E);
        }
        double u = (e - COAST_SLOPE_LO_E) / width;
        double poly = u * u * u * u * (u * u - 3.0 * u + 2.5); // ∫0^u w du
        return width * (poly - SMOOTH_HALF_INTEGRAL);
    }

    /** 旧海侧斜率（格/e）：海平面 → 旧世界底。 */
    private double legacySeaSlope() {
        return Math.max(1.0e-9, seaLevelY - LEGACY_REFERENCE_MIN_Y);
    }

    /** 旧陆侧斜率（格/e）：legacy 320 曲线用；v2 已改用 {@link #landSlope()}。 */
    private double legacyLandSlope() {
        return verticalScale * (LEGACY_REFERENCE_MAX_Y - seaLevelY) * peakFraction;
    }

    /**
     * 当前 profile 的陆地斜率（格/e）。
     * <p>legacy：沿用 320 预算（旧存档逐位不变）。v2：按 {@code worldMaxY} 预算
     * （★ 2026-12-16 口径修正，见 {@link #naturalSurfaceFromE}）。</p>
     */
    private double landSlope() {
        if (!profile.naturalSurfaceBounds()) return legacyLandSlope();
        return verticalScale * (maxY - seaLevelY) * peakFraction;
    }

    /**
     * 陆侧开始向上界收束的高度（格）：取「理论峰顶」= e=1.0 处的线性高度，
     * 但至少给地表上界留 {@link #PEAK_RESERVE_BLOCKS} 格渐近余量。
     * <p>默认（0.92）理论峰顶 ≈ 476，而 496−63−32 = 401 ⇒ 收束从 e≈0.82 开始；
     * 自然地貌峰值 e≈0.88 处仍在线性段（Y≈426），只有构造带里的极端抬升才进入渐近段。</p>
     */
    private double landKneeBlocks() {
        double peak = landSlope();
        double reserve = Math.min(PEAK_RESERVE_BLOCKS, 0.5 * Math.max(1.0, profile.surfaceMaxY() - seaLevelY));
        return Math.min(peak, Math.max(1.0, profile.surfaceMaxY() - seaLevelY - reserve));
    }

    /** 峰顶渐近余量（格）：只压缩极端构造抬升，不动自然地貌。 */
    private static final double PEAK_RESERVE_BLOCKS = 32.0;

    /** v2 逆映射的上端点：曲线渐近上界，取距上界 {@value #NATURAL_TOP_EPSILON} 格处的 e。 */
    private double naturalTopE() {
        double slope = landSlope();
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
