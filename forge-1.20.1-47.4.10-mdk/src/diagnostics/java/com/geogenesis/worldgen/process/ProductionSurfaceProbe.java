package com.geogenesis.worldgen.process;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.generator.SurfaceColumnWater;
import com.geogenesis.worldgen.terrain.WaterSurfaceUnifier;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.ColumnFacts;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockProjector;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * <b>完整生产路径</b> block 级地表分类探针（2026-12-28 新建）。
 *
 * <p>旧 {@code SurfaceVisualProbe} 直接 {@code ParticleTile.build}，不含水文写回/沉积/首块高度回写，
 * 不能作为生产地表验收证据。本探针走 {@code GeoGenesisTerrain.getChunkCells}（含侵蚀 + 水文），
 * 用与落块完全相同的 {@link SurfaceColumnWater} + {@link SurfaceBlockProjector} 生成逐 block 分类。</p>
 *
 * <pre>{@code gradlew runProductionSurfaceProbe -PprobeArgs="seed,cx,cz,size"}</pre>
 */
public final class ProductionSurfaceProbe {

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : 9139912035078620160L;
        int cx = a.length >= 2 ? Integer.parseInt(a[1]) : -300;
        int cz = a.length >= 3 ? Integer.parseInt(a[2]) : 850;
        int size = a.length >= 4 ? Integer.parseInt(a[3]) : 192;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            double hs = params.horizontalScale();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);

            int ox = cx - size / 2, oz = cz - size / 2;
            boolean hydro = terrain.riversEnabled();
            double sea = terrain.seaLevel();
            var rt = gen.processRuntime();

            Map<Long, SurfaceColumnWater.Plan> plans = new HashMap<>();
            for (int chunkZ = Math.floorDiv(oz, 16); chunkZ <= Math.floorDiv(oz + size - 1, 16); chunkZ++) {
                for (int chunkX = Math.floorDiv(ox, 16); chunkX <= Math.floorDiv(ox + size - 1, 16); chunkX++) {
                    Cell[] cells = terrain.getChunkCells(chunkX, chunkZ);
                    int[] unified = WaterSurfaceUnifier.unifiedTops(cells, sea, hydro);
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            Cell c = cells[lx * 16 + lz];
                            double g = terrain.clampNaturalSurface(c.height);
                            c.riverSurfaceY = terrain.clampNaturalSurface(c.riverSurfaceY);
                            c.riverLipY = terrain.clampNaturalSurface(c.riverLipY);
                            SurfaceColumnWater.Plan p = SurfaceColumnWater.plan(
                                    c, hydro, unified[lx * 16 + lz], sea, g, c.riverSurfaceY, c.riverLipY);
                            long key = (((long) (chunkX * 16 + lx)) << 32) ^ ((chunkZ * 16 + lz) & 0xFFFFFFFFL);
                            plans.put(key, p);
                        }
                    }
                }
            }

            Map<Long, SurfaceTile> tiles = new HashMap<>();
            SurfaceBlockProjector projector = new SurfaceBlockProjector(hs, (wx, wz) -> {
                int ax = Math.floorDiv(wx, 48) * 48, az = Math.floorDiv(wz, 48) * 48;
                long k = (((long) (ax / 48)) << 32) ^ ((az / 48) & 0xFFFFFFFFL);
                if (!tiles.containsKey(k)) tiles.put(k, rt.surfaceTileIfCached(ax, az));
                return tiles.get(k);
            }, rt.context()::snowLineE);

            int n = SurfaceBlockClassifier.SurfaceClass.values().length;
            long[] cls = new long[n];
            long waterCols = 0;
            long unfillableCols = 0;       // 标了灌水但整数水块为 0 的列（水面齐平干梁/填水缺口）
            long aboveWaterCols = 0;       // 灌水标记但 groundY >= waterSurfaceY
            long sameFloorCols = 0;        // groundY < waterSurfaceY 但同整数层放不下水
            Map<String, Long> blocks = new TreeMap<>();
            double[][] heights = new double[size][size];
            double[] slopes = new double[size * size];
            double[] trueSlopes = new double[size * size];
            int slopeAt = 0;
            long[] bySlope = new long[4];
            long inflated = 0;
            int[][] classes = new int[size][size];
            String[][] blockIds = new String[size][size];

            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    int bx = ox + i, bz = oz + j;
                    long key = (((long) bx) << 32) ^ (bz & 0xFFFFFFFFL);
                    SurfaceColumnWater.Plan p = plans.get(key);
                    ColumnFacts f = p.facts();
                    heights[i][j] = f.groundY();
                    if (f.underwater()) waterCols++;
                    if (p.water() && p.waterTopBlock() <= p.surfaceY()) {
                        unfillableCols++;
                        if (p.waterTop() <= (double) p.surfaceY()) aboveWaterCols++; else sameFloorCols++;
                    }
                    SurfaceBlockClassifier.Decision d = projector.decision(bx, bz, f);
                    if (d == null) {
                        classes[i][j] = -1;
                        continue;
                    }
                    SurfaceVisualInput sample = projector.sample(bx, bz, f);
                    double tileSlope = sample == null ? 0.0 : sample.slope();
                    slopes[slopeAt] = tileSlope;
                    trueSlopes[slopeAt++] = Double.NaN; // 第二遍按最终 Cell.height 计算真实坡度
                    int bucket = tileSlope < 0.14 ? 0 : tileSlope < 0.38 ? 1 : tileSlope < 0.65 ? 2 : 3;
                    bySlope[bucket]++;
                    cls[d.surfaceClass().ordinal()]++;
                    classes[i][j] = d.surfaceClass().ordinal();
                    blockIds[i][j] = d.blockId();
                    blocks.merge(String.valueOf(d.blockId()), 1L, Long::sum);
                }
            }
            int slopeIdx = 0;
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    double trueSlope = 0.0;
                    if (i > 0 && i < size - 1 && j > 0 && j < size - 1) {
                        double gx = (heights[i + 1][j] - heights[i - 1][j]) / 2.0;
                        double gz = (heights[i][j + 1] - heights[i][j - 1]) / 2.0;
                        trueSlope = Math.hypot(gx, gz);
                    }
                    trueSlopes[slopeIdx] = trueSlope;
                    if (slopes[slopeIdx] > Math.max(0.05, trueSlope) * 1.5) inflated++;
                    slopeIdx++;
                }
            }

            // 周期量化：相邻 block 分类翻转在偶/奇 x、z 上的比例；以及 96 blocks tile 接缝带内外的翻转率。
            long[][] flipsParity = new long[2][2]; // [dim 0=x 1=z][parity 0 even pos, 1 odd pos]
            long[][] flipsCount = new long[2][2];
            for (int i = 0; i < size - 1; i++) {
                for (int j = 0; j < size; j++) {
                    boolean diffX = classes[i][j] != classes[i + 1][j];
                    if (diffX) flipsParity[0][i & 1]++;
                    flipsCount[0][i & 1]++;
                    if (j < size - 1) {
                        boolean diffZ = classes[i][j] != classes[i][j + 1];
                        if (diffZ) flipsParity[1][j & 1]++;
                        flipsCount[1][j & 1]++;
                    }
                }
            }
            long seamDiff = 0, seamTotal = 0, innerDiff = 0, innerTotal = 0;
            for (int i = 1; i < size - 1; i++) {
                int bx = ox + i;
                boolean nearSeamX = Math.floorMod(bx - 95, 96) <= 4 || bx % 96 == 0;
                for (int j = 0; j < size; j++) {
                    if (classes[i][j] != classes[i - 1][j]) {
                        if (nearSeamX) seamDiff++; else innerDiff++;
                    }
                    if (nearSeamX) seamTotal++; else innerTotal++;
                }
            }

            StringBuilder sb = new StringBuilder();
            sb.append(String.format(java.util.Locale.ROOT,
                    "PROD SURFACE seed=%d center=(%d,%d) size=%d blocks hs=%.2f waterCols=%d (%.2f%%)%n",
                    seed, cx, cz, size, hs, waterCols, 100.0 * waterCols / (size * size)));
            for (SurfaceBlockClassifier.SurfaceClass c : SurfaceBlockClassifier.SurfaceClass.values()) {
                sb.append(String.format(java.util.Locale.ROOT, "  %-10s %6d (%5.2f%%)%n",
                        c.name(), cls[c.ordinal()], 100.0 * cls[c.ordinal()] / (size * size)));
            }
            sb.append(String.format(java.util.Locale.ROOT,
                    "  unfillableWaterCols=%d (aboveSurface=%d, sameFloor=%d) —— 应为 0%n",
                    unfillableCols, aboveWaterCols, sameFloorCols));
            sb.append("  top blockIds: ").append(topBlocks(blocks)).append('\n');
            double[] sCopy = java.util.Arrays.copyOf(slopes, slopeAt);
            double[] tCopy = java.util.Arrays.copyOf(trueSlopes, slopeAt);
            java.util.Arrays.sort(sCopy);
            java.util.Arrays.sort(tCopy);
            sb.append(String.format(java.util.Locale.ROOT,
                    "  slope tile P50/P90/P99=%.3f/%.3f/%.3f | trueCell P50/P90/P99=%.3f/%.3f/%.3f | tile>1.5*true cases=%d/%d%n",
                    pct(sCopy, 0.50), pct(sCopy, 0.90), pct(sCopy, 0.99),
                    pct(tCopy, 0.50), pct(tCopy, 0.90), pct(tCopy, 0.99), inflated, slopeAt));
            sb.append(String.format(java.util.Locale.ROOT,
                    "  class by tileSlope bins [<.14, .14-.38, .38-.65, >=.65] = %d/%d/%d/%d%n",
                    bySlope[0], bySlope[1], bySlope[2], bySlope[3]));
            sb.append(String.format(java.util.Locale.ROOT,
                    "  parity flip rate (x): even=%.4f odd=%.4f; (z): even=%.4f odd=%.4f%n",
                    rate(flipsParity[0][0], flipsCount[0][0]), rate(flipsParity[0][1], flipsCount[0][1]),
                    rate(flipsParity[1][0], flipsCount[1][0]), rate(flipsParity[1][1], flipsCount[1][1])));
            sb.append(String.format(java.util.Locale.ROOT,
                    "  96-block tile seam band flip rate: seam=%.4f interior=%.4f%n",
                    rate(seamDiff, seamTotal), rate(innerDiff, innerTotal)));

            File out = ProbePaths.outputDir("build/production-surface");
            Files.writeString(out.toPath().resolve("summary.txt"), sb.toString());
            ImageIO.write(mapImage(classes, blockIds), "png", new File(out, "production_surface_class.png"));
            ImageIO.write(colorMap(classes, blockIds, heights), "png", new File(out, "production_surface_color.png"));
            ImageIO.write(colorMap(classes, blockIds, heights), "jpg", new File(out, "production_surface_color.jpg"));
            System.out.print(sb);
            System.out.println("PRODUCTION SURFACE DONE");
        }
    }

    private static String topBlocks(Map<String, Long> blocks) {
        return blocks.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(10)
                .map(e -> e.getKey().replace("minecraft:", "") + "=" + e.getValue())
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static double rate(long a, long b) { return b == 0 ? 0.0 : (double) a / b; }

    private static double pct(double[] sorted, double p) {
        if (sorted.length == 0) return 0.0;
        return sorted[Math.max(0, Math.min(sorted.length - 1, (int) Math.round(p * (sorted.length - 1))))];
    }

    private static BufferedImage mapImage(int[][] classes, String[][] ids) {
        int size = classes.length;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        int[] palette = {0x8C8C8C, 0x9C8E78, 0xD8C288, 0x6FA84E, 0xC8A45C, 0xF2F6FA, 0x2F5F8F};
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                int c = classes[i][j] >= 0 && classes[i][j] < palette.length ? palette[classes[i][j]] : 0x222222;
                img.setRGB(i, j, c);
            }
        }
        return img;
    }

    /** 真实地表方块色 + 简单地形光照，供目检地形与上色是否对应。 */
    private static BufferedImage colorMap(int[][] classes, String[][] ids, double[][] h) {
        int size = classes.length;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                int rgb;
                if (classes[i][j] == SurfaceBlockClassifier.SurfaceClass.WATER_BED.ordinal()) {
                    rgb = 0x2E6FD6;
                } else {
                    rgb = blockColor(ids[i][j]);
                }
                int im = Math.max(0, i - 1), ip = Math.min(size - 1, i + 1);
                int jm = Math.max(0, j - 1), jp = Math.min(size - 1, j + 1);
                double dx = h[ip][j] - h[im][j];
                double dz = h[i][jp] - h[i][jm];
                double n = Math.sqrt(dx * dx + dz * dz + 1.0);
                double bright = (0.5 * dx + 0.70 + 0.5 * dz) / n;
                bright = Math.max(0.55, Math.min(1.25, bright * 1.15));
                int r = (int) Math.min(255, Math.round(((rgb >> 16) & 0xFF) * bright));
                int g = (int) Math.min(255, Math.round(((rgb >> 8) & 0xFF) * bright));
                int b = (int) Math.min(255, Math.round((rgb & 0xFF) * bright));
                img.setRGB(i, j, (r << 16) | (g << 8) | b);
            }
        }
        return img;
    }

    private static int blockColor(String id) {
        if (id == null) return 0x222222;
        return switch (id) {
            case "minecraft:grass_block" -> 0x6FA247;
            case "minecraft:dirt" -> 0x8B6547;
            case "minecraft:coarse_dirt" -> 0x8E7053;
            case "minecraft:podzol" -> 0x5C4630;
            case "minecraft:rooted_dirt" -> 0x866044;
            case "minecraft:sand" -> 0xE3D39B;
            case "minecraft:red_sand" -> 0xC86A3B;
            case "minecraft:sandstone" -> 0xD8C58C;
            case "minecraft:red_sandstone" -> 0xB65B34;
            case "minecraft:gravel" -> 0x9B958E;
            case "minecraft:stone" -> 0x8B8B8B;
            case "minecraft:andesite" -> 0x9A9A9A;
            case "minecraft:granite" -> 0xA88374;
            case "minecraft:calcite" -> 0xDADAD4;
            case "minecraft:basalt" -> 0x595959;
            case "minecraft:tuff" -> 0x6E6E66;
            case "minecraft:terracotta" -> 0xB26A49;
            case "minecraft:white_terracotta" -> 0xD8B9A6;
            case "minecraft:orange_terracotta" -> 0xC26B3A;
            case "minecraft:clay" -> 0x9FA6B2;
            case "minecraft:mud" -> 0x5B4B3A;
            case "minecraft:packed_mud" -> 0x8B7355;
            case "minecraft:moss_block" -> 0x5E7F3C;
            case "minecraft:snow_block" -> 0xF2F6FA;
            case "minecraft:powder_snow" -> 0xE6EEF5;
            default -> id.contains("terracotta") ? 0xA85A3C
                    : id.contains("sandstone") ? 0xCFBA84
                    : id.equals("minecraft:air") ? 0x222222 : 0x9A968A;
        };
    }

    private ProductionSurfaceProbe() {
    }
}
