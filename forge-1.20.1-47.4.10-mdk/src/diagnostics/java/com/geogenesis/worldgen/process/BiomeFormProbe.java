package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.TreeSceneFactory;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.BiomeFormResolver;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualInput;
import com.geogenesis.worldgen.surface.visual.TreeBlock;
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

        // 棕榈只认真正的海岸带（nearSea）：内陆河/湖/沼泽水边不能落到 palm（2026-12-28 实机回归）。
        SurfaceVisualInput inlandWater = new SurfaceVisualInput(0, 0, 1.0, 0.10, 64.0, 0.0, 0.0, 0.0,
                1.0, 0.60, 0.30, 0.10, 0.0, 2, 0,
                0.70, 0.20, 0.80, 0.90, 0.0,
                SurfaceTile.WATER_NONE, false, false, false, true, false, 0.0, 0);
        var inland = BiomeFormResolver.resolveDetailed("example:inland_swamp", Set.of(), inlandWater, tl);
        check(!"palm".equals(inland.form().id()),
                "inland near-water does not resolve palm -> " + inland.form().id());
        var coast = BiomeFormResolver.resolveDetailed("example:beach", Set.of(),
                inlandWater.withNearSea(true), tl);
        // 树距/跨 chunk 一致性（2026-12-28）：整窗扫描锚点 == 拆成子窗口扫描并集，且最小中心距 >= 4 blocks。
        SurfaceVisualInput forestGround = new SurfaceVisualInput(0, 0, 2.0, 0.12, 70.0, 0.08, 0.0, 0.0,
                2.0, 0.2, 0.3, 0.4, 0.1, 2, 0,
                0.3, 0.65, 0.8, 0.9, 0.0,
                SurfaceTile.WATER_NONE, false, false, false, false, false, 0.0, 0);
        var layout = TreeLayouts.defaultLayout();
        var whole = layout instanceof com.geogenesis.worldgen.surface.visual.GrowthTreeLayout
                ? com.geogenesis.worldgen.surface.visual.TreePlacementScanner.scan(0, 0, 64, 64, 2.0, 0,
                        (wx, wz) -> new SurfaceVisualInput(wx, wz, 2.0, 0.12, 70.0, 0.08, 0.0, 0.0,
                                2.0, 0.2, 0.3, 0.4, 0.1, 2, 0, 0.3, 0.65, 0.8, 0.9, 0.0,
                                SurfaceTile.WATER_NONE, false, false, false, false, false, 0.0, 0),
                        (wx, wz) -> "minecraft:swamp", layout)
                : java.util.List.<com.geogenesis.worldgen.surface.visual.TreePlacement>of();
        java.util.Set<String> wholeKeys = new java.util.TreeSet<>();
        for (var t : whole) wholeKeys.add(t.anchorBlockX() + ":" + t.anchorBlockZ());
        java.util.Set<String> splitKeys = new java.util.TreeSet<>();
        for (int qz = 0; qz < 2; qz++) {
            for (int qx = 0; qx < 2; qx++) {
                var part = com.geogenesis.worldgen.surface.visual.TreePlacementScanner.scan(
                        qx * 32, qz * 32, 32, 32, 2.0, 0,
                        (wx, wz) -> new SurfaceVisualInput(wx, wz, 2.0, 0.12, 70.0, 0.08, 0.0, 0.0,
                                2.0, 0.2, 0.3, 0.4, 0.1, 2, 0, 0.3, 0.65, 0.8, 0.9, 0.0,
                                SurfaceTile.WATER_NONE, false, false, false, false, false, 0.0, 0),
                        (wx, wz) -> "minecraft:swamp", layout);
                for (var t : part) {
                    int bx = t.anchorBlockX(), bz = t.anchorBlockZ();
                    if (bx >= qx * 64 && bx < (qx + 1) * 64 && bz >= qz * 64 && bz < (qz + 1) * 64) {
                        if (!splitKeys.add(bx + ":" + bz)) fails++;
                    }
                }
            }
        }
        check(wholeKeys.equals(splitKeys) && wholeKeys.size() > 10,
                "tree scanner cross-chunk identical (whole=" + wholeKeys.size() + " split=" + splitKeys.size() + ")");
        double minPairDist = Double.MAX_VALUE;
        for (var a : whole) {
            for (var b : whole) {
                if (a == b) continue;
                double d = Math.hypot(a.anchorBlockX() - b.anchorBlockX(), a.anchorBlockZ() - b.anchorBlockZ());
                minPairDist = Math.min(minPairDist, d);
            }
        }
        check(minPairDist >= 4.4, "tree scanner min trunk spacing >= 4.4 blocks (actual " + minPairDist + ")");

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

        // 自研树水平伸展必须 ≤16 blocks（相对锚点）：MC FEATURES 只允许写当前 chunk ±1 邻 chunk，
        // 否则远 chunk setBlock 被拒绝（日志 Detected setBlock in a far chunk）导致树冠缺块；
        // 此约束在布局内部完成，不按 chunk 边界筛树，不会产生网格状无树带。
        int worstReach = 0;
        String worstLabel = "";
        for (TreeForm f : TreeFormRegistry.all().values()) {
            for (TreeStage st : TreeStage.values()) {
                for (long seed = 0; seed < 64; seed++) {
                    TreePlacement p = layout.layout(forestGround, f, seed * 0x9E3779B97F4A7C15L, st);
                    for (TreeBlock b : p.blocks()) {
                        int reach = Math.max(Math.abs(b.x() - p.anchorBlockX()),
                                Math.abs(b.z() - p.anchorBlockZ()));
                        if (reach > worstReach) {
                            worstReach = reach;
                            worstLabel = f.id() + "/" + st + "/seed=" + seed;
                        }
                    }
                }
            }
        }
        check(worstReach <= 16, "tree layout max horizontal reach <= 16 blocks (worst="
                + worstReach + " " + worstLabel + ")");

        // 允许浅水扎根的树种也不能种进河流水道（湖/沼泽/海岸可，河道不可）。
        SurfaceVisualInput riverWater = new SurfaceVisualInput(0, 0, 2.0, 0.10, 70.0, 0.0, 0.0, 0.0,
                2.0, 0.2, 0.3, 0.4, 0.1, 2, 0,
                0.3, 0.65, 0.8, 0.9, 1.0,
                SurfaceTile.WATER_RIVER, true, false, false, true, false, 0.0, 0);
        for (String id : new String[]{"swamp_oak", "mangrove", "willow"}) {
            TreeForm f = TreeFormRegistry.byId(id);
            double d = layout.density(riverWater, f);
            check(d == 0.0, id + " never grows in river channel (density=" + d + ")");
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
