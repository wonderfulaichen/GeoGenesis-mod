package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.BlockTerrainSceneFactory;
import com.geogenesis.client.preview.tree3d.SoftRenderer;
import com.geogenesis.client.preview.tree3d.VoxelScene;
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
 * R004 方块级地形 3D 预览探针：生产 {@code SurfaceTile} 局部窗口 → 1 方块柱体 + 水面 + 树 → PNG。
 *
 * <pre>{@code
 * gradlew runBlockTerrainProbe -PprobeArgs="cx,cz,size,px"
 * # 默认 5000,-5000,24,640；输出 build/blockterrain/
 * }</pre>
 */
public final class BlockTerrainProbe {

    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int TILE = 48;

    private BlockTerrainProbe() {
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
                    () -> false, "surface=blockterrain");
            SurfaceTile s = tile.surface();
            if (s == null) throw new IllegalStateException("SurfaceTile=null");
            int n = Math.min(size, TILE - 2);
            int wx0 = s.originX() + (TILE - n) / 2;
            int wz0 = s.originZ() + (TILE - n) / 2;
            BlockTerrainSceneFactory.Result result = BlockTerrainSceneFactory.build(
                    s, wx0, wz0, n, ctx::snowLineE, TreeLayouts.defaultLayout());

            File out = ProbePaths.outputDir("build/blockterrain");
            SoftRenderer.Camera cam = BlockTerrainSceneFactory.camera(
                    result, px, 35.0, 30.0, 1.0);
            SoftRenderer.Result r = SoftRenderer.render(result.scene(), cam);
            ImageIO.write(r.image(), "png", new File(out, "block_terrain.png"));
            SoftRenderer.Result ortho = SoftRenderer.render(result.scene(), cam.withOrtho(true));
            ImageIO.write(ortho.image(), "png", new File(out, "block_terrain_ortho.png"));

            int[] b = bounds(result);
            int cutX = (b[0] + b[3]) / 2;
            SoftRenderer.ClipBox clip = SoftRenderer.ClipBox.fromTo(
                    b[0], b[1], b[2], cutX, b[4], b[5]);
            SoftRenderer.Result cut = SoftRenderer.render(result.scene(), cam, clip);
            ImageIO.write(cut.image(), "png", new File(out, "block_terrain_cut.png"));

            SoftRenderer.Hit hit = SoftRenderer.pick(result.scene(), cam, px / 2.0, px / 2.0);
            String pick = hit == null ? "MISS"
                    : String.format(Locale.ROOT, "(%d,%d,%d) %s",
                    hit.x(), hit.y(), hit.z(),
                    result.scene().tagAt(hit.x(), hit.y(), hit.z()));
            int water = 0;
            for (long k : result.scene().blocks().keySet()) {
                String tag = result.scene().tagAt(
                        VoxelScene.keyX(k), VoxelScene.keyY(k), VoxelScene.keyZ(k));
                if ("水面".equals(tag) || "水体".equals(tag)) water++;
            }

            String summary = String.format(Locale.ROOT,
                    "window=(%d,%d) size=%d cellBlocks=%.2f blocks=%d topColumns=%d trees=%d "
                            + "waterBlocks=%d minY=%d maxY=%d faces=%d orthoFaces=%d cutFaces=%d build=%dms pickCenter=%s%n",
                    wx0, wz0, n, s.cellBlocks(), result.scene().size(), result.topBlocks(),
                    result.trees().size(), water, result.minGround(), result.maxGround(),
                    r.faces(), ortho.faces(), cut.faces(), result.buildMs(), pick);
            Files.writeString(out.toPath().resolve("summary.txt"), summary);
            System.out.print(summary);
            if (hit == null) throw new IllegalStateException("pickCenter=MISS");
            if (cut.faces() >= r.faces()) throw new IllegalStateException("剖切未减少面数");
            System.out.println("BLOCK TERRAIN PASS");
        }
    }

    private static int[] bounds(BlockTerrainSceneFactory.Result r) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long k : r.scene().blocks().keySet()) {
            int x = VoxelScene.keyX(k), y = VoxelScene.keyY(k), z = VoxelScene.keyZ(k);
            minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
        }
        return new int[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        double strength = 1.0;
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "blockterrain-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(),
                (float) strength, true, "probe:blockterrain", profile);
        return new ProcessContext(def);
    }
}
