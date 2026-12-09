package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.morph.V2BaseProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 海洋点剖面（2026-12-09）：定位用户圈出的"变化很快"来自哪个分量。
 *
 * <p>用法：{@code runV2OceanPointProbe -PprobeArgs="x z half step"}（seed 固定正典）。</p>
 * <p>输出 {@code build/v2-ocean-point.csv} 与终端最大梯度。</p>
 */
public final class V2OceanPointProbe {
    private V2OceanPointProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        long seed = 9_139_912_035_078_620_160L;
        double cx = args.length > 0 ? Double.parseDouble(args[0]) : 25_041.0;
        double cz = args.length > 1 ? Double.parseDouble(args[1]) : 4_309.0;
        double half = args.length > 2 ? Double.parseDouble(args[2]) : 420.0;
        double step = args.length > 3 ? Double.parseDouble(args[3]) : 20.0;

        TerrainParams params = TerrainParams.defaults();
        TectonicField tectonic = new TectonicField(seed, params,
                TectonicField.Parameters.v2ReferenceParameters());
        V2BaseProvider provider = V2BaseProvider.create(seed, params.horizontalScale(), tectonic);
        MorphTerrainSampler sampler = new MorphTerrainSampler(seed, params,
                HeightProfile.fromId("v2-512"));
        OceanFeatures arcs = new OceanFeatures();
        arcs.seed(seed);
        arcs.setV2Landmarks(true);
        V2HotspotChainField hotspots = new V2HotspotChainField(seed,
                (x, z) -> tectonic.sample(x, z));

        StringBuilder csv = new StringBuilder(
                "x,z,baseE,eOcean,arc,ridge,seamount,arcEmerge,hsDelta,hsEmerge,finalE,"
                        + "landLocal,crustLocal,oceanFeat,landW,volcano,dRaw,along,conv\n");
        double maxGrad = 0.0;
        double mgx = 0.0;
        double mgz = 0.0;
        double prevE = 0.0;
        boolean first = true;
        for (double z = cz - half; z <= cz + half; z += step) {
            for (double x = cx - half; x <= cx + half; x += step) {
                double baseE = provider.sample(x, z, null).baseE();
                TectonicField.Sample ts = provider.oceanTectonics(x, z);
                OceanFeatures.FeatureResult f = arcs.compute(x, z,
                        Math.min(baseE, 0.0), baseE, ts, 0.10);
                double[] hs = hotspots.compute(x, z, baseE);
                var comps = sampler.terrainComponents(x, z);
                var ls = sampler.landField().sample(x, z);
                double finalE = comps.finalE();
                csv.append(String.format(Locale.ROOT,
                        "%.1f,%.1f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,"
                                + "%.4f,%.4f,%.4f,%.4f,%.4f,%.2f,%.2f,%.4f%n",
                        x, z, baseE, f.baseE, f.arc, f.ridge, f.seamount, f.emerge,
                        hs[0], hs[1], finalE,
                        comps.landLocalE(), comps.crustOceanLocalE(), comps.oceanFeatureE(),
                        comps.landWeight(), ls.volcanoEdifice(),
                        ts.distRaw(), ts.alongCoord(), ts.conv()));
                if (!first) {
                    double g = Math.abs(finalE - prevE) / step;
                    if (g > maxGrad) {
                        maxGrad = g;
                        mgx = x;
                        mgz = z;
                    }
                }
                prevE = finalE;
                first = false;
            }
        }
        Files.writeString(Path.of("build/v2-ocean-point.csv"), csv.toString());
        System.out.printf(Locale.ROOT,
                "窗口 (%.0f,%.0f) ±%.0f 步长 %.0f；max|de/dx| = %.4f e/wu at (%.0f, %.0f)%n",
                cx, cz, half, step, maxGrad, mgx, mgz);
        System.out.println("CSV: build/v2-ocean-point.csv");
    }
}
