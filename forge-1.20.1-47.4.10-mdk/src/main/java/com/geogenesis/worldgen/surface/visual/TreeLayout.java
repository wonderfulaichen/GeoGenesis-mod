package com.geogenesis.worldgen.surface.visual;

/**
 * 树布局唯一实现接口（R004 §3.7）：预览、V1 探针与 MC feature 共用。
 *
 * <p>阶段 A 用 {@link StaticTreeLayout}（静态骨架）；阶段 B 用生长式实现替换，
 * 上层（探针/feature/3D 渲染）不感知差异。</p>
 */
public interface TreeLayout {

    /** 生态选种：只按 {@link SurfaceVisualInput} 的气候/水/海拔。 */
    TreeSpecies select(SurfaceVisualInput ground);

    /** 该格成林概率（0..1，格 = {@code cellBlocks} 方块）。 */
    double density(SurfaceVisualInput ground);

    /** 自动选生长阶段（与扫描器/feature 同一 seed）。 */
    default TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed) {
        return layout(ground, species, seed, TreeStages.select(ground, seed));
    }

    /** 确定性布局：同一 {@code seed} 必须逐块相同；{@code stage} 可显式指定（预览调试）。 */
    TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed,
                         TreeStage stage);
}
