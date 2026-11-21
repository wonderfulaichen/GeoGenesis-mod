package com.geogenesis.worldgen.terrain;

/** Combines independent background relief with continuous lithosphere properties. */
public final class UnifiedBaseField {

    private final BackgroundReliefField background;
    private final CrustPropertyField crust;

    public UnifiedBaseField(long seed, TerrainParams params) {
        background = new BackgroundReliefField(seed);
        crust = new CrustPropertyField(seed, params);
    }

    public Sample sample(double x, double z) {
        CrustPropertyField.Sample properties = crust.sample(x, z);
        double h0 = background.sample(x, z);
        CrustField.BaseSample base = CrustField.base(properties, h0);
        return new Sample(properties, h0, base.crustE(), base.eBase());
    }

    public CrustPropertyField.Sample crustProperties(double x, double z) {
        return crust.sample(x, z);
    }

    public double backgroundRelief(double x, double z) {
        return background.sample(x, z);
    }

    public record Sample(CrustPropertyField.Sample properties, double backgroundE,
                         double crustE, double eBase) { }
}
