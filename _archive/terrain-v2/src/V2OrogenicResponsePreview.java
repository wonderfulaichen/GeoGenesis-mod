package com.geogenesis.worldgen.terrain.v2;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** Headless diagnostic preview for the pure-Java orogenic-uplift candidate. */
public final class V2OrogenicResponsePreview {
    private static final int BANNER_HEIGHT = 58;
    private static final String KIND = "convergent-uplift-envelope-candidate-not-minecraft-terrain";
    private static final double BASE_MIN = -0.28;
    private static final double BASE_MAX = 0.38;

    private V2OrogenicResponsePreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(options.spacing, options.jitter));
        V2CrustField crust = new V2CrustField();
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField.Parameters responseParameters = new V2OrogenicResponseField.Parameters(
                options.reachFraction, options.referenceClosingRate, options.maxUpliftE);
        V2OrogenicResponseField uplift = new V2OrogenicResponseField(plates, crust, responseParameters);
        V2TectonicHeightField field = new V2TectonicHeightField(base);
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ,
                options.size, options.blocksPerPixel);
        V2OrogenicResponseField.Prepared prepared = uplift.prepare(options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        render(options, frame, plates, field, prepared);
    }

    private static void render(Options options, V2PreviewFrame frame, V2PlateField plates,
                               V2TectonicHeightField field,
                               V2OrogenicResponseField.Prepared prepared) throws IOException {
        int count = frame.pixelCount();
        V2TectonicHeightField.Sample[] samples = new V2TectonicHeightField.Sample[count];
        double[] finalValues = new double[count];
        double minResponse = Double.POSITIVE_INFINITY;
        double maxResponse = Double.NEGATIVE_INFINITY;
        int active = 0;
        double modeBudgetMax = 0.0;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                V2TectonicHeightField.Sample sample = field.sample(options.seed,
                        frame.centerX(px), frame.centerZ(py), prepared, true);
                samples[index] = sample;
                finalValues[index] = sample.finalE();
                V2OrogenicResponseField.Sample response = sample.response();
                modeBudgetMax = Math.max(modeBudgetMax, response.collisionModeWeight()
                        + response.subductionModeWeight() + response.oceanOceanConvergenceWeight()
                        + response.continentalRiftWeight() + response.oceanRidgeWeight()
                        + response.mixedDivergenceWeight() + response.transformWeight());
                minResponse = Math.min(minResponse, sample.orogenicE());
                maxResponse = Math.max(maxResponse, sample.orogenicE());
                if (sample.orogenicE() > 0.0) active++;
            }
        }
        List<V2ZeroContour.Segment> baseContour = V2ZeroContour.extract(frame, baseValues(samples));
        List<V2ZeroContour.Segment> finalContour = V2ZeroContour.extract(frame, finalValues);
        PlateEdgeSet edges = V2PlateTopology.edges(plates, options.seed, frame.minX(), frame.minZ(),
                frame.maxX(), frame.maxZ(), 4.0 * options.spacing);
        renderMap(options, frame, samples, prepared, baseContour, finalContour);
        Profile profile = chooseProfile(options, frame, prepared, field, options.seed, plates, prepared.crustField());
        renderProfile(options, frame, profile, options.maxUpliftE);
        writeProfileTsv(options, profile);
        writeSummary(options, frame, plates, active, count, maxResponse, modeBudgetMax, edges, profile);
        System.out.printf(Locale.ROOT,
                "V2OrogenicResponsePreview PASS seed=%d samples=%d active=%d responseMax=%.6f edges=%d open=%d ambiguous=%d profile=%s output=%s%n",
                options.seed, count, active, maxResponse, edges.edges().size(), edges.openPairs(), edges.ambiguousPairs(),
                profile == null ? "none" : profile.pair(), options.output);
    }

    private static void writeSummary(Options options, V2PreviewFrame frame, V2PlateField plates,
                                     int active, int sampleCount, double maxResponse, double modeBudgetMax,
                                     PlateEdgeSet edges, Profile profile) throws IOException {
        String[] members = {
                "  \"activeSamples\": " + active,
                "  \"sampleCount\": " + sampleCount,
                "  \"activeFraction\": " + format(sampleCount == 0 ? 0.0 : (double) active / sampleCount),
                "  \"sampleMaxResponse\": " + format(maxResponse),
                "  \"sampleMaxModeBudget\": " + format(modeBudgetMax),
                "  \"modeReferenceRate\": " + format(V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE),
                "  \"enumeratedEdges\": " + edges.edges().size(),
                "  \"openPairs\": " + edges.openPairs(),
                "  \"ambiguousPairs\": " + edges.ambiguousPairs(),
                "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString()))
        };
        String json = V2PreviewMetadata.jsonWithoutImage(options.seed, plates, frame,
                KIND, "summary", members);
        V2PreviewOutput.writeText(options.output.resolve("summary.json"), json);
    }

    private static double[] baseValues(V2TectonicHeightField.Sample[] samples) {
        double[] values = new double[samples.length];
        for (int i = 0; i < values.length; i++) values[i] = samples[i].baseE();
        return values;
    }

    private static void renderMap(Options options, V2PreviewFrame frame,
                                  V2TectonicHeightField.Sample[] samples,
                                  V2OrogenicResponseField.Prepared prepared,
                                  List<V2ZeroContour.Segment> baseContour,
                                  List<V2ZeroContour.Segment> finalContour) throws IOException {
        writeMap(options, frame, "base-e-before", "base_e_before",
                sampleValues(samples, MapChannel.BASE), BASE_MIN, BASE_MAX,
                new Color(36, 105, 137), new Color(232, 225, 199),
                "base elevation before tectonic response; abstract e only", baseContour, null);
        writeMap(options, frame, "orogenic-drive", "orogenic_drive",
                sampleValues(samples, MapChannel.DRIVE), 0.0, 1.0,
                new Color(44, 61, 88), new Color(236, 150, 83),
                "positive normal-motion proxy before response budget allocation", List.of(), null);
        writeMap(options, frame, "orogenic-effective-drive", "orogenic_effective_drive",
                sampleValues(samples, MapChannel.EFFECTIVE_DRIVE), 0.0, 1.0,
                new Color(44, 61, 88), new Color(236, 150, 83),
                "effective normalized drive; directly determines uplift delta", List.of(), null);
        writeMap(options, frame, "orogenic-support", "orogenic_support",
                sampleValues(samples, MapChannel.SUPPORT), 0.0, 1.0,
                new Color(29, 94, 120), new Color(239, 211, 126),
                "maximum smooth spatial support among nearby edges", List.of(), null);
        writeMap(options, frame, "orogenic-crust-low", "orogenic_crust_low",
                sampleValues(samples, MapChannel.LOW_SIDE_CRUST), 0.0, 1.0,
                new Color(44, 61, 88), new Color(176, 204, 166),
                "continuous crust-composition proxy on the low-key side", List.of(), null);
        writeMap(options, frame, "orogenic-crust-high", "orogenic_crust_high",
                sampleValues(samples, MapChannel.HIGH_SIDE_CRUST), 0.0, 1.0,
                new Color(44, 61, 88), new Color(214, 177, 123),
                "continuous crust-composition proxy on the high-key side", List.of(), null);
        writeMap(options, frame, "orogenic-crust-two-sided", "orogenic_crust_two_sided",
                sampleValues(samples, MapChannel.TWO_SIDED_CRUST), 0.0, 1.0,
                new Color(44, 61, 88), new Color(219, 145, 99),
                "product of stable plate-owned composition candidates", List.of(), null);
        writeMap(options, frame, "mode-collision", "mode_collision",
                sampleValues(samples, MapChannel.COLLISION_MODE), 0.0, 1.0,
                new Color(45, 79, 112), new Color(224, 115, 70),
                "allocated continental-continent convergence share", List.of(), null);
        writeMap(options, frame, "mode-subduction", "mode_subduction",
                sampleValues(samples, MapChannel.SUBDUCTION_MODE), 0.0, 1.0,
                new Color(42, 93, 130), new Color(218, 157, 76),
                "allocated oceanic-continental convergence share", List.of(), null);
        writeMap(options, frame, "mode-unmodeled", "mode_unmodeled",
                sampleValues(samples, MapChannel.UNMODELED_MODE), 0.0, 1.0,
                new Color(53, 74, 92), new Color(193, 190, 127),
                "ocean-ocean convergence and rift modes; diagnostics only", List.of(), null);
        writeMap(options, frame, "mode-transform", "mode_transform",
                sampleValues(samples, MapChannel.TRANSFORM_MODE), 0.0, 1.0,
                new Color(44, 71, 106), new Color(112, 178, 158),
                "horizontal transform-motion share; no height response", List.of(), null);
        writeMap(options, frame, "orogenic-e", "orogenic_e", 
                sampleValues(samples, MapChannel.UPLIFT), 0.0, options.maxUpliftE,
                new Color(41, 74, 107), new Color(222, 113, 64),
                "bounded positive kinematic uplift envelope; not full orogenesis", List.of(), prepared);
        writeMap(options, frame, "base-e-after", "base_e_after",
                sampleValues(samples, MapChannel.FINAL), BASE_MIN, BASE_MAX,
                new Color(36, 105, 137), new Color(232, 225, 199),
                "baseE + allocated collision uplift; abstract e only", finalContour, null);
    }

    private static void writeMap(Options options, V2PreviewFrame frame, String fileName, String channel,
                                 double[] values, double min, double max, Color low, Color high,
                                 String description, List<V2ZeroContour.Segment> contour,
                                 V2OrogenicResponseField.Prepared prepared) throws IOException {
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        double actualMin = Double.POSITIVE_INFINITY;
        double actualMax = Double.NEGATIVE_INFINITY;
        for (int y = 0; y < frame.size(); y++) {
            for (int x = 0; x < frame.size(); x++) {
                double value = values[y * frame.size() + x];
                actualMin = Math.min(actualMin, value);
                actualMax = Math.max(actualMax, value);
                image.setRGB(x, y, blend(low.getRGB() & 0xffffff, high.getRGB() & 0xffffff,
                        (value - min) / (max - min)));
            }
        }
        if (prepared != null) drawBoundaryType(image, frame, prepared);
        if (!contour.isEmpty()) drawContour(image, frame, contour);
        drawBanner(image, options, channel, description, min, max);
        Path relativePng = options.output.resolve(fileName + ".png");
        String metadata = mapMetadata(options, frame, channel, actualMin, actualMax, relativePng,
                "  \"fixedColorScale\": {\"min\": " + format(min) + ", \"max\": " + format(max) + "}",
                "  \"description\": " + quote(description),
                "  \"zeroContour\": " + quote(contour.isEmpty() ? "not-rendered" : "interpolated from the corresponding height field"));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relativePng), image, metadata);
    }

    private static void drawBoundaryType(BufferedImage image, V2PreviewFrame frame,
                                         V2OrogenicResponseField.Prepared prepared) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
                PlateEdge geometry = edge.geometry();
                if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
                double normal = edge.componentsAt(0.5).normalRate();
                graphics.setColor(normal > 0.0 ? new Color(173, 67, 45, 110) : new Color(30, 37, 42, 42));
                graphics.setStroke(new BasicStroke(normal > 0.0 ? 1.0f : 0.6f));
                graphics.drawLine(frame.pixelX(geometry.x1()), frame.pixelZ(geometry.z1()),
                        frame.pixelX(geometry.x2()), frame.pixelZ(geometry.z2()));
            }
        } finally {
            graphics.dispose();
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
            graphics.fillRect(0, 0, image.getWidth(), BANNER_HEIGHT);
            graphics.setColor(Color.WHITE);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            graphics.drawString(channel + " | PURE JAVA CANDIDATE", 10, 18);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            graphics.drawString(String.format(Locale.ROOT,
                    "seed=%d origin=(%.0f,%.0f) step=%.1f blocks/px; fixed %.3f..%.3f",
                    options.seed, options.originX, options.originZ, options.blocksPerPixel, min, max), 10, 35);
            graphics.drawString(description, 10, 51);
        } finally {
            graphics.dispose();
        }
    }

    private static double[] sampleValues(V2TectonicHeightField.Sample[] samples, MapChannel channel) {
        double[] values = new double[samples.length];
        for (int i = 0; i < values.length; i++) {
            V2TectonicHeightField.Sample sample = samples[i];
            values[i] = switch (channel) {
                case BASE -> sample.baseE();
                case FINAL -> sample.finalE();
                case DRIVE -> sample.response().convergenceDrive();
                case EFFECTIVE_DRIVE -> sample.response().effectiveDrive();
                case SUPPORT -> sample.response().spatialSupport();
                case LOW_SIDE_CRUST -> sample.response().lowSideContinentalProxy();
                case HIGH_SIDE_CRUST -> sample.response().highSideContinentalProxy();
                case TWO_SIDED_CRUST -> sample.response().twoSidedCrustProxy();
                case COLLISION_MODE -> sample.response().collisionModeWeight();
                case SUBDUCTION_MODE -> sample.response().subductionModeWeight();
                case UNMODELED_MODE -> sample.response().oceanOceanConvergenceWeight()
                        + sample.response().continentalRiftWeight() + sample.response().oceanRidgeWeight()
                        + sample.response().mixedDivergenceWeight();
                case TRANSFORM_MODE -> sample.response().transformWeight();
                case UPLIFT -> sample.orogenicE();
            };
        }
        return values;
    }

    private static int blend(int low, int high, double fraction) {
        return V2PlatePalette.blend(low, high, Math.max(0.0, Math.min(1.0, fraction)));
    }

    private static Profile chooseProfile(Options options, V2PreviewFrame frame,
                                         V2OrogenicResponseField.Prepared prepared,
                                         V2TectonicHeightField field, long seed,
                                         V2PlateField plates, V2CrustField crust) {
        BoundaryKinematics.KinematicEdge best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            BoundaryKinematics.Components components = edge.componentsAt(0.5);
            if (!(components.normalRate() > 0.0)) continue;
            double centerX = geometry.midpointX();
            double centerZ = geometry.midpointZ();
            double distance = Math.hypot(centerX - options.targetX, centerZ - options.targetZ);
            if (distance > options.searchBlocks) continue;
            V2BoundaryModeAllocator.Weights modes = prepared.modeWeights(edge,
                    components.normalRate(), components.signedShear());
            double drive = modes.collision();
            double score = drive - distance / options.searchBlocks * 0.01;
            if (score > bestScore) {
                best = edge;
                bestScore = score;
            }
        }
        if (best == null) return null;
        PlateEdge geometry = best.geometry();
        double centerX = geometry.midpointX();
        double centerZ = geometry.midpointZ();
        double half = Math.min(options.profileHalfLength, Math.min(
                Math.min(centerX - frame.minX(), frame.maxX() - centerX) / Math.max(1.0e-12, Math.abs(geometry.normalX())),
                Math.min(centerZ - frame.minZ(), frame.maxZ() - centerZ) / Math.max(1.0e-12, Math.abs(geometry.normalZ()))));
        half = Math.max(0.0, Math.min(options.profileHalfLength, half));
        int count = options.profileSamples;
        double[] distance = new double[count];
        double[] before = new double[count];
        double[] after = new double[count];
        double[] uplift = new double[count];
        double[] support = new double[count];
        double[] drive = new double[count];
        double[] effectiveDrive = new double[count];
        double[] lowSide = new double[count];
        double[] highSide = new double[count];
        double[] twoSided = new double[count];
        V2OrogenicResponseField.Parameters responseParameters = prepared.parameters();
        V2OrogenicResponseField.Prepared profilePrepared = new V2OrogenicResponseField(
                plates, prepared.plateCrustField(), responseParameters).prepare(seed,
                centerX - options.profileHalfLength, centerZ - options.profileHalfLength,
                centerX + options.profileHalfLength, centerZ + options.profileHalfLength);
        for (int i = 0; i < count; i++) {
            double d = -half + 2.0 * half * i / (count - 1.0);
            double x = centerX + geometry.normalX() * d;
            double z = centerZ + geometry.normalZ() * d;
            V2TectonicHeightField.Sample sample = field.sample(seed, x, z, profilePrepared, true);
            distance[i] = d;
            before[i] = sample.baseE();
            after[i] = sample.finalE();
            uplift[i] = sample.orogenicE();
            support[i] = sample.response().spatialSupport();
            drive[i] = sample.response().convergenceDrive();
            effectiveDrive[i] = sample.response().effectiveDrive();
            lowSide[i] = sample.response().lowSideContinentalProxy();
            highSide[i] = sample.response().highSideContinentalProxy();
            twoSided[i] = sample.response().twoSidedCrustProxy();
        }
        return new Profile(geometry.pair(), geometry, centerX, centerZ,
                distance, before, after, uplift, support, drive, effectiveDrive,
                lowSide, highSide, twoSided);
    }

    private static void renderProfile(Options options, V2PreviewFrame frame, Profile profile,
                                      double upliftScaleMax) throws IOException {
        BufferedImage image = new BufferedImage(1200, 880, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(247, 247, 241));
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setColor(new Color(23, 30, 35));
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            graphics.drawString("Convergent boundary normal profile | candidate only", 20, 28);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            if (profile == null) {
                graphics.drawString("No interior convergent continental edge profile found in this window.", 20, 60);
            } else {
                graphics.drawString(String.format(Locale.ROOT,
                        "pair=%s midpoint=(%.1f, %.1f), normal=(%.4f, %.4f)", profile.pair(),
                        profile.centerX(), profile.centerZ(), profile.edge().normalX(), profile.edge().normalZ()), 20, 50);
                drawProfileTracks(graphics, profile, upliftScaleMax);
            }
        } finally {
            graphics.dispose();
        }
        Path relativePng = options.output.resolve("orogenic-profile.png");
        String metadata = metadata(options, frame, "orogenic-profile", 0.0, options.maxUpliftE,
                relativePng,
                "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString())),
                "  \"profileSamples\": " + options.profileSamples);
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relativePng), image, metadata);
    }

    private static void drawProfileTracks(Graphics2D graphics, Profile profile, double upliftScaleMax) {
        int left = 180, right = 1160, top = 80, height = 76, gap = 18;
        double[] min = {BASE_MIN, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, BASE_MIN};
        double[] max = {BASE_MAX, 1.0, 1.0, 1.0, 1.0, 1.0, upliftScaleMax, BASE_MAX};
        double[][] series = {profile.before(), profile.drive(), profile.effectiveDrive(), profile.lowSide(),
                profile.highSide(), profile.twoSided(), profile.uplift(), profile.after()};
        String[] names = {"baseE before", "convergence proxy", "effective drive", "low-side crust proxy",
                "high-side crust proxy", "two-sided proxy", "uplift envelope", "baseE after"};
        Color[] colors = {new Color(40, 112, 145), new Color(211, 99, 58),
                new Color(241, 177, 96), new Color(116, 151, 109),
                new Color(182, 137, 79), new Color(219, 145, 99),
                new Color(211, 99, 58), new Color(92, 132, 82)};
        for (int row = 0; row < series.length; row++) {
            int yTop = top + row * (height + gap);
            graphics.setColor(new Color(222, 224, 220));
            graphics.drawRect(left, yTop, right - left, height);
            graphics.setColor(new Color(66, 73, 76));
            graphics.drawString(names[row], 20, yTop + 18);
            drawCurve(graphics, profile.distance(), series[row], min[row], max[row], left, yTop,
                    right - left, height, colors[row]);
            if (row == 0 || row == series.length - 1) {
                int zeroY = yTop + height - (int) Math.round((0.0 - min[row]) / (max[row] - min[row]) * height);
                graphics.setColor(new Color(70, 75, 76, 120));
                graphics.drawLine(left, zeroY, right, zeroY);
            }
        }
        int lastTrackBottom = top + (series.length - 1) * (height + gap) + height;
        graphics.setColor(new Color(65, 70, 72));
        graphics.drawString(String.format(Locale.ROOT, "distance along boundary normal: %.1f .. %.1f blocks",
                profile.distance()[0], profile.distance()[profile.distance().length - 1]), left, lastTrackBottom + 22);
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

    private static void writeProfileTsv(Options options, Profile profile) throws IOException {
        if (profile == null) return;
        StringBuilder text = new StringBuilder("distanceBlocks\txBlocks\tzBlocks\tbaseE\tconvergenceDrive\teffectiveDrive\tlowSideContinentalProxy\thighSideContinentalProxy\ttwoSidedCrustProxy\torogenicE\tfinalE\tspatialSupport\n");
        for (int i = 0; i < profile.distance().length; i++) {
            double d = profile.distance()[i];
            double x = profile.centerX() + profile.edge().normalX() * d;
            double z = profile.centerZ() + profile.edge().normalZ() * d;
            text.append(String.format(Locale.ROOT, "%.6f\t%.6f\t%.6f\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g\t%.12g%n",
                    d, x, z, profile.before()[i], profile.drive()[i], profile.effectiveDrive()[i],
                    profile.lowSide()[i], profile.highSide()[i], profile.twoSided()[i],
                    profile.uplift()[i], profile.after()[i], profile.support()[i]));
        }
        V2PreviewOutput.writeText(options.output.resolve("orogenic-profile.tsv"), text.toString());
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static String mapMetadata(Options options, V2PreviewFrame frame, String channel,
                                      double min, double max, Path imagePath, String... extra) {
        return metadata(options, frame, channel, min, max, imagePath, extra);
    }

    private static String metadata(Options options, V2PreviewFrame frame, String channel,
                                   double min, double max, Path imagePath, String... extra) {
        V2OrogenicResponseField.Parameters parameters = new V2OrogenicResponseField.Parameters(
                options.reachFraction, options.referenceClosingRate, options.maxUpliftE);
        String[] members = new String[extra.length + 17];
        members[0] = "  \"channel\": " + quote(channel);
        members[1] = "  \"sampleMin\": " + format(min);
        members[2] = "  \"sampleMax\": " + format(max);
        members[3] = "  \"landSeaMask\": false";
        members[4] = "  \"minecraftYMapping\": false";
        members[5] = "  \"response\": \"positive continental-collision share of allocated kinematic budget\"";
        members[6] = "  \"crustGate\": \"stable plate-owned class; no world-coordinate probe\"";
        members[7] = "  \"referenceUse\": \"independent conceptual inspiration; no code/data/figures copied\"";
        members[8] = "  \"parametersAreCandidates\": true";
        members[9] = "  \"spacingBlocks\": " + format(options.spacing);
        members[10] = "  \"jitterFraction\": " + format(options.jitter);
        members[11] = "  \"motionModel\": \"RIGID_ROTATION\"";
        members[12] = "  \"reachFraction\": " + format(parameters.reachFraction());
        members[13] = "  \"referenceClosingRate\": " + format(parameters.referenceClosingRate());
        members[14] = "  \"modeReferenceRate\": " + format(V2OrogenicResponseField.MODE_REFERENCE_RATE);
        members[15] = "  \"maxUpliftE\": " + format(parameters.maxUpliftE());
        members[16] = "  \"combination\": \"stable plate-pair mode allocation times spatial support\"";
        System.arraycopy(extra, 0, members, 17, extra.length);
        return V2PreviewMetadata.jsonWithImage(options.seed, frame, options.output,
                imagePath.getFileName().toString(), KIND, channel, members);
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.12g", value);
    }

    private enum MapChannel { BASE, FINAL, DRIVE, EFFECTIVE_DRIVE, SUPPORT, LOW_SIDE_CRUST, HIGH_SIDE_CRUST,
        TWO_SIDED_CRUST, COLLISION_MODE, SUBDUCTION_MODE, UNMODELED_MODE, TRANSFORM_MODE, UPLIFT }

    private record Profile(PlatePair pair, PlateEdge edge, double centerX, double centerZ,
                           double[] distance, double[] before, double[] after,
                           double[] uplift, double[] support, double[] drive, double[] effectiveDrive,
                           double[] lowSide, double[] highSide, double[] twoSided) {
    }

    private record Options(long seed, double originX, double originZ, int size, double blocksPerPixel,
                           double targetX, double targetZ, double searchBlocks, double profileHalfLength,
                           int profileSamples, double spacing, double jitter, double reachFraction,
                           double referenceClosingRate, double maxUpliftE, Path output) {
        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5_604.0;
            double originZ = -5_604.0;
            int size = 1_401;
            double step = 8.0;
            double targetX = 0.0;
            double targetZ = 0.0;
            double search = 16_000.0;
            double profileHalf = 1_600.0;
            int profileSamples = 401;
            double spacing = 3_200.0;
            double jitter = 0.45;
            double reachFraction = V2OrogenicResponseField.DEFAULT_PARAMETERS.reachFraction();
            double referenceClosingRate = V2OrogenicResponseField.DEFAULT_PARAMETERS.referenceClosingRate();
            double maxUpliftE = V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE();
            Path output = Path.of("orogenic-response-candidate");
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
                    case "--reach-fraction" -> reachFraction = Double.parseDouble(value(args, ++i, "--reach-fraction"));
                    case "--reference-closing-rate" -> referenceClosingRate = Double.parseDouble(value(args, ++i, "--reference-closing-rate"));
                    case "--max-uplift-e" -> maxUpliftE = Double.parseDouble(value(args, ++i, "--max-uplift-e"));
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
                    || !(reachFraction > 0.0) || !Double.isFinite(reachFraction)
                    || !(referenceClosingRate > 0.0) || !Double.isFinite(referenceClosingRate)
                    || !(maxUpliftE > 0.0) || !Double.isFinite(maxUpliftE)
                    || output.isAbsolute() || output.normalize().startsWith("..") || output.toString().isBlank()) {
                throw new IllegalArgumentException("invalid preview option");
            }
            return new Options(seed, originX, originZ, size, step, targetX, targetZ,
                    search, profileHalf, profileSamples, spacing, jitter, reachFraction,
                    referenceClosingRate, maxUpliftE, output.normalize());
        }

        private static String value(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException("Missing value for " + flag);
            return args[index];
        }
    }
}
