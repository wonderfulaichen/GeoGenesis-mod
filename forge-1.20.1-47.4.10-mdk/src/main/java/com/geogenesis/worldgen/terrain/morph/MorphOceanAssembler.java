package com.geogenesis.worldgen.terrain.morph;

/**
 * 海陆装配器：把统一基底的最终 e 暴露给海陆分段/高度查询。
 *
 * <p>生产高度只由统一最终 e 函数给出（{@code UnifiedBaseField} + Morph 局部层；
 * 岸线由最终 {@code e} 穿越 0 决定），本类不再生成海岸剖面；
 * {@link #composeUnifiedE} 负责按 {@code landWeight} 混合 landLocal / oceanLocal。</p>
 *
 * <p>旧三段海岸/固定浅台模板与依赖 {@code legacy-320} 斜率的未绑定 fallback 已删除。</p>
 */
public final class MorphOceanAssembler {

    /** 海洋类型（供类型图着色/诊断）。 */
    public enum Sea { DEEP_OCEAN, SHALLOW_OCEAN, COAST, LAND }

    private final java.util.function.DoubleBinaryOperator height;
    /** e → 相对海面的块高（生产传 HeightCurve.heightFromE(e) − seaLevelY）。 */
    private final java.util.function.DoubleUnaryOperator heightBlocksFromE;

    public MorphOceanAssembler(java.util.function.DoubleBinaryOperator height,
                               java.util.function.DoubleUnaryOperator heightBlocksFromE) {
        this.height = java.util.Objects.requireNonNull(height);
        this.heightBlocksFromE = java.util.Objects.requireNonNull(heightBlocksFromE);
    }

    /** 高度（格，相对海面）：统一最终 e 经当前 profile 的 HeightCurve 换算。 */
    public double heightBlocks(double x, double z) {
        return heightBlocksFromE.applyAsDouble(height.applyAsDouble(x, z));
    }

    /** 完整世界 e（与统一高度入口同源）。 */
    public double e(double x, double z) {
        return height.applyAsDouble(x, z);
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
}
