package com.geogenesis.worldgen.terrain.v2;

/** Continuous, plate-independent base-elevation candidate; it does not map to Minecraft Y. */
public final class V2BaseHeightField {
    public record Parameters(double mantleDensityIndex, double buoyancyReference,
                             double ePerBuoyancy) {
        public Parameters {
            if (!Double.isFinite(mantleDensityIndex)
                    || mantleDensityIndex <= V2CrustField.MAX_DENSITY
                    || !Double.isFinite(buoyancyReference)
                    || !(ePerBuoyancy > 0.0) || !Double.isFinite(ePerBuoyancy)) {
                throw new IllegalArgumentException("invalid base-height parameters");
            }
        }
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(1.0, 0.085, 2.5);

    public record Sample(double continental01, double maturityProxy01, double thicknessIndex,
                         double densityIndex, double buoyancyIndex, double crustE,
                         double backgroundE, double baseE) {
        public double channel(Channel channel) {
            return switch (channel) {
                case BUOYANCY -> buoyancyIndex;
                case CRUST_E -> crustE;
                case BACKGROUND_E -> backgroundE;
                case BASE_E -> baseE;
            };
        }
    }

    public enum Channel {
        BUOYANCY,
        CRUST_E,
        BACKGROUND_E,
        BASE_E
    }

    private final V2CrustField crust;
    private final V2BackgroundReliefField background;
    private final Parameters parameters;

    public V2BaseHeightField() {
        this(new V2CrustField(), new V2BackgroundReliefField(), DEFAULT_PARAMETERS);
    }

    public V2BaseHeightField(V2CrustField crust, V2BackgroundReliefField background,
                             Parameters parameters) {
        this.crust = java.util.Objects.requireNonNull(crust, "crust");
        this.background = java.util.Objects.requireNonNull(background, "background");
        this.parameters = java.util.Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public V2CrustField crustField() {
        return crust;
    }

    public V2BackgroundReliefField backgroundField() {
        return background;
    }

    public Sample sample(long seed, double xBlocks, double zBlocks) {
        V2CrustField.Sample properties = crust.sample(seed, xBlocks, zBlocks);
        double buoyancy = properties.thickness() * (parameters.mantleDensityIndex() - properties.density());
        double crustE = (buoyancy - parameters.buoyancyReference()) * parameters.ePerBuoyancy();
        double backgroundE = background.sample(seed, xBlocks, zBlocks);
        double baseE = crustE + backgroundE;
        return new Sample(properties.continental01(), properties.age01(), properties.thickness(),
                properties.density(), buoyancy, crustE, backgroundE, baseE);
    }

    public V2ScalarField channel(Channel channel) {
        java.util.Objects.requireNonNull(channel, "channel");
        return (seed, x, z) -> sample(seed, x, z).channel(channel);
    }
}
