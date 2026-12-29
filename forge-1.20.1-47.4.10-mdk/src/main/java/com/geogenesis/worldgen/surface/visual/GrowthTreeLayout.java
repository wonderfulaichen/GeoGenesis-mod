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
 *
 * <p>形态参数来自 {@link TreeForm}（由 {@link BiomeFormResolver} 按群系/气候解析），
 * 树种只作为方块材料 palette；不再有 `switch(species)` 的形态分派。</p>
 */
public final class GrowthTreeLayout implements TreeLayout {

    /**
     * 主枝中心相对树锚点的最大水平伸展（MC blocks，欧氏距离）。
     *
     * <p>MC FEATURES 的 WorldGenRegion 只允许写中心 chunk ±1 邻 chunk（{@code writeRadiusCutoff=1}）；
     * 锚点可在当前 chunk 任意位置，因此单棵树相对锚点的最大方块偏移必须 ≤16 blocks，才能保证
     * 任何位置都不写 far chunk（否则方块被 MC 拒绝，树冠缺块）。这里只在布局阶段约束枝展，
     * 不按 chunk 边界剔除/裁剪树木，避免网格状无树带。末梢叶簇再占约 3.5 blocks。</p>
     */
    private static final double MAX_BRANCH_REACH = 10.0;

    @Override
    public TreeSpecies select(SurfaceVisualInput ground) {
        return TreeSpecies.select(ground, TreeSpecies.treeLineE(ground));
    }

    @Override
    public TreeForm selectForm(SurfaceVisualInput ground, String biomeId, Set<String> biomeTags) {
        return BiomeFormResolver.resolve(biomeId, biomeTags, ground, TreeSpecies.treeLineE(ground));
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
        return layout(ground, TreeForm.of(species), seed, stage);
    }

    @Override
    public TreePlacement layout(SurfaceVisualInput ground, TreeForm form, long seed,
                                TreeStage stage) {
        TreeSpecies species = form.palette();
        Random rnd = new Random(seed);
        int[] anchor = StaticTreeLayout.blockAnchor(ground, seed);
        int bx = anchor[0];
        int bz = anchor[1];
        int by = (int) Math.floor(ground.groundY());
        int width = form.widthFor(stage);
        int height = form.heightFor(stage, rnd);
        double radius = form.canopyFor(stage,
                form.canopyRadius() * (0.85 + 0.30 * rnd.nextDouble()));
        double gap = form.leafGapFor(stage);
        List<TreeBlock> raw = new ArrayList<>();
        int[] tip = trunk(raw, bx, by, bz, height, width, species, form, rnd);
        if (width > 1 && form.hasButtress()) buttress(raw, bx, bz, by, width, species, rnd);
        switch (form.crown()) {
            case CONE -> cone(raw, tip[0], tip[2], by, height, radius, form, gap, rnd);
            case PALM -> palmCrown(raw, tip[0], tip[1], tip[2], radius, form, gap, rnd);
            case COLUMN -> column(raw, tip[0], tip[2], by, height, radius, form, gap, rnd);
            // 伞形：成树/老树搭伞；幼树/幼苗走分枝冠，保留可见枝杈。
            case UMBRELLA -> {
                if (stage == TreeStage.MATURE || stage == TreeStage.OLD) {
                    umbrella(raw, tip[0], by, tip[1], tip[2], radius, form, gap, rnd);
                } else {
                    branchCrown(raw, tip[0], by, tip[1], tip[2], height, radius,
                            form, stage, gap, rnd, width);
                }
            }
            // 幼树/青年树保留主枝结构：这是树形辨识度的来源，不能为了"圆"砍掉。
            default -> branchCrown(raw, tip[0], by, tip[1], tip[2], height, radius,
                    form, stage, gap, rnd, width);
        }
        // 沼泽/湿生浅根树种：基部外展根盘（oak_log 原木根托，R004 允许原木枝干），适配多雨湿地观感。
        if (form.crown() != TreeForm.CrownKind.PALM
                && ("swamp_oak".equals(form.id()) || "willow".equals(form.id()))) {
            swampRootFlare(raw, bx, bz, by, species, rnd);
        }
        // 红树：成树/老树在树干基部伸出气根（原版 mangrove_roots 方块）。
        if (species == TreeSpecies.MANGROVE && (stage == TreeStage.MATURE || stage == TreeStage.OLD)) {
            stiltRoots(raw, bx, bz, by, species, rnd);
        }
        // 树木底部不生叶：低于「树高 30%（至少 2 格）」的叶块统一剔除。
        // 幼树/小树原先因叶簇半径容易垂到根部；这里是统一兜底，剩余叶仍由
        // LeafDistances 再裁掉超距/离原木过远的（见其 assign）。
        int minLeafY = by + Math.max(2, (int) Math.round(height * 0.30));
        raw.removeIf(b -> !b.isTrunk() && b.y() < minLeafY);
        return StaticTreeLayout.placements(ground, species, form, stage, by, raw, height, radius,
                bx, bz);
    }

    /** 主干：宽 1 或 2×2；倾斜偏移处补水平原木，保证 6 邻域连续。 */
    private static int[] trunk(List<TreeBlock> raw, int baseX, int groundY, int baseZ,
                               int height, int width, TreeSpecies species, TreeForm form,
                               Random rnd) {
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
        int leanEvery = form.crown() == TreeForm.CrownKind.UMBRELLA ? 3 : 5;
        for (int i = 0; i < height; i++) {
            int y = groundY + 1 + i;
            // 云杉顶端整段让给叶尖：细叶层（半径 <1）盖不住树干侧面，会露出一圈树皮。
            // 小树留 1 格，中等树留 3 格，成树留 4 格，由 cone() 用叶层封顶。
            // 其余冠形也把最后一格主干让给顶冠叶团（树顶/末端由叶团自然包住，不靠另加封顶叶）。
            // 棕榈例外：叶羽自顶端一圈放射，顶芯叶在 topY+1；若抽掉 topY 主干，叶环与主干
            // 只剩斜邻接（6 邻域不可达），LeafDistances 会把整圈叶全部裁掉（palm leafBlocks=0）。
            int skipTop = height >= 12 ? 4 : height >= 7 ? 3 : 1;
            boolean skipLast = (form.crown() == TreeForm.CrownKind.CONE
                    || form.crown() == TreeForm.CrownKind.COLUMN)
                    ? i >= height - skipTop
                    : form.crown() == TreeForm.CrownKind.PALM ? false : i == height - 1;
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

    /** 阔叶/针阔混交的冠层：主枝 + 递归二叉分裂 + 末梢叶簇；老树部分枝为枯枝（不挂叶）。 */
    private static void branchCrown(List<TreeBlock> raw, int cx, int by, int topY, int cz,
                                    int height, double radius, TreeForm form,
                                    TreeStage stage, double gap, Random rnd, int trunkWidth) {
        TreeSpecies species = form.palette();
        int primary = form.branchesFor(stage);
        double dead = form.deadBranchChance(stage);
        // 冠幅大的树多分裂一层，小树少分裂一层：青年树保留二叉分叉，
        // 否则只剩一两根光枝 + 叶团，像原版树一样死板（用户实机反馈）。
        int maxDepth = radius >= 4.0 ? 2 : 1;
        for (int b = 0; b < primary; b++) {
            // TinyEngine feed：主枝按顺序递减（第一根最长，后几根短）。
            double feed = 1.0 - 0.18 * b;
            // 方向：8 向按角度圆周均分 + 抖动（像素线段可沿任意角度绘制，不限制到 4 向）。
            double angleF = (b + 0.5) * 8.0 / primary + (rnd.nextDouble() - 0.5) * 0.9;
            int angle = Math.floorMod((int) Math.floor(angleF), 8);
            int dx = ANGULAR_DIRS[angle][0];
            int dz = ANGULAR_DIRS[angle][1];
            // 高度递进：第一根最低、后面更高，形成金字塔冠（起枝高度由形态参数控制）。
            double hf = form.branchStart()
                    + form.branchSpan() * (primary <= 1 ? 0.5 : b / (double) (primary - 1));
            int ny = by + (int) Math.round(height * hf);
            int len = Math.max(2, (int) Math.round(
                    radius * form.branchLen() * (0.80 + 0.35 * rnd.nextDouble()) * feed));
            boolean leafy = rnd.nextDouble() >= dead;
            growBranch(raw, cx, ny, cz, dx, dz, len, form, rnd, 0, maxDepth,
                    leafy, gap, feed, radius, cx, cz);
        }
        // 中央穹顶只给成树/老树：幼树靠主枝+顶冠保留枝杈结构（用户明确要求）。
        // 叶团中心取树干几何中心（2×2 干为 (tx+0.5, tz+0.5)），拉近末端而非加大半径。
        double topCx = cx + 0.5 * (trunkWidth - 1);
        double topCz = cz + 0.5 * (trunkWidth - 1);
        if (form.domeLayers() > 0 && (stage == TreeStage.MATURE || stage == TreeStage.OLD)) {
            // 白桦：竖长柱形冠，中央叠 N 层椭圆穹顶（不止靠枝端叶球）。
            dome(raw, topCx, topY, topCz, radius * form.topSpread(), form.domeLayers(),
                    species, gap, rnd, trunkWidth);
        } else {
            // 顶部小冠：三层逐级收窄的小圆盘，替代整颗球形叶团（球顶很难看）。
            // 最下层略宽，填住主枝叶簇与顶冠之间的空隙；顶两层不留噪声空洞，保证封住树顶。
            double topR = Math.max(1.0, radius * form.topSpread());
            CrownShapes.layerCentered(raw, topCx, topY - 1, topCz, topR * 1.15,
                    species, rnd, 0.22, gap);
            CrownShapes.layerCentered(raw, topCx, topY, topCz, topR,
                    species, rnd, 0.18, 0.0);
            CrownShapes.layerCentered(raw, topCx, topY + 1, topCz,
                    Math.max(0.6, topR * 0.6), species, rnd, 0.20, 0.0);
        }
        if (stage == TreeStage.SAPLING) {
            // 幼苗顶冠只有 1~3 层，边缘稀疏容易漏出树干侧面。
            coverTrunkSides(raw, cx, topY - 1, topY, cz, species);
        }
        if (form.drape() > 0) {
            drape(raw, cx, topY, cz, radius, species, form.drape(), rnd);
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
    private static void dome(List<TreeBlock> raw, double cx, int topY, double cz, double maxR,
                             int layers, TreeSpecies species, double gap, Random rnd,
                             int trunkWidth) {
        int bottom = topY - layers + 1;
        for (int i = 0; i < layers; i++) {
            double u = (i + 0.5) / layers;
            double f = Math.pow(Math.sin(Math.PI * u), 0.75);
            double r = Math.max(1.3, maxR * f);
            // 顶层（树顶）不留噪声空洞，保证叶团封住主干顶端。
            CrownShapes.layerCentered(raw, cx, bottom + i, cz, r, species, rnd, 0.16,
                    i == layers - 1 ? 0.0 : gap);
        }
        CrownShapes.layerCentered(raw, cx, topY + 1, cz, trunkWidth > 1 ? 0.75 : 0.0,
                species, rnd, 0.0, 0.0);
    }

    /** 外缘垂挂叶（丛林/樱花/沼泽橡）：取枝冠外侧叶块向下垂 1~2 格，形成垂枝轮廓。 */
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
            if (chance > 0.35 && rnd.nextBoolean()) {
                raw.add(new TreeBlock(b.x(), b.y() - 3, b.z(), species.leaves, "", 0));
            }
        }
    }

    /**
     * 递归二叉分裂枝（TinyEngine 生长模型的方块离散版）：
     * 斜向 6 邻接生长；未到最大深度就分叉（一根沿原方向、一根转 90°），
     * 沿枝挂小叶簇，末梢为主团 + 偏移小团。
     */
    private static void growBranch(List<TreeBlock> raw, int x, int y, int z,
                                   int dx, int dz, int len, TreeForm form, Random rnd,
                                   int depth, int maxDepth, boolean leafy, double gap,
                                   double feed, double crownRadius,
                                   int originX, int originZ) {
        TreeSpecies species = form.palette();
        int y0 = y;
        double kr = Math.min(1.0, crownRadius / 2.8);
        boolean stepped = false;
        for (int s = 1; s <= len; s++) {
            int nx = x + dx, nz = z + dz;
            double rx = nx - originX, rz = nz - originZ;
            if (rx * rx + rz * rz > MAX_BRANCH_REACH * MAX_BRANCH_REACH) break;
            int targetY = y0 + (int) Math.round(s * form.rise());
            if (targetY > y) y = targetY;
            // 像素线段：沿方向每步只落 1 个原木（dx/dz 可同时非 0，角接不补 L 拐角中间块）。
            x = nx;
            z = nz;
            stepped = true;
            String axis = dx != 0 && dz != 0 ? (s % 2 == 0 ? "x" : "z")
                    : dx != 0 ? "x" : "z";
            raw.add(new TreeBlock(x, y, z, species.log, axis, 0));
            // 沿枝挂叶簇（保持枝杈可见）；枝顶不逐段盖叶，只保证末端有叶。
            if (leafy && (s == len || rnd.nextDouble() < 0.55)) {
                double pr = Math.max(0.85, 1.25 * kr * (0.80 + 0.40 * rnd.nextDouble()));
                leafPuff(raw, x, y + 1, z, pr, form, rnd, gap);
            }
        }
        if (leafy && stepped && depth < maxDepth && len >= 2) {
            // 二叉分裂：A 沿原方向继续，B 转 90° 展开；子枝长度随深度衰减。
            int sign = rnd.nextBoolean() ? 1 : -1;
            int sdx = -dz * sign;
            int sdz = dx * sign;
            if (sdx == 0 && sdz == 0) { sdx = 1; sdz = 0; }
            int childLen = Math.max(1, len - 1);
            growBranch(raw, x, y, z, dx, dz, childLen, form, rnd, depth + 1, maxDepth,
                    leafy, gap, feed * 0.85, crownRadius, originX, originZ);
            growBranch(raw, x, y, z, sdx, sdz, childLen, form, rnd, depth + 1, maxDepth,
                    leafy, gap, feed * 0.70, crownRadius, originX, originZ);
        } else if (leafy && stepped) {
            // 末梢：沿枝方向拉长的**小叶梢**（不是圆球团），叶团中心贴近枝端并向前探一点；
            // 主叶簇盖住枝端顶部/四周，前伸小簇补住枝端正面。
            double k = Math.min(1.0, crownRadius / 2.8);
            double r = Math.max(1.15, (1.15 + 0.30 * feed) * (0.75 + 0.35 * k)
                    + 0.25 * rnd.nextDouble());
            double along = r * 1.35, perp = r * 0.85;
            double vert = Math.max(1.0, r * 0.85);
            double rx, rz;
            if (dx != 0 && dz != 0) {
                rx = along;
                rz = along;
            } else if (dx != 0) {
                rx = along;
                rz = perp;
            } else {
                rx = perp;
                rz = along;
            }
            CrownShapes.cluster(raw, x, y + 1, z, rx, vert, rz,
                    species, rnd, 0.03 + gap);
            CrownShapes.cluster(raw, x + dx, y + 1, z + dz, perp, vert * 0.90, perp,
                    species, rnd, 0.05 + gap);
        }
    }

    /** 单个叶团：按树种椭球比例 + 边缘噪声稀疏。 */
    private static void leafPuff(List<TreeBlock> raw, int x, int y, int z, double r,
                                 TreeForm form, Random rnd, double gap) {
        if (r < 0.55) return;
        CrownShapes.cluster(raw, x, y, z,
                Math.max(0.6, r * form.leafRx()), Math.max(0.6, r * form.leafRy()),
                Math.max(0.6, r * form.leafRz()),
                form.palette(), rnd, 0.06 + gap * 1.5);
    }

    /** 云杉：阶梯式层状锥冠（每 2 格一层 + 裙边），逐层收窄至顶尖单块（无球形叶团）。 */
    private static void cone(List<TreeBlock> raw, int cx, int cz, int groundY,
                             int height, double radius, TreeForm form,
                             double gap, Random rnd) {
        TreeSpecies species = form.palette();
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
                                 double radius, TreeForm form, double gap, Random rnd) {
        TreeSpecies species = form.palette();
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

    /** 柱形（柏树）：从下到上连续密集的窄柱，中段略宽、顶端收尖。 */
    private static void column(List<TreeBlock> raw, int cx, int cz, int groundY,
                               int height, double radius, TreeForm form, double gap, Random rnd) {
        TreeSpecies species = form.palette();
        int from = groundY + Math.max(2, (int) Math.round(height * 0.22));
        int top = groundY + height;
        for (int y = from; y <= top; y++) {
            double t = (y - from) / (double) Math.max(1, top - from);
            double profile = 0.58 + 0.42 * Math.sin(Math.PI * t);
            double taper = 1.0 - 0.80 * t * t * t;
            // 半径下限 1.05：顶部各层至少是十字叶层，不会收成一根光秃的 1×1 叶柱。
            double rr = Math.max(1.05, radius * profile * taper);
            CrownShapes.layer(raw, cx, y, cz, rr, species, rnd, 0.14, gap * 0.5);
        }
        raw.add(new TreeBlock(cx, top + 1, cz, species.leaves, "", 0));
    }

    /** 棕榈：单干顶生放射状下垂叶羽（8 向，斜向逐轴步进保证 6 邻接）。 */
    private static void palmCrown(List<TreeBlock> raw, int cx, int topY, int cz,
                                  double radius, TreeForm form, double gap, Random rnd) {
        TreeSpecies species = form.palette();
        int len = Math.max(4, (int) Math.round(radius * 1.1));
        int[] dirs = {0, 1, 3, 4, 5, 7};
        for (int dir : dirs) {
            int dx = ANGULAR_DIRS[dir][0];
            int dz = ANGULAR_DIRS[dir][1];
            int fx = cx, fz = cz, fy = topY;
            for (int s = 1; s <= len; s++) {
                // 先水平（斜向分 x/z 两步），再在同一列垂直下垂：全程 6 邻接。
                if (dx != 0) {
                    fx += dx;
                    raw.add(new TreeBlock(fx, fy, fz, species.leaves, "", 0));
                }
                if (dz != 0) {
                    fz += dz;
                    raw.add(new TreeBlock(fx, fy, fz, species.leaves, "", 0));
                }
                int ty = palmDropY(topY, s, len);
                while (fy > ty) {
                    fy--;
                    raw.add(new TreeBlock(fx, fy, fz, species.leaves, "", 0));
                }
                // 末段加一对侧叶，形成羽状尖端（中段保持细线，避免糊成一团）。
                if (s >= len - 1) {
                    int px = dx == 0 ? 1 : 0;
                    int pz = dz == 0 ? 1 : 0;
                    raw.add(new TreeBlock(fx + px, fy, fz + pz, species.leaves, "", 0));
                    raw.add(new TreeBlock(fx - px, fy, fz - pz, species.leaves, "", 0));
                }
            }
        }
        raw.add(new TreeBlock(cx, topY + 1, cz, species.leaves, "", 0));
    }

    /** 棕榈叶羽高度：前段上扬 1 格，后段按比例下垂。 */
    private static int palmDropY(int topY, int s, int len) {
        if (s <= 1) return topY;
        double t = (s - 1) / (double) Math.max(1, len - 1);
        return topY - (int) Math.round(t * t * 4.5);
    }

    /**
     * 沼泽根盘：四向外展 L 形根托（全程 6 邻接，内端接主干、外端扎入地表泥层），全部用原木。
     */
    private static void swampRootFlare(List<TreeBlock> raw, int bx, int bz, int groundY,
                                       TreeSpecies species, Random rnd) {
        String axisH = "x";
        for (int dir = 0; dir < 4; dir++) {
            if (rnd.nextDouble() < 0.15) continue;
            int dx = CARDINAL[dir][0], dz = CARDINAL[dir][1];
            axisH = dx != 0 ? "x" : "z";
            raw.add(new TreeBlock(bx + dx, groundY + 1, bz + dz, species.log, axisH, 0));
            raw.add(new TreeBlock(bx + 2 * dx, groundY + 1, bz + 2 * dz, species.log, axisH, 0));
            raw.add(new TreeBlock(bx + 2 * dx, groundY, bz + 2 * dz, species.log, "y", 0));
        }
    }

    /** 红树支柱根：使用原版 mangrove_roots（MC 气根方块），贴干外展 L 形撑入水下泥底（全程 6 邻接）。 */
    private static void stiltRoots(List<TreeBlock> raw, int bx, int bz, int groundY,
                                   TreeSpecies species, Random rnd) {
        for (int dir = 0; dir < 4; dir++) {
            if (rnd.nextDouble() < 0.12) continue;
            int dx = CARDINAL[dir][0];
            int dz = CARDINAL[dir][1];
            raw.add(new TreeBlock(bx + dx, groundY + 2, bz + dz, "minecraft:mangrove_roots", "y", 0));
            raw.add(new TreeBlock(bx + dx, groundY + 1, bz + dz, "minecraft:mangrove_roots", "y", 0));
            raw.add(new TreeBlock(bx + 2 * dx, groundY + 1, bz + 2 * dz, "minecraft:mangrove_roots", dx != 0 ? "x" : "z", 0));
            raw.add(new TreeBlock(bx + 2 * dx, groundY, bz + 2 * dz, "minecraft:mangrove_roots", "y", 0));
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
