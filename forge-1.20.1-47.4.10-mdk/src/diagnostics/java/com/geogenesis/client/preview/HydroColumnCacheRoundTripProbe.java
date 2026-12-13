package com.geogenesis.client.preview;

import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Locale;
import java.util.Objects;

/**
 * 水文雕刻列磁盘缓存的往返守门：
 * A 地形冷算并落盘，B 地形同种子/参数重新打开缓存读取，逐字段对比 Cell。
 *
 * <p>缓存只改变时序，不改变任何值。任一字段不一致 / B 未命中（耗时仍为冷启动级）
 * 即 FAIL（非零退出）。</p>
 *
 * <p>用法：{@code gradlew runHydroColumnCacheRoundTripProbe
 * -Dgeogenesis.hydroCacheDir=build/hydro-cache-roundtrip}（用空目录保证 A 冷算）。</p>
 */
public final class HydroColumnCacheRoundTripProbe {
    private static final long SEED = 12345L;
    private static final int CX = 1406, CZ = -129;

    public static void main(String[] args) throws Exception {
        TerrainProbeConfig config = TerrainProbeConfig.openDefault();
        try (config) {
            var params = config.params();

            long t0 = System.nanoTime();
            Cell[] cold = cells(params);
            long coldMs = (System.nanoTime() - t0) / 1_000_000L;

            long t1 = System.nanoTime();
            Cell[] warm = cells(params);
            long warmMs = (System.nanoTime() - t1) / 1_000_000L;

            int mismatch = 0;
            String first = "-";
            for (int i = 0; i < cold.length; i++) {
                String diff = diff(cold[i], warm[i]);
                if (diff != null) {
                    mismatch++;
                    if (first.equals("-")) first = "cell " + i + ": " + diff;
                }
            }
            System.out.printf(Locale.ROOT,
                    "seed=%d chunk=%d,%d cells=%d coldMs=%d warmMs=%d%n"
                            + "mismatch=%d first=%s%n", SEED, CX, CZ, cold.length,
                    coldMs, warmMs, mismatch, first);
            boolean warmLooksCached = warmMs < Math.max(5_000L, coldMs / 4);
            if (mismatch != 0 || !warmLooksCached) {
                System.out.println("HYDRO COLUMN CACHE ROUNDTRIP FAIL");
                System.exit(2);
            }
            System.out.println("HYDRO COLUMN CACHE ROUNDTRIP PASS");
        }
    }

    private static Cell[] cells(TerrainParams params) {
        CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
        GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
        terrain.seed(SEED);
        terrain.enableHydrologyDiskCache();
        return terrain.getChunkCells(CX, CZ);
    }

    private static String diff(Cell a, Cell b) {
        if (bits(a.e) != bits(b.e)) return "e";
        if (bits(a.height) != bits(b.height)) return "height";
        if (bits(a.temperature) != bits(b.temperature)) return "temperature";
        if (bits(a.humidity) != bits(b.humidity)) return "humidity";
        if (bits(a.precipitation) != bits(b.precipitation)) return "precipitation";
        if (bits(a.snowLineE) != bits(b.snowLineE)) return "snowLineE";
        if (a.terrainType != b.terrainType) return "terrainType";
        if (a.biomeType != b.biomeType) return "biomeType";
        if (a.lakeMask != b.lakeMask) return "lakeMask";
        if (a.isSnow != b.isSnow) return "isSnow";
        if (a.riverType != b.riverType) return "riverType";
        if (bits(a.riverSurfaceY) != bits(b.riverSurfaceY)) return "riverSurfaceY";
        if (bits(a.riverLipY) != bits(b.riverLipY)) return "riverLipY";
        if (a.rockTypeId != b.rockTypeId) return "rockTypeId";
        if (a.rockLayer != b.rockLayer) return "rockLayer";
        if (!Objects.equals(a.material, b.material)) return "material";
        if (!Objects.equals(a.climate, b.climate)) return "climate";
        if (!java.util.Arrays.equals(a.typeWeights, b.typeWeights)) return "typeWeights";
        return null;
    }

    private static long bits(double v) {
        return Double.doubleToRawLongBits(v);
    }

    private static long bits(float v) {
        return Float.floatToRawIntBits(v);
    }
}
