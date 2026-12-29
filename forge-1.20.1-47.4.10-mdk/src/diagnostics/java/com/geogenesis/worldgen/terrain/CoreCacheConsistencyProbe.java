package com.geogenesis.worldgen.terrain;

import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleBinaryOperator;

/**
 * 核心状态一致性守门探针（2026-12-25，批次 A 收尾）。
 *
 * <p>① {@link TectonicField#setSeed} 必须让每线程 pair 缓存失效：换种子后同一板块窗口的
 * 采样结果要与“用新种子新建实例”逐位一致，不能复用旧种子的成对常量。
 * ② {@link LongObjectCache#clear} 必须原子失效：clear 返回后，并发经过 clear 的读者线程
 * 也不得再从本地表返回旧世代的值。</p>
 */
public final class CoreCacheConsistencyProbe {
    private static boolean pass = true;

    public static void main(String[] args) throws Exception {
        tectonicSetSeedInvalidatesPairCache();
        longObjectCacheClearIsAtomic();
        cellCacheKeyOrderIndependence();
        System.out.println(pass ? "CORE CACHE CONSISTENCY PASS" : "CORE CACHE CONSISTENCY FAIL");
        System.exit(pass ? 0 : 1);
    }

    /**
     * ③ 格点缓存键必须一一映射：先采样其它区域（预热缓存）不得改变同一坐标的采样值。
     *
     * <p>旧键 {@code mix(seed,cx,cz)} / {@code mix64(gx*C1 ^ gz*C2 ^ seed)} 会把不同格
     * （实测 (-1,1) 与 (1,-1)、(-2,2) 与 (2,-2) 等）映射到同一 long，缓存命中返回镜像格
     * 内容；于是同一种子冷启动与预热后产出不同（2026-12-29 修复）。</p>
     */
    private static void cellCacheKeyOrderIndependence() {
        long seed = 9_139_912_035_078_620_160L;
        double px = -382.5, pz = 474.5;

        ContinentField fresh = new ContinentField(TerrainParams.defaults());
        fresh.seed(seed);
        double expectedContinent = fresh.sample(px, pz);
        ContinentField warmed = new ContinentField(TerrainParams.defaults());
        warmed.seed(seed);
        for (int z = 1535; z <= 1680; z += 8) for (int x = 1535; x <= 1680; x += 8) {
            warmed.sample(x + 0.5, z + 0.5);
        }
        double warmedContinent = warmed.sample(px, pz);
        boolean continentSame = Double.doubleToRawLongBits(expectedContinent)
                == Double.doubleToRawLongBits(warmedContinent);
        check(continentSame, "ContinentField sample depends on prior sampling order: "
                + expectedContinent + " vs " + warmedContinent);
        System.out.println("continent cache order independence same=" + continentSame);

        double grid = com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField.DEFAULT_CONTINENT_GRID;
        var lobeFresh = new com.geogenesis.worldgen.terrain.v2.V2ContinentLobeFields(seed, grid);
        double expectedLobe = lobeFresh.value(px, pz);
        double expectedBank = lobeFresh.bankValue(px, pz);
        var lobeWarmed = new com.geogenesis.worldgen.terrain.v2.V2ContinentLobeFields(seed, grid);
        for (int i = 0; i < 9; i++) for (int j = 0; j < 9; j++) {
            double wx = (i - 4) * 2.5 * grid + grid * 0.37;
            double wz = (j - 4) * 2.5 * grid - grid * 0.41;
            lobeWarmed.value(wx, wz);
            lobeWarmed.bankValue(wx, wz);
        }
        boolean lobeSame = Double.doubleToRawLongBits(expectedLobe)
                == Double.doubleToRawLongBits(lobeWarmed.value(px, pz));
        boolean bankSame = Double.doubleToRawLongBits(expectedBank)
                == Double.doubleToRawLongBits(lobeWarmed.bankValue(px, pz));
        check(lobeSame, "V2ContinentLobeFields.value depends on prior sampling order: "
                + expectedLobe + " vs " + lobeWarmed.value(px, pz));
        check(bankSame, "V2ContinentLobeFields.bankValue depends on prior sampling order: "
                + expectedBank + " vs " + lobeWarmed.bankValue(px, pz));
        System.out.println("v2 lobe cache order independence value=" + lobeSame + " bank=" + bankSame
                + " grid=" + grid);
    }

    private static void tectonicSetSeedInvalidatesPairCache() {
        long seedA = 123456789L, seedB = 987654321L;
        double x = 300.5, z = -700.25;
        DoubleBinaryOperator cont = (a, b) -> 0.42;
        TectonicField field = new TectonicField(seedA);
        var before = field.sample(x, z, cont);
        field.setSeed(seedB);
        var after = field.sample(x, z, cont);
        TectonicField fresh = new TectonicField(seedB);
        var expected = fresh.sample(x, z, cont);
        boolean same = sameSample(after, expected);
        boolean differs = !sameSample(before, expected);
        check(same, "setSeed sample differs from fresh instance (stale ThreadLocal pair cache)");
        check(differs, "setSeed test vacuous: seedA and seedB produced identical sample");
        System.out.println("tectonic setSeed pairCache sameAsFresh=" + same + " differsFromOld=" + differs);
    }

    private static void longObjectCacheClearIsAtomic() throws Exception {
        LongObjectCache<String> cache = new LongObjectCache<>(10);
        cache.put(42L, "old");
        check("old".equals(cache.get(42L)), "warm local get");
        cache.clear();
        check(cache.get(42L) == null, "single-thread clear must invalidate local");
        check(cache.size() == 0, "single-thread clear must empty shared");
        cache.put(42L, "new");
        check("new".equals(cache.get(42L)), "put after clear");
        check("new".equals(cache.get(42L)), "second get after clear");
        check("loaded".equals(cache.get(43L, k -> "loaded")), "loader after clear");
        check(cache.putIfAbsent(44L, "a") == null && "a".equals(cache.putIfAbsent(44L, "b")),
                "putIfAbsent after clear");

        // 并发竞态回归：旧实现先 epoch++ 再 shared.clear()：大表 clear 较慢时，
        // 读者可能已按新 epoch 通过同步，再从旧表读回旧值并写入本地表，
        // 于是 clear 返回后同线程仍返回旧值。新实现先换表再递增 epoch，不存在该窗口。
        LongObjectCache<String> big = new LongObjectCache<>(10);
        int entries = 100_000;
        for (long k = 0; k < entries; k++) big.put(k, "v" + k);
        AtomicBoolean cleared = new AtomicBoolean();
        AtomicInteger stale = new AtomicInteger();
        int readers = 4;
        CountDownLatch warmed = new CountDownLatch(readers);
        Thread[] threads = new Thread[readers];
        for (int i = 0; i < readers; i++) {
            threads[i] = new Thread(() -> {
                big.get(0L); // 预热本地表旧值
                warmed.countDown();
                while (!cleared.get()) big.get(0L);
                if (big.get(0L) != null) stale.incrementAndGet();
            }, "cache-clear-reader-" + i);
            threads[i].start();
        }
        check(warmed.await(10, TimeUnit.SECONDS), "reader warmup");
        Thread.sleep(20);
        big.clear();
        cleared.set(true);
        for (Thread t : threads) t.join(10_000);
        check(stale.get() == 0, "clear returned stale value to concurrent reader: " + stale.get());
        System.out.println("longObjectCache clear atomic stale=" + stale.get());
    }

    private static boolean sameSample(TectonicField.Sample a, TectonicField.Sample b) {
        var components = TectonicField.Sample.class.getRecordComponents();
        try {
            for (var c : components) {
                Method m = c.getAccessor();
                Object va = m.invoke(a), vb = m.invoke(b);
                if (va instanceof Double da && vb instanceof Double db) {
                    if (Double.doubleToRawLongBits(da) != Double.doubleToRawLongBits(db)) return false;
                } else if (!java.util.Objects.equals(va, vb)) {
                    return false;
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        return true;
    }

    private static void check(boolean ok, String msg) {
        if (!ok) {
            pass = false;
            System.out.println("FAIL: " + msg);
        }
    }

    private CoreCacheConsistencyProbe() { }
}
