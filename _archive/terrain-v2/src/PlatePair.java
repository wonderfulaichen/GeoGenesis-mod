package com.geogenesis.worldgen.terrain.v2;

import java.util.Comparator;

/**
 * Canonical unordered pair of plate keys. Ordering is by {@code (cellX, cellZ)} so the
 * pair survives traversal order, window splits and parallel execution unchanged.
 */
public record PlatePair(PlateCandidate.Key low, PlateCandidate.Key high) {
    private static final Comparator<PlateCandidate.Key> KEY_ORDER =
            Comparator.comparingLong(PlateCandidate.Key::cellX)
                    .thenComparingLong(PlateCandidate.Key::cellZ);

    public PlatePair {
        if (low == null || high == null) throw new IllegalArgumentException("plate pair keys are required");
        if (KEY_ORDER.compare(low, high) >= 0) throw new IllegalArgumentException("plate pair keys must be strictly ordered");
    }

    public static PlatePair of(PlateCandidate.Key left, PlateCandidate.Key right) {
        return KEY_ORDER.compare(left, right) <= 0
                ? new PlatePair(left, right)
                : new PlatePair(right, left);
    }

    public static Comparator<PlatePair> order() {
        return Comparator.comparing(PlatePair::low, KEY_ORDER).thenComparing(PlatePair::high, KEY_ORDER);
    }

    public boolean contains(PlateCandidate.Key key) {
        return low.equals(key) || high.equals(key);
    }
}
