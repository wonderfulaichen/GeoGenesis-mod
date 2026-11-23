package com.geogenesis.worldgen.terrain.v2;

import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/** Verifies V2 plate ownership determinism and the finite nearest-site search bound. */
public final class V2PlateContractCheck {
    private V2PlateContractCheck() {
    }

    public static void main(String[] args) {
        long seed = 0x51ab1eL;
        for (V2PlateField.Layout layout : V2PlateField.Layout.values()) {
            V2PlateField.Parameters parameters = layout == V2PlateField.Layout.REGULAR
                    ? V2PlateField.Parameters.regular(3200.0)
                    : V2PlateField.Parameters.jittered(3200.0, 0.45);
            V2PlateField field = new V2PlateField(parameters);
            Point[] points = points();
            Map<Point, PlateCandidate.Key> expected = capture(field, seed, points);
            assertSame(expected, capture(field, seed, reversed(points)));
            assertSame(expected, capture(field, seed, shuffled(points, seed)));
            assertSame(expected, captureParallel(field, seed, points));
            checkSearchBound(field, seed, points);
            checkWindowSplit(field, seed);
            checkJunctions(field, seed);
            System.out.printf("V2PlateContractCheck PASS layout=%s samples=%d ownerHash=%016x%n",
                    layout, points.length, fingerprint(expected, points));
        }
    }

    private static Point[] points() {
        Point[] result = new Point[1200];
        SplittableRandom random = new SplittableRandom(818181L);
        for (int i = 0; i < result.length; i++) {
            result[i] = new Point(random.nextDouble(-2.0e7, 2.0e7), random.nextDouble(-2.0e7, 2.0e7));
        }
        result[0] = new Point(-1.0e12 - 0.25, 7.0e12 + 0.75);
        result[1] = new Point(-0.0001, 0.0001);
        result[2] = new Point(0.0, 0.0);
        result[3] = new Point(-3200.0, 3200.0);
        return result;
    }

    private static Map<Point, PlateCandidate.Key> capture(V2PlateField field, long seed, Point[] points) {
        Map<Point, PlateCandidate.Key> result = new HashMap<>();
        for (Point point : points) result.put(point, field.sample(seed, point.x, point.z).key());
        return result;
    }

    private static Map<Point, PlateCandidate.Key> captureParallel(V2PlateField field, long seed, Point[] points) {
        PlateCandidate.Key[] keys = new PlateCandidate.Key[points.length];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            keys[i] = field.sample(seed, point.x, point.z).key();
        });
        Map<Point, PlateCandidate.Key> result = new HashMap<>();
        for (int i = 0; i < points.length; i++) result.put(points[i], keys[i]);
        return result;
    }

    private static void checkSearchBound(V2PlateField field, long seed, Point[] points) {
        for (Point point : points) {
            PlateCandidate.Key local = field.sample(seed, point.x, point.z).key();
            PlateCandidate.Key exhaustive = field.exhaustiveOwner(seed, point.x, point.z, 5);
            if (!local.equals(exhaustive)) throw new AssertionError("5x5 owner differs from 11x11 reference at " + point);
        }
    }

    private static void checkWindowSplit(V2PlateField field, long seed) {
        int width = 97, height = 83;
        double originX = -17600.5, originZ = -9200.25, step = 73.5;
        PlateCandidate.Key[] whole = sampleWindow(field, seed, originX, originZ, width, height, step);
        PlateCandidate.Key[] split = new PlateCandidate.Key[whole.length];
        fillWindow(field, seed, split, width, originX, originZ, 0, 0, width, 39, step);
        fillWindow(field, seed, split, width, originX, originZ, 0, 39, width, height - 39, step);
        if (!java.util.Arrays.equals(whole, split)) throw new AssertionError("window split changed plate ownership");
    }

    private static PlateCandidate.Key[] sampleWindow(V2PlateField field, long seed, double originX, double originZ,
                                                      int width, int height, double step) {
        PlateCandidate.Key[] result = new PlateCandidate.Key[width * height];
        fillWindow(field, seed, result, width, originX, originZ, 0, 0, width, height, step);
        return result;
    }

    private static void fillWindow(V2PlateField field, long seed, PlateCandidate.Key[] result, int fullWidth,
                                   double originX, double originZ, int x0, int z0,
                                   int width, int height, double step) {
        for (int z = z0; z < z0 + height; z++) {
            for (int x = x0; x < x0 + width; x++) {
                result[z * fullWidth + x] = field.sample(seed, originX + x * step, originZ + z * step).key();
            }
        }
    }

    private static void checkJunctions(V2PlateField field, long seed) {
        var junctions = V2PlateTopology.junctions(field, seed, -12000, -12000, 12000, 12000);
        for (int i = 1; i < junctions.size(); i++) {
            PlateJunction previous = junctions.get(i - 1), current = junctions.get(i);
            if (current.xBlocks() < previous.xBlocks()
                    || current.xBlocks() == previous.xBlocks() && current.zBlocks() <= previous.zBlocks()) {
                throw new AssertionError("junction output is not stable and unique");
            }
        }
        if (field.parameters().layout() == V2PlateField.Layout.REGULAR && !junctions.isEmpty()) {
            throw new AssertionError("regular grid has four-site cocircular vertices; it must not label them triple junctions");
        }
        if (field.parameters().layout() == V2PlateField.Layout.JITTERED && junctions.isEmpty()) {
            throw new AssertionError("jittered candidate should contain enumerable three-site vertices in the test window");
        }
        for (PlateJunction junction : junctions) {
            if (!isExactThreeSiteVertex(field, seed, junction)) {
                throw new AssertionError("junction is not equidistant to exactly three nearest sites");
            }
        }
    }

    private static boolean isExactThreeSiteVertex(V2PlateField field, long seed, PlateJunction junction) {
        PlateCandidate[] sites = {
                field.plate(seed, junction.plateA().cellX(), junction.plateA().cellZ()),
                field.plate(seed, junction.plateB().cellX(), junction.plateB().cellZ()),
                field.plate(seed, junction.plateC().cellX(), junction.plateC().cellZ())
        };
        double firstDistance = squaredDistance(junction, sites[0]);
        for (int i = 1; i < sites.length; i++) {
            if (Math.abs(squaredDistance(junction, sites[i]) - firstDistance)
                    > Math.max(1.0e-5, firstDistance * 1.0e-10)) return false;
        }
        return field.exhaustiveOwner(seed, junction.xBlocks(), junction.zBlocks(), 5)
                .equals(junction.plateA())
                || field.exhaustiveOwner(seed, junction.xBlocks(), junction.zBlocks(), 5).equals(junction.plateB())
                || field.exhaustiveOwner(seed, junction.xBlocks(), junction.zBlocks(), 5).equals(junction.plateC());
    }

    private static double squaredDistance(PlateJunction junction, PlateCandidate site) {
        double dx = junction.xBlocks() - site.seedX(), dz = junction.zBlocks() - site.seedZ();
        return dx * dx + dz * dz;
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

    private static void assertSame(Map<Point, PlateCandidate.Key> expected, Map<Point, PlateCandidate.Key> actual) {
        if (!expected.equals(actual)) throw new AssertionError("plate owner depends on query order or execution mode");
    }

    private static long fingerprint(Map<Point, PlateCandidate.Key> values, Point[] order) {
        long hash = 0xcbf29ce484222325L;
        for (Point point : order) {
            PlateCandidate.Key key = values.get(point);
            hash ^= V2PlateField.cellId(key.cellX(), key.cellZ());
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private record Point(double x, double z) {
    }
}
