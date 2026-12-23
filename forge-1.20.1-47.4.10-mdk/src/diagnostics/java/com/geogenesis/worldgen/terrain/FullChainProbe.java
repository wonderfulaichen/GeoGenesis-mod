package com.geogenesis.worldgen.terrain;

import com.geogenesis.diagnostics.WorldGenProfiler;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * R005 整体成本探针：跑生产 {@link GeoGenesisTerrain#getChunkCells}，用已有埋点汇总
 * SAMPLE / EXTRACT / HYDRO 三段。只读，不落块、不改产出。
 *
 * <p>用途：回答"除侵蚀核外，水文/落块/采样还占多少"，避免只盯侵蚀核做局部优化。</p>
 *
 * <p>用法：{@code gradlew runFullChainProbe -PprobeArgs="seed cx cz n [v2]"}（n = chunk 边长；
 * 第五项写 {@code v2} 选生产 V2 profile，缺省 legacy 仅供旧基线对照）。</p>
 */
public final class FullChainProbe {

    public static void main(String[] args) {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : 9_139_912_035_078_620_160L;
        int cx = a.length >= 2 ? Integer.parseInt(a[1]) : 2811;
        int cz = a.length >= 3 ? Integer.parseInt(a[2]) : -258;
        int n = a.length >= 4 ? Math.max(1, Integer.parseInt(a[3])) : 5;
        boolean v2 = a.length >= 5 && "v2".equalsIgnoreCase(a[4]);

        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = v2
                ? new CellGenerator(tp, HeightProfile.v2(), true)
                : new CellGenerator(tp, tp.minY(), tp.maxY(), true);
        gen.seed(seed);
        GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);

        WorldGenProfiler.configure(true, 1_000_000);
        WorldGenProfiler.reset();

        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long t0 = System.nanoTime();
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                Cell[] cells = terrain.getChunkCells(cx + x, cz + z);
                ByteBuffer buf = ByteBuffer.allocate(16);
                for (int i = 0; i < cells.length; i++) {
                    Cell c = cells[i];
                    buf.clear();
                    buf.putDouble(c.height);
                    buf.putInt(c.riverType & 0xFF);
                    buf.putFloat((float) c.riverSurfaceY);
                    digest.update(buf.array(), 0, 16);
                }
            }
        }
        long coldMs = (System.nanoTime() - t0) / 1_000_000L;
        String cellHash = HexFormat.of().formatHex(digest.digest()).substring(0, 16);

        System.out.printf(Locale.ROOT,
                "=== FullChainProbe seed=%d window=%d,%d %dx%d profile=%s coldMs=%d ===%n",
                seed, cx, cz, n, n, v2 ? "v2" : "legacy", coldMs);
        System.out.println("cellHash=" + cellHash);
        WorldGenProfiler.reportNow("fullchain");

        long t1 = System.nanoTime();
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                terrain.getChunkCells(cx + x, cz + z);
            }
        }
        long warmMs = (System.nanoTime() - t1) / 1_000_000L;
        System.out.printf(Locale.ROOT, "warmCacheMs=%d (chunk cache hit path)%n", warmMs);
    }

    private FullChainProbe() { }
}
