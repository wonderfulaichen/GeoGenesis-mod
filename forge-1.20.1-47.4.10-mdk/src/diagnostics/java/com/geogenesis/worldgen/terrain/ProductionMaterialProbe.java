package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.surface.SurfaceMaterial;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * §7.4 生产 chunk 材料映射、顺序无关与放置高度确定性守门探针（2026-12-25）。
 *
 * <p>① 消费生产 {@link GeoGenesisTerrain#getChunkCells}（V2 全链：B + P + 共享环境材料 + 水文/盆地沉积），
 * 校验每格 {@code Cell.material} 非空、有限、粒度份额与溶质值域合法、打包地层与出露岩性一致；
 * ② 用两个独立实例分别以正序/逆序请求同一对相邻 chunk，断言全部材料分量与高度逐位一致；
 * ③ 放置高度契约：同一实例在“冷态（生成前）/产物已缓存（生成后）”调用
 * {@link GeoGenesisTerrain#sampleHeightNonBlocking} 必须逐位相同、与 {@code CellGenerator}
 * 直采一致，且冷查询不得触发 chunk 生成；窗口内最终地形与 B 必须确实存在差异（防空过）。</p>
 */
public final class ProductionMaterialProbe {
    private static boolean pass = true;
    private static final int[] OFFS = {1, 6, 11, 14};

    private record Run(Map<Long, Cell[]> cells,
                       Map<Long, double[]> cold,
                       Map<Long, double[]> cached,
                       Map<Long, double[]> direct,
                       boolean coldLeftCacheEmpty) { }

    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9_139_912_035_078_620_160L;
        int cx = args.length >= 2 ? Integer.parseInt(args[1]) : 2811;
        int cz = args.length >= 3 ? Integer.parseInt(args[2]) : -258;
        if (args.length == 1 && args[0].contains(",")) {
            String[] p = args[0].split(",");
            seed = Long.parseLong(p[0]);
            cx = Integer.parseInt(p[1]);
            cz = Integer.parseInt(p[2]);
        }
        int[][] chunks = {{cx, cz}, {cx + 1, cz}};
        long t0 = System.nanoTime();
        Run forward = run(seed, chunks, false);
        Run reverse = run(seed, chunks, true);

        int n = 0, regolithN = 0, dryN = 0, seaN = 0, hydroWaterN = 0, mismatch = 0, packMismatch = 0;
        for (int[] pos : chunks) {
            Cell[] a = forward.cells().get(key(pos[0], pos[1]));
            Cell[] b = reverse.cells().get(key(pos[0], pos[1]));
            check(a != null && b != null, "missing chunk cells");
            if (a == null || b == null) continue;
            for (int i = 0; i < a.length; i++) {
                Cell x = a[i], y = b[i];
                n++;
                if (x.material == null) { mismatch++; continue; }
                SurfaceMaterial m = x.material;
                if (!(Double.isFinite(m.sand()) && Double.isFinite(m.silt())
                        && Double.isFinite(m.clay()) && Double.isFinite(m.gravel())
                        && Double.isFinite(m.solutePotential()) && Double.isFinite(m.regolithBlocks())
                        && checkUnit(m.sand()) && checkUnit(m.silt()) && checkUnit(m.clay())
                        && checkUnit(m.gravel()) && checkUnit(m.solutePotential())
                        && m.regolithBlocks() >= 0.0)) {
                    check(false, "material range at chunk " + pos[0] + "," + pos[1] + " idx " + i);
                }
                double fs = m.fractionSum();
                check(fs == 0.0 || Math.abs(fs - 1.0) < 1e-6,
                        "grain fraction sum must be 0 or 1, got " + fs);
                if (m.equals(SurfaceMaterial.EMPTY)) {
                    check(m.regolithBlocks() == 0.0, "EMPTY regolith must be 0");
                }
                check(x.rockLayer >= 0 && x.rockLayer < StratumField.LAYER_COUNT
                        && x.rockTypeId >= 0 && x.rockTypeId < RockType.values().length,
                        "rock id/layer range");
                if (x.rockSeqPacked != 0
                        && StratumField.seqAt(x.rockSeqPacked, x.rockLayer) != x.rockTypeId) {
                    packMismatch++;
                }
                if (m.regolithBlocks() > 0.0) regolithN++;
                if (x.isWater()) seaN++; else dryN++;
                if (x.isLake || x.riverType != 0) hydroWaterN++;

                if (Double.doubleToRawLongBits(x.height) != Double.doubleToRawLongBits(y.height)
                        || x.rockTypeId != y.rockTypeId || x.rockSeqPacked != y.rockSeqPacked
                        || !sameMaterial(x.material, y.material)
                        || x.riverType != y.riverType || x.isLake != y.isLake) {
                    mismatch++;
                }
            }
        }
        check(mismatch == 0, "forward vs reverse order material/height mismatches: " + mismatch);
        check(packMismatch == 0, "packed sequence vs rockTypeId mismatches: " + packMismatch);
        check(regolithN > 0, "no regolith materials in production chunks (vacuous check)");
        check(dryN > 0, "no dry land cells in production chunks (terrestrial material untested)");
        check(hydroWaterN > 0, "no river/lake cells in production chunks (basin sediment untested)");

        // ③ 放置高度确定性契约：冷/{已缓存} 同值、与 generator 直采一致、冷查询不建 chunk。
        int placementPoints = 0, placementMismatch = 0, finalVsBaseDiff = 0;
        for (Run run : new Run[]{forward, reverse}) {
            check(run.coldLeftCacheEmpty(), "sampleHeightNonBlocking cold query generated a chunk");
            for (int[] pos : chunks) {
                long k = key(pos[0], pos[1]);
                double[] cold = run.cold().get(k);
                double[] cached = run.cached().get(k);
                double[] direct = run.direct().get(k);
                check(cold != null && cached != null && direct != null, "missing placement samples");
                if (cold == null || cached == null || direct == null) continue;
                Cell[] cells = run.cells().get(k);
                for (int i = 0; i < cold.length; i++) {
                    placementPoints++;
                    if (Double.doubleToRawLongBits(cold[i]) != Double.doubleToRawLongBits(cached[i])
                            || Double.doubleToRawLongBits(cold[i]) != Double.doubleToRawLongBits(direct[i])) {
                        placementMismatch++;
                    }
                    int idx = offsetCellIndex(i);
                    if (cells != null && cells[idx] != null
                            && Double.doubleToRawLongBits(cells[idx].height)
                                    != Double.doubleToRawLongBits(cold[i])) {
                        finalVsBaseDiff++;
                    }
                }
            }
        }
        check(placementMismatch == 0, "placement height cold/cached/direct mismatch: " + placementMismatch);
        check(finalVsBaseDiff > 0, "final terrain equals B at all placement points (contract test vacuous)");
        System.out.printf(Locale.ROOT,
                "ProductionMaterialProbe cells=%d dry=%d sea=%d hydroWater=%d regolith>0=%d orderMismatch=%d "
                        + "packMismatch=%d placementPoints=%d placementMismatch=%d finalVsBaseDiff=%d genTime=%.1fs%n",
                n, dryN, seaN, hydroWaterN, regolithN, mismatch, packMismatch,
                placementPoints, placementMismatch, finalVsBaseDiff,
                (System.nanoTime() - t0) / 1.0e9);
        System.out.println(pass ? "PRODUCTION MATERIAL PASS" : "PRODUCTION MATERIAL FAIL");
        if (!pass) System.exit(1);
    }

    private static Run run(long seed, int[][] chunks, boolean reverseOrder) throws Exception {
        Map<Long, Cell[]> out = new LinkedHashMap<>();
        Map<Long, double[]> cold = new LinkedHashMap<>();
        Map<Long, double[]> cached = new LinkedHashMap<>();
        Map<Long, double[]> direct = new LinkedHashMap<>();
        boolean coldLeftCacheEmpty = true;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            HeightProfile profile = HeightProfile.v2();
            CellGenerator gen = new CellGenerator(params, profile, true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            try {
                double hs = params.horizontalScale();
                // 冷态：在生成任何 chunk 之前采样全部放置点（含非整数 MC 坐标）。
                for (int[] p : chunks) {
                    double[] vals = new double[OFFS.length * OFFS.length];
                    double[] dir = new double[vals.length];
                    int k = 0;
                    for (int oz : OFFS) for (int ox : OFFS) {
                        double bx = p[0] * 16.0 + ox + 0.5;
                        double bz = p[1] * 16.0 + oz + 0.5;
                        vals[k] = terrain.sampleHeightNonBlocking(bx, bz);
                        dir[k] = gen.sampleHeightNonBlocking(bx / hs, bz / hs);
                        k++;
                    }
                    long key = key(p[0], p[1]);
                    cold.put(key, vals);
                    direct.put(key, dir);
                    if (terrain.peekChunk(p[0], p[1]) != null) coldLeftCacheEmpty = false;
                }
                if (reverseOrder) {
                    for (int i = chunks.length - 1; i >= 0; i--) {
                        int[] p = chunks[i];
                        out.put(key(p[0], p[1]), terrain.getChunkCells(p[0], p[1]));
                    }
                } else {
                    for (int[] p : chunks) out.put(key(p[0], p[1]), terrain.getChunkCells(p[0], p[1]));
                }
                // 已生成后再查同一批点：必须与冷态逐位相同。
                for (int[] p : chunks) {
                    double[] vals = new double[OFFS.length * OFFS.length];
                    int k = 0;
                    for (int oz : OFFS) for (int ox : OFFS) {
                        double bx = p[0] * 16.0 + ox + 0.5;
                        double bz = p[1] * 16.0 + oz + 0.5;
                        vals[k++] = terrain.sampleHeightNonBlocking(bx, bz);
                    }
                    cached.put(key(p[0], p[1]), vals);
                }
            } finally {
                terrain.closeProcessErosion();
            }
        }
        return new Run(out, cold, cached, direct, coldLeftCacheEmpty);
    }

    private static int offsetCellIndex(int i) {
        int ox = OFFS[i % OFFS.length], oz = OFFS[i / OFFS.length];
        return ox * 16 + oz;
    }

    private static boolean sameMaterial(SurfaceMaterial a, SurfaceMaterial b) {
        if (a == null || b == null) return a == b;
        return Double.doubleToRawLongBits(a.regolithBlocks()) == Double.doubleToRawLongBits(b.regolithBlocks())
                && Double.doubleToRawLongBits(a.sand()) == Double.doubleToRawLongBits(b.sand())
                && Double.doubleToRawLongBits(a.silt()) == Double.doubleToRawLongBits(b.silt())
                && Double.doubleToRawLongBits(a.clay()) == Double.doubleToRawLongBits(b.clay())
                && Double.doubleToRawLongBits(a.gravel()) == Double.doubleToRawLongBits(b.gravel())
                && Double.doubleToRawLongBits(a.solutePotential()) == Double.doubleToRawLongBits(b.solutePotential());
    }

    private static boolean checkUnit(double v) { return v >= -1e-9 && v <= 1.0 + 1e-9; }

    private static boolean fail(String what) {
        System.out.println("FAIL: " + what);
        pass = false;
        return false;
    }

    private static void check(boolean ok, String what) { if (!ok) fail(what); }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL); }

    private ProductionMaterialProbe() { }
}
