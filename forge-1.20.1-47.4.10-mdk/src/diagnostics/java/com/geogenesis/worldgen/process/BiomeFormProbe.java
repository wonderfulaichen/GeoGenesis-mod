package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.TreeSceneFactory;
import com.geogenesis.worldgen.surface.visual.BiomeFormResolver;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;
import com.geogenesis.worldgen.surface.visual.TreeForm;
import com.geogenesis.worldgen.surface.visual.TreeFormRegistry;
import com.geogenesis.worldgen.surface.visual.TreeGrammar;
import com.geogenesis.worldgen.surface.visual.TreeLayouts;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;

import java.util.Set;

/**
 * R007 §2.5 守门探针：群系/气候 → 树态 解析。
 *
 * <p>判据：精确群系覆盖（swamp → swamp_oak 等）、标签兜底（c:swamp）、
 * 未知群系回退气候、形态参数区分（swamp_oak 比普通橡树更矮更宽）、
 * 默认 8 形态齐全且可布局。任一 FAIL 以非零退出。</p>
 */
public final class BiomeFormProbe {

    private static int fails = 0;

    public static void main(String[] args) {
        SurfaceVisualInput g = TreeSceneFactory.syntheticGround();
        double tl = TreeSpecies.treeLineE(g);

        expectBiome("minecraft:swamp", "swamp_oak", g, tl);
        expectBiome("minecraft:mangrove_swamp", "mangrove", g, tl);
        expectBiome("minecraft:birch_forest", "birch", g, tl);
        expectBiome("minecraft:dark_forest", "dark_oak", g, tl);
        expectBiome("minecraft:jungle", "jungle", g, tl);
        expectBiome("minecraft:sparse_jungle", "banyan", g, tl);
        expectBiome("minecraft:cherry_grove", "cherry", g, tl);
        expectBiome("minecraft:taiga", "spruce", g, tl);
        expectBiome("minecraft:old_growth_pine_taiga", "pine", g, tl);
        expectBiome("minecraft:savanna", "acacia", g, tl);

        var tag = BiomeFormResolver.resolveDetailed("example:bayou", Set.of("c:swamp"), g, tl);
        check("swamp_oak".equals(tag.form().id()) && "tag:c:swamp".equals(tag.source()),
                "tag c:swamp -> " + tag.form().id() + " [" + tag.source() + "]");

        var climate = BiomeFormResolver.resolveDetailed("example:plains", Set.of(), g, tl);
        check(climate.source().startsWith("climate:"),
                "unknown biome fallback climate got " + climate.source());

        TreeForm swamp = TreeFormRegistry.byId("swamp_oak");
        TreeForm oak = TreeFormRegistry.byId("oak");
        check(swamp != null && swamp.palette() == TreeSpecies.OAK, "swamp_oak palette is OAK");
        check(swamp != null && oak != null
                        && swamp.minHeight() < oak.minHeight()
                        && swamp.canopyRadius() > oak.canopyRadius(),
                "swamp_oak must be lower and wider than oak");

        for (TreeSpecies sp : TreeSpecies.values()) {
            TreeForm f = TreeForm.of(sp);
            check(TreeFormRegistry.byId(f.id()) != null, "registry has default form " + f.id());
        }
        for (String id : new String[]{"willow", "banyan", "cypress", "pine", "baobab", "palm"}) {
            TreeForm f = TreeFormRegistry.byId(id);
            check(f != null, "registry has specialized form " + id);
            if (f == null) continue;
            TreePlacement t = TreeLayouts.defaultLayout().layout(g, f,
                    TreeGrammar.seed(0, 0, f.palette()), TreeStage.MATURE);
            check(t.blocks().size() > 0 && t.stats().logBlocks() > 0 && t.stats().leafBlocks() > 0,
                    id + " layout non-empty: " + t.stats());
        }

        // 方块与形态解耦：形态相同但可换 palette（群系材料）。
        TreeForm willow = TreeFormRegistry.byId("willow");
        if (willow != null) {
            TreeForm birchWillow = willow.withPalette(TreeSpecies.BIRCH);
            check(birchWillow.palette() == TreeSpecies.BIRCH
                            && birchWillow.id().equals(willow.id())
                            && birchWillow.canopyRadius() == willow.canopyRadius(),
                    "withPalette keeps shape and swaps material");
        }

        if (swamp != null) {
            TreePlacement t = TreeLayouts.defaultLayout().layout(g, swamp,
                    TreeGrammar.seed(0, 0, TreeSpecies.OAK), TreeStage.MATURE);
            check(t.blocks().size() > 0 && t.stats().leafBlocks() > 0,
                    "swamp_oak layout non-empty: " + t.stats());
        }

        System.out.println(fails == 0 ? "BIOME FORM PASS" : "BIOME FORM FAIL(" + fails + ")");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void expectBiome(String biome, String form, SurfaceVisualInput g, double tl) {
        var r = BiomeFormResolver.resolveDetailed(biome, null, g, tl);
        check(form.equals(r.form().id()) && ("biome:" + biome).equals(r.source()),
                biome + " -> " + r.form().id() + " [" + r.source() + "]");
    }

    private static void check(boolean ok, String msg) {
        System.out.println((ok ? "  OK   " : "  FAIL ") + msg);
        if (!ok) fails++;
    }

    private BiomeFormProbe() {
    }
}
