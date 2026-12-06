package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * V2 站点级<b>软份额</b>（2026-12-06 第五次纠正，现行；替代旧「整格硬换条目」）。
 *
 * <h2>用户口径</h2>
 * <p>「构造带这些是用来确定类型放置的位置的，地形类型会根据构造带在放置不同位置
 * 有不同的地形类型高度上下限。」「应该像我们的类型平滑过渡机制一样，软钳制而不是
 * 生硬地去控制。」「类型在稳定站点上选择，不恢复逐点重分配。」</p>
 *
 * <h2>为什么不是旧做法</h2>
 * <ul>
 *   <li><b>整格硬换条目</b>（旧 {@code entryOf}）：每个站点随机抽一个条目，抽中谁整格
 *       就是谁 ⇒ 带缘连成整片同类型「省份」，省界读作分离感（2026-12-06 A/B 实测）。</li>
 *   <li><b>逐点偏置</b>（旧 {@code v2TypeBias}）：沿 760 格包络逐点改权重 ⇒ 沿包络
 *       等值线留下结构性边界，且多条 raw 混糊（2026-12-04 用户否决两次）。</li>
 * </ul>
 *
 * <h2>现在的做法：站点级连续份额 + 原生边界带</h2>
 * <ol>
 *   <li>每个站点（tile 构建时<b>一次</b>）从票槽得到基条目，构成 18 维 one-hot；</li>
 *   <li>用固定邻域（{@link #SITE_REACH_FRACTION}×区域尺度）的构造布局算一个
 *       <b>连续迁移份额</b>：造山/碰撞为正、裂谷为负；份额本身用
 *       {@link TectonicField#smoothPos} / {@link TectonicField#smoothMin} 软钳制，
 *       没有阈值硬切、没有随机跳变；</li>
 *   <li>对 18 维向量做<b>一次</b> {@link MorphLandField#biasToHighland} /
 *       {@link MorphLandField#biasToLowland} 质量迁移，得到该站点的混合权重；</li>
 *   <li>格内固定；格边界仍走 {@link MorphLandField} 的原生
 *       ±120 {@code MorphBoundaryGeometry.progress} 平滑带——与旧 Voronoi 类型过渡
 *       同一机制，所以不会出现「省界」。</li>
 * </ol>
 *
 * <p>与高度上下限的分工：本类只决定<b>类型份额</b>；每种类型在该处能用多高由
 * {@link V2TypeHeightRange} 在输出侧做保序映射（见 PARAMETERS-V2.md §5.12）。</p>
 */
final class V2SiteTypeSelector implements MorphLandField.SiteWeightsFn {
    /**
     * 站点固定邻域半径 ÷ 区域尺度。
     *
     * <p>2026-12-06 第五次纠正：0.28（≈672 格）只覆盖“格心离带很近”的站点；
     * Morph 格距约 2400 格、构造带半宽 760 格，很多站点中心看不到带 ⇒ 站点份额
     * 几乎不生效（A 段实测 h 仍 0.03~0.04）。放大到 1.0（约一个格距），
     * 保证「带从格角穿过」的站点也能看到布局；份额本身仍是连续软钳制。</p>
     */
    static final double SITE_REACH_FRACTION = 1.0;
    /** 造山/碰撞带站点最多把多少低地质量迁给山地/高原（软钳制上限）。 */
    static final double SHARE_HIGHLAND_MAX = 0.35;
    /** 裂谷最多把多少山地/台地质量迁回丘陵（软钳制上限）。 */
    static final double SHARE_RIFT_MAX = 0.28;
    /** 份额钳制的圆化半宽（份额单位）。 */
    private static final double SHARE_ROUND = 0.04;
    /** 构造强度零侧的圆化半宽（布局 0..1 单位）。 */
    private static final double STRENGTH_ROUND = 0.02;
    /** 造山 vs 碰撞合并时的软最大值半宽（布局单位）。 */
    private static final double MAX_ROUND = 0.02;

    private final V2BaseProvider provider;
    private final double siteReachBlocks;

    V2SiteTypeSelector(V2BaseProvider provider, double siteReachBlocks) {
        if (provider == null) throw new IllegalArgumentException("provider is required");
        if (!(siteReachBlocks > 0.0) || !Double.isFinite(siteReachBlocks)) {
            throw new IllegalArgumentException("site reach must be finite and > 0");
        }
        this.provider = provider;
        this.siteReachBlocks = siteReachBlocks;
    }

    @Override
    public double[] weightsOf(int cellX, int cellZ, double worldX, double worldZ, int slot,
                              int baseEntry) {
        double[] w = new double[MorphCatalog.ENTRY_COUNT];
        w[baseEntry] = 1.0;
        BaseTerrainProvider.Layout belt = provider.siteLayout(worldX, worldZ, siteReachBlocks);
        double high = TectonicField.smoothMax(belt.orogen(), belt.collision(), MAX_ROUND);
        double highShare = SHARE_HIGHLAND_MAX * TectonicField.smoothPos(high, STRENGTH_ROUND);
        double riftShare = SHARE_RIFT_MAX * TectonicField.smoothPos(belt.rift(), STRENGTH_ROUND);
        // 软钳制上限：smoothMin 在 cap 附近 C¹，不会出现份额平台的硬边。
        highShare = TectonicField.smoothMin(highShare, SHARE_HIGHLAND_MAX, SHARE_ROUND);
        riftShare = TectonicField.smoothMin(riftShare, SHARE_RIFT_MAX, SHARE_ROUND);
        double shift = highShare - riftShare;
        if (shift > 0.0) {
            MorphLandField.biasToHighland(w, shift, SHARE_ROUND);
        } else if (shift < 0.0) {
            MorphLandField.biasToLowland(w, -shift, SHARE_ROUND);
        }
        return w;
    }
}