package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;
import com.geogenesis.worldgen.terrain.TerrainScale;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 局部河面体素台阶取证（生产 Cell，不求解额外 region）：采样生产 {@code getChunkCells}，
 * 检查窗口内河格的水面：
 * <ul>
 *   <li><b>判 FAIL</b>：内陆河列（侵蚀地面 &gt; 海平面+2 blocks）却被发布成海平面水面——
 *       这类列会被 {@code SurfaceColumnWater.ocean} 按床面误判为海洋列并灌到海平面，
 *       与相邻河列形成两格以上的体素水墙（实测 (951,710) top=62 vs (951,711) top=64）。</li>
 *   <li>相邻河格顶面差 ≥2 的对数与明细（信息；真实瀑布/陡坎也会命中，不据此判失败）。</li>
 * </ul>
 * 可选 {@code -Dgeogenesis.probeMaps=true} 打印水柱顶面/床面/侵蚀地面 ASCII 图。
 *
 * <pre>{@code gradlew runRiverLocalStepProbe -PprobeArgs="seed,cx1,cz1,half1[,cx2,cz2,half2...]"}</pre>
 */
public final class RiverLocalStepProbe {
    private RiverLocalStepProbe() { }

    /** 相邻河格允许的最大水柱顶面差（1 = MC 阶梯；≥2 即水墙）。 */
    private static final int MAX_TOP_GAP = 1;

    private record Col(double surface, double bed, double eroded, int top) { }
    private record Step(int ax, int az, int bx, int bz, Col a, Col b) {
        double diff() { return Math.abs(a.surface() - b.surface()); }
        int topGap() { return Math.abs(a.top() - b.top()); }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].contains(",")) args = args[0].split(",");
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9139912035078620160L;
        List<int[]> windows = new ArrayList<>();
        for (int i = 1; i + 2 < args.length; i += 3) {
            windows.add(new int[]{Integer.parseInt(args[i]), Integer.parseInt(args[i + 1]),
                    Integer.parseInt(args[i + 2])});
        }
        if (windows.isEmpty()) windows.add(new int[]{942, 712, 16});
        boolean maps = Boolean.getBoolean("geogenesis.probeMaps");
        boolean fail = false;
        Map<Long, Cell[]> chunks = new HashMap<>();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            for (int[] w : windows) {
                int cx = w[0], cz = w[1], half = w[2];
                int x0 = cx - half, x1 = cx + half, z0 = cz - half, z1 = cz + half;
                Map<Long, Col> surf = new HashMap<>();
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        int chx = x >> 4, chz = z >> 4;
                        long ck = ((long) chx << 32) ^ (chz & 0xffffffffL);
                        Cell[] cs = chunks.get(ck);
                        if (cs == null) {
                            cs = terrain.getChunkCells(chx, chz);
                            chunks.put(ck, cs);
                        }
                        Cell c = cs[Math.floorMod(x, 16) * 16 + Math.floorMod(z, 16)];
                        if (c != null && c.riverType != 0 && !c.isLake && !c.lakeMask
                                && c.riverSurfaceY > c.height) {
                            surf.put((((long) x) << 32) ^ (z & 0xffffffffL), new Col(
                                    c.riverSurfaceY, c.height,
                                    terrain.heightCurve().heightFromE(c.e),
                                    TerrainScale.waterTopBlock(c.riverSurfaceY)));
                        }
                    }
                }
                List<Step> steps = new ArrayList<>();
                int walls = 0;
                List<Col> misclassified = new ArrayList<>();
                double seaLevel = terrain.seaLevel();
                for (Map.Entry<Long, Col> e : surf.entrySet()) {
                    Col c = e.getValue();
                    // 缺陷判据：内陆河列（侵蚀地面明显高于海平面）却被发布成海平面水面。
                    // 这是 SurfaceColumnWater.ocean 按床面误判海洋列的直接后果（体素水墙的根因）。
                    if (Math.abs(c.surface() - seaLevel) < 1e-6 && c.eroded() > seaLevel + 2.0) {
                        misclassified.add(c);
                    }
                    int x = (int) (e.getKey() >> 32);
                    int z = (int) (long) e.getKey();
                    Col a = c;
                    for (int[] d : new int[][]{{1, 0}, {0, 1}}) {
                        Col b = surf.get((((long) (x + d[0])) << 32) ^ ((z + d[1]) & 0xffffffffL));
                        if (b == null) continue;
                        if (Math.abs(b.surface() - a.surface()) <= 0.05) continue;
                        Step s = new Step(x, z, x + d[0], z + d[1], a, b);
                        if (s.topGap() > MAX_TOP_GAP) walls++;
                        steps.add(s);
                    }
                }
                steps.sort((p, q) -> Double.compare(q.diff(), p.diff()));
                boolean pass = misclassified.isEmpty();
                fail |= !pass;
                System.out.printf("LOCAL STEP seed=%d center=(%d,%d) half=%d riverCells=%d "
                                + "pairs>0.05=%d topGap>=2(含瀑布)=%d seaLevelMisclassified=%d => %s%n",
                        seed, cx, cz, half, surf.size(), steps.size(), walls,
                        misclassified.size(), pass ? "PASS" : "FAIL");
                for (Col c : misclassified) {
                    System.out.printf("  SEA-MISCLASS surf=%.4f eroded=%.2f bed=%.2f top=%d%n",
                            c.surface(), c.eroded(), c.bed(), c.top());
                    if (misclassified.indexOf(c) >= 8) break;
                }
                int shown = 0;
                for (Step s : steps) {
                    if (s.topGap() <= MAX_TOP_GAP) continue;
                    System.out.printf("  WALL ( %d,%d surf=%.4f top=%d bed=%.2f ero=%.2f ) <-> "
                                    + "( %d,%d surf=%.4f top=%d bed=%.2f ero=%.2f ) dSurf=%.4f topGap=%d%n",
                            s.ax, s.az, s.a.surface(), s.a.top(), s.a.bed(), s.a.eroded(),
                            s.bx, s.bz, s.b.surface(), s.b.top(), s.b.bed(), s.b.eroded(),
                            s.diff(), s.topGap());
                    if (++shown >= 12) break;
                }
                if (maps) printMaps(terrain, chunks, surf, x0, x1, z0, z1);
            }
        }
        if (fail) System.exit(1);
    }

    private static void printMaps(GeoGenesisTerrain terrain, Map<Long, Cell[]> chunks,
                                  Map<Long, Col> surf, int x0, int x1, int z0, int z1) {
        System.out.println("WATER TOP BLOCK map (##=no water, lake excluded):");
        for (int z = z0; z <= z1; z++) {
            StringBuilder row = new StringBuilder(String.format("  z=%4d ", z));
            for (int x = x0; x <= x1; x++) {
                Col c = surf.get((((long) x) << 32) ^ (z & 0xffffffffL));
                row.append(c == null ? " ##" : String.format(" %02d", c.top()));
            }
            System.out.println(row);
        }
        System.out.println("BED / ERODED Y map (rounded: bed/eroded):");
        for (int z = z0; z <= z1; z++) {
            StringBuilder row = new StringBuilder(String.format("  z=%4d ", z));
            for (int x = x0; x <= x1; x++) {
                Col c = surf.get((((long) x) << 32) ^ (z & 0xffffffffL));
                if (c != null) {
                    row.append(String.format(" %d/%d", (int) Math.round(c.bed()),
                            (int) Math.round(c.eroded())));
                } else {
                    int chx = x >> 4, chz = z >> 4;
                    Cell[] cs = chunks.get(((long) chx << 32) ^ (chz & 0xffffffffL));
                    Cell cell = cs == null ? null : cs[Math.floorMod(x, 16) * 16 + Math.floorMod(z, 16)];
                    row.append(cell == null ? " ##" : String.format(" %d",
                            (int) Math.round(cell.height)));
                }
            }
            System.out.println(row);
        }
    }
}
