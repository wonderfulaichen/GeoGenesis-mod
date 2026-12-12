package com.geogenesis.worldgen.surface;

/**
 * S2.5d 表层覆盖策略（纯 Java，不碰方块）：把材料状态映射成"地表露出的覆盖物类别"。
 *
 * <p><b>分工（避免把群系逻辑复制一遍）</b>：</p>
 * <ul>
 *   <li>群系决定植被基线（草/灰化土/沙/砾/岩）。凡植被覆盖的格，本类返回
 *       {@link Cover#VEGETATED}，落块层继续用群系方块；</li>
 *   <li>只有群系基线本身已"露土"（沙/岩/恶地）时，才由本类按<b>材料粒度</b>决定露出的
 *       是沙、粉土、黏土还是砾石；</li>
 *   <li>风化层被吹蚀/未风化到阈值以下 → {@link Cover#BARE_ROCK}，落块层回落到地层方块。</li>
 * </ul>
 *
 * <p><b>供沙来源（设计口径）</b>：沙不是凭空出现的 —— 只来自
 * ① 砂岩/花岗质基岩的风化（{@link WeatheringField} 的粒度表已给砂质份额）；
 * ② 风再搬运后的集中（{@link WindErosion} 吹蚀—输运—沉积）。黏土/碳酸盐岩的干旱区
 * 不产沙，露出砾石滞留面/黏土坪/裸岩。阈值集中在本类，落块层只做类别→方块映射。</p>
 *
 * <p>相邻类别之间用逐格确定性抖动过渡，不产生沿份额等值线的边界。</p>
 */
public final class SurfaceCover {
    public enum Cover { VEGETATED, SAND, SILT, CLAY, GRAVEL, BARE_ROCK }

    /** 沙面所需最小沙质量（块当量）；低于它只是薄砂/裸岩。 */
    public static final double MIN_SAND = 0.06;
    /** 粉砂/黏土面所需最小细粒质量（块当量）。 */
    public static final double MIN_FINE = 0.08;
    /** 砾石滞留面所需最小砾石质量。 */
    public static final double MIN_GRAVEL = 0.03;
    /** 主导粒度份额接近时的抖动幅度（份额单位）。 */
    public static final double TIE = 0.10;

    private SurfaceCover() { }

    /**
     * @param m        材料（null = 无风化层）
     * @param exposure 群系基线是否已露土（沙/岩/恶地等）；false = 植被覆盖，交给群系方块
     * @param cellKey  逐格确定性键（份额接近时按它抖动，避免等值线边界）
     */
    public static Cover classify(SurfaceMaterial m, boolean exposure, long cellKey) {
        if (!exposure) return Cover.VEGETATED;
        if (m == null || m.regolithBlocks() <= 0.0) return Cover.BARE_ROCK;
        double reg = m.regolithBlocks();
        double sand = m.sand() * reg, silt = m.silt() * reg;
        double clay = m.clay() * reg, gravel = m.gravel() * reg;
        double fines = sand + silt + clay;
        if (fines < MIN_FINE) {
            return gravel >= MIN_GRAVEL && gravel >= fines ? Cover.GRAVEL : Cover.BARE_ROCK;
        }
        // 份额加抖动后取最大：份额接近的格按格随机决胜，边界不会沿等值线走
        int best = 0;
        double bv = sand + (hash01(cellKey, 0) - 0.5) * TIE * reg;
        double v = silt + (hash01(cellKey, 1) - 0.5) * TIE * reg;
        if (v > bv) { best = 1; bv = v; }
        v = clay + (hash01(cellKey, 2) - 0.5) * TIE * reg;
        if (v > bv) { best = 2; bv = v; }
        v = gravel + (hash01(cellKey, 3) - 0.5) * TIE * reg;
        if (v > bv) { best = 3; }
        return switch (best) {
            case 0 -> sand >= MIN_SAND ? Cover.SAND : Cover.BARE_ROCK;
            case 1 -> Cover.SILT;
            case 2 -> Cover.CLAY;
            default -> gravel >= MIN_GRAVEL ? Cover.GRAVEL : Cover.BARE_ROCK;
        };
    }

    /** 诊断/应用层共用的逐格键：同坐标恒同值。 */
    public static long cellKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static double hash01(long key, int salt) {
        long h = key ^ (salt * 0x9E3779B97F4A7C15L);
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
