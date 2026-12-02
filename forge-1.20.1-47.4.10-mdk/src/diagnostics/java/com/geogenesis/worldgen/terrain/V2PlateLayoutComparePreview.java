package com.geogenesis.worldgen.terrain;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 板块布局对照图（只读诊断，不改生产）：同一窗口比较
 * 「V2 参数（2600 格/旋转）下的生产 {@link TectonicField}」与「生产默认参数」的板块归属。
 *
 * <p>2026-12-02 骨架统一后，V2 不再有自己的板块实现；本图用于确认 V2 参数化骨架与
 * 生产默认骨架的尺度/形状差异。</p>
 */
public final class V2PlateLayoutComparePreview {
    private static final long SEED = 12345L;
    /** 2026-12-02 裁定的 V2 骨架尺度（2600 格）。 */
    private static final double V2_PLATE_SPACING_BLOCKS = 2_600.0;

    private V2PlateLayoutComparePreview() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Options options = Options.parse(args);
        TerrainParams params = loadParams();
        double horizontalScale = params.horizontalScale();

        // 2026-12-02 骨架统一：V2 不再有自己的板块实现；这里比较的是
        // 「V2 参数（小板块/旋转）下的生产 TectonicField」与「生产默认参数」。
        TectonicField v2Tectonic = new TectonicField(SEED, params, new TectonicField.Parameters(
                V2_PLATE_SPACING_BLOCKS / horizontalScale, 0.9,
                500.0, 1000.0, 0.6, 2));
        TectonicField tectonic = new TectonicField(SEED, params);

        int size = options.size;
        double bpp = options.blocksPerPixel;
        double half = size * bpp * 0.5;
        long[] v2Owners = new long[size * size];
        long[] tectonicOwners = new long[size * size];
        int v2Boundaries = 0;
        int tectonicBoundaries = 0;
        long started = System.nanoTime();
        for (int py = 0; py < size; py++) {
            double z = options.originZ - half + (py + 0.5) * bpp;
            for (int px = 0; px < size; px++) {
                double x = options.originX - half + (px + 0.5) * bpp;
                int index = py * size + px;
                TectonicField.PairSample pair =
                        v2Tectonic.samplePair(x / horizontalScale, z / horizontalScale);
                v2Owners[index] = pair == null ? Long.MIN_VALUE : pair.first().id();
                TectonicField.DiagnosticOwner owner =
                        tectonic.diagnosticOwner(x / horizontalScale, z / horizontalScale);
                tectonicOwners[index] = owner == null ? Long.MIN_VALUE
                        : (owner.cellX() * 0x9E3779B97F4A7C15L) ^ owner.cellZ();
            }
        }
        v2Boundaries = countBoundaries(v2Owners, size);
        tectonicBoundaries = countBoundaries(tectonicOwners, size);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

        BufferedImage v2Image = paintOwners(v2Owners, size, false);
        BufferedImage tectonicImage = paintOwners(tectonicOwners, size, false);
        BufferedImage boundaryImage = paintBoundaries(v2Owners, tectonicOwners, size);
        Path directory = Path.of("build", "v2-preview", "plate-layout-compare")
                .toAbsolutePath().normalize();
        Files.createDirectories(directory);
        ImageIO.write(v2Image, "png", directory.resolve("v2-owner.png").toFile());
        ImageIO.write(tectonicImage, "png", directory.resolve("tectonic-owner.png").toFile());
        ImageIO.write(boundaryImage, "png", directory.resolve("boundaries.png").toFile());

        int v2Unique = countUnique(v2Owners);
        int tectonicUnique = countUnique(tectonicOwners);
        String json = "{\n"
                + "  \"seed\": " + SEED + ",\n"
                + "  \"windowBlocks\": " + (size * bpp) + ",\n"
                + "  \"blocksPerPixel\": " + bpp + ",\n"
                + "  \"originBlocks\": [" + options.originX + ", " + options.originZ + "],\n"
                + "  \"horizontalScale\": " + horizontalScale + ",\n"
                + "  \"v2PlateSpacingBlocks\": " + V2_PLATE_SPACING_BLOCKS + ",\n"
                + "  \"tectonicPlateSpacingBlocks\": " + (2400.0 * horizontalScale) + ",\n"
                + "  \"v2UniqueOwners\": " + v2Unique + ",\n"
                + "  \"tectonicUniqueOwners\": " + tectonicUnique + ",\n"
                + "  \"v2BoundaryPixels\": " + v2Boundaries + ",\n"
                + "  \"tectonicBoundaryPixels\": " + tectonicBoundaries + ",\n"
                + "  \"boundaryDensityRatio\": " + ratio(v2Boundaries, tectonicBoundaries) + ",\n"
                + "  \"sampleMs\": " + elapsedMs + ",\n"
                + "  \"note\": \"Read-only layout comparison; not a terrain acceptance image. "
                + "Production distance uses its smoothed dist, V2 uses the analytic bisector.\"\n"
                + "}\n";
        Files.writeString(directory.resolve("summary.json"), json, StandardCharsets.UTF_8);

        System.out.printf(Locale.ROOT,
                "[layout] window=%.0f blocks bpp=%.1f sampleMs=%d unique v2=%d tectonic=%d%n",
                size * bpp, bpp, elapsedMs, v2Unique, tectonicUnique);
        System.out.printf(Locale.ROOT,
                "[layout] boundary pixels v2=%d tectonic=%d ratio=%.2f%n",
                v2Boundaries, tectonicBoundaries, ratio(v2Boundaries, tectonicBoundaries));
        System.out.printf(Locale.ROOT, "[layout] wrote %s%n", directory);
    }

    private static TerrainParams loadParams() throws IOException {
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            config.printSummary("plate-layout");
            return config.params();
        } catch (IOException missing) {
            System.out.printf(Locale.ROOT, "[layout] WARNING config unavailable (%s); using defaults%n",
                    missing.getMessage());
            return TerrainParams.defaults();
        }
    }

    private static int countBoundaries(long[] owners, int size) {
        int count = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                if (x + 1 < size && owners[i] != owners[i + 1]) count++;
                if (y + 1 < size && owners[i] != owners[i + size]) count++;
            }
        }
        return count;
    }

    private static BufferedImage paintOwners(long[] owners, int size, boolean highlight) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                int rgb = ownerColor(owners[i]);
                if (highlight) rgb = blend(rgb, 0xFFFFFF, 0.15);
                image.setRGB(x, y, rgb);
            }
        }
        return image;
    }

    private static BufferedImage paintBoundaries(long[] v2, long[] tectonic, int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                boolean v2Edge = (x + 1 < size && v2[i] != v2[i + 1])
                        || (y + 1 < size && v2[i] != v2[i + size]);
                boolean tectonicEdge = (x + 1 < size && tectonic[i] != tectonic[i + 1])
                        || (y + 1 < size && tectonic[i] != tectonic[i + size]);
                int rgb = 0x101418;
                if (v2Edge && tectonicEdge) rgb = 0xFFFFFF;
                else if (v2Edge) rgb = 0x22D3EE;
                else if (tectonicEdge) rgb = 0xF59E0B;
                image.setRGB(x, y, rgb);
            }
        }
        return image;
    }

    private static int ownerColor(long id) {
        long mixed = mix64(id);
        float hue = (mixed & 0xFFFF) / 65535.0f;
        float saturation = 0.42f + ((mixed >>> 16) & 0x3FF) / 1023.0f * 0.38f;
        float brightness = 0.52f + ((mixed >>> 32) & 0xFF) / 255.0f * 0.40f;
        int rgb = Color.HSBtoRGB(hue, saturation, brightness) & 0xFFFFFF;
        return 0xFF000000 | rgb;
    }

    private static int blend(int rgb, int other, double fraction) {
        int r = (int) (((rgb >> 16) & 0xFF) * (1 - fraction) + ((other >> 16) & 0xFF) * fraction);
        int g = (int) (((rgb >> 8) & 0xFF) * (1 - fraction) + ((other >> 8) & 0xFF) * fraction);
        int b = (int) ((rgb & 0xFF) * (1 - fraction) + (other & 0xFF) * fraction);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static long mix64(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static int countUnique(long[] owners) {
        long[] copy = owners.clone();
        java.util.Arrays.sort(copy);
        int unique = 0;
        long previous = Long.MIN_VALUE;
        for (long value : copy) {
            if (unique == 0 || value != previous) unique++;
            previous = value;
        }
        return unique;
    }

    private static double ratio(int a, int b) {
        return b == 0 ? Double.NaN : (double) a / b;
    }

    private record Options(int size, double blocksPerPixel, double originX, double originZ) {
        static Options parse(String[] args) {
            String[] expanded = java.util.Arrays.stream(args)
                    .flatMap(arg -> java.util.Arrays.stream(arg.split(",")))
                    .filter(arg -> !arg.isEmpty())
                    .toArray(String[]::new);
            int size = 700;
            double blocksPerPixel = 45.0;
            double originX = 0.0;
            double originZ = 0.0;
            for (String arg : expanded) {
                if (arg.startsWith("--size=")) {
                    size = Integer.parseInt(arg.substring("--size=".length()));
                } else if (arg.startsWith("--blocks-per-pixel=")) {
                    blocksPerPixel = Double.parseDouble(arg.substring("--blocks-per-pixel=".length()));
                } else if (arg.startsWith("--origin-x=")) {
                    originX = Double.parseDouble(arg.substring("--origin-x=".length()));
                } else if (arg.startsWith("--origin-z=")) {
                    originZ = Double.parseDouble(arg.substring("--origin-z=".length()));
                } else {
                    throw new IllegalArgumentException("unknown argument: " + arg);
                }
            }
            if (size < 64 || size > 2_000) {
                throw new IllegalArgumentException("--size must be in [64, 2000]");
            }
            if (blocksPerPixel < 1.0 || !Double.isFinite(blocksPerPixel)) {
                throw new IllegalArgumentException("--blocks-per-pixel must be >= 1");
            }
            return new Options(size, blocksPerPixel, originX, originZ);
        }
    }
}
