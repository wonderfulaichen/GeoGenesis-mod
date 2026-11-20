package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * <b>板块独立性验证探针（2026-11-19）</b>——回答用户的核心怀疑：
 * <i>「每一个板块是不是真的一个独立板块？一块板块是不是独立的拼图？」</i>
 *
 * <p>做法：把每个像素的<b>板块归属</b>（最近种子的格号）逐像素画出来，
 * 每块一个颜色；同时统计：</p>
 * <ul>
 *   <li><b>连通块个数</b>：把相同格号的像素做 4-连通标记。如果一块板块是
 *       "独立拼图"，它应当<b>恰好 1 个连通块</b>；若某个格号出现 2+ 个
 *       不相连的区域，说明那块板块被<b>切断</b>（拓扑纠缠）。</li>
 *   <li><b>面积分布</b>：板块总面积是否守恒（应 = 图幅面积）。</li>
 * </ul>
 *
 * <p>用法：{@code gradlew runPlateTopologyProbe [-PprobeArgs="size step ox oz"]}<br>
 * 输出 {@code build/topology/plates.png} + 控制台拓扑统计。</p>
 */
public final class PlateTopologyProbe {

    private static final long SEED = 9139912035078620160L;

    // 与生产同步的参数（改生产须同步这里）
    private static final double SPACING = 2400.0;
    private static final double JITTER = 0.7;
    private static final double WARP_A = 500.0, WARP_F = 1.0 / 1000.0;
    private static final long SALT_SEED = 0x9E3779B97F4A7C15L;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 701;
        int step = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        int ox = args.length > 2 ? Integer.parseInt(args[2]) : -5604;
        int oz = args.length > 3 ? Integer.parseInt(args[3]) : -5604;
        File out = new File("build/topology");
        //noinspection ResultOfMethodCallIgnored
        out.mkdirs();

        System.out.printf(Locale.ROOT,
                "=== PlateTopologyProbe %dx%d step=%dwu origin=(%d,%d) ===%n", size, size, step, ox, oz);

        // 1) 逐像素求板块归属（格号编码成一个 long）
        long[][] id = new long[size][size];
        TectonicField tect = new TectonicField(SEED);
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                id[py][px] = cellIdAt(x, z);
            }
        }

        // 2) 连通块标记（4-连通，同位号才算相连）
        int[][] comp = new int[size][size];
        Map<Long, Integer> compCount = new HashMap<>();   // 格号 → 区域数
        int next = 0;
        int[] stackX = new int[size * size], stackY = new int[size * size];
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                if (comp[py][px] != 0) continue;
                next++;
                long pid = id[py][px];
                int sp = 0;
                stackX[sp] = px; stackY[sp] = py; sp++;
                comp[py][px] = next;
                while (sp > 0) {
                    sp--;
                    int cx = stackX[sp], cy = stackY[sp];
                    int[][] nb = {{cx - 1, cy}, {cx + 1, cy}, {cx, cy - 1}, {cx, cy + 1}};
                    for (int[] q : nb) {
                        int qx = q[0], qy = q[1];
                        if (qx < 0 || qy < 0 || qx >= size || qy >= size) continue;
                        if (comp[qy][qx] != 0) continue;
                        if (id[qy][qx] != pid) continue;
                        comp[qy][qx] = next;
                        stackX[sp] = qx; stackY[sp] = qy; sp++;
                    }
                }
                compCount.merge(pid, 1, Integer::sum);
            }
        }

        // 3) 统计
        Map<Long, Integer> area = new HashMap<>();
        for (long[] row : id) for (long v : row) area.merge(v, 1, Integer::sum);

        int multi = 0, single = 0;
        int maxRegions = 0;
        long worstId = 0;
        for (Map.Entry<Long, Integer> e : compCount.entrySet()) {
            if (e.getValue() > 1) {
                multi++;
                if (e.getValue() > maxRegions) { maxRegions = e.getValue(); worstId = e.getKey(); }
            } else {
                single++;
            }
        }
        System.out.printf(Locale.ROOT,
                "%n【拓扑统计】窗口内板块总数 %d%n", compCount.size());
        System.out.printf(Locale.ROOT,
                "  完整板块（恰好 1 个连通区域）: %d%n", single);
        System.out.printf(Locale.ROOT,
                "  被切断的板块（≥2 个不相连区域）: %d   ← 应严格为 0%n", multi);
        if (multi > 0) {
            System.out.printf(Locale.ROOT,
                    "    最严重者：格号 %d 被切成 %d 块%n", worstId, maxRegions);
            // 列出所有多区域板块的面积与区域数
            System.out.println("    明细（格号 / 区域数 / 像素数）：");
            for (Map.Entry<Long, Integer> e : compCount.entrySet()) {
                if (e.getValue() > 1) {
                    System.out.printf(Locale.ROOT, "      %d / %d / %d%n",
                            e.getKey(), e.getValue(), area.getOrDefault(e.getKey(), 0));
                }
            }
        }

        // 4) 出图：每块一色（不同连通块描黑边）
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                long pid = id[py][px];
                int c = colorOf(pid);
                // 边界检测：与邻域板块不同 → 画黑
                boolean edge = false;
                if (px > 0 && id[py][px - 1] != pid) edge = true;
                if (py > 0 && id[py - 1][px] != pid) edge = true;
                img.setRGB(px, py, edge ? 0x000000 : c);
            }
        }
        ImageIO.write(img, "png", new File(out, "plates.png"));
        System.out.printf(Locale.ROOT, "%n输出 → %s%n", out.getAbsolutePath());
    }

    /** 最近种子的格号（编码 cx<<32 ^ cz）。 */
    private static long cellIdAt(double x, double z) {
        double wx = x + WARP_A * vnoise(x * WARP_F, z * WARP_F, 0x2C6EF1A384BD9075L);
        double wz = z + WARP_A * vnoise(x * WARP_F + 17.3, z * WARP_F + 31.7,
                0x2C6EF1A384BD9076L);
        int bx = (int) Math.floor(wx / SPACING), bz = (int) Math.floor(wz / SPACING);
        double d1 = 1e18;
        int c1x = 0, c1z = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int cx = bx + dx, cz = bz + dz;
                long hs = hash(cx, cz, SALT_SEED);
                double sx = (cx + 0.5 + (unit(hs) - 0.5) * JITTER) * SPACING;
                double sz = (cz + 0.5 + (unit(hs >>> 24) - 0.5) * JITTER) * SPACING;
                double d = Math.hypot(wx - sx, wz - sz);
                if (d < d1) { d1 = d; c1x = cx; c1z = cz; }
            }
        }
        return ((long) c1x << 32) ^ (c1z & 0xFFFFFFFFL);
    }

    private static int colorOf(long pid) {
        long h = pid * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        float hue = (Math.abs(h) % 360) / 360f;
        int sat = 55 + (int) (Math.abs(h >>> 8) % 25);
        int bri = 70 + (int) (Math.abs(h >>> 16) % 20);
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

    private static double vnoise(double x, double z, long salt) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double tx = fx * fx * (3 - 2 * fx), tz = fz * fz * (3 - 2 * fz);
        double v00 = unit(hash(ix, iz, salt)), v10 = unit(hash(ix + 1, iz, salt));
        double v01 = unit(hash(ix, iz + 1, salt)), v11 = unit(hash(ix + 1, iz + 1, salt));
        double a = v00 + (v10 - v00) * tx, b = v01 + (v11 - v01) * tx;
        return (a + (b - a) * tz) * 2.0 - 1.0;
    }

    private PlateTopologyProbe() { }
}
