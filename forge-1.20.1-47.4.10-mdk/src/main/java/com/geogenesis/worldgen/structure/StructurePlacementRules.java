package com.geogenesis.worldgen.structure;

import java.util.Locale;

/**
 * 结构放置规则表（纯 Java 核心，R008）。
 *
 * <p><b>设计原则（2026-12-22 用户纠偏）</b>：不按结构名称写死地形黑名单，而是消费原版
 * 结构自身的元数据（{@code type} / {@code terrain_adaptation} / {@code step} / 沉船
 * {@code is_beached}），再结合候选点的坡度/水域几何条件判定。</p>
 *
 * <ul>
 *   <li>海洋类（ocean_ruin / ocean_monument / 非搁浅 shipwreck）：必须在水下，按海底坡度判定；
 *       <b>不设水深上限、不禁洋中脊/海山名字</b>。</li>
 *   <li>搁浅沉船 / 埋藏宝藏：必须在陆上（原版投影 WORLD_SURFACE_WG），按坡度判定。</li>
 *   <li>地下/埋藏类（{@code step=underground_*} 或 {@code terrain_adaptation=bury}）：
 *       地形适配由原版 bury/encapsulate 处理，不再用“地表坡度”硬卡。</li>
 *   <li>地表自适应类（{@code terrain_adaptation=beard_thin/beard_box}，如村庄/前哨）：
 *       按坡度分档放行并给出规模百分比（平地完整、缓坡缩小、陡坡不生成）。</li>
 *   <li>非 jigsaw 地表单件结构（{@code step=surface_structures}，如沙漠神殿/丛林神庙/
 *       雪屋/沼泽小屋/林地府邸）：没有 beard，按更保守的坡度上限放行，不缩放。</li>
 *   <li>其它结构本轮不接管（如 ruined_portal 多 setup 复合类型），放行，避免按名字臆测。</li>
 * </ul>
 */
public final class StructurePlacementRules {

    private StructurePlacementRules() {
    }

    /** 原版 {@code terrain_adaptation} 的纯 Java 镜像（核心不 import MC）。 */
    public enum TerrainAdaptation {
        NONE, BEARD_THIN, BEARD_BOX, BURY, ENCAPSULATE
    }

    /** 结构放置语义域（由原版元数据推导，不依赖结构实例名）。 */
    public enum Domain {
        /** 地表自适应（beard_thin / beard_box）：坡度分档 + 规模缩放。 */
        LAND_ADAPTIVE,
        /** 海洋水下（ocean_ruin / ocean_monument / 非搁浅 shipwreck）。 */
        OCEAN_FLOOR,
        /** 海滩/搁浅（beached shipwreck / buried_treasure）。 */
        BEACH,
        /** 非 jigsaw 地表单件结构（沙漠神殿/丛林神庙/雪屋/沼泽小屋/林地府邸）：无 beard，坡度门控、不缩放。 */
        LAND_SURFACE,
        /** 地下/埋藏（bury / encapsulate / underground step）：地表坡度不参与。 */
        BURIED,
        /** 不接管：一律放行。 */
        UNMANAGED
    }

    /**
     * 从原版结构对象（或审计探针 JSON）提取的放置元数据。
     *
     * @param structureType 结构类型 id（如 {@code minecraft:jigsaw} / {@code minecraft:ocean_ruin}）
     * @param step          生成步骤（{@code surface_structures} / {@code underground_structures} 等）
     * @param adaptation    地形适配方式
     * @param beached       沉船专用：原版 {@code is_beached}
     */
    public record Traits(String structureType, String step, TerrainAdaptation adaptation,
                         boolean beached) {
    }

    /**
     * 单类结构的约束。
     *
     * <p>坡度档位（LAND_ADAPTIVE）：{@code full} → {@code medium} → {@code small}，
     * 分别对应规模 {@link #SCALE_FULL} / {@link #SCALE_MEDIUM} / {@link #SCALE_SMALL}；
     * 超过 small 上限即拒绝。其它域使用 {@code maxAvgSlope / maxSlope}。</p>
     */
    public record Rule(Domain domain,
                       double fullAvgSlope, double fullMaxSlope,
                       double mediumAvgSlope, double mediumMaxSlope,
                       double smallAvgSlope, double smallMaxSlope,
                       double maxAvgSlope, double maxSlope,
                       double minWaterDepth) {

        public static final int SCALE_FULL = 100;
        public static final int SCALE_MEDIUM = 75;
        public static final int SCALE_SMALL = 55;

        public static final Rule UNMANAGED = new Rule(Domain.UNMANAGED,
                1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 0.0);

        /**
         * 地表自适应（村庄/前哨）：坡度→规模三档；太陡不生成。
         *
         * <p>2026-12-22 按用户反馈放宽到 MC 体素尺度：原版 {@code beard_thin/beard_box}
         * 会为建筑补底座，30° 左右仍可生成（75% 规模），不必按现实工程标准卡死。
         * 坡度仍是 tan 值；约 30° 内完整、约 39° 内 75%、约 45° 内 55%，再陡才拒绝。</p>
         */
        public static final Rule LAND_ADAPTIVE = new Rule(Domain.LAND_ADAPTIVE,
                0.58, 0.80,
                0.80, 1.00,
                1.00, 1.20,
                1.00, 1.20, 0.0);

        /** 海洋水下：只要真在水下（不设水深上限）+ 海底坡度受限（MC 尺度，约 33°）。 */
        public static final Rule OCEAN_FLOOR = new Rule(Domain.OCEAN_FLOOR,
                0, 0, 0, 0, 0, 0,
                0.35, 0.65, 1.5);

        /** 海滩/搁浅：陆上 + 坡度受限（约 37°）。 */
        public static final Rule BEACH = new Rule(Domain.BEACH,
                0, 0, 0, 0, 0, 0,
                0.45, 0.75, 0.0);

        /**
         * 非 jigsaw 地表结构：没有原版 beard 整平，靠自身模板基础/散布逻辑落在
         * heightmap 上；比村庄更保守（avg≤0.40 / max≤0.65，约 22°/33°），只在陆上放行。
         * 不做规模缩放（非 jigsaw 无 size 参数）。
         */
        public static final Rule LAND_SURFACE = new Rule(Domain.LAND_SURFACE,
                0, 0, 0, 0, 0, 0,
                0.40, 0.65, 0.0);

        /** 地下/埋藏：地表坡度不参与，直接放行。 */
        public static final Rule BURIED = new Rule(Domain.BURIED,
                1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 0.0);

        /** 按统一倍率缩放所有有限坡度阈值；土埋/放行域的 1e9 哨兵保持不动。 */
        public Rule scaledSlopes(double multiplier) {
            if (!(multiplier > 0.0) || multiplier == 1.0) return this;
            return new Rule(domain,
                    scaleSlope(fullAvgSlope, multiplier), scaleSlope(fullMaxSlope, multiplier),
                    scaleSlope(mediumAvgSlope, multiplier), scaleSlope(mediumMaxSlope, multiplier),
                    scaleSlope(smallAvgSlope, multiplier), scaleSlope(smallMaxSlope, multiplier),
                    scaleSlope(maxAvgSlope, multiplier), scaleSlope(maxSlope, multiplier),
                    minWaterDepth);
        }

        private static double scaleSlope(double value, double multiplier) {
            return value >= 1e6 ? value : value * multiplier;
        }

        public Rule withMinWaterDepth(double depth) {
            return new Rule(domain, fullAvgSlope, fullMaxSlope, mediumAvgSlope, mediumMaxSlope,
                    smallAvgSlope, smallMaxSlope, maxAvgSlope, maxSlope, depth);
        }
    }

    /**
     * 由原版元数据推导规则，不读取结构实例名/前缀。
     */
    public static Rule forTraits(Traits traits) {
        if (traits == null) return Rule.UNMANAGED;
        String type = norm(traits.structureType());
        double slopeMul = StructureGateTuning.slopeTolerance();
        if (type.equals("minecraft:ocean_ruin") || type.equals("minecraft:ocean_monument")) {
            return oceanRule(Rule.OCEAN_FLOOR.scaledSlopes(slopeMul));
        }
        if (type.equals("minecraft:shipwreck")) {
            return traits.beached()
                    ? Rule.BEACH.scaledSlopes(slopeMul)
                    : oceanRule(Rule.OCEAN_FLOOR.scaledSlopes(slopeMul));
        }
        if (type.equals("minecraft:buried_treasure")) {
            return Rule.BEACH.scaledSlopes(slopeMul);
        }
        // 废弃传送门同一 type 内含 underground / in_mountain / ocean_floor / land 多种 setup，
        // 单次 traits 无法判定实际生效者，保持原版放行。
        if (type.equals("minecraft:ruined_portal")) {
            return Rule.UNMANAGED;
        }
        String step = norm(traits.step());
        boolean underground = step.equals("underground_structures")
                || step.equals("underground_decoration")
                || step.equals("strongholds");
        TerrainAdaptation adapt = traits.adaptation() == null
                ? TerrainAdaptation.NONE : traits.adaptation();
        if (underground || adapt == TerrainAdaptation.BURY
                || adapt == TerrainAdaptation.ENCAPSULATE) {
            return Rule.BURIED;
        }
        if (type.equals("minecraft:jigsaw")) {
            if (adapt == TerrainAdaptation.BEARD_THIN || adapt == TerrainAdaptation.BEARD_BOX) {
                return Rule.LAND_ADAPTIVE.scaledSlopes(slopeMul);
            }
            // 无 terrain_adaptation 的 jigsaw：不臆测，放行。
            return Rule.UNMANAGED;
        }
        // 非 jigsaw、surface step、无地形适配：沙漠神殿/丛林神庙/雪屋/沼泽小屋/林地府邸等。
        if (step.equals("surface_structures")) {
            return Rule.LAND_SURFACE.scaledSlopes(slopeMul);
        }
        return Rule.UNMANAGED;
    }

    private static Rule oceanRule(Rule rule) {
        return rule.withMinWaterDepth(StructureGateTuning.oceanMinWaterDepth());
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
