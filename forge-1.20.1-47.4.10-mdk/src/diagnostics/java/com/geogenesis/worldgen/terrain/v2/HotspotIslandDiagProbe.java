package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import java.util.Locale;

/** 热点岛链诊断（2026-12-10）：打印某热点格的每座陆块/环礁参数。 */
public final class HotspotIslandDiagProbe {
    private HotspotIslandDiagProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        long seed = 9_139_912_035_078_620_160L;
        long gx = args.length > 0 ? Long.parseLong(args[0]) : 2L;
        long gz = args.length > 1 ? Long.parseLong(args[1]) : 0L;
        TerrainParams params = TerrainParams.defaults();
        TectonicField tectonic = new TectonicField(seed, params,
                TectonicField.Parameters.v2ReferenceParameters());
        V2InfiniteCrustField crust = new V2InfiniteCrustField(seed,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic,
                params.horizontalScale(), V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        double hsc = params.horizontalScale();
        // 与生产同一回调：块坐标 -> wu 再采样（否则链方向由错误位置决定）。
        V2HotspotIslandFields hs = new V2HotspotIslandFields(seed,
                (x, z) -> crust.sampleTectonics(x / hsc, z / hsc));
        if (args.length == 0) {
            // 扫描模式：打印窗口附近所有非空热点格。
            for (long cz = -2; cz <= 2; cz++) {
                for (long cx = 0; cx <= 6; cx++) {
                    V2ContinentLobe.Lobe[] ls = hs.debugLobes(cx, cz);
                    if (ls.length == 0) continue;
                    System.out.printf(Locale.ROOT,
                            "cell(%d,%d) lobes=%d  head=(%.0f,%.0f) c=%.3f%n",
                            cx, cz, ls.length, ls[0].x(), ls[0].z(),
                            crust.crust(ls[0].x(), ls[0].z()));
                }
            }
            return;
        }
        V2ContinentLobe.Lobe[] lobes = hs.debugLobes(gx, gz);
        System.out.printf(Locale.ROOT, "cell(%d,%d) lobes=%d%n", gx, gz, lobes.length);
        for (V2ContinentLobe.Lobe l : lobes) {
            System.out.printf(Locale.ROOT,
                    "  x=%.0f z=%.0f r=%.0f el=%.2f sea=%s refR=%.0f value=%.3f c=%.3f dc=%.3f%n",
                    l.x(), l.z(), l.r(), l.el(), l.sea(), l.refR(),
                    l.valueAt(l.x(), l.z()),
                    crust.crust(l.x(), l.z()),
                    crust.feedbackDiagnostics(l.x(), l.z()).dCrust());
        }
    }
}
