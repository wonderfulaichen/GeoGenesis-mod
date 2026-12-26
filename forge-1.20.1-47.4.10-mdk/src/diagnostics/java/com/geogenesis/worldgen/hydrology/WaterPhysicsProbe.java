package com.geogenesis.worldgen.hydrology;

import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * 水体物理审计（2026-09-17）—— 把"水位是否按短板（水桶效应）"变成可量化的表。
 *
 * <h2>为什么要它</h2>
 * <p>用户反复反馈"湖泊水位不对：悬空 / 淹到山腰 / 没有短板效益"，而此前 9 次归因
 * 全部被实测推翻（类型场、火山掩码、阈值等值线、台阶、48wu 量化、口径…）。
 * 根因之一是：<b>我从未量化过"这个水位应该是多少"</b>——只是看读数是否"看着怪"。</p>
 *
 * <h2>本探针的判据（物理定义，非经验阈值）</h2>
 * <p>对每个【已放置水体】（实际放置口径 {@code getChunkCells}，含侵蚀+水文雕刻）：</p>
 * <ol>
 *   <li>{@code level} = 该水体的水面高度（湖为常量，河沿程变化 → 见下"按水位分组"）；</li>
 *   <li>{@code 出口} = 从该水体的<b>最低格</b>出发、在【最终地形】上到窗口边界的
 *       <b>最小最大路径高度</b>（minimax escape）—— 即"水要流出去，路上最高要越过多少"。
 *       障碍高度按<b>水面口径</b>：干格 = 地面，湿格 = max(地面, 水面)。
 *       <b>物理上水位不可能高于出口</b>（否则水会流走）；</li>
 *   <li>{@code 违反 = level − 出口} ⇒ <b>&gt;0.5 块即"水位过高、本该流走却停在原地"</b>；</li>
 *   <li>{@code 干墙} = 与该水体 4 邻、<b>高度低于水位</b>却是干的格数
 *       ⇒ &gt;0 即"水边缘有一堵没有地形支撑的水墙"（用户截图里最刺眼的东西）。</li>
 * </ol>
 *
 * <h2>⚠ 两个已查实的误报（2026-12-26）</h2>
 * <p><b>① "出口"不能按床面口径算</b>（障碍一律取雕刻后地面）：湿格的地面是被挖过的湖底 / 河底，
 * 最优路径会<b>全程待在湖里</b>（湖顶到窗口边）或沿出水河底走出水体，读数是"湖底鞍部"而不是岸口。
 * 实测 seed 12345 ±96 wu 窗口：床面口径"违反" +7~+30 块，水面口径全部 ≤ +0.5 块
 * （各湖正好蓄到最低岸口）。此前据床面口径得出的"水位过高、短板未生效"结论作废。</p>
 * <p><b>② "干墙"是经验阈值</b>（{@code 邻格高度 < 水位 − 0.5}）：岸块与水面同层时侧面被实心块挡住，
 * 并不外露。判水墙以落块口径的 {@code LakeShoreWallMetrics} 为准。</p>
 *
 * <h2>与旧审计的区别（务必别混）</h2>
 * <p>此前的"紧邻最低旱地"审计只能发现<b>覆盖缺陷</b>（该淹没淹）；
 * 而"水位高于逃逸高度"发现的才是<b>水位缺陷</b>（水位本身算错）。
 * 用户抱怨的是<b>后者</b>（"没有短板效益"），所以必须用本判据。</p>
 *
 * <p><b>窗口要装得下整个湖</b>：湖顶到窗口边时出口检验是空的（最优路径全程在水里，读数恒等于水位），
 * 探针会把这类水体列在 {@code [收敛]} 行——把 {@code halfWu} 加倍重跑。实测（2026-12-26，seed 12345）：
 * ±48 wu 时大湖顶到窗口边；±96 wu（385×385 块）时装下，出口路径穿过 246 格干地走出湖，出口 125.546
 * 对水位 125.536；该窗口 60 个水体的"水位 − 出口(水面)"全部在 −0.17 ~ +0.49 块之间。</p>
 *
 * <pre>{@code gradlew runWaterPhysicsProbe [-PprobeArgs="seed wuX wuZ halfWu"]}</pre>
 */
public final class WaterPhysicsProbe {

    private WaterPhysicsProbe() { }

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 5436529513624899584L;
        double wuX = args.length > 1 ? Double.parseDouble(args[1]) : 12.0;
        double wuZ = args.length > 2 ? Double.parseDouble(args[2]) : 316.0;
        int halfWu = args.length > 3 ? Integer.parseInt(args[3]) : 96;

        TerrainParams tp = TerrainParams.defaults();
        // 生产高度曲线（与游戏/预览同源）。旧的 HeightProfile.range 构造地表上限取世界边界，
        // 与 V2 的地表包络不同 ⇒ 同一湖水位读数整体偏移（实测 125.5 读成 99.5）。
        CellGenerator gen = new CellGenerator(tp, HeightProfile.v2(), true);
        gen.seed(seed);
        double hs = tp.horizontalScale();
        GeoGenesisTerrain gt = new GeoGenesisTerrain(gen);

        int half = (int) Math.round(halfWu * hs);          // 半宽（块）
        int n = 2 * half + 1;
        int bx0 = (int) Math.floor(wuX * hs) - half;
        int bz0 = (int) Math.floor(wuZ * hs) - half;
        double[] h = new double[n * n];
        boolean[] wat = new boolean[n * n];
        boolean[] lm = new boolean[n * n];            // 湖格（逃逸路径构成用）
        double[] lvl = new double[n * n];
        Arrays.fill(lvl, Double.NaN);

        // ★ 模式：默认 = 实际放置口径；"pure" = 纯噪声场（零 tile 依赖）。
        //   用途：【逃逸高度收敛性测试】—— 同一高度函数下把窗口从 ±96wu 放到 ±192wu，
        //   看"应有水位"是否收敛。若随窗口增大而上升 ⇒ 小的窗口读数是**边界假象**
        //   （水体的真实盆沿在窗口之外），不能据此判定"水位过高"。
        boolean pure = args.length > 4 && "pure".equalsIgnoreCase(args[4]);
        if (pure) {
            for (int gz = 0; gz < n; gz++) {
                for (int gx = 0; gx < n; gx++) {
                    Cell c = gen.sample((bx0 + gx) / hs, (bz0 + gz) / hs);
                    int i = gz * n + gx;
                    h[i] = c.height;
                    wat[i] = c.riverType != 0;
                    if (wat[i]) lvl[i] = c.riverSurfaceY;
                }
            }
            System.out.println("⚠ 模式 = pure（纯噪声 sample()）：仅用于逃逸收敛性测试，非放置口径。");
        }
        // 实际放置口径铺场（含侵蚀 + 水文雕刻）
        for (int cx = pure ? 1 : (bx0 >> 4); cx <= (pure ? 0 : (bx0 + n - 1) >> 4); cx++) {
            for (int cz = bz0 >> 4; cz <= (bz0 + n - 1) >> 4; cz++) {
                Cell[] cs = gt.getChunkCells(cx, cz);
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int gx = cx * 16 + lx - bx0, gz = cz * 16 + lz - bz0;
                        if (gx < 0 || gx >= n || gz < 0 || gz >= n) continue;
                        Cell c = cs[lx * 16 + lz];
                        int i = gz * n + gx;
                        h[i] = c.height;
                        wat[i] = c.riverType != 0;
                        lm[i] = c.lakeMask;
                        if (wat[i]) lvl[i] = c.riverSurfaceY;
                    }
                }
            }
        }

        System.out.printf("=== WaterPhysicsProbe seed=%d 中心 wu(%.0f,%.0f) ±%dwu（%d×%d 块）===%n",
                seed, wuX, wuZ, halfWu, n, n);
        System.out.println("口径 = getChunkCells（含侵蚀 + 水文雕刻，= 玩家所见）");

        // 水体分组：同水位 + 4 邻连通
        int[] comp = new int[n * n];
        Arrays.fill(comp, -1);
        List<int[]> bodies = new ArrayList<>();   // {seedIdx}
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int i = 0; i < n * n; i++) {
            if (!wat[i] || comp[i] >= 0) continue;
            int id = bodies.size();
            bodies.add(new int[]{i});
            comp[i] = id;
            q.add(i);
            while (!q.isEmpty()) {
                int cur = q.poll();
                int cx2 = cur % n, cz2 = cur / n;
                int[] dx = {1, -1, 0, 0};
                int[] dz = {0, 0, 1, -1};
                for (int d = 0; d < 4; d++) {
                    int nx = cx2 + dx[d], nz = cz2 + dz[d];
                    if (nx < 0 || nx >= n || nz < 0 || nz >= n) continue;
                    int ni = nz * n + nx;
                    if (!wat[ni] || comp[ni] >= 0) continue;
                    if (Math.abs(lvl[ni] - lvl[cur]) > 0.05) continue;   // 水位不同 → 不同水体
                    comp[ni] = id;
                    q.add(ni);
                }
            }
        }

        // 逐水体：面积 / 水位 / 盆底 / 干墙 / 应有水位（minimax 逃逸）
        //   两种口径同时给：床面口径 = 障碍取雕刻后地面（湿格的水下河床不算障碍，路径可沿水下走）；
        //   水面口径 = 湿格取 max(地面, 水面)（水要离开水体，必须翻过岸或别的水面）。
        double[] barrier = new double[n * n];
        for (int i = 0; i < n * n; i++) barrier[i] = wat[i] ? Math.max(h[i], lvl[i]) : h[i];
        double seaLevel = gt.seaLevel();
        int shown = 0;
        System.out.println();
        System.out.printf("%-4s %-9s %7s %9s %9s %8s %9s %8s %9s %8s%n",
                "水体", "水位", "面积", "盆底最低", "出口(床面)", "违反", "出口(水面)", "违反", "干墙格数", "判定");
        List<String> rows = new ArrayList<>();
        List<String> wallCells = new ArrayList<>();   // 干墙明细（定位用，见表后）
        List<String> pathLines = new ArrayList<>();   // 逃逸路径构成（床面口径违反 > 0.5 的水体）
        List<Integer> vacuous = new ArrayList<>();     // 出口检验为空的水体（路径全程在水里）
        int bad = 0, wallBodies = 0;
        for (int id = 0; id < bodies.size(); id++) {
            int cnt = 0;
            double level = Double.NaN, floorMin = Double.MAX_VALUE;
            for (int i = 0; i < n * n; i++) {
                if (comp[i] != id) continue;
                cnt++;
                if (Double.isNaN(level)) level = lvl[i];
                floorMin = Math.min(floorMin, h[i]);
            }
            if (cnt < 8) continue;
            // 干墙：与水体 4 邻、高度低于水位、却是干的
            int walls = 0;
            for (int i = 0; i < n * n; i++) {
                if (comp[i] != id) continue;
                int cx2 = i % n, cz2 = i / n;
                int[] dx = {1, -1, 0, 0};
                int[] dz = {0, 0, 1, -1};
                for (int d = 0; d < 4; d++) {
                    int nx = cx2 + dx[d], nz = cz2 + dz[d];
                    if (nx < 0 || nx >= n || nz < 0 || nz >= n) continue;
                    int ni = nz * n + nx;
                    if (wat[ni]) continue;
                    if (h[ni] < level - 0.5) {
                        walls++;
                        wallCells.add(describeWall(id, bx0 + cx2, bz0 + cz2, h[i], level,
                                bx0 + nx, bz0 + nz, h[ni]));
                    }
                }
            }
            int seedIdx = floorMinIdx(h, comp, id, n);
            List<Integer> bedPath = escapePath(h, n, seedIdx);
            List<Integer> surfPath = escapePath(barrier, n, seedIdx);
            double required = pathMax(bedPath, h);
            double viol = level - required;
            double violSurf = level - pathMax(surfPath, barrier);
            if (allWet(surfPath, wat)) vacuous.add(id);
            if (viol > 0.5 && pathLines.size() < 24) {
                pathLines.add(describePath("床面", id, bedPath, barrier, wat, lm, seaLevel, n, bx0, bz0));
                pathLines.add(describePath("水面", id, surfPath, barrier, wat, lm, seaLevel, n, bx0, bz0));
            }
            if (walls > 0) wallBodies++;
            boolean ok = violSurf <= 0.5 && walls == 0;
            if (!ok) bad++;
            if (walls > 0 || viol > 0.5 || violSurf > 0.5 || cnt > 500) {
                rows.add(String.format("%-4d %9.3f %7d %9.3f %9.3f %+8.3f %9.3f %+8.3f %9d %8s",
                        id, level, cnt, floorMin, required, viol, pathMax(surfPath, barrier), violSurf,
                        walls, ok ? "合格" : "违反"));
            }
        }
        for (String r : rows) System.out.println(r);
        for (String k : wallCells.subList(0, Math.min(wallCells.size(), 12))) System.out.println(k);
        for (String k : pathLines) System.out.println(k);
        System.out.println();
        System.out.printf("水体总数 %d；其中【违反】（水位过高 或 存在干墙）%d 个，有干墙的 %d 个%n",
                bodies.size(), bad, wallBodies);
        System.out.println();
        System.out.println("判读：");
        System.out.println("  · 出口(水面) < 水位（违反 > 0.5）⇒ 水位高于最低岸口：水本该流走却停在原地；");
        System.out.println("  · 出口(床面) 只作对照：路径会沿湖底 / 河底走出水体（见上方逃逸路径构成），读数不是岸口；");
        System.out.println("  · 干墙是经验阈值（邻格高度 < 水位 − 0.5），会把落块后同层被实心块挡住的亚块级高差算进去；");
        System.out.println("    玩家看得见的水墙以落块口径的 LakeShoreWallMetrics（runLakeShoreWallProbe）为准；");
        System.out.println("  · 水面口径与干墙都合格 ⇒ 该水体在【最终地形】上是水力自洽的。");

        // ★ 收敛性：湖顶到窗口边的水体，出口检验是空的（最优路径全程在水里，读数恒等于水位）
        //   ⇒ 必须把 halfWu 加倍重跑。旧的"逐格点态收敛测试"已删除：HydrologyBlockCarver.carveColumnAt
        //   不是生产路径（2026-12-26 实测同一格 床/水面 = 99.72/104.32，生产 getChunkCells = 124.79/125.54）。
        System.out.println();
        if (vacuous.isEmpty()) {
            System.out.println("[收敛] 所有水体的出口路径都离开了水体，本窗口的出口检验有效");
        } else {
            System.out.println("[收敛] 出口检验不充分（最优路径全程在水里直到窗口边）的水体：" + vacuous
                    + "；把 halfWu 加倍重跑，再看它们的出口(水面)");
        }
    }

    /**
     * 干墙明细（定位用）：水格与干邻格的世界坐标和高度。本探针的干墙判据是连续高度的经验阈值
     * {@code 邻格高度 < 水位 − 0.5}，会把落块后并不外露的亚块级高差也算进去；
     * 判"玩家看得见的水墙"以落块口径的 {@code LakeShoreWallMetrics}（{@code runLakeShoreWallProbe}）为准。
     */
    private static String describeWall(int id, int x, int z, double waterBed, double level,
                                       int nx, int nz, double dryH) {
        return String.format("干墙明细 水体%d 水格(%d,%d) 床=%.3f 水位=%.3f → 干邻(%d,%d) 地面=%.3f 高差=%.3f",
                id, x, z, waterBed, level, nx, nz, dryH, level - dryH);
    }

    /** 路径是否全程是湿格（一个干格都没有）⇒ 出口检验为空：路径没离开水体就到了窗口边。 */
    private static boolean allWet(List<Integer> path, boolean[] wat) {
        for (int i : path) if (!wat[i]) return false;
        return true;
    }

    private static int floorMinIdx(double[] h, int[] comp, int id, int n) {
        int best = -1;
        double bv = Double.MAX_VALUE;
        for (int i = 0; i < n * n; i++) {
            if (comp[i] != id) continue;
            if (h[i] < bv) { bv = h[i]; best = i; }
        }
        return Math.max(0, best);
    }

    /** 路径沿途的最大高度（空路径 = NaN）。 */
    private static double pathMax(List<Integer> path, double[] h) {
        if (path.isEmpty()) return Double.NaN;
        double c = Double.NEGATIVE_INFINITY;
        for (int i : path) c = Math.max(c, h[i]);
        return c;
    }

    /**
     * 最小最大路径逃逸（记录父指针）：从水体最低格到窗口边界，成本 = 沿途最大 {@code h}，返回
     * 种子 → 边界的格下标序列；到不了边界返回空表。{@code h} 取什么决定口径——取雕刻后地面是
     * <b>床面口径</b>：湿格的水下河床不算障碍，路径可以沿湖底 / 河底走出水体，读数是"河床鞍部"而不是
     * "水要翻过的岸"；取湿格 {@code max(地面, 水面)} 是<b>水面口径</b>：水要离开水体，必须翻过岸
     * 或别的水面。判"水位是否高于出口"只对水面口径成立。
     */
    private static List<Integer> escapePath(double[] h, int n, int seedIdx) {
        double[] cost = new double[n * n];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        int[] parent = new int[n * n];
        Arrays.fill(parent, -1);
        PriorityQueue<long[]> pq = new PriorityQueue<>(
                (a, b) -> Double.compare(Double.longBitsToDouble(a[1]), Double.longBitsToDouble(b[1])));
        cost[seedIdx] = h[seedIdx];
        pq.add(new long[]{seedIdx, Double.doubleToLongBits(h[seedIdx])});
        int[] dx = {1, -1, 0, 0};
        int[] dz = {0, 0, 1, -1};
        while (!pq.isEmpty()) {
            long[] cur = pq.poll();
            int idx = (int) cur[0];
            double c = Double.longBitsToDouble(cur[1]);
            if (c > cost[idx]) continue;
            int cx = idx % n, cz = idx / n;
            if (cx == 0 || cx == n - 1 || cz == 0 || cz == n - 1) {
                List<Integer> path = new ArrayList<>();
                for (int p = idx; p >= 0; p = parent[p]) path.add(p);
                java.util.Collections.reverse(path);
                return path;
            }
            for (int d = 0; d < 4; d++) {
                int nx = cx + dx[d], nz = cz + dz[d];
                if (nx < 0 || nx >= n || nz < 0 || nz >= n) continue;
                int ni = nz * n + nx;
                double nc = Math.max(c, h[ni]);
                if (nc < cost[ni] - 1e-9) {
                    cost[ni] = nc;
                    parent[ni] = idx;
                    pq.add(new long[]{ni, Double.doubleToLongBits(nc)});
                }
            }
        }
        return new ArrayList<>();
    }

    /** 逃逸路径构成：湖 / 河 / 干 / 海各多少格、最高障碍在哪、出湖后第一格是什么。 */
    private static String describePath(String tag, int id, List<Integer> path, double[] barrier,
                                       boolean[] wat, boolean[] lm, double seaLevel, int n,
                                       int bx0, int bz0) {
        if (path.isEmpty()) return "逃逸路径(" + tag + ") 水体" + id + "：到不了窗口边界";
        int lake = 0, river = 0, dry = 0, sea = 0, topAt = path.get(0), exit = -1;
        boolean inLake = true;
        for (int i : path) {
            if (lm[i]) lake++;
            else if (wat[i]) river++;
            else if (barrier[i] < seaLevel) sea++;
            else dry++;
            if (inLake && !lm[i]) {
                exit = i;
                inLake = false;
            }
            if (barrier[i] > barrier[topAt]) topAt = i;
        }
        StringBuilder sb = new StringBuilder(String.format(
                "逃逸路径(%s) 水体%d：长 %d = 湖 %d / 河 %d / 干 %d / 海 %d；最高障碍 %.3f 在 (%d,%d)",
                tag, id, path.size(), lake, river, dry, sea, barrier[topAt],
                bx0 + topAt % n, bz0 + topAt / n));
        if (exit >= 0) sb.append(String.format("；出湖首格 (%d,%d) %s 障碍=%.3f",
                bx0 + exit % n, bz0 + exit / n, wat[exit] ? "河" : "干", barrier[exit]));
        return sb.toString();
    }
}
