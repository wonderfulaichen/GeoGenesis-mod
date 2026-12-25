package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainScale;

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
    public static final double METRES_PER_E = 4_500.0 / TerrainScale.V2_LAND_PEAK_E;
    /**
     * Baseline skeleton parameters — <b>单一事实来源</b>是 main 里的
     * {@link TectonicField.Parameters#V2_REFERENCE}（3600 格 = 1800wu@HS2，
     * 半幅 jitter 0.45，无域扭曲，rotation 0.6，搜索半径 2，V2_REFERENCE 布局），
     * 与生产 v2 模式的共享骨架同一常量。此前本类手抄这组字面量，
     * 生产参数一旦调整，探针/兼容构造就会与实机漂移（2026-12-04 审查教训）。
     */
    private static final TectonicField.Parameters V2_PLATE_PARAMETERS =
            TectonicField.Parameters.v2ReferenceParameters();

    // ===== 构造带：只表达「分布布局」，不做实质起伏（2026-12-04 设计纠正）=====
    //
    //   用户口径：整体地形不做实质起伏地形，只确定「地形类型生成区域在哪里」；
    //   实际起伏全部由地形类型层（Morph）生成。
    //
    //   ★ 2026-12-06 第五次纠正（用户："像被钳制了一样，应该软钳制"）：
    //     基底 +0.17e 的「轻量构造带」已移除——同窗 A/B 证明它就是那条沿构造等值线、
    //     均匀抬升的楔形带的骨架（关掉后 A 段只剩 79.3→84.9）。
    //     现在构造只通过两路起作用：站点软份额（类型放哪里，见 V2SiteTypeSelector）
    //     与各类型高度上下限（能长多高，见 V2TypeHeightRange）。本类不再产出高度。
    //
    //   宽度教训（保留防重蹈）：不要自设 cos²(dist/reach) 距离窗 ——
    //   距离场等值线忠实复制 Voronoi 直线几何，会画出直边矩形条（实测）。
    //   现在 760 格只用于布局包络（供上面两路读取），不直接进高度。

    /** 造山带半宽（格）：到最近汇聚边界距离超过它，构造布局归零。 */
    private static final double BELT_REACH_BLOCKS = 760.0;

    /*
     * ★ 2026-12-06 第五次纠正：<b>整体层不再加构造带高度</b>。
     *
     * 2026-12-03（811518a0）已经证明：在整体层强行造山，无论用 TectonicTrend 还是
     * convRaw + 距离包络，都会留下直边楔形/Voronoi 伪影。第五次圈图再次确认：
     * 基底 +0.17e 的“轻量构造带”就是那条像被钳制的长带的骨架（关掉它后同断面
     * 只剩 79.3→84.9）。现在构造只通过两条路起作用：
     *   ① 站点软份额（类型放哪里）—— MorphLandField.SiteWeightsFn；
     *   ② 各类型高度上下限（能长多高）—— V2TypeHeightRange。
     * 本类只保留 {@link #tectonicLayout} 的 0..1 布局（供上面两者读取），不再产出高度。
     */

    private final V2InfiniteCrustField crust;
    private final TectonicField tectonic;
    private final double horizontalScale;
    /** 陆架/浅滩起伏噪声（游戏性：陆基不要一块平板）。 */
    private final V2ReferencePlanet.Simplex3 shelfReliefNoise;
    /** 自由海岸：多尺度独立起伏（wavelength 以 wu 定义）+ 两级域扭曲。 */
    private final V2ReferencePlanet.Simplex3 freeReliefNoise;
    private final V2ReferencePlanet.Simplex3 freeWarpX;
    private final V2ReferencePlanet.Simplex3 freeWarpZ;

    /**
     * A/B（默认关，{@code -Dgeogenesis.freeCoast=true} 打开）：<b>自由海岸高度</b>。
     *
     * <p>背景（2026-12-23 用户裁定）：海岸线不应是任何大陆参数/固定剖面的等值线；
     * 现实海岸线就是海平面灌水线与地形高度场的交点。打开后：
     * ① 旁路 {@code ramp(c)} 的固定 abyss/shelf/coast/inland 锚点；
     * ② 旁路 {@code bankFloor/shelfRelief} 的人造浅滩地板；
     * ③ 用连续单调高度场（c 只作低频分布）＋独立多尺度起伏，让 0m 穿越自然发生。
     * <b>默认开</b>（2026-12-23 用户批准切默认）；{@code -Dgeogenesis.freeCoast=false}
     * 保留旧固定海岸臂用于 A/B/回滚。</p>
     */
    public static final boolean FREE_COAST =
            !"false".equals(System.getProperty("geogenesis.freeCoast"));

    /**
     * 站点类型布局是否使用与高度/地壳同源的 V2 扭曲板界（{@code sampleWarpedTectonics}）。
     * <b>默认开</b>（2026-12-25，修正类型站点与真实高度边界错位）；
     * {@code -Dgeogenesis.v2SiteLayoutWarped=false} 保留未扭曲采样 A/B 臂。
     */
    public static final boolean SITE_LAYOUT_WARPED =
            !"false".equals(System.getProperty("geogenesis.v2SiteLayoutWarped"));

    /** 使用 V2 默认板块布局和坐标比例。 */
    public V2InfiniteTerrain(long worldSeed) {
        this(worldSeed, new TectonicField(worldSeed,
                com.geogenesis.worldgen.terrain.TerrainParams.defaults(), V2_PLATE_PARAMETERS),
                DEFAULT_HORIZONTAL_SCALE);
    }

    /** Unified-skeleton constructor: caller supplies the production plate field and unit scale. */
    public V2InfiniteTerrain(long worldSeed, TectonicField tectonic, double horizontalScale) {
        this(worldSeed, tectonic, horizontalScale,
                V2InfiniteCrustField.continentGridBlocksDefault());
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
        shelfReliefNoise = new V2ReferencePlanet.Simplex3(worldSeed + 61);
        freeReliefNoise = new V2ReferencePlanet.Simplex3(worldSeed + 71);
        freeWarpX = new V2ReferencePlanet.Simplex3(worldSeed + 75);
        freeWarpZ = new V2ReferencePlanet.Simplex3(worldSeed + 76);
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
     * @param metres     整体层高度（米）：只含基面（构造带高度已按 2026-12-06 移除）
     * @param crust      陆壳占比
     * @param layout     连续构造布局（0..1）
     * @param rampMetres 基面高度（米）；当前与 {@code metres} 相同，保留字段供预算/探针对拍
     */
    public record LayoutSample(double metres, double crust, V2InfiniteUpliftField.Layout layout,
                               double rampMetres) { }

    /** 整体层单次采样（含类型布局）。 */
    public LayoutSample sampleLayout(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        // ★ 2026-12-08：布局必须与地壳/岛屿使用同一套扭曲坐标，
        //   否则构造带会在陆地/岛屿边缘被“另一套几何”截断（layout.png 红圈断裂）。
        TectonicField.Sample ts = crust.sampleWarpedTectonics(xBlocks, zBlocks);
        double passive = smooth(PASSIVE_LO_WU, PASSIVE_HI_WU, ts.dist());
        // free 生产高度已改走 freeBaseE（e 空间）；此处 metres 仅保留旧米制 API/诊断。
        double ramp = FREE_COAST
                ? freeRampLegacyMetres(c)
                : bankFloor(shelfRelief(ramp(c, passive), c, xBlocks, zBlocks),
                        xBlocks, zBlocks);
        // ★ 2026-12-06：整体层不再加构造带高度（见上方注释）；构造只走站点份额/高度上下限。
        return new LayoutSample(ramp, c,
                V2InfiniteUpliftField.layoutOf(ts, c, horizontalScale, BELT_REACH_BLOCKS), ramp);
    }

    /**
     * 构造布局（0..1，非负）：只表达「哪里是造山带 / 碰撞带 / 裂谷」。
     *
     * <p>与高度同源（同一个 {@code TectonicField.Sample}），但<b>不参与高度</b> ——
     * 按用户口径，整体层只确定类型生成区域，起伏由地形类型负责。</p>
     */
    public V2InfiniteUpliftField.Layout tectonicLayout(double c, double xBlocks, double zBlocks) {
        return V2InfiniteUpliftField.layoutOf(
                crust.sampleWarpedTectonics(xBlocks, zBlocks),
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
        TectonicField.Sample ts = SITE_LAYOUT_WARPED && crust != null
                ? crust.sampleWarpedTectonics(xBlocks, zBlocks)
                : tectonic.sample(xBlocks / horizontalScale, zBlocks / horizontalScale);
        return V2InfiniteUpliftField.siteLayoutOf(ts, c, horizontalScale, neighborhoodReachBlocks);
    }

    /** 便捷重载：自己采样地壳值（站点级调用，每站点一次，成本可忽略）。 */
    public V2InfiniteUpliftField.Layout siteLayout(double xBlocks, double zBlocks,
                                                   double neighborhoodReachBlocks) {
        return siteLayout(crust.crust(xBlocks, zBlocks), xBlocks, zBlocks, neighborhoodReachBlocks);
    }

    /**
     * 诊断/A-B 用：与 {@link #siteLayout} 同输入，仅把构造采样换成与高度/地壳同源的
     * V2 扭曲板界（{@code sampleWarpedTectonics}），用于量化类型站点与真实高度板界的错位。
     */
    V2InfiniteUpliftField.Layout siteLayoutWarped(double xBlocks, double zBlocks,
                                                  double neighborhoodReachBlocks) {
        return siteLayoutWarped(crust.crust(xBlocks, zBlocks), xBlocks, zBlocks,
                neighborhoodReachBlocks);
    }

    V2InfiniteUpliftField.Layout siteLayoutWarped(double c, double xBlocks, double zBlocks,
                                                  double neighborhoodReachBlocks) {
        return V2InfiniteUpliftField.siteLayoutOf(
                crust.sampleWarpedTectonics(xBlocks, zBlocks),
                c, horizontalScale, neighborhoodReachBlocks);
    }

    public Sample sample(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        double base = baseComponents(c, xBlocks, zBlocks).total();
        return new Sample(base, c);
    }

    /**
     * ★ 2026-12-08：<b>与 V2 地壳同源扭曲</b>的构造采样（供海洋局部层使用）。
     *
     * <p>为什么必须走这里：V2 的 {@link TectonicField} 参数 {@code V2_REFERENCE}
     * 的 {@code warpAmplitudeWu=0}（生产默认 500wu）。此前海洋特征直接用
     * {@code tectonic.sample(x,z)}，得到的是<b>纯 Voronoi 直线</b>板界 ⇒
     * 海沟/洋中脊/弧沿直线走，在三板交汇处成 Y 形（用户圈图）。
     * 而 V2 地壳自身在 {@link V2InfiniteCrustField} 内有一层坐标扭曲，
     * 两套骨架只允许一次扭曲 —— 因此海洋侧必须取这份<b>扭曲后</b>的采样，
     * 才能与大陆/板界同源。生产路径不经过本方法，逐位不变。</p>
     *
     * @param wuX 世界坐标（wu，与 {@code MorphTerrainSampler} 同口径）
     */
    public TectonicField.Sample warpedTectonicSample(double wuX, double wuZ) {
        return crust.sampleWarpedTectonics(wuX * horizontalScale, wuZ * horizontalScale);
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
        TectonicField.Sample ts = crust.sampleWarpedTectonics(xBlocks, zBlocks);
        double passive = smooth(PASSIVE_LO_WU, PASSIVE_HI_WU, ts.dist());
        // ★ 2026-12-06：belt 恒为 0（整体层不再加构造带高度）。保留字段供探针分解/对拍。
        double rampM = FREE_COAST
                ? freeRampLegacyMetres(c)
                : bankFloor(shelfRelief(ramp(c, passive), c, xBlocks, zBlocks),
                        xBlocks, zBlocks);
        return new BaseComponents(rampM, 0.0);
    }

    /**
     * 陆架坡折的地壳值：活动陆缘（窄陆架）与被动陆缘（宽陆架）。
     * 机制来自 Wegener {@code SHELF_CB_ACTIVE/PASSIVE}（MacroTerrain:139-144, 1770-1773）。
     */
    // 2026-12-25 批次 B-4：raw c 阈值统一登记在 TerrainScale，本类只保留别名。
    private static final double SHELF_BREAK_ACTIVE_C = TerrainScale.V2_SHELF_BREAK_ACTIVE_C;
    private static final double SHELF_BREAK_PASSIVE_C = TerrainScale.V2_SHELF_BREAK_PASSIVE_C;
    /** 陆坡起点（raw c 比值）。 */
    private static final double SLOPE_C0 = TerrainScale.V2_SLOPE_C0;
    /** 海岸地壳值（raw c 比值，与自由海岸共享）。 */
    private static final double COAST_C = TerrainScale.FREE_COAST_C;
    /** 被动陆缘判定：离最近板块边界的距离（wu）。 */
    private static final double PASSIVE_LO_WU = 1_500.0;
    private static final double PASSIVE_HI_WU = 3_800.0;
    // ===== 岛架浅滩地板（游戏性，2026-12-09）=====
    /** 平台内海床抬到的深度（米）：约 3~4 格水深的浅蓝。 */
    private static final double ISLAND_SHELF_FLOOR_M = -380.0;
    /** 大陆架起伏（米）：±45m、600 格波长，给陆基加沟槽/浅滩。 */
    private static final double SHELF_RELIEF_M = 420.0;
    /** 岛架浅滩地板自身起伏（米）。 */
    private static final double ISLAND_SHELF_RELIEF_M = 500.0;
    /** 陆架桥面（岛—陆之间的连续浅海）深度与起伏（米，2026-12-10；与 ramp 陆架锚一致）。 */
    private static final double SHELF_BRIDGE_FLOOR_M = -900.0;
    private static final double SHELF_BRIDGE_RELIEF_M = 260.0;
    private static final double SHELF_RELIEF_WAVELENGTH = 450.0;
    private static final int SHELF_RELIEF_OCTAVES = 4;

    /**
     * 大陆架起伏（游戏性）：陆架带（约 −900..−40m）内加 ±45m 的多尺度纹理，
     * 让"陆基"不是一块平滑斜坡；只在陆架生效，内陆/深海不动。
     */
    private double shelfRelief(double rampM, double c, double xBlocks, double zBlocks) {
        // 只作用于陆壳（c≥0.40）：深海壳不允许被起伏抬成陆地（层一致性契约）。
        double g = smooth(-900.0, -200.0, rampM) * (1.0 - smooth(-60.0, 40.0, rampM))
                * smooth(0.40, 0.46, c);
        if (g <= 0.0) return rampM;
        double n = fbm3(shelfReliefNoise, xBlocks / SHELF_RELIEF_WAVELENGTH,
                zBlocks / SHELF_RELIEF_WAVELENGTH, 0.0, SHELF_RELIEF_OCTAVES, 2.0, 0.55);
        return rampM + g * SHELF_RELIEF_M * n;
    }

    /**
     * 岛架/陆架桥地板（游戏性）：把岛平台与「陆地邻近」的海床抬到浅海面，
     * 只改高度、不改地壳场（不影响全局海陆标定与岛屿分布）。
     *
     * <p>★ 2026-12-10：新增<b>陆架桥</b>。旧实现只有岛专属 bank：岛平台外缘直接
     * 接大陆陆坡，中间是深壳（基面可到 −4500m），视觉上像两个独立物体（用户圈图）。
     * 现在按统一陆块场的尾部邻近度 {@code shelfMaskAt} 把「岛—陆之间」抬成
     * 连续浅海陆架（约 −880m），再叠加岛平台（更浅，约 −380m），两层都平滑过渡。</p>
     */
    private double bankFloor(double rampM, double xBlocks, double zBlocks) {
        double bank = crust.bankValueAt(xBlocks, zBlocks);
        double shelf = crust.shelfMaskAt(xBlocks, zBlocks);
        if (bank <= 0.0 && shelf <= 0.0) return rampM;
        double n = fbm3(shelfReliefNoise, xBlocks / SHELF_RELIEF_WAVELENGTH,
                zBlocks / SHELF_RELIEF_WAVELENGTH, 0.0, SHELF_RELIEF_OCTAVES, 2.0, 0.55);
        double m = rampM;
        if (shelf > 0.0) {
            // 陆架桥面：约 −880m（5~7 格水深）。硬上限 −200m 防止抬出水面。
            double floorS = Math.min(SHELF_BRIDGE_FLOOR_M + SHELF_BRIDGE_RELIEF_M * n, -200.0);
            if (m < floorS) {
                m += Math.min(1.0, shelf) * (floorS - m);
            }
        }
        if (bank > 0.0) {
            // 岛平台更浅：−380±500m，硬上限 −80m（层一致性契约）。
            double floorB = Math.min(ISLAND_SHELF_FLOOR_M + ISLAND_SHELF_RELIEF_M * n, -80.0);
            if (m < floorB) {
                m += Math.min(1.0, bank) * (floorB - m);
            }
        }
        return m;
    }

    /**
     * 基面分段：深海 → 陆坡 → 陆架 → 海岸 → 内陆。
     *
     * <p>锚点：深海 −4500 / 陆架 −900 / 海岸 40 / 内陆 560 米。
     * 陆架坡折 {@code cb} 按“被动/活动陆缘”连续插值：离板块边界越远越接近被动陆缘，
     * 陆架越宽（Wegener 的 {@code SHELF_CB_PASSIVE=0.34}）；靠近边界则陆架窄
     * （{@code SHELF_CB_ACTIVE=0.52}）。陆坡从 {@code c=0.04} 就开始，因此不再出现
     * “岸边直接掉进深海”的窄条。</p>
     *
     * <p>★ 2026-12-08：旧陆架锚点 −160m 经 V2 海深映射只有约 1 格深，等于不存在；
     * 现压到 −900m（约 5 格），配合被动/活动陆缘坡折，让大陆与岛屿外围都有可辨的
     * 浅水平台。</p>
     */
    private static double ramp(double c, double passive) {
        final double abyss = -4500.0;   // 深海
        final double shelf = -900.0;    // 陆架/浅海（游戏尺度可辨的 5 格左右）
        final double coast = 40.0;      // 海岸以上陆地起点
        final double inland = 560.0;    // 内陆
        double cb = SHELF_BREAK_PASSIVE_C
                + (SHELF_BREAK_ACTIVE_C - SHELF_BREAK_PASSIVE_C) * passive;
        return abyss
                + (shelf - abyss) * smooth(SLOPE_C0, cb, c)   // 陆坡
                + (coast - shelf) * smooth(cb, COAST_C, c)    // 陆架
                + (inland - coast) * smooth(COAST_C, 1.00, c); // 内陆
    }


    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }

    // ==================== 自由海岸（A/B；见 FREE_COAST） ====================
    //
    // 与 ramp(c) 的固定三段锚点不同：这里只有一条连续单调的高度曲线
    //   (c=0, 深海) → (c=0.56, 0m) → (c=1, 内陆)
    // 且两段在 c=0.56 处一阶连续；再加独立多尺度起伏。海岸线不再是
    // 任何 c 等值线的模板：它只是 height=0m 的交点，水按现有 groundY<seaLevel 灌。

    // 自由海岸基面锚点/斜率已迁至 {@link TerrainScale}（2026-12-24）：
    // FREE_COAST_C / FREE_ABYSS_E / FREE_INLAND_E / FREE_SLOPE_SEA/COAST/INLAND。

    /**
     * 独立起伏（<b>e 单位</b>）：单个 6-octave fBm，基波长 4000wu（1wu=2 格），
     * 2.2 倍频 + 0.70 持续度 ⇒ 4000/1800/830/380/170/78wu 六档，幅度谱约 0.38e。
     * 高持续度让 170/78wu 档仍有约 4/3 格海底起伏，足以打断“等宽浅带”。
     * <p>细到 ~78wu 的细节让海床/陆坡都不是“平面”；e 空间叠加保证海陆同尺度。
     * 域扭曲两级（1500wu/450wu）打散等值线，避免形成规则平行条带。</p>
     */
    private static final double FREE_RELIEF_E = TerrainScale.FREE_RELIEF_E;
    private static final double FREE_RELIEF_WU = 4_000.0;
    private static final int FREE_RELIEF_OCTAVES = 6;
    private static final double FREE_RELIEF_LACUNARITY = 2.2;
    private static final double FREE_RELIEF_PERSISTENCE = 0.70;
    private static final double FREE_WARP_WU_1 = 1_500.0;
    private static final double FREE_WARP_WU_2 = 450.0;
    private static final double FREE_WARP_WU_AMPLITUDE_1 = 450.0;
    private static final double FREE_WARP_WU_AMPLITUDE_2 = 130.0;

    /**
     * 自由海岸基面（e）：C¹ 三次 Hermite，两段在 c=0.56 处斜率同为
     * {@link TerrainScale#FREE_SLOPE_COAST}，因此没有固定折点/浅台；c=0 与 c=1 也保留非零斜率，
     * 深海/内陆不会变成平台。生产 {@code V2BaseProvider} 直接使用本方法，不再经过
     * 米制 {@code freeRamp}（后者只保留给旧诊断/米制 API）。
     */
    public double freeBaseE(double c) {
        double t = c < 0.0 ? 0.0 : (c > 1.0 ? 1.0 : c);
        if (t <= TerrainScale.FREE_COAST_C) {
            double h = TerrainScale.FREE_COAST_C, u = t / h;
            return hermite(u, h, TerrainScale.FREE_ABYSS_E, 0.0,
                    TerrainScale.FREE_SLOPE_SEA, TerrainScale.FREE_SLOPE_COAST);
        }
        double h = 1.0 - TerrainScale.FREE_COAST_C, u = (t - TerrainScale.FREE_COAST_C) / h;
        return hermite(u, h, 0.0, TerrainScale.FREE_INLAND_E,
                TerrainScale.FREE_SLOPE_COAST, TerrainScale.FREE_SLOPE_INLAND);
    }

    private static double hermite(double u, double h, double p0, double p1, double m0, double m1) {
        double u2 = u * u, u3 = u2 * u;
        double h00 = 2.0 * u3 - 3.0 * u2 + 1.0;
        double h10 = u3 - 2.0 * u2 + u;
        double h01 = -2.0 * u3 + 3.0 * u2;
        double h11 = u3 - u2;
        return h00 * p0 + h10 * h * m0 + h01 * p1 + h11 * h * m1;
    }

    /**
     * 旧米制自由曲线：<b>仅保留给 {@code sampleLayout} 的 metres 字段与诊断探针</b>，
     * 生产自由海岸已改用 {@link #freeBaseE}。两段线性不再作为权威高度。
     */
    private static double freeRampLegacyMetres(double c) {
        double t = c < 0.0 ? 0.0 : (c > 1.0 ? 1.0 : c);
        if (t <= TerrainScale.FREE_COAST_C) {
            return -7_358.0 * (1.0 - t / TerrainScale.FREE_COAST_C);
        }
        return 560.0 * ((t - TerrainScale.FREE_COAST_C) / (1.0 - TerrainScale.FREE_COAST_C));
    }

    /**
     * 自由海岸的独立起伏（e 单位）：六档多尺度 + 两级域扭曲、零中心。
     * 生产由 {@code V2BaseProvider} 直接加到 baseE 上；它决定 0m 穿越，c 只保留低频海陆偏置。
     */
    public double freeReliefE(double xBlocks, double zBlocks) {
        double xw = xBlocks / horizontalScale, zw = zBlocks / horizontalScale; // wu
        double wx = xw + FREE_WARP_WU_AMPLITUDE_1
                * fbm3(freeWarpX, xw / FREE_WARP_WU_1, zw / FREE_WARP_WU_1, 0.0, 2, 2.0, 0.5);
        double wz = zw + FREE_WARP_WU_AMPLITUDE_1
                * fbm3(freeWarpZ, xw / FREE_WARP_WU_1, zw / FREE_WARP_WU_1, 0.0, 2, 2.0, 0.5);
        wx += FREE_WARP_WU_AMPLITUDE_2
                * fbm3(freeWarpX, wx / FREE_WARP_WU_2, wz / FREE_WARP_WU_2, 0.0, 2, 2.1, 0.5);
        wz += FREE_WARP_WU_AMPLITUDE_2
                * fbm3(freeWarpZ, wx / FREE_WARP_WU_2, wz / FREE_WARP_WU_2, 0.0, 2, 2.1, 0.5);
        return FREE_RELIEF_E * fbm3(freeReliefNoise, wx / FREE_RELIEF_WU, wz / FREE_RELIEF_WU,
                0.0, FREE_RELIEF_OCTAVES, FREE_RELIEF_LACUNARITY, FREE_RELIEF_PERSISTENCE);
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
}
