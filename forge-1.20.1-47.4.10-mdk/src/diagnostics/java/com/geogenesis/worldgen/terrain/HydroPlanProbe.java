package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.hydrology.HydrologyBlockCarvedColumn;
import com.geogenesis.worldgen.hydrology.HydrologyChunkEngine;

import java.util.List;
import java.util.Locale;

/**
 * R006 S0 实验一：只跑水文列计划（{@code calculateColumns}），<b>不建 tile</b>。
 *
 * <p>目的：区分 FullChainProbe 里水文段 28s 的两种解释——</p>
 * <ul>
 *   <li>“真实计算”：单独跑也要 ~28s；</li>
 *   <li>“与 tile / 地形缓存争用”：单独跑很快，串在侵蚀之后才被拖慢。</li>
 * </ul>
 *
 * <p>只读：不写块、不改生产。originalHeights 用与 {@code generateChunkBody} 相同的
 * {@code gen.sample(x,z).height}（侵蚀前 Y）。</p>
 *
 * <p>用法：{@code gradlew runHydroPlanProbe -PprobeArgs="seed cx cz n"}。</p>
 */
public final class HydroPlanProbe {

    public static void main(String[] args) {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : 9_139_912_035_078_620_160L;
        int cx = a.length >= 2 ? Integer.parseInt(a[1]) : 2811;
        int cz = a.length >= 3 ? Integer.parseInt(a[2]) : -258;
        int n = a.length >= 4 ? Math.max(1, Integer.parseInt(a[3])) : 5;

        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(tp, tp.minY(), tp.maxY(), true);
        gen.seed(seed);
        HydrologyChunkEngine hyd = new HydrologyChunkEngine(gen, 0L);
        hyd.setSeed(seed);

        long total = 0;
        var rt = gen.processRuntime();
        long t0 = System.nanoTime();
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int chunkX = cx + x, chunkZ = cz + z;
                double[] original = sampleOriginal(gen, chunkX, chunkZ);
                var before = rt == null ? null : rt.metrics();
                long c0 = System.nanoTime();
                List<HydrologyBlockCarvedColumn> cols = hyd.calculateColumns(chunkX, chunkZ, original);
                long ms = (System.nanoTime() - c0) / 1_000_000L;
                var after = rt == null ? null : rt.metrics();
                long built = before == null ? -1 : after.builds() - before.builds();
                total += ms;
                System.out.printf(Locale.ROOT, "chunk(%d,%d) columns=%d calcMs=%d tilesBuilt=%d%n",
                        chunkX, chunkZ, cols.size(), ms, built);
            }
        }
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;
        System.out.printf(Locale.ROOT,
                "=== HydroPlanProbe seed=%d %dx%d chunks calcTotalMs=%d wallMs=%d ===%n",
                seed, n, n, total, wallMs);
        if (rt != null) {
            var owners = rt.diagnosticCompletedOwners();
            if (!owners.isEmpty()) {
                int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                java.util.Set<Long> distinct = new java.util.HashSet<>();
                for (var o : owners) {
                    minX = Math.min(minX, o.x());
                    minZ = Math.min(minZ, o.z());
                    maxX = Math.max(maxX, o.x());
                    maxZ = Math.max(maxZ, o.z());
                    distinct.add(((long) o.x() << 32) ^ (o.z() & 0xffffffffL));
                }
                int spanX = (maxX - minX) / 48 + 1, spanZ = (maxZ - minZ) / 48 + 1;
                System.out.printf(Locale.ROOT,
                        "owners=%d distinct=%d rangeX=[%d,%d] rangeZ=[%d,%d] grid=%dx%d=%d%n",
                        owners.size(), distinct.size(), minX, maxX, minZ, maxZ,
                        spanX, spanZ, spanX * spanZ);
            }
        }
    }

    private static double[] sampleOriginal(CellGenerator gen, int chunkX, int chunkZ) {
        double[] out = new double[256];
        int baseX = chunkX << 4, baseZ = chunkZ << 4;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                out[lx * 16 + lz] = gen.sample(baseX + lx, baseZ + lz).height;
            }
        }
        return out;
    }

    private HydroPlanProbe() { }
}
