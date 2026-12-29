package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceTile;

/**
 * R004 V1 只读契约：地表方块与植被系统唯一输入（纯 Java，无 MC/Forge）。
 *
 * <p><b>定位</b>：视觉/植被线（B 线）只消费这里的数据，不自己重算地形、气候、侵蚀。
 * 数据由 {@link SurfaceVisualAdapter} 从生产 {@link SurfaceTile} 逐格适配；探针与 V2 落块层
 * 共用同一份字段语义。</p>
 *
 * <p><b>坐标</b>：{@code x/z} 是 wu 坐标（与 {@code SurfaceTile} 相同），一格
 * {@code cellBlocks} 个方块。所有坡度/坡向都以“每一格”为差分步长。</p>
 *
 * <p><b>2026-12-17 现状</b>：{@code channel/lake/sea} 掩膜与水位/水深由水文写回
 * （{@code S2.5b writeSurfaceWater}），文字上的「恒 false」已过期；水文雕刻后的地面也会
 * 回写 {@code SurfaceTile.groundY/groundE}。{@code delta} 仍未作为独立字段暴露，
 * {@code ALLUVIUM} 继续用「低坡 + 近水 + 细粒」近似（provisional）。{@code nearWater}
 * 可由 {@code SurfaceVisualAdapter.TileLookup} 做跨 tile 只读查询；生产落块已使用
 * {@code GeoGenesisGenerator.SurfaceVisualSampler} 接入分类器。</p>
 */
public record SurfaceVisualInput(
        int x,
        int z,
        double cellBlocks,
        double groundE,
        double groundY,
        /** 相邻格高度差（block / 格），无符号。 */
        double slope,
        /** 下坡方向单位向量；平地为 (0,0)。 */
        double aspectX,
        double aspectZ,
        double regolithBlocks,
        double sand,
        double silt,
        double clay,
        double gravel,
        /** {@code RockType.ordinal()}。 */
        int rockTypeId,
        int rockLayer,
        double temperature,
        double humidity,
        double precipitation,
        /** 该格气候对应的雪线 e（由运行层传入；探针逐格调 {@code ctx.snowLineE}）。 */
        double snowLineE,
        /** 水深（block）；非水格为 0。 */
        double waterDepth,
        byte waterKind,
        boolean channel,
        boolean lake,
        boolean sea,
        /** 8 邻域内是否有水（河岸/湖岸/海岸带）。 */
        boolean nearWater,
        /** 8 邻域内是否有海水（真正的海岸带；内陆河/湖/沼泽不置位）。 */
        boolean nearSea,
        /** 湿地潜力 [0,1]（B 场 `Cell.wetland`）；用于湿地土壤/泥面材料归属，不进入高度公式。 */
        double wetland,
        /** 该列打包岩层序列（`StratumField` 4 层）；0 = 未知，裸岩回退用 `rockTypeId`。 */
        int rockSeqPacked) {

    /** 细粒份额（sand+silt+clay）。 */
    public double fines() {
        return sand + silt + clay;
    }

    /** 是否水面格（河/湖/海任一）。 */
    public boolean underwater() {
        return waterKind != SurfaceTile.WATER_NONE || channel || lake || sea;
    }

    /** 雪线以上（e 口径，与 {@code BaseWorldSampler.isSnow} 同源判定量）。 */
    public boolean aboveSnowLine() {
        return groundE >= snowLineE && waterKind == SurfaceTile.WATER_NONE;
    }

    /** 陆上格（非水面）。 */
    public boolean land() {
        return !underwater();
    }

    /** 跨 tile 复核后的近水布尔（探针拼窗口时用；tile 内适配器只看到本 tile）。 */
    public SurfaceVisualInput withNearWater(boolean value) {
        return new SurfaceVisualInput(x, z, cellBlocks, groundE, groundY, slope, aspectX, aspectZ,
                regolithBlocks, sand, silt, clay, gravel, rockTypeId, rockLayer,
                temperature, humidity, precipitation, snowLineE, waterDepth,
                waterKind, channel, lake, sea, value, nearSea, wetland, rockSeqPacked);
    }

    /** 显式指定 nearSea 的副本（跨 tile 复核海岸带时用）。 */
    public SurfaceVisualInput withNearSea(boolean value) {
        return new SurfaceVisualInput(x, z, cellBlocks, groundE, groundY, slope, aspectX, aspectZ,
                regolithBlocks, sand, silt, clay, gravel, rockTypeId, rockLayer,
                temperature, humidity, precipitation, snowLineE, waterDepth,
                waterKind, channel, lake, sea, nearWater, value, wetland, rockSeqPacked);
    }
}
