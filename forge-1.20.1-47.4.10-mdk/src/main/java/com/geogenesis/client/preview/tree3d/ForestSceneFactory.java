package com.geogenesis.client.preview.tree3d;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.BlockPalette;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualAdapter;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;
import com.geogenesis.worldgen.surface.visual.TreeLayout;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreePlacementScanner;

import java.util.List;
import java.util.function.DoubleBinaryOperator;

/**
 * 小片林场景装配（纯 Java）：从生产 {@link SurfaceTile} 取局部窗口 → 地形柱体 + 树群。
 *
 * <p>Forest3D 探针与 `runPreview` 小片林视图共用，避免两套装配逻辑。
 * 树放置走生产同一 {@link TreePlacementScanner} + {@link TreeLayout}。</p>
 */
public final class ForestSceneFactory {

    public record Result(VoxelScene scene, List<TreePlacement> trees,
                         int minGround, int maxGround, int cells,
                         double centerX, double centerZ) {
    }

    private static final int WATER_RGB = 0x3E6F8F;

    private ForestSceneFactory() {
    }

    /**
     * @param s          生产共享状态
     * @param wx0/wz0    窗口原点（wu）
     * @param n          窗口格数
     * @param snowLineE  (temperature, humidity) → snowLine e（运行层提供）
     */
    public static Result build(SurfaceTile s, int wx0, int wz0, int n,
                               DoubleBinaryOperator snowLineE, TreeLayout layout) {
        double cellBlocks = s.cellBlocks();
        SurfaceVisualInput[] inputs = new SurfaceVisualInput[n * n];
        boolean[] water = new boolean[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int wx = wx0 + i, wz = wz0 + j;
                SurfaceVisualInput in = SurfaceVisualAdapter.sample(s, wx, wz,
                        snowLineE.applyAsDouble(s.temperature(wx, wz), s.humidity(wx, wz)));
                inputs[j * n + i] = in;
                water[j * n + i] = in.underwater();
            }
        }
        fixNearWater(inputs, water, n);

        VoxelScene scene = new VoxelScene();
        int minGround = Integer.MAX_VALUE;
        int maxGround = Integer.MIN_VALUE;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                SurfaceVisualInput in = inputs[j * n + i];
                int bx = (int) Math.floor(in.x() * cellBlocks);
                int bz = (int) Math.floor(in.z() * cellBlocks);
                int gy = (int) Math.floor(in.groundY());
                minGround = Math.min(minGround, gy);
                maxGround = Math.max(maxGround, gy);
                var dec = SurfaceBlockClassifier.classify(in);
                String block = dec.blockId();
                scene.addColumn(bx, Math.min(gy, minGround - 2), gy, bz,
                        BlockPalette.rgb(block), "地表 " + dec.surfaceClass() + " / " + block);
                if (in.underwater()) {
                    int wy = (int) Math.floor(s.waterSurfaceY(in.x(), in.z()));
                    int topWater = Math.max(gy + 1, wy);
                    scene.add(bx, topWater, bz, WATER_RGB);
                    scene.setTag(bx, topWater, bz, "水面");
                }
            }
        }
        List<TreePlacement> trees = TreePlacementScanner.scan(wx0, wz0, n, n,
                cellBlocks, 0, (wx, wz) -> {
                    int i = wx - wx0, j = wz - wz0;
                    if (i < 0 || j < 0 || i >= n || j >= n) return null;
                    return inputs[j * n + i];
                }, layout);
        for (TreePlacement t : trees) scene.merge(VoxelScene.from(t));
        return new Result(scene, trees, minGround, maxGround, n,
                (wx0 + n / 2.0) * cellBlocks, (wz0 + n / 2.0) * cellBlocks);
    }

    /** 相机：以窗口中心为 target；zoom 是滚轮缩放倍率。 */
    public static SoftRenderer.Camera camera(Result r, double cellBlocks, int px,
                                             double yaw, double pitch, double zoom) {
        return new SoftRenderer.Camera(r.centerX(), (r.minGround() + r.maxGround()) / 2.0 + 6.0,
                r.centerZ(), r.cells() * cellBlocks * 1.7 * zoom, yaw, pitch,
                px, px, 50.0, false, 1.0);
    }

    private static void fixNearWater(SurfaceVisualInput[] inputs, boolean[] water, int n) {
        SurfaceVisualInput[] fixed = inputs.clone();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                boolean near = false;
                for (int dz = -1; dz <= 1 && !near; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        int ni = i + dx, nj = j + dz;
                        if (ni < 0 || nj < 0 || ni >= n || nj >= n) continue;
                        if (water[nj * n + ni]) { near = true; break; }
                    }
                }
                fixed[j * n + i] = inputs[j * n + i].withNearWater(near);
            }
        }
        System.arraycopy(fixed, 0, inputs, 0, inputs.length);
    }
}
