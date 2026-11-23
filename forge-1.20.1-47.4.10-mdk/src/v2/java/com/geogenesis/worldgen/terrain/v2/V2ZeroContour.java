package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.List;

/** Marching-squares zero contour over a sampled pixel-centre grid. */
final class V2ZeroContour {
    private static final double POINT_EPSILON = 1.0e-8;

    record Segment(double x1, double z1, double x2, double z2) {
        double length() {
            return Math.hypot(x2 - x1, z2 - z1);
        }

        double midpointX() {
            return (x1 + x2) * 0.5;
        }

        double midpointZ() {
            return (z1 + z2) * 0.5;
        }

        double normalX() {
            double length = length();
            return length == 0.0 ? 0.0 : -(z2 - z1) / length;
        }

        double normalZ() {
            double length = length();
            return length == 0.0 ? 0.0 : (x2 - x1) / length;
        }
    }

    private record Point(double x, double z, boolean exactZero) {
    }

    private V2ZeroContour() {
    }

    static List<Segment> extract(V2PreviewFrame frame, double[] values) {
        if (values.length != frame.pixelCount()) throw new IllegalArgumentException("contour grid size mismatch");
        List<Segment> segments = new ArrayList<>();
        for (int y = 0; y < frame.size() - 1; y++) {
            for (int x = 0; x < frame.size() - 1; x++) {
                addCell(frame, values, x, y, segments);
            }
        }
        return List.copyOf(segments);
    }

    private static void addCell(V2PreviewFrame frame, double[] values, int x, int y,
                                List<Segment> output) {
        double[] v = {value(values, frame.size(), x, y), value(values, frame.size(), x + 1, y),
                value(values, frame.size(), x + 1, y + 1), value(values, frame.size(), x, y + 1)};
        for (double value : v) if (!Double.isFinite(value)) throw new IllegalArgumentException("contour grid must be finite");
        List<Point> crossings = new ArrayList<>(4);
        addCrossing(crossings, v[0], v[1], frame.centerX(x), frame.centerZ(y),
                frame.centerX(x + 1), frame.centerZ(y));
        addCrossing(crossings, v[1], v[2], frame.centerX(x + 1), frame.centerZ(y),
                frame.centerX(x + 1), frame.centerZ(y + 1));
        addCrossing(crossings, v[2], v[3], frame.centerX(x + 1), frame.centerZ(y + 1),
                frame.centerX(x), frame.centerZ(y + 1));
        addCrossing(crossings, v[3], v[0], frame.centerX(x), frame.centerZ(y + 1),
                frame.centerX(x), frame.centerZ(y));
        connectCell(v, crossings, output);
    }

    private static void connectCell(double[] values, List<Point> points, List<Segment> output) {
        if (points.size() == 2) {
            addSegment(points.get(0), points.get(1), output);
            return;
        }
        if (points.size() == 3) {
            connectThreeCrossings(points, output);
            return;
        }
        if (points.size() != 4) return;
        double determinant = values[0] * values[2] - values[1] * values[3];
        if (determinant > 0.0 || determinant == 0.0 && values[0] + values[1] + values[2] + values[3] >= 0.0) {
            addSegment(points.get(0), points.get(1), output);
            addSegment(points.get(2), points.get(3), output);
        } else {
            addSegment(points.get(0), points.get(3), output);
            addSegment(points.get(1), points.get(2), output);
        }
    }

    private static void connectThreeCrossings(List<Point> points, List<Segment> output) {
        int exact = -1;
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).exactZero()) {
                exact = i;
                break;
            }
        }
        if (exact >= 0) {
            for (int i = 0; i < points.size(); i++) {
                if (i != exact) addSegment(points.get(exact), points.get(i), output);
            }
            return;
        }
        double longest = -1.0;
        int first = 0;
        int second = 1;
        for (int i = 0; i < points.size(); i++) {
            for (int j = i + 1; j < points.size(); j++) {
                double length = Math.hypot(points.get(i).x() - points.get(j).x(),
                        points.get(i).z() - points.get(j).z());
                if (length > longest) {
                    longest = length;
                    first = i;
                    second = j;
                }
            }
        }
        addSegment(points.get(first), points.get(second), output);
    }

    private static void addCrossing(List<Point> points, double first, double second,
                                    double x1, double z1, double x2, double z2) {
        if (first == 0.0 && second == 0.0) return;
        if (first != 0.0 && second != 0.0 && (first < 0.0) == (second < 0.0)) return;
        double t = first == 0.0 ? 0.0 : second == 0.0 ? 1.0 : first / (first - second);
        Point crossing = new Point(x1 + (x2 - x1) * t, z1 + (z2 - z1) * t,
                first == 0.0 || second == 0.0);
        for (Point point : points) {
            if (Math.hypot(point.x() - crossing.x(), point.z() - crossing.z()) <= POINT_EPSILON) return;
        }
        points.add(crossing);
    }

    private static void addSegment(Point first, Point second, List<Segment> output) {
        if (Math.hypot(first.x() - second.x(), first.z() - second.z()) <= POINT_EPSILON) return;
        output.add(new Segment(first.x(), first.z(), second.x(), second.z()));
    }

    private static double value(double[] values, int size, int x, int z) {
        return values[z * size + x];
    }
}
