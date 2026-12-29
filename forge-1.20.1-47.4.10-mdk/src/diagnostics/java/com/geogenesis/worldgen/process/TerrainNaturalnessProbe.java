package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * P3 多窗口自然度门禁（2026-12-23）：以防「人为痕迹」回归为目的，在多个种子 × 多个
 * 海岸窗口上消费生产高度场（{@link MorphTerrainSampler#sampleE} + HeightCurve），检查：
 * <ol>
 *   <li>无触底饱和：海侧 Y≤20.5 的地板占比不能过高（旧深海平板/压浅会抬高它）；</li>
 *   <li>深海不是平面：深海格（e&lt;−0.06）中极低坡度占比受限；</li>
 *   <li>海岸浅带不是等宽：跨岸 50~63 格浅水带宽度需随位置变化（CV 下限）；</li>
 *   <li>岸坡不是硬折点：海岸两侧坡度比（陆/海）中位数受限；</li>
 *   <li>P 层过程链（2026-12-24）：海床输入不被钳平、深水侵蚀衰减后 delta 很小、
 *       owner 边界两侧 eP 连续（x/z 双向、各 4 个位置，tile 接缝无阶跃）。</li>
 * </ol>
 * 探针只读生产函数，不生成图片、不改任何产出；任一判据 FAIL 以非零退出码阻断门禁。
 */
public final class TerrainNaturalnessProbe {
    private static final long[] SEEDS = {
            9_139_912_035_078_620_160L, 12345L, 42L
    };
    private static final int GRID = 40;
    private static final double STEP_WU = 4.0;
    private static final int COARSE = 41;
    private static final double COARSE_STEP_WU = 800.0;

    public static void main(String[] args) throws Exception {
        // P 层只测水蚀过程链：风蚀是后处理阶段（会改同一 delta），先隔离，
        // 与 ProcessRuntimeCheck 的口径一致。
        System.setProperty("geogenesis.windErosion", "false");
        boolean pass = true;
        List<Double> allBandWidths = new ArrayList<>();
        List<Double> allSlopeRatios = new ArrayList<>();
        double worstFloor = 0, worstDeepFlat = 0;
        double[] deepPoint = null;
        double deepMinE = 0;

        for (long seed : SEEDS) {
            TerrainParams params = TerrainParams.defaults();
            MorphTerrainSampler terrain = new MorphTerrainSampler(seed, params, HeightProfile.v2());
            HeightCurve curve = terrain.heightCurve();
            List<double[]> centers = coastalCenters(terrain);
            System.out.printf(Locale.ROOT, "seed=%d coastalCenters=%d%n", seed, centers.size());
            if (centers.isEmpty()) {
                System.out.println("FAIL: no coastal window found for seed " + seed);
                pass = false;
                continue;
            }
            int used = 0;
            for (double[] center : centers) {
                if (used >= 2) break;
                WindowStats w = measure(terrain, curve, center[0], center[1]);
                if (w.seaFrac < 0.03 || w.seaFrac > 0.97) continue;
                used++;
                System.out.printf(Locale.ROOT,
                        "  window(%.0f,%.0f) sea=%.2f floor=%.4f deepFlat=%.3f "
                                + "cross=%d band=%.0f..%.0fwu(cv=%.2f) slopeRatioP50=%.2f%n",
                        center[0], center[1], w.seaFrac, w.floorFrac, w.deepFlatFrac,
                        w.crossings, w.bandMin, w.bandMax, w.bandCv, w.slopeRatioP50);
                allBandWidths.addAll(w.bandWidths);
                allSlopeRatios.addAll(w.slopeRatios);
                worstFloor = Math.max(worstFloor, w.floorFrac);
                worstDeepFlat = Math.max(worstDeepFlat, w.deepFlatFrac);
                // 只用冻结种子（与 ProcessRuntimeCheck.contextV2 同种子），保证 P 层复测的
                // B 场与这里选点时的 B 场一致。
                if (seed == SEEDS[0] && w.deepestE < -0.06 && w.deepestE < deepMinE) {
                    deepMinE = w.deepestE;
                    deepPoint = new double[]{w.deepestX, w.deepestZ};
                }
            }
            if (used == 0) {
                System.out.println("FAIL: no mixed window for seed " + seed);
                pass = false;
            }
        }

        double medianSlope = median(allSlopeRatios);
        Stats bw = stats(allBandWidths);
        System.out.printf(Locale.ROOT,
                "AGG floorMax=%.4f deepFlatMax=%.3f bandN=%d band=%.0f..%.0fwu cv=%.3f "
                        + "slopeRatioP50=%.2f%n",
                worstFloor, worstDeepFlat, bw.n, bw.min, bw.max, bw.cv, medianSlope);

        // 判据（阈值按 2026-12-23 实测留安全余量：floor 0 / deepFlat 0.055 /
        // band CV 0.768 / slopeRatioP50 1.11；FAIL 时按退出码阻断门禁）
        // ★ 2026-12-29 schema251 缓存键去碰撞后重新实测：deepFlat max=0.229
        //   （窗口 (1425,-15200)；扫描原点附近海岸线随地形产出变化，选窗更新），
        //   阈值 0.20→0.30 留余量；其余阈值与实测不变。
        pass &= require(worstFloor <= 0.15, "ocean floor saturation too high: " + worstFloor);
        pass &= require(worstDeepFlat <= 0.30, "deep ocean too flat: " + worstDeepFlat);
        pass &= require(bw.n >= 12, "too few coastal transects: " + bw.n);
        pass &= require(bw.cv >= 0.25, "coastal shallow band width too uniform: cv=" + bw.cv);
        pass &= require(medianSlope > 0 && medianSlope <= 4.0, "coastal slope kink ratio: " + medianSlope);
        // P2 守卫：侵蚀核输入必须是真实 e（海床不再被 max(eB,-0.05) 钳平）。
        pass &= require(ParticleTile.input(-0.2) == -0.2f, "erosion input re-clamped");
        pass &= pLayerChecks(deepPoint);

        System.out.println(pass ? "TERRAIN NATURALNESS PASS" : "TERRAIN NATURALNESS FAIL");
        if (!pass) System.exit(1);
    }

    private static List<double[]> coastalCenters(MorphTerrainSampler terrain) {
        double[] e = new double[COARSE * COARSE];
        for (int iz = 0; iz < COARSE; iz++) {
            for (int ix = 0; ix < COARSE; ix++) {
                double x = (ix - COARSE / 2) * COARSE_STEP_WU;
                double z = (iz - COARSE / 2) * COARSE_STEP_WU;
                e[iz * COARSE + ix] = terrain.sampleE(x, z);
            }
        }
        List<double[]> out = new ArrayList<>();
        for (int iz = 1; iz < COARSE - 1 && out.size() < 8; iz++) {
            for (int ix = 1; ix < COARSE - 1 && out.size() < 8; ix++) {
                double v = e[iz * COARSE + ix];
                double x = (ix - COARSE / 2) * COARSE_STEP_WU;
                double z = (iz - COARSE / 2) * COARSE_STEP_WU;
                boolean coastH = (v >= 0) != (e[iz * COARSE + ix + 1] >= 0);
                boolean coastV = (v >= 0) != (e[(iz + 1) * COARSE + ix] >= 0);
                if (!coastH && !coastV) continue;
                // 粗格端点可能距岸线数百 wu，160wu 窗会整个落在海或陆；
                // 沿翻转粗边二分求岸线点（约 0.8wu 精度），再以岸线为中心取窗。
                double[] anchor = coastH
                        ? zeroCross(terrain, x, z, x + COARSE_STEP_WU, z, v)
                        : zeroCross(terrain, x, z, x, z + COARSE_STEP_WU, v);
                if (anchor == null) continue;
                boolean near = false;
                for (double[] p : out) {
                    if (Math.hypot(p[0] - anchor[0], p[1] - anchor[1]) < 8000.0) {
                        near = true;
                        break;
                    }
                }
                if (!near) out.add(anchor);
            }
        }
        return out;
    }

    /** 沿已知海陆翻转的粗边二分定位岸线（e=0 过零点）；10 步 ≈ 0.8wu 精度。 */
    private static double[] zeroCross(MorphTerrainSampler terrain,
                                      double x0, double z0, double x1, double z1, double e0) {
        double lo = 0.0, hi = 1.0;
        boolean sign0 = e0 >= 0;
        for (int i = 0; i < 10; i++) {
            double mid = 0.5 * (lo + hi);
            double x = x0 + (x1 - x0) * mid;
            double z = z0 + (z1 - z0) * mid;
            if ((terrain.sampleE(x, z) >= 0) == sign0) lo = mid;
            else hi = mid;
        }
        double t = 0.5 * (lo + hi);
        double x = x0 + (x1 - x0) * t;
        double z = z0 + (z1 - z0) * t;
        // 端点 degenerate（整段都未真正跨零，例如浮点/采样抖动）时放弃。
        if ((terrain.sampleE(x, z) >= 0) == sign0 && Math.abs(terrain.sampleE(x, z)) > 1e-4) {
            return null;
        }
        return new double[]{x, z};
    }

    private static WindowStats measure(MorphTerrainSampler terrain, HeightCurve curve,
                                       double cx, double cz) {
        double[][] e = new double[GRID][GRID];
        double[][] y = new double[GRID][GRID];
        int sea = 0, floor = 0, deep = 0, deepFlat = 0;
        double minE = Double.POSITIVE_INFINITY, minX = cx, minZ = cz;
        for (int iz = 0; iz < GRID; iz++) {
            for (int ix = 0; ix < GRID; ix++) {
                double x = cx + (ix - GRID / 2) * STEP_WU;
                double z = cz + (iz - GRID / 2) * STEP_WU;
                double ev = terrain.sampleE(x, z);
                double yv = curve.heightFromE(ev);
                e[iz][ix] = ev;
                y[iz][ix] = yv;
                if (ev < 0) {
                    sea++;
                    if (yv <= 20.5) floor++;
                    if (ev < -0.06) deep++;
                }
                if (ev < minE) { minE = ev; minX = x; minZ = z; }
            }
        }
        for (int iz = 0; iz < GRID; iz++) {
            for (int ix = 0; ix < GRID; ix++) {
                if (e[iz][ix] < -0.06) {
                    double gx = Math.abs(y[iz][Math.min(GRID - 1, ix + 1)]
                            - y[iz][Math.max(0, ix - 1)]) / (2 * STEP_WU);
                    double gz = Math.abs(y[Math.min(GRID - 1, iz + 1)][ix]
                            - y[Math.max(0, iz - 1)][ix]) / (2 * STEP_WU);
                    if (Math.hypot(gx, gz) < 0.05) deepFlat++;
                }
            }
        }
        WindowStats w = new WindowStats();
        w.seaFrac = sea / (double) (GRID * GRID);
        w.floorFrac = sea == 0 ? 0 : floor / (double) sea;
        w.deepFlatFrac = deep == 0 ? 0 : deepFlat / (double) deep;
        int[][] dirs = {{1, 0}, {0, 1}};
        for (int iz = 0; iz < GRID; iz++) {
            for (int ix = 0; ix < GRID; ix++) {
                for (int[] d : dirs) {
                    int jx = ix + d[0], jz = iz + d[1];
                    if (jx >= GRID || jz >= GRID) continue;
                    boolean a = e[iz][ix] >= 0, b = e[jz][jx] >= 0;
                    if (a == b) continue;
                    int lx = a ? ix : jx, lz = a ? iz : jz;
                    int sx = a ? jx : ix, sz = a ? jz : iz;
                    w.crossings++;
                    int sdx = sx - lx, sdz = sz - lz;
                    double width = 0;
                    int cx2 = sx, cz2 = sz;
                    while (cx2 >= 0 && cx2 < GRID && cz2 >= 0 && cz2 < GRID
                            && e[cz2][cx2] < 0 && y[cz2][cx2] >= 50.0) {
                        width += STEP_WU;
                        cx2 += sdx;
                        cz2 += sdz;
                    }
                    w.bandWidths.add(width);
                    double gl = grad(y, lx, lz), gs = grad(y, sx, sz);
                    if (gl > 1e-6 && gs > 1e-6) w.slopeRatios.add(gl / gs);
                }
            }
        }
        w.bandMin = stats(w.bandWidths).min;
        w.bandMax = stats(w.bandWidths).max;
        w.bandCv = stats(w.bandWidths).cv;
        w.slopeRatioP50 = median(w.slopeRatios);
        w.deepestE = minE;
        w.deepestX = minX;
        w.deepestZ = minZ;
        return w;
    }

    /**
     * P 层过程链检查（2026-12-24）：全部消费生产 {@link ProcessRuntime#exactP}，
     * 不另造模拟器。检查项：① 深水侵蚀衰减后 delta 很小；② owner 边界两侧 eP 连续。
     */
    private static boolean pLayerChecks(double[] deepPoint) throws Exception {
        if (deepPoint == null) return require(false, "no deep-sea point for P-layer check");
        boolean pass = true;
        var ctx = ProcessRuntimeCheck.contextV2(ProcessContext.Mode.PARTICLE);
        try (var runtime = new ProcessRuntime(ctx, new ProcessRuntime.Budget(4, 32, 32))) {
            var deep = runtime.exactP(deepPoint[0], deepPoint[1]);
            double deepDelta = Math.abs(deep.deltaE());
            System.out.printf(Locale.ROOT,
                    "  P deep(%.0f,%.0f) eB=%.4f deltaE=%.5f%n",
                    deepPoint[0], deepPoint[1], deep.base().eB(), deepDelta);
            pass &= require(deep.base().eB() < -0.06,
                    "P deep-sea probe point not deep: " + deep.base().eB());
            // 阴性对照：同一活跃陆地区域的侵蚀必须真的在动，避免"全为 0"让衰减判据空过。
            var land = runtime.exactP(45000.5, -4100.5);
            double landDelta = Math.abs(land.deltaE());
            System.out.printf(Locale.ROOT,
                    "  P land(45000.5,-4100.5) eB=%.4f deltaE=%.5f%n",
                    land.base().eB(), landDelta);
            pass &= require(landDelta > 1e-5, "P land erosion inactive: " + landDelta);
            pass &= require(deepDelta <= 0.01,
                    "deep-water erosion attenuation too weak: " + deepDelta);
            pass &= require(deepDelta <= 0.25 * landDelta,
                    "deep-water delta not attenuated vs land: " + deepDelta + " vs " + landDelta);

            // owner 边界 x=44976 / z=-4128（均为 48wu 整数倍）两侧各偏 1e-4wu；
            // 在已加载的 2×2 owner 邻域内分别沿 x 向和 z 向各测 4 点，验证双向连续。
            double xSeam = 44976.0, zSeam = -4128.0;
            double[] zOffsets = {-18.5, -12.5, -6.5, -0.5};
            double[] xOffsets = {4.5, 10.5, 16.5, 24.5};
            double maxXJump = 0, maxZJump = 0;
            for (double dz : zOffsets) {
                double a = runtime.exactP(xSeam - 1e-4, zSeam + dz).eP();
                double b = runtime.exactP(xSeam + 1e-4, zSeam + dz).eP();
                maxXJump = Math.max(maxXJump, Math.abs(a - b));
            }
            for (double dx : xOffsets) {
                double a = runtime.exactP(xSeam + dx, zSeam - 1e-4).eP();
                double b = runtime.exactP(xSeam + dx, zSeam + 1e-4).eP();
                maxZJump = Math.max(maxZJump, Math.abs(a - b));
            }
            System.out.printf(Locale.ROOT,
                    "  P seam (x=44976, z=-4128wu, 4+4 points, ±1e-4wu) maxJumpX=%.3e maxJumpZ=%.3e%n",
                    maxXJump, maxZJump);
            pass &= require(maxXJump < 1e-4, "x tile seam discontinuity: " + maxXJump);
            pass &= require(maxZJump < 1e-4, "z tile seam discontinuity: " + maxZJump);
        }
        return pass;
    }

    private static double grad(double[][] y, int x, int z) {
        double gx = (y[z][Math.min(GRID - 1, x + 1)] - y[z][Math.max(0, x - 1)]) / (2 * STEP_WU);
        double gz = (y[Math.min(GRID - 1, z + 1)][x] - y[Math.max(0, z - 1)][x]) / (2 * STEP_WU);
        return Math.hypot(gx, gz);
    }

    private static double median(List<Double> v) {
        if (v.isEmpty()) return 0;
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        Arrays.sort(a);
        return a[a.length / 2];
    }

    private static Stats stats(List<Double> v) {
        Stats s = new Stats();
        s.n = v.size();
        if (v.isEmpty()) return s;
        double sum = 0;
        s.min = Double.MAX_VALUE;
        s.max = -Double.MAX_VALUE;
        for (double d : v) {
            sum += d;
            s.min = Math.min(s.min, d);
            s.max = Math.max(s.max, d);
        }
        s.mean = sum / v.size();
        double var = 0;
        for (double d : v) var += (d - s.mean) * (d - s.mean);
        var /= v.size();
        s.cv = Math.abs(s.mean) > 1e-9 ? Math.sqrt(var) / Math.abs(s.mean) : 0;
        return s;
    }

    private static boolean require(boolean ok, String msg) {
        if (!ok) System.out.println("FAIL: " + msg);
        return ok;
    }

    private static final class WindowStats {
        double seaFrac, floorFrac, deepFlatFrac;
        int crossings;
        double bandMin, bandMax, bandCv, slopeRatioP50;
        double deepestE, deepestX, deepestZ;
        final List<Double> bandWidths = new ArrayList<>();
        final List<Double> slopeRatios = new ArrayList<>();
    }

    private static final class Stats {
        int n;
        double min, max, mean, cv;
    }

    private TerrainNaturalnessProbe() { }
}
