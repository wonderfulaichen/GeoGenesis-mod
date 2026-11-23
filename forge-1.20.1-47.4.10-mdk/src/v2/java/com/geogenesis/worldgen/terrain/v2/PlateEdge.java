package com.geogenesis.worldgen.terrain.v2;

/**
 * One complete Voronoi edge shared by two plates.
 *
 * <p>The normal points from the {@link PlatePair#low()} seed toward the {@link PlatePair#high()}
 * seed, matching the production convention {@code n = normalize(seedHigh - seedLow)}. The
 * boundary closing rate is therefore {@code (vLow - vHigh) · n}; positive means convergence.
 * Endpoints are lexicographically ordered so the edge is stable across enumeration order.</p>
 */
public record PlateEdge(PlatePair pair, double x1, double z1, double x2, double z2,
                        double normalX, double normalZ) {
    public PlateEdge {
        if (pair == null) throw new IllegalArgumentException("pair is required");
        if (!Double.isFinite(x1) || !Double.isFinite(z1) || !Double.isFinite(x2) || !Double.isFinite(z2)
                || !Double.isFinite(normalX) || !Double.isFinite(normalZ)) {
            throw new IllegalArgumentException("edge coordinates and normal must be finite");
        }
        double normalLength = Math.hypot(normalX, normalZ);
        if (Math.abs(normalLength - 1.0) > 1.0e-9) throw new IllegalArgumentException("edge normal must be unit length");
    }

    public double lengthBlocks() {
        return Math.hypot(x2 - x1, z2 - z1);
    }

    public double midpointX() {
        return (x1 + x2) * 0.5;
    }

    public double midpointZ() {
        return (z1 + z2) * 0.5;
    }

    public double directionX() {
        double length = lengthBlocks();
        return length == 0.0 ? 0.0 : (x2 - x1) / length;
    }

    public double directionZ() {
        double length = lengthBlocks();
        return length == 0.0 ? 0.0 : (z2 - z1) / length;
    }
}
