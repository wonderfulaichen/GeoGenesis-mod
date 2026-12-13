package com.geogenesis.client.preview;

import com.geogenesis.client.preview.chunk.CellCache;
import com.geogenesis.client.preview.chunk.TerrainPool;
import com.geogenesis.client.preview.chunk.TerrainQueue;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Locale;

/**
 * 独立预览窗口与游戏内配置屏的<b>数据同源守门</b>。
 *
 * <p>独立窗口的新数据层 = {@link TerrainQueue}（内部 {@code ChunkWorkUnit}）→
 * {@code terrain.getChunkCells} → {@link CellCache}；游戏内精确档走同一条链。
 * 本探针不自己造采样：先让生产队列跑完，再把 {@link CellCache} 的 chunk 与
 * 直接调用 {@code getChunkCells} 的结果逐字段对拍。</p>
 *
 * <p>判据：{@code e / height / material / terrainType / lakeMask / riverType /
 * riverSurfaceY} 全部逐位一致；任一不一致 {@code System.exit(2)}。</p>
 *
 * <p>用法：{@code gradlew runPreviewSameSourceProbe --args="seed cx cz radius"}。</p>
 */
public final class PreviewSameSourceProbe {
    private static final int DEFAULT_CHUNKS = 2; // 每个方向 2 个 chunk（4×4）

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : 12345L;
        int cx = a.length >= 2 ? Integer.parseInt(a[1]) : 0;
        int cz = a.length >= 3 ? Integer.parseInt(a[2]) : 0;
        int n = a.length >= 4 ? Math.max(1, Math.min(8, Integer.parseInt(a[3]))) : DEFAULT_CHUNKS;

        TerrainParams params;
        try (var config = TerrainProbeConfig.openDefault()) {
            params = config.params();
            config.printSummary(seed);
        }

        CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
        GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
        terrain.seed(seed);
        terrain.enableHydrologyDiskCache(); // 同源探针也验证磁盘列缓存

        CellCache cache = new CellCache();
        TerrainPool pool = new TerrainPool(2);
        TerrainQueue queue = new TerrainQueue(cache, pool, terrain, 1, null);

        int blocksWide = n * 16;
        int originX = cx * 16;
        int originZ = cz * 16;
        System.out.printf("[same-source] warming %d chunk(s) at %d,%d (seed=%d)%n",
                n * n, originX, originZ, seed);
        long t0 = System.nanoTime();
        queue.queueGeneration(originX + blocksWide / 2, originZ + blocksWide / 2, blocksWide, blocksWide);
        pool.awaitAll();
        long ms = (System.nanoTime() - t0) / 1_000_000L;

        int chunks = 0, mismatched = 0, cells = 0;
        String firstMismatch = "-";
        for (int dx = 0; dx < n; dx++) {
            for (int dz = 0; dz < n; dz++) {
                int chunkX = cx + dx, chunkZ = cz + dz;
                Cell[] fromQueue = cache.get(chunkX, chunkZ);
                Cell[] direct = terrain.getChunkCells(chunkX, chunkZ);
                chunks++;
                if (fromQueue == null) {
                    mismatched++;
                    if (firstMismatch.equals("-")) firstMismatch = "chunk " + chunkX + "," + chunkZ + " missing in queue";
                    continue;
                }
                if (fromQueue.length != direct.length) {
                    mismatched++;
                    if (firstMismatch.equals("-")) firstMismatch = "chunk " + chunkX + "," + chunkZ + " length";
                    continue;
                }
                for (int i = 0; i < direct.length; i++) {
                    cells++;
                    Cell qc = fromQueue[i], dc = direct[i];
                    if (qc == null || dc == null) {
                        mismatched++;
                        if (firstMismatch.equals("-")) firstMismatch = "chunk " + chunkX + "," + chunkZ + " cell " + i + " null";
                        continue;
                    }
                    String diff = diff(qc, dc);
                    if (diff != null) {
                        mismatched++;
                        if (firstMismatch.equals("-")) {
                            firstMismatch = "chunk " + chunkX + "," + chunkZ + " cell " + i + ": " + diff;
                        }
                    }
                }
            }
        }

        long cacheKey = PreviewCacheKeys.of(params, terrain);
        String text = String.format(Locale.ROOT,
                "seed=%d window=%d,%d chunks=%d cells=%d elapsed=%dms%n"
                        + "cacheKey=%d schema=%d firstMismatch=%s%n"
                        + "PREVIEW SAME SOURCE %s%n",
                seed, originX, originZ, chunks, cells, ms,
                cacheKey, PreviewCacheKeys.SCHEMA_VERSION, firstMismatch,
                mismatched == 0 ? "PASS" : "FAIL (" + mismatched + ")");
        System.out.print(text);
        pool.shutdown();
        if (mismatched != 0) System.exit(2);
    }

    private static String diff(Cell a, Cell b) {
        if (Double.doubleToLongBits(a.e) != Double.doubleToLongBits(b.e)) return "e";
        if (Double.doubleToLongBits(a.height) != Double.doubleToLongBits(b.height)) return "height";
        if (a.material != b.material) return "material";
        if (a.terrainType != b.terrainType) return "terrainType";
        if (a.lakeMask != b.lakeMask) return "lakeMask";
        if (a.riverType != b.riverType) return "riverType";
        if (Double.doubleToLongBits(a.riverSurfaceY) != Double.doubleToLongBits(b.riverSurfaceY)) return "riverSurfaceY";
        return null;
    }
}
