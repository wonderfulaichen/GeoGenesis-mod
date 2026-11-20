package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.util.Locale;

/**
 * <b>类型化距离场诊断探针（2026-11-20）</b>——验证 distConv/distDiv 聚合的 correctness。
 *
 * <p>对指定世界坐标打印完整 Sample 字段，重点检查：</p>
 * <ul>
 *   <li><b>order-2 边泄漏</b>：板块内部（dist 大）却出现 distDiv≈0 的蓝斑 ——
 *       嫌疑是"到两颗种子等距的轨迹"（二阶 Voronoi 边）上 prox≈0 绕过了
 *       prox Gaussian，而 excess 惩罚（σ=160）压到 w≈1e-7 级别后
 *       仍相对主导加权平均。</li>
 *   <li><b>顶点红刺</b>：汇聚带沿边界延长线斜伸 —— 嫌疑是延长线上
 *       excess 增长慢（第三种子恰在延长线正后方时 excess≈0）。</li>
 * </ul>
 *
 * <p>用法：{@code gradlew runTypedFieldDiagProbe -PprobeArgs="x z [x z ...]"}（世界坐标 wu）</p>
 */
public final class TypedFieldDiagProbe {

    private static final long SEED = 9139912035078620160L;

    /**
     * 无参时的默认诊断点集（CrustTrendProbe 默认窗口内，2026-11-20 首次出图）：
     * 三个"板块内部蓝斑" + 一个"顶点红刺" + 一个正常红带 + 一个正常板块内部。
     * 图→世界坐标换算：world = origin + px·step（origin=−5604，step=8）。
     */
    private static final double[][] DEFAULT_POINTS = {
            {-3764, -1124},   // 蓝斑 1（左中，板块内部——不该有裂谷）
            {1596, 3596},     // 蓝斑 2（中下）
            {1276, -4564},    // 蓝斑 3（右上）
            {2876, 1436},     // 红刺（右中顶点附近斜伸）
            {-4, -4804},      // 正常红带（中上，贴边界）
            {-2004, -2004},   // 正常板块内部（应全 INF / 0）
    };

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TectonicField tect = new TectonicField(SEED);

        System.out.println("   世界坐标       dist   distRaw    distConv  strC     distDiv   strD     conv    btype");
        System.out.println("--------------------------------------------------------------------------------------------");
        // 备用入口：单个逗号分隔参数（Git Bash → cmd 传含空格的 -P 参数会被拆碎）
        String[] tokens = args.length == 1 && args[0].contains(",")
                ? args[0].split(",") : args;
        if (tokens.length == 1 && "scan".equals(tokens[0])) {
            scanAnomalies(tect);
            return;
        }
        for (int i = 0; i + 1 < tokens.length; i += 2) {
            diag(tect, Double.parseDouble(tokens[i]), Double.parseDouble(tokens[i + 1]));
        }
        if (tokens.length == 0) {
            for (double[] p : DEFAULT_POINTS) {
                diag(tect, p[0], p[1]);
            }
        }
    }

    /**
     * 全窗口异常签名扫描：找"离真实边界远（dist&gt;300）但聚合距离小（&lt;350）"的点
     * ——这是<b>延长线泄漏</b>的特征签名（真实边界的邻域内 dist 与 distConv 应同步小）。
     */
    private static void scanAnomalies(TectonicField tect) {
        final int ORIGIN = -5604, STEP = 16, SIZE = 141;
        int leakC = 0, leakD = 0, checked = 0;
        System.out.println("=== 延长线泄漏签名扫描（dist>300 但 distConv/distDiv < 350）===");
        for (int py = 0; py < SIZE; py++) {
            for (int px = 0; px < SIZE; px++) {
                double x = ORIGIN + px * (double) STEP;
                double z = ORIGIN + py * (double) STEP;
                TectonicField.Sample s = tect.sample(x, z);
                checked++;
                if (s.dist() > 300 && s.distConv() < 350) {
                    leakC++;
                    if (leakC <= 12) {
                        System.out.printf(Locale.ROOT,
                                "  [汇聚泄漏] (%7.0f,%7.0f)  dist=%5.1f  distConv=%6.1f  strC=%.3f%n",
                                x, z, s.dist(), s.distConv(), s.strengthConv());
                    }
                }
                if (s.dist() > 300 && s.distDiv() < 350) {
                    leakD++;
                    if (leakD <= 12) {
                        System.out.printf(Locale.ROOT,
                                "  [离散泄漏] (%7.0f,%7.0f)  dist=%5.1f  distDiv=%6.1f  strD=%.3f%n",
                                x, z, s.dist(), s.distDiv(), s.strengthDiv());
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "%n扫描 %d 点：汇聚泄漏 %d（%.2f%%）  离散泄漏 %d（%.2f%%）%n",
                checked, leakC, 100.0 * leakC / checked, leakD, 100.0 * leakD / checked);
        System.out.println("（真实边界带的邻域 dist<300，不在此签名内；泄漏率应 ≈0）");
    }

    private static void diag(TectonicField tect, double x, double z) {
        TectonicField.Sample s = tect.sample(x, z);
        System.out.printf(Locale.ROOT,
                "(%8.0f,%8.0f)  %6.1f  %7.1f   %9.1f  %5.3f   %8.1f  %5.3f   %+6.3f  %s%n",
                x, z, s.dist(), s.distRaw(),
                s.distConv() > 9e5 ? Double.POSITIVE_INFINITY : s.distConv(), s.strengthConv(),
                s.distDiv() > 9e5 ? Double.POSITIVE_INFINITY : s.distDiv(), s.strengthDiv(),
                s.conv(), bt(s.btype()));
    }

    private static String bt(int b) {
        return switch (b) {
            case TectonicField.CONVERGENT -> "CONVERGENT";
            case TectonicField.DIVERGENT -> "DIVERGENT";
            case TectonicField.TRANSFORM -> "TRANSFORM";
            default -> "INTERIOR";
        };
    }

    private TypedFieldDiagProbe() { }
}
