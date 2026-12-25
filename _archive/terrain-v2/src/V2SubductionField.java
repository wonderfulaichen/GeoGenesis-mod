package com.geogenesis.worldgen.terrain.v2;

import java.util.List;
import java.util.Objects;

/** Pure-Java oceanic-to-continental subduction response candidate. */
public final class V2SubductionField {
    public record Parameters(double polarityEpsilon, double referenceClosingRate, double trenchOffsetFraction,
                             double trenchHalfWidthFraction, double forearcStartFraction,
                             double forearcEndFraction, double forearcRampFraction,
                             double arcOffsetFraction, double arcHalfWidthFraction,
                             double edgeReachFraction, double endpointTaperFraction,
                             double maxTrenchE, double maxArcE) {
        public Parameters {
            double[] positive = {polarityEpsilon, referenceClosingRate,
                    trenchOffsetFraction, trenchHalfWidthFraction, forearcStartFraction,
                    forearcEndFraction, forearcRampFraction, arcOffsetFraction,
                    arcHalfWidthFraction, edgeReachFraction, endpointTaperFraction, maxTrenchE, maxArcE};
            for (double value : positive) {
                if (!(value > 0.0) || !Double.isFinite(value)) {
                    throw new IllegalArgumentException("subduction parameters must be finite and positive");
                }
            }
            double farthestFeature = Math.max(trenchOffsetFraction + trenchHalfWidthFraction,
                    Math.max(forearcEndFraction, arcOffsetFraction + arcHalfWidthFraction));
            if (forearcEndFraction <= forearcStartFraction + 2.0 * forearcRampFraction
                    || arcOffsetFraction <= forearcStartFraction
                    || edgeReachFraction <= farthestFeature) {
                throw new IllegalArgumentException("subduction features overlap invalidly or exceed edge reach");
            }
        }
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            0.05, 0.85, 0.045, 0.040,
            0.005, 0.12, 0.030, 0.22, 0.13,
            0.80, 0.16, 0.10, 0.14);

    public record Sample(double convergenceDrive, double polarityConfidence,
                         double oceanContinentGate, double lowPlateContinental,
                         double highPlateContinental, double subductionDrive,
                         double trenchE, double forearcWeight, double arcE,
                         double subductionE, double spatialSupport,
                         double collisionModeWeight, double subductionModeWeight,
                         double oceanOceanConvergenceWeight, double continentalRiftWeight,
                         double oceanRidgeWeight, double mixedDivergenceWeight, double transformWeight,
                         double continentwardX, double continentwardZ,
                         double nearestDistanceBlocks, int edgeCount) {
        public boolean present() {
            return spatialSupport > 0.0;
        }
    }

    public record EdgeContribution(BoundaryKinematics.KinematicEdge edge, double spatialWeight,
                                   double endpointTaper, V2BoundaryModeAllocator.Weights modeWeights,
                                   double collisionModeWeight, double subductionModeWeight,
                                   double oceanOceanConvergenceWeight, double continentalRiftWeight,
                                   double oceanRidgeWeight, double mixedDivergenceWeight,
                                   double transformWeight, double subductionDrive,
                                   double trenchE, double forearcWeight, double arcE) {
        public double subductionE() {
            return trenchE + arcE;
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

    public V2SubductionField(V2PlateField plates, V2CrustField crust) {
        this(plates, new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, crust), DEFAULT_PARAMETERS);
    }

    public V2SubductionField(V2PlateField plates, V2CrustField crust, Parameters parameters) {
        this(plates, new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, crust), parameters);
    }

    public V2SubductionField(V2PlateField plates, V2PlateCrustField plateCrust, Parameters parameters) {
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
        double reach = spacing * parameters.edgeReachFraction();
        double edgeBound = spacing * 2.0 * Math.sqrt(2.0) * (0.5 + plates.parameters().jitterFraction());
        double margin = reach + edgeBound + Math.ulp(spacing * 16.0) * 8.0;
        PlateEdgeSet edgeSet = V2PlateTopology.edges(plates, seed, minX, minZ, maxX, maxZ, margin);
        BoundaryKinematics.Prepared kinematics = BoundaryKinematics.prepare(plates, seed, edgeSet, reach);
        V2BoundaryModeAllocator.Prepared modes = V2BoundaryModeAllocator.prepare(seed,
                kinematics.edges(), plateCrust);
        return new Prepared(seed, minX, minZ, maxX, maxZ, kinematics, plateCrust, modes, parameters,
                spacing, edgeSet.openPairs(), edgeSet.ambiguousPairs());
    }

    static double polarity(double highSideContinental, double lowSideContinental, double epsilon) {
        return Math.tanh((highSideContinental - lowSideContinental) / epsilon);
    }

    static double polarityConfidence(double highSideContinental, double lowSideContinental,
                                     double epsilon) {
        double contrast = highSideContinental - lowSideContinental;
        double smoothMagnitude = Math.sqrt(contrast * contrast + epsilon * epsilon) - epsilon;
        return smoothstep(0.0, epsilon, smoothMagnitude);
    }

    static double oceanContinentGate(double highSideContinental, double lowSideContinental,
                                     boolean lowContinental, boolean highContinental) {
        if (lowContinental == highContinental) return 0.0;
        double contrast = Math.abs(highSideContinental - lowSideContinental);
        return smoothstep(0.0, 0.12, contrast);
    }


    private static void validateBounds(double minX, double minZ, double maxX, double maxZ) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX)
                || !Double.isFinite(maxZ) || maxX < minX || maxZ < minZ) {
            throw new IllegalArgumentException("invalid subduction-response bounds");
        }
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double smoothstep(double low, double high, double value) {
        double t = clamp01((value - low) / (high - low));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double smootherstep01(double value) {
        double t = clamp01(value);
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    public static final class Prepared {
        private final long seed;
        private final double minX;
        private final double minZ;
        private final double maxX;
        private final double maxZ;
        private final BoundaryKinematics.Prepared kinematics;
        private final V2PlateCrustField plateCrust;
        private final V2BoundaryModeAllocator.Prepared modes;
        private final Parameters parameters;
        private final double spacing;
        private final int openPairs;
        private final int ambiguousPairs;

        private Prepared(long seed, double minX, double minZ, double maxX, double maxZ,
                         BoundaryKinematics.Prepared kinematics, V2PlateCrustField plateCrust,
                         V2BoundaryModeAllocator.Prepared modes, Parameters parameters,
                         double spacing, int openPairs, int ambiguousPairs) {
            this.seed = seed;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.kinematics = kinematics;
            this.plateCrust = plateCrust;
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

        public V2PlateCrustField plateCrustField() {
            return plateCrust;
        }

        public V2BoundaryModeAllocator.Weights modeWeights(BoundaryKinematics.KinematicEdge edge,
                                                              double normalRate, double signedShear) {
            return modes.weights(edge, normalRate, signedShear, V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE);
        }

        public V2BoundaryModeAllocator.Weights modeWeights(double xBlocks, double zBlocks) {
            validateSample(xBlocks, zBlocks);
            ModeTotals totals = new ModeTotals();
            kinematics.forEachContribution(xBlocks, zBlocks,
                    (edge, qx, qz, distance, weight, normalRate, shear) -> {
                        V2BoundaryModeAllocator.Weights modes = this.modes.weights(edge, normalRate,
                                shear, V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE);
                        totals.add(weight, modes);
                    });
            double support = totals.maxWeight();
            V2BoundaryModeAllocator.Weights average = totals.finish();
            return new V2BoundaryModeAllocator.Weights(average.collision() * support,
                    average.subduction() * support, average.oceanOceanConvergence() * support,
                    average.continentalRift() * support, average.oceanRidge() * support,
                    average.mixedDivergence() * support, average.transform() * support);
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
                    (edge, qx, qz, distance, weight, normalRate, signedShear) -> {
                        V2PlateCrustField.Sample lowSample = modes.low(edge);
                        V2PlateCrustField.Sample highSample = modes.high(edge);
                        V2BoundaryModeAllocator.Weights modeWeights = modes.weights(edge, normalRate,
                                signedShear, V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE);
                        addContribution(totals, edge, xBlocks, zBlocks, qx, qz, distance,
                                weight, normalRate, lowSample, highSample, modeWeights);
                    });
            return totals;
        }

        private void addContribution(Totals totals, BoundaryKinematics.KinematicEdge edge,
                                     double x, double z, double qx, double qz, double distance,
                                     double weight, double normalRate,
                                     V2PlateCrustField.Sample lowSample,
                                     V2PlateCrustField.Sample highSample,
                                     V2BoundaryModeAllocator.Weights modeWeights) {
            double low = lowSample.plateBase01();
            double high = highSample.plateBase01();
            double orientation = polarity(high, low, parameters.polarityEpsilon());
            double confidence = lowSample.continental() == highSample.continental()
                    ? 0.0 : polarityConfidence(high, low, parameters.polarityEpsilon());
            double crustGate = oceanContinentGate(high, low,
                    lowSample.continental(), highSample.continental());
            double convergence = clamp01(Math.max(0.0, normalRate) / parameters.referenceClosingRate());
            double drive = modeWeights.subduction();
            double normalDistance = (x - qx) * edge.geometry().normalX()
                    + (z - qz) * edge.geometry().normalZ();
            double continentwardDistance = normalDistance * orientation;
            double endpointTaper = endpointTaper(edge.geometry(), qx, qz);
            double trenchShape = endpointTaper * compactBell(continentwardDistance,
                    -parameters.trenchOffsetFraction() * spacing,
                    parameters.trenchHalfWidthFraction() * spacing);
            double forearc = endpointTaper * forearcShape(continentwardDistance);
            double arcShape = endpointTaper * compactBell(continentwardDistance,
                    parameters.arcOffsetFraction() * spacing,
                    parameters.arcHalfWidthFraction() * spacing);
            totals.add(edge, weight, convergence, confidence, crustGate, lowSample.plateBase01(),
                    highSample.plateBase01(), drive, modeWeights, endpointTaper,
                    trenchShape, forearc, arcShape,
                    edge.geometry().normalX() * orientation, edge.geometry().normalZ() * orientation, distance);
        }

        private double endpointTaper(PlateEdge edge, double qx, double qz) {
            double length = edge.lengthBlocks();
            double endpointDistance = Math.min(Math.hypot(qx - edge.x1(), qz - edge.z1()),
                    Math.hypot(edge.x2() - qx, edge.z2() - qz));
            double taperDistance = parameters.endpointTaperFraction() * spacing;
            return smootherstep01(Math.min(1.0, endpointDistance / taperDistance));
        }

        private double forearcShape(double distance) {
            double start = parameters.forearcStartFraction() * spacing;
            double end = parameters.forearcEndFraction() * spacing;
            double ramp = parameters.forearcRampFraction() * spacing;
            double enters = smootherstep01((distance - start) / ramp);
            double leaves = smootherstep01((end - distance) / ramp);
            return enters * leaves;
        }

        private void validateSample(double x, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(z)
                    || x < minX || x > maxX || z < minZ || z > maxZ) {
                throw new IllegalArgumentException("sample is outside the prepared subduction window");
            }
        }
    }

    private static double compactBell(double value, double center, double halfWidth) {
        double t = Math.abs(value - center) / halfWidth;
        return t >= 1.0 ? 0.0 : 1.0 - smootherstep01(t);
    }

    private static final class ModeTotals {
        private double collision;
        private double subduction;
        private double oceanOcean;
        private double continentalRift;
        private double oceanRidge;
        private double mixedDivergence;
        private double transform;
        private double weightSum;
        private double maxWeight;

        private void add(double weight, V2BoundaryModeAllocator.Weights modes) {
            collision += weight * modes.collision();
            subduction += weight * modes.subduction();
            oceanOcean += weight * modes.oceanOceanConvergence();
            continentalRift += weight * modes.continentalRift();
            oceanRidge += weight * modes.oceanRidge();
            mixedDivergence += weight * modes.mixedDivergence();
            transform += weight * modes.transform();
            weightSum += weight;
            maxWeight = Math.max(maxWeight, weight);
        }

        private double maxWeight() {
            return maxWeight;
        }

        private V2BoundaryModeAllocator.Weights finish() {
            if (!(weightSum > 0.0)) return new V2BoundaryModeAllocator.Weights(
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
            return new V2BoundaryModeAllocator.Weights(collision / weightSum, subduction / weightSum,
                    oceanOcean / weightSum, continentalRift / weightSum, oceanRidge / weightSum,
                    mixedDivergence / weightSum, transform / weightSum);
        }
    }

    private static final class Totals {
        private final java.util.ArrayList<EdgeBase> contributions;
        private double convergence;
        private double confidence;
        private double crustGate;
        private double drive;
        private double collisionMode;
        private double subductionMode;
        private double oceanOceanMode;
        private double continentalRiftMode;
        private double oceanRidgeMode;
        private double mixedDivergenceMode;
        private double transformMode;
        private double lowPlateContinental;
        private double highPlateContinental;
        private double trench;
        private double forearc;
        private double arc;
        private double continentwardX;
        private double continentwardZ;
        private double weightSum;
        private double maxWeight;
        private double responseWeightSum;
        private double maxResponseWeight;
        private double nearestDistance = Double.POSITIVE_INFINITY;
        private int edgeCount;

        private Totals(boolean captureEdges) {
            contributions = captureEdges ? new java.util.ArrayList<>() : null;
        }

        private void add(BoundaryKinematics.KinematicEdge edge, double weight,
                         double convergenceValue, double confidenceValue, double crustGateValue,
                         double lowContinental, double highContinental, double driveValue,
                         V2BoundaryModeAllocator.Weights modes, double endpointTaper,
                         double trenchShape, double forearcShape, double arcShape,
                         double directionX, double directionZ, double distance) {
            convergence += weight * convergenceValue;
            confidence += weight * confidenceValue;
            crustGate += weight * crustGateValue;
            lowPlateContinental += weight * lowContinental;
            highPlateContinental += weight * highContinental;
            drive += weight * driveValue;
            collisionMode += weight * modes.collision();
            subductionMode += weight * modes.subduction();
            oceanOceanMode += weight * modes.oceanOceanConvergence();
            continentalRiftMode += weight * modes.continentalRift();
            oceanRidgeMode += weight * modes.oceanRidge();
            mixedDivergenceMode += weight * modes.mixedDivergence();
            transformMode += weight * modes.transform();
            continentwardX += weight * driveValue * directionX;
            continentwardZ += weight * driveValue * directionZ;
            weightSum += weight;
            double responseWeight = weight * driveValue;
            if (responseWeight > 0.0) {
                trench += responseWeight * trenchShape;
                forearc += responseWeight * forearcShape;
                arc += responseWeight * arcShape;
                responseWeightSum += responseWeight;
                maxResponseWeight = Math.max(maxResponseWeight, responseWeight);
            }
            if (contributions != null) contributions.add(new EdgeBase(edge, weight, driveValue, modes,
                    endpointTaper, trenchShape, forearcShape, arcShape, responseWeight));
            maxWeight = Math.max(maxWeight, weight);
            nearestDistance = Math.min(nearestDistance, distance);
            edgeCount++;
        }

        private List<EdgeContribution> edgeContributions(Parameters parameters) {
            if (!(weightSum > 0.0)) return List.of();
            if (contributions == null) throw new IllegalStateException("edge capture is disabled");
            double support = maxWeight;
            double responseSupport = Math.min(support, maxResponseWeight);
            return contributions.stream().map(item -> {
                double modeScale = item.weight() / weightSum * support;
                double responseScale = responseWeightSum > 0.0
                        ? item.responseWeight() / responseWeightSum * responseSupport : 0.0;
                return new EdgeContribution(item.edge(), item.weight(), item.endpointTaper(), item.modes(),
                        modeScale * item.modes().collision(), modeScale * item.modes().subduction(),
                        modeScale * item.modes().oceanOceanConvergence(),
                        modeScale * item.modes().continentalRift(), modeScale * item.modes().oceanRidge(),
                        modeScale * item.modes().mixedDivergence(), modeScale * item.modes().transform(),
                        modeScale * item.drive(), -parameters.maxTrenchE() * responseScale * item.trenchShape(),
                        responseScale * item.forearcShape(), parameters.maxArcE() * responseScale * item.arcShape());
            }).toList();
        }

        private Sample finish(Parameters parameters) {
            if (!(weightSum > 0.0)) return empty();
            double support = maxWeight;
            double convergenceValue = convergence / weightSum * support;
            double confidenceValue = confidence / weightSum * support;
            double crustGateValue = crustGate / weightSum * support;
            double driveValue = drive / weightSum * support;
            double responseSupport = Math.min(support, maxResponseWeight);
            double trenchValue = responseWeightSum > 0.0
                    ? -parameters.maxTrenchE() * trench / responseWeightSum * responseSupport : 0.0;
            double forearcValue = responseWeightSum > 0.0
                    ? forearc / responseWeightSum * responseSupport : 0.0;
            double arcValue = responseWeightSum > 0.0
                    ? parameters.maxArcE() * arc / responseWeightSum * responseSupport : 0.0;
            double xDirection = responseWeightSum > 0.0
                    ? continentwardX / weightSum * support : 0.0;
            double zDirection = responseWeightSum > 0.0
                    ? continentwardZ / weightSum * support : 0.0;
            return new Sample(convergenceValue, confidenceValue, crustGateValue,
                    lowPlateContinental / weightSum, highPlateContinental / weightSum, driveValue,
                    trenchValue, forearcValue, arcValue, trenchValue + arcValue, responseSupport,
                    collisionMode / weightSum * support, driveValue,
                    oceanOceanMode / weightSum * support, continentalRiftMode / weightSum * support,
                    oceanRidgeMode / weightSum * support, mixedDivergenceMode / weightSum * support,
                    transformMode / weightSum * support, xDirection, zDirection, nearestDistance, edgeCount);
        }

        private record EdgeBase(BoundaryKinematics.KinematicEdge edge, double weight, double drive,
                                V2BoundaryModeAllocator.Weights modes, double endpointTaper,
                                double trenchShape, double forearcShape, double arcShape,
                                double responseWeight) {
        }

        private static Sample empty() {
            return new Sample(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    Double.POSITIVE_INFINITY, 0);
        }
    }
}
