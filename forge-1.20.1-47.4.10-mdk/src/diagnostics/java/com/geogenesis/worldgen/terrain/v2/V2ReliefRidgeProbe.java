package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Locale;

/** 只读诊断：拆分 freeReliefE 的两级域扭曲与主 fbm，用于检查 simplex 面附近是否连续。 */
public final class V2ReliefRidgeProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private V2ReliefRidgeProbe() {
    }

    public static void main(String[] args) throws Exception {
        double cx = args.length > 0 ? Double.parseDouble(args[0]) : 22500.0;
        double cz = args.length > 1 ? Double.parseDouble(args[1]) : -2045.0;
        double span = args.length > 2 ? Double.parseDouble(args[2]) : 0.4;
        int steps = args.length > 3 ? Integer.parseInt(args[3]) : 17;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            double hs = params.horizontalScale();
            TectonicField tectonic = new TectonicField(SEED, params,
                    TectonicField.Parameters.V2_REFERENCE);
            V2InfiniteTerrain terrain = new V2InfiniteTerrain(SEED, tectonic, hs);
            V2ReferencePlanet.Simplex3 warpX = new V2ReferencePlanet.Simplex3(SEED + 75);
            V2ReferencePlanet.Simplex3 warpZ = new V2ReferencePlanet.Simplex3(SEED + 76);
            V2ReferencePlanet.Simplex3 relief = new V2ReferencePlanet.Simplex3(SEED + 71);
            System.out.println("x,freeReliefE,freeBaseE,crust,w1x,w1z,wx1,wz1,w2x,w2z,wx2,wz2,fbm");
            for (int i = 0; i < steps; i++) {
                double x = cx - span + 2.0 * span * i / (steps - 1.0);
                double z = cz;
                double bx = x * hs, bz = z * hs;
                double xw = x, zw = z;
                double w1x = fbm3(warpX, xw / 1500.0, zw / 1500.0, 0.0, 2, 2.0, 0.5);
                double w1z = fbm3(warpZ, xw / 1500.0, zw / 1500.0, 0.0, 2, 2.0, 0.5);
                double wx1 = xw + 450.0 * w1x;
                double wz1 = zw + 450.0 * w1z;
                double w2x = fbm3(warpX, wx1 / 450.0, wz1 / 450.0, 0.0, 2, 2.1, 0.5);
                double w2z = fbm3(warpZ, wx1 / 450.0, wz1 / 450.0, 0.0, 2, 2.1, 0.5);
                double wx2 = wx1 + 130.0 * w2x;
                double wz2 = wz1 + 130.0 * w2z;
                double f = fbm3(relief, wx2 / 4000.0, wz2 / 4000.0, 0.0, 6, 2.2, 0.70);
                double c = terrain.crustField().crust(bx, bz);
                System.out.printf(Locale.ROOT,
                        "%.6f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f%n",
                        x, terrain.freeReliefE(bx, bz), terrain.freeBaseE(c), c,
                        w1x, w1z, wx1, wz1, w2x, w2z, wx2, wz2, f);
            }
        }
    }

    private static double fbm3(V2ReferencePlanet.Simplex3 noise, double x, double y, double z,
                               int octaves, double lacunarity, double persistence) {
        double amplitude = 1.0, frequency = 1.0, sum = 0.0, norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise.noise(x * frequency, y * frequency, z * frequency);
            norm += amplitude;
            amplitude *= persistence;
            frequency *= lacunarity;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }
}
