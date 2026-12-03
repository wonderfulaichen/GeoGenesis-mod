package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * 海洋地貌诊断（2026-12-03）：V2 接入后海域到底有没有地貌。
 *
 * <p>用户指出「海洋没有地貌」。本探针在<b>海域</b>内统计海床高度的<b>起伏幅度</b>
 * 与<b>空间尺度</b>，判断：</p>
 * <ol>
 *   <li>海床是否有起伏（不是一整片平的）</li>
 *   <li>起伏的空间尺度（洋中脊应该是 2000+ 格宽，海山几百格）</li>
 *   <li>生产 vs V2 接入后的差异</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runOceanReliefProbe} 或加 {@code -Dgeogenesis.baseProvider=v2}</p>
 */
public final class OceanReliefProbe {
    private static final long SEED = 12_345L;
    private static final int STEPS = 400;
    private static final double SPAN = 20_000.0;

    private OceanReliefProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TerrainParams params = TerrainParams.defaults();
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params, -64, 320);

        System.out.println("=== 海洋地貌诊断 ===");
        System.out.printf(Locale.ROOT, "provider=%s  window ±%.0f 格  step=%.1f%n%n",
                System.getProperty("geogenesis.baseProvider", "production"),
                SPAN * 0.5, SPAN / STEPS);

        double[] e = new double[STEPS * STEPS];
        double step = SPAN / STEPS;
        int seaCount = 0;
        for (int j = 0; j < STEPS; j++) {
            double z = -SPAN * 0.5 + (j + 0.5) * step;
            for (int i = 0; i < STEPS; i++) {
                double x = -SPAN * 0.5 + (i + 0.5) * step;
                e[j * STEPS + i] = sampler.sampleE(x, z);
                if (e[j * STEPS + i] < 0) seaCount++;
            }
        }
        System.out.printf(Locale.ROOT, "海域占比 %.1f%%%n%n", 100.0 * seaCount / e.length);

        // 海域内的高度分位
        double[] sea = new double[seaCount];
        int k = 0;
        for (double v : e) {
            if (v < 0) sea[k++] = v;
        }
        java.util.Arrays.sort(sea);
        System.out.println("海域 e 分位（越负越深）：");
        for (double p : new double[]{0.05, 0.25, 0.50, 0.75, 0.95}) {
            System.out.printf(Locale.ROOT, "  P%-3.0f = %8.4f  (≈%6.0f 格)%n",
                    p * 100, percentile(sea, p), percentile(sea, p) * 217.0);
        }
        System.out.printf(Locale.ROOT, "  极差 = %.4f e (≈%.0f 格)  ← 海域起伏幅度%n",
                sea[sea.length - 1] - sea[0], (sea[sea.length - 1] - sea[0]) * 217.0);
        System.out.println();

        // 空间尺度：海域内沿 x 方向的 e 变化的相关长度
        // 做法：算不同 lag 的自相关，找降到 0.5 的 lag
        double mean = 0.0;
        for (double v : sea) mean += v;
        mean /= sea.length;
        double var = 0.0;
        for (double v : sea) var += (v - mean) * (v - mean);
        var /= sea.length;
        System.out.println("海域起伏的空间相关长度（自相关降到 0.5 的 lag）：");
        double lagHalf = -1;
        for (int lag = 1; lag <= 80; lag++) {
            double cov = 0.0;
            int n = 0;
            for (int j = 0; j < STEPS; j++) {
                for (int i = 0; i + lag < STEPS; i++) {
                    double a = e[j * STEPS + i];
                    double b = e[j * STEPS + i + lag];
                    if (a < 0 && b < 0) {
                        cov += (a - mean) * (b - mean);
                        n++;
                    }
                }
            }
            if (n == 0) continue;
            double corr = cov / n / var;
            if (lag <= 12 || lag % 10 == 0) {
                System.out.printf(Locale.ROOT, "  lag %3d 格 (%5.0f 格)  corr=%6.3f%n",
                        lag, lag * step, corr);
            }
            if (corr < 0.5 && lagHalf < 0) {
                lagHalf = lag * step;
            }
        }
        System.out.printf(Locale.ROOT, "%n  ⇒ 相关长度 ≈ %.0f 格%n", lagHalf);
        System.out.println("     洋中脊合理尺度: 2000~5000 格；海山 200~600 格；平坦海底 < 500 格");
    }

    private static double percentile(double[] sorted, double p) {
        double rank = p * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(sorted.length - 1, lo + 1);
        double t = rank - lo;
        return sorted[lo] * (1 - t) + sorted[hi] * t;
    }
}
