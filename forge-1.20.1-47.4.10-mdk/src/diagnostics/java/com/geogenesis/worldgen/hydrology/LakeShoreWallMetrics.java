package com.geogenesis.worldgen.hydrology;

import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainScale;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 湖岸水墙度量（只读生产 {@link Cell}，落块口径；取证探针与门禁探针共用同一把尺）。
 *
 * <p><b>定义</b>：湖格 a 的水块占据 Y ∈ (floor(a.height), top(a)]（`top` 按原版 {@code y < level} 口径，
 * 即水面连续高度 → 最高水方块）。4 邻格 b 在这些 Y 上若是空气，该水块侧面就<b>外露</b>。
 * b 的实心顶 {@code solidTop(b) = top(b) if wet else floor(b.height)}（湿格的水面之上才是空气）。
 * 外露层数 {@code blocks = top(a) − max(solidTop(b), floor(a.height))}，≥ 1 记为一条墙。</p>
 *
 * <ul>
 *   <li>b 干 ⇒ <b>干墙</b>（湖水侧面直接贴着更低的干地）；</li>
 *   <li>b 湿且水面低 ≥1 块 ⇒ <b>落差墙</b>（两个水位的水直接相贴，无陆地隔开）。</li>
 * </ul>
 *
 * <p>每个湖格用<b>自己的</b>水面 —— 多水位水体连成同一分量时，不得拿分量最高水位去量全部岸
 * （取证探针曾因此把 119.22 水位的岸按 128.39 报成 9 块墙）。</p>
 *
 * <p>「落块补洞」：复刻 {@code WaterSurfaceUnifier} 的同 chunk 8 邻湿列 ≥5 且邻面高于地面 ⇒
 * 该干列会被灌平。这类墙带 {@code patched} 标志，不计入外露。</p>
 */
public final class LakeShoreWallMetrics {
    /** 4 邻偏移（探针诊断可复用）。 */
    public static final int[] DX_D = {1, -1, 0, 0};
    public static final int[] DZ_D = {0, 0, 1, -1};
    private static final int[] DX = DX_D;
    private static final int[] DZ = DZ_D;
    private static final double SEA = HeightProfile.v2().seaLevelY();

    private LakeShoreWallMetrics() { }

    /** 一条外露的水块侧面（一条 4 邻接边）。{@code x/z} 为窗口内下标，{@code nx/nz} 为邻格。 */
    public record Wall(int x, int z, int nx, int nz, double surface, double otherHeight,
                       int blocks, boolean otherWet, boolean patched) { }

    /** 汇总。{@code dry*} 干墙、{@code wet*} 落差墙、{@code patched} 会被落块补洞灌平的干墙。 */
    public record Summary(int dryPairs, int dryBlocks, int dryMax,
                          int wetPairs, int wetBlocks, int wetMax, int patched) {
        public int exposedPairs() {
            return dryPairs + wetPairs;
        }

        public int exposedMax() {
            return Math.max(dryMax, wetMax);
        }

        public String line() {
            return String.format(Locale.ROOT,
                    "干墙=%d对/%d块(最大%d块) 落差墙=%d对/%d块(最大%d块) 补洞灌平=%d对",
                    dryPairs, dryBlocks, dryMax, wetPairs, wetBlocks, wetMax, patched);
        }
    }

    /** 可累加的汇总（按水位分组 / 整窗合计都用它）。 */
    public static final class Tally {
        private int dryPairs, dryBlocks, dryMax, wetPairs, wetBlocks, wetMax, patched;

        public void add(Wall w) {
            if (w.patched()) {
                patched++;
            } else if (w.otherWet()) {
                wetPairs++;
                wetBlocks += w.blocks();
                wetMax = Math.max(wetMax, w.blocks());
            } else {
                dryPairs++;
                dryBlocks += w.blocks();
                dryMax = Math.max(dryMax, w.blocks());
            }
        }

        public Summary summary() {
            return new Summary(dryPairs, dryBlocks, dryMax, wetPairs, wetBlocks, wetMax, patched);
        }
    }

    /**
     * 采样窗口内的生产 Cell（{@code getChunkCells}，[x][z]），窗口外为 null。
     * 行主序为 {@code cells[lx * 16 + lz]}，与生成器一致。
     */
    public static Cell[][] sampleCells(GeoGenesisTerrain terrain, int ox, int oz, int size) {
        Cell[][] g = new Cell[size][size];
        for (int chunkZ = Math.floorDiv(oz, 16); chunkZ <= Math.floorDiv(oz + size - 1, 16); chunkZ++) {
            for (int chunkX = Math.floorDiv(ox, 16); chunkX <= Math.floorDiv(ox + size - 1, 16); chunkX++) {
                Cell[] cells = terrain.getChunkCells(chunkX, chunkZ);
                if (cells == null) continue;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int px = chunkX * 16 + lx - ox, pz = chunkZ * 16 + lz - oz;
                        if (px >= 0 && pz >= 0 && px < size && pz < size) {
                            g[px][pz] = cells[lx * 16 + lz];
                        }
                    }
                }
            }
        }
        return g;
    }

    /** 落块口径是否出水（与 {@code SurfaceColumnWater.plan} 同式：最高水方块须高于地面方块）。 */
    public static boolean wet(Cell c) {
        boolean river = c.riverType != 0 && c.riverSurfaceY > c.height + 1e-9;
        boolean ocean = seaWet(c);
        if (!river && !ocean) return false;
        double s = ocean ? SEA : c.riverSurfaceY;
        return TerrainScale.waterTopBlock(s) > (int) Math.floor(c.height);
    }

    /** 海洋列：必须放得下海面最高水方块；与海面同层的干滩是陆地。 */
    private static boolean seaWet(Cell c) {
        return TerrainScale.waterTopBlock(SEA) > (int) Math.floor(c.height);
    }

    /** 落块后的整数水面（最高一块水的 Y）；干格无意义。 */
    public static int top(Cell c) {
        double s = seaWet(c) ? SEA : c.riverSurfaceY;
        return TerrainScale.waterTopBlock(s);
    }

    private static boolean lake(Cell c) {
        return c.lakeMask;
    }

    /** 河格（落块口径）：非湖、非海、`riverType != 0` 且水面高于地面（与 {@link #wet} 同式）。 */
    public static boolean river(Cell c) {
        return c.riverType != 0 && !c.lakeMask && !seaWet(c) && wet(c);
    }

    /**
     * 度量窗口内河格的 4 邻外露：以河格 a 的发布水面（{@code riverSurfaceY}）为顶，
     * 只看<b>干邻格</b>（{@code !wet(b)}）——湿邻（沿程降级 / 汇入湖海）是水流下的台阶，不算墙。
     * {@code blocks = top(a) − max(floor(b.height), floor(a.height)) ≥ 1} 记一条干墙；
     * 落块补洞会灌平的列带 {@code patched} 标志（同 {@link WaterSurfaceUnifier} 复刻）。
     */
    public static List<Wall> measureRivers(Cell[][] g, int ox, int oz) {
        int size = g.length;
        List<Wall> walls = new ArrayList<>();
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                Cell a = g[x][z];
                if (a == null || !river(a)) continue;
                int topA = top(a);
                int floorA = (int) Math.floor(a.height);
                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d], nz = z + DZ[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size || g[nx][nz] == null) continue;
                    Cell b = g[nx][nz];
                    if (wet(b)) continue;
                    int blocks = topA - Math.max((int) Math.floor(b.height), floorA);
                    if (blocks < 1) continue;
                    int[] n = patchNeighbors(g, nx, nz, ox + nx, oz + nz);
                    boolean willPatch = n[0] >= 5 && n[1] > b.height + 1e-9;
                    walls.add(new Wall(x, z, nx, nz, a.riverSurfaceY, b.height, blocks, false, willPatch));
                }
            }
        }
        walls.sort(Comparator.comparingInt(Wall::blocks).reversed());
        return walls;
    }

    /**
     * 度量窗口内全部湖格的 4 邻外露（含带 {@code patched} 标志的）。
     *
     * @param g 窗口 Cell（[x][z]）
     * @return 全部墙，按严重度（层数）降序
     */
    public static List<Wall> measure(Cell[][] g, int ox, int oz) {
        int size = g.length;
        List<Wall> walls = new ArrayList<>();
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                Cell a = g[x][z];
                if (a == null || !lake(a)) continue;
                int topA = top(a);
                int floorA = (int) Math.floor(a.height);
                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d], nz = z + DZ[d];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size || g[nx][nz] == null) continue;
                    Cell b = g[nx][nz];
                    boolean wetB = wet(b);
                    int solidTop = wetB ? top(b) : (int) Math.floor(b.height);
                    int blocks = topA - Math.max(solidTop, floorA);
                    if (blocks < 1) continue;
                    boolean willPatch = false;
                    if (!wetB) {
                        int[] n = patchNeighbors(g, nx, nz, ox + nx, oz + nz);
                        willPatch = n[0] >= 5 && n[1] > b.height + 1e-9;
                    }
                    walls.add(new Wall(x, z, nx, nz, a.riverSurfaceY,
                            wetB ? (double) top(b) : b.height, blocks, wetB, willPatch));
                }
            }
        }
        walls.sort(Comparator.comparingInt(Wall::blocks).reversed());
        return walls;
    }

    /** 把墙累加进 tally；{@code surface} 非 null 时只统计该水位（容差 1e-6）的湖格发出的墙。 */
    public static Summary tally(List<Wall> walls, Double surface) {
        Tally t = new Tally();
        for (Wall w : walls) {
            if (surface != null && Math.abs(w.surface() - surface) > 1e-6) continue;
            t.add(w);
        }
        return t.summary();
    }

    /**
     * 复刻 {@code WaterSurfaceUnifier} 的同 chunk 8 邻湿列统计（以<b>干列</b>为中心）。
     *
     * @param bx   干列的窗口内下标
     * @param wx   干列的世界坐标
     * @return {湿邻数, 邻面最高整数水面（无湿邻为 Integer.MIN_VALUE）}
     */
    private static int[] patchNeighbors(Cell[][] g, int bx, int bz, int wx, int wz) {
        int size = g.length;
        int wetN = 0, hi = Integer.MIN_VALUE;
        int cx = Math.floorDiv(wx, 16), cz = Math.floorDiv(wz, 16);
        for (int di = -1; di <= 1; di++) {
            for (int dj = -1; dj <= 1; dj++) {
                if (di == 0 && dj == 0) continue;
                if (Math.floorDiv(wx + di, 16) != cx || Math.floorDiv(wz + dj, 16) != cz) continue;
                int nx = bx + di, nz = bz + dj;
                if (nx < 0 || nz < 0 || nx >= size || nz >= size || g[nx][nz] == null) continue;
                Cell c = g[nx][nz];
                if (!wet(c)) continue;
                wetN++;
                hi = Math.max(hi, top(c));
            }
        }
        return new int[]{wetN, hi};
    }

    /**
     * 一条墙周围的逐格图（21×11，中心 = 该墙的湖格）。
     * L=湖 ~=其他水 S=海；墙的湖格大写、干墙邻格 {@code #}、落差墙邻格 {@code %}；中 row 逐格列 地面 / 整数水面。
     */
    public static void patch(StringBuilder out, Cell[][] g, List<Wall> walls, Wall w) {
        int size = g.length;
        int lx = w.x(), lz = w.z();
        out.append(String.format(Locale.ROOT,
                "    逐格图（中心=该墙的湖格 窗口下标(%d,%d)，水面%.3f，墙高%d块）%n",
                lx, lz, w.surface(), w.blocks()));
        for (int dz = -5; dz <= 5; dz++) {
            StringBuilder symbols = new StringBuilder("      ");
            for (int dx = -10; dx <= 10; dx++) {
                int x = lx + dx, z = lz + dz;
                if (x < 0 || z < 0 || x >= size || z >= size || g[x][z] == null) {
                    symbols.append(' ');
                    continue;
                }
                Cell c = g[x][z];
                char ch = '.';
                if (wet(c)) ch = lake(c) ? 'L' : (c.height < SEA - 1e-9 ? 'S' : '~');
                boolean wallSide = false;
                for (Wall e : walls) {
                    if (e.patched()) continue;
                    if (e.x() == x && e.z() == z) wallSide = true;
                    if (e.nx() == x && e.nz() == z) ch = e.otherWet() ? '%' : '#';
                }
                if (wallSide && (ch == 'L' || ch == '~' || ch == 'S')) {
                    ch = Character.toUpperCase(ch);
                }
                symbols.append(ch);
            }
            out.append(symbols).append('\n');
        }
        out.append("    中 row 逐格（自 x-10 到 x+10；h=地面 s=整数水面，干格无 s）：\n");
        StringBuilder hs = new StringBuilder("      ");
        StringBuilder ss = new StringBuilder("      ");
        for (int dx = -10; dx <= 10; dx++) {
            int x = lx + dx;
            if (x < 0 || x >= size || g[x][lz] == null) {
                hs.append("        ");
                ss.append("        ");
                continue;
            }
            hs.append(String.format(Locale.ROOT, "%8.3f", g[x][lz].height));
            ss.append(wet(g[x][lz]) ? String.format(Locale.ROOT, "%8d", top(g[x][lz])) : "       -");
        }
        out.append(hs).append('\n').append(ss).append('\n');
    }
}
