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
 * 方块级地形场景装配（纯 Java）：生产 {@link SurfaceTile} 局部窗口 → 逐方块地形柱体 + 水面 + 树。
 *
 * <p>与 {@link ForestSceneFactory} 的区别：小片林一格只放一根“格柱”，这里按
 * {@code cellBlocks × cellBlocks} 拆成真正的 1 方块柱；柱顶高度用相邻格 {@code groundY}
 * 双线性插值，坡面因此呈 MC 式阶梯而不是平板。地下按“表土 2 层 + 岩性”分层并按深度压暗，
 * 剖切后能看出地层；水面按实际深度填到 {@code waterSurfaceY}。</p>
 *
 * <p>数据与分类、树放置全部沿用生产同一 {@link SurfaceVisualAdapter} /
 * {@link SurfaceBlockClassifier} / {@link TreePlacementScanner}；本类只做运行层装配，
 * 不含 MC 依赖，也不改任何生产数据。</p>
 */
public final class BlockTerrainSceneFactory {

    public record Result(VoxelScene scene, List<TreePlacement> trees,
                         int minGround, int maxGround, int cells, double cellBlocks,
                         int topBlocks,
                         double centerX, double centerZ, long buildMs) {
    }

    private static final int WATER_RGB = 0x2F5F7A;
    private static final int WATER_TOP_RGB = 0x4E7E9A;

    private BlockTerrainSceneFactory() {
    }

    /**
     * @param s          生产共享状态
     * @param wx0/wz0    窗口原点（wu 格）
     * @param n          窗口格数（方块列数 = n × cellBlocks）
     * @param snowLineE  (temperature, humidity) → snowLine e（运行层提供）
     */
    public static Result build(SurfaceTile s, int wx0, int wz0, int n,
                               DoubleBinaryOperator snowLineE, TreeLayout layout) {
        long t0 = System.nanoTime();
        double cellBlocks = s.cellBlocks();
        int cb = Math.max(1, (int) Math.round(cellBlocks));

        // 采样 n+1 格（多一圈边），供柱顶高度双线性插值；窗口在 tile 内留有余量。
        int m = n + 1;
        SurfaceVisualInput[] inputs = new SurfaceVisualInput[m * m];
        SurfaceBlockClassifier.Decision[] decisions = new SurfaceBlockClassifier.Decision[m * m];
        int[] blockColors = new int[m * m];
        int[] rockColors = new int[m * m];
        double[] ground = new double[m * m];
        int minGround = Integer.MAX_VALUE;
        int maxGround = Integer.MIN_VALUE;
        for (int j = 0; j < m; j++) {
            for (int i = 0; i < m; i++) {
                int wx = wx0 + i, wz = wz0 + j;
                double snow = snowLineE.applyAsDouble(s.temperature(wx, wz), s.humidity(wx, wz));
                SurfaceVisualInput in = SurfaceVisualAdapter.sample(s, wx, wz, snow);
                int k = j * m + i;
                inputs[k] = in;
                decisions[k] = SurfaceBlockClassifier.classify(in);
                blockColors[k] = BlockPalette.rgb(decisions[k].blockId());
                rockColors[k] = BlockPalette.rgb(SurfaceBlockClassifier.rockBlock(in));
                ground[k] = in.groundY();
                int gy = (int) Math.floor(ground[k]);
                minGround = Math.min(minGround, gy);
                maxGround = Math.max(maxGround, gy);
            }
        }
        fixNearWater(inputs, m);

        VoxelScene scene = new VoxelScene();
        int bottom = minGround - 1;
        int span = Math.max(1, maxGround - minGround);
        int cols = n * cb;
        int topBlocks = 0;
        for (int j = 0; j < cols; j++) {
            int cj = j / cb;
            int v = j % cb;
            double fv = (v + 0.5) / cb;
            for (int i = 0; i < cols; i++) {
                int ci = i / cb;
                int u = i % cb;
                double fu = (u + 0.5) / cb;
                int k = cj * m + ci;
                double h = lerp(lerp(ground[k], ground[k + 1], fu),
                        lerp(ground[k + m], ground[k + m + 1], fu), fv);
                int topY = (int) Math.floor(h);
                int bx = (int) Math.floor((wx0 + ci + (u + 0.5) / cb) * cellBlocks);
                int bz = (int) Math.floor((wz0 + cj + (v + 0.5) / cb) * cellBlocks);

                SurfaceVisualInput in = inputs[k];
                SurfaceBlockClassifier.Decision dec = decisions[k];
                int topColor = blockColors[k];
                int rockColor = rockColors[k];
                String surfaceTag = "地表 " + dec.surfaceClass() + " / " + dec.blockId();

                scene.add(bx, topY, bz, topColor);
                scene.setTag(bx, topY, bz, surfaceTag);
                topBlocks++;

                int subTop = subsoilColor(dec, topColor);
                for (int y = topY - 1; y >= bottom; y--) {
                    int depth = topY - y;
                    int rgb = depth <= 2 ? subTop
                            : darken(rockColor, depth, span, y, in.rockLayer());
                    scene.add(bx, y, bz, rgb);
                    scene.setTag(bx, y, bz, depth <= 2
                            ? "表土 " + dec.surfaceClass() : "地下 " + depth + " / 岩性");
                }

                if (in.underwater()) {
                    int wy = (int) Math.floor(s.waterSurfaceY(wx0 + ci, wz0 + cj));
                    // 浅水（不足 1 格）也补一格水面，保证河/湖在预览里可见。
                    int topWater = Math.max(topY + 1, wy);
                    for (int y = topY + 1; y <= topWater; y++) {
                        scene.add(bx, y, bz, y == topWater ? WATER_TOP_RGB : WATER_RGB);
                        scene.setTag(bx, y, bz, y == topWater ? "水面" : "水体");
                    }
                }
            }
        }

        List<TreePlacement> trees = TreePlacementScanner.scan(wx0, wz0, n, n,
                cellBlocks, 0, (wx, wz) -> {
                    int i = wx - wx0, j = wz - wz0;
                    if (i < 0 || j < 0 || i >= m || j >= m) return null;
                    return inputs[j * m + i];
                }, layout);
        for (TreePlacement t : trees) scene.merge(VoxelScene.from(t));

        long ms = (System.nanoTime() - t0) / 1_000_000;
        return new Result(scene, trees, minGround, maxGround, n, cellBlocks,
                topBlocks,
                (wx0 + n / 2.0) * cellBlocks, (wz0 + n / 2.0) * cellBlocks, ms);
    }

    /** 相机：以窗口中心为 target；zoom 是滚轮缩放倍率。 */
    public static SoftRenderer.Camera camera(Result r, int px,
                                             double yaw, double pitch, double zoom) {
        double cy = (r.minGround() + r.maxGround()) / 2.0 + 4.0;
        return new SoftRenderer.Camera(r.centerX(), cy, r.centerZ(),
                r.cells() * r.cellBlocks() * 1.7 * zoom, yaw, pitch,
                px, px, 45.0, false, 1.0);
    }

    /** 表土两层：土壤/冲积/风成各按自身材料，露岩/岩屑直接用岩色。 */
    private static int subsoilColor(SurfaceBlockClassifier.Decision dec, int topColor) {
        return switch (dec.surfaceClass()) {
            case CLIFF, SCREE -> topColor;
            case SOIL -> BlockPalette.rgb("dirt");
            case ALLUVIUM -> BlockPalette.rgb("sand");
            case DRY -> BlockPalette.rgb("coarse_dirt");
            case SNOW -> BlockPalette.rgb("dirt");
            case WATER_BED -> BlockPalette.rgb("gravel");
        };
    }

    /** 越深越暗 + 每 4 格一条明暗带（剖切面能读出水平层理，不额外造材质）。 */
    private static int darken(int rgb, int depth, int span, int y, int rockLayer) {
        double t = Math.min(1.0, depth / (double) Math.max(4, span * 2));
        double k = 0.55 + 0.45 * (1.0 - t);
        k *= (Math.floorDiv(y + rockLayer * 2, 4) & 1) == 0 ? 1.07 : 0.93;
        int r = clamp255(((rgb >> 16) & 0xFF) * k);
        int g = clamp255(((rgb >> 8) & 0xFF) * k);
        int b = clamp255((rgb & 0xFF) * k);
        return (r << 16) | (g << 8) | b;
    }

    private static int clamp255(double v) {
        return Math.max(0, Math.min(255, (int) Math.round(v)));
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static void fixNearWater(SurfaceVisualInput[] inputs, int m) {
        SurfaceVisualInput[] fixed = inputs.clone();
        for (int j = 0; j < m; j++) {
            for (int i = 0; i < m; i++) {
                boolean near = false;
                for (int dz = -1; dz <= 1 && !near; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        int ni = i + dx, nj = j + dz;
                        if (ni < 0 || nj < 0 || ni >= m || nj >= m) continue;
                        if (inputs[nj * m + ni].underwater()) { near = true; break; }
                    }
                }
                fixed[j * m + i] = inputs[j * m + i].withNearWater(near);
            }
        }
        System.arraycopy(fixed, 0, inputs, 0, inputs.length);
    }
}
