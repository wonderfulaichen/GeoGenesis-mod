package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/**
 * <b>陆侧卷边趋势渲染探针（2026-11-19）</b>——只渲染 {@link TectonicTrend} 的
 * 输出，用于单层验收"陆-陆汇聚卷边造山"。
 *
 * <p>背景（USGS《This Dynamic Earth》）：两块大陆相撞时都不俯冲
 * （"like two colliding icebergs"），地壳 "buckle and be pushed upward"、
 * "crumple up along the collision zone" ⇒ 沿边界<b>卷边/褶皱</b>成山脉带。</p>
 *
 * <p>本探针只画这一层的量，不涉及洋底、海岸线、侵蚀——严格单层。</p>
 *
 * <p>用法：{@code gradlew runCrustTrendProbe [-PprobeArgs="size step ox oz"]}<br>
 * 输出 {@code build/trend/trend.png}（红=抬升/蓝=下陷，灰=零）。</p>
 */
public final class CrustTrendProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 1401;
        int step = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int ox = args.length > 2 ? Integer.parseInt(args[2]) : -5604;
        int oz = args.length > 3 ? Integer.parseInt(args[3]) : -5604;
        // 路径固定为仓库内 build/trend，并经 ProbePaths 做 canonical + 根目录校验
        // （无外部输入参与构路径；同时消除静态扫描的 path-traversal 污点流）。
        File out = ProbePaths.outputDir("build/trend");
        //noinspection ResultOfMethodCallIgnored
        out.mkdirs();

        TectonicField tect = new TectonicField(SEED);
        TectonicTrend trend = new TectonicTrend(tect);

        System.out.printf(Locale.ROOT,
                "=== CrustTrendProbe %dx%d step=%dwu origin=(%d,%d) ===%n", size, size, step, ox, oz);

        double[][] f = new double[size][size];
        double mn = 1e9, mx = -1e9, sumPos = 0, sumNeg = 0;
        long t0 = System.currentTimeMillis();
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                // crust01 = 1（纯陆侧）；本层只看"陆地上构造趋势给多少抬升"
                double v = trend.trend(x, z, 1.0);
                f[py][px] = v;
                mn = Math.min(mn, v); mx = Math.max(mx, v);
                if (v > 0) sumPos += v; else sumNeg += v;
            }
            if (py % 200 == 0) {
                System.out.printf(Locale.ROOT, "  行 %d/%d（%.0fs）%n", py, size,
                        (System.currentTimeMillis() - t0) / 1000.0);
                System.out.flush();
            }
        }
        double n = (double) size * size;
        System.out.printf(Locale.ROOT,
                "%n  趋势值域 [%.4f, %.4f] e   均值 %+.4f   正部均值 %+.4f / 负部均值 %+.4f%n",
                mn, mx, (sumPos + sumNeg) / n, sumPos / n, sumNeg / n);
        System.out.printf(Locale.ROOT,
                "  （maxY=320 时 1e ≈ 236 格 ⇒ 峰值 %.1f 格）%n", mx * 236.0);

        render(f, "trend.png", size);
        // ★ 叠加层（2026-11-19 用户要求「把板块边缘描出来，并弄板块运动方向箭头，
        //   我要观察哪错了」）：在趋势图上叠板块边界（黑线）+ 每块板中心的速度箭头
        renderWithPlates(f, "trend-with-plates.png", size, step, ox, oz);
        // ★★ 2026-11-19（用户裁定「这出2个图不就好了，一个翻转，一个修好的」）：
        //   同一窗口输出两种 conv 算法的原始符号图，供直接对比。
        renderConvAB(size, step, ox, oz);
        System.out.printf(Locale.ROOT, "%n输出 → %s%n", out.getAbsolutePath());
    }

    /**
     * A/B 两种 conv 算法的原始符号图。
     *
     * <p><b>A（当前生产实现）</b>：{@code s = (v_c1 − v_c2)·n̂_12 / (mag1+mag2)}，
     * {@code n̂_12} = c1→c2（最近→次近）。已知现象：穿过边界时符号翻转
     * （ConvCheckProbe 实测 +0.41 → −0.55）。</p>
     *
     * <p><b>B（修正）</b>：法向统一取「self → other」（与查询点在哪一侧无关），
     * 速度差取 {@code (v_other − v_self)}，语义 = "对面朝我压过来为正" ⇒
     * 同一物理量在边界两侧符号一致。</p>
     */
    private static void renderConvAB(int size, int step, int ox, int oz) throws Exception {
        double[][] a = new double[size][size];
        double[][] b = new double[size][size];
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                double[] na = nearest(x, z);                 // {cx, cz, dist}
                PlateCell self = plateAt((int) na[0], (int) na[1]);

                // ★★ 2026-11-19 修正（用户指出「红蓝呈锥形扇面从板块中心辐射」）：
                //   旧版沿「种子→查询点」方向跳过去找对面板块——那是<b>径向</b>，
                //   不是边界法向 ⇒ 对面板块随辐射角变化 ⇒ 图上是锥形扇面（假象）。
                //   现改用<b>dist 梯度方向</b>（真正的边界法向）跨过去。
                final double h = 40.0;
                double gx = nearest(x + h, z)[2] - nearest(x - h, z)[2];
                double gz = nearest(x, z + h)[2] - nearest(x, z - h)[2];
                double gl = Math.hypot(gx, gz);
                if (gl < 1e-9) continue;                     // 平台处（dist 无梯度）
                double ux = gx / gl, uz = gz / gl;           // 边界法向（梯度方向）
                double jump = 2.0 * na[2] + 60.0;            // 跨过边界
                double[] nb = nearest(x + ux * jump, z + uz * jump);
                PlateCell other = plateAt((int) nb[0], (int) nb[1]);
                if (other.cx() == self.cx() && other.cz() == self.cz()) continue;  // 没跨过去

                double amp = Math.exp(-(na[2] * na[2]) / (2.0 * 700.0 * 700.0));
                double nxA = other.sx() - self.sx(), nzA = other.sz() - self.sz();
                double lA = Math.hypot(nxA, nzA);
                if (lA < 1e-9) continue;

                // A：当前实现
                double magSum = Math.hypot(self.vx(), self.vz())
                              + Math.hypot(other.vx(), other.vz());
                if (magSum > 1e-9) {
                    double sA = ((self.vx() - other.vx()) * nxA
                            + (self.vz() - other.vz()) * nzA) / (lA * magSum);
                    a[py][px] = clamp1(sA) * amp;
                }
                // B：修正（对面朝我压过来为正）
                if (magSum > 1e-9) {
                    double sB = ((other.vx() - self.vx()) * nxA
                            + (other.vz() - self.vz()) * nzA) / (lA * magSum);
                    b[py][px] = clamp1(-sB) * amp;
                }
            }
            if (py % 200 == 0) System.out.printf(Locale.ROOT, "  AB 行 %d/%d%n", py, size);
        }
        renderSigned(a, "convA-current.png", size, "A 当前实现");
        renderSigned(b, "convB-fixed.png", size, "B 修正实现");
    }

    private static double clamp1(double v) {
        return Math.max(-1.0, Math.min(1.0, v));
    }

    /** 原始符号图：红=汇聚(+) 蓝=离散(−) 灰=0，中点固定 0。 */
    private static void renderSigned(double[][] f, String fileName, int size, String label) throws Exception {
        File file = ProbePaths.outputFile("build/trend", fileName);
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double v = clamp1(f[py][px]);
                int r = 115, gg = 115, bb = 115;
                int m = (int) Math.min(235, 235 * Math.abs(v));
                if (v > 0) { r = 115 + m; gg = 115 - m / 2; bb = 115 - m / 2; }
                else if (v < 0) { r = 115 - m / 2; gg = 115 - m / 2; bb = 115 + m; }
                img.setRGB(px, py, (clamp(r) << 16) | (clamp(gg) << 8) | clamp(bb));
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName() + "  [" + label + "]");
    }

    // ==================== 与生产同参的板块复算（仅为叠加标注）====================
    /** 与 TectonicField 同步的参数（改生产时必须同步这里，否则标注会错位）。 */
    private static final double SPACING = 2400.0;
    private static final double JITTER = 0.7;
    private static final double WARP_A = 500.0, WARP_F = 1.0 / 1000.0;
    private static final long SALT_SEED = 0x9E3779B97F4A7C15L;
    private static final long SALT_VEL = 0xBF58476D1CE4E5B9L;

    private record PlateCell(int cx, int cz, double sx, double sz, double vx, double vz) { }

    private static PlateCell plateAt(int cx, int cz) {
        long hs = hash(cx, cz, SALT_SEED);
        double sx = (cx + 0.5 + (unit(hs) - 0.5) * JITTER) * SPACING;
        double sz = (cz + 0.5 + (unit(hs >>> 24) - 0.5) * JITTER) * SPACING;
        long hv = hash(cx, cz, SALT_VEL);
        double ang = unit(hv) * Math.PI * 2.0;
        double mag = 0.3 + unit(hv >>> 24) * 0.7;
        return new PlateCell(cx, cz, sx, sz, Math.cos(ang) * mag, Math.sin(ang) * mag);
    }

    /** 返回 {最近板格号 cx, cz, 到边界距离 dist}。 */
    private static double[] nearest(double x, double z) {
        double wx = x + WARP_A * vnoise(x * WARP_F, z * WARP_F, 0x2C6EF1A384BD9075L);
        double wz = z + WARP_A * vnoise(x * WARP_F + 17.3, z * WARP_F + 31.7,
                0x2C6EF1A384BD9076L);
        int bx = (int) Math.floor(wx / SPACING), bz = (int) Math.floor(wz / SPACING);
        double d1 = 1e18, d2 = 1e18;
        int c1x = 0, c1z = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                PlateCell p = plateAt(bx + dx, bz + dz);
                double d = Math.hypot(wx - p.sx(), wz - p.sz());
                if (d < d1) { d2 = d1; d1 = d; c1x = p.cx(); c1z = p.cz(); }
                else if (d < d2) { d2 = d; }
            }
        }
        return new double[]{c1x, c1z, Math.max(0, (d2 - d1) * 0.5)};
    }

    private static long hash(int x, int z, long salt) {
        long h = (long) x * 374761393L + (long) z * 668265263L + salt + SEED * 0x9E3779B9L;
        h = (h ^ (h >>> 16)) * 1274126177L;
        return h ^ (h >>> 16);
    }

    private static double unit(long h) {
        return (h & 0xFFFFFFL) / (double) 0x1000000L;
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

    /**
     * 趋势图 + 板块边界 + 速度箭头。
     *
     * <p>边界：{@code dist < 12wu} 画深色线（用与生产同参的复算）。
     * 箭头：每块板种子处画其速度方向（长度 ∝ 速度模）。</p>
     */
    private static void renderWithPlates(double[][] f, String fileName, int size, int step,
                                         int ox, int oz) throws Exception {
        File file = ProbePaths.outputFile("build/trend", fileName);
        double lim = 1e-9;
        for (double[] r : f) for (double v : r) lim = Math.max(lim, Math.abs(v));
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        // 第一遍：趋势底色
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double v = f[py][px] / lim;
                int r, gg, b;
                if (v > 0) {
                    int m = (int) Math.min(200, 200 * v);
                    r = 110 + m / 2; gg = 110 - m / 3; b = 110 - m / 2;
                } else {
                    int m = (int) Math.min(200, 200 * -v);
                    r = 110 - m / 2; gg = 110 - m / 3; b = 110 + m / 2;
                }
                img.setRGB(px, py, (clamp(r) << 16) | (clamp(gg) << 8) | clamp(b));
            }
        }
        // 第二遍：板块边界（黑线）
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                double[] n = nearest(x, z);
                if (n[2] < 12.0) img.setRGB(px, py, 0x000000);
            }
        }
        // 第三遍：速度箭头（每块板一条，种子附近）
        for (int cz = -12; cz <= 12; cz++) {
            for (int cx = -12; cx <= 12; cx++) {
                PlateCell p = plateAt(cx, cz);
                int px = (int) Math.round((p.sx() - ox) / step);
                int py = (int) Math.round((p.sz() - oz) / step);
                if (px < 3 || py < 3 || px >= size - 3 || py >= size - 3) continue;
                double vl = Math.hypot(p.vx(), p.vz());
                double ux = p.vx() / vl, uz = p.vz() / vl;
                int len = (int) Math.round(28 * vl);      // 箭头长度 ∝ 速度
                for (int t = 0; t <= len; t++) {
                    int qx = (int) Math.round(px + ux * t);
                    int qy = (int) Math.round(py + uz * t);
                    if (qx > 0 && qy > 0 && qx < size - 1 && qy < size - 1) {
                        img.setRGB(qx, qy, 0x00FF00);     // 亮绿箭头
                    }
                }
                // 箭尖（简单三角）
                int hx = (int) Math.round(px + ux * len), hy = (int) Math.round(py + uz * len);
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int qx = hx + dx, qy = hy + dy;
                        if (qx > 0 && qy > 0 && qx < size - 1 && qy < size - 1) {
                            img.setRGB(qx, qy, 0x00FF00);
                        }
                    }
                }
                // 种子点（白）
                img.setRGB(px, py, 0xFFFFFF);
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** 红=正（卷边抬升）蓝=负（张裂下陷），灰=零。中点固定 0，便于判断符号。 */
    private static void render(double[][] f, String fileName, int size) throws Exception {
        File file = ProbePaths.outputFile("build/trend", fileName);
        double lim = 1e-9;
        for (double[] r : f) for (double v : r) lim = Math.max(lim, Math.abs(v));
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double v = f[py][px] / lim;            // [−1,1]
                int g = (int) Math.round(110 + 60 * Math.max(-1, Math.min(1, v)) * 0);
                int r, gg, b;
                if (v > 0) {
                    int m = (int) Math.min(255, 255 * v);
                    r = 110 + m / 2; gg = 110 - m / 3; b = 110 - m / 2;
                } else {
                    int m = (int) Math.min(255, 255 * -v);
                    r = 110 - m / 2; gg = 110 - m / 3; b = 110 + m / 2;
                }
                img.setRGB(px, py,
                        (Math.min(255, Math.max(0, r)) << 16)
                        | (Math.min(255, Math.max(0, gg)) << 8)
                        | Math.min(255, Math.max(0, b)));
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    private CrustTrendProbe() { }
}
