package com.geogenesis.worldgen.surface;

import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * S2.5c 风蚀：SoilMachine 型风沙粒子。改表层材料，并把逐格净质量变化交回调用方
 * 换算成高度 —— 风蚀改地形是必然结果，与液滴侵蚀共用同一条 delta 管线（不是开关）。
 *
 * <p>机制对照 {@code 参考/survey/SoilMachine/source/particle/wind.h}：</p>
 * <ul>
 *   <li><b>3D 速度 + 贴地投影</b>：接触时把速度投影到地表切平面
 *       （参考的 {@code cross(cross(speed,n),n)}），飞行时受重力。粒子顺坡爬升，
 *       翻过山脊后腾空，在背风侧落回。</li>
 *   <li><b>接触只侵蚀，飞行才沉降</b>；沉降率按粒度（参考的 {@code suspension}），
 *       一半落上一格、一半落当前格。</li>
 *   <li><b>粒子绑定一种搬运粒度</b>：出发地没有可蚀粒度就立即失效；
 *       只从含该粒度的地面起沙。</li>
 * </ul>
 *
 * <p><b>与参考的三处差异（本项目约束所需）</b>：</p>
 * <ol>
 *   <li><b>不做 reference 式逐层改高 + cascade</b>：参考直接改层高并把沙丘崩落成坡；
 *       本项目只把每格净质量变化按“厚度=高度”换算后回灌地形 delta 场（见
 *       {@code ParticleTile.applyWindHeights}），不做单粒层几何与崩塌。</li>
 *   <li><b>接触捕获</b>：落到不可蚀、湿或水面时卸下载荷。参考里这种粒子会一直滑到出界、
 *       载荷凭空消失；无限世界必须守恒，所以改为就地沉降。</li>
 *   <li><b>halo + 全局粒子集</b>：在 owner 外读 {@link SurfaceHalo}，让上游来沙进入本 tile；
 *       只写回 owner。粒子由（世界格, 序号）确定、按世界行优先序处理，不依赖 tile
 *       ⇒ 相邻 tile 对重叠区模拟的是同一批粒子、同一个相对次序，一格的侵蚀/沉积只由
 *       拥有它的 tile 写回一次，跨 tile 精确守恒、无接缝。单粒输运距离封顶
 *       {@code reach <= halo/2}，保证它的全部作用范围都落在相关 tile 的仿真域内。</li>
 * </ol>
 *
 * <p>干湿与风速都是 smoothstep 渐变，不做硬阈值切换。在 SurfaceTile 构建时执行一次，
 * 早于水文写回：此时河湖掩膜未知，只有海面；干湿由降水决定。</p>
 *
 * <p>一遍 = 一次风沙事件。输运距离用三角分布（短距与封顶处密度都为 0），
 * 不让所有粒子在同一距离上停住。</p>
 */
public final class WindErosion {
    public static final int SAND = 0;
    public static final int SILT = 1;
    public static final int CLAY = 2;

    private static final int GRAINS = 3;
    private static final double CONTACT_EPS = 1e-9;
    private static final double TAKEOFF_EPS = 1e-4;
    /** 低速终止（参考的 {@code length(speed) < 0.01}）；本项目改为就地落回，不丢载荷。 */
    private static final double STOP_SPEED = 0.01;
    private static final double MIN_MASS = 1e-9;

    /** 起沙系数：黏土有黏性，最难起沙。 */
    private static final double[] PICKUP = {1.00, 0.80, 0.15};
    /** 飞行沉降率（每步卸载比例）：砂先落，粉砂次之，黏土悬浮最久。 */
    private static final double[] SUSPENSION = {0.20, 0.06, 0.03};
    /** 起沙后的垂直初速（格/步）：细粒更容易被掀到高处。 */
    private static final double[] REBOUND = {0.25, 0.32, 0.40};

    /**
     * W1-A 湿岸阻尼：按共享环境的汇流场（{@code dis}）识别谷底/河岸，阻尼起沙。
     *
     * <p>风蚀在 tile 构建时跑，早于水文写回，拿不到河湖掩膜；但侵蚀核自己的汇流场
     * 就是高召回的河道代理（实测 top10% recall 0.974、precision 0.16）。这里只用它
     * <b>降低可蚀度</b>（谷底更湿），<b>不做水面捕获</b> —— 水面捕获仍只认海面，
     * 避免把大量非河道格误当水体吞沙。</p>
     *
     * <p>{@code dis} 在格单位（相对流量）；{@code WET_DIS0/WET_DIS1} 之间 smoothstep 渐变，
     * 不做硬阈值。数值来自 W0.6 实测：河道均 16.1 vs 外部 2.36。</p>
     */
    public static final double WET_DIS0 = 4.0, WET_DIS1 = 10.0;

    /** 汇流场 → 湿岸权重（0 = 干，1 = 湿）；非有限值按干处理。 */
    public static double wetness(double discharge) {
        if (!(discharge > WET_DIS0)) return 0.0;
        return smoothstep(WET_DIS0, WET_DIS1, discharge);
    }

    private WindErosion() { }

    /**
     * 风蚀参数。默认＝深时档（48 粒/格、容量 0.10、强度 0.30）：水蚀 delta 是深时量级
     * （±0.22 e），风蚀按 0.03 块的“微风档”在方块量化下不可见、时间尺度也对不上；
     * 深时档仍保守（供沙开时高度均值 ~0.12 块、max ~0.7、方块台阶 ~11%）。
     */
    public record Params(
            int particlesPerCell,
            int reach,
            int maxSteps,
            int halo,
            double windSpeedCells,
            double gravity,
            double windDominance,
            double windFriction,
            double minWind,
            double fullWind,
            double dryPrecip,
            double wetPrecip,
            double roughness,
            double capacity,
            double strength,
            double capture) {

        public static Params defaults() { return builder().build(); }

        /** 诊断 A/B 调参用；生产用 {@link #defaults()}。 */
        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private int particlesPerCell = 48;
            private int reach = 20;
            private int maxSteps = 96;
            private int halo = 40;
            private double windSpeedCells = 1.6;
            private double gravity = 0.08;
            private double windDominance = 0.20;
            private double windFriction = 0.80;
            private double minWind = 0.30;
            private double fullWind = 0.60;
            private double dryPrecip = 0.25;
            private double wetPrecip = 0.60;
            private double roughness = 0.04;
            private double capacity = 0.10;
            private double strength = 0.30;
            private double capture = 0.35;

            public Builder particlesPerCell(int v) { particlesPerCell = v; return this; }
            public Builder reach(int v) { reach = v; return this; }
            public Builder maxSteps(int v) { maxSteps = v; return this; }
            public Builder halo(int v) { halo = v; return this; }
            public Builder windSpeedCells(double v) { windSpeedCells = v; return this; }
            public Builder gravity(double v) { gravity = v; return this; }
            public Builder windDominance(double v) { windDominance = v; return this; }
            public Builder windFriction(double v) { windFriction = v; return this; }
            public Builder minWind(double v) { minWind = v; return this; }
            public Builder fullWind(double v) { fullWind = v; return this; }
            public Builder dryPrecip(double v) { dryPrecip = v; return this; }
            public Builder wetPrecip(double v) { wetPrecip = v; return this; }
            public Builder roughness(double v) { roughness = v; return this; }
            public Builder capacity(double v) { capacity = v; return this; }
            public Builder strength(double v) { strength = v; return this; }
            public Builder capture(double v) { capture = v; return this; }

            public Params build() {
                if (!(2 * reach <= halo)) throw new IllegalArgumentException("reach must be <= halo/2");
                return new Params(particlesPerCell, reach, maxSteps, halo, windSpeedCells, gravity,
                        windDominance, windFriction, minWind, fullWind, dryPrecip, wetPrecip,
                        roughness, capacity, strength, capture);
            }
        }
    }

    /**
     * owner 内的变化统计，外加全域（含 halo）守恒账。
     * <ul>
     *   <li>全域守恒：{@code removed == deposited + toWater + exported}。</li>
     *   <li>owner 账：{@code ownerDelta == ownerDeposited − ownerRemoved}；差额是穿过
     *       owner 边界净流出的部分，由下游 tile 写回。</li>
     * </ul>
     */
    public record Result(int changed, double ownerDelta, double meanAbsDelta, double maxDelta,
                         double removed, double deposited, double toWater, double exported,
                         double ownerRemoved, double ownerDeposited, long steps) { }

    /**
     * 在共享状态上跑一遍风蚀并写回 owner。
     *
     * @param tile     生产 SurfaceTile（就地修改材料）
     * @param worldSeed 世界种子；粒子身份 = （世界格, 序号），与 tile 无关
     * @param halo     owner 外环境；null 表示不取 halo（只用于单 tile 夹具）
     * @param cancelled 取消检查，可为 null
     */
    public static Result apply(SurfaceTile tile, Params p, long worldSeed, SurfaceHalo halo,
                               BooleanSupplier cancelled) {
        return apply(tile, p, worldSeed, halo, cancelled, null, null);
    }

    /**
     * @param out     诊断：仿真域（owner + halo，行优先、原点 = owner − halo）终态三种细粒质量
     * @param netMass 逐格净质量变化（块当量，正 = 堆积、负 = 吹蚀），供调用方映射成高度。
     *                风蚀与水蚀共用同一条 delta 管线：高度是必然结果，不是开关。
     */
    public static Result apply(SurfaceTile tile, Params p, long worldSeed, SurfaceHalo halo,
                               BooleanSupplier cancelled, double[][] out, double[] netMass) {
        Domain d = new Domain(tile, p, halo);
        d.run(worldSeed, cancelled);
        if (out != null) for (int g = 0; g < GRAINS; g++) System.arraycopy(d.mass[g], 0, out[g], 0, d.n * d.n);
        return d.writeBack(tile, netMass);
    }

    /** 取消即抛，绝不发布半成品（与侵蚀 tile 同口径）。 */
    private static void check(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted()
                || (cancelled != null && cancelled.getAsBoolean())) {
            throw new CancellationException("wind erosion cancelled");
        }
    }

    static double hash01(long seed, int i, int salt) {
        long h = seed ^ (i * 0x9E3779B97F4A7C15L) ^ (salt * 0xBF58476D1CE4E5B9L);
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double smoothstep(double a, double b, double x) {
        if (b <= a) return x < a ? 0.0 : 1.0;
        double t = (x - a) / (b - a);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    /** 仿真域：owner + halo。数组下标 = z·n + x，坐标为域内整数格。 */
    private static final class Domain {
        final Params p;
        final int side, halo, n, originX, originZ;
        /** 地面高度，wu 当量（block / cellBlocks），坡度才与水平格同单位。 */
        final double[] ground, windX, windZ, erodible, gravel;
        final double[][] mass = new double[GRAINS][];
        final boolean[] water, has, owner;
        /** 全域（含 halo）逐格细粒质量的初始值；净变化要回灌地形高度。 */
        final double[] beforeFine;
        double removed, deposited, toWater, exported, ownerRemoved, ownerDeposited;
        long steps;

        Domain(SurfaceTile tile, Params p, SurfaceHalo haloReader) {
            this.p = p;
            side = tile.size();
            halo = Math.max(0, p.halo());
            n = side + 2 * halo;
            originX = tile.originX() - halo;
            originZ = tile.originZ() - halo;
            int cells = n * n;
            ground = new double[cells];
            windX = new double[cells];
            windZ = new double[cells];
            erodible = new double[cells];
            gravel = new double[cells];
            water = new boolean[cells];
            has = new boolean[cells];
            owner = new boolean[cells];
            beforeFine = new double[cells];
            for (int g = 0; g < GRAINS; g++) mass[g] = new double[cells];
            fill(tile, haloReader);
        }

        private void fill(SurfaceTile tile, SurfaceHalo haloReader) {
            double invCell = 1.0 / tile.cellBlocks();
            for (int z = 0; z < n; z++) {
                for (int x = 0; x < n; x++) {
                    int i = z * n + x, wx = originX + x, wz = originZ + z;
                    boolean inOwner = x >= halo && x < halo + side
                            && z >= halo && z < halo + side;
                    SurfaceHalo.Column c = null;
                    if (!inOwner) {
                        if (haloReader == null) continue;
                        c = haloReader.column(wx, wz);
                        if (c == null || !Double.isFinite(c.groundY())) continue;
                    }
                    double reg = inOwner ? tile.regolithBlocks(wx, wz)
                            : c.material() == null ? 0 : c.material().regolithBlocks();
                    ground[i] = (inOwner ? tile.groundY(wx, wz) : c.groundY()) * invCell;
                    windX[i] = inOwner ? tile.windX(wx, wz) : c.windX();
                    windZ[i] = inOwner ? tile.windZ(wx, wz) : c.windZ();
                    water[i] = inOwner
                            ? tile.seaMask(wx, wz) || tile.lakeMask(wx, wz)
                                    || tile.channelMask(wx, wz)
                            : c.water();
                    // W1-A：湿岸阻尼（汇流场代理）—— 只降低可蚀度，不做水面捕获。
                    // W4c：海岸带湿润（共享环境 shoreWetness）并入同一湿岸阻尼；只降低
                    // 起沙可蚀度，不改水面捕获/落水卸载，不另写风沙公式。
                    double wet = wetness(inOwner ? tile.discharge(wx, wz) : c.discharge());
                    double shore = inOwner ? tile.shoreWetness(wx, wz) : c.shoreWetness();
                    double damp = 1.0 - (1.0 - wet) * (1.0 - shore);
                    erodible[i] = water[i] ? 0
                            : climateFactor(inOwner ? tile.precipitation(wx, wz) : c.precipitation(),
                                    Math.hypot(windX[i], windZ[i])) * (1.0 - damp);
                    mass[SAND][i] = reg * (inOwner ? tile.sand(wx, wz) : c.material().sand());
                    mass[SILT][i] = reg * (inOwner ? tile.silt(wx, wz) : c.material().silt());
                    mass[CLAY][i] = reg * (inOwner ? tile.clay(wx, wz) : c.material().clay());
                    gravel[i] = reg * (inOwner ? tile.gravel(wx, wz) : c.material().gravel());
                    has[i] = true;
                    owner[i] = inOwner;
                    beforeFine[i] = fine(i);
                }
            }
            applyWindExposure();
        }

        /**
         * 风蚀的高度/地形暴露因子：迎风面高于上风地面、或位于局部脊线时更易起沙；
         * 背风洼地/谷底受地形遮蔽，起沙减弱。ground 数组已是 wu 高度当量，差分即坡度尺度。
         */
        private void applyWindExposure() {
            for (int z = halo; z < halo + side; z++) {
                for (int x = halo; x < halo + side; x++) {
                    int i = z * n + x;
                    if (!has[i] || water[i] || erodible[i] <= 0.0) continue;
                    double speed = Math.hypot(windX[i], windZ[i]);
                    if (speed < 1e-9) continue;
                    double ux = windX[i] / speed, uz = windZ[i] / speed;
                    double up2 = groundAt(x - (int) Math.round(ux * 2.0), z - (int) Math.round(uz * 2.0), i);
                    double up4 = groundAt(x - (int) Math.round(ux * 4.0), z - (int) Math.round(uz * 4.0), i);
                    double up = 0.65 * up2 + 0.35 * up4;
                    double avg4 = 0.25 * (ground[i - 1] + ground[i + 1]
                            + ground[i - n] + ground[i + n]);
                    double rise = ground[i] - up;
                    double crest = ground[i] - avg4;
                    double exposure = smoothstep(-0.35, 0.45, 0.65 * rise + 0.35 * crest);
                    erodible[i] *= 0.55 + 0.90 * exposure;
                }
            }
        }

        private double groundAt(int x, int z, int fallback) {
            if (x < 0 || z < 0 || x >= n || z >= n) return ground[fallback];
            int i = z * n + x;
            return has[i] ? ground[i] : ground[fallback];
        }

        /** 干燥度 × 风速，各自 smoothstep；两者都低才可蚀。 */
        private double climateFactor(double precip, double speed) {
            return (1.0 - smoothstep(p.dryPrecip(), p.wetPrecip(), precip))
                    * smoothstep(p.minWind(), p.fullWind(), speed);
        }

        /**
         * 全局粒子集：粒子由（世界种子, 世界格, 序号）确定，按世界行优先序处理。
         * 相邻 tile 的仿真域重叠时，处理的是同一批粒子、同一个相对次序。
         */
        private void run(long worldSeed, BooleanSupplier cancelled) {
            Particle particle = new Particle(this);
            int perCell = p.particlesPerCell();
            long tick = 0;
            for (int z = 0; z < n; z++) {
                for (int x = 0; x < n; x++) {
                    if (!has[z * n + x]) continue;
                    long key = worldSeed ^ ((originX + x) * 0x9E3779B97F4A7C15L)
                            ^ ((originZ + z) * 0xC2B2AE3D27D4EB4FL);
                    for (int k = 0; k < perCell; k++) {
                        if ((++tick & 1023) == 0) check(cancelled);
                        particle.launch(key, x, z, k);
                        particle.travel();
                    }
                }
            }
        }

        /** 出发地按「可蚀供给 × 起沙系数」抽一种粒度；没有可蚀粒度返回 -1（粒子失效）。 */
        private int spawnGrain(long key, int k, int i) {
            if (erodible[i] <= 0) return -1;
            double w0 = mass[SAND][i] * PICKUP[SAND];
            double w1 = mass[SILT][i] * PICKUP[SILT];
            double w2 = mass[CLAY][i] * PICKUP[CLAY];
            double sum = w0 + w1 + w2;
            if (sum <= MIN_MASS) return -1;
            double r = hash01(key, k, 3) * sum;
            if ((r -= w0) < 0) return SAND;
            return (r -= w1) < 0 ? SILT : CLAY;
        }

        /** 地面本身能否提供该粒度（与粒子是否满载无关）。 */
        private boolean canErode(int i, int g) {
            return erodible[i] > 0 && mass[g][i] > MIN_MASS;
        }

        /** 起沙量 = 起沙系数 × 地表份额 × 撞击力 × 可蚀度，受载荷上限约束。 */
        private double erode(int i, int g, double speed, double impact, double load) {
            double m = mass[g][i];
            if (m <= MIN_MASS || erodible[i] <= 0 || load >= p.capacity()) return 0;
            double force = speed * impact * erodible[i] * p.strength()
                    * (1.0 - load / p.capacity());
            double take = Math.min(m, PICKUP[g] * (m / (fine(i) + gravel[i])) * force);
            mass[g][i] -= take;
            removed += take;
            if (owner[i]) ownerRemoved += take;
            return take;
        }

        private void depositAt(int i, int g, double amount) {
            if (amount <= 0) return;
            if (!has[i] || water[i]) { toWater += amount; return; }
            mass[g][i] += amount;
            deposited += amount;
            if (owner[i]) ownerDeposited += amount;
        }

        /** 邻格无数据（域边）时退回本格，不让 0 高度伪造法线。 */
        private double groundOr(int i, double fallback) { return has[i] ? ground[i] : fallback; }

        private double fine(int i) { return mass[SAND][i] + mass[SILT][i] + mass[CLAY][i]; }

        Result writeBack(SurfaceTile tile, double[] netMass) {
            int changed = 0;
            double sumAbs = 0, maxDelta = 0, net = 0;
            for (int z = 0; z < side; z++) {
                for (int x = 0; x < side; x++) {
                    int i = (z + halo) * n + (x + halo);
                    int wx = tile.originX() + x, wz = tile.originZ() + z;
                    double reg = fine(i) + gravel[i];
                    tile.setMaterial(wx, wz, reg <= MIN_MASS ? SurfaceMaterial.EMPTY
                            : new SurfaceMaterial(reg, mass[SAND][i] / reg, mass[SILT][i] / reg,
                                    mass[CLAY][i] / reg, gravel[i] / reg,
                                    tile.solutePotential(wx, wz)));
                    double d = fine(i) - beforeFine[i];
                    if (Math.abs(d) > MIN_MASS) changed++;
                    sumAbs += Math.abs(d);
                    maxDelta = Math.max(maxDelta, Math.abs(d));
                    net += d;
                }
            }
            // 全域净质量变化（含 halo）：调用方映射成高度写回同一条 delta 场。
            // halo 也要写：exactP 的 4-owner 混合会在 owner 边界读邻居 tile 的 halo 场，
            // 只写 owner 会出现边界稀释带。
            if (netMass != null) {
                for (int i = 0; i < n * n; i++) netMass[i] = fine(i) - beforeFine[i];
                smooth(netMass);
            }
            return new Result(changed, net, sumAbs / (side * side), maxDelta,
                    removed, deposited, toWater, exported, ownerRemoved, ownerDeposited, steps);
        }

        /**
         * 高度响应的 5×5 平滑（两遍可分离 1-2-1，sum 不变）。
         *
         * <p>为什么必须平滑：逐格净质量带粒子噪声，直接换算高度会在方块 floor 量化下
         * 变成"盐胡椒"单格台阶（实测散点 4~11%）；平滑后台阶沿风蚀/沉积条带成连续台地。
         * 材料本身<b>不平滑</b>（质量守恒与份额分选保持逐格精确）。</p>
         */
        private void smooth(double[] v) {
            double[] tmp = new double[n * n];
            for (int pass = 0; pass < 2; pass++) {
                for (int z = 0; z < n; z++) {
                    int row = z * n;
                    for (int x = 0; x < n; x++) {
                        int i = row + x;
                        int l = x > 0 ? i - 1 : i, r = x + 1 < n ? i + 1 : i;
                        tmp[i] = 0.25 * v[l] + 0.5 * v[i] + 0.25 * v[r];
                    }
                }
                for (int z = 0; z < n; z++) {
                    for (int x = 0; x < n; x++) {
                        int i = z * n + x;
                        int u = z > 0 ? i - n : i, d = z + 1 < n ? i + n : i;
                        v[i] = 0.25 * tmp[u] + 0.5 * tmp[i] + 0.25 * tmp[d];
                    }
                }
            }
        }
    }

    /** 单个风沙粒子；Domain 复用同一实例，不逐粒子分配。 */
    private static final class Particle {
        private final Domain d;
        private final Params p;
        private double px, pz, hgt, vx, vy, vz, load, budget;
        private int grain, from, to, ix, iz, jx, jz;
        private boolean alive;

        Particle(Domain d) { this.d = d; this.p = d.p; }

        /** 出生在世界格 (x,z) 内；输运预算 = 三角分布，均值 reach/2，两端密度为 0。 */
        void launch(long key, int x, int z, int k) {
            px = x + hash01(key, k, 1);
            pz = z + hash01(key, k, 2);
            ix = cell(px);
            iz = cell(pz);
            from = iz * d.n + ix;
            grain = d.spawnGrain(key, k, from);
            alive = grain >= 0;
            if (!alive) return;
            hgt = d.ground[from];
            vx = d.windX[from] * p.windSpeedCells();
            vz = d.windZ[from] * p.windSpeedCells();
            vy = 0;
            load = 0;
            budget = p.reach() * 0.5 * (hash01(key, k, 4) + hash01(key, k, 5));
        }

        void travel() {
            for (int step = 0; alive && step < p.maxSteps(); step++) {
                move();
                if (alive) interact();
            }
            if (alive) d.depositAt(from, grain, load);
        }

        /** 对应参考 {@code WindParticle::move}：贴地投影 / 重力，再向环境风松弛。 */
        private void move() {
            int n = d.n;
            double gy = d.ground[from];
            if (hgt < gy) hgt = gy;                                 // no-clip
            if (hgt > gy + CONTACT_EPS || vy > TAKEOFF_EPS) {
                vy -= p.gravity();                                  // 飞行
            } else {
                project();                                          // 接触：切平面投影
            }
            double dom = p.windDominance();
            vx += (d.windX[from] * p.windSpeedCells() - vx) * dom;
            vy -= vy * dom;
            vz += (d.windZ[from] * p.windSpeedCells() - vz) * dom;
            px += vx; pz += vz; hgt += vy;
            d.steps++;
            budget -= Math.hypot(vx, vz);
            if (px < 0 || pz < 0 || px >= n || pz >= n) { leave(); return; }
            jx = cell(px);
            jz = cell(pz);
            to = jz * n + jx;
            if (!d.has[to]) { leave(); return; }
            if (budget <= 0 || Math.abs(vx) + Math.abs(vy) + Math.abs(vz) < STOP_SPEED) {
                d.depositAt(to, grain, load);                      // 输运距离用尽 / 风停即落
                alive = false;
            }
        }

        private void leave() { d.exported += load; alive = false; }

        /** 参考取整格位（{@code round(pos)}）；边界值钳到 n−1，防止 round(n−ε) 越界。 */
        private int cell(double v) { return Math.min(d.n - 1, (int) Math.round(v)); }

        /** 对应参考 {@code WindParticle::interact}：接触只蚀，飞行才沉降。 */
        private void interact() {
            double gj = d.ground[to];
            if (hgt <= gj + CONTACT_EPS) contact(gj);
            else settleInFlight();
            ix = jx; iz = jz; from = to;
        }

        private void contact(double gj) {
            if (d.water[to]) { d.toWater += load; alive = false; return; }
            double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
            double impact = Math.max(0, gj - hgt) + p.roughness();
            double take = d.erode(to, grain, speed, impact, load);
            if (take > 0) {
                load += take;
                vy += REBOUND[grain];
            } else if (load > 0 && !d.canErode(to, grain)) {
                // 不可蚀地面（湿、缺该粒度）：就地捕获。
                // 满载但地面仍可蚀的粒子不卸载，继续带着走（同参考）。
                double dep = load * p.capture();
                d.depositAt(to, grain, dep);
                load -= dep;
            }
        }

        /** 飞行沉降：按 suspension 卸载，一半落上一格、一半落当前格（同参考）。 */
        private void settleInFlight() {
            if (load <= 0) return;
            double half = load * SUSPENSION[grain] * 0.5;
            d.depositAt(from, grain, half);
            d.depositAt(to, grain, half);
            load -= 2 * half;
        }

        /** {@code v ← mix(v, v − (v·n)n, windFriction)}。 */
        private void project() {
            int n = d.n;
            int x1 = ix + (ix < n - 1 ? 1 : 0), x0 = ix - (ix > 0 ? 1 : 0);
            int z1 = iz + (iz < n - 1 ? 1 : 0), z0 = iz - (iz > 0 ? 1 : 0);
            int row = iz * n;
            double self = d.ground[from];
            double ddx = (d.groundOr(row + x1, self) - d.groundOr(row + x0, self)) / (x1 - x0);
            double ddz = (d.groundOr(z1 * n + ix, self) - d.groundOr(z0 * n + ix, self)) / (z1 - z0);
            double nx = -ddx, ny = 1.0, nz = -ddz;
            double inv = 1.0 / Math.sqrt(nx * nx + ny * ny + nz * nz);
            nx *= inv; ny *= inv; nz *= inv;
            double dot = vx * nx + vy * ny + vz * nz;
            double f = p.windFriction();
            vx += (vx - dot * nx - vx) * f;
            vy += (vy - dot * ny - vy) * f;
            vz += (vz - dot * nz - vz) * f;
        }
    }
}
