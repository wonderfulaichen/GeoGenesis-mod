package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.hydrology.HydrologyBlockCarvedColumn;
import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics;
import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics.Wall;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 水文现象归属取证（<b>只读</b>）：同一窗口同时读取【生产 Cell 发布字段】与
 * 【本 region 水文管线原始场】（{@code discharge / channel / lake / resolved / waterSurface}），
 * 用于回答"某处为什么有/没有水"——是把图像现象归因为地形、设计门限还是发布缺陷的证据。
 *
 * <p>不重跑任何模型：Cell 来自 {@code getChunkCells}，原始场来自与生产同构造的
 * {@link ModelHydrologyProvider#pipeForProbe}。不写世界、不改产出、无 PASS/FAIL。</p>
 *
 * <pre>{@code
 * gradlew runHydrologyEvidenceProbe -PprobeArgs="seed,cx,cz,size,tag[,focusX,focusZ]"
 * }</pre>
 */
public final class HydrologyEvidenceProbe {

    private HydrologyEvidenceProbe() {
    }

    private static final int[] DX8 = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ8 = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final double SOURCE_CELLS = Double.parseDouble(
            System.getProperty("geogenesis.skeletonSourceCells", "40"));
    private static final int ASCII_STEP_BLOCKS = 4;

    public static void main(String[] args) throws Exception {
        System.out.println("PROBE_JAVA=" + System.getProperty("java.version"));
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length > 0 ? Long.parseLong(a[0]) : 9139912035078620160L;
        int cx = a.length > 1 ? Integer.parseInt(a[1]) : -34150;
        int cz = a.length > 2 ? Integer.parseInt(a[2]) : -30950;
        int size = a.length > 3 ? Math.max(16, Integer.parseInt(a[3])) : 192;
        String tag = ProbePaths.sanitizeSegment(a.length > 4 ? a[4]
                : seed + "-" + cx + "-" + cz + "-" + size);
        int fx = a.length > 5 ? Integer.parseInt(a[5]) : Integer.MIN_VALUE;
        int fz = a.length > 6 ? Integer.parseInt(a[6]) : Integer.MIN_VALUE;
        int ox = cx - size / 2, oz = cz - size / 2;

        StringBuilder out = new StringBuilder();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            String warm = System.getProperty("geogenesis.probeWarmChunk");
            if (warm != null && warm.contains(",")) {
                String[] wc = warm.split(",");
                terrain.getChunkCells(Integer.parseInt(wc[0]), Integer.parseInt(wc[1]));
            }
            String warmSamples = System.getProperty("geogenesis.probeWarmSamples");
            if (warmSamples != null) {
                int cnt = Integer.parseInt(warmSamples);
                for (int i = 0; i < cnt; i++) {
                    terrain.sampleHeight(3200 + (i % 97) * 0.25, 3200 + (i / 97) * 0.25);
                }
            }
            Cell[][] grid = LakeShoreWallMetrics.sampleCells(terrain, ox, oz, size);
            try (ProcessModelTerrainInput input = ProcessModelTerrainInput.borrow(gen);
                 ModelHydrologyProvider prov = new ModelHydrologyProvider(input, seed)) {
                report(out, grid, prov, input, seed, cx, cz, size, ox, oz, fx, fz);
            }
        }
        Path dir = Path.of("build", "visual-baseline", tag);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("evidence.txt"), out);
        System.out.print(out);
        System.out.println("EVIDENCE=" + dir.resolve("evidence.txt").toAbsolutePath());
    }

    private static void report(StringBuilder out, Cell[][] g, ModelHydrologyProvider prov,
                               ProcessModelTerrainInput input, long seed, int cx, int cz,
                               int size, int ox, int oz, int fx, int fz) {
        HydrologyPipeline.Result p = prov.pipeForProbe(cx, cz);
        int[] f = prov.windowFrameForProbe(cx, cz);
        int pox = f[0], poz = f[1], step = f[2], n = f[3];
        double runoff = p.lakeResult() != null ? p.lakeResult().runoffPerCell() : 0;
        double sourceAccum = SOURCE_CELLS * runoff;
        out.append("=== 水文现象归属取证（生产 Cell + 本 region 管线原始场）===\n");
        out.append(String.format(Locale.ROOT,
                "seed=%d center=(%d,%d) size=%d view=[%d,%d]..[%d,%d] HIER=%s%n",
                seed, cx, cz, size, ox, oz, ox + size - 1, oz + size - 1,
                ModelHydrologyProvider.hierarchical()));
        out.append(String.format(Locale.ROOT,
                "region窗口 origin=(%d,%d) step=%d blocks nx=%d；runoffPerCell=%.6f "
                        + "骨架源门限=%d格⇒%.3f（discharge 单位）%n",
                pox, poz, step, n, runoff, (int) SOURCE_CELLS, sourceAccum));
        int[] count = new int[4];
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) count[classify(g[x][z])]++;
        out.append(String.format(Locale.ROOT,
                "Cell 分类：海=%d 湖=%d 河=%d 陆=%d%n", count[0], count[1], count[2], count[3]));
        asciiMaps(out, g, p, pox, poz, step, n, sourceAccum, size, ox, oz);
        profiles(out, g, size);
        dryDepressions(out, g, p, pox, poz, step, n, sourceAccum, size, ox, oz);
        lakeCheck(out, g, size, ox, oz, prov, input, fx, fz);
    }

    /** 0=海 1=湖 2=河 3=陆。 */
    private static int classify(Cell c) {
        if (c == null) return 3;
        if (c.isWater() && !c.lakeMask) return 0;
        if (c.lakeMask) return 1;
        return c.riverType != 0 ? 2 : 3;
    }

    private static int pipeIndex(int bx, int bz, int pox, int poz, int step, int n) {
        int gi = (int) Math.round((bx - pox) / (double) step);
        int gj = (int) Math.round((bz - poz) / (double) step);
        return gi < 0 || gj < 0 || gi >= n || gj >= n ? -1 : gi * n + gj;
    }

    private static boolean localMin(Cell[][] g, int x, int z, int size) {
        double h = g[x][z].height;
        for (int d = 0; d < 8; d++) {
            int nx = x + DX8[d], nz = z + DZ8[d];
            if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
            if (g[nx][nz] != null && g[nx][nz].height < h) return false;
        }
        return true;
    }

    private static void asciiMaps(StringBuilder out, Cell[][] g, HydrologyPipeline.Result p,
                                  int pox, int poz, int step, int n, double sourceAccum,
                                  int size, int ox, int oz) {
        int st = ASCII_STEP_BLOCKS;
        double hMin = Double.MAX_VALUE, hMax = -Double.MAX_VALUE;
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            if (g[x][z] == null) continue;
            hMin = Math.min(hMin, g[x][z].height);
            hMax = Math.max(hMax, g[x][z].height);
        }
        out.append(String.format(Locale.ROOT,
                "%n[图A 水体/门限] step=%d blocks  S=海 L=湖 ~=河 x=陆且discharge≥源门限 v=陆且8邻局部低点 #=两者  .=陆%n", st));
        for (int z = 0; z < size; z += st) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < size; x += st) {
                int cls = classify(g[x][z]);
                char ch = '.';
                if (cls == 0) ch = 'S';
                else if (cls == 1) ch = 'L';
                else if (cls == 2) ch = '~';
                else {
                    int k = pipeIndex(ox + x, oz + z, pox, poz, step, n);
                    boolean above = k >= 0 && p.resolved()[k] && p.discharge()[k] >= sourceAccum;
                    boolean low = localMin(g, x, z, size);
                    ch = above && low ? '#' : above ? 'x' : low ? 'v' : '.';
                }
                row.append(ch);
            }
            out.append(row).append('\n');
        }
        out.append(String.format(Locale.ROOT,
                "%n[图B 高程分档] 0=最低 9=最高 range=[%.1f,%.1f] blocks（同 step）%n", hMin, hMax));
        for (int z = 0; z < size; z += st) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < size; x += st) {
                int cls = classify(g[x][z]);
                if (cls == 0) row.append('S');
                else if (cls == 1) row.append('L');
                else if (cls == 2) row.append('~');
                else {
                    int lvl = (int) Math.floor(9.999 * (g[x][z].height - hMin) / Math.max(1e-9, hMax - hMin));
                    row.append((char) ('0' + Math.max(0, Math.min(9, lvl))));
                }
            }
            out.append(row).append('\n');
        }
    }

    private static void profiles(StringBuilder out, Cell[][] g, int size) {
        out.append(String.format(Locale.ROOT,
                "%n[剖面] 三条南北向列（x=viewX0+48/96/144），每 4 blocks 一个高度；~=河 L=湖 S=海%n"));
        for (int col = 48; col < size; col += 48) {
            out.append(String.format(Locale.ROOT, "x=+%d: ", col));
            for (int z = 0; z < size; z += 4) {
                int cls = classify(g[col][z]);
                String mark = cls == 0 ? "S" : cls == 1 ? "L" : cls == 2 ? "~" : "";
                out.append(String.format(Locale.ROOT, "%s%.0f ", mark, g[col][z].height));
            }
            out.append('\n');
        }
    }

    private static void dryDepressions(StringBuilder out, Cell[][] g, HydrologyPipeline.Result p,
                                       int pox, int poz, int step, int n, double sourceAccum,
                                       int size, int ox, int oz) {
        List<int[]> rivers = new ArrayList<>();
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            if (classify(g[x][z]) == 2) rivers.add(new int[]{x, z});
        }
        List<double[]> lows = new ArrayList<>();
        int plainAbove = 0, plainAboveLow = 0;
        double maxPlainQ = 0;
        for (int x = 1; x < size - 1; x++) for (int z = 1; z < size - 1; z++) {
            if (classify(g[x][z]) != 3) continue;
            int k = pipeIndex(ox + x, oz + z, pox, poz, step, n);
            if (k < 0) continue;
            double q = p.discharge()[k];
            maxPlainQ = Math.max(maxPlainQ, q);
            boolean low = localMin(g, x, z, size);
            if (q >= sourceAccum && p.resolved()[k]) {
                plainAbove++;
                if (low) plainAboveLow++;
            }
            if (low) {
                lows.add(new double[]{q, x, z, g[x][z].height,
                        p.channel()[k] ? 1 : 0, p.resolved()[k] ? 1 : 0, nearest(rivers, x, z)});
            }
        }
        lows.sort((a, b) -> Double.compare(b[0], a[0]));
        out.append(String.format(Locale.ROOT,
                "%n[干谷取证] 陆格中 discharge≥源门限=%d（其中局部低点=%d）最大陆格 discharge=%.1f（门限=%.1f）%n",
                plainAbove, plainAboveLow, maxPlainQ, sourceAccum));
        out.append("局部低点（非水，按 discharge 降序，前 20）：x z 高程 discharge channel resolved 到最近河(块)%n");
        for (int i = 0; i < Math.min(20, lows.size()); i++) {
            double[] v = lows.get(i);
            out.append(String.format(Locale.ROOT, "  (%d,%d) h=%.1f q=%.1f chan=%d resolved=%d distRiver=%d%n",
                    ox + (int) v[1], oz + (int) v[2], v[3], v[0], (int) v[4], (int) v[5], (int) v[6]));
        }
    }

    private static int nearest(List<int[]> rivers, int x, int z) {
        int best = Integer.MAX_VALUE;
        for (int[] r : rivers) best = Math.min(best, Math.max(Math.abs(r[0] - x), Math.abs(r[1] - z)));
        return best == Integer.MAX_VALUE ? -1 : best;
    }

    /** 逐 chunk 惰性取生产同源的列计划（只读；命中 provider region 缓存）。 */
    private static final class ColumnCache {
        private final ModelHydrologyProvider prov;
        private final Map<Long, List<HydrologyBlockCarvedColumn>> chunks = new HashMap<>();

        ColumnCache(ModelHydrologyProvider prov) {
            this.prov = prov;
        }

        HydrologyBlockCarvedColumn at(int wx, int wz) {
            int cx = Math.floorDiv(wx, 16), cz = Math.floorDiv(wz, 16);
            long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
            List<HydrologyBlockCarvedColumn> cols = chunks.computeIfAbsent(key,
                    k -> prov.columnsForInput(cx, cz));
            return cols.get(Math.floorMod(wx, 16) * 16 + Math.floorMod(wz, 16));
        }
    }

    /** 湖体检 + 水墙度量（尺子在 {@link LakeShoreWallMetrics}，与门禁探针共用）。 */
    private static void lakeCheck(StringBuilder out, Cell[][] g, int size, int ox, int oz,
                                  ModelHydrologyProvider prov, ProcessModelTerrainInput input,
                                  int fx, int fz) {
        List<Wall> walls = LakeShoreWallMetrics.measure(g, ox, oz);
        boolean[][] seen = new boolean[size][size];
        int comps = 0;
        java.util.TreeMap<Double, Integer> levels = new java.util.TreeMap<>();
        out.append(String.format(Locale.ROOT,
                "%n[湖体检] 每个 4 连通湖：面积 / 水位(该水位格数)%n"));
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            if (classify(g[x][z]) != 1 || seen[x][z]) continue;
            java.util.TreeMap<Double, Integer> hist = new java.util.TreeMap<>();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            seen[x][z] = true;
            queue.add(new int[]{x, z});
            int area = 0;
            int minX = size, maxX = -1, minZ = size, maxZ = -1;
            java.util.Set<Long> adjRiver = new java.util.HashSet<>();
            while (!queue.isEmpty()) {
                int[] c = queue.poll();
                area++;
                minX = Math.min(minX, c[0]); maxX = Math.max(maxX, c[0]);
                minZ = Math.min(minZ, c[1]); maxZ = Math.max(maxZ, c[1]);
                double key = levelKey(g[c[0]][c[1]].riverSurfaceY);
                hist.merge(key, 1, Integer::sum);
                levels.merge(key, 1, Integer::sum);
                for (int d = 0; d < 8; d++) {
                    int nx = c[0] + DX8[d], nz = c[1] + DZ8[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    if (classify(g[nx][nz]) == 2) adjRiver.add(((long) nx << 32) ^ (nz & 0xffffffffL));
                }
                for (int d = 0; d < 4; d++) {
                    int nx = c[0] + DX8[d], nz = c[1] + DZ8[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size || seen[nx][nz]) continue;
                    if (classify(g[nx][nz]) == 1) {
                        seen[nx][nz] = true;
                        queue.add(new int[]{nx, nz});
                    }
                }
            }
            StringBuilder lv = new StringBuilder();
            for (var e : hist.entrySet()) {
                lv.append(String.format(Locale.ROOT, " %.2f(%d格)", e.getKey(), e.getValue()));
            }
            double lakeLevel = hist.isEmpty() ? Double.NaN : hist.firstKey();
            int riverN = 0;
            boolean sameLevel = false;
            for (long key : adjRiver) {
                int rx = (int) (key >> 32), rz = (int) (key & 0xffffffffL);
                riverN++;
                Cell rc = g[rx][rz];
                if (rc != null && Math.abs(rc.riverSurfaceY - lakeLevel) <= 0.5) sameLevel = true;
            }
            out.append(String.format(Locale.ROOT,
                    "  湖#%d 面积=%d格 中心=(%d,%d) 邻河格=%d 河面同层=%b 水位:%s%s%n",
                    ++comps, area, ox + (minX + maxX) / 2, oz + (minZ + maxZ) / 2,
                    riverN, sameLevel, lv, hist.size() > 1 ? "（★多水位相连）" : ""));
        }
        out.append(String.format(Locale.ROOT,
                "%n[水墙汇总] 湖格水块侧面外露于空气（4 邻，落块口径；每个湖格用自己的水面）%n"));
        out.append("  全窗  ").append(LakeShoreWallMetrics.tally(walls, null).line()).append('\n');
        for (var e : levels.entrySet()) {
            out.append(String.format(Locale.ROOT, "  水位%.2f ", e.getKey()))
                    .append(LakeShoreWallMetrics.tally(walls, e.getKey()).line()).append('\n');
        }
        ColumnCache cache = new ColumnCache(prov);
        describeWalls(out, "干墙", walls, g, false, ox, oz, cache, input);
        describeWalls(out, "落差墙", walls, g, true, ox, oz, cache, input);
        if (fx >= ox && fz >= oz && fx < ox + size && fz < oz + size) {
            focus(out, g, fx - ox, fz - oz, walls, ox, oz, cache, input, prov);
        }
    }

    private static double levelKey(double surface) {
        return Math.round(surface * 1e6) / 1e6;
    }

    /** 最严重的前 6 条墙 + 最严重一条的逐格图。 */
    private static void describeWalls(StringBuilder out, String name, List<Wall> walls, Cell[][] g,
                                      boolean otherWet, int ox, int oz, ColumnCache cache,
                                      ProcessModelTerrainInput input) {
        Wall worst = null;
        int shown = 0;
        out.append(String.format(Locale.ROOT,
                "%n[最严重%s]（坐标为世界坐标；plan*=provider 发布的列计划；eroded/base=该邻格的侵蚀后/前高度）%n",
                name));
        for (Wall w : walls) {
            if (w.patched() || w.otherWet() != otherWet) continue;
            if (worst == null) worst = w;
            if (shown++ >= 6) continue;
            int wx = ox + w.x(), wz = oz + w.z(), nx = ox + w.nx(), nz = oz + w.nz();
            Cell a = g[w.x()][w.z()], b = g[w.nx()][w.nz()];
            HydrologyBlockCarvedColumn cb = cache.at(nx, nz);
            out.append(String.format(Locale.ROOT,
                    "    湖格(%d,%d) 地面=%.3f 水面=%.3f | 邻格(%d,%d) 地面=%.3f 水面=%.3f 湿=%b"
                            + " planLake=%b fill=%b planSurf=%.3f carved=%.3f eroded=%.3f base=%.3f"
                            + " | 墙高=%d块%n",
                    wx, wz, a.height, a.riverSurfaceY, nx, nz, b.height, b.riverSurfaceY,
                    LakeShoreWallMetrics.wet(b), cb.lakePlan(), cb.fillWater(), cb.waterSurfaceY(),
                    cb.carvedGroundY(), input.processHeightAtBlock(nx, nz),
                    input.baseHeightAtBlock(nx, nz), w.blocks()));
        }
        if (worst != null) LakeShoreWallMetrics.patch(out, g, walls, worst);
    }

    /** 焦点格及其列计划 + 21×11 逐格图。 */
    private static void focus(StringBuilder out, Cell[][] g, int x, int z, List<Wall> walls,
                              int ox, int oz, ColumnCache cache, ProcessModelTerrainInput input,
                              ModelHydrologyProvider prov) {
        int wx = ox + x, wz = oz + z;
        Cell c = g[x][z];
        HydrologyBlockCarvedColumn col = cache.at(wx, wz);
        System.out.println("FOCUS_EXACT base=" + input.baseHeightAtBlock(wx, wz)
                + " eroded=" + input.processHeightAtBlock(wx, wz)
                + " carved=" + col.carvedGroundY() + " depth=" + col.erosion());
        out.append(String.format(Locale.ROOT,
                "%n[焦点(%d,%d)] 地面=%.3f 水面=%.3f riverType=%d isLake=%b lakeMask=%b 湿=%b"
                        + " | eroded=%.3f base=%.3f | planLake=%b fill=%b planSurf=%.3f carved=%.3f%n",
                wx, wz, c.height, c.riverSurfaceY, c.riverType, c.isLake, c.lakeMask,
                LakeShoreWallMetrics.wet(c), input.processHeightAtBlock(wx, wz),
                input.baseHeightAtBlock(wx, wz), col.lakePlan(), col.fillWater(), col.waterSurfaceY(),
                col.carvedGroundY()));
        LakeShoreWallMetrics.patch(out, g, walls,
                new Wall(x, z, x, z, c.riverSurfaceY, c.height, 0, false, false));
        coarseProfile(out, g, ox, oz, x, z, 1, 0, prov);
        coarseProfile(out, g, ox, oz, x, z, 0, 1, prov);
        midMap(out, g, ox, oz, x, z, prov);
    }

    /** 中尺度图：焦点 ±64 块，每字符 = 1 个粗格（采样于粗格格点，step 块）。 */
    private static void midMap(StringBuilder out, Cell[][] g, int ox, int oz, int x, int z,
                               ModelHydrologyProvider prov) {
        int[] f = prov.windowFrameForProbe(ox + x, oz + z);
        int pox = f[0], poz = f[1], step = f[2], size = g.length;
        int fx = ox + x, fz = oz + z, half = 64;
        double ceiling = -Double.MAX_VALUE;
        for (Cell[] col : g) for (Cell c : col) {
            if (c != null && c.lakeMask) ceiling = Math.max(ceiling, c.riverSurfaceY);
        }
        out.append(String.format(Locale.ROOT,
                "%n[中尺度图] 焦点(%d,%d) ±%d 块，每字符 = 1 粗格（%d 块，采样于格点）；列首 = 世界 x%n"
                        + "  湿: 0-9A-K = floor(水面)−119   干: '.' 地面 < %.1f（窗内最高湖面）  '#' 地面 ≥ 它  "
                        + "'x' 在洪泛表内但落块为干%n", fx, fz, half, step, ceiling));
        StringBuilder head = new StringBuilder("        ");
        for (int wx = fx - half; wx <= fx + half; wx += step) {
            head.append(wx % 40 == 0 ? (wx / 100) % 10 == 0 ? '+' : '|' : (wx % 20 == 0 ? '+' : ' '));
        }
        out.append(head).append('\n');
        for (int wz = fz - half; wz <= fz + half; wz += step) {
            int lx0 = wxIndex(pox, step, fx - half), lx1 = wxIndex(pox, step, fx + half);
            StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "  %6d ", wz));
            for (int kx = lx0; kx <= lx1; kx++) {
                int wx = pox + step * kx, px = wx - ox, pz = wz - oz;
                if (px < 0 || pz < 0 || px >= size || pz >= size || g[px][pz] == null) {
                    line.append(' ');
                    continue;
                }
                Cell c = g[px][pz];
                char ch;
                if (LakeShoreWallMetrics.wet(c)) {
                    int d = LakeShoreWallMetrics.top(c) - 119;
                    ch = d < 0 ? '?' : d <= 9 ? (char) ('0' + d) : (char) ('A' + d - 10);
                } else if (c.height < ceiling) {
                    ch = Double.isFinite(prov.shoreFloodForProbe(wx, wz)) ? 'x' : '.';
                } else {
                    ch = '#';
                }
                line.append(wz == fz && wx == fx ? '@' : ch);
            }
            out.append(line).append('\n');
        }
    }

    private static int wxIndex(int origin, int step, int wx) {
        return (int) Math.ceil((wx - origin) / (double) step);
    }

    /**
     * 粗格剖面：从焦点沿 (dx,dz) 方向 ±40 块逐块列出 Cell 地面、洪泛表水位、落块口径水体；
     * 粗格格点（{@code *}）另列焦点所在 region 的管线原始场。
     */
    private static void coarseProfile(StringBuilder out, Cell[][] g, int ox, int oz,
                                      int x, int z, int dx, int dz, ModelHydrologyProvider prov) {
        HydrologyPipeline.Result p = prov.pipeForProbe(ox + x, oz + z);
        int[] f = prov.windowFrameForProbe(ox + x, oz + z);
        int pox = f[0], poz = f[1], step = f[2], n = f[3], size = g.length;
        out.append(String.format(Locale.ROOT,
                "%n[粗格剖面] 方向(%d,%d) 自 -40 到 +40 块；* = 粗格格点（region 窗口 origin=(%d,%d) step=%d）%n"
                        + "  g=Cell 地面  flood=洪泛表水位  Cell=落块口径（LAKE/WATER 后跟水面）%n"
                        + "  格点行另列：lake level(逃逸高程) waterSurf depth chan res(olved)%n",
                dx, dz, pox, poz, step));
        for (int t = -40; t <= 40; t++) {
            int wx = ox + x + t * dx, wz = oz + z + t * dz;
            int lx = x + t * dx, lz = z + t * dz;
            if (lx < 0 || lz < 0 || lx >= size || lz >= size) continue;
            Cell c = g[lx][lz];
            String cell = LakeShoreWallMetrics.wet(c)
                    ? (c.lakeMask ? "LAKE" : "WATER") + String.format(Locale.ROOT, "%.3f", c.riverSurfaceY)
                    : "dry";
            double flood = prov.shoreFloodForProbe(wx, wz);
            boolean node = (wx - pox) % step == 0 && (wz - poz) % step == 0;
            String raw = "";
            if (node) {
                int ti = Math.round((wx - pox) / (float) step), tj = Math.round((wz - poz) / (float) step);
                if (ti >= 0 && tj >= 0 && ti < n && tj < n) {
                    int k = ti * n + tj;
                    raw = String.format(Locale.ROOT,
                            " | lake=%d level=%.3f surf=%.3f depth=%.3f chan=%d res=%d",
                            p.lake()[k] ? 1 : 0, p.level()[k], p.waterSurface()[k], p.depth()[k],
                            p.channel()[k] ? 1 : 0, p.resolved()[k] ? 1 : 0);
                }
            }
            out.append(String.format(Locale.ROOT, "  t=%+4d (%d,%d)%s g=%8.3f flood=%8s %-14s%s%n",
                    t, wx, wz, node ? "*" : " ", c.height,
                    Double.isFinite(flood) ? String.format(Locale.ROOT, "%.3f", flood) : "-", cell, raw));
        }
    }
}
