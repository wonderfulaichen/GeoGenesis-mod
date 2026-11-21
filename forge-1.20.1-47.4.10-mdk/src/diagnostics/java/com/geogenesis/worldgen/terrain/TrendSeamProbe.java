package com.geogenesis.worldgen.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * <b>构造趋势不连续点定位</b>（诊断型）。
 *
 * <h3>为什么单独一个探针</h3>
 * <p>{@code PipelineStageRender} 实测 {@code 07_tectTrendE} 有 448 次相邻跳变、
 * 最大 {@code 0.0227e}——相对趋势自身量程（约 {@code 0.034e}）是 <b>单格跳 66%</b>。
 * 绝对值虽小（≈5 格），但作为"宽带低频量"出现这种跳变本身就是不连续，
 * 且它会被 {@code MorphLandField} 的 headroom 放大后进入最终高度。</p>
 *
 * <h3>查什么</h3>
 * <p>{@code TectonicTrend.trend()} 由三项组成，逐项打出即可定位跳变来自哪一项：</p>
 * <pre>
 *   collision = min(strengthConv, strengthCollision) × shape(distCollision)
 *   ordinary  = max(0, strengthConv − collision) × envelope(distConv)
 *   divergence= strengthDiv × shape(distDiv) × inland
 *   trend     = CONV_PEAK·(ordinary + collision) + DIV_TROUGH·divergence
 * </pre>
 * <p>各项的"输入"（dist/strength）与"输出"并排打印，跳变落在哪个输入的边界上一目了然。</p>
 *
 * <p>用法：{@code gradlew runTrendSeamProbe [-PprobeArgs="seed cx cz half step"]}</p>
 */
public final class TrendSeamProbe {

    private static final long SEED_DEFAULT = 9139912035078620160L;
    private static final double TREND_WU = 380.0;

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : SEED_DEFAULT;
        int cx = args.length > 1 ? Integer.parseInt(args[1]) : -34600;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : -31000;
        int half = args.length > 3 ? Integer.parseInt(args[3]) : 700;
        int step = args.length > 4 ? Integer.parseInt(args[4]) : 2;

        // ★ point 模式：查单点的完整构造身份（"这个高值区是什么边界"）。
        //   用法：-PprobeArgs="seed cx cz 1 1 point <wx> <wz>"
        if (args.length > 5 && "point".equalsIgnoreCase(args[5])) {
            double wux = Double.parseDouble(args[6]);
            double wuz = Double.parseDouble(args[7]);
            TectonicField tectonic = new TectonicField(seed);
            var trendCalc = new com.geogenesis.worldgen.terrain.tectonic.TectonicTrend(tectonic);
            TerrainParams p = TerrainParams.defaults();
            CellGenerator gen = new CellGenerator(p, p.minY(), p.maxY(), true);
            gen.seed(seed);
            double c01 = (gen.sample(wux, wuz).continent + 1.0) * 0.5;

            TectonicField.Sample t = tectonic.sample(wux, wuz);
            var bp = com.geogenesis.worldgen.terrain.tectonic.BoundaryPhysics
                    .classifyAt(tectonic, wux, wuz);
            TectonicField.NeighborDebug[] nb = tectonic.neighborsDebug(wux, wuz);
            var crust = new com.geogenesis.worldgen.terrain.CrustPropertyField(seed, p);
            var ma = crust.sample(nb[0].sx(), nb[0].sz());
            var mb = crust.sample(nb[1].sx(), nb[1].sz());

            System.out.printf(Locale.ROOT,
                    "=== 构造身份查询  wu=(%.1f,%.1f)  块=(%.1f,%.1f) ===%n",
                    wux, wuz, wux * p.horizontalScale(), wuz * p.horizontalScale());
            System.out.printf(Locale.ROOT, "trend        = %+.6f e （%.2f 格）%n",
                    trendCalc.trend(wux, wuz, c01), trendCalc.trend(wux, wuz, c01) * 236);
            System.out.printf(Locale.ROOT, "crust01      = %.4f%n", c01);
            System.out.println();
            System.out.println("--- 类型化边界（生产聚合）---");
            System.out.printf(Locale.ROOT, "distConv     = %10.3f wu    strengthConv = %.6f%n",
                    t.distConv(), t.strengthConv());
            System.out.printf(Locale.ROOT, "distCollision= %10.3f wu    strengthCol  = %.6f%n",
                    t.distCollision(), t.strengthCollision());
            System.out.printf(Locale.ROOT, "distDiv      = %10.3f wu    strengthDiv  = %.6f%n",
                    t.distDiv(), t.strengthDiv());
            System.out.printf(Locale.ROOT, "distRaw      = %10.3f wu    stress       = %+.4f%n",
                    t.distRaw(), t.stress());
            System.out.println();
            System.out.println("--- 最近两个板块（BoundaryPhysics）---");
            System.out.printf(Locale.ROOT, "板块A (%d,%d)  陆壳=%.4f 年龄=%.4f%n",
                    nb[0].cx(), nb[0].cz(), ma.continental01(), ma.age01());
            System.out.printf(Locale.ROOT, "板块B (%d,%d)  陆壳=%.4f 年龄=%.4f%n",
                    nb[1].cx(), nb[1].cz(), mb.continental01(), mb.age01());
            System.out.printf(Locale.ROOT, "第三近缺口 = %.2f wu（大=前两块稳定）%n",
                    nb[2].dist() - nb[1].dist());
            System.out.println();
            System.out.printf(Locale.ROOT, "regime       = %s%n", bp.regime());
            System.out.printf(Locale.ROOT, "convergence  = %.5f   divergence = %.5f   transform = %.5f%n",
                    bp.convergence(), bp.divergence(), bp.transform());
            System.out.printf(Locale.ROOT, "collisionScore      = %.6f%n", bp.collisionScore());
            System.out.printf(Locale.ROOT, "oceanContinentScore = %.6f%n", bp.oceanContinentScore());
            System.out.printf(Locale.ROOT, "oceanOceanScore     = %.6f%n", bp.oceanOceanScore());

            // ★ 枚举窗口内所有"会进入汇聚箱"的板块对，看是哪些对贡献了 strengthConv。
            //   复刻生产判据：w = exp(-prox²/2σ_vertex²) · exp(-excess²/2σ_edge²)
            System.out.println();
            System.out.println("--- 窗口内所有汇聚对（复刻生产判据，σ_vertex=220, σ_edge=57, gate=[0.10,0.35]）---");
            System.out.println("  对(i,j)      d_i      d_j    prox   excess    w       sn    gate   aC=w·gate·soft");
            double sumA = 0, sumA_sn = 0;
            record Pair(int i, int j, double di, double dj, double prox, double excess,
                        double w, double sn, double gate, double aC) { }
            java.util.List<Pair> pairs = new ArrayList<>();
            for (int a = 0; a < nb.length; a++) {
                for (int bb = a + 1; bb < nb.length; bb++) {
                    var ca = tectonic.plateDebug(nb[a].cx(), nb[a].cz());
                    var cb = tectonic.plateDebug(nb[bb].cx(), nb[bb].cz());
                    double cnx = cb.sx() - ca.sx(), cnz = cb.sz() - ca.sz();
                    double clen = Math.hypot(cnx, cnz);
                    double magSum = Math.hypot(ca.vx(), ca.vz()) + Math.hypot(cb.vx(), cb.vz());
                    if (clen < 1e-9 || magSum < 1e-9) continue;
                    double dd = nb[a].dist() - nb[bb].dist();
                    double prox = Math.sqrt(dd * dd + 40 * 40) - 40;
                    double w = Math.exp(-prox * prox / (2.0 * 220 * 220));
                    if (w < 1e-6) continue;
                    double excess = Math.max(0.0, Math.min(nb[a].dist(), nb[bb].dist()) - nb[0].dist());
                    w *= Math.exp(-excess * excess / (2.0 * 57 * 57));
                    if (w < 1e-6) continue;
                    double sn = Math.max(-1.0, Math.min(1.0,
                            ((ca.vx() - cb.vx()) * cnx + (ca.vz() - cb.vz()) * cnz) / (clen * magSum)));
                    double gC = smoothstep01(0.10, 0.35, sn);
                    if (gC <= 0) continue;
                    double soft = Math.exp(-prox / 40.0);
                    double aC = w * gC * soft;
                    pairs.add(new Pair(a, bb, nb[a].dist(), nb[bb].dist(), prox, excess, w, sn, gC, aC));
                    sumA += aC;
                    sumA_sn += aC * Math.max(0.0, sn);
                }
            }
            pairs.sort((x, y) -> Double.compare(y.aC(), x.aC()));
            for (Pair pr : pairs) {
                System.out.printf(Locale.ROOT,
                        "  (%d,%d) %8.1f %8.1f %7.2f %8.2f %7.4f %+.3f %.3f %.6f%n",
                        pr.i(), pr.j(), pr.di(), pr.dj(), pr.prox(), pr.excess(),
                        pr.w(), pr.sn(), pr.gate(), pr.aC());
            }
            System.out.printf(Locale.ROOT,
                    "  ⇒ ΣaC = %.6f，加权平均 sn = %.6f（生产 strengthConv 应≈此值）%n",
                    sumA, sumA > 0 ? sumA_sn / sumA : 0);
            return;
        }

        TerrainParams p = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(p, p.minY(), p.maxY(), true);
        gen.seed(seed);
        TectonicField tectonic = new TectonicField(seed);
        var trendCalc = new com.geogenesis.worldgen.terrain.tectonic.TectonicTrend(tectonic);
        double hs = p.horizontalScale();
        int n = 2 * half / step + 1;

        double[][] trend = new double[n][n];
        double[][] strengthConv = new double[n][n];
        double[][] strengthCol = new double[n][n];
        double[][] distConv = new double[n][n];
        double[][] distCol = new double[n][n];
        double[][] distDiv = new double[n][n];
        double[][] strengthDiv = new double[n][n];
        double[][] crust01 = new double[n][n];

        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double bx = cx - half + i * (double) step;
                double bz = cz - half + j * (double) step;
                double wux = bx / hs, wuz = bz / hs;
                double c01 = (gen.sample(wux, wuz).continent + 1.0) * 0.5;
                TectonicField.Sample t = tectonic.sample(wux, wuz);
                trend[j][i] = trendCalc.trend(wux, wuz, c01);
                strengthConv[j][i] = t.strengthConv();
                strengthCol[j][i] = t.strengthCollision();
                distConv[j][i] = t.distConv();
                distCol[j][i] = t.distCollision();
                distDiv[j][i] = t.distDiv();
                strengthDiv[j][i] = t.strengthDiv();
                crust01[j][i] = c01;
            }
        }

        System.out.printf(Locale.ROOT,
                "=== TrendSeamProbe seed=%d centre=(%d,%d) half=%d step=%d n=%d ===%n",
                seed, cx, cz, half, step, n);

        // ---- 找 trend 跳变点，并给出该点各输入的值与左右差分 ----
        record Hit(int i, int j, int di, int dj, double d) { }
        List<Hit> hits = new ArrayList<>();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                double d = Math.abs(trend[j][i + 1] - trend[j][i]);
                if (d > 0.008) hits.add(new Hit(i, j, 1, 0, d));
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                double d = Math.abs(trend[j + 1][i] - trend[j][i]);
                if (d > 0.008) hits.add(new Hit(i, j, 0, 1, d));
            }
        }
        hits.sort((a, b) -> Double.compare(b.d(), a.d()));

        System.out.printf(Locale.ROOT, "trend 相邻跳变 >0.008e 的点：%d 个%n%n", hits.size());
        System.out.println("  世界坐标         dh(e)    strengthConv  strengthCol   distConv   distCol"
                + "    distDiv  strengthDiv  crust01");
        for (int k = 0; k < Math.min(14, hits.size()); k++) {
            Hit h = hits.get(k);
            int i2 = h.i() + h.di(), j2 = h.j() + h.dj();
            System.out.printf(Locale.ROOT,
                    "  (%7d,%7d)  %+.5f   %.5f→%.5f  %.5f→%.5f  %7.1f→%7.1f  %7.1f→%7.1f"
                            + "  %7.1f→%7.1f  %.5f→%.5f  %.4f→%.4f%n",
                    cx - half + h.i() * step, cz - half + h.j() * step,
                    trend[j2][i2] - trend[h.j()][h.i()],
                    strengthConv[h.j()][h.i()], strengthConv[j2][i2],
                    strengthCol[h.j()][h.i()], strengthCol[j2][i2],
                    distConv[h.j()][h.i()], distConv[j2][i2],
                    distCol[h.j()][h.i()], distCol[j2][i2],
                    distDiv[h.j()][h.i()], distDiv[j2][i2],
                    strengthDiv[h.j()][h.i()], strengthDiv[j2][i2],
                    crust01[h.j()][h.i()], crust01[j2][i2]);
        }

        // ---- 各项输入的【数值】统计（不是跳变）：确认世界里到底有没有真实汇聚 ----
        System.out.println();
        System.out.println("=== 各输入的【数值】分布（P50/P90/max，非跳变）===");
        valueStat("strengthConv", strengthConv, n);
        valueStat("strengthCol ", strengthCol, n);
        valueStat("strengthDiv ", strengthDiv, n);
        // 正趋势是否真的存在：统计趋势 > 0.001 的格数
        int posCells = 0;
        double trendMax = -1e9;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                trendMax = Math.max(trendMax, trend[j][i]);
                if (trend[j][i] > 0.001) posCells++;
            }
        }
        System.out.printf(Locale.ROOT,
                "  趋势 >0.001e 的格：%d / %d (%.3f%%)，趋势 max=%+.6f%n",
                posCells, n * n, 100.0 * posCells / (n * n), trendMax);

        // ---- 各项输入的跳变统计：哪一项最不稳 ----
        System.out.println();
        System.out.println("=== 各输入的相邻跳变统计（P50/P99/max，按各自量纲）===");
        stat("strengthConv", strengthConv, n);
        stat("strengthCol ", strengthCol, n);
        stat("distConv    ", distConv, n);
        stat("distCol     ", distCol, n);
        stat("distDiv     ", distDiv, n);
        stat("strengthDiv ", strengthDiv, n);
        stat("crust01     ", crust01, n);

        // ---- 专项：strengthCollision 是否超过 strengthConv（不变量）----
        int viol = 0;
        double maxExcess = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double ex = strengthCol[j][i] - strengthConv[j][i];
                if (ex > 1e-6) {
                    viol++;
                    maxExcess = Math.max(maxExcess, ex);
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "%n[不变量] strengthCollision > strengthConv 的格：%d（max 超出 %.6f）%n",
                viol, maxExcess);
    }

    private static double smoothstep01(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    private static void valueStat(String name, double[][] a, int n) {
        double[] vals = new double[n * n];
        int k = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) vals[k++] = a[j][i];
        }
        java.util.Arrays.sort(vals);
        System.out.printf(Locale.ROOT, "  %s  P50=%.6f  P90=%.6f  P99=%.6f  max=%.6f%n",
                name, vals[(int) (0.50 * (vals.length - 1))],
                vals[(int) (0.90 * (vals.length - 1))],
                vals[(int) (0.99 * (vals.length - 1))],
                vals[vals.length - 1]);
    }

    private static void stat(String name, double[][] a, int n) {
        List<Double> ds = new ArrayList<>();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) ds.add(Math.abs(a[j][i + 1] - a[j][i]));
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) ds.add(Math.abs(a[j + 1][i] - a[j][i]));
        }
        ds.sort(Double::compare);
        double p50 = ds.get((int) (0.50 * (ds.size() - 1)));
        double p99 = ds.get((int) (0.99 * (ds.size() - 1)));
        double max = ds.get(ds.size() - 1);
        System.out.printf(Locale.ROOT, "  %s  P50=%.6f  P99=%.6f  max=%.6f%n", name, p50, p99, max);
    }

    private TrendSeamProbe() { }
}
