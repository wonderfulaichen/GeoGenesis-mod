package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.TerrainScale;

/**
 * <h1>河流入海过渡（纯 Java，零 MC 依赖）</h1>
 *
 * <p>本类是河口段的<b>唯一数值契约</b>：沿水流方向到海的距离 → 过渡系数 → 统一水面，
 * 再把目标水深按同一系数渐隐。下切与灌水都消费本类给出的水面/深度，
 * 不允许在别处另算一套入海水面。</p>
 *
 * <h2>规则</h2>
 * <ol>
 *   <li><b>距离</b>：以粗格 {@code parent} 森林沿水流到最近海格（{@code sea[]}）的累计步长
 *       （单位 MC block）定义；到海格为 0，无法到海或下游经湖（{@code lake[]}）为 {@code NaN}。</li>
 *   <li><b>过渡系数</b>：{@code fade = smoothstep(clamp(dist / TAPER))}；
 *       河口 {@code dist→0 ⇒ fade→0}，上游达到 {@code TAPER} 后 {@code fade=1}。</li>
 *   <li><b>统一水面</b>：{@code S_mouth = seaLevel + max(0, S − seaLevel) · fade}。
 *       {@code S < seaLevel} 的低洼河段并入海面（回水/河口）；{@code S ≥ seaLevel} 的河面平滑降到海面。
 *       结果恒 {@code ≥ seaLevel}，因此河口水顶块与海洋水顶块同口径（不再出现
 *       “按河面切床、按海面灌水”的错位）。</li>
 *   <li><b>深度渐隐</b>：目标水深乘同一 {@code fade}，但保留极小的正目标
 *       {@link #MIN_CONNECT_DEPTH_BLOCKS}，让 {@code wetBed} 仍能切出至少一格与海连通的水柱；
 *       河床最终由 {@code wetBed} 的整数顶面夹紧，不会凭空抬高原地形。</li>
 * </ol>
 */
final class RiverMouthTransition {

    /** 河口最低正目标水深（MC block）：保证 wetBed 保留一格入海连通水柱。 */
    static final double MIN_CONNECT_DEPTH_BLOCKS = 0.5;

    private RiverMouthTransition() { }

    /**
     * 每个粗格沿水流到海的距离（MC block）；海格=0，不能到海=NaN。
     *
     * @param sea     海格掩码（{@code k = gi*n + gj}）
     * @param parent  下游粗格索引（与 {@code sea} 同索引）
     * @param n       网格边长
     * @param step    粗格边长（MC block）
     */
    static double[] seaFlowDistance(boolean[] sea, boolean[] lake, int[] parent, int n, int step) {
        int cells = n * n;
        double[] dist = new double[cells];
        java.util.Arrays.fill(dist, Double.NaN);
        if (sea == null || parent == null || sea.length < cells || parent.length < cells) return dist;

        int[] childCount = new int[cells];
        for (int k = 0; k < cells; k++) {
            int par = parent[k];
            if (par >= 0 && par < cells && par != k) childCount[par]++;
        }
        int[] order = new int[cells];
        int qh = 0, qt = 0;
        for (int k = 0; k < cells; k++) if (childCount[k] == 0) order[qt++] = k;
        while (qh < qt) {
            int k = order[qh++];
            int par = parent[k];
            if (par >= 0 && par < cells && par != k && --childCount[par] == 0) order[qt++] = par;
        }
        // order 是上游→下游（Kahn：child 先于 parent）；反向遍历保证 parent 距离先算。
        for (int i = qt - 1; i >= 0; i--) {
            int k = order[i];
            if (lake != null && lake[k]) continue; // 湖是屏障：入湖河段不得被当成入海河口
            if (sea[k]) {
                dist[k] = 0.0;
                continue;
            }
            int par = parent[k];
            if (par >= 0 && par < cells && par != k && Double.isFinite(dist[par])) {
                dist[k] = dist[par] + step;
            }
        }
        return dist;
    }

    /** 到海距离（MC block）→ 过渡系数：河口 0，上游 ≥ TAPER 后 1；非有限按 1（不启用过渡）。 */
    static double fade(double distanceToSeaBlocks) {
        if (!Double.isFinite(distanceToSeaBlocks)) return 1.0;
        if (distanceToSeaBlocks <= 0.0) return 0.0;
        double t = distanceToSeaBlocks / TerrainScale.RIVER_MOUTH_TAPER_BLOCKS;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * 河口统一水面（连续 Y，MC block）：与海面平滑衔接，且恒 ≥ {@code seaLevel}。
     *
     * @param surface  当前河面（已过普通河水 ≤ eroded / 单调上限）
     * @param seaLevel 海平面（连续 Y）
     * @param fade     {@link #fade(double)} 结果
     */
    static double surface(double surface, double seaLevel, double fade) {
        if (!Double.isFinite(surface)) return surface;
        if (!(surface >= seaLevel)) return seaLevel;
        double f = Double.isFinite(fade) ? Math.max(0.0, Math.min(1.0, fade)) : 1.0;
        if (f >= 1.0) return surface;
        return seaLevel + (surface - seaLevel) * f;
    }

    /**
     * 发布水面的最终归一：河床一旦切到海面水块层以下（落块层会按海洋列灌到海平面），
     * 发布水面必须同步回海平面，否则“按河面切床、按海面灌水”仍会错位。
     * 未切到海面水块层以下时原样返回。
     */
    static double finalSurface(double surface, double carvedGroundY, double seaLevel) {
        int seaTopBlock = TerrainScale.waterTopBlock(seaLevel);
        if (Math.floor(carvedGroundY) < seaTopBlock) return seaLevel;
        return surface;
    }

    /** 河口目标水深：乘过渡系数渐隐到接近 0，但保持正的最小连通目标。 */
    static double targetDepth(double baseTargetDepth, double fade) {
        double f = Double.isFinite(fade) ? Math.max(0.0, Math.min(1.0, fade)) : 1.0;
        double scaled = Double.isFinite(baseTargetDepth) ? baseTargetDepth * f : baseTargetDepth;
        if (!(scaled > 0.0)) return MIN_CONNECT_DEPTH_BLOCKS;
        return Math.max(scaled, MIN_CONNECT_DEPTH_BLOCKS);
    }
}
