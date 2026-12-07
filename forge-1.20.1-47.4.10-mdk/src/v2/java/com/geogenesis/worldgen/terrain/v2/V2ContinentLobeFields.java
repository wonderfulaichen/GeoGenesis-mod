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
    /** 搜索半径（格点数）：需覆盖最远瓣的 reach。 */
    private static final int SEARCH = 2;
    private static final int CACHE_LIMIT = 4096;

    private final long seed;
    private final double gridBlocks;
    private final ConcurrentHashMap<Long, V2ContinentLobe.Lobe[]> cache = new ConcurrentHashMap<>();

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
        double best = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        V2ContinentLobe.Lobe winner = null;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    double v = lobe.valueAt(x, z);
                    if (lobe.sea()) {
                        seaCut = Math.max(seaCut, v);
                    } else if (v > best) {
                        best = v;
                        winner = lobe;
                    }
                }
            }
        }
        if (winner == null) return new double[]{-1.0, 0.0, -1.0, -1.0, Double.NaN};
        double val = best - Math.min(Math.max(0.0, best), seaCut * 0.32);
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
        double best = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    double v = lobe.valueAt(x, z);
                    if (lobe.sea()) {
                        // 内海：把该点压低（负瓣），只在陆核内部生效。
                        seaCut = Math.max(seaCut, v);
                    } else if (v > best) {
                        best = v;
                    }
                }
            }
        }
        if (best == Double.NEGATIVE_INFINITY) return -1.0;
        return best - Math.min(Math.max(0.0, best), seaCut * 0.32);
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

        double ur = hash01(id, 3);
        double r = lerp(R_MIN, R_MAX, ur * ur) * gridBlocks;

        List<V2ContinentLobe.Lobe> lobes = new ArrayList<>(6);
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
        }
        // 内海负瓣
        if (hash01(id, 110) < SEA_PROB) {
            double qa = 2.0 * Math.PI * hash01(id, 111);
            double qd = lerp(0.45, 0.95, hash01(id, 112)) * r;
            double qr = lerp(SEA_R_MIN, SEA_R_MAX, hash01(id, 113)) * r;
            double qang = 2.0 * Math.PI * hash01(id, 114);
            double qel = lerp(0.55, 1.0, hash01(id, 115));
            lobes.add(new V2ContinentLobe.Lobe(sx + qd * Math.cos(qa), sz + qd * Math.sin(qa),
                    qr, Math.cos(qang), Math.sin(qang), qel, 0.0, true, r));
        }
        return lobes.toArray(new V2ContinentLobe.Lobe[0]);
    }

    // ===== 随机工具（与 wegener hash01 同构：同一 seed+bucket 恒定） =====

    private double hash01(long id, int salt) {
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
