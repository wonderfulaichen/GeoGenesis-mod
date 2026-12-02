package com.geogenesis.worldgen.terrain.v2;

import java.util.Locale;

/** Sanity check that every coordinate is covered by at least one group. */
public final class V2CoreCoverageCheck {
    private V2CoreCoverageCheck() {
    }

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        V2ContinentCoreField cores = new V2ContinentCoreField();
        double spacing = cores.parameters().groupSpacingBlocks();
        int n = 60;
        int uncovered = 0;
        double worst = Double.POSITIVE_INFINITY;
        for (int gz = 0; gz < n; gz++) {
            for (int gx = 0; gx < n; gx++) {
                double x = (gx - n / 2.0) * spacing / 3.0;
                double z = (gz - n / 2.0) * spacing / 3.0;
                V2ContinentCoreField.Sample s = cores.sample(seed, x, z);
                if (!Double.isFinite(s.margin())) {
                    uncovered++;
                    if (uncovered <= 3) {
                        System.out.printf(Locale.ROOT, "uncovered at (%.0f, %.0f) cores=%d%n",
                                x, z, s.coresConsidered());
                    }
                } else {
                    worst = Math.min(worst, s.margin());
                }
            }
        }
        System.out.printf(Locale.ROOT, "samples=%d uncovered=%d minFiniteMargin=%.3f%n",
                n * n, uncovered, worst);
        if (uncovered > 0) throw new AssertionError("some coordinates have no group coverage");
        System.out.println("V2CoreCoverageCheck PASS");
    }
}
