package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics;
import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics.Summary;
import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics.Wall;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * 湖岸 / 河岸水墙门禁：生产 {@code getChunkCells} 发布的水格，其水块侧面不得外露于空气
 * （定义与尺子见 {@link LakeShoreWallMetrics}）。
 *
 * <p><b>为什么需要</b>（2026-12-26）：粗格 {@code STEP = 2 blocks} 给水身份，块级水面与地形存在
 * 亚块级差，落块是整块 ⇒ 水侧贴着低一整块的干地。两处治理、两处判据：</p>
 * <ul>
 *   <li><b>湖</b>（{@code LAKE_SHORE_FLOOD}，{@code ModelHydrologyProvider.buildShoreFlood}）：
 *       低于本湖水面、经 4 邻连通到基准湖、并入后不新增任何外露的干块并入湖（干墙 192 → 0 实测）。
 *       回归形态：洪泛失效/默认被关 ⇒ 干墙回归；改回闭合洪泛 ⇒ 穿过分水脊桥接多级湖（落差墙 323 对）。</li>
 *   <li><b>河</b>（{@code RIVER_TOP_CAP}，{@code ShoreFloodBuilder.capRiverTops}）：河格整数水面高过
 *       4 邻干格整块顶面 1 块时，把该格水面压到岸顶（与岸齐平）。实测标准图 A 河道窗 192² blocks：
 *       3973 个河格 70 对干墙 → 0（只改水面、不改河格掩码）。</li>
 * </ul>
 *
 * <p><b>判据</b>：① 尺子自测负控通过（湖 4 例 + 河 2 例）；② {@code geogenesis.lakeShoreFlood} 与
 * {@code geogenesis.riverTopCap} 默认开启；③ 窗口内湖格 ≥ {@value #MIN_LAKE_CELLS} 或河格 ≥
 * {@value #MIN_RIVER_CELLS}（防"窗口没水"空过），且**两类外露对数都必须是 0**。</p>
 *
 * <p>默认窗口（不带参数时）：seed 9139912035078620160 大湖/河湖交界/跨区边界窗（中心 (-980,920)，256 块）、
 * 同 seed 大湖内流窗（中心 (-300,850)，192 块）、seed 42 跨缝窗（96 块）、
 * 标准图 A 河道窗（中心 (-184,1013)，192 块）。2026-12-29 替换旧 lake-12345 / border-42：
 * schema 249「湖泊必须有河流汇入」后那两窗已干涸（6 / 0 格），覆盖判据会空过。</p>
 *
 * <pre>{@code
 * gradlew runLakeShoreWallProbe                                   // 默认四窗口
 * gradlew runLakeShoreWallProbe -PprobeArgs="seed,cx,cz,size[,tag];seed,cx,cz,size[,tag]"
 * }</pre>
 */
public final class LakeShoreWallProbe {
    /** 判据：每个窗口外露的水块侧面（干墙 + 落差墙）对数上限。 */
    private static final int MAX_EXPOSED_PAIRS = 0;
    /** 判据：窗口内湖格下限（达到才判湖）。 */
    private static final int MIN_LAKE_CELLS = 200;
    /** 判据：窗口内河格下限（达到才判河）。 */
    private static final int MIN_RIVER_CELLS = 200;
    /**
     * 默认窗口：大湖+河湖交界+跨区边界窗 · 大湖内流窗 · 跨 region 北缝窗 · 标准图 A 河道窗 ·
     * 用户实机河口坐标窗（SCHEMA 260；原 `(385,721)` 河面 103.433 vs 湖面 104.568 的 1 块落差墙）。
     * 旧 lake-12345 / border-42 在 schema 249 后干涸，已由两个当前有湖有河的窗口替换。
     * 旧 seam-42（42,-8616,-10752）在 schema 251（格点缓存键去碰撞，地形产出变化）后
     * 该窗口 0 湖 0 河 < 200 下限，改为同为跨 region 北缝（z=1024）且有河的 seam-9139。
     */
    private static final String DEFAULT_WINDOWS =
            "9139912035078620160,-980,920,256,lake-9139;"
                    + "9139912035078620160,-300,850,192,lake-9139-int;"
                    + "9139912035078620160,-900,1068,100,seam-9139;"
                    + "9139912035078620160,-184,1013,192,stdA-riv;"
                    + "9139912035078620160,385,721,64,user-385-721";

    private LakeShoreWallProbe() {
    }

    public static void main(String[] args) throws Exception {
        StringBuilder out = new StringBuilder();
        boolean pass = rulerSelfTest(out);
        if (!ModelHydrologyProvider.LAKE_SHORE_FLOOD) {
            out.append("FAIL: geogenesis.lakeShoreFlood 默认必须开启（贴岸洪泛关闭 ⇒ 湖岸干墙回归）\n");
            pass = false;
        }
        if (!ModelHydrologyProvider.RIVER_TOP_CAP) {
            out.append("FAIL: geogenesis.riverTopCap 默认必须开启（河面岸顶约束关闭 ⇒ 河道 1 块干墙回归）\n");
            pass = false;
        }
        String spec = String.join(";", args).trim();
        for (String w : (spec.isEmpty() ? DEFAULT_WINDOWS : spec).split(";")) {
            String[] a = w.split(",");
            pass &= checkWindow(out, Long.parseLong(a[0]), Integer.parseInt(a[1]),
                    Integer.parseInt(a[2]), Math.max(16, Integer.parseInt(a[3])),
                    a.length > 4 ? a[4] : null);
        }
        out.append(pass ? "PASS LakeShoreWallProbe\n" : "FAIL LakeShoreWallProbe\n");
        System.out.print(out);
        if (!pass) System.exit(1);
    }

    private static boolean checkWindow(StringBuilder out, long seed, int cx, int cz, int size,
                                       String tag) throws Exception {
        int ox = cx - size / 2, oz = cz - size / 2;
        Cell[][] g;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            g = LakeShoreWallMetrics.sampleCells(terrain, ox, oz, size);
        }
        List<Wall> walls = LakeShoreWallMetrics.measure(g, ox, oz);
        Summary s = LakeShoreWallMetrics.tally(walls, null);
        List<Wall> rWalls = LakeShoreWallMetrics.measureRivers(g, ox, oz);
        Summary rs = LakeShoreWallMetrics.tally(rWalls, null);
        int lakeCells = 0, riverCells = 0;
        for (Cell[] col : g) {
            for (Cell c : col) {
                if (c == null) continue;
                if (c.lakeMask) lakeCells++;
                else if (LakeShoreWallMetrics.river(c)) riverCells++;
            }
        }
        boolean lakeJudged = lakeCells >= MIN_LAKE_CELLS;
        boolean riverJudged = riverCells >= MIN_RIVER_CELLS;
        boolean judged = lakeJudged || riverJudged;
        boolean ok = judged
                && (!lakeJudged || s.exposedPairs() <= MAX_EXPOSED_PAIRS)
                && (!riverJudged || rs.exposedPairs() <= MAX_EXPOSED_PAIRS);
        out.append(String.format(Locale.ROOT,
                "%s 窗口 seed=%d center=(%d,%d) size=%d chunks view=[%d,%d]..[%d,%d]%n"
                        + "  湖(%d 格) %s%n  河(%d 格) %s%n",
                ok ? "  OK " : "  FAIL", seed, cx, cz, size, ox, oz, ox + size - 1, oz + size - 1,
                lakeCells, s.line(), riverCells, rs.line()));
        if (!judged) {
            out.append(String.format(Locale.ROOT, "  FAIL 湖格 %d < %d 且 河格 %d < %d（窗口没有水，判据会空过）%n",
                    lakeCells, MIN_LAKE_CELLS, riverCells, MIN_RIVER_CELLS));
        } else if ((!lakeJudged && s.exposedPairs() > 0) || (!riverJudged && rs.exposedPairs() > 0)) {
            out.append("  NOTE 某类格数低于判据下限，该类墙数只计入报告不判红\n");
        }
        Wall worst = null, worstRiver = null;
        int shown = 0, shownRiver = 0;
        for (Wall w : walls) {
            if (w.patched()) continue;
            if (worst == null) worst = w;
            if (shown++ < 6) {
                out.append(String.format(Locale.ROOT, "    %s 湖格(%d,%d) 水面%.3f | 邻格(%d,%d) %s%.3f | %d块%n",
                        w.otherWet() ? "落差墙" : "干墙", ox + w.x(), oz + w.z(), w.surface(),
                        ox + w.nx(), oz + w.nz(), w.otherWet() ? "水面" : "地面", w.otherHeight(),
                        w.blocks()));
            }
        }
        for (Wall w : rWalls) {
            if (w.patched()) continue;
            if (worstRiver == null) worstRiver = w;
            if (shownRiver++ < 6) {
                out.append(String.format(Locale.ROOT,
                        "    [河] 河格(%d,%d) 水面%.3f | 干邻(%d,%d) 地面%.3f | %d块 | 四邻 %s%n",
                        ox + w.x(), oz + w.z(), w.surface(), ox + w.nx(), oz + w.nz(), w.otherHeight(),
                        w.blocks(), neighborSummary(g, w.x(), w.z())));
            }
        }
        if (worst != null) LakeShoreWallMetrics.patch(out, g, walls, worst);
        if (worstRiver != null) {
            out.append("    河墙逐格（中心 = 该墙的河格）：\n");
            LakeShoreWallMetrics.patch(out, g, rWalls, worstRiver);
        }
        String name = tag != null ? ProbePaths.sanitizeSegment(tag)
                : seed + "-" + cx + "-" + cz + "-" + size;
        Path dir = Path.of("build", "lake-shore-wall", name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("report.txt"), out);
        return ok;
    }

    /** 诊断：某格 4 邻摘要（湿格 = L 湖 / ~ 河 / S 海 + 整数水面；干格 = d + 整块顶面 floor(地面)）。 */
    private static String neighborSummary(Cell[][] g, int x, int z) {
        StringBuilder sb = new StringBuilder();
        for (int d = 0; d < 4; d++) {
            int nx = x + LakeShoreWallMetrics.DX_D[d], nz = z + LakeShoreWallMetrics.DZ_D[d];
            if (nx < 0 || nz < 0 || nx >= g.length || nz >= g.length || g[nx][nz] == null) {
                sb.append("? ");
                continue;
            }
            Cell c = g[nx][nz];
            if (LakeShoreWallMetrics.wet(c)) {
                char k = c.lakeMask ? 'L' : (LakeShoreWallMetrics.river(c) ? '~' : 'S');
                sb.append(k).append(LakeShoreWallMetrics.top(c)).append(' ');
            } else {
                sb.append('d').append((int) Math.floor(c.height)).append(' ');
            }
        }
        return sb.toString().trim();
    }

    /** 尺子自测负控：合成 6 个最小场景，度量必须分别报出 干墙 / 无墙 / 落差墙 / 补洞灌平 / 河干墙 / 河无墙。 */
    private static boolean rulerSelfTest(StringBuilder out) {
        boolean ok = true;
        // strict 水面口径：水面 120.0 的最高水方块是 119，邻岸整块顶面 116 ⇒ 每墙 3 块。
        ok &= expect(out, "湖·陡岸干墙", LakeShoreWallMetrics.measure(dryBank(116.0), 0, 0),
                8, 3, 0, 0, 0);
        ok &= expect(out, "湖·岸高于水面·无墙", LakeShoreWallMetrics.measure(dryBank(120.3), 0, 0),
                0, 0, 0, 0, 0);
        ok &= expect(out, "湖·落差墙", LakeShoreWallMetrics.measure(lowLake(117.0), 0, 0),
                0, 0, 8, 3, 0);
        ok &= expect(out, "湖·落块补洞灌平", LakeShoreWallMetrics.measure(patchedHole(), 0, 0),
                0, 0, 0, 0, 4);
        // strict 水面口径：水面 120.0 的最高水方块是 119，邻岸整块顶面 118 ⇒ 每墙 1 块。
        ok &= expect(out, "河·陡岸干墙", LakeShoreWallMetrics.measureRivers(dryRiverBank(118.0), 0, 0),
                8, 1, 0, 0, 0);
        ok &= expect(out, "河·岸与水面同层·无墙", LakeShoreWallMetrics.measureRivers(dryRiverBank(120.0), 0, 0),
                0, 0, 0, 0, 0);
        return ok;
    }

    /** 8×8：x&lt;4 为湖（地面 115、水面 120），其余为地面 {@code bank} 的干地。 */
    private static Cell[][] dryBank(double bank) {
        Cell[][] g = new Cell[8][8];
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) g[x][z] = x < 4 ? cell(115.0, 120.0) : cell(bank, Double.NaN);
        }
        return g;
    }

    /** 8×8：x&lt;4 为河（地面 115、水面 120），其余为地面 {@code bank} 的干地。 */
    private static Cell[][] dryRiverBank(double bank) {
        Cell[][] g = new Cell[8][8];
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                g[x][z] = x < 4 ? riverCell(115.0, 120.0) : cell(bank, Double.NaN);
            }
        }
        return g;
    }

    /** 8×8：x&lt;4 为湖（水面 120），其余为水面 {@code level} 的更低湖。 */
    private static Cell[][] lowLake(double level) {
        Cell[][] g = new Cell[8][8];
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) g[x][z] = x < 4 ? cell(115.0, 120.0) : cell(115.0, level);
        }
        return g;
    }

    /** 8×8 全湖（水面 120），正中一格是地面 116 的干地：8 邻全湿 ⇒ 落块补洞会灌平。 */
    private static Cell[][] patchedHole() {
        Cell[][] g = new Cell[8][8];
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) g[x][z] = cell(115.0, 120.0);
        }
        g[3][3] = cell(116.0, Double.NaN);
        return g;
    }

    private static Cell cell(double height, double surface) {
        Cell c = new Cell();
        c.height = height;
        if (surface > height) {
            c.riverType = 1;
            c.riverSurfaceY = surface;
            c.riverLipY = surface;
            c.isLake = true;
            c.lakeMask = true;
        }
        return c;
    }

    /** 河格（非湖）：riverType=1、lakeMask=false。 */
    private static Cell riverCell(double height, double surface) {
        Cell c = cell(height, surface);
        c.isLake = false;
        c.lakeMask = false;
        return c;
    }

    private static boolean expect(StringBuilder out, String name, List<Wall> walls,
                                  int dry, int dryMax, int wet, int wetMax, int patched) {
        Summary s = LakeShoreWallMetrics.tally(walls, null);
        boolean ok = s.dryPairs() == dry && s.dryMax() == dryMax && s.wetPairs() == wet
                && s.wetMax() == wetMax && s.patched() == patched;
        out.append(String.format(Locale.ROOT, "  %s 自测[%s] 期望 干%d/%d 落差%d/%d 补洞%d | 实测 %s%n",
                ok ? "  OK " : "  FAIL", name, dry, dryMax, wet, wetMax, patched, s.line()));
        return ok;
    }
}
