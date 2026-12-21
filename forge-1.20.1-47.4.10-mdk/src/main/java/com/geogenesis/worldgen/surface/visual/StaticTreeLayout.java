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
        int bx = (int) Math.floor(ground.x() * ground.cellBlocks());
        int bz = (int) Math.floor(ground.z() * ground.cellBlocks());
        int by = (int) Math.floor(ground.groundY());
        TreeGrammar.Tree tree = TreeGrammar.generate(ground.x(), ground.z(), bx, by, bz,
                species, stage, seed);
        return placements(ground, species, stage, by, tree.blocks(),
                tree.height(), tree.canopyRadius());
    }

    /** 与 {@link GrowthTreeLayout} 共用的收尾：distance 计算 + 统计 + placement。 */
    static TreePlacement placements(SurfaceVisualInput ground, TreeSpecies species, TreeStage stage,
                                    int baseY, List<TreeBlock> raw, int height, double canopyRadius) {
        return placements(ground, species, TreeForm.of(species), stage, baseY, raw, height, canopyRadius);
    }

    static TreePlacement placements(SurfaceVisualInput ground, TreeSpecies species, TreeForm form,
                                    TreeStage stage, int baseY, List<TreeBlock> raw,
                                    int height, double canopyRadius) {
        List<TreeBlock> blocks = LeafDistances.assign(raw);
        int logs = 0;
        int leaves = 0;
        for (TreeBlock b : blocks) {
            if (b.isTrunk()) logs++;
            else leaves++;
        }
        return new TreePlacement(ground.x(), ground.z(), species, form, stage, baseY, blocks,
                new TreeStats(height, canopyRadius, logs, leaves));
    }
}
