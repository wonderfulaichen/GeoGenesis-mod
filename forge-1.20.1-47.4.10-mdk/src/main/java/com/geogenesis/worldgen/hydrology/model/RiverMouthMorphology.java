package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.TerrainScale;

/**
 * <h1>河口宽度形态（纯 Java，SCHEMA 259）</h1>
 *
 * <p>只负责一件事：把一条<b>入海</b>折线在靠近海的一端平滑展宽，形成可见的河口/三角湾过渡；
 * 不改变折线几何、不改变源头/湖泊/JOIN 的宽度规则，也不参与水位计算。</p>
 *
 * <h2>口径</h2>
 * <ul>
 *   <li><b>方向</b>：以折线弧长从源头累计；末端（{@code Trace.end == MOUTH_SEA}）为 1，
 *       向上游 {@value TerrainScale#RIVER_MOUTH_WIDEN_BLOCKS} block 内渐隐到 1，再往上完全不变。</li>
 *   <li><b>倍率</b>：以河口前 {@code 2 × 过渡带长度}（默认 64 blocks，短折线取全折线）内的
 *       最大半宽为基准，末端目标半宽 = 该基准 × {@value TerrainScale#RIVER_MOUTH_WIDEN_FACTOR}；
 *       逐节点只抬高、不压低，并同时受当前节点上限（湖泊接口/跨区继承）与全局 {@code maxHalf} 约束。
 *       不直接用末端原值作基准：入海末格粗格 Q 常被海格清零，末端原始河宽往往低于上游，
 *       直接相乘会"越展越窄"。</li>
 *   <li><b>短折线</b>：过渡带取 {@code min(配置长度, 折线总弧长)}，保证源头节点仍为 1 倍，
 *       不会被整条拉宽。</li>
 *   <li><b>连续</b>：用 smoothstep 做倍率插值，展宽起点处倍率与一阶变化均为 0，避免折角。</li>
 * </ul>
 *
 * <p>该模块只被 {@link RiverWidthProfile} 在完成全部源头/汇流/湖泊/端口约束之后调用；
 * 需与 {@code RiverMouthTransition} 配套阅读：后者管河口水深/水面，本类管河口宽度。</p>
 */
final class RiverMouthMorphology {

    private RiverMouthMorphology() { }

    /** 展宽倍率：1 = 未展宽；末端为 {@link TerrainScale#RIVER_MOUTH_WIDEN_FACTOR}。 */
    static double flareFactor(double arcFromSource, double arcLength) {
        if (!(arcLength > 0.0) || !Double.isFinite(arcLength)
                || !Double.isFinite(arcFromSource)) {
            return 1.0;
        }
        double zone = Math.min(TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS, arcLength);
        if (!(zone > 0.0)) return 1.0;
        double fromMouth = Math.max(0.0, arcLength - arcFromSource);
        if (fromMouth >= zone) return 1.0;
        double t = 1.0 - fromMouth / zone;
        return 1.0 + (TerrainScale.RIVER_MOUTH_WIDEN_FACTOR - 1.0) * smoothstep01(t);
    }

    /**
     * 对一条入海折线的逐节点半宽应用展宽。
     *
     * @param half   逐节点半宽（block），原地修改
     * @param arc    逐节点从源头累计弧长（block）
     * @param limits 逐节点半宽上限（block）；可为 null
     * @param maxHalf 全局半宽上限（block）
     */
    static void applySeaMouth(double[] half, double[] arc, double[] limits, double maxHalf) {
        if (half == null || arc == null || half.length < 2 || half.length != arc.length) return;
        double arcLength = arc[arc.length - 1];
        if (!(arcLength > 0.0) || !Double.isFinite(arcLength)) return;
        double zone = Math.min(TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS, arcLength);
        double lookback = Math.min(2.0 * zone, arcLength);
        double base = 0.0;
        for (int i = 0; i < half.length; i++) {
            if (arc[i] >= arcLength - lookback && Double.isFinite(half[i])) {
                base = Math.max(base, half[i]);
            }
        }
        if (!(base > 0.0)) return;
        for (int i = 0; i < half.length; i++) {
            double factor = flareFactor(arc[i], arcLength);
            if (!(factor > 1.0)) continue;
            double target = base * factor;
            if (limits != null && i < limits.length && Double.isFinite(limits[i])) {
                target = Math.min(target, limits[i]);
            }
            target = Math.min(target, maxHalf);
            if (target > half[i]) half[i] = target;
        }
    }

    private static double smoothstep01(double t) {
        double x = Math.max(0.0, Math.min(1.0, t));
        return x * x * (3.0 - 2.0 * x);
    }
}
