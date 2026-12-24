package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.hydrology.HydrologyBlockCarvedColumn;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;

import java.util.List;

/**
 * S2.5b 快速夹具：不跑真实水文 region，用合成 HydrologyBlockCarvedColumn
 * 验证 block→wu 映射、海/湖/河类型、深浅聚合与掩膜写回。
 */
public final class SurfaceWaterWritebackProbe {
    private static int failures;

    public static void main(String[] args) {
        double hs = 2.0, seaLevel = 63.0;
        SurfaceTile t = new SurfaceTile(0, 0, 48, hs);

        // 海列：originalGroundY <= seaLevel
        GeoGenesisTerrain.writeColumn(t, col(0, 0, 50, 50, 63, false, false),
                seaLevel, hs);
        check(t.waterKind(0, 0) == SurfaceTile.WATER_SEA, "sea kind");
        check(t.seaMask(0, 0), "sea mask");
        check(t.waterSurfaceY(0, 0) == seaLevel, "sea surface");

        // 湖列：lakePlan=true，depth=5（basinSediment 默认开 ⇒ 写回深度要减沉积厚度）
        var lakeCol = col(10, 0, 65, 65, 70, true, true);
        GeoGenesisTerrain.writeColumn(t, lakeCol, seaLevel, hs);
        check(t.waterKind(5, 0) == SurfaceTile.WATER_LAKE, "lake kind");
        check(t.lakeMask(5, 0), "lake mask");
        double lakeDepth = 5.0 - GeoGenesisTerrain.sedimentThickness(lakeCol, seaLevel);
        check(Math.abs(t.waterDepth(5, 0) - lakeDepth) < 1e-9, "lake depth");

        // 河列：fillWater + depth>0，非湖
        var riverCol = col(20, 0, 66, 66, 68, false, true);
        GeoGenesisTerrain.writeColumn(t, riverCol, seaLevel, hs);
        check(t.waterKind(10, 0) == SurfaceTile.WATER_RIVER, "river kind");
        check(t.channelMask(10, 0), "river mask");
        double riverDepth = 2.0 - GeoGenesisTerrain.sedimentThickness(riverCol, seaLevel);
        check(Math.abs(t.waterDepth(10, 0) - riverDepth) < 1e-9, "river depth");

        // 干列：不写
        GeoGenesisTerrain.writeColumn(t, col(30, 0, 80, 80, 80, false, false),
                seaLevel, hs);
        check(t.waterKind(15, 0) == SurfaceTile.WATER_NONE, "dry kind");
        check(!t.channelMask(15, 0) && !t.lakeMask(15, 0), "dry masks");

        // 聚合：同一 wu 格先河(1) 后湖(4) → 取较深者、类型湖、两种掩膜都保留
        var aggRiver = col(40, 0, 70, 69, 70, false, true);
        var aggLake = col(41, 0, 70, 70, 74, true, true);
        GeoGenesisTerrain.writeColumn(t, aggRiver, seaLevel, hs);
        GeoGenesisTerrain.writeColumn(t, aggLake, seaLevel, hs);
        check(t.waterKind(20, 0) == SurfaceTile.WATER_LAKE, "aggregate kind");
        double aggDepth = Math.max(
                1.0 - GeoGenesisTerrain.sedimentThickness(aggRiver, seaLevel),
                4.0 - GeoGenesisTerrain.sedimentThickness(aggLake, seaLevel));
        check(Math.abs(t.waterDepth(20, 0) - aggDepth) < 1e-9, "aggregate depth");
        check(t.channelMask(20, 0) && t.lakeMask(20, 0), "aggregate masks");

        // S2.5e 盆地沉积：纯几何厚度 + 沉积物材料（basinSediment 默认开；raw 层与开关无关）
        check(Math.abs(GeoGenesisTerrain.sedimentThicknessRaw(
                col(0, 0, 65, 65, 70, true, true), seaLevel) - 0.6) < 1e-9, "lake sediment cap");
        check(Math.abs(GeoGenesisTerrain.sedimentThicknessRaw(
                col(0, 0, 66, 66, 68, false, true), seaLevel) - 0.3) < 1e-9, "river sediment");
        check(GeoGenesisTerrain.sedimentThicknessRaw(
                col(0, 0, 66, 66, 66.4, false, true), seaLevel) == 0.0, "shallow no sediment");
        check(GeoGenesisTerrain.sedimentThicknessRaw(
                col(0, 0, 60, 60, 64, true, true), seaLevel) == 0.0, "sea no sediment");
        SurfaceMaterial lakeBed = GeoGenesisTerrain.sedimentMaterial(null, 0.5, true);
        check(Math.abs(lakeBed.regolithBlocks() - 0.5) < 1e-9
                && Math.abs(lakeBed.clay() - 0.50) < 1e-9
                && Math.abs(lakeBed.silt() - 0.45) < 1e-9, "lake sediment mix");
        SurfaceMaterial riverBed = GeoGenesisTerrain.sedimentMaterial(null, 0.5, false);
        check(Math.abs(riverBed.sand() - 0.55) < 1e-9
                && Math.abs(riverBed.gravel() - 0.40) < 1e-9, "river sediment mix");

        // S2.5e depositSediment：加积改床高 + 材料（合成 Cell，不跑水文 region）
        Cell[] cells = new Cell[256];
        for (int i = 0; i < cells.length; i++) cells[i] = new Cell();
        cells[0].height = 65.0;
        cells[0].material = SurfaceMaterial.EMPTY;
        GeoGenesisTerrain.depositSediment(cells, List.of(col(0, 0, 65, 65, 70, true, true)),
                seaLevel);
        check(Math.abs(cells[0].height - 65.6) < 1e-9, "sediment raises bed");
        check(cells[0].material != null
                && Math.abs(cells[0].material.regolithBlocks() - 0.6) < 1e-9
                && Math.abs(cells[0].material.clay() - 0.50) < 1e-9, "sediment bed material");
        // 床已贴水面：不再加积（至少留 ~1 块水柱）
        cells[16].height = 69.6;
        GeoGenesisTerrain.depositSediment(cells, List.of(col(1, 0, 65, 65, 70, true, true)),
                seaLevel);
        check(Math.abs(cells[16].height - 69.6) < 1e-9, "sediment respects water column");

        if (failures != 0) {
            System.out.println("SURFACE WATER WRITEBACK FAIL: " + failures);
            System.exit(1);
        }
        System.out.println("SURFACE WATER WRITEBACK PASS: sea/lake/river/dry + aggregate"
                + " + basin sediment geometry/material");
    }

    private static HydrologyBlockCarvedColumn col(int x, int z, double ground,
                                                  double carved, double surface,
                                                  boolean lakePlan, boolean fillWater) {
        return new HydrologyBlockCarvedColumn(x, z, ground, carved, surface, surface,
                0, 1, fillWater, lakePlan);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }
}
