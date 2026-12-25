package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.diagnostics.WorldGenProfiler;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Isolated streaming B -> P authority. No F/model, application adapter or implicit prewarm. */
public final class ProcessRuntime implements AutoCloseable {
    public record Budget(int workers, int queuedTiles, int completedTiles) {
        public Budget {
            if (workers < 1 || queuedTiles < 1 || completedTiles < 1) {
                throw new IllegalArgumentException("positive bounded execution budgets required");
            }
        }
    }
    public record Sample(String identity, ProcessContext.BaseSample base, double eP, double yP,
                         SurfaceTile surface) {
        public Sample(String identity, ProcessContext.BaseSample base, double eP, double yP) {
            this(identity, base, eP, yP, null);
        }
        public double deltaE() { return eP - base.eB(); }
        public double deltaY() { return yP - base.yB(); }
        public String dischargeAvailability() {
            return identity.contains("|OFF|") ? "OFF" : "NOT_REQUESTED";
        }
    }
    public enum Missing { NOT_READY, CLOSED }
    public sealed interface Peek permits Ready, Unavailable {}
    public record Ready(Sample sample) implements Peek {}
    public record Unavailable(Missing reason) implements Peek {}
    public record Metrics(long builds, long successful, long failures, long cancelled,
                          int completed, int flights, int queued, int active,
                          long inlineFallbacks) {}
    // Package-private lifecycle seam for deterministic fault/race verification, not terrain injection.
    interface Observer {
        default void beforeBuild(TileGeometry.Owner owner) throws Exception {}
        default void beforePublish(TileGeometry.Owner owner) throws Exception {}
        default void beforeAssemble() throws Exception {}
    }
    // Diagnostic-only, task-local accounting. No global-total subtraction; no CPU sums.
    private static final AtomicLong DIAG_IDS = new AtomicLong();
    private final long diagnosticId = DIAG_IDS.incrementAndGet();
    private final ThreadLocal<SamplingTiming> samplingTiming = new ThreadLocal<>();
    public final class SamplingTiming implements AutoCloseable {
        private final SamplingTiming previous = samplingTiming.get();
        private final long id = DIAG_IDS.incrementAndGet(), start = System.nanoTime();
        private final String task;
        private final java.util.concurrent.atomic.LongAdder requests = new java.util.concurrent.atomic.LongAdder(),
                requestNs = new java.util.concurrent.atomic.LongAdder(), awaitNs = new java.util.concurrent.atomic.LongAdder(),
                assembleNs = new java.util.concurrent.atomic.LongAdder(), baseNs = new java.util.concurrent.atomic.LongAdder(),
                assembles = new java.util.concurrent.atomic.LongAdder();
        final BInputBlockCache.PeekMetrics peekMetrics = new BInputBlockCache.PeekMetrics();
        final java.util.concurrent.atomic.LongAdder baseHits = new java.util.concurrent.atomic.LongAdder(),
                noBlock = new java.util.concurrent.atomic.LongAdder(), invalidPoint = new java.util.concurrent.atomic.LongAdder(),
                peekClosed = new java.util.concurrent.atomic.LongAdder(), fractional = new java.util.concurrent.atomic.LongAdder(),
                negativeZero = new java.util.concurrent.atomic.LongAdder(), fallback = new java.util.concurrent.atomic.LongAdder(),
                rawBase = new java.util.concurrent.atomic.LongAdder(), pointHits = new java.util.concurrent.atomic.LongAdder();
        private SamplingTiming(String task) { this.task = task; }
        public void request(long prepare, long await) {
            requests.increment(); requestNs.add(prepare); awaitNs.add(await);
        }
        @Override public void close() {
            samplingTiming.set(previous);
            WorldGenProfiler.stutterLog("SAMPLING", "window-" + diagnosticId + "-" + id,
                    diagnosticLabel() + " window=" + id + " task=" + task + " startNs=" + start
                    + " endNs=" + System.nanoTime() + " requests=" + requests.sum()
                    + " requestNs=" + requestNs.sum() + " awaitNs=" + awaitNs.sum()
                    + " assembles=" + assembles.sum() + " assembleNs=" + assembleNs.sum()
                    + " assembleBaseNs=" + baseNs.sum()
                    + " baseCacheHits=" + baseHits.sum() + " baseFallback=" + fallback.sum()
                    + " baseCacheMisses=" + (noBlock.sum() + invalidPoint.sum() + peekClosed.sum())
                    + " baseNoBlock=" + noBlock.sum() + " baseInvalidPoint=" + invalidPoint.sum()
                    + " basePeekClosed=" + peekClosed.sum() + " baseFractional=" + fractional.sum()
                    + " baseNegativeZero=" + negativeZero.sum() + " assembleRawB=" + rawBase.sum()
                    + " assemblePointHits=" + pointHits.sum() + " peekCalls=" + peekMetrics.calls.sum()
                    + " peekWaitNs=" + peekMetrics.waitNs.sum() + " peekHeldNs=" + peekMetrics.heldNs.sum()
                    + " overlap=assembleBase_subset_assemble;assemble_and_inlineTiles_subset_request_or_await;"
                    + "tile_tasks_shared_and_parallel;durations_wall_not_CPU;scope=thread_local_pipeline");
        }
    }
    /** Diagnostic scope only; callers must close on the opening thread. Null when gated off. */
    public SamplingTiming beginSamplingTiming(String task) {
        if (!WorldGenProfiler.stutterEnabled()) return null;
        SamplingTiming timing = new SamplingTiming(task);
        samplingTiming.set(timing);
        return timing;
    }
    public SamplingTiming currentSamplingTiming() { return samplingTiming.get(); }
    public String diagnosticLabel() {
        return "runtime=" + diagnosticId + " seed=" + context.definition().seed()
                + " context=" + Integer.toHexString(System.identityHashCode(context));
    }
    private final Object gate = new Object();
    /**
     * R005 异构并行第一步：提交 tile 前预填 B block（默认开）。
     * {@code -Dgeogenesis.prefetchB=false} 关闭，用于 A/B；关闭时逐位仍与旧版相同。
     */
    private static final boolean PREFETCH_B =
            !"false".equals(System.getProperty("geogenesis.prefetchB"));
    private final ProcessContext context;
    private final Budget budget;
    private final Observer observer;
    private final BInputBlockCache inputCache;
    private final boolean reuseBase;
    private final ThreadPoolExecutor executor;
    private final LinkedHashMap<TileGeometry.Owner, ParticleTile> completed =
            new LinkedHashMap<>(16, .75f, true);
    private record Point(double x, double z) {}
    private final LinkedHashMap<Point, Sample> points = new LinkedHashMap<>(16, .75f, true);
    private final Map<TileGeometry.Owner, Flight> flights = new HashMap<>();
    private boolean closed;
    private final Set<Subscription> subscriptions = new HashSet<>();
    private final AtomicLong builds = new AtomicLong(), successes = new AtomicLong(),
            failures = new AtomicLong(), cancellations = new AtomicLong(),
            /** 线程池满而内联执行的次数（>0 说明发生过 backpressure；不是错误，但要看分布）。 */
            inlineFallbacks = new AtomicLong();
    private final class Flight {
        final long timingId = WorldGenProfiler.stutterEnabled() ? DIAG_IDS.incrementAndGet() : 0;
        final long submittedNs = timingId == 0 ? 0 : System.nanoTime();
        final SamplingTiming timing = samplingTiming.get();
        final String source = timingId == 0 ? "diagnostics=off"
                : com.geogenesis.diagnostics.FrontendAttribution.capture();
        final Set<String> requestingSources = new java.util.concurrent.ConcurrentSkipListSet<>();
        String requestKind = "demand";
        final TileGeometry.Owner owner;
        final CompletableFuture<ParticleTile> result = new CompletableFuture<>();
        final Set<Subscription> holders = new HashSet<>();
        volatile boolean cancelled;
        boolean settled; // Publication committed under gate, independent of callback completion.
        FutureTask<Void> task;
        long enqueuedNs;
        Flight(TileGeometry.Owner owner) {
            this.owner = owner;
            if (timingId != 0) requestingSources.add(com.geogenesis.diagnostics.FrontendAttribution.currentSource());
        }
    }
    public final class Subscription implements AutoCloseable {
        private final CompletableFuture<Sample> result = new CompletableFuture<>();
        private final List<Flight> held = new ArrayList<>();
        private boolean released;
        // A dependent view may be cancelled without affecting this or other subscribers.
        public CompletionStage<Sample> future() { return result.minimalCompletionStage(); }
        public Sample await() throws InterruptedException, ExecutionException { return result.get(); }
        public void cancel() {
            List<Runnable> after = new ArrayList<>();
            synchronized (gate) {
                if (released) return;
                release(this, after);
                after.add(() -> result.cancel(false));
            }
            after.forEach(Runnable::run);
        }
        @Override public void close() { cancel(); }
    }
    public ProcessRuntime(ProcessContext context, Budget budget) {
        this(context, budget, new Observer() {});
    }
    /** Production B input cache capacity: 8192 blocks (~66.8 MiB) per runtime. */
    static final int PRODUCTION_INPUT_BLOCKS = 8192;
    ProcessRuntime(ProcessContext context, Budget budget, Observer observer) {
        this(context, budget, observer, PRODUCTION_INPUT_BLOCKS);
    }
    // Execution-only budget; zero injection preserves an independent direct-input test arm.
    ProcessRuntime(ProcessContext context, Budget budget, Observer observer, int inputBlocks) {
        this(context, budget, observer, inputBlocks, true);
    }
    // Diagnostic arm only: disable assemble reuse without changing tile input caching or identity.
    ProcessRuntime(ProcessContext context, Budget budget, Observer observer, int inputBlocks, boolean reuseBase) {
        this.reuseBase = reuseBase;
        this.context = Objects.requireNonNull(context);
        this.budget = Objects.requireNonNull(budget);
        this.observer = Objects.requireNonNull(observer);
        inputCache = inputBlocks == 0 || context.definition().mode() == ProcessContext.Mode.OFF
                ? null : new BInputBlockCache(inputBlocks);
        executor = new ThreadPoolExecutor(budget.workers(), budget.workers(), 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(budget.queuedTiles()), r -> {
                    Thread t = new Thread(r, "B-P-tile");
                    t.setDaemon(true);
                    // 加载是后台工作：低于普通优先级，前台程序/渲染线程可随时抢占。
                    t.setPriority(Thread.NORM_PRIORITY - 2);
                    return t;
                },
                // ★ 2026-11-06：原来是 AbortPolicy —— 队列一满就抛 RejectedExecutionException，
                //   调用方（CellGenerator.processErosionDeltaE / erodedHeight）兜底成
                //   「本格不施加增量」⇒ 那些格子静默按未侵蚀算，邻居却侵蚀过 ⇒ 台阶/接缝，
                //   且发生与否取决于当时负载 ⇒ 同种子同坐标结果不确定。
                //   实机一次会话实测 269,508 次拒绝（pool=4/queue=64）。
                //   正解：拒绝即【内联执行】——绝不丢工作。线程池满说明该让调用方
                //   自己承担这段计算（标准的 backpressure），产出与串行一致。
                //   ParticleTile.build 不再回调 exactP（已核对）⇒ 内联不会递归。
                new ThreadPoolExecutor.AbortPolicy());
        if (WorldGenProfiler.stutterEnabled()) WorldGenProfiler.stutterLog("FRONTEND", "runtime-start-" + diagnosticId,
                "event=runtimeCreated " + diagnosticLabel() + " monoNs=" + System.nanoTime());
    }
    BInputBlockCache.Stats inputCacheStats() { return inputCache == null ? null : inputCache.stats(); }

    /**
     * 诊断只读：已完成 tile 的 owner 快照（不触发构建、不改产出）。
     * 用于 R006 S0 量化"水文一次 region 冷启动到底拉起了多少 tile、范围多大"。
     */
    public java.util.List<TileGeometry.Owner> diagnosticCompletedOwners() {
        synchronized (gate) {
            return new java.util.ArrayList<>(completed.keySet());
        }
    }
    public ProcessContext context() { return context; }
    public Sample exactP(double x, double z) throws InterruptedException, ExecutionException {
        Subscription subscription = requestExact(x, z);
        try { return subscription.await(); }
        finally { subscription.close(); }
    }

    /**
     * S2.5a：返回该点所在 48wu owner 的共享 SurfaceTile（仅
     * {@code -Dgeogenesis.surfaceTile=true} 时非 null）。不改变地形产出。
     *
     * <p>直接取 {@link #exactP} 返回值随附的 main owner surface：与本次精确 P
     * 同一次组装结果，不依赖 completed LRU 是否已淘汰/被并发换出。</p>
     */
    public SurfaceTile surfaceAt(double x, double z)
            throws InterruptedException, ExecutionException {
        return exactP(x, z).surface();
    }

    /** 只读已完成的 48wu owner 共享状态；未构建/未启用返回 null，绝不触发 tile 生成。 */
    public SurfaceTile surfaceTileIfCached(double x, double z) {
        int ax = Math.floorDiv((int) Math.floor(x), 48) * 48;
        int az = Math.floorDiv((int) Math.floor(z), 48) * 48;
        ParticleTile tile;
        synchronized (gate) { tile = completed.get(new TileGeometry.Owner(ax, az)); }
        return tile == null ? null : tile.surface();
    }
    public Subscription requestExact(double x, double z) {
        TileGeometry.Footprint footprint = TileGeometry.footprint(x, z);
        Subscription s = new Subscription();
        SamplingTiming timing = samplingTiming.get();
        Map<TileGeometry.Owner, CompletableFuture<ParticleTile>> deps = new LinkedHashMap<>();
        List<Flight> dispatch = new ArrayList<>();
        boolean rejected;
        synchronized (gate) {
            rejected = closed;
            if (!rejected) {
                subscriptions.add(s);
                if (context.definition().mode() != ProcessContext.Mode.OFF) {
                    for (var owner : footprint.required()) deps.put(owner, acquire(owner, s, dispatch));
                }
            }
        }
        if (rejected) {
            s.result.completeExceptionally(new CancellationException("closed context"));
            return s;
        }
        // Both already-ready dependencies and inline backpressure may run callbacks synchronously.
        // Register and dispatch only after leaving gate.
        CompletableFuture.allOf(deps.values().toArray(CompletableFuture[]::new)).whenComplete((v, ex) -> {
            Sample sample = null;
            Throwable failure = ex;
            synchronized (gate) { if (s.released) return; }
            if (failure == null) {
                try {
                    Map<TileGeometry.Owner, ParticleTile> tiles = new HashMap<>();
                    deps.forEach((key, future) -> tiles.put(key, future.join()));
                    observer.beforeAssemble();
                    sample = timedAssemble(x, z, footprint, tiles, timing);
                } catch (Throwable problem) { failure = problem; }
            }
            finish(s, sample, failure);
        });
        dispatch.forEach(this::dispatch);
        return s;
    }
    /**
     * Equivalent to the retired CellGenerator tile prewarm. Does not wait for hint-only
     * builds: when the executor queue is full the tile is skipped and built later on demand.
     * A concurrent demand holder can adopt a registered hint before dispatch; that tile
     * then receives the same lossless inline backpressure as any other demand.
     *
     * <p>Tiles are pure functions of the frozen context, so submitting them early changes only
     * timing, never output. That is why this does not enter {@link ProcessContext#identity()}.</p>
     *
     * @return number of tiles actually submitted
     */
    public int prewarmTiles(double x0, double z0, double x1, double z1) {
        if (context.definition().mode() == ProcessContext.Mode.OFF) return 0;
        // 只提交／预填该矩形内采样真正会请求的 owner：主格 [a,a+48) 覆盖点，且距边界 10wu
        // 内时 footprint 追加相邻 owner 做混合。旧实现按渲染 halo [a-40,a+87] 取交集，
        // 会多预热点从不被 footprint 引用的边角 owner（352wu 窗从 81 涨到 100 个 tile）。
        double minX = Math.min(x0, x1), maxX = Math.max(x0, x1);
        double minZ = Math.min(z0, z1), maxZ = Math.max(z0, z1);
        List<Integer> xs = ownersForAxis(minX, maxX);
        List<Integer> zs = ownersForAxis(minZ, maxZ);
        List<TileGeometry.Owner> owners = new ArrayList<>(xs.size() * zs.size());
        for (int ax : xs) for (int az : zs) owners.add(new TileGeometry.Owner(ax, az));
        // 已落定/在途 tile 的输入必然已有人负责；只对本批真正可能新建的 owner 预填。
        List<TileGeometry.Owner> pending = new ArrayList<>();
        synchronized (gate) {
            if (!closed) {
                for (TileGeometry.Owner owner : owners) {
                    if (!completed.containsKey(owner) && !flights.containsKey(owner)) pending.add(owner);
                }
            }
        }
        if (pending.isEmpty()) return 0;
        prefetchInput(pending);
        int submitted = 0;
        for (TileGeometry.Owner owner : owners) {
            if (prewarmOwner(owner)) submitted++;
        }
        return submitted;
    }

    /**
     * 会命中请求矩形的 owner 坐标（单轴，返回有序集合）。
     *
     * <p>与 {@link TileGeometry#footprint} 完全同源：主 owner = floorDiv(floor(x),48)*48；
     * 当 x 落在 owner 边界 10wu 混合带内时还会引用 ax±48。因此这里只加入确有 x∈[minX,maxX]
     * 会触发它们的 owner —— 不多算、不少算（少算会让采样回退到同步建 tile，仍正确但慢）。</p>
     */
    private static List<Integer> ownersForAxis(double min, double max) {
        int first = Math.floorDiv((int) Math.floor(min), 48) * 48;
        int last = Math.floorDiv((int) Math.floor(max), 48) * 48;
        TreeSet<Integer> out = new TreeSet<>();
        for (int a = first; a <= last; a += 48) {
            out.add(a);
            // footprint: ax+48-x <= 10 → 需要 a+48 侧邻。
            if (max >= a + 38.0 && min < a + 48.0) out.add(a + 48);
            // footprint: x-ax < 10 → 需要 a-48 侧邻。
            if (min < a + 10.0 && max >= a) out.add(a - 48);
        }
        return new ArrayList<>(out);
    }

    /**
     * 提交 tile 前预填 B 输入 block（R005 异构并行第一步）。
     *
     * <p>相邻 tile 的 146² 区域高度重叠，若等 worker 各自 {@code copy} 时才填，
     * 会在 block 锁上互相等待（JFR：B-P-tile 671 次 tryLockNanos）。先按 block 并行填好，
     * worker 的 copy 全部命中第一遍。只改填充时机，不改采样公式 ⇒ 产出逐位不变。</p>
     */
    private void prefetchInput(List<TileGeometry.Owner> owners) {
        if (!PREFETCH_B || inputCache == null || owners.isEmpty()) return;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (TileGeometry.Owner o : owners) {
            minX = Math.min(minX, o.inputX());
            minZ = Math.min(minZ, o.inputZ());
            maxX = Math.max(maxX, o.inputX() + 146);
            maxZ = Math.max(maxZ, o.inputZ() + 146);
        }
        long t0 = System.nanoTime();
        inputCache.prefetch(minX, minZ, maxX - minX, maxZ - minZ,
                (x, z) -> context.baseInputE(x, z, null, null), () -> false, executor);
        if (WorldGenProfiler.stutterEnabled()) {
            WorldGenProfiler.stutterLog("D", "prefetch-input",
                    "window=" + (maxX - minX) + "x" + (maxZ - minZ)
                            + " tiles=" + owners.size()
                            + " ms=" + (System.nanoTime() - t0) / 1e6);
        }
    }
    /** Submit one tile unless already cached/in flight, or too little queue is left for demand. */
    private boolean prewarmOwner(TileGeometry.Owner owner) {
        Flight f;
        synchronized (gate) {
            if (closed || completed.containsKey(owner) || flights.containsKey(owner)) return false;
            // Keep room for demand: a full queue would make acquire() hit AbortPolicy.
            // Prewarm is a hint, so it yields to real requests instead of crowding them out.
            int reserve = Math.max(1, budget.queuedTiles() / 2);
            if (executor.getQueue().remainingCapacity() <= reserve) return false;
            f = new Flight(owner);
            f.requestKind = "prewarm";
            flights.put(owner, f);
            f.task = new FutureTask<>(() -> { run(f); return null; });
        }
        return dispatch(f);
    }
    /** Gate-only registration; neither task execution nor callback installation belongs here. */
    private CompletableFuture<ParticleTile> acquire(TileGeometry.Owner owner, Subscription s,
                                                    List<Flight> dispatch) {
        ParticleTile cached = completed.get(owner);
        if (cached != null) return CompletableFuture.completedFuture(cached);
        Flight f = flights.get(owner);
        if (f == null) {
            f = new Flight(owner);
            flights.put(owner, f);
            Flight created = f;
            f.task = new FutureTask<>(() -> { run(created); return null; });
            f.holders.add(s); s.held.add(f);
            dispatch.add(f);
        } else {
            if (f.timingId != 0) f.requestingSources.add(com.geogenesis.diagnostics.FrontendAttribution.currentSource());
            f.holders.add(s); s.held.add(f);
        }
        return f.result;
    }
    /** Execute only outside gate: rejection is backpressure, never silent demand loss. */
    private boolean dispatch(Flight f) {
        synchronized (gate) { if (f.settled || f.cancelled) return false; }
        try {
            f.enqueuedNs = f.timingId == 0 ? 0 : System.nanoTime();
            executor.execute(f.task);
            return true;
        } catch (RejectedExecutionException ex) {
            List<Runnable> after = new ArrayList<>();
            boolean inline;
            synchronized (gate) {
                inline = !closed && !executor.isShutdown() && !f.cancelled && !f.settled
                        && (!f.holders.isEmpty() || !"prewarm".equals(f.requestKind));
                if (!inline && !f.settled) abort(f, "dispatch rejected", after);
            }
            after.forEach(Runnable::run);
            if (inline) {
                inlineFallbacks.incrementAndGet();
                f.task.run();
            }
            return inline;
        }
    }
    private void run(Flight f) {
        long start = f.timingId == 0 ? 0 : System.nanoTime();
        long buildEnd = 0, publishStart = 0, publishAcquired = 0, publishEnd = 0;
        long completeStart = 0, completeEnd = 0;
        ParticleTile tile = null;
        boolean published = false;
        try {
            builds.incrementAndGet();
            observer.beforeBuild(f.owner);
            ParticleTile.check(() -> f.cancelled);
            tile = ParticleTile.build(context, f.owner, () -> f.cancelled,
                    WorldGenProfiler.stutterEnabled() ? diagnosticLabel() + " flight=" + f.timingId : null,
                    inputCache);
            buildEnd = f.timingId == 0 ? 0 : System.nanoTime();
            observer.beforePublish(f.owner);
            publishStart = f.timingId == 0 ? 0 : System.nanoTime();
            synchronized (gate) {
                publishAcquired = f.timingId == 0 ? 0 : System.nanoTime();
                ParticleTile.check(() -> closed || f.cancelled || flights.get(f.owner) != f);
                completed.put(f.owner, tile);
                while (completed.size() > budget.completedTiles()) {
                    completed.remove(completed.keySet().iterator().next());
                }
                successes.incrementAndGet();
                // Commit before callbacks; release must not cancel a published flight.
                f.settled = true;
                flights.remove(f.owner, f);
                published = true;
                publishEnd = f.timingId == 0 ? 0 : System.nanoTime();
            }
            completeStart = f.timingId == 0 ? 0 : System.nanoTime();
            f.result.complete(tile);
            completeEnd = f.timingId == 0 ? 0 : System.nanoTime();
        } catch (Throwable ex) {
            synchronized (gate) {
                if (ex instanceof CancellationException || f.cancelled || closed) cancellations.incrementAndGet();
                else failures.incrementAndGet();
                f.settled = true;
                flights.remove(f.owner, f);
            }
            f.result.completeExceptionally(ex);
        } finally {
            if (f.timingId != 0) WorldGenProfiler.stutterLog("SAMPLING", "tile-" + diagnosticId + "-" + f.timingId,
                    diagnosticLabel() + " flight=" + f.timingId + " owner=" + f.owner
                    + " firstSubmitter={" + f.source + "} attribution=first_submitter_not_exclusive"
                    + " requestKind=" + f.requestKind + " requestingSources=" + f.requestingSources
                    + " submitterWindow=" + (f.timing == null ? 0 : f.timing.id)
                    + " task=" + (f.timing == null ? "external" : f.timing.task)
                    + " submittedNs=" + f.submittedNs + " startNs=" + start + " endNs=" + System.nanoTime()
                    + " dispatchDelayNs=" + (start - f.submittedNs)
                    + " queueDispatchNs=" + (start - f.enqueuedNs)
                    + " inputNs=" + (tile == null ? -1 : tile.inputNs)
                    + " kernelNs=" + (tile == null ? -1 : tile.kernelNs)
                    + " buildNs=" + (tile == null ? -1 : tile.buildNs)
                    + " buildOtherNs=" + (tile == null ? -1 : tile.buildNs - tile.inputNs - tile.kernelNs)
                    + " buildToPublishAttemptNs=" + (publishStart == 0 ? -1 : publishStart - buildEnd)
                    + " publishGateWaitNs=" + (publishAcquired == 0 ? -1 : publishAcquired - publishStart)
                    + " completeCallbacksNs=" + (completeEnd == 0 ? -1 : completeEnd - completeStart)
                    + " publishGateHeldNs=" + (published ? publishEnd - publishAcquired : -1)
                    + " published=" + published
                    + " overlap=build_contains_input_and_kernel;queueDispatch=execute_to_run_includes_scheduling_or_inline;"
                    + "callbacks_outside_publishGate;shared_tile_not_exclusive_to_submitter;wall_not_CPU");
        }
    }
    private void release(Subscription s, List<Runnable> after) {
        if (s.released) return;
        s.released = true;
        subscriptions.remove(s);
        for (Flight f : s.held) {
            f.holders.remove(s);
            if (f.holders.isEmpty() && !f.settled) abort(f, "no subscribers", after);
        }
        s.held.clear();
    }
    /** Gate-only state transition; interruption and all callbacks are deferred. */
    private void abort(Flight f, String reason, List<Runnable> after) {
        f.cancelled = true;
        f.settled = true;
        flights.remove(f.owner, f);
        after.add(() -> {
            if (f.task != null) { f.task.cancel(true); executor.remove(f.task); }
            f.result.completeExceptionally(new CancellationException(reason));
        });
    }
    private void finish(Subscription s, Sample sample, Throwable failure) {
        List<Runnable> after = new ArrayList<>();
        synchronized (gate) {
            if (s.released) return;
            if (closed) failure = new CancellationException("closed context");
            if (failure == null) remember(sample);
            release(s, after);
        }
        after.forEach(Runnable::run);
        if (failure == null) s.result.complete(sample);
        else s.result.completeExceptionally(failure);
    }
    public Peek peek(double x, double z) {
        var footprint = TileGeometry.footprint(x, z);
        synchronized (gate) {
            if (closed) return new Unavailable(Missing.CLOSED);
            Map<TileGeometry.Owner, ParticleTile> tiles = new HashMap<>();
            if (context.definition().mode() != ProcessContext.Mode.OFF) {
                for (var owner : footprint.required()) {
                    var tile = completed.get(owner);
                    if (tile == null) return new Unavailable(Missing.NOT_READY);
                    tiles.put(owner, tile);
                }
            }
            // Strict zero-computation peek: even B is not sampled here. Exact requests
            // publish a bounded immutable point result; all blend tiles must still be present.
            Sample point = points.get(new Point(x, z));
            return point == null ? new Unavailable(Missing.NOT_READY) : new Ready(point);
        }
    }

    /**
     * 批量采样的无 Future 快路径：footprint 的 tile 全部已完成时直接组装，否则返回 null。
     *
     * <p>与 {@link #requestExact} 使用同一 {@code assembleBase + blend + context.assemble}
     * 公式 ⇒ 产出逐位相同；区别只是不建 Subscription/CompletableFuture、不发布点缓存。
     * 供水文窗口（353² 点）在 tile 预热完成后批量读 P，避免每点一套 future 机制。</p>
     */
    public Sample exactPIfReady(double x, double z) {
        if (context.definition().mode() == ProcessContext.Mode.OFF) {
            synchronized (gate) { if (closed) return null; }
            var base = assembleBase(x, z, null);
            return new Sample(context.identity(), base, base.eB(), base.yB(), null);
        }
        TileGeometry.Footprint f = TileGeometry.footprint(x, z);
        ParticleTile main, sideX = null, sideZ = null, corner = null;
        synchronized (gate) {
            if (closed) return null;
            main = completed.get(f.main());
            if (main == null) return null;
            if (f.fx() > 0) {
                sideX = completed.get(f.sideX());
                if (sideX == null) return null;
            }
            if (f.fz() > 0) {
                sideZ = completed.get(f.sideZ());
                if (sideZ == null) return null;
            }
            if (f.fx() > 0 && f.fz() > 0) {
                corner = completed.get(f.corner());
                if (corner == null) return null;
            }
        }
        var b = assembleBase(x, z, null);
        double d00 = main.at(x, z), delta = d00;
        if (f.fx() > 0 || f.fz() > 0) {
            double d10 = f.fx() > 0 ? sideX.at(x, z) : d00;
            double d01 = f.fz() > 0 ? sideZ.at(x, z) : d00;
            double d11 = f.fx() > 0 && f.fz() > 0 ? corner.at(x, z)
                    : f.fx() > 0 ? d10 : d01;
            delta = d00 * (1 - f.fx()) * (1 - f.fz()) + d10 * f.fx() * (1 - f.fz())
                    + d01 * (1 - f.fx()) * f.fz() + d11 * f.fx() * f.fz();
        }
        double eP = context.assemble(b.eB(), delta);
        if (!Double.isFinite(eP)) throw new IllegalStateException("invalid P point");
        // 关闭后不再返回旧 runtime 的值；让调用方回退 requestExact（其会抛取消异常）。
        synchronized (gate) { if (closed) return null; }
        return new Sample(context.identity(), b, eP, context.height(eP), main.surface());
    }
    private Sample remember(Sample sample) {
        // points 只保存数值快照；不把 SurfaceTile 引用绑进有界点缓存，避免长期运行
        // 时已淘汰 tile 的共享状态被 64K 点缓存继续持有。
        Sample cached = sample.surface() == null ? sample
                : new Sample(sample.identity(), sample.base(), sample.eP(), sample.yP());
        points.put(new Point(sample.base().x(), sample.base().z()), cached);
        while (points.size() > (long) budget.completedTiles() * 64) {
            points.remove(points.keySet().iterator().next());
        }
        return sample;
    }
    private ProcessContext.BaseSample assembleBase(double x, double z, SamplingTiming timing) {
        if (reuseBase && inputCache != null) {
            // footprint already validated finite/range. Preserve raw coordinate identity at -0.0.
            boolean signedZero = Double.doubleToRawLongBits(x) == Long.MIN_VALUE
                    || Double.doubleToRawLongBits(z) == Long.MIN_VALUE;
            if (!signedZero && x == (int) x && z == (int) z) {
                long bits = inputCache.peekBits((int) x, (int) z, timing == null ? null : timing.peekMetrics);
                if (Double.isFinite(Double.longBitsToDouble(bits))) {
                    if (timing != null) timing.baseHits.increment();
                    return context.baseSample(x, z, Double.longBitsToDouble(bits));
                }
                if (timing != null) {
                    if (bits == BInputBlockCache.NO_BLOCK) timing.noBlock.increment();
                    else if (bits == BInputBlockCache.INVALID_POINT) timing.invalidPoint.increment();
                    else timing.peekClosed.increment();
                }
            } else if (timing != null) {
                if (signedZero) timing.negativeZero.increment(); else timing.fractional.increment();
            }
        }
        if (timing == null) return context.sampleBase(x, z);
        timing.fallback.increment();
        // Explicit per-call scope attributes the actual sampler outcome, never global subtraction.
        var diag = context.baseCacheDiagnostics();
        if (diag == null) return context.sampleBase(x, z);
        var input = diag.input();
        var sample = context.sampleBase(x, z, input);
        var counts = diag.inputCounts(input);
        timing.rawBase.add(counts.rawComputations()); timing.pointHits.add(counts.pointHits());
        return sample;
    }
    private Sample timedAssemble(double x, double z, TileGeometry.Footprint f,
                                 Map<TileGeometry.Owner, ParticleTile> tiles, SamplingTiming timing) {
        long start = timing == null ? 0 : System.nanoTime();
        try {
        var b = assembleBase(x, z, timing);
        if (timing != null) timing.baseNs.add(System.nanoTime() - start);
        if (context.definition().mode() == ProcessContext.Mode.OFF) {
            return new Sample(context.identity(), b, b.eB(), b.yB(), null);
        }
        double d00 = tiles.get(f.main()).at(x, z), delta = d00;
        if (f.fx() > 0 || f.fz() > 0) {
            double d10 = f.fx() > 0 ? tiles.get(f.sideX()).at(x, z) : d00;
            double d01 = f.fz() > 0 ? tiles.get(f.sideZ()).at(x, z) : d00;
            double d11 = f.fx() > 0 && f.fz() > 0 ? tiles.get(f.corner()).at(x, z)
                    : f.fx() > 0 ? d10 : d01;
            delta = d00 * (1 - f.fx()) * (1 - f.fz()) + d10 * f.fx() * (1 - f.fz())
                    + d01 * (1 - f.fx()) * f.fz() + d11 * f.fx() * f.fz();
        }
        double eP = context.assemble(b.eB(), delta);
        if (!Double.isFinite(eP)) throw new IllegalStateException("invalid P point");
        return new Sample(context.identity(), b, eP, context.height(eP),
                tiles.get(f.main()).surface());
        } finally {
            if (timing != null) {
                timing.assembles.increment(); timing.assembleNs.add(System.nanoTime() - start);
            }
        }
    }
    public Metrics metrics() {
        synchronized (gate) {
            return new Metrics(builds.get(), successes.get(), failures.get(), cancellations.get(),
                    completed.size(), flights.size(), executor.getQueue().size(), executor.getActiveCount(),
                    inlineFallbacks.get());
        }
    }
    @Override public void close() {
        List<Runnable> after = new ArrayList<>();
        synchronized (gate) {
            if (closed) return;
            closed = true;
            for (Subscription s : List.copyOf(subscriptions)) {
                release(s, after);
                after.add(() -> s.result.cancel(false));
            }
            for (Flight f : List.copyOf(flights.values())) abort(f, "closed context", after);
            completed.clear(); points.clear();
        }
        if (inputCache != null) inputCache.close();
        executor.shutdownNow();
        after.forEach(Runnable::run);
    }
}
