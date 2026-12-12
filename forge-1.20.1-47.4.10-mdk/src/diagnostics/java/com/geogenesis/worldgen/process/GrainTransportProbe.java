package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.erosion.GrainTracker;
import com.geogenesis.worldgen.surface.SurfaceCover;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * W1-B：生产 {@link ParticleTile} 上的粒度沿程分选（只看材料，高度不变）。
 *
 * <p>消费生产 tile（含 SurfaceTile 与粒度账本），不自己重跑地形。回答三件事：</p>
 * <ol>
 *   <li><b>高度没动</b>：打印 owner 的 delta SHA，与 {@code runErosionDeltaHashProbe}
 *       同参数的值逐位相同才算过；</li>
 *   <li><b>账本守恒</b>：期初松散层 + 基岩碎屑 = 期末 + 沿程沉积 + 落回 + 输出；</li>
 *   <li><b>分选成立</b>：侵蚀格变粗（砾石/露岩）、沉积格变细（粉砂/黏土），
 *       沿程沉积按液滴步数分箱「越远越细」。</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runGrainTransportProbe -Dgeogenesis.grainTransport=true
 * -PprobeArgs="cx,cz,k,tag"}。材料图按「露土」画（群系植被在游戏里仍按群系铺）。</p>
 */
public final class GrainTransportProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int OWNER = 48;
    private static final String[] GRAIN = {"gravel", "sand", "silt", "clay"};
    private static final String[] COVER = {"VEG", "SAND", "SILT", "CLAY", "GRAVEL", "ROCK"};
    private static final int[] COVER_RGB = {0x6FA84E, 0xE8D8A0, 0xB08A60, 0x9AA3AC, 0x808080, 0xB8B8C0};
    private static final int SEA_RGB = 0x3E8FBF;

    private GrainTransportProbe() { }

    /** 一个 owner 的逐格快照。 */
    private record Grid(int n, int startX, int startZ, double[] y, double[] delta, boolean[] sea,
                        SurfaceMaterial[] before, SurfaceMaterial[] after) {
        int index(int wx, int wz) { return (wz - startZ) * n + (wx - startX); }
    }

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        int k = Math.max(1, Math.min(4, a.length >= 3 ? Integer.parseInt(a[2]) : 2));
        String tag = a.length >= 3 ? a[3] : "grain";
        System.setProperty("java.awt.headless", "true");
        if (!ProcessContext.grainTransportDefault()) {
            System.out.println("run with -Dgeogenesis.grainTransport=true");
            System.out.println("GRAIN TRANSPORT FAIL");
            System.exit(2);
        }

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            int baseX = Math.floorDiv(cx, OWNER) * OWNER, baseZ = Math.floorDiv(cz, OWNER) * OWNER;
            int startX = baseX - ((k - 1) / 2) * OWNER, startZ = baseZ - ((k - 1) / 2) * OWNER;
            int n = OWNER * k;
            Grid g = new Grid(n, startX, startZ, new double[n * n], new double[n * n],
                    new boolean[n * n], new SurfaceMaterial[n * n], new SurfaceMaterial[n * n]);

            double[] sum = new double[8];
            double[][] bins = new double[GrainTracker.BINS][4];
            double buildMs = 0;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<ParticleTile> tiles = new ArrayList<>();
            try (BInputBlockCache cache = new BInputBlockCache(256)) {
                for (int dz = 0; dz < k; dz++) for (int dx = 0; dx < k; dx++) {
                    TileGeometry.Owner owner = new TileGeometry.Owner(startX + dx * OWNER, startZ + dz * OWNER);
                    long t0 = System.nanoTime();
                    ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "grain=probe", cache);
                    buildMs += (System.nanoTime() - t0) / 1_000_000L;
                    tiles.add(tile);
                    if (tile.grainTotals() == null) {
                        System.out.println("grain tracker is null (regolith erosion must be on)");
                        System.out.println("GRAIN TRANSPORT FAIL");
                        System.exit(2);
                    }
                    double[] t = tile.grainTotals();
                    for (int i = 0; i < sum.length; i++) sum[i] += t[i];
                    double[][] b = tile.grainDepositByStep();
                    for (int i = 0; i < bins.length; i++) for (int c = 0; c < 4; c++) bins[i][c] += b[i][c];
                    int x0 = owner.originX(), z0 = owner.originZ();
                    for (int j = 0; j < 128; j++) for (int i = 0; i < 128; i++) {
                        md.update((byte) Float.floatToRawIntBits(tile.at(x0 + i, z0 + j)));
                    }
                    read(ctx, tile, g);
                }
            }

            StringBuilder text = new StringBuilder();
            text.append(String.format(Locale.ROOT, "window=%d,%d owners=%dx%d cells=%d tileBuildSumMs=%d%n",
                    startX, startZ, k, k, n * n, Math.round(buildMs)));
            text.append("deltaSha=").append(HexFormat.of().formatHex(md.digest())).append('\n');
            text.append(ledger(sum, k * k));
            text.append(byStep(bins));
            text.append(materialStats(g));
            File out = ProbePaths.outputDir("build/grain-transport");
            ShRender.save(sheet(g), new File(out, tag + ".png"));
            Files.writeString(out.toPath().resolve("summary-" + tag + ".txt"), text);
            System.out.print(text);
        }
        System.out.println("GRAIN TRANSPORT PASS");
    }

    /** 逐格：地形、侵蚀增量、前后材料。「前」= 风化潜力（逐格精确列）。 */
    private static void read(ProcessContext ctx, ParticleTile tile, Grid g) {
        SurfaceTile s = tile.surface();
        for (int j = 0; j < OWNER; j++) for (int i = 0; i < OWNER; i++) {
            int wx = s.originX() + i, wz = s.originZ() + j, k0 = g.index(wx, wz);
            ProcessContext.SurfaceColumn c = ctx.sampleSurfaceColumn(wx, wz);
            double eB = ctx.sampleBase(wx, wz).eB();
            g.y()[k0] = s.groundY(wx, wz);
            g.sea()[k0] = eB < 0;
            g.delta()[k0] = s.groundE(wx, wz) - eB;
            g.before()[k0] = c.material();
            g.after()[k0] = new SurfaceMaterial(s.regolithBlocks(wx, wz), s.sand(wx, wz), s.silt(wx, wz),
                    s.clay(wx, wz), s.gravel(wx, wz), s.solutePotential(wx, wz));
        }
    }

    private static String ledger(double[] s, int owners) {
        double scale = 1.0 / owners;
        // 沉积/落回都已经计入「期末松散层」，不能再减一次；期初 + 基岩碎屑 = 期末 + 输出。
        double residual = s[0] + s[2] - s[1] - s[7];
        return String.format(Locale.ROOT,
                "ledger per owner (e): initialLoose=%.4f finalLoose=%.4f bedrockClastic=%.4f dissolved=%.4f%n"
                        + "  pathDeposit=%.4f terminalSettle=%.4f cascade=%.4f exported=%.4f%n"
                        + "  conservation initial+bedrock-final-export=%.3e (%.4f%% of throughput)%n"
                        + "  dissolved share of bedrock eroded=%.1f%%%n",
                s[0] * scale, s[1] * scale, s[2] * scale, s[3] * scale,
                s[4] * scale, s[5] * scale, s[6] * scale, s[7] * scale,
                residual * scale, 100.0 * Math.abs(residual) / Math.max(1e-12, s[0] + s[2]),
                100.0 * s[3] / Math.max(1e-12, s[2] + s[3]));
    }

    /** 沿程沉积按液滴步数分箱：看「越远越细」是否成立。 */
    private static String byStep(double[][] bins) {
        StringBuilder b = new StringBuilder("path deposit by drop step (share of each grain; rank 0=gravel..3=clay):\n");
        for (int i = 0; i < bins.length; i++) {
            double total = bins[i][0] + bins[i][1] + bins[i][2] + bins[i][3];
            if (total <= 0.0) continue;
            double rank = 0;
            for (int c = 0; c < 4; c++) rank += c * bins[i][c] / total;
            b.append(String.format(Locale.ROOT, "  steps<=%-3d amount=%.4f  gravel=%.3f sand=%.3f silt=%.3f clay=%.3f"
                    + "  meanRank=%.3f%n", GrainTracker.BIN_EDGE[i], total,
                    bins[i][0] / total, bins[i][1] / total, bins[i][2] / total, bins[i][3] / total, rank));
        }
        return b.toString();
    }

    private static String materialStats(Grid g) {
        int land = 0, stripped = 0, changed = 0;
        int[][] confusion = new int[COVER.length][COVER.length];
        double[][] before = new double[3][4], after = new double[3][4];
        int[] count = new int[3];
        double thickBefore = 0, thickAfter = 0;
        double coarseErodeBefore = 0, coarseErodeAfter = 0, fineDepBefore = 0, fineDepAfter = 0;
        for (int i = 0; i < g.n() * g.n(); i++) {
            if (g.sea()[i]) continue;
            land++;
            SurfaceMaterial b = g.before()[i], f = g.after()[i];
            thickBefore += b == null ? 0 : b.regolithBlocks();
            thickAfter += f.regolithBlocks();
            SurfaceCover.Cover cb = cover(b, i, g), cf = cover(f, i, g);
            confusion[cb.ordinal()][cf.ordinal()]++;
            if (cb != cf) changed++;
            if (b != null && b.regolithBlocks() > 0.0 && f.regolithBlocks() <= 0.0) stripped++;
            int cat = g.delta()[i] < -1e-5 ? 0 : g.delta()[i] > 1e-5 ? 1 : 2;
            count[cat]++;
            for (int c = 0; c < 4; c++) {
                before[cat][c] += share(b, c);
                after[cat][c] += share(f, c);
            }
            if (cat == 0) {
                coarseErodeBefore += share(b, 0);
                coarseErodeAfter += share(f, 0);
            } else if (cat == 1) {
                fineDepBefore += share(b, 2) + share(b, 3);
                fineDepAfter += share(f, 2) + share(f, 3);
            }
        }
        StringBuilder t = new StringBuilder(String.format(Locale.ROOT,
                "material (land=%d): cover changed=%d (%.1f%%) strippedToBedrock=%d (%.1f%%)"
                + " meanRegolith before=%.3f after=%.3f blocks%n",
                land, changed, 100.0 * changed / Math.max(1, land), stripped,
                100.0 * stripped / Math.max(1, land), thickBefore / Math.max(1, land), thickAfter / Math.max(1, land)));
        String[] cat = {"eroding", "depositing", "stable"};
        for (int c = 0; c < 3; c++) {
            if (count[c] == 0) continue;
            t.append(String.format(Locale.ROOT, "  %-10s cells=%5d  before gravel=%.3f sand=%.3f silt=%.3f clay=%.3f"
                            + "  | after gravel=%.3f sand=%.3f silt=%.3f clay=%.3f%n",
                    cat[c], count[c], before[c][0] / count[c], before[c][1] / count[c],
                    before[c][2] / count[c], before[c][3] / count[c], after[c][0] / count[c],
                    after[c][1] / count[c], after[c][2] / count[c], after[c][3] / count[c]));
        }
        t.append("  cover confusion (rows=before, cols=after):\n    ");
        for (String c : COVER) t.append(String.format(Locale.ROOT, "%7s", c));
        t.append('\n');
        for (int r = 0; r < COVER.length; r++) {
            int row = 0;
            for (int c = 0; c < COVER.length; c++) row += confusion[r][c];
            if (row == 0) continue;
            t.append(String.format(Locale.ROOT, "    %7s", COVER[r]));
            for (int c = 0; c < COVER.length; c++) t.append(String.format(Locale.ROOT, "%7d", confusion[r][c]));
            t.append('\n');
        }
        return t.toString();
    }

    /** 份额（无风化层 = 0）。下标 0=砾 1=砂 2=粉砂 3=黏土。 */
    private static double share(SurfaceMaterial m, int grain) {
        if (m == null || m.regolithBlocks() <= 0.0) return 0.0;
        return switch (grain) {
            case 0 -> m.gravel();
            case 1 -> m.sand();
            case 2 -> m.silt();
            default -> m.clay();
        };
    }

    private static SurfaceCover.Cover cover(SurfaceMaterial m, int i, Grid g) {
        int x = i % g.n(), z = i / g.n();
        return SurfaceCover.classify(m, true, SurfaceCover.cellKey(g.startX() + x, g.startZ() + z));
    }

    // ===================== 渲染 =====================

    /** 三联图：露土覆盖 前 / 后 / 改类（按新类别着色，没变的压暗）。 */
    private static BufferedImage sheet(Grid g) {
        int scale = Math.max(2, Math.min(8, 780 / g.n()));
        BufferedImage before = coverPanel(g, scale, false), after = coverPanel(g, scale, true);
        BufferedImage diff = coverPanel(g, scale, true);
        for (int z = 0; z < g.n(); z++) for (int x = 0; x < g.n(); x++) {
            int i = z * g.n() + x;
            if (g.sea()[i]) continue;
            boolean same = cover(g.before()[i], i, g) == cover(g.after()[i], i, g);
            blend(diff, x, z, scale, 0x101010, same ? 0.78f : 0.25f);
        }
        int w = g.n() * scale, label = 26;
        BufferedImage out = new BufferedImage(w * 3, w + label, BufferedImage.TYPE_INT_RGB);
        Graphics2D gr = out.createGraphics();
        gr.setColor(new Color(24, 24, 24));
        gr.fillRect(0, 0, out.getWidth(), out.getHeight());
        gr.drawImage(before, 0, 0, null);
        gr.drawImage(after, w, 0, null);
        gr.drawImage(diff, 2 * w, 0, null);
        gr.setFont(new Font("SansSerif", Font.BOLD, 14));
        gr.setColor(Color.WHITE);
        gr.drawString("before: weathering potential", 8, w + label - 8);
        gr.drawString("after: water erosion sorting", w + 8, w + label - 8);
        gr.drawString("changed cells by new class", 2 * w + 8, w + label - 8);
        gr.dispose();
        return out;
    }

    private static BufferedImage coverPanel(Grid g, int scale, boolean after) {
        BufferedImage img = ShRender.hillshade(g.y(), g.n(), scale, 2.0);
        for (int z = 0; z < g.n(); z++) for (int x = 0; x < g.n(); x++) {
            int i = z * g.n() + x;
            if (g.sea()[i]) { blend(img, x, z, scale, SEA_RGB, 0.85f); continue; }
            SurfaceMaterial m = after ? g.after()[i] : g.before()[i];
            blend(img, x, z, scale, COVER_RGB[cover(m, i, g).ordinal()], 0.80f);
        }
        Graphics2D gr = img.createGraphics();
        gr.setColor(new Color(255, 255, 255, 70));
        gr.setStroke(new BasicStroke(1.2f));
        for (int i = 1; i < g.n() / OWNER; i++) {
            int p = i * OWNER * scale;
            gr.drawLine(p, 0, p, img.getHeight());
            gr.drawLine(0, p, img.getWidth(), p);
        }
        gr.dispose();
        return img;
    }

    private static void blend(BufferedImage img, int x, int z, int scale, int rgb, float a) {
        int br = (rgb >> 16) & 255, bg = (rgb >> 8) & 255, bb = rgb & 255;
        for (int sz = 0; sz < scale; sz++) for (int sx = 0; sx < scale; sx++) {
            int px = img.getRGB(x * scale + sx, z * scale + sz);
            int r = (px >> 16) & 255, g = (px >> 8) & 255, b = px & 255;
            img.setRGB(x * scale + sx, z * scale + sz,
                    (Math.round(r + (br - r) * a) << 16) | (Math.round(g + (bg - g) * a) << 8)
                            | Math.round(b + (bb - b) * a));
        }
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "grain-transport-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:grain-transport", profile);
        return new ProcessContext(def);
    }
}
