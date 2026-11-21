package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.noise.Frequency;
import com.geogenesis.worldgen.noise.Noise;
import com.geogenesis.worldgen.noise.Noises;
import com.geogenesis.worldgen.noise.Simplex;

/** Small immutable multi-octave field built from the project's seeded noise primitives. */
final class SeededFbmField {

    private final Noise[] octaves;
    private final double[] weights;
    private final double weightSum;

    SeededFbmField(long seed, int seedOffset, double[] wavelengths, double[] octaveWeights) {
        if (wavelengths.length == 0 || wavelengths.length != octaveWeights.length) {
            throw new IllegalArgumentException("wavelength/weight mismatch");
        }
        this.octaves = new Noise[wavelengths.length];
        this.weights = octaveWeights.clone();
        double sum = 0.0;
        for (int i = 0; i < wavelengths.length; i++) {
            if (!(wavelengths[i] > 0.0) || !(weights[i] >= 0.0)) {
                throw new IllegalArgumentException("invalid octave");
            }
            octaves[i] = new Frequency(new Simplex(seedOffset + i), 1.0 / wavelengths[i]);
            Noises.seedAll(octaves[i], seed, 0);
            sum += weights[i];
        }
        if (!(sum > 0.0)) throw new IllegalArgumentException("empty octave weights");
        this.weightSum = sum;
    }

    double sample(double x, double z) {
        double value = 0.0;
        for (int i = 0; i < octaves.length; i++) {
            value += weights[i] * octaves[i].compute(x, z);
        }
        return value / weightSum;
    }
}
