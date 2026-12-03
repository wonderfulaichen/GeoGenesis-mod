package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 形态差距量化（2026-12-03）：对照参考项目的四个差距。
 *
 * <h2>要量化的差距</h2>
 * <ul>
 *   <li><b>A 山脉不成片</b>：统计陆地高度的分位数与"高山占比"
 *       （参考图里白色雪山占陆地面积的比例明显更大）</li>
 *   <li><b>B 内海太多</b>：统计陆地上被陆地包围的水域（内海）面积占比，
 *       以及内海数量</li>
 *   <li><b>C 海岸无浅海渐变</b>：统计近岸浅水（0 ~ -300m）占比</li>
 *   <li><b>D 色彩层次少</b>：统计陆地高度分布的形状（是否集中在窄区间）</li>
 * </ul>
 *
 * <p>用法：{@code gradlew runV2MorphologyGapProbe}</p>
 */
public final class V2MorphologyGapProbe {
    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    private static final int SIZE = 400;
    private static final double BPP = 25.0;

    private V2MorphologyGapProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                new TectonicField.Parameters(SPACING / HS, 0.45, 0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(SEED, tectonic, HS,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS, 1.0);

        double half = SIZE * BPP * 0.5;
        double[] h = new double[SIZE * SIZE];
        for (int j = 0; j < SIZE; j++) {
            double z = -half + (j + 0.5) * BPP;
            for (int i = 0; i < SIZE; i++) {
                double x = -half + (i + 0.5) * BPP;
                // 2026-12-03：height() 已删除（与生产不一致的平行路径）；
                // 整体层改用它 —— 与生产接入同一个量。
                h[j * SIZE + i] = terrain.baseHeightMetres(x, z);
            }
        }
        int n = h.length;
        double[] sorted = h.clone();
        java.util.Arrays.sort(sorted);

        System.out.println("=== 形态差距量化（不含 tile 后处理，纯点函数）===");
        System.out.printf(Locale.ROOT, "窗口 %.0f×%.0f 格，采样 %d 点%n%n",
                SIZE * BPP, SIZE * BPP, n);

        // ---- 高度分位 ----
        System.out.println("【高度分位（米）】");
        for (double p : new double[]{0.10, 0.25, 0.50, 0.75, 0.90, 0.95, 0.99}) {
            System.out.printf(Locale.ROOT, "  P%-4.0f = %8.1f%n", p * 100, percentile(sorted, p));
        }

        // ---- A：高山占比（参考图白色雪山明显更多）----
        int land = 0;
        int high1500 = 0;
        int high2500 = 0;
        int high3500 = 0;
        for (double v : h) {
            if (v > 0) {
                land++;
                if (v > 1_500) high1500++;
                if (v > 2_500) high2500++;
                if (v > 3_500) high3500++;
            }
        }
        System.out.println();
        System.out.println("【A 山脉成片度（占陆地面积）】");
        System.out.printf(Locale.ROOT, "  陆地          %6.1f%%%n", 100.0 * land / n);
        System.out.printf(Locale.ROOT, "  >1500m (山地) %6.1f%%   ← 参考图约 25~35%%%n",
                100.0 * high1500 / land);
        System.out.printf(Locale.ROOT, "  >2500m (高山) %6.1f%%   ← 参考图约 12~20%%%n",
                100.0 * high2500 / land);
        System.out.printf(Locale.ROOT, "  >3500m (雪山) %6.1f%%   ← 参考图约 5~10%%%n",
                100.0 * high3500 / land);

        // ---- B：内海（陆地上被包围的水）----
        int inland = inlandWater(h, SIZE);
        System.out.println();
        System.out.println("【B 内海（被陆地包围的水域）】");
        System.out.printf(Locale.ROOT, "  内海占全图   %6.1f%%   ← 参考图约 3~6%%%n",
                100.0 * inland / n);

        // ---- C：浅海渐变带 ----
        int shallow = 0;
        int sea = 0;
        for (double v : h) {
            if (v <= 0) {
                sea++;
                if (v > -300) shallow++;
            }
        }
        System.out.println();
        System.out.println("【C 近岸浅海（0 ~ −300m）】");
        System.out.printf(Locale.ROOT, "  浅海占海域   %6.1f%%   ← 参考图约 30~45%%%n",
                sea > 0 ? 100.0 * shallow / sea : 0.0);

        // ---- D：陆地高度分布集中度 ----
        // 用"陆地高度的标准差 / 均值"衡量层次丰富度
        double sum = 0.0;
        double sum2 = 0.0;
        int cnt = 0;
        for (double v : h) {
            if (v > 0) {
                sum += v;
                sum2 += v * v;
                cnt++;
            }
        }
        double mean = sum / cnt;
        double sd = Math.sqrt(sum2 / cnt - mean * mean);
        System.out.println();
        System.out.println("【D 陆地高度分布】");
        System.out.printf(Locale.ROOT, "  mean=%.0f  sd=%.0f  sd/mean=%.2f   ← 越大层次越丰富%n",
                mean, sd, sd / mean);
    }

    /** 被陆地包围的水域（4 邻域 BFS，不碰窗口边界的水体算内海）。 */
    private static int inlandWater(double[] h, int size) {
        boolean[] visited = new boolean[h.length];
        int inland = 0;
        int[] stack = new int[h.length];
        for (int start = 0; start < h.length; start++) {
            if (h[start] > 0 || visited[start]) continue;
            int top = 0;
            stack[top++] = start;
            visited[start] = true;
            int count = 0;
            boolean touchesBorder = false;
            while (top > 0) {
                int cell = stack[--top];
                count++;
                int y = cell / size;
                int x = cell % size;
                if (x == 0 || x == size - 1 || y == 0 || y == size - 1) touchesBorder = true;
                if (x > 0 && !visited[cell - 1] && h[cell - 1] <= 0) {
                    visited[cell - 1] = true;
                    stack[top++] = cell - 1;
                }
                if (x < size - 1 && !visited[cell + 1] && h[cell + 1] <= 0) {
                    visited[cell + 1] = true;
                    stack[top++] = cell + 1;
                }
                if (y > 0 && !visited[cell - size] && h[cell - size] <= 0) {
                    visited[cell - size] = true;
                    stack[top++] = cell - size;
                }
                if (y < size - 1 && !visited[cell + size] && h[cell + size] <= 0) {
                    visited[cell + size] = true;
                    stack[top++] = cell + size;
                }
            }
            if (!touchesBorder) inland += count;
        }
        return inland;
    }

    private static double percentile(double[] sorted, double p) {
        double rank = p * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(sorted.length - 1, lo + 1);
        double t = rank - lo;
        return sorted[lo] * (1 - t) + sorted[hi] * t;
    }
}
