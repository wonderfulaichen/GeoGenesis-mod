package com.geogenesis.worldgen.terrain;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/**
 * 形态层出图（2026-12-03）：把地形拆开看每一层的<b>形状</b>，而不是数值。
 *
 * <h2>为什么要这个</h2>
 * <p>一直调参数把统计指标调进区间了，但形态还是不像参考图。本探针把四层分别画出来，
 * 用<b>同一套色带</b>，直接看形状差异：</p>
 * <ol>
 *   <li>{@code crust}：大陆形状（陆核轮廓、半岛、内海）</li>
 *   <li>{@code uplift}：构造抬升的空间分布（是窄带还是成片）</li>
 *   <li>{@code baseElevation}：基底形状（陆架/陆坡宽窄）</li>
 *   <li>{@code height}：最终高度</li>
 * </ol>
 *
 * <p>参考图的关键形态特征：<b>成片的白色雪山群</b>（不是细条纹）、
 * <b>伸出的半岛</b>、<b>嵌入陆地的海湾</b>、<b>大片浅蓝陆架</b>。
 * 对照本探针的四个图，能直接看出是哪一层的形状不对。</p>
 *
 * <p>用法：{@code gradlew runV2LayersShapeProbe}</p>
 */
public final class V2LayersShapeProbe {
    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    private static final int SIZE = 500;
    private static final double BPP = 20.0;
    private static final double SPAN = SIZE * BPP;

    private V2LayersShapeProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                new TectonicField.Parameters(SPACING / HS, 0.45, 0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(SEED, tectonic, HS,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS, 1.0);

        double[] crust = new double[SIZE * SIZE];
        double[] uplift = new double[SIZE * SIZE];
        double[] height = new double[SIZE * SIZE];
        double half = SPAN * 0.5;
        double uMin = 0.0;
        double uMax = 0.0;
        for (int j = 0; j < SIZE; j++) {
            double z = -half + (j + 0.5) * BPP;
            for (int i = 0; i < SIZE; i++) {
                double x = -half + (i + 0.5) * BPP;
                crust[j * SIZE + i] = terrain.crustField().crust(x, z);
                double u = terrain.upliftAt(x, z);
                uplift[j * SIZE + i] = u;
                uMin = Math.min(uMin, u);
                uMax = Math.max(uMax, u);
                height[j * SIZE + i] = terrain.height(x, z);
            }
        }

        // 1) crust：0=深海 1=厚陆
        write("1-crust.png", crust, v -> {
            if (v <= 0.0) return 0x14304F;
            return lerpColor(0x2C6E8F, 0x4E8A3B, Math.min(1.0, v * 1.6));
        });
        // 2) uplift：蓝=下陷 红=抬升 灰=0
        double uAbs = Math.max(1.0, Math.max(Math.abs(uMin), Math.abs(uMax)));
        write("2-uplift.png", uplift, v -> {
            double t = Math.max(-1.0, Math.min(1.0, v / uAbs));
            int m = (int) (200 * Math.abs(t));
            if (t > 0) return rgb(110 + m / 2, 110 - m / 3, 110 - m / 2);
            if (t < 0) return rgb(110 - m / 2, 110 - m / 3, 110 + m / 2);
            return 0x6E6E6E;
        });
        // 3) height：与预览同一套色带
        write("3-height.png", height, v -> {
            if (v <= 0) {
                double d = Math.min(-v, 5000.0) / 5000.0;
                if (d < 0.15) return lerpColor(0x346491, 0x264E78, d / 0.15);
                if (d < 0.5) return lerpColor(0x264E78, 0x20375C, (d - 0.15) / 0.35);
                return lerpColor(0x20375C, 0x122440, (d - 0.5) / 0.5);
            }
            double h = Math.min(v, 6000.0);
            if (h < 5) return 0xD2C8A0;
            if (h < 500) return lerpColor(0x46823E, 0x8CB464, (h - 5) / 495);
            if (h < 1500) return lerpColor(0x8CB464, 0xBEAA78, (h - 500) / 1000);
            if (h < 3000) return lerpColor(0x8C7864, 0xDCDCD7, (h - 1500) / 1500);
            return lerpColor(0xDCDCD7, 0xF5F8FA, Math.min(1.0, (h - 3000) / 3000));
        });

        System.out.printf(Locale.ROOT,
                "=== 四层形态图已输出 ===%n  uplift 范围: %.0f ~ %.0f 米%n  → build/v2-preview/layers/%n",
                uMin, uMax);
    }

    private interface Paint {
        int color(double v);
    }

    private static void write(String name, double[] data, Paint paint) throws Exception {
        BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < SIZE; j++) {
            for (int i = 0; i < SIZE; i++) {
                int c = paint.color(data[j * SIZE + i]);
                // 颜色是 0xRRGGBB，BufferedImage.setRGB 直接用
                img.setRGB(i, j, c);
            }
        }
        File out = ProbePaths.outputFile("build/v2-preview/layers", name);
        ImageIO.write(img, "png", out);
        System.out.println("  wrote " + name);
    }

    private static int lerpColor(int a, int b, double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        int ar = (a >> 16) & 255;
        int ag = (a >> 8) & 255;
        int ab = a & 255;
        int br = (b >> 16) & 255;
        int bg = (b >> 8) & 255;
        int bb = b & 255;
        return rgb((int) Math.round(ar + (br - ar) * c),
                (int) Math.round(ag + (bg - ag) * c),
                (int) Math.round(ab + (bb - ab) * c));
    }

    private static int rgb(int r, int g, int b) {
        return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
