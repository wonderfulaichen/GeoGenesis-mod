package com.geogenesis.worldgen.terrain.v2;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/** Headless preview of the pure-Java oceanic-to-continental subduction candidate. */
public final class V2SubductionPreview {
    private static final String KIND = "oceanic-continental-subduction-candidate-not-minecraft-terrain";
    private static final double BASE_MIN = -0.28;
    private static final double BASE_MAX = 0.38;
    private static final int PROFILE_LEFT = 180;
    private static final int PROFILE_RIGHT = 1160;
    private static final int PROFILE_TOP = 82;
    private static final int PROFILE_TRACK_HEIGHT = 72;
    private static final int PROFILE_TRACK_GAP = 20;
    private static final int PROFILE_TRACK_COUNT = 13;
    private static final int ATTRIBUTION_TRACK_COUNT = 10;
    private static final int PROFILE_BOTTOM_PADDING = 42;

    private V2SubductionPreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2PlateField plates = plates(options);
        V2PlateCrustField plateCrust = subductionPlateCrust();
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField collision = new V2OrogenicResponseField(plates, plateCrust,
                V2OrogenicResponseField.DEFAULT_PARAMETERS);
        V2SubductionField subduction = new V2SubductionField(plates, plateCrust, options.parameters());
        V2TectonicHeightField combined = new V2TectonicHeightField(base);
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ,
                options.size, options.blocksPerPixel);
        V2OrogenicResponseField.Prepared collisionSamples = collision.prepare(options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        V2SubductionField.Prepared subductionSamples = subduction.prepare(options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        render(options, frame, plates, combined, collisionSamples, subductionSamples);
    }

    private static V2PlateField plates(Options options) {
        return new V2PlateField(V2PlateField.Parameters.jittered(options.spacing, options.jitter));
    }

    private static void render(Options options, V2PreviewFrame frame, V2PlateField plates,
                               V2TectonicHeightField field,
                               V2OrogenicResponseField.Prepared collision,
                               V2SubductionField.Prepared slab) throws IOException {
        Pixel[] pixels = new Pixel[frame.pixelCount()];
        double[] baseValues = new double[pixels.length];
        double[] finalValues = new double[pixels.length];
        int active = 0;
        double maxTrench = 0.0;
        double maxArc = 0.0;
        double totalDrive = 0.0;
        double maxDrive = 0.0;
        double maxModeBudget = 0.0;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                V2TectonicHeightField.SubductionSample sample = field.sample(options.seed,
                        frame.centerX(px), frame.centerZ(py), collision, slab, true, true);
                pixels[index] = new Pixel(sample.baseE(), sample.orogenicE(), sample.subduction(), sample.finalE());
                V2BoundaryModeAllocator.Weights modes = new V2BoundaryModeAllocator.Weights(
                        sample.subduction().collisionModeWeight(), sample.subduction().subductionModeWeight(),
                        sample.subduction().oceanOceanConvergenceWeight(), sample.subduction().continentalRiftWeight(),
                        sample.subduction().oceanRidgeWeight(), sample.subduction().mixedDivergenceWeight(),
                        sample.subduction().transformWeight());
                maxModeBudget = Math.max(maxModeBudget, modes.total());
                baseValues[index] = sample.baseE();
                finalValues[index] = sample.finalE();
                double drive = sample.subduction().subductionDrive();
                if (drive > 0.0) active++;
                totalDrive += drive;
                maxDrive = Math.max(maxDrive, drive);
                maxTrench = Math.max(maxTrench, -sample.subduction().trenchE());
                maxArc = Math.max(maxArc, sample.subduction().arcE());
            }
        }
        List<V2ZeroContour.Segment> baseContour = V2ZeroContour.extract(frame, baseValues);
        List<V2ZeroContour.Segment> finalContour = V2ZeroContour.extract(frame, finalValues);
        EdgeStatistics statistics = edgeStatistics(options, frame, plates, slab);
        Profile profile = chooseProfile(options, frame, plates, field, collision, slab);
        renderMaps(options, frame, plates, pixels, baseContour, finalContour, slab);
        renderProfile(options, frame, plates, profile);
        renderProfileAttribution(options, frame, plates, profile);
        writeProfileTsv(options, profile);
        writeSummary(options, frame, plates, slab.edges().size(), slab.openPairs(),
                slab.ambiguousPairs(), active, pixels.length, totalDrive, maxDrive,
                maxTrench, maxArc, maxModeBudget, profile, statistics);
        System.out.printf(Locale.ROOT,
                "V2SubductionPreview PASS seed=%d samples=%d active=%d trenchMax=%.6f arcMax=%.6f edges=%d profile=%s output=%s%n",
                options.seed, pixels.length, active, maxTrench, maxArc, slab.edges().size(),
                profile == null ? "none" : profile.pair(), options.output);
    }

    private static void renderMaps(Options options, V2PreviewFrame frame, V2PlateField plates,
                                   Pixel[] pixels, List<V2ZeroContour.Segment> baseContour,
                                   List<V2ZeroContour.Segment> finalContour,
                                   V2SubductionField.Prepared subduction) throws IOException {
        V2SubductionField.Parameters p = options.parameters();
        writeEdgeModePreview(options, frame, plates, subduction);
        writeMap(options, frame, plates, pixels, "mode-collision", "collisionModeWeight",
                pixel -> pixel.response().collisionModeWeight(), 0.0, 1.0,
                new Color(45, 79, 112), new Color(224, 115, 70),
                "spatially aggregated collision-mode weight; not a single-edge value", List.of());
        writeMap(options, frame, plates, pixels, "mode-subduction", "subductionModeWeight",
                pixel -> pixel.response().subductionModeWeight(), 0.0, 1.0,
                new Color(42, 93, 130), new Color(218, 157, 76),
                "spatially aggregated subduction-mode weight; not a single-edge value", List.of());
        writeMap(options, frame, plates, pixels, "mode-unmodeled", "unmodeledModeWeight",
                pixel -> pixel.response().oceanOceanConvergenceWeight()
                        + pixel.response().continentalRiftWeight() + pixel.response().oceanRidgeWeight()
                        + pixel.response().mixedDivergenceWeight(), 0.0, 1.0,
                new Color(53, 74, 92), new Color(193, 190, 127),
                "spatially aggregated unmodeled modes; diagnostics only", List.of());
        writeMap(options, frame, plates, pixels, "mode-transform", "transformModeWeight",
                pixel -> pixel.response().transformWeight(), 0.0, 1.0,
                new Color(44, 71, 106), new Color(112, 178, 158),
                "spatially aggregated transform-motion share; no height response", List.of());
        writeMap(options, frame, plates, pixels, "subduction-polarity-confidence", "polarityConfidence",
                Pixel::confidence, 0.0, 1.0, new Color(37, 62, 86), new Color(236, 202, 112),
                "confidence from the two stable plate-owned composition candidates", List.of());
        writeMap(options, frame, plates, pixels, "subduction-ocean-continent-gate", "oceanContinentGate",
                Pixel::crustGate, 0.0, 1.0, new Color(40, 68, 91), new Color(119, 178, 150),
                "one oceanic and one continental plate, gated by stable plate-owned classes", List.of());
        writeMap(options, frame, plates, pixels, "subduction-low-plate-continental", "lowPlateContinental",
                Pixel::lowPlateContinental, 0.0, 1.0, new Color(34, 91, 141), new Color(201, 180, 111),
                "continuous composition value of the plate with the lower canonical key", List.of());
        writeMap(options, frame, plates, pixels, "subduction-high-plate-continental", "highPlateContinental",
                Pixel::highPlateContinental, 0.0, 1.0, new Color(34, 91, 141), new Color(201, 180, 111),
                "continuous composition value of the plate with the higher canonical key", List.of());
        writeMap(options, frame, plates, pixels, "subduction-continentward-x", "continentwardX",
                Pixel::continentwardX, -1.0, 1.0, new Color(54, 106, 164), new Color(213, 135, 77),
                "weighted continentward direction component X", List.of());
        writeMap(options, frame, plates, pixels, "subduction-continentward-z", "continentwardZ",
                Pixel::continentwardZ, -1.0, 1.0, new Color(54, 106, 164), new Color(213, 135, 77),
                "weighted continentward direction component Z", List.of());
        writeMap(options, frame, plates, pixels, "subduction-trench-e", "trenchE",
                Pixel::trench, -p.maxTrenchE(), 0.0, new Color(30, 81, 123), new Color(239, 237, 222),
                "negative trench-shaped elevation contribution on the oceanward side", List.of());
        writeMap(options, frame, plates, pixels, "subduction-forearc-weight", "forearcWeight",
                Pixel::forearc, 0.0, 1.0, new Color(42, 83, 113), new Color(224, 173, 115),
                "diagnostic forearc corridor only; no added forearc basin elevation", List.of());
        writeMap(options, frame, plates, pixels, "subduction-arc-e", "arcE",
                Pixel::arc, 0.0, p.maxArcE(), new Color(44, 72, 91), new Color(202, 102, 74),
                "positive offset-arc elevation contribution on the continental side", List.of());
        writeMap(options, frame, plates, pixels, "subduction-net-e", "subductionE",
                Pixel::subductionDelta, -p.maxTrenchE(), p.maxArcE(), new Color(35, 91, 139), new Color(205, 106, 75),
                "bounded trench plus offset arc contribution", List.of());
        writeMap(options, frame, plates, pixels, "base-e-before-subduction", "baseEBefore",
                Pixel::base, BASE_MIN, BASE_MAX, new Color(36, 105, 137), new Color(232, 225, 199),
                "abstract baseE before allocated tectonic responses", baseContour);
        double finalMin = BASE_MIN - p.maxTrenchE();
        double finalMax = BASE_MAX + V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE() + p.maxArcE();
        writeMap(options, frame, plates, pixels, "base-e-after-subduction", "baseEAfter",
                Pixel::finalE, finalMin, finalMax, new Color(36, 105, 137), new Color(232, 225, 199),
                "baseE plus mutually allocated collision and subduction responses", finalContour);
    }

    private static void writeEdgeModePreview(Options options, V2PreviewFrame frame,
                                              V2PlateField plates,
                                              V2SubductionField.Prepared prepared) throws IOException {
        BufferedImage image = ownerMap(frame, options.seed, plates);
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            drawEdgeModeSegments(graphics, frame, prepared);
            graphics.setColor(new Color(17, 20, 22));
            graphics.setStroke(new BasicStroke(1.2f));
            V2PreviewDraw.drawJunctions(image, frame,
                    V2PlateTopology.junctions(plates, options.seed, frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ()));
            drawEdgeModeLegend(graphics, image.getWidth());
        } finally {
            graphics.dispose();
        }
        Path relative = options.output.resolve("boundary-mode-edges.png");
        String metadata = metadata(options, frame, plates, "boundary-mode-edges", 0.0, 1.0, relative,
                "  \"drawing\": " + quote("exact Voronoi edge segments; RGB is the weighted mixture of allocated modes; brightness encodes total budget"),
                "  \"edgeCount\": " + prepared.edges().size(),
                "  \"openPairs\": " + prepared.openPairs(),
                "  \"ambiguousPairs\": " + prepared.ambiguousPairs(),
                "  \"budgetScale\": " + quote("brightness 0..1; TSV contains each mode weight"));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image, metadata);
        writeEdgeModeTsv(options, prepared);
    }

    private static BufferedImage ownerMap(V2PreviewFrame frame, long seed, V2PlateField plates) {
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < frame.size(); y++) {
            for (int x = 0; x < frame.size(); x++) {
                PlateCandidate.Key owner = plates.sample(seed, frame.centerX(x), frame.centerZ(y)).key();
                image.setRGB(x, y, V2PlatePalette.dim(V2PlatePalette.color(owner), 0.48));
            }
        }
        return image;
    }

    private static void drawEdgeModeSegments(Graphics2D graphics, V2PreviewFrame frame,
                                             V2SubductionField.Prepared prepared) {
        Color outline = new Color(10, 12, 14, 235);
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            double pixelLength = Math.hypot(frame.pixelXExact(geometry.x2()) - frame.pixelXExact(geometry.x1()),
                    frame.pixelZExact(geometry.z2()) - frame.pixelZExact(geometry.z1()));
            int segments = Math.max(1, Math.min(24, (int) Math.ceil(pixelLength / 6.0)));
            graphics.setColor(outline);
            graphics.setStroke(new BasicStroke(5.0f));
            graphics.drawLine(frame.pixelX(geometry.x1()), frame.pixelZ(geometry.z1()),
                    frame.pixelX(geometry.x2()), frame.pixelZ(geometry.z2()));
            for (int segment = 0; segment < segments; segment++) {
                double from = segment / (double) segments;
                double to = (segment + 1.0) / segments;
                double midpoint = (from + to) * 0.5;
                BoundaryKinematics.Components components = edge.componentsAt(midpoint);
                V2BoundaryModeAllocator.Weights weights = prepared.modeWeights(edge,
                        components.normalRate(), components.signedShear());
                Color color = modeBudgetColor(weights);
                graphics.setColor(color);
                graphics.setStroke(new BasicStroke(3.0f));
                graphics.drawLine(frame.pixelX(geometry.x1() + (geometry.x2() - geometry.x1()) * from),
                        frame.pixelZ(geometry.z1() + (geometry.z2() - geometry.z1()) * from),
                        frame.pixelX(geometry.x1() + (geometry.x2() - geometry.x1()) * to),
                        frame.pixelZ(geometry.z1() + (geometry.z2() - geometry.z1()) * to));
            }
        }
    }

    private static Color modeBudgetColor(V2BoundaryModeAllocator.Weights weights) {
        double total = weights.total();
        if (!(total > 0.0)) return new Color(75, 78, 80);
        double[] amounts = {weights.collision(), weights.subduction(), weights.oceanOceanConvergence(),
                weights.continentalRift(), weights.oceanRidge(), weights.mixedDivergence(), weights.transform()};
        Color[] colors = MODE_COLORS;
        double red = 0.0, green = 0.0, blue = 0.0;
        for (int i = 0; i < amounts.length; i++) {
            red += colors[i].getRed() * amounts[i];
            green += colors[i].getGreen() * amounts[i];
            blue += colors[i].getBlue() * amounts[i];
        }
        double brightness = Math.min(1.0, total);
        return new Color((int) Math.round(28 + (red / total - 28) * brightness),
                (int) Math.round(30 + (green / total - 30) * brightness),
                (int) Math.round(32 + (blue / total - 32) * brightness));
    }

    private static final Color[] MODE_COLORS = {
            new Color(228, 96, 60), new Color(55, 145, 210), new Color(191, 115, 204),
            new Color(236, 195, 65), new Color(44, 182, 184), new Color(170, 179, 188),
            new Color(89, 194, 127)
    };
    private static final String[] MODE_NAMES = {
            "collision", "subduction", "ocean-ocean", "continental-rift", "ocean-ridge", "mixed-rift", "transform"
    };

    private static void drawEdgeModeLegend(Graphics2D graphics, int width) {
        graphics.setColor(new Color(10, 16, 20, 232));
        graphics.fillRect(0, 0, width, 102);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        graphics.setColor(Color.WHITE);
        graphics.drawString("EXACT EDGE MODE BUDGET | Pure Java candidate", 12, 21);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        graphics.drawString("Hue mixes allocated modes; line brightness shows total edge budget (0..1). Full per-mode values are in TSV.",
                12, 41);
        for (int i = 0; i < MODE_NAMES.length; i++) {
            int x = 12 + (i % 4) * (width / 4);
            int y = 65 + (i / 4) * 23;
            graphics.setColor(MODE_COLORS[i]);
            graphics.fillRect(x, y - 9, 16, 10);
            graphics.setColor(Color.WHITE);
            graphics.drawString(MODE_NAMES[i], x + 22, y);
        }
    }

    private static void writeEdgeModeTsv(Options options, V2SubductionField.Prepared prepared) throws IOException {
        StringBuilder text = new StringBuilder("lowCellX\tlowCellZ\thighCellX\thighCellZ\tfraction\txBlocks\tzBlocks\tdominantModeClass\tnormalRate\tsignedShear\tcollision\tsubduction\toceanOcean\tcontinentalRift\toceanRidge\tmixedRift\ttransform\tbudgetTotal\n");
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            for (double fraction : new double[]{0.0, 0.25, 0.5, 0.75, 1.0}) {
                BoundaryKinematics.Components components = edge.componentsAt(fraction);
                V2BoundaryModeAllocator.Weights weights = prepared.modeWeights(edge,
                        components.normalRate(), components.signedShear());
                double x = geometry.x1() + (geometry.x2() - geometry.x1()) * fraction;
                double z = geometry.z1() + (geometry.z2() - geometry.z1()) * fraction;
                text.append(String.format(Locale.ROOT,
                        "%d\t%d\t%d\t%d\t%.2f\t%.6f\t%.6f\t%s\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f%n",
                        geometry.pair().low().cellX(), geometry.pair().low().cellZ(),
                        geometry.pair().high().cellX(), geometry.pair().high().cellZ(), fraction, x, z,
                        dominantModeClass(weights), components.normalRate(), components.signedShear(),
                        weights.collision(), weights.subduction(), weights.oceanOceanConvergence(),
                        weights.continentalRift(), weights.oceanRidge(), weights.mixedDivergence(),
                        weights.transform(), weights.total()));
            }
        }
        V2PreviewOutput.writeText(options.output.resolve("boundary-mode-edges.tsv"), text.toString());
    }

    private static String dominantModeClass(V2BoundaryModeAllocator.Weights weights) {
        double[] values = {weights.collision(), weights.subduction(), weights.oceanOceanConvergence(),
                weights.continentalRift(), weights.oceanRidge(), weights.mixedDivergence(), weights.transform()};
        int dominant = 0;
        for (int i = 1; i < values.length; i++) if (values[i] > values[dominant]) dominant = i;
        return values[dominant] > 0.0 ? MODE_NAMES[dominant] : "inactive";
    }

    private static void writeMap(Options options, V2PreviewFrame frame, V2PlateField plates,
                                 Pixel[] pixels, String fileName, String channel,
                                 ToDoubleFunction<Pixel> valueOf, double min, double max,
                                 Color low, Color high, String description,
                                 List<V2ZeroContour.Segment> contour) throws IOException {
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        double actualMin = Double.POSITIVE_INFINITY;
        double actualMax = Double.NEGATIVE_INFINITY;
        for (int y = 0; y < frame.size(); y++) {
            for (int x = 0; x < frame.size(); x++) {
                double value = valueOf.applyAsDouble(pixels[y * frame.size() + x]);
                actualMin = Math.min(actualMin, value);
                actualMax = Math.max(actualMax, value);
                double t = clamp01((value - min) / (max - min));
                image.setRGB(x, y, V2PlatePalette.blend(low.getRGB() & 0xffffff, high.getRGB() & 0xffffff, t));
            }
        }
        if (!contour.isEmpty()) drawContour(image, frame, contour);
        drawBanner(image, options, channel, description, min, max);
        Path relative = options.output.resolve(fileName + ".png");
        String metadata = metadata(options, frame, plates, channel, actualMin, actualMax, relative,
                "  \"fixedColorScale\": {\"min\": " + format(min) + ", \"max\": " + format(max) + "}",
                "  \"aggregation\": " + quote("weighted neighboring-edge sample; not per-edge identity"),
                "  \"description\": " + quote(description),
                "  \"zeroContour\": " + quote(contour.isEmpty() ? "not-rendered" : "interpolated from corresponding baseE field"),
                "  \"modeledTaper\": " + quote("subduction response tapers along finite edge endpoints"));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image, metadata);
    }

    private static Profile chooseProfile(Options options, V2PreviewFrame frame, V2PlateField plates,
                                         V2TectonicHeightField field,
                                         V2OrogenicResponseField.Prepared collision,
                                         V2SubductionField.Prepared slab) {
        BoundaryKinematics.KinematicEdge best = null;
        double orientation = 0.0;
        double bestScore = 0.0;
        V2PlateCrustField plateCrust = slab.plateCrustField();
        for (BoundaryKinematics.KinematicEdge edge : slab.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            double centerX = geometry.midpointX();
            double centerZ = geometry.midpointZ();
            double distance = Math.hypot(centerX - options.targetX, centerZ - options.targetZ);
            if (distance > options.searchBlocks) continue;
            double rate = edge.componentsAt(0.5).normalRate();
            if (!(rate > 0.0)) continue;
            V2PlateCrustField.Sample lowSample = plateCrust.plateSample(options.seed, edge.low());
            V2PlateCrustField.Sample highSample = plateCrust.plateSample(options.seed, edge.high());
            if (lowSample.continental() == highSample.continental()) continue;
            double low = lowSample.plateBase01();
            double high = highSample.plateBase01();
            double candidateOrientation = V2SubductionField.polarity(high, low,
                    options.parameters().polarityEpsilon());
            double confidence = V2SubductionField.polarityConfidence(high, low,
                    options.parameters().polarityEpsilon());
            double gate = V2SubductionField.oceanContinentGate(high, low,
                    lowSample.continental(), highSample.continental());
            if (!fitsProfile(frame, centerX, centerZ,
                    geometry.normalX() * Math.signum(candidateOrientation),
                    geometry.normalZ() * Math.signum(candidateOrientation), options.profileHalfLength)) continue;
            double score = Math.min(1.0, rate / options.parameters().referenceClosingRate())
                    * confidence * gate / (1.0 + distance / options.searchBlocks);
            if (score > bestScore) {
                best = edge;
                orientation = candidateOrientation;
                bestScore = score;
            }
        }
        if (best == null || Math.abs(orientation) < 1.0e-9) return null;
        return sampleProfile(options, frame, plates, field, slab.plateCrustField(), best, orientation);
    }

    private static boolean fitsProfile(V2PreviewFrame frame, double centerX, double centerZ,
                                       double directionX, double directionZ, double halfLength) {
        double dx = Math.abs(directionX) * halfLength;
        double dz = Math.abs(directionZ) * halfLength;
        return centerX - dx >= frame.minX() && centerX + dx <= frame.maxX()
                && centerZ - dz >= frame.minZ() && centerZ + dz <= frame.maxZ();
    }

    private static Profile sampleProfile(Options options, V2PreviewFrame frame, V2PlateField plates,
                                         V2TectonicHeightField field, V2PlateCrustField sharedCrust,
                                         BoundaryKinematics.KinematicEdge edge, double orientation) {
        PlateEdge geometry = edge.geometry();
        double centerX = geometry.midpointX();
        double centerZ = geometry.midpointZ();
        double directionX = geometry.normalX() * Math.signum(orientation);
        double directionZ = geometry.normalZ() * Math.signum(orientation);
        double half = options.profileHalfLength;
        double minX = centerX - directionX * options.profileHalfLength;
        double maxX = centerX + directionX * options.profileHalfLength;
        double minZ = centerZ - directionZ * options.profileHalfLength;
        double maxZ = centerZ + directionZ * options.profileHalfLength;
        V2SubductionField.Prepared profileSlab = new V2SubductionField(plates, sharedCrust, options.parameters())
                .prepare(options.seed, Math.min(minX, maxX), Math.min(minZ, maxZ),
                        Math.max(minX, maxX), Math.max(minZ, maxZ));
        V2OrogenicResponseField.Prepared profileCollision = new V2OrogenicResponseField(plates, sharedCrust,
                V2OrogenicResponseField.DEFAULT_PARAMETERS).prepare(options.seed,
                Math.min(minX, maxX), Math.min(minZ, maxZ), Math.max(minX, maxX), Math.max(minZ, maxZ));
        int count = options.profileSamples;
        V2BaseHeightField profileBase = new V2BaseHeightField();
        double[] distance = new double[count], base = new double[count], uplift = new double[count];
        double[] collisionMode = new double[count], subductionMode = new double[count], transformMode = new double[count];
        double[] confidence = new double[count], lowPlate = new double[count], highPlate = new double[count];
        double[] trench = new double[count], forearc = new double[count];
        double[] arc = new double[count], subductionDelta = new double[count], finalE = new double[count];
        double[] selectedCollisionMode = new double[count], selectedSubductionMode = new double[count];
        double[] otherCollisionMode = new double[count], otherSubductionMode = new double[count];
        double[] selectedCollisionE = new double[count], otherCollisionE = new double[count];
        double[] selectedTrenchE = new double[count], otherTrenchE = new double[count];
        double[] selectedArcE = new double[count], otherArcE = new double[count];
        for (int i = 0; i < count; i++) {
            double d = -half + 2.0 * half * i / (count - 1.0);
            double x = centerX + directionX * d;
            double z = centerZ + directionZ * d;
            V2OrogenicResponseField.DiagnosticSample collisionDiagnostic = profileCollision.diagnosticSample(x, z);
            V2SubductionField.DiagnosticSample subductionDiagnostic = profileSlab.diagnosticSample(x, z);
            V2OrogenicResponseField.Sample collisionSample = collisionDiagnostic.sample();
            V2SubductionField.Sample subductionSample = subductionDiagnostic.sample();
            double baseValue = profileBase.sample(options.seed, x, z).baseE();
            List<V2OrogenicResponseField.EdgeContribution> collisionTerms = collisionDiagnostic.edgeContributions();
            List<V2SubductionField.EdgeContribution> subductionTerms = subductionDiagnostic.edgeContributions();
            distance[i] = d;
            base[i] = baseValue;
            uplift[i] = collisionSample.orogenicE();
            collisionMode[i] = collisionSample.collisionModeWeight();
            subductionMode[i] = subductionSample.subductionModeWeight();
            transformMode[i] = subductionSample.transformWeight();
            confidence[i] = subductionSample.polarityConfidence();
            lowPlate[i] = subductionSample.lowPlateContinental();
            highPlate[i] = subductionSample.highPlateContinental();
            trench[i] = subductionSample.trenchE();
            forearc[i] = subductionSample.forearcWeight();
            arc[i] = subductionSample.arcE();
            subductionDelta[i] = subductionSample.subductionE();
            finalE[i] = baseValue + collisionSample.orogenicE() + subductionSample.subductionE();
            for (V2OrogenicResponseField.EdgeContribution term : collisionTerms) {
                if (term.edge().geometry().pair().equals(edge.geometry().pair())) {
                    selectedCollisionMode[i] += term.collisionModeWeight();
                    selectedCollisionE[i] += term.orogenicE();
                } else {
                    otherCollisionMode[i] += term.collisionModeWeight();
                    otherCollisionE[i] += term.orogenicE();
                }
            }
            for (V2SubductionField.EdgeContribution term : subductionTerms) {
                if (term.edge().geometry().pair().equals(edge.geometry().pair())) {
                    selectedSubductionMode[i] += term.subductionModeWeight();
                    selectedTrenchE[i] += term.trenchE();
                    selectedArcE[i] += term.arcE();
                } else {
                    otherSubductionMode[i] += term.subductionModeWeight();
                    otherTrenchE[i] += term.trenchE();
                    otherArcE[i] += term.arcE();
                }
            }
        }
        return new Profile(edge.geometry().pair(), geometry, centerX, centerZ, directionX, directionZ,
                Math.signum(orientation), distance, base, uplift, collisionMode, subductionMode, transformMode,
                confidence, lowPlate, highPlate, trench, forearc, arc, subductionDelta, finalE,
                selectedCollisionMode, otherCollisionMode, selectedSubductionMode, otherSubductionMode,
                selectedCollisionE, otherCollisionE, selectedTrenchE, otherTrenchE, selectedArcE, otherArcE);
    }

    private static void renderProfile(Options options, V2PreviewFrame frame, V2PlateField plates,
                                      Profile profile) throws IOException {
        int profileHeight = PROFILE_TOP + PROFILE_TRACK_COUNT * (PROFILE_TRACK_HEIGHT + PROFILE_TRACK_GAP)
                + PROFILE_BOTTOM_PADDING;
        BufferedImage image = new BufferedImage(1200, profileHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(247, 247, 241));
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setColor(new Color(23, 30, 35));
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            graphics.drawString("Oceanic-continental subduction normal profile | candidate only", 20, 28);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            if (profile == null) {
                graphics.drawString("No confident oceanic-continental convergent edge found in this window.", 20, 60);
            } else {
                graphics.drawString(String.format(Locale.ROOT,
                        "pair=%s midpoint=(%.1f, %.1f), positive distance is continentward",
                        profile.pair(), profile.centerX(), profile.centerZ()), 20, 50);
                drawProfileTracks(graphics, profile, options.parameters());
            }
        } finally {
            graphics.dispose();
        }
        Path relative = options.output.resolve("subduction-profile.png");
        String metadata = metadata(options, frame, plates, "subduction-profile", 0.0, 1.0, relative,
                "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString())),
                "  \"profileSamples\": " + options.profileSamples,
                "  \"profileTrackCount\": " + PROFILE_TRACK_COUNT,
                "  \"profileTracks\": [\"baseE\", \"collision uplift\", \"collision mode\", \"subduction mode\", \"transform mode\", \"polarity confidence\", \"low-key plate c\", \"high-key plate c\", \"trenchE\", \"forearc corridor\", \"offset arcE\", \"subduction delta\", \"finalE\"]",
                "  \"aggregation\": " + quote("all neighboring edge contributions combined"),
                "  \"profileDirection\": " + quote("positive distance is continentward"));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image, metadata);
    }

    private static void renderProfileAttribution(Options options, V2PreviewFrame frame,
                                                  V2PlateField plates, Profile profile) throws IOException {
        int imageHeight = PROFILE_TOP + ATTRIBUTION_TRACK_COUNT * (PROFILE_TRACK_HEIGHT + PROFILE_TRACK_GAP)
                + PROFILE_BOTTOM_PADDING + 24;
        BufferedImage image = new BufferedImage(1200, imageHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(247, 247, 241));
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setColor(new Color(23, 30, 35));
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            graphics.drawString("Selected boundary vs neighboring-edge contribution | candidate only", 20, 28);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            if (profile == null) {
                graphics.drawString("No confident oceanic-continental convergent edge found in this window.", 20, 60);
            } else {
                graphics.drawString("Pair " + profile.pair() + "; mode terms use spatial-weight normalization; trench/arc use drive-weight normalization.",
                        20, 50);
                drawAttributionTracks(graphics, profile, options.parameters());
            }
        } finally {
            graphics.dispose();
        }
        Path relative = options.output.resolve("subduction-profile-attribution.png");
        String metadata = metadata(options, frame, plates, "subduction-profile-attribution", 0.0, 1.0, relative,
                "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString())),
                "  \"trackCount\": " + ATTRIBUTION_TRACK_COUNT,
                "  \"trackNames\": [\"selected collision mode\", \"other collision mode\", \"selected subduction mode\", \"other subduction mode\", \"selected collision E\", \"other collision E\", \"selected trench E\", \"other trench E\", \"selected arc E\", \"other arc E\"]",
                "  \"trackRanges\": " + attributionTrackRangesJson(options.parameters()),
                "  \"trackSemantics\": " + quote("selected edge and sum of all other edges"),
                "  \"modeNormalization\": " + quote("edge spatialWeight / total spatialWeight * max spatialWeight"),
                "  \"responseNormalization\": " + quote("edge responseWeight / total responseWeight * max responseWeight"));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image, metadata);
    }

    private static double[][] attributionTrackRanges(V2SubductionField.Parameters p) {
        double maxUplift = V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE();
        return new double[][]{{0.0, 1.0}, {0.0, 1.0}, {0.0, 1.0}, {0.0, 1.0},
                {0.0, maxUplift}, {0.0, maxUplift}, {-p.maxTrenchE(), 0.0},
                {-p.maxTrenchE(), 0.0}, {0.0, p.maxArcE()}, {0.0, p.maxArcE()}};
    }

    private static String attributionTrackRangesJson(V2SubductionField.Parameters p) {
        StringBuilder json = new StringBuilder("[");
        double[][] ranges = attributionTrackRanges(p);
        for (int i = 0; i < ranges.length; i++) {
            if (i > 0) json.append(", ");
            json.append("[").append(format(ranges[i][0])).append(", ")
                    .append(format(ranges[i][1])).append("]");
        }
        return json.append("]").toString();
    }

    private static void drawAttributionTracks(Graphics2D graphics, Profile profile,
                                               V2SubductionField.Parameters p) {
        int left = PROFILE_LEFT, right = PROFILE_RIGHT, top = PROFILE_TOP;
        int height = PROFILE_TRACK_HEIGHT, gap = PROFILE_TRACK_GAP;
        double[][] ranges = attributionTrackRanges(p);
        double[] min = new double[ATTRIBUTION_TRACK_COUNT];
        double[] max = new double[ATTRIBUTION_TRACK_COUNT];
        for (int i = 0; i < ranges.length; i++) {
            min[i] = ranges[i][0];
            max[i] = ranges[i][1];
        }
        double[][] series = {profile.selectedCollisionMode(), profile.otherCollisionMode(),
                profile.selectedSubductionMode(), profile.otherSubductionMode(),
                profile.selectedCollisionE(), profile.otherCollisionE(),
                profile.selectedTrenchE(), profile.otherTrenchE(),
                profile.selectedArcE(), profile.otherArcE()};
        String[] names = {"selected edge: collision mode", "other edges: collision mode",
                "selected edge: subduction mode", "other edges: subduction mode",
                "selected edge: collision E", "other edges: collision E",
                "selected edge: trench E", "other edges: trench E",
                "selected edge: arc E", "other edges: arc E"};
        Color[] colors = {new Color(206, 110, 66), new Color(137, 91, 74),
                new Color(54, 126, 166), new Color(75, 105, 129),
                new Color(206, 110, 66), new Color(137, 91, 74),
                new Color(54, 126, 166), new Color(75, 105, 129),
                new Color(60, 137, 103), new Color(86, 111, 91)};
        if (max.length != series.length || names.length != series.length || colors.length != series.length) {
            throw new IllegalStateException("subduction attribution tracks have inconsistent definitions");
        }
        for (int row = 0; row < series.length; row++) {
            int yTop = top + row * (height + gap);
            graphics.setColor(new Color(222, 224, 220));
            graphics.drawRect(left, yTop, right - left, height);
            graphics.setColor(new Color(66, 73, 76));
            graphics.drawString(names[row], 20, yTop + 18);
            drawCurve(graphics, profile.distance(), series[row], min[row], max[row], left,
                    yTop, right - left, height, colors[row]);
        }
        graphics.setColor(new Color(65, 70, 72));
        graphics.drawString("Selected edge terms and the sum of all other edges are independently normalized to reconstruct the aggregate.",
                left, top + series.length * (height + gap) + 4);
    }

    private static void drawProfileTracks(Graphics2D graphics, Profile profile,
                                          V2SubductionField.Parameters p) {
        int left = PROFILE_LEFT, right = PROFILE_RIGHT, top = PROFILE_TOP;
        int height = PROFILE_TRACK_HEIGHT, gap = PROFILE_TRACK_GAP;
        double minHeight = BASE_MIN - p.maxTrenchE();
        double maxHeight = BASE_MAX + V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE() + p.maxArcE();
        double[] min = {BASE_MIN, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                -p.maxTrenchE(), 0.0, 0.0, -p.maxTrenchE(), minHeight};
        double[] max = {BASE_MAX, V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE(),
                1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 0.0, 1.0, p.maxArcE(), p.maxArcE(), maxHeight};
        double[][] series = {profile.base(), profile.collision(), profile.collisionMode(),
                profile.subductionMode(), profile.transformMode(), profile.confidence(), profile.lowPlate(),
                profile.highPlate(), profile.trench(), profile.forearc(), profile.arc(),
                profile.subductionDelta(), profile.finalE()};
        String[] names = {"baseE", "collision uplift", "collision mode", "subduction mode",
                "transform mode", "polarity confidence", "low-key plate c", "high-key plate c",
                "trenchE", "forearc corridor", "offset arcE", "subduction delta", "finalE"};
        Color[] colors = {new Color(40, 112, 145), new Color(211, 99, 58), new Color(213, 174, 88),
                new Color(55, 120, 163), new Color(176, 151, 92), new Color(39, 104, 151),
                new Color(191, 142, 91), new Color(201, 98, 67), new Color(87, 118, 149),
                new Color(92, 132, 82), new Color(58, 132, 107), new Color(176, 126, 82),
                new Color(87, 118, 149)};
        if (min.length != series.length || max.length != series.length || colors.length != series.length
                || names.length != series.length || series.length != PROFILE_TRACK_COUNT) {
            throw new IllegalStateException("subduction profile tracks have inconsistent definitions");
        }
        for (int row = 0; row < series.length; row++) {
            int yTop = top + row * (height + gap);
            graphics.setColor(new Color(222, 224, 220));
            graphics.drawRect(left, yTop, right - left, height);
            graphics.setColor(new Color(66, 73, 76));
            graphics.drawString(names[row], 20, yTop + 18);
            drawCurve(graphics, profile.distance(), series[row], min[row], max[row], left,
                    yTop, right - left, height, colors[row]);
        }
        int bottom = top + (series.length - 1) * (height + gap) + height;
        graphics.setColor(new Color(65, 70, 72));
        graphics.drawString(String.format(Locale.ROOT, "oceanward -%.1f blocks; continentward +%.1f blocks",
                -profile.distance()[0], profile.distance()[profile.distance().length - 1]), left, bottom + 20);
    }

    private static void drawCurve(Graphics2D graphics, double[] xValues, double[] yValues,
                                  double min, double max, int left, int top, int width, int height, Color color) {
        graphics.setColor(color);
        graphics.setStroke(new BasicStroke(2.1f));
        for (int i = 1; i < xValues.length; i++) {
            int x1 = left + (i - 1) * width / (xValues.length - 1);
            int x2 = left + i * width / (xValues.length - 1);
            int y1 = top + height - (int) Math.round(clamp01((yValues[i - 1] - min) / (max - min)) * height);
            int y2 = top + height - (int) Math.round(clamp01((yValues[i] - min) / (max - min)) * height);
            graphics.drawLine(x1, y1, x2, y2);
        }
    }

    private static void drawContour(BufferedImage image, V2PreviewFrame frame,
                                   List<V2ZeroContour.Segment> segments) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(250, 249, 238, 205));
            graphics.setStroke(new BasicStroke(2.4f));
            for (V2ZeroContour.Segment segment : segments) {
                graphics.drawLine(frame.pixelX(segment.x1()), frame.pixelZ(segment.z1()),
                        frame.pixelX(segment.x2()), frame.pixelZ(segment.z2()));
            }
        } finally {
            graphics.dispose();
        }
    }

    private static void drawBanner(BufferedImage image, Options options, String channel,
                                   String description, double min, double max) {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(13, 18, 22, 220));
            graphics.fillRect(0, 0, image.getWidth(), 58);
            graphics.setColor(Color.WHITE);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            graphics.drawString(channel + " | PURE JAVA SUBDUCTION CANDIDATE", 10, 18);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            graphics.drawString(String.format(Locale.ROOT,
                    "seed=%d origin=(%.0f,%.0f) step=%.1f blocks/px; fixed %.3f..%.3f",
                    options.seed, options.originX, options.originZ, options.blocksPerPixel, min, max), 10, 35);
            graphics.drawString(description, 10, 51);
        } finally {
            graphics.dispose();
        }
    }

    private static void writeProfileTsv(Options options, Profile profile) throws IOException {
        if (profile == null) return;
        StringBuilder text = new StringBuilder("distanceBlocks\txBlocks\tzBlocks\tbaseE\tcollisionE\tcollisionModeWeight\tsubductionModeWeight\ttransformModeWeight\tpolaritySign\tpolarityConfidence\tlowPlateContinental\thighPlateContinental\ttrenchE\tforearcWeight\tarcE\tsubductionE\tfinalE\tselectedCollisionMode\totherCollisionMode\tselectedSubductionMode\totherSubductionMode\tselectedCollisionE\totherCollisionE\tselectedTrenchE\totherTrenchE\tselectedArcE\totherArcE\n");
        for (int i = 0; i < profile.distance().length; i++) {
            double d = profile.distance()[i];
            double x = profile.centerX() + profile.directionX() * d;
            double z = profile.centerZ() + profile.directionZ() * d;
            text.append(String.format(Locale.ROOT,
                    "%.6f\t%.6f\t%.6f\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g%n",
                    d, x, z, profile.base()[i], profile.collision()[i], profile.collisionMode()[i],
                    profile.subductionMode()[i], profile.transformMode()[i], profile.polaritySign(),
                    profile.confidence()[i], profile.lowPlate()[i], profile.highPlate()[i],
                    profile.trench()[i], profile.forearc()[i], profile.arc()[i], profile.subductionDelta()[i],
                    profile.finalE()[i], profile.selectedCollisionMode()[i], profile.otherCollisionMode()[i],
                    profile.selectedSubductionMode()[i], profile.otherSubductionMode()[i],
                    profile.selectedCollisionE()[i], profile.otherCollisionE()[i], profile.selectedTrenchE()[i],
                    profile.otherTrenchE()[i], profile.selectedArcE()[i], profile.otherArcE()[i]));
        }
        V2PreviewOutput.writeText(options.output.resolve("subduction-profile.tsv"), text.toString());
    }

    private static void writeSummary(Options options, V2PreviewFrame frame, V2PlateField plates,
                                    int edgeCount, int openPairs, int ambiguousPairs,
                                    int active, int sampleCount, double totalDrive, double maxDrive,
                                    double maxTrench, double maxArc, double maxModeBudget,
                                    Profile profile, EdgeStatistics statistics) throws IOException {
        String[] members = {
                "  \"sampleCount\": " + sampleCount,
                "  \"activeSamples\": " + active,
                "  \"activeFraction\": " + format(sampleCount == 0 ? 0.0 : (double) active / sampleCount),
                "  \"meanSubductionDrive\": " + format(sampleCount == 0 ? 0.0 : totalDrive / sampleCount),
                "  \"maxSubductionDrive\": " + format(maxDrive),
                "  \"sampleMaxModeBudget\": " + format(maxModeBudget),
                "  \"modeReferenceRate\": " + format(V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE),
                "  \"enumeratedEdges\": " + edgeCount,
                "  \"openPairs\": " + openPairs,
                "  \"ambiguousPairs\": " + ambiguousPairs,
                "  \"sampleMaxTrenchMagnitude\": " + format(maxTrench),
                "  \"sampleMaxArcE\": " + format(maxArc),
                "  \"plateCount\": " + statistics.plateCount(),
                "  \"continentalPlateCount\": " + statistics.continentalPlateCount(),
                "  \"oceanicPlateCount\": " + statistics.oceanicPlateCount(),
                "  \"convergentEdgeCount\": " + statistics.convergentEdges(),
                "  \"oceanContinentConvergentEdgeCount\": " + statistics.oceanContinentConvergentEdges(),
                "  \"continentalContinentalConvergentEdgeCount\": " + statistics.continentalContinentalConvergentEdges(),
                "  \"oceanOceanConvergentEdgeCount\": " + statistics.oceanOceanConvergentEdges(),
                "  \"fieldActiveConvergentOceanContinentEdgeCount\": " + statistics.fieldActiveEdges(),
                "  \"maxFieldDriveAtEligibleEdgeMidpoint\": " + format(statistics.maxFieldDrive()),
                "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString())),
                "  \"profileAvailable\": " + (profile != null)
        };
        V2PreviewOutput.writeText(options.output.resolve("summary.json"),
                V2PreviewMetadata.jsonWithoutImage(options.seed, plates, frame, KIND, "summary", members));
    }

    private static String metadata(Options options, V2PreviewFrame frame, V2PlateField plates,
                                  String channel, double min, double max, Path imagePath,
                                  String... extra) {
        V2SubductionField.Parameters p = options.parameters();
        String[] members = new String[20 + extra.length];
        members[0] = "  \"channel\": " + quote(channel);
        members[1] = "  \"sampleMin\": " + format(min);
        members[2] = "  \"sampleMax\": " + format(max);
        members[3] = "  \"landSeaMask\": false";
        members[4] = "  \"minecraftYMapping\": false";
        members[5] = "  \"parametersAreCandidates\": true";
        members[6] = "  \"response\": \"shared plate-pair mode allocation with exclusive collision/subduction shares\"";
        members[7] = "  \"sideClassification\": \"stable plate-owned class; within-class local variation cannot reverse polarity\"";
        members[8] = "  \"forearcElevation\": \"diagnostic only; no added depression\"";
        members[9] = "  \"polarityEpsilon\": " + format(p.polarityEpsilon());
        members[10] = "  \"plateCrust\": " + plateCrustParametersJson();
        members[11] = "  \"referenceClosingRate\": " + format(p.referenceClosingRate());
        members[12] = "  \"trenchOffsetFraction\": " + format(p.trenchOffsetFraction());
        members[13] = "  \"trenchHalfWidthFraction\": " + format(p.trenchHalfWidthFraction());
        members[14] = "  \"forearcRangeFraction\": [" + format(p.forearcStartFraction()) + ", " + format(p.forearcEndFraction()) + "]";
        members[15] = "  \"arcOffsetFraction\": " + format(p.arcOffsetFraction());
        members[16] = "  \"arcHalfWidthFraction\": " + format(p.arcHalfWidthFraction());
        members[17] = "  \"maxTrenchE\": " + format(p.maxTrenchE());
        members[18] = "  \"maxArcE\": " + format(p.maxArcE());
        members[19] = "  \"edgeReachFraction\": " + format(p.edgeReachFraction());
        String[] extended = new String[members.length + 1];
        System.arraycopy(members, 0, extended, 0, members.length);
        extended[20] = "  \"endpointTaperFraction\": " + format(p.endpointTaperFraction());
        System.arraycopy(extra, 0, extended, 21, extra.length);
        members = extended;
        return V2PreviewMetadata.jsonWithImage(options.seed, plates, frame, options.output,
                imagePath.getFileName().toString(), KIND, channel, members);
    }

    private static EdgeStatistics edgeStatistics(Options options, V2PreviewFrame frame,
                                                 V2PlateField plates, V2SubductionField.Prepared slab) {
        V2PlateCrustField plateCrust = slab.plateCrustField();
        Set<PlateCandidate.Key> owners = new HashSet<>();
        int continental = 0;
        int oceanic = 0;
        int convergent = 0;
        int mixed = 0;
        int continentalPairs = 0;
        int oceanicPairs = 0;
        int fieldActiveEdges = 0;
        double maxFieldDrive = 0.0;
        for (BoundaryKinematics.KinematicEdge edge : slab.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            owners.add(edge.low().key());
            owners.add(edge.high().key());
            boolean lowContinental = plateCrust.plateSample(options.seed, edge.low()).continental();
            boolean highContinental = plateCrust.plateSample(options.seed, edge.high()).continental();
            if (edge.componentsAt(0.5).normalRate() <= 0.0) continue;
            convergent++;
            if (lowContinental != highContinental) {
                mixed++;
                double midpointX = geometry.midpointX(), midpointZ = geometry.midpointZ();
                if (midpointX >= frame.minX() && midpointX <= frame.maxX()
                        && midpointZ >= frame.minZ() && midpointZ <= frame.maxZ()) {
                    V2SubductionField.Sample sample = slab.sample(midpointX, midpointZ);
                    if (sample.subductionDrive() > 0.0) fieldActiveEdges++;
                    maxFieldDrive = Math.max(maxFieldDrive, sample.subductionDrive());
                }
            } else if (lowContinental) continentalPairs++;
            else oceanicPairs++;
        }
        for (PlateCandidate.Key owner : owners) {
            boolean isContinental = plateCrust.sample(options.seed,
                    plates.plate(options.seed, owner.cellX(), owner.cellZ())).continental();
            if (isContinental) continental++;
            else oceanic++;
        }
        return new EdgeStatistics(owners.size(), continental, oceanic, convergent,
                mixed, continentalPairs, oceanicPairs, fieldActiveEdges, maxFieldDrive);
    }

    private static V2PlateCrustField subductionPlateCrust() {
        return new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, new V2CrustField());
    }

    private static String plateCrustParametersJson() {
        V2PlateCrustField.Parameters p = V2PlateCrustField.DEFAULT_PARAMETERS;
        return String.format(Locale.ROOT,
                "{\"regionalWavelengthBlocks\":%.3f,\"continentalThreshold\":%.6f,"
                        + "\"plateBiasAmplitude\":%.6f,\"continentalVariation\":%.6f,"
                        + "\"oceanicRange\":[%.6f,%.6f],\"continentalRange\":[%.6f,%.6f]}",
                p.regionalWavelengthBlocks(), p.continentalThreshold(), p.plateBiasAmplitude(),
                p.continentalVariation(), p.oceanicBaseMin(), p.oceanicBaseMax(),
                p.continentalBaseMin(), p.continentalBaseMax());
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.12g", value);
    }

    private record EdgeStatistics(int plateCount, int continentalPlateCount, int oceanicPlateCount,
                                  int convergentEdges, int oceanContinentConvergentEdges,
                                  int continentalContinentalConvergentEdges,
                                  int oceanOceanConvergentEdges, int fieldActiveEdges,
                                  double maxFieldDrive) {
    }

    private record Pixel(double base, double collision, V2SubductionField.Sample response, double finalE) {
        double confidence() { return response.polarityConfidence(); }
        double crustGate() { return response.oceanContinentGate(); }
        double lowPlateContinental() { return response.lowPlateContinental(); }
        double highPlateContinental() { return response.highPlateContinental(); }
        double continentwardX() { return response.continentwardX(); }
        double continentwardZ() { return response.continentwardZ(); }
        double trench() { return response.trenchE(); }
        double forearc() { return response.forearcWeight(); }
        double arc() { return response.arcE(); }
        double subductionDelta() { return response.subductionE(); }
    }

    private record Profile(PlatePair pair, PlateEdge edge, double centerX, double centerZ,
                           double directionX, double directionZ, double polaritySign,
                           double[] distance, double[] base, double[] collision,
                           double[] collisionMode, double[] subductionMode, double[] transformMode,
                           double[] confidence, double[] lowPlate, double[] highPlate,
                           double[] trench, double[] forearc, double[] arc,
                           double[] subductionDelta, double[] finalE,
                           double[] selectedCollisionMode, double[] otherCollisionMode,
                           double[] selectedSubductionMode, double[] otherSubductionMode,
                           double[] selectedCollisionE, double[] otherCollisionE,
                           double[] selectedTrenchE, double[] otherTrenchE,
                           double[] selectedArcE, double[] otherArcE) {
        double[][] attribution() {
            return new double[][]{selectedCollisionMode, otherCollisionMode, selectedSubductionMode,
                    otherSubductionMode, selectedCollisionE, otherCollisionE, selectedTrenchE,
                    otherTrenchE, selectedArcE, otherArcE};
        }
    }

    private record Options(long seed, double originX, double originZ, int size, double blocksPerPixel,
                           double targetX, double targetZ, double searchBlocks, double profileHalfLength,
                           int profileSamples, double spacing, double jitter,
                           double polarityEpsilon,
                           double referenceClosingRate, double trenchOffsetFraction,
                           double trenchHalfWidthFraction, double forearcStartFraction,
                           double forearcEndFraction, double forearcRampFraction,
                           double arcOffsetFraction, double arcHalfWidthFraction,
                           double edgeReachFraction, double endpointTaperFraction,
                           double maxTrenchE, double maxArcE, Path output) {
        V2SubductionField.Parameters parameters() {
            return new V2SubductionField.Parameters(polarityEpsilon, referenceClosingRate,
                    trenchOffsetFraction, trenchHalfWidthFraction,
                    forearcStartFraction, forearcEndFraction, forearcRampFraction,
                    arcOffsetFraction, arcHalfWidthFraction, edgeReachFraction, endpointTaperFraction,
                    maxTrenchE, maxArcE);
        }

        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5_604.0, originZ = -5_604.0;
            int size = 1_401;
            double step = 24.0, targetX = 0.0, targetZ = 0.0;
            double search = 16_000.0, profileHalf = 1_600.0;
            int profileSamples = 401;
            double spacing = 3_200.0, jitter = 0.45;
            V2SubductionField.Parameters d = V2SubductionField.DEFAULT_PARAMETERS;
            double epsilon = d.polarityEpsilon();
            double closing = d.referenceClosingRate(), trenchOffset = d.trenchOffsetFraction();
            double trenchWidth = d.trenchHalfWidthFraction(), forearcStart = d.forearcStartFraction();
            double forearcEnd = d.forearcEndFraction(), forearcRamp = d.forearcRampFraction();
            double arcOffset = d.arcOffsetFraction(), arcWidth = d.arcHalfWidthFraction();
            double reach = d.edgeReachFraction(), endpointTaper = d.endpointTaperFraction();
            double trenchDepth = d.maxTrenchE(), arcHeight = d.maxArcE();
            Path output = Path.of("subduction-candidate");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" -> step = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--profile-target-x" -> targetX = Double.parseDouble(value(args, ++i, "--profile-target-x"));
                    case "--profile-target-z" -> targetZ = Double.parseDouble(value(args, ++i, "--profile-target-z"));
                    case "--profile-search-blocks" -> search = Double.parseDouble(value(args, ++i, "--profile-search-blocks"));
                    case "--profile-half-length" -> profileHalf = Double.parseDouble(value(args, ++i, "--profile-half-length"));
                    case "--profile-samples" -> profileSamples = Integer.parseInt(value(args, ++i, "--profile-samples"));
                    case "--spacing-blocks" -> spacing = Double.parseDouble(value(args, ++i, "--spacing-blocks"));
                    case "--jitter-fraction" -> jitter = Double.parseDouble(value(args, ++i, "--jitter-fraction"));
                    case "--polarity-epsilon" -> epsilon = Double.parseDouble(value(args, ++i, "--polarity-epsilon"));
                    case "--max-trench-e" -> trenchDepth = Double.parseDouble(value(args, ++i, "--max-trench-e"));
                    case "--max-arc-e" -> arcHeight = Double.parseDouble(value(args, ++i, "--max-arc-e"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            if (size < 32 || size > 2_048 || !(step > 0.0) || !Double.isFinite(step)
                    || !Double.isFinite(originX) || !Double.isFinite(originZ)
                    || !Double.isFinite(targetX) || !Double.isFinite(targetZ)
                    || !(search > 0.0) || !Double.isFinite(search)
                    || !(profileHalf > 0.0) || !Double.isFinite(profileHalf)
                    || profileSamples < 3 || profileSamples > 20_001
                    || !(spacing > 0.0) || !Double.isFinite(spacing)
                    || jitter < 0.0 || jitter >= 0.5 || !Double.isFinite(jitter)
                    || output.isAbsolute() || output.normalize().startsWith("..") || output.toString().isBlank()) {
                throw new IllegalArgumentException("invalid preview option");
            }
            return new Options(seed, originX, originZ, size, step, targetX, targetZ,
                    search, profileHalf, profileSamples, spacing, jitter, epsilon,
                    closing, trenchOffset, trenchWidth, forearcStart, forearcEnd, forearcRamp,
                    arcOffset, arcWidth, reach, endpointTaper, trenchDepth, arcHeight, output.normalize());
        }

        private static String value(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException("Missing value for " + flag);
            return args[index];
        }
    }
}
