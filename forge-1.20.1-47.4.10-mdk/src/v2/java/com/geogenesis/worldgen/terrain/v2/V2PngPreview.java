package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/** Headless PNG preview for a supplied V2 scalar field. */
public final class V2PngPreview {
    private static final int DEFAULT_SIZE = 512;
    private static final int MAX_SIZE = 4096;
    private static final double COLOR_MIN = 0.0;
    private static final double COLOR_MAX = 1.0;

    private V2PngPreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        render(options, V2FieldSamples.CALIBRATION);
    }

    static void render(Options options, V2ScalarField field) throws IOException {
        Path output = V2PreviewOutput.resolvePng(options.output);
        BufferedImage image = new BufferedImage(options.size, options.size, BufferedImage.TYPE_INT_RGB);
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int py = 0; py < options.size; py++) {
            double z = options.originZ + (py + 0.5) * options.blocksPerPixel;
            for (int px = 0; px < options.size; px++) {
                double x = options.originX + (px + 0.5) * options.blocksPerPixel;
                double value = field.sample(options.seed, x, z);
                if (!Double.isFinite(value)) {
                    throw new IllegalStateException("field returned a non-finite value at (" + x + ", " + z + ")");
                }
                min = Math.min(min, value);
                max = Math.max(max, value);
                image.setRGB(px, py, color(value));
            }
        }

        drawMetadata(image, options);
        output = V2PreviewOutput.write(output, image, metadata(options, output, min, max));
        System.out.printf(Locale.ROOT,
                "V2 calibration preview (not terrain): seed=%d origin=(%.3f,%.3f) size=%d blocksPerPixel=%.6f range=[%.9f,%.9f]%nPNG=%s%n",
                options.seed, options.originX, options.originZ, options.size, options.blocksPerPixel, min, max, output);
    }

    private static int color(double value) {
        double t = Math.max(COLOR_MIN, Math.min(COLOR_MAX, value));
        int r = (int) Math.round(35 + 210 * t);
        int g = (int) Math.round(55 + 150 * (1.0 - Math.abs(2.0 * t - 1.0)));
        int b = (int) Math.round(225 - 190 * t);
        return (r << 16) | (g << 8) | b;
    }

    private static void drawMetadata(BufferedImage image, Options options) {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
            graphics.setColor(new Color(0, 0, 0, 185));
            graphics.fillRect(0, 0, image.getWidth(), 44);
            graphics.setColor(Color.WHITE);
            graphics.drawString("CALIBRATION FIELD - NOT A TERRAIN MODEL", 10, 17);
            graphics.drawString(String.format(Locale.ROOT, "seed=%d origin=(%.1f, %.1f) step=%.4f blocks/px",
                    options.seed, options.originX, options.originZ, options.blocksPerPixel), 10, 36);
        } finally {
            graphics.dispose();
        }
    }

    private static String metadata(Options options, Path png, double min, double max) {
        return String.format(Locale.ROOT,
                "{\n  \"kind\": \"calibration-field-not-terrain\",\n  \"seed\": %d,\n" +
                        "  \"originXBlocks\": %.12f,\n  \"originZBlocks\": %.12f,\n" +
                        "  \"size\": %d,\n  \"blocksPerPixel\": %.12f,\n" +
                        "  \"colorScale\": {\"fixed\": true, \"min\": %.1f, \"max\": %.1f},\n" +
                        "  \"sampleMin\": %.17g,\n  \"sampleMax\": %.17g,\n  \"png\": \"%s\"\n}\n",
                options.seed, options.originX, options.originZ, options.size, options.blocksPerPixel,
                COLOR_MIN, COLOR_MAX, min, max, png.getFileName());
    }

    record Options(long seed, double originX, double originZ, int size, double blocksPerPixel, Path output) {
        static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -2048.0;
            double originZ = -2048.0;
            int size = DEFAULT_SIZE;
            double blocksPerPixel = 8.0;
            Path output = Path.of("calibration.png");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" -> blocksPerPixel = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            if (size < 32 || size > MAX_SIZE) {
                throw new IllegalArgumentException("--size must be between 32 and " + MAX_SIZE);
            }
            if (!Double.isFinite(originX) || !Double.isFinite(originZ)) {
                throw new IllegalArgumentException("origins must be finite");
            }
            if (!(blocksPerPixel > 0.0) || !Double.isFinite(blocksPerPixel)) {
                throw new IllegalArgumentException("--blocks-per-pixel must be finite and positive");
            }
            return new Options(seed, originX, originZ, size, blocksPerPixel, output);
        }

        private static String value(String[] args, int index, String flag) {
            if (index >= args.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            return args[index];
        }
    }
}
