package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Exact Voronoi vertex and dual-edge enumeration for the regular or bounded-jitter lattice.
 *
 * <p>A site in the query cell is within {@code sqrt(2)} spacings of any point in that cell.
 * A site three or more cells away on an axis is more than 2 spacings away (2.05 spacings at
 * jitter 0.45), so a true vertex is determined by sites within radius 2. A radius-3 owner
 * recheck confirms that no closer site was omitted. The older "radius-5 check" comment was
 * inaccurate; the code has always used radius 3 for the owner recheck.</p>
 */
public final class V2PlateTopology {
    private static final int SITE_SEARCH_RADIUS = 2;
    private static final int OWNER_CHECK_RADIUS = 3;

    private V2PlateTopology() {
    }

    public static List<PlateJunction> junctions(V2PlateField field, long seed,
                                                double minX, double minZ, double maxX, double maxZ) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || maxX < minX || maxZ < minZ) {
            throw new IllegalArgumentException("invalid junction bounds");
        }
        double spacing = field.parameters().spacingBlocks();
        double pad = SITE_SEARCH_RADIUS * spacing;
        long minCellX = floorCell((minX - pad) / spacing);
        long maxCellX = floorCell((maxX + pad) / spacing);
        long minCellZ = floorCell((minZ - pad) / spacing);
        long maxCellZ = floorCell((maxZ + pad) / spacing);
        List<PlateJunction> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (long cz = minCellZ; cz <= maxCellZ; cz++) {
            for (long cx = minCellX; cx <= maxCellX; cx++) {
                List<PlateCandidate> sites = localSites(field, seed, cx, cz);
                for (int a = 0; a < sites.size() - 2; a++) {
                    for (int b = a + 1; b < sites.size() - 1; b++) {
                        for (int c = b + 1; c < sites.size(); c++) {
                            PlateCandidate pa = sites.get(a), pb = sites.get(b), pc = sites.get(c);
                            PlateJunction junction = circumcenter(pa, pb, pc);
                            if (junction == null || junction.xBlocks() < minX || junction.xBlocks() > maxX
                                    || junction.zBlocks() < minZ || junction.zBlocks() > maxZ
                                    || !isVoronoiVertex(field, seed, junction, pa, pb, pc)) {
                                continue;
                            }
                            if (seen.add(key(junction))) result.add(junction);
                        }
                    }
                }
            }
        }
        result.sort(Comparator.comparingDouble(PlateJunction::xBlocks).thenComparingDouble(PlateJunction::zBlocks));
        return result;
    }

    /**
     * Builds complete dual Voronoi edges from the exact triple-site vertices.
     *
     * <p>{@code marginBlocks} expands the requested window before vertex enumeration, so
     * edges crossing the window keep both endpoints. Only a plate pair with exactly two
     * vertices is emitted. A pair with one vertex is reported as open (its edge leaves the
     * padded window); a pair with more than two vertices is ambiguous and is skipped. The
     * caller can render or check the counters instead of silently inventing endpoints.</p>
     */
    public static PlateEdgeSet edges(V2PlateField field, long seed,
                                     double minX, double minZ, double maxX, double maxZ,
                                     double marginBlocks) {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || maxX < minX || maxZ < minZ) {
            throw new IllegalArgumentException("invalid edge bounds");
        }
        if (!(marginBlocks >= 0.0) || !Double.isFinite(marginBlocks)) {
            throw new IllegalArgumentException("edge margin must be finite and non-negative");
        }
        List<PlateJunction> junctions = junctions(field, seed,
                minX - marginBlocks, minZ - marginBlocks, maxX + marginBlocks, maxZ + marginBlocks);
        Map<PlatePair, List<PlateJunction>> byPair = new HashMap<>();
        for (PlateJunction junction : junctions) {
            addPair(byPair, junction.plateA(), junction.plateB(), junction);
            addPair(byPair, junction.plateA(), junction.plateC(), junction);
            addPair(byPair, junction.plateB(), junction.plateC(), junction);
        }
        List<PlateEdge> edges = new ArrayList<>();
        int openPairs = 0;
        int ambiguousPairs = 0;
        for (Map.Entry<PlatePair, List<PlateJunction>> entry : byPair.entrySet()) {
            List<PlateJunction> vertices = entry.getValue();
            if (vertices.size() == 1) {
                openPairs++;
                continue;
            }
            if (vertices.size() != 2) {
                ambiguousPairs++;
                continue;
            }
            PlateJunction first = vertices.get(0);
            PlateJunction second = vertices.get(1);
            if (samePoint(first, second)) {
                ambiguousPairs++;
                continue;
            }
            PlateJunction left = first.xBlocks() <= second.xBlocks()
                    && (first.xBlocks() < second.xBlocks() || first.zBlocks() < second.zBlocks())
                    ? first : second;
            PlateJunction right = left == first ? second : first;
            PlateCandidate low = field.plate(seed, entry.getKey().low().cellX(), entry.getKey().low().cellZ());
            PlateCandidate high = field.plate(seed, entry.getKey().high().cellX(), entry.getKey().high().cellZ());
            double nx = high.seedX() - low.seedX();
            double nz = high.seedZ() - low.seedZ();
            double normalLength = Math.hypot(nx, nz);
            if (!(normalLength > 1.0e-9)) throw new IllegalStateException("coincident plate seeds for " + entry.getKey());
            nx /= normalLength;
            nz /= normalLength;
            double tx = right.xBlocks() - left.xBlocks();
            double tz = right.zBlocks() - left.zBlocks();
            double edgeLength = Math.hypot(tx, tz);
            if (!(edgeLength > 1.0e-9)) {
                ambiguousPairs++;
                continue;
            }
            if (Math.abs((tx * nx + tz * nz) / edgeLength) > 1.0e-6) {
                throw new IllegalStateException("Voronoi edge tangent is not perpendicular to its plate-pair normal: "
                        + entry.getKey());
            }
            edges.add(new PlateEdge(entry.getKey(), left.xBlocks(), left.zBlocks(),
                    right.xBlocks(), right.zBlocks(), nx, nz));
        }
        edges.sort(Comparator.comparing(PlateEdge::pair, PlatePair.order())
                .thenComparingDouble(PlateEdge::x1).thenComparingDouble(PlateEdge::z1));
        return new PlateEdgeSet(edges, openPairs, ambiguousPairs);
    }

    private static void addPair(Map<PlatePair, List<PlateJunction>> byPair,
                                PlateCandidate.Key left, PlateCandidate.Key right, PlateJunction junction) {
        byPair.computeIfAbsent(PlatePair.of(left, right), ignored -> new ArrayList<>(2)).add(junction);
    }

    private static boolean samePoint(PlateJunction left, PlateJunction right) {
        return Math.abs(left.xBlocks() - right.xBlocks()) <= 1.0e-6
                && Math.abs(left.zBlocks() - right.zBlocks()) <= 1.0e-6;
    }

    private static List<PlateCandidate> localSites(V2PlateField field, long seed, long cellX, long cellZ) {
        List<PlateCandidate> sites = new ArrayList<>(25);
        for (long z = cellZ - SITE_SEARCH_RADIUS; z <= cellZ + SITE_SEARCH_RADIUS; z++) {
            for (long x = cellX - SITE_SEARCH_RADIUS; x <= cellX + SITE_SEARCH_RADIUS; x++) sites.add(field.plate(seed, x, z));
        }
        return sites;
    }

    private static PlateJunction circumcenter(PlateCandidate a, PlateCandidate b, PlateCandidate c) {
        double ax = a.seedX(), az = a.seedZ();
        double ux = b.seedX() - ax, uz = b.seedZ() - az;
        double vx = c.seedX() - ax, vz = c.seedZ() - az;
        double denominator = 2.0 * (ux * vz - uz * vx);
        if (Math.abs(denominator) < 1.0e-9) return null;
        double uSquared = ux * ux + uz * uz;
        double vSquared = vx * vx + vz * vz;
        double x = ax + (uSquared * vz - vSquared * uz) / denominator;
        double z = az + (ux * vSquared - vx * uSquared) / denominator;
        return new PlateJunction(x, z, a.key(), b.key(), c.key());
    }

    private static boolean isVoronoiVertex(V2PlateField field, long seed, PlateJunction junction,
                                           PlateCandidate a, PlateCandidate b, PlateCandidate c) {
        double radiusSquared = squareDistance(junction, a);
        if (!sameDistance(radiusSquared, squareDistance(junction, b))
                || !sameDistance(radiusSquared, squareDistance(junction, c))) return false;
        double spacing = field.parameters().spacingBlocks();
        long minCellX = floorCell((junction.xBlocks() - SITE_SEARCH_RADIUS * spacing) / spacing);
        long maxCellX = floorCell((junction.xBlocks() + SITE_SEARCH_RADIUS * spacing) / spacing);
        long minCellZ = floorCell((junction.zBlocks() - SITE_SEARCH_RADIUS * spacing) / spacing);
        long maxCellZ = floorCell((junction.zBlocks() + SITE_SEARCH_RADIUS * spacing) / spacing);
        for (long z = minCellZ; z <= maxCellZ; z++) {
            for (long x = minCellX; x <= maxCellX; x++) {
                PlateCandidate other = field.plate(seed, x, z);
                if (other.cellX() == a.cellX() && other.cellZ() == a.cellZ()
                        || other.cellX() == b.cellX() && other.cellZ() == b.cellZ()
                        || other.cellX() == c.cellX() && other.cellZ() == c.cellZ()) continue;
                double otherDistance = squareDistance(junction, other);
                double tolerance = Math.max(1.0e-5, radiusSquared * 1.0e-10);
                if (Math.abs(otherDistance - radiusSquared) <= tolerance || otherDistance < radiusSquared - tolerance) return false;
            }
        }
        PlateCandidate.Key owner = field.exhaustiveOwner(seed, junction.xBlocks(), junction.zBlocks(), OWNER_CHECK_RADIUS);
        return owner.equals(a.key()) || owner.equals(b.key()) || owner.equals(c.key());
    }

    private static double squareDistance(PlateJunction junction, PlateCandidate plate) {
        double dx = junction.xBlocks() - plate.seedX();
        double dz = junction.zBlocks() - plate.seedZ();
        return dx * dx + dz * dz;
    }

    private static boolean sameDistance(double left, double right) {
        return Math.abs(left - right) <= Math.max(1.0e-5, Math.max(left, right) * 1.0e-10);
    }

    private static String key(PlateJunction junction) {
        PlateCandidate.Key[] keys = {junction.plateA(), junction.plateB(), junction.plateC()};
        java.util.Arrays.sort(keys, Comparator.comparingLong(PlateCandidate.Key::cellX)
                .thenComparingLong(PlateCandidate.Key::cellZ));
        return Double.doubleToLongBits(junction.xBlocks()) + ":" + Double.doubleToLongBits(junction.zBlocks())
                + ":" + keys[0] + ":" + keys[1] + ":" + keys[2];
    }

    private static long floorCell(double value) {
        if (!Double.isFinite(value) || value < -(1L << 52) + 4 || value > (1L << 52) - 4) {
            throw new IllegalArgumentException("coordinate out of range");
        }
        return (long) Math.floor(value);
    }
}
