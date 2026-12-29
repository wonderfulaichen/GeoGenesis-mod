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
    /** V2 洋壳岩序/层厚按 V2 年龄派生（开关开时启用；关闭臂用 btype 序列）。 */
    private final boolean v2RockSequence;
    private final Noise tempWarp, humidityNoise, regionWarp, oasisNoise, wetlandNoise, wetlandDetailNoise;
    private final Noise poolBig, poolMid, poolSmall;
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
        this(seed, params, HeightProfile.range(minY, maxY, params.seaLevel()), settings);
    }

    public BaseWorldSampler(long seed, TerrainParams params, HeightProfile heightProfile,
                            BaseWorldSettings settings) {
        this.params = params;
        this.settings = settings;
        // 整体层提供者由 MorphTerrainSampler 用其自有的 V2 构造骨架统一创建。
        terrain = new MorphTerrainSampler(seed, params, heightProfile);
        // 岩层/岩性构造采样由 terrain.productionTectonicSample 统一出口（与地形同源）。
        strata = new StratumField(seed);
        v2RockSequence = MorphTerrainSampler.v2RockSequenceEnabled();
        tempFreq = 1.0 / params.latitudeScale();
        regionSize = params.climateRegionSize();
        tempWarp = new Frequency(new Simplex(501), 1.0 / params.tempWarpScale());
        humidityNoise = new Frequency(new Simplex(502), 1.0 / params.humidityScale());
        regionWarp = new Frequency(new Simplex(503), 1.0 / (regionSize * 1.5));
        oasisNoise = new Frequency(new Simplex(504), 1.0 / (regionSize * 0.75));
        wetlandNoise = new Frequency(new Simplex(505), 1.0 / Math.max(64.0, regionSize * 0.60));
        wetlandDetailNoise = new Frequency(new Simplex(506), 1.0 / Math.max(32.0, regionSize * 0.22));
        // 湿地丘-洼（WETLAND_POOLS）：多尺度碗形坑（波长单位 wu；1 wu = hs blocks）
        poolBig = new Frequency(new Simplex(507), 1.0 / 20.0);
        poolMid = new Frequency(new Simplex(508), 1.0 / 10.0);
        poolSmall = new Frequency(new Simplex(509), 1.0 / 5.0);
        Noises.seedAll(tempWarp, seed, 0);
        Noises.seedAll(humidityNoise, seed, 0);
        Noises.seedAll(regionWarp, seed, 0);
        Noises.seedAll(oasisNoise, seed, 0);
        Noises.seedAll(wetlandNoise, seed, 0);
        Noises.seedAll(wetlandDetailNoise, seed, 0);
        Noises.seedAll(poolBig, seed, 0);
        Noises.seedAll(poolMid, seed, 0);
        Noises.seedAll(poolSmall, seed, 0);
        regions = new ClimateRegion(regionSize);
        regions.seed(seed);
        // 降水地形调制复用本类 sampleE 缓存（而非 terrain::height 直接绕过缓存重复求值）；
        // PrecipField 构造期不回调 height，sampleCache 在构造末赋值，回调只会在 sample() 后发生。
        precipitation = new PrecipField(seed, this::height, params.latitudeScale(),
                settings.precip(), settings.wind(), terrain.heightCurve().seaLevelY());
        sampleCache = SAMPLE_CACHE
                ? new java.util.concurrent.atomic.AtomicReferenceArray<>(CACHE_SIZE) : null;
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

    /** 生产唯一出露岩性入口：V2 年龄序列或 btype 序列（开关关闭臂；岩层号 floorMod 一致）。 */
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

    /**
     * ★ 2026-12-28：群系/展示气候的两极叠加（<b>只在 CellGenerator.sample 生成 Cell 时调用</b>；
     * 不参与 {#sample} 的物理降水/风化/侵蚀输入，保住地形、水文与既有资产逐位不变）。
     *
     * <p>物理气候的纬度周期 6000 wu（极地约 1.88 万 blocks）对 MC 探索尺度过大，Observations 显示
     * 出生点周边温度十分位整片 9、群系全是热带；这里用独立 {@link #BIOME_LATITUDE_SCALE}=1000 wu
     * 重算 temperature/humidity/biomeType/snowLine，并给 humidity 叠加纬向降水廓线
     * （ITCZ 湿→副热带干→中纬湿→极地干），得到冷/热、干/湿两极明显的群系分布。</p>
     */
    public void applyBiomeClimateOverlay(BaseColumn c, double x, double z) {
        final double scale = BIOME_LATITUDE_SCALE;
        double lat01 = Latitude.latitude01(z, scale);
        double latPrecip = LatPrecipProfile.at(lat01);
        ClimateRegion.Sample reg = regions.sample(x + warpOffset(x, z), z + warpOffset(z, x));
        double moist01 = clamp(regionMoisture(reg) * 0.5 + 0.5, 0.0, 1.0);
        double regionTemp;
        if (reg.blend() <= 0.0) {
            regionTemp = temperatureAtScale(reg.centerX(), reg.centerZ(), scale);
        } else {
            double t1 = temperatureAtScale(reg.centerX(), reg.centerZ(), scale);
            double t2 = temperatureAtScale(reg.centerX2(), reg.centerZ2(), scale);
            regionTemp = t1 + (t2 - t1) * reg.blend();
        }
        double regionTemp01 = clamp(regionTemp * 0.5 + 0.5, 0.0, 1.0);
        double regionPrecip = clamp(moist01 * latPrecip / 0.70, 0.0, 1.0);

        double temp = temperatureAtScale(x, z, scale);
        temp *= 0.85 + 0.15 * clamp(c.continent * 1.5, 0.0, 1.0);
        temp -= elevationTempDrop(c.e);
        PrecipField.Mod pm = precipitation.at(x, z);
        temp += pm.foehnWarm() / 40.0;
        temp = clamp(temp, -1.0, 1.0);
        double hum = humidityNoise.compute(x, z) * 0.60;
        hum = continentMoisture(hum, c.continent);
        hum -= elevationMoistureDrop(c.e);
        hum += pm.waterMoist();
        // 湿度本身吃纬向降水廓线（干/湿两极）：此前只有降水含此因子，HUMIDITY 图层恒偏高。
        hum += 1.25 * (latPrecip - 0.75);
        hum = clamp(hum, -1.0, 1.0);
        c.temperature = clamp(temp * settings.temperatureInfluence(), -1.0, 1.0);
        c.humidity = clamp(hum * settings.humidityInfluence(), -1.0, 1.0);
        c.precipitation = precipitationFrom(c.humidity, c.temperature, lat01, pm);
        double localTemp01 = clamp(c.temperature * 0.5 + 0.5, 0.0, 1.0);
        double localMoist01 = clamp(c.precipitation / 1.5, 0.0, 1.0);
        double localW = clamp(settings.biomeLocalWeight(), 0.0, 0.9);
        double regionW = 1.0 - localW;
        double biomeTemp01 = clamp(regionW * regionTemp01 + localW * localTemp01, 0.0, 1.0);
        double biomeMoist01 = clamp(regionW * regionPrecip + localW * localMoist01, 0.0, 1.0);
        c.biomeType = WhittakerType.classify(biomeTemp01, biomeMoist01);
        c.snowLineE = snowLineE(c.temperature, c.humidity);
        c.snow = isSnow(c.e, c.snowLineE, c.temperature);
    }

    /** 群系气候的独立纬度尺度（wu；2026-12-28 两极化：极地约 3140 blocks）。
     *  只影响 Cell 群系展示，不改变物理降水/侵蚀的 6000 wu 纬度周期。 */
    public static final double BIOME_LATITUDE_SCALE = 1000.0;

    private double temperatureAtScale(double x, double z, double latScale) {
        double lat = Latitude.latitude01(z, latScale);
        return (1.0 - 2.0 * lat) + tempWarp.compute(x, z) * 0.15;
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
        // ★ 2026-12-28：湿地必须看地形高度/相对低洼，不能只用绝对 e。
        //   V2 下 e=0.25 ≈ 海平面以上 50+ blocks（实机 Y≈121），绝对 e<0.28 的“低地”在山腰也成立。
        //   现实沼泽 = 近海低地或局部洼地 + 排水不畅的平缓地面；山坡/台地不当湿地。
        double h0 = height(x, z);
        double sea = terrain.heightCurve().seaLevelY();
        double aboveSea = h0 - sea;
        // 近海低地：海平面以上 ~25 blocks 内满幅，40 blocks 以上不再算湿地。
        double lowland = 1.0 - smoothstep(25.0, 40.0, aboveSea);
        double avg16 = (height(x + 16.0, z) + height(x - 16.0, z)
                + height(x, z + 16.0) + height(x, z - 16.0)) * 0.25;
        // 高地湿地只允许明显低于周边的谷底（洼深 2 blocks 起、6 blocks 满幅），且距海 30~45 blocks 以上不再算。
        double depression = smoothstep(2.0, 6.0, avg16 - h0);
        double highValley = depression * (1.0 - smoothstep(30.0, 45.0, aboveSea));
        lowland = Math.max(lowland, highValley);
        if (lowland <= 0.0) return 0.0;
        double slope = Math.hypot(
                height(x + 2.0, z) - height(x - 2.0, z),
                height(x, z + 2.0) - height(x, z - 2.0)) / (4.0 * params.horizontalScale());
        double flat = 1.0 - smoothstep(0.18, 0.45, slope);
        if (flat <= 0.0) return 0.0;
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
        return elev * plain * humid * warm * patch * lowland * flat;
    }

    // ====================================================================
    // 湿地丘-洼（2026-12-27，WETLAND_POOLS）：按现实沼泽成因的水潭——地形本身的洼地积水
    // ====================================================================
    /**
     * 开关（默认开；{@code -Dgeogenesis.wetlandPools=false} 为 A/B 关闭臂）。
     *
     * <p>真实沼泽的积水潭 = 低洼平地（排水不畅、高地下水位）上的地表洼地：水填到坑缘、坑有多大
     * 多深由地形决定。本场在湿地带内的<b>平坦低地</b>上叠加多尺度丘-洼（木丘/洼坑）微地形，
     * 位置/大小/深浅由世界坐标确定。坑是真实地形凹陷 ⇒ 水文块级"逃逸高程"积水
     * （ModelHydrologyProvider.ShoreFloodBuilder#buildWetlandPools）按 minimax 水面填到坑缘/
     * 邻接河湖海面；河/湖基线几何不吃洼深（洼深只进终态地表与积水坑计划）。</p>
     *
     * <p>取代 2026-12-23 的"水膜"补丁（逐列下挖 1~2 格、水面 = floor(地)+0.9，无盆地/无水位）。
     * 地貌闸门：只在基础坡度 ≤0.22 满幅 / ≥0.50 收 0 的平地成坑（坡地坑会与低处河道/海面成墙），
     * 坑底不低于海平面 +1.5 格。</p>
     */
    public static final boolean WETLAND_POOLS =
            !"false".equals(System.getProperty("geogenesis.wetlandPools"));
    /**
     * 沼泽群系门槛（{@code cell.wetland >= 此值} ⇒ swamp / mangrove_swamp）。
     * ★ 2026-12-28：积水坑闸门与群系必须同源；{@code BiomeClassifier} 与
     * {@link #wetlandPoolGate} 都引用本常量，避免群系与潭水各用一套阈值而错位。
     */
    public static final double WETLAND_BIOME_THRESHOLD = 0.03;
    /** 湿地闸门粗格（wu）：wetland 场斑块尺度数十~上百 wu，粗格双线性足够（16 wu = 32 blocks）。 */
    private static final double POOL_GATE_LATTICE = 16.0;

    /** 粗格点湿地值（{@code sample().wetland}）直接映射缓存（纯缓存，产出不变）。 */
    private final java.util.concurrent.ConcurrentHashMap<Long, Double> poolGateCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 湿地洼地深度（blocks，≥0）。{@code x,z} 为 wu 坐标。
     * 三尺度碗形坑：大坑（波长 20 wu = 40 blocks）· 中坑（10 wu = 20 blocks）· 小坑（5 wu = 10 blocks），
     * 边缘 smoothstep 收 0（坑缘清晰、坑间留木丘干地）；深度叠加使大小深浅不一。
     * 不用 3 wu 高频小坑（天然尺度仅 1~2 blocks，会在侵蚀微起伏上产单格水点）；小坑最低 5 wu（10 blocks）。
     */
    public double wetlandHollow(double x, double z) {
        if (!WETLAND_POOLS) return 0.0;
        double gate = wetlandPoolGate(x, z);
        if (gate <= 0.0) return 0.0;
        double flat = wetlandFlatness(x, z);
        if (flat <= 0.0) return 0.0;
        double depth = 4.2 * poolBowl(poolBig.compute(x, z), -0.10, 0.32)
                + 2.4 * poolBowl(poolMid.compute(x, z), -0.25, 0.30)
                + 1.5 * poolBowl(poolSmall.compute(x, z), -0.25, 0.30);
        // 坑底不得挖到海平面以下（留 1.5 块余量）：沿海湿地洼坑由海面/水位机制接管，
        // 不让洼深把陆地直接压成"海床洞"（会与海面/河面判据打架）。
        double room = height(x, z) - terrain.heightCurve().seaLevelY() - 1.5;
        if (depth > room) depth = Math.max(0.0, room);
        return gate * flat * depth;
    }

    /**
     * 沼泽成因地貌闸门（0..1）：真实积水潭只在<b>排水不畅的平地</b>上形成；坡地上的"坑"一侧敞开、
     * 会与低处河道/海面形成水位落差墙（2026-12-27 实测：沼泽窗 29 对落差墙/7 对干墙几乎全在
     * 基础坡度 &gt; 0.5 的坡地坑上）。用 B 高度 ±2 wu 差分测坡度（blocks/block）：≤0.22 满幅，
     * ≥0.50 收 0，中间 smoothstep。
     */
    private double wetlandFlatness(double x, double z) {
        double hs = Math.max(0.01, params.horizontalScale());
        double dx = height(x + 2.0, z) - height(x - 2.0, z);
        double dz = height(x, z + 2.0) - height(x, z - 2.0);
        double slope = Math.hypot(dx, dz) / (4.0 * hs);
        return 1.0 - smoothstep(0.22, 0.50, slope);
    }

    /** 碗形：n ≥ cut 时 0（坑缘外），n ≤ cut − width 时 1（坑底），中间 smoothstep。 */
    private static double poolBowl(double n, double cut, double width) {
        double s = clamp((cut - n) / Math.max(1e-9, width), 0.0, 1.0);
        return s * s * (3.0 - 2.0 * s);
    }

    /**
     * 湿地闸门 0..1：粗格双线性 wetland 场 + smoothstep。
     * 与沼泽群系同阈值起算（{@link #WETLAND_BIOME_THRESHOLD}），群系核心区内平滑到满幅
     * （+0.12）：沼泽群系边缘即开始有浅坑、核心区满幅成潭，不再出现"群系是沼泽但闸门为 0"。
     */
    private double wetlandPoolGate(double x, double z) {
        double fx = x / POOL_GATE_LATTICE, fz = z / POOL_GATE_LATTICE;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        double w00 = poolGateLattice(ix, iz), w10 = poolGateLattice(ix + 1, iz);
        double w01 = poolGateLattice(ix, iz + 1), w11 = poolGateLattice(ix + 1, iz + 1);
        double w = (w00 * (1.0 - tx) + w10 * tx) * (1.0 - tz)
                + (w01 * (1.0 - tx) + w11 * tx) * tz;
        return smoothstep(WETLAND_BIOME_THRESHOLD, WETLAND_BIOME_THRESHOLD + 0.12, w);
    }

    private double poolGateLattice(int ix, int iz) {
        long key = (((long) ix) << 32) ^ (iz & 0xFFFFFFFFL);
        Double v = poolGateCache.get(key);
        if (v != null) return v;
        double w = sample(ix * POOL_GATE_LATTICE, iz * POOL_GATE_LATTICE).wetland;
        if (poolGateCache.size() > 65536) poolGateCache.clear();
        poolGateCache.put(key, w);
        return w;
    }

    private static double smoothstep(double e0, double e1, double x) {
        double t = clamp((x - e0) / Math.max(1e-9, e1 - e0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
