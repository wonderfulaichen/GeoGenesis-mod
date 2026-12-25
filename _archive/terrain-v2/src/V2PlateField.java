package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Infinite deterministic plate ownership candidates, with no terrain or crust semantics.
 * With jitter below 0.5, every site's position stays inside its own lattice cell. A site
 * in the query cell is within sqrt(2) spacings; a site three or more cells away on either
 * axis is more than 2 spacings away, so the surrounding 5x5 cells contain the nearest site.
 */
public final class V2PlateField {
    public enum Layout {
        REGULAR,
        JITTERED
    }

    /** Plate motion candidates. Translation is kept as the A/B baseline of the rotation candidate. */
    public enum MotionModel {
        TRANSLATION,
        RIGID_ROTATION
    }

    /**
     * Rotation budget expressed as a fraction of {@code maxSpeed}. The angular velocity is
     * normalised at one lattice spacing: at that distance the rotational speed equals
     * {@code angularFraction * maxSpeed}. A bounded-jitter cell cannot extend beyond about
     * three spacings from its own seed, so no point exceeds roughly
     * {@code (1 + 3 * angularFraction) * maxSpeed}. This is a display-scale choice for the
     * diagnostic stage, not a geological calibration.
     */
    public static final double DEFAULT_ANGULAR_FRACTION = 0.6;
    private static final double ANGULAR_NORMALISATION_SPACINGS = 1.0;

    public record Parameters(Layout layout, double spacingBlocks, double jitterFraction, double maxSpeed) {
        public Parameters {
            if (layout == null || !(spacingBlocks > 0.0) || !Double.isFinite(spacingBlocks)
                    || jitterFraction < 0.0 || jitterFraction >= 0.5 || !Double.isFinite(jitterFraction)
                    || !(maxSpeed > 0.0) || !Double.isFinite(maxSpeed)) {
                throw new IllegalArgumentException("invalid plate candidate parameters");
            }
        }

        public static Parameters regular(double spacingBlocks) {
            return new Parameters(Layout.REGULAR, spacingBlocks, 0.0, 1.0);
        }

        public static Parameters jittered(double spacingBlocks, double jitterFraction) {
            return new Parameters(Layout.JITTERED, spacingBlocks, jitterFraction, 1.0);
        }
    }

    public record Owner(PlateCandidate.Key key, PlateCandidate plate, double distanceSquared) {
    }

    private static final int SEARCH_RADIUS = 2;
    private static final long MAX_EXACT_CELL = 1L << 52;
    private static final long MAX_PREVIEW_CANDIDATES = 1_000_000L;
    private static final double PREVIEW_ENUMERATION_PAD = 3.5;
    private final Parameters parameters;
    private final MotionModel motionModel;
    private final double angularFraction;

    public V2PlateField(Parameters parameters) {
        this(parameters, MotionModel.RIGID_ROTATION, DEFAULT_ANGULAR_FRACTION);
    }

    public V2PlateField(Parameters parameters, MotionModel motionModel, double angularFraction) {
        this.parameters = Objects.requireNonNull(parameters, "parameters");
        this.motionModel = Objects.requireNonNull(motionModel, "motionModel");
        if (!(angularFraction >= 0.0) || !Double.isFinite(angularFraction) || angularFraction > 2.0) {
            throw new IllegalArgumentException("angularFraction must be finite and in [0, 2]");
        }
        this.angularFraction = angularFraction;
    }

    public Parameters parameters() {
        return parameters;
    }

    public MotionModel motionModel() {
        return motionModel;
    }

    public double angularFraction() {
        return angularFraction;
    }

    public static int searchRadiusCells() {
        return SEARCH_RADIUS;
    }

    public Owner sample(long seed, double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
        long baseX = floorCell(xBlocks / parameters.spacingBlocks);
        long baseZ = floorCell(zBlocks / parameters.spacingBlocks);
        PlateCandidate best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (long cz = baseZ - SEARCH_RADIUS; cz <= baseZ + SEARCH_RADIUS; cz++) {
            for (long cx = baseX - SEARCH_RADIUS; cx <= baseX + SEARCH_RADIUS; cx++) {
                PlateCandidate candidate = plate(seed, cx, cz);
                double dx = candidate.seedX() - xBlocks;
                double dz = candidate.seedZ() - zBlocks;
                double distance = dx * dx + dz * dz;
                if (distance < bestDistance || (distance == bestDistance && compare(candidate, best) < 0)) {
                    best = candidate;
                    bestDistance = distance;
                }
            }
        }
        return new Owner(best.key(), best, bestDistance);
    }

    public long ownerId(long seed, double xBlocks, double zBlocks) {
        return sample(seed, xBlocks, zBlocks).plate().id();
    }

    public PlateCandidate plate(long seed, long cellX, long cellZ) {
        double spacing = parameters.spacingBlocks;
        double jitter = parameters.layout == Layout.REGULAR ? 0.0 : parameters.jitterFraction * spacing;
        long cellSeed = mix64(seed ^ mix64(cellX + 0x632be59bd9b4e019L) ^ Long.rotateLeft(mix64(cellZ), 27));
        double offsetX = (unit(cellSeed) * 2.0 - 1.0) * jitter;
        double offsetZ = (unit(mix64(cellSeed + 0x9e3779b97f4a7c15L)) * 2.0 - 1.0) * jitter;
        double velocityAngle = unit(mix64(cellSeed ^ 0x94d049bb133111ebL)) * Math.PI * 2.0;
        double speed = (0.25 + 0.75 * unit(mix64(cellSeed ^ 0xbf58476d1ce4e5b9L))) * parameters.maxSpeed;
        double angularVelocity = 0.0;
        if (motionModel == MotionModel.RIGID_ROTATION && angularFraction > 0.0) {
            double angularSign = unit(mix64(cellSeed ^ 0x94d049bb133111ebL)) * 2.0 - 1.0;
            angularVelocity = angularSign * angularFraction * parameters.maxSpeed
                    / (ANGULAR_NORMALISATION_SPACINGS * spacing);
        }
        return new PlateCandidate(cellId(cellX, cellZ), cellX, cellZ,
                (cellX + 0.5) * spacing + offsetX, (cellZ + 0.5) * spacing + offsetZ,
                Math.cos(velocityAngle) * speed, Math.sin(velocityAngle) * speed, angularVelocity);
    }

    public List<PlateCandidate> platesIntersecting(long seed, double minX, double minZ, double maxX, double maxZ) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || maxX < minX || maxZ < minZ) {
            throw new IllegalArgumentException("invalid bounds");
        }
        double spacing = parameters.spacingBlocks;
        double pad = spacing * PREVIEW_ENUMERATION_PAD;
        long minCellX = floorCell((minX - pad) / spacing);
        long maxCellX = floorCell((maxX + pad) / spacing);
        long minCellZ = floorCell((minZ - pad) / spacing);
        long maxCellZ = floorCell((maxZ + pad) / spacing);
        long columns = maxCellX - minCellX + 1;
        long rows = maxCellZ - minCellZ + 1;
        if (columns <= 0 || rows <= 0 || columns > MAX_PREVIEW_CANDIDATES / rows) {
            throw new IllegalArgumentException("preview bounds enumerate too many plate sites");
        }
        List<PlateCandidate> result = new ArrayList<>((int) (columns * rows));
        for (long cz = minCellZ; cz <= maxCellZ; cz++) {
            for (long cx = minCellX; cx <= maxCellX; cx++) {
                result.add(plate(seed, cx, cz));
            }
        }
        result.sort(Comparator.comparingLong(PlateCandidate::cellX).thenComparingLong(PlateCandidate::cellZ));
        return result;
    }

    public PlateCandidate.Key exhaustiveOwner(long seed, double xBlocks, double zBlocks, int radius) {
        if (radius < SEARCH_RADIUS || radius > 16) {
            throw new IllegalArgumentException("reference search radius must be between 1 and 16");
        }
        long baseX = floorCell(xBlocks / parameters.spacingBlocks);
        long baseZ = floorCell(zBlocks / parameters.spacingBlocks);
        PlateCandidate best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (long cz = baseZ - radius; cz <= baseZ + radius; cz++) {
            for (long cx = baseX - radius; cx <= baseX + radius; cx++) {
                PlateCandidate candidate = plate(seed, cx, cz);
                double dx = candidate.seedX() - xBlocks;
                double dz = candidate.seedZ() - zBlocks;
                double distance = dx * dx + dz * dz;
                if (distance < bestDistance || (distance == bestDistance && compare(candidate, best) < 0)) {
                    best = candidate;
                    bestDistance = distance;
                }
            }
        }
        return best.key();
    }

    public static long cellId(long cellX, long cellZ) {
        return mix64(cellX * 0x9e3779b97f4a7c15L ^ Long.rotateLeft(cellZ * 0xbf58476d1ce4e5b9L, 31));
    }

    static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double unit(long value) {
        return (value >>> 11) * 0x1.0p-53;
    }

    private static long floorCell(double value) {
        if (!Double.isFinite(value) || value < -MAX_EXACT_CELL + SEARCH_RADIUS + 2
                || value > MAX_EXACT_CELL - SEARCH_RADIUS - 2) {
            throw new IllegalArgumentException("coordinate exceeds exact cell range");
        }
        return (long) Math.floor(value);
    }

    private static int compare(PlateCandidate left, PlateCandidate right) {
        if (right == null) {
            return -1;
        }
        int x = Long.compare(left.cellX(), right.cellX());
        return x != 0 ? x : Long.compare(left.cellZ(), right.cellZ());
    }
}
