package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** Headless preview of a pure-Java base-elevation candidate; never maps to Minecraft Y. */
public final class V2BaseHeightPreview {
    private static final int MAX_SIZE = 2048;
    private static final int BANNER_HEIGHT = 64;
    private static final int PROFILE_WIDTH = 1200;
    private static final int PROFILE_HEIGHT = 810;
    private static final int PROFILE_LEFT = 170;
    private static final int PROFILE_RIGHT = 48;
    private static final int PROFILE_TOP = 108;
    private static final int TRACK_HEIGHT = 142;
    private static final int TRACK_GAP = 14;
    private static final double BUOYANCY_MIN = 0.0;
    private static final double BUOYANCY_MAX = 0.20;
    private static final double E_MIN = -0.28;
    private static final double E_MAX = 0.38;

    private V2BaseHeightPreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        render(options, new V2BaseHeightField());
    }

    static void render(Options options, V2BaseHeightField field) throws IOException {
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ,
                options.size, options.blocksPerPixel);
        int count = frame.pixelCount();
        V2BaseHeightField.Sample[] samples = new V2BaseHeightField.Sample[count];
        double[] baseE = new double[count];
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                V2BaseHeightField.Sample sample = field.sample(options.seed, frame.centerX(px), frame.centerZ(py));
                requireFinite(sample, px, py);
                samples[index] = sample;
                baseE[index] = sample.baseE();
            }
        }
        List<V2ZeroContour.Segment> contour = V2ZeroContour.extract(frame, baseE);
        V2PlateField plates = createPlateField(options);
        PlateEdgeSet edgeSet = V2PlateTopology.edges(plates, options.seed, frame.minX(), frame.minZ(),
                frame.maxX(), frame.maxZ(), 4.0 * options.spacing);
        renderChannels(options, field, frame, samples, contour, edgeSet);
        Profile profile = selectProfile(options, field, frame, contour);
        boolean hasContour = !contour.isEmpty();
        renderProfile(options, frame, profile, hasContour);
        writeProfile(options, profile, hasContour);
        System.out.printf(Locale.ROOT,
                "V2BaseHeightPreview PASS seed=%d samples=%d zeroSegments=%d profile=%s output=%s%n",
                options.seed, count, contour.size(), profileStatus(profile, hasContour), options.output);
    }

    private static void renderChannels(Options options, V2BaseHeightField field, V2PreviewFrame frame,
                                      V2BaseHeightField.Sample[] samples,
                                      List<V2ZeroContour.Segment> contour,
                                      PlateEdgeSet edgeSet) throws IOException {
        for (V2BaseHeightField.Channel channel : V2BaseHeightField.Channel.values()) {
            BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (int y = 0; y < frame.size(); y++) {
                for (int x = 0; x < frame.size(); x++) {
                    V2BaseHeightField.Sample sample = samples[y * frame.size() + x];
                    double value = sample.channel(channel);
                    min = Math.min(min, value);
                    max = Math.max(max, value);
                    image.setRGB(x, y, color(value, channel));
                }
            }
            if (channel == V2BaseHeightField.Channel.BASE_E) {
                drawPlateReference(image, frame, edgeSet);
                drawZeroContour(image, frame, contour);
            }
            drawBanner(image, options, field, frame, channel);
            String layer = layer(channel);
            String metadata = V2PreviewMetadata.json(options.seed, frame, options.output,
                    "base-elevation-candidate-not-minecraft-terrain", layer,
                    "  \"channel\": \"" + channel.name().toLowerCase(Locale.ROOT) + "\"",
                    String.format(Locale.ROOT, "  \"colorScale\": {\"fixed\": true, \"min\": %.6f, \"max\": %.6f}",
                            channelMin(channel), channelMax(channel)),
                    String.format(Locale.ROOT, "  \"sampleMin\": %.17g", min),
                    String.format(Locale.ROOT, "  \"sampleMax\": %.17g", max),
                    "  \"seaLevelE\": 0.0",
                    "  \"landSeaMask\": false",
                    "  \"minecraftYMapping\": false",
                    "  \"plateReferenceLayout\": \"" + options.layout().name() + "\"",
                    String.format(Locale.ROOT, "  \"plateReferenceSpacingBlocks\": %.3f", options.spacing()),
                    String.format(Locale.ROOT, "  \"plateReferenceJitterFraction\": %.6f", options.jitter()),
                    channel == V2BaseHeightField.Channel.BASE_E
                            ? "  \"zeroContour\": \"final baseE only; pixel-grid bilinear interpolation\""
                            : "  \"zeroContour\": \"not-rendered for this component\"",
                    channel == V2BaseHeightField.Channel.BASE_E
                            ? "  \"plateBoundaries\": \"faint visual reference only; not an elevation input\""
                            : "  \"plateBoundaries\": \"not-rendered\"",
                    parametersJson(field));
            Path png = V2PreviewOutput.resolvePng(options.output.resolve(layer + ".png"));
            V2PreviewOutput.write(png, image, metadata);
        }
    }

    private static void drawPlateReference(BufferedImage image, V2PreviewFrame frame, PlateEdgeSet edgeSet) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            V2PreviewDraw.drawEdges(graphics, frame, edgeSet, new Color(14, 24, 28, 45), 0.8f);
        } finally {
            graphics.dispose();
        }
    }

    private static void drawZeroContour(BufferedImage image, V2PreviewFrame frame,
                                       List<V2ZeroContour.Segment> contour) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(255, 255, 255, 210));
            graphics.setStroke(new BasicStroke(3.2f));
            for (V2ZeroContour.Segment segment : contour) {
                graphics.drawLine(frame.pixelX(segment.x1()), frame.pixelZ(segment.z1()),
                        frame.pixelX(segment.x2()), frame.pixelZ(segment.z2()));
            }
            graphics.setColor(new Color(22, 28, 30, 230));
            graphics.setStroke(new BasicStroke(1.4f));
            for (V2ZeroContour.Segment segment : contour) {
                graphics.drawLine(frame.pixelX(segment.x1()), frame.pixelZ(segment.z1()),
                        frame.pixelX(segment.x2()), frame.pixelZ(segment.z2()));
            }
        } finally {
            graphics.dispose();
        }
    }

    private static void drawBanner(BufferedImage image, Options options, V2BaseHeightField field,
                                   V2PreviewFrame frame, V2BaseHeightField.Channel channel) {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(12, 17, 21, 220));
            graphics.fillRect(0, 0, image.getWidth(), BANNER_HEIGHT);
            graphics.setColor(Color.WHITE);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            drawFit(graphics, title(channel), 10, 17, Math.max(90, image.getWidth() - 160), 13, 8);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            drawFit(graphics, String.format(Locale.ROOT,
                    "seed=%d origin=(%.0f,%.0f) step=%.1f blocks/px; fixed scale %.3f..%.3f",
                    options.seed, frame.originX(), frame.originZ(), frame.blocksPerPixel(),
                    channelMin(channel), channelMax(channel)), 10, 35, Math.max(90, image.getWidth() - 20), 10, 8);
            drawFit(graphics, channel == V2BaseHeightField.Channel.BASE_E
                            ? "abstract e only; white/dark line = final baseE zero contour; no Minecraft Y or land mask"
                            : "continuous candidate component; no Minecraft Y mapping or land-sea classification",
                    10, 53, Math.max(90, image.getWidth() - 20), 10, 8);
            drawLegend(graphics, image.getWidth() - 138, 10, 124, channel);
        } finally {
            graphics.dispose();
        }
    }

    private static void drawLegend(Graphics2D graphics, int x, int y, int width,
                                   V2BaseHeightField.Channel channel) {
        for (int px = 0; px < width; px++) {
            double t = px / (double) (width - 1);
            graphics.setColor(new Color(color(channelMin(channel) + (channelMax(channel) - channelMin(channel)) * t, channel)));
            graphics.drawLine(x + px, y, x + px, y + 8);
        }
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 8));
        graphics.setColor(Color.WHITE);
        graphics.drawString(String.format(Locale.ROOT, "%.2f", channelMin(channel)), x, y + 18);
        String max = String.format(Locale.ROOT, "%.2f", channelMax(channel));
        graphics.drawString(max, x + width - graphics.getFontMetrics().stringWidth(max), y + 18);
    }

    private static int color(double value, V2BaseHeightField.Channel channel) {
        double min = channelMin(channel);
        double max = channelMax(channel);
        double t = Math.max(0.0, Math.min(1.0, (value - min) / (max - min)));
        int low;
        int middle;
        int high;
        if (channel == V2BaseHeightField.Channel.BUOYANCY) {
            low = 0x315F6F; middle = 0x77B5A6; high = 0xD5CF83;
        } else if (channel == V2BaseHeightField.Channel.BACKGROUND_E) {
            low = 0x3E6781; middle = 0xE5E4D8; high = 0x8FB67A;
        } else {
            low = 0x316A83; middle = 0xE5E2D4; high = 0xB56E4A;
        }
        if (t <= 0.5) return V2PlatePalette.blend(low, middle, t * 2.0);
        return V2PlatePalette.blend(middle, high, (t - 0.5) * 2.0);
    }

    private static double channelMin(V2BaseHeightField.Channel channel) {
        return channel == V2BaseHeightField.Channel.BUOYANCY ? BUOYANCY_MIN
                : channel == V2BaseHeightField.Channel.BACKGROUND_E ? -0.10 : E_MIN;
    }

    private static double channelMax(V2BaseHeightField.Channel channel) {
        return channel == V2BaseHeightField.Channel.BUOYANCY ? BUOYANCY_MAX
                : channel == V2BaseHeightField.Channel.BACKGROUND_E ? 0.10 : E_MAX;
    }

    private static String title(V2BaseHeightField.Channel channel) {
        return switch (channel) {
            case BUOYANCY -> "CRUSTAL BUOYANCY INDEX - CANDIDATE";
            case CRUST_E -> "CRUST-DERIVED ABSTRACT ELEVATION - CANDIDATE";
            case BACKGROUND_E -> "INDEPENDENT BACKGROUND RELIEF - CANDIDATE";
            case BASE_E -> "UNIFIED BASE ELEVATION - ABSTRACT e, NOT MINECRAFT Y";
        };
    }

    private static String layer(V2BaseHeightField.Channel channel) {
        return switch (channel) {
            case BUOYANCY -> "base-buoyancy";
            case CRUST_E -> "base-crust-e";
            case BACKGROUND_E -> "base-background-e";
            case BASE_E -> "base-e";
        };
    }

    private static Profile selectProfile(Options options, V2BaseHeightField field, V2PreviewFrame frame,
                                         List<V2ZeroContour.Segment> contour) {
        Profile best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (V2ZeroContour.Segment segment : contour) {
            double nx = segment.normalX();
            double nz = segment.normalZ();
            if (nx == 0.0 && nz == 0.0) continue;
            double centerX = segment.midpointX();
            double centerZ = segment.midpointZ();
            double availableHalf = availableProfileHalf(frame, centerX, centerZ, nx, nz,
                    options.profileHalfLength);
            if (availableHalf < Math.min(frame.blocksPerPixel() * 2.0, options.profileHalfLength * 0.25)) continue;
            Root root = findNearestRoot(options, field, centerX, centerZ, nx, nz, availableHalf);
            if (root == null) continue;
            double rootHalf = availableProfileHalf(frame, root.x(), root.z(), nx, nz, availableHalf);
            if (rootHalf < Math.min(frame.blocksPerPixel() * 2.0, options.profileHalfLength * 0.25)) continue;
            Profile profile = sampleProfile(options, field, segment, root, rootHalf);
            double rangeScore = profile.baseRange() / (E_MAX - E_MIN);
            double distance = Math.sqrt(squared(root.x() - options.profileTargetX,
                    root.z() - options.profileTargetZ));
            if (distance > options.profileSearchBlocks) continue;
            double locationPenalty = Math.min(1.0, distance / options.profileSearchBlocks);
            double lengthBonus = availableHalf / options.profileHalfLength;
            double score = rangeScore - 0.04 * locationPenalty + 0.10 * lengthBonus;
            if (score > bestScore) {
                best = profile;
                bestScore = score;
            }
        }
        return best;
    }

    private static Root findNearestRoot(Options options, V2BaseHeightField field,
                                        double centerX, double centerZ, double nx, double nz, double half) {
        int probes = 64;
        double priorDistance = -half;
        double priorValue = field.sample(options.seed, centerX + nx * priorDistance,
                centerZ + nz * priorDistance).baseE();
        Root best = null;
        for (int i = 1; i <= probes; i++) {
            double distance = -half + 2.0 * half * i / probes;
            double value = field.sample(options.seed, centerX + nx * distance,
                    centerZ + nz * distance).baseE();
            if ((priorValue < 0.0) != (value < 0.0) || value == 0.0) {
                double rootDistance = bisectRoot(options, field, centerX, centerZ, nx, nz,
                        priorDistance, distance, priorValue < 0.0);
                Root root = new Root(centerX + nx * rootDistance, centerZ + nz * rootDistance);
                if (best == null || Math.hypot(root.x() - centerX, root.z() - centerZ)
                        < Math.hypot(best.x() - centerX, best.z() - centerZ)) best = root;
            }
            priorDistance = distance;
            priorValue = value;
        }
        return best;
    }

    private static double bisectRoot(Options options, V2BaseHeightField field,
                                     double cx, double cz, double nx, double nz,
                                     double low, double high, boolean lowNegative) {
        for (int i = 0; i < 40; i++) {
            double mid = (low + high) * 0.5;
            double value = field.sample(options.seed, cx + nx * mid, cz + nz * mid).baseE();
            if ((value < 0.0) == lowNegative) low = mid;
            else high = mid;
        }
        return (low + high) * 0.5;
    }

    private static Profile sampleProfile(Options options, V2BaseHeightField field,
                                         V2ZeroContour.Segment segment, Root root, double half) {
        int count = options.profileSamples;
        double[] distances = new double[count];
        V2BaseHeightField.Sample[] samples = new V2BaseHeightField.Sample[count];
        double baseMin = Double.POSITIVE_INFINITY;
        double baseMax = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            double distance = -half + 2.0 * half * i / (count - 1.0);
            V2BaseHeightField.Sample sample = field.sample(options.seed,
                    root.x() + segment.normalX() * distance,
                    root.z() + segment.normalZ() * distance);
            distances[i] = distance;
            samples[i] = sample;
            baseMin = Math.min(baseMin, sample.baseE());
            baseMax = Math.max(baseMax, sample.baseE());
        }
        return new Profile(root.x(), root.z(), segment.normalX(), segment.normalZ(), half,
                distances, samples, baseMin, baseMax);
    }

    private static double availableProfileHalf(V2PreviewFrame frame, double x, double z,
                                               double nx, double nz, double requestedHalf) {
        double available = requestedHalf;
        if (nx > 0.0) available = Math.min(available, (frame.maxX() - x) / nx);
        else if (nx < 0.0) available = Math.min(available, (frame.minX() - x) / nx);
        if (nz > 0.0) available = Math.min(available, (frame.maxZ() - z) / nz);
        else if (nz < 0.0) available = Math.min(available, (frame.minZ() - z) / nz);
        if (nx > 0.0) available = Math.min(available, (x - frame.minX()) / nx);
        else if (nx < 0.0) available = Math.min(available, (frame.maxX() - x) / -nx);
        if (nz > 0.0) available = Math.min(available, (z - frame.minZ()) / nz);
        else if (nz < 0.0) available = Math.min(available, (frame.maxZ() - z) / -nz);
        return Math.max(0.0, available);
    }

    private static void renderProfile(Options options, V2PreviewFrame frame, Profile profile,
                                      boolean hasContour) throws IOException {
        BufferedImage image = new BufferedImage(PROFILE_WIDTH, PROFILE_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(0xF1F3F4));
            graphics.fillRect(0, 0, PROFILE_WIDTH, PROFILE_HEIGHT);
            drawProfileHeader(graphics, options, profile);
            if (profile == null) {
                graphics.setColor(new Color(0x263238));
                graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
                graphics.drawString(hasContour ? "Zero contour exists, but no complete interior profile fits"
                        : "No e=0 crossing inside this sampled window", 120, 250);
                graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
                graphics.drawString(hasContour
                                ? "Contour reaches the window edge or turns too sharply; see base-e.png."
                                : "No coast profile is fabricated. See base-e.png for the sampled region.",
                        120, 282);
            } else {
                drawProfileTracks(graphics, profile);
            }
        } finally {
            graphics.dispose();
        }
        Path png = V2PreviewOutput.resolvePng(options.output.resolve("base-e-profile.png"));
        String metadata = V2PreviewMetadata.json(options.seed, frame, options.output,
                profileKind(profile, hasContour), "base-e-profile",
                "  \"zeroContourFound\": " + hasContour,
                "  \"completeProfileFound\": " + (profile != null),
                profile == null ? "  \"profileHalfLengthBlocks\": null"
                        : String.format(Locale.ROOT, "  \"profileHalfLengthBlocks\": %.6f", profile.halfLength()),
                profile == null ? "  \"profileOrigin\": null"
                        : String.format(Locale.ROOT, "  \"profileOrigin\": [%.9f, %.9f]", profile.rootX(), profile.rootZ()),
                profile == null ? "  \"profileNormal\": null"
                        : String.format(Locale.ROOT, "  \"profileNormal\": [%.9f, %.9f]", profile.normalX(), profile.normalZ()),
                "  \"seaLevelE\": 0.0", "  \"minecraftYMapping\": false");
        V2PreviewOutput.write(png, image, metadata);
    }

    private static void drawProfileTracks(Graphics2D graphics, Profile profile) {
        String[] titles = {"Buoyancy index", "Crust elevation contribution (e)",
                "Background relief (e)", "Unified base elevation (e)"};
        V2BaseHeightField.Channel[] channels = V2BaseHeightField.Channel.values();
        int plotWidth = PROFILE_WIDTH - PROFILE_LEFT - PROFILE_RIGHT;
        for (int row = 0; row < channels.length; row++) {
            int top = trackTop(row);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(PROFILE_LEFT, top, plotWidth, TRACK_HEIGHT);
            graphics.setColor(new Color(0xBFC8CC));
            graphics.drawRect(PROFILE_LEFT, top, plotWidth, TRACK_HEIGHT);
            graphics.setColor(new Color(0x252A2E));
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
            graphics.drawString(titles[row], 12, top + 16);
            graphics.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 9));
            graphics.drawString(String.format(Locale.ROOT, "%.2f..%.2f", channelMin(channels[row]), channelMax(channels[row])),
                    12, top + 31);
            drawProfileCurve(graphics, profile, channels[row], row);
        }
        int zeroX = profileX(0.0, profile);
        graphics.setColor(new Color(26, 31, 33, 210));
        graphics.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 10f,
                new float[]{5f, 4f}, 0f));
        graphics.drawLine(zeroX, PROFILE_TOP, zeroX, trackTop(3) + TRACK_HEIGHT);
        int zeroY = trackTop(3) + (int) Math.round((1.0 - (0.0 - E_MIN) / (E_MAX - E_MIN)) * TRACK_HEIGHT);
        graphics.drawLine(PROFILE_LEFT, zeroY, PROFILE_LEFT + plotWidth, zeroY);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        graphics.setColor(new Color(0x252A2E));
        for (int tick = 0; tick <= 4; tick++) {
            double distance = profile.distances()[0] + profile.lengthBlocks() * tick / 4.0;
            int x = profileX(distance, profile);
            String label = String.format(Locale.ROOT, "%+.0f", distance);
            graphics.drawString(label, x - 16, trackTop(3) + TRACK_HEIGHT + 18);
        }
        graphics.drawString("Distance along local zero-contour normal (blocks)", PROFILE_LEFT + plotWidth / 2 - 125,
                PROFILE_HEIGHT - 18);
    }

    private static void drawProfileCurve(Graphics2D graphics, Profile profile,
                                         V2BaseHeightField.Channel channel, int row) {
        graphics.setColor(switch (channel) {
            case BUOYANCY -> new Color(0x277F70);
            case CRUST_E -> new Color(0xB45D3D);
            case BACKGROUND_E -> new Color(0x477C9A);
            case BASE_E -> new Color(0x263238);
        });
        graphics.setStroke(new BasicStroke(channel == V2BaseHeightField.Channel.BASE_E ? 2.8f : 2.0f));
        int priorX = Integer.MIN_VALUE;
        int priorY = Integer.MIN_VALUE;
        for (int i = 0; i < profile.samples().length; i++) {
            double value = profile.samples()[i].channel(channel);
            int x = profileX(profile.distances()[i], profile);
            int y = trackTop(row) + (int) Math.round((1.0 - normalize(value, channel)) * TRACK_HEIGHT);
            if (priorX != Integer.MIN_VALUE) graphics.drawLine(priorX, priorY, x, y);
            priorX = x;
            priorY = y;
        }
    }

    private static void drawProfileHeader(Graphics2D graphics, Options options, Profile profile) {
        graphics.setColor(new Color(0x171B1F));
        graphics.fillRect(0, 0, PROFILE_WIDTH, 72);
        graphics.setColor(Color.WHITE);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        graphics.drawString("BASE ELEVATION PROFILE - ABSTRACT e, NOT MINECRAFT Y", 12, 22);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        String info = profile == null
                ? String.format(Locale.ROOT, "seed=%d; %s", options.seed,
                        "profile not available; see status below")
                : String.format(Locale.ROOT, "seed=%d root=(%.0f,%.0f) normal=(%.3f,%.3f) half=%.0f blocks samples=%d",
                        options.seed, profile.rootX(), profile.rootZ(), profile.normalX(), profile.normalZ(),
                        profile.halfLength(), profile.samples().length);
        graphics.drawString(info, 12, 45);
    }

    private static void writeProfile(Options options, Profile profile, boolean hasContour) throws IOException {
        String status = profileStatus(profile, hasContour);
        StringBuilder text = new StringBuilder("# status=" + status + "\n"
                + "distanceBlocks\txBlocks\tzBlocks\tbuoyancyIndex\tcrustE\tbackgroundE\tbaseE\n");
        if (profile != null) {
            for (int i = 0; i < profile.samples().length; i++) {
                V2BaseHeightField.Sample sample = profile.samples()[i];
                double distance = profile.distances()[i];
                text.append(String.format(Locale.ROOT, "%.6f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f%n",
                        distance, profile.rootX() + profile.normalX() * distance,
                        profile.rootZ() + profile.normalZ() * distance, sample.buoyancyIndex(),
                        sample.crustE(), sample.backgroundE(), sample.baseE()));
            }
        }
        V2PreviewOutput.writeText(options.output.resolve("base-e-profile.tsv"), text.toString());
    }

    private static V2PlateField createPlateField(Options options) {
        V2PlateField.Parameters parameters = options.layout() == V2PlateField.Layout.REGULAR
                ? V2PlateField.Parameters.regular(options.spacing())
                : V2PlateField.Parameters.jittered(options.spacing(), options.jitter());
        return new V2PlateField(parameters, V2PlateField.MotionModel.RIGID_ROTATION,
                V2PlateField.DEFAULT_ANGULAR_FRACTION);
    }

    private static String parametersJson(V2BaseHeightField field) {
        V2BaseHeightField.Parameters p = field.parameters();
        V2BackgroundReliefField.Parameters b = field.backgroundField().parameters();
        return String.format(Locale.ROOT,
                "\"parameters\": {\"mantleDensityIndex\":%.6f,\"buoyancyReference\":%.6f,"
                        + "\"ePerBuoyancy\":%.6f,\"backgroundAmplitudeE\":%.6f,"
                        + "\"backgroundWavelengthsBlocks\":[%.3f,%.3f,%.3f,%.3f]}",
                p.mantleDensityIndex(), p.buoyancyReference(), p.ePerBuoyancy(), b.amplitudeE(),
                b.longWaveBlocks(), b.regionalWaveBlocks(), b.localWaveBlocks(), b.detailWaveBlocks());
    }

    private static void requireFinite(V2BaseHeightField.Sample sample, int x, int z) {
        double[] values = {sample.continental01(), sample.maturityProxy01(), sample.thicknessIndex(),
                sample.densityIndex(), sample.buoyancyIndex(), sample.crustE(), sample.backgroundE(), sample.baseE()};
        for (double value : values) {
            if (!Double.isFinite(value)) throw new IllegalStateException("non-finite base-height sample at " + x + "," + z);
        }
    }

    private static double normalize(double value, V2BaseHeightField.Channel channel) {
        return clamp01((value - channelMin(channel)) / (channelMax(channel) - channelMin(channel)));
    }

    private static void drawFit(Graphics2D graphics, String text, int x, int baseline,
                                int maxWidth, int initialSize, int minSize) {
        int size = initialSize;
        while (size > minSize) {
            graphics.setFont(graphics.getFont().deriveFont((float) size));
            if (graphics.getFontMetrics().stringWidth(text) <= maxWidth) break;
            size--;
        }
        graphics.setFont(graphics.getFont().deriveFont((float) size));
        String fitted = text;
        while (graphics.getFontMetrics().stringWidth(fitted) > maxWidth && fitted.length() > 3) {
            fitted = fitted.substring(0, fitted.length() - 1);
        }
        if (!fitted.equals(text)) fitted = fitted.substring(0, fitted.length() - 1) + "…";
        graphics.drawString(fitted, x, baseline);
    }

    private static int trackTop(int row) {
        return PROFILE_TOP + row * (TRACK_HEIGHT + TRACK_GAP);
    }

    private static int profileX(double distance, Profile profile) {
        double t = (distance - profile.distances()[0]) / profile.lengthBlocks();
        return PROFILE_LEFT + (int) Math.round(t * (PROFILE_WIDTH - PROFILE_LEFT - PROFILE_RIGHT));
    }

    private static String profileStatus(Profile profile, boolean hasContour) {
        if (profile != null) return "profile-found";
        return hasContour ? "zero-contour-without-interior-profile" : "no-zero-contour";
    }

    private static String profileKind(Profile profile, boolean hasContour) {
        return switch (profileStatus(profile, hasContour)) {
            case "profile-found" -> "base-elevation-profile-candidate-not-minecraft-terrain";
            case "zero-contour-without-interior-profile" -> "base-elevation-contour-no-interior-profile-not-minecraft-terrain";
            default -> "base-elevation-profile-no-zero-crossing-not-minecraft-terrain";
        };
    }

    private static double squared(double x, double z) {
        return x * x + z * z;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private record Root(double x, double z) {
    }

    private record Profile(double rootX, double rootZ, double normalX, double normalZ, double halfLength,
                           double[] distances, V2BaseHeightField.Sample[] samples,
                           double baseMin, double baseMax) {
        double lengthBlocks() {
            return distances[distances.length - 1] - distances[0];
        }

        double baseRange() {
            return baseMax - baseMin;
        }
    }

    private record Options(long seed, double originX, double originZ, int size, double blocksPerPixel,
                           double profileTargetX, double profileTargetZ, double profileSearchBlocks,
                           double profileHalfLength, int profileSamples, double spacing, double jitter,
                           V2PlateField.Layout layout, Path output) {
        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5_604.0;
            double originZ = -5_604.0;
            int size = 1_401;
            double blocksPerPixel = 8.0;
            double targetX = 0.0;
            double targetZ = 0.0;
            double search = 12_000.0;
            double halfLength = 1_600.0;
            int profileSamples = 401;
            double spacing = 3_200.0;
            double jitter = 0.45;
            V2PlateField.Layout layout = V2PlateField.Layout.JITTERED;
            Path output = Path.of("base-height-candidate");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" -> blocksPerPixel = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--profile-target-x" -> targetX = Double.parseDouble(value(args, ++i, "--profile-target-x"));
                    case "--profile-target-z" -> targetZ = Double.parseDouble(value(args, ++i, "--profile-target-z"));
                    case "--profile-search-blocks" -> search = Double.parseDouble(value(args, ++i, "--profile-search-blocks"));
                    case "--profile-half-length" -> halfLength = Double.parseDouble(value(args, ++i, "--profile-half-length"));
                    case "--profile-samples" -> profileSamples = Integer.parseInt(value(args, ++i, "--profile-samples"));
                    case "--spacing-blocks" -> spacing = Double.parseDouble(value(args, ++i, "--spacing-blocks"));
                    case "--jitter-fraction" -> jitter = Double.parseDouble(value(args, ++i, "--jitter-fraction"));
                    case "--layout" -> layout = parseLayout(value(args, ++i, "--layout"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            validate(seed, originX, originZ, size, blocksPerPixel, targetX, targetZ, search,
                    halfLength, profileSamples, spacing, jitter, output);
            return new Options(seed, originX, originZ, size, blocksPerPixel, targetX, targetZ,
                    search, halfLength, profileSamples, spacing, jitter, layout, output.normalize());
        }

        private static void validate(long seed, double originX, double originZ, int size, double step,
                                     double targetX, double targetZ, double search, double half,
                                     int samples, double spacing, double jitter, Path output) {
            if (size < 32 || size > MAX_SIZE) throw new IllegalArgumentException("--size must be in [32," + MAX_SIZE + "]");
            if (!Double.isFinite(originX) || !Double.isFinite(originZ) || !Double.isFinite(targetX) || !Double.isFinite(targetZ)) {
                throw new IllegalArgumentException("coordinates must be finite");
            }
            if (!(step > 0.0) || !Double.isFinite(step)) throw new IllegalArgumentException("blocks-per-pixel must be finite and positive");
            if (!(search > 0.0) || !Double.isFinite(search) || !(half > 0.0) || !Double.isFinite(half)) {
                throw new IllegalArgumentException("profile distances must be finite and positive");
            }
            if (samples < 3 || samples > 20_001) throw new IllegalArgumentException("profile-samples must be in [3,20001]");
            if (!(spacing > 0.0) || !Double.isFinite(spacing) || jitter < 0.0 || jitter >= 0.5 || !Double.isFinite(jitter)) {
                throw new IllegalArgumentException("invalid plate reference parameters");
            }
            if (output.isAbsolute() || output.normalize().startsWith("..") || output.toString().isBlank()) {
                throw new IllegalArgumentException("output must be a relative directory inside build/v2-preview");
            }
        }

        private static String value(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException("Missing value for " + flag);
            return args[index];
        }

        private static V2PlateField.Layout parseLayout(String value) {
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "regular" -> V2PlateField.Layout.REGULAR;
                case "jittered" -> V2PlateField.Layout.JITTERED;
                default -> throw new IllegalArgumentException("--layout must be regular or jittered");
            };
        }
    }
}
