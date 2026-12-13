package com.geogenesis.worldgen.surface.visual;

/**
 * 视觉线专用的轻量「空间相关」抖动噪声（纯 Java，无状态）。
 *
 * <p>为什么不用逐格 hash：逐格独立抖动会把阈值附近的边界打成“盐和胡椒”碎斑
 * （项目历史已诊断过一次，见 {@code SurfaceBlockProbe}）。这里用格点 value noise
 * + smoothstep 插值，抖动值在 6~20 格的尺度上连续变化 ⇒ 边界是斑块/曲线，不是噪点。</p>
 */
public final class VisualNoise {

    private VisualNoise() {
    }

    /** 双倍频 value noise，返回约 [-1,1]。{@code scale} 是基础波长（wu 格）。 */
    public static double value(double x, double z, double scale, int salt) {
        double a = value01(x, z, scale, salt) - 0.5;
        double b = value01(x + 17.0, z - 11.0, scale * 3.0, salt + 1) - 0.5;
        return (a * 1.4 + b * 0.6) * 2.0;
    }

    /** 单倍频 value noise，返回 [0,1]。 */
    public static double value01(double x, double z, double scale, int salt) {
        double fx = x / scale;
        double fz = z / scale;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double tx = smooth(fx - ix);
        double tz = smooth(fz - iz);
        double v00 = hash01(ix, iz, salt);
        double v10 = hash01(ix + 1, iz, salt);
        double v01 = hash01(ix, iz + 1, salt);
        double v11 = hash01(ix + 1, iz + 1, salt);
        return mix(mix(v00, v10, tx), mix(v01, v11, tx), tz);
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double mix(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double hash01(int x, int z, int salt) {
        long h = ((long) x << 32) ^ (z & 0xFFFFFFFFL) ^ ((long) salt << 48) ^ 0x9E3779B97F4A7C15L;
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /** 确定性 53 位 hash → [0,1)；树锚点/分类抖动共用。 */
    public static double hash01(long h) {
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
