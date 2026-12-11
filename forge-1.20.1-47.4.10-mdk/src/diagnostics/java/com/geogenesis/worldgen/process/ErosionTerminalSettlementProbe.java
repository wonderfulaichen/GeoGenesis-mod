package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * W0.5 终止余沙结算 A/B：同一 tile 分别以「丢弃」（现状）与「就地沉积」构建，
 * 比较高度差、质量闭合与局部尖峰。只读诊断，不改生产默认。
 *
 * <p>用法：{@code gradlew runErosionTerminalSettlementProbe -PprobeArgs="sizeWu cx cz [profile] [tag]"}。
 * 输出固定为 {@code build/erosion-terminal/<tag>/}。</p>
 */
public final class ErosionTerminalSettlementProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private record TileStat(int x, int z, int changed, double maxAbsE, double maxAbsBlocks,
                            double meanAbsBlocks, double sumE) {}

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int size = a.length >= 1 ? Integer.parseInt(a[0]) : 144;
        double cx = a.length >= 2 ? Double.parseDouble(a[1]) : 45000;
        double cz = a.length >= 3 ? Double.parseDouble(a[2]) : -4100;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 5 ? a[4]
                : "size" + size + "-" + (int) cx + "-" + (int) cz);
        HeightProfile profile = HeightProfile.fromId(profileId);

        List<String> failures = new ArrayList<>();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            // 固定目录：外部参数只写入 run.txt 内容，绝不拼进路径（静态扫描要求）。
            File out = ProbePaths.outputDir("build/erosion-terminal");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            run(ctx, out, size, cx, cz, profileId, failures);
        }
        if (!failures.isEmpty()) {
            System.out.println("W0.5 TERMINAL FAIL: " + failures);
            System.exit(1);
        }
        System.out.println("W0.5 TERMINAL PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "w0.5-terminal-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:w0.5", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, File out, int size, double cx, double cz,
                            String profile, List<String> failures) throws IOException {
        int ax0 = Math.floorDiv((int) Math.floor(cx - size / 2.0), 48) * 48;
        int az0 = Math.floorDiv((int) Math.floor(cz - size / 2.0), 48) * 48;
        int n = Math.max(1, (int) Math.ceil(size / 48.0));
        int px = 48 * n;
        BufferedImage img = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        double[][] hOff = new double[px][px];
        double[][] hOn = new double[px][px];
        double seaY = ctx.height(0);
        List<TileStat> stats = new ArrayList<>();
        StringBuilder csv = new StringBuilder(
                "ownerX,ownerZ,changed,maxAbsE,maxAbsBlocks,meanAbsBlocks,sumE,depositedE,closure\n");
        double totalDeposited = 0, totalMassDiff = 0, totalSumE = 0, totalClosureOn = 0;
        double totalErodedOff = 0, totalErodedOn = 0, totalTerminalOff = 0, totalTerminalOn = 0;
        double totalBoundaryOff = 0, totalBoundaryOn = 0;
        int totalChanged = 0, totalCells = 0;
        double globalMaxBlocks = 0, globalDepositMaxE = 0;

        for (int oz = 0; oz < n; oz++) for (int ox = 0; ox < n; ox++) {
            TileGeometry.Owner owner = new TileGeometry.Owner(ax0 + ox * 48, az0 + oz * 48);
            ErosionLedger offL = new ErosionLedger();
            ErosionLedger onL = new ErosionLedger();
            ParticleTile off = ParticleTile.build(ctx, owner, () -> false, "w05=off", null, offL, false);
            ParticleTile on = ParticleTile.build(ctx, owner, () -> false, "w05=on", null, onL, true);

            int changed = 0;
            double maxAbsE = 0, maxAbsBlocks = 0, sumBlocks = 0, sumE = 0;
            for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
                int wx = owner.x() + i, wz = owner.z() + j;
                double e0 = off.at(wx, wz), e1 = on.at(wx, wz);
                double eB = ctx.baseE(wx, wz);
                int py = oz * 48 + j, pxx = ox * 48 + i;
                hOff[py][pxx] = ctx.height(eB + e0);
                hOn[py][pxx] = ctx.height(eB + e1);
                double d = e1 - e0;
                if (Math.abs(d) > 1e-9) {
                    changed++;
                    double db = ctx.height(e0 + d) - ctx.height(e0);
                    maxAbsE = Math.max(maxAbsE, Math.abs(d));
                    maxAbsBlocks = Math.max(maxAbsBlocks, Math.abs(db));
                    sumBlocks += db;
                    sumE += d;
                }
                img.setRGB(ox * 48 + i, oz * 48 + j, color(d, off.at(wx, wz)));
            }
            // 同一臂内部闭合：缓冲区和变化 = -笔刷净施加 + 终止沉积（cascade 邻域净变化 0）。
            double closureOn = (onL.sumPostDrops - onL.sumPre) + onL.brushNet - onL.terminalDeposited;
            double closureOff = (offL.sumPostDrops - offL.sumPre) + offL.brushNet;
            if (Math.abs(closureOn) > Math.max(0.05, onL.eroded() * 0.01)
                    || Math.abs(closureOff) > Math.max(0.05, offL.eroded() * 0.01)) {
                failures.add("mass closure at " + owner.x() + "," + owner.z()
                        + " on=" + closureOn + " off=" + closureOff);
            }
            double closure = closureOn;
            stats.add(new TileStat(owner.x(), owner.z(), changed, maxAbsE, maxAbsBlocks,
                    changed == 0 ? 0 : sumBlocks / changed, sumE));
            totalDeposited += onL.terminalDeposited;
            totalMassDiff += onL.sumPostDrops - offL.sumPostDrops;
            totalClosureOn += closureOn;
            totalErodedOff += offL.eroded();
            totalErodedOn += onL.eroded();
            totalTerminalOff += offL.terminalSed;
            totalTerminalOn += onL.terminalSed;
            totalBoundaryOff += offL.terminalBoundarySed;
            totalBoundaryOn += onL.terminalBoundarySed;
            totalSumE += sumE;
            totalChanged += changed;
            totalCells += 48 * 48;
            globalMaxBlocks = Math.max(globalMaxBlocks, maxAbsBlocks);
            globalDepositMaxE = Math.max(globalDepositMaxE, onL.terminalDepositMax);
            csv.append(owner.x()).append(',').append(owner.z()).append(',').append(changed).append(',')
                    .append(maxAbsE).append(',').append(maxAbsBlocks).append(',')
                    .append(changed == 0 ? 0 : sumBlocks / changed).append(',').append(sumE).append(',')
                    .append(onL.terminalDeposited).append(',').append(closure).append('\n');
        }
        ImageIO.write(img, "png", new File(out, "settlement-diff.png"));
        ImageIO.write(shade(hOff, seaY), "png", new File(out, "terrain-off.png"));
        ImageIO.write(shade(hOn, seaY), "png", new File(out, "terrain-on.png"));
        Files.writeString(out.toPath().resolve("per-tile.csv"), csv.toString());
        StringBuilder s = new StringBuilder();
        s.append("=== W0.5 terminal settlement A/B ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz)
                .append(" owners=").append(stats.size()).append('\n')
                .append(String.format(Locale.ROOT,
                        "deposited(interior)=%.6f  terminal off/on=%.6f/%.6f  boundaryOut off/on=%.6f/%.6f  discardedOn=%.6f%n",
                        totalDeposited, totalTerminalOff, totalTerminalOn,
                        totalBoundaryOff, totalBoundaryOn,
                        totalTerminalOn - totalDeposited))
                .append(String.format(Locale.ROOT,
                        "mapDelta(on-off)=%.6f  closureOn=%.6f  eroded off/on=%.6f/%.6f%n",
                        totalMassDiff, totalClosureOn, totalErodedOff, totalErodedOn))
                .append(String.format(Locale.ROOT,
                        "changedCells=%d/%d (%.1f%%)  sumE=%.6f  maxAbsBlocks=%.3f%n",
                        totalChanged, totalCells, 100.0 * totalChanged / Math.max(1, totalCells),
                        totalSumE, globalMaxBlocks))
                .append(String.format(Locale.ROOT,
                        "maxSingleCellDeposit=%.6fe (%.3f blocks at e=0.2)%n",
                        globalDepositMaxE, ctx.height(0.2 + globalDepositMaxE) - ctx.height(0.2)))
                .append("diff image: settlement-diff.png (final delta on-off; includes erosion feedback)\n");
        Files.writeString(out.toPath().resolve("summary.txt"), s.toString());
        System.out.print(s);
    }

    /** 简单 hillshade；海面下用蓝色，便于看出沉积是否改岸线。 */
    private static BufferedImage shade(double[][] h, double seaY) {
        int w = h[0].length, hgt = h.length;
        BufferedImage img = new BufferedImage(w, hgt, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < hgt; y++) for (int x = 0; x < w; x++) {
            double z = h[y][x];
            if (z <= seaY) {
                double t = Math.min(1.0, (seaY - z) / 80.0);
                int r = (int) (30 * (1 - t) + 8 * t);
                int g = (int) (70 * (1 - t) + 24 * t);
                int b = (int) (120 * (1 - t) + 60 * t);
                img.setRGB(x, y, (r << 16) | (g << 8) | b);
                continue;
            }
            double dx = (h[y][Math.min(w - 1, x + 1)] - h[y][Math.max(0, x - 1)]) * 0.5;
            double dy = (h[Math.min(hgt - 1, y + 1)][x] - h[Math.max(0, y - 1)][x]) * 0.5;
            double nx = -dx, ny = -dy, nz = 1.0;
            double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
            double dot = (nx * -0.55 + ny * -0.55 + nz * 0.63) / len;
            int v = (int) (255 * (0.35 + 0.65 * Math.max(0, dot)));
            img.setRGB(x, y, (v << 16) | (v << 8) | v);
        }
        return img;
    }

    private static int color(double d, double baseE) {
        if (Math.abs(d) < 1e-9) {
            int g = 128;
            return (g << 16) | (g << 8) | g;
        }
        double t = Math.min(1.0, Math.abs(d) / 0.02);
        int v = (int) (255 * t);
        if (d > 0) return (v << 16) | (v << 8) | v;            // 沉积：白
        if (baseE <= 0) return (v << 16) | (0 << 8) | 0;        // 水下负差：红
        return (v << 16) | (v << 8) | 0;                        // 陆上负差：黄
    }
}
