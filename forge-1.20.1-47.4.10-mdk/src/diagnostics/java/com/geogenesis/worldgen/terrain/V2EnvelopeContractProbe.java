package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Arrays;
import java.util.Locale;

/**
 * V2「动态高度范围 + 站点级类型布局」契约探针（2026-12-05，阶段 4 门禁用）。
 *
 * <h2>判据（任一失败 ⇒ {@code System.exit(1)}）</h2>
 * <ol>
 *   <li><b>顺序 / 窗口无关</b>：同一批点（跨越 Morph 1024wu tile 边界）用三个独立采样器
 *       分别以「正序 / 逆序 / 每步先跳到远点再回来」采样，{@code e} 必须<b>逐位相同</b>。
 *       站点级类型选择在建 tile 时算一次，若它依赖查询窗口或遍历顺序，这里必红。</li>
 *   <li><b>类型跟带</b>：带内山地权重均值 ≥ 带外 × 1.5；带外主导为山地 ≤ 20%。</li>
 *   <li><b>动态范围</b>：带内陆地 Y 的 P90 ≥ 带外 P90 + 30 格（同一把尺子下带内明显更高）。</li>
 *   <li><b>全局边界</b>：所有陆地 Y ∈ [{@code surfaceMinY}, {@code surfaceMaxY}]；
 *       接近峰顶上界（Y ≥ 上界−2）的「平顶」占比 &lt; 0.05%。</li>
 * </ol>
 *
 * <p>本探针用 {@link TerrainParams#defaults()}（契约与用户 toml 调参无关；
 * 观感诊断请看 {@code V2EnvelopeLayoutProbe}，它读真实 toml）。</p>
 *
 * <p>用法：{@code gradlew runV2EnvelopeContractProbe}（已挂入 {@code verifyV2}）。</p>
 */
public final class V2EnvelopeContractProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    /** 与 V2TypeLayoutOverlapProbe 同口径的构造带判定门限。 */
    private static final double BELT_GATE = 0.35;
    /** MorphLandField 的世界固定 tile 边长（wu）。 */
    private static final double TILE_WU = 1024.0;

    private V2EnvelopeContractProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TerrainParams params = TerrainParams.defaults();
        HeightProfile profile = HeightProfile.v2();
        boolean pass = true;
        pass &= orderIndependence(params, profile);
        pass &= typeAndRange(params, profile);
        System.out.println(pass ? "PASS V2EnvelopeContractProbe" : "FAIL V2EnvelopeContractProbe");
        if (!pass) System.exit(1);
    }

    // ============================================================ 1) 顺序 / 窗口无关

    private static boolean orderIndependence(TerrainParams params, HeightProfile profile) {
        // 跨越 tile 边界 x=4096 / z=8192 的一小片网格（48wu ≈ 96 格步长）。
        int n = 26;
        double x0 = 3600.0, z0 = 7800.0, step = 48.0;
        double[][] forward = new double[n][n];
        double[][] reverse = new double[n][n];
        double[][] jumped = new double[n][n];

        MorphTerrainSampler a = new MorphTerrainSampler(SEED, params, profile);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                forward[j][i] = a.sampleE(x0 + i * step, z0 + j * step);
            }
        }
        MorphTerrainSampler b = new MorphTerrainSampler(SEED, params, profile);
        for (int j = n - 1; j >= 0; j--) {
            for (int i = n - 1; i >= 0; i--) {
                reverse[j][i] = b.sampleE(x0 + i * step, z0 + j * step);
            }
        }
        MorphTerrainSampler c = new MorphTerrainSampler(SEED, params, profile);
        int k = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                // 每步先把 12 个 tile 之外的远点采一遍（>LRU 容量 8 ⇒ 逐出，回来必须重建）。
                c.sampleE(60_000.0 + k * 3_333.0, -60_000.0 + k * 1_777.0);
                k++;
                jumped[j][i] = c.sampleE(x0 + i * step, z0 + j * step);
            }
        }

        int mismatchForwardReverse = 0;
        int mismatchJumped = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                long fa = Double.doubleToLongBits(forward[j][i]);
                if (fa != Double.doubleToLongBits(reverse[j][i])) mismatchForwardReverse++;
                if (fa != Double.doubleToLongBits(jumped[j][i])) mismatchJumped++;
            }
        }
        int total = n * n;
        System.out.printf(Locale.ROOT,
                "[1] 顺序/窗口无关：%d 点  正序vs逆序 不一致=%d  正序vs远跳穿插 不一致=%d%n",
                total, mismatchForwardReverse, mismatchJumped);
        boolean ok = mismatchForwardReverse == 0 && mismatchJumped == 0;
        System.out.println("    ⇒ " + (ok ? "PASS" : "FAIL"));
        return ok;
    }

    // ============================================================ 2/3/4) 类型 + 范围

    private static boolean typeAndRange(TerrainParams params, HeightProfile profile) {
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params, profile);
        HeightCurve curve = sampler.heightCurve();
        V2InfiniteTerrain v2 = new V2InfiniteTerrain(SEED,
                new TectonicField(SEED, params, TectonicField.Parameters.V2_REFERENCE),
                params.horizontalScale());
        double hs = params.horizontalScale();
        int n = 120;
        double x0 = 1800.0, z0 = 6000.0, step = 40.0;   // 4800wu 窗口，跨多条带

        long inBelt = 0, outBelt = 0, outMountainDominant = 0;
        double inMountain = 0.0, outMountain = 0.0;
        double[] inY = new double[n * n];
        double[] outY = new double[n * n];
        int inYn = 0, outYn = 0;
        int outOfBounds = 0, nonFinite = 0, flatTop = 0;
        int landCount = 0;

        for (int j = 0; j < n; j++) {
            double wz = z0 + j * step;
            for (int i = 0; i < n; i++) {
                double wx = x0 + i * step;
                BaseColumn col = sampler.sampleColumn(wx, wz);
                double y = curve.heightFromE(col.e);
                if (!Double.isFinite(y)) {
                    nonFinite++;
                } else if (y < profile.surfaceMinY() || y > profile.surfaceMaxY()) {
                    outOfBounds++;
                }
                if (col.e <= 0.0) continue;
                landCount++;
                if (y >= profile.surfaceMaxY() - 2.0) flatTop++;
                double bx = wx * hs, bz = wz * hs;
                var layout = v2.tectonicLayout(v2.crustField().crust(bx, bz), bx, bz);
                double belt = Math.max(layout.orogen(), Math.max(layout.collision(), layout.rift()));
                double mountainW = col.typeWeights[TerrainClass.MOUNTAINS.ordinal()];
                if (belt >= BELT_GATE) {
                    inBelt++;
                    inMountain += mountainW;
                    inY[inYn++] = y;
                } else {
                    outBelt++;
                    outMountain += mountainW;
                    outY[outYn++] = y;
                    if (col.terrainType == TerrainClass.MOUNTAINS) outMountainDominant++;
                }
            }
        }
        if (inBelt == 0 || outBelt == 0) {
            System.out.println("[2~4] 样本不足（带内 " + inBelt + " / 带外 " + outBelt + "）⇒ FAIL");
            return false;
        }
        Arrays.sort(inY, 0, inYn);
        Arrays.sort(outY, 0, outYn);
        double inM = inMountain / inBelt;
        double outM = outMountain / outBelt;
        double ratio = outM > 1e-9 ? inM / outM : Double.POSITIVE_INFINITY;
        double outsideDominantFrac = outMountainDominant / (double) outBelt;
        double inP90 = percentile(inY, inYn, 0.90);
        double outP90 = percentile(outY, outYn, 0.90);
        double flatTopFrac = landCount == 0 ? 0.0 : flatTop / (double) landCount;

        boolean beltOk = ratio >= 1.5;
        boolean outsideOk = outsideDominantFrac <= 0.20;
        boolean rangeOk = inP90 >= outP90 + 30.0;
        boolean boundsOk = nonFinite == 0 && outOfBounds == 0 && flatTopFrac < 0.0005;

        System.out.printf(Locale.ROOT,
                "[2] 类型跟带：带内 n=%d 山地权重=%.4f / 带外 n=%d 山地权重=%.4f  比值=%.2f  带外主导山地=%.2f%%%n",
                inBelt, inM, outBelt, outM, ratio, 100.0 * outsideDominantFrac);
        System.out.println("    ⇒ " + ((beltOk && outsideOk) ? "PASS" : "FAIL")
                + (beltOk ? "" : "（比值 < 1.5）") + (outsideOk ? "" : "（带外山地 > 20%）"));
        System.out.printf(Locale.ROOT,
                "[3] 动态范围：带内 Y P90=%.1f / 带外 P90=%.1f  差值=%.1f 格（要求 ≥ 30）%n",
                inP90, outP90, inP90 - outP90);
        System.out.println("    ⇒ " + (rangeOk ? "PASS" : "FAIL"));
        System.out.printf(Locale.ROOT,
                "[4] 全局边界：非有限=%d 越界=%d 平顶(Y≥上界−2)=%.4f%%（陆地 %d 点）%n",
                nonFinite, outOfBounds, 100.0 * flatTopFrac, landCount);
        System.out.println("    ⇒ " + (boundsOk ? "PASS" : "FAIL"));
        return beltOk && outsideOk && rangeOk && boundsOk;
    }

    private static double percentile(double[] sorted, int count, double q) {
        if (count == 0) return Double.NaN;
        double rank = q * (count - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(count - 1, lo + 1);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
    }
}