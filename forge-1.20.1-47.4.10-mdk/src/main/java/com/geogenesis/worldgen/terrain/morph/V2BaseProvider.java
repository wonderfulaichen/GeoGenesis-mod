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
     * ★ 2026-12-03 审查：<b>已移除陆地高度分位重映射</b>（{@code V2LandHeightRemap} 不再使用）。
     *
     * <h2>为什么移除</h2>
     * <ol>
     *   <li><b>它当初的理由已经消失</b>：加重映射是为了压「原始抬升最高 9962 米」，
     *       而那次审查已把 V2 自造的窄峰 uplift 换成生产 {@code TectonicTrend}
     *       （幅值 ±800 米）。原始陆高现在 p50≈623、p90≈1126、max≈1880 米，
     *       本来就在合理范围，不需要压。</li>
     *   <li><b>小窗口分位套全局会漂</b>：{@code V2LayerConsistencyProbe} 实测，
     *       分位表在原点附近 16000×8000 标定，但视图在 (-20125,-31625)，
     *       映射后 p50 623→911、p90 1126→2348 —— 比目标表（p90→1800）高 30~50%，
     *       表现为大片"白色高原斑"。内陆起伏波长 ≈11960 格、H0 ≈6000 格，
     *       任何固定窗口的分位都不可能代表全局。</li>
     *   <li><b>职责越界</b>：按用户口径，整体层只给分布格局。把一个"按分位重新分配
     *       陆地高度"的全局统计变换放在整体层，本身就把分布和形态混在一起了。</li>
     * </ol>
     *
     * <p>海拔分布若确实需要整形，应由<b>地形类型层</b>（Morph）在局部尺度负责。</p>
     */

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
        // 直接比例映射，不再做分位重映射（见上方的移除说明）。
        double metres = terrain.baseHeightMetres(wuX * horizontalScale, wuZ * horizontalScale);
        return toE(metres);
    }

    @Override
    public double continental01(double wuX, double wuZ, double productionValue) {
        // ★ V2 模式：海陆混合权重改用 V2 自己的连续地壳值，与 baseE 同源。
        //
        //   高度来自 V2（复合瓣大陆 + 漂移 + 构造反馈），权重若仍按生产壳物性算，
        //   就会出现「V2 说陆、生产说海」的错配 —— 山地被压平或盖到海底上。
        //   三个参考项目（planet-simulation / wegener / worldgen-master）都是同源的。
        //
        //   productionValue 在这里被<b>有意忽略</b>：V2 世界的大陆位置与生产基本独立
        //   （影子采样实测海陆符号一致率仅 60.4%），生产值对 V2 无参考意义。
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
