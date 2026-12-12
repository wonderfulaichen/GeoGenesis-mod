package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.SurfaceCellAdapter;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.Locale;

/** I2 单向投影 A/B：生产 getChunkCells（含水文）→ SurfaceTile → Cell，只打印差异。 */
public final class I2OneWayCouplingProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        double cx = a.length >= 1 ? Double.parseDouble(a[0]) : 45000;
        double cz = a.length >= 2 ? Double.parseDouble(a[1]) : -4100;
        String profileId = a.length >= 3 ? a[2] : HeightProfile.V2_ID;
        HeightProfile profile = HeightProfile.fromId(profileId);
        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(tp, profile, true);
        gen.seed(SEED);
        double hs = Math.max(0.01, tp.horizontalScale());
        int chunkX = (int) Math.floor(cx / hs / 16.0);
        int chunkZ = (int) Math.floor(cz / hs / 16.0);

        GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
        Cell[] cells = terrain.getChunkCells(chunkX, chunkZ);
        double seaY = terrain.seaLevel();
        SurfaceTile tile = new SurfaceTile(chunkX * 16, chunkZ * 16, 16);
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int x = chunkX * 16 + lx, z = chunkZ * 16 + lz;
            SurfaceCellAdapter.readCell(cells[lx * 16 + lz], tile, x, z, seaY);
        }

        int n = 0;
        int eBad = 0, hBad = 0, matBad = 0, climateBad = 0, rockBad = 0, waterBad = 0;
        double eMax = 0, hMax = 0, waterMax = 0;
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int x = chunkX * 16 + lx, z = chunkZ * 16 + lz;
            Cell src = cells[lx * 16 + lz];
            Cell dst = new Cell();
            SurfaceCellAdapter.writeCell(tile, x, z, dst);
            n++;
            if (Math.abs(dst.e - src.e) > 1e-9) { eBad++; eMax = Math.max(eMax, Math.abs(dst.e - src.e)); }
            if (Math.abs(dst.height - src.height) > 1e-9) { hBad++; hMax = Math.max(hMax, Math.abs(dst.height - src.height)); }
            if (!sameMaterial(dst, src)) matBad++;
            if (Math.abs(dst.temperature - src.temperature) > 1e-9
                    || Math.abs(dst.humidity - src.humidity) > 1e-9
                    || Math.abs(dst.precipitation - src.precipitation) > 1e-9) climateBad++;
            if (dst.rockTypeId != src.rockTypeId || dst.rockLayer != src.rockLayer) rockBad++;
            double wd = Math.max(Math.abs(dst.riverSurfaceY - src.riverSurfaceY),
                    Math.abs(dst.riverNetDischarge - src.riverNetDischarge));
            if (dst.isLake != src.isLake || dst.lakeMask != src.lakeMask
                    || dst.riverType != src.riverType || wd > 1e-9) {
                waterBad++; waterMax = Math.max(waterMax, wd);
            }
        }
        System.out.println("=== I2 one-way production projection ===");
        System.out.printf(Locale.ROOT, "chunk=%d,%d profile=%s cells=%d%n",
                chunkX, chunkZ, profileId, n);
        System.out.printf(Locale.ROOT, "eBad=%d eMax=%.3e heightBad=%d hMax=%.3e%n",
                eBad, eMax, hBad, hMax);
        System.out.printf(Locale.ROOT,
                "materialBad=%d climateBad=%d rockBad=%d waterBad=%d waterMax=%.3e%n",
                matBad, climateBad, rockBad, waterBad, waterMax);

        // S2.5b：检查生产 SurfaceTile 是否已由水文写回（仅 -Dgeogenesis.surfaceTile=true）。
        var runtime = gen.processRuntime();
        SurfaceTile prod = runtime == null ? null
                : runtime.surfaceTileIfCached(cx / hs, cz / hs);
        if (prod == null) {
            System.out.println("production SurfaceTile: null (surfaceTile off or not built)");
        } else {
            int sea = 0, lake = 0, river = 0, wet = 0;
            double maxDepth = 0;
            for (int z = prod.originZ(); z < prod.originZ() + prod.size(); z++) {
                for (int x = prod.originX(); x < prod.originX() + prod.size(); x++) {
                    byte kind = prod.waterKind(x, z);
                    if (kind == SurfaceTile.WATER_SEA) sea++;
                    else if (kind == SurfaceTile.WATER_LAKE) lake++;
                    else if (kind == SurfaceTile.WATER_RIVER) river++;
                    if (prod.waterDepth(x, z) > 0) { wet++; maxDepth = Math.max(maxDepth, prod.waterDepth(x, z)); }
                }
            }
            System.out.printf(Locale.ROOT,
                    "production SurfaceTile: sea=%d lake=%d river=%d wet=%d maxDepth=%.3f%n",
                    sea, lake, river, wet, maxDepth);
        }
        System.out.println("I2-ONE-WAY PROJECTION PASS");
    }

    private static boolean sameMaterial(Cell a, Cell b) {
        var x = a.material;
        var y = b.material;
        if (x == null || y == null) return x == y;
        return Math.abs(x.regolithBlocks() - y.regolithBlocks()) < 1e-9
                && Math.abs(x.sand() - y.sand()) < 1e-9
                && Math.abs(x.silt() - y.silt()) < 1e-9
                && Math.abs(x.clay() - y.clay()) < 1e-9
                && Math.abs(x.gravel() - y.gravel()) < 1e-9
                && Math.abs(x.solutePotential() - y.solutePotential()) < 1e-9;
    }
}
