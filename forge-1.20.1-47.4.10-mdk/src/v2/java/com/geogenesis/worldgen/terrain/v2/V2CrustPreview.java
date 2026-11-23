package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Headless preview of plate-independent crust-property candidates; no height is generated. */
public final class V2CrustPreview {
    private static final int MAX_SIZE = 2048;
    private static final int BANNER_HEIGHT = 64;
    private static final int PROFILE_WIDTH = 1200;
    private static final int PROFILE_HEIGHT = 810;
    private static final int PROFILE_LEFT = 170;
    private static final int PROFILE_RIGHT = 48;
    private static final int PROFILE_TOP = 108;
    private static final int PROFILE_TRACK_HEIGHT = 142;
    private static final int PROFILE_TRACK_GAP = 14;

    private V2CrustPreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2CrustField field = new V2CrustField();
        render(options, field);
    }

    static void render(Options options, V2CrustField field) throws IOException {
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ,
                options.size, options.blocksPerPixel);
        PlateEdgeSet edgeSet = V2PlateTopology.edges(options.plateField, options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ(), options.edgeMargin);
        List<PlateJunction> junctions = V2PlateTopology.junctions(options.plateField, options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        for (V2CrustField.Channel channel : V2CrustField.Channel.values()) {
            renderChannel(options, field, frame, edgeSet, junctions, channel);
        }
        Profile profile = createProfile(options, field, edgeSet, frame);
        renderProfile(options, profile);
        writeProfile(options, profile);
        System.out.printf(Locale.ROOT,
                "V2CrustPreview PASS seed=%d samples=%d edges=%d junctions=%d profileLength=%.0f blocks output=%s%n",
                options.seed, frame.pixelCount(), edgeSet.edges().size(), junctions.size(),
                profile.lengthBlocks(), options.output);
    }

    private static void renderChannel(Options options, V2CrustField field, V2PreviewFrame frame,
                                      PlateEdgeSet edgeSet, List<PlateJunction> junctions,
                                      V2CrustField.Channel channel) throws IOException {
        String layer = layer(channel);
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                V2CrustField.Sample sample = field.sample(options.seed, frame.centerX(px), frame.centerZ(py));
                double value = sample.channel(channel);
                if (!Double.isFinite(value)) throw new IllegalStateException("non-finite crust sample at pixel " + px + "," + py);
                min = Math.min(min, value);
                max = Math.max(max, value);
                image.setRGB(px, py, color(value, channel));
            }
        }
        overlayTopology(image, frame, edgeSet, junctions);
        drawBanner(image, options, frame, channel);
        String metadata = V2PreviewMetadata.json(options.seed, frame, options.output,
                "crust-property-candidate-not-terrain", layer,
                "  \"channel\": \"" + channel.name().toLowerCase(Locale.ROOT) + "\"",
                String.format(Locale.ROOT, "  \"colorScale\": {\"fixed\": true, \"min\": %.6f, \"max\": %.6f}",
                        channelMin(channel), channelMax(channel)),
                String.format(Locale.ROOT, "  \"sampleMin\": %.17g", min),
                String.format(Locale.ROOT, "  \"sampleMax\": %.17g", max),
                "  \"semantics\": \"continuous crust property; not a land-sea classification and not height\"",
                String.format(Locale.ROOT, "  \"parameters\": %s", parametersJson(field.parameters())),
                String.format(Locale.ROOT, "  \"plateEdges\": %d", edgeSet.edges().size()),
                String.format(Locale.ROOT, "  \"openPlatePairs\": %d", edgeSet.openPairs()));
        Path png = V2PreviewOutput.resolvePng(options.output.resolve(layer + ".png"));
        V2PreviewOutput.write(png, image, metadata);
    }

    private static void overlayTopology(BufferedImage image, V2PreviewFrame frame,
                                        PlateEdgeSet edgeSet, List<PlateJunction> junctions) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            V2PreviewDraw.drawEdges(graphics, frame, edgeSet, new Color(20, 22, 24, 175), 1.1f);
        } finally {
            graphics.dispose();
        }
        V2PreviewDraw.drawJunctions(image, frame, junctions);
    }

    private static int color(double value, V2CrustField.Channel channel) {
        double min = channelMin(channel);
        double max = channelMax(channel);
        double t = clamp01((value - min) / (max - min));
        int low;
        int high;
        int middle;
        switch (channel) {
            case CONTINENTAL -> {
                low = 0x204C72;
                middle = 0x70B7C6;
                high = 0xC5D780;
            }
            case MATURITY -> {
                low = 0x236B8E;
                middle = 0x67B58A;
                high = 0xE7C95E;
            }
            case THICKNESS -> {
                low = 0x2B6C8A;
                middle = 0x74B6A1;
                high = 0xD6CF75;
            }
            case DENSITY -> {
                low = 0xD8E5A2;
                middle = 0xE49B57;
                high = 0xA44443;
            }
            default -> throw new IllegalStateException("Unhandled crust channel: " + channel);
        }
        if (t <= 0.5) return V2PlatePalette.blend(low, middle, t * 2.0);
        return V2PlatePalette.blend(middle, high, (t - 0.5) * 2.0);
    }

    private static double channelMin(V2CrustField.Channel channel) {
        return switch (channel) {
            case CONTINENTAL, MATURITY -> 0.0;
            case THICKNESS -> V2CrustField.MIN_THICKNESS;
            case DENSITY -> V2CrustField.MIN_DENSITY;
        };
    }

    private static double channelMax(V2CrustField.Channel channel) {
        return switch (channel) {
            case CONTINENTAL, MATURITY -> 1.0;
            case THICKNESS -> V2CrustField.MAX_THICKNESS;
            case DENSITY -> V2CrustField.MAX_DENSITY;
        };
    }

    private static String layer(V2CrustField.Channel channel) {
        return switch (channel) {
            case CONTINENTAL -> "crust-continental";
            case MATURITY -> "crust-maturity-proxy";
            case THICKNESS -> "crust-thickness-index";
            case DENSITY -> "crust-density-index";
        };
    }

    private static void drawBanner(BufferedImage image, Options options, V2PreviewFrame frame,
                                   V2CrustField.Channel channel) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(0, 0, 0, 205));
            graphics.fillRect(0, 0, image.getWidth(), BANNER_HEIGHT);
            int scaleWidth = Math.min(170, Math.max(80, image.getWidth() / 8));
            int textWidth = Math.max(80, image.getWidth() - scaleWidth - 36);
            graphics.setColor(Color.WHITE);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            drawFittedString(graphics, title(channel), 10, 18, textWidth, 14, 10);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            drawFittedString(graphics, String.format(Locale.ROOT,
                    "seed=%d origin=(%.0f, %.0f) step=%.1f blocks/px wavelength=(%.0f, %.0f, %.0f)",
                    options.seed, frame.originX(), frame.originZ(), frame.blocksPerPixel(),
                    fieldScale(channel, 0), fieldScale(channel, 1), fieldScale(channel, 2)), 10, 38, textWidth, 11, 8);
            drawFittedString(graphics, "continuous crust property only; exact plate edges are references; no land/sea mask or height",
                    10, 56, image.getWidth() - 20, 11, 8);
            drawGradientLegend(graphics, image.getWidth() - scaleWidth - 14, 14, scaleWidth, channel);
        } finally {
            graphics.dispose();
        }
    }

    private static double fieldScale(V2CrustField.Channel channel, int index) {
        V2CrustField.Parameters p = V2CrustField.DEFAULT_PARAMETERS;
        return switch (channel) {
            case CONTINENTAL -> new double[]{p.continentLongWaveBlocks(), p.continentRegionalWaveBlocks(), p.continentLocalWaveBlocks()}[index];
            case MATURITY, THICKNESS, DENSITY -> new double[]{p.maturityLongWaveBlocks(), p.maturityRegionalWaveBlocks(), p.maturityLocalWaveBlocks()}[index];
        };
    }

    private static void drawFittedString(Graphics2D graphics, String text, int x, int baseline,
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
        if (!fitted.equals(text)) fitted = fitted.substring(0, Math.max(0, fitted.length() - 1)) + "…";
        graphics.drawString(fitted, x, baseline);
    }

    private static String title(V2CrustField.Channel channel) {
        return switch (channel) {
            case CONTINENTAL -> "CONTINENTAL CRUST FRACTION CANDIDATE - NO HEIGHT";
            case MATURITY -> "CRUSTAL MATURITY PROXY - NOT GEOLOGICAL AGE - NO HEIGHT";
            case THICKNESS -> "CRUST THICKNESS INDEX - NO HEIGHT";
            case DENSITY -> "CRUST DENSITY INDEX - NO HEIGHT";
        };
    }

    private static void drawGradientLegend(Graphics2D graphics, int x, int y, int width,
                                           V2CrustField.Channel channel) {
        for (int px = 0; px < width; px++) {
            double t = px / (double) Math.max(1, width - 1);
            graphics.setColor(new Color(color(channelMin(channel) + t * (channelMax(channel) - channelMin(channel)), channel)));
            graphics.drawLine(x + px, y, x + px, y + 10);
        }
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 9));
        graphics.setColor(Color.WHITE);
        graphics.drawString(String.format(Locale.ROOT, "%.2f", channelMin(channel)), x, y + 22);
        graphics.drawString(String.format(Locale.ROOT, "%.2f", channelMax(channel)), x + width - 28, y + 22);
    }

    private static Profile createProfile(Options options, V2CrustField field,
                                         PlateEdgeSet edgeSet, V2PreviewFrame frame) {
        ProfileChoice choice = selectProfileEdge(options, field, edgeSet, frame);
        if (choice == null) throw new IllegalStateException("no suitable plate edge intersects the requested crust preview window");
        PlateEdge selected = choice.edge();
        double halfLength = options.profileHalfLength;
        int count = options.profileSamples;
        V2CrustField.Sample[] samples = new V2CrustField.Sample[count];
        double[] distances = new double[count];
        double[] xs = new double[count];
        double[] zs = new double[count];
        for (int i = 0; i < count; i++) {
            double distance = -halfLength + 2.0 * halfLength * i / (count - 1.0);
            double x = selected.midpointX() + selected.normalX() * distance;
            double z = selected.midpointZ() + selected.normalZ() * distance;
            distances[i] = distance;
            xs[i] = x;
            zs[i] = z;
            samples[i] = field.sample(options.seed, x, z);
        }
        return new Profile(selected.pair(), selected.midpointX(), selected.midpointZ(),
                selected.normalX(), selected.normalZ(), choice.contrast(), distances, xs, zs, samples);
    }

    private static ProfileChoice selectProfileEdge(Options options, V2CrustField field,
                                                   PlateEdgeSet edges, V2PreviewFrame frame) {
        ProfileChoice best = null;
        for (PlateEdge edge : edges.edges()) {
            if (edge.lengthBlocks() < options.profileMinimumEdgeLength) continue;
            if (options.profileCenterX != null
                    && squared(edge.midpointX() - options.profileCenterX, edge.midpointZ() - options.profileCenterZ)
                    >= options.profileSearchBlocks * options.profileSearchBlocks) continue;
            if (!profileFitsFrame(frame, edge, options.profileHalfLength)) continue;
            double contrast = profileContrast(options, field, edge);
            double distance = squared(edge.midpointX() - options.profileTargetX, edge.midpointZ() - options.profileTargetZ);
            double score = contrast - 0.08 * Math.min(1.0, distance / (options.profileSearchBlocks * options.profileSearchBlocks));
            if (best == null || score > best.score()) best = new ProfileChoice(edge, contrast, score);
        }
        return best;
    }

    private static boolean profileFitsFrame(V2PreviewFrame frame, PlateEdge edge, double halfLength) {
        double xExtent = Math.abs(edge.normalX()) * halfLength;
        double zExtent = Math.abs(edge.normalZ()) * halfLength;
        return edge.midpointX() - xExtent >= frame.minX() && edge.midpointX() + xExtent <= frame.maxX()
                && edge.midpointZ() - zExtent >= frame.minZ() && edge.midpointZ() + zExtent <= frame.maxZ();
    }

    private static double profileContrast(Options options, V2CrustField field, PlateEdge edge) {
        double halfLength = options.profileHalfLength;
        double[] spans = new double[V2CrustField.Channel.values().length];
        double[] mins = new double[spans.length];
        double[] maxs = new double[spans.length];
        java.util.Arrays.fill(mins, Double.POSITIVE_INFINITY);
        java.util.Arrays.fill(maxs, Double.NEGATIVE_INFINITY);
        int probes = 17;
        for (int i = 0; i < probes; i++) {
            double distance = -halfLength + 2.0 * halfLength * i / (probes - 1.0);
            V2CrustField.Sample sample = field.sample(options.seed,
                    edge.midpointX() + edge.normalX() * distance,
                    edge.midpointZ() + edge.normalZ() * distance);
            for (V2CrustField.Channel channel : V2CrustField.Channel.values()) {
                int index = channel.ordinal();
                double normalized = (sample.channel(channel) - channelMin(channel))
                        / (channelMax(channel) - channelMin(channel));
                mins[index] = Math.min(mins[index], normalized);
                maxs[index] = Math.max(maxs[index], normalized);
            }
        }
        for (int i = 0; i < spans.length; i++) spans[i] = maxs[i] - mins[i];
        return spans[0] + 0.35 * spans[1] + 0.35 * spans[2] + 0.35 * spans[3];
    }

    private static double squared(double x, double z) {
        return x * x + z * z;
    }

    private static void renderProfile(Options options, Profile profile) throws IOException {
        BufferedImage image = new BufferedImage(PROFILE_WIDTH, PROFILE_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(0xF1F3F4));
            graphics.fillRect(0, 0, PROFILE_WIDTH, PROFILE_HEIGHT);
            drawProfileHeader(graphics, options, profile);
            drawProfileAxes(graphics, profile);
            drawProfileChannel(graphics, profile, V2CrustField.Channel.CONTINENTAL, new Color(0x287A98), 0);
            drawProfileChannel(graphics, profile, V2CrustField.Channel.MATURITY, new Color(0xC17B16), 1);
            drawProfileChannel(graphics, profile, V2CrustField.Channel.THICKNESS, new Color(0x28785F), 2);
            drawProfileChannel(graphics, profile, V2CrustField.Channel.DENSITY, new Color(0xA34343), 3);
            drawProfileBoundary(graphics, profile);
        } finally {
            graphics.dispose();
        }
        Path png = V2PreviewOutput.resolvePng(options.output.resolve("crust-boundary-profile.png"));
        V2PreviewOutput.write(png, image, V2PreviewMetadata.json(options.seed,
                new V2PreviewFrame(options.originX, options.originZ, options.size, options.blocksPerPixel),
                options.output, "crust-property-boundary-profile-not-terrain", "crust-boundary-profile",
                "  \"channelScalesFixed\": true",
                "  \"profilePair\": [" + profile.pair.low().cellX() + ", " + profile.pair.low().cellZ()
                        + ", " + profile.pair.high().cellX() + ", " + profile.pair.high().cellZ() + "]",
                String.format(Locale.ROOT, "  \"profileCenter\": [%.9f, %.9f]", profile.centerX, profile.centerZ),
                String.format(Locale.ROOT, "  \"profileNormal\": [%.9f, %.9f]", profile.normalX, profile.normalZ),
                String.format(Locale.ROOT, "  \"profileHalfLengthBlocks\": %.6f", options.profileHalfLength),
                String.format(Locale.ROOT, "  \"profileContrastScore\": %.6f", profile.contrast),
                "  \"note\": \"channels occupy separate tracks with fixed ranges; no height or land/sea classification\""));
    }

    private static void drawProfileAxes(Graphics2D graphics, Profile profile) {
        String[] titles = {"Continental fraction candidate", "Maturity proxy (not geological age)",
                "Thickness index", "Density index"};
        V2CrustField.Channel[] channels = V2CrustField.Channel.values();
        int plotWidth = PROFILE_WIDTH - PROFILE_LEFT - PROFILE_RIGHT;
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        for (int row = 0; row < channels.length; row++) {
            int top = trackTop(row);
            int bottom = top + PROFILE_TRACK_HEIGHT;
            graphics.setColor(Color.WHITE);
            graphics.fillRect(PROFILE_LEFT, top, plotWidth, PROFILE_TRACK_HEIGHT);
            graphics.setColor(new Color(0xC6CDD1));
            graphics.setStroke(new BasicStroke(1.0f));
            graphics.drawRect(PROFILE_LEFT, top, plotWidth, PROFILE_TRACK_HEIGHT);
            graphics.setColor(new Color(0x252A2E));
            graphics.drawString(titles[row], 12, top + 16);
            drawRangeLabel(graphics, channels[row], top);
            for (int tick = 1; tick < 4; tick++) {
                int y = top + tick * PROFILE_TRACK_HEIGHT / 4;
                graphics.setColor(new Color(0xE4E8EA));
                graphics.drawLine(PROFILE_LEFT, y, PROFILE_LEFT + plotWidth, y);
            }
            graphics.setColor(new Color(0x252A2E));
            graphics.drawLine(PROFILE_LEFT, bottom, PROFILE_LEFT + plotWidth, bottom);
        }
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        graphics.setColor(new Color(0x252A2E));
        for (int tick = 0; tick <= 4; tick++) {
            double distance = profile.distances[0] + profile.lengthBlocks() * tick / 4.0;
            int x = profileX(distance, profile);
            graphics.setColor(new Color(0xAEB7BC));
            graphics.drawLine(x, PROFILE_TOP, x, trackTop(3) + PROFILE_TRACK_HEIGHT);
            graphics.setColor(new Color(0x252A2E));
            String label = String.format(Locale.ROOT, "%+.0f", distance);
            graphics.drawString(label, x - 16, trackTop(3) + PROFILE_TRACK_HEIGHT + 18);
        }
        graphics.drawString("Distance along exact boundary normal (blocks)", PROFILE_LEFT + plotWidth / 2 - 110,
                PROFILE_HEIGHT - 18);
    }

    private static void drawRangeLabel(Graphics2D graphics, V2CrustField.Channel channel, int top) {
        graphics.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
        graphics.setColor(new Color(0x59636A));
        graphics.drawString(String.format(Locale.ROOT, "fixed range %.3f to %.3f",
                channelMin(channel), channelMax(channel)), 12, top + 34);
    }

    private static void drawProfileChannel(Graphics2D graphics, Profile profile,
                                           V2CrustField.Channel channel, Color color, int row) {
        double min = channelMin(channel);
        double max = channelMax(channel);
        int top = trackTop(row);
        graphics.setColor(color);
        graphics.setStroke(new BasicStroke(2.3f));
        int priorX = Integer.MIN_VALUE;
        int priorY = Integer.MIN_VALUE;
        for (int i = 0; i < profile.samples.length; i++) {
            double value = profile.samples[i].channel(channel);
            int x = profileX(profile.distances[i], profile);
            int y = top + (int) Math.round((1.0 - clamp01((value - min) / (max - min))) * PROFILE_TRACK_HEIGHT);
            if (priorX != Integer.MIN_VALUE) graphics.drawLine(priorX, priorY, x, y);
            priorX = x;
            priorY = y;
        }
    }

    private static void drawProfileBoundary(Graphics2D graphics, Profile profile) {
        int x = profileX(0.0, profile);
        graphics.setColor(new Color(0x202629));
        graphics.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 10f,
                new float[]{5f, 4f}, 0f));
        graphics.drawLine(x, PROFILE_TOP, x, trackTop(3) + PROFILE_TRACK_HEIGHT);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        String label = "plate boundary";
        int labelWidth = graphics.getFontMetrics().stringWidth(label);
        int labelX = x + 6 + labelWidth < PROFILE_WIDTH - PROFILE_RIGHT ? x + 6 : x - labelWidth - 6;
        graphics.setColor(new Color(0x202629));
        graphics.drawString(label, labelX, PROFILE_TOP + 12);
    }

    private static void drawProfileHeader(Graphics2D graphics, Options options, Profile profile) {
        graphics.setColor(new Color(0x171B1F));
        graphics.fillRect(0, 0, PROFILE_WIDTH, 72);
        graphics.setColor(Color.WHITE);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        graphics.drawString("CRUST PROPERTIES ACROSS EXACT VORONOI BOUNDARY - NOT HEIGHT", 12, 22);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        graphics.drawString(String.format(Locale.ROOT,
                "seed=%d pair=(%d,%d)-(%d,%d) center=(%.0f,%.0f) normal=(%.3f,%.3f) contrast=%.3f samples=%d",
                options.seed, profile.pair.low().cellX(), profile.pair.low().cellZ(),
                profile.pair.high().cellX(), profile.pair.high().cellZ(), profile.centerX, profile.centerZ,
                profile.normalX, profile.normalZ, profile.contrast, profile.samples.length), 12, 44);
    }

    private static int trackTop(int row) {
        return PROFILE_TOP + row * (PROFILE_TRACK_HEIGHT + PROFILE_TRACK_GAP);
    }

    private static int profileX(double distance, Profile profile) {
        double t = (distance - profile.distances[0])
                / (profile.distances[profile.distances.length - 1] - profile.distances[0]);
        return PROFILE_LEFT + (int) Math.round(t * (PROFILE_WIDTH - PROFILE_LEFT - PROFILE_RIGHT));
    }

    private static void writeProfile(Options options, Profile profile) throws IOException {
        StringBuilder text = new StringBuilder("distanceBlocks\txBlocks\tzBlocks\tcontinental01\t"
                + "maturityProxy01\tthicknessIndex\tdensityIndex\n");
        for (int i = 0; i < profile.samples.length; i++) {
            V2CrustField.Sample sample = profile.samples[i];
            text.append(String.format(Locale.ROOT, "%.6f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f%n",
                    profile.distances[i], profile.xs[i], profile.zs[i], sample.continental01(),
                    sample.age01(), sample.thickness(), sample.density()));
        }
        V2PreviewOutput.writeText(options.output.resolve("crust-boundary-profile.tsv"), text.toString());
    }

    private static String parametersJson(V2CrustField.Parameters p) {
        return String.format(Locale.ROOT,
                "{\"continentLongWaveBlocks\":%.3f,\"continentRegionalWaveBlocks\":%.3f,"
                        + "\"continentLocalWaveBlocks\":%.3f,\"continentalLow\":%.6f,\"continentalHigh\":%.6f,"
                        + "\"maturityLongWaveBlocks\":%.3f,\"maturityRegionalWaveBlocks\":%.3f,\"maturityLocalWaveBlocks\":%.3f}",
                p.continentLongWaveBlocks(), p.continentRegionalWaveBlocks(), p.continentLocalWaveBlocks(),
                p.continentalLow(), p.continentalHigh(), p.maturityLongWaveBlocks(),
                p.maturityRegionalWaveBlocks(), p.maturityLocalWaveBlocks());
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private record ProfileChoice(PlateEdge edge, double contrast, double score) {
    }

    private record Profile(PlatePair pair, double centerX, double centerZ,
                           double normalX, double normalZ, double contrast, double[] distances,
                           double[] xs, double[] zs, V2CrustField.Sample[] samples) {
        double lengthBlocks() {
            return distances[distances.length - 1] - distances[0];
        }
    }

    private record Options(long seed, double originX, double originZ, int size, double blocksPerPixel,
                           double profileTargetX, double profileTargetZ, Double profileCenterX,
                           Double profileCenterZ, double profileSearchBlocks, double profileHalfLength,
                           double profileMinimumEdgeLength, int profileSamples, double edgeMargin,
                           Path output, V2PlateField plateField) {
        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5604.0;
            double originZ = -5604.0;
            int size = 1401;
            double blocksPerPixel = 8.0;
            double profileTargetX = 0.0;
            double profileTargetZ = 0.0;
            Double profileCenterX = null;
            Double profileCenterZ = null;
            double profileSearchBlocks = 12_000.0;
            double profileHalfLength = 1_600.0;
            double profileMinimumEdgeLength = 1_200.0;
            int profileSamples = 401;
            double spacing = 3_200.0;
            double jitter = 0.45;
            V2PlateField.Layout layout = V2PlateField.Layout.JITTERED;
            Path output = Path.of("crust-jittered");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" -> blocksPerPixel = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--profile-target-x" -> profileTargetX = Double.parseDouble(value(args, ++i, "--profile-target-x"));
                    case "--profile-target-z" -> profileTargetZ = Double.parseDouble(value(args, ++i, "--profile-target-z"));
                    case "--profile-center-x" -> profileCenterX = Double.parseDouble(value(args, ++i, "--profile-center-x"));
                    case "--profile-center-z" -> profileCenterZ = Double.parseDouble(value(args, ++i, "--profile-center-z"));
                    case "--profile-search-blocks" -> profileSearchBlocks = Double.parseDouble(value(args, ++i, "--profile-search-blocks"));
                    case "--profile-half-length" -> profileHalfLength = Double.parseDouble(value(args, ++i, "--profile-half-length"));
                    case "--profile-min-edge-length" -> profileMinimumEdgeLength = Double.parseDouble(value(args, ++i, "--profile-min-edge-length"));
                    case "--profile-samples" -> profileSamples = Integer.parseInt(value(args, ++i, "--profile-samples"));
                    case "--spacing-blocks" -> spacing = Double.parseDouble(value(args, ++i, "--spacing-blocks"));
                    case "--jitter-fraction" -> jitter = Double.parseDouble(value(args, ++i, "--jitter-fraction"));
                    case "--layout" -> layout = parseLayout(value(args, ++i, "--layout"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            validate(size, originX, originZ, blocksPerPixel, spacing, jitter, profileTargetX, profileTargetZ,
                    profileCenterX, profileCenterZ, profileSearchBlocks, profileHalfLength,
                    profileMinimumEdgeLength, profileSamples, output);
            V2PlateField.Parameters plateParameters = layout == V2PlateField.Layout.REGULAR
                    ? V2PlateField.Parameters.regular(spacing)
                    : V2PlateField.Parameters.jittered(spacing, jitter);
            return new Options(seed, originX, originZ, size, blocksPerPixel, profileTargetX, profileTargetZ,
                    profileCenterX, profileCenterZ, profileSearchBlocks, profileHalfLength,
                    profileMinimumEdgeLength, profileSamples, 4.0 * spacing, output.normalize(),
                    new V2PlateField(plateParameters, V2PlateField.MotionModel.RIGID_ROTATION,
                            V2PlateField.DEFAULT_ANGULAR_FRACTION));
        }

        private static void validate(int size, double originX, double originZ, double blocksPerPixel,
                                     double spacing, double jitter, double targetX, double targetZ,
                                     Double centerX, Double centerZ, double search, double halfLength,
                                     double minimumEdge, int profileSamples, Path output) {
            if (size < 32 || size > MAX_SIZE) throw new IllegalArgumentException("--size must be in [32, " + MAX_SIZE + "]");
            if (!Double.isFinite(originX) || !Double.isFinite(originZ)) throw new IllegalArgumentException("origins must be finite");
            if (!(blocksPerPixel > 0.0) || !Double.isFinite(blocksPerPixel)) throw new IllegalArgumentException("blocks-per-pixel must be finite and positive");
            if (!(spacing > 0.0) || !Double.isFinite(spacing)) throw new IllegalArgumentException("spacing-blocks must be finite and positive");
            if (jitter < 0.0 || jitter >= 0.5 || !Double.isFinite(jitter)) throw new IllegalArgumentException("jitter-fraction must be in [0,0.5)");
            if (!Double.isFinite(targetX) || !Double.isFinite(targetZ)
                    || centerX != null && !Double.isFinite(centerX)
                    || centerZ != null && !Double.isFinite(centerZ)) throw new IllegalArgumentException("profile coordinates must be finite");
            if ((centerX == null) != (centerZ == null)) throw new IllegalArgumentException("profile-center-x and -z must be supplied together");
            if (!(search > 0.0) || !Double.isFinite(search) || !(halfLength > 0.0) || !Double.isFinite(halfLength)
                    || !(minimumEdge > 0.0) || !Double.isFinite(minimumEdge)) throw new IllegalArgumentException("profile distances must be finite and positive");
            if (profileSamples < 3 || profileSamples > 20_001) throw new IllegalArgumentException("profile-samples must be in [3,20001]");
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
