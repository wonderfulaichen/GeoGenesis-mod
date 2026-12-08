package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * V2 海洋分量归因（2026-12-08）。
 *
 * <h2>为什么需要</h2>
 * <p>{@code coast8000} 图里海底出现两处可疑观感：宽而平的浅色带、沿板界的近直线。
 * 单看最终 {@code e} 无法判断它们来自哪一层：可能是
 * {@link CrustField#oceanLocalDelta} 的宽带岛链被
 * {@code MorphTerrainSampler} 的海床守护钉在上限，也可能是
 * {@code OceanFeatures} 的脊/弧软天花板，或仅仅是 V2 基底自身的陆架平台。</p>
 *
 * <p>本探针走<b>生产路径</b>（{@link MorphTerrainSampler#terrainComponents}），
 * 把最终 {@code e} 拆成基面 / 海洋局部分量 / 特征分量，并输出：
 * <ul>
 *   <li>平坦（疑似被守护钉死）点的数量、占比与主因分类；</li>
 *   <li>若干代表点的横向剖面 CSV（含板界距离，用于判断直边来自哪套几何）。</li>
 * </ul>
 * <p>只读诊断，不改变任何产出。</p>
 *
 * <h3>用法</h3>
 * <pre>
 *   gradlew runV2OceanComponentProbe [-PprobeArgs="&lt;span&gt; &lt;n&gt; &lt;cx&gt; &lt;cz&gt; [seed]"]
 * </pre>
 * <p>默认 span=8000wu、n=240、中心 (4520,9868)、与 {@code coast8000} 验收图同窗。</p>
 */
public final class V2OceanComponentProbe {
    /** 与 {@code V2EnvelopeLayoutProbe} 的默认 seed 一致。 */
    private static final long DEFAULT_SEED = 9_139_912_035_078_620_160L;
    /** 海床守护余量（e），必须与 {@code MorphTerrainSampler.SEABED_MARGIN} 同值。 */
    private static final double SEABED_MARGIN = 0.02;
    /** 判定「被钉在上限」的高度带（e）：守护上限 ≈ −SEABED_MARGIN。 */
    private static final double PIN_LO = -0.030;
    private static final double PIN_HI = -0.008;
    private static final Path OUT = Path.of("build/v2-ocean-diag");

    private V2OceanComponentProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        double span = args.length > 0 ? Double.parseDouble(args[0]) : 8000.0;
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 240;
        double cx = args.length > 2 ? Double.parseDouble(args[2]) : 4520.0;
        double cz = args.length > 3 ? Double.parseDouble(args[3]) : 9868.0;
        long seed = args.length > 4 ? Long.parseLong(args[4]) : DEFAULT_SEED;

        StringBuilder report = new StringBuilder();
        List<double[]> pinned = new ArrayList<>();
        int ocean = 0, land = 0, pinnedCount = 0, pinnedCrust = 0, pinnedFeat = 0;
        double[] eOcean = new double[n * n];

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            config.printSummary(seed);
            MorphTerrainSampler sampler = new MorphTerrainSampler(seed, params, HeightProfile.v2());
            TectonicField tectonic = new TectonicField(seed, params,
                    TectonicField.Parameters.V2_REFERENCE);

            report.append(String.format(Locale.ROOT,
                    "=== V2 海洋分量归因 seed=%d 窗口 %.0fwu @ (%.0f, %.0f) n=%d ===%n",
                    seed, span, cx, cz, n));
            report.append(String.format(Locale.ROOT,
                    "JVM: baseProvider=%s tectonicFeatures=%s%n",
                    System.getProperty("geogenesis.baseProvider", "<unset>"),
                    System.getProperty("geogenesis.tectonicFeatures", "<unset>")));

            int k = 0;
            long t0 = System.nanoTime();
            for (int j = 0; j < n; j++) {
                double z = cz - span * 0.5 + span * j / (n - 1);
                for (int i = 0; i < n; i++) {
                    double x = cx - span * 0.5 + span * i / (n - 1);
                    MorphTerrainSampler.TerrainComponents c = sampler.terrainComponents(x, z);
                    double e = c.finalE();
                    if (e >= 0.0) {
                        land++;
                        continue;
                    }
                    ocean++;
                    eOcean[k++] = e;
                    double w = Math.max(0.0, 1.0 - c.landWeight());
                    double base = c.base().eBase();
                    double crust = w > 1e-6 ? c.crustOceanLocalE() / w : 0.0;
                    double feat = w > 1e-6 ? c.oceanFeatureE() / w : 0.0;
                    double headroom = Math.max(0.0, -base - SEABED_MARGIN);
                    boolean pin = e > PIN_LO && e < PIN_HI && (crust + feat) > headroom + 0.04;
                    if (pin) {
                        pinnedCount++;
                        if (Math.abs(crust) >= Math.abs(feat)) pinnedCrust++;
                        else pinnedFeat++;
                        if (pinned.size() < 4096) {
                            pinned.add(new double[]{x, z, e, base, crust, feat, headroom,
                                    c.features() == null ? 0 : c.features().ridge,
                                    c.features() == null ? 0 : c.features().seamount,
                                    c.features() == null ? 0 : c.features().arc});
                        }
                    }
                }
            }
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            Arrays.sort(eOcean, 0, k);

            report.append(String.format(Locale.ROOT,
                    "[采样] 海洋 %d 点 / 陆地 %d 点 / %d ms%n", ocean, land, ms));
            report.append(String.format(Locale.ROOT,
                    "[平坦·疑似钉死] %d 点（占海洋 %.2f%%）  主因 crust %d / feature %d%n",
                    pinnedCount, ocean == 0 ? 0.0 : 100.0 * pinnedCount / ocean,
                    pinnedCrust, pinnedFeat));
            report.append(String.format(Locale.ROOT,
                    "[海洋 e 分位] p05=%.4f p25=%.4f p50=%.4f p75=%.4f p95=%.4f min=%.4f%n",
                    q(eOcean, k, 0.05), q(eOcean, k, 0.25), q(eOcean, k, 0.50),
                    q(eOcean, k, 0.75), q(eOcean, k, 0.95), k == 0 ? 0 : eOcean[0]));

            Files.createDirectories(OUT);
            writeProfiles(sampler, tectonic, pinned, report);
            Files.writeString(OUT.resolve("stats.txt"), report.toString());
        }
        System.out.print(report);
    }

    /** 选 x 分位上的三个代表点，各输出一条 ±1200wu 的横向剖面。 */
    private static void writeProfiles(MorphTerrainSampler sampler, TectonicField tectonic,
                                      List<double[]> pinned, StringBuilder report) throws Exception {
        if (pinned.isEmpty()) {
            report.append("[剖面] 无平坦点，跳过%n");
            return;
        }
        pinned.sort((a, b) -> Double.compare(a[0], b[0]));
        int[] picks = {pinned.size() / 4, pinned.size() / 2, (pinned.size() * 3) / 4};
        for (int p = 0; p < picks.length; p++) {
            double[] pick = pinned.get(Math.min(picks[p], pinned.size() - 1));
            double px = pick[0], pz = pick[1];
            StringBuilder csv = new StringBuilder(
                    "x\tz\te\tbase\tcrustLocal\tfeatureLocal\theadroom\trdge\tseamount\tarc"
                            + "\tdistRaw\tdistDiv\tdistConvDirect\n");
            for (double dx = -1200; dx <= 1200; dx += 20) {
                double x = px + dx;
                MorphTerrainSampler.TerrainComponents c = sampler.terrainComponents(x, pz);
                double w = Math.max(0.0, 1.0 - c.landWeight());
                double base = c.base().eBase();
                double crust = w > 1e-6 ? c.crustOceanLocalE() / w : 0.0;
                double feat = w > 1e-6 ? c.oceanFeatureE() / w : 0.0;
                TectonicField.Sample ts = tectonic.sample(x, pz);
                csv.append(String.format(Locale.ROOT,
                        "%.0f\t%.0f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.2f\t%.2f\t%.2f%n",
                        x, pz, c.finalE(), base, crust, feat,
                        Math.max(0.0, -base - SEABED_MARGIN),
                        c.features() == null ? 0 : c.features().ridge,
                        c.features() == null ? 0 : c.features().seamount,
                        c.features() == null ? 0 : c.features().arc,
                        ts.distRaw(), ts.distDiv(), ts.distConvDirect()));
            }
            Path file = OUT.resolve("profile-" + p + ".tsv");
            Files.writeString(file, csv.toString());
            report.append(String.format(Locale.ROOT,
                    "[剖面 %d] 中心 (%.0f, %.0f) e=%.4f base=%.4f crust=%.4f feat=%.4f → %s%n",
                    p, px, pz, pick[2], pick[3], pick[4], pick[5], file));
        }
    }

    private static double q(double[] sorted, int count, double p) {
        if (count == 0) return Double.NaN;
        int idx = (int) Math.round(p * (count - 1));
        return sorted[Math.max(0, Math.min(count - 1, idx))];
    }
}
