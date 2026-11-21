package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.noise.NoiseUtil;

/**
 * 海洋深度样条（offset.json 式 cubic Hermite）。
 *
 * 大陆性 c ∈ [-1,1] 仅作 x 坐标，深度/高度 e 完全由控制点 value 决定。
 * 样条覆盖 e ∈ [-1, +1]（深海→高空），海洋侧为负（c<0）、陆地侧为正（c>0），c=0 为海岸锚点。对齐 MC 原版 Continentalness。
 *
 * 提供 {@code eFromHeightF} 的单调二分逆解（MC 用）。
 */
public final class HeightCurve {

    private final double[] locations;
    private final double[] values;
    private final double[] derivatives;

    // 世界高度上下限 + 海平面（非对称映射：e=0 → seaLevel）
    private final double minY;
    private final double maxY;
    private final double seaLevelY;
    private final double verticalScale;
    /** 实际峰顶占 maxY 的比例（余量避免触顶世界构建上限） */
    private final double peakFraction;

    public HeightCurve(TerrainParams p, double minWorldY, double maxWorldY) {
        this.minY = minWorldY;
        this.maxY = maxWorldY;
        this.seaLevelY = p.seaLevel();
        this.verticalScale = p.verticalScale();
        this.peakFraction = p.peakHeightFraction();
        this.locations = p.oceanLocations();
        this.values = p.oceanValues();
        this.derivatives = p.oceanDerivatives();
    }

    /**
     * 由大陆性 c ∈ [-1,1] 映射到归一化高度 e ∈ [-1,1]。
     * 海洋侧（c < coastLoc≈-0.04）e ≈ 负值（深度由值决定）；
     * 陆地侧 c>0 最终 e 由 eLand 决定。
     */
    public double eFromC(double c) {
        return SplineUtil.splint(locations, values, derivatives, c);
    }

    /**
     * 反解 {@link #heightFromE(double)} 的世界高度映射。
     * 超出可映射范围的高度钳到对应端点；陆侧触顶平台返回开始触顶的最小 e。
     */
    public double eFromHeightF(double worldY) {
        if (worldY <= seaLevelY) {
            double range = seaLevelY - minY;
            if (range <= 0.0 || worldY <= minY) return -1.0;
            return -1.0 + (worldY - minY) / range;
        }

        double range = (maxY - seaLevelY) * peakFraction;
        if (range <= 0.0) return 1.0;
        double scaledE = Math.max(0.0, Math.min(1.0, (worldY - seaLevelY) / range));
        return scaledE / Math.max(1.0e-9, verticalScale);
    }

    /**
     * 由 e 映射到世界高度 Y（非对称映射，带垂直缩放）。
     * e ∈ [-1,0] → [minY, seaLevel]; e ∈ [0,+1] → [seaLevel, maxY]。
     * 海洋侧（e≤0）不受 VS 影响，陆地侧 e 乘以 VS 后钳位到 [0,1] — 类似 3D 建模 Y 轴等比缩放。
     */
    public double heightFromE(double e) {
        if (e <= 0.0) {
            double t = NoiseUtil.clamp(-e, 0.0, 1.0); // 0→海平面, 1→世界底
            return seaLevelY - t * (seaLevelY - minY);
        } else {
            double t = NoiseUtil.clamp(e * verticalScale, 0.0, 1.0);
            // peakFraction：实际峰顶 = 海平面 + 比例×(maxY−海平面)，留余量避免触顶世界构建上限（不靠有 bug 的钳制）
            return seaLevelY + t * (maxY - seaLevelY) * peakFraction;
        }
    }

    /** 海平面 e 值（coastLoc 处的 spline 值 ≈ 0） */
    public double seaE() {
        return eFromC(locations.length >= 4 ? locations[3] : 0.48);
    }

    /** 海平面世界 Y */
    public double seaLevelY() {
        return seaLevelY;
    }
}
