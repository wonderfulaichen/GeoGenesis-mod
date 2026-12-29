package com.geogenesis.worldgen.surface.visual;

import java.util.Random;

/**
 * 树形态数据（R007 §2.5 / R004 §3）：把「树长什么样」与「树是什么方块」解耦。
 *
 * <p><b>为什么要有它</b>：旧实现由 {@link TreeSpecies} 一个枚举同时决定方块材料、
 * 高度、冠幅、分枝与冠形分派（`switch(species)`）。这会导致：
 * ① 沼泽群系只能落成普通橡树，因为原版没有"沼泽"方块类型；
 * ② 其它模组的树方块无法套用我们的形态。
 * ⇒ 形态改由 {@code BiomeFormResolver} 按「群系身份 + 气候」解析，`palette` 只负责
 * 原木/树叶方块与预览配色（不新增方块）。</p>
 *
 * <p>纯 Java 数据；阶段缩放公式与旧 {@link TreeSpecies} 完全一致——默认形态
 * （{@link #of(TreeSpecies)}）保证现有树种行为不漂移。</p>
 */
public record TreeForm(
        String id,
        /** 方块材料/配色来源（原木、树叶、预览颜色）；不是形态决定因素。 */
        TreeSpecies palette,
        int minHeight,
        int maxHeight,
        double canopyRadius,
        int branches,
        int trunkWidth,
        CrownKind crown,
        /** 主枝长度系数（相对 canopyRadius）。 */
        double branchLen,
        /** 水平每走 1 格的平均抬升量（0.3=平展，0.6=上扬）。 */
        double rise,
        /** 枝端叶簇椭球比例（相对球半径）：扁宽/竖长由此区分。 */
        double leafRx,
        double leafRy,
        double leafRz,
        /** 顶冠半径系数（相对 canopyRadius）。 */
        double topSpread,
        /** >0 时在主干上部叠出 N 层中央冠（白桦竖长柱形、橡树圆冠）。 */
        int domeLayers,
        /** 枝冠外缘垂挂叶概率（0=不垂挂）。 */
        double drape,
        /** 第一根主枝的起始高度比例（相对树高）：松/棕榈偏高，柳/柏偏低。 */
        double branchStart,
        /** 主枝起枝高度跨度（相对树高）：最后一根比第一根高多少。 */
        double branchSpan) {

    /** 冠形生成器种类（数据驱动，不再 switch 树种）。 */
    public enum CrownKind {
        /** 阔叶：主枝 + 二叉分裂 + 叶簇 + 顶冠。 */
        BRANCH,
        /** 针叶：阶梯式层状锥冠（云杉）。 */
        CONE,
        /** 伞形：金合欢斜干顶部平展伞冠。 */
        UMBRELLA,
        /** 棕榈：单干顶部放射状下垂叶羽。 */
        PALM,
        /** 柱形：连续密集窄柱（柏树），不再是短枝+零散叶团。 */
        COLUMN
    }

    /** 换一套方块材料（形态不变）：树态由群系/气候解析，方块按群系材料给。 */
    public TreeForm withPalette(TreeSpecies newPalette) {
        if (newPalette == palette) return this;
        return new TreeForm(id, newPalette, minHeight, maxHeight, canopyRadius, branches,
                trunkWidth, crown, branchLen, rise, leafRx, leafRy, leafRz, topSpread,
                domeLayers, drape, branchStart, branchSpan);
    }

    public String log() {
        return palette.log;
    }

    public String leaves() {
        return palette.leaves;
    }

    /**
     * 可扎根的浅水深度上限（MC blocks，按原版 `surface_water_depth_filter` 量级）。
     *
     * <p>原版 `trees_swamp` 允许水深 ≤2、`trees_mangrove` 允许 ≤5；被接管后由本形态继承该生态能力。
     * 返回 0 表示只长干陆地（不泡水的树种）。</p>
     */
    public double maxShallowWaterDepth() {
        return switch (id) {
            case "swamp_oak" -> 1.6;
            case "mangrove" -> 4.0;
            case "willow" -> 1.2;
            default -> 0.0;
        };
    }

    public int logRgb() {
        return palette.logRgb;
    }

    public int leavesRgb() {
        return palette.leavesRgb;
    }

    /** 该阶段的高度（block）；OLD 比成树更高。 */
    public int heightFor(TreeStage stage, Random rnd) {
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

    /** 是否有板根：只有阔叶巨树（深色橡木/丛林）用 2×2 干 + 板根。 */
    public boolean hasButtress() {
        return palette.hasButtress();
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

    /** 默认形态：保证旧树种参数（2026-12-21 验收版）逐项不变。 */
    public static TreeForm of(TreeSpecies sp) {
        return switch (sp) {
            case OAK -> new TreeForm("oak", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.BRANCH,
                    0.62, 0.58, 1.00, 0.95, 1.00, 0.58, 7, 0.0, 0.38, 0.42);
            case BIRCH -> new TreeForm("birch", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.BRANCH,
                    0.46, 0.66, 0.72, 1.22, 0.72, 0.50, 5, 0.0, 0.38, 0.42);
            case SPRUCE -> new TreeForm("spruce", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.CONE,
                    0.60, 0.50, 0.90, 1.00, 0.90, 0.38, 0, 0.0, 0.38, 0.42);
            case JUNGLE -> new TreeForm("jungle", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.BRANCH,
                    0.84, 0.52, 1.18, 0.82, 1.18, 0.52, 7, 0.18, 0.38, 0.42);
            case ACACIA -> new TreeForm("acacia", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.UMBRELLA,
                    0.80, 0.40, 1.10, 0.75, 1.10, 0.55, 0, 0.0, 0.38, 0.42);
            case DARK_OAK -> new TreeForm("dark_oak", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.BRANCH,
                    0.72, 0.40, 1.22, 0.78, 1.22, 0.46, 0, 0.0, 0.38, 0.42);
            case MANGROVE -> new TreeForm("mangrove", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.BRANCH,
                    0.55, 0.52, 0.95, 0.95, 0.95, 0.50, 5, 0.0, 0.38, 0.42);
            case CHERRY -> new TreeForm("cherry", sp, sp.minHeight, sp.maxHeight, sp.canopyRadius,
                    sp.branches, sp.trunkWidth, CrownKind.BRANCH,
                    0.75, 0.36, 1.16, 0.70, 1.16, 0.55, 3, 0.14, 0.38, 0.42);
        };
    }
}
