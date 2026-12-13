package com.geogenesis.worldgen.erosion;

/**
 * 撒点策略接缝（R005 Phase 1）。
 *
 * <p><b>职责边界</b>：只决定"一颗已通过原门控的候选是否执行、代表多少面积"。
 * 不改密度 hash、不改落点偏移、不改执行顺序、不改单滴物理；密度与出生合法性
 * 仍由 {@link ErosionEngine#spawnAt} 的原有门控负责。</p>
 *
 * <p><b>必须是纯函数</b>：同一 {@code (scale, iteration, gx, gz, context)} 返回同一概率；
 * 不得依赖 tile 原点、缓存命中、线程、调用顺序或任何跨调用可变状态。
 * 随机量只能来自世界坐标 hash，由引擎在调用后自行抽样。</p>
 *
 * <p><b>装配</b>：策略在 tile 构建前选定并注入引擎，热循环内是直接接口调用；
 * 不允许每滴新建对象或每步调度策略。默认 {@link SpawnPolicies#passThrough()}
 * 必须逐位复现未引入策略前的产出。</p>
 */
public interface SpawnPolicy {

    /**
     * 出生点只读上下文。字段全部来自 tile 无关的输入（B 场/门控时的确定值），
     * 不得塞入演化中的高度或 tile 相关的统计。
     *
     * @param slopeE            出生点物理坡度（e/块）
     * @param precip            降水 0–1；未启用为 -1
     * @param regolithThickness 风化层厚度（e）；未启用为 0
     * @param hardness          抗蚀性；未启用为 -1
     * @param curvature         出生格 4 邻拉普拉斯（e，正=凹）
     */
    record Context(float slopeE, float precip, float regolithThickness,
                   float hardness, float curvature) { }

    /** 是否需要 {@link Context}；返回 false 时引擎不做额外采样。 */
    default boolean needsContext() { return false; }

    /**
     * @return 保留概率 q ∈ (0, 1]；1 = 全保留且权重 1。&lt;1 时引擎按世界坐标 hash 抽样，
     *         保留滴的权重为 1/q。
     */
    float keepProbability(int scale, int iteration, int gx, int gz, Context context);
}
