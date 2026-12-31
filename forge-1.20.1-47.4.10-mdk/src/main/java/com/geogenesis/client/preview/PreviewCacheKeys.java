package com.geogenesis.client.preview;

import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.hydrology.model.ModelHydrologyProvider;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.surface.PostProcess;
import com.geogenesis.worldgen.surface.WeatheringField;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.TerrainParams;

/**
 * 预览磁盘缓存的唯一键源。
 *
 * <p>游戏内配置屏与独立预览窗口必须用同一个键：参数、配置指纹、水文策略、
 * 地形算法/高度剖面、侵蚀开关、后处理位与 schema 版本共同隔离缓存。
 * 此前公式写在 {@link PreviewDisplay} 私有方法里，独立窗口无法复用 ⇒ 两条链的
 * 磁盘缓存天然不共享。抽到这里后两个应用层窗口调用同一个函数，游戏内行为不变。</p>
 */
public final class PreviewCacheKeys {
    /**
     * 预览缓存 schema。改动地形/水文/后处理默认产出时必须递增。
     * <p>223（2026-12-16）：v2 高度曲线改 512 预算（surfaceMaxY 400→496、陆地斜率不再沿用 320）；
     * 风场改为纬向带方向 + 气压调速度；群系气候改为区域/局地混合并加入强风变体。</p>
     * <p>224（2026-12-23）：新增 B 场 {@code wetland} 潜力 → 原版沼泽/红树林沼泽群系可达。</p>
     * <p>225（2026-12-23）：海滩群系改为 B 场几何判定（低海拔 PLAIN），恢复 beach/stony_shore/snowy_beach。</p>
     * <p>226（2026-12-23）：W4b 海岸过程（waveEnergy/shoreWetness 调制水蚀/风蚀，默认开；
     * {@code -Dgeogenesis.coastalProcess=false} 为 A/B 关闭臂）。</p>
     * <p>227（2026-12-23）：V2 默认改为自由海岸高度（去固定 c 海岸锚/浅滩地板），
     * B 高度整体变化；旧固定海岸臂为 {@code -Dgeogenesis.freeCoast=false}。</p>
     * <p>228（2026-12-23）：按用户剖面反馈，海岸斜率过渡带 0.10e→0.02e（消除固定浅台），
     * 独立起伏改为 e 空间三档（不再被海侧米→e 压缩）；自由海岸 B 高度再变。</p>
     * <p>229（2026-12-23，P0+P1）：统一 e 空间高度尺度——自由基面改 C¹ Hermite（无固定
     * c 折点）、HeightCurve 改斜率积分（过渡带 ±0.12e，无导数下凹）、独立起伏改为
     * 6-octave fBm（4000→~78wu、pers 0.70、总幅 0.38e）+ 两级域扭曲；
     * 去掉旧分段压缩与线性浅台。</p>
     * <p>230（2026-12-23，P2）：解除侵蚀核 {@code max(eB,-0.05)} 海床钳制并加
     * {@code seaAtten=exp(-depth/0.08)} 入海逐步衰减；V2 海陆局部权重改由高度域
     * {@code base.eBase} 派生（不再读 c）；P 层高度再变。</p>
     * <p>231（2026-12-24）：{@code V2ReferencePlanet.Simplex3} 在 simplex 面附近将
     * 非共享角贡献平滑归零，消除固定 {@code z=0} 采样时 x/整数（1500wu 周期）的人为竖线；
     * B 场面附近微小变化，P 层随之变化。</p>
     * <p>232（2026-12-24）：邻区 pass-1 粗格 B 代理切为默认开（W4 四窗口目检后）；
     * 局部河缘/端口种子有微差，水文产出变化。</p>
     * <p>233（2026-12-25）：V2 物性/年龄改由活跃 V2 链派生（age=构造年龄代理，crust=V2 实际陆壳），
     * B 海床丘陵幅度随年龄变化，B 高度与水文随之变化。</p>
     * <p>234（2026-12-25）：V2 岩性/地层/侵蚀硬度改用 V2 域扭曲构造采样（与高度/地壳同源），
     * 岩性带沿真实扭曲板界分布，抗蚀变化传导到 P 层高度/材料。</p>
     * <p>235（2026-12-25）：V2 非汇聚洋壳岩序改按 V2 年龄选（年轻洋脊玄武岩 vs 老洋壳沉积盖层），
     * 洋壳层厚随年龄调制；陆壳岩序/层厚不变。</p>
     * <p>236（2026-12-25）：V2 站点类型布局改用与高度/地壳同源的扭曲板界（默认开），
     * 类型份额/局部高度随真实构造带对齐。</p>
     * <p>237（2026-12-25）：删除 legacy-320 高度兼容分支；所有 profile 统一走 V2 链，
     * 自定义 HeightProfile 的高度映射从此与 V2 基底/类型布局同源。</p>
     * <p>238（2026-12-26）：湖岸贴岸连通扩张（{@code -Dgeogenesis.lakeShoreFlood}，默认开；
     * {@code =false} 为 A/B 关闭臂）——低于湖面的非河块经 4 邻连通到基准湖、且并入后不新增任何
     * 外露（自身水块不露、不把邻格干墙换成落差墙）才并入湖，消除湖岸 1~3 块的直立水墙；
     * 迭代到不动点，湖面积小幅增加。</p>
     * <p>239（2026-12-26）：河面岸顶约束（{@code -Dgeogenesis.riverTopCap}，默认开；{@code =false}
     * 为 A/B 关闭臂）——河格整数水面高过 4 邻干格整块顶面 1 块时把该格水面压到岸顶（与岸齐平），
     * 消除河道 1 块直立干墙；只改水面不改河格掩码。</p>
     * <p>240（2026-12-27）：湿地丘-洼（{@code -Dgeogenesis.wetlandPools}，默认开；{@code =false}
     * 为 A/B 关闭臂）——湿地平坦低地叠加多尺度洼坑（BaseWorldSampler.wetlandHollow），
     * 由块级逃逸高程 minimax 积水（ShoreFloodBuilder#buildWetlandPools → ColumnPlan.pool/plain drop）
     * 蓄水；河/湖基线几何不吃洼深；删除旧"湿地水膜"补丁（applyWetlandWater/writeWetlandSurface）。</p>
     * <p>241（2026-12-28）：湿地积水坑形态修正——洼坑改大/中/小三尺度 40/20/10 blocks（去掉
     * 3 wu 高频小坑）；积水种子洼深下限 0.5 blocks、连通面积下限 4 blocks（消除 1~2 格水点噪点）。
     * 产出（湖/坑格）变化：清预览磁盘缓存。</p>
     * <p>242（2026-12-28）：地表投影改按 MC block 坐标逐块连续采样（SurfaceVisualAdapter.sampleBlock /
     * SurfaceBlockClassifier.classifyAtBlock / CellGenerator 材料双线性）——消除 1wu=2方块时的
     * 2×2 材质方格；树群系采样改读地表高度、palm 仅沿海、热带湿地仅滨海低地才 mangrove_swamp、
     * 树锚点块级化。地表材质/树分布/群系变化，清预览磁盘缓存。</p>
     * <p>243（2026-12-28）：修复 242 引入的新网格伪影——坡度改为先整数 wu 节点差分再插值坡度值
     * （去掉对分段线性 groundY 直接差分造成的锯齿坡度），连续材料跨 tile 双线性；
     * 水下/水深改由本列实际落块水柱（ColumnFacts）决定，不再用 wu 聚合掩膜 2×2 扩水；
     * 湿地池水床改 mud/clay。地表材质/雪面变化，清预览磁盘缓存。</p>
     * <p>244（2026-12-28）：地表材质物理分类升级 + 沼泽浅水生态——坡度保持阈值（碎石坡/陡崖回归陡坡，
     * 土壤随坡度缓降，冲积限定近水/低洼，零材料兜底 dirt 而非 gravel），wetland 场进入材质分类产出
     * mud/clay/moss；树态增加浅水深度上限（swamp_oak 1.6 / mangrove 4.0 blocks，按原版量级），树锚点
     * 取 OCEAN_FLOOR 实地并按真实连续水柱复核水深，树干/气根可穿水，红树支柱根改 mangrove_roots。
     * 地表材质与树分布变化，清预览磁盘缓存。</p>
     * <p>245（2026-12-28）：修填水缺口 + 树距/防叠罗汉/根系 + 材质取色与岩层条带——河 fillWater 列同整数层
     * 压到水面层之下（修 0 水块干梁）；树候选改确定性优先级最小树距竞争、自然地表块根点过滤、
     * 拒绝邻域已有树干，沼泽树根盘、红树气根用 mangrove_roots；裸岩读 rockSeqPacked 岩层序列随海拔分带，
     * 页岩改 stone、灰岩用 calcite，碎石坡多岩块同色混配 + 类别软过渡。地表/树产出变化，清预览缓存。</p>
     * <p>246（2026-12-28）：灌水列整数水块对齐移到盆地沉积之后（alignFloodedWaterColumns）——修掉
     * 沉积把 lake/pool 床抬回水面整数层导致 0 水块干梁（截图 (-1023,982) 窗 787 列 → 0）。床高变化。</p>
     * <p>247（2026-12-28）：坡度阈值按 MC 可玩尺度放宽（碎石坡 0.38→0.55、裸岩 0.65→0.85，土被随坡缓降），
     * 湿地群系加“近海低地/局部洼地 + 坡度”门槛（不再按绝对 e<0.28 把 Y≈121 山腰算低地），
     * 材质加雪线高度带，风蚀加迎风/脊线暴露与背风遮蔽因子。群系/地表/风蚀产出变化，清预览缓存。</p>
     * <p>248（2026-12-28）：群系气候两极化 + 沼泽水潭同源门控——
     * ① `BaseWorldSampler.applyBiomeClimateOverlay`（仅 Cell/群系/展示，独立纬度尺度
     * `BIOME_LATITUDE_SCALE=1000 wu`，不改物理降水/侵蚀 6000 wu 周期）重算 temperature/humidity/
     * biomeType/snowLine，并在 humidity 上叠加纬向降水廓线项形成干/湿两极；② 湿地积水坑闸门与
     * 沼泽群系共用 `WETLAND_BIOME_THRESHOLD=0.03`（0.03→0.15 平滑满幅），不再出现群系是沼泽但无水潭。
     * 群系/水产出变化。</p>
     * <p>249（2026-12-28）：湖泊规则修正（用户口径：湖泊必须有河流汇入，湖面由河流大小/条数决定）——
     * ① 撤回 248 的“实际湖深不足 1 block 抬到最低可见深度”兜底（违反水量平衡）；
     * ② `HydrologyPipeline.buildDischarge` 入湖账本只计盆地外河道格流量（`res.channel()`），
     * 不再给盆地内每格记本地径流；无河道来水 ⇒ inflow=0 ⇒ 干涸；
     * ③ 生产湖求解 `assumeFullWhenUnfed(false)`，取消无来水按满湖发布。湖泊/水量产出变化。</p>
     * <p>250（2026-12-29）：河湖一体 + 边界带借表——`ShoreFloodBuilder.flood` 允许低于湖面的河列并入
     * 湖面（河湖一体，消除湖内河槽沟与 1~3 块直立落差墙）；`decideColumn` 邻区并集不再因本区已有
     * 河命中（half > 0）而跳过借表，借来的邻区湖也按本地地形做块级湖缘精修；`capRiverTops` 跳过已
     * 并入湖的河格。湖/河掩码与水面产出变化。</p>
     * <p>251（2026-12-29）：核心缓存键去碰撞——`ContinentField`/`V2ContinentLobeFields`/
     * `V2ArcIslandFields`/`V2HotspotIslandFields`/`V2HotspotChainField` 的格点缓存键原为异或哈希
     * （如 `mix64(gx*C1 ^ gz*C2 ^ seed)`），非单射：`(-a,b)` 与 `(a,-b)` 等不同格常同 key，
     * 缓存命中会返回镜像/邻格内容，地形随采样顺序与预热漂移（同种子冷/热启动不一致）。
     * 键改为坐标一一打包后地形 B/P 与水文产出整体变化。</p>
     * <p>252（2026-12-29）：水面最高方块对齐 MC 原版 {@code y < level} 口径（海平面 63 的最高水方块
     * 由此前 63 改为 62；湖/河/湿地/湖岸约束同口径）；同时修正原版 {@code getBaseColumn} 的水柱上界。</p>
     * <p>253（2026-12-29）：结构底座不再整平水文水体列（河/湖）并刷新 SurfaceTile 地面事实；
     * FEATURES 阶段过滤覆盖内陆水文水体的地表结构 start（海洋结构不拦）；自研树水平伸展约束到
     * 可写入半径内，浅水树不进入河流。</p>
     * <p>254（2026-12-30）：水面/水柱改最近整数顶面量化（修复河口 63.05 与海面 63.0 之间
     * 整格错位、河水向海面/滩地溢流）；海洋列只认放得下海面最高水块的列，贴海面干滩铺沙；
     * 岸顶约束/洪泛表代表水面同步。</p>
     * <p>255（2026-12-30）：水文海格/河口掩码改用实际海面水块阈值 {@code seaMaskLevel()}
     * （地面 &lt; 最高水块才放得下海水），河网/骨架不再在旧岸线（干滩）提前截止，沿 XZ 延伸到真实海面。</p>
     * <p>256（2026-12-30）：河道列水面新增沿 parent 链传播的粗格河道侵蚀最小上限（riverCap），
     * 消除逐列 {@code min(eroded, surface)} 跟随河床微起伏导致的下游方向抬升，仍保持 ≤ 本列侵蚀地面。</p>
     * <p>257（2026-12-30）：新增河口水文过渡（RiverMouthTransition）：按沿 parent 到海距离渐隐河床深度，
     * 河口段水面统一到 ≥ 海平面的同一水面口径（下切与灌水同层），消除河道入海处深度一刀切/口径错位。</p>
     * <p>258（2026-12-30）：riverCap 改为 SegmentIndex 段级统一并按折线实际流向传播（含 JOIN/bridge），
     * 修复相邻河格（同段/连续段）水面不一致导致的可见抬升台阶。</p>
     * <p>259（2026-12-30）：入海折线末端新增河口宽度形态（RiverMouthMorphology）：
     * 以河口前 64 blocks 内最大半宽为基准，最后 {@code RIVER_MOUTH_WIDEN_BLOCKS=32 blocks}
     * 内按 smoothstep 展宽到 ×2，受节点 widthLimits / maxHalf 钳制；河宽产出变化。</p>
     * <p>260（2026-12-31）：河湖交界回水修复：ShoreFloodBuilder.riverTop 第二遍纳入 riverCap，
     * 贴岸洪泛允许低于湖面的河列并入湖面，decideColumn 保留河道雕刻并把发布水面抬到湖面；
     * 修复用户坐标 `(385,721)` 河面 103.433 vs 湖面 104.568 的 1 块落差墙。</p>
     * <p>261（2026-12-31）：跨 region 河面接缝修复：decideColumn 邻区段命中列应用邻区段级
     * {@code Hit.riverCap}（并回退邻区粗格 cap），修复 `(900,1023)` 74.002 vs `(900,1024)`
     * 78.288 的 4.28 格断崖及同窗 0.2 格横向台阶。</p>
     * <p>262（2026-12-31）：短河近湖过滤：生产骨架移除总长度与到最近湖格距离均 ≤64 blocks
     * 的短 trace（`DeterministicSkeleton.filterShortNearLake`），重建 rivers/ports/exitSeeds；
     * region(1,1) 实测 53→42 traces（dropped=11）。</p>
     * <p>263（2026-12-31）：内陆河床海床下限——河面高于海平面时床面不得切到海面最高水块以下，
     * 避免落块层按床面把内陆河列误判海洋、灌到海平面，形成 top 62 vs top 64 的体素水墙；
     * 河床深度与近海河列产出变化，清预览磁盘缓存。</p>
     * <p>264（2026-12-31）：短河近水体过滤——距离掩码并入海格（lakeMask ∪ seaMask），
     * 入海短河与近海短河同样按长度 ≤64 blocks 移除；河网产出变化，清预览磁盘缓存。</p>
     * <p>265（2026-12-31）：移除 `freeReliefE` 的两级域扭曲（SCHEMA 229 引入，幅度过大导致
     * 地形大图出现沿流向的带状扭曲）；自由起伏改直接采样 6-octave fBm，地形产出变化，清缓存。</p>
     * <p>266（2026-12-31）：结构生成修复——① 新增结构覆盖范围群系校验（每个 piece 中心+四角
     * 地表群系须属于 structure.biomes()，避免大结构跨出允许群系斑块）；② `applySurfaceStructureFoundations`
     * 跳过会被 FEATURES 水体过滤的 start（消除只有整平底座没有结构的空平台）；③ 多底座重叠区
     * 目标高度改按权重连续混合（修复相邻列在底座目标间跳变导致 terrain_matching 道路 2+ 格断崖）。
     * 结构/地形产出变化，清预览磁盘缓存；水文列未变，`MODEL_OUTPUT_VERSION` 保持 265。</p>
     * <p>267（2026-12-31）：统一单一气候源（删除 `applyBiomeClimateOverlay` 视觉专用气候）——
     * 把原 overlay 的纬度尺度（1000 wu）、湿度 ITCZ 廓线并入 `BaseWorldSampler.sample` 物理气候，
     * 温度/湿度/降水/群系/地表材质/植被/风化/侵蚀/水文共用同一套气候；`latitudeScale` 默认
     * 6000→1000 wu。同时对齐 desert 群系与配色（参考 wegener DESERT/TEMPERATE_STEPPE 分温）：
     * 只有温度 ≥ `ClimateThresholds.tempHot()` 的干热区才落 `desert` 并铺沙/红沙/陶瓦；
     * 温凉干旱区落 `plains`/`windswept_hills`（粗土/草）⇒ 不再在草坡上生成沙漠村庄。
     * 群系分布/地形/侵蚀/水文与地表上色整体按新气候重算，清预览磁盘缓存。</p>
     */
    public static final int SCHEMA_VERSION = 267;

    private PreviewCacheKeys() { }

    /** 与 {@code PreviewDisplay.cacheSchemaHash} 原公式逐位相同。 */
    public static long of(TerrainParams params, GeoGenesisTerrain terrain) {
        long cfg = GeoGenesisConfig.configFingerprint();
        long strategy = ModelHydrologyProvider.outputStrategyFingerprint();
        long algorithm = terrain.usesMorphBase() ? 2L : 0L;
        long height = terrain.heightCurve().profile().hashCode();
        long terminal = ProcessContext.terminalDepositDefault() ? 1L : 0L;
        long regolith = ProcessContext.regolithErosionDefault() ? 1L : 0L;
        long flatCoverage = ProcessContext.flatCoverageDefault() ? 1L : 0L;
        long climate = ProcessContext.erosionClimateDefault() ? 1L : 0L;
        long hash = (((((((params.hashCode() * 31L + cfg) * 31L + strategy) * 31L + algorithm) * 31L
                + height) * 31L + terminal) * 31L + regolith) * 31L + flatCoverage) * 31L
                + SCHEMA_VERSION;
        long post = (PostProcess.ON ? 1L : 0L)
                + (ProcessContext.surfaceTileDefault() ? 2L : 0L)
                + (ProcessContext.windErosionDefault() ? 4L : 0L)
                + (ProcessContext.grainTransportDefault() ? 8L : 0L)
                + (ProcessContext.basinSedimentDefault() ? 16L : 0L)
                + (WeatheringField.DRY_SAND_SUPPLY ? 32L : 0L)
                + (PostProcess.on("geogenesis.surfaceCover") ? 64L : 0L)
                + (ProcessContext.coastalProcessDefault() ? 128L : 0L)
                // 自由海岸（默认）/旧固定海岸臂隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain.FREE_COAST ? 256L : 0L)
                // V2 物性来源（默认 V2；=false 回退 legacy）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2CrustPropertiesEnabled() ? 512L : 0L)
                // V2 岩性构造采样（默认扭曲；=false 回退原始）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2RockTectonicEnabled() ? 1024L : 0L)
                // V2 洋壳年龄岩序（默认 V2；=false 回退 btype）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2RockSequenceEnabled() ? 2048L : 0L)
                // V2 站点类型布局扭曲板界（默认开；=false 回退未扭曲）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain.SITE_LAYOUT_WARPED ? 4096L : 0L);
        hash = hash * 31L + post;
        return climate != 0L ? hash * 31L + 1L : hash;
    }
}
