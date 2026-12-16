package com.geogenesis.client.preview;

/**
 * 定稿高程配色（2026-11-03 定稿渲染器，见
 * {@code handoff/GeoGenesis-20261103-final.md} §4.1 与 {@code tools/cmp-render-versions.py}）。
 *
 * <p><b>唯一实现</b>：2D 预览（游戏内平面 / 独立窗口）、图例色带、探针都调用这里。</p>
 *
 * <p>色带按<b>世界高度 Y（方块）</b>绝对分档，不是按 e 归一化：</p>
 * <ul>
 *   <li>深海底 {@code -64} → 深海 {@code 0/50} → 浅海 {@code 62.999} 青色
 *       {@code (90,175,182)}（定稿视觉签名）→ {@code 63} 陆地绿 {@code (73,123,69)}；</li>
 *   <li>陆地 {@code 95} 草黄绿 → {@code 150} 褐 → {@code 220} 灰 → {@code 320} 雪白。</li>
 * </ul>
 * <p>海平面处 62.999 的青色与 63 的绿色形成硬切换，就是定稿图的海岸线表现，
 * 不另加暗色描边。</p>
 */
public final class HypsoPalette {

    /**
     * 定稿色阶锚点（Y 方块）。
     * <p>★ 2026-12-16：v2 世界改为 512 预算后自然峰顶可达 340+，原表在 320 封顶
     * ⇒ 320 以上全被压成同一片雪白。新增 400/496 两个锚点，320 及以下逐值不变
     * （定稿视觉签名保留），只把上半段拉开层次。</p>
     */
    private static final double[] STOPS = {-64, 0, 50, 62.999, 63, 95, 150, 220, 320, 400, 496};
    /** 与 STOPS 一一对应的 RGB。 */
    private static final int[][] COLORS = {
            {12, 37, 72},     // -64 深海底
            {24, 64, 102},    // 0   深海
            {42, 103, 135},   // 50  浅海
            {90, 175, 182},   // 62.999 浅滩青色（定稿签名）
            {73, 123, 69},    // 63  陆地绿
            {119, 150, 85},   // 95  草/丘陵
            {148, 128, 93},   // 150 高地褐
            {153, 150, 140},  // 220 山地灰
            {245, 245, 245},  // 320 雪
            {252, 252, 252},  // 400 高位雪原
            {255, 255, 255},  // 496 峰顶冰盖
    };

    private HypsoPalette() {
    }

    /** 按世界高度 Y（方块）取定稿色。 */
    public static int colorY(double y) {
        if (y <= STOPS[0]) return pack(COLORS[0]);
        int n = STOPS.length;
        if (y >= STOPS[n - 1]) return pack(COLORS[n - 1]);
        int i = 0;
        while (i < n - 2 && y > STOPS[i + 1]) i++;
        double t = (y - STOPS[i]) / (STOPS[i + 1] - STOPS[i]);
        int[] a = COLORS[i], b = COLORS[i + 1];
        int r = (int) Math.round(a[0] + (b[0] - a[0]) * t);
        int g = (int) Math.round(a[1] + (b[1] - a[1]) * t);
        int bl = (int) Math.round(a[2] + (b[2] - a[2]) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static int pack(int[] c) {
        return (c[0] << 16) | (c[1] << 8) | c[2];
    }
}
