package com.geogenesis.worldgen.terrain.v2;

/**
 * Plate-independent, deterministic candidate fields for crustal composition and properties.
 *
 * <p>This class has no plate or height input. {@code continental01} describes a smooth
 * continental-to-oceanic crust composition, not a land/sea classification. {@code age01} is
 * only a provisional maturity proxy; it is not a calibrated oceanic age and is deliberately
 * not derived from plate seeds or plate-boundary distance. Thickness and density are
 * dimensionless candidate indices blended continuously from those two properties.</p>
 *
 * <p>The underlying value-noise field is sampled directly from absolute coordinates. Its
 * lattice values are independently hashed, and quintic interpolation makes the field and its
 * first two derivatives continuous at lattice boundaries. No global map, mutable random
 * stream, plate identity, or global statistic is consulted.</p>
 */
public final class V2CrustField {
    public enum Channel {
        CONTINENTAL,
        MATURITY,
        THICKNESS,
        DENSITY
    }

    /**
     * {@code age01} is a smooth maturity proxy, not a geological age in years. The other two
     * physical properties are dimensionless candidate indices, not SI values or heights.
     */
    public record Sample(double continental01, double age01, double thickness, double density) {
        public double channel(Channel channel) {
            return switch (channel) {
                case CONTINENTAL -> continental01;
                case MATURITY -> age01;
                case THICKNESS -> thickness;
                case DENSITY -> density;
            };
        }
    }

    public record Parameters(double continentLongWaveBlocks, double continentRegionalWaveBlocks,
                             double continentLocalWaveBlocks, double continentalLow, double continentalHigh,
                             double maturityLongWaveBlocks, double maturityRegionalWaveBlocks,
                             double maturityLocalWaveBlocks) {
        public Parameters {
            if (!(continentLongWaveBlocks > 0.0) || !(continentRegionalWaveBlocks > 0.0)
                    || !(continentLocalWaveBlocks > 0.0) || !(maturityLongWaveBlocks > 0.0)
                    || !(maturityRegionalWaveBlocks > 0.0) || !(maturityLocalWaveBlocks > 0.0)
                    || !Double.isFinite(continentLongWaveBlocks) || !Double.isFinite(continentRegionalWaveBlocks)
                    || !Double.isFinite(continentLocalWaveBlocks) || !Double.isFinite(maturityLongWaveBlocks)
                    || !Double.isFinite(maturityRegionalWaveBlocks) || !Double.isFinite(maturityLocalWaveBlocks)
                    || !Double.isFinite(continentalLow) || !Double.isFinite(continentalHigh)
                    || continentalLow < -1.0 || continentalHigh > 1.0 || continentalHigh <= continentalLow) {
                throw new IllegalArgumentException("invalid V2 crust-field parameters");
            }
        }
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            9_000.0, 4_500.0, 2_250.0, -0.52, 0.52,
            7_000.0, 3_500.0, 1_750.0);

    public static final double MIN_THICKNESS = 0.24;
    public static final double MAX_THICKNESS = 0.54;
    public static final double MIN_DENSITY = 0.64;
    public static final double MAX_DENSITY = 0.92;

    private static final double MAX_EXACT_COORDINATE = 1L << 52;
    private static final double CONTINENT_LONG_WEIGHT = 0.58;
    private static final double CONTINENT_REGIONAL_WEIGHT = 0.29;
    private static final double CONTINENT_LOCAL_WEIGHT = 0.13;
    private static final double MATURITY_LONG_WEIGHT = 0.56;
    private static final double MATURITY_REGIONAL_WEIGHT = 0.30;
    private static final double MATURITY_LOCAL_WEIGHT = 0.14;

    private final Parameters parameters;

    public V2CrustField() {
        this(DEFAULT_PARAMETERS);
    }

    public V2CrustField(Parameters parameters) {
        this.parameters = java.util.Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public double continentalAtWavelength(long seed, double xBlocks, double zBlocks, double wavelengthBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        if (!(wavelengthBlocks > 0.0) || !Double.isFinite(wavelengthBlocks)) {
            throw new IllegalArgumentException("wavelength must be finite and positive");
        }
        double raw = valueNoise(seed, xBlocks, zBlocks, wavelengthBlocks,
                0x2d358dccaa6c78a5L, 0.37);
        return clamp01(smootherstep(parameters.continentalLow(), parameters.continentalHigh(), raw));
    }

    public Sample sample(long seed, double xBlocks, double zBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        double continentalRaw = CONTINENT_LONG_WEIGHT * valueNoise(seed, xBlocks, zBlocks,
                parameters.continentLongWaveBlocks(), 0x2d358dccaa6c78a5L, 0.37)
                + CONTINENT_REGIONAL_WEIGHT * valueNoise(seed, xBlocks, zBlocks,
                parameters.continentRegionalWaveBlocks(), 0x8bb84b93962eacc9L, -0.51)
                + CONTINENT_LOCAL_WEIGHT * valueNoise(seed, xBlocks, zBlocks,
                parameters.continentLocalWaveBlocks(), 0x4f1bbcdc6762c3a5L, 0.83);
        double continental01 = clamp01(smootherstep(parameters.continentalLow(), parameters.continentalHigh(), continentalRaw));

        double maturityRaw = MATURITY_LONG_WEIGHT * valueNoise(seed, xBlocks, zBlocks,
                parameters.maturityLongWaveBlocks(), 0x9e3779b97f4a7c15L, -0.22)
                + MATURITY_REGIONAL_WEIGHT * valueNoise(seed, xBlocks, zBlocks,
                parameters.maturityRegionalWaveBlocks(), 0x632be59bd9b4e019L, 0.68)
                + MATURITY_LOCAL_WEIGHT * valueNoise(seed, xBlocks, zBlocks,
                parameters.maturityLocalWaveBlocks(), 0x94d049bb133111ebL, -0.91);
        double age01 = clamp01(0.5 + 0.5 * maturityRaw);

        double oceanicThickness = 0.24 + 0.10 * age01;
        double continentalThickness = 0.40 + 0.14 * age01;
        double oceanicDensity = 0.82 + 0.10 * age01;
        double continentalDensity = 0.64 + 0.08 * age01;
        double thickness = lerp(oceanicThickness, continentalThickness, continental01);
        double density = lerp(oceanicDensity, continentalDensity, continental01);
        return new Sample(continental01, age01, thickness, density);
    }

    public V2ScalarField channel(Channel channel) {
        java.util.Objects.requireNonNull(channel, "channel");
        return (seed, x, z) -> sample(seed, x, z).channel(channel);
    }

    private static double valueNoise(long seed, double xBlocks, double zBlocks,
                                     double wavelength, long salt, double rotation) {
        double cos = Math.cos(rotation);
        double sin = Math.sin(rotation);
        double gridX = (xBlocks * cos - zBlocks * sin) / wavelength;
        double gridZ = (xBlocks * sin + zBlocks * cos) / wavelength;
        long x0 = floorGrid(gridX);
        long z0 = floorGrid(gridZ);
        double fx = fade(gridX - x0);
        double fz = fade(gridZ - z0);
        double v00 = latticeValue(seed, x0, z0, salt);
        double v10 = latticeValue(seed, x0 + 1, z0, salt);
        double v01 = latticeValue(seed, x0, z0 + 1, salt);
        double v11 = latticeValue(seed, x0 + 1, z0 + 1, salt);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
    }

    private static double latticeValue(long seed, long x, long z, long salt) {
        long h = seed ^ salt;
        h ^= mix64(x + 0x632be59bd9b4e019L);
        h ^= Long.rotateLeft(mix64(z + 0x8cb92baa3f3d8dd7L), 27);
        long bits = mix64(h);
        return 2.0 * ((bits >>> 11) * 0x1.0p-53) - 1.0;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double fade(double value) {
        return value * value * value * (value * (value * 6.0 - 15.0) + 10.0);
    }

    private static double smootherstep(double low, double high, double value) {
        double t = clamp01((value - low) / (high - low));
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(double start, double end, double amount) {
        return start + (end - start) * amount;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static long floorGrid(double value) {
        if (!Double.isFinite(value) || value < -MAX_EXACT_COORDINATE + 2.0
                || value > MAX_EXACT_COORDINATE - 2.0) {
            throw new IllegalArgumentException("coordinate exceeds exact crust-field range");
        }
        return (long) Math.floor(value);
    }

    private static void requireCoordinates(double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
    }
}
