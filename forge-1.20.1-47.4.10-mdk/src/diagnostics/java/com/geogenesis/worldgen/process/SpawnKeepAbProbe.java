package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.erosion.ErosionEngine;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Arrays;
import java.util.Locale;

/**
 * R005 Phase 1 实验臂的<b>同 JVM 交替 A/B</b>：排除 gradle 每次新 JVM 的 JIT/冷缓存差异。
 *
 * <p>每轮新建 {@link ProcessRuntime}（清 tile 完成缓存），复用同一 {@link ProcessContext}
 * （B 输入缓存对称命中）⇒ 差异集中在侵蚀核。A 臂 keep=1.0，B 臂由参数给定。</p>
 *
 * <p>用法：{@code gradlew runSpawnKeepAbProbe -PprobeArgs="seed ox oz size workers rounds keepB"}。</p>
 */
public final class SpawnKeepAbProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : SEED;
        int ox = a.length >= 2 ? Integer.parseInt(a[1]) : 44976;
        int oz = a.length >= 3 ? Integer.parseInt(a[2]) : -4128;
        int size = a.length >= 4 ? Math.max(96, Integer.parseInt(a[3])) : 288;
        int cores = Runtime.getRuntime().availableProcessors();
        int workers = a.length >= 5 ? Math.max(1, Integer.parseInt(a[4]))
                : Math.max(2, Math.min(8, cores - 2));
        int rounds = a.length >= 6 ? Math.max(2, Integer.parseInt(a[5])) : 4;
        float keepB = a.length >= 7 ? Float.parseFloat(a[6]) : 0.9f;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, seed);
            // warmup（不计分）：填满 B 输入缓存与 JIT，避免"先跑的一臂吃冷启动"。
            boolean regMode = "regolith".equals(System.getProperty("geogenesis.abPolicy", "uniform"));
            ErosionEngine.setDefaultSpawnPolicy(null);
            run(ctx, ox, oz, size, workers);
            double[] aMs = new double[rounds];
            double[] bMs = new double[rounds];
            int ai = 0, bi = 0;
            for (int r = 0; r < rounds; r++) {
                boolean b = (r % 2 == 1);
                ErosionEngine.setDefaultSpawnPolicy(b
                        ? (regMode ? com.geogenesis.worldgen.erosion.SpawnPolicies.regolithStratified(keepB)
                                   : com.geogenesis.worldgen.erosion.SpawnPolicies.fromKeep(keepB, 0))
                        : null);
                double cpu = run(ctx, ox, oz, size, workers);
                if (b) bMs[bi++] = cpu; else aMs[ai++] = cpu;
                System.out.printf(Locale.ROOT, "round=%d arm=%s keep=%.2f cpuMs=%.0f%n",
                        r, b ? "B" : "A", b ? keepB : 1f, cpu);
            }
            double medA = median(aMs), medB = median(bMs);
            System.out.printf(Locale.ROOT,
                    "median A=%.0fms B=%.0fms delta=%+.1f%% (size=%d workers=%d rounds=%d)%n",
                    medA, medB, (medB - medA) / medA * 100, size, workers, rounds);
        }
    }

    private static double run(ProcessContext ctx, int ox, int oz, int size, int workers)
            throws Exception {
        try (ProcessRuntime rt = new ProcessRuntime(ctx,
                new ProcessRuntime.Budget(workers, 4096, 8192))) {
            long pc0 = processCpuNs();
            rt.prewarmTiles(ox - size / 2.0, oz - size / 2.0, ox + size / 2.0, oz + size / 2.0);
            for (;;) {
                ProcessRuntime.Metrics m = rt.metrics();
                if (m.active() == 0 && m.queued() == 0) break;
                Thread.sleep(20);
            }
            return (processCpuNs() - pc0) / 1_000_000.0;
        }
    }

    private static double median(double[] v) {
        double[] x = Arrays.stream(v).filter(t -> t > 0).sorted().toArray();
        if (x.length == 0) return 0;
        return x.length % 2 == 1 ? x[x.length / 2] : (x[x.length / 2 - 1] + x[x.length / 2]) / 2;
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
        var def = new ProcessContext.Definition(seed, "spawn-keep-ab", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:spawn-keep-ab", profile);
        return new ProcessContext(def);
    }
}
