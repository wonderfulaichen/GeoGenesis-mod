package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.util.Locale;

/**
 * <b>配对稳定性验证探针（2026-11-19）</b>——回答「边界两侧的 c1/c2 是否是同一对」。
 *
 * <p>这是 {@code conv} 所有问题的前提：如果穿过一条边界时"最近两块板块"换了人，
 * 那么任何基于 c1/c2 的配对量（conv / btype）都会在边界上发生<b>语义跳变</b>——
 * 表现为用户看到的"红蓝与板块碰撞对不上"。</p>
 *
 * <p>做法：找一条边界，沿其法向打点，逐点打印<b>最近种子的格号 (cx,cz)</b>
 * 与次近种子格号，观察它们是否稳定。</p>
 *
 * <p>用法：{@code gradlew runPairStabilityProbe [-PprobeArgs="x z len"]}</p>
 */
public final class PairStabilityProbe {

    private static final long SEED = 9139912035078620160L;

    // 与生产同步
    private static final double SPACING = 2400.0;
    private static final double JITTER = 0.7;
    private static final double WARP_A = 500.0, WARP_F = 1.0 / 1000.0;
    private static final long SALT_SEED = 0x9E3779B97F4A7C15L;
    private static final long SALT_VEL = 0xBF58476D1CE4E5B9L;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        double cx = args.length > 0 ? Double.parseDouble(args[0]) : 0;
        double cz = args.length > 1 ? Double.parseDouble(args[1]) : 0;
        double len = args.length > 2 ? Double.parseDouble(args[2]) : 1200;

        TectonicField tect = new TectonicField(SEED);

        // 1) 找最近的边界点
        double bestD = 1e18, bx = 0, bz = 0;
        for (int k = 0; k < 64; k++) {
            double ang = Math.PI * 2 * k / 64;
            for (double r = 0; r <= len; r += 10) {
                double x = cx + Math.cos(ang) * r, z = cz + Math.sin(ang) * r;
                double d = tect.sample(x, z).dist();
                if (d < bestD) { bestD = d; bx = x; bz = z; }
            }
        }
        System.out.printf(Locale.ROOT,
                "=== PairStabilityProbe  边界点(%.0f,%.0f) dist=%.1f ===%n%n", bx, bz, bestD);

        // 2) 法向 = dist 梯度
        double h = 40;
        double gx = tect.sample(bx + h, bz).dist() - tect.sample(bx - h, bz).dist();
        double gz = tect.sample(bx, bz + h).dist() - tect.sample(bx, bz - h).dist();
        double gl = Math.hypot(gx, gz);
        double nx = gx / gl, nz = gz / gl;
        System.out.printf(Locale.ROOT, "法向 = (%.4f, %.4f)%n%n", nx, nz);

        System.out.println("   偏移    dist    c1格号      c2格号      配对稳定?  conv     btype");
        System.out.println("------------------------------------------------------------------------------");
        long prevC1 = Long.MIN_VALUE, prevC2 = Long.MIN_VALUE;
        int switches = 0;
        for (double t = -400; t <= 400; t += 25) {
            double x = bx + nx * t, z = bz + nz * t;
            TectonicField.Sample s = tect.sample(x, z);
            long[] pair = nearestPair(x, z);
            boolean same = (pair[0] == prevC1 && pair[1] == prevC2);
            if (prevC1 != Long.MIN_VALUE && !same) switches++;
            System.out.printf(Locale.ROOT,
                    "  %+6.0f  %6.1f  (%3d,%3d)  (%3d,%3d)   %s   %+6.3f  %s%n",
                    t, s.dist(),
                    (int) (pair[0] >> 32), (int) (pair[0] & 0xFFFFFFFFL),
                    (int) (pair[1] >> 32), (int) (pair[1] & 0xFFFFFFFFL),
                    same ? " same " : "**CHANGED**",
                    s.conv(), bt(s.btype()));
            prevC1 = pair[0];
            prevC2 = pair[1];
        }
        System.out.printf(Locale.ROOT, "%n配对切换次数（±400wu 内）：%d%n", switches);
        if (switches > 0) {
            System.out.println("  ⇒ 配对确实不稳定：conv/btype 在边界上会语义跳变。");
        } else {
            System.out.println("  ⇒ 配对稳定：问题不在配对切换，在别处。");
        }
    }

    /** 最近两个种子的格号（编码 cx<<32 ^ cz）。 */
    private static long[] nearestPair(double x, double z) {
        double wx = x + WARP_A * vnoise(x * WARP_F, z * WARP_F, 0x2C6EF1A384BD9075L);
        double wz = z + WARP_A * vnoise(x * WARP_F + 17.3, z * WARP_F + 31.7,
                0x2C6EF1A384BD9076L);
        int bx = (int) Math.floor(wx / SPACING), bz = (int) Math.floor(wz / SPACING);
        double d1 = 1e18, d2 = 1e18;
        int a1x = 0, a1z = 0, a2x = 0, a2z = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int ccx = bx + dx, ccz = bz + dz;
                long hs = hash(ccx, ccz, SALT_SEED);
                double sx = (ccx + 0.5 + (unit(hs) - 0.5) * JITTER) * SPACING;
                double sz = (ccz + 0.5 + (unit(hs >>> 24) - 0.5) * JITTER) * SPACING;
                double d = Math.hypot(wx - sx, wz - sz);
                if (d < d1) { d2 = d1; a2x = a1x; a2z = a1z; d1 = d; a1x = ccx; a1z = ccz; }
                else if (d < d2) { d2 = d; a2x = ccx; a2z = ccz; }
            }
        }
        return new long[]{((long) a1x << 32) ^ (a1z & 0xFFFFFFFFL),
                          ((long) a2x << 32) ^ (a2z & 0xFFFFFFFFL)};
    }

    private static String bt(int b) {
        return switch (b) {
            case TectonicField.CONVERGENT -> "CONVERGENT";
            case TectonicField.DIVERGENT -> "DIVERGENT";
            case TectonicField.TRANSFORM -> "TRANSFORM";
            default -> "INTERIOR";
        };
    }

    private static long hash(int x, int z, long salt) {
        long hh = (long) x * 374761393L + (long) z * 668265263L + salt + SEED * 0x9E3779B9L;
        hh = (hh ^ (hh >>> 16)) * 1274126177L;
        return hh ^ (hh >>> 16);
    }

    private static double unit(long hh) {
        return (hh & 0xFFFFFFL) / (double) 0x1000000L;
    }

    private static double vnoise(double x, double z, long salt) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double tx = fx * fx * (3 - 2 * fx), tz = fz * fz * (3 - 2 * fz);
        double v00 = unit(hash(ix, iz, salt)), v10 = unit(hash(ix + 1, iz, salt));
        double v01 = unit(hash(ix, iz + 1, salt)), v11 = unit(hash(ix + 1, iz + 1, salt));
        double a = v00 + (v10 - v00) * tx, b = v01 + (v11 - v01) * tx;
        return (a + (b - a) * tz) * 2.0 - 1.0;
    }

    private PairStabilityProbe() { }
}
