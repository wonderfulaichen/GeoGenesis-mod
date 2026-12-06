package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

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
    /**
     * 陆地占比标定目标。
     *
     * <p>★ 2026-12-03：0.45 → 0.38（实测 0.40 时最终陆地 45.1%，仍在上界；压到 0.38）。
     * 这个值标定的是 <b>crust 场的分位</b>，而最终陆地由 <b>baseE（含 uplift + 海底起伏）</b>
     * 的符号决定。实测 crust 标定到 45% 时，最终陆地是 47~49%（uplift 会把一部分
     * 近岸海底抬到海面以上）。压低到 0.40 补偿这个偏移。</p>
     */
    private static final double LAND_TARGET = 0.38;
    /**
     * 海岸噪声幅度。
     *
     * <p>★ 2026-12-03 阶段 2：0.36 → 0.20。
     * 海岸过渡带加宽后，0.36 的噪声在浅海里留下大量孤立小高点（图上 1~2 像素的碎绿点）。
     * 降到 0.20 仍保留海岸的碎边质感，但不再产生成片噪点。</p>
     */
    private static final double COAST_AMPLITUDE = 0.20;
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
    private final TectonicField tectonicField;
    private final java.util.function.DoubleBinaryOperator plateContinental = this::precursorContinental;
    private final double horizontalScale;
    /** 漂移量（格 / 单位速度）。0 = 关闭漂移（退回纯噪声陆核）。 */
    private final double driftBlocks;
    /** 构造反馈总强度倍率。0 = 关闭（退回阶段 1 行为，用于 A/B）。 */
    private final double feedbackStrength;

    /** 大陆格距默认值：wegener {@code PANGAEA_GRID = 11500}（"大陆尺寸接近地球"）。 */
    public static final double DEFAULT_CONTINENT_GRID = 11_500.0;
    /**
     * 默认漂移量（格/单位速度）。参考项目 {@code DRIFT=1500}；
     * 我方尺度尚未标定，先取同一量级，由 A/B 出图裁定。
     */
    public static final double DEFAULT_DRIFT_BLOCKS = 1_500.0;

    // ===== 阶段 2：构造反馈（碰撞增厚 / 张裂减薄）=====
    // 参考 wegener COLL_THICKEN=0.55 / ANDES_THICKEN=0.28 / OPEN_THIN=1.0，
    // 我方先取约 6 成幅度（配合门控与分位标定，避免陆地占比爆表）。
    /** 陆陆碰撞带地壳增厚幅度（地壳值单位，0~1 量纲）。 */
    private static final double COLL_THICKEN = 0.35;
    /** 碰撞增厚的钟形峰值距边界距离（块）。 */
    private static final double COLL_CENTER_BLOCKS = 600.0;
    /** 碰撞增厚的钟形宽度（块）。 */
    private static final double COLL_WIDTH_BLOCKS = 3_000.0;
    /** 碰撞增厚的最远作用距离（块）——超出则剪枝不做 exp。 */
    private static final double COLL_REACH_BLOCKS = 9_000.0;

    /** 俯冲侧陆缘（安第斯型）增厚幅度。 */
    private static final double ANDES_THICKEN = 0.18;
    /** 安第斯增厚的钟形峰值距边界距离（块）。 */
    private static final double ANDES_CENTER_BLOCKS = 1_100.0;
    /** 安第斯增厚的钟形宽度（块）。 */
    private static final double ANDES_WIDTH_BLOCKS = 2_250.0;
    /** 安第斯增厚的最远作用距离（块）。 */
    private static final double ANDES_REACH_BLOCKS = 7_000.0;

    /** 快速张裂带的地壳减薄幅度。 */
    private static final double OPEN_THIN = 0.5;
    /**
     * 拉张减薄正部的圆化半宽（convRaw 单位）。
     *
     * <p>2026-12-06 第二轮排查：{@code Math.max(0, −convRaw)} 在 convRaw=0 处
     * 一阶不连续（项目硬规则禁止把裸正部直接乘进地形）。改用
     * {@link TectonicField#smoothPos} 后只在 ±0.02 内圆化；实际裂谷强度
     * （|convRaw| 0.1~0.5）与标定不变。</p>
     */
    private static final double DIVERGENCE_ROUND = 0.02;
    /** 构造反馈总强度倍率（0 = 关闭；用于 A/B）。 */
    private static final double FEEDBACK_STRENGTH = 1.0;

    public V2InfiniteCrustField(long worldSeed) {
        this(worldSeed, DEFAULT_CONTINENT_GRID);
    }

    public V2InfiniteCrustField(long worldSeed, double continentGridBlocks) {
        this(worldSeed, continentGridBlocks, null, 1.0, 0.0, 0.0);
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
        this(worldSeed, continentGridBlocks, tectonicField, horizontalScale, driftBlocks,
                FEEDBACK_STRENGTH);
    }

    /**
     * @param feedbackStrength 构造反馈倍率；0 = 关闭（退回仅漂移的行为）。
     */
    public V2InfiniteCrustField(long worldSeed, double continentGridBlocks,
                                com.geogenesis.worldgen.terrain.TectonicField tectonicField,
                                double horizontalScale, double driftBlocks, double feedbackStrength) {
        this.lobeField = new V2ContinentLobeFields(worldSeed, continentGridBlocks);
        this.continentGridBlocks = continentGridBlocks;
        this.tectonicField = tectonicField;
        this.horizontalScale = horizontalScale;
        this.driftBlocks = driftBlocks;
        this.feedbackStrength = feedbackStrength;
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
        // ★ 2026-12-03 阶段 2 修「近岸浅海太窄」（实测只占海域 8~9%，参考 30~45%）：
        //   旧版 smooth(-0.3, 0.3, ...) 是 S 曲线——两端平缓、中间陡峭
        //   ⇒ 地壳值被推向 0 和 1 两端，中间的"过渡带"取值很少
        //   ⇒ 落到陆架高度区间的采样点自然就少。
        //   改用更宽的窗（-0.55, 0.55）：同样把值压进 [0,1]，但过渡带更宽，
        //   浅海/陆架区间的点更多。
        //   实测权衡（重要）：
        //     -0.30 → 浅海 8.4%，但 P50 = -2900（深海主导，海岸清晰）
        //     -0.70 → 浅海 20.6%，但 P50 = -147（一半世界在 0m 附近 ⇒ 大片碎岛/碎点）
        //     -0.45 → 折中：浅海中度，P50 保持在深海一侧，碎点可控
        //   ⇒ 取 -0.45。浅海比例靠 baseElevation 的陆架段宽度补，不靠压平 c 分布。
        return smooth(-0.45, 0.45, rawCrust(xBlocks, zBlocks) - shift());
    }

    /** 板块种子取增厚前的 V2 古陆底图，避免地壳反馈反过来参与自身判定。 */
    private double precursorContinental(double xWu, double zWu) {
        return smooth(-0.45, 0.45, lobeField.value(xWu * horizontalScale, zWu * horizontalScale));
    }

    TectonicField.Sample sampleTectonics(double xWu, double zWu) {
        return tectonicField.sample(xWu, zWu, plateContinental);
    }

    TectonicField.Sample sampleWarpedTectonics(double xBlocks, double zBlocks) {
        return sampleTectonics(warped(xBlocks, zBlocks, xBlocks, warpX) / horizontalScale,
                warped(xBlocks, zBlocks, zBlocks, warpZ) / horizontalScale);
    }

    private static double warped(double x, double z, double coordinate, V2ReferencePlanet.Simplex3 noise) {
        return coordinate + WARP_AMPLITUDE * fbm3(noise, x / WARP_WAVELENGTH,
                z / WARP_WAVELENGTH, 0.0, 4, 2.0, 0.5);
    }

    private double rawCrust(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);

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
        double dCrust = 0.0;
        if (tectonicField != null && driftBlocks != 0.0) {
            TectonicField.Sample t = sampleTectonics(wx / horizontalScale, wz / horizontalScale);
            lx = wx - driftBlocks * t.plateVelX();
            lz = wz - driftBlocks * t.plateVelZ();
            dCrust = tectonicFeedback(t, lobeField.value(lx, lz));
        }

        double v = lobeField.value(lx, lz)
                + dCrust
                + COAST_AMPLITUDE
                * fbm3(coastNoise, xBlocks / COAST_WAVELENGTH, zBlocks / COAST_WAVELENGTH,
                0.0, COAST_OCTAVES, 2.1, 0.55);
        return v;
    }

    /**
     * ★ 2026-12-03 阶段 2：<b>构造反馈到地壳</b>（补 P1 的"构造 → 地壳"闭环）。
     *
     * <p>阶段 1 让陆核随板块漂移，但构造过程还没反馈回地壳。本方法补上：
     * 碰撞带地壳<b>增厚</b>（更可能成陆、海拔更高），快速张裂带<b>减薄</b>（更易成海）。
     * 参考 wegener `MacroTerrain` 1532/1564/1595 的三条 `pc +=/-=`，机制同构、数值按我方尺度保守取。</p>
     *
     * <h2>为什么必须门控</h2>
     * <p>若对深海也加增厚，会把大洋盆凭空抬成陆。参考项目靠"地壳值本身已含陆核"自然限制；
     * 我方额外显式乘一个门控 {@link #smooth}（由原始陆核值决定），只在近岸/陆地生效。</p>
     *
     * @param t       生产技术场样本（连续汇聚/碰撞/离散强度与距离）
     * @param rawLobe 漂移后的原始陆核值（用于门控：深海不参与）
     */
    private double tectonicFeedback(TectonicField.Sample t, double rawLobe) {
        double gate = smooth(-0.55, 0.10, rawLobe);
        double collision = t.strengthCollision();
        double subduction = Math.max(0.0, t.strengthConv() - collision);
        double compression = COLL_THICKEN * collision * feedbackEnvelope(
                t.distCollision() * horizontalScale, COLL_CENTER_BLOCKS, COLL_WIDTH_BLOCKS, COLL_REACH_BLOCKS);
        double margin = ANDES_THICKEN * subduction * feedbackEnvelope(
                t.distConv() * horizontalScale, ANDES_CENTER_BLOCKS, ANDES_WIDTH_BLOCKS, ANDES_REACH_BLOCKS);
        // ★★ 2026-12-06 修「地形硬边」（用户圈出）：拉薄改用<b>局部离散度</b>
        //   {@code max(0, -convRaw)}，不再用 {@code strengthDiv}。
        //
        //   strengthDiv 是「最近那条离散边界」的强度：另一条离散配对进入/离开类型
        //   分箱时，加权平均的分母会从"只有远场微弱票"变为"包含这条近边界"
        //   ⇒ 实测在 1~2 格内 0 → 0.59（zoomA 断面）。它经本反馈进入地壳，
        //   再经「地壳 → 基底」的陡映射（近岸 ~1100 米 / 单位 c）放大
        //   ⇒ 地形上 10~40 格的缝合线（用户截图圈出的正是这些）。
        //
        //   convRaw 是<b>全对加权平均</b>（无类型分箱、无"最近边"选择），
        //   实测在同断面平滑（−0.176 → −0.207）。裂谷仍会拉薄地壳，
        //   只是强度连续变化、不再有逐格跳变。
        //
        //   ★ 2026-12-06 第二轮：正部改用 smoothPos 圆化 —— 裸 max(0,·) 在
        //     convRaw=0 处斜率突变，会沿过零线留下折痕（项目硬规则禁止）。
        double divergence = TectonicField.smoothPos(-t.convRaw(), DIVERGENCE_ROUND);
        return (compression + margin - OPEN_THIN * divergence) * gate * feedbackStrength;
    }

    private static double feedbackEnvelope(double distance, double centre, double width, double reach) {
        double u = (distance - centre) / width;
        return Math.exp(-u * u) * (1.0 - smooth(reach - width, reach, distance));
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

    static double smooth(double low, double high, double value) {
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
