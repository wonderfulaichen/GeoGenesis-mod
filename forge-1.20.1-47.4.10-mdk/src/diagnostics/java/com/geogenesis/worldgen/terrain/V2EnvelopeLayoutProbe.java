package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * V2「构造带 → 类型布局 + 动态高度范围」实机对照图（阶段 4 验收工具，2026-12-05）。
 *
 * <h3>走生产路径（铁律：渲染图 = 游戏实机）</h3>
 * <p>每个像素调 {@link MorphTerrainSampler#sampleColumn} —— 与区块采样同一入口，
 * 高度用采样器自己的 {@code HeightCurve}（即该 profile 的真实 e↔Y 换算）。
 * 不含粒子侵蚀 P 与水文（与 WorldOverviewProbe 同口径：只看基础地形 B）。</p>
 *
 * <h3>产出（build/v2-envelope/&lt;tag&gt;/）</h3>
 * <ul>
 *   <li>{@code height.png} —— 分层设色 + 西北光照（按世界 Y，海陆同一张图）；</li>
 *   <li>{@code types.png}  —— 主导地形类型着色 + 构造带轮廓（黑 = 造山/碰撞，白 = 裂谷）；</li>
 *   <li>{@code layout.png} —— 整体层布局包络（绿 = 造山，金 = 碰撞，橙 = 裂谷）；</li>
 *   <li>{@code stats.txt}  —— 与 stdout 相同的量化统计。</li>
 * </ul>
 *
 * <h3>判据（只守硬契约，观感由人看图判断）</h3>
 * <p>采样点出现非有限值、或自然地表 Y 落在 profile 的 [surfaceMin, surfaceMax] 之外
 * ⇒ {@code System.exit(1)}。其余全部只报告。</p>
 *
 * <h3>用法</h3>
 * <pre>
 *   gradlew runV2EnvelopeLayoutProbe -PprobeArgs="&lt;tag&gt; &lt;size&gt; &lt;radiusWu&gt; &lt;cx&gt; &lt;cz&gt; [seed] [profileId]"
 * </pre>
 * <p>profileId 缺省 {@code v2-512}（新世界默认预设）；要旧口径对照传 {@code legacy-320}
 * 并显式带 {@code -Dgeogenesis.baseProvider=v2}。</p>
 */
public final class V2EnvelopeLayoutProbe {
    /** 与 V2TypeLayoutOverlapProbe 同口径：构造带判定门限（包络 0..1）。 */
    private static final double BELT_GATE = 0.35;
    private static final long DEFAULT_SEED = 9_139_912_035_078_620_160L;
    /** 山体阴影的垂直放大（纯可视化，不改地形）。 */
    private static final double VERTICAL_EXAGGERATION = 6.0;
    /** 诊断：光照方向可换（默认 -0.5/0.5），用于判断“直线”是否只是光照等值线。 */
    private static final double LIGHT_X =
            Double.parseDouble(System.getProperty("geogenesis.shadeLightX", "-0.5"));
    private static final double LIGHT_Y =
            Double.parseDouble(System.getProperty("geogenesis.shadeLightY", "0.5"));
    private static final double LIGHT_Z =
            Math.sqrt(Math.max(0.0, 1.0 - LIGHT_X * LIGHT_X - LIGHT_Y * LIGHT_Y));
    private static final Path OUT_ROOT = Path.of("build/v2-envelope");

    private V2EnvelopeLayoutProbe() {
    }

    /** 采样网格：下标 [z][x]，全部为世界坐标 wu 上的等距格点。 */
    private record Grid(int n, double[][] e, double[][] y, double[][] oro, double[][] col,
                        double[][] rif, double[][] mountainW, int[][] type, double[][] h) {
        boolean land(int i, int j) {
            return e[j][i] > 0.0;
        }

        boolean inBelt(int i, int j) {
            return Math.max(oro[j][i], Math.max(col[j][i], rif[j][i])) >= BELT_GATE;
        }
    }

    private record Options(String tag, int n, double radius, double cx, double cz, long seed,
                           HeightProfile profile) {
        static Options parse(String[] args) {
            String tag = args.length > 0 ? args[0] : "run";
            int n = args.length > 1 ? Integer.parseInt(args[1]) : 600;
            double radius = args.length > 2 ? Double.parseDouble(args[2]) : 18000.0;
            double cx = args.length > 3 ? Double.parseDouble(args[3]) : 0.0;
            double cz = args.length > 4 ? Double.parseDouble(args[4]) : 0.0;
            long seed = args.length > 5 ? Long.parseLong(args[5]) : DEFAULT_SEED;
            String profileId = args.length > 6 ? args[6] : HeightProfile.V2_ID;
            if (n < 16) throw new IllegalArgumentException("size must be >= 16");
            if (!(radius > 0.0) || !Double.isFinite(radius)) {
                throw new IllegalArgumentException("radius must be finite and > 0");
            }
            return new Options(tag, n, radius, cx, cz, seed, HeightProfile.fromId(profileId));
        }

        double wuPerPx() {
            return 2.0 * radius / (n - 1);
        }

        double coordinate(double index) {
            return -radius + 2.0 * radius * index / (n - 1);
        }
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Options o = Options.parse(args);
        StringBuilder report = new StringBuilder();
        boolean contractOk;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            config.printSummary(o.seed());
            report.append(String.format(Locale.ROOT,
                    "=== V2 包络/布局对照 tag=%s profile=%s seed=%d ===%n",
                    o.tag(), o.profile().id(), o.seed()));
            report.append(String.format(Locale.ROOT, "JVM: baseProvider=%s tectonicFeatures=%s%n",
                    System.getProperty("geogenesis.baseProvider", "<unset>"),
                    System.getProperty("geogenesis.tectonicFeatures", "<unset>")));
            contractOk = run(o, params, report);
        }
        System.out.print(report);
        Path dir = OUT_ROOT.resolve(o.tag());
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("stats.txt"), report.toString());
        if (!contractOk) System.exit(1);
    }

    private static boolean run(Options o, TerrainParams params, StringBuilder out) throws Exception {
        MorphTerrainSampler sampler = new MorphTerrainSampler(o.seed(), params, o.profile());
        if (!sampler.usesV2BaseProvider()) {
            throw new IllegalStateException("本探针要求 V2 整体层：profile 应为 v2-512，"
                    + "或显式 -Dgeogenesis.baseProvider=v2");
        }
        // 布局包络取自同种子的 V2 整体层（与采样器内部同一骨架参数）。
        V2InfiniteTerrain v2 = new V2InfiniteTerrain(o.seed(),
                new TectonicField(o.seed(), params,
                        TectonicField.Parameters.v2ReferenceParameters()),
                params.horizontalScale());
        Grid g = sampleGrid(o, sampler, v2, params.horizontalScale(), out);
        boolean contractOk = contractLine(g, o.profile(), out);
        landLine(g, out);
        connectivityLine(g, o.wuPerPx() * params.horizontalScale(), out);
        heightLines(g, o.profile(), out);
        typeLines(g, out);
        slopeLine(g, o.wuPerPx() * params.horizontalScale(), out);
        writeImages(o, g, params.horizontalScale(), out, contractOk);
        return contractOk;
    }

    // ============================================================ 采样

    private static Grid sampleGrid(Options o, MorphTerrainSampler sampler, V2InfiniteTerrain v2,
                                   double hs, StringBuilder out) {
        int n = o.n();
        Grid g = new Grid(n, new double[n][n], new double[n][n], new double[n][n], new double[n][n],
                new double[n][n], new double[n][n], new int[n][n], new double[n][n]);
        HeightCurve curve = sampler.heightCurve();
        long t0 = System.nanoTime();
        for (int j = 0; j < n; j++) {
            double wz = o.cz() + o.coordinate(j);
            for (int i = 0; i < n; i++) {
                double wx = o.cx() + o.coordinate(i);
                BaseColumn c = sampler.sampleColumn(wx, wz);
                g.e()[j][i] = c.e;
                // 不做最终限幅：契约检查要看曲线本身的输出（越界 = 依赖落块端裁切在兜底）。
                g.y()[j][i] = curve.heightFromE(c.e);
                g.type()[j][i] = c.terrainType.ordinal();
                g.mountainW()[j][i] = c.typeWeights[TerrainClass.MOUNTAINS.ordinal()];
                g.h()[j][i] = sampler.landField().sample(wx, wz).coveredHeight();
                double bx = wx * hs;
                double bz = wz * hs;
                var layout = v2.tectonicLayout(v2.crustField().crust(bx, bz), bx, bz);
                g.oro()[j][i] = layout.orogen();
                g.col()[j][i] = layout.collision();
                g.rif()[j][i] = layout.rift();
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        out.append(String.format(Locale.ROOT,
                "[窗口] %d²  中心 (%.0f, %.0f) wu  半径 %.0f wu  %.2f wu/px  %.1f blocks/px  采样 %d ms%n",
                n, o.cx(), o.cz(), o.radius(), o.wuPerPx(), o.wuPerPx() * hs, ms));
        return g;
    }

    // ============================================================ 统计

    private static double pct(long part, long all) {
        return all == 0 ? 0.0 : 100.0 * part / all;
    }

    private static double quantile(double[] sorted, int count, double q) {
        if (count == 0) return Double.NaN;
        double rank = q * (count - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(count - 1, lo + 1);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
    }

    /** 陆地 Y 的分位行。filter：0 = 全体，1 = 带内，2 = 带外。 */
    private static String heightLine(String label, Grid g, int filter) {
        int n = g.n();
        double[] vals = new double[n * n];
        int count = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (!g.land(i, j)) continue;
                boolean belt = g.inBelt(i, j);
                if (filter == 1 && !belt) continue;
                if (filter == 2 && belt) continue;
                vals[count++] = g.y()[j][i];
            }
        }
        Arrays.sort(vals, 0, count);
        return String.format(Locale.ROOT,
                "%-4s n=%-8d p10=%.1f  p50=%.1f  p90=%.1f  p99=%.1f  max=%.1f", label, count,
                quantile(vals, count, 0.10), quantile(vals, count, 0.50),
                quantile(vals, count, 0.90), quantile(vals, count, 0.99),
                count == 0 ? Double.NaN : vals[count - 1]);
    }

    private static boolean contractLine(Grid g, HeightProfile profile, StringBuilder out) {
        int nonFinite = 0;
        int outOfBounds = 0;
        double lo = profile.surfaceMinY();
        double hi = profile.surfaceMaxY();
        for (double[] row : g.y()) {
            for (double v : row) {
                if (!Double.isFinite(v)) {
                    nonFinite++;
                } else if (v < lo || v > hi) {
                    outOfBounds++;
                }
            }
        }
        boolean ok = nonFinite == 0 && outOfBounds == 0;
        out.append(String.format(Locale.ROOT,
                "[契约] 非有限值=%d  越出 [%.0f, %.0f] 的点=%d  ⇒ %s%n",
                nonFinite, lo, hi, outOfBounds, ok ? "PASS" : "FAIL"));
        return ok;
    }

    private static void landLine(Grid g, StringBuilder out) {
        int land = 0, inOro = 0, inCol = 0, inRif = 0, inAny = 0;
        for (int j = 0; j < g.n(); j++) {
            for (int i = 0; i < g.n(); i++) {
                if (!g.land(i, j)) continue;
                land++;
                boolean a = g.oro()[j][i] >= BELT_GATE;
                boolean b = g.col()[j][i] >= BELT_GATE;
                boolean r = g.rif()[j][i] >= BELT_GATE;
                if (a) inOro++;
                if (b) inCol++;
                if (r) inRif++;
                if (a || b || r) inAny++;
            }
        }
        out.append(String.format(Locale.ROOT,
                "[海陆] 陆地 %.2f%%（%d 点）  带内占陆地 %.2f%%（造山 %.2f%% / 碰撞 %.2f%% / 裂谷 %.2f%%）%n",
                pct(land, (long) g.n() * g.n()), land, pct(inAny, land), pct(inOro, land),
                pct(inCol, land), pct(inRif, land)));
    }

    /**
     * ★ 2026-12-08：连通陆块测量（尺度 A/B 用）。
     *
     * <p>窗口里的「陆地占比」会随窗口落在大陆何处而漂（同窗 16000 格 52%，
     * 4000 格 94%），不能当大陆尺寸。这里对 {@code e>0} 做 4 邻洪泛，
     * 过滤碎点（&lt;20 px），并<b>排除接触窗口边界的被裁断块</b>，
     * 输出完整陆块数、最大/第二大块面积（格²）与占比，用于判断
     * 「板块间距 vs 可见大陆」的层级关系。</p>
     */
    private static void connectivityLine(Grid g, double blocksPerPx, StringBuilder out) {
        int n = g.n();
        boolean[][] seen = new boolean[n][n];
        int[] stack = new int[n * n];
        List<long[]> blocks = new ArrayList<>();   // {像素数, 是否接触窗口边界}
        int minPx = 20;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (seen[j][i] || !g.land(i, j)) continue;
                int sp = 0;
                stack[sp++] = j * n + i;
                seen[j][i] = true;
                int size = 0;
                boolean edge = false;
                while (sp > 0) {
                    int k = stack[--sp];
                    int x = k % n, y = k / n;
                    size++;
                    if (x == 0 || y == 0 || x == n - 1 || y == n - 1) edge = true;
                    if (x > 0 && !seen[y][x - 1] && g.land(x - 1, y)) {
                        seen[y][x - 1] = true;
                        stack[sp++] = y * n + x - 1;
                    }
                    if (x + 1 < n && !seen[y][x + 1] && g.land(x + 1, y)) {
                        seen[y][x + 1] = true;
                        stack[sp++] = y * n + x + 1;
                    }
                    if (y > 0 && !seen[y - 1][x] && g.land(x, y - 1)) {
                        seen[y - 1][x] = true;
                        stack[sp++] = (y - 1) * n + x;
                    }
                    if (y + 1 < n && !seen[y + 1][x] && g.land(x, y + 1)) {
                        seen[y + 1][x] = true;
                        stack[sp++] = (y + 1) * n + x;
                    }
                }
                if (size >= minPx) blocks.add(new long[]{size, edge ? 1L : 0L});
            }
        }
        blocks.sort((a, b) -> Long.compare(b[0], a[0]));
        double pxArea = blocksPerPx * blocksPerPx;
        long total = 0;
        long clipped = 0;
        for (long[] b : blocks) {
            total += b[0];
            clipped += b[1];
        }
        out.append(String.format(Locale.ROOT,
                "[陆块] %d 块（含接触窗口边界 %d 块；碎点<%dpx 已滤）%n",
                blocks.size(), clipped, minPx));
        if (!blocks.isEmpty()) {
            long largest = blocks.get(0)[0];
            long second = blocks.size() > 1 ? blocks.get(1)[0] : 0;
            out.append(String.format(Locale.ROOT,
                    "[陆块面积] 最大 %.0f 格²（%s，占窗口陆地 %.1f%%）  第二大 %.0f 格²"
                            + "（最大/第二 %.2f）  中位 %.0f 格²%n",
                    largest * pxArea, blocks.get(0)[1] == 1 ? "接触边界·被裁断" : "完整",
                    pct(largest, total), second * pxArea,
                    second > 0 ? (double) largest / second : Double.NaN,
                    blocks.get(blocks.size() / 2)[0] * pxArea));
            StringBuilder top = new StringBuilder("[陆块前5] ");
            for (int k = 0; k < Math.min(5, blocks.size()); k++) {
                if (k > 0) top.append("  ");
                top.append(String.format(Locale.ROOT, "%.1f万格²%s",
                        blocks.get(k)[0] * pxArea / 10_000.0,
                        blocks.get(k)[1] == 1 ? "·裁" : ""));
            }
            out.append(top).append('\n');
        }
    }

    private static void heightLines(Grid g, HeightProfile profile, StringBuilder out) {
        out.append("[Y 分位·陆地] ").append(heightLine("全体", g, 0)).append('\n');
        out.append("               ").append(heightLine("带内", g, 1)).append('\n');
        out.append("               ").append(heightLine("带外", g, 2)).append('\n');
        int flatTop = 0;
        int land = 0;
        for (int j = 0; j < g.n(); j++) {
            for (int i = 0; i < g.n(); i++) {
                if (!g.land(i, j)) continue;
                land++;
                if (g.y()[j][i] >= profile.surfaceMaxY() - 5.0) flatTop++;
            }
        }
        out.append(String.format(Locale.ROOT, "[平顶] 陆地中 Y ≥ %.0f 的占比 %.3f%%%n",
                profile.surfaceMaxY() - 5.0, pct(flatTop, land)));
    }

    private static String typeLine(long[] counts, long all) {
        StringBuilder sb = new StringBuilder();
        for (TerrainClass t : TerrainClass.values()) {
            long c = counts[t.ordinal()];
            if (c == 0) continue;
            if (sb.length() > 0) sb.append("  ");
            sb.append(String.format(Locale.ROOT, "%s %.2f%%", t, pct(c, all)));
        }
        return sb.length() == 0 ? "（无）" : sb.toString();
    }

    private static void typeLines(Grid g, StringBuilder out) {
        long[] inTypes = new long[TerrainClass.COUNT];
        long[] outTypes = new long[TerrainClass.COUNT];
        double inMountain = 0, outMountain = 0;
        long inBelt = 0, outBelt = 0;
        long outMountainDominant = 0;
        for (int j = 0; j < g.n(); j++) {
            for (int i = 0; i < g.n(); i++) {
                if (!g.land(i, j)) continue;
                if (g.inBelt(i, j)) {
                    inTypes[g.type()[j][i]]++;
                    inMountain += g.mountainW()[j][i];
                    inBelt++;
                } else {
                    outTypes[g.type()[j][i]]++;
                    outMountain += g.mountainW()[j][i];
                    outBelt++;
                    if (g.type()[j][i] == TerrainClass.MOUNTAINS.ordinal()) outMountainDominant++;
                }
            }
        }
        out.append("[主导类型·带内] ").append(typeLine(inTypes, inBelt)).append('\n');
        out.append("[主导类型·带外] ").append(typeLine(outTypes, outBelt)).append('\n');
        double inM = inBelt > 0 ? inMountain / inBelt : 0.0;
        double outM = outBelt > 0 ? outMountain / outBelt : 0.0;
        out.append(String.format(Locale.ROOT,
                "[山地权重均值] 带内 %.4f / 带外 %.4f  比值 %.2f   带外主导为山地 %.2f%%%n",
                inM, outM, outM > 1e-9 ? inM / outM : Double.POSITIVE_INFINITY,
                pct(outMountainDominant, outBelt)));
    }

    private static void slopeLine(Grid g, double blocksPerPx, StringBuilder out) {
        int n = g.n();
        double[] slopes = new double[n * n];
        int count = 0;
        for (int j = 1; j < n - 1; j++) {
            for (int i = 1; i < n - 1; i++) {
                if (!g.land(i, j) || !g.land(i + 1, j) || !g.land(i - 1, j)
                        || !g.land(i, j + 1) || !g.land(i, j - 1)) continue;
                double gx = (g.y()[j][i + 1] - g.y()[j][i - 1]) / (2.0 * blocksPerPx);
                double gy = (g.y()[j + 1][i] - g.y()[j - 1][i]) / (2.0 * blocksPerPx);
                slopes[count++] = Math.toDegrees(Math.atan(Math.hypot(gx, gy)));
            }
        }
        if (count == 0) return;
        Arrays.sort(slopes, 0, count);
        double mean = 0;
        long over45 = 0, over60 = 0;
        for (int k = 0; k < count; k++) {
            mean += slopes[k];
            if (slopes[k] > 45.0) over45++;
            if (slopes[k] > 60.0) over60++;
        }
        mean /= count;
        out.append(String.format(Locale.ROOT,
                "[坡度·陆地] 平均 %.1f°  中位 %.1f°  P95 %.1f°  >45° %.2f%%  >60° %.2f%%（分辨率 %.1f blocks/px）%n",
                mean, quantile(slopes, count, 0.50), quantile(slopes, count, 0.95),
                pct(over45, count), pct(over60, count), blocksPerPx));
    }

    // ============================================================ 出图

    private static void writeImages(Options o, Grid g, double horizontalScale, StringBuilder out,
                                    boolean contractOk) throws Exception {
        Path dir = OUT_ROOT.resolve(o.tag());
        Files.createDirectories(dir);
        double blocksPerPx = o.wuPerPx() * horizontalScale;
        ImageIO.write(heightImage(g, blocksPerPx, o), "png", dir.resolve("height.png").toFile());
        ImageIO.write(typeImage(g, o), "png", dir.resolve("types.png").toFile());
        ImageIO.write(layoutImage(g), "png", dir.resolve("layout.png").toFile());
        ImageIO.write(roughImage(g), "png", dir.resolve("rough.png").toFile());
        ImageIO.write(hImage(g), "png", dir.resolve("h.png").toFile());
        out.append("[图片] ").append(dir.toAbsolutePath().normalize()).append('\n');
        out.append(contractOk ? "PASS：高度契约成立（其余为观感指标，请看图）"
                : "FAIL：自然地表越出 profile 边界").append('\n');
    }

    private static final double[] LAND_STOPS = {0.0, 0.12, 0.30, 0.50, 0.70, 0.85, 1.0};
    private static final int[] LAND_COLORS = {0x4C8B3F, 0x9DB55A, 0xC9B77A, 0xA98D6B, 0x8C8C8C,
            0xE2E2E2, 0xFFFFFF};

    /** 世界 Y → 颜色（海：按深度；陆：63 → 395 分层设色）。 */
    static int colorY(double v) {
        if (v < 63.0) {
            double t = Math.max(0.0, Math.min(1.0, (63.0 - v) / 43.0));
            return lerpColor(0xB8DDE8, 0x0B2A4A, Math.pow(t, 0.6));
        }
        double t = Math.max(0.0, Math.min(1.0, (v - 63.0) / 332.0));
        for (int k = 1; k < LAND_STOPS.length; k++) {
            if (t <= LAND_STOPS[k]) {
                double u = (t - LAND_STOPS[k - 1]) / (LAND_STOPS[k] - LAND_STOPS[k - 1]);
                return lerpColor(LAND_COLORS[k - 1], LAND_COLORS[k], u);
            }
        }
        return 0xFFFFFF;
    }

    private static BufferedImage heightImage(Grid g, double blocksPerPx, Options o) {
        int n = g.n();
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) img.setRGB(i, j, colorY(g.y()[j][i]));
        }
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                int j0 = Math.max(0, j - 1), j1 = Math.min(n - 1, j + 1);
                double gx = (g.y()[j][i1] - g.y()[j][i0]) / Math.max(1.0e-9, (i1 - i0) * blocksPerPx);
                double gy = (g.y()[j1][i] - g.y()[j0][i]) / Math.max(1.0e-9, (j1 - j0) * blocksPerPx);
                double nx = -gx * VERTICAL_EXAGGERATION;
                double ny = -gy * VERTICAL_EXAGGERATION;
                double len = Math.sqrt(nx * nx + ny * ny + 1.0);
                double dd = (nx * LIGHT_X + ny * LIGHT_Y + LIGHT_Z) / len;
                double sh = 0.55 + 0.45 * dd;   // 无 clamp：避免“明暗终止线”伪影
                int c = img.getRGB(i, j);
                int r = Math.min(255, (int) (((c >> 16) & 0xFF) * sh));
                int gg = Math.min(255, (int) (((c >> 8) & 0xFF) * sh));
                int b = Math.min(255, (int) ((c & 0xFF) * sh));
                img.setRGB(i, j, (r << 16) | (gg << 8) | b);
            }
        }
        drawLabel(img, String.format(Locale.ROOT, "BASE B | %s | %s | %.0f wu | %.0f blocks/px",
                o.profile().id(), o.tag(), 2.0 * o.radius(), blocksPerPx));
        return img;
    }

    private static BufferedImage typeImage(Grid g, Options o) {
        int n = g.n();
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        boolean[][] belt = new boolean[n][n];
        boolean[][] rift = new boolean[n][n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                img.setRGB(i, j, typeColor(g.type()[j][i], g.e()[j][i]));
                belt[j][i] = Math.max(g.oro()[j][i], g.col()[j][i]) >= BELT_GATE;
                rift[j][i] = g.rif()[j][i] >= BELT_GATE;
            }
        }
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                if (edge(belt, i, j, n)) img.setRGB(i, j, 0x101010);
                else if (edge(rift, i, j, n)) img.setRGB(i, j, 0xFFFFFF);
            }
        }
        drawLabel(img, "TYPES | belt outline: black = orogen/collision, white = rift");
        return img;
    }

    private static BufferedImage layoutImage(Grid g) {
        int n = g.n();
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int c = g.land(i, j) ? 0x2A2A24 : 0x101820;
                c = addTint(c, 0x66DD66, g.oro()[j][i]);
                c = addTint(c, 0xFFC400, g.col()[j][i]);
                c = addTint(c, 0xFF7043, g.rif()[j][i]);
                img.setRGB(i, j, c);
            }
        }
        return img;
    }

    /** 局部起伏强度 {@code |Y − 5×5 均值|}（放大显示），用于定位「纹理边界」。 */
    private static BufferedImage roughImage(Grid g) {
        int n = g.n();
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double sum = 0.0;
                int count = 0;
                for (int dj = -2; dj <= 2; dj++) {
                    for (int di = -2; di <= 2; di++) {
                        int x = i + di, y = j + dj;
                        if (x < 0 || y < 0 || x >= n || y >= n) continue;
                        sum += g.y()[y][x];
                        count++;
                    }
                }
                double v = Math.abs(g.y()[j][i] - sum / count) * 32.0;
                int k = (int) Math.max(0.0, Math.min(255.0, v));
                img.setRGB(i, j, (k << 16) | (k << 8) | k);
            }
        }
        drawLabel(img, "ROUGHNESS |Y - 5x5 mean| x32 (white = rough)");
        return img;
    }

    /** Morph 覆盖高度 h（0..0.6 → 黑..白）。 */
    private static BufferedImage hImage(Grid g) {
        int n = g.n();
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double v = g.h()[j][i] / 0.6 * 255.0;
                int k = (int) Math.max(0.0, Math.min(255.0, v));
                img.setRGB(i, j, (k << 16) | (k << 8) | k);
            }
        }
        drawLabel(img, "Morph coveredHeight h (black 0, white 0.6)");
        return img;
    }

    /** 在底色上按强度叠加一种色调（strength 0..1）。 */
    private static int addTint(int rgb, int tint, double strength) {
        double s = Math.max(0.0, Math.min(1.0, strength)) * 0.85;
        int r = Math.min(255, (int) (((rgb >> 16) & 0xFF) + s * ((tint >> 16) & 0xFF)));
        int g = Math.min(255, (int) (((rgb >> 8) & 0xFF) + s * ((tint >> 8) & 0xFF)));
        int b = Math.min(255, (int) ((rgb & 0xFF) + s * (tint & 0xFF)));
        return (r << 16) | (g << 8) | b;
    }

    private static boolean edge(boolean[][] mask, int i, int j, int n) {
        if (!mask[j][i]) return false;
        if (i > 0 && !mask[j][i - 1]) return true;
        if (i < n - 1 && !mask[j][i + 1]) return true;
        if (j > 0 && !mask[j - 1][i]) return true;
        return j < n - 1 && !mask[j + 1][i];
    }

    private static int typeColor(int type, double e) {
        TerrainClass t = TerrainClass.byId(type);
        if (e <= 0.0) {
            return switch (t) {
                case DEEP_OCEAN -> 0x1F5F8F;
                case CONTINENTAL_SHELF -> 0x6FB3CF;
                case SUBMARINE_RIDGE, SEAMOUNT -> 0x4E8FAE;
                default -> 0x3F86B0;
            };
        }
        return switch (t) {
            case PLAIN -> 0x8FD16B;
            case HILLS -> 0xD9C85A;
            case PLATEAU -> 0xE39A4C;
            case MOUNTAINS -> 0x9B6A43;
            case PEAK -> 0x7A4B2E;
            case BASIN -> 0xB7A27A;
            case SNOW -> 0xEEF2F5;
            case VOLCANO -> 0xC0392B;
            case VOLCANIC_FIELD -> 0x8E2A20;
            case BEACH -> 0xE6D9A8;
            case LAKE, RIVER -> 0x4FC3E8;
            default -> 0x777777;
        };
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

    private static void drawLabel(BufferedImage img, String text) {
        java.awt.Graphics2D g = img.createGraphics();
        int size = Math.min(15, Math.max(10, img.getWidth() / 48));
        g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, size));
        int y = size + 6;
        g.setColor(new java.awt.Color(0, 0, 0, 150));
        g.fillRect(4, 4, g.getFontMetrics().stringWidth(text) + 10, size + 8);
        g.setColor(java.awt.Color.WHITE);
        g.drawString(text, 9, y);
        g.dispose();
    }
}
