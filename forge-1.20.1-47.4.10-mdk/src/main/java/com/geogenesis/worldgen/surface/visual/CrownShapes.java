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
        int r = (int) Math.ceil(radius);
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > radius) continue;
                double edge = d / Math.max(0.6, radius);
                if (edge > 0.72 && rnd.nextDouble() < edgeChance) continue;
                double n = VisualNoise.value01(cx + dx + y * 3.1, cz + dz - y * 2.7, 2.4, 3);
                if (n < gap) continue;
                out.add(new TreeBlock(cx + dx, y, cz + dz, species.leaves, "", 0));
            }
        }
    }

    /** 三维叶簇（枝端/顶冠）；边缘按概率稀疏。 */
    public static void ball(List<TreeBlock> out, int cx, int cy, int cz, double radius,
                            TreeSpecies species, Random rnd, double sparse) {
        int r = (int) Math.ceil(radius);
        for (int dy = -r; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d > radius) continue;
                    if (d > radius - 0.6 && rnd.nextDouble() < sparse) continue;
                    out.add(new TreeBlock(cx + dx, cy + dy, cz + dz, species.leaves, "", 0));
                }
            }
        }
    }
}
