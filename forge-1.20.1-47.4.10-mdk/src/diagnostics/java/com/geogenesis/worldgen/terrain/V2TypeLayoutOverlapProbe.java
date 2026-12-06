package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 类型-构造对齐诊断（只报告）：山地/高原配方是否真的落在构造带上。
 *
 * <p>★ 2026-12-05 阶段 4 起改为<b>只报告</b>，判据移到
 * {@link V2EnvelopeContractProbe}（已在 {@code verifyV2} 门禁内）。原因：本探针用
 * {@link TerrainParams#defaults()}，而「带在哪」随参数变化 —— 固定一个窗口做 PASS/FAIL
 * 会把「这个窗口恰好没带」误判成实现错误。契约探针用同一个固定窗口 + 明确的阈值，
 * 两者窗口已对齐，数字可直接对照。</p>
 */
public final class V2TypeLayoutOverlapProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    /** 与 V2EnvelopeContractProbe 同一窗口（x0=1800, z0=6000，SIZE×STEP=4800wu）。 */
    private static final int SIZE = 120;
    private static final double STEP = 40.0;
    private static final double X0 = 1800.0;
    private static final double Z0 = 6000.0;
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

        for (int j = 0; j < SIZE; j++) {
            double wz = Z0 + (j + 0.5) * STEP;
            for (int i = 0; i < SIZE; i++) {
                double wx = X0 + (i + 0.5) * STEP;
                // 探针坐标是 wu；V2 内部用块。
                double bx = wx * params.horizontalScale();
                double bz = wz * params.horizontalScale();
                var layout = v2.tectonicLayout(v2.crustField().crust(bx, bz), bx, bz);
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
        // 只报告：判据在 V2EnvelopeContractProbe（verifyV2 门禁）。
        System.out.println("（报告式：对齐判据见 V2EnvelopeContractProbe）");
    }
}
