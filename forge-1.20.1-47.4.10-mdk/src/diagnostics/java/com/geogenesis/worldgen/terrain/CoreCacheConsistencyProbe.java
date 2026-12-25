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
        System.out.println(pass ? "CORE CACHE CONSISTENCY PASS" : "CORE CACHE CONSISTENCY FAIL");
        System.exit(pass ? 0 : 1);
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
