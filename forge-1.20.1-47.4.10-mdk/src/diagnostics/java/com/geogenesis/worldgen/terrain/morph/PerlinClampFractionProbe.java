package com.geogenesis.worldgen.terrain.morph;

import java.util.Locale;

/**
 * 诊断：统计 {@link MorphNoise.Perlin#compute} 的 {@code mapClamped} 平台占比。
 *
 * <p>背景：Perlin 用解析上界 {@code SIGNALS[octaves]} 归一化，实际八度和在波峰处
 * 会超过该上界 ⇒ {@code clamp} 把波峰压成<b>平台</b>；平台边界是原始八度和的等值线
 * （在阴影图上表现为细长“裂纹/接缝”）。本探针只读，不参与生产。</p>
 */
public final class PerlinClampFractionProbe {
    private PerlinClampFractionProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 500;
        double cx = args.length > 1 ? Double.parseDouble(args[1]) : 4520.0;
        double cz = args.length > 2 ? Double.parseDouble(args[2]) : 9868.0;
        double span = args.length > 3 ? Double.parseDouble(args[3]) : 500.0;
        float[] scales = {30f, 200f, 400f, 600f, 2250f};
        int[] octaves = {1, 2, 3, 4};
        System.out.println("scale,octaves,seed,fracAt0,fracAt1,fracClamped");
        for (float scale : scales) {
            for (int oc : octaves) {
                for (int seed = 1; seed <= 3; seed++) {
                    MorphNoise.Perlin perlin = MorphNoise.Perlin.ofScale(seed, scale, oc);
                    long at0 = 0, at1 = 0;
                    for (int j = 0; j < n; j++) {
                        double z = cz - span / 2 + span * j / (n - 1.0);
                        for (int i = 0; i < n; i++) {
                            double x = cx - span / 2 + span * i / (n - 1.0);
                            float v = perlin.compute((float) x, (float) z);
                            if (v == 0f) at0++;
                            else if (v == 1f) at1++;
                        }
                    }
                    double frac = (at0 + at1) / (double) ((long) n * n);
                    System.out.printf(Locale.ROOT, "%.0f,%d,%d,%.6f,%.6f,%.6f%n",
                            scale, oc, seed, at0 / (double) ((long) n * n),
                            at1 / (double) ((long) n * n), frac);
                }
            }
        }
    }
}
