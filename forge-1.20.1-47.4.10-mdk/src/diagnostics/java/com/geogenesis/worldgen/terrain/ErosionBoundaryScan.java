package com.geogenesis.worldgen.terrain;

import java.util.Locale;

/**
 * <b>侵蚀增量跨 tile 边界扫描</b>（诊断型）。
 *
 * <h3>为什么需要</h3>
 * <p>{@code PipelineStageRender} 实测 {@code 12_erosionDelta} 的相邻跳变最多
 * （18,871 次 / 1.92%，最大 0.40e），渲染图上呈明显硬截断。
 * 侵蚀的模拟域是 48wu 的 tile（{@code TileGeometry}），相邻 tile 各自独立模拟，
 * 边界处靠 {@code ProcessRuntime} 的双线性混合抹平。本探针在<b>真实坐标</b>上
 * 横穿 tile 边界逐点采样，直接量化"边界处到底跳多少"。</p>
 *
 * <h3>输出</h3>
 * <p>沿固定 z、以 0.5wu（= 1 块）步长横穿若干条 48wu 边界，打印
 * {@code delta = eP − eB}（侵蚀增量）与相邻差分；并统计边界带内 vs 带外的
 * 平均 |Δ| 之比 —— 比值 ≫1 即"边界处系统性跳变"的实证。</p>
 *
 * <p>用法：{@code gradlew runErosionBoundaryScan [-PprobeArgs="seed wz xFrom xTo"]}<br>
 * 坐标单位 = <b>wu</b>（与 tile 网格同口径，48 的整数倍就是边界）。</p>
 */
public final class ErosionBoundaryScan {

    private static final long SEED_DEFAULT = 9139912035078620160L;

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : SEED_DEFAULT;
        double wz = args.length > 1 ? Double.parseDouble(args[1]) : -15220.0;
        double xFrom = args.length > 2 ? Double.parseDouble(args[2]) : -17088.0;
        double xTo = args.length > 3 ? Double.parseDouble(args[3]) : -17040.0;

        TerrainParams p = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(p, p.minY(), p.maxY(), true);
        gen.seed(seed);

        // ★ scan 模式：全窗找 delta 跳变最大的位置（第 5 参 = "scan"，6..9 = cx cz half step）
        if (args.length > 4 && "scan".equalsIgnoreCase(args[4])) {
            double cx = Double.parseDouble(args[5]);
            double cz = Double.parseDouble(args[6]);
            double half = Double.parseDouble(args[7]);
            double step = Double.parseDouble(args[8]);
            int n = (int) Math.round(2 * half / step) + 1;
            double[][] d = new double[n][n];
            double[][] eB = new double[n][n];
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    double x = cx - half + i * step, z = cz - half + j * step;
                    d[j][i] = gen.erosionDeltaE(x, z);
                    eB[j][i] = gen.terrainEQuick(x, z);
                }
            }
            record Hit(int i, int j, int di, int dj, double jump) { }
            java.util.List<Hit> hits = new java.util.ArrayList<>();
            for (int j = 0; j < n; j++) {
                for (int i = 0; i + 1 < n; i++) {
                    hits.add(new Hit(i, j, 1, 0, Math.abs(d[j][i + 1] - d[j][i])));
                }
            }
            for (int j = 0; j + 1 < n; j++) {
                for (int i = 0; i < n; i++) {
                    hits.add(new Hit(i, j, 0, 1, Math.abs(d[j + 1][i] - d[j][i])));
                }
            }
            hits.sort((a, b) -> Double.compare(b.jump(), a.jump()));
            System.out.printf(Locale.ROOT,
                    "=== 侵蚀 delta 跳变扫描 centre=(%.0f,%.0f) half=%.0f step=%.1f n=%d ===%n",
                    cx, cz, half, step, n);

            // ★ 同时统计 eB（基底地形）的跳变：区分"侵蚀造成"与"地基造成"。
            record HB(int i, int j, int di, int dj, double jump) { }
            java.util.List<HB> ebHits = new java.util.ArrayList<>();
            for (int j = 0; j < n; j++) {
                for (int i = 0; i + 1 < n; i++) {
                    ebHits.add(new HB(i, j, 1, 0, Math.abs(eB[j][i + 1] - eB[j][i])));
                }
            }
            for (int j = 0; j + 1 < n; j++) {
                for (int i = 0; i < n; i++) {
                    ebHits.add(new HB(i, j, 0, 1, Math.abs(eB[j + 1][i] - eB[j][i])));
                }
            }
            ebHits.sort((a, b) -> Double.compare(b.jump(), a.jump()));
            System.out.println("  [A] 侵蚀 delta 最剧烈 8 处：");
            System.out.println("      世界x      世界z    Δ(delta)   eB(两边)");
            for (int k = 0; k < Math.min(8, hits.size()); k++) {
                Hit h = hits.get(k);
                int i2 = h.i() + h.di(), j2 = h.j() + h.dj();
                System.out.printf(Locale.ROOT, "  %10.1f %10.1f   %8.5f   %.5f→%.5f%n",
                        cx - half + h.i() * step, cz - half + h.j() * step, h.jump(),
                        eB[h.j()][h.i()], eB[j2][i2]);
            }
            System.out.println("  [B] 基底地形 eB 最剧烈 8 处（同窗）：");
            System.out.println("      世界x      世界z    Δ(eB)      delta(两边)");
            for (int k = 0; k < Math.min(8, ebHits.size()); k++) {
                HB h = ebHits.get(k);
                int i2 = h.i() + h.di(), j2 = h.j() + h.dj();
                System.out.printf(Locale.ROOT, "  %10.1f %10.1f   %8.5f   %.5f→%.5f%n",
                        cx - half + h.i() * step, cz - half + h.j() * step, h.jump(),
                        d[h.j()][h.i()], d[j2][i2]);
            }
            return;
        }

        // ---- 以下为剖面模式（逐点打印）----
            System.out.printf(Locale.ROOT,
                "=== ErosionBoundaryScan seed=%d  wz=%.2f  x∈[%.2f, %.2f]（0.5wu/块 步长）===%n",
                seed, wz, xFrom, xTo);
        System.out.println("   tile 边界在 x = 48 的整数倍处；本段跨越：");
        for (long b = (long) Math.floor(xFrom / 48.0) * 48; b <= xTo; b += 48) {
            if (b >= xFrom) System.out.printf(Locale.ROOT, "     x = %d%n", b);
        }
        System.out.println();
        System.out.println("       x        距边界   delta        Δ(delta)   eB");

        double prev = Double.NaN;
        int steps = (int) Math.round((xTo - xFrom) / 0.5);
        double maxJump = 0, maxJumpAt = 0;
        double bandJumpSum = 0, outJumpSum = 0;
        int bandN = 0, outN = 0;

        for (int i = 0; i <= steps; i++) {
            double x = xFrom + i * 0.5;
            double eB = gen.terrainEQuick(x, wz);
            double delta = gen.erosionDeltaE(x, wz);
            if (!Double.isFinite(delta)) delta = Double.NaN;

            // 到最近 48 边界的距离
            double dEdge = Math.abs(x - Math.round(x / 48.0) * 48.0);

            String flag = "";
            if (!Double.isNaN(prev) && !Double.isNaN(delta)) {
                double d = delta - prev;
                if (Math.abs(d) > maxJump) { maxJump = Math.abs(d); maxJumpAt = x; }
                // 边界带（±10wu）= 混合区；带外 = 单 tile 内部
                if (dEdge <= 10) { bandJumpSum += Math.abs(d); bandN++; }
                else { outJumpSum += Math.abs(d); outN++; }
                if (Math.abs(d) > 0.02) {
                    flag = String.format(Locale.ROOT, "  <<< 跳 %+.4f", d);
                }
            }
            System.out.printf(Locale.ROOT,
                    "  %10.2f  %6.2f  %10.6f  %s %9.4f%s%n",
                    x, dEdge, delta,
                    Double.isNaN(prev) ? "        -" :
                            String.format(Locale.ROOT, "%+9.5f", Double.isNaN(delta) ? 0 : delta - prev),
                    eB, flag);
            prev = delta;
        }

        System.out.println();
        System.out.printf(Locale.ROOT, "最大相邻跳变 = %.6f e（发生在 x=%.2f）%n", maxJump, maxJumpAt);
        System.out.printf(Locale.ROOT,
                "边界带内(±10wu) 平均|Δ| = %.6f（n=%d）  带外 平均|Δ| = %.6f（n=%d）  倍数 = %.2f%n",
                bandN > 0 ? bandJumpSum / bandN : 0, bandN,
                outN > 0 ? outJumpSum / outN : 0, outN,
                outN > 0 && outJumpSum > 0 ? (bandJumpSum / bandN) / (outJumpSum / outN) : 0);
    }

    private ErosionBoundaryScan() { }
}