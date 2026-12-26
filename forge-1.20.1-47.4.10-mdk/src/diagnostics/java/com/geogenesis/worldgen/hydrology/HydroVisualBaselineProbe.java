package com.geogenesis.worldgen.hydrology;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 水文视觉基线（只读生产 {@link GeoGenesisTerrain#getChunkCells}）的形态指标。
 *
 * <p>只统计当前生产链条发布到 {@link Cell} 的水体字段（{@code lakeMask} /
 * {@code riverType} / {@code riverSurfaceY} / {@code riverLipY}），不重跑任何
 * 水文或地形模型；图像由 {@code runPreviewMapProbe ... precise} 走同一条
 * {@code getChunkCells} 路径产出。用于视觉迭代前后对比，不参与生产。</p>
 *
 * <pre>{@code
 * gradlew runHydroVisualBaselineProbe -PprobeArgs="seed,cx,cz,size,tag"
 * }</pre>
 */
public final class HydroVisualBaselineProbe {

    private HydroVisualBaselineProbe() {
    }

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length > 0 ? Long.parseLong(a[0]) : 9139912035078620160L;
        int cx = a.length > 1 ? Integer.parseInt(a[1]) : -20096;
        int cz = a.length > 2 ? Integer.parseInt(a[2]) : -40096;
        int size = a.length > 3 ? Math.max(16, Integer.parseInt(a[3])) : 192;
        String tag = ProbePaths.sanitizeSegment(a.length > 4 ? a[4]
                : seed + "-" + cx + "-" + cz + "-" + size);

        Cell[] cells = sampleCells(seed, cx, cz, size);
        boolean[] sea = new boolean[size * size];
        boolean[] lake = new boolean[size * size];
        boolean[] river = new boolean[size * size];
        double[] waterY = new double[size * size];
        double[] groundY = new double[size * size];
        for (int i = 0; i < cells.length; i++) {
            Cell c = cells[i];
            sea[i] = c.isWater() && !c.lakeMask;
            lake[i] = c.lakeMask;
            river[i] = !sea[i] && !c.lakeMask && c.riverType != 0;
            waterY[i] = c.riverSurfaceY;
            groundY[i] = c.height;
        }

        Path out = Path.of("build", "visual-baseline", tag);
        Files.createDirectories(out);
        StringBuilder sb = new StringBuilder();
        sb.append("=== 水文视觉基线形态指标（生产 getChunkCells）===\n");
        sb.append(String.format(Locale.ROOT, "seed=%d center=(%d,%d) size=%d view=[%d,%d]..[%d,%d]\n",
                seed, cx, cz, size, cx - size / 2, cz - size / 2,
                cx + size / 2 - 1, cz + size / 2 - 1));
        appendCounts(sb, size, sea, lake, river, waterY, groundY);
        appendRiverShape(sb, size, river, lake, sea);
        appendLakes(sb, size, lake, waterY, groundY);
        appendSteps(sb, size, cells, sea, lake, river, waterY);
        sb.append(String.format(Locale.ROOT, "cellsSha=%s（height/riverSurfaceY/riverLipY/e/riverType/lakeMask/isLake）%n",
                cellsSha(cells)));
        String text = sb.toString();
        Files.writeString(out.resolve("metrics.txt"), text);
        System.out.print(text);
        System.out.println("METRICS=" + out.resolve("metrics.txt").toAbsolutePath());
    }

    /** 窗口内全部生产 Cell 水文相关字段的 SHA-256（改动前后逐位对拍用）。 */
    private static String cellsSha(Cell[] cells) throws java.security.NoSuchAlgorithmException {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(35);
        for (Cell c : cells) {
            buf.clear();
            buf.putDouble(c.height).putDouble(c.riverSurfaceY).putDouble(c.riverLipY).putDouble(c.e)
                    .put(c.riverType).put((byte) (c.lakeMask ? 1 : 0)).put((byte) (c.isLake ? 1 : 0));
            md.update(buf.flip());
        }
        return java.util.HexFormat.of().formatHex(md.digest());
    }

    private static Cell[] sampleCells(long seed, int cx, int cz, int size) throws Exception {
        int originX = cx - size / 2, originZ = cz - size / 2;
        Cell[] out = new Cell[size * size];
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            for (int chunkZ = Math.floorDiv(originZ, 16);
                 chunkZ <= Math.floorDiv(originZ + size - 1, 16); chunkZ++) {
                for (int chunkX = Math.floorDiv(originX, 16);
                     chunkX <= Math.floorDiv(originX + size - 1, 16); chunkX++) {
                    Cell[] cells = terrain.getChunkCells(chunkX, chunkZ);
                    if (cells == null) continue;
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            int wx = chunkX * 16 + lx, wz = chunkZ * 16 + lz;
                            int px = wx - originX, pz = wz - originZ;
                            if (px < 0 || pz < 0 || px >= size || pz >= size) continue;
                            out[pz * size + px] = cells[lx * 16 + lz];
                        }
                    }
                }
            }
        }
        return out;
    }

    private static void appendCounts(StringBuilder sb, int size, boolean[] sea, boolean[] lake,
                                     boolean[] river, double[] waterY, double[] groundY) {
        int n = size * size, seaN = 0, lakeN = 0, riverN = 0;
        for (int i = 0; i < n; i++) {
            if (sea[i]) seaN++;
            else if (lake[i]) lakeN++;
            else if (river[i]) riverN++;
        }
        sb.append(String.format(Locale.ROOT,
                "水体占比：海=%d(%.1f%%) 湖=%d(%.1f%%) 河=%d(%.1f%%) 总水体=%.1f%%%n",
                seaN, 100.0 * seaN / n, lakeN, 100.0 * lakeN / n, riverN, 100.0 * riverN / n,
                100.0 * (seaN + lakeN + riverN) / n));

        double[] lakeDepth = depths(size, lake, waterY, groundY);
        double[] riverDepth = depths(size, river, waterY, groundY);
        if (lakeDepth.length > 0) {
            sb.append(String.format(Locale.ROOT,
                    "湖水深(块)：均=%.2f P50=%.2f P90=%.2f max=%.2f（>4块占 %.1f%%）%n",
                    mean(lakeDepth), pct(lakeDepth, 0.50), pct(lakeDepth, 0.90),
                    lakeDepth[lakeDepth.length - 1],
                    100.0 * countAbove(lakeDepth, 4.0) / lakeDepth.length));
        }
        if (riverDepth.length > 0) {
            sb.append(String.format(Locale.ROOT,
                    "河水深(块)：均=%.2f P50=%.2f P90=%.2f max=%.2f（<=0.05块 %d 格）%n",
                    mean(riverDepth), pct(riverDepth, 0.50), pct(riverDepth, 0.90),
                    riverDepth[riverDepth.length - 1], countAtMost(riverDepth, 0.05)));
        }
    }

    private static void appendRiverShape(StringBuilder sb, int size, boolean[] river,
                                         boolean[] lake, boolean[] sea) {
        int n = size * size, riverN = 0;
        boolean[] wet = new boolean[n];
        for (int i = 0; i < n; i++) {
            wet[i] = river[i] || lake[i] || sea[i];
            if (river[i]) riverN++;
        }
        if (riverN == 0) {
            sb.append("河流形态：无河道水格\n");
            return;
        }
        int isolated = 0, edgeCells = 0, wide3 = 0;
        double sumNeighbors = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int i = z * size + x;
                if (!river[i]) continue;
                int nei = 0;
                for (int d = 0; d < 8; d++) {
                    int nx = x + DX[d], nz = z + DZ[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    if (wet[nz * size + nx]) nei++;
                }
                sumNeighbors += nei;
                if (nei == 0) isolated++;
                if (nei <= 2) edgeCells++;
                if (nei >= 6) wide3++;
            }
        }
        int[] comps = componentSizes(size, river);
        sb.append(String.format(Locale.ROOT,
                "河流形态：河格=%d 8邻接水体均=%.2f 孤立河格=%d(%.1f%%) 边/细河格(<=2邻)=%d(%.1f%%) 宽河格(>=6邻)=%d(%.1f%%)%n",
                riverN, sumNeighbors / riverN, isolated, 100.0 * isolated / riverN,
                edgeCells, 100.0 * edgeCells / riverN, wide3, 100.0 * wide3 / riverN));
        sb.append(String.format(Locale.ROOT,
                "河流连通：分量=%d 最大=%d(%.1f%%) 分量面积P50=%d P90=%d P99=%d（<=2格分量=%d）%n",
                comps.length, comps.length == 0 ? 0 : comps[comps.length - 1],
                100.0 * (comps.length == 0 ? 0 : comps[comps.length - 1]) / Math.max(1, riverN),
                pctInt(comps, 0.50), pctInt(comps, 0.90), pctInt(comps, 0.99),
                countAtMostInt(comps, 2)));
    }

    private static void appendLakes(StringBuilder sb, int size, boolean[] lake,
                                    double[] waterY, double[] groundY) {
        int n = size * size, lakeN = 0;
        for (boolean b : lake) if (b) lakeN++;
        if (lakeN == 0) {
            sb.append("湖泊：无\n");
            return;
        }
        int[] comps = componentSizes(size, lake);
        int perimeter = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int i = z * size + x;
                if (!lake[i]) continue;
                boolean edge = x == 0 || z == 0 || x == size - 1 || z == size - 1;
                if (!edge) {
                    edge = !lake[i - 1] || !lake[i + 1] || !lake[i - size] || !lake[i + size];
                }
                if (edge) perimeter++;
            }
        }
        int small = 0, large = 0;
        for (int c : comps) {
            if (c <= 3) small++;
            if (c >= 256) large++;
        }
        double[] surf = new double[lakeN];
        int k = 0;
        for (int i = 0; i < n; i++) if (lake[i]) surf[k++] = waterY[i];
        sb.append(String.format(Locale.ROOT,
                "湖泊形态：湖格=%d 分量=%d 最大=%d 面积P50=%d P90=%d P99=%d 小块(<=3格)=%d 大湖(>=256格)=%d%n",
                lakeN, comps.length, comps[comps.length - 1], pctInt(comps, 0.50),
                pctInt(comps, 0.90), pctInt(comps, 0.99), small, large));
        sb.append(String.format(Locale.ROOT,
                "湖泊岸线：周长/面积=%.3f 水面高程范围=[%.2f, %.2f] 块%n",
                (double) perimeter / lakeN, min(surf), max(surf)));
    }

    private static void appendSteps(StringBuilder sb, int size, Cell[] cells, boolean[] sea,
                                    boolean[] lake, boolean[] river, double[] waterY) {
        int n = size * size, lipCells = 0, stepPairs = 0, steepPairs = 0;
        double maxAdjDrop = 0, maxLipDrop = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int i = z * size + x;
                if (river[i] && cells[i] != null) {
                    double lip = cells[i].riverLipY - cells[i].riverSurfaceY;
                    if (lip > 1.0) {
                        lipCells++;
                        maxLipDrop = Math.max(maxLipDrop, lip);
                    }
                }
                if (!(river[i] || lake[i])) continue;
                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d], nz = z + DZ[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    int j = nz * size + nx;
                    if (!(river[j] || lake[j])) continue;
                    double diff = Math.abs(waterY[i] - waterY[j]);
                    if (diff > 1.0) stepPairs++;
                    if (diff > 2.0) steepPairs++;
                    maxAdjDrop = Math.max(maxAdjDrop, diff);
                }
            }
        }
        sb.append(String.format(Locale.ROOT,
                "跌水/瀑布：相邻水面差>1块=%d 对 (>2块=%d 对) 最大相邻差=%.2f 块；"
                        + "河唇落差>1块=%d 格 最大唇差=%.2f 块%n",
                stepPairs, steepPairs, maxAdjDrop, lipCells, maxLipDrop));
    }

    private static int[] componentSizes(int size, boolean[] mask) {
        int n = size * size;
        boolean[] seen = new boolean[n];
        int[] stack = new int[n];
        List<Integer> sizes = new ArrayList<>();
        for (int start = 0; start < n; start++) {
            if (!mask[start] || seen[start]) continue;
            int sp = 0, count = 0;
            stack[sp++] = start;
            seen[start] = true;
            while (sp > 0) {
                int cur = stack[--sp];
                count++;
                int x = cur % size, z = cur / size;
                for (int d = 0; d < 8; d++) {
                    int nx = x + DX[d], nz = z + DZ[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    int ni = nz * size + nx;
                    if (mask[ni] && !seen[ni]) {
                        seen[ni] = true;
                        stack[sp++] = ni;
                    }
                }
            }
            sizes.add(count);
        }
        int[] arr = new int[sizes.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = sizes.get(i);
        Arrays.sort(arr);
        return arr;
    }

    private static double[] depths(int size, boolean[] mask, double[] waterY, double[] groundY) {
        List<Double> vals = new ArrayList<>();
        for (int i = 0; i < size * size; i++) {
            if (mask[i]) vals.add(Math.max(0, waterY[i] - groundY[i]));
        }
        double[] arr = new double[vals.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = vals.get(i);
        Arrays.sort(arr);
        return arr;
    }

    private static double mean(double[] a) {
        if (a.length == 0) return 0;
        double s = 0;
        for (double v : a) s += v;
        return s / a.length;
    }

    private static double min(double[] a) {
        double v = Double.POSITIVE_INFINITY;
        for (double x : a) v = Math.min(v, x);
        return v == Double.POSITIVE_INFINITY ? 0 : v;
    }

    private static double max(double[] a) {
        double v = Double.NEGATIVE_INFINITY;
        for (double x : a) v = Math.max(v, x);
        return v == Double.NEGATIVE_INFINITY ? 0 : v;
    }

    private static double pct(double[] sorted, double q) {
        if (sorted.length == 0) return 0;
        int i = (int) Math.round(q * (sorted.length - 1));
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    private static int pctInt(int[] sorted, double q) {
        if (sorted.length == 0) return 0;
        int i = (int) Math.round(q * (sorted.length - 1));
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    private static int countAbove(double[] sorted, double v) {
        int c = 0;
        for (double x : sorted) if (x > v) c++;
        return c;
    }

    private static int countAtMost(double[] sorted, double v) {
        int c = 0;
        for (double x : sorted) if (x <= v) c++;
        return c;
    }

    private static int countAtMostInt(int[] sorted, int v) {
        int c = 0;
        for (int x : sorted) if (x <= v) c++;
        return c;
    }
}
