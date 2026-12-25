package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Renders the continental-mass field alone, in the same visual language as the reference's own
 * crust dump, so the two can be compared directly. Colour: land above the sea threshold is green,
 * sea is blue, and intensity tracks how far from the coast the value sits.
 */
public final class V2CrustFieldPreview {
    private V2CrustFieldPreview() {
    }

    public static void main(String[] args) throws IOException {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        int size = args.length > 1 ? Integer.parseInt(args[1]) : 512;
        double bpp = args.length > 2 ? Double.parseDouble(args[2]) : 120.0;
        double originX = args.length > 3 ? Double.parseDouble(args[3]) : -size * bpp * 0.5;
        double originZ = args.length > 4 ? Double.parseDouble(args[4]) : -size * bpp * 0.5;
        String output = args.length > 5 ? args[5] : "crust-field";

        V2ContinentCoreField cores = new V2ContinentCoreField();
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        int landCount = 0;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double x = originX + (px + 0.5) * bpp;
                double z = originZ + (py + 0.5) * bpp;
                V2ContinentCoreField.Sample sample = cores.sample(seed, x, z);
                double c = sample.continental01();
                int rgb;
                if (c > 0.5) {
                    double t = Math.min(1.0, (c - 0.5) * 2.0);
                    rgb = ((int) (40 + t * 180) << 16) | ((int) (120 + t * 100) << 8)
                            | (int) (60 + t * 40);
                    landCount++;
                } else {
                    double d = 1.0 - c * 2.0;
                    rgb = ((int) (20 + d * 40) << 16) | ((int) (40 + d * 60) << 8)
                            | (int) (80 + d * 100);
                }
                image.setRGB(px, py, rgb);
            }
        }
        Path outputDirectory = Path.of(output);
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(outputDirectory.resolve("crust.png")),
                image, V2PreviewMetadata.json(seed,
                        new V2PreviewFrame(originX, originZ, size, bpp), outputDirectory,
                        "crust-field-comparison", "crust",
                        "  \"channel\": \"continental01\"",
                        "  \"landFraction\": " + (landCount / (double) (size * size)),
                        "  \"landSeaMask\": false",
                        "  \"minecraftYMapping\": false",
                        "  \"parametersAreCandidates\": true"));
        System.out.printf(java.util.Locale.ROOT,
                "V2CrustFieldPreview PASS seed=%d size=%d bpp=%.0f land=%.1f%% output=%s%n",
                seed, size, bpp, landCount * 100.0 / (size * size), output);
    }
}
