package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Endless continental crust as a pure point function: cores are scattered by a continuous random
 * process, not one group per renderer tile.
 *
 * <p><b>Two-level seeding.</b> One continent group is seeded per {@link #GROUP_CELL}-block region at
 * a random position inside that region, so continent positions never align to any tile. Inside the
 * group, {@link #CORE_COUNT_MIN}–{@link #CORE_COUNT_MAX} cores sit within {@link #CORE_SPREAD}
 * blocks of the group centre — the reference's six cores inside a 100° cap — so neighbouring cores
 * overlap and build a compound continent instead of a lone circle.</p>
 *
 * <p><b>Reference structure preserved.</b> {@code s = (r − d)/r} per core, a strait cut wherever a
 * different group's influence comes close, 0.32 domain warp before distance is measured, and
 * six-octave coast noise. The group relation is deterministic (same group cell, or a pair hash for
 * cores near each other), which keeps the whole thing a point function.</p>
 */
public final class V2InfiniteCrustField {
    /** One reference degree in blocks, kept for the uplift stage's degree-based widths. */
    public static final double BLOCKS_PER_DEGREE = 4_000.0 / 360.0;

    /** One continent group is seeded per region of this size, at a random position inside it. */
    private static final double GROUP_CELL = 2_500.0;
    /** Enough regions around the sample to see every core whose cap can reach it. */
    private static final int GROUP_SEARCH_RADIUS = 2;
    private static final int CORE_COUNT_MIN = 5;
    private static final int CORE_COUNT_MAX = 7;
    /** Reference core spread: 100°, at the Minecraft continent scale. */
    private static final double CORE_SPREAD = 100.0 * BLOCKS_PER_DEGREE;
    /** Reference minimum separation: 13 + 6/√K degrees. */
    private static final double MIN_CORE_SEPARATION = (13.0 + 6.0 / Math.sqrt(6.0))
            * BLOCKS_PER_DEGREE;
    /** Reference group merge distance: 32°. */
    private static final double MERGE_DISTANCE = 32.0 * BLOCKS_PER_DEGREE;
    private static final double MERGE_PROBABILITY = 0.30;
    /** Target land fraction and the reference cap radius, tuned so land lands near 35%. */
    private static final double LAND_TARGET = 0.45;
    private static final double CORE_RADIUS = 400.0;
    private static final double BASE_CORE_AREA = Math.PI * CORE_RADIUS * CORE_RADIUS;
    /** Reference coast noise: 0.36 amplitude, ~140°, 6 octaves. */
    private static final double COAST_AMPLITUDE = 0.36;
    private static final double COAST_WAVELENGTH = 140.0 * BLOCKS_PER_DEGREE;
    private static final int COAST_OCTAVES = 6;
    /** Reference strait: depth 0.85, width 0.16. */
    private static final double CHANNEL_DEPTH = 0.85;
    private static final double CHANNEL_WIDTH = 0.16;
    /** Reference domain warp: 0.32 of a four-octave noise. */
    private static final double WARP_AMPLITUDE = 0.32 * 100.0 * BLOCKS_PER_DEGREE;
    private static final double WARP_WAVELENGTH = COAST_WAVELENGTH;
    private static final double SEA_VALUE = 0.008;
    private static final double CALIBRATION_SHARE = 0.97;
    private static final int CACHE_LIMIT = 4096;

    /** A core with its group identity (needed for the deterministic group relation). */
    private record Core(double x, double z, double radius, long groupX, long groupZ) {
    }

    private final ConcurrentHashMap<Long, List<Core>> groupCache = new ConcurrentHashMap<>();
    private final V2ReferencePlanet.Simplex3 coastNoise;
    private final V2ReferencePlanet.Simplex3 warpX;
    private final V2ReferencePlanet.Simplex3 warpZ;
    private volatile Double globalShift;

    public V2InfiniteCrustField(long worldSeed) {
        coastNoise = new V2ReferencePlanet.Simplex3(worldSeed + 14);
        warpX = new V2ReferencePlanet.Simplex3(worldSeed + 11);
        warpZ = new V2ReferencePlanet.Simplex3(worldSeed + 13);
    }

    public double crust(double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
        return smooth(-0.3, 0.3, rawCrust(xBlocks, zBlocks) - shift());
    }

    private double rawCrust(double xBlocks, double zBlocks) {
        // Reference plate stage: the sample point is bent before core distance is measured.
        double wx = xBlocks + WARP_AMPLITUDE * fbm3(warpX, xBlocks / WARP_WAVELENGTH,
                zBlocks / WARP_WAVELENGTH, 0.0, 4, 2.0, 0.5);
        double wz = zBlocks + WARP_AMPLITUDE * fbm3(warpZ, xBlocks / WARP_WAVELENGTH,
                zBlocks / WARP_WAVELENGTH, 0.0, 4, 2.0, 0.5);

        long baseX = (long) Math.floor(wx / GROUP_CELL);
        long baseZ = (long) Math.floor(wz / GROUP_CELL);
        double best = -9.0;
        Core bestCore = null;
        for (long gz = baseZ - GROUP_SEARCH_RADIUS; gz <= baseZ + GROUP_SEARCH_RADIUS; gz++) {
            for (long gx = baseX - GROUP_SEARCH_RADIUS; gx <= baseX + GROUP_SEARCH_RADIUS; gx++) {
                for (Core core : coresOfGroup(gx, gz)) {
                    double s = (core.radius() - Math.hypot(wx - core.x(), wz - core.z()))
                            / core.radius();
                    if (s > best) {
                        best = s;
                        bestCore = core;
                    }
                }
            }
        }
        double second = -9.0;
        if (bestCore != null) {
            for (long gz = baseZ - GROUP_SEARCH_RADIUS; gz <= baseZ + GROUP_SEARCH_RADIUS; gz++) {
                for (long gx = baseX - GROUP_SEARCH_RADIUS; gx <= baseX + GROUP_SEARCH_RADIUS; gx++) {
                    for (Core core : coresOfGroup(gx, gz)) {
                        if (sameGroup(bestCore, core)) continue;
                        double s = (core.radius() - Math.hypot(wx - core.x(), wz - core.z()))
                                / core.radius();
                        if (s > second) second = s;
                    }
                }
            }
        }

        double v = best + COAST_AMPLITUDE
                * fbm3(coastNoise, xBlocks / COAST_WAVELENGTH, zBlocks / COAST_WAVELENGTH,
                0.0, COAST_OCTAVES, 2.1, 0.55);
        if (second > -0.8) {
            v -= CHANNEL_DEPTH * (1.0 - smooth(0.0, CHANNEL_WIDTH, best - second));
        }
        return v;
    }

    /** Cores in one group cell are same-group; nearby cores in different cells merge by hash. */
    private static boolean sameGroup(Core a, Core b) {
        if (a.groupX() == b.groupX() && a.groupZ() == b.groupZ()) return true;
        if (Math.hypot(a.x() - b.x(), a.z() - b.z()) >= MERGE_DISTANCE) return false;
        long pair = mix64(mix64(a.groupX() * 0x9E3779B97F4A7C15L ^ a.groupZ() * 0xC2B2AE3D27D4EB4FL)
                ^ mix64(b.groupX() * 0x9E3779B97F4A7C15L ^ b.groupZ() * 0xC2B2AE3D27D4EB4FL));
        return unit(pair) < MERGE_PROBABILITY;
    }

    /** Cores belonging to one group cell, cached by cell coordinates. */
    private List<Core> coresOfGroup(long groupX, long groupZ) {
        long key = mix64(groupX * 0x9E3779B97F4A7C15L ^ groupZ * 0xC2B2AE3D27D4EB4FL);
        List<Core> cached = groupCache.get(key);
        if (cached != null) return cached;
        List<Core> built = buildGroupCores(groupX, groupZ);
        if (groupCache.size() >= CACHE_LIMIT) groupCache.clear();
        groupCache.put(key, built);
        return built;
    }

    private List<Core> buildGroupCores(long groupX, long groupZ) {
        long state = mix64(groupX * 0x9E3779B97F4A7C15L ^ groupZ * 0xC2B2AE3D27D4EB4FL);
        V2ReferencePlanet.Mulberry32 random = new V2ReferencePlanet.Mulberry32(state);
        // The group centre sits anywhere inside the cell, so continent positions are not aligned
        // to any renderer tile.
        double centreX = (groupX + random.next()) * GROUP_CELL;
        double centreZ = (groupZ + random.next()) * GROUP_CELL;
        int count = CORE_COUNT_MIN
                + (int) (random.next() * (CORE_COUNT_MAX - CORE_COUNT_MIN + 1));
        List<Core> cores = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double angle = random.next() * Math.PI * 2.0;
            double radiusFromCentre = CORE_SPREAD * Math.sqrt(random.next());
            double x = centreX + Math.cos(angle) * radiusFromCentre;
            double z = centreZ + Math.sin(angle) * radiusFromCentre;
            double share = 0.4 + 1.2 * random.next();
            double radius = Math.sqrt(BASE_CORE_AREA * share / Math.PI);
            boolean clear = true;
            for (Core other : cores) {
                if (Math.hypot(other.x() - x, other.z() - z) < MIN_CORE_SEPARATION) {
                    clear = false;
                    break;
                }
            }
            if (!clear) continue;
            cores.add(new Core(x, z, radius, groupX, groupZ));
        }
        return cores;
    }

    /** Calibrated sea-level shift, computed once from a whole-map sample and reused everywhere. */
    private double shift() {
        Double existing = globalShift;
        if (existing != null) return existing;
        synchronized (this) {
            if (globalShift != null) return globalShift;
            int width = 512;
            int height = 256;
            double[] values = new double[width * height];
            double total = 0.0;
            int index = 0;
            double spanX = 16_000.0;
            double spanZ = 8_000.0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    double sx = (x + 0.5) / width * spanX - spanX * 0.5;
                    double sz = (y + 0.5) / height * spanZ - spanZ * 0.5;
                    values[index++] = rawCrust(sx, sz);
                    total += 1.0;
                }
            }
            Integer[] order = new Integer[values.length];
            for (int i = 0; i < order.length; i++) order[i] = i;
            final double[] sortable = values;
            Arrays.sort(order, (a, b) -> Double.compare(sortable[b], sortable[a]));
            double acc = 0.0;
            double quantile = values[order[0]];
            for (int i : order) {
                acc += 1.0;
                quantile = values[i];
                if (acc >= total * LAND_TARGET * CALIBRATION_SHARE) break;
            }
            double computed = quantile - SEA_VALUE;
            globalShift = computed;
            return computed;
        }
    }

    private static double fbm3(V2ReferencePlanet.Simplex3 noise, double x, double y, double z,
                               int octaves, double lacunarity, double persistence) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise.noise(x * frequency, y * frequency, z * frequency);
            norm += amplitude;
            amplitude *= persistence;
            frequency *= lacunarity;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double unit(long state) {
        return (mix64(state) >>> 11) / 9007199254740992.0;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }
}
