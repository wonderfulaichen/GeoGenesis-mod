package com.geogenesis.worldgen.surface.visual;

/**
 * R004 §3.2/§3.3：树种与生态适宜度（纯 Java）。
 *
 * <p>全部使用原版树木方块：原木/木头（{@code *_log}）、树叶（{@code *_leaves}）；
 * 红树额外允许 {@code mangrove_roots}。不使用台阶/楼梯/栅栏/圆石/泥土等非树木方块。
 * 树枝只用整块原木的轴向段阶梯式摆放。</p>
 */
public enum TreeSpecies {
    OAK("minecraft:oak_log", "minecraft:oak_leaves", 14, 20, 5.5, 4, 1, 0x6B4A2E, 0x4F7A2E),
    BIRCH("minecraft:birch_log", "minecraft:birch_leaves", 16, 24, 4.5, 3, 1, 0xD8D0C0, 0x8FBF6A),
    SPRUCE("minecraft:spruce_log", "minecraft:spruce_leaves", 22, 34, 4.2, 3, 1, 0x4A3524, 0x2E5A3A),
    JUNGLE("minecraft:jungle_log", "minecraft:jungle_leaves", 24, 38, 7.0, 5, 2, 0x6B5A3A, 0x3E7A2A),
    ACACIA("minecraft:acacia_log", "minecraft:acacia_leaves", 10, 16, 6.0, 4, 1, 0x8A6B4A, 0xA8A04A),
    DARK_OAK("minecraft:dark_oak_log", "minecraft:dark_oak_leaves", 15, 22, 6.5, 5, 2, 0x4A3020, 0x3A5A2A),
    MANGROVE("minecraft:mangrove_log", "minecraft:mangrove_leaves", 11, 17, 5.5, 3, 1, 0x6B4A3A, 0x3A6A4A),
    CHERRY("minecraft:cherry_log", "minecraft:cherry_leaves", 13, 19, 5.5, 3, 1, 0x6B3A3A, 0xE8A0B8);

    public final String log;
    public final String leaves;
    public final int minHeight;
    public final int maxHeight;
    /** 冠幅半径（block）。 */
    public final double canopyRadius;
    /** 分枝数量基准（0..N）。 */
    public final int branches;
    /** 主干宽度（1 或 2）：2 = 2×2 原木巨树。 */
    public final int trunkWidth;
    /** 调试/3D 预览色（不是游戏材质）。 */
    public final int logRgb;
    public final int leavesRgb;

    TreeSpecies(String log, String leaves, int minHeight, int maxHeight,
                double canopyRadius, int branches, int trunkWidth,
                int logRgb, int leavesRgb) {
        this.log = log;
        this.leaves = leaves;
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;
        this.canopyRadius = canopyRadius;
        this.branches = branches;
        this.trunkWidth = trunkWidth;
        this.logRgb = logRgb;
        this.leavesRgb = leavesRgb;
    }

    /**
     * 生态选择：只按 {@link SurfaceVisualInput} 的气候/水/海拔；不做邻域竞争。
     *
     * @param treeLineE 树线 e（通常取雪线下方一小段）
     */
    public static TreeSpecies select(SurfaceVisualInput in, double treeLineE) {
        double t = in.temperature();
        double h = in.humidity();
        if (in.nearWater() && t > 0.35 && h > 0.15) return MANGROVE;
        if (t > 0.55 && h > 0.35) return JUNGLE;
        if (t > 0.40 && h < -0.05) return ACACIA;
        if (t > 0.25 && h > 0.50) return CHERRY;
        if (t > 0.05 && h > 0.38) return DARK_OAK;
        if (t < -0.18 || in.groundE() > treeLineE - 0.10) return SPRUCE;
        if (t < 0.10 && h > 0.05) return BIRCH;
        return OAK;
    }

    /**
     * 每格生成概率（0..1）。V1 无邻域竞争；密度只由气候/坡度/风化层/水边决定。
     * 格 = {@code cellBlocks} 方块，所以概率按格算。
     */
    public static double density(SurfaceVisualInput in, double treeLineE) {
        if (!in.land() || in.aboveSnowLine()) return 0.0;
        if (in.groundE() > treeLineE) return 0.0;
        if (in.slope() > TreeTuning.slopeLimit()) return 0.0;
        if (in.waterDepth() > 0.2) return 0.0;
        double wet = SurfaceBlockClassifier.smoothstep(-0.55, 0.45, in.humidity());
        double cover = 0.010 + 0.075 * wet;
        cover *= 1.0 - SurfaceBlockClassifier.smoothstep(0.30, 0.62, in.slope());
        cover *= SurfaceBlockClassifier.smoothstep(0.0, 0.55, in.regolithBlocks());
        // 极干旱区几乎不成林
        cover *= 0.15 + 0.85 * SurfaceBlockClassifier.smoothstep(-0.60, -0.10, in.humidity());
        return Math.min(1.0, cover * TreeTuning.densityMul());
    }

    /** 树线：雪线下方一段；温度极低再压一档；可在「树木生成」页配置偏移。 */
    public static double treeLineE(SurfaceVisualInput in) {
        return in.snowLineE() - 0.08 + TreeTuning.treeLineOffsetE();
    }

    // ==================== 生长阶段参数 ====================

    /** 该阶段的高度（block）；OLD 比成树更高。 */
    public int heightFor(TreeStage stage, java.util.Random rnd) {
        return switch (stage) {
            case SAPLING -> 2 + rnd.nextInt(3);
            case YOUNG -> {
                int lo = Math.max(4, (int) Math.round(minHeight * 0.35));
                int hi = Math.max(lo + 2, (int) Math.round(minHeight * 0.70));
                yield lo + rnd.nextInt(hi - lo + 1);
            }
            case MATURE -> minHeight + rnd.nextInt(maxHeight - minHeight + 1);
            case OLD -> maxHeight + 1 + rnd.nextInt(6);
        };
    }

    /** 冠幅：幼苗/幼树按比例缩小，老树稀疏（半径缩小但高度不降）。 */
    public double canopyFor(TreeStage stage, double baseRadius) {
        double scale = switch (stage) {
            case SAPLING -> 0.20;
            case YOUNG -> 0.42;
            case MATURE -> 1.0;
            case OLD -> 0.62;
        };
        return baseRadius * scale;
    }

    /** 干宽：只有成树/老树才用 2×2 宽干。 */
    public int widthFor(TreeStage stage) {
        return (stage == TreeStage.MATURE || stage == TreeStage.OLD) ? trunkWidth : 1;
    }

    /** 是否有板根：只有阔叶巨树（深色橡木/丛林）用 2×2 干 + 板根；云杉不板根。 */
    public boolean hasButtress() {
        return this == DARK_OAK || this == JUNGLE;
    }

    public int branchesFor(TreeStage stage) {
        return switch (stage) {
            case SAPLING -> 0;
            case YOUNG -> Math.min(2, branches);
            case MATURE -> branches;
            case OLD -> branches + 1;
        };
    }

    /** 冠层内部空隙阈值：老树更高、更稀疏。 */
    public double leafGapFor(TreeStage stage) {
        return switch (stage) {
            case SAPLING -> 0.0;
            case YOUNG -> 0.05;
            case MATURE -> 0.04;
            case OLD -> 0.30;
        };
    }

    /** 枯枝概率（只放原木、不挂叶）；只有老树有。 */
    public double deadBranchChance(TreeStage stage) {
        return stage == TreeStage.OLD ? 0.45 : 0.0;
    }
}
