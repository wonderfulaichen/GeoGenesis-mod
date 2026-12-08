package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteUpliftField;

import java.util.Locale;

/**
 * 单点/剖面诊断（2026-12-08）：输出 e/crust/layout/构造距离，用于定位 layout.png 的断裂。
 * 用法：
 *   单点：gradlew runV2PointProbe -PprobeArgs="<xWu> <zWu>"
 *   剖面：gradlew runV2PointProbe -PprobeArgs="<x0> <z0> <x1> <z1> <steps>"
 */
public final class V2PointProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private V2PointProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        long seed = args.length >= 6 ? Long.parseLong(args[5]) : SEED;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            double hs = params.horizontalScale();
            TectonicField tectonic = new TectonicField(seed, params,
                    TectonicField.Parameters.V2_REFERENCE);
            V2InfiniteTerrain v2 = new V2InfiniteTerrain(seed, tectonic, hs);
            MorphTerrainSampler sampler = new MorphTerrainSampler(seed, params, HeightProfile.v2());

            if (args.length >= 5) {
                line(args, sampler, v2, hs);
            } else {
                double wx = args.length > 0 ? Double.parseDouble(args[0]) : 4520.0;
                double wz = args.length > 1 ? Double.parseDouble(args[1]) : 9868.0;
                point(wx, wz, sampler, v2, hs);
            }
        }
    }

    private static void point(double wx, double wz, MorphTerrainSampler sampler,
                              V2InfiniteTerrain v2, double hs) {
        MorphTerrainSampler.TerrainComponents c = sampler.terrainComponents(wx, wz);
        var col = sampler.sampleColumn(wx, wz);
        double bx = wx * hs, bz = wz * hs;
        double crust = v2.crustField().crust(bx, bz);
        TectonicField.Sample ts = v2.warpedTectonicSample(wx, wz);
        V2InfiniteUpliftField.Layout layout = v2.tectonicLayout(crust, bx, bz);
        var lobe = v2.crustField().continentField();
        System.out.printf(Locale.ROOT,
                "POINT wu=(%.0f,%.0f) e=%.4f base=%.4f landW=%.3f crust01=%.4f "
                        + "type=%s layout[oro=%.4f col=%.4f rif=%.4f] "
                        + "ts[dConv=%.4f dDiv=%.4f convRaw=%.4f] "
                        + "micro=%d microV=%.3f shift=%.3f%n",
                wx, wz, c.finalE(), c.base().eBase(), c.landWeight(), crust,
                col.terrainType, layout.orogen(), layout.collision(), layout.rift(),
                ts.distConvDirect(), ts.distDivDirect(), ts.convRaw(),
                lobe.debugMicroLobes(bx, bz), lobe.debugMaxMicroValue(bx, bz),
                v2.crustField().debugShift());
    }

    private static void line(String[] args, MorphTerrainSampler sampler,
                             V2InfiniteTerrain v2, double hs) {
        double x0 = Double.parseDouble(args[0]);
        double z0 = Double.parseDouble(args[1]);
        double x1 = Double.parseDouble(args[2]);
        double z1 = Double.parseDouble(args[3]);
        int steps = Integer.parseInt(args[4]);
        var lobe = v2.crustField().continentField();
        System.out.printf(Locale.ROOT,
                "%8s %8s %9s %8s %8s %8s %8s %8s %8s %8s %8s %8s %8s%n",
                "x", "z", "crust01", "oro", "col", "rif", "dConv", "dDiv",
                "convRaw", "convPos", "convNeg", "wX/1800", "wZ/1800", "e");
        for (int i = 0; i < steps; i++) {
            double t = steps == 1 ? 0.0 : (double) i / (steps - 1);
            double wx = x0 + (x1 - x0) * t;
            double wz = z0 + (z1 - z0) * t;
            double bx = wx * hs, bz = wz * hs;
            double crust = v2.crustField().crust(bx, bz);
            TectonicField.Sample ts = v2.warpedTectonicSample(wx, wz);
            V2InfiniteUpliftField.Layout layout = v2.tectonicLayout(crust, bx, bz);
            double[] warped = v2.crustField().debugWarpedWu(bx, bz);
            double e = sampler.terrainComponents(wx, wz).finalE();
            System.out.printf(Locale.ROOT,
                    "%8.1f %8.1f %9.4f %8.3f %8.3f %8.3f %8.1f %8.1f %8.3f %8.3f %8.3f %8.3f %8.3f %8.3f%n",
                    wx, wz, crust, layout.orogen(), layout.collision(), layout.rift(),
                    ts.distConvDirect(), ts.distDivDirect(), ts.convRaw(),
                    ts.convPos(), ts.convNeg(), warped[0] / 1_800.0, warped[1] / 1_800.0, e);
        }
        System.out.printf(Locale.ROOT, "micro at start=%d end=%d shift=%.3f%n",
                lobe.debugMicroLobes(x0 * hs, z0 * hs), lobe.debugMicroLobes(x1 * hs, z1 * hs),
                v2.crustField().debugShift());
    }
}
