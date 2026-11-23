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

/** Contract checks for the plate-independent crust-property candidate fields. */
public final class V2CrustContractCheck {
    private static final long SEED = 0x63727573744cL;
    private static final double SPACING = 3_200.0;
    private static final double JITTER = 0.45;

    private V2CrustContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2CrustField field = new V2CrustField();
        Point[] points = points();
        Map<Point, long[]> expected = capture(field, SEED, points);
        assertSame(expected, capture(field, SEED, points));
        assertSame(expected, capture(field, SEED, reversed(points)));
        assertSame(expected, capture(field, SEED, shuffled(points, SEED)));
        assertSame(expected, captureParallel(field, SEED, points));
        checkWindowSplit(field);
        checkChannelAdapters(field);
        checkRanges(field, points);
        checkContinuity(field);
        checkJunctionBoundaryContinuity(field);
        checkPlateIndependence(field);
        checkPngExport(field);
        checkUnsafeOutputs(field);
        System.out.printf("V2CrustContractCheck PASS samples=%d fingerprint=%016x%n",
                points.length, fingerprint(expected, points));
    }

    private static Point[] points() {
        Point[] result = new Point[1024];
        SplittableRandom random = new SplittableRandom(9122026L);
        for (int i = 0; i < result.length; i++) {
            result[i] = new Point(random.nextDouble(-2.0e7, 2.0e7), random.nextDouble(-2.0e7, 2.0e7));
        }
        result[0] = new Point(-1.0e12 - 0.25, 7.0e12 + 0.75);
        result[1] = new Point(-0.0001, 0.0001);
        result[2] = new Point(-3_200.0, 3_200.0);
        result[3] = new Point(0.0, 0.0);
        return result;
    }

    private static Map<Point, long[]> capture(V2CrustField field, long seed, Point[] points) {
        Map<Point, long[]> result = new HashMap<>();
        for (Point point : points) result.put(point, bits(field.sample(seed, point.x, point.z)));
        return result;
    }

    private static Map<Point, long[]> captureParallel(V2CrustField field, long seed, Point[] points) {
        long[][] values = new long[points.length][];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            values[i] = bits(field.sample(seed, point.x, point.z));
        });
        Map<Point, long[]> result = new HashMap<>();
        for (int i = 0; i < points.length; i++) result.put(points[i], values[i]);
        return result;
    }

    private static long[] bits(V2CrustField.Sample sample) {
        return new long[]{Double.doubleToRawLongBits(sample.continental01()),
                Double.doubleToRawLongBits(sample.age01()),
                Double.doubleToRawLongBits(sample.thickness()),
                Double.doubleToRawLongBits(sample.density())};
    }

    private static void assertSame(Map<Point, long[]> expected, Map<Point, long[]> actual) {
        if (!expected.keySet().equals(actual.keySet())) throw new AssertionError("crust sample coordinates changed");
        for (Point point : expected.keySet()) {
            if (!Arrays.equals(expected.get(point), actual.get(point))) {
                throw new AssertionError("crust properties depend on query order/execution at " + point);
            }
        }
    }

    private static void checkWindowSplit(V2CrustField field) {
        int width = 113;
        int height = 97;
        double originX = -19_300.25;
        double originZ = 7_750.5;
        double step = 137.25;
        long[][] whole = sampleWindow(field, originX, originZ, width, height, step);
        long[][] splitX = new long[whole.length][];
        long[][] splitZ = new long[whole.length][];
        fillWindow(field, splitX, width, originX, originZ, 0, 0, 47, height, step);
        fillWindow(field, splitX, width, originX, originZ, 47, 0, width - 47, height, step);
        fillWindow(field, splitZ, width, originX, originZ, 0, 0, width, 39, step);
        fillWindow(field, splitZ, width, originX, originZ, 0, 39, width, height - 39, step);
        if (!Arrays.deepEquals(whole, splitX) || !Arrays.deepEquals(whole, splitZ)) {
            throw new AssertionError("crust field changed when the preview window was split");
        }
    }

    private static long[][] sampleWindow(V2CrustField field, double originX, double originZ,
                                         int width, int height, double step) {
        long[][] result = new long[width * height][];
        fillWindow(field, result, width, originX, originZ, 0, 0, width, height, step);
        return result;
    }

    private static void fillWindow(V2CrustField field, long[][] values, int fullWidth,
                                   double originX, double originZ, int x0, int z0,
                                   int width, int height, double step) {
        for (int z = z0; z < z0 + height; z++) {
            for (int x = x0; x < x0 + width; x++) {
                values[z * fullWidth + x] = bits(field.sample(SEED,
                        originX + x * step, originZ + z * step));
            }
        }
    }

    private static void checkChannelAdapters(V2CrustField field) {
        for (V2CrustField.Channel channel : V2CrustField.Channel.values()) {
            V2ScalarField adapter = field.channel(channel);
            for (Point point : points()) {
                double expected = field.sample(SEED, point.x, point.z).channel(channel);
                double actual = adapter.sample(SEED, point.x, point.z);
                if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
                    throw new AssertionError("channel adapter differs from complete sample for " + channel);
                }
            }
        }
    }

    private static void checkRanges(V2CrustField field, Point[] points) {
        for (Point point : points) {
            V2CrustField.Sample sample = field.sample(SEED, point.x, point.z);
            requireFinite(sample);
            requireBetween(sample.continental01(), 0.0, 1.0, "continental01");
            requireBetween(sample.age01(), 0.0, 1.0, "age01");
            requireBetween(sample.thickness(), V2CrustField.MIN_THICKNESS, V2CrustField.MAX_THICKNESS, "thickness");
            requireBetween(sample.density(), V2CrustField.MIN_DENSITY, V2CrustField.MAX_DENSITY, "density");
        }
    }

    private static void checkContinuity(V2CrustField field) {
        double[][] directions = {{1.0, 0.0}, {0.0, 1.0}, {0.6, 0.8}, {-0.8, 0.6}};
        double step = 8.0;
        double[] maxJump = new double[V2CrustField.Channel.values().length];
        double[][] previous = new double[directions.length][maxJump.length];
        for (double[] row : previous) Arrays.fill(row, Double.NaN);
        for (int i = -1200; i <= 1200; i++) {
            for (int direction = 0; direction < directions.length; direction++) {
                double x = -16_000.0 + directions[direction][0] * step * i;
                double z = 9_000.0 + directions[direction][1] * step * i;
                V2CrustField.Sample sample = field.sample(SEED, x, z);
                for (V2CrustField.Channel channel : V2CrustField.Channel.values()) {
                    int index = channel.ordinal();
                    double value = sample.channel(channel);
                    if (!Double.isNaN(previous[direction][index])) {
                        maxJump[index] = Math.max(maxJump[index], Math.abs(value - previous[direction][index]));
                    }
                    previous[direction][index] = value;
                }
            }
        }
        double[] limits = {0.025, 0.025, 0.015, 0.012};
        for (int i = 0; i < limits.length; i++) {
            require(maxJump[i] < limits[i], V2CrustField.Channel.values()[i]
                    + " changed by " + maxJump[i] + " over " + step + " blocks");
        }
    }

    /** The crust field must not depend on a plate layout, motion model or plate sampling window. */
    private static void checkPlateIndependence(V2CrustField crust) {
        V2PlateField jittered = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, JITTER),
                V2PlateField.MotionModel.RIGID_ROTATION, V2PlateField.DEFAULT_ANGULAR_FRACTION);
        V2PlateField regularTranslation = new V2PlateField(V2PlateField.Parameters.regular(SPACING),
                V2PlateField.MotionModel.TRANSLATION, V2PlateField.DEFAULT_ANGULAR_FRACTION);
        for (Point point : points()) {
            long[] expected = bits(crust.sample(SEED, point.x, point.z));
            jittered.sample(SEED, point.x, point.z);
            regularTranslation.sample(SEED, point.x, point.z);
            long[] actual = bits(crust.sample(SEED, point.x, point.z));
            if (!Arrays.equals(expected, actual)) throw new AssertionError("plate query changed crust properties");
        }
    }

    private static void checkPngExport(V2CrustField field) throws IOException {
        Path outputDirectory = Path.of("crust-contract");
        V2PreviewFrame frame = new V2PreviewFrame(-240.0, 96.0, 64, 8.0);
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < frame.size(); y++) {
            for (int x = 0; x < frame.size(); x++) {
                double value = field.sample(SEED, frame.centerX(x), frame.centerZ(y)).continental01();
                int v = (int) Math.round(value * 255.0);
                image.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        }
        Path png = V2PreviewOutput.resolvePng(outputDirectory.resolve("crust-contract.png"));
        String metadata = V2PreviewMetadata.json(SEED, frame, outputDirectory,
                "crust-property-candidate-not-terrain", "crust-contract",
                "  \"channel\": \"continental\"",
                "  \"landSeaClassification\": false");
        V2PreviewOutput.write(png, image, metadata);
        BufferedImage read = ImageIO.read(png.toFile());
        String json = Files.readString(png.resolveSibling("crust-contract.json"));
        if (read == null || read.getWidth() != 64 || read.getHeight() != 64
                || !json.contains("crust-property-candidate-not-terrain")
                || !json.contains("landSeaClassification")) {
            throw new AssertionError("crust preview output or metadata is invalid");
        }
    }

    private static void checkUnsafeOutputs(V2CrustField field) {
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("..", "escape.png")));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("escape.jpg")));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("D:/escape.png")));
        expectIllegal(() -> field.sample(SEED, Double.NaN, 0.0));
        expectIllegal(() -> field.sample(SEED, 1.0e100, 0.0));
        if (Files.exists(Path.of("build", "escape.png"))) throw new AssertionError("unsafe output was written");
    }

    private static void checkJunctionBoundaryContinuity(V2CrustField field) {
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, JITTER));
        PlateEdgeSet edges = V2PlateTopology.edges(plates, SEED, -24_000, -24_000, 24_000, 24_000, 4 * SPACING);
        double maxJump = 0.0;
        int count = 0;
        for (PlateEdge edge : edges.edges()) {
            double mx = edge.midpointX();
            double mz = edge.midpointZ();
            V2CrustField.Sample before = field.sample(SEED, mx - edge.normalX() * 4.0, mz - edge.normalZ() * 4.0);
            V2CrustField.Sample after = field.sample(SEED, mx + edge.normalX() * 4.0, mz + edge.normalZ() * 4.0);
            for (V2CrustField.Channel channel : V2CrustField.Channel.values()) {
                maxJump = Math.max(maxJump, Math.abs(before.channel(channel) - after.channel(channel)));
            }
            count++;
        }
        require(count > 100, "not enough exact edges sampled for continuity");
        require(maxJump < 0.025, "crust field jumps across exact plate boundaries: " + maxJump);
    }

    private static void requireFinite(V2CrustField.Sample sample) {
        if (!Double.isFinite(sample.continental01()) || !Double.isFinite(sample.age01())
                || !Double.isFinite(sample.thickness()) || !Double.isFinite(sample.density())) {
            throw new AssertionError("crust field returned a non-finite property");
        }
    }

    private static void requireBetween(double value, double min, double max, String name) {
        if (value < min || value > max) throw new AssertionError(name + " out of range: " + value);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expectIllegal(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("invalid crust operation was accepted");
    }

    private static Point[] reversed(Point[] points) {
        Point[] result = points.clone();
        for (int left = 0, right = result.length - 1; left < right; left++, right--) {
            Point point = result[left]; result[left] = result[right]; result[right] = point;
        }
        return result;
    }

    private static Point[] shuffled(Point[] points, long seed) {
        Point[] result = points.clone();
        SplittableRandom random = new SplittableRandom(seed);
        for (int i = result.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Point point = result[i]; result[i] = result[j]; result[j] = point;
        }
        return result;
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

    private record Point(double x, double z) {
    }
}
