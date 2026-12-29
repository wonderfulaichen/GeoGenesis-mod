package com.geogenesis.client.preview.tree3d;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;
import com.geogenesis.worldgen.surface.visual.TreeLayouts;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;

/**
 * 3D 树预览的场景工厂：单树（合成地表）+ 地面平板 + 包围盒。
 *
 * <p>只做「预览装配」，不生成第二套树逻辑：树布局一律走
 * {@link com.geogenesis.worldgen.surface.visual.TreeLayouts#defaultLayout()}（生产/预览共用；默认生长式，static 仅 A/B 回退）。</p>
 */
public final class TreeSceneFactory {

    /** 预览用合成地面高度（block）。 */
    public static final double BASE_Y = 64.0;
    public static final int GROUND_RGB = 0x6FA84E;
    private static final int SHADOW_RGB = 0x45573A;

    private TreeSceneFactory() {
    }

    /** 合成温带湿润地表：树形态只由 species/seed 决定。 */
    public static SurfaceVisualInput syntheticGround() {
        return new SurfaceVisualInput(
                0, 0, 1.0, 0.10, BASE_Y, 0.0, 0.0, 0.0,
                1.0, 0.35, 0.30, 0.15, 0.20, 2, 0,
                0.20, 0.20, 0.60, 0.80, 0.0,
                SurfaceTile.WATER_NONE, false, false, false, false, false, 0.0, 0);
    }

    /** 单树布局（生产同一契约；默认生长式，`-Dgeogenesis.treeLayout=static` 回退骨架）。 */
    public static TreePlacement singleTree(TreeSpecies species, long seed) {
        return TreeLayouts.defaultLayout().layout(syntheticGround(), species, seed);
    }

    /** 显式生长阶段（单树检查器调试用）。 */
    public static TreePlacement singleTree(TreeSpecies species, long seed, TreeStage stage) {
        return TreeLayouts.defaultLayout().layout(syntheticGround(), species, seed, stage);
    }

    /** 体素场景：树 + 地面平板 + 地面投影阴影（先铺地，再阴影，最后叠树）。 */
    public static VoxelScene scene(TreePlacement tree) {
        return scene(tree, true);
    }

    /** 无标签模式供面板缩略图使用：不分配拾取标签字符串。 */
    public static VoxelScene scene(TreePlacement tree, boolean withTags) {
        int radius = (int) Math.ceil(tree.stats().canopyRadius()) + 2;
        VoxelScene scene = new VoxelScene();
        scene.groundPlane(tree.baseY(), -radius, -radius, radius, radius, GROUND_RGB, withTags);
        shadow(scene, tree, withTags);
        scene.merge(VoxelScene.from(tree, withTags));
        return scene;
    }

    /** 地面投影阴影（TinyEngine shadow map 的软渲染简化版）：沿固定光向投影到地面层。 */
    private static void shadow(VoxelScene scene, TreePlacement tree, boolean withTags) {
        double dx = 0.25;
        double dz = 0.25;
        for (com.geogenesis.worldgen.surface.visual.TreeBlock b : tree.blocks()) {
            int h = b.y() - tree.baseY();
            if (h <= 0) continue;
            int sx = (int) Math.round(b.x() + dx * h);
            int sz = (int) Math.round(b.z() + dz * h);
            scene.add(sx, tree.baseY(), sz, SHADOW_RGB);
            if (withTags) scene.setTag(sx, tree.baseY(), sz, "阴影");
        }
    }

    /** 包围盒 {minX, minY, minZ, maxX, maxY, maxZ}（不含地面）。 */
    public static int[] bounds(TreePlacement tree) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (com.geogenesis.worldgen.surface.visual.TreeBlock b : tree.blocks()) {
            minX = Math.min(minX, b.x()); maxX = Math.max(maxX, b.x());
            minY = Math.min(minY, b.y()); maxY = Math.max(maxY, b.y());
            minZ = Math.min(minZ, b.z()); maxZ = Math.max(maxZ, b.z());
        }
        return new int[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    /** 自动取景的相机距离（按包围盒最大边长）。 */
    public static double autoDistance(int[] b) {
        double extent = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2])) + 2;
        return Math.max(14.0, extent * 1.6);
    }
}
