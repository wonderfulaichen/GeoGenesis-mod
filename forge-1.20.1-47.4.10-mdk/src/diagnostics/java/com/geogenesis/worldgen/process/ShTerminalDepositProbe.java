package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * SH 终止结算 A/B（诊断）：同一 B/P 起点，一条臂丢弃终止余沙（现状），
 * 一条臂按 SimpleHydrology 把余沙单格写回当前格。
 *
 * <p>这是 SH 统一粒子模型的关键机制，不是独立水文/显式沉积规划。
 * 只诊断，不接生产默认。</p>
 */
public final class ShTerminalDepositProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        int size = a.length >= 3 ? Integer.parseInt(a[2]) : 48;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        size = Math.max(16, Math.min(80, size));
        System.setProperty("java.awt.headless", "true");

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.fromId(profileId));
            int ox = Math.floorDiv(cx, 48) * 48 - (size - 48) / 2;
            int oz = Math.floorDiv(cz, 48) * 48 - (size - 48) / 2;
            TileGeometry.Owner owner = new TileGeometry.Owner(
                    Math.floorDiv(ox + 24, 48) * 48, Math.floorDiv(oz + 24, 48) * 48);
            ErosionLedger ledgerBase = new ErosionLedger();
            ErosionLedger ledgerSh = new ErosionLedger();
            ErosionLedger ledgerMode = new ErosionLedger();
            ErosionLedger ledgerP3 = new ErosionLedger();
            ParticleTile base = ParticleTile.build(ctx, owner, () -> false, "sh=base",
                    null, ledgerBase, false, ProcessContext.REGOLITH_EROSION_DEFAULT, false, true);
            ParticleTile sh = ParticleTile.buildShTerminal(ctx, owner, () -> false, ledgerSh);
            ParticleTile mode = ParticleTile.buildShMode(ctx, owner, () -> false, ledgerMode);
            ParticleTile p3 = ParticleTile.buildP3(ctx, owner, () -> false, ledgerP3);

            String text = report(ctx, base, sh, mode, p3, ledgerBase, ledgerSh, ledgerMode,
                    ledgerP3, ox, oz, size, profileId);
            File out = ProbePaths.outputDir("build/sh-terminal");
            Files.writeString(out.toPath().resolve("summary.txt"), text);
            writeTerrain(ctx, base, mode, ox, oz, size,
                    out.toPath().resolve("baseline.png").toFile(), true);
            writeTerrain(ctx, base, mode, ox, oz, size,
                    out.toPath().resolve("sh-mode.png").toFile(), false);
            writeDiff(base, mode, ox, oz, size, out.toPath().resolve("diff.png").toFile());
            writeOverview(ctx, base, mode, ox, oz, size,
                    out.toPath().resolve("overview.png").toFile());
            writeP3Overview(ctx, base, p3, ox, oz, size,
                    out.toPath().resolve("p3-overview.png").toFile());
            System.out.print(text);
        }
        System.out.println("SH TERMINAL DEPOSIT PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "sh-terminal-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:sh-terminal", profile);
        return new ProcessContext(def);
    }

    private static String report(ProcessContext ctx, ParticleTile base, ParticleTile sh,
                                 ParticleTile mode, ParticleTile p3, ErosionLedger lb,
                                 ErosionLedger ls, ErosionLedger lm, ErosionLedger lp3,
                                 int ox, int oz, int size, String profile) {
        double sumAbs = 0, maxAbs = 0, sumBase = 0, sumMode = 0, sumP3 = 0;
        int changed = 0, p3changed = 0, cells = 0, wet = 0;
        double maxWater = 0, waterSum = 0;
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                int wx = ox + i, wz = oz + j;
                double b = base.at(wx, wz), m = mode.at(wx, wz), t = p3.at(wx, wz);
                double dm = m - b, dt = t - b;
                sumAbs += Math.abs(dm);
                maxAbs = Math.max(maxAbs, Math.abs(dm));
                sumBase += b; sumMode += m; sumP3 += t;
                if (Math.abs(dm) > 1e-4) changed++;
                if (Math.abs(dt) > 1e-4) p3changed++;
                double w = p3.waterAt(wx, wz);
                if (w > 0.002) wet++;
                waterSum += w;
                maxWater = Math.max(maxWater, w);
                cells++;
            }
        }
        return String.format(Locale.ROOT,
                "=== Production ParticleTile P1/P3 A/B ===%n"
                + "profile=%s owner=%d,%d size=%d cells=%d%n"
                + "baseline: eroded=%.3f deposited=%.3f terminal=%.3f (boundary=%.3f end=%.3f)%n"
                + "sh-term : eroded=%.3f deposited=%.3f terminal=%.3f (boundary=%.3f end=%.3f)%n"
                + "sh-mode : eroded=%.3f deposited=%.3f terminal=%.3f (boundary=%.3f end=%.3f)%n"
                + "sh-p3   : eroded=%.3f deposited=%.3f terminal=%.3f (boundary=%.3f end=%.3f)%n"
                + "delta base->P1: mean|Δ|=%.6f max|Δ|=%.6f changed>1e-4=%d (%.2f%%) sum %.3f->%.3f%n"
                + "delta base->P3: changed>1e-4=%d (%.2f%%) sum %.3f->%.3f%n"
                + "P3 water: wet=%d total=%.4f maxDepth=%.6f (e units)%n"
                + "note: P3 = P1 + SoilMachine water layer + sheet erosion; old gate. production path.%n",
                profile, ox, oz, size, cells,
                lb.eroded(), lb.deposited(), lb.terminalSed,
                lb.terminalBoundarySed, lb.terminalEndSed,
                ls.eroded(), ls.deposited(), ls.terminalSed,
                ls.terminalBoundarySed, ls.terminalEndSed,
                lm.eroded(), lm.deposited(), lm.terminalSed,
                lm.terminalBoundarySed, lm.terminalEndSed,
                lp3.eroded(), lp3.deposited(), lp3.terminalSed,
                lp3.terminalBoundarySed, lp3.terminalEndSed,
                sumAbs / Math.max(1, cells), maxAbs, changed,
                100.0 * changed / Math.max(1, cells), sumBase, sumMode,
                p3changed, 100.0 * p3changed / Math.max(1, cells), sumBase, sumP3,
                wet, waterSum, maxWater);
    }

    private static void writeTerrain(ProcessContext ctx, ParticleTile base, ParticleTile sh,
                                     int ox, int oz, int size, File file, boolean useBase)
            throws Exception {
        int scale = Math.max(4, 512 / size);
        BufferedImage img = new BufferedImage(size * scale, size * scale, BufferedImage.TYPE_INT_RGB);
        var def = ctx.definition();
        BaseWorldSampler sampler = new BaseWorldSampler(def.seed(), def.terrain(),
                def.heightProfile(), def.settings());
        double[] y = new double[size * size];
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                int wx = ox + i, wz = oz + j;
                BaseColumn bc = sampler.sample(wx, wz);
                double delta = useBase ? base.at(wx, wz) : sh.at(wx, wz);
                y[j * size + i] = ctx.height(ctx.assemble(bc.e, delta));
            }
        }
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                int wx = ox + i, wz = oz + j;
                double here = y[j * size + i];
                double hx = y[j * size + Math.min(size - 1, i + 1)];
                double hz = y[Math.min(size - 1, j + 1) * size + i];
                double shade = Math.max(0.25, Math.min(1.0,
                        0.65 + (here - hx) * 0.25 + (here - hz) * 0.25));
                int g = (int) Math.round(180 * shade + 30);
                int rgb = (g << 16) | (g << 8) | g;
                float w = erf(0.4f * (useBase ? base.dischargeAt(wx, wz)
                        : sh.dischargeAt(wx, wz)));
                if (w > 0.05f) rgb = mix(rgb, 0x5C8590, Math.min(1, w));
                for (int sy = 0; sy < scale; sy++)
                    for (int sx = 0; sx < scale; sx++)
                        img.setRGB(i * scale + sx, j * scale + sy, rgb);
            }
        }
        ImageIO.write(img, "png", file);
    }

    private static void writeDiff(ParticleTile base, ParticleTile sh, int ox, int oz,
                                  int size, File file) throws Exception {
        int scale = Math.max(4, 512 / size);
        BufferedImage img = new BufferedImage(size * scale, size * scale, BufferedImage.TYPE_INT_RGB);
        double max = 1e-6;
        for (int j = 0; j < size; j++)
            for (int i = 0; i < size; i++)
                max = Math.max(max, Math.abs(sh.at(ox + i, oz + j) - base.at(ox + i, oz + j)));
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                double d = sh.at(ox + i, oz + j) - base.at(ox + i, oz + j);
                int v = (int) Math.round(127 * Math.min(1, Math.abs(d) / max));
                int rgb = d >= 0 ? ((128 + v) << 16 | (128 - v) << 8 | (128 - v))
                        : ((128 - v) << 16 | (128 - v) << 8 | (128 + v));
                for (int sy = 0; sy < scale; sy++)
                    for (int sx = 0; sx < scale; sx++)
                        img.setRGB(i * scale + sx, j * scale + sy, rgb);
            }
        }
        ImageIO.write(img, "png", file);
    }

    private static void writeP3Overview(ProcessContext ctx, ParticleTile base, ParticleTile p3,
                                        int ox, int oz, int size, File file) throws Exception {
        var def = ctx.definition();
        BaseWorldSampler sampler = new BaseWorldSampler(def.seed(), def.terrain(),
                def.heightProfile(), def.settings());
        double[] bY = new double[size * size];
        double[] pY = new double[size * size];
        double[] bE = new double[size * size];
        double[] pE = new double[size * size];
        float[] waterGate = new float[size * size];
        float[] flowGate = new float[size * size];
        byte[] rock = new byte[size * size];
        java.util.Arrays.fill(rock, (byte) 4);
        double maxWater = 0;
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                int wx = ox + i, wz = oz + j;
                BaseColumn bc = sampler.sample(wx, wz);
                double bd = base.at(wx, wz), pd = p3.at(wx, wz);
                int k = j * size + i;
                bE[k] = bd;
                pE[k] = pd;
                bY[k] = ctx.height(ctx.assemble(bc.e, bd));
                pY[k] = ctx.height(ctx.assemble(bc.e, pd));
                double w = p3.waterAt(wx, wz);
                maxWater = Math.max(maxWater, w);
                waterGate[k] = (float) w;
                flowGate[k] = erf(0.4f * p3.dischargeAt(wx, wz));
            }
        }
        for (int k = 0; k < waterGate.length; k++) {
            waterGate[k] = maxWater > 1e-9 ? Math.min(1f, waterGate[k] / (float) maxWater * 3f) : 0f;
        }
        ShRender.save(ShRender.overview(bY, pY, rock, rock, waterGate, flowGate, ctx.seaE(),
                bE, pE, size, 8, new String[]{"baseline (terminal discarded)",
                        "P3: water layer + sheet erosion", "change: red=fill / blue=incision"}),
                file);
    }

    private static void writeOverview(ProcessContext ctx, ParticleTile base, ParticleTile sh,
                                      int ox, int oz, int size, File file) throws Exception {
        var def = ctx.definition();
        BaseWorldSampler sampler = new BaseWorldSampler(def.seed(), def.terrain(),
                def.heightProfile(), def.settings());
        double[] bY = new double[size * size];
        double[] shY = new double[size * size];
        double[] bE = new double[size * size];
        double[] shE = new double[size * size];
        float[] gate = new float[size * size];
        for (int j = 0; j < size; j++) {
            for (int i = 0; i < size; i++) {
                int wx = ox + i, wz = oz + j;
                BaseColumn bc = sampler.sample(wx, wz);
                double bd = base.at(wx, wz), sd = sh.at(wx, wz);
                int k = j * size + i;
                bE[k] = bd;
                shE[k] = sd;
                bY[k] = ctx.height(ctx.assemble(bc.e, bd));
                shY[k] = ctx.height(ctx.assemble(bc.e, sd));
                gate[k] = erf(0.4f * sh.dischargeAt(wx, wz));
            }
        }
        float[] noWater = new float[size * size];
        float[] noFlow = new float[size * size];
        byte[] rock = new byte[size * size];
        java.util.Arrays.fill(rock, (byte) 4);
        ShRender.save(ShRender.overview(bY, shY, rock, rock, noWater, noFlow, ctx.seaE(),
                bE, shE, size, 8, new String[]{"baseline (terminal discarded)",
                        "P1 floors C20/M30/F45/XS50 + terminal (halo-safe)", "change: red=fill / blue=incision"}),
                file);
    }

    private static float erf(float x) {
        float t = 1f / (1f + 0.3275911f * Math.abs(x));
        float y = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t
                - 0.284496736f) * t + 0.254829592f) * t * (float) Math.exp(-x * x);
        return x >= 0 ? y : -y;
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }
}
