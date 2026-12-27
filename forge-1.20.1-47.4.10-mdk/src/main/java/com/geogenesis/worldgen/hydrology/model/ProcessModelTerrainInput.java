package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.process.ProcessRuntime;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.TerrainParams;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Block/Y boundary for one frozen B/P runtime. No CellGenerator or global configuration. */
public final class ProcessModelTerrainInput implements ModelTerrainInput, AutoCloseable {
    private final ProcessRuntime runtime;
    private final ProcessContext context;
    private final double hs, sea;
    private final boolean ownsRuntime;
    private final Object gate = new Object();
    private final Set<ProcessRuntime.Subscription> subscriptions = new HashSet<>();
    private boolean closed;

    /** 生产 CellGenerator 的薄适配：借用它唯一的冻结 B/P runtime，不拥有、不关闭。 */
    public static ProcessModelTerrainInput borrow(CellGenerator gen) {
        ProcessRuntime runtime = java.util.Objects.requireNonNull(gen.processRuntime(),
                "CellGenerator.processRuntime() is null; call gen.seed() first");
        return new ProcessModelTerrainInput(runtime);
    }

    /** Borrows runtime; close cancels only this adapter's subscriptions, never other consumers. */
    public ProcessModelTerrainInput(ProcessRuntime runtime) { this(runtime, false); }

    /** Creates an owned runtime; closing this adapter also releases its tile executor/cache. */
    public ProcessModelTerrainInput(ProcessContext context, ProcessRuntime.Budget budget) {
        this(new ProcessRuntime(context, budget), true);
    }

    private ProcessModelTerrainInput(ProcessRuntime runtime, boolean ownsRuntime) {
        this.runtime = Objects.requireNonNull(runtime);
        this.context = runtime.context();
        this.ownsRuntime = ownsRuntime;
        var d = context.definition();
        hs = d.terrain().horizontalScale();
        sea = new HeightCurve(d.terrain(), d.heightProfile()).seaLevelY();
    }

    /** Diagnostics only: bound by pipeline finally, not adapter lifetime or global counters. */
    public ProcessRuntime.SamplingTiming beginSamplingTiming(String task) {
        return runtime.beginSamplingTiming(task);
    }
    public ProcessContext context() { return context; }
    public ProcessRuntime.Metrics metrics() { return runtime.metrics(); }
    @Override public String cacheNamespace() { return context.identity(); }
    @Override public TerrainParams params() { return context.definition().terrain(); }
    @Override public double seaLevel() { return sea; }
    @Override public double mappedSeaLevel() { return sea; }
    private void checkOpen() {
        synchronized (gate) {
            if (closed) throw new CancellationException("closed model terrain input");
        }
    }
    @Override public double baseHeightAtBlock(double bx, double bz) {
        checkOpen();
        double value = context.sampleBase(bx / hs, bz / hs).yB();
        checkOpen();
        return value;
    }
    /** W1：与侵蚀同一份空间降水；block → wu 换算与高度采样一致。 */
    @Override public double precipitationAtBlock(double bx, double bz) {
        checkOpen();
        return context.samplePrecip(bx / hs, bz / hs);
    }
    /** W1-C：降水 + 温度一次采样（水文空间产流用；不逐块跑两遍气候链）。 */
    @Override public double[] climateAtBlock(double bx, double bz) {
        checkOpen();
        double[] c = context.sampleClimate(bx / hs, bz / hs);
        checkOpen();
        return c;
    }

    /** W3b：逐块岩性 id（层号逐格 + 构造块中心缓存，与共享环境同一口径）。 */
    @Override public int rockTypeAtBlock(double bx, double bz) {
        checkOpen();
        int id = context.rockTypeAt(bx / hs, bz / hs);
        checkOpen();
        return id;
    }
    @Override public int rockTypeAtBlockLand(double bx, double bz) {
        checkOpen();
        int id = context.rockTypeAtLand(bx / hs, bz / hs);
        checkOpen();
        return id;
    }
    @Override public double coarseBaseHeightAtBlock(double bx, double bz) {
        return baseHeightAtBlock(bx, bz);
    }
    @Override public double processHeightAtBlock(double bx, double bz) {
        var timing = runtime.currentSamplingTiming();
        if (timing == null) {
            // 批量窗口采样快路径：tile 预热完成后直接组装，不建 Subscription/Future。
            checkOpen();
            var ready = runtime.exactPIfReady(bx / hs, bz / hs);
            if (ready != null) {
                checkOpen();
                return ready.yP();
            }
        }
        long start = timing == null ? 0 : System.nanoTime();
        ProcessRuntime.Subscription subscription;
        synchronized (gate) {
            checkOpen();
            subscription = runtime.requestExact(bx / hs, bz / hs);
            subscriptions.add(subscription);
        }
        long requested = timing == null ? 0 : System.nanoTime();
        long awaited = requested;
        try {
            double value;
            try { value = subscription.await().yP(); }
            finally { if (timing != null) awaited = System.nanoTime(); }
            checkOpen();
            return value;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException("interrupted exact P model query", e);
        } catch (ExecutionException e) {
            throw new CompletionException("exact P model query failed", e.getCause());
        } finally {
            if (timing != null) timing.request(requested - start, awaited - requested);
            synchronized (gate) { subscriptions.remove(subscription); }
            subscription.close();
        }
    }
    /**
     * 湿地丘-洼（{@code WETLAND_POOLS}）：洼深（blocks）。与 {@code BaseWorldSampler.wetlandHollow}
     * 同源同式（同 wu 坐标）；水位/河道几何<b>不</b>吃它（保持基线河网/湖面不变），
     * 只有块级湿地积水坑（ShoreFloodBuilder#buildWetlandPools）与终态地表扣减使用。
     */
    @Override public double wetlandHollowAtBlock(double bx, double bz) {
        return context.wetlandHollow(bx / hs, bz / hs);
    }

    @Override public double pipelineHeightAtBlock(double bx, double bz, double ignoredHs, boolean eroded) {
        return eroded ? processHeightAtBlock(bx, bz) : baseHeightAtBlock(bx, bz);
    }
    @Override public double marginHeightAtBlock(double bx, double bz, double ignoredHs) {
        return processHeightAtBlock(bx, bz);
    }
    /**
     * ★ R2：<b>新 H 版本</b>（B/P → model 新会话）才启用规范塑形。
     *
     * <p>旧版 CellGenerator 适配已归档；当前 model 链只使用本适配的规范塑形。</p>
     */
    @Override public DeterministicSkeleton.Shaping shaping() {
        return DeterministicSkeleton.Shaping.CANONICAL;
    }
    /**
     * ★ R3：<b>新 H 版本</b>才启用整数水柱四邻接连接计划。
     *
     * <p>旧版 CellGenerator 适配已归档；当前 model 链只使用本适配的整数连接计划。</p>
     */
    @Override public boolean integerWaterConnector() {
        return true;
    }
    @Override public long strategyContribution(long hash) { return hash; }
    /**
     * 批量预热：与 {@code ProcessRuntime.prewarmTiles} 同语义 —— 只提前提交 tile，
     * 不阻塞、不改产出（tile 是冻结上下文的纯函数）。生产侧靠它避免"整窗采样时逐点同步建 tile
     * 串行几十秒"，缺了它 R4 实测单 region 150~180s vs 命中态 5~20s。
     *
     * <p>参数是 block 坐标；转换到 wu 只在这里做一次，与其它高度入口同一 HS。</p>
     */
    @Override public void prewarm(double x, double z, double span, double ignoredHs) {
        checkOpen();
        double x0 = x / hs, z0 = z / hs;
        double x1 = (x + span) / hs, z1 = (z + span) / hs;
        runtime.prewarmTiles(x0, z0, x1, z1);
    }
    @Override public int processCacheSize() { return runtime.metrics().completed(); }
    @Override public long processCacheEvictions() { return 0; } // Runtime does not expose this metric.
    @Override public void close() {
        synchronized (gate) {
            if (closed) return;
            closed = true;
            for (var s : subscriptions) s.cancel();
            subscriptions.clear();
        }
        if (ownsRuntime) runtime.close();
    }
}
