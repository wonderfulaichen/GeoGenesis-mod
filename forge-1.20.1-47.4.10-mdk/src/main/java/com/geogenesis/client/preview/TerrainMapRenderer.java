package com.geogenesis.client.preview;

import com.geogenesis.worldgen.terrain.Cell;

/**
 * 2D 俯视地图的唯一渲染器（纯 Java，零 MC 依赖）。
 *
 * <p><b>游戏内平面窗口与独立 {@code runPreview} 共用本类</b>：两者只负责提供像素源
 * （chunk 缓存或 {@code ProgressiveSampler} 网格）、可选的叠加层（过滤/边界）和写入目标，
 * 颜色、光照、海岸线全部在这里完成，避免两只窗口各拼一套。</p>
 *
 * <p>颜色口径：高程按<b>世界高度 Y 绝对分档</b>走 {@link HypsoPalette}（与定稿 PNG
 * 同一色阶），其余图层走 {@link GeoPalette}；地形光照走 {@link MapRelief}（光照向量
 * 已归一化）。大范围档与精确档只是像素源不同，渲染结果同源。</p>
 */
public final class TerrainMapRenderer {

    /** 像素源：返回该屏幕像素对应的生产 {@link Cell}（无数据返回 null）。 */
    @FunctionalInterface
    public interface PixelSource {
        Cell cellAt(int px, int py, int worldX, int worldZ);
    }

    /** 叠加层（游戏内过滤/选中压暗、细胞/tile 边界）；返回修改后的 RGB。 */
    @FunctionalInterface
    public interface PixelOverlay {
        int apply(int rgb, Cell cell, int px, int py, int worldX, int worldZ);
    }

    /** 写入目标（Swing BufferedImage / MC NativeImage 适配）。 */
    @FunctionalInterface
    public interface PixelSink {
        void set(int px, int py, int rgb);
    }

    private TerrainMapRenderer() {
    }

    /**
     * @param w/h             目标像素尺寸
     * @param originX/originZ 视口左上角世界坐标（块）
     * @param blocksPerPixel  相邻像素的世界块间距
     * @param layer           图层
     * @param shade           是否叠地形光照/海岸（由调用方按开关与图层决定）
     * @param hydrology       是否叠河/湖水面
     * @return 实际写入的像素数（源无数据的像素跳过）
     */
    public static int paint(int w, int h, int originX, int originZ, double blocksPerPixel,
                            GeoPalette.PreviewLayer layer, int minY, int maxY,
                            boolean shade, boolean hydrology,
                            PixelSource source, PixelOverlay overlay, PixelSink sink) {
        int total = w * h;
        int[] rgb = new int[total];
        double[] height = new double[total];
        boolean[] valid = new boolean[total];

        boolean elevation = layer == GeoPalette.PreviewLayer.ELEVATION;
        // 高程图层默认不叠水域色；其他图层（或用户打开开关）叠。
        boolean hydroOverlay = hydrology && (!elevation || GeoPalette.isHydrologyOnElevation());
        // 湖泊：湖床走普通地表光照，水平水面在光照之后单独叠加。
        boolean[] lakeWater = hydroOverlay ? new boolean[total] : null;
        double[] lakeDepth = hydroOverlay ? new double[total] : null;
        int painted = 0;
        for (int py = 0; py < h; py++) {
            int wz = originZ + (int) Math.floor(py * blocksPerPixel);
            for (int px = 0; px < w; px++) {
                int wx = originX + (int) Math.floor(px * blocksPerPixel);
                Cell c = source.cellAt(px, py, wx, wz);
                if (c == null) continue;
                int base;
                if (elevation) {
                    // 定稿默认：按世界高度 Y 绝对分档（含 Y=62.999 青色浅滩）。
                    // 用户在「色带」页切换科学色带后才走 GeoPalette 的当前 LUT。
                    // 河/湖水域色默认不叠（定稿 PNG 只有色带+光照），由共用开关控制。
                    base = GeoPalette.colorElevationY(c.height);
                } else {
                    base = GeoPalette.color(layer, c, wx, wz, minY, maxY, false);
                }
                boolean lake = hydroOverlay && c.lakeMask;
                if (hydroOverlay && !lake) {
                    base = GeoPalette.applyHydrology(base, c);
                }
                int i = py * w + px;
                height[i] = c.height;
                valid[i] = true;
                if (overlay != null) base = overlay.apply(base, c, px, py, wx, wz);
                rgb[i] = base;
                if (lake) {
                    lakeWater[i] = true;
                    lakeDepth[i] = Math.max(0.0, c.riverSurfaceY - c.height);
                }
                painted++;
            }
        }

        if (shade) {
            // 1:1 精确档按定稿原式（不平滑）；缩小视图不再额外 3×3 平均，
            // 否则会软化定稿的原始地形梯度（与参考 PNG 对比时可见沟谷变钝）。
            MapRelief.apply(rgb, w, h, height, valid, blocksPerPixel, false);
        }
        if (hydroOverlay) {
            for (int py = 0; py < h; py++) {
                for (int px = 0; px < w; px++) {
                    int i = py * w + px;
                    if (lakeWater[i]) rgb[i] = GeoPalette.applyLakePlane(rgb[i], lakeDepth[i]);
                }
            }
        }
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                int i = py * w + px;
                if (valid[i]) sink.set(px, py, rgb[i]);
            }
        }
        return painted;
    }
}
