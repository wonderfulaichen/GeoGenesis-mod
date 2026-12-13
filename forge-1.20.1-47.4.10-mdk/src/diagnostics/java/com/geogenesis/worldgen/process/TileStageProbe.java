package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.Locale;

/**
 * tile 构建分段计时（诊断）：
 * {@code ParticleTile.buildInternal} 的 inputNs / kernelNs / buildNs。
 *
 * <p>stutterDiag 打开时 {@code ParticleTile} 才记录这三段；本探针在类加载前设置属性。
 * 用于判断剩余冷启动成本是在 B 输入、侵蚀粒子核还是表面装配。</p>
 *
 * <p>用法：{@code gradlew runTileStageProbe [-PprobeArgs="ox,oz"]}。</p>
 */
public final class TileStageProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int OX = 44976, OZ = -4128;

    public static void main(String[] args) throws Exception {
        System.setProperty("geogenesis.stutterDiag", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int ox = a.length >= 1 ? Integer.parseInt(a[0]) : OX;
        int oz = a.length >= 2 ? Integer.parseInt(a[1]) : OZ;
        int count = a.length >= 3 ? Math.max(1, Math.min(16, Integer.parseInt(a[2]))) : 4;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            long c0 = System.nanoTime();
            ProcessContext ctx = context(config);
            long ctxMs = (System.nanoTime() - c0) / 1_000_000L;
            System.out.println("contextMs=" + ctxMs);
            try (BInputBlockCache cache = new BInputBlockCache(8192)) {
                double input = 0, kernel = 0, total = 0;
                for (int i = 0; i < count; i++) {
                    int x = ox + i * 48;
                    long t0 = System.nanoTime();
                    ParticleTile tile = ParticleTile.build(ctx, new TileGeometry.Owner(x, oz),
                            () -> false, "probe=tile-stage", cache);
                    long ms = (System.nanoTime() - t0) / 1_000_000L;
                    input += tile.inputNs / 1e6;
                    kernel += tile.kernelNs / 1e6;
                    total += tile.buildNs / 1e6;
                    System.out.printf(Locale.ROOT,
                            "owner=%d,%d wallMs=%d inputMs=%.1f kernelMs=%.1f buildMs=%.1f%n",
                            x, oz, ms, tile.inputNs / 1e6, tile.kernelNs / 1e6, tile.buildNs / 1e6);
                }
                System.out.printf(Locale.ROOT,
                        "tiles=%d avgInputMs=%.1f avgKernelMs=%.1f avgBuildMs=%.1f cache=%s%n",
                        count, input / count, kernel / count, total / count, cache.stats());
            }
        }
    }

    private static ProcessContext context(TerrainProbeConfig config) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(SEED, "tile-stage", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:tile-stage", profile);
        return new ProcessContext(def);
    }
}
