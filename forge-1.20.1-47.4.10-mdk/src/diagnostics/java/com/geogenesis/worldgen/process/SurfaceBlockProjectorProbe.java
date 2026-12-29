package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.ColumnFacts;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockProjector;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;

/**
 * 回归守门：wu 核心场 → MC block 投影必须逐 block 连续采样，禁止按 wu 整格复制。
 *
 * <p>背景（2026-12-28 实机）：1wu = 2 方块时，应用层曾把同一 wu 格的分类结果复制到
 * 2×2 方块（地表材质出现 2×2 马赛克）。判据：同一 wu 格内不同 block 坐标的连续投影
 * 必须得到不同值（双线性），且 {@link SurfaceBlockProjector} 是唯一生产入口。</p>
 */
public final class SurfaceBlockProjectorProbe {

    private static int fails = 0;

    public static void main(String[] args) {
        SurfaceTile tile = new SurfaceTile(0, 0, 8, 3.0);
        for (int z = 0; z < 8; z++) {
            for (int x = 0; x < 8; x++) {
                tile.setGroundE(x, z, 0.10);
                tile.setGroundY(x, z, 64.0);
                tile.setTemperature(x, z, 0.30);
                tile.setHumidity(x, z, 0.20);
                tile.setPrecipitation(x, z, 0.50);
                double sand = (x % 2 == 0) ? 1.0 : 0.0;
                tile.setMaterial(x, z, new SurfaceMaterial(1.0, sand, 0.0, 1.0 - sand, 0.0, 0.0));
            }
        }
        check(Math.abs(tile.sandAt(0.5, 0.0) - 0.5) < 1e-9,
                "SurfaceTile 连续 wu 双线性 sandAt(0.5,0)=0.5");
        check(Math.abs(tile.clayAt(0.5, 0.0) - 0.5) < 1e-9,
                "SurfaceTile 连续 wu 双线性 clayAt(0.5,0)=0.5");

        SurfaceBlockProjector projector = new SurfaceBlockProjector(3.0,
                (wx, wz) -> tile, (temp, hum) -> 0.70);
        SurfaceVisualInput in0 = projector.sample(0, 0);
        SurfaceVisualInput in2 = projector.sample(2, 0);
        check(in0 != null && in2 != null, "block 投影 (0,0)/(2,0) 输入非空");
        if (in0 != null && in2 != null) {
            // block 0 = wu 0.0（纯偶格 sand=1）；block 2 = wu 2/3（0.333 sand + 0.667 clay）
            check(Math.abs(in0.sand() - 1.0) < 0.01,
                    "block 0 (wu 0.0) sand≈1，实际 " + in0.sand());
            check(in2.sand() < 0.40 && in2.clay() > 0.60,
                    "同一 wu 格内 block 2 (wu 2/3) 插值为 sand≈.33/clay≈.67，实际 "
                            + in2.sand() + "/" + in2.clay());
            check(Math.abs(in0.sand() - in2.sand()) > 0.30,
                    "1wu 内不同 block 不得共享同一 wu 格材质值（差="
                            + Math.abs(in0.sand() - in2.sand()) + "）");
        }
        check(projector.decision(0, 0) != null && projector.decision(2, 0) != null,
                "SurfaceBlockProjector.decision 非空");

        SurfaceBlockProjector missing = new SurfaceBlockProjector(3.0,
                (wx, wz) -> null, (temp, hum) -> 0.70);
        check(missing.sample(0, 0) == null && missing.decision(0, 0) == null,
                "无 SurfaceTile 时安全返回 null（不触发生成）");

        // ---- 1) 跨 48wu tile 边界：连续地面/坡度不被端点钳制，相邻 block 坡度无锯齿 ----
        SurfaceTile a = smoothTile(0, 0, 2.0);
        SurfaceTile b = smoothTile(48, 0, 2.0);
        SurfaceBlockProjector cross = new SurfaceBlockProjector(2.0,
                (wx, wz) -> wx >= 48 ? b : a, (temp, hum) -> 0.70);
        double expectedY95 = 0.5 * (a.groundY(47, 0) + b.groundY(48, 0));
        SurfaceVisualInput at95 = cross.sample(95, 0);
        check(at95 != null && Math.abs(at95.groundY() - expectedY95) < 1e-6,
                "跨 tile 边界 block 95 (wu 47.5) groundY=47/48 节点均值，实际 "
                        + (at95 == null ? "null" : at95.groundY()));
        double maxJump = 0.0;
        double prev = cross.sample(10, 4).slope();
        for (int bx = 11; bx <= 120; bx++) {
            double cur = cross.sample(bx, 4).slope();
            maxJump = Math.max(maxJump, Math.abs(cur - prev));
            prev = cur;
        }
        // 相邻 block 相差 0.5wu；对节点坡度双线性插值后相邻坡度差不超过半格节点坡度差（平滑）。
        check(maxJump < 0.25, "相邻 block 坡度连续无锯齿（最大相邻跳变=" + maxJump + "，须 < 0.25）");

        // ---- 2) 水下判定以本列最终水柱事实为准：不得因 wu 掩膜让 2×2 块整格判水床 ----
        SurfaceTile wet = smoothTile(0, 0, 2.0);
        for (int z = 0; z < 8; z++) {
            for (int x = 0; x < 8; x++) {
                wet.setWaterKind(x, z, SurfaceTile.WATER_LAKE);
                wet.setLakeMask(x, z, true);
            }
        }
        SurfaceBlockProjector wp = new SurfaceBlockProjector(2.0,
                (wx, wz) -> wet, (temp, hum) -> 0.70);
        ColumnFacts dryFact = new ColumnFacts(false, 0.0, (byte) 0, false, false, false, 64.0, 0.1, 0.0, 0);
        boolean dryAll = true;
        for (int bx = 0; bx < 2; bx++) {
            for (int bz = 0; bz < 2; bz++) {
                SurfaceBlockClassifier.Decision d = wp.decision(bx, bz, dryFact);
                if (d == null || d.surfaceClass() == SurfaceBlockClassifier.SurfaceClass.WATER_BED) dryAll = false;
            }
        }
        check(dryAll, "wu 掩膜为水但本列无实际水块时，2×2 块全判陆地（不落 WATER_BED）");
        ColumnFacts wetFact = new ColumnFacts(true, 1.2, SurfaceTile.WATER_LAKE, false, true, false, 63.0, -0.01, 0.0, 0);
        check(wp.decision(0, 0, wetFact).surfaceClass() == SurfaceBlockClassifier.SurfaceClass.WATER_BED
                        && wp.decision(1, 0, dryFact).surfaceClass() != SurfaceBlockClassifier.SurfaceClass.WATER_BED,
                "同一 wu 格内水列/干列可分别判水床/陆地（不整格 2×2 复制）");

        System.out.println(fails == 0 ? "SURFACE BLOCK PROJECTOR PASS" : "SURFACE BLOCK PROJECTOR FAIL(" + fails + ")");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static SurfaceTile smoothTile(int ox, int oz, double cellBlocks) {
        SurfaceTile t = new SurfaceTile(ox, oz, 48, cellBlocks);
        for (int z = 0; z < 48; z++) {
            for (int x = 0; x < 48; x++) {
                int wx = ox + x, wz = oz + z;
                t.setGroundY(wx, wz, 120.0 + 8.0 * Math.sin(wx * 0.37) + 4.0 * Math.cos(wz * 0.29));
                t.setGroundE(wx, wz, 0.10);
                t.setTemperature(wx, wz, 0.2);
                t.setHumidity(wx, wz, 0.3);
                t.setMaterial(wx, wz, new SurfaceMaterial(1.0, 0.3, 0.3, 0.3, 0.1, 0.0));
            }
        }
        return t;
    }

    private static void check(boolean ok, String msg) {
        System.out.println((ok ? "  OK   " : "  FAIL ") + msg);
        if (!ok) fails++;
    }

    private SurfaceBlockProjectorProbe() {
    }
}
