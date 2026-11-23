package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

final class V2PreviewOutput {
    private static final Path ROOT = Path.of("build", "v2-preview").toAbsolutePath().normalize();

    private V2PreviewOutput() {
    }

    static Path resolvePng(Path relativePath) {
        if (relativePath.isAbsolute()) {
            throw new IllegalArgumentException("output must be relative to build/v2-preview");
        }
        Path output = ROOT.resolve(relativePath).normalize();
        if (!output.startsWith(ROOT) || output.equals(ROOT) || output.getFileName() == null
                || !output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png")) {
            throw new IllegalArgumentException("output must be a .png path inside build/v2-preview");
        }
        return output;
    }

    static Path write(Path output, BufferedImage image, String metadata) throws IOException {
        Path checkedOutput = output.toAbsolutePath().normalize();
        if (!checkedOutput.startsWith(ROOT)) {
            throw new IllegalArgumentException("output must be inside build/v2-preview");
        }
        Files.createDirectories(ROOT);
        Path realRoot = ROOT.toRealPath();
        Path parent = checkedOutput.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("output must have a parent directory");
        }
        Files.createDirectories(parent);
        Path realParent = parent.toRealPath();
        if (!realParent.startsWith(realRoot)) {
            throw new IllegalArgumentException("output resolves outside build/v2-preview");
        }
        checkedOutput = realParent.resolve(checkedOutput.getFileName());
        Path metadataPath = checkedOutput.resolveSibling(stripExtension(checkedOutput.getFileName().toString()) + ".json");
        if (Files.isSymbolicLink(checkedOutput) || Files.isSymbolicLink(metadataPath)) {
            throw new IllegalArgumentException("symbolic-link outputs are not allowed");
        }
        if (!ImageIO.write(image, "png", checkedOutput.toFile())) {
            throw new IOException("No PNG writer is available");
        }
        Files.writeString(metadataPath, metadata, StandardCharsets.UTF_8);
        return checkedOutput;
    }

    static Path writeText(Path relativePath, String content) throws IOException {
        if (relativePath.isAbsolute()) {
            throw new IllegalArgumentException("text output must be relative to build/v2-preview");
        }
        Path output = ROOT.resolve(relativePath).normalize();
        if (!output.startsWith(ROOT) || output.equals(ROOT)) {
            throw new IllegalArgumentException("text output must be inside build/v2-preview");
        }
        Files.createDirectories(ROOT);
        Path realRoot = ROOT.toRealPath();
        Path parent = output.getParent();
        Files.createDirectories(parent);
        Path realParent = parent.toRealPath();
        if (!realParent.startsWith(realRoot)) {
            throw new IllegalArgumentException("text output resolves outside build/v2-preview");
        }
        output = realParent.resolve(output.getFileName());
        if (Files.isSymbolicLink(output)) {
            throw new IllegalArgumentException("symbolic-link outputs are not allowed");
        }
        Files.writeString(output, content, StandardCharsets.UTF_8);
        return output;
    }

    static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }
}
