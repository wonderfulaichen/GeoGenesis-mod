package com.geogenesis.worldgen.surface.visual;

/**
 * 自研树木的可配置旋钮（纯 Java，零 MC/Forge 依赖）。
 *
 * <p>配置值由应用层 {@code GeoGenesisGenerator} 从 {@code GeoGenesisConfig} 灌入；
 * 核心层 {@link TreeSpecies} 只读这里的快照，保持核心纯度。
 * 默认值等价于旧行为（密度×1、树线偏移 0、坡度上限 0.55）。</p>
 */
public final class TreeTuning {

    private static volatile double densityMul = 1.0;
    private static volatile double treeLineOffsetE = 0.0;
    private static volatile double slopeLimit = 0.55;

    private TreeTuning() {}

    public static double densityMul() { return densityMul; }

    public static double treeLineOffsetE() { return treeLineOffsetE; }

    public static double slopeLimit() { return slopeLimit; }

    /** 应用层灌入配置（越界值在这里夹取，核心不再信任外部）。 */
    public static void configure(double density, double lineOffset, double slopeLimitValue) {
        densityMul = Math.max(0.0, Math.min(4.0, density));
        treeLineOffsetE = Math.max(-0.3, Math.min(0.3, lineOffset));
        slopeLimit = Math.max(0.1, Math.min(1.0, slopeLimitValue));
    }

    /** 恢复默认（探针/独立预览进程使用）。 */
    public static void reset() {
        configure(1.0, 0.0, 0.55);
    }
}
