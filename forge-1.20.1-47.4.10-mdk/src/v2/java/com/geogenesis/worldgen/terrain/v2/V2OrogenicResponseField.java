package com.geogenesis.worldgen.terrain.v2;

import java.util.List;
import java.util.Objects;

/**
 * 由板块模式份额和空间支撑生成的纯 Java 陆陆汇聚隆升候选场。
 *
 * <p>山带由两个尺度叠加，而不是单一衰减：一个贴着边界的核心，外加一层更宽更低的"宽肩"。
 * 参考项目同样是双尺度（{@code 4000*bump(d,0.6,3.0) + 1500*bump(d,4,6)}），
 * 单尺度只会得到一条细线，读不出山系的厚度。宽肩强度默认 0（关闭），
 * 因此本类原有取值与既有指纹逐位不变；调用方需要山体厚度时显式打开。</p>
 */
public final class V2OrogenicResponseField {
    /**
     * @param reachFraction        核心支撑半径（占板块间距的比例）
     * @param referenceClosingRate 归一化汇聚速率
     * @param maxUpliftE           核心最大抬升
     * @param shoulderReachFraction 宽肩支撑半径；等于 {@code reachFraction} 表示没有更宽的支撑
     * @param shoulderAmplitude    宽肩相对核心的幅值比例；0 = 关闭
     */
    public record Parameters(double reachFraction, double referenceClosingRate, double maxUpliftE,
                             double shoulderReachFraction, double shoulderAmplitude) {
        public Parameters {
            if (!(reachFraction > 0.0) || !Double.isFinite(reachFraction)
                    || !(referenceClosingRate > 0.0) || !Double.isFinite(referenceClosingRate)
                    || !(maxUpliftE > 0.0) || !Double.isFinite(maxUpliftE)
                    || !(shoulderReachFraction >= reachFraction) || !Double.isFinite(shoulderReachFraction)
                    || !(shoulderAmplitude >= 0.0) || !Double.isFinite(shoulderAmplitude)
                    || shoulderAmplitude >= 1.0) {
                throw new IllegalArgumentException("invalid orogenic-response parameters");
            }
        }

        /** 关闭宽肩的等价写法：宽肩半径与核心相同、幅值为 0，使 prepare 的 reach 与旧版完全一致。 */
        public Parameters(double reachFraction, double referenceClosingRate, double maxUpliftE) {
            this(reachFraction, referenceClosingRate, maxUpliftE, reachFraction, 0.0);
        }
    }

    public static final Parameters DEFAULT_PARAMETERS = new Parameters(0.20, 0.85, 0.20);

    /**
     * 打开宽肩的候选参数：核心不变，宽肩取 2.5 倍半径、0.38 倍幅值。
     * 这与参考项目"核心 4000 / 肩 1500、肩宽约 2 倍"的比例关系一致，数值为本项目独立选取。
     */
    public static final Parameters DEFAULT_PARAMETERS_WITH_SHOULDER =
            new Parameters(0.20, 0.85, 0.20, 0.50, 0.38);

    public static final double MODE_REFERENCE_RATE = V2BoundaryModeAllocator.DEFAULT_REFERENCE_RATE;

    /** Diagnostic plate-composition values and allocated per-mode supports. */
    public record Sample(double convergenceDrive, double lowSideContinentalProxy,
                         double highSideContinentalProxy, double twoSidedCrustProxy,
                         double effectiveDrive, double spatialSupport, double orogenicE,
                         double collisionModeWeight, double subductionModeWeight,
                         double oceanOceanConvergenceWeight, double continentalRiftWeight,
                         double oceanRidgeWeight, double mixedDivergenceWeight, double transformWeight,
                         double nearestDistanceBlocks, int edgeCount,
                         double dominantNormalX, double dominantNormalZ,
                         double dominantClosingRate, PlatePair dominantPair) {
        public boolean present() {
            return spatialSupport > 0.0;
        }
    }

    public record EdgeContribution(BoundaryKinematics.KinematicEdge edge, double spatialWeight,
                                   V2BoundaryModeAllocator.Weights modeWeights,
                                   double collisionModeWeight, double effectiveDrive, double orogenicE) {
    }

    public record DiagnosticSample(Sample sample, List<EdgeContribution> edgeContributions) {
        public DiagnosticSample {
            edgeContributions = List.copyOf(edgeContributions);
        }
    }

    private final V2PlateField plates;
    private final V2CrustField crust;
    private final V2PlateCrustField plateCrust;
    private final Parameters parameters;

    public V2OrogenicResponseField(V2PlateField plates, V2CrustField crust) {
        this(plates, new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, crust), DEFAULT_PARAMETERS);
    }

    public V2OrogenicResponseField(V2PlateField plates, V2CrustField crust, Parameters parameters) {
        this(plates, new V2PlateCrustField(V2PlateCrustField.DEFAULT_PARAMETERS, crust), parameters);
    }

    public V2OrogenicResponseField(V2PlateField plates, V2PlateCrustField plateCrust, Parameters parameters) {
        this.plates = Objects.requireNonNull(plates, "plates");
        this.plateCrust = Objects.requireNonNull(plateCrust, "plateCrust");
        this.crust = plateCrust.localVariationField();
        this.parameters = Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public V2PlateField plateField() {
        return plates;
    }

    public V2CrustField crustField() {
        return crust;
    }

    public V2PlateCrustField plateCrustField() {
        return plateCrust;
    }

    /**
     * 为有限输出窗口准备边界索引。额外范围覆盖响应宽度及完整 Voronoi 边端点。
     */
    public Prepared prepare(long seed, double minX, double minZ, double maxX, double maxZ) {
        validateBounds(minX, minZ, maxX, maxZ);
        double spacing = plates.parameters().spacingBlocks();
        // The wider scale decides how far the response can reach, so the index uses the larger one.
        double reach = spacing * Math.max(parameters.reachFraction(), parameters.shoulderReachFraction());
        double edgeBound = spacing * 2.0 * Math.sqrt(2.0) * (0.5 + plates.parameters().jitterFraction());
        double margin = reach + edgeBound + Math.ulp(spacing * 16.0) * 8.0;
        PlateEdgeSet edgeSet = V2PlateTopology.edges(plates, seed, minX, minZ, maxX, maxZ, margin);
        BoundaryKinematics.Prepared kinematics = BoundaryKinematics.prepare(plates, seed, edgeSet, reach);
        V2BoundaryModeAllocator.Prepared modes = V2BoundaryModeAllocator.prepare(seed,
                kinematics.edges(), plateCrust);
        return new Prepared(seed, minX, minZ, maxX, maxZ, plates, kinematics, crust,
                plateCrust, modes, parameters, reach);
    }

    private static void validateBounds(double minX, double minZ, double maxX, double maxZ) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX)
                || !Double.isFinite(maxZ) || maxX < minX || maxZ < minZ) {
            throw new IllegalArgumentException("invalid orogenic-response bounds");
        }
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    public static final class Prepared {
        private final long seed;
        private final double minX;
        private final double minZ;
        private final double maxX;
        private final double maxZ;
        private final V2PlateField plates;
        private final BoundaryKinematics.Prepared kinematics;
        private final V2CrustField crust;
        private final V2PlateCrustField plateCrust;
        private final V2BoundaryModeAllocator.Prepared modes;
        private final Parameters parameters;
        private final double reachBlocks;

        private Prepared(long seed, double minX, double minZ, double maxX, double maxZ,
                         V2PlateField plates, BoundaryKinematics.Prepared kinematics, V2CrustField crust,
                         V2PlateCrustField plateCrust, V2BoundaryModeAllocator.Prepared modes,
                         Parameters parameters, double reachBlocks) {
            this.seed = seed;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.plates = plates;
            this.kinematics = kinematics;
            this.crust = crust;
            this.plateCrust = plateCrust;
            this.modes = modes;
            this.parameters = parameters;
            this.reachBlocks = reachBlocks;
        }

        public List<BoundaryKinematics.KinematicEdge> edges() {
            return kinematics.edges();
        }

        public V2BoundaryModeAllocator.Weights modeWeights(BoundaryKinematics.KinematicEdge edge,
                                                           double normalRate, double signedShear) {
            return modes.weights(edge, normalRate, signedShear, MODE_REFERENCE_RATE);
        }

        public V2PlateCrustField plateCrustField() {
            return plateCrust;
        }

        void forEachContribution(double xBlocks, double zBlocks,
                                 BoundaryKinematics.ContributionConsumer consumer) {
            kinematics.forEachContribution(xBlocks, zBlocks, consumer);
        }

        V2PlateField plateField() {
            return plates;
        }

        V2CrustField crustField() {
            return crust;
        }

        long seed() {
            return seed;
        }

        Parameters parameters() {
            return parameters;
        }

        public DiagnosticSample diagnosticSample(double xBlocks, double zBlocks) {
            Totals totals = collectTotals(xBlocks, zBlocks, true);
            return new DiagnosticSample(totals.finish(parameters), totals.edgeContributions(parameters));
        }

        private Totals collectTotals(double xBlocks, double zBlocks) {
            return collectTotals(xBlocks, zBlocks, false);
        }

        private Totals collectTotals(double xBlocks, double zBlocks, boolean captureEdges) {
            validateSample(xBlocks, zBlocks);
            Totals totals = new Totals(captureEdges, parameters);
            double reach = reachBlocks;
            double coreReach = plates.parameters().spacingBlocks() * parameters.reachFraction();
            kinematics.forEachContribution(xBlocks, zBlocks,
                    (edge, qx, qz, distance, spatialWeight, normalRate, signedShear) -> {
                        SideProxies sides = sideProxies(edge);
                        V2BoundaryModeAllocator.Weights modeWeights = modes.weights(edge, normalRate,
                                signedShear, MODE_REFERENCE_RATE);
                        double drive = clamp01(Math.max(0.0, normalRate)
                                / parameters.referenceClosingRate());
                        totals.add(edge, spatialWeight, drive, sides, modeWeights.collision(),
                                modeWeights, distance, normalRate, distance <= coreReach, coreReach, reach);
                    });
            return totals;
        }

        private void validateSample(double xBlocks, double zBlocks) {
            if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)
                    || xBlocks < minX || xBlocks > maxX || zBlocks < minZ || zBlocks > maxZ) {
                throw new IllegalArgumentException("sample is outside the prepared response window");
            }
        }

        public Sample sample(double xBlocks, double zBlocks) {
            return collectTotals(xBlocks, zBlocks).finish(parameters);
        }

        private SideProxies sideProxies(BoundaryKinematics.KinematicEdge edge) {
            return new SideProxies(modes.low(edge).plateBase01(), modes.high(edge).plateBase01());
        }

        private static final class Totals {
            private final java.util.ArrayList<EdgeBase> contributions;
            private final double[] dominant = {Double.NEGATIVE_INFINITY, 0.0, 0.0, 0.0};
            private final Parameters parameters;
            private PlatePair dominantPair;

            private Totals(boolean captureEdges, Parameters parameters) {
                contributions = captureEdges ? new java.util.ArrayList<>() : null;
                this.parameters = parameters;
            }
            private double weightedDrive;
            private double weightedLowSide;
            private double weightedHighSide;
            private double weightedCrustProxy;
            private double weightedEffectiveDrive;
            private double weightedCollisionMode;
            private double weightedSubductionMode;
            private double weightedOceanOceanMode;
            private double weightedContinentalRiftMode;
            private double weightedOceanRidgeMode;
            private double weightedMixedDivergenceMode;
            private double weightedTransformMode;
            private double weightSum;
            private double maxSpatialWeight;
            /** 宽肩单独归一：它的空间权重来自更大的 reach，不能与核心共用分母。 */
            private double shoulderWeightSum;
            private double maxShoulderWeight;
            private double weightedShoulderDrive;
            private double nearestDistance = Double.POSITIVE_INFINITY;
            private int edgeCount;

            private void add(BoundaryKinematics.KinematicEdge edge, double weight, double drive,
                             SideProxies sides, double effectiveDrive, V2BoundaryModeAllocator.Weights modes,
                             double distance, double normalRate, boolean insideCore,
                             double coreReach, double reach) {
                weightedDrive += weight * drive;
                weightedLowSide += weight * sides.low();
                weightedHighSide += weight * sides.high();
                weightedCrustProxy += weight * sides.twoSided();
                weightedEffectiveDrive += weight * effectiveDrive;
                weightedCollisionMode += weight * modes.collision();
                weightedSubductionMode += weight * modes.subduction();
                weightedOceanOceanMode += weight * modes.oceanOceanConvergence();
                weightedContinentalRiftMode += weight * modes.continentalRift();
                weightedOceanRidgeMode += weight * modes.oceanRidge();
                weightedMixedDivergenceMode += weight * modes.mixedDivergence();
                weightedTransformMode += weight * modes.transform();
                weightSum += weight;
                maxSpatialWeight = Math.max(maxSpatialWeight, weight);
                // Shoulder scale: same boundary identity, but a wider and flatter weighting.
                double shoulderWeight = shoulderWeight(distance, coreReach, reach);
                shoulderWeightSum += shoulderWeight;
                maxShoulderWeight = Math.max(maxShoulderWeight, shoulderWeight);
                weightedShoulderDrive += shoulderWeight * effectiveDrive;
                if (contributions != null) contributions.add(new EdgeBase(edge, weight, effectiveDrive,
                        modes, normalRate, shoulderWeight));
                if (modes.collision() > dominant[0]) {
                    dominant[0] = modes.collision();
                    dominant[1] = normalRate;
                    dominant[2] = edge.geometry().normalX();
                    dominant[3] = edge.geometry().normalZ();
                    dominantPair = edge.geometry().pair();
                }
                edgeCount++;
            }

            /**
             * Smooth weight for the broad shoulder, peaking at the boundary and decaying outward
             * over the wider reach.
             *
             * <p>Deliberately monotone: an earlier version put the peak just outside the core, which
             * multiplied two decaying factors and produced concentric rings around every belt —
             * exactly the terrace artifact the project already banned elsewhere. A shoulder must be
             * a wider, lower copy of the core profile, so the sum stays a single smooth swell.</p>
             */
            private static double shoulderWeight(double distance, double coreReach, double reach) {
                if (!(reach > 0.0) || distance >= reach) return 0.0;
                double t = distance / reach;
                double u = 1.0 - t;
                return u * u * u * (u * (u * 6.0 - 15.0) + 10.0);
            }

            private Sample finish(Parameters parameters) {
                if (!(weightSum > 0.0)) return new Sample(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                        Double.POSITIVE_INFINITY, 0, 0.0, 0.0, 0.0, null);
                double support = maxSpatialWeight;
                double convergenceDrive = weightedDrive / weightSum * support;
                double lowSideProxy = weightedLowSide / weightSum * support;
                double highSideProxy = weightedHighSide / weightSum * support;
                double crustalProxy = weightedCrustProxy / weightSum * support;
                double effectiveDrive = weightedEffectiveDrive / weightSum * support;
                double shoulderDrive = shoulderWeightSum > 0.0
                        ? weightedShoulderDrive / shoulderWeightSum * maxShoulderWeight : 0.0;
                // Core plus a scaled copy of the same drive on the wider support. With
                // shoulderAmplitude == 0 the second term vanishes and this is exactly the old value.
                double orogenicE = parameters.maxUpliftE()
                        * (effectiveDrive + parameters.shoulderAmplitude() * shoulderDrive);
                return new Sample(convergenceDrive, lowSideProxy, highSideProxy, crustalProxy,
                        effectiveDrive, support, orogenicE,
                        weightedCollisionMode / weightSum * support,
                        weightedSubductionMode / weightSum * support,
                        weightedOceanOceanMode / weightSum * support,
                        weightedContinentalRiftMode / weightSum * support,
                        weightedOceanRidgeMode / weightSum * support,
                        weightedMixedDivergenceMode / weightSum * support,
                        weightedTransformMode / weightSum * support,
                        nearestDistance, edgeCount, dominant[2], dominant[3], dominant[1], dominantPair);
            }

            private List<EdgeContribution> edgeContributions(Parameters parameters) {
                if (!(weightSum > 0.0)) return List.of();
                if (contributions == null) throw new IllegalStateException("edge capture is disabled");
                double support = maxSpatialWeight;
                return contributions.stream().map(item -> {
                    double core = item.weight() / weightSum * support * item.effectiveDrive();
                    // Shoulder attribution uses its own denominator, matching finish().
                    double shoulder = shoulderWeightSum > 0.0
                            ? item.shoulderWeight() / shoulderWeightSum * maxShoulderWeight
                                    * item.effectiveDrive() : 0.0;
                    return new EdgeContribution(item.edge(), item.weight(),
                            item.modes(), item.weight() / weightSum * support * item.modes().collision(),
                            item.weight() / weightSum * support * item.effectiveDrive(),
                            parameters.maxUpliftE() * (core + parameters.shoulderAmplitude() * shoulder));
                }).toList();
            }
        }

        private record EdgeBase(BoundaryKinematics.KinematicEdge edge, double weight,
                                double effectiveDrive, V2BoundaryModeAllocator.Weights modes,
                                double normalRate, double shoulderWeight) {
        }

        private record SideProxies(double low, double high) {
            private double twoSided() {
                return low * high;
            }
        }


        private Sample empty() {
            return new Sample(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    Double.POSITIVE_INFINITY, 0, 0.0, 0.0, 0.0, null);
        }
    }
}
