package com.geogenesis.worldgen.structure;

/**
 * 结构门控可调参数（纯 Java 核心，R008 配置化）。
 *
 * <p>由应用层 {@code GeoGenesisGenerator.refreshStructureGate()} 从 Forge 配置灌入；
 * 探针/无配置进程保持默认值（等价于历史固定阈值）。</p>
 */
public final class StructureGateTuning {

    public static final double DEFAULT_SLOPE_TOLERANCE = 1.0;
    public static final double DEFAULT_OCEAN_MIN_DEPTH = 1.5;

    private static volatile double slopeTolerance = DEFAULT_SLOPE_TOLERANCE;
    private static volatile double oceanMinWaterDepth = DEFAULT_OCEAN_MIN_DEPTH;

    private StructureGateTuning() {
    }

    /** 所有结构坡度上限的统一倍率：1=默认，越小越严格，越大越宽松。 */
    public static double slopeTolerance() {
        return slopeTolerance;
    }

    /** 海洋结构最小水深（块）。 */
    public static double oceanMinWaterDepth() {
        return oceanMinWaterDepth;
    }

    public static void configure(double slopeToleranceValue, double minWaterDepthValue) {
        slopeTolerance = clamp(slopeToleranceValue, 0.25, 2.0, DEFAULT_SLOPE_TOLERANCE);
        oceanMinWaterDepth = clamp(minWaterDepthValue, 0.0, 16.0, DEFAULT_OCEAN_MIN_DEPTH);
    }

    public static void reset() {
        slopeTolerance = DEFAULT_SLOPE_TOLERANCE;
        oceanMinWaterDepth = DEFAULT_OCEAN_MIN_DEPTH;
    }

    /** 静态调参快照。 */
    public record Snapshot(double slopeTolerance, double oceanMinWaterDepth) { }

    public static Snapshot snapshot() {
        return new Snapshot(slopeTolerance, oceanMinWaterDepth);
    }

    public static void restore(Snapshot s) {
        if (s == null) return;
        slopeTolerance = s.slopeTolerance();
        oceanMinWaterDepth = s.oceanMinWaterDepth();
    }

    private static double clamp(double value, double min, double max, double fallback) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}
