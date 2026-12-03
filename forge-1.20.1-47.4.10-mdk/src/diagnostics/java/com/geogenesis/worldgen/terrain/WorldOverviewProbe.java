package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Locale;

/**
 * <b>世界全览图</b>——一张图同时看到海洋与大陆的分布格局。
 *
 * <h3>为什么需要它</h3>
 * <p>此前所有出图都是局部窗口（R=1500~3000wu），只能看到"几座岛"。
 * 要判断「世界长什么样」，需要覆盖多个大陆块与大洋的尺度：
 * 核间距 2100wu、occ 波长 5000wu ⇒ <b>窗口半径需 ≥15000wu</b>（3 个 occ 波长）。</p>
 *
 * <h3>走生产路径（铁律：渲染图 = 游戏实机）</h3>
 * <p>直接调 {@link MorphTerrainSampler#sampleE}（与 chunk 采样同一入口），
 * 不经任何探针专用的近似。</p>
 *
 * <h3>配色（8 级，按 e 分档）</h3>
 * <pre>
 *   e &lt; −0.30  深海     深蓝
 *   −0.30..−0.12 洋盆    中蓝
 *   −0.12..−0.02 陆架    浅蓝
 *   −0.02..0    海岸浅滩  青
 *   0..0.08     平原     绿
 *   0.08..0.25  丘陵     黄绿
 *   0.25..0.50  山地     土黄
 *   &gt;0.50      高山     灰白
 * </pre>
 *
 * <p>使用 {@code run/config/geogenesis-common.toml} 的 TerrainParams 快照；只采样基础 B 高度，
 * 不触发粒子侵蚀 P 与水文水体落块。命令行：{@code gradlew runWorldOverviewProbe
 * [-PprobeArgs="&lt;size&gt; &lt;radiusWu&gt; &lt;cx&gt; &lt;cz&gt; [seed]"]}。<br>
 * 默认 size=900, radius=18000, 中心 (0,0)（= 36000wu 视野）。图片固定输出到 build/phase1-overview。</p>
 */
public final class WorldOverviewProbe {

    private static final long DEFAULT_SEED = 9139912035078620160L;

    public static void main(String[] args) throws Exception {
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            if (args.length > 0 && "stats".equals(args[0])) {
                config.printSummary("42,20261121,9139912035078620160");
                int statsSize = args.length > 1 ? Integer.parseInt(args[1]) : 100;
                double statsRadius = args.length > 2 ? Double.parseDouble(args[2]) : 18000.0;
                double threshold = args.length > 3 ? Double.parseDouble(args[3]) : 0.0;
                printRegionalLandStats(statsSize, statsRadius, threshold, params);
                return;
            }
            if (args.length > 0 && "calibrate".equals(args[0])) {
                config.printSummary(DEFAULT_SEED);
                int calibrationSize = args.length > 1 ? Integer.parseInt(args[1]) : 360;
                double calibrationRadius = args.length > 2 ? Double.parseDouble(args[2]) : 18000.0;
                printGlobalCalibration(calibrationSize, calibrationRadius, params);
                return;
            }
            long seed = args.length > 4 ? Long.parseLong(args[4]) : DEFAULT_SEED;
            config.printSummary(seed);
            renderOverview(args, seed, config);
        }
    }

    private static void renderOverview(String[] args, long seed, TerrainProbeConfig config) throws Exception {
        TerrainParams params = config.params();
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 900;
        double radius = args.length > 1 ? Double.parseDouble(args[1]) : 18000.0;
        double cx = args.length > 2 ? Double.parseDouble(args[2]) : 0.0;
        double cz = args.length > 3 ? Double.parseDouble(args[3]) : 0.0;
        Path outDir = Path.of("build/phase1-overview");
        if (n < 3) throw new IllegalArgumentException("size must be at least 3");

        MorphTerrainSampler sampler = new MorphTerrainSampler(seed, params, -64, 320);
        long t0 = System.nanoTime();
        double[][] e = sampleGrid(sampler, n, radius, cx, cz);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        double wuPerPx = 2 * radius / (n - 1);
        System.out.printf(Locale.ROOT,
                "=== 世界全览 %d² 视野 %.0f×%.0f wu（%.0f×%.0f blocks）分辨率 %.1f wu/px %d ms ===%n%n",
                n, 2 * radius, 2 * radius, 2 * radius * params.horizontalScale(),
                2 * radius * params.horizontalScale(), wuPerPx, ms);

        int land = 0, shelf = 0, ocean = 0, deep = 0;
        double maxE = -9, minE = 9, maxY = -Double.MAX_VALUE, minY = Double.MAX_VALUE;
        for (double[] row : e) {
            for (double value : row) {
                maxE = Math.max(maxE, value);
                minE = Math.min(minE, value);
                double y = config.heightFromE(value);
                maxY = Math.max(maxY, y);
                minY = Math.min(minY, y);
                if (value > 0) land++;
                else if (value > -0.12) shelf++;
                else if (value > -0.30) ocean++;
                else deep++;
            }
        }
        int total = n * n;
        System.out.printf(Locale.ROOT,
                "[构成] 陆地 %.2f%% 陆架 %.2f%% 洋盆 %.2f%% 深海 %.2f%% e=[%.4f,%.4f] Y=[%.1f,%.1f]%n",
                100.0 * land / total, 100.0 * shelf / total, 100.0 * ocean / total,
                100.0 * deep / total, minE, maxE, minY, maxY);
        TerrainMaskStats.analyze(e, wuPerPx, params.horizontalScale())
                .print(n, wuPerPx, params.horizontalScale());

        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) img.setRGB(i, j, colorOf(e[j][i]));
        }
        shade(img, e, n, wuPerPx, config);
        drawWorldGrid(img, wuPerPx);
        drawLabel(img, String.format(Locale.ROOT,
                "BASE B | %.0fwu | land %.1f%% | HS %.2f",
                2 * radius, 100.0 * land / total, params.horizontalScale()));
        java.nio.file.Files.createDirectories(outDir);
        Path normalizedOut = outDir.toAbsolutePath().normalize();
        Path normalizedBuild = Path.of("build").toAbsolutePath().normalize();
        if (!normalizedOut.startsWith(normalizedBuild)) {
            throw new IllegalArgumentException("overview output must remain under build/: " + normalizedOut);
        }
        Path file = normalizedOut.resolve("world-overview.png").normalize();
        if (!file.startsWith(normalizedOut)) {
            throw new IllegalArgumentException("output escapes dir: " + file);
        }
        ImageIO.write(img, "png", file.toFile());
        System.out.println("image -> " + file.toAbsolutePath());
    }

    private static double[][] sampleGrid(MorphTerrainSampler sampler, int size, double radius,
                                         double cx, double cz) {
        double[][] e = new double[size][size];
        for (int z = 0; z < size; z++) {
            double wz = cz - radius + 2.0 * radius * z / (size - 1);
            for (int x = 0; x < size; x++) {
                double wx = cx - radius + 2.0 * radius * x / (size - 1);
                e[z][x] = sampler.sampleE(wx, wz);
            }
        }
        return e;
    }

    private static void drawWorldGrid(BufferedImage img, double wuPerPx) {
        int stepPx = (int) Math.round(5000.0 / wuPerPx);
        if (stepPx <= 20) return;
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(new java.awt.Color(255, 255, 255, 40));
        for (int k = stepPx; k < img.getWidth(); k += stepPx) {
            g.drawLine(k, 0, k, img.getHeight());
            g.drawLine(0, k, img.getWidth(), k);
        }
        g.dispose();
    }

    private static void printGlobalCalibration(int size, double radius, TerrainParams params) {
        MorphTerrainSampler sampler = new MorphTerrainSampler(DEFAULT_SEED,
                params, -64, 320);
        double[] samples = new double[size * size];
        int at = 0;
        for (int y = 0; y < size; y++) {
            double wz = -radius + 2.0 * radius * y / (size - 1);
            for (int x = 0; x < size; x++) {
                double wx = -radius + 2.0 * radius * x / (size - 1);
                samples[at++] = sampler.sampleE(wx, wz);
            }
        }
        java.util.Arrays.sort(samples);
        for (double targetLandPct : new double[]{31.5, 36.0, 40.0}) {
            int thresholdIndex = (int) Math.floor((1.0 - targetLandPct / 100.0) * samples.length);
            double threshold = samples[Math.max(0, Math.min(samples.length - 1, thresholdIndex))];
            double calibratedB0 = CrustField.UNIFIED_BUOYANCY_SEA_LEVEL
                    + threshold / CrustField.UNIFIED_E_PER_BUOYANCY;
            System.out.printf(Locale.ROOT,
                    "size=%d radius=%.0f targetLandPct=%.1f finalEThreshold=%.6f fixedB0=%.6f%n",
                    size, radius, targetLandPct, threshold, calibratedB0);
        }
    }

    private static void printRegionalLandStats(int size, double radius, double landThreshold,
                                               TerrainParams params) {
        long[] seeds = {DEFAULT_SEED, 42L, 20261121L};
        double[][] centers = {{0.0, 0.0}, {36000.0, 0.0}, {-36000.0, 0.0},
                {0.0, 36000.0}, {0.0, -36000.0}};
        for (long seed : seeds) {
            MorphTerrainSampler sampler = new MorphTerrainSampler(seed, params, -64, 320);
            for (int ci = 0; ci < centers.length; ci++) {
                double cx = centers[ci][0];
                double cz = centers[ci][1];
                long land = 0;
                double minE = Double.POSITIVE_INFINITY;
                double maxE = Double.NEGATIVE_INFINITY;
                for (int y = 0; y < size; y++) {
                    double wz = cz - radius + 2.0 * radius * y / (size - 1);
                    for (int x = 0; x < size; x++) {
                        double wx = cx - radius + 2.0 * radius * x / (size - 1);
                        double e = sampler.sampleE(wx, wz);
                        if (e > landThreshold) land++;
                        minE = Math.min(minE, e);
                        maxE = Math.max(maxE, e);
                    }
                }
                System.out.printf(Locale.ROOT,
                        "seed=%d center=(%.0f,%.0f) size=%d radius=%.0f threshold=%.6f landPct=%.2f e=[%.3f,%.3f]%n",
                        seed, cx, cz, size, radius, landThreshold,
                        100.0 * land / (size * (double) size), minE, maxE);
            }
        }
    }

    /** e → RGB（8 级色带）。 */
    /**
     * 连续色带（★ 2026-12-03 由 7 段硬色带改为连续插值）。
     *
     * <p><b>为什么必须连续</b>：硬色带在<b>缓坡</b>上会画出一圈圈等深线 ——
     * 用户看 V2 图时以为"海洋出现同心弧伪影"，实际是配色量化造成的假象
     * （关掉海侧特征后弧带依旧，说明与地形无关）。
     * 连续渐变不会产生任何等值线，形态与起伏才看得清。</p>
     */
    private static int colorOf(double e) {
        if (e < -0.30) {
            // 深海：0x0E2B4A → 更深处略加深
            return lerpColor(0x1B4E79, 0x0A2138, Math.min(1.0, (-e - 0.30) / 0.30));
        }
        if (e < -0.12) {
            // 洋盆 → 深海：e 从 −0.12（洋盆色）降到 −0.30（深海色）
            return lerpColor(0x4A8FC0, 0x1B4E79, (-e - 0.12) / 0.18);
        }
        if (e < -0.02) {
            // 陆架 → 洋盆
            return lerpColor(0x87C4DC, 0x4A8FC0, (-e - 0.02) / 0.10);
        }
        if (e < 0.0) {
            // 海岸浅滩 → 陆架
            return lerpColor(0xD8E8C8, 0x87C4DC, (-e) / 0.02);
        }
        if (e < 0.08) {
            return lerpColor(0x4C8B3F, 0x7FA84A, e / 0.08);
        }
        if (e < 0.25) {
            return lerpColor(0x7FA84A, 0xBCA76A, (e - 0.08) / 0.17);
        }
        if (e < 0.50) {
            return lerpColor(0xBCA76A, 0xE8E4DC, (e - 0.25) / 0.25);
        }
        return lerpColor(0xE8E4DC, 0xFFFFFF, Math.min(1.0, (e - 0.50) / 0.30));
    }

    private static int lerpColor(int a, int b, double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        int r = (int) Math.round(ar + (br - ar) * c);
        int g = (int) Math.round(ag + (bg - ag) * c);
        int bl = (int) Math.round(ab + (bb - ab) * c);
        return (r << 16) | (g << 8) | bl;
    }

    /** NW 光照（只照陆地，海拔差用 e）。 */
    /** 阴影用的垂直放大系数（纯可视化，不改地形）。 */
    private static final double VERTICAL_EXAGGERATION = 6.0;

    /**
     * 山体阴影。★ 2026-12-03 修：此前只对陆地生效、且<b>没有垂直放大</b>
     * —— 在大窗口（几十格/像素）下，1:100 的缓坡几乎产生不了阴影，
     * 所以图上只有色带、看不出任何起伏形态（用户直接指出"这图看不出起伏"）。
     *
     * <p>两处修正：① 海侧也参与光照（海底同样有洋盆/洋脊/海沟的形态）；
     * ② 梯度按 {@link #VERTICAL_EXAGGERATION} 放大，让缓坡在阴影里可见。
     * 这只是诊断可视化手段，<b>不改变任何地形数值</b>。</p>
     */
    private static void shade(BufferedImage img, double[][] e, int n, double wuPerPx,
                              TerrainProbeConfig config) {
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, i - 2), i1 = Math.min(n - 1, i + 2);
                int j0 = Math.max(0, j - 2), j1 = Math.min(n - 1, j + 2);
                double gx = (config.heightFromE(e[j][i1]) - config.heightFromE(e[j][i0]))
                        / Math.max(1.0e-9, (i1 - i0) * wuPerPx * config.params().horizontalScale());
                double gy = (config.heightFromE(e[j1][i]) - config.heightFromE(e[j0][i]))
                        / Math.max(1.0e-9, (j1 - j0) * wuPerPx * config.params().horizontalScale());
                double nx = -gx * VERTICAL_EXAGGERATION;
                double ny = -gy * VERTICAL_EXAGGERATION;
                double nz = 1.0;
                double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
                // NW 光（左上方），与 V2 layers 的 hillshade 同一照明方向
                double dd = (nx * -0.5 + ny * 0.5 + nz * 0.7071) / len;
                double sh = 0.35 + 0.85 * Math.max(0, Math.min(1, dd));
                int c = img.getRGB(i, j);
                int r = Math.min(255, (int) (((c >> 16) & 0xFF) * sh));
                int g = Math.min(255, (int) (((c >> 8) & 0xFF) * sh));
                int b = Math.min(255, (int) ((c & 0xFF) * sh));
                img.setRGB(i, j, (r << 16) | (g << 8) | b);
            }
        }
    }

    private static void drawLabel(BufferedImage img, String label) {
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        int size = Math.min(15, Math.max(8, img.getWidth() / 24));
        g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, size));
        g.drawString(label, 8, Math.max(size + 2, 18));
        g.dispose();
    }

    private WorldOverviewProbe() { }
}
