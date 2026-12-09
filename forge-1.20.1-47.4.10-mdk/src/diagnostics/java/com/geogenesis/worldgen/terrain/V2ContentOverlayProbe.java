package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.V2BaseProvider;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * 「最近新增内容」标注图（2026-12-10，用户要求）。
 *
 * <p>把三类最近实现的岛屿内容在窗口内画成半透明色块：
 * <ul>
 *   <li><b>蓝</b>：小型陆块尺寸类的岛体（微型陆瓣 value &gt; 0 且该点陆地）；</li>
 *   <li><b>红</b>：热点链锥（V2HotspotChainField，含寄生锥）；</li>
 *   <li><b>黄</b>：v2 岛弧的出水段（arcEmerge &gt; 0）。</li>
 * </ul>
 * 只读诊断，不改变地形。输出 {@code build/v2-content/overlay.png}（ARGB）。</p>
 */
public final class V2ContentOverlayProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final double HS_GRID = 11_000.0;

    private V2ContentOverlayProbe() {
    }

    public static void main(String[] args) throws Exception {
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 900;
        double radius = args.length > 1 ? Double.parseDouble(args[1]) : 4_000.0;
        double cx = args.length > 2 ? Double.parseDouble(args[2]) : 24_859.0;
        double cz = args.length > 3 ? Double.parseDouble(args[3]) : 7_312.0;
        TerrainParams params = TerrainParams.defaults();
        TectonicField tectonic = new TectonicField(SEED, params,
                TectonicField.Parameters.v2ReferenceParameters());
        V2BaseProvider provider = V2BaseProvider.create(SEED, params.horizontalScale(), tectonic);
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic,
                params.horizontalScale(), V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        V2HotspotChainField hotspots = new V2HotspotChainField(SEED,
                (x, z) -> provider.oceanTectonics(x, z));
        OceanFeatures arcs = new OceanFeatures();
        arcs.seed(SEED);
        arcs.setV2Landmarks(true);

        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        double wuPerPx = 2.0 * radius / (size - 1);
        double x0 = cx - radius;
        double z0 = cz - radius;
        double hs = params.horizontalScale();

        // 蓝（岛体）与黄（弧出水段）逐像素判定；黄每 2px 计算。
        for (int j = 0; j < size; j++) {
            double z = z0 + j * wuPerPx;
            for (int i = 0; i < size; i++) {
                double x = x0 + i * wuPerPx;
                double baseE = provider.sample(x, z, null).baseE();
                if (baseE > 0.0) {
                    var fd = crust.feedbackDiagnostics(x * hs, z * hs);
                    if (crust.continentField().debugMaxMicroValue(fd.lobeX(), fd.lobeZ()) > 0.0) {
                        img.setRGB(i, j, 0x5A_1E90FF); // 蓝：小型陆块尺寸类
                    }
                }
                if ((i & 1) == 0 && (j & 1) == 0) {
                    TectonicField.Sample ts = provider.oceanTectonics(x, z);
                    OceanFeatures.FeatureResult f = arcs.compute(x, z, -0.20, -0.20, ts, 0.10);
                    if (f.emerge > 0.0) {
                        for (int dj = 0; dj < 2 && j + dj < size; dj++) {
                            for (int di = 0; di < 2 && i + di < size; di++) {
                                img.setRGB(i + di, j + dj, 0x5A_FFDC00); // 黄：弧出水段
                            }
                        }
                    }
                }
            }
        }

        // 红：热点链锥（枚举窗口内热点格，画半透明圆）。
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(new Color(255, 60, 60, 60));
        long gx0 = (long) Math.floor((cx - radius) / HS_GRID) - 1;
        long gx1 = (long) Math.floor((cx + radius) / HS_GRID) + 1;
        long gz0 = (long) Math.floor((cz - radius) / HS_GRID) - 1;
        long gz1 = (long) Math.floor((cz + radius) / HS_GRID) + 1;
        for (long gz = gz0; gz <= gz1; gz++) {
            for (long gx = gx0; gx <= gx1; gx++) {
                double[][] chain = hotspots.debugChainAt((gx + 0.5) * HS_GRID, (gz + 0.5) * HS_GRID);
                for (double[] cone : chain) {
                    double px = (cone[0] - x0) / wuPerPx;
                    double pz = (cone[1] - z0) / wuPerPx;
                    double pr = cone[2] * 1.15 / wuPerPx;
                    g2.fill(new java.awt.geom.Ellipse2D.Double(px - pr, pz - pr, pr * 2, pr * 2));
                }
            }
        }
        g2.dispose();

        Files.createDirectories(Path.of("build", "v2-content"));
        ImageIO.write(img, "png", Path.of("build", "v2-content", "overlay.png").toFile());
        System.out.println("overlay: build/v2-content/overlay.png");
        System.out.println("图例：蓝=小型陆块岛体 红=热点链锥 黄=岛弧出水段");
    }
}
