package com.geogenesis.worldgen.surface.visual;

/**
 * 单个 MC block 列的最终水柱/高度事实（落块层从 {@code Cell} 与实际水柱计算后传入）。
 *
 * <p><b>为什么需要它</b>：{@code SurfaceTile.waterKind/lakeMask} 是 1wu 聚合掩膜
 * （一格内任一有水的方块就把整格标成水，深度取 max），用它决定 {@code WATER_BED} 会把
 * 相邻干方块也铺成水床材质并产生 2×2 水格。本记录由落块层按「这一列是否实际放水」给出，
 * 与方块循环逐位同源；核心层不反向依赖 MC。</p>
 *
 * @param underwater 本列地表顶面之上确有至少 1 个实际水块
 * @param waterDepth 本列实际水深（block），无水时为 0
 * @param waterKind  {@code SurfaceTile.WATER_*}
 * @param channel    河流水道
 * @param lake       湖泊/湿地池
 * @param sea        海洋
 * @param groundY    本列最终地面 Y（含侵蚀、水文、沉积、结构整平后）
 * @param groundE    本列 e（积雪判定）
 * @param wetland    湿地潜力 [0,1]（`Cell.wetland`）
 * @param rockSeqPacked 该列打包岩层序列（`StratumField` 4 层）
 */
public record ColumnFacts(boolean underwater, double waterDepth, byte waterKind,
                          boolean channel, boolean lake, boolean sea,
                          double groundY, double groundE, double wetland, int rockSeqPacked) {
}
