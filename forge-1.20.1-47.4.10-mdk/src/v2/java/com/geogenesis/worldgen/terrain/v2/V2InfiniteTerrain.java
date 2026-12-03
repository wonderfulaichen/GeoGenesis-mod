package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.tectonic.TectonicTrend;

/**
 * The reference's elevation recipe as an endless point function: crust → base elevation → tectonic
 * uplift → ridge roughness → coast detail. No tile precompute, no global pass — any block position
 * can be evaluated on its own.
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
     * Baseline skeleton parameters translated into production units:
     * V2 1300 blocks (650wu at HS=2), half-jitter 0.45, 5×5 search, rotation 0.6,
     * and <b>V2_REFERENCE</b> layout so the accepted plate seeds/motion are reproduced by the
     * single TectonicField implementation. Production's warp stays off; V2's response-domain
     * warp is applied in {@link V2InfiniteUpliftField}.
     */
    private static final TectonicField.Parameters V2_PLATE_PARAMETERS =
            new TectonicField.Parameters(
                    PLATE_SPACING_BLOCKS / DEFAULT_HORIZONTAL_SCALE,
                    0.45,
                    0.0,
                    1_000.0,
                    0.6, 2, TectonicField.LayoutMode.V2_REFERENCE);

    /**
     * 内陆起伏/盆地噪声波长（格）。<b>2026-12-03 审查修正：500 → 与大陆格距联动。</b>
     *
     * <h2>原来的 500 格为什么是错的</h2>
     * <p>参考公式是 {@code fbm3(nG, px * 2.4, py * 2.4, pz * 2.4, 4)}（{@code planet.js.txt:298}），
     * {@code px/py/pz} 是单位球坐标。赤道上 {@code d(px)/d(经度) = 1}，所以
     * <b>一个噪声周期 = 1/2.4 弧度 = 23.9°</b>；参考的 {@code 1° = 500 格}
     * ⇒ 波长约 <b>11,950 格</b>。我们此前按压缩后的 {@code BLOCKS_PER_DEGREE = 11.11}
     * 折算成 500 格，短了 <b>24 倍</b>。</p>
     *
     * <h2>为什么恰好该跟大陆格距联动</h2>
     * <p>V2 的 {@code DEFAULT_CONTINENT_GRID = 11_500} 正是参考的 {@code PANGAEA_GRID} 原值
     * ⇒ V2 实际上工作在参考的<b>绝对尺度</b>上，那个压缩过的度数基不该再用。
     * 11,950 / 11,500 ≈ 1.04 ⇒ 取「波长 = 大陆格距 × 1.04」，
     * 即<b>一块大陆内约有一个起伏周期</b>：大陆中部可以是一片大盆地或一个大隆起，
     * 这正是「克拉通内坳陷 / 地盾隆起」应该有的尺度，也是参考的语义。</p>
     *
     * <h2>修前的后果（V2LayerConsistencyProbe 实测）</h2>
     * <p>波长 500 格、幅值 ±1500 米、而海岸基面只有 40 米 ⇒
     * {@code c>0.62} 的明确陆地中有 <b>1.24%</b> 被算成海面以下，
     * 归因 100% 指向这一项。表现就是用户指出的「海岸碎死了」「陆地内容被破坏」。
     * 波长放大 24 倍后，同样的幅值只会造成<b>大块</b>盆地/隆起，而不是像素级碎斑。</p>
     */
    public static final double INTERIOR_WAVELENGTH_RATIO = 1.04;
    /**
     * 细节噪声波长（格）。⚠ 属<b>局部层</b>职责（地形类型），整体层接入时不该出现 ——
     * 只有诊断用的 {@link #height} 才带它。若接入路径发现它在起作用，说明接错了。
     */
    private static final double DETAIL_WAVELENGTH = 125.0;
    /** 近岸细节波长（格）。同上：局部层职责。 */
    private static final double COAST_DETAIL_WAVELENGTH = 50.0;

    // ===== 陆侧背景起伏（H0，2026-12-03）=====
    // 设计依据见 landBackgroundRelief() 的 javadoc。要点：
    //   ① 这是<b>与地壳值无关</b>的板内长波隆坳（地幔对流动力地形代理），
    //      不能乘地壳门控 —— 否则就退化成"第二套由地壳推出来的起伏"。
    //   ② 波长与大陆格距联动（比例 ≈0.52），换格距时自动保持"一块大陆内几个隆坳"。
    //   ③ 振幅按我们自己的基底量级定（海岸 40 → 内陆 560 米，取跨度约 40%），
    //      不照搬参考项目的方块数 —— wu 是尺度无关单位。
    /** H0 波长 ÷ 大陆格距。wegener 的 λ6000 / PANGAEA_GRID 11500 ≈ 0.52，同一比例。 */
    private static final double LAND_BACKGROUND_WAVELENGTH_RATIO = 0.52;
    /**
     * H0 振幅（米，单侧）。±520 米。
     *
     * <h2>怎么定的（不套现实尺寸，按参考的比例关系）</h2>
     * <p>wegener 的 {@code REGIONAL_AMP=26} 格对 {@code COLL_H=168~214} 格 ⇒ 背景起伏约为
     * 造山幅值的 <b>13%</b>。我们的造山峰值约 4000 米 ⇒ H0 ≈ 4000 × 13% ≈ 520 米。</p>
     *
     * <p>⚠ 此前取 208 米（按「基底跨度 520 米的 40%」算）是错的量纲参照：
     * wegener 的基底几乎是平的（{@code LOWLAND=66 → INLAND=67}，只差 1 格），
     * 所以它的背景起伏是相对基底 26 倍、相对造山 13%；
     * 而我们的基底本身就有 520 米跨度，拿它当分母会把 H0 压成看不见的量。
     * 真正的同级参照是<b>构造抬升</b>，不是基底。</p>
     *
     * <p>实测依据：208 米时 A/B 出图几乎看不出差别（被构造抬升淹没）；
     * 提到 520 米后经分位重映射，内陆会分出明显的高低分区。</p>
     */
    private static final double LAND_BACKGROUND_AMPLITUDE_M = 520.0;
    /** 负向软饱和下限：最多把基面压到「原基面 − 此值」，避免内陆穿零成积水斑。 */
    private static final double LAND_BACKGROUND_FLOOR_M = 66.0;

    private final long worldSeed;
    private final double horizontalScale;
    private final V2InfiniteCrustField crust;
    /** 构造趋势（生产实现，e 单位）。V2 不再自造窄峰 uplift，见构造器注释。 */
    private final TectonicTrend trend;
    private final V2ReferencePlanet.Simplex3 interiorNoise;
    private final V2ReferencePlanet.Simplex3 basinNoise;
    private final V2ReferencePlanet.Simplex3 detailNoise;
    private final V2ReferencePlanet.Simplex3 coastNoise;
    /** 陆侧背景起伏（H0）噪声：与上面所有场独立的种子，见 landBackgroundRelief()。 */
    private final V2ReferencePlanet.Simplex3 backgroundNoise;

    /** Compatibility constructor: unified 2600-block skeleton, production-default motion. */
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
        this.worldSeed = worldSeed;
        this.horizontalScale = horizontalScale;
        crust = new V2InfiniteCrustField(worldSeed, continentGridBlocks,
                tectonic, horizontalScale, driftBlocks, feedbackStrength);
        // ★ 2026-12-03 审查决定：构造抬升改用<b>生产的 {@link TectonicTrend}</b>，
        //   不再用 V2 自己的 {@link V2InfiniteUpliftField}。
        //
        //   依据（V2ScaleAuditProbe 实测）：
        //     V2 uplift      幅值 max 9033 米 / 特征波长 1967 格 / 格距比 0.17 ⇒ 越权造局部地形
        //     TectonicTrend  幅值 CONV_PEAK=0.17e / TREND_WU=380wu(760格) / 格距比 0.21 ⇒ 分布格局级
        //   而且 TectonicTrend 的类注释就是用户 2026-11-16 的分层裁定：
        //   「板块地形 = 整体趋势（低频、宽带、只给正负包络）；地形类型 = 局部具体化」。
        //   V2 uplift 的 4000m 窄峰/肩部/前弧洼正是那份裁定里明确归给类型系统的部分。
        //
        //   另：TectonicTrend 有 V2 uplift 缺的正确语义 —— 张裂门控（避免张裂区长山）、
        //   类型化距离场（三联点不稀释）、以及与地形类型共享高度预算（budget 式）。
        this.trend = new TectonicTrend(tectonic);
        interiorNoise = new V2ReferencePlanet.Simplex3(worldSeed + 17);
        basinNoise = new V2ReferencePlanet.Simplex3(worldSeed + 16);
        detailNoise = new V2ReferencePlanet.Simplex3(worldSeed + 22);
        coastNoise = new V2ReferencePlanet.Simplex3(worldSeed + 23);
        backgroundNoise = new V2ReferencePlanet.Simplex3(worldSeed + 29);
    }

    public V2InfiniteCrustField crustField() {
        return crust;
    }

    /** 当前陆核格距（块）。供采样窗口等下游标定口径与之一致。 */
    public double continentGridBlocks() {
        return crust.continentGridBlocks();
    }

    /**
     * 构造趋势（米）在某点的取值。
     *
     * <p><b>为什么是趋势而不是窄峰</b>（2026-12-03 审查决定）：</p>
     * <p>用户口径是「板块等内容用来确定分布布局等整体内容；局部地形由地形类型决定」。
     * 生产 {@code TectonicTrend} 的类注释就是这条口径的原始裁定 ——
     * 「板块地形 = 整体趋势（低频、宽带、只给正负包络）；地形类型 = 局部具体化；
     * 侵蚀 = 细化丰富化」，并明确「沙箱的 4000m/46wu 窄峰、肩部、前弧洼都是局部地貌，
     * 归类型系统」。V2 自造的 {@code V2InfiniteUpliftField} 正是那种窄峰实现：
     * {@code V2ScaleAuditProbe} 实测幅值 9033 米、特征波长 1967 格、格距比 0.17
     * ⇒ 越权造局部地形，会和地形类型抢同一频段。</p>
     *
     * <p>换成生产趋势后：{@code CONV_PEAK=0.17e}、{@code TREND_WU=380wu(760 格)}、
     * 格距比 ≈0.21 —— 只回答「这一带整体该高还是该低」。
     * 它还自带 V2 缺的两个正确语义：<b>张裂门控</b>（张裂区不按汇聚造山）
     * 与<b>类型化距离场</b>（三联点处汇聚/离散各自满幅延伸、不被稀释）。</p>
     *
     * <h2>单位</h2>
     * <p>趋势输出是 e 单位，本类内部用米。换算用 {@link #METRES_PER_E} ——
     * 它由 {@code V2BaseProvider} 的同一个锚点（{@code 4500 m ↔ 0.92 e}）推导，
     * 两边不可能漂移。峰值 ≈ {@code 0.17e × 4891 ≈ 831 米}，
     * 相对基底（海岸 40 → 内陆 560 米）是「整体抬升一级」的量，不是「再造一条山脊」。</p>
     *
     * @param xBlocks 块坐标
     */
    public double trendMetres(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        double e = trend.trend(xBlocks / horizontalScale, zBlocks / horizontalScale, c);
        return e * METRES_PER_E;
    }

    /**
     * Diagnostic accessor: the land-side background relief (H0) in metres at a block position.
     *
     * <p>Read-only. It recomputes only this term (not the whole height), so a layered preview can
     * show H0 on its own and confirm it is <b>independent of crust</b> — the whole reason the term
     * exists (see {@link #landBackgroundRelief}). Sea positions return 0 because H0 is gated to
     * continental crust; the ocean already has its own long-wave bathymetry.</p>
     */
    public double landBackgroundAt(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        BaseComponents b = baseComponents(c, xBlocks, zBlocks);
        return b.background();
    }

    /** Terrain height in metres at any block position of the endless world. */
    public double height(double xBlocks, double zBlocks) {
        double e = baseHeightMetres(xBlocks, zBlocks);
        // ★ 2026-12-03 审查：山脊纹理（ridged3 @ 286 格）已从整体层移除 ——
        //   它是<b>局部形态</b>，按用户口径归地形类型。这里只在诊断路径上补一层
        //   通用细节噪声，用来近似"局部层装上以后"的观感；
        //   生产接入（baseHeightMetres）<b>不含</b>这一层。
        double detail = fbm3(detailNoise, xBlocks / DETAIL_WAVELENGTH,
                zBlocks / DETAIL_WAVELENGTH, 0.0, 3, 2.0, 0.5);
        double near = Math.exp(-Math.abs(e) / 500.0);
        e += detail * 200.0
                + near * 120.0 * fbm3(coastNoise, xBlocks / COAST_DETAIL_WAVELENGTH,
                zBlocks / COAST_DETAIL_WAVELENGTH, 0.0, 2, 2.0, 0.5);
        return e;
    }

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
        double c = crust.crust(xBlocks, zBlocks);
        // baseElevation 已含海洋长波起伏（审查后合并，避免双重叠加）
        // + 构造趋势（生产 TectonicTrend，e→米）。**不含**山脊纹理与细节噪声 ——
        // 那两项按用户口径属地形类型（局部层），见 V2ScaleAuditProbe 的审查结论。
        return baseElevation(c, xBlocks, zBlocks) + trendMetres(xBlocks, zBlocks);
    }

    /**
     * 高程基面：地壳值 → 海拔（米）。
     *
     * <h2>★ 2026-12-03 只改过渡方式，不改高度带</h2>
     *
     * <p><b>为什么改</b>：旧实现是 4 段<b>硬 if 分支</b>，在 {@code c=0.3/0.45/0.52}
     * 处斜率突变，实测海岸 150 格内落差 4700 米（≈31 的 tan 坡），
     * 视觉上"深蓝直接切绿色"。改为 smoothstep 后海岸自然成为缓坡。</p>
     *
     * <p><b>严格约束：锚点数值沿用改造前的取值</b>（深海 −4500 / 陆架 −160 /
     * 陆地 40~560），只把段之间的<b>连接方式</b>从硬分支换成 smoothstep。
     * 最初误把锚点换成参考项目的另一套数值（−700 / 0），导致大片浅海被压成深海，
     * 陆地占比从 39% 掉到 31% —— 那是不该动的量，已改回。</p>
     *
     * @param c 地壳值（{@code >0.5} 偏陆壳，{@code <0.5} 偏洋壳）
     */
    private double baseElevation(double c, double xBlocks, double zBlocks) {
        BaseComponents b = baseComponents(c, xBlocks, zBlocks);
        return b.total();
    }

    /**
     * 整体层基面的<b>分项</b>（2026-12-03 审查用）。
     *
     * <p>为什么要把各项拆开：用户口径是「<b>局部地形由地形类型负责，板块等只定分布格局</b>」。
     * 要检查整体层有没有越权去造"局部地形"，就必须能单独看到每一项的<b>尺度与幅值</b> ——
     * 尤其是「波长只有几百格、振幅却上千米」的项：那一定会在海岸附近反复穿零，
     * 把海岸线打成碎渣。{@code V2LayerConsistencyProbe} 直接用本记录做归因。</p>
     */
    public record BaseComponents(double ramp, double interior, double basin,
                                 double background) {
        public double total() {
            return ramp + interior + basin + background;
        }
    }

    /**
     * 整体层基面的各项分量（公开给审查探针用；地形本身仍走 {@link #baseHeightMetres}）。
     *
     * @param c 地壳值
     */
    public BaseComponents baseComponents(double c, double xBlocks, double zBlocks) {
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
        double ramp = abyss
                + (shelf - abyss) * smooth(0.30, 0.40, c)   // 陆坡（陡且窄）
                + (coast - shelf) * smooth(0.40, 0.58, c)   // 陆架（宽）
                + (inland - coast) * smooth(0.58, 1.00, c); // 内陆

        double interior = 0.0;
        double basin = 0.0;
        if (c > 0.5) {
            double land = smooth(0.5, 0.65, c);
            // ★ 2026-12-03 审查修正：波长 500 → 大陆格距 × 1.04（≈11,960 格）。
            //   500 格是参考的 2.4 rad⁻¹ 周期被误乘了压缩度数基（短了 24 倍），
            //   导致 ±1500 米的起伏在 40 米高的海岸基面上反复穿零 —— 海岸碎、陆地穿孔。
            //   详见 INTERIOR_WAVELENGTH_RATIO 的 javadoc。
            double interiorWavelength = continentGridBlocks() * INTERIOR_WAVELENGTH_RATIO;
            interior = 1500.0 * land * smooth(0.22, 0.42,
                    fbm3(interiorNoise, xBlocks / interiorWavelength,
                            zBlocks / interiorWavelength, 0.0, 4, 2.0, 0.5));
            // 盆地项同一场族，用同一波长（参考里是 px*2.8，与本项同量级）。
            double basinWavelength = continentGridBlocks() * INTERIOR_WAVELENGTH_RATIO;
            basin = -300.0 * land * smooth(0.25, 0.5,
                    -fbm3(basinNoise, xBlocks / basinWavelength,
                            zBlocks / basinWavelength, 0.0, 3, 2.0, 0.5));
        }
        double background = landBackgroundRelief(c, xBlocks, zBlocks, ramp + interior + basin);
        return new BaseComponents(ramp, interior, basin, background);
    }

    /**
     * ★ 2026-12-03：<b>陆侧背景起伏（H0）</b> —— 与地壳值无关的板内长波隆坳。
     *
     * <h2>为什么要独立一层</h2>
     * <p>上面 {@code interiorNoise}/{@code basinNoise} 两项虽然也是起伏，但它们都乘了
     * {@code land = smooth(0.5,0.65,c)} 这道<b>地壳门控</b> —— 也就是说起伏的强弱由
     * 地壳值决定。这在地质上说不通：地球上的地幔对流动力地形（非洲超级隆起、
     * 刚果/巴黎盆地型克拉通内坳陷）与板块、地壳厚薄<b>没有因果关系</b>，
     * 不能由地壳值推出来。</p>
     *
     * <p>这条不是我自己编的：wegener 在 {@code MacroTerrain.java:430-460} 的
     * {@code intraplate()} 里专门论证过同一件事 ——「0125 登记为动力地形代理（③ 未模拟过程）
     * ……本模型都没有模拟，不能由 U/L/板界推出……不并入 λ11000 场 cv：
     * 再让它定高低会把三者绑成同一张图」。worldgen-master 也在
     * {@code elevation.rs:141-147} 给陆侧加了独立的 {@code base_noise * 500}。
     * planet-simulation 没有这一层（它的基底完全由 crust 分段决定），
     * 这正是它在这一点上不如前两者之处。</p>
     *
     * <h2>尺度怎么定（不照抄参考数值）</h2>
     * <ul>
     *   <li><b>波长</b>：取 {@code continentGridBlocks × 0.52} —— 与大陆格距成比例，
     *       保证「一块大陆内部有几个隆起/坳陷」，而不是整块大陆同升同降。
     *       wegener 的 λ6000 / PANGAEA_GRID 11500 也是 ≈0.52 这个比例，
     *       但我这里写成<b>与格距联动</b>，换格距时比例自动保持。</li>
     *   <li><b>振幅</b>：{@value #LAND_BACKGROUND_AMPLITUDE_M} 米。参考项目的方块数不可直接搬
     *       （wu 是尺度无关单位，纵向由应用层投影），所以按「占我们陆地基底量级的比例」定：
     *       我们的海岸→内陆基底是 40→560 米，取这个跨度的约 40% 作长波幅度，
     *       玩家能看出「这片高原比那片低」，又不至于盖过构造造山。</li>
     * </ul>
     *
     * <h2>为什么要软饱和负向</h2>
     * <p>若负向不设限，长波坳陷会把内陆压到海平面以下，形成大片「内陆积水斑」
     * —— 那不是湖，是高度场穿零的伪影。这里把负向按指数软饱和到
     * 「当前基面 − {@value #LAND_BACKGROUND_FLOOR_M} 米」，零点两侧斜率都为 1（C1 连续）。
     * wegener 在 {@code intraplate()} 里用同样的手法处理同一个问题。</p>
     *
     * @param c 地壳值；只有偏陆壳（{@code c > 0.55}）才参与，避免扰动海岸线
     * @param baseE 未加本项时的基面高度（米），供负向软饱和取参考
     */
    private double landBackgroundRelief(double c, double xBlocks, double zBlocks, double baseE) {
        // 海岸带不参与：与 wegener 的 smoothstep(0.55, 0.80, c) 同一思路，
        // 让 H0 只在陆壳内部起作用，海岸线仍由最终高度过零决定（ADR-001）。
        double gate = smooth(0.55, 0.80, c);
        if (gate <= 0.0) return 0.0;
        double wavelength = continentGridBlocks() * LAND_BACKGROUND_WAVELENGTH_RATIO;
        double raw = fbm3(backgroundNoise, xBlocks / wavelength, zBlocks / wavelength,
                0.0, 3, 2.0, 0.5);
        double relief = LAND_BACKGROUND_AMPLITUDE_M * raw;
        if (relief < 0.0) {
            // 负向软饱和：越接近下限越压不动，零点两侧斜率都为 1 ⇒ C1 连续。
            double floor = Math.max(0.5, baseE - LAND_BACKGROUND_FLOOR_M);
            relief = -floor * (1.0 - Math.exp(relief / floor));
        }
        return gate * relief;
    }

    private static double fbm3(V2ReferencePlanet.Simplex3 noise, double x, double y, double z,
                               int octaves, double lacunarity, double persistence) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise.noise(x * frequency, y * frequency, z * frequency);
            norm += amplitude;
            amplitude *= persistence;
            frequency *= lacunarity;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }
}
