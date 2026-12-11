package com.geogenesis.worldgen.surface;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.RockType;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;

/**
 * S2.1 风化材料场探针：检查材料范围/粒度闭合/分岩性统计，并输出材质图。
 * 不写高度、不触发侵蚀；只读 {@link BaseWorldSampler#sample}。
 *
 * <p>用法：{@code gradlew runWeatheringFieldProbe -PprobeArgs="sizeWu cx cz [profile] [tag]"}；
 * 输出固定目录 {@code build/weathering/}。</p>
 */
public final class WeatheringFieldProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int size = a.length >= 1 ? Integer.parseInt(a[0]) : 96;
        double cx = a.length >= 2 ? Double.parseDouble(a[1]) : 45000;
        double cz = a.length >= 3 ? Double.parseDouble(a[2]) : -4100;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 5 ? a[4]
                : "size" + size + "-" + (int) cx + "-" + (int) cz);
        HeightProfile profile = HeightProfile.fromId(profileId);

        var failures = new StringBuilder();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            BaseWorldSampler sampler = new BaseWorldSampler(SEED, config.params(), profile,
                    BaseWorldConfigAdapter.snapshot());
            File out = ProbePaths.outputDir("build/weathering");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            summary(sampler, out, size, cx, cz, profileId, failures);
        }
        if (!failures.isEmpty()) {
            System.out.println("S2.1 WEATHERING FAIL: " + failures);
            System.exit(1);
        }
        System.out.println("S2.1 WEATHERING PASS");
    }

    private static void summary(BaseWorldSampler sampler, File out, int size, double cx, double cz,
                                String profile, StringBuilder failures) throws IOException {
        int n = size;
        double[][] reg = new double[n][n];
        double[][] sand = new double[n][n];
        double[][] solute = new double[n][n];
        boolean[][] land = new boolean[n][n];
        long[] rockCount = new long[RockType.values().length];
        double[] rockReg = new double[RockType.values().length];
        double landCount = 0, regSum = 0, sandSum = 0, siltSum = 0, claySum = 0, gravelSum = 0;
        double regMax = 0, soluteMax = 0, tempSum = 0, humSum = 0, precipSum = 0;
        int zeroReg = 0;

        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            double x = cx - size / 2.0 + i, z = cz - size / 2.0 + j;
            BaseColumn c = sampler.sample(x, z);
            SurfaceMaterial m = c.material;
            if (m == null) {
                failures.append("null material at ").append(x).append(',').append(z).append("; ");
                continue;
            }
            if (!Double.isFinite(m.regolithBlocks()) || !Double.isFinite(m.sand())
                    || !Double.isFinite(m.silt()) || !Double.isFinite(m.clay())
                    || !Double.isFinite(m.gravel()) || !Double.isFinite(m.solutePotential())) {
                failures.append("nonfinite material at ").append(x).append(',').append(z).append("; ");
            }
            if (m.regolithBlocks() > 0.0 && Math.abs(m.fractionSum() - 1.0) > 1e-6) {
                failures.append("fraction sum ").append(m.fractionSum())
                        .append(" at ").append(x).append(',').append(z).append("; ");
            }
            if (m.regolithBlocks() < 0.0 || m.regolithBlocks() > 9.0) {
                failures.append("regolith range ").append(m.regolithBlocks()).append("; ");
            }
            if (m.solutePotential() < 0.0 || m.solutePotential() > 0.81) {
                failures.append("solute range ").append(m.solutePotential()).append("; ");
            }
            land[j][i] = c.e > 0.0;
            reg[j][i] = m.regolithBlocks();
            sand[j][i] = m.sand();
            solute[j][i] = m.solutePotential();
            if (c.e > 0.0) {
                landCount++;
                regSum += m.regolithBlocks();
                tempSum += c.temperature; humSum += c.humidity; precipSum += c.precipitation;
                sandSum += m.sand(); siltSum += m.silt();
                claySum += m.clay(); gravelSum += m.gravel();
                regMax = Math.max(regMax, m.regolithBlocks());
                soluteMax = Math.max(soluteMax, m.solutePotential());
                if (m.regolithBlocks() <= 0.0) zeroReg++;
                int r = Math.max(0, Math.min(rockCount.length - 1, c.rockTypeId));
                rockCount[r]++;
                rockReg[r] += m.regolithBlocks();
            } else if (m.regolithBlocks() != 0.0) {
                failures.append("ocean regolith at ").append(x).append(',').append(z).append("; ");
            }
        }

        StringBuilder s = new StringBuilder();
        s.append("=== S2.1 weathering material ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz).append('\n')
                .append(String.format(Locale.ROOT,
                        "land=%d (%.1f%%) regolith mean=%.3f max=%.3f zero=%d (%.1f%%)%n",
                        (long) landCount, 100.0 * landCount / (n * n), regSum / Math.max(1, landCount),
                        regMax, zeroReg, 100.0 * zeroReg / Math.max(1, landCount)))
                .append(String.format(Locale.ROOT,
                        "climate temp/hum/precip means = %.3f / %.3f / %.3f%n",
                        tempSum / Math.max(1, landCount), humSum / Math.max(1, landCount),
                        precipSum / Math.max(1, landCount)))
                .append(String.format(Locale.ROOT,
                        "grain sand/silt/clay/gravel = %.3f / %.3f / %.3f / %.3f%n",
                        sandSum / Math.max(1, landCount), siltSum / Math.max(1, landCount),
                        claySum / Math.max(1, landCount), gravelSum / Math.max(1, landCount)))
                .append(String.format(Locale.ROOT, "solute max=%.3f%n", soluteMax));
        RockType[] rocks = RockType.values();
        for (int i = 0; i < rocks.length; i++) {
            if (rockCount[i] == 0) continue;
            s.append(String.format(Locale.ROOT, "  %-9s n=%d meanReg=%.3f%n",
                    rocks[i], rockCount[i], rockReg[i] / rockCount[i]));
        }
        s.append("failures=").append(failures.length() == 0 ? 0 : failures.toString().split(";").length).append('\n');
        Files.writeString(out.toPath().resolve("summary.txt"), s.toString());
        System.out.print(s);

        // 色标按首版实测上限收紧；regolith 1 块、sand 0.7、solute 0.2。
        writePng(out, "regolith.png", reg, land, 1.0, 0);
        writePng(out, "sand.png", sand, land, 0.7, 1);
        writePng(out, "solute.png", solute, land, 0.2, 2);
    }

    private static void writePng(File out, String name, double[][] v, boolean[][] land,
                                 double max, int mode) throws IOException {
        int n = v.length;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            int rgb;
            if (!land[j][i]) {
                rgb = (20 << 16) | (50 << 8) | 90;
            } else {
                double t = Math.min(1.0, Math.max(0.0, v[j][i] / max));
                int c = (int) (255 * t);
                rgb = switch (mode) {
                    case 1 -> (c << 16) | ((255 - c) << 8) | 60;
                    case 2 -> (c << 16) | 20 | (20 << 8);
                    default -> (c << 16) | (c << 8) | c;
                };
            }
            img.setRGB(i, j, rgb);
        }
        ImageIO.write(img, "png", new File(out, name));
    }
}
