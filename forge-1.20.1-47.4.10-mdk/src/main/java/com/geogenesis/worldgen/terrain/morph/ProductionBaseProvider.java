package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.UnifiedBaseField;

/**
 * 生产的整体层实现（2026-12-03）：包装 {@link UnifiedBaseField}。
 *
 * <p>这是<b>默认</b>实现，行为与接入前逐位一致 —— 它只是把
 * {@code terrainSample} 里原本内联的两句采样挪进了本类。</p>
 *
 * <p>存在的意义是让 {@link MorphTerrainSampler} 可以接受替换实现（V2），
 * 而不需要改动 {@code terrainSample} 的其余部分。</p>
 */
public final class ProductionBaseProvider implements BaseTerrainProvider {
    private final UnifiedBaseField unifiedBase;

    public ProductionBaseProvider(UnifiedBaseField unifiedBase) {
        this.unifiedBase = unifiedBase;
    }

    @Override
    public double baseE(double wuX, double wuZ) {
        return unifiedBase.sample(wuX, wuZ).eBase();
    }

    @Override
    public double continental01(double wuX, double wuZ, double productionValue) {
        // 生产实现直接用调用方已经算好的值 —— 不重复采样壳物性链。
        return productionValue;
    }
}
