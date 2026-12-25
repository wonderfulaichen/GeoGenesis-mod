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

/** Contract checks for deterministic, bounded continental-rift and ocean-ridge responses. */
public final class V2DivergenceResponseContractCheck {
    private static final long SEED = 0x646976657267656eL;
    private static final double SPACING = 3_200.0;

    private V2DivergenceResponseContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45));
        V2PlateCrustField crust = new V2PlateCrustField();
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField collision = new V2OrogenicResponseField(plates, crust.localVariationField());
        V2SubductionField subduction = new V2SubductionField(plates, crust,
                V2SubductionField.DEFAULT_PARAMETERS);
        V2DivergenceResponseField divergence = new V2DivergenceResponseField(plates, crust);
        V2TectonicHeightField field = new V2TectonicHeightField(base);
        V2PreviewFrame frame = new V2PreviewFrame(-25_600.0, -19_200.0, 161, 240.0);
        V2OrogenicResponseField.Prepared collisionPrepared = collision.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        V2SubductionField.Prepared subductionPrepared = subduction.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        V2DivergenceResponseField.Prepared prepared = divergence.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        Point[] points = points(frame);
        Map<Point, long[]> expected = capture(field, collisionPrepared, subductionPrepared, prepared, points, true);
        assertSame(expected, capture(field, collisionPrepared, subductionPrepared, prepared, points, true));
        assertSame(expected, capture(field, collisionPrepared, subductionPrepared, prepared, reversed(points), true));
        assertSame(expected, capture(field, collisionPrepared, subductionPrepared, prepared, shuffled(points), true));
        assertSame(expected, captureParallel(field, collisionPrepared, subductionPrepared, prepared, points));
        checkWindowSplit(divergence, frame);
        checkToggles(field, collisionPrepared, subductionPrepared, prepared, points);
        checkResponseRanges(prepared, collisionPrepared, subductionPrepared, points);
        checkContinuity(prepared, frame);
        checkProfileShapes(prepared, divergence);
        checkEndpointTaper(prepared);
        checkContributionReconstruction(prepared, points);
        checkPreviewOutput();
        System.out.printf("V2DivergenceResponseContractCheck PASS samples=%d edges=%d fingerprint=%016x%n",
                points.length, prepared.edges().size(), fingerprint(expected, points));
    }

    private static Point[] points(V2PreviewFrame frame) {
        Point[] points = new Point[768];
        SplittableRandom random = new SplittableRandom(SEED ^ 0x44495650524f4245L);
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
                                               V2DivergenceResponseField.Prepared divergence,
                                               Point[] points, boolean enabled) {
        Map<Point, long[]> values = new HashMap<>();
        for (Point point : points) values.put(point, bits(field.sample(SEED, point.x(), point.z(),
                collision, subduction, divergence, true, true, enabled)));
        return values;
    }

    private static Map<Point, long[]> captureParallel(V2TectonicHeightField field,
                                                       V2OrogenicResponseField.Prepared collision,
                                                       V2SubductionField.Prepared subduction,
                                                       V2DivergenceResponseField.Prepared divergence,
                                                       Point[] points) {
        long[][] samples = new long[points.length][];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            samples[i] = bits(field.sample(SEED, point.x(), point.z(), collision,
                    subduction, divergence, true, true, true));
        });
        Map<Point, long[]> values = new HashMap<>();
        for (int i = 0; i < points.length; i++) values.put(points[i], samples[i]);
        return values;
    }

    private static long[] bits(V2TectonicHeightField.DivergenceSample sample) {
        V2DivergenceResponseField.Sample d = sample.divergence();
        return new long[]{Double.doubleToRawLongBits(sample.baseE()),
                Double.doubleToRawLongBits(sample.orogenicE()),
                Double.doubleToRawLongBits(sample.subductionE()),
                Double.doubleToRawLongBits(sample.divergenceE()),
                Double.doubleToRawLongBits(sample.finalE()),
                Double.doubleToRawLongBits(d.riftModeWeight()),
                Double.doubleToRawLongBits(d.ridgeModeWeight()),
                Double.doubleToRawLongBits(d.riftValleyE()),
                Double.doubleToRawLongBits(d.riftShoulderE()),
                Double.doubleToRawLongBits(d.ridgeSwellE()),
                Double.doubleToRawLongBits(d.ridgeAxialE())};
    }

    private static void assertSame(Map<Point, long[]> expected, Map<Point, long[]> actual) {
        if (!expected.keySet().equals(actual.keySet())) throw new AssertionError("sample coordinates changed");
        for (Point point : expected.keySet()) {
            if (!Arrays.equals(expected.get(point), actual.get(point))) {
                throw new AssertionError("divergence response depends on query order or execution at " + point);
            }
        }
    }

    private static void checkWindowSplit(V2DivergenceResponseField field, V2PreviewFrame frame) {
        double minX = frame.minX(), minZ = frame.minZ(), maxX = frame.maxX(), maxZ = frame.maxZ();
        V2DivergenceResponseField.Prepared whole = field.prepare(SEED, minX, minZ, maxX, maxZ);
        V2DivergenceResponseField.Prepared left = field.prepare(SEED, minX, minZ, 0.0, maxZ);
        V2DivergenceResponseField.Prepared right = field.prepare(SEED, 0.0, minZ, maxX, maxZ);
        V2DivergenceResponseField.Prepared expanded = field.prepare(SEED,
                minX - SPACING, minZ - SPACING, maxX + SPACING, maxZ + SPACING);
        for (int z = 0; z <= 12; z++) {
            for (int x = 0; x <= 12; x++) {
                double px = minX + (maxX - minX) * x / 12.0;
                double pz = minZ + (maxZ - minZ) * z / 12.0;
                V2DivergenceResponseField.Prepared part = px <= 0.0 ? left : right;
                if (!Arrays.equals(bits(whole.sample(px, pz)), bits(part.sample(px, pz)))
                        || !Arrays.equals(bits(whole.sample(px, pz)), bits(expanded.sample(px, pz)))) {
                    throw new AssertionError("divergence response changes with prepared window at " + px + "," + pz);
                }
            }
        }
        Point point = new Point(8_000.0, 8_000.0);
        V2DivergenceResponseField.Prepared isolated = field.prepare(SEED, point.x(), point.z(), point.x(), point.z());
        if (!Arrays.equals(bits(whole.sample(point.x(), point.z())), bits(isolated.sample(point.x(), point.z())))) {
            throw new AssertionError("point-window divergence differs from containing window");
        }
    }

    private static long[] bits(V2DivergenceResponseField.Sample sample) {
        return new long[]{Double.doubleToRawLongBits(sample.riftValleyE()),
                Double.doubleToRawLongBits(sample.riftShoulderE()),
                Double.doubleToRawLongBits(sample.ridgeSwellE()),
                Double.doubleToRawLongBits(sample.ridgeAxialE()),
                Double.doubleToRawLongBits(sample.divergenceE()),
                Double.doubleToRawLongBits(sample.riftModeWeight()),
                Double.doubleToRawLongBits(sample.ridgeModeWeight()),
                Double.doubleToRawLongBits(sample.mixedDivergenceModeWeight())};
    }

    private static void checkToggles(V2TectonicHeightField field,
                                     V2OrogenicResponseField.Prepared collision,
                                     V2SubductionField.Prepared subduction,
                                     V2DivergenceResponseField.Prepared divergence, Point[] points) {
        for (Point point : points) {
            V2TectonicHeightField.DivergenceSample off = field.sample(SEED, point.x(), point.z(), collision,
                    subduction, divergence, true, true, false);
            V2TectonicHeightField.DivergenceSample on = field.sample(SEED, point.x(), point.z(), collision,
                    subduction, divergence, true, true, true);
            if (off.divergenceE() != 0.0
                    || Math.abs(on.finalE() - off.finalE() - on.divergenceE()) > 1.0e-14
                    || Double.doubleToRawLongBits(off.baseE()) != Double.doubleToRawLongBits(on.baseE())
                    || Double.doubleToRawLongBits(off.orogenicE()) != Double.doubleToRawLongBits(on.orogenicE())
                    || Double.doubleToRawLongBits(off.subductionE()) != Double.doubleToRawLongBits(on.subductionE())) {
                throw new AssertionError("divergence toggle changes another height channel");
            }
            if (Math.abs(off.finalE() - off.baseE() - off.orogenicE() - off.subductionE()) > 1.0e-14
                    || Math.abs(on.finalE() - on.baseE() - on.orogenicE() - on.subductionE() - on.divergenceE()) > 1.0e-14) {
                throw new AssertionError("divergence toggle violates height composition");
            }
        }
    }

    private static void checkResponseRanges(V2DivergenceResponseField.Prepared prepared,
                                            V2OrogenicResponseField.Prepared collision,
                                            V2SubductionField.Prepared subduction, Point[] points) {
        V2DivergenceResponseField.Parameters p = V2DivergenceResponseField.DEFAULT_PARAMETERS;
        boolean rift = false, ridge = false;
        for (Point point : points) {
            V2DivergenceResponseField.Sample d = prepared.sample(point.x(), point.z());
            V2OrogenicResponseField.Sample c = collision.sample(point.x(), point.z());
            V2SubductionField.Sample s = subduction.sample(point.x(), point.z());
            for (double value : new double[]{d.riftModeWeight(), d.ridgeModeWeight(), d.mixedDivergenceModeWeight(),
                    d.riftValleyE(), d.riftShoulderE(), d.ridgeSwellE(), d.ridgeAxialE(), d.divergenceE()}) {
                if (!Double.isFinite(value)) throw new AssertionError("divergence response contains non-finite value");
            }
            if (d.riftModeWeight() < 0.0 || d.ridgeModeWeight() < 0.0
                    || d.mixedDivergenceModeWeight() < 0.0
                    || d.riftModeWeight() + d.ridgeModeWeight() + d.mixedDivergenceModeWeight() > 1.0 + 1.0e-12
                    || d.riftValleyE() > 1.0e-12 || d.riftValleyE() < -p.maxRiftValleyE() - 1.0e-12
                    || d.riftShoulderE() < -1.0e-12 || d.riftShoulderE() > p.maxRiftShoulderE() + 1.0e-12
                    || d.ridgeSwellE() < -1.0e-12 || d.ridgeSwellE() > p.maxRidgeSwellE() + 1.0e-12
                    || d.ridgeAxialE() > 1.0e-12 || d.ridgeAxialE() < -p.maxRidgeAxialE() - 1.0e-12
                    || Math.abs(d.riftE() - d.riftValleyE() - d.riftShoulderE()) > 1.0e-14
                    || Math.abs(d.ridgeE() - d.ridgeSwellE() - d.ridgeAxialE()) > 1.0e-14
                    || Math.abs(d.divergenceE() - d.riftE() - d.ridgeE()) > 1.0e-14) {
                throw new AssertionError("divergence response violates share, sign, or amplitude bounds");
            }
            double collisionTotal = c.collisionModeWeight() + c.subductionModeWeight()
                    + c.oceanOceanConvergenceWeight() + c.continentalRiftWeight()
                    + c.oceanRidgeWeight() + c.mixedDivergenceWeight() + c.transformWeight();
            double subductionTotal = s.collisionModeWeight() + s.subductionModeWeight()
                    + s.oceanOceanConvergenceWeight() + s.continentalRiftWeight()
                    + s.oceanRidgeWeight() + s.mixedDivergenceWeight() + s.transformWeight();
            double divergenceTotal = d.riftModeWeight() + d.ridgeModeWeight() + d.mixedDivergenceModeWeight();
            if (collisionTotal > 1.0 + 1.0e-12 || subductionTotal > 1.0 + 1.0e-12
                    || divergenceTotal > 1.0 + 1.0e-12) {
                throw new AssertionError("a prepared response field exceeded its local allocated mode budget");
            }
            rift |= d.riftE() != 0.0;
            ridge |= d.ridgeE() != 0.0;
        }
        if (!rift || !ridge) throw new AssertionError("contract window lacks active rift or ridge response");
    }

    private static void checkProfileShapes(V2DivergenceResponseField.Prepared prepared,
                                           V2DivergenceResponseField field) {
        int riftChecked = 0, ridgeChecked = 0;
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            double normalRate = edge.componentsAt(0.5).normalRate();
            if (!(normalRate < 0.0)) continue;
            double x = geometry.midpointX(), z = geometry.midpointZ();
            if (riftChecked < 4) {
                if (prepared.modeWeights(edge, normalRate, edge.componentsAt(0.5).signedShear()).continentalRift() > 0.0) {
                    checkProfileSign(field, geometry, true);
                    riftChecked++;
                }
            }
            if (ridgeChecked < 4) {
                if (prepared.modeWeights(edge, normalRate, edge.componentsAt(0.5).signedShear()).oceanRidge() > 0.0) {
                    checkProfileSign(field, geometry, false);
                    ridgeChecked++;
                }
            }
            if (riftChecked >= 3 && ridgeChecked >= 3) break;
        }
        if (riftChecked < 3 || ridgeChecked < 3) throw new AssertionError("too few continental rift/ocean ridge profiles checked");
    }

    private static void checkContinuity(V2DivergenceResponseField.Prepared prepared,
                                        V2PreviewFrame frame) {
        double reach = SPACING * V2DivergenceResponseField.DEFAULT_PARAMETERS.reachFraction();
        double tangentExtension = SPACING
                * V2DivergenceResponseField.DEFAULT_PARAMETERS.endpointTaperFraction();
        int checkedEdges = 0;
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            BoundaryKinematics.Components motion = edge.componentsAt(0.5);
            V2BoundaryModeAllocator.Weights modes = prepared.modeWeights(edge,
                    motion.normalRate(), motion.signedShear());
            if (modes.continentalRift() == 0.0 && modes.oceanRidge() == 0.0) continue;
            double x = geometry.midpointX(), z = geometry.midpointZ();
            double nx = geometry.normalX(), nz = geometry.normalZ();
            if (!frame.contains(x - nx * reach, z - nz * reach)
                    || !frame.contains(x + nx * reach, z + nz * reach)) continue;
            checkContinuousPath(prepared, x - nx * reach, z - nz * reach,
                    2.0 * nx * reach, 2.0 * nz * reach, 256);

            double length = Math.hypot(geometry.x2() - geometry.x1(), geometry.z2() - geometry.z1());
            double tx = (geometry.x2() - geometry.x1()) / length;
            double tz = (geometry.z2() - geometry.z1()) / length;
            double startX = geometry.x1() - tx * tangentExtension;
            double startZ = geometry.z1() - tz * tangentExtension;
            double endX = geometry.x2() + tx * tangentExtension;
            double endZ = geometry.z2() + tz * tangentExtension;
            if (!frame.contains(startX, startZ) || !frame.contains(endX, endZ)) continue;
            int tangentSteps = Math.min(512, Math.max(256,
                    (int) Math.ceil((length + 2.0 * tangentExtension) / (SPACING / 256.0))));
            checkContinuousPath(prepared, startX, startZ, endX - startX, endZ - startZ, tangentSteps);
            if (++checkedEdges >= 4) break;
        }
        if (checkedEdges < 2) throw new AssertionError("too few interior divergent edges for continuity checks");
    }

    private static void checkContinuousPath(V2DivergenceResponseField.Prepared prepared,
                                            double startX, double startZ,
                                            double deltaX, double deltaZ, int steps) {
        double[] previous = responseSignature(prepared.sample(startX, startZ));
        for (int i = 1; i <= steps; i++) {
            double fraction = i / (double) steps;
            double[] current = responseSignature(prepared.sample(startX + deltaX * fraction,
                    startZ + deltaZ * fraction));
            for (int channel = 0; channel < current.length; channel++) {
                if (!Double.isFinite(current[channel])
                        || Math.abs(current[channel] - previous[channel]) > 0.01) {
                    throw new AssertionError("divergence response is discontinuous between adjacent samples");
                }
            }
            previous = current;
        }
    }

    private static double[] responseSignature(V2DivergenceResponseField.Sample sample) {
        return new double[]{sample.riftModeWeight(), sample.ridgeModeWeight(),
                sample.mixedDivergenceModeWeight(), sample.riftValleyE(), sample.riftShoulderE(),
                sample.ridgeSwellE(), sample.ridgeAxialE(), sample.divergenceE()};
    }

    private static void checkProfileSign(V2DivergenceResponseField field,
                                         PlateEdge edge, boolean rift) {
        double margin = 0.6 * SPACING;
        V2DivergenceResponseField.Prepared prepared = field.prepare(SEED,
                edge.midpointX() - margin, edge.midpointZ() - margin,
                edge.midpointX() + margin, edge.midpointZ() + margin);
        double x = edge.midpointX(), z = edge.midpointZ();
        double nx = edge.normalX(), nz = edge.normalZ();
        double half = 0.45 * SPACING;
            V2DivergenceResponseField.Sample center = prepared.sample(x, z);
            double shoulderOffset = V2DivergenceResponseField.DEFAULT_PARAMETERS.riftShoulderOffsetFraction();
            V2DivergenceResponseField.Sample shoulder = prepared.sample(x + nx * shoulderOffset * SPACING,
                    z + nz * shoulderOffset * SPACING);
            if (rift) {
                if (!(center.riftValleyE() < 0.0) || !(shoulder.riftShoulderE() > 0.0)) {
                    throw new AssertionError("continental rift must have an axial depression and positive shoulder");
                }
            } else if (!(center.ridgeSwellE() > 0.0) || !(center.ridgeE() > 0.0)) {
                throw new AssertionError("ocean ridge must have a positive broad swell");
            }
        double farEdgeContribution = edgeContributionAt(prepared, edge,
                x + nx * half, z + nz * half);
        if (Math.abs(farEdgeContribution) > 1.0e-12) {
            throw new AssertionError("divergent edge contributes outside its response reach");
        }
    }

    private static double edgeContributionAt(V2DivergenceResponseField.Prepared prepared,
                                             PlateEdge selected, double x, double z) {
        return prepared.diagnosticSample(x, z).edgeContributions().stream()
                .filter(term -> term.edge().geometry().pair().equals(selected.pair()))
                .mapToDouble(V2DivergenceResponseField.EdgeContribution::divergenceE).sum();
    }

    private static void checkEndpointTaper(V2DivergenceResponseField.Prepared prepared) {
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            double rate = edge.componentsAt(0.5).normalRate();
            V2BoundaryModeAllocator.Weights weights = prepared.modeWeights(edge, rate,
                    edge.componentsAt(0.5).signedShear());
            if (weights.continentalRift() == 0.0 && weights.oceanRidge() == 0.0) continue;
            PlateEdge geometry = edge.geometry();
            V2DivergenceResponseField field = new V2DivergenceResponseField(
                    new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45)),
                    new V2PlateCrustField());
            double margin = 0.6 * SPACING;
            V2DivergenceResponseField.Prepared endpointWindow = field.prepare(SEED,
                    Math.min(geometry.x1(), geometry.x2()) - margin,
                    Math.min(geometry.z1(), geometry.z2()) - margin,
                    Math.max(geometry.x1(), geometry.x2()) + margin,
                    Math.max(geometry.z1(), geometry.z2()) + margin);
            V2DivergenceResponseField.Sample first = endpointWindow.sample(geometry.x1(), geometry.z1());
            V2DivergenceResponseField.Sample second = endpointWindow.sample(geometry.x2(), geometry.z2());
            if (Math.abs(first.divergenceE()) > 1.0e-12 || Math.abs(second.divergenceE()) > 1.0e-12) {
                throw new AssertionError("divergence response is nonzero at Voronoi edge endpoint");
            }
            return;
        }
        throw new AssertionError("no divergent test edge found for endpoint taper");
    }

    private static void checkContributionReconstruction(V2DivergenceResponseField.Prepared prepared,
                                                        Point[] points) {
        int checked = 0;
        for (Point point : points) {
            V2DivergenceResponseField.DiagnosticSample diagnostic = prepared.diagnosticSample(point.x(), point.z());
            double rift = 0.0, ridge = 0.0, valley = 0.0, shoulder = 0.0, swell = 0.0, axial = 0.0;
            double mixed = 0.0;
            for (V2DivergenceResponseField.EdgeContribution term : diagnostic.edgeContributions()) {
                if (term.modeWeights().total() > 1.0 + 1.0e-12
                        || (term.modeWeights().collision() > 0.0 && term.modeWeights().subduction() > 0.0)) {
                    throw new AssertionError("edge budget exceeds one or overlaps collision and subduction");
                }
                rift += term.riftModeWeight();
                ridge += term.ridgeModeWeight();
                mixed += term.mixedDivergenceModeWeight();
                valley += term.riftValleyE();
                shoulder += term.riftShoulderE();
                swell += term.ridgeSwellE();
                axial += term.ridgeAxialE();
            }
            V2DivergenceResponseField.Sample sample = diagnostic.sample();
            assertClose(rift, sample.riftModeWeight(), "rift-mode reconstruction");
            assertClose(ridge, sample.ridgeModeWeight(), "ridge-mode reconstruction");
            assertClose(mixed, sample.mixedDivergenceModeWeight(), "mixed-divergence mode reconstruction");
            assertClose(valley, sample.riftValleyE(), "rift-valley reconstruction");
            assertClose(shoulder, sample.riftShoulderE(), "rift-shoulder reconstruction");
            assertClose(swell, sample.ridgeSwellE(), "ridge-swell reconstruction");
            assertClose(axial, sample.ridgeAxialE(), "ridge-axial reconstruction");
            checked++;
        }
        if (checked < 100) throw new AssertionError("too few points checked for edge-term reconstruction");
    }

    private static void assertClose(double actual, double expected, String label) {
        if (Math.abs(actual - expected) > 1.0e-12) {
            throw new AssertionError(label + " differs: terms=" + actual + " sample=" + expected);
        }
    }

    private static void checkPreviewOutput() throws IOException {
        V2DivergenceResponsePreview.main(new String[]{"--size", "32", "--blocks-per-pixel", "500",
                "--origin-x", "-25600", "--origin-z", "-19200", "--output", "divergence-contract"});
        Path output = Path.of("build", "v2-preview", "divergence-contract");
        String[] layers = {"rift-valley", "rift-shoulder", "ridge-swell", "ridge-axial",
                "rift-net-e", "ridge-net-e", "mode-continental-rift", "mode-ocean-ridge",
                "mode-mixed-divergence", "base-e-before-divergence", "base-e-after-divergence",
                "rift-profile", "ridge-profile", "rift-profile-attribution", "ridge-profile-attribution"};
        for (String layer : layers) {
            Path png = output.resolve(layer + ".png");
            if (ImageIO.read(png.toFile()) == null) throw new AssertionError("missing divergence PNG: " + png);
            String json = Files.readString(output.resolve(layer + ".json"));
            if (!json.contains("\"parametersAreCandidates\": true")
                    || !json.contains("\"landSeaMask\": false")
                    || !json.contains("\"minecraftYMapping\": false")
                    || countKey(json, "png") != 1) {
                throw new AssertionError("invalid divergence preview metadata: " + layer);
            }
        }
        for (String kind : new String[]{"rift", "ridge"}) {
            String[] lines = Files.readString(output.resolve(kind + "-profile.tsv")).split("\\R");
            if (lines.length < 2 || lines[0].split("\\t", -1).length != 19
                    || lines[1].split("\\t", -1).length != 19) {
                throw new AssertionError("divergence profile TSV has incorrect columns: " + kind);
            }
        }
        String summary = Files.readString(output.resolve("summary.json"));
        if (!summary.contains("\"openPairs\"") || !summary.contains("\"ambiguousPairs\"")
                || countKey(summary, "png") != 0) {
            throw new AssertionError("divergence summary must report edge completeness without image metadata");
        }
    }

    private static int countKey(String json, String key) {
        return json.split("\\\"" + key + "\\\"\\s*:", -1).length - 1;
    }

    private static Point[] reversed(Point[] points) {
        Point[] copy = points.clone();
        for (int left = 0, right = copy.length - 1; left < right; left++, right--) {
            Point current = copy[left]; copy[left] = copy[right]; copy[right] = current;
        }
        return copy;
    }

    private static Point[] shuffled(Point[] points) {
        Point[] copy = points.clone();
        SplittableRandom random = new SplittableRandom(SEED ^ 0x53485546464c45L);
        for (int i = copy.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Point current = copy[i]; copy[i] = copy[j]; copy[j] = current;
        }
        return copy;
    }

    private static long fingerprint(Map<Point, long[]> values, Point[] order) {
        long hash = 0xcbf29ce484222325L;
        for (Point point : order) for (long bits : values.get(point)) {
            hash ^= bits;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private record Point(double x, double z) {
    }
}
