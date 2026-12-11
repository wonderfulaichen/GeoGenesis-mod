package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;

/**
 * S2.4b 诊断：有界局部下坡级联的“提议沉积图”。只读，不改高度。
 *
 * <p>每格 supply 沿最陡下降最多 {@link #STEPS} 步；坡度跌破阈值按比例沉积，
 * 遇洼地多沉积，N 步内找不到汇则记 outflux。计算只依赖 N 格邻域，
 * 符合无限世界/流式；窗口边缘不沉积，避免 tile 边堆沙。</p>
 *
 * <p>用法：{@code gradlew runSupplyCascadeProbe -PprobeArgs="sizeWu cx cz [profile] [tag]"}；
 * 输出固定目录 {@code build/supply-cascade/}。</p>
 */
public final class SupplyCascadeProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int STEPS = 24;
    /** 源到沉积点的累计下降门槛（格）；强制供给先下山，避免平台边缘堆沙。 */
    private static final double DROP_MIN = 12.0;
    /** 坡折阈值（块/wu）；0.35 ≈ 10°。 */
    private static final double SLOPE_BREAK = 0.35;
    /** 来向“陡”阈值：只有从陡坡进入缓坡才算坡折扇，平顶不算。 */
    private static final double SLOPE_STEEP = 0.80;
    /**
     * 汇流门控：只有 dis 达到该值（谷底/沟道）才允许沉积。首轮实测供给格
     * p50/p90/p95=1.50/4.95/9.20；0.75 形同虚设，取 p90≈5.0 只留强汇聚。
     */
    private static final double DIS_MIN = 5.0;
    /** 坡折处每次沉积比例 / 洼地处一次沉积比例（游戏观感参数，非现实产沙率）。 */
    private static final double DEPOSIT_AT_BREAK = 0.35;
    private static final double DEPOSIT_AT_SINK = 0.70;
    /** 下山后沿高汇聚路径的逐步薄沉积比例（观感参数）。 */
    private static final double DEPOSIT_PER_STEP = 0.12;
    /** 沉积铺开半径（格）；避免单格尖塔，观感优先。 */
    private static final int DEPOSIT_RADIUS = 6;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int size = a.length >= 1 ? Integer.parseInt(a[0]) : 144;
        double cx = a.length >= 2 ? Double.parseDouble(a[1]) : 45000;
        double cz = a.length >= 3 ? Double.parseDouble(a[2]) : -4100;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 5 ? a[4]
                : "size" + size + "-" + (int) cx + "-" + (int) cz);
        HeightProfile profile = HeightProfile.fromId(profileId);

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            File out = ProbePaths.outputDir("build/supply-cascade");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            run(ctx, out, size, cx, cz, profileId);
        }
        System.out.println("S2.4b SUPPLY CASCADE DIAG PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "s24-cascade-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:s24b", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, File out, int size, double cx, double cz,
                            String profile) throws IOException {
        int ax0 = Math.floorDiv((int) Math.floor(cx - size / 2.0), 48) * 48;
        int az0 = Math.floorDiv((int) Math.floor(cz - size / 2.0), 48) * 48;
        int n = Math.max(1, (int) Math.ceil(size / 48.0));
        int px = 48 * n;
        double[][] h = new double[px][px];
        double[][] supply = new double[px][px];
        double[][] dis = new double[px][px];
        double[][] eB = new double[px][px];
        double[][] delta = new double[px][px];

        for (int oz = 0; oz < n; oz++) for (int ox = 0; ox < n; ox++) {
            TileGeometry.Owner owner = new TileGeometry.Owner(ax0 + ox * 48, az0 + oz * 48);
            ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "s24b=supply",
                    null, null, false, true, true, true);
            for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
                int wx = owner.x() + i, wz = owner.z() + j;
                int py = oz * 48 + j, pxx = ox * 48 + i;
                double baseE = ctx.baseE(wx, wz);
                double d = tile.at(wx, wz);
                eB[py][pxx] = baseE;
                delta[py][pxx] = d;
                h[py][pxx] = ctx.height(baseE + d);
                supply[py][pxx] = tile.supplyAt(wx, wz);
                dis[py][pxx] = tile.dischargeAt(wx, wz);
            }
        }

        double[][] deposit = new double[px][px];
        double totalSupply = 0, deposited = 0, outflux = 0, maxCell = 0;
        int depositCells = 0, sinkCells = 0, breakCells = 0;
        for (int y = 0; y < px; y++) for (int x = 0; x < px; x++) {
            double rem = supply[y][x];
            if (rem <= 1e-9) continue;
            totalSupply += rem;
            double sourceH = h[y][x];
            int cx0 = x, cy0 = y;
            double prevSlope = slope(h, px, cx0, cy0);
            int steps = 0;
            while (steps++ < STEPS && rem > 1e-9) {
                double slope = slope(h, px, cx0, cy0);
                int bx = -1, by = -1;
                double best = h[cy0][cx0];
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int nx = cx0 + dx, ny = cy0 + dy;
                    if (nx < 0 || ny < 0 || nx >= px || ny >= px) continue;
                    if (h[ny][nx] < best - 1e-9) { best = h[ny][nx]; bx = nx; by = ny; }
                }
                boolean convergent = dis[cy0][cx0] >= DIS_MIN;
                boolean dropped = sourceH - h[cy0][cx0] >= DROP_MIN;
                if (bx < 0) {
                    // 只有真洼地、高汇聚且已下降足够高度才沉积；否则 outflux。
                    if (isEdge(cx0, cy0, px) || !isBowl(h, px, cx0, cy0)
                            || !convergent || !dropped) {
                        outflux += rem; rem = 0; break;
                    }
                    double take = rem * DEPOSIT_AT_SINK;
                    depositSpread(deposit, px, cx0, cy0, take);
                    rem -= take;
                    sinkCells++;
                    break;
                }
                if (convergent && dropped) {
                    double take = rem * DEPOSIT_PER_STEP;
                    depositSpread(deposit, px, cx0, cy0, take);
                    rem -= take;
                }
                if (convergent && dropped && prevSlope > SLOPE_STEEP && slope <= SLOPE_BREAK) {
                    double take = rem * DEPOSIT_AT_BREAK;
                    depositSpread(deposit, px, cx0, cy0, take);
                    rem -= take;
                    breakCells++;
                }
                prevSlope = slope;
                cx0 = bx; cy0 = by;
            }
            if (rem > 1e-9) {
                double lastSlope = slope(h, px, cx0, cy0);
                boolean sink = !isEdge(cx0, cy0, px) && isBowl(h, px, cx0, cy0);
                boolean fan = !isEdge(cx0, cy0, px)
                        && prevSlope > SLOPE_STEEP && lastSlope <= SLOPE_BREAK;
                boolean convergent = dis[cy0][cx0] >= DIS_MIN;
                boolean dropped = sourceH - h[cy0][cx0] >= DROP_MIN;
                if ((sink || fan) && convergent && dropped) {
                    depositSpread(deposit, px, cx0, cy0, rem);
                    sinkCells++;
                } else {
                    outflux += rem;
                }
            }
        }
        for (int y = 0; y < px; y++) for (int x = 0; x < px; x++) {
            if (deposit[y][x] > 1e-9) { depositCells++; maxCell = Math.max(maxCell, deposit[y][x]); deposited += deposit[y][x]; }
        }
        double[] disVals = new double[px * px];
        int disCount = 0;
        for (int y = 0; y < px; y++) for (int x = 0; x < px; x++) {
            if (supply[y][x] > 1e-9) disVals[disCount++] = dis[y][x];
        }
        Arrays.sort(disVals, 0, disCount);

        double[][] hAfter = new double[px][px];
        double maxHeightDelta = 0, sumHeightDelta = 0;
        int heightChanged = 0;
        for (int y = 0; y < px; y++) for (int x = 0; x < px; x++) {
            hAfter[y][x] = ctx.height(eB[y][x] + delta[y][x] + deposit[y][x]);
            double dh = hAfter[y][x] - h[y][x];
            if (Math.abs(dh) > 1e-9) {
                heightChanged++;
                maxHeightDelta = Math.max(maxHeightDelta, Math.abs(dh));
                sumHeightDelta += dh;
            }
        }

        ImageIO.write(depositImage(deposit, h, px, false), "png", new File(out, "deposit.png"));
        ImageIO.write(depositImage(deposit, h, px, true), "png", new File(out, "overlay.png"));
        ImageIO.write(terrainImage(h, px), "png", new File(out, "terrain-before.png"));
        ImageIO.write(terrainImage(hAfter, px), "png", new File(out, "terrain-after.png"));
        ImageIO.write(heightDiffImage(h, hAfter, px), "png", new File(out, "height-diff.png"));
        ImageIO.write(disImage(dis, h, px), "png", new File(out, "dis.png"));
        StringBuilder sb = new StringBuilder();
        sb.append("=== S2.4b bounded supply cascade (diagnostic) ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz)
                .append(" owners=").append(n * n).append('\n')
                .append(String.format(Locale.ROOT,
                        "steps=%d slopeBreak=%.2f depositBreak=%.2f depositSink=%.2f%n",
                        STEPS, SLOPE_BREAK, DEPOSIT_AT_BREAK, DEPOSIT_AT_SINK))
                .append(String.format(Locale.ROOT,
                        "supply=%.6f deposited=%.6f (%.1f%%) outflux=%.6f (%.1f%%)%n",
                        totalSupply, deposited, 100.0 * deposited / Math.max(1e-12, totalSupply),
                        outflux, 100.0 * outflux / Math.max(1e-12, totalSupply)))
                .append(String.format(Locale.ROOT,
                        "depositCells=%d maxCell=%.6f e breaks=%d sinks=%d%n",
                        depositCells, maxCell, breakCells, sinkCells))
                .append(String.format(Locale.ROOT,
                        "dis on supply p50/p90/p95 = %.3f / %.3f / %.3f  gate=%.2f%n",
                        disVals[Math.max(0, disCount / 2)], disVals[Math.max(0, (int) (disCount * 0.9))],
                        disVals[Math.max(0, (int) (disCount * 0.95))], DIS_MIN))
                .append(String.format(Locale.ROOT,
                        "heightChanged=%d maxHeightDelta=%.3f blocks meanDelta=%.3f%n",
                        heightChanged, maxHeightDelta,
                        sumHeightDelta / Math.max(1, heightChanged)))
                .append("images: deposit.png / overlay.png / dis.png / terrain-before.png / terrain-after.png / height-diff.png\n");
        Files.writeString(out.toPath().resolve("summary.txt"), sb.toString());
        System.out.print(sb);
    }

    /** 沉积铺开：半径 DEPOSIT_RADIUS 的圆内线性权重，避免单格尖塔。 */
    private static void depositSpread(double[][] d, int n, int x, int y, double amount) {
        if (amount <= 0) return;
        int r = DEPOSIT_RADIUS, r2 = r * r;
        double sum = 0;
        for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
            int nx = x + dx, ny = y + dy;
            if (nx < 0 || ny < 0 || nx >= n || ny >= n) continue;
            int d2 = dx * dx + dy * dy;
            if (d2 <= r2) sum += 1.0 - (double) d2 / r2;
        }
        if (sum <= 0) return;
        for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
            int nx = x + dx, ny = y + dy;
            if (nx < 0 || ny < 0 || nx >= n || ny >= n) continue;
            int d2 = dx * dx + dy * dy;
            if (d2 <= r2) d[ny][nx] += amount * (1.0 - (double) d2 / r2) / sum;
        }
    }

    private static double slope(double[][] h, int n, int x, int y) {
        double dx = (h[y][Math.min(n - 1, x + 1)] - h[y][Math.max(0, x - 1)]) * 0.5;
        double dz = (h[Math.min(n - 1, y + 1)][x] - h[Math.max(0, y - 1)][x]) * 0.5;
        return Math.hypot(dx, dz);
    }

    private static boolean isEdge(int x, int y, int n) {
        return x == 0 || y == 0 || x == n - 1 || y == n - 1;
    }

    /** 真洼地：8 邻无更低，且至少一个更高；平坦平台不算。 */
    private static boolean isBowl(double[][] h, int n, int x, int y) {
        boolean higher = false;
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dy == 0) continue;
            int nx = x + dx, ny = y + dy;
            if (nx < 0 || ny < 0 || nx >= n || ny >= n) continue;
            double dh = h[ny][nx] - h[y][x];
            if (dh < -1e-9) return false;
            if (dh > 1e-9) higher = true;
        }
        return higher;
    }

    private static BufferedImage terrainImage(double[][] h, int n) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double z = h[y][x];
            if (z <= 63.0) {
                double t = Math.min(1.0, (63.0 - z) / 80.0);
                img.setRGB(x, y, (((int) (30 * (1 - t) + 8 * t)) << 16)
                        | (((int) (70 * (1 - t) + 24 * t)) << 8)
                        | ((int) (120 * (1 - t) + 60 * t)));
                continue;
            }
            double dx = (h[y][Math.min(n - 1, x + 1)] - h[y][Math.max(0, x - 1)]) * 0.5;
            double dz = (h[Math.min(n - 1, y + 1)][x] - h[Math.max(0, y - 1)][x]) * 0.5;
            double nx = -dx, ny = -dz, nz = 1.0;
            double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
            double dot = (nx * -0.55 + ny * -0.55 + nz * 0.63) / len;
            int v = (int) (255 * (0.35 + 0.65 * Math.max(0, dot)));
            img.setRGB(x, y, (v << 16) | (v << 8) | v);
        }
        return img;
    }

    private static BufferedImage heightDiffImage(double[][] before, double[][] after, int n) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double dh = after[y][x] - before[y][x];
            if (Math.abs(dh) < 1e-9) { img.setRGB(x, y, (128 << 16) | (128 << 8) | 128); continue; }
            double t = Math.min(1.0, Math.abs(dh) / 2.0);
            int v = (int) (255 * t);
            img.setRGB(x, y, dh > 0 ? ((v << 16) | (20 << 8) | 20)
                    : ((20 << 16) | (20 << 8) | v));
        }
        return img;
    }

    private static BufferedImage disImage(double[][] dis, double[][] h, int n) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            if (h[y][x] <= 63.0) { img.setRGB(x, y, (20 << 16) | (50 << 8) | 90); continue; }
            double t = Math.min(1.0, dis[y][x] / 2.0);
            int r = (int) (255 * t), g = (int) (80 * t), b = (int) (80 * t);
            img.setRGB(x, y, (r << 16) | (g << 8) | b);
        }
        return img;
    }

    private static BufferedImage depositImage(double[][] deposit, double[][] h, int n, boolean overlay) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double z = h[y][x];
            int base;
            if (z <= 63.0) {
                base = (20 << 16) | (50 << 8) | 90;
            } else if (overlay) {
                double dx = (h[y][Math.min(n - 1, x + 1)] - h[y][Math.max(0, x - 1)]) * 0.5;
                double dz = (h[Math.min(n - 1, y + 1)][x] - h[Math.max(0, y - 1)][x]) * 0.5;
                double nx = -dx, ny = -dz, nz = 1.0;
                double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
                double dot = (nx * -0.55 + ny * -0.55 + nz * 0.63) / len;
                int v = (int) (255 * (0.35 + 0.65 * Math.max(0, dot)));
                base = (v << 16) | (v << 8) | v;
            } else {
                base = (20 << 16) | (20 << 8) | 20;
            }
            double t = Math.min(1.0, deposit[y][x] / 0.01);
            int r = (int) (255 * t);
            int g = (int) ((base >> 8) & 255);
            int b = (int) (base & 255);
            img.setRGB(x, y, (Math.min(255, r + (base >> 16 & 255)) << 16) | (g << 8) | b);
        }
        return img;
    }
}
