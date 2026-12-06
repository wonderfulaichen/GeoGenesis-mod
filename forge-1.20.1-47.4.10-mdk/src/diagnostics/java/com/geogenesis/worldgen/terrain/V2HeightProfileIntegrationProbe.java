package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseWorldSettings;
import com.geogenesis.worldgen.core.BaseWorldSampler;

/** Confirms a v2-512 profile selects the V2 base and keeps sampled heights in contract. */
public final class V2HeightProfileIntegrationProbe {
    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) {
        HeightProfile profile = HeightProfile.v2();
        BaseWorldSampler sampler = new BaseWorldSampler(SEED, TerrainParams.defaults(), profile,
                BaseWorldSettings.defaults());
        if (!sampler.usesV2BaseProvider()) {
            throw new AssertionError("v2-512 did not select V2 base provider");
        }
        double[] points = {-12000, -6000, 0, 6000, 12000};
        for (double x : points) {
            for (double z : points) {
                double y = sampler.height(x, z);
                if (!Double.isFinite(y) || y < 20.0 || y > 400.0) {
                    throw new AssertionError("height outside v2-512 surface bounds at " + x + "," + z + ": " + y);
                }
            }
        }
        System.out.println("PASS V2HeightProfileIntegrationProbe: V2 provider, 25 samples within [20,400]");
    }

    private V2HeightProfileIntegrationProbe() { }
}
