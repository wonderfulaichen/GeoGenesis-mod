package com.geogenesis.client.preview;

import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.hydrology.model.ModelHydrologyProvider;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.surface.PostProcess;
import com.geogenesis.worldgen.surface.WeatheringField;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.TerrainParams;

/**
 * 预览磁盘缓存的唯一键源。
 *
 * <p>游戏内配置屏与独立预览窗口必须用同一个键：参数、配置指纹、水文策略、
 * 地形算法/高度剖面、侵蚀开关、后处理位与 schema 版本共同隔离缓存。
 * 此前公式写在 {@link PreviewDisplay} 私有方法里，独立窗口无法复用 ⇒ 两条链的
 * 磁盘缓存天然不共享。抽到这里后两个应用层窗口调用同一个函数，游戏内行为不变。</p>
 */
public final class PreviewCacheKeys {
    /**
     * 预览缓存 schema。改动地形/水文/后处理默认产出时必须递增。
     * 现值与 {@link PreviewDisplay} 调用处一致（2026-12-13 = 222）。
     */
    public static final int SCHEMA_VERSION = 222;

    private PreviewCacheKeys() { }

    /** 与 {@code PreviewDisplay.cacheSchemaHash} 原公式逐位相同。 */
    public static long of(TerrainParams params, GeoGenesisTerrain terrain) {
        long cfg = GeoGenesisConfig.configFingerprint();
        long strategy = ModelHydrologyProvider.outputStrategyFingerprint();
        long algorithm = terrain.usesMorphBase()
                ? (terrain.generator().baseProfileUsesV2Provider() ? 2L : 1L)
                : 0L;
        long height = terrain.heightCurve().profile().hashCode();
        long terminal = ProcessContext.terminalDepositDefault() ? 1L : 0L;
        long regolith = ProcessContext.regolithErosionDefault() ? 1L : 0L;
        long flatCoverage = ProcessContext.flatCoverageDefault() ? 1L : 0L;
        long climate = ProcessContext.erosionClimateDefault() ? 1L : 0L;
        long hash = (((((((params.hashCode() * 31L + cfg) * 31L + strategy) * 31L + algorithm) * 31L
                + height) * 31L + terminal) * 31L + regolith) * 31L + flatCoverage) * 31L
                + SCHEMA_VERSION;
        long post = (PostProcess.ON ? 1L : 0L)
                + (ProcessContext.surfaceTileDefault() ? 2L : 0L)
                + (ProcessContext.windErosionDefault() ? 4L : 0L)
                + (ProcessContext.grainTransportDefault() ? 8L : 0L)
                + (ProcessContext.basinSedimentDefault() ? 16L : 0L)
                + (WeatheringField.DRY_SAND_SUPPLY ? 32L : 0L)
                + (PostProcess.on("geogenesis.surfaceCover") ? 64L : 0L);
        hash = hash * 31L + post;
        return climate != 0L ? hash * 31L + 1L : hash;
    }
}
