package com.geogenesis.worldgen.terrain;

/**
 * Continuous, plate-independent crust properties sampled at world coordinates.
 *
 * <p>The continental fraction is the {@link ContinentField} multi-scale shell value
 * (core lattice + terrains + seaways + four-layer domain warp + FBM shaping),
 * mapped to [0,1] by a continuous smoothstep. <b>No shell threshold defines the
 * coastline.</b> It only says "how continental the crust is here"; final land/sea
 * is the sign of the composed height relative to the sea level.</p>
 */
public final class CrustPropertyField {

    private static final double[] AGE_WAVELENGTHS = {8_000.0, 4_000.0, 2_000.0};
    private static final double[] AGE_WEIGHTS = {1.0, 0.5, 0.25};
    /**
     * Continental crust fraction from the raw shell value.
     *
     * <p><b>为什么直接用壳值过零</b>：36000wu 窗口实测 {@code shell>0} 占 35.23%，
     * 与目标陆地 36% 天然吻合——{@link ContinentField} 的壳值本身就是按
     * “过零即陆”标定的（A3 岸线锚）。因此这里用一条对称的连续映射，
     * 让壳值符号决定“偏陆壳 / 偏洋壳”，过渡宽度取 ±0.55 使陆地边缘平滑。</p>
     *
     * <p>⚠ 仍然<b>不是</b>“c 决定海岸线”：{@code continental01} 只参与物性
     * （厚度/密度 → 浮力基底）。海岸是最终合成高度穿越 {@code e=0} 的位置，
     * 与这条映射不构成一一对应（H0、局部形态、构造趋势都会移动水线）。</p>
     */
    private static final double CONTINENT_LO = -0.55;
    private static final double CONTINENT_HI = 0.55;

    /**
     * 陆壳目标物性：<b>必须让陆壳基底自身高于海平面</b>。
     *
     * <p>历史教训（本轮实测）：陆壳浮力若只比洋壳高一点（0.097 vs 0.053），
     * 整条浮力轴的最大值仍落在海平面以下（实测 base-e 最大 −0.114e）⇒
     * “全海洋基底 + 全靠 Morph 造陆”，大陆没有物理基底、海岸形状也被类型场
     * 主导。正确关系是：洋壳显著低于海平面、陆壳显著高于海平面，
     * 两者的过渡区（自然过零）才是海岸。
     *
     * <p>现取 0.62/0.52 ⇒ 浮力 {@code 0.62×0.43≈0.267}，洋壳 0.053，
     * 配合 {@code UNIFIED_E_PER_BUOYANCY=8} 与全局标定的 B0，
     * 陆壳基底约 +0.7e、洋壳约 −0.6e，两侧都留有 Morph 起伏余量。</p>
     */
    private static final double CONTINENT_THICKNESS = 0.34;
    private static final double CONTINENT_DENSITY = 0.60;

    private final SeededFbmField ageField;
    private final ContinentField continent;

    public CrustPropertyField(long seed, TerrainParams params) {
        this.ageField = new SeededFbmField(seed, 7_411, AGE_WAVELENGTHS, AGE_WEIGHTS);
        this.continent = new ContinentField(params);
        this.continent.seed(seed);
    }

    public Sample sample(double x, double z) {
        double continental01 = smoothstep(CONTINENT_LO, CONTINENT_HI, continent.productionShell(x, z));
        double age01 = clamp01(0.5 + 0.5 * ageField.sample(x, z));
        return fromAge(continental01, age01);
    }

    /**
     * 从「陆壳占比 + 年龄」构造同口径物性（厚度/密度）；供 V2 成因链派生属性复用，
     * 避免两套厚度/密度公式漂移。表达式与 {@link #sample} 完全一致。
     */
    public static Sample fromAge(double continental01, double age01) {
        double oceanThickness = 0.20 + 0.35 * age01;
        double oceanDensity = 0.62 + 0.30 * age01;
        double thickness = lerp(oceanThickness, CONTINENT_THICKNESS, continental01);
        double density = lerp(oceanDensity, CONTINENT_DENSITY, continental01);
        return new Sample(continental01, age01, thickness, density);
    }

    public record Sample(double continental01, double age01, double thickness, double density) { }

    private static double smoothstep(double lo, double hi, double value) {
        double t = clamp01((value - lo) / (hi - lo));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : (value > 1.0 ? 1.0 : value);
    }
}
