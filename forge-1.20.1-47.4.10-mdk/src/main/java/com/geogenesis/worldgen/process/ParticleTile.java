package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.erosion.ErosionEngine;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Task-owned buffers become private immutable storage only after validation. */
final class ParticleTile {
    private final TileGeometry.Owner owner;
    private final float[] delta;
    // Filled only under the existing stutter gate; task-owned, never used by terrain math.
    long inputNs, kernelNs, buildNs;
    private static long now(boolean timed) { return timed ? System.nanoTime() : 0; }
    private ParticleTile(TileGeometry.Owner owner, float[] delta) {
        this.owner = owner;
        this.delta = delta;
    }
    static void check(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("P flight cancelled");
        }
    }
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled) {
        return build(ctx, owner, cancelled, "runtime=direct");
    }
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution) {
        return build(ctx, owner, cancelled, attribution, null);
    }
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution, BInputBlockCache cache) {
        boolean timed = com.geogenesis.diagnostics.WorldGenProfiler.stutterEnabled();
        long start = now(timed);
        check(cancelled);
        float[] pre = buildInput(ctx, owner, cancelled, attribution, cache);
        long inputEnd = now(timed);
        float[] flat = pre.clone();
        var d = ctx.definition();
        var kernel = new ErosionEngine(d.xs(), d::particle, 8);
        if (d.material()) kernel.setHardnessProvider((x, z) -> {
            check(cancelled);
            return ctx.resistance(x, z);
        });
        check(cancelled);
        long kernelStart = now(timed);
        kernel.runErosionOnFlat(flat, pre, 146, 128, owner.originX(), owner.originZ(),
                ctx.seaE(), d.strength(), null, (float) d.terrain().horizontalScale());
        long kernelEnd = now(timed);
        // The historical kernel can return/throw on interruption: never publish that buffer.
        check(cancelled);
        float[] delta = new float[128 * 128];
        for (int z = 0; z < 128; z++) for (int x = 0; x < 128; x++) {
            int i = (z + 9) * 146 + x + 9;
            if (!Float.isFinite(flat[i]) || !Float.isFinite(pre[i])) {
                throw new IllegalStateException("nonfinite P tile");
            }
            delta[z * 128 + x] = limitedDelta(flat[i], pre[i]);
        }
        check(cancelled);
        ParticleTile tile = new ParticleTile(owner, delta);
        tile.inputNs = inputEnd - start;
        tile.kernelNs = kernelEnd - kernelStart;
        tile.buildNs = now(timed) - start;
        return tile;
    }
    static float[] buildInput(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled) {
        return buildInput(ctx, owner, cancelled, "runtime=direct");
    }
    private static float[] buildInput(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                                      String attribution) {
        return buildInput(ctx, owner, cancelled, attribution, null);
    }
    static float[] buildInput(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution, BInputBlockCache cache) {
        var diag = ctx.baseCacheDiagnostics();
        var scope = diag == null ? null : diag.input();
        var metrics = new BInputBlockCache.InputMetrics();
        boolean complete = false;
        try {
            float[] input = new float[146 * 146];
            if (cache != null) {
                cache.copy(owner.inputX(), owner.inputZ(), 146, 146,
                        (x, z) -> ctx.baseInputE(x, z, diag, scope),
                        (x, z, e) -> input[(z - owner.inputZ()) * 146 + x - owner.inputX()] = input(e),
                        cancelled, metrics);
            } else for (int z = 0; z < 146; z++) {
                check(cancelled);
                for (int x = 0; x < 146; x++) {
                    metrics.visited++; metrics.samplerCalls++;
                    double e = ctx.baseInputE(owner.inputX() + x, owner.inputZ() + z, diag, scope);
                    if (!Double.isFinite(e)) throw new IllegalStateException("nonfinite B input");
                    input[z * 146 + x] = input(e);
                }
            }
            complete = true;
            return input;
        } finally {
            if (diag != null) com.geogenesis.diagnostics.WorldGenProfiler.stutterBaseCache(
                    attribution + " pid=" + ProcessHandle.current().pid()
                    + " seed=" + ctx.definition().seed()
                    + " context=" + Integer.toHexString(System.identityHashCode(ctx))
                    + " sampler=" + ctx.baseCacheSamplerId()
                    + " origin=" + owner.originX() + "," + owner.originZ()
                    + " complete=" + complete
                    + " logicalInputPoints=" + (146 * 146)
                    + " logicalScope=requested_rectangle_not_completed_points"
                    + " taskInput={" + metrics + "} rawB=" + diag.inputCounts(scope)
                    + " pointCacheScope=underlying_sampler_calls_only"
                    + " blockCacheRuntimeCumulative=" + (cache == null ? "disabled" : cache.stats())
                    + " blockEvaluations=sampler_invocations_not_raw_B_computations " + diag.finish(scope));
        }
    }
    static float input(double eB) { return (float) Math.max(eB, -.05); }
    /**
     * 侵蚀增量的限幅。★ 2026-11-21：硬钳制改 <b>tanh 软饱和</b>（修「钳制平板边沿错层」）。
     *
     * <p><b>旧实现</b>：{@code |v| > 0.22} 一律拍在 ±0.22 的平板上。撞限格与未撞限的
     * 相邻格之间必然形成台阶 —— 实测峡谷壁 1 块跳 62 格（delta +0.02 → −0.2155，
     * −0.2155 即钳制平板），沿平板边沿成族出现（用户在 11_finalE 圈出的绿线残段）。
     * 这与海岸距离场早退分支同属铁律 4 模式："两分支数值不等必有阶跃"。</p>
     *
     * <p><b>新实现</b>：{@code 0.22·tanh(v/0.22)} —— 小值区 tanh(x)≈x（近似恒等，
     * 绝大多数格子产出几乎不变）；大值平滑趋近 ±0.22、永不越过 ⇒ 平板与平板边沿
     * 从构造上消失，增量场处处连续。防失控的限幅本意保留（|delta| &lt; 0.22）。</p>
     */
    static float limitedDelta(float post, float pre) {
        float v = post - pre;
        return 0.22f * (float) Math.tanh(v / 0.22);
    }
    float at(double x, double z) {
        double lx = x - owner.originX(), lz = z - owner.originZ();
        int ix = (int) Math.floor(lx), iz = (int) Math.floor(lz);
        if (ix < 0 || iz < 0 || ix >= 127 || iz >= 127) {
            if (ix >= 0 && iz >= 0 && ix < 128 && iz < 128) return delta[iz * 128 + ix];
            return 0;
        }
        float fx = (float) (lx - ix), fz = (float) (lz - iz);
        int i = iz * 128 + ix;
        float top = delta[i] + (delta[i + 1] - delta[i]) * fx;
        float bot = delta[i + 128] + (delta[i + 129] - delta[i + 128]) * fx;
        return top + (bot - top) * fz;
    }
}
