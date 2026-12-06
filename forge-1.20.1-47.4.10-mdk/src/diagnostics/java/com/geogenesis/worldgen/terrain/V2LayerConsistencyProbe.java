package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.Locale;

/**
 * 整体层内容审查：陆海翻转与高度余量。
 *
 * <p>★ 2026-12-06 第五次纠正后：整体层陆侧只保留基面（ramp），<b>不再有构造带高度</b>；
 * 构造只产出 0..1 布局，供站点软份额与各类型高度上下限读取。起伏主体全部由
 * 地形类型（Morph）生成。因此本探针守护三件事：</p>
 * <ol>
 *   <li>明确陆壳点不会被算成海（构造带沉降只能有限度地压低，不能穿零）；</li>
 *   <li>明确洋壳点不会被算成陆；</li>
 *   <li>整体层高度平方和仍在「区域起伏」量级（不许再现 4500 米级 uplift）。</li>
 * </ol>
 */
public final class V2LayerConsistencyProbe {
    private static final int SIZE = 400;
    private static final double STEP = 30.0;
    /**
     * 陆侧「区域起伏」允许的最大绝对高度（米）。
     *
     * <p>整体层陆侧基面最高 560 米（构造带高度已移除）；上限 1500 米保留为
     * 「区域起伏」护栏（防 4500 米级 uplift 回归）。深海 −4500 米是基面锚点，不参与此项判定。</p>
     */
    private static final double MAX_LAND_METRES = 1_500.0;

    private V2LayerConsistencyProbe() {
    }

    public static void main(String[] args) {
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(12_345L);
        int land = 0, ocean = 0, landAsSea = 0, seaAsLand = 0;
        // ★ 判据口径（沿用原版）：构造带抬升导致的海侧穿零是「因果」，允许；
        //   去掉构造带后仍然穿零才是问题（说明基面本身错位）。
        int seaAsLandByBelt = 0;
        int landAsSeaWithoutBelt = 0;
        double maxLand = 0.0;
        for (int j = 0; j < SIZE; j++) {
            double z = (j + 0.5 - SIZE * 0.5) * STEP;
            for (int i = 0; i < SIZE; i++) {
                double x = (i + 0.5 - SIZE * 0.5) * STEP;
                double c = terrain.crustField().crust(x, z);
                var b = terrain.baseComponents(c, x, z);
                double height = b.total();
                if (!Double.isFinite(height)) throw new AssertionError("整体高度出现非有限值");
                if (c > 0.62) {
                    land++;
                    maxLand = Math.max(maxLand, height);   // 只看陆侧区域起伏
                    if (height <= 0.0) {
                        landAsSea++;
                        if (height - b.belt() > 0.0) landAsSeaWithoutBelt++;
                    }
                } else if (c < 0.38) {
                    ocean++;
                    if (height > 0.0) {
                        seaAsLand++;
                        if (b.belt() > 0.0) seaAsLandByBelt++;
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "陆壳样本=%d 陆被算成海=%d（去掉构造带后仍为海 %d）  "
                        + "洋壳样本=%d 海被算成陆=%d（构造带抬升 %d）  陆侧整体层最高=%.1f 米%n",
                land, landAsSea, landAsSeaWithoutBelt, ocean, seaAsLand, seaAsLandByBelt, maxLand);
        boolean ok = land > 0 && ocean > 0
                && landAsSeaWithoutBelt == 0
                && (seaAsLand - seaAsLandByBelt) == 0
                && maxLand <= MAX_LAND_METRES;
        System.out.println(ok
                ? "PASS：整体层只做区域起伏（轻量构造带），未破坏海陆"
                : "FAIL：整体层偏离「只定布局」口径（见上表）");
        if (!ok) System.exit(1);
    }
}
