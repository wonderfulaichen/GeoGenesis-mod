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

/** Contract checks for deterministic, local and continuous convergent-orogen response. */
public final class V2OrogenicResponseContractCheck {
    private static final long SEED = 0x6f726f67656e6963L;
    private static final double SPACING = 3_200.0;

    private V2OrogenicResponseContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45));
        V2CrustField crust = new V2CrustField();
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField response = new V2OrogenicResponseField(plates, crust);
        V2SubductionField subduction = new V2SubductionField(plates, response.plateCrustField(),
                V2SubductionField.DEFAULT_PARAMETERS);
        V2TectonicHeightField combined = new V2TectonicHeightField(base);
        V2PreviewFrame frame = new V2PreviewFrame(-25_600.0, -19_200.0, 161, 240.0);
        V2OrogenicResponseField.Prepared prepared = response.prepare(SEED, frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        V2SubductionField.Prepared subductionPrepared = subduction.prepare(SEED,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        Point[] points = points(frame);
        Map<Point, long[]> expected = capture(combined, prepared, points, true);
        assertSame(expected, capture(combined, prepared, points, true));
        assertSame(expected, capture(combined, prepared, reversed(points), true));
        assertSame(expected, capture(combined, prepared, shuffled(points), true));
        assertSame(expected, captureParallel(combined, prepared, points, true));
        checkWindowSplit(response, combined);
        checkBaseToggle(combined, prepared, points);
        checkResponseRules(prepared, points);
        checkEdgeModeExclusivity(prepared, subductionPrepared);
        checkContinuity(response, combined, frame);
        checkJunctionContribution(prepared);
        checkUnsafeInputs(response, prepared);
        checkPreviewOutput(combined, response, prepared);
        checkParameterizedPreviewOutput();
        System.out.printf("V2OrogenicResponseContractCheck PASS samples=%d edges=%d fingerprint=%016x%n",
                points.length, prepared.edges().size(), fingerprint(expected, points));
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
                                               V2OrogenicResponseField.Prepared prepared,
                                               Point[] points, boolean enabled) {
        Map<Point, long[]> result = new HashMap<>();
        for (Point point : points) result.put(point, bits(field.sample(SEED, point.x(), point.z(), prepared, enabled)));
        return result;
    }

    private static Map<Point, long[]> captureParallel(V2TectonicHeightField field,
                                                       V2OrogenicResponseField.Prepared prepared,
                                                       Point[] points, boolean enabled) {
        long[][] values = new long[points.length][];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            values[i] = bits(field.sample(SEED, point.x(), point.z(), prepared, enabled));
        });
        Map<Point, long[]> result = new HashMap<>();
        for (int i = 0; i < points.length; i++) result.put(points[i], values[i]);
        return result;
    }

    private static long[] bits(V2TectonicHeightField.Sample sample) {
        V2OrogenicResponseField.Sample response = sample.response();
        return new long[]{Double.doubleToRawLongBits(sample.baseE()),
                Double.doubleToRawLongBits(sample.orogenicE()),
                Double.doubleToRawLongBits(sample.finalE()),
                Double.doubleToRawLongBits(response.convergenceDrive()),
                Double.doubleToRawLongBits(response.lowSideContinentalProxy()),
                Double.doubleToRawLongBits(response.highSideContinentalProxy()),
                Double.doubleToRawLongBits(response.twoSidedCrustProxy()),
                Double.doubleToRawLongBits(response.effectiveDrive()),
                Double.doubleToRawLongBits(response.spatialSupport())};
    }

    private static void assertSame(Map<Point, long[]> expected, Map<Point, long[]> actual) {
        if (!expected.keySet().equals(actual.keySet())) throw new AssertionError("sample coordinates changed");
        for (Point point : expected.keySet()) {
            if (!Arrays.equals(expected.get(point), actual.get(point))) {
                throw new AssertionError("orogenic response depends on query order or execution at " + point);
            }
        }
    }

    private static void checkWindowSplit(V2OrogenicResponseField response, V2TectonicHeightField field) {
        double minX = -21_600.0, minZ = -18_400.0;
        double maxX = 19_200.0, maxZ = 22_400.0;
        V2OrogenicResponseField.Prepared whole = response.prepare(SEED, minX, minZ, maxX, maxZ);
        V2OrogenicResponseField.Prepared left = response.prepare(SEED, minX, minZ, 0.0, maxZ);
        V2OrogenicResponseField.Prepared right = response.prepare(SEED, 0.0, minZ, maxX, maxZ);
        V2OrogenicResponseField.Prepared expanded = response.prepare(SEED,
                minX - 4.0 * SPACING, minZ - 3.0 * SPACING,
                maxX + 5.0 * SPACING, maxZ + 4.0 * SPACING);
        for (int z = 0; z <= 20; z++) {
            for (int x = 0; x <= 20; x++) {
                double px = minX + (maxX - minX) * x / 20.0;
                double pz = minZ + (maxZ - minZ) * z / 20.0;
                V2OrogenicResponseField.Prepared part = px <= 0.0 ? left : right;
                long[] expected = bits(field.sample(SEED, px, pz, whole, true));
                long[] actual = bits(field.sample(SEED, px, pz, part, true));
                long[] larger = bits(field.sample(SEED, px, pz, expanded, true));
                if (!Arrays.equals(expected, actual)) throw new AssertionError("split-window response mismatch at " + px + "," + pz);
                if (!Arrays.equals(expected, larger)) throw new AssertionError("expanded-window response mismatch at " + px + "," + pz);
            }
        }
        Point isolated = new Point(8_000.0, 8_000.0);
        V2OrogenicResponseField.Prepared point = response.prepare(SEED,
                isolated.x(), isolated.z(), isolated.x(), isolated.z());
        if (!Arrays.equals(bits(field.sample(SEED, isolated.x(), isolated.z(), whole, true)),
                bits(field.sample(SEED, isolated.x(), isolated.z(), point, true)))) {
            throw new AssertionError("point-window response differs from a containing window");
        }
    }

    private static void checkBaseToggle(V2TectonicHeightField field,
                                        V2OrogenicResponseField.Prepared prepared, Point[] points) {
        for (Point point : points) {
            V2TectonicHeightField.Sample disabled = field.sample(SEED, point.x(), point.z(), prepared, false);
            V2TectonicHeightField.Sample enabled = field.sample(SEED, point.x(), point.z(), prepared, true);
            if (Double.doubleToRawLongBits(disabled.finalE()) != Double.doubleToRawLongBits(disabled.baseE())
                    || Math.abs((enabled.finalE() - enabled.baseE()) - enabled.orogenicE()) > 1.0e-15) {
                throw new AssertionError("response toggle does not preserve the base-height contract");
            }
        }
    }

    private static void checkResponseRules(V2OrogenicResponseField.Prepared prepared, Point[] points) {
        int active = 0;
        double max = 0.0;
        for (Point point : points) {
            V2OrogenicResponseField.Sample sample = prepared.sample(point.x(), point.z());
            for (double value : new double[]{sample.convergenceDrive(), sample.lowSideContinentalProxy(),
                    sample.highSideContinentalProxy(), sample.twoSidedCrustProxy(), sample.effectiveDrive(),
                    sample.spatialSupport(), sample.orogenicE()}) {
                if (!Double.isFinite(value)) throw new AssertionError("response contains non-finite value");
            }
            if (sample.convergenceDrive() < 0.0 || sample.convergenceDrive() > sample.spatialSupport() + 1.0e-12
                    || sample.lowSideContinentalProxy() < 0.0
                    || sample.lowSideContinentalProxy() > sample.spatialSupport() + 1.0e-12
                    || sample.highSideContinentalProxy() < 0.0
                    || sample.highSideContinentalProxy() > sample.spatialSupport() + 1.0e-12
                    || sample.twoSidedCrustProxy() < 0.0
                    || sample.twoSidedCrustProxy() > sample.spatialSupport() + 1.0e-12
                    || sample.effectiveDrive() < 0.0
                    || sample.effectiveDrive() > sample.spatialSupport() + 1.0e-12
                    || sample.spatialSupport() < 0.0 || sample.spatialSupport() > 1.0
                    || sample.orogenicE() < 0.0
                    || sample.orogenicE() > V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE()
                    || Math.abs(sample.orogenicE() - V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE()
                    * sample.effectiveDrive()) > 1.0e-14) {
                throw new AssertionError("response outside its candidate range or drive composition contract");
            }
            if (sample.orogenicE() > 0.0) active++;
            max = Math.max(max, sample.orogenicE());
        }
        if (active == 0 || !(max > 0.0)) throw new AssertionError("test window contains no active continental convergence response");
        assertModes(0.7, 0.0, true, true, 0.85, 0.7 / 0.85, 0.0);
        assertModes(0.7, 0.0, true, false, 0.85, 0.0, 0.7 / 0.85);
        assertModes(0.7, 0.0, false, false, 0.85, 0.0, 0.0);
        assertModes(-0.7, 0.0, true, true, 0.85, 0.0, 0.0);
        assertModes(-0.7, 0.0, false, false, 0.85, 0.0, 0.0);
        assertModes(0.0, 0.7, true, false, 0.85, 0.0, 0.0);
        V2BoundaryModeAllocator.Weights oblique = V2BoundaryModeAllocator.allocate(
                0.7, 0.7, true, true, 0.85);
        if (oblique.collision() <= 0.0 || oblique.transform() <= 0.0
                || oblique.total() > 1.0 + 1.0e-12) {
            throw new AssertionError("oblique boundary did not share a bounded normal/shear budget");
        }
    }

    private static void assertModes(double normal, double shear, boolean lowContinental,
                                     boolean highContinental, double reference,
                                     double collision, double subduction) {
        V2BoundaryModeAllocator.Weights forward = V2BoundaryModeAllocator.allocate(normal, shear,
                lowContinental, highContinental, reference);
        V2BoundaryModeAllocator.Weights reversed = V2BoundaryModeAllocator.allocate(normal, shear,
                highContinental, lowContinental, reference);
        if (Math.abs(forward.collision() - collision) > 1.0e-12
                || Math.abs(forward.subduction() - subduction) > 1.0e-12
                || Math.abs(forward.collision() + forward.subduction()) > 1.0 + 1.0e-12
                || Math.abs(forward.collision() - reversed.collision()) > 1.0e-12
                || Math.abs(forward.subduction() - reversed.subduction()) > 1.0e-12
                || forward.total() > 1.0 + 1.0e-12) {
            throw new AssertionError("boundary mode allocation violated class, order, or total-budget rules");
        }
    }

    private static void checkContinuity(V2OrogenicResponseField response,
                                        V2TectonicHeightField field, V2PreviewFrame frame) {
        double maxJump = 0.0;
        double maxDriveJump = 0.0;
        double maxCrustJump = 0.0;
        double step = 4.0;
        V2OrogenicResponseField.Prepared prepared = response.prepare(SEED, frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        for (int i = 1; i < 1_500; i++) {
            double x = frame.minX() + 300.0 + i * step;
            double z = frame.minZ() + 9_000.0 + 0.35 * i * step;
            V2OrogenicResponseField.Sample before = prepared.sample(x - step, z - 0.35 * step);
            V2OrogenicResponseField.Sample after = prepared.sample(x, z);
            maxJump = Math.max(maxJump, Math.abs(after.orogenicE() - before.orogenicE()));
            maxDriveJump = Math.max(maxDriveJump,
                    Math.abs(after.convergenceDrive() - before.convergenceDrive()));
            maxCrustJump = Math.max(maxCrustJump,
                    Math.abs(after.twoSidedCrustProxy() - before.twoSidedCrustProxy()));
        }
        if (!(maxJump < 0.002) || !(maxDriveJump < 0.02) || !(maxCrustJump < 0.02)) {
            throw new AssertionError("response channels are discontinuous: uplift=" + maxJump
                    + " drive=" + maxDriveJump + " crust=" + maxCrustJump);
        }
        Point center = new Point((frame.minX() + frame.maxX()) * 0.5, (frame.minZ() + frame.maxZ()) * 0.5);
        V2TectonicHeightField.Sample sample = field.sample(SEED, center.x(), center.z(), prepared, true);
        if (!Double.isFinite(sample.finalE())) throw new AssertionError("final tectonic height is not finite");
    }

    private static void checkEdgeModeExclusivity(V2OrogenicResponseField.Prepared collision,
                                                 V2SubductionField.Prepared subduction) {
        int continentalCollisionEdges = 0;
        int oceanContinentEdges = 0;
        int oceanOceanEdges = 0;
        for (BoundaryKinematics.KinematicEdge edge : collision.edges()) {
            BoundaryKinematics.Components components = edge.componentsAt(0.5);
            double rate = components.normalRate();
            if (!(rate > 0.0)) continue;
            V2BoundaryModeAllocator.Weights modes = collision.modeWeights(edge, rate,
                    components.signedShear());
            V2PlateCrustField.Sample low = collision.plateCrustField().plateSample(SEED, edge.low());
            V2PlateCrustField.Sample high = collision.plateCrustField().plateSample(SEED, edge.high());
            if (low.continental() && high.continental()) {
                if (!(modes.collision() > 0.0) || modes.subduction() != 0.0) {
                    throw new AssertionError("continental convergence did not exclusively receive collision mode");
                }
                continentalCollisionEdges++;
            } else if (low.continental() != high.continental()) {
                if (modes.collision() != 0.0 || !(modes.subduction() > 0.0)) {
                    throw new AssertionError("ocean-continent convergence did not exclusively receive subduction mode");
                }
                oceanContinentEdges++;
            } else {
                if (modes.collision() != 0.0 || modes.subduction() != 0.0
                        || modes.oceanOceanConvergence() <= 0.0) {
                    throw new AssertionError("ocean-ocean convergence was not kept in the unmodeled mode");
                }
                oceanOceanEdges++;
            }
        }
        if (continentalCollisionEdges == 0 || oceanContinentEdges == 0 || oceanOceanEdges == 0) {
            throw new AssertionError("mode contract did not cover all convergent plate-pair classes");
        }
        BoundaryKinematics.KinematicEdge edge = collision.edges().stream()
                .filter(candidate -> candidate.componentsAt(0.5).normalRate() > 0.0).findFirst().orElseThrow();
        BoundaryKinematics.Components components = edge.componentsAt(0.5);
        V2BoundaryModeAllocator.Weights collisionWeights = collision.modeWeights(edge,
                components.normalRate(), components.signedShear());
        V2BoundaryModeAllocator.Weights subductionWeights = subduction.modeWeights(edge,
                components.normalRate(), components.signedShear());
        if (Math.abs(collisionWeights.collision() - subductionWeights.collision()) > 1.0e-14
                || Math.abs(collisionWeights.subduction() - subductionWeights.subduction()) > 1.0e-14
                || Math.abs(collisionWeights.transform() - subductionWeights.transform()) > 1.0e-14) {
            throw new AssertionError("collision and subduction fields disagree on per-edge mode allocation");
        }
    }

    private static void checkJunctionContribution(V2OrogenicResponseField.Prepared prepared) {
        int tested = 0;
        for (PlateJunction junction : V2PlateTopology.junctions(prepared.plateField(), SEED,
                -25_000, -19_000, 13_000, 19_000)) {
            if (junction.xBlocks() < -25_600 || junction.xBlocks() > 13_040
                    || junction.zBlocks() < -19_200 || junction.zBlocks() > 19_440) continue;
            PlateCandidate.Key[] keys = {junction.plateA(), junction.plateB(), junction.plateC()};
            int[] tripleEdges = {0};
            double[] maximumDrive = {0.0};
            double[] maximumSpatialWeight = {0.0};
            preparedEdgesAt(prepared, junction.xBlocks(), junction.zBlocks(), (edge, qx, qz, distance, weight, rate) -> {
                PlatePair pair = edge.geometry().pair();
                if (sharedPlateCount(pair, keys) == 2) tripleEdges[0]++;
                double shear = edge.componentsAt(0.5).signedShear();
                V2BoundaryModeAllocator.Weights modes = prepared.modeWeights(edge, rate, shear);
                maximumDrive[0] = Math.max(maximumDrive[0], modes.collision());
                maximumSpatialWeight[0] = Math.max(maximumSpatialWeight[0], weight);
            });
            V2OrogenicResponseField.Sample sample = prepared.sample(junction.xBlocks(), junction.zBlocks());
            if (tripleEdges[0] < 3 || sample.edgeCount() < 3) {
                throw new AssertionError("triple-junction response dropped one or more edge contributions");
            }
            double maximumAllowed = V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE()
                    * maximumDrive[0] * maximumSpatialWeight[0];
            if (sample.orogenicE() > maximumAllowed + 1.0e-12) {
                throw new AssertionError("triple-junction uplift exceeds the strongest single-edge bound");
            }
            tested++;
            if (tested >= 8) break;
        }
        if (tested < 3) throw new AssertionError("too few triple junctions were tested in the prepared index");
    }

    private static void preparedEdgesAt(V2OrogenicResponseField.Prepared prepared, double x, double z,
                                        EdgeSampleConsumer consumer) {
        prepared.forEachContribution(x, z, (edge, qx, qz, distance, weight, rate, shear) ->
                consumer.accept(edge, qx, qz, distance, weight, rate));
    }

    private static int sharedPlateCount(PlatePair pair, PlateCandidate.Key[] keys) {
        int count = 0;
        for (PlateCandidate.Key key : keys) if (pair.contains(key)) count++;
        return count;
    }

    @FunctionalInterface
    private interface EdgeSampleConsumer {
        void accept(BoundaryKinematics.KinematicEdge edge, double qx, double qz,
                    double distance, double spatialWeight, double normalRate);
    }

    private static void checkUnsafeInputs(V2OrogenicResponseField response,
                                         V2OrogenicResponseField.Prepared prepared) {
        expectIllegal(() -> response.prepare(SEED, 1.0, 2.0, Double.NaN, 3.0));
        expectIllegal(() -> prepared.sample(Double.NaN, 0.0));
        expectIllegal(() -> prepared.sample(1.0e9, 0.0));
        expectIllegal(() -> V2PreviewOutput.resolvePng(Path.of("..", "escape.png")));
        if (Files.exists(Path.of("build", "escape.png"))) throw new AssertionError("unsafe output was written");
    }

    private static void checkPreviewOutput(V2TectonicHeightField field,
                                           V2OrogenicResponseField response,
                                           V2OrogenicResponseField.Prepared prepared) throws IOException {
        V2PreviewFrame frame = new V2PreviewFrame(-800.0, -640.0, 48, 32.0);
        V2OrogenicResponseField.Prepared small = response.prepare(SEED, frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < frame.size(); y++) {
            for (int x = 0; x < frame.size(); x++) {
                double e = field.sample(SEED, frame.centerX(x), frame.centerZ(y), small, true).finalE();
                int color = (int) Math.round(Math.max(0.0, Math.min(1.0, (e + 0.35) / 0.70)) * 255.0);
                image.setRGB(x, y, (color << 16) | (color << 8) | color);
            }
        }
        Path relative = Path.of("orogenic-contract", "orogenic-contract.png");
        Path output = V2PreviewOutput.resolvePng(relative);
        String metadata = V2PreviewMetadata.jsonWithImage(SEED, frame,
                Path.of("build", "v2-preview").toAbsolutePath(),
                relative.toString(),
                "convergent-uplift-envelope-candidate-not-minecraft-terrain", "orogenic-contract",
                "  \"landSeaMask\": false", "  \"minecraftYMapping\": false",
                "  \"parametersAreCandidates\": true");
        Path jsonPath = output.resolveSibling("orogenic-contract.json");
        Files.deleteIfExists(jsonPath);
        V2PreviewOutput.write(output, image, metadata);
        BufferedImage read = ImageIO.read(output.toFile());
        String json = Files.readString(jsonPath);
        String png = jsonValue(json, "png");
        Path metadataPng = Path.of("build", "v2-preview").toAbsolutePath().resolve(png);
        if (read == null || read.getWidth() != 48 || !json.contains("convergent-uplift-envelope-candidate")
                || !json.contains("\"minecraftYMapping\": false")
                || !metadataPng.normalize().equals(output.toAbsolutePath().normalize())
                || countKey(json, "minecraftYMapping") != 1
                || countKey(json, "png") != 1) {
            throw new AssertionError("orogenic preview output or metadata is invalid: png=" + png
                    + " expected=" + output.toAbsolutePath().normalize()
                    + " mappingKeys=" + countKey(json, "minecraftYMapping")
                    + " pngKeys=" + countKey(json, "png"));
        }
    }

    private static void checkParameterizedPreviewOutput() throws IOException {
        String[] args = {"--size", "32", "--blocks-per-pixel", "64", "--origin-x", "-4096",
                "--origin-z", "-4096", "--max-uplift-e", "0.08", "--output", "orogenic-contract-parameterized"};
        V2OrogenicResponsePreview.main(args);
        Path outputDirectory = Path.of("build", "v2-preview", "orogenic-contract-parameterized");
        String upliftJson = Files.readString(outputDirectory.resolve("orogenic-e.json"));
        String upliftPath = jsonValue(upliftJson, "png");
        Path resolvedUpliftPath = Path.of("build", "v2-preview").toAbsolutePath().resolve(upliftPath);
        if (!Files.exists(resolvedUpliftPath) || countKey(upliftJson, "png") != 1
                || !upliftJson.contains("\"maxUpliftE\": 0.0800000000000")
                || !upliftJson.contains("\"fixedColorScale\": {\"min\": 0.00000000000, \"max\": 0.0800000000000}")) {
            throw new AssertionError("parameterized uplift preview metadata or color scale is inconsistent");
        }
        String summary = Files.readString(outputDirectory.resolve("summary.json"));
        if (countKey(summary, "png") != 0 || !summary.contains("\"openPairs\"")) {
            throw new AssertionError("summary metadata must be JSON-only and include edge completeness counts");
        }
        for (String imageName : new String[]{"base-e-before", "orogenic-drive", "orogenic-effective-drive",
                "orogenic-support", "orogenic-crust-low", "orogenic-crust-high",
                "orogenic-crust-two-sided", "mode-collision", "mode-subduction", "mode-unmodeled",
                "mode-transform", "orogenic-e", "base-e-after", "orogenic-profile"}) {
            String metadata = Files.readString(outputDirectory.resolve(imageName + ".json"));
            String imagePath = jsonValue(metadata, "png");
            Path resolved = Path.of("build", "v2-preview").toAbsolutePath().resolve(imagePath);
            if (!Files.exists(resolved) || countKey(metadata, "png") != 1
                    || countKey(metadata, "landSeaMask") != 1
                    || countKey(metadata, "minecraftYMapping") != 1) {
                throw new AssertionError("preview metadata does not point to exactly one existing PNG: " + imageName);
            }
        }
    }

    private static int countKey(String json, String key) {
        return json.split("\\\"" + key + "\\\"\\s*:", -1).length - 1;
    }

    private static String jsonValue(String json, String key) {
        String marker = "\\\"" + key + "\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(marker).matcher(json);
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
        throw new AssertionError("invalid or unsafe orogenic operation was accepted");
    }

    private record Point(double x, double z) {
    }
}
