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
                TerrainParams.defaults().coastlineWarpAmp(), TerrainParams.defaults().coastlineWarpScale(),
                TerrainParams.defaults().coastlineWarpOctaves(), TerrainParams.defaults().coastlineWarpLacunarity(),
                TerrainParams.defaults().coastlineWarpPersistence(), TerrainParams.defaults().latitudeScale(),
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
        // ★ v2 新口径（2026-12-16）：陆地斜率按 512 世界预算，自然峰顶 300+ 格。
        pass &= check(close(curve.heightFromE(-0.2), oldCurve.heightFromE(-0.2)),
                "v2 ordinary sea slope equals legacy");
        double v2Slope = (512 - 63) * TerrainParams.defaults().peakHeightFraction()
                * TerrainParams.defaults().verticalScale();
        pass &= check(close(curve.heightFromE(0.5), 63 + 0.5 * v2Slope),
                "v2 land slope uses the 512 world budget");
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

        System.out.println(pass ? "PASS HeightProfileProbe" : "FAIL HeightProfileProbe");
        System.exit(pass ? 0 : 1);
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
