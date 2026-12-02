package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * Tectonic uplift as a pure point function over the <b>production plate skeleton</b>.
 *
 * <p>This class keeps the reference's response table (orogen / trench + arc / subduction /
 * mid-ocean ridge / rift + shoulders / shear) but no longer owns a plate implementation:
 * nearest-pair geometry, plate seeds, velocities and the production domain warp come from
 * {@link TectonicField#samplePair(double, double)}. The V2 continuous crust field still decides
 * whether each side is continental — the plate record itself carries no land/ocean label.</p>
 *
 * <p><b>Response scale</b>: the reference authored its bump widths in degrees on a planet whose
 * tile scale was {@code 1° = 500 blocks}. The infinite V2 crust field compressed the planet to
 * {@code 1° ≈ 11.1 blocks} to reach Minecraft continent sizes, which also shrank the mountain
 * belts to sub-grid width (the documented "造山带偏细"). Response widths therefore use
 * {@link #RESPONSE_BLOCKS_PER_DEGREE} (500), not the crust field's compressed degree:
 * 0.6° ≈ 300 blocks, 4–6° ≈ 2000–3000 blocks. This is a game-scale calibration choice, not a
 * reference constant.</p>
 *
 * <p>⚠ This stage still uses the reference's nearest-pair response (H6 technical debt). Stage 2
 * replaces it with production continuous fields ({@code convRaw/stress/strength*}); until then
 * the pair identity can switch at Voronoi vertices.</p>
 */
public final class V2InfiniteUpliftField {
    /**
     * Response-width scale: the accepted V2 baseline (`infinite-full-v3`) used the crust field's
     * degree scale (≈11.11 blocks/degree). A 500-blocks/degree experiment produced broad massifs
     * that did not match the accepted look, so it is reverted. Unification must be output-preserving
     * relative to the accepted baseline, not a re-tuning of the look.
     */
    private static final double RESPONSE_BLOCKS_PER_DEGREE = V2InfiniteCrustField.BLOCKS_PER_DEGREE;
    /** Reference response reach, in degrees of that scale. */
    private static final double RESPONSE_REACH_DEGREES = 14.0;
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
        TectonicField.PairSample pair = tectonic.samplePair(
                warped[0] / horizontalScale, warped[1] / horizontalScale);
        if (pair == null) return 0.0;

        double d = pair.boundaryDistanceWu() * horizontalScale / RESPONSE_BLOCKS_PER_DEGREE;
        if (d > RESPONSE_REACH_DEGREES) return 0.0;

        double conv = pair.signedNormalRate();
        double shear = Math.abs(pair.signedShear());

        // Plate records carry no land/ocean label; the V2 continuous crust decides per side.
        boolean own = crust.crust(pair.first().seedX() * horizontalScale,
                pair.first().seedZ() * horizontalScale) > 0.5;
        boolean oth = crust.crust(pair.second().seedX() * horizontalScale,
                pair.second().seedZ() * horizontalScale) > 0.5;
        boolean firstIsHigher = pair.first().id() > pair.second().id();

        double u = 0.0;
        if (conv > 0.05) {
            double s = Math.min(1.6, conv / 0.9);
            if (own && oth) {
                u = s * (4000.0 * bump(d, 0.6, 3.0) + 1500.0 * bump(d, 4.0, 6.0));
            } else if (own) {
                u = s * (3900.0 * bump(d, 1.6, 2.2) - 600.0 * bump(d, 0.0, 0.6));
            } else if (oth) {
                u = -s * 3600.0 * bump(d, 0.0, 1.1);
            } else {
                u = firstIsHigher
                        ? s * (3700.0 * bump(d, 1.5, 1.0) - 1200.0 * bump(d, 0.0, 0.5))
                        : -s * 3800.0 * bump(d, 0.0, 0.9);
            }
        } else if (conv < -0.05) {
            double s = Math.min(1.6, -conv / 0.9);
            if (own) {
                u = s * (-1000.0 * bump(d, 0.0, 1.2) + 450.0 * bump(d, 1.8, 1.0));
            } else {
                u = s * 1900.0 * bump(d, 0.0, 4.5);
            }
        } else {
            u = shear * 380.0 * bump(d, 0.0, 1.0)
                    * (shearNoise.noise(xBlocks / 800.0, zBlocks / 800.0, 0.0) > 0 ? 1.0 : -0.6);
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
