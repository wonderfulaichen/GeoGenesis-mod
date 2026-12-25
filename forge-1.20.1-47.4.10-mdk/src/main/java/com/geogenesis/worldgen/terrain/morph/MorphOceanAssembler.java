package com.geogenesis.worldgen.terrain.morph;

/**
 * 海陆装配器：把陆地层、海洋局部层与整体基底按连续海陆权重合成。
 *
 * <p><b>生产路径（{@link #withUnifiedHeight} 绑定后）</b>：高度只由统一的最终 e
 * 函数给出（{@code UnifiedBaseField} + Morph 局部层；岸线由最终 {@code e} 穿越 0 决定），
 * 本类不再生成自己的海岸剖面；{@link #composeUnifiedE} 负责按 {@code landWeight}
 * 混合 landLocal / oceanLocal。</p>
 *
 * <p><b>已删除（2026-12-23）</b>：旧「三段海岸 + cliffFactor + worldDistToCoast +
 * 水下细节」整套模板在阶段三 {@code withUnifiedHeight} 接线后早已旁路（死代码），
 * 且会把海岸固定成 c 等值线/固定宽浅台；按 R010 清理。旧 {@code enableCoastalDetail}
 * 调用方由探针同步移除。</p>
 *
 * <p><b>遗留诊断路径（未绑定 unifiedHeight）</b>：仍保留两条参考线性插值
 * （ContinentLerper2/3 语义）供 {@code OceanLayerProbe}/{@code OceanABProbe} 等旧探针对拍；
 * 它不参与生产。海侧格→e 换算保持 {@link #BLOCKS_PER_E_SEA}。</p>
 */
public final class MorphOceanAssembler {

    /** legacy 诊断路径海深锚点（block；{WorldSettings.Properties.DEFAULT_OCEAN_DEPTH} = 63）。生产不读。 */
    private static final int LEGACY_OCEAN_DEPTH_BLOCKS = 63;

    /** {Presets.java:24} controlPoints（deepOcean, shallowOcean, inland）。 */
    private static final double CP_DEEP_OCEAN = 0.1;
    private static final double CP_SHALLOW_OCEAN = 0.25;
    private static final double CP_ANCHOR = 0.5;       // Voronoi 陆缘锚点（旧三段版本保留）
    private static final double CP_INLAND = 0.502;

    /** legacy 诊断路径陆侧 e→block 换算（legacy-320 口径）；生产绑定 heightBlocksFromE 后不读取。 */
    private static final double LEGACY_BLOCKS_PER_E_LAND = 236.0;
    /** legacy 诊断路径海侧 e→block 换算（block/e，等于 legacy 海侧斜率 127）；生产绑定 heightBlocksFromE 后不读取。 */
    public static final double BLOCKS_PER_E_SEA = 127.0;

    /** 海洋类型（供类型图着色/诊断）。 */
    public enum Sea { DEEP_OCEAN, SHALLOW_OCEAN, COAST, LAND }

    private final java.util.function.DoubleBinaryOperator land;
    private final EdgeSource edgeSource;
    private final MorphNoise.Node deepOcean;
    private java.util.function.DoubleBinaryOperator unifiedHeight;
    /** 有界 e → 相对海面的块高（生产传 HeightCurve.heightFromE(e) − seaLevelY）。 */
    private java.util.function.DoubleUnaryOperator heightBlocksFromE;
    private CrustProfileFn crustProfile;

    public record CrustAnchors(double deepBlocks, double shallowBlocks) { }

    @FunctionalInterface
    public interface CrustProfileFn {
        CrustAnchors at(double x, double z);
    }

    public MorphOceanAssembler withCrustProfile(CrustProfileFn fn) {
        this.crustProfile = fn;
        return this;
    }

    /** 绑定共享的全世界 e 采样器（生产：MorphTerrainSampler::sampleE）。 */
    public MorphOceanAssembler withUnifiedHeight(java.util.function.DoubleBinaryOperator height) {
        this.unifiedHeight = java.util.Objects.requireNonNull(height);
        return this;
    }

    /** 绑定当前 profile 的真实 e→相对海面块高（避免用硬编码 236/127 斜率换算）。 */
    public MorphOceanAssembler withHeightBlocks(java.util.function.DoubleUnaryOperator fn) {
        this.heightBlocksFromE = java.util.Objects.requireNonNull(fn);
        return this;
    }

    /** 大陆性来源抽象：{@code c ∈ [−1,1]}。 */
    public interface EdgeSource {
        double sample(double x, double z);
    }

    public MorphOceanAssembler(java.util.function.DoubleBinaryOperator landE, EdgeSource source,
                                  long worldSeed) {
        this.land = landE;
        this.edgeSource = source;
        int base = (int) (worldSeed ^ (worldSeed >>> 32));
        this.deepOcean = buildDeepOcean(base);
    }

    /**
     * {@code makeDeepOcean}（{@code Populators.java:34-63}）的遗留参考深海噪声
     * （仅未绑定 unifiedHeight 的诊断路径使用）。
     */
    private static MorphNoise.Node buildDeepOcean(int seed) {
        int minDepth = Math.max(8, LEGACY_OCEAN_DEPTH_BLOCKS / 3);
        int canyonMinDepth = minDepth + Math.max(1, (LEGACY_OCEAN_DEPTH_BLOCKS - minDepth) / 2);
        double lower = -LEGACY_OCEAN_DEPTH_BLOCKS;
        double upper = -minDepth;
        double canyonUpper = -canyonMinDepth;

        MorphNoise.Node hills = MorphNoise.Perlin.ofScale(seed + 1, 150f, 3);
        hills = new MorphNoise.Mapped(hills, 0f, 1f, (float) lower, (float) upper);

        MorphNoise.Node canyons = MorphNoise.Perlin.ofScale(seed + 2, 150f, 4);
        canyons = MorphNoise.PowerCurve.of(canyons, 0.2f, 0f, 1f);
        canyons = new MorphNoise.Inverted(canyons, 0f, 1f);
        canyons = new MorphNoise.Mapped(canyons, 0f, 1f, (float) lower, (float) canyonUpper);

        MorphNoise.Node selector = MorphNoise.Perlin.ofScale(seed + 3, 500f, 1);
        MorphNoise.Node h = new MorphNoise.Blend(selector, hills, canyons, 0.6f, 0.65f, 0f, 1f);
        h = MorphNoise.warpPerlin(h, seed + 4, 50f, 2, 50f);
        return new MorphNoise.Clamped(h, (float) lower, (float) upper);
    }

    /** 供外部（出图脚本/探针）读取的常量。 */
    public static double deepBlocks() { return -LEGACY_OCEAN_DEPTH_BLOCKS; }
    public static double shallowBlocks() { return -Math.max(7, LEGACY_OCEAN_DEPTH_BLOCKS / 9); }

    /** {@code continentEdge = (c + 1) / 2}。 */
    private double continentEdge(double x, double z) {
        double c = edgeSource.sample(x, z);
        return (c + 1.0) * 0.5;
    }

    /** 遗留诊断：深海段高度（格），仅未绑定 unifiedHeight 时使用。 */
    private double oceanBlocks(double edge, double x, double z) {
        CrustAnchors anchors = crustAnchors(x, z);
        double shallow = anchors.shallowBlocks();
        double coast = 0.0;
        if (edge < CP_DEEP_OCEAN) return anchors.deepBlocks();
        if (edge > CP_ANCHOR) return coast;
        if (edge < CP_SHALLOW_OCEAN) {
            double a = hermite((edge - CP_DEEP_OCEAN) / (CP_SHALLOW_OCEAN - CP_DEEP_OCEAN));
            return lerp(anchors.deepBlocks(), shallow, a);
        }
        double a = hermite((edge - CP_SHALLOW_OCEAN) / Math.max(1e-6, CP_ANCHOR - CP_SHALLOW_OCEAN));
        return lerp(shallow, coast, a);
    }

    private CrustAnchors crustAnchors(double x, double z) {
        if (crustProfile == null) {
            double deep = MorphNoiseEval.precise(deepOcean, x, z);
            return new CrustAnchors(Math.min(deep, shallowBlocks()), shallowBlocks());
        }
        return crustProfile.at(x, z);
    }

    /** 陆地段高度（e）。 */
    private double landE(double x, double z) {
        return land.applyAsDouble(x, z);
    }

    /**
     * 高度（格）。生产：绑定 unifiedHeight 后直接取统一最终 e × 斜率；
     * 未绑定：遗留线性插值（仅诊断）。
     */
    public double heightBlocks(double x, double z) {
        if (unifiedHeight != null) {
            double e = unifiedHeight.applyAsDouble(x, z);
            if (heightBlocksFromE != null) return heightBlocksFromE.applyAsDouble(e);
            return e * (e >= 0 ? LEGACY_BLOCKS_PER_E_LAND : BLOCKS_PER_E_SEA);
        }
        double edge = continentEdge(x, z);
        double landB = landE(x, z) * LEGACY_BLOCKS_PER_E_LAND;
        if (edge < CP_SHALLOW_OCEAN) return oceanBlocks(edge, x, z);
        if (edge > CP_INLAND) return landB;
        double a = (edge - CP_SHALLOW_OCEAN) / (CP_INLAND - CP_SHALLOW_OCEAN);
        return lerp(oceanBlocks(edge, x, z), landB, a);
    }

    /** 完整世界 e（生产绑定 unifiedHeight 时直接返回；否则遗留换算）。 */
    public double e(double x, double z) {
        if (unifiedHeight != null) return unifiedHeight.applyAsDouble(x, z);
        double blocks = heightBlocks(x, z);
        return blocks >= 0 ? blocks / LEGACY_BLOCKS_PER_E_LAND : blocks / BLOCKS_PER_E_SEA;
    }

    /** 海陆局部层合成：{@code base + landWeight*landLocal + (1-landWeight)*oceanLocal}。 */
    static double composeUnifiedE(double base, double landWeight,
                                  double landLocal, double oceanLocal) {
        double landMix = clamp01(landWeight);
        return base + landMix * landLocal + (1.0 - landMix) * oceanLocal;
    }

    /** 分段类型（读实际高度，不读固定 edge 阈值）。 */
    public Sea sea(double x, double z) {
        double blocks = heightBlocks(x, z);
        if (blocks >= 0) return Sea.LAND;
        if (blocks >= -BEACH_DEPTH_BLOCKS) return Sea.COAST;
        if (blocks >= -SHALLOW_DEPTH_BLOCKS) return Sea.SHALLOW_OCEAN;
        return Sea.DEEP_OCEAN;
    }

    private static final double BEACH_DEPTH_BLOCKS = 2.0;
    private static final double SHALLOW_DEPTH_BLOCKS = 9.0;

    private static double clamp01(double v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    private static double hermite(double t) {
        double c = t < 0 ? 0 : (t > 1 ? 1 : t);
        return c * c * (3 - 2 * c);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
