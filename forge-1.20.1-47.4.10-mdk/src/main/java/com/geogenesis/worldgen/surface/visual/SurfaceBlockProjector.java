package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceTile;

import java.util.Objects;

/**
 * wu 核心场 → MC block 投影的唯一生产入口（纯 Java）。
 *
 * <p><b>为什么存在</b>：核心层 {@link SurfaceTile} 是 1wu 格分辨率；应用层若按
 * {@code floor(block / hs)} 复用同一 wu 格分类结果，1wu = 2 方块时就会把材质/分类
 * 复制成 2×2 马赛克（2026-12-28 实机反馈）。本类把「block 坐标 → wu 连续坐标 →
 * {@link SurfaceVisualAdapter#sampleBlock} → {@link SurfaceBlockClassifier#classifyAtBlock}」
 * 收拢为一个入口，应用层只调用 {@link #decision(int, int)}，不再自己写 wu 整格取样/缓存。</p>
 *
 * <p>入参永远是 MC block 坐标；落地比例由构造时的 {@code cellBlocks = horizontalScale}
 * 决定（可调，核心层坐标语义不变）。</p>
 */
public final class SurfaceBlockProjector {

    /** 按 wu 格坐标取所属 {@link SurfaceTile}；无可用 tile 返回 {@code null}（不得触发生成）。 */
    @FunctionalInterface
    public interface TileSource {
        SurfaceTile tile(int wuX, int wuZ);
    }

    /** 雪线查询（运行层按该点气候注入；避免 visual 包依赖运行层）。 */
    @FunctionalInterface
    public interface SnowLine {
        double snowLineE(double temperature, double humidity);
    }

    private final double cellBlocks;
    private final TileSource tiles;
    private final SnowLine snowLine;

    public SurfaceBlockProjector(double cellBlocks, TileSource tiles, SnowLine snowLine) {
        if (!(cellBlocks > 0.0) || !Double.isFinite(cellBlocks)) {
            throw new IllegalArgumentException("cellBlocks");
        }
        this.cellBlocks = cellBlocks;
        this.tiles = Objects.requireNonNull(tiles, "tiles");
        this.snowLine = Objects.requireNonNull(snowLine, "snowLine");
    }

    /** 该 block 列的连续投影输入；tile 不可用时返回 {@code null}。 */
    public SurfaceVisualInput sample(int blockX, int blockZ) {
        return sample(blockX, blockZ, null);
    }

    /** 该 block 列的投影输入（可覆盖本列最终水柱/高度事实）；tile 不可用时返回 {@code null}。 */
    public SurfaceVisualInput sample(int blockX, int blockZ, ColumnFacts facts) {
        double wuX = blockX / cellBlocks;
        double wuZ = blockZ / cellBlocks;
        int cx = (int) Math.floor(wuX), cz = (int) Math.floor(wuZ);
        SurfaceTile tile = tiles.tile(cx, cz);
        if (tile == null) return null;
        double snow = snowLine.snowLineE(
                SurfaceTile.bilinearAcross(tiles::tile, tile, wuX, wuZ, (t, x, z) -> t.temperature(x, z)),
                SurfaceTile.bilinearAcross(tiles::tile, tile, wuX, wuZ, (t, x, z) -> t.humidity(x, z)));
        return SurfaceVisualAdapter.sampleBlock(
                tile, blockX, blockZ, cellBlocks, snow, tiles::tile, facts);
    }

    /** 该 block 列的地表分类；tile 不可用时返回 {@code null}。 */
    public SurfaceBlockClassifier.Decision decision(int blockX, int blockZ) {
        return decision(blockX, blockZ, null);
    }

    /** 该 block 列的地表分类（按本列最终水柱事实决定水下/陆地分支）。 */
    public SurfaceBlockClassifier.Decision decision(int blockX, int blockZ, ColumnFacts facts) {
        SurfaceVisualInput in = sample(blockX, blockZ, facts);
        return in == null ? null : SurfaceBlockClassifier.classifyAtBlock(in, blockX, blockZ);
    }
}
