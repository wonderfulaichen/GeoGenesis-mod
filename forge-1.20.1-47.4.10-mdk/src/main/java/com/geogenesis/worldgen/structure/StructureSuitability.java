package com.geogenesis.worldgen.structure;

/**
 * 结构放置适宜性判定（纯 Java 核心，R008）。
 *
 * <p>输入：由原版结构元数据推导的 {@link StructurePlacementRules.Traits} + 候选点地形画像
 * （应用层采样）；输出：是否放行、拒绝原因、以及地表自适应结构的规模百分比
 * （{@code scalePercent}，用于缩小坡地上的村庄/前哨）。</p>
 *
 * <p><b>不使用地形类型名称做黑名单</b>：只消费坡度、水深、是否水域等几何/物理量。
 * 判定确定性，不引入随机数（H1）。</p>
 */
public final class StructureSuitability {

    private StructureSuitability() {
    }

    /**
     * 候选点地形画像。
     *
     * @param height         地表/海底高度（block Y）
     * @param avgSlope       平均坡度（local ±8 与 broad ±16 的均值）
     * @param maxSlope       最大坡度（local/broad 较大值）
     * @param waterDepth     水深（block；非水格为 0）
     * @param water          是否水域（Cell#isWater）
     * @param lake           是否湖泊
     * @param riverDischarge 河网流量（诊断/预留，不参与当前判定）
     */
    public record Profile(double height, double avgSlope, double maxSlope, double waterDepth,
                          boolean water, boolean lake, double riverDischarge) {
    }

    /**
     * 判定结果。
     *
     * @param allowed      是否放行
     * @param reason       拒绝原因（放行为空串）
     * @param scalePercent 结构规模百分比：100=不裁剪，75/55=按半径裁剪 jigsaw 外部 piece
     */
    public record Verdict(boolean allowed, String reason, int scalePercent) {
        public static Verdict allow() {
            return new Verdict(true, "", 100);
        }

        public static Verdict allowScale(int scalePercent) {
            return new Verdict(true, "", Math.max(10, Math.min(100, scalePercent)));
        }

        public static Verdict reject(String reason) {
            return new Verdict(false, reason == null ? "rejected" : reason, 0);
        }
    }

    public static Verdict evaluate(StructurePlacementRules.Traits traits, Profile profile) {
        if (profile == null) return Verdict.allow();
        StructurePlacementRules.Rule rule = StructurePlacementRules.forTraits(traits);
        return switch (rule.domain()) {
            case LAND_ADAPTIVE -> checkLandAdaptive(rule, profile);
            case OCEAN_FLOOR -> checkOceanFloor(rule, profile);
            case BEACH -> checkLandSlope(rule, profile);
            case LAND_SURFACE -> checkLandSlope(rule, profile);
            case BURIED -> Verdict.allow();
            case UNMANAGED -> Verdict.allow();
        };
    }

    private static Verdict checkLandAdaptive(StructurePlacementRules.Rule rule, Profile p) {
        if (p.water() || p.lake()) return Verdict.reject("not_land");
        double avg = p.avgSlope();
        double max = p.maxSlope();
        if (avg <= rule.fullAvgSlope() && max <= rule.fullMaxSlope()) {
            return Verdict.allowScale(StructurePlacementRules.Rule.SCALE_FULL);
        }
        if (avg <= rule.mediumAvgSlope() && max <= rule.mediumMaxSlope()) {
            return Verdict.allowScale(StructurePlacementRules.Rule.SCALE_MEDIUM);
        }
        if (avg <= rule.smallAvgSlope() && max <= rule.smallMaxSlope()) {
            return Verdict.allowScale(StructurePlacementRules.Rule.SCALE_SMALL);
        }
        return Verdict.reject(String.format(java.util.Locale.ROOT,
                "too_steep:avg=%.3f,max=%.3f", avg, max));
    }

    private static Verdict checkOceanFloor(StructurePlacementRules.Rule rule, Profile p) {
        if (!p.water()) return Verdict.reject("not_water");
        if (p.lake()) return Verdict.reject("lake");
        if (p.waterDepth() < rule.minWaterDepth()) {
            return Verdict.reject(String.format(java.util.Locale.ROOT,
                    "too_shallow:%.1f", p.waterDepth()));
        }
        return checkSlope(rule, p);
    }

    /** 海滩/搁浅与非 jigsaw 地表结构共用：必须陆上，且按域阈值限坡。 */
    private static Verdict checkLandSlope(StructurePlacementRules.Rule rule, Profile p) {
        if (p.water() || p.lake()) return Verdict.reject("not_land");
        return checkSlope(rule, p);
    }

    private static Verdict checkSlope(StructurePlacementRules.Rule rule, Profile p) {
        if (p.avgSlope() > rule.maxAvgSlope()) {
            return Verdict.reject(String.format(java.util.Locale.ROOT,
                    "avg_slope:%.3f", p.avgSlope()));
        }
        if (p.maxSlope() > rule.maxSlope()) {
            return Verdict.reject(String.format(java.util.Locale.ROOT,
                    "max_slope:%.3f", p.maxSlope()));
        }
        return Verdict.allow();
    }
}
