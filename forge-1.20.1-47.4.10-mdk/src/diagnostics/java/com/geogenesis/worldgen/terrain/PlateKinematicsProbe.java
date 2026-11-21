package com.geogenesis.worldgen.terrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * <b>阶段一：板块运动诊断探针（2026-11-20，用户批准的地质模拟路线第一步）</b>。
 *
 * <p>直接采样<b>生产</b> {@link TectonicField}（含新增只读诊断访问器
 * {@code plateDebug}/{@code neighborsDebug}），回答三个问题：</p>
 * <ol>
 *   <li><b>板块在哪里</b>：归属着色 + 边界线 + 每块板中心的速度箭头；</li>
 *   <li><b>边界在做什么</b>：边界带按生产 btype/conv 分类着色
 *       （红=汇聚 / 蓝=离散 / 青=走滑）；</li>
 *   <li><b>三联点相接谁</b>：Voronoi 顶点（三种子近乎等距）标黄，
 *       控制台列出每个顶点的三块板块及三条边的 dot/cross 运动分解
 *       （与生产 btype 分类同式）。</li>
 * </ol>
 *
 * <p><b>零近似</b>：全部数值来自生产采样（同一扭曲、同一哈希、同一缓存）；
 * 探针不复算任何板块几何。本层不改生产高度，不做地质正确性结论——
 * 结论留给用户看图。</p>
 *
 * <p>用法：{@code gradlew runPlateKinematicsProbe [-PprobeArgs="size step ox oz"]}<br>
 * 输出 {@code build/plate-kinematics/}：plates.png / boundary-motion.png / junctions.png。</p>
 */
public final class PlateKinematicsProbe {

    private static final long SEED = 9139912035078620160L;
    /** 三联点判定容差（wu）：d3−d1 小于此值 = 三种子近乎等距（Voronoi 顶点）。 */
    private static final double JUNCTION_EPS_WU = 40.0;
    /** 速度箭头长度系数（像素 / 速度模）。1401 图上满速 80px ≈ 0.4 板宽，肉眼可辨。 */
    private static final double ARROW_LEN = 80.0;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 1401;
        int step = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int ox = args.length > 2 ? Integer.parseInt(args[2]) : -5604;
        int oz = args.length > 3 ? Integer.parseInt(args[3]) : -5604;
        if (size < 2 || step < 1) {
            throw new IllegalArgumentException("size must be >= 2 and step must be >= 1");
        }
        File out = new File("build/plate-kinematics");
        //noinspection ResultOfMethodCallIgnored
        out.mkdirs();

        TectonicField tect = new TectonicField(SEED);
        System.out.printf(Locale.ROOT,
                "=== PlateKinematicsProbe %dx%d step=%dwu origin=(%d,%d) seed=%d ===%n",
                size, size, step, ox, oz, SEED);

        long[][] owner = new long[size][size];        // 归属格号（cx<<32 | cz&0xFFFFFFFF）
        double[][] convMap = new double[size][size];  // 边界带 conv（带外 NaN）
        int[][] btypeMap = new int[size][size];       // 边界带 btype（带外 -1）
        boolean[][] junction = new boolean[size][size];
        int bConv = 0, bDiv = 0, bTrans = 0;
        double convSum = 0, convAbsSum = 0;
        int convN = 0;
        // 三联点清单：三板组合 → 首次命中坐标
        Map<String, Junction> junctions = new LinkedHashMap<>();

        long t0 = System.currentTimeMillis();
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                TectonicField.NeighborDebug[] nb = tect.neighborsDebug(x, z);
                owner[py][px] = pack(nb[0].cx(), nb[0].cz());
                // 三联点：三颗种子近乎等距
                if (nb.length >= 3 && nb[2].dist() - nb[0].dist() < JUNCTION_EPS_WU) {
                    junction[py][px] = true;
                    String key = junctionKey(nb[0], nb[1], nb[2]);
                    junctions.putIfAbsent(key, new Junction(x, z, nb[0], nb[1], nb[2]));
                }
                TectonicField.Sample s = tect.sample(x, z);
                if (s.btype() != TectonicField.INTERIOR) {
                    btypeMap[py][px] = s.btype();
                    convMap[py][px] = s.conv();
                    convSum += s.conv();
                    convAbsSum += Math.abs(s.conv());
                    convN++;
                    if (s.btype() == TectonicField.CONVERGENT) bConv++;
                    else if (s.btype() == TectonicField.DIVERGENT) bDiv++;
                    else bTrans++;
                } else {
                    btypeMap[py][px] = -1;
                    convMap[py][px] = Double.NaN;
                }
            }
            if (py % 200 == 0) {
                System.out.printf(Locale.ROOT, "  行 %d/%d（%.0fs）%n", py, size,
                        (System.currentTimeMillis() - t0) / 1000.0);
                System.out.flush();
            }
        }

        // ---- 控制台汇总 ----
        long total = (long) size * size;
        System.out.printf(Locale.ROOT,
                "%n[边界带占比] btype 非内部 %.2f%%（汇聚 %.2f%% / 离散 %.2f%% / 走滑 %.2f%%）%n",
                100.0 * convN / total, 100.0 * bConv / total, 100.0 * bDiv / total,
                100.0 * bTrans / total);
        if (convN > 0) {
            System.out.printf(Locale.ROOT,
                    "[conv 统计] 边界带内 均值 %+.4f  |conv| 均值 %.4f（0=走滑向，1=纯汇/散）%n",
                    convSum / convN, convAbsSum / convN);
        }
        System.out.printf(Locale.ROOT, "[三联点] 窗口内 %d 处（判定容差 %.0fwu）%n%n",
                junctions.size(), JUNCTION_EPS_WU);

        // ---- UTF-8 报告：避免 Windows 控制台编码影响对拍 ----
        writeReport(out, tect, junctions);

        // ---- 相邻板块方向相关性（速度场是否仍近似独立随机） ----
        double correlationSum = 0.0;
        int correlationN = 0;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                long ownerKey = owner[py][px];
                if (px + 1 < size && owner[py][px + 1] != ownerKey) {
                    correlationSum += ownerDirectionCosine(tect, ownerKey,
                            owner[py][px + 1]);
                    correlationN++;
                }
                if (py + 1 < size && owner[py + 1][px] != ownerKey) {
                    correlationSum += ownerDirectionCosine(tect, ownerKey,
                            owner[py + 1][px]);
                    correlationN++;
                }
            }
        }
        if (correlationN > 0) {
            System.out.printf(Locale.ROOT,
                    "[相邻板块方向相关] 边界邻接样本 %d，方向余弦均值 %+.4f%n",
                    correlationN, correlationSum / correlationN);
        }
        printPlateSpeedRange(tect, size, step, ox, oz);

        // ---- 图 ----
        renderPlates(owner, junction, size, new File(out, "plates.png"));
        renderBoundaryMotion(owner, btypeMap, convMap, junction, size,
                new File(out, "boundary-motion.png"));
        renderJunctions(owner, junction, size, new File(out, "junctions.png"));
        drawArrowsFromFile(owner, junction, tect, size, step, ox, oz,
                new File(out, "plates.png"));

        // ---- 三联点清单：三块板 + 三条边的运动分解（dot/cross 与生产 btype 同式）----
        System.out.println("=== 三联点清单（每处列出三条边的相对运动分解）===");
        int idx = 0;
        for (Junction j : junctions.values()) {
            idx++;
            System.out.printf(Locale.ROOT,
                    "%n[%d] 顶点≈(%.0f, %.0f)  板块 A=[%d,%d] B=[%d,%d] C=[%d,%d]%n",
                    idx, j.x, j.z, j.a.cx(), j.a.cz(), j.b.cx(), j.b.cz(),
                    j.c.cx(), j.c.cz());
            edgeLine("A-B", j.a, j.b, tect);
            edgeLine("B-C", j.b, j.c, tect);
            edgeLine("C-A", j.c, j.a, tect);
        }
        System.out.printf(Locale.ROOT, "%n输出 → %s%n", out.getAbsolutePath());
    }

    private static void printPlateSpeedRange(TectonicField tect, int size, int step,
                                             int ox, int oz) {
        int x0 = (int) Math.floor(ox / (double) TectonicField.PLATE_SPACING) - 1;
        int x1 = (int) Math.floor((ox + (size - 1L) * step)
                / TectonicField.PLATE_SPACING) + 1;
        int z0 = (int) Math.floor(oz / (double) TectonicField.PLATE_SPACING) - 1;
        int z1 = (int) Math.floor((oz + (size - 1L) * step)
                / TectonicField.PLATE_SPACING) + 1;
        double min = Double.POSITIVE_INFINITY, max = 0.0, sum = 0.0;
        int count = 0;
        for (int cz = z0; cz <= z1; cz++) {
            for (int cx = x0; cx <= x1; cx++) {
                TectonicField.PlateDebug p = tect.plateDebug(cx, cz);
                double speed = Math.hypot(p.vx(), p.vz());
                min = Math.min(min, speed);
                max = Math.max(max, speed);
                sum += speed;
                count++;
            }
        }
        System.out.printf(Locale.ROOT,
                "[窗口板块速度] %d 个格，min=%.3f max=%.3f mean=%.3f%n",
                count, min, max, sum / Math.max(1, count));
    }

    private static void writeReport(File out, TectonicField tect,
                                    Map<String, Junction> junctions) throws Exception {
        StringBuilder csv = new StringBuilder();
        csv.append("kind\tkey\tcx\tcz\tsx\tsz\tvx\tvz\tmag\n");
        for (Junction j : junctions.values()) {
            appendPlateRow(csv, "junction", junctionKey(j.a, j.b, j.c), tect, j.a);
            appendPlateRow(csv, "junction", junctionKey(j.a, j.b, j.c), tect, j.b);
            appendPlateRow(csv, "junction", junctionKey(j.a, j.b, j.c), tect, j.c);
        }
        Files.writeString(new File(out, "plate-kinematics.tsv").toPath(),
                csv.toString(), StandardCharsets.UTF_8);
    }

    private static double ownerDirectionCosine(TectonicField tect, long aKey, long bKey) {
        TectonicField.PlateDebug a = tect.plateDebug(unpackCx(aKey), unpackCz(aKey));
        TectonicField.PlateDebug b = tect.plateDebug(unpackCx(bKey), unpackCz(bKey));
        double am = Math.hypot(a.vx(), a.vz());
        double bm = Math.hypot(b.vx(), b.vz());
        return (a.vx() * b.vx() + a.vz() * b.vz()) / (am * bm);
    }

    private static void appendPlateRow(StringBuilder csv, String kind, String key,
                                       TectonicField tect,
                                       TectonicField.NeighborDebug n) {
        TectonicField.PlateDebug p = tect.plateDebug(n.cx(), n.cz());
        csv.append(kind).append('\t').append(key).append('\t')
                .append(p.cx()).append('\t').append(p.cz()).append('\t')
                .append(Double.toHexString(p.sx())).append('\t')
                .append(Double.toHexString(p.sz())).append('\t')
                .append(Double.toHexString(p.vx())).append('\t')
                .append(Double.toHexString(p.vz())).append('\t')
                .append(Double.toHexString(Math.hypot(p.vx(), p.vz())))
                .append('\n');
    }

    /** 单条边的运动分解：dot=(v_i−v_j)·n̂_ij，cross=|vrel×n̂|（n̂ 由种子 i 指向 j）。 */
    private static void edgeLine(String label, TectonicField.NeighborDebug pi,
                                 TectonicField.NeighborDebug pj, TectonicField tect) {
        TectonicField.PlateDebug a = tect.plateDebug(pi.cx(), pi.cz());
        TectonicField.PlateDebug b = tect.plateDebug(pj.cx(), pj.cz());
        double nx = pj.sx() - pi.sx(), nz = pj.sz() - pi.sz();
        double len = Math.hypot(nx, nz);
        if (len < 1e-9) {
            System.out.printf(Locale.ROOT, "  边 %s: 种子重合（异常）%n", label);
            return;
        }
        nx /= len;
        nz /= len;
        double vrx = a.vx() - b.vx(), vrz = a.vz() - b.vz();
        double dot = vrx * nx + vrz * nz;
        double cross = Math.abs(vrx * nz - vrz * nx);
        String kind = Math.abs(dot) > cross ? (dot > 0 ? "汇聚" : "离散") : "走滑";
        System.out.printf(Locale.ROOT, "  边 %s: dot=%+.3f cross=%.3f ⇒ %s%n",
                label, dot, cross, kind);
    }

    // ---- 三联点记录 ----
    private static final class Junction {
        final double x, z;
        final TectonicField.NeighborDebug a, b, c;
        Junction(double x, double z, TectonicField.NeighborDebug a,
                 TectonicField.NeighborDebug b, TectonicField.NeighborDebug c) {
            this.x = x;
            this.z = z;
            this.a = a;
            this.b = b;
            this.c = c;
        }
    }

    /** 格号打包（与解码 {@link #unpackCx}/{@link #unpackCz} 配对，负号无歧义）。 */
    private static long pack(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private static int unpackCx(long packed) {
        return (int) (packed >> 32);
    }

    private static int unpackCz(long packed) {
        return (int) packed;
    }

    /** 三个最近种子格号排序拼 key（同组合去重）。 */
    private static String junctionKey(TectonicField.NeighborDebug n0,
                                      TectonicField.NeighborDebug n1,
                                      TectonicField.NeighborDebug n2) {
        long k0 = pack(n0.cx(), n0.cz());
        long k1 = pack(n1.cx(), n1.cz());
        long k2 = pack(n2.cx(), n2.cz());
        long lo = Math.min(k0, Math.min(k1, k2));
        long hi = Math.max(k0, Math.max(k1, k2));
        long mid = k0 + k1 + k2 - lo - hi;
        return lo + "|" + mid + "|" + hi;
    }

    // ============================================================ 图 1：板块归属 + 边界 + 速度箭头
    private static void renderPlates(long[][] owner, boolean[][] junction, int size,
                                     File file) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                img.setRGB(px, py, ownerColor(owner[py][px], 1.0));
            }
        }
        // 边界黑线：相邻像素归属不同（像素级判定，无需再采样）
        for (int py = 1; py < size; py++) {
            for (int px = 1; px < size; px++) {
                if (owner[py][px] != owner[py][px - 1] || owner[py][px] != owner[py - 1][px]) {
                    img.setRGB(px, py, 0x101018);
                }
            }
        }
        // 三联点黄色（盖在边界线上）
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                if (junction[py][px]) img.setRGB(px, py, 0xFFE000);
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    /** 箭头单独一遍画（在 plates.png 上叠加；独立方法保持渲染函数纯色块）。 */
    private static void drawArrowsFromFile(long[][] owner, boolean[][] junction,
                                           TectonicField tect, int size, int step,
                                           int ox, int oz, File file) throws Exception {
        BufferedImage img = ImageIO.read(file);
        drawArrows(img, tect, size, step, ox, oz);
        ImageIO.write(img, "png", file);
    }

    // ============================================================ 图 2：边界带运动性质
    private static void renderBoundaryMotion(long[][] owner, int[][] btypeMap,
                                             double[][] convMap, boolean[][] junction,
                                             int size, File file) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int b = btypeMap[py][px];
                if (b < 0) {
                    img.setRGB(px, py, ownerColor(owner[py][px], 0.35));  // 内部：淡归属色
                    continue;
                }
                if (junction[py][px]) {
                    img.setRGB(px, py, 0xFFE000);                          // 顶点：黄
                    continue;
                }
                double v = convMap[py][px];
                int rgb;
                if (b == TectonicField.TRANSFORM) {
                    rgb = 0x00B8B8;                                        // 走滑：青
                } else if (v > 0) {
                    int m = (int) Math.min(255, 127 + 127 * v);
                    rgb = (m << 16) | (40 << 8) | 40;                      // 汇聚：红 ∝ conv
                } else {
                    int m = (int) Math.min(255, 127 + 127 * -v);
                    rgb = (40 << 16) | (40 << 8) | m;                      // 离散：蓝 ∝ |conv|
                }
                img.setRGB(px, py, rgb);
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    // ============================================================ 图 3：三联点分布
    private static void renderJunctions(long[][] owner, boolean[][] junction, int size,
                                        File file) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                img.setRGB(px, py, junction[py][px] ? 0xFFE000
                        : ownerColor(owner[py][px], 0.25));
            }
        }
        ImageIO.write(img, "png", file);
        System.out.println("  写出 " + file.getName());
    }

    // ============================================================ 速度箭头
    private static void drawArrows(BufferedImage img, TectonicField tect, int size, int step,
                                   int ox, int oz) {
        double span = (size - 1) * (double) step;
        int gx0 = (int) Math.floor(ox / TectonicField.PLATE_SPACING) - 1;
        int gx1 = (int) Math.floor((ox + span) / TectonicField.PLATE_SPACING) + 1;
        int gz0 = (int) Math.floor(oz / TectonicField.PLATE_SPACING) - 1;
        int gz1 = (int) Math.floor((oz + span) / TectonicField.PLATE_SPACING) + 1;
        for (int cz = gz0; cz <= gz1; cz++) {
            for (int cx = gx0; cx <= gx1; cx++) {
                TectonicField.PlateDebug p = tect.plateDebug(cx, cz);
                int px = (int) Math.round((p.sx() - ox) / step);
                int py = (int) Math.round((p.sz() - oz) / step);
                if (px < 4 || py < 4 || px >= size - 4 || py >= size - 4) continue;
                double mag = Math.hypot(p.vx(), p.vz());
                if (mag < 1e-9) continue;
                double ux = p.vx() / mag, uz = p.vz() / mag;
                int len = (int) Math.round(ARROW_LEN * mag);
                for (int t = 0; t <= len; t++) {
                    int qx = (int) Math.round(px + ux * t);
                    int qy = (int) Math.round(py + uz * t);
                    if (qx > 0 && qy > 0 && qx < size - 1 && qy < size - 1) {
                        img.setRGB(qx, qy, 0x00FF00);
                    }
                }
                int hx = (int) Math.round(px + ux * len);
                int hy = (int) Math.round(py + uz * len);
                for (int dy = -4; dy <= 4; dy++) {
                    for (int dx = -4; dx <= 4; dx++) {
                        if (dx * dx + dy * dy > 20) continue;   // 圆形箭头头部
                        int qx = hx + dx, qy = hy + dy;
                        if (qx > 0 && qy > 0 && qx < size - 1 && qy < size - 1) {
                            img.setRGB(qx, qy, 0x00FF00);
                        }
                    }
                }
                img.setRGB(px, py, 0xFFFFFF);
            }
        }
    }

    /**
     * 归属色：格号哈希 → HSV 稳定色；{@code satScale} 压饱和度
     * （1=全彩，0.25~0.35=淡底）。相邻板色相由哈希分散，不保证对比度——诊断可辨即可。
     */
    private static int ownerColor(long packed, double satScale) {
        int cx = unpackCx(packed);
        int cz = unpackCz(packed);
        long h = hash(cx, cz);
        float hue = (Math.abs(h) % 360) / 360f;
        float sat = (float) ((52 + (Math.abs(h >>> 8) % 26)) / 100.0 * satScale);
        float bri = (66 + (Math.abs(h >>> 16) % 24)) / 100f;
        return java.awt.Color.getHSBColor(hue, sat, bri).getRGB() & 0xFFFFFF;
    }

    private static long hash(int x, int z) {
        long h = (long) x * 374761393L + (long) z * 668265263L + SEED * 0x9E3779B9L;
        h = (h ^ (h >>> 16)) * 1274126177L;
        return h ^ (h >>> 16);
    }

    private PlateKinematicsProbe() { }
}
