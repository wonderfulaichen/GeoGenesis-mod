package com.geogenesis.worldgen.terrain.v2;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.TreeMap;

/** Renders display-only plate ownership and boundary-motion candidates; it never computes terrain. */
public final class V2PlatePreview {
    private static final int MAX_SIZE = 2048;
    private static final int BANNER_HEIGHT = 68;
    private static final double EDGE_MARGIN_SPACINGS = 4.0;

    private V2PlatePreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2PlateField.Parameters parameters = options.layout == V2PlateField.Layout.REGULAR
                ? V2PlateField.Parameters.regular(options.spacing)
                : V2PlateField.Parameters.jittered(options.spacing, options.jitter);
        V2PlateField field = new V2PlateField(parameters, options.motion, options.angularFraction);
        render(options, field);
    }

    static void render(Options options, V2PlateField field) throws IOException {
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ, options.size, options.blocksPerPixel);
        Path ownerPath = V2PreviewOutput.resolvePng(options.output.resolve("owner.png"));
        Path motionPath = V2PreviewOutput.resolvePng(options.output.resolve("motion.png"));
        Path boundaryPath = V2PreviewOutput.resolvePng(options.output.resolve("boundary.png"));
        BufferedImage owners = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        BufferedImage motion = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        BufferedImage boundary = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        PlateCandidate.Key[] ownerKeys = new PlateCandidate.Key[frame.pixelCount()];
        Map<PlateCandidate.Key, PlateCandidate> plates = new HashMap<>();
        int boundaryPixels = 0;
        for (PlateCandidate plate : field.platesIntersecting(options.seed, frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ())) {
            plates.put(plate.key(), plate);
        }
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                V2PlateField.Owner sample = field.sample(options.seed, frame.centerX(px), frame.centerZ(py));
                ownerKeys[py * frame.size() + px] = sample.key();
                owners.setRGB(px, py, V2PlatePalette.color(sample.key()));
                if (!plates.containsKey(sample.key())) {
                    throw new IllegalStateException("owner plate missing from bounded preview enumeration: " + sample.key());
                }
            }
        }
        PlateEdgeSet edgeSet = V2PlateTopology.edges(field, options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ(), EDGE_MARGIN_SPACINGS * options.spacing);
        List<PlateJunction> junctions = V2PlateTopology.junctions(field, options.seed,
                frame.minX(), frame.minZ(), frame.maxX(), frame.maxZ());
        renderMotion(motion, frame, field, options, ownerKeys, plates, edgeSet);
        renderBoundaryBase(boundary, frame, edgeSet, ownerKeys, junctions);
        drawOwnerOverlay(owners, frame, edgeSet, junctions);
        drawBanners(owners, motion, boundary, frame, field, options, edgeSet, junctions);
        boundaryPixels = countBoundaryPixels(ownerKeys, frame.size());
        V2PreviewOutput.write(ownerPath, owners, V2PreviewMetadata.json(options.seed, field, frame, options.output,
                "plate-owner-candidate-not-terrain", "owner",
                "  \"palette\": \"cell-coordinate categorical; lattice-adjacent owners always differ\"",
                "  \"edges\": " + edgeSet.edges().size(),
                "  \"junctions\": " + junctions.size()));
        V2PreviewOutput.write(motionPath, motion, V2PreviewMetadata.json(options.seed, field, frame, options.output,
                "plate-motion-candidate-not-terrain", "motion",
                "  \"arrowLength\": \"proportional to speed\"",
                "  \"note\": \"active model only; translation baseline is a separate run with --motion translation\""));
        V2PreviewOutput.write(boundaryPath, boundary, V2PreviewMetadata.json(options.seed, field, frame, options.output,
                "plate-boundary-candidate-not-terrain", "boundary",
                "  \"edges\": " + edgeSet.edges().size(),
                "  \"openPairs\": " + edgeSet.openPairs(),
                "  \"ambiguousPairs\": " + edgeSet.ambiguousPairs(),
                "  \"junctions\": " + junctions.size()));
        writeJunctions(options, junctions);
        writeOwnerMap(options, plates);
        Map<PlateCandidate.Key, Integer> components = countComponents(ownerKeys, frame.size());
        writeStatistics(options, field, plates.size(), boundaryPixels, components, edgeSet, junctions.size());
        V2BoundaryPreview.render(options.seed, field, frame, edgeSet, options.output,
                options.reachFraction, options.junctionTiles);
        System.out.printf(Locale.ROOT,
                "V2PlatePreview PASS motion=%s seed=%d plates=%d junctions=%d edges=%d open=%d ambiguous=%d output=%s%n",
                field.motionModel(), options.seed, plates.size(), junctions.size(), edgeSet.edges().size(),
                edgeSet.openPairs(), edgeSet.ambiguousPairs(), ownerPath.getParent());
    }

    private static void renderMotion(BufferedImage image, V2PreviewFrame frame, V2PlateField field,
                                     Options options, PlateCandidate.Key[] ownerKeys,
                                     Map<PlateCandidate.Key, PlateCandidate> plates, PlateEdgeSet edgeSet) {
        double maxSpeed = field.parameters().maxSpeed();
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                double x = frame.centerX(px);
                double z = frame.centerZ(py);
                PlateCandidate plate = plates.get(ownerKeys[py * frame.size() + px]);
                image.setRGB(px, py, motionColor(plate.velocityXAt(x, z), plate.velocityZAt(x, z), maxSpeed));
            }
        }
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            V2PreviewDraw.drawEdges(graphics, frame, edgeSet, new Color(255, 255, 255, 95), 1.1f);
        } finally {
            graphics.dispose();
        }
        drawMotionGrid(image, frame, field, options.seed);
        drawSeeds(image, frame, plates);
    }

    private static void drawMotionGrid(BufferedImage image, V2PreviewFrame frame, V2PlateField field, long seed) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            int step = Math.max(60, frame.size() / 7);
            for (int py = BANNER_HEIGHT + 24; py < frame.size() - 10; py += step) {
                for (int px = 12; px < frame.size() - 10; px += step) {
                    double x = frame.centerX(px);
                    double z = frame.centerZ(py);
                    PlateCandidate plate = field.sample(seed, x, z).plate();
                    V2PreviewDraw.drawArrow(graphics, px, py,
                            plate.velocityXAt(x, z), plate.velocityZAt(x, z),
                            field.parameters().maxSpeed(), 8.0, 20.0, new Color(245, 245, 240));
                }
            }
        } finally {
            graphics.dispose();
        }
    }

    private static void drawSeeds(BufferedImage image, V2PreviewFrame frame, Map<PlateCandidate.Key, PlateCandidate> plates) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            for (PlateCandidate plate : plates.values()) {
                if (!frame.contains(plate.seedX(), plate.seedZ())) continue;
                int x = frame.pixelX(plate.seedX());
                int y = frame.pixelZ(plate.seedZ());
                graphics.setColor(new Color(12, 13, 15));
                graphics.fillOval(x - 4, y - 4, 9, 9);
                graphics.setColor(new Color(V2PlatePalette.color(plate.key())));
                graphics.fillOval(x - 3, y - 3, 7, 7);
            }
        } finally {
            graphics.dispose();
        }
    }

    private static int motionColor(double vx, double vz, double maxSpeed) {
        double angle = (Math.atan2(vz, vx) + Math.PI) / (Math.PI * 2.0);
        double speed = Math.min(1.0, Math.hypot(vx, vz) / maxSpeed);
        float saturation = (float) (0.12 + 0.78 * speed);
        float brightness = (float) (0.28 + 0.58 * speed);
        return Color.HSBtoRGB((float) angle, saturation, brightness) & 0xffffff;
    }

    private static void renderBoundaryBase(BufferedImage image, V2PreviewFrame frame, PlateEdgeSet edgeSet,
                                           PlateCandidate.Key[] ownerKeys, List<PlateJunction> junctions) {
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                image.setRGB(px, py, V2PlatePalette.dim(V2PlatePalette.color(ownerKeys[py * frame.size() + px]), 0.28));
            }
        }
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            V2PreviewDraw.drawEdges(graphics, frame, edgeSet, new Color(246, 242, 232), 2.0f);
        } finally {
            graphics.dispose();
        }
        V2PreviewDraw.drawJunctions(image, frame, junctions);
    }

    private static void drawOwnerOverlay(BufferedImage image, V2PreviewFrame frame, PlateEdgeSet edgeSet,
                                         List<PlateJunction> junctions) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            V2PreviewDraw.drawEdges(graphics, frame, edgeSet, new Color(23, 26, 29, 225), 2.0f);
        } finally {
            graphics.dispose();
        }
        V2PreviewDraw.drawJunctions(image, frame, junctions);
    }

    private static void drawBanners(BufferedImage owners, BufferedImage motion, BufferedImage boundary,
                                    V2PreviewFrame frame, V2PlateField field, Options options,
                                    PlateEdgeSet edgeSet, List<PlateJunction> junctions) {
        drawBanner(owners, frame, "PLATE OWNER CANDIDATE - NO HEIGHT",
                detail(field, options, frame),
                "adjacent lattice owners always differ; dark lines = exact Voronoi edges; yellow = three-site vertex");
        drawBanner(motion, frame, "PLATE VELOCITY FIELD - ACTIVE MODEL - NO HEIGHT",
                detail(field, options, frame),
                "hue=direction, brightness=speed; arrow length is proportional to speed; thin white lines = exact edges");
        drawBanner(boundary, frame, "EXACT VORONOI BOUNDARIES + TRIPLE JUNCTIONS - NO HEIGHT",
                detail(field, options, frame) + " | edges=" + edgeSet.edges().size()
                        + " open=" + edgeSet.openPairs() + " junctions=" + junctions.size(),
                "white lines are complete dual Voronoi edges, not pixel stair-steps; yellow = three-site vertex");
    }

    private static String detail(V2PlateField field, Options options, V2PreviewFrame frame) {
        return String.format(Locale.ROOT,
                "layout=%s motion=%s angular=%.2f seed=%d origin=(%.0f, %.0f) step=%.2f blocks/px",
                field.parameters().layout(), field.motionModel(), field.angularFraction(), options.seed,
                frame.originX(), frame.originZ(), frame.blocksPerPixel());
    }

    private static void drawBanner(BufferedImage image, V2PreviewFrame frame, String title, String detail, String legend) {
        Graphics2D graphics = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(graphics);
            graphics.setColor(new Color(0, 0, 0, 205));
            graphics.fillRect(0, 0, image.getWidth(), BANNER_HEIGHT);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            graphics.setColor(Color.WHITE);
            graphics.drawString(title, 10, 18);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            graphics.drawString(detail, 10, 38);
            graphics.drawString(legend, 10, 57);
        } finally {
            graphics.dispose();
        }
    }

    private static int countBoundaryPixels(PlateCandidate.Key[] ownerKeys, int size) {
        int count = 0;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int index = py * size + px;
                if (px + 1 < size && !ownerKeys[index].equals(ownerKeys[index + 1])
                        || py + 1 < size && !ownerKeys[index].equals(ownerKeys[index + size])) {
                    count++;
                }
            }
        }
        return count;
    }

    private static void writeJunctions(Options options, List<PlateJunction> junctions) throws IOException {
        StringBuilder text = new StringBuilder("xBlocks\tzBlocks\tplateA_cellX\tplateA_cellZ\t"
                + "plateB_cellX\tplateB_cellZ\tplateC_cellX\tplateC_cellZ\n");
        for (PlateJunction junction : junctions) {
            PlateCandidate.Key[] keys = {junction.plateA(), junction.plateB(), junction.plateC()};
            java.util.Arrays.sort(keys, Comparator.comparingLong(PlateCandidate.Key::cellX)
                    .thenComparingLong(PlateCandidate.Key::cellZ));
            text.append(String.format(Locale.ROOT, "%.6f\t%.6f\t%d\t%d\t%d\t%d\t%d\t%d%n",
                    junction.xBlocks(), junction.zBlocks(),
                    keys[0].cellX(), keys[0].cellZ(), keys[1].cellX(), keys[1].cellZ(),
                    keys[2].cellX(), keys[2].cellZ()));
        }
        V2PreviewOutput.writeText(options.output.resolve("junctions.tsv"), text.toString());
    }

    private static void writeOwnerMap(Options options, Map<PlateCandidate.Key, PlateCandidate> plates) throws IOException {
        List<PlateCandidate> ordered = new ArrayList<>(plates.values());
        ordered.sort(Comparator.comparingLong(PlateCandidate::cellX).thenComparingLong(PlateCandidate::cellZ));
        StringBuilder text = new StringBuilder("plateId\tcellX\tcellZ\tseedXBlocks\tseedZBlocks\t"
                + "velocityX\tvelocityZ\tangularVelocity\n");
        for (PlateCandidate plate : ordered) {
            text.append(String.format(Locale.ROOT, "%d\t%d\t%d\t%.6f\t%.6f\t%.6f\t%.6f\t%.9f%n",
                    plate.id(), plate.cellX(), plate.cellZ(), plate.seedX(), plate.seedZ(),
                    plate.velocityX(), plate.velocityZ(), plate.angularVelocity()));
        }
        V2PreviewOutput.writeText(options.output.resolve("owner-map.tsv"), text.toString());
    }

    private static void writeStatistics(Options options, V2PlateField field, int enumeratedPlates,
                                        int boundaryPixels, Map<PlateCandidate.Key, Integer> components,
                                        PlateEdgeSet edgeSet, int junctions) throws IOException {
        int fragmented = (int) components.values().stream().filter(count -> count > 1).count();
        StringBuilder json = new StringBuilder(String.format(Locale.ROOT,
                "{\n  \"kind\": \"plate-topology-observation-not-terrain\",\n  \"seed\": %d,\n" +
                        "  \"layout\": \"%s\",\n  \"motionModel\": \"%s\",\n" +
                        "  \"enumeratedPlatesIncludingPadding\": %d,\n  \"observedOwners\": %d,\n" +
                        "  \"boundaryPixels\": %d,\n  \"edges\": %d,\n  \"openPairs\": %d,\n" +
                        "  \"ambiguousPairs\": %d,\n  \"junctions\": %d,\n" +
                        "  \"ownersWithMultiple4ConnectedComponents\": %d,\n  \"componentCounts\": {",
                options.seed, options.layout, field.motionModel(), enumeratedPlates, components.size(),
                boundaryPixels, edgeSet.edges().size(), edgeSet.openPairs(), edgeSet.ambiguousPairs(),
                junctions, fragmented));
        boolean first = true;
        for (Entry<PlateCandidate.Key, Integer> entry : components.entrySet().stream()
                .sorted(Comparator.comparingLong((Entry<PlateCandidate.Key, Integer> item) -> item.getKey().cellX())
                        .thenComparingLong(item -> item.getKey().cellZ())).toList()) {
            if (!first) json.append(',');
            first = false;
            json.append(String.format(Locale.ROOT, "\n    \"%d,%d\": %d", entry.getKey().cellX(),
                    entry.getKey().cellZ(), entry.getValue()));
        }
        json.append("\n  }\n}\n");
        V2PreviewOutput.writeText(options.output.resolve("statistics.json"), json.toString());
    }

    private static Map<PlateCandidate.Key, Integer> countComponents(PlateCandidate.Key[] owners, int size) {
        boolean[] visited = new boolean[owners.length];
        Map<PlateCandidate.Key, Integer> components = new HashMap<>();
        int[] queue = new int[owners.length];
        for (int start = 0; start < owners.length; start++) {
            if (visited[start]) continue;
            PlateCandidate.Key owner = owners[start];
            int head = 0, tail = 0;
            queue[tail++] = start;
            visited[start] = true;
            while (head < tail) {
                int index = queue[head++];
                int x = index % size, z = index / size;
                if (x > 0) tail = enqueue(index - 1, owner, owners, visited, queue, tail);
                if (x + 1 < size) tail = enqueue(index + 1, owner, owners, visited, queue, tail);
                if (z > 0) tail = enqueue(index - size, owner, owners, visited, queue, tail);
                if (z + 1 < size) tail = enqueue(index + size, owner, owners, visited, queue, tail);
            }
            components.merge(owner, 1, Integer::sum);
        }
        return components;
    }

    private static int enqueue(int index, PlateCandidate.Key owner, PlateCandidate.Key[] owners,
                               boolean[] visited, int[] queue, int tail) {
        if (!visited[index] && owners[index].equals(owner)) {
            visited[index] = true;
            queue[tail++] = index;
        }
        return tail;
    }

    private record Options(long seed, double originX, double originZ, int size, double blocksPerPixel,
                           double spacing, double jitter, V2PlateField.Layout layout,
                           V2PlateField.MotionModel motion, double angularFraction,
                           double reachFraction, int junctionTiles, Path output) {
        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5604.0;
            double originZ = -5604.0;
            int size = 1401;
            double blocksPerPixel = 8.0;
            double spacing = 3200.0;
            double jitter = 0.45;
            V2PlateField.Layout layout = V2PlateField.Layout.JITTERED;
            V2PlateField.MotionModel motion = V2PlateField.MotionModel.RIGID_ROTATION;
            double angularFraction = V2PlateField.DEFAULT_ANGULAR_FRACTION;
            double reachFraction = BoundaryKinematics.DEFAULT_REACH_FRACTION;
            int junctionTiles = 6;
            Path output = Path.of("plates-jittered");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" -> blocksPerPixel = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--spacing-blocks" -> spacing = Double.parseDouble(value(args, ++i, "--spacing-blocks"));
                    case "--jitter-fraction" -> jitter = Double.parseDouble(value(args, ++i, "--jitter-fraction"));
                    case "--layout" -> layout = parseLayout(value(args, ++i, "--layout"));
                    case "--motion" -> motion = parseMotion(value(args, ++i, "--motion"));
                    case "--angular-fraction" -> angularFraction = Double.parseDouble(value(args, ++i, "--angular-fraction"));
                    case "--boundary-reach-fraction" -> reachFraction = Double.parseDouble(value(args, ++i, "--boundary-reach-fraction"));
                    case "--junction-tiles" -> junctionTiles = Integer.parseInt(value(args, ++i, "--junction-tiles"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            if (size < 32 || size > MAX_SIZE) throw new IllegalArgumentException("--size must be between 32 and " + MAX_SIZE);
            if (!Double.isFinite(originX) || !Double.isFinite(originZ)) throw new IllegalArgumentException("origins must be finite");
            if (!(blocksPerPixel > 0) || !Double.isFinite(blocksPerPixel)) throw new IllegalArgumentException("blocks-per-pixel must be positive");
            if (!(spacing > 0) || !Double.isFinite(spacing)) throw new IllegalArgumentException("spacing-blocks must be positive");
            if (jitter < 0 || jitter >= 0.5 || !Double.isFinite(jitter)) throw new IllegalArgumentException("jitter-fraction must be in [0, 0.5)");
            if (!(angularFraction >= 0.0) || !Double.isFinite(angularFraction) || angularFraction > 2.0) {
                throw new IllegalArgumentException("--angular-fraction must be in [0, 2]");
            }
            if (!(reachFraction > 0.0) || !Double.isFinite(reachFraction) || reachFraction > 1.5) {
                throw new IllegalArgumentException("--boundary-reach-fraction must be in (0, 1.5]");
            }
            if (junctionTiles < 0 || junctionTiles > 12) throw new IllegalArgumentException("--junction-tiles must be in [0, 12]");
            if (output.isAbsolute() || output.normalize().startsWith("..") || output.toString().isBlank()) {
                throw new IllegalArgumentException("output must be a relative directory inside build/v2-preview");
            }
            return new Options(seed, originX, originZ, size, blocksPerPixel, spacing, jitter, layout,
                    motion, angularFraction, reachFraction, junctionTiles, output.normalize());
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

        private static V2PlateField.MotionModel parseMotion(String value) {
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "translation", "translate" -> V2PlateField.MotionModel.TRANSLATION;
                case "rotation", "rigid", "rigid_rotation" -> V2PlateField.MotionModel.RIGID_ROTATION;
                default -> throw new IllegalArgumentException("--motion must be translation or rotation");
            };
        }
    }
}
