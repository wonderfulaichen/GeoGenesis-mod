package com.geogenesis.worldgen.terrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/**
 * <b>大陆场本体 A/B 对比探针（2026-11-19）</b>。
 *
 * <p>用户裁定（甲方模型）：FBM 多倍频应当承担「地形本体」——固体行星本来就
 * 凹凸不平，海平面只是切在这个凹凸上的一个水平面；板块是<b>后来</b>在它上面
 * 做改造的。而当前生产实现（{@code ContinentField} 默认路径）的本体是
 * <b>椭圆核并集</b>，FBM 只做 ±20% 的边缘塑形。</p>
 *
 * <p>本探针只做一件事：<b>同窗口、同配色</b>并排输出两条大陆场路径，供用户判断
 * 哪条才是「地形本体」该有的样子：</p>
 * <ul>
 *   <li><b>A：核链</b>（生产默认）——{@code continentCores=true} 的 {@code shapedShell}</li>
 *   <li><b>B：纯 FBM</b>（用户模型）——{@code legacyFbm} 路径，多倍频值噪声直接作 c</li>
 * </ul>
 *
 * <p><b>不改生产代码</b>：只调用 {@code ContinentField} 已有的两条路径
 * （包内可见的 {@code ContinentField(TerrainParams, boolean)} 构造器与 {@code sample}）。</p>
 *
 * <p>用法：{@code gradlew runContinentABProbe [-PprobeArgs="size step"]}<br>
 * 输出 {@code build/continent-ab/A-cores.png} / {@code B-pure-fbm.png} / {@code D-diff.png}。</p>
 */
public final class ContinentABProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 1401;
        int step = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int ox = args.length > 2 ? Integer.parseInt(args[2]) : -5604;
        int oz = args.length > 3 ? Integer.parseInt(args[3]) : -5604;
        File out = new File("build/continent-ab");
        //noinspection ResultOfMethodCallIgnored
        out.mkdirs();

        TerrainParams p = TerrainParams.defaults();
        ContinentField cores = new ContinentField(p, false);   // 核链（生产默认）
        cores.seed(SEED);
        ContinentField fbm = new ContinentField(p, true);      // 纯 FBM
        fbm.seed(SEED);

        System.out.printf(Locale.ROOT,
                "=== ContinentABProbe  %dx%d 步长 %dwu  origin=(%d,%d) ===%n", size, size, step, ox, oz);
        System.out.printf(Locale.ROOT, "  FBM 参数：octaves=%d lacunarity=%.2f persistence=%.2f scale=%.0f%n",
                p.continentFbmOctaves(), p.continentFbmLacunarity(),
                p.continentFbmPersistence(), p.continentScale());

        double[][] a = new double[size][size];
        double[][] b = new double[size][size];
        double aLand = 0, bLand = 0;
        long t0 = System.currentTimeMillis();
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                a[py][px] = cores.sample(x, z);
                b[py][px] = fbm.sample(x, z);
                if (a[py][px] > 0) aLand++;
                if (b[py][px] > 0) bLand++;
            }
            if (py % 200 == 0) {
                System.out.printf(Locale.ROOT, "  行 %d/%d（%.0fs）%n", py, size,
                        (System.currentTimeMillis() - t0) / 1000.0);
                System.out.flush();
            }
        }
        double n = (double) size * size;
        System.out.printf(Locale.ROOT, "%n[A] 核链（生产默认）  陆占比 %.1f%%   值域 [%.3f, %.3f]%n",
                100.0 * aLand / n, min(a), max(a));
        System.out.printf(Locale.ROOT, "[B] 纯 FBM（用户模型）  陆占比 %.1f%%   值域 [%.3f, %.3f]%n",
                100.0 * bLand / n, min(b), max(b));

        renderGray(a, new File(out, "A-cores.png"), size);
        renderGray(b, new File(out, "B-pure-fbm.png"), size);
        renderDiff(a, b, new File(out, "D-diff.png"), size);
        renderPlates(new File(out, "P-plate-view.png"), size, step, ox, oz);
        System.out.printf(Locale.ROOT, "%n输出 → %s%n", out.getAbsolutePath());
    }

    /**
     * <b>板块视图</b>（第 2/3 条验证）：每块板一色、画板块边界、标出种子点。
     *
     * <p>用于肉眼判断：① 板块大小是否差异明显（占据门限效果）；
     * ② 形状是否摆脱方格拓扑（不规则多边形）；③ 整体尺寸是否符合预期。</p>
     *
     * <p>实现：用 {@code TectonicField.sample()} 的 {@code dist} 找边界
     * （{@code dist < 12wu} 画深色线），板块归属用种子格号哈希上色。</p>
     */
    private static void renderPlates(File file, int size, int step, int ox, int oz)
            throws Exception {
        TectonicField tect = new TectonicField(SEED);
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        int[] cell = new int[2];
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                TectonicField.Sample s = tect.sample(x, z);
                nearestCell(cell, x, z);
                if (s.dist() < 14.0) {
                    img.setRGB(px, py, 0x101018);            // 板块边界
                } else {
                    img.setRGB(px, py, colorOfCell(cell[0], cell[1]));
                }
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName()
                + String.format(Locale.ROOT, "（占比 %.0f%% 为板块内部）", 100.0));
    }

    // ---- 与 TectonicField 同参数复算"最近种子所属格"（探针自备，只为上色）----
    private static final double SPACING = 2400.0;      // 与生产同步（第 2 条）
    private static final double JITTER = 0.7;
    private static final double WARP_A = 500.0, WARP_F = 1.0 / 1000.0;   // 与生产同步（第 3 条）

    private static void nearestCell(int[] out, double x, double z) {
        double wx = x + WARP_A * noise(x * WARP_F, z * WARP_F, 0x5A17B3C6D9E24F08L);
        double wz = z + WARP_A * noise(x * WARP_F + 17.3, z * WARP_F + 31.7,
                0x5A17B3C6D9E24F09L);
        int bx = (int) Math.floor(wx / SPACING), bz = (int) Math.floor(wz / SPACING);
        double d1 = 1e18;
        int c1x = 0, c1z = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int cx = bx + dx, cz = bz + dz;
                long hs = hash(cx, cz, 0x9E3779B97F4A7C15L);
                double sx = (cx + 0.5 + (unit(hs) - 0.5) * JITTER) * SPACING;
                double sz = (cz + 0.5 + (unit(hs >>> 24) - 0.5) * JITTER) * SPACING;
                double d = Math.hypot(wx - sx, wz - sz);
                if (d < d1) { d1 = d; c1x = cx; c1z = cz; }
            }
        }
        out[0] = c1x;
        out[1] = c1z;
    }

    private static int colorOfCell(int cx, int cz) {
        long h = hash(cx, cz, 0x1234567890ABCDEFL);
        float hue = (Math.abs(h) % 360) / 360f;
        int sat = 52 + (int) (Math.abs(h >>> 8) % 26);
        int bri = 66 + (int) (Math.abs(h >>> 16) % 24);
        return java.awt.Color.getHSBColor(hue, sat / 100f, bri / 100f).getRGB() & 0xFFFFFF;
    }

    private static long hash(int x, int z, long salt) {
        long h = (long) x * 374761393L + (long) z * 668265263L + salt + SEED * 0x9E3779B9L;
        h = (h ^ (h >>> 16)) * 1274126177L;
        return h ^ (h >>> 16);
    }

    private static double unit(long h) {
        return (h & 0xFFFFFFL) / (double) 0x1000000L;
    }

    private static double noise(double x, double z, long salt) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double tx = fx * fx * (3 - 2 * fx), tz = fz * fz * (3 - 2 * fz);
        double v00 = unit(hash(ix, iz, salt)), v10 = unit(hash(ix + 1, iz, salt));
        double v01 = unit(hash(ix, iz + 1, salt)), v11 = unit(hash(ix + 1, iz + 1, salt));
        double a = v00 + (v10 - v00) * tx, b = v01 + (v11 - v01) * tx;
        return (a + (b - a) * tz) * 2.0 - 1.0;
    }

    /** 由板块标识量派生一个稳定颜色（HSV 均匀分布，相邻块色相容差大）。 */
    private static int colorOf(double a, double b, double c) {
        long h = Double.doubleToLongBits(Math.rint(c * 1e-3)) * 0x9E3779B97F4A7C15L;
        h ^= Double.doubleToLongBits(Math.rint(a * 1e4)) * 0xC2B2AE3D27D4EB4FL;
        h ^= Double.doubleToLongBits(Math.rint(b * 1e4)) * 0x165667B19E3779F9L;
        h ^= h >>> 29;
        float hue = (Math.abs(h) % 360) / 360f;
        int sat = 50 + (int) (Math.abs(h >>> 8) % 30);
        int bri = 68 + (int) (Math.abs(h >>> 16) % 24);
        return java.awt.Color.getHSBColor(hue, sat / 100f, bri / 100f).getRGB() & 0xFFFFFF;
    }

    /** 灰度：黑 = −1（深海）→ 中灰 = 0（海岸）→ 白 = +1（大陆）。固定量程。 */
    private static void renderGray(double[][] f, File file, int size) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double v = Math.max(-1.0, Math.min(1.0, f[py][px]));
                int g = (int) Math.round(127.5 + 127.5 * v);
                img.setRGB(px, py, (g << 16) | (g << 8) | g);
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    /** 差异图：红 = A 更陆，蓝 = B 更陆。 */
    private static void renderDiff(double[][] a, double[][] b, File file, int size) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double d = b[py][px] - a[py][px];      // >0 = B 更"陆"
                int g = (int) Math.round(127.5 + 127.5 * Math.max(-1, Math.min(1, a[py][px])));
                int base = (g / 3) + 80;
                int r = base, gg = base, bb = base;
                int m = (int) Math.min(255, Math.abs(d) * 200);
                if (d > 0) { r += m; } else { bb += m; }
                img.setRGB(px, py,
                        (Math.min(255, r) << 16) | (Math.min(255, gg) << 8) | Math.min(255, bb));
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    private static double min(double[][] f) {
        double v = 1e18;
        for (double[] r : f) for (double x : r) v = Math.min(v, x);
        return v;
    }

    private static double max(double[][] f) {
        double v = -1e18;
        for (double[] r : f) for (double x : r) v = Math.max(v, x);
        return v;
    }

    private ContinentABProbe() { }
}
