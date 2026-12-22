package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.diagnostics.HydrologyMetrics;
import com.geogenesis.worldgen.hydrology.HydrologyBlockCarvedColumn;
import com.geogenesis.worldgen.hydrology.HydrologyChunkEngine;
import com.geogenesis.worldgen.hydrology.HydrologyChunkResult;
import com.geogenesis.worldgen.hydrology.HydrologyColumnDiskCache;
import com.geogenesis.worldgen.noise.NoiseUtil;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 地形引擎对外接口：带缓存的 Cell 网格采样。
 *
 * 跨 chunk 共享，无 tile 边界断裂。
 * 缓存策略：按 chunk 网格（16×16）缓存 Cell 数组，LRU-like（ConcurrentHashMap + 简单上限）。
 */
public final class GeoGenesisTerrain {

    private static final Logger LOGGER = LogManager.getLogger("geogenesis");
    private static final int CACHE_SIZE = 4096;
    private static final int CHUNK_SHIFT = 4; // 16 blocks per chunk

    private final CellGenerator generator;
    private final HeightCurve curve;

    /** 缓存命中统计（P0-3）；须在 cache 之前初始化（LruMap 构造引用它）。 */
    private final CacheStats chunkCacheStats = new CacheStats("chunkCell");
    // 【性能测量·默认关】hit/miss/evict 的既有口径就在上面这个计数器 —— HydrologyMetrics
    //   （-Dgeogenesis.hydrologyMetrics=true）只额外区分 sum.chunk.request（完整请求，含命中）
    //   与 sum.chunk.generate（实际生成），并用 stage.hydro.chunk.generate 给生成本身计时。

    /**
     * chunk Cell 缓存 —— 访问序（<b>真 LRU</b>）有界 Map。
     *
     * <p>★ 2026-09-11 P0-3：取代原「ConcurrentHashMap + 超限任意删 1/8」——
     * 原实现会把刚生成的热点随机驱逐，玩家回头又得重建（~700ms/chunk）。</p>
     */
    private final Map<Long, Cell[]> cache =
        Collections.synchronizedMap(new LruMap<>(CACHE_SIZE, chunkCacheStats));

    private final boolean riversEnabled;

    /**
     * ★ 2026-09-17【M2】湖水位逃逸重算 —— 2026-10-20 随 legacy 链退役【恒关】。
     *
     * <p>原机制依赖 legacy {@code RiverLineRegion.LakeNode.escapeWaterLevel}（legacy 链湖节点）。
     * model 链湖列恒 {@code lakeNode=null} ⇒ 该分支永久短路；model 链湖水位来自
     * 世界盆路由单平面（WorldLakeSurface / WorldBasinRouting），不再逐列压低。
     * 常量保留为 false 仅存档语义，勿再启用。</p>
     */
    static final boolean LAKE_ESCAPE_LEVEL = false;

    /**
     * ★ 湖岸 1 块精度精修（lakeFineFlood）—— 2026-10-20【删除】。
     *
     * <p>历史使命 = 补 6wu 粗格 inFlood 的误杀（452 干墙格）；P2-2 换 1 块分辨率掩码后
     * 反而制造"坡地小水斑"（掩码外灌水，B9 簇扫描实锤），2026-09-23 起恒关。
     * 其 pad 侧种子依赖 legacy {@code RiverLineRegion.LakeNode.inFlood}（legacy 链 API），
     * legacy 链退役 ⇒ 无存在基础，方法与开关整体移除（git 留档）。</p>
     */

    // ===== ★★★ 2026-09-19（P2 判别测量）湖面不平的【分层归因】埋点 ★★★
    //
    //  【要回答的问题】同一个湖的各列，最终水位为什么不同（J1 实测纯湖 σ>0）？只可能是三层之一：
    //    ① `column.waterSurfaceY()`（carver 回传的 spill）本就逐列不同
    //       ⇒ 根因在 RiverLineNetwork 的湖命中水位；
    //    ② spill 相同，但本类的逐列 `escapeWaterLevel` 给出不同结果
    //       ⇒ 根因在【逐列求解】本身（正解：每湖只求一次并缓存）；
    //    ③ 两者都相同却仍不平 ⇒ 根因在落块或精修洪泛的某一层。
    //
    //  ⚠ 为什么必须先测再改：P2 已两次盲改"选湖规则"（RiverLineNetwork 内 / HydrologyBlockCarver 内），
    //    且两次都与其它改动叠加 ⇒ 结论被污染、不成立。**未拿到本埋点结果前不得再改。**
    //
    //  ★★★ 已测出结论（2026-09-19，seed 9139912035078620160 @ 块(-377,-335)±128）★★★
    //   实测输出：
    //     [LAKE-SPLIT] 已处理 25000 列，共 1 个湖：
    //       湖1423768154 列数=5000  spill原值∈[169.331,169.331] 跨度=0.000
    //                                | 最终水位∈[169.331,169.331] 跨度=0.000
    //   ⇒ ①真湖的 spill 与最终水位【都完全恒定】⇒ **湖面是平的**；
    //   ⇒ ②25000 列里【只有 1 个湖】⇒ 那个"σ=0.912 的 573 格纯湖"**根本没走湖分支**。
    //
    //   ★ 结论：**"湖面不平"是【假缺陷】** —— 由 runLakeLevelFlatnessProbe 的 J1 判据错误造成。
    //     该判据用 `cell.isLake` 筛"纯湖"，但 `isLake` 在【三处】被赋值：
    //       :685 湖分支 / :713 【河分支也设】/ :857 【精修洪泛也设】
    //     ⇒ `isLake=true` 只表示"水位 ≥ 海平面"，**不表示这是湖**；河列同样为 true。
    //     ⇒ 那个 σ>0 的"纯湖"极可能是一条【按流向正常下降的河】（σ>0 对河物理正确）。
    //   ⇒ 连带影响：P2（水位收敛）与 P3（湖语义）的**前提被推翻**，不必再为它动刀。
    //   2026-10-20：lakeNode 随 legacy 链退役 ⇒ 该诊断与 lakeLevelSplitDiag 一并删除。


    /**
     * ★★★ 2026-10【铁律：只下挖，placed ≤ eroded】—— 修"河道比原地形高" ★★★
     *
     * <p>{@code true}（默认）= 河列的下切量钳制为 {@code ≥ 0}，数学保证
     * {@code placed = eroded − cut ≤ eroded}（河流只能切在地形上，绝不低于抬升）。</p>
     *
     * <p>{@code false} = 旧行为：河心（{@code mask=0}）时 {@code placed = original − erosion}
     * 基于<b>无侵蚀</b>基准，在强侵蚀地形上会高于 {@code eroded}（实测凸起最大 14.26 块）。</p>
     *
     * <p>依据：{@code runRiverReliefProbe} 实测 + 用户实机"高架水渠"。</p>
     */
    public static volatile boolean RIVER_CUT_NONNEGATIVE = true;

    static {
        try {
            String v = System.getProperty("geogenesis.riverCutNonNegative");
            if (v != null) RIVER_CUT_NONNEGATIVE = Boolean.parseBoolean(v);
        } catch (RuntimeException ignore) {
            // 保持默认
        }
    }
    private final HydrologyChunkEngine hydrologyExperiment;
    /** 每 chunk 雕刻列磁盘缓存（仅应用层 enable；探针不写盘）。 */
    private HydrologyColumnDiskCache hydrologyColumnCache;
    private boolean hydrologyCacheWanted;

    /** 非阻塞高度查询降级计数（P0-3 埋点）：① 已生成 chunk 精确命中 / ② 廉价重算。 */
    private final AtomicLong baseHeightTier1 = new AtomicLong();
    private final AtomicLong baseHeightTier2 = new AtomicLong();

    /**
     * 底层 {@link CellGenerator}（★ 2026-11-08）。
     *
     * <p>沙盘的<b>粗层水位</b>查询（{@link com.geogenesis.client.preview.SandboxWaterLookup}）
     * 需要直接调 {@code HierarchicalHydrology.buildCoarse(gen, ...)}，
     * 而该入口只接受 {@code CellGenerator}。这是<b>只读</b>用途 ——
     * 粗层是纯函数、不写任何缓存、<b>不触发侵蚀 tile</b>（{@code prewarm=false}），
     * 因此不会影响地形产出。</p>
     */
    public CellGenerator generator() { return generator; }

    public GeoGenesisTerrain(CellGenerator generator) {
        this.generator = generator;
        this.curve = generator.heightCurve();
        // ★ 2026-08-16 预览进程兜底：Swing 预览（TerrainPreview）无 Forge 配置
        //   环境，GeoGenesisConfig.INSTANCE 的 spec 未加载 → 任何 .get() 抛
        //   IllegalStateException（实锤：runPreview 崩溃堆栈 at :42）。整体
        //   try-catch 兜底 → 默认值（对齐 CellGenerator 的 cfg 空保护惯例）。
        double hs = generator.params().horizontalScale();
        boolean riversEnabled = true;
        try {
            riversEnabled = GeoGenesisConfig.INSTANCE.riverEnabled.get();
        } catch (IllegalStateException e) {
            // 预览进程：配置未加载，保持默认值
        }
        // ★ 2026-11-06【水文唯一条件】只看配置开关。
        //   物理侵蚀（ProcessRuntime）现在是生产唯一侵蚀实现，水位/河网读它的同一份 B/P
        //   （见 HydrologyChunkEngine.model()），不再存在"morphBase 下无侵蚀可读"的缺口。
        this.riversEnabled = riversEnabled;
        this.hydrologyExperiment = new HydrologyChunkEngine(generator, 0L);
        // ★ 2026-08-14 启动诊断：确认游戏内河网 + discharge 是否启用（用户"跑新版没变化"排查）
        LOGGER.info("[RIVER] terrain init: riversEnabled={} hs={}",
            this.riversEnabled, hs);
    }

    /** 播种所有噪声节点（每个世界种子调用一次） */
    public void seed(long worldSeed) {
        generator.seed(worldSeed);
        cache.clear();
        baseHeightTier1.set(0);   // 埋点按世界重置
        baseHeightTier2.set(0);
        chunkCacheStats.reset();
        hydrologyExperiment.setSeed(worldSeed);
        hydrologyColumnCache = null;
        if (hydrologyCacheWanted) openHydrologyCache();
    }

    /**
     * 启用每 chunk 水文雕刻列磁盘缓存（游戏 / 独立预览调用；探针不调用）。
     *
     * <p>命中 ⇒ 跳过整个 region 求解（冷态数分钟）；键为 {@code ProcessContext.identity()}
     * 的 SHA-256，seed/参数/配置/后处理变化自动换目录。必须在 {@link #seed(long)} 之后
     * 或同一次播种后调用。</p>
     */
    public void enableHydrologyDiskCache() {
        hydrologyCacheWanted = true;
        if (hydrologyColumnCache == null) openHydrologyCache();
    }

    private void openHydrologyCache() {
        var runtime = generator.processRuntime();
        if (runtime == null) return;
        // riversEnabled 不在 ProcessContext.identity 里，但它决定是否产生雕刻列 ⇒ 进指纹。
        String key = runtime.context().identity() + "|rivers=" + riversEnabled;
        hydrologyColumnCache = HydrologyColumnDiskCache.open(key);
    }

    /** Retire this terrain's private P runtime; invoke outside the world lifecycle monitor. */
    /**
     * 关闭本引擎的侵蚀运行时（换世界/退役时调用）。
     *
     * <p>★ 2026-11-08：置 {@code closed} 标记 —— 退役后的引擎<b>不能再被复用</b>
     * （配置屏共享实例前会检查 {@link #isUsable()}，
     * 否则会复用到一个已关停进程池的引擎上）。</p>
     */
    public void closeProcessErosion() {
        closed = true;
        generator.closeProcessErosion();
    }

    /** 本引擎是否仍可用（未被退役）。预览共享实例前的安全检查。 */
    public boolean isUsable() { return !closed; }

    /** 是否已退役（诊断）。 */
    private volatile boolean closed;

    /** 实验专用水文 chunk 结果；默认游戏路径不调用。 */
    public HydrologyChunkResult calculateHydrologyChunk(int chunkX, int chunkZ) {
        return hydrologyExperiment.calculate(chunkX, chunkZ);
    }

    /** 海平面 Y */
    public double seaLevel() { return generator.seaLevel(); }

    public double clampNaturalSurface(double y) {
        return curve.clampNaturalSurface(y);
    }

    /** HeightCurve 暴露（给 Generator 做 eFromHeightF） */
    public HeightCurve heightCurve() { return generator.heightCurve(); }

    /** 河流开关（配置 riverEnabled） */
    public boolean riversEnabled() { return riversEnabled; }

    public boolean usesMorphBase() { return generator.usesMorphBase(); }

    public boolean usesModelPipeline() { return hydrologyExperiment.usesModelPipeline(); }

    /**
     * 采样世界高度。
     */
    public double sampleHeight(double wx, double wz) {
        Cell cell = sampleCell(wx, wz);
        return cell != null ? cell.height : generator.seaLevel();
    }

    /**
     * 采样完整 Cell 数据（带缓存）。
     */
    public Cell sampleCell(double wx, double wz) {
        int cx = chunkCoord(wx), cz = chunkCoord(wz);
        long key = pack(cx, cz);
        Cell[] cells = getChunkCells(cx, cz);
        int lx = localCoord(wx), lz = localCoord(wz);
        return cells[lx * 16 + lz];
    }

    /**
     * 轻量采样：直接调 generator.sample() 纯 e 场 + 气候 + 分类，
     * <b>不触发 getChunkCells / 侵蚀 tile</b>。BiomeSource 群系分类只用
     * terrainType/climate/e（均在 sample() 内设置）→ 出生点搜索/BIOMES stage 零 tile 生成。
     * 地形高度仍由 fillFromNoise 走完整管线（sampleCell），不受影响。
     * 入参 = MC 块坐标 → wu 换算。
     *
     * <p>★ C 阶段修正（2026-12-13）：本方法曾调用 {@code applyCachedTileDelta}（精确 P），
     * 而 P 会把整块 48wu 侵蚀 tile 拉起来（冷态单 tile 的 B 输入采样约数十秒）。
     * 结构环生成在世界创建时会对上千个点调 {@code getNoiseBiome} ⇒ 启动可被拖到数十分钟。
     * 现在群系/结构查询<b>只读 B 场</b>：确定性、与缓存状态无关；精确 P 只属于 chunk 生产管线。
     * 需要复现旧行为做 A/B 时用 {@code -Dgeogenesis.biomeExactP=true}。</p>
     */
    public Cell sampleCellLight(double wx, double wz) {
        double wux = toWu(wx), wuz = toWu(wz);
        Cell cell = generator.sample(wux, wuz);
        if (BIOME_EXACT_P) generator.applyCachedTileDelta(cell, wux, wuz);
        fillRiverDistance(cell, wux, wuz);
        return cell;
    }

    /** 群系/结构查询是否走精确 P（默认关；仅 A/B 复现旧行为）。 */
    private static final boolean BIOME_EXACT_P =
            "true".equals(System.getProperty("geogenesis.biomeExactP"));

    /**
     * 【非阻塞】结构/特征放置专用高度查询（★ 2026-09-11 P0-1 止血）。
     *
     * <p><b>为什么需要</b>：MC 的 {@code getBaseHeight}/{@code getBaseColumn} 在
     * STRUCTURE_STARTS 阶段被高频调用，而该阶段<b>早于</b> NOISE —— 目标 chunk 必然尚未生成。
     * 原实现走 {@link #sampleCell} → {@link #getChunkCells} → 冷侵蚀 tile
     * （实测 400~719 ms/次），等于把全管线最贵的操作接到最热的调用点 → 世界生成卡死。</p>
     *
     * <p>两级降级（参考 FreeTerraForged {@code WorldLookup} 的 accurate / cached / cheap）：</p>
     * <ol>
     *   <li><b>① 已生成 chunk</b>：直接取缓存 Cell 的 height → <b>与落块完全一致</b>，零额外成本。</li>
     *   <li><b>② 未生成 chunk</b>：走 {@link CellGenerator#sampleHeightNonBlocking} ——
     *       明确返回 B 高度，绝不触发精确 P tile 构建。</li>
     * </ol>
     *
     * <p><b>权衡（已知近似）</b>：② 在完全未探索区域不含<b>侵蚀增量</b>，也不含
     * <b>水文河谷雕刻</b>（河道下切），故结构（村庄等）放置高度可能与最终地形相差一个
     * 侵蚀/下切量级，河道处可能偏高。这是"绝不阻塞"的必然代价，与 RTF 的 cheap 降级同级。
     * 已生成 chunk 的相邻区域走 ① 缓存 Cell，仍与落块完全一致。</p>
     */
    public double sampleHeightNonBlocking(double wx, double wz) {
        // ① 已生成 chunk → 精确（与落块完全一致）
        Cell[] cells = cachedChunk(chunkCoord(wx), chunkCoord(wz));
        if (cells != null) {
            Cell c = cells[localCoord(wx) * 16 + localCoord(wz)];
            if (c != null) {
                baseHeightTier1.incrementAndGet();
                return c.height;
            }
        }
        // ② 未生成 → B 高度，绝不触发精确 P tile
        baseHeightTier2.incrementAndGet();
        return generator.sampleHeightNonBlocking(toWu(wx), toWu(wz));
    }

    /** 非阻塞高度查询降级统计（P0-3 埋点）：① 已生成 chunk 精确命中次数。 */
    public long baseHeightTier1Count() { return baseHeightTier1.get(); }

    /** 非阻塞高度查询降级统计（P0-3 埋点）：② 廉价重算次数。 */
    public long baseHeightTier2Count() { return baseHeightTier2.get(); }

    /** chunk Cell 缓存命中统计（P0-3 埋点）：hit / miss / evict。 */
    public CacheStats chunkCacheStats() { return chunkCacheStats; }

    /**
     * 【大范围预览专用】最廉价的采样（★ 2026-09-11）。
     *
     * <p>只跑 {@code generator.sample()}（高度场 + 气候 + 降水），与 {@link #sampleCellLight} 相比
     * <b>额外省掉两件事</b>：
     * <ol>
     *   <li><b>不查河流距离</b>：{@link #fillRiverDistance} 对干旱格会调
     *       {@code riverNetwork().distanceToWater(...)}，在【大范围】下会触发大量河网 region 构建
     *       （实测可达 ~117 ms/region），代价不可接受；</li>
     *   <li><b>不叠加已缓存的侵蚀增量</b>：大范围看的是气候格局与地形骨架，侵蚀量级差异不影响判读。</li>
     * </ol>
     *
     * <p>因此本方法<b>不保证与最终落块地形一致</b>（相差侵蚀增量 + 河谷雕刻），仅用于
     * {@code LargeAreaSampler} 的大范围视图；需要"预览 = 游戏"请用 {@link #sampleCell}。</p>
     */
    public Cell sampleCellCoarse(double wx, double wz) {
        return generator.sample(toWu(wx), toWu(wz));
    }

    /**
     * 风场查询（<b>MC 方块坐标</b>）：预览悬停/风箭头用。
     * 与地形/降水/侵蚀共用同一个 {@code BaseWorldSampler.WindField}，不另造风场。
     */
    public com.geogenesis.worldgen.climate.WindField.Wind windAtBlock(double blockX, double blockZ) {
        return generator.windAt(toWu(blockX), toWu(blockZ));
    }

    /**
     * 填充「到最近河线的距离」（wu）—— 河流绿洲判定的输入。
     *
     * <p><b>为什么需要</b>：本类有两条采样路径 —— 完整管线（{@link #getChunkCells}，
     * 含侵蚀与水文雕刻）与快速路径（{@link #sampleCellLight}，群系分类专用）。
     * 绿洲依赖"离水多远"，此前只有完整管线拿得到，导致规则只在预览生效。
     * 两条路径在此用<b>同一个方法、同一个条件</b>填充 → 预览 = 游戏。
     *
     * <p><b>只在干旱群区计算</b>：快速路径在出生点搜索等场景被高频调用，
     * 全域查询会无谓地实例化大量河网 region（region 是懒加载的）。
     */
    private void fillRiverDistance(Cell cell, double wuX, double wuZ) {
        if (!riversEnabled || cell == null) return;
        // ★ 绿洲距离永久旁路（model 链 v1 限制，2026-10-20 随 legacy 链移除转正）：
        //   legacy RiverLineNetwork 是唯一距离源，其生产接线已退役 ⇒ 河流绿洲群系
        //   暂拿不到河距（恒 ∞）。恢复属于第二阶段之后的绿洲重接线，不在本次范围。
        cell.riverDistance = Double.POSITIVE_INFINITY;
    }

    /**
     * 获取 chunk 内所有 Cell（用于 fillFromNoise 逐格遍历）。
     */
    public Cell[] getChunkCells(int chunkX, int chunkZ) {
        // 【测量】"完整请求"计数（含缓存命中）。命中率本身仍由 {@link CacheStats} 记（{@link #cachedChunk}）
        //   —— 此处不重复记 hit/miss，只区分「请求」与「实际生成」（{@link #generateChunk}）。
        //   默认关（-Dgeogenesis.hydrologyMetrics=true 才开）⇒ 立即返回。
        HydrologyMetrics.add("chunk.request", 1L);
        long key = pack(chunkX, chunkZ);
        Cell[] cells = cachedChunk(chunkX, chunkZ);
        if (cells == null) {
            // ★★ 2026-09-19 修复（缓存污染）：<b>中断中产出的块【绝不入缓存】</b>。
            //
            //   为什么必须拦：线程中断位已置时，CellGenerator 的取 tile 入口会直接
            //   返回 null（见中断重试风暴修复）⇒ 本块拿不到任何侵蚀增量 ⇒
            //   它是一个【降级结果】（delta=0，看起来是"未被侵蚀"的平地形）。
            //   若写进共享 chunk 缓存，后续正常请求会一直拿到这个降级块
            //   ⇒ 预览出现"拖动后该区域变成平原"的伪影，且不会自愈。
            //
            //   为什么现在才成为问题：修复前该路径要卡 14~100 秒（难得一见），
            //   修复后是【瞬时】完成 ⇒ 发生频率高得多。
            //
            //   ⚠ 只影响"线程已被中断"这一种情况；生产 Worker-Main 线程不会被
            //     这样中断 ⇒ 对游戏地形零影响（仅多算一次）。
            //   ⚠ 返回值照常给出（调用方仍可显示），只是【不再落缓存】。
            if (Thread.currentThread().isInterrupted()) {
                return generateChunk(chunkX, chunkZ);
            }
            cells = generateChunk(chunkX, chunkZ);
            Cell[] prev = cache.putIfAbsent(key, cells);
            if (prev != null) cells = prev;
        }
        return cells;
    }

    /**
     * 非生成的 chunk Cell 查询（只 peek 缓存，miss 返回 null）。
     *
     * <p>仅适用于允许数据尚未就绪的只读观察；需要保证地形结果时，应使用调用链中已持有的
     * {@code Cell[]}，不要把缓存命中当成生成正确性的前提。</p>
     */
    public Cell[] peekChunk(int chunkX, int chunkZ) {
        return cachedChunk(chunkX, chunkZ);
    }

    /** 带埋点的 chunk 缓存查询（hit/miss 统计，P0-3）。 */
    private Cell[] cachedChunk(int chunkX, int chunkZ) {
        Cell[] cells = cache.get(pack(chunkX, chunkZ));
        if (cells != null) chunkCacheStats.hit(); else chunkCacheStats.miss();
        return cells;
    }

    /** 预载周边 chunk */
    public void preloadAround(int centerCX, int centerCZ, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                getChunkCells(centerCX + dx, centerCZ + dz);
            }
        }
    }

    private final AtomicBoolean preloadSpawnScheduled = new AtomicBoolean(false);

    /**
     * ★ 首个 chunk 完成信号（2026-09-14）：预热等它之后再启动，避免与主线程抢 CPU。
     *
     * <p><b>为何需要</b>：同进程对照实测 —— 单独生成首 chunk 893ms，
     * <b>并发预热时 1086ms</b>（+193ms）。因为预热构建的 region/tile 与首 chunk
     * 需要的高度重叠，两者争抢 CPU 且竞争 {@code computeIfAbsent} ⇒ 主线程反而更慢，
     * 而这段正是用户看到的"进度条不动"。</p>
     */
    private final java.util.concurrent.CountDownLatch firstChunkLatch =
            new java.util.concurrent.CountDownLatch(1);

    /** 由 {@code fillFromNoise} 在 chunk 生成本身完成后调用（释放预热等待）。 */
    public void noteChunkGenerated() {
        firstChunkLatch.countDown();
    }

    /**
     * ★ 2026-08-09 优化：出生点周边异步预热（光追"先投浅路径"类比——把可能马上要用的
     *   tiles 提前在后台算好，玩家进入时缓存命中，冷启动观感丝滑）。
     *   只执行一次（AtomicBoolean），后台线程执行，不阻塞服务器线程。
     *   围绕 (0,0) 半径 3 → 7×7=49 chunk，覆盖 3×3 tiles 全量 + 1 圈边（含懒生成热点）。
     *
     * <p>★ 2026-09-14 两处修正（用户："刚创建加载有一段无动静的空闲期"）：</p>
     * <ol>
     *   <li><b>推迟到首个 chunk 完成后</b>：实测并发预热使首 chunk 从 893ms 涨到 1086ms
     *       —— 预热与首 chunk 抢 CPU，正好加长了"进度条不动"的窗口。先让首 chunk 跑完，
     *       再把预热放出去（此时玩家已看到进度条在动）。</li>
     *   <li><b>改用专用守护线程</b>：预热现在要
     *       等待，若提交到同一个有界执行器，在其队列满且线程全忙时
     *       {@code CallerRunsPolicy} 会在<b>调用线程（主线程）</b>上执行该任务
     *       ⇒ 那个等待就会把主线程卡住（与优化目标相反）。专用线程彻底规避该风险。</li>
     * </ol>
     */
    public void preloadSpawnAsync() {
        // ★ 2026-11-06：砍掉。实机日志（run/logs/latest.log 06:32 窗口）抓到实证：
        //   GeoGenesis-SpawnPreload 线程与 Worker 线程**并行**各解一批 region
        //   （窗口内两条线分别 27 次 / 20 次 PASS1），同一批 region 被解了两遍；
        //   其中一次 region(-3,-2) 的"solved in 194388 ms"里混着等对方 + 玩家暂停。
        //   另外 ModelHydrologyProvider.schedulePreheat 的 javadoc 早写明
        //   "New sessions are demand-only, no region fan-out" —— 这条线程正是
        //   绕过该约束的多余求解来源。
        //   代价比收益大：预热省下的"进入时首采"毫秒数，远小于与需求线程抢
        //   region 求解造成的数十秒卡顿。删除调用点即可整体下线；
        //   preloadAround/firstChunkLatch 保留（探针可能仍用）。
        if (preloadSpawnScheduled.compareAndSet(false, true)) {
            LOGGER.info("[TERRAIN] spawn preload 已停用（2026-11-06）："
                    + "与需求线程并行求解造成 region 重复计算（见 [HYDRO-TIME]）");
        }
    }

    /** 旧 API 兼容：按 block 网格返回 Cell 二维数组。支持中断。 */
    public Cell[][] getRegionCells(int originBlockX, int originBlockZ, int cellCountX, int cellCountZ) {
        Cell[][] region = new Cell[cellCountX][cellCountZ];
        for (int bx = 0; bx < cellCountX; bx++) {
            for (int bz = 0; bz < cellCountZ; bz++) {
                if (Thread.interrupted()) return null;
                region[bx][bz] = sampleCell(originBlockX + bx, originBlockZ + bz);
            }
        }
        return region;
    }

    // === wu 化映射层 ===

    /** 块坐标 → wu（水平映射层，对齐 NovoAtlas horizontalScale 语义；HS=1 恒等）。 */
    private double toWu(double block) {
        double hs = generator.params().horizontalScale();
        return (hs > 0.01 && hs != 1.0) ? block / hs : block;
    }

    // === 内部 ===

    /** 记录实际生成，与含缓存命中的 chunk.request 区分；既有内部 WGP 分段保留。 */
    private Cell[] generateChunk(int cx, int cz) {
        HydrologyMetrics.add("chunk.generate", 1L);
        var scope = HydrologyMetrics.begin("hydro.chunk.generate", cx, cz);
        try {
            return generateChunkBody(cx, cz);
        } catch (RuntimeException | Error e) {
            HydrologyMetrics.add("chunk.generate.failed", 1L);
            throw e;
        } finally {
            HydrologyMetrics.end(scope);
        }
    }

    private Cell[] generateChunkBody(int cx, int cz) {
        long ts0 = System.nanoTime();
        // ★ 2026-09-18 诊断：本线程 CPU 起点 —— 与末尾配合算"停顿"（墙钟 − 本线程CPU），
        //   用于区分「真在算 108 秒」与「根本没被调度 108 秒」（见 Stage.STALL）。
        //   诊断关闭时 threadCpuNow() 返回 0 ⇒ recordStall 静默跳过 ⇒ 零开销。
        long cpu0 = com.geogenesis.diagnostics.WorldGenProfiler.threadCpuNow();
        Cell[] cells = new Cell[16 * 16];
        // toWu 与 HydrologyChunkSampling 在有效 hs 下使用同一除法；侵蚀会就地改写 Cell。
        double hs = generator.params().horizontalScale();
        double[] originalHeights = riversEnabled && hs > 0.01 ? new double[cells.length] : null;
        int baseX = cx << CHUNK_SHIFT;
        int baseZ = cz << CHUNK_SHIFT;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                // 2026-08-10 wu 化：块坐标 → wu（÷horizontalScale）交给引擎
                cells[lx * 16 + lz] = generator.sample(
                    toWu(baseX + lx), toWu(baseZ + lz));
                if (originalHeights != null) originalHeights[lx * 16 + lz] = cells[lx * 16 + lz].height;
            }
        }
        long ts1 = System.nanoTime();

        // 水文 + 侵蚀 tile 管线（wu 坐标定位 tile；extractFromTile 内部按块→wu 插值读取）
        generator.extractFromTile(cells, cx, cz);
        long ts2 = System.nanoTime();

        // ★ 水文河谷雕刻回写 cell.height：预览/群系采样与游戏落块看到同一条河
        //   （旧 RTF 河网已下线，雕刻改由水文模型统一提供）。
        if (riversEnabled) {
            applyHydrologyValley(cells, cx, cz, originalHeights);
        }
        long ts3 = System.nanoTime();

        // ★ 2026-09-18 诊断：停顿 = 墙钟 − 本线程 CPU（≥1ms 才记）。
        //   结果≈0 ⇒ 线程全程占 CPU（在算）；结果≈墙钟 ⇒ 基本没被调度（GC/换页/调度）。
        long cpu1 = com.geogenesis.diagnostics.WorldGenProfiler.threadCpuNow();
        if (cpu0 != 0L && cpu1 != 0L) {
            com.geogenesis.diagnostics.WorldGenProfiler.recordStall(ts3 - ts0, cpu1 - cpu0);
        }

        // ★ 2026-09-18 全流程诊断：无条件记账（不再受 50ms 阈值门控 ⇒ 可统计分布）
        //   关闭时零开销（WorldGenProfiler.begin/record 内部只做一次 volatile 读）
        com.geogenesis.diagnostics.WorldGenProfiler.record(
                com.geogenesis.diagnostics.WorldGenProfiler.Stage.SAMPLE, ts1 - ts0);
        com.geogenesis.diagnostics.WorldGenProfiler.record(
                com.geogenesis.diagnostics.WorldGenProfiler.Stage.EXTRACT, ts2 - ts1);
        com.geogenesis.diagnostics.WorldGenProfiler.record(
                com.geogenesis.diagnostics.WorldGenProfiler.Stage.HYDRO, ts3 - ts2);
        // ★ 说明：此处【不再】重复记 SAMPLE/EXTRACT/HYDRO 之外的阶段——
        //   PLACE / DECORATE / CARVE / ENSURE 由 GeoGenesisGenerator 侧记账
        //   （它们发生在 getChunkCells 之外）。

        // ★ 2026-09-14 性能诊断（用户"比几小时前慢"）：分段定位
        //   sample=地形采样 / extract=侵蚀tile提取(可能触发冷生成) / hydro=水文雕刻
        if ((ts3 - ts0) > 50_000_000L) {
            // ★ 2026-09-16：由 System.out.printf 改为 LOGGER —— 原先只打到 stdout，
            //   进不了 latest.log（dev 环境下 stdout 不落盘）⇒ 实机性能问题无法定位。
            //   改为日志后与既有的 [PERF] fillFromNoise 同源，可直接从 latest.log 读分段。
            //   （纯日志改动，零行为变更。）
            LOGGER.info("[PERF-TERRAIN] chunk({},{}): sample={}ms extract={}ms hydro={}ms total={}ms",
                    cx, cz, (ts1 - ts0) / 1000000, (ts2 - ts1) / 1000000,
                    (ts3 - ts2) / 1000000, (ts3 - ts0) / 1000000);
        }
        return cells;
    }

    /**
     * 水文雕刻回写：把 {@link HydrologyChunkEngine} 的雕刻计划写回 cell（高度/河型/
     * 水面/唇口/湖泊标记）。预览与游戏共用本实现（fillFromNoise 的 hydrology 分支
     * 也走 getChunkCells → 这里），保证预览 = 游戏。
     *
     * <p>高度采用<b>施加雕刻量</b>而非直接取 carvedGroundY：本方法的 cell 已过侵蚀 tile
     * （extractFromTile），而雕刻计划基于无侵蚀原始地形计算（管线顺序：河流在前、
     * 侵蚀在后），直接覆盖会丢失侵蚀细节；减去雕刻量（original−carved，恒 ≥0）
     * 可在保留侵蚀的同时刻出同一条河谷。</p>
     *
     * <p>★ 侵蚀交互原则（2026-09-09 方案 A 终版，取代 2026-09-08 的"河床全量跟随侵蚀"）：</p>
     * <ol>
     * <li><b>河床让位于河道（RTF 式软让步）</b>：河床 = carved + delta × mask，
     *     mask = {@link com.geogenesis.worldgen.hydrology.HydrologyBlockCarvedColumn#erosionMask()}
     *     ——河心（dist≤width）→ 0，谷外（dist≥valley）→ 1，[width, valley] 间 smoothstep。
     *     <b>根治图1 阶梯 / 图2 干滩</b>：旧版让河床全量跟随侵蚀 delta，但水面是"无侵蚀
     *     地形"上算出的计划单调剖面——二者恰好相差一个高频 delta 场，于是出现侵蚀刻画的
     *     非单调阶梯（图1）与侵蚀沉积顶穿水面的干沙洲（图2，还复活了 2026-09-06 已修的
     *     "floor 追平 → 零高水柱"）。河心 mask→0 后河床严格 = 计划 carved，与计划水面
     *     <b>同源自洽</b>，carver 的纵剖面单调与"至少 1 整块水柱"保证全部重新成立。
     *     用平滑过渡而非二值屏蔽，避免重蹈"均匀钳幅 ±0.5 → 岸坡 9.5 格垂直断面墙"
     *     的历史旧坑（这正是 FreeTerraForged 用软 riverMask 而非硬屏蔽的原因）。</li>
     * <li><b>水面保持雕刻计划水位</b>（不加 delta）：计划水面已过单调化/岸线 cap，
     *     保持它 → 河面平滑；且现在河床已回归计划 carved，二者不再脱节。</li>
     * <li><b>无钳幅</b>（2026-09-09 终修）：delta = rawDelta·mask，谷外缘（mask→1）恒等于
     *     隔壁原侵蚀地形，垂直墙在构造上不可能出现（旧 0.5 钳幅为历史残留，已删）。</li>
     * </ol>
     */
    /**
     * S2.5b：水文列 → 共享 SurfaceTile 的水面/类型/掩膜。
     * 只读已完成的 tile，不触发生成；多个 block 列落到同一 wu 格时取更深水面与更强类型。
     */
    private void writeSurfaceWater(Iterable<HydrologyBlockCarvedColumn> columns, double seaLevel) {
        var runtime = generator.processRuntime();
        if (runtime == null) return;
        double hs = runtime.context().definition().terrain().horizontalScale();
        for (HydrologyBlockCarvedColumn column : columns) {
            int wx = (int) Math.floor(column.blockX() / hs);
            int wz = (int) Math.floor(column.blockZ() / hs);
            SurfaceTile surface = runtime.surfaceTileIfCached(wx, wz);
            if (surface != null) writeColumn(surface, column, seaLevel, hs);
        }
    }

    /** 单列写回（纯映射，可用合成列做快速夹具；不触碰生产 tile 生成）。 */
    static void writeColumn(SurfaceTile surface, HydrologyBlockCarvedColumn column,
                            double seaLevel, double hs) {
        int wx = (int) Math.floor(column.blockX() / hs);
        int wz = (int) Math.floor(column.blockZ() / hs);
        boolean sea = column.originalGroundY() <= seaLevel;
        boolean lake = column.lakePlan();
        // 沉积加积后水面到床面的深度要减掉沉积厚度（否则共享状态高估水深）
        double depth = Math.max(0.0, column.waterSurfaceY() - column.carvedGroundY()
                - sedimentThickness(column, seaLevel));
        boolean river = !lake && column.fillWater() && depth > 0.0;
        byte kind = sea ? SurfaceTile.WATER_SEA
                : lake ? SurfaceTile.WATER_LAKE
                : river ? SurfaceTile.WATER_RIVER : SurfaceTile.WATER_NONE;
        if (kind == SurfaceTile.WATER_NONE) return;
        if (depth > surface.waterDepth(wx, wz)) {
            surface.setWaterDepth(wx, wz, depth);
        }
        surface.setWaterSurfaceY(wx, wz, sea ? seaLevel : column.waterSurfaceY());
        if (priority(kind) >= priority(surface.waterKind(wx, wz))) {
            surface.setWaterKind(wx, wz, kind);
        }
        if (sea) surface.setSeaMask(wx, wz, true);
        if (lake) surface.setLakeMask(wx, wz, true);
        if (river) surface.setChannelMask(wx, wz, true);
    }

    /**
     * S2.5e：单列沉积厚度（块）。湖按水深 35%、上限 0.6；河按水深 20%、上限 0.3；
     * 海列与浅水（≤0.5 块）不沉积。开关在 {@link #sedimentThicknessRaw} 外。
     */
    static double sedimentThickness(HydrologyBlockCarvedColumn c, double seaLevel) {
        if (!ProcessContext.basinSedimentDefault()) return 0.0;
        return sedimentThicknessRaw(c, seaLevel);
    }

    /** 纯几何厚度（与开关无关；夹具直接测这一层）。 */
    static double sedimentThicknessRaw(HydrologyBlockCarvedColumn c, double seaLevel) {
        if (c.originalGroundY() <= seaLevel) return 0.0;      // 海列：海洋沉积另做
        if (!c.fillWater()) return 0.0;
        double depth = c.waterSurfaceY() - c.carvedGroundY();
        if (depth <= 0.5) return 0.0;
        return c.lakePlan() ? Math.min(0.6, 0.35 * depth) : Math.min(0.3, 0.2 * depth);
    }

    /**
     * S2.5e：沉积物写入床面 —— 加积改床高（至少留 ~1 块水柱），材料按厚度加权并入：
     * 湖 = 粉砂/黏土，河 = 沙/砾。夹具可直测（合成列 + 合成 Cell）。
     */
    static void depositSediment(Cell[] cells, Iterable<HydrologyBlockCarvedColumn> columns,
                                double seaLevel) {
        for (HydrologyBlockCarvedColumn column : columns) {
            // 调用方已按开关门控（applyHydrologyValley）；这里用纯几何层，夹具可直测。
            double sed = sedimentThicknessRaw(column, seaLevel);
            if (sed <= 0.0) continue;
            Cell cell = cells[Math.floorMod(column.blockX(), 16) * 16
                    + Math.floorMod(column.blockZ(), 16)];
            double maxBed = column.waterSurfaceY() - 0.75;   // 至少留 ~1 块水柱
            if (cell.height >= maxBed) continue;
            cell.height = Math.min(maxBed, cell.height + sed);
            cell.material = sedimentMaterial(cell.material, sed, column.lakePlan());
        }
    }

    /** 沉积物并入床面材料（按厚度加权）：湖=粉砂/黏土，河=沙/砾。夹具可直测。 */
    static SurfaceMaterial sedimentMaterial(SurfaceMaterial m, double t, boolean lake) {
        double base = m == null ? 0.0 : m.regolithBlocks();
        double total = base + t;
        double sand = lake ? 0.05 : 0.55, silt = lake ? 0.45 : 0.05;
        double clay = lake ? 0.50 : 0.0, gravel = lake ? 0.0 : 0.40;
        double b0 = m == null ? 0.0 : m.sand() * base;
        double b1 = m == null ? 0.0 : m.silt() * base;
        double b2 = m == null ? 0.0 : m.clay() * base;
        double b3 = m == null ? 0.0 : m.gravel() * base;
        return new SurfaceMaterial(total,
                (b0 + sand * t) / total, (b1 + silt * t) / total,
                (b2 + clay * t) / total, (b3 + gravel * t) / total,
                m == null ? 0.0 : m.solutePotential());
    }

    private static int priority(byte kind) {
        return kind == SurfaceTile.WATER_SEA ? 3
                : kind == SurfaceTile.WATER_LAKE ? 2
                : kind == SurfaceTile.WATER_RIVER ? 1 : 0;
    }

    /**
     * 湿地浅水（★ 2026-12-23）：B 场 {@code cell.wetland} 达阈值的内陆低地列，
     * 下挖 1~2 格并写入 riverType/riverSurfaceY，复用现有落块水柱管线形成浅水塘。
     * 原版沼泽的水面特征（睡莲/海草/甘蔗）因此有真实水面可落；
     * 不触湖/河/海列，不改 B 高度资产（只在完整管线、且 riversEnabled 时执行）。
     */
    private void applyWetlandWater(Cell[] cells) {
        double sea = generator.seaLevel();
        for (Cell cell : cells) {
            if (cell == null || cell.wetland < 0.45) continue;
            if (cell.isLake || cell.riverType != 0 || cell.terrainType == null
                    || cell.terrainType.isWater() || cell.height <= sea + 1.0) continue;
            int topY = (int) Math.floor(cell.height);
            double surface = topY + 0.9;
            int depth = cell.wetland >= 0.75 ? 2 : 1;
            double newGround = topY - depth + 0.5;
            if (newGround <= sea + 0.2) continue;
            cell.height = newGround;
            cell.riverType = 1;
            cell.riverSurfaceY = surface;
            cell.riverLipY = surface;
        }
    }

    private void applyHydrologyValley(Cell[] cells, int cx, int cz, double[] originalHeights) {
        // ★ 2026-09-19 诊断：水文雕刻子项 ① —— 计算（河网 region 懒建 / FlowField / 雕刻计划）
        long hy0 = com.geogenesis.diagnostics.WorldGenProfiler.begin();
        var columns = hydrologyColumnCache != null ? hydrologyColumnCache.load(cx, cz) : null;
        if (columns == null) {
            columns = originalHeights != null
                    ? hydrologyExperiment.calculateColumns(cx, cz, originalHeights)
                    : hydrologyExperiment.calculate(cx, cz).carvedColumns();
            if (hydrologyColumnCache != null) hydrologyColumnCache.save(cx, cz, columns);
        }
        com.geogenesis.diagnostics.WorldGenProfiler.end(
                com.geogenesis.diagnostics.WorldGenProfiler.Stage.HYCALC, hy0);
        double seaLevel = generator.seaLevel();

        // 河流绿洲输入：到最近河线的距离（与快速路径 fillRiverDistance 同一条件 → 预览 = 游戏）
        // ★ 2026-09-19 诊断：水文雕刻子项 ② —— 逐格河距（仅沙漠格；可触发河网 region 构建）
        long hy1 = com.geogenesis.diagnostics.WorldGenProfiler.begin();
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                fillRiverDistance(cells[lx * 16 + lz], toWu(cx * 16 + lx), toWu(cz * 16 + lz));
            }
        }
        com.geogenesis.diagnostics.WorldGenProfiler.end(
                com.geogenesis.diagnostics.WorldGenProfiler.Stage.HYDIST, hy1);
        for (HydrologyBlockCarvedColumn column : columns) {
            int lx = Math.floorMod(column.blockX(), 16);
            int lz = Math.floorMod(column.blockZ(), 16);
            Cell cell = cells[lx * 16 + lz];
            // 普通湖列不雕刻；authority-only候选的lake-owned mouth保留原臂河槽下切量。
            // 本 cell.height 已是侵蚀后地面，先施加该量，再共用权威湖面的放水保护。
            // ★ 普通湖列（2026-09-09 B1）：只判水：
            //   cell.height < spill − 0.5 → 出水。湖岸 = 侵蚀后地形与 spill 的等高线。
            //   侵蚀切深盆底 → 淹更多；侵蚀淤积垫高 → 湖岸内缩/该格变滩（物理正确）。
            //   这是湖"吃侵蚀后地形"的真正落点（carver 的 original 是无侵蚀基线，判不得）。
            // ★ 2026-10-20：model 链湖列恒 lakeNode=null ⇒ 逃逸重算永久短路，
            //   湖水位 = model 链发布的盆单平面（WorldLakeSurface / WorldBasinRouting）。
            if (column.lakePlan()) {
                cell.height -= Math.max(0.0, column.erosion());
                double spill = column.waterSurfaceY();
                // ★ 湖岸出水判据与【方块放置】对齐（2026-10-25）
                //
                // 【缺陷】原判据 `height < spill - 0.5` 要求水柱≥半格，而 MC 放水只要
                //   (floor(height), floor(spill)] 非空。两者之间的岸格被判为干 ⇒
                //   provider 认定的湖格在图上不出水，湖岸留下 1~21 块宽的干圈；
                //   河流的湿线止于圈外 ⇒ 表现为「河没接到湖」与「孤立河」。
                //
                // 【修法】湖域判据放宽为「水面 >= 地面」；能否放下水块交给下方
                //   既有「水柱保护」保证（它把地面压到 floor(spill)−1e-9 以下）。
                //
                // ★★ 2026-10-25 二次修正【湖缘缺一块】★★
                //   【缺陷】上一版写 `height < spill - 1e-9`（严格小于）。但 provider 发布的
                //     湖面水常【恰好等于】该列侵蚀后地面（实测 (-344,-472) cellH=surf=170.2109，
                //     (-340,-468) cellH=surf=174.6871，(-342,-470) 亦相等）⇒ 严格小于不成立
                //     ⇒ flooded=false ⇒ 水柱保护不触发、地面不压低 ⇒ fill 判据 `surface > height`
                //     亦不成立 ⇒ 该列被 provider 标为 lakePlan 却不出水 ⇒ 图上湖缘平白缺一块。
                //   【修法】把「恰好等于水面」也算进湖域（`<= spill + 1e-9`）。这不新增湖域：
                //     lakePlan 已由 provider 按盆身份裁定，这里只决定「是否压低地面以放下水块」。
                //   【安全】仍受下方保护约束：只有 floor 相同才压低，且压到 spill−0.75，
                //     不会把岸抬高、也不会漫过 sill（level 本身已 < sill）。
                boolean flooded = cell.height <= spill + 1e-9;
                // 湖不挖地；水柱保护：落块水放 (floor(height), floor(spill)]，若
                // floor 相同则无水块 → 只在必需时把地面压到 floor(spill)-1 以下（<1 格）
                if (flooded && cell.height >= Math.floor(spill) - 1e-9) {
                    cell.height = Math.min(spill - 0.75, Math.floor(spill) - 1e-9);
                }
                cell.riverType = (byte) (flooded ? 1 : 0);
                cell.riverSurfaceY = spill;
                cell.riverLipY = spill;
                cell.isLake = flooded && spill >= seaLevel;
                cell.lakeMask = cell.isLake;
                continue;
            }
            double rawDelta = cell.height - column.originalGroundY(); // 本列侵蚀增量（全量）
            // ★ 方案 A：河心 mask→0（河床不吃侵蚀，回归计划 carved），谷外→1（全量侵蚀）
            // ★ 2026-12-16：开关 erosionYieldToRiver 已删除（假旋钮）。model 链恒发布
            //   mask=1.0，两支原本恒等；保留直接读列值，语义与"开关=true"逐位相同。
            double mask = column.erosionMask();
            // ★ 2026-09-09 终修：去掉 0.5 沉积钳幅（历史残留，用户实测截图"岸坡过渡
            //   结束边缘的垂直断面"）：min(rawDelta·mask, 0.5) 会在谷外缘（mask→1）把
            //   本应全额补回的侵蚀截成 +0.5，而隔壁未命中列吃全额 rawDelta →
            //   两者差 (rawDelta−0.5)，山地沉积 rawDelta 可达 +5 格 = 一堵贯穿山体的墙。
            //   河心 mask→0 已天然保护水面（不存在"顶破计划水面"），钳幅纯属副作用。
            //   去掉后：谷外缘 delta=rawDelta ⇒ 高度 = carved + rawDelta = original + rawDelta
            //   （carved→original）⇒ 数学恒等于隔壁"原侵蚀地形"，墙在构造上不可能出现。
            double delta = rawDelta * mask;
            // ★★★ 2026-10【铁律：只下挖，placed ≤ eroded】—— 修"河道比原地形高" ★★★
            //
            //   【用户铁律】placed = eroded − cut 且 cut ≥ 0 ⇒ placed 恒 ≤ eroded。
            //   即：河流只能【切】在原地形上，任何情况下都不得高于它。
            //
            //   【被修的缺陷（RiverReliefProbe 实测，用户坐标）】
            //   展开上式：placed = original − erosion + rawDelta × mask
            //     · mask=1（河外）：placed = eroded − erosion ⟹ 合法 ✓
            //     · mask=0（河心）：placed = original − erosion
            //       ← 这是【无侵蚀基准】的高度，与 eroded 无关！
            //   实测侵蚀增量 rawDelta 达 −26 ~ −34 块 ⇒
            //     original − erosion 常常【高于】eroded ⇒ cut < 0（负下切）
            //   ⇒ 河床被【抬高】到侵蚀后地形之上 ⇒ 实机"高架水渠 + 两侧砂土岸"。
            //   实测（seed 9139912035078620160 @ (-313,-165)±48）：
            //     河床高于两岸 >0.5 块 = 35 列（7.9%），最大凸起 14.26 块。
            //
            //   【修法】下切量钳制为非负 ⇒ 数学上保证 placed ≤ eroded（铁律恒成立）。
            //   语义：河心处若「计划 carved 已高于侵蚀后地形」，就不再抬（保持原地形），
            //         宁可该列不出水，也不造凸起河道（用户明确判此为 bug）。
            //   回退：RIVER_CUT_NONNEGATIVE = false。
            double cut = column.erosion() + (rawDelta - delta);
            if (RIVER_CUT_NONNEGATIVE && cut < 0.0) cut = 0.0;
            cell.height -= cut;                                       // = eroded − cut ≤ eroded
            cell.riverType = (byte) (column.fillWater() ? 1 : 0);
            cell.riverSurfaceY = column.waterSurfaceY();               // 计划水位（不跟 delta）
            cell.riverLipY = column.lipSurfaceY();
            // ★ 2026-10【isLake 必须用"是否湖域"，不是"水位是否高于海平面"】——
            //   旧判据只问水位 ≥ 海平面 ⇒ 每条河都被误判为湖（WaterViewProbe 实测）。
            //   2026-10-20：lakeNode 随 legacy 链退役 ⇒ 判据化简为 lakePlan。
            cell.isLake = column.fillWater() && column.waterSurfaceY() >= seaLevel
                    && column.lakePlan();
            cell.lakeMask = cell.isLake;
        }
        // S2.5e 盆地沉积（实验臂）：湖底/河床加积 —— 沉积物同时改床高与材料。
        if (ProcessContext.basinSedimentDefault()) {
            depositSediment(cells, columns, seaLevel);
        }
        // S2.5b：把同一份水文结果写回共享 SurfaceTile（仅 -Dgeogenesis.surfaceTile=true 时非空）。
        writeSurfaceWater(columns, seaLevel);
        // 湖岸 1 块精度精修（lakeFineFlood / LAKE_FINE_FLOOD）已删除（2026-10-20）：
        // 依赖 legacy RiverLineRegion.LakeNode，且 P2-2 实锤"掩码外灌水"后恒关。
        if (curve.profile().naturalSurfaceBounds()) {
            for (Cell cell : cells) {
                cell.height = curve.clampNaturalSurface(cell.height);
                cell.riverSurfaceY = curve.clampNaturalSurface(cell.riverSurfaceY);
                cell.riverLipY = curve.clampNaturalSurface(cell.riverLipY);
            }
        }
        applyWetlandWater(cells);
        writeWetlandSurface(cells, cx, cz);
        // ★ 2026-12-17：把水文雕刻+沉积后的最终地面回写 SurfaceTile，
        //   否则地表视觉分类器读到的仍是雕刻前 groundY/groundE（河谷两岸坡度/雪线错判）。
        writeSurfaceGround(cells, cx, cz);
    }

    /** 湿地浅水面同步到共享 {@link SurfaceTile}（与 writeSurfaceGround 同一首方块/owner 规则）。 */
    private void writeWetlandSurface(Cell[] cells, int cx, int cz) {
        var runtime = generator.processRuntime();
        if (runtime == null) return;
        double hs = runtime.context().definition().terrain().horizontalScale();
        if (!(hs > 0.0)) return;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                Cell cell = cells[lx * 16 + lz];
                if (cell == null || cell.riverType == 0 || cell.wetland < 0.45) continue;
                int bx = cx * 16 + lx, bz = cz * 16 + lz;
                int wuX = (int) Math.floor(bx / hs);
                int wuZ = (int) Math.floor(bz / hs);
                if (bx != (int) Math.ceil(wuX * hs) || bz != (int) Math.ceil(wuZ * hs)) continue;
                SurfaceTile surface = runtime.surfaceTileIfCached(wuX, wuZ);
                if (surface == null) continue;
                double depth = cell.riverSurfaceY - cell.height;
                if (depth <= 0.0) continue;
                if (depth > surface.waterDepth(wuX, wuZ)) {
                    surface.setWaterDepth(wuX, wuZ, depth);
                }
                surface.setWaterSurfaceY(wuX, wuZ, cell.riverSurfaceY);
                surface.setWaterKind(wuX, wuZ, SurfaceTile.WATER_LAKE);
            }
        }
    }

    /**
     * 把本 chunk 最终的 {@code Cell.height/e} 写回共享 {@code SurfaceTile}。
     *
     * <p>每个 wu 格只由落在该格起点的方块列写入（{@code bx=ceil(wuX*hs)}）——
     * 与 {@link #writeSurfaceWater} 的 wu 映射同源，且在 hs 非整除 16 时也保证
     * 跨 chunk 写入位置确定、不随 chunk 生成顺序漂移。只读已完成 tile，不触发构建。</p>
     */
    private void writeSurfaceGround(Cell[] cells, int cx, int cz) {
        var runtime = generator.processRuntime();
        if (runtime == null) return;
        double hs = runtime.context().definition().terrain().horizontalScale();
        if (!(hs > 0.0)) return;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int bx = cx * 16 + lx, bz = cz * 16 + lz;
                int wuX = (int) Math.floor(bx / hs);
                int wuZ = (int) Math.floor(bz / hs);
                // 只由本 wu 格的首方块写入（hs 为整数时恰为格原点）
                if (bx != (int) Math.ceil(wuX * hs) || bz != (int) Math.ceil(wuZ * hs)) continue;
                SurfaceTile surface = runtime.surfaceTileIfCached(wuX, wuZ);
                if (surface == null) continue;
                double y = cells[lx * 16 + lz].height;
                if (!Double.isFinite(y)) continue;
                surface.setGroundY(wuX, wuZ, y);
                surface.setGroundE(wuX, wuZ, curve.eFromHeightF(y));
            }
        }
    }

    /**
     * 访问序（<b>真 LRU</b>）有界 Map —— 超容量即淘汰【最久未访问】条目（O(1)）。
     *
     * <p>★ 2026-09-11 P0-3：取代原「超限任意删 1/8」。原实现的问题不是"删太多"，
     * 而是<b>删错对象</b>——ConcurrentHashMap 无访问序，删掉的可能是刚生成的热点。</p>
     */
    private static final class LruMap<K, V> extends LinkedHashMap<K, V> {
        private static final long serialVersionUID = 1L;
        private final int maxSize;
        private final CacheStats stats;

        LruMap(int maxSize, CacheStats stats) {
            super(Math.max(16, maxSize + 1), 0.75f, true);   // accessOrder = true
            this.maxSize = maxSize;
            this.stats = stats;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            if (size() <= maxSize) return false;
            stats.evicted();
            return true;
        }
    }

    private static int chunkCoord(double world) {
        return (int) Math.floor(world / 16.0);
    }

    private static int localCoord(double world) {
        int v = (int) Math.floor(world) & 15;
        return v < 0 ? v + 16 : v;
    }

    private static long pack(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }
}
