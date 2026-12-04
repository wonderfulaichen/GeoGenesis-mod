package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * 板块构造的<b>布局</b>响应：只回答「哪里是造山带 / 碰撞带 / 裂谷」，
 * <b>陆侧不贡献任何高度</b>。
 *
 * <h2>★ 2026-12-04 设计纠正（用户明确指出）</h2>
 * <p>用户口径：<b>整体地形不做实质起伏，只确定地形类型的生成区域在哪里</b>；
 * 实际起伏全部由地形类型层（Morph）生成。此前本类把陆侧造山/碰撞/裂谷
 * 都算成米制高度，Morph 又按同一布局再造一次山 ⇒ <b>两层起伏叠加</b>，
 * 于是山带既被整体层抬成台地、又盖了一层 Morph 形态。</p>
 *
 * <p>现在：</p>
 * <ul>
 *   <li>陆侧（collision / coastalOrogen / rift）：只保留 {@link Response#layout()}，
 *       {@link Response#total()} 不计入高度；</li>
 *   <li>海侧（trench / arc / ridge）：仍计入高度 —— 海侧没有对应的陆地类型配方，
 *       且这些是「洋盆格局」的一部分（海沟/洋脊），幅度只有几百米。</li>
 * </ul>
 */
public final class V2InfiniteUpliftField {
    private static final double RESPONSE_REACH_DEGREES = 14.0;
    private static final double DEGREES_PER_PLATE = 40.0;
    private static final double LAND_RESPONSE_START = 0.45;
    private static final double LAND_RESPONSE_FULL = 0.62;

    private static final double OCEAN_RIDGE_WIDTH_BLOCKS = 700.0;
    private static final double OCEAN_RIDGE_HEIGHT_M = 600.0;
    private static final double OCEAN_RIDGE_AXIAL_DEPTH_M = 250.0;
    private static final double OCEAN_RIDGE_AXIAL_WIDTH_BLOCKS = 90.0;
    private static final double OCEAN_TRENCH_DEPTH_M = 900.0;
    private static final double OCEAN_TRENCH_WIDTH_BLOCKS = 150.0;
    private static final double OCEAN_ARC_OFFSET_BLOCKS = 320.0;
    private static final double OCEAN_ARC_HEIGHT_M = 700.0;
    private static final double OCEAN_ARC_WIDTH_BLOCKS = 180.0;
    private static final double OCEAN_RESPONSE_REACH_BLOCKS = 3_600.0;
    private static final double FOOT_SKIRT_AMPLITUDE = 450.0;
    private static final double FOOT_SKIRT_CENTER = 8.0;
    private static final double FOOT_SKIRT_WIDTH = 5.0;

    /** 类型布局折算参考幅值（米）：只做连续归一，不是地质阈值。 */
    private static final double LAYOUT_OROGEN_M = 4_500.0;
    private static final double LAYOUT_COLLISION_M = 2_300.0;
    private static final double LAYOUT_RIFT_M = 1_000.0;

    private final V2InfiniteCrustField crust;
    private final double responseBlocksPerDegree;
    private final double horizontalScale;

    V2InfiniteUpliftField(TectonicField tectonic, V2InfiniteCrustField crust, double horizontalScale) {
        if (!(horizontalScale > 0.0) || !Double.isFinite(horizontalScale)) {
            throw new IllegalArgumentException("horizontalScale must be finite and positive");
        }
        this.crust = crust;
        this.horizontalScale = horizontalScale;
        this.responseBlocksPerDegree = tectonic.parameters().plateSpacingWu() * horizontalScale / DEGREES_PER_PLATE;
    }

    /**
     * 构造响应。
     *
     * <p>陆侧三项（collision / coastalOrogen / rift）<b>只用于布局</b>，
     * 不进入 {@link #total()}；海侧三项（trench / arc / ridge）计入高度。</p>
     */
    public record Response(double collision, double coastalOrogen, double trench,
                           double arc, double rift, double ridge) {
        /** 计入整体层高度的部分：<b>只有海侧</b>（陆侧起伏由地形类型生成）。 */
        public double total() {
            return trench + arc + ridge;
        }

        /** 陆侧布局，供地形类型层决定「哪里放山地/高原/低地」。 */
        public Layout layout() {
            return new Layout(
                    saturate((coastalOrogen + collision) / LAYOUT_OROGEN_M),
                    saturate(collision / LAYOUT_COLLISION_M),
                    saturate(-rift / LAYOUT_RIFT_M));
        }

        private static double saturate(double v) {
            if (!(v > 0.0)) return 0.0;
            return v >= 1.0 ? 1.0 : v;
        }
    }

    /** 与 {@code BaseTerrainProvider.Layout} 同形的纯数据（V2 不依赖 morph 包）。 */
    public record Layout(double orogen, double collision, double rift) { }

    Response response(double xBlocks, double zBlocks, double ownCrust) {
        TectonicField.Sample s = crust.sampleWarpedTectonics(xBlocks, zBlocks);
        double land = V2InfiniteCrustField.smooth(LAND_RESPONSE_START, LAND_RESPONSE_FULL, ownCrust);
        double ocean = 1.0 - land;
        double convergentBlocks = s.distConv() * horizontalScale;
        double divergentBlocks = s.distDiv() * horizontalScale;
        double convergence = Math.max(0.0, s.strengthConv() - s.strengthCollision());
        double subduction = Math.min(2.4, convergence / 0.50);
        double extension = Math.min(1.6, s.strengthDiv() / 0.9);
        double subductionOcean = ocean * subduction * oceanFade(convergentBlocks);
        double extensionOcean = ocean * extension * oceanFade(divergentBlocks);
        // 走滑高度暂留空，直到骨架提供连续的切向相对速度。
        double collision = land * collisionProfile(s);
        double orogen = land * coastalOrogen(convergentBlocks, subduction);
        double trench = -subductionOcean * OCEAN_TRENCH_DEPTH_M
                * Math.exp(-convergentBlocks / OCEAN_TRENCH_WIDTH_BLOCKS);
        double arc = subductionOcean * OCEAN_ARC_HEIGHT_M
                * bump(convergentBlocks, OCEAN_ARC_OFFSET_BLOCKS, OCEAN_ARC_WIDTH_BLOCKS);
        double rift = land * riftProfile(divergentBlocks, extension);
        double ridge = extensionOcean * ridgeProfile(divergentBlocks);
        return new Response(collision, orogen, trench, arc, rift, ridge);
    }

    private double collisionProfile(TectonicField.Sample s) {
        double d = s.distCollision() * horizontalScale / responseBlocksPerDegree;
        return Math.min(2.2, s.strengthCollision() / 0.55) * landFade(d)
                * (1600.0 * bump(d, 0.6, 3.0) + 700.0 * bump(d, 4.0, 6.0)
                + FOOT_SKIRT_AMPLITUDE * bump(d, FOOT_SKIRT_CENTER, FOOT_SKIRT_WIDTH));
    }

    private double coastalOrogen(double blocks, double subduction) {
        double d = blocks / responseBlocksPerDegree;
        return subduction * landFade(d) * (4500.0 * bump(d, 1.6, 2.4)
                - 600.0 * bump(d, 0.0, 0.6) + 1200.0 * bump(d, 5.5, 5.0));
    }

    private double riftProfile(double blocks, double extension) {
        double d = blocks / responseBlocksPerDegree;
        return extension * landFade(d) * (-1000.0 * bump(d, 0.0, 1.2) + 450.0 * bump(d, 1.8, 1.0));
    }

    private static double ridgeProfile(double blocks) {
        return OCEAN_RIDGE_HEIGHT_M * Math.exp(-blocks / OCEAN_RIDGE_WIDTH_BLOCKS)
                - OCEAN_RIDGE_AXIAL_DEPTH_M * bump(blocks, 0.0, OCEAN_RIDGE_AXIAL_WIDTH_BLOCKS);
    }

    private static double landFade(double distance) {
        return 1.0 - V2InfiniteCrustField.smooth(RESPONSE_REACH_DEGREES - FOOT_SKIRT_WIDTH,
                RESPONSE_REACH_DEGREES, distance);
    }

    private static double oceanFade(double distance) {
        return 1.0 - V2InfiniteCrustField.smooth(OCEAN_RESPONSE_REACH_BLOCKS - OCEAN_RIDGE_WIDTH_BLOCKS,
                OCEAN_RESPONSE_REACH_BLOCKS, distance);
    }

    private static double bump(double distance, double centre, double width) {
        double t = (distance - centre) / width;
        return Math.exp(-t * t);
    }
}
