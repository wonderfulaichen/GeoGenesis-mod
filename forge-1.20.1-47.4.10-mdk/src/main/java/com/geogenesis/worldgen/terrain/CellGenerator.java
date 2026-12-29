package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 单格地形装配中枢 —— 纯 e 场门面（现行链，2026-11-21 三层架构）。
 *
 * <p>生产链：{@code BaseWorldSampler}（唯一采样核心）→ {@code MorphCellAdapter} → {@code Cell}。
 * B/P 分离：B = 侵蚀前地形；P = {@code ProcessRuntime} 侵蚀 tile 增量（{@code extractFromTile}）。
 * 海陆边界由最终高度过零决定（ADR-001），不再有类型竞争/样条混合。</p>
 *
 * <p>本类负责：Cell 采样、侵蚀 tile 增量施加、共享 {@code SurfaceTile} 材料投影、
 * 水文雕刻回写。⚠ 历史类 {@code TerrainCharacterField}/{@code TypeLandShape}/
 * {@code TypeNoiseProvider}/{@code SeaBedDetail} 均已删除；不要再按旧注释找它们。</p>
 */
public final class CellGenerator {


    private final ContinentField continent;
    private final HeightCurve heightCurve;
    private final TerrainParams params;

    private final boolean morphBase;
    private final HeightProfile heightProfile;
    private final double minWorldY, maxWorldY;
    private com.geogenesis.worldgen.core.BaseWorldSampler baseWorld;

    /**
     * 侵蚀运行时（{@code worldgen.process.ProcessRuntime}）—— <b>生产唯一侵蚀实现</b>。
     *
     * <p>2026-11-06 重构裁定：粒子侵蚀内核（{@code worldgen.erosion.ErosionEngine}）
     * 保持不变，但<b>调度与 tile 组织</b>统一由 ProcessRuntime 承载；
     * 旧 {@code CellGenerator} tile 管线与骨架条纹滤镜（RidgeValleyErosion）
     * 已从生产路径移除，不再有第二条分支。</p>
     *
     * <p>因此本字段恒为 {@code processRuntime != null}（在 {@link #seed(long)} 中创建）。
     * 保留方法 {@link #processErosionEnabled()} 只为诊断/断言可读性，不构成开关。</p>
     */
    private com.geogenesis.worldgen.process.ProcessRuntime processRuntime;
    private com.geogenesis.worldgen.process.ProcessContext processContext;
    private static final Logger LOGGER = LogManager.getLogger("geogenesis");

    /** P1 is selected by the world's persisted algorithm, not by the erosion/river TOML flags. */
    public CellGenerator(TerrainParams p, double minWorldY, double maxWorldY, boolean morphBase) {
        this(p, HeightProfile.range((int) minWorldY, (int) maxWorldY, p.seaLevel()), morphBase);
    }

    public CellGenerator(TerrainParams p, HeightProfile heightProfile, boolean morphBase) {
        this.morphBase = morphBase;
        this.heightProfile = heightProfile;
        // ★ 2026-11-06【无开关】物理粒子侵蚀是唯一实现。
        //   morphBase=false（旧 B）仍走老地形；但侵蚀本身不再有第二条调度路径。
        this.minWorldY = heightProfile.worldMinY();
        this.maxWorldY = heightProfile.worldMaxY();
        this.continent = new ContinentField(p);
        this.heightCurve = new HeightCurve(p, heightProfile);
        this.params = p;

    }

    /**
     * 建立物理侵蚀运行时 —— <b>生产唯一侵蚀实现</b>，无条件创建。
     *
     * <p>上下文在此冻结：定义 = 当前 TerrainParams/B 设置 + 粒子参数快照 + 海平面。
     * 种子变化时重建，与 {@link #seed(long)} 的其它子系统同步。</p>
     *
     * <p><b>2026-11-06：{@code erosionEnabled} 接通</b>。此前该键只被配置屏/预览面板读写，
     * 生产路径完全不读 ⇒ 关掉「液滴粒子侵蚀」毫无效果（配置键守卫点名项的 P0-A）。
     * 现在关闭时走 {@link com.geogenesis.worldgen.process.ProcessContext.Mode#OFF}：
     * {@code eP == eB}、零 tile 构建，整个 P 层退化为纯 B 地形。</p>
     *
     * <p>预算由 {@code ComputeBudget.processWorkers()} 统一：默认
     * {@code max(2,min(4,cores/2-1))}，队列 512、完成槽 1024；{@code -Dgeogenesis.processWorkers=N} 可覆盖。
     * tile 是纯函数 ⇒ 预算只影响时序，不进语义身份。</p>
     */
    private void initProcessErosion(long worldSeed) {
        com.geogenesis.config.PerformanceSettings.sync();
        if (processRuntime != null) processRuntime.close();
        var snap = com.geogenesis.config.ParticleErosionConfigAdapter.snapshot();
        // strength / hardness 来自 Forge 配置（不在 TerrainParams 上），读失败走默认值。
        var cfg = com.geogenesis.config.GeoGenesisConfig.INSTANCE;
        double strength = 1.0;
        boolean erosionOn = true;
        if (cfg != null) {
            try { erosionOn = cfg.erosionEnabled.get(); } catch (IllegalStateException ignored) { }
            try { strength = cfg.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        }
        var mode = com.geogenesis.worldgen.process.ProcessContext.modeFor(erosionOn);
        var def = new com.geogenesis.worldgen.process.ProcessContext.Definition(
                worldSeed, "morphBase+processRuntime", params,
                com.geogenesis.config.BaseWorldConfigAdapter.snapshot(),
                (int) minWorldY, (int) maxWorldY,
                mode, snap, (float) strength,
                true, "geogenesis-common.toml", heightProfile);
        processContext = new com.geogenesis.worldgen.process.ProcessContext(def, baseWorld);
        // ★ 2026-11-06：队列 64 → 512。原 64 在实机里长期打满（一次会话 269,508 次拒绝），
        //   使 processErosionDeltaE 静默按"未侵蚀"兜底。现在拒绝会内联执行（不再丢格），
        //   加大队列是为了让内联成为罕见的兜底而非常态。
        processRuntime = new com.geogenesis.worldgen.process.ProcessRuntime(
                processContext, new com.geogenesis.worldgen.process.ProcessRuntime.Budget(
                        processWorkers(), 512, 1024));
        LOGGER.info("[PROCESS] 物理侵蚀运行时就绪 mode={}（erosionEnabled={}）identity 前缀={}",
                mode, erosionOn,
                processContext.identity().substring(0, Math.min(80, processContext.identity().length())));
    }

    /**
     * 侵蚀 tile 构建线程数（纯时序，不改变产出、不进 identity）。
     *
     * <p>★ 2026-12-14 实测：并发超过收益拐点后总 CPU 反而暴涨。同一 768² 区域
     * 324 tiles：8 worker = 93s CPU / 35.8s 墙钟；16 worker = 156s CPU / 20.7s 墙钟
     * （墙钟只快 1.73×，CPU 多 68%）。多出的核心主要在抢内存带宽/SMT，不是有效计算。
     * 因此默认上限取 8 并保留 2 个核；低端机至少 2。worker 线程同时设低优先级
     * （见 {@code ProcessRuntime}），让前台程序能抢到 CPU。</p>
     *
     * <p>{@code -Dgeogenesis.processWorkers=N} 可覆盖，便于 A/B 计时。</p>
     */
    private static int processWorkers() {
        return com.geogenesis.worldgen.process.ComputeBudget.processWorkers();
    }

    /**
     * 新 P 层提供的侵蚀增量（e 单位，含 tile 边界 blend）。
     *
     * <p>与旧路径的关键差异：新 P 的 delta 定义在 <b>B 的真实高度</b>上
     * （2026-12-23 起不再有 {@code max(eB,-0.05)} 海床钳制；入海衰减由
     * {@code ErosionEngine} 连续完成），且 tile 为 48wu owner + 40wu halo。
     * 这里取 {@code exactP} 的 e 增量，由 {@link #applyProcessDelta} 施加到 cell。
     */
    private double processErosionDeltaE(double wuX, double wuZ) {
        return processDeltaOf(processSample(wuX, wuZ));
    }

    /** 精确 P 结果（含 main owner SurfaceTile）；失败时返回 null（本格按未侵蚀兜底）。 */
    private com.geogenesis.worldgen.process.ProcessRuntime.Sample processSample(double wuX, double wuZ) {
        if (processRuntime == null) return null;
        try {
            return processRuntime.exactP(wuX, wuZ);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.ExecutionException e) {
            LOGGER.warn("[PROCESS] exactP 失败于 ({},{})，本格不施加增量：{}", wuX, wuZ,
                    e.getCause() == null ? e.toString() : e.getCause().toString());
            return null;
        }
    }

    private static double processDeltaOf(com.geogenesis.worldgen.process.ProcessRuntime.Sample s) {
        if (s == null) return 0.0;
        return s.yP() == 0.0 && s.base().yB() == 0.0 ? 0.0 : s.deltaE();
    }

    /** 释放新 P 层执行器（world 关闭 / 重建时调用）。幂等。 */
    public void closeProcessErosion() {
        if (processRuntime != null) {
            processRuntime.close();
            processRuntime = null;
            processContext = null;
        }
    }

    public boolean processErosionEnabled() { return processRuntime != null; }

    public HeightProfile heightProfile() { return heightProfile; }

    /** 新 P 层运行时；model 侧据此绑定同一份 B/P。 */
    public com.geogenesis.worldgen.process.ProcessRuntime processRuntime() { return processRuntime; }

    /**
     * 风场查询（wu 坐标）：预览/悬停读取生产 {@code PrecipField#windAt}，
     * 与侵蚀 {@code ProcessContext} 同源。baseWorld 未播种时返回零风。
     */
    public com.geogenesis.worldgen.climate.WindField.Wind windAt(double wuX, double wuZ) {
        if (baseWorld == null) return new com.geogenesis.worldgen.climate.WindField.Wind(0.0, 0.0, 0.0);
        return baseWorld.windAt(wuX, wuZ);
    }

    /** 一次性播种所有噪声节点 */
    public void seed(long worldSeed) {
        baseWorld = new com.geogenesis.worldgen.core.BaseWorldSampler(
                worldSeed, params, heightProfile,
                com.geogenesis.config.BaseWorldConfigAdapter.snapshot());
        initProcessErosion(worldSeed);
        continent.seed(worldSeed);
    }

    /** 世界高度下界 */
    public double minY() { return heightCurve.heightFromE(-1.0); }

    /** 世界高度上界 */
    public double maxY() { return heightCurve.heightFromE(1.0); }

    /** 海平面 Y */
    public double seaLevel() {
        return heightCurve.seaLevelY();
    }

    /** TerrainParams 访问器（门面做块→wu 换算需要）。 */
    public TerrainParams params() { return params; }

    /**
     * 采样单格地形场（不含气候与分类）。供 {@link #sample} 与 {@link #terrainE}/{@link #landE} 复用。
     * 返回已设置 e/eLand/eOcean/blendCont/typeWeights/height/shape 的 Cell。
     *
     * <p><b>2026-08-10 wu 化（尺度解耦）</b>：坐标语义 = <b>wu（world unit）</b>，不再感知 MC 块。
     * 块→wu 换算只在 MC 门面 {@code GeoGenesisTerrain}（/horizontalScale）。噪声频率常量
     * 数值不变（语义块→wu），HS=1 时与旧实现逐位等价。</p>
     */
    public boolean usesMorphBase() { return morphBase; }

    /**
     * 采样单格完整数据 —— <b>唯一实现</b>：morph P1 元数据。
     *
     * <p>坐标语义 = wu（2026-08-10 wu 化）。</p>
     *
     * <p>★ 2026-11-07：legacy 链（{@code morphBase=false}）已整体删除。原方法内那段
     * 双轨气候 + Whittaker + 雪线 + {@code classify()} 代码<b>只对 legacy 生效</b>
     * （第一行 {@code if (morphBase) return ...} 让 morph 根本走不到），
     * 已随 {@code sampleCore} 一并移除。那些字段 morph 侧由
     * {@code MorphCellAdapter.from()} 从 {@code BaseColumn} 一次填满
     * （含 temperature / humidity / precipitation / biomeType / snowLineE / isSnow /
     * terrainType / variantTerrain / 岩层字段）。</p>
     */
    public Cell sample(double wx, double wz) {
        com.geogenesis.worldgen.core.BaseColumn base = baseWorld.sample(wx, wz);
        baseWorld.applyBiomeClimateOverlay(base, wx, wz);
        return com.geogenesis.worldgen.terrain.morph.MorphCellAdapter.from(base);
    }

    /** 排水高程（真实地表 e，含海陆混合）。河流节点场用它做下坡汇流，海洋侧 e<0 → 不接河。 */
    public double terrainE(double wx, double wz) { return baseWorld.sampleE(wx, wz); }

    /**
     * 归一化降水采样（★ 2026-09-11 Phase C）—— 供水文汇流加权使用。
     *
     * <p>走 {@link #sample}（纯噪声 + 气候，<b>不含侵蚀</b>）→ 廉价且<b>不触发侵蚀 tile</b>。
     * 水文侧按粗格点调用（见 {@code FlowField.PRECIP_COARSE}）以避免过采样。</p>
     */
    public double precipitationAt(double wx, double wz) {
        return sample(wx, wz).precipitation;
    }

    /**
     * ★ 2026-09-12 地质 Phase T1 设计备注：<b>「构造决定地形类型」（而非"构造推高地形"）</b>
     *
     * <p>⚠ 该设计的实现 {@code applyTectonicWeights} 已于 2026-11-12 删除 ——
     * 它自 Phase T6 起<b>零调用</b>，从未接进 morph 生产链。此处保留设计知识，
     * 供将来重建"构造决定整体地形"时参考：</p>
     *
     * <p>做法是按板块边界应力调制 {@code typeWeights}，让山脉/海沟/裂谷/洋脊沿
     * <b>地质边界</b>分布：</p>
     * <ul>
     *   <li><b>汇聚</b>：陆壳→提升 MOUNTAINS（造山带）；洋壳→提升 DEEP_OCEAN（俯冲海沟）</li>
     *   <li><b>离散</b>：陆壳→提升 BASIN（裂谷）；洋壳→提升 OCEAN（洋中脊，浅于深海）</li>
     *   <li><b>走滑 / 内部</b>：不调制</li>
     * </ul>
     *
     * <p><b>为何必须用权重调制、不可直接加高程偏置</b>：直接抬升 {@code e} 会连锁增强
     * 地形雨（{@code PrecipField.orographicGain} 基于高度差），推高全局降水并稀释
     * 「干旱区河细」的区分度（实测 head 最干桶 0.922→0.959）。改用权重调制后，
     * 山脉由<b>既有 MOUNTAINS 配方</b>生成，不引入额外高度偏置 → 不干扰气候/水文标定。</p>
     *
     * <p><b>用连续量、不用离散枚举</b>：{@code btype} 在边界类型切换处跳变 ⇒ 权重骤变
     * ⇒ 线状疤痕；必须用连续 {@code stress} 加平滑正部
     * （{@link TectonicField#smoothPos}），且两分支恒执行以消除折痕。</p>
     *
     * <p><b>壳属性判据</b>：分支依据是 {@link TectonicField#shellFromC}（连续 c 场派生的
     * 壳属性），<b>不是</b>形态学 {@code landW/oceanW} —— 后者会与 c 场互相矛盾，
     * 导致"火山弧在 eLand≈0 处造陆"。也<b>不可</b>用"所属板块常量"：
     * 本项目 {@code PLATE_SPACING=2000wu} 而 c 波长≈4000wu ⇒ 一个大陆仅约 2 个板块，
     * 相邻板块壳属性差 P50=0.41 ⇒ 等效阶跃 96 块 = 必然的 Voronoi 直线网（实测否决）。</p>
     */

    /**
     * 纯陆地形态 eLand（不含气候/分类）。
     *
     * <p>⚠ <b>仅诊断</b>（2026-11-12 核查）：生产不用（`LandEConformityProbe` 是唯一调用方）。
     * 实现是转调 {@code baseWorld.sampleTerrain(...).landE}，与直接调 {@code BaseWorldSampler} 等价；
     * 保留只为不打断探针。</p>
     */
    public double landE(double wx, double wz) { return baseWorld.sampleTerrain(wx, wz).landE; }

    /**
     * 地形类型连续权重（按类型分桶统计用）。
     *
     * <p>⚠ <b>仅诊断</b>（2026-11-12 核查）：生产不用 —— 生产分类在
     * {@link com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler#sampleColumn} 内部完成。
     * 调用方：`LandEConformityProbe` / `TerrainStripePngProbe` /
     * `TerrainUpgradeProbe` / `TerrainUpgradeRender`。</p>
     */
    public double[] typeWeightsAt(double wx, double wz) { return baseWorld.sampleTerrain(wx, wz).typeWeights; }

    /**
     * 把新 P 层 delta 装配到 chunk cells：与 {@link #sampleWu} 共用同一增量施加逻辑。
     */
    public void extractFromTile(Cell[] cells, int chunkX, int chunkZ) {
        double hs = params.horizontalScale();
        double invHs = (hs > 0.01 && hs != 1.0) ? 1.0 / hs : 1.0;
        // 跨 tile 双线性材料采样：本地缓存 owner tile，避免每 block 重复加锁查 runtime。
        java.util.Map<Long, SurfaceTile> localTiles = new java.util.HashMap<>(8);
        SurfaceTile.FieldSource fieldSrc = (wx, wz) -> {
            int ax = Math.floorDiv(wx, 48) * 48, az = Math.floorDiv(wz, 48) * 48;
            long k = ((long) (ax / 48) << 32) ^ ((az / 48) & 0xFFFFFFFFL);
            if (localTiles.containsKey(k)) return localTiles.get(k);
            SurfaceTile t = processRuntime != null ? processRuntime.surfaceTileIfCached(ax, az) : null;
            localTiles.put(k, t);
            return t;
        };

        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                Cell cell = cells[lx * 16 + lz];
                int bx = chunkX * 16 + lx, bz = chunkZ * 16 + lz;
                double wuX = bx * invHs, wuZ = bz * invHs;
                // 同一次 exactP 同时返回侵蚀增量与该点 main owner 的 SurfaceTile；
                // 材料投影不再另查 completed LRU（否则并发淘汰会让同格材料随缓存状态漂移）。
                SurfaceTile surface = applyTileDelta(cell, wuX, wuZ);
                if (surface != null) applySurfaceMaterial(cell, surface, wuX, wuZ, fieldSrc);
            }
        }
    }

    /** 共享环境的材料 → Cell.material；跨 tile 连续 wu 双线性采样，不复制到 hs² 方块。 */
    private static void applySurfaceMaterial(Cell cell, SurfaceTile t, double wuX, double wuZ,
                                             SurfaceTile.FieldSource fieldSrc) {
        double reg = SurfaceTile.bilinearAcross(fieldSrc, t, wuX, wuZ, (s, x, z) -> s.regolithBlocks(x, z));
        if (reg <= 0.0) {
            cell.material = SurfaceMaterial.EMPTY;
            return;
        }
        cell.material = new SurfaceMaterial(reg,
                SurfaceTile.bilinearAcross(fieldSrc, t, wuX, wuZ, (s, x, z) -> s.sand(x, z)),
                SurfaceTile.bilinearAcross(fieldSrc, t, wuX, wuZ, (s, x, z) -> s.silt(x, z)),
                SurfaceTile.bilinearAcross(fieldSrc, t, wuX, wuZ, (s, x, z) -> s.clay(x, z)),
                SurfaceTile.bilinearAcross(fieldSrc, t, wuX, wuZ, (s, x, z) -> s.gravel(x, z)),
                SurfaceTile.bilinearAcross(fieldSrc, t, wuX, wuZ, (s, x, z) -> s.solutePotential(x, z)));
    }

    /** 生产唯一侵蚀增量：精确 P 请求，不做缓存窥探、不含旧 tile 的第二分支。 */
    public double erosionDeltaE(double wuX, double wuZ) {
        return processErosionDeltaE(wuX, wuZ);
    }

    /** 结构定位用的薄入口：明确只返回 B 高度，绝不触发 P tile 生成。 */
    public double sampleHeightNonBlocking(double wuX, double wuZ) {
        return heightCurve.clampNaturalSurface(baseWorld.height(wuX, wuZ));
    }

    /**
     * P 增量施加核心：e/height 更新 + NaN/Inf 守卫 + softCap + 陆地重分类。
     * applyTileDelta / sampleWu 共用；坡度由调用方按 B 差分计算。
     */
    private void applyProcessDelta(Cell cell, double delta) {
        double newE = cell.e + delta;
        if (Double.isNaN(newE) || Double.isInfinite(newE)) newE = cell.e;
        double e = softCapLandE(newE);
        cell.e = e;
        cell.height = heightCurve.clampNaturalSurface(heightCurve.heightFromE(e));
        // ★ 阶段六（2026-11-17）：海洋分支也需重新分类——否则海山/洋中脊
        //   只在 `sampleColumn` 那一次生效，侵蚀后若仍 <0 就再也不会被重判。
        //   火山分支同理（基线教训："侵蚀后火山消失"）。
        TerrainClass ct = TerrainClass.dominantFromWeights(cell.typeWeights);
        cell.terrainType = classifyTerrain(e, cell.eLand, ct, cell.temperature,
                cell.humidity, cell.typeWeights, cell.oceanFeat);
    }

    /**
     * 装配增量并按基础地形差分计算坡度（B 差分，不依赖旧 tile postErosion 场）。
     * @return 与本次精确 P 同一组装结果的 main owner {@link SurfaceTile}（未启用/失败为 null）
     */
    private SurfaceTile applyTileDelta(Cell cell, double wuX, double wuZ) {
        var sample = processSample(wuX, wuZ);
        applyProcessDelta(cell, processDeltaOf(sample));
        cell.gradient = baseGradient(wuX, wuZ);
        return sample == null ? null : sample.surface();
    }

    private float baseGradient(double wuX, double wuZ) {
        double denom = 2.0 * Math.max(0.01, params.horizontalScale());
        return (float) Math.hypot(baseWorld.heightDifferenceX(wuX, wuZ) / denom,
                baseWorld.heightDifferenceZ(wuX, wuZ) / denom);
    }

    /**
     * wu 语义完整采样（基础 sample + 唯一 P 增量），与 extractFromTile 同源。
     *
     * <p>⚠ <b>仅诊断</b>（2026-11-12 核查）：生产 chunk 采样走
     * {@link #sample} + {@link #extractFromTile} 两步，不调本方法。
     * 保留它是因为约 48 个水文/侵蚀探针以它取"含侵蚀的完整 Cell"；
     * 删掉要改 48 处且收益为零。</p>
     */
    public Cell sampleWu(double wuX, double wuZ) {
        Cell cell = sample(wuX, wuZ);
        applyTileDelta(cell, wuX, wuZ);
        return cell;
    }

    /**
     * 仅采样侵蚀后高度，与 sampleWu().height 同源，跳过气候、分类和坡度计算。
     * 增量后的第二次 softCap 必须保留；height-only 探针覆盖真实压缩窗口及负对照。
     * 可触发侵蚀 tile 生成，不是非阻塞 peek。
     *
     * <p>⚠ <b>仅诊断</b>（2026-11-12 核查）：生产链路不用本方法 ——
     * {@code ModelHydrologyProvider} 走的是 {@code input.processHeightAtBlock}
     * → {@code ProcessModelTerrainInput.processHeightAtBlock} → {@code runtime.requestExact}。
     * 保留它是因为 15 个水文/地形探针以此取"含侵蚀高度"；
     * 生产侧真正的等价入口是 {@link #erosionDeltaE}。</p>
     */
    /** 诊断直通：湿地洼地深度（blocks；{@code BaseWorldSampler.wetlandHollow}）。 */
    public double wetlandHollowAt(double wuX, double wuZ) { return baseWorld.wetlandHollow(wuX, wuZ); }

    /** 块坐标洼深（blocks；未开启 / 非湿地 / 坡地 ⇒ 0）。 */
    public double wetlandHollowAtBlock(int bx, int bz) {
        double hs = params.horizontalScale();
        return hs > 0.01 ? baseWorld.wetlandHollow(bx / hs, bz / hs) : 0.0;
    }

    public double erodedHeight(double wuX, double wuZ) {
        // ★ 2026-11-06【唯一实现】精确 P 提供 "B + 粒子侵蚀" 后的连续高度。
        if (processRuntime == null) {
            return baseWorld.height(wuX, wuZ);
        }
        try {
            return processRuntime.exactP(wuX, wuZ).yP();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return baseWorld.height(wuX, wuZ);
        } catch (java.util.concurrent.ExecutionException e) {
            LOGGER.warn("[PROCESS] erodedHeight exactP 失败于 ({},{})：{}", wuX, wuZ,
                    e.getCause() == null ? e.toString() : e.getCause().toString());
            return baseWorld.height(wuX, wuZ);
        }
    }

    /**
     * 静态分类方法（侵蚀回写后重分类用；陆侧取连续类型权重主导，海侧按 oceanFeat 包络口径）。
     *
     * <p>2026-12-25 退役 {@code LandFeatures.FeatureResult} 后不再有独立火山分支：
     * 火山/熔岩台地已由 {@code MorphLandField} 的 {@code VolcanoRecipe} 写入
     * {@code typeWeights}，陆侧直接交 {@link TerrainClass#dominantFromWeights} 主导，
     * 与采样路径同源。参数 {@code eLand/temperature/humidity} 保留为调用兼容位。</p>
     */
    public static TerrainClass classifyTerrain(double ne, double eLand,
                                                TerrainClass cellType,
                                                double temperature,
                                                double humidity,
                                                double[] typeWeights,
                                                OceanFeatures.FeatureResult oceanFeat) {
        if (ne < 0.0) {
            // 传 null：只求类型，不改写 cell.typeWeights（采样阶段已按契约写好 Σ=1）。
            return TerrainClass.oceanFromFeatures(ne, oceanFeat, null);
        }
        // 【2026-08-03 用户决策】BEACH/SNOW 不再作为独立地形类型；
        // 【2026-08-05 用户决策】PEAK 不再独立分类（群系由 BiomeClassifier 按 cell.e 阈值映射）。
        if (typeWeights != null && typeWeights.length >= TerrainClass.COUNT) {
            return TerrainClass.dominantFromWeights(typeWeights);
        }
        return cellType;
    }

    /**
     * 陆地 e 软钳制（实际地形 < 理论峰顶铁律）：
     * 类型高端 maxLandHi（默认 0.95 → 理论峰顶 Y≈288）之上渐近压缩、永不触顶，
     * 实际 e 恒低于 maxLandHi，HeightCurve 的 clamp(e×verticalScale,0,1) 永不触发 → 无压平山尖、
     * 不超配置地形图表的理论最高高度。海洋侧（e≤0）不受影响（clamp 下界 -1 保底）。
     */
    private double softCapLandE(double e) {
        if (e <= 0.0) return Math.max(-1.0, e);
        double maxLandHi = TerrainParams.MAX_LAND_HI_E;
        // 2026-08-01：压缩窗口起点 0.92→0.97×maxLandHi（0.874→0.922）。
        // 原起点太贴上限：山峰自然分布 p99≈0.8745（MOUNTAINS p99=0.89）落在窗口内 →
        // 峰尖被压平（用户"山脉碰生成上限"观感，HeightHitProbe 实测 max=0.9044 且 2% 进入压缩区）。
        // 0.97 后 99% 山峰自然尖峰保留，仅超设计极限（>0.92）的极端叠加兜底压缩。
        double softStart = maxLandHi * 0.97;
        if (e <= softStart) return e;
        double cap = maxLandHi * 0.98;       // 实际天花板（默认 0.931），低于理论 0.95
        double span = cap - softStart;
        return softStart + span * (1.0 - 1.0 / (1.0 + (e - softStart) / span));
    }
    /** HeightCurve 引用 */
    public HeightCurve heightCurve() { return heightCurve; }

}
