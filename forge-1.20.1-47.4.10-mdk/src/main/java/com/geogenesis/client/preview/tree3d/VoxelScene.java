package com.geogenesis.client.preview.tree3d;

import com.geogenesis.worldgen.surface.visual.TreeBlock;
import com.geogenesis.worldgen.surface.visual.TreePlacement;

import java.util.HashMap;
import java.util.Map;

/**
 * 3D 预览的体素场景（纯 Java，无 MC 依赖）：方块坐标 → 调试 RGB + 可选标签。
 *
 * <p>单树场景由 {@link TreePlacement} 构建（原木/树根用树种 logRgb，树叶用 leavesRgb）；
 * 小片林叠加地形。{@code tags} 只用于拾取时显示所属树（树种/阶段/干叶）或地表分类，
 * 不参与渲染。渲染见 {@link SoftRenderer}。</p>
 */
public final class VoxelScene {

    public record Pos(int x, int y, int z) {
    }

    private final Map<Pos, Integer> blocks = new HashMap<>();
    private final Map<Pos, String> tags = new HashMap<>();

    public void add(int x, int y, int z, int rgb) {
        blocks.put(new Pos(x, y, z), rgb);
    }

    public boolean solid(int x, int y, int z) {
        return blocks.containsKey(new Pos(x, y, z));
    }

    public Map<Pos, Integer> blocks() {
        return blocks;
    }

    public int size() {
        return blocks.size();
    }

    /** 给方块打标签（拾取显示用；不参与渲染）。 */
    public void setTag(int x, int y, int z, String tag) {
        tags.put(new Pos(x, y, z), tag);
    }

    /** 方块标签；无标签返回 null。 */
    public String tagAt(int x, int y, int z) {
        return tags.get(new Pos(x, y, z));
    }

    /** 合并另一场景（树群叠加到地形上；标签一并合并，后者覆盖）。 */
    public void merge(VoxelScene other) {
        blocks.putAll(other.blocks);
        tags.putAll(other.tags);
    }

    /** 竖直柱：从 yMin 到 yMax（含端点）。 */
    public void addColumn(int x, int yMin, int yMax, int z, int rgb) {
        for (int y = yMin; y <= yMax; y++) {
            add(x, y, z, rgb);
        }
    }

    /** 竖直柱 + 整列标签（地表拾取用）。 */
    public void addColumn(int x, int yMin, int yMax, int z, int rgb, String tag) {
        Pos p;
        for (int y = yMin; y <= yMax; y++) {
            add(x, y, z, rgb);
            setTag(x, y, z, tag);
        }
    }

    /** 从一棵树的布局构建场景（方块标签 = 树种/阶段/干叶）。 */
    public static VoxelScene from(TreePlacement tree) {
        VoxelScene scene = new VoxelScene();
        int logRgb = tree.species().logRgb;
        int leavesRgb = tree.species().leavesRgb;
        for (TreeBlock b : tree.blocks()) {
            scene.add(b.x(), b.y(), b.z(), b.isTrunk() ? logRgb : leavesRgb);
            scene.setTag(b.x(), b.y(), b.z(),
                    tree.species() + "/" + tree.stage() + (b.isTrunk() ? "/原木" : "/树叶"));
        }
        return scene;
    }

    /** 单层地面平板（y 为地面方块高度，树从 y+1 起）。 */
    public void groundPlane(int y, int minX, int minZ, int maxX, int maxZ, int rgb) {
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                add(x, y, z, rgb);
                setTag(x, y, z, "地面");
            }
        }
    }
}
