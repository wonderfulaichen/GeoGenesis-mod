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
 * 湖岸水墙门禁：生产 {@code getChunkCells} 发布的湖格，其水块侧面不得外露于空气
 * （干墙 + 落差墙，定义与尺子见 {@link LakeShoreWallMetrics}）。
 *
 * <p><b>为什么需要</b>（2026-12-26）：湖身份在 {@code STEP = 2 blocks} 粗格上取最近格点，
 * 岸线粗格的格点采到岸时同格旁边那块在水下却被判干 ⇒ 湖水贴着低 1~3 块的干地。
 * {@code ModelHydrologyProvider.buildShoreFlood} 用"无外露核"贴岸洪泛消除它。
 * 不加门禁会退化成两种静默回归，图上都只表现为"水边不好看"：</p>
 * <ul>
 *   <li>洪泛失效 / 默认被关 ⇒ 干墙回归（实测 seed 12345 湖窗 192² chunks：192 对、最高 3 块）；</li>
 *   <li>洪泛被改回"闭合洪泛" ⇒ 穿过粗格分水脊，把多级湖群桥接出落差墙（同窗 323 对、最高 9 块）。</li>
 * </ul>
 *
 * <p><b>判据</b>：① 尺子自测负控通过；② {@code geogenesis.lakeShoreFlood} 为默认开；
 * ③ 每个窗口湖格 ≥ {@value #MIN_LAKE_CELLS}（防"窗口没湖"空过）且外露对数 ≤ {@value #MAX_EXPOSED_PAIRS}。</p>
 *
 * <p>默认跑三个窗口（不带参数时）：seed 12345 大湖窗（岸线粗格连坐）、seed 42 region 边界带窗
 * （湖只被邻区判湖的"借来的湖"）、seed 42 跨 region 缝窗。</p>
 *
 * <pre>{@code
 * gradlew runLakeShoreWallProbe                                   // 默认三窗口
 * gradlew runLakeShoreWallProbe -PprobeArgs="seed,cx,cz,size[,tag];seed,cx,cz,size[,tag]"
 * }</pre>
 */
public final class LakeShoreWallProbe {
    /** 判据：每个窗口外露的湖格水块侧面（干墙 + 落差墙）对数上限。 */
    private static final int MAX_EXPOSED_PAIRS = 0;
    /** 判据：窗口内湖格下限。 */
    private static final int MIN_LAKE_CELLS = 200;
    /** 默认窗口：大湖窗（岸线粗格连坐）· region 东边界带窗（借来的湖）· 跨 region 北缝窗。 */
    private static final String DEFAULT_WINDOWS =
            "12345,-20096,-40096,192,lake-12345;42,-8250,-10340,96,border-42;42,-8616,-10752,96,seam-42";

    private LakeShoreWallProbe() {
    }

    public static void main(String[] args) throws Exception {
        StringBuilder out = new StringBuilder();
        boolean pass = rulerSelfTest(out);
        if (!ModelHydrologyProvider.LAKE_SHORE_FLOOD) {
            out.append("FAIL: geogenesis.lakeShoreFlood 默认必须开启（贴岸洪泛关闭 ⇒ 湖岸干墙回归）\n");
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
        int lakeCells = 0;
        for (Cell[] col : g) for (Cell c : col) if (c != null && c.lakeMask) lakeCells++;
        boolean ok = lakeCells >= MIN_LAKE_CELLS && s.exposedPairs() <= MAX_EXPOSED_PAIRS;
        out.append(String.format(Locale.ROOT,
                "%s 窗口 seed=%d center=(%d,%d) size=%d chunks view=[%d,%d]..[%d,%d]%n  %s%n",
                ok ? "  OK " : "  FAIL", seed, cx, cz, size, ox, oz, ox + size - 1, oz + size - 1,
                s.line()));
        if (lakeCells < MIN_LAKE_CELLS) {
            out.append(String.format(Locale.ROOT, "  FAIL 湖格 %d < %d（窗口没有湖，判据会空过）%n",
                    lakeCells, MIN_LAKE_CELLS));
        }
        Wall worst = null;
        int shown = 0;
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
        if (worst != null) LakeShoreWallMetrics.patch(out, g, walls, worst);
        String name = tag != null ? ProbePaths.sanitizeSegment(tag)
                : seed + "-" + cx + "-" + cz + "-" + size;
        Path dir = Path.of("build", "lake-shore-wall", name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("report.txt"), out);
        return ok;
    }

    /** 尺子自测负控：合成 4 个最小场景，度量必须分别报出 干墙 / 无墙 / 落差墙 / 补洞灌平。 */
    private static boolean rulerSelfTest(StringBuilder out) {
        boolean ok = true;
        ok &= expect(out, "陡岸干墙", LakeShoreWallMetrics.measure(dryBank(116.0), 0, 0),
                8, 4, 0, 0, 0);
        ok &= expect(out, "岸高于水面·无墙", LakeShoreWallMetrics.measure(dryBank(120.3), 0, 0),
                0, 0, 0, 0, 0);
        ok &= expect(out, "落差墙", LakeShoreWallMetrics.measure(lowLake(117.0), 0, 0),
                0, 0, 8, 3, 0);
        ok &= expect(out, "落块补洞灌平", LakeShoreWallMetrics.measure(patchedHole(), 0, 0),
                0, 0, 0, 0, 4);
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
