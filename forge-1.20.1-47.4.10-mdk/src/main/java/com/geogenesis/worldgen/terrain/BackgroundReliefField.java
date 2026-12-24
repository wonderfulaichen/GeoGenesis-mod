package com.geogenesis.worldgen.terrain;

/** Seeded, multi-frequency background relief; it does not classify land or crust. */
public final class BackgroundReliefField {

    private static final double[] WAVELENGTHS = {16_000.0, 8_000.0, 4_000.0, 2_000.0};
    private static final double[] WEIGHTS = {1.0, 0.5, 0.25, 0.125};
    private static final double AMPLITUDE_E = TerrainScale.BACKGROUND_RELIEF_AMPLITUDE_E;

    private final SeededFbmField field;

    public BackgroundReliefField(long seed) {
        this.field = new SeededFbmField(seed, 7_301, WAVELENGTHS, WEIGHTS);
    }

    /** Returns an independent, zero-centred relief value in e units. */
    public double sample(double x, double z) {
        return AMPLITUDE_E * field.sample(x, z);
    }
}
