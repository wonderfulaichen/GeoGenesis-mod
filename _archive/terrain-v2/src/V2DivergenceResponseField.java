package com.geogenesis.worldgen.terrain.v2;

import java.util.List;
import java.util.Objects;

/** Pure-Java continental-rift and ocean-ridge height-response candidates. */
public final class V2DivergenceResponseField {
    public record Parameters(double reachFraction, double endpointTaperFraction,
                             double riftHalfWidthFraction, double riftShoulderOffsetFraction,
                             double riftShoulderHalfWidthFraction, double ridgeHalfWidthFraction,
                             double ridgeAxialHalfWidthFraction, double maxRiftValleyE,
                             double maxRiftShoulderE, double maxRidgeSwellE,
                             double maxRidgeAxialE) {
        public Parameters {
            double[] positive = {reachFraction, endpointTaperFraction, riftHalfWidthFraction,
                    riftShoulderOffsetFraction, riftShoulderHalfWidthFraction, ridgeHalfWidthFraction,
                    ridgeAxialHalfWidthFraction, maxRiftValleyE, maxRiftShoulderE,
                    maxRidgeSwellE, maxRidgeAxialE};
            for (double value : positive) {
                if (!(value > 0.0) || !Double.isFinite(value)) {
                    throw new IllegalArgumentException("divergence parameters must be finite and positive");
                }
            }
            if (ridgeAxialHalfWidthFraction >= ridgeHalfWidthFraction
                    || reachFraction <= Math.max(riftShoulderOffsetFraction + riftShoulderHalfWidthFraction,
                    ridgeHalfWidthFraction)) {
                throw new IllegalArgumentException("divergence feature widths exceed or overlap their valid reach");
            }
        }
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            0.42, 0.12, 0.055, 0.105, 0.075, 0.36, 0.055,
            0.045, 0.018, 0.075, 0.035);

    public record Sample(double riftModeWeight, double ridgeModeWeight,
                         double mixedDivergenceModeWeight, double riftValleyE,
                         double riftShoulderE, double ridgeSwellE, double ridgeAxialE,
                         double riftE, double ridgeE, double divergenceE,
                         double spatialSupport, double riftResponseSupport,
                         double ridgeResponseSupport, double nearestDistanceBlocks,
                         int edgeCount) {
    }

    public record EdgeContribution(BoundaryKinematics.KinematicEdge edge, double spatialWeight,
                                   double endpointTaper, V2BoundaryModeAllocator.Weights modeWeights,
                                   double riftModeWeight, double ridgeModeWeight,
                                   double mixedDivergenceModeWeight, double riftValleyE,
                                   double riftShoulderE, double ridgeSwellE, double ridgeAxialE) {
        public double riftE() {
            return riftValleyE + riftShoulderE;
        }

        public double ridgeE() {
            return ridgeSwellE + ridgeAxialE;
        }

        public double divergenceE() {
            return riftE() + ridgeE();
        }
    }

    public record DiagnosticSample(Sample sample, List<EdgeContribution> edgeContributions) {
        public DiagnosticSample {
            edgeContributions = List.copyOf(edgeContributions);
        }
    }

    private final V2PlateField plates;
    private final V2PlateCrustField plateCrust;
    private final Parameters parameters;

    public V2DivergenceResponseField(V2PlateField plates, V2PlateCrustField plateCrust) {
        this(plates, plateCrust, DEFAULT_PARAMETERS);
    }

    public V2DivergenceResponseField(V2PlateField plates, V2PlateCrustField plateCrust,
                                     Parameters parameters) {
        this.plates = Objects.requireNonNull(plates, "plates");
        this.plateCrust = Objects.requireNonNull(plateCrust, "plateCrust");
        this.parameters = Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public V2PlateField plateField() {
        return plates;
    }

    public V2PlateCrustField plateCrustField() {
        return plateCrust;
    }

    public Prepared prepare(long seed, double minX, double minZ, double maxX, double maxZ) {
        validateBounds(minX, minZ, maxX, maxZ);
        double spacing = plates.parameters().spacingBlocks();
        double reach = spacing * parameters.reachFraction();
        double edgeBound = spacing * 2.0 * Math.sqrt(2.0) * (0.5 + plates.parameters().jitterFraction());
        double margin = reach + edgeBound + Math.ulp(spacing * 16.0) * 8.0;
        PlateEdgeSet edgeSet = V2PlateTopology.edges(plates, seed, minX, minZ, maxX, maxZ, margin);
        BoundaryKinematics.Prepared kinematics = BoundaryKinematics.prepare(plates, seed, edgeSet, reach);
        V2BoundaryModeAllocator.Prepared modes = V2BoundaryModeAllocator.prepare(seed,
                kinematics.edges(), plateCrust);
        return new Prepared(minX, minZ, maxX, maxZ, kinematics, modes, parameters,
                spacing, edgeSet.openPairs(), edgeSet.ambiguousPairs());
    }

    private static void validateBounds(double minX, double minZ, double maxX, double maxZ) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX)
                || !Double.isFinite(maxZ) || maxX < minX || maxZ < minZ) {
            throw new IllegalArgumentException("invalid divergence-response bounds");
        }
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double smootherstep01(double value) {
        double t = clamp01(value);
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double compactBell(double distance, double halfWidth) {
        double t = Math.abs(distance) / halfWidth;
        return t >= 1.0 ? 0.0 : 1.0 - smootherstep01(t);
    }

    public static final class Prepared {
        private final double minX;
        private final double minZ;
        private final double maxX;
        private final double maxZ;
        private final BoundaryKinematics.Prepared kinematics;
        private final V2BoundaryModeAllocator.Prepared modes;
        private final Parameters parameters;
        private final double spacing;
        private final int openPairs;
        private final int ambiguousPairs;

        private Prepared(double minX, double minZ, double maxX, double maxZ,
                         BoundaryKinematics.Prepared kinematics, V2BoundaryModeAllocator.Prepared modes,
                         Parameters parameters, double spacing, int openPairs, int ambiguousPairs) {
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.kinematics = kinematics;
            this.modes = modes;
            this.parameters = parameters;
            this.spacing = spacing;
            this.openPairs = openPairs;
            this.ambiguousPairs = ambiguousPairs;
        }

        public List<BoundaryKinematics.KinematicEdge> edges() {
            return kinematics.edges();
        }

        public int openPairs() {
            return openPairs;
        }

        public int ambiguousPairs() {
            return ambiguousPairs;
        }

        public V2BoundaryModeAllocator.Weights modeWeights(BoundaryKinematics.KinematicEdge edge,
                                                            double normalRate, double signedShear) {
            return modes.weights(edge, normalRate, signedShear,
                    V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE);
        }

        public DiagnosticSample diagnosticSample(double xBlocks, double zBlocks) {
            Totals totals = collectTotals(xBlocks, zBlocks, true);
            return new DiagnosticSample(totals.finish(parameters), totals.edgeContributions(parameters));
        }

        public Sample sample(double xBlocks, double zBlocks) {
            return collectTotals(xBlocks, zBlocks, false).finish(parameters);
        }

        private Totals collectTotals(double xBlocks, double zBlocks, boolean captureEdges) {
            validateSample(xBlocks, zBlocks);
            Totals totals = new Totals(captureEdges);
            kinematics.forEachContribution(xBlocks, zBlocks,
                    (edge, qx, qz, distance, spatialWeight, normalRate, signedShear) -> {
                        V2BoundaryModeAllocator.Weights edgeModes = modes.weights(edge, normalRate,
                                signedShear, V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE);
                        double signedDistance = ((xBlocks - qx) * edge.geometry().normalX()
                                + (zBlocks - qz) * edge.geometry().normalZ()) / spacing;
                        double taper = endpointTaper(edge.geometry(), qx, qz);
                        totals.add(edge, spatialWeight, taper, signedDistance, edgeModes, distance, parameters);
                    });
            return totals;
        }

        private double endpointTaper(PlateEdge edge, double qx, double qz) {
            double endpointDistance = Math.min(Math.hypot(qx - edge.x1(), qz - edge.z1()),
                    Math.hypot(edge.x2() - qx, edge.z2() - qz));
            return smootherstep01(endpointDistance / (parameters.endpointTaperFraction() * spacing));
        }

        private void validateSample(double x, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(z)
                    || x < minX || x > maxX || z < minZ || z > maxZ) {
                throw new IllegalArgumentException("sample is outside the prepared divergence window");
            }
        }
    }

    private static final class Totals {
        private final java.util.ArrayList<EdgeBase> contributions;
        private double weightSum;
        private double maxWeight;
        private double riftResponseWeightSum;
        private double maxRiftResponseWeight;
        private double ridgeResponseWeightSum;
        private double maxRidgeResponseWeight;
        private double riftMode;
        private double ridgeMode;
        private double mixedMode;
        private double weightedRiftValley;
        private double weightedRiftShoulder;
        private double weightedRidgeSwell;
        private double weightedRidgeAxial;
        private double nearestDistance = Double.POSITIVE_INFINITY;
        private int edgeCount;

        private Totals(boolean captureEdges) {
            contributions = captureEdges ? new java.util.ArrayList<>() : null;
        }

        private void add(BoundaryKinematics.KinematicEdge edge, double weight, double taper,
                         double signedDistance, V2BoundaryModeAllocator.Weights modes, double distance,
                         Parameters p) {
            double riftResponseWeight = weight * modes.continentalRift();
            double ridgeResponseWeight = weight * modes.oceanRidge();
            double riftValleyShape = taper * compactBell(signedDistance, p.riftHalfWidthFraction());
            double riftShoulderShape = taper * (compactBell(signedDistance - p.riftShoulderOffsetFraction(),
                    p.riftShoulderHalfWidthFraction()) + compactBell(signedDistance + p.riftShoulderOffsetFraction(),
                    p.riftShoulderHalfWidthFraction()));
            double ridgeSwellShape = taper * compactBell(signedDistance, p.ridgeHalfWidthFraction());
            double ridgeAxialShape = taper * compactBell(signedDistance, p.ridgeAxialHalfWidthFraction());
            weightSum += weight;
            maxWeight = Math.max(maxWeight, weight);
            riftMode += weight * modes.continentalRift();
            ridgeMode += weight * modes.oceanRidge();
            mixedMode += weight * modes.mixedDivergence();
            riftResponseWeightSum += riftResponseWeight;
            maxRiftResponseWeight = Math.max(maxRiftResponseWeight, riftResponseWeight);
            ridgeResponseWeightSum += ridgeResponseWeight;
            maxRidgeResponseWeight = Math.max(maxRidgeResponseWeight, ridgeResponseWeight);
            weightedRiftValley += riftResponseWeight * riftValleyShape;
            weightedRiftShoulder += riftResponseWeight * riftShoulderShape;
            weightedRidgeSwell += ridgeResponseWeight * ridgeSwellShape;
            weightedRidgeAxial += ridgeResponseWeight * ridgeAxialShape;
            if (contributions != null) contributions.add(new EdgeBase(edge, weight, taper, modes,
                    riftResponseWeight, ridgeResponseWeight, riftValleyShape, riftShoulderShape,
                    ridgeSwellShape, ridgeAxialShape));
            nearestDistance = Math.min(nearestDistance, distance);
            edgeCount++;
        }

        private Sample finish(Parameters p) {
            if (!(weightSum > 0.0)) return empty();
            double support = maxWeight;
            double riftSupport = Math.min(support, maxRiftResponseWeight);
            double ridgeSupport = Math.min(support, maxRidgeResponseWeight);
            double riftScale = riftResponseWeightSum > 0.0 ? riftSupport / riftResponseWeightSum : 0.0;
            double ridgeScale = ridgeResponseWeightSum > 0.0 ? ridgeSupport / ridgeResponseWeightSum : 0.0;
            double valley = -p.maxRiftValleyE() * weightedRiftValley * riftScale;
            double shoulder = p.maxRiftShoulderE() * weightedRiftShoulder * riftScale;
            double swell = p.maxRidgeSwellE() * weightedRidgeSwell * ridgeScale;
            double axial = -p.maxRidgeAxialE() * weightedRidgeAxial * ridgeScale;
            return new Sample(riftMode / weightSum * support, ridgeMode / weightSum * support,
                    mixedMode / weightSum * support, valley, shoulder, swell, axial,
                    valley + shoulder, swell + axial, valley + shoulder + swell + axial,
                    support, riftSupport, ridgeSupport, nearestDistance, edgeCount);
        }

        private List<EdgeContribution> edgeContributions(Parameters p) {
            if (contributions == null) throw new IllegalStateException("edge capture is disabled");
            if (!(weightSum > 0.0)) return List.of();
            double riftSupport = Math.min(maxWeight, maxRiftResponseWeight);
            double ridgeSupport = Math.min(maxWeight, maxRidgeResponseWeight);
            double modeScale = maxWeight / weightSum;
            return contributions.stream().map(item -> {
                double riftScale = riftResponseWeightSum > 0.0
                        ? item.riftResponseWeight() / riftResponseWeightSum * riftSupport : 0.0;
                double ridgeScale = ridgeResponseWeightSum > 0.0
                        ? item.ridgeResponseWeight() / ridgeResponseWeightSum * ridgeSupport : 0.0;
                return new EdgeContribution(item.edge(), item.weight(), item.taper(), item.modes(),
                        item.weight() * modeScale * item.modes().continentalRift(),
                        item.weight() * modeScale * item.modes().oceanRidge(),
                        item.weight() * modeScale * item.modes().mixedDivergence(),
                        -p.maxRiftValleyE() * riftScale * item.riftValleyShape(),
                        p.maxRiftShoulderE() * riftScale * item.riftShoulderShape(),
                        p.maxRidgeSwellE() * ridgeScale * item.ridgeSwellShape(),
                        -p.maxRidgeAxialE() * ridgeScale * item.ridgeAxialShape());
            }).toList();
        }

        private static Sample empty() {
            return new Sample(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    0.0, 0.0, 0.0, Double.POSITIVE_INFINITY, 0);
        }

        private record EdgeBase(BoundaryKinematics.KinematicEdge edge, double weight, double taper,
                                V2BoundaryModeAllocator.Weights modes, double riftResponseWeight,
                                double ridgeResponseWeight, double riftValleyShape,
                                double riftShoulderShape, double ridgeSwellShape,
                                double ridgeAxialShape) {
        }
    }
}
