package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 陆海内容一致性审查（2026-12-03）。
 *
 * <h2>查什么</h2>
 * <p>用户指出「海洋陆地各自内容都被不同程度的破坏了」「海岸都碎死了」。
 * 本探针把问题量化成两条<b>矛盾率</b>：</p>
 * <ol>
 *   <li><b>陆中带海</b>：地壳值明确偏陆（{@code c > landLo}）却算出了海面以下高度；</li>
 *   <li><b>海中带陆</b>：地壳值明确偏洋（{@code c < seaHi}）却算出了海面以上高度。</li>
 * </ol>
 * <p>两者都应是零。非零即说明某个叠加项把整体层的内容盖掉了。</p>
 *
 * <h2>还要查哪些项在越权</h2>
 * <p>用户口径：<b>局部地形由地形类型负责，板块/整体层只定分布格局</b>。
 * 所以本探针同时报告整体层里每一项的<b>空间尺度</b>与它造成的跨零翻转量 ——
 * 波长只有几百格却振幅上千米的项，就是越界在造"局部地形"。</p>
 *
 * <p>用法：{@code gradlew runV2LayerConsistencyProbe}</p>
 */
public final class V2LayerConsistencyProbe {

    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    private static final int SIZE = 400;
    private static final double BPP = 30.0;

    /** 明确偏陆的地壳阈值：远高于海岸（约 0.53），不受任何噪声抖动影响。 */
    private static final double LAND_LO = 0.62;
    /** 明确偏洋的地壳阈值：远低于海岸。 */
    private static final double SEA_HI = 0.38;

    private V2LayerConsistencyProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        V2InfiniteTerrain terrain = buildTerrain();

        int landSamples = 0;
        int landAsSea = 0;
        int seaSamples = 0;
        int seaAsLand = 0;
        // 分项归因：去掉某一项后是否还穿零
        int landAsSeaWithoutBasin = 0;
        int landAsSeaWithoutInterior = 0;
        int landAsSeaWithoutH0 = 0;
        int seaAsLandWithoutBathymetry = 0;
        // 各分项的实测幅值（判断谁在越权造局部地形）
        double interiorAbsMax = 0.0;
        double basinAbsMax = 0.0;
        double h0AbsMax = 0.0;

        double half = SIZE * BPP * 0.5;
        for (int j = 0; j < SIZE; j++) {
            double z = -half + (j + 0.5) * BPP;
            for (int i = 0; i < SIZE; i++) {
                double x = -half + (i + 0.5) * BPP;
                double c = terrain.crustField().crust(x, z);
                V2InfiniteTerrain.BaseComponents b = terrain.baseComponents(c, x, z);
                // 生产口径：baseHeightMetres = 基面 + 构造趋势（不再做分位重映射）。
                double h = b.total() + terrain.trendMetres(x, z);
                interiorAbsMax = Math.max(interiorAbsMax, Math.abs(b.interior()));
                basinAbsMax = Math.max(basinAbsMax, Math.abs(b.basin()));
                h0AbsMax = Math.max(h0AbsMax, Math.abs(b.background()));
                if (c > LAND_LO) {
                    landSamples++;
                    if (h <= 0.0) {
                        landAsSea++;
                        if (b.total() - b.basin() > 0.0) landAsSeaWithoutBasin++;
                        if (b.total() - b.interior() > 0.0) landAsSeaWithoutInterior++;
                        if (b.total() - b.background() > 0.0) landAsSeaWithoutH0++;
                    }
                } else if (c < SEA_HI) {
                    seaSamples++;
                    if (h > 0.0) seaAsLand++;
                }
            }
        }

        System.out.println("=== 陆海内容一致性审查 ===");
        System.out.printf(Locale.ROOT, "窗口 %.0f×%.0f 格  (%d×%d, %.0f 格/像素)%n",
                SIZE * BPP, SIZE * BPP, SIZE, SIZE, BPP);
        System.out.println();
        System.out.println("【分项实测幅值】整体层里每一项最多能改多少高度：");
        System.out.printf(Locale.ROOT, "  内陆起伏 interior : ±%.0f 米  (波长 大陆格距×%.2f ≈ %.0f 格)%n",
                interiorAbsMax, V2InfiniteTerrain.INTERIOR_WAVELENGTH_RATIO,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID
                        * V2InfiniteTerrain.INTERIOR_WAVELENGTH_RATIO);
        System.out.printf(Locale.ROOT, "  盆地     basin    : ±%.0f 米  (同上波长)%n",
                basinAbsMax);
        System.out.printf(Locale.ROOT, "  背景起伏 H0       : ±%.0f 米  (波长 ≈ 大陆格距×0.52)%n",
                h0AbsMax);
        System.out.println("  海洋起伏         : 已移除（生产 oceanLocalDelta/OceanFeatures 负责，门控已同源）");
        System.out.println();
        System.out.printf(Locale.ROOT, "【陆中带海】明确陆地 (c>%.2f) 样本 %d%n", LAND_LO, landSamples);
        System.out.printf(Locale.ROOT, "  算出海面以下: %d  = %.2f%%%n",
                landAsSea, pct(landAsSea, landSamples));
        if (landAsSea > 0) {
            System.out.printf(Locale.ROOT, "  ⇒ 去掉「盆地」后仍为海: %d  (该项导致穿零 %d)%n",
                    landAsSeaWithoutBasin, landAsSea - landAsSeaWithoutBasin);
            System.out.printf(Locale.ROOT, "  ⇒ 去掉「内陆起伏」后仍为海: %d  (该项导致穿零 %d)%n",
                    landAsSeaWithoutInterior, landAsSea - landAsSeaWithoutInterior);
            System.out.printf(Locale.ROOT, "  ⇒ 去掉「H0」后仍为海: %d  (该项导致穿零 %d)%n",
                    landAsSeaWithoutH0, landAsSea - landAsSeaWithoutH0);
        }
        System.out.println();
        System.out.printf(Locale.ROOT, "【海中带陆】明确海洋 (c<%.2f) 样本 %d%n", SEA_HI, seaSamples);
        System.out.printf(Locale.ROOT, "  算出海面以上: %d  = %.2f%%%n",
                seaAsLand, pct(seaAsLand, seaSamples));
        if (seaAsLand > 0) {
            System.out.printf(Locale.ROOT, "  （海洋起伏已移除；该值应恒为 0）%n");
        }
        System.out.println();
        System.out.println("=== 陆地高度分位（生产口径：基面 + 趋势，无重映射）===");
        System.out.println("（判据：p90 不应远高于 1800 米；若 p50 就 >1500，说明整体层把陆地抬得过高）");
        double[] rawLand = new double[landSamples];
        int k = 0;
        double half2 = SIZE * BPP * 0.5;
        for (int j = 0; j < SIZE; j++) {
            double z = -half2 + (j + 0.5) * BPP;
            for (int i = 0; i < SIZE; i++) {
                double x = -half2 + (i + 0.5) * BPP;
                double c = terrain.crustField().crust(x, z);
                if (c > LAND_LO) {
                    double h = terrain.baseHeightMetres(x, z);
                    if (h > 0.0) {
                        rawLand[k++] = h;
                    }
                }
            }
        }
        rawLand = java.util.Arrays.copyOf(rawLand, k);
        java.util.Arrays.sort(rawLand);
        System.out.printf(Locale.ROOT, "  样本 %d（raw>0 的明确陆地）%n", k);
        for (double p : new double[]{0.50, 0.75, 0.90, 0.97, 0.995}) {
            int idx = Math.min(k - 1, (int) Math.round(p * (k - 1)));
            System.out.printf(Locale.ROOT, "  p%-6.1f %6.0f 米%n", p * 100, rawLand[idx]);
        }
        System.out.printf(Locale.ROOT, "  最大值   %6.0f 米%n", k > 0 ? rawLand[k - 1] : 0.0);
        System.out.println();

        System.out.println("=== 判据 ===");
        boolean ok = landAsSea == 0 && seaAsLand == 0;
        System.out.println(ok ? "PASS：整体层没有把陆算成海 / 海算成陆"
                : "FAIL：整体层内容被叠加项破坏，见上表归因");
        if (!ok) System.exit(1);
    }

    private static double pct(int part, int whole) {
        return whole <= 0 ? 0.0 : 100.0 * part / whole;
    }

    private static V2InfiniteTerrain buildTerrain() {
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                new TectonicField.Parameters(SPACING / HS, 0.45, 0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));
        return new V2InfiniteTerrain(SEED, tectonic, HS,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS, 1.0);
    }
}