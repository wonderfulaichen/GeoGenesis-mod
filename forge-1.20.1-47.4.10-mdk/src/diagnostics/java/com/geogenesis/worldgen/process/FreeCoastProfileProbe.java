package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 海岸高度剖面诊断（2026-12-23）：在不同位置横向剖过海岸，打印
 * {@code e / Y / baseE / landWeight / landLocal / oceanLocal / feature} 与逐 wu 高差，
 * 用来判断海岸带是否存在“固定宽的浅台/平顶/斜率钳制”。
 *
 * <pre>{@code
 * gradlew runFreeCoastProfileProbe -PprobeArgs="-8180,-8080,-6290,-6170,40"
 * # 参数：x0,x1,z0,z1,stepZ（wu）；默认第二窗口
 * }</pre>
 */
public final class FreeCoastProfileProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        double x0 = a.length >= 1 ? Double.parseDouble(a[0]) : -8180;
        double x1 = a.length >= 2 ? Double.parseDouble(a[1]) : -8080;
        double z0 = a.length >= 3 ? Double.parseDouble(a[2]) : -6290;
        double z1 = a.length >= 4 ? Double.parseDouble(a[3]) : -6170;
        double stepZ = a.length >= 5 ? Double.parseDouble(a[4]) : 40;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            MorphTerrainSampler terrain = new MorphTerrainSampler(SEED, config.params(),
                    HeightProfile.v2());
            System.out.printf(Locale.ROOT, "arm=%s seed=%d x=[%.0f,%.0f] z=[%.0f,%.0f] stepZ=%.0f%n",
                    V2InfiniteTerrain.FREE_COAST ? "freeCoast" : "anchored",
                    SEED, x0, x1, z0, z1, stepZ);
            int lines = 0;
            for (double z = z0; z <= z1 + 1e-9; z += stepZ) {
                System.out.printf(Locale.ROOT, "%n--- z=%.0f ---%n", z);
                System.out.println("      x        e     Y     baseE   landW   landLoc oceanLoc featTot   dY");
                double prevY = Double.NaN;
                for (double x = x0; x <= x1 + 1e-9; x += 1.0) {
                    var c = terrain.terrainComponents(x, z);
                    double y = terrain.heightCurve().heightFromE(c.finalE());
                    double dY = Double.isNaN(prevY) ? 0.0 : y - prevY;
                    double feat = c.features() == null ? 0.0 : c.features().total;
                    System.out.printf(Locale.ROOT,
                            "%8.0f %8.4f %7.2f %8.4f %7.3f %8.4f %8.4f %8.4f %6.2f%n",
                            x, c.finalE(), y, c.base().eBase(), c.landWeight(),
                            c.landLocalE(), c.crustOceanLocalE(), feat, dY);
                    prevY = y;
                }
                lines++;
            }
            System.out.println("\nLINES=" + lines);
        }
    }
}
