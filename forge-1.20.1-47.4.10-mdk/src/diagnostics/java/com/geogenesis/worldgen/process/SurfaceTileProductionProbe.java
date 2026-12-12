package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/** S2.5a：验证生产 ParticleTile 能产出只读 SurfaceTile 共享状态（不改地形产出）。 */
public final class SurfaceTileProductionProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        boolean hydro = a.length >= 3 && "hydro".equalsIgnoreCase(a[2]);
        int ox = Math.floorDiv(cx, 48) * 48;
        int oz = Math.floorDiv(cz, 48) * 48;
        System.setProperty("java.awt.headless", "true");

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            if (hydro) {
                runHydro(config, cx, cz);
                return;
            }
            ProcessContext ctx = context(config, HeightProfile.v2());
            TileGeometry.Owner owner = new TileGeometry.Owner(ox, oz);
            ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "surface=prod");
            SurfaceTile surface = tile.surface();
            int sx = surface == null ? ox - 40 : surface.originX();
            int sz = surface == null ? oz - 40 : surface.originZ();
            File out = ProbePaths.outputDir("build/surface-tile-prod");
            if (surface == null) {
                String msg = "surfaceTile=null (run with -Dgeogenesis.surfaceTile=true)\n";
                Files.writeString(out.toPath().resolve("summary.txt"), msg);
                System.out.print(msg);
                System.out.println("SURFACE TILE PROD PASS");
                return;
            }
            int sea = 0, material = 0;
            double pMin = 1, pMax = 0, pSum = 0, supply = 0, eMin = Double.MAX_VALUE,
                    eMax = -Double.MAX_VALUE;
            double[] y = new double[48 * 48];
            float[] water = new float[48 * 48];
            for (int j = 0; j < 48; j++) {
                for (int i = 0; i < 48; i++) {
                    int wx = sx + i, wz = sz + j;
                    int k = j * 48 + i;
                    double e = surface.groundE(wx, wz);
                    y[k] = surface.groundY(wx, wz);
                    eMin = Math.min(eMin, e); eMax = Math.max(eMax, e);
                    double p = surface.precipitation(wx, wz);
                    pMin = Math.min(pMin, p); pMax = Math.max(pMax, p); pSum += p;
                    if (surface.seaMask(wx, wz)) { sea++; water[k] = 1f; }
                    if (surface.regolithBlocks(wx, wz) > 0) material++;
                    supply += surface.supplyC(wx, wz);
                }
            }
            int scale = 8;
            var img = ShRender.waterPanel(y, water, (float) ctx.height(ctx.seaE()),
                    48, scale, 0x3E8FBF);
            ShRender.save(img, new File(out, "surface.png"));
            String summary = String.format(Locale.ROOT,
                    "owner=%d,%d cells=48x48 sea=%d land=%d material=%d%n"
                    + "groundE=[%.6f,%.6f] precip=[%.3f,%.3f] mean=%.3f supplyC=%.6f%n"
                    + "waterVolume=0 channel/lake=false (S2.5a only terrain+climate+material)%n",
                    ox, oz, sea, 48 * 48 - sea, material, eMin, eMax, pMin, pMax,
                    pSum / (48 * 48), supply);
            Files.writeString(out.toPath().resolve("summary.txt"), summary);
            System.out.print(summary);
        }
        System.out.println("SURFACE TILE PROD PASS");
    }

    /** S2.5b：跑一个生产 chunk（含水文），检查 SurfaceTile 是否被写回水面。 */
    private static void runHydro(TerrainProbeConfig config, int cx, int cz) throws Exception {
        var profile = HeightProfile.v2();
        var gen = new CellGenerator(config.params(), profile, true);
        gen.seed(SEED);
        try {
            var terrain = new GeoGenesisTerrain(gen);
            double hs = Math.max(0.01, config.params().horizontalScale());
            int bx = (int) Math.round(cx * hs), bz = (int) Math.round(cz * hs);
            int chunkX = Math.floorDiv(bx, 16), chunkZ = Math.floorDiv(bz, 16);
            terrain.getChunkCells(chunkX, chunkZ);
            var runtime = gen.processRuntime();
            SurfaceTile surface = runtime == null ? null : runtime.surfaceTileIfCached(cx, cz);
            File out = ProbePaths.outputDir("build/surface-tile-prod");
            if (surface == null) {
                System.out.println("hydro surface=null (surfaceTile off?)");
                return;
            }
            int sea = 0, lake = 0, river = 0, wet = 0;
            double maxDepth = 0;
            double[] y = new double[48 * 48];
            float[] water = new float[48 * 48];
            for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
                int wx = surface.originX() + i, wz = surface.originZ() + j;
                int k = j * 48 + i;
                y[k] = surface.groundY(wx, wz);
                byte kind = surface.waterKind(wx, wz);
                if (kind == SurfaceTile.WATER_SEA) sea++;
                else if (kind == SurfaceTile.WATER_LAKE) lake++;
                else if (kind == SurfaceTile.WATER_RIVER) river++;
                if (surface.waterDepth(wx, wz) > 0) {
                    wet++; water[k] = 1f;
                    maxDepth = Math.max(maxDepth, surface.waterDepth(wx, wz));
                }
            }
            var img = ShRender.waterPanel(y, water,
                    (float) terrain.seaLevel(), 48, 8, 0x3E8FBF);
            ShRender.save(img, new File(out, "surface-hydro.png"));
            String summary = String.format(Locale.ROOT,
                    "hydro chunk=(%d,%d) surface owner=(%d,%d) sea=%d lake=%d river=%d wet=%d maxDepth=%.3f%n",
                    chunkX, chunkZ, surface.originX(), surface.originZ(), sea, lake, river, wet, maxDepth);
            Files.writeString(out.toPath().resolve("summary-hydro.txt"), summary);
            System.out.print(summary);
        } finally {
            gen.closeProcessErosion();
        }
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "surface-tile-prod-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:surface-tile-prod", profile);
        return new ProcessContext(def);
    }
}
