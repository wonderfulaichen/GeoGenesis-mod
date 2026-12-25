package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.Locale;

/**
 * V2 站点类型布局板界对齐诊断（2026-12-25）：同点比较
 * {@link V2InfiniteTerrain#siteLayout}（当前未扭曲构造采样）与
 * {@link V2InfiniteTerrain#siteLayoutWarped}（与高度/地壳同源的 V2 扭曲板界）。
 * 只读量化差异，不改默认产出。
 */
public final class V2SiteWarpMismatchProbe {
    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        TerrainParams params = TerrainParams.defaults();
        TectonicField tectonic = new TectonicField(seed, params,
                TectonicField.Parameters.v2ReferenceParameters());
        double hs = params.horizontalScale();
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(seed, tectonic, hs);
        double reach = 1200.0 * hs; // MorphTerrainSampler.REGION_SCALE * SITE_REACH_FRACTION * hs
        final int n = 41;
        final double step = 2_000.0; // blocks
        int total = 0, anyDiff = 0, bigDiff = 0, noneFlip = 0, catDiff = 0;
        double sumAbs = 0, maxAbs = 0;
        StringBuilder samples = new StringBuilder();
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                double x = (ix - n / 2) * step;
                double z = (iz - n / 2) * step;
                V2InfiniteUpliftField.Layout a = terrain.siteLayout(x, z, reach);
                V2InfiniteUpliftField.Layout b = terrain.siteLayoutWarped(x, z, reach);
                total++;
                double d = Math.max(Math.abs(a.orogen() - b.orogen()),
                        Math.max(Math.abs(a.collision() - b.collision()),
                                Math.abs(a.rift() - b.rift())));
                sumAbs += d;
                maxAbs = Math.max(maxAbs, d);
                if (d > 1e-6) anyDiff++;
                if (d > 0.05) bigDiff++;
                boolean aNone = a.orogen() == 0 && a.collision() == 0 && a.rift() == 0;
                boolean bNone = b.orogen() == 0 && b.collision() == 0 && b.rift() == 0;
                if (aNone != bNone) noneFlip++;
                if (maxIdx(a) != maxIdx(b)) catDiff++;
                if (d > 0.05 && samples.length() < 240) {
                    samples.append(String.format(Locale.ROOT, "  x=%.0f z=%.0f maxAbs=%.3f a=(%.2f,%.2f,%.2f) b=(%.2f,%.2f,%.2f)%n",
                            x, z, d, a.orogen(), a.collision(), a.rift(), b.orogen(), b.collision(), b.rift()));
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "V2SiteWarpMismatchProbe seed=%d grid=%dx%d step=%.0fblocks total=%d anyDiff=%d (%.1f%%) bigDiff>0.05=%d (%.1f%%) noneFlip=%d catDiff=%d meanAbs=%.4f maxAbs=%.4f%n",
                seed, n, n, step, total, anyDiff, 100.0 * anyDiff / total,
                bigDiff, 100.0 * bigDiff / total, noneFlip, catDiff, sumAbs / total, maxAbs);
        System.out.print(samples);
    }

    private static int maxIdx(V2InfiniteUpliftField.Layout l) {
        double max = Math.max(l.orogen(), Math.max(l.collision(), l.rift()));
        if (max <= 0.0) return -1;
        if (l.orogen() == max) return 0;
        return l.collision() == max ? 1 : 2;
    }

    private V2SiteWarpMismatchProbe() { }
}
