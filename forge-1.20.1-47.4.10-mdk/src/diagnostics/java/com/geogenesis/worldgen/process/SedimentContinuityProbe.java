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
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/**
 * S2.4 连续性 A/B 诊断：主侵蚀后 settle 尾段 0 vs {@link #SETTLE_STEPS}。
 * settle 段只沿流路沉降、不再侵蚀；只读生产路径，不改默认。
 * 输出 {@code build/sediment-continuity/}。
 */
public final class SedimentContinuityProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int SETTLE_STEPS = 20;
    private static final int SETTLE_MASK_ALL = 0xF;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int size = a.length >= 1 ? Integer.parseInt(a[0]) : 144;
        double cx = a.length >= 2 ? Double.parseDouble(a[1]) : 45000;
        double cz = a.length >= 3 ? Double.parseDouble(a[2]) : -4100;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 5 ? a[4]
                : "size" + size + "-" + (int) cx + "-" + (int) cz);
        int mask = a.length >= 6 ? Integer.parseInt(a[5]) : SETTLE_MASK_ALL;
        HeightProfile profile = HeightProfile.fromId(profileId);

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            File out = ProbePaths.outputDir("build/sediment-continuity");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            run(ctx, out, size, cx, cz, profileId, mask);
        }
        System.out.println("S2.4 SEDIMENT CONTINUITY DIAG PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "s24-continuity-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:s24-continuity", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, File out, int size, double cx, double cz,
                            String profile, int mask) throws IOException {
        int ax0 = Math.floorDiv((int) Math.floor(cx - size / 2.0), 48) * 48;
        int az0 = Math.floorDiv((int) Math.floor(cz - size / 2.0), 48) * 48;
        int n = Math.max(1, (int) Math.ceil(size / 48.0));
        int px = 48 * n;

        double[][] baseH = new double[px][px];
        for (int z = 0; z < px; z++) for (int x = 0; x < px; x++) {
            baseH[z][x] = ctx.height(ctx.baseE(ax0 + x, az0 + z));
        }
        double[][] deltaOff = assemble(ctx, ax0, az0, n, px, 0, mask);
        double[][] deltaOn = assemble(ctx, ax0, az0, n, px, SETTLE_STEPS, mask);
        double[][] hOff = height(ctx, ax0, az0, px, deltaOff);
        double[][] hOn = height(ctx, ax0, az0, px, deltaOn);

        Stats off = stats(deltaOff);
        Stats on = stats(deltaOn);
        Seam seam0 = seam(ctx, ax0, az0, 0, mask);
        Seam seam20 = seam(ctx, ax0, az0, SETTLE_STEPS, mask);
        double changed = 0, maxDiff = 0, sumDiff = 0;
        int changedCells = 0;
        for (int z = 0; z < px; z++) for (int x = 0; x < px; x++) {
            double d = Math.abs(deltaOn[z][x] - deltaOff[z][x]);
            if (d > 1e-9) {
                changedCells++;
                changed += d;
                maxDiff = Math.max(maxDiff, d);
                sumDiff += d;
            }
        }

        ImageIO.write(terrainImage(baseH, px), "png", new File(out, "terrain-before.png"));
        ImageIO.write(terrainImage(hOff, px), "png", new File(out, "terrain-off.png"));
        ImageIO.write(terrainImage(hOn, px), "png", new File(out, "terrain-on.png"));
        ImageIO.write(diffImage(baseH, hOff, px, 2.0), "png", new File(out, "height-diff-off.png"));
        ImageIO.write(diffImage(baseH, hOn, px, 2.0), "png", new File(out, "height-diff-on.png"));
        ImageIO.write(diffImage(hOff, hOn, px, 2.0), "png", new File(out, "height-diff-continuity.png"));
        ImageIO.write(deltaImage(deltaOff, px), "png", new File(out, "delta-off.png"));
        ImageIO.write(deltaImage(deltaOn, px), "png", new File(out, "delta-on.png"));

        String shaOff = sha(deltaOff);
        String shaOn = sha(deltaOn);
        StringBuilder sb = new StringBuilder();
        sb.append("=== S2.4 sediment continuity A/B (diagnostic) ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz)
                .append(" owners=").append(n * n).append('\n')
                .append("settleSteps=0 vs ").append(SETTLE_STEPS)
                .append(" mask=0x").append(Integer.toHexString(mask)).append('\n')
                .append("settle=0: ").append(off).append(" sha=").append(shaOff).append('\n')
                .append("settle=").append(SETTLE_STEPS).append(": ").append(on)
                .append(" sha=").append(shaOn).append('\n')
                .append("seam0: ").append(seam0).append('\n')
                .append("seam20: ").append(seam20).append('\n')
                .append(String.format(Locale.ROOT,
                        "changedCells=%d meanAbsDiff=%.6f maxAbsDiff=%.6f sumAbsDiff=%.6f%n",
                        changedCells, sumDiff / Math.max(1, changedCells), maxDiff, changed))
                .append("note: negative delta=erosion, positive=deposition (e units)\n")
                .append("images: terrain-before/off/on, height-diff-off/on/continuity, delta-off/on\n");
        Files.writeString(out.toPath().resolve("summary.txt"), sb.toString());
        System.out.print(sb);
    }

    private static double[][] assemble(ProcessContext ctx, int ax0, int az0, int n, int px,
                                       int settleSteps, int mask) {
        double[][] delta = new double[px][px];
        for (int oz = 0; oz < n; oz++) for (int ox = 0; ox < n; ox++) {
            TileGeometry.Owner owner = new TileGeometry.Owner(ax0 + ox * 48, az0 + oz * 48);
            ParticleTile tile = buildTile(ctx, owner, settleSteps, mask);
            for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
                int wx = owner.x() + i, wz = owner.z() + j;
                delta[oz * 48 + j][ox * 48 + i] = tile.at(wx, wz);
            }
        }
        return delta;
    }

    private static ParticleTile buildTile(ProcessContext ctx, TileGeometry.Owner owner,
                                          int settleSteps, int mask) {
        return ParticleTile.build(ctx, owner, () -> false,
                "s24-settle=" + settleSteps + ";mask=" + mask,
                null, null, ProcessContext.TERMINAL_DEPOSIT_DEFAULT,
                ProcessContext.REGOLITH_EROSION_DEFAULT, false, false, settleSteps, mask);
    }

    /**
     * 流式无缝检查：同一 owner 重复构建应逐位相同；相邻 owner 的 extraction 与
     * owner 输出在重叠带应一致（差异只允许浮点 epsilon）。
     */
    private static Seam seam(ProcessContext ctx, int ax0, int az0, int settleSteps, int mask) {
        TileGeometry.Owner a = new TileGeometry.Owner(ax0, az0);
        TileGeometry.Owner b = new TileGeometry.Owner(ax0 + 48, az0);
        ParticleTile ta = buildTile(ctx, a, settleSteps, mask);
        ParticleTile tb = buildTile(ctx, b, settleSteps, mask);
        ParticleTile ta2 = buildTile(ctx, a, settleSteps, mask);
        double repeatMax = 0;
        int repeatMismatch = 0;
        for (int z = az0; z < az0 + 48; z++) for (int x = ax0; x < ax0 + 48; x++) {
            double diff = Math.abs(ta.at(x, z) - ta2.at(x, z));
            if (diff > 1e-7) repeatMismatch++;
            repeatMax = Math.max(repeatMax, diff);
        }
        double seamMax = 0;
        int seamMismatch = 0;
        for (int z = az0; z < az0 + 48; z++) {
            for (int x = ax0 + 8; x < ax0 + 48; x++) {
                double diff = Math.abs(ta.at(x, z) - tb.at(x, z));
                if (diff > 1e-7) seamMismatch++;
                seamMax = Math.max(seamMax, diff);
            }
            for (int x = ax0 + 48; x < ax0 + 88; x++) {
                double diff = Math.abs(ta.at(x, z) - tb.at(x, z));
                if (diff > 1e-7) seamMismatch++;
                seamMax = Math.max(seamMax, diff);
            }
        }
        return new Seam(repeatMismatch, repeatMax, seamMismatch, seamMax);
    }

    private record Seam(int repeatMismatch, double repeatMax,
                        int seamMismatch, double seamMax) {
        @Override public String toString() {
            return String.format(Locale.ROOT,
                    "repeatMismatch=%d repeatMax=%.6g seamMismatch=%d seamMax=%.6g",
                    repeatMismatch, repeatMax, seamMismatch, seamMax);
        }
    }

    private static double[][] height(ProcessContext ctx, int ax0, int az0, int px,
                                     double[][] delta) {
        double[][] h = new double[px][px];
        for (int z = 0; z < px; z++) for (int x = 0; x < px; x++) {
            h[z][x] = ctx.height(ctx.baseE(ax0 + x, az0 + z) + delta[z][x]);
        }
        return h;
    }

    private record Stats(double erosion, double deposition, double net, int erosionCells,
                         int depositionCells, double maxPos, double minNeg) {
        @Override public String toString() {
            return String.format(Locale.ROOT,
                    "erosion=%.6f deposition=%.6f net=%.6f cells(-/+)=%d/%d maxPos=%.6f minNeg=%.6f",
                    erosion, deposition, net, erosionCells, depositionCells, maxPos, minNeg);
        }
    }

    private static Stats stats(double[][] delta) {
        double neg = 0, pos = 0, net = 0, maxPos = 0, minNeg = 0;
        int negCells = 0, posCells = 0;
        for (double[] row : delta) for (double d : row) {
            net += d;
            if (d < 0) {
                neg += -d; negCells++;
                minNeg = Math.min(minNeg, d);
            } else if (d > 0) {
                pos += d; posCells++;
                maxPos = Math.max(maxPos, d);
            }
        }
        return new Stats(neg, pos, net, negCells, posCells, maxPos, minNeg);
    }

    private static String sha(double[][] delta) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (double[] row : delta) for (double d : row) {
                md.update((byte) Float.floatToRawIntBits((float) d));
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable", e);
        }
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

    private static BufferedImage diffImage(double[][] before, double[][] after, int n, double scale) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double dh = after[y][x] - before[y][x];
            if (Math.abs(dh) < 1e-9) { img.setRGB(x, y, (128 << 16) | (128 << 8) | 128); continue; }
            double t = Math.min(1.0, Math.abs(dh) / scale);
            int v = (int) (255 * t);
            img.setRGB(x, y, dh > 0 ? ((v << 16) | (20 << 8) | 20)
                    : ((20 << 16) | (20 << 8) | v));
        }
        return img;
    }

    private static BufferedImage deltaImage(double[][] delta, int n) {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double d = delta[y][x];
            if (Math.abs(d) < 1e-9) { img.setRGB(x, y, (128 << 16) | (128 << 8) | 128); continue; }
            double t = Math.min(1.0, Math.abs(d) / 0.02);
            int v = (int) (255 * t);
            img.setRGB(x, y, d > 0 ? ((v << 16) | (20 << 8) | 20)
                    : ((20 << 16) | (20 << 8) | v));
        }
        return img;
    }
}
