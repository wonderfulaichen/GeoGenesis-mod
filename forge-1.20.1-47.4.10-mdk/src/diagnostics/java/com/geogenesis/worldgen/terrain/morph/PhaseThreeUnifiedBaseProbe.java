package com.geogenesis.worldgen.terrain.morph;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.terrain.BackgroundReliefField;
import com.geogenesis.worldgen.terrain.CrustField;
import com.geogenesis.worldgen.terrain.CrustPropertyField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.UnifiedBaseField;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.BufferedInputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;

/** Production-path phase-three height and unified-base diagnostic. */
public final class PhaseThreeUnifiedBaseProbe {
    private static final long SEED = 9139912035078620160L;
    private static final int DEFAULT_SIZE = 1401;
    private static final double ORIGIN_X = -3642.5;
    private static final double ORIGIN_Z = -3365.5;
    private static final double STEP_BLOCKS = 5.0;
    private static final Path DEFAULT_BASELINE = Path.of("build/phase3-baseline-schema168/p1-cell-heights.f64be");

    private static Path confinedPath(String value, String allowedDirectory) throws Exception {
        Path relative = Path.of(value);
        if (relative.isAbsolute()) {
            throw new IllegalArgumentException("absolute paths are not allowed: " + value);
        }
        for (Path part : relative) {
            if ("..".equals(part.toString())) {
                throw new IllegalArgumentException("parent traversal is not allowed: " + value);
            }
        }
        Path projectRoot = Path.of("").toAbsolutePath().normalize();
        Path realProjectRoot = projectRoot.toRealPath();
        Path allowedRoot = projectRoot.resolve(allowedDirectory).normalize();
        Path candidate = projectRoot.resolve(relative).normalize();
        if (!candidate.startsWith(allowedRoot)) {
            throw new IllegalArgumentException("path must stay under " + allowedDirectory + ": " + value);
        }

        Path realAllowedRoot = allowedRoot.toRealPath();
        Path expectedAllowedRoot = realProjectRoot.resolve(allowedDirectory).normalize();
        if (!realAllowedRoot.equals(expectedAllowedRoot)) {
            throw new IllegalArgumentException("allowed directory resolves outside project: " + allowedDirectory);
        }
        Path existing = candidate;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        if (existing == null || !existing.toRealPath().startsWith(realAllowedRoot)) {
            throw new IllegalArgumentException("path resolves outside " + allowedDirectory + ": " + value);
        }
        return candidate;
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        if (args.length > 0 && "base-stats".equals(args[0])) {
            int statsSize = args.length > 1 ? Integer.parseInt(args[1]) : 1024;
            double targetLandPct = args.length > 2 ? Double.parseDouble(args[2]) : 31.5;
            printBaseDistribution(statsSize, targetLandPct, loadParams(Path.of("tools/p1-frozen-input.toml")));
            return;
        }
        if (args.length > 0 && "calibrate".equals(args[0])) {
            int calibrationSize = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_SIZE;
            Path baseline = confinedPath(args.length > 2 ? args[2] : DEFAULT_BASELINE.toString(), "build");
            Path config = confinedPath(args.length > 3 ? args[3] : "tools/p1-frozen-input.toml", "tools");
            TerrainParams params = loadParams(config);
            double targetLandPct = baselineLandPct(baseline, calibrationSize, params);
            calibrateProductionWindow(calibrationSize, targetLandPct, params);
            return;
        }
        int size = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_SIZE;
        Path out = confinedPath(args.length > 1 ? args[1] : "build/phase3-unified-base", "build");
        Path baseline = confinedPath(args.length > 2 ? args[2] : DEFAULT_BASELINE.toString(), "build");
        Path config = confinedPath(args.length > 3 ? args[3] : "tools/p1-frozen-input.toml", "tools");
        Files.createDirectories(out);
        TerrainParams params = loadParams(config);
        MorphTerrainSampler terrain = new MorphTerrainSampler(SEED, params, -64, 320);
        validateDeterminism(terrain);
        render(terrain, params, baseline, out, size);
        System.out.println("output=" + out.toAbsolutePath());
    }

    private static double baselineLandPct(Path baseline, int size, TerrainParams params) throws Exception {
        if (!Files.exists(baseline)) throw new IllegalArgumentException("baseline missing: " + baseline);
        long land = 0;
        long total = (long) size * size;
        var curve = new com.geogenesis.worldgen.terrain.HeightCurve(params, params.minY(), params.maxY());
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(baseline)))) {
            for (long i = 0; i < total; i++) {
                if (curve.eFromHeightF(in.readDouble()) > 0.0) land++;
            }
            if (in.read() != -1) throw new IllegalStateException("baseline has extra samples");
        }
        return 100.0 * land / total;
    }

    private static TerrainParams loadParams(Path config) throws Exception {
        if (!Files.exists(config)) return TerrainParams.defaults();
        try (CommentedFileConfig cfg = CommentedFileConfig.of(config, TomlFormat.instance())) {
            cfg.load();
            GeoGenesisConfig.SPEC.setConfig(cfg);
            return GeoGenesisConfig.INSTANCE.buildParams();
        }
    }

    private static void printBaseDistribution(int size, double targetLandPct, TerrainParams params) {
        BackgroundReliefField relief = new BackgroundReliefField(SEED);
        CrustPropertyField crust = new CrustPropertyField(SEED, params);
        double[] sorted = new double[size * size];
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        double sum = 0.0;
        int at = 0;
        for (int y = 0; y < size; y++) {
            double z = ORIGIN_Z + y * 5.0;
            for (int x = 0; x < size; x++) {
                double wx = ORIGIN_X + x * 5.0;

                CrustPropertyField.Sample p = crust.sample(wx, z);
                double h0 = relief.sample(wx, z);
                double buoyancy = p.thickness() * (0.95 - p.density());
                double base = buoyancy * 3.0 + h0;
                sorted[at++] = base;
                min = Math.min(min, base);
                max = Math.max(max, base);
                sum += base;
            }
        }
        java.util.Arrays.sort(sorted);
        double baseShift = percentile(sorted, 1.0 - targetLandPct / 100.0);
        System.out.printf(Locale.ROOT,
                "samples=%d targetLandPct=%.3f%%%nbase min=%.6f p10=%.6f p25=%.6f p32=%.6f median=%.6f p75=%.6f p90=%.6f max=%.6f mean=%.6f%n",
                sorted.length, targetLandPct, min, percentile(sorted, 0.10), percentile(sorted, 0.25),
                percentile(sorted, 0.32), percentile(sorted, 0.50), percentile(sorted, 0.75),
                percentile(sorted, 0.90), max, sum / sorted.length);
        System.out.printf(Locale.ROOT, "baseShiftForTargetPct=%.6f buoyancySeaLevel=%.6f ePerBuoyancy=%.3f%n",
                baseShift, baseShift / 3.0, 3.0);
    }

    private static void calibrateProductionWindow(int size, double targetLandPct, TerrainParams params) {
        MorphTerrainSampler terrain = new MorphTerrainSampler(SEED, params, -64, 320);
        double[] samples = new double[size * size];
        int at = 0;
        for (int y = 0; y < size; y++) {
            double z = ORIGIN_Z + y * STEP_BLOCKS;
            for (int x = 0; x < size; x++) {
                double wx = ORIGIN_X + x * STEP_BLOCKS;
                samples[at++] = terrain.sampleE(wx, z);
            }
            if (y % 100 == 0) System.out.println("calibrationRow=" + y + "/" + size);
        }
        double low = -0.5;
        double high = 0.5;
        for (int i = 0; i < 48; i++) {
            double threshold = (low + high) * 0.5;
            long count = 0;
            for (double sample : samples) {
                if (sample > threshold) count++;
            }
            double landPct = 100.0 * count / samples.length;
            if (landPct > targetLandPct) low = threshold;
            else high = threshold;
        }
        double currentSeaLevel = CrustField.UNIFIED_BUOYANCY_SEA_LEVEL;
        System.out.printf(Locale.ROOT,
                "targetLandPct=%.3f%%%ncurrentLandPct=%.3f%%%nfinalEThreshold=%.8f%n"
                        + "currentBuoyancySeaLevel=%.8f%ncalibratedBuoyancySeaLevel=%.8f%n",
                targetLandPct, landPercent(samples, 0.0), high,
                currentSeaLevel, currentSeaLevel + high / CrustField.UNIFIED_E_PER_BUOYANCY);
    }

    private static double landPercent(double[] samples, double threshold) {
        long land = 0;
        for (double sample : samples) if (sample > threshold) land++;
        return 100.0 * land / samples.length;
    }

    private static double percentile(double[] sorted, double q) {
        int index = (int) Math.round(q * (sorted.length - 1));
        return sorted[index];
    }

    private static void validateDeterminism(MorphTerrainSampler terrain) {
        for (double[] point : new double[][]{{0.0, 0.0}, {-2100.0, 350.0}, {8800.0, -12500.0}}) {
            long first = Double.doubleToRawLongBits(terrain.sampleE(point[0], point[1]));
            long second = Double.doubleToRawLongBits(terrain.sampleE(point[0], point[1]));
            if (first != second) throw new AssertionError("non-deterministic sample at " + point[0] + "," + point[1]);
        }
    }

    private static void render(MorphTerrainSampler terrain, TerrainParams params,
                               Path baseline, Path out, int size) throws Exception {
        BufferedImage overview = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage baseImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage h0Image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage crustImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage continentalImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage thicknessImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage densityImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage diffImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage biomeImage = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        double[][] finalE = new double[size][size];
        double[][] diff = new double[size][size];
        double[] previousRowE = new double[size];
        double[] previousRowOldE = new double[size];
        java.util.Arrays.fill(previousRowE, Double.NaN);
        java.util.Arrays.fill(previousRowOldE, Double.NaN);
        Stats stats = new Stats();

        var inverseCurve = new com.geogenesis.worldgen.terrain.HeightCurve(
                params, params.minY(), params.maxY());
        try (DataInputStream in = Files.exists(baseline)
                ? new DataInputStream(new BufferedInputStream(Files.newInputStream(baseline))) : null) {
            for (int y = 0; y < size; y++) {
                double z = ORIGIN_Z + y * STEP_BLOCKS;
                double previousE = Double.NaN;
                double previousOldE = Double.NaN;
                for (int x = 0; x < size; x++) {
                    double wx = ORIGIN_X + x * STEP_BLOCKS;
                    MorphTerrainSampler.TerrainComponents c = terrain.terrainComponents(wx, z);
                    CrustPropertyField.Sample p = c.base().properties();
                    UnifiedBaseField.Sample b = c.base();
                    double e = c.finalE();
                    finalE[y][x] = e;
                    double oldHeight = in == null ? Double.NaN : in.readDouble();
                    double oldE = in == null ? 0.0 : inverseCurve.eFromHeightF(oldHeight);
                    diff[y][x] = in == null ? 0.0 : e - oldE;
                    stats.add(e, oldE, oldHeight, diff[y][x], previousE, previousOldE,
                            previousRowE[x], previousRowOldE[x], wx, z, p, b, c);
                    previousE = e;
                    previousOldE = oldE;
                    previousRowE[x] = e;
                    previousRowOldE[x] = oldE;
                    overview.setRGB(x, y, terrainColor(e));
                    baseImage.setRGB(x, y, signedColor(b.eBase(), 0.55));
                    h0Image.setRGB(x, y, signedColor(b.backgroundE(), 0.08));
                    crustImage.setRGB(x, y, signedColor(b.crustE(), 0.8));
                    continentalImage.setRGB(x, y, gray(p.continental01()));
                    thicknessImage.setRGB(x, y, gray(scale(p.thickness(), 0.2, 0.72)));
                    densityImage.setRGB(x, y, gray(scale(p.density(), 0.48, 0.92)));
                    if (e < 0.0) {
                        biomeImage.setRGB(x, y, 0x173B55);
                    } else {
                        biomeImage.setRGB(x, y, 0x689447);
                    }
                    if (in != null) diffImage.setRGB(x, y, diffColor(diff[y][x]));
                }
                if (y % 100 == 0) System.out.println("row=" + y + "/" + size);
            }
        }
        shade(overview, finalE, size);
        shadeDiff(diffImage, diff, size);
        write(overview, out.resolve("phase3-world-overview.png"));
        write(baseImage, out.resolve("unified-base.png"));
        write(h0Image, out.resolve("background-h0.png"));
        write(crustImage, out.resolve("isostatic-crust-e.png"));
        write(continentalImage, out.resolve("crust-continentality.png"));
        write(thicknessImage, out.resolve("crust-thickness.png"));
        write(densityImage, out.resolve("crust-density.png"));
        write(biomeImage, out.resolve("land-sea-mask.png"));
        if (inBaselinePresent(baseline)) write(diffImage, out.resolve("phase3-vs-schema168-diff.png"));
        String report = stats.report(size, baseline, params);
        Files.writeString(out.resolve("report.txt"), report);
        System.out.print(report);
    }

    private static boolean inBaselinePresent(Path baseline) {
        return Files.exists(baseline);
    }

    private static int terrainColor(double e) {
        if (e < -0.30) return 0x0E2B4A;
        if (e < -0.12) return 0x1B4E79;
        if (e < -0.02) return 0x4A8FC0;
        if (e < 0.0) return 0x87C4DC;
        if (e < 0.08) return 0x4C8B3F;
        if (e < 0.25) return 0x7FA84A;
        if (e < 0.50) return 0xBCA76A;
        return 0xE8E4DC;
    }

    private static int signedColor(double value, double limit) {
        double t = Math.max(-1.0, Math.min(1.0, value / limit));
        int red = (int) Math.round(255.0 * Math.max(0.0, t));
        int blue = (int) Math.round(255.0 * Math.max(0.0, -t));
        int neutral = (int) Math.round(28.0 + 70.0 * (1.0 - Math.abs(t)));
        return new Color(red, neutral, blue).getRGB();
    }

    private static int diffColor(double value) {
        return signedColor(value, 0.35);
    }

    private static int gray(double value) {
        int c = (int) Math.round(255.0 * Math.max(0.0, Math.min(1.0, value)));
        return (c << 16) | (c << 8) | c;
    }

    private static double scale(double v, double lo, double hi) {
        return (v - lo) / (hi - lo);
    }

    private static void shade(BufferedImage image, double[][] e, int size) {
        for (int y = 1; y < size - 1; y++) {
            for (int x = 1; x < size - 1; x++) {
                if (e[y][x] <= 0.0) continue;
                double gx = (e[y][x + 1] - e[y][x - 1]) * 236.0 / (2.0 * STEP_BLOCKS);
                double gz = (e[y + 1][x] - e[y - 1][x]) * 236.0 / (2.0 * STEP_BLOCKS);
                double light = 0.55 + 0.75 * Math.max(0.0,
                        (-gx * 0.5 - gz * 0.5 + 0.7071) / Math.sqrt(gx * gx + gz * gz + 1.0));
                image.setRGB(x, y, multiply(image.getRGB(x, y), light));
            }
        }
    }

    private static void shadeDiff(BufferedImage image, double[][] values, int size) {
        for (int y = 1; y < size - 1; y++) {
            for (int x = 1; x < size - 1; x++) {
                double dx = values[y][x + 1] - values[y][x - 1];
                double dz = values[y + 1][x] - values[y - 1][x];
                if (Math.abs(dx) + Math.abs(dz) > 0.02) {
                    image.setRGB(x, y, multiply(image.getRGB(x, y), 1.12));
                }
            }
        }
    }

    private static int multiply(int rgb, double scale) {
        int r = Math.min(255, (int) (((rgb >>> 16) & 255) * scale));
        int g = Math.min(255, (int) (((rgb >>> 8) & 255) * scale));
        int b = Math.min(255, (int) ((rgb & 255) * scale));
        return (r << 16) | (g << 8) | b;
    }

    private static void write(BufferedImage image, Path path) throws Exception {
        ImageIO.write(image, "png", path.toFile());
    }

    private static final class Stats {
        private long land;
        private long finite;
        private long oldLand;
        private double min = Double.POSITIVE_INFINITY;
        private double max = Double.NEGATIVE_INFINITY;
        private double diffMin = Double.POSITIVE_INFINITY;
        private double diffMax = Double.NEGATIVE_INFINITY;
        private double diffAbsSum;
        private double diffAbsMax;
        private double h0Min = Double.POSITIVE_INFINITY;
        private double h0Max = Double.NEGATIVE_INFINITY;
        private double crustMin = Double.POSITIVE_INFINITY;
        private double crustMax = Double.NEGATIVE_INFINITY;
        private double thicknessMin = Double.POSITIVE_INFINITY;
        private double thicknessMax = Double.NEGATIVE_INFINITY;
        private double densityMin = Double.POSITIVE_INFINITY;
        private double densityMax = Double.NEGATIVE_INFINITY;
        private double baselineHeightMin = Double.POSITIVE_INFINITY;
        private double baselineHeightMax = Double.NEGATIVE_INFINITY;
        private double baselineEMin = Double.POSITIVE_INFINITY;
        private double baselineEMax = Double.NEGATIVE_INFINITY;
        private double maxDiffWx;
        private double maxDiffWz;
        private double maxDiffCurrentE;
        private double maxDiffBaselineE;
        private double maxAdjacentXStep = 0.0;
        private double maxAdjacentZStep = 0.0;
        private double maxBaselineAdjacentXStep = 0.0;
        private double maxBaselineAdjacentZStep = 0.0;
        private double currentXStepX;
        private double currentXStepZ;
        private double currentZStepX;
        private double currentZStepZ;
        private double baselineXStepX;
        private double baselineXStepZ;
        private double baselineZStepX;
        private double baselineZStepZ;

        void add(double e, double oldE, double oldHeight, double delta,
                 double previousE, double previousOldE, double previousRowE,
                 double previousRowOldE, double wx, double wz,
                 CrustPropertyField.Sample p, UnifiedBaseField.Sample b,
                 MorphTerrainSampler.TerrainComponents c) {
            if (!Double.isFinite(e) || !Double.isFinite(b.eBase())) {
                throw new IllegalStateException("non-finite terrain/base sample");
            }
            finite++;
            if (e > 0.0) land++;
            if (oldE > 0.0) oldLand++;
            min = Math.min(min, e);
            max = Math.max(max, e);
            h0Min = Math.min(h0Min, b.backgroundE());
            h0Max = Math.max(h0Max, b.backgroundE());
            crustMin = Math.min(crustMin, b.crustE());
            crustMax = Math.max(crustMax, b.crustE());
            thicknessMin = Math.min(thicknessMin, p.thickness());
            thicknessMax = Math.max(thicknessMax, p.thickness());
            densityMin = Math.min(densityMin, p.density());
            densityMax = Math.max(densityMax, p.density());
            if (Double.isFinite(oldHeight)) {
                baselineHeightMin = Math.min(baselineHeightMin, oldHeight);
                baselineHeightMax = Math.max(baselineHeightMax, oldHeight);
                baselineEMin = Math.min(baselineEMin, oldE);
                baselineEMax = Math.max(baselineEMax, oldE);
                diffMin = Math.min(diffMin, delta);
                diffMax = Math.max(diffMax, delta);
                diffAbsSum += Math.abs(delta);
                if (Math.abs(delta) > diffAbsMax) {
                    diffAbsMax = Math.abs(delta);
                    maxDiffWx = wx;
                    maxDiffWz = wz;
                    maxDiffCurrentE = e;
                    maxDiffBaselineE = oldE;
                }
            }
            if (Double.isFinite(previousE)) {
                double step = Math.abs(e - previousE);
                if (step > maxAdjacentXStep) {
                    maxAdjacentXStep = step;
                    currentXStepX = wx;
                    currentXStepZ = wz;
                }
            }
            if (Double.isFinite(previousRowE)) {
                double step = Math.abs(e - previousRowE);
                if (step > maxAdjacentZStep) {
                    maxAdjacentZStep = step;
                    currentZStepX = wx;
                    currentZStepZ = wz;
                }
            }
            if (Double.isFinite(previousOldE)) {
                double step = Math.abs(oldE - previousOldE);
                if (step > maxBaselineAdjacentXStep) {
                    maxBaselineAdjacentXStep = step;
                    baselineXStepX = wx;
                    baselineXStepZ = wz;
                }
            }
            if (Double.isFinite(previousRowOldE)) {
                double step = Math.abs(oldE - previousRowOldE);
                if (step > maxBaselineAdjacentZStep) {
                    maxBaselineAdjacentZStep = step;
                    baselineZStepX = wx;
                    baselineZStepZ = wz;
                }
            }
            if (c.base().properties().continental01() < 0.0 || p.age01() < 0.0) {
                throw new IllegalStateException("crust property out of bounds");
            }
        }

        String report(int size, Path baseline, TerrainParams params) {
            long total = (long) size * size;
            double meanAbs = diffAbsSum / Math.max(1L, total);
            return String.format(Locale.ROOT,
                    "seed=%d%nsize=%d%noriginWu=%.1f,%.1f%nstepWu=%.1f%nconfig=tools/p1-frozen-input.toml%n"
                            + "heightParams=sea:%d minY:%d maxY:%d peakFraction:%.3f verticalScale:%.3f%n"
                            + "baseline=%s%nsamples=%d%nfinalE=[%.6f, %.6f]%nlandPct=%.3f%%%n"
                            + "baselineLandPct=%.3f%%%nH0=[%.6f, %.6f]%n"
                            + "crustE=[%.6f, %.6f]%nthickness=[%.6f, %.6f]%n"
                            + "density=[%.6f, %.6f]%n"
                            + "baselineHeightY=[%.6f, %.6f]%nbaselineE=[%.6f, %.6f]%n"
                            + "diffE=[%.6f, %.6f]%nmeanAbsDiffE=%.6f%nmaxAbsDiffE=%.6f%n"
                            + "maxAbsDiffAtWu=%.1f,%.1f currentE=%.6f baselineE=%.6f%n"
                            + "maxAdjacentXStepE=%.6f at %.1f,%.1f%n"
                            + "maxAdjacentZStepE=%.6f at %.1f,%.1f%n"
                            + "baselineMaxAdjacentXStepE=%.6f at %.1f,%.1f%n"
                            + "baselineMaxAdjacentZStepE=%.6f at %.1f,%.1f%n",
                    SEED, size, ORIGIN_X, ORIGIN_Z, STEP_BLOCKS,
                    params.seaLevel(), params.minY(), params.maxY(),
                    params.peakHeightFraction(), params.verticalScale(), baseline.toAbsolutePath(),
                    finite, min, max, 100.0 * land / total, 100.0 * oldLand / total,
                    h0Min, h0Max, crustMin, crustMax, thicknessMin, thicknessMax,
                    densityMin, densityMax, baselineHeightMin, baselineHeightMax,
                    baselineEMin, baselineEMax, diffMin, diffMax, meanAbs, diffAbsMax,
                    maxDiffWx, maxDiffWz, maxDiffCurrentE, maxDiffBaselineE,
                    maxAdjacentXStep, currentXStepX, currentXStepZ,
                    maxAdjacentZStep, currentZStepX, currentZStepZ,
                    maxBaselineAdjacentXStep, baselineXStepX, baselineXStepZ,
                    maxBaselineAdjacentZStep, baselineZStepX, baselineZStepZ);
        }
    }

    private PhaseThreeUnifiedBaseProbe() { }
}
