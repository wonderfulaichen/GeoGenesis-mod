package com.geogenesis.worldgen.terrain;

/**
 * Continuous, plate-independent crust properties sampled at world coordinates.
 * The continental component is intentionally not the ContinentField distribution.
 */
public final class CrustPropertyField {

    private static final double[] CONTINENT_WAVELENGTHS = {12_000.0, 6_000.0, 3_000.0, 1_500.0};
    private static final double[] CONTINENT_WEIGHTS = {1.0, 0.5, 0.25, 0.125};
    private static final double[] AGE_WAVELENGTHS = {8_000.0, 4_000.0, 2_000.0};
    private static final double[] AGE_WEIGHTS = {1.0, 0.5, 0.25};

    private final SeededFbmField continentalField;
    private final SeededFbmField ageField;

    public CrustPropertyField(long seed) {
        continentalField = new SeededFbmField(seed, 7_401,
                CONTINENT_WAVELENGTHS, CONTINENT_WEIGHTS);
        ageField = new SeededFbmField(seed, 7_411, AGE_WAVELENGTHS, AGE_WEIGHTS);
    }

    public Sample sample(double x, double z) {
        double continental01 = smoothstep(-0.28, 0.28, continentalField.sample(x, z));
        double age01 = clamp01(0.5 + 0.5 * ageField.sample(x, z));
        double oceanThickness = 0.20 + 0.35 * age01;
        double oceanDensity = 0.62 + 0.30 * age01;
        double thickness = lerp(oceanThickness, 0.72, continental01);
        double density = lerp(oceanDensity, 0.48, continental01);
        return new Sample(continental01, age01, thickness, density);
    }

    public record Sample(double continental01, double age01, double thickness, double density) { }

    private static double smoothstep(double lo, double hi, double value) {
        double t = clamp01((value - lo) / (hi - lo));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : (value > 1.0 ? 1.0 : value);
    }
}
