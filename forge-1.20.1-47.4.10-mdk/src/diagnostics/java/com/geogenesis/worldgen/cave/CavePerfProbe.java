package com.geogenesis.worldgen.cave;


import java.util.Arrays;

/**
 * 洞穴<b>性能</b>诊断探针（★ 2026-09-15）。
 *
 * <h3>为何需要（用户质问"性能没测试吗？"—— 属实）</h3>
 * <p>洞穴提交时<b>没有做任何性能测量</b>。更严重的是：项目现有的性能探针
 * （{@code AbChunkProbe} / {@code ChunkTimeProbe} / {@code SpawnSearchProbe}）
 * 不测洞穴几何与写块上界。本探针补上这个缺口；实机生成耗时由 WGP 的 PLACE 阶段记录。</p>
 *
 * <h3>测量口径（为何这样切）</h3>
 * <p>洞穴成本分两段，且两段的可测性不同：</p>
 * <ol>
 *   <li><b>几何段</b>（{@link CaveShape#isCave}）：纯函数、零 MC 依赖 ⇒ <b>可精确离线测量</b>。
 *       每 chunk 按 256 列 × 地下带高度次判定估算。</li>
 *   <li><b>写块段</b>（{@code CaveCarver} 里的 getBlockState/setBlockState）：
 *       需要 MC 的 {@code ChunkAccess}，离线<b>无法真实计时</b> ⇒ 改用
 *       <b>写入块数</b>作为可控代理（MC 写块是 O(1) 哈希操作，
 *       块数 × 常数即可估算；原版洞穴每 chunk 写块量在千级）。</li>
 * </ol>
 *
 * <h3>验证口径</h3>
 * <p>洞穴现在在 {@code fillFromNoise} 中使用当前 chunk 已有的 Cell 数据雕刻，
 * 不依赖可淘汰的 {@code GeoGenesisTerrain} chunk 缓存。本探针测量洞穴几何成本、
 * 写块上界，并检查相同洞穴输入在正序/逆序查询时逐点一致。</p>
 *
 * <pre>{@code gradlew runCavePerfProbe [-PprobeArgs="seed chunks"]}</pre>
 */
public final class CavePerfProbe {

    private CavePerfProbe() { }

    private static final int WORLD_MIN_Y = -64;

    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        int n = args.length > 1 ? Integer.parseInt(args[1]) : 64;

        System.out.printf("=== CavePerfProbe seed=%d chunks=%d ===%n", seed, n);

        CaveShape.setSeed(seed);

        CaveConfig config = CaveConfig.fromPreset(CaveConfig.Preset.REALISTIC);
        CaveShape.setConfig(config);
        int seaLevel = 63;
        int syntheticSurface = seaLevel + 50;
        int syntheticLid = CaveShape.surfaceLid();
        int syntheticDepthMax = CaveShape.depthMax();
        int syntheticYTop = syntheticSurface - syntheticLid;
        int syntheticYBot = Math.max(WORLD_MIN_Y + 1, syntheticSurface - syntheticDepthMax);
        int band = Math.max(0, syntheticYTop - syntheticYBot + 1);

        // ================= 1) 体素判定成本：单次 isCave =================
        //   与 AbChunkProbe 同口径：充分预热 → 重复 R 轮 → 取【最小轮平均】
        //   （最小值最接近无干扰真实成本，可跨版本稳定比较）。
        final int R = 9;
        int surfaceSyn = seaLevel + 50;
        for (int i = 0; i < 200_000; i++) {
            CaveShape.isCave(i, surfaceSyn - 40, i * 3, surfaceSyn, WORLD_MIN_Y, 1.0);
        }
        int S = 1_000_000;
        long[] rounds = new long[R];
        long acc = 0;
        for (int r = 0; r < R; r++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < S; i++) {
                if (CaveShape.isCave(i * 7, surfaceSyn - (i % 90), i * 13,
                        surfaceSyn, WORLD_MIN_Y, 1.0)) acc++;
            }
            rounds[r] = (System.nanoTime() - t0) / S;
        }
        long[] sorted = rounds.clone();
        Arrays.sort(sorted);
        System.out.println("RESULT iscave_min_ns=" + sorted[0]
                + " iscave_med_ns=" + sorted[R / 2] + " iscave_max_ns=" + sorted[R - 1]);

        long perChunkGeoNs = sorted[0] * 256L * band;
        System.out.printf("RESULT geo_per_chunk_ms=%.2f  (=256列 × %d体素 × %d ns)%n",
                perChunkGeoNs / 1e6, band, sorted[0]);

        // ================= 2) 写块段：合成陆地上的写入块数上界 =================
        long totSpans = 0, totBlocks = 0, totCols = 0;
        long maxBlocks = 0;
        int tested = 0;
        double[] lithologies = {1.7, 1.15, 0.9, 0.7, 0.55};

        // Synthetic land columns keep this offline geometry estimate independent of hydrology regions.
        for (int chunk = 0; chunk < n; chunk++) {
            long blocksHere = 0;
            for (int column = 0; column < 256; column++) {
                int lx = column & 15;
                int lz = column >>> 4;
                int wx = chunk * 37 - 91;
                int wz = 143 - chunk * 29;
                double litho = lithologies[column % lithologies.length];
                int yTop = syntheticSurface - syntheticLid;
                int yBot = Math.max(WORLD_MIN_Y + 1, syntheticSurface - syntheticDepthMax);
                for (int y = yBot; y <= yTop; y++) {
                    if (!CaveShape.isCave(wx * 16 + lx, y, wz * 16 + lz,
                            syntheticSurface, WORLD_MIN_Y, litho)) continue;
                    totSpans++;
                    blocksHere++;
                }
            }
            tested++;
            totCols += 256;
            totBlocks += blocksHere;
            maxBlocks = Math.max(maxBlocks, blocksHere);
        }

        System.out.println("RESULT chunks=" + tested + " synthetic_land_cols=" + totCols
                + " spans=" + totSpans
                + " blocks_per_chunk_avg=" + (tested == 0 ? 0 : totBlocks / tested)
                + " blocks_per_chunk_max=" + maxBlocks
                + " synthetic_surface=" + syntheticSurface);

        // ================= 3) 世界坐标查询顺序无关性 =================
        int[] queries = {0, 1, 2, 3, 4, 5, 6, 7};
        long forward = caveMaskChecksum(seed, queries, false);
        long reverse = caveMaskChecksum(seed, queries, true);
        boolean pass4 = forward == reverse;
        System.out.printf("RESULT cave_mask_forward=%016x cave_mask_reverse=%016x%n", forward, reverse);
        System.out.printf("[判据4] 洞穴体素掩码不受坐标查询顺序影响: %s%n",
                pass4 ? "PASS" : "FAIL");

        // ================= 判据 =================
        boolean pass1 = sorted[0] < 2000;                       // 单次体素判定 < 2μs
        System.out.printf("[判据1] 单次 isCave < 2μs: %s（%d ns）%n", pass1 ? "PASS" : "FAIL", sorted[0]);

        // 阈值沿用既有 8ms/chunk 预算，仅用于几何耗时估算；实机耗时看 WGP。
        boolean pass2 = perChunkGeoNs < 8_000_000;              // < 8ms/chunk
        System.out.printf("[判据2] 几何估算 < 8ms/chunk: %s（%.2f ms）%n",
                pass2 ? "PASS" : "FAIL", perChunkGeoNs / 1e6);

        boolean pass3 = tested == 0 || (totBlocks / tested) < 20000;
        System.out.printf("[判据3] 写块上界 < 20000 块/chunk: %s（均值 %d）%n",
                pass3 ? "PASS" : "FAIL", tested == 0 ? 0 : totBlocks / tested);

        System.out.println("RESULT checksum=" + acc + " (ignore)");
        boolean all = pass1 && pass2 && pass3 && pass4;
        System.out.println(all ? "=== ALL PASS ===" : "=== FAILURES PRESENT ===");
    }

    private static long caveMaskChecksum(long seed, int[] queries, boolean reverse) {
        CaveShape.setSeed(seed);
        long[] chunkChecksums = new long[queries.length];
        int surface = 113;
        int depthMin = CaveShape.depthMin();
        int depthMax = CaveShape.depthMax();
        for (int step = 0; step < queries.length; step++) {
            int queryIndex = reverse ? queries.length - 1 - step : step;
            int id = queries[queryIndex];
            int chunkX = id * 37 - 91;
            int chunkZ = 143 - id * 29;
            long hash = 0xcbf29ce484222325L;
            for (int y = surface - depthMax; y <= surface - depthMin; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        hash ^= CaveShape.isCave(chunkX * 16 + x, y, chunkZ * 16 + z,
                                surface, WORLD_MIN_Y, 1.0) ? 1L : 0L;
                        hash *= 0x100000001b3L;
                    }
                }
            }
            chunkChecksums[id] = hash;
        }
        long result = 0xcbf29ce484222325L;
        for (long hash : chunkChecksums) {
            result ^= hash;
            result *= 0x100000001b3L;
        }
        return result;
    }
}
