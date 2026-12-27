package com.geogenesis.worldgen.surface.visual;

import java.util.List;
import java.util.Random;

/**
 * 冠层形状工具（纯 Java）：水平层（圆盘 + 边缘稀疏 + 内部噪声空隙）与三维叶簇。
 *
 * <p>静态骨架与生长式共用，避免两套冠层生成逻辑。所有叶方块 {@code leafDistance=0}，
 * 由 {@link LeafDistances#assign} 统一填写。</p>
 */
public final class CrownShapes {

    private CrownShapes() {
    }

    /** 单层圆盘树叶：外缘按概率稀疏，内部用空间噪声留空隙。 */
    public static void layer(List<TreeBlock> out, int cx, int y, int cz, double radius,
                             TreeSpecies species, Random rnd, double edgeChance, double gap) {
        layerCentered(out, cx, y, cz, radius, species, rnd, edgeChance, gap);
    }

    /**
     * 单层圆盘树叶（中心可为半格，如 2×2 树干几何中心 (tx+0.5, tz+0.5)）：
     * 叶团中心拉近末端，半径不用额外加大也能覆盖整个 2×2 顶面。
     */
    public static void layerCentered(List<TreeBlock> out, double cx, int y, double cz,
                                     double radius, TreeSpecies species, Random rnd,
                                     double edgeChance, double gap) {
        int x0 = (int) Math.floor(cx - radius), x1 = (int) Math.ceil(cx + radius);
        int z0 = (int) Math.floor(cz - radius), z1 = (int) Math.ceil(cz + radius);
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                double dx = x - cx, dz = z - cz;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > radius) continue;
                double edge = d / Math.max(0.6, radius);
                if (edge > 0.72 && rnd.nextDouble() < edgeChance) continue;
                double n = VisualNoise.value01(x + y * 3.1, z - y * 2.7, 2.4, 3);
                if (n < gap) continue;
                out.add(new TreeBlock(x, y, z, species.leaves, "", 0));
            }
        }
    }

    /** 三维叶簇（枝端/顶冠）；边缘按概率稀疏。 */
    public static void ball(List<TreeBlock> out, int cx, int cy, int cz, double radius,
                            TreeSpecies species, Random rnd, double sparse) {
        ellipsoid(out, cx, cy, cz, radius, radius, radius, species, rnd, sparse);
    }

    /**
     * 椭球叶簇：三轴半径可不同（白桦竖长、丛林/樱花扁宽等树种轮廓差异的来源）。
     * 用归一化距离判定，边缘（归一化 >0.82）按概率稀疏。
     */
    public static void ellipsoid(List<TreeBlock> out, int cx, int cy, int cz,
                                 double rx, double ry, double rz,
                                 TreeSpecies species, Random rnd, double sparse) {
        int ix = (int) Math.ceil(rx);
        int iy = (int) Math.ceil(ry);
        int iz = (int) Math.ceil(rz);
        double sx = Math.max(1e-6, rx), sy = Math.max(1e-6, ry), sz = Math.max(1e-6, rz);
        for (int dy = -iy; dy <= iy; dy++) {
            for (int dx = -ix; dx <= ix; dx++) {
                for (int dz = -iz; dz <= iz; dz++) {
                    double d = Math.sqrt((dx * dx) / (sx * sx)
                            + (dy * dy) / (sy * sy) + (dz * dz) / (sz * sz));
                    if (d > 1.0) continue;
                    if (d > 0.82 && rnd.nextDouble() < sparse) continue;
                    out.add(new TreeBlock(cx + dx, cy + dy, cz + dz, species.leaves, "", 0));
                }
            }
        }
    }

    /**
     * 叶簇（比实心球松散）：内核实心，外壳用 3D 噪声撕出缺口和毛边，
     * 对应 TinyEngine 的「多团小叶」观感，而不是一整颗实心球。
     */
    public static void cluster(List<TreeBlock> out, int cx, int cy, int cz,
                               double rx, double ry, double rz,
                               TreeSpecies species, Random rnd, double sparse) {
        int ix = (int) Math.ceil(rx);
        int iy = (int) Math.ceil(ry);
        int iz = (int) Math.ceil(rz);
        double sx = Math.max(1e-6, rx), sy = Math.max(1e-6, ry), sz = Math.max(1e-6, rz);
        boolean small = Math.max(rx, Math.max(ry, rz)) < 1.35;
        double baseThresh = small ? 0.16 : 0.20;
        double edgeGain = small ? 0.52 : 0.68;
        for (int dy = -iy; dy <= iy; dy++) {
            for (int dx = -ix; dx <= ix; dx++) {
                for (int dz = -iz; dz <= iz; dz++) {
                    double d = Math.sqrt((dx * dx) / (sx * sx)
                            + (dy * dy) / (sy * sy) + (dz * dz) / (sz * sz));
                    if (d > 1.0) continue;
                    if (d > 0.45) {
                        double edge = (d - 0.45) / 0.55;
                        double n = VisualNoise.value01(
                                cx + dx + (cy + dy) * 1.7,
                                cz + dz - (cy + dy) * 2.3, 1.5, 2);
                        if (n < baseThresh + edgeGain * edge + sparse) continue;
                        if (edge > 0.75 && rnd.nextDouble() < sparse + 0.15) continue;
                    }
                    out.add(new TreeBlock(cx + dx, cy + dy, cz + dz, species.leaves, "", 0));
                }
            }
        }
    }
}
