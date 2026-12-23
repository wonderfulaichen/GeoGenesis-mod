package com.geogenesis.worldgen.process;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/** Runtime-private integer B input storage. One lease per caller; no executor or nested lease. */
final class BInputBlockCache implements AutoCloseable {
    interface Sampler { double sample(int x, int z); }
    interface Sink { void accept(int x, int z, double value); }
    static final class InputMetrics {
        long visited, blockHits, samplerCalls;
        @Override public String toString() {
            return "visited=" + visited + ",blockHits=" + blockHits + ",samplerCalls=" + samplerCalls;
        }
    }
    record Stats(int allocated, int peakAllocated, int leased, int peakLeased,
                 long requests, long hits, long evaluations, long evictions,
                 long blockWaits, long capacityWaits, long payloadBytes) {}
    // Nonfinite protocol values cannot collide with stored B (fill accepts finite values only).
    static final long NO_BLOCK = 0x7ff8000000000001L, INVALID_POINT = 0x7ff8000000000002L,
            CLOSED = 0x7ff8000000000003L;
    static final class PeekMetrics {
        final java.util.concurrent.atomic.LongAdder calls = new java.util.concurrent.atomic.LongAdder(),
                waitNs = new java.util.concurrent.atomic.LongAdder(), heldNs = new java.util.concurrent.atomic.LongAdder();
    }
    /** Read value + validity at one metadata linearization point; never lease, fill or touch LRU. */
    long peekBits(int x, int z, PeekMetrics metrics) {
        long start = metrics == null ? 0 : System.nanoTime();
        synchronized (metadata) {
            long acquired = metrics == null ? 0 : System.nanoTime();
            try {
                if (closed) return CLOSED;
                Slot s = index.get(Slot.key(Math.floorDiv(x, 32), Math.floorDiv(z, 32)));
                if (s == null) return NO_BLOCK;
                int i = Math.floorMod(z, 32) * 32 + Math.floorMod(x, 32);
                if ((s.valid[i >>> 6] & (1L << (i & 63))) == 0) return INVALID_POINT;
                return s.bits[i];
            } finally {
                if (metrics != null) {
                    metrics.calls.increment(); metrics.waitNs.add(acquired - start);
                    metrics.heldNs.add(System.nanoTime() - acquired);
                }
            }
        }
    }
    private static final class Slot {
        final ReentrantLock lock = new ReentrantLock();
        long[] bits, valid;
        int x, z, leases;
        Slot previous, next;
        boolean assigned;
        long key() { return key(x, z); }
        private static long key(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }
    }
    private final Object metadata = new Object();
    private final Slot[] slots;
    private Map<Long, Slot> index = new HashMap<>();
    // Only unleased slots are linked, oldest first. Index includes leased/waiting slots.
    private Slot first, last;
    private volatile boolean closed;
    private int allocated, peakAllocated, leased, peakLeased;
    private long requests, hits, evaluations, evictions, blockWaits, capacityWaits;

    BInputBlockCache(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("positive B block capacity required");
        slots = new Slot[capacity];
        for (int i = 0; i < capacity; i++) { slots[i] = new Slot(); append(slots[i]); }
    }
    private void check(BooleanSupplier cancelled) {
        ParticleTile.check(() -> closed || cancelled.getAsBoolean());
    }
    private Slot acquire(int bx, int bz, BooleanSupplier cancelled) throws InterruptedException {
        synchronized (metadata) {
            for (;;) {
                check(cancelled);
                long key = Slot.key(bx, bz);
                Slot found = index.get(key);
                if (found != null) return lease(found);
                Slot oldest = first;
                if (oldest != null) {
                    if (oldest.assigned) { index.remove(oldest.key()); evictions++; }
                    if (oldest.bits == null) {
                        oldest.bits = new long[1024]; oldest.valid = new long[16];
                        peakAllocated = Math.max(peakAllocated, ++allocated);
                    } else Arrays.fill(oldest.valid, 0);
                    oldest.x = bx; oldest.z = bz; oldest.assigned = true;
                    index.put(key, oldest);
                    return lease(oldest);
                }
                capacityWaits++;
                metadata.wait(25); // cancellation tokens need not interrupt the waiting thread
            }
        }
    }
    private Slot lease(Slot s) {
        if (s.leases++ == 0) unlink(s);
        peakLeased = Math.max(peakLeased, ++leased);
        return s;
    }
    private void release(Slot s) {
        synchronized (metadata) {
            s.leases--; leased--;
            if (s.leases == 0) {
                if (closed) discard(s);
                append(s);
            }
            metadata.notifyAll();
        }
    }
    private void unlink(Slot s) {
        if (s.previous == null) first = s.next; else s.previous.next = s.next;
        if (s.next == null) last = s.previous; else s.next.previous = s.previous;
        s.previous = null; s.next = null;
    }
    private void append(Slot s) {
        s.previous = last; s.next = null;
        if (last == null) first = s; else last.next = s;
        last = s;
    }
    private void discard(Slot s) {
        if (s.assigned) index.remove(s.key());
        if (s.bits != null) { s.bits = null; s.valid = null; allocated--; }
        s.assigned = false;
    }
    private static final Sink NOOP_SINK = (x, z, v) -> { };

    /**
     * 预填矩形内所有未命中的 32×32 block（R005 异构并行第一步）。
     *
     * <p>动机：8 个 tile worker 同时建相邻 tile 时，146² 区域高度重叠，会在
     * {@link #copy} 的第二遍 pending 上互相等锁（JFR：B-P-tile 671 次 tryLockNanos）。
     * 先在 tile 提交前把 block 并行填好，worker 的 copy 就全部走第一遍命中，不再等待。</p>
     *
     * <p>并行度必须交给调用方的 tile 线程池（{@code workers} 个），不能用
     * {@code commonPool}：后者默认 ~核数 线程，会把 80 万格采样摊到 31 线程上，
     * 总量不变但缓存/调度开销让 CPU 涨 20%+。</p>
     *
     * <p>语义：只提前填充，不改采样公式；每个 block 仍只由一个线程 fill，
     * 拿不到锁就跳过（其结果同样有效）。因此与不预填的产出逐位相同。</p>
     */
    void prefetch(int x0, int z0, int width, int height, Sampler sampler,
                  BooleanSupplier cancelled, java.util.concurrent.ExecutorService executor) {
        if (width < 1 || height < 1) return;
        int x1 = x0 + width, z1 = z0 + height;
        int bx0 = Math.floorDiv(x0, 32), bx1 = Math.floorDiv(x1 - 1, 32);
        int bz0 = Math.floorDiv(z0, 32), bz1 = Math.floorDiv(z1 - 1, 32);
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (int bz = bz0; bz <= bz1; bz++) {
            for (int bx = bx0; bx <= bx1; bx++) {
                // 重叠窗口常整块已在缓存：直接跳过，不占 executor、不重扫 1024 个点。
                if (alreadyFilled(bx, bz, x0, z0, x1, z1)) continue;
                final int fbx = bx, fbz = bz;
                futures.add(executor.submit(() -> fillBlock(fbx, fbz, x0, z0, x1, z1, sampler, cancelled)));
                // 大窗口的 block 数（1401² ≈ 1936）会超过调用方固定队列（512）：
                // 分批提交并等完再下一批，避免 AbortPolicy 把整条预填拒掉。
                if (futures.size() >= PREFETCH_BATCH) {
                    awaitPrefetch(futures);
                    futures.clear();
                }
            }
        }
        if (!futures.isEmpty()) awaitPrefetch(futures);
    }

    private static final int PREFETCH_BATCH = 64;

    /** 该 block 与请求矩形的交集是否已全部有效（只读快照；不改 LRU/租约）。 */
    private boolean alreadyFilled(int bx, int bz, int x0, int z0, int x1, int z1) {
        int lx0 = Math.max(x0, bx * 32), lx1 = Math.min(x1, bx * 32 + 32);
        int lz0 = Math.max(z0, bz * 32), lz1 = Math.min(z1, bz * 32 + 32);
        if (lx0 >= lx1 || lz0 >= lz1) return true;
        synchronized (metadata) {
            Slot s = index.get(Slot.key(bx, bz));
            if (s == null) return false;
            int colOff = Math.floorMod(lx0, 32), colLen = lx1 - lx0;
            long colMask = colLen == 32 ? 0xffffffffL : (((1L << colLen) - 1L) << colOff);
            int row0 = Math.floorMod(lz0, 32), rows = lz1 - lz0;
            for (int r = 0; r < rows; r++) {
                int z = row0 + r;
                long mask = colMask << ((z & 1) << 5);
                if ((s.valid[z >>> 1] & mask) != mask) return false;
            }
            return true;
        }
    }

    private static void awaitPrefetch(List<java.util.concurrent.Future<?>> futures) {
        for (java.util.concurrent.Future<?> f : futures) {
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException("B prefetch interrupted");
            } catch (java.util.concurrent.ExecutionException e) {
                if (e.getCause() instanceof RuntimeException re) throw re;
                throw new IllegalStateException("B prefetch failed", e.getCause());
            }
        }
    }

    private void fillBlock(int bx, int bz, int x0, int z0, int x1, int z1,
                           Sampler sampler, BooleanSupplier cancelled) {
        Slot s;
        try {
            s = acquire(bx, bz, cancelled);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("B prefetch interrupted");
        }
        try {
            if (!s.lock.tryLock()) return;   // 别人正在填同一 block，跳过即可（结果同样有效）
            try {
                fill(s, Math.max(x0, bx * 32), Math.max(z0, bz * 32),
                        Math.min(x1, bx * 32 + 32), Math.min(z1, bz * 32 + 32),
                        sampler, NOOP_SINK, cancelled, new InputMetrics());
            } finally {
                s.lock.unlock();
            }
        } finally {
            release(s);
        }
    }

    /** Inclusive-exclusive rectangle; each block is released before requesting the next. */
    void copy(int x0, int z0, int width, int height, Sampler sampler, Sink sink,
              BooleanSupplier cancelled) {
        copy(x0, z0, width, height, sampler, sink, cancelled, new InputMetrics());
    }
    void copy(int x0, int z0, int width, int height, Sampler sampler, Sink sink,
              BooleanSupplier cancelled, InputMetrics metrics) {
        if (width < 1 || height < 1) throw new IllegalArgumentException("positive rectangle required");
        try {
            int x1 = Math.addExact(x0, width), z1 = Math.addExact(z0, height);
            int bx0 = Math.floorDiv(x0, 32), bx1 = Math.floorDiv(x1 - 1, 32);
            int bz0 = Math.floorDiv(z0, 32), bz1 = Math.floorDiv(z1 - 1, 32);
            // 第一遍：优先算未被占用的槽。相邻 tile 的槽高度重叠，固定光栅序会让所有
            // worker 都卡在同一个槽上（实测 20 核只跑到 <1 核）。跳过后回头补，结果不变。
            List<int[]> pending = new ArrayList<>();
            for (int bz = bz0; bz <= bz1; bz++) {
                for (int bx = bx0; bx <= bx1; bx++) {
                    Slot s = acquire(bx, bz, cancelled);
                    if (!s.lock.tryLock()) {
                        release(s);
                        pending.add(new int[]{bx, bz});
                        continue;
                    }
                    try {
                        fill(s, Math.max(x0, bx * 32), Math.max(z0, bz * 32),
                                Math.min(x1, bx * 32 + 32), Math.min(z1, bz * 32 + 32),
                                sampler, sink, cancelled, metrics);
                    } finally {
                        s.lock.unlock();
                        release(s);
                    }
                }
            }
            // 第二遍：只剩被其他 worker 占用的槽，按原语义阻塞等待其填充完成。
            for (int[] p : pending) {
                Slot s = acquire(p[0], p[1], cancelled);
                try {
                    while (!s.lock.tryLock(25, TimeUnit.MILLISECONDS)) {
                        synchronized (metadata) { blockWaits++; }
                        check(cancelled);
                    }
                    try {
                        fill(s, Math.max(x0, p[0] * 32), Math.max(z0, p[1] * 32),
                                Math.min(x1, p[0] * 32 + 32), Math.min(z1, p[1] * 32 + 32),
                                sampler, sink, cancelled, metrics);
                    } finally { s.lock.unlock(); }
                } finally { release(s); }
            }
            check(cancelled);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CancellationException("B input wait interrupted");
        }
    }
    private void fill(Slot s, int x0, int z0, int x1, int z1, Sampler sampler, Sink sink,
                      BooleanSupplier cancelled, InputMetrics metrics) {
        long count = 0, reused = 0, computed = 0;
        try {
            for (int z = z0; z < z1; z++) for (int x = x0; x < x1; x++) {
                check(cancelled); count++;
                int i = Math.floorMod(z, 32) * 32 + Math.floorMod(x, 32);
                long mask = 1L << (i & 63);
                if ((s.valid[i >>> 6] & mask) == 0) {
                    computed++;
                    double value = sampler.sample(x, z);
                    if (!Double.isFinite(value)) throw new IllegalStateException("nonfinite B input");
                    // close linearizes against point publication, never against slow evaluation.
                    synchronized (metadata) {
                        if (closed) throw new CancellationException("B input closed");
                        s.bits[i] = Double.doubleToRawLongBits(value);
                        s.valid[i >>> 6] |= mask;
                    }
                } else reused++;
                check(cancelled);
                sink.accept(x, z, Double.longBitsToDouble(s.bits[i]));
            }
        } finally {
            metrics.visited += count; metrics.blockHits += reused; metrics.samplerCalls += computed;
            synchronized (metadata) { requests += count; hits += reused; evaluations += computed; }
        }
    }
    Stats stats() {
        synchronized (metadata) {
            return new Stats(allocated, peakAllocated, leased, peakLeased, requests, hits,
                    evaluations, evictions, blockWaits, capacityWaits, allocated * 8320L);
        }
    }
    @Override public void close() {
        synchronized (metadata) {
            closed = true;
            for (Slot s : slots) if (s.leases == 0) discard(s);
            index = new HashMap<>(); // drop table capacity as well as entries on retirement
            metadata.notifyAll();
        }
    }
}
