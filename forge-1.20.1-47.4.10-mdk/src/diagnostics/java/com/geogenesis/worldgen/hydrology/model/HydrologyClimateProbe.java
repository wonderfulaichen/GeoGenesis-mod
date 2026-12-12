package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.process.ProcessRuntime;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * W1 水文气候 A/B（诊断）：同一 B/P 输入，固定 Climate 与窗口粗采空间降水各跑一遍
 * {@link HydrologyPipeline}，输出同一窗口的河/湖格数与水面图。
 *
 * <p>只消费生产管线与冻结 B/P；不另造水文。窗口用单次 pipeline（不走 provider 的
 * region 拼接/预热），因此快；A/B 只比较气候项。</p>
 */
public final class HydrologyClimateProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final LakeWaterBalance.Climate FIXED =
            new LakeWaterBalance.Climate(0.004, 0.002, 0.3);

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        int radius = a.length >= 3 ? Integer.parseInt(a[2]) / 2 : 96;
        String tag = a.length >= 4 ? a[3] : (spatial() ? "spatial" : "fixed");
        radius = Math.max(24, Math.min(96, radius));
        System.setProperty("java.awt.headless", "true");

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            try (ProcessRuntime runtime = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(8, 512, 2048));
                 ProcessModelTerrainInput input = new ProcessModelTerrainInput(runtime)) {
                // ★ 坐标口径：本探针参数 cx/cz 是 wu；HydrologyPipeline/ModelTerrainInput
                //   吃 block。必须按 horizontalScale 换算，否则会采到另一片海。
                double hs = input.params().horizontalScale();
                int bcx = (int) Math.round(cx * hs);
                int bcz = (int) Math.round(cz * hs);
                int bradius = Math.max(24, (int) Math.round(radius * hs));
                double pMin = 1, pMax = 0, pSum = 0;
                int pCells = 0;
                int step = Math.max(8, bradius / 2);
                for (int dx = -bradius; dx <= bradius; dx += step) {
                    for (int dz = -bradius; dz <= bradius; dz += step) {
                        double p = input.precipitationAtBlock(bcx + dx, bcz + dz);
                        pMin = Math.min(pMin, p); pMax = Math.max(pMax, p); pSum += p; pCells++;
                    }
                }
                double mean = pCells == 0 ? 0.5 : pSum / pCells;
                LakeWaterBalance.Climate climate = spatial()
                        ? new LakeWaterBalance.Climate(FIXED.precipitation() * (0.5 + mean),
                                FIXED.evaporation(), FIXED.runoffCoeff())
                        : FIXED;
                long t0 = System.nanoTime();
                var req = new HydrologyPipeline.Request(bcx, bcz, bradius, 1, climate, 0,
                        HydrologyPipeline.RiverModel.D8, 600_000, null);
                var r = HydrologyPipeline.run(input, input.params(), req);
                long ms = (System.nanoTime() - t0) / 1_000_000L;
                int n = r.nx();
                double[] y = new double[n * n];
                float[] water = new float[n * n];
                int lakes = 0, channels = 0, wet = 0, sea = 0;
                for (int k = 0; k < n * n; k++) {
                    y[k] = r.bed()[k];
                    boolean lake = r.lake()[k];
                    boolean channel = r.channel()[k] && !lake
                            && r.waterSurfaceAt(k) > r.bed()[k];
                    if (r.sea()[k]) sea++;
                    if (lake) { lakes++; water[k] = 1f; wet++; }
                    else if (channel) { channels++; water[k] = 1f; wet++; }
                }
                int scale = Math.max(3, Math.min(6, 900 / n));
                var img = ShRender.waterPanel(y, water, (float) input.seaLevel(), n, scale, 0x3E8FBF);
                File out = ProbePaths.outputDir("build/hydrology-climate");
                ShRender.save(img, new File(out, "water-" + tag + ".png"));
                String summary = String.format(Locale.ROOT,
                        "arm=%s windowWU=%d,%d blockCenter=%d,%d hs=%.3f radiusBlocks=%d elapsed=%dms%n"
                        + "climate precip=%.6f evap=%.6f runoff=%.3f%n"
                        + "lake=%d channel=%d wet=%d sea=%d%n"
                        + "precip(coarse): min=%.3f max=%.3f mean=%.3f samples=%d%n",
                        tag, cx, cz, bcx, bcz, hs, bradius, ms,
                        climate.precipitation(), climate.evaporation(), climate.runoffCoeff(),
                        lakes, channels, wet, sea, pMin, pMax, mean, pCells);
                Files.writeString(new File(out, "summary-" + tag + ".txt").toPath(), summary);
                System.out.print(summary);
            }
        }
        System.out.println("HYDROLOGY CLIMATE PASS");
    }

    private static boolean spatial() {
        return "true".equals(System.getProperty("geogenesis.hydrologyClimate"));
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "hydrology-climate-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:hydrology-climate", profile);
        return new ProcessContext(def);
    }
}
