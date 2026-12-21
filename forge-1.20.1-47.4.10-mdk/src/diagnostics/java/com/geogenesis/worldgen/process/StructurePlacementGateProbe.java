package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.structure.StructurePlacementRules;
import com.geogenesis.worldgen.structure.StructurePlacementRules.Domain;
import com.geogenesis.worldgen.structure.StructureGateTuning;
import com.geogenesis.worldgen.structure.StructurePlacementRules.TerrainAdaptation;
import com.geogenesis.worldgen.structure.StructurePlacementRules.Traits;
import com.geogenesis.worldgen.structure.StructureSuitability;
import com.geogenesis.worldgen.structure.StructureSuitability.Profile;
import com.geogenesis.worldgen.structure.StructureSuitability.Verdict;

/**
 * R008 结构放置门控守门探针（纯 Java，不依赖 MC）。
 *
 * <p>验证：规则完全由原版元数据（type / step / terrain_adaptation / beached）推导，
 * 不看地形类型名；村庄按坡度分档（100/75/55）且太陡拒绝；海洋结构只要求水下 + 海底坡度
 * （不设水深上限、不禁地形名）；非 jigsaw 地表单件结构按更保守坡度放行；bury/underground
 * 结构（含 step=surface 的 stronghold）不被地表坡度拒绝。</p>
 */
public final class StructurePlacementGateProbe {

    private static final Traits VILLAGE = new Traits("minecraft:jigsaw", "surface_structures",
            TerrainAdaptation.BEARD_THIN, false);
    private static final Traits TRAIL_RUINS = new Traits("minecraft:jigsaw", "underground_structures",
            TerrainAdaptation.BURY, false);
    private static final Traits ANCIENT_CITY = new Traits("minecraft:jigsaw", "underground_decoration",
            TerrainAdaptation.BEARD_BOX, false);
    private static final Traits OCEAN_RUIN = new Traits("minecraft:ocean_ruin", "surface_structures",
            TerrainAdaptation.NONE, false);
    private static final Traits SHIPWRECK = new Traits("minecraft:shipwreck", "surface_structures",
            TerrainAdaptation.NONE, false);
    private static final Traits SHIPWRECK_BEACHED = new Traits("minecraft:shipwreck", "surface_structures",
            TerrainAdaptation.NONE, true);
    private static final Traits DESERT_PYRAMID = new Traits("minecraft:desert_pyramid",
            "surface_structures", TerrainAdaptation.NONE, false);
    private static final Traits JUNGLE_TEMPLE = new Traits("minecraft:jungle_temple",
            "surface_structures", TerrainAdaptation.NONE, false);
    private static final Traits IGLOO = new Traits("minecraft:igloo",
            "surface_structures", TerrainAdaptation.NONE, false);
    private static final Traits SWAMP_HUT = new Traits("minecraft:swamp_hut",
            "surface_structures", TerrainAdaptation.NONE, false);
    private static final Traits MANSION = new Traits("minecraft:woodland_mansion",
            "surface_structures", TerrainAdaptation.NONE, false);
    private static final Traits RUINED_PORTAL = new Traits("minecraft:ruined_portal",
            "surface_structures", TerrainAdaptation.NONE, false);
    private static final Traits STRONGHOLD_SURFACE = new Traits("minecraft:stronghold",
            "surface_structures", TerrainAdaptation.BURY, false);

    private static int fails = 0;

    public static void main(String[] args) {
        // 村庄：平地完整 → 缓坡 75% → 30° 仍可生成（75%）→ 再陡 55% → 太陡拒绝。
        expectScale(VILLAGE, land(80, 0.03, 0.06), 100, "flat village full scale");
        expectScale(VILLAGE, land(80, 0.30, 0.50), 100, "19deg slope full village");
        expectScale(VILLAGE, land(80, 0.577, 0.70), 100, "30deg slope still full (MC foundation)");
        expectScale(VILLAGE, land(80, 0.70, 0.90), 75, "35deg slope village 75%");
        expectScale(VILLAGE, land(80, 0.90, 1.10), 55, "42deg slope village 55%");
        expectReject(VILLAGE, land(80, 1.10, 1.30), "too steep village rejected");
        expectReject(VILLAGE, new Profile(80, 0.03, 0.06, 0, true, false, 0),
                "water village rejected");

        // 地下/埋藏：地表坡度不再参与（trail_ruins bury；ancient_city underground step）。
        expectScale(TRAIL_RUINS, land(80, 0.85, 1.20), 100, "steep buried trail ruins allowed");
        expectScale(ANCIENT_CITY, land(80, 1.50, 2.00), 100, "steep underground ancient city allowed");

        // 海洋结构：只要求水下 + 海底坡度；深水/洋中脊名字不再被拒绝。
        expectScale(OCEAN_RUIN, ocean(18, 0.05, 0.08), 100, "shallow ocean ruin allowed");
        expectScale(OCEAN_RUIN, ocean(80, 0.05, 0.08), 100, "deep ocean ruin allowed (no depth cap)");
        expectReject(OCEAN_RUIN, land(50, 0.05, 0.08), "dry ocean ruin rejected");
        expectReject(OCEAN_RUIN, ocean(18, 0.45, 0.75), "too steep seafloor ocean ruin rejected");
        expectReject(OCEAN_RUIN, ocean(0.5, 0.02, 0.04), "too shallow ocean ruin rejected");

        // 沉船：非搁浅=海洋域；beached 元数据=true=海滩域。
        expectScale(SHIPWRECK, ocean(15, 0.10, 0.22), 100, "shipwreck shallow allowed");
        expectReject(SHIPWRECK, ocean(15, 0.45, 0.75), "shipwreck too steep seafloor rejected");
        expectScale(SHIPWRECK_BEACHED, land(64, 0.03, 0.06), 100, "beached shipwreck on land allowed");
        expectReject(SHIPWRECK_BEACHED, ocean(1.0, 0.02, 0.04), "beached shipwreck in water rejected");

        // 非 jigsaw 地表单件结构（无 beard）：陆上缓坡放行、陡坡/水域拒绝，不做规模缩放。
        for (Traits t : new Traits[]{DESERT_PYRAMID, JUNGLE_TEMPLE, IGLOO, SWAMP_HUT, MANSION}) {
            expectScale(t, land(80, 0.20, 0.35), 100, t.structureType() + " gentle land allowed");
            expectReject(t, land(80, 0.45, 0.70), t.structureType() + " steep land rejected");
            expectReject(t, new Profile(80, 0.05, 0.10, 0, true, false, 0),
                    t.structureType() + " water rejected");
        }

        // 要塞：JSON step=surface_structures 但 terrain_adaptation=bury，必须归 BURIED 而非地表坡度门控。
        expectScale(STRONGHOLD_SURFACE, land(80, 5.0, 9.0), 100, "stronghold surface+bury underground allowed");
        expectScale(new Traits("minecraft:stronghold", "strongholds", TerrainAdaptation.BURY, false),
                land(80, 5.0, 9.0), 100, "unmanaged stronghold pass-through");
        // 废弃传送门多 setup（地下/山体/海底/地表）无法由单组 traits 判定，保持放行。
        expectScale(RUINED_PORTAL, new Profile(80, 5.0, 9.0, 0, true, false, 0), 100,
                "ruined portal multi-setup pass-through");
        expectScale(new Traits("minecraft:jigsaw", "surface_structures", TerrainAdaptation.NONE, false),
                land(80, 5.0, 9.0), 100, "jigsaw without adaptation pass-through");

        // 元数据 → 域推导。
        check(StructurePlacementRules.forTraits(VILLAGE).domain() == Domain.LAND_ADAPTIVE,
                "jigsaw beard_thin -> LAND_ADAPTIVE");
        check(StructurePlacementRules.forTraits(TRAIL_RUINS).domain() == Domain.BURIED,
                "jigsaw underground/bury -> BURIED");
        check(StructurePlacementRules.forTraits(ANCIENT_CITY).domain() == Domain.BURIED,
                "underground step wins over beard_box -> BURIED");
        check(StructurePlacementRules.forTraits(OCEAN_RUIN).domain() == Domain.OCEAN_FLOOR,
                "ocean_ruin type -> OCEAN_FLOOR");
        check(StructurePlacementRules.forTraits(SHIPWRECK).domain() == Domain.OCEAN_FLOOR,
                "shipwreck -> OCEAN_FLOOR");
        check(StructurePlacementRules.forTraits(SHIPWRECK_BEACHED).domain() == Domain.BEACH,
                "shipwreck beached=true -> BEACH");
        check(StructurePlacementRules.forTraits(DESERT_PYRAMID).domain() == Domain.LAND_SURFACE,
                "desert_pyramid surface -> LAND_SURFACE");
        check(StructurePlacementRules.forTraits(MANSION).domain() == Domain.LAND_SURFACE,
                "woodland_mansion surface -> LAND_SURFACE");
        check(StructurePlacementRules.forTraits(STRONGHOLD_SURFACE).domain() == Domain.BURIED,
                "stronghold surface+terrain_adaptation=bury -> BURIED");
        check(StructurePlacementRules.forTraits(RUINED_PORTAL).domain() == Domain.UNMANAGED,
                "ruined_portal multi-setup -> UNMANAGED");

        // 调参层：坡度倍率 / 海洋最小水深确实进入判定（默认值恢复后行为不变）。
        StructureGateTuning.configure(0.5, 4.0);
        expectScale(VILLAGE, land(80, 0.30, 0.50), 75, "slope tolerance 0.5 downgrades 0.30 slope to 75%");
        expectReject(OCEAN_RUIN, ocean(3.0, 0.05, 0.08), "min depth 4 rejects 3-block ocean");
        expectScale(OCEAN_RUIN, ocean(4.0, 0.05, 0.08), 100, "min depth 4 allows 4-block ocean");
        StructureGateTuning.reset();
        expectScale(VILLAGE, land(80, 0.30, 0.50), 100, "reset restores default village gate");

        System.out.println(fails == 0 ? "STRUCTURE GATE PASS" : "STRUCTURE GATE FAIL(" + fails + ")");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void expectScale(Traits traits, Profile profile, int expectedScale, String msg) {
        Verdict v = StructureSuitability.evaluate(traits, profile);
        check(v.allowed() && v.scalePercent() == expectedScale,
                msg + " -> " + (v.allowed() ? "ALLOW(" + v.scalePercent() + "%)"
                        : "REJECT(" + v.reason() + ")"));
    }

    private static void expectReject(Traits traits, Profile profile, String msg) {
        Verdict v = StructureSuitability.evaluate(traits, profile);
        check(!v.allowed(), msg + " -> " + (v.allowed() ? "ALLOW(" + v.scalePercent() + "%)"
                : "REJECT(" + v.reason() + ")"));
    }

    private static Profile land(double h, double avgSlope, double maxSlope) {
        return new Profile(h, avgSlope, maxSlope, 0, false, false, 0);
    }

    private static Profile ocean(double depth, double avgSlope, double maxSlope) {
        return new Profile(63 - depth, avgSlope, maxSlope, depth, true, false, 0);
    }

    private static void check(boolean ok, String msg) {
        System.out.println((ok ? "  OK   " : "  FAIL ") + msg);
        if (!ok) fails++;
    }

    private StructurePlacementGateProbe() {
    }
}
