package com.geogenesis.worldgen.terrain;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;

/**
 * 原始 {@code long} 键的对象缓存。
 *
 * <p><b>为什么不用 {@code ConcurrentHashMap<Long,V>}</b>：地形采样是每点/每瓣都查缓存的热路径，
 * {@code Long} 键会在每次 {@code get/put} 自动装箱；JFR 实测这类装箱占 tile 构建分配压力的
 * 90% 以上，16 个 worker 并行时制造大量短命对象和 GC。</p>
 *
 * <p><b>结构</b>：每个线程一份 4 路组相联表（默认 256 组 × 4 路）承接绝大多数命中；未命中才查
 * 共享 {@link ConcurrentHashMap}，因此装箱只发生在“每线程首次见到该键”。共享表保持值的唯一性，
 * 线程本地表只缓存引用。用组相联而非直接映射，是因为 {@code ContinentField} 每个采样点要查
 * 9×9=81 个格，直接映射会互相覆盖，实测仍有 38% 落到共享表。</p>
 *
 * <p><b>失效</b>：{@link #clear()} 递增世代；各线程下次访问时清空自己的槽位。
 * 适用于种子/参数/下限变化后必须整体作废的纯缓存。</p>
 */
public final class LongObjectCache<V> {
    private static final int DEFAULT_BITS = 8;
    private static final int WAYS = 4;

    private final int setMask;
    /**
     * 共享表按世代整体替换（volatile）：{@link #clear()} 先换表再递增 {@link #epoch}。
     * 读端按「先读 epoch、再读 map」的 acquire 顺序取得一致世代快照，避免
     * 「已清空本地表却仍从旧共享表读回旧值」的竞态。
     */
    private volatile ConcurrentHashMap<Long, V> shared = new ConcurrentHashMap<>();
    private final ThreadLocal<Local<V>> local;
    private volatile long epoch;

    public LongObjectCache() {
        this(DEFAULT_BITS);
    }

    public LongObjectCache(int bits) {
        int b = Math.max(4, Math.min(14, bits));
        this.setMask = (1 << b) - 1;
        int sets = 1 << b;
        this.local = ThreadLocal.withInitial(() -> new Local<>(sets));
    }

    /** 当前线程的本地表；在热点循环外取一次，循环内用 {@link #get(long, Local)} 复用。 */
    public Local<V> local() {
        return local.get();
    }

    /** 只查缓存；未命中返回 {@code null}。 */
    public V get(long key) {
        return get(key, local.get());
    }

    /** 使用调用方预先取得的本地表查询（避免每次 ThreadLocal 查找）。 */
    public V get(long key, Local<V> l) {
        long e = epoch;
        ConcurrentHashMap<Long, V> map = shared;
        sync(l, e);
        int base = base(key);
        for (int i = 0; i < WAYS; i++) {
            int s = base + i;
            if (l.valid[s] && l.keys[s] == key) {
                return l.value(s);
            }
        }
        V value = map.get(key);
        if (value != null) {
            store(l, key, value);
        }
        return value;
    }

    /** 查缓存；未命中调用 loader 并写入（loader 返回 null 时不缓存）。 */
    public V get(long key, LongFunction<V> loader) {
        V value = get(key);
        if (value != null) {
            return value;
        }
        long e = epoch;
        ConcurrentHashMap<Long, V> map = shared;
        // 冷键并发只允许一个线程构建；其余线程等待后直接取结果，避免 N 个 worker
        // 同时重跑昂贵的大陆/瓣场构建（实测总 CPU 会随 worker 数线性上涨）。
        value = map.computeIfAbsent(key, loader::apply);
        if (value != null && epoch == e) {
            Local<V> l = local.get();
            sync(l, e);
            store(l, key, value);
        }
        return value;
    }

    /** 是否已有该键（等价于 {@code get(key) != null}）。 */
    public boolean containsKey(long key) {
        return get(key) != null;
    }

    /** 显式写入（同时更新当前线程的本地表）。 */
    public void put(long key, V value) {
        put(key, value, local.get());
    }

    /** 使用调用方预先取得的本地表写入。 */
    public void put(long key, V value, Local<V> l) {
        long e = epoch;
        ConcurrentHashMap<Long, V> map = shared;
        sync(l, e);
        map.put(key, value);
        if (epoch == e) store(l, key, value);
    }

    /** 若键不存在则写入；返回旧值（无旧值返回 null）。 */
    public V putIfAbsent(long key, V value) {
        long e = epoch;
        ConcurrentHashMap<Long, V> map = shared;
        Local<V> l = local.get();
        sync(l, e);
        V prev = map.putIfAbsent(key, value);
        if (epoch == e) store(l, key, prev != null ? prev : value);
        return prev;
    }

    /**
     * 整体失效：先替换共享表、再递增 epoch（两个 volatile 写同线程有序）。
     * 返回后任何新读端看到新 epoch，也必然看到新表/已清空的本地表。
     */
    public void clear() {
        shared = new ConcurrentHashMap<>();
        epoch++;
    }

    /** 共享表规模（用于容量上限判断）。 */
    public int size() {
        return shared.size();
    }

    private int base(long key) {
        long h = key ^ (key >>> 32);
        return ((int) (h ^ (h >>> 16)) & setMask) * WAYS;
    }

    private void store(Local<V> l, long key, V value) {
        int base = base(key);
        for (int i = 0; i < WAYS; i++) {
            int s = base + i;
            if (!l.valid[s]) {
                l.keys[s] = key;
                l.values[s] = value;
                l.valid[s] = true;
                return;
            }
            if (l.keys[s] == key) {
                l.values[s] = value;
                return;
            }
        }
        int set = base / WAYS;
        int s = base + (l.cursor[set]++ & (WAYS - 1));
        l.keys[s] = key;
        l.values[s] = value;
        l.valid[s] = true;
    }

    private void sync(Local<V> l, long e) {
        if (l.epoch != e) {
            l.epoch = e;
            Arrays.fill(l.valid, false);
            Arrays.fill(l.values, null);
        }
    }

    public static final class Local<V> {
        final long[] keys;
        final Object[] values;
        final boolean[] valid;
        final int[] cursor;
        long epoch = Long.MIN_VALUE;

        Local(int sets) {
            keys = new long[sets * WAYS];
            values = new Object[sets * WAYS];
            valid = new boolean[sets * WAYS];
            cursor = new int[sets];
        }

        @SuppressWarnings("unchecked")
        V value(int slot) {
            return (V) values[slot];
        }
    }
}
