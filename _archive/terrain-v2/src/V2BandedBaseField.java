package com.geogenesis.worldgen.terrain.v2;

/**
 * Base elevation from a continental-mass value, following the reference generator's banding.
 *
 * <p>The reference derives base height with a piecewise rule keyed on crust value
 * (<code>planet.js.txt:286-304</code>): abyssal plain near -4500 m, a continental slope, an almost
 * flat coastal shelf, then land rising to about +560 m. Inside a continent it adds a broad plateau
 * (+1150 m scale) and subtracts a shallow basin, both gated by the crust value.</p>
 *
 * <p>Two further reference terms matter for the look and are reproduced here:</p>
 * <ul>
 *   <li><b>Near-shore detail</b> (<code>planet.js.txt:330-331</code>): a fine noise term scaled by
 *       {@code exp(-|e|/500 m)} acts only close to sea level, shredding the coastline into bays and
 *       islets. Without it the shore reads as a smooth curve no matter how noisy the margin is.</li>
 *   <li><b>No self-made mountains.</b> The reference's base tops out at 560 m + 1150 m ≈ 1710 m —
 *       the brown band. Snow comes <b>only</b> from tectonic uplift ridges added later. A base that
 *       manufactures its own high interior produces blobby white patches instead of ridge chains,
 *       which is exactly what the reference does not look like.</li>
 * </ul>
 *
 * <p>Units are abstract {@code e}; constants below are the reference's metres divided by
 * {@link #METRES_PER_E}. Elevation is not mapped to Minecraft Y here.</p>
 */
public final class V2BandedBaseField {
    /**
     * Metres of reference elevation per unit of {@code e}.
     *
     * <p>Production maps {@code e} to Y as {@code Y = 63 + 180e}, so one e unit is 180 blocks and a
     * block is about a metre; the reference's bands therefore convert directly.</p>
     */
    public static final double METRES_PER_E = 180.0;

    /**
     * @param interiorPlateauE    peak of the broad interior plateau, in e
     * @param interiorBasinE      depth of the interior basin carved from the plateau, in e
     * @param shelfBreakE         crust value where the continental slope ends and the shelf begins
     * @param coastE              crust value at the shoreline
     * @param plateauWaveBlocks   wavelength of the plateau/basin noise (continental scale)
     * @param coastDetailE        amplitude of the near-shore detail term, in e
     * @param coastDetailWaveBlocks wavelength of the near-shore detail noise
     */
    public record Parameters(double interiorPlateauE, double interiorBasinE,
                             double shelfBreakE, double coastE,
                             double plateauWaveBlocks, double coastDetailE,
                             double coastDetailWaveBlocks) {
        public Parameters {
            if (!(interiorPlateauE >= 0.0) || !Double.isFinite(interiorPlateauE)
                    || !(interiorBasinE >= 0.0) || !Double.isFinite(interiorBasinE)
                    || !(plateauWaveBlocks > 0.0) || !Double.isFinite(plateauWaveBlocks)
                    || !Double.isFinite(shelfBreakE) || !Double.isFinite(coastE)
                    || !(coastE > shelfBreakE)
                    || !(coastDetailE >= 0.0) || !Double.isFinite(coastDetailE)
                    || !(coastDetailWaveBlocks > 0.0) || !Double.isFinite(coastDetailWaveBlocks)) {
                throw new IllegalArgumentException("invalid banded-base parameters");
            }
        }
    }

    /**
     * Candidate defaults. Plateau and basin match the reference's interior === 1 branch exactly
     * (1150 m up, 300 m down); the near-shore detail matches coast === 1 (120 m) at the reference's
     * frequency-40 term, which on a Minecraft-scaled map is roughly a 700-block wavelength.
     */
    public static final Parameters DEFAULT_PARAMETERS =
            new Parameters(1150.0 / METRES_PER_E, 300.0 / METRES_PER_E, 0.45, 0.52,
                    11_000.0, 120.0 / METRES_PER_E, 700.0);

    public record Sample(double crustValue, double baseE) {
    }

    private final V2ContinentCoreField cores;
    private final Parameters parameters;

    public V2BandedBaseField() {
        this(new V2ContinentCoreField(), DEFAULT_PARAMETERS);
    }

    public V2BandedBaseField(V2ContinentCoreField cores, Parameters parameters) {
        this.cores = java.util.Objects.requireNonNull(cores, "cores");
        this.parameters = java.util.Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public V2ContinentCoreField continentalField() {
        return cores;
    }

    public Sample sample(long seed, double xBlocks, double zBlocks) {
        V2ContinentCoreField.Sample continental = cores.sample(seed, xBlocks, zBlocks);
        double c = continental.continental01();

        // Reference banding (planet.js.txt:290-293), converted from metres to e.
        //
        // The shelf and land bands are joined so their slopes match at the coast value. The
        // reference's raw bands change slope there (200 m over 0.07 against 520 m over 0.48, a factor
        // of ~2.6), which puts a crease along every coastline — visible as a hard rim at map scale and
        // measurable as a spike in the adjacent-cell height step. Joining the slopes removes the crease
        // without moving the band heights.
        double shelfSpan = parameters.coastE() - parameters.shelfBreakE();
        double landSpan = 1.0 - parameters.coastE();
        double landRise = 520.0;
        // Shelf band ends at +40 m, starting from -160 m; land band then rises landRise metres across
        // landSpan. Choosing the land band's own rate as the shared slope keeps the land bands as the
        // reference has them and softens only the shelf side.
        double landRate = landRise / landSpan;
        double shelfStart = 40.0 - landRate * shelfSpan;
        double e;
        if (c < 0.30) {
            e = -4500.0 / METRES_PER_E
                    + (700.0 / METRES_PER_E) * fbm(seed, xBlocks, zBlocks, 6_000.0, 3,
                    0x41c9e2d75a30b8f6L, 0.37);
        } else if (c < parameters.shelfBreakE()) {
            double t = (c - 0.30) / (parameters.shelfBreakE() - 0.30);
            e = (-4500.0 + (4500.0 + shelfStart) * smootherstep01(t)) / METRES_PER_E;
        } else if (c < parameters.coastE()) {
            double t = (c - parameters.shelfBreakE()) / shelfSpan;
            e = (shelfStart + (40.0 - shelfStart) * t) / METRES_PER_E;
        } else {
            double t = (c - parameters.coastE()) / landSpan;
            e = (40.0 + landRise * t) / METRES_PER_E;
        }

        // Interior relief: only well inside a continent, matching the reference's interior === 1.
        if (c > 0.5) {
            double landGate = smootherstep(0.50, 0.65, c);
            // Two broad octaves: the reference's interior highs are large soft patches. More octaves
            // added visible grain to the uplands without changing their large-scale shape.
            double plateauNoise = fbm(seed, xBlocks, zBlocks, parameters.plateauWaveBlocks(), 2,
                    0x7c1e4a93b5d2608fL, 0.29);
            double basinNoise = fbm(seed, xBlocks, zBlocks, parameters.plateauWaveBlocks() * 0.85, 1,
                    0x3a9d71c5e2f8046bL, -0.73);
            e += landGate * parameters.interiorPlateauE() * smootherstep(0.22, 0.42, plateauNoise);
            e -= landGate * parameters.interiorBasinE() * smootherstep(0.25, 0.50, -basinNoise);
        }

        // Medium detail (reference det term, planet.js.txt:329-331): broad roughening over all
        // terrain, somewhat stronger at sea where it textures the floor and shelf.
        //
        // One octave only, and small. Measured against the reference's own picture, the land's
        // mean neighbouring-pixel gradient was 11.5 with two octaves against 7.5 for the reference —
        // the extra octave is what made the interior read as sandpaper at map scale. The remaining
        // single octave gives broad undulation without per-pixel texture.
        double medium = fbm(seed, xBlocks, zBlocks, 3_400.0, 1, 0x24b81f6c3d97ae50L, 0.18);
        e += (c > 0.52 ? 90.0 : 180.0) / METRES_PER_E * medium;

        // Near-shore detail: fine noise that fades with depth/height away from sea level. This is the
        // term that shreds the coastline into bays and islets (reference coastDetail branch).
        double metres = e * METRES_PER_E;
        double near = Math.exp(-Math.abs(metres) / 500.0);
        double detail = fbm(seed, xBlocks, zBlocks, parameters.coastDetailWaveBlocks(), 2,
                0x5b3e79c1d204fa86L, -0.44);
        e += near * parameters.coastDetailE() * detail;

        return new Sample(c, e);
    }

    /** Stacked value noise with halving wavelengths, standing in for the reference's fbm3 calls. */
    private static double fbm(long seed, double xBlocks, double zBlocks, double wavelength,
                              int octaves, long salt, double rotation) {
        double sum = 0.0, weight = 1.0, total = 0.0;
        for (int octave = 0; octave < octaves; octave++) {
            sum += weight * valueNoise(seed, xBlocks, zBlocks, wavelength,
                    salt + 61 * octave, rotation + 0.31 * octave);
            total += weight;
            wavelength *= 0.5;
            weight *= 0.55;
        }
        return total > 0.0 ? sum / total : 0.0;
    }

    private static double valueNoise(long seed, double xBlocks, double zBlocks,
                                     double wavelength, long salt, double rotation) {
        double cos = Math.cos(rotation);
        double sin = Math.sin(rotation);
        double gridX = (xBlocks * cos - zBlocks * sin) / wavelength;
        double gridZ = (xBlocks * sin + zBlocks * cos) / wavelength;
        long x0 = (long) Math.floor(gridX);
        long z0 = (long) Math.floor(gridZ);
        double fx = fade(gridX - x0);
        double fz = fade(gridZ - z0);
        double v00 = lattice(seed, x0, z0, salt);
        double v10 = lattice(seed, x0 + 1, z0, salt);
        double v01 = lattice(seed, x0, z0 + 1, salt);
        double v11 = lattice(seed, x0 + 1, z0 + 1, salt);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
    }

    private static double lattice(long seed, long x, long z, long salt) {
        long h = seed ^ salt;
        h ^= mix64(x + 0x632be59bd9b4e019L);
        h ^= Long.rotateLeft(mix64(z + 0x8cb92baa3f3d8dd7L), 27);
        long bits = mix64(h);
        return 2.0 * ((bits >>> 11) / 9007199254740992.0) - 1.0;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double fade(double value) {
        return value * value * value * (value * (value * 6.0 - 15.0) + 10.0);
    }

    private static double smootherstep01(double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        return clamped * clamped * clamped * (clamped * (clamped * 6.0 - 15.0) + 10.0);
    }

    private static double smootherstep(double low, double high, double value) {
        return smootherstep01((value - low) / (high - low));
    }

    private static double lerp(double start, double end, double amount) {
        return start + (end - start) * amount;
    }
}
