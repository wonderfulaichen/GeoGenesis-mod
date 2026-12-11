package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.hydrology.model.HydrologyPipeline;
import com.geogenesis.worldgen.hydrology.model.LakeWaterBalance;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Arrays;
import java.util.Locale;

/**
 * I2-lite 诊断：同一 48² V2 窗口把侵蚀 dis 与现有水文 channel/lake/sea
 * 写进同一份 SurfaceTile；只打印统计，不写任何文件（避免路径穿越面）。
 */
public final class WaterFieldProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int HALF = 48;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        double cx = a.length >= 1 ? Double.parseDouble(a[0]) : 45000;
        double cz = a.length >= 2 ? Double.parseDouble(a[1]) : -4100;
        String profileId = a.length >= 3 ? a[2] : HeightProfile.V2_ID;
        HeightProfile profile = HeightProfile.fromId(profileId);

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            int ox = Math.floorDiv((int) Math.floor(cx), 48) * 48;
            int oz = Math.floorDiv((int) Math.floor(cz), 48) * 48;
            run(ctx, ox, oz, profileId);
        }
        System.out.println("I2-LITE WATER FIELD PROBE PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "water-field-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:water-field", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, int ox, int oz, String profileId) throws Exception {
        TileGeometry.Owner owner = new TileGeometry.Owner(ox, oz);
        ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "i2=water",
                null, null, ProcessContext.TERMINAL_DEPOSIT_DEFAULT,
                ProcessContext.REGOLITH_EROSION_DEFAULT, false, true, 0, 0xF);

        var def = ctx.definition();
        BaseWorldSampler base = new BaseWorldSampler(def.seed(), def.terrain(),
                def.heightProfile(), def.settings());
        SurfaceTile surface = new SurfaceTile(ox, oz, 48);
        double[] dis = new double[48 * 48];
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            BaseColumn bc = base.sample(wx, wz);
            double delta = tile.at(wx, wz);
            double e = ctx.assemble(bc.e, delta);
            double y = ctx.height(e);
            surface.setGroundE(wx, wz, e);
            surface.setGroundY(wx, wz, y);
            surface.setRockTypeId(wx, wz, bc.rockTypeId);
            surface.setRockLayer(wx, wz, bc.rockLayer);
            surface.setMaterial(wx, wz, bc.material);
            surface.setTemperature(wx, wz, bc.temperature);
            surface.setHumidity(wx, wz, bc.humidity);
            surface.setPrecipitation(wx, wz, bc.precipitation);
            double d = tile.dischargeAt(wx, wz);
            surface.setWaterVolume(wx, wz, d);
            dis[j * 48 + i] = d;
        }

        int centerX = ox + 24, centerZ = oz + 24;
        var climate = new LakeWaterBalance.Climate(0.004, 0.002, 0.3);
        TerrainParams tp = ctx.definition().terrain();
        double hs = Math.max(0.01, tp.horizontalScale());
        int radiusBlocks = Math.max(1, (int) Math.round(HALF * hs));
        int centerBlockX = (int) Math.round(centerX * hs);
        int centerBlockZ = (int) Math.round(centerZ * hs);
        HydrologyPipeline.Result h;
        try (ProcessRuntime runtime = new ProcessRuntime(ctx, new ProcessRuntime.Budget(2, 16, 32))) {
            var input = new com.geogenesis.worldgen.hydrology.model.ProcessModelTerrainInput(runtime);
            h = HydrologyPipeline.run(input, tp,
                    new HydrologyPipeline.Request(centerBlockX, centerBlockZ, radiusBlocks, 1, climate,
                            0, HydrologyPipeline.RiverModel.D8, 400_000, null));
        }

        int n = h.nx();
        int channel = 0, lake = 0, sea = 0;
        double disCh = 0, disOther = 0;
        int nCh = 0, nOther = 0;
        double bedDiffSum = 0, bedDiffMax = 0;
        int bedDiffCells = 0;
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            int bx = (int) Math.floor(wx * hs), bz = (int) Math.floor(wz * hs);
            int hi = bx - (centerBlockX - radiusBlocks), hj = bz - (centerBlockZ - radiusBlocks);
            if (hi < 0 || hj < 0 || hi >= n || hj >= n) continue;
            int k = hi * n + hj;
            boolean isSea = h.sea()[k];
            boolean isLake = h.lake()[k];
            boolean isChannel = h.channel()[k];
            surface.setSeaMask(wx, wz, isSea);
            surface.setLakeMask(wx, wz, isLake);
            surface.setChannelMask(wx, wz, isChannel);
            double waterSurface = h.waterSurface()[k];
            surface.setWaterSurfaceY(wx, wz, waterSurface);
            double depth = (isSea || isLake || isChannel)
                    ? Math.max(0.0, waterSurface - surface.groundY(wx, wz)) : 0.0;
            surface.setWaterVolume(wx, wz, depth);
            surface.setWaterKind(wx, wz,
                    isSea ? SurfaceTile.WATER_SEA
                            : isLake ? SurfaceTile.WATER_LAKE
                            : isChannel ? SurfaceTile.WATER_RIVER
                            : SurfaceTile.WATER_NONE);
            if (isSea) sea++;
            if (isLake) lake++;
            if (isChannel) channel++;
            double d = dis[j * 48 + i];
            if (isLake || isChannel) { disCh += d; nCh++; } else { disOther += d; nOther++; }
            double bedDiff = Math.abs(h.bed()[k] - surface.groundY(wx, wz));
            bedDiffSum += bedDiff;
            bedDiffMax = Math.max(bedDiffMax, bedDiff);
            if (bedDiff > 1e-6) bedDiffCells++;
        }

        double[] sorted = dis.clone();
        Arrays.sort(sorted);
        double top = sorted[(int) Math.floor(sorted.length * 0.9)];
        int topN = 0, topHit = 0;
        for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
            int wx = ox + i, wz = oz + j;
            int bx = (int) Math.floor(wx * hs), bz = (int) Math.floor(wz * hs);
            int hi = bx - (centerBlockX - radiusBlocks), hj = bz - (centerBlockZ - radiusBlocks);
            if (hi < 0 || hj < 0 || hi >= n || hj >= n) continue;
            if (dis[j * 48 + i] < top) continue;
            topN++;
            int k = hi * n + hj;
            if (h.channel()[k] || h.lake()[k]) topHit++;
        }
        double precision = topN == 0 ? 0 : topHit / (double) topN;
        double recall = (channel + lake) == 0 ? 0 : topHit / (double) (channel + lake);

        StringBuilder sb = new StringBuilder();
        sb.append("=== I2-lite SurfaceTile bridge ===\n")
                .append("profile=").append(profileId).append(" owner=").append(ox).append(',').append(oz)
                .append(" center=").append(centerX).append(',').append(centerZ)
                .append(" cells=48x48\n")
                .append(String.format(Locale.ROOT,
                        "hydrology: sea=%d lake=%d channel=%d%n", sea, lake, channel))
                .append(String.format(Locale.ROOT,
                        "dis: sum=%.6f max=%.6f meanChannelLake=%.6f meanOther=%.6f%n",
                        Arrays.stream(dis).sum(), sorted[sorted.length - 1],
                        disCh / Math.max(1, nCh), disOther / Math.max(1, nOther)))
                .append(String.format(Locale.ROOT,
                        "top10%%: cells=%d overlap(channel/lake)=%d precision=%.3f recall=%.3f%n",
                        topN, topHit, precision, recall))
                .append(String.format(Locale.ROOT,
                        "bedVsGroundY: cells=%d mean=%.6f max=%.6f%n",
                        bedDiffCells, bedDiffSum / Math.max(1, bedDiffCells), bedDiffMax))
                .append("note: waterVolume/waterSurface/kind/masks from hydrology; dis is diagnostic only.\n");
        System.out.print(sb);
    }
}
