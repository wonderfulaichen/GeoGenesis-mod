package com.geogenesis.worldgen.terrain.v2;

import java.util.Objects;

/** Stable plate-owned crust composition candidates; not calibrated geological properties. */
public final class V2PlateCrustField {
    public record Parameters(double regionalWavelengthBlocks, double continentalThreshold,
                             double plateBiasAmplitude, double continentalVariation, double oceanicBaseMin,
                             double oceanicBaseMax, double continentalBaseMin,
                             double continentalBaseMax) {
        public Parameters {
            if (!(regionalWavelengthBlocks > 0.0) || !Double.isFinite(regionalWavelengthBlocks)
                    || !Double.isFinite(continentalThreshold) || continentalThreshold <= 0.0
                    || continentalThreshold >= 1.0 || !Double.isFinite(plateBiasAmplitude)
                    || plateBiasAmplitude < 0.0 || plateBiasAmplitude > 0.25
                    || !Double.isFinite(continentalVariation) || continentalVariation < 0.0
                    || continentalVariation > 0.25 || !validRange(oceanicBaseMin, oceanicBaseMax)
                    || !validRange(continentalBaseMin, continentalBaseMax)
                    || oceanicBaseMax + continentalVariation >= continentalThreshold
                    || continentalBaseMin - continentalVariation <= continentalThreshold) {
                throw new IllegalArgumentException("invalid plate-crust parameters");
            }
        }

        private static boolean validRange(double min, double max) {
            return Double.isFinite(min) && Double.isFinite(max) && min >= 0.0 && max <= 1.0 && max > min;
        }
    }

    public record Sample(double plateBase01, double continental01, boolean continental) {
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            12_800.0, 0.5, 0.12, 0.08, 0.12, 0.34, 0.66, 0.88);
    private static final long CONTINENTAL_SALT = 0x706c617465637275L;
    private static final long VALUE_SALT = 0x637275737476616cL;
    private final Parameters parameters;
    private final V2CrustField localVariation;

    public V2PlateCrustField() {
        this(DEFAULT_PARAMETERS, new V2CrustField());
    }

    public V2PlateCrustField(Parameters parameters, V2CrustField localVariation) {
        this.parameters = Objects.requireNonNull(parameters, "parameters");
        this.localVariation = Objects.requireNonNull(localVariation, "localVariation");
    }

    public Parameters parameters() {
        return parameters;
    }

    public V2CrustField localVariationField() {
        return localVariation;
    }

    public Sample plateSample(long seed, PlateCandidate plate) {
        Objects.requireNonNull(plate, "plate");
        long identity = mix64(seed ^ V2PlateField.cellId(plate.cellX(), plate.cellZ()));
        double regional = localVariation.continentalAtWavelength(seed, plate.seedX(), plate.seedZ(),
                parameters.regionalWavelengthBlocks());
        double plateBias = (2.0 * unit(mix64(identity ^ CONTINENTAL_SALT)) - 1.0)
                * parameters.plateBiasAmplitude();
        boolean continental = clamp01(regional + plateBias) >= parameters.continentalThreshold();
        double min = continental ? parameters.continentalBaseMin() : parameters.oceanicBaseMin();
        double max = continental ? parameters.continentalBaseMax() : parameters.oceanicBaseMax();
        double base = min + (max - min) * unit(mix64(identity ^ VALUE_SALT));
        return new Sample(base, base, continental);
    }

    public Sample sample(long seed, PlateCandidate plate, double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
        Sample stable = plateSample(seed, plate);
        double local = localVariation.sample(seed, xBlocks, zBlocks).continental01() - 0.5;
        double value = clamp01(stable.plateBase01() + local * 2.0 * parameters.continentalVariation());
        value = stable.continental()
                ? Math.max(parameters.continentalThreshold(), value)
                : Math.min(parameters.continentalThreshold(), value);
        return new Sample(stable.plateBase01(), value, stable.continental());
    }

    public Sample sample(long seed, PlateCandidate plate) {
        return sample(seed, plate, plate.seedX(), plate.seedZ());
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double unit(long value) {
        return (value >>> 11) * 0x1.0p-53;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
