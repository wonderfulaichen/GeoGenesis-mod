package com.geogenesis.acceptance;

import com.geogenesis.GeoGenesisMod;
import com.geogenesis.worldgen.generator.GeoGenesisGenerator;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Headless dedicated-server runtime-chain gate (Batch D).
 *
 * <p>Runs in an isolated real Forge dedicated server world created with
 * {@code level-type=geogenesis:geogenesis}; loads a fixed 3x3 chunk window to
 * {@link ChunkStatus#FULL} and verifies what the real chunk pipeline produced:
 * terrain placement ({@code fillTerrainColumn}), decoration/features,
 * cave carvers, structure starts, and hydrology/sediment-influenced final
 * blocks. This file lives in {@code src/acceptance} and is never packaged into
 * the production jar.</p>
 *
 * <p>Enabled by {@code -Dgeogenesis.runtimeGate=true}; exits non-zero on failure.
 * {@code -Dgeogenesis.runtimeGate.extraWindows="cx,cz;cx,cz"} 追加只做湖岸水墙检查的 3×3 窗口
 * （2026-12-26：湖列计划水块的 4 邻同 Y 不得是可穿透且不含流体的方块；海草等含水植物不算外露）。</p>
 *
 * <p>结构检查：主窗口只加载 3×3，jigsaw piece 可从邻近区块伸入，因此结构起点/包围盒按
 * 窗口周边 {@value #STRUCTURE_SCAN_RADIUS}×2+1 个区块扫到 {@link ChunkStatus#STRUCTURE_STARTS}。
 * 结构在 terrain 之后生成，村庄道路等覆盖水顶属预期覆盖（计入 {@code waterTopStructure}）；
 * 只有未被结构覆盖、且顶块为空或非水的列才计入 {@code waterTopBad}。</p>
 */
@Mod.EventBusSubscriber(modid = GeoGenesisMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RuntimeChainAcceptance {

    private static final Logger LOG = LogManager.getLogger("geogenesis-runtime-gate");
    private static final boolean ENABLED =
            Boolean.parseBoolean(System.getProperty("geogenesis.runtimeGate", "false"));
    private static final long TIMEOUT_MS =
            Long.getLong("geogenesis.runtimeGate.timeoutMs", 900_000L);
    private static final long EXPECTED_SEED =
            Long.getLong("geogenesis.runtimeGate.seed", 42L);
    /** 结构检查锚点：历史上按 seed 42 的沼泽小屋 chunk 选定；湿地群系判据更新后该小屋可能不再生成，
     *  结构覆盖由 {@link #scanNearbyStructures()} 在周边窗口兜底。 */
    private static final int CENTER_CX = Integer.getInteger("geogenesis.runtimeGate.centerCx", -522);
    private static final int CENTER_CZ = Integer.getInteger("geogenesis.runtimeGate.centerCz", -668);
    /**
     * 结构起点扫描半径（chunk）：主窗口只加载 3×3，村庄等 jigsaw 结构的 piece 可从邻近区块
     * 伸进窗口。只生成到 {@link ChunkStatus#STRUCTURE_STARTS}，代价很低。
     */
    private static final int STRUCTURE_SCAN_RADIUS = 4;
    /**
     * 追加窗口（2026-12-26）：{@code "cx,cz;cx,cz"}，每个再加载一个 3×3 chunk 窗口，只做
     * 湖岸水墙检查（主窗口之后依次执行）。用于把"含湖岸的窗口"纳入方块级读回。
     */
    private static final String EXTRA_WINDOWS =
            System.getProperty("geogenesis.runtimeGate.extraWindows", "");
    /** 判据：全部窗口读回的湖列水块数下限（防"窗口没有湖"空过）。 */
    private static final long MIN_LAKE_WATER_BLOCKS = 200;

    private static final ArrayDeque<ChunkPos> chunkQueue = new ArrayDeque<>();
    private static final List<LevelChunk> loaded = new ArrayList<>();
    private static final List<int[]> windows = new ArrayList<>();
    private static final List<String> report = new ArrayList<>();
    private static MinecraftServer server;
    private static ServerLevel level;
    private static GeoGenesisGenerator generator;
    private static GeoGenesisTerrain terrain;
    private static long startedAt;
    private static boolean inspecting;
    private static boolean finished;
    private static int chunkFailures;
    private static int chunkDone;
    private static int windowIndex;
    private static long lakeWaterBlocks;
    private static long lakeWallBlocks;

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (!ENABLED || finished || server != null) return;
        startedAt = System.currentTimeMillis();
        server = event.getServer();
        if (!server.isDedicatedServer()) {
            finish(2, "not a dedicated server");
            return;
        }
        level = server.overworld();
        if (level == null) {
            finish(2, "overworld missing");
            return;
        }
        if (!(level.getChunkSource().getGenerator() instanceof GeoGenesisGenerator gen)) {
            finish(2, "overworld generator is not GeoGenesisGenerator: "
                    + level.getChunkSource().getGenerator().getClass().getName());
            return;
        }
        generator = gen;
        // 冻结随机刻/生物/天气：读回计数必须确定，不随 chunk 加载耗时里的随机刻漂移。
        level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, server);
        level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        try {
            if (level.getSeed() != EXPECTED_SEED) {
                finish(2, "seed mismatch: expected=" + EXPECTED_SEED + " actual=" + level.getSeed());
                return;
            }
            terrain = GeoGenesisGenerator.buildTerrain(GeoGenesisGenerator.resolveParams());
            report.add("# geogenesis runtime chain acceptance");
            report.add("seed=" + level.getSeed());
            report.add("heightProfile=" + generator.heightProfile().id());
            report.add("generator=" + generator.getClass().getName());
            report.add("window=3x3 centerChunk=(" + CENTER_CX + "," + CENTER_CZ + ")");
            report.add("extraWindows=" + EXTRA_WINDOWS);
            report.add("terrain.riversEnabled=" + terrain.riversEnabled()
                    + " basinSedimentDefault=" + com.geogenesis.worldgen.process.ProcessContext
                    .basinSedimentDefault());
            windows.add(new int[]{CENTER_CX, CENTER_CZ});
            for (String w : EXTRA_WINDOWS.split(";")) {
                if (w.isBlank()) continue;
                String[] a = w.split(",");
                windows.add(new int[]{Integer.parseInt(a[0].trim()), Integer.parseInt(a[1].trim())});
            }
            enqueueWindow(windows.get(0));
            LOG.info("[runtime-gate] server ready seed={} profile={} windows={}",
                    level.getSeed(), generator.heightProfile().id(), windows.size());
        } catch (Throwable t) {
            LOG.error("[runtime-gate] setup failed", t);
            finish(2, "setup failed: " + t);
        }
    }

    private static void enqueueWindow(int[] center) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                chunkQueue.add(new ChunkPos(center[0] + dx, center[1] + dz));
            }
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || finished || server == null || event.phase != TickEvent.Phase.END) return;
        MinecraftServer running = event.getServer();
        if (!running.isReady()) return;
        if (System.currentTimeMillis() - startedAt > TIMEOUT_MS) {
            finish(2, "timeout after " + chunkDone + " chunks (failed=" + chunkFailures + ")");
            return;
        }
        if (inspecting) return;
        if (!chunkQueue.isEmpty()) {
            stepChunk(running, chunkQueue.poll());
            return;
        }
        if (loaded.isEmpty()) {
            finish(2, "no chunks loaded");
            return;
        }
        inspecting = true;
        try {
            int[] center = windows.get(windowIndex);
            boolean pass = windowIndex == 0 ? inspect() : inspectExtra(center);
            if (!pass) {
                finish(1, "runtime checks failed at window (" + center[0] + "," + center[1] + ")");
                return;
            }
            loaded.clear();
            if (++windowIndex < windows.size()) {
                enqueueWindow(windows.get(windowIndex));
                inspecting = false;
                return;
            }
            boolean shore = lakeShoreSummary();
            finish(shore ? 0 : 1, shore ? "ALL CHECKS PASS" : "lake shore wall check failed");
        } catch (Throwable t) {
            LOG.error("[runtime-gate] inspection failed", t);
            finish(2, "inspection failed: " + t);
        }
    }

    private static void stepChunk(MinecraftServer running, ChunkPos cp) {
        long t0 = System.nanoTime();
        try {
            level.setChunkForced(cp.x, cp.z, true);
            Object access = level.getChunkSource().getChunk(cp.x, cp.z, ChunkStatus.FULL, true);
            LevelChunk now = level.getChunkSource().getChunkNow(cp.x, cp.z);
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            if (!AcceptanceProbe.isReady(access, now)) {
                chunkFailures++;
                report.add("chunk(" + cp.x + "," + cp.z + ") NOT_FULL access="
                        + (access == null ? "null" : access.getClass().getSimpleName())
                        + " now=" + (now == null ? "null" : "LevelChunk") + " ms=" + ms);
                LOG.error("[runtime-gate] chunk ({},{}) not FULL", cp.x, cp.z);
                return;
            }
            loaded.add(now);
            chunkDone++;
            LOG.info("[runtime-gate] FULL ({},{}) {}ms [{} ok failed={} left={}]",
                    cp.x, cp.z, ms, chunkDone, chunkFailures, chunkQueue.size());
        } catch (Throwable t) {
            chunkFailures++;
            report.add("chunk(" + cp.x + "," + cp.z + ") THREW " + t);
            LOG.error("[runtime-gate] chunk ({},{}) threw", cp.x, cp.z, t);
        }
    }

    private static boolean inspect() throws IOException {
        long columns = 0;
        long finite = 0;
        long outOfBounds = 0;
        long surfaceNonAir = 0;
        long surfaceAir = 0;
        long aboveNonAir = 0;
        long logs = 0;
        long leaves = 0;
        long plants = 0;
        long caveAir = 0;
        long waterPlanned = 0;
        long waterTopOk = 0;
        long waterTopBad = 0;
        long waterTopStructure = 0;
        long structureStarts = 0;
        long validStarts = 0;
        long sedimentWaterColumns = 0;
        StructureScan scan = scanNearbyStructures();

        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        for (LevelChunk chunk : loaded) {
            int cx = chunk.getPos().x, cz = chunk.getPos().z;
            Cell[] cells = terrain.getChunkCells(cx, cz);
            if (cells == null || cells.length != 256) {
                report.add("chunk(" + cx + "," + cz + ") cell array invalid");
                continue;
            }
            lakeShoreWalls(chunk, cells);
            int cminX = chunk.getPos().getMinBlockX(), cminZ = chunk.getPos().getMinBlockZ();
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    int x = cminX + lx, z = cminZ + lz;
                    Cell c = cells[lx * 16 + lz];
                    columns++;
                    if (c == null || !Double.isFinite(c.height)) continue;
                    finite++;
                    int surfaceY = (int) Math.floor(c.height);
                    if (surfaceY < minY || surfaceY >= maxY) {
                        outOfBounds++;
                        continue;
                    }
                    BlockState atSurface = chunk.getBlockState(new BlockPos(x, surfaceY, z));
                    if (atSurface.isAir()) {
                        surfaceAir++;
                    } else {
                        surfaceNonAir++;
                    }
                    AcceptanceProbe.Plan plan = AcceptanceProbe.plan(
                            c, terrain.riversEnabled(), terrain.seaLevel());
                    if (plan.water()) {
                        waterPlanned++;
                        BlockState wt = chunk.getBlockState(new BlockPos(x, plan.waterTopY(), z));
                        if (AcceptanceProbe.isWaterBody(wt) || AcceptanceProbe.isWaterlogged(wt)) {
                            waterTopOk++;
                        } else if (!wt.isAir() && insideStructureXZ(scan.boxes(), x, z)) {
                            // 结构在 terrain 之后生成，村庄道路等会覆盖水顶；这是结构覆盖，
                            // 不是“水没填上”。要求顶块非空气：结构包围盒内的空缺口仍算坏列。
                            waterTopStructure++;
                        } else {
                            waterTopBad++;
                            if (waterTopBad <= 12) {
                                report.add("waterTopBad x=" + x + " z=" + z + " y=" + plan.waterTopY()
                                        + " state=" + BuiltInRegistries.BLOCK.getKey(wt.getBlock())
                                        + " cell[h=" + c.height + " riverType=" + c.riverType
                                        + " riverSurfaceY=" + c.riverSurfaceY
                                        + " riverLipY=" + c.riverLipY + " lake=" + c.isLake
                                        + " water=" + c.isWater() + "]"
                                        + " plan[surfaceY=" + plan.surfaceY()
                                        + " waterTopY=" + plan.waterTopY()
                                        + " waterTopBlock=" + plan.waterTopBlock()
                                        + " lipAboveTop=" + plan.lipAboveTop() + "]");
                            }
                        }
                        if (c.material != null) sedimentWaterColumns++;
                    }
                    // 地表以上 48 格内：非空气、非水体、非地形主体的装饰/结构方块。
                    int topScan = Math.min(maxY - 1, surfaceY + 48);
                    for (int y = surfaceY + 1; y <= topScan; y++) {
                        BlockState st = chunk.getBlockState(new BlockPos(x, y, z));
                        if (st.isAir()) continue;
                        boolean water = AcceptanceProbe.isWaterBody(st);
                        if (water) continue;
                        aboveNonAir++;
                        if (st.is(BlockTags.LOGS)) logs++;
                        else if (st.is(BlockTags.LEAVES)) leaves++;
                        else if (st.getBlock() instanceof BushBlock
                                || st.getBlock() instanceof SugarCaneBlock
                                || st.getBlock() instanceof VineBlock
                                || st.getBlock() instanceof LeavesBlock) plants++;
                    }
                    // 地表下 8 格以下：空气 = 洞穴雕刻（排除未生成/水面）。
                    for (int y = minY + 1; y <= surfaceY - 8; y++) {
                        if (y <= minY) continue;
                        if (chunk.getBlockState(new BlockPos(x, y, z)).isAir()) caveAir++;
                    }
                }
            }
            for (StructureStart start : chunk.getAllStarts().values()) {
                structureStarts++;
                if (start.isValid() && !start.getPieces().isEmpty()) validStarts++;
            }
        }

        report.add("chunks=" + loaded.size() + " failed=" + chunkFailures);
        report.add("columns=" + columns + " finite=" + finite + " outOfBounds=" + outOfBounds);
        report.add("surfaceNonAir=" + surfaceNonAir + " surfaceAir=" + surfaceAir);
        report.add("aboveNonAir=" + aboveNonAir + " logs=" + logs + " leaves=" + leaves
                + " plants=" + plants);
        report.add("caveAirBelowSurfaceMinus8=" + caveAir);
        report.add("waterPlanned=" + waterPlanned + " waterTopOk=" + waterTopOk
                + " waterTopBad=" + waterTopBad + " waterTopStructure=" + waterTopStructure
                + " sedimentWaterColumns=" + sedimentWaterColumns);
        report.add("structureStarts=" + structureStarts + " validNonEmptyStarts=" + validStarts
                + " nearbyStarts=" + scan.starts() + " nearbyValidNonEmptyStarts=" + scan.valid());
        LOG.info("[runtime-gate] nearby structures (chunks +/-{}): starts={} validNonEmpty={} pieces={}",
                STRUCTURE_SCAN_RADIUS, scan.starts(), scan.valid(), scan.boxes().size());

        boolean pass = chunkFailures == 0 && chunkDone == 9
                && columns == 9 * 256 && finite == columns && outOfBounds == 0
                && surfaceAir == 0
                && aboveNonAir > 0 && (logs + leaves) > 0 && plants > 0
                && caveAir > 0
                && waterPlanned > 0 && waterTopBad == 0
                && scan.valid() > 0;
        report.add("mainWindowPass=" + pass
                + " tags=fillTerrainColumn,decoration,carvers,structures,water/sediment");
        LOG.info("[runtime-gate] main window {} (chunks={}, columns={}, above={}, logs={}, leaves={}, plants={}, caveAir={}, water={}/{}, starts={})",
                pass ? "PASS" : "FAIL",
                loaded.size(), columns, aboveNonAir, logs, leaves, plants, caveAir,
                waterTopOk, waterPlanned, scan.valid());
        return pass;
    }

    /** 窗口周边结构起点/包围盒（只生成到 STRUCTURE_STARTS；用于结构覆盖水顶的归属判定）。 */
    private static StructureScan scanNearbyStructures() {
        long starts = 0;
        long valid = 0;
        List<BoundingBox> boxes = new ArrayList<>();
        for (int dz = -STRUCTURE_SCAN_RADIUS; dz <= STRUCTURE_SCAN_RADIUS; dz++) {
            for (int dx = -STRUCTURE_SCAN_RADIUS; dx <= STRUCTURE_SCAN_RADIUS; dx++) {
                ChunkPos cp = new ChunkPos(CENTER_CX + dx, CENTER_CZ + dz);
                try {
                    level.getChunkSource().getChunk(cp.x, cp.z, ChunkStatus.STRUCTURE_STARTS, true);
                } catch (Throwable t) {
                    LOG.warn("[runtime-gate] structure-start scan failed at ({},{})", cp.x, cp.z, t);
                    continue;
                }
                for (StructureStart start : level.structureManager()
                        .startsForStructure(cp, s -> true)) {
                    starts++;
                    if (!start.isValid() || start.getPieces().isEmpty()) continue;
                    valid++;
                    for (StructurePiece piece : start.getPieces()) {
                        boxes.add(piece.getBoundingBox());
                    }
                }
            }
        }
        return new StructureScan(starts, valid, boxes);
    }

    private record StructureScan(long starts, long valid, List<BoundingBox> boxes) {
    }

    private static boolean insideStructureXZ(List<BoundingBox> boxes, int x, int z) {
        for (BoundingBox box : boxes) {
            if (x >= box.minX() && x <= box.maxX() && z >= box.minZ() && z <= box.maxZ()) return true;
        }
        return false;
    }

    /** 追加窗口：chunk 全部就绪 + 列有效 + 累计湖岸水墙（判据统一在 {@link #lakeShoreSummary}）。 */
    private static boolean inspectExtra(int[] center) {
        long lakeCells = 0;
        for (LevelChunk chunk : loaded) {
            int cx = chunk.getPos().x, cz = chunk.getPos().z;
            Cell[] cells = terrain.getChunkCells(cx, cz);
            if (cells == null || cells.length != 256) {
                report.add("extra(" + center[0] + "," + center[1] + ") chunk(" + cx + "," + cz
                        + ") cell array invalid");
                return false;
            }
            lakeCells += lakeShoreWalls(chunk, cells);
        }
        boolean pass = loaded.size() == 9;
        report.add("extraWindow(" + center[0] + "," + center[1] + ") chunks=" + loaded.size()
                + " lakeCells=" + lakeCells + " pass=" + pass);
        return pass;
    }

    private static final int[] SHORE_DX = {1, -1, 0, 0};
    private static final int[] SHORE_DZ = {0, 0, 1, -1};

    /**
     * 湖岸水墙（方块级读回）：湖列计划水柱 {@code (surfaceY, waterTopY]} 内的每个水块，其 4 邻同 Y
     * 的方块若"可穿透且不含流体"（空气 / 植物 / 树叶）⇒ 该水块侧面外露。只查 4 邻列所在 chunk
     * 已加载的情况（{@code getChunkNow}，不触发邻居 chunk 生成）。
     *
     * @return 该 chunk 的湖列数
     */
    private static long lakeShoreWalls(LevelChunk chunk, Cell[] cells) {
        long lakeCells = 0;
        int baseX = chunk.getPos().getMinBlockX(), baseZ = chunk.getPos().getMinBlockZ();
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                Cell c = cells[lx * 16 + lz];
                if (c == null || !c.lakeMask) continue;
                AcceptanceProbe.Plan plan = AcceptanceProbe.plan(
                        c, terrain.riversEnabled(), terrain.seaLevel());
                if (!plan.water()) continue;
                lakeCells++;
                for (int y = plan.surfaceY() + 1; y <= plan.waterTopY(); y++) {
                    lakeWaterBlocks++;
                    for (int d = 0; d < 4; d++) {
                        int x = baseX + lx + SHORE_DX[d], z = baseZ + lz + SHORE_DZ[d];
                        LevelChunk neighbor = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                        if (neighbor == null) continue;
                        if (isPassable(neighbor.getBlockState(new BlockPos(x, y, z)))) {
                            lakeWallBlocks++;
                            if (lakeWallBlocks <= 12) {
                                report.add("lakeWall x=" + (baseX + lx) + " z=" + (baseZ + lz)
                                        + " y=" + y + " lakeSurface=" + c.riverSurfaceY
                                        + " h=" + c.height
                                        + " neighbor(" + x + "," + z + ") " + columnInfo(x, z, y));
                            }
                        }
                    }
                }
            }
        }
        return lakeCells;
    }

    /**
     * 诊断（只给样本行用）：某列的 Cell 摘要 + 该列在 {@code y} 的实际方块 + 自 {@code y+2} 向下第一个
     * 非空气方块的高度。用于区分"实机列与纯 Java 探针不一致"（水文列问题）与"方块与 Cell 不一致"
     * （落块问题）。
     */
    private static String columnInfo(int x, int z, int y) {
        LevelChunk ch = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        Cell[] cs = terrain.getChunkCells(x >> 4, z >> 4);
        Cell c = cs == null || cs.length != 256 ? null : cs[(x & 15) * 16 + (z & 15)];
        StringBuilder sb = new StringBuilder();
        if (c == null) {
            sb.append("cell=null");
        } else {
            sb.append(String.format(Locale.ROOT, "cell[h=%.3f lake=%s river=%d surf=%.3f]",
                    c.height, c.lakeMask, c.riverType, c.riverSurfaceY));
        }
        if (ch == null) {
            sb.append(" chunk=null");
            return sb.toString();
        }
        int top = y + 2;
        while (top > y - 8 && ch.getBlockState(new BlockPos(x, top, z)).isAir()) top--;
        sb.append(" here=").append(ch.getBlockState(new BlockPos(x, y, z)).getBlock().getName().getString())
                .append(" topNonAir=y").append(top);
        return sb.toString();
    }

    /**
     * 侧面外露 = 邻块可穿透<b>且不含流体</b>（空气 / 植物 / 树叶）。含水植物（海草 / 海带，
     * {@code waterlogged}）的方块状态不是液体方块，但里面是水 ⇒ 不算外露，与纯 Java 尺子
     * {@code LakeShoreWallMetrics} 的"邻格干"同口径。2026-12-26 实机读回：只判 {@code liquid()} 时
     * 850 个"外露"全部是湖面顶层海草，没有一个真水墙。
     */
    private static boolean isPassable(BlockState st) {
        if (!st.getFluidState().isEmpty()) return false;
        return st.isAir() || st.is(BlockTags.LEAVES) || st.getBlock() instanceof BushBlock
                || st.getBlock() instanceof SugarCaneBlock || st.getBlock() instanceof VineBlock;
    }

    /** 汇总判据：读回的湖列水块侧面外露数必须为 0，且湖列水块数达下限（防窗口无湖空过）。 */
    private static boolean lakeShoreSummary() {
        boolean pass = chunkFailures == 0 && lakeWallBlocks == 0
                && lakeWaterBlocks >= MIN_LAKE_WATER_BLOCKS;
        report.add("lakeShore waterBlocks=" + lakeWaterBlocks + " exposedSides=" + lakeWallBlocks
                + " minWaterBlocks=" + MIN_LAKE_WATER_BLOCKS);
        report.add("pass=" + pass + " tags=fillTerrainColumn,decoration,carvers,structures,water/sediment,lakeShore");
        String text = String.join(System.lineSeparator(), report) + System.lineSeparator();
        try {
            Files.writeString(Path.of("runtime-gate-report.txt"), text, StandardCharsets.UTF_8);
            System.out.print("[runtime-gate]\n" + text);
        } catch (IOException e) {
            LOG.error("[runtime-gate] report write failed", e);
            return false;
        }
        LOG.info("[runtime-gate] {} (lakeShore water={} exposed={}, chunks failed={})",
                pass ? "RUNTIME GATE PASS" : "RUNTIME GATE FAIL",
                lakeWaterBlocks, lakeWallBlocks, chunkFailures);
        return pass;
    }

    private static void finish(int code, String message) {
        if (finished) return;
        finished = true;
        report.add("result=" + (code == 0 ? "PASS" : "FAIL") + " code=" + code + " message=" + message);
        String text = String.join(System.lineSeparator(), report) + System.lineSeparator();
        try {
            Files.writeString(Path.of("runtime-gate-report.txt"), text, StandardCharsets.UTF_8);
        } catch (IOException ignored) { }
        LOG.info("[runtime-gate] finish code={} message={}", code, message);
        System.out.println("RUNTIME GATE " + (code == 0 ? "PASS" : "FAIL") + " code=" + code + " " + message);
        System.out.flush();
        System.err.flush();
        if (code != 0) {
            Runtime.getRuntime().halt(code);
            return;
        }
        try {
            if (server != null) server.halt(false);
        } catch (Throwable ignored) { }
        Thread watchdog = new Thread(() -> {
            long deadline = System.currentTimeMillis() + 30_000L;
            while (System.currentTimeMillis() < deadline) {
                if (server == null || server.isShutdown()) break;
                try { Thread.sleep(100L); } catch (InterruptedException e) { break; }
            }
            Runtime.getRuntime().halt(0);
        }, "geogenesis-runtime-gate-shutdown");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private RuntimeChainAcceptance() { }
}
