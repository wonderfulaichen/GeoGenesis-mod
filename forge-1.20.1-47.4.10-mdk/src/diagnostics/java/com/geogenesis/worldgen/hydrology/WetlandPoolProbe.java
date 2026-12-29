package com.geogenesis.worldgen.hydrology;

import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * 湿地积水坑取证（2026-12-27 起；2026-12-28 加形态指标/图）：只读生产 Cell（getChunkCells），量：
 * <ol>
 *   <li>湿地分布：wetland≥0.03 / ≥0.45 的格数、其中湖/河/干占比；</li>
 *   <li>湖/坑连通分量的大小、深浅、面积直方图，以及湖/河与干地的坡度分布
 *       （确认"大小深浅不一"且不冒 1~2 格单点噪点）；</li>
 *   <li>湿地天然洼地 gap 分档；</li>
 *   <li>输出 4× 块级 PNG（灰=干地高度、蓝=湖/坑、青=河）到 {@code build/wetland-probe/}。</li>
 * </ol>
 *
 * <pre>{@code
 * gradlew runWetlandPoolProbe -PprobeArgs="seed,cx,cz,size"
 * gradlew runWetlandPoolProbe -PprobeArgs="seed,scanHalf,scanStep"   // 先找湿地中心
 * }</pre>
 */
public final class WetlandPoolProbe {

    private WetlandPoolProbe() { }

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length > 0 ? Long.parseLong(a[0]) : 9139912035078620160L;
        if (a.length == 3) {
            findWetland(seed, Integer.parseInt(a[1]), Integer.parseInt(a[2]));
            return;
        }
        if (a.length >= 5 && "hollow".equals(a[4])) {
            hollowStats(seed, Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
            return;
        }
        int cx = a.length > 1 ? Integer.parseInt(a[1]) : -540;
        int cz = a.length > 2 ? Integer.parseInt(a[2]) : 1137;
        int size = a.length > 3 ? Integer.parseInt(a[3]) : 192;
        report(seed, cx, cz, size);
    }

    /** 扫 B 场 wetland（只采 sample，不触发侵蚀 tile）：给出湿地最密的 192² 块窗口中心。 */
    private static void findWetland(long seed, int half, int step) {
        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(tp, HeightProfile.v2(), true);
        gen.seed(seed);
        double hs = tp.horizontalScale();
        int n = 2 * half / step + 1;
        double[][] w = new double[n][n];
        int bestX = 0, bestZ = 0; double best = -1;
        int win = Math.max(1, 192 / step);
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            Cell c = gen.sample((i * step - half) / hs, (j * step - half) / hs);
            w[j][i] = c.wetland;
        }
        double[] sum = new double[n * n];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            double s = w[j][i];
            sum[j * n + i] = s + (i > 0 ? sum[j * n + i - 1] : 0) + (j > 0 ? sum[(j - 1) * n + i] : 0)
                    - (i > 0 && j > 0 ? sum[(j - 1) * n + i - 1] : 0);
        }
        for (int j = win; j < n; j++) for (int i = win; i < n; i++) {
            double s = sum[j * n + i] - sum[(j - win) * n + i] - sum[j * n + i - win]
                    + sum[(j - win) * n + i - win];
            if (s > best) { best = s; bestX = i - win / 2; bestZ = j - win / 2; }
        }
        int wcx = bestX * step - half, wcz = bestZ * step - half;
        System.out.printf(Locale.ROOT, "wetland scan seed=%d window192 best center=(%d,%d) sumWetland=%.1f%n",
                seed, wcx, wcz, best);
    }

    /** 直测洼地深度场（快，不起 chunk/水文）：覆盖率 / 分档 / 连通分量。 */
    private static void hollowStats(long seed, int cx, int cz, int size) throws Exception {
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            gen.seed(seed);
            double hs = params.horizontalScale();
            int ox = cx - size / 2, oz = cz - size / 2;
            int[] hist = new int[6]; // 0, (0,.25], (.25,.5], (.5,1], (1,1.5], >1.5
            double max = 0, sum = 0; int any = 0;
            boolean[][] pit = new boolean[size][size];
            for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
                double d = gen.wetlandHollowAt((ox + x) / hs, (oz + z) / hs);
                max = Math.max(max, d); sum += d;
                if (d > 0.05) any++;
                hist[d <= 0.0 ? 0 : d <= 0.25 ? 1 : d <= 0.5 ? 2 : d <= 1.0 ? 3 : d <= 1.5 ? 4 : 5]++;
                if (d >= 1.0) pit[x][z] = true;
            }
            int tot = size * size;
            System.out.printf(Locale.ROOT,
                    "hollow seed=%d center=(%d,%d) size=%d  均深=%.3f max=%.2f any(>0.05)=%.1f%%  分布 0/<=.25/<=.5/<=1/<=1.5/>1.5: %d %d %d %d %d %d%n",
                    seed, cx, cz, size, sum / tot, max, 100.0 * any / tot,
                    hist[0], hist[1], hist[2], hist[3], hist[4], hist[5]);
            int comps = 0, maxComp = 0, cells = 0;
            boolean[][] seen = new boolean[size][size];
            int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
            for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
                if (!pit[x][z] || seen[x][z]) continue;
                int n = 0;
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{x, z}); seen[x][z] = true;
                while (!q.isEmpty()) {
                    int[] p = q.poll(); n++;
                    for (int d = 0; d < 4; d++) {
                        int nx = p[0] + dx[d], nz = p[1] + dz[d];
                        if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                        if (pit[nx][nz] && !seen[nx][nz]) { seen[nx][nz] = true; q.add(new int[]{nx, nz}); }
                    }
                }
                comps++; cells += n; maxComp = Math.max(maxComp, n);
            }
            System.out.printf(Locale.ROOT, "  pit(>=1.0块) 格=%d(%.1f%%) 分量=%d 最大=%d 均面积=%.1f%n",
                    cells, 100.0 * cells / tot, comps, maxComp, comps == 0 ? 0 : cells / (double) comps);
        }
    }

    private static void report(long seed, int cx, int cz, int size) throws Exception {
        int ox = cx - size / 2, oz = cz - size / 2;
        Cell[][] g;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            g = LakeShoreWallMetrics.sampleCells(terrain, ox, oz, size);
        }
        int tot = 0, w03 = 0, w20 = 0, w45 = 0, w45Lake = 0, w45Rhine = 0, w45Dry = 0;
        int[] gapHist = new int[5]; // <0.05, 0.05..0.25, 0.25..0.5, 0.5..1.0, >=1.0
        double maxGapW45 = 0, maxGapW03 = 0;
        boolean[][] hole45 = new boolean[size][size];
        boolean[][] hole03 = new boolean[size][size];
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = g[x][z];
            if (c == null) continue;
            tot++;
            boolean wet = LakeShoreWallMetrics.wet(c);
            double gap = c.riverSurfaceY - c.height;
            if (c.wetland >= 0.03) maxGapW03 = Math.max(maxGapW03, wet ? 0 : gap);
            if (c.wetland >= 0.03) {
                w03++;
                if (!wet && gap >= 0.01) hole03[x][z] = true;
            }
            if (c.wetland >= 0.25) w20++;
            if (c.wetland >= 0.45) {
                w45++;
                if (c.lakeMask) w45Lake++;
                else if (wet) w45Rhine++;
                else { w45Dry++; }
                if (!wet) {
                    maxGapW45 = Math.max(maxGapW45, gap);
                    int b = gap < 0.05 ? 0 : gap < 0.25 ? 1 : gap < 0.5 ? 2 : gap < 1.0 ? 3 : 4;
                    gapHist[b]++;
                    if (gap >= 0.01) hole45[x][z] = true;
                }
            }
        }
        System.out.printf(Locale.ROOT, "seed=%d center=(%d,%d) size=%d  总=%d%n", seed, cx, cz, size, tot);
        System.out.printf(Locale.ROOT, "  湿地分布 wetland>=0.03: %d (%.1f%%)  >=0.25: %d (%.1f%%)  >=0.45: %d (%.1f%%)%n",
                w03, 100.0 * w03 / tot, w20, 100.0 * w20 / tot, w45, 100.0 * w45 / tot);
        System.out.printf(Locale.ROOT, "  wetland>=0.45 明细：湖 %d / 河 %d / 干 %d%n", w45Lake, w45Rhine, w45Dry);
        System.out.printf(Locale.ROOT, "  干湿地格 gap=逃逸高程−地面 分档(<0.05/0.05-0.25/0.25-0.5/0.5-1/>=1): %d %d %d %d %d  max=%.2f%n",
                gapHist[0], gapHist[1], gapHist[2], gapHist[3], gapHist[4], maxGapW45);
        System.out.printf(Locale.ROOT, "  wetland>=0.03 干格最大 gap=%.2f%n", maxGapW03);
        summary("wetland>=0.45 天然洼地(gap>=0.25)", hole45, size, g, 0.25);
        summary("wetland>=0.03 天然洼地(gap>=0.25)", hole03, size, g, 0.25);
        summary("wetland>=0.45 天然洼地(gap>=0.5)", hole45, size, g, 0.5);
        poolStats("全窗", g, size, g, null);
        poolStats("wetland>=0.03", g, size, g, 0.03);
        gradientStats(g, size);
        poolSizeHistogram(g, size);
        writeMap(g, size, ox, oz);
    }

    /** 生产 Cell → 192² 块级图（4x 放大）：灰=干地高度，蓝=湖/坑（深浅），青=河。 */
    private static void writeMap(Cell[][] g, int size, int ox, int oz) throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(
                size * 4, size * 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        double lo = 1e9, hi = -1e9;
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = g[x][z];
            if (c == null) continue;
            lo = Math.min(lo, c.height); hi = Math.max(hi, c.height);
        }
        double span = Math.max(1.0, hi - lo);
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = g[x][z];
            int rgb;
            if (c == null) rgb = 0x202020;
            else if (c.lakeMask) {
                double d = Math.max(0.0, c.riverSurfaceY - c.height);
                int b = (int) Math.max(80, 230 - 35 * d);
                rgb = (40 << 16) | (110 << 8) | b;
            } else if (LakeShoreWallMetrics.wet(c)) {
                rgb = (0 << 16) | (200 << 8) | 200;
            } else {
                int v = (int) (40 + 190 * (c.height - lo) / span);
                rgb = (v << 16) | (v << 8) | v;
            }
            for (int dy = 0; dy < 4; dy++) for (int dx = 0; dx < 4; dx++) {
                img.setRGB(x * 4 + dx, z * 4 + dy, rgb);
            }
        }
        Path out = Path.of("build", "wetland-probe");
        java.nio.file.Files.createDirectories(out);
        Path file = out.resolve("map-" + ox + "_" + oz + "-" + size + ".png");
        javax.imageio.ImageIO.write(img, "png", file.toFile());
        System.out.println("  MAP=" + file.toAbsolutePath());
    }

    /** 坡度分布：湖格 vs 湿地干格（gradient 为无量纲每块抬升）。 */
    private static void gradientStats(Cell[][] g, int size) {
        java.util.List<Double> wet = new java.util.ArrayList<>();
        java.util.List<Double> dry = new java.util.ArrayList<>();
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = g[x][z];
            if (c == null || c.wetland < 0.03) continue;
            if (c.lakeMask || LakeShoreWallMetrics.wet(c)) wet.add((double) c.gradient);
            else dry.add((double) c.gradient);
        }
        printQuantiles("湿地水格(湖/河) gradient", wet);
        printQuantiles("湿地干格 gradient", dry);
    }

    private static void printQuantiles(String name, java.util.List<Double> vals) {
        if (vals.isEmpty()) { System.out.println("  " + name + ": 无"); return; }
        java.util.Collections.sort(vals);
        System.out.printf(Locale.ROOT, "  %s: n=%d P10=%.3f P50=%.3f P90=%.3f max=%.3f%n",
                name, vals.size(), pct(vals, 0.10), pct(vals, 0.50), pct(vals, 0.90),
                vals.get(vals.size() - 1));
    }

    private static double pct(java.util.List<Double> sorted, double q) {
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.floor(q * sorted.size())));
    }

    /** 全部湖/坑分量面积直方图（确认"密集且大小不一"而不是单格噪点）。 */
    private static void poolSizeHistogram(Cell[][] g, int size) {
        boolean[][] mask = new boolean[size][size];
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = g[x][z];
            if (c != null && c.lakeMask) mask[x][z] = true;
        }
        int[] bins = new int[8];
        int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
        boolean[][] seen = new boolean[size][size];
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            if (!mask[x][z] || seen[x][z]) continue;
            int n = 0;
            ArrayDeque<int[]> q = new ArrayDeque<>();
            q.add(new int[]{x, z}); seen[x][z] = true;
            while (!q.isEmpty()) {
                int[] p = q.poll(); n++;
                for (int d = 0; d < 4; d++) {
                    int nx = p[0] + dx[d], nz = p[1] + dz[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    if (mask[nx][nz] && !seen[nx][nz]) { seen[nx][nz] = true; q.add(new int[]{nx, nz}); }
                }
            }
            int b = n == 1 ? 0 : n == 2 ? 1 : n <= 5 ? 2 : n <= 15 ? 3
                    : n <= 31 ? 4 : n <= 63 ? 5 : n <= 255 ? 6 : 7;
            bins[b]++;
        }
        System.out.printf(Locale.ROOT,
                "  湖/坑分量面积直方图 1/2/3-5/6-15/16-31/32-63/64-255/>=256: %d %d %d %d %d %d %d %d%n",
                bins[0], bins[1], bins[2], bins[3], bins[4], bins[5], bins[6], bins[7]);
    }

    /** 湖（含湿地小湖/坑）统计：湖格数、4 邻连通分量大小、深度、单独散点。 */
    private static void poolStats(String name, Cell[][] g, int size, Cell[][] all, Double minWetland) {
        boolean[][] mask = new boolean[size][size];
        int lakes = 0; double depthSum = 0, depthMax = 0, depthMin = 1e9;
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = g[x][z];
            if (c == null || !c.lakeMask) continue;
            if (minWetland != null && c.wetland < minWetland) continue;
            mask[x][z] = true;
            lakes++;
            double d = c.riverSurfaceY - c.height;
            depthSum += d; depthMax = Math.max(depthMax, d); depthMin = Math.min(depthMin, d);
        }
        int area = 0;
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            Cell c = all[x][z];
            if (c == null) continue;
            if (minWetland == null || c.wetland >= minWetland) area++;
        }
        java.util.List<Integer> sizes = new java.util.ArrayList<>();
        int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
        boolean[][] seen = new boolean[size][size];
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            if (!mask[x][z] || seen[x][z]) continue;
            int n = 0;
            ArrayDeque<int[]> q = new ArrayDeque<>();
            q.add(new int[]{x, z}); seen[x][z] = true;
            while (!q.isEmpty()) {
                int[] p = q.poll(); n++;
                for (int d = 0; d < 4; d++) {
                    int nx = p[0] + dx[d], nz = p[1] + dz[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    if (mask[nx][nz] && !seen[nx][nz]) { seen[nx][nz] = true; q.add(new int[]{nx, nz}); }
                }
            }
            sizes.add(n);
        }
        java.util.Collections.sort(sizes);
        int comps = sizes.size();
        int tiny = 0, big = 0;
        for (int v : sizes) { if (v <= 2) tiny++; if (v >= 32) big++; }
        double p50 = comps == 0 ? 0 : sizes.get(comps / 2);
        double p90 = comps == 0 ? 0 : sizes.get((int) (comps * 0.9));
        System.out.printf(Locale.ROOT,
                "  [湖/坑 %s] 湖格=%d(%.1f%% of %d) 分量=%d 大小 P50=%.0f P90=%.0f max=%d 散点(<=2)=%d 大(>=32)=%d 深 min=%.2f avg=%.2f max=%.2f%n",
                name, lakes, 100.0 * lakes / Math.max(1, area), area, comps, p50, p90,
                comps == 0 ? 0 : sizes.get(comps - 1), tiny, big,
                lakes == 0 ? 0 : depthMin, lakes == 0 ? 0 : depthSum / lakes, depthMax);
    }

    private static void summary(String name, boolean[][] mask, int size, Cell[][] g, double minGap) {
        boolean[][] seen = new boolean[size][size];
        int comps = 0, cells = 0, maxComp = 0, comps3 = 0;
        double maxDepth = 0;
        int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            if (!mask[x][z] || seen[x][z]) continue;
            int n = 0; double dmax = 0;
            ArrayDeque<int[]> q = new ArrayDeque<>();
            q.add(new int[]{x, z}); seen[x][z] = true;
            while (!q.isEmpty()) {
                int[] p = q.poll();
                Cell c = g[p[0]][p[1]];
                double gap = c.riverSurfaceY - c.height;
                if (gap < minGap) continue;
                n++; if (gap > dmax) dmax = gap;
                for (int d = 0; d < 4; d++) {
                    int nx = p[0] + dx[d], nz = p[1] + dz[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    if (mask[nx][nz] && !seen[nx][nz]) { seen[nx][nz] = true; q.add(new int[]{nx, nz}); }
                }
            }
            if (n > 0) {
                comps++; cells += n; if (n > maxComp) maxComp = n;
                if (n >= 3) comps3++;
                if (dmax > maxDepth) maxDepth = dmax;
            }
        }
        System.out.printf(Locale.ROOT, "  %s: 分量=%d(>=3格 %d) 格=%d 最大=%d 最深gap=%.2f%n",
                name, comps, comps3, cells, maxComp, maxDepth);
    }
}
