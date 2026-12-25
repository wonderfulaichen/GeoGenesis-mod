package com.geogenesis.worldgen.terrain.v2;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders boundary-relative motion diagnostics: normal closing rate, signed shear and a
 * continuous convergence/divergence/transform mix. These layers are display-only and never
 * create height.
 *
 * <p>The primary maps colour each exact Voronoi edge segment by the relative motion evaluated
 * at that segment, so one boundary can fade from convergence through transform to divergence
 * along strike. At a triple junction the three shared edges keep their own colours; no
 * nearest-pair switch and no averaged straight-line approximation is drawn. The smooth
 * per-point field in {@link BoundaryKinematics} is still built and checked for the later
 * terrain stage, but the diagnostic image deliberately shows edge identity.</p>
 */
final class V2BoundaryPreview {
    private static final int BANNER_HEIGHT = 68;
    private static final int TILE_SIZE = 420;
    private static final int TILE_GAP = 8;
    private static final int SHEET_COLUMNS = 3;
    private static final int SHEET_HEADER = 74;
    private static final int NEUTRAL = 0x9AA0A6;
    private static final int CONVERGENCE = 0xE04B3A;
    private static final int DIVERGENCE = 0x3A6FE0;
    private static final int SHEAR_POSITIVE = 0xF0A24E;
    private static final int SHEAR_NEGATIVE = 0x2FB3AC;
    private static final int TRANSFORM_YELLOW = 0xE8C84A;
    private static final double OWNER_TINT = 0.40;

    private enum Mode {
        NORMAL,
        SHEAR,
        MIX
    }

    private V2BoundaryPreview() {
    }

    static void render(long seed, V2PlateField field, V2PreviewFrame frame, PlateEdgeSet edgeSet,
                       Path output, double reachFraction, int junctionTiles) throws IOException {
        double reach = field.parameters().spacingBlocks() * reachFraction;
        BoundaryKinematics.Prepared prepared = BoundaryKinematics.prepare(field, seed, edgeSet, reach);
        DisplayScales scales = displayScales(prepared, frame);
        double normalScale = scales.normal();
        double shearScale = scales.shear();
        List<PlateJunction> junctions = V2PlateTopology.junctions(field, seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        BufferedImage base = ownerBase(frame, field, seed);
        BufferedImage normal = copyOf(base);
        BufferedImage shear = copyOf(base);
        BufferedImage mix = copyOf(base);
        drawComponentMap(normal, frame, prepared, Mode.NORMAL, normalScale, shearScale);
        drawComponentMap(shear, frame, prepared, Mode.SHEAR, normalScale, shearScale);
        drawComponentMap(mix, frame, prepared, Mode.MIX, normalScale, shearScale);
        drawJunctions(normal, frame, junctions);
        drawJunctions(shear, frame, junctions);
        drawJunctions(mix, frame, junctions);
        drawBanner(normal, frame, "BOUNDARY NORMAL RATE - NO HEIGHT",
                bannerDetail(seed, field, frame, edgeSet, reach, normalScale, "rate"),
                "each edge segment is coloured by v_rel·n at that segment; red=convergence (+), blue=divergence (-)",
                DIVERGENCE, NEUTRAL, CONVERGENCE);
        drawBanner(shear, frame, "BOUNDARY SIGNED SHEAR - NO HEIGHT",
                bannerDetail(seed, field, frame, edgeSet, reach, shearScale, "shear"),
                "each edge segment is coloured by v_rel·t, t=perp(n); orange=positive, teal=negative",
                SHEAR_NEGATIVE, NEUTRAL, SHEAR_POSITIVE);
        drawBanner(mix, frame, "CONTINUOUS CONVERGENCE / DIVERGENCE / TRANSFORM MIX - NO HEIGHT",
                bannerDetail(seed, field, frame, edgeSet, reach, normalScale, "mix"),
                "red=convergent, blue=divergent, yellow=transform; per-edge weights are continuous; TSV letters are diagnostic only",
                DIVERGENCE, TRANSFORM_YELLOW, CONVERGENCE);
        writePng(output, "boundary-normal", normal, field, frame, seed, edgeSet, reach,
                String.format(Locale.ROOT, "  \"displayRateScale\": %.6f", normalScale), Mode.NORMAL);
        writePng(output, "boundary-shear", shear, field, frame, seed, edgeSet, reach,
                String.format(Locale.ROOT, "  \"displayShearScale\": %.6f", shearScale), Mode.SHEAR);
        writePng(output, "boundary-mix", mix, field, frame, seed, edgeSet, reach,
                "  \"typeMap\": \"per-edge continuous weighted mix; discrete letters only in TSV\"", Mode.MIX);
        writeEdgeTables(output, prepared);
        writeJunctionTable(output, field, seed, junctions, prepared);
        if (junctionTiles > 0) {
            renderJunctionSheet(seed, field, frame, junctions, prepared, output, junctionTiles, normalScale, shearScale);
        }
    }

    /** Percentile display scale computed only for the drawn window; never used by production fields. */
    private record DisplayScales(double normal, double shear) {
    }

    private static DisplayScales displayScales(BoundaryKinematics.Prepared prepared, V2PreviewFrame frame) {
        java.util.ArrayList<Double> rates = new java.util.ArrayList<>();
        java.util.ArrayList<Double> shears = new java.util.ArrayList<>();
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            for (int step = 0; step <= 8; step++) {
                BoundaryKinematics.Components components = edge.componentsAt(step / 8.0);
                rates.add(Math.abs(components.normalRate()));
                shears.add(Math.abs(components.signedShear()));
            }
        }
        double fallback = 1.0e-3;
        return new DisplayScales(percentile(rates, 0.90, fallback), percentile(shears, 0.90, fallback));
    }

    private static double percentile(java.util.List<Double> values, double fraction, double fallback) {
        if (values.isEmpty()) return fallback;
        java.util.List<Double> sorted = new java.util.ArrayList<>(values);
        sorted.sort(Double::compareTo);
        int index = (int) Math.round(fraction * (sorted.size() - 1));
        return Math.max(fallback, sorted.get(Math.max(0, Math.min(sorted.size() - 1, index))));
    }


    private static BufferedImage ownerBase(V2PreviewFrame frame, V2PlateField field, long seed) {
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                PlateCandidate.Key owner = field.sample(seed, frame.centerX(px), frame.centerZ(py)).key();
                image.setRGB(px, py, V2PlatePalette.dim(V2PlatePalette.color(owner), OWNER_TINT));
            }
        }
        return image;
    }

    private static BufferedImage copyOf(BufferedImage source) {
        BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = copy.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return copy;
    }

    private static void drawComponentMap(BufferedImage image, V2PreviewFrame frame,
                                         BoundaryKinematics.Prepared prepared, Mode mode,
                                         double normalScale, double shearScale) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            drawAllEdges(graphics, frame, prepared, new Color(10, 11, 13, 230), 5.0f);
            for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
                drawColoredEdge(graphics, frame, edge, mode, normalScale, shearScale);
            }
        } finally {
            graphics.dispose();
        }
    }

    private static void drawAllEdges(Graphics2D graphics, V2PreviewFrame frame,
                                     BoundaryKinematics.Prepared prepared, Color color, float width) {
        graphics.setColor(color);
        graphics.setStroke(new BasicStroke(width));
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!V2PreviewDraw.edgeIntersects(frame, geometry)) continue;
            graphics.draw(new Line2D.Double(frame.pixelXExact(geometry.x1()), frame.pixelZExact(geometry.z1()),
                    frame.pixelXExact(geometry.x2()), frame.pixelZExact(geometry.z2())));
        }
    }

    private static void drawColoredEdge(Graphics2D graphics, V2PreviewFrame frame,
                                        BoundaryKinematics.KinematicEdge edge, Mode mode,
                                        double normalScale, double shearScale) {
        PlateEdge geometry = edge.geometry();
        if (!V2PreviewDraw.edgeIntersects(frame, geometry)) return;
        double pixelLength = Math.hypot(frame.pixelXExact(geometry.x2()) - frame.pixelXExact(geometry.x1()),
                frame.pixelZExact(geometry.z2()) - frame.pixelZExact(geometry.z1()));
        int segments = Math.max(1, Math.min(24, (int) Math.ceil(pixelLength / 6.0)));
        graphics.setStroke(new BasicStroke(3.2f));
        for (int segment = 0; segment < segments; segment++) {
            double from = segment / (double) segments;
            double to = (segment + 1) / (double) segments;
            BoundaryKinematics.Components components = edge.componentsAt((from + to) * 0.5);
            graphics.setColor(new Color(colorOf(components, mode, normalScale, shearScale)));
            graphics.draw(new Line2D.Double(
                    frame.pixelXExact(geometry.x1() + (geometry.x2() - geometry.x1()) * from),
                    frame.pixelZExact(geometry.z1() + (geometry.z2() - geometry.z1()) * from),
                    frame.pixelXExact(geometry.x1() + (geometry.x2() - geometry.x1()) * to),
                    frame.pixelZExact(geometry.z1() + (geometry.z2() - geometry.z1()) * to)));
        }
    }

    private static int colorOf(BoundaryKinematics.Components components, Mode mode,
                               double normalScale, double shearScale) {
        return switch (mode) {
            case NORMAL -> {
                double t = clamp(components.normalRate() / normalScale, -1.0, 1.0);
                double magnitude = Math.abs(t);
                yield magnitude < 0.02 ? NEUTRAL
                        : V2PlatePalette.blend(NEUTRAL, t > 0 ? CONVERGENCE : DIVERGENCE, 0.20 + 0.80 * magnitude);
            }
            case SHEAR -> {
                double t = clamp(components.signedShear() / shearScale, -1.0, 1.0);
                double magnitude = Math.abs(t);
                yield magnitude < 0.02 ? NEUTRAL
                        : V2PlatePalette.blend(NEUTRAL, t > 0 ? SHEAR_POSITIVE : SHEAR_NEGATIVE, 0.20 + 0.80 * magnitude);
            }
            case MIX -> mixColor(components, normalScale, shearScale);
        };
    }

    private static int mixColor(BoundaryKinematics.Components components, double normalScale, double shearScale) {
        double epsilon = 0.02 * normalScale;
        double convergence = smoothPositive(components.normalRate(), epsilon);
        double divergence = smoothPositive(-components.normalRate(), epsilon);
        double transform = components.shear();
        double total = convergence + divergence + transform;
        if (!(total > 0.0)) return NEUTRAL;
        double red = channel(CONVERGENCE >>> 16) * convergence + channel(DIVERGENCE >>> 16) * divergence
                + channel(TRANSFORM_YELLOW >>> 16) * transform;
        double green = channel(CONVERGENCE >>> 8) * convergence + channel(DIVERGENCE >>> 8) * divergence
                + channel(TRANSFORM_YELLOW >>> 8) * transform;
        double blue = channel(CONVERGENCE) * convergence + channel(DIVERGENCE) * divergence
                + channel(TRANSFORM_YELLOW) * transform;
        double gain = 0.35 + 0.65 * Math.min(1.0, total / Math.max(normalScale, shearScale));
        return rgb(red * gain / total, green * gain / total, blue * gain / total);
    }

    private static void drawJunctions(BufferedImage image, V2PreviewFrame frame, List<PlateJunction> junctions) {
        V2PreviewDraw.drawJunctions(image, frame, junctions);
    }

    private static void writePng(Path output, String layer, BufferedImage image, V2PlateField field,
                                 V2PreviewFrame frame, long seed, PlateEdgeSet edgeSet, double reach,
                                 String extra, Mode mode) throws IOException {
        Path path = V2PreviewOutput.resolvePng(output.resolve(layer + ".png"));
        String metadata = V2PreviewMetadata.json(seed, field, frame, output, "plate-boundary-kinematics-not-terrain",
                layer, extra,
                String.format(Locale.ROOT, "  \"reachBlocksForSmoothField\": %.6f", reach),
                String.format(Locale.ROOT, "  \"edges\": %d", edgeSet.edges().size()),
                String.format(Locale.ROOT, "  \"openPairs\": %d", edgeSet.openPairs()),
                String.format(Locale.ROOT, "  \"ambiguousPairs\": %d", edgeSet.ambiguousPairs()),
                "  \"drawing\": \"per-edge coloured polyline segments; each edge keeps its own identity\"",
                "  \"segmentsPerEdge\": \"ceil(pixel length / 6), capped at 24\"",
                "  \"mode\": \"" + mode.name() + "\"");
        V2PreviewOutput.write(path, image, metadata);
    }

    private static String bannerDetail(long seed, V2PlateField field, V2PreviewFrame frame,
                                       PlateEdgeSet edgeSet, double reach, double scale, String scaleLabel) {
        return String.format(Locale.ROOT,
                "layout=%s motion=%s angular=%.2f seed=%d | spacing=%.0f blocks = %.1f px | field reach=%.0f | "
                        + "edges=%d open=%d %s scale=%.3f (window P90)",
                field.parameters().layout(), field.motionModel(), field.angularFraction(), seed,
                field.parameters().spacingBlocks(), field.parameters().spacingBlocks() / frame.blocksPerPixel(),
                reach, edgeSet.edges().size(), edgeSet.openPairs(), scaleLabel, scale);
    }

    private static void drawBanner(BufferedImage image, V2PreviewFrame frame, String title, String detail,
                                   String legend, int leftColor, int middleColor, int rightColor) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(0, 0, 0, 210));
            graphics.fillRect(0, 0, image.getWidth(), BANNER_HEIGHT);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            graphics.setColor(Color.WHITE);
            graphics.drawString(title, 10, 18);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            graphics.drawString(detail, 10, 38);
            graphics.drawString(legend, 10, 57);
            int width = Math.min(220, Math.max(80, image.getWidth() / 6));
            int x = image.getWidth() - width - 14;
            drawGradient(graphics, x, 18, width, 12, leftColor, middleColor, rightColor);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 9));
            graphics.setColor(Color.WHITE);
            graphics.drawString("-", x - 8, 28);
            graphics.drawString("+", x + width + 3, 28);
        } finally {
            graphics.dispose();
        }
    }

    private static void drawGradient(Graphics2D graphics, int x, int y, int width, int height,
                                     int left, int middle, int right) {
        for (int i = 0; i < width; i++) {
            double t = i / (double) Math.max(1, width - 1);
            int color = t < 0.5
                    ? V2PlatePalette.blend(left, middle, t * 2.0)
                    : V2PlatePalette.blend(middle, right, (t - 0.5) * 2.0);
            graphics.setColor(new Color(color));
            graphics.fillRect(x + i, y, 1, height);
        }
    }

    private static void writeEdgeTables(Path output, BoundaryKinematics.Prepared prepared) throws IOException {
        StringBuilder edges = new StringBuilder("lowCellX\tlowCellZ\thighCellX\thighCellZ\tnormalX\tnormalZ\t"
                + "x1\tz1\tx2\tz2\tlength\tmidRate\tmidSignedShear\tmidShear\tmidLetter\n");
        StringBuilder motion = new StringBuilder("lowCellX\tlowCellZ\thighCellX\thighCellZ\t"
                + "fraction\tsampleX\tsampleZ\tnormalRate\tsignedShear\tshear\tletter\n");
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            BoundaryKinematics.Components mid = edge.componentsAt(0.5);
            edges.append(String.format(Locale.ROOT, "%d\t%d\t%d\t%d\t%.9f\t%.9f\t%.6f\t%.6f\t%.6f\t%.6f\t%.3f\t"
                            + "%.6f\t%.6f\t%.6f\t%c%n",
                    geometry.pair().low().cellX(), geometry.pair().low().cellZ(),
                    geometry.pair().high().cellX(), geometry.pair().high().cellZ(),
                    geometry.normalX(), geometry.normalZ(), geometry.x1(), geometry.z1(),
                    geometry.x2(), geometry.z2(), geometry.lengthBlocks(),
                    mid.normalRate(), mid.signedShear(), mid.shear(), mid.letter()));
            for (double fraction : new double[]{0.0, 0.5, 1.0}) {
                BoundaryKinematics.Components components = edge.componentsAt(fraction);
                double x = geometry.x1() + (geometry.x2() - geometry.x1()) * fraction;
                double z = geometry.z1() + (geometry.z2() - geometry.z1()) * fraction;
                motion.append(String.format(Locale.ROOT, "%d\t%d\t%d\t%d\t%.1f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%c%n",
                        geometry.pair().low().cellX(), geometry.pair().low().cellZ(),
                        geometry.pair().high().cellX(), geometry.pair().high().cellZ(),
                        fraction, x, z, components.normalRate(), components.signedShear(),
                        components.shear(), components.letter()));
            }
        }
        V2PreviewOutput.writeText(output.resolve("plate-edges.tsv"), edges.toString());
        V2PreviewOutput.writeText(output.resolve("edge-motion.tsv"), motion.toString());
    }

    private static void writeJunctionTable(Path output, V2PlateField field, long seed,
                                           List<PlateJunction> junctions,
                                           BoundaryKinematics.Prepared prepared) throws IOException {
        Map<PlatePair, BoundaryKinematics.KinematicEdge> edgeIndex = edgeIndex(prepared);
        StringBuilder text = new StringBuilder("junctionX\tjunctionZ\tplateA_cellX\tplateA_cellZ\t"
                + "plateB_cellX\tplateB_cellZ\tnormalRate\tsignedShear\tshear\tletter\tedgeStatus\n");
        for (PlateJunction junction : junctions) {
            PlateCandidate.Key[] keys = sortedKeys(junction);
            for (int left = 0; left < keys.length - 1; left++) {
                for (int right = left + 1; right < keys.length; right++) {
                    PlatePair pair = PlatePair.of(keys[left], keys[right]);
                    BoundaryKinematics.KinematicEdge edge = edgeIndex.get(pair);
                    String status = edge == null ? "open" : "closed";
                    String values = edge == null ? "\t\t\t\t" : componentsAt(edge, junction);
                    text.append(String.format(Locale.ROOT, "%.6f\t%.6f\t%d\t%d\t%d\t%d\t%s%s%n",
                            junction.xBlocks(), junction.zBlocks(),
                            keys[left].cellX(), keys[left].cellZ(),
                            keys[right].cellX(), keys[right].cellZ(), values, status));
                }
            }
        }
        V2PreviewOutput.writeText(output.resolve("junction-motion.tsv"), text.toString());
    }

    private static String componentsAt(BoundaryKinematics.KinematicEdge edge, PlateJunction junction) {
        double vLowX = edge.low().velocityXAt(junction.xBlocks(), junction.zBlocks());
        double vLowZ = edge.low().velocityZAt(junction.xBlocks(), junction.zBlocks());
        double vHighX = edge.high().velocityXAt(junction.xBlocks(), junction.zBlocks());
        double vHighZ = edge.high().velocityZAt(junction.xBlocks(), junction.zBlocks());
        BoundaryKinematics.Components components = BoundaryKinematics.decompose(
                vLowX, vLowZ, vHighX, vHighZ, edge.geometry().normalX(), edge.geometry().normalZ());
        return String.format(Locale.ROOT, "%.6f\t%.6f\t%.6f\t%c\t", components.normalRate(),
                components.signedShear(), components.shear(), components.letter());
    }

    private static void renderJunctionSheet(long seed, V2PlateField field, V2PreviewFrame frame,
                                            List<PlateJunction> junctions, BoundaryKinematics.Prepared prepared,
                                            Path output, int maxTiles, double normalScale,
                                            double shearScale) throws IOException {
        double centerX = (frame.minX() + frame.maxX()) * 0.5;
        double centerZ = (frame.minZ() + frame.maxZ()) * 0.5;
        List<PlateJunction> chosen = junctions.stream()
                .filter(junction -> frame.contains(junction.xBlocks(), junction.zBlocks()))
                .sorted(Comparator.comparingDouble(junction -> squaredDistance(junction, centerX, centerZ)))
                .limit(maxTiles)
                .toList();
        if (chosen.isEmpty()) return;
        int columns = Math.min(SHEET_COLUMNS, chosen.size());
        int rows = (chosen.size() + columns - 1) / columns;
        int sheetWidth = columns * TILE_SIZE + (columns - 1) * TILE_GAP;
        int sheetHeight = SHEET_HEADER + rows * TILE_SIZE + (rows - 1) * TILE_GAP;
        BufferedImage sheet = new BufferedImage(sheetWidth, sheetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = sheet.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(0x14171B));
            graphics.fillRect(0, 0, sheetWidth, sheetHeight);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            graphics.setColor(Color.WHITE);
            graphics.drawString("TRIPLE-JUNCTION CLOSE-UPS - EACH PAIR KEEPS ITS OWN EDGE - NO HEIGHT", 10, 22);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            graphics.drawString(String.format(Locale.ROOT,
                    "tile width=%.0f blocks at %.1f blocks/px | red=convergence blue=divergence yellow=transform | "
                            + "arrows=plate velocity at junction",
                    TILE_SIZE * frame.blocksPerPixel(), frame.blocksPerPixel()), 10, 42);
            graphics.drawString("A/B/C labels use canonical (cellX,cellZ) order; n=normalRate, s=signedShear; "
                    + "only the three junction edges are coloured", 10, 60);
            Map<PlatePair, BoundaryKinematics.KinematicEdge> edgeIndex = edgeIndex(prepared);
            for (int index = 0; index < chosen.size(); index++) {
                int column = index % columns;
                int row = index / columns;
                int x = column * (TILE_SIZE + TILE_GAP);
                int y = SHEET_HEADER + row * (TILE_SIZE + TILE_GAP);
                renderJunctionTile(sheet, x, y, frame, field, seed, chosen.get(index), prepared, edgeIndex,
                        normalScale, shearScale);
            }
        } finally {
            graphics.dispose();
        }
        Path path = V2PreviewOutput.resolvePng(output.resolve("junction-closeups.png"));
        String metadata = V2PreviewMetadata.json(seed, field, frame, output,
                "plate-triple-junction-closeups-not-terrain", "junction-closeups",
                "  \"tileCount\": " + chosen.size(),
                "  \"tileSizePixels\": " + TILE_SIZE,
                "  \"tileBlocks\": " + format(TILE_SIZE * frame.blocksPerPixel()),
                "  \"tileBlocksPerPixel\": " + format(frame.blocksPerPixel()),
                "  \"note\": \"each tile re-samples the exact edges; only the junction's three pairs are coloured\"");
        V2PreviewOutput.write(path, sheet, metadata);
    }

    private static void renderJunctionTile(BufferedImage sheet, int tileX, int tileY, V2PreviewFrame parent,
                                           V2PlateField field, long seed, PlateJunction junction,
                                           BoundaryKinematics.Prepared prepared,
                                           Map<PlatePair, BoundaryKinematics.KinematicEdge> edgeIndex,
                                           double normalScale, double shearScale) {
        V2PreviewFrame tile = new V2PreviewFrame(
                junction.xBlocks() - TILE_SIZE * parent.blocksPerPixel() * 0.5,
                junction.zBlocks() - TILE_SIZE * parent.blocksPerPixel() * 0.5,
                TILE_SIZE, parent.blocksPerPixel());
        for (int py = 0; py < TILE_SIZE; py++) {
            for (int px = 0; px < TILE_SIZE; px++) {
                PlateCandidate.Key owner = field.sample(seed, tile.centerX(px), tile.centerZ(py)).key();
                sheet.setRGB(tileX + px, tileY + py,
                        V2PlatePalette.dim(V2PlatePalette.color(owner), OWNER_TINT));
            }
        }
        Graphics2D graphics = sheet.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.translate(tileX, tileY);
            graphics.setColor(new Color(8, 9, 11));
            graphics.drawRect(0, 0, TILE_SIZE - 1, TILE_SIZE - 1);
            graphics.setColor(new Color(255, 255, 255, 100));
            graphics.setStroke(new BasicStroke(1.0f));
            for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
                PlateEdge geometry = edge.geometry();
                if (!V2PreviewDraw.edgeIntersects(tile, geometry)) continue;
                graphics.draw(new Line2D.Double(tile.pixelXExact(geometry.x1()), tile.pixelZExact(geometry.z1()),
                        tile.pixelXExact(geometry.x2()), tile.pixelZExact(geometry.z2())));
            }
            PlateCandidate.Key[] keys = sortedKeys(junction);
            for (int left = 0; left < keys.length - 1; left++) {
                for (int right = left + 1; right < keys.length; right++) {
                    BoundaryKinematics.KinematicEdge edge = edgeIndex.get(PlatePair.of(keys[left], keys[right]));
                    if (edge != null) drawColoredEdge(graphics, tile, edge, Mode.MIX, normalScale, shearScale);
                }
            }
            int junctionX = tile.pixelX(junction.xBlocks());
            int junctionY = tile.pixelZ(junction.zBlocks());
            graphics.setColor(new Color(255, 213, 61));
            graphics.fillOval(junctionX - 4, junctionY - 4, 9, 9);
            char[] letters = {'A', 'B', 'C'};
            for (int index = 0; index < keys.length; index++) drawSeed(graphics, tile, field, seed, keys[index], letters[index]);
            drawVelocityArrows(graphics, tile, field, seed, junction, keys, letters);
            drawTileCaption(graphics, junction, keys, edgeIndex);
        } finally {
            graphics.dispose();
        }
    }

    private static void drawSeed(Graphics2D graphics, V2PreviewFrame tile, V2PlateField field, long seed,
                                 PlateCandidate.Key key, char letter) {
        PlateCandidate plate = field.plate(seed, key.cellX(), key.cellZ());
        if (!tile.contains(plate.seedX(), plate.seedZ())) return;
        int x = tile.pixelX(plate.seedX());
        int y = tile.pixelZ(plate.seedZ());
        graphics.setColor(new Color(10, 11, 12));
        graphics.fillOval(x - 5, y - 5, 11, 11);
        graphics.setColor(new Color(V2PlatePalette.color(key)));
        graphics.fillOval(x - 4, y - 4, 9, 9);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        graphics.setColor(Color.WHITE);
        graphics.drawString(String.valueOf(letter), x + 7, y - 5);
    }

    private static void drawVelocityArrows(Graphics2D graphics, V2PreviewFrame tile, V2PlateField field,
                                           long seed, PlateJunction junction, PlateCandidate.Key[] keys,
                                           char[] letters) {
        double maxSpeed = field.parameters().maxSpeed();
        for (int index = 0; index < keys.length; index++) {
            PlateCandidate plate = field.plate(seed, keys[index].cellX(), keys[index].cellZ());
            double vx = plate.velocityXAt(junction.xBlocks(), junction.zBlocks());
            double vz = plate.velocityZAt(junction.xBlocks(), junction.zBlocks());
            double speed = Math.hypot(vx, vz);
            if (!(speed > 0.0)) continue;
            int x = tile.pixelX(junction.xBlocks());
            int y = tile.pixelZ(junction.zBlocks());
            V2PreviewDraw.drawArrow(graphics, x, y, vx, vz, maxSpeed, 12.0, 20.0,
                    new Color(V2PlatePalette.color(keys[index])));
            double length = 12.0 + 20.0 * Math.min(1.2, speed / maxSpeed);
            int dx = (int) Math.round(length * vx / speed);
            int dy = (int) Math.round(length * vz / speed);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
            graphics.setColor(Color.WHITE);
            graphics.drawString(String.valueOf(letters[index]), x + dx + 3, y + dy - 3);
        }
    }

    private static void drawTileCaption(Graphics2D graphics, PlateJunction junction, PlateCandidate.Key[] keys,
                                        Map<PlatePair, BoundaryKinematics.KinematicEdge> edgeIndex) {
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        graphics.setColor(new Color(0, 0, 0, 195));
        graphics.fillRect(0, 0, TILE_SIZE, 64);
        graphics.setColor(Color.WHITE);
        graphics.drawString(String.format(Locale.ROOT, "JUNCTION (%.0f, %.0f)", junction.xBlocks(), junction.zBlocks()), 6, 13);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 9));
        graphics.drawString(String.format(Locale.ROOT, "A=(%d,%d)  B=(%d,%d)  C=(%d,%d)",
                keys[0].cellX(), keys[0].cellZ(), keys[1].cellX(), keys[1].cellZ(),
                keys[2].cellX(), keys[2].cellZ()), 6, 25);
        int line = 0;
        for (int left = 0; left < keys.length - 1; left++) {
            for (int right = left + 1; right < keys.length; right++) {
                BoundaryKinematics.KinematicEdge edge = edgeIndex.get(PlatePair.of(keys[left], keys[right]));
                String label = "" + (char) ('A' + left) + (char) ('A' + right);
                String value = edge == null ? "open edge" : rateText(edge, junction);
                graphics.drawString(label + " " + value, 6, 37 + 11 * line++);
            }
        }
    }

    private static String rateText(BoundaryKinematics.KinematicEdge edge, PlateJunction junction) {
        double vLowX = edge.low().velocityXAt(junction.xBlocks(), junction.zBlocks());
        double vLowZ = edge.low().velocityZAt(junction.xBlocks(), junction.zBlocks());
        double vHighX = edge.high().velocityXAt(junction.xBlocks(), junction.zBlocks());
        double vHighZ = edge.high().velocityZAt(junction.xBlocks(), junction.zBlocks());
        BoundaryKinematics.Components components = BoundaryKinematics.decompose(
                vLowX, vLowZ, vHighX, vHighZ, edge.geometry().normalX(), edge.geometry().normalZ());
        return String.format(Locale.ROOT, "n=%+.3f s=%+.3f %c",
                components.normalRate(), components.signedShear(), components.letter());
    }

    private static Map<PlatePair, BoundaryKinematics.KinematicEdge> edgeIndex(BoundaryKinematics.Prepared prepared) {
        Map<PlatePair, BoundaryKinematics.KinematicEdge> index = new HashMap<>();
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            index.put(edge.geometry().pair(), edge);
        }
        return index;
    }

    private static PlateCandidate.Key[] sortedKeys(PlateJunction junction) {
        PlateCandidate.Key[] keys = {junction.plateA(), junction.plateB(), junction.plateC()};
        Arrays.sort(keys, Comparator.comparingLong(PlateCandidate.Key::cellX)
                .thenComparingLong(PlateCandidate.Key::cellZ));
        return keys;
    }

    private static double squaredDistance(PlateJunction junction, double x, double z) {
        double dx = junction.xBlocks() - x;
        double dz = junction.zBlocks() - z;
        return dx * dx + dz * dz;
    }

    private static double smoothPositive(double value, double epsilon) {
        return 0.5 * (value + Math.sqrt(value * value + epsilon * epsilon));
    }

    private static double channel(int rgb) {
        return rgb & 0xff;
    }

    private static int rgb(double red, double green, double blue) {
        int r = Math.max(0, Math.min(255, (int) Math.round(red)));
        int g = Math.max(0, Math.min(255, (int) Math.round(green)));
        int b = Math.max(0, Math.min(255, (int) Math.round(blue)));
        return (r << 16) | (g << 8) | b;
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
