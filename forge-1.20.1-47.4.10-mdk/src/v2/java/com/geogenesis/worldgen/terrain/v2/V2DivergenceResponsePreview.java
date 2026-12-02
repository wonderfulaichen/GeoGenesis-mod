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

/** Headless preview of pure-Java continental-rift and ocean-ridge candidates. */
public final class V2DivergenceResponsePreview {
    private static final String KIND = "continental-rift-and-ocean-ridge-candidate-not-minecraft-terrain";
    private static final double BASE_MIN = -0.28;
    private static final double BASE_MAX = 0.38;
    private static final int LEFT = 190;
    private static final int RIGHT = 1170;
    private static final int TOP = 82;
    private static final int TRACK_HEIGHT = 70;
    private static final int TRACK_GAP = 18;

    private V2DivergenceResponsePreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(options.spacing, options.jitter));
        V2PlateCrustField crust = new V2PlateCrustField();
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField collision = new V2OrogenicResponseField(plates, crust.localVariationField());
        V2SubductionField subduction = new V2SubductionField(plates, crust, V2SubductionField.DEFAULT_PARAMETERS);
        V2DivergenceResponseField divergence = new V2DivergenceResponseField(plates, crust, options.parameters());
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ,
                options.size, options.blocksPerPixel);
        double profileMargin = 0.60 * options.spacing;
        double minX = frame.minX() - profileMargin, minZ = frame.minZ() - profileMargin;
        double maxX = frame.maxX() + profileMargin, maxZ = frame.maxZ() + profileMargin;
        V2OrogenicResponseField.Prepared collisionPrepared = collision.prepare(options.seed, minX, minZ, maxX, maxZ);
        V2SubductionField.Prepared subductionPrepared = subduction.prepare(options.seed, minX, minZ, maxX, maxZ);
        V2DivergenceResponseField.Prepared divergencePrepared = divergence.prepare(options.seed,
                minX, minZ, maxX, maxZ);
        render(options, frame, plates, base, collisionPrepared, subductionPrepared, divergencePrepared);
    }

    private static void render(Options options, V2PreviewFrame frame, V2PlateField plates,
                               V2BaseHeightField base, V2OrogenicResponseField.Prepared collision,
                               V2SubductionField.Prepared subduction,
                               V2DivergenceResponseField.Prepared divergence) throws IOException {
        String[] layers = {"rift-valley", "rift-shoulder", "ridge-swell", "ridge-axial",
                "rift-net-e", "ridge-net-e", "mode-continental-rift", "mode-ocean-ridge",
                "mode-mixed-divergence", "base-e-before-divergence", "base-e-after-divergence"};
        BufferedImage[] images = new BufferedImage[layers.length];
        for (int i = 0; i < images.length; i++) images[i] = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        double[] baseValues = new double[frame.pixelCount()];
        double[] finalValues = new double[frame.pixelCount()];
        int activeRift = 0, activeRidge = 0;
        double maxRift = 0.0, maxRidge = 0.0, maxModeBudget = 0.0;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                double x = frame.centerX(px), z = frame.centerZ(py);
                V2BaseHeightField.Sample b = base.sample(options.seed, x, z);
                V2OrogenicResponseField.Sample c = collision.sample(x, z);
                V2SubductionField.Sample s = subduction.sample(x, z);
                V2DivergenceResponseField.Sample d = divergence.sample(x, z);
                double finalE = b.baseE() + c.orogenicE() + s.subductionE() + d.divergenceE();
                baseValues[index] = b.baseE();
                finalValues[index] = finalE;
                maxRift = Math.max(maxRift, Math.max(-d.riftValleyE(), d.riftShoulderE()));
                maxRidge = Math.max(maxRidge, Math.max(d.ridgeSwellE(), -d.ridgeAxialE()));
                if (d.riftModeWeight() > 0.0) activeRift++;
                if (d.ridgeModeWeight() > 0.0) activeRidge++;
                double collisionBudget = c.collisionModeWeight() + c.subductionModeWeight()
                        + c.oceanOceanConvergenceWeight() + c.continentalRiftWeight()
                        + c.oceanRidgeWeight() + c.mixedDivergenceWeight() + c.transformWeight();
                double subductionBudget = s.collisionModeWeight() + s.subductionModeWeight()
                        + s.oceanOceanConvergenceWeight() + s.continentalRiftWeight()
                        + s.oceanRidgeWeight() + s.mixedDivergenceWeight() + s.transformWeight();
                double divergenceBudget = d.riftModeWeight() + d.ridgeModeWeight() + d.mixedDivergenceModeWeight();
                maxModeBudget = Math.max(maxModeBudget,
                        Math.max(collisionBudget, Math.max(subductionBudget, divergenceBudget)));
                set(images[0], px, py, d.riftValleyE(), -options.parameters().maxRiftValleyE(), 0.0,
                        new Color(230, 232, 222), new Color(46, 103, 139));
                set(images[1], px, py, d.riftShoulderE(), 0.0, options.parameters().maxRiftShoulderE(),
                        new Color(38, 72, 99), new Color(220, 153, 84));
                set(images[2], px, py, d.ridgeSwellE(), 0.0, options.parameters().maxRidgeSwellE(),
                        new Color(34, 80, 117), new Color(224, 178, 97));
                set(images[3], px, py, d.ridgeAxialE(), -options.parameters().maxRidgeAxialE(), 0.0,
                        new Color(230, 232, 222), new Color(46, 103, 139));
                set(images[4], px, py, d.riftE(), -options.parameters().maxRiftValleyE(),
                        options.parameters().maxRiftShoulderE(), new Color(46, 103, 139), new Color(220, 153, 84));
                set(images[5], px, py, d.ridgeE(), -options.parameters().maxRidgeAxialE(),
                        options.parameters().maxRidgeSwellE(), new Color(46, 103, 139), new Color(224, 178, 97));
                set(images[6], px, py, d.riftModeWeight(), 0.0, 1.0,
                        new Color(45, 79, 112), new Color(224, 115, 70));
                set(images[7], px, py, d.ridgeModeWeight(), 0.0, 1.0,
                        new Color(42, 93, 130), new Color(218, 157, 76));
                set(images[8], px, py, d.mixedDivergenceModeWeight(), 0.0, 1.0,
                        new Color(53, 74, 92), new Color(193, 190, 127));
                set(images[9], px, py, b.baseE(), BASE_MIN, BASE_MAX,
                        new Color(36, 105, 137), new Color(232, 225, 199));
                set(images[10], px, py, finalE, BASE_MIN - options.parameters().maxRiftValleyE()
                                - V2SubductionField.DEFAULT_PARAMETERS.maxTrenchE(),
                        BASE_MAX + V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE()
                                + V2SubductionField.DEFAULT_PARAMETERS.maxArcE()
                                + options.parameters().maxRiftShoulderE()
                                + options.parameters().maxRidgeSwellE(),
                        new Color(36, 105, 137), new Color(232, 225, 199));
            }
        }
        List<V2ZeroContour.Segment> baseContour = V2ZeroContour.extract(frame, baseValues);
        List<V2ZeroContour.Segment> finalContour = V2ZeroContour.extract(frame, finalValues);
        V2DivergenceResponseField.Parameters p = options.parameters();
        double finalMin = BASE_MIN - p.maxRiftValleyE()
                - V2SubductionField.DEFAULT_PARAMETERS.maxTrenchE();
        double finalMax = BASE_MAX + V2OrogenicResponseField.DEFAULT_PARAMETERS.maxUpliftE()
                + V2SubductionField.DEFAULT_PARAMETERS.maxArcE() + p.maxRiftShoulderE()
                + p.maxRidgeSwellE();
        String[] channels = {"riftValleyE", "riftShoulderE", "ridgeSwellE", "ridgeAxialE",
                "riftE", "ridgeE", "continentalRiftModeWeight", "oceanRidgeModeWeight",
                "mixedDivergenceModeWeight", "baseEBeforeDivergence", "finalE"};
        double[] mins = {-p.maxRiftValleyE(), 0.0, 0.0, -p.maxRidgeAxialE(),
                -p.maxRiftValleyE(), -p.maxRidgeAxialE(), 0, 0, 0, BASE_MIN, finalMin};
        double[] maxs = {0.0, p.maxRiftShoulderE(), p.maxRidgeSwellE(), 0.0,
                p.maxRiftShoulderE(), p.maxRidgeSwellE(), 1, 1, 1, BASE_MAX, finalMax};
        String[] descriptions = {"negative axial depression of continental rift", "positive rift shoulders",
                "broad positive ocean ridge swell", "narrow negative ridge axial trough",
                "net continental rift response", "net ocean ridge response",
                "spatially aggregated continental-rift budget", "spatially aggregated ocean-ridge budget",
                "mixed divergence budget; no height response in this candidate",
                "abstract baseE before tectonic response", "baseE plus collision, subduction and divergence response"};
        for (int i = 0; i < layers.length; i++) {
            List<V2ZeroContour.Segment> contour = i == 9 ? baseContour : i == 10 ? finalContour : List.of();
            drawContour(images[i], frame, contour);
            writeMap(options, frame, plates, layers[i], channels[i], descriptions[i], images[i],
                    mins[i], maxs[i], contour.size());
        }
        Profile riftProfile = chooseProfile(options, frame, base, collision, subduction, divergence, true);
        Profile ridgeProfile = chooseProfile(options, frame, base, collision, subduction, divergence, false);
        renderProfile(options, frame, plates, riftProfile, "rift");
        renderProfile(options, frame, plates, ridgeProfile, "ridge");
        writeProfileTsv(options, riftProfile, "rift");
        writeProfileTsv(options, ridgeProfile, "ridge");
        writeSummary(options, frame, plates, divergence, activeRift, activeRidge,
                maxRift, maxRidge, maxModeBudget, riftProfile, ridgeProfile);
        System.out.printf(Locale.ROOT,
                "V2DivergenceResponsePreview PASS seed=%d samples=%d activeRift=%d activeRidge=%d maxRift=%.6f maxRidge=%.6f output=%s%n",
                options.seed, frame.pixelCount(), activeRift, activeRidge, maxRift, maxRidge, options.output);
    }

    private static void set(BufferedImage image, int x, int y, double value, double min, double max,
                            Color low, Color high) {
        double t = clamp01((value - min) / (max - min));
        int rgb = blend(low.getRGB() & 0xffffff, high.getRGB() & 0xffffff, t);
        image.setRGB(x, y, rgb);
    }

    private static int blend(int low, int high, double t) {
        int red = (int) Math.round(((low >> 16) & 255) * (1.0 - t) + ((high >> 16) & 255) * t);
        int green = (int) Math.round(((low >> 8) & 255) * (1.0 - t) + ((high >> 8) & 255) * t);
        int blue = (int) Math.round((low & 255) * (1.0 - t) + (high & 255) * t);
        return red << 16 | green << 8 | blue;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static void drawContour(BufferedImage image, V2PreviewFrame frame,
                                    List<V2ZeroContour.Segment> segments) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(250, 249, 238, 205));
            graphics.setStroke(new BasicStroke(2.2f));
            for (V2ZeroContour.Segment segment : segments) {
                graphics.drawLine(frame.pixelX(segment.x1()), frame.pixelZ(segment.z1()),
                        frame.pixelX(segment.x2()), frame.pixelZ(segment.z2()));
            }
        } finally {
            graphics.dispose();
        }
    }

    private static void writeMap(Options options, V2PreviewFrame frame, V2PlateField plates,
                                 String layer, String channel, String description, BufferedImage image,
                                 double min, double max, int contourSegments) throws IOException {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(13, 18, 22, 220));
            graphics.fillRect(0, 0, image.getWidth(), 58);
            graphics.setColor(Color.WHITE);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            graphics.drawString(channel + " | PURE JAVA DIVERGENCE CANDIDATE", 10, 18);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            graphics.drawString(String.format(Locale.ROOT,
                    "seed=%d origin=(%.0f,%.0f) step=%.1f; fixed %.3f..%.3f; no Minecraft mapping",
                    options.seed, options.originX, options.originZ, options.blocksPerPixel, min, max), 10, 35);
            graphics.drawString(description, 10, 51);
        } finally {
            graphics.dispose();
        }
        Path relative = options.output.resolve(layer + ".png");
        String metadata = metadata(options, frame, plates, layer, relative,
                "  \"channel\": \"" + channel + "\"",
                "  \"description\": \"" + description + "\"",
                "  \"fixedColorScale\": {\"min\": " + format(min) + ", \"max\": " + format(max) + "}",
                "  \"zeroContourSegments\": " + contourSegments);
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image, metadata);
    }

    private static Profile chooseProfile(Options options, V2PreviewFrame frame, V2BaseHeightField base,
                                         V2OrogenicResponseField.Prepared collision,
                                         V2SubductionField.Prepared subduction,
                                         V2DivergenceResponseField.Prepared divergence, boolean rift) {
        BoundaryKinematics.KinematicEdge selected = null;
        double selectedWeight = 0.0;
        double centerX = 0.0, centerZ = 0.0;
        for (BoundaryKinematics.KinematicEdge edge : divergence.edges()) {
            PlateEdge geometry = edge.geometry();
            double x = geometry.midpointX(), z = geometry.midpointZ();
            if (!frame.contains(x, z)) continue;
            BoundaryKinematics.Components motion = edge.componentsAt(0.5);
            V2BoundaryModeAllocator.Weights weights = divergence.modeWeights(edge,
                    motion.normalRate(), motion.signedShear());
            double weight = rift ? weights.continentalRift() : weights.oceanRidge();
            if (weight > selectedWeight) {
                selected = edge;
                selectedWeight = weight;
                centerX = x;
                centerZ = z;
            }
        }
        if (selected == null || !(selectedWeight > 0.0)) return null;
        double half = options.profileHalfLength;
        double normalX = selected.geometry().normalX(), normalZ = selected.geometry().normalZ();
        return sampleProfile(options, base, collision, subduction, divergence, selected,
                centerX, centerZ, normalX, normalZ, half);
    }

    private static Profile sampleProfile(Options options, V2BaseHeightField base,
                                         V2OrogenicResponseField.Prepared collision,
                                         V2SubductionField.Prepared subduction,
                                         V2DivergenceResponseField.Prepared divergence,
                                         BoundaryKinematics.KinematicEdge edge,
                                         double centerX, double centerZ, double normalX, double normalZ,
                                         double half) {
        int count = options.profileSamples;
        double[][] values = new double[19][count];
        for (int i = 0; i < count; i++) {
            double distance = -half + 2.0 * half * i / (count - 1.0);
            double x = centerX + normalX * distance, z = centerZ + normalZ * distance;
            V2BaseHeightField.Sample b = base.sample(options.seed, x, z);
            V2OrogenicResponseField.Sample c = collision.sample(x, z);
            V2SubductionField.Sample s = subduction.sample(x, z);
            V2DivergenceResponseField.DiagnosticSample d = divergence.diagnosticSample(x, z);
            V2DivergenceResponseField.Sample response = d.sample();
            double selectedValley = 0.0, otherValley = 0.0, selectedShoulder = 0.0, otherShoulder = 0.0;
            double selectedSwell = 0.0, otherSwell = 0.0, selectedAxial = 0.0, otherAxial = 0.0;
            for (V2DivergenceResponseField.EdgeContribution term : d.edgeContributions()) {
                boolean isSelected = term.edge().geometry().pair().equals(edge.geometry().pair());
                if (isSelected) {
                    selectedValley += term.riftValleyE();
                    selectedShoulder += term.riftShoulderE();
                    selectedSwell += term.ridgeSwellE();
                    selectedAxial += term.ridgeAxialE();
                } else {
                    otherValley += term.riftValleyE();
                    otherShoulder += term.riftShoulderE();
                    otherSwell += term.ridgeSwellE();
                    otherAxial += term.ridgeAxialE();
                }
            }
            values[0][i] = distance;
            values[1][i] = x;
            values[2][i] = z;
            values[3][i] = b.baseE();
            values[4][i] = c.orogenicE();
            values[5][i] = s.trenchE();
            values[6][i] = s.arcE();
            values[7][i] = response.riftValleyE();
            values[8][i] = response.riftShoulderE();
            values[9][i] = response.ridgeSwellE();
            values[10][i] = response.ridgeAxialE();
            values[11][i] = response.riftE();
            values[12][i] = response.ridgeE();
            values[13][i] = response.divergenceE();
            values[14][i] = b.baseE() + c.orogenicE() + s.subductionE() + response.divergenceE();
            values[15][i] = selectedValley + selectedShoulder;
            values[16][i] = otherValley + otherShoulder;
            values[17][i] = selectedSwell + selectedAxial;
            values[18][i] = otherSwell + otherAxial;
        }
        return new Profile(edge.geometry().pair(), centerX, centerZ, values);
    }

    private static void renderProfile(Options options, V2PreviewFrame frame, V2PlateField plates,
                                      Profile profile, String kind) throws IOException {
        int trackCount = 11;
        BufferedImage image = new BufferedImage(1200, TOP + trackCount * (TRACK_HEIGHT + TRACK_GAP) + 46,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(new Color(247, 247, 241));
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            g.setColor(new Color(23, 30, 35));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.drawString((kind.equals("rift") ? "Continental rift" : "Ocean ridge")
                    + " normal profile | candidate only", 20, 28);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            if (profile == null) {
                g.drawString("No matching divergent boundary in the prepared window.", 20, 55);
            } else {
                g.drawString(String.format(Locale.ROOT, "pair=%s midpoint=(%.1f, %.1f); distance follows edge normal",
                        profile.pair(), profile.centerX(), profile.centerZ()), 20, 50);
                drawProfileTracks(g, profile, options.parameters());
            }
        } finally {
            g.dispose();
        }
        String layer = kind + "-profile";
        Path relative = options.output.resolve(layer + ".png");
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image,
                metadata(options, frame, plates, layer, relative,
                        "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString())),
                        "  \"trackCount\": " + trackCount,
                        "  \"aggregation\": \"selected edge and all other edge terms\""));
        renderAttribution(options, frame, plates, profile, kind);
    }

    private static void drawProfileTracks(Graphics2D g, Profile p, V2DivergenceResponseField.Parameters params) {
        double[][] ranges = {{BASE_MIN, BASE_MAX}, {0, 0.20}, {-0.10, 0}, {0, 0.14},
                {-params.maxRiftValleyE(), 0}, {0, params.maxRiftShoulderE()}, 
                {0, params.maxRidgeSwellE()}, {-params.maxRidgeAxialE(), 0},
                {-params.maxRiftValleyE(), params.maxRiftShoulderE()},
                {-params.maxRidgeAxialE(), params.maxRidgeSwellE()},
                {BASE_MIN - params.maxRiftValleyE(), BASE_MAX + 0.20 + 0.14 + params.maxRidgeSwellE()}};
        int[] valueIndices = {3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14};
        String[] names = {"baseE", "collision uplift", "trenchE", "arcE", "rift valley",
                "rift shoulders", "ridge swell", "ridge axial trough", "net riftE", "net ridgeE", "finalE"};
        Color[] colors = {new Color(40, 112, 145), new Color(211, 99, 58), new Color(54, 126, 166),
                new Color(60, 137, 103), new Color(46, 103, 139), new Color(220, 153, 84),
                new Color(224, 178, 97), new Color(46, 103, 139), new Color(72, 118, 147),
                new Color(173, 137, 74), new Color(87, 118, 149)};
        for (int row = 0; row < valueIndices.length; row++) {
            int y = TOP + row * (TRACK_HEIGHT + TRACK_GAP);
            g.setColor(new Color(222, 224, 220));
            g.drawRect(LEFT, y, RIGHT - LEFT, TRACK_HEIGHT);
            g.setColor(new Color(66, 73, 76));
            g.drawString(names[row], 20, y + 18);
            drawCurve(g, p.values()[0], p.values()[valueIndices[row]], ranges[row][0], ranges[row][1],
                    LEFT, y, RIGHT - LEFT, TRACK_HEIGHT, colors[row]);
        }
        g.setColor(new Color(65, 70, 72));
        g.drawString("negative response is below baseE; positive response is above baseE.", LEFT,
                TOP + valueIndices.length * (TRACK_HEIGHT + TRACK_GAP) + 2);
    }

    private static void renderAttribution(Options options, V2PreviewFrame frame, V2PlateField plates,
                                          Profile profile, String kind) throws IOException {
        int tracks = 4;
        BufferedImage image = new BufferedImage(1200, TOP + tracks * (TRACK_HEIGHT + TRACK_GAP) + 52,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(new Color(247, 247, 241));
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            g.setColor(new Color(23, 30, 35));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.drawString("Selected divergent edge vs neighboring edges | " + kind, 20, 28);
            if (profile != null) drawAttributionTracks(g, profile, options.parameters());
        } finally {
            g.dispose();
        }
        String layer = kind + "-profile-attribution";
        Path relative = options.output.resolve(layer + ".png");
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image,
                metadata(options, frame, plates, layer, relative,
                        "  \"profilePair\": " + (profile == null ? "null" : quote(profile.pair().toString())),
                        "  \"trackNames\": [\"selected rift\", \"other rift\", \"selected ridge\", \"other ridge\"]",
                        "  \"trackRanges\": " + rangesJson(options.parameters()),
                        "  \"aggregation\": \"selected edge plus sum of all other edges reconstructs each channel\""));
    }

    private static void drawAttributionTracks(Graphics2D g, Profile p,
                                              V2DivergenceResponseField.Parameters params) {
        double[][] ranges = {{-params.maxRiftValleyE(), params.maxRiftShoulderE()},
                {-params.maxRiftValleyE(), params.maxRiftShoulderE()},
                {-params.maxRidgeAxialE(), params.maxRidgeSwellE()},
                {-params.maxRidgeAxialE(), params.maxRidgeSwellE()}};
        int[] indices = {15, 16, 17, 18};
        String[] names = {"selected edge: net rift", "other edges: net rift",
                "selected edge: net ridge", "other edges: net ridge"};
        Color[] colors = {new Color(206, 110, 66), new Color(137, 91, 74),
                new Color(54, 126, 166), new Color(75, 105, 129)};
        for (int row = 0; row < indices.length; row++) {
            int y = TOP + row * (TRACK_HEIGHT + TRACK_GAP);
            g.setColor(new Color(222, 224, 220));
            g.drawRect(LEFT, y, RIGHT - LEFT, TRACK_HEIGHT);
            g.setColor(new Color(66, 73, 76));
            g.drawString(names[row], 20, y + 18);
            drawCurve(g, p.values()[0], p.values()[indices[row]], ranges[row][0], ranges[row][1],
                    LEFT, y, RIGHT - LEFT, TRACK_HEIGHT, colors[row]);
        }
        g.setColor(new Color(65, 70, 72));
        g.drawString("Mode contributions use spatial support; response terms use their mode-weighted support.",
                LEFT, TOP + indices.length * (TRACK_HEIGHT + TRACK_GAP) + 4);
    }

    private static String rangesJson(V2DivergenceResponseField.Parameters p) {
        return "[[" + format(-p.maxRiftValleyE()) + ", " + format(p.maxRiftShoulderE()) + "], ["
                + format(-p.maxRiftValleyE()) + ", " + format(p.maxRiftShoulderE()) + "], ["
                + format(-p.maxRidgeAxialE()) + ", " + format(p.maxRidgeSwellE()) + "], ["
                + format(-p.maxRidgeAxialE()) + ", " + format(p.maxRidgeSwellE()) + "]]";
    }

    private static void drawCurve(Graphics2D g, double[] x, double[] y, double min, double max,
                                  int left, int top, int width, int height, Color color) {
        g.setColor(color);
        g.setStroke(new BasicStroke(2.0f));
        for (int i = 1; i < x.length; i++) {
            int x1 = left + (i - 1) * width / (x.length - 1);
            int x2 = left + i * width / (x.length - 1);
            int y1 = top + height - (int) Math.round(clamp01((y[i - 1] - min) / (max - min)) * height);
            int y2 = top + height - (int) Math.round(clamp01((y[i] - min) / (max - min)) * height);
            g.drawLine(x1, y1, x2, y2);
        }
    }

    private static void writeProfileTsv(Options options, Profile profile, String kind) throws IOException {
        if (profile == null) return;
        StringBuilder text = new StringBuilder("distanceBlocks\txBlocks\tzBlocks\tbaseE\tcollisionE\ttrenchE\tarcE\triftValleyE\triftShoulderE\tridgeSwellE\tridgeAxialE\triftE\tridgeE\tdivergenceE\tfinalE\tselectedRiftE\totherRiftE\tselectedRidgeE\totherRidgeE\n");
        for (int i = 0; i < profile.values()[0].length; i++) {
            for (int column = 0; column < profile.values().length; column++) {
                if (column == 0 || column == 1 || column == 2 || column >= 3) {
                    if (column > 0) text.append('\t');
                    text.append(String.format(Locale.ROOT, "%.12g", profile.values()[column][i]));
                }
            }
            text.append('\n');
        }
        V2PreviewOutput.writeText(options.output.resolve(kind + "-profile.tsv"), text.toString());
    }

    private static void writeSummary(Options options, V2PreviewFrame frame, V2PlateField plates,
                                    V2DivergenceResponseField.Prepared prepared,
                                    int activeRift, int activeRidge, double maxRift,
                                    double maxRidge, double maxModeBudget,
                                    Profile riftProfile, Profile ridgeProfile) throws IOException {
        String[] members = {"  \"activeRiftSamples\": " + activeRift,
                "  \"activeRidgeSamples\": " + activeRidge,
                "  \"sampleCount\": " + frame.pixelCount(),
                "  \"sampleMaxRiftResponse\": " + format(maxRift),
                "  \"sampleMaxRidgeResponse\": " + format(maxRidge),
                "  \"sampleMaxAllocatedModeBudget\": " + format(maxModeBudget),
                "  \"modeReferenceRate\": " + format(V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE),
                "  \"enumeratedEdges\": " + prepared.edges().size(),
                "  \"openPairs\": " + prepared.openPairs(),
                "  \"ambiguousPairs\": " + prepared.ambiguousPairs(),
                "  \"riftProfilePair\": " + (riftProfile == null ? "null" : quote(riftProfile.pair().toString())),
                "  \"ridgeProfilePair\": " + (ridgeProfile == null ? "null" : quote(ridgeProfile.pair().toString()))};
        V2PreviewOutput.writeText(options.output.resolve("summary.json"),
                V2PreviewMetadata.jsonWithoutImage(options.seed, plates, frame, KIND, "summary", members));
    }

    private static String metadata(Options options, V2PreviewFrame frame, V2PlateField plates,
                                  String layer, Path imagePath, String... extra) {
        String[] base = {"  \"landSeaMask\": false", "  \"minecraftYMapping\": false",
                "  \"parametersAreCandidates\": true",
                "  \"response\": \"continental rift and ocean ridge consume only their allocated divergence budgets\"",
                "  \"mixedDivergenceHeight\": \"zero in this candidate; budget remains diagnostic\"",
                "  \"parameters\": " + parametersJson(options.parameters())};
        String[] all = new String[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return V2PreviewMetadata.jsonWithImage(options.seed, plates, frame, options.output,
                imagePath.getFileName().toString(), KIND, layer, all);
    }

    private static String parametersJson(V2DivergenceResponseField.Parameters p) {
        return "{\"reachFraction\":" + format(p.reachFraction())
                + ",\"endpointTaperFraction\":" + format(p.endpointTaperFraction())
                + ",\"riftHalfWidthFraction\":" + format(p.riftHalfWidthFraction())
                + ",\"riftShoulderOffsetFraction\":" + format(p.riftShoulderOffsetFraction())
                + ",\"riftShoulderHalfWidthFraction\":" + format(p.riftShoulderHalfWidthFraction())
                + ",\"ridgeHalfWidthFraction\":" + format(p.ridgeHalfWidthFraction())
                + ",\"ridgeAxialHalfWidthFraction\":" + format(p.ridgeAxialHalfWidthFraction())
                + ",\"maxRiftValleyE\":" + format(p.maxRiftValleyE())
                + ",\"maxRiftShoulderE\":" + format(p.maxRiftShoulderE())
                + ",\"maxRidgeSwellE\":" + format(p.maxRidgeSwellE())
                + ",\"maxRidgeAxialE\":" + format(p.maxRidgeAxialE()) + "}";
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.12g", value);
    }

    private record Profile(PlatePair pair, double centerX, double centerZ, double[][] values) {
    }

    private record Options(long seed, double originX, double originZ, int size,
                           double blocksPerPixel, double spacing, double jitter,
                           double profileHalfLength, int profileSamples,
                           V2DivergenceResponseField.Parameters parameters, Path output) {
        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5_604.0, originZ = -5_604.0, step = 24.0;
            int size = 1_401, profileSamples = 401;
            double spacing = 3_200.0, jitter = 0.45, profileHalfLength = 0.55 * spacing;
            Path output = Path.of("divergence-response-candidate");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" -> step = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--profile-samples" -> profileSamples = Integer.parseInt(value(args, ++i, "--profile-samples"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("unknown divergence preview option: " + args[i]);
                }
            }
            if (!Double.isFinite(originX) || !Double.isFinite(originZ) || size <= 0 || size > 4096
                    || !(step > 0.0) || !Double.isFinite(step) || profileSamples < 3 || profileSamples > 4097
                    || output.isAbsolute() || output.normalize().startsWith("..") || output.toString().isBlank()) {
                throw new IllegalArgumentException("invalid divergence preview options");
            }
            return new Options(seed, originX, originZ, size, step, spacing, jitter, profileHalfLength,
                    profileSamples, V2DivergenceResponseField.DEFAULT_PARAMETERS, output.normalize());
        }

        private static String value(String[] args, int index, String option) {
            if (index >= args.length) throw new IllegalArgumentException("missing value for " + option);
            return args[index];
        }

    }
}
