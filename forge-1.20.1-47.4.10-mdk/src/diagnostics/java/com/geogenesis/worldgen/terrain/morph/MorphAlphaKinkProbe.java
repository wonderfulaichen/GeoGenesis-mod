package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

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
        // 第 7 参：smooth/v2 = 用 V2 的 C¹ alpha 窗口；linear = 生产线性窗口（默认）。
        boolean smooth = a.length > 6 && ("smooth".equals(a[6]) || "v2".equals(a[6]));

        MorphCatalog catalog = new MorphCatalog(MorphCatalog.CANONICAL_SEED, smooth);
        if (entryIndex < 0) {
            if (entryIndex == -2) {
                scanKernel(catalog, x0, z0, x1, z1, steps);
                return;
            }
            scanAll(catalog, x0, z0, x1, z1, steps);
            return;
        }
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

    /** entry=-1：一条线段上扫全部条目的 raw 二阶差分，定位「折痕属于哪个配方」。 */
    private static void scanAll(MorphCatalog catalog, double x0, double z0, double x1, double z1,
                                int steps) {
        int n = Math.max(3, steps);
        double step = Math.hypot(x1 - x0, z1 - z0) / (n - 1);
        System.out.printf(Locale.ROOT, "all-entry raw 折痕扫描  step=%.3f wu  n=%d%n", step, n);
        System.out.println("entry,id,maxCurv,atX,atZ");
        for (int k = 0; k < catalog.size(); k++) {
            MorphCatalog.Entry entry = catalog.entry(k);
            double prev2 = Double.NaN;
            double prev = Double.NaN;
            double max = 0.0;
            double atX = 0.0, atZ = 0.0;
            for (int i = 0; i < n; i++) {
                double t = i / (double) (n - 1);
                double x = x0 + (x1 - x0) * t;
                double z = z0 + (z1 - z0) * t;
                double r = entry.raw(x, z);
                if (!Double.isNaN(prev2)) {
                    double curv = Math.abs(r - 2 * prev + prev2);
                    if (curv > max) {
                        max = curv;
                        atX = x;
                        atZ = z;
                    }
                }
                prev2 = prev;
                prev = r;
            }
            System.out.printf(Locale.ROOT, "%d,%s,%.6f,%.2f,%.2f%n",
                    k, entry.id(), max, atX, atZ);
        }
    }

    /**
     * entry=-2：沿线段比较生产 kernel 与「关山顶侵蚀纹理」kernel 的区域高度，
     * 定位折痕是否来自 {@code mountainTexture}（Erosion 的 Voronoi 最近点硬 min）。
     */
    private static void scanKernel(MorphCatalog catalog, double x0, double z0, double x1,
                                   double z1, int steps) {
        MorphRecipe[] recipes = MorphLandRecipe.all(catalog);
        MorphKernel withTexture = new MorphKernel(recipes, catalog.seed(), true, false, true);
        MorphTerrainSampler sampler = new MorphTerrainSampler(MorphCatalog.CANONICAL_SEED,
                TerrainParams.defaults(), HeightProfile.fromId(HeightProfile.V2_ID));
        // 单条目 kernel：把 18 维权重压成 one-hot，逐条目看谁的二阶差分大。
        MorphKernel[] single = new MorphKernel[recipes.length];
        for (int k = 0; k < recipes.length; k++) {
            single[k] = new MorphKernel(new MorphRecipe[]{recipes[k]}, catalog.seed(), true, false, true);
        }
        int n = Math.max(3, steps);
        // ① 逐条目 one-hot kernel 的曲率：定位折痕属于哪条配方。
        System.out.println("entry,id,maxD2,atX,atZ");
        for (int k = 0; k < recipes.length; k++) {
            double q0 = Double.NaN, q1 = Double.NaN, max = 0.0, mx = 0.0, mz = 0.0;
            for (int i = 0; i < n; i++) {
                double t = i / (double) (n - 1);
                double x = x0 + (x1 - x0) * t;
                double z = z0 + (z1 - z0) * t;
                double v = single[k].sampleLand(x, z, new double[]{1.0});
                if (!Double.isNaN(q0)) {
                    double d2 = Math.abs(v - 2 * q1 + q0);
                    if (d2 > max) {
                        max = d2;
                        mx = x;
                        mz = z;
                    }
                }
                q0 = q1;
                q1 = v;
            }
            System.out.printf(Locale.ROOT, "%d,%s,%.6f,%.1f,%.1f%n",
                    k, catalog.entry(k).id(), max, mx, mz);
        }
        // ② 生产混合高度：逐段二阶差分（定位折痕来自哪一段）。
        System.out.println("t,x,z,prod,d2_prod,d2_raw,d2_terr,d2_ero,d2_val,d2wMax,wIdx");
        double p0 = Double.NaN, p1 = Double.NaN;
        double r0 = Double.NaN, r1 = Double.NaN;
        double t0 = Double.NaN, t1 = Double.NaN;
        double e0 = Double.NaN, e1 = Double.NaN;
        double v0 = Double.NaN, v1 = Double.NaN;
        double[] w0 = null, w1 = null;
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1);
            double x = x0 + (x1 - x0) * t;
            double z = z0 + (z1 - z0) * t;
            double[] w = sampler.landField().entryWeightsAt(x, z);
            double prod = sampler.landField().regionHeight(x, z);
            double[] st = withTexture.stages(x, z, w);
            double rawM = st[0], afterTerr = st[1], afterEro = st[2], val = st[5];
            double d2p = d2(p0, p1, prod);
            double d2r = d2(r0, r1, rawM);
            double d2t = d2(t0, t1, afterTerr);
            double d2e = d2(e0, e1, afterEro);
            double d2v = d2(v0, v1, val);
            double d2w = 0.0;
            int wIdx = -1;
            if (w0 != null) {
                for (int k = 0; k < w.length; k++) {
                    double v = Math.abs(w[k] - 2 * w1[k] + w0[k]);
                    if (v > d2w) {
                        d2w = v;
                        wIdx = k;
                    }
                }
            }
            System.out.printf(Locale.ROOT,
                    "%.3f,%.1f,%.1f,%.6f,%+.6f,%+.6f,%+.6f,%+.6f,%+.6f,%.6f,%d%n",
                    t, x, z, prod, d2p, d2r, d2t, d2e, d2v, d2w, wIdx);
            p0 = p1;
            p1 = prod;
            r0 = r1;
            r1 = rawM;
            t0 = t1;
            t1 = afterTerr;
            e0 = e1;
            e1 = afterEro;
            v0 = v1;
            v1 = val;
            w0 = w1;
            w1 = w;
        }
    }

    private static double d2(double a, double b, double c) {
        return Double.isNaN(a) ? 0.0 : c - 2 * b + a;
    }
}