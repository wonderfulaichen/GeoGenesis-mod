package com.geogenesis.worldgen.terrain.v2;

import java.util.Arrays;
import java.util.Locale;

/**
 * Prints the distribution of continental mass and resulting land height over a multi-group region.
 *
 * <p>Used to calibrate the banded base against the reference's own land distribution: the reference
 * is about half green lowland and half brown upland, so the crust-value percentiles that fall in
 * each band are the numbers to check, not just the land fraction.</p>
 */
public final class V2BandProbe {
    private V2BandProbe() {
    }

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        double threshold = args.length > 1
                ? Double.parseDouble(args[1])
                : V2ContinentCoreField.DEFAULT_PARAMETERS.seaThreshold();
        V2ContinentCoreField.Parameters cp = V2ContinentCoreField.DEFAULT_PARAMETERS;
        cp = new V2ContinentCoreField.Parameters(cp.groupSpacingBlocks(), cp.groupChance(),
                cp.groupJitterFraction(), cp.coresMin(), cp.coresMax(), cp.clusterSpreadBlocks(),
                cp.coreRadiusMin(), cp.coreRadiusMax(), cp.microChance(), cp.microRadiusBlocks(),
                cp.channelDepth(), cp.channelWidth(), cp.coastAmplitude(), cp.coastWaveBlocks(),
                threshold, cp.minGroupScale(), cp.maxGroupScale(), cp.superClusterBoost(),
                cp.hubWaveBlocks(), cp.chainChance(), cp.chainLengthMin(), cp.chainLengthMax());
        V2ContinentCoreField cores = new V2ContinentCoreField(cp);
        V2BandedBaseField base = new V2BandedBaseField(cores, V2BandedBaseField.DEFAULT_PARAMETERS);
        System.out.printf(Locale.ROOT, "seaThreshold=%.2f%n", threshold);
        double span = cores.parameters().groupSpacingBlocks() * 5.0;
        int n = 700;
        double[] crust = new double[n * n];
        double[] heights = new double[n * n];
        int land = 0;
        for (int gz = 0; gz < n; gz++) {
            for (int gx = 0; gx < n; gx++) {
                double x = -span / 2.0 + span * gx / (n - 1.0);
                double z = -span / 2.0 + span * gz / (n - 1.0);
                V2BandedBaseField.Sample s = base.sample(seed, x, z);
                int i = gz * n + gx;
                crust[i] = s.crustValue();
                heights[i] = s.baseE();
                if (s.baseE() > 0.0) land++;
            }
        }
        double[] landCrust = new double[land];
        int k = 0;
        for (int i = 0; i < crust.length; i++) if (heights[i] > 0.0) landCrust[k++] = crust[i];
        Arrays.sort(landCrust);
        System.out.printf(Locale.ROOT, "land=%.2f%% of %d samples%n", land * 100.0 / (n * n), n * n);
        System.out.printf(Locale.ROOT,
                "land crust: p5=%.3f p25=%.3f p50=%.3f p75=%.3f p95=%.3f max=%.3f%n",
                pct(landCrust, 0.05), pct(landCrust, 0.25), pct(landCrust, 0.50),
                pct(landCrust, 0.75), pct(landCrust, 0.95), landCrust[landCrust.length - 1]);
        // Band occupancy in reference metres.
        double[] landH = new double[land];
        k = 0;
        for (double h : heights) if (h > 0.0) landH[k++] = h * V2BandedBaseField.METRES_PER_E;
        Arrays.sort(landH);
        double green = 0, brown = 0, white = 0;
        for (double h : landH) {
            if (h < 5.0) { /* beach */ } else if (h < 500.0) green++;
            else if (h < 1500.0) brown++;
            else white++;
        }
        System.out.printf(Locale.ROOT,
                "of land: beach+green(<500m)=%.1f%% brown(500-1500m)=%.1f%% high(>1500m)=%.1f%%%n",
                green * 100.0 / land, brown * 100.0 / land, white * 100.0 / land);
        System.out.printf(Locale.ROOT, "land height metres: p50=%.0f p90=%.0f p99=%.0f max=%.0f%n",
                pct(landH, 0.50), pct(landH, 0.90), pct(landH, 0.99), landH[landH.length - 1]);
        System.out.println("reference target: ~51% green, ~46% brown, ~3% white");

        // Per-cell land fraction: a cell that hosts a group should be clearly different from one
        // that does not, and every cell should be similar if the lattice is uniform.
        double spacing = cores.parameters().groupSpacingBlocks();
        System.out.println("per-cell land fraction (3×3 cells around origin):");
        System.out.println("group centres per cell:");
        for (long cz = -1; cz <= 1; cz++) {
            StringBuilder row = new StringBuilder();
            for (long cx = -1; cx <= 1; cx++) {
                double[] centre = cores.nearestGroupCentre(seed, (cx + 0.5) * spacing,
                        (cz + 0.5) * spacing);
                row.append(String.format(Locale.ROOT, "(%.0f,%.0f) ", centre[0], centre[1]));
            }
            System.out.println("  " + row);
        }
        for (long cz = -1; cz <= 1; cz++) {
            StringBuilder row = new StringBuilder();
            for (long cx = -1; cx <= 1; cx++) {
                long c = 0, t = 0;
                for (int s = 0; s < 24; s++) {
                    for (int q = 0; q < 24; q++) {
                        double x = (cx + (q + 0.5) / 24.0) * spacing;
                        double z = (cz + (s + 0.5) / 24.0) * spacing;
                        if (base.sample(seed, x, z).baseE() > 0.0) c++;
                        t++;
                    }
                }
                row.append(String.format(Locale.ROOT, "%5.1f%% ", c * 100.0 / t));
            }
            System.out.println("  " + row);
        }
    }

    private static double pct(double[] sorted, double f) {
        if (sorted.length == 0) return 0.0;
        return sorted[(int) Math.min(sorted.length - 1L, Math.round(f * (sorted.length - 1)))];
    }
}
