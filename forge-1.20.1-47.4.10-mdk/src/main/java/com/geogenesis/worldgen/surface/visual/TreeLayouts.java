package com.geogenesis.worldgen.surface.visual;

/**
 * 树布局实现的选择入口（预览/探针统一走这里，避免两套默认口径）。
 *
 * <p>默认阶段 B 生长式（{@link GrowthTreeLayout}）；{@code -Dgeogenesis.treeLayout=static}
 * 回退阶段 A 静态骨架（A/B 对照用）。生产 feature 接入时也调用本方法，不另写选择逻辑。</p>
 */
public final class TreeLayouts {

    public static final String PROPERTY = "geogenesis.treeLayout";

    private TreeLayouts() {
    }

    public static TreeLayout defaultLayout() {
        if ("static".equals(System.getProperty(PROPERTY))) return new StaticTreeLayout();
        return new GrowthTreeLayout();
    }
}
