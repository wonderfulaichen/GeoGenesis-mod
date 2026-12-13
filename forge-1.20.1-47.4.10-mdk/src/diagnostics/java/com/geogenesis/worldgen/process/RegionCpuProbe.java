package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.lang.management.ManagementFactory;
import java.util.Locale;

/**
 * 区域预热 CPU 口径：走生产 {@link ProcessRuntime#prewarmTiles}，统计
 * 提交 tile 数、总进程 CPU 时间、墙钟、并行度（CPU/墙）与每 tile CPU。
 *
 * <p>单 tile 探针只能看一个线程；这里才是“加载时 CPU 是否被吃满”的真实口径。</p>
 *
 * <p>用法：{@code gradlew runRegionCpuProbe -PprobeArgs="cx cz size [workers]"}。</p>
 */
public final class RegionCpuProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 44_976;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -4_128;
        int size = a.length >= 3 ? Math.max(96, Math.min(768, Integer.parseInt(a[2]))) : 384;
        int cores = Runtime.getRuntime().availableProcessors();
        int workers = a.length >= 4 ? Math.max(1, Integer.parseInt(a[3]))
                : Math.max(2, Math.min(8, cores - 2));
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config);
            try (ProcessRuntime runtime = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(workers, 4096, 8192))) {
                long gc0 = gcTimeMs();
                long pc0 = processCpuNs();
                long t0 = System.nanoTime();
                int submitted = runtime.prewarmTiles(cx - size / 2.0, cz - size / 2.0,
                        cx + size / 2.0, cz + size / 2.0);
                for (;;) {
                    ProcessRuntime.Metrics m = runtime.metrics();
                    if (m.active() == 0 && m.queued() == 0) break;
                    Thread.sleep(20);
                }
                long wallMs = (System.nanoTime() - t0) / 1_000_000L;
                long cpuMs = (processCpuNs() - pc0) / 1_000_000L;
                long phCpuMs = ProcessHandle.current().info().totalCpuDuration()
                        .map(java.time.Duration::toMillis).orElse(-1L);
                long gcMs = gcTimeMs() - gc0;
                ProcessRuntime.Metrics m = runtime.metrics();
                System.out.printf(Locale.ROOT,
                        "region=%d,%d size=%d workers=%d submitted=%d completed=%d "
                                + "builds=%d successful=%d inline=%d%n"
                                + "wallMs=%d cpuMs=%d processHandleCpuMs=%d parallelism=%.2fx "
                                + "cpuPerTileMs=%.1f gcMs=%d%n"
                                + "inputCache=%s%n",
                        cx, cz, size, workers, submitted, m.completed(),
                        m.builds(), m.successful(), m.inlineFallbacks(),
                        wallMs, cpuMs, phCpuMs, wallMs > 0 ? cpuMs / (double) wallMs : 0,
                        submitted > 0 ? cpuMs / (double) submitted : 0, gcMs,
                        runtime.inputCacheStats());
            }
        }
    }

    private static ProcessContext context(TerrainProbeConfig config) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(SEED, "region-cpu", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:region-cpu", profile);
        return new ProcessContext(def);
    }

    private static long processCpuNs() {
        var bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean sun) {
            long v = sun.getProcessCpuTime();
            return v >= 0 ? v : -1L;
        }
        return -1L;
    }

    private static long gcTimeMs() {
        long sum = 0;
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            long v = gc.getCollectionTime();
            if (v > 0) sum += v;
        }
        return sum;
    }
}
