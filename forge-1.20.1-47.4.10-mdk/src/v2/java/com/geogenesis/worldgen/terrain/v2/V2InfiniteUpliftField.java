package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * 构造<b>布局</b>的纯函数：只回答「哪里是造山带 / 碰撞带 / 裂谷」，<b>不含任何高度</b>。
 *
 * <h2>★ 2026-12-04 设计纠正（用户三次指出）</h2>
 * <p>用户口径：<b>整体地形不做实质起伏地形，只确定地形类型的生成区域在哪里</b>；
 * 所有起伏由地形类型层（Morph）生成。</p>
 *
 * <p>此前本类是一个 4500 米级的完整 uplift 响应表，既抬整体高度、又让 Morph 按同一
 * 布局再切换配方 ⇒ 两层起伏叠加，且按包络切换配方会沿包络等值线出现生硬分界线。
 * 现已彻底移除高度职责，只输出 0..1 的连续布局包络。</p>
 *
 * <p>布局与整体高度的「构造带」共用同一份 {@code TectonicField.Sample} 与同一个
 * 760 格带宽，因此「哪里放山地」与「整体层的轻量区域起伏」位置一致。</p>
 */
public final class V2InfiniteUpliftField {
    /** 布局折算参考强度：只做连续归一，不是地质阈值。 */
    private static final double LAYOUT_CONV_REF = 0.20;
    private static final double LAYOUT_DIV_REF = 0.20;

    private V2InfiniteUpliftField() {
    }

    /** 与 {@code BaseTerrainProvider.Layout} 同形的纯数据（V2 不依赖 morph 包）。 */
    public record Layout(double orogen, double collision, double rift) { }

    /** 中性布局（无构造带）。 */
    public static final Layout NONE = new Layout(0.0, 0.0, 0.0);

    /**
     * 由构造采样算布局包络。
     *
     * @param s             构造场样本（与整体层共用）
     * @param crust01       该点陆壳占比（陆侧才给布局；海侧一律 0）
     * @param horizontalScale wu → 块
     * @param beltReachBlocks 构造带半宽（块），与整体层构造带同值
     */
    public static Layout layoutOf(TectonicField.Sample s, double crust01,
                                  double horizontalScale, double beltReachBlocks) {
        if (s == null) return NONE;
        double land = V2InfiniteCrustField.smooth(0.45, 0.62, crust01);
        if (land <= 0.0) return NONE;   // 海侧：陆地配方布局不参与

        double dBlocks = s.distConv() * horizontalScale;
        double env = dBlocks >= beltReachBlocks ? 0.0
                : Math.pow(Math.cos(Math.PI * 0.5 * dBlocks / beltReachBlocks), 2.0);
        if (env <= 0.0) return NONE;

        double convRaw = s.convRaw();
        // 汇聚：造山带（orogen）+ 碰撞份额（两侧都是陆）
        double orogenStrength = saturate(convRaw / LAYOUT_CONV_REF) * land * env;
        double collisionShare = saturate(s.strengthCollision() / LAYOUT_CONV_REF) * land * env;
        double orogen = Math.min(1.0, orogenStrength);
        double collision = Math.min(1.0, collisionShare);
        // 拉张：裂谷（只在大陆内部，与整体层构造带的门控同口径）
        double rift = saturate(-convRaw / LAYOUT_DIV_REF) * land * env
                * V2InfiniteCrustField.smooth(0.60, 0.85, crust01);
        return new Layout(orogen, collision, Math.min(1.0, rift));
    }

    private static double saturate(double v) {
        if (!(v > 0.0)) return 0.0;
        return v >= 1.0 ? 1.0 : v;
    }
}
