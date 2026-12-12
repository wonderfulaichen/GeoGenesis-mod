package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;

/**
 * SurfaceTile（核心权威）与应用层 Cell（投影）之间的唯一适配器。
 * 只搬运字段，不另算地形；生产迁移前先用往返校验证明字段无损。
 */
public final class SurfaceCellAdapter {
    private SurfaceCellAdapter() { }

    public static void readCell(Cell c, SurfaceTile t, int x, int z, double seaY) {
        boolean sea = c.height <= seaY || (c.terrainType != null && c.terrainType.isOcean());
        boolean lake = c.isLake || c.lakeMask;
        boolean river = !sea && !lake && (c.riverType == 1 || c.riverSurfaceY > c.height + 0.01);
        t.setGroundE(x, z, c.e);
        t.setGroundY(x, z, c.height);
        t.setRockTypeId(x, z, c.rockTypeId);
        t.setRockLayer(x, z, c.rockLayer);
        t.setMaterial(x, z, c.material);
        t.setTemperature(x, z, c.temperature);
        t.setHumidity(x, z, c.humidity);
        t.setPrecipitation(x, z, c.precipitation);
        // Cell.riverNetDischarge 是流量，不是水量；共享环境里对应 discharge。
        t.setDischarge(x, z, c.riverNetDischarge);
        t.setWaterSurfaceY(x, z, c.riverSurfaceY);
        double waterDepth = c.riverSurfaceY > c.height ? c.riverSurfaceY - c.height : 0.0;
        t.setWaterDepth(x, z, waterDepth);
        t.setWaterKind(x, z, sea ? SurfaceTile.WATER_SEA
                : lake ? SurfaceTile.WATER_LAKE
                : river ? SurfaceTile.WATER_RIVER : SurfaceTile.WATER_NONE);
        t.setChannelMask(x, z, river);
        t.setLakeMask(x, z, lake);
        t.setSeaMask(x, z, sea);
        t.setLockedMask(x, z, c.erosionMask);
    }

    public static void writeCell(SurfaceTile t, int x, int z, Cell c) {
        c.e = t.groundE(x, z);
        c.height = t.groundY(x, z);
        c.rockTypeId = t.rockTypeId(x, z);
        c.rockLayer = t.rockLayer(x, z);
        double regolith = t.regolithBlocks(x, z);
        double sand = t.sand(x, z), silt = t.silt(x, z), clay = t.clay(x, z), gravel = t.gravel(x, z);
        double solute = t.solutePotential(x, z);
        boolean empty = regolith == 0 && sand == 0 && silt == 0 && clay == 0
                && gravel == 0 && solute == 0;
        c.material = empty ? null : new SurfaceMaterial(regolith, sand, silt, clay, gravel, solute);
        c.temperature = t.temperature(x, z);
        c.humidity = t.humidity(x, z);
        c.precipitation = t.precipitation(x, z);
        c.riverSurfaceY = t.waterSurfaceY(x, z);
        c.isLake = t.waterKind(x, z) == SurfaceTile.WATER_LAKE;
        c.lakeMask = t.lakeMask(x, z);
        c.riverType = (byte) (t.channelMask(x, z) ? 1 : 0);
        c.riverNetDischarge = t.discharge(x, z);
        c.erosionMask = t.lockedMask(x, z);
    }
}
