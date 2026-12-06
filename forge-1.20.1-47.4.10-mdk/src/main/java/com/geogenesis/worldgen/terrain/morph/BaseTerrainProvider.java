package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.UnifiedBaseField;

/**
 * 整体层地形提供者（2026-12-03）。
 *
 * <h2>为什么需要这个接口</h2>
 * <p>{@link MorphTerrainSampler#terrainSample} 把一条 e 合成链拆成三段：</p>
 * <ol>
 *   <li><b>整体层</b>：基底（浮力 + 背景起伏）+ 构造响应 + 海侧起伏</li>
 *   <li><b>局部层</b>：{@code MorphLandField} 的地貌配方（山/高原/丘陵/平原/恶地/火山）</li>
 *   <li><b>合成</b>：{@code MorphOceanAssembler.composeUnifiedE(...)} 按陆/海权重混合</li>
 * </ol>
 *
 * <p>本项目正在把 ① 从"旧的壳物性 + 趋势"换成 V2 的"成因链 + 连续场"，
 * 而 ② 保持不变（用户口径：局部由地形类型决定）。本接口就是 ① 的替换点。</p>
 *
 * <h2>★ 2026-12-03：收敛为<b>单次采样</b>（性能 + 模块化）</h2>
 * <p>此前接口有两个方法（{@code baseE} 与 {@code continental01}），
 * {@link MorphTerrainSampler} 各调一次 ⇒ 同一个点被<b>完整算两遍</b>。</p>
 * <ul>
 *   <li>V2 实现里每次调用都要跑一遍连续地壳场（复合瓣 + 漂移 + 构造反馈，是全链最贵的一段），
 *       实测一次采样要算 <b>3 次</b> {@code crust()}；</li>
 *   <li>生产实现更糟：{@code baseE} 会把整个 {@code UnifiedBaseField.sample} 再算一遍，
 *       而调用方手里<b>已经有</b>这个样本。</li>
 * </ul>
 * <p>现在合并成一个 {@link #sample}：一次调用同时拿到「高度」与「陆壳占比」，
 * 两个实现都能把中间结果复用。生产路径因此回到接入前的成本，V2 路径省掉两次地壳场。</p>
 *
 * <h2>实现约定</h2>
 * <ul>
 *   <li>只返回<b>整体层</b>的量，不含局部地貌高度；</li>
 *   <li>单位：{@code e ∈ [−1, +1]}，0 = 海平面；</li>
 *   <li>必须是 {@code (seed, x, z)} 的纯函数（H1 确定性）；</li>
 *   <li>连续性：不得在阈值处硬切换（H7）；</li>
 *   <li><b>高度与陆壳占比必须同源</b>：高度由哪个场决定陆海，混合权重就该用同一个场
 *       （三个参考项目都是同源的：planet-simulation 用 {@code crust} 同时决定两者；
 *       wegener 用同一个 {@code c}；worldgen-master 用 {@code is_continental[pid]}）。</li>
 * </ul>
 */
public interface BaseTerrainProvider {

    /**
     * 连续构造布局（0..1，非负）。只描述「哪里是什么构造带」，不含高度。
     *
     * <p>用途：让地形类型层把山地/高原/低地配方放到构造带位置上。
     * 生产实现返回 {@link #NONE}（布局不参与，产出逐位不变）。</p>
     */
    record Layout(double orogen, double collision, double rift) {
        public static final Layout NONE = new Layout(0.0, 0.0, 0.0);

        public Layout {
            orogen = clamp01(orogen);
            collision = clamp01(collision);
            rift = clamp01(rift);
        }

        private static double clamp01(double v) {
            return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : (Double.isFinite(v) ? v : 0.0));
        }
    }

    /**
     * 一次采样结果。
     *
     * @param baseE         整体层高度（e；0 = 海平面）
     * @param continental01 陆壳占比（0..1）
     * @param layout        连续构造布局（只描述「哪里是什么带」，不含高度）
     * @param reliefBaseE   计算局部起伏预算用的基底（e）：<b>不含</b>构造带的区域抬升。
     *                      构造带高度属于「地面在哪」，不该再挤压 Morph 的起伏余量
     *                      （2026-12-05 用户口径：整体层给范围，起伏由地形类型负责）。
     *                      生产实现直接等于 {@code baseE}（行为与接入前逐位一致）。
     */
    record Sample(double baseE, double continental01, Layout layout, double reliefBaseE) {
        /** 生产实现用：布局为空，reliefBaseE = baseE。 */
        public Sample(double baseE, double continental01) {
            this(baseE, continental01, Layout.NONE, baseE);
        }

        /** 生产实现用：布局为空，reliefBaseE = baseE。 */
        public Sample(double baseE, double continental01, Layout layout) {
            this(baseE, continental01, layout, baseE);
        }
    }

    /**
     * 整体层单次采样。
     *
     * @param wuX        世界坐标 X（wu）
     * @param wuZ        世界坐标 Z（wu）
     * @param production 调用方<b>已经算好</b>的生产整体层样本。
     *        生产实现直接取它的 {@code eBase} 与 {@code continental01}
     *        （零额外开销）；替换实现（V2）忽略它、自己算一套同源值。
     *        之所以把生产样本作为参数传入，是因为 {@code MorphTerrainSampler} 为了取
     *        {@code properties}（年龄/厚度等局部层依赖的量）本来就要算这份，
     *        不传进来就必然重复计算。
     */
    Sample sample(double wuX, double wuZ, UnifiedBaseField.Sample production);
}