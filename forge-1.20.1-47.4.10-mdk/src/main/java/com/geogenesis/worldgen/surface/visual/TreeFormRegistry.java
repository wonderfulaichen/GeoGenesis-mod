package com.geogenesis.worldgen.surface.visual;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内置树形态注册表（纯 Java）：形态与方块材料解耦。
 *
 * <p>8 个基础形态来自 {@link TreeForm#of(TreeSpecies)}；另外提供一批现实树形特化形态
 * （沼泽橡、柳、榕、柏、松、猴面包、棕榈）。形态只描述「怎么长」，实际原木/树叶方块
 * 由 {@link BiomeFormResolver} 按群系/气候选择的 palette 提供（{@link TreeForm#withPalette}）。</p>
 */
public final class TreeFormRegistry {

    private static final Map<String, TreeForm> BUILTINS = new LinkedHashMap<>();

    static {
        for (TreeSpecies sp : TreeSpecies.values()) {
            TreeForm f = TreeForm.of(sp);
            BUILTINS.put(f.id(), f);
        }
        // 沼泽橡：仍用橡树方块，形态低矮、平展宽冠、外缘垂叶。
        BUILTINS.put("swamp_oak", new TreeForm(
                "swamp_oak", TreeSpecies.OAK,
                8, 13, 6.6, 4, 1, TreeForm.CrownKind.BRANCH,
                0.95, 0.32, 1.18, 0.78, 1.18, 0.58, 5, 0.22, 0.30, 0.45));
        // 柳树：低分枝、枝条平展后大幅垂挂（垂叶 60%）。
        BUILTINS.put("willow", new TreeForm(
                "willow", TreeSpecies.OAK,
                12, 18, 4.8, 3, 1, TreeForm.CrownKind.BRANCH,
                0.62, 0.24, 0.82, 1.38, 0.82, 0.36, 0, 0.60, 0.30, 0.50));
        // 榕树：巨幅圆阔冠、多主枝、枝短而密、冠缘大量垂挂（气根/垂叶观感）。
        BUILTINS.put("banyan", new TreeForm(
                "banyan", TreeSpecies.JUNGLE,
                12, 19, 8.4, 7, 2, TreeForm.CrownKind.BRANCH,
                0.68, 0.50, 1.24, 0.98, 1.24, 0.62, 9, 0.30, 0.30, 0.44));
        // 柏树：极高窄柱形，连续密集柱冠（CrownKind.COLUMN），不是短枝+零散叶团。
        BUILTINS.put("cypress", new TreeForm(
                "cypress", TreeSpecies.SPRUCE,
                16, 26, 2.9, 0, 1, TreeForm.CrownKind.COLUMN,
                0.0, 0.0, 1.00, 1.00, 1.00, 0.0, 0, 0.0, 0.0, 0.0));
        // 松树：高干、仅上部起枝、枝层偏平（与云杉锥冠区分）。
        BUILTINS.put("pine", new TreeForm(
                "pine", TreeSpecies.SPRUCE,
                16, 26, 4.2, 4, 1, TreeForm.CrownKind.BRANCH,
                0.72, 0.30, 1.10, 0.75, 1.10, 0.45, 4, 0.0, 0.62, 0.30));
        // 猴面包：矮粗 2×2 干、宽冠、上部大枝。
        BUILTINS.put("baobab", new TreeForm(
                "baobab", TreeSpecies.ACACIA,
                9, 14, 7.2, 4, 2, TreeForm.CrownKind.BRANCH,
                0.85, 0.28, 1.15, 0.80, 1.15, 0.45, 3, 0.04, 0.52, 0.35));
        // 棕榈：单干、顶生放射下垂叶羽。
        BUILTINS.put("palm", new TreeForm(
                "palm", TreeSpecies.JUNGLE,
                10, 17, 4.8, 0, 1, TreeForm.CrownKind.PALM,
                0.0, 0.0, 1.00, 0.80, 1.00, 0.0, 0, 0.0, 0.0, 0.0));
    }

    private TreeFormRegistry() {
    }

    /** 按 id 查形态；未知返回 null。 */
    public static TreeForm byId(String id) {
        return id == null ? null : BUILTINS.get(id);
    }

    public static Map<String, TreeForm> all() {
        return Collections.unmodifiableMap(BUILTINS);
    }
}
