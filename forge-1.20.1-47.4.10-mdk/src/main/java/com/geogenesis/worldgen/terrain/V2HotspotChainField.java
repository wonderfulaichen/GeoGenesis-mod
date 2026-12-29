package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.noise.Noises;
import com.geogenesis.worldgen.noise.Simplex;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * V2 热点链（hotspot seamount chain）——板内热点随板块运动留下的火山锥链。
 *
 * <p><b>来源</b>：{@code 参考/terrain/wegener} 的 {@code MacroTerrain.hotspots} /
 * {@code hotspotSite} / {@code volcanoChain}（MIT）。机制同构：每 {@code HS_GRID}
 * 格以 {@code HS_PROB} 放一个热点，沿板块运动方向按 {@code HS_TRAIL} 排 {@code HS_COUNT}
 * 座锥；最新锥（j=0）最高、可局部出水，越老越沉，{@code j≥3} 变成平顶海山（Guyot）。</p>
 *
 * <p><b>为什么不按直线等距</b>（用户口径「要自然，像岛屿那样」）：
 * <ul>
 *   <li>链方向 = 热点处板块速度 + 低频弯曲噪声；</li>
 *   <li>每座间距、横向偏移、半径、峰高都有独立噪声抖动；</li>
 *   <li>每座主锥再带 2 个寄生锥（偏移/扁率/朝向随机），轮廓不是圆盘；</li>
 *   <li>域扭曲幅度随锥半径缩放，锥面/坡脚被揉碎。</li>
 * </ul>
 * 最新锥的出水高度受 {@link #HS_EMERGE_E} 限制，只露峰顶。</p>
 *
 * <p>位置：放在 main 层（与 {@code V2BaseProvider} 同侧），因为 {@code MorphTerrainSampler}
 * 需要调用它，而 main 不依赖 {@code src/v2}。仅 V2 生产接线；常量见
 * {@code docs/reference/PARAMETERS-V2.md} 附录。</p>
 */
public final class V2HotspotChainField {
    /** 热点格距（块）。 */
    static final double HS_GRID = 11_000.0;
    /** 每格出现热点的概率（wegener 0.40；为海洋窗口可见性取 0.55）。 */
    static final double HS_PROB = 0.55;
    /** 每条链的锥数。 */
    static final int HS_COUNT = 6;
    /** 锥间距（块）：6 座跨约 9000wu，8000wu 窗口能看到 4~5 座，链感可辨。 */
    static final double HS_TRAIL = 1_800.0;
    /** 主锥底半径范围（块）：热点岛要能在 8000~12000wu 视窗里当可观测地标。 */
    static final double HS_RADIUS_MIN = 260.0;
    static final double HS_RADIUS_MAX = 620.0;
    /** 最新锥峰高（e）；每老一座下沉 {@link #HS_SUBSIDE_E}。 */
    static final double HS_PEAK_E = 0.85;
    static final double HS_SUBSIDE_E = 0.18;
    /** 最新锥允许出水高度（e，≈38 格）；j=1 只允许 1/3。 */
    static final double HS_EMERGE_E = 0.30;
    /** 链方向低频摆动幅度（rad）。 */
    static final double HS_DIR_WOBBLE = 0.35;
    /** 链横向摆动（× 间距）。 */
    static final double HS_SIDE_WOBBLE = 0.22;
    /** 锥中心基面浅于此值就跳过（陆上热点留给后续批次）。 */
    static final double HS_MIN_WATER_E = -0.10;
    /** 搜索半径（热点格）：链长 (COUNT-1)×TRAIL ≈ 13000，2 格已覆盖。 */
    static final int HS_SEARCH = 2;
    private static final int CACHE_LIMIT = 4096;

    private final long seed;
    private final Simplex shapeNoise;
    private final Simplex dirNoise;
    private final BiFunction<Double, Double, TectonicField.Sample> tectonics;
    private final ConcurrentHashMap<Long, double[][]> chains = new ConcurrentHashMap<>();

    /**
     * @param tectonics 热点处构造采样（取 {@code plateVelX/Z} 决定链方向）
     */
    public V2HotspotChainField(long seed,
                               BiFunction<Double, Double, TectonicField.Sample> tectonics) {
        this.seed = seed;
        this.shapeNoise = new Simplex(41);
        this.dirNoise = new Simplex(43);
        Noises.seedAll(shapeNoise, seed, 0);
        Noises.seedAll(dirNoise, seed, 0);
        this.tectonics = tectonics;
    }

    /** 诊断只读：坐标所在热点格的链（空数组 = 该格无热点）。 */
    public double[][] debugChainAt(double x, double z) {
        return chainOf((long) Math.floor(x / HS_GRID), (long) Math.floor(z / HS_GRID));
    }

    /**
     * 当前点的热点链增量。
     *
     * @return {@code [delta, emerge]}：高度增量（e）与允许出水余量（e）
     */
    public double[] compute(double x, double z, double baseE) {
        // ★ 2026-12-09 修硬切：旧版 `if (baseE > HS_MIN_WATER_E) return` 是硬阈值，
        //   锥体在浅海边缘沿等值线被一刀切掉（用户圈图：突然的直线断裂）。
        //   现改为 0.08e 宽的 smoothstep 淡出，锥体在浅海连续消失。
        double water = 1.0 - smoothstep(HS_MIN_WATER_E - 0.08, HS_MIN_WATER_E, baseE);
        if (water <= 0.0) return new double[]{0.0, 0.0};
        long gx0 = (long) Math.floor(x / HS_GRID);
        long gz0 = (long) Math.floor(z / HS_GRID);
        double bestDelta = 0.0;
        double bestEmerge = 0.0;
        for (long gz = gz0 - HS_SEARCH; gz <= gz0 + HS_SEARCH; gz++) {
            for (long gx = gx0 - HS_SEARCH; gx <= gx0 + HS_SEARCH; gx++) {
                double[][] chain = chainOf(gx, gz);
                for (double[] cone : chain) {
                    double r = cone[2];
                    double dx = x - cone[0];
                    double dz = z - cone[1];
                    // ★★ 2026-12-09 修「机械化横直线」：旧阈值 r*1.25 小于各向异性
                    //   上限 1.32 ⇒ 1.25r~1.32r 之间仍有效的锥体被矩形剪枝整块跳过，
                    //   剪枝边界 dx/dz = 1.25r 是一条笔直的水平/垂直直线（用户圈图）。
                    //   阈值改为 1.5r（> 1.32 上限），剪枝只裁掉恒为 0 的区域。
                    if (Math.abs(dx) > r * 1.5 || Math.abs(dz) > r * 1.5) continue;

                    // 域扭曲：幅度 0.35r、波长 700wu —— 梯度 ~0.3，远低于 Jacobian
                    // 折叠阈值（0.65r/550wu 会在锥面留直线折痕，用户圈图）。
                    double wamp = r * 0.35;
                    double wx = x + shapeNoise.compute(x / 700.0, z / 700.0) * wamp;
                    double wz = z + shapeNoise.compute(x / 700.0 + 31.7, z / 700.0) * wamp;
                    double[] local = VolcanicShape.anisoRotate(wx - cone[0], wz - cone[1],
                            cone[6], cone[4], cone[5]);
                    double d = Math.hypot(local[0], local[1]) / r;
                    if (d >= 1.0) continue;
                    double contrib = VolcanicShape.profile((int) cone[7], d, cone[3]);
                    // 多锥叠加用 C¹ smoothMax：硬 max 在锥与锥相等处留折痕。
                    bestDelta = smoothMax(bestDelta, contrib, 0.012);

                    // 出水只给峰顶：按锥顶权重衰减，且不超过该锥的 emerge 配额。
                    double apex = 1.0 - smoothstep(0.12, 0.55, d);
                    bestEmerge = smoothMax(bestEmerge, cone[8] * apex, 0.01);
                }
            }
        }
        if (bestDelta > 0.0) {
            // 峰顶最多高出海面 emerge（smoothMin 保持 C¹）。
            double cap = -baseE + bestEmerge;
            bestDelta = TectonicField.smoothMin(bestDelta, cap, 0.03);
        }
        // 浅海淡出：增量与出水配额一起缩放，锥体连续消失、不留截断边。
        return new double[]{bestDelta * water, bestEmerge * water};
    }

    /** 热点格 → 链（带缓存）。链元素 {@code [x,z,r,peakE,asx,asz,ang,shape,emerge]}。 */
    private double[][] chainOf(long gx, long gz) {
        // ★ 2026-12-29：缓存键必须一一映射；原 mix64(gx*C1 ^ gz*C2 ^ seed) 有系统性碰撞
        //   （(-a,b) 与 (a,-b) 同 key）⇒ 缓存命中会返回镜像格的链，产出随采样顺序漂移。
        long key = cellKey(gx, gz);
        double[][] cached = chains.get(key);
        if (cached != null) return cached;
        double[][] built = buildChain(gx, gz);
        if (chains.size() > CACHE_LIMIT) chains.clear();
        chains.put(key, built);
        return built;
    }

    private double[][] buildChain(long gx, long gz) {
        long h = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed ^ 0x51L);
        if ((h & 0xFFFFL) >= (long) (HS_PROB * 65536.0)) return new double[0][];

        // 热点中心：格内抖动 ±35%，避免规则网格点列。
        double hx = (gx + 0.5 + 0.7 * (hash01(h, 1) - 0.5)) * HS_GRID;
        double hz = (gz + 0.5 + 0.7 * (hash01(h, 2) - 0.5)) * HS_GRID;

        // 链方向 = 热点处板块速度方向 + 低频弯曲。
        double dir = 0.0;
        TectonicField.Sample ts = tectonics.apply(hx, hz);
        if (ts != null && (Math.abs(ts.plateVelX()) + Math.abs(ts.plateVelZ()) > 1e-6)) {
            dir = Math.atan2(ts.plateVelZ(), ts.plateVelX());
        }
        dir += HS_DIR_WOBBLE * dirNoise.compute(hx / 9_000.0, hz / 9_000.0);
        double ux = Math.cos(dir);
        double uz = Math.sin(dir);
        double px = -uz;
        double pz = ux;

        double[][] out = new double[HS_COUNT][];
        for (int j = 0; j < HS_COUNT; j++) {
            long cj = mix64(h ^ (0xB7L + j * 29L));
            double trail = j * HS_TRAIL
                    * (0.82 + 0.36 * hash01(cj, 3));
            double side = HS_TRAIL * HS_SIDE_WOBBLE
                    * (0.5 + 0.9 * hash01(cj, 4)) * (hash01(cj, 5) < 0.5 ? -1.0 : 1.0);
            double cx = hx + ux * trail + px * side;
            double cz = hz + uz * trail + pz * side;
            double r = lerp(HS_RADIUS_MIN, HS_RADIUS_MAX, hash01(cj, 6))
                    * (0.75 + 0.5 * hash01(cj, 7));
            double peak = HS_PEAK_E * (0.72 + 0.55 * hash01(cj, 8)) - HS_SUBSIDE_E * j;
            int shape = j >= 3 ? VolcanicShape.GUYOT : VolcanicShape.CONE;
            // 年轻锥出水配额递减：j=0 主岛、j=1 小岛、j=2 浅滩；
            //   j≥3 沉没成海山（Guyot）。让一条链上有 3 个可观测岛 + 水下海山。
            double emerge = j == 0 ? HS_EMERGE_E
                    : (j == 1 ? HS_EMERGE_E * 0.47
                    : (j == 2 ? HS_EMERGE_E * 0.20 : 0.0));
            double ang = 2.0 * Math.PI * hash01(cj, 9);
            double asx = 0.62 + 0.7 * hash01(cj, 10);
            double asz = 0.62 + 0.7 * hash01(cj, 11);
            out[j] = new double[]{cx, cz, r, Math.max(0.0, peak),
                    asx, asz, ang, shape, emerge};
            // 寄生锥（只给年轻锥；让轮廓出现肩部/侧锥，不是单圆盘）。
            if (j <= 1) {
                for (int k = 0; k < 3; k++) {
                    long ck = mix64(cj ^ (0x9DL + k * 31L));
                    double pa = 2.0 * Math.PI * hash01(ck, 1);
                    double off = r * (0.30 + 0.55 * hash01(ck, 2));
                    double pr = r * (0.28 + 0.34 * hash01(ck, 3));
                    double ppeak = Math.max(0.0, peak * (0.25 + 0.47 * hash01(ck, 4)));
                    double pang = 2.0 * Math.PI * hash01(ck, 5);
                    double pasx = 0.62 + 0.7 * hash01(ck, 6);
                    double pasz = 0.62 + 0.7 * hash01(ck, 7);
                    double pemerge = 0.4 * emerge * hash01(ck, 8);
                    out = append(out, new double[]{cx + off * Math.cos(pa),
                            cz + off * Math.sin(pa), pr, ppeak, pasx, pasz, pang,
                            VolcanicShape.CONE, pemerge});
                }
            }
        }
        return out;
    }

    /** C¹ 平滑 max（多锥叠加处不能硬取最大，否则沿等值线留折痕）。 */
    private static double smoothMax(double a, double b, double k) {
        return -TectonicField.smoothMin(-a, -b, k);
    }

    private static double[][] append(double[][] a, double[] v) {
        double[][] b = java.util.Arrays.copyOf(a, a.length + 1);
        b[a.length] = v;
        return b;
    }

    private static double smoothstep(double e0, double e1, double x) {
        double t = x <= e0 ? 0.0 : (x >= e1 ? 1.0 : (x - e0) / (e1 - e0));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** 32 位哈希取 0..1（独立 salt）。 */
    private static double hash01(long h, int salt) {
        long v = mix64(h ^ (0xA5L + salt * 0x9E3779B97F4A7C15L));
        return ((v >>> 11) & 0x1FFFFF) / 2097152.0;
    }

    /** 缓存键：坐标一一映射（两轴各占 32 位）。每实例固定种子 ⇒ 无需折入 seed。 */
    private static long cellKey(long gx, long gz) {
        if (gx < Integer.MIN_VALUE || gx > Integer.MAX_VALUE
                || gz < Integer.MIN_VALUE || gz > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("cell index out of 32-bit range: " + gx + "," + gz);
        }
        return (gx << 32) | (gz & 0xFFFFFFFFL);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
