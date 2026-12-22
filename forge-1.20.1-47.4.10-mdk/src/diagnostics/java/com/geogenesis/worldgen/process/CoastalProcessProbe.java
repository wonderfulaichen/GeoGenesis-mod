package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * W4b/W4d：海岸过程生产窗口诊断（只读生产 {@link ParticleTile}/{@link SurfaceTile}）。
 *
 * <p>输出高度/水面图与逐格高度/delta 二进制，供 W4 开关两臂（默认开 vs
 * {@code -Dgeogenesis.coastalProcess=false}）做 A/B 对照；同时打印账本闭合。</p>
 *
 * <pre>{@code
 * gradlew runCoastalProcessProbe -PprobeArgs="cx,cz,tiles,tag"
 * }</pre>
 */
public final class CoastalProcessProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        if (a.length >= 1 && "compare".equalsIgnoreCase(a[0])) {
            compare(ProbePaths.sanitizeSegment(a.length >= 2 ? a[1] : "on"),
                    ProbePaths.sanitizeSegment(a.length >= 3 ? a[2] : "off"));
            System.out.println("COASTAL PROCESS COMPARE PASS");
            return;
        }
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : -8160;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -7200;
        int tiles = a.length >= 3 ? Integer.parseInt(a[2]) : 2;
        String tag = ProbePaths.sanitizeSegment(a.length >= 4 ? a[3] : "default");
        int ox = Math.floorDiv(cx, 48) * 48;
        int oz = Math.floorDiv(cz, 48) * 48;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config);
            run(ctx, ox, oz, Math.max(1, tiles), tag);
        }
        System.out.println("COASTAL PROCESS PROBE PASS");
    }

    /** 对比两臂已落盘的 field-*.bin：输出 change-<on>-<off>.png 与逐格统计。 */
    private static void compare(String onTag, String offTag) throws Exception {
        File out = ProbePaths.outputDir("build/coastal-process");
        double[][] on = loadField(new File(out, "field-" + onTag + ".bin"));
        double[][] off = loadField(new File(out, "field-" + offTag + ".bin"));
        int n = on[0].length;
        int side = (int) Math.round(Math.sqrt(n));
        double dAbs = 0, dMax = 0;
        int dChanged = 0, hChanged = 0;
        double hMax = 0;
        for (int i = 0; i < n; i++) {
            double dd = Math.abs(on[1][i] - off[1][i]);
            dAbs += dd;
            dMax = Math.max(dMax, dd);
            if (dd > 1e-7) dChanged++;
            double hd = Math.abs(on[0][i] - off[0][i]);
            if (hd > 1e-4) hChanged++;
            hMax = Math.max(hMax, hd);
        }
        ShRender.save(ShRender.changePanel(on[0], off[0], on[0], side, 6),
                new File(out, "change-" + onTag + "-" + offTag + ".png"));
        // 三联图：A(关) / B(开) / 变化叠加，便于直接目检。
        int scale = 6, gap = 8, header = 26;
        int w = side * scale;
        // 必须画出海面：否则平坦的海床会被误读成“被钳制的地面”。
        double seaY = HeightProfile.v2().seaLevelY();
        float[] noGate = new float[side * side];
        BufferedImage imgOff = ShRender.waterPanel(off[0], noGate, (float) seaY,
                side, scale, 0x3E8FBF);
        BufferedImage imgOn = ShRender.waterPanel(on[0], noGate, (float) seaY,
                side, scale, 0x3E8FBF);
        BufferedImage imgChg = ShRender.waterPanel(on[0], noGate, (float) seaY,
                side, scale, 0x3E8FBF);
        ShRender.change(imgChg, side, scale, off[0], on[0], 0.8f);
        BufferedImage sheet = new BufferedImage(w * 3 + gap * 2, w + header,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setColor(new Color(20, 20, 20));
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.drawImage(imgOff, 0, header, null);
        g.drawImage(imgOn, w + gap, header, null);
        g.drawImage(imgChg, 2 * (w + gap), header, null);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        g.drawString("A: coastalProcess=off", 6, 18);
        g.drawString("B: coastalProcess=on", w + gap + 6, 18);
        g.drawString("change: light blue=cut, red=raise, dark blue=sea",
                2 * (w + gap) + 6, 18);
        g.dispose();
        ImageIO.write(sheet, "png", new File(out, "ab-" + onTag + "-" + offTag + ".png"));
        String summary = String.format(Locale.ROOT,
                "compare on=%s off=%s cells=%d%n"
                + "deltaDiff meanAbsAll=%.6f max=%.6f changed=%d (%.1f%%)%n"
                + "heightDiff changed=%d (%.1f%%) max=%.4f%n",
                onTag, offTag, n, dAbs / n, dMax, dChanged, 100.0 * dChanged / n,
                hChanged, 100.0 * hChanged / n, hMax);
        Files.writeString(out.toPath().resolve("compare-" + onTag + "-" + offTag + ".txt"), summary);
        System.out.print(summary);
    }

    private static double[][] loadField(File file) throws Exception {
        try (var in = new java.io.DataInputStream(new java.io.FileInputStream(file))) {
            int n = in.readInt();
            double[] y = new double[n];
            double[] d = new double[n];
            for (int i = 0; i < n; i++) y[i] = in.readDouble();
            for (int i = 0; i < n; i++) d[i] = in.readDouble();
            return new double[][]{y, d};
        }
    }

    private static void run(ProcessContext ctx, int ox, int oz, int tiles, String tag)
            throws Exception {
        int n = 48 * tiles;
        double[] y = new double[n * n];
        double[] delta = new double[n * n];
        float[] water = new float[n * n];
        double[] wave = new double[n * n];
        double[] wet = new double[n * n];
        int sea = 0, land = 0;
        double seaY = ctx.height(ctx.seaE());
        double closureSum = 0, eroded = 0, deposited = 0;
        double deltaAbs = 0, deltaMax = 0;
        for (int tj = 0; tj < tiles; tj++) {
            for (int ti = 0; ti < tiles; ti++) {
                int x = ox + ti * 48, z = oz + tj * 48;
                ErosionLedger ledger = new ErosionLedger();
                ParticleTile pt = ParticleTile.build(ctx, new TileGeometry.Owner(x, z),
                        () -> false, "coastal=process", null, ledger);
                SurfaceTile s = pt.surface();
                if (s == null) throw new IllegalStateException("surfaceTile=null");
                closureSum += (ledger.sumPostDrops - ledger.sumPre) + ledger.brushNet
                        - ledger.terminalDeposited;
                eroded += ledger.eroded();
                deposited += ledger.deposited();
                for (int j = 0; j < 48; j++) {
                    for (int i = 0; i < 48; i++) {
                        int wx = x + i, wz = z + j;
                        int k = (tj * 48 + j) * n + (ti * 48 + i);
                        double d = pt.at(wx, wz);
                        double gy = s.groundY(wx, wz);
                        if (s.seaMask(wx, wz)) {
                            // SurfaceTile 的深海被子采用侵蚀核的 B 下限（e=-0.05），
                            // 不是游戏落块高度；预览必须用游戏同源的 P：raw B e + delta。
                            gy = ctx.height(ctx.assemble(ctx.baseE(wx, wz), d));
                        }
                        y[k] = gy;
                        delta[k] = d;
                        wave[k] = s.waveEnergy(wx, wz);
                        wet[k] = s.shoreWetness(wx, wz);
                        deltaAbs += Math.abs(d);
                        deltaMax = Math.max(deltaMax, Math.abs(d));
                        if (s.seaMask(wx, wz)) {
                            sea++;
                            water[k] = 1f;
                        } else {
                            land++;
                        }
                    }
                }
            }
        }
        File out = ProbePaths.outputDir("build/coastal-process");
        saveField(new File(out, "field-" + tag + ".bin"), y, delta);
        ShRender.save(ShRender.waterPanel(y, water, (float) seaY, n, 6, 0x3E8FBF),
                new File(out, "height-" + tag + ".png"));
        ShRender.save(ShRender.waterPanel(y, water, (float) seaY, n, 6, 0x3E8FBF),
                new File(out, "water-" + tag + ".png"));
        String summary = String.format(Locale.ROOT,
                "tag=%s coastalProcess=%s owner=(%d,%d) tiles=%d cells=%dx%d%n"
                + "sea=%d land=%d height=[%.2f,%.2f] deltaMeanAbs=%.5f deltaMax=%.4f%n"
                + "wave(mean=%.4f max=%.4f) wet(mean=%.4f max=%.4f)%n"
                + "ledger: eroded=%.4f deposited=%.4f closure=%.6f%n",
                tag, ProcessContext.coastalProcessDefault(), ox, oz, tiles, n, n,
                sea, land, min(y), max(y), deltaAbs / (n * n), deltaMax,
                mean(wave), max(wave), mean(wet), max(wet),
                eroded, deposited, closureSum);
        Files.writeString(out.toPath().resolve("summary-" + tag + ".txt"), summary);
        System.out.print(summary);
    }

    private static void saveField(File file, double[] y, double[] delta) throws Exception {
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
            out.writeInt(y.length);
            for (double v : y) out.writeDouble(v);
            for (double v : delta) out.writeDouble(v);
        }
    }

    private static double min(double[] v) {
        double m = Double.MAX_VALUE;
        for (double d : v) m = Math.min(m, d);
        return m;
    }

    private static double max(double[] v) {
        double m = -Double.MAX_VALUE;
        for (double d : v) m = Math.max(m, d);
        return m;
    }

    private static double mean(double[] v) {
        double s = 0;
        for (double d : v) s += d;
        return s / Math.max(1, v.length);
    }

    private static ProcessContext context(TerrainProbeConfig config) {
        double strength = 1.0;
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(SEED, "coastal-process-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(),
                (float) strength, true, "probe:coastal-process", profile);
        return new ProcessContext(def);
    }
}
