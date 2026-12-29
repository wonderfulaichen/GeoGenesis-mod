package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.PriorityQueue;

/**
 * 湖泊缺失取证（2026-12-28）：只读生产 Cell（{@code getChunkCells}），在给定窗口内
 * 用 priority-flood 找地形封闭洼地，报告：
 * <ol>
 *   <li>每个洼地的中心、面积（blocks）、相对溢出口最大深度（blocks）、是否已有湖（lakeMask）；</li>
 *   <li>无湖洼地的深度/面积分档统计——区分"真实洼地但被门槛拦下"与"只是浅洼"；</li>
 *   <li>无湖洼地内 Cell 的 riverType/lakeMask/terrainType 抽样。</li>
 * </ol>
 *
 * <pre>{@code gradlew runMissingLakeAuditProbe -PprobeArgs="seed,cx,cz,size"}</pre>
 */
public final class MissingLakeAuditProbe {
    private MissingLakeAuditProbe() { }

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length > 0 ? Long.parseLong(a[0]) : 9139912035078620160L;
        int cx = a.length > 1 ? Integer.parseInt(a[1]) : -1023;
        int cz = a.length > 2 ? Integer.parseInt(a[2]) : 982;
        int size = a.length > 3 ? Integer.parseInt(a[3]) : 192;
        int ox = cx - size / 2, oz = cz - size / 2;

        Cell[][] g;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            g = LakeShoreWallMetrics.sampleCells(terrain, ox, oz, size);
        }
        System.out.printf(Locale.ROOT, "=== MissingLakeAudit seed=%d center=(%d,%d) size=%d ===%n",
                seed, cx, cz, size);

        int n = size;
        double[] h = new double[n * n];
        boolean[] lake = new boolean[n * n];
        for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) {
            Cell c = g[x][z];
            int i = x * n + z;
            h[i] = c == null ? Double.NaN : c.height;
            lake[i] = c != null && c.lakeMask;
        }
        // priority-flood：边界种子，水位 = max(邻域已填水位, 自身高度)
        double[] fill = new double[n * n];
        java.util.Arrays.fill(fill, Double.POSITIVE_INFINITY);
        PriorityQueue<long[]> pq = new PriorityQueue<>((u, v) -> {
            int c = Double.compare(Double.longBitsToDouble(u[0]), Double.longBitsToDouble(v[0]));
            return c != 0 ? c : Long.compare(u[1], v[1]);
        });
        boolean[] done = new boolean[n * n];
        for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) {
            if (x != 0 && z != 0 && x != n - 1 && z != n - 1) continue;
            int i = x * n + z;
            if (Double.isNaN(h[i])) continue;
            fill[i] = h[i];
            pq.add(new long[]{Double.doubleToLongBits(h[i]), i});
        }
        while (!pq.isEmpty()) {
            long[] top = pq.poll();
            int u = (int) top[1];
            if (done[u]) continue;
            done[u] = true;
            int ux = u / n, uz = u % n;
            double lu = fill[u];
            for (int d = 0; d < 4; d++) {
                int vx = ux + (d == 0 ? 1 : d == 1 ? -1 : 0);
                int vz = uz + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (vx < 0 || vz < 0 || vx >= n || vz >= n) continue;
                int v = vx * n + vz;
                if (done[v] || Double.isNaN(h[v])) continue;
                double cand = Math.max(lu, h[v]);
                if (cand < fill[v]) {
                    fill[v] = cand;
                    pq.add(new long[]{Double.doubleToLongBits(cand), v});
                }
            }
        }
        boolean[] basin = new boolean[n * n];
        int basinCells = 0;
        for (int i = 0; i < n * n; i++) {
            if (!Double.isNaN(h[i]) && fill[i] - h[i] > 1e-6) { basin[i] = true; basinCells++; }
        }
        boolean[] seen = new boolean[n * n];
        int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
        record Basin(int sx, int sz, int area, double maxDepth, boolean hasLake,
                     int river, int sampleTx, int sampleTz) { }
        List<Basin> list = new ArrayList<>();
        for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) {
            int s = x * n + z;
            if (!basin[s] || seen[s]) continue;
            ArrayDeque<Integer> q = new ArrayDeque<>();
            q.add(s); seen[s] = true;
            int area = 0, sx = x, sz = z, river = 0, lakeCnt = 0;
            double maxDepth = 0;
            double sxSum = 0, szSum = 0;
            while (!q.isEmpty()) {
                int u = q.poll();
                int ux = u / n, uz = u % n;
                area++;
                sxSum += ux; szSum += uz;
                double d = fill[u] - h[u];
                if (d > maxDepth) { maxDepth = d; sx = ux; sz = uz; }
                Cell c = g[ux][uz];
                if (c != null) {
                    if (c.lakeMask) lakeCnt++;
                    if (c.riverType != 0) river++;
                }
                for (int k = 0; k < 4; k++) {
                    int vx = ux + dx[k], vz = uz + dz[k];
                    if (vx < 0 || vz < 0 || vx >= n || vz >= n) continue;
                    int v = vx * n + vz;
                    if (basin[v] && !seen[v]) { seen[v] = true; q.add(v); }
                }
            }
            list.add(new Basin(ox + Math.round((float) sxSum / area), oz + Math.round((float) szSum / area),
                    area, maxDepth, lakeCnt > 0, river, ox + sx, oz + sz));
        }
        list.sort((u, v) -> Double.compare(v.maxDepth * Math.sqrt(v.area),
                u.maxDepth * Math.sqrt(u.area)));
        System.out.printf(Locale.ROOT, "basinCells=%d components=%d%n", basinCells, list.size());
        int noLakeBig = 0, hasLake = 0;
        for (Basin b : list) {
            if (b.hasLake) { hasLake++; continue; }
            if (b.maxDepth >= 1.0 && b.area >= 11) noLakeBig++;
        }
        System.out.printf(Locale.ROOT,
                "components with lake=%d ; no-lake depth>=1 & area>=11: %d%n", hasLake, noLakeBig);
        System.out.println("top 25 by depth*sqrt(area):");
        int shown = 0;
        for (Basin b : list) {
            if (shown++ >= 25) break;
            Cell c = g[Math.max(0, Math.min(n - 1, b.sx - ox))][Math.max(0, Math.min(n - 1, b.sz - oz))];
            System.out.printf(Locale.ROOT,
                    "  center=(%d,%d) low=(%d,%d) area=%d maxDepth=%.2f hasLake=%s river=%d " +
                            "cell[h=%.2f lakeMask=%s riverType=%d terrain=%s wetland=%.2f]%n",
                    b.sx, b.sz, b.sampleTx, b.sampleTz, b.area, b.maxDepth, b.hasLake, b.river,
                    c == null ? Double.NaN : c.height, c != null && c.lakeMask,
                    c == null ? -1 : c.riverType, c == null ? "null" : c.terrainType,
                    c == null ? 0.0 : c.wetland);
        }
    }
}
