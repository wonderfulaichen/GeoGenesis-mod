package com.geogenesis.config;

import com.geogenesis.worldgen.climate.WindField;
import com.geogenesis.worldgen.core.BaseWorldSettings;

/** Forge配置到纯Java参数快照；核心不读取全局配置。 */
public final class BaseWorldConfigAdapter {
    private BaseWorldConfigAdapter() { }

    public static BaseWorldSettings snapshot() {
        // 兜底同步气候阈值快照：确保任何建世界/预览路径都使用当前配置值。
        ClimateConfigAdapter.sync();
        GeoGenesisConfig c = GeoGenesisConfig.INSTANCE;
        if (c == null) return BaseWorldSettings.defaults();
        WindField.Params d = WindField.Params.defaults();
        double anomalyScale = ConfigSafe.dbl(c.windAnomalyScale, 900.0);
        WindField.Params wind = new WindField.Params(
                ConfigSafe.dbl(c.windCoriolisF, d.coriolisF()),
                ConfigSafe.dbl(c.windFrictionAngleDeg, d.frictionAngleDeg()),
                ConfigSafe.dbl(c.windSpeedGain, d.speedGain()),
                ConfigSafe.dbl(c.windItczHalfWidth, d.itczHalfWidth()),
                ConfigSafe.dbl(c.windAnomalyAmp, d.anomalyAmp()),
                anomalyScale > 1.0 ? 1.0 / anomalyScale : d.anomalyFreq());
        return new BaseWorldSettings(ConfigSafe.dbl(c.tempInfluence, 1.0),
                ConfigSafe.dbl(c.humidityInfluence, 1.0),
                ConfigSafe.dbl(c.continentInfluence, 1.0),
                wind, precip(),
                ConfigSafe.dbl(c.biomeLocalWeight, 0.45),
                ConfigSafe.dbl(c.biomeWindVariantThreshold, 0.62));
    }

    /** 降水地形调制参数（PrecipField 生产消费：地形雨/雨影/焚风/海域回湿）。 */
    public static com.geogenesis.worldgen.climate.PrecipField.Params precip() {
        GeoGenesisConfig c = GeoGenesisConfig.INSTANCE;
        var d = com.geogenesis.worldgen.climate.PrecipField.Params.defaults();
        if (c == null) return d;
        return new com.geogenesis.worldgen.climate.PrecipField.Params(
                ConfigSafe.dbl(c.precipOroGain, d.oroGain()),
                d.oroRefRise(),
                ConfigSafe.dbl(c.precipShadowLoss, d.shadowMax()),
                d.shadowRef(),
                d.foehnK(),
                d.lapseDiff(),
                ConfigSafe.dbl(c.precipFoehnWarm, d.foehnMax()),
                ConfigSafe.dbl(c.precipSeaMoisture, d.moistGain()),
                d.upwindCells(),
                ConfigSafe.dbl(c.precipCellSize, d.cellSize()));
    }
}