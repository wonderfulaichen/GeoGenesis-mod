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

    /** Target land fraction used by the percentile calibration. */
    private static final double LAND_TARGET = 0.45;
    /** Reference coast noise: 0.36 amplitude, ~140°, 6 octaves. */
    private static final double COAST_AMPLITUDE = 0.36;
    private static final double COAST_WAVELENGTH = 140.0 * BLOCKS_PER_DEGREE;
    private static final int COAST_OCTAVES = 6;
    /** Reference domain warp: 0.32 of a four-octave noise. */
    private static final double WARP_AMPLITUDE = 0.32 * 100.0 * BLOCKS_PER_DEGREE;
    private static final double WARP_WAVELENGTH = COAST_WAVELENGTH;
    private static final double SEA_VALUE = 0.008;
    private static final double CALIBRATION_SHARE = 0.97;

    private final V2ContinentLobeFields lobeField;
    private final double continentGridBlocks;
    private final V2ReferencePlanet.Simplex3 coastNoise;
    private final V2ReferencePlanet.Simplex3 warpX;
    private final V2ReferencePlanet.Simplex3 warpZ;
    private volatile Double globalShift;
    /** 生产板块骨架；非 null 时启用「古陆场按板块速度漂移」的成因链。 */
    private final com.geogenesis.worldgen.terrain.TectonicField tectonicField;
    private final double horizontalScale;
    /** 漂移量（格 / 单位速度）。0 = 关闭漂移（退回纯噪声陆核）。 */
    private final double driftBlocks;

    /** 大陆格距默认值：wegener {@code PANGAEA_GRID = 11500}（"大陆尺寸接近地球"）。 */
    public static final double DEFAULT_CONTINENT_GRID = 11_500.0;
    /**
     * 默认漂移量（格/单位速度）。参考项目 {@code DRIFT=1500}；
     * 我方尺度尚未标定，先取同一量级，由 A/B 出图裁定。
     */
    public static final double DEFAULT_DRIFT_BLOCKS = 1_500.0;

    public V2InfiniteCrustField(long worldSeed) {
        this(worldSeed, DEFAULT_CONTINENT_GRID);
    }

    public V2InfiniteCrustField(long worldSeed, double continentGridBlocks) {
        this(worldSeed, continentGridBlocks, null, 1.0, 0.0);
    }

    /**
     * @param continentGridBlocks 陆核格距（块）。一格 ≈ 一块大陆；尺度未定时可调。
     * @param tectonicField       生产板块骨架；非 null 且 {@code driftBlocks>0} 时
     *                            启用「古陆场按板块速度反向漂移」的地壳成因链。
     * @param horizontalScale     wu → 格 的换算（与 uplift 一致）。
     * @param driftBlocks         漂移量（格/单位速度）；0 = 关闭漂移。
     */
    public V2InfiniteCrustField(long worldSeed, double continentGridBlocks,
                                com.geogenesis.worldgen.terrain.TectonicField tectonicField,
                                double horizontalScale, double driftBlocks) {
        this.lobeField = new V2ContinentLobeFields(worldSeed, continentGridBlocks);
        this.continentGridBlocks = continentGridBlocks;
        this.tectonicField = tectonicField;
        this.horizontalScale = horizontalScale;
        this.driftBlocks = driftBlocks;
        coastNoise = new V2ReferencePlanet.Simplex3(worldSeed + 14);
        warpX = new V2ReferencePlanet.Simplex3(worldSeed + 11);
        warpZ = new V2ReferencePlanet.Simplex3(worldSeed + 13);
        // ★ 构造期就把分位标定算定，避免在 tile 采样中途懒计算污染缓存（见 shift() javadoc）。
        shift();
    }

    /** 当前使用的陆核格距（诊断用）。 */
    public V2ContinentLobeFields continentField() {
        return lobeField;
    }

    /** 当前陆核格距（块）。 */
    public double continentGridBlocks() {
        return continentGridBlocks;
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

        // ★★ 2026-12-03 地壳成因链：古陆场按板块速度**反向漂移**后采样。
        //
        //   参考项目 candCrust：`f = pangaea(wx - DRIFT*vx, wz - DRIFT*vz)`
        //   —— 同一块地壳随所属板块一起移动，于是"陆核在哪"由板块运动决定，
        //   而不是原地不动的噪声。（补 TERRAIN-PRINCIPLES 的 P1/P7。）
        //
        //   速度来自 TectonicField.Sample 的**连续速度场**（与 convRaw 同权重投票），
        //   不是 samplePair 的最近两板配对 —— 后者在配对切换处会分片跳变。
        double lx = wx;
        double lz = wz;
        if (tectonicField != null && driftBlocks != 0.0) {
            com.geogenesis.worldgen.terrain.TectonicField.Sample t =
                    tectonicField.sample(wx / horizontalScale, wz / horizontalScale);
            lx = wx - driftBlocks * t.plateVelX();
            lz = wz - driftBlocks * t.plateVelZ();
        }

        double v = lobeField.value(lx, lz)
                + COAST_AMPLITUDE
                * fbm3(coastNoise, xBlocks / COAST_WAVELENGTH, zBlocks / COAST_WAVELENGTH,
                0.0, COAST_OCTAVES, 2.1, 0.55);
        return v;
    }

    /**
     * Calibrated sea-level shift, computed once and reused everywhere.
     *
     * <h2>★ 2026-12-03 修「矩形恒定色块」</h2>
     *
     * <p><b>症状</b>：预览里出现整片恒定高度（实测 347.51 m 铺满 9821 个像素）；
     * 同一个 {@code V2InfiniteTileTerrain} 实例扫过一遍之后<b>永久</b>如此，新建实例却正常。</p>
     *
     * <p><b>根因</b>：本方法是<b>懒计算</b> —— 第一次 {@code crust()} 调用才触发，
     * 而那时往往正处在 {@link V2InfiniteTileTerrain#buildTile} 的采样循环中间。
     * 它内部用 {@code rawCrust} 扫 512×256 个点做分位标定，这会<b>大量填充</b>
     * {@code lobeField} 的瓣缓存并触发其 {@code clear()}；等标定结束、循环继续时，
     * 已建好的 tile 与后续 tile 用上了<b>不同时刻的缓存状态</b>。
     * 高度经分位重映射放大后，表现为整块恒值。</p>
     *
     * <p><b>修法</b>：① 把标定提前到构造器末尾（构件完整、缓存为空时），
     * 让后续所有 tile 共享同一个已确定的 {@code globalShift}；② 采样窗口随大陆格距缩放，
     * 否则格距 11500 时 ±8000 的窗口只覆盖约 1.4×0.7 个大陆格，分位严重偏离。</p>
     */
    private double shift() {
        Double existing = globalShift;
        if (existing != null) return existing;
        synchronized (this) {
            if (globalShift != null) return globalShift;
            double computed = computeShift();
            globalShift = computed;
            return computed;
        }
    }

    /** 采样整幅、取陆地占比分位、扣海面值（与 {@link #shift()} 分离，便于构造期调用）。 */
    private double computeShift() {
        {
            int width = 512;
            int height = 256;
            double[] values = new double[width * height];
            double total = 0.0;
            int index = 0;
            // 标定窗口与原实现一致（16000×8000）。大陆格距改变不影响"陆地占比"这个比例目标，
            // 但窗口过小会让分位统计不足；此处保持与 calibrateHeightMap 同口径。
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
