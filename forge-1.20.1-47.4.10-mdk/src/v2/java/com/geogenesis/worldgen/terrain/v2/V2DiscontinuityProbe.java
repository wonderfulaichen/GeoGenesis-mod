package com.geogenesis.worldgen.terrain.v2;

import java.util.Locale;

/** Walks a short line across a reported discontinuity and prints each step's crust value. */
public final class V2DiscontinuityProbe {
    private V2DiscontinuityProbe() {
    }

    public static void main(String[] args) {
        long seed = 12345L;
        double bpp = 80.0;
        int x0 = 250, z0 = 277;
        V2ContinentCoreField cores = new V2ContinentCoreField();
        V2BandedBaseField base = new V2BandedBaseField(cores, V2BandedBaseField.DEFAULT_PARAMETERS);
        System.out.println("x  crust  margin  continuous01  height(m)");
        for (int dx = -3; dx <= 3; dx++) {
            double wx = (x0 + dx) * bpp;
            double wz = z0 * bpp;
            V2ContinentCoreField.Sample c = cores.sample(seed, wx, wz);
            V2BandedBaseField.Sample b = base.sample(seed, wx, wz);
            System.out.printf(Locale.ROOT, "%d  %.4f  %.4f  %.4f  %.0f%n",
                    x0 + dx, c.continental01(), c.margin(), c.continental01(),
                    b.baseE() * V2BandedBaseField.METRES_PER_E);
        }
        System.out.println();
        System.out.println("same line, stepping 1 block instead of 80:");
        for (int dx = -3; dx <= 3; dx++) {
            double wx = x0 * bpp + dx;
            double wz = z0 * bpp;
            V2ContinentCoreField.Sample c = cores.sample(seed, wx, wz);
            V2BandedBaseField.Sample b = base.sample(seed, wx, wz);
            System.out.printf(Locale.ROOT, "%.0f  crust=%.4f  h=%.0f%n",
                    wx, c.continental01(), b.baseE() * V2BandedBaseField.METRES_PER_E);
        }
    }
}
