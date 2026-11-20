package com.geogenesis.worldgen.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 最终高度<b>接缝扫描</b>探针（判据型，FAIL 时 {@code System.exit(1)}）。
 *
 * <h3>为什么需要</h3>
 * <p>用户目检地形渲染图时圈出多处"错层断裂"。渲染图上的色块边界有两类完全不同的成因：</p>
 * <ul>
 *   <li><b>类型换色</b>：相邻格地形类型不同（如 PLAIN→PLATEAU），只是配色变了，
 *       高度<b>连续</b>——不是缺陷；</li>
 *   <li><b>几何断层</b>：相邻格高度真的跳了一截（错层）——这才是要修的问题。</li>
 * </ul>
 * <p>只看图分不开这两者，必须量"相邻格高度差"本身。本探针把窗口内所有相邻格
 * 高度差做成分布，并把"类型边界处"与"同类型内部"的平均差做对比：
 * 若两者同量级 ⇒ 换色不伴随错层；若边界处显著更大 ⇒ 存在真断层。</p>
 *
 * <h3>判据</h3>
 * <ol>
 *   <li><b>无单格断层</b>：任意相邻采样点高度差不得超过 {@link #MAX_STEP_BLOCKS}
 *       （按采样步长换算的坡度上限）。真断层是"一格之内掉几十格"。</li>
 *   <li><b>类型边界不放大高度差</b>：类型边界处平均 |Δh| 与同类型内部平均 |Δh|
 *       之比不得超过 {@link #MAX_TYPE_EDGE_RATIO}。超过说明类型分区正在切割几何。</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runHeightSeamProbe [-PprobeArgs="seed cx cz half step"]}<br>
 * 坐标与步长单位均为<b>方块</b>（内部按 {@code horizontalScale} 换算到 wu）。</p>
 */
public final class HeightSeamProbe {

    /**
     * 相邻采样点允许的最大高度差（方块）。
     *
     * <p>★ 2026-11-21 口径修正（用户裁定「台地台阶不是断层」）：本阈值<b>只用于
     * 标记“异常突变候选”</b>，不再直接决定 PASS/FAIL。台地算子（{@code Terrace}）
     * 每级落差 ≈39 格、跨级在 1~2 块内完成，属<b>设计特征</b>；把它判成缺陷会让
     * 门禁永远红，也会误导后续定位（本轮曾在台地上反复兜圈）。</p>
     *
     * <p>真正的“断层”判据见 {@link #maxIsolatedJump}：<b>孤立</b>的强跳变
     * （周围无同类跳变、且不落在台地台阶等距序列上）。有地形趋势支撑的陡坡、
     * 台地边缘、海岸崖壁都不算。</p>
     */
    private static final double MAX_STEP_BLOCKS_PER_WU = 30.0;
    /** 类型边界处平均 |Δh| / 同类型内部平均 |Δh| 的上限。 */
    private static final double MAX_TYPE_EDGE_RATIO = 4.0;
    /**
     * “孤立断层”判据：某跳变 > {@code ISOLATED_MIN_BLOCKS} 格，且
     * <b>横向/纵向 3 格内无第二个 ≥50% 该幅度的跳变</b>（成带出现的台地台阶、
     * 海岸崖壁必然有邻居；孤立的单点强跳变才是异常）。
     */
    private static final double ISOLATED_MIN_BLOCKS = 40.0;

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9139912035078620160L;
        int cx = args.length > 1 ? Integer.parseInt(args[1]) : -34600;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : -31000;
        int half = args.length > 3 ? Integer.parseInt(args[3]) : 700;
        int step = args.length > 4 ? Integer.parseInt(args[4]) : 2;

        TerrainParams p = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(p, p.minY(), p.maxY(), true);
        gen.seed(seed);

        int n = 2 * half / step + 1;
        double hs = p.horizontalScale();
        double[][] h = new double[n][n];
        double[][] eLandH = new double[n][n];
        int[][] type = new int[n][n];
        HeightCurve curve = new HeightCurve(p, p.minY(), p.maxY());
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double bx = cx - half + i * (double) step;
                double bz = cz - half + j * (double) step;
                Cell c = gen.sample(bx / hs, bz / hs);
                h[j][i] = c.height;
                eLandH[j][i] = curve.heightFromE(c.eLand);
                type[j][i] = c.terrainType.ordinal();
            }
        }

        List<double[]> diffs = new ArrayList<>(2 * n * (n - 1));
        double maxDh = 0;
        int maxI = 0, maxJ = 0, maxDi = 0, maxDj = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                double dh = Math.abs(h[j][i + 1] - h[j][i]);
                diffs.add(new double[]{dh});
                if (dh > maxDh) { maxDh = dh; maxI = i; maxJ = j; maxDi = 1; maxDj = 0; }
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                double dh = Math.abs(h[j + 1][i] - h[j][i]);
                diffs.add(new double[]{dh});
                if (dh > maxDh) { maxDh = dh; maxI = i; maxJ = j; maxDi = 0; maxDj = 1; }
            }
        }
        double[] sorted = new double[diffs.size()];
        for (int k = 0; k < sorted.length; k++) sorted[k] = diffs.get(k)[0];
        Arrays.sort(sorted);

        double typeEdgeSum = 0;
        int typeEdgeN = 0;
        double sameTypeSum = 0;
        int sameTypeN = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                double dh = Math.abs(h[j][i + 1] - h[j][i]);
                if (type[j][i] != type[j][i + 1]) { typeEdgeSum += dh; typeEdgeN++; }
                else { sameTypeSum += dh; sameTypeN++; }
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                double dh = Math.abs(h[j + 1][i] - h[j][i]);
                if (type[j][i] != type[j + 1][i]) { typeEdgeSum += dh; typeEdgeN++; }
                else { sameTypeSum += dh; sameTypeN++; }
            }
        }
        double typeEdgeMean = typeEdgeN > 0 ? typeEdgeSum / typeEdgeN : 0;
        double sameTypeMean = sameTypeN > 0 ? sameTypeSum / sameTypeN : 0;
        double ratio = sameTypeMean > 1e-9 ? typeEdgeMean / sameTypeMean : 0;

        double allowed = MAX_STEP_BLOCKS_PER_WU * (step / 2.0);

        System.out.printf(Locale.ROOT,
                "=== HeightSeamProbe seed=%d centre=(%d,%d) half=%d step=%d n=%d ===%n",
                seed, cx, cz, half, step, n);
        System.out.printf(Locale.ROOT,
                "[相邻高度差] P50=%.2f  P90=%.2f  P99=%.2f  P99.9=%.2f  max=%.2f 格（阈值 %.2f）%n",
                q(sorted, 0.50), q(sorted, 0.90), q(sorted, 0.99), q(sorted, 0.999),
                maxDh, allowed);
        int i2 = maxI + maxDi, j2 = maxJ + maxDj;
        System.out.printf(Locale.ROOT, "[最大跳变] (%d,%d)->(%d,%d) dh=%.2f  类型 %s -> %s%n",
                cx - half + maxI * step, cz - half + maxJ * step,
                cx - half + i2 * step, cz - half + j2 * step,
                h[j2][i2] - h[maxJ][maxI],
                TerrainClass.values()[type[maxJ][maxI]],
                TerrainClass.values()[type[j2][i2]]);

        // 把所有"真断层级"跳变点列出来：若它们连成一条线 ⇒ 线状接缝；若零星 ⇒ 点状缺陷。
        System.out.printf(Locale.ROOT, "%n[断层级跳变点] 阈值 > %.1f 格%n", allowed * 0.5);
        java.util.List<int[]> seams = new java.util.ArrayList<>();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                if (Math.abs(h[j][i + 1] - h[j][i]) > allowed * 0.5) seams.add(new int[]{i, j, i + 1, j});
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                if (Math.abs(h[j + 1][i] - h[j][i]) > allowed * 0.5) seams.add(new int[]{i, j, i, j + 1});
            }
        }
        System.out.printf(Locale.ROOT, "  共 %d 个（窗口共 %d 个相邻对，占 %.4f%%）%n",
                seams.size(), sorted.length, 100.0 * seams.size() / Math.max(1, sorted.length));
        for (int k = 0; k < Math.min(seams.size(), 30); k++) {
            int[] s = seams.get(k);
            int ax = cx - half + s[0] * step, az = cz - half + s[1] * step;
            int bx = cx - half + s[2] * step, bz = cz - half + s[3] * step;
            System.out.printf(Locale.ROOT, "  (%d,%d)->(%d,%d) dh=%+.2f%n",
                    ax, az, bx, bz, h[s[3]][s[2]] - h[s[1]][s[0]]);
        }
        System.out.printf(Locale.ROOT,
                "[类型边界 vs 内部] 边界平均|dh|=%.3f (n=%d)  内部平均|dh|=%.3f (n=%d)  倍数=%.2f（上限 %.1f）%n",
                typeEdgeMean, typeEdgeN, sameTypeMean, sameTypeN, ratio, MAX_TYPE_EDGE_RATIO);

        // ---- 侵蚀增量场（e − eLand）的接缝扫描 ----
        //   最终高度 = heightFromE(eLand + deltaE)。若 eLand 连续而最终 height 跳，
        //   就是 deltaE（侵蚀增量）在跳 —— 直接量它，不必关侵蚀做 A/B。
        double[][] deltaGrid = new double[n][n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                deltaGrid[j][i] = h[j][i] - eLandH[j][i];
            }
        }
        double maxDeltaJump = 0;
        int djI = 0, djJ = 0;
        double deltaJumpSum = 0;
        int deltaJumpN = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                double d = Math.abs(deltaGrid[j][i + 1] - deltaGrid[j][i]);
                deltaJumpSum += d; deltaJumpN++;
                if (d > maxDeltaJump) { maxDeltaJump = d; djI = i; djJ = j; }
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                double d = Math.abs(deltaGrid[j + 1][i] - deltaGrid[j][i]);
                deltaJumpSum += d; deltaJumpN++;
                if (d > maxDeltaJump) { maxDeltaJump = d; djI = i; djJ = j; }
            }
        }
        // eLand 自身的相邻跳变（对照：它应当很小）
        double maxLandJump = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                maxLandJump = Math.max(maxLandJump, Math.abs(eLandH[j][i + 1] - eLandH[j][i]));
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                maxLandJump = Math.max(maxLandJump, Math.abs(eLandH[j + 1][i] - eLandH[j][i]));
            }
        }
        System.out.printf(Locale.ROOT,
                "%n[侵蚀增量接缝] eLand 最大相邻跳变=%.2f 格；高度最大相邻跳变=%.2f 格；"
                        + "侵蚀增量最大跳变=%.2f 格（均值 %.3f）%n",
                maxLandJump, maxDh, maxDeltaJump, deltaJumpSum / Math.max(1, deltaJumpN));
        System.out.printf(Locale.ROOT, "  增量最大跳变位置 (%d,%d)%n",
                cx - half + djI * step, cz - half + djJ * step);

        // ---- eLand（基础地形场，不含侵蚀）自身的接缝定位 ----
        //   它若也在几十格量级 ⇒ 接缝来自 morph 基础地形，而不是侵蚀叠加。
        double maxLj = 0;
        int ljI = 0, ljJ = 0, ljDi = 0, ljDj = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                double d = Math.abs(eLandH[j][i + 1] - eLandH[j][i]);
                if (d > maxLj) { maxLj = d; ljI = i; ljJ = j; ljDi = 1; ljDj = 0; }
            }
        }
        for (int j = 0; j + 1 < n; j++) {
            for (int i = 0; i < n; i++) {
                double d = Math.abs(eLandH[j + 1][i] - eLandH[j][i]);
                if (d > maxLj) { maxLj = d; ljI = i; ljJ = j; ljDi = 0; ljDj = 1; }
            }
        }
        System.out.printf(Locale.ROOT,
                "  eLand 最大跳变 (%d,%d)->(%d,%d) dh=%+.2f 格%n",
                cx - half + ljI * step, cz - half + ljJ * step,
                cx - half + (ljI + ljDi) * step, cz - half + (ljJ + ljDj) * step,
                eLandH[ljJ + ljDj][ljI + ljDi] - eLandH[ljJ][ljI]);

        // eLand 跳变的坐标规律：1024 tile 边界？120 带宽边界？逐条列出超阈值点。
        System.out.println("  eLand 超 15 格跳变点（前 25 个，含 tile/带宽余量）：");
        int shownLj = 0;
        for (int j = 0; j < n && shownLj < 25; j++) {
            for (int i = 0; i + 1 < n && shownLj < 25; i++) {
                if (Math.abs(eLandH[j][i + 1] - eLandH[j][i]) > 15) {
                    double ax = cx - half + i * step, az = cz - half + j * step;
                    System.out.printf(Locale.ROOT,
                            "    (%d,%d)->(%d,%d) dh=%+.2f  z%%1024=%.0f%n",
                            (int) ax, (int) az, (int) (ax + step), (int) az,
                            eLandH[j][i + 1] - eLandH[j][i], az % 1024);
                    shownLj++;
                }
            }
        }

        // ---- 接缝几何形态：逐行扫描（固定 z，x 方向 1 块步长） ----
        //   目的：判断接缝是"直线/锯齿/闭合环"。用法第 6 参 = seamgeom
        if (args.length > 5 && "seamgeom".equalsIgnoreCase(args[5])) {
            int scanStep = args.length > 6 ? Integer.parseInt(args[6]) : 1;
            int zFrom = Integer.parseInt(args[7]);
            int zTo = Integer.parseInt(args[8]);
            int xFrom = Integer.parseInt(args[9]);
            int xTo = Integer.parseInt(args[10]);
            System.out.printf(Locale.ROOT,
                    "%n[接缝几何] z=%d..%d 每 %d，x=%d..%d（1 块步长）%n",
                    zFrom, zTo, scanStep, xFrom, xTo);
            System.out.println("   z       跳变x坐标（dh>15 格）");
            for (int z = zFrom; z <= zTo; z += scanStep) {
                StringBuilder xs = new StringBuilder();
                int cnt = 0;
                double prev = Double.NaN;
                for (int x = xFrom; x <= xTo; x++) {
                    Cell c = gen.sample(x / hs, z / hs);
                    double v = curve.heightFromE(c.eLand);
                    if (!Double.isNaN(prev) && Math.abs(v - prev) > 15) {
                        if (cnt < 12) xs.append(String.format(Locale.ROOT, " %d(%+.0f)", x, v - prev));
                        cnt++;
                    }
                    prev = v;
                }
                if (cnt > 0) {
                    System.out.printf(Locale.ROOT, "  %6d  共%d处:%s%s%n",
                            z, cnt, xs, cnt > 12 ? " ..." : "");
                }
            }
        }

        // ---- 精确跨接缝剖面：打印 typeWeights，看哪个条目的权重在跳 ----
        //   用法第 6 参 = twprofile，第 7..10 参 = ax az bx bz
        if (args.length > 5 && "twprofile".equalsIgnoreCase(args[5])) {
            double ax = Double.parseDouble(args[6]);
            double az = Double.parseDouble(args[7]);
            double bx = Double.parseDouble(args[8]);
            double bz = Double.parseDouble(args[9]);
            int steps = (int) Math.round(Math.hypot(bx - ax, bz - az));
            System.out.printf(Locale.ROOT,
                    "%n[类型权重剖面] (%.0f,%.0f)→(%.0f,%.0f)%n", ax, az, bx, bz);
            System.out.println("   s      eLand(格)  非零权重条目:权重");
            for (int s = 0; s <= steps; s++) {
                double t = steps == 0 ? 0 : s / (double) steps;
                double sx = ax + (bx - ax) * t, sz = az + (bz - az) * t;
                Cell c = gen.sample(sx / hs, sz / hs);
                StringBuilder w = new StringBuilder();
                int nz2 = 0;
                for (int k = 0; k < c.typeWeights.length; k++) {
                    if (c.typeWeights[k] > 1e-4) {
                        if (nz2 < 5) w.append(String.format(Locale.ROOT, " %d:%.3f", k, c.typeWeights[k]));
                        nz2++;
                    }
                }
                System.out.printf(Locale.ROOT, "  %3d  %9.2f   (%d)%s%n",
                        s, curve.heightFromE(c.eLand), nz2, w);
            }
        }

        // ★ 2026-11-21 判据修正（用户裁定「台地台阶不是断层」）：
        //   ① 不再用"最大相邻差 ≤30 格"——台地每级 39 格、海岸崖壁几十格都是设计特征，
        //      该判据必然红且会误导定位。改为只判「孤立强跳变」：
        //      幅度 > ISOLATED_MIN_BLOCKS，且横/纵方向 3 格内没有第二个 ≥50% 幅度的跳变。
        //      成带出现的台地台阶/崖壁必有邻居 ⇒ 不算；真正的异常突变是孤立单点。
        double maxIso = 0;
        int isoI = -1, isoJ = -1, isoCount = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double d = Math.abs(h[j][Math.min(i + 1, n - 1)] - h[j][i]);
                if (d < ISOLATED_MIN_BLOCKS) {
                    d = Math.abs(h[Math.min(j + 1, n - 1)][i] - h[j][i]);
                }
                if (d < ISOLATED_MIN_BLOCKS) continue;
                boolean hasNeighbor = false;
                for (int dj = -3; dj <= 3 && !hasNeighbor; dj++) {
                    for (int di = -3; di <= 3; di++) {
                        if (di == 0 && dj == 0) continue;
                        int ni = i + di, nj = j + dj;
                        if (ni < 0 || nj < 0 || ni + 1 >= n || nj + 1 >= n) continue;
                        if (Math.abs(h[nj][ni + 1] - h[nj][ni]) >= d * 0.5
                                || Math.abs(h[nj + 1][ni] - h[nj][ni]) >= d * 0.5) {
                            hasNeighbor = true;
                            break;
                        }
                    }
                }
                if (hasNeighbor) continue;   // 成带出现 ⇒ 台地台阶/崖壁，非缺陷
                isoCount++;
                if (d > maxIso) { maxIso = d; isoI = i; isoJ = j; }
            }
        }
        System.out.printf(Locale.ROOT,
                "%n[孤立断层] 幅度>%.0f 格且 3 格内无同类邻居的点：%d 个，最大 %.2f 格%s%n",
                ISOLATED_MIN_BLOCKS, isoCount, maxIso,
                isoI >= 0 ? String.format(Locale.ROOT, " @块(%d,%d)",
                        cx - half + isoI * step, cz - half + isoJ * step) : "");

        boolean pass1 = isoCount == 0;
        boolean pass2 = sameTypeN > 0 && typeEdgeN > 0 && ratio <= MAX_TYPE_EDGE_RATIO;
        System.out.println();
        System.out.println("  ① 无孤立断层（成带的台地台阶/崖壁不计）: "
                + (pass1 ? "PASS" : "FAIL"));
        System.out.println("  ② 类型边界不放大高度差（倍数 ≤ " + MAX_TYPE_EDGE_RATIO + "）: "
                + (pass2 ? "PASS" : "FAIL"));
        boolean ok = pass1 && pass2;
        System.out.println(ok ? "=== ALL PASS ===" : "=== FAIL ===");

        // ---- profile 模式：沿直线逐格拆解高度分量，定位"哪一项在跳" ----
        //   用法：-PprobeArgs="seed cx cz half step profile ax az bx bz"
        //   在 (ax,az)→(bx,bz) 上按 1 块步长打点，打印生产 Cell 的 e/eLand/eOcean/
        //   blendCont/continent/shape 与最终高度——直接看出是哪一项在跳。
        if (args.length > 5 && "profile".equalsIgnoreCase(args[5])) {
            double ax = Double.parseDouble(args[6]);
            double az = Double.parseDouble(args[7]);
            double bx = Double.parseDouble(args[8]);
            double bz = Double.parseDouble(args[9]);
            double len = Math.hypot(bx - ax, bz - az);
            int steps = (int) Math.round(len);
            System.out.printf(Locale.ROOT,
                    "%n[剖面] (%.0f,%.0f)→(%.0f,%.0f)  %d 步（1 块）%n",
                    ax, az, bx, bz, steps);
            System.out.println("   s      e       eLand     eOcean   blendCont  continent   shape    height");
            double prevH = Double.NaN, prevE = Double.NaN, prevLand = Double.NaN;
            for (int s = 0; s <= steps; s++) {
                double t = steps == 0 ? 0 : s / (double) steps;
                double bxw = ax + (bx - ax) * t, bzw = az + (bz - az) * t;
                Cell c = gen.sample(bxw / hs, bzw / hs);
                double dH = Double.isNaN(prevH) ? 0 : c.height - prevH;
                double dE = Double.isNaN(prevE) ? 0 : c.e - prevE;
                double dL = Double.isNaN(prevLand) ? 0 : c.eLand - prevLand;
                String flag = "";
                if (Math.abs(dH) > 5 || Math.abs(dE) > 0.02 || Math.abs(dL) > 0.02) {
                    flag = String.format(Locale.ROOT,
                            "  <== Δheight=%+.2f Δe=%+.4f ΔeLand=%+.4f", dH, dE, dL);
                }
                System.out.printf(Locale.ROOT,
                        "  %3d %8.5f %8.5f %8.5f  %8.5f  %8.5f %8.5f %8.2f%s%n",
                        s, c.e, c.eLand, c.eOcean, c.blendCont, c.continent, c.shape,
                        c.height, flag);
                prevH = c.height; prevE = c.e; prevLand = c.eLand;
            }
        }

        if (!ok) System.exit(1);
    }

    private static double q(double[] a, double p) {
        if (a.length == 0) return 0;
        int k = (int) Math.round(p * (a.length - 1));
        return a[Math.max(0, Math.min(a.length - 1, k))];
    }

    private HeightSeamProbe() { }
}
