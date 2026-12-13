package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.surface.SurfaceTile;

import java.util.function.DoubleBinaryOperator;

/**
 * 预览专用：把生产 {@code ParticleTile} 的一个 48wu owner 加载成只读 {@link SurfaceTile}。
 *
 * <p>仅给 `runPreview` 的小片林视图与诊断用；不改变生产默认，也不进入渲染/存档路径。
 * 运行上下文由调用方（应用层预览）装配并传入，本类不读 Forge 配置，
 * 因此可留在核心/运行层的纯度闭包内。</p>
 */
public final class SurfaceTileWindowLoader {

    /** {@code snowLineE} 由运行层提供，预览据此构建 {@code SurfaceVisualInput}。 */
    public record Loaded(SurfaceTile tile, DoubleBinaryOperator snowLineE) {
    }

    private SurfaceTileWindowLoader() {
    }

    public static Loaded load(int cx, int cz, ProcessContext ctx) {
        int ox = Math.floorDiv(cx, 48) * 48;
        int oz = Math.floorDiv(cz, 48) * 48;
        ParticleTile tile = ParticleTile.build(ctx, new TileGeometry.Owner(ox, oz),
                () -> false, "surface=preview-window");
        SurfaceTile surface = tile.surface();
        if (surface == null) {
            throw new IllegalStateException(
                    "SurfaceTile=null（预览加载需要 geogenesis.surfaceTile=true）");
        }
        return new Loaded(surface, ctx::snowLineE);
    }
}
