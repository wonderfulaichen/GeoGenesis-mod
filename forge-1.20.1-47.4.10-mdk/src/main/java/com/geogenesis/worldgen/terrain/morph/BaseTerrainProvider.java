package com.geogenesis.worldgen.terrain.morph;

/**
 * 整体层地形提供者（2026-12-03）。
 *
 * <h2>为什么需要这个接口</h2>
 * <p>{@link MorphTerrainSampler#terrainSample} 把一条 e 合成链拆成三段：</p>
 * <ol>
 *   <li><b>整体层</b>：基底（浮力 + 背景起伏）+ 构造响应（海沟/弧/洋中脊）+ 海侧局部起伏</li>
 *   <li><b>局部层</b>：{@code MorphLandField} 的地貌配方（山/高原/丘陵/平原/恶地/火山）</li>
 *   <li><b>合成</b>：{@code MorphOceanAssembler.composeUnifiedE(...)} 按陆/海权重混合</li>
 * </ol>
 *
 * <p>本项目正在把 ① 从"旧的壳物性 + 趋势"换成 V2 的"成因链 + 连续场"，
 * 而 ② 保持不变（用户口径：局部由地形类型决定）。本接口就是 ① 的替换点。</p>
 *
 * <h2>实现约定</h2>
 * <ul>
 *   <li>只返回<b>整体层</b>的量，不含局部地貌高度；</li>
 *   <li>单位：{@code e ∈ [−1, +1]}，0 = 海平面；</li>
 *   <li>必须是 {@code (seed, x, z)} 的纯函数（H1 确定性）；</li>
 *   <li>连续性：不得在阈值处硬切换（H7）。</li>
 * </ul>
 */
public interface BaseTerrainProvider {

    /**
     * 整体层的基底高度（e 单位，0 = 海平面）。
     *
     * <p>对应生产链的 {@code UnifiedBaseField.sample().eBase()}：
     * 浮力基底（厚度×密度差）+ 背景起伏 H0。</p>
     *
     * @param wuX 世界坐标 X（wu）
     * @param wuZ 世界坐标 Z（wu）
     */
    double baseE(double wuX, double wuZ);

    /**
     * 整体的陆壳占比 ∈ [0,1]（0 = 纯洋壳，1 = 厚陆壳）。
     *
     * <p>作用有两个：① 作为陆/海权重参与 {@code composeUnifiedE} 的混合；
     * ② 作为局部地貌的门控（浅海不应长出山地）。</p>
     *
     * <p><b>注意</b>：这个量<b>不得</b>直接决定海陆（H3 铁律：海岸线由最终高度过零产生）。</p>
     */
    double continental01(double wuX, double wuZ);
}
