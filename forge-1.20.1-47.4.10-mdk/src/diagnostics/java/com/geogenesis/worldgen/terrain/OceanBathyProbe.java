package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 海洋长波起伏是否生效（2026-12-03）。
 *
 * <p>加了 {@code oceanBathymetry} 后，海域起伏的空间相关长度仍是 ~280 格。
 * 本探针直接采样该分量的量级与空间尺度，确认它到底有没有起作用。</p>
 *
 * <p>用法：{@code gradlew runOceanBathyProbe}</p>
 */
public final class OceanBathyProbe {
    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final int N = 200;
    private static final double SPAN = 20_000.0;

    private OceanBathyProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(SEED);
        TectonicField tectonic = new TectonicField(SEED, TerrainParams.defaults());

        System.out.println("=== 海洋长波起伏诊断 ===");
        double step = SPAN / N;
        int seaCount = 0;
        double bathyMin = 1e9;
        double bathyMax = -1e9;
        double bathySum = 0;
        double gateSum = 0;
        // 用两个不同的点算 baseHeightMetres 的差，间接看长波分量
        double[] heights = new double[N * N];
        int idx = 0;
        for (int j = 0; j < N; j++) {
            double z = -SPAN * 0.5 + (j + 0.5) * step;
            for (int i = 0; i < N; i++) {
                double x = -SPAN * 0.5 + (i + 0.5) * step;
                double c = terrain.crustField().crust(x, z);
                heights[idx++] = terrain.baseHeightMetres(x, z);
                if (c < 0.5) {
                    seaCount++;
                    gateSum += 1.0 - smooth(0.30, 0.55, c);
                }
            }
        }
        System.out.printf(Locale.ROOT, "c<0.5 的样本 %d / %d%n", seaCount, N * N);
        System.out.printf(Locale.ROOT, "平均海侧门控 seaGate = %.3f%n",
                seaCount > 0 ? gateSum / seaCount : 0);
        System.out.println();

        // 海域的高度分位
        double[] seaH = new double[seaCount];
        int k = 0;
        idx = 0;
        for (int j = 0; j < N; j++) {
            double z = -SPAN * 0.5 + (j + 0.5) * step;
            for (int i = 0; i < N; i++) {
                double x = -SPAN * 0.5 + (i + 0.5) * step;
                double c = terrain.crustField().crust(x, z);
                if (c < 0.5) seaH[k++] = heights[idx];
                idx++;
            }
        }
        java.util.Arrays.sort(seaH);
        System.out.println("海域（c<0.5）高度分位（米）：");
        for (double p : new double[]{0.05, 0.25, 0.50, 0.75, 0.95}) {
            System.out.printf(Locale.ROOT, "  P%-3.0f = %8.1f%n", p * 100, pct(seaH, p));
        }
        System.out.printf(Locale.ROOT, "  极差 = %.0f 米%n", seaH[seaH.length - 1] - seaH[0]);
        System.out.println();

        // 空间自相关（只看 c<0.5 的相邻点）
        double mean = 0;
        for (double v : seaH) mean += v;
        mean /= seaH.length;
        double var = 0;
        for (double v : seaH) var += (v - mean) * (v - mean);
        var /= seaH.length;
        System.out.println("海域高度的空间相关长度：");
        for (int lag = 1; lag <= 60; lag++) {
            double cov = 0;
            int n = 0;
            for (int j = 0; j < N; j++) {
                for (int i = 0; i + lag < N; i++) {
                    int a = j * N + i;
                    int b = j * N + i + lag;
                    if (heights[a] >= 0 || heights[b] >= 0) continue;  // 只看海域高度
                    cov += (heights[a] - mean) * (heights[b] - mean);
                    n++;
                }
            }
            if (n < 10) continue;
            double corr = cov / n / var;
            if (lag <= 5 || lag % 5 == 0) {
                System.out.printf(Locale.ROOT, "  lag %2d (%4.0f 格)  corr=%6.3f%n",
                        lag, lag * step, corr);
            }
        }
    }

    private static double smooth(double lo, double hi, double v) {
        double t = Math.max(0.0, Math.min(1.0, (v - lo) / (hi - lo)));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double pct(double[] sorted, double p) {
        double rank = p * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(sorted.length - 1, lo + 1);
        double t = rank - lo;
        return sorted[lo] * (1 - t) + sorted[hi] * t;
    }
}
