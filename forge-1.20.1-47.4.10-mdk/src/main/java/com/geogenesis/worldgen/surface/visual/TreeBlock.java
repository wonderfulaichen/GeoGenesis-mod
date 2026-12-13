package com.geogenesis.worldgen.surface.visual;

/**
 * 布局输出的单方块（R004 §3.7 契约）。
 *
 * <p>{@code leafDistance}：原木/树根为 {@code 0}；树叶为「到最近原木/树根的 6 邻域步数」
 * （{@code 1..7}，超过 7 的叶在布局阶段已删除）。落块层只消费，不再自行计算，保证
 * 预览与 MC feature 逐格一致。</p>
 */
public record TreeBlock(int x, int y, int z, String block, String axis, int leafDistance) {

    /** 是否原木（{@code *_log}）；树根单独判断。 */
    public boolean isLog() {
        return block.endsWith("_log");
    }

    /** 是否支撑叶片的树干类方块（原木或红树根）。 */
    public boolean isTrunk() {
        return isLog() || block.contains("mangrove_roots");
    }

    public boolean isLeaves() {
        return leafDistance > 0;
    }
}
