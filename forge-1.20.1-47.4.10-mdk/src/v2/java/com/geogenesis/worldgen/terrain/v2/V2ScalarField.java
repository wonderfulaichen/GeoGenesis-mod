package com.geogenesis.worldgen.terrain.v2;

/** A deterministic scalar field sampled in absolute Minecraft-block coordinates. */
@FunctionalInterface
public interface V2ScalarField {
    double sample(long seed, double xBlocks, double zBlocks);
}
