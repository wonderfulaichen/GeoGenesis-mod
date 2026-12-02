package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Compares {@link V2ReferencePlanet} against the reference generator's own crust dump, cell by
 * cell, on the same grid and seed. This is the only honest test of "reproduced the reference":
 * a matching picture is not enough, the numbers have to match too.
 *
 * <p>Reads <code>build/v2-preview/ref/ref_crust.bin</code> (Float32, little-endian, 512×256),
 * copied from the reference harness tree so this probe never reaches outside the build directory.
 * Renders a side-by-side image and prints mean/max absolute error plus land-mask agreement.</p>
 */
public final class V2ReferenceParityProbe {
    /** Fixed location, inside build/, holding the reference dump to compare against. */
    private static final Path REFERENCE_DIR = Path.of("build", "v2-preview", "ref");
    private static final Path REFERENCE_BIN = REFERENCE_DIR.resolve("ref_crust.bin");

    private V2ReferenceParityProbe() {
    }

    public static void main(String[] args) throws IOException {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        String output = args.length > 1 ? args[1] : "reference-parity";

        int width = 512;
        int height = 256;
        V2ReferencePlanet.Layout layout = V2ReferencePlanet.build(
                V2ReferencePlanet.Config.reference(seed));

        if (!Files.isRegularFile(REFERENCE_BIN)) {
            throw new IOException("missing reference dump " + REFERENCE_BIN.toAbsolutePath()
                    + " (copy _ref_crust.bin from the reference tree into build/v2-preview/ref/)");
        }
        byte[] bytes = Files.readAllBytes(REFERENCE_BIN);
        if (bytes.length != width * height * 4) {
            throw new IOException("reference dump size " + bytes.length
                    + " is not " + width + "×" + height + " floats");
        }
        FloatBuffer reference = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();

        double[] mine = new double[width * height];
        double[] raw = new double[width * height];
        int index = 0;
        for (int y = 0; y < height; y++) {
            double lat = 90.0 - (y + 0.5) / height * 180.0;
            for (int x = 0; x < width; x++) {
                double lon = (x + 0.5) / width * 360.0 - 180.0;
                raw[index] = layout.rawCrustAt(lon, lat);
                mine[index++] = layout.crustAt(lon, lat);
            }
        }
        // Dump the raw field so a Python side can invert the reference's calibration and see
        // whether the difference is a constant shift or a structural mismatch.
        Path directory = Path.of("build", "v2-preview").resolve(output);
        Files.createDirectories(directory);
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(
                new java.io.BufferedOutputStream(Files.newOutputStream(
                        directory.resolve("raw.bin"))))) {
            for (double value : raw) out.writeDouble(value);
        }

        double sumAbs = 0.0;
        double maxAbs = 0.0;
        int landReference = 0;
        int landMine = 0;
        int agree = 0;
        int agreeLand = 0;
        for (int i = 0; i < width * height; i++) {
            double referenceValue = reference.get(i);
            double mineValue = mine[i];
            double difference = Math.abs(mineValue - referenceValue);
            sumAbs += difference;
            if (difference > maxAbs) maxAbs = difference;
            boolean referenceLand = referenceValue > 0.5;
            boolean mineLand = mineValue > 0.5;
            if (referenceLand) landReference++;
            if (mineLand) landMine++;
            if (referenceLand == mineLand) agree++;
            if (referenceLand && mineLand) agreeLand++;
        }

        BufferedImage image = new BufferedImage(width * 2 + 8, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, shade(reference.get(y * width + x)));
                image.setRGB(width + 8 + x, y, shade(mine[y * width + x]));
            }
        }
        Files.createDirectories(directory);
        ImageIO.write(image, "png", directory.resolve("parity.png").toFile());

        System.out.printf(Locale.ROOT,
                "MAE=%.4f max=%.4f landRef=%.1f%% landMine=%.1f%% maskAgreement=%.1f%%%n",
                sumAbs / (width * height), maxAbs,
                landReference * 100.0 / (width * height),
                landMine * 100.0 / (width * height),
                agree * 100.0 / (width * height));
        System.out.printf(Locale.ROOT, "cores=%d shift=%.4f output=%s%n",
                layout.coreCount(), layout.shift(), output);
        System.out.print(layout.describeCores());
        System.out.printf(Locale.ROOT, "shared-land cells: %d of %d (%.1f%% of reference land)%n",
                agreeLand, landReference, agreeLand * 100.0 / Math.max(1, landReference));
    }

    /** Same colour language as the reference crust renderer: yellow-green land, blue sea. */
    private static int shade(double value) {
        double t = Math.max(0.0, Math.min(1.0, value));
        int r = (int) (60 + 150 * t);
        int g = (int) (120 + 110 * t);
        int b = (int) (200 - 130 * t);
        return (r << 16) | (g << 8) | b;
    }
}
