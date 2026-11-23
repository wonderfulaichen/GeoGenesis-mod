package com.geogenesis.worldgen.terrain.v2;

/** Fields used only to verify preview and coordinate plumbing; none is a terrain model. */
public final class V2FieldSamples {
    private V2FieldSamples() {
    }

    /** A coordinate-coded calibration surface with a discontinuity-free color range. */
    public static final V2ScalarField CALIBRATION = (seed, x, z) -> {
        double a = Math.sin((x + offset(seed)) * 0.017);
        double b = Math.cos((z - offset(seed)) * 0.013);
        return 0.5 + 0.25 * a + 0.25 * b;
    };

    private static double offset(long seed) {
        long mixed = seed ^ (seed >>> 30);
        mixed *= 0xbf58476d1ce4e5b9L;
        mixed ^= mixed >>> 27;
        return (mixed & 0xffffL) / 65535.0 * 4096.0;
    }
}
