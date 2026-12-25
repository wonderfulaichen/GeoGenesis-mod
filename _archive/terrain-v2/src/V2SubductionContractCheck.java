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

/** Contract checks for deterministic, continuous oceanic-to-continental subduction responses. */
public final class V2SubductionContractCheck {
    private static final long SEED = 0x7375626475637469L;
    private static final double SPACING = 3_200.0;

    private V2SubductionContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45));
        V2CrustField crust = new V2CrustField();
        V2PlateCrustField plateCrust = new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, crust);
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField collision = new V2OrogenicResponseField(plates, plateCrust,
                V2OrogenicResponseField.DEFAULT_PARAMETERS);
        V2SubductionField subduction = new V2SubductionField(plates, plateCrust,
                V2SubductionField.DEFAULT_PARAMETERS);
        V2TectonicHeightField combined = new V2TectonicHeightField(base);
        V2PreviewFrame frame = new V2PreviewFrame(-25_600.0, -19_200.0, 161, 240.0);
        V2OrogenicResponseField.Prepared collisionSamples = collision.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        V2SubductionField.Prepared subductionSamples = subduction.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        if (collisionSamples.plateCrustField() != subductionSamples.plateCrustField()) {
            throw new AssertionError("collision and subduction checks must share one plate-crust field");
        }
        Point[] points = points(frame);
        Map<Point, long[]> expected = capture(combined, collisionSamples, subductionSamples, points);
        assertSame(expected, capture(combined, collisionSamples, subductionSamples, points));
        assertSame(expected, capture(combined, collisionSamples, subductionSamples, reversed(points)));
        assertSame(expected, capture(combined, collisionSamples, subductionSamples, shuffled(points)));
        assertSame(expected, captureParallel(combined, collisionSamples, subductionSamples, points));
        checkWindowSplit(collision, subduction, combined);
        checkPlateCrust(plates, crust, subductionSamples);
        checkModeContinuity(subductionSamples);
        checkPolarityInvariants();
        checkResponseRules(combined, collisionSamples, subductionSamples, points);
        checkToggle(combined, collisionSamples, subductionSamples, points);
        checkContinuity(subduction, combined, collisionSamples, frame);
        checkJunctions(plates, subductionSamples);
        checkUnsafeInputs(subduction, subductionSamples);
        checkPreviewOutput();
        checkProfileGeometry(plates, collision, subduction);
        checkEdgeContributionReconstruction(collisionSamples, subductionSamples, points);
        System.out.printf("V2SubductionContractCheck PASS samples=%d edges=%d fingerprint=%016x%n",
                points.length, subductionSamples.edges().size(), fingerprint(expected, points));
    }

    private static Point[] points(V2PreviewFrame frame) {
        Point[] points = new Point[768];
        SplittableRandom random = new SplittableRandom(SEED ^ 0x50524f4245L);
        for (int i = 0; i < points.length; i++) {
            points[i] = new Point(random.nextDouble(frame.minX(), frame.maxX()),
                    random.nextDouble(frame.minZ(), frame.maxZ()));
        }
        points[0] = new Point(frame.minX(), frame.minZ());
        points[1] = new Point(frame.maxX(), frame.maxZ());
        points[2] = new Point(-SPACING, SPACING);
        points[3] = new Point(0.0, 0.0);
        return points;
    }

    private static Map<Point, long[]> capture(V2TectonicHeightField field,
                                               V2OrogenicResponseField.Prepared collision,
                                               V2SubductionField.Prepared subduction,
                                               Point[] points) {
        Map<Point, long[]> result = new HashMap<>();
        for (Point point : points) result.put(point, bits(field.sample(SEED, point.x(), point.z(),
                collision, subduction, true, true)));
        return result;
    }

    private static Map<Point, long[]> captureParallel(V2TectonicHeightField field,
                                                       V2OrogenicResponseField.Prepared collision,
                                                       V2SubductionField.Prepared subduction,
                                                       Point[] points) {
        long[][] values = new long[points.length][];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            values[i] = bits(field.sample(SEED, point.x(), point.z(), collision, subduction, true, true));
        });
        Map<Point, long[]> result = new HashMap<>();
        for (int i = 0; i < points.length; i++) result.put(points[i], values[i]);
        return result;
    }

    private static long[] bits(V2TectonicHeightField.SubductionSample sample) {
        V2SubductionField.Sample s = sample.subduction();
        return new long[]{Double.doubleToRawLongBits(sample.baseE()),
                Double.doubleToRawLongBits(sample.orogenicE()),
                Double.doubleToRawLongBits(sample.subductionE()),
                Double.doubleToRawLongBits(sample.finalE()),
                Double.doubleToRawLongBits(s.polarityConfidence()),
                Double.doubleToRawLongBits(s.oceanContinentGate()),
                Double.doubleToRawLongBits(s.subductionDrive()),
                Double.doubleToRawLongBits(s.trenchE()),
                Double.doubleToRawLongBits(s.forearcWeight()),
                Double.doubleToRawLongBits(s.arcE()),
                Double.doubleToRawLongBits(s.spatialSupport()),
                Double.doubleToRawLongBits(s.continentwardX()),
                Double.doubleToRawLongBits(s.continentwardZ())};
    }

    private static void assertSame(Map<Point, long[]> expected, Map<Point, long[]> actual) {
        if (!expected.keySet().equals(actual.keySet())) throw new AssertionError("sample coordinates changed");
        for (Point point : expected.keySet()) {
            if (!Arrays.equals(expected.get(point), actual.get(point))) {
                throw new AssertionError("subduction response depends on query order or execution at " + point);
            }
        }
    }

    private static void checkWindowSplit(V2OrogenicResponseField collision,
                                         V2SubductionField subduction,
                                         V2TectonicHeightField field) {
        double minX = -21_600.0, minZ = -18_400.0;
        double maxX = 19_200.0, maxZ = 22_400.0;
        V2OrogenicResponseField.Prepared wholeCollision = collision.prepare(SEED, minX, minZ, maxX, maxZ);
        V2SubductionField.Prepared whole = subduction.prepare(SEED, minX, minZ, maxX, maxZ);
        V2OrogenicResponseField.Prepared leftCollision = collision.prepare(SEED, minX, minZ, 0.0, maxZ);
        V2OrogenicResponseField.Prepared rightCollision = collision.prepare(SEED, 0.0, minZ, maxX, maxZ);
        V2SubductionField.Prepared left = subduction.prepare(SEED, minX, minZ, 0.0, maxZ);
        V2SubductionField.Prepared right = subduction.prepare(SEED, 0.0, minZ, maxX, maxZ);
        V2OrogenicResponseField.Prepared expandedCollision = collision.prepare(SEED,
                minX - 4.0 * SPACING, minZ - 3.0 * SPACING,
                maxX + 5.0 * SPACING, maxZ + 4.0 * SPACING);
        V2SubductionField.Prepared expanded = subduction.prepare(SEED,
                minX - 4.0 * SPACING, minZ - 3.0 * SPACING,
                maxX + 5.0 * SPACING, maxZ + 4.0 * SPACING);
        for (int z = 0; z <= 16; z++) {
            for (int x = 0; x <= 16; x++) {
                double px = minX + (maxX - minX) * x / 16.0;
                double pz = minZ + (maxZ - minZ) * z / 16.0;
                boolean useLeft = px <= 0.0;
                long[] expected = bits(field.sample(SEED, px, pz, wholeCollision, whole, true, true));
                long[] split = bits(field.sample(SEED, px, pz,
                        useLeft ? leftCollision : rightCollision, useLeft ? left : right, true, true));
                long[] larger = bits(field.sample(SEED, px, pz, expandedCollision, expanded, true, true));
                if (!Arrays.equals(expected, split) || !Arrays.equals(expected, larger)) {
                    throw new AssertionError("subduction response changes with prepared window at " + px + "," + pz);
                }
            }
        }
        Point isolated = new Point(8_000.0, 8_000.0);
        V2OrogenicResponseField.Prepared pointCollision = collision.prepare(SEED,
                isolated.x(), isolated.z(), isolated.x(), isolated.z());
        V2SubductionField.Prepared point = subduction.prepare(SEED,
                isolated.x(), isolated.z(), isolated.x(), isolated.z());
        if (!Arrays.equals(bits(field.sample(SEED, isolated.x(), isolated.z(), wholeCollision, whole, true, true)),
                bits(field.sample(SEED, isolated.x(), isolated.z(), pointCollision, point, true, true)))) {
            throw new AssertionError("point-window subduction differs from a containing window");
        }
    }

    private static void checkPlateCrust(V2PlateField plates, V2CrustField crust,
                                        V2SubductionField.Prepared prepared) {
        V2PlateCrustField field = new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, crust);
        int tested = 0;
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            V2PlateCrustField.Sample first = field.plateSample(SEED, edge.low());
            V2PlateCrustField.Sample repeated = field.plateSample(SEED, plates.plate(SEED,
                    edge.low().cellX(), edge.low().cellZ()));
            V2PlateCrustField.Sample second = field.plateSample(SEED, edge.high());
            if (Double.doubleToRawLongBits(first.plateBase01())
                    != Double.doubleToRawLongBits(repeated.plateBase01())
                    || first.continental() != repeated.continental()
                    || (first.continental() && first.plateBase01() < 0.5)
                    || (!first.continental() && first.plateBase01() >= 0.5)
                    || (second.continental() && second.plateBase01() < 0.5)
                    || (!second.continental() && second.plateBase01() >= 0.5)) {
                throw new AssertionError("plate crust class or base is not stable for a plate identity");
            }
            if (first.continental() != second.continental()) {
                double sign = Math.signum(first.plateBase01() - second.plateBase01());
                PlateEdge geometry = edge.geometry();
                for (int i = 0; i <= 32; i++) {
                    double t = i / 32.0;
                    double x = geometry.x1() + (geometry.x2() - geometry.x1()) * t;
                    double z = geometry.z1() + (geometry.z2() - geometry.z1()) * t;
                    V2PlateCrustField.Sample alongLow = field.sample(SEED, edge.low(), x, z);
                    V2PlateCrustField.Sample alongHigh = field.sample(SEED, edge.high(), x, z);
                    if (Math.signum(alongLow.plateBase01() - alongHigh.plateBase01()) != sign
                            || Math.signum(alongLow.continental01() - alongHigh.continental01()) != sign
                            || alongLow.continental() != first.continental()
                            || alongHigh.continental() != second.continental()) {
                        throw new AssertionError("plate-pair polarity changes along a boundary");
                    }
                }
                tested++;
                if (tested == 12) break;
            }
        }
        int activeEdges = 0;
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            BoundaryKinematics.Components components = edge.componentsAt(0.5);
            double rate = components.normalRate();
            V2PlateCrustField.Sample low = field.sample(SEED, edge.low());
            V2PlateCrustField.Sample high = field.sample(SEED, edge.high());
            if (rate > 0.0 && low.continental() != high.continental()) {
                PlateEdge geometry = edge.geometry();
                double x = geometry.midpointX(), z = geometry.midpointZ();
                if (x < -25_600.0 || x > 12_960.0 || z < -19_200.0 || z > 19_440.0) continue;
                V2BoundaryModeAllocator.Weights mode = prepared.modeWeights(edge, rate,
                        components.signedShear());
                if (mode.collision() != 0.0 || !(mode.subduction() > 0.0)) {
                    throw new AssertionError("eligible ocean-continent edge did not exclusively receive subduction mode");
                }
                V2SubductionField.Sample atBoundary = prepared.sample(x, z);
                if (!(atBoundary.oceanContinentGate() > 0.0) || !(atBoundary.subductionDrive() > 0.0)) {
                    throw new AssertionError("eligible ocean-continent convergence did not reach the subduction field");
                }
                activeEdges++;
            }
        }
        if (tested < 3 || activeEdges == 0) {
            throw new AssertionError("too few eligible oceanic-continental plate pairs were checked");
        }
    }

    private static void checkModeContinuity(V2SubductionField.Prepared prepared) {
        double maxJump = 0.0;
        double step = 4.0;
        for (int i = 1; i < 1_500; i++) {
            double x = -25_300.0 + i * step;
            double z = -10_200.0 + i * step * 0.35;
            V2BoundaryModeAllocator.Weights before = prepared.modeWeights(x - step, z - step * 0.35);
            V2BoundaryModeAllocator.Weights after = prepared.modeWeights(x, z);
            maxJump = Math.max(maxJump, Math.max(
                    Math.abs(after.collision() - before.collision()),
                    Math.abs(after.subduction() - before.subduction())));
        }
        if (!(maxJump < 0.02)) {
            throw new AssertionError("mode support is discontinuous across a response boundary: " + maxJump);
        }
    }

    private static void checkPolarityInvariants() {
        double epsilon = V2SubductionField.DEFAULT_PARAMETERS.polarityEpsilon();
        for (double[] pair : new double[][]{{0.1, 0.9}, {0.35, 0.62}, {0.5, 0.5}, {0.82, 0.16}}) {
            double low = pair[0], high = pair[1];
            double forward = V2SubductionField.polarity(high, low, epsilon);
            double reverse = V2SubductionField.polarity(low, high, epsilon);
            double confidence = V2SubductionField.polarityConfidence(high, low, epsilon);
            double reverseConfidence = V2SubductionField.polarityConfidence(low, high, epsilon);
            boolean lowContinental = low >= 0.5;
            boolean highContinental = high >= 0.5;
            double gate = V2SubductionField.oceanContinentGate(high, low, lowContinental, highContinental);
            double reverseGate = V2SubductionField.oceanContinentGate(low, high, highContinental, lowContinental);
            if (Math.abs(forward + reverse) > 1.0e-15
                    || Math.abs(confidence - reverseConfidence) > 1.0e-15
                    || Math.abs(gate - reverseGate) > 1.0e-15
                    || confidence < 0.0 || confidence > 1.0 || gate < 0.0 || gate > 1.0) {
                throw new AssertionError("polarity or side gate depends on canonical plate-key order");
            }
        }
        if (V2SubductionField.polarityConfidence(0.5, 0.5, epsilon) != 0.0
                || V2SubductionField.polarityConfidence(0.7, 0.5, epsilon) <= 0.0
                || V2SubductionField.polarityConfidence(0.7, 0.5, epsilon) > 1.0
                || V2SubductionField.oceanContinentGate(0.6, 0.15, false, true) <= 0.0
                || V2SubductionField.oceanContinentGate(0.8, 0.7, true, true) != 0.0
                || V2SubductionField.oceanContinentGate(0.2, 0.1, false, false) != 0.0
                || V2SubductionField.oceanContinentGate(0.55, 0.45, false, false) != 0.0) {
            throw new AssertionError("polarity or ocean-continent confidence does not track side contrast");
        }
    }

    private static void checkResponseRules(V2TectonicHeightField field,
                                           V2OrogenicResponseField.Prepared collision,
                                           V2SubductionField.Prepared subduction, Point[] points) {
        int active = 0;
        for (Point point : points) {
            V2TectonicHeightField.SubductionSample sample = field.sample(SEED,
                    point.x(), point.z(), collision, subduction, true, true);
            V2SubductionField.Sample s = sample.subduction();
            for (double value : new double[]{sample.baseE(), sample.orogenicE(), sample.subductionE(),
                    sample.finalE(), s.lowPlateContinental(), s.highPlateContinental(),
                    s.convergenceDrive(), s.polarityConfidence(), s.oceanContinentGate(),
                    s.subductionDrive(), s.trenchE(), s.forearcWeight(), s.arcE(), s.spatialSupport(),
                    s.continentwardX(), s.continentwardZ()}) {
                if (!Double.isFinite(value)) throw new AssertionError("subduction response contains non-finite value");
            }
            V2SubductionField.Parameters p = V2SubductionField.DEFAULT_PARAMETERS;
            if (s.lowPlateContinental() < 0.0 || s.lowPlateContinental() > 1.0
                    || s.highPlateContinental() < 0.0 || s.highPlateContinental() > 1.0
                    || s.convergenceDrive() < 0.0 || s.convergenceDrive() > 1.0
                    || s.polarityConfidence() < 0.0 || s.polarityConfidence() > 1.0
                    || s.oceanContinentGate() < 0.0 || s.oceanContinentGate() > 1.0
                    || s.subductionDrive() < 0.0 || s.subductionDrive() > 1.0
                    || s.trenchE() < -p.maxTrenchE() - 1.0e-12 || s.trenchE() > 0.0
                    || s.forearcWeight() < 0.0 || s.forearcWeight() > 1.0
                    || s.arcE() < 0.0 || s.arcE() > p.maxArcE() + 1.0e-12
                    || s.spatialSupport() < 0.0 || s.spatialSupport() > 1.0
                    || Math.abs(s.subductionE() - s.trenchE() - s.arcE()) > 1.0e-14
                    || Math.abs(sample.finalE() - sample.baseE() - sample.orogenicE() - sample.subductionE()) > 1.0e-14) {
                throw new AssertionError("subduction output violates finite range or height composition bounds");
            }
            if (s.collisionModeWeight() < 0.0 || s.subductionModeWeight() < 0.0
                    || s.collisionModeWeight() + s.subductionModeWeight()
                    + s.oceanOceanConvergenceWeight() + s.continentalRiftWeight()
                    + s.oceanRidgeWeight() + s.mixedDivergenceWeight() + s.transformWeight()
                    > 1.0 + 1.0e-12) {
                throw new AssertionError("combined mode weights exceeded the local allocated budget");
            }
            if (s.subductionDrive() > 0.0) active++;
        }
        if (active == 0) throw new AssertionError("test window contains no active subduction candidate");
        if (V2SubductionField.polarityConfidence(0.5, 0.5,
                V2SubductionField.DEFAULT_PARAMETERS.polarityEpsilon()) != 0.0) {
            throw new AssertionError("equal-composition sides unexpectedly activate subduction");
        }
    }

    private static void checkToggle(V2TectonicHeightField field,
                                     V2OrogenicResponseField.Prepared collision,
                                     V2SubductionField.Prepared subduction, Point[] points) {
        for (Point point : points) {
            V2TectonicHeightField.SubductionSample baseOnly = field.sample(SEED,
                    point.x(), point.z(), collision, subduction, false, false);
            V2TectonicHeightField.SubductionSample collisionOnly = field.sample(SEED,
                    point.x(), point.z(), collision, subduction, true, false);
            V2TectonicHeightField.SubductionSample all = field.sample(SEED,
                    point.x(), point.z(), collision, subduction, true, true);
            if (Double.doubleToRawLongBits(baseOnly.finalE()) != Double.doubleToRawLongBits(baseOnly.baseE())
                    || Math.abs(collisionOnly.finalE() - collisionOnly.baseE() - collisionOnly.orogenicE()) > 1.0e-14
                    || Math.abs(all.finalE() - all.baseE() - all.orogenicE() - all.subductionE()) > 1.0e-14) {
                throw new AssertionError("independent tectonic response toggles violate height composition");
            }
        }
    }

    private static void checkContinuity(V2SubductionField subduction,
                                        V2TectonicHeightField field,
                                        V2OrogenicResponseField.Prepared collision,
                                        V2PreviewFrame frame) {
        V2SubductionField.Prepared prepared = subduction.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        double maxTrenchJump = 0.0, maxArcJump = 0.0, maxDirectionJump = 0.0;
        double step = 4.0;
        for (int i = 1; i < 1_500; i++) {
            double x = frame.minX() + 300.0 + i * step;
            double z = frame.minZ() + 9_000.0 + 0.35 * i * step;
            V2SubductionField.Sample before = prepared.sample(x - step, z - 0.35 * step);
            V2SubductionField.Sample after = prepared.sample(x, z);
            maxTrenchJump = Math.max(maxTrenchJump, Math.abs(after.trenchE() - before.trenchE()));
            maxArcJump = Math.max(maxArcJump, Math.abs(after.arcE() - before.arcE()));
            maxDirectionJump = Math.max(maxDirectionJump,
                    Math.hypot(after.continentwardX() - before.continentwardX(),
                            after.continentwardZ() - before.continentwardZ()));
        }
        if (!(maxTrenchJump < 0.005) || !(maxArcJump < 0.005) || !(maxDirectionJump < 0.08)) {
            throw new AssertionError("subduction channels are discontinuous: trench=" + maxTrenchJump
                    + " arc=" + maxArcJump + " direction=" + maxDirectionJump);
        }
        Point center = new Point((frame.minX() + frame.maxX()) * 0.5,
                (frame.minZ() + frame.maxZ()) * 0.5);
        if (!Double.isFinite(field.sample(SEED, center.x(), center.z(), collision, prepared, true, true).finalE())) {
            throw new AssertionError("combined subduction height is not finite");
        }
    }

    private static void checkJunctions(V2PlateField plates, V2SubductionField.Prepared prepared) {
        int tested = 0;
        for (PlateJunction junction : V2PlateTopology.junctions(plates, SEED,
                -25_000, -19_000, 13_000, 19_000)) {
            if (junction.xBlocks() < -25_600 || junction.xBlocks() > 13_040
                    || junction.zBlocks() < -19_200 || junction.zBlocks() > 19_440) continue;
            V2SubductionField.Sample sample = prepared.sample(junction.xBlocks(), junction.zBlocks());
            if (sample.edgeCount() < 3 || sample.trenchE() < -V2SubductionField.DEFAULT_PARAMETERS.maxTrenchE() - 1.0e-12
                    || sample.arcE() > V2SubductionField.DEFAULT_PARAMETERS.maxArcE() + 1.0e-12) {
                throw new AssertionError("triple-junction subduction dropped edges or exceeded response bounds");
            }
            tested++;
            if (tested >= 8) break;
        }
        if (tested < 3) throw new AssertionError("too few triple junctions were checked for subduction mixing");
    }

    private static void checkUnsafeInputs(V2SubductionField field, V2SubductionField.Prepared prepared) {
        expectIllegal(() -> field.prepare(SEED, 0.0, 0.0, Double.NaN, 1.0));
        expectIllegal(() -> prepared.sample(Double.NaN, 0.0));
        expectIllegal(() -> prepared.sample(1.0e9, 0.0));
        expectIllegal(() -> new V2SubductionField.Parameters(0.0, 0.8,
                0.04, 0.03, 0.01, 0.2, 0.04, 0.3, 0.1, 0.8, 0.1, 0.12, 0.1));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("..", "escape.png")));
    }

    private static void checkProfileGeometry(V2PlateField plates,
                                             V2OrogenicResponseField collision,
                                             V2SubductionField subduction) {
        V2PreviewFrame frame = new V2PreviewFrame(-5_604.0, -5_604.0, 1_401, 8.0);
        V2SubductionField.Prepared slab = subduction.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        V2SubductionField.Parameters p = V2SubductionField.DEFAULT_PARAMETERS;
        double bestScore = 0.0;
        double selectedOrientation = 0.0;
        BoundaryKinematics.KinematicEdge selected = null;
        for (BoundaryKinematics.KinematicEdge edge : slab.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            double x = geometry.midpointX(), z = geometry.midpointZ();
            double rate = edge.componentsAt(0.5).normalRate();
            if (!(rate > 0.0)) continue;
            V2PlateCrustField plateCrust = new V2PlateCrustField();
            V2PlateCrustField.Sample lowSample = plateCrust.sample(SEED, edge.low(), x, z);
            V2PlateCrustField.Sample highSample = plateCrust.sample(SEED, edge.high(), x, z);
            if (lowSample.continental() == highSample.continental()) continue;
            double low = lowSample.plateBase01(), high = highSample.plateBase01();
            double orientation = V2SubductionField.polarity(high, low, p.polarityEpsilon());
            double confidence = V2SubductionField.polarityConfidence(high, low, p.polarityEpsilon());
            double gate = V2SubductionField.oceanContinentGate(high, low,
                    lowSample.continental(), highSample.continental());
            double score = Math.min(1.0, rate / p.referenceClosingRate()) * confidence * gate;
            if (score > bestScore) {
                bestScore = score;
                selectedOrientation = orientation;
                selected = edge;
            }
        }
        if (selected == null || !(bestScore > 0.0)) {
            throw new AssertionError("default profile window contains no eligible subduction edge");
        }
        PlateEdge geometry = selected.geometry();
        double sideX = geometry.normalX() * Math.signum(selectedOrientation);
        double sideZ = geometry.normalZ() * Math.signum(selectedOrientation);
        double centerX = geometry.midpointX(), centerZ = geometry.midpointZ();
        double profileHalf = 0.35 * SPACING;
        double minX = Math.min(centerX - sideX * profileHalf, centerX + sideX * profileHalf);
        double maxX = Math.max(centerX - sideX * profileHalf, centerX + sideX * profileHalf);
        double minZ = Math.min(centerZ - sideZ * profileHalf, centerZ + sideZ * profileHalf);
        double maxZ = Math.max(centerZ - sideZ * profileHalf, centerZ + sideZ * profileHalf);
        V2SubductionField.Prepared profileSlab = new V2SubductionField(plates,
                new V2PlateCrustField(), p).prepare(SEED, minX, minZ, maxX, maxZ);
        V2OrogenicResponseField.Prepared profileCollision = collision.prepare(SEED, minX, minZ, maxX, maxZ);
        double trenchSum = 0.0, trenchMoment = 0.0, arcSum = 0.0, arcMoment = 0.0;
        int count = 81;
        for (int i = 0; i < count; i++) {
            double distance = -0.35 * SPACING + 0.70 * SPACING * i / (count - 1.0);
            V2SubductionField.Sample sample = profileSlab.sample(
                    centerX + sideX * distance, centerZ + sideZ * distance);
            double trenchMagnitude = -sample.trenchE();
            trenchSum += trenchMagnitude;
            trenchMoment += distance * trenchMagnitude;
            arcSum += sample.arcE();
            arcMoment += distance * sample.arcE();
        }
        if (!(trenchSum > 0.0) || !(arcSum > 0.0)
                || !(trenchMoment / trenchSum < 0.0) || !(arcMoment / arcSum > 0.0)) {
            throw new AssertionError("profile does not place a negative trench oceanward and a positive arc continentward");
        }
        double margin = 0.2 * SPACING;
        V2SubductionField.Prepared endpointWindow = new V2SubductionField(plates,
                new V2PlateCrustField(), p).prepare(SEED,
                Math.min(geometry.x1(), geometry.x2()) - margin,
                Math.min(geometry.z1(), geometry.z2()) - margin,
                Math.max(geometry.x1(), geometry.x2()) + margin,
                Math.max(geometry.z1(), geometry.z2()) + margin);
        V2SubductionField.Sample endpoint = endpointWindow.sample(geometry.x1(), geometry.z1());
        V2SubductionField.Sample outside = endpointWindow.sample(
                geometry.x1() - sideX * 0.10 * SPACING,
                geometry.z1() - sideZ * 0.10 * SPACING);
        if (Math.abs(endpoint.trenchE()) > 1.0e-12 || Math.abs(endpoint.arcE()) > 1.0e-12
                || Math.abs(outside.trenchE()) > 1.0e-12 || Math.abs(outside.arcE()) > 1.0e-12) {
            throw new AssertionError("subduction response does not taper to zero at Voronoi edge endpoints");
        }
    }

    private static void checkEdgeContributionReconstruction(
            V2OrogenicResponseField.Prepared collision, V2SubductionField.Prepared subduction, Point[] points) {
        int checked = 0;
        for (Point point : points) {
            V2OrogenicResponseField.DiagnosticSample collisionDiagnostic = collision.diagnosticSample(point.x(), point.z());
            V2SubductionField.DiagnosticSample subductionDiagnostic = subduction.diagnosticSample(point.x(), point.z());
            V2OrogenicResponseField.Sample collisionSample = collisionDiagnostic.sample();
            V2SubductionField.Sample subductionSample = subductionDiagnostic.sample();
            double collisionMode = 0.0, uplift = 0.0;
            for (V2OrogenicResponseField.EdgeContribution term : collisionDiagnostic.edgeContributions()) {
                assertValidEdgeBudget(term.modeWeights());
                collisionMode += term.collisionModeWeight();
                uplift += term.orogenicE();
            }
            double subductionMode = 0.0, trench = 0.0, arc = 0.0;
            double collisionInSlab = 0.0, oceanOcean = 0.0, continentalRift = 0.0;
            double oceanRidge = 0.0, mixedDivergence = 0.0, transform = 0.0;
            for (V2SubductionField.EdgeContribution term : subductionDiagnostic.edgeContributions()) {
                assertValidEdgeBudget(term.modeWeights());
                subductionMode += term.subductionModeWeight();
                collisionInSlab += term.collisionModeWeight();
                oceanOcean += term.oceanOceanConvergenceWeight();
                continentalRift += term.continentalRiftWeight();
                oceanRidge += term.oceanRidgeWeight();
                mixedDivergence += term.mixedDivergenceWeight();
                transform += term.transformWeight();
                trench += term.trenchE();
                arc += term.arcE();
            }
            assertClose(collisionMode, collisionSample.collisionModeWeight(), "collision mode reconstruction");
            assertClose(uplift, collisionSample.orogenicE(), "collision uplift reconstruction");
            assertClose(subductionMode, subductionSample.subductionModeWeight(), "subduction mode reconstruction");
            assertClose(collisionInSlab, subductionSample.collisionModeWeight(), "subduction collision-mode reconstruction");
            assertClose(oceanOcean, subductionSample.oceanOceanConvergenceWeight(), "ocean-ocean mode reconstruction");
            assertClose(continentalRift, subductionSample.continentalRiftWeight(), "continental-rift mode reconstruction");
            assertClose(oceanRidge, subductionSample.oceanRidgeWeight(), "ocean-ridge mode reconstruction");
            assertClose(mixedDivergence, subductionSample.mixedDivergenceWeight(), "mixed-divergence mode reconstruction");
            assertClose(transform, subductionSample.transformWeight(), "transform mode reconstruction");
            assertClose(trench, subductionSample.trenchE(), "trench reconstruction");
            assertClose(arc, subductionSample.arcE(), "arc reconstruction");
            checked++;
        }
        if (checked < 100) throw new AssertionError("too few points checked for edge contribution reconstruction");
    }

    private static void assertValidEdgeBudget(V2BoundaryModeAllocator.Weights weights) {
        double[] modes = {weights.collision(), weights.subduction(), weights.oceanOceanConvergence(),
                weights.continentalRift(), weights.oceanRidge(), weights.mixedDivergence(), weights.transform()};
        for (double mode : modes) {
            if (!Double.isFinite(mode) || mode < -1.0e-12) {
                throw new AssertionError("edge mode budget contains a non-finite or negative share");
            }
        }
        if (weights.total() > 1.0 + 1.0e-12
                || (weights.collision() > 0.0 && weights.subduction() > 0.0)) {
            throw new AssertionError("edge mode budget exceeded one or allocated collision and subduction together");
        }
    }

    private static void assertClose(double actual, double expected, String label) {
        if (Math.abs(actual - expected) > 1.0e-12) {
            throw new AssertionError(label + " differs: terms=" + actual + " sample=" + expected);
        }
    }

    private static void assertFileClose(double actual, double expected, String label) {
        if (Math.abs(actual - expected) > 2.0e-10) {
            throw new AssertionError(label + " differs in exported TSV: parts=" + actual + " sample=" + expected);
        }
    }

    private static void checkPreviewOutput() throws IOException {
        String[] args = {"--size", "32", "--blocks-per-pixel", "1200", "--origin-x", "-18600",
                "--origin-z", "-18600", "--output", "subduction-contract"};
        V2SubductionPreview.main(args);
        Path output = Path.of("build", "v2-preview", "subduction-contract");
        for (String layer : new String[]{"boundary-mode-edges", "subduction-profile-attribution", "mode-collision", "mode-subduction", "mode-unmodeled", "mode-transform",
                "subduction-polarity-confidence", "subduction-ocean-continent-gate",
                "subduction-low-plate-continental", "subduction-high-plate-continental",
                "subduction-continentward-x", "subduction-continentward-z", "subduction-trench-e",
                "subduction-forearc-weight", "subduction-arc-e", "subduction-net-e",
                "base-e-before-subduction", "base-e-after-subduction", "subduction-profile"}) {
            Path png = output.resolve(layer + ".png");
            Path jsonPath = output.resolve(layer + ".json");
            if (!Files.exists(png) || ImageIO.read(png.toFile()) == null) {
                throw new AssertionError("subduction preview PNG is missing or unreadable: " + png);
            }
            String json = Files.readString(jsonPath);
            String referenced = jsonValue(json, "png");
            Path resolved = Path.of("build", "v2-preview").toAbsolutePath().resolve(referenced).normalize();
            if (!resolved.equals(png.toAbsolutePath().normalize()) || countKey(json, "png") != 1
                    || countKey(json, "landSeaMask") != 1 || countKey(json, "minecraftYMapping") != 1
                    || !json.contains("\"parametersAreCandidates\": true")) {
                throw new AssertionError("subduction preview metadata is inconsistent: " + layer);
            }
            if (layer.startsWith("mode-")) {
                String scale = "\"fixedColorScale\": {\"min\": 0.00000000000, \"max\": 1.00000000000}";
                if (!json.contains(scale)) {
                    throw new AssertionError("mode preview must use the full allocated-weight color scale: " + layer);
                }
            }
        }
        String[] edgeLines = Files.readString(output.resolve("boundary-mode-edges.tsv")).split("\\R");
        if (edgeLines.length < 2 || edgeLines[0].split("\\t", -1).length != 18
                || edgeLines[1].split("\\t", -1).length != 18) {
            throw new AssertionError("per-edge mode TSV columns do not match its header");
        }
        String[] edgeHeader = edgeLines[0].split("\\t", -1);
        if (!"dominantModeClass".equals(edgeHeader[7]) || !"budgetTotal".equals(edgeHeader[17])) {
            throw new AssertionError("per-edge mode TSV is missing class or budget columns");
        }
        for (int line = 1; line < edgeLines.length; line++) {
            if (edgeLines[line].isBlank()) continue;
            String[] columns = edgeLines[line].split("\\t", -1);
            if (columns.length != 18) throw new AssertionError("per-edge mode TSV row has an unexpected column count");
            double collision = Double.parseDouble(columns[10]);
            double subduction = Double.parseDouble(columns[11]);
            double budget = Double.parseDouble(columns[17]);
            if (budget < -1.0e-12 || budget > 1.0 + 1.0e-12
                    || (collision > 0.0 && subduction > 0.0)) {
                throw new AssertionError("per-edge mode TSV violates budget or collision/subduction exclusivity");
            }
        }
        Path profileTsv = output.resolve("subduction-profile.tsv");
        if (!Files.exists(profileTsv)) throw new AssertionError("subduction profile TSV was not written");
        String[] profileLines = Files.readString(profileTsv).split("\\R");
        if (profileLines.length < 2 || profileLines[0].split("\\t", -1).length != 27
                || profileLines[1].split("\\t", -1).length != 27
                || !profileLines[0].contains("selectedCollisionMode")
                || !profileLines[0].contains("otherSubductionMode")) {
            throw new AssertionError("subduction profile TSV attribution columns do not match its header");
        }
        for (int line = 1; line < profileLines.length; line++) {
            if (profileLines[line].isBlank()) continue;
            String[] columns = profileLines[line].split("\\t", -1);
            if (columns.length != 27) throw new AssertionError("subduction profile TSV row has an unexpected column count");
            assertFileClose(Double.parseDouble(columns[17]) + Double.parseDouble(columns[18]),
                    Double.parseDouble(columns[5]), "collision mode attribution");
            assertFileClose(Double.parseDouble(columns[19]) + Double.parseDouble(columns[20]),
                    Double.parseDouble(columns[6]), "subduction mode attribution");
            assertFileClose(Double.parseDouble(columns[21]) + Double.parseDouble(columns[22]),
                    Double.parseDouble(columns[4]), "collision uplift attribution");
            assertFileClose(Double.parseDouble(columns[23]) + Double.parseDouble(columns[24]),
                    Double.parseDouble(columns[12]), "trench attribution");
            assertFileClose(Double.parseDouble(columns[25]) + Double.parseDouble(columns[26]),
                    Double.parseDouble(columns[14]), "arc attribution");
        }
        BufferedImage profileImage = ImageIO.read(output.resolve("subduction-profile.png").toFile());
        int expectedHeight = 82 + 13 * (72 + 20) + 42;
        if (profileImage.getWidth() != 1200 || profileImage.getHeight() != expectedHeight) {
            throw new AssertionError("subduction profile canvas does not fit all 13 tracks");
        }
        BufferedImage attribution = ImageIO.read(output.resolve("subduction-profile-attribution.png").toFile());
        int expectedAttributionHeight = 82 + 10 * (72 + 20) + 42 + 24;
        String attributionJson = Files.readString(output.resolve("subduction-profile-attribution.json"));
        if (attribution == null || attribution.getWidth() != 1200
                || attribution.getHeight() != expectedAttributionHeight
                || !attributionJson.contains("selected edge and sum of all other edges")
                || !attributionJson.contains("total responseWeight")
                || !attributionJson.contains("\"trackRanges\": [[0.00000000000, 1.00000000000]")
                || !attributionJson.contains("[-0.100000000000, 0.00000000000]")) {
            throw new AssertionError("subduction attribution preview is missing or has incorrect normalization metadata");
        }
        String profileJson = Files.readString(output.resolve("subduction-profile.json"));
        if (!profileJson.contains("\"profileTrackCount\": 13")
                || !profileJson.contains("\"aggregation\": \"all neighboring edge contributions combined\"")) {
            throw new AssertionError("composite profile metadata does not distinguish neighboring-edge aggregation");
        }
        String summary = Files.readString(output.resolve("summary.json"));
        if (countKey(summary, "png") != 0 || !summary.contains("\"enumeratedEdges\"")
                || !summary.contains("\"openPairs\"") || !summary.contains("\"ambiguousPairs\"")) {
            throw new AssertionError("subduction summary metadata should be JSON-only and report edge completeness");
        }
    }

    private static int countKey(String json, String key) {
        return json.split("\\\"" + key + "\\\"\\s*:", -1).length - 1;
    }

    private static String jsonValue(String json, String key) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\\\"" + key + "\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"").matcher(json);
        if (!matcher.find()) throw new AssertionError("missing JSON key: " + key);
        return matcher.group(1);
    }

    private static Point[] reversed(Point[] points) {
        Point[] result = points.clone();
        for (int left = 0, right = result.length - 1; left < right; left++, right--) {
            Point current = result[left]; result[left] = result[right]; result[right] = current;
        }
        return result;
    }

    private static Point[] shuffled(Point[] points) {
        Point[] result = points.clone();
        SplittableRandom random = new SplittableRandom(SEED ^ 0x53485546464c45L);
        for (int i = result.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Point current = result[i]; result[i] = result[j]; result[j] = current;
        }
        return result;
    }

    private static long fingerprint(Map<Point, long[]> values, Point[] order) {
        long hash = 0xcbf29ce484222325L;
        for (Point point : order) for (long bits : values.get(point)) {
            hash ^= bits;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private static void expectIllegal(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("invalid or unsafe subduction operation was accepted");
    }

    private record Point(double x, double z) {
    }
}
