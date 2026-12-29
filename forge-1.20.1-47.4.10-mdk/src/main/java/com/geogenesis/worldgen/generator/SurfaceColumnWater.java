package com.geogenesis.worldgen.generator;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.ColumnFacts;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.TerrainScale;

/**
 * 单 block 列的水柱计划（{@code fillTerrainColumn} 与生产地表探针共用，禁止两处各算一套）。
 *
 * <p>{@link #facts} 里的 {@code underwater/waterDepth} 直接来自本计划，与落块循环
 * {@code y &lt;= fillTopBlock} 实际放水块逐位同源；不读 wu 聚合掩膜。</p>
 */
public final class SurfaceColumnWater {

    public record Plan(int surfaceY, int waterTopBlock, int lipBlock, int fillTopBlock,
                       boolean riverWater, boolean ocean, boolean water, double waterTop,
                       ColumnFacts facts) {
    }

    /**
     * @param groundY 已做自然地表钳制的最终地面高度
     * @param riverSurfaceY 已做自然地表钳制的计划水面
     * @param riverLipY 已做自然地表钳制的唇口水位
     */
    public static Plan plan(Cell cell, boolean hydrologyOn, int unifiedTopBlock,
                            double seaLevel, double groundY,
                            double riverSurfaceY, double riverLipY) {
        int surfaceY = (int) Math.floor(groundY);
        int seaTopBlock = TerrainScale.waterTopBlock(seaLevel);
        // 只有本列能放下海面最高水块才算海洋列；[seaTopBlock, seaLevel) 的
        // 同层/贴海面干滩是陆地（沙滩），不得标成海洋却放不出水块。
        boolean ocean = hydrologyOn && seaTopBlock > surfaceY;
        boolean riverWater = false;
        double waterTop = seaLevel;
        if (hydrologyOn && cell.riverType != 0 && riverSurfaceY > groundY) {
            riverWater = true;
            waterTop = riverSurfaceY;
        }
        // 海底/海面列的水面以海平面为准：河面只比海面高极小值时不能抬出一整格。
        if (ocean) waterTop = seaLevel;
        boolean water = hydrologyOn ? (riverWater || ocean) : (cell.isWater() || riverWater);
        if (hydrologyOn && unifiedTopBlock >= 0) water = true;

        int waterTopBlock = TerrainScale.waterTopBlock(waterTop);
        int lipBlock = (riverWater && !ocean && riverLipY > waterTop)
                ? TerrainScale.waterTopBlock(riverLipY) : waterTopBlock;
        int fillTopBlock = Math.max(waterTopBlock, lipBlock);
        if (hydrologyOn && unifiedTopBlock >= 0) {
            waterTopBlock = unifiedTopBlock;
            lipBlock = (riverWater && !ocean && riverLipY > unifiedTopBlock)
                    ? TerrainScale.waterTopBlock(riverLipY) : waterTopBlock;
            fillTopBlock = Math.max(waterTopBlock, lipBlock);
        }

        boolean hasWaterColumn = water && fillTopBlock > surfaceY;
        double effWaterTop = hasWaterColumn ? Math.max(waterTopBlock, groundY + 1) : groundY;
        byte waterKind = hasWaterColumn
                ? (ocean ? SurfaceTile.WATER_SEA
                        : (cell.lakeMask || cell.isLake) ? SurfaceTile.WATER_LAKE
                        : (riverWater ? SurfaceTile.WATER_RIVER : SurfaceTile.WATER_LAKE))
                : SurfaceTile.WATER_NONE;
        boolean lakeKind = hasWaterColumn && (waterKind == SurfaceTile.WATER_LAKE || cell.lakeMask);
        boolean riverKind = hasWaterColumn && riverWater && !lakeKind && !ocean;
        ColumnFacts facts = new ColumnFacts(hasWaterColumn,
                hasWaterColumn ? Math.max(0.0, effWaterTop - groundY) : 0.0,
                waterKind, riverKind, lakeKind, hasWaterColumn && ocean,
                groundY, cell.e, cell.wetland, cell.rockSeqPacked);

        return new Plan(surfaceY, waterTopBlock, lipBlock, fillTopBlock,
                riverWater, ocean, water, waterTop, facts);
    }

    private SurfaceColumnWater() {
    }
}
