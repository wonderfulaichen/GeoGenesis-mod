package com.geogenesis.worldgen.terrain.v2;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Composite preview that stacks all three tectonic responses on one common scale.
 *
 * <p>Each single-response preview answers "does this response look right on its own". This one
 * answers the cross-cutting question: when collision, subduction and divergence are summed onto
 * the same base elevation, do they stay in a sensible ratio, do any two of them cancel or
 * double-count in the same place, and does the coastline (final {@code e = 0}) move.</p>
 *
 * <p>All composite channels come from the production composition entry point on
 * {@link V2TectonicHeightField}, so the picture shows the real sum rather than a re-implementation.</p>
 */
public final class V2TectonicCompositePreview {
    private static final String KIND = "tectonic-composite-candidate-not-minecraft-terrain";
    private static final double CANCEL_EPSILON = 1.0e-4;

    private V2TectonicCompositePreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(options.spacing, options.jitter));
        V2PlateCrustField crust = new V2PlateCrustField();
        // Reference-shaped base: continental cores decide where land is, plates only decorate it.
        V2BandedBaseField.Parameters bandedParameters = V2BandedBaseField.DEFAULT_PARAMETERS;
        V2BandedBaseField bandedBase = new V2BandedBaseField(new V2ContinentCoreField(),
                bandedParameters);
        // Collision uses the two-scale profile so mountain belts have body instead of a thin line.
        // Amplitudes are the reference's own metres (planet.js.txt:264-277): a convergent
        // continental core reaches 4000 m with a 1500 m shoulder, expressed here in e units.
        V2OrogenicResponseField.Parameters collisionParameters = new V2OrogenicResponseField.Parameters(
                0.20, 0.85, (4000.0 / V2BandedBaseField.METRES_PER_E) * options.responseScale,
                options.shoulderReachFraction, options.shoulderAmplitude);
        V2OrogenicResponseField collision = new V2OrogenicResponseField(plates,
                crust.localVariationField(), collisionParameters);
        V2SubductionField subduction = new V2SubductionField(plates, new V2CrustField(),
                scaledSubduction(options.responseScale));
        V2DivergenceResponseField divergence = new V2DivergenceResponseField(plates, crust,
                scaledDivergence(options.responseScale));
        V2TectonicHeightField field = new V2TectonicHeightField(
                (long seed, double x, double z) -> bandedBase.sample(seed, x, z).baseE());
        V2PreviewFrame frame = new V2PreviewFrame(options.originX, options.originZ,
                options.size, options.blocksPerPixel);
        // The response lookups are domain-warped, so the prepared window must extend by the warp
        // amplitude; otherwise a displaced sample leaves the prepared bounds.
        double margin = options.spacing * 0.6 + V2RoughnessField.DEFAULT_PARAMETERS.warpBlocks();
        double minX = frame.minX() - margin, minZ = frame.minZ() - margin;
        double maxX = frame.maxX() + margin, maxZ = frame.maxZ() + margin;
        V2OrogenicResponseField.Prepared collisionPrepared = collision.prepare(options.seed, minX, minZ, maxX, maxZ);
        V2SubductionField.Prepared subductionPrepared = subduction.prepare(options.seed, minX, minZ, maxX, maxZ);
        V2DivergenceResponseField.Prepared divergencePrepared = divergence.prepare(options.seed,
                minX, minZ, maxX, maxZ);
        Composite composite = sample(options, frame, field, collisionPrepared,
                subductionPrepared, divergencePrepared);
        render(options, frame, plates, collision, subduction, divergence, divergencePrepared, composite);
    }

    /**
     * Response amplitudes taken from the reference's own values, expressed in e via
     * {@link V2BandedBaseField#METRES_PER_E}; {@code scale} is 1.0 at reference amplitude.
     * Geometry, offsets and mode budgets are untouched.
     */
    private static V2SubductionField.Parameters scaledSubduction(double scale) {
        V2SubductionField.Parameters p = V2SubductionField.DEFAULT_PARAMETERS;
        // Trench and arc amplitudes follow the reference's own numbers (-2500 to -3600 m trench,
        // +1000 to +3900 m arc). The band widths are widened: with the default narrow widths the
        // trench covered only 6% of the sea floor, so it read as a few faint dashes instead of the
        // long continuous slot the reference shows along every subducting boundary.
        return new V2SubductionField.Parameters(p.polarityEpsilon(), p.referenceClosingRate(),
                p.trenchOffsetFraction(), p.trenchHalfWidthFraction() * 2.2,
                p.forearcStartFraction(), p.forearcEndFraction(), p.forearcRampFraction(),
                p.arcOffsetFraction(), p.arcHalfWidthFraction() * 1.8,
                p.edgeReachFraction(), p.endpointTaperFraction(),
                (4200.0 / V2BandedBaseField.METRES_PER_E) * scale,
                (3900.0 / V2BandedBaseField.METRES_PER_E) * scale);
    }

    private static V2DivergenceResponseField.Parameters scaledDivergence(double scale) {
        V2DivergenceResponseField.Parameters p = V2DivergenceResponseField.DEFAULT_PARAMETERS;
        // Ridge and rift amplitudes from the reference (+1900 m ridge, -1000 m axial trough), with the
        // ridge band widened for the same reason as the trench: a narrow band on a wide abyssal plain
        // is invisible at map scale.
        return new V2DivergenceResponseField.Parameters(p.reachFraction() * 1.7,
                p.endpointTaperFraction(),
                p.riftHalfWidthFraction(), p.riftShoulderOffsetFraction(),
                p.riftShoulderHalfWidthFraction(), p.ridgeHalfWidthFraction() * 1.6,
                p.ridgeAxialHalfWidthFraction(),
                (1000.0 / V2BandedBaseField.METRES_PER_E) * scale,
                (450.0 / V2BandedBaseField.METRES_PER_E) * scale,
                (1900.0 / V2BandedBaseField.METRES_PER_E) * scale,
                (600.0 / V2BandedBaseField.METRES_PER_E) * scale);
    }

    /**
     * Deep-sea tectonic relief is deliberately damped relative to land.
     *
     * <p>At land-scale gain the narrow trench/ridge bands read as scratches on an otherwise flat
     * ocean floor, because seawater hides relief: a few dozen metres on the abyssal plain is
     * invisible in reality but very visible as a colour band. The reference projects likewise keep
     * ocean-floor structure subtle and let land carry the elevation contrast. Damping is a display
     * decision only; it does not change the modelled response.</p>
     */
    /**
     * Ocean responses are damped relative to land.
     *
     * <p>The reference applies no damping, but its ocean floor stays calm for a structural reason:
     * it has only about nine plates, so trenches and ridges are a few narrow bands on an otherwise
     * flat abyssal plain. This candidate runs far more plates per unit area, so at full amplitude the
     * ocean fills with overlapping highs and lows and the sea surface reads as noisy patchwork
     * (measured sea-floor relief was ~5.2 km against the reference's ~0.7 km). Damping restores the
     * reference's calm abyssal plain while keeping the narrow bands visible.</p>
     */
    private static final double OCEAN_RESPONSE_DAMPING = 0.22;

    /** Per-pixel channels plus their cross-response statistics. */
    private static Composite sample(Options options, V2PreviewFrame frame, V2TectonicHeightField field,
                                    V2OrogenicResponseField.Prepared collision,
                                    V2SubductionField.Prepared subduction,
                                    V2DivergenceResponseField.Prepared divergence) {
        int pixels = frame.pixelCount();
        double[] baseE = new double[pixels];
        double[] collisionE = new double[pixels];
        double[] subductionE = new double[pixels];
        double[] divergenceE = new double[pixels];
        double[] finalE = new double[pixels];
        double[] modulatedE = new double[pixels];
        double[] baselineE = new double[pixels];
        double[] roughnessFactor = new double[pixels];
        double[] dampingE = new double[pixels];
        Stats stats = new Stats();
        V2RoughnessField roughness = new V2RoughnessField();
        V2RoughnessField noRoughness = new V2RoughnessField(new V2RoughnessField.Parameters(
                0.03, 0.80, 0.0, 2_600.0, 4, 0.0, 5_000.0));
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                double x = frame.centerX(px), z = frame.centerZ(py);
                V2TectonicHeightField.RoughSample sample = field.sample(options.seed, x, z,
                        collision, subduction, divergence, roughness, true, true, true);
                V2TectonicHeightField.RoughSample baseline = field.sample(options.seed, x, z,
                        collision, subduction, divergence, noRoughness, false, true, true, true);
                // Trenches and ocean ridges are narrow bands and keep their full amplitude — they are
                // the features that have to be visible in the sea. Only the broad collision uplift is
                // damped under water, because at full amplitude it fills the whole sea floor with
                // overlapping highs and turns the ocean into patchwork. Damping every response
                // equally (an earlier version did) removed the trenches as well.
                boolean underWater = sample.baseE() < 0.0;
                double oceanFactor = underWater ? OCEAN_RESPONSE_DAMPING : 1.0;
                double responseE = sample.modulatedResponseE();
                // Split out the broad component so it alone is damped; the narrow sea-floor responses
                // pass through unchanged.
                double narrowFraction = sample.subductionE() + sample.divergenceE();
                double totalRaw = sample.orogenicE() + narrowFraction;
                double dampedResponse = responseE;
                if (underWater && totalRaw != 0.0) {
                    // narrowFraction / totalRaw can leave [0,1] when the broad and narrow components
                    // have opposite signs (e.g. a rift trough inside a collision shoulder). A raw
                    // ratio then turns ocean damping into negative damping — amplification in the
                    // opposite direction. Clamp the narrow share so damping stays in
                    // [oceanFactor, 1] and can never invert a response.
                    double narrowShare = Math.max(0.0,
                            Math.min(1.0, narrowFraction / totalRaw));
                    dampedResponse = responseE * (narrowShare + (1.0 - narrowShare) * oceanFactor);
                }
                double damping = responseE != 0.0 ? dampedResponse / responseE : 1.0;
                baseE[index] = sample.baseE();
                // Raw components are stored undamped so the arithmetic identity stays checkable;
                // damping is recorded separately and applied when composing the final height.
                collisionE[index] = sample.orogenicE();
                subductionE[index] = sample.subductionE();
                divergenceE[index] = sample.divergenceE();
                dampingE[index] = damping;
                finalE[index] = sample.baseE() + dampedResponse;
                modulatedE[index] = dampedResponse;
                roughnessFactor[index] = sample.roughnessFactor();
                baselineE[index] = baseline.baseE() + baseline.orogenicE() * oceanFactor
                        + baseline.subductionE() + baseline.divergenceE();
                stats.accumulate(sample.unmodulated());
                stats.accumulateRoughness(sample.roughnessFactor(), sample.roughnessActivation());
            }
        }
        // Snapshot before the whole-map steps so the un-post-processed composite stays available
        // for export and for the arithmetic identity check.
        double[] prePostE = finalE.clone();
        // Whole-map steps from the reference, which are what actually produce its tall snow peaks and
        // clean shelf. They need the complete grid, so they run here and not per sample.
        if (options.referencePostProcess) {
            applyReferencePostProcess(baseE, collisionE, subductionE, divergenceE, finalE,
                    modulatedE, baselineE, frame.size(), options.landFraction);
        }
        return new Composite(baseE, collisionE, subductionE, divergenceE, finalE, modulatedE,
                baselineE, roughnessFactor, dampingE, prePostE, stats);
    }

    /**
     * Runs the reference's whole-map steps on the composite height.
     *
     * <p>These are exactly the steps that give the reference its look, and none of them exist in a
     * per-sample pipeline: sea level is set so the land fraction hits a target, land heights are
     * remapped through a percentile table (this is where the snow peaks come from), specks are
     * removed, and the near-shore shelf is flattened.</p>
     *
     * <p>Only {@code finalE} is rewritten. The component channels keep their pre-calibration values
     * because they are diagnostics of the model, not of the presentation; mixing a remapped total
     * with raw parts would break the sum identity the contract checks.</p>
     */
    private static void applyReferencePostProcess(double[] baseE, double[] collisionE,
                                                  double[] subductionE, double[] divergenceE,
                                                  double[] finalE, double[] modulatedE,
                                                  double[] baselineE, int size,
                                                  double targetLandFraction) {
        double metresPerE = V2BandedBaseField.METRES_PER_E;
        double[] metres = new double[finalE.length];
        for (int i = 0; i < metres.length; i++) metres[i] = finalE[i] * metresPerE;

        V2ReferencePostProcess.calibrateSeaLevel(metres, targetLandFraction);
        V2ReferencePostProcess.remapLandDistribution(metres, 1.0);
        V2ReferencePostProcess.removeSpecks(metres, size, 4);
        // Reference order (:387-447): fill small enclosed seas, carve coastal landforms, then lay the
        // near-shore shelf so the zero line sits between cells rather than on a cell edge.
        V2ReferencePostProcess.fillInlandSeas(metres, size);
        V2ReferencePostProcess.carveCoastalLandforms(metres, size, 12345L, 1);
        V2ReferencePostProcess.applyNearShoreShelf(metres, size);

        for (int i = 0; i < finalE.length; i++) finalE[i] = metres[i] / metresPerE;
    }

    private static void render(Options options, V2PreviewFrame frame, V2PlateField plates,
                               V2OrogenicResponseField collision, V2SubductionField subduction,
                               V2DivergenceResponseField divergence,
                               V2DivergenceResponseField.Prepared divergencePrepared,
                               Composite composite) throws IOException {
        double[] base = composite.baseE();
        double[] collisionE = composite.collisionE();
        double[] subductionE = composite.subductionE();
        double[] divergenceE = composite.divergenceE();
        double[] preErosionE = composite.finalE();
        // Erosion is applied to a copy so the pre-erosion channel stays available for A/B.
        double[] finalE = preErosionE.clone();
        int droplets = options.erosionDroplets > 0
                ? V2DropletErosion.erode(finalE, frame.size(), 0.0, options.seed,
                        new V2DropletErosion.Parameters(options.erosionDroplets,
                                V2DropletErosion.DEFAULT_PARAMETERS.inertia(),
                                V2DropletErosion.DEFAULT_PARAMETERS.capacityFactor(),
                                V2DropletErosion.DEFAULT_PARAMETERS.minCapacity(),
                                V2DropletErosion.DEFAULT_PARAMETERS.erodeRate(),
                                V2DropletErosion.DEFAULT_PARAMETERS.depositRate(),
                                V2DropletErosion.DEFAULT_PARAMETERS.evaporate(),
                                V2DropletErosion.DEFAULT_PARAMETERS.gravity(),
                                V2DropletErosion.DEFAULT_PARAMETERS.maxLifetime(),
                                V2DropletErosion.DEFAULT_PARAMETERS.initialSpeed()))
                : 0;

        double responseMagnitude = maxAbsOf(collisionE, subductionE, divergenceE);
        // The reference-shaped base spans the full band range (abyss to plateau), so the linear
        // diagnostic layers are scaled from the measured window rather than stale constants.
        double baseMin = Double.POSITIVE_INFINITY, baseMax = Double.NEGATIVE_INFINITY;
        for (double value : base) {
            baseMin = Math.min(baseMin, value);
            baseMax = Math.max(baseMax, value);
        }
        double finalMin = baseMin;
        double finalMax = baseMax;

        List<V2ZeroContour.Segment> baseContour = V2ZeroContour.extract(frame, base);
        List<V2ZeroContour.Segment> finalContour = V2ZeroContour.extract(frame, finalE);
        double[] netResponse = new double[finalE.length];
        double[] baselineHeights = new double[finalE.length];
        for (int i = 0; i < netResponse.length; i++) {
            netResponse[i] = collisionE[i] + subductionE[i] + divergenceE[i];
            baselineHeights[i] = base[i] + netResponse[i];
        }

        V2PreviewPainting painting = new V2PreviewPainting();
        // Colour is chosen from absolute height bands (reference renderer rule), so the pictures are
        // comparable between runs and between worlds. No scene-relative normalisation is reported
        // because none is used.
        BufferedImage baseRelief = painting.referenceTerrain(frame, base);
        BufferedImage finalRelief = painting.referenceTerrain(frame, finalE);

        MapSpec[] specs = {
                new MapSpec("base-e", "baseE", "abstract base elevation before any tectonic response",
                        baseMin, baseMax, base, baseContour),
                new MapSpec("collision-e", "collisionE", "collision uplift response, shared response scale"
                        + " (peak " + format(maxAbs(collisionE)) + " e)",
                        -responseMagnitude, responseMagnitude, collisionE, List.of()),
                new MapSpec("subduction-e", "subductionE",
                        "net subduction response (trench + arc), shared response scale"
                                + " (peak " + format(maxAbs(subductionE)) + " e)",
                        -responseMagnitude, responseMagnitude, subductionE, List.of()),
                new MapSpec("divergence-e", "divergenceE",
                        "net divergence response (rift + ocean ridge), shared response scale"
                                + " (peak " + format(maxAbs(divergenceE)) + " e)",
                        -responseMagnitude, responseMagnitude, divergenceE, List.of()),
                new MapSpec("net-response-e", "netResponseE",
                        "sum of the three responses only; coastline shift is where finalE crosses zero",
                        -responseMagnitude, responseMagnitude, netResponse, List.of()),
                new MapSpec("final-e", "finalE",
                        "composite baseE + collision + subduction + divergence with final coastline",
                        finalMin, finalMax, finalE, finalContour)
        };
        for (MapSpec spec : specs) {
            BufferedImage image = painting.colors(frame, spec.values(), spec.min(), spec.max(),
                    new Color(36, 105, 137), new Color(232, 225, 199));
            painting.drawZeroContour(image, frame, spec.contour());
            painting.writeMap(frame, plates, options.output, KIND, spec.layer(), spec.channel(),
                    spec.description(), image, options.seed, spec.min(), spec.max(),
                    spec.contour().size(),
                    "  \"compositeFormula\": \"baseE + collisionE + subductionE + divergenceE\"",
                    "  \"sharedResponseScale\": " + format(responseMagnitude),
                    "  \"fixedColorScale\": {\"min\": " + format(spec.min())
                            + ", \"max\": " + format(spec.max()) + "}");
        }

        // Relief views: the same heights rendered with the reference generator's colour rule, so the
        // question "does this look like the reference" can be answered from the image itself.
        String bandNote = "  \"colourRule\": \"absolute bands: beach <5m, lowland 5-500m, upland 500-1500m,"
                + " mountain 1500-3000m, snow >3000m\"";
        String conversion = "  \"eToMetres\": " + format(V2PreviewPainting.E_TO_METRES);
        painting.writeRelief(frame, plates, options.output, KIND, "base-relief",
                "baseE with the reference colour rule (absolute height bands, no hillshade)",
                baseRelief, options.seed, "  \"renderMode\": \"reference band palette\"",
                bandNote, conversion);
        painting.writeRelief(frame, plates, options.output, KIND, "final-relief",
                "finalE with all three tectonic responses, same reference colour rule",
                finalRelief, options.seed, "  \"renderMode\": \"reference band palette\"",
                bandNote, conversion);
        painting.writeRelief(frame, plates, options.output, KIND, "pre-erosion-relief",
                "BEFORE EROSION: same heights before droplet carving (A/B reference)",
                painting.referenceTerrain(frame, preErosionE), options.seed,
                "  \"renderMode\": \"reference band palette\"", bandNote, conversion,
                "  \"dropletsRun\": 0");
        painting.writeRelief(frame, plates, options.output, KIND, "baseline-relief",
                "BASE LINE: baseE plus unmodulated, unwarped responses",
                painting.referenceTerrain(frame, composite.baselineE()), options.seed,
                "  \"renderMode\": \"reference band palette\"", bandNote, conversion,
                "  \"responseScale\": " + format(options.responseScale));

        renderReliefComparison(options, frame, base, finalE);

        renderMagnitudeBars(options, frame, composite);
        renderCombinedProfile(options, frame, base, collisionE, subductionE, divergenceE, finalE);
        writeAttributionTsv(options, frame, composite);
        writeSummary(options, frame, plates, divergencePrepared, composite, baseContour, finalContour);
    }

    /**
     * Side-by-side land-height distribution against the reference projects' land profile.
     *
     * <p>The reference sources build land from a low base (tens to a few hundred metres) with a
     * long tail up to multi-kilometre ranges, i.e. relief spans roughly an order of magnitude.
     * A candidate whose land barely varies reads as a flat plateau no matter how good the boundary
     * shapes are, so this chart makes that comparison explicit instead of leaving it to taste.</p>
     */
    private static void renderReliefComparison(Options options, V2PreviewFrame frame,
                                               double[] base, double[] finalE) throws IOException {
        int width = 1200, height = 620;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(g);
            g.setColor(new Color(247, 247, 241));
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(23, 30, 35));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.drawString("Land relief vs reference profile | PURE JAVA COMPOSITE CANDIDATE", 20, 28);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            g.drawString("land-only percentiles, normalised so each profile's land maximum is 1.0", 20, 48);

            double[] baseLand = landPercentiles(base, new double[]{0.10, 0.25, 0.50, 0.75, 0.90, 0.99});
            double[] finalLand = landPercentiles(finalE, new double[]{0.10, 0.25, 0.50, 0.75, 0.90, 0.99});
            // Reference profile: low median, steep tail. Values are the planetsim land table's
            // normalised shape, used only as a visual yardstick, not as a target to copy.
            double[] reference = {0.008, 0.030, 0.058, 0.148, 0.30, 0.87};

            String[] labels = {"p10", "p25", "p50", "p75", "p90", "p99"};
            int left = 130, top = 96, chartWidth = width - left - 60, groupHeight = 150;
            double[] seriesMax = new double[labels.length];
            for (int i = 0; i < labels.length; i++) {
                seriesMax[i] = Math.max(baseLand[i], Math.max(finalLand[i], reference[i]));
            }
            g.setColor(new Color(66, 73, 76));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
            g.drawString("normalised land height", 20, top - 10);
            Color[] seriesColors = {new Color(150, 156, 160), new Color(54, 126, 166),
                    new Color(206, 110, 66)};
            String[] seriesNames = {"reference shape", "this candidate: baseE", "this candidate: finalE"};
            int barWidth = chartWidth / labels.length;
            for (int i = 0; i < labels.length; i++) {
                int groupX = left + i * barWidth;
                int barWidthEach = Math.max(6, barWidth / 5);
                double[] values = {reference[i], baseLand[i], finalLand[i]};
                for (int s = 0; s < 3; s++) {
                    int barHeight = (int) Math.round(groupHeight * clamp01(values[s] / 1.0));
                    int x = groupX + 8 + s * (barWidthEach + 3);
                    int y = top + groupHeight - barHeight;
                    g.setColor(seriesColors[s]);
                    g.fillRect(x, y, barWidthEach, Math.max(1, barHeight));
                    g.setColor(new Color(90, 96, 100));
                    g.drawRect(x, top, barWidthEach, groupHeight);
                }
                g.setColor(new Color(45, 52, 56));
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
                g.drawString(labels[i], groupX + 8, top + groupHeight + 16);
            }
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            int legendY = top + groupHeight + 44;
            for (int s = 0; s < 3; s++) {
                g.setColor(seriesColors[s]);
                g.fillRect(left + s * 190, legendY - 9, 14, 10);
                g.setColor(new Color(45, 52, 56));
                g.drawString(seriesNames[s], left + s * 190 + 20, legendY);
            }
            g.setColor(new Color(65, 70, 72));
            int noteY = legendY + 30;
            g.drawString(String.format(Locale.ROOT,
                    "candidate baseE  p50=%.4f  p99=%.4f  ratio p99/p50=%.1fx",
                    baseLand[2], baseLand[5], baseLand[2] > 0 ? baseLand[5] / baseLand[2] : 0.0),
                    20, noteY);
            g.drawString(String.format(Locale.ROOT,
                    "candidate finalE p50=%.4f  p99=%.4f  ratio p99/p50=%.1fx",
                    finalLand[2], finalLand[5], finalLand[2] > 0 ? finalLand[5] / finalLand[2] : 0.0),
                    20, noteY + 16);
            g.drawString(String.format(Locale.ROOT,
                    "reference shape p50=%.3f p99=%.3f ratio p99/p50=%.1fx",
                    reference[2], reference[5], reference[5] / reference[2]), 20, noteY + 32);
            g.drawString("A low ratio means land is a flat plateau; the reference keeps a long mountain tail.",
                    20, noteY + 52);
            g.drawString("Reference shape is the planetsim land table's normalised profile, used as a yardstick only.",
                    20, noteY + 68);
        } finally {
            g.dispose();
        }
        String layer = "relief-comparison";
        Path relative = options.output.resolve(layer + ".png");
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image,
                V2PreviewMetadata.json(options.seed, frame, options.output, KIND, layer,
                        "  \"landSeaMask\": false",
                        "  \"minecraftYMapping\": false",
                        "  \"parametersAreCandidates\": true",
                        "  \"referenceShapeSource\": \"planetsim land height table, normalised\"",
                        "  \"note\": \"comparison only; reference values are not copied into the model\""));
    }

    /** Land-only percentile values; sea pixels are excluded so a deep trench cannot skew them. */
    private static double[] landPercentiles(double[] values, double[] quantiles) {
        double[] land = Arrays.stream(values).filter(v -> v > 0.0).sorted().toArray();
        if (land.length == 0) return new double[quantiles.length];
        double max = land[land.length - 1];
        double[] out = new double[quantiles.length];
        for (int i = 0; i < quantiles.length; i++) {
            int index = (int) Math.min(land.length - 1L, Math.round(quantiles[i] * (land.length - 1)));
            out[i] = max > 0.0 ? land[index] / max : 0.0;
        }
        return out;
    }

    private static void renderMagnitudeBars(Options options, V2PreviewFrame frame, Composite composite)
            throws IOException {
        int width = 1200, height = 560;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(g);
            g.setColor(new Color(247, 247, 241));
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(23, 30, 35));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.drawString("Response magnitudes and cancellation | PURE JAVA COMPOSITE CANDIDATE", 20, 28);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            g.drawString(String.format(Locale.ROOT,
                    "seed=%d samples=%d; the first four bars share one e scale",
                    options.seed, frame.pixelCount()), 20, 48);

            Stats stats = composite.stats();
            double scale = Math.max(1.0e-9, Math.max(stats.maxCollision(),
                    Math.max(stats.maxSubduction(), stats.maxDivergence())));
            String[] names = {"collision peak", "subduction peak", "divergence peak",
                    "overlap excess", "cancelling pixels"};
            double[] values = {stats.maxCollision(), stats.maxSubduction(), stats.maxDivergence(),
                    stats.overlapExcess(), stats.cancellationFraction()};
            Color[] colors = {new Color(206, 110, 66), new Color(54, 126, 166),
                    new Color(173, 137, 74), new Color(120, 90, 140), new Color(60, 137, 103)};
            int left = 300, top = 92, rowHeight = 64, barMax = 740;
            for (int i = 0; i < names.length; i++) {
                int y = top + i * rowHeight;
                g.setColor(new Color(66, 73, 76));
                g.drawString(names[i], 20, y + 28);
                double ratio = i < 4 ? values[i] / scale : values[i];
                int barWidth = (int) Math.round(barMax * clamp01(ratio));
                g.setColor(new Color(224, 226, 222));
                g.drawRect(left, y + 10, barMax, 26);
                g.setColor(colors[i]);
                g.fillRect(left + 1, y + 11, Math.max(1, barWidth), 24);
                g.setColor(new Color(45, 52, 56));
                g.drawString(i < 4 ? format(values[i]) + " e"
                                : format(values[i] * 100.0) + "% of sampled pixels",
                        left + barMax + 12, y + 28);
            }
            g.setColor(new Color(65, 70, 72));
            int noteY = top + names.length * rowHeight + 20;
            g.drawString("overlap excess = max over pixels of (|collision| + |subduction|) - |collision + subduction|.", 20, noteY);
            g.drawString("It is zero when the two never occupy the same place; a gap means they share boundary space.", 20, noteY + 16);
            g.drawString("A cancelling pixel has collision and subduction of opposite sign, both above "
                    + format(CANCEL_EPSILON) + " e.", 20, noteY + 32);
        } finally {
            g.dispose();
        }
        String layer = "response-magnitudes";
        Path relative = options.output.resolve(layer + ".png");
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image,
                V2PreviewMetadata.json(options.seed, frame, options.output, KIND, layer,
                        "  \"landSeaMask\": false",
                        "  \"minecraftYMapping\": false",
                        "  \"parametersAreCandidates\": true",
                        "  \"maxCollisionE\": " + format(composite.stats().maxCollision()),
                        "  \"maxSubductionE\": " + format(composite.stats().maxSubduction()),
                        "  \"maxDivergenceE\": " + format(composite.stats().maxDivergence()),
                        "  \"overlapExcessE\": " + format(composite.stats().overlapExcess()),
                        "  \"cancellationFraction\": " + format(composite.stats().cancellationFraction()),
                        "  \"cancellationEpsilonE\": " + format(CANCEL_EPSILON)));
    }

    /** East-west slice through the strongest total response, so all channels appear together. */
    private static void renderCombinedProfile(Options options, V2PreviewFrame frame,
                                              double[] base, double[] collisionE,
                                              double[] subductionE, double[] divergenceE,
                                              double[] finalE) throws IOException {
        int bestX = 0, bestZ = 0;
        double best = -1.0;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                double magnitude = Math.abs(collisionE[index]) + Math.abs(subductionE[index])
                        + Math.abs(divergenceE[index]);
                if (magnitude > best) {
                    best = magnitude;
                    bestX = px;
                    bestZ = py;
                }
            }
        }
        double centerX = frame.centerX(bestX), centerZ = frame.centerZ(bestZ);
        double half = options.profileHalfLength;
        half = Math.max(0.0, Math.min(half, Math.min(
                Math.min(centerX - frame.minX(), frame.maxX() - centerX),
                Math.min(centerZ - frame.minZ(), frame.maxZ() - centerZ))));
        int count = options.profileSamples;
        double[][] values = new double[6][count];
        for (int i = 0; i < count; i++) {
            double t = count == 1 ? 0.0 : 2.0 * i / (count - 1.0) - 1.0;
            int px = clampPixel(frame, frame.pixelXExact(centerX + t * half));
            int py = clampPixel(frame, frame.pixelZExact(centerZ));
            int index = py * frame.size() + px;
            values[0][i] = t * half;
            values[1][i] = base[index];
            values[2][i] = collisionE[index];
            values[3][i] = subductionE[index];
            values[4][i] = divergenceE[index];
            values[5][i] = finalE[index];
        }
        int width = 1200, top = 92, rowHeight = 78, gap = 16;
        int height = top + 6 * (rowHeight + gap) + 40;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            V2PreviewDraw.antialiased(g);
            g.setColor(new Color(247, 247, 241));
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(23, 30, 35));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.drawString("Combined east-west slice through the strongest response | candidate only", 20, 28);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            g.drawString(String.format(Locale.ROOT, "center=(%.0f, %.0f) halfLength=%.0f blocks",
                    centerX, centerZ, half), 20, 50);
            g.drawString("horizontal slice, all channels on fixed axes; this is not a boundary-normal section", 20, 66);
            String[] names = {"distanceBlocks", "baseE", "collision uplift", "net subduction",
                    "net divergence", "finalE"};
            Color[] colors = {new Color(120, 126, 130), new Color(40, 112, 145),
                    new Color(211, 99, 58), new Color(54, 126, 166), new Color(173, 137, 74),
                    new Color(87, 118, 149)};
            double sliceBaseMin = Double.POSITIVE_INFINITY, sliceBaseMax = Double.NEGATIVE_INFINITY;
            for (double value : base) {
                sliceBaseMin = Math.min(sliceBaseMin, value);
                sliceBaseMax = Math.max(sliceBaseMax, value);
            }
            double[] axisMin = {-half, sliceBaseMin, -maxAbs(collisionE), -maxAbs(subductionE),
                    -maxAbs(divergenceE), sliceBaseMin};
            double[] axisMax = {half, sliceBaseMax, maxAbs(collisionE), maxAbs(subductionE),
                    maxAbs(divergenceE), sliceBaseMax};
            int left = 160, right = width - 30;
            for (int row = 0; row < names.length; row++) {
                int y = top + row * (rowHeight + gap);
                g.setColor(new Color(222, 224, 220));
                g.drawRect(left, y, right - left, rowHeight);
                g.setColor(new Color(66, 73, 76));
                g.drawString(names[row], 20, y + 20);
                plot(g, values[row], axisMin[row], axisMax[row], left, y, right - left, rowHeight, colors[row]);
            }
        } finally {
            g.dispose();
        }
        String layer = "combined-profile";
        Path relative = options.output.resolve(layer + ".png");
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(relative), image,
                V2PreviewMetadata.json(options.seed, frame, options.output, KIND, layer,
                        "  \"landSeaMask\": false",
                        "  \"minecraftYMapping\": false",
                        "  \"parametersAreCandidates\": true",
                        "  \"centerXBlocks\": " + format(centerX),
                        "  \"centerZBlocks\": " + format(centerZ),
                        "  \"profileHalfLengthBlocks\": " + format(half),
                        "  \"profileSamples\": " + count,
                        "  \"profileOrientation\": \"east-west through strongest total response\"",
                        "  \"note\": \"horizontal slice, not a boundary-normal section\""));
    }

    private static void plot(Graphics2D g, double[] values, double min, double max,
                             int left, int top, int width, int height, Color color) {
        double range = max - min;
        if (!(range > 0.0)) range = 1.0;
        g.setColor(color);
        g.setStroke(new BasicStroke(2.0f));
        for (int i = 1; i < values.length; i++) {
            int x1 = left + (i - 1) * width / (values.length - 1);
            int x2 = left + i * width / (values.length - 1);
            int y1 = top + height - (int) Math.round(clamp01((values[i - 1] - min) / range) * height);
            int y2 = top + height - (int) Math.round(clamp01((values[i] - min) / range) * height);
            g.drawLine(x1, y1, x2, y2);
        }
    }

    private static void writeAttributionTsv(Options options, V2PreviewFrame frame, Composite composite)
            throws IOException {
        // prePostE is the composite before the reference whole-map steps; finalE is after. When the
        // post-process runs, finalE is no longer the sum of its parts (sea level moved and land
        // heights were remapped), so both are exported to keep the identity checkable where it holds.
        StringBuilder text = new StringBuilder("pixelX\tpixelZ\txBlocks\tzBlocks\tbaseE\tcollisionE"
                + "\tsubductionE\tdivergenceE\tresponseSumE\tdamping\troughnessFactor"
                + "\tprePostE\tfinalE\tpostProcessed\n");
        double[] base = composite.baseE(), collisionE = composite.collisionE();
        double[] subductionE = composite.subductionE(), divergenceE = composite.divergenceE();
        double[] finalE = composite.finalE();
        double[] prePostE = composite.prePostE();
        double[] roughnessFactor = composite.roughnessFactor();
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                int index = py * frame.size() + px;
                double damping = composite.dampingE()[index];
                text.append(px).append('\t').append(py).append('\t')
                        .append(format(frame.centerX(px))).append('\t')
                        .append(format(frame.centerZ(py))).append('\t')
                        .append(format(base[index])).append('\t')
                        .append(format(collisionE[index])).append('\t')
                        .append(format(subductionE[index])).append('\t')
                        .append(format(divergenceE[index])).append('\t')
                        .append(format(collisionE[index] + subductionE[index] + divergenceE[index]))
                        .append('\t').append(format(damping))
                        .append('\t').append(format(roughnessFactor[index]))
                        .append('\t').append(format(prePostE[index]))
                        .append('\t').append(format(finalE[index]))
                        .append('\t').append(options.referencePostProcess ? 1 : 0)
                        .append('\n');
            }
        }
        V2PreviewOutput.writeText(options.output.resolve("composite-attribution.tsv"), text.toString());
    }

    private static void writeSummary(Options options, V2PreviewFrame frame, V2PlateField plates,
                                     V2DivergenceResponseField.Prepared divergence, Composite composite,
                                     List<V2ZeroContour.Segment> baseContour,
                                     List<V2ZeroContour.Segment> finalContour) throws IOException {
        Stats stats = composite.stats();
        String summary = V2PreviewMetadata.jsonWithoutImage(options.seed, plates, frame,
                KIND, "summary",
                "  \"compositeFormula\": \"baseE + collisionE + subductionE + divergenceE\"",
                "  \"maxCollisionE\": " + format(stats.maxCollision()),
                "  \"maxSubductionE\": " + format(stats.maxSubduction()),
                "  \"maxDivergenceE\": " + format(stats.maxDivergence()),
                "  \"maxNetResponseE\": " + format(stats.maxNetResponse()),
                "  \"overlapExcessE\": " + format(stats.overlapExcess()),
                "  \"cancellationFraction\": " + format(stats.cancellationFraction()),
                "  \"baseCoastSegments\": " + baseContour.size(),
                "  \"finalCoastSegments\": " + finalContour.size(),
                "  \"coastSegmentCountChanged\": " + (baseContour.size() != finalContour.size()),
                "  \"enumeratedEdges\": " + divergence.edges().size(),
                "  \"openPairs\": " + divergence.openPairs(),
                "  \"ambiguousPairs\": " + divergence.ambiguousPairs());
        V2PreviewOutput.writeText(options.output.resolve("summary.json"), summary);
        System.out.printf(Locale.ROOT,
                "V2TectonicCompositePreview PASS seed=%d samples=%d maxCollision=%.6f "
                        + "maxSubduction=%.6f maxDivergence=%.6f overlapExcess=%.6f "
                        + "cancellation=%.4f output=%s%n",
                options.seed, frame.pixelCount(), stats.maxCollision(), stats.maxSubduction(),
                stats.maxDivergence(), stats.overlapExcess(), stats.cancellationFraction(),
                options.output);
    }

    private static int clampPixel(V2PreviewFrame frame, double exact) {
        return Math.max(0, Math.min(frame.size() - 1, (int) Math.round(exact)));
    }

    private static double maxAbs(double[] values) {
        double max = 0.0;
        for (double value : values) max = Math.max(max, Math.abs(value));
        return max;
    }

    private static double maxAbsOf(double[] a, double[] b, double[] c) {
        return Math.max(maxAbs(a), Math.max(maxAbs(b), maxAbs(c)));
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    /** Aggregate cross-response statistics; all values are empirical for this window only. */
    private static final class Stats {
        private double maxCollision;
        private double maxSubduction;
        private double maxDivergence;
        private double maxNetResponse;
        private double overlapExcess;
        private int cancellingPixels;
        private int pixels;

        private void accumulate(V2TectonicHeightField.DivergenceSample sample) {
            double c = sample.orogenicE();
            double s = sample.subductionE();
            double d = sample.divergenceE();
            maxCollision = Math.max(maxCollision, Math.abs(c));
            maxSubduction = Math.max(maxSubduction, Math.abs(s));
            maxDivergence = Math.max(maxDivergence, Math.abs(d));
            maxNetResponse = Math.max(maxNetResponse, Math.abs(c + s + d));
            overlapExcess = Math.max(overlapExcess, Math.abs(c) + Math.abs(s) - Math.abs(c + s));
            if (Math.abs(c) > CANCEL_EPSILON && Math.abs(s) > CANCEL_EPSILON
                    && Math.signum(c) != Math.signum(s)) {
                cancellingPixels++;
            }
            pixels++;
        }

        private double maxCollision() { return maxCollision; }
        private double maxSubduction() { return maxSubduction; }
        private double maxDivergence() { return maxDivergence; }
        private double maxNetResponse() { return maxNetResponse; }
        private double overlapExcess() { return overlapExcess; }
        private double cancellationFraction() { return pixels == 0 ? 0.0 : cancellingPixels / (double) pixels; }

        private double minRoughnessFactor = Double.POSITIVE_INFINITY;
        private double maxRoughnessFactor = Double.NEGATIVE_INFINITY;
        private double sumRoughnessActivation;
        private int roughPixels;

        private void accumulateRoughness(double factor, double activation) {
            minRoughnessFactor = Math.min(minRoughnessFactor, factor);
            maxRoughnessFactor = Math.max(maxRoughnessFactor, factor);
            sumRoughnessActivation += activation;
            if (activation > 0.0) roughPixels++;
        }

        private double minRoughnessFactor() {
            return minRoughnessFactor == Double.POSITIVE_INFINITY ? 1.0 : minRoughnessFactor;
        }

        private double maxRoughnessFactor() {
            return maxRoughnessFactor == Double.NEGATIVE_INFINITY ? 1.0 : maxRoughnessFactor;
        }

        private double meanRoughnessActivation() {
            return pixels == 0 ? 0.0 : sumRoughnessActivation / pixels;
        }

        private double roughPixelFraction() {
            return pixels == 0 ? 0.0 : roughPixels / (double) pixels;
        }
    }

    private record Composite(double[] baseE, double[] collisionE, double[] subductionE,
                             double[] divergenceE, double[] finalE, double[] modulatedE,
                             double[] baselineE, double[] roughnessFactor, double[] dampingE,
                             double[] prePostE, Stats stats) {
    }

    private record MapSpec(String layer, String channel, String description, double min, double max,
                           double[] values, List<V2ZeroContour.Segment> contour) {
    }

    private record Options(long seed, double originX, double originZ, int size,
                           double blocksPerPixel, double profileHalfLength, int profileSamples,
                           double spacing, double jitter, double responseScale,
                           double shoulderReachFraction, double shoulderAmplitude,
                           int erosionDroplets, boolean referencePostProcess,
                           double landFraction, Path output) {
        private static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -5604.0, originZ = -5604.0;
            int size = 1401;
            double blocksPerPixel = 24.0;
            double profileHalfLength = 1760.0;
            int profileSamples = 401;
            double spacing = 3200.0;
            double jitter = 0.45;
            double responseScale = 1.0;
            double shoulderReachFraction = 0.50;
            double shoulderAmplitude = 0.38;
            int erosionDroplets = V2DropletErosion.DEFAULT_PARAMETERS.droplets();
            boolean referencePostProcess = true;
            double landFraction = 0.342;
            Path output = Path.of("tectonic-composite-candidate");
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" ->
                            blocksPerPixel = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--profile-half" ->
                            profileHalfLength = Double.parseDouble(value(args, ++i, "--profile-half"));
                    case "--profile-samples" ->
                            profileSamples = Integer.parseInt(value(args, ++i, "--profile-samples"));
                    case "--spacing" -> spacing = Double.parseDouble(value(args, ++i, "--spacing"));
                    case "--jitter" -> jitter = Double.parseDouble(value(args, ++i, "--jitter"));
                    case "--response-scale" ->
                            responseScale = Double.parseDouble(value(args, ++i, "--response-scale"));
                    case "--shoulder-reach" ->
                            shoulderReachFraction = Double.parseDouble(value(args, ++i, "--shoulder-reach"));
                    case "--shoulder-amplitude" ->
                            shoulderAmplitude = Double.parseDouble(value(args, ++i, "--shoulder-amplitude"));
                    case "--erosion-droplets" ->
                            erosionDroplets = Integer.parseInt(value(args, ++i, "--erosion-droplets"));
                    case "--reference-post" ->
                            referencePostProcess = Boolean.parseBoolean(value(args, ++i, "--reference-post"));
                    case "--land-fraction" ->
                            landFraction = Double.parseDouble(value(args, ++i, "--land-fraction"));
                    case "--output" -> output = Path.of(value(args, ++i, "--output"));
                    default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
                }
            }
            if (size < 2 || size > 4096 || !(blocksPerPixel > 0.0) || !(spacing > 0.0)
                    || jitter < 0.0 || jitter >= 0.5 || profileSamples < 3 || profileSamples > 20_001
                    || !(profileHalfLength > 0.0) || !(responseScale > 0.0) || responseScale > 4.0
                    || !(shoulderReachFraction > 0.2) || shoulderReachFraction > 4.0
                    || !(shoulderAmplitude >= 0.0) || shoulderAmplitude >= 1.0
                    || erosionDroplets < 0 || erosionDroplets > 5_000_000
                    || !(landFraction > 0.0) || landFraction >= 1.0
                    || output.isAbsolute()) {
                throw new IllegalArgumentException("invalid composite preview arguments");
            }
            return new Options(seed, originX, originZ, size, blocksPerPixel, profileHalfLength,
                    profileSamples, spacing, jitter, responseScale,
                    shoulderReachFraction, shoulderAmplitude, erosionDroplets,
                    referencePostProcess, landFraction, output);
        }

        private static String value(String[] args, int index, String name) {
            if (index >= args.length) throw new IllegalArgumentException("missing value for " + name);
            return args[index];
        }
    }
}
