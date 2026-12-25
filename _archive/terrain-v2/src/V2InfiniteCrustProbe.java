package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Renders a 2×2-tile patch of the endless crust field so shape, scale and seams can be inspected. */
public final class V2InfiniteCrustProbe {
    private V2InfiniteCrustProbe() {
    }

    public static void main(String[] args) throws IOException {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        int tiles = args.length > 1 ? Integer.parseInt(args[1]) : 2;
        int pixelsPerTile = args.length > 2 ? Integer.parseInt(args[2]) : 512;
        String output = args.length > 3 ? args[3] : "infinite-crust";

        int width = tiles * pixelsPerTile;
        int height = width / 2;
        double blocksPerPixel = 8_000.0 / width;
        V2InfiniteCrustField field = new V2InfiniteCrustField(seed);

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        double[] crust = new double[width * height];
        int land = 0;
        int index = 0;
        for (int py = 0; py < height; py++) {
            for (int px = 0; px < width; px++) {
                double x = (px + 0.5) * blocksPerPixel;
                double z = (py + 0.5) * blocksPerPixel;
                double c = field.crust(x, z);
                crust[index++] = c;
                int rgb;
                if (c > 0.5) {
                    double t = Math.min(1.0, (c - 0.5) * 2.0);
                    rgb = ((int) (40 + t * 180) << 16) | ((int) (120 + t * 100) << 8)
                            | (int) (60 + t * 40);
                    land++;
                } else {
                    double d = 1.0 - c * 2.0;
                    rgb = ((int) (20 + d * 40) << 16) | ((int) (40 + d * 60) << 8)
                            | (int) (80 + d * 100);
                }
                image.setRGB(px, py, rgb);
            }
        }

        Path directory = Path.of("build", "v2-preview").resolve(output);
        Files.createDirectories(directory);
        ImageIO.write(image, "png", directory.resolve("crust.png").toFile());
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(
                new java.io.BufferedOutputStream(Files.newOutputStream(
                        directory.resolve("crust.bin"))))) {
            for (double value : crust) out.writeDouble(value);
        }

        System.out.printf(Locale.ROOT,
                "tiles=%d size=%dx%d bpp=%.2f land=%.1f%% output=%s%n",
                tiles, width, height, blocksPerPixel, land * 100.0 / (width * height), output);
        System.out.printf(Locale.ROOT,
                "window=%.0f×%.0f blocks, 5-7 cores per 2500-block group, one degree=%.1f blocks%n",
                8_000.0, 4_000.0, V2InfiniteCrustField.BLOCKS_PER_DEGREE);
    }
}
