package com.geogenesis.worldgen.climate;

/**
 * 气候分类阈值快照（纯 Java，无 Forge 依赖）。
 *
 * <p>由应用层配置适配器在配置加载/应用时调用 {@link #setCurrent} 注入；
 * 核心的 {@link Climate}/{@link ClimateZone} 只读该不可变快照，
 * 不再直接 import {@code GeoGenesisConfig} / Forge 类型。未注入时使用
 * {@link #defaults()}（与旧 ConfigSafe 未加载回退值逐项一致）。</p>
 */
public record ClimateThresholds(
        double tempFrozen, double tempCold, double tempWarm, double tempHot,
        double humidityDry, double humiditySemi, double humidityWet,
        double continentDeepOcean, double continentNearOcean, double continentCoast,
        double continentTransitional, double continentNearInland, double continentInland) {

    private static final ClimateThresholds DEFAULTS = new ClimateThresholds(
            -0.6, -0.2, 0.2, 0.5,
            -0.3, 0.0, 0.3,
            -0.6, -0.3, -0.1, 0.1, 0.35, 0.65);

    private static volatile ClimateThresholds current = DEFAULTS;

    public static ClimateThresholds defaults() { return DEFAULTS; }

    public static ClimateThresholds current() { return current; }

    /** 应用层注入；传 null 回退默认。不可变快照引用，写后对读线程安全可见。 */
    public static void setCurrent(ClimateThresholds thresholds) {
        current = thresholds == null ? DEFAULTS : thresholds;
    }

    public ClimateSpline tempSpline() {
        return ClimateSpline.temperature(tempFrozen, tempCold, tempWarm, tempHot);
    }

    public ClimateSpline humSpline() {
        return ClimateSpline.humidity(humidityDry, humiditySemi, humidityWet);
    }

    public ClimateSpline contSpline() {
        return ClimateSpline.continentality(continentDeepOcean, continentNearOcean, continentCoast,
                continentTransitional, continentNearInland, continentInland);
    }
}
