package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.climate.WindField;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.erosion.DropTrace;
import com.geogenesis.worldgen.erosion.ErosionEngine;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import com.geogenesis.worldgen.erosion.GrainTracker;
import com.geogenesis.worldgen.surface.CoastalDrivers;
import com.geogenesis.worldgen.surface.SurfaceHalo;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.WeatheringField;
import com.geogenesis.worldgen.surface.WindErosion;
import com.geogenesis.worldgen.terrain.TectonicField;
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
    /** S2.5a 共享状态（48wu owner；仅 -Dgeogenesis.surfaceTile=true 时构建）。 */
    private final SurfaceTile surface;
    /** 生产用的共享环境输入（146² 缓冲）；未启用共享状态时为 null。 */
    private final SurfaceHalo halo;
    /** W1-B 粒度账本（仅 -Dgeogenesis.grainTransport=true）；构建完成后只读。 */
    private final GrainTracker grain;
    // Filled only under the existing stutter gate; task-owned, never used by terrain math.
    long inputNs, kernelNs, buildNs;
    /** K1 只读诊断（默认 0；-Dgeogenesis.erosionDiag=true 时由 ErosionEngine 填充）。 */
    long diagGridNs, diagSpawnNs, diagSmoothNs, diagBrushNs, diagCascadeNs;
    long diagZeroDeltaLoops, diagBrushCells, diagCascadeCalls, diagCascadeSteps;
    long diagBrushLoops;
    final long[] diagBrushNsByScale = new long[3];
    final long[] diagBrushCellsByScale = new long[3];
    private static long now(boolean timed) { return timed ? System.nanoTime() : 0; }
    private ParticleTile(TileGeometry.Owner owner, float[] delta, ErosionLedger ledger,
                         float[] supply, float[] discharge, float[] water,
                         SurfaceTile surface, SurfaceHalo halo, GrainTracker grain) {
        this.owner = owner;
        this.delta = delta;
        this.ledger = ledger;
        this.supply = supply;
        this.discharge = discharge;
        this.water = water;
        this.surface = surface;
        this.halo = halo;
        this.grain = grain;
    }

    SurfaceTile surface() { return surface; }
    /** W1-B 诊断：粒度账本总账（e）；未启用返回 null。 */
    double[] grainTotals() { return grain == null ? null : grain.totals(); }
    /** W1-B 诊断：沿程沉积按液滴步数分箱的粒度配比；未启用返回 null。 */
    double[][] grainDepositByStep() { return grain == null ? null : grain.depositByStep(); }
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
                regolithErosion, collectSupply, collectDischarge, null);
    }

    /**
     * Phase 0：带逐滴只读观测的构建入口（诊断专用，不改产出）。
     * {@code trace} 只经生产侵蚀核回调，调用方必须保证它只累加统计。
     */
    static ParticleTile buildTraced(ProcessContext ctx, TileGeometry.Owner owner,
                                    BooleanSupplier cancelled, ErosionLedger ledger,
                                    DropTrace trace) {
        return buildInternal(ctx, owner, cancelled, "runtime=trace", null, ledger,
                ProcessContext.TERMINAL_DEPOSIT_DEFAULT, false, false,
                ProcessContext.flatCoverageDefault(), false,
                ProcessContext.REGOLITH_EROSION_DEFAULT, false, false, trace);
    }

    /** SH 对照：终止余沙单格写回；仅诊断。 */
    static ParticleTile buildShTerminal(ProcessContext ctx, TileGeometry.Owner owner,
                                        BooleanSupplier cancelled, ErosionLedger ledger) {
        return buildInternal(ctx, owner, cancelled, "sh=terminal", null, ledger,
                true, true, false, false, false, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true, null);
    }

    /**
     * SH 生产升级臂：footprint 终止落回（避免单格尖峰/棋盘）+ erf(0.4*discharge) 汇聚门控。
     * 单格 SH 版本保留在 {@link #buildShTerminal} 作为对照。
     */
    static ParticleTile buildShMode(ProcessContext ctx, TileGeometry.Owner owner,
                                    BooleanSupplier cancelled, ErosionLedger ledger) {
        return buildInternal(ctx, owner, cancelled, "sh=mode", null, ledger,
                true, false, false, true, false, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true, null);
    }

    /** P3：P1 全部机制 + SoilMachine 水层/片流（诊断臂）。 */
    static ParticleTile buildP3(ProcessContext ctx, TileGeometry.Owner owner,
                                BooleanSupplier cancelled, ErosionLedger ledger) {
        return buildInternal(ctx, owner, cancelled, "sh=p3-water", null, ledger,
                true, false, false, true, true, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true, null);
    }

    private static ParticleTile buildInternal(ProcessContext ctx, TileGeometry.Owner owner,
                                              BooleanSupplier cancelled, String attribution,
                                              BInputBlockCache cache, ErosionLedger ledger,
                                              boolean terminalDeposit, boolean terminalSingleCell,
                                              boolean shGate, boolean flatCoverage,
                                              boolean waterLayer, boolean regolithErosion,
                                              boolean collectSupply, boolean collectDischarge,
                                              DropTrace trace) {
        boolean timed = com.geogenesis.diagnostics.WorldGenProfiler.stutterEnabled();
        long start = now(timed);
        check(cancelled);
        float[] pre = buildInput(ctx, owner, cancelled, attribution, cache);
        long inputEnd = now(timed);
        float[] flat = pre.clone();
        float[] supplyBuf = collectSupply ? new float[146 * 146] : null;
        // W1-A：湿岸阻尼需要汇流场（侵蚀核的 dis）；诊断收集也要它。
        // 湿岸是风蚀的一部分（不是独立开关）⇒ 风蚀开启时总收集。
        boolean needDis = collectDischarge || ProcessContext.windErosionDefault();
        float[] disBuf = needDis ? new float[146 * 146] : null;
        var d = ctx.definition();
        boolean shared = ProcessContext.surfaceTileDefault();
        CoastalDrivers.SeaField sea = null;
        if (shared && ProcessContext.coastalProcessDefault()) {
            sea = coastalSeaField(ctx, owner, pre, cancelled);
        }
        var kernel = createKernel(ctx, owner, pre, disBuf, terminalDeposit, terminalSingleCell,
                shGate, flatCoverage, waterLayer, regolithErosion, shared, sea, cancelled);
        // 共享环境输入先于引擎构建：粒度账本要在引擎跑之前拿到每格的来源配比。
        // delta 只在引擎跑完之后才被读（地形取 pre+delta），这里先占好数组引用。
        float[] delta = new float[128 * 128];
        SurfaceInput input = null;
        GrainTracker grain = null;
        if (shared) {
            input = new SurfaceInput(ctx, owner, pre, delta, disBuf, cancelled);
            // W1-B：液滴载荷按粒度记账（只记账，不改高度）。需要 regolith 侵蚀同时启用。
            if (ProcessContext.grainTransportDefault() && regolithErosion) {
                grain = new GrainTracker(SurfaceInput.SIDE * SurfaceInput.SIDE,
                        WeatheringField.freshTable());
                input.seedGrain(grain, cancelled);
                kernel.setGrainTracker(grain);
            }
        }
        check(cancelled);
        long kernelStart = now(timed);
        kernel.runErosionOnFlat(flat, pre, 146, 128, owner.originX(), owner.originZ(),
                ctx.seaE(), d.strength(), disBuf, (float) d.terrain().horizontalScale(),
                ledger, supplyBuf, trace);
        long kernelEnd = now(timed);
        // The historical kernel can return/throw on interruption: never publish that buffer.
        check(cancelled);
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
        // W4c：146² 海岸带湿润网格（post-delta 高度，同一 SeaField）供风蚀 halo 读取。
        if (sea != null) input.setShoreGrid(shoreWetnessGrid(ctx, owner, pre, delta, sea, cancelled));
        SurfaceTile surface = null;
        if (shared) {
            surface = buildSurface(ctx, owner, input, supply, sea, cancelled);
            if (ProcessContext.windErosionDefault()) {
                // 粒子身份 = （世界种子, 世界格, 序号），与 tile 无关；本 tile 只写回自己的 owner。
                // 风蚀同时改材料与高度：净质量变化回灌同一条 delta 场（与水蚀同一管线）。
                double[] netMass = new double[128 * 128];
                WindErosion.apply(surface, WindErosion.Params.defaults(), ctx.definition().seed(),
                        input, cancelled, null, netMass);
                applyWindHeights(ctx, owner, pre, delta, netMass, surface);
            }
        }
        ParticleTile tile = new ParticleTile(owner, delta, ledger, supply, discharge, waterOut,
                surface, input, grain);
        tile.inputNs = inputEnd - start;
        tile.kernelNs = kernelEnd - kernelStart;
        tile.buildNs = now(timed) - start;
        if (ErosionEngine.DIAG) {
            tile.diagGridNs = kernel.diagGridNs;
            tile.diagSpawnNs = kernel.diagSpawnNs;
            tile.diagSmoothNs = kernel.diagSmoothNs;
            tile.diagBrushNs = kernel.diagBrushNs;
            tile.diagCascadeNs = kernel.diagCascadeNs;
            tile.diagZeroDeltaLoops = kernel.diagZeroDeltaLoops;
            tile.diagBrushCells = kernel.diagBrushCells;
            tile.diagCascadeCalls = kernel.diagCascadeCalls;
            tile.diagCascadeSteps = kernel.diagCascadeSteps;
            tile.diagBrushLoops = kernel.diagBrushLoops;
            System.arraycopy(kernel.diagBrushNsByScale, 0, tile.diagBrushNsByScale, 0, 3);
            System.arraycopy(kernel.diagBrushCellsByScale, 0, tile.diagBrushCellsByScale, 0, 3);
        }
        return tile;
    }
    /** 128² 提取区相对 48wu owner 的前置 halo，与 {@link TileGeometry.Owner#originX()} 的 −40 同源。 */
    private static final int EXTRACT_HALO = 40;

    /**
     * S2.5a：生产 tile 的只读共享状态。地形取本 tile 的 pre+delta（逐格），气候/岩性/材料/风
     * 取 {@link SurfaceInput}；水/河湖掩膜暂只填海面，后续由水文写回。只增加状态，不改变产出。
     *
     * <p>⚠ 原点是 {@link TileGeometry.Owner#x()}（48wu owner 锚点），<b>不是</b>
     * {@code originX()}——后者是 128² 提取区起点（锚点 −40）。</p>
     */
    private static SurfaceTile buildSurface(ProcessContext ctx, TileGeometry.Owner owner,
                                            SurfaceInput input, float[] supply,
                                            CoastalDrivers.SeaField sea,
                                            BooleanSupplier cancelled) {
        int ox = owner.x(), oz = owner.z();
        double hs = ctx.definition().terrain().horizontalScale();
        SurfaceTile tile = new SurfaceTile(ox, oz, 48, hs);
        double seaE = ctx.seaE(), seaY = ctx.height(seaE);
        for (int j = 0; j < 48; j++) {
            for (int i = 0; i < 48; i++) {
                check(cancelled);
                int wx = ox + i, wz = oz + j;
                SurfaceInput.Sample c = input.sample(wx, wz);
                tile.setGroundE(wx, wz, c.groundE());
                tile.setGroundY(wx, wz, c.groundY());
                tile.setRockTypeId(wx, wz, c.rockTypeId());
                tile.setRockLayer(wx, wz, c.rockLayer());
                tile.setMaterial(wx, wz, c.material());
                tile.setTemperature(wx, wz, c.temperature());
                tile.setHumidity(wx, wz, c.humidity());
                tile.setPrecipitation(wx, wz, c.precipitation());
                tile.setWind(wx, wz, c.windX(), c.windZ());
                // 提取区内下标：owner 前面还有 EXTRACT_HALO 圈 halo
                int ex = EXTRACT_HALO + i, ez = EXTRACT_HALO + j;
                tile.setSupply(wx, wz, supply == null ? 0 : supply[ez * 128 + ex], 0, 0, 0);
                boolean isSea = c.water();
                tile.setSeaMask(wx, wz, isSea);
                tile.setWaterKind(wx, wz, isSea ? SurfaceTile.WATER_SEA : SurfaceTile.WATER_NONE);
                tile.setWaterSurfaceY(wx, wz, isSea ? seaY : c.groundY());
                tile.setChannelMask(wx, wz, false);
                tile.setLakeMask(wx, wz, false);
                tile.setLockedMask(wx, wz, false);
                // W1-A：共享环境里发布汇流场（湿岸阻尼的唯一来源；0 = 未收集）。
                tile.setDischarge(wx, wz, input.dischargeAt(EXTRACT_HALO + i, EXTRACT_HALO + j));
            }
        }
        // W4a：只读海岸驱动量（波能/海岸湿润）；只写这两个派生标量，不参与地形与材料。
        // W4b：与侵蚀核共用同一世界对齐 B 格点（sea），关闭海岸过程时为 0。
        if (sea != null) CoastalDrivers.derive(tile, seaE, seaY, sea);
        return tile;
    }

    /**
     * W4b 世界对齐 B 格点（8wu）：覆盖提取缓冲 + fetch 半径（36wu），供海岸驱动判水陆。
     * 格点值 = {@link #input(double)}（与 pre 同口径）；缓冲内直接读 pre，缓冲外经 B 采样器
     * 取同一世界坐标的值 ⇒ 同一世界点在任意 tile 上完全一致（侵蚀核跨 tile 无缝的前提）。
     */
    private static final int SEA_LATTICE = 8;
    private static final int SEA_LATTICE_MARGIN = 36;

    static CoastalDrivers.SeaField coastalSeaField(ProcessContext ctx,
                                                           TileGeometry.Owner owner, float[] pre,
                                                           BooleanSupplier cancelled) {
        int ox = owner.inputX(), oz = owner.inputZ();
        int x0 = Math.floorDiv(ox - SEA_LATTICE_MARGIN, SEA_LATTICE) * SEA_LATTICE;
        int z0 = Math.floorDiv(oz - SEA_LATTICE_MARGIN, SEA_LATTICE) * SEA_LATTICE;
        int x1 = Math.floorDiv(ox + SurfaceInput.SIDE - 1 + SEA_LATTICE_MARGIN, SEA_LATTICE)
                * SEA_LATTICE + SEA_LATTICE;
        int z1 = Math.floorDiv(oz + SurfaceInput.SIDE - 1 + SEA_LATTICE_MARGIN, SEA_LATTICE)
                * SEA_LATTICE + SEA_LATTICE;
        int nx = (x1 - x0) / SEA_LATTICE + 1, nz = (z1 - z0) / SEA_LATTICE + 1;
        float[] nodes = new float[nx * nz];
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                check(cancelled);
                int wx = x0 + i * SEA_LATTICE, wz = z0 + j * SEA_LATTICE;
                int lx = wx - ox, lz = wz - oz;
                nodes[j * nx + i] = lx >= 0 && lx < SurfaceInput.SIDE
                        && lz >= 0 && lz < SurfaceInput.SIDE
                        ? pre[lz * SurfaceInput.SIDE + lx]
                        : input(ctx.baseInputE(wx, wz, null, null));
            }
        }
        final int fnx = nx, fnz = nz, fx0 = x0, fz0 = z0;
        return (x, z) -> {
            double gx = (x - fx0) / SEA_LATTICE, gz = (z - fz0) / SEA_LATTICE;
            int ix = Math.max(0, Math.min(fnx - 2, (int) Math.floor(gx)));
            int iz = Math.max(0, Math.min(fnz - 2, (int) Math.floor(gz)));
            double tx = gx - ix, tz = gz - iz;
            int a = iz * fnx + ix, b = a + fnx;
            double top = nodes[a] + (nodes[a + 1] - nodes[a]) * tx;
            double bot = nodes[b] + (nodes[b + 1] - nodes[b]) * tx;
            return top + (bot - top) * tz;
        };
    }

    /**
     * W4c 海岸带湿润网格（146²）：用 post-delta 高度与同一 SeaField，供风蚀 Domain
     * 在 owner 外读 halo 时与 owner 内一致。
     */
    private static float[] shoreWetnessGrid(ProcessContext ctx, TileGeometry.Owner owner,
                                            float[] pre, float[] delta,
                                            CoastalDrivers.SeaField sea,
                                            BooleanSupplier cancelled) {
        int n = SurfaceInput.SIDE;
        int ox = owner.inputX(), oz = owner.inputZ();
        double seaE = ctx.seaE(), seaY = ctx.height(seaE);
        float[] out = new float[n * n];
        for (int lz = 0; lz < n; lz++) {
            check(cancelled);
            for (int lx = 0; lx < n; lx++) {
                int i = lz * n + lx;
                int ex = lx - SurfaceInput.PAD, ez = lz - SurfaceInput.PAD;
                float d = ex >= 0 && ez >= 0 && ex < SurfaceInput.EXTRACT
                        && ez < SurfaceInput.EXTRACT ? delta[ez * SurfaceInput.EXTRACT + ex] : 0f;
                double gy = ctx.height(ctx.assemble(pre[i], d));
                out[i] = (float) CoastalDrivers.shoreWetness(gy, seaY, ox + lx, oz + lz,
                        seaE, sea);
            }
        }
        return out;
    }

    /**
     * W4b 海岸侵蚀驱动网格（146²，对齐 flat）：{@code waveEnergy × shoreWetness}。
     * 用 B 高度（侵蚀前地形）与同一世界对齐 SeaField ⇒ 世界确定性、跨 tile 一致。
     */
    private static float[] marineGrid(ProcessContext ctx, TileGeometry.Owner owner, float[] pre,
                                      CoastalDrivers.SeaField sea, BooleanSupplier cancelled) {
        int n = SurfaceInput.SIDE;
        int ox = owner.inputX(), oz = owner.inputZ();
        double seaE = ctx.seaE(), seaY = ctx.height(seaE);
        float[] out = new float[n * n];
        for (int lz = 0; lz < n; lz++) {
            check(cancelled);
            for (int lx = 0; lx < n; lx++) {
                int i = lz * n + lx;
                int wx = ox + lx, wz = oz + lz;
                WindField.Wind wind = ctx.sampleWind(wx, wz);
                double wave = CoastalDrivers.waveEnergy(wind.vx(), wind.vz(), wx, wz, seaE, sea);
                if (!(wave > 0.0)) continue;
                double wet = CoastalDrivers.shoreWetness(ctx.height(pre[i]), seaY,
                        wx, wz, seaE, sea);
                if (wet > 0.0) out[i] = (float) (wave * wet);
            }
        }
        return out;
    }

    /**
     * S2.5 共享环境的格子化输入（每个 tile 构建一次；owner 与 halo 共用同一份函数）。
     * 它本身就是 {@link SurfaceHalo}：覆盖引擎的整个 146² 缓冲（提取区 128² + 两侧各 9 圈 pad），
     * 超出返回 NaN。
     *
     * <p><b>为什么格子化</b>：实测冷态下 {@code base.sample} / {@code sampleTerrain} 都是
     * 0.8~1.0 ms/点，128² 仿真域逐格采样要 12 秒。这里只做便宜的事：地形取本 tile 的
     * pre+delta（逐格）；气候在节点采样后双线性；岩性取 16wu 块中心（陆、海两种
     * 口径都缓存，按格子自己的海拔选）；风逐格（纯函数）。节点与块中心都按世界坐标对齐
     * （owner 是 48 的倍数），所以同一世界点在任何 tile 里取值相同，owner 边界两侧连续。</p>
     *
     * <p><b>材料</b>：默认取风化潜力（{@link WeatheringField}）。启用粒度账本
     * （{@code -Dgeogenesis.grainTransport=true}）后改读账本终态 —— 水蚀搬走了什么、
     * 沉下了什么，表层材料跟着变；剥穿风化层的格子给 {@link SurfaceMaterial#EMPTY}（露基岩）。</p>
     *
     * <p>水面只认海面：河湖掩膜在水文写回之后才可知，风蚀早于它。</p>
     */
    private static final class SurfaceInput implements SurfaceHalo {
        /** 引擎缓冲边长、提取区在缓冲里的起点（pad）、提取区边长。 */
        static final int SIDE = 146, PAD = 9, EXTRACT = 128;
        /**
         * 气候节点数。节点沿用旧口径：世界坐标 = 提取区起点 + 16·i（i = −1..9）。
         * 多出的首尾两个节点只为覆盖 pad 圈；提取区内的格仍用原来的 9×9 节点，取值逐位不变。
         */
        private static final int NODES = 11, STEP = 16, BLOCKS = 12;

        /** 单格全部输入。 */
        record Sample(double groundE, double groundY, double temperature, double humidity,
                      double precipitation, double windX, double windZ,
                      SurfaceMaterial material, boolean water, int rockTypeId, int rockLayer) { }

        /** 风化潜力与岩性（逐格；与地形 post 值无关）。 */
        record Potential(SurfaceMaterial material, int rockId, int layer) { }

        private final ProcessContext ctx;
        private final int ox, oz;
        /** 气候节点格点相对 {@code ox} 的偏移（≤0）。 */
        private final int nodeLx0, nodeLz0, blockX0, blockZ0;
        private final float[] pre, delta;
        /** W1-A：146² 汇流场（引擎的 dis，格单位）；null = 未收集（湿岸权重恒 0）。 */
        private final float[] dis;
        private final double seaE;
        private final BooleanSupplier cancelled;
        /** 节点气候 {temperature, humidity, precipitation, snowLineE}。 */
        private final double[][] climate = new double[NODES * NODES][];
        /** 16wu 块中心的构造采样（粗尺度）；未采样为 null。 */
        private final TectonicField.Sample[] tectonic = new TectonicField.Sample[BLOCKS * BLOCKS];
        /** W1-B 粒度账本；非 null 时材料读账本终态。 */
        private GrainTracker grain;
        /** W4c：146² 海岸带湿润网格（post-delta 高度 + 同一 SeaField）；null = 关闭/未算。 */
        private float[] shoreGrid;

        void setShoreGrid(float[] grid) { this.shoreGrid = grid; }

        SurfaceInput(ProcessContext ctx, TileGeometry.Owner owner, float[] pre, float[] delta,
                     float[] dis, BooleanSupplier cancelled) {
            this.ctx = ctx;
            this.pre = pre;
            this.delta = delta;
            this.dis = dis;
            this.cancelled = cancelled;
            ox = owner.inputX();
            oz = owner.inputZ();
            nodeLx0 = owner.originX() - STEP - ox;
            nodeLz0 = owner.originZ() - STEP - oz;
            blockX0 = Math.floorDiv(ox, 16);
            blockZ0 = Math.floorDiv(oz, 16);
            seaE = ctx.seaE();
            for (int j = 0; j < NODES; j++) {
                for (int i = 0; i < NODES; i++) {
                    check(cancelled);
                    ProcessContext.SurfaceColumn c = ctx.sampleSurfaceColumn(ox + nodeLx0 + i * STEP,
                            oz + nodeLz0 + j * STEP);
                    climate[j * NODES + i] = new double[]{c.temperature(), c.humidity(),
                            c.precipitation(), ctx.snowLineE(c.temperature(), c.humidity())};
                }
            }
        }

        private boolean inRange(int x, int z) {
            int lx = x - ox, lz = z - oz;
            return lx >= 0 && lz >= 0 && lx < SIDE && lz < SIDE;
        }

        @Override public Column column(int x, int z) {
            if (!inRange(x, z)) return new Column(Double.NaN, 0, 0, 0, null, false, 0, 0);
            Sample s = sample(x, z);
            int lx = x - ox, lz = z - oz;
            double shore = shoreGrid == null ? 0.0 : shoreGrid[lz * SIDE + lx];
            return new Column(s.groundY(), s.precipitation(), s.windX(), s.windZ(),
                    s.material(), s.water(), dischargeAt(lx, lz), shore);
        }

        /** 汇流场（格单位）；未收集时恒 0。 */
        double dischargeAt(int lx, int lz) {
            return dis == null ? 0.0 : dis[lz * SIDE + lx];
        }

        /**
         * B 场侵蚀前高度（双线性，世界 wu 坐标）。W4a 海岸驱动只读它判水陆：
         * 不含 delta ⇒ 同一世界点在任意 tile 里取值一致，跨 tile 无接缝。
         * 只应查询缓冲内的点（owner 四周留有 49wu，fetch 最远 36wu / proximity 9wu）。
         */
        double bAt(double x, double z) {
            double lx = x - ox, lz = z - oz;
            int ix = (int) Math.floor(lx), iz = (int) Math.floor(lz);
            double fx = lx - ix, fz = lz - iz;
            int i0 = Math.max(0, Math.min(SIDE - 2, ix));
            int j0 = Math.max(0, Math.min(SIDE - 2, iz));
            int a = j0 * SIDE + i0, b = a + SIDE;
            double top = pre[a] + (pre[a + 1] - pre[a]) * fx;
            double bot = pre[b] + (pre[b + 1] - pre[b]) * fx;
            return top + (bot - top) * fz;
        }

        /** 提取区内的 delta（e）；pad 圈没有 delta，取 0。 */
        private float deltaAt(int lx, int lz) {
            int ex = lx - PAD, ez = lz - PAD;
            return ex >= 0 && ez >= 0 && ex < EXTRACT && ez < EXTRACT
                    ? delta[ez * EXTRACT + ex] : 0f;
        }

        /** 16wu 块中心的构造采样（块内共用）；层号逐格另取。 */
        private TectonicField.Sample tectonicAt(int x, int z) {
            int bx = Math.floorDiv(x, 16) - blockX0, bz = Math.floorDiv(z, 16) - blockZ0;
            int i = bz * BLOCKS + bx;
            TectonicField.Sample s = tectonic[i];
            if (s == null) {
                check(cancelled);
                s = ctx.tectonicAt16(x, z);
                tectonic[i] = s;
            }
            return s;
        }

        Sample sample(int x, int z) {
            int lx = x - ox, lz = z - oz;
            int i = lz * SIDE + lx;
            double eB = pre[i];
            double e = ctx.assemble(eB, deltaAt(lx, lz));
            int kx = lx - nodeLx0, kz = lz - nodeLz0;
            int i0 = Math.min(NODES - 2, kx / STEP), j0 = Math.min(NODES - 2, kz / STEP);
            double tx = (kx - i0 * STEP) / (double) STEP, tz = (kz - j0 * STEP) / (double) STEP;
            double[] a = climate[j0 * NODES + i0], b = climate[j0 * NODES + i0 + 1];
            double[] c = climate[(j0 + 1) * NODES + i0], d = climate[(j0 + 1) * NODES + i0 + 1];
            double t = mix(mix(a[0], b[0], tx), mix(c[0], d[0], tx), tz);
            double h = mix(mix(a[1], b[1], tx), mix(c[1], d[1], tx), tz);
            double p = mix(mix(a[2], b[2], tx), mix(c[2], d[2], tx), tz);
            double snowLine = mix(mix(a[3], b[3], tx), mix(c[3], d[3], tx), tz);
            Potential q = potential(x, z, eB, t, h, p, snowLine);
            SurfaceMaterial material = grain == null ? q.material() : tracked(i, e, q.material());
            WindField.Wind wind = ctx.sampleWind(x, z);
            return new Sample(e, ctx.height(e), t, h, p, wind.vx(), wind.vz(), material,
                    e < seaE, q.rockId(), q.layer());
        }

        /** 风化潜力（逐格）：气候插值 + 层号逐格 + 构造取 16wu 块中心 + 陆/海按格子自己的海拔。 */
        private Potential potential(int x, int z, double eB, double t, double h, double p,
                                    double snowLine) {
            boolean land = eB >= 0;
            boolean snow = BaseWorldSampler.isSnow(eB, snowLine, t);
            int layer = ctx.rockLayerAt(x, z);
            int rockId = ProcessContext.rockTypeId(tectonicAt(x, z), layer, land);
            return new Potential(WeatheringField.sample(eB, t, h, p, rockId, snow), rockId, layer);
        }

        /**
         * W1-B：给账本铺每格的来源配比（基岩岩性、溶质潜力、风化层粒度份额）。
         * 必须在引擎跑之前调用；之后本输入的材料改读账本终态。
         */
        void seedGrain(GrainTracker tracker, BooleanSupplier cancelled) {
            for (int lz = 0; lz < SIDE; lz++) {
                for (int lx = 0; lx < SIDE; lx++) {
                    check(cancelled);
                    int i = lz * SIDE + lx;
                    int kx = lx - nodeLx0, kz = lz - nodeLz0;
                    int i0 = Math.min(NODES - 2, kx / STEP), j0 = Math.min(NODES - 2, kz / STEP);
                    double tx = (kx - i0 * STEP) / (double) STEP, tz = (kz - j0 * STEP) / (double) STEP;
                    double[] a = climate[j0 * NODES + i0], b = climate[j0 * NODES + i0 + 1];
                    double[] c = climate[(j0 + 1) * NODES + i0], d = climate[(j0 + 1) * NODES + i0 + 1];
                    double t = mix(mix(a[0], b[0], tx), mix(c[0], d[0], tx), tz);
                    double h = mix(mix(a[1], b[1], tx), mix(c[1], d[1], tx), tz);
                    double p = mix(mix(a[2], b[2], tx), mix(c[2], d[2], tx), tz);
                    double snowLine = mix(mix(a[3], b[3], tx), mix(c[3], d[3], tx), tz);
                    Potential q = potential(ox + lx, oz + lz, pre[i], t, h, p, snowLine);
                    SurfaceMaterial m = q.material();
                    tracker.setCell(i, q.rockId(), m.solutePotential(),
                            m.gravel(), m.sand(), m.silt(), m.clay());
                }
            }
            this.grain = tracker;
        }

        /**
         * 账本终态 → 材料。松散层厚度是 e，材料的厚度是块：按这一格的地面高度换算。
         * 剥穿了（没有松散层）就是裸基岩。
         */
        private SurfaceMaterial tracked(int i, double e, SurfaceMaterial potentialMaterial) {
            float t = grain.looseTotal(i);
            if (t <= 1e-9f) return SurfaceMaterial.EMPTY;
            double blocks = ctx.height(e + t) - ctx.height(e);
            if (!(blocks > 0.0)) return SurfaceMaterial.EMPTY;
            return new SurfaceMaterial(blocks, grain.loose(i, GrainTracker.SAND) / t,
                    grain.loose(i, GrainTracker.SILT) / t, grain.loose(i, GrainTracker.CLAY) / t,
                    grain.loose(i, GrainTracker.GRAVEL) / t, potentialMaterial.solutePotential());
        }

        private static double mix(double a, double b, double t) { return a + (b - a) * t; }
    }

    /** 诊断手动跑风蚀时用的 halo：与生产钩子同一份输入（含粒度账本终态与汇流场）。 */
    SurfaceHalo surfaceHalo(ProcessContext ctx, float[] pre) {
        return halo != null ? halo : new SurfaceInput(ctx, owner, pre, delta, null, () -> false);
    }

    /**
     * 风蚀净质量（块当量）→ 高度 → e，写回本 tile 的 128² delta 场。
     *
     * <p>为什么写整个 128²（含 halo）：{@code exactP} 的 4-owner 混合在 owner 边界会读
     * 邻居 tile 的 halo delta；只写 owner 会在边界形成"风蚀高度被稀释"的条带。</p>
     *
     * <p>单位：一格的风化层厚度（块）与高度（块）同量纲 ⇒ 净质量变化直接当高度变化。</p>
     */
    private static void applyWindHeights(ProcessContext ctx, TileGeometry.Owner owner,
                                         float[] pre, float[] delta, double[] netMass,
                                         SurfaceTile surface) {
        for (int z = 0; z < 128; z++) {
            for (int x = 0; x < 128; x++) {
                int i = z * 128 + x;
                double dh = netMass[i];
                if (dh == 0.0) continue;
                int pi = (z + 9) * 146 + x + 9;
                double eOld = ctx.assemble(pre[pi], delta[i]);
                double eNew = ctx.eFromHeight(ctx.height(eOld) + dh);
                delta[i] = (float) (eNew - pre[pi]);
            }
        }
        // owner 的共享状态同步到新地形（材料已由风蚀写回）
        for (int z = 0; z < 48; z++) {
            for (int x = 0; x < 48; x++) {
                int ex = EXTRACT_HALO + x, ez = EXTRACT_HALO + z;
                int pi = (ez + 9) * 146 + ex + 9;
                double e = ctx.assemble(pre[pi], delta[ez * 128 + ex]);
                int wx = owner.x() + x, wz = owner.z() + z;
                surface.setGroundE(wx, wz, e);
                surface.setGroundY(wx, wz, ctx.height(e));
            }
        }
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

    /**
     * 生产 tile 与诊断探针共用的侵蚀核配置（同一条开关接线，避免测试漏项）。
     * 不含 grain tracker（只影响材料，由调用方在 SurfaceInput 建好后挂上）。
     */
    static ErosionEngine createKernel(ProcessContext ctx, TileGeometry.Owner owner, float[] pre,
                                      float[] disBuf, boolean terminalDeposit, boolean terminalSingleCell,
                                      boolean shGate, boolean flatCoverage, boolean waterLayer,
                                      boolean regolithErosion, boolean shared,
                                      CoastalDrivers.SeaField sea, BooleanSupplier cancelled) {
        var d = ctx.definition();
        var kernel = new ErosionEngine(d::particle, 8);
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
        if (shared && ProcessContext.coastalProcessDefault() && sea != null) {
            kernel.setMarineEnergy(marineGrid(ctx, owner, pre, sea, cancelled));
        }
        return kernel;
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
    /**
     * 侵蚀核输入（e）；★ 2026-12-23 删除旧的 {@code max(eB,-0.05)} 海床钳制：
     * 海床真实深度直接进入液滴核，入海后的侵蚀衰减改由 {@code ErosionEngine}
     * 的连续 {@code seaAtten=exp(-depth/0.08)} 完成（不再把海床压成平面）。
     */
    static float input(double eB) { return (float) eB; }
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
