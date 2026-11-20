package com.geogenesis.worldgen.terrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * <b>全流程分层渲染探针</b>（诊断型，不判 PASS/FAIL）。
 *
 * <h3>要解决什么</h3>
 * <p>用户在最终地形图上看到<b>笔直折线状接缝</b>（两段直线在拐点交汇 —— Voronoi 边界签名），
 * 但单看最终高度分不清它来自哪一层：构造场？陆形场？海侧装配？侵蚀？</p>
 * <p>本探针按 {@code CellGenerator.sample()} 的产出把<b>每一层</b>单独渲染成一张图，
 * 并对每张图做<b>相邻像素跳变统计</b>——跳变数突然变多的那一层就是接缝来源。</p>
 *
 * <h3>层序（= 生产链顺序）</h3>
 * <pre>
 *   ① continent   大陆场 c ∈ [−1,1]（海陆分布的源头）
 *   ② distRaw     到板块边界的几何距离（构造骨架）
 *   ③ distConv    到最近汇聚边界的距离（类型化距离场）
 *   ④ distDiv     到最近离散边界的距离
 *   ⑤ stress      连续应力投票场
 *   ⑥ conv        边界汇聚度
 *   ⑦ trend       构造趋势（e 单位；碰撞造山接线后的产出）
 *   ⑧ landE       陆地形态 e（不含海洋装配、不含侵蚀）
 *   ⑨ eOcean      海洋形态 e
 *   ⑩ blendCont   海陆装配权重
 *   ⑪ e           最终 e（含装配 + 侵蚀增量）
 *   ⑫ delta       侵蚀增量 = e − landE
 *   ⑬ height      最终高度（格）
 * </pre>
 *
 * <p>输出到 {@code build/pipeline/}，文件名前缀 {@code NN_层名.png}。
 * 控制台另打一张「各层相邻跳变」表，按跳变数降序——<b>第一行就是接缝来源</b>。</p>
 *
 * <p>用法：{@code gradlew runPipelineStageRender [-PprobeArgs="seed cx cz half step"]}<br>
 * 坐标与步长均为<b>方块</b>（内部按 horizontalScale 换算 wu）。</p>
 */
public final class PipelineStageRender {

    /** 一层：名字 + 取值函数。 */
    private interface Layer {
        double at(Cell c, TectonicField.Sample t, int i, int j);
    }

    private record Def(String name, Layer fn, boolean signed) { }

    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9139912035078620160L;
        int cx = args.length > 1 ? Integer.parseInt(args[1]) : -34600;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : -31000;
        int half = args.length > 3 ? Integer.parseInt(args[3]) : 700;
        int step = args.length > 4 ? Integer.parseInt(args[4]) : 2;

        TerrainParams p = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(p, p.minY(), p.maxY(), true);
        gen.seed(seed);
        TectonicField tectonic = new TectonicField(seed);
        HeightCurve curve = new HeightCurve(p, p.minY(), p.maxY());
        double hs = p.horizontalScale();

        int n = 2 * half / step + 1;

        List<Def> defs = List.of(
                new Def("01_continent", (c, t, i, j) -> c.continent, true),
                new Def("02_tectDistRaw", (c, t, i, j) -> t.distRaw(), false),
                new Def("03_tectDistConv", (c, t, i, j) -> clampBig(t.distConv()), false),
                new Def("04_tectDistDiv", (c, t, i, j) -> clampBig(t.distDiv()), false),
                new Def("05_tectStress", (c, t, i, j) -> t.stress(), true),
                new Def("06_tectConv", (c, t, i, j) -> t.conv(), true),
                new Def("07_tectTrendE", (c, t, i, j) -> t.distConv() < 3 * 380
                        ? 0.0 : 0.0, true),   // 占位：trend 需 TectonicTrend，下面单独算
                new Def("08_landE", (c, t, i, j) -> c.eLand, true),
                new Def("09_oceanE", (c, t, i, j) -> c.eOcean, true),
                new Def("10_blendCont", (c, t, i, j) -> c.blendCont, false),
                new Def("11_finalE", (c, t, i, j) -> c.e, true),
                // ★ 2026-11-21 口径修正：原实现写 `c.e - c.eLand`，那是
                //   「最终值 − 纯陆地场」——在海洋处包含整个陆海装配落差（实测 -0.927），
                //   并不是侵蚀增量，会把海岸线误报成"侵蚀硬截断"。
                //   真正的侵蚀增量只有 `erosionDeltaE()`（与 applyProcessDelta 同一入口）。
                new Def("12_erosionDelta", (c, t, i, j) -> Double.NaN, true),
                new Def("13_height", (c, t, i, j) -> c.height, false)
        );

        // ---- 一次性采样：每格只算一次 Cell + Tectonic Sample ----
        int layers = defs.size();
        double[][][] g = new double[layers][n][n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double bx = cx - half + i * (double) step;
                double bz = cz - half + j * (double) step;
                Cell c = gen.sample(bx / hs, bz / hs);
                TectonicField.Sample t = tectonic.sample(bx / hs, bz / hs);
                for (int L = 0; L < layers; L++) {
                    g[L][j][i] = defs.get(L).fn().at(c, t, i, j);
                }
            }
            if (j % 100 == 0) System.out.println("  row " + j + "/" + n);
        }

        // ---- 侵蚀增量单独补算（真正的 erosionDeltaE，与上面 NaN 占位对应）----
        int erosionLayer = -1;
        for (int L = 0; L < layers; L++) {
            if (defs.get(L).name().startsWith("12_")) erosionLayer = L;
        }
        if (erosionLayer >= 0) {
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    double bx = cx - half + i * (double) step;
                    double bz = cz - half + j * (double) step;
                    g[erosionLayer][j][i] = gen.erosionDeltaE(bx / hs, bz / hs);
                }
            }
        }

        // ---- 构造趋势单独补算（需要 TectonicTrend，用生产同源实例）----
        var trend = new com.geogenesis.worldgen.terrain.tectonic.TectonicTrend(tectonic);
        int trendLayer = -1;
        for (int L = 0; L < layers; L++) {
            if (defs.get(L).name().startsWith("07_")) trendLayer = L;
        }
        if (trendLayer >= 0) {
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    double bx = cx - half + i * (double) step;
                    double bz = cz - half + j * (double) step;
                    double wux = bx / hs, wuz = bz / hs;
                    g[trendLayer][j][i] = trend.trend(wux, wuz,
                            (gen.sample(wux, wuz).continent + 1.0) * 0.5);
                }
            }
        }

        File outDir = new File("build/pipeline");
        outDir.mkdirs();

        System.out.printf(Locale.ROOT,
                "%n=== 全流程分层渲染 seed=%d centre=(%d,%d) half=%d step=%d n=%d ===%n%n",
                seed, cx, cz, half, step, n);

        System.out.println("层                       取值范围(P1..P99)        跳变>5%量程  最大跳变  占比");
        System.out.println("--------------------------------------------------------------------------------");

        record Row(String name, int jumps, double maxJump, double frac) { }
        List<Row> rows = new ArrayList<>();

        for (int L = 0; L < layers; L++) {
            Def d = defs.get(L);
            double[][] a = g[L];
            double[] flat = flatten(a, n);
            Arrays.sort(flat);
            double lo = pct(flat, 0.01), hi = pct(flat, 0.99);
            double realMin = flat[0], realMax = flat[flat.length - 1];
            writeImage(outDir, d.name(), a, n, lo, hi, d.signed());

            // 超出 P1..P99 的格子数：用来判断"图上色块"是真实极值还是统计截断。
            int below = 0, above = 0;
            for (double v : flat) {
                if (v < lo) below++;
                else if (v > hi) above++;
            }

            // 跳变统计：与右邻、下邻比较
            double range = Math.max(1e-9, hi - lo);
            double thr = 0.05 * range;
            int jumps = 0;
            double maxJump = 0;
            int total = 0;
            for (int j = 0; j < n; j++) {
                for (int i = 0; i + 1 < n; i++) {
                    double diff = Math.abs(a[j][i + 1] - a[j][i]);
                    total++;
                    if (diff > thr) jumps++;
                    maxJump = Math.max(maxJump, diff);
                }
            }
            for (int j = 0; j + 1 < n; j++) {
                for (int i = 0; i < n; i++) {
                    double diff = Math.abs(a[j + 1][i] - a[j][i]);
                    total++;
                    if (diff > thr) jumps++;
                    maxJump = Math.max(maxJump, diff);
                }
            }
            double frac = 100.0 * jumps / Math.max(1, total);
            rows.add(new Row(d.name(), jumps, maxJump, frac));
            System.out.printf(Locale.ROOT,
                    "%-24s 真实[%9.4f .. %9.4f] P1..P99[%9.4f .. %9.4f] 越界<%d >%d  跳变 %7d (%.3f%%)  max=%9.5f%n",
                    d.name(), realMin, realMax, lo, hi, below, above, jumps, frac, maxJump);
        }

        // ---- 按跳变数降序再打一遍：第一行 = 接缝来源 ----
        rows.sort((x, y) -> Integer.compare(y.jumps(), x.jumps()));
        System.out.println();
        System.out.println("=== 按跳变数排序（第一行最可疑）===");
        for (Row r : rows) {
            System.out.printf(Locale.ROOT, "  %-24s 跳变 %8d (%.3f%%)  max=%9.5f%n",
                    r.name(), r.jumps(), r.frac(), r.maxJump());
        }

        // ---- 细直接缝定位：找出"孤立的细亮线"（不是河道那种宽亮带）----
        //   判据：该点梯度大，但【左右两侧 3 格内】梯度都小 ⇒ 是 1~2 格宽的细线。
        //   河道是宽亮带（连续多格都亮），不会被选中。
        System.out.println();
        System.out.println("=== 细直接缝候选（landE 层，1~2 格宽的孤立跳变）===");
        locateThinSeams(g[8], n, cx, cz, half, step);
        // ★ 2026-11-21：把 finalE 的错层断裂【画回图上】——绿像素 = 相邻格高度跳变
        //   超阈值的成对位置。这样图上的绿线就是实测断裂，坐标可直接对上。
        paintSeamOverlay(outDir, g[10], n, cx, cz, half, step, "11_finalE_SEAMS", 0.04);

        // ---- 最终高度：无阴影纯高度图 + 等高线分带（测试判读用，用户明确不要阴影）----
        writePlainHeight(outDir, g[layers - 1], n);

        System.out.println();
        System.out.println("输出目录: " + outDir.getAbsolutePath());
    }

    /**
     * 定位"细直接缝"：1~2 格宽的<b>孤立</b>高度跳变（宽亮带=河道，不算）。
     *
     * <p>判据：某相邻对的 |Δ| 显著大于两侧 3 格外的 |Δ|，且连续成串 ⇒ 细线。
     * 输出世界坐标 + 局部线性拟合（给出线的走向方程），便于判断是否 Voronoi 边。</p>
     */
    /**
     * 把 finalE 的错层断裂画回图上：绿像素 = 相邻格 |Δe| > thr 的位置。
     * 同时打印成簇的线段坐标（bbox + 走向），供与用户圈的位置对账。
     */
    private static void paintSeamOverlay(File dir, double[][] a, int n, int cx, int cz,
                                         int half, int step, String name, double thr) throws Exception {
        boolean[][] seam = new boolean[n][n];
        int marks = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                if (Math.abs(a[j][i + 1] - a[j][i]) > thr) {
                    seam[j][i] = true; seam[j][i + 1] = true; marks++;
                }
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                if (Math.abs(a[j + 1][i] - a[j][i]) > thr) {
                    seam[j][i] = true; seam[j + 1][i] = true; marks++;
                }
            }
        }
        // 用与 11_finalE 相同的配色重画，再叠绿标记
        double mn = Double.POSITIVE_INFINITY, mx = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (Double.isFinite(a[j][i])) {
                    mn = Math.min(mn, a[j][i]); mx = Math.max(mx, a[j][i]);
                }
            }
        }
        double m = Math.max(Math.abs(mn), Math.abs(mx));
        if (m <= 1e-12) m = 1.0;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (seam[j][i]) {
                    img.setRGB(i, j, 0x00FF00);   // 纯绿 = 断裂
                    continue;
                }
                double v = Math.max(-1.0, Math.min(1.0, a[j][i] / m));
                int red, green, blue;
                if (v >= 0) {
                    red = (int) Math.round(255 * v);
                    green = (int) Math.round(60 * v);
                    blue = (int) Math.round(60 * v);
                } else {
                    red = (int) Math.round(60 * -v);
                    green = (int) Math.round(90 * -v);
                    blue = (int) Math.round(255 * -v);
                }
                img.setRGB(i, j, (red << 16) | (green << 8) | blue);
            }
        }
        ImageIO.write(img, "png", new File(dir, name + ".png"));
        System.out.printf(Locale.ROOT,
                "%n[断裂叠层] %s：|Δe|>%.2f 的标记对 %d 个 → build/pipeline/%s.png%n",
                name, thr, marks, name);

        // 成簇打印：把相邻 15 格内的标记归为一簇，输出 bbox 与世界坐标
        boolean[] used = new boolean[n * n];
        int clusters = 0;
        int[] queue = new int[n * n];
        for (int j0 = 0; j0 < n; j0++) {
            for (int i0 = 0; i0 < n; i0++) {
                if (!seam[j0][i0] || used[j0 * n + i0]) continue;
                int head = 0, tail = 0;
                queue[tail++] = j0 * n + i0;
                used[j0 * n + i0] = true;
                int minI = i0, maxI = i0, minJ = j0, maxJ = j0, cnt = 0;
                while (head < tail) {
                    int cur = queue[head++];
                    int ci = cur % n, cj = cur / n;
                    cnt++;
                    minI = Math.min(minI, ci); maxI = Math.max(maxI, ci);
                    minJ = Math.min(minJ, cj); maxJ = Math.max(maxJ, cj);
                    for (int dj = -15; dj <= 15; dj++) {
                        for (int di = -15; di <= 15; di++) {
                            int ni = ci + di, nj = cj + dj;
                            if (ni < 0 || nj < 0 || ni >= n || nj >= n) continue;
                            if (!seam[nj][ni] || used[nj * n + ni]) continue;
                            used[nj * n + ni] = true;
                            queue[tail++] = nj * n + ni;
                        }
                    }
                }
                if (cnt < 30) continue;   // 太小不成"线"
                clusters++;
                System.out.printf(Locale.ROOT,
                        "  簇#%d %d格  块bbox x[%d..%d] z[%d..%d]  尺寸 %dx%d%n",
                        clusters, cnt,
                        cx - half + minI * step, cx - half + maxI * step,
                        cz - half + minJ * step, cz - half + maxJ * step,
                        (maxI - minI + 1) * step, (maxJ - minJ + 1) * step);
            }
        }
        System.out.printf(Locale.ROOT, "  共 %d 个成簇断裂（≥30 标记格）%n", clusters);
    }

    private static void locateThinSeams(double[][] a, int n, int cx, int cz,
                                        int half, int step) {
        // 用 P99.5 梯度做阈值：只有最强的那一小撮才算"跳变"
        double[] grads = new double[n * n];
        int k = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double dx = i + 1 < n ? Math.abs(a[j][i + 1] - a[j][i]) : 0;
                double dz = j + 1 < n ? Math.abs(a[j + 1][i] - a[j][i]) : 0;
                grads[k++] = dx + dz;
            }
        }
        double[] sorted = grads.clone();
        Arrays.sort(sorted);
        double thr = sorted[(int) (0.995 * (sorted.length - 1))];

        record Pt(int i, int j, double g) { }
        List<Pt> pts = new ArrayList<>();
        for (int j = 1; j + 1 < n; j++) {
            for (int i = 1; i + 1 < n; i++) {
                double g = grads[j * n + i];
                if (g < thr) continue;
                // "孤立细线"：左右 4 格与上下 4 格的梯度都远小于它
                double nb = 0;
                int cnt = 0;
                for (int d = -4; d <= 4; d++) {
                    if (d == 0) continue;
                    int ii = i + d, jj = j + d;
                    if (ii > 0 && ii < n) { nb = Math.max(nb, grads[j * n + ii]); cnt++; }
                    if (jj > 0 && jj < n) { nb = Math.max(nb, grads[jj * n + i]); cnt++; }
                }
                // 邻居也很亮 ⇒ 宽亮带（河道），排除
                if (cnt > 0 && nb > g * 0.55) continue;
                pts.add(new Pt(i, j, g));
            }
        }
        System.out.printf(Locale.ROOT, "阈值 P99.5=%.6f，孤立细线点 %d 个%n", thr, pts.size());
        if (pts.isEmpty()) return;

        // 分簇：按空间距离 15 格聚类，每簇给 bbox + 线性拟合
        boolean[] used = new boolean[pts.size()];
        int clusterCount = 0;
        for (int s = 0; s < pts.size() && clusterCount < 8; s++) {
            if (used[s]) continue;
            List<Pt> cluster = new ArrayList<>();
            ArrayDeque<Integer> q = new ArrayDeque<>();
            q.add(s);
            used[s] = true;
            while (!q.isEmpty()) {
                int u = q.poll();
                cluster.add(pts.get(u));
                for (int v = 0; v < pts.size(); v++) {
                    if (used[v]) continue;
                    if (Math.abs(pts.get(v).i() - pts.get(u).i()) <= 15
                            && Math.abs(pts.get(v).j() - pts.get(u).j()) <= 15) {
                        used[v] = true;
                        q.add(v);
                    }
                }
            }
            if (cluster.size() < 4) continue;   // 4 点以上即报（细线可能很短）
            clusterCount++;
            int minI = Integer.MAX_VALUE, maxI = -1, minJ = Integer.MAX_VALUE, maxJ = -1;
            double sx = 0, sz = 0, sxx = 0, sxz = 0;
            int m = cluster.size();
            for (Pt pt : cluster) {
                minI = Math.min(minI, pt.i()); maxI = Math.max(maxI, pt.i());
                minJ = Math.min(minJ, pt.j()); maxJ = Math.max(maxJ, pt.j());
                double wx = cx - half + pt.i() * (double) step;
                double wz = cz - half + pt.j() * (double) step;
                sx += wx; sz += wz; sxx += wx * wx; sxz += wx * wz;
            }
            double meanX = sx / m, meanZ = sz / m;
            double denom = sxx - m * meanX * meanX;
            double slope = Math.abs(denom) > 1e-9 ? (sxz - m * meanX * meanZ) / denom : Double.NaN;
            double intercept = meanZ - slope * meanX;
            System.out.printf(Locale.ROOT,
                    "  簇#%d  %d 点  世界bbox x[%d..%d] z[%d..%d]  "
                            + "拟合 z = %.4f·x %+.1f  （走向 %.1f°）%n",
                    clusterCount, m,
                    cx - half + minI * step, cx - half + maxI * step,
                    cz - half + minJ * step, cz - half + maxJ * step,
                    slope, intercept, Math.toDegrees(Math.atan(slope)));
        }
    }

    private static double clampBig(double v) {
        return v > 1e5 ? 1e5 : v;
    }

    private static double[] flatten(double[][] a, int n) {
        double[] f = new double[n * n];
        int k = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) f[k++] = a[j][i];
        }
        return f;
    }

    private static double pct(double[] sorted, double p) {
        int k = (int) Math.round(p * (sorted.length - 1));
        return sorted[Math.max(0, Math.min(sorted.length - 1, k))];
    }

    private static void writeImage(File dir, String name, double[][] a, int n,
                                   double lo, double hi, boolean signed) throws Exception {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        // ★ 2026-11-20 修正：量程必须覆盖【真实极值】，否则超范围值被 clamp 成纯色块，
        //   渲染出"假硬边界"误导判读（图 07 的红色多边形就是 P99 截断造成的假象）。
        //   现在用真实 min/max；signed 用对称量程。
        double mn = Double.POSITIVE_INFINITY, mx = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double v = a[j][i];
                if (Double.isFinite(v)) {
                    mn = Math.min(mn, v);
                    mx = Math.max(mx, v);
                }
            }
        }
        if (!Double.isFinite(mn) || !Double.isFinite(mx)) { mn = 0; mx = 1; }
        if (signed) {
            // 双向：以 0 为中心，蓝负红正。量程取真实极值，绝不 clamp 出假边界。
            double m = Math.max(Math.abs(mn), Math.abs(mx));
            if (m <= 1e-12) m = 1.0;
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    double v = a[j][i] / m;
                    v = Math.max(-1.0, Math.min(1.0, v));
                    // 色带：-1 深蓝 → 0 近黑 → +1 亮红（线性亮度便于判读数值大小）
                    int red, green, blue;
                    if (v >= 0) {
                        red = (int) Math.round(255 * v);
                        green = (int) Math.round(60 * v);
                        blue = (int) Math.round(60 * v);
                    } else {
                        red = (int) Math.round(60 * -v);
                        green = (int) Math.round(90 * -v);
                        blue = (int) Math.round(255 * -v);
                    }
                    img.setRGB(i, j, (red << 16) | (green << 8) | blue);
                }
            }
            System.out.printf(Locale.ROOT, "      [signed 量程 ±%.6f（真实）]%n", m);
        } else {
            double span = Math.max(1e-12, mx - mn);
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    double v = (a[j][i] - mn) / span;
                    v = Math.max(0.0, Math.min(1.0, v));
                    int gray = (int) Math.round(255 * v);
                    img.setRGB(i, j, (gray << 16) | (gray << 8) | gray);
                }
            }
            System.out.printf(Locale.ROOT, "      [灰度量程 %.6f .. %.6f（真实）]%n", mn, mx);
        }
        ImageIO.write(img, "png", new File(dir, name + ".png"));

        // ★ 额外出一张【斜率图】：只对 >0 部分做中位数拉伸，专门显示"跳变/台阶"。
        //   跳变在图上是亮线；平缓区域全黑 ⇒ 一眼看出接缝走向，不受整体起伏干扰。
        writeJumpMap(dir, name + "_JUMP", a, n);
    }

    /**
     * 跳变图：|∂/∂x| + |∂/∂z|，按 P99 拉伸。
     * <p>这是判"有没有台阶/错层"最直接的图：连续场上只有极值处微亮，
     * 台阶处会连成清晰的亮线。</p>
     */
    private static void writeJumpMap(File dir, String name, double[][] a, int n) throws Exception {
        double[] g = new double[n * n];
        int k = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double dx = i + 1 < n ? Math.abs(a[j][i + 1] - a[j][i]) : 0;
                double dz = j + 1 < n ? Math.abs(a[j + 1][i] - a[j][i]) : 0;
                g[k++] = dx + dz;
            }
        }
        double[] sorted = g.clone();
        Arrays.sort(sorted);
        double cap = sorted[Math.min(sorted.length - 1, (int) (0.99 * sorted.length))];
        if (!(cap > 1e-12)) cap = 1e-12;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double v = Math.min(1.0, g[j * n + i] / cap);
                // sqrt 提亮弱信号，便于看走向
                v = Math.sqrt(v);
                int gray = (int) Math.round(255 * v);
                img.setRGB(i, j, (gray << 16) | (gray << 8) | gray);
            }
        }
        ImageIO.write(img, "png", new File(dir, name + ".png"));
    }

    /**
     * 最终高度的<b>无阴影</b>着色图（测试判读用）。
     *
     * <p>⚠ 用户 2026-11-20 明确：测试阶段<b>不要加阴影</b>——光影会把真实起伏和
     * 渲染伪影混在一起，容易误判。展示时才需要美化。故本图只按高度上色，
     * 每个像素的亮度/色相<b>只由高度决定</b>，不含任何光照或坡度项。</p>
     *
     * <ul>
     *   <li>{@code 99_height_plain}：连续色带（深蓝→绿→黄→棕→白），纯高度映射；</li>
     *   <li>{@code 99_height_bands}：等高线分带（每 10 格一档硬色），台阶/错层一眼可见。</li>
     * </ul>
     */
    private static void writePlainHeight(File dir, double[][] h, int n) throws Exception {
        double mn = Double.POSITIVE_INFINITY, mx = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (Double.isFinite(h[j][i])) {
                    mn = Math.min(mn, h[j][i]);
                    mx = Math.max(mx, h[j][i]);
                }
            }
        }
        if (!Double.isFinite(mn) || !Double.isFinite(mx)) { mn = 0; mx = 1; }

        // ① 纯高度连续色带
        BufferedImage plain = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double v = (h[j][i] - mn) / Math.max(1e-9, mx - mn);
                v = Math.max(0.0, Math.min(1.0, v));
                int r, g, b;
                if (v < 0.25) {
                    double t = v / 0.25;
                    r = 30; g = (int) (40 + 120 * t); b = (int) (120 + 100 * t);
                } else if (v < 0.5) {
                    double t = (v - 0.25) / 0.25;
                    r = (int) (30 + 60 * t); g = (int) (160 + 30 * t); b = (int) (220 - 150 * t);
                } else if (v < 0.75) {
                    double t = (v - 0.5) / 0.25;
                    r = (int) (90 + 140 * t); g = (int) (190 + 10 * t); b = (int) (70 + 10 * t);
                } else {
                    double t = (v - 0.75) / 0.25;
                    r = (int) (230 + 25 * t); g = (int) (200 - 60 * t); b = (int) (80 + 170 * t);
                }
                plain.setRGB(i, j, (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b));
            }
        }
        ImageIO.write(plain, "png", new File(dir, "99_height_plain.png"));

        // ② 等高线分带：每 10 格一档，档间用硬色。台阶 = 相邻档的直接分界。
        int band = 10;
        int minBand = (int) Math.floor(mn / band);
        BufferedImage bands = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int k = (int) Math.floor(h[j][i] / band) - minBand;
                int c = (int) Math.round(255.0 * (k % 20) / 19.0);
                // 奇偶档反转，避免相邻档颜色接近
                int col = (k % 2 == 0) ? c : 255 - c;
                bands.setRGB(i, j, (col << 16) | (col << 8) | col);
            }
        }
        ImageIO.write(bands, "png", new File(dir, "99_height_bands.png"));

        System.out.printf(Locale.ROOT,
                "%n[无阴影高度图] 高度范围 %.2f .. %.2f 格；等高线分带 %.0f 格/档%n",
                mn, mx, (double) band);
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private PipelineStageRender() { }
}