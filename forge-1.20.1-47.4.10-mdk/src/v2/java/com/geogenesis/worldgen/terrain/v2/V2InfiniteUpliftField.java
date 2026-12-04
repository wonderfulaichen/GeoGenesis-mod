package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * Tectonic uplift as a pure point function over the <b>production continuous fields</b>.
 *
 * <p>This class keeps the reference's response table (orogen / trench + arc / subduction /
 * mid-ocean ridge / rift + shoulders / shear) but reads its drivers from
 * {@link TectonicField#sample(double, double)}'s <b>continuous</b> boundary fields instead of a
 * nearest-pair record. The V2 continuous crust field still decides whether each side is
 * continental — the plate record carries no land/ocean label.</p>
 *
 * <h2>★ Stage 2 (2026-12-03): nearest-pair → continuous fields</h2>
 *
 * <p><b>Why</b>: the previous version read {@code samplePair()} — the nearest two plates. That
 * pairing is <b>piecewise constant</b> in space, so it steps along the Voronoi medial lines and
 * paints straight seams with Y-junctions (the artifact banned by project rule H6 / the
 * "禁止最近邻配对" constraint). The production {@code Sample} instead builds every driver by
 * <b>continuous weighted voting</b> over all nearby boundaries, so no quantity jumps when the
 * nearest pair changes.</p>
 *
 * <p><b>Mapping</b> (one-for-one, shape preserved):</p>
 * <table border="1">
 *   <caption>pair input → continuous input</caption>
 *   <tr><th>old (pair)</th><th>new (continuous)</th><th>meaning</th></tr>
 *   <tr><td>{@code signedNormalRate()}</td><td>{@code convRaw}</td>
 *       <td>signed convergence, undecayed so this class owns the width</td></tr>
 *   <tr><td>{@code boundaryDistanceWu()}</td><td>{@code distConv} / {@code distDiv} / {@code dist}</td>
 *       <td>per-branch distance: convergent belts read {@code distConv}, rifts {@code distDiv},
 *           shear {@code dist}</td></tr>
 *   <tr><td>both sides continental</td><td>{@code strengthCollision}</td>
 *       <td>collision contribution already isolated by the production field</td></tr>
 *   <tr><td>one side continental</td><td>{@code strengthConv} − {@code strengthCollision}</td>
 *       <td>subduction = convergence that is not collision</td></tr>
 *   <tr><td>extension</td><td>{@code strengthDiv}</td><td>rift / mid-ocean ridge drive</td></tr>
 *   <tr><td>transform</td><td>{@code stress} ≈ 0 within reach, and {@code rate}</td>
 *       <td>shear band, sign taken from the existing shear noise</td></tr>
 * </table>
 *
 * <p><b>Response scale</b>: the reference authored its bump widths in degrees on a planet whose
 * tile scale was {@code 1° = 500 blocks} (circumference 180000 blocks, 9 plates ⇒ ~20000 blocks
 * per plate, so a 14° reach ≈ 7000 blocks ≈ <b>0.35 plate spacing</b>). The V2 crust field later
 * compressed the planet to {@code 1° ≈ 11.1 blocks} to reach Minecraft continent sizes — and it
 * was that compressed degree base which shrank mountain belts to a few tens of blocks wide
 * (the documented "造山带偏细", which renders as 1–2 px white lines rather than ranges).
 * Response widths are therefore derived <b>from plate spacing</b> in
 * {@link #responseBlocksPerDegree}: {@code reach = 14° × (plateSpacing/40°) = 0.35 × plate
 * spacing}, which restores the reference's proportional belt width at any plate scale.</p>
 *
 * <p>⚠ {@code samplePair()} is still used by the two <b>diagnostic</b> accessors below
 * ({@link #ownerAt}, {@link #boundaryDistanceBlocks}) for overlay drawing only; nothing in
 * {@link #uplift} reads it any more.</p>
 */
public final class V2InfiniteUpliftField {
    /**
     * Response-width scale（<b>实例字段</b>，2026-12-03 改为按板间距联动）。
     *
     * <h2>为什么必须联动，而不是固定 155 格</h2>
     * <p>参考项目的响应 reach 是 {@code 14°}。它的星球周长 180000 格（{@code 1° = 500} 格）、
     * 9 块板 ⇒ 板间距约 20000 格，所以 reach ≈ 7000 格 ≈ <b>0.35 个板间距</b>。
     * 此前本类把它乘上 V2 地壳场的压缩度数 {@code 11.11 格/度}（那是为了把球面压到
     * Minecraft 大陆尺度而压缩的），得到 {@code 14 × 11.11 ≈ 155 格} ——
     * 只有板间距 3600 格的 <b>4%</b>。</p>
     *
     * <p>后果就是「造山带偏细」的<b>真正原因</b>：山体宽度只有几十格，
     * 在 39 格/像素的图上是 1~2 像素的白线，看起来像裂缝而不是山脉。
     * 这不是观感调参问题，是<b>单位错配</b>：把参考在自己星球尺度下的度数，
     * 乘到了另一个被压缩过的度数基上。</p>
     *
     * <p>修法：不再固定度数基，而是令
     * {@code blocksPerDegree = plateSpacingBlocks / 40}，
     * 于是 {@code reach = RESPONSE_REACH_DEGREES × blocksPerDegree = 0.35 × 板间距}，
     * 自动复现参考「山带约占三分之一个板间距」的比例。
     * 板间距 3600 格时 reach ≈ 1260 格、纬度基 90 格/度。</p>
     *
     * <p>注意与旧注释的区别：旧注释说「500 格/度的实验不符合已认可观感所以回退」。
     * 500 格/度会让 reach 达 7000 格（近两个板间距），确实过宽；
     * 这里用的是<b>按板间距推导</b>的 90 格/度，不是那个实验值。</p>
     */
    private final double responseBlocksPerDegree;
    /**
     * 参考响应 reach，以该尺度的度数计。
     */
    private static final double RESPONSE_REACH_DEGREES = 14.0;
    /** 参考星球上一块板约跨 40°（360° / 9 块）。用于把 reach 折算成板间距比例。 */
    private static final double DEGREES_PER_PLATE = 40.0;

    // ===== 2026-12-03：海洋响应的独立尺度 =====
    //
    // 【为什么需要独立一套】
    // 陆上响应宽度现在按板间距联动（reach ≈ 0.35 × 板间距 ≈ 1260 格 @3600）。
    // 海洋响应在 2026-12-03 当时还是按 155 格的旧口径定的，因此这里单独一套。
    //
    // 【尺度怎么定 —— 游戏性优先，不是地球真实尺寸】
    // ⚠ 2026-12-03 用户纠正：不能拿「洋中脊 2000+ 格」这种地球真实尺寸当目标
    //   ——「2000 米谁玩啊？不是让你按现实尺寸套」。
    // 正确锚点是**项目已裁定的板块尺度**：生产 PLATE_SPACING = 2400 wu（= 4800 格）。
    // 海洋地貌应该是「玩家在一个板块尺度内能看出的起伏」，即**几百格**，
    // 而不是跨越半个板块的 2000+ 格。
    //
    // ⇒ 洋中脊衰减尺度取 700 格（约 1/7 板块间距），
    //   玩家从海岸驶出几百格就能看出"海变深了/有隆起带"。
    /** 洋中脊隆起衰减尺度（格）。约 1/7 板块间距，游戏可感知但不夸张。 */
    private static final double OCEAN_RIDGE_WIDTH_BLOCKS = 700.0;
    /** 洋中脊轴部抬升（米）—— 游戏可读的高度。 */
    private static final double OCEAN_RIDGE_HEIGHT_M = 600.0;
    /** 洋中脊轴谷的深度（米）与半宽（格）—— 窄特征，几十格可见。 */
    private static final double OCEAN_RIDGE_AXIAL_DEPTH_M = 250.0;
    private static final double OCEAN_RIDGE_AXIAL_WIDTH_BLOCKS = 90.0;
    /** 深海沟的深度（米）与半宽（格）—— 窄槽，玩家能看出"这里特别深"。 */
    private static final double OCEAN_TRENCH_DEPTH_M = 900.0;
    private static final double OCEAN_TRENCH_WIDTH_BLOCKS = 150.0;
    /** 海沟与火山弧的间距（格）与弧的抬升（米）。 */
    private static final double OCEAN_ARC_OFFSET_BLOCKS = 320.0;
    private static final double OCEAN_ARC_HEIGHT_M = 700.0;
    private static final double OCEAN_ARC_WIDTH_BLOCKS = 180.0;
    /** 海洋响应的最远作用距离（格）。约 1.5 板块间距 —— 保证洋盆中心也能被覆盖。 */
    private static final double OCEAN_RESPONSE_REACH_BLOCKS = 3_600.0;

    // ===== 阶段 2：山麓缓坡裙（第三层）=====
    /** 山麓裙幅度（米）。核心 4000 的 ~11%，参考 wegener COLL_FOOT_SHARE≈0.20 的一半。 */
    private static final double FOOT_SKIRT_AMPLITUDE = 450.0;
    /** 山麓裙峰值位置（度）。在宽肩(4.0)之外。 */
    private static final double FOOT_SKIRT_CENTER = 8.0;
    /** 山麓裙宽度（度）。 */
    private static final double FOOT_SKIRT_WIDTH = 5.0;
    /**
     * Accepted-baseline response-domain warp (the old V2 look used this organic 4-octave warp).
     * It is a V2 design layer, not a second plate algorithm: the plate seeds/ownership still come
     * from the production skeleton. Production's own warp is disabled for V2 (amplitude 0) so the
     * boundary is not warped twice.
     */
    private static final double WARP_AMPLITUDE =
            0.32 * 100.0 * V2InfiniteCrustField.BLOCKS_PER_DEGREE;
    private static final double WARP_WAVELENGTH =
            140.0 * V2InfiniteCrustField.BLOCKS_PER_DEGREE;

    private final TectonicField tectonic;
    private final V2InfiniteCrustField crust;
    private final double horizontalScale;
    private final V2ReferencePlanet.Simplex3 shearNoise;
    private final V2ReferencePlanet.Simplex3 warpX;
    private final V2ReferencePlanet.Simplex3 warpZ;

    public V2InfiniteUpliftField(TectonicField tectonic, V2InfiniteCrustField crust,
                                 long worldSeed, double horizontalScale) {
        if (!(horizontalScale > 0.0) || !Double.isFinite(horizontalScale)) {
            throw new IllegalArgumentException("horizontalScale must be finite and positive");
        }
        this.tectonic = tectonic;
        this.crust = crust;
        this.horizontalScale = horizontalScale;
        // 响应宽度按板间距联动：reach = 14° × (板间距块数 / 40) = 0.35 × 板间距。
        // 见 responseBlocksPerDegree 字段的 javadoc（单位错配的修正）。
        this.responseBlocksPerDegree =
                tectonic.parameters().plateSpacingWu() * horizontalScale / DEGREES_PER_PLATE;
        this.shearNoise = new V2ReferencePlanet.Simplex3(worldSeed + 16);
        this.warpX = new V2ReferencePlanet.Simplex3(worldSeed + 11);
        this.warpZ = new V2ReferencePlanet.Simplex3(worldSeed + 13);
    }

    /** Diagnostic only: production plate owner at the same warped point the uplift reads. */
    public TectonicField.PlateRef ownerAt(long seed, double xBlocks, double zBlocks) {
        double[] warped = warpedPoint(xBlocks, zBlocks);
        TectonicField.PairSample pair = tectonic.samplePair(
                warped[0] / horizontalScale, warped[1] / horizontalScale);
        return pair == null ? null : pair.first();
    }

    /** Diagnostic only: block distance to the same analytic boundary the uplift reads. */
    public double boundaryDistanceBlocks(long seed, double xBlocks, double zBlocks) {
        double[] warped = warpedPoint(xBlocks, zBlocks);
        TectonicField.PairSample pair = tectonic.samplePair(
                warped[0] / horizontalScale, warped[1] / horizontalScale);
        return pair == null ? Double.POSITIVE_INFINITY
                : pair.boundaryDistanceWu() * horizontalScale;
    }

    /** Reference response-domain warp, restored from the accepted baseline. */
    private double[] warpedPoint(double xBlocks, double zBlocks) {
        double wx = xBlocks + WARP_AMPLITUDE * fbm3(warpX, xBlocks / WARP_WAVELENGTH,
                zBlocks / WARP_WAVELENGTH, 0.0, 4, 2.0, 0.5);
        double wz = zBlocks + WARP_AMPLITUDE * fbm3(warpZ, xBlocks / WARP_WAVELENGTH,
                zBlocks / WARP_WAVELENGTH, 0.0, 4, 2.0, 0.5);
        return new double[]{wx, wz};
    }

    /** Uplift in metres at a block position. */
    public double uplift(long seed, double xBlocks, double zBlocks) {
        return uplift(seed, xBlocks, zBlocks,
                crust.crust(xBlocks, zBlocks));
    }

    /**
     * ★ 2026-12-04 Step 2：带预计算地壳值的重载。
     *
     * <p>{@code V2InfiniteTerrain.sample()} 本来就要算一次 {@code crust()}
     * （给陆壳占比），uplift 内部又需要同一个值（{@code ownCrust}）——
     * 传进来复用，省掉一次连续地壳场评估（那是 V2 采样里最贵的一项）。</p>
     *
     * @param ownCrust 该点的 V2 地壳值（调用方须与 {@code crust.crust(x,z)} 同源）
     */
    public double uplift(long seed, double xBlocks, double zBlocks, double ownCrust) {
        double[] warped = warpedPoint(xBlocks, zBlocks);
        // Continuous fields: no nearest-pair record ⇒ nothing steps when the pair changes.
        TectonicField.Sample s = tectonic.sample(
                warped[0] / horizontalScale, warped[1] / horizontalScale);

        double conv = s.convRaw();                // signed convergence, undecayed (we own the width)
        double div = s.strengthDiv();             // extension drive
        double coll = s.strengthCollision();      // land–land collision share of convergence
        double sub = Math.max(0.0, s.strengthConv() - coll);  // oceanic subduction share

        // Which side is continental stays V2's own continuous crust decision
        // （ownCrust 参数 = 该点地壳值，由调用方传入以复用一次采样）。

        // Shear: the continuous stress is near zero inside a transform band, so use the
        // production rate as the activity proxy and the V2 shear noise for the sign.
        double shear = Math.abs(s.stress()) < 0.05 ? s.rate() : 0.0;

        double u = 0.0;

        // ---- convergence: collision (both continental) then subduction (one side) ----
        // ★ 2026-12-03 阶段 2 修「山脉面积太小」：
        //   实测 strengthCollision 的 P50 = 0.000（半数采样点碰撞带为 0）⇒ 碰撞带太稀疏，
        //   高山面积上不去（>1500m 只占陆地 12%，参考 25~35%）。
        //   而 strengthConv（汇聚）P90=0.654 是健康的。
        //   ⇒ 主造山改用 strengthConv（所有汇聚边界都造山），碰撞只作"额外加厚"。
        if (sub > 1e-6) {
            double d = s.distConv() * horizontalScale / responseBlocksPerDegree;
            if (d <= RESPONSE_REACH_DEGREES) {
                double ss = Math.min(2.4, sub / 0.50);
                if (ownCrust > 0.5) {
                    u += ss * (4500.0 * bump(d, 1.6, 2.4) - 600.0 * bump(d, 0.0, 0.6)
                            + 1200.0 * bump(d, 5.5, 5.0));
                }
            }
            // ★ 2026-12-03：<b>海洋响应独立叠加</b>（不再靠 ownCrust 分支）。
            //
            //   问题：ownCrust 是「当前点」的 crust 值，不是「板块陆性」。
            //   海洋区局部噪声可能让它 > 0.5，于是走陆侧分支，海洋响应永不触发
            //   （实测：改完海洋尺度后相关长度仍是 240 格，完全没变）。
            //
            //   正确语义：海沟/火山弧是「俯冲边界的属性」，与查询点恰好在陆还是海无关。
            //   它们在任何地方都该有 —— 被陆地覆盖时被陆地高度淹没，自然不可见。
            //   所以独立叠加，用 (1 - ownCrust) 做权重（越洋越强）。
            double oceanWeight = 1.0 - Math.min(1.0, Math.max(0.0, ownCrust));
            if (oceanWeight > 1e-3) {
                double ssOcean = Math.min(2.4, sub / 0.50) * oceanWeight;
                double dBlocks = s.distConv() * horizontalScale;
                if (dBlocks <= OCEAN_RESPONSE_REACH_BLOCKS) {
                    double falloff = Math.exp(-dBlocks / OCEAN_TRENCH_WIDTH_BLOCKS);
                    // 海沟：边界处下陷
                    u -= ssOcean * OCEAN_TRENCH_DEPTH_M * falloff;
                    // 火山弧：离边界 OCEAN_ARC_OFFSET_BLOCKS 处的抬升
                    u += ssOcean * OCEAN_ARC_HEIGHT_M
                            * bumpBlocks(dBlocks, OCEAN_ARC_OFFSET_BLOCKS,
                            OCEAN_ARC_WIDTH_BLOCKS);
                }
            }
        }
        // 碰撞额外加厚（陆陆相遇时比一般俯冲造山更高）
        if (coll > 1e-6) {
            double d = s.distCollision() * horizontalScale / responseBlocksPerDegree;
            if (d <= RESPONSE_REACH_DEGREES) {
                // 归一化基准 0.9 → 0.55（中等碰撞即可出高山），上限 1.6 → 2.2
                double sc = Math.min(2.2, coll / 0.55);
                u += sc * (1600.0 * bump(d, 0.6, 3.0)
                        + 700.0 * bump(d, 4.0, 6.0)
                        + FOOT_SKIRT_AMPLITUDE * bump(d, FOOT_SKIRT_CENTER, FOOT_SKIRT_WIDTH));
            }
        }

        // ---- extension: continental rift (shoulders) vs mid-ocean ridge ----
        if (div > 1e-6) {
            double sd = Math.min(1.6, div / 0.9);
            if (ownCrust > 0.5) {
                // 陆内裂谷：保持原尺度（陆上历史验收口径）
                double d = s.distDiv() * horizontalScale / responseBlocksPerDegree;
                if (d <= RESPONSE_REACH_DEGREES) {
                    u += sd * (-1000.0 * bump(d, 0.0, 1.2) + 450.0 * bump(d, 1.8, 1.0));
                }
            }
            // ★ 2026-12-03：<b>洋中脊独立叠加</b>（同海沟/弧的理由，见上方注释）。
            //
            //   按「离离散边界距离」做宽缓单调衰减（真实海洋：离洋脊越远越深），
            //   而不是孤立钟形峰 —— 因为洋盆中心离边界很远（实测均值 3000 格）。
            double oceanWeightDiv = 1.0 - Math.min(1.0, Math.max(0.0, ownCrust));
            if (oceanWeightDiv > 1e-3) {
                double sdOcean = Math.min(1.6, div / 0.9) * oceanWeightDiv;
                double dBlocks = s.distDiv() * horizontalScale;
                if (dBlocks <= OCEAN_RESPONSE_REACH_BLOCKS) {
                    // 轴部窄谷（贴边界）
                    u -= sdOcean * OCEAN_RIDGE_AXIAL_DEPTH_M
                            * bumpBlocks(dBlocks, 0.0, OCEAN_RIDGE_AXIAL_WIDTH_BLOCKS);
                    // 宽缓隆起：0 格满幅，OCEAN_RIDGE_WIDTH_BLOCKS 处 ~37%
                    u += sdOcean * OCEAN_RIDGE_HEIGHT_M
                            * Math.exp(-dBlocks / OCEAN_RIDGE_WIDTH_BLOCKS);
                }
            }
        }

        // ---- transform: low-amplitude ridged shear, sign from the V2 noise ----
        // ★ 2026-12-04 Step 2 修「符号硬切换折痕」：
        //   旧写法 `(noise > 0 ? 1.0 : -0.6)` 在噪声零线上跳变 ±1.6×380 米
        //   —— 折痕等值线（硬约束铁律 4/6 同族）。改为 tanh 平滑符号：
        //   值域 (−0.6, +1.0) 与旧两端一致，但处处连续。
        if (shear > 1e-6 && u == 0.0) {
            double d = s.dist() * horizontalScale / responseBlocksPerDegree;
            if (d <= RESPONSE_REACH_DEGREES) {
                double n = shearNoise.noise(xBlocks / 800.0, zBlocks / 800.0, 0.0);
                double signed = 0.2 + 0.8 * Math.tanh(2.5 * n);
                u = Math.min(1.6, shear / 0.9) * 380.0 * bump(d, 0.0, 1.0) * signed;
            }
        }

        // Fallback for a pure sign-of-conv region the typed fields do not cover: a weak
        // convergence still lifts slightly so belts do not end abruptly.
        if (u == 0.0 && conv > 0.05) {
            double d = s.dist() * horizontalScale / responseBlocksPerDegree;
            if (d <= RESPONSE_REACH_DEGREES) {
                u = Math.min(1.6, conv / 0.9) * 400.0 * bump(d, 0.6, 1.6);
            }
        }
        return u;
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

    private static double bump(double distance, double centre, double width) {
        double t = (distance - centre) / width;
        return Math.exp(-t * t);
    }

    /**
     * ★ 2026-12-03：<b>块数直接表达</b>的钟形（不经度数换算）。
     *
     * <p>海洋响应专用。陆上响应用 {@link #bump} 配合"度"单位（历史验收口径），
     * 海洋响应需要真实地质尺度（洋脊 2200 格宽等），直接给块数最直观、不易搞错单位。</p>
     *
     * @param distanceBlocks 到边界的距离（格）
     * @param centreBlocks   峰值位置（格）
     * @param widthBlocks    宽度（格）
     */
    private static double bumpBlocks(double distanceBlocks, double centreBlocks,
                                     double widthBlocks) {
        double t = (distanceBlocks - centreBlocks) / widthBlocks;
        return Math.exp(-t * t);
    }
}
