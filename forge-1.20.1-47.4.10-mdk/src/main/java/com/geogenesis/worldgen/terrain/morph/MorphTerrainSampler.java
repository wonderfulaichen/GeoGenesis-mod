package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.ContinentField;
import com.geogenesis.worldgen.terrain.CrustField;
import com.geogenesis.worldgen.terrain.CrustPropertyField;
import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.OceanFeatures;
import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainScale;
import com.geogenesis.worldgen.terrain.UnifiedBaseField;

/**
 * <b>morph 地形的唯一入口</b>：{@code sampleE(wuX, wuZ)} 给出 e，{@code height} 给出世界 Y。
 *
 * <h3>用法</h3>
 * <pre>
 *   TerrainParams params = ...;                       // 复用项目现有的参数记录
 *   MorphTerrainSampler s = new MorphTerrainSampler(seed, params, HeightProfile.v2());
 *   double e = s.sampleE(wuX, wuZ);                   // e ∈ [−1, +1]，0 = 海平面
 *   double y = s.height(wuX, wuZ);                    // = curve.heightFromE(sampleE(wuX, wuZ))
 * </pre>
 *
 * <h3>★ 坐标单位是 <b>wu</b>，不是块</h3>
 * <p>两个方法的入参都是<b>世界单位（wu）</b>，与 {@link ContinentField#sample} 同一口径。
 * 本项目把"块 → wu"的除法收在门面层（{@code GeoGenesisTerrain.toWu}：{@code block / horizontalScale}，
 * {@code HS=1} 时恒等），本类<b>不</b>做这个换算，也不知道 {@code horizontalScale} 是多少。
 * 调用方必须<b>先</b>换算再进来 —— 直接把块坐标传进来不会报错，只会让地形整体缩小
 * {@code horizontalScale} 倍，而且看起来仍然"像正常地形"。</p>
 *
 * <h3>★ {@code height} 不做额外换算</h3>
 * <p>{@code height(x,z)} <b>就是</b> {@code HeightCurve.heightFromE(sampleE(x,z))}：
 * 曲线由本类持有（{@code params} + {@code minY/maxY} 构造），调用方不需要（也不应该）
 * 再乘一次 {@code verticalScale}、再加一次 {@code seaLevel}。重复换算会让地形整体错位，
 * 而且错得很"像"正常地形，很难发现。</p>
 *
 * <h3>★ 一条链（与正典图同源）</h3>
 * <pre>
 *   ContinentField.seed(seed)                  ← 大陆性 c ∈ [−1,1]
 *   MorphCatalog(seed)                          ← 18 条目的族种子 = seed + 固定偏移
 *   MorphAssembly.of(seed)                      ← 分区 / 45 票槽 / 山形遮罩 / 台地覆盖
 *   MorphLandField(catalog, assembly, scale)    ← 陆地 morph 场（tile 局部 Voronoi 几何）
 *   V2BaseProvider(crust + 构造布局)  ← 整体层（legacy 平台模型已删除）
 *   MorphOceanAssembler(this::sampleE, HeightCurve 块高)
 *   HeightCurve(params, profile)
 * </pre>
 * <p>2026-12-23 退役的 {@code enableCoastalDetail} 海岸模板与旧三段剖面已删除；
 * 当前生产高度走 V2 统一基底 + Morph 局部层，海岸线由最终高度过零决定。</p>
 *
 * <h3>★ 海岸线位置<b>不是</b> {@code c = 0}</h3>
 * <p>{@code c = 0} 只是大陆场的零点，<b>不等于</b>实际海岸线；海陆权重由 V2 基底高度
 * 经 smoothstep 派生。要判"这里是不是海"，请读 {@link #sea}（它读<b>实际高度</b>）；
 * 粗分陆地/海洋时 {@code sampleE > 0} 才是权威判据。</p>
 *
 * <h3>★ 线程模型</h3>
 * <p>{@link MorphLandField} 内部有 tile LRU 与 last-point 缓存，全部由实例监视器保护，
 * 并发调用者<b>互相阻塞（互斥）</b>。{@link ContinentField} 与
 * {@link MorphOceanAssembler} 的噪声节点是纯函数，可安全并发读。
 * <b>本类不提供取消 API</b>：无法中断进行中的 tile 构建。</p>
 *
 * <h3>★ 未证事项（必须知道）</h3>
 * <ul>
 *   <li>world 折线来自反 warp 牛顿解，残差小<b>不证明</b> {@code (x,z)↦(u,v)} 是单射
 *       ⇒ 世界几何是<b>近似</b>，"无限世界"未被证明正确。</li>
 *   <li>本类只做地形 <b>e/Y</b>：不含洞穴、矿脉、含水层、群系、装饰、结构与水文。
 *       把它接进 {@code CellGenerator} 之前，那些系统都还悬空。</li>
 * </ul>
 */
public final class MorphTerrainSampler {

    /** 陆地场默认区域尺度（wu；默认 1200 wu = 2400 blocks），与参考预设 {@code terrainRegionSize} 同值。 */
    static final float REGION_SCALE = 1200f;

    private final long seed;
    /** 地形参数（morph 侧海岸控制点不读 {@code continentBias}）。 */
    private final TerrainParams params;
    private final MorphCatalog catalog;
    private final MorphAssembly assembly;
    private final MorphLandField land;
    private final ContinentField continent;
    private final UnifiedBaseField unifiedBase;
    /**
     * V2 模式的物性/年龄从活跃 V2 链派生（陆壳占比取 V2 实际 crust，
     * age 由 {@link CrustField#ageProxy01} 对 V2 扭曲构造样本求值），不再读 legacy
     * {@link CrustPropertyField} 的独立 ageFbm。<b>默认开</b>；
     * {@code -Dgeogenesis.v2CrustProperties=false} 保留 legacy 物性回退臂。
     */
    private static final boolean V2_CRUST_PROPERTIES =
            !"false".equals(System.getProperty("geogenesis.v2CrustProperties"));

    public static boolean v2CrustPropertiesEnabled() { return V2_CRUST_PROPERTIES; }

    /**
     * V2 模式的岩性/地层/侵蚀硬度构造采样是否跟随 V2 域扭曲板界（与高度/地壳同源）。
     * <b>默认开</b>；{@code -Dgeogenesis.v2RockTectonic=false} 保留未扭曲原始采样回退臂。
     */
    private static final boolean V2_ROCK_WARPED_TECTONIC =
            !"false".equals(System.getProperty("geogenesis.v2RockTectonic"));

    public static boolean v2RockTectonicEnabled() { return V2_ROCK_WARPED_TECTONIC; }

    /**
     * V2 模式的洋壳岩序/层厚是否按 V2 年龄派生（年轻洋脊玄武岩 vs 老洋壳沉积盖层）。
     * <b>默认开</b>；{@code -Dgeogenesis.v2RockSequence=false} 保留纯 btype 选岩序回退臂。
     */
    private static final boolean V2_ROCK_SEQUENCE =
            !"false".equals(System.getProperty("geogenesis.v2RockSequence"));

    public static boolean v2RockSequenceEnabled() { return V2_ROCK_SEQUENCE; }

    /**
     * V2 整体层（基底 + 陆壳占比），生产唯一实现。
     */
    private final V2BaseProvider baseProvider;
    private final TectonicField tectonic;
    private final MorphOceanAssembler ocean;
    private final HeightProfile profile;
    private final HeightCurve curve;
    /** 当前 profile 的 V2 海床下限（e），由 TerrainScale.v2OceanFloorE 派生。 */
    private final double v2OceanFloorE;
    /**
     * ★ 阶段六（2026-11-17）：火山/熔岩台地特征（陆侧）。几何代码本就完整，
     * 此前只是缺接线（2026-11-06 重构 CellGenerator 时丢失）。
     */
    /** ★ 阶段六：海山 / 洋中脊 / 弧沟特征（洋侧）。 */
    private final OceanFeatures oceanFeatures;

    /**
     * ★ 构造特征开关（唯一读取点）——{@code true}（默认）时海山/洋中脊
     * （{@link OceanFeatures}）与火山（{@code MorphAssembly} 引用本常量）参与合成；
     * false = 两者全关，逐位复现开火前的基准。
     *
     * <p>开关四铁律自查：① {@code geogenesis.tectonicFeatures} 全仓仅此处读取
     * （MorphAssembly 为保持「同一属性同一值」，直接引用本常量，不重复读取）；
     * 默认开（{@code !"false".equals} 惯用法）；② 单属性单语义（构造特征层整体
     * 开关，海侧/陆侧两类特征一起进出）；③ 本注释与代码同源；
     * ④ 产出变更已升 CACHE_SCHEMA_VERSION（当前 137）。</p>
     */
    static final boolean TECTONIC_FEATURES =
            !"false".equals(System.getProperty("geogenesis.tectonicFeatures"));

    /**
     * 海床守护余量（e）：洋侧特征抬升的软上限 = {@code −eLand − SEABED_MARGIN}。
     *
     * <p>基线教训（{@code build/terrain-upgrade/baseline} 的 CellGenerator 注释）：
     * 不加守护时洋中脊/弧会<b>凭空长出 22/17 座不该有的岛</b>。深海处上限远大于
     * 特征幅度 ⇒ 完全不生效（形态不变），只在 {@code eLand≈0} 的矛盾点压缩。</p>
     */
    private static final double SEABED_MARGIN = TerrainScale.SEABED_MARGIN_E;
    /**
     * Morph 局部形态的参考高度（e）：把类型层给出的<b>绝对</b>陆地高度换成
     * <b>相对基准的局部增量</b>。取 {@code GROUND_E}（共享地面的 e 值）而不是 0.5：
     * 类型场自己的低地 ≈ 0.02e，因此“平地”增量为 0，山地才是正增量、洼地才是负增量，
     * 不会再出现整块陆地被基准平移压低的现象。
     */
    static final double MORPH_LOCAL_CENTER_E = MorphScale.GROUND_E;
    /**
     * 局部形态幅度（e 单位）。
     *
     * <p>取 0.55：基底（壳浮力 + H0）在陆地上已贡献中位 ≈0.25e（约 59 格），
     * 若 Morph 再全量叠加（1.0），陆地整体被推到 0.38e（≈89 格）——
     * 同窗实测"低于 40 格的平原只占 11%，而阶段二占 62%"，整块大陆读作高原。
     * 0.55 让 Morph 只贡献约 20 格起伏：基底提供大陆台阶，类型层提供
     * 平原/丘陵/山地的层次对比，两者比例回到阶段二观感。</p>
     */
    static final double MORPH_LOCAL_SCALE = 0.55;
    /** {@code smoothMin} 的软饱和宽度（e），C¹ 避免折痕；数值统一登记在 {@link TerrainScale}。 */
    private static final double SEABED_SOFT_SAT = TerrainScale.SEABED_SOFT_SAT_E;
    /** V2 输出侧 {@code max(0,·)} 的软正部膝宽（e 单位）；数值统一登记在 {@link TerrainScale}。 */
    private static final double E_SOFT_KNEE = TerrainScale.E_SOFT_KNEE_E;

    /**
     * 主动陆缘因子 0~1：会聚（conv 正侧）× 离边界近（distRaw 衰减）。
     *
     * <p>对照沙箱标定（audit 第十轮）：MARGIN_SCALE=90wu（≈640km，
     * "离会聚边界一个陆壳宽度"）——曾取 260wu 覆盖大半个大陆 ⇒ 陆架全被削。</p>
     *
     * <p>★ 2026-11-19（选项二）：门控 stress→conv（边界汇聚度）——
     * 旧 stress 的种子偶极子瓣会把「主动陆缘削减」落到瓣上而非真实汇聚边界。</p>
     */
    static double marginFactor(TectonicField.Sample ts) {
        double gate = smoothstep(0.25, 0.85, ts.conv());
        double decay = Math.exp(-(ts.distRaw() * ts.distRaw()) / (90.0 * 90.0));
        return gate * decay;
    }

    /** Hermite smoothstep（本地副本，与 CrustField/LithoPhysical 同式）。 */
    private static double smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * V2 站点软份额（默认开）：在稳定站点上把构造布局连续转成类型质量迁移。
     *
     * <p>置 {@code -Dgeogenesis.v2SiteShares=false} 只保留票槽原始条目（one-hot），
     * 用于 A/B 基线。旧的「整格硬换条目」「逐点偏置」「全局增益」已按
     * 2026-12-06 第五次纠正移除（见 PARAMETERS-V2.md §5.12）。</p>
     */
    private static final boolean V2_SITE_SHARES =
            !"false".equals(System.getProperty("geogenesis.v2SiteShares"));

    /**
     * @param seed  世界种子
     * @param params 地形参数（由 {@code GeoGenesisConfig.buildParams()} 或
     *               {@link TerrainParams#defaults()} 提供；本类不读配置、不持有静态状态）
     * @param minY  世界最小 Y（仅用于 {@code height} 的映射）
     * @param maxY  世界最大 Y（同上）
     */
    public MorphTerrainSampler(long seed, TerrainParams params, int minY, int maxY) {
        this(seed, params, HeightProfile.range(minY, maxY, params.seaLevel()), REGION_SCALE);
    }

    public MorphTerrainSampler(long seed, TerrainParams params, HeightProfile profile) {
        this(seed, params, profile, REGION_SCALE);
    }

    public MorphTerrainSampler(long seed, TerrainParams params, HeightProfile profile, float regionScale) {
        if (params == null) throw new IllegalArgumentException("params is required");
        if (profile == null) throw new IllegalArgumentException("height profile is required");
        if (!(regionScale > 0) || !Float.isFinite(regionScale)) {
            throw new IllegalArgumentException("region scale must be finite and > 0: " + regionScale);
        }
        this.seed = seed;
        this.params = params;
        this.profile = profile;
        this.v2OceanFloorE = TerrainScale.v2OceanFloorE(profile);

        this.catalog = new MorphCatalog(seed);
        this.assembly = MorphAssembly.of(seed);
        this.continent = new ContinentField(params);
        this.continent.seed(seed);
        this.unifiedBase = new UnifiedBaseField(seed, params);
        this.tectonic = new TectonicField(seed, params,
                TectonicField.Parameters.v2ReferenceParameters());
        this.baseProvider = V2BaseProvider.create(seed, params.horizontalScale(), this.tectonic, profile);
        this.land = new MorphLandField(catalog, assembly, regionScale,
                new MorphKernel(MorphLandRecipe.all(catalog), catalog.seed(),
                        true, false, true), null);
        // 覆盖层 alpha 用 C¹ 窗口 —— 线性 alpha 在 select = blendLow/blendHigh 等值线上有斜率突变。
        this.land.setSmoothOverlay(true);
        this.land.setVolcanoLandProbe((x, z) -> baseProvider.sample(x, z, null).baseE());
        if (V2_SITE_SHARES) {
            // 站点级软份额 —— 构造只定「类型放在哪里」。
            this.land.setSiteWeightsSelector(new V2SiteTypeSelector(baseProvider,
                    V2SiteTypeSelector.SITE_REACH_FRACTION * regionScale
                            * params.horizontalScale()));
        }
        if (TECTONIC_FEATURES) {
            this.oceanFeatures = new OceanFeatures();
            this.oceanFeatures.seed(seed);
            this.oceanFeatures.setSeamountDepthChecker((x, z) -> {
                BaseTerrainProvider.Sample v2Sample = baseProvider.sample(x, z, null);
                TectonicField.Sample ts = baseProvider.oceanTectonics(x, z);
                double age = V2_CRUST_PROPERTIES
                        ? CrustField.ageProxy01(ts)
                        : unifiedBase.crustProperties(x, z).age01();
                // 与海洋局部层同一口径：扭曲板界 + V2 米→e 特征幅度。
                return v2Sample.baseE() + CrustField.oceanLocalDeltaV2(
                        ts, age,
                        smoothstep(TerrainScale.LAND_WEIGHT_LO_E, TerrainScale.LAND_WEIGHT_HI_E, v2Sample.baseE()),
                        v2Sample.baseE(), x, z, seed, v2OceanFloorE);
            });
            // 弧带只保留水下剖面；弧岛/热点岛由陆块尺寸类产生。
            this.oceanFeatures.setV2Landmarks(true);
        } else {
            this.oceanFeatures = null;
        }
        this.curve = new HeightCurve(params, profile);
        this.ocean = new MorphOceanAssembler(this::sampleE,
                e -> this.curve.heightFromE(e) - this.curve.seaLevelY());
    }

    /**
     * 可指定区域尺度的构造器：尺度越小 ⇒ Voronoi 类型格越密、地貌斑块越碎。
     *
     * @param regionScale 区域尺度（wu），必须 &gt; 0
     */
    public MorphTerrainSampler(long seed, TerrainParams params, int minY, int maxY, float regionScale) {
        this(seed, params, HeightProfile.range(minY, maxY, params.seaLevel()), regionScale);
    }

    public UnifiedBaseField.Sample unifiedBase(double x, double z) {
        return unifiedBase.sample(x, z);
    }

    /**
     * 当前模式生产实际使用的壳物性：V2 且物性来源开启时返回与地形一致派生的
     * {@code fromAge}，否则返回 legacy {@link CrustPropertyField}。
     */
    public CrustPropertyField.Sample crustProperties(double x, double z) {
        if (V2_CRUST_PROPERTIES) {
            double continental01 = baseProvider.sample(x, z, null).continental01();
            double age01 = CrustField.ageProxy01(baseProvider.oceanTectonics(x, z));
            return CrustPropertyField.fromAge(continental01, age01);
        }
        return unifiedBase.crustProperties(x, z);
    }

    /**
     * 生产共享的构造骨架（只读）：高度侧与岩性/地层侧必须用<b>同一实例</b>，
     * 避免两份 TectonicField 各自维护 cellConst/窗口缓存、以及参数口径分叉。
     */
    public TectonicField tectonicField() {
        return tectonic;
    }

    /**
     * 生产用构造采样（统一入口）：V2 模式取与高度/地壳同源的 V2 域扭曲板界采样
     * （{@link V2BaseProvider#oceanTectonics}），非 V2 维持未扭曲的 {@link TectonicField#sample}。
     * 岩性/地层/侵蚀硬度必须走这里，否则岩性带会沿未扭曲的直线 Voronoi 边界分布。
     */
    public TectonicField.Sample productionTectonicSample(double x, double z) {
        return V2_ROCK_WARPED_TECTONIC
                ? baseProvider.oceanTectonics(x, z)
                : tectonic.sample(x, z);
    }

    // ============================================================ 主查询
    /**
     * 世界点的高度场值 {@code e ∈ [−1, +1]}（0 = 海平面，负 = 水下）。
     *
     * <p><b>入参单位 = wu</b>（与 {@link ContinentField#sample} 同一口径），<b>不是块</b>。
     * 块 → wu 的除法在门面层（{@code GeoGenesisTerrain.toWu}），必须在<b>调用本方法之前</b>
     * 完成 —— 本类不知道 {@code horizontalScale}，也不该知道。</p>
     *
     * <p>⚠ {@code e > 0} 才是"陆地"的权威判据。{@code c = 0} <b>不是</b>海岸线：
     * 阶段三起高度走统一基底（{@code UnifiedBaseField}：连续壳物性 + H0）加局部形态，
     * 水面由最终 {@code e} 穿越 0 的位置决定，不由任何 {@code c}/壳值阈值划定
     * （见 [ADR-001]；旧 "edge=(c+1)/2 → 三段剖面" 描述已随 schema160 退役）。</p>
     */
    public double sampleE(double wuX, double wuZ) {
        return terrainSample(wuX, wuZ).e();
    }

    public TerrainComponents terrainComponents(double wuX, double wuZ) {
        TerrainSample sample = terrainSample(wuX, wuZ);
        UnifiedBaseField.Sample base = sample.base();
        // 诊断口径：补全 background/crust 分量（仅诊断读取）；物性保留生产路径实际使用的 properties。
        UnifiedBaseField.Sample full = unifiedBase.sample(wuX, wuZ);
        base = new UnifiedBaseField.Sample(base.properties(), full.backgroundE(), full.crustE(),
                base.eBase());
        return new TerrainComponents(base, sample.landWeight(), sample.landLocalE(),
                sample.crustOceanLocalE(), sample.oceanFeatureE(), sample.features(), sample.e(),
                sample.diagGate(), sample.diagMappedE(), sample.diagMappedWithTrendE(),
                sample.diagBudget());
    }

    /**
     * 诊断只读：该点 {@link V2TypeHeightRange} 的 MIN_SPAN 硬钳制余量
     * （{@code {oro,col,rift,minMargin,clampedCount,activeCount}}）。仅 {@code diagnostics/**} 调用。
     */
    public double[] debugTypeRangeState(double wuX, double wuZ) {
        UnifiedBaseField.Sample base = unifiedBase.sample(wuX, wuZ);
        BaseTerrainProvider.Sample overridden = baseProvider.sample(wuX, wuZ, base);
        return V2TypeHeightRange.debugMinSpan(land.entryWeightsAt(wuX, wuZ),
                overridden.layout());
    }

    /** 诊断只读：{@link V2TypeHeightRange} 映射中间量（见其 {@code debugComponents}）。 */
    public double[] debugTypeMapComponents(double wuX, double wuZ, double h, double[] weights) {
        UnifiedBaseField.Sample base = unifiedBase.sample(wuX, wuZ);
        BaseTerrainProvider.Sample overridden = baseProvider.sample(wuX, wuZ, base);
        return V2TypeHeightRange.debugComponents(h, weights, overridden.layout());
    }

    public record TerrainComponents(UnifiedBaseField.Sample base, double landWeight,
                                    double landLocalE, double crustOceanLocalE,
                                    double oceanFeatureE, OceanFeatures.FeatureResult features,
                                    double finalE,
                                    double morphGate, double mappedE, double mappedWithTrendE,
                                    double budget) { }

    /** 统一高度采样基底阶段：base/override/tectonic/物性/权重/海洋局部增量。 */
    private record BaseStage(UnifiedBaseField.Sample base, BaseTerrainProvider.Sample overridden,
                             TectonicField.Sample ts, CrustPropertyField.Sample properties,
                             double landWeight, double oceanWeight, double crustDelta) { }

    /** 陆侧高度阶段：morphGate + 类型上下限映射后的局部高度与预算。 */
    private record LandStage(double landLocal, double volcanoEdifice, double mappedE,
                             double mappedWithTrendE, double budget, double morphGate) { }

    /** All unified-height components are sampled once and reused by type classification. */
    private TerrainSample terrainSample(double x, double z) {
        BaseStage bs = sampleBaseStage(x, z);
        double featureBaseE = bs.base().eBase() + bs.crustDelta();
        OceanFeatures.FeatureResult features = oceanFeatures == null ? null
                : oceanFeatures.compute(x, z, Math.min(featureBaseE, 0.0), featureBaseE, bs.ts(),
                        Math.max(0.0, tectonic.oceanProfile(bs.ts())));
        MorphLandField.Sample landSample = land.sample(x, z);
        // ★ 2026-12-07（V2）：门控窗放宽到 1.05；生产（非 V2）保持 0.85 原式 ⇒ P1 逐位不变。
        double morphGate = smoothstep(TerrainScale.MORPH_GATE_LO,
                TerrainScale.MORPH_GATE_HI_V2, bs.landWeight());
        LandStage ls = computeLandStage(bs, landSample, morphGate);
        double oceanFeature = features == null ? 0.0 : features.total;
        double emergeAllow = features == null ? 0.0 : features.emerge;
        double oceanLocal = bs.crustDelta() + oceanFeature;
        oceanLocal = guardSeaBed(bs.base().eBase(), bs.landWeight(), ls.landLocal(),
                oceanLocal, emergeAllow);
        double oceanFeatureForType = Math.min(oceanFeature,
                Math.max(0.0, oceanLocal - bs.crustDelta()));
        double e = MorphOceanAssembler.composeUnifiedE(bs.base().eBase(), bs.landWeight(),
                ls.landLocal(), oceanLocal) + ls.volcanoEdifice();
        OceanFeatures.FeatureResult weightedFeatures = scaleFeatures(features, bs.oceanWeight());
        return new TerrainSample(bs.base(), bs.landWeight(), ls.landLocal(),
                bs.crustDelta() * bs.oceanWeight(),
                oceanFeatureForType * bs.oceanWeight(), weightedFeatures, e,
                ls.morphGate(), ls.mappedE(), ls.mappedWithTrendE(), ls.budget());
    }

    /** 采样共享基底、构造场、地壳物性、陆海权重与海洋局部侵蚀增量。 */
    private BaseStage sampleBaseStage(double x, double z) {
        // ★ 2026-12-25 统一高度节点：V2 生产只需要 properties（age/物性）；
        //   V2BaseProvider 完全忽略生产 eBase，旧 BackgroundRelief + CrustField.base
        //   在 V2 路径里是纯丢弃计算 ⇒ 不再采样。诊断 terrainComponents 仍可补齐全量 base。
        UnifiedBaseField.Sample base =
                new UnifiedBaseField.Sample(unifiedBase.crustProperties(x, z), 0.0, 0.0, 0.0);
        // ★ 2026-12-03：整体层替换点（<b>单次采样</b>）。
        //   接口已收敛为一个 sample()：一次拿到「高度」与「陆壳占比」。
        BaseTerrainProvider.Sample overridden = baseProvider.sample(x, z, base);
        if (overridden.baseE() != base.eBase()) {
            base = base.withEBase(overridden.baseE());
        }
        // 海陆局部权重由高度域（base.eBase 相对海平面）派生。
        double landWeight = smoothstep(TerrainScale.LAND_WEIGHT_LO_E,
                TerrainScale.LAND_WEIGHT_HI_E, base.eBase());
        double oceanWeight = 1.0 - landWeight;
        TectonicField.Sample ts = baseProvider.oceanTectonics(x, z);
        CrustPropertyField.Sample properties;
        if (V2_CRUST_PROPERTIES) {
            properties = CrustPropertyField.fromAge(overridden.continental01(),
                    CrustField.ageProxy01(ts));
            base = new UnifiedBaseField.Sample(properties, base.backgroundE(), base.crustE(), base.eBase());
        } else {
            properties = base.properties();
        }
        // V2 专用海洋局部层 + 同源扭曲采样。
        double crustDelta = CrustField.oceanLocalDeltaV2(ts, properties.age01(), landWeight,
                base.eBase(), x, z, seed, v2OceanFloorE);
        return new BaseStage(base, overridden, ts, properties, landWeight, oceanWeight,
                crustDelta);
    }

    /**
     * 陆侧局部高度：类型高度按共享基准做差转增量，再叠加构造趋势与类型上下限映射。
     *
     * <p>v2 模式用 {@link V2TypeHeightRange} 做保序映射（各类型自己的 [min,max]），
     * 生产分支保持旧口径逐位不变。</p>
     */
    private LandStage computeLandStage(BaseStage bs, MorphLandField.Sample landSample,
                                       double morphGate) {
        // ★ 陆地类型高度是「基准之上的局部形态」，按与共享地面基准的差转成增量；
        //   不按 continental01 缩放幅度（那会把连续壳物性变成第二套高度来源）。
        // 各类型高度上下限（见 V2TypeHeightRange）。
        double hMapped = V2TypeHeightRange.map(landSample.coveredHeight(),
                landSample.weight(), bs.overridden().layout());
        // 三个 max(0,·) 改 C∞ 软正部（膝 0.02e），消除钳制折痕。
        double mappedE = softPos(MorphScale.GROUND_E
                + hMapped * MorphScale.E_SPAN, E_SOFT_KNEE);
        double mappedHeadroom = Math.max(0.0, 1.0 - mappedE / MorphScale.LAND_E_CAP);
        double mappedWithTrendE = softPos(
                mappedE + landSample.trend() * mappedHeadroom, E_SOFT_KNEE);
        double budget = softPos(MorphScale.LAND_E_CAP
                - softPos(bs.overridden().reliefBaseE(), E_SOFT_KNEE), E_SOFT_KNEE);
        double landLocal = morphGate
                * ((mappedWithTrendE - MORPH_LOCAL_CENTER_E)
                        * MORPH_LOCAL_SCALE * budget
                + landSample.volcanoEdifice());
        double volcanoEdifice = 0.0;
        return new LandStage(landLocal, volcanoEdifice, mappedE, mappedWithTrendE, budget, morphGate);
    }

    /**
     * 海床守护：限制海洋局部层正部，使最终 e 不超过 {@code -SEABED_MARGIN}（+ emergeAllow）。
     *
     * <p>先算不含海洋局部层的 preOceanE = base + landMix·landLocal，再按海洋权重换算允许的
     * oceanLocal 正部上限；负部（海沟/深盆）原样保留。</p>
     */
    private double guardSeaBed(double baseE, double landWeight, double landLocal,
                               double oceanLocal, double emergeAllow) {
        double landMix = Math.max(0.0, Math.min(1.0, landWeight));
        double seaWeight = 1.0 - landMix;
        double preOceanE = baseE + landMix * landLocal;
        double allowedFinal = Math.max(0.0, -preOceanE - SEABED_MARGIN) + emergeAllow;
        double headroomToSea = seaWeight > 1.0e-9 ? allowedFinal / seaWeight : 0.0;
        double positive = Math.max(oceanLocal, 0.0);
        if (positive > headroomToSea) {
            positive = headroomToSea + TectonicField.smoothMin(
                    positive - headroomToSea, 0.0, SEABED_SOFT_SAT);
        }
        return Math.min(oceanLocal, 0.0) + positive;
    }

    private static OceanFeatures.FeatureResult scaleFeatures(OceanFeatures.FeatureResult f,
                                                              double scale) {
        if (f == null || scale == 1.0) return f;
        return new OceanFeatures.FeatureResult(f.total * scale, f.ridge * scale,
                f.seamount * scale, f.arc * scale, f.baseE,
                f.ridgeEnvelope * scale);
    }

    /** C∞ 正部（无偏）：{@code v/(1+e^{−v/k})}；{@code v≫k→v}，{@code v≪−k→0}。 */
    private static double softPos(double v, double k) {
        double t = v / k;
        if (t > 40.0) return v;
        if (t < -40.0) return 0.0;
        return v / (1.0 + Math.exp(-t));
    }

    private record TerrainSample(UnifiedBaseField.Sample base, double landWeight,
                                 double landLocalE, double crustOceanLocalE,
                                 double oceanFeatureE, OceanFeatures.FeatureResult features,
                                 double e,
                                 double diagGate, double diagMappedE,
                                 double diagMappedWithTrendE, double diagBudget) { }

    /**
     * 世界点的高度 Y：{@code curve.heightFromE(sampleE(wuX, wuZ))}，<b>不做任何额外换算</b>。
     *
     * <p>入参单位同样是 <b>wu</b>。</p>
     */
    public double height(double wuX, double wuZ) {
        return curve.heightFromE(sampleE(wuX, wuZ));
    }

    // ============================================================ 分段查询

    /**
     * 陆地侧 e（<b>未经海洋装配</b>）：与 {@link #sampleE} 的区别只在
     * 海岸带被换成了陆地层的原始值。用于区分"陆地配方输出"与"海陆缝合结果"。
     */
    public double landE(double wuX, double wuZ) {
        return land.e(wuX, wuZ);
    }

    /**
     * 大陆性 {@code c ∈ [−1,1]}（负 = 偏海洋侧，正 = 偏陆地侧）。
     *
     * <p>⚠ 这只是大陆场的零点约定，<b>不是</b>海岸线：实际水面由
     * {@link MorphOceanAssembler} 的岸段剖面决定（见类注释）。判"是否水面以上"请用
     * {@link #sampleE} 的符号，判分段请用 {@link #sea}。</p>
     */
    public double continentality(double wuX, double wuZ) {
        return continent.sample(wuX, wuZ);
    }

    /** 海洋分段分类（读<b>实际高度</b>，不是固定 edge 阈值 —— 见装配器的类注释）。 */
    public MorphOceanAssembler.Sea sea(double wuX, double wuZ) {
        return ocean.sea(wuX, wuZ);
    }

    /** 覆盖层 select 值 ∈ [0,1]（0 = 纯区域地貌、1 = 纯山地）。 */
    public double mountainMask(double wuX, double wuZ) {
        return land.mask(wuX, wuZ);
    }

    /** 基础地貌列，分类只提供语义，绝不反馈高度。坐标仍是wu。 */
    public com.geogenesis.worldgen.core.BaseColumn sampleColumn(double x, double z) {
        var c = new com.geogenesis.worldgen.core.BaseColumn();
        // ★ 阶段六修正（2026-11-17）：e 直接走 sampleE（洋侧特征在 sampleE 内合成；
        //   陆侧火山在类型层 MorphLandField 的火山覆盖族内，随 land.e 一起产出）
        TerrainSample terrain = terrainSample(x, z);
        c.e = terrain.e();
        c.height = curve.heightFromE(c.e);
        c.continent = continentality(x, z);
        c.landE = landE(x, z);
        c.shape = c.landE * 2.0 - 1.0;
        c.typeWeights = new double[com.geogenesis.worldgen.terrain.TerrainClass.COUNT];
        if (c.e < 0.0) {
            // ★ 阶段六修正三（2026-11-17）：海洋亚型归位 + 平滑过渡——
            //   ① c.oceanFeat 原先<b>从未赋值</b>（恒 null ⇒ SEAMOUNT/SUBMARINE_RIDGE
            //      在生产中从未产出——AGENTS.md「只产出 7 个类型」的根因之一）；
            //   ② 类型判定把特征强度作为权重项进 typeWeights 竞争（与火山同模式）：
            //      深度带权重 1.0 保持既有硬带语义（带位置不动）；海山/洋中脊强度
            //      smoothstep 到 1.5——核心赢、边缘渐变（票槽归一化后单类 ≤1）。
            //
            // ★ schema154（2026-11-18）：权重构造与 argmax 抽到
            //   {@link TerrainClass#oceanFromFeatures}，与侵蚀重分类共用同一口径
            //   （重分类旧实现用高度硬阈值，会把地堑谷底翻回 OCEAN）。
            //   本处逐位不变：公式、比较顺序（升序/严格 >）、归一化方式与旧内联实现一致。
            var of = terrain.features();
            c.oceanFeat = of;
            c.terrainType = com.geogenesis.worldgen.terrain.TerrainClass.oceanFromFeatures(
                    c.e, of, c.typeWeights);
            c.oceanWeight = 1.0;
            c.oceanE = c.e;
        } else {
            MorphLandField.Sample s = land.sample(x, z);
            for (int i = 0; i < s.weight().length; i++) {
                addType(c.typeWeights, catalog.entry(i), x, z, s.weight()[i] * (1.0 - s.alpha()));
            }
            c.typeWeights[com.geogenesis.worldgen.terrain.TerrainClass.PLATEAU.ordinal()] += s.alpha();
            // ★ 阶段六修正二（2026-11-17）：火山类型<b>平滑过渡</b>——不再 gate>0.10
            //   硬覆盖（用户："我们好像没做火山类型的平滑过渡"）。与台地同模式：
            //   把火山作为权重项放进 typeWeights 参与 argmax 竞争。
            //   · gate ≤0.10（锥体外）：无权重
            //   · gate ∈(0.10, 0.45)：smoothstep 0→1 缓升——边缘带与
            //     PLAIN/HILLS/MOUNTAINS 竞争 ⇒ 类型图/纹理由内向外渐变，无硬边
            //   · gate ≥0.45（锥体主体）：权重 1.5（票槽权重归一化后单类型 ≤1）
            //     ⇒ 核心必为 VOLCANO（几何与类型同源，VolcanoShapeProbe 守护）
            double volW = smoothstep(0.10, 0.45, s.volcanoGate());
            if (volW > 0.0) {
                c.typeWeights[com.geogenesis.worldgen.terrain.TerrainClass.VOLCANO.ordinal()]
                        += 1.5 * volW;
                // ★ 归一化回 Σ=1（权重分布契约，P1 断言 |Σ−1|<1e-6）：
                //   argmax 不受等比例缩放影响；无火山格 sum=1.0 ⇒ 除以 1 逐位不变。
                double sum = 0;
                for (double w : c.typeWeights) {
                    sum += w;
                }
                if (sum > 0) {
                    for (int i = 0; i < c.typeWeights.length; i++) {
                        c.typeWeights[i] /= sum;
                    }
                }
            }
            int best = com.geogenesis.worldgen.terrain.TerrainClass.PLAIN.ordinal();
            for (int i = 0; i < c.typeWeights.length; i++) {
                if (c.typeWeights[i] > c.typeWeights[best]) best = i;
            }
            c.terrainType = com.geogenesis.worldgen.terrain.TerrainClass.byId(best);
        }
        c.variantTerrain = c.terrainType;
        return c;
    }


    private static void addType(double[] out, MorphCatalog.Entry entry, double x, double z, double w) {
        if (w == 0.0) return;
        if (entry.isComposite()) {
            double alpha = entry.alpha(x, z);
            addType(out, entry.left(), x, z, w * (1.0 - alpha));
            addType(out, entry.right(), x, z, w * alpha);
            return;
        }
        var type = switch (entry.kind()) {
            case PLATEAU, BADLANDS -> com.geogenesis.worldgen.terrain.TerrainClass.PLATEAU;
            case MOUNTAIN -> com.geogenesis.worldgen.terrain.TerrainClass.MOUNTAINS;
            case LOW -> entry.index() <= 1 ? com.geogenesis.worldgen.terrain.TerrainClass.PLAIN
                    : com.geogenesis.worldgen.terrain.TerrainClass.HILLS;
        };
        out[type.ordinal()] += w;
    }

    // ============================================================ 元信息

    public long seed() { return seed; }

    /** 高度曲线（{@code e ↔ Y} 的唯一换算点）。 */
    public HeightCurve heightCurve() { return curve; }

    /** 陆地 morph 场（tile 缓存/权重查询/统计）。 */
    public MorphLandField landField() { return land; }

    /** 海陆装配器（深海噪声/近岸剖面/分类）。 */
    public MorphOceanAssembler oceanAssembler() { return ocean; }

    /** 大陆场（海岸线来源）。 */
    public ContinentField continentField() { return continent; }

    /** 18 条目目录（条目/票槽查询）。 */
    public MorphCatalog catalog() { return catalog; }
}
