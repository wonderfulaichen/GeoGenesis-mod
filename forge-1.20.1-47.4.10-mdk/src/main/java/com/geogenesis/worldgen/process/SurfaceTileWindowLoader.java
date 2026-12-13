package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.function.DoubleBinaryOperator;

/**
 * 预览专用：把生产 {@code ParticleTile} 的一个 48wu owner 加载成只读 {@link SurfaceTile}。
 *
 * <p>仅给 `runPreview` 的小片林视图与诊断用；不改变生产默认，也不进入渲染/存档路径。
 * {@code TerrainParams} 由调用方（预览窗口）传入，避免主源集依赖诊断配置读取器。</p>
 */
public final class SurfaceTileWindowLoader {

    /** {@code snowLineE} 由运行层提供，预览据此构建 {@code SurfaceVisualInput}。 */
    public record Loaded(SurfaceTile tile, DoubleBinaryOperator snowLineE) {
    }

    private SurfaceTileWindowLoader() {
    }

    public static Loaded load(int cx, int cz, long seed, TerrainParams params) {
        int ox = Math.floorDiv(cx, 48) * 48;
        int oz = Math.floorDiv(cz, 48) * 48;
        ProcessContext ctx = context(seed, params, HeightProfile.v2());
        ParticleTile tile = ParticleTile.build(ctx, new TileGeometry.Owner(ox, oz),
                () -> false, "surface=preview-window");
        SurfaceTile surface = tile.surface();
        if (surface == null) {
            throw new IllegalStateException(
                    "SurfaceTile=null（预览加载需要 geogenesis.surfaceTile=true）");
        }
        return new Loaded(surface, ctx::snowLineE);
    }

    private static ProcessContext context(long seed, TerrainParams params, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(seed, "surface-preview-window", params,
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "preview:surface-window", profile);
        return new ProcessContext(def);
    }
}
