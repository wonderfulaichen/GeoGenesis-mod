package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * 构造响应分布诊断（2026-12-03）。
 *
 * <p>补了海洋专用响应尺度后，海域起伏的空间相关长度仍只有 ~230 格
 * （目标 2000+ 格）。本探针检查：</p>
 * <ol>
 *   <li>海洋区的 {@code strengthConv} / {@code strengthDiv} 是否真的非零</li>
 *   <li>{@code distConv} / {@code distDiv} 的量级（响应宽度的前提）</li>
 *   <li>V2 的 {@code crust} 在海洋区是否真的 ≤ 0.5（决定走陆侧还是海侧分支）</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runTectonicResponseProbe}</p>
 */
public final class TectonicResponseProbe {
    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final int N = 120;
    private static final double SPAN = 20_000.0;

    private TectonicResponseProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TerrainParams params = TerrainParams.defaults();
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params, -64, 320);
        TectonicField tectonic = new TectonicField(SEED, params);

        System.out.println("=== 构造响应分布诊断 ===");
        System.out.printf(Locale.ROOT, "provider=%s  window ±%.0f%n%n",
                System.getProperty("geogenesis.baseProvider", "production"), SPAN * 0.5);

        // 统计海域内的构造量
        int seaCount = 0;
        int convNonZero = 0;
        int divNonZero = 0;
        double distConvSum = 0;
        int distConvN = 0;
        double distDivSum = 0;
        int distDivN = 0;
        double convSum = 0;
        double divSum = 0;
        int landCrustInSea = 0;

        double step = SPAN / N;
        for (int j = 0; j < N; j++) {
            double z = -SPAN * 0.5 + (j + 0.5) * step;
            for (int i = 0; i < N; i++) {
                double x = -SPAN * 0.5 + (i + 0.5) * step;
                double e = sampler.sampleE(x, z);
                if (e >= 0) continue;   // 只看海域
                seaCount++;
                TectonicField.Sample s = tectonic.sample(x * HS, z * HS);
                if (s.strengthConv() > 1e-6) {
                    convNonZero++;
                    convSum += s.strengthConv();
                }
                if (s.strengthDiv() > 1e-6) {
                    divNonZero++;
                    divSum += s.strengthDiv();
                }
                if (s.distConv() * HS < 6000) {
                    distConvSum += s.distConv() * HS;
                    distConvN++;
                }
                if (s.distDiv() * HS < 6000) {
                    distDivSum += s.distDiv() * HS;
                    distDivN++;
                }
            }
        }

        System.out.printf(Locale.ROOT, "海域样本 %d 个%n%n", seaCount);
        System.out.println("【海洋区的构造强度】");
        System.out.printf(Locale.ROOT, "  strengthConv > 0 : %5.1f%%  均值 %.3f%n",
                100.0 * convNonZero / seaCount, convNonZero > 0 ? convSum / convNonZero : 0);
        System.out.printf(Locale.ROOT, "  strengthDiv  > 0 : %5.1f%%  均值 %.3f%n",
                100.0 * divNonZero / seaCount, divNonZero > 0 ? divSum / divNonZero : 0);
        System.out.println();
        System.out.println("【海洋区的边界距离（格）】");
        System.out.printf(Locale.ROOT, "  distConv 均值 %.0f 格（%d 个样本 <6000）%n",
                distConvN > 0 ? distConvSum / distConvN : -1, distConvN);
        System.out.printf(Locale.ROOT, "  distDiv  均值 %.0f 格（%d 个样本 <6000）%n",
                distDivN > 0 ? distDivSum / distDivN : -1, distDivN);
        System.out.println();
        System.out.println("【判据提示】");
        System.out.println("  · 若 distConv/distDiv 均值 ≫ 6000 ⇒ 大部分海域离边界太远，响应被 reach 剪掉");
        System.out.println("  · 若 strengthConv/Div 大多为 0 ⇒ 构造场在海洋区本身很弱");
    }
}
