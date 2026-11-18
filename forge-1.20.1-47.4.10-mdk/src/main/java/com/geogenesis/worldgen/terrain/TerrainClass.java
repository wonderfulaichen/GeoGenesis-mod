package com.geogenesis.worldgen.terrain;

/**
 * 17 地形类型枚举（地理标准，纯分类，不持颜色）。
 * 由地形形态连续判定（非量化椒盐），与 BiomeClassifier 配合映射原版群系。
 */
public enum TerrainClass {
    OCEAN,              // 海洋（深海以外）
    DEEP_OCEAN,         // 深海
    CONTINENTAL_SHELF,  // 大陆架（浅海，e > -0.08）
    SUBMARINE_RIDGE,    // 洋中脊（海底山脉）
    SEAMOUNT,           // 海山/海底火山
    LAKE,               // 湖泊
    RIVER,              // 河流
    BEACH,              // 海滩
    PLAIN,              // 平原
    HILLS,              // 丘陵
    PLATEAU,            // 高原
    MOUNTAINS,          // 山地
    PEAK,               // 山峰
    BASIN,              // 盆地
    SNOW,               // 雪原（温度驱动）
    VOLCANO,            // 火山（单体，含火山口）
    VOLCANIC_FIELD;     // 火山群/火山区（散布小火山锥）

    /** 总类型数 */
    public static final int COUNT = values().length;

    /** 按索引获取（用于 GeoPalette terrainTypeId） */
    public static TerrainClass byId(int id) {
        var vals = values();
        return id >= 0 && id < vals.length ? vals[id] : PLAIN;
    }

    /** 当前索引（用于 GeoPalette 图例） */
    public int id() {
        return ordinal();
    }

    /** 是否为海洋类型（含大陆架、洋中脊、海山） */
    public boolean isOcean() {
        return this == OCEAN || this == DEEP_OCEAN || this == CONTINENTAL_SHELF
            || this == SUBMARINE_RIDGE || this == SEAMOUNT;
    }

    /** 是否为水域类型 */
    public boolean isWater() {
        return isOcean() || this == LAKE || this == RIVER;
    }

    /**
     * 从连续类型权重取 argmax（从 {@link #PLAIN} 开始比较）。
     *
     * <p>2026-11-07 从已删除的 legacy {@code TypeLandShape} 搬来。原实现是
     * {@code TypeLandShape.dominantFromWeights}，纯 argmax、不依赖任何 legacy 状态，
     * 现作为 morph 与剩余调用点的公共实现。</p>
     */
    public static TerrainClass dominantFromWeights(double[] typeWeights) {
        if (typeWeights == null) return PLAIN;
        int best = PLAIN.ordinal();
        int n = Math.min(typeWeights.length, COUNT);
        for (int i = best + 1; i < n; i++) {
            if (typeWeights[i] > typeWeights[best]) best = i;
        }
        return values()[best];
    }

    /**
     * ★ 2026-11-18（schema154）：<b>海洋类型判定的唯一口径</b>。
     *
     * <p>此前这道判定有两份实现、口径不同：{@code MorphTerrainSampler.sampleColumn}
     * 用<b>带成员资格</b>的 {@code ridgeEnvelope} 加权竞争（schema153 口径），
     * 而 {@code CellGenerator.classifyTerrain} 的侵蚀重分类仍用<b>高度增量</b>
     * 硬阈值（{@code ridge>0.05}，schema136 口径）。chunk 里每个格子都会跑重分类
     * 且它是 {@code terrainType} 的<b>最终定论</b> ⇒ 地堑谷底（高度增量 ≈0.044
     * &lt; 0.05、包络 ≈1）会被翻回 {@code OCEAN}。本方法把两份口径合并为一处。</p>
     *
     * <p>权重契约：深度带权重 1.0（带位置不动）；海山/洋中脊强度经 smoothstep
     * 升到 1.5（核心赢、边缘渐变）。{@code weightsOut != null} 时写入并归一化到
     * Σ=1（调用方须保证数组已清零且长度 ≥ {@link #COUNT}）；传 {@code null}
     * 只求类型、不写权重（侵蚀重分类用，避免改写既有 typeWeights）。</p>
     *
     * <p>平局规则与旧 {@code sampleColumn} 的升序 argmax 完全一致（严格 {@code >}，
     * 保留先出现者），因此采样侧改用本方法后产出逐位不变。</p>
     */
    public static TerrainClass oceanFromFeatures(double e, OceanFeatures.FeatureResult of,
                                                 double[] weightsOut) {
        TerrainClass depthType = e > -0.08 ? CONTINENTAL_SHELF : e < -0.18 ? DEEP_OCEAN : OCEAN;
        double seamountW = of == null ? 0.0 : 1.5 * smoothstep(0.01, 0.06, of.seamount);
        double ridgeW = of == null ? 0.0 : 1.5 * smoothstep(0.30, 0.70, of.ridgeEnvelope);
        // 升序比较（ridge=3 → seamount=4），与旧实现同序、严格 >
        int best = depthType.ordinal();
        double bestW = 1.0;
        if (ridgeW > bestW) {
            best = SUBMARINE_RIDGE.ordinal();
            bestW = ridgeW;
        }
        if (seamountW > bestW) {
            best = SEAMOUNT.ordinal();
            bestW = seamountW;
        }
        if (weightsOut != null) {
            weightsOut[depthType.ordinal()] = 1.0;
            if (ridgeW > 0.0) weightsOut[SUBMARINE_RIDGE.ordinal()] = ridgeW;
            if (seamountW > 0.0) weightsOut[SEAMOUNT.ordinal()] = seamountW;
            if (ridgeW > 0.0 || seamountW > 0.0) {
                // 归一化回 Σ=1（权重分布契约，P1 断言 |Σ−1|<1e-6）
                double sum = 0;
                int n = Math.min(weightsOut.length, COUNT);
                for (int i = 0; i < n; i++) {
                    sum += weightsOut[i];
                }
                if (sum > 0) {
                    for (int i = 0; i < n; i++) {
                        weightsOut[i] /= sum;
                    }
                }
            }
        }
        return values()[best];
    }

    /** 与 MorphTerrainSampler 同式的平滑阶跃（本地副本，避免跨类私有依赖）。 */
    private static double smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3.0 - 2.0 * t);
    }
}
