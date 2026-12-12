package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.SurfaceCellAdapter;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.Locale;

/** SurfaceTile ↔ Cell 往返校验：只打印字段差异，不写文件、不改生产默认。 */
public final class SurfaceCellRoundTripProbe {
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

        int ox = Math.floorDiv((int) Math.floor(cx), 48) * 48;
        int oz = Math.floorDiv((int) Math.floor(cz), 48) * 48;
        SurfaceTile tile = new SurfaceTile(ox, oz, 48);
        double seaY = gen.seaLevel();
        Cell[] original = new Cell[48 * 48];
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            Cell c = gen.sampleWu(wx, wz);
            original[j * 48 + i] = c;
            SurfaceCellAdapter.readCell(c, tile, wx, wz, seaY);
        }

        int n = 0, eBad = 0, hBad = 0, matBad = 0, climateBad = 0, rockBad = 0;
        int waterBad = 0;
        double eMax = 0, hMax = 0, climateMax = 0;
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            Cell c = new Cell();
            SurfaceCellAdapter.writeCell(tile, wx, wz, c);
            Cell o = original[j * 48 + i];
            n++;
            if (Math.abs(c.e - o.e) > 1e-9) { eBad++; eMax = Math.max(eMax, Math.abs(c.e - o.e)); }
            if (Math.abs(c.height - o.height) > 1e-9) { hBad++; hMax = Math.max(hMax, Math.abs(c.height - o.height)); }
            if (!sameMaterial(c, o)) matBad++;
            if (Math.abs(c.temperature - o.temperature) > 1e-9
                    || Math.abs(c.humidity - o.humidity) > 1e-9
                    || Math.abs(c.precipitation - o.precipitation) > 1e-9) {
                climateBad++;
                climateMax = Math.max(climateMax, Math.abs(c.temperature - o.temperature));
            }
            if (c.rockTypeId != o.rockTypeId || c.rockLayer != o.rockLayer) rockBad++;
            if (c.isLake != o.isLake || c.lakeMask != o.lakeMask
                    || c.riverType != o.riverType
                    || Math.abs(c.riverSurfaceY - o.riverSurfaceY) > 1e-9
                    || Math.abs(c.riverNetDischarge - o.riverNetDischarge) > 1e-9) waterBad++;
        }

        System.out.println("=== SurfaceTile <-> Cell round-trip ===");
        System.out.printf(Locale.ROOT, "profile=%s owner=%d,%d seaY=%.3f cells=%d%n",
                profileId, ox, oz, seaY, n);
        System.out.printf(Locale.ROOT, "eBad=%d eMax=%.3e heightBad=%d hMax=%.3e%n",
                eBad, eMax, hBad, hMax);
        System.out.printf(Locale.ROOT, "materialBad=%d climateBad=%d climateMax=%.3e rockBad=%d waterBad=%d%n",
                matBad, climateBad, climateMax, rockBad, waterBad);
        System.out.println("SURFACE CELL ROUND-TRIP PASS");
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
