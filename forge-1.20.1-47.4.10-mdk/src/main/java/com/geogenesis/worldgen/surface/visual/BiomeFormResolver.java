package com.geogenesis.worldgen.surface.visual;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 树态解析器（R007 §2.5，纯 Java）：按「群系身份 + 气候」选 {@link TreeForm}，
 * 不再按树方块类型决定形态（这样任何模组的树方块都能套用对应树态）。
 *
 * <p><b>职责拆分</b>：形态（怎么长）由本解析器按群系/气候选择；材料（原木/树叶方块）
 * 由群系映射或形态推荐 palette 提供（{@link TreeForm#withPalette}）。</p>
 *
 * <p><b>优先级</b>：精确群系覆盖 &gt; 群系标签 &gt; 气候规则兜底（含棕榈/柳/榕/柏/松/
 * 猴面包等特化形态）&gt; 默认橡树。群系 id/标签由应用层只读注入（核心不依赖 MC，H13）。</p>
 */
public final class BiomeFormResolver {

    /** 解析结果：形态 + 来源（biome / tag:xxx / climate:xxx），供探针与调试打印。 */
    public record Resolution(TreeForm form, String source) {
    }

    /** 精确群系 → 形态 id。 */
    private static final Map<String, String> BIOME_FORM = Map.ofEntries(
            Map.entry("minecraft:swamp", "swamp_oak"),
            Map.entry("minecraft:mangrove_swamp", "mangrove"),
            Map.entry("minecraft:birch_forest", "birch"),
            Map.entry("minecraft:old_growth_birch_forest", "birch"),
            Map.entry("minecraft:dark_forest", "dark_oak"),
            Map.entry("minecraft:jungle", "jungle"),
            Map.entry("minecraft:bamboo_jungle", "jungle"),
            Map.entry("minecraft:sparse_jungle", "banyan"),
            Map.entry("minecraft:cherry_grove", "cherry"),
            Map.entry("minecraft:taiga", "spruce"),
            Map.entry("minecraft:snowy_taiga", "spruce"),
            Map.entry("minecraft:old_growth_spruce_taiga", "spruce"),
            Map.entry("minecraft:old_growth_pine_taiga", "pine"),
            Map.entry("minecraft:grove", "spruce"),
            Map.entry("minecraft:snowy_plains", "spruce"),
            Map.entry("minecraft:ice_spikes", "spruce"),
            Map.entry("minecraft:savanna", "acacia"),
            Map.entry("minecraft:savanna_plateau", "acacia"),
            Map.entry("minecraft:windswept_savanna", "acacia"),
            Map.entry("minecraft:windswept_hills", "pine"),
            Map.entry("minecraft:windswept_forest", "pine"),
            Map.entry("minecraft:windswept_gravelly_hills", "pine"),
            Map.entry("minecraft:meadow", "pine")
    );

    /** 精确群系 → 方块材料 palette。 */
    private static final Map<String, TreeSpecies> BIOME_PALETTE = Map.ofEntries(
            Map.entry("minecraft:swamp", TreeSpecies.OAK),
            Map.entry("minecraft:mangrove_swamp", TreeSpecies.MANGROVE),
            Map.entry("minecraft:birch_forest", TreeSpecies.BIRCH),
            Map.entry("minecraft:old_growth_birch_forest", TreeSpecies.BIRCH),
            Map.entry("minecraft:dark_forest", TreeSpecies.DARK_OAK),
            Map.entry("minecraft:jungle", TreeSpecies.JUNGLE),
            Map.entry("minecraft:sparse_jungle", TreeSpecies.JUNGLE),
            Map.entry("minecraft:bamboo_jungle", TreeSpecies.JUNGLE),
            Map.entry("minecraft:cherry_grove", TreeSpecies.CHERRY),
            Map.entry("minecraft:taiga", TreeSpecies.SPRUCE),
            Map.entry("minecraft:snowy_taiga", TreeSpecies.SPRUCE),
            Map.entry("minecraft:old_growth_spruce_taiga", TreeSpecies.SPRUCE),
            Map.entry("minecraft:old_growth_pine_taiga", TreeSpecies.SPRUCE),
            Map.entry("minecraft:grove", TreeSpecies.SPRUCE),
            Map.entry("minecraft:snowy_plains", TreeSpecies.SPRUCE),
            Map.entry("minecraft:ice_spikes", TreeSpecies.SPRUCE),
            Map.entry("minecraft:savanna", TreeSpecies.ACACIA),
            Map.entry("minecraft:savanna_plateau", TreeSpecies.ACACIA),
            Map.entry("minecraft:windswept_savanna", TreeSpecies.ACACIA),
            Map.entry("minecraft:windswept_hills", TreeSpecies.OAK),
            Map.entry("minecraft:windswept_forest", TreeSpecies.OAK),
            Map.entry("minecraft:windswept_gravelly_hills", TreeSpecies.OAK),
            Map.entry("minecraft:meadow", TreeSpecies.OAK)
    );

    /** 群系标签 → 形态 id（模组群系打标准标签即可自动归位）。 */
    private static final Map<String, String> TAG_FORM = Map.ofEntries(
            Map.entry("c:swamp", "swamp_oak"),
            Map.entry("minecraft:is_swamp", "swamp_oak"),
            Map.entry("c:jungle", "jungle"),
            Map.entry("minecraft:is_jungle", "jungle"),
            Map.entry("c:taiga", "spruce"),
            Map.entry("minecraft:is_taiga", "spruce"),
            Map.entry("c:savanna", "acacia"),
            Map.entry("minecraft:is_savanna", "acacia")
    );

    /** 群系标签 → 方块材料 palette。 */
    private static final Map<String, TreeSpecies> TAG_PALETTE = Map.ofEntries(
            Map.entry("c:swamp", TreeSpecies.OAK),
            Map.entry("minecraft:is_swamp", TreeSpecies.OAK),
            Map.entry("c:jungle", TreeSpecies.JUNGLE),
            Map.entry("minecraft:is_jungle", TreeSpecies.JUNGLE),
            Map.entry("c:taiga", TreeSpecies.SPRUCE),
            Map.entry("minecraft:is_taiga", TreeSpecies.SPRUCE),
            Map.entry("c:savanna", TreeSpecies.ACACIA),
            Map.entry("minecraft:is_savanna", TreeSpecies.ACACIA)
    );

    private BiomeFormResolver() {
    }

    public static TreeForm resolve(String biomeId, Set<String> biomeTags,
                                   SurfaceVisualInput ground, double treeLineE) {
        return resolveDetailed(biomeId, biomeTags, ground, treeLineE).form();
    }

    public static Resolution resolveDetailed(String biomeId, Set<String> biomeTags,
                                             SurfaceVisualInput ground, double treeLineE) {
        String id = biomeId == null ? null : biomeId.trim().toLowerCase(Locale.ROOT);
        String formId = null;
        String source = null;

        if (id != null && !id.isBlank()) {
            String mapped = BIOME_FORM.get(id);
            if (mapped != null) {
                formId = mapped;
                source = "biome:" + id;
            }
        }
        if (formId == null && biomeTags != null) {
            for (String tag : biomeTags) {
                if (tag == null) continue;
                String mapped = TAG_FORM.get(tag.trim().toLowerCase(Locale.ROOT));
                if (mapped != null) {
                    formId = mapped;
                    source = "tag:" + tag;
                    break;
                }
            }
        }
        if (formId == null) {
            String climate = climateFormId(ground, treeLineE);
            formId = climate;
            source = "climate:" + climate;
        }

        TreeForm form = TreeFormRegistry.byId(formId);
        if (form == null) {
            form = TreeFormRegistry.byId(TreeSpecies.select(ground, treeLineE)
                    .name().toLowerCase(Locale.ROOT));
            source = "climate:" + form.id();
        }

        // 方块材料按群系给（精确映射 > 标签映射 > 形态推荐 palette）。
        TreeSpecies palette = null;
        if (id != null) palette = BIOME_PALETTE.get(id);
        if (palette == null && biomeTags != null) {
            for (String tag : biomeTags) {
                if (tag == null) continue;
                palette = TAG_PALETTE.get(tag.trim().toLowerCase(Locale.ROOT));
                if (palette != null) break;
            }
        }
        if (palette != null) form = form.withPalette(palette);
        return new Resolution(form, source);
    }

    /** 气候兜底：特化形态优先，其余按原气候树种形态。 */
    private static String climateFormId(SurfaceVisualInput ground, double treeLineE) {
        double t = ground.temperature();
        double h = ground.humidity();
        // 棕榈只长在真正的海岸带（邻海）：内陆河/湖/沼泽水边不触发（用户 2026-12-28 实机反馈）。
        if (ground.nearSea() && t > 0.50 && ground.sand() > 0.40) return "palm";
        if (t > 0.60 && h > 0.55) return "banyan";
        if (t > 0.45 && h < -0.05) return "baobab";
        if (ground.nearWater() && t > 0.05 && t < 0.45 && h > 0.45) return "willow";
        if (t < 0.10 && h > 0.30) return "cypress";
        return TreeSpecies.select(ground, treeLineE).name().toLowerCase(Locale.ROOT);
    }
}
