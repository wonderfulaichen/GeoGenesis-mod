package com.geogenesis.worldgen.terrain.v2;

/**
 * Ridge-like relief modulation and domain warp for tectonic responses.
 *
 * <p>Both reference projects shape mountains in two ways that a plain analytic uplift profile
 * lacks. First, they multiply the uplift by a rough, ridged noise field that fades out over flat
 * ground. Second, they warp the sample coordinates by low-frequency noise before reading the
 * coarse grid, which is what keeps mountain belts from following straight plate boundaries.</p>
 *
 * <p>This class is deliberately separate from the response fields: it consumes an uplift
 * magnitude and returns a multiplicative factor near 1, and offers a coordinate warp. Callers
 * decide how to apply both, so the response formulas stay independent and testable.</p>
 */
public final class V2RoughnessField {
    /**
     * @param onsetE      uplift magnitude below which roughness is fully faded out
     * @param fullE       uplift magnitude at which roughness reaches full strength
     * @param strength    peak fractional swing, e.g. 0.45 means factor ranges 0.55..1.45
     * @param wavelengthBlocks base wavelength of the ridged component
     * @param octaves     number of ridged octaves
     * @param warpBlocks  peak coordinate displacement in blocks; 0 disables warping
     * @param warpWaveBlocks wavelength of the warp field
     */
    public record Parameters(double onsetE, double fullE, double strength,
                             double wavelengthBlocks, int octaves,
                             double warpBlocks, double warpWaveBlocks,
                             double baseWarpBlocks, double baseWarpWaveBlocks) {
        public Parameters {
            if (!(onsetE >= 0.0) || !Double.isFinite(onsetE)
                    || !(fullE > onsetE) || !Double.isFinite(fullE)
                    || !(strength >= 0.0) || !Double.isFinite(strength) || strength >= 1.0
                    || !(wavelengthBlocks > 0.0) || !Double.isFinite(wavelengthBlocks)
                    || octaves < 1 || octaves > 8
                    || !(warpBlocks >= 0.0) || !Double.isFinite(warpBlocks)
                    || !(warpWaveBlocks > 0.0) || !Double.isFinite(warpWaveBlocks)
                    || !(baseWarpBlocks >= 0.0) || !Double.isFinite(baseWarpBlocks)
                    || !(baseWarpWaveBlocks > 0.0) || !Double.isFinite(baseWarpWaveBlocks)) {
                throw new IllegalArgumentException("invalid roughness parameters");
            }
        }

        /** Warp disabled for both the base and the responses. */
        public Parameters(double onsetE, double fullE, double strength,
                          double wavelengthBlocks, int octaves,
                          double warpBlocks, double warpWaveBlocks) {
            this(onsetE, fullE, strength, wavelengthBlocks, octaves, warpBlocks, warpWaveBlocks,
                    0.0, 1_000.0);
        }
    }

    /**
     * Defaults tuned to the composite preview's uplift scale. Roughness starts fading in around
     * 0.02 e and is full by 0.12 e. The warp displaces up to ~700 blocks on a 5 km wavelength, which
     * bends a plate boundary by about a fifth of its own spacing without moving it off the plate.
     * The ridge wavelength is deliberately far shorter than a plate spacing (3200 blocks): a
     * mountain belt several hundred blocks wide has to show several crests across it, otherwise the
     * roughness only tilts the whole belt instead of giving it folds. These are candidate values,
     * not geophysical measurements.
     */
    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            0.03, 0.80, 0.45, 620.0, 4, 700.0, 5_000.0,
            900.0, 12_000.0);

    private static final double MAX_EXACT_COORDINATE = 1L << 52;
    private final Parameters parameters;

    public V2RoughnessField() {
        this(DEFAULT_PARAMETERS);
    }

    public V2RoughnessField(Parameters parameters) {
        this.parameters = java.util.Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    /**
     * Warps a world coordinate for <b>base elevation</b> lookups.
     *
     * <p>The reference warps the coordinate before reading its coarse base grid
     * (<code>planet.js.txt:322-324</code>) with three stacked octaves at roughly 11/29/75 relative
     * frequency. That warp is what keeps its coastlines and interior contours off the coarse lattice;
     * a plain bilinear read leaves the lattice's straight edges in the shape, which is why a base that
     * is otherwise correct still shows visibly straight coast segments.</p>
     */
    public double[] warpBase(long seed, double xBlocks, double zBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        double amplitude = parameters.baseWarpBlocks();
        if (!(amplitude > 0.0)) return new double[]{xBlocks, zBlocks};
        double w = parameters.baseWarpWaveBlocks();
        // Three octaves: the coarse one bends whole coastlines, the finer ones only roughen the
        // remaining straight runs. Wavelengths stay well above a map cell so the result is a bent
        // outline rather than a speckled fringe.
        double wx = smoothNoise(seed, xBlocks, zBlocks, w, 0x51a3c7e92d6b4f08L) * 0.75
                + smoothNoise(seed, xBlocks, zBlocks, w * 0.45, 0x8f2d61b4a7c93e05L) * 0.25;
        double wz = smoothNoise(seed, xBlocks, zBlocks, w, 0x6b1e94c3f5a2708dL) * 0.75
                + smoothNoise(seed, xBlocks, zBlocks, w * 0.45, 0xa4d07f2c8e1b6359L) * 0.25;
        return new double[]{xBlocks + wx * amplitude, zBlocks + wz * amplitude};
    }

    /**
     * Warps a world coordinate so that tectonic responses read along a bent line instead of a
     * straight plate boundary.
     *
     * <p>Returns the undisplaced coordinate when {@code warpBlocks} is zero, so callers can treat
     * warping as always-on and still reproduce unwarped output exactly.</p>
     */
    public double[] warp(long seed, double xBlocks, double zBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        double amplitude = parameters.warpBlocks();
        if (!(amplitude > 0.0)) return new double[]{xBlocks, zBlocks};
        double wavelength = parameters.warpWaveBlocks();
        // Two independent low-frequency fields, offset so x and z do not shift in lockstep.
        double offsetX = smoothNoise(seed, xBlocks, zBlocks, wavelength, 0x2f8a1c3d5e7b9041L) * amplitude;
        double offsetZ = smoothNoise(seed, xBlocks, zBlocks, wavelength, 0x7c4e2a9b1d6f3085L) * amplitude;
        return new double[]{xBlocks + offsetX, zBlocks + offsetZ};
    }

    /** Smooth signed value noise in [-1, 1], used for warping rather than ridge shaping. */
    private static double smoothNoise(long seed, double xBlocks, double zBlocks,
                                      double wavelength, long salt) {
        double gridX = xBlocks / wavelength;
        double gridZ = zBlocks / wavelength;
        long x0 = floorGrid(gridX);
        long z0 = floorGrid(gridZ);
        double fx = fade(gridX - x0);
        double fz = fade(gridZ - z0);
        double v00 = lattice(seed, x0, z0, salt);
        double v10 = lattice(seed, x0 + 1, z0, salt);
        double v01 = lattice(seed, x0, z0 + 1, salt);
        double v11 = lattice(seed, x0 + 1, z0 + 1, salt);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
    }

    /**
     * Multiplicative relief factor for a given tectonic uplift magnitude.
     *
     * @param upliftMagnitude absolute uplift in e units; roughness fades to zero on flat ground
     * @return factor that is exactly 1.0 where no uplift exists
     */
    public double factor(long seed, double xBlocks, double zBlocks, double upliftMagnitude) {
        requireCoordinates(xBlocks, zBlocks);
        double magnitude = Math.abs(upliftMagnitude);
        double activation = activation(magnitude);
        if (activation <= 0.0) return 1.0;
        double ridged = ridgedNoise(seed, xBlocks, zBlocks);
        return 1.0 + parameters.strength() * activation * ridged;
    }

    /** Smooth 0..1 ramp: no roughness on flat ground, full roughness on real uplift. */
    public double activation(double upliftMagnitude) {
        double magnitude = Math.abs(upliftMagnitude);
        if (!(parameters.fullE() > parameters.onsetE())) return 0.0;
        double t = (magnitude - parameters.onsetE()) / (parameters.fullE() - parameters.onsetE());
        if (!(t > 0.0)) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    /** Signed ridged noise in [-1, 1], summing octaves with decreasing weight. */
    private double ridgedNoise(long seed, double xBlocks, double zBlocks) {
        double wavelength = parameters.wavelengthBlocks();
        double sum = 0.0, weight = 1.0, total = 0.0;
        for (int octave = 0; octave < parameters.octaves(); octave++) {
            double ridge = valueRidge(seed, xBlocks, zBlocks, wavelength, octave);
            sum += weight * ridge;
            total += weight;
            wavelength *= 0.5;
            weight *= 0.5;
        }
        return total > 0.0 ? sum / total : 0.0;
    }

    /** A single octave shaped like a ridge: absolute value of signed noise folds the profile. */
    private static double valueRidge(long seed, double xBlocks, double zBlocks,
                                     double wavelength, int octave) {
        double rotation = 0.61 + octave * 0.37;
        double cos = Math.cos(rotation), sin = Math.sin(rotation);
        double gridX = (xBlocks * cos - zBlocks * sin) / wavelength;
        double gridZ = (xBlocks * sin + zBlocks * cos) / wavelength;
        long x0 = floorGrid(gridX);
        long z0 = floorGrid(gridZ);
        double fx = fade(gridX - x0);
        double fz = fade(gridZ - z0);
        long salt = 0x5f3564952b7c9a11L + octave * 0x9e3779b97f4a7c15L;
        double v00 = lattice(seed, x0, z0, salt);
        double v10 = lattice(seed, x0 + 1, z0, salt);
        double v01 = lattice(seed, x0, z0 + 1, salt);
        double v11 = lattice(seed, x0 + 1, z0 + 1, salt);
        double value = lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
        // Ridge transform: 1 - |v| has a crest at v = 0 and valleys at |v| = 1, giving sharp
        // mountain crests instead of rounded blobs. Mapped back to [-1, 1] and bias-corrected so
        // the mean stays near zero and roughness does not systematically raise terrain.
        double ridge = 1.0 - 2.0 * Math.abs(value);
        return ridge * ridge * 2.0 - 1.0;
    }

    private static double lattice(long seed, long x, long z, long salt) {
        long hash = mix64(seed ^ salt ^ mix64(x + 0x632be59bd9b4e019L)
                ^ Long.rotateLeft(mix64(z + 0x8cb92baa3f3d8dd7L), 27));
        double unit = (double) (hash >>> 11) / 9007199254740992.0;
        return 2.0 * unit - 1.0;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static long floorGrid(double value) {
        if (!Double.isFinite(value) || value < -MAX_EXACT_COORDINATE + 2.0
                || value > MAX_EXACT_COORDINATE - 2.0) {
            throw new IllegalArgumentException("coordinate exceeds exact roughness-field range");
        }
        return (long) Math.floor(value);
    }

    private static double fade(double value) {
        return value * value * value * (value * (value * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(double start, double end, double amount) {
        return start + (end - start) * amount;
    }

    private static void requireCoordinates(double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
    }
}
