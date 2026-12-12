package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.erosion.ErosionEngine;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Task-owned buffers become private immutable storage only after validation. */
final class ParticleTile {
    private final TileGeometry.Owner owner;
    private final float[] delta;
    /** W0 diagnostic ledger; null in production. Never read by terrain math. */
    private final ErosionLedger ledger;
    /** S2.4a diagnostic per-cell gross erosion supply; null unless explicitly collected. */
    private final float[] supply;
    /** S2.4b diagnostic per-cell discharge (convergence field); null unless explicitly collected. */
    private final float[] discharge;
    /** P3 水层（128² 提取区，e 单位，0=无水）；null 表示未启用。 */
    private final float[] water;
    // Filled only under the existing stutter gate; task-owned, never used by terrain math.
    long inputNs, kernelNs, buildNs;
    private static long now(boolean timed) { return timed ? System.nanoTime() : 0; }
    private ParticleTile(TileGeometry.Owner owner, float[] delta, ErosionLedger ledger,
                         float[] supply, float[] discharge, float[] water) {
        this.owner = owner;
        this.delta = delta;
        this.ledger = ledger;
        this.supply = supply;
        this.discharge = discharge;
        this.water = water;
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
        return build(ctx, owner, cancelled, attribution, cache, null,
                ProcessContext.TERMINAL_DEPOSIT_DEFAULT, ProcessContext.REGOLITH_EROSION_DEFAULT);
    }

    /** W0：带诊断账本的构建入口；账本只旁路累加，不参与产出。 */
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution, BInputBlockCache cache, ErosionLedger ledger) {
        return build(ctx, owner, cancelled, attribution, cache, ledger,
                ProcessContext.TERMINAL_DEPOSIT_DEFAULT, ProcessContext.REGOLITH_EROSION_DEFAULT);
    }

    /** W0.5：显式指定终止余沙结算策略（诊断 A/B 用）。 */
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution, BInputBlockCache cache, ErosionLedger ledger,
                              boolean terminalDeposit) {
        return build(ctx, owner, cancelled, attribution, cache, ledger, terminalDeposit,
                ProcessContext.REGOLITH_EROSION_DEFAULT);
    }

    /** S2.2：显式指定 regolith 侵蚀策略（诊断 A/B 用）。 */
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution, BInputBlockCache cache, ErosionLedger ledger,
                              boolean terminalDeposit, boolean regolithErosion) {
        return build(ctx, owner, cancelled, attribution, cache, ledger, terminalDeposit,
                regolithErosion, false);
    }

    /** S2.4a：额外收集逐格毛侵蚀 supply（诊断用，不改高度）。 */
    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner, BooleanSupplier cancelled,
                              String attribution, BInputBlockCache cache, ErosionLedger ledger,
                              boolean terminalDeposit, boolean regolithErosion, boolean collectSupply) {
        return build(ctx, owner, cancelled, attribution, cache, ledger,
                terminalDeposit, regolithErosion, collectSupply, false);
    }

    static ParticleTile build(ProcessContext ctx, TileGeometry.Owner owner,
                              BooleanSupplier cancelled, String attribution,
                              BInputBlockCache cache, ErosionLedger ledger,
                              boolean terminalDeposit, boolean regolithErosion,
                              boolean collectSupply, boolean collectDischarge) {
        return buildInternal(ctx, owner, cancelled, attribution, cache, ledger,
                terminalDeposit, false, false, ProcessContext.flatCoverageDefault(), false,
                regolithErosion, collectSupply, collectDischarge);
    }

    /** SH 对照：终止余沙单格写回；仅诊断。 */
    static ParticleTile buildShTerminal(ProcessContext ctx, TileGeometry.Owner owner,
                                        BooleanSupplier cancelled, ErosionLedger ledger) {
        return buildInternal(ctx, owner, cancelled, "sh=terminal", null, ledger,
                true, true, false, false, false, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true);
    }

    /**
     * SH 生产升级臂：footprint 终止落回（避免单格尖峰/棋盘）+ erf(0.4*discharge) 汇聚门控。
     * 单格 SH 版本保留在 {@link #buildShTerminal} 作为对照。
     */
    static ParticleTile buildShMode(ProcessContext ctx, TileGeometry.Owner owner,
                                    BooleanSupplier cancelled, ErosionLedger ledger) {
        return buildInternal(ctx, owner, cancelled, "sh=mode", null, ledger,
                true, false, false, true, false, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true);
    }

    /** P3：P1 全部机制 + SoilMachine 水层/片流（诊断臂）。 */
    static ParticleTile buildP3(ProcessContext ctx, TileGeometry.Owner owner,
                                BooleanSupplier cancelled, ErosionLedger ledger) {
        return buildInternal(ctx, owner, cancelled, "sh=p3-water", null, ledger,
                true, false, false, true, true, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true);
    }

    private static ParticleTile buildInternal(ProcessContext ctx, TileGeometry.Owner owner,
                                              BooleanSupplier cancelled, String attribution,
                                              BInputBlockCache cache, ErosionLedger ledger,
                                              boolean terminalDeposit, boolean terminalSingleCell,
                                              boolean shGate, boolean flatCoverage,
                                              boolean waterLayer, boolean regolithErosion,
                                              boolean collectSupply, boolean collectDischarge) {
        boolean timed = com.geogenesis.diagnostics.WorldGenProfiler.stutterEnabled();
        long start = now(timed);
        check(cancelled);
        float[] pre = buildInput(ctx, owner, cancelled, attribution, cache);
        long inputEnd = now(timed);
        float[] flat = pre.clone();
        float[] supplyBuf = collectSupply ? new float[146 * 146] : null;
        float[] disBuf = collectDischarge ? new float[146 * 146] : null;
        var d = ctx.definition();
        var kernel = new ErosionEngine(d.xs(), d::particle, 8);
        kernel.setTerminalDeposit(terminalDeposit);
        kernel.setTerminalSingleCell(terminalSingleCell);
        kernel.setShGate(shGate);
        if (ProcessContext.erosionClimateDefault()) {
            kernel.setPrecipitation(climateGrid(ctx, owner, cancelled));
        }
        if (flatCoverage) {
            kernel.setSpawnAllLand(true);
            kernel.setFlatDeposit(true);
            kernel.setFlatSpawnFloor(0, 0.20f);
            kernel.setFlatSpawnFloor(1, 0.30f);
            kernel.setFlatSpawnFloor(2, 0.45f);
            kernel.setFlatSpawnFloor(3, 0.50f);
        }
        if (waterLayer) kernel.setWaterLayer(true);
        if (d.material()) kernel.setHardnessProvider((x, z) -> {
            check(cancelled);
            return ctx.resistance(x, z);
        });
        if (regolithErosion) kernel.setRegolithProvider((x, z, out2) -> {
            check(cancelled);
            ctx.sampleRegolith(x, z, out2);
        });
        check(cancelled);
        long kernelStart = now(timed);
        kernel.runErosionOnFlat(flat, pre, 146, 128, owner.originX(), owner.originZ(),
                ctx.seaE(), d.strength(), disBuf, (float) d.terrain().horizontalScale(),
                ledger, supplyBuf);
        long kernelEnd = now(timed);
        // The historical kernel can return/throw on interruption: never publish that buffer.
        check(cancelled);
        float[] delta = new float[128 * 128];
        float[] supply = supplyBuf == null ? null : new float[128 * 128];
        float[] discharge = disBuf == null ? null : new float[128 * 128];
        float[] waterOut = null;
        float[] waterIn = kernel.waterBuffer();
        if (waterIn != null) {
            waterOut = new float[128 * 128];
            for (int z = 0; z < 128; z++) for (int x = 0; x < 128; x++) {
                waterOut[z * 128 + x] = waterIn[(z + 9) * 146 + x + 9];
            }
        }
        double ledRaw = 0.0, ledApplied = 0.0;
        for (int z = 0; z < 128; z++) for (int x = 0; x < 128; x++) {
            int i = (z + 9) * 146 + x + 9;
            if (!Float.isFinite(flat[i]) || !Float.isFinite(pre[i])) {
                throw new IllegalStateException("nonfinite P tile");
            }
            float dPost = limitedDelta(flat[i], pre[i]);
            delta[z * 128 + x] = dPost;
            if (supply != null) supply[z * 128 + x] = supplyBuf[i];
            if (discharge != null) discharge[z * 128 + x] = disBuf[i];
            if (ledger != null) {
                ledRaw += flat[i] - pre[i];
                ledApplied += dPost;
            }
        }
        if (ledger != null) ledger.limit(ledRaw, ledApplied, 128L * 128L);
        check(cancelled);
        ParticleTile tile = new ParticleTile(owner, delta, ledger, supply, discharge, waterOut);
        tile.inputNs = inputEnd - start;
        tile.kernelNs = kernelEnd - kernelStart;
        tile.buildNs = now(timed) - start;
        return tile;
    }
    /**
     * W1：146² 缓冲的降水网格（9×9 粗采 + 双线性）。只给撒点概率用，
     * 逐格精度足够；不逐液滴跑气候链，避免把 tile 成本放大一个量级。
     */
    private static float[] climateGrid(ProcessContext ctx, TileGeometry.Owner owner,
                                      BooleanSupplier cancelled) {
        final int n = 146, cells = 9, step = n / (cells - 1);
        float[][] coarse = new float[cells][cells];
        for (int j = 0; j < cells; j++) {
            for (int i = 0; i < cells; i++) {
                check(cancelled);
                int x = owner.inputX() + Math.min(n - 1, i * step);
                int z = owner.inputZ() + Math.min(n - 1, j * step);
                coarse[j][i] = ctx.samplePrecip(x, z);
            }
        }
        float[] out = new float[n * n];
        for (int z = 0; z < n; z++) {
            float gz = (float) z / step;
            int j0 = Math.min(cells - 1, (int) gz);
            int j1 = Math.min(cells - 1, j0 + 1);
            float tz = gz - j0;
            for (int x = 0; x < n; x++) {
                float gx = (float) x / step;
                int i0 = Math.min(cells - 1, (int) gx);
                int i1 = Math.min(cells - 1, i0 + 1);
                float tx = gx - i0;
                float a = coarse[j0][i0] + (coarse[j0][i1] - coarse[j0][i0]) * tx;
                float b = coarse[j1][i0] + (coarse[j1][i1] - coarse[j1][i0]) * tx;
                out[z * n + x] = a + (b - a) * tz;
            }
        }
        return out;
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
    /** W0 诊断账本；生产 tile 为 null。 */
    ErosionLedger ledger() { return ledger; }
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

    /** P3 诊断：逐格水层深度（e 单位；未启用时恒 0）。 */
    float waterAt(double x, double z) {
        if (water == null) return 0;
        double lx = x - owner.originX(), lz = z - owner.originZ();
        int ix = (int) Math.floor(lx), iz = (int) Math.floor(lz);
        if (ix < 0 || iz < 0 || ix >= 128 || iz >= 128) return 0;
        float fx = (float) (lx - ix), fz = (float) (lz - iz);
        int i = iz * 128 + ix;
        if (ix >= 127 || iz >= 127) return water[i];
        float top = water[i] + (water[i + 1] - water[i]) * fx;
        float bot = water[i + 128] + (water[i + 129] - water[i + 128]) * fx;
        return top + (bot - top) * fz;
    }

    /** S2.4a 诊断：逐格毛侵蚀供给（未收集时恒 0）。 */
    float supplyAt(double x, double z) {
        if (supply == null) return 0;
        double lx = x - owner.originX(), lz = z - owner.originZ();
        int ix = (int) Math.floor(lx), iz = (int) Math.floor(lz);
        if (ix < 0 || iz < 0 || ix >= 128 || iz >= 128) return 0;
        float fx = (float) (lx - ix), fz = (float) (lz - iz);
        int i = iz * 128 + ix;
        if (ix >= 127 || iz >= 127) return supply[i];
        float top = supply[i] + (supply[i + 1] - supply[i]) * fx;
        float bot = supply[i + 128] + (supply[i + 129] - supply[i + 128]) * fx;
        return top + (bot - top) * fz;
    }

    /** S2.4b 诊断：逐格汇流场（未收集时恒 0）。 */
    float dischargeAt(double x, double z) {
        if (discharge == null) return 0;
        double lx = x - owner.originX(), lz = z - owner.originZ();
        int ix = (int) Math.floor(lx), iz = (int) Math.floor(lz);
        if (ix < 0 || iz < 0 || ix >= 128 || iz >= 128) return 0;
        float fx = (float) (lx - ix), fz = (float) (lz - iz);
        int i = iz * 128 + ix;
        if (ix >= 127 || iz >= 127) return discharge[i];
        float top = discharge[i] + (discharge[i + 1] - discharge[i]) * fx;
        float bot = discharge[i + 128] + (discharge[i + 129] - discharge[i + 128]) * fx;
        return top + (bot - top) * fz;
    }
}
