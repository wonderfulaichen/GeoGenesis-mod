package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Contract checks for plate motion and boundary kinematics.
 *
 * <p>Guards the failure modes that have bitten this project before:
 * a flipped normal sign (which globally swaps convergence and divergence), a nearest-pair
 * switch at a triple junction, and a boundary field that is piecewise constant instead of
 * varying along strike.</p>
 */
public final class V2PlateKinematicsCheck {
    private static final long SEED = 0x2b1c0deL;
    private static final double SPACING = 3200.0;
    private static final double JITTER = 0.45;

    private V2PlateKinematicsCheck() {
    }

    public static void main(String[] args) {
        checkDecomposeSymmetry();
        checkPythagoras();
        checkClosingConvention();
        V2PlateField field = new V2PlateField(
                V2PlateField.Parameters.jittered(SPACING, JITTER),
                V2PlateField.MotionModel.RIGID_ROTATION, V2PlateField.DEFAULT_ANGULAR_FRACTION);
        checkTranslationIsConstant(field);
        checkRotationVariesAlongStrike(field);
        PlateEdgeSet edgeSet = V2PlateTopology.edges(field, SEED, -12000, -12000, 12000, 12000, 4.0 * SPACING);
        checkEdgeInvariants(field, edgeSet);
        checkJunctionHasThreeEdges(field, edgeSet);
        checkVisibleBoundariesAreCovered(field, edgeSet);
        checkSmoothFieldContinuity(field, edgeSet);
        checkPaletteSeparatesNeighbours();
        System.out.printf("V2PlateKinematicsCheck PASS edges=%d open=%d ambiguous=%d%n",
                edgeSet.edges().size(), edgeSet.openPairs(), edgeSet.ambiguousPairs());
    }

    private static void checkDecomposeSymmetry() {
        double[][] cases = {
                {1.0, 0.0, -1.0, 0.0, 1.0, 0.0},
                {0.3, -0.7, 0.9, 0.2, -0.6, 0.8},
                {-1.4, 2.1, 0.4, -0.9, 0.0, -1.0}
        };
        for (double[] c : cases) {
            BoundaryKinematics.Components forward = BoundaryKinematics.decompose(c[0], c[1], c[2], c[3], c[4], c[5]);
            BoundaryKinematics.Components reversed = BoundaryKinematics.decompose(c[2], c[3], c[0], c[1], -c[4], -c[5]);
            double tolerance = 1.0e-12 * Math.max(1.0, forward.relativeSpeed());
            require(Math.abs(forward.normalRate() - reversed.normalRate()) <= tolerance,
                    "swapping plates changed the closing rate sign convention");
            require(Math.abs(forward.signedShear() - reversed.signedShear()) <= tolerance,
                    "swapping plates changed the signed shear");
        }
    }

    private static void checkPythagoras() {
        double[][] cases = {
                {0.8, -0.3, -0.4, 1.1, 0.6, 0.8},
                {2.0, 0.0, 0.0, 0.0, -1.0, 0.0}
        };
        for (double[] c : cases) {
            BoundaryKinematics.Components components = BoundaryKinematics.decompose(c[0], c[1], c[2], c[3], c[4], c[5]);
            double speedSquared = components.relativeSpeed() * components.relativeSpeed();
            double split = components.normalRate() * components.normalRate()
                    + components.signedShear() * components.signedShear();
            require(Math.abs(speedSquared - split) <= 1.0e-9 * Math.max(1.0, speedSquared),
                    "normal and shear components do not reconstruct the relative speed");
        }
    }

    /** Two plates closing head-on must report convergence with the documented normal convention. */
    private static void checkClosingConvention() {
        BoundaryKinematics.Components closing = BoundaryKinematics.decompose(1.0, 0.0, -1.0, 0.0, 1.0, 0.0);
        require(closing.normalRate() > 0.0 && closing.letter() == 'C',
                "two plates moving toward each other must produce convergence (flipped normal sign?)");
        BoundaryKinematics.Components opening = BoundaryKinematics.decompose(-1.0, 0.0, 1.0, 0.0, 1.0, 0.0);
        require(opening.normalRate() < 0.0 && opening.letter() == 'D',
                "two plates moving apart must produce divergence");
        BoundaryKinematics.Components sliding = BoundaryKinematics.decompose(0.0, 1.0, 0.0, -1.0, 1.0, 0.0);
        require(Math.abs(sliding.normalRate()) < 1.0e-12 && sliding.letter() == 'T',
                "pure tangential relative motion must produce transform");
    }

    private static void checkTranslationIsConstant(V2PlateField rotating) {
        V2PlateField translation = new V2PlateField(rotating.parameters(),
                V2PlateField.MotionModel.TRANSLATION, V2PlateField.DEFAULT_ANGULAR_FRACTION);
        PlateCandidate plate = translation.plate(SEED, 3, -2);
        require(plate.angularVelocity() == 0.0, "translation model must have zero angular velocity");
        double baseX = plate.velocityXAt(plate.seedX(), plate.seedZ());
        double baseZ = plate.velocityZAt(plate.seedX(), plate.seedZ());
        for (double[] offset : new double[][]{{500, 0}, {0, -900}, {2500, 2500}}) {
            double x = plate.seedX() + offset[0];
            double z = plate.seedZ() + offset[1];
            require(Math.abs(plate.velocityXAt(x, z) - baseX) < 1.0e-12
                            && Math.abs(plate.velocityZAt(x, z) - baseZ) < 1.0e-12,
                    "translation baseline must not vary within a plate");
        }
    }

    /**
     * Rotation must actually produce along-strike variation, otherwise the model adds nothing.
     * For {@code omega * perp(r)} the x-velocity varies with z and the z-velocity varies with x,
     * so the two probes must use the matching axis.
     */
    private static void checkRotationVariesAlongStrike(V2PlateField field) {
        int varying = 0;
        int signChanging = 0;
        for (long cz = -4; cz <= 4; cz++) {
            for (long cx = -4; cx <= 4; cx++) {
                PlateCandidate plate = field.plate(SEED, cx, cz);
                if (plate.angularVelocity() == 0.0) continue;
                double span = 2.0 * SPACING;
                double vxSouth = plate.velocityXAt(plate.seedX(), plate.seedZ() - span * 0.5);
                double vxNorth = plate.velocityXAt(plate.seedX(), plate.seedZ() + span * 0.5);
                double vzWest = plate.velocityZAt(plate.seedX() - span * 0.5, plate.seedZ());
                double vzEast = plate.velocityZAt(plate.seedX() + span * 0.5, plate.seedZ());
                double threshold = 0.05 * field.parameters().maxSpeed();
                if (Math.abs(vxNorth - vxSouth) > threshold) varying++;
                if (Math.abs(vzEast - vzWest) > threshold) varying++;
                if (Math.signum(vxSouth) != Math.signum(vxNorth)
                        || Math.signum(vzWest) != Math.signum(vzEast)) signChanging++;
            }
        }
        require(varying > 0, "rigid rotation produced no measurable velocity variation across a plate");
        require(signChanging > 0, "rigid rotation never reversed a velocity component across a plate");
    }

    private static void checkEdgeInvariants(V2PlateField field, PlateEdgeSet edgeSet) {
        require(!edgeSet.edges().isEmpty(), "no dual Voronoi edges were enumerated");
        require(edgeSet.ambiguousPairs() == 0, "a plate pair produced more than two Voronoi vertices");
        Map<PlatePair, Integer> counts = new HashMap<>();
        for (PlateEdge edge : edgeSet.edges()) {
            counts.merge(edge.pair(), 1, Integer::sum);
            double dx = edge.x2() - edge.x1();
            double dz = edge.z2() - edge.z1();
            double dot = dx * edge.normalX() + dz * edge.normalZ();
            require(Math.abs(dot) <= 1.0e-6 * Math.max(1.0, edge.lengthBlocks()),
                    "Voronoi edge is not perpendicular to its plate-pair normal");
            PlateCandidate low = field.plate(SEED, edge.pair().low().cellX(), edge.pair().low().cellZ());
            PlateCandidate high = field.plate(SEED, edge.pair().high().cellX(), edge.pair().high().cellZ());
            double lowDistance = squaredDistance(edge.x1(), edge.z1(), low);
            double highDistance = squaredDistance(edge.x1(), edge.z1(), high);
            require(Math.abs(lowDistance - highDistance) <= 1.0e-4 * Math.max(1.0, lowDistance),
                    "edge endpoint is not equidistant to the two plate seeds");
            require(edge.lengthBlocks() > 0.0, "zero-length Voronoi edge");
        }
        for (Map.Entry<PlatePair, Integer> entry : counts.entrySet()) {
            require(entry.getValue() == 1, "a plate pair must contribute exactly one closed edge: " + entry.getKey());
        }
    }

    /** Every interior triple junction must keep all three edges, not just the nearest pair. */
    private static void checkJunctionHasThreeEdges(V2PlateField field, PlateEdgeSet edgeSet) {
        Map<PlatePair, PlateEdge> edges = new HashMap<>();
        for (PlateEdge edge : edgeSet.edges()) edges.put(edge.pair(), edge);
        List<PlateJunction> junctions = V2PlateTopology.junctions(field, SEED, -12000, -12000, 12000, 12000);
        require(!junctions.isEmpty(), "no triple junctions were enumerated");
        int closedTriples = 0;
        for (PlateJunction junction : junctions) {
            PlateCandidate.Key[] keys = {junction.plateA(), junction.plateB(), junction.plateC()};
            int closed = 0;
            for (int left = 0; left < keys.length - 1; left++) {
                for (int right = left + 1; right < keys.length; right++) {
                    if (edges.containsKey(PlatePair.of(keys[left], keys[right]))) closed++;
                }
            }
            if (closed == 3) closedTriples++;
        }
        require(closedTriples > 0, "no triple junction had all three edges fully enumerated");
    }

    /**
     * Every owner change inside the window must be explained by an enumerated edge. Without
     * this check a missing edge would leave a visible boundary with no motion colour on it,
     * which is exactly the kind of silent gap that corrupts later terrain synthesis.
     */
    private static void checkVisibleBoundariesAreCovered(V2PlateField field, PlateEdgeSet edgeSet) {
        double reach = 0.5 * SPACING;
        BoundaryKinematics.Prepared prepared = BoundaryKinematics.prepare(field, SEED, edgeSet, reach);
        double step = 250.0;
        int uncovered = 0;
        int checked = 0;
        for (double z = -4000; z <= 4000; z += step) {
            for (double x = -4000; x <= 4000; x += step) {
                boolean boundary = !field.sample(SEED, x, z).key()
                        .equals(field.sample(SEED, x + step, z).key())
                        || !field.sample(SEED, x, z).key()
                        .equals(field.sample(SEED, x, z + step).key());
                if (!boundary) continue;
                checked++;
                if (!prepared.sample(x, z).present()) uncovered++;
            }
        }
        require(checked > 0, "the coverage check found no boundary samples; window or spacing is wrong");
        require(uncovered == 0, uncovered + " of " + checked
                + " sampled boundary points have no enumerated edge within reach");
    }

    /**
     * The smooth boundary field must vary along strike and stay continuous across an edge.
     * A nearest-pair switch would show up as a large jump between adjacent samples.
     */
    private static void checkSmoothFieldContinuity(V2PlateField field, PlateEdgeSet edgeSet) {
        BoundaryKinematics.Prepared prepared = BoundaryKinematics.prepare(field, SEED, edgeSet, 0.5 * SPACING);
        double step = 8.0;
        double maxJump = 0.0;
        int sampled = 0;
        int varyingEdges = 0;
        for (PlateEdge edge : edgeSet.edges()) {
            if (edge.lengthBlocks() < SPACING) continue;
            BoundaryKinematics.KinematicEdge kinematic = prepared.edges().stream()
                    .filter(candidate -> candidate.geometry().pair().equals(edge.pair()))
                    .findFirst().orElse(null);
            if (kinematic == null) continue;
            double first = kinematic.componentsAt(0.1).normalRate();
            double last = kinematic.componentsAt(0.9).normalRate();
            if (Math.abs(first - last) > 1.0e-6) varyingEdges++;
        }
        for (BoundaryKinematics.KinematicEdge edge : prepared.edges()) {
            PlateEdge geometry = edge.geometry();
            if (!(geometry.lengthBlocks() > 0.25 * SPACING)) continue;
            double mx = geometry.midpointX();
            double mz = geometry.midpointZ();
            double previous = Double.NaN;
            for (int offset = -40; offset <= 40; offset++) {
                double x = mx + geometry.normalX() * offset * step;
                double z = mz + geometry.normalZ() * offset * step;
                BoundaryKinematics.Sample sample = prepared.sample(x, z);
                if (!sample.present()) {
                    require(sample.weightedNormalRate() == 0.0 && sample.weightedSignedShear() == 0.0,
                            "unsupported boundary samples must have zero weighted components");
                    previous = Double.NaN;
                    continue;
                }
                double expectedWeightedNormal = sample.normalRate() * sample.support();
                double expectedWeightedShear = sample.signedShear() * sample.support();
                require(Math.abs(sample.weightedNormalRate() - expectedWeightedNormal) < 1.0e-12
                                && Math.abs(sample.weightedSignedShear() - expectedWeightedShear) < 1.0e-12,
                        "weighted boundary components do not include smooth support");
                if (!Double.isNaN(previous)) {
                    maxJump = Math.max(maxJump, Math.abs(sample.normalRate() - previous));
                    sampled++;
                }
                previous = sample.normalRate();
            }
        }
        require(sampled > 0, "the smooth boundary field was never sampled near an edge");
        require(varyingEdges > 0, "no edge showed along-strike variation in the motion components");
        require(maxJump < 0.25, "the smooth boundary field jumped by " + maxJump
                + " between adjacent samples (nearest-pair switch or hard classification?)");
    }

    /** Display must not put the same colour on two plates that can share a boundary. */
    private static void checkPaletteSeparatesNeighbours() {
        for (long dz = -2; dz <= 2; dz++) {
            for (long dx = -2; dx <= 2; dx++) {
                if (dx == 0 && dz == 0) continue;
                int reference = V2PlatePalette.color(new PlateCandidate.Key(0, 0));
                int neighbour = V2PlatePalette.color(new PlateCandidate.Key(dx, dz));
                require(reference != neighbour,
                        "palette repeats at lattice offset (" + dx + "," + dz + ")");
            }
        }
    }

    private static double squaredDistance(double x, double z, PlateCandidate plate) {
        double dx = x - plate.seedX();
        double dz = z - plate.seedZ();
        return dx * dx + dz * dz;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
