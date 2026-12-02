package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * 板块尺度 A/B：同一 seed、同一窗口、同一配方，只改生产 {@link TectonicField} 的板块间距，
 * 输出 1400 / 2600 / 4800 格三张参考地形图与边界图。
 *
 * <p>本轮只用于裁定「骨架尺度」；点函数不含 tile 侵蚀/分位重映射/海岸后处理，因此
 * metadata 明确标 {@code designScaleAB=true, notAcceptance=true}。选定尺度后再出 tile 版
 * 验收图。渲染使用参考配色（{@code referenceTerrain}），不是生产验收配色。</p>
 */
public final class V2PlateScalePreview {
    private static final long SEED = 12_345L;
    /** Candidate plate spacings in MC blocks (user says 1300 is too small). */
    private static final double[] SPACINGS_BLOCKS = {2_400.0, 3_600.0, 4_800.0};
    /** 用户裁定的世界高度上限（本预览按此换算 Y，不代表生产维度已切换）。 */
    private static final int HEIGHT_BUDGET_MAX_Y = 512;
    private static final int SEA_LEVEL_Y = 63;
    private static final double PEAK_FRACTION = 0.60;
    private static final String KIND = "V2_PLATE_SCALE_AB";

    private V2PlateScalePreview() {
    }

    public static void main(String[] args) throws IOException {
        Locale.setDefault(Locale.ROOT);
        Options options = Options.parse(args);
        double half = options.size * options.blocksPerPixel * 0.5;
        V2PreviewFrame frame = new V2PreviewFrame(options.originX - half,
                options.originZ - half, options.size, options.blocksPerPixel);
        V2PreviewPainting painting = new V2PreviewPainting();

        for (double spacingBlocks : SPACINGS_BLOCKS) {
            double spacingWu = spacingBlocks / options.horizontalScale;
            TectonicField tectonic = new TectonicField(SEED,
                    com.geogenesis.worldgen.terrain.TerrainParams.defaults(),
                    new TectonicField.Parameters(spacingWu, 0.45, 0.0, 1_000.0,
                            0.6, 2, TectonicField.LayoutMode.V2_REFERENCE));
            V2InfiniteTerrain terrain = new V2InfiniteTerrain(SEED, tectonic,
                    options.horizontalScale);
            Grid grid = sample(terrain, tectonic, options, frame);
            writeLayer(painting, frame, grid, options, spacingBlocks, spacingWu);
            System.out.printf(Locale.ROOT,
                    "[scale] spacing=%.0f blocks (%.0f wu) land=%.2f%% "
                            + "m p99=%.0f max=%.0f | Y@512 p99=%.0f max=%.0f boundaries=%d%n",
                    spacingBlocks, spacingWu, grid.landFraction * 100.0,
                    grid.p99, grid.max, grid.yP99, grid.yMax, grid.boundaryPixels);
        }
        System.out.printf(Locale.ROOT, "[scale] wrote %s%n",
                Path.of("build", "v2-preview", options.output).toAbsolutePath().normalize());
    }

    private static Grid sample(V2InfiniteTerrain terrain, TectonicField tectonic,
                               Options options, V2PreviewFrame frame) {
        int size = frame.size();
        int pixels = frame.pixelCount();
        double[] metres = new double[pixels];
        double[] yValues = new double[pixels];
        long[] owners = new long[pixels];
        int land = 0;
        for (int py = 0; py < size; py++) {
            double z = frame.centerZ(py);
            for (int px = 0; px < size; px++) {
                double x = frame.centerX(px);
                int index = py * size + px;
                metres[index] = terrain.height(x, z);
                yValues[index] = yFromMetres(metres[index]);
                if (metres[index] > 0.0) land++;
                TectonicField.PairSample pair = tectonic.samplePair(
                        x / options.horizontalScale, z / options.horizontalScale);
                owners[index] = pair == null ? Long.MIN_VALUE : pair.first().id();
            }
        }
        double[] sorted = metres.clone();
        Arrays.sort(sorted);
        double[] sortedY = yValues.clone();
        Arrays.sort(sortedY);
        return new Grid(metres, owners, land / (double) pixels,
                percentile(sorted, 0.50), percentile(sorted, 0.99), sorted[sorted.length - 1],
                percentile(sortedY, 0.99), sortedY[sortedY.length - 1],
                countBoundaries(owners, size));
    }

    /** 按用户裁定的 512 格世界高度上限换算 Y（预览口径，不代表生产维度已切换）。 */
    private static double yFromMetres(double metres) {
        double e = V2MetreToE.toE(metres);
        if (e <= 0.0) {
            return SEA_LEVEL_Y + e * (SEA_LEVEL_Y + 64.0);
        }
        return SEA_LEVEL_Y + Math.min(1.0, e)
                * (HEIGHT_BUDGET_MAX_Y - SEA_LEVEL_Y) * PEAK_FRACTION;
    }

    private static void writeLayer(V2PreviewPainting painting, V2PreviewFrame frame, Grid grid,
                                   Options options, double spacingBlocks, double spacingWu)
            throws IOException {
        String layer = "spacing-" + (int) spacingBlocks;
        // Baseline-style render: raw point-function metres through the reference palette.
        double[] pseudoE = new double[grid.metres.length];
        for (int i = 0; i < pseudoE.length; i++) pseudoE[i] = grid.metres[i] / 180.0;
        BufferedImage relief = painting.referenceTerrain(frame, pseudoE);
        Path layerDirectory = Path.of(options.output, layer);
        String reliefMeta = V2PreviewMetadata.json(SEED, frame, layerDirectory, KIND,
                "relief", adds(options, spacingBlocks, spacingWu, grid));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(Path.of(options.output, layer, "relief.png")),
                relief, reliefMeta);

        BufferedImage boundaries = paintBoundaries(grid.owners, frame.size());
        String boundaryMeta = V2PreviewMetadata.json(SEED, frame, layerDirectory, KIND,
                "boundaries", adds(options, spacingBlocks, spacingWu, grid));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(Path.of(options.output, layer, "boundaries.png")),
                boundaries, boundaryMeta);
    }

    private static String[] adds(Options options, double spacingBlocks, double spacingWu, Grid grid) {
        return new String[]{
                "  \"designScaleAB\": true",
                "  \"plateSpacingUndecided\": true",
                "  \"notAcceptance\": true",
                "  \"tilePostprocess\": false",
                "  \"plateSpacingBlocks\": " + fmt(spacingBlocks),
                "  \"plateSpacingWu\": " + fmt(spacingWu),
                "  \"horizontalScale\": " + fmt(options.horizontalScale),
                "  \"responseBlocksPerDegree\": " + fmt(V2InfiniteCrustField.BLOCKS_PER_DEGREE),
                "  \"heightBudgetMaxY\": " + HEIGHT_BUDGET_MAX_Y,
                "  \"peakFraction\": " + fmt(PEAK_FRACTION),
                "  \"nearestPairDebt\": \"H6 temporary; Stage 2 replaces with continuous fields\"",
                "  \"landFraction\": " + fmt(grid.landFraction),
                "  \"metresP50\": " + fmt(grid.p50),
                "  \"metresP99\": " + fmt(grid.p99),
                "  \"metresMax\": " + fmt(grid.max),
                "  \"yP99\": " + fmt(grid.yP99),
                "  \"yMax\": " + fmt(grid.yMax),
                "  \"boundaryPixels\": " + grid.boundaryPixels
        };
    }

    private static BufferedImage paintBoundaries(long[] owners, int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                boolean edge = (x + 1 < size && owners[i] != owners[i + 1])
                        || (y + 1 < size && owners[i] != owners[i + size]);
                image.setRGB(x, y, edge ? 0x22D3EE : 0x101418);
            }
        }
        return image;
    }

    private static int countBoundaries(long[] owners, int size) {
        int count = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                if (x + 1 < size && owners[i] != owners[i + 1]) count++;
                if (y + 1 < size && owners[i] != owners[i + size]) count++;
            }
        }
        return count;
    }

    private static double percentile(double[] sorted, double p) {
        double rank = p * (sorted.length - 1);
        int low = (int) Math.floor(rank);
        int high = Math.min(sorted.length - 1, low + 1);
        double t = rank - low;
        return sorted[low] * (1.0 - t) + sorted[high] * t;
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    private record Grid(double[] metres, long[] owners, double landFraction,
                        double p50, double p99, double max,
                        double yP99, double yMax, int boundaryPixels) { }

    private record Options(long seed, int size, double blocksPerPixel,
                           double originX, double originZ, double horizontalScale, String output) {
        static Options parse(String[] args) {
            long seed = 12_345L;
            int size = 600;
            double bpp = 50.0;
            double originX = 0.0, originZ = 0.0, horizontalScale = 2.0;
            String output = "plate-scale-ab";
            for (String arg : args) {
                if (arg.startsWith("--seed=")) seed = Long.parseLong(arg.substring(7));
                else if (arg.startsWith("--size=")) size = Integer.parseInt(arg.substring(7));
                else if (arg.startsWith("--blocks-per-pixel=")) bpp = Double.parseDouble(arg.substring(19));
                else if (arg.startsWith("--origin-x=")) originX = Double.parseDouble(arg.substring(11));
                else if (arg.startsWith("--origin-z=")) originZ = Double.parseDouble(arg.substring(11));
                else if (arg.startsWith("--horizontal-scale=")) horizontalScale = Double.parseDouble(arg.substring(19));
                else if (arg.startsWith("--output=")) output = arg.substring(9);
                else throw new IllegalArgumentException("unknown argument: " + arg);
            }
            if (size < 64 || size > 2_000) throw new IllegalArgumentException("--size in [64,2000]");
            if (!(bpp > 0.0)) throw new IllegalArgumentException("--blocks-per-pixel > 0");
            if (!(horizontalScale > 0.0)) throw new IllegalArgumentException("--horizontal-scale > 0");
            return new Options(seed, size, bpp, originX, originZ, horizontalScale, output);
        }
    }
}
