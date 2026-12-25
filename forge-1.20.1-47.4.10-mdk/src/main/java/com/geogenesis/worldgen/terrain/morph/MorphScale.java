package com.geogenesis.worldgen.terrain.morph;

/**
 * 陆地高度 → e 的取值口径（唯一来源，勿在别处复制字面量）。
 *
 * <h3>为什么基准是 0.02</h3>
 * <p>morph 各族的原始输出是"相对共享地面基准"的增量，最小值只有 {@code -0.02}（steppe 族，
 * 与参考 {@code makeSteppe} 的 {@code height*0.08-0.02} 一致）。{@code GROUND_E=0.02}
 * <b>刚好</b>把该负值抬到 0，因此 {@code max(0)} 在正常地形上不触发，不会切出平顶。</p>
 *
 * <h3>为什么跨度是 1.50</h3>
 * <p>各族原始输出并不铺满 0..1：实测最大是山地 {@code 0.617}、平原只有 {@code 0.106}。
 * 若按"铺满"取 0.96，整幅地形只用掉垂直范围的 4%–24%，读作一片均匀的中等皱褶。
 * 1.50 是本项目已实机认可的口径（山地占 0.02→0.93 e、平原占 0.02→0.16 e，对比 5.4 倍）。</p>
 */
final class MorphScale {

    /**
     * 从基准面起算的 e 偏移（等价参考 {@code levels.ground} 在本项目的对应量）。
     *
     * <p>⚠ 与参考 {@code Populators.apply} 同构：<b>先加基准再截断</b>
     * （{@code max(GROUND_E + h·E_SPAN, 0)}），而不是先截断增量。
     * 顺序反了会让 steppe 族的负值先被削平，之后加基准已救不回来 ⇒ 图上出现大片平顶。</p>
     */
    static final double GROUND_E = 0.02;

    /** 从基准面到 e 上界的跨度。 */
    static final double E_SPAN = 1.50;

    /** 陆地 softPos 的软膝宽（e），保持纯 morph 包内唯一来源、不反向依赖 terrain 父包。 */
    static final double E_SOFT_KNEE_E = 0.02;

    /**
     * ★ 阶段五（2026-11-16）：构造趋势的会聚峰值（e 单位），与
     * {@code TectonicTrend.CONV_PEAK} 同值——此处独立声明是 {@code morph} 包
     * 不依赖 terrain 包的体现（票槽偏置换算用它做归一化基准）。
     */
    static final double TREND_PEAK = 0.17;

    /**
     * 陆地 e 的<b>理论上界</b>，与 {@code TerrainParams.MAX_LAND_HI_E} 同值（0.95）。
     *
     * <p>独立声明的原因同 {@link #TREND_PEAK}：{@code morph} 包不自依赖 terrain 包。
     * 用途：趋势与类型共用高度预算时，趋势占 e 的比例必须按这个上界归一化，
     * 否则 maxY 变化时峰顶会被 {@code heightFromE} 的钳制截平。</p>
     */
    static final double LAND_E_CAP = 0.95;

    // ---- V2 类型高度上下限映射（V2TypeHeightRange）的显式契约（h 单位）----
    /** 满强度造山把上限抬高多少 h。 */
    static final double TYPE_OROGEN_GAIN_H = 0.42;
    /** 满强度碰撞把上限抬高多少 h。 */
    static final double TYPE_COLLISION_GAIN_H = 0.30;
    /** 满强度裂谷把上限压低多少 h。 */
    static final double TYPE_RIFT_GAIN_H = 0.20;
    /** 映射增益软下限的膝宽（h）。 */
    static final double TYPE_GAIN_KNEE_H = 0.15;
    /** 类型范围最小跨度（h）：防纯低地把跨度压到 0。 */
    static final double TYPE_MIN_SPAN_H = 0.05;
    /** 端点软收的半宽（h）；MIN_SPAN 必须大于 2×它。 */
    static final double TYPE_CAP_ROUND_H = 0.02;
    /** 构造强度零侧的圆化半宽（布局 0..1 无量纲）。 */
    static final double TYPE_STRENGTH_ROUND_RAW = 0.02;

    private MorphScale() { }
}
