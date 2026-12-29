package com.geogenesis.worldgen.surface.visual;

import java.util.List;

/**
 * 阶段 A 静态骨架布局：{@link TreeGrammar} 生成原木/树叶，再由 {@link LeafDistances}
 * 统一标 {@code leafDistance}（1..7）。A/B 对照用；默认实现见 {@link GrowthTreeLayout}。
 */
public final class StaticTreeLayout implements TreeLayout {

    @Override
    public TreeSpecies select(SurfaceVisualInput ground) {
        return TreeSpecies.select(ground, TreeSpecies.treeLineE(ground));
    }

    @Override
    public double density(SurfaceVisualInput ground) {
        TreeSpecies species = select(ground);
        double base = TreeSpecies.density(ground, TreeSpecies.treeLineE(ground));
        // 大树占更大面积：按冠幅降密度，避免成熟林树冠全部重叠。
        return base * Math.min(1.0, 3.0 / species.canopyRadius);
    }

    @Override
    public TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed,
                                TreeStage stage) {
        int[] anchor = blockAnchor(ground, seed);
        int bx = anchor[0];
        int bz = anchor[1];
        int by = (int) Math.floor(ground.groundY());
        TreeGrammar.Tree tree = TreeGrammar.generate(ground.x(), ground.z(), bx, by, bz,
                species, stage, seed);
        return placements(ground, species, stage, by, tree.blocks(),
                tree.height(), tree.canopyRadius(), bx, bz);
    }

    /**
     * wu 格内确定性取块级锚点：一 wu 格（{@code cellBlocks} 个方块）内按 seed 选一个方块列。
     * 同一 wu 格 + 同 seed ⇒ 跨 chunk 一致；避免所有树都钉在 wu 格左上角（2×2 网格）。
     */
    static int[] blockAnchor(SurfaceVisualInput ground, long seed) {
        double cb = ground.cellBlocks() > 0 ? ground.cellBlocks() : 1.0;
        int x0 = (int) Math.floor(ground.x() * cb);
        int z0 = (int) Math.floor(ground.z() * cb);
        int sx = Math.max(1, (int) Math.floor((ground.x() + 1) * cb) - x0);
        int sz = Math.max(1, (int) Math.floor((ground.z() + 1) * cb) - z0);
        java.util.Random r = new java.util.Random(seed ^ 0xD1B54A32D192ED03L);
        return new int[]{x0 + r.nextInt(sx), z0 + r.nextInt(sz)};
    }

    /** 与 {@link #GrowthTreeLayout} 共用的收尾：distance 计算 + 统计 + placement。 */
    static TreePlacement placements(SurfaceVisualInput ground, TreeSpecies species, TreeStage stage,
                                    int baseY, List<TreeBlock> raw, int height, double canopyRadius,
                                    int anchorBlockX, int anchorBlockZ) {
        return placements(ground, species, TreeForm.of(species), stage, baseY, raw, height,
                canopyRadius, anchorBlockX, anchorBlockZ);
    }

    static TreePlacement placements(SurfaceVisualInput ground, TreeSpecies species, TreeForm form,
                                    TreeStage stage, int baseY, List<TreeBlock> raw,
                                    int height, double canopyRadius,
                                    int anchorBlockX, int anchorBlockZ) {
        List<TreeBlock> blocks = LeafDistances.assign(raw);
        int logs = 0;
        int leaves = 0;
        for (TreeBlock b : blocks) {
            if (b.isTrunk()) logs++;
            else leaves++;
        }
        return new TreePlacement(ground.x(), ground.z(), anchorBlockX, anchorBlockZ,
                species, form, stage, baseY, blocks,
                new TreeStats(height, canopyRadius, logs, leaves));
    }
}
