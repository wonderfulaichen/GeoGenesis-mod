package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.hydrology.LakeShoreWallMetrics;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;
import com.geogenesis.worldgen.terrain.TerrainScale;

/**
 * 河口过渡回归尺：检查 {@link RiverMouthTransition} 纯契约与生产河口列的下切/灌水口径一致。
 *
 * <p>判据：① 河口过渡模块的合成自测全过；② 生产河口窗中所有低于海面水块阈值的河列，
 * 其发布水面必须 ≥ 海平面且与海洋水顶块同层（不得再出现“按河面切床、按海面灌水”错位）；
 * ③ 默认焦点河口床面已抬到海面水块层附近（旧 bug 会把床深挖到 seaTop-1.0）。</p>
 */
public final class RiverMouthTransitionProbe {

    private RiverMouthTransitionProbe() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].contains(",")) args = args[0].split(",");
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9139912035078620160L;
        int cx = args.length > 1 ? Integer.parseInt(args[1]) : 327;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : 237;
        int size = args.length > 3 ? Integer.parseInt(args[3]) : 64;

        boolean ok = selfTest();
        int ox = cx - size / 2, oz = cz - size / 2;
        double seaLevel, seaTop;
        int mouthCols = 0, mismatch = 0, belowSeaSurface = 0;
        double maxAdjacentBedStep = 0;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            seaLevel = HeightProfile.v2().seaLevelY();
            seaTop = TerrainScale.waterTopBlock(seaLevel);
            CellGenerator gen = new CellGenerator(params, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(seed);
            Cell[][] g = LakeShoreWallMetrics.sampleCells(terrain, ox, oz, size);
            for (int x = 0; x < size; x++) {
                for (int z = 0; z < size; z++) {
                    Cell c = g[x][z];
                    if (c == null || c.riverType == 0 || c.isLake || c.lakeMask) continue;
                    if (!((int) Math.floor(c.height) < seaTop)) continue;
                    mouthCols++;
                    if (TerrainScale.waterTopBlock(c.riverSurfaceY) != (int) seaTop) {
                        mismatch++;
                        if (mismatch <= 12) {
                            System.out.printf("MISMATCH (%d,%d) h=%.4f rs=%.4f top=%d seaTop=%d type=%d lake=%b%n",
                                    ox + x, oz + z, c.height, c.riverSurfaceY,
                                    TerrainScale.waterTopBlock(c.riverSurfaceY), (int) seaTop,
                                    c.riverType, c.isLake);
                        }
                    }
                    if (c.riverSurfaceY < seaLevel - 1e-9) belowSeaSurface++;
                    for (int d = 0; d < 4; d++) {
                        int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0);
                        int nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                        if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                        Cell n = g[nx][nz];
                        if (n == null || n.riverType != 0 || n.isLake || n.lakeMask
                                || !n.isWater()) continue;
                        maxAdjacentBedStep = Math.max(maxAdjacentBedStep, Math.abs(c.height - n.height));
                    }
                }
            }
            Cell focus = (cx >= ox && cz >= oz && cx < ox + size && cz < oz + size)
                    ? g[cx - ox][cz - oz] : null;
            boolean focusMouth = focus != null && focus.riverType != 0 && !focus.isLake
                    && (int) Math.floor(focus.height) < seaTop;
            boolean focusOk = !focusMouth || focus.height >= seaTop - 0.05;
            System.out.printf("MOUTH SUMMARY seed=%d window=%d^2 mouthCols=%d mismatch=%d belowSeaSurface=%d "
                            + "maxAdjacentBedStep=%.4f focusMouth=%b focusHeight=%s%n",
                    seed, size, mouthCols, mismatch, belowSeaSurface, maxAdjacentBedStep, focusMouth,
                    focus == null ? "-" : String.format("%.4f", focus.height));
            if (!focusOk) {
                System.out.printf("FAIL focus mouth bed too deep: height=%.4f seaTop=%.0f%n",
                        focus.height, seaTop);
                ok = false;
            }
        }
        if (mismatch > 0 || belowSeaSurface > 0) {
            System.out.printf("FAIL mouth plane mismatch=%d belowSea=%d%n", mismatch, belowSeaSurface);
            ok = false;
        }
        System.out.println(ok ? "RIVER MOUTH TRANSITION PASS" : "RIVER MOUTH TRANSITION FAIL");
        if (!ok) System.exit(1);
    }

    private static boolean selfTest() {
        boolean ok = true;
        double len = TerrainScale.RIVER_MOUTH_TAPER_BLOCKS;
        ok &= RiverMouthTransition.fade(Double.NaN) == 1.0;
        ok &= RiverMouthTransition.fade(0.0) == 0.0;
        ok &= RiverMouthTransition.fade(len) == 1.0;
        double prev = 0.0;
        for (int i = 1; i <= 16; i++) {
            double f = RiverMouthTransition.fade(len * i / 16.0);
            ok &= f >= prev;
            prev = f;
        }
        ok &= RiverMouthTransition.surface(60.0, 63.0, 1.0) == 63.0;
        ok &= Math.abs(RiverMouthTransition.surface(65.0, 63.0, 0.5) - 64.0) < 1e-12;
        ok &= RiverMouthTransition.targetDepth(2.0, 0.0) > 0.0;

        int n = 5, cells = n * n;
        int[] parent = new int[cells];
        java.util.Arrays.fill(parent, -1);
        for (int k = 0; k < cells - 1; k++) parent[k] = k + 1;
        boolean[] sea = new boolean[cells];
        sea[4] = true;
        boolean[] lake = new boolean[cells];
        double[] dist = RiverMouthTransition.seaFlowDistance(sea, lake, parent, n, 2);
        ok &= dist[4] == 0.0 && dist[3] == 2.0 && dist[0] == 8.0;
        lake[2] = true;
        double[] blocked = RiverMouthTransition.seaFlowDistance(sea, lake, parent, n, 2);
        ok &= Double.isNaN(blocked[0]) && Double.isNaN(blocked[1]);
        if (!ok) System.out.println("FAIL RiverMouthTransition self-test");
        return ok;
    }
}
