package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.util.Arrays;
import java.util.Locale;

/**
 * <b>类型化强度分布探针（2026-11-20）</b>——为 {@code strengthDiv}/{@code strengthConv}
 * 的<b>门控阈值</b>定标。
 *
 * <h3>为什么需要</h3>
 * <p>{@code OceanFeatures} 的洋中脊资格原先是 {@code smoothstep(0.18, 0.42, -conv)}，
 * 那是按<b>旧 {@code conv} 场</b>的量级标定的。迁到 {@code strengthDiv} 后若直接
 * 照抄这两个数，等于假设两个量同分布——实测并非如此：</p>
 * <ul>
 *   <li>{@code conv} 是单标量加权平均（跨所有边界类型混算）；</li>
 *   <li>{@code strengthDiv} 只聚合<b>离散箱</b>内的边界，且分母是同一分箱权重
 *       ⇒ 在真离散边界上更接近该边界的<b>裸</b> {@code s} 值。</li>
 * </ul>
 * <p>门槛取错会表现为两种症状：偏高 ⇒ 脊只在最强边界露头（位置对但几乎看不见）；
 * 偏低 ⇒ 弱离散边界也长脊（汇聚/走滑附近误判）。</p>
 *
 * <h3>输出</h3>
 * <p>在正典种子的大范围网格上，只统计<b>离散边界带内</b>（{@code distDiv < 50wu}）
 * 的 {@code strengthDiv} 分布：P50/P75/P90/P95/P99，并给出"取某门槛时
 * 有多少比例的离散边界带被算作洋中脊资格"。</p>
 *
 * <p>用法：{@code gradlew runStrengthDistributionProbe [-PprobeArgs="span step"]}
 * （默认 ±7000wu / 步长 40wu）。只报告，不判 PASS/FAIL。</p>
 */
public final class StrengthDistributionProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        double span = args.length > 0 ? Double.parseDouble(args[0]) : 7000.0;
        double step = args.length > 1 ? Double.parseDouble(args[1]) : 40.0;

        TectonicField tect = new TectonicField(SEED);

        int n = (int) Math.round(2 * span / step) + 1;
        double[] divBand = new double[n * n];
        double[] convBand = new double[n * n];
        int nDiv = 0, nConv = 0;
        int nRidgeEligible = 0;
        long total = 0;

        for (int j = 0; j < n; j++) {
            double z = -span + j * step;
            for (int i = 0; i < n; i++) {
                double x = -span + i * step;
                TectonicField.Sample s = tect.sample(x, z);
                total++;
                // 只看"在离散边界带内"的点（50wu ≈ 脊带 1/4 宽，够代表带内强度）
                if (s.distDiv() < 50.0) {
                    divBand[nDiv++] = s.strengthDiv();
                }
                if (s.distConv() < 50.0) {
                    convBand[nConv++] = s.strengthConv();
                }
                // 旧门槛口径下的资格格数（供对照）
                if (s.strengthDiv() >= 0.10) {
                    nRidgeEligible++;
                }
            }
        }

        System.out.printf(Locale.ROOT, "=== 类型化强度分布  span=±%.0fwu step=%.0fwu  采样 %d 点 ===%n%n",
                span, step, total);

        report("strengthDiv（distDiv<50wu）", divBand, nDiv, total);
        report("strengthConv（distConv<50wu）", convBand, nConv, total);

        System.out.printf(Locale.ROOT,
                "%n[门槛对照] strengthDiv≥0.10 的格数 %d（占全部采样 %.2f%%）%n",
                nRidgeEligible, 100.0 * nRidgeEligible / total);
        System.out.println();
        System.out.println("解读：");
        System.out.println("  · 若 P50 远低于当前门槛下沿（0.10），说明门槛偏高 ⇒ 大量真离散边界被排除，");
        System.out.println("    洋中脊只剩最强的那一小段（这正是 RideViewProbe 剖面看到的 0.45 资格）。");
        System.out.println("  · 若 P90 已低于上沿（0.35），说明几乎没有任何边界能拿满资格 ⇒ 脊幅度整体被乘小。");
    }

    private static void report(String label, double[] v, int n, long total) {
        if (n == 0) {
            System.out.printf(Locale.ROOT, "%-34s 无样本%n", label);
            return;
        }
        double[] a = Arrays.copyOf(v, n);
        Arrays.sort(a);
        System.out.printf(Locale.ROOT, "%-34s 样本 %7d（占全部 %.2f%%）%n",
                label, n, 100.0 * n / total);
        for (double q : new double[]{0.50, 0.75, 0.90, 0.95, 0.99}) {
            int idx = Math.min(n - 1, (int) Math.floor(q * n));
            System.out.printf(Locale.ROOT, "    P%-3.0f = %.4f%n", q * 100, a[idx]);
        }
        System.out.printf(Locale.ROOT, "    max  = %.4f   mean = %.4f%n",
                a[n - 1], Arrays.stream(a).average().orElse(0));
        // 各门槛下"够资格"的比例
        for (double t : new double[]{0.05, 0.10, 0.20, 0.35}) {
            int c = 0;
            for (double x : a) {
                if (x >= t) c++;
            }
            System.out.printf(Locale.ROOT, "    ≥%.2f 的比例 %.1f%%%n", t, 100.0 * c / n);
        }
        System.out.println();
    }

    private StrengthDistributionProbe() { }
}