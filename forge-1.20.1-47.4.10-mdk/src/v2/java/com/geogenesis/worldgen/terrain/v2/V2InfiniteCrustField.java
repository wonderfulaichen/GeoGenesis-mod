package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainScale;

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
    private static final double LAND_TARGET = TerrainScale.V2_LAND_TARGET_RATIO;

    /**
     * 内海下限：取 {@code shift - 0.02}，让内海落在浅海带而不是深渊带。
     * 见 {@code V2ContinentLobeFields.setSeaFloor}；数值统一登记在 {@link TerrainScale}。
     */
    private static final double INLAND_SEA_FLOOR_OFFSET = TerrainScale.INLAND_SEA_FLOOR_OFFSET_RAW;

    /**
     * ★ 2026-12-08：<b>大陆尺度诊断覆盖</b>（默认 9000 格，见
     * {@link #DEFAULT_CONTINENT_GRID}）。
     *
     * <p>用途：用户指出「大陆相对板块过大、陆地占比超过 41%」，需要在<b>同一套</b>
     * V2 海洋修复下比较不同大陆格距。属性全仓只在本方法读取（开关铁律 1）；
     * 不设属性时返回原常量 ⇒ 默认产出逐位不变。</p>
     */
    public static double continentGridBlocksDefault() {
        String raw = System.getProperty("geogenesis.v2ContinentGridBlocks");
        if (raw == null || raw.isBlank()) return DEFAULT_CONTINENT_GRID;
        try {
            double v = Double.parseDouble(raw);
            if (v >= 2_000.0 && v <= 30_000.0 && Double.isFinite(v)) return v;
        } catch (NumberFormatException ignored) {
            // 非法值回退默认
        }
        return DEFAULT_CONTINENT_GRID;
    }

    /** ★ 2026-12-08：陆地目标诊断覆盖（默认 {@link #LAND_TARGET} = 0.38）。 */
    private static double landTarget() {
        String raw = System.getProperty("geogenesis.v2LandTarget");
        if (raw == null || raw.isBlank()) return LAND_TARGET;
        try {
            double v = Double.parseDouble(raw);
            if (v >= 0.10 && v <= 0.60 && Double.isFinite(v)) return v;
        } catch (NumberFormatException ignored) {
            // 非法值回退默认
        }
        return LAND_TARGET;
    }
    /**
     * 海岸噪声幅度。
     *
     * <p>★ 2026-12-03 阶段 2：0.36 → 0.20。
     * 海岸过渡带加宽后，0.36 的噪声在浅海里留下大量孤立小高点（图上 1~2 像素的碎绿点）。
     * 降到 0.20 仍保留海岸的碎边质感，但不再产生成片噪点。</p>
     */
    private static final double COAST_AMPLITUDE = TerrainScale.V2_COAST_AMPLITUDE_RAW;
    private static final double COAST_WAVELENGTH = 140.0 * BLOCKS_PER_DEGREE;
    private static final int COAST_OCTAVES = 6;
    /** Reference domain warp: 0.32 of a four-octave noise. */
    private static final double WARP_AMPLITUDE = 0.32 * 100.0 * BLOCKS_PER_DEGREE;
    private static final double WARP_WAVELENGTH = COAST_WAVELENGTH;
    private static final double SEA_VALUE = TerrainScale.V2_SEA_VALUE_RAW;
    private static final double CALIBRATION_SHARE = TerrainScale.V2_CALIBRATION_SHARE;

    private final V2ContinentLobeFields lobeField;
    /** 岛弧 / 热点链的小尺寸陆块群（与群岛同一套复合瓣与尺寸，选址不同）。 */
    private final V2ArcIslandFields arcIslands;
    private final V2HotspotIslandFields hotspotIslands;
    private final double continentGridBlocks;
    private final V2ReferencePlanet.Simplex3 coastNoise;
    private final V2ReferencePlanet.Simplex3 warpX;
    private final V2ReferencePlanet.Simplex3 warpZ;
    private volatile Double globalShift;
    /** 生产板块骨架；非 null 时启用「古陆场按板块速度漂移」的成因链。 */
    private final TectonicField tectonicField;
    private final java.util.function.DoubleBinaryOperator plateContinental = this::precursorContinental;
    /**
     * 板块种子点的大陆值缓存。
     *
     * <p>构造采样对每个世界点都会把 {@code continentalAt} 调到邻近板块的
     * <b>种子坐标</b>上（每个点最多 72 次），而种子在整块 tile 内是同一批。
     * 每次求值要扫 5×5 格点的陆核瓣场 ⇒ 不缓存时同一值被重算上百次。</p>
     *
     * <p>逐线程直接映射（无锁、无跨线程共享），键为传入坐标的原始 double 位；
     * 只复用完全相同的输入 ⇒ 产出逐位不变。碰撞仅导致重算，不影响正确性。</p>
     */
    private static final int CONTINENT_CACHE_BITS = 10;
    private static final int CONTINENT_CACHE_SIZE = 1 << CONTINENT_CACHE_BITS;
    private static final int CONTINENT_CACHE_MASK = CONTINENT_CACHE_SIZE - 1;
    private final ThreadLocal<ContinentCache> continentCache =
            ThreadLocal.withInitial(ContinentCache::new);
    /**
     * 同点构造采样缓存。
     *
     * <p>一个世界点在一次整体层采样里会被要多次：{@code sampleLayout} 的
     * {@code sampleWarpedTectonics}、海洋侧的 {@code oceanTectonics}、以及
     * 漂移/bank/shelf 的坐标变换都会再次调用 {@link #sampleTectonics}。
     * 每次都要重算域扭曲噪声与全部板块种子的大陆值 ⇒ 纯重复。</p>
     *
     * <p>逐线程直接映射、按输入 double 原始位匹配；纯记忆化，产出逐位不变。</p>
     */
    private static final int TECTONIC_CACHE_BITS = 10;
    private static final int TECTONIC_CACHE_SIZE = 1 << TECTONIC_CACHE_BITS;
    private static final int TECTONIC_CACHE_MASK = TECTONIC_CACHE_SIZE - 1;
    private final ThreadLocal<TectonicCache> tectonicCache =
            ThreadLocal.withInitial(TectonicCache::new);
    /**
     * 同点陆核值缓存：{@code crust()} 与 {@code shelfMaskAt()} 会对同一个点
     * 各求一次 4 参 {@code lobeField.value}（后者还要再叠世界源），单条目即可命中。
     */
    private final ThreadLocal<LastLobeValue> lastLobeValue =
            ThreadLocal.withInitial(LastLobeValue::new);
    /**
     * 缓存世代：{@code setSeaFloor} 会改变陆核值（内海下限），所有按坐标记忆化的
     * 派生值必须整体作废。线程本地缓存无法跨线程清空 ⇒ 用世代号拒绝旧条目。
     */
    private volatile long cacheEpoch;
    private final double horizontalScale;
    /** 漂移量（格 / 单位速度）。0 = 关闭漂移（退回纯噪声陆核）。 */
    private final double driftBlocks;
    /** 构造反馈总强度倍率。0 = 关闭（退回阶段 1 行为，用于 A/B）。 */
    private final double feedbackStrength;

    /**
     * 大陆格距默认值（格）。
     *
     * <p>★ 2026-12-08 用户裁定：板块间距保持 3600 格，大陆格距由 11500 缩到
     * <b>9000</b> —— 原值下大陆主瓣直径 5520~12650 格，是板块的 1.5~3.5 倍，
     * 与现实中大陆/板块 0.55~0.9 的直径比差距过大。9000 格下主瓣直径
     * 4320~9900，比值约 1.2~2.75，同时保留大陆连贯度（6500 档已试：陆地
     * 26%、大陆偏细碎；5000 档碎成群岛）。</p>
     */
    public static final double DEFAULT_CONTINENT_GRID = 9_000.0;
    /**
     * 默认漂移量（格/单位速度）。参考项目 {@code DRIFT=1500}；
     * 我方尺度尚未标定，先取同一量级，由 A/B 出图裁定。
     */
    public static final double DEFAULT_DRIFT_BLOCKS = 1_500.0;

    // ===== 阶段 2：构造反馈（碰撞增厚 / 张裂减薄）=====
    // 参考 wegener COLL_THICKEN=0.55 / ANDES_THICKEN=0.28 / OPEN_THIN=1.0，
    // 我方先取约 6 成幅度（配合门控与分位标定，避免陆地占比爆表）。
    /** 陆陆碰撞带地壳增厚幅度（地壳值单位，0~1 量纲）。 */
    private static final double COLL_THICKEN = TerrainScale.V2_COLL_THICKEN_RAW;
    /** 碰撞增厚的钟形峰值距边界距离（块）。 */
    private static final double COLL_CENTER_BLOCKS = 600.0;
    /** 碰撞增厚的钟形宽度（块）。 */
    private static final double COLL_WIDTH_BLOCKS = 3_000.0;
    /** 碰撞增厚的最远作用距离（块）——超出则剪枝不做 exp。 */
    private static final double COLL_REACH_BLOCKS = 9_000.0;

    /** 俯冲侧陆缘（安第斯型）增厚幅度。 */
    private static final double ANDES_THICKEN = TerrainScale.V2_ANDES_THICKEN_RAW;
    /** 安第斯增厚的钟形峰值距边界距离（块）。 */
    private static final double ANDES_CENTER_BLOCKS = 1_100.0;
    /** 安第斯增厚的钟形宽度（块）。 */
    private static final double ANDES_WIDTH_BLOCKS = 2_250.0;
    /** 安第斯增厚的最远作用距离（块）。 */
    private static final double ANDES_REACH_BLOCKS = 7_000.0;

    /** 快速张裂带的地壳减薄幅度。 */
    private static final double OPEN_THIN = TerrainScale.V2_OPEN_THIN_RAW;
    /**
     * 拉张减薄正部的<b>膝宽</b>（convRaw 单位）。
     *
     * <p>2026-12-06 第二轮曾用 {@link TectonicField#smoothPos}（圆化半宽 0.02）替代裸
     * {@code max(0, −convRaw)}。但 {@code smoothPos} 在 {@code |v|>0.02} 处就是
     * <b>硬钳在 0</b>：convRaw 的空间梯度约 0.02/wu ⇒ 膝只有约 2wu 宽，
     * {@code divergence} 在 2wu 内从 0 跳到 ~0.13 ⇒ {@code dCrust} 跳 ~0.065
     * ⇒ 地形约 3~4 格的直壁（用户圈出的“硬钳制接缝”）。</p>
     *
     * <p>现改为 C∞ 正部 {@link #softPos}（{@code 0.5(v+√(v²+r²))}），膝宽 r=0.12
     * ⇒ 空间膝宽约 12wu，钳制边界被摊成缓坡；远处仍趋近 {@code −convRaw}
     * （|convRaw|=0.5 时误差 &lt;2%），裂谷强度标定不变。</p>
     */
    private static final double DIVERGENCE_KNEE = TerrainScale.V2_DIVERGENCE_KNEE;
    /**
     * 陆核门控（{@code gate}）的 tanh 中心与斜率：{@code gate = 0.5(1+tanh(k(x−c)))}。
     *
     * <p>取代原 {@code smooth(-0.55, 0.10, x)} —— 后者在 {@code x ≥ 0.10} 处
     * 被钳死在 1，而平原 rawLobe≈0.10~0.11 正好压在钳制线上，
     * 于是构造反馈沿 rawLobe=0.10 的等值线被直线切断（用户圈出的接缝）。</p>
     * <p>取 c=−0.15、k=5：深海 x=−0.55 → 0.018；x=−0.3 → 0.18；x=0 → 0.82；
     * 陆上 0.1~0.3 → 0.92~0.99。值域 (0,1)、处处导数非零 ⇒ 无钳制边界。</p>
     */
    private static final double GATE_CENTER = -0.15;
    /** 见 {@link #GATE_CENTER}。 */
    private static final double GATE_SLOPE = 5.0;
    /** 俯冲项 {@code softPos(strengthConv−collision)} 的膝宽（强度单位）。 */
    private static final double SUBDUCTION_KNEE = TerrainScale.V2_SUBDUCTION_KNEE;
    /**
     * 地壳值映射的 tanh 斜率：{@code crust = 0.5 + 0.5·tanh(slope·(raw−shift)/0.45)}。
     * 取 3.333，使 x=0 处斜率（1.667）与原 {@code smooth(-0.45,0.45)} 相同。
     */
    private static final double CRUST_TANH_SLOPE = TerrainScale.V2_CRUST_TANH_SLOPE;
    /** 构造反馈总强度倍率（0 = 关闭；用于 A/B）。 */
    private static final double FEEDBACK_STRENGTH = TerrainScale.V2_FEEDBACK_STRENGTH;
    /**
     * 张裂减薄的软作用半径（格）。见 {@link #feedbackTerms} 第三轮注释：
     * 只让"真的靠近离散边界"的 convRaw 参与减薄，压掉远场配对平均的翻转伪影。
     * 350 格 ≈ 板块间距(3600 格)的 1/10；高斯门在 0 格=1、175 格≈0.78、350 格≈0.37、
     * 700 格≈0.018。
     */
    private static final double DIVERGENCE_REACH_BLOCKS = 350.0;

    public V2InfiniteCrustField(long worldSeed) {
        this(worldSeed, continentGridBlocksDefault());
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
        // 弧岛 / 热点岛：与群岛同一套复合瓣与尺寸，只是选址不同。
        this.arcIslands = new V2ArcIslandFields(worldSeed,
                (x, z) -> sampleTectonics(x / horizontalScale, z / horizontalScale).conv());
        this.hotspotIslands = new V2HotspotIslandFields(worldSeed,
                (x, z) -> sampleTectonics(x / horizontalScale, z / horizontalScale));
        // ★ 2026-12-10 统一：热点/弧岛作为「世界固定坐标的陆块源」注册进同一个
        //   陆块场 —— 与大陆/群岛共用同一套 top-two smoothMax 与内海钳制，
        //   不再由 lobeValue 的 max + 海洋门控拼成"各自独立"的场。
        this.lobeField.addWorldSource(arcIslands);
        this.lobeField.addWorldSource(hotspotIslands);
        // ★ 构造期就把分位标定算定，避免在 tile 采样中途懒计算污染缓存（见 shift() javadoc）。
        shift();
        // 内海下限：先标定一次，再把内海压深钳在浅海带，最后重标一次。
        lobeField.setSeaFloor(shift() - INLAND_SEA_FLOOR_OFFSET);
        cacheEpoch++; // 内海下限已变：旧 seaFloor 下的坐标缓存全部作废
        globalShift = null;
        shift();
    }

    /** 当前使用的陆核格距（诊断用）。 */
    public V2ContinentLobeFields continentField() {
        return lobeField;
    }

    /**
     * 岛架平台掩膜（0..1），按 rawCrust 的同一套扭曲 + 漂移坐标求值，
     * 使浅滩地板与岛屿在<b>世界坐标</b>对齐。
     */
    public double bankValueAt(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);
        double lx = wx;
        double lz = wz;
        if (tectonicField != null && driftBlocks != 0.0) {
            TectonicField.Sample t = sampleTectonics(wx / horizontalScale, wz / horizontalScale);
            lx = wx - driftBlocks * t.plateVelX();
            lz = wz - driftBlocks * t.plateVelZ();
        }
        return lobeField.bankValue(lx, lz, wx, wz);
    }

    /**
     * 诊断只读（2026-12-10）：大陆/小陆块 lobe 值（漂移后坐标，与生产同源）。
     * 仅用于分析「岛-陆相邻不融合」的合成机制，不参与生产。
     */
    public double debugContinentValue(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);
        double lx = wx;
        double lz = wz;
        if (tectonicField != null && driftBlocks != 0.0) {
            TectonicField.Sample t = sampleTectonics(wx / horizontalScale, wz / horizontalScale);
            lx = wx - driftBlocks * t.plateVelX();
            lz = wz - driftBlocks * t.plateVelZ();
        }
        return lobeField.value(lx, lz);
    }

    /**
     * 陆架邻近度（0..1，2026-12-10）：统一陆块场的<b>尾部</b>映射。
     *
     * <p>用途：高度层 `bankFloor` 用它把「岛—陆之间」抬成连续浅海陆架（海底
     * 高度层，只改深度、不改 c/海陆分布）。旧实现只有岛专属 bank，岛平台外缘
     * 直接接大陆陆坡 ⇒ 两套独立地形；现在按同一陆块场的尾部给出连续邻近度，
     * 岛与大陆之间是「浅海陆架 + 缓坡」，而不是深渊+靠 morph 抬。</p>
     *
     * <p>映射：raw ∈ [-0.20, -0.02] → 0..1（约 300 格陆裙）。raw 越接近 0（越靠近
     * 陆地）权重越高；深海（raw &lt; -0.20）为 0，不受影响。</p>
     */
    public double shelfMaskAt(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);
        double lx = wx;
        double lz = wz;
        if (tectonicField != null && driftBlocks != 0.0) {
            TectonicField.Sample t = sampleTectonics(wx / horizontalScale, wz / horizontalScale);
            lx = wx - driftBlocks * t.plateVelX();
            lz = wz - driftBlocks * t.plateVelZ();
        }
        double raw = lobeValue(lx, lz, xBlocks, zBlocks);
        double t = (raw + 0.20) / 0.18;
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * 诊断只读（2026-12-10）：热点岛陆块场值（世界固定坐标，与生产一致）。
     * 仅用于定位图上的岛链属于哪套机制，不参与生产。
     */
    public double debugHotspotValue(double xBlocks, double zBlocks) {
        return hotspotIslands.value(xBlocks, zBlocks);
    }

    /**
     * 诊断只读（2026-12-10）：弧岛陆块场值（世界固定坐标，与生产一致）。
     * 仅用于定位图上的岛链属于哪套机制，不参与生产。
     */
    public double debugArcValue(double xBlocks, double zBlocks) {
        return arcIslands.value(xBlocks, zBlocks);
    }

    /**
     * 诊断只读（2026-12-10）：三个 bank 场的<b>分解值</b> {@code [lobe, arc, hotspot]}
     * 与 {@link #bankValueAt} 使用完全相同的坐标变换。
     * 用于确认「平台边缘 0.9→0 硬断」由哪一路贡献、以及路内哪个岛盒出了边界。
     */
    public double[] debugBankParts(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);
        double lx = wx;
        double lz = wz;
        if (tectonicField != null && driftBlocks != 0.0) {
            TectonicField.Sample t = sampleTectonics(wx / horizontalScale, wz / horizontalScale);
            lx = wx - driftBlocks * t.plateVelX();
            lz = wz - driftBlocks * t.plateVelZ();
        }
        return new double[]{
                lobeField.bankValue(lx, lz),
                arcIslands.bankValue(xBlocks, zBlocks),
                hotspotIslands.bankValue(xBlocks, zBlocks)};
    }

    /**
     * 诊断只读（2026-12-10）：三个 bank 场在<b>同一坐标变换</b>下的岛盒状态。
     *
     * <p>用途：定位「浅滩平台 bank 0.9 → 0 的 10 格硬断」是否由轴对齐剪枝盒
     * 切穿浅滩带造成，并区分是大陆小陆块 / 弧岛 / 热点岛哪一路。
     * 仅诊断，不参与生产（{@code bankValueAt} 仍逐位不变）。</p>
     */
    public String debugBankTrace(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);
        TectonicField.Sample ts = tectonicField != null
                ? sampleTectonics(wx / horizontalScale, wz / horizontalScale) : null;
        double lx = wx;
        double lz = wz;
        if (ts != null && driftBlocks != 0.0) {
            lx = wx - driftBlocks * ts.plateVelX();
            lz = wz - driftBlocks * ts.plateVelZ();
        }
        return String.format(java.util.Locale.ROOT,
                "[lobe lx=%.1f lz=%.1f drift=%.0f pvx=%.4f pvz=%.4f]%n%s"
                        + "[arc]%n%s[hotspot]%n%s",
                lx, lz, driftBlocks,
                ts == null ? Double.NaN : ts.plateVelX(),
                ts == null ? Double.NaN : ts.plateVelZ(),
                lobeField.debugBankTrace(lx, lz),
                arcIslands.debugBankTrace(xBlocks, zBlocks),
                hotspotIslands.debugBankTrace(xBlocks, zBlocks));
    }

    /**
     * 陆核场（2026-12-10 统一）：大陆/群岛（漂移坐标 lx/lz）与热点岛/弧岛
     * （世界固定 wx/wz）在<b>同一个</b> {@link V2ContinentLobeFields#value(double,
     * double, double, double)} 里用同一套 top-two smoothMax / 内海钳制合成。
     *
     * <p>旧实现的 {@code max(land, isl × 海洋门控)} 是"两套独立场"：岛与大陆之间
     * c 会塌成深渊壳、浅滩/岸线各自一套（用户圈图「相邻不融合」）。现在岛是同一
     * 陆块场里的瓣源 —— 相邻处 c/岸线/浅滩连续，岛落在大陆上会自然融为高地。</p>
     */
    private double lobeValue(double lx, double lz, double wx, double wz) {
        long blx = Double.doubleToRawLongBits(lx);
        long blz = Double.doubleToRawLongBits(lz);
        long bwx = Double.doubleToRawLongBits(wx);
        long bwz = Double.doubleToRawLongBits(wz);
        LastLobeValue cache = lastLobeValue.get();
        long epoch = cacheEpoch;
        if (cache.valid && cache.epoch == epoch && cache.lx == blx && cache.lz == blz
                && cache.wx == bwx && cache.wz == bwz) {
            return cache.value;
        }
        double value = lobeField.value(lx, lz, wx, wz);
        cache.lx = blx;
        cache.lz = blz;
        cache.wx = bwx;
        cache.wz = bwz;
        cache.value = value;
        cache.epoch = epoch;
        cache.valid = true;
        return value;
    }

    /** 单条目同点缓存；见 {@link #lastLobeValue}。 */
    private static final class LastLobeValue {
        boolean valid;
        long epoch;
        long lx, lz, wx, wz;
        double value;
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
        //
        // ★ 2026-12-07：`smooth(-0.45,0.45,·)` 在两端把地壳值钳在 0/1（大片陆侧
        //   恒等于 1、深海恒等于 0）—— 钳制边界是一条等值线，阴影上就是折痕。
        //   改为 tanh：值域 (0,1) 但永不等于 0/1，处处有非零导数；零处斜率取 3.333
        //   与 smoothstep 在 x=0 的斜率 1.667 一致，海岸附近的标定不变。
        double x = (rawCrust(xBlocks, zBlocks) - shift()) / 0.45;
        return 0.5 + 0.5 * Math.tanh(CRUST_TANH_SLOPE * x);
    }

    /** 板块种子取增厚前的 V2 古陆底图，避免地壳反馈反过来参与自身判定。 */
    private double precursorContinental(double xWu, double zWu) {
        long kx = Double.doubleToRawLongBits(xWu);
        long kz = Double.doubleToRawLongBits(zWu);
        ContinentCache cache = continentCache.get();
        long epoch = cacheEpoch;
        if (cache.epoch != epoch) {
            cache.epoch = epoch;
            java.util.Arrays.fill(cache.valid, (byte) 0);
        }
        int slot = cache.slot(kx, kz);
        if (cache.valid[slot] != 0 && cache.kx[slot] == kx && cache.kz[slot] == kz) {
            return cache.value[slot];
        }
        // ★ 2026-12-07：同一 tanh 软映射（见 crust()），避免陆核门控在 0/1 钳死
        //   而使构造投票沿等值线产生硬边。
        double x = lobeField.value(xWu * horizontalScale, zWu * horizontalScale) / 0.45;
        double v = 0.5 + 0.5 * Math.tanh(CRUST_TANH_SLOPE * x);
        cache.kx[slot] = kx;
        cache.kz[slot] = kz;
        cache.value[slot] = v;
        cache.valid[slot] = 1;
        return v;
    }

    /** 逐线程直接映射表；见 {@link #continentCache}。 */
    private static final class ContinentCache {
        final long[] kx = new long[CONTINENT_CACHE_SIZE];
        final long[] kz = new long[CONTINENT_CACHE_SIZE];
        final double[] value = new double[CONTINENT_CACHE_SIZE];
        final byte[] valid = new byte[CONTINENT_CACHE_SIZE];
        long epoch = Long.MIN_VALUE;

        int slot(long kx, long kz) {
            long h = kx * 0x9E3779B97F4A7C15L ^ kz * 0xC2B2AE3D27D4EB4FL;
            return (int) (h ^ (h >>> 32)) & CONTINENT_CACHE_MASK;
        }
    }

    TectonicField.Sample sampleTectonics(double xWu, double zWu) {
        long kx = Double.doubleToRawLongBits(xWu);
        long kz = Double.doubleToRawLongBits(zWu);
        TectonicCache cache = tectonicCache.get();
        long epoch = cacheEpoch;
        if (cache.epoch != epoch) {
            cache.epoch = epoch;
            java.util.Arrays.fill(cache.valid, (byte) 0);
            java.util.Arrays.fill(cache.value, null);
        }
        int slot = cache.slot(kx, kz);
        if (cache.valid[slot] != 0 && cache.kx[slot] == kx && cache.kz[slot] == kz) {
            return cache.value[slot];
        }
        TectonicField.Sample sample = tectonicField.sample(xWu, zWu, plateContinental);
        cache.kx[slot] = kx;
        cache.kz[slot] = kz;
        cache.value[slot] = sample;
        cache.valid[slot] = 1;
        return sample;
    }

    /** 逐线程直接映射表；见 {@link #tectonicCache}。 */
    private static final class TectonicCache {
        final long[] kx = new long[TECTONIC_CACHE_SIZE];
        final long[] kz = new long[TECTONIC_CACHE_SIZE];
        final TectonicField.Sample[] value = new TectonicField.Sample[TECTONIC_CACHE_SIZE];
        final byte[] valid = new byte[TECTONIC_CACHE_SIZE];
        long epoch = Long.MIN_VALUE;

        int slot(long kx, long kz) {
            long h = kx * 0x9E3779B97F4A7C15L ^ kz * 0x632BE59BD9B4E019L;
            return (int) (h ^ (h >>> 32)) & TECTONIC_CACHE_MASK;
        }
    }

    TectonicField.Sample sampleWarpedTectonics(double xBlocks, double zBlocks) {
        return sampleTectonics(warped(xBlocks, zBlocks, xBlocks, warpX) / horizontalScale,
                warped(xBlocks, zBlocks, zBlocks, warpZ) / horizontalScale);
    }

    /**
     * 诊断只读：扭曲后的构造坐标（wu），供探针判断 3×3 板格窗口是否切换。
     * 生产路径不调用，逐位不变。
     */
    public double[] debugWarpedWu(double xBlocks, double zBlocks) {
        return new double[]{
                warped(xBlocks, zBlocks, xBlocks, warpX) / horizontalScale,
                warped(xBlocks, zBlocks, zBlocks, warpZ) / horizontalScale};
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
            dCrust = tectonicFeedback(t, lobeValue(lx, lz, xBlocks, zBlocks));
        }

        return lobeValue(lx, lz, xBlocks, zBlocks)
                + dCrust
                + COAST_AMPLITUDE
                * fbm3(coastNoise, xBlocks / COAST_WAVELENGTH, zBlocks / COAST_WAVELENGTH,
                0.0, COAST_OCTAVES, 2.1, 0.55);
    }

    /** 诊断只读：海岸 fBm 项（与 {@link #rawCrust} 内同式，供逐层成像/剖面归因）。 */
    public double coastTerm(double xBlocks, double zBlocks) {
        return COAST_AMPLITUDE
                * fbm3(coastNoise, xBlocks / COAST_WAVELENGTH, zBlocks / COAST_WAVELENGTH,
                0.0, COAST_OCTAVES, 2.1, 0.55);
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
        return feedbackTerms(t, rawLobe).dCrust();
    }

    /**
     * 反馈分项的唯一计算点：生产 {@link #tectonicFeedback} 与诊断
     * {@link #feedbackDiagnostics} 共用，避免"探针口径 ≠ 生产口径"。
     */
    private FeedbackTerms feedbackTerms(TectonicField.Sample t, double rawLobe) {
        // ★ 2026-12-07：陆核门控不再用 saturating smoothstep。
        //
        //   原式 `smooth(-0.55, 0.10, rawLobe)` 在 rawLobe ≥ 0.10 处被<b>钳死在 1</b>：
        //   平原的 rawLobe ≈ 0.10~0.11，正压在钳制边界上 ⇒ 整片地形的构造反馈
        //   沿 rawLobe=0.10 的等值线被一条直线“切断”（用户圈出的接缝）。
        //   改为 tanh 门：值域 (0,1) 但永不等于 0/1，处处有非零导数 ⇒ 无钳制边界。
        //   陆上（rawLobe 0.1~0.3）仍 ≈0.92~0.99，深海（≤−0.55）≈0。
        double gate = 0.5 * (1.0 + Math.tanh(GATE_SLOPE * (rawLobe - GATE_CENTER)));
        double collision = t.strengthCollision();
        // ★ 2026-12-07：`max(0, strengthConv − collision)` 在两者相等的等值线上
        //   硬钳（斜率突变）⇒ 换成 C∞ 软正部（膝 0.08）。
        double subduction = softPos(t.strengthConv() - collision, SUBDUCTION_KNEE);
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
        //
        //   ★★ 2026-12-06 第三轮：<b>再乘一个到离散边界的软距离门</b>。
        //     convRaw 是"全对加权平均"，但权重只按中垂线贴近度（prox）与远场抑制，
        //     <b>没有"必须靠近边界"的约束</b>：离最近边界 532wu 的点上，几条远场
        //     配对（sn≈−0.65 与 +0.75）的权重几乎相等，交叉处平均值的翻转宽度
        //     只有约 1wu ⇒ dCrust 从 −0.324 跳到 0 ⇒ 地壳 0.41→0.89 ⇒ 地形 32 格断崖
        //     （V2CrustJumpScanProbe：x≈5505wu,z≈10628wu 的直边）。这不是裂谷，
        //     是"远场票平均"在边界之外的伪影。
        //     ⇒ 用 distDiv（到最近离散边界的距离，已带平滑饱和）做高斯软门：
        //       真裂谷边界（几十~几百格内）仍满幅；无离散边界（distDiv→2000wu）
        //       平滑归零。门函数 C∞、无阈值硬切。
        double divergence = softPos(-t.convRaw(), DIVERGENCE_KNEE)
                * divergenceGate(t.distDiv() * horizontalScale);
        double dCrust = (compression + margin - OPEN_THIN * divergence) * gate * feedbackStrength;
        return new FeedbackTerms(gate, collision, subduction, compression, margin, divergence, dCrust);
    }

    /**
     * 反馈分项（生产与诊断共用；数值即生产实际使用的量）。
     *
     * <p>★ 仅供诊断读取，不参与任何决策。字段语义：
     * {@code gate} 陆核门控、{@code strengthCollision}/{@code subduction} 类型化构造强度、
     * {@code compression}/{@code margin} 碰撞增厚/安第斯增厚、
     * {@code divergence} 张裂减薄正部、{@code dCrust} 合计地壳修正。</p>
     */
    private record FeedbackTerms(double gate, double strengthCollision, double subduction,
                                 double compression, double margin, double divergence, double dCrust) {
    }

    /**
     * 诊断只读：与 {@link #rawCrust} 同一口径的扭曲坐标、构造样本与反馈分项。
     *
     * <p>存在的理由：{@code V2CrustStepProbe} 从外面只能采到<b>未扭曲</b>坐标的构造场，
     * 而地壳实际用的是扭曲后坐标。2026-12-06 排查「单点 dCrust=+0.44 尖峰」时，
     * 外部样本在该点 strength 全为 0、与内部行为矛盾，无法定位到具体项。</p>
     *
     * <p>本方法不写入任何缓存、不改变生产产出；仅 {@code diagnostics/**} 调用。</p>
     */
    public FeedbackDiagnostics feedbackDiagnostics(double xBlocks, double zBlocks) {
        double wx = warped(xBlocks, zBlocks, xBlocks, warpX);
        double wz = warped(xBlocks, zBlocks, zBlocks, warpZ);
        TectonicField.Sample t = sampleTectonics(wx / horizontalScale, wz / horizontalScale);
        double lx = wx;
        double lz = wz;
        double rawLobe = lobeField.value(lx, lz);
        if (tectonicField == null || driftBlocks == 0.0) {
            return new FeedbackDiagnostics(wx, wz, lx, lz, rawLobe, t.dist(), t.strengthConv(),
                    t.strengthCollision(), t.strengthDiv(), t.distConv(), t.distDiv(),
                    t.distCollision(), t.convRaw(), 0.0, 0.0, 0.0, 0.0, 0.0);
        }
        lx = wx - driftBlocks * t.plateVelX();
        lz = wz - driftBlocks * t.plateVelZ();
        rawLobe = lobeField.value(lx, lz);
        FeedbackTerms f = feedbackTerms(t, rawLobe);
        return new FeedbackDiagnostics(wx, wz, lx, lz, rawLobe, t.dist(), t.strengthConv(),
                t.strengthCollision(), t.strengthDiv(), t.distConv(), t.distDiv(),
                t.distCollision(), t.convRaw(), f.gate(), f.compression(), f.margin(),
                f.divergence(), f.dCrust());
    }

    /** {@link #feedbackDiagnostics} 的扁平结果（坐标单位：格；距离单位：wu）。 */
    public record FeedbackDiagnostics(double warpedX, double warpedZ, double lobeX, double lobeZ,
                                      double rawLobe, double distToBoundary, double strengthConv,
                                      double strengthCollision, double strengthDiv,
                                      double distConv, double distDiv, double distCollision,
                                      double convRaw, double gate, double compression,
                                      double margin, double divergence, double dCrust) {
    }

    private static double feedbackEnvelope(double distance, double centre, double width, double reach) {
        double u = (distance - centre) / width;
        // ★ 2026-12-07：原 `1 − smooth(reach−width, reach, d)` 在 d < reach−width 处
        //   恒等于 1、d > reach 处恒等于 0 —— 两段钳制的边界都是等值线。
        //   换 tanh 渐隐（中点 reach−width/2、斜率与原 smoothstep 相同），不再有恒等段。
        double cut = 0.5 * (1.0 + Math.tanh((reach - 0.5 * width - distance) / (width / 3.0)));
        return Math.exp(-u * u) * cut;
    }

    /** 张裂减薄的软距离门：C∞，0 格=1，远场平滑归零（无阈值硬切）。 */
    private static double divergenceGate(double distanceBlocks) {
        double u = distanceBlocks / DIVERGENCE_REACH_BLOCKS;
        return Math.exp(-u * u);
    }

    /**
     * C∞ 正部：{@code v ≫ r} 时趋近 {@code v}，{@code v ≪ −r} 时趋近 0，
     * 膝宽由 r 控制（{@link #DIVERGENCE_KNEE}）。
     *
     * <p>不能再用 {@link TectonicField#smoothPos}：它在 {@code |v|>r} 处是
     * <b>硬钳</b>，r 很小时等于把地形沿等值线硬切；本式在整个值域光滑，
     * 只是把钳制边界摊成约 r/|∇v| 宽的缓坡。</p>
     */
    private static double softPos(double v, double r) {
        double t = v / r;
        return t > 0.0 ? v + r * Math.log1p(Math.exp(-t)) : r * Math.log1p(Math.exp(t));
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
                if (acc >= total * landTarget() * CALIBRATION_SHARE) break;
            }
            double computed = quantile - SEA_VALUE;
            globalShift = computed;
            return computed;
        }
    }

    /** 诊断只读：当前世界的 crust 分位阈值。 */
    public double debugShift() {
        return shift();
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
