package com.geogenesis.config;

import com.geogenesis.worldgen.process.ComputeBudget;

/**
 * 把配置页「性能」键与世界纵向键同步到纯 Java 核心（ComputeBudget / WorldHeightSettings）。
 *
 * <p>只在应用层调用（配置加载/应用、地形运行时创建、预览重建），
 * 核心层不依赖 Forge 配置；配置未加载时安全回退（探针/独立预览）。</p>
 */
public final class PerformanceSettings {

    private PerformanceSettings() { }

    public static void sync() {
        GeoGenesisConfig c = GeoGenesisConfig.INSTANCE;
        if (c == null) return;
        ComputeBudget.setConfigured(
                ConfigSafe.i32(c.previewWorkers, 0),
                ConfigSafe.i32(c.hydroSolveThreads, 0),
                ConfigSafe.i32(c.processWorkers, 0),
                ConfigSafe.i32(c.previewChunksPerScan, 128));
        com.geogenesis.worldgen.generator.WorldHeightSettings.setConfigured(
                ConfigSafe.i32(c.minY, -64),
                ConfigSafe.i32(c.maxY, 512),
                ConfigSafe.i32(c.seaLevel, 63));
    }
}
