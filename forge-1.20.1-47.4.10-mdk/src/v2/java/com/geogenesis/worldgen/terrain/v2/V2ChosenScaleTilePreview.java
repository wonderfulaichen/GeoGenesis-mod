package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * 用户选定尺度（2600 格）的 tile 版观感图：侵蚀、陆地分位重映射、碎屑清理、内陆海、
 * 海岸地貌、陆架全部走 {@link V2InfiniteTileTerrain}。只用于看最终观感，不是生产验收图。
 */
public final class V2ChosenScaleTilePreview {
    private static final long SEED = 12_345L;
    private static final double HORIZONTAL_SCALE = 2.0;
    private static final String KIND = "V2_CHOSEN_SCALE_TILE";

    private V2ChosenScaleTilePreview() {
    }

    public static void main(String[] args) throws IOException {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 500;
        double bpp = args.length > 1 ? Double.parseDouble(args[1]) : 20.0;
        double spacingBlocks = args.length > 2 ? Double.parseDouble(args[2]) : 3_600.0;
        double continentGrid = args.length > 3 ? Double.parseDouble(args[3])
                : V2InfiniteCrustField.DEFAULT_CONTINENT_GRID;
        // ★ 漂移量 / 构造反馈：优先命令行第 5/6 参；否则读系统属性；否则用默认值。
        //   （Windows 下 -PtileArgs 带空格易被 cmd 截断，系统属性更稳。）
        double driftBlocks = args.length > 4 ? Double.parseDouble(args[4])
                : Double.parseDouble(System.getProperty("geogenesis.v2DriftBlocks",
                Double.toString(V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS)));
        double feedback = args.length > 5 ? Double.parseDouble(args[5])
                : Double.parseDouble(System.getProperty("geogenesis.v2Feedback", "1.0"));
        double half = size * bpp * 0.5;
        V2PreviewFrame frame = new V2PreviewFrame(-half, -half, size, bpp);

        // 推荐尺度：3600 格板块间距；陆核格距与漂移量可调。
        TectonicField tectonic = new TectonicField(SEED,
                com.geogenesis.worldgen.terrain.TerrainParams.defaults(),
                new TectonicField.Parameters(spacingBlocks / HORIZONTAL_SCALE, 0.45,
                        0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));
        V2InfiniteTileTerrain terrain = new V2InfiniteTileTerrain(SEED, tectonic, HORIZONTAL_SCALE,
                continentGrid, driftBlocks, feedback);

        double[] metres = new double[frame.pixelCount()];
        int land = 0;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double height = terrain.height(frame.centerX(px), frame.centerZ(py));
                metres[py * size + px] = height;
                if (height > 0.0) land++;
            }
        }
        double[] sorted = metres.clone();
        Arrays.sort(sorted);
        double p50 = percentile(sorted, 0.50);
        double p99 = percentile(sorted, 0.99);

        double[] pseudoE = new double[metres.length];
        for (int i = 0; i < pseudoE.length; i++) pseudoE[i] = metres[i] / 180.0;
        V2PreviewPainting painting = new V2PreviewPainting();
        BufferedImage image = painting.referenceTerrain(frame, pseudoE);
        Path directory = Path.of("chosen-scale-tile");
        String metadata = V2PreviewMetadata.json(SEED, frame, directory, KIND, "relief",
                "  \"plateSpacingBlocks\": " + spacingBlocks,
                "  \"horizontalScale\": " + HORIZONTAL_SCALE,
                "  \"tilePostprocess\": true",
                "  \"notAcceptance\": true",
                "  \"landFraction\": " + fmt(land / (double) frame.pixelCount()),
                "  \"metresP50\": " + fmt(p50),
                "  \"metresP99\": " + fmt(p99));
        V2PreviewOutput.write(V2PreviewOutput.resolvePng(Path.of("chosen-scale-tile", "relief.png")),
                image, metadata);
        System.out.printf(Locale.ROOT,
                "[chosen-tile] size=%d bpp=%.1f land=%.2f%% p50=%.0f p99=%.0f%n",
                size, bpp, land * 100.0 / frame.pixelCount(), p50, p99);
        System.out.printf(Locale.ROOT, "[chosen-tile] wrote %s%n",
                Path.of("build", "v2-preview", "chosen-scale-tile").toAbsolutePath().normalize());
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
}
