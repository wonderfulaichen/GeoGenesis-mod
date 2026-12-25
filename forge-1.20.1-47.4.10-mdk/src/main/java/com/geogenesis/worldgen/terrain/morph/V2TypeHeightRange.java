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

    // 2026-12-25 批次 B-4：标量阈值迁至 MorphScale 显式契约（h 单位），本类只保留别名。
    /** 满强度造山把上限抬高多少 h（≈0.18e；再经 MORPH_LOCAL_SCALE/budget 缩放）。 */
    private static final double OROGEN_GAIN = MorphScale.TYPE_OROGEN_GAIN_H;
    /** 满强度碰撞把上限抬高多少 h。 */
    private static final double COLLISION_GAIN = MorphScale.TYPE_COLLISION_GAIN_H;
    /** 满强度裂谷把上限压低多少 h。 */
    private static final double RIFT_GAIN = MorphScale.TYPE_RIFT_GAIN_H;
    /** 映射增益软下限的膝宽（h）：C∞ 过渡，禁止 max(1,·) 硬切换。 */
    private static final double GAIN_KNEE = MorphScale.TYPE_GAIN_KNEE_H;
    /** 范围最小跨度（h）：防纯低地把跨度压到 0。 */
    private static final double MIN_SPAN = MorphScale.TYPE_MIN_SPAN_H;
    /** 端点软收的半宽（h）；{@link #MIN_SPAN} 必须大于 2×它。 */
    private static final double CAP_ROUND = MorphScale.TYPE_CAP_ROUND_H;
    /** 构造强度零侧的圆化半宽（布局 0..1 无量纲）。 */
    private static final double STRENGTH_ROUND = MorphScale.TYPE_STRENGTH_ROUND_RAW;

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
        double[] c = components(h, w, layout);
        if (c == null) {
            return h;   // 退化保护（权重异常时保持原值）
        }
        return softCap(c[4], c[2], c[3]);
    }

    /**
     * 诊断只读：返回映射的中间量 {@code {lo0,hi0,lo,hi,mapped,span0}}（权重退化时 null）。
     * 仅 {@code diagnostics/**} 调用，不参与生产计算。
     */
    static double[] debugComponents(double h, double[] w, BaseTerrainProvider.Layout layout) {
        return components(h, w, layout);
    }

    private static double[] components(double h, double[] w, BaseTerrainProvider.Layout layout) {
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
            return null;
        }
        // ★ 2026-12-07（用户圈图：过渡带像被钳制）：原式按 (hi−lo)/span0 做仿射，
        //   在「造山→裂谷」过渡带该增益从 1.9 降到 0.78 —— 即把整条带的局部起伏
        //   等比压平（与旧版全局增益同一机制，只是空间变化版）。
        //   改为：增益下限锁 1 —— 造山侧仍按比例抬高（拉伸），裂谷/过渡带只允许
        //   softCap 在 hi 处封顶，起伏本体保留。保序性不变（单调仿射 + C∞ 端点）。
        // ★ 2026-12-07（用户圈图：⑪b 生效增益上的分界线）：上一版用 max(1,k)
        //   是硬切换（k=1 处导数跳变）⇒ 增益场被切出一条直线。按项目铁律改
        //   C∞ 软下限：gain = 1 + softPos(k−1, GAIN_KNEE)。
        //   k≫1 仍≈k（造山拉伸不变）；k<1 侧≈1（不压缩）；k≈1 附近平滑过渡。
        double gain = 1.0 + TectonicField.smoothPos((hi - lo) / span0 - 1.0, GAIN_KNEE);
        double mapped = lo + (h - lo0) * gain;
        return new double[]{lo0, hi0, lo, hi, mapped, span0};
    }

    /**
     * 诊断只读：返回当前点的构造布局与「MIN_SPAN 硬钳制」的余量。
     *
     * <p>返回 {@code {oro, col, rift, minMargin, clampedCount, activeCount}}，
     * 其中 {@code minMargin = min(hiI − (loI + MIN_SPAN))}（&le;0 即被钳）。
     * 只用于定位折痕是否来自 {@link #map} 中那处 {@code MIN_SPAN} 硬钳制；
     * 不参与任何生产计算。</p>
     */
    static double[] debugMinSpan(double[] w, BaseTerrainProvider.Layout layout) {
        double oro = TectonicField.smoothPos(layout.orogen(), STRENGTH_ROUND);
        double col = TectonicField.smoothPos(layout.collision(), STRENGTH_ROUND);
        double rift = TectonicField.smoothPos(layout.rift(), STRENGTH_ROUND);
        double minMargin = Double.POSITIVE_INFINITY;
        int clamped = 0;
        int active = 0;
        for (int i = 0; i < w.length; i++) {
            if (w[i] == 0.0) {
                continue;
            }
            active++;
            double loI = LO0[i];
            double hiI = HI0[i]
                    + OROGEN_GAIN * OROGEN_SENS[i] * oro
                    + COLLISION_GAIN * COLLISION_SENS[i] * col
                    - RIFT_GAIN * RIFT_SENS[i] * rift;
            double margin = hiI - (loI + MIN_SPAN);
            if (margin <= 0.0) {
                clamped++;
            }
            minMargin = Math.min(minMargin, margin);
        }
        return new double[]{oro, col, rift,
                active == 0 ? 0.0 : minMargin, clamped, active};
    }

    /**
     * 把值软收到 {@code [lo,hi]}：区间内部<b>恒等</b>，越界时 C∞ 渐近到
     * {@code lo / hi}（永不平台、永不等于端点）。
     *
     * <p>2026-12-07：原实现用 exp 分支，两端接缝处只有 C¹（曲率跳变），
     * 沿收束边仍可读到一条“接缝线”。改用 softplus 差式，处处 C∞。</p>
     */
    private static double softCap(double v, double lo, double hi) {
        double k = CAP_ROUND;
        // 对称 softplus 差：区间内部 ≈ 恒等，两端 C∞ 渐近到 lo/hi。
        // ⚠ 2026-12-07：旧式 {@code v − k·sp((v−hi+k)/k) + k·sp((lo+k−v′)/k)} 在靠近
        //   下界处会整体抬升（v=lo 时偏移 ≈0.7k 而非 ≈0），内部不再是恒等；已换成本式。
        return lo + k * (softPlus((v - lo) / k) - softPlus((v - hi) / k));
    }

    /** {@code ln(1+e^t)} 的数值稳定实现。 */
    private static double softPlus(double t) {
        if (t > 0.0) return t + Math.log1p(Math.exp(-t));
        return Math.log1p(Math.exp(t));
    }
}