package com.geogenesis.worldgen.terrain.v2;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Endless terrain with the reference's full post-processing restored at tile scale.
 *
 * <p>The point-function sampler ({@link V2InfiniteTerrain}) gives the large-scale shape, but the
 * reference's erosion, coastal landforms, speck removal, enclosed-sea filling and shelf are
 * whole-field passes and cannot be evaluated at a single point. The existing world generator
 * already handles erosion this way — a bounded tile around the player, cached — so this class does
 * the same: each {@link #TILE_WIDTH}×{@link #TILE_HEIGHT} tile is sampled onto a 512×256 grid, run
 * through the reference's own {@link V2ReferenceErosion} and {@link V2ReferenceCoastal}, and cached.
 * Sampling then reads the corrected grid bilinearly.</p>
 *
 * <p>Continents themselves are still placed by the point function and are not aligned to these
 * tiles; the tile is only the granularity of the global passes, exactly like the production
 * generator's erosion tile.</p>
 */
public final class V2InfiniteTileTerrain {
    /** Tile size for the post-processing passes, at the Minecraft continent scale. */
    public static final double TILE_WIDTH = 4_000.0;
    public static final double TILE_HEIGHT = 2_000.0;
    /** Fixed post-processing grid per tile; the same 512×256 the reference uses for a whole planet. */
    public static final int GRID_WIDTH = 512;
    public static final int GRID_HEIGHT = 256;
    /** Halo around the owner tile so erosion and BFS see across the seam. */
    private static final int HALO_CELLS = 8;
    private static final int CACHE_LIMIT = 24;

    private final long worldSeed;
    private final V2InfiniteTerrain terrain;
    private final ConcurrentHashMap<Long, Tile> cache = new ConcurrentHashMap<>();
    /** One global height map, shared by every tile so seam-crossing heights stay continuous. */
    private final float[] heightMap = new float[1401];
    private static final int HEIGHT_BINS = 1400;

    /** One processed tile: its owner grid plus the halo it was computed with. */
    private record Tile(int paddedWidth, int paddedHeight, int haloCells, float[] elevation,
                        double blocksPerCellX, double blocksPerCellZ, double originX, double originZ) {
        double heightAt(double xBlocks, double zBlocks) {
            double gx = (xBlocks - originX) / blocksPerCellX;
            double gz = (zBlocks - originZ) / blocksPerCellZ;
            int x0 = (int) Math.floor(gx);
            int z0 = (int) Math.floor(gz);
            double tx = gx - x0;
            double tz = gz - z0;
            int xa = Math.max(0, Math.min(paddedWidth - 1, x0));
            int xb = Math.max(0, Math.min(paddedWidth - 1, x0 + 1));
            int za = Math.max(0, Math.min(paddedHeight - 1, z0));
            int zb = Math.max(0, Math.min(paddedHeight - 1, z0 + 1));
            double v00 = elevation[za * paddedWidth + xa];
            double v10 = elevation[za * paddedWidth + xb];
            double v01 = elevation[zb * paddedWidth + xa];
            double v11 = elevation[zb * paddedWidth + xb];
            return (v00 * (1 - tx) + v10 * tx) * (1 - tz) + (v01 * (1 - tx) + v11 * tx) * tz;
        }
    }

    public V2InfiniteTileTerrain(long worldSeed) {
        this.worldSeed = worldSeed;
        this.terrain = new V2InfiniteTerrain(worldSeed);
        calibrateHeightMap();
    }

    /** Unified-skeleton constructor: caller supplies the production plate field and unit scale. */
    public V2InfiniteTileTerrain(long worldSeed, com.geogenesis.worldgen.terrain.TectonicField tectonic,
                                 double horizontalScale) {
        this(worldSeed, tectonic, horizontalScale, V2InfiniteCrustField.DEFAULT_CONTINENT_GRID);
    }

    /**
     * @param continentGridBlocks 陆核格距（块），透传给 {@link V2InfiniteTerrain}。
     *                            默认 {@link V2InfiniteCrustField#DEFAULT_CONTINENT_GRID}。
     */
    public V2InfiniteTileTerrain(long worldSeed, com.geogenesis.worldgen.terrain.TectonicField tectonic,
                                 double horizontalScale, double continentGridBlocks) {
        this(worldSeed, tectonic, horizontalScale, continentGridBlocks,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
    }

    /**
     * @param driftBlocks 古陆场按板块速度漂移的量（格/单位速度）。0 = 关闭漂移。
     */
    public V2InfiniteTileTerrain(long worldSeed, com.geogenesis.worldgen.terrain.TectonicField tectonic,
                                 double horizontalScale, double continentGridBlocks, double driftBlocks) {
        this(worldSeed, tectonic, horizontalScale, continentGridBlocks, driftBlocks, 1.0);
    }

    /** @param feedbackStrength 构造反馈倍率；0 = 关闭（仅漂移）。 */
    public V2InfiniteTileTerrain(long worldSeed, com.geogenesis.worldgen.terrain.TectonicField tectonic,
                                 double horizontalScale, double continentGridBlocks, double driftBlocks,
                                 double feedbackStrength) {
        this.worldSeed = worldSeed;
        this.terrain = new V2InfiniteTerrain(worldSeed, tectonic, horizontalScale,
                continentGridBlocks, driftBlocks, feedbackStrength);
        calibrateHeightMap();
    }

    /** Height in metres at any block position, with erosion and coastal landforms applied. */
    public double height(double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
        long tileX = (long) Math.floor(xBlocks / TILE_WIDTH);
        long tileZ = (long) Math.floor(zBlocks / TILE_HEIGHT);
        Tile tile = cache.get(key(tileX, tileZ));
        if (tile == null) {
            tile = buildTile(tileX, tileZ);
            if (cache.size() >= CACHE_LIMIT) cache.clear();
            cache.put(key(tileX, tileZ), tile);
        }
        return tile.heightAt(xBlocks, zBlocks);
    }

    /**
     * 诊断专用：绕过 tile 后处理，直接给点函数高度（米）。
     *
     * <p>用于把"tile 后处理造成的异常"和"点函数本身的形态"分开判断。
     * 只读、无副作用，不参与生产路径。</p>
     */
    public double pointHeightForDiagnostics(double xBlocks, double zBlocks) {
        return terrain.height(xBlocks, zBlocks);
    }

    /**
     * Tile cache key: <b>collision-free</b> pack of (tileX, tileZ).
     *
     * <h2>★ 2026-12-03 修「矩形恒定色块」的真因</h2>
     *
     * <p>旧实现是 {@code tileX * GOLDEN ^ tileZ * PRIME} —— 一个 64 位 hash。
     * hash 会<b>碰撞</b>：不同 tile 得到同一个 key 时，{@code cache.get()} 会返回
     * <b>另一个 tile</b>。实测 (tileX=−1, tileZ=1) 与 (0, −1) 撞到同一个 key，
     * 于是世界坐标 (−3690, 2110) 被拿去查 origin=(3937, −2062) 的 tile，
     * 格坐标算出 gx=−976（远超 [0,528)），被 clamp 到边缘格，返回一个恒定值。
     * 整块区域因此渲染成纯色矩形。</p>
     *
     * <p><b>修法</b>：32+32 位无损打包。tile 索引在 ±2^31 内唯一，不碰撞。</p>
     */
    private static long key(long tileX, long tileZ) {
        return (tileX << 32) ^ (tileZ & 0xFFFFFFFFL);
    }

    /**
     * Builds the one height map every tile shares: sample the point-function terrain over a large
     * window, collect the land-height histogram, and map each 10 m band to the reference's
     * terrestrial percentile profile (lowland / hill / mountain proportions).
     *
     * <h2>★ 2026-12-03 修平顶色块：空档必须插值，不能保持常数</h2>
     *
     * <p><b>症状</b>：{@code runV2ChosenScaleTilePreview} 的 relief.png 上出现整块纯色方块
     * （实测 (102,153,79) ≈ 228 m，即 LAND_LOW→LAND_MID 之间一个固定色）。</p>
     *
     * <p><b>机理</b>：本方法用 128×64 个采样点统计直方图，每桶 10 m。若某个 10 m 桶
     * <b>一个样本也没有</b>，累计占比 {@code acc} 在该桶不增加 ⇒ {@code heightMap[k]} 与
     * {@code heightMap[k-1]} <b>完全相等</b> ⇒ 原始高度落在该桶内的所有格子被映射成
     * <b>同一个高度</b> ⇒ 画出来就是一块纯色。旧实现靠"点函数高度分布较散"碰巧没暴露；
     * Stage 2 换成连续场后高度分布更集中，空档变多，色块就显形了。</p>
     *
     * <p><b>修法</b>：先按累计占比算出"每个非空桶的映射值"，再对<b>空档区间做线性插值</b>
     * 填充。这样 {@code heightMap} 全局严格单调（除非整个输入高度域本来就是平的），
     * 任何高度差都会保留成输出差 ⇒ 不可能再出现整块同色。</p>
     */
    private void calibrateHeightMap() {
        int width = 128;
        int height = 64;
        // 与 V2InfiniteCrustField.computeShift() 同口径（16000×8000），保持标定一致。
        double spanX = 16_000.0;
        double spanZ = 8_000.0;
        double[] histogram = new double[HEIGHT_BINS];
        double total = 0.0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double sx = (x + 0.5) / width * spanX - spanX * 0.5;
                double sz = (y + 0.5) / height * spanZ - spanZ * 0.5;
                double e = terrain.height(sx, sz);
                if (e <= 0) continue;
                int k = Math.min(HEIGHT_BINS - 1, (int) (e / 10.0));
                histogram[k] += 1.0;
                total += 1.0;
            }
        }
        if (total <= 0.0) {
            for (int k = 0; k <= HEIGHT_BINS; k++) heightMap[k] = k * 10.0f;
            return;
        }
        double[][] table = {{0, 0}, {0.1, 40}, {0.25, 150}, {0.5, 420},
                {0.75, 950}, {0.9, 1800}, {0.97, 3000}, {0.995, 4500}};

        // Pass 1: percentile mapping for every bucket that actually has samples.
        double[] mapped = new double[HEIGHT_BINS + 1];
        boolean[] populated = new boolean[HEIGHT_BINS + 1];
        double acc = 0.0;
        for (int k = 0; k <= HEIGHT_BINS; k++) {
            double p = Math.min(1.0, acc / total);
            int j = 1;
            while (j < table.length - 1 && table[j][0] < p) j++;
            double p0 = table[j - 1][0];
            double v0 = table[j - 1][1];
            double p1 = table[j][0];
            double v1 = table[j][1];
            mapped[k] = v0 + (v1 - v0) * (p1 > p0 ? (p - p0) / (p1 - p0) : 0.0);
            populated[k] = k < HEIGHT_BINS && histogram[k] > 0.0;
            if (k < HEIGHT_BINS) acc += histogram[k];
        }

        // Pass 2: span every empty run by linear interpolation between its bracketing
        // populated buckets, so a gap in the histogram can never flatten a height range.
        int k = 0;
        while (k <= HEIGHT_BINS) {
            if (populated[k]) {
                heightMap[k] = (float) mapped[k];
                k++;
                continue;
            }
            int start = k;
            while (k <= HEIGHT_BINS && !populated[k]) k++;
            int end = k;                       // exclusive; may be HEIGHT_BINS + 1
            double loV = start > 0 ? mapped[start - 1] : mapped[0];
            double hiV = end <= HEIGHT_BINS ? mapped[end] : mapped[HEIGHT_BINS];
            int span = end - start;
            for (int i = start; i < end; i++) {
                double t = span <= 0 ? 1.0 : (i - start + 1.0) / (span + 1.0);
                heightMap[i] = (float) (loV + (hiV - loV) * t);
            }
        }

        // Guarantee non-decreasing output even if a population spike inverted the table.
        for (int i = 1; i <= HEIGHT_BINS; i++) {
            if (heightMap[i] < heightMap[i - 1]) heightMap[i] = heightMap[i - 1];
        }
    }

    /**
     * Applies the shared land-height map. Only land is remapped; sea cells keep their depth.
     *
     * <p>The map is indexed by the <b>absolute</b> land height in metres, so a given height maps to
     * the same result on every tile — that is what keeps tile seams continuous. Cells whose height
     * is below the map's first land band stay untouched (previously they were clamped to +1 m,
     * which turned whole sea patches into land at tile edges).</p>
     */
    private void remapAbsolute(float[] elevation) {
        for (int i = 0; i < elevation.length; i++) {
            float e = elevation[i];
            if (e <= 0.0f) continue;
            double f = Math.min((double) HEIGHT_BINS, e / 10.0);
            int k = Math.min(HEIGHT_BINS - 1, (int) f);
            double t = f - k;
            double mapped = heightMap[k] + (heightMap[k + 1] - heightMap[k]) * t;
            // Never raise sea to land or land to sea: keep the sign of the original height.
            elevation[i] = (float) Math.max(0.5, mapped);
        }
    }

    private Tile buildTile(long tileX, long tileZ) {
        int ownerWidth = GRID_WIDTH;
        int ownerHeight = GRID_HEIGHT;
        int paddedWidth = ownerWidth + HALO_CELLS * 2;
        int paddedHeight = ownerHeight + HALO_CELLS * 2;
        double cellBlocksX = TILE_WIDTH / ownerWidth;
        double cellBlocksZ = TILE_HEIGHT / ownerHeight;
        double originX = tileX * TILE_WIDTH - HALO_CELLS * cellBlocksX;
        double originZ = tileZ * TILE_HEIGHT - HALO_CELLS * cellBlocksZ;

        float[] elevation = new float[paddedWidth * paddedHeight];
        long tileSeed = key(tileX, tileZ) ^ worldSeed;
        int index = 0;
        for (int gz = 0; gz < paddedHeight; gz++) {
            for (int gx = 0; gx < paddedWidth; gx++) {
                double x = originX + (gx + 0.5) * cellBlocksX;
                double z = originZ + (gz + 0.5) * cellBlocksZ;
                elevation[index++] = (float) terrain.height(x, z);
            }
        }

        // Reference post-processing, in the reference's order. The passes see the padded grid, so
        // erosion and coastal work cross the tile seam; only the owner area is sampled afterwards.
        long cells = (long) paddedWidth * paddedHeight;
        int drops = (int) Math.min(560_000L, Math.round(cells * 0.17));
        if (!"false".equals(System.getProperty("geogenesis.v2Erosion"))) {
            V2ReferenceErosion.erode(elevation, paddedWidth, paddedHeight, drops,
                    new V2ReferencePlanet.Mulberry32(tileSeed + 99), HALO_CELLS, paddedHeight - HALO_CELLS);
        }
        // Reference order: erosion → land-height percentile remap → speck removal → enclosed seas
        // → coastal landforms → shelf → extreme-height compression. The remap uses one global
        // table so adjacent tiles map the same height to the same result and the seam stays smooth.
        remapAbsolute(elevation);
        if (!"false".equals(System.getProperty("geogenesis.v2InlandSeas"))) {
            V2ReferenceCoastal.fillInlandSeas(elevation, paddedWidth, paddedHeight);
        }
        V2ReferenceCoastal.carveCoastalLandforms(elevation, paddedWidth, paddedHeight, 1, tileSeed);
        V2ReferenceCoastal.applyNearShoreShelf(elevation, paddedWidth, paddedHeight);
        // ★ 2026-12-03 阶段 2：碎屑清理挪到「海岸地貌雕刻」之后。
        //   旧顺序是先清理再雕刻，而 carveCoastalLandforms 会再造出细小岛礁
        //   ⇒ 预览图上成片 1~2 像素的碎绿点。放到最后清一次才能真正去掉。
        //   阈值 12 格 ≈ 94×94 块（格距 7.8 块/格）。
        V2ReferenceCoastal.removeSpecks(elevation, paddedWidth, paddedHeight, 12);
        for (int i = 0; i < elevation.length; i++) {
            float e = elevation[i];
            if (e > 5500.0f) {
                elevation[i] = 5500.0f + (e - 5500.0f) * 0.35f;
            } else if (e < -7000.0f) {
                elevation[i] = -7000.0f + (e + 7000.0f) * 0.4f;
            }
        }

        return new Tile(paddedWidth, paddedHeight, HALO_CELLS, elevation,
                cellBlocksX, cellBlocksZ, originX, originZ);
    }
}
