package com.geogenesis.worldgen.generator;

import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.structure.StructurePlacementRules;
import com.geogenesis.worldgen.structure.StructureSuitability;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.structures.ShipwreckStructure;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 结构放置门控（应用层适配器，R008）。
 *
 * <p>挂在 {@link GeoGenesisGenerator#createStructures}：从原版 {@link Structure} 自身读取
 * 放置元数据（{@code type} / {@code terrain_adaptation} / {@code step} / 沉船
 * {@code is_beached}），按核心 {@link StructureSuitability} 判定候选点。通过后仍调用原版
 * {@link Structure#generate} 生成建筑本体；地表自适应 jigsaw（如村庄）在坡地上通过原版
 * {@link JigsawStructure#CODEC} 得到更小 {@code size} 的临时副本，由原版 jigsaw 生成
 * <b>完整连通的小规模结构</b>，再把 pieces 挂回原注册结构（不裁剪、不破坏结构图）。</p>
 *
 * <p>候选点采样走 {@link GeoGenesisTerrain#sampleCellLight}（B 场，非阻塞、
 * 不触发侵蚀 tile），与群系分类同源；每个候选点 9 次轻量采样。</p>
 *
 * <p>总开关：配置页「结构放置」/ {@code GeoGenesisConfig.structurePlacementGateEnabled}；
 * A/B 仍可用 {@code -Dgeogenesis.structurePlacementGate=false} 强制关闭。</p>
 */
public final class StructurePlacementAdapter {

    /** A/B 硬开关：仅显式 false 时强制关闭；默认由配置页总开关决定。 */
    private static final boolean PROPERTY_DISABLED =
            "false".equals(System.getProperty("geogenesis.structurePlacementGate"));
    private static volatile boolean configuredEnabled = true;

    private StructurePlacementAdapter() {
    }

    /** 配置页「结构放置」总开关灌入。 */
    public static void configure(boolean enabled) {
        configuredEnabled = enabled;
    }

    public static boolean enabled() {
        return configuredEnabled && !PROPERTY_DISABLED;
    }

    /** 从原版 Structure 对象提取核心规则所需的放置元数据（不使用结构实例名）。 */
    public static StructurePlacementRules.Traits traitsOf(Structure structure) {
        if (structure == null) {
            return new StructurePlacementRules.Traits("", "", StructurePlacementRules.TerrainAdaptation.NONE, false);
        }
        ResourceLocation typeId = BuiltInRegistries.STRUCTURE_TYPE.getKey(structure.type());
        String type = typeId == null ? "" : typeId.toString();
        String step = structure.step().getSerializedName();
        StructurePlacementRules.TerrainAdaptation adaptation = switch (structure.terrainAdaptation()) {
            case NONE -> StructurePlacementRules.TerrainAdaptation.NONE;
            case BEARD_THIN -> StructurePlacementRules.TerrainAdaptation.BEARD_THIN;
            case BEARD_BOX -> StructurePlacementRules.TerrainAdaptation.BEARD_BOX;
            case BURY -> StructurePlacementRules.TerrainAdaptation.BURY;
        };
        boolean beached = structure instanceof ShipwreckStructure sw && sw.isBeached;
        return new StructurePlacementRules.Traits(type, step, adaptation, beached);
    }

    /** 候选点判定；采样异常时 fail-open（放行、不缩放），避免打断世界生成。 */
    public static StructureSuitability.Verdict evaluate(GeoGenesisTerrain terrain, Structure structure,
                                                         int blockX, int blockZ, int seaLevel) {
        if (!enabled() || terrain == null) return StructureSuitability.Verdict.allow();
        try {
            return StructureSuitability.evaluate(traitsOf(structure),
                    profileAt(terrain, blockX, blockZ, seaLevel));
        } catch (RuntimeException ignored) {
            return StructureSuitability.Verdict.allow();
        }
    }

    /** 采样候选点地形画像（供生成器与只读审计探针共用同一口径）。 */
    public static StructureSuitability.Profile profileAt(GeoGenesisTerrain terrain,
                                                          int blockX, int blockZ, int seaLevel) {
        Cell center = terrain.sampleCellLight(blockX, blockZ);
        if (center == null) {
            return new StructureSuitability.Profile(seaLevel, 0, 0, 0, false, false, 0);
        }
        double h = center.height;
        double hXm8 = heightAt(terrain, blockX - 8, blockZ, h);
        double hXp8 = heightAt(terrain, blockX + 8, blockZ, h);
        double hZm8 = heightAt(terrain, blockX, blockZ - 8, h);
        double hZp8 = heightAt(terrain, blockX, blockZ + 8, h);
        double hXm16 = heightAt(terrain, blockX - 16, blockZ, h);
        double hXp16 = heightAt(terrain, blockX + 16, blockZ, h);
        double hZm16 = heightAt(terrain, blockX, blockZ - 16, h);
        double hZp16 = heightAt(terrain, blockX, blockZ + 16, h);

        double local = Math.hypot((hXp8 - hXm8) / 16.0, (hZp8 - hZm8) / 16.0);
        double broad = Math.hypot((hXp16 - hXm16) / 32.0, (hZp16 - hZm16) / 32.0);
        double avgSlope = (local + broad) * 0.5;
        double maxSlope = Math.max(local, broad);
        boolean water = center.isWater();
        double waterDepth = water ? Math.max(0.0, seaLevel - h) : 0.0;
        return new StructureSuitability.Profile(h, avgSlope, maxSlope, waterDepth,
                water, center.isLake, center.riverNetDischarge);
    }

    private static double heightAt(GeoGenesisTerrain terrain, int bx, int bz, double fallback) {
        Cell c = terrain.sampleCellLight(bx, bz);
        return c == null ? fallback : c.height;
    }

    /**
     * 复刻原版 {@code ChunkGenerator.createStructures} 的候选循环，只在
     * {@link Structure#generate} 前插入核心判定、生成后按规模百分比裁剪外围 pieces；
     * 其余顺序/随机数消耗与原版一致。
     */
    public static void createStructures(ChunkGenerator generator, BiomeSource biomeSource,
                                        RegistryAccess registryAccess,
                                        ChunkGeneratorStructureState state,
                                        StructureManager manager, ChunkAccess chunk,
                                        StructureTemplateManager templateManager,
                                        GeoGenesisTerrain terrain, int seaLevel) {
        ChunkPos chunkPos = chunk.getPos();
        SectionPos sectionPos = SectionPos.bottomOf(chunk);
        RandomState randomState = state.randomState();

        for (Holder<StructureSet> holder : state.possibleStructureSets()) {
            StructureSet set = holder.value();
            StructurePlacement placement = set.placement();
            List<StructureSet.StructureSelectionEntry> entries = set.structures();

            boolean alreadyPresent = false;
            for (StructureSet.StructureSelectionEntry entry : entries) {
                StructureStart existing = manager.getStartForStructure(
                        sectionPos, entry.structure().value(), chunk);
                if (existing != null && existing.isValid()) {
                    alreadyPresent = true;
                    break;
                }
            }
            if (alreadyPresent) continue;
            if (!placement.isStructureChunk(state, chunkPos.x, chunkPos.z)) continue;

            if (entries.size() == 1) {
                tryGenerate(entries.get(0), generator, biomeSource, registryAccess, state,
                        randomState, manager, chunk, chunkPos, sectionPos, templateManager,
                        terrain, seaLevel);
            } else {
                List<StructureSet.StructureSelectionEntry> remaining = new ArrayList<>(entries);
                WorldgenRandom weighted = new WorldgenRandom(new LegacyRandomSource(0L));
                weighted.setLargeFeatureSeed(state.getLevelSeed(), chunkPos.x, chunkPos.z);
                int totalWeight = 0;
                for (StructureSet.StructureSelectionEntry entry : remaining) {
                    totalWeight += entry.weight();
                }
                while (!remaining.isEmpty()) {
                    int pick = weighted.nextInt(totalWeight);
                    int index = 0;
                    for (StructureSet.StructureSelectionEntry entry : remaining) {
                        pick -= entry.weight();
                        if (pick < 0) break;
                        index++;
                    }
                    StructureSet.StructureSelectionEntry chosen = remaining.get(index);
                    if (tryGenerate(chosen, generator, biomeSource, registryAccess, state,
                            randomState, manager, chunk, chunkPos, sectionPos, templateManager,
                            terrain, seaLevel)) {
                        return;
                    }
                    remaining.remove(index);
                    totalWeight -= chosen.weight();
                }
            }
        }
    }

    private static boolean tryGenerate(StructureSet.StructureSelectionEntry entry,
                                       ChunkGenerator generator, BiomeSource biomeSource,
                                       RegistryAccess registryAccess,
                                       ChunkGeneratorStructureState state, RandomState randomState,
                                       StructureManager manager, ChunkAccess chunk,
                                       ChunkPos chunkPos, SectionPos sectionPos,
                                       StructureTemplateManager templateManager,
                                       GeoGenesisTerrain terrain, int seaLevel) {
        Structure structure = entry.structure().value();
        int blockX = chunkPos.getMiddleBlockX();
        int blockZ = chunkPos.getMiddleBlockZ();
        StructureSuitability.Verdict verdict = evaluate(terrain, structure, blockX, blockZ, seaLevel);
        if (!verdict.allowed()) return false;

        StructureStart existing = manager.getStartForStructure(sectionPos, structure, chunk);
        int references = existing != null ? existing.getReferences() : 0;
        // 坡地 jigsaw：用原版 CODEC 构造 size 更小的临时副本，由原版 JigsawPlacement 生成
        // 结构完整的小规模版本；随后把 pieces 挂回原注册结构（保证存档/引用使用原结构实例）。
        Structure generatorStructure = (verdict.scalePercent() < 100)
                ? scaledJigsaw(structure, registryAccess, verdict.scalePercent())
                : structure;
        StructureStart generated = generatorStructure.generate(registryAccess, generator, biomeSource,
                randomState, templateManager, state.getLevelSeed(), chunkPos, references,
                chunk, structure.biomes()::contains);
        if (generated.isValid()) {
            // 只对地表可见结构做覆盖范围群系校验；地下/埋藏结构依赖 3D 洞穴群系
            // （如 deep_dark），不能被地表群系采样误拒。
            StructurePlacementRules.Domain domain =
                    StructurePlacementRules.forTraits(traitsOf(structure)).domain();
            if (domain != StructurePlacementRules.Domain.BURIED
                    && domain != StructurePlacementRules.Domain.UNMANAGED
                    && !footprintMatchesBiomes(generated, structure, biomeSource, randomState,
                            chunk.getMaxBuildHeight() - 1)) {
                return false;
            }
            StructureStart start = generated;
            if (generatorStructure != structure) {
                start = new StructureStart(structure, generated.getChunkPos(),
                        generated.getReferences(), new PiecesContainer(generated.getPieces()));
            }
            manager.setStartForStructure(sectionPos, structure, start, chunk);
            return true;
        }
        return false;
    }

    /**
     * 结构覆盖范围群系校验：原版只在起始点采样一次群系，村庄/大型结构会跨出
     * 允许群系斑块（本模组群系斑块尺度小于结构 footprint 时会很明显）。
     * 这里对每个 piece 的中心与四角取地表群系（采样 y 放在世界顶部，避开洞穴 3D 群系覆盖），
     * 任一点不属于 structure.biomes() 就不放置，避免结构跨到大片不匹配群系。
     */
    private static boolean footprintMatchesBiomes(StructureStart start, Structure structure,
                                                  BiomeSource biomeSource, RandomState randomState,
                                                  int sampleY) {
        HolderSet<Biome> allowed = structure.biomes();
        for (StructurePiece piece : start.getPieces()) {
            BoundingBox box = piece.getBoundingBox();
            if (box == null) continue;
            int cx = Math.floorDiv(box.minX() + box.maxX(), 2);
            int cz = Math.floorDiv(box.minZ() + box.maxZ(), 2);
            if (!biomeAllowed(biomeSource, randomState, allowed, cx, sampleY, cz)) return false;
            int[] xs = {box.minX(), box.maxX()};
            int[] zs = {box.minZ(), box.maxZ()};
            for (int x : xs) {
                for (int z : zs) {
                    if (!biomeAllowed(biomeSource, randomState, allowed, x, sampleY, z)) return false;
                }
            }
        }
        return true;
    }

    private static boolean biomeAllowed(BiomeSource biomeSource, RandomState randomState,
                                        HolderSet<Biome> allowed, int x, int y, int z) {
        Holder<Biome> biome = biomeSource.getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z),
                randomState.sampler());
        return allowed.contains(biome);
    }

    /**
     * 用原版 {@link JigsawStructure#CODEC} 复制并缩小 {@code size}（jigsaw 展开深度）。
     * 副本只用于本轮 generate；生成出的 pieces 是原版 jigsaw 完整连通的子规模版本，
     * 不裁剪、不留断头路。复制失败时退回原结构（宁可保持完整规模也不破坏结构）。
     */
    static Structure scaledJigsaw(Structure structure, RegistryAccess registryAccess, int scalePercent) {
        if (!(structure instanceof JigsawStructure js) || scalePercent >= 100) return structure;
        try {
            RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, registryAccess);
            JsonElement encoded = JigsawStructure.CODEC.encodeStart(ops, js)
                    .getOrThrow(false, msg -> { throw new IllegalStateException(msg); });
            if (!encoded.isJsonObject()) return structure;
            JsonObject obj = encoded.getAsJsonObject();
            int size = obj.has("size") ? obj.get("size").getAsInt() : 6;
            int scaled = Math.max(1, Math.min(size,
                    (int) Math.round(size * scalePercent / 100.0)));
            if (scaled >= size) return structure;
            obj.addProperty("size", scaled);
            JigsawStructure copy = JigsawStructure.CODEC.parse(ops, obj)
                    .getOrThrow(false, msg -> { throw new IllegalStateException(msg); });
            return copy;
        } catch (RuntimeException ignored) {
            return structure;
        }
    }
}
