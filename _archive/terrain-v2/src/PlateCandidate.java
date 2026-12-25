package com.geogenesis.worldgen.terrain.v2;

/**
 * One deterministic plate seed and its rigid-motion parameters.
 *
 * <p>The motion is a plane rigid motion expressed around the site:
 * {@code v(q) = (velocityX, velocityZ) + angularVelocity * perp(q - seed)}.
 * {@code angularVelocity == 0} means the plate is a pure translation candidate; a non-zero
 * value lets the relative velocity vary along a shared boundary while staying strain-free
 * inside the plate. The angular velocity is display/diagnostic data only; it does not
 * create terrain height.</p>
 */
public record PlateCandidate(long id, long cellX, long cellZ, double seedX, double seedZ,
                             double velocityX, double velocityZ, double angularVelocity) {
    public Key key() {
        return new Key(cellX, cellZ);
    }

    public double velocityXAt(double xBlocks, double zBlocks) {
        return velocityX - angularVelocity * (zBlocks - seedZ);
    }

    public double velocityZAt(double xBlocks, double zBlocks) {
        return velocityZ + angularVelocity * (xBlocks - seedX);
    }

    public double speedAt(double xBlocks, double zBlocks) {
        return Math.hypot(velocityXAt(xBlocks, zBlocks), velocityZAt(xBlocks, zBlocks));
    }

    public record Key(long cellX, long cellZ) {
    }
}
