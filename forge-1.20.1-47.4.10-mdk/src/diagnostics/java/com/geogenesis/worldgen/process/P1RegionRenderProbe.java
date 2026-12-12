package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * P1 区域渲染（诊断）：走生产 {@link ProcessRuntime#exactP} 与当前 JVM 的侵蚀开关，
 * 把一个区域的 4-owner 混合结果直接画成地形图。用于在游戏预览过慢时目检 P1。
 *
 * <p>不自己重跑地形/侵蚀：所有高度都来自生产 runtime；本类只做采样与像素着色。
 * 默认关闭 P1；带 {@code -Dgeogenesis.erosionFlatCoverage=true} 重跑同一命令即得 P1 图。</p>
 */
public final class P1RegionRenderProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        int size = a.length >= 3 ? Integer.parseInt(a[2]) : 192;
        String tag = a.length >= 4 ? a[3] : (ProcessContext.flatCoverageDefault() ? "p1" : "base");
        size = Math.max(48, Math.min(288, size));
        System.setProperty("java.awt.headless", "true");

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            int ox = cx - size / 2;
            int oz = cz - size / 2;
            try (ProcessRuntime runtime = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(8, 512, 2048))) {
                int warm = runtime.prewarmTiles(ox - 48, oz - 48, ox + size + 48, oz + size + 48);
                System.out.println("prewarm owners=" + warm + " window=" + ox + "," + oz
                        + " size=" + size + " arm=" + tag);

                double[] bY = new double[size * size];
                double[] pY = new double[size * size];
                double[] bE = new double[size * size];
                double[] pE = new double[size * size];
                double sumAbs = 0, maxAbs = 0, sumB = 0, sumP = 0;
                int changed = 0;
                double pMin = 1, pMax = 0, pSum = 0;
                int pCells = 0;
                long start = System.nanoTime();
                for (int j = 0; j < size; j++) {
                    for (int i = 0; i < size; i++) {
                        int wx = ox + i, wz = oz + j;
                        ProcessRuntime.Sample s = runtime.exactP(wx, wz);
                        int k = j * size + i;
                        double be = s.base().eB(), pe = s.eP();
                        bE[k] = be;
                        pE[k] = pe;
                        bY[k] = ctx.height(be);
                        pY[k] = s.yP();
                        double d = pe - be;
                        sumAbs += Math.abs(d);
                        maxAbs = Math.max(maxAbs, Math.abs(d));
                        sumB += be;
                        sumP += pe;
                        if (Math.abs(d) > 1e-4) changed++;
                        if ((i & 7) == 0 && (j & 7) == 0) {
                            double pr = ctx.samplePrecip(wx, wz);
                            pMin = Math.min(pMin, pr);
                            pMax = Math.max(pMax, pr);
                            pSum += pr;
                            pCells++;
                        }
                    }
                }
                long ms = (System.nanoTime() - start) / 1_000_000L;
                float[] noWater = new float[size * size];
                float[] noFlow = new float[size * size];
                byte[] rock = new byte[size * size];
                java.util.Arrays.fill(rock, (byte) 4);
                int scale = Math.max(2, Math.min(6, 900 / size));
                String armTitle = (ProcessContext.flatCoverageDefault()
                        ? "P1: flat coverage + footprint terminal"
                        : "default: slope gate + terminal discarded")
                        + (ProcessContext.erosionClimateDefault() ? " + climate spawn" : "");
                var img = ShRender.overview(bY, pY, rock, rock, noWater, noFlow, ctx.seaE(),
                        bE, pE, size, scale,
                        new String[]{"B baseline", armTitle, "change: red=fill / blue=incision"});
                File out = ProbePaths.outputDir("build/p1-region");
                ShRender.save(img, new File(out, "overview-" + tag + ".png"));
                int cells = size * size;
                String summary = String.format(Locale.ROOT,
                        "arm=%s window=%d,%d size=%d cells=%d elapsed=%dms%n"
                        + "mean|deltaE|=%.6f max|deltaE|=%.6f changed>1e-4=%d (%.2f%%)%n"
                        + "sum eB=%.3f eP=%.3f net=%.3f%n"
                        + "precip(coarse): min=%.3f max=%.3f mean=%.3f samples=%d%n",
                        tag, ox, oz, size, cells, ms,
                        sumAbs / cells, maxAbs, changed, 100.0 * changed / cells,
                        sumB, sumP, sumP - sumB,
                        pMin, pMax, pCells == 0 ? 0 : pSum / pCells, pCells);
                Files.writeString(new File(out, "summary-" + tag + ".txt").toPath(), summary);
                System.out.print(summary);
            }
        }
        System.out.println("P1 REGION RENDER PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "p1-region-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:p1-region", profile);
        return new ProcessContext(def);
    }
}
