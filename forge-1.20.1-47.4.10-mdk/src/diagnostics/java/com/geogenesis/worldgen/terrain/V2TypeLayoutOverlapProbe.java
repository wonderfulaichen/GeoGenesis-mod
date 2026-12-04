package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 类型-构造对齐门禁：山地/高原配方是否真的落在构造带上。
 *
 * <h2>为什么需要它</h2>
 * <p>历史上 Morph 的 18 条 recipe 由独立的 Voronoi 场决定，与 V2 造山带无关 ——
 * 表现为「山带在图上，山地类型却在别处」。本探针把这件事量化成两条：
 * 构造带内 vs 带外的山地权重均值差，以及带外是否仍有大量山地。</p>
 *
 * <p>判据只用 V2 自己的连续包络（同一次采样），不引入最终高度或群系。</p>
 */
public final class V2TypeLayoutOverlapProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int SIZE = 200;
    private static final double STEP = 40.0;
    /** 构造带判定门限（包络 0..1）。 */
    private static final double BELT_GATE = 0.35;

    private V2TypeLayoutOverlapProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TerrainParams params = TerrainParams.defaults();
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params, -64, 320);
        V2InfiniteTerrain v2 = new V2InfiniteTerrain(SEED,
                new TectonicField(SEED, params, TectonicField.Parameters.V2_REFERENCE),
                params.horizontalScale());

        double inBeltMountain = 0.0, outBeltMountain = 0.0;
        double inBeltPlateau = 0.0, outBeltPlateau = 0.0;
        int inBelt = 0, outBelt = 0;
        double mountainCellsOutside = 0.0;
        int landCells = 0;

        double half = SIZE * STEP * 0.5;
        for (int j = 0; j < SIZE; j++) {
            double wz = -half + (j + 0.5) * STEP;
            for (int i = 0; i < SIZE; i++) {
                double wx = -half + (i + 0.5) * STEP;
                // 探针坐标是 wu；V2 内部用块。
                double bx = wx * params.horizontalScale();
                double bz = wz * params.horizontalScale();
                var layout = v2.tectonicResponse(v2.crustField().crust(bx, bz), bx, bz).layout();
                double belt = Math.max(layout.orogen(), Math.max(layout.collision(), layout.rift()));

                BaseColumn col = sampler.sampleColumn(wx, wz);
                if (col.e <= 0.0) continue;   // 只看陆地
                landCells++;
                double mountain = col.typeWeights[TerrainClass.MOUNTAINS.ordinal()];
                double plateau = col.typeWeights[TerrainClass.PLATEAU.ordinal()];
                if (belt >= BELT_GATE) {
                    inBelt++;
                    inBeltMountain += mountain;
                    inBeltPlateau += plateau;
                } else {
                    outBelt++;
                    outBeltMountain += mountain;
                    outBeltPlateau += plateau;
                    if (col.terrainType == TerrainClass.MOUNTAINS) mountainCellsOutside++;
                }
            }
        }

        if (landCells == 0 || inBelt == 0 || outBelt == 0) {
            throw new AssertionError("样本不足：陆地 " + landCells + " 带内 " + inBelt + " 带外 " + outBelt);
        }
        double inM = inBeltMountain / inBelt;
        double outM = outBeltMountain / outBelt;
        double inP = inBeltPlateau / inBelt;
        double outP = outBeltPlateau / outBelt;
        double outsideMountainFrac = mountainCellsOutside / outBelt;

        System.out.printf(Locale.ROOT,
                "陆地 %d 格（带内 %d / 带外 %d）%n"
                        + "山地权重均值: 带内 %.4f / 带外 %.4f  比值 %.2f%n"
                        + "高原权重均值: 带内 %.4f / 带外 %.4f%n"
                        + "带外主导为山地比例: %.2f%%%n",
                landCells, inBelt, outBelt, inM, outM, outM > 1e-9 ? inM / outM : Double.POSITIVE_INFINITY,
                inP, outP, 100.0 * outsideMountainFrac);

        boolean pass = inM > outM * 1.5 && outsideMountainFrac < 0.20;
        System.out.println(pass ? "PASS：山地配方集中在构造带内" : "FAIL：山地配方与构造带不对齐");
        if (!pass) System.exit(1);
    }
}
