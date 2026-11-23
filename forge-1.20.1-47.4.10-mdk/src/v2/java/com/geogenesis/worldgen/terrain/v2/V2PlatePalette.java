package com.geogenesis.worldgen.terrain.v2;

/**
 * Categorical plate colours chosen so that two nearby owners never share a colour.
 *
 * <p>The index is {@code (cellX mod 4) + 4 * (cellZ mod 3)} into a 12-colour palette. For any
 * lattice offset {@code (dx, dz)} with {@code |dx| <= 2} and {@code |dz| <= 2} other than
 * {@code (0, 0)}, at least one of {@code dx mod 4}, {@code dz mod 3} is non-zero, so adjacent
 * owners always differ. A simple {@code cellX + 2*cellZ} hash would collide at offset
 * {@code (2, -1)}, which bounded jitter can make Voronoi-adjacent.</p>
 */
final class V2PlatePalette {
    static final int BOUNDARY_INK = 0x171A1D;
    private static final int[] COLORS = {
            0xE76F51, 0xF4A261, 0xE9C46A, 0x2A9D8F, 0x457B9D, 0x6D597A,
            0xB56576, 0x8AB17D, 0xE56B6F, 0x5C8374, 0x9C89B8, 0x7F8C8D
    };
    private static final int COLUMNS = 4;
    private static final int ROWS = 3;

    private V2PlatePalette() {
    }

    static int color(PlateCandidate.Key key) {
        int index = Math.floorMod(key.cellX(), COLUMNS) + COLUMNS * Math.floorMod(key.cellZ(), ROWS);
        return COLORS[index];
    }

    static int dim(int rgb, double factor) {
        int r = Math.max(0, Math.min(255, (int) Math.round(((rgb >>> 16) & 0xff) * factor)));
        int g = Math.max(0, Math.min(255, (int) Math.round(((rgb >>> 8) & 0xff) * factor)));
        int b = Math.max(0, Math.min(255, (int) Math.round((rgb & 0xff) * factor)));
        return (r << 16) | (g << 8) | b;
    }

    static int blend(int from, int to, double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        int r = (int) Math.round(((from >>> 16) & 0xff) + (((to >>> 16) & 0xff) - ((from >>> 16) & 0xff)) * clamped);
        int g = (int) Math.round(((from >>> 8) & 0xff) + (((to >>> 8) & 0xff) - ((from >>> 8) & 0xff)) * clamped);
        int b = (int) Math.round((from & 0xff) + ((to & 0xff) - (from & 0xff)) * clamped);
        return (r << 16) | (g << 8) | b;
    }
}
