package com.geogenesis.worldgen.terrain;

/**
 * 构造地壳与海洋局部层（纯 Java）。
 *
 * <p>生产链保留三个入口：</p>
 * <ul>
 *   <li>{@link #base}：连续壳物性 → 统一基底 eBase（{@link UnifiedBaseField} 使用）；</li>
 *   <li>{@link #ageProxy01}：连续年龄代理（V2 物性派生使用）；</li>
 *   <li>{@link #oceanLocalDeltaV2}：V2 深海丘陵 + 窄海沟局部增量。</li>
 * </ul>
 *
 * <p>旧的米制平台模型（{@code CrustField.of} / {@code oceanLocalDelta} /
 * {@code OCEAN_PLATEAU_MODEL}）随 legacy-320 分支一并删除，不再保留并行实现。</p>
 */
public final class CrustField {

    // ============================================================ 常量

    /** 脊轴半宽（wu）——复用 S1。 */
    static final double RIDGE_HALF_WU = LithoPhysical.RIDGE_HALF_WU;              // 120
    /** 年龄饱和距离尺度（wu）——复用 S1。 */
    static final double AGE_REACH_WU = LithoPhysical.AGE_REACH_WU;                // 900
    /** 地幔参考密度——复用 S1。 */
    static final double DENSITY_MANTLE = LithoPhysical.DENSITY_MANTLE;            // 0.95

    /** 年龄年轻化（divProx）的应力整形窗口。 */
    static final double AGE_RESET_MIN = 0.03;
    static final double AGE_RESET_MAX = 0.20;
    /** 年龄重置的轴带窗（wu）。 */
    static final double AGE_AXIS_WU = 150.0;

    private static final long SALT_HILLS = 0x51B7C3A9E24D6081L;
    private static final long HILL_SEED_MIX = 0x9E3779B97F4A7C15L;

    // ============================================================ 统一基底

    /** Unified, plate-independent base from continuous crust properties and H0. */
    public record BaseSample(CrustPropertyField.Sample properties, double buoyancy,
                             double crustE, double backgroundE, double eBase) { }

    /**
     * Fixed global calibration: seed 9139912035078620160, 36000wu window, 36% land.
     *
     * <p>2026-11-22：大陆多尺度骨架进入连续壳物性后重新标定（旧值 0.237823）。</p>
     */
    public static final double UNIFIED_BUOYANCY_SEA_LEVEL = 0.103121;

    /**
     * 浮力 → e 的换算系数。
     *
     * <p>为什么由 3.0 提到 8.0：洋壳成熟浮力 ≈0.053、陆壳 ≈0.248，差 ≈0.195。
     * 系数 3 时该差只折合 0.58e，海侧再乘 127 格/e ⇒ 最深不过几十格，
     * 整片海洋退化成浅色浅海（实测 36000wu 全览无深海、全是碎岛浅滩）。
     * 取 8.0 后差 ≈1.56e：洋底可到 −0.6e（≈−76 格），陆核可到 +0.9e，
     * 深海与大陆两个量级都能容纳。</p>
     */
    public static final double UNIFIED_E_PER_BUOYANCY = 8.0;

    public static BaseSample base(CrustPropertyField.Sample properties, double backgroundE) {
        double buoyancy = properties.thickness() * (DENSITY_MANTLE - properties.density());
        double crustE = (buoyancy - UNIFIED_BUOYANCY_SEA_LEVEL) * UNIFIED_E_PER_BUOYANCY;
        return new BaseSample(properties, buoyancy, crustE, backgroundE, crustE + backgroundE);
    }

    // ======================================================= V2 海洋局部层

    /** V2 米→e：与 {@code V2BaseProvider} 同源（4500 m → 0.92e）。 */
    private static final double V2_METERS_PER_E = 4_500.0 / TerrainScale.V2_LAND_PEAK_E;
    /** V2 深海丘陵振幅（米）：127 格/e ⇒ 400m ≈ 5.2 格。 */
    private static final double V2_ABYSS_HILLS_M = 400.0;
    /** V2 海沟深度目标（米）；实际还受剩余海深收束。 */
    private static final double V2_TRENCH_M = 2_000.0;
    /** V2 海沟横向半宽（wu；e^{-1} 处，全宽约 2 倍）。 */
    private static final double V2_TRENCH_WU = 30.0;
    /** V2 特征与海平面/海床下限之间保留的余量（e）。 */
    private static final double V2_SEABED_MARGIN_E = TerrainScale.SEABED_MARGIN_E;

    /**
     * V2 专用海洋局部增量（e）：深海丘陵 + 窄海沟。
     *
     * @param ts            构造采样；<b>必须是 V2 扭曲坐标下的采样</b>
     *                      （与地壳同源，板界才会弯曲，见 {@code V2BaseProvider.oceanTectonics}）
     * @param age01         洋壳年龄代理（沿用生产年龄场）
     * @param continental01  与高度同源的陆壳占比
     * @param baseE         该点 V2 基面 e（用于按剩余海深收束）
     */
    public static double oceanLocalDeltaV2(TectonicField.Sample ts, double age01,
                                           double continental01, double baseE,
                                           double wx, double wz, long seed) {
        return oceanLocalDeltaV2(ts, age01, continental01, baseE, wx, wz, seed,
                TerrainScale.V2_OCEAN_FLOOR_E);
    }

    /**
     * 带当前剖面海床下限（e）的 V2 海洋局部层重载：{@code oceanFloorE} 由
     * {@link TerrainScale#v2OceanFloorE} 按当前 {@code HeightProfile} 派生，
     * 默认 profile 时与旧接口逐位相同。
     */
    public static double oceanLocalDeltaV2(TectonicField.Sample ts, double age01,
                                           double continental01, double baseE,
                                           double wx, double wz, long seed,
                                           double oceanFloorE) {
        double oceanGate = 1.0 - smoothstep(0.30, 0.70, continental01);
        if (oceanGate <= 0.0) return 0.0;

        // 深海丘陵：500/250/125wu 三倍频，各向同性起伏。
        double hs = valueNoise(wx / 500.0, wz / 500.0, seed ^ SALT_HILLS)
                + 0.5 * valueNoise(wx / 250.0, wz / 250.0, seed ^ (SALT_HILLS + 7919L))
                + 0.25 * valueNoise(wx / 125.0, wz / 125.0, seed ^ (SALT_HILLS + 15811L));
        double sediment = 1.0 - 0.6 * smoothstep(0.15, 0.75, age01);
        double hills = (V2_ABYSS_HILLS_M / V2_METERS_PER_E) * (hs / 1.75 - 0.5) * sediment;

        // 正向起伏不顶穿海面（软收束，不钉成平台）。
        double positiveRoom = Math.max(0.0, -baseE - V2_SEABED_MARGIN_E);
        if (hills > positiveRoom) {
            hills = TectonicField.smoothMin(hills, positiveRoom, TerrainScale.SEABED_SOFT_SAT_E);
        }

        // 海沟：窄负槽；幅度先按剩余海深收束，避免触到海床下限变成平底。
        double trenchWant = (V2_TRENCH_M / V2_METERS_PER_E)
                * smoothstep(0.15, 0.65, ts.conv())
                * Math.exp(-(ts.distRaw() * ts.distRaw())
                        / (V2_TRENCH_WU * V2_TRENCH_WU));
        double depthRoom = Math.max(0.0,
                baseE - oceanFloorE - V2_SEABED_MARGIN_E);
        double trench = -TectonicField.smoothMin(trenchWant, depthRoom, TerrainScale.V2_TRENCH_KNEE_E);

        return (hills + trench) * oceanGate;
    }

    // ============================================================ 年龄代理

    /**
     * 连续年龄代理（0=洋脊新壳，1=老洋壳）：只依赖构造样本的连续场（dist/conv/conv 衰减）。
     */
    public static double ageProxy01(TectonicField.Sample ts) {
        double base = smoothstep(RIDGE_HALF_WU, RIDGE_HALF_WU + AGE_REACH_WU,
                Math.max(0.0, ts.dist()));
        // 重置压到离散边界轴带（±150wu）——交叉淡化区不产生年轻锯齿。
        double axisGate = Math.exp(-(ts.distRaw() * ts.distRaw())
                / (AGE_AXIS_WU * AGE_AXIS_WU));
        double divProx = smoothstep(AGE_RESET_MIN, AGE_RESET_MAX, -ts.conv()) * axisGate;
        return 1.0 - (1.0 - base) * divProx;
    }

    // ============================================================ 数值工具

    /** Hermite smoothstep（两端一阶导为 0，铁律 ④）。 */
    static double smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * 双线性值噪声（C¹，双极性 ±1）——深海丘陵用。
     *
     * <p>实现模式与 {@link TectonicField}{@code valueNoise} 同款；
     * 世界种子经 {@code seed ^ salt} 混入哈希键。</p>
     */
    private static double valueNoise(double x, double z, long key) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double tx = fx * fx * (3 - 2 * fx);
        double tz = fz * fz * (3 - 2 * fz);
        double v00 = unit(hash(key, ix, iz));
        double v10 = unit(hash(key, ix + 1, iz));
        double v01 = unit(hash(key, ix, iz + 1));
        double v11 = unit(hash(key, ix + 1, iz + 1));
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return (a + (b - a) * tz) * 2.0 - 1.0;
    }

    private static long hash(long key, int x, int z) {
        long h = key ^ (Math.abs((long) x) * HILL_SEED_MIX + 0x9E37L)
                ^ (Math.abs((long) z) * 0xC2B2AE3D27D4EB4FL + 0x165667B1L);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return h;
    }

    private static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    private CrustField() { }
}
