package com.geogenesis.worldgen.surface.visual;

import java.util.List;

/**
 * 一棵树的完整布局（R004 §3.7 契约）：预览、探针与 MC feature 共用。
 *
 * @param anchorWx 锚点 wu x（树的生态判定位置；整数 wu 格）
 * @param anchorWz 锚点 wu z
 * @param anchorBlockX 锚点实际方块 x（wu 格内按 seed 确定性偏移，落地不再钉在 2×2 网格上）
 * @param anchorBlockZ 锚点实际方块 z
 * @param baseY    基部地面 block y（原木从 baseY+1 起）
 */
public record TreePlacement(int anchorWx, int anchorWz, int anchorBlockX, int anchorBlockZ,
                            TreeSpecies species, TreeForm form,
                            TreeStage stage, int baseY, List<TreeBlock> blocks, TreeStats stats) {

    /** 包围盒与给定方块范围是否相交（跨 chunk 落块裁剪用）。 */
    public boolean intersectsBlocks(int minX, int minZ, int maxX, int maxZ) {
        int bMinX = Integer.MAX_VALUE, bMinZ = Integer.MAX_VALUE;
        int bMaxX = Integer.MIN_VALUE, bMaxZ = Integer.MIN_VALUE;
        for (TreeBlock b : blocks) {
            bMinX = Math.min(bMinX, b.x());
            bMinZ = Math.min(bMinZ, b.z());
            bMaxX = Math.max(bMaxX, b.x());
            bMaxZ = Math.max(bMaxZ, b.z());
        }
        return bMaxX >= minX && bMinX <= maxX && bMaxZ >= minZ && bMinZ <= maxZ;
    }
}
