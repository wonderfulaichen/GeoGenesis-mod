package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.UnifiedBaseField;

/**
 * 生产的整体层实现（2026-12-03）：直接取 {@link UnifiedBaseField} 的样本。
 *
 * <p>这是<b>默认</b>实现，行为与接入前逐位一致。</p>
 *
 * <p><b>★ 2026-12-03 性能修正</b>：此前本类的 {@code baseE} 会把整个
 * {@code UnifiedBaseField.sample(wuX, wuZ)} 再算一遍，而调用方
 * （{@link MorphTerrainSampler}）手里<b>已经</b>有同一份样本（它需要其中的
 * {@code properties}）—— 等于白跑一遍完整的壳物性 + 背景起伏链。
 * 现在改为直接取传入的 {@code production} 样本，零额外开销。</p>
 */
public final class ProductionBaseProvider implements BaseTerrainProvider {

    /** @param unifiedBase 生产整体层（保留引用供诊断用；采样不再经过它） */
    public ProductionBaseProvider(UnifiedBaseField unifiedBase) {
        if (unifiedBase == null) throw new IllegalArgumentException("unifiedBase is required");
    }

    @Override
    public Sample sample(double wuX, double wuZ, UnifiedBaseField.Sample production) {
        if (production == null) {
            throw new IllegalArgumentException("production sample is required");
        }
        return new Sample(production.eBase(), production.properties().continental01());
    }
}