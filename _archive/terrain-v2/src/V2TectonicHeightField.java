package com.geogenesis.worldgen.terrain.v2;

import java.util.Objects;

/** Keeps the established base elevation separate from optional tectonic-response deltas. */
public final class V2TectonicHeightField {
    public record Sample(double baseE, double orogenicE, double finalE,
                         V2BaseHeightField.Sample base, V2OrogenicResponseField.Sample response) {
    }

    private final V2BaseHeightField base;
    /** Alternative base source; non-null when built from a raw elevation field. */
    private final V2ScalarField baseScalar;

    public V2TectonicHeightField(V2BaseHeightField base) {
        this.base = Objects.requireNonNull(base, "base");
        this.baseScalar = null;
    }

    /**
     * Composite over an arbitrary base-elevation field, such as the reference-shaped banded base.
     * The structured {@link V2BaseHeightField.Sample} is not available on this path and is recorded
     * as null; consumers must read {@code baseE()}, not {@code base()}.
     */
    public V2TectonicHeightField(V2ScalarField baseScalar) {
        this.base = null;
        this.baseScalar = Objects.requireNonNull(baseScalar, "baseScalar");
    }

    private double baseEAt(long seed, double xBlocks, double zBlocks) {
        return baseScalar != null
                ? baseScalar.sample(seed, xBlocks, zBlocks)
                : base.sample(seed, xBlocks, zBlocks).baseE();
    }

    public Sample sample(long seed, double xBlocks, double zBlocks,
                         V2OrogenicResponseField.Prepared prepared, boolean enabled) {
        double baseE = baseEAt(seed, xBlocks, zBlocks);
        V2OrogenicResponseField.Sample responseSample = prepared.sample(xBlocks, zBlocks);
        double delta = enabled ? responseSample.orogenicE() : 0.0;
        return new Sample(baseE, delta, baseE + delta, null, responseSample);
    }

    public SubductionSample sample(long seed, double xBlocks, double zBlocks,
                                   V2OrogenicResponseField.Prepared orogenic,
                                   V2SubductionField.Prepared subduction,
                                   boolean orogenicEnabled, boolean subductionEnabled) {
        double baseE = baseEAt(seed, xBlocks, zBlocks);
        V2OrogenicResponseField.Sample orogenicSample = orogenic.sample(xBlocks, zBlocks);
        V2SubductionField.Sample subductionSample = subduction.sample(xBlocks, zBlocks);
        double orogenicDelta = orogenicEnabled ? orogenicSample.orogenicE() : 0.0;
        double subductionDelta = subductionEnabled ? subductionSample.subductionE() : 0.0;
        return new SubductionSample(baseE, orogenicDelta, subductionSample,
                subductionDelta, baseE + orogenicDelta + subductionDelta, null);
    }

    public DivergenceSample sample(long seed, double xBlocks, double zBlocks,
                                   V2OrogenicResponseField.Prepared orogenic,
                                   V2SubductionField.Prepared subduction,
                                   V2DivergenceResponseField.Prepared divergence,
                                   boolean orogenicEnabled, boolean subductionEnabled,
                                   boolean divergenceEnabled) {
        double baseE = baseEAt(seed, xBlocks, zBlocks);
        V2OrogenicResponseField.Sample orogenicSample = orogenic.sample(xBlocks, zBlocks);
        V2SubductionField.Sample subductionSample = subduction.sample(xBlocks, zBlocks);
        V2DivergenceResponseField.Sample divergenceSample = divergence.sample(xBlocks, zBlocks);
        double orogenicDelta = orogenicEnabled ? orogenicSample.orogenicE() : 0.0;
        double subductionDelta = subductionEnabled ? subductionSample.subductionE() : 0.0;
        double divergenceDelta = divergenceEnabled ? divergenceSample.divergenceE() : 0.0;
        return new DivergenceSample(baseE, orogenicDelta, subductionSample,
                subductionDelta, divergenceSample, divergenceDelta,
                baseE + orogenicDelta + subductionDelta + divergenceDelta, null);
    }

    /**
     * Composite sample with ridged relief modulation and domain warp on the tectonic responses.
     *
     * <p>Both reference projects bend mountain belts by warping the sample coordinate before
     * reading tectonic fields; without it a boundary-following uplift is geometrically straight and
     * reads as a drawn border. The warp is applied to the response lookups only, never to base
     * elevation, so the coastline is still decided by the same base field plus a warped response.</p>
     *
     * <p>Requires the prepared response windows to extend by at least the warp amplitude, otherwise
     * a displaced sample can fall outside them. Callers must pass a widened window; the preview
     * helpers do this automatically.</p>
     */
    public RoughSample sample(long seed, double xBlocks, double zBlocks,
                              V2OrogenicResponseField.Prepared orogenic,
                              V2SubductionField.Prepared subduction,
                              V2DivergenceResponseField.Prepared divergence,
                              V2RoughnessField roughness,
                              boolean orogenicEnabled, boolean subductionEnabled,
                              boolean divergenceEnabled) {
        return sample(seed, xBlocks, zBlocks, orogenic, subduction, divergence, roughness, true,
                orogenicEnabled, subductionEnabled, divergenceEnabled);
    }

    /**
     * @param warpResponses when false the response fields are read at the undisplaced coordinate,
     *                      which reproduces the earlier composite exactly
     */
    public RoughSample sample(long seed, double xBlocks, double zBlocks,
                              V2OrogenicResponseField.Prepared orogenic,
                              V2SubductionField.Prepared subduction,
                              V2DivergenceResponseField.Prepared divergence,
                              V2RoughnessField roughness, boolean warpResponses,
                              boolean orogenicEnabled, boolean subductionEnabled,
                              boolean divergenceEnabled) {
        // The reference warps the coordinate before reading its base grid, so a coarse lattice does
        // not leave straight coastline segments; the same warp is applied here when it is enabled.
        double[] baseCoordinate = warpResponses
                ? roughness.warpBase(seed, xBlocks, zBlocks)
                : new double[]{xBlocks, zBlocks};
        double baseE = baseEAt(seed, baseCoordinate[0], baseCoordinate[1]);
        double[] warped = warpResponses
                ? roughness.warp(seed, xBlocks, zBlocks)
                : new double[]{xBlocks, zBlocks};
        V2OrogenicResponseField.Sample orogenicSample = orogenic.sample(warped[0], warped[1]);
        V2SubductionField.Sample subductionSample = subduction.sample(warped[0], warped[1]);
        V2DivergenceResponseField.Sample divergenceSample = divergence.sample(warped[0], warped[1]);
        double orogenicDelta = orogenicEnabled ? orogenicSample.orogenicE() : 0.0;
        double subductionDelta = subductionEnabled ? subductionSample.subductionE() : 0.0;
        double divergenceDelta = divergenceEnabled ? divergenceSample.divergenceE() : 0.0;
        double responseSum = orogenicDelta + subductionDelta + divergenceDelta;
        double factor = roughness.factor(seed, xBlocks, zBlocks, responseSum);
        double modulatedResponse = responseSum * factor;
        DivergenceSample plain = new DivergenceSample(baseE, orogenicDelta,
                subductionSample, subductionDelta, divergenceSample, divergenceDelta,
                baseE + responseSum, null);
        return new RoughSample(baseE, orogenicDelta, subductionDelta, divergenceDelta,
                responseSum, factor, modulatedResponse, baseE + modulatedResponse,
                null, roughness.activation(responseSum), plain);
    }

    /** Composite with relief modulation, keeping both the raw and modulated response totals. */
    public record RoughSample(double baseE, double orogenicE, double subductionE, double divergenceE,
                              double rawResponseE, double roughnessFactor,
                              double modulatedResponseE, double finalE,
                              V2BaseHeightField.Sample base, double roughnessActivation,
                              DivergenceSample unmodulated) {
    }

    public record SubductionSample(double baseE, double orogenicE,
                                   V2SubductionField.Sample subduction,
                                   double subductionE, double finalE,
                                   V2BaseHeightField.Sample base) {
    }

    public record DivergenceSample(double baseE, double orogenicE,
                                   V2SubductionField.Sample subduction,
                                   double subductionE,
                                   V2DivergenceResponseField.Sample divergence,
                                   double divergenceE, double finalE,
                                   V2BaseHeightField.Sample base) {
    }
}
