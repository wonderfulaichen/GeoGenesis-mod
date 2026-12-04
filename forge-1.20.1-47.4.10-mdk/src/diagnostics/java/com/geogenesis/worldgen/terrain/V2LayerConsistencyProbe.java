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
 *
 * <h2>★ 2026-12-04 Step 2：因果白名单更新</h2>
 * <p>构造带升级为完整响应表（{@code V2InfiniteUpliftField}）后，两类「反直觉」
 * 都是<b>因果</b>，不再算穿零：</p>
 * <ol>
 *   <li><b>陆中带海</b>：陆内裂谷响应（belt&lt;0）把谷底压到海面下 —— 红海/贝加尔型；</li>
 *   <li><b>海中带陆</b>：洋中脊/火山弧响应（belt&gt;0）把洋底抬出海面 —— 冰岛型。</li>
 * </ol>
 * <p>判据相应改为「<b>构造解释不了的</b>穿零必须为 0」；另按构造活动拆分陆地分位
 * （非构造内陆 p90 ≤ 1800 米，构造带内只报数值）。</p>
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
        // 海中带陆拆分：洋中脊/火山弧抬出来的陆地是因果（belt>0，洋洋俯冲就该成岛弧）；
        // 判据只禁止「构造抬不出来的非因果出海」。
        int seaAsLandByBelt = 0;
        // 陆中带海拆分（Step 2）：belt<0 = 裂谷响应压到海面下（红海/贝加尔型，因果）；
        // belt>=0 = 构造解释不了的落海，必须为 0。
        int landAsSeaRift = 0;
        int landAsSeaOther = 0;
        // 构造响应的实测范围（米）
        double beltMin = 0.0;
        double beltMax = 0.0;

        double half = SIZE * BPP * 0.5;
        for (int j = 0; j < SIZE; j++) {
            double z = -half + (j + 0.5) * BPP;
            for (int i = 0; i < SIZE; i++) {
                double x = -half + (i + 0.5) * BPP;
                double c = terrain.crustField().crust(x, z);
                V2InfiniteTerrain.BaseComponents b = terrain.baseComponents(c, x, z);
                // 生产口径就是 baseComponents.total()（基底 + V2 完整构造响应）。
                double h = b.total();
                beltMin = Math.min(beltMin, b.belt());
                beltMax = Math.max(beltMax, b.belt());
                if (c > LAND_LO) {
                    landSamples++;
                    if (h <= 0.0) {
                        landAsSea++;
                        if (b.belt() < 0.0) landAsSeaRift++;
                        else landAsSeaOther++;
                    }
                } else if (c < SEA_HI) {
                    seaSamples++;
                    if (h > 0.0) {
                        seaAsLand++;
                        if (b.belt() > 0.0) seaAsLandByBelt++;
                    }
                }
            }
        }

        System.out.println("=== 陆海内容一致性审查 ===");
        System.out.printf(Locale.ROOT, "窗口 %.0f×%.0f 格  (%d×%d, %.0f 格/像素)%n",
                SIZE * BPP, SIZE * BPP, SIZE, SIZE, BPP);
        System.out.println();
        System.out.println("【分项实测幅值】整体层各项：");
        System.out.printf(Locale.ROOT, "  基面 ramp : 锚点 %d / %d / %d / %d 米（深海/陆架/海岸/内陆）%n",
                -4500, -160, 40, 560);
        System.out.printf(Locale.ROOT, "  构造响应 uplift: 范围 [%.0f, %.0f] 米"
                + "  (陆上 reach ≈ 0.35×板间距 = %.0f 格)%n",
                beltMin, beltMax, 0.35 * SPACING);
        System.out.println("  （内陆起伏/盆地/H0 三层噪声已按用户口径移除）");
        System.out.println();
        System.out.println();
        System.out.printf(Locale.ROOT, "【陆中带海】明确陆地 (c>%.2f) 样本 %d%n", LAND_LO, landSamples);
        System.out.printf(Locale.ROOT, "  算出海面以下: %d  = %.2f%%%n",
                landAsSea, pct(landAsSea, landSamples));
        if (landAsSea > 0) {
            System.out.printf(Locale.ROOT, "  其中裂谷响应压到海面下（因果，允许）: %d%n",
                    landAsSeaRift);
            System.out.printf(Locale.ROOT, "  非因果落海（必须为 0）: %d%n", landAsSeaOther);
        }
        System.out.println();
        System.out.printf(Locale.ROOT, "【海中带陆】明确海洋 (c<%.2f) 样本 %d%n", SEA_HI, seaSamples);
        System.out.printf(Locale.ROOT, "  算出海面以上: %d  = %.2f%%%n",
                seaAsLand, pct(seaAsLand, seaSamples));
        System.out.printf(Locale.ROOT, "    其中构造带抬出的岛弧（因果，允许）: %d%n",
                seaAsLandByBelt);
        System.out.printf(Locale.ROOT, "    非因果穿零（必须为 0）: %d%n",
                seaAsLand - seaAsLandByBelt);
        System.out.println();
        System.out.println("=== 陆地高度分位（Step 2：按构造活动拆分）===");
        System.out.println("（判据：非构造内陆 p90 ≤ 1800 米 —— 整体层不许把没有构造的地方抬成高原；"
                + "构造带内幅值由响应表定，只报数值）");
        double[] interior = new double[landSamples];
        double[] active = new double[landSamples];
        int ki = 0;
        int ka = 0;
        double half2 = SIZE * BPP * 0.5;
        for (int j = 0; j < SIZE; j++) {
            double z = -half2 + (j + 0.5) * BPP;
            for (int i = 0; i < SIZE; i++) {
                double x = -half2 + (i + 0.5) * BPP;
                double c = terrain.crustField().crust(x, z);
                if (c > LAND_LO) {
                    V2InfiniteTerrain.BaseComponents b = terrain.baseComponents(c, x, z);
                    if (b.total() <= 0.0) continue;
                    if (Math.abs(b.belt()) > 50.0) active[ka++] = b.total();
                    else interior[ki++] = b.total();
                }
            }
        }
        java.util.Arrays.sort(interior, 0, ki);
        java.util.Arrays.sort(active, 0, ka);
        System.out.printf(Locale.ROOT, "  非构造内陆（|uplift|≤50 米）样本 %d%n", ki);
        for (double p : new double[]{0.50, 0.90}) {
            System.out.printf(Locale.ROOT, "  p%-6.1f %6.0f 米%n", p * 100,
                    ki > 0 ? interior[(int) Math.round(p * (ki - 1))] : 0.0);
        }
        System.out.printf(Locale.ROOT,
                "  构造带内样本 %d  p50 %.0f  p90 %.0f  max %.0f 米%n",
                ka,
                ka > 0 ? active[(int) Math.round(0.50 * (ka - 1))] : 0.0,
                ka > 0 ? active[(int) Math.round(0.90 * (ka - 1))] : 0.0,
                ka > 0 ? active[ka - 1] : 0.0);
        boolean interiorOk = ki == 0
                || interior[(int) Math.round(0.90 * (ki - 1))] <= 1800.0;
        System.out.println();

        System.out.println("=== 判据 ===");
        boolean ok = landAsSeaOther == 0 && (seaAsLand - seaAsLandByBelt) == 0 && interiorOk;
        System.out.println(ok ? "PASS：无构造外穿零；陆地高度分布健康"
                : "FAIL：见上表归因（非因果落海 / 非因果出海 / 非构造内陆过高）");
        if (!ok) System.exit(1);
    }

    private static double pct(int part, int whole) {
        return whole <= 0 ? 0.0 : 100.0 * part / whole;
    }

    private static V2InfiniteTerrain buildTerrain() {
        // 骨架参数取单一事实来源 TectonicField.Parameters.V2_REFERENCE（与生产 v2 模式同源）
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                TectonicField.Parameters.V2_REFERENCE);
        return new V2InfiniteTerrain(SEED, tectonic, HS,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS, 1.0);
    }
}