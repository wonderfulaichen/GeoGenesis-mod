package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Boundary-relative motion decomposition on exact Voronoi edges.
 *
 * <p>Convention: for a {@link PlatePair}, {@code n} points from the low-key seed to the
 * high-key seed, and {@code vrel = vLow - vHigh}. The closing rate is
 * {@code vrel · n}: positive means convergence, negative means divergence. The signed
 * shear is {@code vrel · t} with {@code t = (-nz, nx)}. Swapping the pair leaves the
 * closing rate and the shear magnitude unchanged, so the result does not depend on
 * enumeration order.</p>
 *
 * <p>Per-point values are a compact-support weighted average over the real edges near the
 * point. Each edge contributes the components evaluated at the closest point on that edge,
 * so rigid rotation makes the components vary along strike without a per-pixel nearest-pair
 * switch. At a triple junction all three edges contribute independently; no plate is dropped.</p>
 */
public final class BoundaryKinematics {
    public static final double DEFAULT_REACH_FRACTION = 0.5;
    private static final int MAX_BUCKETS_PER_EDGE = 4096;

    private BoundaryKinematics() {
    }

    public record Components(double normalRate, double signedShear,
                             double relativeX, double relativeZ,
                             double normalX, double normalZ) {
        public double shear() {
            return Math.abs(signedShear);
        }

        public double relativeSpeed() {
            return Math.hypot(relativeX, relativeZ);
        }

        /** Diagnostic letter only; never use this discrete label to synthesize terrain. */
        public char letter() {
            return shear() > Math.abs(normalRate) ? 'T' : (normalRate >= 0.0 ? 'C' : 'D');
        }
    }

    /** A weighted boundary sample. {@code support == 0} means no edge was within reach. */
    public record Sample(double normalRate, double signedShear, double support, double nearestDistance,
                         double weightedNormalRate, double weightedSignedShear) {
        public boolean present() {
            return support > 0.0;
        }

        public double shear() {
            return Math.abs(signedShear);
        }

        public char letter() {
            return shear() > Math.abs(normalRate) ? 'T' : (normalRate >= 0.0 ? 'C' : 'D');
        }
    }

    private static final Sample EMPTY = new Sample(0.0, 0.0, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0);

    @FunctionalInterface
    public interface ContributionConsumer {
        void accept(KinematicEdge edge, double closestX, double closestZ, double distance,
                    double spatialWeight, double normalRate, double signedShear);
    }

    public record KinematicEdge(PlateEdge geometry, PlateCandidate low, PlateCandidate high) {
        public Components componentsAt(double fraction) {
            if (!(fraction >= 0.0) || fraction > 1.0) throw new IllegalArgumentException("fraction must be in [0, 1]");
            double x = geometry.x1() + (geometry.x2() - geometry.x1()) * fraction;
            double z = geometry.z1() + (geometry.z2() - geometry.z1()) * fraction;
            return decompose(low.velocityXAt(x, z), low.velocityZAt(x, z),
                    high.velocityXAt(x, z), high.velocityZAt(x, z),
                    geometry.normalX(), geometry.normalZ());
        }
    }

    public static Components decompose(double vax, double vaz, double vbx, double vbz,
                                       double nx, double nz) {
        double normalLength = Math.hypot(nx, nz);
        if (!(normalLength > 0.0) || !Double.isFinite(normalLength)) {
            throw new IllegalArgumentException("normal must be finite and non-zero");
        }
        nx /= normalLength;
        nz /= normalLength;
        double relativeX = vax - vbx;
        double relativeZ = vaz - vbz;
        double normalRate = relativeX * nx + relativeZ * nz;
        double tangentX = -nz;
        double tangentZ = nx;
        double signedShear = relativeX * tangentX + relativeZ * tangentZ;
        return new Components(normalRate, signedShear, relativeX, relativeZ, nx, nz);
    }

    public static Prepared prepare(V2PlateField field, long seed, PlateEdgeSet edgeSet, double reachBlocks) {
        if (!(reachBlocks > 0.0) || !Double.isFinite(reachBlocks)) {
            throw new IllegalArgumentException("reachBlocks must be finite and positive");
        }
        List<KinematicEdge> edges = new ArrayList<>(edgeSet.edges().size());
        for (PlateEdge edge : edgeSet.edges()) {
            PlateCandidate low = field.plate(seed, edge.pair().low().cellX(), edge.pair().low().cellZ());
            PlateCandidate high = field.plate(seed, edge.pair().high().cellX(), edge.pair().high().cellZ());
            edges.add(new KinematicEdge(edge, low, high));
        }
        return new Prepared(edges, reachBlocks);
    }

    /** Immutable edge set with a compact-support spatial bucket index for per-pixel sampling. */
    public static final class Prepared {
        private final List<KinematicEdge> edges;
        private final double reachBlocks;
        private final Map<BucketKey, List<Integer>> buckets = new HashMap<>();

        private Prepared(List<KinematicEdge> edges, double reachBlocks) {
            this.edges = edges.stream()
                    .sorted(Comparator.comparing(edge -> edge.geometry().pair(), PlatePair.order()))
                    .toList();
            this.reachBlocks = reachBlocks;
            for (int index = 0; index < this.edges.size(); index++) indexEdge(index);
        }

        public List<KinematicEdge> edges() {
            return edges;
        }

        public double reachBlocks() {
            return reachBlocks;
        }

        private void indexEdge(int index) {
            PlateEdge edge = edges.get(index).geometry();
            double minX = Math.min(edge.x1(), edge.x2()) - reachBlocks;
            double maxX = Math.max(edge.x1(), edge.x2()) + reachBlocks;
            double minZ = Math.min(edge.z1(), edge.z2()) - reachBlocks;
            double maxZ = Math.max(edge.z1(), edge.z2()) + reachBlocks;
            long bucketMinX = bucket(minX);
            long bucketMaxX = bucket(maxX);
            long bucketMinZ = bucket(minZ);
            long bucketMaxZ = bucket(maxZ);
            long columns = bucketMaxX - bucketMinX + 1;
            long rows = bucketMaxZ - bucketMinZ + 1;
            if (columns <= 0 || rows <= 0 || columns > MAX_BUCKETS_PER_EDGE / rows) {
                throw new IllegalStateException("Voronoi edge is too long for the boundary bucket index");
            }
            for (long bz = bucketMinZ; bz <= bucketMaxZ; bz++) {
                for (long bx = bucketMinX; bx <= bucketMaxX; bx++) {
                    buckets.computeIfAbsent(new BucketKey(bx, bz), ignored -> new ArrayList<>()).add(index);
                }
            }
        }

        public Sample sample(double xBlocks, double zBlocks) {
            if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
                throw new IllegalArgumentException("sample coordinates must be finite");
            }
            List<Integer> candidates = buckets.get(new BucketKey(bucket(xBlocks), bucket(zBlocks)));
            if (candidates == null || candidates.isEmpty()) return EMPTY;
            double reachSquared = reachBlocks * reachBlocks;
            double sumRate = 0.0;
            double sumShear = 0.0;
            double sumWeight = 0.0;
            double nearestDistance = Double.POSITIVE_INFINITY;
            for (int candidate : candidates) {
                KinematicEdge edge = edges.get(candidate);
                PlateEdge geometry = edge.geometry();
                double fraction = segmentFraction(geometry, xBlocks, zBlocks);
                double qx = geometry.x1() + (geometry.x2() - geometry.x1()) * fraction;
                double qz = geometry.z1() + (geometry.z2() - geometry.z1()) * fraction;
                double dx = xBlocks - qx;
                double dz = zBlocks - qz;
                double distanceSquared = dx * dx + dz * dz;
                if (distanceSquared > reachSquared) continue;
                double distance = Math.sqrt(distanceSquared);
                double t = 1.0 - distance / reachBlocks;
                double weight = t * t * (3.0 - 2.0 * t);
                Components components = decompose(edge.low().velocityXAt(qx, qz), edge.low().velocityZAt(qx, qz),
                        edge.high().velocityXAt(qx, qz), edge.high().velocityZAt(qx, qz),
                        geometry.normalX(), geometry.normalZ());
                sumRate += weight * components.normalRate();
                sumShear += weight * components.signedShear();
                sumWeight += weight;
                nearestDistance = Math.min(nearestDistance, distance);
            }
            if (!(sumWeight > 0.0)) return EMPTY;
            double support = -Math.expm1(-sumWeight);
            return new Sample(sumRate / sumWeight, sumShear / sumWeight, support, nearestDistance,
                    sumRate / sumWeight * support, sumShear / sumWeight * support);
        }

        public void forEachContribution(double xBlocks, double zBlocks, ContributionConsumer consumer) {
            if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
                throw new IllegalArgumentException("sample coordinates must be finite");
            }
            java.util.Objects.requireNonNull(consumer, "consumer");
            List<Integer> candidates = buckets.get(new BucketKey(bucket(xBlocks), bucket(zBlocks)));
            if (candidates == null || candidates.isEmpty()) return;
            double reachSquared = reachBlocks * reachBlocks;
            for (int candidate : candidates) {
                KinematicEdge edge = edges.get(candidate);
                PlateEdge geometry = edge.geometry();
                double fraction = segmentFraction(geometry, xBlocks, zBlocks);
                double qx = geometry.x1() + (geometry.x2() - geometry.x1()) * fraction;
                double qz = geometry.z1() + (geometry.z2() - geometry.z1()) * fraction;
                double dx = xBlocks - qx;
                double dz = zBlocks - qz;
                double distanceSquared = dx * dx + dz * dz;
                if (distanceSquared > reachSquared) continue;
                double distance = Math.sqrt(distanceSquared);
                double t = 1.0 - distance / reachBlocks;
                double weight = t * t * (3.0 - 2.0 * t);
                double relativeX = edge.low().velocityXAt(qx, qz) - edge.high().velocityXAt(qx, qz);
                double relativeZ = edge.low().velocityZAt(qx, qz) - edge.high().velocityZAt(qx, qz);
                double normalRate = relativeX * geometry.normalX() + relativeZ * geometry.normalZ();
                double signedShear = -relativeX * geometry.normalZ() + relativeZ * geometry.normalX();
                consumer.accept(edge, qx, qz, distance, weight, normalRate, signedShear);
            }
        }

        private double segmentFraction(PlateEdge edge, double x, double z) {
            double dx = edge.x2() - edge.x1();
            double dz = edge.z2() - edge.z1();
            double lengthSquared = dx * dx + dz * dz;
            if (lengthSquared <= 0.0) return 0.0;
            double t = ((x - edge.x1()) * dx + (z - edge.z1()) * dz) / lengthSquared;
            return Math.max(0.0, Math.min(1.0, t));
        }

        private long bucket(double value) {
            return (long) Math.floor(value / reachBlocks);
        }
    }

    private record BucketKey(long x, long z) {
    }
}
