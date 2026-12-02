package com.geogenesis.worldgen.terrain.v2;

import java.util.Arrays;
import java.util.Locale;

/** Prints the continental-margin distribution over a multi-group region, for tuning. */
public final class V2CoreMarginProbe {
    private V2CoreMarginProbe() {
    }

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        V2ContinentCoreField cores = new V2ContinentCoreField();
        double span = cores.parameters().groupSpacingBlocks() * 6.0;
        double half = span * 0.5;
        int n = 400;
        double[] margins = new double[n * n];
        int land = 0;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (int gz = 0; gz < n; gz++) {
            for (int gx = 0; gx < n; gx++) {
                double x = -half + span * gx / (n - 1.0);
                double z = -half + span * gz / (n - 1.0);
                V2ContinentCoreField.Sample s = cores.sample(seed, x, z);
                margins[gz * n + gx] = s.margin();
                if (Double.isFinite(s.margin())) {
                    min = Math.min(min, s.margin());
                    max = Math.max(max, s.margin());
                }
                if (s.continental01() > 0.514) land++;
            }
        }
        double[] sorted = margins.clone();
        Arrays.sort(sorted);
        System.out.printf(Locale.ROOT,
                "span=%.0f samples=%d margin min=%.3f p5=%.3f p25=%.3f p50=%.3f p75=%.3f p95=%.3f max=%.3f%n",
                span, n * n, min,
                sorted[(int) (n * n * 0.05)], sorted[(int) (n * n * 0.25)],
                sorted[(int) (n * n * 0.50)], sorted[(int) (n * n * 0.75)],
                sorted[(int) (n * n * 0.95)], max);
        System.out.printf(Locale.ROOT,
                "land(c>0.514, margin>~0.05) = %.2f%%%n", land * 100.0 / (n * n));
        double spacing = cores.parameters().groupSpacingBlocks();
        System.out.printf(Locale.ROOT,
                "groupSpacing=%.0f coreRadius=%.0f..%.0f spread=%.0f cores=%d..%d%n",
                spacing, cores.parameters().coreRadiusMin(), cores.parameters().coreRadiusMax(),
                cores.parameters().clusterSpreadBlocks(),
                cores.parameters().coresMin(), cores.parameters().coresMax());
        // ASCII map of continental mass, to reveal the actual cluster shape rather than statistics.
        int cols = 72, rows = 36;
        StringBuilder art = new StringBuilder();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                double x = -span / 2.0 + span * c / (cols - 1.0);
                double z = -span / 2.0 + span * r / (rows - 1.0);
                double c01 = cores.sample(seed, x, z).continental01();
                art.append(c01 > 0.85 ? '#' : c01 > 0.55 ? '+' : c01 > 0.35 ? '.' : ' ');
            }
            art.append('\n');
        }
        System.out.println(art);
    }
}
