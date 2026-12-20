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

    /** 单侧差分的最小格数：边缘格用 (x, x+1) 或 (x-1, x)。 */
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
                nearWater(tile, x, z, neighbors));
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
}
