package com.geogenesis.worldgen.terrain.morph;

import java.util.Locale;

/**
 * 复合配方 alpha 折痕探针（2026-12-06）：沿线段打印复合条目的 selector 与 alpha，
 * 验证「横贯大陆的长折线」是否落在 {@code alpha} 的 clamp 边界（selector = 0.375/0.625）。
 *
 * <p>用法：{@code gradlew runMorphAlphaKinkProbe -PprobeArgs="entry,x0,z0,x1,z1,steps"}（wu）。</p>
 */
public final class MorphAlphaKinkProbe {
    private MorphAlphaKinkProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        String[] a = args.length >= 6 ? args : args[0].split(",");
        int entryIndex = Integer.parseInt(a[0]);
        double x0 = Double.parseDouble(a[1]);
        double z0 = Double.parseDouble(a[2]);
        double x1 = Double.parseDouble(a[3]);
        double z1 = Double.parseDouble(a[4]);
        int steps = Integer.parseInt(a[5]);

        MorphCatalog catalog = new MorphCatalog(MorphCatalog.CANONICAL_SEED);
        MorphCatalog.Entry entry = catalog.entry(entryIndex);
        System.out.printf(Locale.ROOT, "entry=%d id=%s composite=%s%n",
                entryIndex, entry.id(), entry.isComposite());
        MorphNoise.Node selector = entry.isComposite() ? entry.selector() : null;
        if (selector != null) {
            System.out.println("t,x,z,selector,alpha,raw,amp,bias,dAlpha");
        } else {
            System.out.println("t,x,z,raw,amp,bias,dRaw");
        }
        double prevA = Double.NaN;
        double prevRaw = Double.NaN;
        int n = Math.max(2, steps);
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1);
            double x = x0 + (x1 - x0) * t;
            double z = z0 + (z1 - z0) * t;
            double raw = entry.raw(x, z);
            double dRaw = Double.isNaN(prevRaw) ? 0.0 : raw - prevRaw;
            if (selector != null) {
                double s = MorphNoiseEval.eval(selector, x, z);
                double alpha = entry.alpha(x, z);
                double dA = Double.isNaN(prevA) ? 0.0 : alpha - prevA;
                System.out.printf(Locale.ROOT, "%.3f,%.1f,%.1f,%.4f,%.4f,%.6f,%.6f,%.6f,%+.5f%n",
                        t, x, z, s, alpha, raw, entry.amplitude(x, z), entry.bias(x, z), dA);
                prevA = alpha;
            } else {
                System.out.printf(Locale.ROOT, "%.3f,%.1f,%.1f,%.6f,%.6f,%.6f,%+.6f%n",
                        t, x, z, raw, entry.amplitude(x, z), entry.bias(x, z), dRaw);
            }
            prevRaw = raw;
        }
    }
}