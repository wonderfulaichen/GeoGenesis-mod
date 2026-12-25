package com.geogenesis.worldgen.terrain.v2;

import java.util.List;

/**
 * Complete Voronoi edges found in a padded enumeration window.
 *
 * <p>{@code openPairs} counts plate pairs with only one vertex inside the padded window;
 * their edge is incomplete and is deliberately not emitted. {@code ambiguousPairs} counts
 * pairs with more than two vertices, which would violate the geometry invariant and is
 * normally zero. Both counters exist so checks and previews can report the state instead
 * of silently guessing an endpoint.</p>
 */
public record PlateEdgeSet(List<PlateEdge> edges, int openPairs, int ambiguousPairs) {
    public PlateEdgeSet {
        edges = List.copyOf(edges);
        if (openPairs < 0 || ambiguousPairs < 0) throw new IllegalArgumentException("pair counters must be non-negative");
    }
}
