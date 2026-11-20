package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * <b>构造趋势层</b>——把板块边界变成「整体地势趋势」（用户 2026-11-16 分层架构）。
 *
 * <h3>分层职责（用户裁定）</h3>
 * <pre>
 *   板块地形 = 整体趋势        ← 本类（低频、宽带、只给正负包络）
 *   地形类型 = 局部具体化      ← MorphCatalog/MorphAssembly（山形、台地、丘陵怎么长）
 *   侵蚀     = 细化丰富化      ← 粒子侵蚀（不动）
 * </pre>
 *
 * <p>因此本类<b>不产生山形</b>：沙箱 {@code caseUplift} 的 4000m/46wu 窄峰、肩部、
 * 前弧洼都是「局部地貌」，归类型系统。本类只回答「这一带整体该高还是该低」。</p>
 *
 * <h3>与沙箱的关键差异</h3>
 * <table border="1">
 *   <caption>为什么不是照搬</caption>
 *   <tr><th>项</th><th>沙箱（局部山形）</th><th>本层（整体趋势）</th></tr>
 *   <tr><td>波长</td><td>46~93wu 窄峰</td><td><b>{@value #TREND_WU}wu</b>（≈0.16 板块间距）</td></tr>
 *   <tr><td>幅度</td><td>4000m 窄脊</td><td><b>{@value #CONV_PEAK}e</b>（按边界汇聚强度分配）</td></tr>
 *   <tr><td>形状</td><td>高斯峰 + 肩部 + 前弧洼</td><td>陆陆碰撞卷边；普通汇聚为单调包络</td></tr>
 *   <tr><td>转换带</td><td>有（sign 非 C⁰ 断点）</td><td><b>天然无</b>（走滑 s≈0 ⇒
 *       汇聚/离散两箱都不进，垂向趋势严格为零）</td></tr>
 * </table>
 *
 * <h3>★ 2026-11-20 类型化距离场（三联点修复）</h3>
 * <p>本类不再读 {@code conv}/{@code convRaw}（单一标量在顶点处不适定：一汇一散
 * 平均成 0，特征互相稀释）。改为读 {@code distConv/strengthConv/distDiv/strengthDiv}
 * 四个分箱量，汇聚与离散两分支<b>独立叠加</b>——顶点处两条特征带各自满幅延伸、
 * 在顶点交汇。见 {@link #trend} 内注释。</p>
 *
 * <h3>量纲与 maxY 自适应</h3>
 * <p>输出是 <b>e 单位</b>（{@code 1e = 11000 地质米}，经 {@code HeightCurve} 换算为格）。
 * ⇒ 随 {@code maxY} 自动等比：maxY=320 时 {@value #CONV_PEAK}e ≈ 40 格，
 * maxY=512 时同值 ≈ 70 格。用户设定「支持自定义高度上限」由此天然成立。</p>
 *
 * <h3>铁律遵守</h3>
 * <ul>
 *   <li>{@code dist}/{@code distRaw} <b>只做衰减包络</b>，绝不做噪声坐标（平行带伪影）；</li>
 *   <li>不用 {@code btype}/{@code rate} 等离散量参与合成（配对阶跃）；</li>
 *   <li>{@code stress} 用现有连续投票场，天然 C∞；</li>
 *   <li>本类纯函数、无静态可变状态（生产多 sampler 并发安全）。</li>
 * </ul>
 */
public final class TectonicTrend {

    /** 会聚趋势峰值（e 单位）。maxY=320 ⇒ 40 格；maxY=512 ⇒ 70 格。 */
    public static final double CONV_PEAK = 0.17;
    /**
     * 张裂趋势谷值（e 单位，负）。
     *
     * <p>★ 2026-11-16 标定（用户验收驱动）：初版 −0.06e 把沿海低地（e≈0.045，约 11 格）
     * 压到海平面以下 ⇒ 内陆凭空出现成串湖泊。真实大陆裂谷（东非）确实会成湖，
     * 但只发生在<b>大陆内部</b>、且不该把整片低地灌水。
     * 改为 −0.025e（约 −6 格）并加内陆门控（见 {@link #DIV_INLAND_LO}）。</p>
     */
    public static final double DIV_TROUGH = -0.025;
    /**
     * 张裂的<b>内陆门控</b>（crust01）：张裂趋势只在大陆内部明显，
     * 靠近海岸（crust01 &lt; {@value}）时渐隐。
     *
     * <p>理由：海岸带的低地承接会聚与张裂的过渡，若让张裂在此处全幅生效，
     * 会把 e≈0.05 的沿海低地压成水下 ⇒ 观感上"凭空灌水成湖"。
     * 真实地质上，裂谷成湖集中在大陆内部（东非大裂谷、贝加尔），
     * 海岸带更多是被动陆缘。</p>
     */
    private static final double DIV_INLAND_LO = 0.55;
    private static final double DIV_INLAND_HI = 0.80;
    /**
     * 趋势横向波长（wu）：决定「一条边界影响多宽的地带」。
     *
     * <p>★ 2026-11-19（用户裁定「现在太宽了，改窄带」）：1800 → <b>380</b>。</p>
     *
     * <p>旧值 1800 ≈ 0.75 个板块间距（2400）⇒ 一条边界的影响摊到<b>大半个板块</b>，
     * 红蓝区域成片而不是沿边界走线——用户看图直接判断"与板块碰撞对不上"。
     * 真实造山带（喜马拉雅、安第斯）相对板块尺度是<b>窄带</b>：宽度只有几百公里，
     * 而板块尺度是几千公里。380wu ≈ 板块间距的 16%，与脊带 FOOT=200wu 同量级。</p>
     *
     * <p>⚠ 与 StressField 的教训不冲突：那条教训是「不要用 dist 当噪声坐标」
     * （会产生平行波纹），此处的 dist 只用于<b>幅度衰减</b>（铁律 1 合规）。</p>
     */
    public static final double TREND_WU = 380.0;
    /**
     * 陆壳判别窗（crust01 单位）——张裂趋势从 0 平滑升到满幅的过渡带。
     *
     * <p>★ 2026-11-16 标定：核链海岸梯度陡（1800wu 内从深到陆），窄窗会变阶跃。
     * 取 (−0.20, 0.75) 覆盖浅海→内陆，趋势在整条海岸-陆架-陆坡带上连续爬升
     * （物理上大陆边缘的地势趋势本就连续）。</p>
     */
    private static final double CRUST_LO = -0.20;
    private static final double CRUST_HI = 0.75;
    private final TectonicField tectonic;

    public TectonicTrend(TectonicField tectonic) {
        this.tectonic = tectonic;
    }

    /**
     * 求某点的构造趋势（e 单位）。
     *
     * <p>汇聚贡献在普通汇聚与陆陆碰撞间分配同一高度预算：</p>
     * <pre>
     *   普通汇聚 = CONV_PEAK · envelope(distConv) · (strengthConv − strengthCollision)
     *   陆陆碰撞 = CONV_PEAK · shape(distCollision) · strengthCollision
     *   陆内裂谷 = DIV_TROUGH · shape(distDiv) · strengthDiv · inland
     * </pre>
     * <ul>
     *   <li>{@code distConv/distDiv} = 到最近汇聚/离散边界的距离（分箱距离场）</li>
     *   <li>{@code strengthConv/strengthDiv} = 那条边界的撞击/拉张强度 ∈[0,1]</li>
     *   <li>{@code inland = smoothstep(DIV_INLAND_LO, DIV_INLAND_HI, crust01)}
     *       （张裂只在大陆内部明显）</li>
     * </ul>
     *
     * <p>⚠ 全部连续量：距离场是光滑权重的加权平均、强度是同一权重的加权平均、
     * 剖面 C¹ ⇒ 趋势场无硬跳变。走滑边界（s≈0）两箱都不进 ⇒ 垂向趋势严格为零。</p>
     *
     * @param wx      世界坐标（wu）
     * @param wz      世界坐标（wu）
     * @param crust01 该点的陆壳度 ∈[0,1]（由 {@code ContinentField} 的 c 换算：{@code (c+1)/2}）
     * @return 趋势（e 单位），会聚为正、张裂为负、其余为零
     */
    /**
     * 诊断：趋势的分解分量，供探针分解梯度来源。
     *
     * <p>★ 2026-11-20 随类型化距离场重构更新语义：</p>
     *
     * @return {@code [amp, dir, trend]}：{@code amp} = 普通汇聚包络
     *         {@code envelope(distConv)} ∈[0,1]，{@code dir} = 有符号合成强度
     *         {@code strengthConv − strengthDiv} ∈[−1,1]（+挤压/−拉张），
     *         {@code trend} = 合成值（e 单位）
     */
    public double[] components(double wx, double wz) {
        TectonicField.Sample ts = tectonic.sample(wx, wz);
        double amp = envelope(ts.distConv(), TREND_WU);
        double out = trend(wx, wz, 1.0);
        double dir = ts.strengthConv() - ts.strengthDiv();
        return new double[]{amp, dir, out};
    }

    public double trend(double wx, double wz, double crust01) {
        TectonicField.Sample ts = tectonic.sample(wx, wz);
        return fromFields(ts.distConv(), ts.strengthConv(), ts.distCollision(),
                ts.strengthCollision(), ts.distDiv(), ts.strengthDiv(), crust01);
    }

    static double fromFields(double distConv, double strengthConv,
                             double distCollision, double strengthCollision,
                             double distDiv, double strengthDiv, double crust01) {
        // ★★★ 2026-11-20 修「张裂区里凭空长山」（地图上的红三角）★★★
        //
        //   【症状】红三角点实测：distDiv=4.3wu（正踩张裂边界）、distConv=163wu、
        //   但 strengthConv=0.148 ⇒ 趋势 +0.0112e（正值抬升）。
        //   而 BoundaryPhysics 在同点判 DIVERGENT / convergence=0，两者矛盾。
        //
        //   【根因】strengthConv = numC/sumC 是**比值**：只要有一对远场板块在汇聚
        //   （实测 d=1936/2232wu，sn=+0.151），无论其权重被压到多小，比值恒为 0.151。
        //   远场压制只能降低 w（实测 0.32→0.0003），**改不了比值**。
        //
        //   【正解】用「最近边界类型」做门控——这正是地质语义：
        //     若此地最近的是【张裂】边界（distDiv ≪ distConv），那它就是裂谷带，
        //     不该按汇聚造山处理；反之真汇聚带（distConv ≪ distDiv）不受影响。
        //   门控 = smoothstep：distDiv 比 distConv 近得多 ⇒ →0；反之 →1。
        //   用【比值】而不是差值：远端两条边界都远时差值小、比值才有意义。
        //   ratio = distConv / distDiv：
        //     ratio ≤ 0.25 ⇒ 汇聚近得多（真汇聚带）⇒ 放行（1）
        //     ratio = 1    ⇒ 两条一样近        ⇒ 半权
        //     ratio ≥ 4    ⇒ 汇聚远得多（本地是张裂）⇒ 抑制（0）
        //   ⚠ 方向教训：第一版写成 smoothstep(0.25, 4, ratio) 直接拿 ratio 当输入，
        //     把"汇聚远"判成了放行（红三角 ratio=37.8 → 门控=1，完全没抑制）。
        //     必须用 **1/ratio**（或反向 smoothstep）表达"越近越放行"。
        double convDominance = 1.0;
        if (distDiv < 3.0 * TREND_WU && distConv < 1e5) {
            double ratio = distConv / Math.max(1e-6, distDiv);
            convDominance = 1.0 - smoothstep(0.25, 4.0, ratio);
        }
        double effStrengthConv = strengthConv * convDominance;
        double effStrengthCollision = strengthCollision * convDominance;

        double collision = Math.min(effStrengthConv, effStrengthCollision);
        double ordinary = Math.max(0.0, effStrengthConv - collision)
                * envelope(distConv, TREND_WU);
        collision *= CollisionProfile.shape(distCollision, TREND_WU);

        // 张裂只在大陆内部明显，避免沿海低地被压成水下。
        double inland = smoothstep(DIV_INLAND_LO, DIV_INLAND_HI, crust01);
        double divergence = strengthDiv * CollisionProfile.shape(distDiv, TREND_WU) * inland;
        return CONV_PEAK * (ordinary + collision) + DIV_TROUGH * divergence;
    }

    /** 普通汇聚使用无褶皱包络，CollisionProfile 只属于陆陆碰撞形态。 */
    private static double envelope(double distance, double reach) {
        if (distance <= 0.0) return 1.0;
        if (distance >= reach) return 0.0;
        double t = distance / reach;
        double c = Math.cos(Math.PI * 0.5 * t);
        return c * c;
    }

    /** Hermite smoothstep（本地副本，与项目其余部分同式）。 */
    private static double smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3.0 - 2.0 * t);
    }
}
