package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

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

    // ===== 构造带（整体层的「分布」由它表达；2026-12-04 重建）=====
    // 造山带宽度由 {@code TectonicField.conv} 内建的 exp(−(dist/300)²) 提供，
    // 不再自设距离窗（自设会在 Voronoi 单元界留下直边等值线，实测教训）。
    /**
     * 造山带峰值（e 单位）＝ 生产 {@code TectonicTrend.CONV_PEAK}（0.17）。
     *
     * <p>实际幅值 = CONV_PEAK_E × convRaw（约 ±0.5）× envelope，
     * 带脊处约 ±0.08e ≈ ±420 米 —— 「整体分布」量级；
     * 山的<b>形体</b>由地形类型（Morph）在其上塑造。</p>
     */
    private static final double V2_CONV_PEAK_E = 0.17;
    /**
     * 裂谷沉降谷值（e 单位，负向）。沿用生产 {@code TectonicTrend.DIV_TROUGH}（−0.025）。
     *
     * <p><b>必须配内陆门控</b>：沿海低地基面只有 +40 米，裂谷沉降若不限位置，
     * 会把沿海压到海面以下（V2LayerConsistencyProbe 实测 230 个穿零点 100% 归因于此）。
     * 生产对同一问题有现成解法（{@code DIV_INLAND_LO}：「张裂只在大陆内部明显，
     * 避免沿海低地被压成水下」—— 东非裂谷型湖泊都在大陆内部）。</p>
     */
    private static final double V2_DIV_TROUGH_E = -0.025;
    /** 汇聚渐入门限：convRaw 从 LO 到 HI 连续渐入满幅（连续，无跳变）。 */
    private static final double V2_CONV_GATE_LO = 0.02;
    private static final double V2_CONV_GATE_HI = 0.20;
    /** 拉张渐入门限（对 −convRaw），量级同上。 */
    private static final double V2_DIV_GATE_LO = 0.02;
    private static final double V2_DIV_GATE_HI = 0.20;
    /**
     * 裂谷的<b>内陆门控</b>（地壳值）：沉降只在大陆内部生效，
     * 海岸带（地壳值低、基面浅）渐隐到 0 —— 生产 {@code DIV_INLAND_LO} 同款解法。
     */
    private static final double V2_RIFT_INLAND_LO = 0.60;
    private static final double V2_RIFT_INLAND_HI = 0.85;
    /**
     * 构造带的<b>陆壳门控</b>（地壳值）：陆陆造山带/陆内裂谷只在陆壳上生效。
     *
     * <p>海侧形态归生产 {@code oceanLocalDelta} / {@code OceanFeatures}
     * （岛链/海沟/洋中脊/海山），本层不再叠第二套 —— 否则两套海底纹理打架，
     * 表现为海里出现不该有的粗线条（2026-12-04 实测）。</p>
     */
    private static final double V2_BELT_LAND_LO = 0.42;
    private static final double V2_BELT_LAND_HI = 0.62;

    private final long worldSeed;
    private final double horizontalScale;
    private final V2InfiniteCrustField crust;
    /** 构造骨架：造山带 / 裂谷的<b>分布</b>由它驱动（见 {@link #beltAt}）。 */
    private final TectonicField tectonic;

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
        this.tectonic = tectonic;
    }

    public V2InfiniteCrustField crustField() {
        return crust;
    }

    /** 当前陆核格距（块）。供采样窗口等下游标定口径与之一致。 */
    public double continentGridBlocks() {
        return crust.continentGridBlocks();
    }

    /**
     * 构造带高度（米）—— <b>整体层的「分布布局」由它表达</b>。
     *
     * <h2>设计口径（用户多次声明，2026-12-04 翻记录再次确认）</h2>
     * <p>「<b>板块等基础地形确定分布布局</b>」—— 造山带在哪、裂谷在哪，
     * 是板块相对运动的<b>因果结论</b>（R002 §5.1 地质因果骨架：
     * 陆陆汇聚→挤压造山带、洋陆俯冲→海沟+弧、张裂→裂谷/洋中脊），
     * 属于整体层；山的<b>形态</b>才是局部地形（Morph 地形类型）的职责。</p>
     *
     * <p><b>整体层的起伏必须来自构造因果，不是噪声</b>：
     * 审查中我加的 H0（板内长波隆坳）、内陆起伏（±1500 米 fbm）、盆地（−300 米 fbm）
     * 三层噪声已于 2026-12-04 全部移除 —— 它们不是板块因果，
     * 把整体层变成了「噪声地形」，正是用户指出的设计错误。</p>
     *
     * <h2>公式与为什么没有直边伪影</h2>
     * <pre>   belt = CONV_PEAK_E × convRaw × envelope(distConv)</pre>
     * <ul>
     *   <li>{@code convRaw}：多对加权投票的<b>带符号</b>汇聚（正=汇聚 / 负=拉张），
     *       处处连续；</li>
     *   <li>{@code envelope}：到最近汇聚边界距离的 cos² 衰减（{@code d ≥ reach ⇒ 0}），
     *       C1 连续、无跳变。</li>
     * </ul>
     * <p>两个乘积项各自连续 ⇒ 乘积连续。<b>直边楔形的来源是「跳变」</b>：
     * 此前两条失败实现（① 生产 TectonicTrend 的 strengthConv 比值板对切换跳变；
     * ② convRaw 不衰减配阈值 ⇒ 整板同色）都已记录在案防止重蹈。</p>
     *
     * <h2>单位</h2>
     * <p>{@code V2_CONV_PEAK_E}（= 生产 CONV_PEAK = 0.17e）按 {@link #METRES_PER_E} 折成米。</p>
     */
    private double beltAt(double c, double xBlocks, double zBlocks) {
        TectonicField.Sample s = tectonic.sample(
                xBlocks / horizontalScale, zBlocks / horizontalScale);
        // ★ 2026-12-04 第二次修「直边矩形条」：
        //
        //   此前用 env = cos²(distConv / reach) 自己造宽度 —— 但 <b>距离场的等值线
        //   忠实复制 Voronoi 单元的直线几何</b>（单元内线性、单元界梯度折），
        //   于是构造带变成直边矩形条。教训：<b>连续 ≠ 无方向性伪影</b>。
        //
        //   改用 {@code conv} / {@code strengthDiv}：它们由<b>成对相对速度投票合成</b>
        //   （各向同性，无 Voronoi 方向性），且 {@code conv} 自带
        //   {@code exp(−(dist/300)²)} 衰减 —— 宽度已内建，不能再乘距离窗
        //   （那会双重衰减，生产注释专门警告过）。
        // ★ 2026-12-04 第三次修「海里的粗黑线」：
        //
        //   判据（6-hillshade-ramp-only 对照）：纯基面无任何线；加上构造带后海侧出线
        //   ⇒ 是构造带在洋侧也造了形。但<b>海侧形态已有归属</b>：生产链的
        //   {@code CrustField.oceanLocalDelta}（岛链/海沟/深海丘陵）与
        //   {@code OceanFeatures}（海山/洋中脊/弧沟）始终在跑，且门控已与本层同源。
        //   本层再造一套 ⇒ 两套海底纹理打架（正是之前移除 V2 bathymetry 的同一理由）。
        //
        //   所以整体层的构造带<b>只作用于陆壳</b>（陆陆汇聚造山带、陆内裂谷），
        //   用与海侧同一道陆壳门控渐隐，海岸带自然过渡。
        double landGate = smooth(V2_BELT_LAND_LO, V2_BELT_LAND_HI, c);
        if (landGate <= 0.0) return 0.0;
        double orogeny = smooth(V2_CONV_GATE_LO, V2_CONV_GATE_HI, s.conv());
        double rifting = smooth(V2_DIV_GATE_LO, V2_DIV_GATE_HI, -s.conv())
                * smooth(V2_RIFT_INLAND_LO, V2_RIFT_INLAND_HI, c);
        return landGate * (V2_CONV_PEAK_E * orogeny + V2_DIV_TROUGH_E * rifting) * METRES_PER_E;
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

    /** 整体层单次采样：基底（陆坡/陆架/内陆，来自地壳分布）+ 构造带（分布布局），一次算完。 */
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

        // ★ 2026-12-04：内陆起伏/盆地/H0 三层噪声已按用户口径移除（整体层=板块因果，不是噪声）。
        double belt = beltAt(c, xBlocks, zBlocks);
        return new BaseComponents(ramp, belt);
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
