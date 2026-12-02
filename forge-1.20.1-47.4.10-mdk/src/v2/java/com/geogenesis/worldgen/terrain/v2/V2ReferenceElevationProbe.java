package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Renders the reproduced elevation stage as a 512×256 planet map, in the reference's own metre
 * bands, and dumps the raw heights for numeric comparison.
 */
public final class V2ReferenceElevationProbe {
    private V2ReferenceElevationProbe() {
    }

    public static void main(String[] args) throws IOException {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        String output = args.length > 1 ? args[1] : "reference-elevation";

        V2ReferencePlanet.Config config = V2ReferencePlanet.Config.reference(seed);
        V2ReferencePlanet.Layout layout = V2ReferencePlanet.build(config);
        long start = System.nanoTime();
        V2ReferenceElevation.Grid grid = V2ReferenceElevation.build(layout, config);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        int width = grid.width();
        int height = grid.height();
        float[] elevation = grid.elevation();

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int land = 0;
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float e = elevation[y * width + x];
                if (e > 0) land++;
                min = Math.min(min, e);
                max = Math.max(max, e);
                image.setRGB(x, y, color(e));
            }
        }

        Path directory = Path.of("build", "v2-preview").resolve(output);
        Files.createDirectories(directory);
        ImageIO.write(image, "png", directory.resolve("elev.png").toFile());
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(
                new java.io.BufferedOutputStream(Files.newOutputStream(
                        directory.resolve("elev.bin"))))) {
            for (float value : elevation) out.writeDouble(value);
        }

        System.out.printf(Locale.ROOT,
                "land=%.1f%% min=%.0f max=%.0f build=%dms output=%s%n",
                land * 100.0 / (width * height), min, max, elapsedMs, output);
    }

    /** Reference render_map bands: five sea blues, then green → brown → grey → white. */
    private static int color(float e) {
        if (e < 0) {
            if (e > -500) return 0x3f6fb5;
            if (e > -1500) return 0x2f5f9f;
            if (e > -3000) return 0x1f4f8f;
            if (e > -5000) return 0x153f7a;
            return 0x0b2f5f;
        }
        if (e > 5000) return 0xf5f8fa;
        if (e > 3000) return 0xdcdcd8;
        if (e > 1500) return 0x8c7864;
        if (e > 500) return 0x8cb464;
        return 0x46ba3e;
    }
}
