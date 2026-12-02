package com.geogenesis.worldgen.terrain.v2;

import java.util.Locale;

/**
 * Prints the same noise samples that <code>build/v2-preview/ref/noise_check.cjs</code> prints from
 * the reference's <code>_noise.cjs</code>, so the two implementations can be compared digit by
 * digit. A mismatch here would poison every downstream comparison, so it is checked first.
 */
public final class V2NoiseParityProbe {
    private V2NoiseParityProbe() {
    }

    public static void main(String[] args) {
        V2ReferencePlanet.Simplex3 simplex = new V2ReferencePlanet.Simplex3(12359L);
        double[][] points = {{0.5, 0.5, 0.5}, {0.1, 0.2, 0.3}, {-0.7, 0.4, 0.1}, {0.9, -0.2, 0.6}};
        for (double[] point : points) {
            System.out.printf(Locale.ROOT, "S %.12f%n",
                    simplex.noise(point[0], point[1], point[2]));
        }
        V2ReferencePlanet.Mulberry32 random = new V2ReferencePlanet.Mulberry32(12359L);
        StringBuilder line = new StringBuilder("M ");
        for (int i = 0; i < 6; i++) {
            if (i > 0) line.append(' ');
            line.append(String.format(Locale.ROOT, "%.12f", random.next()));
        }
        System.out.println(line);
        System.out.printf(Locale.ROOT, "F %.12f%n",
                fbm(simplex, 0.5 * 2.6, 0.5 * 2.6, 0.5 * 2.6, 6, 2.1, 0.55));
    }

    private static double fbm(V2ReferencePlanet.Simplex3 noise, double x, double y, double z,
                              int octaves, double lacunarity, double persistence) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise.noise(x * frequency, y * frequency, z * frequency);
            norm += amplitude;
            amplitude *= persistence;
            frequency *= lacunarity;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }
}
