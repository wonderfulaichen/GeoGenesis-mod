package com.geogenesis.worldgen.hydrology.model;

/**
 * W1-C：Budyko 型空间径流系数（纯函数）。
 *
 * <p><b>借的是什么</b>：wegener v0.5.0 的 {@code MacroHydro} 用 Budyko 曲线把「降水—潜在蒸发」
 * 折算成径流系数，并按参考气候归一化（{@code MacroHydro.java:6779-6803}：{@code phi = 0.40·PET/p}、
 * {@code raw = 1/(1+phi)}、{@code C = clamp(raw/rawRef, 0.25, 1.25)}）。我们只借这条曲线的
 * <b>形状与归一化口径</b>，常数按本项目的气候量纲重新标定。</p>
 *
 * <p><b>归一化是刻意的</b>：参考气候（降水 0.5、温度 0）处 {@link #factor} 恒等于 <b>1.0</b>
 * ⇒ 平均气候下河网与现状逐位一致，只有偏离参考气候的地方才增减产流。
 * 这样「空间降水→产流」不会把已验收的河网整体推翻，只在干区变稀、湿区变密。</p>
 *
 * <p><b>量纲</b>：输入降水沿用项目口径 {@code precipitation ∈ [0,1.5]}（0.5 ≈ 温带均值），
 * 温度沿用归一化 {@code temperature ∈ [-1,1]}；映射到摄氏 {@code T = 15 + 15·t} 只为复用
 * 参考的 PET 形状，不是真实气象。输出 = 逐格产流的<b>倍率</b>（相对参考气候），
 * 乘在 {@code runoffPerCell} 上；不是绝对流量。</p>
 */
final class RunoffField {

    /** 参考气候：与 {@code LakeWaterBalance.Climate(0.004, 0.002, 0.3)} 的标定同源。 */
    static final double REF_PRECIP = 0.5;
    static final double REF_TEMP = 0.0;
    /** 参考点的 Budyko 原始值（归一化分母）。 */
    private static final double REF_RAW = raw(REF_PRECIP, REF_TEMP);
    /** 归一化系数的夹持区间（参考口径）。 */
    private static final double COEFF_MIN = 0.25, COEFF_MAX = 1.25;
    /** 倍率上限：极湿区最多把产流放大到参考的 1.55 倍（防止河网过密）。 */
    static final double FACTOR_MAX = 1.55;

    private RunoffField() { }

    /**
     * 逐格产流倍率：{@code (P/Pref) × clamp(budyko(P,T)/budyko(Pref,Tref), 0.25, 1.25)}，
     * 再夹到 {@code [0, 1.55]}。参考气候处严格等于 1.0。
     *
     * <p>非有限输入退回 1.0（中性）：水文不能因为一个坏采样点就把整片河网判死。</p>
     */
    static double factor(double precipitation, double temperature) {
        if (!Double.isFinite(precipitation) || !Double.isFinite(temperature)) return 1.0;
        double p = Math.max(0.0, Math.min(1.5, precipitation));
        double t = Math.max(-1.0, Math.min(1.0, temperature));
        double coeff = raw(p, t) / REF_RAW;
        coeff = Math.max(COEFF_MIN, Math.min(COEFF_MAX, coeff));
        double f = (p / REF_PRECIP) * coeff;
        return Math.max(0.0, Math.min(FACTOR_MAX, f));
    }

    /** 参考曲线：{@code PET = (0.08 + 0.62·S((T+6)/36)) · (1.12 − 0.20·S(P/0.80))}，{@code 1/(1+0.40·PET/P)}。 */
    private static double raw(double p, double t) {
        double celsius = 15.0 + 15.0 * t;
        double pet = (0.08 + 0.62 * smooth01((celsius + 6.0) / 36.0))
                * (1.12 - 0.20 * smooth01(p / 0.80));
        double phi = 0.40 * pet / Math.max(0.02, p);
        return 1.0 / (1.0 + phi);
    }

    private static double smooth01(double x) {
        double u = x < 0.0 ? 0.0 : (x > 1.0 ? 1.0 : x);
        return u * u * (3.0 - 2.0 * u);
    }
}
