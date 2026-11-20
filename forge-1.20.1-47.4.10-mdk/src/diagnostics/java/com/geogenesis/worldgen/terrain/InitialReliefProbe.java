package com.geogenesis.worldgen.terrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/**
 * L0 初始起伏场探针：只把现有纯 FBM 输出作为无量纲相对高度显示。
 * 正负仅代表高于或低于场的中间值，不表示海陆；不采样或叠加生产地形与板块场。
 */
public final class InitialReliefProbe {

    private static final long SEED = 9139912035078620160L;
    private static final double DISPLAY_RANGE = 1.5;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = arg(args, 0, 1401);
        int step = arg(args, 1, 8);
        int ox = arg(args, 2, -5604);
        int oz = arg(args, 3, -5604);
        if (size < 2 || step < 1) {
            throw new IllegalArgumentException("size must be >= 2 and step must be >= 1");
        }

        TerrainParams params = TerrainParams.defaults();
        ContinentField field = new ContinentField(params, true);
        field.seed(SEED);

        double[][] values = sample(field, size, step, ox, oz);
        Stats stats = stats(values);
        File out = new File("build/initial-relief/H0-fbm.png");
        File parent = out.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("Cannot create output directory: " + parent);
        }
        render(values, out);

        System.out.printf(Locale.ROOT,
                "=== L0 初始起伏 H0 | seed=%d | %dx%d step=%dwu origin=(%d,%d) ===%n",
                SEED, size, size, step, ox, oz);
        System.out.printf(Locale.ROOT,
                "FBM 参数：scale=%.0f octaves=%d lacunarity=%.2f persistence=%.2f warp=%.2f%n",
                params.continentScale(), params.continentFbmOctaves(),
                params.continentFbmLacunarity(), params.continentFbmPersistence(),
                params.continentWarp());
        System.out.printf(Locale.ROOT,
                "H0 值域 [%.4f, %.4f] 均值 %+.4f 标准差 %.4f%n",
                stats.min(), stats.max(), stats.mean(), stats.stddev());
        System.out.printf(Locale.ROOT,
                "黑=相对低处，白=相对高处；固定显示范围 [%.1f,%.1f]，不代表海平面或最终方块高度。%n",
                -DISPLAY_RANGE, DISPLAY_RANGE);
        System.out.println("输出 -> " + out.getAbsolutePath());
    }

    private static int arg(String[] args, int index, int fallback) {
        return args.length > index ? Integer.parseInt(args[index]) : fallback;
    }

    private static double[][] sample(ContinentField field, int size, int step, int ox, int oz) {
        double[][] values = new double[size][size];
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                values[py][px] = field.sample(ox + px * (double) step, z);
            }
        }
        return values;
    }

    private static Stats stats(double[][] values) {
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        double sum = 0.0;
        double sumSq = 0.0;
        long count = 0;
        for (double[] row : values) {
            for (double value : row) {
                min = Math.min(min, value);
                max = Math.max(max, value);
                sum += value;
                sumSq += value * value;
                count++;
            }
        }
        double mean = sum / count;
        return new Stats(min, max, mean, Math.sqrt(Math.max(0.0, sumSq / count - mean * mean)));
    }

    private static void render(double[][] values, File file) throws Exception {
        int size = values.length;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double value = Math.max(-DISPLAY_RANGE,
                        Math.min(DISPLAY_RANGE, values[py][px])) / DISPLAY_RANGE;
                int gray = (int) Math.round(127.5 + 127.5 * value);
                image.setRGB(px, py, (gray << 16) | (gray << 8) | gray);
            }
        }
        if (!ImageIO.write(image, "png", file)) {
            throw new IllegalStateException("PNG writer unavailable");
        }
    }

    private record Stats(double min, double max, double mean, double stddev) { }

    private InitialReliefProbe() { }
}
