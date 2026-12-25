package com.geogenesis.worldgen.core;

import com.geogenesis.worldgen.climate.*;
import com.geogenesis.worldgen.noise.*;
import com.geogenesis.worldgen.surface.WeatheringField;
import com.geogenesis.worldgen.terrain.*;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

/** 当前基础世界核心：wu坐标，显式参数，无Forge配置、Cell、侵蚀或水文依赖。 */
public final class BaseWorldSampler {
    private final TerrainParams params;
    private final BaseWorldSettings settings;
    private final MorphTerrainSampler terrain;
    private final StratumField strata;
    /** V2 洋壳岩序/层厚按 V2 年龄派生（仅 V2 模式且开关开；legacy 恒 false）。 */
    private final boolean v2RockSequence;
    private final Noise tempWarp, humidityNoise, regionWarp, oasisNoise, wetlandNoise, wetlandDetailNoise;
    private final ClimateRegion regions;
    private final PrecipField precipitation;
    private final double tempFreq, regionSize;

    /**
     * e 采样记忆化开关（{@code -Dgeogenesis.baseSampleCache=false} 关）。
     *
     * <p>与生产 {@code HydrologyPipeline} 的窗口采样缓存同一动机与同一实现范式：
     * {@code sampleE} 是纯函数，但窗口一次要采 178² = 31684 点，逐点重算约 0.5 ms
     * ⇒ 单个 region 的 outlets 阶段实测 14~34 s。命中约 20 ns。</p>
     *
     * <p><b>纯加速</b>：缓存只复用同坐标同值，不改变任何运算 ⇒ 产出逐位不变。
     * 本类实例的生命周期即缓存生命周期（跟随上下文），不跨世界复用。</p>
     */
    private static final boolean SAMPLE_CACHE =
            !"false".equals(System.getProperty("geogenesis.baseSampleCache"));

    /** 直接映射表：一次原子发布完整条目，避免同槽并发替换时键值撕裂；null 为空槽。 */
    private record Entry(long x, long z, long bits) {}    private final java.util.concurrent.atomic.AtomicReferenceArray<Entry> sampleCache;
    /** 槽位数 2^bits；-Dgeogenesis.baseSampleCacheBits 可调（纯缓存，产出不变）。 */
    private static final int CACHE_BITS =
            Math.max(10, Math.min(21, Integer.getInteger("geogenesis.baseSampleCacheBits", 18)));
    private static final int CACHE_SIZE = 1 << CACHE_BITS;
    private static final int CACHE_MASK = CACHE_SIZE - 1;

    /** HeightProfile 已决定整体层模式；本类仅共享对应的构造骨架。 */
    /** 与 {@code MorphTerrainSampler.REGION_SCALE} 同值（后者包私有，跨包只能复制）。 */
    private static final float DEFAULT_REGION_SCALE = 1200f;


    public BaseWorldSampler(long seed, TerrainParams params, int minY, int maxY, BaseWorldSettings settings) {
        this(seed, params, HeightProfile.legacy(minY, maxY, params.seaLevel()), settings);
    }

    public BaseWorldSampler(long seed, TerrainParams params, HeightProfile heightProfile,
                            BaseWorldSettings settings) {
        this.params = params;
        this.settings = settings;
        // ★ 2026-12-04：整体层提供者由 MorphTerrainSampler 内部统一决定
        //   （它读 geogenesis.baseProvider 并用<b>自己那份 tectonic</b> 建 V2 provider）。
        //   此前这里另建一份 ⇒ 两套板块骨架 ⇒ 海底特征与大陆错位。
        terrain = new MorphTerrainSampler(seed, params, heightProfile);
        // 岩层/岩性构造采样由 terrain.productionTectonicSample 统一出口（与地形同源）。
        strata = new StratumField(seed);
        v2RockSequence = terrain.usesV2BaseProvider() && MorphTerrainSampler.v2RockSequenceEnabled();
        tempFreq = 1.0 / params.latitudeScale();
        regionSize = params.climateRegionSize();
        tempWarp = new Frequency(new Simplex(501), 1.0 / params.tempWarpScale());
        humidityNoise = new Frequency(new Simplex(502), 1.0 / params.humidityScale());
        regionWarp = new Frequency(new Simplex(503), 1.0 / (regionSize * 1.5));
        oasisNoise = new Frequency(new Simplex(504), 1.0 / (regionSize * 0.75));
        wetlandNoise = new Frequency(new Simplex(505), 1.0 / Math.max(64.0, regionSize * 0.60));
        wetlandDetailNoise = new Frequency(new Simplex(506), 1.0 / Math.max(32.0, regionSize * 0.22));
        Noises.seedAll(tempWarp, seed, 0);
        Noises.seedAll(humidityNoise, seed, 0);
        Noises.seedAll(regionWarp, seed, 0);
        Noises.seedAll(oasisNoise, seed, 0);
        Noises.seedAll(wetlandNoise, seed, 0);
        Noises.seedAll(wetlandDetailNoise, seed, 0);
        regions = new ClimateRegion(regionSize);
        regions.seed(seed);
        // 降水地形调制复用本类 sampleE 缓存（而非 terrain::height 直接绕过缓存重复求值）；
        // PrecipField 构造期不回调 height，sampleCache 在构造末赋值，回调只会在 sample() 后发生。
        precipitation = new PrecipField(seed, this::height, params.latitudeScale(),
                settings.precip(), settings.wind(), terrain.heightCurve().seaLevelY());
        sampleCache = SAMPLE_CACHE
                ? new java.util.concurrent.atomic.AtomicReferenceArray<>(CACHE_SIZE) : null;
    }

    public boolean usesV2BaseProvider() { return terrain.usesV2BaseProvider(); }
    public static boolean profileUsesV2BaseProvider(HeightProfile profile) {
        return MorphTerrainSampler.profileUsesV2BaseProvider(profile);
    }

    public double sampleE(double x, double z) {
        return sampleE(x, z, null, null);
    }

    /** Optional context-owned observation; null preserves the uninstrumented hot path. */
    public double sampleE(double x, double z, BaseCacheDiagnostics diag, BaseCacheDiagnostics.Input input) {
        if (sampleCache == null) {
            if (diag == null) return terrain.sampleE(x, z);
            diag.outcome(input, BaseCacheDiagnostics.BYPASS);
            return observedCompute(x, z, diag, input);
        }
        long a = Double.doubleToRawLongBits(x);
        long b = Double.doubleToRawLongBits(z);
        int slot = (int) (((a * 0x9E3779B97F4A7C15L) ^ (b * 0x632BE59BD9B4E019L)) >>> 40) & CACHE_MASK;
        Entry entry = sampleCache.get(slot);
        if (entry != null && entry.x() == a && entry.z() == b) {
            if (diag != null) diag.outcome(input, BaseCacheDiagnostics.HIT);
            return Double.longBitsToDouble(entry.bits());
        }
        if (diag != null) diag.outcome(input,
                entry == null ? BaseCacheDiagnostics.EMPTY : BaseCacheDiagnostics.CONFLICT);
        // Keep the observed computation interval open through original cache publication.
        int token = diag == null ? 0 : diag.begin(input, a, b);
        boolean success = false;
        try {
            double e = terrain.sampleE(x, z);
            sampleCache.set(slot, new Entry(a, b, Double.doubleToRawLongBits(e)));
            success = true;
            return e;
        } finally {
            if (diag != null) diag.end(input, token, success);
        }
    }
    private double observedCompute(double x, double z, BaseCacheDiagnostics diag, BaseCacheDiagnostics.Input input) {
        int token = diag.begin(input, Double.doubleToRawLongBits(x), Double.doubleToRawLongBits(z));
        boolean success = false;
        try {
            double e = terrain.sampleE(x, z);
            success = true;
            return e;
        } finally { diag.end(input, token, success); }
    }
    /**
     * 高度必须复用本类的 {@link #sampleE}（进而复用采样缓存）。
     *
     * <p>⚠ 不能在这里直接调 {@code terrain.height(x, z)}：那样会走
     * {@code MorphTerrainSampler.height} ⇒ 它自己的 {@code sampleE} ⇒ 绕过本类缓存。
     * 实测（353² 窗口 + 外环共 126029 点）：绕行时缓存命中 0 次、耗时与关闭缓存无差别
     * （651~705 ms vs 705 ms）；改走缓存后首轮 705→约 200 ms。</p>
     */
    public double height(double x, double z) { return terrain.heightCurve().heightFromE(sampleE(x, z)); }

    /** 与降水同源的风场（S2.5c 风蚀输入；纯函数，不改地形）。 */
    public com.geogenesis.worldgen.climate.WindField.Wind windAt(double x, double z) {
        return precipitation.windAt(x, z);
    }

    /** 降水地形调制（地形雨/雨影/焚风/海域回湿）；诊断探针用于验证配置键有效性。 */
    public com.geogenesis.worldgen.climate.PrecipField.Mod precipAt(double x, double z) {
        return precipitation.at(x, z);
    }

    /** 只生成地貌与地层元数据，不触发气候回扫。 */
    public BaseColumn sampleTerrain(double x, double z) {
        BaseColumn c = terrain.sampleColumn(x, z);
        c.variantTerrain = variant(c.typeWeights, x, z);
        TectonicField.Sample ts = terrain.productionTectonicSample(x, z);
        c.rockLayer = strata.layerAt(x, z);
        c.rockTypeId = rockTypeFor(ts, c.e >= 0.0, c.rockLayer);
        c.rockSeqPacked = rockSequenceFor(ts, c.e >= 0.0, x, z);
        c.rockTilt = strata.tiltAt(x, z);
        return c;
    }

    /** V2 岩序开关是否对本实例生效（只读，供探针核对）。 */
    public boolean v2RockSequenceActive() { return v2RockSequence; }

    /** 生产唯一出露岩性入口：V2 年龄序列或 legacy btype 序列（岩层号 floorMod 一致）。 */
    public int rockTypeFor(TectonicField.Sample ts, boolean land, int layer) {
        return v2RockSequence
                ? StratumField.rockTypeIdV2(ts, land, layer, CrustField.ageProxy01(ts))
                : StratumField.rockTypeId(ts, land, layer);
    }

    /** 生产唯一地层打包入口：序列必须与 {@link #rockTypeFor} 同源。 */
    public int rockSequenceFor(TectonicField.Sample ts, boolean land, double x, double z) {
        return v2RockSequence
                ? strata.packSequenceV2(ts, land, x, z, CrustField.ageProxy01(ts))
                : strata.packSequence(ts, land, x, z);
    }

    /**
     * 逐格岩层号（细尺度列噪声）。共享环境按格采样，避免 16wu 块中心把岩层条带抹成方块。
     */
    public int rockLayerAt(double x, double z) { return strata.layerAt(x, z); }

    /**
     * 板块构造采样（粗尺度）。共享环境按 16wu 块中心采样后块内共用：
     * 层号是细尺度（逐格），构造类型/走向是板块尺度（块内几乎不变）。
     */
    public TectonicField.Sample tectonicSample(double x, double z) {
        return terrain.productionTectonicSample(x, z);
    }

    /** 完整基础列；所有计算仍只依赖基础地形，后处理留待独立阶段。 */
    public BaseColumn sample(double x, double z) {
        BaseColumn c = sampleTerrain(x, z);
        ClimateRegion.Sample reg = regions.sample(x + warpOffset(x, z), z + warpOffset(z, x));
        double lat01 = Latitude.latitude01(z, params.latitudeScale());
        double moist01 = clamp(regionMoisture(reg) * 0.5 + 0.5, 0.0, 1.0);
        double regionTemp01 = clamp(regionTemperature(reg) * 0.5 + 0.5, 0.0, 1.0);
        double regionPrecip = clamp(moist01 * LatPrecipProfile.at(lat01) / 0.70, 0.0, 1.0);

        double temp = temperatureAt(x, z);
        temp *= 0.85 + 0.15 * clamp(c.continent * 1.5, 0.0, 1.0);
        temp -= elevationTempDrop(c.e);
        PrecipField.Mod pm = precipitation.at(x, z);
        temp += pm.foehnWarm() / 40.0;
        temp = clamp(temp, -1.0, 1.0);
        double hum = humidityNoise.compute(x, z) * 0.75;
        hum = continentMoisture(hum, c.continent);
        hum -= elevationMoistureDrop(c.e);
        hum += pm.waterMoist();
        hum = clamp(hum, -1.0, 1.0);
        c.temperature = clamp(temp * settings.temperatureInfluence(), -1.0, 1.0);
        c.humidity = clamp(hum * settings.humidityInfluence(), -1.0, 1.0);
        c.climateContinentality = clamp(c.continent * settings.continentInfluence(), -1.0, 1.0);
        c.precipitation = precipitationFrom(c.humidity, c.temperature, lat01, pm);

        // ★ 2026-12-16 群系气候：区域值（成片）与局地值（地形雨/雨影/焚风/海拔）混合。
        //   旧版只用区域值 ⇒ 风向、温湿、地形雨再合理也改变不了群系分布。
        //   权重由 biomeLocalWeight 控制（默认 0.45 局地）：保住气候区成片感，同时让
        //   迎风坡更湿、背风坡更干、高处更冷。两项都来自同一条连续场 ⇒ 不引入邻接跳变。
        double localTemp01 = clamp(c.temperature * 0.5 + 0.5, 0.0, 1.0);
        double localMoist01 = clamp(c.precipitation / 1.5, 0.0, 1.0);
        double localW = clamp(settings.biomeLocalWeight(), 0.0, 0.9);
        double regionW = 1.0 - localW;
        double biomeTemp01 = clamp(regionW * regionTemp01 + localW * localTemp01, 0.0, 1.0);
        double biomeMoist01 = clamp(regionW * regionPrecip + localW * localMoist01, 0.0, 1.0);
        c.biomeType = WhittakerType.classify(biomeTemp01, biomeMoist01);
        // 盛行风强度（只读风带基准，不额外采样气压场）：供强风群系变体使用。
        c.windStrength = WindField.bandSpeed(lat01);
        c.windVariantThreshold = settings.biomeWindVariantThreshold();

        c.snowLineE = snowLineE(c.temperature, c.humidity);
        c.snow = isSnow(c.e, c.snowLineE, c.temperature);
        c.oasisNoise = oasisNoise.compute(x, z);
        c.wetland = wetlandPotential(c, x, z);
        // S2.1：只写材料，不参与高度。气候/岩性/积雪已在本方法就绪。
        c.material = WeatheringField.sample(c.e, c.temperature, c.humidity,
                c.precipitation, c.rockTypeId, c.snow);
        return c;
    }

    /** 雪线 e（随温度/湿度移动）。{@link #sample} 与共享环境的格子化采样共用这一份。 */
    public double snowLineE(double temperature, double humidity) {
        return params.snowLine() + params.snowLatitudeInfluence() * temperature
                - params.snowHumidityInfluence() * humidity;
    }

    /** 是否积雪：海拔过雪线，或温度足够低。 */
    public static boolean isSnow(double e, double snowLineE, double temperature) {
        return e > 0.0 && (e > snowLineE || temperature < -0.52);
    }

    /** 跨2wu的高度差；应用端按采样跨度和坐标比例换算坡度，不提前舍入。 */
    public double heightDifferenceX(double x, double z) { return height(x + 1.0, z) - height(x - 1.0, z); }
    public double heightDifferenceZ(double x, double z) { return height(x, z + 1.0) - height(x, z - 1.0); }

    private TerrainClass variant(double[] weights, double x, double z) {
        TerrainClass[] all = TerrainClass.values();
        int best = -1;
        double bestW = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < weights.length && i < all.length; i++) {
            double dith = regionWarp.compute(x * 3.0 + i * 733.0, z * 3.0 - i * 1499.0) * 0.12;
            double w = weights[i] + dith;
            if (w > bestW) { bestW = w; best = i; }
        }
        return best >= 0 ? all[best] : null;
    }

    private double warpOffset(double x, double z) {
        double o = regionWarp.compute(x, z) * 0.25
                + regionWarp.compute(x * 2.0, z * 2.0) * 0.12
                + regionWarp.compute(x * 4.0, z * 4.0) * 0.06
                + regionWarp.compute(x * 8.0, z * 8.0) * 0.04
                + regionWarp.compute(x * 16.0, z * 16.0) * 0.02;
        return o * regionSize;
    }

    private double regionTemperature(ClimateRegion.Sample r) {
        double t1 = temperatureAt(r.centerX(), r.centerZ());
        if (r.blend() <= 0.0) return t1;
        double t2 = temperatureAt(r.centerX2(), r.centerZ2());
        return t1 + (t2 - t1) * r.blend();
    }

    private double temperatureAt(double x, double z) {
        double lat = Latitude.latitude01(z, 1.0 / tempFreq);
        return (1.0 - 2.0 * lat) + tempWarp.compute(x, z) * 0.15;
    }

    private double regionMoisture(ClimateRegion.Sample r) {
        double m1 = humidityNoise.compute(r.centerX(), r.centerZ());
        if (r.blend() <= 0.0) return m1;
        double m2 = humidityNoise.compute(r.centerX2(), r.centerZ2());
        return m1 + (m2 - m1) * r.blend();
    }

    private static double elevationTempDrop(double e) {
        if (e <= 0.35) return 0.0;
        if (e >= 0.65) return 0.16;
        return 0.16 * (e - 0.35) / 0.30;
    }

    private static double elevationMoistureDrop(double e) {
        if (e <= 0.25) return 0.0;
        if (e >= 0.60) return 0.20;
        return 0.20 * (e - 0.25) / 0.35;
    }

    private static double continentMoisture(double hum, double continent) {
        double c01 = clamp(continent * 0.5 + 0.5, 0.0, 1.0);
        double m01 = hum * 0.5 + 0.5;
        double limit = 0.5;
        if (c01 < limit) {
            double k = (limit - c01) / limit * 0.55;
            m01 += (1.0 - m01) * k;
        } else {
            double k = (c01 - limit) / (1.0 - limit) * 0.55;
            m01 -= m01 * k;
        }
        return clamp(m01 * 2.0 - 1.0, -1.0, 1.0);
    }

    private static double precipitationFrom(double hum, double temp, double lat, PrecipField.Mod pm) {
        double humidity01 = clamp(hum * 0.5 + 0.5, 0.0, 1.0);
        double base = humidity01 * LatPrecipProfile.at(lat);
        double tempGate = 0.55 + 0.45 * ((temp + 1.0) * 0.5);
        double v = base * (1.0 + pm.orographicGain()) * (1.0 - pm.shadowLoss()) * tempGate;
        return clamp(v, 0.0, 1.5);
    }

    /**
     * 湿地潜力 [0,1]（★ 2026-12-23，参考 FreeTerraForged 的“低地/近水/成斑块”观感，
     * 但只用 B 场可用输入，不触发侵蚀/水文）：低海拔陆上平原 × 高湿/高降水 × 非严寒 ×
     * 低频湿地噪声斑块。群系分类据此产出 {@code swamp}/{@code mangrove_swamp}；
     * 本字段不参与高度，故 P1 高度资产不变。
     */
    private double wetlandPotential(BaseColumn c, double x, double z) {
        if (!(c.e > 0.0) || c.e >= 0.28 || c.terrainType == null) return 0.0;
        double plain;
        if (c.typeWeights != null && c.typeWeights.length > TerrainClass.PLAIN.ordinal()) {
            plain = smoothstep(0.08, 0.30, c.typeWeights[TerrainClass.PLAIN.ordinal()]);
        } else {
            plain = c.terrainType == TerrainClass.PLAIN ? 1.0 : 0.0;
        }
        if (plain <= 0.0) return 0.0;
        double elev = 1.0 - smoothstep(0.12, 0.28, c.e);
        double humid = smoothstep(-0.40, 0.05, c.humidity)
                * smoothstep(0.10, 0.45, c.precipitation);
        double warm = smoothstep(-0.35, -0.05, c.temperature);
        if (humid <= 0.0 || warm <= 0.0) return 0.0;
        // 用域扭曲 + 两级噪声形成大小不一的湿地斑块：宽带控制分布，
        // 细噪声让边缘破碎（否则会是一整条平滑低地带）。
        double wx = x + regionWarp.compute(x * 0.9 + 17.0, z * 0.9 - 31.0) * 55.0;
        double wz = z + regionWarp.compute(x * 0.9 - 53.0, z * 0.9 + 71.0) * 55.0;
        double raw = wetlandNoise.compute(wx, wz) * 0.75 + wetlandDetailNoise.compute(x, z) * 0.25;
        double patch = smoothstep(0.10, 0.55, raw);
        return elev * plain * humid * warm * patch;
    }

    private static double smoothstep(double e0, double e1, double x) {
        double t = clamp((x - e0) / Math.max(1e-9, e1 - e0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
