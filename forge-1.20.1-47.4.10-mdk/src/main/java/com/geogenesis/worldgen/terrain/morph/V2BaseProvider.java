package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

/**
 * V2 整体层实现（2026-12-03）：把 V2 的成因链地形接到生产链。
 *
 * <h2>接入的是哪一段</h2>
 * <p>V2 的产线是 {@code crust → baseElevation + uplift → 细节噪声}。
 * 本类只取前两段（整体层），<b>不取细节噪声</b> —— 因为生产的局部细节由
 * {@link MorphLandField}（地形类型）负责，重复提供会叠加两套起伏。</p>
 *
 * <h2>单位</h2>
 * <p>V2 输出米，生产要 e ∈ [−1,+1]。换算用项目已有的裁定口径
 * （{@code V2MetreToE} 的常量，该类已归档故内联）：
 * <ul>
 *   <li>陆地 4500 m → e = 0.92（留软钳制余量）</li>
 *   <li>海洋 7358 m → e = −0.55</li>
 *   <li>两者都是过原点比例映射 ⇒ {@code toE(0)=0}，海岸线仍由最终高度过零产生</li>
 * </ul>
 * </p>
 *
 * <h2>与生产实现的差异</h2>
 * <table border="1">
 *   <caption>整体层替换带来什么</caption>
 *   <tr><th></th><th>生产 ProductionBaseProvider</th><th>本类 V2BaseProvider</th></tr>
 *   <tr><td>基底</td><td>CrustPropertyField 浮力 + BackgroundReliefField</td>
 *       <td>V2 baseElevation（陆核复合瓣驱动的基底）</td></tr>
 *   <tr><td>构造抬升</td><td>TectonicTrend（预算式权重调制）</td>
 *       <td>V2 uplift（连续场驱动的三段响应）</td></tr>
 *   <tr><td>陆壳占比</td><td>properties.continental01()</td>
 *       <td>V2 crust.crust()（同样连续，但来自复合瓣+漂移）</td></tr>
 * </table>
 */
public final class V2BaseProvider implements BaseTerrainProvider {
    /** 陆地峰值（米）对应 e = 0.92 —— 与 V2MetreToE 口径一致。 */
    private static final double LAND_PEAK_M = 4_500.0;
    private static final double LAND_PEAK_E = 0.92;
    /** 海洋参考深度（米）对应 e = −0.55。 */
    private static final double SEA_DEPTH_M = 7_358.0;
    private static final double SEA_DEPTH_E = 0.55;

    private final V2InfiniteTerrain terrain;
    /** wu → 块 的换算（V2 内部用块坐标；生产传 wu）。 */
    private final double horizontalScale;

    /**
     * @param terrain         V2 点函数地形
     * @param horizontalScale wu → 块 的换算倍数（生产 {@code TerrainParams.horizontalScale()}）
     */
    public V2BaseProvider(V2InfiniteTerrain terrain, double horizontalScale) {
        if (terrain == null) throw new IllegalArgumentException("terrain is required");
        if (!(horizontalScale > 0.0) || !Double.isFinite(horizontalScale)) {
            throw new IllegalArgumentException("horizontalScale must be finite and > 0");
        }
        this.terrain = terrain;
        this.horizontalScale = horizontalScale;
    }

    /**
     * 便捷构造：按生产参数建一份 V2 地形。
     *
     * @param seed 世界种子
     * @param hs   wu → 块 的换算
     */
    public static V2BaseProvider create(long seed, double hs) {
        // V2 的默认构造（自带生产 TectonicField）
        return new V2BaseProvider(new V2InfiniteTerrain(seed), hs);
    }

    @Override
    public double baseE(double wuX, double wuZ) {
        double metres = terrain.baseHeightMetres(wuX * horizontalScale, wuZ * horizontalScale);
        return toE(metres);
    }

    @Override
    public double continental01(double wuX, double wuZ) {
        return terrain.crustField().crust(wuX * horizontalScale, wuZ * horizontalScale);
    }

    /** 米 → e：分段比例映射，过原点（海岸线不失真）。 */
    static double toE(double metres) {
        if (!Double.isFinite(metres)) {
            throw new IllegalArgumentException("metres must be finite");
        }
        if (metres >= 0.0) {
            return Math.min(1.0, metres / LAND_PEAK_M * LAND_PEAK_E);
        }
        return Math.max(-1.0, metres / SEA_DEPTH_M * SEA_DEPTH_E);
    }

    /** 当前使用的 V2 地形（诊断用）。 */
    public V2InfiniteTerrain terrain() {
        return terrain;
    }
}
