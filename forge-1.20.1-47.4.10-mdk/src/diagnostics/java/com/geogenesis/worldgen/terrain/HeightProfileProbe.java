package com.geogenesis.worldgen.terrain;

/** Pure-Java contract check for persisted vertical profiles and their height mapping. */
public final class HeightProfileProbe {
    public static void main(String[] args) {
        boolean pass = true;
        HeightProfile legacy = HeightProfile.fromId("legacy-320");
        HeightProfile v2 = HeightProfile.fromId("v2-512");
        HeightCurve oldCurve = new HeightCurve(TerrainParams.defaults(), legacy);
        HeightCurve curve = new HeightCurve(TerrainParams.defaults(), v2);

        pass &= check(legacy.worldMinY() == -64 && legacy.worldMaxY() == 320,
                "legacy world bounds unchanged");
        var customLegacyParams = new TerrainParams(
                TerrainParams.defaults().continentScale(), TerrainParams.defaults().continentWarp(),
                TerrainParams.defaults().continentFbmOctaves(), TerrainParams.defaults().continentFbmLacunarity(),
                TerrainParams.defaults().continentFbmPersistence(), TerrainParams.defaults().continentThreshold(),
                TerrainParams.defaults().continentBias(), TerrainParams.defaults().deepOceanLoc(),
                TerrainParams.defaults().shelfLoc(), TerrainParams.defaults().shallowLoc(),
                TerrainParams.defaults().coastLoc(), TerrainParams.defaults().deepOceanDepth(),
                TerrainParams.defaults().shelfDepth(), TerrainParams.defaults().shallowDepth(),
                TerrainParams.defaults().deepOceanDeriv(), TerrainParams.defaults().shelfDeriv(),
                TerrainParams.defaults().shallowDeriv(), TerrainParams.defaults().coastDeriv(),
                TerrainParams.defaults().oceanFadeStart(), TerrainParams.defaults().landRampEnd(),
                TerrainParams.defaults().seabedDetail(), TerrainParams.defaults().oceanDepthFactor(),
                TerrainParams.defaults().basinBase(), TerrainParams.defaults().beltReliefAmp(),
                TerrainParams.defaults().snowLatitudeInfluence(), TerrainParams.defaults().snowHumidityInfluence(),
                TerrainParams.defaults().horizontalScale(), 70, TerrainParams.defaults().snowLine(),
                TerrainParams.defaults().minY(), TerrainParams.defaults().maxY(),
                TerrainParams.defaults().peakHeightFraction(), TerrainParams.defaults().mountainCap(),
                TerrainParams.defaults().verticalScale(), TerrainParams.defaults().cAffinityStrength(),
                TerrainParams.defaults().latitudeScale(),
                TerrainParams.defaults().tempWarpScale(), TerrainParams.defaults().humidityScale(),
                TerrainParams.defaults().climateRegionSize());
        pass &= check(close(new HeightCurve(customLegacyParams, -64, 320).seaLevelY(), 70),
                "legacy custom sea level remains parameter-driven");
        pass &= check(v2.worldMinY() == -64 && v2.worldMaxY() == 512,
                "v2 build bounds are [-64,512)");
        pass &= check(v2.surfaceMinY() == 20 && v2.seaLevelY() == 63 && v2.surfaceMaxY() == 496,
                "v2 natural surface bounds are 20/63/496");
        pass &= check(close(curve.heightFromE(0), 63), "e=0 maps to sea level");
        pass &= check(close(curve.heightFromE(-1), 20), "e=-1 maps to seabed floor");
        pass &= check(close(oldCurve.heightFromE(-1), -64), "legacy negative endpoint unchanged");
        double legacyPeak = 63 + Math.min(1.0, 1.0 * TerrainParams.defaults().verticalScale())
                * (320 - 63) * TerrainParams.defaults().peakHeightFraction();
        pass &= check(close(oldCurve.heightFromE(1), legacyPeak),
                "legacy peak mapping unchanged");
        // ★ 2026-12-23（P0）：海岸斜率改为 ±0.12e 的连续积分，不再要求 e=-0.2 与
        //   legacy 线性逐位相等；约束改为「远离海岸的深海斜率 = legacy 127 格/e，
        //   过渡带只增加水深、不把深海压到地板」。
        double seaSlope = v2.seaLevelY() - (-64.0); // legacy 海侧参考 = 127 格/e
        pass &= check(close(slopeAt(curve, -0.2), seaSlope),
                "v2 far-sea slope equals legacy 127 blocks/e");
        pass &= check(curve.heightFromE(-0.2) > 20.0
                        && curve.heightFromE(-0.2) < oldCurve.heightFromE(-0.2),
                "v2 coast transition only adds depth (far sea above floor)");
        double v2Slope = (512 - 63) * TerrainParams.defaults().peakHeightFraction()
                * TerrainParams.defaults().verticalScale();
        pass &= check(Math.abs(slopeAt(curve, 0.8) - v2Slope) < 1.0e-6,
                "v2 high land slope uses the 512 world budget");
        pass &= check(curve.heightFromE(0.88) > 400.0,
                "v2 natural peak (e=0.88) is above Y=400");
        pass &= check(curve.heightFromE(3) > 490 && curve.heightFromE(3) < 496,
                "v2 high land converges to natural peak ceiling");
        pass &= check(curve.heightFromE(12) > 495.9 && curve.heightFromE(12) <= 496,
                "v2 natural peak ceiling never exceeded");

        double previous = Double.NEGATIVE_INFINITY;
        for (int i = 0; i <= 2000; i++) {
            double e = -1.0 + i / 400.0;   // [−1, 4]
            double y = curve.heightFromE(e);
            pass &= check(Double.isFinite(y), "finite mapping at e=" + e);
            pass &= check(y + 1e-9 >= previous, "monotone mapping at e=" + e);
            pass &= check(y >= 20.0 - 1e-9 && y <= 496.0 + 1e-9, "surface envelope at e=" + e);
            // 渐近段（贴近上界 0.1 格内）反解饱和到 naturalTopE，不做往返比对。
            if (y < 495.9) {
                pass &= check(close(curve.heightFromE(curve.eFromHeightF(y)), y),
                        "round trip at e=" + e);
            }
            previous = y;
        }
        pass &= check(curve.clampNaturalSurface(0) == 20, "clamps below seabed to 20");
        pass &= check(curve.clampNaturalSurface(512) == 496, "clamps above natural peak to 496");

        // 自定义 HeightProfile 派生：默认值逐位保持，自定义海平面/世界底跟随 profile。
        pass &= check(Double.doubleToRawLongBits(TerrainScale.v2OceanFloorE(v2))
                        == Double.doubleToRawLongBits(TerrainScale.V2_OCEAN_FLOOR_E),
                "default v2 ocean floor bit-identical");
        pass &= check(close(TerrainScale.seaSlopeBlocksPerE(v2), 127.0),
                "default v2 sea slope 127 blocks/e");
        HeightProfile custom = HeightProfile.custom(-64, 512, 80, 37, 496);
        HeightCurve customCurve = new HeightCurve(TerrainParams.defaults(), custom);
        pass &= check(close(TerrainScale.seaSlopeBlocksPerE(custom), 144.0),
                "custom sea slope = seaLevel - worldMin");
        pass &= check(close(TerrainScale.v2OceanFloorE(custom), -(80.0 - 37.0) / 144.0),
                "custom ocean floor derived from profile");
        pass &= check(close(slopeAt(customCurve, -0.2), 144.0),
                "custom far-sea slope uses profile 144 blocks/e");
        pass &= check(customCurve.heightFromE(TerrainScale.v2OceanFloorE(custom)) >= 37.0 - 1e-9
                        && customCurve.heightFromE(TerrainScale.v2OceanFloorE(custom)) <= 41.0,
                "custom floor maps near custom seabed min");
        pass &= check(customCurve.heightFromE(-2.0) >= 37.0 - 1e-9 && customCurve.heightFromE(-2.0) <= 496.0,
                "custom deep e never below custom seabed");
        pass &= check(close(customCurve.heightFromE(0), 80.0), "custom e=0 maps to custom sea level");

        // 自定义剖面的生产采样窗口：finite、落在自定义自然地表包络内、海陆均存在。
        var customSampler = new com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler(
                12345L, TerrainParams.defaults(), custom);
        int customLand = 0, customSea = 0;
        for (int iz = -7; iz <= 7; iz++) {
            for (int ix = -7; ix <= 7; ix++) {
                double e = customSampler.sampleE(ix * 4000.0, iz * 4000.0);
                double y = customCurve.heightFromE(e);
                pass &= check(Double.isFinite(e) && Double.isFinite(y),
                        "custom production sample finite at " + ix + "," + iz);
                pass &= check(y >= 37.0 - 1e-9 && y <= 496.0 + 1e-9,
                        "custom production height within custom surface envelope");
                if (e >= 0.0) customLand++; else customSea++;
            }
        }
        pass &= check(customLand > 0 && customSea > 0,
                "custom production window has both land and sea");

        System.out.println(pass ? "PASS HeightProfileProbe" : "FAIL HeightProfileProbe");
        System.exit(pass ? 0 : 1);
    }

    private static double slopeAt(HeightCurve curve, double e) {
        double h = 1.0e-5;
        return (curve.heightFromE(e + h) - curve.heightFromE(e - h)) / (2.0 * h);
    }

    private static boolean close(double a, double b) {
        return Math.abs(a - b) <= 1e-9;
    }

    private static boolean check(boolean condition, String label) {
        if (!condition) System.err.println("FAIL: " + label);
        return condition;
    }

    private HeightProfileProbe() { }
}
