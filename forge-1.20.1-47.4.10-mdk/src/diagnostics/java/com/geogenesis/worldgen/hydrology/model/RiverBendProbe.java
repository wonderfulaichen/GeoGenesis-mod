package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.hydrology.model.ModelHydrologyProvider.SegmentIndex;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * W2：弯道断面不对称的几何夹具（诊断）。
 *
 * <p>用一条<b>合成弯道</b>（正弦中心线，λ=64、振幅 6）构造生产同款的
 * {@link SegmentIndex}（同一份 {@code registerTile} / {@code nearest} / 曲率公式），
 * 直接打印断面上各格的深度目标：</p>
 * <ul>
 *   <li>不带 {@code -Dgeogenesis.riverBend=true}：左右对称（现行行为）；</li>
 *   <li>带上：内弯（曲率中心一侧）变浅、外弯加深 —— 即边滩/深槽。</li>
 * </ul>
 *
 * <p>同时输出平面深度图（深蓝=深槽、浅蓝=浅滩、白=无河），看深槽是否贴外弯走。</p>
 *
 * <p>用法：{@code gradlew runRiverBendProbe [-Dgeogenesis.riverBend=true] -PprobeArgs="tag"}。</p>
 */
public final class RiverBendProbe {
    /** 合成弯道：x = i，z = AMP·sin(2π i / WAVE)。 */
    private static final int LENGTH = 256;
    private static final double WAVE = 64.0, AMP = 6.0;
    /** 河半宽（块）：取 3 使断面目标中心深度 ≈ 2.8、岸缘 1.0。 */
    private static final double HALF = 3.0;

    public static void main(String[] args) throws Exception {
        String tag = args.length >= 1 ? args[0] : (ModelHydrologyProvider.RIVER_BEND ? "bend" : "flat");
        System.setProperty("java.awt.headless", "true");
        int n = LENGTH;
        double[] x = new double[n], z = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = i;
            z[i] = AMP * Math.sin(2 * Math.PI * i / WAVE);
        }
        double[] k = SegmentIndex.curvatures(x, z);
        int segCount = n - 1;
        double[] seg = new double[segCount * 8];
        double centerDepth = RiverCrossSection.centerDepth(HALF * 2);
        for (int i = 1; i < n; i++) {
            int o = (i - 1) * 8;
            seg[o] = x[i - 1]; seg[o + 1] = z[i - 1];
            seg[o + 2] = x[i]; seg[o + 3] = z[i];
            seg[o + 4] = HALF; seg[o + 5] = HALF;
            seg[o + 6] = centerDepth; seg[o + 7] = centerDepth;
        }
        SegmentIndex index = SegmentIndex.ofSegments(seg, segBend(k, segCount));

        StringBuilder text = new StringBuilder(String.format(Locale.ROOT,
                "arm=%s bend=%b wave=%.0f amp=%.0f half=%.2f centerDepth=%.3f maxKappa=%.4f%n",
                tag, ModelHydrologyProvider.RIVER_BEND, WAVE, AMP, HALF, centerDepth, maxAbs(k)));
        int apex = (int) Math.round(WAVE / 4.0);              // 第一个弯顶（sin=1，κ 最负）
        text.append(profile(index, x, z, apex));
        text.append(symmetry(index, x, z, k));
        File out = ProbePaths.outputDir("build/river-bend");
        ShRender.save(plan(index, n), new File(out, "plan-" + tag + ".png"));
        Files.writeString(out.toPath().resolve("summary-" + tag + ".txt"), text);
        System.out.print(text);
        System.out.println("RIVER BEND PASS");
    }

    /** 逐节点曲率 → 逐段两端（2 个/段，与生产 SegmentIndex.bend 同布局）。 */
    private static double[] segBend(double[] nodeKappa, int segCount) {
        double[] out = new double[segCount * 2];
        for (int si = 0; si < segCount; si++) {
            out[2 * si] = nodeKappa[si];
            out[2 * si + 1] = nodeKappa[si + 1];
        }
        return out;
    }

    /** 弯顶处垂直于切线的深度剖面（内弯侧 z 更小，外弯侧更大）。 */
    private static String profile(SegmentIndex index, double[] x, double[] z, int i) {
        double tx = x[i + 1] - x[i - 1], tz = z[i + 1] - z[i - 1];
        double len = Math.hypot(tx, tz);
        double nx = -tz / len, nz = tx / len;      // 左法线
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT,
                "cross-section at (%d,%.2f): offset -> depth (block)%n  ", (int) x[i], z[i]));
        for (int d = -4; d <= 4; d++) {
            int bx = (int) Math.round(x[i] + nx * d), bz = (int) Math.round(z[i] + nz * d);
            SegmentIndex.Hit hit = index.nearest(bx, bz);
            b.append(String.format(Locale.ROOT, "%+d:%.2f ", d, hit == null ? 0.0 : hit.depth()));
        }
        return b.append('\n').toString();
    }

    /** 沿整条弯道：内弯侧 vs 外弯侧的均值深度（带符号偏移）。 */
    private static String symmetry(SegmentIndex index, double[] x, double[] z, double[] k) {
        double inner = 0, outer = 0;
        int ni = 0, no = 0;
        for (int i = 2; i < x.length - 2; i++) {
            double kappa = k[i];
            if (Math.abs(kappa) < 1e-6) continue;
            double tx = x[i + 1] - x[i - 1], tz = z[i + 1] - z[i - 1];
            double len = Math.hypot(tx, tz);
            double nx = -tz / len, nz = tx / len;
            // 曲率中心方向：κ>0 时在左法线方向 ⇒ 左法线一侧 = 内弯。
            double s = kappa > 0 ? 1 : -1;
            for (double d = 1.0; d <= 2.5; d += 0.5) {
                int bx = (int) Math.round(x[i] + nx * d * s), bz = (int) Math.round(z[i] + nz * d * s);
                SegmentIndex.Hit h = index.nearest(bx, bz);
                if (h != null) { inner += h.depth(); ni++; }
                bx = (int) Math.round(x[i] - nx * d * s);
                bz = (int) Math.round(z[i] - nz * d * s);
                h = index.nearest(bx, bz);
                if (h != null) { outer += h.depth(); no++; }
            }
        }
        return String.format(Locale.ROOT,
                "mean depth inner=%d cells %.3f  outer=%d cells %.3f  outer-inner=%+.3f block%n",
                ni, inner / Math.max(1, ni), no, outer / Math.max(1, no),
                outer / Math.max(1, no) - inner / Math.max(1, ni));
    }

    /** 平面深度图：深蓝=深、浅蓝=浅、白=无河；黑线=中心线。 */
    private static BufferedImage plan(SegmentIndex index, int n) {
        int pad = 12, h = (int) (2 * AMP) + 2 * pad;
        int scale = 3;
        double[] y = new double[n * h];
        float[] gate = new float[n * h];
        double[] depth = new double[n * h];
        for (int bx = 0; bx < n; bx++) {
            for (int bz = 0; bz < h; bz++) {
                int wz = bz - pad;
                SegmentIndex.Hit hit = index.nearest(bx, wz);
                int k = bx * h + bz;
                depth[k] = hit == null ? 0 : hit.depth();
                gate[k] = depth[k] > 0 ? 1f : 0f;
            }
        }
        BufferedImage img = new BufferedImage(n * scale, h * scale, BufferedImage.TYPE_INT_RGB);
        Graphics2D gr = img.createGraphics();
        gr.setColor(new java.awt.Color(245, 245, 240));
        gr.fillRect(0, 0, img.getWidth(), img.getHeight());
        for (int bx = 0; bx < n; bx++) {
            for (int bz = 0; bz < h; bz++) {
                double d = depth[bx * h + bz];
                if (d <= 0) continue;
                int shade = (int) Math.max(40, Math.min(235, 235 - 60 * d));
                gr.setColor(new java.awt.Color(shade / 2, shade / 2 + 20, 235));
                gr.fillRect(bx * scale, bz * scale, scale, scale);
            }
        }
        gr.setColor(new java.awt.Color(20, 20, 20));
        for (int i = 1; i < n; i++) {
            int z0 = (int) Math.round(AMP * Math.sin(2 * Math.PI * (i - 1) / WAVE)) + pad;
            int z1 = (int) Math.round(AMP * Math.sin(2 * Math.PI * i / WAVE)) + pad;
            gr.drawLine((i - 1) * scale + scale / 2, z0 * scale + scale / 2,
                    i * scale + scale / 2, z1 * scale + scale / 2);
        }
        gr.setFont(new Font("SansSerif", Font.BOLD, 13));
        gr.setColor(new java.awt.Color(30, 30, 30));
        gr.drawString("depth (dark=deep, light=shallow); line=centerline", 6, 16);
        gr.dispose();
        return img;
    }

    private static double maxAbs(double[] v) {
        double m = 0;
        for (double x : v) m = Math.max(m, Math.abs(x));
        return m;
    }
}
