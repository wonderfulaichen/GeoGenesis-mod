package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/** Contracts for the pure-Java unified base-elevation candidate and its zero contour. */
public final class V2BaseHeightContractCheck {
    private static final long SEED = 0x626173654845L;
    private static final double SPACING = 3_200.0;

    private V2BaseHeightContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2BaseHeightField field = new V2BaseHeightField();
        Point[] points = points();
        Map<Point, long[]> expected = capture(field, points);
        assertSame(expected, capture(field, points));
        assertSame(expected, capture(field, reversed(points)));
        assertSame(expected, capture(field, shuffled(points)));
        assertSame(expected, captureParallel(field, points));
        checkWindowSplit(field);
        checkRanges(field, points);
        checkChannels(field, points);
        checkContinuity(field);
        checkPlateBoundaryContinuity(field);
        checkZeroContourCases();
        checkPlateQueriesDoNotAffectField(field, points);
        checkPreviewOutput(field);
        checkUnsafeInputs(field);
        System.out.printf("V2BaseHeightContractCheck PASS samples=%d fingerprint=%016x%n",
                points.length, fingerprint(expected, points));
    }

    private static Point[] points() {
        Point[] result = new Point[1_024];
        SplittableRandom random = new SplittableRandom(0x72656c696566L);
        for (int i = 0; i < result.length; i++) {
            result[i] = new Point(random.nextDouble(-3.0e7, 3.0e7), random.nextDouble(-3.0e7, 3.0e7));
        }
        result[0] = new Point(-1.0e12 - 0.25, 7.0e12 + 0.75);
        result[1] = new Point(-0.0001, 0.0001);
        result[2] = new Point(-SPACING, SPACING);
        result[3] = new Point(0.0, 0.0);
        return result;
    }

    private static Map<Point, long[]> capture(V2BaseHeightField field, Point[] points) {
        Map<Point, long[]> result = new HashMap<>();
        for (Point point : points) result.put(point, bits(field.sample(SEED, point.x(), point.z())));
        return result;
    }

    private static Map<Point, long[]> captureParallel(V2BaseHeightField field, Point[] points) {
        long[][] values = new long[points.length][];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            values[i] = bits(field.sample(SEED, point.x(), point.z()));
        });
        Map<Point, long[]> result = new HashMap<>();
        for (int i = 0; i < points.length; i++) result.put(points[i], values[i]);
        return result;
    }

    private static long[] bits(V2BaseHeightField.Sample sample) {
        return new long[]{Double.doubleToRawLongBits(sample.continental01()),
                Double.doubleToRawLongBits(sample.maturityProxy01()),
                Double.doubleToRawLongBits(sample.thicknessIndex()),
                Double.doubleToRawLongBits(sample.densityIndex()),
                Double.doubleToRawLongBits(sample.buoyancyIndex()),
                Double.doubleToRawLongBits(sample.crustE()),
                Double.doubleToRawLongBits(sample.backgroundE()),
                Double.doubleToRawLongBits(sample.baseE())};
    }

    private static void assertSame(Map<Point, long[]> expected, Map<Point, long[]> actual) {
        if (!expected.keySet().equals(actual.keySet())) throw new AssertionError("sample coordinates changed");
        for (Point point : expected.keySet()) {
            if (!Arrays.equals(expected.get(point), actual.get(point))) {
                throw new AssertionError("base elevation depends on sample order or execution at " + point);
            }
        }
    }

    private static void checkWindowSplit(V2BaseHeightField field) {
        int width = 89;
        int height = 73;
        double originX = -15_900.25;
        double originZ = 8_730.5;
        double step = 91.75;
        long[][] whole = sampleWindow(field, originX, originZ, width, height, step);
        long[][] splitX = new long[whole.length][];
        long[][] splitZ = new long[whole.length][];
        fillWindow(field, splitX, width, originX, originZ, 0, 0, 37, height, step);
        fillWindow(field, splitX, width, originX, originZ, 37, 0, width - 37, height, step);
        fillWindow(field, splitZ, width, originX, originZ, 0, 0, width, 29, step);
        fillWindow(field, splitZ, width, originX, originZ, 0, 29, width, height - 29, step);
        if (!Arrays.deepEquals(whole, splitX) || !Arrays.deepEquals(whole, splitZ)) {
            throw new AssertionError("base elevation changed when the sampled window was split");
        }
    }

    private static long[][] sampleWindow(V2BaseHeightField field, double originX, double originZ,
                                         int width, int height, double step) {
        long[][] result = new long[width * height][];
        fillWindow(field, result, width, originX, originZ, 0, 0, width, height, step);
        return result;
    }

    private static void fillWindow(V2BaseHeightField field, long[][] result, int fullWidth,
                                   double originX, double originZ, int x0, int z0,
                                   int width, int height, double step) {
        for (int z = z0; z < z0 + height; z++) {
            for (int x = x0; x < x0 + width; x++) {
                result[z * fullWidth + x] = bits(field.sample(SEED,
                        originX + x * step, originZ + z * step));
            }
        }
    }

    private static void checkRanges(V2BaseHeightField field, Point[] points) {
        V2BaseHeightField.Parameters p = field.parameters();
        V2BackgroundReliefField.Parameters b = field.backgroundField().parameters();
        double buoyancyMin = V2CrustField.MIN_THICKNESS * (p.mantleDensityIndex() - V2CrustField.MAX_DENSITY);
        double buoyancyMax = V2CrustField.MAX_THICKNESS * (p.mantleDensityIndex() - V2CrustField.MIN_DENSITY);
        double crustMin = (buoyancyMin - p.buoyancyReference()) * p.ePerBuoyancy();
        double crustMax = (buoyancyMax - p.buoyancyReference()) * p.ePerBuoyancy();
        if (!(buoyancyMin >= 0.0) || !(crustMax - crustMin <= 1.0)) {
            throw new AssertionError("base-height parameters exceed their bounded candidate contract");
        }
        for (Point point : points) {
            V2BaseHeightField.Sample sample = field.sample(SEED, point.x(), point.z());
            for (long bits : bits(sample)) {
                if (!Double.isFinite(Double.longBitsToDouble(bits))) throw new AssertionError("non-finite base elevation sample");
            }
            requireBetween(sample.continental01(), 0.0, 1.0, "continental01");
            requireBetween(sample.maturityProxy01(), 0.0, 1.0, "maturityProxy01");
            requireBetween(sample.thicknessIndex(), V2CrustField.MIN_THICKNESS, V2CrustField.MAX_THICKNESS, "thicknessIndex");
            requireBetween(sample.densityIndex(), V2CrustField.MIN_DENSITY, V2CrustField.MAX_DENSITY, "densityIndex");
            requireBetween(sample.buoyancyIndex(), buoyancyMin, buoyancyMax, "buoyancyIndex");
            requireBetween(sample.crustE(), crustMin, crustMax, "crustE");
            requireBetween(sample.backgroundE(), -b.amplitudeE(), b.amplitudeE(), "backgroundE");
            requireBetween(sample.baseE(), crustMin - b.amplitudeE(), crustMax + b.amplitudeE(), "baseE");
            if (Double.doubleToRawLongBits(sample.baseE()) != Double.doubleToRawLongBits(sample.crustE() + sample.backgroundE())) {
                throw new AssertionError("baseE is not the sum of crustE and backgroundE");
            }
        }
    }

    private static void checkChannels(V2BaseHeightField field, Point[] points) {
        for (V2BaseHeightField.Channel channel : V2BaseHeightField.Channel.values()) {
            V2ScalarField adapter = field.channel(channel);
            for (Point point : points) {
                double expected = field.sample(SEED, point.x(), point.z()).channel(channel);
                double actual = adapter.sample(SEED, point.x(), point.z());
                if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
                    throw new AssertionError("channel adapter differs for " + channel);
                }
            }
        }
    }

    private static void checkContinuity(V2BaseHeightField field) {
        double[][] directions = {{1.0, 0.0}, {0.0, 1.0}, {0.6, 0.8}, {-0.8, 0.6}};
        double step = 8.0;
        double[] maxJump = new double[V2BaseHeightField.Channel.values().length];
        double[][] previous = new double[directions.length][maxJump.length];
        for (double[] row : previous) Arrays.fill(row, Double.NaN);
        for (int i = -1_200; i <= 1_200; i++) {
            for (int direction = 0; direction < directions.length; direction++) {
                double x = 6_000.0 + directions[direction][0] * step * i;
                double z = -11_000.0 + directions[direction][1] * step * i;
                V2BaseHeightField.Sample sample = field.sample(SEED, x, z);
                for (V2BaseHeightField.Channel channel : V2BaseHeightField.Channel.values()) {
                    int index = channel.ordinal();
                    double value = sample.channel(channel);
                    if (!Double.isNaN(previous[direction][index])) {
                        maxJump[index] = Math.max(maxJump[index], Math.abs(value - previous[direction][index]));
                    }
                    previous[direction][index] = value;
                }
            }
        }
        double[] limits = {0.004, 0.004, 0.002, 0.006};
        for (int i = 0; i < limits.length; i++) {
            if (!(maxJump[i] < limits[i])) {
                throw new AssertionError(V2BaseHeightField.Channel.values()[i]
                        + " changed by " + maxJump[i] + " over " + step + " blocks");
            }
        }
    }

    private static void checkPlateBoundaryContinuity(V2BaseHeightField field) {
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45));
        PlateEdgeSet edgeSet = V2PlateTopology.edges(plates, SEED,
                -24_000, -24_000, 24_000, 24_000, 4.0 * SPACING);
        double maxJump = 0.0;
        int count = 0;
        for (PlateEdge edge : edgeSet.edges()) {
            double x = edge.midpointX();
            double z = edge.midpointZ();
            V2BaseHeightField.Sample before = field.sample(SEED,
                    x - 4.0 * edge.normalX(), z - 4.0 * edge.normalZ());
            V2BaseHeightField.Sample after = field.sample(SEED,
                    x + 4.0 * edge.normalX(), z + 4.0 * edge.normalZ());
            for (V2BaseHeightField.Channel channel : V2BaseHeightField.Channel.values()) {
                maxJump = Math.max(maxJump, Math.abs(before.channel(channel) - after.channel(channel)));
            }
            count++;
        }
        if (count < 100 || maxJump >= 0.006) {
            throw new AssertionError("base elevation is discontinuous at exact plate edges: " + maxJump);
        }
    }

    private static void checkZeroContourCases() {
        V2PreviewFrame frame = new V2PreviewFrame(0.0, 0.0, 2, 1.0);
        double[] horizontal = {-1.0, -1.0, 1.0, 1.0};
        var line = V2ZeroContour.extract(frame, horizontal);
        if (line.size() != 1 || Math.abs(line.get(0).midpointZ() - 1.0) > 1.0e-12) {
            throw new AssertionError("simple zero contour was not interpolated at the edge midpoint");
        }
        double[] saddle = {-1.0, 1.0, 1.0, -1.0};
        var saddleLines = V2ZeroContour.extract(frame, saddle);
        if (saddleLines.size() != 2 || saddleLines.get(0).length() < 0.5 || saddleLines.get(1).length() < 0.5) {
            throw new AssertionError("saddle contour did not resolve into two non-degenerate segments");
        }
        double[] exactVertex = {0.0, 1.0, -1.0, 1.0};
        if (V2ZeroContour.extract(frame, exactVertex).size() != 1) {
            throw new AssertionError("exact-zero vertex contour was not deduplicated");
        }
        double[] allZero = {0.0, 0.0, 0.0, 0.0};
        if (!V2ZeroContour.extract(frame, allZero).isEmpty()) {
            throw new AssertionError("flat zero plateau should not invent contour segments");
        }
        expectIllegal(() -> V2ZeroContour.extract(frame, new double[]{-1.0}));
        expectIllegal(() -> V2ZeroContour.extract(frame, new double[]{-1.0, 1.0, Double.NaN, 1.0}));
    }

    private static void checkPlateQueriesDoNotAffectField(V2BaseHeightField field, Point[] points) {
        V2PlateField regular = new V2PlateField(V2PlateField.Parameters.regular(SPACING),
                V2PlateField.MotionModel.TRANSLATION, V2PlateField.DEFAULT_ANGULAR_FRACTION);
        V2PlateField jittered = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45),
                V2PlateField.MotionModel.RIGID_ROTATION, V2PlateField.DEFAULT_ANGULAR_FRACTION);
        for (Point point : points) {
            long[] before = bits(field.sample(SEED, point.x(), point.z()));
            regular.sample(SEED, point.x(), point.z());
            jittered.sample(SEED, point.x(), point.z());
            if (!Arrays.equals(before, bits(field.sample(SEED, point.x(), point.z())))) {
                throw new AssertionError("plate queries changed the base elevation field");
            }
        }
    }

    private static void checkPreviewOutput(V2BaseHeightField field) throws IOException {
        Path directory = Path.of("base-height-contract");
        V2PreviewFrame frame = new V2PreviewFrame(-240.0, 96.0, 64, 8.0);
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < frame.size(); y++) {
            for (int x = 0; x < frame.size(); x++) {
                double value = field.sample(SEED, frame.centerX(x), frame.centerZ(y)).baseE();
                int color = (int) Math.round(Math.max(0.0, Math.min(1.0, (value + 0.35) / 0.70)) * 255.0);
                image.setRGB(x, y, (color << 16) | (color << 8) | color);
            }
        }
        Path png = V2PreviewOutput.resolvePng(directory.resolve("base-height-contract.png"));
        String metadata = V2PreviewMetadata.json(SEED, frame, directory,
                "base-elevation-candidate-not-minecraft-terrain", "base-height-contract",
                "  \"seaLevelE\": 0.0", "  \"landSeaMask\": false", "  \"minecraftYMapping\": false");
        V2PreviewOutput.write(png, image, metadata);
        BufferedImage read = ImageIO.read(png.toFile());
        String json = Files.readString(png.resolveSibling("base-height-contract.json"));
        if (read == null || read.getWidth() != 64 || read.getHeight() != 64
                || !json.contains("base-elevation-candidate-not-minecraft-terrain")
                || !json.contains("\"landSeaMask\": false")
                || !json.contains("\"minecraftYMapping\": false")) {
            throw new AssertionError("base elevation preview output or metadata is invalid");
        }
    }

    private static void checkUnsafeInputs(V2BaseHeightField field) {
        expectIllegal(() -> field.sample(SEED, Double.NaN, 0.0));
        expectIllegal(() -> field.sample(SEED, 1.0e100, 0.0));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("..", "escape.png")));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("escape.jpg")));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("D:/escape.png")));
        if (Files.exists(Path.of("build", "escape.png"))) throw new AssertionError("unsafe output was written");
    }

    private static void requireBetween(double value, double min, double max, String name) {
        if (value < min - 1.0e-12 || value > max + 1.0e-12) {
            throw new AssertionError(name + " outside expected range: " + value + " not in [" + min + "," + max + "]");
        }
    }

    private static Point[] reversed(Point[] points) {
        Point[] copy = points.clone();
        for (int left = 0, right = copy.length - 1; left < right; left++, right--) {
            Point point = copy[left]; copy[left] = copy[right]; copy[right] = point;
        }
        return copy;
    }

    private static Point[] shuffled(Point[] points) {
        Point[] copy = points.clone();
        SplittableRandom random = new SplittableRandom(SEED);
        for (int i = copy.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Point point = copy[i]; copy[i] = copy[j]; copy[j] = point;
        }
        return copy;
    }

    private static long fingerprint(Map<Point, long[]> values, Point[] order) {
        long hash = 0xcbf29ce484222325L;
        for (Point point : order) {
            for (long bits : values.get(point)) {
                hash ^= bits;
                hash *= 0x100000001b3L;
            }
        }
        return hash;
    }

    private static void expectIllegal(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("invalid base elevation operation was accepted");
    }

    private record Point(double x, double z) {
    }
}
