package com.geogenesis.client.preview;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 2D 预览配色/光照探针：走预览大范围同一条 {@link ProgressiveSampler} 采样路径，
 * 用 {@link GeoPalette} + {@link MapRelief} 出各图层 PNG，用于目检升级效果。
 *
 * <pre>{@code
 * gradlew runPreviewMapProbe -PprobeArgs="seed cx cz size"
 * # 默认 12345, -100000, 160000, 512；输出 build/previewmap/
 * }</pre>
 */
public final class PreviewMapProbe {

    private static final GeoPalette.PreviewLayer[] LAYERS = {
            GeoPalette.PreviewLayer.ELEVATION,
            GeoPalette.PreviewLayer.TEMPERATURE,
            GeoPalette.PreviewLayer.HUMIDITY,
            GeoPalette.PreviewLayer.PRECIPITATION,
            GeoPalette.PreviewLayer.CONTINENTALITY,
            GeoPalette.PreviewLayer.RELIEF,
            GeoPalette.PreviewLayer.LATITUDE,
            GeoPalette.PreviewLayer.TERRAIN_TYPE,
            GeoPalette.PreviewLayer.SURFACE,
            GeoPalette.PreviewLayer.SNOW,
            GeoPalette.PreviewLayer.VEIN_MAP,
            GeoPalette.PreviewLayer.BIOME,
    };

    private PreviewMapProbe() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : 12345L;
        int cx = a.length >= 2 ? Integer.parseInt(a[1]) : -100000;
        int cz = a.length >= 3 ? Integer.parseInt(a[2]) : 160000;
        int size = a.length >= 4 ? Integer.parseInt(a[3]) : 512;
        boolean precise = a.length >= 5 && "precise".equalsIgnoreCase(a[4].trim());

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            HeightProfile profile = HeightProfile.v2();
            CellGenerator gen = new CellGenerator(params, profile, true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            HeightCurve hc = terrain.heightCurve();
            GeoPalette.setSeaLevel((int) Math.round(hc.seaLevelY()));
            double[] er = params.elevationERange();
                GeoPalette.setElevationYRange(hc.heightFromE(er[0]), hc.heightFromE(er[1]));

            int originX = cx - size / 2;
            int originZ = cz - size / 2;
            TerrainMapRenderer.PixelSource source;
            String mode;
            boolean complete = true;
            double bpp = 1.0;
            if (precise) {
                // 游戏内精确档同一条生产链：逐 chunk getChunkCells（含侵蚀/水文）。
                Map<Long, Cell[]> chunks = new HashMap<>();
                for (int czChunk = Math.floorDiv(originZ, 16);
                     czChunk <= Math.floorDiv(originZ + size - 1, 16); czChunk++) {
                    for (int cxChunk = Math.floorDiv(originX, 16);
                         cxChunk <= Math.floorDiv(originX + size - 1, 16); cxChunk++) {
                        Cell[] cells = terrain.getChunkCells(cxChunk, czChunk);
                        if (cells != null) chunks.put(pack(cxChunk, czChunk), cells);
                    }
                }
                source = (px, py, wx, wz) -> {
                    Cell[] cells = chunks.get(pack(wx >> 4, wz >> 4));
                    return cells == null ? null : cells[(wx & 15) * 16 + (wz & 15)];
                };
                mode = "precise chunks=" + chunks.size();
            } else {
                int grid = Math.max(64, Math.min(size, 512));
                ProgressiveSampler sampler = new ProgressiveSampler(grid, grid);
                long id = seed * 31 + originX * 131L + originZ;
                sampler.reset(terrain, originX, originZ, size, size, id, false);
                long deadline = System.currentTimeMillis() + 180_000;
                while (!sampler.isComplete() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(50);
                }
                TerrainFieldData d = sampler.data();
                if (d == null) throw new IllegalStateException("ProgressiveSampler 无数据");
                int gw = d.gridW, gh = d.gridH;
                Cell reuse = new Cell();
                source = (px, py, wx, wz) -> d.toDisplayCell(
                        Math.min(gw - 1, px * gw / size),
                        Math.min(gh - 1, py * gh / size), reuse);
                mode = "large grid=" + gw + "x" + gh + " complete=" + sampler.isComplete();
                bpp = size / (double) gw;
                complete = sampler.isComplete();
            }
            File out = ProbePaths.outputDir(precise ? "build/previewmap-precise" : "build/previewmap");
            StringBuilder summary = new StringBuilder(String.format(Locale.ROOT,
                    "seed=%d view=(%d,%d) size=%d %s%n", seed, originX, originZ, size, mode));

            double minE = 1e9, maxE = -1e9, minY = 1e9, maxY = -1e9;
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    Cell c = source.cellAt(px, py, originX + px, originZ + py);
                    if (c != null) {
                        minE = Math.min(minE, c.e);
                        maxE = Math.max(maxE, c.e);
                        minY = Math.min(minY, c.height);
                        maxY = Math.max(maxY, c.height);
                    }
                }
            }
            summary.append(String.format(Locale.ROOT,
                    "e=%.3f..%.3f height=%.1f..%.1f%n", minE, maxE, minY, maxY));

            int minYArg = profile.surfaceMinY();
            int maxYArg = profile.surfaceMaxY();
            for (GeoPalette.PreviewLayer layer : LAYERS) {
                try {
                    int[] rgb = new int[size * size];
                    boolean shade = true;
                    int painted = TerrainMapRenderer.paint(size, size, originX, originZ, bpp,
                            layer, minYArg, maxYArg, shade, true,
                            source,
                            null,
                            (px, py, color) -> rgb[py * size + px] = color);
                    BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
                    for (int py = 0; py < size; py++) {
                        for (int px = 0; px < size; px++) {
                            img.setRGB(px, py, rgb[py * size + px]);
                        }
                    }
                    String name = layer.name().toLowerCase(Locale.ROOT);
                    ImageIO.write(img, "png", new File(out, name + ".png"));
                    summary.append(String.format(Locale.ROOT, "%s painted=%d%n", name, painted));
                } catch (Throwable t) {
                    // BIOME 等图层依赖 MC 注册表（探针无 Bootstrap）——跳过并说明，不影响其余图层。
                    summary.append(layer.name()).append(" SKIP: ").append(t).append('\n');
                }
            }
            Files.writeString(out.toPath().resolve("summary.txt"), summary.toString());
            System.out.print(summary);
            if (!complete) throw new IllegalStateException("采样超时");
            System.out.println("PREVIEW MAP PASS");
        }
    }

    private static long pack(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }
}
