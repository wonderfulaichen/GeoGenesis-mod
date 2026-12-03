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

        // ★★ 2026-12-03 修「配色完全不像参考图」的根因：
        //   旧写法 `metres[i] / 180.0` 是**恒等映射**（因为 painting 内部又 ×180），
        //   等于直接按「米」上色。而我们的米值范围是 −4500 ~ +3500，
        //   参考项目的高程是 MC 方块坐标 −56 ~ 445（纵向只有 500 格）。
        //   ⇒ 深海全落在最深档（一片深蓝）、陆地全落在低地档（一片绿）、
        //     雪山要 3000 米以上才白（而绝大多数陆地只有 40~600 米）。
        //
        //   正确路径：按生产唯一的米 → e 裁定口径换算（陆 4500m→0.92、海 7358m→−0.55），
        //   再按 e 上色。这样预览显示的才是**最终 MC 地形的纵向分布**。
        //   ⚠ 该口径与已归档的 V2MetreToE 一致（常量相同），此处内联以免依赖归档类。
        final double landPeakM = 4_500.0;
        final double landPeakE = 0.92;
        final double seaDepthM = 7_358.0;
        final double seaDepthE = 0.55;
        double[] pseudoE = new double[metres.length];
        for (int i = 0; i < pseudoE.length; i++) {
            double m = metres[i];
            pseudoE[i] = m >= 0.0
                    ? Math.min(1.0, m / landPeakM * landPeakE)
                    : Math.max(-1.0, m / seaDepthM * seaDepthE);
        }
        V2PreviewPainting painting = new V2PreviewPainting();
        BufferedImage image = painting.terrainFromE(frame, pseudoE);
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
