package com.geogenesis.worldgen.terrain.v2;

/** Exact three-site Voronoi vertex candidate; higher-order ties are excluded. */
public record PlateJunction(double xBlocks, double zBlocks, PlateCandidate.Key plateA,
                            PlateCandidate.Key plateB, PlateCandidate.Key plateC) {
}
