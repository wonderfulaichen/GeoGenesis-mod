package com.geogenesis.worldgen.terrain;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.worldgen.core.BaseWorldSampler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 只读诊断：在 B 场上找起伏最大的 48wu 生产窗口，供侵蚀 A/B 目检选点。
 * 不写任何文件；输出前 10 个窗口的 min/max/std/maxSlope。
 */
public final class BReliefProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        int cx = args.length >= 1 ? Integer.parseInt(args[0]) : 22500;
        int cz = args.length >= 2 ? Integer.parseInt(args[1]) : -2050;
        int span = args.length >= 3 ? Integer.parseInt(args[2]) : 350;
        int win = args.length >= 4 ? Integer.parseInt(args[3]) : 48;
        int step = args.length >= 5 ? Integer.parseInt(args[4]) : 4;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams tp = config.params();
            HeightProfile profile = HeightProfile.fromId(HeightProfile.V2_ID);
            BaseWorldSampler sampler = new BaseWorldSampler(SEED, tp, profile,
                    BaseWorldConfigAdapter.snapshot());
            int n = span / step;
            double[] e = new double[n * n];
            for (int j = 0; j < n; j++)
                for (int i = 0; i < n; i++)
                    e[j * n + i] = sampler.sampleE(cx - span / 2 + i * step,
                            cz - span / 2 + j * step);
            int w = Math.max(2, win / step);
            List<Row> rows = new ArrayList<>();
            for (int j = 0; j + w < n; j += 2) {
                for (int i = 0; i + w < n; i += 2) {
                    double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
                    double sum = 0, sum2 = 0, slope = 0;
                    for (int b = 0; b < w; b++) {
                        for (int a = 0; a < w; a++) {
                            double v = e[(j + b) * n + i + a];
                            min = Math.min(min, v); max = Math.max(max, v);
                            sum += v; sum2 += v * v;
                            if (a + 1 < w) slope = Math.max(slope, Math.abs(v - e[(j + b) * n + i + a + 1]));
                            if (b + 1 < w) slope = Math.max(slope, Math.abs(v - e[(j + b + 1) * n + i + a]));
                        }
                    }
                    double mean = sum / (w * w);
                    double std = Math.sqrt(Math.max(0, sum2 / (w * w) - mean * mean));
                    rows.add(new Row(cx - span / 2 + i * step, cz - span / 2 + j * step,
                            min, max, std, slope));
                }
            }
            rows.sort((a, b) -> Double.compare(b.std + b.slope * 3, a.std + a.slope * 3));
            System.out.println("=== B relief windows (wu) ===");
            for (int k = 0; k < Math.min(10, rows.size()); k++) {
                Row r = rows.get(k);
                System.out.println(String.format(Locale.ROOT,
                        "origin=%d,%d block=%d,%d e=[%.4f,%.4f] std=%.4f maxSlope=%.4f",
                        r.x, r.z, r.x * 2, r.z * 2, r.min, r.max, r.std, r.slope));
            }
        }
    }

    private record Row(int x, int z, double min, double max, double std, double slope) { }
}
