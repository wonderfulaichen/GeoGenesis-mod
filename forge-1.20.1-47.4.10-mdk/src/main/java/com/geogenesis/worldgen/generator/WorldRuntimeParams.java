package com.geogenesis.worldgen.generator;

import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

/**
 * 世界级运行时参数持有（纯 Java 核心，不依赖 MC/Forge）。
 *
 * <p>由 {@link GeoGenesisGenerator} 在绑定/解绑世界时写入（归档参数 / 高度剖面 / morphBase）；
 * 提供快照/恢复以便同进程多世界与预览隔离。锁语义：调用方（{@code WORLD_LIFECYCLE} 监视器）
 * 负责串行化；本类字段 volatile 保证读可见性。</p>
 */
public final class WorldRuntimeParams {

    private static volatile TerrainParams params = null;
    private static volatile HeightProfile heightProfile = HeightProfile.legacy();
    private static volatile boolean morphBase = true;

    private WorldRuntimeParams() { }

    public static TerrainParams params() { return params; }

    public static void setParams(TerrainParams value) { params = value; }

    public static HeightProfile heightProfile() { return heightProfile; }

    public static void setHeightProfile(HeightProfile value) {
        heightProfile = value != null ? value : HeightProfile.legacy();
    }

    public static boolean morphBase() { return morphBase; }

    public static void setMorphBase(boolean value) { morphBase = value; }

    /** 回到未绑定世界时的默认值。 */
    public static void reset() {
        params = null;
        heightProfile = HeightProfile.legacy();
        morphBase = true;
    }

    /** 世界运行时参数快照。 */
    public record Snapshot(TerrainParams params, HeightProfile heightProfile, boolean morphBase) { }

    public static Snapshot snapshot() {
        return new Snapshot(params, heightProfile, morphBase);
    }

    public static void restore(Snapshot s) {
        if (s == null) return;
        params = s.params();
        heightProfile = s.heightProfile() != null ? s.heightProfile() : HeightProfile.legacy();
        morphBase = s.morphBase();
    }
}
