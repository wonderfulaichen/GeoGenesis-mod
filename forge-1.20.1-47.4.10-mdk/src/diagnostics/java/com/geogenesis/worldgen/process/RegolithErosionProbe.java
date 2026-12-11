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
 * S2.2 A/B：同一 tile，regolith 侵蚀关/开两臂，比较侵蚀量、风化层供给、高度差与闭合。
 * 只读诊断，不改生产默认。
 *
 * <p>用法：{@code gradlew runRegolithErosionProbe -PprobeArgs="sizeWu cx cz [profile] [tag]"}；
 * 输出固定目录 {@code build/regolith-erosion/}。</p>
 */
public final class RegolithErosionProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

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
            File out = ProbePaths.outputDir("build/regolith-erosion");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            run(ctx, out, size, cx, cz, profileId, failures);
        }
        if (!failures.isEmpty()) {
            System.out.println("S2.2 REGOLITH FAIL: " + failures);
            System.exit(1);
        }
        System.out.println("S2.2 REGOLITH PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "s22-regolith-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:s22", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, File out, int size, double cx, double cz,
                            String profile, List<String> failures) throws IOException {
        int ax0 = Math.floorDiv((int) Math.floor(cx - size / 2.0), 48) * 48;
        int az0 = Math.floorDiv((int) Math.floor(cz - size / 2.0), 48) * 48;
        int n = Math.max(1, (int) Math.ceil(size / 48.0));
        int px = 48 * n;
        BufferedImage diff = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        double[][] hOff = new double[px][px];
        double[][] hOn = new double[px][px];
        double seaY = ctx.height(0);

        double erodedOff = 0, erodedOn = 0, regolith = 0, mapDelta = 0;
        double[] regByScale = new double[4];
        int changed = 0, cells = 0;
        double maxBlocks = 0;

        for (int oz = 0; oz < n; oz++) for (int ox = 0; ox < n; ox++) {
            TileGeometry.Owner owner = new TileGeometry.Owner(ax0 + ox * 48, az0 + oz * 48);
            ErosionLedger offL = new ErosionLedger();
            ErosionLedger onL = new ErosionLedger();
            ParticleTile off = ParticleTile.build(ctx, owner, () -> false, "s22=off",
                    null, offL, false, false);
            ParticleTile on = ParticleTile.build(ctx, owner, () -> false, "s22=on",
                    null, onL, false, true);

            for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
                int wx = owner.x() + i, wz = owner.z() + j;
                double e0 = off.at(wx, wz), e1 = on.at(wx, wz);
                double eB = ctx.baseE(wx, wz);
                int py = oz * 48 + j, pxx = ox * 48 + i;
                hOff[py][pxx] = ctx.height(eB + e0);
                hOn[py][pxx] = ctx.height(eB + e1);
                double d = e1 - e0;
                int pyy = oz * 48 + j, pxx2 = ox * 48 + i;
                diff.setRGB(pxx2, pyy, color(d, eB));
                if (Math.abs(d) > 1e-9) {
                    changed++;
                    maxBlocks = Math.max(maxBlocks, Math.abs(ctx.height(eB + d) - ctx.height(eB)));
                }
                cells++;
            }
            double closure = (onL.sumPostDrops - onL.sumPre) + onL.brushNet - onL.terminalDeposited;
            if (Math.abs(closure) > Math.max(0.05, onL.eroded() * 0.01)) {
                failures.add("closure at " + owner.x() + "," + owner.z() + " = " + closure);
            }
            erodedOff += offL.eroded();
            erodedOn += onL.eroded();
            regolith += onL.regolithEroded;
            for (int k = 0; k < 4; k++) regByScale[k] += onL.regolithErodedByScale[k];
            mapDelta += onL.sumPostDrops - offL.sumPostDrops;
        }

        ImageIO.write(diff, "png", new File(out, "diff.png"));
        ImageIO.write(shade(hOff, seaY), "png", new File(out, "terrain-off.png"));
        ImageIO.write(shade(hOn, seaY), "png", new File(out, "terrain-on.png"));
        StringBuilder s = new StringBuilder();
        s.append("=== S2.2 regolith erosion A/B ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz)
                .append(" owners=").append(n * n).append('\n')
                .append(String.format(Locale.ROOT,
                        "eroded off/on=%.6f/%.6f (%+.2f%%)  regolithEroded=%.6f (%.2f%% of on)%n",
                        erodedOff, erodedOn, 100.0 * (erodedOn - erodedOff) / Math.max(1e-12, erodedOff),
                        regolith, 100.0 * regolith / Math.max(1e-12, erodedOn)))
                .append(String.format(Locale.ROOT,
                        "regolith by C/M/F/XS = %.6f / %.6f / %.6f / %.6f%n",
                        regByScale[0], regByScale[1], regByScale[2], regByScale[3]))
                .append(String.format(Locale.ROOT,
                        "changed cells=%d/%d (%.1f%%)  mapDelta=%.6f  maxAbsBlocks=%.3f%n",
                        changed, cells, 100.0 * changed / Math.max(1, cells), mapDelta, maxBlocks));
        Files.writeString(out.toPath().resolve("summary.txt"), s.toString());
        System.out.print(s);
    }

    private static int color(double d, double baseE) {
        if (Math.abs(d) < 1e-9) return (128 << 16) | (128 << 8) | 128;
        double t = Math.min(1.0, Math.abs(d) / 0.02);
        int v = (int) (255 * t);
        if (d > 0) return (v << 16) | (v << 8) | v;
        return baseE <= 0 ? ((v << 16) | 20) : ((v << 16) | (v << 8));
    }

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
}
