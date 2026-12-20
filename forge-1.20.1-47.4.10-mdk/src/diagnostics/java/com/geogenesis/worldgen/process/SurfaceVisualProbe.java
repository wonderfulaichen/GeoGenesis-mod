package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.BlockPalette;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier.Decision;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier.SurfaceClass;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualAdapter;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;
import com.geogenesis.worldgen.surface.visual.TreeBlock;
import com.geogenesis.worldgen.surface.visual.TreeLayout;
import com.geogenesis.worldgen.surface.visual.TreeLayouts;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreePlacementScanner;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * R004 V1 纯 Java 预览探针：从<b>生产</b> {@code ParticleTile.build} 的共享 {@code SurfaceTile}
 * 读状态，输出地表方块分类、方块映射与树形分布，不启动 MC。
 *
 * <pre>{@code
 * gradlew runSurfaceVisualProbe -PprobeArgs="cx cz tilesX tilesZ scale"
 * # 默认 22500 -2050 3 3 3；输出 build/surface-visual/
 * }</pre>
 *
 * <p><b>只读</b>：不改地形/侵蚀/气候产出；只消费 {@code SurfaceTile}。
 * 探针自己在进程内打开 {@code -Dgeogenesis.surfaceTile=true}（不把它当生产默认）。</p>
 */
public final class SurfaceVisualProbe {

    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int CELLS = 48;

    // ===== 调试色（仅探针渲染用，不是游戏配色）=====
    private static final int C_CLIFF = 0x8C8C8C;
    private static final int C_SCREE = 0x9C8E78;
    private static final int C_ALLUVIUM = 0xD8C288;
    private static final int C_SOIL = 0x6FA84E;
    private static final int C_DRY = 0xC8A45C;
    private static final int C_SNOW = 0xF2F6FA;
    private static final int C_WATER_BED = 0x2F5F8F;
    private static final int C_WATER = 0x3E6F8F;

    private SurfaceVisualProbe() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        // 探针只读共享状态；这是探针的显式需求，不是生产默认（生产默认见 ProcessContext）。
        System.setProperty("geogenesis.surfaceTile", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        int tilesX = a.length >= 3 ? Integer.parseInt(a[2]) : 3;
        int tilesZ = a.length >= 4 ? Integer.parseInt(a[3]) : 3;
        int scale = a.length >= 5 ? Integer.parseInt(a[4]) : 3;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            Window w = loadWindow(ctx, cx, cz, tilesX, tilesZ);
            Grid g = classifyWindow(ctx, w);
            File out = ProbePaths.outputDir("build/surface-visual");
            save(renderClasses(g), new File(out, "surface_class.png"));
            save(renderBlocks(g), new File(out, "surface_block.png"));
            save(renderTrees(g), new File(out, "trees.png"));
            save(renderProfiles(g), new File(out, "tree_profiles.png"));
            String summary = summary(g);
            Files.writeString(out.toPath().resolve("summary.txt"), summary);
            System.out.print(summary);
            System.out.println("SURFACE VISUAL PASS");
        }
    }

    // ==================== 生产窗口 ====================

    /** 拼好的生产窗口：每个 48² owner 一份 {@link SurfaceTile}。 */
    private record Window(int originX, int originZ, int tilesX, int tilesZ,
                          double cellBlocks, SurfaceTile[] tiles) {
        int cols() { return tilesX * CELLS; }
        int rows() { return tilesZ * CELLS; }
    }

    private static Window loadWindow(ProcessContext ctx, int cx, int cz,
                                     int tilesX, int tilesZ) {
        int ox = Math.floorDiv(cx, CELLS) * CELLS;
        int oz = Math.floorDiv(cz, CELLS) * CELLS;
        SurfaceTile[] tiles = new SurfaceTile[tilesX * tilesZ];
        for (int tz = 0; tz < tilesZ; tz++) {
            for (int tx = 0; tx < tilesX; tx++) {
                TileGeometry.Owner owner = new TileGeometry.Owner(ox + tx * CELLS, oz + tz * CELLS);
                ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "surface=visual");
                SurfaceTile s = tile.surface();
                if (s == null) throw new IllegalStateException(
                        "SurfaceTile=null：探针需要 geogenesis.surfaceTile=true");
                tiles[tz * tilesX + tx] = s;
            }
        }
        double cellBlocks = tiles[0].cellBlocks();
        return new Window(ox, oz, tilesX, tilesZ, cellBlocks, tiles);
    }

    // ==================== 分类与树 ====================

    /** 逐格结果：分类 + 方块 + 光照 + 树。 */
    private record Grid(Window window, int cols, int rows, int scale,
                        Decision[] decisions, double[] lights, List<TreePlacement> trees,
                        int[] classCounts, int[] speciesCounts, long logBlocks, long leafBlocks,
                        Stats stats) {
    }

    /** 窗口分布统计（用于校准阈值；只读）。 */
    private record Stats(double regolithP10, double regolithP50, double regolithP90,
                         double humidityP50, double precipitationP50,
                         double slopeP50, double slopeP90, double temperatureP50) {
    }

    private static Grid classifyWindow(ProcessContext ctx, Window w) {
        int cols = w.cols(), rows = w.rows();
        SurfaceVisualInput[] inputs = new SurfaceVisualInput[cols * rows];
        boolean[] water = new boolean[cols * rows];
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                int wx = w.originX() + i, wz = w.originZ() + j;
                SurfaceTile s = w.tiles()[(j / CELLS) * w.tilesX() + i / CELLS];
                inputs[j * cols + i] = SurfaceVisualAdapter.sample(s, wx, wz,
                        ctx.snowLineE(s.temperature(wx, wz), s.humidity(wx, wz)));
                water[j * cols + i] = inputs[j * cols + i].underwater();
            }
        }
        crossTileNearWater(inputs, water, cols, rows);
        Stats stats = stats(inputs);

        Decision[] decisions = new Decision[cols * rows];
        double[] lights = new double[cols * rows];
        int[] classCounts = new int[SurfaceClass.values().length];
        int[] speciesCounts = new int[TreeSpecies.values().length];
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                int k = j * cols + i;
                SurfaceVisualInput in = inputs[k];
                Decision d = SurfaceBlockClassifier.classify(in);
                decisions[k] = d;
                classCounts[d.surfaceClass().ordinal()]++;
                lights[k] = light(in);
            }
        }
        // 树放置走与 MC feature 共用的 Scanner + TreeLayout（R004 §3.7），不在探针里另写一套。
        TreeLayout layout = TreeLayouts.defaultLayout();
        int ox = w.originX(), oz = w.originZ();
        List<TreePlacement> trees = TreePlacementScanner.scan(ox, oz, cols, rows,
                w.cellBlocks(), 0,
                (wx, wz) -> {
                    int i = wx - ox, j = wz - oz;
                    if (i < 0 || j < 0 || i >= cols || j >= rows) return null;
                    return inputs[j * cols + i];
                }, layout);
        long logBlocks = 0;
        long leafBlocks = 0;
        for (TreePlacement t : trees) {
            speciesCounts[t.species().ordinal()]++;
            logBlocks += t.stats().logBlocks();
            leafBlocks += t.stats().leafBlocks();
        }
        return new Grid(w, cols, rows, 3, decisions, lights, trees,
                classCounts, speciesCounts, logBlocks, leafBlocks, stats);
    }

    private static Stats stats(SurfaceVisualInput[] inputs) {
        int n = inputs.length;
        double[] regolith = new double[n];
        double[] humidity = new double[n];
        double[] precip = new double[n];
        double[] slope = new double[n];
        double[] temperature = new double[n];
        for (int k = 0; k < n; k++) {
            SurfaceVisualInput in = inputs[k];
            regolith[k] = in.regolithBlocks();
            humidity[k] = in.humidity();
            precip[k] = in.precipitation();
            slope[k] = in.slope();
            temperature[k] = in.temperature();
        }
        java.util.Arrays.sort(regolith);
        java.util.Arrays.sort(humidity);
        java.util.Arrays.sort(precip);
        java.util.Arrays.sort(slope);
        java.util.Arrays.sort(temperature);
        return new Stats(pct(regolith, 0.10), pct(regolith, 0.50), pct(regolith, 0.90),
                pct(humidity, 0.50), pct(precip, 0.50),
                pct(slope, 0.50), pct(slope, 0.90), pct(temperature, 0.50));
    }

    private static double pct(double[] sorted, double p) {
        int i = Math.max(0, Math.min(sorted.length - 1,
                (int) Math.round(p * (sorted.length - 1))));
        return sorted[i];
    }

    /** 跨 tile 复核近水：tile 内适配器看不到相邻 tile，这里统一重算。 */
    private static void crossTileNearWater(SurfaceVisualInput[] inputs, boolean[] water,
                                           int cols, int rows) {
        SurfaceVisualInput[] fixed = inputs.clone();
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                boolean near = false;
                for (int dz = -1; dz <= 1 && !near; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        int ni = i + dx, nj = j + dz;
                        if (ni < 0 || nj < 0 || ni >= cols || nj >= rows) continue;
                        if (water[nj * cols + ni]) { near = true; break; }
                    }
                }
                fixed[j * cols + i] = inputs[j * cols + i].withNearWater(near);
            }
        }
        System.arraycopy(fixed, 0, inputs, 0, inputs.length);
    }

    private static double light(SurfaceVisualInput in) {
        double gx = -in.aspectX() * in.slope();
        double gz = -in.aspectZ() * in.slope();
        double nx = -gx, ny = 1.0, nz = -gz;
        double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
        double lx = -0.45, ly = 0.75, lz = -0.45;
        double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
        double dot = (nx * lx + ny * ly + nz * lz) / (nl * ll);
        return 0.52 + 0.48 * Math.max(0.0, dot);
    }

    // ==================== 渲染 ====================

    private static BufferedImage renderClasses(Grid g) {
        BufferedImage img = new BufferedImage(g.cols() * g.scale(), g.rows() * g.scale(),
                BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < g.rows(); j++) {
            for (int i = 0; i < g.cols(); i++) {
                int k = j * g.cols() + i;
                Decision d = g.decisions()[k];
                int base = classColor(d.surfaceClass());
                if (d.surfaceClass() == SurfaceClass.WATER_BED) base = C_WATER;
                shade(img, i, j, g.scale(), base, g.lights()[k]);
            }
        }
        return img;
    }

    private static BufferedImage renderBlocks(Grid g) {
        BufferedImage img = new BufferedImage(g.cols() * g.scale(), g.rows() * g.scale(),
                BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < g.rows(); j++) {
            for (int i = 0; i < g.cols(); i++) {
                int k = j * g.cols() + i;
                Decision d = g.decisions()[k];
                int base = d.surfaceClass() == SurfaceClass.WATER_BED
                        ? C_WATER : BlockPalette.rgb(d.blockId());
                shade(img, i, j, g.scale(), base, g.lights()[k]);
            }
        }
        return img;
    }

    /** 侧视剖面：每个出现的树种取第一棵，按方块布局画出 X-Y 投影（看主干/分枝/冠层形态）。 */
    private static BufferedImage renderProfiles(Grid g) {
        List<TreePlacement> samples = new ArrayList<>();
        for (TreeSpecies s : TreeSpecies.values()) {
            for (TreePlacement t : g.trees()) {
                if (t.species() == s) { samples.add(t); break; }
            }
        }
        if (samples.isEmpty()) return new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        int panel = 150;
        int pxPerBlock = 6;
        BufferedImage img = new BufferedImage(samples.size() * panel, panel,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D gr = img.createGraphics();
        gr.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (int idx = 0; idx < samples.size(); idx++) {
            TreePlacement t = samples.get(idx);
            int ox = idx * panel;
            int groundPy = panel - 16;
            gr.setColor(new Color(0xE8F0F8));
            gr.fillRect(ox, 0, panel, panel);
            gr.setColor(new Color(0x8B7A5A));
            gr.fillRect(ox, groundPy, panel, 16);
            int bx = (int) Math.floor(t.anchorWx() * g.window().cellBlocks());
            int bz = (int) Math.floor(t.anchorWz() * g.window().cellBlocks());
            for (TreeBlock b : t.blocks()) {
                // 侧视取树中心剖面（|z-bz|<=1），否则前后叶簇叠加会把枝干全遮住。
                if (Math.abs(b.z() - bz) > 1) continue;
                int px = ox + panel / 2 + (b.x() - bx) * pxPerBlock;
                int py = groundPy - (b.y() - t.baseY()) * pxPerBlock;
                if (px < ox || px >= ox + panel) continue;
                int color;
                if (b.block().endsWith("_log")) color = 0x6B4A2E;
                else if (b.block().contains("roots")) color = 0x5A3A2A;
                else color = speciesColor(t.species());
                gr.setColor(new Color(color));
                gr.fillRect(px, py - pxPerBlock, pxPerBlock, pxPerBlock);
            }
            gr.setColor(Color.BLACK);
            gr.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            gr.drawString(t.species() + " h=" + t.stats().height(), ox + 4, 14);
        }
        gr.dispose();
        return img;
    }

    private static BufferedImage renderTrees(Grid g) {
        BufferedImage img = renderBlocks(g);
        Graphics2D gr = img.createGraphics();
        gr.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double pxPerCell = g.scale();
        for (TreePlacement t : g.trees()) {
            int cx = (t.anchorWx() - g.window().originX()) * g.scale() + g.scale() / 2;
            int cz = (t.anchorWz() - g.window().originZ()) * g.scale() + g.scale() / 2;
            double rCells = t.stats().canopyRadius() / g.window().cellBlocks();
            int r = Math.max(2, (int) Math.round(rCells * pxPerCell));
            int rgb = speciesColor(t.species());
            gr.setColor(new Color(rgb | 0x66000000, true));
            gr.fillOval(cx - r, cz - r, r * 2, r * 2);
            gr.setColor(new Color(0xFF1E1E1E, true));
            gr.fillOval(cx - 1, cz - 1, 3, 3);
        }
        gr.dispose();
        return img;
    }

    private static void shade(BufferedImage img, int i, int j, int scale, int rgb, double light) {
        int r = (int) Math.round(((rgb >> 16) & 0xFF) * light);
        int g = (int) Math.round(((rgb >> 8) & 0xFF) * light);
        int b = (int) Math.round((rgb & 0xFF) * light);
        int v = (255 << 24) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
        for (int py = 0; py < scale; py++) {
            for (int px = 0; px < scale; px++) {
                img.setRGB(i * scale + px, j * scale + py, v);
            }
        }
    }

    private static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }

    private static int classColor(SurfaceClass c) {
        return switch (c) {
            case CLIFF -> C_CLIFF;
            case SCREE -> C_SCREE;
            case ALLUVIUM -> C_ALLUVIUM;
            case SOIL -> C_SOIL;
            case DRY -> C_DRY;
            case SNOW -> C_SNOW;
            case WATER_BED -> C_WATER_BED;
        };
    }

    private static int speciesColor(TreeSpecies s) {
        return switch (s) {
            case OAK -> 0x5A7A3A;
            case BIRCH -> 0x9ABF7A;
            case SPRUCE -> 0x3A5A3A;
            case JUNGLE -> 0x4A7A2A;
            case ACACIA -> 0xA8904A;
            case DARK_OAK -> 0x4A5A2A;
            case MANGROVE -> 0x3A6A4A;
            case CHERRY -> 0xE8A0B8;
        };
    }

    private static void save(BufferedImage img, File file) throws Exception {
        ImageIO.write(img, "png", file);
    }

    // ==================== 摘要 ====================

    private static String summary(Grid g) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "window=(%d,%d) tiles=%dx%d cells=%dx%d cellBlocks=%.2f%n",
                g.window().originX(), g.window().originZ(), g.window().tilesX(),
                g.window().tilesZ(), g.cols(), g.rows(), g.window().cellBlocks()));
        int total = g.cols() * g.rows();
        sb.append("classes:");
        SurfaceClass[] all = SurfaceClass.values();
        for (int i = 0; i < all.length; i++) {
            sb.append(String.format(Locale.ROOT, " %s=%.1f%%",
                    all[i], 100.0 * g.classCounts()[i] / total));
        }
        sb.append('\n');
        sb.append(String.format(Locale.ROOT, "trees=%d perCell=%.3f logBlocks=%d leafBlocks=%d%n",
                g.trees().size(), g.trees().size() / (double) total, g.logBlocks(), g.leafBlocks()));
        sb.append("species:");
        TreeSpecies[] sp = TreeSpecies.values();
        for (int i = 0; i < sp.length; i++) {
            if (g.speciesCounts()[i] > 0) {
                sb.append(String.format(Locale.ROOT, " %s=%d", sp[i], g.speciesCounts()[i]));
            }
        }
        sb.append('\n');
        Stats st = g.stats();
        sb.append(String.format(Locale.ROOT,
                "stats: regolith P10/P50/P90=%.2f/%.2f/%.2f humidityP50=%.2f precipP50=%.2f "
                        + "slope P50/P90=%.2f/%.2f tempP50=%.2f%n",
                st.regolithP10(), st.regolithP50(), st.regolithP90(),
                st.humidityP50(), st.precipitationP50(),
                st.slopeP50(), st.slopeP90(), st.temperatureP50()));
        // 本探针只跑 ParticleTile.build（侵蚀/地形 tile），不跑水文写回（writeSurfaceWater
        // 在 GeoGenesisTerrain.getChunkCells 的完整 chunk 生成路径里）。因此 SurfaceTile 的
        // waterKind/waterDepth/mask 保持默认，WATER_BED 恒 0% 是输入边界，不是分类器 bug。
        sb.append("note: WATER_BED=0% 是因为本探针未跑水文写回；"
                + "生产 getChunkCells 路径会写回 waterKind/mask，河道/湖/海届时显示 WATER_BED。\n");
        return sb.toString();
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        double strength = 1.0;
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "surface-visual-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(),
                (float) strength, true, "probe:surface-visual", profile);
        return new ProcessContext(def);
    }
}
