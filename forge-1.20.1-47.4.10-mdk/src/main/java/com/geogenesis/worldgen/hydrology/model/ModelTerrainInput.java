package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainScale;

/**
 * Explicit model height boundary. Coordinates are blocks, heights are continuous Y.
 * Legacy adapters preserve historical sampling expressions and shared cache semantics.
 * Isolated B/P inputs provide full semantic identity and use session-owned model stores.
 * Model JVM strategy remains fixed per process; property hot switching is unsupported.
 */
public interface ModelTerrainInput {
    /** Null preserves the legacy cache key; isolated inputs supply full semantic identity. */
    default String cacheNamespace() { return null; }

    TerrainParams params();
    double seaLevel();
    double mappedSeaLevel();

    /**
     * 海掩码 / 河口阈值（连续地形 Y）：地面严格低于此值时才放得下海面最高水块。
     *
     * <p>整数海平面 L 的最高水方块为 {@code waterTopBlock(L)=L-1}，而地形高度
     * {@code groundY} 放置实心顶块 {@code floor(groundY)}；仅当
     * {@code floor(groundY) < seaTopBlock}（即 {@code groundY < seaTopBlock}）才有
     * 空间放海水块。此阈值用于河网海格/入海口/海盆掩码；海面水位本身仍是
     * {@link #seaLevel()}（连续平面 L），两者不可混用。</p>
     */
    default double seaMaskLevel() {
        return TerrainScale.waterTopBlock(seaLevel());
    }

    /** Original column snapshot B (legacy sample, not the coarse quick field). */
    double baseHeightAtBlock(double bx, double bz);

    /** Coarse B, explicitly zero process tiles and zero prewarm. */
    double coarseBaseHeightAtBlock(double bx, double bz);

    /**
     * W1：世界点的空间降水（0..1 量级，可能略高于 1）。
     * 默认 0.5 = 固定气候基线；只有能访问冻结 B/P 气候链的适配器覆盖。
     */
    default double precipitationAtBlock(double bx, double bz) { return 0.5; }

    /**
     * W1-C：世界点的降水与温度（{@code [precipitation, temperature]}），一次采样给齐。
     * 默认由 {@link #precipitationAtBlock} 退化（温度 0 = 参考值）；能访问气候链的适配器覆盖。
     */
    default double[] climateAtBlock(double bx, double bz) {
        return new double[]{precipitationAtBlock(bx, bz), 0.0};
    }

    /**
     * W3b：世界点的岩性 id（{@code RockType.ordinal()}）；{@code -1} = 未提供。
     * 默认 -1，只有能访问冻结地质链的适配器覆盖（喀斯特溶潭判据用）。
     */
    default int rockTypeAtBlock(double bx, double bz) { return -1; }

    /**
     * W3b：假定陆地的岩性 id（跳过陆海判定）。碳酸盐网格只在盆地格读取，
     * 盆地格必为陆地 ⇒ 可读值与 {@link #rockTypeAtBlock} 相同，但省掉逐点地形采样。
     */
    default int rockTypeAtBlockLand(double bx, double bz) { return rockTypeAtBlock(bx, bz); }

    /** P with the old provider's reciprocal-multiply coordinate mapping. */
    double processHeightAtBlock(double bx, double bz);

    /**
     * 湿地丘-洼洼深（blocks，≥0；{@code WETLAND_POOLS}）。默认 0 = 无湿地洼地。
     * 与生产 {@code CellGenerator} 的地形洼地同源同式；管线/湖河几何不消费它
     * （见 {@code ProcessModelTerrainInput}），只有块级"湿地积水坑"查表与终态地面使用。
     */
    default double wetlandHollowAtBlock(double bx, double bz) { return 0.0; }

    /** Pipeline uses division by its supplied TP scale, not reciprocal multiplication. */
    double pipelineHeightAtBlock(double bx, double bz, double hs, boolean eroded);

    /** Margin's historically clamped-scale division path. */
    double marginHeightAtBlock(double bx, double bz, double hs);

    /**
     * 骨架<b>塑形规则版本</b>，由会话自己携带（2026-11-05 R2）。
     *
     * <p>默认 {@link DeterministicSkeleton.Shaping#LEGACY}：旧 {@code CellGenerator} 生产路径
     * 与一切既有适配器<b>不改一行</b>就是旧规则 ⇒ 产出逐位不变。只有新的 B/P 会话
     * （{@link ProcessModelTerrainInput}）显式覆盖为 {@code CANONICAL}。</p>
     *
     * <p>⚠ 规则名会进入 {@link ModelPolicyIdentity#namespace} ⇒ 两种规则不共用缓存命名空间。</p>
     */
    default DeterministicSkeleton.Shaping shaping() { return DeterministicSkeleton.Shaping.LEGACY; }

    /**
     * ★ R3：<b>整数水柱四邻接连接计划</b>规则版本，由会话自己携带（2026-11-05 R3）。
     *
     * <p>默认 {@code false}：旧 {@code CellGenerator} 生产路径与一切既有适配器
     * <b>不改一行</b>就是「不做连接」⇒ 列计划逐位不变。只有新的 B/P 会话
     * （{@link ProcessModelTerrainInput}）显式覆盖为 {@code true}。</p>
     *
     * <p>规则语义见 {@code ModelHydrologyProvider#applyIntegerWaterConnector}：只对
     * <b>已有水柱、非湖、非海床</b>的河列，按四邻接补"仅下切"的必要量。
     * ⚠ 该规则名进入 {@link ModelPolicyIdentity#namespace} ⇒ 两种规则<b>不共用缓存命名空间</b>。</p>
     */
    default boolean integerWaterConnector() { return false; }

    /** Application/config contribution only; model adds unchanged policy/version terms. */
    long strategyContribution(long hash);
    void prewarm(double originX, double originZ, double span, double hs);
    int processCacheSize();
    long processCacheEvictions();
}
