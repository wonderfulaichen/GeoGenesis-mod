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

/** Standalone contract checks for V2 coordinate sampling and preview output. */
public final class V2FieldContractCheck {
    private V2FieldContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2ScalarField field = V2FieldSamples.CALIBRATION;
        long seed = 0x5eeda11L;
        Point[] points = points();
        Map<Point, Long> expected = capture(field, seed, points);
        assertSame(expected, capture(field, seed, points));
        assertSame(expected, capture(field, seed, reversed(points)));
        assertSame(expected, capture(field, seed, shuffled(points, 90210L)));
        assertSame(expected, captureParallel(field, seed, points));
        checkWindowSplit(field, seed);
        checkPngExport(field);
        checkUnsafeOutputs(field);
        System.out.printf("V2FieldContractCheck PASS samples=%d fingerprint=%016x%n",
                points.length, fingerprint(expected, points));
    }

    private static Point[] points() {
        Point[] result = new Point[512];
        SplittableRandom random = new SplittableRandom(77123L);
        for (int i = 0; i < result.length; i++) {
            double x = (i % 32) * 17.25 - 272.0 + random.nextDouble(-0.4, 0.4);
            double z = (i / 32) * 13.5 - 108.0 + random.nextDouble(-0.4, 0.4);
            result[i] = new Point(x, z);
        }
        result[0] = new Point(-1_000_000_000_000.25, 7_000_000_000_000.75);
        result[1] = new Point(-0.0001, 0.0001);
        result[2] = new Point(-1.0, -1.0);
        result[3] = new Point(0.0, 0.0);
        return result;
    }

    private static Map<Point, Long> capture(V2ScalarField field, long seed, Point[] points) {
        Map<Point, Long> result = new HashMap<>();
        for (Point point : points) result.put(point, Double.doubleToRawLongBits(field.sample(seed, point.x, point.z)));
        return result;
    }

    private static Map<Point, Long> captureParallel(V2ScalarField field, long seed, Point[] points) {
        long[] values = new long[points.length];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            values[i] = Double.doubleToRawLongBits(field.sample(seed, point.x, point.z));
        });
        Map<Point, Long> result = new HashMap<>();
        for (int i = 0; i < points.length; i++) result.put(points[i], values[i]);
        return result;
    }

    private static void checkWindowSplit(V2ScalarField field, long seed) {
        int width = 129, height = 97;
        double originX = -96.5, originZ = -512.25, step = 3.75;
        long[] expected = sampleWindow(field, seed, originX, originZ, width, height, step);
        long[] splitX = new long[expected.length], splitZ = new long[expected.length];
        fillWindow(field, seed, splitX, width, originX, originZ, 0, 0, 61, height, step);
        fillWindow(field, seed, splitX, width, originX, originZ, 61, 0, width - 61, height, step);
        fillWindow(field, seed, splitZ, width, originX, originZ, 0, 0, width, 43, step);
        fillWindow(field, seed, splitZ, width, originX, originZ, 0, 43, width, height - 43, step);
        assertSame(expected, splitX);
        assertSame(expected, splitZ);
    }

    private static long[] sampleWindow(V2ScalarField field, long seed, double originX, double originZ,
                                       int width, int height, double step) {
        long[] result = new long[width * height];
        fillWindow(field, seed, result, width, originX, originZ, 0, 0, width, height, step);
        return result;
    }

    private static void fillWindow(V2ScalarField field, long seed, long[] result, int fullWidth,
                                   double originX, double originZ, int x0, int z0,
                                   int width, int height, double step) {
        for (int z = z0; z < z0 + height; z++) {
            for (int x = x0; x < x0 + width; x++) {
                result[z * fullWidth + x] = Double.doubleToRawLongBits(field.sample(seed,
                        originX + x * step, originZ + z * step));
            }
        }
    }

    private static void checkPngExport(V2ScalarField field) throws IOException {
        Path output = Path.of("contract", "contract.png");
        V2PngPreview.Options options = new V2PngPreview.Options(123L, -64.0, -96.0, 64, 2.0, output);
        V2PngPreview.render(options, field);
        Path png = V2PreviewOutput.resolvePng(output);
        BufferedImage image = ImageIO.read(png.toFile());
        if (image == null || image.getWidth() != 64 || image.getHeight() != 64 || Files.size(png) == 0L) {
            throw new AssertionError("PNG export is missing or invalid: " + png);
        }
        String metadata = Files.readString(png.resolveSibling("contract.json"));
        if (!metadata.contains("calibration-field-not-terrain") || !metadata.contains("blocksPerPixel")) {
            throw new AssertionError("PNG metadata is missing required provenance");
        }
    }

    private static void checkUnsafeOutputs(V2ScalarField field) throws IOException {
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("..", "escape.png")));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("escape.jpg")));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("D:/escape.png")));
        V2PngPreview.Options invalid = new V2PngPreview.Options(1L, 0, 0, 64, 1,
                Path.of("..", "escape.png"));
        expectIllegal(() -> V2PngPreview.render(invalid, field));
        if (Files.exists(Path.of("build", "escape.png"))) throw new AssertionError("unsafe output was written");
    }

    private static void expectIllegal(ThrowingAction action) throws IOException {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("unsafe output was accepted");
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
            int j = random.nextInt(i + 1); Point point = result[i]; result[i] = result[j]; result[j] = point;
        }
        return result;
    }

    private static void assertSame(Map<Point, Long> expected, Map<Point, Long> actual) {
        if (!expected.equals(actual)) throw new AssertionError("coordinate sampling depends on query order or execution mode");
    }

    private static void assertSame(long[] expected, long[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError("window split sampling differs from whole-window sampling");
    }

    private static long fingerprint(Map<Point, Long> values, Point[] order) {
        long hash = 0xcbf29ce484222325L;
        for (Point point : order) { hash ^= values.get(point); hash *= 0x100000001b3L; }
        return hash;
    }

    @FunctionalInterface
    private interface ThrowingAction { void run() throws IOException; }

    private record Point(double x, double z) {
    }
}
