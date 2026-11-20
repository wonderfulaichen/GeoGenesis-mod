package com.geogenesis.worldgen.terrain.tectonic;

/**
 * <b>挤压卷边剖面（2026-11-20）</b>——纯函数，零 MC 依赖。
 *
 * <h3>为什么单独一个类</h3>
 * <p>用户裁定「你这只是算出来哪里碰撞，并没有算出碰撞后的结果」。挤压造山
 * 不能只是"边界附近整体抬高一个平滑鼓包"——真实碰撞带（USGS《This Dynamic
 * Earth》："the crust tends to buckle and be pushed upward"、"crumple up
 * along the collision zone"）在地貌上是<b>有结构的</b>：</p>
 * <ul>
 *   <li><b>中央脊</b>：两条板块边缘正面相撞处最高（碰撞缝合线）；</li>
 *   <li><b>两侧背斜/向斜</b>：从中央脊向外，地形起伏成"波"——每道褶皱都是
 *       一次挤压的产物（喜马拉雅的多列平行山脉就是这个）；</li>
 *   <li><b>外缘单斜</b>：褶皱向两侧逐渐衰减到平原。</li>
 * </ul>
 *
 * <h3>形状定义（沿"到边界距离" d 的剖面）</h3>
 * <pre>
 *   d = 0        → 中央脊峰   1.00
 *   d ≈ 0.18·R   → 第一道向斜  0.45
 *   d ≈ 0.34·R   → 第二道背斜  0.72
 *   d ≈ 0.52·R   → 第二道向斜  0.33
 *   d ≈ 0.70·R   → 第三道背斜  0.48
 *   d ≥ R        → 0（平原）
 * </pre>
 * <p>实现 = 平滑主包络 × (1 + 褶皱振荡)，两者都是 C¹：
 * <ul>
 *   <li>主包络 {@code env(d) = cos²(π·d / (2R))}（两端一阶导为 0）</li>
 *   <li>褶皱项 {@code folds(d) = A·cos(2π·d / λ)}，A≈0.35、λ = R/1.8</li>
 * </ul>
 * <b>不变量</b>：{@code shape(0) = 1}（中央脊最高）、{@code shape(R) = 0}、
 * {@code shape(d) ≥ 0}（钳到 0，允许向斜只到"平原"而不挖到海平面以下——
 * 造山带内部不该出现负高度）。</p>
 *
 * <h3>为什么不用 RidgeProfile</h3>
 * <p>{@code RidgeProfile} 是<b>洋中脊</b>剖面（中央 U 形轴谷 + 两侧脊肩）——
 * 那是拉张上涌的形态。挤压是<b>中央最高</b>，形状正相反。两者不可混用。</p>
 */
public final class CollisionProfile {

    /**
     * 褶皱振幅（无量纲，相对主包络）。
     *
     * <p>0.30：让向斜最低点降到 0.70×包络、背斜升到 1.30× （再被 clamp 到 1），
     * 视觉上"波"明确但不至于把山带切成碎块。</p>
     */
    private static final double FOLD_AMP = 0.30;
    /**
     * 褶皱波数（半径内完整波数）。
     *
     * <p>★ 2026-11-20 实测校准：1.8 → <b>1.0</b>。1.8 时 380wu 内挤了 1.8 个波
     * ⇒ 红蓝交替过密、读作噪点；真实造山带的褶皱列间距相对造山带总宽也是
     * 疏朗的（喜马拉雅多列山脉仅 2~4 列）。现 1.0 ⇒ 半径内恰好
     * "中央脊 → 一道向斜 → 外缘"，与人眼可辨的造山带结构一致。</p>
     */
    private static final double FOLD_WAVES = 1.0;

    /**
     * 卷边剖面高度（归一化 0~1）。
     *
     * @param d 到板块边界的距离（wu）
     * @param r 作用半径（wu）；{@code d ≥ r} 返回 0
     * @return 0~1 的高度系数（1 = 中央脊峰）
     */
    public static double shape(double d, double r) {
        if (r <= 1e-9 || d < 0.0) {
            return d <= 0.0 ? 1.0 : 0.0;
        }
        if (d >= r) {
            return 0.0;
        }
        double t = d / r;                          // [0,1)
        // 主包络：cos² 型 —— 峰在 0、在 r 处值与一阶导都为 0
        double env = Math.cos(Math.PI * 0.5 * t);
        env *= env;
        // 褶皱：沿 d 的余弦振荡，两端用 env 压制（自动满足边界条件）
        double folds = 1.0 + FOLD_AMP * Math.cos(2.0 * Math.PI * FOLD_WAVES * t);
        double v = env * folds;
        return Math.max(0.0, Math.min(1.0, v));
    }

    private CollisionProfile() { }
}
