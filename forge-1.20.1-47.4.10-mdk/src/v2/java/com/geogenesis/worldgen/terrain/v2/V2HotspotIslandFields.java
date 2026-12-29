package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.LongObjectCache;
import com.geogenesis.worldgen.terrain.TectonicField;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * 热点链的小尺寸陆块群（2026-12-10，用户口径：与群岛/大陆同一套机制与尺寸）。
 *
 * <p>与 {@link V2ContinentLobeFields} 的岛尺寸类完全同构：复合瓣（主瓣 + 副瓣 +
 * 半岛）+ 岛架浅滩（edgeDistance + band）。选址在热点格点，每格沿板块速度方向
 * 排 {@code HS_COUNT} 座，形成岛链。</p>
 *
 * <p>「最新出水、老锥下沉」用 {@code refR} 实现：j=0 的 refR=r（峰值 1，出水成岛）；
 * 越老 refR 越大（峰值 &lt;1，地壳抬不到海岸高度），自然沉为浅滩/海山 —— 不依赖
 * 任何额外的锥形对象。</p>
 */
final class V2HotspotIslandFields implements V2ContinentLobeFields.WorldLobeSource {
    /** 热点格距（块）与概率。 */
    static final double HS_GRID = 11_000.0;
    static final double HS_PROB = 0.55;
    /** 每条链的陆块数。 */
    static final int HS_COUNT = 6;
    /** 链上间距（块）。 */
    static final double HS_TRAIL = 2_600.0;
    /** 最新陆块半径（块）：与群岛同量级。 */
    static final double HS_R_MIN = 900.0;
    static final double HS_R_MAX = 1_300.0;
    /** 越老越小：每座半径乘 (1 − HS_SHRINK·j)。 */
    static final double HS_SHRINK = 0.11;
    /** 越老峰越低：refR = r × (1 + HS_SINK·j)（j=0 → 1，出水；j≥2 → 水下）。 */
    static final double HS_SINK = 0.30;
    /** 浅滩带宽（与群岛同一套）。 */
    static final double HS_BANK_BAND_OF_R = 0.8;
    static final double HS_BANK_BAND_MIN = 180.0;
    static final double HS_BANK_BAND_MAX = 420.0;

    private static final V2ContinentLobe.Lobe[] NO_LOBES = new V2ContinentLobe.Lobe[0];
    private static final BankPoint[] NO_BANKS = new BankPoint[0];
    private static final int SEARCH = 2;

    private record BankPoint(double x, double z, double pruneReach,
                             V2ContinentLobe.Lobe[] lobes, double band) {
    }

    private final long seed;
    private final BiFunction<Double, Double, TectonicField.Sample> tectonics;
    private final V2ContinentLobeFields builder;
    private final LongObjectCache<V2ContinentLobe.Lobe[]> cache = new LongObjectCache<>();
    private final LongObjectCache<BankPoint[]> bankCache = new LongObjectCache<>();

    V2HotspotIslandFields(long seed,
                          BiFunction<Double, Double, TectonicField.Sample> tectonics) {
        this.seed = seed;
        this.tectonics = tectonics;
        this.builder = new V2ContinentLobeFields(seed, 1.0);
    }

    /**
     * 统一合成入口（2026-12-10）：输出该世界点的 [best1, best2, seaCut]。
     * 与大陆/群岛共用同一套 {@code lobe.valueAt} 与内海规则——热点岛不再自成一场。
     */
    @Override
    public void evaluate(double x, double z, double[] out) {
        long gx0 = (long) Math.floor(x / HS_GRID);
        long gz0 = (long) Math.floor(z / HS_GRID);
        double best1 = Double.NEGATIVE_INFINITY;
        double best2 = Double.NEGATIVE_INFINITY;
        double seaCut = 0.0;
        LongObjectCache.Local<V2ContinentLobe.Lobe[]> local = cache.local();
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz, local)) {
                    double v = lobe.valueAt(x, z);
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
        out[0] = best1;
        out[1] = best2;
        out[2] = seaCut;
    }

    /** 诊断只读：源内单独合成值（与统一规则同一套 top-two / 内海钳制）。 */
    double value(double x, double z) {
        double[] buf = new double[3];
        evaluate(x, z, buf);
        if (buf[0] == Double.NEGATIVE_INFINITY) return -1.0e9;
        double best = V2ContinentLobeFields.smoothMax(buf[0], buf[1],
                V2ContinentLobeFields.LOBE_BLEND);
        return best - Math.min(Math.max(0.0, best),
                buf[2] * V2ContinentLobeFields.SEA_DEPTH);
    }

    @Override
    public double bankValue(double x, double z) {
        long gx0 = (long) Math.floor(x / HS_GRID);
        long gz0 = (long) Math.floor(z / HS_GRID);
        double warp = V2ContinentLobeFields.bankEdgeWarp(seed, x, z);
        double best = 0.0;
        LongObjectCache.Local<BankPoint[]> local = bankCache.local();
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (BankPoint b : banksOf(gx, gz, local)) {
                    // pruneReach 已含带 + 外缘扰动余量（盒边必在 weight=0 之外）。
                    double reach = b.pruneReach();
                    if (Math.abs(x - b.x()) > reach || Math.abs(z - b.z()) > reach) continue;
                    for (V2ContinentLobe.Lobe lobe : b.lobes()) {
                        double d = lobe.edgeDistance(x, z)
                                + warp * V2ContinentLobeFields.BANK_EDGE_AMPL * b.band();
                        if (d <= 0.0) return 1.0;
                        if (d >= b.band()) continue;
                        double t = d / b.band();
                        best = smoothMax(best, 1.0 - t * t * (3.0 - 2.0 * t), 0.02);
                    }
                }
            }
        }
        return best;
    }

    private V2ContinentLobe.Lobe[] lobesOf(long gx, long gz) {
        return lobesOf(gx, gz, cache.local());
    }

    private V2ContinentLobe.Lobe[] lobesOf(long gx, long gz,
                                            LongObjectCache.Local<V2ContinentLobe.Lobe[]> local) {
        long key = key(gx, gz);
        V2ContinentLobe.Lobe[] cached = cache.get(key, local);
        if (cached != null) return cached;
        build(gx, gz);
        cached = cache.get(key, local);
        return cached == null ? NO_LOBES : cached;
    }

    private BankPoint[] banksOf(long gx, long gz) {
        return banksOf(gx, gz, bankCache.local());
    }

    private BankPoint[] banksOf(long gx, long gz, LongObjectCache.Local<BankPoint[]> local) {
        long key = key(gx, gz);
        BankPoint[] cached = bankCache.get(key, local);
        if (cached != null) return cached;
        build(gx, gz);
        cached = bankCache.get(key, local);
        return cached == null ? NO_BANKS : cached;
    }

    /**
     * 诊断只读（2026-12-10）：列出该点 5×5 窗口内每座热点岛浅滩的剪枝/衰减状态。
     * 格式见 {@link V2ContinentLobeFields#debugBankTrace(double, double)}。
     */
    public String debugBankTrace(double x, double z) {
        long gx0 = (long) Math.floor(x / HS_GRID);
        long gz0 = (long) Math.floor(z / HS_GRID);
        StringBuilder sb = new StringBuilder();
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (BankPoint b : banksOf(gx, gz)) {
                    double reach = b.pruneReach();
                    double dx = x - b.x();
                    double dz = z - b.z();
                    boolean pruned = Math.abs(dx) > reach || Math.abs(dz) > reach;
                    double minD = Double.POSITIVE_INFINITY;
                    for (V2ContinentLobe.Lobe lobe : b.lobes()) {
                        minD = Math.min(minD, lobe.edgeDistance(x, z));
                    }
                    double t = minD / b.band();
                    double w = 0.0;
                    if (minD <= 0.0) w = 1.0;
                    else if (t < 1.0) w = 1.0 - t * t * (3.0 - 2.0 * t);
                    sb.append(String.format(java.util.Locale.ROOT,
                            "cx=%.0f cz=%.0f prn=%.0f band=%.0f dx=%.0f dz=%.0f "
                                    + "pruned=%d minD=%.0f t=%.3f w=%.3f%n",
                            b.x(), b.z(), b.pruneReach(), b.band(),
                            dx, dz, pruned ? 1 : 0, minD, t, w));
                }
            }
        }
        return sb.toString();
    }

    private void build(long gx, long gz) {
        long key = key(gx, gz);
        if (cache.containsKey(key)) return;
        long id = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed ^ 0x51L);
        if (V2ContinentLobeFields.hash01(seed, id, 1) >= HS_PROB) {
            cache.put(key, NO_LOBES);
            bankCache.put(key, NO_BANKS);
            return;
        }
        // ★ 2026-12-10：热点格中心加 ±0.4 格距抖动（参考 wegener hotspotSite 的
        //   0.8*(hash−0.5)）。原来所有链都锚在格心 ⇒ 链与链平行、位置可预期，
        //   图上一条条规则直线（用户圈图）。
        double hx = (gx + 0.5 + 0.8 * (V2ContinentLobeFields.hash01(seed, id, 40) - 0.5))
                * HS_GRID;
        double hz = (gz + 0.5 + 0.8 * (V2ContinentLobeFields.hash01(seed, id, 41) - 0.5))
                * HS_GRID;
        List<V2ContinentLobe.Lobe> islands = new ArrayList<>(HS_COUNT * 4);
        List<BankPoint> banks = new ArrayList<>(HS_COUNT);
        // 整链随机偏转（原 0.6→0.35，避免与板块方向一起过度规整）。
        double chainTwist = 0.35 * (V2ContinentLobeFields.hash01(seed, id, 2) - 0.5);
        double trail = 0.0;
        for (int j = 0; j < HS_COUNT; j++) {
            long cj = mix64(id ^ (0xB7L + j * 29L));
            if (j > 0) {
                // ★ 逐段间距抖动（不再 j×TRAIL 线性）：每段 0.82~1.18 倍链距。
                trail += HS_TRAIL * (0.82 + 0.36 * V2ContinentLobeFields.hash01(seed, cj, 3));
            }
            // 横向散布 ±0.15 链距（原 ±0.09），允许轻微并行/重叠火山。
            double side = HS_TRAIL * 0.30
                    * (V2ContinentLobeFields.hash01(seed, cj, 4) - 0.5);
            // ★ 逐点重采样板块速度（固定点迭代 3 次）：每座岛的方向取<b>它自己
            //   所在位置</b>的板速方向 ⇒ 链随区域速度场弯曲，而不是一条直线。
            //   机制参考 wegener MacroTerrain.hotspotSite:2382-2412。
            double cx = hx;
            double cz = hz;
            for (int it = 0; it < 3; it++) {
                double ang = chainTwist;
                TectonicField.Sample ts = tectonics.apply(cx, cz);
                if (ts != null
                        && (Math.abs(ts.plateVelX()) + Math.abs(ts.plateVelZ()) > 1e-6)) {
                    ang = Math.atan2(ts.plateVelZ(), ts.plateVelX()) + chainTwist;
                }
                double ux = Math.cos(ang);
                double uz = Math.sin(ang);
                cx = hx + ux * trail - uz * side;
                cz = hz + uz * trail + ux * side;
            }
            double r = lerp(HS_R_MIN, HS_R_MAX, V2ContinentLobeFields.hash01(seed, cj, 5))
                    * Math.max(0.45, 1.0 - HS_SHRINK * j);
            // refR 控制峰值：j=0 → r（出水）；越老越大（沉为浅滩/海山）。
            double refR = r * (1.0 + HS_SINK * j);
            List<V2ContinentLobe.Lobe> one = new ArrayList<>(8);
            if (j < 2) {
                // 年轻热点：实心复合瓣（与群岛同一个组装器），refR 控制峰高。
                builder.addCompositeLandmass(one, cx, cz, r, cj, false);
                for (int i = 0; i < one.size(); i++) {
                    V2ContinentLobe.Lobe l = one.get(i);
                    one.set(i, new V2ContinentLobe.Lobe(l.x(), l.z(), l.r(), l.cos(), l.sin(),
                            l.el(), l.taper(), l.sea(), refR));
                }
            } else {
                // ★ 2026-12-10 环礁：外盘 − 内海负瓣 = 环状礁盘 + 中央潟湖。
                //   与大陆内海负瓣同一套机制（sea 瓣由 value() 压低）。
                //   j≥4 的 refR 放大 ⇒ 环整体沉到水下（海山/沉没环礁）。
                double ringW = Math.max(200.0, r * 0.22);
                double inner = Math.max(120.0, r - ringW);
                double atollRef = j >= 4 ? r * 1.5 : r;
                one.add(new V2ContinentLobe.Lobe(cx, cz, r, 1.0, 0.0, 1.0, 0.0,
                        false, atollRef));
                // 内海负瓣：统一内海规则（SEA_DEPTH=0.32）下，用更小的 refR 提高
                //   该瓣的 m0 ⇒ 压低量足够把中央挖成潟湖（与大陆内海同一套规则，
                //   只是瓣参数的差别，不再单独用另一套 0.62 系数）。
                one.add(new V2ContinentLobe.Lobe(cx, cz, inner, 1.0, 0.0, 1.0, 0.0,
                        true, atollRef * 0.5));
                // 2 个扰动瓣：环缘不规则，不是完美圆环。
                for (int k = 0; k < 2; k++) {
                    long ck = mix64(cj ^ (0x77L + k * 37L));
                    double pa = 2.0 * Math.PI * V2ContinentLobeFields.hash01(seed, ck, 9 + k);
                    double off = r * (0.55 + 0.25
                            * V2ContinentLobeFields.hash01(seed, ck, 11 + k));
                    double pr = r * (0.35 + 0.20
                            * V2ContinentLobeFields.hash01(seed, ck, 13 + k));
                    double pel = 0.70 + 0.30
                            * V2ContinentLobeFields.hash01(seed, ck, 15 + k);
                    one.add(new V2ContinentLobe.Lobe(cx + off * Math.cos(pa),
                            cz + off * Math.sin(pa), pr, Math.cos(pa), Math.sin(pa),
                            pel, 0.0, false, atollRef));
                }
                // ★ 2026-12-10：不再写死 extent=r*1.15 —— 扰动瓣可到 0.8r+0.55r=1.35r，
                //   写死的 extent 会让剪枝盒切进浅滩带（10 格 bank 0.9→0 的硬断崖）。
            }
            islands.addAll(one);
            double band = Math.min(HS_BANK_BAND_MAX,
                    Math.max(HS_BANK_BAND_MIN, HS_BANK_BAND_OF_R * r));
            // 浅滩只用非 sea 瓣（潟湖不被填成浅滩）。
            List<V2ContinentLobe.Lobe> bankLobes = new ArrayList<>(one.size());
            for (V2ContinentLobe.Lobe l : one) {
                if (!l.sea()) bankLobes.add(l);
            }
            // 剪枝半径 = 含带 + 外缘扰动余量的保守上界（按实际瓣几何，不再写死）。
            double pruneReach = V2ContinentLobeFields.bankPruneReach(cx, cz, bankLobes,
                    band * (1.0 + V2ContinentLobeFields.BANK_EDGE_AMPL));
            banks.add(new BankPoint(cx, cz, pruneReach,
                    bankLobes.toArray(new V2ContinentLobe.Lobe[0]), band));
        }
        cache.put(key, islands.toArray(new V2ContinentLobe.Lobe[0]));
        bankCache.put(key, banks.toArray(new BankPoint[0]));
    }

    /** 诊断只读：该热点格的链瓣（可能为空）。 */
    V2ContinentLobe.Lobe[] debugLobes(long gx, long gz) {
        return lobesOf(gx, gz);
    }

    private long key(long gx, long gz) {
        // ★ 2026-12-29：缓存键必须一一映射；原 mix64(gx*C1 ^ gz*C2 ^ seed) 有系统性碰撞
        //   （(-a,b) 与 (a,-b) 同 key）⇒ 缓存命中会返回邻格/镜像格的瓣，产出随采样顺序漂移。
        return V2ContinentLobeFields.cacheCellKey(gx, gz);
    }

    /** C¹ 平滑 max（浅滩多瓣交界不能硬取最大）。 */
    private static double smoothMax(double a, double b, double k) {
        return -com.geogenesis.worldgen.terrain.TectonicField.smoothMin(-a, -b, k);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static long mix64(long v) {
        v = (v ^ (v >>> 30)) * 0xbf58476d1ce4e5b9L;
        v = (v ^ (v >>> 27)) * 0x94d049bb133111ebL;
        return v ^ (v >>> 31);
    }
}
