package com.geogenesis.acceptance;

import com.geogenesis.GeoGenesisMod;
import com.geogenesis.worldgen.generator.GeoGenesisGenerator;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.mojang.datafixers.util.Pair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 结构实机方块检查（隔离验收支线，不打包进生产 jar）。
 *
 * <p>开关：{@code -Dgeogenesis.structureInspect=true}（可选 {@code .seed} / {@code .radius}）。
 * 自动新建世界 → 用原版 {@code findNearestMapStructure} 找 P3 地表结构 → 把结构包围盒
 * 内的 chunk 强制 FULL → 读取真实方块与地形 Cell，统计：</p>
 * <ul>
 *   <li>结构脚下是否有空气间隙（悬空）；</li>
 *   <li>地形高差与结构基底的相对关系；</li>
 *   <li>结构包围盒内树叶/原木数量（树木穿插）。</li>
 * </ul>
 *
 * <p>报告写到工作目录的 {@code structure-inspect-report.txt}，完成后自动退出。</p>
 */
@Mod.EventBusSubscriber(modid = GeoGenesisMod.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class StructureBlockAcceptance {

    private static final Logger LOG = LogManager.getLogger("geogenesis-structure-inspect");
    private static final boolean ENABLED = Boolean.getBoolean("geogenesis.structureInspect");
    private static final long SEED = Long.getLong("geogenesis.structureInspect.seed", 2L);
    private static final int SEARCH_RADIUS =
            Integer.getInteger("geogenesis.structureInspect.radius", 12);
    private static final int ORIGIN_X =
            Integer.getInteger("geogenesis.structureInspect.originX", 0);
    private static final int ORIGIN_Z =
            Integer.getInteger("geogenesis.structureInspect.originZ", 0);
    private static final int AREA_RADIUS =
            Integer.getInteger("geogenesis.structureInspect.areaRadius", 24);
    private static final String WORLD_ID = System.getProperty("geogenesis.structureInspect.world");
    private static final String TARGETS_PROP =
            System.getProperty("geogenesis.structureInspect.targets");
    private static final long TIMEOUT_MS =
            Long.getLong("geogenesis.structureInspect.timeoutMs", 900_000L);
    private static final ResourceKey<WorldPreset> PRESET =
            ResourceKey.create(Registries.WORLD_PRESET, new ResourceLocation("geogenesis", "geogenesis"));
    private static final List<String> TARGET_IDS = List.of(
            "desert_pyramid", "jungle_pyramid", "igloo", "swamp_hut", "mansion");

    private enum ClientPhase { WAIT_TITLE, CREATING, RUNNING }
    private enum ServerPhase { SEARCH, LOAD, INSPECT, DONE }

    private static ClientPhase clientPhase = ClientPhase.WAIT_TITLE;
    private static ServerPhase serverPhase = ServerPhase.SEARCH;
    private static long startedAt;
    private static boolean shutdownStarted;
    private static String levelId = "unknown";
    private static MinecraftServer server;
    private static GeoGenesisGenerator generator;
    private static GeoGenesisTerrain terrain;

    private static final List<ResourceLocation> targetIds = new ArrayList<>();
    private static final List<Found> found = new ArrayList<>();
    private static final List<String> missing = new ArrayList<>();
    private static int searchIndex;
    private static final ArrayDeque<ChunkPos> loadQueue = new ArrayDeque<>();
    private static final Set<Long> queuedChunks = new HashSet<>();
    private static int chunksLoaded;
    private static int chunksFailed;
    private static final List<String> report = new ArrayList<>();


    private record Found(ResourceLocation id, Structure structure, ChunkPos startChunk,
                         BlockPos locatePos) {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || clientPhase == ClientPhase.RUNNING
                || shutdownStarted) return;
        Minecraft mc = Minecraft.getInstance();
        if (startedAt == 0L) startedAt = System.currentTimeMillis();
        if (System.currentTimeMillis() - startedAt > TIMEOUT_MS) {
            abort(2, "client timeout in " + clientPhase);
            return;
        }
        if (mc.getOverlay() != null || mc.level != null || mc.getSingleplayerServer() != null) return;
        if (clientPhase == ClientPhase.WAIT_TITLE) {
            clientPhase = ClientPhase.CREATING;
            try {
                WorldOpenFlows flows = mc.createWorldOpenFlows();
                if (WORLD_ID != null && !WORLD_ID.isBlank()) {
                    levelId = WORLD_ID.trim();
                    LOG.info("[inspect] loading existing world id={}", levelId);
                    // 自制预设世界带实验性设置；公开 loadLevel 会停在确认屏，直接调 Forge 的
                    // 5 参重载并传 confirmExperimentalWarning=true。
                    var m = WorldOpenFlows.class.getDeclaredMethod("doLoadLevel",
                            net.minecraft.client.gui.screens.Screen.class, String.class,
                            boolean.class, boolean.class, boolean.class);
                    m.setAccessible(true);
                    m.invoke(flows, mc.screen, levelId, false, true, true);
                } else {
                    levelId = "geogenesis-structure-inspect-" + System.currentTimeMillis();
                    LOG.info("[inspect] creating world id={} seed={}", levelId, SEED);
                    flows.createFreshLevel(levelId, levelSettings(levelId),
                            new WorldOptions(SEED, true, false), StructureBlockAcceptance::dimensions);
                }
            } catch (Throwable t) {
                LOG.error("[inspect] world open failed", t);
                abort(2, "world open failed: " + t);
            }
        }
    }

    private static LevelSettings levelSettings(String id) {
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        return new LevelSettings(id, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                rules, WorldDataConfiguration.DEFAULT);
    }

    private static WorldDimensions dimensions(RegistryAccess access) {
        return access.registryOrThrow(Registries.WORLD_PRESET)
                .getHolderOrThrow(PRESET).value().createWorldDimensions();
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (!ENABLED) return;
        server = event.getServer();
        ServerLevel level = server.overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof GeoGenesisGenerator gen)) {
            abort(2, "overworld is not GeoGenesisGenerator");
            return;
        }
        generator = gen;
        try {
            Field f = GeoGenesisGenerator.class.getDeclaredField("terrain");
            f.setAccessible(true);
            terrain = (GeoGenesisTerrain) f.get(generator);
        } catch (ReflectiveOperationException e) {
            LOG.error("[inspect] terrain reflection failed", e);
        }
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        List<String> ids = TARGET_IDS;
        if (TARGETS_PROP != null && !TARGETS_PROP.isBlank()) {
            ids = new ArrayList<>();
            for (String raw : TARGETS_PROP.split(",")) {
                if (!raw.isBlank()) ids.add(raw.trim());
            }
        }
        for (String id : ids) {
            targetIds.add(new ResourceLocation("minecraft", id));
        }
        report.add("# geogenesis structure block inspection");
        report.add("seed=" + SEED + " id=" + levelId + " radius=" + SEARCH_RADIUS);
        report.add("generator=" + generator.getClass().getName());
        report.add("note: gapColumns = columns whose first solid block above terrain is >1 away;"
                + " hollow rooms/roofs also count, use terrainTop relief + samples to judge grounding.");
        serverPhase = ServerPhase.SEARCH;
        LOG.info("[inspect] server started seed={} targets={}", SEED, targetIds);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || server == null) return;
        if (System.currentTimeMillis() - startedAt > TIMEOUT_MS) {
            abort(2, "server timeout in " + serverPhase);
            return;
        }
        switch (serverPhase) {
            case SEARCH -> stepSearch();
            case LOAD -> stepLoad();
            case INSPECT -> {
                try {
                    inspectAll();
                    finish(0);
                } catch (Throwable t) {
                    LOG.error("[inspect] inspect failed", t);
                    abort(2, "inspect failed: " + t);
                }
            }
            case DONE -> { }
        }
    }

    private static void stepSearch() {
        if (searchIndex >= targetIds.size()) {
            report.add("");
            for (String s : missing) report.add(s);
            if (found.isEmpty()) {
                abort(2, "no target structure found within radius " + SEARCH_RADIUS);
                return;
            }
            buildLoadQueue();
            serverPhase = ServerPhase.LOAD;
            LOG.info("[inspect] search done found={} missing={} chunksToLoad={}",
                    found.size(), missing.size(), loadQueue.size());
            return;
        }
        ResourceLocation id = targetIds.get(searchIndex++);
        ServerLevel level = server.overworld();
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        ResourceKey<Structure> key = ResourceKey.create(Registries.STRUCTURE, id);
        Optional<Holder.Reference<Structure>> holderOpt = registry.getHolder(key);
        if (holderOpt.isEmpty()) {
            missing.add("[missing] " + id + " (not registered)");
            return;
        }
        try {
            Pair<BlockPos, Holder<Structure>> pair = generator.findNearestMapStructure(
                    level, HolderSet.direct(holderOpt.get()), new BlockPos(ORIGIN_X, 64, ORIGIN_Z),
                    SEARCH_RADIUS, false);
            if (pair == null) {
                missing.add("[missing] " + id + " within radius " + SEARCH_RADIUS);
                LOG.info("[inspect] {} not found", id);
                return;
            }
            BlockPos pos = pair.getFirst();
            ChunkPos cp = new ChunkPos(pos);
            found.add(new Found(id, holderOpt.get().value(), cp, pos));
            LOG.info("[inspect] found {} locate=({},{}) chunk=({},{})",
                    id, pos.getX(), pos.getZ(), cp.x, cp.z);
        } catch (Throwable t) {
            LOG.error("[inspect] search failed for {}", id, t);
            missing.add("[error] " + id + " search failed: " + t);
        }
    }

    private static void buildLoadQueue() {
        ServerLevel level = server.overworld();
        for (Found f : found) {
            try {
                ChunkAccess sc = level.getChunkSource().getChunk(
                        f.startChunk().x, f.startChunk().z, ChunkStatus.STRUCTURE_STARTS, true);
                StructureStart start = sc.getStartForStructure(f.structure());
                if (start == null || !start.isValid()) {
                    report.add("[invalid-start] " + f.id() + " chunk(" + f.startChunk().x
                            + "," + f.startChunk().z + ")");
                    continue;
                }
                BoundingBox box = start.getBoundingBox();
                int minCx = Math.floorDiv(box.minX(), 16);
                int maxCx = Math.floorDiv(box.maxX(), 16);
                int minCz = Math.floorDiv(box.minZ(), 16);
                int maxCz = Math.floorDiv(box.maxZ(), 16);
                for (int cz = minCz; cz <= maxCz; cz++) {
                    for (int cx = minCx; cx <= maxCx; cx++) {
                        ChunkPos cp = new ChunkPos(cx, cz);
                        if (queuedChunks.add(cp.toLong())) loadQueue.add(cp);
                    }
                }
            } catch (Throwable t) {
                LOG.error("[inspect] start read failed for {}", f.id(), t);
                report.add("[error] " + f.id() + " start read failed: " + t);
            }
        }
    }

    private static void stepLoad() {
        if (loadQueue.isEmpty()) {
            serverPhase = ServerPhase.INSPECT;
            LOG.info("[inspect] chunks loaded ok={} failed={}", chunksLoaded, chunksFailed);
            return;
        }
        ChunkPos cp = loadQueue.poll();
        ServerLevel level = server.overworld();
        try {
            level.setChunkForced(cp.x, cp.z, true);
            level.getChunkSource().getChunk(cp.x, cp.z, ChunkStatus.FULL, true);
            LevelChunk lc = level.getChunkSource().getChunkNow(cp.x, cp.z);
            if (lc == null) {
                chunksFailed++;
                LOG.warn("[inspect] chunk ({},{}) not FULL", cp.x, cp.z);
            } else {
                chunksLoaded++;
            }
        } catch (Throwable t) {
            chunksFailed++;
            LOG.error("[inspect] chunk ({},{}) load threw", cp.x, cp.z, t);
        }
    }

    private static void inspectAll() {
        if (terrain == null) {
            try {
                Field f = GeoGenesisGenerator.class.getDeclaredField("terrain");
                f.setAccessible(true);
                terrain = (GeoGenesisTerrain) f.get(generator);
            } catch (ReflectiveOperationException ignored) { }
        }
        ServerLevel level = server.overworld();
        for (Found f : found) {
            try {
                inspectOne(level, f);
            } catch (Throwable t) {
                LOG.error("[inspect] failed {}", f.id(), t);
                report.add("[error] " + f.id() + ": " + t);
            }
        }
        report.add("");
        report.add("chunksLoaded=" + chunksLoaded + " chunksFailed=" + chunksFailed);
    }

    private static void inspectOne(ServerLevel level, Found f) {
        LevelChunk startChunk = level.getChunkSource().getChunkNow(f.startChunk().x, f.startChunk().z);
        if (startChunk == null) {
            report.add("[missing-chunk] " + f.id() + " start chunk not loaded");
            return;
        }
        StructureStart start = startChunk.getStartForStructure(f.structure());
        if (start == null || !start.isValid()) {
            report.add("[invalid-start] " + f.id());
            return;
        }
        List<StructurePiece> pieces = start.getPieces();
        BoundingBox union = start.getBoundingBox();
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (StructurePiece p : pieces) {
            BoundingBox b = p.getBoundingBox();
            minY = Math.min(minY, b.minY());
            maxY = Math.max(maxY, b.maxY());
        }
        report.add("");
        report.add("[" + f.id() + "] chunk(" + f.startChunk().x + "," + f.startChunk().z
                + ") locate(" + f.locatePos().getX() + "," + f.locatePos().getZ() + ")"
                + " pieces=" + pieces.size() + " bbox=" + union + " pieceY=[" + minY + ".." + maxY + "]");

        int columns = 0, contact = 0, gapColumns = 0, noAbove = 0, maxGap = 0;
        double minTop = Double.MAX_VALUE, maxTop = -Double.MAX_VALUE, sumTop = 0;
        List<String> gapSamples = new ArrayList<>();
        List<int[]> contactSamples = new ArrayList<>();
        for (int z = union.minZ(); z <= union.maxZ(); z++) {
            for (int x = union.minX(); x <= union.maxX(); x++) {
                if (!insideAnyPiece(pieces, x, z)) continue;
                columns++;
                int top = terrainTop(level, x, z);
                minTop = Math.min(minTop, top);
                maxTop = Math.max(maxTop, top);
                sumTop += top;
                int firstSolid = -1;
                int yEnd = Math.min(level.getMaxBuildHeight() - 1, maxY + 16);
                for (int y = Math.max(level.getMinBuildHeight(), top + 1); y <= yEnd; y++) {
                    BlockState st = level.getBlockState(new BlockPos(x, y, z));
                    if (st.isAir() || !st.getFluidState().isEmpty() || st.canBeReplaced()
                            || st.getBlock() instanceof LeavesBlock) continue;
                    firstSolid = y;
                    break;
                }
                if (firstSolid < 0) {
                    noAbove++;
                } else if (firstSolid > top + 1) {
                    gapColumns++;
                    int gap = firstSolid - (top + 1);
                    if (gap > maxGap) maxGap = gap;
                    if (gapSamples.size() < 6) {
                        gapSamples.add("(" + x + "," + z + " top=" + top + " firstSolid=" + firstSolid + ")");
                    }
                } else {
                    contact++;
                    if (contactSamples.size() < 2) contactSamples.add(new int[]{x, z});
                }
            }
        }
        double avgTop = columns > 0 ? sumTop / columns : 0;
        report.add(String.format(Locale.ROOT,
                "  terrainTop min=%.1f avg=%.1f max=%.1f relief=%.1f | columns=%d contact=%d "
                        + "gapColumns=%d maxGap=%d noBlockAbove=%d",
                minTop, avgTop, maxTop, maxTop - minTop, columns, contact,
                gapColumns, maxGap, noAbove));
        if (!gapSamples.isEmpty()) {
            report.add("  gapSamples=" + String.join(" ", gapSamples));
            // 复核：把间隙样本列的方块自上而下（top-2..firstSolid+1）打出来，避免指标口径误读
            int shownCols = 0;
            for (int z = union.minZ(); z <= union.maxZ() && shownCols < 3; z++) {
                for (int x = union.minX(); x <= union.maxX() && shownCols < 3; x++) {
                    if (!insideAnyPiece(pieces, x, z)) continue;
                    int top = terrainTop(level, x, z);
                    int firstSolid = -1;
                    int yEnd = Math.min(level.getMaxBuildHeight() - 1, maxY + 16);
                    for (int y = Math.max(level.getMinBuildHeight(), top + 1); y <= yEnd; y++) {
                        BlockState st = level.getBlockState(new BlockPos(x, y, z));
                        if (st.isAir() || !st.getFluidState().isEmpty() || st.canBeReplaced()
                                || st.getBlock() instanceof LeavesBlock) continue;
                        firstSolid = y;
                        break;
                    }
                    if (firstSolid <= top + 1) continue;
                    shownCols++;
                    StringBuilder col = new StringBuilder();
                    for (int y = top - 2; y <= Math.min(yEnd, firstSolid + 1); y++) {
                        BlockState st = level.getBlockState(new BlockPos(x, y, z));
                        col.append(y).append('=')
                                .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                        .getKey(st.getBlock())).append(' ');
                    }
                    report.add("  gapColumn(" + x + "," + z + ") terrainTop=" + top
                            + " firstSolid=" + firstSolid + " :: " + col.toString().trim());
                }
            }
        }
        for (int[] cpos : contactSamples) {
            int top = terrainTop(level, cpos[0], cpos[1]);
            StringBuilder col = new StringBuilder();
            for (int y = top - 1; y <= Math.min(level.getMaxBuildHeight() - 1, maxY + 1); y++) {
                BlockState st = level.getBlockState(new BlockPos(cpos[0], y, cpos[1]));
                col.append(y).append('=')
                        .append(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                .getKey(st.getBlock())).append(' ');
            }
            report.add("  contactColumn(" + cpos[0] + "," + cpos[1] + ") terrainTop=" + top
                    + " :: " + col.toString().trim());
        }
        List<String> pieceDesc = new ArrayList<>();
        for (int i = 0; i < Math.min(6, pieces.size()); i++) pieceDesc.add(pieces.get(i).getBoundingBox().toString());
        report.add("  pieceBoxes(head)=" + String.join(" ", pieceDesc));

        int leaves = 0, logs = 0;
        for (int y = Math.max(level.getMinBuildHeight(), minY);
             y <= Math.min(level.getMaxBuildHeight() - 1, maxY + 12); y++) {
            for (int z = union.minZ(); z <= union.maxZ(); z++) {
                for (int x = union.minX(); x <= union.maxX(); x++) {
                    BlockState st = level.getBlockState(new BlockPos(x, y, z));
                    if (st.getBlock() instanceof LeavesBlock) leaves++;
                    else if (st.is(BlockTags.LOGS)) logs++;
                }
            }
        }
        report.add("  bboxVolume leaves=" + leaves + " logs=" + logs
                + " (includes structure template's own logs/leaves)");
        int waterBlocks = 0, lily = 0, seagrass = 0, sugarCane = 0;
        int rx0 = union.minX() - AREA_RADIUS, rx1 = union.maxX() + AREA_RADIUS;
        int rz0 = union.minZ() - AREA_RADIUS, rz1 = union.maxZ() + AREA_RADIUS;
        int ry0 = Math.max(level.getMinBuildHeight(), minY - 24);
        int ry1 = Math.min(level.getMaxBuildHeight() - 1, maxY + 24);
        for (int y = ry0; y <= ry1; y++) {
            for (int z = rz0; z <= rz1; z++) {
                for (int x = rx0; x <= rx1; x++) {
                    var b = level.getBlockState(new BlockPos(x, y, z)).getBlock();
                    if (b == net.minecraft.world.level.block.Blocks.WATER) waterBlocks++;
                    else if (b == net.minecraft.world.level.block.Blocks.LILY_PAD) lily++;
                    else if (b == net.minecraft.world.level.block.Blocks.SEAGRASS
                            || b == net.minecraft.world.level.block.Blocks.TALL_SEAGRASS) seagrass++;
                    else if (b == net.minecraft.world.level.block.Blocks.SUGAR_CANE) sugarCane++;
                }
            }
        }
        report.add("  areaPm" + AREA_RADIUS + " water=" + waterBlocks + " lily_pad=" + lily
                + " seagrass=" + seagrass + " sugar_cane=" + sugarCane);
    }

    private static boolean insideAnyPiece(List<StructurePiece> pieces, int x, int z) {
        for (StructurePiece p : pieces) {
            BoundingBox b = p.getBoundingBox();
            if (x >= b.minX() && x <= b.maxX() && z >= b.minZ() && z <= b.maxZ()) return true;
        }
        return false;
    }

    /** 最终地形顶（block Y）：优先读生产 Cell 缓存（含整平/水文），否则退回基高。 */
    private static int terrainTop(ServerLevel level, int x, int z) {
        if (terrain != null) {
            int cx = Math.floorDiv(x, 16), cz = Math.floorDiv(z, 16);
            Cell[] cells = terrain.peekChunk(cx, cz);
            if (cells == null) {
                try {
                    cells = terrain.getChunkCells(cx, cz);
                } catch (Throwable ignored) { }
            }
            if (cells != null) {
                Cell c = cells[Math.floorMod(x, 16) * 16 + Math.floorMod(z, 16)];
                if (c != null) return (int) Math.floor(c.height);
            }
        }
        return generator.getBaseHeight(x, z, net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG,
                level, level.getChunkSource().randomState()) - 1;
    }

    private static final AtomicBoolean finishing = new AtomicBoolean(false);

    private static void finish(int code) {
        if (!finishing.compareAndSet(false, true)) return;
        serverPhase = ServerPhase.DONE;
        clientPhase = ClientPhase.RUNNING;
        try {
            Path out = Path.of("structure-inspect-report.txt").toAbsolutePath();
            Files.writeString(out, String.join(System.lineSeparator(), report) + System.lineSeparator(),
                    StandardCharsets.UTF_8);
            LOG.info("[inspect] report={}", out);
            System.out.println(String.join("\n", report));
        } catch (Throwable t) {
            LOG.error("[inspect] report write failed", t);
            code = 2;
        }
        beginShutdown(code);
    }

    private static void abort(int code, String message) {
        if (finishing.get()) return;
        LOG.error("[inspect] FAIL({}): {}", code, message);
        report.add("");
        report.add("[abort] " + message);
        finish(code);
    }

    private static void beginShutdown(int code) {
        if (shutdownStarted) return;
        shutdownStarted = true;
        final int exitCode = code;
        try {
            if (server != null) server.halt(false);
        } catch (Throwable t) {
            LOG.error("[inspect] halt failed", t);
        }
        Thread watchdog = new Thread(() -> {
            long deadline = System.currentTimeMillis() + 120_000L;
            while (System.currentTimeMillis() < deadline) {
                if (server == null || server.isShutdown()) break;
                try {
                    Thread.sleep(100L);
                } catch (InterruptedException e) {
                    break;
                }
            }
            System.out.flush();
            System.err.flush();
            Runtime.getRuntime().halt(exitCode);
        }, "geogenesis-structure-inspect-shutdown");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private StructureBlockAcceptance() {
    }
}
