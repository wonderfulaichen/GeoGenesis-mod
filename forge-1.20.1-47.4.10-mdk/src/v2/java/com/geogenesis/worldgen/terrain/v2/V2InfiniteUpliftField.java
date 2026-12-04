package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

/** 板块构造的整体高度包络。局部山峰、沟谷等形态由地形类型层生成。 */
public final class V2InfiniteUpliftField {
    private static final double RESPONSE_REACH_DEGREES = 14.0;
    private static final double DEGREES_PER_PLATE = 40.0;
    private static final double LAND_RESPONSE_START = 0.45;
    private static final double LAND_RESPONSE_FULL = 0.62;
    /**
     * 正抬升软收敛区间（米）。
     *
     * <p>★ 2026-12-04 修「山带内形态被压平」：此前上限 3200 米，山带基底到 3700 米
     * （eBase≈0.75），Morph 的高度余量只剩 0.20 ⇒ 局部起伏被压到 0.02~0.06e，
     * 山带看起来是一块平坦台地。按用户口径「整体管分布布局、局部靠地形类型」，
     * 整体只给区域抬升，山峰的相对起伏交给 Morph ⇒ 上限降到 1800 米，
     * 山带基底约 2360 米（eBase≈0.48），Morph 余量回到 0.47。
     * 最终峰高仍由 Morph 山地配方补足（实测峰顶约 3200 米）。</p>
     */
    private static final double RISE_SOFT_START_M = 1_200.0;
    private static final double RISE_SOFT_LIMIT_M = 1_800.0;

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

    /** 分项保留给诊断使用，近岸穿零可检查具体响应。 */
    public record Response(double collision, double coastalOrogen, double trench,
                           double arc, double rift, double ridge) {
        public double total() {
            return collision + coastalOrogen + trench + arc + rift + ridge;
        }

        /**
         * 类型布局：把响应折成 0..1 的「哪里是什么构造带」，不含高度。
         *
         * <p>只在陆侧起作用（海侧的山地配方由 Morph 的海陆门控另管）。
         * 折算用固定参考幅值而非阈值，保证连续：
         * {@code orogen} 取陆侧造山与碰撞之和、{@code collision} 只取碰撞份额、
         * {@code rift} 取裂谷下沉的绝对值。</p>
         */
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
        double rise = collision + Math.max(0.0, orogen) + arc + Math.max(0.0, rift) + Math.max(0.0, ridge);
        double scale = riseScale(rise);
        return new Response(collision * scale, scalePositive(orogen, scale), trench,
                arc * scale, scalePositive(rift, scale), scalePositive(ridge, scale));
    }

    /** 只收敛正抬升，软上限保留梯度与局部地形的高度余量。 */
    private static double riseScale(double rise) {
        if (rise <= RISE_SOFT_START_M) return 1.0;
        double range = RISE_SOFT_LIMIT_M - RISE_SOFT_START_M;
        double excess = rise - RISE_SOFT_START_M;
        return (RISE_SOFT_START_M + range * Math.tanh(excess / range)) / rise;
    }

    private static double scalePositive(double height, double scale) {
        return height > 0.0 ? height * scale : height;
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
