package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;
import com.geogenesis.worldgen.terrain.TerrainScale;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 河口宽度形态回归尺（SCHEMA 259）：
 *
 * <ol>
 *   <li>纯函数自测：展宽倍率端点/中点/短折线/上限钳制；</li>
 *   <li>合成生产入口：{@link RiverWidthProfile#buildDetailed} 的 MOUTH_SEA 折线末端必须展宽，
 *       且宽度不超过 widthLimits / maxHalf；</li>
 *   <li>生产窗复核：默认河口窗内所有入海折线末端半宽 ≤ 节点上限，并报告实际展宽条数。</li>
 * </ol>
 *
 * <p>默认窗口取 region (0,0) 中心（seed 9139，128,128）；自定义参数：
 * {@code seed,cx,cz}。任一判据失败进程非零退出。</p>
 */
public final class RiverMouthMorphologyProbe {

    private static final long DEFAULT_SEED = 9139912035078620160L;
    private static final int DEFAULT_CX = 128;
    private static final int DEFAULT_CZ = 128;
    private static int pass, fail;

    private RiverMouthMorphologyProbe() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].contains(",")) args = args[0].split(",");
        long seed = args.length > 0 ? Long.parseLong(args[0]) : DEFAULT_SEED;
        int cx = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_CX;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_CZ;
        boolean defaultWindow = args.length == 0;

        testFactor();
        testApplyAndCap();
        testShortTraceKeepsSource();
        testProfileIntegration();
        boolean productionOk = productionWindow(seed, cx, cz, defaultWindow);

        System.out.printf("%n=== RiverMouthMorphologyProbe: PASS=%d FAIL=%d ===%n", pass, fail);
        if (fail > 0 || !productionOk) {
            System.out.println("结论：FAIL");
            System.exit(1);
        }
        System.out.println("结论：ALL PASS");
    }

    private static void testFactor() {
        double zone = TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS;
        check("factor 起点=1", close(RiverMouthMorphology.flareFactor(0, zone * 2), 1.0));
        check("factor 末端=配置倍率",
                close(RiverMouthMorphology.flareFactor(zone * 2, zone * 2),
                        TerrainScale.RIVER_MOUTH_WIDEN_FACTOR));
        double mid = RiverMouthMorphology.flareFactor(zone * 1.5, zone * 2);
        double expected = 1 + (TerrainScale.RIVER_MOUTH_WIDEN_FACTOR - 1) * 0.5;
        check("factor 过渡带中点 smoothstep(0.5)", close(mid, expected));
        double prev = 0;
        for (int i = 0; i <= 16; i++) {
            double f = RiverMouthMorphology.flareFactor(zone * i / 16.0, zone);
            check("factor 单调 i=" + i, f + 1e-12 >= prev);
            prev = f;
        }
        check("短折线起点仍为 1 倍",
                close(RiverMouthMorphology.flareFactor(0, zone / 2), 1.0));
        check("短折线末端仍可达倍率",
                close(RiverMouthMorphology.flareFactor(zone / 2, zone / 2),
                        TerrainScale.RIVER_MOUTH_WIDEN_FACTOR));
        check("非法弧长回退 1", close(RiverMouthMorphology.flareFactor(Double.NaN, 10), 1.0));
        check("零长度折线回退 1", close(RiverMouthMorphology.flareFactor(0, 0), 1.0));
    }

    private static void testApplyAndCap() {
        double[] half = {0.5, 0.6, 0.8, 1.0};
        double[] arc = {0, 20, 40, 60};
        double[] limits = {6, 6, 6, 1.5};
        RiverMouthMorphology.applySeaMouth(half, arc, limits, 6.0);
        check("展宽后首节点不变", close(half[0], 0.5));
        check("过渡带起点（头部节点）不变", close(half[1], 0.6));
        check("末端以回看窗最大宽度为基准 ×2 并受 limits 钳制", close(half[3], 1.5));
        check("展宽不越过 maxHalf", half[3] <= 6 + 1e-9);
        for (int i = 1; i < half.length; i++) {
            check("展宽后仍单调 i=" + i, half[i] + 1e-9 >= half[i - 1]);
        }
        double[] limited = {0.5, 0.6, 0.8, 1.0};
        RiverMouthMorphology.applySeaMouth(limited, arc, new double[]{6, 6, 6, 1.0}, 6.0);
        check("末端受 limits 钳制", close(limited[3], 1.0));
        double[] dipped = {1.0, 1.0, 0.5, 0.5};
        RiverMouthMorphology.applySeaMouth(dipped, arc, null, 6.0);
        check("末端原始宽度回落时仍以回看窗基准展宽", close(dipped[3], 2.0));
        check("落回段中段被平滑抬高", dipped[2] >= 1.0 + 1e-9);
        double[] bulge = {2.0, 2.5, 1.0, 0.5};
        RiverMouthMorphology.applySeaMouth(bulge, arc, null, 6.0);
        check("回看窗上游有宽段时河口按该宽段 ×2", close(bulge[3], 5.0));
        double[] capped = {4.0, 4.0};
        RiverMouthMorphology.applySeaMouth(capped, new double[]{0, 20}, null, 6.0);
        check("展宽受 maxHalf=6 钳制", close(capped[1], 6.0));
    }

    private static void testShortTraceKeepsSource() {
        double[] half = {0.5, 0.5, 0.5};
        double[] arc = {0, 8, 16};
        RiverMouthMorphology.applySeaMouth(half, arc, null, 6.0);
        check("短折线源头不被展宽", close(half[0], 0.5));
        check("短折线末端展宽", half[2] > half[0] + 1e-9);
        check("短折线中间平滑", half[1] > half[0] + 1e-9 && half[1] < half[2] - 1e-9);
    }

    private static void testProfileIntegration() {
        int n = 64, step = 2, cells = n * n;
        double[] q = new double[cells];
        java.util.Arrays.fill(q, 8.0);
        HydrologyPipeline.Result pipe = new HydrologyPipeline.Result(
                n, n, step,
                new double[cells], new boolean[cells], new boolean[cells],
                new double[cells], new double[cells], new boolean[cells],
                new int[cells], q, new boolean[cells], new double[cells],
                null, null, new double[cells], new double[cells], 0, true, 0.0);
        int z0 = 10, z1 = 120;
        int nodes = (z1 - z0) / step + 1;
        double[] xs = new double[nodes], zs = new double[nodes];
        int[] traceCells = new int[nodes];
        for (int i = 0; i < nodes; i++) {
            xs[i] = 40;
            zs[i] = z0 + i * step;
            traceCells[i] = (40 / step) * n + (z0 + i * step) / step;
        }
        var poly = new DeterministicSkeleton.Shaped(xs, zs);
        var trace = new DeterministicSkeleton.Trace(traceCells,
                DeterministicSkeleton.End.MOUTH_SEA, false);
        RiverWidthProfile.Result r = RiverWidthProfile.buildDetailed(
                List.of(poly), pipe, 0, 0, n, step,
                List.of(trace), null, Map.of(), Map.of(), Set.of(), Map.of(), Map.of());
        double[] w = r.widths().get(0), lim = r.limits().get(0);
        int last = w.length - 1;
        double outside = w[Math.max(0, last - 16)];
        check("合成 MOUTH_SEA 末端被展宽", w[last] > outside + 0.2);
        check("合成 MOUTH_SEA 末端不超过 maxHalf", w[last] <= 6 + 1e-9);
        check("合成 MOUTH_SEA 宽度不超过 limits",
                w[last] <= lim[last] + 1e-9);
        check("合成 MOUTH_SEA 起点保持细", w[0] <= outside + 1e-9);
    }

    private static boolean productionWindow(long seed, int cx, int cz, boolean requireMouth)
            throws Exception {
        boolean ok = true;
        int mouths = 0, widened = 0, limitViolations = 0;
        double maxEndHalf = 0;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            try (ProcessModelTerrainInput input = ProcessModelTerrainInput.borrow(gen);
                 ModelHydrologyProvider prov = new ModelHydrologyProvider(input, seed)) {
                Method regionFor = ModelHydrologyProvider.class
                        .getDeclaredMethod("regionFor", int.class, int.class);
                regionFor.setAccessible(true);
                Object rd = regionFor.invoke(prov, cx, cz);
                Method segGet = rd.getClass().getDeclaredMethod("skeletonSeg");
                segGet.setAccessible(true);
                ModelHydrologyProvider.SegmentIndex seg =
                        (ModelHydrologyProvider.SegmentIndex) segGet.invoke(rd);
                Method skelGet = rd.getClass().getDeclaredMethod("skel");
                skelGet.setAccessible(true);
                Object skelObj = skelGet.invoke(rd);
                List<DeterministicSkeleton.Trace> traces = skelObj == null
                        ? null : ((DeterministicSkeleton.Result) skelObj).traces;
                double[][] shaped = prov.shapedNodesWorldForProbe(cx, cz);
                if (seg == null || seg.isEmpty() || traces == null || shaped.length == 0) {
                    System.out.printf("PRODUCTION window (%d,%d) no skeleton%n", cx, cz);
                    return !requireMouth;
                }
                Field segField = ModelHydrologyProvider.SegmentIndex.class.getDeclaredField("seg");
                segField.setAccessible(true);
                double[] flat = (double[]) segField.get(seg);
                Field limField = ModelHydrologyProvider.SegmentIndex.class
                        .getDeclaredField("widthLimits");
                limField.setAccessible(true);
                double[] widthLimits = (double[]) limField.get(seg);
                int[] polyStart = seg.polyStartsForProbe();
                int np = Math.min(shaped.length, Math.min(traces.size(), polyStart.length - 1));
                for (int p = 0; p < np; p++) {
                    DeterministicSkeleton.Trace t = traces.get(p);
                    if (t == null || t.end != DeterministicSkeleton.End.MOUTH_SEA) continue;
                    int start = polyStart[p], end = polyStart[p + 1];
                    int shapeNodes = shaped[p].length / 2;
                    if (end - start != shapeNodes - 1 || end <= start) continue;
                    mouths++;
                    int lastSeg = end - 1;
                    double h0 = flat[lastSeg * 8 + 4], h1 = flat[lastSeg * 8 + 5];
                    double limit = widthLimits != null && lastSeg * 2 + 1 < widthLimits.length
                            ? widthLimits[lastSeg * 2 + 1] : 6.0;
                    int lastNode = shapeNodes - 1;
                    double endArc = arcLength(shaped[p], shapeNodes);
                    double cut = endArc - Math.min(TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS, endArc);
                    int upNode = nodeAtOrBeforeArc(shaped[p], shapeNodes, cut);
                    double outside = nodeHalf(flat, start, upNode);
                    double ratio = outside > 0 ? h1 / outside : 0;
                    System.out.printf("MOUTH poly=%d end=(%.1f,%.1f) h0=%.3f h1=%.3f "
                                    + "up=%.3f ratio=%.2f limit=%.3f%n",
                            p, shaped[p][lastNode * 2], shaped[p][lastNode * 2 + 1],
                            h0, h1, outside, ratio, limit);
                    maxEndHalf = Math.max(maxEndHalf, h1);
                    if (h1 > limit + 1e-6 || h1 > 6.0 + 1e-6) {
                        limitViolations++;
                        if (limitViolations <= 8) {
                            System.out.printf("LIMIT VIOLATION poly=%d h0=%.4f h1=%.4f limit=%.4f%n",
                                    p, h0, h1, limit);
                        }
                    }
                    if (h1 > outside + 0.05) widened++;
                }
            }
        }
        boolean pass = limitViolations == 0 && (mouths > 0 || !requireMouth);
        System.out.printf("PRODUCTION seed=%d window=(%d,%d) mouths=%d widened=%d "
                        + "maxEndHalf=%.4f limitViolations=%d %s%n",
                seed, cx, cz, mouths, widened, maxEndHalf, limitViolations,
                pass ? "PASS" : "FAIL");
        if (mouths == 0 && requireMouth) {
            System.out.println("FAIL 默认河口窗未找到 MOUTH_SEA 折线（检查窗口或骨架）");
        }
        if (widened == 0 && mouths > 0) {
            System.out.println("WARN 有入海折线但未见末端相对上游外侧展宽（可能全部被上限钳制）");
        }
        ok &= pass;
        return ok;
    }

    private static double nodeHalf(double[] flat, int polyStartSeg, int node) {
        if (node <= 0) return flat[polyStartSeg * 8 + 4];
        return flat[(polyStartSeg + node - 1) * 8 + 5];
    }

    private static double arcLength(double[] pts, int nodes) {
        double acc = 0;
        for (int k = 1; k < nodes; k++) {
            acc += Math.hypot(pts[k * 2] - pts[(k - 1) * 2], pts[k * 2 + 1] - pts[(k - 1) * 2 + 1]);
        }
        return acc;
    }

    private static int nodeAtOrBeforeArc(double[] pts, int nodes, double targetArc) {
        double acc = 0;
        int best = 0;
        for (int k = 1; k < nodes; k++) {
            acc += Math.hypot(pts[k * 2] - pts[(k - 1) * 2], pts[k * 2 + 1] - pts[(k - 1) * 2 + 1]);
            if (acc <= targetArc + 1e-9) best = k;
            else break;
        }
        return best;
    }

    private static boolean close(double a, double b) {
        return Math.abs(a - b) < 1e-9;
    }

    private static void check(String name, boolean ok) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL " + name);
        }
    }
}
