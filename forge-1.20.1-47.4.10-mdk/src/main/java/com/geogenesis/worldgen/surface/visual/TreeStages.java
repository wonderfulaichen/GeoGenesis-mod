package com.geogenesis.worldgen.surface.visual;

/**
 * 生长阶段选择：确定性、无邻域迭代。
 *
 * <p>干旱/陡坡/接近树线处幼树比例更高；林内以成树为主；少量老树（更高、冠稀疏、枯枝）。
 * 与树锚点共用同一个坐标 seed，保证预览与 MC feature 逐棵一致。</p>
 */
public final class TreeStages {

    private TreeStages() {
    }

    public static TreeStage select(SurfaceVisualInput in, long seed) {
        double r = VisualNoise.hash01(seed ^ 0x5A5A5A5AL);
        double youngBias = 0.22
                + 0.18 * (1.0 - SurfaceBlockClassifier.smoothstep(-0.4, 0.3, in.humidity()))
                + 0.20 * SurfaceBlockClassifier.smoothstep(0.35, 0.75, in.slope())
                + 0.25 * SurfaceBlockClassifier.smoothstep(
                        TreeSpecies.treeLineE(in) - 0.18, TreeSpecies.treeLineE(in), in.groundE());
        youngBias = Math.max(0.05, Math.min(0.75, youngBias));
        if (r < 0.05) return TreeStage.SAPLING;
        if (r < 0.05 + youngBias) return TreeStage.YOUNG;
        if (r < 0.93) return TreeStage.MATURE;
        return TreeStage.OLD;
    }
}
