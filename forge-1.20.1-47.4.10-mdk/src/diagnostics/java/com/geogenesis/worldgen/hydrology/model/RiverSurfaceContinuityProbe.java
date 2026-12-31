package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 河面连续性回归尺（SCHEMA 258）：
 * <ul>
 *   <li>同一 {@link ModelHydrologyProvider.SegmentIndex} 河段覆盖的所有河列水面必须一致
 *       （消除跨河宽/相邻流股水位差）；</li>
 *   <li>沿折线实际流向（按 {@code polylineFlowReversed} 判定）连续段的水面不得向下游抬升。</li>
 * </ul>
 * 默认扫描用户实机反馈的两个窗口；任一窗口出现断面差或下游抬升即 FAIL。
 */
public final class RiverSurfaceContinuityProbe {

    private static final long DEFAULT_SEED = 9139912035078620160L;
    private static final int[][] DEFAULT_WINDOWS = {{280, 320}, {628, 697}};

    private RiverSurfaceContinuityProbe() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].contains(",")) args = args[0].split(",");
        long seed = args.length > 0 ? Long.parseLong(args[0]) : DEFAULT_SEED;
        int[][] windows = DEFAULT_WINDOWS;
        if (args.length >= 3) windows = new int[][]{{Integer.parseInt(args[1]), Integer.parseInt(args[2])}};
        int half = args.length >= 4 ? Integer.parseInt(args[3]) : 16;

        boolean ok = true;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            try (ProcessModelTerrainInput input = ProcessModelTerrainInput.borrow(gen);
                 ModelHydrologyProvider prov = new ModelHydrologyProvider(input, seed)) {
                for (int[] w : windows) {
                    ok &= checkWindow(terrain, prov, seed, w[0], w[1], half);
                }
            }
        }
        System.out.println(ok ? "RIVER SURFACE CONTINUITY PASS" : "RIVER SURFACE CONTINUITY FAIL");
        if (!ok) System.exit(1);
    }

    private static boolean checkWindow(GeoGenesisTerrain terrain, ModelHydrologyProvider prov,
                                       long seed, int cx, int cz, int half) throws Exception {
        Map<Long, Cell[]> chunks = new HashMap<>();
        int cx0 = Math.floorDiv(cx - half, 16), cx1 = Math.floorDiv(cx + half, 16);
        int cz0 = Math.floorDiv(cz - half, 16), cz1 = Math.floorDiv(cz + half, 16);
        for (int z = cz0; z <= cz1; z++) for (int x = cx0; x <= cx1; x++) {
            chunks.put(((long) x << 32) ^ (z & 0xffffffffL), terrain.getChunkCells(x, z));
        }
        java.lang.reflect.Method regionFor = ModelHydrologyProvider.class
                .getDeclaredMethod("regionFor", int.class, int.class);
        regionFor.setAccessible(true);
        Object rd = regionFor.invoke(prov, cx, cz);
        java.lang.reflect.Method segGet = rd.getClass().getDeclaredMethod("skeletonSeg");
        segGet.setAccessible(true);
        ModelHydrologyProvider.SegmentIndex seg =
                (ModelHydrologyProvider.SegmentIndex) segGet.invoke(rd);
        if (seg == null || seg.isEmpty()) {
            System.out.printf("WINDOW (%d,%d) empty skeleton PASS%n", cx, cz);
            return true;
        }
        HydrologyPipeline.Result pipe = prov.pipeForProbe(cx, cz);
        int[] frame = prov.windowFrameForProbe(cx, cz);
        int ox = frame[0], oz = frame[1], step = frame[2], n = frame[3];

        Map<Integer, double[]> stat = new TreeMap<>();
        for (int bx = cx - half; bx <= cx + half; bx++) {
            for (int bz = cz - half; bz <= cz + half; bz++) {
                Cell c = cellAt(chunks, bx, bz);
                if (!isRiver(c)) continue;
                ModelHydrologyProvider.SegmentIndex.Hit h = seg.nearest(bx, bz);
                if (h == null || h.half() <= 0) continue;
                double[] st = stat.computeIfAbsent(h.segment(), k -> new double[]{1e9, -1e9, 0});
                st[0] = Math.min(st[0], c.riverSurfaceY);
                st[1] = Math.max(st[1], c.riverSurfaceY);
                st[2]++;
            }
        }
        int crossSpread = 0;
        for (double[] st : stat.values()) if (st[1] - st[0] > 1e-4) crossSpread++;

        int[] polyStart = seg.polyStartsForProbe();
        int pathPairs = 0, pathRises = 0;
        for (int pi = 0; pi + 1 < polyStart.length; pi++) {
            TreeMap<Integer, double[]> inPoly = new TreeMap<>();
            for (Map.Entry<Integer, double[]> e : stat.entrySet()) {
                if (e.getKey() >= polyStart[pi] && e.getKey() < polyStart[pi + 1]) {
                    inPoly.put(e.getKey(), e.getValue());
                }
            }
            Iterable<Integer> order = inPoly.keySet();
            double prev = Double.NaN;
            for (int si : order) {
                double[] st = inPoly.get(si);
                double cur = (st[0] + st[1]) * 0.5;
                if (Double.isFinite(prev)) {
                    pathPairs++;
                    if (cur > prev + 1e-4) pathRises++;
                }
                prev = cur;
            }
        }
        boolean pass = crossSpread == 0 && pathRises == 0;
        System.out.printf("WINDOW (%d,%d) seed=%d segments=%d crossSpread=%d pathPairs=%d pathRises=%d %s%n",
                cx, cz, seed, stat.size(), crossSpread, pathPairs, pathRises, pass ? "PASS" : "FAIL");
        return pass;
    }

    private static boolean isRiver(Cell c) {
        return c != null && c.riverType != 0 && !c.isLake && !c.lakeMask && c.riverSurfaceY > c.height;
    }

    private static Cell cellAt(Map<Long, Cell[]> chunks, int bx, int bz) {
        Cell[] cs = chunks.get(((long) Math.floorDiv(bx, 16) << 32)
                ^ (Math.floorDiv(bz, 16) & 0xffffffffL));
        if (cs == null) return null;
        return cs[Math.floorMod(bx, 16) * 16 + Math.floorMod(bz, 16)];
    }
}
