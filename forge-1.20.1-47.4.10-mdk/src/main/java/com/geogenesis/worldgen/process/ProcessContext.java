package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.core.BaseWorldSettings;
import com.geogenesis.worldgen.erosion.ParticleErosionParams;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.RockType;
import com.geogenesis.worldgen.terrain.StratumField;
import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import java.util.Objects;

/** Frozen, isolated B/P definition. No application/global configuration is read here. */
public final class ProcessContext {
    public enum Mode { OFF, PARTICLE }

    /**
     * W0.5 实验开关：内部终止时把余沙沉积，缓冲边界退出记 outflux。
     * 2026-12-11 用户判定“效果一般”，默认撤回为丢弃（与既有产出一致）；
     * 需要实验时用 {@code -Dgeogenesis.erosionTerminalDeposit=true} 打开。
     */
    static final boolean TERMINAL_DEPOSIT_DEFAULT =
            "true".equals(System.getProperty("geogenesis.erosionTerminalDeposit"));

    /** 预览磁盘缓存隔离用：策略不同不得共用缓存。 */
    public static boolean terminalDepositDefault() { return TERMINAL_DEPOSIT_DEFAULT; }

    /**
     * S2.2 默认：水蚀按 regolith 厚度先耗风化层、耗尽后用基岩硬度。
     * 默认开；{@code -Dgeogenesis.regolithErosion=false} 退回纯基岩硬度。
     */
    static final boolean REGOLITH_EROSION_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.regolithErosion"));

    public static boolean regolithErosionDefault() { return REGOLITH_EROSION_DEFAULT; }

    /**
     * P1 生产升级臂：平坦区仍按概率撒点（C20/M30/F45），并在 footprint 内
     * 终止落回余沙。2026-12-12 用户目检接受，**默认开**；
     * {@code -Dgeogenesis.erosionFlatCoverage=false} 退回旧基线（坡度闸门 + 终止丢弃）。
     * identity 固定写入 {@code |flatCoverage=on|off}，两种策略不共用磁盘缓存。
     */
    static final boolean FLAT_COVERAGE_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.erosionFlatCoverage"));

    public static boolean flatCoverageDefault() { return FLAT_COVERAGE_DEFAULT; }

    /**
     * W1：用降水调制液滴撒点概率（湿区多、干区少），不改侵蚀/沉积公式。
     * 2026-12-12 用户目检接受，**默认开**；
     * {@code -Dgeogenesis.erosionClimate=false} 退回不按降水撒点的旧臂。
     * identity 固定写入 {@code |climate=on|off}，两种策略不共用磁盘缓存。
     */
    static final boolean EROSION_CLIMATE_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.erosionClimate"));

    public static boolean erosionClimateDefault() { return EROSION_CLIMATE_DEFAULT; }

    /**
     * S2.5a：在生产 tile 上构建共享环境 SurfaceTile（地形/气候/材料/海面；水/河湖由水文写回）。
     * <b>后处理阶段需要它，默认开</b>；{@code -Dgeogenesis.surfaceTile=false} 只在 A/B 时关闭。
     */
    static final boolean SURFACE_TILE_DEFAULT = com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.surfaceTile");

    public static boolean surfaceTileDefault() { return SURFACE_TILE_DEFAULT; }

    /**
     * S2.5c：SurfaceTile 构建后跑一次风蚀（SoilMachine 型粒子）。风蚀同时改材料与高度：
     * 净质量变化回灌同一条 delta 管线，高度是必然结果（不是开关）。
     * <b>默认随后处理阶段开</b>；{@code -Dgeogenesis.windErosion=false} 仅 A/B。
     */
    static final boolean WIND_EROSION_DEFAULT = com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.windErosion");

    public static boolean windErosionDefault() { return WIND_EROSION_DEFAULT; }

    /**
     * W1-B：液滴载荷与每格松散层按粒度记账（{@code erosion/GrainTracker}）。
     * 只改表层材料的配比，<b>不改高度</b> —— 搬走多少、放下多少仍由原液滴公式决定。
     * <b>默认随后处理阶段开</b>；{@code -Dgeogenesis.grainTransport=false} 仅 A/B。
     */
    static final boolean GRAIN_TRANSPORT_DEFAULT = com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.grainTransport");

    public static boolean grainTransportDefault() { return GRAIN_TRANSPORT_DEFAULT; }

    /**
     * W4 海岸过程：把只读驱动 {@code waveEnergy}/{@code shoreWetness} 接入现有水蚀/风蚀
     * （R009）。<b>默认开</b>；{@code -Dgeogenesis.coastalProcess=false} 仅 A/B 关闭，
     * 不是交付形态。identity 写入 {@code |coastal=on|off}，两臂不共用缓存。
     */
    static final boolean COASTAL_PROCESS_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.coastalProcess"));

    public static boolean coastalProcessDefault() { return COASTAL_PROCESS_DEFAULT; }

    /**
     * S2.5e：盆地沉积（湖底/河床加积）—— 同时改变床高与材料。
     * <b>默认随后处理阶段开</b>；{@code -Dgeogenesis.basinSediment=false} 仅 A/B。
     * 只在水文雕刻后逐列处理，加积量按水深比例、上限保证仍有一格水柱。
     */
    static final boolean BASIN_SEDIMENT_DEFAULT = com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.basinSediment");

    public static boolean basinSedimentDefault() { return BASIN_SEDIMENT_DEFAULT; }

    /** SurfaceTile 填充所需的单点基础列（只读值，不暴露可变 BaseColumn）。 */
    public record SurfaceColumn(int rockTypeId, int rockLayer,
                                SurfaceMaterial material,
                                double temperature, double humidity,
                                double precipitation,
                                double windX, double windZ) { }

    SurfaceColumn sampleSurfaceColumn(double x, double z) {
        BaseColumn c = base.sample(x, z);
        var wind = base.windAt(x, z);
        return new SurfaceColumn(c.rockTypeId, c.rockLayer, c.material,
                c.temperature, c.humidity, c.precipitation, wind.vx(), wind.vz());
    }

    /**
     * 配置开关 → 运行模式。<b>唯一的映射点</b>，不许在调用方各写一份反过来的三元表达式
     * （{@code erosionEnabled=false} 却跑粒子，是静默且昂贵的错误）。
     *
     * <p>OFF 的语义（见 {@link #assemble}）：{@code eP == eB}、零 tile 构建
     * ⇒ 整个 P 层退化为纯 B 地形，水文看到的也是同一份 B。</p>
     */
    public static Mode modeFor(boolean erosionEnabled) {
        return erosionEnabled ? Mode.PARTICLE : Mode.OFF;
    }
    public record Definition(long seed, String baseAlgorithm, TerrainParams terrain,
                             BaseWorldSettings settings, int minY, int maxY,
                             Mode mode, ParticleErosionParams particle,
                             float strength, boolean material, String parameterSource,
                             HeightProfile heightProfile) {
        public Definition(long seed, String baseAlgorithm, TerrainParams terrain,
                          BaseWorldSettings settings, int minY, int maxY,
                          Mode mode, ParticleErosionParams particle,
                          float strength, boolean material, String parameterSource) {
            this(seed, baseAlgorithm, terrain, settings, minY, maxY, mode, particle,
                    strength, material, parameterSource,
                    HeightProfile.legacy(minY, maxY, terrain.seaLevel()));
        }

        public Definition {
            Objects.requireNonNull(baseAlgorithm);
            Objects.requireNonNull(terrain);
            Objects.requireNonNull(settings);
            Objects.requireNonNull(mode);
            Objects.requireNonNull(particle);
            Objects.requireNonNull(parameterSource);
            Objects.requireNonNull(heightProfile);
            if (baseAlgorithm.isBlank() || maxY <= minY || !Float.isFinite(strength)
                    || strength < 0 || !(terrain.horizontalScale() > 0)) {
                throw new IllegalArgumentException("invalid process definition");
            }
            double[] finite = {particle.dropsMul(), particle.erodeMul(), particle.cascadeStrength(),
                    particle.momentumTransfer(), particle.lrate()};
            for (double v : finite) if (!Double.isFinite(v) || v < 0) {
                throw new IllegalArgumentException("invalid particle parameter");
            }
            if (particle.iterations() < 0) throw new IllegalArgumentException("iterations");
        }
    }
    public record BaseSample(String identity, double x, double z, double eB, double yB) {}
    public static final String ALGORITHM = "BP-particle-v1;wu-grid=1;owner=48;halo=40;pad=9;"
            + "input=float(B);delta=float(clamped-post-minus-input);limit=.22;"
            + "seaAtten=0.92^seasteps*exp(-max(0,seaE-h)/0.08);"
            + "blend=legacy-float-bilinear-double-symmetric10;softcap=legacy-second;"
            + "hardness=B-G-rock-at-16wu-center;hardgrid=16/11;coupling=.6;kernel=R0b;split=8";
    private final Definition definition;
    private final BaseWorldSampler base;
    private final HeightCurve curve;
    private final String baseIdentity, identity;
    private volatile com.geogenesis.worldgen.core.BaseCacheDiagnostics baseCacheDiag;

    com.geogenesis.worldgen.core.BaseCacheDiagnostics baseCacheDiagnostics() {
        if (!com.geogenesis.diagnostics.WorldGenProfiler.stutterEnabled()) return null;
        var diag = baseCacheDiag;
        if (diag != null) return diag;
        synchronized (this) {
            if (baseCacheDiag == null) baseCacheDiag = new com.geogenesis.worldgen.core.BaseCacheDiagnostics();
            return baseCacheDiag;
        }
    }

    public ProcessContext(Definition definition) {
        this(definition, null);
    }

    /**
     * @param sharedBase 可选的共享 B 采样器（与调用方同 seed/params/profile）。
     *                   运行层与地形门面共用同一份缓存，避免每个世界两份 26 万槽缓存。
     */
    public ProcessContext(Definition definition, BaseWorldSampler sharedBase) {
        this.definition = Objects.requireNonNull(definition);
        // TerrainParams and its spline children are scalar/nested immutable records.
        base = sharedBase != null ? sharedBase
                : new BaseWorldSampler(definition.seed(), definition.terrain(),
                        definition.heightProfile(), definition.settings());
        curve = new HeightCurve(definition.terrain(), definition.heightProfile());
        String heightIdentity = definition.heightProfile().isV2()
                ? definition.heightProfile().toString()
                : definition.minY() + "|" + definition.maxY();
        baseIdentity = "B|" + definition.seed() + "|" + definition.baseAlgorithm() + "|"
                + definition.terrain() + "|" + definition.settings() + "|" + heightIdentity
                + "|horizontal=wu;vertical=e->HeightCurveY"
                // ★ 2026-12-04 骨架归位：v2 模式（-Dgeogenesis.baseProvider=v2）下整体层
                //   换成 V2 成因链 ⇒ 同一 identity 下的地形输入不同，缓存必须按模式隔离。
                //   生产模式不加后缀 —— identity 逐字符不变，生产缓存零失效。
                //   ★ 2026-12-05 阶段 4：v2 动态高度范围 + 站点级类型布局 ⇒ 再换后缀。
                + (base.usesV2BaseProvider() ? "|base=v2-envelope-37" : "")
                // 2026-12-23：自由海岸（默认）改 B 高度；旧固定海岸臂
                // （-Dgeogenesis.freeCoast=false）与旧缓存必须隔离。
                + ("|coast=" + (com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain.FREE_COAST
                        ? "free" : "anchored"))
                // V2 物性来源（默认 V2；-Dgeogenesis.v2CrustProperties=false 回退 legacy）会改 B 高度，隔离缓存。
                + ("|v2props=" + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2CrustPropertiesEnabled() ? "v2" : "legacy"))
                // V2 岩性构造采样（默认 V2 扭曲板界；=false 回退未扭曲）改岩性/抗蚀 → 隔缓存。
                + ("|rock=" + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2RockTectonicEnabled() ? "v2warp" : "raw"))
                // V2 洋壳岩序（默认按 V2 年龄；=false 按 btype）改岩性/抗蚀 → 隔离缓存。
                + ("|rockseq=" + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2RockSequenceEnabled() ? "v2age" : "btype"))
                // V2 站点类型布局板界（默认扭曲；=false 未扭曲）改类型份额/高度 → 隔离缓存。
                + ("|sitewarp=" + (com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain
                        .SITE_LAYOUT_WARPED ? "warped" : "raw"));
        // Full canonical identity, not a short digest; execution budgets deliberately absent.
        // 后处理是一个阶段：整体状态 + 每个过程的实际生效状态都进 identity（任何组合不共用缓存）。
        identity = baseIdentity + "|P|" + ALGORITHM + "|terminal="
                + (TERMINAL_DEPOSIT_DEFAULT ? "interiorDeposit+boundaryOutflux" : "discard")
                + "|regolith=" + (REGOLITH_EROSION_DEFAULT ? "on" : "off")
                + "|flatCoverage=" + (FLAT_COVERAGE_DEFAULT ? "on" : "off")
                + "|climate=" + (EROSION_CLIMATE_DEFAULT ? "on" : "off")
                + "|post=" + (com.geogenesis.worldgen.surface.PostProcess.ON ? "on" : "off")
                + "|surfaceTile=" + (SURFACE_TILE_DEFAULT ? "on" : "off")
                + "|wind=" + (WIND_EROSION_DEFAULT ? "on" : "off")
                + "|grain=" + (GRAIN_TRANSPORT_DEFAULT ? "on" : "off")
                + "|coastal=" + (COASTAL_PROCESS_DEFAULT ? "on" : "off")
                + "|basinSed=" + (BASIN_SEDIMENT_DEFAULT ? "on" : "off")
                + "|drySand=" + (com.geogenesis.worldgen.surface.WeatheringField.DRY_SAND_SUPPLY ? "on" : "off")
                + "|" + definition.mode() + "|"
                + definition.particle() + "|strength="
                + Float.toHexString(definition.strength()) + "|material=" + definition.material()
                + "|seaE=" + Float.toHexString((float) curve.seaE())
                + "|source=" + definition.parameterSource();
    }
    public Definition definition() { return definition; }
    public String identity() { return identity; }
    public String baseIdentity() { return baseIdentity; }
    public boolean baseUsesV2Provider() { return base.usesV2BaseProvider(); }
    String baseCacheSamplerId() { return Integer.toHexString(System.identityHashCode(base)); }
    public BaseSample sampleBase(double x, double z) {
        TileGeometry.checkPoint(x, z);
        return baseSample(x, z, baseE(x, z));
    }
    BaseSample baseSample(double x, double z, double e) {
        double y = curve.heightFromE(e);
        if (definition.heightProfile().naturalSurfaceBounds()) {
            y = curve.clampNaturalSurface(y);
        }
        return new BaseSample(baseIdentity, x, z, e, y);
    }
    BaseSample sampleBase(double x, double z, com.geogenesis.worldgen.core.BaseCacheDiagnostics.Input input) {
        TileGeometry.checkPoint(x, z);
        return baseSample(x, z, base.sampleE(x, z, baseCacheDiagnostics(), input));
    }
    public double sampleBaseHeight(double x, double z) { return sampleBase(x, z).yB(); }
    double baseE(double x, double z) { return base.sampleE(x, z, baseCacheDiagnostics(), null); }
    double baseInputE(double x, double z, com.geogenesis.worldgen.core.BaseCacheDiagnostics diag,
                      com.geogenesis.worldgen.core.BaseCacheDiagnostics.Input input) {
        return base.sampleE(x, z, diag, input);
    }
    /** W1：单个世界点的降水（0..1）；只在 tile 级粗网格调用，不逐液滴采样。 */
    public float samplePrecip(double x, double z) {
        return (float) base.sample(x, z).precipitation;
    }

    /**
     * W1-C：单个世界点的降水与温度（一次采样）。水文的空间产流只按粗格调用它，
     * 不逐液滴/逐块跑气候链。
     */
    public double[] sampleClimate(double x, double z) {
        BaseColumn c = base.sample(x, z);
        return new double[]{c.precipitation, c.temperature};
    }

    /** 16wu 块中心的构造采样：有界直接映射缓存（一次原子发布 key+value，避免无上限增长）。 */
    private record TectonicEntry(long key, TectonicField.Sample sample) { }
    private static final int TECTONIC_CACHE_BITS = 16;
    private static final int TECTONIC_CACHE_MASK = (1 << TECTONIC_CACHE_BITS) - 1;
    private final java.util.concurrent.atomic.AtomicReferenceArray<TectonicEntry> tectonicBlocks =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << TECTONIC_CACHE_BITS);

    private TectonicField.Sample tectonicAtBlock(int bx, int bz) {
        long key = ((long) bx << 32) ^ (bz & 0xFFFFFFFFL);
        int slot = (int) (((key * 0x9E3779B97F4A7C15L) >>> 40) & TECTONIC_CACHE_MASK);
        TectonicEntry e = tectonicBlocks.get(slot);
        if (e != null && e.key() == key) return e.sample();
        TectonicField.Sample s = base.tectonicSample((bx + .5) * 16, (bz + .5) * 16);
        tectonicBlocks.set(slot, new TectonicEntry(key, s));
        return s;
    }

    /**
     * W3b：单个世界点的岩性 id（{@code RockType.ordinal()}）。
     * 层号逐格（细尺度岩层条带）+ 构造取 16wu 块中心 + 陆/海按该点基础海拔判定 ——
     * 与 {@link ParticleTile} 共享环境同一函数，避免"水文看到的岩性"和"落块看到的"不一致。
     */
    public int rockTypeAt(double x, double z) {
        int bx = (int) Math.floor(x / 16), bz = (int) Math.floor(z / 16);
        TectonicField.Sample s = tectonicAtBlock(bx, bz);
        int layer = base.rockLayerAt(x, z);
        boolean land = base.sampleE(x, z) >= 0;
        return base.rockTypeFor(s, land, layer);
    }

    /**
     * 碳酸盐判定专用：<b>假定陆地</b>，跳过逐点 {@code sampleE}。
     *
     * <p>水文窗口的碳酸盐格只在<b>盆地格</b>被读取（{@code isLakePot = !sea && ...}），
     * 盆地格必为陆地 ⇒ 对可读格，本方法与 {@link #rockTypeAt} 逐位相同；海洋格的值
     * 永不被消费，不需要为它做一次完整地形采样。这是纯加速，不改变任何被读取的值。</p>
     */
    public int rockTypeAtLand(double x, double z) {
        int bx = (int) Math.floor(x / 16), bz = (int) Math.floor(z / 16);
        TectonicField.Sample s = tectonicAtBlock(bx, bz);
        int layer = base.rockLayerAt(x, z);
        return base.rockTypeFor(s, true, layer);
    }
    double height(double e) {
        double y = curve.heightFromE(e);
        return definition.heightProfile().naturalSurfaceBounds()
                ? curve.clampNaturalSurface(y) : y;
    }

    /** {@link #height} 的逆：高度（block）→ e。风蚀净搬走/堆下的质量按高度回灌到 e。 */
    double eFromHeight(double y) {
        return curve.eFromHeightF(y);
    }
    float seaE() { return (float) curve.seaE(); }

    /** 16wu 块中心的岩性 id（侵蚀硬度网格与共享环境格子化采样共用这一口径）。 */
    private int rockTypeIdAt(double x, double z) {
        double sx = (Math.floor(x / 16) + .5) * 16;
        double sz = (Math.floor(z / 16) + .5) * 16;
        // Value extraction only: never publish the mutable BaseColumn or its arrays.
        return base.sampleTerrain(sx, sz).rockTypeId;
    }

    double resistance(double x, double z) {
        return RockType.values()[rockTypeIdAt(x, z)].resistance();
    }

    // ===== S2.5 共享环境的格子化采样（只读值；供 ParticleTile.SurfaceInput 使用） =====

    /** 逐格岩层号（细尺度）。共享环境的岩性按格取层号，避免岩层条带被抹成 16wu 方块。 */
    int rockLayerAt(double x, double z) {
        return base.rockLayerAt(x, z);
    }

    /** 16wu 块中心的构造采样（粗尺度；块内共用）。 */
    TectonicField.Sample tectonicAt16(double x, double z) {
        double sx = (Math.floor(x / 16) + .5) * 16;
        double sz = (Math.floor(z / 16) + .5) * 16;
        return base.tectonicSample(sx, sz);
    }

    /** 由构造采样 + 逐格层号 + 陆/海口径取岩性（与 {@code sampleTerrain} 同一函数）。 */
    int rockTypeFor(TectonicField.Sample s, int layer, boolean land) {
        return base.rockTypeFor(s, land, layer);
    }

    /** 雪线（e 单位）：由温度/湿度算。树线/铺雪/装饰共用同一口径。 */
    public double snowLineE(double temperature, double humidity) {
        return base.snowLineE(temperature, humidity);
    }

    com.geogenesis.worldgen.climate.WindField.Wind sampleWind(double x, double z) {
        return base.windAt(x, z);
    }

    /**
     * S2.2：regolith 厚度（e 单位）+ 风化层抗蚀性。out[0]=thicknessE, out[1]=resistance。
     * 只在 regolith 侵蚀实验臂调用；不改变基础高度采样。
     */
    void sampleRegolith(double x, double z, float[] out) {
        BaseColumn c = base.sample(x, z);
        SurfaceMaterial m = c.material;
        if (m == null || c.e <= 0.0 || m.regolithBlocks() <= 0.0) {
            out[0] = 0f;
            out[1] = 0.10f;
            return;
        }
        double y0 = c.height;
        double y1 = y0 + m.regolithBlocks();
        double thick = curve.eFromHeightF(y1) - curve.eFromHeightF(y0);
        out[0] = (float) Math.max(0.0, thick);
        out[1] = (float) regolithResistance(m);
    }

    /** 粒度 → 风化层抗蚀性；黏土/粉砂略高于砂砾，但整体远软于基岩。 */
    static double regolithResistance(SurfaceMaterial m) {
        return 0.05 * m.sand() + 0.10 * m.silt() + 0.15 * m.clay() + 0.05 * m.gravel();
    }
    double assemble(double eB, double delta) {
        if (definition.mode() == Mode.OFF) return eB;
        double e = eB + delta;
        if (definition.heightProfile().naturalSurfaceBounds()) {
            // v2 预设：HeightCurve 自身对 e→Y 连续收束（旧斜率 + 上界渐近），不再压 e。
            return e;
        }
        if (e <= 0) return Math.max(-1, e);
        double hi = com.geogenesis.worldgen.terrain.TerrainParams.MAX_LAND_HI_E;
        double start = hi * .97;
        if (e <= start) return e;
        double span = hi * .98 - start;
        return start + span * (1 - 1 / (1 + (e - start) / span));
    }
}
