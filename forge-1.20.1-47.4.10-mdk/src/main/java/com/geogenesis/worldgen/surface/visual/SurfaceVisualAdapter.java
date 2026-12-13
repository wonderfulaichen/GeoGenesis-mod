package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceTile;

/**
 * {@link SurfaceVisualInput} 的生产适配器：从 {@link SurfaceTile} 只读提取，不改任何状态。
 *
 * <p>坡度/坡向用相邻格 {@code groundY} 差分；tile 边缘没有外圈，用单侧差分。
 * 雪线由调用方按该格气候传入（运行层 {@code ProcessContext.snowLineE}），
 * 避免 visual 包依赖运行层。</p>
 */
public final class SurfaceVisualAdapter {

    private SurfaceVisualAdapter() {
    }

    /** 单侧差分的最小格数：边缘格用 (x, x+1) 或 (x-1, x)。 */
    public static SurfaceVisualInput sample(SurfaceTile tile, int x, int z, double snowLineE) {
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
                nearWater(tile, x, z));
    }

    /** 8 邻域水掩膜；tile 外的邻居按“无水”处理（V1 拼窗口后由探针跨 tile 复核）。 */
    public static boolean nearWater(SurfaceTile tile, int x, int z) {
        int x0 = tile.originX(), z0 = tile.originZ(), n = tile.size();
        int x1 = x0 + n - 1, z1 = z0 + n - 1;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = x + dx, nz = z + dz;
                if (nx < x0 || nz < z0 || nx > x1 || nz > z1) continue;
                if (tile.waterKind(nx, nz) != SurfaceTile.WATER_NONE
                        || tile.seaMask(nx, nz)
                        || tile.channelMask(nx, nz)
                        || tile.lakeMask(nx, nz)) return true;
            }
        }
        return false;
    }
}
