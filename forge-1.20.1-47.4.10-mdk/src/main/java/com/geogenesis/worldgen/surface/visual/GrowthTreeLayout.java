package com.geogenesis.worldgen.surface.visual;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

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
            // 金合欢：成树/老树搭伞；幼树/幼苗走分枝冠，保留可见枝杈。
            case ACACIA -> {
                if (stage == TreeStage.MATURE || stage == TreeStage.OLD) {
                    umbrella(raw, tip[0], by, tip[1], tip[2], radius, species, gap, rnd);
                } else {
                    branchCrown(raw, tip[0], by, tip[1], tip[2], height, radius,
                            species, stage, gap, rnd);
                }
            }
            // 幼树/青年树保留主枝结构：这是树形辨识度的来源，不能为了"圆"砍掉。
            default -> branchCrown(raw, tip[0], by, tip[1], tip[2], height, radius,
                    species, stage, gap, rnd);
        }
        // 红树：成树/老树在树干基部伸出几根支柱根（原木贴干斜撑到地面）。
        if (species == TreeSpecies.MANGROVE && (stage == TreeStage.MATURE || stage == TreeStage.OLD)) {
            stiltRoots(raw, bx, bz, by, species, rnd);
        }
        // 树木底部不生叶：低于「树高 30%（至少 2 格）」的叶块统一剔除。
        // 幼树/小树原先因叶簇半径容易垂到根部；这里是统一兜底，剩余叶仍由
        // LeafDistances 再裁掉超距/离原木过远的（见其 assign）。
        int minLeafY = by + Math.max(2, (int) Math.round(height * 0.30));
        raw.removeIf(b -> !b.isTrunk() && b.y() < minLeafY);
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
            // 云杉顶端整段让给叶尖：细叶层（半径 <1）盖不住树干侧面，会露出一圈树皮。
            // 小树留 1 格，中等树留 3 格，成树留 4 格，由 cone() 用叶层封顶。
            int skipTop = height >= 12 ? 4 : height >= 7 ? 3 : 1;
            boolean skipLast = species == TreeSpecies.SPRUCE && i >= height - skipTop;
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

    /**
     * 树种冠层风格参数（纯数据；后续 TreeForm 参数化的雏形）。
     *
     * @param branchLen 主枝长度系数（相对 canopyRadius）
     * @param rise      水平每走 1 格的平均抬升量（0.3=平展，0.6=上扬）
     * @param leafRx/ry/rz 枝端叶簇椭球比例（相对球半径）：扁宽/竖长由此区分
     * @param topSpread 顶冠半径系数（相对 canopyRadius）
     * @param domeLayers >0 时在主干上部叠出 N 层中央冠（白桦的竖长柱形）
     * @param drape     枝冠外缘垂挂叶概率（0=不垂挂）
     */
    private record CrownStyle(double branchLen, double rise,
                              double leafRx, double leafRy, double leafRz,
                              double topSpread, int domeLayers, double drape) { }

    private static CrownStyle styleOf(TreeSpecies sp) {
        return switch (sp) {
            case OAK      -> new CrownStyle(0.62, 0.58, 1.00, 0.95, 1.00, 0.58, 7, 0.0);
            case BIRCH    -> new CrownStyle(0.46, 0.66, 0.72, 1.22, 0.72, 0.50, 5, 0.0);
            case SPRUCE   -> new CrownStyle(0.60, 0.50, 0.90, 1.00, 0.90, 0.38, 0, 0.0);
            case JUNGLE   -> new CrownStyle(0.84, 0.52, 1.18, 0.82, 1.18, 0.52, 7, 0.18);
            case ACACIA   -> new CrownStyle(0.80, 0.40, 1.10, 0.75, 1.10, 0.55, 0, 0.0);
            case DARK_OAK -> new CrownStyle(0.72, 0.40, 1.22, 0.78, 1.22, 0.46, 0, 0.0);
            case MANGROVE -> new CrownStyle(0.55, 0.52, 0.95, 0.95, 0.95, 0.50, 5, 0.0);
            case CHERRY   -> new CrownStyle(0.75, 0.36, 1.16, 0.70, 1.16, 0.55, 3, 0.14);
        };
    }

    /** 阔叶/针阔混交的冠层：主枝 + 递归二叉分裂 + 末梢叶簇；老树部分枝为枯枝（不挂叶）。 */
    private static void branchCrown(List<TreeBlock> raw, int cx, int by, int topY, int cz,
                                    int height, double radius, TreeSpecies species,
                                    TreeStage stage, double gap, Random rnd) {
        CrownStyle st = styleOf(species);
        int primary = species.branchesFor(stage);
        double dead = species.deadBranchChance(stage);
        // 冠幅大的树多分裂一层，小树少分裂一层：青年树保留二叉分叉，
        // 否则只剩一两根光枝 + 叶团，像原版树一样死板（用户实机反馈）。
        int maxDepth = radius >= 4.0 ? 2 : 1;
        for (int b = 0; b < primary; b++) {
            // TinyEngine feed：主枝按顺序递减（第一根最长，后几根短）。
            double feed = 1.0 - 0.18 * b;
            // 方向均分 + 抖动：按角度圆周取 8 向（旧实现按角度下标取 DIRS，
            // 而 DIRS 表不是按角度排序的 ⇒ 主枝会挤在同一侧）。
            double angleF = (b + 0.5) * 8.0 / primary + (rnd.nextDouble() - 0.5) * 0.9;
            int angle = Math.floorMod((int) Math.floor(angleF), 8);
            int dx = ANGULAR_DIRS[angle][0];
            int dz = ANGULAR_DIRS[angle][1];
            // 高度递进：第一根最低、后面更高，形成金字塔冠。
            double hf = 0.38 + 0.42 * (primary <= 1 ? 0.5 : b / (double) (primary - 1));
            int ny = by + (int) Math.round(height * hf);
            int len = Math.max(2, (int) Math.round(
                    radius * st.branchLen() * (0.80 + 0.35 * rnd.nextDouble()) * feed));
            boolean leafy = rnd.nextDouble() >= dead;
            growBranch(raw, cx, ny, cz, dx, dz, len, species, rnd, 0, maxDepth,
                    leafy, gap, feed, radius, st);
        }
        // 中央穹顶只给成树/老树：幼树靠主枝+顶冠保留枝杈结构（用户明确要求）。
        if (st.domeLayers() > 0 && (stage == TreeStage.MATURE || stage == TreeStage.OLD)) {
            // 白桦：竖长柱形冠，中央叠 N 层椭圆穹顶（不止靠枝端叶球）。
            dome(raw, cx, topY, cz, radius * st.topSpread(), st.domeLayers(), species, gap, rnd);
        } else {
            // 顶部小冠：三层逐级收窄的小圆盘，替代整颗球形叶团（球顶很难看）。
            // 最下层略宽，填住主枝叶簇与顶冠之间的空隙。
            double topR = Math.max(1.0, radius * st.topSpread());
            CrownShapes.layer(raw, cx, topY - 1, cz, topR * 1.15, species, rnd, 0.22, gap);
            CrownShapes.layer(raw, cx, topY, cz, topR, species, rnd, 0.18, gap);
            CrownShapes.layer(raw, cx, topY + 1, cz, Math.max(0.6, topR * 0.6),
                    species, rnd, 0.20, gap);
        }
        if (stage == TreeStage.SAPLING) {
            // 幼苗顶冠只有 1~3 层，边缘稀疏容易漏出树干侧面。
            coverTrunkSides(raw, cx, topY - 1, topY, cz, species);
        }
        if (st.drape() > 0) {
            drape(raw, cx, topY, cz, radius, species, st.drape(), rnd);
        }
    }

    /** 保证冠内每层树干四侧都有叶（只补缺口，不改变已有轮廓）。 */
    private static void coverTrunkSides(List<TreeBlock> raw, int cx, int bottomY, int topY,
                                        int cz, TreeSpecies species) {
        Set<Long> occupied = new HashSet<>();
        for (TreeBlock b : raw) occupied.add(key(b.x(), b.y(), b.z()));
        for (int y = bottomY; y <= topY; y++) {
            for (int[] d : CARDINAL) {
                int x = cx + d[0];
                int z = cz + d[1];
                long k = key(x, y, z);
                if (occupied.add(k)) {
                    raw.add(new TreeBlock(x, y, z, species.leaves, "", 0));
                }
            }
        }
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42)
                | ((long) (y & 0x1FFFFF) << 21)
                | (z & 0x1FFFFFL);
    }

    /** 竖长椭圆穹顶（白桦用）：sin 轮廓，底部窄 → 中段最宽 → 顶部收尖。 */
    private static void dome(List<TreeBlock> raw, int cx, int topY, int cz, double maxR,
                             int layers, TreeSpecies species, double gap, Random rnd) {
        int bottom = topY - layers + 1;
        for (int i = 0; i < layers; i++) {
            double u = (i + 0.5) / layers;
            double f = Math.pow(Math.sin(Math.PI * u), 0.75);
            double r = Math.max(1.3, maxR * f);
            CrownShapes.layer(raw, cx, bottom + i, cz, r, species, rnd, 0.16, gap);
        }
        raw.add(new TreeBlock(cx, topY + 1, cz, species.leaves, "", 0));
    }

    /** 外缘垂挂叶（丛林/樱花）：取枝冠外侧叶块向下垂 1~2 格，形成垂枝轮廓。 */
    private static void drape(List<TreeBlock> raw, int cx, int topY, int cz, double radius,
                              TreeSpecies species, double chance, Random rnd) {
        List<TreeBlock> snapshot = new ArrayList<>(raw);
        double minR = radius * 0.55;
        double minR2 = minR * minR;
        for (TreeBlock b : snapshot) {
            if (b.isTrunk() || b.y() < topY - 3) continue;
            double dx = b.x() - cx;
            double dz = b.z() - cz;
            if (dx * dx + dz * dz < minR2) continue;
            if (rnd.nextDouble() >= chance) continue;
            raw.add(new TreeBlock(b.x(), b.y() - 1, b.z(), species.leaves, "", 0));
            if (chance > 0.15 && rnd.nextBoolean()) {
                raw.add(new TreeBlock(b.x(), b.y() - 2, b.z(), species.leaves, "", 0));
            }
        }
    }

    /**
     * 递归二叉分裂枝（TinyEngine 生长模型的方块离散版）：
     * 斜向 6 邻接生长；未到最大深度就分叉（一根沿原方向、一根转 90°），
     * 末梢挂椭球叶簇（随树种风格与冠幅缩放）。
     */
    private static void growBranch(List<TreeBlock> raw, int x, int y, int z,
                                   int dx, int dz, int len, TreeSpecies species, Random rnd,
                                   int depth, int maxDepth, boolean leafy, double gap,
                                   double feed, double crownRadius, CrownStyle st) {
        int y0 = y;
        double kr = Math.min(1.0, crownRadius / 2.8);
        for (int s = 1; s <= len; s++) {
            int targetY = y0 + (int) Math.round(s * st.rise());
            while (y < targetY) {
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
            // 沿枝挂叶：不是只在末端堆一团，而是每段枝上都长小叶簇
            // （TinyEngine「沿枝撒叶」观感，青年树也因此保留可见枝杈）。
            if (leafy && (s == len || rnd.nextDouble() < 0.55)) {
                double pr = Math.max(0.85, 1.25 * kr * (0.80 + 0.40 * rnd.nextDouble()));
                leafPuff(raw, x, y + 1, z, pr, species, rnd, gap, st);
            }
        }
        if (leafy && depth < maxDepth && len >= 2) {
            // 二叉分裂：A 沿原方向继续，B 转 90° 展开；子枝长度随深度衰减。
            int sign = rnd.nextBoolean() ? 1 : -1;
            int sdx = -dz * sign;
            int sdz = dx * sign;
            if (sdx == 0 && sdz == 0) { sdx = 1; sdz = 0; }
            int childLen = Math.max(1, len - 1);
            growBranch(raw, x, y, z, dx, dz, childLen, species, rnd, depth + 1, maxDepth,
                    leafy, gap, feed * 0.85, crownRadius, st);
            growBranch(raw, x, y, z, sdx, sdz, childLen, species, rnd, depth + 1, maxDepth,
                    leafy, gap, feed * 0.70, crownRadius, st);
        } else if (leafy) {
            // 末梢叶簇：主团 + 2 个偏移小团，边缘由噪声撕开，避免"方块球"。
            double k = Math.min(1.0, crownRadius / 2.8);
            double base = (depth == 0 ? 2.4 : 2.05) * k * k * Math.sqrt(k);
            double r = Math.max(1.1, base * (0.75 + 0.45 * feed) + 0.4 * rnd.nextDouble());
            leafPuff(raw, x, y + 1, z, r * 0.78, species, rnd, gap, st);
            int ox = rnd.nextBoolean() ? 1 : -1;
            int oz = rnd.nextBoolean() ? 1 : -1;
            int oy = rnd.nextInt(3) - 1;
            leafPuff(raw, x + ox, y + 1 + oy, z, r * 0.52, species, rnd, gap, st);
            leafPuff(raw, x, y + 1 - oy, z + oz, r * 0.48, species, rnd, gap, st);
        }
    }

    /** 单个叶团：按树种椭球比例 + 边缘噪声稀疏。 */
    private static void leafPuff(List<TreeBlock> raw, int x, int y, int z, double r,
                                 TreeSpecies species, Random rnd, double gap, CrownStyle st) {
        if (r < 0.55) return;
        CrownShapes.cluster(raw, x, y, z,
                Math.max(0.6, r * st.leafRx()), Math.max(0.6, r * st.leafRy()),
                Math.max(0.6, r * st.leafRz()),
                species, rnd, 0.06 + gap * 1.5);
    }

    /** 云杉：阶梯式层状锥冠（每 2 格一层 + 裙边），逐层收窄至顶尖单块（无球形叶团）。 */
    private static void cone(List<TreeBlock> raw, int cx, int cz, int groundY,
                             int height, double radius, TreeSpecies species,
                             double gap, Random rnd) {
        int from = groundY + Math.max(2, (int) Math.round(height * 0.30));
        int top = groundY + height;
        for (int y = from; y <= top; y += 2) {
            double t = (y - from) / (double) Math.max(1, top - from);
            double rr = Math.max(0.8, radius * Math.pow(1.0 - t, 0.85) + 0.4);
            CrownShapes.layer(raw, cx, y, cz, rr, species, rnd, 0.20, gap * 0.5);
            // 裙边：下一层小一圈，形成原版云杉的层间台阶。
            // 半径下限 1.2 保证偶数层也盖住树干侧面，否则层间会露出一圈树皮。
            if (y + 1 < top) {
                CrownShapes.layer(raw, cx, y + 1, cz, Math.max(1.2, rr - 1.4),
                        species, rnd, 0.30, gap * 0.5);
            }
        }
        // 叶尖：原木已让出顶端，用 3 层逐级收窄的小十字封顶，再单块收尖。
        int tip = Math.max(from, top - 3);
        for (int k = 0; tip + k < top; k++) {
            CrownShapes.layer(raw, cx, tip + k, cz, Math.max(1.0, 1.5 - 0.2 * k),
                    species, rnd, 0.20, gap * 0.5);
        }
        raw.add(new TreeBlock(cx, top, cz, species.leaves, "", 0));
    }

    /** 金合欢：斜干顶部的伞形冠 + 4 向短枝（垂直/水平分步，连续）。 */
    private static void umbrella(List<TreeBlock> raw, int cx, int by, int topY, int cz,
                                 double radius, TreeSpecies species, double gap, Random rnd) {
        for (int dir = 0; dir < 4; dir++) {
            int dx = CARDINAL[dir][0];
            int dz = CARDINAL[dir][1];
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
        // 顶盖必须盖住伞骨伸出的 2 格：老树冠幅缩到 3.7 时，0.45*R 只有 1.7，会露原木。
        CrownShapes.layer(raw, cx, topY + 1, cz, Math.max(1.2, radius), species, rnd, 0.08, gap);
        CrownShapes.layer(raw, cx, topY - 1, cz, Math.max(1.2, radius * 0.72),
                species, rnd, 0.10, gap);
        CrownShapes.layer(raw, cx, topY + 2, cz, Math.max(2.2, radius * 0.45),
                species, rnd, 0.10, gap);
    }

    /** 金合欢幼树/幼苗：三层扁平小冠（底层最宽、向上迅速收窄），不搭露木的伞骨。 */
    private static void flatCrown(List<TreeBlock> raw, int cx, int topY, int cz,
                                  double radius, TreeSpecies species, double gap, Random rnd) {
        double r = Math.max(1.1, radius * 0.95);
        CrownShapes.layer(raw, cx, topY, cz, r, species, rnd, 0.14, gap);
        CrownShapes.layer(raw, cx, topY + 1, cz, Math.max(1.0, r * 0.80),
                species, rnd, 0.14, gap);
        CrownShapes.layer(raw, cx, topY + 2, cz, Math.max(0.7, r * 0.42),
                species, rnd, 0.16, gap);
        coverTrunkSides(raw, cx, topY, topY, cz, species);
    }

    /** 红树支柱根：贴干斜撑到地面（全程 6 邻接），随机省去 1 条形成不对称。 */
    private static void stiltRoots(List<TreeBlock> raw, int bx, int bz, int groundY,
                                   TreeSpecies species, Random rnd) {
        for (int dir = 0; dir < 4; dir++) {
            if (rnd.nextDouble() < 0.12) continue;
            int dx = CARDINAL[dir][0];
            int dz = CARDINAL[dir][1];
            raw.add(new TreeBlock(bx + dx, groundY + 1, bz + dz, species.log, "y", 0));
            raw.add(new TreeBlock(bx + dx, groundY, bz + dz, species.log, "y", 0));
            raw.add(new TreeBlock(bx + 2 * dx, groundY, bz + 2 * dz, species.log, "y", 0));
        }
    }

    /** 2×2 巨树板根：从主干外缘向外 1 格 → 再向外 1 格并下沉 1 格（全程相邻）。 */
    private static void buttress(List<TreeBlock> raw, int baseX, int baseZ, int groundY,
                                 int width, TreeSpecies species, Random rnd) {
        for (int dir = 0; dir < 4; dir++) {
            int dx = CARDINAL[dir][0];
            int dz = CARDINAL[dir][1];
            int ex = dx > 0 ? baseX + width : dx < 0 ? baseX - 1 : baseX;
            int ez = dz > 0 ? baseZ + width : dz < 0 ? baseZ - 1 : baseZ;
            raw.add(new TreeBlock(ex, groundY + 1, ez, species.log, "y", 0));
            raw.add(new TreeBlock(ex + dx, groundY, ez + dz, species.log, "y", 0));
        }
    }

    /** 按角度圆周排序的 8 向（0°→315°，每 45° 一格）；主枝均分必须用它。 */
    private static final int[][] ANGULAR_DIRS = {
            {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    /** 四个正方向（伞骨/板根/支柱根用）。 */
    private static final int[][] CARDINAL = {
            {1, 0}, {0, 1}, {-1, 0}, {0, -1}
    };
}
