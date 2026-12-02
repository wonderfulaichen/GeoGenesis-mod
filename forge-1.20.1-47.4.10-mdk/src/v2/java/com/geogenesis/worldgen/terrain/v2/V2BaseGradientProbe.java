package com.geogenesis.worldgen.terrain.v2;

import java.util.Locale;

/** Measures how fast the base elevation changes between adjacent grid cells, by source. */
public final class V2BaseGradientProbe {
    private V2BaseGradientProbe() {
    }

    public static void main(String[] args) {
        long seed = 12345L;
        V2ContinentCoreField cores = new V2ContinentCoreField();
        V2BandedBaseField base = new V2BandedBaseField(cores, V2BandedBaseField.DEFAULT_PARAMETERS);
        int n = 600;
        double bpp = 80.0;
        double[] crust = new double[n * n];
        double[] heights = new double[n * n];
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                V2BandedBaseField.Sample s = base.sample(seed, x * bpp, z * bpp);
                crust[z * n + x] = s.crustValue();
                heights[z * n + x] = s.baseE() * V2BandedBaseField.METRES_PER_E;
            }
        }
        report("crust", crust, n, null);
        report("height(m)", heights, n, heights);

        // Locate the worst step and print what is around it, so the source term can be identified
        // rather than guessed at.
        double worst = -1.0;
        int worstIndex = -1;
        for (int z = 0; z < n - 1; z++) {
            for (int x = 0; x < n - 1; x++) {
                int i = z * n + x;
                if (heights[i] <= 0.0) continue;
                double g = (Math.abs(heights[i + 1] - heights[i])
                        + Math.abs(heights[i + n] - heights[i])) * 0.5;
                if (g > worst) {
                    worst = g;
                    worstIndex = i;
                }
            }
        }
        if (worstIndex >= 0) {
            int x = worstIndex % n, z = worstIndex / n;
            System.out.printf(Locale.ROOT,
                    "worst step %.0f m at cell (%d,%d): c=%.3f h=%.0f | right c=%.3f h=%.0f | down c=%.3f h=%.0f%n",
                    worst, x, z, crust[worstIndex], heights[worstIndex],
                    crust[worstIndex + 1], heights[worstIndex + 1],
                    crust[worstIndex + n], heights[worstIndex + n]);
        }
    }

    private static void report(String name, double[] values, int n, double[] landMask) {
        double total = 0.0;
        long count = 0;
        double p99Max = 0.0;
        double[] samples = new double[n * n];
        int k = 0;
        for (int z = 0; z < n - 1; z++) {
            for (int x = 0; x < n - 1; x++) {
                int i = z * n + x;
                if (landMask != null && landMask[i] <= 0.0) continue;
                double gx = Math.abs(values[i + 1] - values[i]);
                double gy = Math.abs(values[i + n] - values[i]);
                double g = (gx + gy) * 0.5;
                total += g;
                count++;
                samples[k++] = g;
            }
        }
        if (count == 0) {
            System.out.printf(Locale.ROOT, "%s: no land cells%n", name);
            return;
        }
        java.util.Arrays.sort(samples, 0, k);
        System.out.printf(Locale.ROOT,
                "%s: cells=%d mean=%.3f p50=%.3f p90=%.3f p99=%.3f max=%.3f%n",
                name, count, total / count,
                samples[k / 2], samples[k * 9 / 10], samples[k * 99 / 100], samples[k - 1]);
    }
}
