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
 * tile scale was {@code 1° = 500 blocks}. The infinite V2 crust field compressed the planet to
 * {@code 1° ≈ 11.1 blocks} to reach Minecraft continent sizes, which also shrank the mountain
 * belts to sub-grid width (the documented "造山带偏细"). Response widths therefore use
 * {@link #RESPONSE_BLOCKS_PER_DEGREE} (500), not the crust field's compressed degree:
 * 0.6° ≈ 300 blocks, 4–6° ≈ 2000–3000 blocks. This is a game-scale calibration choice, not a
 * reference constant.</p>
 *
 * <p>⚠ {@code samplePair()} is still used by the two <b>diagnostic</b> accessors below
 * ({@link #ownerAt}, {@link #boundaryDistanceBlocks}) for overlay drawing only; nothing in
 * {@link #uplift} reads it any more.</p>
 */
public final class V2InfiniteUpliftField {
    /**
     * Response-width scale: the accepted V2 baseline (`infinite-full-v3`) used the crust field's
     * degree scale (≈11.11 blocks/degree). A 500-blocks/degree experiment produced broad massifs
     * that did not match the accepted look, so it is reverted. Unification must be output-preserving
     * relative to the accepted baseline, not a re-tuning of the look.
     */
    private static final double RESPONSE_BLOCKS_PER_DEGREE = V2InfiniteCrustField.BLOCKS_PER_DEGREE;
    /**
     * 参考响应 reach，以该尺度的度数计。
     */
    private static final double RESPONSE_REACH_DEGREES = 14.0;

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
        double[] warped = warpedPoint(xBlocks, zBlocks);
        // Continuous fields: no nearest-pair record ⇒ nothing steps when the pair changes.
        TectonicField.Sample s = tectonic.sample(
                warped[0] / horizontalScale, warped[1] / horizontalScale);

        double conv = s.convRaw();                // signed convergence, undecayed (we own the width)
        double div = s.strengthDiv();             // extension drive
        double coll = s.strengthCollision();      // land–land collision share of convergence
        double sub = Math.max(0.0, s.strengthConv() - coll);  // oceanic subduction share

        // Which side is continental stays V2's own continuous crust decision.
        double ownCrust = crust.crust(xBlocks, zBlocks);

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
            double d = s.distConv() * horizontalScale / RESPONSE_BLOCKS_PER_DEGREE;
            if (d <= RESPONSE_REACH_DEGREES) {
                double ss = Math.min(2.4, sub / 0.50);
                if (ownCrust > 0.5) {
                    u += ss * (4500.0 * bump(d, 1.6, 2.4) - 600.0 * bump(d, 0.0, 0.6)
                            + 1200.0 * bump(d, 5.5, 5.0));
                } else {
                    u -= ss * 3600.0 * bump(d, 0.0, 1.1);
                }
            }
        }
        // 碰撞额外加厚（陆陆相遇时比一般俯冲造山更高）
        if (coll > 1e-6) {
            double d = s.distCollision() * horizontalScale / RESPONSE_BLOCKS_PER_DEGREE;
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
            double d = s.distDiv() * horizontalScale / RESPONSE_BLOCKS_PER_DEGREE;
            if (d <= RESPONSE_REACH_DEGREES) {
                double sd = Math.min(1.6, div / 0.9);
                if (ownCrust > 0.5) {
                    u += sd * (-1000.0 * bump(d, 0.0, 1.2) + 450.0 * bump(d, 1.8, 1.0));
                } else {
                    u += sd * 1900.0 * bump(d, 0.0, 4.5);
                }
            }
        }

        // ---- transform: low-amplitude ridged shear, sign from the V2 noise ----
        if (shear > 1e-6 && u == 0.0) {
            double d = s.dist() * horizontalScale / RESPONSE_BLOCKS_PER_DEGREE;
            if (d <= RESPONSE_REACH_DEGREES) {
                u = Math.min(1.6, shear / 0.9) * 380.0 * bump(d, 0.0, 1.0)
                        * (shearNoise.noise(xBlocks / 800.0, zBlocks / 800.0, 0.0) > 0 ? 1.0 : -0.6);
            }
        }

        // Fallback for a pure sign-of-conv region the typed fields do not cover: a weak
        // convergence still lifts slightly so belts do not end abruptly.
        if (u == 0.0 && conv > 0.05) {
            double d = s.dist() * horizontalScale / RESPONSE_BLOCKS_PER_DEGREE;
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
}
