package com.geogenesis.worldgen.terrain.v2;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Allocates one bounded kinematic budget across plate-boundary response modes. */
public final class V2BoundaryModeAllocator {
    public static final double DEFAULT_REFERENCE_RATE = 0.85;

    public record Weights(double collision, double subduction, double oceanOceanConvergence,
                          double continentalRift, double oceanRidge, double mixedDivergence,
                          double transform) {
        public double total() {
            return collision + subduction + oceanOceanConvergence + continentalRift
                    + oceanRidge + mixedDivergence + transform;
        }
    }

    private V2BoundaryModeAllocator() {
    }

    public static Prepared prepare(long seed, List<BoundaryKinematics.KinematicEdge> edges,
                                   V2PlateCrustField crust) {
        Objects.requireNonNull(edges, "edges");
        Objects.requireNonNull(crust, "crust");
        Map<PlatePair, PairCrust> pairCrust = new HashMap<>();
        for (BoundaryKinematics.KinematicEdge edge : edges) {
            pairCrust.computeIfAbsent(edge.geometry().pair(), ignored -> new PairCrust(
                    crust.plateSample(seed, edge.low()), crust.plateSample(seed, edge.high())));
        }
        return new Prepared(Map.copyOf(pairCrust));
    }

    public static Weights allocate(double normalRate, double signedShear,
                                   boolean lowContinental, boolean highContinental,
                                   double referenceRate) {
        if (!Double.isFinite(normalRate) || !Double.isFinite(signedShear)
                || !(referenceRate > 0.0) || !Double.isFinite(referenceRate)) {
            throw new IllegalArgumentException("mode inputs must be finite and referenceRate positive");
        }
        double normal = Math.abs(normalRate);
        double shear = Math.abs(signedShear);
        double magnitude = normal + shear;
        if (!(magnitude > 0.0)) return empty();

        double budget = clamp01(magnitude / referenceRate);
        double normalBudget = budget * normal / magnitude;
        double transform = budget * shear / magnitude;
        double collision = 0.0;
        double subduction = 0.0;
        double oceanOcean = 0.0;
        double rift = 0.0;
        double ridge = 0.0;
        double mixedDivergence = 0.0;

        if (normalRate > 0.0) {
            if (lowContinental && highContinental) collision = normalBudget;
            else if (lowContinental != highContinental) subduction = normalBudget;
            else oceanOcean = normalBudget;
        } else if (normalRate < 0.0) {
            if (lowContinental && highContinental) rift = normalBudget;
            else if (!lowContinental && !highContinental) ridge = normalBudget;
            else mixedDivergence = normalBudget;
        }
        return new Weights(collision, subduction, oceanOcean, rift, ridge, mixedDivergence, transform);
    }

    private static Weights empty() {
        return new Weights(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    public static final class Prepared {
        private final Map<PlatePair, PairCrust> pairCrust;

        private Prepared(Map<PlatePair, PairCrust> pairCrust) {
            this.pairCrust = pairCrust;
        }

        public Weights weights(BoundaryKinematics.KinematicEdge edge, double normalRate,
                               double signedShear, double referenceRate) {
            PairCrust pair = pair(edge);
            return allocate(normalRate, signedShear, pair.low().continental(),
                    pair.high().continental(), referenceRate);
        }

        public V2PlateCrustField.Sample low(BoundaryKinematics.KinematicEdge edge) {
            return pair(edge).low();
        }

        public V2PlateCrustField.Sample high(BoundaryKinematics.KinematicEdge edge) {
            return pair(edge).high();
        }

        private PairCrust pair(BoundaryKinematics.KinematicEdge edge) {
            PairCrust pair = pairCrust.get(edge.geometry().pair());
            if (pair == null) throw new IllegalArgumentException("edge is outside prepared mode index");
            return pair;
        }
    }

    private record PairCrust(V2PlateCrustField.Sample low, V2PlateCrustField.Sample high) {
    }
}
