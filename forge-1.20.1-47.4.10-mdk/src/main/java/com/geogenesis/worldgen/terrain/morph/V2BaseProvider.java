package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainScale;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteUpliftField;

/**
 * V2 整体层实现（2026-12-03）：把 V2 的成因链地形接到生产链。
 *
 * <h2>接入的是哪一段</h2>
 * <p>V2 的产线是 {@code crust → baseElevation + uplift → 细节噪声}。
 * 本类只取前两段（整体层），<b>不取细节噪声</b> —— 因为生产的局部细节由
 * {@link MorphLandField}（地形类型）负责，重复提供会叠加两套起伏。</p>
 *
 * <h2>单位</h2>
 * <p><b>自由海岸（默认）</b>：基面直接在 <b>e 空间</b>由 {@link V2InfiniteTerrain#freeBaseE(double)}
 * 给出（C¹ 连续，无米制分段压缩），再加 {@link V2InfiniteTerrain#freeReliefE} 的
 * 6-octave 起伏；海陆与起伏同处一个 e 尺度。海岸线仍由最终高度过零产生。</p>
 * <p><b>旧固定海岸臂（{@code -Dgeogenesis.freeCoast=false}）</b>：V2 输出米，用
 * {@code toE} 换成 e（陆地 4500m→0.92、海洋 7358m→0.32），保留供 A/B/回滚。
 * 两条臂最终都走同一个 {@link com.geogenesis.worldgen.terrain.HeightCurve}。</p>
 *
 * <h2>与旧生产整体层的差异（旧层已随 legacy-320 删除）</h2>
 * <table border="1">
 *   <caption>整体层替换带来什么</caption>
 *   <tr><th></th><th>旧生产整体层（已删除）</th><th>本类 V2BaseProvider</th></tr>
 *   <tr><td>基底</td><td>CrustPropertyField 浮力 + BackgroundReliefField</td>
 *       <td>V2 baseElevation（陆核复合瓣驱动的基底）</td></tr>
 *   <tr><td>构造</td><td>TectonicTrend（预算式权重调制）</td>
 *       <td>只产出 0..1 连续布局，<b>不加高度</b>（2026-12-06 第五次纠正）：
 *           布局供站点软份额（类型放置）与各类型高度上下限（输出映射）读取。
 *           完整 uplift 响应表与“轻量构造带”都已退役。</td></tr>
 *   <tr><td>陆壳占比</td><td>properties.continental01()</td>
 *       <td>V2 crust.crust()（同样连续，但来自复合瓣+漂移）</td></tr>
 * </table>
 */
public final class V2BaseProvider implements BaseTerrainProvider {
    /** 陆地峰值（米）对应 e = 0.92 —— 与 V2MetreToE 口径一致。 */
    private static final double LAND_PEAK_M = 4_500.0;
    private static final double LAND_PEAK_E = TerrainScale.V2_LAND_PEAK_E;
    /**
     * 海洋参考深度（米）对应 e。
     *
     * <p>★ 2026-12-08 修正：原值 0.55 超出 v2-512 海侧可用深度 ——
     * {@code HeightProfile.v2()} 的海床下限 Y=20、海平面 63、海侧斜率 127 格/e
     * ⇒ 可用深度只有 {@code (63−20)/127 ≈ 0.339e}。参考深海（7358m）按 0.55
     * 映射得到 −0.55e，落地时会被曲线压到 −0.339e，导致<b>整片深海触底</b>
     * （实测海洋 e p50=−0.329、p05=−0.340），海沟/深海丘陵没有下挖空间。
     * 压回 0.32 让参考深度占满可用海深，并留 ≈0.02e 给局部特征；
     * 海沟再按实际剩余纵深收束（见 {@code CrustField.oceanLocalDeltaV2}）。</p>
     */
    private static final double SEA_DEPTH_M = 7_358.0;
    private static final double SEA_DEPTH_E = TerrainScale.V2_SEA_DEPTH_E;

    private final V2InfiniteTerrain terrain;
    /** wu → 块 的换算（V2 内部用块坐标；生产传 wu）。 */
    private final double horizontalScale;
    /** 当前剖面参考深海对应 e（默认 profile 精确为 TerrainScale.V2_SEA_DEPTH_E）。 */
    private final double seaDepthE;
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
        this(terrain, horizontalScale, HeightProfile.v2());
    }

    public V2BaseProvider(V2InfiniteTerrain terrain, double horizontalScale, HeightProfile profile) {
        if (terrain == null) throw new IllegalArgumentException("terrain is required");
        if (!(horizontalScale > 0.0) || !Double.isFinite(horizontalScale)) {
            throw new IllegalArgumentException("horizontalScale must be finite and > 0");
        }
        this.terrain = terrain;
        this.horizontalScale = horizontalScale;
        if (profile == null || profile.equals(HeightProfile.v2())) {
            this.seaDepthE = TerrainScale.V2_SEA_DEPTH_E;
        } else {
            double floorAbs = -TerrainScale.v2OceanFloorE(profile);
            double defaultFloorAbs = -TerrainScale.V2_OCEAN_FLOOR_E;
            this.seaDepthE = floorAbs > 1.0e-9 && defaultFloorAbs > 1.0e-9
                    ? floorAbs * (TerrainScale.V2_SEA_DEPTH_E / defaultFloorAbs)
                    : TerrainScale.V2_SEA_DEPTH_E;
        }
    }

    /**
     * 便捷构造：按生产参数建一份 V2 地形。
     *
     * @param seed 世界种子
     * @param hs   wu → 块 的换算
     */
    /**
     * @param tectonic 与 {@code MorphTerrainSampler} <b>共享同一份</b>构造骨架。
     *                 不能自建（2026-12-04 教训：两套骨架会让海底特征与大陆错位）。
     *                 v2 模式下调用方按 {@link com.geogenesis.worldgen.terrain.TectonicField.Parameters#V2_REFERENCE}
     *                 构建（3600 格 / 无域扭曲），保持 V2 设计口径。
     */
    public static V2BaseProvider create(long seed, double hs,
                                        com.geogenesis.worldgen.terrain.TectonicField tectonic) {
        return create(seed, hs, tectonic, HeightProfile.v2());
    }

    public static V2BaseProvider create(long seed, double hs,
                                        com.geogenesis.worldgen.terrain.TectonicField tectonic,
                                        HeightProfile profile) {
        return new V2BaseProvider(new V2InfiniteTerrain(seed, tectonic, hs), hs, profile);
    }

    @Override
    public Sample sample(double wuX, double wuZ, com.geogenesis.worldgen.terrain.UnifiedBaseField.Sample production) {
        // ★ V2 模式：高度与陆壳占比<b>由同一次采样派生</b>（同源 + 只算一次地壳场）。
        //
        //   高度来自 V2（复合瓣大陆 + 漂移 + 构造反馈），权重若按生产壳物性算，
        //   就会出现「V2 说陆、生产说海」的错配 —— 山地被压平或盖到海底上。
        //   三个参考项目（planet-simulation / wegener / worldgen-master）都是同源的。
        //   {@code production} 被<b>有意忽略</b>：V2 世界的大陆位置与生产基本独立
        //   （影子采样实测海陆符号一致率仅 60.4%），生产值对 V2 无参考意义。
        double bx = wuX * horizontalScale, bz = wuZ * horizontalScale;
        V2InfiniteTerrain.LayoutSample s = terrain.sampleLayout(bx, bz);
        V2InfiniteUpliftField.Layout l = s.layout();
        // 自由海岸：基面直接由 e 空间的光滑曲线给出（不再经过米制 toE 的分段压缩）；
        // 旧固定海岸臂保持原 toE 路径，供 A/B/回滚。
        double reliefE = V2InfiniteTerrain.FREE_COAST ? terrain.freeReliefE(bx, bz) : 0.0;
        double rampE = V2InfiniteTerrain.FREE_COAST
                ? terrain.freeBaseE(s.crust()) + reliefE
                : toE(s.rampMetres()) + reliefE;
        double baseE = V2InfiniteTerrain.FREE_COAST
                ? rampE
                : toE(s.metres()) + reliefE;
        return new Sample(baseE, s.crust(),
                new Layout(l.orogen(), l.collision(), l.rift()),
                // ★ 2026-12-05：起伏预算用「不含构造带」的基面 —— 带高低不再挤压 Morph 余量。
                rampE);
    }

    /**
     * 站点级布局（2026-12-05 阶段 4b）：固定邻域口径，供 {@code MorphLandField}
     * 在建 tile 时给每个 Voronoi 站点定类型用。复用同一份构造采样与门控。
     */
    public Layout siteLayout(double wuX, double wuZ, double neighborhoodReachBlocks) {
        V2InfiniteUpliftField.Layout l = terrain.siteLayout(
                wuX * horizontalScale, wuZ * horizontalScale, neighborhoodReachBlocks);
        return new Layout(l.orogen(), l.collision(), l.rift());
    }

    /**
     * 便捷采样：只取类型布局（诊断/门禁用）。复用同一次 V2 采样。
     */
    public Layout layout(double wuX, double wuZ) {
        V2InfiniteTerrain.LayoutSample s = terrain.sampleLayout(
                wuX * horizontalScale, wuZ * horizontalScale);
        V2InfiniteUpliftField.Layout l = s.layout();
        return new Layout(l.orogen(), l.collision(), l.rift());
    }

    /**
     * ★ 2026-12-08：<b>与 V2 地壳同源扭曲</b>的构造采样，供海洋局部层
     * （{@code CrustField.oceanLocalDeltaV2} / {@code OceanFeatures}）使用。
     *
     * <p>V2 的共享骨架 {@code V2_REFERENCE} 关闭了生产那层 500wu 域扭曲，
     * 扭曲只存在于 V2 地壳场内部。海洋特征若直接用未扭曲的
     * {@code TectonicField.sample}，板界是纯 Voronoi 直线，会在图上印出
     * 笔直长带 + Y 形交汇。本方法把同一份扭曲后的样本交给海洋侧，
     * 保证“大陆说这里是哪条边界”与“海洋特征沿哪条边界长”一致。</p>
     */
    public TectonicField.Sample oceanTectonics(double wuX, double wuZ) {
        return terrain.warpedTectonicSample(wuX, wuZ);
    }

    /** 米 → e：分段比例映射，过原点（海岸线不失真）。 */
    double toE(double metres) {
        if (!Double.isFinite(metres)) {
            throw new IllegalArgumentException("metres must be finite");
        }
        if (metres >= 0.0) {
            return Math.min(1.0, metres / LAND_PEAK_M * LAND_PEAK_E);
        }
        return Math.max(-1.0, metres / SEA_DEPTH_M * seaDepthE);
    }

    /** 当前使用的 V2 地形（诊断用）。 */
    public V2InfiniteTerrain terrain() {
        return terrain;
    }
}
