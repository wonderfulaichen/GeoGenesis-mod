package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 古大陆核场（复合瓣 + 聚合簇），照搬 wegener {@code contSite} / {@code pangaea}。
 *
 * <h2>与旧实现的差别</h2>
 * <p>旧 {@code V2InfiniteCrustField} 每 2500 格格点生成 5~7 个<b>等大圆核</b>，
 * 合成取 {@code max(1−d/r)}，结果是"一堆孤立圆点平铺"，永远拼不出大陆。</p>
 *
 * <p>本类按 wegener 的做法：</p>
 * <ol>
 *   <li><b>格距</b> {@code gridBlocks}（默认 11500）—— 一格 ≈ 一块大陆；</li>
 *   <li><b>存在概率</b> {@code 0.92} —— 8% 格点留空作大洋盆；</li>
 *   <li><b>复合瓣</b> —— 主瓣 + 2 副瓣 + 0~2 半岛 + 0~1 内海；</li>
 *   <li><b>聚合簇</b> —— 3×3 格点为一簇，活跃簇（65%）把内核拉近 30%，
 *       使相邻陆核重叠成超大陆；簇间留大洋。</li>
 * </ol>
 *
 * <h2>为什么是纯函数</h2>
 * <p>全部随机量来自 {@code hash(seed, cellX, cellZ, salt)}，无跨调用状态（除只读缓存）。
 * 任意坐标可独立求值 ⇒ 天然支持无限世界与并行。</p>
 */
public final class V2ContinentLobeFields {
    /** 陆核存在概率（wegener {@code PANGAEA_EXIST}）。 */
    static final double EXIST = 0.92;
    /** 位置抖动（×格距）。 */
    static final double JITTER = 0.70;
    /** 半径范围（×格距），u² 重尾：多数中小、少数巨陆。 */
    static final double R_MIN = 0.24;
    static final double R_MAX = 0.55;
    /** 聚合簇：3×3 格点一簇，活跃概率 0.65，向簇心拉拢 30%，位移上限 0.30 格距。 */
    static final int AGG_CELL = 3;
    static final double AGG_PROB = 0.65;
    static final double AGG_PULL = 0.30;
    static final double AGG_MAX = 0.30;
    /** 副瓣：2 个，偏移 0.6~1.1×主瓣半径，半径 0.35~0.70×主瓣半径。 */
    static final int LOBES = 2;
    static final double LOBE_DIST_MIN = 0.6;
    static final double LOBE_DIST_MAX = 1.1;
    static final double LOBE_R_MIN = 0.35;
    static final double LOBE_R_MAX = 0.70;
    /** 半岛：每核 2 个槽位，出现概率 0.55；扁率 0.45~0.60；半径 0.35~0.55×主瓣。 */
    static final double PEN_PROB = 0.55;
    static final double PEN_R_MIN = 0.35;
    static final double PEN_R_MAX = 0.55;
    static final double PEN_EL_MIN = 0.45;
    static final double PEN_EL_MAX = 0.60;
    /** 内海：概率 0.45；半径 0.24~0.42×主瓣；偏陆缘 0.45~0.95×主瓣。 */
    static final double SEA_PROB = 0.45;
    static final double SEA_R_MIN = 0.24;
    static final double SEA_R_MAX = 0.42;
    /** 收尖上限（南美/非洲型一端收窄）。 */
    static final double TAPER_MAX = 0.75;
    // ===== 小型陆块（群岛）尺寸类：同一生成机制，只是更小（2026-12-09）=====
    /** 小型陆块格点概率（其余为大陆格）。 */
    static final double ISLAND_SITE_PROB = 0.40;
    /** 小型陆块群：岛数范围。 */
    static final int ISLAND_COUNT_MIN = 3;
    static final int ISLAND_COUNT_MAX = 6;
    /** 小型陆块半径（× 格距）：0.028~0.110 ⇒ 约 250~1000 格。 */
    static final double ISLAND_R_MIN = 0.035;
    static final double ISLAND_R_MAX = 0.140;
    /** 岛群内部散布半径（× 格距）：约 2000 格。 */
    static final double ISLAND_SPREAD = 0.26;
    // 岛架平台（游戏性优先）：小岛也要有肉眼可辨的宽阔浅滩。
    //   平台只做「高度层浅滩地板」的掩膜（不进地壳场，避免改全局海陆标定）。
    /**
     * 岛架浅滩带宽（格）：从岛体<b>真实轮廓</b>（含副瓣/半岛）向外固定带宽，
     * 与大陆陆架（数百格）同量级，而不是与岛半径成正比。
     *
     * <p>★ 2026-12-09 三次修正：① 随机偏移瓣会缺口；② 改 2×extent 包围后，
     * 大岛的浅滩带宽 ≈ 岛半径（用户：太宽、对比大陆不自然）；
     * ③ 现在从岛体瓣边向外 {@code band} 格 smoothstep 衰减，带宽随陆核半径
     * 小幅缩放（{@link #ISLAND_BANK_BAND_MIN}~{@link #ISLAND_BANK_BAND_MAX} 格），
     * 小岛仍可辨、大岛不再出现「浅滩比岛还宽」。</p>
     */
    static final double ISLAND_BANK_BAND_OF_R = 0.8;
    static final double ISLAND_BANK_BAND_MIN = 180.0;
    static final double ISLAND_BANK_BAND_MAX = 420.0;
    /** 搜索半径（格点数）：需覆盖最远瓣的 reach。 */
    private static final int SEARCH = 2;
    private static final int CACHE_LIMIT = 4096;

    private final long seed;
    private final double gridBlocks;
    private static final V2ContinentLobe.Lobe[] NO_LOBES = new V2ContinentLobe.Lobe[0];

    private final ConcurrentHashMap<Long, V2ContinentLobe.Lobe[]> cache = new ConcurrentHashMap<>();

    /** 一座小型陆块的浅滩：陆核中心/延伸 + 岛体瓣 + 带宽（块）。 */
    private record BankIsland(double x, double z, double extent,
                              V2ContinentLobe.Lobe[] lobes, double band) {
    }

    private static final BankIsland[] NO_BANKS = new BankIsland[0];
    /** 岛架浅滩掩膜（只供高度层浅滩地板；不进 value 的地壳合成）。 */
    private final ConcurrentHashMap<Long, BankIsland[]> bankCache = new ConcurrentHashMap<>();
    /**
     * 内海下限（rawCrust）：由 {@code V2InfiniteCrustField} 在分位标定后注入，
     * 取 {@code shift - 0.02}。内海负瓣不得把地壳压到深渊带，否则大陆内部会出现
     * “深蓝洞”（用户圈图）。
     */
    private double seaFloor = Double.NEGATIVE_INFINITY;

    /** 注入内海下限并清缓存（标定后调用一次）。 */
    public void setSeaFloor(double rawFloor) {
        this.seaFloor = rawFloor;
        cache.clear();
        bankCache.clear();
    }

    public V2ContinentLobeFields(long seed, double gridBlocks) {
        if (!(gridBlocks > 0.0) || !Double.isFinite(gridBlocks)) {
            throw new IllegalArgumentException("gridBlocks must be finite and positive");
        }
        this.seed = seed;
        this.gridBlocks = gridBlocks;
    }

    /**
     * 诊断只读（2026-12-07）：与 {@link #value} 逐式相同的分项，用于归因弧形折痕：
     * {@code [best, seaCut, val, winnerKinkFlag, winnerQ]}。
     *
     * <p>{@code winnerKinkFlag=1} 表示最优瓣的 {@code valueAt} 走了
     * {@code LOBE_KINK} 线性尾分支（其自变量的切换线是一条 C¹ 折痕）；
     * {@code best=0} 附近是内海钳制膝部（{@code min(max(0,best), seaCut·0.32)}）。</p>
     */
    public double[] diagParts(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        double best1 = Double.NEGATIVE_INFINITY;
        double best2 = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        V2ContinentLobe.Lobe winner = null;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    double v = lobe.valueAt(x, z);
                    if (lobe.sea()) {
                        seaCut = Math.max(seaCut, v);
                    } else if (v > best1) {
                        best2 = best1;
                        best1 = v;
                        winner = lobe;
                    } else if (v > best2) {
                        best2 = v;
                    }
                }
            }
        }
        if (winner == null) return new double[]{-1.0, 0.0, -1.0, -1.0, Double.NaN};
        double best = smoothMax(best1, best2, LOBE_BLEND);
        double val = best - Math.min(Math.max(0.0, best), seaCut * 0.32);
        if (best > 0.0 && seaCut > 0.0 && seaFloor > -1.0e9) {
            val = Math.max(val, seaFloor);
        }
        double[] wq = winner.diagQ(x, z);
        return new double[]{best, seaCut, val, wq[1], wq[0]};
    }

    /**
     * 古大陆场值：{@code >0} 陆核内，{@code =0} 海岸线，{@code <0} 洋壳。
     *
     * <p>陆瓣取最大值，内海取最深的压低量，各内海瓣从边缘的零值连续接入。
     * 这样"内海"真的能把已经抬起来的陆地挖成海湾。</p>
     */
    public double value(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        double best1 = Double.NEGATIVE_INFINITY;
        double best2 = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    double v = lobe.valueAt(x, z);
                    if (lobe.sea()) {
                        // 内海：把该点压低（负瓣），只在陆核内部生效。
                        seaCut = Math.max(seaCut, v);
                    } else if (v > best1) {
                        best2 = best1;
                        best1 = v;
                    } else if (v > best2) {
                        best2 = v;
                    }
                }
            }
        }
        if (best1 == Double.NEGATIVE_INFINITY) return -1.0;
        // ★ 2026-12-08：硬 Math.max 在两瓣相等的中垂线上只 C⁰，会留下透镜状折痕
        //   （用户圈图）。取前两大瓣做 smoothMax，只在接近相等处圆化，远处逐位不变。
        double best = smoothMax(best1, best2, LOBE_BLEND);
        double val = best - Math.min(Math.max(0.0, best), seaCut * 0.32);
        if (best > 0.0 && seaCut > 0.0 && seaFloor > -1.0e9) {
            val = Math.max(val, seaFloor);
        }
        return val;
    }

    /**
     * 岛架浅滩权重（0..1）：从岛体**真实轮廓**（主瓣/副瓣/半岛）向外，
     * 在各自带宽内 smoothstep 衰减。只供高度层浅滩地板使用，不进地壳合成。
     */
    public double bankValue(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        double best = 0.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (BankIsland island : bankIslandsOf(gx, gz)) {
                    // 便宜剪枝：到陆核中心的距离超过「延伸+带宽」就整岛跳过。
                    double reach = island.extent() + island.band();
                    if (Math.abs(x - island.x()) > reach
                            || Math.abs(z - island.z()) > reach) {
                        continue;
                    }
                    for (V2ContinentLobe.Lobe lobe : island.lobes()) {
                        double d = lobe.edgeDistance(x, z);
                        if (d <= 0.0) return 1.0; // 岛体内：权重满（岛内陆本就不抬）
                        if (d >= island.band()) continue;
                        double t = d / island.band();
                        best = Math.max(best, 1.0 - t * t * (3.0 - 2.0 * t));
                    }
                }
            }
        }
        return best;
    }

    /** 岛架掩膜：buildLobes 在建岛时填入；未建则先触发一次建格。 */
    private BankIsland[] bankIslandsOf(long gx, long gz) {
        long key = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed);
        BankIsland[] cached = bankCache.get(key);
        if (cached != null) return cached;
        lobesOf(gx, gz);
        cached = bankCache.get(key);
        return cached == null ? NO_BANKS : cached;
    }

    /** 瓣合成过渡宽度（rawCrust）：只圆化两瓣相等的折痕，不改变远处取值。 */
    private static final double LOBE_BLEND = 0.04;

    private static double smoothMax(double a, double b, double k) {
        if (a - b >= k) return a;
        if (b - a >= k) return b;
        double h = (k - Math.abs(a - b)) / k;
        return Math.max(a, b) + h * h * k * 0.25;
    }

    /**
     * 诊断只读：返回该点<b>前两大非内海瓣值</b> {@code [max1, max2, gap]}。
     *
     * <p>{@code gap = max1 − max2 = 0} 的地方就是两瓣相等的中垂线——原
     * {@code Math.max} 合成在绝处一阶不连续，形成沿该直线的 V 形沟/脊。
     * 仅用于出图验证，不参与生产。</p>
     */
    public double[] topTwoGap(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        double m1 = Double.NEGATIVE_INFINITY, m2 = Double.NEGATIVE_INFINITY;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    if (lobe.sea()) continue;
                    double v = lobe.valueAt(x, z);
                    if (v > m1) {
                        m2 = m1;
                        m1 = v;
                    } else if (v > m2) {
                        m2 = v;
                    }
                }
            }
        }
        return new double[]{m1, m2, m1 - m2};
    }

    /** 一个陆核格点的瓣集合（含副瓣 / 半岛 / 内海），带缓存。 */
    private V2ContinentLobe.Lobe[] lobesOf(long gx, long gz) {
        long key = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed);
        V2ContinentLobe.Lobe[] cached = cache.get(key);
        if (cached != null) return cached;
        V2ContinentLobe.Lobe[] built = buildLobes(gx, gz);
        if (cache.size() >= CACHE_LIMIT) cache.clear();
        cache.put(key, built);
        return built;
    }

    private V2ContinentLobe.Lobe[] buildLobes(long gx, long gz) {
        long id = mix64(gx * 0x2545F4914F6CDD1DL ^ (gz ^ 0x9A26EAL));
        // 8% 格点没有陆核 → 大洋盆。
        if (hash01(id, 6) >= EXIST) return new V2ContinentLobe.Lobe[0];

        double sx = (gx + 0.5 + JITTER * (hash01(id, 1) - 0.5)) * gridBlocks;
        double sz = (gz + 0.5 + JITTER * (hash01(id, 2) - 0.5)) * gridBlocks;

        // 聚合簇：活跃簇把内核拉向簇心，使相邻陆核重叠成超大陆。
        long cgx = Math.floorDiv(gx, AGG_CELL);
        long cgz = Math.floorDiv(gz, AGG_CELL);
        long cid = mix64(mix64(seed ^ 0xA66C1L) ^ mix64(cgx * 0x9E3779B9L + cgz));
        if (hash01(cid, 1) < AGG_PROB) {
            double ccx = (cgx + 0.25 + 0.5 * hash01(cid, 2)) * AGG_CELL * gridBlocks;
            double ccz = (cgz + 0.25 + 0.5 * hash01(cid, 3)) * AGG_CELL * gridBlocks;
            double ddx = AGG_PULL * (ccx - sx);
            double ddz = AGG_PULL * (ccz - sz);
            double dl = Math.hypot(ddx, ddz);
            double lim = AGG_MAX * gridBlocks;
            if (dl > lim && dl > 1e-9) {
                ddx *= lim / dl;
                ddz *= lim / dl;
            }
            sx += ddx;
            sz += ddz;
        }

        // ★ 2026-12-09 用户口径：不是另造岛，而是让「生成大陆」这套机制本身
        //   产出大小两种陆地 —— 小型陆块格点用同一套 Lobe/海岸/陆架/气候，
        //   只是半径更小，并在格内散布 2~4 枚，自然形成群岛。
        if (hash01(id, 7) < ISLAND_SITE_PROB) {
            int n = ISLAND_COUNT_MIN
                    + (int) (hash01(id, 10) * (ISLAND_COUNT_MAX - ISLAND_COUNT_MIN + 1));
            double gr = lerp(ISLAND_R_MIN, ISLAND_R_MAX, hash01(id, 11)) * gridBlocks;
            List<V2ContinentLobe.Lobe> islands = new ArrayList<>(n * 4);
            List<BankIsland> banks = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                long kid = mix64(id ^ (0x15AL + k * 17L));
                double pa = 2.0 * Math.PI * hash01(kid, 1);
                double pd = ISLAND_SPREAD * gridBlocks * Math.sqrt(hash01(kid, 2));
                double r = gr * lerp(0.55, 1.15, hash01(kid, 3));
                double ix = sx + pd * Math.cos(pa);
                double iz = sz + pd * Math.sin(pa);
                // ★ 与大陆<b>同一套复合瓣组装</b>（主瓣+副瓣+半岛），只是半径小：
                //   单瓣必圆；复合瓣才有岬角/海湾/不规则轮廓，不再是"圆点"。
                List<V2ContinentLobe.Lobe> one = new ArrayList<>(6);
                double extent = addCompositeLandmass(one, ix, iz, r, kid, false);
                islands.addAll(one);
                // 岛架浅滩：直接用岛体瓣本身作距离基准 —— 从真实轮廓向外
                //   固定带宽 smoothstep 衰减，带宽随陆核半径 180~420 格，
                //   与大陆陆架同量级（不再与岛半径成正比 ⇒ 不会「浅滩比岛宽」）。
                double band = Math.min(ISLAND_BANK_BAND_MAX,
                        Math.max(ISLAND_BANK_BAND_MIN, ISLAND_BANK_BAND_OF_R * r));
                banks.add(new BankIsland(ix, iz, extent,
                        one.toArray(new V2ContinentLobe.Lobe[0]), band));
            }
            long key = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed);
            bankCache.put(key, banks.toArray(new BankIsland[0]));
            return islands.toArray(new V2ContinentLobe.Lobe[0]);
        }

        double ur = hash01(id, 3);
        double r = lerp(R_MIN, R_MAX, ur * ur) * gridBlocks;

        List<V2ContinentLobe.Lobe> lobes = new ArrayList<>(6);
        addCompositeLandmass(lobes, sx, sz, r, id, true);
        return lobes.toArray(new V2ContinentLobe.Lobe[0]);
    }

    /**
     * 复合陆块组装：主瓣 + 副瓣 + 半岛（可选内海负瓣）。
     *
     * <p>★ 2026-12-09：大陆与小型陆块（群岛）**共用本方法** —— 这是"同一套生成
     * 机制、只是尺寸不同"的落点。单瓣必圆，复合瓣才有岬角/海湾/不规则轮廓。</p>
     *
     * @return 岛体相对陆核中心的最大几何延伸（块）。瓣沿长轴可达 {@code r/el}
     *         （{@code el<1} 时更远），故取 {@code 中心距 + r/min(el,1)} 的最大值。
     */
    double addCompositeLandmass(List<V2ContinentLobe.Lobe> lobes, double sx, double sz,
                                        double r, long id, boolean withSea) {
        double extent = 0.0;
        // 主瓣 + 副瓣
        for (int l = 0; l <= LOBES; l++) {
            double lx = sx;
            double lz = sz;
            double lr = r;
            if (l > 0) {
                double la = 2.0 * Math.PI * hash01(id, 50 + l);
                double ld = lerp(LOBE_DIST_MIN, LOBE_DIST_MAX, hash01(id, 60 + l)) * r;
                lx += ld * Math.cos(la);
                lz += ld * Math.sin(la);
                lr = lerp(LOBE_R_MIN, LOBE_R_MAX, hash01(id, 70 + l)) * r;
            }
            double ang = 2.0 * Math.PI * hash01(id, 4 + 10 * l);
            double el = lerp(0.6, 1.0, hash01(id, 5 + 10 * l));
            double tk = TAPER_MAX * hash01(id, 8 + 10 * l);
            lobes.add(new V2ContinentLobe.Lobe(lx, lz, lr, Math.cos(ang), Math.sin(ang),
                    el, tk, false, r));
            extent = Math.max(extent,
                    Math.hypot(lx - sx, lz - sz) + lr / Math.min(el, 1.0));
        }
        // 半岛（扁长、向外收尖）
        for (int pn = 0; pn < 2; pn++) {
            if (hash01(id, 90 + pn) >= PEN_PROB) continue;
            double pa = 2.0 * Math.PI * hash01(id, 92 + pn);
            double pr = lerp(PEN_R_MIN, PEN_R_MAX, hash01(id, 94 + pn)) * r;
            double pel = lerp(PEN_EL_MIN, PEN_EL_MAX, hash01(id, 96 + pn));
            double len = pr / pel;
            double off = lerp(0.70, 0.95, hash01(id, 98 + pn)) * r;
            double cx = sx + (off + 0.55 * len) * Math.cos(pa);
            double cz = sz + (off + 0.55 * len) * Math.sin(pa);
            double ang = pa + 0.6 * (hash01(id, 100 + pn) - 0.5);
            lobes.add(new V2ContinentLobe.Lobe(cx, cz, pr, Math.cos(ang), Math.sin(ang),
                    pel, 0.55, false, r));
            extent = Math.max(extent,
                    Math.hypot(cx - sx, cz - sz) + pr / Math.min(pel, 1.0));
        }
        // 内海负瓣
        if (withSea && hash01(id, 110) < SEA_PROB) {
            double qa = 2.0 * Math.PI * hash01(id, 111);
            double qd = lerp(0.45, 0.95, hash01(id, 112)) * r;
            double qr = lerp(SEA_R_MIN, SEA_R_MAX, hash01(id, 113)) * r;
            double qang = 2.0 * Math.PI * hash01(id, 114);
            double qel = lerp(0.55, 1.0, hash01(id, 115));
            lobes.add(new V2ContinentLobe.Lobe(sx + qd * Math.cos(qa), sz + qd * Math.sin(qa),
                    qr, Math.cos(qang), Math.sin(qang), qel, 0.0, true, r));
        }
        return extent;
    }

    /**
     * 诊断只读：该点 5×5 搜索范围内有多少枚微型陆瓣（refR 远小于格距）。
     * 仅用于排查“岛屿为什么没出现”，不参与生产。
     */
    public int debugMicroLobes(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        int count = 0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    if (!lobe.sea() && lobe.refR() < 0.12 * gridBlocks) count++;
                }
            }
        }
        return count;
    }

    /** 诊断只读：该点附近微型陆瓣的最大场值（无微瓣时 -1）。 */
    public double debugMaxMicroValue(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        double best = -1.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    if (lobe.sea() || lobe.refR() >= 0.12 * gridBlocks) continue;
                    best = Math.max(best, lobe.valueAt(x, z));
                }
            }
        }
        return best;
    }

    // ===== 随机工具（与 wegener hash01 同构：同一 seed+bucket 恒定） =====

    private double hash01(long id, int salt) {
        return hash01(seed, id, salt);
    }

    static double hash01(long seed, long id, int salt) {
        long h = mix64(id ^ mix64(salt * 0x9E3779B97F4A7C15L + seed));
        return (h >>> 11) * 0x1.0p-53;
    }

    private static long mix64(long v) {
        v = (v ^ (v >>> 30)) * 0xbf58476d1ce4e5b9L;
        v = (v ^ (v >>> 27)) * 0x94d049bb133111ebL;
        return v ^ (v >>> 31);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
