package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.LongObjectCache;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleBinaryOperator;

/**
 * 岛弧的小尺寸陆块群（2026-12-10，用户口径：与群岛/大陆同一套生成机制与尺寸）。
 *
 * <p>与 {@link V2ContinentLobeFields} 的岛尺寸类完全同构：复合瓣（主瓣 + 副瓣 +
 * 半岛）+ 岛架浅滩（edgeDistance + band），半径 315~900 块（与群岛 315~1260 同量级）。
 * 唯一区别是<b>选址</b>：格点落在汇聚带（conv 门控），因此沿俯冲带形成岛链。</p>
 *
 * <p>构造场只决定「这一格能不能长岛」，岛体是局部复合瓣 —— 配对切换处最多
 * 少一座岛，不会留下沿等值线的线性硬边。</p>
 */
final class V2ArcIslandFields implements V2ContinentLobeFields.WorldLobeSource {
    /** 弧岛格点间距（块）。 */
    static final double ARC_SITE_GRID = 2_600.0;
    /** 格点成岛概率（再乘 conv 门控）。 */
    static final double ARC_SITE_PROB = 0.55;
    /** 小陆块半径范围（块）：与群岛同量级（315~1260）。 */
    static final double ARC_R_MIN = 315.0;
    static final double ARC_R_MAX = 900.0;
    /** 汇聚度门控窗。 */
    static final double ARC_CONV_LO = 0.15;
    static final double ARC_CONV_HI = 0.55;
    /** 浅滩带宽（与群岛同一套：× 陆核半径，夹逼 180~420）。 */
    static final double ARC_BANK_BAND_OF_R = 0.8;
    static final double ARC_BANK_BAND_MIN = 180.0;
    static final double ARC_BANK_BAND_MAX = 420.0;

    private static final V2ContinentLobe.Lobe[] NO_LOBES = new V2ContinentLobe.Lobe[0];
    private static final BankPoint[] NO_BANKS = new BankPoint[0];
    private static final int SEARCH = 1;

    /** 一座弧岛陆块的浅滩：中心/剪枝半径（含带）/岛体瓣/带宽。 */
    private record BankPoint(double x, double z, double pruneReach,
                             V2ContinentLobe.Lobe[] lobes, double band) {
    }

    private final long seed;
    private final DoubleBinaryOperator convAt;
    private final V2ContinentLobeFields builder;
    private final LongObjectCache<V2ContinentLobe.Lobe[]> cache = new LongObjectCache<>();
    private final LongObjectCache<BankPoint[]> bankCache = new LongObjectCache<>();

    /**
     * @param convAt 块坐标 → 汇聚度（V2 扭曲坐标下的构造采样）
     */
    V2ArcIslandFields(long seed, DoubleBinaryOperator convAt) {
        this.seed = seed;
        this.convAt = convAt;
        // 借用群岛/大陆的复合瓣组装器；gridBlocks 在该路径不参与计算。
        this.builder = new V2ContinentLobeFields(seed, 1.0);
    }

    /** 统一合成入口（2026-12-10）：弧岛不再自成一场，输出 [best1, best2, seaCut]。 */
    @Override
    public void evaluate(double x, double z, double[] out) {
        long gx0 = (long) Math.floor(x / ARC_SITE_GRID);
        long gz0 = (long) Math.floor(z / ARC_SITE_GRID);
        double best1 = Double.NEGATIVE_INFINITY;
        double best2 = Double.NEGATIVE_INFINITY;
        LongObjectCache.Local<V2ContinentLobe.Lobe[]> local = cache.local();
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz, local)) {
                    double v = lobe.valueAt(x, z);
                    if (v > best1) {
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
        out[2] = 0.0;
    }

    /** 诊断只读：源内单独合成值（与统一规则同一套 top-two / 内海钳制）。 */
    double value(double x, double z) {
        double[] buf = new double[3];
        evaluate(x, z, buf);
        if (buf[0] == Double.NEGATIVE_INFINITY) return -1.0e9;
        return V2ContinentLobeFields.smoothMax(buf[0], buf[1],
                V2ContinentLobeFields.LOBE_BLEND);
    }

    /** 弧岛浅滩权重 0..1（与群岛同一个 edgeDistance + band 模型）。 */
    @Override
    public double bankValue(double x, double z) {
        long gx0 = (long) Math.floor(x / ARC_SITE_GRID);
        long gz0 = (long) Math.floor(z / ARC_SITE_GRID);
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
     * 诊断只读（2026-12-10）：列出该点 3×3 窗口内每座弧岛浅滩的剪枝/衰减状态。
     * 格式见 {@link V2ContinentLobeFields#debugBankTrace(double, double)}。
     */
    public String debugBankTrace(double x, double z) {
        long gx0 = (long) Math.floor(x / ARC_SITE_GRID);
        long gz0 = (long) Math.floor(z / ARC_SITE_GRID);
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
        double cx = (gx + 0.5) * ARC_SITE_GRID;
        double cz = (gz + 0.5) * ARC_SITE_GRID;
        double gate = smoothstep(ARC_CONV_LO, ARC_CONV_HI, convAt.applyAsDouble(cx, cz));
        if (gate <= 0.0) {
            cache.put(key, NO_LOBES);
            bankCache.put(key, NO_BANKS);
            return;
        }
        long id = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed);
        if (V2ContinentLobeFields.hash01(seed, id, 1) >= ARC_SITE_PROB * gate) {
            cache.put(key, NO_LOBES);
            bankCache.put(key, NO_BANKS);
            return;
        }
        int n = V2ContinentLobeFields.hash01(seed, id, 2) < 0.5 ? 1 : 2;
        List<V2ContinentLobe.Lobe> islands = new ArrayList<>(n * 4);
        List<BankPoint> banks = new ArrayList<>(n);
        for (int k = 0; k < n; k++) {
            long kid = mix64(id ^ (0x2B1L + k * 23L));
            double pa = 2.0 * Math.PI * V2ContinentLobeFields.hash01(seed, kid, 3);
            double pd = 0.32 * ARC_SITE_GRID
                    * V2ContinentLobeFields.hash01(seed, kid, 4);
            double r = lerp(ARC_R_MIN, ARC_R_MAX, V2ContinentLobeFields.hash01(seed, kid, 5))
                    * (0.75 + 0.5 * V2ContinentLobeFields.hash01(seed, kid, 6));
            double ix = cx + pd * Math.cos(pa);
            double iz = cz + pd * Math.sin(pa);
            List<V2ContinentLobe.Lobe> one = new ArrayList<>(6);
            builder.addCompositeLandmass(one, ix, iz, r, kid, false);
            islands.addAll(one);
            double band = Math.min(ARC_BANK_BAND_MAX,
                    Math.max(ARC_BANK_BAND_MIN, ARC_BANK_BAND_OF_R * r));
            double pruneReach = V2ContinentLobeFields.bankPruneReach(ix, iz, one,
                    band * (1.0 + V2ContinentLobeFields.BANK_EDGE_AMPL));
            banks.add(new BankPoint(ix, iz, pruneReach,
                    one.toArray(new V2ContinentLobe.Lobe[0]), band));
        }
        cache.put(key, islands.toArray(new V2ContinentLobe.Lobe[0]));
        bankCache.put(key, banks.toArray(new BankPoint[0]));
    }

    private long key(long gx, long gz) {
        // ★ 2026-12-29：缓存键必须一一映射；原 mix64(gx*C1 ^ gz*C2 ^ seed) 有系统性碰撞
        //   （(-a,b) 与 (a,-b) 同 key）⇒ 缓存命中会返回邻格/镜像格的瓣，产出随采样顺序漂移。
        return V2ContinentLobeFields.cacheCellKey(gx, gz);
    }

    private static double smoothstep(double e0, double e1, double x) {
        double t = x <= e0 ? 0.0 : (x >= e1 ? 1.0 : (x - e0) / (e1 - e0));
        return t * t * (3.0 - 2.0 * t);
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
