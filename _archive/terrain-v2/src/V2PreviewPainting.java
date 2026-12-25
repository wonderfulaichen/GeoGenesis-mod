package com.geogenesis.worldgen.terrain.v2;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Reusable painting for the V2 diagnostic maps: value-to-colour blending, zero contours and the
 * standard map header plus provenance JSON. Contains no sampling, so previews stay independent
 * of each other's models.
 */
final class V2PreviewPainting {
    private static final Color CONTOUR = new Color(250, 249, 238, 205);

    /** Blends a scalar grid between two colours using a fixed scale. */
    BufferedImage colors(V2PreviewFrame frame, double[] values, double min, double max,
                         Color low, Color high) {
        if (values.length != frame.pixelCount()) {
            throw new IllegalArgumentException("colour grid size does not match frame");
        }
        double range = max - min;
        if (!(range > 0.0)) range = 1.0;
        BufferedImage image = new BufferedImage(frame.size(), frame.size(), BufferedImage.TYPE_INT_RGB);
        int lowRgb = low.getRGB() & 0xffffff;
        int highRgb = high.getRGB() & 0xffffff;
        for (int py = 0; py < frame.size(); py++) {
            for (int px = 0; px < frame.size(); px++) {
                double value = values[py * frame.size() + px];
                if (!Double.isFinite(value)) throw new IllegalArgumentException("channel must be finite");
                double t = Math.max(0.0, Math.min(1.0, (value - min) / range));
                image.setRGB(px, py, blend(lowRgb, highRgb, t));
            }
        }
        return image;
    }

    /**
     * Terrain colour map reproducing the reference generator's rule
     * ({@code 参考/terrain/worldgen-master/src/render.rs}, {@code render_map}).
     *
     * <p>Three properties of that rule matter and all three differ from a conventional
     * hypsometric hillshade:</p>
     * <ol>
     *   <li><b>Absolute bands, not relative normalisation.</b> Colour is chosen from the height in
     *       metres against fixed thresholds: beach below 5 m, lowland 5–500, upland 500–1500,
     *       mountain 1500–3000, snow above 3000. A world whose peaks are only 500 m therefore reads
     *       as all green, which is the reference's intent. Normalising against the scene maximum
     *       instead would paint low hills as snow and make two worlds incomparable.</li>
     *   <li><b>No hillshade.</b> The reference output is flat colour; adding diffuse lighting
     *       changes the picture into something the reference never produces.</li>
     *   <li><b>Beach band and water ramps at fixed depths.</b> A 5 m sand ring separates land from
     *       sea, and water runs coast → shallow → mid → deep over 5 km, again absolutely.</li>
     * </ol>
     *
     * <p>V2 heights are carried in abstract {@code e} units. They are converted with
     * {@link #E_TO_METRES} so the same thresholds apply; that constant is the only knob and is
     * documented where it is declared.</p>
     */
    BufferedImage referenceTerrain(V2PreviewFrame frame, double[] values) {
        if (values.length != frame.pixelCount()) {
            throw new IllegalArgumentException("height grid size does not match frame");
        }
        int size = frame.size();
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double e = values[py * size + px];
                if (!Double.isFinite(e)) throw new IllegalArgumentException("height must be finite");
                int[] rgb = referenceColor(e * E_TO_METRES);
                image.setRGB(px, py, rgb[0] << 16 | rgb[1] << 8 | rgb[2]);
            }
        }
        return image;
    }

    /**
     * ★ 2026-12-03：按 <b>生产 e</b> 出图（而非"参考米"）。
     *
     * <p>与 {@link #referenceTerrain} 的区别：那个把值当"参考米"再 ×{@link #E_TO_METRES}；
     * 本方法直接把值当 e ∈ [−1,+1]，走 {@link #elevationColor} 的 e 分档。
     * 这样配色反映的是<b>最终 MC 地形的纵向分布</b>，而不是原始米制高度。</p>
     */
    BufferedImage terrainFromE(V2PreviewFrame frame, double[] eValues) {
        if (eValues.length != frame.pixelCount()) {
            throw new IllegalArgumentException("height grid size does not match frame");
        }
        int size = frame.size();
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double e = eValues[py * size + px];
                if (!Double.isFinite(e)) throw new IllegalArgumentException("e must be finite");
                int[] rgb = elevationColor(e);
                image.setRGB(px, py, rgb[0] << 16 | rgb[1] << 8 | rgb[2]);
            }
        }
        return image;
    }

    /**
     * Abstract elevation units to reference metres.
     *
     * <p>The reference generator works in metres, with land spanning roughly 0–6000 m. The
     * composite candidate's land currently spans about 0–0.98 e. Mapping 1 e ≈ 6000 m would put its
     * whole land surface in the snow band, so the useful correspondence is chosen from the
     * Minecraft height budget instead: production maps {@code e} to Y with
     * {@code Y = 63 + 180e}, i.e. one e unit is 180 blocks. A block is about one metre, so 1 e is
     * 180 "reference metres". That keeps the bands meaningful — a peak at 0.98 e lands near
     * 176 m, i.e. lowland/upland, which is exactly what a 180-block-tall peak should look like
     * next to a 6000 m reference planet.</p>
     *
     * <p><b>Consequence, stated plainly:</b> with the current land amplitudes the candidate cannot
     * reach the reference's snow band at all. That is a statement about the terrain, not about the
     * renderer — the palette is now honest about it instead of rescaling to hide it.</p>
     */
    static final double E_TO_METRES = 180.0;

    /** Reference palette, band by band, in reference metres. */
    static int[] referenceColor(double metres) {
        if (metres <= 0.0) {
            double depth = Math.min(-metres, 5000.0) / 5000.0;
            if (depth < 0.15) return lerp(COAST_SHALLOW, WATER_SHALLOW, depth / 0.15);
            if (depth < 0.5) return lerp(WATER_SHALLOW, WATER_MID, (depth - 0.15) / 0.35);
            return lerp(WATER_MID, WATER_DEEP, (depth - 0.5) / 0.5);
        }
        double h = Math.min(metres, 6000.0);
        if (h < 5.0) return BEACH_SAND;
        if (h < 500.0) return lerp(LAND_LOW, LAND_MID, (h - 5.0) / 495.0);
        if (h < 1500.0) return lerp(LAND_MID, LAND_HIGH, (h - 500.0) / 1000.0);
        if (h < 3000.0) return lerp(MOUNTAIN_LOW, MOUNTAIN_HIGH, (h - 1500.0) / 1500.0);
        return lerp(MOUNTAIN_HIGH, SNOW, Math.min(1.0, (h - 3000.0) / 3000.0));
    }

    /**
     * ★ 2026-12-03：<b>按生产 e 上色</b>（e ∈ [−1,+1]，0 = 海平面）。
     *
     * <p><b>为什么需要它</b>：{@link #referenceColor} 按"参考米"分档（深海 0~5000、
     * 陆地 5~6000）。但我们的地形是<b>米制</b>（深海 −4500、雪山 +3500），
     * 若直接把米丢进 referenceColor：
     * <ul>
     *   <li>深海 −4500 落在最深档 ⇒ 一片纯深蓝</li>
     *   <li>陆地 40~600 米全落在"低地"档 ⇒ 一片绿</li>
     *   <li>雪山要 3000 米以上 ⇒ 绝大多数陆地永远不是白</li>
     * </ul>
     *
     * <p>参考项目（wegener）的高程是 <b>MC 方块坐标</b> −56~445，纵向只有 500 格：
     * 海平面 63、陆架坡折 56、海岸平原 66、内陆 67、峰 445。
     * 它的配色按这个窄区间分档，所以"海岸附近就是浅蓝、内陆不远就是棕/白"。</p>
     *
     * <p>本方法把 e 换算成<b>等价的 MC 高度位置</b>（{@code y = 63 + e × 217}，
     * 217 是生产 HeightCurve 陆/海两侧量级的平均），再映射到 0~1 的调色带，
     * 使 e=0 恰是海岸、e=0.92（陆地峰）接近雪线、e=−0.55（深海）是最深档。</p>
     */
    static int[] elevationColor(double e) {
        // 折算到参考项目的"纵向归一位置" 0..1（0 = 最深、1 = 最高）
        // e = +1   → 1.0（雪顶）
        // e =  0   → 0.5（海岸线附近的中性点，下方是浅海、上方是海岸平原）
        // e = −1   → 0.0（深渊）
        double t = Math.max(0.0, Math.min(1.0, (e + 1.0) * 0.5));
        // 分档：0~0.42 深海→浅海；0.42~0.50 近岸浅滩；0.50~0.60 海岸平原；
        //       0.60~0.78 丘陵/高地；0.78~0.90 山地；0.90~1.0 雪山
        if (t < 0.30) return lerp(WATER_DEEP, WATER_MID, t / 0.30);
        if (t < 0.42) return lerp(WATER_MID, WATER_SHALLOW, (t - 0.30) / 0.12);
        if (t < 0.48) return lerp(WATER_SHALLOW, COAST_SHALLOW, (t - 0.42) / 0.06);
        if (t < 0.50) return BEACH_SAND;
        if (t < 0.60) return lerp(LAND_LOW, LAND_MID, (t - 0.50) / 0.10);
        if (t < 0.78) return lerp(LAND_MID, LAND_HIGH, (t - 0.60) / 0.18);
        if (t < 0.90) return lerp(MOUNTAIN_LOW, MOUNTAIN_HIGH, (t - 0.78) / 0.12);
        return lerp(MOUNTAIN_HIGH, SNOW, (t - 0.90) / 0.10);
    }

    // Palette copied from the reference renderer so the pictures are directly comparable.
    private static final int[] WATER_DEEP = {18, 36, 70};
    private static final int[] WATER_MID = {32, 55, 92};
    private static final int[] WATER_SHALLOW = {38, 78, 120};
    private static final int[] COAST_SHALLOW = {52, 100, 145};
    private static final int[] LAND_LOW = {70, 130, 62};
    private static final int[] LAND_MID = {140, 180, 100};
    private static final int[] LAND_HIGH = {190, 170, 120};
    private static final int[] MOUNTAIN_LOW = {140, 120, 100};
    private static final int[] MOUNTAIN_HIGH = {220, 220, 215};
    private static final int[] SNOW = {245, 248, 250};
    private static final int[] BEACH_SAND = {210, 200, 160};

    private static int[] lerp(int[] from, int[] to, double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        return new int[]{
                (int) Math.round(from[0] + (to[0] - from[0]) * clamped),
                (int) Math.round(from[1] + (to[1] - from[1]) * clamped),
                (int) Math.round(from[2] + (to[2] - from[2]) * clamped)};
    }

    private static int[] interpolate(int[][] stops, double t) {
        double x = Math.max(0.0, Math.min(1.0, t)) * (stops.length - 1);
        int i = (int) Math.min(stops.length - 2, Math.floor(x));
        double f = x - i;
        return new int[]{
                (int) Math.round(stops[i][0] + (stops[i + 1][0] - stops[i][0]) * f),
                (int) Math.round(stops[i][1] + (stops[i + 1][1] - stops[i][1]) * f),
                (int) Math.round(stops[i][2] + (stops[i + 1][2] - stops[i][2]) * f)};
    }

    private static int clampChannel(double value) {
        return (int) Math.max(0, Math.min(255, Math.round(value)));
    }

    void drawZeroContour(BufferedImage image, V2PreviewFrame frame,
                         List<V2ZeroContour.Segment> segments) {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,
                    RenderingHints.VALUE_STROKE_PURE);
            graphics.setColor(CONTOUR);
            graphics.setStroke(new BasicStroke(2.2f));
            for (V2ZeroContour.Segment segment : segments) {
                graphics.drawLine(frame.pixelX(segment.x1()), frame.pixelZ(segment.z1()),
                        frame.pixelX(segment.x2()), frame.pixelZ(segment.z2()));
            }
        } finally {
            graphics.dispose();
        }
    }

    private static void addStandardHeader(BufferedImage image, long seed, double originX,
                                          double originZ, double blocksPerPixel, String channel,
                                          String description) {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(13, 18, 22, 220));
            graphics.fillRect(0, 0, image.getWidth(), 58);
            graphics.setColor(new Color(247, 247, 241));
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            graphics.drawString(channel + " | PURE JAVA TECTONIC COMPOSITE CANDIDATE", 10, 18);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            graphics.drawString(String.format(Locale.ROOT,
                    "seed=%d origin=(%.0f,%.0f) step=%.1f; reference band palette; no Minecraft mapping",
                    seed, originX, originZ, blocksPerPixel), 10, 35);
            graphics.drawString(description, 10, 51);
        } finally {
            graphics.dispose();
        }
    }

    private static int blend(int low, int high, double t) {
        int red = (int) Math.round(((low >> 16) & 255) * (1.0 - t) + ((high >> 16) & 255) * t);
        int green = (int) Math.round(((low >> 8) & 255) * (1.0 - t) + ((high >> 8) & 255) * t);
        int blue = (int) Math.round((low & 255) * (1.0 - t) + (high & 255) * t);
        return red << 16 | green << 8 | blue;
    }
}
