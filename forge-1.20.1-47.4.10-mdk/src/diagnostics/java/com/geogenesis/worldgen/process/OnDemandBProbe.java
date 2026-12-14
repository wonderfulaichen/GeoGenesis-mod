package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * R006：按需路径（生产 {@link ProcessRuntime#exactP}，不是 prewarmTiles）的 B 缓存测量。
 *
 * <p>回答"相邻优先/扩散式调度值不值得做"：并发请求一片 chunk，记录 B 缓存的
 * requests/hits/evaluations/blockWaits 与 wall/CPU。命中率已高、等待少 ⇒ 调度改动空间小。</p>
 *
 * <p>用法：{@code gradlew runOnDemandBProbe -PprobeArgs="seed cx cz chunks threads"}，
 * cx/cz 为起始 chunk 坐标，chunks 为边长。</p>
 */
public final class OnDemandBProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : SEED;
        int cx = a.length >= 2 ? Integer.parseInt(a[1]) : 2811;
        int cz = a.length >= 3 ? Integer.parseInt(a[2]) : -258;
        int chunks = a.length >= 4 ? Math.max(1, Integer.parseInt(a[3])) : 8;
        int threads = a.length >= 5 ? Math.max(1, Integer.parseInt(a[4])) : 4;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, seed);
            try (ProcessRuntime rt = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(threads, 4096, 8192))) {
                BInputBlockCache.Stats before = rt.inputCacheStats();
                long pc0 = processCpuNs();
                long t0 = System.nanoTime();
                ExecutorService pool = Executors.newFixedThreadPool(threads);
                List<Future<?>> fs = new ArrayList<>();
                for (int z = 0; z < chunks; z++) {
                    for (int x = 0; x < chunks; x++) {
                        double wx = (cx + x) * 16 + 8;
                        double wz = (cz + z) * 16 + 8;
                        fs.add(pool.submit(() -> {
                            try {
                                rt.exactP(wx, wz);
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }));
                    }
                }
                for (Future<?> f : fs) f.get();
                pool.shutdown();
                long wallMs = (System.nanoTime() - t0) / 1_000_000L;
                long cpuMs = (processCpuNs() - pc0) / 1_000_000L;
                BInputBlockCache.Stats after = rt.inputCacheStats();
                long req = after.requests() - before.requests();
                long hits = after.hits() - before.hits();
                long eval = after.evaluations() - before.evaluations();
                long waits = after.blockWaits() - before.blockWaits();
                System.out.printf(Locale.ROOT,
                        "chunks=%dx%d threads=%d wallMs=%d cpuMs=%d%n"
                                + "B: requests=%d hits=%d evaluations=%d hitRate=%.1f%% blockWaits=%d%n",
                        chunks, chunks, threads, wallMs, cpuMs,
                        req, hits, eval,
                        req > 0 ? hits * 100.0 / req : 0, waits);
            }
        }
    }

    private static long processCpuNs() {
        try {
            var bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sun) {
                long v = sun.getProcessCpuTime();
                return v >= 0 ? v : -1L;
            }
        } catch (RuntimeException ignored) {
        }
        return -1L;
    }

    private static ProcessContext context(TerrainProbeConfig config, long seed) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(seed, "on-demand-b", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:on-demand-b", profile);
        return new ProcessContext(def);
    }

    private OnDemandBProbe() { }
}
