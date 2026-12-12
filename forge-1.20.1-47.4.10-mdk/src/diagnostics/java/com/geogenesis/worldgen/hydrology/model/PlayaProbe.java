package com.geogenesis.worldgen.hydrology.model;

import java.util.Locale;

/**
 * W3a：干盐滩夹具（合成内流盆，直接测生产 {@link LakeWaterBalance#solve}）。
 *
 * <p>夹具形状：29×29 的整窗碗（中心 66、边缘 69.5、平衡水面 70）⇒ 全窗都是潜在湖格、
 * 没有任何非湖格可作出口 ⇒ {@code fed = catchment > group.size()} 恒假，正是
 * “无来水信息 ⇒ 满湖兜底”的作用域。真实窗口里这种盆极少（多为有上游的合法湖）。</p>
 *
 * <p>两臂：</p>
 * <ul>
 *   <li>weight=1.00（参考气候）：应照旧发布满湖（不误伤）；</li>
 *   <li>weight=0.05（极旱）：{@code -Dgeogenesis.dryPlayas=true} 时应判为干盐滩
 *       （湖格 0、盆地仍登记），关闭时则维持“满湖”伪影。</li>
 * </ul>
 *
 * <p>用法：{@code gradlew runPlayaProbe [-Dgeogenesis.dryPlayas=true]}。</p>
 */
public final class PlayaProbe {
    private static final int N = 29;
    private static final LakeWaterBalance.Climate CLIMATE =
            new LakeWaterBalance.Climate(0.004, 0.002, 0.3);

    public static void main(String[] args) {
        boolean playas = "true".equals(System.getProperty("geogenesis.dryPlayas"));
        int cells = N * N;
        double[] bed = new double[cells];
        int[] parent = new int[cells];
        double[] level = new double[cells];
        boolean[] resolved = new boolean[cells], sea = new boolean[cells], border = new boolean[cells];
        double half = (N - 1) / 2.0;
        for (int x = 0; x < N; x++) {
            for (int z = 0; z < N; z++) {
                int k = x * N + z;
                double dx = (x - half) / half, dz = (z - half) / half;
                double r2 = dx * dx + dz * dz;
                bed[k] = 66.0 + 3.5 * Math.min(1.0, r2);
                level[k] = 70.0;
                resolved[k] = true;
                parent[k] = lowestNeighbor(x, z, bed);
                if (x == N / 2 && z == N / 2) parent[k] = -1;
            }
        }
        double[] weightRef = filled(cells, 1.0);
        double[] weightDry = filled(cells, 0.05);
        LakeWaterBalance reference = balance(bed, level, resolved, parent);
        LakeWaterBalance arid = balance(bed, level, resolved, parent);
        var refResult = reference.solve(CLIMATE, sea, border, null, null, weightRef);
        var aridResult = arid.solve(CLIMATE, sea, border, null, null, weightDry);

        String text = String.format(Locale.ROOT,
                "fixture=%dx%d endorheic bowl, playasFlag=%b%n"
                        + "reference(weight=1.00): lakeCells=%d basins=%d/%d playaBasins=%d dryBasins=%d%n"
                        + "hyperArid(weight=0.05):  lakeCells=%d basins=%d/%d playaBasins=%d dryBasins=%d%n"
                        + "VERDICT referenceLakesKeep=%b hyperAridPlayas=%b (flagOn=%b)%n",
                N, N, playas,
                count(refResult.lake()), wet(refResult), refResult.basins().size(), playas(refResult),
                refResult.dryBasins(),
                count(aridResult.lake()), wet(aridResult), aridResult.basins().size(), playas(aridResult),
                aridResult.dryBasins(),
                count(refResult.lake()) > 0, playas(aridResult) > 0, playas);
        System.out.print(text);
        boolean pass = count(refResult.lake()) > 0
                && (playas ? playas(aridResult) > 0 : playas(aridResult) == 0);
        if (!pass) {
            System.out.println("PLAYA FAIL");
            System.exit(2);
        }
        System.out.println("PLAYA PASS");
    }

    /** 最陡下降（8 邻域）父指针；无更低者返回 -1。 */
    private static int lowestNeighbor(int x, int z, double[] bed) {
        int best = -1;
        double bestH = bed[x * N + z];
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int nx = x + dx, nz = z + dz;
                if (nx < 0 || nz < 0 || nx >= N || nz >= N) continue;
                double h = bed[nx * N + nz];
                if (h < bestH - 1e-9) { bestH = h; best = nx * N + nz; }
            }
        }
        return best;
    }

    private static LakeWaterBalance balance(double[] bed, double[] level, boolean[] resolved,
                                            int[] parent) {
        return new LakeWaterBalance(N, N, 2.0, bed,
                new EquilibriumWater.Surface(level, resolved, parent, 0, 0, 0));
    }

    private static double[] filled(int n, double v) {
        double[] a = new double[n];
        java.util.Arrays.fill(a, v);
        return a;
    }

    private static int count(boolean[] v) {
        int n = 0;
        for (boolean b : v) if (b) n++;
        return n;
    }

    private static int wet(LakeWaterBalance.Result r) {
        int n = 0;
        for (LakeWaterBalance.Basin b : r.basins()) if (b.areaCells() > 0) n++;
        return n;
    }

    private static int playas(LakeWaterBalance.Result r) {
        int n = 0;
        for (LakeWaterBalance.Basin b : r.basins()) if (b.areaCells() <= 0) n++;
        return n;
    }
}
