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

    /** Reference base-elevation noise frequencies, converted from sphere coordinates to degrees. */
    private static final double BASE_NOISE_WAVELENGTH = 500.0;
    private static final double DETAIL_WAVELENGTH = 125.0;
    private static final double COAST_DETAIL_WAVELENGTH = 50.0;
    private static final double RIDGE_WAVELENGTH = 286.0;
    private static final double SHEAR_WAVELENGTH = 800.0;

    private final long worldSeed;
    private final V2InfiniteCrustField crust;
    private final V2InfiniteUpliftField uplift;
    private final V2ReferencePlanet.Simplex3 baseNoise;
    private final V2ReferencePlanet.Simplex3 interiorNoise;
    private final V2ReferencePlanet.Simplex3 basinNoise;
    private final V2ReferencePlanet.Simplex3 ridgeNoise;
    private final V2ReferencePlanet.Simplex3 detailNoise;
    private final V2ReferencePlanet.Simplex3 coastNoise;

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
        crust = new V2InfiniteCrustField(worldSeed, continentGridBlocks,
                tectonic, horizontalScale, driftBlocks, feedbackStrength);
        uplift = new V2InfiniteUpliftField(tectonic, crust, worldSeed, horizontalScale);
        baseNoise = new V2ReferencePlanet.Simplex3(worldSeed + 15);
        interiorNoise = new V2ReferencePlanet.Simplex3(worldSeed + 17);
        basinNoise = new V2ReferencePlanet.Simplex3(worldSeed + 16);
        ridgeNoise = new V2ReferencePlanet.Simplex3(worldSeed + 21);
        detailNoise = new V2ReferencePlanet.Simplex3(worldSeed + 22);
        coastNoise = new V2ReferencePlanet.Simplex3(worldSeed + 23);
    }

    public V2InfiniteCrustField crustField() {
        return crust;
    }

    /** 当前陆核格距（块）。供采样窗口等下游标定口径与之一致。 */
    public double continentGridBlocks() {
        return crust.continentGridBlocks();
    }

    /**
     * Diagnostic accessor: the raw tectonic uplift (metres) at a block position, i.e. the
     * response-layer contribution <b>before</b> base elevation and detail noise are added.
     *
     * <p>Read-only and side-effect free: it calls exactly the same {@link V2InfiniteUpliftField#uplift}
     * the height path uses, so a continuity probe sees the production response layer, not a copy.
     * Kept separate from {@link #height} so the Stage 2 acceptance check can isolate this layer
     * from the base-field and noise terms.</p>
     */
    public double upliftAt(double xBlocks, double zBlocks) {
        return uplift.uplift(worldSeed, xBlocks, zBlocks);
    }

    /** Terrain height in metres at any block position of the endless world. */
    public double height(double xBlocks, double zBlocks) {
        double c = crust.crust(xBlocks, zBlocks);
        double u = uplift.uplift(worldSeed, xBlocks, zBlocks);
        double e = baseElevation(c, xBlocks, zBlocks);
        // ★ 2026-12-03：<b>海洋长波起伏</b>（bathymetry）。
        //
        //   诊断（OceanReliefProbe）：改前海域起伏的空间相关长度只有 ~280 格 ——
        //   来源是 BASE_NOISE_WAVELENGTH=500 的基底噪声，尺度太短，
        //   所以海洋看起来"一片碎起伏"，没有洋盆/洋脊那种 2000+ 格的大地貌。
        //
        //   这里加一层 <b>长波海底地形</b>：波长 8000 格，幅度随深度增加
        //   （浅海不加，避免破坏陆架；深海满幅）。这一层只作用于海侧，
        //   陆地完全不受影响。
        e += oceanBathymetry(c, xBlocks, zBlocks);
        double mountain = Math.min(1.0, Math.abs(u) / 1800.0);
        double rug = mountain > 0.0005
                ? 0.5 + (ridged3(ridgeNoise, xBlocks / RIDGE_WAVELENGTH,
                zBlocks / RIDGE_WAVELENGTH, 0.0, 4) - 0.5) * smooth(0.0, 0.08, mountain)
                : 0.5;
        e += u * (0.45 + 1.05 * rug);
        double detail = fbm3(detailNoise, xBlocks / DETAIL_WAVELENGTH,
                zBlocks / DETAIL_WAVELENGTH, 0.0, 3, 2.0, 0.5);
        double near = Math.exp(-Math.abs(e) / 500.0);
        e += detail * (e > 40.0 ? 160.0 + 260.0 * mountain : 260.0)
                + near * 120.0 * fbm3(coastNoise, xBlocks / COAST_DETAIL_WAVELENGTH,
                zBlocks / COAST_DETAIL_WAVELENGTH, 0.0, 2, 2.0, 0.5);
        return e;
    }

    /**
     * ★ 2026-12-03：<b>海洋长波起伏</b>（米）。
     *
     * <p>为什么需要：基底噪声波长 500 格，海域只有短尺度的碎起伏，
     * 缺少"这片海比那片海深"的层次感。</p>
     *
     * <p>⚠ <b>尺度按游戏性定，不套地球真实尺寸</b>（用户 2026-12-03 纠正）：
     * 波长取 <b>1500 / 600 格</b> —— 玩家驶出几百格能看出"海变深了"，
     * 而不是跨越几千格才感知。锚点是项目已裁定的板块尺度（2400 wu = 4800 格）。</p>
     *
     * <p><b>只作用于海侧</b>：用 {@code (1 - smooth(0.30, 0.55, c))} 门控，
     * 陆地（c>0.55）完全不受影响。</p>
     */
    private double oceanBathymetry(double c, double xBlocks, double zBlocks) {
        // 海侧门控：c 越小（越洋）越强；c>0.55（陆地）为 0
        double seaGate = 1.0 - smooth(0.30, 0.55, c);
        if (seaGate <= 0.0) return 0.0;
        // 长波：洋盆之间的深浅差（1500 格波长，玩家驶过几个区块能感知）
        double longWave = fbm3(basinNoise, xBlocks / 1_500.0, zBlocks / 1_500.0,
                0.0, 3, 2.0, 0.5);
        // 中波：次级海底起伏（600 格波长）
        double midWave = fbm3(baseNoise, xBlocks / 600.0, zBlocks / 600.0,
                0.0, 2, 2.0, 0.5);
        return seaGate * (420.0 * longWave + 180.0 * midWave);
    }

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
        double u = uplift.uplift(worldSeed, xBlocks, zBlocks);
        double e = baseElevation(c, xBlocks, zBlocks);
        // 海洋长波起伏（与 height() 同一项，保证接入生产后海侧格局一致）
        e += oceanBathymetry(c, xBlocks, zBlocks);
        double mountain = Math.min(1.0, Math.abs(u) / 1800.0);
        double rug = mountain > 0.0005
                ? 0.5 + (ridged3(ridgeNoise, xBlocks / RIDGE_WAVELENGTH,
                zBlocks / RIDGE_WAVELENGTH, 0.0, 4) - 0.5) * smooth(0.0, 0.08, mountain)
                : 0.5;
        return e + u * (0.45 + 1.05 * rug);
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
        double e = abyss
                + (shelf - abyss) * smooth(0.30, 0.40, c)   // 陆坡（陡且窄）
                + (coast - shelf) * smooth(0.40, 0.58, c)   // 陆架（宽）
                + (inland - coast) * smooth(0.58, 1.00, c); // 内陆

        if (c > 0.5) {
            double land = smooth(0.5, 0.65, c);
            // ★ 2026-12-03：内陆起伏 1150 → 1500。陆地过渡带变宽后，
            //   海岸附近的低地比例上升，靠内陆抬升把"山地占比"补回来。
            e += 1500.0 * land * smooth(0.22, 0.42,
                    fbm3(interiorNoise, xBlocks / BASE_NOISE_WAVELENGTH,
                            zBlocks / BASE_NOISE_WAVELENGTH, 0.0, 4, 2.0, 0.5));
            e -= 300.0 * land * smooth(0.25, 0.5,
                    -fbm3(basinNoise, xBlocks / BASE_NOISE_WAVELENGTH,
                            zBlocks / BASE_NOISE_WAVELENGTH, 0.0, 3, 2.0, 0.5));
        }
        return e;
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

    private static double ridged3(V2ReferencePlanet.Simplex3 noise, double x, double y, double z,
                                  int octaves) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            double value = 1.0 - Math.abs(noise.noise(x * frequency, y * frequency, z * frequency));
            sum += amplitude * value * value;
            norm += amplitude;
            amplitude *= 0.5;
            frequency *= 2.0;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }
}
