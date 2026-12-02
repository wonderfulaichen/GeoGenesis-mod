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
        this.worldSeed = worldSeed;
        this.terrain = new V2InfiniteTerrain(worldSeed, tectonic, horizontalScale);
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

    private static long key(long tileX, long tileZ) {
        return tileX * 0x9E3779B97F4A7C15L ^ tileZ * 0xC2B2AE3D27D4EB4FL;
    }

    /**
     * Builds the one height map every tile shares: sample the point-function terrain over a large
     * window, collect the land-height histogram, and map each 10 m band to the reference's
     * terrestrial percentile profile (lowland / hill / mountain proportions).
     */
    private void calibrateHeightMap() {
        int width = 128;
        int height = 64;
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
        double[][] table = {{0, 0}, {0.1, 40}, {0.25, 150}, {0.5, 420},
                {0.75, 950}, {0.9, 1800}, {0.97, 3000}, {0.995, 4500}};
        if (total <= 0.0) {
            for (int k = 0; k <= HEIGHT_BINS; k++) heightMap[k] = k * 10.0f;
            return;
        }
        double acc = 0.0;
        for (int k = 0; k <= HEIGHT_BINS; k++) {
            double p = Math.min(1.0, acc / total);
            int j = 1;
            while (j < table.length - 1 && table[j][0] < p) j++;
            double p0 = table[j - 1][0];
            double v0 = table[j - 1][1];
            double p1 = table[j][0];
            double v1 = table[j][1];
            heightMap[k] = (float) (v0 + (v1 - v0) * (p1 > p0 ? (p - p0) / (p1 - p0) : 0.0));
            if (k < HEIGHT_BINS) acc += histogram[k];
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
        V2ReferenceCoastal.removeSpecks(elevation, paddedWidth, paddedHeight, 4);
        if (!"false".equals(System.getProperty("geogenesis.v2InlandSeas"))) {
            V2ReferenceCoastal.fillInlandSeas(elevation, paddedWidth, paddedHeight);
        }
        V2ReferenceCoastal.carveCoastalLandforms(elevation, paddedWidth, paddedHeight, 1, tileSeed);
        V2ReferenceCoastal.applyNearShoreShelf(elevation, paddedWidth, paddedHeight);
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
