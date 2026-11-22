package com.geogenesis.worldgen.terrain.morph;

/**
 * 第 6 步：<b>海陆衔接</b> —— 把陆地层（{@link MorphAssembly}）与海洋层按参考的
 * {@code ContinentLerper3 + ContinentLerper2} 组装成完整世界。
 *
 * <p><b>⚠ 效力注记（阶段三起）：下方"参考的分层"是本项目早期的设计出处，
 * 不再是现行生产路径。现行高度走 {@code UnifiedBaseField} 统一基底 + 局部形态，
 * 岸线只由最终 {@code e} 穿越 0 决定；{@code withUnifiedHeight} 绑定后
 * {@code coastalProfile}/{@code oceanBlocks} 等三段剖面在生产中已旁路。
 * 保留原文只为追溯设计来源，勿照它改代码。</p>
 *
 * <h3>参考的分层（{@code Heightmap.java:168-182}）</h3>
 * <pre>
 * // 1) 三种海洋按 continentEdge 分配
 * oceans = ContinentLerper3(deepOcean, shallowOcean, coast,
 *                           controlPoints.deepOcean = 0.1,
 *                           controlPoints.shallowOcean = 0.25,
 *                           controlPoints.coast = 0.448)      // CURVE3 插值
 *
 * // 2) 海洋 ↔ 陆地
 * terrain = ContinentLerper2(oceans, land,
 *                            controlPoints.shallowOcean = 0.25,
 *                            controlPoints.inland = 0.502)     // LINEAR 插值
 *
 * // 3) 陆地层内部
 * land = Blender(山形遮罩, RegionLerper(border, RegionSelector(...)), mountains, 0.3, 0.8, 0.575)
 * </pre>
 *
 * <p>{@code controlPoints} 取自 {@code Presets.java:24}：
 * {@code new ControlPoints(0.0F, 0.074F, 0.1F, 0.25F, 0.327F, 0.448F, 0.502F)}。</p>
 *
 * <h3>海洋配方是<b>常量</b>（这一点很容易想复杂）</h3>
 * <ul>
 *   <li>{@code makeShallowOcean}（{@code Populators.java:65-69}）：{@code constant(levels.water(-oceanDepth/9))}
 *       —— 浅海是<b>一个常数深度</b>，没有噪声。</li>
 *   <li>{@code makeCoast}（{@code Populators.java:71-73}）：{@code constant(levels.water)} —— 海岸就是水位。</li>
 *   <li>只有 {@code makeDeepOcean}（{@code Populators.java:34-63}）有形态：
 *       {@code blend(selector, hills, canyons, 0.6, 0.65)} + warp + clamp，
 *       其中 {@code hills = map(perlin(150,3), lower, upper)}、
 *       {@code canyons = invert(powCurve(perlin(150,4), 0.2))}、{@code selector = perlin(500,1)}。</li>
 * </ul>
 * <p>所以完整的海陆过渡是"噪声海底 → 常数浅海 → 水位海岸 → 陆地"四段，靠两层级联 lerper 缝合。</p>
 *
 * <h3>本项目的坐标换算</h3>
 * <p>参考的 {@code continentEdge ∈ [0,1]}（0 = 最外海）。我们的 {@link com.geogenesis.worldgen.terrain.ContinentField}
 * 给 c ∈ [-1,1]（负 = 海洋）。这里按 {@code edge = (c + 1) / 2} 线性映射，
 * 使 {@code controlPoints} 的数值可以直接沿用。</p>
 *
 * <h3>高度单位</h3>
 * <p>参考的水位 {@code levels.water} 与地面 {@code levels.ground} 都是常量；
 * 本项目 {@code HeightCurve} 以 e=0 为海平面，所以海洋侧直接用负 e：
 * 深海 −{@code oceanDepth} 格、浅海 −{@code oceanDepth/9} 格、海岸 0。
 * 陆地层仍用 {@link MorphAssembly#GROUND_E} 起的相对高度。</p>
 */
public final class MorphOceanAssembler {

    /** {WorldSettings.Properties.DEFAULT_OCEAN_DEPTH}：默认 63 格。 */
    private static final int OCEAN_DEPTH = 63;

    /** {Presets.java:24} controlPoints（deepOcean, shallowOcean, coast, inland）。 */
    private static final double CP_DEEP_OCEAN = 0.1;
    private static final double CP_SHALLOW_OCEAN = 0.25;
    private static final double CP_COAST = 0.448;
    private static final double CP_INLAND = 0.502;

    /** 陆侧 e 到格：{@code HeightCurve} 陆侧斜率 ≈ 236 格/e。 */
    private static final double BLOCKS_PER_E_LAND = 236.0;
    /** 海侧 e 到格：海侧斜率 ≈ 127 格/e。 */
    /** 海侧换算（格/e）——诊断探针与陆缘绑定共用同一口径（铁律 R7）。 */
    public static final double BLOCKS_PER_E_SEA = 127.0;

    /** 海洋类型（供类型图着色）。 */
    public enum Sea { DEEP_OCEAN, SHALLOW_OCEAN, COAST, LAND }

    private final java.util.function.DoubleBinaryOperator land;
    private final EdgeSource edgeSource;
    private final MorphNoise.Node deepOcean;
    private java.util.function.DoubleBinaryOperator unifiedHeight;
    private CrustProfileFn crustProfile;

    public record CrustAnchors(double deepBlocks, double shallowBlocks) { }

    @FunctionalInterface
    public interface CrustProfileFn {
        CrustAnchors at(double x, double z);
    }

    public MorphOceanAssembler withCrustProfile(CrustProfileFn fn) {
        this.crustProfile = fn;
        return this;
    }

    /** Bind the shared all-world e sampler used by the land and ocean detail layers. */
    public MorphOceanAssembler withUnifiedHeight(java.util.function.DoubleBinaryOperator height) {
        this.unifiedHeight = java.util.Objects.requireNonNull(height);
        return this;
    }

    /** 大陆性来源抽象：{@code c ∈ [−1,1]}。 */
    public interface EdgeSource {
        double sample(double x, double z);
    }

    /**
     * 海陆装配：陆地侧用<b>已算好的 e 函数</b>，海洋侧由本类自己的大陆性采样器决定。
     *
     * @param landE     陆地 e（一般为 {@link MorphLandField#e}）
     * @param source    大陆性采样器（{@code c ∈ [−1,1]}，负 = 海洋）
     * @param worldSeed 深海噪声种子（调用方传 {@code seed + 3}，与既有口径一致）
     */
    public MorphOceanAssembler(java.util.function.DoubleBinaryOperator landE, EdgeSource source,
                                  long worldSeed) {
        this.land = landE;
        this.edgeSource = source;
        int base = (int) (worldSeed ^ (worldSeed >>> 32));
        this.deepOcean = buildDeepOcean(base);
    }

    /**
     * {@code makeDeepOcean}（{@code Populators.java:34-63}）的 e 空间等价物。
     *
     * <pre>
     * lower      = -oceanDepth            （-63 格）
     * upper      = -max(8, oceanDepth/3)  （-21 格）
     * canyonUp   = -(minDepth + (oceanDepth-minDepth)/2)
     * hills      = map(perlin(150,3), lower, upper)
     * canyons    = map(invert(powCurve(perlin(150,4), 0.2)), lower, canyonUp)
     * selector   = perlin(500,1)
     * height     = blend(selector, hills, canyons, 0.6, 0.65) → warp(50,2,50) → clamp(lower,upper)
     * </pre>
     *
     * <p>返回的是<b>格</b>（负数），外面再除以 {@code BLOCKS_PER_E_SEA} 换 e。</p>
     */
    private static MorphNoise.Node buildDeepOcean(int seed) {
        int minDepth = Math.max(8, OCEAN_DEPTH / 3);
        int canyonMinDepth = minDepth + Math.max(1, (OCEAN_DEPTH - minDepth) / 2);
        double lower = -OCEAN_DEPTH;
        double upper = -minDepth;
        double canyonUpper = -canyonMinDepth;

        MorphNoise.Node hills = MorphNoise.Perlin.ofScale(seed + 1, 150f, 3);
        hills = new MorphNoise.Mapped(hills, 0f, 1f, (float) lower, (float) upper);

        MorphNoise.Node canyons = MorphNoise.Perlin.ofScale(seed + 2, 150f, 4);
        canyons = MorphNoise.PowerCurve.of(canyons, 0.2f, 0f, 1f);
        canyons = new MorphNoise.Inverted(canyons, 0f, 1f);
        canyons = new MorphNoise.Mapped(canyons, 0f, 1f, (float) lower, (float) canyonUpper);

        MorphNoise.Node selector = MorphNoise.Perlin.ofScale(seed + 3, 500f, 1);
        MorphNoise.Node h = new MorphNoise.Blend(selector, hills, canyons, 0.6f, 0.65f, 0f, 1f);
        h = MorphNoise.warpPerlin(h, seed + 4, 50f, 2, 50f);
        return new MorphNoise.Clamped(h, (float) lower, (float) upper);
    }

    /** 供外部（出图脚本）读取的常量。 */
    public static double deepBlocks() { return -OCEAN_DEPTH; }
    public static double shallowBlocks() { return -Math.max(7, OCEAN_DEPTH / 9); }

    // ==================== 海岸三段 + cliffFactor ====================
    //
    // 参考 ArchipelagoPopulator.java:211-264 的分段（但我们把它接到 continentEdge 上）：
    //   shelfEnd  = 陆架终点（深海 → 浅陆架）
    //   coastEnd  = 海岸线（浅陆架 → 海滩高度 0）
    //   beachEnd  = 海滩终点（海滩 → 内陆起始）
    //   三段各用不同曲线：陆架 pow(a,1.2) 非线性、海岸线性、内陆 smoothstep
    //
    // ★ cliffFactor 是本步的核心（ArchipelagoPopulator.java:213-219）：
    //     cliffFactor      = smoothstep(-0.2, 0.6, rawVariance)     // 0=沙滩 1=崖壁
    //     activeBeachWidth = lerp(baseWidth, 0.02, cliffFactor)     // 崖壁处收到 2%
    //   于是同一段海岸线上，沙滩段海滩宽、崖壁段海滩窄到几乎为零 ——
    //   这才是"海岸地形有细节变化"的来源，而不是一条等宽的斜滩。

    /**
     * 三个控制点<b>随大陆场实现切换</b>（FBM / Voronoi 领地）。
     *
     * <h3>为什么必须换</h3>
     * <p>这套阈值是"edge 的单位"，而 edge 的分布形状由大陆场决定。
     * {@code ShoreAnchorProbe} 实测两套分布的锚点完全不同：</p>
     *
     * <pre>
     * 目标陆地 65%      FBM         Voronoi 领地
     *   anchor         0.3243        0.0445      ← 差 7 倍
     *   edge≥0.03 陆地  99.0%         66.9%
     * </pre>
     *
     * <p>Voronoi 的 edge 在领地中部才高、边缘大片低值 ⇒ 同样的陆地占比，锚点要往左挪很多。</p>
     *
     * <h3>岸段宽度保持不变</h3>
     * <p>FBM 版的三个点：{@code SHELF=0.20, SHORE=0.268, ANCHOR=0.302}
     * ⇒ 深海段 0.20、海岸段 0.034、岸线到锚点 0.034。</p>
     * <p>Voronoi 版按<b>同样的绝对宽度</b>平移（锚点 0.0445）：</p>
     * <pre>
     *   ANCHOR = 0.0445            （实测 anchor，目标陆地 65%）
     *   SHORE  = 0.0445 − 0.034 = 0.0105
     *   SHELF  = 0.0105 − 0.034 = −0.0235  ← 负数，不行
     * </pre>
     *
     * <p>压缩到 0 会毁掉海底分层，所以<b>不能简单平移</b>。改为按比例缩放：
     * Voronoi 的可用 edge 跨度只有 FBM 的 ~1/7（锚点 0.0445 vs 0.302），
     * 三段按 <b>0.0445/0.302 ≈ 0.147</b> 等比缩 ⇒ 各段宽度按"占锚点的比例"保持。</p>
     */
    private static final boolean USE_PROVINCE_CONTROLS = true;

    /** FBM 版（现行）：锚点 0.302，三段 0.20 / 0.268 / 0.302。 */
    private static final float FBM_SHELF = 0.20f;
    private static final float FBM_SHORE = 0.268f;
    private static final float FBM_ANCHOR = 0.302f;

    /**
     * Voronoi 领地版：锚点 <b>0.5</b>（c = 0，海岸线）。
     *
     * <p><b>2026-10-30 重标</b>：板块场现在直接产出 c ∈ [−1,1]，
     * 陆壳 {@code c = +0.125..+1.0}（edge 0.5625..1.0）、洋壳 {@code c = −1.0..−0.125}
     * （edge 0..0.4375），两者在 <b>edge = 0.5</b>（c = 0）两侧连续相接。
     * 锚点因此取 0.5，正好是海陆分界。</p>
     *
     * <p>三段按 {@code 0.5 / 0.302 = 1.656} 放大（Voronoi 的可用 edge 跨度比 FBM 大）：
     * {@code SHELF = 0.20×1.656 = 0.331}，{@code SHORE = 0.268×1.656 = 0.444}。
     * 深海/浅海/海岸的相对比例与 FBM 版一致。</p>
     */
    private static final float PROVINCE_ANCHOR = 0.5f;
    private static final float PROVINCE_SCALE = PROVINCE_ANCHOR / FBM_ANCHOR;   // ≈ 1.656
    private static final float PROVINCE_SHORE = FBM_SHORE * PROVINCE_SCALE;     // ≈ 0.444
    private static final float PROVINCE_SHELF = FBM_SHELF * PROVINCE_SCALE;     // ≈ 0.331

    private static float cpShelf() { return USE_PROVINCE_CONTROLS ? PROVINCE_SHELF : FBM_SHELF; }
    private static float cpShore() { return USE_PROVINCE_CONTROLS ? PROVINCE_SHORE : FBM_SHORE; }
    private static float cpAnchor() { return USE_PROVINCE_CONTROLS ? PROVINCE_ANCHOR : FBM_ANCHOR; }

    /**
     * 岸型参数（按地貌学）。
     *
     * <h3>两种岸的真实剖面（从海向陆）</h3>
     * <pre>
     * 沙岸：浅水 → 滩面（5–10°，2–3 m）→ 滩肩/后滨（高 2–5 m，近平）→ 海岸平原（缓升）
     * 崖岸：浅水 → 海蚀平台（高出平均海面 0.5–5 m，宽 10–100 m）→ 崖面（近垂直）→ 崖顶台地
     * </pre>
     *
     * <p>关键区别有两处：</p>
     * <ol>
     *   <li><b>前段的平台高度</b>：两者都在水面<b>之上数米</b>，差别是滩肩（2–5 m）略高于
     *       海蚀平台（0.5–5 m，受潮差控制）。</li>
     *   <li><b>抬升的集中程度</b>：沙岸的抬升分散在整个区间（海岸平原）；
     *       崖岸的抬升集中在末段（崖面）。</li>
     * </ol>
     *
     * <p>所以宽度分级不是靠"改区间边界"，而是靠<b>前段占多长 + 后段多陡</b>——
     * 区间总宽固定，岸线因此不动。</p>
     *
     * <h3>★ 高度必须用<b>绝对格数</b>，不能用陆高比例</h3>
     * <p>首版写成 {@code 0.02 × landB}（landB=28 ⇒ 0.56 格），比一格还低 ——
     * 平台上站不住人，读作"崖壁直接插进水里"。而现实中的滩肩与海蚀平台高度由
     * <b>潮差与浪蚀基准面</b>决定，<b>与内陆山有多高完全无关</b>：即使背后是 3000 m 的
     * 海岸山脉，滩肩也还是 2–5 m。故此处取绝对格。</p>
     */
    private static final float FLAT_END_BEACH = 0.25f;   // 沙岸：滩面占前 25%
    private static final float FLAT_END_CLIFF = 0.65f;   // 崖岸：海蚀平台占前 65%
    private static final float STEEP_END_BEACH = 1.00f;  // 沙岸：缓升铺到区间末端
    private static final float STEEP_END_CLIFF = 0.85f;  // 崖岸：崖面在 85% 处结束，之后是台地

    /** 滩肩高度（格，海面以上）。现实 2–5 m；取 3.5 格让玩家能站。 */
    private static final double FLAT_BLOCKS_BEACH = 3.5;
    /** 海蚀平台高度（格，海面以上）。现实高出平均海面 0.5–5 m；取 3.0。 */
    private static final double FLAT_BLOCKS_CLIFF = 3.0;

    /**
     * 崖壁判定噪声窗口（作用在 raw ∈ [−1,1] 上）。
     *
     * <p>取对称窗口 {@code [−0.45, 0.45]}：噪声中值 0 映射到 t=0.5 ⇒ cliffFactor 中值 ≈0.5，
     * 沙岸与崖岸大致各占一半。旧值 {@code [−0.2, 0.6]} 非对称，实测 57% 沙岸 / 29% 崖岸，
     * 崖岸偏少（全球估计：沙岸约 30–40%、岩岸 50–60%）。</p>
     */
    private static final float CLIFF_LOW = -0.45f;
    private static final float CLIFF_HIGH = 0.45f;

    /** 水下细节带：只在陆架中段生效（参考 onsetFade × shoreFade）。 */
    private static final double OCEAN_DETAIL_AMP = 4.0;   // 格
    private static final float OCEAN_DETAIL_SCALE = 42f;  // wu

    /** cliffFactor（0 = 沙滩 / 1 = 崖壁），由低频噪声给出，连续无跳变。 */
    private double cliffFactor(double edge, double x, double z) {
        if (cliffNoise == null) return 0.0;
        double v = MorphNoiseEval.precise(cliffNoise, x, z);   // 已展宽到 [0,1]
        double raw = v * 2 - 1;                                   // → [-1,1]
        double t = (raw - CLIFF_LOW) / (CLIFF_HIGH - CLIFF_LOW);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3 - 2 * t);
    }

    /**
     * 三段高度（格）：{@code [shelfEnd → coastEnd → beachEnd → inlandStart]}。
     *
     * <p>返回海侧到陆侧起始的连续高度；{@code edge ≥ beachEnd} 时返回 {@code null}
     * 由调用方接陆地层（保持"海陆分界在 edge=coastAnchor"的 1:1 比）。</p>
     */
    /**
     * 三段高度（格）：{@code [shelfEnd → coastEnd → coastAnchor]}。
     *
     * <h3>cliffFactor 怎么起作用</h3>
     * <p>早先把 {@code beachEnd = coastEnd + beachW} 直接改边界 —— 但 {@code beachW} 最大
     * 0.030 而 {@code coastAnchor − coastEnd} 只有 0.028，边界会越过锚点，海陆比随之漂移。</p>
     *
     * <p>现在区间<b>固定</b>在 {@code [coastEnd, coastAnchor]}，由 {@code cliffFactor} 控制
     * 区间内的<b>抬升曲线</b>：</p>
     * <pre>
     *   cliff=0（沙滩）：alpha = pow(t, 1.6)   → 起点平缓、末端陡 ⇒ 读作"宽沙滩"
     *   cliff=1（崖壁）：alpha = pow(t, 0.35)  → 起点极陡 ⇒ 读作"窄滩紧贴崖脚"
     * </pre>
     * <p>两条曲线在 {@code t=0}（高度 0）与 {@code t=1}（高度 = 海滩顶）处都吻合，
     * 因此改变 {@code cliffFactor} <b>不会移动岸线</b>，只改变崖/滩的形态。</p>
     */
    private double coastalProfile(double edge, double x, double z) {
        CrustAnchors anchors = crustAnchors(x, z);
        double deep = anchors.deepBlocks();

        // ★★ 2026-11-19（ProcGen 博客范式 v2，用户逐段对表后裁定）：
        //   海侧不再走三段剖面（深→浅平台→岸）。参考模型是
        //     final = 板块平均高度 + 边界修改（按【世界距离】衰减）+ 噪声
        //   参考图 4（无侵蚀高度图）：海洋是一整片均匀深蓝，海岸直接从深海立起，
        //   <b>没有宽浅海陆架</b>。旧三段剖面 = "宽浅海平台 + 深海马赛克"的根源
        //   （浅蓝平台环 + Y 形深槽 —— 用户两轮圈出的「不对味」主体）。
        //   ⚠ 宽度必须按【世界距离】：edge=(大陆场+1)/2 的世界梯度变化 10×+
        //   （平地→陡坎），按 edge 取宽 ⇒ 陡处压成 5wu/31 格悬崖（用户
        //   "陆地与海洋的边是切掉的"根因）。现海侧 = 平坦深海锚，
        //   只在海岸线前 COAST_RAMP_WU 内按世界距离抬升到 0。
        double signedW = worldDistToCoast(edge, x, z);   // wu，正 = 陆侧
        // ★ 2026-11-21 渐隐带（修「陡岸错层断裂」，见 COAST_DIST_BAND javadoc）：
        //   |Δedge| ∈ [0.15, 0.20] 内把剖面 smoothstep 向带外值渐隐（陆侧 landB /
        //   海侧 deep），使带边界两侧数值与一阶导连续。渐隐带外的早退分支不变。
        double aE = Math.abs(edge - cpShore());
        boolean inFade = aE > COAST_FADE_FROM;
        double fadeS = inFade
                ? smoothstep01((aE - COAST_FADE_FROM) / (COAST_DIST_BAND - COAST_FADE_FROM))
                : 0.0;
        if (signedW < 0.0) {                              // ---- 海侧：平坦 ----
            double dOcean = -signedW;
            double h;
            if (dOcean >= COAST_RAMP_WU) {
                h = deep;                                 // 均匀深海（含岛链/裂谷/海沟特征）
            } else {
                double t = smooth(dOcean / COAST_RAMP_WU);
                h = lerp(0.0, deep, t);                   // 岸线 0 → COAST_RAMP_WU 处深海
            }
            if (inFade) {
                h = lerp(h, deep, fadeS);
            }
            return h;
        }
        // ---- 陆侧：岸段（世界距离宽；沙滩/崖岸 cliffFactor 保留）----
        double landB = landE(x, z) * BLOCKS_PER_E_LAND;
        double cliff = cliffFactor(edge, x, z);
        double w = shoreWidthWU(landB);
        double t = clamp01(signedW / w);
        double h = shoreShape(t, cliff, landB);
        if (inFade) {
            // shoreShape(1) = landB（sink 项在 t=1 处为 0）⇒ 渐隐目标与带外分支精确衔接
            h = lerp(h, landB, fadeS);
        }
        return h;
    }

    /** 海侧海岸坡宽（wu，世界距离）：从岸线 0 抬升到深海锚的距离。 */
    static final double COAST_RAMP_WU = 200.0;

    /**
     * ★ 2026-11-21 修「陡岸错层断裂」：海岸距离场的早退带宽（edge 单位）。
     *
     * <p>{@link #worldDistToCoast} 在 {@code |edge−cpShore| > 本值} 时直接返回 ±1e4
     * （省 4 次 edge 采样）。但带边界处的<b>真实</b>世界距离 = {@code 0.20/|∇edge|}，
     * 在陡岸（|∇edge| 大）处会小于岸坡宽/海坡宽 ⇒ 带内还在岸坡中段、带外直接
     * 满高/深海，沿 {@code |Δedge| = 0.20} 等值线形成硬断层。</p>
     *
     * <p>实测证据： fracture 点 (块 -34107,-31400) 1 格跳 {@code +0.205e = 48 格}，
     * 而陆地层/台地/大陆场全部平滑；断裂线 crust01 ≈ 0.64395 = cpShore + 0.20
     * <b>分毫不差</b>。这正是 AGENTS.md 铁律 4 点名的同款模式
     * （{@code if (v >= REACH) return v; else ...} 两分支数值不等 ⇒ 阶跃），
     * 也是 schema160「宽度必须按世界距离」教训的漏网之鱼——剖面改了世界距离，
     * 截断带还留在 edge 单位。</p>
     *
     * <p>修法见 {@link #coastalProfile}：在 {@link #COAST_FADE_FROM}~本值的渐隐带里
     * 把剖面 smoothstep 向带外值渐隐（{@code blurDist} 同款），两分支在带边界处
     * 数值与一阶导连续，阶跃从构造上消失。带外早退保留，性能不变。</p>
     */
    static final double COAST_DIST_BAND = 0.20;
    /** 渐隐带起点（edge 单位，见 {@link #COAST_DIST_BAND}）。 */
    static final double COAST_FADE_FROM = 0.15;

    /**
     * 有符号世界距离（wu）到海岸线（{@code edge = cpShore} 等值线）；正 = 陆侧。
     *
     * <p>用中心差分估 {@code |∇edge|}：{@code dist = Δedge / |∇edge|}。
     * 远离过渡带（{@code |Δedge| &gt; 0.20}）直接返回 ±1e4（不采样梯度，省 4 次
     * edge 采样；阈值 0.20 ≈ 过渡带 5~10 倍宽，边界安全）。</p>
     */
    /**
     * ★ 2026-11-21 修「平坦区距离爆炸」：{@code Δedge/|∇edge|} 的梯度可信下限。
     *
     * <p><b>症状</b>：块 (-35072,-31618) 附近 z 向 5 格内生产 e 从 0.178 爬到 0.543
     * （<b>40 格</b>），而陆地层 landE 全程只变 0.0003（平滑）。分解实测：</p>
     * <pre>
     *   z=-31621  |∇edge|=7.04e-05  signedW=+115wu
     *   z=-31618  |∇edge|=3.74e-05  signedW=+226wu
     *   z=-31617  |∇edge|=2.50e-05  signedW=+343wu
     *   z=-31616  |∇edge|=2.45e-05  signedW=+356wu   （landE 全程平滑）
     * </pre>
     *
     * <p><b>根因</b>：这个点 {@code edge≈0.452} 恰压在 cpShore(≈0.444) 附近，
     * 但 edge 场在此尺度上几乎不变（|∇| 比典型值小 3~4 个数量级）。
     * {@code dEdge/|∇|} 把「dEdge 只有 0.008 的微小变化」除以近零梯度，
     * 放大成 115→356wu 的<b>假距离剧变</b> ⇒ 岸坡 {@code t=signedW/w} 在 5 格内
     * 走完 ⇒ 40 格台阶。<b>这不是地形陡，是除以近零梯度的数值病。</b></p>
     *
     * <p><b>为何此前没测到</b>：HeightSeamProbe 用 2 块步长，该跳变在约 5wu 内完成，
     * 采样点直接跨过去，只在少数位置偶然命中（全窗统计只表现为 P99.9=25 格）。</p>
     *
     * <p><b>修法</b>：给梯度设可信下限。低于下限时按<b>下限</b>折算距离
     * （等价于"edge 场在此尺度不可分辨 ⇒ 世界距离不可信 ⇒ 用保守上界夹住"），
     * 使 {@code signedW} 不会因分母趋零而爆炸。取 1e-4：典型海岸坡度约
     * 1e-2~1e-3（对应岸宽几百 wu），1e-4 只是"明显异常"的分界，不影响正常海岸。</p>
     */
    static final double COAST_GRAD_MIN = 1e-4;

    private double worldDistToCoast(double edge, double x, double z) {
        double dE = edge - cpShore();
        if (Math.abs(dE) > COAST_DIST_BAND) {
            return dE > 0 ? 1e4 : -1e4;
        }
        final double h = 40.0;
        double gx = (continentEdge(x + h, z) - continentEdge(x - h, z)) / (2 * h);
        double gz = (continentEdge(x, z + h) - continentEdge(x, z - h)) / (2 * h);
        double grad = Math.hypot(gx, gz);
        if (grad < 1e-9) {
            return dE > 0 ? 1e4 : -1e4;                  // 完全平坦：保守判远
        }
        // ★ 近零梯度保护（见 COAST_GRAD_MIN）：按可信下限折算，避免除零爆炸。
        double gradEff = Math.max(grad, COAST_GRAD_MIN);
        return dE / gradEff;
    }

    /** 岸段基础宽度（wu）：旧 edge 单位 0.085 在典型梯度下 ≈ 180wu。 */
    static final double SHORE_BASE_WU = 180.0;

    /** 岸段世界宽度（wu）：随背后陆地高度增长（原 shoreWidth 的 wu 版）。 */
    private static double shoreWidthWU(double landB) {
        double sat = Math.min(1.0, Math.max(0.0, landB) / RETREAT_REF_BLOCKS);
        return SHORE_BASE_WU * (1.0 + RETREAT_GAIN * sat);
    }

    /**
     * 岸段：从海平面平滑升到 {@code landB}，<b>上升宽度随 landB 增长</b>。
     *
     * <h3>用户 2026-10-30 的两条要求</h3>
     * <ol>
     *   <li>"陆地层的岸坡也一并处理，不要刀切感。不然旁边是很高的高山直接切这样不自然。"</li>
     *   <li>"不过那阈值过渡还是不太好，也许可以改成变化曲线。"</li>
     * </ol>
     *
     * <h3>★ 为什么最终改成"单一连续公式"，而不是封顶 + 回填</h3>
     * <p>中间试过三种都在打转，全部失败并已删除：</p>
     * <pre>
     * ① 岸顶软封顶 + 岸后固定宽度回填 ⇒ 把高度搬家，总落差没变，岸后反而更陡
     *    （80–150 格档 |grad| P50：1.238 → 1.909，更差）
     * ② 岸顶封顶取更低/更高 ⇒ 同上，只是把突变点在两个位置之间搬
     * ③ 岸段终点按高度外推 + 从 shoreEnd 起算回填 ⇒ 两处口径易错位，
     *    实测出现 P99 梯度 29 的尖峰、峰顶被顶到 299 格
     * </pre>
     * <p>根因是这些方案都有<b>两个来源</b>（岸段剖面 + 回填坡）在拼接，
     * 只要两处对"岸段在哪结束"的理解有 1 个像素差，就产生尖峰。</p>
     *
     * <h3>现在的做法（单一来源）</h3>
     * <p>整段海岸<b>只有一个公式</b>，没有拼接点：</p>
     * <pre>
     * t      = (edge − cpShore) / w                    w = 岸段宽度（随 landB 增长）
     * H(t)   = landB · shape(t) − sink·4t(1−t)          shape 在 [0,1] 上单调 0→1
     * </pre>
     * <ul>
     *   <li>{@code H(0) = 0} ⇒ 岸线仍在 {@code edge = cpShore}；</li>
     *   <li>{@code H(1) = landB} ⇒ 在 {@code edge = cpShore + w} 处与陆地层<b>数值相等</b>；</li>
     *   <li>{@code t ≥ 1} 之后直接返回 {@code landB} ⇒ 没有回填坡这第二个来源，<b>不可能错位</b>。</li>
     * </ul>
     *
     * <h3>★ "越高过渡越不能像刀切"怎么实现</h3>
     * <p>关键是 {@code w}（岸段宽度）随 {@code landB} 增长：</p>
     * <pre>
     *   w = BASE_W · (1 + RETREAT_GAIN · min(1, landB / RETREAT_REF))
     *
     *   landB =  20 格 ⇒ w ≈ 0.056（原始宽度）       坡度 ≈ 20/w
     *   landB = 120 格 ⇒ w ≈ 0.13                   坡度 ≈ 120/0.13 ≈ 923 格/edge
     *   landB = 300 格 ⇒ w ≈ 0.2（封顶）             坡度 ≈ 300/0.2 = 1500 格/edge
     * </pre>
     * <p>即：<b>山越高、岸坡越长，但坡度的增长慢于高度</b>（300 格的山只比 120 格的陡 1.6 倍，
     * 而不是 2.5 倍）。地理上这就是"高山海岸后退、由麓坡消化高差"。</p>
     *
     * <h3>形状曲线 {@code shape(t)}</h3>
     * <p>{@code shape(t) = slope·smoothstep(t) + (1−slope)·t²}，{@code slope = lerp(1, 0.55, cliff)}。</p>
     * <p>沙岸（cliff=0）取纯 {@code smoothstep}：岸边缓起、中段最陡、近内陆再放缓；
     * 崖岸（cliff=1）把权重移到 {@code t²}：靠近海面的段更平（海蚀平台），
     * 抬升集中在中后段（崖面）。两者在 t=0/1 处都满足端点条件，所以换 cliff 不移动岸线。</p>
     */
    /** 岸段基础宽度（edge 单位）。旧口径 {@code cpAnchor − cpShore} ≈ 0.056；加宽到 0.085 以压低典型坡度。 */
    private static final double BASE_SHORE_W = 0.085;
    /** 陆地高度达到这个值（格）时宽度倍数吃满。 */
    private static final double RETREAT_REF_BLOCKS = 110.0;
    /**
     * 宽度最多放大的倍数。
     *
     * <p><b>0.90 → 0.45（2026-10-30 用户裁定）</b>：0.90 时高地海岸后退太远，
     * 实测 <b>4.2% 的像素被压低超过 20 格</b>、最大压低 159 格（252.6 → 93.0 格）——
     * 岸坡变缓的代价是从内陆搬走了太多高度。收到 0.45 后宽度最多 1.45 倍，
     * 高地压低量大幅收敛，同时高地岸坡仍明显缓于等宽版本。</p>
     */
    private static final double RETREAT_GAIN = 0.45;
    /** 沿岸下沉（绝对格数，中点峰值、两端为 0）。 */
    private static final double COAST_SINK_BLOCKS = 1.0;

    /** 岸段宽度（edge）：随背后陆地高度增长。 */
    /** ⚠️ 已退役（edge 单位宽度）：生产用 {@link #shoreWidthWU}（世界距离）。 */
    @Deprecated
    private static double shoreWidth(double landB) {
        double sat = Math.min(1.0, Math.max(0.0, landB) / RETREAT_REF_BLOCKS);
        return BASE_SHORE_W * (1.0 + RETREAT_GAIN * sat);
    }

    /** 岸段剖面（格）：{@code t ∈ [0,1]} → {@code 0..landB}。 */
    private static double shoreShape(double t, double cliff, double landB) {
        double s = t * t * (3 - 2 * t);
        double slope = lerp(1.0, 0.55, cliff);
        double shape = slope * s + (1 - slope) * t * t;
        double h = landB * shape;
        return h - COAST_SINK_BLOCKS * 4.0 * t * (1 - t);
    }

    /** 深海起点（edge 最小值，用于把深海噪声铺到 [0, shelfEnd]）。 */
    private static final float CP_DEEP_OCEAN_EDGE_LO = 0.0f;
    /** 海滩顶高度（格）：比海平面高一点，随后由陆地层接管。 */
    private static final double BEACH_TOP_BLOCKS = 3.0;

    /**
     * 水下细节带：只在陆架中段非零（参考 {@code onsetFade × shoreFade}）。
     *
     * <p>靠岸处与远海处都淡出到 0 —— 保证与两侧平滑相接，不在带的端点产生台阶。</p>
     *
     * <p>⚠️ <b>已退出生产路径</b>（2026-11-19，ProcGen 博客范式 v2）：海侧改为
     * 平坦深海 + 世界距离海岸坡（见 {@code coastalProfile}），不再有"陆架中段"。
     * 保留函数供 A/B 与考古；<b>不要再当它在生产路径上</b>。</p>
     */
    private double oceanDetail(double edge, double x, double z, double shelfEnd) {
        if (detailNoise == null) return 0.0;
        double onsetWidth = shelfEnd * 0.30;
        double shoreFadeWidth = shelfEnd * 0.20;
        double shoreFadeStart = shelfEnd - shoreFadeWidth;
        double onsetFade = smooth(clamp01(edge / Math.max(1e-6, onsetWidth)));
        double shoreFade = 1.0 - smooth(clamp01((edge - shoreFadeStart)
                / Math.max(1e-6, shelfEnd - shoreFadeStart)));
        double fade = onsetFade * shoreFade;
        if (fade <= 1e-4) return 0.0;
        // Perlin ∈[−1,1] → 归一化到 [0,1]（与旧 Ridge 形态同值域，保持「正凸起」语义）
        double n = (MorphNoiseEval.precise(detailNoise, x, z) + 1.0) * 0.5;
        return n * OCEAN_DETAIL_AMP * fade;
    }

    /** 深海/浅海噪声（edge 用）。 */
    private MorphNoise.Node cliffNoise;
    private MorphNoise.Node detailNoise;
    private MorphNoise.Node shallowNode;
    /** 是否启用"三段海岸 + cliffFactor + 水下细节"。false ⇒ 走参考原样的两层线性插值。 */
    private boolean coastalDetail = false;
    /** 是否启用浅海段形态项（{@link #enableShallowDetail}）。默认关 ⇒ 产出逐位不变。 */
    private boolean shallowDetail = false;

    /** 启用三段海岸 + cliffFactor。{@code seed} 用于派生噪声。 */
    public MorphOceanAssembler enableCoastalDetail(long seed) {
        this.coastalDetail = true;
        int base = (int) (seed ^ (seed >>> 32));
        // cliff 噪声：波长 900wu（一段岸线的尺度），展宽到 [0,1]
        MorphNoise.Node cRaw = MorphNoise.Perlin.ofScale(base + 5150, 900f, 3);
        this.cliffNoise = new MorphNoise.Mapped(
                new MorphNoise.Clamped(cRaw, 0.30f, 0.70f), 0.30f, 0.70f, 0f, 1f);
        // 水下细节噪声：波长 420wu。
        // ★★ 2026-11-18 修「点状虚线折痕」（用户放大图圈出，两轮未消）：
        //   旧形态 PerlinRidge = 1−|Perlin| —— **折叠类算子**（铁律 6 禁用），
        //   其折痕等值线<b>成对出现</b>、沿等值线分布；× OCEAN_DETAIL_AMP(4 格)
        //   × fade(覆盖 edge 0.1~0.27 = 洋中脊翼部) × hillshade ×12
        //   ⇒ 俯视图上洋中脊翼部周围的「成对点状虚线」。
        //   改为普通 Perlin（C^∞，无折叠），归一化到 [0,1] 保持「正凸起」语义；
        //   幅度与波长不变——海底细节纹理保留，折痕消除。
        this.detailNoise = MorphNoise.Perlin.ofScale(base + 6260, 420f, 2);
        return this;
    }

    // ==================== 浅海段形态项（2026-11-01） ====================
    //
    // 动机：三段海岸里，深海段有 hills↔canyons 形态、岸段有 cliffFactor + 宽度渐变，
    // 只有浅海段 [cpShelf, cpShore] 是"lerp(−7, 0, smooth(t))"纯斜面，且 oceanDetail
    // 在这段精确为 0（shoreFade 在 edge ≥ shelfEnd 时恒 0）⇒ 视觉上是一张光滑的坡。
    //
    // ★ 为什么用"乘法调制"而不是"加法叠加"
    //   加法 h += A·g(t) 有两个结构性麻烦：
    //     ① t 小处会把 h 压到 −7 以下，若压破 −9 格，sea() 的浅海阈值对齐就被破坏；
    //     ② 端点要额外证明一阶连续，且 A 必须小于 min_t smooth(t)/g(t) 才能不越界
    //        （实测该比值最小 0.131 ⇒ A 只能取 0.13，形态项弱到几乎看不见）。
    //   乘法 h = base·(1 + A·n·bump) 没有这两个问题：
    //     · base ≤ 0 且因子 > 0（A<1）⇒ h 与 base **同号** ⇒ 水面占比严格不变；
    //     · h = 0 ⟺ base = 0 ⇒ 岸线位置在数学上不可能移动；
    //     · 端点只需 bump 值 0 ⇒ 高度不变，无需证明导数（下面仍证明，见 C4）。
    //
    // ★ 端点条件（代数恒等式，不是调参得来的）
    //      u        = clamp(t / W, 0, 1)
    //      bump(u)  = 16·u²(1−u)²          峰值 1.0（在 u=0.5）
    //   ⇒ bump(0)=bump(1)=0 且 bump'(0)=bump'(1)=0
    //   ⇒ 在 cpShelf、cpShore 两处高度值与一阶导都不变（AGENTS.md 硬约束 ④ 平滑渐隐）。
    //   注意首版直接用 t²(1−t)² **未归一化**（峰值仅 0.0625）⇒ 门禁实测最大改动只有
    //   0.062 格，等于没加；归一化后峰值 1.0，实际改动进入可见量级。
    //
    // ★ W：形态只占带宽前段，后段回落到 0（关键）
    //   浅海带右端 (t→1) 紧接岸段，岸段从 0 格起升。若形态一直延伸到 t=1，就会在
    //   **海滩**（玩家最易看到处）出现起伏，并与岸段 cliffFactor 叠加成读不懂的台阶。
    //   让窗在 t = W 前收完、之后恒 0，形态只出现在陆架中段，岸线一带完全干净。
    //
    // ★ 振幅量纲：A 无量纲，实际改动 = base·A（base 是当时的本地深度，最大 7 格）。
    //   实测带内水深中位 −2.88 格、带链宽 103 块（P10 267 / P90 56，ShallowShelfProbe）。

    /**
     * 浅海形态调制振幅（无量纲 0..1）。
     *
     * <p>{@code 0.22} 由<b>阈值对齐</b>反推，不是拍的：带内最深 base = −7 格，
     * 调制因子最坏 {@code 1 + A ⇒ 1.22}，故最深处 ≤ {@code 7 × 1.22 = 8.54 格}，
     * 仍浅于 {@code sea()} 的浅海阈值 −9 格 ⇒ 不会漏判成深海。
     * 若取 0.30，最深处达 9.1 格 &gt; 9 ⇒ 会出现 DEEP_OCEAN 误判。</p>
     */
    static final double SHALLOW_DETAIL_AMP = 0.22;
    /**
     * 浅海形态噪声尺度（块）。
     *
     * <p>{@code 260} 取实测带链宽 P90(56)~P10(267) 的<b>上半段</b>：只让最长的那批岸段
     * 内部出现 2~3 个起伏。取更小（如 120）会在窄带里挤进高频细节、读作"噪声贴图"；
     * 取更大（如 500）则整段带只有半个起伏、等于没加。</p>
     */
    static final float SHALLOW_DETAIL_SCALE = 260f;

    /** 形态窗占带宽的比例；之后恒 0，保证海滩一带干净。 */
    static final double SHALLOW_W = 0.78;

    /**
     * 启用浅海段形态项。<b>必须显式调用</b>；不调用时 {@link #shallowDetail} 为 0 贡献。
     *
     * <h3>为什么要把噪声展宽到 [0,1] 再取 [−1,1]</h3>
     * <p>首版直接 {@code perlin*2−1}：{@code MorphNoise.Perlin} 是多倍频<b>归一化和</b>，
     * 实测输出 P0=0.045 / P10=0.352 / 中位 0.500 / P90=0.649 / P100=0.929。</p>
     * <p>若直接用 {@code 2v−1}，绝大部分像素落在 ±0.3 以内，只有极少数接近 ±1
     * ⇒ 门禁量到 {@code max |ΔY| = 0.889 格，但 P99 = 0.382、中位仅 0.050 格}，
     * 画面上一回事都没有。这是"算子看起来在算、实际什么都没做"的典型陷阱。</p>
     *
     * <h3>★ 必须用 {@link MorphNoise.Clamped} 包一层</h3>
     * <p>{@code MorphNoise.Mapped} <b>不做 clamp</b>：窗口外的值会线性外推。
     * 首版只写了 {@code Mapped}（漏了 {@code Clamped}），窗宽 0.12 时实测把噪声放大到
     * ±7 倍，带内最深被拉到 {@code −12.77 格}（穿破 {@code sea()} 的深海阈值 −9 格）。
     * {@link #cliffFactor} 用的是 {@code Clamped} + {@code Mapped} 同一组合，此处照抄。</p>
     *
     * <h3>窗口取 [0.34, 0.66]</h3>
     * <p>对准实测分布：{@code a = (v−0.34)/0.32} ⇒ 中位落到 0.5、P10 落到 0.0375、
     * P90 落到 0.966，即<b>中间 80% 的像素铺满整个 [0,1]</b>，只有两端各 ~10% 轻微饱和。
     * 取更窄（如 0.44~0.56）会大面积饱和成"二值噪声"、读作梯田；
     * 取更宽（如 0.25~0.75）则中间 80% 只用掉 30% 值域，等于没放大。</p>
     *
     * <p>{@code seed} 与 {@link #enableCoastalDetail} 同源，但派生偏移不同，两者不共享噪声。</p>
     */
    public MorphOceanAssembler enableShallowDetail(long seed) {
        this.shallowDetail = true;
        int base = (int) (seed ^ (seed >>> 32));
        MorphNoise.Node raw = MorphNoise.Perlin.ofScale(base + 7310, SHALLOW_DETAIL_SCALE, 3);
        this.shallowNode = new MorphNoise.Mapped(
                new MorphNoise.Clamped(raw, SHALLOW_NORM_LO, SHALLOW_NORM_HI),
                SHALLOW_NORM_LO, SHALLOW_NORM_HI, 0f, 1f);
        return this;
    }

    /** 噪声展宽窗口（作用在 {@code Perlin} 的原始 [0,1] 输出上）；对准实测 P10/P90。 */
    static final float SHALLOW_NORM_LO = 0.34f;
    static final float SHALLOW_NORM_HI = 0.66f;

    /**
     * 浅海段形态调制（<b>格</b>）：返回要加到 base 高度上的量。
     *
     * <p>在带外（{@code edge ∉ [cpShelf, cpShore]}）以及 {@code t ≥ W} 处恒返回 0，
     * 故不改变深海段、岸段与海滩带。</p>
     *
     * @param base 该点的浅海段基准高度（{@code ≤ 0}），由调用方已经算好
     */
    /** ⚠️ 已退出生产路径（2026-11-19 博客范式 v2：浅海段已删除）。 */
    @Deprecated
    private double shallowDetail(double t, double base, double x, double z) {
        if (!shallowDetail || shallowNode == null) return 0.0;
        double bump = shallowBump(t);
        if (bump <= 0.0) return 0.0;
        double n = MorphNoiseEval.precise(shallowNode, x, z) * 2.0 - 1.0;   // [0,1] → [−1,1]
        return base * SHALLOW_DETAIL_AMP * n * bump;
    }

    /** 形态窗：{@code 16·u²(1−u)²}，峰值 1.0，两端值与一阶导都为 0。 */
    static double shallowBump(double t) {
        double u = t / SHALLOW_W;
        if (u <= 0.0 || u >= 1.0) return 0.0;
        double v = u * (1.0 - u);
        return 16.0 * v * v;
    }



    private static double smooth(double t) {
        double c = t < 0 ? 0 : (t > 1 ? 1 : t);
        return c * c * (3 - 2 * c);
    }

    private static double clamp01(double v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    /** {@code continentEdge = (c + 1) / 2}。 */
    private double continentEdge(double x, double z) {
        double c = edgeSource.sample(x, z);
        return (c + 1.0) * 0.5;
    }

    /** 深海段高度（保留参考原样，供 edge < shelfEnd 使用）。 */
    private double oceanBlocks(double edge, double x, double z) {
        CrustAnchors anchors = crustAnchors(x, z);
        double shallow = anchors.shallowBlocks();
        double coast = 0.0;
        if (edge < CP_DEEP_OCEAN) return anchors.deepBlocks();
        if (edge > cpAnchor()) return coast;
        if (edge < CP_SHALLOW_OCEAN) {
            double a = hermite((edge - CP_DEEP_OCEAN) / (CP_SHALLOW_OCEAN - CP_DEEP_OCEAN));
            return lerp(anchors.deepBlocks(), shallow, a);
        }
        double a = hermite((edge - CP_SHALLOW_OCEAN) / Math.max(1e-6, cpAnchor() - CP_SHALLOW_OCEAN));
        return lerp(shallow, coast, a);
    }

    /**
     * 陆缘剖面绑定求值（每点一次）：null = 旧 Perlin 深海路径。
     *
     * <p>绑定里包含<b>主动陆缘削减</b>（浅水锚被压深）——见
     * {@code MorphTerrainSampler} 的绑定构造与沙箱标定。</p>
     */
    private CrustAnchors crustAnchors(double x, double z) {
        if (crustProfile == null) {
            double deep = MorphNoiseEval.precise(deepOcean, x, z);
            return new CrustAnchors(Math.min(deep, shallowBlocks()), shallowBlocks());
        }
        return crustProfile.at(x, z);
    }

    /** 陆地段高度（e）。 */
    private double landE(double x, double z) {
        return land.applyAsDouble(x, z);
    }

    /**
     * 岸段剖面与陆地层之间的<b>交接带宽度</b>（以 edge 为单位）。
     *
     * <h3>为什么必须有</h3>
     * <p>原实现在 {@code edge = cpAnchor} 处硬切：{@code edge < cpAnchor} 走岸段剖面、
     * {@code edge >= cpAnchor} 直接返回 {@code landB}。两侧在分界线上<b>数值相等</b>
     * （剖面末端就是 {@code landB}），但<b>一阶导数不相等</b>（剖面末端斜率 ≈ 0，
     * 陆地层有非零斜率）⇒ 沿 {@code edge = cpAnchor} 等值线会出现一条折痕。
     * 这正是用户 2026-10-30 圈出来的"段落感"。</p>
     *
     * <h3>做法</h3>
     * <p>在 {@code [cpAnchor − HANDOFF, cpAnchor]} 内把岸段剖面平滑过渡到陆地层高度：
     * {@code h = lerp(shore, landB, smoothstep(t))}。因为岸段末端本身已经收敛到 {@code landB}，
     * 这条过渡只是把"斜率接管"提前一段，视觉上是岸坡末尾缓一下再进内陆。</p>
     */
    private static final float COAST_HANDOFF = 0.012f;

    /**
     * 完整世界高度（格）。
     *
     * <p>海侧走海床剖面（深海 → 浅海 → 岸段），岸段在 {@code edge ≥ cpShore + w} 之后
     * 自然等于 {@code landB}（{@code t} 被 clamp 到 1），<b>不需要任何回填坡或交接带</b>。</p>
     *
     * <h3>2026-10-30：中间试过的"封顶 + 回填 + 交接带"已全部删除</h3>
     * <p>那些方案都有两个高度来源（岸段 + 回填）在拼接，只要两处对"岸段在哪结束"的
     * 理解差一个像素，就会在拼接处产生尖峰（实测 P99 梯度 29、峰顶被顶到 299 格）。
     * 现在只有一个来源：{@link #shoreShape}。</p>
     */
    public double heightBlocks(double x, double z) {
        double edge = continentEdge(x, z);
        if (unifiedHeight != null) {
            double e = unifiedHeight.applyAsDouble(x, z);
            return e * (e >= 0 ? BLOCKS_PER_E_LAND : BLOCKS_PER_E_SEA);
        }
        double landB = landE(x, z) * BLOCKS_PER_E_LAND;

        if (!coastalDetail) {
            // 参考原样：ContinentLerper2(oceans, land, 0.25, 0.502) 的线性插值
            if (edge < CP_SHALLOW_OCEAN) return oceanBlocks(edge, x, z);
            if (edge > CP_INLAND) return landB;
            double a = (edge - CP_SHALLOW_OCEAN) / (CP_INLAND - CP_SHALLOW_OCEAN);
            return lerp(oceanBlocks(edge, x, z), landB, a);
        }
        return coastalProfile(edge, x, z);
    }

    /** 完整世界 e（供 HeightCurve 用；海侧按 127 格/e、陆侧 236 格/e 反算）。 */
    public double e(double x, double z) {
        if (unifiedHeight != null) {
            return unifiedHeight.applyAsDouble(x, z);
        }
        double blocks = heightBlocks(x, z);
        return blocks >= 0 ? blocks / BLOCKS_PER_E_LAND : blocks / BLOCKS_PER_E_SEA;
    }


    static double composeUnifiedE(double base, double landWeight,
                                  double landLocal, double oceanLocal) {
        double landMix = clamp01(landWeight);
        return base + landMix * landLocal + (1.0 - landMix) * oceanLocal;
    }

    private static double smoothstep01(double t) {
        double c = clamp01(t);
        return c * c * (3.0 - 2.0 * c);
    }

    /**
     * 分段类型（类型图着色）。
     *
     * <h3>2026-10-29 修正：改读<b>高度</b>而非固定 edge 阈值</h3>
     * <p>原来按 {@code edge < CP_SHELF / CP_SHORE / CP_COAST} 分类。但三段海岸重锚后
     * 岸线位置会随 {@code landB}（陆地基准高度）变化 —— 固定阈值与地形脱节，
     * 类型图上蓝色的位置和地形里的水面位置对不上（实测已出现：三臂蓝色区大小不同但位置相同）。</p>
     *
     * <p>改为<b>读实际高度</b>：与 {@code HeightCurve} 的海平面判据同源，
     * 从定义上不可能矛盾。阈值直接用格数：
     * <ul>
     *   <li>{@code blocks >= 0} → 陆地</li>
     *   <li>{@code blocks >= -BEACH_DEPTH_BLOCKS(2)} → 海岸（浅水 + 出水沙滩带）</li>
     *   <li>{@code blocks >= -SHALLOW_DEPTH_BLOCKS(20)} → 浅海（大陆架）</li>
     *   <li>更深 → 深海</li>
     * </ul>
     */
    public Sea sea(double x, double z) {
        double blocks = heightBlocks(x, z);
        if (blocks >= 0) return Sea.LAND;
        if (blocks >= -BEACH_DEPTH_BLOCKS) return Sea.COAST;
        if (blocks >= -SHALLOW_DEPTH_BLOCKS) return Sea.SHALLOW_OCEAN;
        return Sea.DEEP_OCEAN;
    }

    /** 分类阈值（格，负值 = 水面以下深度）。 */
    private static final double BEACH_DEPTH_BLOCKS = 2.0;
    /**
     * 浅海（大陆架）的最大深度。
     *
     * <p>与 {@code CP_SHELF=0.20} 标定配套：那里浅海高度是 {@code shallowBlocks()} = −7 格。
     * 取 9 格让 {@code sea()} 的分类与高度剖面一致（分类读高度，所以阈值必须与剖面
     * 在该层能达到的最深处对齐，否则会漏判）。</p>
     */
    private static final double SHALLOW_DEPTH_BLOCKS = 9.0;

    private static double hermite(double t) {
        double c = t < 0 ? 0 : (t > 1 ? 1 : t);
        return c * c * (3 - 2 * c);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
