package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * V2「各类型高度上下限」的输出侧保序映射（2026-12-06 第五次纠正，现行）。
 *
 * <h2>用户口径</h2>
 * <p>「地形类型会根据构造带在放置不同位置有不同的地形类型高度上下限。」
 * 「只在输出侧做一次保序映射」；「陆侧构造带不再作为第二套山体高度额外相加」。</p>
 *
 * <h2>做法</h2>
 * <p>每条目（18 条 Morph 配方）有一个基准高度范围 {@code [LO0, HI0]}，来自
 * {@code runMorphEntryRangeProbe} 的 p01/p99（源数据 e → (e−0.02)/1.5）。
 * 构造布局只连续调整这些范围的上限：</p>
 * <ul>
 *   <li><b>造山</b>抬高「山地/丘陵/复合」的上限（平原/草原几乎不动）；</li>
 *   <li><b>碰撞</b>优先抬高「高原」的上限；</li>
 *   <li><b>裂谷</b>压低「山地/高原」的上限（谷底不抬下限）；</li>
 *   <li>调整量经 {@link TectonicField#smoothPos} 软钳制，端点用 C¹ 软收
 *       （{@link #softCap}），不做硬饱和、不留平台边。</li>
 * </ul>
 *
 * <p>映射本身是按 18 条目权重加权的仿射变换：</p>
 * <pre>
 *   lo0 = Σ w_i·LO0_i      hi0 = Σ w_i·HI0_i
 *   lo  = Σ w_i·lo_i(layout)   hi = Σ w_i·hi_i(layout)
 *   h'  = lo + (h − lo0)·(hi − lo)/(hi0 − lo0)      // 保序
 * </pre>
 * <p>它替代了旧的全局增益（{@code V2LandEnvelope.reliefGain}）：增益对整条带统一乘
 * 1.6/0.5，会把类型场压成一条均匀的“钳制带”；本映射只改各类型自己的上下限，
 * 类型内部的高低顺序与配方形态不变。</p>
 */
final class V2TypeHeightRange {
    /** 基准下限（h 单位 = coveredHeight）。下标与 {@link MorphCatalog} 条目一致。 */
    private static final double[] LO0 = {
            0.0013, -0.0089, 0.0093, 0.0960, 0.0678,
            0.0000, 0.0075, 0.0084, 0.0089,
            0.0000, 0.0000, 0.0000, 0.0184, 0.0184,
            0.0868, 0.0108, 0.0250, 0.0731
    };
    /** 基准上限（h 单位；p99）。 */
    private static final double[] HI0 = {
            0.0788, 0.0325, 0.2905, 0.3543, 0.3362,
            0.0704, 0.2437, 0.3131, 0.2956,
            0.2419, 0.3157, 0.3019, 0.3201, 0.3101,
            0.3344, 0.3344, 0.3678, 0.4900
    };
    /** 造山对「上限」的灵敏度（0..1）：山地最高，平原/草原接近 0。 */
    private static final double[] OROGEN_SENS = {
            0.05, 0.05, 0.60, 0.80, 0.80,
            0.05, 0.55, 0.70, 0.70,
            0.55, 0.70, 0.70, 0.70, 0.70,
            0.75, 0.50, 0.30, 1.00
    };
    /** 碰撞对「上限」的灵敏度：高原最高（「高原跟碰撞」）。 */
    private static final double[] COLLISION_SENS = {
            0.05, 0.05, 0.15, 0.20, 0.20,
            0.05, 0.15, 0.20, 0.20,
            0.15, 0.20, 0.20, 0.20, 0.20,
            0.25, 1.00, 0.30, 0.40
    };
    /** 裂谷对「上限」的压低灵敏度：山地/高原最高（「裂谷压低山地」）。 */
    private static final double[] RIFT_SENS = {
            0.10, 0.10, 0.40, 0.55, 0.55,
            0.10, 0.40, 0.50, 0.50,
            0.40, 0.50, 0.50, 0.50, 0.50,
            0.55, 0.80, 0.30, 1.00
    };

    /** 满强度造山把上限抬高多少 h（≈0.18e；再经 MORPH_LOCAL_SCALE/budget 缩放）。 */
    private static final double OROGEN_GAIN = 0.42;
    /** 满强度碰撞把上限抬高多少 h。 */
    private static final double COLLISION_GAIN = 0.30;
    /** 满强度裂谷把上限压低多少 h。 */
    private static final double RIFT_GAIN = 0.20;
    /** 范围最小跨度（h）：防纯低地把跨度压到 0。 */
    private static final double MIN_SPAN = 0.05;
    /** 端点软收的半宽（h）；{@link #MIN_SPAN} 必须大于 2×它。 */
    private static final double CAP_ROUND = 0.02;
    /** 构造强度零侧的圆化半宽（布局 0..1 单位）。 */
    private static final double STRENGTH_ROUND = 0.02;

    private V2TypeHeightRange() {
    }

    /**
     * 把类型配方高度映射到该处该类型的上下限。
     *
     * @param h      18 条目权重混合后的 coveredHeight（h 单位）
     * @param w      18 条目权重（Σ=1）
     * @param layout 该点的连续构造布局（0..1）
     * @return 映射后的 h（保序；端点 C¹ 软收）
     */
    static double map(double h, double[] w, BaseTerrainProvider.Layout layout) {
        double oro = TectonicField.smoothPos(layout.orogen(), STRENGTH_ROUND);
        double col = TectonicField.smoothPos(layout.collision(), STRENGTH_ROUND);
        double rift = TectonicField.smoothPos(layout.rift(), STRENGTH_ROUND);
        double lo0 = 0.0;
        double hi0 = 0.0;
        double lo = 0.0;
        double hi = 0.0;
        for (int i = 0; i < w.length; i++) {
            double wi = w[i];
            if (wi == 0.0) {
                continue;
            }
            double loI = LO0[i];
            double hiI = HI0[i]
                    + OROGEN_GAIN * OROGEN_SENS[i] * oro
                    + COLLISION_GAIN * COLLISION_SENS[i] * col
                    - RIFT_GAIN * RIFT_SENS[i] * rift;
            if (hiI < loI + MIN_SPAN) {
                hiI = loI + MIN_SPAN;
            }
            lo0 += wi * LO0[i];
            hi0 += wi * HI0[i];
            lo += wi * loI;
            hi += wi * hiI;
        }
        double span0 = hi0 - lo0;
        if (!(span0 > 1e-9)) {
            return h;   // 退化保护（权重异常时保持原值）
        }
        double mapped = lo + (h - lo0) * (hi - lo) / span0;
        return softCap(mapped, lo, hi);
    }

    /**
     * 把值软收到 {@code [lo,hi]}：区间内恒等，越界时 C¹ 渐近到端点（永不平台）。
     * 比 {@code smoothMin/Max} 更适合“高度上限”：不会把极端峰顶压成平顶。
     */
    private static double softCap(double v, double lo, double hi) {
        double k = CAP_ROUND;
        if (v < lo + k) {
            return lo + k * Math.exp((v - (lo + k)) / k);
        }
        if (v > hi - k) {
            return hi - k * Math.exp(-(v - (hi - k)) / k);
        }
        return v;
    }
}