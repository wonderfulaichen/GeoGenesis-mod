package com.geogenesis.worldgen.generator;

import com.geogenesis.worldgen.terrain.HeightProfile;

/**
 * 由配置构建「新世界」的世界纵向设置（纯 Java 核心，不依赖 MC/Forge）。
 *
 * <p>应用层 {@code PerformanceSettings.sync()} 把配置页的 minY/maxY/seaLevel 注入这里；
 * 未注入时使用 v2-512 默认值。已创建世界使用存档中持久化的 profile，不受影响。</p>
 */
public final class WorldHeightSettings {

    public static final int WORLD_MIN_MIN = -256;
    public static final int WORLD_MIN_MAX = 0;
    public static final int WORLD_MAX_MIN = 128;
    public static final int WORLD_MAX_MAX = 1024;
    public static final int SURFACE_TOP_MARGIN = 16;
    public static final int DEFAULT_OCEAN_DEPTH = 43;

    private static volatile int configuredMinY = -64;
    private static volatile int configuredMaxY = 512;
    private static volatile int configuredSeaLevel = 63;

    private WorldHeightSettings() { }

    /** 由应用层配置加载/应用写入。 */
    public static void setConfigured(int minY, int maxY, int seaLevel) {
        configuredMinY = minY;
        configuredMaxY = maxY;
        configuredSeaLevel = seaLevel;
    }

    /** 静态配置快照（新建世界纵向范围）。 */
    public record Snapshot(int minY, int maxY, int seaLevel) { }

    public static Snapshot snapshot() {
        return new Snapshot(configuredMinY, configuredMaxY, configuredSeaLevel);
    }

    public static void restore(Snapshot s) {
        if (s == null) return;
        configuredMinY = s.minY();
        configuredMaxY = s.maxY();
        configuredSeaLevel = s.seaLevel();
    }

    /** 当前配置对应的新建世界 profile（并按 16 对齐）。 */
    public static HeightProfile current() {
        return fromValues(configuredMinY, configuredMaxY, configuredSeaLevel);
    }

    public static HeightProfile fromValues(int rawMinY, int rawMaxY, int rawSeaLevel) {
        int minY = snap16(Math.max(WORLD_MIN_MIN, Math.min(WORLD_MIN_MAX, rawMinY)));
        int maxY = snap16(Math.max(WORLD_MAX_MIN, Math.min(WORLD_MAX_MAX, rawMaxY)));
        if (maxY - minY < 64) maxY = minY + 64;
        if (maxY > WORLD_MAX_MAX) maxY = WORLD_MAX_MAX;
        int sea = Math.max(minY + 8, Math.min(maxY - 17, rawSeaLevel));
        int surfaceMax = maxY - SURFACE_TOP_MARGIN;
        int surfaceMin = Math.max(minY, sea - DEFAULT_OCEAN_DEPTH);
        if (surfaceMin >= surfaceMax) surfaceMin = Math.max(minY, surfaceMax - 16);
        return HeightProfile.custom(minY, maxY, sea, surfaceMin, surfaceMax);
    }

    public static int snap16(int v) {
        return Math.floorDiv(v + 8, 16) * 16;
    }
}
