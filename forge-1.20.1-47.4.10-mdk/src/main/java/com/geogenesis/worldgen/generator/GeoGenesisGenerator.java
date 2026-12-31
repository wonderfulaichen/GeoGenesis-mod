package com.geogenesis.worldgen.generator;

import com.geogenesis.config.ConfigSafe;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.cave.CaveBiomeSelector;
import com.geogenesis.worldgen.cave.CaveCarver;
import com.geogenesis.worldgen.cave.CaveConfig;
import com.geogenesis.worldgen.cave.CaveShape;
import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.ore.OreVeins;
import com.geogenesis.worldgen.hydrology.HydrologyBlockCarvedColumn;
import com.geogenesis.worldgen.hydrology.HydrologyChunkResult;
import com.geogenesis.worldgen.noise.Frequency;
import com.geogenesis.worldgen.noise.Noise;
import com.geogenesis.worldgen.noise.Noises;
import com.geogenesis.worldgen.noise.Simplex;
import com.geogenesis.worldgen.surface.SurfaceCover;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.ColumnFacts;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockClassifier;
import com.geogenesis.worldgen.surface.visual.SurfaceBlockProjector;
import com.geogenesis.worldgen.surface.visual.SurfaceVisualAdapter;
import com.geogenesis.worldgen.surface.visual.TreeBlock;
import com.geogenesis.worldgen.surface.visual.TreeLayout;
import com.geogenesis.worldgen.surface.visual.TreeLayouts;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreePlacementScanner;
import com.geogenesis.worldgen.structure.StructurePlacementRules;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.StratumField;
import com.geogenesis.worldgen.terrain.TerrainClass;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.StructureAccess;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.core.Holder;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.Biome;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.geogenesis.diagnostics.WorldGenProfiler;


/**
 * GeoGenesis 地形生成器（Forge 1.20.1 ChunkGenerator）。
 *
 * 大地形管线：GeoGenesisTerrain（缓存 Cell 网格）→ fillFromNoise（逐格填方块）。
 * CODEC 序列化 biome_source 与高度 profile；地形参数走按存档级 {@code GeoGenesisWorldData}，
 * 运行时由 resolveParams() 解析（存档优先，缺失回退全局 toml 默认模板）。
 */
public class GeoGenesisGenerator extends ChunkGenerator {

    public static final String CODEC_ID = "geogenesis:generator";
    private static final Logger LOGGER = LogManager.getLogger(CODEC_ID);
    /** 结构底座/树木避让诊断（仅 -Dgeogenesis.structureDebug=true，默认关）。 */
    private static final boolean STRUCTURE_DEBUG =
            "true".equals(System.getProperty("geogenesis.structureDebug"));
    /** 地表结构是否与内陆水文水体冲突的缓存（按 StructureStart 实例；只用于 FEATURES 放置过滤）。 */
    private final ConcurrentHashMap<StructureStart, Boolean> inlandWaterConflictCache =
            new ConcurrentHashMap<>();
    private final HeightProfile heightProfile;

    /**
     * R004 V3：全群系自定义树接管（旧 forest/birch_forest 试点已扩展）。默认随后处理阶段开；
     * {@code -Dgeogenesis.customTrees=false} 仅用于 A/B（同时恢复原版树）。
     * 必须与"能否落块"同源：surfaceTile 关闭或 {@code erosionEnabled=false}（runtime OFF）
     * 时退回原版树，否则原版树被过滤、自研树又永远不落 ⇒ 接管群系变成无树。
     */
    private static volatile boolean customTreesEnabled = computeCustomTrees();

    private static boolean computeCustomTrees() {
        if ("false".equals(System.getProperty("geogenesis.customTrees"))) return false;
        if (!com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.surfaceTile")) return false;
        try {
            var cfg = com.geogenesis.config.GeoGenesisConfig.INSTANCE;
            if (!cfg.customTreesEnabled.get()) return false;
            return cfg.erosionEnabled.get();
        } catch (IllegalStateException ignored) {
            return true; // 配置尚未加载（探针/早期初始化）：按默认开
        }
    }

    /** 世界加载/重配/应用配置时刷新开关与树木调参；过滤器缓存只在值变化时失效。 */
    public static void refreshCustomTrees() {
        boolean next = computeCustomTrees();
        customTreesEnabled = next;
        VanillaDecorationFilter.setCustomTreesEnabled(next);
        try {
            var cfg = com.geogenesis.config.GeoGenesisConfig.INSTANCE;
            com.geogenesis.worldgen.surface.visual.TreeTuning.configure(
                    cfg.treeDensityMul.get(), cfg.treeLineOffsetE.get(), cfg.treeSlopeLimit.get());
        } catch (IllegalStateException ignored) {
            // 预览/探针进程无 Forge 配置：保持 TreeTuning 默认值（与旧行为等价）
        }
    }

    /**
     * 结构门控配置刷新（R008 配置化）：总开关、坡度宽容度、海洋最小水深。
     * 无 Forge 配置的探针/预览进程回退默认值（与原固定阈值等价）。
     */
    public static void refreshStructureGate() {
        try {
            var cfg = com.geogenesis.config.GeoGenesisConfig.INSTANCE;
            StructurePlacementAdapter.configure(
                    ConfigSafe.bool(cfg.structurePlacementGateEnabled, true));
            com.geogenesis.worldgen.structure.StructureGateTuning.configure(
                    ConfigSafe.dbl(cfg.structureSlopeTolerance, 1.0),
                    ConfigSafe.dbl(cfg.structureOceanMinDepth, 1.5));
        } catch (IllegalStateException ignored) {
            StructurePlacementAdapter.configure(true);
            com.geogenesis.worldgen.structure.StructureGateTuning.reset();
        }
    }

    /** block id|axis|distance → BlockState（树方块状态是静态的，逐块查注册表太浪费）。 */
    private static final java.util.Map<String, BlockState> TREE_STATE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    static {
        // 群系设置 getter 在 super 构造期就会被调用，开关必须在类加载时同步给过滤器。
        VanillaDecorationFilter.setCustomTreesEnabled(customTreesEnabled);
    }

    /**
     * ★ 2026-09-18 全流程诊断短别名（仅省字，不改语义）。
     * <p>见 {@link WorldGenProfiler}：默认关闭时 {@code begin()} 返回 0、
     * 各 {@code record/end} 直接 return ⇒ <b>零开销、产出逐位不变</b>。</p>
     */
    private static final class WGP {
        static final WorldGenProfiler.Stage ENSURE = WorldGenProfiler.Stage.ENSURE;
        static long begin() { return WorldGenProfiler.begin(); }
        static void end(WorldGenProfiler.Stage s, long t0) { WorldGenProfiler.end(s, t0); }
        static void record(WorldGenProfiler.Stage s, long ns) { WorldGenProfiler.record(s, ns); }
        static void endChunk(int cx, int cz, long ns) { WorldGenProfiler.endChunk(cx, cz, ns); }
        static final class Stage {
            static final WorldGenProfiler.Stage ENSURE = WorldGenProfiler.Stage.ENSURE;
            static final WorldGenProfiler.Stage DECORATE = WorldGenProfiler.Stage.DECORATE;
            static final WorldGenProfiler.Stage CARVE = WorldGenProfiler.Stage.CARVE;
            static final WorldGenProfiler.Stage PLACE = WorldGenProfiler.Stage.PLACE;
        }
        private WGP() { }
    }

    public static final Codec<GeoGenesisGenerator> CODEC = RecordCodecBuilder.create(instance ->
        instance.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            Codec.STRING.optionalFieldOf("height_profile", HeightProfile.V2_ID)
                    .forGetter(g -> g.heightProfile.id())
        ).apply(instance, GeoGenesisGenerator::new)
    );

    /**
     * 本生成器的纵向契约（唯一事实来源）：世界底/顶、海平面、自然地表边界都从这里取。
     * 新建 GeoGenesis 世界为 {@code v2-512}；旧存档缺字段时也解码为 {@code v2-512}
     * （legacy-320 兼容分支已删除）。
     */
    public HeightProfile heightProfile() { return heightProfile; }
    private int worldMinY() { return heightProfile.worldMinY(); }
    private int worldMaxY() { return heightProfile.worldMaxY(); }
    private int seaLevelY() { return heightProfile.seaLevelY(); }
    /**
     * 陡坡裸岩的坡度阈值（无量纲 tan 坡角，按 2wu≈4 块中心差分测得）：>0.40 地表出露岩石。
     *
     * <p>RTF 范式：{@code Steepness} tile filter 算 gradient，{@code ErodeFeature} 用
     * 0.3 起、0.65+ 为重岩分档。此处取单档 0.40 —— 介于 RTF 起始 0.3 与保守值之间：
     * 实测（384 wu、含海陆）>0.30 覆盖 6.3%、>0.45 覆盖 2.7%，0.40 落在真实陡坡上，
     * 平缓丘陵不会误判成裸岩。
     *
     * <p>注意：山地群系本身已由 {@code surfaceOf} 返回 STONE，本阈值主要让
     * <b>森林/草原里的陡崖与台地边缘</b>也出露岩石。
     */
    static final float ROCK_GRADIENT = 0.40f;

    /**
     * S2.5d 材料落地：露土群系（沙/岩/恶地）的表层方块按【材料粒度】出
     * （沙/粉土/黏土/砾石裸岩）。
     *
     * <p><b>这是应用落地层</b>：把运行层算出的材料状态映射成原版方块，不是独立现象。
     * <b>默认随后处理阶段开</b>；{@code -Dgeogenesis.surfaceCover=false} 仅用于 A/B。
     * 只改表层方块选择，不改高度/水文/侵蚀产出。</p>
     */
    static final boolean SURFACE_COVER =
            com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.surfaceCover");

    // 方块状态缓存
    private static final BlockState AIR       = Blocks.AIR.defaultBlockState();
    private static final BlockState STONE     = Blocks.STONE.defaultBlockState();
    private static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState WATER     = Blocks.WATER.defaultBlockState();
    // 表层流动水观感（方案 B）：WATER 的 LEVEL=1 即流动态（本版无 Blocks.FLOWING_WATER 映射）
    private static final BlockState FLOWING_WATER = Blocks.WATER.defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LEVEL, 1);
    private static final BlockState BEDROCK   = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState DIRT      = Blocks.DIRT.defaultBlockState();
    private static final BlockState GRASS     = Blocks.GRASS_BLOCK.defaultBlockState();
    private static final BlockState SAND      = Blocks.SAND.defaultBlockState();
    private static final BlockState RED_SAND  = Blocks.RED_SAND.defaultBlockState();
    private static final BlockState GRAVEL    = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState CLAY_BLK  = Blocks.CLAY.defaultBlockState();
    private static final BlockState CALCITE_BLK = Blocks.CALCITE.defaultBlockState();
    /** 雪层（1/8 层，原版 Blocks.SNOW）—— 雪线以上地表覆盖 */
    private static final BlockState SNOW      = Blocks.SNOW.defaultBlockState();
    private static final BlockState PODZOL    = Blocks.PODZOL.defaultBlockState();

    // ===== ★ 2026-09-14 Phase T11：碎石坡（scree）与恶地色带（参考 RTF ErodeFeature）=====
    private static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
    private static final BlockState ANDESITE    = Blocks.ANDESITE.defaultBlockState();
    private static final BlockState TUFF_BLK    = Blocks.TUFF.defaultBlockState();
    // R004 地表分类器 BlockPalette 对应方块（全部原版方块，不新增方块）
    private static final BlockState GRANITE_BLK    = Blocks.GRANITE.defaultBlockState();
    private static final BlockState DIORITE_BLK    = Blocks.DIORITE.defaultBlockState();
    private static final BlockState BASALT_BLK     = Blocks.BASALT.defaultBlockState();
    private static final BlockState SANDSTONE_BLK  = Blocks.SANDSTONE.defaultBlockState();
    private static final BlockState RED_SANDSTONE_BLK = Blocks.RED_SANDSTONE.defaultBlockState();
    private static final BlockState TERRACOTTA_BLK = Blocks.TERRACOTTA.defaultBlockState();
    private static final BlockState MUD_BLK        = Blocks.MUD.defaultBlockState();
    private static final BlockState PACKED_MUD_BLK = Blocks.PACKED_MUD.defaultBlockState();
    private static final BlockState MOSS_BLK       = Blocks.MOSS_BLOCK.defaultBlockState();
    private static final BlockState SNOW_BLOCK_BLK = Blocks.SNOW_BLOCK.defaultBlockState();
    private static final BlockState POWDER_SNOW_BLK = Blocks.POWDER_SNOW.defaultBlockState();
    /** 恶地色带（MC 恶地群系即以此表现地层）：由深到浅的暖色陶瓦序列。 */
    private static final BlockState ORANGE_TERRACOTTA = Blocks.ORANGE_TERRACOTTA.defaultBlockState();
    private static final BlockState RED_TERRACOTTA    = Blocks.RED_TERRACOTTA.defaultBlockState();
    private static final BlockState BROWN_TERRACOTTA  = Blocks.BROWN_TERRACOTTA.defaultBlockState();
    private static final BlockState YELLOW_TERRACOTTA = Blocks.YELLOW_TERRACOTTA.defaultBlockState();

    /**
     * 碎石坡（scree / talus）的坡度下限。
     *
     * <p>参考 RTF {@code ErodeFeature} 的三档坡度：{@code rockSteepness / screeSteepness / dirtSteepness}。
     * 本项目原只有一档（{@link #ROCK_GRADIENT}=0.40 ⇒ 直接裸岩），
     * 中间坡度（0.25~0.40）仍是草/土 ⇒ 山地"草→裸岩"突变，不自然。</p>
     *
     * <p>取 0.25：实测 {@code gradient>0.30} 覆盖 6.3%、{@code >0.45} 覆盖 2.7%，
     * 0.25 落在"丘陵向山地过渡"的坡段 —— 真实山区此段正是<b>岩屑坡（talus）</b>发育处
     * （基岩风化碎屑堆积、植被稀疏）✓</p>
     */
    private static final float SCREE_GRADIENT = 0.30f;

    /**
     * 坡度判定的<b>随机抖动</b>幅度（RTF {@code slopeModifier} 同款思路）。
     *
     * <p>若直接按 {@code gradient > 阈值} 判定，边界会沿"等坡度线"形成
     * <b>绝对光滑的曲线</b>（本项目反复强调的"等值线成线"问题）。
     * 加逐格确定性抖动 ⇒ 边界呈<b>有机锯齿/渐变斑块</b>，与噪声地形自然融合。</p>
     */
    private static final float GRADIENT_JITTER = 0.06f;

    /**
     * ★ 2026-09-14：碎石坡的<b>汇流下限</b>（液滴汇聚计数，已按 {@code erosionDropsMul} 归一化）。
     *
     * <h3>为何需要（用户反馈："碎石堆好像都在山脊上，正常不应该在山谷、山沟壑处吗？"）</h3>
     * <p>该观察在物理上成立：真实 talus（岩屑坡）是重力碎屑在<b>凹坡坡脚</b>堆积；
     * 脊线是凸地形，碎屑会滚落。</p>
     *
     * <h3>根因</h3>
     * <p>原判据只有坡度幅值 {@code √(dhx²+dhz²)}（{@link CellGenerator} 的中心差分），
     * 该量<b>恒为正</b> ⇒ 山脊坡面与沟谷侧壁数值相同 ⇒ 一起被判为碎石坡。
     * <b>判据缺"凹凸"维度</b>。</p>
     *
     * <h3>为何用 discharge 作"凹度"代理</h3>
     * <p>{@link com.geogenesis.worldgen.terrain.Cell#riverNetDischarge} = 液滴路径汇聚累积，
     * 即<b>汇流累积</b> —— 沟壑/汇水区高、脊线低，正是所需的正交判据。</p>
     * <ul>
     *   <li><b>物理正确</b>：收敛度直接反映凹凸，无需二阶差分。</li>
     *   <li><b>零额外采样</b>：字段已存在。</li>
     *   <li><b>不产生路径分歧</b>：discharge 与 gradient <b>同源</b>（都只在完整管线
     *       {@code applyTileDelta} 中填充）⇒ "轻量路径不判碎石"是一致行为，
     *       不会引入"预览≠游戏"（本项目已为此踩坑多次）。</li>
     * </ul>
     *
     * <h3>取值依据（{@code ScreePlacementProbe}，seed=12345，14×14 chunks）</h3>
     * <pre>
     *   陡坡像素 7747（占陆地 23.3%）：脊 811(10.5%) / 沟 679(8.8%) / 平坦 6257
     *   discharge 中位数：脊 1.7  vs  沟 4.1（2.4×）
     *   AUC(discharge 区分"沟&gt;脊") = 0.845   ← 强判别力
     *   门控 D=2.31 ⇒ 脊保留 24.9%、沟保留 77.9%   ← 目标效果
     * </pre>
     *
     * <p>⚠ <b>必须按 {@code erosionDropsMul} 缩放</b>：discharge 是液滴计数，
     * 总量随配置的液滴倍率线性变化（{@code ErosionEngine.DROPS_*} × dropsMul）。
     * 若用绝对常数，改配置后门控会整体偏移（倍率 2× 时门控形同失效）。</p>
     */
    private static final double SCREE_DISCHARGE_MIN = 2.3;

    /**
     * 读取当前世界的侵蚀液滴倍率（{@code erosionDropsMul}），用于归一化
     * {@link #SCREE_DISCHARGE_MIN}。
     *
     * <p>与 {@code ErosionEngine} 读同一配置项 ⇒ 两边口径一致。
     * 配置不可用时回退 1.0（与 {@code ErosionEngine} 的默认一致）。</p>
     */
    private static double erosionDropsMul() {
        try {
            GeoGenesisConfig cfg = GeoGenesisConfig.INSTANCE;
            if (cfg != null && cfg.erosionDropsMul != null) {
                double v = cfg.erosionDropsMul.get();
                return v > 0 ? v : 1.0;
            }
        } catch (Throwable ignored) {
            // 服务器/测试环境无配置 → 回退默认
        }
        return 1.0;
    }

    /**
     * ★ 2026-09-14 Phase T9/T9b：<b>岩性 → 方块映射</b>（让地质岩性在游戏里可见）。
     *
     * <h3>为何需要（用户提问："这个岩石是虚拟岩石吗？"）</h3>
     * <p>P3 之前岩性只参与<b>地形形成</b>（抗蚀性耦合），但 {@code fillTerrainColumn}
     * 地下一律铺 {@code STONE} ⇒ 玩家挖下去看不到任何岩性差异。
     * 本表把 8 种地质岩性映射到原版方块，使<b>岩性 → 地形 → 方块</b>形成可见的因果闭环。</p>
     *
     * <h3>★ 选择依据：只用【深度无关】的原版岩石方块</h3>
     * <p>用户指出"注意看这些方块在 MC 的设定"。首版误用 {@code DEEPSLATE} 表示
     * 片麻岩/片岩 —— 但 MC 的深板岩<b>只在 Y=−64~0 取代石头</b>（wiki 原文），
     * 而多数山地的地表 &gt; Y=0 ⇒ 实测 <b>29.8% 的列</b>被迫回退 {@code STONE}
     * （大片石头，岩层白做）。</p>
     * <p>正解：<b>弃用深板岩</b>，只选<b>深度无关</b>（MC 中在地上地下均可自然出现、
     * 无高度硬限制）的岩石方块 ⇒ 岩层在任何海拔都能正常显示，且不违反任何设定。</p>
     *
     * <table border="1">
     *   <caption>映射表（Δ = T9b 修订）</caption>
     *   <tr><th>岩性</th><th>方块</th><th>MC 设定依据</th></tr>
     *   <tr><td>GNEISS 片麻岩</td><td>DIORITE 闪长岩</td>
     *       <td>Δ弃深板岩（Y&lt;0 限制）。闪长岩是中性深成岩、灰白色带斑，
     *           与片麻岩（灰白+条带）观感接近 ✓</td></tr>
     *   <tr><td>SCHIST 片岩</td><td>TUFF 凝灰岩</td>
     *       <td>Δ弃深板岩。凝灰岩为细粒火山碎屑岩（致密、灰绿），
     *           与片岩（细粒、片理、灰绿）观感接近 ✓</td></tr>
     *   <tr><td>GRANITE 花岗岩</td><td><b>GRANITE</b></td><td>原版同名，精确对应 ✓</td></tr>
     *   <tr><td>SANDSTONE 砂岩</td><td><b>SANDSTONE</b></td><td>原版同名，精确对应 ✓</td></tr>
     *   <tr><td>SHALE 页岩</td><td>TERRACOTTA 陶瓦（橙）</td>
     *       <td>Δ弃 CLAY：<b>陶瓦 = 硬化的黏土</b>（烧制后成岩），
     *           正是页岩（黏土固结成岩）的对应物，且是<b>坚硬岩石</b>而非松软土 ✓
     *           参考 MC <b>恶地（Badlands）</b>群系：原版即用陶瓦表现地层 ✓</td></tr>
     *   <tr><td>LIMESTONE 石灰岩</td><td>WHITE_TERRACOTTA 白色陶瓦</td>
     *       <td>Δ弃 CALCITE：方解石仅生成于紫水晶洞（Y≤30，深部），浅部违和。
     *           白色陶瓦 —— 浅色沉积岩层，无高度限制 ✓</td></tr>
     *   <tr><td>BASALT 玄武岩</td><td><b>BASALT</b></td><td>原版同名，精确对应 ✓</td></tr>
     *   <tr><td>ANDESITE 安山岩</td><td><b>ANDESITE</b></td><td>原版同名，精确对应 ✓</td></tr>
     * </table>
     *
     * <h3>★ 设计原则：不严格按现实名称，优先【MC 观感 + 无生成限制】</h3>
     * <p>用户建议："不一定完全按照现实的名称去使用岩石方块，可以用安山岩、石头、
     * 砂岩、红砂岩、各色陶瓦（MC 恶地群系就在用）"。据此定三条优先级：</p>
     * <ol>
     *   <li><b>有同名方块</b>（花岗岩/砂岩/玄武岩/安山岩）→ 直接用（精确且无争议）；</li>
     *   <li><b>无同名方块</b> → 按<b>成因+观感</b>就近，且必须是
     *       <b>无生成高度限制</b>的自然方块（陶瓦系/闪长岩/凝灰岩/石头）；</li>
     *   <li><b>禁止</b>使用带高度/群系硬限制的方块做地层
     *       （深板岩 Y&lt;0、方解石紫水晶洞、黏土偏水下）。</li>
     * </ol>
     *
     * <p><b>为何用陶瓦做沉积岩</b>：MC 的恶地群系本身就用红砂岩 + 各色陶瓦
     * 表现地层 ⇒ 陶瓦在本项目中读起来就是"地层"，与砂岩系搭配层理分明。
     * 若日后要更丰富的配色，可按<b>层位</b>再选不同颜色陶瓦
     * （当前是"岩性→方块"一对一；二维映射需改表结构）。</p>
     *
     * <p><b>为何不用 STONE 兜底</b>：{@code STONE} 保留给"无岩性信息"的列
     * （{@code STRATA_ENABLED=false} / 海洋列 / 打包值退化）⇒ 可区分
     * "地质上确实没数据"与"岩性是片麻岩"。</p>
     *
     * <p>索引与 {@link com.geogenesis.worldgen.terrain.RockType#ordinal()} <b>严格对齐</b>
     * （顺序：GNEISS, SCHIST, GRANITE, SANDSTONE, SHALE, LIMESTONE, BASALT, ANDESITE）。
     * 若 {@code RockType} 增删成员，本表必须同步 —— 越界时回退 STONE（安全）。</p>
     */
    private static final BlockState[] ROCK_BLOCKS = {
            Blocks.DIORITE.defaultBlockState(),            // 0 GNEISS    片麻岩 → 闪长岩
            Blocks.TUFF.defaultBlockState(),               // 1 SCHIST    片岩   → 凝灰岩
            Blocks.GRANITE.defaultBlockState(),            // 2 GRANITE   花岗岩 → 花岗岩（同名）
            Blocks.SANDSTONE.defaultBlockState(),          // 3 SANDSTONE 砂岩   → 砂岩（同名）
            Blocks.TERRACOTTA.defaultBlockState(),         // 4 SHALE     页岩   → 陶瓦（Δ 原 CLAY）
            Blocks.WHITE_TERRACOTTA.defaultBlockState(),   // 5 LIMESTONE 石灰岩 → 白色陶瓦（Δ 原 CALCITE）
            Blocks.BASALT.defaultBlockState(),             // 6 BASALT    玄武岩 → 玄武岩（同名）
            Blocks.ANDESITE.defaultBlockState(),           // 7 ANDESITE  安山岩 → 安山岩（同名）
    };

    /**
     * ★ 2026-09-15：<b>矿种 → 方块映射</b>（让 {@link OreVeins} 的矿脉在游戏里可见）。
     *
     * <h3>为何自研矿脉（★ 2026-09-16 更正：原论证有误）</h3>
     * <p><b>旧论证（错误，勿再引用）</b>：曾写"没有 {@code NoiseSettings} ⇒ 原版
     * {@code ore_*} 用不了"。这不成立 —— {@code NoiseSettings} 只约束原版 carver
     * 与噪声管线，<b>特征放置并不需要它</b>；且本类 {@code applyBiomeDecoration}
     * 已委托 {@code super}（原版实现）⇒ 原版群系特征<b>确实会落地</b>。</p>
     *
     * <p><b>★ 已定案（2026-09-16 实机取证）</b>：原版陆地群系的
     * {@code BiomeGenerationSettings} 在 {@code UNDERGROUND_ORES} 步含 <b>28 个</b>放置特征
     * ⇒ <b>原版矿确实与自研矿脉叠加生成</b>（自研量约为原版的 1/10）。
     * 其中会<b>打散本地水平岩层</b>的 9 个"岩块团块"特征
     * （{@code ore_granite/diorite/andesite/tuff/dirt/gravel}）已由
     * {@link VanillaDecorationFilter} 剔除；<b>金属矿与水成细节刻意保留</b>
     * ⇒ 矿量与改动前完全一致，无平衡风险。详见该类 javadoc。</p>
     *
     * <p><b>真正的自研理由（始终成立）</b>：本设计的矿按<b>宿主岩 + 深度带</b>生成，
     * 而原版 {@code OreConfiguration} 的 {@code targets} 只能匹配原版方块，
     * 无法表达"依赖 {@code StratumField} 自定义岩性"。详见 {@link OreVeins}。</p>
     *
     * <h3>为何选这些方块</h3>
     * <p>遵循本项目既有原则（见 {@link #ROCK_BLOCKS} 的 javadoc）：优先<b>同名原版矿石</b>
     * —— 本项目 8 种矿恰好与原版矿物一一对应：</p>
     * <table border="1">
     *   <caption>矿种 → 原版方块</caption>
     *   <tr><th>矿种</th><th>方块</th><th>MC 依据</th></tr>
     *   <tr><td>COAL</td><td>COAL_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>COPPER</td><td>COPPER_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>IRON</td><td>IRON_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>GOLD</td><td>GOLD_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>REDSTONE</td><td>REDSTONE_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>LAPIS</td><td>LAPIS_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>EMERALD</td><td>EMERALD_ORE</td><td>原版同名 ✓</td></tr>
     *   <tr><td>DIAMOND</td><td>DIAMOND_ORE</td><td>原版同名 ✓</td></tr>
     * </table>
     * <p>索引与 {@link OreVeins.Ore#ordinal()} <b>严格对齐</b>（顺序：COAL, COPPER, IRON,
     * GOLD, REDSTONE, LAPIS, EMERALD, DIAMOND）。若该枚举增删成员，本表必须同步
     * —— 越界时回退原岩层（安全）。</p>
     */
    private static final BlockState[] ORE_BLOCKS = {
            Blocks.COAL_ORE.defaultBlockState(),           // 0 COAL     煤
            Blocks.COPPER_ORE.defaultBlockState(),         // 1 COPPER   铜
            Blocks.IRON_ORE.defaultBlockState(),           // 2 IRON     铁
            Blocks.GOLD_ORE.defaultBlockState(),           // 3 GOLD     金
            Blocks.REDSTONE_ORE.defaultBlockState(),       // 4 REDSTONE 红石
            Blocks.LAPIS_ORE.defaultBlockState(),          // 5 LAPIS    青金石
            Blocks.EMERALD_ORE.defaultBlockState(),        // 6 EMERALD  绿宝石
            Blocks.DIAMOND_ORE.defaultBlockState(),        // 7 DIAMOND  钻石
    };

    /**
     * ★ 2026-09-14 Phase T11：逐格确定性随机 [0,1)（用于坡度抖动与碎石选材）。
     *
     * <p><b>为何用 hash 而非噪声实例</b>：方块层（本类）不持有噪声场实例，且碎石
     * 斑块属<b>逐格细节</b>（非大尺度结构）⇒ 确定性 hash 足够：零状态、
     * 不依赖播种、跨 chunk 无缝（同坐标恒同值）。</p>
     */
    private static float hash01(int wx, int wz, long salt) {
        long h = (long) wx * 374761393L + (long) wz * 668265263L + salt;
        h = (h ^ (h >>> 13)) * 1274126177L;
        h ^= h >>> 16;
        return ((h & 0xFFFFFFL) / (float) 0x1000000L);
    }

    // ===================== ★ 2026-09-15：坡度抖动的【噪声】版本 =====================

    /** 坡度抖动噪声的特征尺度（wu）。 */
    private static final double STEEP_JITTER_SCALE = 6.0;

    private static final Noise STEEP_JITTER_NOISE =
            new Frequency(new Simplex(0x6D3FA281), 1.0 / STEEP_JITTER_SCALE);
    private static volatile boolean steepJitterSeeded = false;

    /** 播种坡度抖动噪声（幂等；随世界种子失效）。 */
    private static void ensureSteepJitterSeeded() {
        if (steepJitterSeeded) return;
        synchronized (WORLD_LIFECYCLE) {
            if (steepJitterSeeded) return;
            Noises.seedAll(STEEP_JITTER_NOISE, WORLD_LIFECYCLE.seed(), 0);
            steepJitterSeeded = true;
        }
    }

    /** 世界种子变化时使坡度抖动噪声失效（与地形/河网/洞穴同批）。 */
    private static void invalidateSteepJitter() {
        steepJitterSeeded = false;
    }

    /**
     * ★★ 2026-09-15：<b>坡度抖动的空间相关版本</b>（取代逐格 {@link #hash01}）。
     *
     * <h3>为何必须改（用户反馈"群系之间过渡不自然，特别是地表方块"）</h3>
     * <p>地表方块判定是多级<b>阈值</b>链（{@code steepened > 0.40} 出裸岩、
     * {@code > 0.30 且汇流高} 出碎石坡）。为了不让边界沿"等坡度线"形成光滑曲线，
     * 原实现给 {@code gradient} 加了<b>逐格 hash</b> 抖动。</p>
     *
     * <p><b>但逐格 hash 的空间相关性为零</b> —— 相邻两格的抖动值毫无关系。
     * 用它抖动阈值 ⇒ 阈值附近<b>逐块翻转</b> ⇒ 边界不是有机曲线，而是
     * <b>"盐和胡椒"碎屑</b>。实测（{@code SurfaceBlockProbe}，seed=12345，192×192）：</p>
     * <table border="1">
     *   <caption>三种抖动方式（幅度相同 0.06，仅空间相关性不同）</caption>
     *   <tr><th>抖动</th><th>边界密度</th><th>孤立单格率</th><th>敏感区孤立率</th></tr>
     *   <tr><td>无</td><td>0.0314</td><td>0.014%</td><td>0.05%</td></tr>
     *   <tr><td><b>hash（原实现）</b></td><td>0.0921</td><td><b>1.392%</b></td><td><b>5.75%</b></td></tr>
     *   <tr><td><b>noise（本实现）</b></td><td>0.0509</td><td><b>0.054%</b></td><td><b>0.20%</b></td></tr>
     * </table>
     * <p>阈值敏感区（碎斑必然出现处）孤立率 <b>5.75% → 0.20%（降 29 倍）</b>，
     * 且裸岩总占比几乎不变（36.20% → 35.98% ⇒ 无系统性偏移）。渲染图确认：
     * 噪声版边界<b>有机连贯</b>，既打破光滑等值线（原设计意图），又不产生碎屑状毛刺。</p>
     *
     * <h3>为何这是"工具用错"而非"抖动本身错"</h3>
     * <p>同一项目在 {@code CellGenerator} 的 {@code variantTerrain}（T12）用的是
     * <b>噪声</b>抖动，并明确注明目的是"有机斑块"。坡度抖动却用了 hash ——
     * 两处目的相同（避免等值线），却选了两个空间相关性截然不同的工具。
     * 现统一为噪声。</p>
     *
     * <p><b>注</b>：{@link #hash01} 仍用于<b>碎石选材</b>（{@link #screeBlock}）——
     * 那里要的正是"逐块独立"（单块随机选岩/土），hash 合适，<b>不动</b>。</p>
     *
     * @return [-1,1] 的抖动值（乘 {@link #GRADIENT_JITTER} 后叠加到坡度）
     */
    private static double steepJitter(int wx, int wz) {
        ensureSteepJitterSeeded();
        return STEEP_JITTER_NOISE.compute(wx, wz);
    }

    /**
     * S2.5d：表层覆盖类别 → 原版方块（只此一处；不新建方块）。
     * VEGETATED 不经过本方法（由群系基线决定）。
     */
    private static BlockState coverBlock(SurfaceCover.Cover cover, Cell cell,
                                         int surfaceY, double seaLevel) {
        return switch (cover) {
            case SAND   -> BiomeClassifier.isBadlands(cell) ? RED_SAND : SAND;
            case SILT   -> COARSE_DIRT;                 // 黄土/粉砂席
            case CLAY   -> CLAY_BLK;                    // 干湖/黏土坪
            case GRAVEL -> GRAVEL;                      // 砾石滞留面
            case BARE_ROCK -> {
                int o = surfaceRockOrd(cell, surfaceY, seaLevel);
                yield o >= 0 ? ROCK_BLOCKS[o] : STONE;
            }
            case VEGETATED -> throw new IllegalArgumentException("VEGETATED has no cover block");
        };
    }

    /**
     * ★ 2026-09-14 Phase T11：<b>碎石坡材质</b>（加权混合，参考 RTF {@code placeScree}）。
     *
     * <p>RTF 用 {@code WeightedBlockSelector}：gravel×1, coarse_dirt×1,
     * andesite×2, tuff×2, moss×1 —— 即<b>岩块与土混杂</b>，而非纯岩石。</p>
     *
     * <p><b>为何必须混杂</b>：若中等坡度全铺岩石，会形成大片突兀的"石海"
     * （当前观感尚可，不宜大面积改变）。掺入粗泥土 ⇒ 视觉上是
     * "植被稀疏的岩屑坡"，与周围草地<b>自然过渡</b> ✓</p>
     *
     * <p>权重：安山岩 2、凝灰岩 2、砾石 1、粗泥 1（总 6）—— 岩石为主、土为辅。</p>
     */
    private static BlockState screeBlock(int wx, int wz) {
        float r = hash01(wx, wz, 0x5C2E_E91B_37A4_D6F0L);
        if (r < 2.0f / 6.0f) return ANDESITE;      // 0.000 ~ 0.333
        if (r < 4.0f / 6.0f) return TUFF_BLK;      // 0.333 ~ 0.667
        if (r < 5.0f / 6.0f) return GRAVEL;        // 0.667 ~ 0.833
        return COARSE_DIRT;                        // 0.833 ~ 1.000
    }

    /**
     * ★ 2026-09-14 Phase T11：<b>恶地色带</b>（参考 RTF {@code erodeDesert}）。
     *
     * <p>按坡度分档选陶瓦颜色 —— MC 恶地（Badlands）群系本身即用
     * 红砂岩 + 各色陶瓦表现地层 ⇒ 陶瓦在本项目中天然读作"地层"。</p>
     *
     * <p>坡度越大 → 露出越深/越鲜艳的层（模拟崖壁自上而下揭穿更多地层）。</p>
     */
    private static BlockState badlandsBlock(float steep) {
        if (steep > 0.975f) return ORANGE_TERRACOTTA;
        if (steep > 0.850f) return BROWN_TERRACOTTA;
        if (steep > 0.750f) return RED_TERRACOTTA;
        if (steep > 0.650f) return Blocks.TERRACOTTA.defaultBlockState();
        return YELLOW_TERRACOTTA;
    }

    /**
     * ★ 2026-09-14 Phase T9c：<b>地表出露岩性</b>（最浅层）的 ordinal。
     *
     * <p>用于<b>陡坡裸岩</b>与<b>群系判定为裸岩</b>的地表方块（T9/T9b 只改了地下，
     * 地表仍硬编码 STONE ⇒ 用户反馈"陡峭坡的裸露岩石还是石头，并不是岩层的方块"）。
     * 取地表出露层 {@link Cell#rockLayer} 对应的岩性，与地下岩层的<b>最上一层同源</b>
     * ⇒ 陡崖露出的岩石与紧邻地下岩性一致（挖下去即同一岩性）。</p>
     *
     * @return 岩性 ordinal；无数据/越界时返回 {@code -1} ⇒ 调用方回退 {@code STONE}
     */
    private static int surfaceRockOrd(Cell cell, int surfaceY, double seaLevel) {
        if (cell.rockSeqPacked == 0) return -1;              // STRATA 未启用 / 退化
        // ★ T10：改为【水平层】后，地表裸岩应取"地表下方第一个岩层"所在的层
        //   （与地下同一套水平层逻辑）⇒ 陡坡不同高度会露出不同岩层（崖壁彩条），
        //   且与紧邻地下岩性连续。
        final int nLay = StratumField.LAYER_COUNT;    // = 4（与 fillTerrainColumn 同）
        int period = 0;
        for (int i = 0; i < nLay; i++) {
            period += StratumField.thicknessOf(
                    StratumField.thickLevelAt(cell.rockSeqPacked, cell.rockLayer + i));
        }
        if (period <= 0) return -1;
        // 与 fillTerrainColumn 同基准：seaLevel + 区域倾斜
        int base = (int) Math.round(seaLevel + cell.rockTilt);
        int local = Math.floorMod((surfaceY - 3) - base, period);
        int acc = 0;
        for (int i = 0; i < nLay; i++) {
            int th = StratumField.thicknessOf(
                    StratumField.thickLevelAt(cell.rockSeqPacked, cell.rockLayer + i));
            if (local < acc + th) {
                int id = StratumField.seqAt(cell.rockSeqPacked, cell.rockLayer + i);
                return (id >= 0 && id < ROCK_BLOCKS.length) ? id : -1;
            }
            acc += th;
        }
        return -1;
    }

    /**
     * ★ 2026-09-14 Phase T9b：<b>垂直岩层</b>（可变层厚）。
     *
     * <p>每层厚度由 {@link StratumField#thickLevelAt} 给出（5 bit 噪声级别 → 5~42 块，
     * 随空间变化）—— 用户指出"现实里面的岩层不可能固定厚度"。层序严格"老岩层在下"
     * （{@code seqAt} 按深度下标递增）。</p>
     *
     * <p>全部映射方块均为<b>深度无关</b>（无 MC 生成高度硬限制）⇒ 任何海拔都能正常显示
     * （Δ 首版用深板岩导致 29.8% 的列被迫回退 STONE）。</p>
     */

    // 地形引擎（每生成器实例一份）。参数来自当前世界存档，种子来自 LevelEvent.Load。
    private GeoGenesisTerrain terrain;

    /**
     * 当前世界的地形参数（按存档级）。由 {@link com.geogenesis.GeoGenesisServerEvents} 在主世界加载时注入；
     * 为 null 时运行时回退到全局 toml 默认模板（{@link GeoGenesisConfig#INSTANCE}）。
     * <p>
     * 用静态持有：单 JVM 同一时刻只有一个主世界，与现有 {@code worldSeed} 静态方案一致。
     */
    // 世界运行时参数存放在纯 Java WorldRuntimeParams（可快照/恢复，探针可独立加载）。
    public static boolean usesCurrentWorldMorphBase() { return WorldRuntimeParams.morphBase(); }

    /**
     * 预览算好、<b>等待进世界接管</b>的地形实例（★ 2026-11-09）。
     *
     * <p>用户原话：「这就是我让你抽离 MC 做完全纯 Java 核心的原因，
     * 可以在外部计算后直接复用。」</p>
     *
     * <p>唯一使用场景：<b>创建新世界</b>时打开配置屏 → 预览在 MC 之外算好地形 →
     * 点创建世界 → 这里接管，不重算。</p>
     *
     * <p>⚠ 「已在游戏中打开预览」不需要它（那种场景由
     * {@link #previewReusableTerrain} 直接复用存档单例）。</p>
     */
    private static volatile OfferedTerrain offeredTerrain = null;

    /**
     * 待接管实例：(地形, 归属种子, 归属参数, 归属 morphBase)。
     * 三项全等才接管；任一不等则丢弃。
     */
    public record OfferedTerrain(GeoGenesisTerrain terrain, long seed,
                                 TerrainParams params, boolean morphBase,
                                 HeightProfile heightProfile) { }

    /**
     * 交出预览算好的地形实例，等待进世界接管。
     *
     * <p>调用点：配置屏关屏 / 点「创建世界」时。
     * 只登记，<b>不绑定、不改种子</b>。若已有旧登记且不是同一实例，关闭旧实例的
     * 侵蚀执行器（{@code closeProcessErosion()} 幂等），避免被替换的预览地形
     * 连同 ProcessRuntime 线程池/缓存长期挂在静态引用上。</p>
     */
    public static void offerPreviewTerrain(GeoGenesisTerrain terrain, long seed,
                                           TerrainParams params, boolean morphBase) {
        offerPreviewTerrain(terrain, seed, params, morphBase, WorldHeightSettings.current());
    }

    public static void offerPreviewTerrain(GeoGenesisTerrain terrain, long seed,
                                           TerrainParams params, boolean morphBase,
                                           HeightProfile heightProfile) {
        OfferedTerrain next = (terrain != null && terrain.isUsable() && params != null && heightProfile != null)
                ? new OfferedTerrain(terrain, seed, params, morphBase, heightProfile)
                : null;
        OfferedTerrain old = offeredTerrain;
        offeredTerrain = next;
        if (old != null && old.terrain() != terrain) {
            old.terrain().closeProcessErosion();
        }
    }

    /** 清除待接管实例（取消创建世界 / 已接管后）；关闭其执行器，避免泄漏。 */
    public static void clearOfferedPreviewTerrain() {
        OfferedTerrain old = offeredTerrain;
        offeredTerrain = null;
        if (old != null) old.terrain().closeProcessErosion();
    }

    /** 当前是否有待接管实例（诊断/探针用）。 */
    public static boolean hasOfferedPreviewTerrain() {
        return offeredTerrain != null;
    }

    public static void setCurrentWorldMorphBase(boolean morphBase) {
        GeoGenesisTerrain retired;
        synchronized (WORLD_LIFECYCLE) {
            retired = WORLD_LIFECYCLE.current();
            WorldRuntimeParams.setMorphBase(morphBase);
            WORLD_LIFECYCLE.invalidate();
        }
        retireTerrain(retired);
    }

    /** Compatibility setter; server Load uses bindWorld atomically instead. */
    public static void setCurrentWorldParams(TerrainParams p) {
        GeoGenesisTerrain retired;
        synchronized (WORLD_LIFECYCLE) {
            retired = WORLD_LIFECYCLE.current();
            WorldRuntimeParams.setParams(p);
            WORLD_LIFECYCLE.invalidate();
        }
        retireTerrain(retired);
    }

    public static void bindWorld(long seed, TerrainParams params, boolean morphBase) {
        bindWorld(seed, params, morphBase, WorldHeightSettings.current());
    }

    public static void bindWorld(long seed, TerrainParams params, boolean morphBase,
                                 HeightProfile heightProfile) {
        java.util.Objects.requireNonNull(params);
        java.util.Objects.requireNonNull(heightProfile);
        GeoGenesisTerrain retired;
        synchronized (WORLD_LIFECYCLE) {
            WorldRuntimeParams.setParams(params);
            WorldRuntimeParams.setMorphBase(morphBase);
            WorldRuntimeParams.setHeightProfile(heightProfile);
            retired = bindSeedLocked(seed);
        }
        retireTerrain(retired);
    }

    public static void unbindWorld() {
        GeoGenesisTerrain retired;
        synchronized (WORLD_LIFECYCLE) {
            retired = WORLD_LIFECYCLE.current();
            WORLD_LIFECYCLE.unbind();
            WorldRuntimeParams.reset();
            invalidateSteepJitter();
        }
        retireTerrain(retired);
    }

    private static void retireTerrain(GeoGenesisTerrain retired) {
        if (retired != null) retired.closeProcessErosion();
    }

    /** 解析当前世界参数：存档优先，缺失回退全局 toml。 */
    public static TerrainParams resolveParams() {
        return WorldRuntimeParams.params() != null ? WorldRuntimeParams.params() : GeoGenesisConfig.INSTANCE.buildParams();
    }

    /** 当前是否已有<b>存档级</b>参数（= 已绑定世界）。 */
    public static boolean hasWorldParams() { return WorldRuntimeParams.params() != null; }

    /** 静态世界参数快照（参数/高度剖面/morphBase/自定义树开关；地形实例 WORLD_LIFECYCLE 不在此列）。 */
    public record WorldParamsSnapshot(TerrainParams params, HeightProfile heightProfile,
                                      boolean morphBase, boolean customTreesEnabled) { }

    public static WorldParamsSnapshot snapshotWorldParams() {
        synchronized (WORLD_LIFECYCLE) {
            return new WorldParamsSnapshot(WorldRuntimeParams.params(), WorldRuntimeParams.heightProfile(),
                    WorldRuntimeParams.morphBase(), customTreesEnabled);
        }
    }

    public static void restoreWorldParams(WorldParamsSnapshot s) {
        if (s == null) return;
        synchronized (WORLD_LIFECYCLE) {
            WorldRuntimeParams.restore(new WorldRuntimeParams.Snapshot(
                    s.params(), s.heightProfile(), s.morphBase()));
            customTreesEnabled = s.customTreesEnabled();
            steepJitterSeeded = false;
        }
        VanillaDecorationFilter.setCustomTreesEnabled(s.customTreesEnabled());
    }

    public static HeightProfile resolvePreviewHeightProfile(boolean forNewWorld) {
        return forNewWorld ? WorldHeightSettings.current() : WorldRuntimeParams.heightProfile();
    }

    private static HeightProfile heightProfileForCurrentWorld() {
        return WorldRuntimeParams.heightProfile();
    }

    public static int minWorldYForCaves() {
        return WorldRuntimeParams.heightProfile().worldMinY();
    }

    /**
     * <b>预览专用</b>的统一参数入口（★ 2026-11-08）。
     *
     * <h2>为什么需要它（修一处真实的"两套参数"缺陷）</h2>
     * <p>配置屏此前直接调 {@code GeoGenesisConfig.INSTANCE.buildParams()}（只读 toml），
     * 而进游戏走 {@link #resolveParams()}（<b>存档优先</b>，缺失才回退 toml）。</p>
     * <p>后果：世界一旦保存了自己的地形参数，再用配置屏看这个世界的预览时，
     * 预览用的是 <b>toml 默认值</b>，不是这个世界<b>实际在用的值</b>
     * —— 面板显示与实际地形不符，且"预览=游戏"的承诺在这条路径上不成立。</p>
     *
     * <p>⇒ 预览改为调用本方法，与进游戏<b>同源</b>。
     * 唯一的例外是「创建新世界」：那时还没有存档参数，
     * 用户正在<b>编辑 toml</b>，预览必须反映<b>编辑中的值</b>
     * ⇒ 由 {@code forNewWorld=true} 显式走 toml。</p>
     *
     * @param forNewWorld true = 创建新世界场景（用编辑中的 toml 值）；
     *                    false = 已有世界（用存档值，缺失回退 toml）
     */
    public static TerrainParams resolvePreviewParams(boolean forNewWorld) {
        return forNewWorld ? GeoGenesisConfig.INSTANCE.buildParams() : resolveParams();
    }

    /**
     * <b>预览专用</b>的统一 morphBase 入口（★ 2026-11-08）。
     *
     * <p>配置屏此前写的是
     * {@code worldCtx != null || level == null || usesCurrentWorldMorphBase()}，
     * 与进游戏真正使用的 {@code WorldRuntimeParams.morphBase()} <b>不是同一个判据</b>
     * （前者在"创建新世界"时恒为 true）。</p>
     * <p>⇒ 这里给出与 {@link #buildTerrain} 完全一致的读法。
     * 创建新世界时 {@code WorldRuntimeParams.morphBase()} 本来就是新世界默认值（true），
     * 因此不需要额外分支。</p>
     */
    public static boolean resolvePreviewMorphBase() {
        return WorldRuntimeParams.morphBase();
    }

    /**
     * 用给定参数 + 当前世界种子构建（已播种）地形引擎。
     *
     * ★ 2026-08-14 卡死修复：**共享单例**——河网构建（RiverBuilder.mountainPath）触发
     *   discharge 采样 → 侵蚀 tile 同步生成（670ms/个），20 个 Worker 线程各 new 一套
     *   = 并发重复构建 + 重复生成 → 世界生成卡死（日志 37% 后无输出）。单例后只构建
     *   一次，跨线程共享（内部 ConcurrentHashMap 线程安全）。
     */
    // Also guards params/morph, auxiliary seeding, and all engine publication.
    static final WorldSeedLifecycle<GeoGenesisTerrain> WORLD_LIFECYCLE =
            new WorldSeedLifecycle<>();

    public static GeoGenesisTerrain buildTerrain(TerrainParams params) {
        return buildTerrain(params, heightProfileForCurrentWorld());
    }

    public static GeoGenesisTerrain buildTerrain(TerrainParams params, HeightProfile heightProfile) {
        synchronized (WORLD_LIFECYCLE) {
            return WORLD_LIFECYCLE.getOrBuild(seed -> {
                TerrainParams effective = WorldRuntimeParams.params() != null ? WorldRuntimeParams.params() : params;
                CellGenerator gen = new CellGenerator(effective, heightProfile,
                        WorldRuntimeParams.morphBase());
                GeoGenesisTerrain built = new GeoGenesisTerrain(gen);
                built.seed(seed);
                built.enableHydrologyDiskCache();
                long actual = gen.processRuntime().context().definition().seed();
                if (actual != seed) throw new IllegalStateException("Terrain runtime seed mismatch");
                LOGGER.info("GeoGenesis terrain built: runtime.seed={}", actual);
                WorldGenProfiler.stutterLog("FRONTEND", "terrain-" + System.identityHashCode(built),
                        "event=terrainRuntime terrain=" + System.identityHashCode(built) + " "
                                + gen.processRuntime().diagnosticLabel());
                return built;
            });
        }
    }

    /**
     * <b>预览专用</b>：尝试复用存档级 terrain 单例（★ 2026-11-08）。
     *
     * <h2>为什么值得复用</h2>
     * <p>用户指出：「跑预览需要加载一遍地形数据，到确定进入游戏后又要重新重复计算不很浪费吗」。
     * 确实浪费：预览与进游戏此前各建一个 {@code GeoGenesisTerrain}，各有 4096-chunk 的 LRU，
     * <b>互不共享</b>；细层水文 region（{@code REGION=512}，覆盖 32×32 chunk）
     * 预览解完即丢，进游戏再花 10 秒/region 重解。</p>
     *
     * <h2>为什么必须"有条件"复用，不能无条件</h2>
     * <p>配置屏允许用户<b>改种子</b>预览别的世界（{@code preview.seed}）。而
     * {@code WORLD_LIFECYCLE} 里的种子由服务端 Load 绑定，<b>不是预览能改的</b>。
     * 若无条件共享，改种子会让预览画出"另一个种子的地形却写着当前种子"的错误结果。</p>
     *
     * <p>参数同理：用户可以在面板里调参数预览效果，那与存档参数不同。</p>
     *
     * <p>⇒ 只有 <b>种子一致 且 参数一致</b> 时才复用；否则返回 {@code null}，
     * 调用方自建（现有的 {@code new GeoGenesisTerrain} 路径）。
     * 这样"打开配置屏看当前世界"能吃到已有缓存，
     * 而"改种子/改参数试效果"仍走独立实例、语义正确。</p>
     *
     * <h2>是否影响地形产出</h2>
     * <p>本方法只<b>读</b>（{@code WORLD_LIFECYCLE.current()}），不 bind、不 invalidate、
     * 不建新引擎 ⇒ 不改变存档生命周期，也不改变任何地形产出。</p>
     *
     * @param desiredSeed   预览想看的种子
     * @param desiredParams 预览想用的参数
     * @return 可复用的存档 terrain；不匹配或无存档时 null
     */
    public static GeoGenesisTerrain previewReusableTerrain(long desiredSeed, TerrainParams desiredParams) {
        return previewReusableTerrain(desiredSeed, desiredParams, WorldHeightSettings.current());
    }

    public static GeoGenesisTerrain previewReusableTerrain(long desiredSeed, TerrainParams desiredParams,
                                                            HeightProfile desiredProfile) {
        if (desiredParams == null || desiredProfile == null) return null;
        synchronized (WORLD_LIFECYCLE) {
            if (!WORLD_LIFECYCLE.isBound()) return null;
            if (WORLD_LIFECYCLE.seed() != desiredSeed) return null;
            if (!java.util.Objects.equals(WorldRuntimeParams.params(), desiredParams)
                    || !WorldRuntimeParams.heightProfile().equals(desiredProfile)) return null;
            GeoGenesisTerrain current = WORLD_LIFECYCLE.current();
            if (current == null) return null;
            return current.isUsable() ? current : null;
        }
    }

    public GeoGenesisGenerator(BiomeSource biomeSource) {
        this(biomeSource, HeightProfile.V2_ID);
    }

    private GeoGenesisGenerator(BiomeSource biomeSource, String heightProfileId) {
        this(biomeSource, HeightProfile.fromId(heightProfileId));
    }

    public GeoGenesisGenerator(BiomeSource biomeSource, HeightProfile heightProfile) {
        super(biomeSource, VanillaDecorationFilter::filter);
        this.heightProfile = java.util.Objects.requireNonNull(heightProfile);
    }

    // ===== 初始化 =====

    /** 在出生点/群系查询前绑定存档算法，替换加载前可能建立的引擎。 */
    public void initializeForWorld() {
        ensureEngine();
    }

    /** 惰性初始化并注入 BiomeSource，群系与方块填充使用同一地形场。 */
    private void ensureEngine() {
        synchronized (WORLD_LIFECYCLE) {
            GeoGenesisTerrain current = buildTerrain(resolveParams(), heightProfile);
            if (terrain != current) {
                terrain = current;
                if (biomeSource instanceof GeoGenesisBiomeSource gbs) {
                    gbs.setTerrain(current);
                }
            }
        }
    }

    // ===== 核心：fillFromNoise =====

    // Seed state lives exclusively in WORLD_LIFECYCLE; zero is a valid bound seed.

    /**
     * ★ 2026-09-15：解析洞穴配置（档位 + 旋钮）为纯数据 {@link CaveConfig}。
     *
     * <h3>档位与旋钮的关系（游戏性优先）</h3>
     * <p>档位给出一组<b>推荐值</b>（见 {@link CaveConfig#fromPreset}）；若档位是
     * {@link CaveConfig.Preset#CUSTOM}，则各旋钮按配置原值生效。非 CUSTOM 档位下，
     * 旋钮仍<b>可微调</b>（在档位基础上覆盖）—— 这样"选档位就能玩，想细调也有门"。</p>
     *
     * <p>⚠ 全部走 {@link ConfigSafe} 容错读取：配置未加载（如诊断进程）时回退默认，
     * 绝不让配置读取异常把世界生成打挂。</p>
     */
    /**
     * ★ 2026-09-15：重新从配置解析并注入洞穴配置。
     *
     * <p>供两处调用：① {@code setWorldSeed}（世界加载）；
     * ② {@link CaveShape#configRefresher} 热刷新（配置界面改档位后）。</p>
     */
    public static void refreshCaveConfig() {
        CaveShape.setConfig(resolveCaveConfig());
    }

    /**
     * ★ 2026-09-18：重新从配置解析并注入<b>矿物</b>配置（照 {@link #refreshCaveConfig} 同款）。
     *
     * <p>供两处调用：① {@code setWorldSeed}（世界加载）；
     * ② {@link com.geogenesis.worldgen.ore.OreVeins#markConfigDirty} 热刷新（配置界面改动后）。</p>
     *
     * <p>⭐ <b>这里同时处理【两个独立开关】，且必须成对刷新</b>：</p>
     * <ul>
     *   <li>{@code oreVeinsEnabled} ⇒ {@link OreVeins#setEnabled}（自研矿脉是否产出）；</li>
     *   <li>{@code oreOverrideVanilla} ⇒ {@link VanillaDecorationFilter#setOverrideVanillaOre}
     *       （是否从原版装饰管线剔除金属矿）。</li>
     * </ul>
     * <p>⚠ {@code setOverrideVanillaOre} 内部会在<b>模式真正变化时</b>清空按群系缓存 ——
     * 否则会命中按旧模式构建的 {@code BiomeGenerationSettings} 缓存，
     * 表现为"改了配置没生效"（本项目已多次踩过此类"缓存未失效"的坑）。</p>
     */
    public static void refreshOreConfig() {
        OreVeins.setEnabled(ConfigSafe.bool(GeoGenesisConfig.INSTANCE.oreVeinsEnabled, true));
        VanillaDecorationFilter.setOverrideVanillaOre(
                ConfigSafe.bool(GeoGenesisConfig.INSTANCE.oreOverrideVanilla, false));
    }

    private static CaveConfig resolveCaveConfig() {
        CaveConfig.Preset preset = ConfigSafe.enumOf(GeoGenesisConfig.INSTANCE.cavePreset,
                CaveConfig.Preset.REALISTIC);
        // ★ 2026-12-16 修半断链。语义与参考项目（FTF 预设页）一致：<b>档位权威</b>。
        //   ① caveEnabled=false ⇒ 无洞（最高优先）；
        //   ② 档位 ≠ CUSTOM ⇒ 以该档推荐值为准；
        //   ③ CUSTOM ⇒ 逐旋钮读取。
        //   手改旋钮时 UI 会自动把档位切成 CUSTOM（CavePanel.onManualChange），
        //   所以"点档位"和"调旋钮"两个入口都有效、且不会互相静默覆盖。
        //   ⚠ 直接改 TOML 的旋钮，请同时把 cavePreset 设为 CUSTOM，否则会被档位覆盖。
        boolean enabled = ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveEnabled, true);
        if (!enabled) return CaveConfig.fromPreset(CaveConfig.Preset.OFF);
        if (preset != CaveConfig.Preset.CUSTOM) {
            return CaveConfig.fromPreset(preset);
        }
        CaveConfig base = CaveConfig.fromPreset(CaveConfig.Preset.REALISTIC);
        return CaveConfig.custom(
                true,
                ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveTunnelEnabled, base.tunnelEnabled),
                ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveChamberEnabled, base.chamberEnabled),
                ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveLayerEnabled, base.layerEnabled),
                ConfigSafe.dbl(GeoGenesisConfig.INSTANCE.caveDensityMul, base.densityMul),
                ConfigSafe.i32(GeoGenesisConfig.INSTANCE.caveSurfaceLid, base.surfaceLid),
                ConfigSafe.i32(GeoGenesisConfig.INSTANCE.caveDepthMin, base.depthMin),
                ConfigSafe.i32(GeoGenesisConfig.INSTANCE.caveDepthMax, base.depthMax),
                ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveLithoGating, base.lithoGating),
                ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveBiomesEnabled, base.caveBiomes));
    }

    public static void setWorldSeed(long seed) {
        GeoGenesisTerrain retired;
        synchronized (WORLD_LIFECYCLE) {
            retired = bindSeedLocked(seed);
        }
        retireTerrain(retired);
    }

    /** Identity transitions only; runtime cancellation/callbacks belong outside the monitor. */
    private static GeoGenesisTerrain bindSeedLocked(long seed) {
        // ★★ 2026-11-09【预览 → 世界复用接管】
        //
        //   用户原话：「这就是我让你抽离 MC 做完全纯 Java 核心的原因，
        //   可以在外部计算后直接复用。」
        //
        //   配置屏（新建世界）在 MC 之外用纯 Java 核心算好了一片地形
        //   （4096-chunk Cell 缓存 + 细层水文 region，后者单 region 可达 10 秒）。
        //   若这里走原有逻辑（unbind → invalidate → 建新实例），那些计算全丢。
        //
        //   ⇒ 三项全等（种子 / 参数 / morphBase）时<b>直接接管</b>：
        //   configureWorldSeed 照常跑（重播种噪声/刷新洞穴矿脉配置，不碰地形），
        //   然后把已有实例发布为当前值 ⇒ 紧随的 getOrBuild 不再建新实例。
        //
        //   ⚠ 不匹配就丢弃并走原路径，绝不接管"属于别人的世界"的地形。
        OfferedTerrain off = offeredTerrain;
        offeredTerrain = null;
        // ★ 判据抽在 PreviewTerrainAdoption（纯函数）—— 本类继承 ChunkGenerator，
        //   探针进程无法加载它（BuiltInRegistries 未 bootstrap），判据必须独立可测。
        if (off != null && PreviewTerrainAdoption.shouldAdopt(
                off.terrain(), off.seed(), off.params(), off.morphBase(), off.heightProfile(),
                seed, WorldRuntimeParams.params(), WorldRuntimeParams.morphBase(), WorldRuntimeParams.heightProfile())) {
            GeoGenesisTerrain retired = WORLD_LIFECYCLE.current();
            WORLD_LIFECYCLE.unbind();
            configureWorldSeed(seed);
            WORLD_LIFECYCLE.adopt(seed, off.terrain());
            if (WorldGenProfiler.stutterEnabled()) {
                com.geogenesis.diagnostics.FrontendAttribution.bound(seed);
            }
            LOGGER.info("[Preview] 接管预览地形实例（种子 {}）：chunk 缓存已命中 {} 次，"
                            + "不重建、不重采 —— 省掉预览期已算的 Cell + 水文 region",
                    seed, off.terrain().chunkCacheStats().hits());
            return retired;
        }
        if (off != null) {
            LOGGER.info("[Preview] 不接管预览地形：{}", PreviewTerrainAdoption.rejectReason(
                    off.terrain(), off.seed(), off.params(), off.morphBase(), off.heightProfile(),
                    seed, WorldRuntimeParams.params(), WorldRuntimeParams.morphBase(), WorldRuntimeParams.heightProfile()));
            // 已交出所有权但未被接管 ⇒ 关闭其执行器，避免线程池/缓存随静态引用泄漏。
            off.terrain().closeProcessErosion();
        }

        GeoGenesisTerrain retired = WORLD_LIFECYCLE.current();
        WORLD_LIFECYCLE.unbind();
        configureWorldSeed(seed);
        WORLD_LIFECYCLE.bind(seed);
        if (WorldGenProfiler.stutterEnabled()) com.geogenesis.diagnostics.FrontendAttribution.bound(seed);
        return retired;
    }

    private static void configureWorldSeed(long seed) {
        // 自定义树开关依赖 erosionEnabled/surfaceTile 配置；世界加载时重读，
        // 保证"过滤原版树"与"自研树能落块"同源（erosion OFF 时退回原版树）。
        refreshCustomTrees();
        refreshStructureGate();
        // ★ 2026-09-15：洞穴噪声同批播种（与地形/河网同生命周期，避免跨存档串扰）。
        CaveShape.setSeed(seed);
        // ★ 2026-09-15：矿脉噪声同批播种（同上）。
        OreVeins.setSeed(seed);
        // ★ 2026-09-15：洞穴群系的"繁茂/滴水石交错"噪声同批播种（同上）。
        CaveBiomeSelector.setSeed(seed);
        // ★ 2026-09-15：洞穴配置同批注入（档位 + 旋钮）。
        //   与 seed 同生命周期 ⇒ 换存档/改配置后行为一致（不会用旧配置继续挖洞）。
        //   并注册"热刷新"回调 ⇒ 配置界面改档位后，**新生成的区块**立即用新配置
        //   （否则 UI 改了却不生效 = 功能没接到底）。
        CaveShape.setConfigRefresher(GeoGenesisGenerator::refreshCaveConfig);
        refreshCaveConfig();
        // ★ 2026-09-16：矿脉开关同批注入（与洞穴同款：与 seed 同生命周期）。
        //   语义：自研矿脉是【叠加在原版矿之上】的 ⇒ 关闭只去掉自研矿脉，
        //   原版 ore_* 仍照常生成（"想用纯原版矿"即此开关）。
        //   ⚠ 无热刷新通道（洞穴的热刷新由 CavePanel 置脏触发；矿暂无 UI）⇒
        //     配置变更需重新进入世界才对新生成区块生效。若要 UI + 热刷新，
        //     照 CavePanel/CaveShape 的 setConfigRefresher 模式补即可。
        //   ★ 2026-09-18：改为走 refreshOreConfig() + 注册热刷新回调（照洞穴同款范式）
        //     ⇒ 配置界面改动后，**新生成的区块**立即生效（不再需要重进世界）。
        OreVeins.setConfigRefresher(GeoGenesisGenerator::refreshOreConfig);
        refreshOreConfig();
        // ★ 2026-09-15：坡度抖动噪声同批失效（否则换存档后仍用旧种子的抖动）。
        invalidateSteepJitter();
        // ★ 2026-09-18：全流程诊断开关（世界加载时注入；默认关闭 ⇒ 零开销）
        try {
            WorldGenProfiler.configure(
                    ConfigSafe.bool(GeoGenesisConfig.INSTANCE.worldgenProfilerEnabled, false),
                    ConfigSafe.i32(GeoGenesisConfig.INSTANCE.worldgenProfilerEveryChunks, 200));
        } catch (IllegalStateException e) {
            // 预览/探针进程：Forge 配置未加载 ⇒ 保持关闭（零开销）
        }
        LOGGER.info("GeoGenesis world seed set to {} (terrain singleton invalidated)", seed);
    }

    /**
     * R008 P2：结构候选门控（应用层）。
     *
     * <p>不新增结构生成实现：建筑本体仍交给原版 {@code Structure.generate}；
     * 仅在候选点生成前按核心 {@code StructureSuitability} 筛选。门控关闭或引擎尚未就绪时
     * 原样委托 {@code super.createStructures}，保证旧行为可回退。</p>
     */
    @Override
    public void createStructures(RegistryAccess registryAccess, ChunkGeneratorStructureState state,
                                 StructureManager structureManager, ChunkAccess chunk,
                                 StructureTemplateManager templateManager) {
        if (!StructurePlacementAdapter.enabled() || terrain == null) {
            super.createStructures(registryAccess, state, structureManager, chunk, templateManager);
            return;
        }
        StructurePlacementAdapter.createStructures(this, this.biomeSource, registryAccess, state,
                structureManager, chunk, templateManager, terrain, heightProfile.seaLevelY());
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(
            java.util.concurrent.Executor executor,
            Blender blender,
            RandomState randomState,
            StructureManager structureManager,
            ChunkAccess chunk
    ) {
        if (WorldGenProfiler.stutterEnabled())
            com.geogenesis.diagnostics.FrontendAttribution.firstFill("generator@" + System.identityHashCode(this));
        try (var diag = WorldGenProfiler.stutterEnabled()
                ? com.geogenesis.diagnostics.FrontendAttribution.begin("fillFromNoise") : null) {
            return fillFromNoiseObserved(executor, blender, randomState, structureManager, chunk);
        }
    }

    private CompletableFuture<ChunkAccess> fillFromNoiseObserved(java.util.concurrent.Executor executor,
            Blender blender, RandomState randomState, StructureManager structureManager, ChunkAccess chunk) {
        long t0 = System.nanoTime();
        ensureEngine();
        // ★ 2026-08-09 优化：出生点周边异步预热（首次 fillFromNoise 触发一次，后台池）
        terrain.preloadSpawnAsync();
        long t1 = System.nanoTime();

        ChunkPos pos = chunk.getPos();
        int baseX = pos.getMinBlockX();
        int baseZ = pos.getMinBlockZ();

        long t2 = System.nanoTime();
        // ★ 2026-08-29：旧 RTF 河网已下线，水文模型是唯一的河流实现，故河流开关
        //   统一为配置面板 riverEnabled（原 HydrologyExperimentSwitch 的 LEGACY_RTF
        //   模式已无对应实现，保留会导致"地形被水文雕刻却不灌水"的干河谷）。
        // ★ 2026-09-08 侵蚀修复终版（管线顺序：河流建网在前、侵蚀在后）：
        //   统一走 getChunkCells（sample + extractFromTile 侵蚀 + applyHydrologyValley
        //   雕刻减法 + delta 移位）。旧 applyHydrologyChunk 的 carvedGroundY 直接覆盖
        //   会把侵蚀整条丢掉（用户实测："侵蚀只在预览工作，游戏里不工作"）；
        //   而给水文采样改 sampleWu 的首修又让河网构建期触发侵蚀 tile 冷生成
        //   （预览开窗即卡）。终版：建网无侵蚀（快），侵蚀在落块合成时叠加（生效）。
        boolean hydrologyOn = terrain.riversEnabled();
        boolean stableWaterSurface = terrain.usesModelPipeline();
        Cell[] cells = terrain.getChunkCells(pos.x, pos.z);
        // 原版 Beardifier 的等价步骤：按已生成结构的 rigid pieces 给地表补底座/整平。
        // 底座不得改写水文水体列；改完高度后同步 SurfaceTile，避免纹理/坡度沿用旧高度。
        if (applySurfaceStructureFoundations(structureManager, pos, baseX, baseZ, cells) > 0) {
            terrain.refreshSurfaceGround(cells, pos.x, pos.z);
        }
        long t3 = System.nanoTime();

        BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
        // ★ 2026-11-06：先算"补洞后的整数水面"。实测 region(0,-2) 有 75 列
        //   "被水包围、地面却比邻面低 0.5 块"，按整数落块一个水块都放不下 ⇒ 水里的洞。
        //   补洞只改这些列，不动其余列的水面（跨列统一水位留给水文计划层，见 WaterSurfaceUnifier）。
        int[] unifiedTop = com.geogenesis.worldgen.terrain.WaterSurfaceUnifier
                .unifiedTops(cells, terrain.seaLevel(), hydrologyOn);
        SurfaceVisualSampler visualSampler = SurfaceVisualSampler.create(terrain, baseX, baseZ);
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                Cell cell = cells[lx * 16 + lz];
                fillTerrainColumn(chunk, mPos, baseX + lx, baseZ + lz, cell, hydrologyOn,
                        stableWaterSurface, unifiedTop[lx * 16 + lz], visualSampler);
            }
        }
        acceptanceWaterTrace("NOISE", chunk, cells);
        acceptanceWaterTrace("BEFORE_CARVERS", chunk, cells);
        long caveStart = System.nanoTime();
        CaveCarver.carve(chunk, cells, getMinY(), getSeaLevel());
        long caveNanos = System.nanoTime() - caveStart;
        acceptanceWaterTrace("AFTER_CARVERS", chunk, cells);
        long t4 = System.nanoTime();
        long placeNanos = t4 - t3;

        // ★ 2026-09-18 全流程诊断：无条件记账（既有插桩只在 >100ms 时打印 ⇒ 看不到分布）
        WGP.record(WGP.Stage.ENSURE, t1 - t0);
        WGP.record(WGP.Stage.PLACE, placeNanos);
        WGP.endChunk(pos.x, pos.z, t4 - t0);      // 单块总耗时（并可能触发滚动汇总）

        if ((t3 - t2) > 100000000L || placeNanos > 100000000L) {
            LOGGER.info("[PERF] fillFromNoise chunk({},{}): ensure={}ms cells={}ms place={}ms cave={}ms total={}ms",
                pos.x, pos.z,
                (t1-t0)/1000000, (t3-t2)/1000000, placeNanos/1000000,
                caveNanos/1000000, (t4-t0)/1000000);
        }

        // ★ 2026-09-14：本 chunk 已生成完毕 → 释放【出生点预热】的等待。
        //   预热在此之前一直等待（见 GeoGenesisTerrain.preloadSpawnAsync）：
        //   实测并发预热会把首 chunk 从 893ms 拖到 1086ms，正好加长"进度条不动"的窗口。
        terrain.noteChunkGenerated();

        return CompletableFuture.completedFuture(chunk);
    }

    /**
     * 地形列填充：按 cell.height 铺 基岩/深板岩/石/土/表层/水柱。
     * 河谷雕刻与水柱判定均由水文雕刻计划预先写入 cell（cell.height 已含雕刻量，
     * riverType/riverSurfaceY 给出灌水判据），本方法只负责落块，不再二次采样河网。
     *
     * 关键修复（旧版 bug）：
     * - 地表用 {@code y == surfaceY}（surfaceY = floor(height)），不再用 {@code y == (int)height}
     *   整等——小数高度下草层永远铺不上（大面积裸石）。
     * - 海洋列补齐水柱（surfaceY+1 .. 海平面 填水），旧版 else-if 链使海洋无水。
     * - 表层方块随 terrainType/水陆决定：陆地 GRASS+DIRT，海滩/浅水 SAND，深水 GRAVEL。
     */
    private void fillTerrainColumn(ChunkAccess chunk, BlockPos.MutableBlockPos mPos,
                                   int wx, int wz, Cell cell,
                                   boolean hydrologyOn, boolean stableWaterSurface,
                                   int unifiedTopBlock, SurfaceVisualSampler visualSampler) {
        // ★ RTF 范式（2026-08-26）：河谷已由 generateChunk 雕刻回写 cell.height（Zone1-4
        //   平滑谷），此处不再二次雕刻，仅按 waterTable 水面做灌水判定（Streams isStreamBed：
        //   雕刻后地面 < 水面 − 0.5 才灌水；岸坡/漫滩只塑形不上水）。
        double groundY = terrain.clampNaturalSurface(cell.height);
        cell.height = groundY;
        cell.riverSurfaceY = terrain.clampNaturalSurface(cell.riverSurfaceY);
        cell.riverLipY = terrain.clampNaturalSurface(cell.riverLipY);
        boolean riverWall = false;
        int surfaceY = (int) Math.floor(groundY);
        double seaLevel = terrain.seaLevel();

        // 水柱计划与生产探针共用 SurfaceColumnWater（保证水下/水深判据与实际放水同源）。
        SurfaceColumnWater.Plan wp = SurfaceColumnWater.plan(cell, hydrologyOn, unifiedTopBlock,
                seaLevel, groundY, cell.riverSurfaceY, cell.riverLipY);
        boolean riverWater = wp.riverWater();
        double waterTop = wp.waterTop();
        boolean ocean = wp.ocean();
        boolean water = wp.water();
        int waterTopBlock = wp.waterTopBlock();
        int lipBlock = wp.lipBlock();
        int fillTopBlock = wp.fillTopBlock();
        ColumnFacts facts = wp.facts();
        boolean beach = cell.terrainType == TerrainClass.BEACH;

        // 表层与填充块选择（R9：墙顶草皮、墙壁土、河心砾石——DW top/filler/base 语义）
        SurfaceChoice choice = chooseSurface(cell, wx, wz, groundY, waterTop,
                riverWall, riverWater, water, beach, surfaceY, seaLevel, visualSampler, facts);
        BlockState top = choice.top();
        BlockState fill = choice.fill();
        boolean visualSnowTop = choice.visualSnowTop();
        // 水平地层（周期 4 层）：只保留层厚 + 层岩性小数组，零大分配（详见 ColumnRock 注释）。
        ColumnRock rock = prepareColumnRock(cell, seaLevel);
        boolean oreZone = !cell.isWater() && OreVeins.isSeeded()
                && OreVeins.beginColumn(wx, wz);
        boolean caveLinked = oreZone && CaveShape.isSeeded();
        for (int y = getMinY(); y < getMinY() + getGenDepth(); y++) {
            BlockState state = columnStateAt(y, cell, wx, wz, surfaceY, seaLevel,
                    top, fill, water, fillTopBlock, waterTopBlock, stableWaterSurface,
                    rock, oreZone, caveLinked);
            if (state == null) break;
            mPos.set(wx, y, wz);
            chunk.setBlockState(mPos, state, false);
        }

        // 雪线以上铺雪层：isSnow 由 CellGenerator 按 snowLine/纬度/湿度配置统一计算，
        // 与 BiomeClassifier 的垂直带共用同一阈值（消除此前"两套雪线"）。
        if (!water && cell.isSnow && !visualSnowTop) {
            int snowY = surfaceY + 1;
            if (snowY < getMinY() + getGenDepth()) {
                mPos.set(wx, snowY, wz);
                chunk.setBlockState(mPos, SNOW, false);
            }
        }
    }

    /** 水平地层周期（层序循环长度 4）：各层厚度/岩性 + 周期总厚 + 基准 Y（海平面+倾斜）。 */
    private record ColumnRock(int[] th, int[] ord, int period, int base) {
        static final ColumnRock NONE = new ColumnRock(null, null, 0, 0);

        boolean active() {
            return th != null && period > 0;
        }
    }

    /**
     * 预解析本列的【水平地层】周期（T10）：层序垂直循环（y % 周期）+ 区域倾斜 tilt。
     *
     * <p>不建 LUT（曾每列分配 2.7KB 导致 GC 停顿）：只保留 nLay=4 的层厚/岩性小数组，
     * 逐 y 用累减查找（≤4 次比较，零大分配）。仅陆地列构建；海洋列保持元数据为 null。</p>
     */
    private static ColumnRock prepareColumnRock(Cell cell, double seaLevel) {
        if (cell.isWater() || cell.rockSeqPacked == 0) return ColumnRock.NONE;
        final int nLay = StratumField.LAYER_COUNT;
        int[] th = new int[nLay];
        int[] ord = new int[nLay];
        int period = 0;
        for (int i = 0; i < nLay; i++) {
            th[i] = StratumField.thicknessOf(
                    StratumField.thickLevelAt(cell.rockSeqPacked, cell.rockLayer + i));
            int id = StratumField.seqAt(cell.rockSeqPacked, cell.rockLayer + i);
            ord[i] = (id >= 0 && id < ROCK_BLOCKS.length) ? id : -1;   // 越界守卫
            period += th[i];
        }
        // 基准：海平面 + 区域倾斜（tilt 使层界面在区域尺度起伏 = 褶皱）
        int base = (int) Math.round(seaLevel + cell.rockTilt);
        return new ColumnRock(th, ord, period, base);
    }

    /** 取某 Y 的方块状态；返回 null 表示地表/水面以上，列填充可结束。 */
    private BlockState columnStateAt(int y, Cell cell, int wx, int wz, int surfaceY,
                                     double seaLevel, BlockState top, BlockState fill,
                                     boolean water, int fillTopBlock, int waterTopBlock,
                                     boolean stableWaterSurface, ColumnRock rock,
                                     boolean oreZone, boolean caveLinked) {
        if (y == getMinY()) return BEDROCK;
        if (y < surfaceY - 3) return subSurfaceState(y, cell, wx, wz, surfaceY, rock,
                oreZone, caveLinked);
        if (y < surfaceY) return fill;
        if (y == surfaceY) return top;
        if (water && y <= fillTopBlock) return waterState(stableWaterSurface, y, waterTopBlock);
        return null;
    }

    /**
     * 地表下 3 格以下：按水平岩层取岩性，再叠矿脉（成矿带门控 + 可选洞穴联动）。
     *
     * <p>层序周期内用 floorMod 绝对 Y 定位，累减查找层号；矿脉复用同层岩性 ord 零额外采样；
     * 只在 {@code oreZone} 为真且深度窗口内才调用 veinAt。</p>
     */
    private BlockState subSurfaceState(int y, Cell cell, int wx, int wz, int surfaceY,
                                       ColumnRock rock, boolean oreZone, boolean caveLinked) {
        if (!rock.active()) {
            return (y < 0) ? DEEPSLATE : STONE;       // 无岩性数据 / 海洋列
        }
        int local = Math.floorMod(y - rock.base(), rock.period());
        int ord = -1, acc = 0;
        for (int i = 0; i < rock.th().length; i++) {
            if (local < acc + rock.th()[i]) { ord = rock.ord()[i]; break; }
            acc += rock.th()[i];
        }
        BlockState state = ord >= 0 ? ROCK_BLOCKS[ord] : ((y < 0) ? DEEPSLATE : STONE);
        if (oreZone && ord >= 0 && OreVeins.depthInRange(y, surfaceY)) {
            int ore = caveLinked
                    ? OreVeins.veinAtLinked(wx, y, wz, surfaceY, ord, getMinY(),
                            CaveShape.lithoFactor(cell.rockTypeId))
                    : OreVeins.veinAt(wx, y, wz, surfaceY, ord, getMinY());
            if (ore >= 0 && ore < ORE_BLOCKS.length) state = ORE_BLOCKS[ore];
        }
        return state;
    }

    /** 单列表层/填充块选择结果（top = 地表最顶块，fill = 地表下 3 格，visualSnowTop = 分类器雪面标记）。 */
    private record SurfaceChoice(BlockState top, BlockState fill, boolean visualSnowTop) { }

    /**
     * 选择单列的 top / fill 方块（表层与填充块选择 R9：墙顶草皮、墙壁土、河心砾石）。
     *
     * <p>优先使用地表视觉分类器（R004，SurfaceTile 同源）；分类器缺失或判为水而生成侧判陆时
     * 走旧的水床/陡坡/群系/材料覆盖规则兜底。只读状态，不落块。</p>
     */
    private SurfaceChoice chooseSurface(Cell cell, int wx, int wz, double groundY, double waterTop,
                                        boolean riverWall, boolean riverWater, boolean water,
                                        boolean beach, int surfaceY, double seaLevel,
                                        SurfaceVisualSampler visualSampler, ColumnFacts facts) {
        // ★ T11：坡度加噪声抖动（空间相关 ⇒ 有机斑块），阈值不沿等坡度线形成光滑曲线。
        float steepened = cell.gradient
                + (float) (steepJitter(wx, wz) * GRADIENT_JITTER);
        if (visualSampler != null) {
            SurfaceBlockClassifier.Decision vd = visualSampler.decision(wx, wz, facts);
            if (vd != null) {
                return visualChoice(cell, vd, groundY, waterTop, riverWall, riverWater, facts);
            }
        }
        return naturalChoice(cell, wx, wz, groundY, waterTop, riverWall, riverWater, water,
                beach, surfaceY, seaLevel, steepened);
    }

    /**
     * R004 地表视觉分类（SurfaceTile 同源 + 本列最终水柱事实）：分类器接管全部地表列。
     * 水下判据与分类器的 {@code underwater} 同一来源（本列确有实际水块）。
     */
    private SurfaceChoice visualChoice(Cell cell, SurfaceBlockClassifier.Decision visualDecision,
                                       double groundY, double waterTop, boolean riverWall,
                                       boolean riverWater, ColumnFacts facts) {
        BlockState top = visualTopBlock(visualDecision);
        BlockState fill = visualSubsoilBlock(visualDecision, top);
        boolean visualSnowTop =
                visualDecision.surfaceClass() == SurfaceBlockClassifier.SurfaceClass.SNOW;
        boolean visualWaterBed =
                visualDecision.surfaceClass() == SurfaceBlockClassifier.SurfaceClass.WATER_BED;
        if (visualWaterBed) {
            visualSnowTop = false;
            fill = visualSubsoilBlock(visualDecision, top);
        } else if (facts.underwater() || riverWall) {
            visualSnowTop = false;
            if (riverWall) {
                top = GRASS;
                fill = DIRT;
            } else if (riverWater) {
                if (cell.wetland >= 0.45) {
                    top = cell.wetland >= 0.75 ? CLAY_BLK : MUD_BLK;
                } else if (groundY < waterTop - 3) { top = GRAVEL; }
                else if (groundY < waterTop) { top = SAND; }
                else { top = MUD_BLK; }
                fill = top;
            } else {
                top = (groundY <= getSeaLevel() - 3) ? GRAVEL : SAND;
                fill = top;
            }
        }
        return new SurfaceChoice(top, fill, visualSnowTop);
    }

    /** 无视觉分类器时的地表规则：河流/海洋/海滩 → 陡坡裸岩 → 碎石坡 → 群系+材料覆盖。 */
    private SurfaceChoice naturalChoice(Cell cell, int wx, int wz, double groundY, double waterTop,
                                        boolean riverWall, boolean riverWater, boolean water,
                                        boolean beach, int surfaceY, double seaLevel,
                                        float steepened) {
        BlockState top, fill;
        if (riverWall) {
            top  = GRASS;  // 墙顶 = 岸顶草皮（DW：y==repairTopY && originalY<=top+2 → 草）
            fill = DIRT;
        } else if (riverWater) {
            if (cell.wetland >= 0.45) {
                top = cell.wetland >= 0.75 ? CLAY_BLK : DIRT;
                fill = top;
            } else if (groundY < waterTop - 3) { top = GRAVEL; fill = GRAVEL; }   // 河床
            else if (groundY < waterTop) { top = SAND; fill = SAND; }      // 浅岸
            else { top = DIRT; fill = DIRT; }                              // 露出河岸裸土
        } else if (water) {
            top  = (groundY <= getSeaLevel() - 3) ? GRAVEL : SAND;  // 深水砾石 / 浅水沙
            fill = top;
        } else if (cell.isWater()) {
            top  = SAND;                                            // 海面同层干滩
            fill = SAND;
        } else if (beach) {
            top  = SAND;
            fill = SAND;
        } else if (steepened > ROCK_GRADIENT) {
            // 陡坡裸岩：干旱群系按恶地陶瓦色带，非干旱按最浅层岩性出露（T9c/T11）。
            if (BiomeClassifier.surfaceOf(cell) == BiomeClassifier.SurfaceType.SAND) {
                top  = badlandsBlock(cell.gradient);
                fill = top;
            } else {
                int surfOrd = surfaceRockOrd(cell, surfaceY, seaLevel);
                top  = surfOrd >= 0 ? ROCK_BLOCKS[surfOrd] : STONE;
                fill = top;
            }
        } else if (steepened > SCREE_GRADIENT
                && cell.riverNetDischarge >= SCREE_DISCHARGE_MIN * erosionDropsMul()) {
            // T11b 碎石坡：中等坡度 + 汇流门控（沟壑/坡脚高、脊线低），避免石海与山脊碎石。
            top  = screeBlock(wx, wz);
            fill = top;
        } else {
            // 地表方块由群系决定（BiomeClassifier.surfaceOf）；露土群系再按材料粒度细化。
            BiomeClassifier.SurfaceType base = BiomeClassifier.surfaceOf(cell);
            boolean exposed = SURFACE_COVER
                    && (base == BiomeClassifier.SurfaceType.SAND
                            || base == BiomeClassifier.SurfaceType.STONE);
            SurfaceCover.Cover cover = SurfaceCover.classify(cell.material, exposed,
                    SurfaceCover.cellKey(wx, wz));
            if (cover != SurfaceCover.Cover.VEGETATED) {
                top = coverBlock(cover, cell, surfaceY, seaLevel);
                fill = top;                       // 沉积盖层：顶块与下 3 格同材质
            } else {
                switch (base) {
                    case SAND   -> { top = SAND;   fill = SAND; }
                    case STONE  -> {
                        int o = surfaceRockOrd(cell, surfaceY, seaLevel);
                        top = o >= 0 ? ROCK_BLOCKS[o] : STONE;
                        fill = top;
                    }
                    case GRAVEL -> { top = GRAVEL; fill = GRAVEL; }
                    case PODZOL -> { top = PODZOL; fill = DIRT; }
                    default     -> { top = GRASS;  fill = DIRT; }
                }
            }
        }
        return new SurfaceChoice(top, fill, false);
    }

    /** R004 地表分类器：blockId（命名空间字符串）→ 原版方块状态。只映射原版完整方块。 */
    private static BlockState visualTopBlock(SurfaceBlockClassifier.Decision d) {
        String name = d.blockId();
        if (name != null && name.startsWith("minecraft:")) {
            name = name.substring("minecraft:".length());
        }
        return switch (name == null ? "" : name) {
            case "stone" -> STONE;
            case "deepslate" -> DEEPSLATE;
            case "granite" -> GRANITE_BLK;
            case "diorite" -> DIORITE_BLK;
            case "andesite" -> ANDESITE;
            case "tuff" -> TUFF_BLK;
            case "basalt" -> BASALT_BLK;
            case "terracotta" -> TERRACOTTA_BLK;
            case "sandstone" -> SANDSTONE_BLK;
            case "red_sandstone" -> RED_SANDSTONE_BLK;
            case "gravel" -> GRAVEL;
            case "sand" -> SAND;
            case "red_sand" -> RED_SAND;
            case "clay" -> CLAY_BLK;
            case "calcite" -> CALCITE_BLK;
            case "mud" -> MUD_BLK;
            case "packed_mud" -> PACKED_MUD_BLK;
            case "dirt" -> DIRT;
            case "coarse_dirt" -> COARSE_DIRT;
            case "grass_block" -> GRASS;
            case "podzol" -> PODZOL;
            case "moss_block" -> MOSS_BLK;
            case "snow_block" -> SNOW_BLOCK_BLK;
            case "powder_snow" -> POWDER_SNOW_BLK;
            default -> STONE;
        };
    }

    /** 表层下 3 格的填充方块（与 3D 预览 subsoilColor 语义一致：土/沙/岩屑按类别）。 */
    private static BlockState visualSubsoilBlock(SurfaceBlockClassifier.Decision d, BlockState top) {
        return switch (d.surfaceClass()) {
            case CLIFF, SCREE, ALLUVIUM -> top;
            case SOIL, SNOW -> d.blockId() != null && d.blockId().contains("mud") ? top : DIRT;
            case DRY -> d.blockId() != null && d.blockId().endsWith("coarse_dirt") ? DIRT : top;
            case WATER_BED -> top == MUD_BLK || top == CLAY_BLK || top == SAND ? top : GRAVEL;
        };
    }

    /**
     * 每 chunk 用的生产地表视觉采样器：只负责 tile 只读缓存 + 注入运行层雪线；
     * 全部 block→wu 投影/分类统一委托 {@link SurfaceBlockProjector}（唯一生产入口，防 2×2 复发）。
     */
    private static final class SurfaceVisualSampler {
        private final com.geogenesis.worldgen.process.ProcessRuntime runtime;
        private final double hs;
        private final SurfaceBlockProjector projector;
        private final java.util.Map<Long, SurfaceTile> tiles = new java.util.HashMap<>(16);

        private SurfaceVisualSampler(com.geogenesis.worldgen.process.ProcessRuntime runtime,
                                     double hs, int minBlockX, int minBlockZ) {
            this.runtime = runtime;
            this.hs = hs;
            this.projector = new SurfaceBlockProjector(hs, this::tileAt, runtime.context()::snowLineE);
            preload(minBlockX - 4, minBlockZ - 4, minBlockX + 19, minBlockZ + 19);
        }

        private void preload(int x0, int z0, int x1, int z1) {
            // 一次性固定本 chunk 及插值 halo 内的 owner tile 引用（与后续生成顺序无关）。
            int wu0 = (int) Math.floor(x0 / hs);
            int wu1 = (int) Math.floor(x1 / hs);
            int wz0 = (int) Math.floor(z0 / hs);
            int wz1 = (int) Math.floor(z1 / hs);
            int ax0 = Math.floorDiv(wu0, 48) * 48, ax1 = Math.floorDiv(wu1, 48) * 48;
            int az0 = Math.floorDiv(wz0, 48) * 48, az1 = Math.floorDiv(wz1, 48) * 48;
            for (int az = az0; az <= az1; az += 48) {
                for (int ax = ax0; ax <= ax1; ax += 48) {
                    SurfaceTile t = runtime.surfaceTileIfCached(ax, az);
                    if (t != null) tiles.put(ownerKey(ax, az), t);
                }
            }
        }

        static SurfaceVisualSampler create(GeoGenesisTerrain terrain, int minBlockX, int minBlockZ) {
            if (terrain == null) return null;
            if (!com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.surfaceTile")) return null;
            CellGenerator gen = terrain.generator();
            var rt = gen == null ? null : gen.processRuntime();
            if (rt == null) return null;
            double hs = gen.params().horizontalScale();
            return hs > 0 ? new SurfaceVisualSampler(rt, hs, minBlockX, minBlockZ) : null;
        }

        SurfaceBlockClassifier.Decision decision(int blockX, int blockZ, ColumnFacts facts) {
            return projector.decision(blockX, blockZ, facts);
        }

        private SurfaceTile tileAt(int wuX, int wuZ) {
            int ax = Math.floorDiv(wuX, 48) * 48, az = Math.floorDiv(wuZ, 48) * 48;
            long key = ownerKey(ax, az);
            if (tiles.containsKey(key)) return tiles.get(key);
            SurfaceTile t = runtime.surfaceTileIfCached(wuX, wuZ);
            tiles.put(key, t);
            return t;
        }

        private static long ownerKey(int ax, int az) {
            return ((long) (ax / 48) << 32) ^ ((az / 48) & 0xFFFFFFFFL);
        }
    }

    private static BlockState waterState(boolean model,int y,int waterTopBlock) {
        // 瀑布水幕不改；model普通水面用源水，避免无来源level1在原版tick中衰减。
        if(y>waterTopBlock || (!model && y==waterTopBlock))return FLOWING_WATER;
        return WATER;
    }

    // ===== 基础覆写 =====

    @Override
    protected Codec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public int getGenDepth() {
        return worldMaxY() - worldMinY();
    }

    @Override
    public int getSeaLevel() {
        return seaLevelY();
    }

    @Override
    public int getMinY() {
        return worldMinY();
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk,
                                     StructureManager structureManager) {
        // ★ 2026-09-18 全流程诊断：装饰阶段此前【零插桩】—— 而它是实机最重的一段
        //   （树/草/花/矿 + 紫水晶洞/化石 全在这里）。这是离线探针的盲区。
        long tDec = WGP.begin();
        // 委托基类 ChunkGenerator.applyBiomeDecoration —— 原版按本群系的
        // BiomeGenerationSettings 放置【全部】特征：树/草/花/甘蔗、矿、盘状水成细节、
        // 以及 ★紫水晶洞与化石★。
        // ★ 注入的 getter 是过滤版（见构造器 / VanillaDecorationFilter）：
        //   只剔除会打散本地水平岩层的 9 个"岩块团块"特征，其余原样。
        // ★★ 2026-09-16 起【不再自研紫水晶洞】：原版 amethyst_geode 就在本步
        //   （LOCAL_MODIFICATIONS 槽位）生成 —— 证据：1.20.1 datapack
        //   jungle.json 的 features[2] = ["minecraft:amethyst_geode"]，
        //   且它自带 95% 裂纹（`crack.generate_crack_chance=0.95`）、晶芽、分层。
        //   自研 GeodeShape 属重复实现（密度还会翻倍），已删除。
        //   ⚠ 地质门控（只在玄武岩/安山岩）若日后要恢复，正解是
        //     "复用原版 GeodeFeature + 自定义 placement 门控"，而非重写形状。
        // ★ 化石同理：原版 fossil_upper/lower 在 desert / swamp 生成，
        //   而本项目的 BASIN(干旱)→desert、LAKE→swamp ⇒ 已自动获得，无需自研。
        // 地表已由 fillFromNoise 在 NOISE 阶段铺好（草/沙/砾石顶块），
        // 装饰在 FEATURES 阶段叠加，顺序正确。
        acceptanceDecorationTrace("BEFORE_FEATURES", level, chunk);
        // 地表结构若跨到最终水文的内陆水体（河/湖/湿地池）上，整座结构不放置；
        // 否则其 piece 方块会盖掉河流（结构本体直接压河，不只是底座整平问题）。
        StructureManager safeStructures = structureManager == null ? null
                : new WaterSafeStructureManager(structureManager, this);
        super.applyBiomeDecoration(level, chunk, safeStructures);
        placeCustomTrees(level, chunk, structureManager);
        acceptanceDecorationTrace("AFTER_FEATURES", level, chunk);
        WGP.end(WGP.Stage.DECORATE, tDec);
    }

    /**
     * R004 V3：用同一 {@link TreeLayout} 在所有原版有树群系放自研树（原版装饰最后阶段）。
     *
     * <p>锚点只扫当前 chunk ⇒ 每棵树只放置一次，天然无重复；树冠/枝可跨 chunk
     * （FEATURES 的 WorldGenRegion 允许 1 chunk 半径写入），与原版树 feature 同序。
     * 基高取<b>最终高度图</b>（水文雕刻之后）—— 树必须站在最终地形上；
     * 不做"整棵树塞进同一 SurfaceTile"的限制，因此没有 tile 边界无树带。
     * {@code SurfaceTile} 只用于树种的生态输入（坡向/气候/材料）。</p>
     */
    private void placeCustomTrees(WorldGenLevel level, ChunkAccess chunk,
                                  StructureManager structureManager) {
        if (!customTreesEnabled || terrain == null) return;
        var runtime = terrain.generator().processRuntime();
        if (runtime == null) return;
        ChunkPos cp = chunk.getPos();
        int x0 = cp.getMinBlockX(), z0 = cp.getMinBlockZ();
        int x1 = x0 + 15, z1 = z0 + 15;
        if (!chunkHasPilotBiome(level, chunk, x0, z0, x1, z1)) return;
        double hs = runtime.context().definition().terrain().horizontalScale();
        if (!(hs > 0)) return;

        List<BoundingBox> structureBoxes = collectStructureBoxes(level, structureManager, cp);
        int wuX0 = (int) Math.floor(x0 / hs);
        int wuZ0 = (int) Math.floor(z0 / hs);
        int cols = (int) Math.floor(x1 / hs) - wuX0 + 1;
        int rows = (int) Math.floor(z1 / hs) - wuZ0 + 1;
        if (cols <= 0 || rows <= 0) return;

        // 当前 chunk 最多跨 2×2 个 48wu tile；按 owner 缓存，避免逐格加锁查 runtime。
        java.util.Map<Long, SurfaceTile> tileCache = new java.util.HashMap<>(4);
        TreeLayout layout = TreeLayouts.defaultLayout();
        var placements = TreePlacementScanner.scan(wuX0, wuZ0, cols, rows, hs, 0,
                (wx, wz) -> {
                    int ax = Math.floorDiv(wx, 48) * 48;
                    int az = Math.floorDiv(wz, 48) * 48;
                    long ownerKey = ((long) (ax / 48) << 32) | ((az / 48) & 0xFFFFFFFFL);
                    SurfaceTile tile;
                    if (tileCache.containsKey(ownerKey)) {
                        tile = tileCache.get(ownerKey);
                    } else {
                        // ★ 只读已完成 tile：装饰阶段绝不 surfaceAt 补建。
                        //   原版树已在接管群系被过滤；若此 tile 尚未完成，宁可本 chunk
                        //   少几棵树，也不能在区块生成线程同步拉起整块侵蚀/水文。
                        tile = runtime.surfaceTileIfCached(ax, az);
                        tileCache.put(ownerKey, tile);
                    }
                    if (tile == null) return null;
                    double snow = runtime.context().snowLineE(
                            tile.temperature(wx, wz), tile.humidity(wx, wz));
                    return SurfaceVisualAdapter.sample(tile, wx, wz, snow);
                },
                // R007 §2.5：群系 id 只读注入（核心不依赖 MC）；swamp → swamp_oak 等树态解析。
                (wx, wz) -> {
                    int bx = (int) Math.floor(wx * hs);
                    int bz = (int) Math.floor(wz * hs);
                    return surfaceBiomeId(level, bx, bz);
                },
                layout);
        if (placements.isEmpty()) return;
        int avoidedByStructure = 0;
        int placedTrees = 0;
        for (TreePlacement placement : placements) {
            int abx = placement.anchorBlockX();
            int abz = placement.anchorBlockZ();
            if (abx < x0 || abx > x1 || abz < z0 || abz > z1) continue;
            if (!level.hasChunk(abx >> 4, abz >> 4)) continue;
            // 根扎在最终实心地面（OCEAN_FLOOR 语义，不是水面 WORLD_SURFACE），按真实连续水柱复核水深：
            // 与原版 surface_water_depth_filter 同源——允许浅水树，禁止深水湖心树（2026-12-28 沼泽生态）。
            int[] baseInfo = findTreeBase(level, abx, abz);
            if (baseInfo == null) continue;
            int baseY = baseInfo[0];
            int waterDepth = baseInfo[1];
            if (waterDepth > placement.form().maxShallowWaterDepth()) {
                continue; // 水深超过该树形上限（含普通树 0=禁水）：不种在深水/湖面
            }
            if (hasNearbyTrunk(level, abx, baseY, abz)) {
                continue; // 锚点旁已有树干/根（跨 chunk 入侵或邻树）：不叠种/贴干
            }
            String biomeId = surfaceBiomeId(level, abx, abz);
            ResourceLocation biomeLoc = biomeId == null ? null : ResourceLocation.tryParse(biomeId);
            if (biomeLoc == null || !VanillaDecorationFilter.isCustomTreeBiome(biomeLoc)) {
                continue;
            }
            int dy = baseY - placement.baseY();
            if (treeIntersectsStructure(placement, dy, structureBoxes)) {
                avoidedByStructure++;
                continue;
            }
            placedTrees++;
            for (TreeBlock b : placement.blocks()) {
                int by = b.y() + dy;
                if (by < level.getMinBuildHeight() || by >= level.getMaxBuildHeight()) continue;
                BlockPos p = new BlockPos(b.x(), by, b.z());
                BlockState current = level.getBlockState(p);
                // 树干/气根可替换水块（树干穿水而出）及基部土块（根部扎入泥层）；绝不覆盖其他树的树干。
                boolean inFluid = !current.getFluidState().isEmpty();
                if (inFluid && !b.isTrunk()) continue;
                boolean rootIntoGround = b.isTrunk() && by == baseY && current.is(BlockTags.DIRT);
                boolean allowed = current.isAir() || current.canBeReplaced() || rootIntoGround
                        || (!b.isLeaves() && b.isTrunk() && current.getBlock() instanceof LeavesBlock)
                        || (b.isLeaves() && current.getBlock() instanceof LeavesBlock);
                if (!allowed) continue;
                if (level instanceof WorldGenRegion region && !region.ensureCanWrite(p)) continue;
                level.setBlock(p, treeState(b), 2);
            }
        }
        if (STRUCTURE_DEBUG) {
            LOGGER.info("[STRUCTURE] trees chunk({},{}) boxes={} placed={} avoided={}",
                    cp.x, cp.z, structureBoxes.size(), placedTrees, avoidedByStructure);
        }
    }

    /**
     * 收集当前 chunk 周围可能被树冠触碰的结构 piece 包围盒：读 3×3 chunk 的
     * STRUCTURE_REFERENCES（只用于找引用，不触发结构生成）；start 区块必须用
     * {@code require=false} 取，因为 WorldGenRegion 只有当前 chunk ±8，越界 chunk 是合法的。
     */
    private static List<BoundingBox> collectStructureBoxes(WorldGenLevel level,
                                                           StructureManager manager, ChunkPos cp) {
        List<BoundingBox> boxes = new ArrayList<>();
        if (level instanceof WorldGenRegion region) {
            java.util.Set<StructureStart> seen =
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    ChunkAccess refChunk = region.getChunk(cp.x + dx, cp.z + dz,
                            ChunkStatus.STRUCTURE_REFERENCES, false);
                    if (refChunk != null) appendReferencedPieces(region, refChunk, boxes, seen);
                }
            }
            return boxes;
        }
        if (manager != null) {
            for (StructureStart start : manager.startsForStructure(cp, s -> true)) {
                for (StructurePiece piece : start.getPieces()) {
                    boxes.add(piece.getBoundingBox());
                }
            }
        }
        return boxes;
    }

    private static void appendReferencedPieces(WorldGenRegion region, ChunkAccess refChunk,
                                               List<BoundingBox> boxes,
                                               java.util.Set<StructureStart> seen) {
        for (var entry : refChunk.getAllReferences().entrySet()) {
            for (long packed : entry.getValue()) {
                ChunkPos startPos = new ChunkPos(packed);
                ChunkAccess startChunk = region.getChunk(startPos.x, startPos.z,
                        ChunkStatus.STRUCTURE_STARTS, false);
                if (startChunk == null) continue;
                StructureStart start = startChunk.getStartForStructure(entry.getKey());
                if (start == null || !start.isValid() || !seen.add(start)) continue;
                for (StructurePiece piece : start.getPieces()) {
                    boxes.add(piece.getBoundingBox());
                }
            }
        }
    }

    /**
     * 树木与村庄/其他结构重叠保护：用各结构 piece 的实际包围盒做避让。
     * 只跳过与结构包围盒相交的整棵树，不按 chunk 裁剪树冠（保持跨 chunk 一致性）。
     */
    private static boolean treeIntersectsStructure(TreePlacement placement, int dy,
                                                     List<BoundingBox> boxes) {
        if (boxes.isEmpty()) return false;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (TreeBlock b : placement.blocks()) {
            int y = b.y() + dy;
            minX = Math.min(minX, b.x()); maxX = Math.max(maxX, b.x());
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, b.z()); maxZ = Math.max(maxZ, b.z());
        }
        BoundingBox treeBox = new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
        for (BoundingBox box : boxes) {
            if (box.intersects(treeBox)) return true;
        }
        return false;
    }

    /**
     * 地表结构底座/整平（原版 Beardifier 的等价物）。
     *
     * <p>原版 {@code NoiseBasedChunkGenerator} 在 NOISE 阶段把
     * {@code Beardifier.forStructuresInChunk(...)} 加进密度函数；本项目直接写 Cell 高度，
     * 因此改为按结构 rigid piece 的目标地面（bbox.minY + groundLevelDelta）整平/补底座。</p>
     *
     * <p>只处理 surface step + beard_thin/beard_box + RIGID piece：道路（TERRAIN_MATCHING）
     * 继续跟随地形；地下 bury/encapsulate 结构不参与，避免把地表挖到地下。</p>
     */
    private int applySurfaceStructureFoundations(StructureManager manager, ChunkPos pos,
                                                 int baseX, int baseZ, Cell[] cells) {
        if (manager == null || cells == null) return 0;
        final int radius = 12;
        List<FoundationBox> boxes = new ArrayList<>(8);
        for (StructureStart start : manager.startsForStructure(pos, s ->
                s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES
                        && isFoundationDomain(s))) {
            if (start == null || !start.isValid()) continue;
            // 与 FEATURES 阶段 WaterSafeStructureManager 同一判据：覆盖内陆水文水体的 start
            // 不会被放置，NOISE 阶段就不得为它整平地面（否则留下无结构的空底座）。
            if (structureOverlapsInlandWater(start)) {
                if (STRUCTURE_DEBUG) {
                    LOGGER.info("[STRUCTURE] skip foundation over inland water startChunk={}",
                            start.getChunkPos());
                }
                continue;
            }
            int structureTarget = -1;
            for (StructurePiece piece : start.getPieces()) {
                BoundingBox box = piece.getBoundingBox();
                if (!nearChunk(box, baseX, baseZ, radius)) continue;
                int groundY;
                if (piece instanceof PoolElementStructurePiece pep) {
                    if (pep.getElement().getProjection() != StructureTemplatePool.Projection.RIGID) continue;
                    groundY = box.minY() + pep.getGroundLevelDelta() - 1;
                } else {
                    // 非 jigsaw 地表单体结构（沙漠神殿/丛林神庙/雪屋/沼泽小屋/林地府邸）：
                    // 原版无 beard，由我们按结构包围盒的地表均值整平（确定性 B 高度采样）。
                    if (structureTarget < 0) structureTarget = averageSurfaceTarget(start);
                    groundY = structureTarget;
                }
                if (groundY <= getMinY() || groundY >= worldMaxY() - 2) continue;
                boxes.add(new FoundationBox(box, groundY));
            }
        }
        if (boxes.isEmpty()) return 0;
        int modified = 0;
        double maxDelta = 0.0;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                Cell cell = cells[lx * 16 + lz];
                if (cell == null || cell.isHydrologyWater()) continue;
                int wx = baseX + lx, wz = baseZ + lz;
                double bestWeight = 0.0;
                double targetSum = 0.0;
                double weightSum = 0.0;
                int contributors = 0;
                int singleTarget = 0;
                for (FoundationBox fb : boxes) {
                    int dx = Math.max(fb.box.minX() - wx, Math.max(0, wx - fb.box.maxX()));
                    int dz = Math.max(fb.box.minZ() - wz, Math.max(0, wz - fb.box.maxZ()));
                    int d = Math.max(dx, dz);
                    if (d > radius) continue;
                    double w = d == 0 ? 1.0 : smoothstep(1.0 - d / (double) radius);
                    if (w > 0.0) {
                        bestWeight = Math.max(bestWeight, w);
                        targetSum += w * fb.groundY;
                        weightSum += w;
                        contributors++;
                        singleTarget = fb.groundY;
                    }
                }
                if (bestWeight > 0.0 && weightSum > 0.0) {
                    // 单底座保持原来的整数 target（零浮点误差）；多底座重叠区按权重连续混合目标高度，
                    // 旧版取"最大权重者"在权重相等边界会从一座底座的目标直接跳到另一座，产生 2+ 格台阶
                    // （terrain_matching 道路再沿该高度铺路，就表现为道路断崖）。
                    double target = contributors == 1 ? singleTarget : targetSum / weightSum;
                    double prev = cell.height;
                    double next = prev + (target - prev) * bestWeight;
                    if (Math.abs(next - prev) > 1e-6) {
                        modified++;
                        maxDelta = Math.max(maxDelta, Math.abs(next - prev));
                    }
                    cell.height = next;
                    cell.e = terrain.heightCurve().eFromHeightF(next);
                }
            }
        }
        if (STRUCTURE_DEBUG) {
            LOGGER.info("[STRUCTURE] foundation chunk({},{}) boxes={} modified={} maxDelta={}",
                    pos.x, pos.z, boxes.size(), modified, String.format("%.2f", maxDelta));
        }
        return modified;
    }

    /**
     * 地表结构是否压到内陆水文水体：任何 piece 的 footprint 列上存在河流/湖泊/湿地池即冲突。
     * 判定结果按 StructureStart 缓存；按整座结构跳过，保证跨 chunk 决策一致、不留半边结构。
     */
    private boolean structureOverlapsInlandWater(StructureStart start) {
        if (terrain == null || start == null || !start.isValid()) return false;
        Boolean cached = inlandWaterConflictCache.get(start);
        if (cached != null) return cached;
        boolean conflict = false;
        for (StructurePiece piece : start.getPieces()) {
            BoundingBox box = piece.getBoundingBox();
            if (box == null) continue;
            int cx0 = Math.floorDiv(box.minX(), 16), cx1 = Math.floorDiv(box.maxX(), 16);
            int cz0 = Math.floorDiv(box.minZ(), 16), cz1 = Math.floorDiv(box.maxZ(), 16);
            outer:
            for (int cz = cz0; cz <= cz1; cz++) {
                for (int cx = cx0; cx <= cx1; cx++) {
                    Cell[] cells = terrain.peekChunk(cx, cz);
                    if (cells == null) cells = terrain.getChunkCells(cx, cz);
                    if (cells == null || cells.length != 256) continue;
                    int lx0 = Math.max(0, box.minX() - cx * 16);
                    int lx1 = Math.min(15, box.maxX() - cx * 16);
                    int lz0 = Math.max(0, box.minZ() - cz * 16);
                    int lz1 = Math.min(15, box.maxZ() - cz * 16);
                    for (int lz = lz0; lz <= lz1; lz++) {
                        for (int lx = lx0; lx <= lx1; lx++) {
                            Cell cell = cells[lx * 16 + lz];
                            if (cell != null && cell.isInlandHydrologyWater()) {
                                conflict = true;
                                break outer;
                            }
                        }
                    }
                }
            }
            if (conflict) break;
        }
        inlandWaterConflictCache.put(start, conflict);
        if (conflict && STRUCTURE_DEBUG) {
            LOGGER.info("[STRUCTURE] skip surface structure over inland water startChunk={}",
                    start.getChunkPos());
        }
        return conflict;
    }

    private List<StructureStart> filterWaterSafeStarts(Structure structure, List<StructureStart> starts) {
        if (starts.isEmpty() || terrain == null || structure == null
                || structure.step() != GenerationStep.Decoration.SURFACE_STRUCTURES) {
            return starts;
        }
        List<StructureStart> out = new ArrayList<>(starts.size());
        for (StructureStart s : starts) {
            if (s == null || !s.isValid() || !structureOverlapsInlandWater(s)) out.add(s);
        }
        return out.size() == starts.size() ? starts : out;
    }

    /**
     * 交给原版 {@code ChunkGenerator.applyBiomeDecoration} 的结构管理器：只过滤地表结构
     * （SURFACE_STRUCTURES）中覆盖内陆水文水体的 start，其余方法全部委托原管理器。
     */
    private static final class WaterSafeStructureManager extends StructureManager {
        private final StructureManager delegate;
        private final GeoGenesisGenerator owner;

        WaterSafeStructureManager(StructureManager delegate, GeoGenesisGenerator owner) {
            super(null, null, null);
            this.delegate = delegate;
            this.owner = owner;
        }

        @Override
        public StructureManager forWorldGenRegion(WorldGenRegion region) {
            return new WaterSafeStructureManager(delegate.forWorldGenRegion(region), owner);
        }

        @Override
        public List<StructureStart> startsForStructure(ChunkPos pos, Predicate<Structure> predicate) {
            List<StructureStart> starts = delegate.startsForStructure(pos, predicate);
            if (starts.isEmpty() || owner.terrain == null) return starts;
            List<StructureStart> out = new ArrayList<>(starts.size());
            for (StructureStart s : starts) {
                if (s == null || !s.isValid()
                        || s.getStructure().step() != GenerationStep.Decoration.SURFACE_STRUCTURES
                        || !owner.structureOverlapsInlandWater(s)) {
                    out.add(s);
                }
            }
            return out.size() == starts.size() ? starts : out;
        }

        @Override
        public List<StructureStart> startsForStructure(SectionPos section, Structure structure) {
            return owner.filterWaterSafeStarts(structure, delegate.startsForStructure(section, structure));
        }

        @Override
        public void fillStartsForStructure(Structure structure, LongSet positions,
                                           Consumer<StructureStart> consumer) {
            delegate.fillStartsForStructure(structure, positions, consumer);
        }

        @Override
        public StructureStart getStartForStructure(SectionPos section, Structure structure,
                                                   StructureAccess access) {
            return delegate.getStartForStructure(section, structure, access);
        }

        @Override
        public void setStartForStructure(SectionPos section, Structure structure,
                                         StructureStart start, StructureAccess access) {
            delegate.setStartForStructure(section, structure, start, access);
        }

        @Override
        public void addReferenceForStructure(SectionPos section, Structure structure,
                                             long pos, StructureAccess access) {
            delegate.addReferenceForStructure(section, structure, pos, access);
        }

        @Override
        public boolean shouldGenerateStructures() {
            return delegate.shouldGenerateStructures();
        }

        @Override
        public StructureStart getStructureAt(BlockPos pos, Structure structure) {
            return delegate.getStructureAt(pos, structure);
        }

        @Override
        public StructureStart getStructureWithPieceAt(BlockPos pos, ResourceKey<Structure> key) {
            return delegate.getStructureWithPieceAt(pos, key);
        }

        @Override
        public StructureStart getStructureWithPieceAt(BlockPos pos, TagKey<Structure> tag) {
            return delegate.getStructureWithPieceAt(pos, tag);
        }

        @Override
        public StructureStart getStructureWithPieceAt(BlockPos pos, Structure structure) {
            return delegate.getStructureWithPieceAt(pos, structure);
        }

        @Override
        public boolean structureHasPieceAt(BlockPos pos, StructureStart start) {
            return delegate.structureHasPieceAt(pos, start);
        }

        @Override
        public boolean hasAnyStructureAt(BlockPos pos) {
            return delegate.hasAnyStructureAt(pos);
        }

        @Override
        public Map<Structure, LongSet> getAllStructuresAt(BlockPos pos) {
            return delegate.getAllStructuresAt(pos);
        }

        @Override
        public StructureCheckResult checkStructurePresence(ChunkPos pos, Structure structure,
                                                           boolean skipKnownStarts) {
            return delegate.checkStructurePresence(pos, structure, skipKnownStarts);
        }

        @Override
        public void addReference(StructureStart start) {
            delegate.addReference(start);
        }

        @Override
        public RegistryAccess registryAccess() {
            return delegate.registryAccess();
        }
    }

    private record FoundationBox(BoundingBox box, int groundY) {
    }

    /** 底座整平适用的域：beard 自适应（村庄/前哨）+ 非 jigsaw 地表单体结构。 */
    private static boolean isFoundationDomain(net.minecraft.world.level.levelgen.structure.Structure s) {
        StructurePlacementRules.Domain domain =
                StructurePlacementRules.forTraits(StructurePlacementAdapter.traitsOf(s)).domain();
        return domain == StructurePlacementRules.Domain.LAND_ADAPTIVE
                || domain == StructurePlacementRules.Domain.LAND_SURFACE;
    }

    /** bbox 到当前 chunk 的切比雪夫距离是否在底座影响半径内（先过滤，避免遍历全府邸 500+ piece）。 */
    private static boolean nearChunk(BoundingBox box, int baseX, int baseZ, int radius) {
        int dx = Math.max(box.minX() - (baseX + 15), Math.max(0, baseX - box.maxX()));
        int dz = Math.max(box.minZ() - (baseZ + 15), Math.max(0, baseZ - box.maxZ()));
        return Math.max(dx, dz) <= radius;
    }

    /**
     * 结构 footprint 的平均地表高度（top solid Y）。
     * 用 CellGenerator 的确定性 B 高度（不经 chunk 缓存）采样 3×3 网格，
     * 保证跨 chunk 计算结果一致、不依赖区块生成顺序。
     */
    private int averageSurfaceTarget(StructureStart start) {
        if (terrain == null) return heightProfile.seaLevelY();
        BoundingBox box = start.getBoundingBox();
        double hs = terrain.generator().params().horizontalScale();
        if (!(hs > 0.01)) hs = 1.0;
        long sum = 0;
        int n = 0;
        for (int iz = 0; iz < 3; iz++) {
            int z = box.minZ() + (box.maxZ() - box.minZ()) * iz / 2;
            for (int ix = 0; ix < 3; ix++) {
                int x = box.minX() + (box.maxX() - box.minX()) * ix / 2;
                double h = terrain.generator().sampleHeightNonBlocking(x / hs, z / hs);
                if (Double.isFinite(h)) {
                    sum += (long) Math.floor(h);
                    n++;
                }
            }
        }
        if (n == 0) return heightProfile.seaLevelY();
        return (int) Math.round((double) sum / n);
    }

    private static double smoothstep(double t) {
        double x = Math.max(0.0, Math.min(1.0, t));
        return x * x * (3.0 - 2.0 * x);
    }

    /**
     * 取树的最终实心地面与上方连续水深：{baseY, waterDepth}。
     *
     * <p>为什么不用原版 {@code OCEAN_FLOOR} 直接当根点：原版该高度图按 {@code blocksMotion()} 判，
     * <b>原木、树根、菌柄都阻挡运动 ⇒ 会被当成地面</b>，导致后放的树长在先放树的树干上（叠罗汉）。
     * 这里向下跳过一切非自然地物（木头/树叶/植物/菌类/台阶地毯等）直到真正实心地面，最多下 64 blocks。</p>
     */
    private static int[] findTreeBase(WorldGenLevel level, int abx, int abz) {
        int minY = level.getMinBuildHeight(), maxY = level.getMaxBuildHeight();
        int baseY = Math.min(maxY - 1, level.getHeight(Heightmap.Types.OCEAN_FLOOR, abx, abz) - 1);
        BlockState ground = level.getBlockState(new BlockPos(abx, baseY, abz));
        int limit = Math.max(minY, baseY - 64);
        while (baseY > limit && !isTreeGroundBlock(ground)) {
            baseY--;
            ground = level.getBlockState(new BlockPos(abx, baseY, abz));
        }
        if (!isTreeGroundBlock(ground)) return null;
        int waterDepth = 0;
        for (int y = baseY + 1; y < maxY && waterDepth <= 6; y++) {
            if (level.getBlockState(new BlockPos(abx, y, abz)).getFluidState().isEmpty()) break;
            waterDepth++;
        }
        return new int[]{baseY, waterDepth};
    }

    /** 是否为树可扎根的自然地表块（排除原木/树根/树叶/植物/菌柄/雪层以上的非土块）。 */
    private static boolean isTreeGroundBlock(BlockState state) {
        Block b = state.getBlock();
        if (state.isAir() || !state.getFluidState().isEmpty() || !state.blocksMotion()) return false;
        if (state.canBeReplaced()) return false;
        if (b instanceof RotatedPillarBlock || b instanceof LeavesBlock
                || b instanceof BushBlock || b instanceof SaplingBlock || b instanceof VineBlock
                || b instanceof HugeMushroomBlock || b instanceof CactusBlock
                || b instanceof SlabBlock || b instanceof CarpetBlock || b instanceof FlowerPotBlock) {
            return false;
        }
        return !state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES);
    }

    /** 锚点周围 3×3 列、地表上方 4 blocks 内是否已有树干/树根（跨 chunk 入侵树干防叠种）。 */
    private static boolean hasNearbyTrunk(WorldGenLevel level, int abx, int baseY, int abz) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int y = baseY; y <= baseY + 4; y++) {
                    BlockState s = level.getBlockState(new BlockPos(abx + dx, y, abz + dz));
                    if (s.getBlock() instanceof RotatedPillarBlock
                            || s.getBlock() == Blocks.MANGROVE_ROOTS
                            || s.getBlock() == Blocks.MUDDY_MANGROVE_ROOTS) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 读取<b>该列当前地表高度处</b>的群系 id（树形态/地物生态判定的唯一入口）。
     *
     * <p>⚠ 严禁写死 Y（如旧实现 {@code new BlockPos(bx, 64, bz)}）：地表可能是 Y≈162 的高地，
     * Y=64 会落入 {@code DEEP_DARK} 深度带或洞穴群系覆盖，群系映射全部 miss 后跌进气候兜底
     * （2026-12-28 实机：内陆沼泽长出棕榈/椰子树）。</p>
     */
    private static String surfaceBiomeId(WorldGenLevel level, int bx, int bz) {
        int by = level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz);
        var key = level.getBiome(new BlockPos(bx, by, bz)).unwrapKey().orElse(null);
        return key == null ? null : key.location().toString();
    }

    /** 3×3 采样本 chunk 是否至少有一个接管群系；全是海洋/沙漠时跳过整块扫描。 */
    private static boolean chunkHasPilotBiome(WorldGenLevel level, ChunkAccess chunk,
                                              int x0, int z0, int x1, int z1) {
        for (int i = 0; i <= 2; i++) {
            for (int j = 0; j <= 2; j++) {
                int x = x0 + (x1 - x0) * i / 2;
                int z = z0 + (z1 - z0) * j / 2;
                String biomeId = surfaceBiomeId(level, x, z);
                ResourceLocation loc = biomeId == null ? null : ResourceLocation.tryParse(biomeId);
                if (loc != null && VanillaDecorationFilter.isCustomTreeBiome(loc)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** {@link TreeBlock} → 原版方块状态（原木轴、树叶 decay distance/persistent）。 */
    private static BlockState treeState(TreeBlock b) {
        String key = b.block() + '|' + b.axis() + '|' + b.leafDistance();
        return TREE_STATE_CACHE.computeIfAbsent(key, ignored -> {
            ResourceLocation id = ResourceLocation.tryParse(b.block());
            Block block = id == null ? null : BuiltInRegistries.BLOCK.get(id);
            BlockState state = block == null ? Blocks.AIR.defaultBlockState() : block.defaultBlockState();
            if (b.isTrunk() && state.hasProperty(RotatedPillarBlock.AXIS)) {
                state = state.setValue(RotatedPillarBlock.AXIS, switch (b.axis()) {
                    case "x" -> Direction.Axis.X;
                    case "z" -> Direction.Axis.Z;
                    default -> Direction.Axis.Y;
                });
            }
            // mangrove_roots 默认 waterlogged=true；陆地/湿土上直接放默认态会额外造水，统一关掉。
            if (b.block().endsWith("mangrove_roots")
                    && state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)) {
                state = state.setValue(
                        net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, false);
            }
            if (b.isLeaves() && state.hasProperty(LeavesBlock.DISTANCE)) {
                state = state.setValue(LeavesBlock.DISTANCE,
                                Math.min(7, Math.max(1, b.leafDistance())))
                        .setValue(LeavesBlock.PERSISTENT, false);
            }
            return state;
        });
    }

    // #region agent log: G48-D one-column phase evidence, isolated acceptance only
    private void acceptanceDecorationTrace(String stage, WorldGenLevel level, ChunkAccess source) {
        if (!Boolean.getBoolean("geogenesis.acceptance"))return;
        var pos=source.getPos();
        if (Math.abs(pos.x+37)>1 || Math.abs(pos.z-36)>1 || !level.hasChunk(-37,36))return;
        var target=level.getChunk(-37,36,net.minecraft.world.level.chunk.ChunkStatus.EMPTY,false);
        if (target!=null)acceptanceWaterTrace(stage+" source="+pos+" thread="+Thread.currentThread().getName(),
                target, terrain.peekChunk(-37,36));
    }
    private void acceptanceWaterTrace(String stage, ChunkAccess chunk, Cell[] cells) {
        if (!Boolean.getBoolean("geogenesis.acceptance") || chunk.getPos().x != -37 || chunk.getPos().z != 36)return;
        var p = new BlockPos(-588,64,580);
        var cell = cells == null || cells.length <= 4 * 16 + 4 ? null : cells[4 * 16 + 4];
        String message = "G48-D stage="+stage+" state="+chunk.getBlockState(p)+" below="+chunk.getBlockState(p.below())
                +" above="+chunk.getBlockState(p.above())+" cell="+(cell==null?"missing":cell.height+","+cell.riverSurfaceY);
        LOGGER.info("[ACCEPT-PHASE] {}",message);
        try {
            java.nio.file.Files.writeString(
                    java.nio.file.Path.of("debug-agent.log"),
                    message+System.lineSeparator(),java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.APPEND);
        } catch (java.io.IOException failure) { LOGGER.warn("acceptance phase log failed",failure); }
    }
    // #endregion

    @Override
    public void applyCarvers(WorldGenRegion level, long seed, RandomState random,
                              BiomeManager biomeManager, StructureManager structures,
                              ChunkAccess chunk, GenerationStep.Carving carving) {
        // 洞穴已在 fillFromNoise 中使用同一份 Cell[] 雕刻，避免依赖可淘汰的 chunk 缓存。
    }

    @Override
    public void buildSurface(WorldGenRegion level, StructureManager structures,
                              RandomState random, ChunkAccess chunk) {
        // fillFromNoise 已直接设置顶层方块
        // ★ 2026-09-18：本实现为空 ⇒ 记账恒为 0，但保留探针以证明"它确实不耗时"
        //   （若未来在此加逻辑，profiler 会自动显现，不必再改插桩点）
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion level) {
        // ★ 2026-09-16：接回原版「世界生成时的初始动物生成」。
        //   此前为空实现 ⇒ 相比 NoiseBasedChunkGenerator 少了这一次批量生成
        //   （被动生物偏少）。此处**完全照搬原版做法**（NoiseBasedChunkGenerator
        //   同名方法：取本 chunk 中心上方所在群系 → 按 decorationSeed 播种 →
        //   交给原版 NaturalSpawner 处理生成规则），零新方块/物品。
        //   ⚠ 原版用 NoiseGeneratorSettings.disableMobGeneration() 做门控，
        //     本项目无该设置 ⇒ 恒定启用；若要开关，应走 GeoGenesisConfig。
        ChunkPos chunkPos = level.getCenter();
        Holder<Biome> biome = level.getBiome(
                chunkPos.getWorldPosition().atY(level.getMaxBuildHeight() - 1));
        WorldgenRandom random =
                new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        random.setDecorationSeed(level.getSeed(), chunkPos.getMinBlockX(), chunkPos.getMinBlockZ());
        NaturalSpawner.spawnMobsForChunkGeneration(level, biome, chunkPos, random);
    }

    // ===== 可选覆写（世界预设显示） =====

    @Override
    public void addDebugScreenInfo(List<String> info, RandomState random, BlockPos pos) {
        // 调试屏幕信息（可选）
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type,
                              LevelHeightAccessor levelHeightAccessor,
                              RandomState randomState) {
        // ★ 2026-09-11 P0-1 止血 + 2026-12-25 确定性收口：原走 terrain.sampleCell →
        //   getChunkCells → 冷侵蚀 tile（400~719 ms/次），而 STRUCTURE_STARTS 早于 NOISE
        //   ⇒ 世界生成卡死。现走【确定性 B 面高度】：同坐标无论 chunk 是否缓存都返回同一
        //   B 高度（seed+params+profile），绝不触发侵蚀 tile、绝不按缓存改值。
        try (var diag = WorldGenProfiler.stutterEnabled()
                ? com.geogenesis.diagnostics.FrontendAttribution.begin("getBaseHeight") : null) {
            if (diag != null) {
                diag.runtime("terrain=" + (terrain == null ? "none" : System.identityHashCode(terrain)));
                diag.outcome(terrain == null ? "noTerrainFallback" : "heightQuery");
            }
            double h = terrain != null ? terrain.sampleHeightNonBlocking(x, z) : getSeaLevel();
            // 与 fillTerrainColumn 同口径：地表方块在 floor(h)，first-free 高度 = floor(h)+1。
            // 不能用 round(h)：h 小数 ≥0.5 时会比实际高 1 格，结构整体悬空。
            return (int) Math.floor(h) + 1;
        }
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z,
                                      LevelHeightAccessor levelHeightAccessor,
                                      RandomState randomState) {
        try (var diag = WorldGenProfiler.stutterEnabled()
                ? com.geogenesis.diagnostics.FrontendAttribution.begin("getBaseColumn") : null) {
            if (diag != null) {
                diag.runtime("terrain=" + (terrain == null ? "none" : System.identityHashCode(terrain)));
                diag.outcome(terrain == null ? "noTerrainFallback" : "columnQuery");
            }
            return baseColumnObserved(x, z);
        }
    }

    private NoiseColumn baseColumnObserved(int x, int z) {
        // 同 getBaseHeight：确定性 B 面高度，绝不触发侵蚀 tile（详见上方注释）
        double h = terrain != null ? terrain.sampleHeightNonBlocking(x, z) : getSeaLevel();
        int iy = (int) Math.floor(h) + 1;
        BlockState[] states = new BlockState[getGenDepth()];
        for (int i = 0; i < getGenDepth(); i++) {
            int y = getMinY() + i;
            if (y <= iy - 1) states[i] = y < 0 ? DEEPSLATE : STONE;
            else if (y < getSeaLevel()) states[i] = WATER;
            else states[i] = AIR;
        }
        return new NoiseColumn(getMinY(), states);
    }
}
