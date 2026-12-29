package com.geogenesis.config;

import com.geogenesis.worldgen.climate.ClimateThresholds;

/**
 * 应用层气候阈值适配器：把 Forge 配置读成纯 Java {@link ClimateThresholds} 快照。
 * 核心 ({@code worldgen.climate}) 不再直接读取 {@code GeoGenesisConfig} / Forge 类型。
 */
public final class ClimateConfigAdapter {
    private ClimateConfigAdapter() { }

    /** 从当前配置构建快照；配置未加载/不可用时与旧 ConfigSafe 回退值逐项一致。 */
    public static ClimateThresholds snapshot() {
        GeoGenesisConfig c = GeoGenesisConfig.INSTANCE;
        if (c == null) return ClimateThresholds.defaults();
        return new ClimateThresholds(
                ConfigSafe.dbl(c.tempFrozenThreshold, -0.6),
                ConfigSafe.dbl(c.tempColdThreshold, -0.2),
                ConfigSafe.dbl(c.tempWarmThreshold, 0.2),
                ConfigSafe.dbl(c.tempHotThreshold, 0.5),
                ConfigSafe.dbl(c.humidityDryThreshold, -0.3),
                ConfigSafe.dbl(c.humiditySemiThreshold, 0.0),
                ConfigSafe.dbl(c.humidityWetThreshold, 0.3),
                ConfigSafe.dbl(c.continentDeepOceanThreshold, -0.6),
                ConfigSafe.dbl(c.continentNearOceanThreshold, -0.3),
                ConfigSafe.dbl(c.continentCoastThreshold, -0.1),
                ConfigSafe.dbl(c.continentTransitionalThreshold, 0.1),
                ConfigSafe.dbl(c.continentNearInlandThreshold, 0.35),
                ConfigSafe.dbl(c.continentInlandThreshold, 0.65));
    }

    /** 同步写入核心只读快照（配置加载/应用时调用）。 */
    public static void sync() {
        ClimateThresholds.setCurrent(snapshot());
    }
}
