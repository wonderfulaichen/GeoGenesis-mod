package com.geogenesis.worldgen.terrain.morph;

import java.util.Arrays;
import java.util.Locale;

/** Measures unchanged recipe output ranges through the production MorphKernel. */
public final class MorphEntryRangeProbe {
    private static final int DEFAULT_SAMPLES = 8_192;
    private static final double COORDINATE_SPAN = 120_000.0;

    private MorphEntryRangeProbe() { }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        int samples = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_SAMPLES;
        if (samples < 256) throw new IllegalArgumentException("samples must be >= 256");
        long seed = MorphCatalog.CANONICAL_SEED;
        MorphCatalog catalog = new MorphCatalog(seed);
        MorphKernel kernel = new MorphKernel(MorphLandRecipe.all(catalog), seed, true);
        System.out.println("entry,id,min,p01,p50,p99,max,source=e(GROUND+covered*SPAN)");
        for (int entry = 0; entry < MorphCatalog.ENTRY_COUNT; entry++) {
            double[] output = sampleEntry(kernel, entry, samples, seed);
            Arrays.sort(output);
            System.out.printf(Locale.ROOT, "%d,%s,%.8f,%.8f,%.8f,%.8f,%.8f%n",
                    entry, catalog.entry(entry).id(), output[0], percentile(output, 0.01),
                    percentile(output, 0.50), percentile(output, 0.99), output[output.length - 1]);
        }
    }

    private static double[] sampleEntry(MorphKernel kernel, int entry, int samples, long seed) {
        double[] out = new double[samples];
        double[] weights = new double[MorphCatalog.ENTRY_COUNT];
        weights[entry] = 1.0;
        long state = seed ^ (0x9E3779B97F4A7C15L * (entry + 1L));
        for (int i = 0; i < samples; i++) {
            state = mix(state + i * 0x632BE59BD9B4E019L);
            double x = unit(state) * COORDINATE_SPAN - COORDINATE_SPAN * 0.5;
            state = mix(state + 0x94D049BB133111EBL);
            double z = unit(state) * COORDINATE_SPAN - COORDINATE_SPAN * 0.5;
            double covered = kernel.sampleLand(x, z, weights);
            out[i] = Math.max(MorphScale.GROUND_E + covered * MorphScale.E_SPAN, 0.0);
        }
        return out;
    }

    private static double percentile(double[] sorted, double p) {
        double rank = p * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(sorted.length - 1, lo + 1);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
    }

    private static double unit(long value) {
        return (value >>> 11) * 0x1.0p-53;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
