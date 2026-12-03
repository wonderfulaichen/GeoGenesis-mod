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
     * <p><b>必须与 {@link #baseE} 同源</b>：高度由哪个场决定陆海，混合权重就该用同一个场。
     * 三个参考项目都是同源的（planet-simulation 用 {@code crust} 同时决定 base 与混合；
     * wegener 用同一个 {@code c}；worldgen-master 用 {@code is_continental[pid]}），
     * 没有一个是「高度用 A 场、权重用 B 场」。</p>
     *
     * <p><b>注意</b>：这个量<b>不得</b>直接决定海陆（H3 铁律：海岸线由最终高度过零产生）。</p>
     *
     * @param productionValue 生产链<b>已经算好</b>的 {@code properties.continental01()}。
     *        生产实现直接返回它（避免重复采样）；V2 实现忽略它、返回自己的连续地壳值。
     *        之所以作为参数传入而不是让实现自己算，是因为生产路径每点都要用这个量，
     *        重复采样会白白多跑一遍完整的壳物性链。
     */
    double continental01(double wuX, double wuZ, double productionValue);
}
