package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Renders a patch of the endless terrain at the Minecraft continent scale, using the pure point
 * function sampler, so continent size, seams and tectonic features can be inspected.
 */
public final class V2InfiniteTerrainProbe {
    private V2InfiniteTerrainProbe() {
    }

    public static void main(String[] args) throws IOException {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        int tiles = args.length > 1 ? Integer.parseInt(args[1]) : 2;
        int pixelsPerTile = args.length > 2 ? Integer.parseInt(args[2]) : 512;
        String output = args.length > 3 ? args[3] : "infinite-terrain";

        int width = tiles * pixelsPerTile;
        int height = width / 2;
        double blocksPerPixel = 8_000.0 / width;
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(seed);

        long start = System.nanoTime();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        double[] elevation = new double[width * height];
        int land = 0;
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        int index = 0;
        for (int py = 0; py < height; py++) {
            for (int px = 0; px < width; px++) {
                double x = (px + 0.5) * blocksPerPixel;
                double z = (py + 0.5) * blocksPerPixel;
                double e = terrain.height(x, z);
                elevation[index++] = e;
                if (e > 0) land++;
                min = Math.min(min, e);
                max = Math.max(max, e);
                int[] rgb = V2PreviewPainting.referenceColor(e);
                image.setRGB(px, py, rgb[0] << 16 | rgb[1] << 8 | rgb[2]);
            }
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        Path directory = Path.of("build", "v2-preview").resolve(output);
        Files.createDirectories(directory);
        ImageIO.write(image, "png", directory.resolve("elev.png").toFile());
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(
                new java.io.BufferedOutputStream(Files.newOutputStream(
                        directory.resolve("elev.bin"))))) {
            for (double value : elevation) out.writeDouble(value);
        }

        System.out.printf(Locale.ROOT,
                "tiles=%d size=%dx%d bpp=%.2f land=%.1f%% min=%.0f max=%.0f render=%dms output=%s%n",
                tiles, width, height, blocksPerPixel, land * 100.0 / (width * height),
                min, max, elapsedMs, output);
        System.out.printf(Locale.ROOT,
                "window=%.0f×%.0f blocks, one degree=%.1f blocks%n",
                8_000.0, 4_000.0, V2InfiniteCrustField.BLOCKS_PER_DEGREE);
    }

}
