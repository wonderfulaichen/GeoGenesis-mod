package com.geogenesis.client.preview;

/**
 * 2D 地图光照后处理（纯 Java，零 MC 依赖，Swing / 游戏内共用）。
 *
 * <p><b>口径 = 2026-11-03 定稿渲染器</b>（{@code tools/cmp-render-versions.py} /
 * {@code render-islands-big.py}）：</p>
 * <ul>
 *   <li>法线 {@code (−dh/dx, 1, −dh/dz)}，光源 {@code (−0.5, −0.35, 1.0)} <b>先归一化</b>；</li>
 *   <li>{@code lit = clip((−gx·Lx − gz·Lz + Lz) / sqrt(gx²+gz²+1), 0, 1)}；</li>
 *   <li>亮度系数 {@code 0.42 + 0.72·lit}（定稿图同一公式，水陆同系数）；</li>
 *   <li>不做高度平滑；不做暗色海岸描边（海岸由 {@link HypsoPalette} 的
 *       Y=62.999 青色 → Y=63 绿色硬切换表达）。</li>
 * </ul>
 */
public final class MapRelief {

    /**
     * 定稿光向量：{@code (-0.5,-0.35,1.0)} <b>先归一化</b>再参与点积。
     *
     * <p>⚠ 2026-12-15 实测偏差根因：旧实现直接把三分量塞进点积而没归一化，
     * 平坦地面 {@code lit=1.0}（定稿应为 {@code 0.853}）⇒ 整图偏亮、山体阴影变浅。
     * 定稿 PNG 与该归一化公式逐像素一致（MAE=0）。</p>
     */
    private static final double LIGHT_NORM = Math.sqrt(0.5 * 0.5 + 0.35 * 0.35 + 1.0 * 1.0);
    private static final double LX = -0.5 / LIGHT_NORM;
    private static final double LY = 1.0 / LIGHT_NORM;
    private static final double LZ = -0.35 / LIGHT_NORM;

    private MapRelief() {
    }

    /**
     * 水平面（法线竖直向上）的统一受光系数。
     *
     * <p>湖面是水平面，不随湖床起伏产生坡度明暗；预览用它给水面单独着色，
     * 与普通地表共用同一光源口径（{@code 0.42 + 0.72·LY}）。</p>
     */
    public static double flatLightFactor() {
        return 0.42 + 0.72 * LY;
    }

    /**
     * @param rgb            像素颜色（0xRRGGBB，原地修改）
     * @param height         每像素世界高度 Y（方块）
     * @param valid          每像素是否有数据
     * @param blocksPerPixel 相邻像素的世界块间距
     */
    public static void apply(int[] rgb, int w, int h, double[] height,
                             boolean[] valid, double blocksPerPixel) {
        apply(rgb, w, h, height, valid, blocksPerPixel, false);
    }

    /**
     * @param smooth 是否做 3×3 高度平均：只用于<b>缩小视图</b>（大范围档或
     *               {@code blocksPerPixel > 1} 的像素重复采样），消除网格放大造成的
     *               梯度跳变纹；1:1 精确档保持定稿的原始梯度（不平滑）。
     */
    public static void apply(int[] rgb, int w, int h, double[] height,
                             boolean[] valid, double blocksPerPixel, boolean smooth) {
        if (w < 3 || h < 3) return;
        double[] hts = height;
        if (smooth) {
            hts = height.clone();
            for (int py = 1; py < h - 1; py++) {
                for (int px = 1; px < w - 1; px++) {
                    int idx = py * w + px;
                    if (!valid[idx]) continue;
                    double sum = 0;
                    int cnt = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int n = idx + dy * w + dx;
                            if (valid[n]) { sum += height[n]; cnt++; }
                        }
                    }
                    if (cnt >= 3) hts[idx] = sum / cnt;
                }
            }
        }
        double inv = 1.0 / (2.0 * Math.max(1e-6, blocksPerPixel));
        for (int py = 1; py < h - 1; py++) {
            for (int px = 1; px < w - 1; px++) {
                int idx = py * w + px;
                if (!valid[idx] || !valid[idx - 1] || !valid[idx + 1]
                        || !valid[idx - w] || !valid[idx + w]) continue;
                double gx = (hts[idx + 1] - hts[idx - 1]) * inv;
                double gz = (hts[idx + w] - hts[idx - w]) * inv;
                double norm = Math.sqrt(gx * gx + gz * gz + 1.0);
                double lit = (-gx * LX - gz * LZ + LY) / norm;
                lit = Math.max(0.0, Math.min(1.0, lit));
                double f = 0.42 + 0.72 * lit;
                rgb[idx] = scale(rgb[idx], f);
            }
        }
    }

    private static int scale(int rgb, double f) {
        int r = clamp255(((rgb >> 16) & 0xFF) * f);
        int g = clamp255(((rgb >> 8) & 0xFF) * f);
        int b = clamp255((rgb & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }

    private static int clamp255(double v) {
        // 与定稿 np.uint8(...) 一样向下截断（不是四舍五入），避免 1 级色差累积。
        return Math.max(0, Math.min(255, (int) v));
    }
}
