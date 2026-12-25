package com.geogenesis.worldgen.terrain.v2;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Renders the reference-shaped base terrain so it can be compared side by side with the reference
 * generator's own output.
 *
 * <p>This preview exists to answer one question: does the terrain <i>shape</i> match the reference,
 * not just the colouring. It therefore uses the reference's band palette and its absolute height
 * bands, and it writes the land fraction and height percentiles so the comparison is numeric as
 * well as visual.</p>
 */
public final class V2ReferenceShapePreview {
    private static final String KIND = "reference-shape-candidate-not-minecraft-terrain";

    private V2ReferenceShapePreview() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        V2ContinentCoreField cores = new V2ContinentCoreField(options.coreParameters());
        V2BandedBaseField base = new V2BandedBaseField(cores, options.baseParameters());
        // Centre the window on the nearest group's cluster, the way the reference's own picture
        // frames its landmass; an arbitrary window would often be pure ocean.
        double[] centre = cores.nearestGroupCentre(options.seed, options.originX, options.originZ);
        double half = options.size * options.blocksPerPixel * 0.5;
        V2PreviewFrame frame = new V2PreviewFrame(centre[0] - half, centre[1] - half,
                options.size, options.blocksPerPixel);

        double[] heights = new double[frame.pixelCount()];
        int land = 0;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                double e = base.sample(options.seed, frame.centerX(px), frame.centerZ(py)).baseE();
                heights[py * frame.size() + px] = e;
                if (e > 0.0) land++;
            }
        }
        // Honest global metric: coarse samples over a large region so a single window's crop
        // cannot masquerade as the world's land fraction.
        long globalSamples = 0, globalLand = 0;
        // Five cells across: group sizes vary by an order of magnitude now, so a two-cell sample can
        // land entirely in a small-island cell and misreport the world's land fraction.
        double span = options.coreParameters().groupSpacingBlocks() * 5.0;
        for (int gz = 0; gz < 420; gz++) {
            for (int gx = 0; gx < 420; gx++) {
                double x = -span / 2.0 + span * gx / 419.0;
                double z = -span / 2.0 + span * gz / 419.0;
                if (base.sample(options.seed, x, z).baseE() > 0.0) globalLand++;
                globalSamples++;
            }
        }
        double globalFraction = globalLand / (double) globalSamples;
        // V2PreviewOutput resolves relative paths against build/v2-preview itself.
        Path outputDirectory = Path.of(options.output);

        V2PreviewPainting painting = new V2PreviewPainting();
        BufferedImage image = painting.referenceTerrain(frame, heights);
        String layer = "base-shape";
        String metadata = V2PreviewMetadata.json(options.seed, frame, outputDirectory, KIND, layer,
                "  \"channel\": \"baseE\"",
                "  \"renderMode\": \"reference band palette\"",
                "  \"colourRule\": \"beach <5m, lowland 5-500m, upland 500-1500m,"
                        + " mountain 1500-3000m, snow >3000m\"",
                "  \"eToMetres\": " + format(V2PreviewPainting.E_TO_METRES),
                "  \"landFraction\": " + format(land / (double) frame.pixelCount()),
                "  \"globalLandFraction\": " + format(globalFraction),
                "  \"windowCentre\": " + format(centre[0]) + ", " + format(centre[1]),
                "  \"groupSpacingBlocks\": " + format(options.coreParameters().groupSpacingBlocks()),
                "  \"coreRadiusBlocks\": " + format(options.coreParameters().coreRadiusMin())
                        + ".." + format(options.coreParameters().coreRadiusMax()),
                "  \"landSeaMask\": false",
                "  \"minecraftYMapping\": false",
                "  \"parametersAreCandidates\": true");
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(outputDirectory.resolve(layer + ".png")),
                image, metadata);

        double[] landHeights = java.util.Arrays.stream(heights).filter(v -> v > 0.0).sorted().toArray();
        System.out.printf(Locale.ROOT,
                "V2ReferenceShapePreview PASS seed=%d samples=%d land=%.2f%% global=%.2f%% "
                        + "landP50=%.4f landP90=%.4f landP99=%.4f landMax=%.4f output=%s%n",
                options.seed, frame.pixelCount(), land * 100.0 / frame.pixelCount(),
                globalFraction * 100.0,
                percentile(landHeights, 0.50), percentile(landHeights, 0.90),
                percentile(landHeights, 0.99),
                landHeights.length == 0 ? 0.0 : landHeights[landHeights.length - 1],
                options.output);
        System.out.printf(Locale.ROOT,
                "  in reference metres: p50=%.0f p90=%.0f p99=%.0f max=%.0f%n",
                percentile(landHeights, 0.50) * V2PreviewPainting.E_TO_METRES,
                percentile(landHeights, 0.90) * V2PreviewPainting.E_TO_METRES,
                percentile(landHeights, 0.99) * V2PreviewPainting.E_TO_METRES,
                (landHeights.length == 0 ? 0.0 : landHeights[landHeights.length - 1])
                        * V2PreviewPainting.E_TO_METRES);
    }

    private static double percentile(double[] sorted, double fraction) {
        if (sorted.length == 0) return 0.0;
        int index = (int) Math.min(sorted.length - 1L, Math.round(fraction * (sorted.length - 1)));
        return sorted[index];
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    private record Options(long seed, double originX, double originZ, int size,
                           double blocksPerPixel, String output,
                           V2ContinentCoreField.Parameters coreParameters,
                           V2BandedBaseField.Parameters baseParameters) {
        private static Options parse(String[] args) {
            long seed = 12345L;
            double originX = -13_500.0, originZ = -6_750.0;
            int size = 900;
            double blocksPerPixel = 30.0;
            String output = "reference-shape-candidate";
            V2ContinentCoreField.Parameters coreParameters = V2ContinentCoreField.DEFAULT_PARAMETERS;
            V2BandedBaseField.Parameters baseParameters = V2BandedBaseField.DEFAULT_PARAMETERS;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--seed" -> seed = Long.parseLong(value(args, ++i, "--seed"));
                    case "--origin-x" -> originX = Double.parseDouble(value(args, ++i, "--origin-x"));
                    case "--origin-z" -> originZ = Double.parseDouble(value(args, ++i, "--origin-z"));
                    case "--size" -> size = Integer.parseInt(value(args, ++i, "--size"));
                    case "--blocks-per-pixel" ->
                            blocksPerPixel = Double.parseDouble(value(args, ++i, "--blocks-per-pixel"));
                    case "--group-spacing" ->
                            coreParameters = withGroupSpacing(coreParameters,
                                    Double.parseDouble(value(args, ++i, "--group-spacing")));
                    case "--core-radius" -> {
                        double[] range = parseRange(value(args, ++i, "--core-radius"));
                        coreParameters = withCoreRadius(coreParameters, range[0], range[1]);
                    }
                    case "--coast-amplitude" ->
                            coreParameters = withCoastAmplitude(coreParameters,
                                    Double.parseDouble(value(args, ++i, "--coast-amplitude")));
                    case "--coast-detail" ->
                            baseParameters = withCoastDetail(baseParameters,
                                    Double.parseDouble(value(args, ++i, "--coast-detail")));
                    case "--output" -> output = value(args, ++i, "--output");
                    default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
                }
            }
            if (size < 2 || size > 4096 || !(blocksPerPixel > 0.0)) {
                throw new IllegalArgumentException("invalid reference-shape preview arguments");
            }
            return new Options(seed, originX, originZ, size, blocksPerPixel, output, coreParameters,
                    baseParameters);
        }

        private static V2BandedBaseField.Parameters withCoastDetail(
                V2BandedBaseField.Parameters p, double metres) {
            return new V2BandedBaseField.Parameters(p.interiorPlateauE(), p.interiorBasinE(),
                    p.shelfBreakE(), p.coastE(), p.plateauWaveBlocks(),
                    metres / V2BandedBaseField.METRES_PER_E, p.coastDetailWaveBlocks());
        }

        private static double[] parseRange(String text) {
            String[] parts = text.split("\\.\\.");
            if (parts.length != 2) throw new IllegalArgumentException("range must be min..max");
            return new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1])};
        }

        private static V2ContinentCoreField.Parameters withGroupSpacing(
                V2ContinentCoreField.Parameters p, double spacing) {
            double cap = spacing * 0.45;
            return new V2ContinentCoreField.Parameters(spacing, p.groupChance(),
                    p.groupJitterFraction(), p.coresMin(), p.coresMax(),
                    Math.min(p.clusterSpreadBlocks(), cap),
                    Math.min(p.coreRadiusMin(), cap), Math.min(p.coreRadiusMax(), cap),
                    p.microChance(), p.microRadiusBlocks(), p.channelDepth(), p.channelWidth(),
                    p.coastAmplitude(), p.coastWaveBlocks(), p.seaThreshold(),
                    p.minGroupScale(), p.maxGroupScale(), p.superClusterBoost(), p.hubWaveBlocks(),
                    p.chainChance(), p.chainLengthMin(), p.chainLengthMax());
        }

        private static V2ContinentCoreField.Parameters withCoreRadius(
                V2ContinentCoreField.Parameters p, double min, double max) {
            return new V2ContinentCoreField.Parameters(p.groupSpacingBlocks(), p.groupChance(),
                    p.groupJitterFraction(), p.coresMin(), p.coresMax(), p.clusterSpreadBlocks(),
                    min, max, p.microChance(), p.microRadiusBlocks(), p.channelDepth(),
                    p.channelWidth(), p.coastAmplitude(), p.coastWaveBlocks(), p.seaThreshold(),
                    p.minGroupScale(), p.maxGroupScale(), p.superClusterBoost(), p.hubWaveBlocks(),
                    p.chainChance(), p.chainLengthMin(), p.chainLengthMax());
        }

        private static V2ContinentCoreField.Parameters withCoastAmplitude(
                V2ContinentCoreField.Parameters p, double amplitude) {
            return new V2ContinentCoreField.Parameters(p.groupSpacingBlocks(), p.groupChance(),
                    p.groupJitterFraction(), p.coresMin(), p.coresMax(), p.clusterSpreadBlocks(),
                    p.coreRadiusMin(), p.coreRadiusMax(), p.microChance(), p.microRadiusBlocks(),
                    p.channelDepth(), p.channelWidth(), amplitude, p.coastWaveBlocks(),
                    p.seaThreshold(), p.minGroupScale(), p.maxGroupScale(), p.superClusterBoost(),
                    p.hubWaveBlocks(), p.chainChance(), p.chainLengthMin(), p.chainLengthMax());
        }

        private static String value(String[] args, int index, String name) {
            if (index >= args.length) throw new IllegalArgumentException("missing value for " + name);
            return args[index];
        }
    }
}
