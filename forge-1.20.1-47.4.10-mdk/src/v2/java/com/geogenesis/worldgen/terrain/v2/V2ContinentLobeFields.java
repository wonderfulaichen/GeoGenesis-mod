package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.LongObjectCache;

import java.util.ArrayList;
import java.util.List;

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
    /**
     * 半岛：每核 2 个槽位，出现概率 0.55；半径 0.42~0.62×主瓣。
     *
     * <p>★ 2026-12-10 修「直刺」：旧值 {@code el 0.45~0.60 / r 0.35~0.55} 使半岛
     * 长宽比最高到 1:7.6（宽 0.25r、长 1.9r），再加 taper 0.55 收尖 ⇒ 图上就是
     * 一根根针。现把扁率收到 0.60~0.72、半径提到 0.42~0.62，长宽比约 1:2.3
     * （与真实半岛一致），并与主瓣更贴近。</p>
     */
    static final double PEN_PROB = 0.55;
    static final double PEN_R_MIN = 0.42;
    static final double PEN_R_MAX = 0.62;
    static final double PEN_EL_MIN = 0.60;
    static final double PEN_EL_MAX = 0.72;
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
    // ★ 2026-12-10：浅滩外缘的自然扰动（用户圈图「岛架机械切线」之二）。
    //   ①（硬断）已由 bankPruneReach 修掉；本组常量负责把仍然光滑的椭圆外缘
    //   做成不规则起伏：给带宽做低频域扭曲（620 格主级 + 266 格次极）。
    //   只进 bank 高度掩膜（V2InfiniteTerrain.bankFloor），不进地壳/海陆判定。
    /** 浅滩外缘扰动主波长（格）。 */
    static final double BANK_EDGE_WL = 620.0;
    /** 浅滩外缘扰动幅度（占带宽比例；两级噪声合计峰值约 1）。 */
    static final double BANK_EDGE_AMPL = 0.34;
    /** 搜索半径（格点数）：需覆盖最远瓣的 reach。 */
    private static final int SEARCH = 2;
    private static final int CACHE_LIMIT = 4096;

    private final long seed;
    private final double gridBlocks;
    private static final V2ContinentLobe.Lobe[] NO_LOBES = new V2ContinentLobe.Lobe[0];

    private final LongObjectCache<V2ContinentLobe.Lobe[]> cache = new LongObjectCache<>();

    /**
     * 一座小型陆块的浅滩：陆核中心/瓣 + 剪枝半径 + 带宽（块）。
     *
     * <p>★ 2026-12-10：{@code extent}（瓣体延伸）改为 {@code pruneReach}（<b>含带</b>的
     * 剪枝半径）：原剪枝盒用 {@code extent+band}，但 {@code edgeDistance=(q−1)r}
     * 的等高线在长轴方向可到 {@code (r+band)/el}，比欧氏 {@code extent+band} 更远
     * ⇒ 盒边会切进仍有正权重的浅滩带，形成 10 格内 bank 0.9→0 的轴对齐硬断崖
     * （热点环礁扰动瓣外缘实测，用户圈图）。{@link #bankPruneReach} 按每瓣的真实
     * 带外扩做保守上界，盒边保证落在 weight=0 之外。</p>
     */
    private record BankIsland(double x, double z, double pruneReach,
                              V2ContinentLobe.Lobe[] lobes, double band) {
    }

    private static final BankIsland[] NO_BANKS = new BankIsland[0];
    /** 岛架浅滩掩膜（只供高度层浅滩地板；不进 value 的地壳合成）。 */
    private final LongObjectCache<BankIsland[]> bankCache = new LongObjectCache<>();
    /**
     * 内海底软地板参数（2026-12-23）：旧 {@code Math.max(val, seaFloor)} 会在内海
     * 压出整片等值平台（固定深度地板）。改为 C¹ 软地板：低于地板时按 25% 斜率
     * 保留原始变化、在地板附近 knee 内平滑过渡 ⇒ 不再出现固定深度平板/折线。
     */
    private static final double SEA_FLOOR_KNEE = 0.06;
    private static final double SEA_FLOOR_SLOPE = 0.25;

    /**
     * 内海下限（rawCrust）：由 {@code V2InfiniteCrustField} 在分位标定后注入，
     * 取 {@code shift - 0.02}。内海负瓣不得把地壳压到深渊带，否则大陆内部会出现
     * “深蓝洞”（用户圈图）；2026-12-23 起经 {@link #softSeaFloor} 软施加。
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
            val = softSeaFloor(val, seaFloor);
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
        LongObjectCache.Local<V2ContinentLobe.Lobe[]> local = cache.local();
        double best1 = Double.NEGATIVE_INFINITY;
        double best2 = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz, local)) {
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
            val = softSeaFloor(val, seaFloor);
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
        LongObjectCache.Local<BankIsland[]> local = bankCache.local();
        // 外缘扰动只与采样点有关：整次调用算一次，所有瓣共用（见 BANK_EDGE_WL）。
        double warp = bankEdgeWarp(seed, x, z);
        double best = 0.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (BankIsland island : bankIslandsOf(gx, gz, local)) {
                    // 便宜剪枝：pruneReach 已含带（并预留了外缘扰动的最大外扩），
                    // 盒边必在 weight=0 之外 —— 不允许再切进浅滩带（硬断崖）。
                    double reach = island.pruneReach();
                    if (Math.abs(x - island.x()) > reach
                            || Math.abs(z - island.z()) > reach) {
                        continue;
                    }
                    for (V2ContinentLobe.Lobe lobe : island.lobes()) {
                        double d = lobe.edgeDistance(x, z)
                                + warp * BANK_EDGE_AMPL * island.band();
                        if (d <= 0.0) return 1.0; // 岛体内：权重满（岛内陆本就不抬）
                        if (d >= island.band()) continue;
                        double t = d / island.band();
                        // ★ 2026-12-10：浅滩多瓣合成用 smoothMax（硬 max 在瓣交界
                        //   留折线，浅滩外缘就是一条条机械切线，用户圈图）。
                        best = smoothMax(best, 1.0 - t * t * (3.0 - 2.0 * t), 0.02);
                    }
                }
            }
        }
        return best;
    }

    /** 岛架掩膜：buildLobes 在建岛时填入；未建则先触发一次建格。 */
    private BankIsland[] bankIslandsOf(long gx, long gz) {
        return bankIslandsOf(gx, gz, bankCache.local());
    }

    private BankIsland[] bankIslandsOf(long gx, long gz, LongObjectCache.Local<BankIsland[]> local) {
        long key = cacheCellKey(gx, gz);
        BankIsland[] cached = bankCache.get(key, local);
        if (cached != null) return cached;
        lobesOf(gx, gz);
        cached = bankCache.get(key, local);
        if (cached == null) {
            // 非岛格没有浅滩：缓存空结果，避免每次 bankValue 都落到共享表并装箱。
            bankCache.put(key, NO_BANKS, local);
            return NO_BANKS;
        }
        return cached;
    }

    /**
     * 诊断只读（2026-12-10）：列出该点 5×5 窗口内每座浅滩岛的剪枝/衰减状态。
     *
     * <p>用途：「平台上 bank 0.9 → 0 的 10 格硬断」是否由轴对齐剪枝盒
     * （{@code |dx|>reach || |dz|>reach}）切穿浅滩带造成。每行：</p>
     * <pre>cx cz extent band reach dx dz pruned minD t w</pre>
     * <p>{@code pruned=1} 表示该岛已被剪枝跳过；{@code minD/t/w} 是若<b>不剪枝</b>
     * 时会参与合成的最近瓣距离/归一距离/权重。仅诊断，不参与生产。</p>
     */
    public String debugBankTrace(double x, double z) {
        long gx0 = (long) Math.floor(x / gridBlocks);
        long gz0 = (long) Math.floor(z / gridBlocks);
        StringBuilder sb = new StringBuilder();
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (BankIsland island : bankIslandsOf(gx, gz)) {
                    double reach = island.pruneReach();
                    double dx = x - island.x();
                    double dz = z - island.z();
                    boolean pruned = Math.abs(dx) > reach || Math.abs(dz) > reach;
                    double minD = Double.POSITIVE_INFINITY;
                    for (V2ContinentLobe.Lobe lobe : island.lobes()) {
                        minD = Math.min(minD, lobe.edgeDistance(x, z));
                    }
                    double t = minD / island.band();
                    double w = 0.0;
                    if (minD <= 0.0) w = 1.0;
                    else if (t < 1.0) w = 1.0 - t * t * (3.0 - 2.0 * t);
                    sb.append(String.format(java.util.Locale.ROOT,
                            "cx=%.0f cz=%.0f prn=%.0f band=%.0f dx=%.0f dz=%.0f "
                                    + "pruned=%d minD=%.0f t=%.3f w=%.3f\n",
                            island.x(), island.z(), island.pruneReach(), island.band(),
                            dx, dz, pruned ? 1 : 0, minD, t, w));
                }
            }
        }
        return sb.toString();
    }

    /** 瓣合成过渡宽度（rawCrust）：只圆化两瓣相等的折痕，不改变远处取值。 */
    /**
     * 瓣合成过渡宽度（rawCrust）：只圆化两瓣相等的折痕，不改变远处取值。
     *
     * <p>★ 2026-12-10：0.04 → 0.10。0.04 的软化只覆盖极窄的等值线，复合瓣的
     * 交界处 landW 梯度仍会突变，在浅滩/海岸上画出一条条直线段（用户圈图
     * 「大陆架被机械切线钳制」）。加宽到 0.10 后瓣间接缝更圆。</p>
     */
    static final double LOBE_BLEND = 0.10;

    /** 内海压低系数（统一规则：大陆内海与热点环礁潟湖共用，2026-12-10）。 */
    static final double SEA_DEPTH = 0.32;

    // ===== 世界固定坐标的陆块源（热点岛/弧岛，2026-12-10 统一）=====

    /**
     * 世界固定坐标的陆块源：热点岛/弧岛不再各自成场，而是把「该点的前两大
     * 非内海瓣值 + 内海压制量」交给同一个陆块场合成 —— 与大陆/群岛共用同一套
     * {@link V2ContinentLobe.Lobe#valueAt}、同一 top-two smoothMax、同一内海钳制。
     */
    interface WorldLobeSource {
        /** 输出 [best1, best2, seaCut]（该世界点，按 lobe.valueAt 规则求值）。 */
        void evaluate(double wx, double wz, double[] out);

        /** 该世界点的浅滩权重（源内沿用同一带规则与 smoothMax）。 */
        double bankValue(double wx, double wz);
    }

    private final java.util.List<WorldLobeSource> worldSources = new java.util.ArrayList<>(3);

    /** 注册一个世界固定坐标的陆块源（构造期调用一次，之后只读）。 */
    public void addWorldSource(WorldLobeSource source) {
        worldSources.add(source);
    }

    /** 线程本地暂存，避免逐列采样时分配。 */
    private static final ThreadLocal<double[]> EVAL_BUFFER =
            ThreadLocal.withInitial(() -> new double[3]);

    /**
     * 统一陆块场值（2026-12-10）：大陆/群岛瓣在漂移坐标 {@code (lx,lz)}，
     * 热点/弧岛瓣在世界坐标 {@code (wx,wz)}，<b>同一套</b> top-two smoothMax
     * 与内海钳制/海床下限。岛-陆之间不再各自成场（此前 max + 海洋门控的
     * 「各自独立」）。
     */
    public double value(double lx, double lz, double wx, double wz) {
        double best1 = Double.NEGATIVE_INFINITY;
        double best2 = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        long gx0 = (long) Math.floor(lx / gridBlocks);
        long gz0 = (long) Math.floor(lz / gridBlocks);
        LongObjectCache.Local<V2ContinentLobe.Lobe[]> local = cache.local();
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz, local)) {
                    double v = lobe.valueAt(lx, lz);
                    if (lobe.sea()) {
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
        double[] buf = EVAL_BUFFER.get();
        for (int i = 0; i < worldSources.size(); i++) {
            WorldLobeSource source = worldSources.get(i);
            source.evaluate(wx, wz, buf);
            for (int k = 0; k < 2; k++) {
                double v = buf[k];
                if (v > best1) {
                    best2 = best1;
                    best1 = v;
                } else if (v > best2) {
                    best2 = v;
                }
            }
            seaCut = Math.max(seaCut, buf[2]);
        }
        if (best1 == Double.NEGATIVE_INFINITY) return -1.0;
        double best = smoothMax(best1, best2, LOBE_BLEND);
        double val = best - Math.min(Math.max(0.0, best), seaCut * SEA_DEPTH);
        if (best > 0.0 && seaCut > 0.0 && seaFloor > -1.0e9) {
            val = softSeaFloor(val, seaFloor);
        }
        return val;
    }

    /**
     * 统一浅滩权重：大陆小陆块（漂移坐标）+ 各世界源（世界坐标），
     * 同一带规则与 smoothMax 跨源合成（不再三路硬 max）。
     */
    public double bankValue(double lx, double lz, double wx, double wz) {
        double best = bankValue(lx, lz);
        for (int i = 0; i < worldSources.size(); i++) {
            best = smoothMax(best, worldSources.get(i).bankValue(wx, wz), 0.02);
        }
        return best;
    }


    /**
     * 内海底 C¹ 软地板：val ≥ floor+knee 原样；val ≤ floor−knee 为
     * {@code floor + slope·(val-floor)}（保留 25% 起伏，不是常数平板）；
     * 中间用三次 Hermite 连接（端点斜率 slope / 1）。
     */
    private static double softSeaFloor(double val, double floor) {
        double x = val - floor;
        double k = SEA_FLOOR_KNEE, s = SEA_FLOOR_SLOPE;
        if (x >= k) return val;
        if (x <= -k) return floor + s * x;
        double t = (x + k) / (2.0 * k);
        double t2 = t * t, t3 = t2 * t;
        double h00 = 2 * t3 - 3 * t2 + 1;
        double h10 = t3 - 2 * t2 + t;
        double h01 = -2 * t3 + 3 * t2;
        double h11 = t3 - t2;
        double h = 2.0 * k;
        return floor + h00 * (-s * k) + h10 * h * s + h01 * k + h11 * h;
    }

    static double smoothMax(double a, double b, double k) {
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
        return lobesOf(gx, gz, cache.local());
    }

    private V2ContinentLobe.Lobe[] lobesOf(long gx, long gz,
                                           LongObjectCache.Local<V2ContinentLobe.Lobe[]> local) {
        long key = cacheCellKey(gx, gz);
        V2ContinentLobe.Lobe[] cached = cache.get(key, local);
        if (cached != null) return cached;
        if (cache.size() >= CACHE_LIMIT) cache.clear();
        return cache.get(key, k -> buildLobes(gx, gz));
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
                addCompositeLandmass(one, ix, iz, r, kid, false);
                islands.addAll(one);
                // 岛架浅滩：直接用岛体瓣本身作距离基准 —— 从真实轮廓向外
                //   固定带宽 smoothstep 衰减，带宽随陆核半径 180~420 格，
                //   与大陆陆架同量级（不再与岛半径成正比 ⇒ 不会「浅滩比岛宽」）。
                double band = Math.min(ISLAND_BANK_BAND_MAX,
                        Math.max(ISLAND_BANK_BAND_MIN, ISLAND_BANK_BAND_OF_R * r));
                // 剪枝半径 = 含带 + 外缘扰动余量的保守上界（见 bankPruneReach）。
                double pruneReach = bankPruneReach(ix, iz, one,
                        band * (1.0 + BANK_EDGE_AMPL));
                banks.add(new BankIsland(ix, iz, pruneReach,
                        one.toArray(new V2ContinentLobe.Lobe[0]), band));
            }
            long key = cacheCellKey(gx, gz);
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
        // 半岛（弯曲渐细：3 个瓣沿弧线排布，不再是单根直椭圆）
        //
        // ★ 2026-12-10：用户指出半岛「还有点直」。单椭圆的长轴是直线，无论怎么
        //   收窄都是一根直的纺锤。改成 3 个逐级变小的瓣沿弧线排布（每步方向偏转
        //   bend/3），半岛自然弯曲、渐细，像真实海角。
        for (int pn = 0; pn < 2; pn++) {
            if (hash01(id, 90 + pn) >= PEN_PROB) continue;
            double pa = 2.0 * Math.PI * hash01(id, 92 + pn);
            double pr = lerp(PEN_R_MIN, PEN_R_MAX, hash01(id, 94 + pn)) * r;
            double pel = lerp(PEN_EL_MIN, PEN_EL_MAX, hash01(id, 96 + pn));
            double len = pr / pel;
            double off = lerp(0.60, 0.80, hash01(id, 98 + pn)) * r;
            double bend = lerp(-0.7, 0.7, hash01(id, 106 + pn));
            int steps = 3;
            double px = sx + off * Math.cos(pa);
            double pz = sz + off * Math.sin(pa);
            double dir = pa;
            double stepLen = len / steps;
            for (int s = 0; s < steps; s++) {
                double sr = pr * (0.92 - 0.42 * s / steps);
                double ang = dir + 0.5 * (hash01(id, 100 + pn) - 0.5);
                lobes.add(new V2ContinentLobe.Lobe(px, pz, sr, Math.cos(ang), Math.sin(ang),
                        pel, 0.30, false, r));
                extent = Math.max(extent,
                        Math.hypot(px - sx, pz - sz) + sr / Math.min(pel, 1.0));
                px += stepLen * Math.cos(dir);
                pz += stepLen * Math.sin(dir);
                dir += bend / steps;
            }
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

    /**
     * 缓存键：坐标一一映射（两轴各占 32 位）。缓存每实例固定种子 ⇒ 无需折入 seed。
     *
     * <p>★ 2026-12-29：原键 {@code mix64(gx*C1 ^ gz*C2 ^ seed)} 不是单射——实测
     * {@code (-a,b)} 与 {@code (a,-b)} 常得到完全相同的 long key（如 (-1,1)/(1,-1)、
     * (-2,2)/(2,-2)）。缓存命中时只比 key，于是会返回镜像格/邻格的瓣，地形随采样顺序
     * 与预热漂移（同一种子冷/热启动产出不同）。改用位打包确保唯一。</p>
     */
    static long cacheCellKey(long gx, long gz) {
        if (gx < Integer.MIN_VALUE || gx > Integer.MAX_VALUE
                || gz < Integer.MIN_VALUE || gz > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("cell index out of 32-bit range: " + gx + "," + gz);
        }
        return (gx << 32) | (gz & 0xFFFFFFFFL);
    }

    private static long mix64(long v) {
        v = (v ^ (v >>> 30)) * 0xbf58476d1ce4e5b9L;
        v = (v ^ (v >>> 27)) * 0x94d049bb133111ebL;
        return v ^ (v >>> 31);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    // ===== 浅滩剪枝上界 + 外缘自然扰动（2026-12-10）=====

    /**
     * 浅滩剪枝半径的<b>保守上界</b>：任一瓣的 {@code d<band} 区域都不会超出它。
     *
     * <p>为什么不能直接用 {@code extent+band}：{@code edgeDistance=(q−1)r} 在长轴方向
     * 的等高线到 {@code (r+band)/el}，而欧氏 {@code extent+band} 只给 {@code r/el+band}
     * ⇒ 盒边会切进仍有正权重的浅滩带（10 格内 bank 0.9→0 的轴对齐硬断崖，用户圈图）。
     * 这里对每个瓣取 {@code 中心距 + (r+band)·max(1/el, el·(1+taper))}：前项覆盖长轴带，
     * 后项覆盖宽端 taper 的横向带。{@code band} 传入时已含外缘扰动的最大外扩。</p>
     */
    static double bankPruneReach(double cx, double cz,
                                 java.util.List<V2ContinentLobe.Lobe> lobes, double band) {
        double best = 0.0;
        for (V2ContinentLobe.Lobe lobe : lobes) {
            double centerDist = Math.hypot(lobe.x() - cx, lobe.z() - cz);
            double el = Math.max(1.0e-6, lobe.el());
            double factor = Math.max(1.0 / Math.min(el, 1.0), el * (1.0 + lobe.taper()));
            best = Math.max(best, centerDist + (lobe.r() + band) * factor);
        }
        return best;
    }

    /**
     * 浅滩外缘的确定性扰动（约 −1..1）：两级 value noise 叠加。
     *
     * <p>为什么要它：bank 权重的外缘等值线是瓣椭圆的等距线，细长瓣外缘会形成
     * 一条条笔直切线（用户圈图「机械规律化」）。把「到瓣边的距离」做低频域
     * 扭曲，外缘就在 ~600 格尺度上自然起伏。只被三处 {@code bankValue} 读取，
     * <b>不参与地壳合成</b>：海陆分布、岛屿位置逐位不变。</p>
     */
    static double bankEdgeWarp(long seed, double x, double z) {
        double a = valueNoise(seed, x / BANK_EDGE_WL, z / BANK_EDGE_WL, 0x51CE1L);
        double b = valueNoise(seed, x / (BANK_EDGE_WL * 0.43), z / (BANK_EDGE_WL * 0.43), 0x51CE2L);
        return 0.62 * a + 0.38 * b;
    }

    /** 双线性 smoothstep 插值的格点 value noise，返回 −1..1。 */
    private static double valueNoise(long seed, double x, double z, long salt) {
        long xi = (long) Math.floor(x);
        long zi = (long) Math.floor(z);
        double tx = x - xi;
        double tz = z - zi;
        tx = tx * tx * (3.0 - 2.0 * tx);
        tz = tz * tz * (3.0 - 2.0 * tz);
        double v00 = latticeValue(seed, xi, zi, salt);
        double v10 = latticeValue(seed, xi + 1, zi, salt);
        double v01 = latticeValue(seed, xi, zi + 1, salt);
        double v11 = latticeValue(seed, xi + 1, zi + 1, salt);
        double a = v00 + (v10 - v00) * tx;
        double b = v01 + (v11 - v01) * tx;
        return a + (b - a) * tz;
    }

    private static double latticeValue(long seed, long xi, long zi, long salt) {
        long h = mix64(xi * 0x9E3779B97F4A7C15L ^ zi * 0xC2B2AE3D27D4EB4FL ^ seed ^ salt);
        return ((h >>> 11) * 0x1.0p-53) * 2.0 - 1.0;
    }
}
