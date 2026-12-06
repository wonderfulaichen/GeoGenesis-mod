package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 诊断：山带内 Morph 局部形态是否被整体高度预算压没。
 *
 * <p>逐点打印 eBase、budget、局部增量、最终 e 与主导类型，
 * 对照带内/带外各取若干样点。只读。</p>
 *
 * <p>★ 2026-12-06 第五次纠正后：v2 基底<b>不再含构造带高度</b>（beltMetres 已删除），
 * 起伏由「站点软份额（类型放置）+ 各类型高度上下限（V2TypeHeightRange）」提供。
 * 本探针的旧式 {@code budget = CAP − eBase} 只作对照；要看真实类型/范围请用
 * {@code V2EnvelopeLayoutProbe} 的统计或 {@code V2TypeHeightRange} 的标定表。</p>
 */
public final class V2MorphBudgetProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    /** 与 LAND_E_CAP 同值（该类包私有，探针只读镜像）。 */
    private static final double LAND_E_CAP = 0.95;

    private V2MorphBudgetProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TerrainParams params = TerrainParams.defaults();
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params, -64, 320);
        V2InfiniteTerrain v2 = new V2InfiniteTerrain(SEED,
                new TectonicField(SEED, params, TectonicField.Parameters.V2_REFERENCE),
                params.horizontalScale());

        System.out.println("x(wu)      z(wu)   eBase   budget  landLocal  finalE  type  orogen");
        int printed = 0;
        for (int j = -40; j <= 40 && printed < 24; j += 4) {
            for (int i = -40; i <= 40 && printed < 24; i += 4) {
                double wx = -15000 + i * 25;
                double wz = -15700 + j * 25;
                double bx = wx * params.horizontalScale();
                double bz = wz * params.horizontalScale();
                double c = v2.crustField().crust(bx, bz);
                var layout = v2.tectonicLayout(c, bx, bz);
                double belt = Math.max(layout.orogen(), Math.max(layout.collision(), layout.rift()));

                BaseColumn col = sampler.sampleColumn(wx, wz);
                if (col.e <= 0.0) continue;
                if (belt < 0.45 && printed % 3 != 0) continue;   // 带内全打，带外抽样

                var comps = sampler.terrainComponents(wx, wz);
                double eBase = comps.base().eBase();
                double budget = Math.max(0.0, LAND_E_CAP - Math.max(eBase, 0.0));
                var ls = sampler.landField().sample(wx, wz);
                double mountainW = ls.weight()[17];
                double plateauW = ls.weight()[15];
                double badW = ls.weight()[16];
                System.out.printf(Locale.ROOT,
                        "%9.0f %9.0f  base%5.3f bud%5.3f loc%7.4f e%5.3f %-9s belt%.2f "
                                + "mask%5.3f M%5.3f P%5.3f B%5.3f%n",
                        wx, wz, eBase, budget, comps.landLocalE(), col.e,
                        col.terrainType, belt, ls.mask(), mountainW, plateauW, badW);
                printed++;
                if (printed <= 3) {
                    StringBuilder sb = new StringBuilder("    weights=");
                    double[] w = ls.weight();
                    for (int k = 0; k < w.length; k++) {
                        if (w[k] > 1e-9) sb.append(k).append(':').append(String.format(Locale.ROOT, "%.3f ", w[k]));
                    }
                    sb.append(" alpha=").append(String.format(Locale.ROOT, "%.3f", ls.alpha()));
                    System.out.println(sb);
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "LAND_E_CAP=%.2f  MORPH_LOCAL_SCALE≈0.55  budget=CAP−eBase%n", LAND_E_CAP);
    }
}
