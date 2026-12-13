package com.geogenesis.worldgen.surface.visual;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 阶段 A 静态骨架 grammar（纯 Java）：按 {@link TreeStage} 参数化的主干 + 侧枝 + 分层树冠。
 *
 * <p>输出 {@code leafDistance=0} 的原始方块，由 {@link LeafDistances#assign} 统一填
 * distance；这是 {@link StaticTreeLayout} 的内部实现，A/B 对照用。
 * 阶段 B 的默认实现见 {@link GrowthTreeLayout}。</p>
 */
public final class TreeGrammar {

    public record Tree(int wuX, int wuZ, TreeSpecies species, TreeStage stage, double baseY,
                       int height, double canopyRadius, List<TreeBlock> blocks) {
    }

    private TreeGrammar() {
    }

    public static Tree generate(int wuX, int wuZ, int baseX, int groundY, int baseZ,
                                TreeSpecies species, TreeStage stage, long seed) {
        Random rnd = new Random(seed);
        int height = species.heightFor(stage, rnd);
        int width = species.widthFor(stage);
        double radius = species.canopyFor(stage,
                species.canopyRadius * (0.85 + 0.30 * rnd.nextDouble()));
        double gap = species.leafGapFor(stage);
        List<TreeBlock> blocks = new ArrayList<>();
        int[] tip = trunk(blocks, baseX, groundY, baseZ, height, width, species, rnd);
        int branchCount = species.branchesFor(stage);
        if (branchCount > 0) {
            branches(blocks, tip[0], tip[1], tip[2], groundY, height, radius,
                    species, stage, branchCount, gap, rnd);
        }
        switch (species) {
            case SPRUCE -> coneCanopy(blocks, tip[0], tip[2], groundY, height, radius, species, gap, rnd);
            case ACACIA -> umbrellaCanopy(blocks, tip[0], tip[1], tip[2], radius, species, gap, rnd);
            default -> ballCanopy(blocks, tip[0], tip[1], tip[2], radius, species, gap, rnd);
        }
        if (species == TreeSpecies.MANGROVE) roots(blocks, baseX, groundY, baseZ, rnd);
        return new Tree(wuX, wuZ, species, stage, groundY, height, radius, blocks);
    }

    /** 主干：宽 1 或 2×2；倾斜用每 4 格水平偏移 1 的阶梯（偏移处补水平原木保持 6 邻接）。 */
    private static int[] trunk(List<TreeBlock> blocks, int baseX, int groundY, int baseZ,
                               int height, int width, TreeSpecies species, Random rnd) {
        int tx = baseX;
        int tz = baseZ;
        int leanX = 0;
        int leanZ = 0;
        if (species != TreeSpecies.SPRUCE && species != TreeSpecies.JUNGLE
                && species != TreeSpecies.DARK_OAK && rnd.nextDouble() < 0.30) {
            leanX = rnd.nextInt(3) - 1;
            leanZ = rnd.nextBoolean() ? 0 : rnd.nextInt(3) - 1;
        }
        for (int i = 0; i < height; i++) {
            int y = groundY + 1 + i;
            boolean skipLast = species == TreeSpecies.SPRUCE && i == height - 1;
            if (!skipLast) {
                for (int wx = 0; wx < width; wx++) {
                    for (int wz = 0; wz < width; wz++) {
                        blocks.add(new TreeBlock(tx + wx, y, tz + wz, species.log, "y", 0));
                    }
                }
            }
            if (i > 2 && i % 4 == 0 && i < height - 3) {
                if (leanX != 0) {
                    tx += leanX;
                    blocks.add(new TreeBlock(tx + (width - 1), y, tz, species.log, "x", 0));
                } else if (leanZ != 0) {
                    tz += leanZ;
                    blocks.add(new TreeBlock(tx, y, tz + (width - 1), species.log, "z", 0));
                }
            }
        }
        int cx = tx + (width - 1) / 2;
        int cz = tz + (width - 1) / 2;
        return new int[]{cx, groundY + height, cz};
    }

    /** 侧枝：主干中上段出发的轴向阶梯原木 + 末端叶簇；老树部分枝为枯枝（不挂叶）。 */
    private static void branches(List<TreeBlock> blocks, int cx, int tipY, int cz,
                                 int groundY, int height, double radius,
                                 TreeSpecies species, TreeStage stage, int count,
                                 double gap, Random rnd) {
        double dead = species.deadBranchChance(stage);
        for (int b = 0; b < count; b++) {
            int by = groundY + (int) Math.round(height * (0.45 + 0.40 * rnd.nextDouble()));
            int angle = rnd.nextInt(8);
            int dx = DIRS[angle][0];
            int dz = DIRS[angle][1];
            int len = 3 + rnd.nextInt(3) + (radius > 4.0 ? 1 : 0);
            int ox = cx;
            int oz = cz;
            for (int s = 1; s <= len; s++) {
                if (s % 2 == 1) {
                    // 垂直段（与上一格相邻）
                    blocks.add(new TreeBlock(ox, by + (s + 1) / 2, oz, species.log, "y", 0));
                }
                ox += dx;
                oz += dz;
                int oy = by + (s / 2);
                blocks.add(new TreeBlock(ox, oy, oz, species.log, dx != 0 ? "x" : "z", 0));
            }
            if (rnd.nextDouble() >= dead) {
                CrownShapes.ball(blocks, ox, by + len / 2 + 1, oz,
                        Math.max(1.0, radius * 0.45), species, rnd, 0.30 + gap * 2);
            }
        }
    }

    /** 球形冠：垂直压扁的椭球（MC 风格分层），内部按阶段空隙率留洞。 */
    private static void ballCanopy(List<TreeBlock> blocks, int cx, int topY, int cz,
                                   double radius, TreeSpecies species, double gap, Random rnd) {
        int half = Math.max(1, (int) Math.round(radius * 0.42));
        for (int dy = -half; dy <= half; dy++) {
            double v = dy * 1.5;
            double rr = Math.sqrt(Math.max(0.0, radius * radius - v * v));
            if (rr < 0.7) continue;
            CrownShapes.layer(blocks, cx, topY + dy, cz, rr, species, rnd, 0.30, gap);
        }
        blocks.add(new TreeBlock(cx, topY + half + 1, cz, species.leaves, "", 0));
        blocks.add(new TreeBlock(cx + 1, topY + half + 1, cz, species.leaves, "", 0));
        blocks.add(new TreeBlock(cx, topY + half + 1, cz + 1, species.leaves, "", 0));
        blocks.add(new TreeBlock(cx + 1, topY + half + 1, cz + 1, species.leaves, "", 0));
    }

    /** 锥形冠（云杉）：阶梯式层状锥冠（每 2 格一层 + 裙边），顶部叶球收尖。 */
    private static void coneCanopy(List<TreeBlock> blocks, int cx, int cz, int groundY,
                                   int height, double radius, TreeSpecies species,
                                   double gap, Random rnd) {
        int from = groundY + (int) Math.round(height * 0.30);
        int top = groundY + height;
        for (int y = from; y <= top; y += 2) {
            double t = (y - from) / (double) Math.max(1, top - from);
            double rr = Math.max(1.2, radius * Math.pow(1.0 - t, 0.85) + 0.8);
            CrownShapes.layer(blocks, cx, y, cz, rr, species, rnd, 0.20, gap * 0.5);
            if (y + 1 <= top) {
                CrownShapes.layer(blocks, cx, y + 1, cz, Math.max(0.9, rr - 1.4),
                        species, rnd, 0.30, gap * 0.5);
            }
        }
        CrownShapes.layer(blocks, cx, top - 1, cz, 1.3, species, rnd, 0.20, gap * 0.5);
        CrownShapes.ball(blocks, cx, top, cz, 1.6, species, rnd, 0.15);
    }

    /** 伞形冠（金合欢）：顶部两层大圆盘。 */
    private static void umbrellaCanopy(List<TreeBlock> blocks, int cx, int topY, int cz,
                                       double radius, TreeSpecies species, double gap, Random rnd) {
        CrownShapes.layer(blocks, cx, topY + 1, cz, radius, species, rnd, 0.15, gap);
        CrownShapes.layer(blocks, cx, topY - 1, cz, Math.max(1.5, radius - 1.0),
                species, rnd, 0.15, gap);
        CrownShapes.layer(blocks, cx, topY + 2, cz, Math.max(1.0, radius - 2.0),
                species, rnd, 0.15, gap);
    }

    /** 红树气根：基部四向随机两格 mangrove_roots。 */
    private static void roots(List<TreeBlock> blocks, int baseX, int groundY, int baseZ, Random rnd) {
        for (int i = 0; i < 2; i++) {
            int[] d = DIRS[rnd.nextInt(DIRS.length)];
            blocks.add(new TreeBlock(baseX + d[0], groundY + 1, baseZ + d[1],
                    "minecraft:mangrove_roots", "", 0));
        }
    }

    private static final int[][] DIRS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    /** 确定性种子：wu 坐标 + 树种。 */
    public static long seed(int wuX, int wuZ, TreeSpecies species) {
        long h = ((long) wuX << 32) ^ (wuZ & 0xFFFFFFFFL) ^ ((long) species.ordinal() << 56);
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }
}
