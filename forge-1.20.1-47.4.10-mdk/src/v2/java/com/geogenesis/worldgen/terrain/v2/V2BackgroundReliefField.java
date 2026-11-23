package com.geogenesis.worldgen.terrain.v2;

/** Deterministic, zero-centred background relief in abstract elevation units. */
public final class V2BackgroundReliefField {
    public record Parameters(double longWaveBlocks, double regionalWaveBlocks,
                             double localWaveBlocks, double detailWaveBlocks,
                             double amplitudeE) {
        public Parameters {
            if (!positiveFinite(longWaveBlocks) || !positiveFinite(regionalWaveBlocks)
                    || !positiveFinite(localWaveBlocks) || !positiveFinite(detailWaveBlocks)
                    || !positiveFinite(amplitudeE)) {
                throw new IllegalArgumentException("background wavelengths and amplitude must be finite and positive");
            }
        }
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            16_000.0, 8_000.0, 4_000.0, 2_000.0, 0.10);

    private static final double MAX_EXACT_COORDINATE = 1L << 52;
    private final Parameters parameters;

    public V2BackgroundReliefField() {
        this(DEFAULT_PARAMETERS);
    }

    public V2BackgroundReliefField(Parameters parameters) {
        this.parameters = java.util.Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public double sample(long seed, double xBlocks, double zBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        double sum = 0.0;
        sum += 1.0 * valueNoise(seed, xBlocks, zBlocks, parameters.longWaveBlocks(),
                0x3c79ac492ba7b653L, 0.19);
        sum += 0.5 * valueNoise(seed, xBlocks, zBlocks, parameters.regionalWaveBlocks(),
                0x1c69b3f74ac4ae35L, -0.47);
        sum += 0.25 * valueNoise(seed, xBlocks, zBlocks, parameters.localWaveBlocks(),
                0x9e6c63d0676a9a99L, 0.73);
        sum += 0.125 * valueNoise(seed, xBlocks, zBlocks, parameters.detailWaveBlocks(),
                0xc2b2ae3d27d4eb4fL, -0.91);
        return parameters.amplitudeE() * sum / 1.875;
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
        double v00 = lattice(seed, x0, z0, salt);
        double v10 = lattice(seed, x0 + 1, z0, salt);
        double v01 = lattice(seed, x0, z0 + 1, salt);
        double v11 = lattice(seed, x0 + 1, z0 + 1, salt);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
    }

    private static double lattice(long seed, long x, long z, long salt) {
        long hash = mix64(seed ^ salt ^ mix64(x + 0x632be59bd9b4e019L)
                ^ Long.rotateLeft(mix64(z + 0x8cb92baa3f3d8dd7L), 27));
        return 2.0 * ((hash >>> 11) * 0x1.0p-53) - 1.0;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static long floorGrid(double value) {
        if (!Double.isFinite(value) || value < -MAX_EXACT_COORDINATE + 2.0
                || value > MAX_EXACT_COORDINATE - 2.0) {
            throw new IllegalArgumentException("coordinate exceeds exact background-field range");
        }
        return (long) Math.floor(value);
    }

    private static double fade(double value) {
        return value * value * value * (value * (value * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(double start, double end, double amount) {
        return start + (end - start) * amount;
    }

    private static boolean positiveFinite(double value) {
        return value > 0.0 && Double.isFinite(value);
    }

    private static void requireCoordinates(double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
    }
}
