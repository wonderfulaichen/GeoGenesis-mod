package com.geogenesis.worldgen.core;

import com.geogenesis.worldgen.climate.PrecipField;
import com.geogenesis.worldgen.climate.WindField;

/**
 * 基础世界计算参数快照；配置来源由应用端决定。
 *
 * <p>★ 2026-12-16：新增 {@code precip}（降水地形调制）。核心只吃这份不可变快照，
 * 不读 Forge 配置 —— 应用层由 {@code BaseWorldConfigAdapter} 组装。</p>
 */
public record BaseWorldSettings(double temperatureInfluence, double humidityInfluence,
                                double continentInfluence, WindField.Params wind,
                                PrecipField.Params precip, double biomeLocalWeight,
                                double biomeWindVariantThreshold) {
    public static BaseWorldSettings defaults() {
        return new BaseWorldSettings(1.0, 1.0, 1.0,
                WindField.Params.defaults(), PrecipField.Params.defaults(), 0.45, 0.62);
    }
}
