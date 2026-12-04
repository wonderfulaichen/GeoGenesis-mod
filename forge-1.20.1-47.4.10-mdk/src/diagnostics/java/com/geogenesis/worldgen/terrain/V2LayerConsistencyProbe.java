package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteUpliftField.Response;

import java.util.Locale;

/** 用独立响应分量验证整体层的陆海翻转和高度余量。 */
public final class V2LayerConsistencyProbe {
    private static final int SIZE = 400;
    private static final double STEP = 30.0;

    private V2LayerConsistencyProbe() {
    }

    public static void main(String[] args) {
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(12_345L);
        int land = 0, ocean = 0, rifts = 0, islands = 0, unexplained = 0;
        double max = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < SIZE; j++) {
            double z = (j + 0.5 - SIZE * 0.5) * STEP;
            for (int i = 0; i < SIZE; i++) {
                double x = (i + 0.5 - SIZE * 0.5) * STEP;
                double c = terrain.crustField().crust(x, z);
                var base = terrain.baseComponents(c, x, z);
                double height = base.total();
                if (!Double.isFinite(height)) throw new AssertionError("整体高度出现非有限值");
                max = Math.max(max, height);
                if (c > 0.62) {
                    land++;
                    if (height <= 0.0) {
                        if (riftExplains(height, terrain.tectonicResponse(c, x, z))) rifts++;
                        else unexplained++;
                    }
                } else if (c < 0.38) {
                    ocean++;
                    if (height > 0.0) {
                        if (oceanRiseExplains(height, terrain.tectonicResponse(c, x, z))) islands++;
                        else unexplained++;
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT, "陆壳样本=%d 洋壳样本=%d 裂谷下沉=%d 弧脊出露=%d 未解释=%d 最高=%.2f 米%n",
                land, ocean, rifts, islands, unexplained, max);
        if (land == 0 || ocean == 0 || unexplained != 0 || max >= 3800.0) {
            throw new AssertionError("V2 整体层的陆海归因或高度预算未通过");
        }
        System.out.println("PASS");
    }

    private static boolean riftExplains(double height, Response response) {
        return response.rift() < 0.0 && height - response.rift() > 0.0;
    }

    private static boolean oceanRiseExplains(double height, Response response) {
        double rise = Math.max(0.0, response.arc()) + Math.max(0.0, response.ridge());
        return rise > 0.0 && height - rise <= 0.0;
    }
}
