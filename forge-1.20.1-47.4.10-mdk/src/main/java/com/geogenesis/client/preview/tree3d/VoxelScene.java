package com.geogenesis.client.preview.tree3d;

import com.geogenesis.worldgen.surface.visual.TreeBlock;
import com.geogenesis.worldgen.surface.visual.TreePlacement;

import java.util.HashMap;
import java.util.Map;

/**
 * 3D 预览的体素场景（纯 Java，无 MC 依赖）：方块坐标 → 调试 RGB + 可选标签。
 *
 * <p>块坐标用 64-bit 紧凑 key 存储，避免渲染/拾取热路径上反复创建 Pos 对象；
 * 21 bit/轴（约 ±100 万）足够树木与局部地形窗口。</p>
 */
public final class VoxelScene {

    public record Pos(int x, int y, int z) {
    }

    private final Map<Long, Integer> blocks = new HashMap<>();
    private final Map<Long, String> tags = new HashMap<>();

    /** 坐标打包：x[63..42] y[41..21] z[20..0]（二补码低 21 位）。 */
    public static long key(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42)
                | ((long) (y & 0x1FFFFF) << 21)
                | (z & 0x1FFFFFL);
    }

    public static int keyX(long key) {
        return (int) (key << 1 >> 43);
    }

    public static int keyY(long key) {
        return (int) (key << 22 >> 43);
    }

    public static int keyZ(long key) {
        return (int) (key << 43 >> 43);
    }

    public void add(int x, int y, int z, int rgb) {
        blocks.put(key(x, y, z), rgb);
    }

    public boolean solid(int x, int y, int z) {
        return blocks.containsKey(key(x, y, z));
    }

    /** 渲染器直读：long key -> RGB。 */
    public Map<Long, Integer> blocks() {
        return blocks;
    }

    public int size() {
        return blocks.size();
    }

    /** 给方块打标签（拾取显示用；不参与渲染）。 */
    public void setTag(int x, int y, int z, String tag) {
        tags.put(key(x, y, z), tag);
    }

    /** 方块标签；无标签返回 null。 */
    public String tagAt(int x, int y, int z) {
        return tags.get(key(x, y, z));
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
        for (int y = yMin; y <= yMax; y++) {
            add(x, y, z, rgb);
            setTag(x, y, z, tag);
        }
    }

    /** 从一棵树的布局构建场景（方块标签 = 树种/阶段/干叶）。 */
    public static VoxelScene from(TreePlacement tree) {
        return from(tree, true);
    }

    /** 可选择不写标签：纯缩略图渲染只需颜色，省去字符串与标签表开销。 */
    public static VoxelScene from(TreePlacement tree, boolean withTags) {
        VoxelScene scene = new VoxelScene();
        int logRgb = tree.species().logRgb;
        int leavesRgb = tree.species().leavesRgb;
        String tagBase = withTags ? tree.species() + "/" + tree.stage() : null;
        for (TreeBlock b : tree.blocks()) {
            int rgb = b.isTrunk() ? logRgb : leavesRgb;
            long k = key(b.x(), b.y(), b.z());
            scene.blocks.put(k, rgb);
            if (withTags) {
                scene.tags.put(k, tagBase + (b.isTrunk() ? "/原木" : "/树叶"));
            }
        }
        return scene;
    }

    /** 单层地面平板（y 为地面方块高度，树从 y+1 起）。 */
    public void groundPlane(int y, int minX, int minZ, int maxX, int maxZ, int rgb) {
        groundPlane(y, minX, minZ, maxX, maxZ, rgb, true);
    }

    public void groundPlane(int y, int minX, int minZ, int maxX, int maxZ, int rgb, boolean withTags) {
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                long k = key(x, y, z);
                blocks.put(k, rgb);
                if (withTags) tags.put(k, "地面");
            }
        }
    }
}
