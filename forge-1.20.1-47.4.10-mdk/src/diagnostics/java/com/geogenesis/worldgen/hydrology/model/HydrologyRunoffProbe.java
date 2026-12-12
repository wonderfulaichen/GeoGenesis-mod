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

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * W1-C：空间降水 → 产流的 A/B（诊断）。
 *
 * <p>同一份 B/P 输入、同一个窗口，跑两遍生产 {@link HydrologyPipeline}：</p>
 * <ol>
 *   <li><b>uniform</b>：{@code runoffWeight = null}（现行默认，逐位不变）；</li>
 *   <li><b>spatial</b>：逐格倍率 = {@link RunoffField#factor}（Budyko 归一化，参考气候恒为 1）。</li>
 * </ol>
 * <p>只比较气候源项，不另造水文。判据：干窗河道减少、湿窗河道增加；
 * 参考气候附近的窗口变化应很小。</p>
 *
 * <p>用法：{@code gradlew runHydrologyRunoffProbe -PprobeArgs="cx,cz,size,tag"}（cx/cz 为 wu）。</p>
 */
public final class HydrologyRunoffProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final LakeWaterBalance.Climate FIXED =
            new LakeWaterBalance.Climate(0.004, 0.002, 0.3);
    /** 气候粗采间距（块）：与生产 {@code ModelHydrologyProvider.RUNOFF_LATTICE} 同口径。 */
    private static final int LATTICE = 32;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        int radius = a.length >= 3 ? Integer.parseInt(a[2]) / 2 : 96;
        String tag = a.length >= 4 ? a[3] : "runoff";
        radius = Math.max(24, Math.min(96, radius));
        System.setProperty("java.awt.headless", "true");
        if (!(RunoffField.factor(0.5, 0.0) == 1.0)) {
            System.out.println("reference climate factor must be exactly 1.0");
            System.out.println("HYDROLOGY RUNOFF FAIL");
            System.exit(2);
        }

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            try (ProcessRuntime runtime = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(8, 512, 2048));
                 ProcessModelTerrainInput input = new ProcessModelTerrainInput(runtime)) {
                double hs = input.params().horizontalScale();
                int bcx = (int) Math.round(cx * hs), bcz = (int) Math.round(cz * hs);
                int bradius = Math.max(24, (int) Math.round(radius * hs));
                var req = new HydrologyPipeline.Request(bcx, bcz, bradius, 1, FIXED, 0,
                        HydrologyPipeline.RiverModel.D8, 600_000, null);

                long t0 = System.nanoTime();
                HydrologyPipeline.Result uniform = HydrologyPipeline.run(input, input.params(), req);
                long msUniform = (System.nanoTime() - t0) / 1_000_000L;
                double[] weight = weights(input, bcx, bcz, bradius, req.step());
                t0 = System.nanoTime();
                HydrologyPipeline.Result spatial = HydrologyPipeline.run(input, input.params(), req,
                        null, weight);
                long msSpatial = (System.nanoTime() - t0) / 1_000_000L;

                String text = report(uniform, spatial, weight, tag, bcx, bcz, bradius, msUniform, msSpatial);
                File out = ProbePaths.outputDir("build/hydrology-runoff");
                ShRender.save(sheet(uniform, spatial, input.seaLevel()), new File(out, "water-" + tag + ".png"));
                Files.writeString(out.toPath().resolve("summary-" + tag + ".txt"), text);
                System.out.print(text);
            }
        }
        System.out.println("HYDROLOGY RUNOFF PASS");
    }

    /** 逐格倍率：32 块粗采 + 双线性；索引口径与 WindowOutlets 一致（k = i*n + j）。 */
    private static double[] weights(ModelTerrainInput input, int centerX, int centerZ,
                                    int radius, int step) {
        int n = 2 * radius / step + 1;
        int m = Math.max(2, 2 * radius / LATTICE + 1);
        double[] node = new double[m * m];
        for (int j = 0; j < m; j++) {
            for (int i = 0; i < m; i++) {
                double[] c = input.climateAtBlock(centerX - radius + i * LATTICE,
                        centerZ - radius + j * LATTICE);
                node[j * m + i] = RunoffField.factor(c[0], c[1]);
            }
        }
        double[] w = new double[n * n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                double gx = i * (double) step / LATTICE, gz = j * (double) step / LATTICE;
                int i0 = Math.min(m - 2, (int) gx), j0 = Math.min(m - 2, (int) gz);
                double tx = Math.min(1.0, gx - i0), tz = Math.min(1.0, gz - j0);
                int r0 = j0 * m + i0, r1 = (j0 + 1) * m + i0;
                double p = node[r0] + (node[r0 + 1] - node[r0]) * tx;
                double q = node[r1] + (node[r1 + 1] - node[r1]) * tx;
                w[i * n + j] = p + (q - p) * tz;
            }
        }
        return w;
    }

    private static String report(HydrologyPipeline.Result a, HydrologyPipeline.Result b,
                                 double[] weight, String tag, int cx, int cz, int radius,
                                 long msA, long msB) {
        int n = a.nx(), cells = n * n;
        int[] la = counts(a), lb = counts(b);
        int changed = 0, newChannel = 0, lostChannel = 0;
        double wMin = Double.POSITIVE_INFINITY, wMax = 0, wSum = 0;
        int dry = 0, wet = 0, mid = 0;
        for (int k = 0; k < cells; k++) {
            wMin = Math.min(wMin, weight[k]);
            wMax = Math.max(wMax, weight[k]);
            wSum += weight[k];
            if (weight[k] < 0.7) dry++;
            else if (weight[k] > 1.3) wet++;
            else mid++;
            boolean ca = a.channel()[k] && !a.lake()[k];
            boolean cb = b.channel()[k] && !b.lake()[k];
            if (ca != cb) {
                changed++;
                if (cb) newChannel++;
                else lostChannel++;
            }
        }
        return String.format(Locale.ROOT,
                "arm=%s windowWU=%d,%d blockCenter=%d,%d radiusBlocks=%d%n"
                        + "uniform: channel=%d lake=%d wet=%d sea=%d elapsed=%dms%n"
                        + "spatial: channel=%d lake=%d wet=%d sea=%d elapsed=%dms%n"
                        + "channel cells changed=%d (gained=%d lost=%d)%n"
                        + "runoff factor: min=%.3f max=%.3f mean=%.3f  dry(<0.7)=%d mid=%d wet(>1.3)=%d%n",
                tag, cx, cz, cx, cz, radius,
                la[0], la[1], la[2], la[3], msA,
                lb[0], lb[1], lb[2], lb[3], msB,
                changed, newChannel, lostChannel,
                wMin, wMax, wSum / cells, dry, mid, wet);
    }

    private static int[] counts(HydrologyPipeline.Result r) {
        int channel = 0, lake = 0, wet = 0, sea = 0;
        for (int k = 0; k < r.nx() * r.nz(); k++) {
            if (r.sea()[k]) sea++;
            if (r.lake()[k]) lake++;
            else if (r.channel()[k] && r.waterSurfaceAt(k) > r.bed()[k]) channel++;
            if (r.lake()[k] || (r.channel()[k] && r.waterSurfaceAt(k) > r.bed()[k])) wet++;
        }
        return new int[]{channel, lake, wet, sea};
    }

    /** 三联图：uniform 水面 / spatial 水面 / 变化（红=新增河、蓝=消失河）。 */
    private static BufferedImage sheet(HydrologyPipeline.Result a, HydrologyPipeline.Result b,
                                       double seaLevel) {
        int n = a.nx();
        int scale = Math.max(2, Math.min(5, 900 / n));
        double[] y = new double[n * n];
        for (int k = 0; k < y.length; k++) y[k] = a.bed()[k];
        BufferedImage imgA = water(a, scale, seaLevel), imgB = water(b, scale, seaLevel);
        BufferedImage diff = ShRender.hillshade(y, n, scale, 2.0);
        for (int k = 0; k < y.length; k++) {
            boolean ca = a.channel()[k] && !a.lake()[k];
            boolean cb = b.channel()[k] && !b.lake()[k];
            if (ca == cb) continue;
            int x = k / n, z = k % n;
            blend(diff, x, z, scale, cb ? 0xD24A4A : 0x3A6FD8, 0.85f);
        }
        int w = n * scale, label = 26;
        BufferedImage out = new BufferedImage(w * 3, w + label, BufferedImage.TYPE_INT_RGB);
        Graphics2D gr = out.createGraphics();
        gr.setColor(new java.awt.Color(24, 24, 24));
        gr.fillRect(0, 0, out.getWidth(), out.getHeight());
        gr.drawImage(imgA, 0, 0, null);
        gr.drawImage(imgB, w, 0, null);
        gr.drawImage(diff, 2 * w, 0, null);
        gr.setFont(new Font("SansSerif", Font.BOLD, 14));
        gr.setColor(java.awt.Color.WHITE);
        gr.drawString("uniform runoff", 8, w + label - 8);
        gr.drawString("spatial (Budyko) runoff", w + 8, w + label - 8);
        gr.drawString("red=gained channel blue=lost", 2 * w + 8, w + label - 8);
        gr.dispose();
        return out;
    }

    private static BufferedImage water(HydrologyPipeline.Result r, int scale, double seaLevel) {
        int n = r.nx();
        double[] y = new double[n * n];
        float[] gate = new float[n * n];
        for (int k = 0; k < y.length; k++) {
            y[k] = r.bed()[k];
            boolean wet = r.lake()[k] || (r.channel()[k] && r.waterSurfaceAt(k) > r.bed()[k]);
            gate[k] = wet ? 1f : 0f;
        }
        return ShRender.waterPanel(y, gate, (float) seaLevel, n, scale, 0x3E8FBF);
    }

    private static void blend(BufferedImage img, int x, int z, int scale, int rgb, float a) {
        int br = (rgb >> 16) & 255, bg = (rgb >> 8) & 255, bb = rgb & 255;
        for (int sz = 0; sz < scale; sz++) for (int sx = 0; sx < scale; sx++) {
            int px = img.getRGB(x * scale + sx, z * scale + sz);
            int rr = (px >> 16) & 255, gg = (px >> 8) & 255, b2 = px & 255;
            img.setRGB(x * scale + sx, z * scale + sz,
                    (Math.round(rr + (br - rr) * a) << 16) | (Math.round(gg + (bg - gg) * a) << 8)
                            | Math.round(b2 + (bb - b2) * a));
        }
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "hydrology-runoff-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:hydrology-runoff", profile);
        return new ProcessContext(def);
    }
}
