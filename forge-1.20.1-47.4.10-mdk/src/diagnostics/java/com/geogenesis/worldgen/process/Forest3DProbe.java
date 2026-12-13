package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.ForestSceneFactory;
import com.geogenesis.client.preview.tree3d.SoftRenderer;
import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.TreeLayouts;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * R004 V2B 小片林 3D 预览探针：生产 {@code SurfaceTile} 局部窗口 → 地形柱体 + 树群 → PNG。
 *
 * <pre>{@code
 * gradlew runForest3DProbe -PprobeArgs="cx,cz,size,px"
 * # 默认 5000,-5000,24,640；输出 build/forest3d/forest.png
 * }</pre>
 */
public final class Forest3DProbe {

    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int TILE = 48;

    private Forest3DProbe() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        System.setProperty("geogenesis.surfaceTile", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 5000;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -5000;
        int size = a.length >= 3 ? Integer.parseInt(a[2]) : 24;
        int px = a.length >= 4 ? Integer.parseInt(a[3]) : 640;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            int ox = Math.floorDiv(cx, TILE) * TILE;
            int oz = Math.floorDiv(cz, TILE) * TILE;
            ParticleTile tile = ParticleTile.build(ctx, new TileGeometry.Owner(ox, oz),
                    () -> false, "surface=forest3d");
            SurfaceTile s = tile.surface();
            if (s == null) throw new IllegalStateException("SurfaceTile=null");
            int n = Math.min(size, TILE - 2);
            int wx0 = s.originX() + (TILE - n) / 2;
            int wz0 = s.originZ() + (TILE - n) / 2;
            ForestSceneFactory.Result result = ForestSceneFactory.build(s, wx0, wz0, n,
                    ctx::snowLineE, TreeLayouts.defaultLayout());
            SoftRenderer.Result r = SoftRenderer.render(result.scene(),
                    ForestSceneFactory.camera(result, s.cellBlocks(), px, 35.0, 28.0, 1.0));
            File out = ProbePaths.outputDir("build/forest3d");
            ImageIO.write(r.image(), "png", new File(out, "forest.png"));
            String summary = String.format(Locale.ROOT,
                    "window=(%d,%d) size=%d cells cellBlocks=%.2f blocks=%d trees=%d faces=%d%n",
                    wx0, wz0, n, s.cellBlocks(), result.scene().size(),
                    result.trees().size(), r.faces());
            Files.writeString(out.toPath().resolve("summary.txt"), summary);
            System.out.print(summary);
            System.out.println("FOREST 3D PASS");
        }
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "forest3d-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:forest3d", profile);
        return new ProcessContext(def);
    }
}
