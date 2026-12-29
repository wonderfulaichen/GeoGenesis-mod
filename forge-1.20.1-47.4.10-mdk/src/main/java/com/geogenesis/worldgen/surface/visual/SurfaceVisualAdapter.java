package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceTile;

/**
 * {@link SurfaceVisualInput} 的生产适配器：从 {@link SurfaceTile} 只读提取，不改任何状态。
 *
 * <p>坡度/坡向用相邻格 {@code groundY} 差分；tile 边缘没有外圈，用单侧差分。
 * 雪线由调用方按该格气候传入（运行层 {@code ProcessContext.snowLineE}），
 * 避免 visual 包依赖运行层。</p>
 *
 * <p>★ 2026-12-17：新增 {@link TileLookup} 重载用于<b>跨 tile 近水判定</b>：
 * 旧实现只看本 tile 的 8 邻域，tile 外的水格按“无水”处理，48wu owner 边界会漏判
 * {@code nearWater}（与 3D 预览的跨窗口 fixNearWater 不一致）。传入 lookup 后，
 * 本 tile 内未命中时再查 tile 外相邻水格。</p>
 */
public final class SurfaceVisualAdapter {

    /** 按 wu 坐标取覆盖该格的 SurfaceTile；无可用 tile 返回 {@code null}（不得触发生成）。 */
    @FunctionalInterface
    public interface TileLookup {
        SurfaceTile tile(int wuX, int wuZ);
    }

    private SurfaceVisualAdapter() {
    }

    /**
     * wu 格采样（整数 wu 坐标）：树生态/3D 预览/诊断探针使用。
     *
     * <p>⚠ 生产落块投影（顶块/填充块/材质分类）必须走 {@link #sampleBlock} 或
     * {@link SurfaceBlockProjector}，按 block 坐标连续采样；不要用它按 wu 整格取样，
     * 否则 1wu=2方块时会复制出 2×2 材质马赛克（2026-12-28 实机）。</p>
     */
    public static SurfaceVisualInput sample(SurfaceTile tile, int x, int z, double snowLineE) {
        return sample(tile, x, z, snowLineE, null);
    }

    /**
     * 带跨 tile 邻接查询的采样。
     *
     * @param neighbors 可选：tile 外的邻居按它查；{@code null} 等同旧行为（tile 外按无水）
     */
    public static SurfaceVisualInput sample(SurfaceTile tile, int x, int z, double snowLineE,
                                            TileLookup neighbors) {
        double cellBlocks = tile.cellBlocks();
        double gx;
        double gz;
        if (x > tile.originX() && x < tile.originX() + tile.size() - 1) {
            gx = (tile.groundY(x + 1, z) - tile.groundY(x - 1, z)) / (2.0 * cellBlocks);
        } else if (x < tile.originX() + tile.size() - 1) {
            gx = (tile.groundY(x + 1, z) - tile.groundY(x, z)) / cellBlocks;
        } else {
            gx = (tile.groundY(x, z) - tile.groundY(x - 1, z)) / cellBlocks;
        }
        if (z > tile.originZ() && z < tile.originZ() + tile.size() - 1) {
            gz = (tile.groundY(x, z + 1) - tile.groundY(x, z - 1)) / (2.0 * cellBlocks);
        } else if (z < tile.originZ() + tile.size() - 1) {
            gz = (tile.groundY(x, z + 1) - tile.groundY(x, z)) / cellBlocks;
        } else {
            gz = (tile.groundY(x, z) - tile.groundY(x, z - 1)) / cellBlocks;
        }
        double slope = Math.hypot(gx, gz);
        // 下坡方向 = 负梯度；平坦格给 (0,0)。
        double ax = 0.0;
        double az = 0.0;
        if (slope > 1e-6) {
            ax = -gx / slope;
            az = -gz / slope;
        }
        return new SurfaceVisualInput(
                x, z, cellBlocks,
                tile.groundE(x, z), tile.groundY(x, z),
                slope, ax, az,
                tile.regolithBlocks(x, z),
                tile.sand(x, z), tile.silt(x, z), tile.clay(x, z), tile.gravel(x, z),
                tile.rockTypeId(x, z), tile.rockLayer(x, z),
                tile.temperature(x, z), tile.humidity(x, z), tile.precipitation(x, z),
                snowLineE,
                tile.waterDepth(x, z),
                tile.waterKind(x, z),
                tile.channelMask(x, z), tile.lakeMask(x, z), tile.seaMask(x, z),
                nearWater(tile, x, z, neighbors),
                nearSea(tile, x, z, neighbors),
                0.0, 0);
    }

    /**
     * <b>按 MC block 坐标投影</b>：{@code wu = block / hs} 跨 tile 连续采样 {@link SurfaceTile}。
     *
     * <p>坡度先按整数 wu 节点差分再插值（无格点导数锯齿），连续材料/气候跨 tile 双线性；
     * 传入 {@code facts} 时，地面高度/水深/水床判定完全以本 block 列的最终落块水柱为准。</p>
     */
    public static SurfaceVisualInput sampleBlock(SurfaceTile tile, int blockX, int blockZ,
                                                 double hs, double snowLineE,
                                                 TileLookup neighbors) {
        return sampleBlock(tile, blockX, blockZ, hs, snowLineE, neighbors, null);
    }

    public static SurfaceVisualInput sampleBlock(SurfaceTile tile, int blockX, int blockZ,
                                                 double hs, double snowLineE,
                                                 TileLookup neighbors, ColumnFacts facts) {
        double wuX = blockX / hs;
        double wuZ = blockZ / hs;
        SurfaceTile.FieldSource src = neighbors == null ? null : neighbors::tile;
        int cx = tile.cellX(wuX), cz = tile.cellZ(wuZ);
        double cellBlocks = tile.cellBlocks();

        double gx = SurfaceTile.bilinearSlopeX(src, tile, wuX, wuZ);
        double gz = SurfaceTile.bilinearSlopeZ(src, tile, wuX, wuZ);
        double slope = Math.hypot(gx, gz);
        double ax = 0.0, az = 0.0;
        if (slope > 1e-6) {
            ax = -gx / slope;
            az = -gz / slope;
        }
        double groundE = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.groundE(x, z));
        double groundY = facts != null ? facts.groundY()
                : SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.groundY(x, z));
        double regolith = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.regolithBlocks(x, z));
        double sand = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.sand(x, z));
        double silt = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.silt(x, z));
        double clay = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.clay(x, z));
        double gravel = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.gravel(x, z));
        double temp = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.temperature(x, z));
        double hum = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.humidity(x, z));
        double precip = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.precipitation(x, z));

        boolean underwater;
        double waterDepth;
        byte waterKind;
        boolean channel, lake, sea;
        if (facts != null) {
            underwater = facts.underwater();
            waterDepth = facts.waterDepth();
            waterKind = underwater ? facts.waterKind() : SurfaceTile.WATER_NONE;
            channel = underwater && facts.channel();
            lake = underwater && facts.lake();
            sea = underwater && facts.sea();
        } else {
            waterDepth = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> t.waterDepth(x, z));
            waterKind = tile.waterKind(cx, cz);
            channel = tile.channelMask(cx, cz);
            lake = tile.lakeMask(cx, cz);
            sea = tile.seaMask(cx, cz);
            underwater = waterKind != SurfaceTile.WATER_NONE || channel || lake || sea;
        }
        // 近水/近海由平滑插值的水掩膜权重阈值决定（等高线平滑，不按 1wu 整格复制）。
        double nearWaterW = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> {
            boolean nw = x == cx && z == cz ? nearWater(t, x, z, neighbors) : nearWaterNode(t, x, z, neighbors);
            return nw ? 1.0 : 0.0;
        });
        double nearSeaW = SurfaceTile.bilinearAcross(src, tile, wuX, wuZ, (t, x, z) -> {
            boolean ns = nearSeaNode(t, x, z, neighbors);
            return ns ? 1.0 : 0.0;
        });
        boolean nearWater = underwater || nearWaterW >= 0.5;
        boolean nearSea = nearSeaW >= 0.5;

        return new SurfaceVisualInput(
                cx, cz, cellBlocks,
                groundE, groundY,
                slope, ax, az,
                regolith, sand, silt, clay, gravel,
                tile.rockTypeId(cx, cz), tile.rockLayer(cx, cz),
                temp, hum, precip,
                snowLineE,
                waterDepth, waterKind,
                channel, lake, sea,
                nearWater, nearSea,
                facts != null ? facts.wetland() : 0.0,
                facts != null ? facts.rockSeqPacked() : 0);
    }

    private static boolean nearWaterNode(SurfaceTile t, int x, int z, TileLookup neighbors) {
        if (x >= t.originX() && x < t.originX() + t.size() && z >= t.originZ() && z < t.originZ() + t.size()) {
            return nearWater(t, x, z, neighbors);
        }
        SurfaceTile owner = neighbors != null ? neighbors.tile(x, z) : t;
        if (owner == null) return false;
        int nx = Math.max(owner.originX(), Math.min(x, owner.originX() + owner.size() - 1));
        int nz = Math.max(owner.originZ(), Math.min(z, owner.originZ() + owner.size() - 1));
        return nearWater(owner, nx, nz, neighbors);
    }

    private static boolean nearSeaNode(SurfaceTile t, int x, int z, TileLookup neighbors) {
        if (x >= t.originX() && x < t.originX() + t.size() && z >= t.originZ() && z < t.originZ() + t.size()) {
            return nearSea(t, x, z, neighbors);
        }
        SurfaceTile owner = neighbors != null ? neighbors.tile(x, z) : t;
        if (owner == null) return false;
        int nx = Math.max(owner.originX(), Math.min(x, owner.originX() + owner.size() - 1));
        int nz = Math.max(owner.originZ(), Math.min(z, owner.originZ() + owner.size() - 1));
        return nearSea(owner, nx, nz, neighbors);
    }

    /** 不带跨 tile 邻接查询的 block 级投影（tile 外按无水/无海）。 */
    public static SurfaceVisualInput sampleBlock(SurfaceTile tile, int blockX, int blockZ,
                                                 double hs, double snowLineE) {
        return sampleBlock(tile, blockX, blockZ, hs, snowLineE, null);
    }

    /** 8 邻域水掩膜（仅本 tile；tile 外按无水）。 */
    public static boolean nearWater(SurfaceTile tile, int x, int z) {
        return nearWater(tile, x, z, null);
    }

    /**
     * 8 邻域水掩膜；传入 {@code neighbors} 时，本 tile 外相邻格也参与判定。
     *
     * <p>{@code neighbors} 只应做只读缓存查询，返回 {@code null} 表示邻居 tile 尚不可用
     * （此时按无水处理，不触发 tile 构建）。</p>
     */
    public static boolean nearWater(SurfaceTile tile, int x, int z, TileLookup neighbors) {
        int x0 = tile.originX(), z0 = tile.originZ(), n = tile.size();
        int x1 = x0 + n - 1, z1 = z0 + n - 1;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = x + dx, nz = z + dz;
                if (nx >= x0 && nz >= z0 && nx <= x1 && nz <= z1) {
                    if (isWaterCell(tile, nx, nz)) return true;
                } else if (neighbors != null) {
                    SurfaceTile other = neighbors.tile(nx, nz);
                    if (other != null && isWaterCell(other, nx, nz)) return true;
                }
            }
        }
        return false;
    }

    private static boolean isWaterCell(SurfaceTile tile, int x, int z) {
        if (x < tile.originX() || x >= tile.originX() + tile.size()
                || z < tile.originZ() || z >= tile.originZ() + tile.size()) {
            return false;
        }
        return tile.waterKind(x, z) != SurfaceTile.WATER_NONE
                || tile.seaMask(x, z)
                || tile.channelMask(x, z)
                || tile.lakeMask(x, z);
    }

    /** 8 邻域海面具（仅本 tile；tile 外按 false）。 */
    public static boolean nearSea(SurfaceTile tile, int x, int z) {
        return nearSea(tile, x, z, null);
    }

    /**
     * 8 邻域海面具：邻格为海（{@code seaMask} 或 {@code waterKind == WATER_SEA}）。
     * 与 {@link #nearWater} 不同，内陆河/湖/沼泽水不会置位 —— 用来判真正的海岸带。
     */
    public static boolean nearSea(SurfaceTile tile, int x, int z, TileLookup neighbors) {
        int x0 = tile.originX(), z0 = tile.originZ(), n = tile.size();
        int x1 = x0 + n - 1, z1 = z0 + n - 1;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = x + dx, nz = z + dz;
                if (nx >= x0 && nz >= z0 && nx <= x1 && nz <= z1) {
                    if (isSeaCell(tile, nx, nz)) return true;
                } else if (neighbors != null) {
                    SurfaceTile other = neighbors.tile(nx, nz);
                    if (other != null && isSeaCell(other, nx, nz)) return true;
                }
            }
        }
        return false;
    }

    private static boolean isSeaCell(SurfaceTile tile, int x, int z) {
        if (x < tile.originX() || x >= tile.originX() + tile.size()
                || z < tile.originZ() || z >= tile.originZ() + tile.size()) {
            return false;
        }
        return tile.seaMask(x, z) || tile.waterKind(x, z) == SurfaceTile.WATER_SEA;
    }
}
