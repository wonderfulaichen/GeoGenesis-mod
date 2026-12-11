package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * I0 只读适配：把现有 ParticleTile + BaseWorldSampler 输出装进一份 SurfaceTile。
 * 不改变任何生产路径；用于验证共享环境字段与现有数据同源。
 */
public final class SurfaceTileProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        double cx = a.length >= 1 ? Double.parseDouble(a[0]) : 45000;
        double cz = a.length >= 2 ? Double.parseDouble(a[1]) : -4100;
        String profileId = a.length >= 3 ? a[2] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 4 ? a[3] : "center");
        HeightProfile profile = HeightProfile.fromId(profileId);

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            int ox = Math.floorDiv((int) Math.floor(cx), 48) * 48;
            int oz = Math.floorDiv((int) Math.floor(cz), 48) * 48;
            File out = ProbePaths.outputDir("build/surface-tile");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " owner=" + ox + "," + oz + "\n");
            run(ctx, out, ox, oz, profileId);
        }
        System.out.println("I0 SURFACE TILE ADAPTER PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "surface-tile-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:surface-tile", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, File out, int ox, int oz, String profile)
            throws Exception {
        TileGeometry.Owner owner = new TileGeometry.Owner(ox, oz);
        ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "i0=adapter",
                null, null, ProcessContext.TERMINAL_DEPOSIT_DEFAULT,
                ProcessContext.REGOLITH_EROSION_DEFAULT, true, true, 0, 0xF);
        var def = ctx.definition();
        BaseWorldSampler base = new BaseWorldSampler(def.seed(), def.terrain(),
                def.heightProfile(), def.settings());
        SurfaceTile surface = new SurfaceTile(ox, oz, 48);

        double seaE = ctx.seaE();
        double seaY = ctx.height(seaE);
        int sea = 0, material = 0;
        double supply = 0, regolith = 0;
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
            surface.setWind(wx, wz, 0, 0);
            double s = tile.supplyAt(wx, wz);
            surface.setSupply(wx, wz, s, 0, 0, 0);
            supply += s;
            if (bc.material != null && bc.material.hasRegolith()) {
                material++;
                regolith += bc.material.regolithBlocks();
            }
            boolean isSea = e < seaE;
            surface.setSeaMask(wx, wz, isSea);
            surface.setWaterKind(wx, wz, isSea ? SurfaceTile.WATER_SEA : SurfaceTile.WATER_NONE);
            surface.setWaterSurfaceY(wx, wz, isSea ? seaY : y);
            if (isSea) sea++;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== I0 SurfaceTile read-only adapter ===\n")
                .append("profile=").append(profile).append(" owner=").append(ox).append(',').append(oz)
                .append(" cells=48x48\n")
                .append(String.format(Locale.ROOT,
                        "sea=%d land=%d material=%d supply=%.6f regolithMean=%.3f%n",
                        sea, 48 * 48 - sea, material, supply,
                        regolith / Math.max(1, material)))
                .append(String.format(Locale.ROOT,
                        "groundE=[%.6f,%.6f] groundY=[%.3f,%.3f] seaE=%.6f seaY=%.3f%n",
                        min(surface, true), max(surface, true),
                        min(surface, false), max(surface, false), seaE, seaY))
                .append("note: waterVolume=0, channel/lake masks=false; water surface is sea level only.\n");
        Files.writeString(out.toPath().resolve("summary.txt"), sb.toString());
        System.out.print(sb);
    }

    private static double min(SurfaceTile t, boolean e) {
        double v = Double.POSITIVE_INFINITY;
        for (int z = t.originZ(); z < t.originZ() + t.size(); z++)
            for (int x = t.originX(); x < t.originX() + t.size(); x++)
                v = Math.min(v, e ? t.groundE(x, z) : t.groundY(x, z));
        return v;
    }

    private static double max(SurfaceTile t, boolean e) {
        double v = Double.NEGATIVE_INFINITY;
        for (int z = t.originZ(); z < t.originZ() + t.size(); z++)
            for (int x = t.originX(); x < t.originX() + t.size(); x++)
                v = Math.max(v, e ? t.groundE(x, z) : t.groundY(x, z));
        return v;
    }
}
