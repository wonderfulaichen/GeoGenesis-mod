package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * <b>海岸坡度 / 海陆占比统计探针（2026-11-18）</b>。
 *
 * <p>回答两个问题（用户 §C 裁定：先量化再决定修法）：
 * <ol>
 *   <li><b>海岸有多陡</b>——沿世界坐标求 |∂e/∂x|、|∂e/∂z|，统计全域分布。
 *       判据参考真实大陆架：从浅海（−7 格）到深海（−38 格）通常横跨
 *       数十~数百公里，折算本项目的水平标定后应是"缓坡"。</li>
 *   <li><b>有没有"平台"</b>——相邻格高度差恒为 0 的连续区域（浅海常数面/
 *       海岸常数面会形成这种平台），统计其面积占比。用户目检看到的
 *       "地形明显不连续、直接截断"就是平台 + 陡坎的组合。</li>
 * </ol>
 *
 * <p>同时给出海陆占比（按 e 的符号），供判断"加宽浅海"是否会挤压陆地。</p>
 *
 * <p>用法：{@code gradlew runCoastSlopeProbe [-PprobeArgs="halfSpan step"]}
 * （默认 ±16000wu / 步长 16wu，约 2001² 点）。</p>
 */
public final class CoastSlopeProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        double half = args.length > 0 ? Double.parseDouble(args[0]) : 16000.0;
        double step = args.length > 1 ? Double.parseDouble(args[1]) : 16.0;

        TerrainParams p = TerrainParams.defaults();
        MorphTerrainSampler smp = new MorphTerrainSampler(SEED, p, p.minY(), p.maxY());

        int n = (int) (2 * half / step) + 1;
        double[][] e = new double[n][n];
        TerrainClass[][] types = new TerrainClass[n][n];

        long t0 = System.currentTimeMillis();
        for (int j = 0; j < n; j++) {
            double z = -half + j * step;
            for (int i = 0; i < n; i++) {
                double x = -half + i * step;
                BaseColumn c = smp.sampleColumn(x, z);
                e[j][i] = c.e;
                types[j][i] = c.terrainType;
            }
        }
        long dt = System.currentTimeMillis() - t0;

        // ================= 1) 海陆占比 =================
        long land = 0, sea = 0;
        long shelf = 0, oceanT = 0, deep = 0, ridge = 0, seamt = 0, volcano = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (e[j][i] >= 0) land++; else sea++;
                TerrainClass t = types[j][i];
                if (t == null) continue;
                switch (t) {
                    case CONTINENTAL_SHELF -> shelf++;
                    case OCEAN -> oceanT++;
                    case DEEP_OCEAN -> deep++;
                    case SUBMARINE_RIDGE -> ridge++;
                    case SEAMOUNT -> seamt++;
                    case VOLCANO -> volcano++;
                    default -> { }
                }
            }
        }
        long total = (long) n * n;
        System.out.printf(Locale.ROOT,
                "=== CoastSlopeProbe seed=%d  %dx%d 步长 %.0fwu  耗时 %.1fs ===%n%n",
                SEED, n, n, step, dt / 1000.0);

        System.out.println("【海陆占比】（按 e 符号）");
        System.out.printf(Locale.ROOT, "  陆地 %.2f%%   海洋 %.2f%%%n",
                100.0 * land / total, 100.0 * sea / total);
        System.out.println("【海洋类型细分】（占全图）");
        System.out.printf(Locale.ROOT,
                "  大陆架 %.2f%%   海洋 %.2f%%   深海 %.2f%%   洋中脊 %.2f%%   海山 %.2f%%%n",
                100.0 * shelf / total, 100.0 * oceanT / total, 100.0 * deep / total,
                100.0 * ridge / total, 100.0 * seamt / total);
        System.out.printf(Locale.ROOT, "  陆上火山 %.2f%%%n", 100.0 * volcano / total);

        // ================= 2) 坡度分布 =================
        // 只在"有水的格子"统计浅海/深海过渡的陡度；同时统计全图作对照。
        java.util.List<Double> landSlopes = new java.util.ArrayList<>();
        java.util.List<Double> seaSlopes = new java.util.ArrayList<>();
        java.util.List<Double> coastSlopes = new java.util.ArrayList<>();  // 跨海平面的相邻对
        long plateauCells = 0, flatPairs = 0, totalPairs = 0;

        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double here = e[j][i];
                if (i + 1 < n) {
                    double d = Math.abs(e[j][i + 1] - here) / step;   // e/wu
                    totalPairs++;
                    if (d == 0.0) flatPairs++;
                    if ((here >= 0) != (e[j][i + 1] >= 0)) {
                        coastSlopes.add(d * 192.0);   // 换算成 格/wu
                    } else if (here >= 0) {
                        landSlopes.add(d * 192.0);
                    } else {
                        seaSlopes.add(d * 192.0);
                    }
                }
                // 平台判定：左右上下四个邻居高度全相等
                if (i > 0 && i + 1 < n && j > 0 && j + 1 < n
                        && e[j][i] == e[j][i - 1] && e[j][i] == e[j][i + 1]
                        && e[j][i] == e[j - 1][i] && e[j][i] == e[j + 1][i]) {
                    plateauCells++;
                }
            }
        }

        System.out.println();
        System.out.println("【坡度分布】（单位：格/wu；陆侧吃 verticalScale=192 格/e）");
        printStats("陆坡", landSlopes);
        printStats("海底坡", seaSlopes);
        printStats("海岸跨零处", coastSlopes);

        System.out.println();
        System.out.println("【平台（四邻高度完全相等）】");
        System.out.printf(Locale.ROOT,
                "  平台格 %.3f%%  |  相邻对高度完全相等 %.2f%%%n",
                100.0 * plateauCells / total, 100.0 * flatPairs / totalPairs);

        // ================= 3) 最陡处 Top10 =================
        System.out.println();
        System.out.println("【最陡相邻对 Top10】（格/wu，越大越像墙）");
        record Steep(double slope, double x, double z, double e0, double e1) { }
        java.util.List<Steep> steeps = new java.util.ArrayList<>();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                double d = Math.abs(e[j][i + 1] - e[j][i]) / step * 192.0;
                if (d > 0.5) {
                    steeps.add(new Steep(d, -half + i * step, -half + j * step, e[j][i], e[j][i + 1]));
                }
            }
        }
        steeps.sort((a, b) -> Double.compare(b.slope(), a.slope()));
        for (int k = 0; k < Math.min(10, steeps.size()); k++) {
            Steep s = steeps.get(k);
            System.out.printf(Locale.ROOT,
                    "  %2d. %.2f 格/wu   (%.0f,%.0f)  e %.4f -> %.4f  (差 %.1f 格)%n",
                    k + 1, s.slope(), s.x(), s.z(), s.e0(), s.e1(),
                    Math.abs(s.e1() - s.e0()) * 192.0);
        }
        System.out.println("  （水平标定：1wu ≈ 250~500m ⇒ 0.5 格/wu ≈ 68°~76°；"
                + "真实大陆坡典型 3°~6° ≈ 0.02~0.06 格/wu）");
    }

    private static void printStats(String name, java.util.List<Double> v) {
        if (v.isEmpty()) {
            System.out.printf(Locale.ROOT, "  %-10s（无样本）%n", name);
            return;
        }
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        java.util.Arrays.sort(a);
        System.out.printf(Locale.ROOT,
                "  %-10s n=%-8d P50=%.4f  P90=%.4f  P99=%.4f  P99.9=%.4f  max=%.4f%n",
                name, a.length, pct(a, 0.50), pct(a, 0.90), pct(a, 0.99), pct(a, 0.999),
                a[a.length - 1]);
    }

    private static double pct(double[] sorted, double q) {
        int i = (int) Math.round(q * (sorted.length - 1));
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    private CoastSlopeProbe() { }
}
