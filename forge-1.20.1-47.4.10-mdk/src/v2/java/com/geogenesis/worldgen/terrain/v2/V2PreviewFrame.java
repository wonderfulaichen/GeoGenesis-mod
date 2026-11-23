package com.geogenesis.worldgen.terrain.v2;

/**
 * One sampled image window. All preview renderers use this mapping so annotations and
 * sampled pixels cannot drift apart.
 *
 * <p>Pixel centres are the authoritative samples:
 * {@code worldX = originX + (pixelX + 0.5) * blocksPerPixel}. The inverse used for drawing
 * a world point on the image is {@code pixelX = round((worldX - originX) / blocksPerPixel - 0.5)}.</p>
 */
record V2PreviewFrame(double originX, double originZ, int size, double blocksPerPixel) {
    V2PreviewFrame {
        if (!Double.isFinite(originX) || !Double.isFinite(originZ)) throw new IllegalArgumentException("frame origin must be finite");
        if (size <= 0 || size > 4096) throw new IllegalArgumentException("frame size out of range");
        if (!(blocksPerPixel > 0.0) || !Double.isFinite(blocksPerPixel)) throw new IllegalArgumentException("blocksPerPixel must be positive");
    }

    double minX() {
        return originX;
    }

    double minZ() {
        return originZ;
    }

    double maxX() {
        return originX + size * blocksPerPixel;
    }

    double maxZ() {
        return originZ + size * blocksPerPixel;
    }

    double centerX(int pixelX) {
        return originX + (pixelX + 0.5) * blocksPerPixel;
    }

    double centerZ(int pixelZ) {
        return originZ + (pixelZ + 0.5) * blocksPerPixel;
    }

    int pixelX(double worldX) {
        return (int) Math.round(pixelXExact(worldX));
    }

    int pixelZ(double worldZ) {
        return (int) Math.round(pixelZExact(worldZ));
    }

    double pixelXExact(double worldX) {
        return (worldX - originX) / blocksPerPixel - 0.5;
    }

    double pixelZExact(double worldZ) {
        return (worldZ - originZ) / blocksPerPixel - 0.5;
    }

    boolean contains(double worldX, double worldZ) {
        return worldX >= minX() && worldX <= maxX() && worldZ >= minZ() && worldZ <= maxZ();
    }

    int pixelCount() {
        return size * size;
    }

    long index(int pixelX, int pixelZ) {
        return (long) pixelZ * size + pixelX;
    }
}
