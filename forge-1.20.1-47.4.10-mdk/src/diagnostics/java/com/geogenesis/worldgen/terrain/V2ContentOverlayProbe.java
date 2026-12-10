package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.V2BaseProvider;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * 「岛屿内容」标注图（2026-12-10，更新到当前三类岛）。
 *
 * <p>把三类岛屿内容在窗口内画成半透明色块：</p>
 * <ul>
 *   <li><b>蓝</b>：小型陆块尺寸类的岛体（微型陆瓣 value &gt; 0 且该点陆地）；</li>
 *   <li><b>红</b>：热点岛陆块（{@code V2HotspotIslandFields.value > 0}）；</li>
 *   <li><b>黄</b>：弧岛陆块（{@code V2ArcIslandFields.value > 0}）。</li>
 * </ul>
 *
 * <p>★ 2026-12-10 更新：原版画的是旧 {@code V2HotspotChainField}（锥，已退役）与
 * {@code OceanFeatures} 弧出水段（已退役），已与生产不符。现在直接调用当前
 * 生产类的陆块场（只读），保证标注与图一致。</p>
 *
 * <p>只读诊断，不改变地形。输出 {@code build/v2-content/overlay.png}（ARGB）。</p>
 */
public final class V2ContentOverlayProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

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

        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        double wuPerPx = 2.0 * radius / (size - 1);
        double x0 = cx - radius;
        double z0 = cz - radius;
        double hs = params.horizontalScale();

        // 蓝（小型陆块岛体）逐像素；红（热点岛）/黄（弧岛）每 2px 计算。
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
                    boolean hot = crust.debugHotspotValue(x * hs, z * hs) > 0.0;
                    boolean arc = crust.debugArcValue(x * hs, z * hs) > 0.0;
                    if (hot || arc) {
                        int color = hot ? 0x66_FF3020 : 0x66_FFDC00;
                        for (int dj = 0; dj < 2 && j + dj < size; dj++) {
                            for (int di = 0; di < 2 && i + di < size; di++) {
                                img.setRGB(i + di, j + dj, color);
                            }
                        }
                    }
                }
            }
        }

        Files.createDirectories(Path.of("build", "v2-content"));
        ImageIO.write(img, "png", Path.of("build", "v2-content", "overlay.png").toFile());
        System.out.println("overlay: build/v2-content/overlay.png");
        System.out.println("图例：蓝=小型陆块岛体 红=热点岛陆块 黄=弧岛陆块");
    }
}
