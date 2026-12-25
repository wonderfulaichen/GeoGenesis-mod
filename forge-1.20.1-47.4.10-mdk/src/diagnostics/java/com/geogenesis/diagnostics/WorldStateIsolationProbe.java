package com.geogenesis.diagnostics;

import com.geogenesis.config.WorldStateSnapshot;
import com.geogenesis.worldgen.cave.CaveBiomeSelector;
import com.geogenesis.worldgen.cave.CaveConfig;
import com.geogenesis.worldgen.cave.CaveShape;
import com.geogenesis.worldgen.climate.WhittakerType;
import com.geogenesis.worldgen.structure.StructureGateTuning;
import com.geogenesis.worldgen.generator.VanillaDecorationFilter;
import com.geogenesis.worldgen.generator.WorldHeightSettings;
import com.geogenesis.worldgen.generator.WorldRuntimeParams;
import com.geogenesis.worldgen.hydrology.model.ContinuousRiverNetwork;
import com.geogenesis.worldgen.ore.OreVeins;
import com.geogenesis.worldgen.spawn.SpawnSelection;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

/**
 * 全局静态世界状态隔离回归（B-6）：验证 CaveShape/OreVeins/CaveBiomeSelector/
 * WorldHeightSettings/VanillaDecorationFilter/StructureGateTuning/ContinuousRiverNetwork/
 * WorldRuntimeParams/SpawnSelection 在经历「状态 A → 快照 → 状态 B → 恢复」后逐位还原。
 *
 * <p>无 MC 依赖（不加载 GeoGenesisGenerator），纯 Java 可独立运行。</p>
 */
public final class WorldStateIsolationProbe {

    private WorldStateIsolationProbe() { }

    public static void main(String[] args) {
        WorldStateSnapshot.Snapshot initial = WorldStateSnapshot.capture();
        try {
            // ---- 状态 A ----
            configureA();
            long caveA = caveFingerprint();
            long oreA = oreFingerprint();
            long biomeA = biomeFingerprint();
            WorldStateSnapshot.Snapshot snapA = WorldStateSnapshot.capture();
            HeightProfile profileA = WorldHeightSettings.current();
            CaveConfig cfgA = CaveShape.config();
            SpawnSelection.Pending spawnA = SpawnSelection.snapshot();

            // ---- 状态 B（种子/配置/开关/参数全变）----
            configureB();
            long caveB = caveFingerprint();
            long oreB = oreFingerprint();
            long biomeB = biomeFingerprint();
            check(caveA != caveB || oreA != oreB || biomeA != biomeB,
                    "state B must change at least one generated fingerprint (A="
                            + caveA + "/" + oreA + "/" + biomeA + " B="
                            + caveB + "/" + oreB + "/" + biomeB + ")");

            // ---- 恢复 A ----
            WorldStateSnapshot.restore(snapA);
            check(caveFingerprint() == caveA, "cave fingerprint restored bit-identical");
            check(oreFingerprint() == oreA, "ore fingerprint restored bit-identical");
            check(biomeFingerprint() == biomeA, "cave-biome fingerprint restored bit-identical");
            check(CaveShape.config() == cfgA, "CaveShape config restored");
            check(CaveShape.snapshot().equals(snapA.cave()), "CaveShape snapshot restored (incl. dbg multipliers)");
            check(OreVeins.isEnabled(), "OreVeins enabled flag restored");
            check(WorldHeightSettings.current().equals(profileA), "WorldHeightSettings profile restored");
            check(VanillaDecorationFilter.isCustomTreesEnabled(), "filter customTrees flag restored");
            check(!VanillaDecorationFilter.isOverrideVanillaOre(), "filter overrideOre flag restored");
            check(StructureGateTuning.slopeTolerance() == 1.0
                    && StructureGateTuning.oceanMinWaterDepth() == 1.5, "structure gate tuning restored");
            check(ContinuousRiverNetwork.visitCap == 8 && ContinuousRiverNetwork.relFloor == 0.5
                    && ContinuousRiverNetwork.momentumWeight == 0.6, "river knobs restored");
            check(WorldRuntimeParams.params() != null && WorldRuntimeParams.morphBase(),
                    "runtime world params restored");
            check(WorldRuntimeParams.heightProfile().equals(HeightProfile.legacy()), "runtime height profile restored");
            check(SpawnSelection.snapshot() != null && SpawnSelection.snapshot().equals(spawnA),
                    "spawn selection restored");

            // ---- try-with-resources 自动恢复 ----
            try (WorldStateSnapshot.Scope ignored = WorldStateSnapshot.isolate()) {
                CaveShape.setSeed(3333L);
                OreVeins.setEnabled(false);
                WorldRuntimeParams.reset();
                check(caveFingerprint() != caveA || oreFingerprint() != oreA,
                        "isolated scope can change global state");
            }
            check(caveFingerprint() == caveA, "scope close restores cave fingerprint");
            check(oreFingerprint() == oreA, "scope close restores ore fingerprint");
            check(WorldRuntimeParams.params() != null, "scope close restores runtime params");
            System.out.println("WORLD STATE ISOLATION PASS (cave=" + caveA + ", ore=" + oreA
                    + ", caveBiome=" + biomeA + ")");
        } catch (RuntimeException e) {
            System.out.println("WORLD STATE ISOLATION FAIL: " + e.getMessage());
            System.exit(1);
        } finally {
            WorldStateSnapshot.restore(initial);
        }
    }

    private static void configureA() {
        CaveShape.setSeed(1111L);
        CaveShape.setConfig(CaveConfig.fromPreset(CaveConfig.Preset.REALISTIC));
        CaveShape.dbgReset();
        OreVeins.setSeed(1111L);
        OreVeins.setEnabled(true);
        OreVeins.dbgReset();
        CaveBiomeSelector.setSeed(1111L);
        WorldHeightSettings.setConfigured(-64, 512, 63);
        VanillaDecorationFilter.setCustomTreesEnabled(true);
        VanillaDecorationFilter.setOverrideVanillaOre(false);
        StructureGateTuning.configure(1.0, 1.5);
        ContinuousRiverNetwork.relaxFloorGate = false;
        ContinuousRiverNetwork.floorMul = 0.5;
        ContinuousRiverNetwork.visitCap = 8;
        ContinuousRiverNetwork.deadOnGeoWet = true;
        ContinuousRiverNetwork.relFloor = 0.5;
        ContinuousRiverNetwork.absFloorMul = 0.002;
        ContinuousRiverNetwork.recoverNoInk = true;
        ContinuousRiverNetwork.channelUseRawFlux = false;
        ContinuousRiverNetwork.overflowParentFallback = true;
        ContinuousRiverNetwork.momentumWeight = 0.6;
        WorldRuntimeParams.setParams(TerrainParams.defaults());
        WorldRuntimeParams.setHeightProfile(HeightProfile.legacy());
        WorldRuntimeParams.setMorphBase(true);
        SpawnSelection.offer(12, 34, 1111L);
    }

    private static void configureB() {
        CaveShape.setSeed(2222L);
        CaveShape.setConfig(CaveConfig.fromPreset(CaveConfig.Preset.VANILLA_LIKE));
        CaveShape.dbgSet(1.7, 1.3);
        CaveShape.dbgSetChamber(1.4, 0.7);
        OreVeins.setSeed(2222L);
        OreVeins.setEnabled(false);
        OreVeins.dbgSetVein(1.9);
        OreVeins.dbgSetProspect(0.5);
        CaveBiomeSelector.setSeed(2222L);
        WorldHeightSettings.setConfigured(-128, 384, 70);
        VanillaDecorationFilter.setCustomTreesEnabled(false);
        VanillaDecorationFilter.setOverrideVanillaOre(true);
        StructureGateTuning.configure(1.8, 4.0);
        ContinuousRiverNetwork.relaxFloorGate = true;
        ContinuousRiverNetwork.floorMul = 0.9;
        ContinuousRiverNetwork.visitCap = 99;
        ContinuousRiverNetwork.deadOnGeoWet = false;
        ContinuousRiverNetwork.relFloor = 0.1;
        ContinuousRiverNetwork.absFloorMul = 0.05;
        ContinuousRiverNetwork.recoverNoInk = false;
        ContinuousRiverNetwork.channelUseRawFlux = true;
        ContinuousRiverNetwork.overflowParentFallback = false;
        ContinuousRiverNetwork.momentumWeight = 0.1;
        WorldRuntimeParams.reset();
        SpawnSelection.clear();
    }

    private static long caveFingerprint() {
        long h = 0xcbf29ce484222325L;
        for (int x = -40; x <= 40; x += 4) {
            for (int z = -40; z <= 40; z += 4) {
                for (int y = -48; y <= 52; y += 8) {
                    int c = CaveShape.components(x, y, z, 60, -64, 1.0);
                    h ^= c; h *= 0x100000001b3L;
                }
            }
        }
        return h;
    }

    private static long oreFingerprint() {
        long h = 0xcbf29ce484222325L;
        for (int x = -48; x <= 48; x += 12) {
            for (int z = -48; z <= 48; z += 12) {
                h ^= OreVeins.columnProspective(x, z) ? 1 : 2; h *= 0x100000001b3L;
                for (int y = -32; y <= 32; y += 16) {
                    h ^= OreVeins.veinAt(x, y, z, 60, y < 0 ? 2 : 0, -64) + 3; h *= 0x100000001b3L;
                }
            }
        }
        return h;
    }

    private static long biomeFingerprint() {
        long h = 0xcbf29ce484222325L;
        for (int x = -40; x <= 40; x += 8) {
            for (int z = -40; z <= 40; z += 8) {
                for (int y = -32; y <= 40; y += 8) {
                    h ^= CaveBiomeSelector.select(x, y, z, 60, -64, 1.0,
                            WhittakerType.TEMPERATE_FOREST).ordinal() + 1;
                    h *= 0x100000001b3L;
                }
            }
        }
        return h;
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new IllegalStateException(msg);
    }
}
