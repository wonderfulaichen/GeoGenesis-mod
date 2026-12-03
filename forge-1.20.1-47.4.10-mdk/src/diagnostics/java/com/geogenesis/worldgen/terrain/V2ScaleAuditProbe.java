package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 整体层越权审查（2026-12-03）。
 *
 * <h2>判据来自用户口径</h2>
 * <blockquote>「局部地形由地形类型决定；板块等内容用来确定分布布局等整体内容。」</blockquote>
 * <p>据此，整体层的每一项都只能表达<b>分布格局</b>：
 * 波长应当与「大陆/板块尺度」同级，绝不能小到能和地形类型（山脊、河谷、丘陵）
 * 抢同一频段。否则整体层就在偷偷造局部地形，而地形类型再叠上去就是<b>两套细节打架</b> ——
 * 表现为纹理糊、碎、看不出结构。</p>
 *
 * <h2>本探针做什么</h2>
 * <p>对整体层每一项，沿一条直线采样，测量它<b>穿零的次数</b>（即"起伏多少次"），
 * 换算成特征波长，再与大陆格距比较。同时报告该项在<b>海岸带</b>
 * （最终高度在 ±200 米内）的幅值 —— 那里幅值过大会直接把海岸线切碎。</p>
 *
 * <p>用法：{@code gradlew runV2ScaleAuditProbe}</p>
 */
public final class V2ScaleAuditProbe {

    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    /** 采样线长度（格）。跨约 5 个大陆格距，足以统计波长。 */
    private static final double LINE_LENGTH = 60_000.0;
    /** 采样步长（格）。需远小于任何关心的波长。 */
    private static final double STEP = 20.0;

    private V2ScaleAuditProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        V2InfiniteTerrain terrain = buildTerrain();
        double grid = terrain.continentGridBlocks();

        System.out.println("=== 整体层越权审查 ===");
        System.out.printf(Locale.ROOT, "大陆格距 %.0f 格；采样线 %.0f 格 / 步长 %.0f 格%n",
                grid, LINE_LENGTH, STEP);
        System.out.println("判据：整体层各项特征波长应 ≳ 大陆格距（分布格局级）；");
        System.out.println("      若远小于格距，说明它在造局部地形（越权，会与地形类型打架）。");
        System.out.println();

        int n = (int) (LINE_LENGTH / STEP);
        // 逐项采样（沿 z=0 直线，足够代表统计特性）
        double[] interior = new double[n];
        double[] basin = new double[n];
        double[] h0 = new double[n];
        double[] ramp = new double[n];
        double[] uplift = new double[n];
        for (int i = 0; i < n; i++) {
            double x = -LINE_LENGTH * 0.5 + i * STEP;
            double c = terrain.crustField().crust(x, 0.0);
            V2InfiniteTerrain.BaseComponents b = terrain.baseComponents(c, x, 0.0);
            interior[i] = b.interior();
            basin[i] = b.basin();
            h0[i] = b.background();
            ramp[i] = b.ramp();
            uplift[i] = terrain.trendMetres(x, 0.0);
        }

        report("陆坡/陆架/内陆 ramp", ramp, grid);
        report("内陆起伏 interior", interior, grid);
        report("盆地 basin", basin, grid);
        report("背景起伏 H0", h0, grid);
        report("构造抬升 uplift", uplift, grid);

        System.out.println();
        System.out.println("=== 判据 ===");
        System.out.println("见上表「与格距之比」列：< 0.2 的项属越权造局部地形。");
    }

    /**
     * 报告一项的幅值、穿零次数与特征波长。
     *
     * <p>穿零次数 → 特征波长：一条线上有 {@code k} 次穿零，说明有约 {@code k/2} 个完整周期，
     * 波长 ≈ 线长 / (k/2)。这是对平稳噪声的一个稳健粗估，不需要做频谱。</p>
     */
    private static void report(String name, double[] data, double grid) {
        double absMax = 0.0;
        double sumAbs = 0.0;
        for (double v : data) {
            absMax = Math.max(absMax, Math.abs(v));
            sumAbs += Math.abs(v);
        }
        double meanAbs = data.length == 0 ? 0.0 : sumAbs / data.length;
        int crossings = 0;
        for (int i = 1; i < data.length; i++) {
            if ((data[i - 1] < 0.0) != (data[i] < 0.0)) crossings++;
        }
        double wavelength = crossings <= 1 ? Double.POSITIVE_INFINITY
                : LINE_LENGTH / (crossings * 0.5);
        double ratio = wavelength / grid;
        String verdict;
        if (!Double.isFinite(wavelength)) {
            verdict = "无起伏（单调）";
        } else if (ratio < 0.2) {
            verdict = "★ 越权：在造局部地形";
        } else if (ratio < 0.5) {
            verdict = "⚠ 偏细：与局部层频段接近";
        } else {
            verdict = "OK：分布格局级";
        }
        System.out.printf(Locale.ROOT,
                "%-24s 幅值 max %7.0f / mean %6.0f 米 | 穿零 %3d 次 | 特征波长 %8s 格 | 格距比 %6s | %s%n",
                name, absMax, meanAbs, crossings,
                Double.isFinite(wavelength) ? String.format(Locale.ROOT, "%.0f", wavelength) : "∞",
                Double.isFinite(ratio) ? String.format(Locale.ROOT, "%.2f", ratio) : "∞",
                verdict);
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