package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.surface.SurfaceMaterial;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * §7.4 生产 chunk 材料映射与顺序无关守门探针（2026-12-25）。
 *
 * <p>消费生产 {@link GeoGenesisTerrain#getChunkCells}（V2 全链：B + P + 共享环境材料 + 水文/盆地沉积），
 * 校验每格 {@code Cell.material} 非空、有限、粒度份额与溶质值域合法、打包地层与出露岩性一致；
 * 并用两个独立实例分别以正序/逆序请求同一对相邻 chunk，断言全部材料分量与高度<b>逐位一致</b>
 * （防「按缓存命中与否给不同材料/高度」回归）。</p>
 */
public final class ProductionMaterialProbe {
    private static boolean pass = true;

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
        Map<Long, Cell[]> forward = run(seed, chunks, false);
        Map<Long, Cell[]> reverse = run(seed, chunks, true);

        int n = 0, regolithN = 0, dryN = 0, seaN = 0, hydroWaterN = 0, mismatch = 0, packMismatch = 0;
        for (int[] pos : chunks) {
            Cell[] a = forward.get(key(pos[0], pos[1]));
            Cell[] b = reverse.get(key(pos[0], pos[1]));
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
        check(dryN > 0, "no dry land cells in production chunks (terrestrial rock/material untested)");
        check(hydroWaterN > 0, "no river/lake cells in production chunks (basin sediment untested)");
        System.out.printf(Locale.ROOT,
                "ProductionMaterialProbe cells=%d dry=%d sea=%d hydroWater=%d regolith>0=%d orderMismatch=%d packMismatch=%d genTime=%.1fs%n",
                n, dryN, seaN, hydroWaterN, regolithN, mismatch, packMismatch,
                (System.nanoTime() - t0) / 1.0e9);
        System.out.println(pass ? "PRODUCTION MATERIAL PASS" : "PRODUCTION MATERIAL FAIL");
        if (!pass) System.exit(1);
    }

    private static Map<Long, Cell[]> run(long seed, int[][] chunks, boolean reverseOrder) throws Exception {
        Map<Long, Cell[]> out = new LinkedHashMap<>();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            HeightProfile profile = HeightProfile.v2();
            CellGenerator gen = new CellGenerator(params, profile, true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            try {
                if (reverseOrder) {
                    for (int i = chunks.length - 1; i >= 0; i--) {
                        int[] p = chunks[i];
                        out.put(key(p[0], p[1]), terrain.getChunkCells(p[0], p[1]));
                    }
                } else {
                    for (int[] p : chunks) out.put(key(p[0], p[1]), terrain.getChunkCells(p[0], p[1]));
                }
            } finally {
                terrain.closeProcessErosion();
            }
        }
        return out;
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
