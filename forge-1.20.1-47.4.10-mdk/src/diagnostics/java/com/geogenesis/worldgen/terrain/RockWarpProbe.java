package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * V2 岩性构造采样对齐探针（2026-12-25）：扫描网格对比
 * {@link MorphTerrainSampler#productionTectonicSample}（V2 扭曲板界）与原始
 * {@link TectonicField#sample} 的 btype/岩性差异。
 *
 * <p>用途：确认“岩性/地层/侵蚀硬度跟随 V2 扭曲板界”开关真的改变岩性（而非全窗口
 * 碰巧都在板块内部 → 假阴性），并输出首个差异坐标供 A/B 精确图选窗。</p>
 *
 * <p>用法：{@code gradlew runRockWarpProbe [-PprobeArgs="seed"}；
 * {@code -Dgeogenesis.v2RockTectonic=false} 时差异应为 0。</p>
 */
public final class RockWarpProbe {
    private static final int GRID = 31;
    private static final double STEP_WU = 4_000.0;

    public static void main(String[] args) {
        if (args.length == 1 && args[0].contains(",")) args = args[0].split(",");
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        double centerX = args.length >= 3 ? Double.parseDouble(args[1]) : 0.0;
        double centerZ = args.length >= 3 ? Double.parseDouble(args[2]) : 0.0;
        double step = args.length >= 4 ? Double.parseDouble(args[3]) : STEP_WU;
        TerrainParams params = TerrainParams.defaults();
        MorphTerrainSampler terrain = new MorphTerrainSampler(seed, params, HeightProfile.v2());
        TectonicField rawField = terrain.tectonicField();
        int btypeDiff = 0, rockDiff = 0, rockDiffLand = 0, rockDiffSea = 0;
        double firstX = Double.NaN, firstZ = Double.NaN;
        for (int iz = 0; iz < GRID; iz++) {
            for (int ix = 0; ix < GRID; ix++) {
                double x = centerX + (ix - GRID / 2) * step;
                double z = centerZ + (iz - GRID / 2) * step;
                TectonicField.Sample raw = rawField.sample(x, z);
                TectonicField.Sample prod = terrain.productionTectonicSample(x, z);
                if (raw.btype() != prod.btype()) btypeDiff++;
                boolean land = terrain.sampleE(x, z) >= 0.0;
                int lr = StratumField.rockTypeId(raw, land, 0);
                int lp = StratumField.rockTypeId(prod, land, 0);
                if (lr != lp) {
                    rockDiff++;
                    if (land) rockDiffLand++;
                    else rockDiffSea++;
                    if (Double.isNaN(firstX)) {
                        firstX = x;
                        firstZ = z;
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "RockWarpProbe seed=%d grid=%dx%d step=%.0fwu btypeDiff=%d rockDiff=%d (land=%d sea=%d)%n",
                seed, GRID, GRID, step, btypeDiff, rockDiff, rockDiffLand, rockDiffSea);
        if (!Double.isNaN(firstX)) {
            double hs = params.horizontalScale();
            int cx = (int) Math.floor(firstX * hs / 16.0);
            int cz = (int) Math.floor(firstZ * hs / 16.0);
            System.out.printf(Locale.ROOT, "firstDiff(x=%.0fwu, z=%.0fwu) chunk=(%d,%d)%n",
                    firstX, firstZ, cx, cz);
        }
        boolean enabled = MorphTerrainSampler.v2RockTectonicEnabled();
        boolean pass = enabled ? rockDiff > 0 : rockDiff == 0;
        System.out.println(pass ? "ROCK WARP PASS" : "ROCK WARP FAIL");
        if (!pass) System.exit(1);
    }

    private RockWarpProbe() { }
}
