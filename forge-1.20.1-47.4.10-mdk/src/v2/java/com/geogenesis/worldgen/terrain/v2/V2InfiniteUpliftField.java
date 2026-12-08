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
 * <p>布局只供两条消费链读取：① 站点软份额（类型放在哪里，见
 * {@code MorphLandField.SiteWeightsFn}）；② 各类型高度上下限（能长多高，见
 * {@code V2TypeHeightRange}）。整体层自 2026-12-06 起不再有构造带高度，
 * 因此本类不再与任何“整体层高度”共用带宽。</p>
 */
public final class V2InfiniteUpliftField {
    /** 布局折算参考强度：只做连续归一，不是地质阈值。 */
    private static final double LAYOUT_CONV_REF = 0.20;
    private static final double LAYOUT_DIV_REF = 0.20;
    /**
     * 站点固定邻域内「满强」的比例（2026-12-05 阶段 4b）。
     *
     * <p>邻域包络 = 半径 {@code flat = SITE_FULL_FRACTION × reach} 以内恒 1，
     * 之后 cos² 收到 reach 处为 0。取 0.6：满强区 ≈ 构造带真实核心，
     * 收尾区负责把「带从格角穿过」的格子也纳入（否则窄带会被格链跳空）。</p>
     */
    private static final double SITE_FULL_FRACTION = 0.60;
    /**
     * 布局软饱和的膝宽（0..1 单位）。0.02 时等价于硬钳；0.05 让内部
     * {@code v∈[0.05,1]} 与恒等差 {@code <0.005}，两端仍为 C∞ 渐近。
     */
    private static final double LAYOUT_KNEE = 0.05;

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

        // ★ 2026-12-06：与基底构造带同源改用 distConvDirect —— 不做弱票上界混合，
        //   760 格包络按真实空间距离展开（原因见 TectonicField.Sample#distConvDirect）。
        double convEnv = beltEnvelope(s.distConvDirect() * horizontalScale, beltReachBlocks);
        double divEnv = beltEnvelope(s.distDivDirect() * horizontalScale, beltReachBlocks);
        if (convEnv <= 0.0 && divEnv <= 0.0) return NONE;

        // ★ 2026-12-09：布局带强度必须用<b>正/负部分</b>，不能用带符号净平均。
        //   净平均在转换边界/三联点附近会随两侧票权此消彼长穿过 0，把造山带
        //   沿零线切成两段（用户圈图：绿色透镜被中性带切断、两段错开）。
        //   正/负部分只统计各自方向的正票，纯边界上与净平均相等（标定不变），
        //   混合点不再互相抵消。
        double convPos = s.convPos();
        double convNeg = s.convNeg();
        // 正/负份额：同一处只归一种构造体制，避免两带叠加成第三种颜色。
        // 纯边界上份额=1（标定不变）；混合点按票权连续分配。
        double mix = convPos + convNeg + 1e-9;
        double posShare = convPos / mix;
        double negShare = convNeg / mix;
        // 汇聚：造山带（orogen）+ 碰撞份额（两侧都是陆）
        double orogenStrength = saturate(convPos / LAYOUT_CONV_REF) * land * convEnv * posShare;
        double collisionShare = saturate(s.strengthCollision() / LAYOUT_CONV_REF) * land * convEnv;
        double orogen = orogenStrength;
        double collision = collisionShare;
        // 拉张：裂谷（只在大陆内部）。★ 2026-12-05：改用拉张距离（distDiv），
        // 否则离汇聚边界超过 reach 的离散边界根本不产生裂谷布局。
        double rift = saturate(convNeg / LAYOUT_DIV_REF) * land * divEnv
                * V2InfiniteCrustField.smooth(0.60, 0.85, crust01) * negShare;
        return new Layout(orogen, collision, rift);
    }

    /**
     * 站点级布局（2026-12-05，阶段 4b）：同 {@link #layoutOf} 的门控与归一，
     * 但距离包络换成「固定邻域」口径（见 {@link #SITE_FULL_FRACTION}）。
     */
    public static Layout siteLayoutOf(TectonicField.Sample s, double crust01,
                                      double horizontalScale, double neighborhoodReachBlocks) {
        if (s == null) return NONE;
        // ★ 站点口径的陆壳门控比整体层更宽（0.30~0.55 而不是 0.45~0.62）：
        //   站点的世界位置是格心，岛国海岸/半岛的格心常落在近海 ⇒ 严格门控会让
        //   「带穿过半岛」整段不触发。海侧类型本来就不走陆地配方（类型由海洋分支给出），
        //   放宽不会把山铺到深海；深海 crust < 0.30 仍然为 0。
        double land = V2InfiniteCrustField.smooth(0.30, 0.55, crust01);
        if (land <= 0.0) return NONE;
        double convEnv = siteEnvelope(s.distConvDirect() * horizontalScale, neighborhoodReachBlocks);
        double divEnv = siteEnvelope(s.distDivDirect() * horizontalScale, neighborhoodReachBlocks);
        if (convEnv <= 0.0 && divEnv <= 0.0) return NONE;

        // ★ 2026-12-09：与整体层同口径 —— 用正/负部分并按份额软分配，
        //   避免净平均在转换边界穿 0 把带切断，也避免两带叠加。
        double mix = s.convPos() + s.convNeg() + 1e-9;
        double orogen = saturate(s.convPos() / LAYOUT_CONV_REF) * land * convEnv * (s.convPos() / mix);
        double collision = saturate(s.strengthCollision() / LAYOUT_CONV_REF) * land * convEnv;
        double rift = saturate(s.convNeg() / LAYOUT_DIV_REF) * land * divEnv
                * V2InfiniteCrustField.smooth(0.60, 0.85, crust01) * (s.convNeg() / mix);
        return new Layout(orogen, collision, rift);
    }

    /**
     * cos² 距离包络：0 → 1（带心）、reach → 0，C¹。
     *
     * <p>⚠ 入参必须是 {@link TectonicField.Sample#distConvDirect()} /
     * {@link TectonicField.Sample#distDivDirect()}（真实空间直算距离），
     * 不能是经弱票上界混合的 {@code distConv}（见 {@code PARAMETERS-V2.md} §5.10）。</p>
     */
    private static double beltEnvelope(double dBlocks, double reachBlocks) {
        return dBlocks >= reachBlocks ? 0.0
                : Math.pow(Math.cos(Math.PI * 0.5 * dBlocks / reachBlocks), 2.0);
    }

    /**
     * 站点固定邻域包络：{@code flat = SITE_FULL_FRACTION×reach} 内恒 1，
     * 其后 cos² 收到 reach 处为 0（两段在 flat 处导数都为 0 ⇒ C¹）。
     */
    private static double siteEnvelope(double dBlocks, double reachBlocks) {
        if (!(reachBlocks > 0.0) || dBlocks >= reachBlocks) return 0.0;
        double flat = SITE_FULL_FRACTION * reachBlocks;
        if (dBlocks <= flat) return 1.0;
        double t = (dBlocks - flat) / (reachBlocks - flat);
        return Math.pow(Math.cos(Math.PI * 0.5 * t), 2.0);
    }

    /**
     * 软 0..1 收束：内部近似恒等、两端 C∞ 渐近到 0/1，<b>永不平台、永不为负</b>。
     *
     * <p>★ 2026-12-07 第六次纠正（用户圈出的残余直线，剖面实证）：
     * 旧实现 {@code 1 − softPos(1 − softPos(v,k),k)} 在 {@code v<0} 时返回<b>负值</b>
     * （如 {@code v=−0.0011} → {@code −0.0026}），而 {@code BaseTerrainProvider.Layout}
     * 的 {@code clamp01} 会把负值硬截成 0 ⇒ 零侧变成恒 0 平台，其边界
     * （{@code convRaw=0} 等值线）上曲率跳变，经类型高度上限放大成可见直线折痕。
     * 换 softplus 差分式：{@code k·(softplus(v/k) − softplus((v−1)/k))}，
     * 值域严格在 (0,1)，内部与 {@code v} 的差 {@code <0.01}，无需再套 {@code min(1,·)}。</p>
     */
    private static double saturate(double v) {
        double k = LAYOUT_KNEE;
        return k * (softPlus(v / k) - softPlus((v - 1.0) / k));
    }

    /** {@code ln(1+e^t)} 的数值稳定实现。 */
    private static double softPlus(double t) {
        if (t > 0.0) return t + Math.log1p(Math.exp(-t));
        return Math.log1p(Math.exp(t));
    }

}
