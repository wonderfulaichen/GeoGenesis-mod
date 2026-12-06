package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * The reference's elevation recipe as an endless point function: crust → base elevation →
 * tectonic uplift（完整响应表，见 {@link V2InfiniteUpliftField}）. No tile precompute, no global
 * pass — any block position can be evaluated on its own. 局部细节（detail/coast 噪声）已于
 * 2026-12-03 移除：生产接入只取整体层，山的形体由 Morph 地形类型塑造。
 *
 * <p>Sea level is fixed at 0 metres (the crust field is already calibrated), so land fraction
 * varies a little per continent instead of being pinned by a global quantile. Erosion, speck
 * removal, enclosed-sea filling and coastal landforms are whole-field passes and are therefore
 * deferred to the caller's tile-scale pipeline, matching how the existing world generator already
 * handles erosion.</p>
 *
 * <p>Plate geometry comes from a caller-supplied production {@link TectonicField}; this class no
 * longer constructs its own plate field. The V2 crust field remains the redesign candidate for
 * continent distribution/crust properties.</p>
 */
public final class V2InfiniteTerrain {
    /** 2026-12-02 用户确认的统一步长：3600 格（HS=2 ⇒ 1800wu）。 */
    public static final double PLATE_SPACING_BLOCKS = 3_600.0;
    private static final double DEFAULT_HORIZONTAL_SCALE = 2.0;
    /**
     * e → 米 的换算。
     *
     * <p>必须与 {@code V2BaseProvider} 的锚点同源：那边是 {@code 4500 m → 0.92 e}，
     * 所以 {@code 1 e = 4500 / 0.92 ≈ 4891 米}。写在这里而不是各算各的，
     * 是为了让「趋势的 e 单位」与「V2 内部的米制高度」不可能漂移。</p>
     */
    public static final double METRES_PER_E = 4_500.0 / 0.92;
    /**
     * Baseline skeleton parameters — <b>单一事实来源</b>是 main 里的
     * {@link TectonicField.Parameters#V2_REFERENCE}（3600 格 = 1800wu@HS2，
     * 半幅 jitter 0.45，无域扭曲，rotation 0.6，搜索半径 2，V2_REFERENCE 布局），
     * 与生产 v2 模式的共享骨架同一常量。此前本类手抄这组字面量，
     * 生产参数一旦调整，探针/兼容构造就会与实机漂移（2026-12-04 审查教训）。
     */
    private static final TectonicField.Parameters V2_PLATE_PARAMETERS =
            TectonicField.Parameters.V2_REFERENCE;

    // ===== 构造带：只表达「分布布局」，不做实质起伏（2026-12-04 设计纠正）=====
    //
    //   用户口径：整体地形不做实质起伏地形，只确定「地形类型生成区域在哪里」；
    //   实际起伏全部由地形类型层（Morph）生成。
    //
    //   ★ 2026-12-04 第二次纠正（用户："这地形效果不对，感觉你理解错了"）：
    //     我曾把它换成 4500 米级的完整 uplift 响应表，结果整体层与 Morph 各造一次山，
    //     既叠加起伏、又逼出 0.75e 的基底把 Morph 余量压到 0.20 —— 地形类型被压坏，
    //     且按包络切换配方会沿包络等值线出「生硬分界线」。
    //     已恢复为<b>轻量构造带</b>（与开始做板块地形那一版一致）：
    //     造山 +0.17e / 裂谷 −0.025e，只在边界 760 格内成带，板内为 0，
    //     最强约 ±830 米，属「区域起伏」量级，山形细节全部留给 Morph。
    //
    //   宽度教训（保留防重蹈）：不要自设 cos²(dist/reach) 距离窗 ——
    //   距离场等值线忠实复制 Voronoi 直线几何，会画出直边矩形条（实测）。
    //   这里只在 760 格内起「带」的作用，是用户已认可的那一版尺度。

    /** 造山带半宽（格）：到最近汇聚边界距离超过它，构造带归零。 */
    private static final double BELT_REACH_BLOCKS = 760.0;

    /** 造山带峰值（e）：与生产 {@code TectonicTrend.CONV_PEAK} 同值。 */
    private static final double BELT_CONV_PEAK_E = 0.17;
    /** 裂谷沉降谷值（e，负）：与生产 {@code TectonicTrend.DIV_TROUGH} 同值。 */
    private static final double BELT_DIV_TROUGH_E = -0.025;
    /** 汇聚/拉张渐入门限（连续，无跳变）。 */
    private static final double BELT_CONV_GATE_LO = 0.02;
    private static final double BELT_CONV_GATE_HI = 0.20;
    /** 裂谷只在大陆内部生效（沿海低地不被压成水下）。 */
    private static final double BELT_RIFT_INLAND_LO = 0.60;
    private static final double BELT_RIFT_INLAND_HI = 0.85;

    private final V2InfiniteCrustField crust;
    private final TectonicField tectonic;
    private final double horizontalScale;

    /**
     * 构造带高度（米）：轻量区域起伏，<b>不是</b>山脉本体。
     *
     * <p>只用于给地形类型层一个连续的「区域起伏」参考与布局语义；
     * 山脊、坡面、谷地等形态由 Morph 配方生成。</p>
     *
     * <p>★ 2026-12-05：<b>裂谷改用拉张距离</b>（{@code distDiv}）。此前裂谷与造山
     * 共用「到最近汇聚边界的距离」⇒ 离汇聚边界超过 760 格时包络恒为 0，
     * 离散边界旁的裂谷在图上根本不成带（只在三联点附近偶然可见）。</p>
     */
    private double beltMetres(double c, double xBlocks, double zBlocks) {
        TectonicField.Sample s = tectonic.sample(
                xBlocks / horizontalScale, zBlocks / horizontalScale);
        // ★ 2026-12-06 修「山麓外缘集中坡折」：包络距离改用 distConvDirect。
        //   旧版读 distConv（弱票区向 2000wu 混合），实测真实到边界距离 402→517 格时，
        //   distConv 从 371 冲到 805 格 ⇒ 760 格名义包络实际在真实 ~510 格就归零，
        //   最后 15% 幅值压进 ~24 格（北侧断面）。改用同一组权重、不做上界混合的
        //   直算平均后，包络重新按真实空间距离展开；带心幅值/门控不变。
        double convEnv = beltEnvelope(s.distConvDirect() * horizontalScale);
        double divEnv = beltEnvelope(s.distDivDirect() * horizontalScale);
        double orogeny = smooth(BELT_CONV_GATE_LO, BELT_CONV_GATE_HI, s.convRaw());
        double rifting = smooth(BELT_CONV_GATE_LO, BELT_CONV_GATE_HI, -s.convRaw())
                * smooth(BELT_RIFT_INLAND_LO, BELT_RIFT_INLAND_HI, c);
        return (BELT_CONV_PEAK_E * orogeny * convEnv + BELT_DIV_TROUGH_E * rifting * divEnv)
                * METRES_PER_E;
    }

    /**
     * 构造带距离包络（cos² 半宽 = {@link #BELT_REACH_BLOCKS}）。
     *
     * <p>⚠ 入参必须是 {@link TectonicField.Sample#distConvDirect()}（真实空间直算距离），
     * 不能是 {@code distConv}：后者在弱票区向 2000wu 混合，会把 760 格包络压窄
     * （2026-12-06 山麓外缘集中坡折的根因，见 {@code PARAMETERS-V2.md} §5.10）。</p>
     */
    private static double beltEnvelope(double dBlocks) {
        return dBlocks >= BELT_REACH_BLOCKS ? 0.0
                : Math.pow(Math.cos(Math.PI * 0.5 * dBlocks / BELT_REACH_BLOCKS), 2.0);
    }

    /** 使用 V2 默认板块布局和坐标比例。 */
    public V2InfiniteTerrain(long worldSeed) {
        this(worldSeed, new TectonicField(worldSeed,
                com.geogenesis.worldgen.terrain.TerrainParams.defaults(), V2_PLATE_PARAMETERS),
                DEFAULT_HORIZONTAL_SCALE);
    }

    /** Unified-skeleton constructor: caller supplies the production plate field and unit scale. */
    public V2InfiniteTerrain(long worldSeed, TectonicField tectonic, double horizontalScale) {
        this(worldSeed, tectonic, horizontalScale, V2InfiniteCrustField.DEFAULT_CONTINENT_GRID);
    }

    /**
     * @param continentGridBlocks 陆核格距（块）：一格 ≈ 一块大陆。默认 11500（wegener 取值）。
     */
    public V2InfiniteTerrain(long worldSeed, TectonicField tectonic, double horizontalScale,
                             double continentGridBlocks) {
        this(worldSeed, tectonic, horizontalScale, continentGridBlocks,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
    }

    /**
     * @param driftBlocks 古陆场按板块速度漂移的量（格/单位速度）。0 = 关闭漂移。
     */
    public V2InfiniteTerrain(long worldSeed, TectonicField tectonic, double horizontalScale,
                             double continentGridBlocks, double driftBlocks) {
        this(worldSeed, tectonic, horizontalScale, continentGridBlocks, driftBlocks, 1.0);
    }

    /**
     * @param feedbackStrength 构造反馈倍率；0 = 关闭（仅漂移）。
     */
    public V2InfiniteTerrain(long worldSeed, TectonicField tectonic, double horizontalScale,
                             double continentGridBlocks, double driftBlocks, double feedbackStrength) {
        crust = new V2InfiniteCrustField(worldSeed, continentGridBlocks,
                tectonic, horizontalScale, driftBlocks, feedbackStrength);
        this.tectonic = tectonic;
        this.horizontalScale = horizontalScale;
    }

    public V2InfiniteCrustField crustField() {
        return crust;
    }

    /** 当前陆核格距（块）。供采样窗口等下游标定口径与之一致。 */
    public double continentGridBlocks() {
        return crust.continentGridBlocks();
    }

    /**
     * ★ 2026-12-03：<b>一次采样拿到整体层全部量</b>（性能 + 同源）。
     *
     * <p>为什么需要：生产接入要同时用「米制高度」与「陆壳占比」，而两者都要
     * {@code crust()}。此前分两次调用 ⇒ 同一个点要跑 <b>3 次</b>连续地壳场
     * （{@code baseComponents} 一次、{@code continental01} 一次），
     * 实测预览采样成本是生产的 2.2 倍。这里把地壳值算一次、往下传，
     * 三项都复用同一份，成本降到 1 次。</p>
     *
     * <p>返回的 {@code metres} 与 {@code crust} <b>必然同源</b> —— 它们由同一个
     * {@code c} 派生，正是三个参考项目的一致做法。</p>
     */
    public record Sample(double metres, double crust) { }

    /**
     * 单次采样的完整整体层结果：基底高度 + 陆壳占比 + 类型布局。
     *
     * <p>三者由同一次 {@code crust()} 与构造场派生，Morph 用 layout 决定
     * 「哪里放山地/高原/低地」，不需要再算第二遍构造场。</p>
     *
     * @param metres     整体层高度（米）：基面 + 轻量构造带（含海侧弧脊）
     * @param crust      陆壳占比
     * @param layout     连续构造布局（0..1）
     * @param rampMetres <b>不含构造带</b>的基面高度（米）——局部起伏预算用它，
     *                   否则带越高、Morph 可用余量越小（两层互相挤压的老问题）
     */
    public record LayoutSample(double metres, double crust, V2InfiniteUpliftField.Layout layout,
                               double rampMetres) { }

    /** 整体层单次采样（含类型布局）。 */
    public LayoutSample sampleLayout(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        double ramp = ramp(c);
        double metres = ramp + beltMetres(c, xBlocks, zBlocks);
        return new LayoutSample(metres, c, tectonicLayout(c, xBlocks, zBlocks), ramp);
    }

    /**
     * 构造布局（0..1，非负）：只表达「哪里是造山带 / 碰撞带 / 裂谷」。
     *
     * <p>与高度同源（同一个 {@code TectonicField.Sample}），但<b>不参与高度</b> ——
     * 按用户口径，整体层只确定类型生成区域，起伏由地形类型负责。</p>
     */
    public V2InfiniteUpliftField.Layout tectonicLayout(double c, double xBlocks, double zBlocks) {
        return V2InfiniteUpliftField.layoutOf(
                tectonic.sample(xBlocks / horizontalScale, zBlocks / horizontalScale),
                c, horizontalScale, BELT_REACH_BLOCKS);
    }

    /**
     * 站点级类型布局（2026-12-05，阶段 4b）：
     * 与 {@link #tectonicLayout} 同一套构造采样与门控，但用<b>更宽的固定邻域</b>
     * （{@code neighborhoodReachBlocks}，通常取区域尺度的一部分）。
     *
     * <p>为什么：构造带的真实半宽只有 760 格，比 Morph 的 Voronoi 格（1200 wu = 2400 块）窄得多
     * ⇒ 只按格心判「带内/带外」会让带从格角穿过而不触发任何类型改变。
     * 用一个「格心到边界距离 ≤ 固定邻域」的口径，保证窄带被连续的格链覆盖。
     * 距离仍由连续场给出（同一次 {@code TectonicField.sample}），无阈值硬切换。</p>
     */
    public V2InfiniteUpliftField.Layout siteLayout(double c, double xBlocks, double zBlocks,
                                                   double neighborhoodReachBlocks) {
        return V2InfiniteUpliftField.siteLayoutOf(
                tectonic.sample(xBlocks / horizontalScale, zBlocks / horizontalScale),
                c, horizontalScale, neighborhoodReachBlocks);
    }

    /** 便捷重载：自己采样地壳值（站点级调用，每站点一次，成本可忽略）。 */
    public V2InfiniteUpliftField.Layout siteLayout(double xBlocks, double zBlocks,
                                                   double neighborhoodReachBlocks) {
        return siteLayout(crust.crust(xBlocks, zBlocks), xBlocks, zBlocks, neighborhoodReachBlocks);
    }

    /**
     * 类型偏置布局（2026-12-06）：与 {@link #tectonicLayout} 同一套构造采样与门控、
     * 同一个 {@link #BELT_REACH_BLOCKS} 包络。
     *
     * <p>用户口径「继承旧版多地形类型平滑衔接」：旧版的会聚带→山地走
     * {@code MorphLandField.biasByTrend}，只在<b>权重</b>层做连续质量迁移。
     * 本方法给它提供与整体层构造带同位置的 0..1 布局。</p>
     *
     * <p>陆壳门控传 1.0（此处只给陆侧权重偏置用，海侧由采样链的 morphGate 压掉），
     * 避免在偏置回调里再算一次地壳场。</p>
     */
    public V2InfiniteUpliftField.Layout biasLayout(double xBlocks, double zBlocks) {
        return V2InfiniteUpliftField.layoutOf(
                tectonic.sample(xBlocks / horizontalScale, zBlocks / horizontalScale),
                1.0, horizontalScale, BELT_REACH_BLOCKS);
    }

    public Sample sample(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        double base = baseComponents(c, xBlocks, zBlocks).total();
        return new Sample(base, c);
    }


    /*
     * ★ 2026-12-03 审查：<b>height() 已删除</b>。
     *
     * 它原先 = baseHeightMetres + detail/coast 细节噪声，是一条与生产不一致的
     * <b>平行路径</b>：生产接入用 baseHeightMetres（局部细节交给 Morph 地形类型），
     * 而它额外叠了一层 125/50 格噪声，既重复了局部层职责，又让"看图"与实机不符。
     * 随着 tile 后处理链归档，它已无活使用者，故整段移除
     * （连带 detailNoise / coastNoise / DETAIL_WAVELENGTH / COAST_DETAIL_WAVELENGTH）。
     *
     * 需要看"整体层 + 局部层"合起来的实机效果时，走生产路径：
     * {@code gradlew runWorldOverviewProbe -Dgeogenesis.baseProvider=v2}
     * （它调的是 {@code MorphTerrainSampler.sampleE}，与 chunk 采样同一入口）。
     */

    /*
     * ★ 2026-12-03 审查：V2 不再自造海洋起伏（原 oceanBathymetry 已移除）。
     *
     * <h2>移除理由</h2>
     * <ol>
     *   <li><b>越权</b>：{@code V2ScaleAuditProbe} 实测特征波长 1500 格、格距比 0.13
     *       ⇒ 属局部地形尺度，按用户口径不该由整体层提供。</li>
     *   <li><b>重复实现</b>：生产链在 {@code MorphTerrainSampler.terrainSample} 里
     *       始终调用 {@code CrustField.oceanLocalDelta}（岛链/海沟/深海丘陵）与
     *       {@code OceanFeatures}（海山/洋中脊/弧沟），两层叠上去就是两套海底纹理打架。</li>
     *   <li>基底本身已提供「这片海比那片海深」的格局：{@code baseElevation} 的
     *       坡度由地壳值决定，而地壳值在<b>大陆格距</b>尺度上变化 ⇒ 洋盆深浅差异天然存在。</li>
     * </ol>
     *
     * <p>2026-12-03 同批修正：{@code oceanLocalDelta} 的门控此前读<b>生产</b>的
     * {@code properties.continental01()}，与 V2 的大陆位置不同源 ⇒ 岛链/海沟会被铺到
     * V2 的陆地上。现在改为传入与 {@code eBase} 同源的 {@code landWeight}。</p>
     */

    /**
     * ★ 2026-12-03：<b>整体层高度</b>（米，0 = 海平面），不含局部细节噪声。
     *
     * <p>与 {@link #height} 的区别：这里只给「基底 + 构造抬升」，
     * <b>不加</b> detail/coast 噪声。用途是供生产链的
     * {@code BaseTerrainProvider} 接入 —— 局部细节在那个体系里由
     * {@code MorphLandField}（地形类型）负责，不该被整体层重复提供。</p>
     *
     * @return 米制高度；正值陆地、负值海洋、0 为海岸线
     */
    public double baseHeightMetres(double xBlocks, double zBlocks) {
        return sample(xBlocks, zBlocks).metres();
    }

    /**
     * 整体层基面的<b>分项</b>（2026-12-03 审查用）。
     *
     * <p>为什么要把各项拆开：用户口径是「<b>局部地形由地形类型负责，板块等只定分布格局</b>」。
     * 要检查整体层有没有越权去造"局部地形"，就必须能单独看到每一项的<b>尺度与幅值</b> ——
     * 尤其是「波长只有几百格、振幅却上千米」的项：那一定会在海岸附近反复穿零，
     * 把海岸线打成碎渣。{@code V2LayerConsistencyProbe} 直接用本记录做归因。</p>
     */
    public record BaseComponents(double ramp, double belt) {
        public double total() {
            return ramp + belt;
        }
    }

    /**
     * 整体层基面的各项分量（公开给审查探针用；地形本身仍走 {@link #baseHeightMetres}）。
     *
     * <h2>★ 锚点约束（2026-12-03）</h2>
     * <p>锚点数值（深海 −4500 / 陆架 −160 / 陆地 40 / 内陆 560）是<b>不许动的量</b>：
     * 最初误把锚点换成参考项目的另一套数值（−700 / 0），大片浅海被压成深海，
     * 陆地占比从 39% 掉到 31%。改动的只是<b>段与段之间的连接方式</b> ——
     * 从旧实现的 4 段硬 if 分支改成 smoothstep（旧实现斜率在 c=0.3/0.45/0.52 处突变，
     * 实测海岸 150 格内落差 4700 米，视觉上"深蓝直接切绿色"）。</p>
     *
     * @param c 地壳值
     */
    public BaseComponents baseComponents(double c, double xBlocks, double zBlocks) {
        return new BaseComponents(ramp(c), beltMetres(c, xBlocks, zBlocks));
    }

    /**
     * 基面分段（与构造无关的部分）。
     *
     * <p>锚点：深海 −4500 / 陆架 −160 / 海岸 40 / 内陆 560 米。
     * 抽出来是为了让 {@link #sampleLayout} 与 {@link #baseComponents} 共用同一份，
     * 避免出现第二套锚点。</p>
     */
    private static double ramp(double c) {
        // 锚点与原实现一致（深海 −4500 / 陆架 −160 / 陆地 40 / 内陆 560）
        final double abyss = -4500.0;   // 深海
        final double shelf = -160.0;    // 陆架/浅海
        final double coast = 40.0;      // 海岸以上陆地起点
        final double inland = 560.0;    // 内陆
        // ★ 2026-12-03 阶段 2（第二次修）：
        //   第一次把陆架拓宽到 0.42~0.55 后，浅海只从 5.4% 升到 7.7%，仍远低于参考的 30~45%。
        //   根因：abyss(−4500) → shelf(−160) 是 4340 米落差，而 shelf → coast 只有 200 米
        //   ⇒ 海域绝大部分落在"深海"，浅水带自然很窄。
        //   修：把陆坡段压到 c ∈ [0.30, 0.40]（深海区收窄），陆架占 [0.40, 0.55]，
        //   让"−300m 以内的浅水"覆盖更宽的 c 区间。
        return abyss
                + (shelf - abyss) * smooth(0.30, 0.40, c)   // 陆坡（陡且窄）
                + (coast - shelf) * smooth(0.40, 0.58, c)   // 陆架（宽）
                + (inland - coast) * smooth(0.58, 1.00, c); // 内陆
    }


    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }
}
