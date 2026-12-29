package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceTile;

/**
 * 树布局唯一实现接口（R004 §3.7）：预览、V1 探针与 MC feature 共用。
 *
 * <p>阶段 A 用 {@link StaticTreeLayout}（静态骨架）；阶段 B 用生长式实现替换，
 * 上层（探针/feature/3D 渲染）不感知差异。</p>
 */
public interface TreeLayout {

    /** 生态选种：只按 {@link SurfaceVisualInput} 的气候/水/海拔（旧 API）。 */
    TreeSpecies select(SurfaceVisualInput ground);

    /**
     * 按群系身份 + 气候解析树态（R007 §2.5）：默认回退到 {@link #select} 的树种形态；
     * {@link GrowthTreeLayout} 覆写为 {@link BiomeFormResolver}（精确群系 &gt; 标签 &gt; 气候）。
     */
    default TreeForm selectForm(SurfaceVisualInput ground, String biomeId,
                                java.util.Set<String> biomeTags) {
        return TreeForm.of(select(ground));
    }

    /** 该格成林概率（0..1，格 = {@code cellBlocks} 方块）。 */
    double density(SurfaceVisualInput ground);

    /**
     * 按树态给出的成林概率：支持浅水扎根的形态允许落在浅水中（MC 落块时再按真实水柱复核深度）。
     * 默认实现供所有布局共用，不改动各实现 {@link #density(SurfaceVisualInput)} 的干地口径。
     */
    default double density(SurfaceVisualInput ground, TreeForm form) {
        // 允许浅水扎根的树种只长在湖/湿地/海岸浅水，不种进河流水道
        if (ground.underwater()
                && (ground.channel() || ground.waterKind() == SurfaceTile.WATER_RIVER)) {
            return 0.0;
        }
        double maxW = form.maxShallowWaterDepth();
        if (ground.land()) {
            double d = density(ground);
            return maxW > 0.0 && ground.nearWater() ? d * 1.5 : d;
        }
        if (!(maxW > 0.0)) return 0.0;
        if (ground.slope() > TreeTuning.slopeLimit() || ground.aboveSnowLine()) return 0.0;
        double wet = SurfaceBlockClassifier.smoothstep(-0.2, 0.45, ground.humidity());
        double depthFactor = 1.0 - SurfaceBlockClassifier.smoothstep(0.2, maxW, Math.max(0.0, ground.waterDepth()));
        double base = 0.055 * (0.45 + 0.55 * wet) * depthFactor;
        return base * Math.min(1.0, 3.5 / Math.max(1.0, form.canopyRadius()));
    }

    /** 自动选生长阶段（与扫描器/feature 同一 seed）。 */
    default TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed) {
        return layout(ground, species, seed, TreeStages.select(ground, seed));
    }

    /** 确定性布局：同一 {@code seed} 必须逐块相同；{@code stage} 可显式指定（预览调试）。 */
    TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed,
                         TreeStage stage);

    /** 按解析出的树态布局（阶段自动选择）。 */
    default TreePlacement layout(SurfaceVisualInput ground, TreeForm form, long seed) {
        return layout(ground, form, seed, TreeStages.select(ground, seed));
    }

    /** 按解析出的树态 + 显式阶段布局；默认实现只使用材料 palette（静态骨架回退）。 */
    default TreePlacement layout(SurfaceVisualInput ground, TreeForm form, long seed, TreeStage stage) {
        return layout(ground, form.palette(), seed, stage);
    }
}
