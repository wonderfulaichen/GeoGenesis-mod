package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.util.Locale;

/**
 * <b>conv 场数值校验探针（2026-11-19）</b>——回答"为什么图上红蓝与板块碰撞对不上"。
 *
 * <p>做法：找一条真实的板块边界，沿<b>法向</b>穿过它打点，逐点打印
 * {@code dist / conv / btype / 两侧板块速度}，看 conv 是否真的在边界处
 * 反映"这两块板相向还是背离"。</p>
 *
 * <p>用法：{@code gradlew runConvCheckProbe [-PprobeArgs="x z 方向长度"]}</p>
 */
public final class ConvCheckProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        double cx = args.length > 0 ? Double.parseDouble(args[0]) : 0;
        double cz = args.length > 1 ? Double.parseDouble(args[1]) : 0;
        double len = args.length > 2 ? Double.parseDouble(args[2]) : 1200;

        TectonicField tect = new TectonicField(SEED);

        // 1) 从给定点出发，沿 8 个方向找"最近的边界"（dist 最小处）
        double bestD = 1e18, bestX = 0, bestZ = 0, bestAng = 0;
        for (int k = 0; k < 64; k++) {
            double ang = Math.PI * 2 * k / 64;
            for (double r = 0; r <= len; r += 10) {
                double x = cx + Math.cos(ang) * r, z = cz + Math.sin(ang) * r;
                double d = tect.sample(x, z).dist();
                if (d < bestD) { bestD = d; bestX = x; bestZ = z; bestAng = ang; }
                if (d < 5) break;
            }
        }
        System.out.printf(Locale.ROOT,
                "=== ConvCheckProbe  起点(%.0f,%.0f)  找到边界点(%.0f,%.0f) dist=%.1fwu ===%n",
                cx, cz, bestX, bestZ, bestD);

        // 2) 沿法向（垂直于边界：用 dist 梯度方向近似）穿过去
        double h = 40;
        double gx = tect.sample(bestX + h, bestZ).dist() - tect.sample(bestX - h, bestZ).dist();
        double gz = tect.sample(bestX, bestZ + h).dist() - tect.sample(bestX, bestZ - h).dist();
        double gl = Math.hypot(gx, gz);
        if (gl < 1e-9) { System.out.println("梯度退化，改用扫描方向"); gx = Math.cos(bestAng); gz = Math.sin(bestAng); gl = 1; }
        double nx = gx / gl, nz = gz / gl;
        System.out.printf(Locale.ROOT, "法向 = (%.3f, %.3f)%n%n", nx, nz);

        System.out.println("   偏移      x        z      dist   conv    btype  rate    stress");
        System.out.println("--------------------------------------------------------------------------");
        for (double t = -600; t <= 600; t += 50) {
            double x = bestX + nx * t, z = bestZ + nz * t;
            TectonicField.Sample s = tect.sample(x, z);
            System.out.printf(Locale.ROOT,
                    "  %+6.0f  %7.0f  %7.0f  %6.1f  %+6.3f   %-11s %5.3f  %+6.3f%n",
                    t, x, z, s.dist(), s.conv(), bt(s.btype()), s.rate(), s.stress());
        }

        // 3) 板块内部（远离边界）也打几个点，验证 conv 是否真的归零
        System.out.println();
        System.out.println("  板块内部采样（距边界 300/600/900/1200wu 处，conv 应趋于 0）：");
        for (double t : new double[]{300, 600, 900, 1200}) {
            double x = bestX + nx * t, z = bestZ + nz * t;
            TectonicField.Sample s = tect.sample(x, z);
            System.out.printf(Locale.ROOT,
                    "    %+6.0f  (%.0f,%.0f)  dist=%6.1f  conv=%+7.4f%n",
                    t, x, z, s.dist(), s.conv());
        }
    }

    private static String bt(int b) {
        return switch (b) {
            case TectonicField.CONVERGENT -> "CONVERGENT";
            case TectonicField.DIVERGENT -> "DIVERGENT";
            case TectonicField.TRANSFORM -> "TRANSFORM";
            default -> "INTERIOR";
        };
    }

    private ConvCheckProbe() { }
}
