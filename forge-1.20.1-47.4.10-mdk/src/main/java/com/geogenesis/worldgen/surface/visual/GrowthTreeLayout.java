package com.geogenesis.worldgen.surface.visual;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 阶段 B 生长式布局（R004 §3.6）：营养流 + 二叉分裂的离散化版本。
 *
 * <p>按 {@link TreeStage} 参数化；所有枝干都以 6 邻域相邻格延伸（禁止对角跳格），
 * 树叶由 {@link LeafDistances} 统一保证「距最近原木 ≤7 且 6 邻域可达」——
 * 对应 MC 树叶 decay 规则，落块后不会出现孤立叶。</p>
 */
public final class GrowthTreeLayout implements TreeLayout {

    @Override
    public TreeSpecies select(SurfaceVisualInput ground) {
        return TreeSpecies.select(ground, TreeSpecies.treeLineE(ground));
    }

    @Override
    public double density(SurfaceVisualInput ground) {
        TreeSpecies species = select(ground);
        double base = TreeSpecies.density(ground, TreeSpecies.treeLineE(ground));
        // 大树占更大面积：按冠幅降密度，避免成熟林树冠全部重叠。
        return base * Math.min(1.0, 3.0 / species.canopyRadius);
    }

    @Override
    public TreePlacement layout(SurfaceVisualInput ground, TreeSpecies species, long seed,
                                TreeStage stage) {
        Random rnd = new Random(seed);
        int bx = (int) Math.floor(ground.x() * ground.cellBlocks());
        int bz = (int) Math.floor(ground.z() * ground.cellBlocks());
        int by = (int) Math.floor(ground.groundY());
        int width = species.widthFor(stage);
        int height = species.heightFor(stage, rnd);
        double radius = species.canopyFor(stage,
                species.canopyRadius * (0.85 + 0.30 * rnd.nextDouble()));
        double gap = species.leafGapFor(stage);
        List<TreeBlock> raw = new ArrayList<>();
        int[] tip = trunk(raw, bx, by, bz, height, width, species, rnd);
        if (width > 1 && species.hasButtress()) buttress(raw, bx, bz, by, width, species, rnd);
        switch (species) {
            case SPRUCE -> cone(raw, tip[0], tip[2], by, height, radius, species, gap, rnd);
            case ACACIA -> umbrella(raw, tip[0], by, tip[1], tip[2], radius, species, gap, rnd);
            default -> branchCrown(raw, tip[0], by, tip[1], tip[2], height, radius,
                    species, stage, gap, rnd);
        }
        return StaticTreeLayout.placements(ground, species, stage, by, raw, height, radius);
    }

    /** 主干：宽 1 或 2×2；倾斜偏移处补水平原木，保证 6 邻域连续。 */
    private static int[] trunk(List<TreeBlock> raw, int baseX, int groundY, int baseZ,
                               int height, int width, TreeSpecies species, Random rnd) {
        int tx = baseX;
        int tz = baseZ;
        int leanX = 0;
        int leanZ = 0;
        if (species == TreeSpecies.ACACIA) {
            leanX = rnd.nextInt(3) - 1;
            leanZ = rnd.nextBoolean() ? 0 : rnd.nextInt(3) - 1;
            if (leanX == 0 && leanZ == 0) leanX = 1;
        } else if (species != TreeSpecies.SPRUCE && species != TreeSpecies.JUNGLE
                && species != TreeSpecies.DARK_OAK && rnd.nextDouble() < 0.30) {
            // 阔叶巨树（丛林/深色橡木）保持直干；其余树种允许轻微倾斜。
            leanX = rnd.nextInt(3) - 1;
            leanZ = rnd.nextBoolean() ? 0 : rnd.nextInt(3) - 1;
        }
        int leanEvery = species == TreeSpecies.ACACIA ? 3 : 5;
        for (int i = 0; i < height; i++) {
            int y = groundY + 1 + i;
            // 云杉只把最后一格留给叶尖（避免原木尖；连续跳过 3 格会形成叶柱）。
            boolean skipLast = species == TreeSpecies.SPRUCE && i == height - 1;
            if (!skipLast) {
                for (int wx = 0; wx < width; wx++) {
                    for (int wz = 0; wz < width; wz++) {
                        raw.add(new TreeBlock(tx + wx, y, tz + wz, species.log, "y", 0));
                    }
                }
            }
            if (i > 2 && i % leanEvery == 0 && i < height - 4) {
                if (leanX != 0) {
                    tx += leanX;
                    raw.add(new TreeBlock(tx + (width - 1), y, tz, species.log, "x", 0));
                } else if (leanZ != 0) {
                    tz += leanZ;
                    raw.add(new TreeBlock(tx, y, tz + (width - 1), species.log, "z", 0));
                }
            }
        }
        int cx = tx + (width - 1) / 2;
        int cz = tz + (width - 1) / 2;
        return new int[]{cx, groundY + height, cz};
    }

    /** 阔叶/针阔混交的冠层：主枝 + 二级枝 + 顶部球冠；老树部分枝为枯枝（不挂叶）。 */
    private static void branchCrown(List<TreeBlock> raw, int cx, int by, int topY, int cz,
                                    int height, double radius, TreeSpecies species,
                                    TreeStage stage, double gap, Random rnd) {
        int primary = species.branchesFor(stage);
        double dead = species.deadBranchChance(stage);
        for (int b = 0; b < primary; b++) {
            // TinyEngine feed：主枝按顺序递减（第一根最长，后几根短）。
            double feed = 1.0 - 0.18 * b;
            // 方向均分 + 抖动：避免多根主枝挤在同一侧。
            double angleF = (b + 0.5) * 8.0 / primary + (rnd.nextDouble() - 0.5) * 0.9;
            int angle = ((int) Math.floor(angleF)) % 8;
            int dx = DIRS[angle][0];
            int dz = DIRS[angle][1];
            // 高度递进：第一根最低、后面更高，形成金字塔冠。
            double hf = 0.45 + 0.40 * (primary <= 1 ? 0.5 : b / (double) (primary - 1));
            int ny = by + (int) Math.round(height * hf);
            int len = Math.max(2,
                    (int) Math.round(radius * (0.55 + 0.35 * rnd.nextDouble()) * feed));
            boolean leafy = rnd.nextDouble() >= dead;
            growLimb(raw, cx, ny, cz, dx, dz, len, species, rnd, 0, leafy, gap, feed);
            if (rnd.nextDouble() < 0.75) {
                int mx = cx + dx * (len / 2);
                int mz = cz + dz * (len / 2);
                int my = ny + (len / 2);
                int sdx = -dz;
                int sdz = dx;
                if (sdx == 0 && sdz == 0) { sdx = 1; sdz = 0; }
                growLimb(raw, mx, my, mz, sdx, sdz, Math.max(2, len / 2),
                        species, rnd, 1, leafy, gap, 0.55 * feed);
            }
        }
        ballCrown(raw, cx, topY, cz, radius, species, gap, rnd);
    }

    /** 一条枝：垂直/水平分步交替（每步都 6 邻接），末端叶簇（叶球大小随 feed 主次变化）。 */
    private static void growLimb(List<TreeBlock> raw, int x, int y, int z,
                                 int dx, int dz, int len, TreeSpecies species,
                                 Random rnd, int depth, boolean leafy, double gap, double feed) {
        for (int s = 1; s <= len; s++) {
            if (s % 2 == 1) {
                y++;
                raw.add(new TreeBlock(x, y, z, species.log, "y", 0));
            }
            if (dx != 0) {
                x += dx;
                raw.add(new TreeBlock(x, y, z, species.log, "x", 0));
            }
            if (dz != 0) {
                z += dz;
                raw.add(new TreeBlock(x, y, z, species.log, "z", 0));
            }
        }
        if (!leafy) return;
        double base = depth == 0 ? 2.0 : 1.3;
        double r = base * (0.70 + 0.40 * feed) + 0.3 * rnd.nextDouble();
        CrownShapes.ball(raw, x, y + 1, z, r, species, rnd, 0.30 + gap * 2);
    }

    /** 顶部球冠：垂直压扁椭球；老树用更大 gap 稀疏化。 */
    private static void ballCrown(List<TreeBlock> raw, int cx, int topY, int cz,
                                  double radius, TreeSpecies species, double gap, Random rnd) {
        int half = Math.max(1, (int) Math.round(radius * 0.42));
        for (int dy = -half; dy <= half; dy++) {
            double v = dy * 1.5;
            double rr = Math.sqrt(Math.max(0.0, radius * radius - v * v));
            if (rr < 0.7) continue;
            CrownShapes.layer(raw, cx, topY + dy, cz, rr, species, rnd, 0.30, gap);
        }
        raw.add(new TreeBlock(cx, topY + half + 1, cz, species.leaves, "", 0));
        raw.add(new TreeBlock(cx + 1, topY + half + 1, cz, species.leaves, "", 0));
        raw.add(new TreeBlock(cx, topY + half + 1, cz + 1, species.leaves, "", 0));
        raw.add(new TreeBlock(cx + 1, topY + half + 1, cz + 1, species.leaves, "", 0));
    }

    /** 云杉：阶梯式层状锥冠（每 2 格一层 + 裙边），顶部叶球收尖。 */
    private static void cone(List<TreeBlock> raw, int cx, int cz, int groundY,
                             int height, double radius, TreeSpecies species,
                             double gap, Random rnd) {
        int from = groundY + (int) Math.round(height * 0.30);
        int top = groundY + height;
        for (int y = from; y <= top; y += 2) {
            double t = (y - from) / (double) Math.max(1, top - from);
            double rr = Math.max(1.2, radius * Math.pow(1.0 - t, 0.85) + 0.8);
            CrownShapes.layer(raw, cx, y, cz, rr, species, rnd, 0.20, gap * 0.5);
            // 裙边：下一层小一圈，形成原版云杉的层间台阶。
            if (y + 1 <= top) {
                CrownShapes.layer(raw, cx, y + 1, cz, Math.max(0.9, rr - 1.4),
                        species, rnd, 0.30, gap * 0.5);
            }
        }
        // 顶尖：先补一层小叶与锥体相接，再放 2×2 叶球收尖（trunk 最后一格已跳过）。
        CrownShapes.layer(raw, cx, top - 1, cz, 1.3, species, rnd, 0.20, gap * 0.5);
        CrownShapes.ball(raw, cx, top, cz, 1.6, species, rnd, 0.15);
    }

    /** 金合欢：斜干顶部的伞形冠 + 4 向短枝（垂直/水平分步，连续）。 */
    private static void umbrella(List<TreeBlock> raw, int cx, int by, int topY, int cz,
                                 double radius, TreeSpecies species, double gap, Random rnd) {
        for (int dir = 0; dir < 4; dir++) {
            int dx = DIRS[dir * 2][0];
            int dz = DIRS[dir * 2][1];
            int ox = cx;
            int oz = cz;
            int oy = topY - 1;
            for (int s = 1; s <= 2; s++) {
                oy++;
                raw.add(new TreeBlock(ox, oy, oz, species.log, "y", 0));
                ox += dx;
                oz += dz;
                raw.add(new TreeBlock(ox, oy, oz, species.log, dx != 0 ? "x" : "z", 0));
            }
        }
        CrownShapes.layer(raw, cx, topY + 1, cz, radius, species, rnd, 0.12, gap);
        CrownShapes.layer(raw, cx, topY - 1, cz, Math.max(1.5, radius - 1.2),
                species, rnd, 0.12, gap);
        CrownShapes.layer(raw, cx, topY + 2, cz, Math.max(1.0, radius - 2.0),
                species, rnd, 0.12, gap);
    }

    /** 2×2 巨树板根：从主干外缘向外 1 格 → 再向外 1 格并下沉 1 格（全程相邻）。 */
    private static void buttress(List<TreeBlock> raw, int baseX, int baseZ, int groundY,
                                 int width, TreeSpecies species, Random rnd) {
        for (int dir = 0; dir < 4; dir++) {
            int dx = DIRS[dir * 2][0];
            int dz = DIRS[dir * 2][1];
            int ex = dx > 0 ? baseX + width : dx < 0 ? baseX - 1 : baseX;
            int ez = dz > 0 ? baseZ + width : dz < 0 ? baseZ - 1 : baseZ;
            raw.add(new TreeBlock(ex, groundY + 1, ez, species.log, "y", 0));
            raw.add(new TreeBlock(ex + dx, groundY, ez + dz, species.log, "y", 0));
        }
    }

    private static final int[][] DIRS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
}
