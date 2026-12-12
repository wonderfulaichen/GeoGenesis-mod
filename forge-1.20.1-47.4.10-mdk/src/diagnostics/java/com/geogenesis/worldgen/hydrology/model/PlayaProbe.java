package com.geogenesis.worldgen.hydrology.model;

import java.util.Locale;

/**
 * W3a/W3b：盆地亚类夹具（合成内流盆，直接测生产 {@link LakeWaterBalance#solve}）。
 *
 * <p>夹具形状：29×29 的整窗碗（中心 62、边缘 69.5、平衡水面 70）⇒ 全窗都是潜在湖格、
 * 没有任何非湖格可作出口 ⇒ {@code fed = catchment > group.size()} 恒假，正是
 * “无来水信息 ⇒ 满湖兜底”的作用域（真实窗口里这种盆极少，多为有上游的合法湖）。</p>
 *
 * <p>四组臂：</p>
 * <ul>
 *   <li>reference（weight=1.00，无碳酸盐）：应发布满湖；</li>
 *   <li>hyperArid（weight=0.05，无碳酸盐）：{@code dryPlayas} 开 = 干盐滩（湖 0）、关 = 满湖伪影；</li>
 *   <li>karstWet（weight=0.60，碳酸盐=1）：{@code karstTarn} 开 = 溶潭封顶（kind=TARN、
 *       水位 ≤ 盆底+4.5、无地表溢流）、关 = 满湖；</li>
 *   <li>karstWetNoCarb（weight=0.60，碳酸盐=0）：即使开关打开也**不得**判成溶潭（不误伤）。</li>
 * </ul>
 *
 * <p>用法：{@code gradlew runPlayaProbe [-Dgeogenesis.dryPlayas=true] [-Dgeogenesis.karstTarn=true]}。</p>
 */
public final class PlayaProbe {
    private static final int N = 29;
    private static final LakeWaterBalance.Climate CLIMATE =
            new LakeWaterBalance.Climate(0.004, 0.002, 0.3);

    public static void main(String[] args) {
        boolean playas = com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.dryPlayas");
        boolean tarns = com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.karstTarn");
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
                bed[k] = 62.0 + 7.5 * Math.min(1.0, r2);
                level[k] = 70.0;
                resolved[k] = true;
                parent[k] = lowestNeighbor(x, z, bed);
                if (x == N / 2 && z == N / 2) parent[k] = -1;
            }
        }
        var reference = solve(bed, level, resolved, parent, 1.0, null);
        var hyperArid = solve(bed, level, resolved, parent, 0.05, null);
        var karstWet = solve(bed, level, resolved, parent, 0.60, filled(cells, 1.0));
        var karstWetNoCarb = solve(bed, level, resolved, parent, 0.60, filled(cells, 0.0));

        String text = String.format(Locale.ROOT,
                "fixture=%dx%d endorheic bowl (center 62, sill 70), playasFlag=%b tarnsFlag=%b%n"
                        + "reference(weight=1.00):     lakeCells=%d kinds=%s%n"
                        + "hyperArid(weight=0.05):     lakeCells=%d kinds=%s%n"
                        + "karstWet(weight=0.60,carb): lakeCells=%d kinds=%s level2=%s%n"
                        + "karstWetNoCarb(0.60,none):  lakeCells=%d kinds=%s%n"
                        + "VERDICT referenceLakesKeep=%b hyperAridPlayas=%b karstTarn=%b noCarbTarn=%b%n",
                N, N, playas, tarns,
                count(reference.lake()), kinds(reference), count(hyperArid.lake()), kinds(hyperArid),
                count(karstWet.lake()), kinds(karstWet), levels(karstWet),
                count(karstWetNoCarb.lake()), kinds(karstWetNoCarb),
                count(reference.lake()) > 0, kindCount(hyperArid, LakeWaterBalance.Kind.PLAYA) > 0,
                kindCount(karstWet, LakeWaterBalance.Kind.TARN) > 0,
                kindCount(karstWetNoCarb, LakeWaterBalance.Kind.TARN) > 0);
        System.out.print(text);
        boolean pass = count(reference.lake()) > 0
                && (playas ? kindCount(hyperArid, LakeWaterBalance.Kind.PLAYA) > 0
                          : kindCount(hyperArid, LakeWaterBalance.Kind.PLAYA) == 0)
                && (tarns ? kindCount(karstWet, LakeWaterBalance.Kind.TARN) > 0
                         : kindCount(karstWet, LakeWaterBalance.Kind.TARN) == 0)
                && kindCount(karstWetNoCarb, LakeWaterBalance.Kind.TARN) == 0
                && (tarns ? outflow(karstWet) == 0 && count(karstWet.lake()) < count(reference.lake())
                         : true);
        if (!pass) {
            System.out.println("BASIN SUBTYPE FAIL");
            System.exit(2);
        }
        System.out.println("BASIN SUBTYPE PASS");
    }

    private static LakeWaterBalance.Result solve(double[] bed, double[] level, boolean[] resolved,
                                                 int[] parent, double weightValue, double[] carbonate) {
        LakeWaterBalance balance = new LakeWaterBalance(N, N, 2.0, bed,
                new EquilibriumWater.Surface(level, resolved, parent, 0, 0, 0));
        boolean[] sea = new boolean[N * N], border = new boolean[N * N];
        return balance.solve(CLIMATE, sea, border, null, null, filled(N * N, weightValue), carbonate);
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

    private static int kindCount(LakeWaterBalance.Result r, LakeWaterBalance.Kind kind) {
        int n = 0;
        for (LakeWaterBalance.Basin b : r.basins()) if (b.kind() == kind) n++;
        return n;
    }

    private static String kinds(LakeWaterBalance.Result r) {
        int lake = 0, playa = 0, tarn = 0;
        for (LakeWaterBalance.Basin b : r.basins()) {
            switch (b.kind()) {
                case PLAYA -> playa++;
                case TARN -> tarn++;
                default -> lake++;
            }
        }
        return "LAKE=" + lake + " PLAYA=" + playa + " TARN=" + tarn;
    }

    private static String levels(LakeWaterBalance.Result r) {
        for (LakeWaterBalance.Basin b : r.basins()) {
            if (b.kind() == LakeWaterBalance.Kind.TARN) {
                return String.format(Locale.ROOT, "%.3f (cap=bed+4.5)", b.level());
            }
        }
        return "-";
    }

    private static double outflow(LakeWaterBalance.Result r) {
        double sum = 0;
        for (LakeWaterBalance.Basin b : r.basins()) sum += b.outflow();
        return sum;
    }
}
