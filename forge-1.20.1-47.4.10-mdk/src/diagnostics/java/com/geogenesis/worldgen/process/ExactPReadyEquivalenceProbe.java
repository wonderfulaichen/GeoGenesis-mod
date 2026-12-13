package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Locale;

/**
 * C 阶段守门：{@link ProcessRuntime#exactPIfReady} 与 {@link ProcessRuntime#requestExact}
 * 必须逐位一致。
 *
 * <p>水文窗口批量采样走无 Future 快路径；它必须是纯加速，不能改变任何 P/Y 值。
 * 本探针在同一 runtime 上先逐点 {@code requestExact} 建立参考值（并完成 tile 构建），
 * 再逐点走快路径，比较 {@code eP/yP} 的原始 bit。任一不一致即 FAIL（非零退出）。</p>
 *
 * <p>用法：{@code gradlew runExactPReadyEquivalenceProbe}。</p>
 */
public final class ExactPReadyEquivalenceProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int OX = 44976, OZ = -4128;
    private static final int OWNERS_X = 2, OWNERS_Z = 2;
    private static final int STEP = 2;

    public static void main(String[] args) throws Exception {
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config);
            try (ProcessRuntime runtime = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(4, 512, 1024))) {
                int span = 48 * OWNERS_X;
                runtime.prewarmTiles(OX, OZ, OX + span - 1, OZ + span - 1);

                int n = span / STEP;
                double[] refE = new double[n * n];
                double[] refY = new double[n * n];
                long t0 = System.nanoTime();
                for (int j = 0; j < n; j++) {
                    for (int i = 0; i < n; i++) {
                        ProcessRuntime.Sample s = runtime.requestExact(
                                OX + i * STEP, OZ + j * STEP).await();
                        refE[j * n + i] = s.eP();
                        refY[j * n + i] = s.yP();
                    }
                }
                long exactMs = (System.nanoTime() - t0) / 1_000_000L;

                long t1 = System.nanoTime();
                int mismatch = 0, notReady = 0;
                double maxAbsE = 0, maxAbsY = 0;
                for (int j = 0; j < n; j++) {
                    for (int i = 0; i < n; i++) {
                        ProcessRuntime.Sample s = runtime.exactPIfReady(
                                OX + i * STEP, OZ + j * STEP);
                        if (s == null) {
                            notReady++;
                            continue;
                        }
                        int k = j * n + i;
                        if (Double.doubleToRawLongBits(s.eP()) != Double.doubleToRawLongBits(refE[k])
                                || Double.doubleToRawLongBits(s.yP()) != Double.doubleToRawLongBits(refY[k])) {
                            mismatch++;
                        }
                        maxAbsE = Math.max(maxAbsE, Math.abs(s.eP() - refE[k]));
                        maxAbsY = Math.max(maxAbsY, Math.abs(s.yP() - refY[k]));
                    }
                }
                long fastMs = (System.nanoTime() - t1) / 1_000_000L;
                System.out.printf(Locale.ROOT,
                        "points=%d owners=%dx%d step=%d exactMs=%d fastMs=%d%n"
                                + "mismatchBits=%d notReady=%d max|dE|=%.3e max|dY|=%.3e%n",
                        n * n, OWNERS_X, OWNERS_Z, STEP, exactMs, fastMs,
                        mismatch, notReady, maxAbsE, maxAbsY);
                if (mismatch != 0 || notReady != 0) {
                    System.out.println("EXACT-P READY EQUIVALENCE FAIL");
                    System.exit(2);
                }
                System.out.println("EXACT-P READY EQUIVALENCE PASS");
            }
        }
    }

    private static ProcessContext context(TerrainProbeConfig config) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(SEED, "exact-p-ready", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:exact-p-ready", profile);
        return new ProcessContext(def);
    }
}
