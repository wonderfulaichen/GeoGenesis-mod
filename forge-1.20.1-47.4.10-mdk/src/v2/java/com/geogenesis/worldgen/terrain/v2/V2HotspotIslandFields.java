package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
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
final class V2HotspotIslandFields {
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

    private record BankPoint(double x, double z, double extent,
                             V2ContinentLobe.Lobe[] lobes, double band) {
    }

    private final long seed;
    private final BiFunction<Double, Double, TectonicField.Sample> tectonics;
    private final V2ContinentLobeFields builder;
    private final ConcurrentHashMap<Long, V2ContinentLobe.Lobe[]> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, BankPoint[]> bankCache = new ConcurrentHashMap<>();

    V2HotspotIslandFields(long seed,
                          BiFunction<Double, Double, TectonicField.Sample> tectonics) {
        this.seed = seed;
        this.tectonics = tectonics;
        this.builder = new V2ContinentLobeFields(seed, 1.0);
    }

    double value(double x, double z) {
        long gx0 = (long) Math.floor(x / HS_GRID);
        long gz0 = (long) Math.floor(z / HS_GRID);
        double best = -1.0e9;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (V2ContinentLobe.Lobe lobe : lobesOf(gx, gz)) {
                    best = Math.max(best, lobe.valueAt(x, z));
                }
            }
        }
        return best;
    }

    double bankValue(double x, double z) {
        long gx0 = (long) Math.floor(x / HS_GRID);
        long gz0 = (long) Math.floor(z / HS_GRID);
        double best = 0.0;
        for (long gz = gz0 - SEARCH; gz <= gz0 + SEARCH; gz++) {
            for (long gx = gx0 - SEARCH; gx <= gx0 + SEARCH; gx++) {
                for (BankPoint b : banksOf(gx, gz)) {
                    double reach = b.extent() + b.band();
                    if (Math.abs(x - b.x()) > reach || Math.abs(z - b.z()) > reach) continue;
                    for (V2ContinentLobe.Lobe lobe : b.lobes()) {
                        double d = lobe.edgeDistance(x, z);
                        if (d <= 0.0) return 1.0;
                        if (d >= b.band()) continue;
                        double t = d / b.band();
                        best = Math.max(best, 1.0 - t * t * (3.0 - 2.0 * t));
                    }
                }
            }
        }
        return best;
    }

    private V2ContinentLobe.Lobe[] lobesOf(long gx, long gz) {
        long key = key(gx, gz);
        V2ContinentLobe.Lobe[] cached = cache.get(key);
        if (cached != null) return cached;
        build(gx, gz);
        cached = cache.get(key);
        return cached == null ? NO_LOBES : cached;
    }

    private BankPoint[] banksOf(long gx, long gz) {
        long key = key(gx, gz);
        BankPoint[] cached = bankCache.get(key);
        if (cached != null) return cached;
        build(gx, gz);
        cached = bankCache.get(key);
        return cached == null ? NO_BANKS : cached;
    }

    private void build(long gx, long gz) {
        long key = key(gx, gz);
        if (cache.containsKey(key)) return;
        double hx = (gx + 0.5) * HS_GRID;
        double hz = (gz + 0.5) * HS_GRID;
        long id = mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed ^ 0x51L);
        if (V2ContinentLobeFields.hash01(seed, id, 1) >= HS_PROB) {
            cache.put(key, NO_LOBES);
            bankCache.put(key, NO_BANKS);
            return;
        }
        // 链方向 = 热点处板块速度方向（与群岛同一套陆块，只是排布方式不同）。
        double dir = 0.0;
        TectonicField.Sample ts = tectonics.apply(hx, hz);
        if (ts != null && (Math.abs(ts.plateVelX()) + Math.abs(ts.plateVelZ()) > 1e-6)) {
            dir = Math.atan2(ts.plateVelZ(), ts.plateVelX());
        }
        dir += 0.6 * (V2ContinentLobeFields.hash01(seed, id, 2) - 0.5);
        double ux = Math.cos(dir);
        double uz = Math.sin(dir);
        double px = -uz;
        double pz = ux;
        List<V2ContinentLobe.Lobe> islands = new ArrayList<>(HS_COUNT * 4);
        List<BankPoint> banks = new ArrayList<>(HS_COUNT);
        for (int j = 0; j < HS_COUNT; j++) {
            long cj = mix64(id ^ (0xB7L + j * 29L));
            double trail = j * HS_TRAIL * (0.85 + 0.3 * V2ContinentLobeFields.hash01(seed, cj, 3));
            double side = HS_TRAIL * 0.18
                    * (V2ContinentLobeFields.hash01(seed, cj, 4) - 0.5);
            double cx = hx + ux * trail + px * side;
            double cz = hz + uz * trail + pz * side;
            double r = lerp(HS_R_MIN, HS_R_MAX, V2ContinentLobeFields.hash01(seed, cj, 5))
                    * Math.max(0.45, 1.0 - HS_SHRINK * j);
            // refR 控制峰值：j=0 → r（出水）；越老越大（沉为浅滩/海山）。
            double refR = r * (1.0 + HS_SINK * j);
            List<V2ContinentLobe.Lobe> one = new ArrayList<>(6);
            // 复合瓣组装（与群岛/大陆同一个方法）；addCompositeLandmass 内部用 refR=r，
            // 这里对每座整体缩放：先按 r 组装，再把所有瓣的 refR 替换为 refR。
            double extent = builder.addCompositeLandmass(one, cx, cz, r, cj, false);
            for (int i = 0; i < one.size(); i++) {
                V2ContinentLobe.Lobe l = one.get(i);
                one.set(i, new V2ContinentLobe.Lobe(l.x(), l.z(), l.r(), l.cos(), l.sin(),
                        l.el(), l.taper(), l.sea(), refR));
            }
            islands.addAll(one);
            double band = Math.min(HS_BANK_BAND_MAX,
                    Math.max(HS_BANK_BAND_MIN, HS_BANK_BAND_OF_R * r));
            banks.add(new BankPoint(cx, cz, extent,
                    one.toArray(new V2ContinentLobe.Lobe[0]), band));
        }
        cache.put(key, islands.toArray(new V2ContinentLobe.Lobe[0]));
        bankCache.put(key, banks.toArray(new BankPoint[0]));
    }

    private long key(long gx, long gz) {
        return mix64(gx * 0x9E3779B97F4A7C15L ^ gz * 0xC2B2AE3D27D4EB4FL ^ seed ^ 0x7C31L);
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
