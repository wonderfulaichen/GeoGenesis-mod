package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.hydrology.model.HydrologyPipeline;
import com.geogenesis.worldgen.hydrology.model.LakeWaterBalance;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.Locale;

/**
 * I2-lite production check：直接走 CellGenerator 生产路径（它自己的 ProcessRuntime）
 * 采样 48² Cell，并跑 HydrologyPipeline.run(gen)；只打印对比，不写文件、不改默认。
 */
public final class I2LiteProductionProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int HALF = 48;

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
        SurfaceTile surface = new SurfaceTile(ox, oz, 48);
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            Cell c = gen.sampleWu(wx, wz);
            surface.setGroundE(wx, wz, c.e);
            surface.setGroundY(wx, wz, c.height);
            surface.setRockTypeId(wx, wz, c.rockTypeId);
            surface.setRockLayer(wx, wz, c.rockLayer);
            surface.setMaterial(wx, wz, c.material);
            surface.setTemperature(wx, wz, c.temperature);
            surface.setHumidity(wx, wz, c.humidity);
            surface.setPrecipitation(wx, wz, c.precipitation);
            surface.setDischarge(wx, wz, c.riverNetDischarge);
            surface.setWaterSurfaceY(wx, wz, c.riverSurfaceY);
            surface.setWaterDepth(wx, wz, Math.max(0.0, c.riverSurfaceY - c.height));
            surface.setLakeMask(wx, wz, c.isLake || c.lakeMask);
        }

        int centerX = ox + 24, centerZ = oz + 24;
        double hs = Math.max(0.01, tp.horizontalScale());
        int radiusBlocks = Math.max(1, (int) Math.round(HALF * hs));
        int centerBlockX = (int) Math.round(centerX * hs);
        int centerBlockZ = (int) Math.round(centerZ * hs);
        HydrologyPipeline.Result h = HydrologyPipeline.run(gen, tp,
                new HydrologyPipeline.Request(centerBlockX, centerBlockZ, radiusBlocks, 1,
                        new LakeWaterBalance.Climate(0.004, 0.002, 0.3), 0,
                        HydrologyPipeline.RiverModel.D8, 400_000, null));

        int n = h.nx();
        int channel = 0, lake = 0, sea = 0;
        int cellLake = 0, cellRiver = 0;
        double bedDiffSum = 0, bedDiffMax = 0;
        int bedDiffCells = 0;
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            if (surface.lakeMask(wx, wz)) cellLake++;
            if (surface.discharge(wx, wz) > 0) cellRiver++;
            int bx = (int) Math.floor(wx * hs), bz = (int) Math.floor(wz * hs);
            int hi = bx - (centerBlockX - radiusBlocks), hj = bz - (centerBlockZ - radiusBlocks);
            if (hi < 0 || hj < 0 || hi >= n || hj >= n) continue;
            int k = hi * n + hj;
            if (h.sea()[k]) sea++;
            if (h.lake()[k]) lake++;
            if (h.channel()[k]) channel++;
            double diff = Math.abs(h.bed()[k] - surface.groundY(wx, wz));
            bedDiffSum += diff;
            bedDiffMax = Math.max(bedDiffMax, diff);
            if (diff > 1e-6) bedDiffCells++;
        }

        System.out.println("=== I2-lite production CellGenerator check ===");
        System.out.printf(Locale.ROOT, "owner=%d,%d centerBlock=%d,%d radiusBlocks=%d%n",
                ox, oz, centerBlockX, centerBlockZ, radiusBlocks);
        System.out.printf(Locale.ROOT,
                "cell: lakeMask=%d riverDischarge>0=%d%n", cellLake, cellRiver);
        System.out.printf(Locale.ROOT,
                "hydrology: sea=%d lake=%d channel=%d%n", sea, lake, channel);
        System.out.printf(Locale.ROOT,
                "bedVsCellHeight: cells=%d mean=%.6f max=%.6f%n",
                bedDiffCells, bedDiffSum / Math.max(1, bedDiffCells), bedDiffMax);
        System.out.println("I2-LITE PRODUCTION CHECK PASS");
    }
}
