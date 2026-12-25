package com.geogenesis.worldgen.erosion;

import com.geogenesis.worldgen.terrain.TerrainScale;

import java.util.function.Supplier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * 本地确定性液滴侵蚀引擎 —— 多尺度层叠 + 容量侵蚀/沉积 + 局部 cascade 级联。
 *
 * <p><b>升级概要（相对备份基线）</b>：
 * <ul>
 *   <li><b>多尺度层叠</b>（C/M/F，半径/寿命/密度不同）：宏观山谷→中脊→微冲沟。</li>
 *   <li><b>容量公式</b>：当前实际为 {@code c_eq=(1+ENTRAINMENT·flowGate)·max(0,-dh)·seaAtten}，
 *       其中 {@code flowGate=ld/(ld+4)}、{@code seaAtten=0.92^入海步数·exp(-depth/0.08)}
 *       是入海逐步衰减（岸线=1，越深越远→0）；<b>不存在 localCharge 正反馈</b>
 *       （该键 2026-11-07 已删除，旧注释不得再引用）。</li>
 *   <li><b>局部 cascade 级联</b>：侵蚀后对 8 邻居按高度差做 settling，平滑河床底部。</li>
 *   <li><b>2026-08-14 河流系统整体清除</b>：StreamTracer/河流雕刻/水面棘轮/河道填水/河流配置
 *       全部移除。侵蚀液滴自身 = 地形刻画（含沟谷），discharge 场（res.discharge）保留为
 *       侵蚀副产品，待河流系统重构时作为单一流量数据源。</li>
 *   <li>其余无缝机制（本地算子 + 确定性逐区块播种 + 双平滑抹微断裂）全部保留。</li>
 * </ul>
 *
 * <p><b>无缝原理（不变）</b>：
 * 某点侵蚀结果只取决于它周围一小圈笔刷邻域（R_MAX=8）与下落液滴轨迹；
 * 对提取中心 16×16 而言，笔刷邻域全落在 tile 的 border 内 → 结果只与世界坐标有关，
 * 与"用哪个 tile 算"无关 → 两相邻 tile 算出来一致 → 无缝（仅 smoothing 边缘微断裂）。
 * 关键：液滴 <b>按 chunk 哈希确定性播种</b>，spawn 世界坐标 = tileOrigin + (chunkX*16 - tileOrigin) + offX，
 * tileOrigin 抵消 → 诞生世界坐标固定，轨迹是高度场的确定性函数 → 无缝。</p>
 */
public class ErosionEngine {

    private final Supplier<ParticleErosionParams> runParams;
    private final int smoothingParallelism;
    /**
     * K1 只读诊断：默认关闭（{@code -Dgeogenesis.erosionDiag=true} 开启）。
     * 只累计计数/耗时，不跳过任何笔刷、不改变数值顺序；开启时允许少量计时开销。
     */
    public static final boolean DIAG = "true".equals(System.getProperty("geogenesis.erosionDiag"));
    public long diagGridNs, diagSpawnNs, diagSmoothNs, diagBrushNs, diagCascadeNs;
    public long diagZeroDeltaLoops, diagBrushCells, diagCascadeCalls, diagCascadeSteps;
    public long diagBrushLoops;
    public final long[] diagBrushNsByScale = new long[3];
    public final long[] diagBrushCellsByScale = new long[3];

    private static final float INERTIA = 0.005f, GRAVITY = 2.5f, EVAP_RATE = 0.001f;
    private static final float ENTRAINMENT = 10f;
    /**
     * 入海逐步衰减的特征水深（e 单位）：海平面以下侵蚀容量按
     * {@code exp(-depth/SEA_ATTEN_DEPTH_E)} 连续衰减；岸线处为 1，深水趋近 0。
     * <p>2026-12-23 用户口径：入海应逐步衰减（不是硬切，也不是全强度继续侵蚀）。
     * 0.08e 在当前 v2 曲线约 10 格水深；仍保留海岸带浅水波浪驱动（W4b）。
     * 数值统一登记在 {@link TerrainScale#SEA_ATTEN_DEPTH_E}。</p>
     */
    private static final float SEA_ATTEN_DEPTH_E = (float) TerrainScale.SEA_ATTEN_DEPTH_E;
    /** 入海后每步（≈1wu）侵蚀容量再乘的衰减系数；与水深衰减同时生效（逐步衰减）。 */
    private static final float SEA_ATTEN_PER_STEP = (float) TerrainScale.SEA_ATTEN_PER_STEP;
    /** 汇聚门控尺度：flowGate = ld/(ld+FLOW_SCALE)。基于实测 dis 分布（非零93%、主质量2-8）定 4，
     *  源头(ld<2)弱、汇聚(ld≥8)全强。仅改侵蚀公式（ErosionEngine），不影响预览磁盘缓存
     *  （勿 bump CACHE_SCHEMA_VERSION——15 曾导致磁盘缓存失效 → QUARTER-only 网格伪影暴露）。 */
    private static final float FLOW_SCALE = 4f;
    /** 放电量偏置系数（旧动量偏置 a = MOMENTUM·ld/(ld+10)，沿梯度加速，保留） */
    private static final float MOMENTUM = 1.0f;
    /** 旧沉积速度常量；当前方法体未读取，实际沉积率由 RELAX_RATE=0.1 统一控制。 */
    private static final float DEPOSIT_SPEED = 0.02f;
    /** SimpleHydrology 型统一松弛率（原 depositionRate=0.1），高度差驱动的平衡浓度 → 侵蚀/沉积双向 */
    private static final float RELAX_RATE = 0.1f;
    /** cascade 局部每 N 步执行（2026-08-01 对齐原版每步，河床平滑更充分；8 邻居小邻域性能可控） */
    private static final int CASCADE_INTERVAL = 1;
    private static final float CASCADE_MAXDIFF = 0.01f;

    // ===== 三尺度配置 (v3 - 强侵蚀 + 河谷协同) =====
    // 提升：spacing=4 插值场平滑度高，需要更大参数。河网雕刻后侵蚀液滴沿河谷走廊进一步增强。
    // C 尺度 (宏观山谷/山脉脊线)：笔刷半径 7 覆盖 225 邻域，DROPS_C=120 每区块约 0.5 滴/格
    // ★ 2026-08-14 蚀刻与 dis 累积解耦（断流方案终版）：
    //   - LIFE_C=20 = 蚀刻步数（无缝铁律：总行程 ≤ 缓冲余量 47 → 覆盖提取区的液滴永不出界）
    //   - DIS_EXTRA_C=40 = dis 延长步数：液滴蚀刻 20 步后继续"只走不蚀"累积 dis 到 60 步。
    //     dis 场覆盖 60 步 → 上游液滴足迹延伸到下游 → dis 沿流汇聚（断流改善）。
    //   - 无缝论证：无缝约束只卡蚀刻（flat 双写）；dis 是副产品，各 tile 提取区独立读
    //     自己的 dis（不双写），出界截断不影响正确性 → disOnly 段可安全走出缓冲。
    //   - disOnly 段只写 disT、不写 mom（动量场影响蚀刻轨迹，保持蚀刻行为零变化）。
    // ★ 2026-08-14 定案：DIS_EXTRA_C=0（纯 20 步）。流量图断裂（tile 边界出生范围不同 →
    //   dis 单读但 48 网格线处跳变）实测被否，20/60 均未解决河流问题 → 回退纯 20，
    //   河流系统待基于 Farseek 参考重新设计。disExtra 机制保留（=0 禁用）。
    /**
     * ★ 当前实际配置：SEG_LEN_C=0（段接力禁用）、DIS_EXTRA_C=0（dis 延长禁用）。
     * 下面注释里的“20 步接力/60 步 dis”是历史方案，不是当前产出语义。
     */
    private static final int R_C = 7, DROPS_C = 120, LIFE_C = 20, SEG_LEN_C = 0, DIS_EXTRA_C = 0;
    /**
     * 分尺度基准速率。{@code erodeSpeed = ERODE_scale * strength * erodeMul}；
     * {@code postMoveDrop} 以 {@code RELAX_RATE * erodeSpeed / ERODE_scale} 还原，
     * 默认（strength=1, erodeMul=1）等价 {@code effD=RELAX_RATE=0.1}，
     * 同时让 erosionStrength / erosionErodeMul 真正调制速率。
     */
    private static final float ERODE_C = 0.100f, DEPOSIT_C = 0.010f;

    // M 尺度 (中脊/冲沟)：半径 4，(2*4+1)²=81 邻域，寿命 30 步
    private static final int R_M = 4, DROPS_M = 60, LIFE_M = 30;
    private static final float ERODE_M = 0.120f, DEPOSIT_M = 0.015f;

    // F 尺度 (细沟/微沟壑)：半径 2，(2*2+1)²=25 邻域，寿命 20 步
    private static final int R_F = 2, DROPS_F = 40, LIFE_F = 20;
    private static final float ERODE_F = 0.150f, DEPOSIT_F = 0.020f;

    /** 最大笔刷半径（pad = R_MAX + 2 = 9），相邻 tile 各 pad 9 + 中心区域重叠 2*9=18 块无缝 */
    private static final int R_MAX = Math.max(R_C, Math.max(R_M, R_F)); // =7

    // ★ 2026-08-09 优化（光追 RIS 式重要性重采样 / Russian roulette 剪枝）：
    //   SLOPE_MIN_SKIP — 撒点前 1 格差分坡度阈值：低于则跳过该液滴（平坦区侵蚀≈0，纯无效功）。
    //     确定性：坡度是 flat 世界坐标场的确定性函数 → 跳过集合固定 → 无缝保持。
    //     阈值保守：0.002e/格 ≈ 0.5 块/格，只跳过绝对平坦区（海洋平原/谷底），陡坡全量。
    //   ★ 2026-08-12 T3：0.002→0.001（×hs 后≈0.2 块/格），释放缓坡/宽谷边缘的微坡液滴。
    //   ★ 2026-08-12 目检回调：0.001→0.0015（侵蚀略过，小幅回撤至折中值）
    //   ★ 2026-08-12 定案（回基线）：0.002 是唯一安全值。二分实锤：0.0015 放行的微坡液滴
    //     （坡度 [0.0015,0.002)）在近平坦处随机漫步，出生集跨 chunk 边界不连续 →
    //     沿 chunk 边界形成 3-8 块"墙"（DeltaDumpProbe lx=39→40 孤立突变 0.022e）。
    //     STALL 0.25/12 经 BISECT 验证无墙无害，但为与基线完全一致也一并回 0.3/8。
    private static final float SLOPE_MIN_SKIP = 0.002f;
    /** 平衡态判定：spd 低于该值 且 单步笔刷增量低于该值，连续 STALL_MAX 步 → 提前终止 */
    private static final float STALL_SPEED = 0.3f;
    private static final float STALL_DELTA = 1e-4f;
    private static final int STALL_MAX = 8;

    /**
     * 液滴跑满整个 tile（含两侧超区）——超区是相邻 tile 的 blend 数据源（extractFromTile 四边缘
     * 对称读邻居 delta 渐变），不能裁剪。跨 tile 连续性由 extractFromTile 的边缘 blend 保证。
     */
    /** The caller supplies one immutable snapshot per run, after the historical early return. */
    public ErosionEngine(Supplier<ParticleErosionParams> runParams, int smoothingParallelism) {
        this.runParams = runParams;
        this.smoothingParallelism = smoothingParallelism;
    }

    /**
     * W0.5 实验：液滴终止时把剩余悬浮沙就地放回地图（默认关 = 现状丢弃）。
     * 只改余沙去向，不改液滴数量、笔刷强度或轨迹；每个 ParticleTile 独占引擎实例。
     */
    private boolean terminalDeposit;
    public ErosionEngine setTerminalDeposit(boolean enabled) {
        this.terminalDeposit = enabled;
        return this;
    }

    /** SH 对照：终止余沙写回当前格（单格），不铺笔刷。 */
    private boolean terminalSingleCell;
    public ErosionEngine setTerminalSingleCell(boolean enabled) {
        this.terminalSingleCell = enabled;
        return this;
    }

    /**
     * SH 参考的汇聚门控：{@code erf(0.4*discharge)}，替代 {@code ld/(ld+4)}。
     * 默认 false = 既有生产公式，逐位不变。
     */
    private boolean shGate;
    public ErosionEngine setShGate(boolean enabled) {
        this.shGate = enabled;
        return this;
    }

    /**
     * P1 平坦覆盖（诊断，不跨 tile）：陆地全撒点下限 + 梯度≈0 直接落回。
     * 仍受原有无缝约束：寿命保持 20/30/20，液滴行程不超出 40wu halo。
     */
    private final float[] flatSpawnFloor = {0.20f, 0.30f, 0.45f};
    private boolean spawnAllLand;
    private boolean flatDeposit;
    public ErosionEngine setSpawnAllLand(boolean enabled) {
        this.spawnAllLand = enabled;
        return this;
    }
    public ErosionEngine setFlatDeposit(boolean enabled) {
        this.flatDeposit = enabled;
        return this;
    }
    public ErosionEngine setFlatSpawnFloor(int scale, float floor) {
        if (scale >= 0 && scale < flatSpawnFloor.length) {
            flatSpawnFloor[scale] = Math.max(0f, Math.min(0.5f, floor));
        }
        return this;
    }

    /**
     * W1 诊断：按 146² 缓冲逐格给出降水（0..1），只调制撒点概率。
     * {@code null} = 不耦合，逐位退回原行为。
     */
    private float[] precipitation;
    public ErosionEngine setPrecipitation(float[] grid) {
        this.precipitation = grid;
        return this;
    }

    /**
     * W4b 海岸只读驱动：逐格 {@code waveEnergy × shoreWetness}（0..1，146² 对齐 flat）。
     * 只调制【侵蚀】（delta&gt;0），不改沉积、不改落点/顺序、不写独立海岸公式；
     * {@code null} = 不耦合（A/B 关闭臂）。
     */
    private float[] marineEnergy;
    /** 海岸侵蚀增益：高波能海岸把水蚀速率提升到最多 (1+GAIN)。 */
    private static final float MARINE_GAIN = 1.5f;
    public ErosionEngine setMarineEnergy(float[] grid) {
        this.marineEnergy = grid;
        return this;
    }


    /**
     * P3：SoilMachine 型水层（诊断，不跨 tile）。水滴终止把剩余 volume 作为水层加回；
     * 局部 seep/cascade 填洼/溢流；水层只记录水，不额外改地形容量。
     */
    private boolean waterLayer;
    private float[] water;
    private float[] soilWater;
    private static final float WATER_FACTOR = 0.015f;
    private static final float SOIL_POROSITY = 0.30f;
    private static final float SOIL_CAPACITY_FALLBACK = 0.003f;
    private static final float WATER_EVAP = 0.01f;
    public ErosionEngine setWaterLayer(boolean enabled) {
        this.waterLayer = enabled;
        return this;
    }
    public float[] waterBuffer() { return water; }
    private void addWater(int idx, float volume) {
        if (water != null && idx >= 0 && idx < water.length) {
            water[idx] += volume * WATER_FACTOR;
        }
    }

    // ===== ★ 2026-09-14 Phase T8(P3)：岩性 → 侵蚀耦合（软岩成谷、硬岩成脊）=====

    /**
     * 岩性抗蚀性提供者：{@code (worldX, worldZ) → resistance ∈ [0,1]}（越大越难蚀）。
     *
     * <p><b>为何用注入而非直接依赖地质包</b>：本引擎是<b>独立的物理模拟核</b>
     * （三尺度液滴 + cascade），只应感知"纯数字"。岩性推理链
     * （构造环境 → 地层序列 → 岩性 → 硬度）属地质域，由 {@code CellGenerator}
     * 注入 {@code rockResistanceAt}（与 {@code setSeamountDepthChecker} 同一模式）。</p>
     *
     * <p>{@code null} → 不耦合（所有岩石同硬度），逐位退回 P3 之前的行为（可回滚）。</p>
     */
    private java.util.function.DoubleBinaryOperator hardnessProvider;

    /**
     * 当前 tile 的岩性硬度网格（{@code null} = 无耦合）。
     *
     * <p>用实例字段而非参数传递：{@code spawnAt} 有 12 处调用点，逐处加参数会显著扩大
     * 改动面；而每次 {@code runErosionOnFlat} 调用独占本实例的"本次执行"
     * （tile 生成在 {@code computeIfAbsent} 中串行、互不重入）⇒ 字段语义安全。</p>
     */
    /** 硬度网格的构建参数（尺寸/原点），随网格一起以参数传递（**禁止实例字段**，见下）。 */
    public static final class HardGrid {
        final float[][] grid;
        final int n;
        final int originX, originZ;
        HardGrid(float[][] g, int n, int ox, int oz) {
            this.grid = g; this.n = n; this.originX = ox; this.originZ = oz;
        }
    }

    /**
     * 单次侵蚀调用独占的 8 邻居工作区；引擎可被并发调用，不能放在共享字段中。
     * cascadeLocal 每次重填有效区段 [0,num)，保持原邻居与排序顺序。
     */
    private static final class CascadeScratch {
        final float[] nh = new float[8];
        final int[] ni = new int[8];
    }

    /** 注入岩性抗蚀性提供者（{@code CellGenerator} 调用；传 {@code null} 即退回无耦合行为）。 */
    public void setHardnessProvider(java.util.function.DoubleBinaryOperator provider) {
        this.hardnessProvider = provider;
    }

    /** S2.2：regolith 采样器（out2[0]=厚度 e，out2[1]=风化层抗蚀性）。 */
    public interface RegolithProvider {
        void sample(double x, double z, float[] out2);
    }

    private RegolithProvider regolithProvider;

    /** 注入 regolith 采样器；{@code null} = 不启用风化层侵蚀（默认）。 */
    public void setRegolithProvider(RegolithProvider provider) {
        this.regolithProvider = provider;
    }

    /**
     * W1-B：粒度账本。液滴的载荷与每格的松散层按粒度分开记，侵蚀/沉积/级联时同步进出。
     * <b>只记账，不改高度</b>：搬走多少、放下多少仍由本引擎的公式决定。
     * {@code null}（默认）= 不调用，产出逐位不变。需要 regolith 侵蚀同时启用。
     */
    private GrainTracker grain;
    public ErosionEngine setGrainTracker(GrainTracker tracker) {
        this.grain = tracker;
        return this;
    }

    /** regolith 粗采网格（16wu 间距，双线性），与硬度网格同域。 */
    private static final class RegolithGrid {
        final float[][] thick;
        final float[][] resistance;
        final int n;
        final int originX, originZ;
        RegolithGrid(float[][] thick, float[][] resistance, int n, int ox, int oz) {
            this.thick = thick; this.resistance = resistance;
            this.n = n; this.originX = ox; this.originZ = oz;
        }
    }

    /**
     * 硬度网格的粗采间距（wu）。
     *
     * <p><b>为何 16wu（原 8wu，2026-09-14 性能修复放宽）</b>：岩性来自
     * {@link com.geogenesis.worldgen.terrain.RockType}的<b>地层序列</b>
     * （由构造环境 = 2000wu 级 Voronoi 板块 + 900wu 尺度剥蚀噪声决定）
     * ⇒ 岩性单元的特征尺度是<b>数百 wu</b>。而每次采样需调用
     * {@code CellGenerator.rockResistanceAt}（内含 continent + tectonic 采样，
     * 实测 ~22μs/次，缓存基本不命中）⇒ 8wu 是<b>严重过采样</b>。
     * 放宽到 16wu：采样次数减半（272 → 136/tile），而插值误差仍远小于
     * 岩性自身的变化尺度 ⇒ <b>质量无损、开销减半</b>。</p>
     *
     * <p><b>为何必须插值而非"最近邻"</b>：最近邻会在岩性单元边界产生<b>阶跃</b>
     * ⇒ 硬度突变 ⇒ 侵蚀量突变 ⇒ 地形上一条硬边（本项目反复踩的坑）。
     * 双线性插值使硬度场 C⁰ 连续 ⇒ 侵蚀过渡自然。</p>
     */
    public static final int HARDNESS_SPACING = 16;

    /**
     * 岩性耦合强度 ∈ [0,1]：0 = 不耦合（同硬度）/ 1 = 全耦合（按抗蚀性线性调制）。
     *
     * <p>取值 0.6：真实 "软岩成谷" 是显著但非支配性的效应（坡度、降水、构造仍主导）。
     * 页岩(0.30) 与花岗岩(0.90) 的侵蚀量比 ≈
     * {@code (1−0.6×0.30)/(1−0.6×0.90) = 0.82/0.46 ≈ 1.8×}
     * —— 足以在数千米尺度上分别形成谷与脊，又不至于让地形完全被岩性支配。</p>
     */
    private static final float HARDNESS_COUPLING = 0.6f;

    /**
     * 采样岩性抗蚀性网格（{@code [n][n]} 行主序，{@code worldToGrid} 为 1/间距）。
     *
     * @param n      网格边长
     * @param originX/originZ 网格左上角世界坐标
     */
    public static float[][] buildHardnessGrid(java.util.function.DoubleBinaryOperator provider,
                                              int n, int originX, int originZ) {
        if (provider == null) return null;
        float[][] g = new float[n][n];
        for (int gz = 0; gz < n; gz++) {
            for (int gx = 0; gx < n; gx++) {
                g[gz][gx] = (float) provider.applyAsDouble(
                        originX + gx * HARDNESS_SPACING, originZ + gz * HARDNESS_SPACING);
            }
        }
        return g;
    }

    /**
     * 双线性采样硬度网格（世界坐标 → 抗蚀性 ∈ [0,1]）。
     *
     * <p>越界时 clamp 到边缘（pad 区已保证覆盖，clamp 仅兜底）⇒ 无异常、无跳变。</p>
     */
    public static float sampleHardness(float[][] g, int n, int originX, int originZ,
                                       float worldX, float worldZ) {
        if (g == null) return 0.5f;                              // 无提供者 → 中性（不耦合）
        float fx = (worldX - originX) / HARDNESS_SPACING;
        float fz = (worldZ - originZ) / HARDNESS_SPACING;
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = fx - x0, tz = fz - z0;
        // ★★★ 2026-09-14 崩溃修复 ★★★
        //   【原 bug】x1/z1 在 x0/z0 被 clamp 之前计算 ⇒ 若 x0 为负（网格与查询坐标
        //   不匹配时），x1 也为负 ⇒ ArrayIndexOutOfBoundsException（实测 Index -2）。
        //   【且必须 4 个索引都 clamp】—— 仅 clamp x0 而 x1 取 min(x0+1,n-1) 在
        //   x0=n-1 时 x1 也=n-1（正确），但 x0<0 时 x1 仍负（错误）。
        //   【正解】先 clamp 基准索引，再算邻居（并夹住上界）⇒ 任何输入都安全。
        x0 = x0 < 0 ? 0 : (x0 > n - 1 ? n - 1 : x0);
        z0 = z0 < 0 ? 0 : (z0 > n - 1 ? n - 1 : z0);
        int x1 = Math.min(x0 + 1, n - 1);
        int z1 = Math.min(z0 + 1, n - 1);
        float a = g[z0][x0] + (g[z0][x1] - g[z0][x0]) * tx;
        float b = g[z1][x0] + (g[z1][x1] - g[z1][x0]) * tx;
        return a + (b - a) * tz;
    }

    /**
     * 抗蚀性 → 侵蚀量倍率（<b>只压缩，不放大</b>）。
     *
     * <p>{@code 1 − COUPLING × resistance}：硬岩（resistance→1）→ 倍率小（难蚀），
     * 软岩（→0）→ 倍率大（易蚀）。上限恒为 1 ⇒ <b>不会比引入前蚀得更多</b>
     * （保证"只增加地貌对比、不整体加剧侵蚀"，也不破坏既有侵蚀强度标定）。</p>
     */
    private static float hardnessFactor(float resistance) {
        float r = resistance < 0f ? 0f : (resistance > 1f ? 1f : resistance);
        return 1f - HARDNESS_COUPLING * r;
    }

    // ===== 公共入口 =====

    /**
     * 在预填充的 flat/flatPre 缓冲区上运行侵蚀引擎主循环。
     * flat 和 flatPre 由调用方提供；flatPre 是 flat 的初始快照（用于沉积平滑参考）。
     * 侵蚀后结果留在 flat[] 中，调用方从 flat 中心读取。
     *
     * @param flat     高度缓冲区（侵蚀原地修改）
     * @param flatPre  flat 初始快照
     * @param bufSize  flat 缓冲区边长
     * @param sz       本 tile 有效数据边长（输出到 h[sz][sz]）
     * @param ox/oz    tile 原点（世界坐标）
     * @param seaNorm  海平面归一化高度
     * @param str      侵蚀强度乘数
     */
    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                  int sz, int ox, int oz,
                                  float seaNorm, float str) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, null, null, 1f, null, null, null);
    }

    /** 带稳态放电量场输出的入口（河网层复用 discharge 场做 riverMask，取代 D8 流量累积）。 */
    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                  int sz, int ox, int oz,
                                  float seaNorm, float str, float[] dischargeOut) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, null, dischargeOut, 1f, null, null, null);
    }

    /** ★ 2026-08-13：hs 从 TerrainParams 显式传入（治本）——引擎不再读 GeoGenesisConfig 全局配置。 */
    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                  int sz, int ox, int oz,
                                  float seaNorm, float str, float[] dischargeOut, float hs) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, null, dischargeOut, hs, null, null, null);
    }

    /** W0 过程账本入口：账本只旁路累加，不参与计算；生产调用传 {@code null}。 */
    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                  int sz, int ox, int oz,
                                  float seaNorm, float str, float[] dischargeOut, float hs,
                                  ErosionLedger ledger) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, null, dischargeOut, hs, ledger, null, null);
    }

    /** S2.4a：额外输出逐格毛侵蚀供给（e），供沉积规划诊断；不改高度。 */
    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                  int sz, int ox, int oz,
                                  float seaNorm, float str, float[] dischargeOut, float hs,
                                  ErosionLedger ledger, float[] supplyOut) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, null, dischargeOut, hs, ledger, supplyOut, null);
    }

    /** Phase 0：带逐滴只读观测的入口；{@code trace=null} 与上一条逐位相同。 */
    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                  int sz, int ox, int oz,
                                  float seaNorm, float str, float[] dischargeOut, float hs,
                                  ErosionLedger ledger, float[] supplyOut, DropTrace trace) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, null, dischargeOut, hs, ledger, supplyOut, trace);
    }

    private void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                   int sz, int ox, int oz,
                                   float seaNorm, float str, boolean[][] locked) {
        runErosionOnFlat(flat, flatPre, bufSize, sz, ox, oz, seaNorm, str, locked, null, 1f, null, null, null);
    }

    public void runErosionOnFlat(float[] flat, float[] flatPre, int bufSize,
                                   int sz, int ox, int oz,
                                   float seaNorm, float str, boolean[][] locked,
                                   float[] dischargeOut, float hs, ErosionLedger ledger,
                                   float[] supplyOut, DropTrace trace) {
        if (sz < 16 || str <= 0) return;
        if (ledger != null) ledger.sumPre = sum(flatPre);
        long diagStart = DIAG ? System.nanoTime() : 0;
        resetDiagCounters();

        ParticleErosionParams snapshot = runParams.get();
        double dropsMul = snapshot.dropsMul();
        double erodeMul = snapshot.erodeMul();
        double casStr = snapshot.cascadeStrength();
        // hs 由 TerrainParams 传入（wu 化修正：坡度/距离阈值按物理块标定，wu 空间需 ×hs 还原）。
        if (!(hs > 0.01f && hs != 1.0f)) hs = 1f;
        float strE = (float) Math.max(0.1, str) * (float) erodeMul;
        float momTransfer = (float) snapshot.momentumTransfer();
        int iterations = snapshot.iterations();
        float lrate = (float) snapshot.lrate();

        int hGridN = bufSize / HARDNESS_SPACING + 2;
        // ★★★ 必须为局部 final（禁止实例字段）：ErosionEngine 实例被多线程共享。
        final HardGrid hard = hardnessProvider == null ? null
                : new HardGrid(buildHardnessGrid(hardnessProvider, hGridN, ox - R_MAX - 2, oz - R_MAX - 2),
                               hGridN, ox - R_MAX - 2, oz - R_MAX - 2);
        int pad = R_MAX + 2;

        // S2.2：regolith 粗采网格（16wu，与硬度同域）+ 逐格厚度数组（e 单位）。
        RegolithSetup rs = prepareRegolith(ox, oz, pad, bufSize, hGridN);
        final RegolithGrid reg = rs.grid();
        final float[] regolith = rs.regolith();
        // W1-B：粒度账本以同一份逐格厚度起步（乘上每格的粒度份额）。
        if (grain != null) {
            if (regolith == null) throw new IllegalStateException("grain tracking requires regolith erosion");
            grain.attach(regolith);
        }
        if (DIAG) diagGridNs = System.nanoTime() - diagStart;

        water = waterLayer ? new float[bufSize * bufSize] : null;
        soilWater = waterLayer ? new float[bufSize * bufSize] : null;
        float[] dis = new float[bufSize * bufSize];   // 稳态放电量场（跨轮累积）
        float[] momX = new float[bufSize * bufSize];  // 稳态动量场 X
        float[] momY = new float[bufSize * bufSize];  // 稳态动量场 Y
        float[] disT = new float[bufSize * bufSize];  // 本轮 track：放电量
        float[] momXT = new float[bufSize * bufSize]; // 本轮 track：动量 X
        float[] momYT = new float[bufSize * bufSize]; // 本轮 track：动量 Y

        Brushes brushes = buildAllBrushes(bufSize);
        float[][] savedLocked = saveLocked(flat, bufSize, sz, pad, locked);

        // ===== 确定性播种（2026-08-13 重写：世界坐标连续化，治本消除边界墙）=====
        // 1wu 出生单元网格 + 世界坐标 hash 判定出生与连续偏移 ⇒ 任何 tile 看到同一区域 =
        // 同一出生集合 ⇒ delta 场全局连续。密度 = DROPS/256（每 wu²）。三尺度不同盐。
        ErosionPass pass = new ErosionPass();
        pass.flat = flat; pass.bufSize = bufSize; pass.sz = sz; pass.ox = ox; pass.oz = oz;
        pass.locked = locked; pass.pad = pad; pass.hard = hard; pass.reg = reg;
        pass.regolith = regolith; pass.dis = dis; pass.disT = disT; pass.momX = momX;
        pass.momY = momY; pass.momXT = momXT; pass.momYT = momYT;
        pass.momTransfer = momTransfer; pass.strE = strE; pass.casStr = (float) casStr;
        pass.seaNorm = seaNorm; pass.hs = hs; pass.lrate = lrate; pass.brushes = brushes;
        pass.cas = new CascadeScratch();
        pass.densC = DROPS_C / 256f * (float) dropsMul;
        pass.densM = DROPS_M / 256f * (float) dropsMul;
        pass.densF = DROPS_F / 256f * (float) dropsMul;
        pass.ledger = ledger; pass.supplyOut = supplyOut; pass.trace = trace;

        // ===== SH 多轮迭代：每轮清 track → 重撒全部液滴 → 轮末 lrate 平滑进稳态场 =====
        long diagSpawnStart = DIAG ? System.nanoTime() : 0;
        for (int it = 0; it < iterations; it++) {
            runDropsForIteration(pass, it);
        }

        if (ledger != null) ledger.sumPostDrops = sum(flat);
        if (DIAG) diagSpawnNs = System.nanoTime() - diagSpawnStart;

        // ===== 双平滑（仅全部迭代完成后做一次） + 恢复 locked + 导出放电量场 =====
        long diagSmoothStart = DIAG ? System.nanoTime() : 0;
        smoothErosionResult(flat, bufSize, pad, sz, seaNorm);
        if (ledger != null) ledger.sumPostSmoothErosion = sum(flat);
        smoothDepositionZones(flat, flatPre, bufSize, pad, sz);
        if (ledger != null) ledger.sumPostSmoothDeposit = sum(flat);
        if (DIAG) diagSmoothNs = System.nanoTime() - diagSmoothStart;

        restoreLocked(flat, bufSize, sz, pad, locked, savedLocked);
        if (dischargeOut != null) System.arraycopy(dis, 0, dischargeOut, 0, dis.length);
    }

    private void resetDiagCounters() {
        diagGridNs = diagSpawnNs = diagSmoothNs = diagBrushNs = diagCascadeNs = 0;
        diagZeroDeltaLoops = diagBrushCells = diagCascadeCalls = diagCascadeSteps = 0;
        diagBrushLoops = 0;
        java.util.Arrays.fill(diagBrushNsByScale, 0);
        java.util.Arrays.fill(diagBrushCellsByScale, 0);
    }

    /** Regolith 粗采网格 + 逐格厚度数组（生产入口包装）。 */
    private record RegolithSetup(RegolithGrid grid, float[] regolith) { }

    private RegolithSetup prepareRegolith(int ox, int oz, int pad, int bufSize, int hGridN) {
        if (regolithProvider == null) return new RegolithSetup(null, null);
        int rx0 = ox - R_MAX - 2, rz0 = oz - R_MAX - 2;
        float[][] rThick = new float[hGridN][hGridN];
        float[][] rRes = new float[hGridN][hGridN];
        float[] out2 = new float[2];
        for (int gz = 0; gz < hGridN; gz++) for (int gx = 0; gx < hGridN; gx++) {
            regolithProvider.sample(rx0 + gx * HARDNESS_SPACING,
                    rz0 + gz * HARDNESS_SPACING, out2);
            rThick[gz][gx] = out2[0];
            rRes[gz][gx] = out2[1];
        }
        RegolithGrid reg = new RegolithGrid(rThick, rRes, hGridN, rx0, rz0);
        float[] regolith = new float[bufSize * bufSize];
        for (int z = 0; z < bufSize; z++) for (int x = 0; x < bufSize; x++) {
            regolith[z * bufSize + x] = sampleHardness(rThick, hGridN, rx0, rz0,
                    ox + x - pad, oz + z - pad);
        }
        return new RegolithSetup(reg, regolith);
    }

    /** 三层笔刷偏移/权重/格点数（C/M/F）。 */
    private record Brushes(int[] bOffC, float[] bWgtC, int bnC,
                           int[] bOffM, float[] bWgtM, int bnM,
                           int[] bOffF, float[] bWgtF, int bnF) { }

    private static Brushes buildAllBrushes(int bufSize) {
        int maxBC = (2 * R_C + 1) * (2 * R_C + 1);
        int[] bOffC = new int[maxBC]; float[] bWgtC = new float[maxBC];
        int bnC = buildBrush(bOffC, bWgtC, R_C, R_C * R_C, bufSize);
        int maxBM = (2 * R_M + 1) * (2 * R_M + 1);
        int[] bOffM = new int[maxBM]; float[] bWgtM = new float[maxBM];
        int bnM = buildBrush(bOffM, bWgtM, R_M, R_M * R_M, bufSize);
        int maxBF = (2 * R_F + 1) * (2 * R_F + 1);
        int[] bOffF = new int[maxBF]; float[] bWgtF = new float[maxBF];
        int bnF = buildBrush(bOffF, bWgtF, R_F, R_F * R_F, bufSize);
        return new Brushes(bOffC, bWgtC, bnC, bOffM, bWgtM, bnM, bOffF, bWgtF, bnF);
    }

    private static float[][] saveLocked(float[] flat, int bufSize, int sz, int pad, boolean[][] locked) {
        if (locked == null) return null;
        float[][] saved = new float[sz][sz];
        for (int z = 0; z < sz; z++)
            for (int x = 0; x < sz; x++)
                if (locked[z][x]) saved[z][x] = flat[(z + pad) * bufSize + (x + pad)];
        return saved;
    }

    private static void restoreLocked(float[] flat, int bufSize, int sz, int pad,
                                      boolean[][] locked, float[][] saved) {
        if (saved == null) return;
        for (int z = 0; z < sz; z++)
            for (int x = 0; x < sz; x++)
                if (locked[z][x]) flat[(z + pad) * bufSize + (x + pad)] = saved[z][x];
    }

    /** 单轮迭代所需的全部只读/共享数组与参数（避免长参数表）。 */
    private static final class ErosionPass {
        float[] flat; int bufSize; int sz; int ox; int oz;
        boolean[][] locked; int pad; HardGrid hard; RegolithGrid reg; float[] regolith;
        float[] dis, disT, momX, momY, momXT, momYT;
        float momTransfer, strE, casStr, seaNorm, hs, lrate;
        Brushes brushes; CascadeScratch cas;
        float densC, densM, densF;
        ErosionLedger ledger; float[] supplyOut; DropTrace trace;
    }

    /** 一轮 SH 迭代：清 track → 三尺度确定性播种 → 场平滑 → 渗水/级联。 */
    private void runDropsForIteration(ErosionPass p, int it) {
        Arrays.fill(p.disT, 0f);
        Arrays.fill(p.momXT, 0f);
        Arrays.fill(p.momYT, 0f);
        Brushes br = p.brushes;
        for (int gz = p.oz; gz < p.oz + p.sz; gz++) {
            for (int gx = p.ox; gx < p.ox + p.sz; gx++) {
                long hC = hash(gx * 131 + 7, gz * 131 + 11);
                if (((hC >>> 16) & 0xFFFF) / 65536f < p.densC) {
                    spawnAt(p.flat, p.bufSize,
                            p.pad + (gx - p.ox) + ((hC >>> 32) & 0xFFFF) / 65536f,
                            p.pad + (gz - p.oz) + ((hC >>> 48) & 0xFFFF) / 65536f,
                            p.pad, gx, gz, br.bOffC(), br.bWgtC(), br.bnC(), p.locked, p.sz,
                            p.dis, p.disT, p.momX, p.momY, p.momXT, p.momYT, p.momTransfer,
                            ERODE_C * p.strE, DEPOSIT_C, LIFE_C, SEG_LEN_C, DIS_EXTRA_C,
                            p.ox, p.oz, p.hard, p.cas, p.casStr, p.seaNorm, p.hs, 1.0f,
                            STALL_SPEED, STALL_DELTA, p.ledger, 0, p.reg, p.regolith,
                            p.supplyOut, it, p.trace);
                }
                long hM = hash(gx * 131 + 7, gz * 131 + 11) * 31L + 17L;
                if (((hM >>> 16) & 0xFFFF) / 65536f < p.densM) {
                    spawnAt(p.flat, p.bufSize,
                            p.pad + (gx - p.ox) + ((hM >>> 32) & 0xFFFF) / 65536f,
                            p.pad + (gz - p.oz) + ((hM >>> 48) & 0xFFFF) / 65536f,
                            p.pad, gx, gz, br.bOffM(), br.bWgtM(), br.bnM(), p.locked, p.sz,
                            p.dis, p.disT, p.momX, p.momY, p.momXT, p.momYT, p.momTransfer,
                            ERODE_M * p.strE, DEPOSIT_M, LIFE_M, 0, 0, p.ox, p.oz, p.hard, p.cas,
                            p.casStr, p.seaNorm, p.hs, 1.0f, STALL_SPEED, STALL_DELTA,
                            p.ledger, 1, p.reg, p.regolith, p.supplyOut, it, p.trace);
                }
                long hF = hash(gx * 131 + 7, gz * 131 + 11) * 97L + 23L;
                if (((hF >>> 16) & 0xFFFF) / 65536f < p.densF) {
                    spawnAt(p.flat, p.bufSize,
                            p.pad + (gx - p.ox) + ((hF >>> 32) & 0xFFFF) / 65536f,
                            p.pad + (gz - p.oz) + ((hF >>> 48) & 0xFFFF) / 65536f,
                            p.pad, gx, gz, br.bOffF(), br.bWgtF(), br.bnF(), p.locked, p.sz,
                            p.dis, p.disT, p.momX, p.momY, p.momXT, p.momYT, p.momTransfer,
                            ERODE_F * p.strE, DEPOSIT_F, LIFE_F, 0, 0, p.ox, p.oz, p.hard, p.cas,
                            p.casStr, p.seaNorm, p.hs, 1.0f, STALL_SPEED, STALL_DELTA,
                            p.ledger, 2, p.reg, p.regolith, p.supplyOut, it, p.trace);
                }
            }
        }
        // ===== SH 场平滑（world.h:80-86）：(1-lrate)·old + lrate·track =====
        for (int i = 0; i < p.bufSize * p.bufSize; i++) {
            p.dis[i] = (1f - p.lrate) * p.dis[i] + p.lrate * p.disT[i];
            p.momX[i] = (1f - p.lrate) * p.momX[i] + p.lrate * p.momXT[i];
            p.momY[i] = (1f - p.lrate) * p.momY[i] + p.lrate * p.momYT[i];
        }
        if (water != null) {
            seepWater(p.bufSize, p.regolith);
            cascadeWater(p.flat, p.bufSize, p.seaNorm, 6);
        }
    }

    // ===== 笔刷构建工具 =====

    /** Phase 0 单滴统计：只由 spawnAt 局部持有，不入实例字段（引擎实例可能跨线程共享）。 */
    private static final class DropStats {        long cells;
        double abs;
        double net;
        int steps;
        /** owner 48² 输出区在缓冲坐标中的范围（pad + TileGeometry 的 40）——仅诊断用。 */
        int owLo, owHi;
        long inCells;
        double inAbs;
        int inSteps;
        int spawnX, spawnY;
        int maxDisplacement;
    }

    /** W0 账本用：缓冲区 e 高度和（诊断专用，不参与计算）。 */
    private static double sum(float[] a) {
        double s = 0.0;
        for (float v : a) s += v;
        return s;
    }

    /**
     * W0.5：终止结算。把余沙沿当前笔刷 footprint 均匀铺回（不再单点堆尖）；
     * 越界/锁定格跳过，只按实际写入量记账。笔刷权重不参与，避免把侵蚀权重当沉积分布。
     */
    private void settleTerminal(float[] flat, int bufSize, int idx, float sed,
                                boolean[][] locked, int pad, int baseSize,
                                int[] bOff, int bn, boolean boundary, ErosionLedger ledger) {
        if (!terminalDeposit || boundary || sed <= 0f || idx < 0 || idx >= flat.length || bn <= 0) return;
        if (terminalSingleCell) {
            flat[idx] += sed;
            if (grain != null) grain.settle(idx, sed);
            if (ledger != null) {
                ledger.terminalDepositCell(sed);
                ledger.terminalDeposit(sed);
            }
            return;
        }
        float per = sed / bn;
        float added = 0f;
        for (int b = 0; b < bn; b++) {
            int bi = idx + bOff[b];
            if (bi < 0 || bi >= flat.length) continue;
            if (locked != null) {
                int lz = bi / bufSize - pad, lx = bi % bufSize - pad;
                if (lz >= 0 && lz < baseSize && lx >= 0 && lx < baseSize && locked[lz][lx]) continue;
            }
            flat[bi] += per;
            if (grain != null) grain.settle(bi, per);
            added += per;
            if (ledger != null) ledger.terminalDepositCell(per);
        }
        if (ledger != null) ledger.terminalDeposit(added);
    }

    /**
     * 液滴收尾：先按策略落回余沙（或丢弃），再把载荷里剩下的记为输出。
     * 高度侧与 {@code settleTerminal} 完全同口径：没落到地面的，账本也记成离开本 tile。
     */
    private void finishDrop(float[] flat, int bufSize, int idx, float sed,
                            boolean[][] locked, int pad, int baseSize,
                            int[] bOff, int bn, boolean boundary, ErosionLedger ledger) {
        settleTerminal(flat, bufSize, idx, sed, locked, pad, baseSize, bOff, bn, boundary, ledger);
        if (grain != null) grain.export();
    }

    /** Abramowitz–Stegun erf 近似；SH 汇聚门控 {@code erf(0.4*discharge)} 用。 */
    private static float erfApprox(float x) {
        float t = 1f / (1f + 0.3275911f * Math.abs(x));
        float y = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t
                - 0.284496736f) * t + 0.254829592f) * t * (float) Math.exp(-x * x);
        return x >= 0 ? y : -y;
    }

    /** 建圈内各格点偏移 + 归一化权重。返回笔刷内的格点数 bn。 */
    private static int buildBrush(int[] bOff, float[] bWgt, int radius, int r2, int bufSize) {
        int bn = 0;
        for (int dy = -radius; dy <= radius; dy++)
            for (int dx = -radius; dx <= radius; dx++) {
                float d2 = dx * dx + dy * dy;
                if (d2 < r2) {
                    bOff[bn] = dy * bufSize + dx;
                    bWgt[bn] = 1f - (float) Math.sqrt(d2) / radius;
                    bn++;
                }
            }
        float s = 0;
        for (int i = 0; i < bn; i++) s += bWgt[i];
        for (int i = 0; i < bn; i++) bWgt[i] /= s;
        return bn;
    }

    // ===== 播种与下落 =====

    /** 世界坐标连续播种的单滴入口（2026-08-13 重写）。
     *  出生位置 (px,py) 为缓冲坐标（小数），由调用方按 1wu 出生单元 hash 决定
     *  （单元内连续偏移）→ 出生集合不依赖 chunk/tile 对齐 → delta 场全局连续。 */
    private void spawnAt(float[] flat, int bufSize, float px, float py,
                         int pad, int gx, int gz,
                         int[] bOff, float[] bWgt, int bn,
                         boolean[][] locked, int baseSize,
                         float[] dis, float[] disT,
                         float[] momX, float[] momY, float[] momXT, float[] momYT,
                         float momTransfer,
                         float erodeSpeed, float depositSpeed, int lifetime, int segLen, int disExtra,
                         int ox, int oz, HardGrid hard, CascadeScratch cas,
                         float cascadeStrength, float seaNorm, float hs,
                         float spdCap, float stallSpeed, float stallDelta,
                         ErosionLedger ledger, int scale,
                         RegolithGrid reg, float[] regolith, float[] supplyOut,
                         int iteration, DropTrace trace) {
        if (ledger != null) ledger.spawnAttempt();
        if (px < 1 || px >= bufSize - 1 || py < 1 || py >= bufSize - 1) return;
        if (locked != null) {
            int lz = (int) (py - pad), lx = (int) (px - pad);
            if (lz >= 0 && lz < baseSize && lx >= 0 && lx < baseSize && locked[lz][lx]) return;
        }
        // ★ 2026-08-09 spawn 陆地门控（对齐原版 SH world.h:71-72 "height<0.1 continue"）：
        //   海平面以下不生成粒子。根因：海底 flat 被钳到 -0.05 后液滴在平底随机游走
        //   产生微侵蚀/沉积 → 坑洞。陆地出发的粒子仍可流入海底（水下路径保留，峡湾/河口不回归）。
        //   实测验证（seed=12345, 64 tiles）：跳过 10 万+ 海底粒子，陆地粒子正常侵蚀。
        int ix = (int) px, iy = (int) py;
        float startH = flat[iy * bufSize + ix];
        if (startH < seaNorm) return;
        // ★ 2026-08-09 优化：坡度稀疏化（RIS 式重要性重采样）——平坦区液滴侵蚀≈0（无效功）。
        //   1 格差分坡度（比 3×3 Sobel 便宜），世界坐标确定性函数 → 无缝保持。
        //   px/py 已由上方边界检查保证 ∈ [1, bufSize-2] → ±1 采样安全。
        float slope = Math.max(
            Math.abs(flat[(iy + 1) * bufSize + ix] - flat[(iy - 1) * bufSize + ix]),
            Math.abs(flat[iy * bufSize + ix + 1] - flat[iy * bufSize + ix - 1]));
        // 2026-08-10 wu 化修正：1 格差分坡度 = e/wu，×hs 还原物理坡度（e/块）再比阈值
        // ★ 2026-08-13 平滑概率闸门：硬阈值（slope<h 全跳）在坡度恰卡阈值处 → 1 块内
        //   出生 0/1 跳变 → delta 场突变（游戏内 x=-288 实测 2.6 块墙，基础场完全连续）。
        //   改为 smoothstep(0.5h, 1.5h) 概率出生（出生单元 hash 确定性随机）→ 出生密度
        //   随坡度平滑过渡 → delta 场连续。陡坡（>1.5h）全量出生，行为不变。
        float slopeE = slope * hs;
        float sLo = SLOPE_MIN_SKIP * 0.5f, sHi = SLOPE_MIN_SKIP * 1.5f;
        float prob;
        if (spawnAllLand) {
            float t = Math.max(0f, Math.min(1f, (slopeE - sLo) / (sHi - sLo)));
            float smooth = t * t * (3f - 2f * t);
            prob = Math.max(flatSpawnFloor[Math.max(0, Math.min(2, scale))], smooth);
        } else if (slopeE <= sLo) {
            prob = 0f;
        } else if (slopeE >= sHi) {
            prob = 1f;
        } else {
            float t = (slopeE - sLo) / (sHi - sLo);
            prob = t * t * (3f - 2f * t);
        }
        if (precipitation != null) {
            // W1：降水只改"撒不撒"，不改单滴侵蚀/沉积公式。
            // 干区下限 0.35，湿区上限 1.65（clamp 到 1）；平滑因子避免气候边界跳变。
            float rain = Math.max(0f, Math.min(1f, precipitation[iy * bufSize + ix]));
            float climateMul = 0.35f + 1.30f * rain;
            prob = Math.min(1f, prob * climateMul);
        }
        if (prob < 1f) {
            // ★ 2026-08-13 修复：概率闸门 hash 必须用世界坐标（gx,gz），不能用缓冲坐标
            //   （ix=px-pad+ox）。同一世界坐标在两个 tile 的缓冲坐标不同 → hash 不同 →
            //   出生集合跨 tile 不一致 → delta 双写断裂（x=-288 实测 3.8 块，骨架层 0.1 块无罪）。
            //   出生判定 hash(gx,gz)（上方 spawn 循环）已是世界坐标，这里必须一致。
            long sh = hash(gx * 131 + 7, gz * 131 + 11);
            if (((sh >>> 32) & 0xFFFF) / 65536f >= prob) return;
        }
        if (ledger != null) ledger.spawnStarted(scale);
        // R005 q=0.9 采样优化经用户裁定不使用（2026-12-23）：全量保留、不再留样。
        float precipAt = -1f, regThick = 0f;
        if (trace != null) {
            precipAt = precipitation == null ? -1f : precipitation[iy * bufSize + ix];
            regThick = regolith == null ? 0f : regolith[iy * bufSize + ix];
        }
        // Phase 0：逐滴统计只在 trace 非 null 时分配；生产路径 = null ⇒ 零对象、零写入。
        DropStats stats = trace == null ? null : new DropStats();
        if (stats != null) {
            // TileGeometry: owner 原点 = originX - 40 ⇒ 缓冲坐标恒为 [pad+40, pad+88)。
            stats.owLo = pad + 40;
            stats.owHi = stats.owLo + 48;
            stats.spawnX = (int) (px + 0.5f);
            stats.spawnY = (int) (py + 0.5f);
        }
        simulateDrop(flat, bufSize, px + 0.5f, py + 0.5f,
                     bOff, bWgt, bn, locked, pad, baseSize,
                     dis, disT, momX, momY, momXT, momYT, momTransfer,
                     erodeSpeed, depositSpeed, lifetime, segLen, disExtra, ox, oz, hard, cas,
                     cascadeStrength, hs, seaNorm, spdCap, stallSpeed, stallDelta,
                     reg, regolith, scale, ledger, supplyOut, stats);
        if (stats != null) {
            int wx = ox + ix - pad, wz = oz + iy - pad;
            float resistance = hard == null ? -1f
                    : sampleHardness(hard.grid, hard.n, hard.originX, hard.originZ, wx, wz);
            int idx0 = iy * bufSize + ix;
            float curvature = flat[idx0 - 1] + flat[idx0 + 1]
                    + flat[idx0 - bufSize] + flat[idx0 + bufSize] - 4f * flat[idx0];
            trace.drop(new DropTrace.DropSample(scale, iteration, gx, gz, slopeE, precipAt,
                    regThick, startH, resistance, curvature,
                    stats.cells, stats.abs, stats.net, stats.steps,
                    stats.inCells, stats.inAbs, stats.maxDisplacement));
        }
    }

    /** 单滴不可变上下文（一次 simulateDrop 的共享参数与数组，避免长参数表）。 */
    private static final class DropCtx {
        float[] flat; int bufSize; int pad; int baseSize; int ox, oz;
        int[] bOff; float[] bWgt; int bn;
        boolean[][] locked;
        float[] dis, disT, momX, momY, momXT, momYT;
        float momTransfer, erodeSpeed, depositSpeed, cascadeStrength, hs, seaNorm;
        float spdCap, stallSpeed, stallDelta;
        HardGrid hard; CascadeScratch cas; RegolithGrid reg; float[] regolith;
        int scale; ErosionLedger ledger; float[] supplyOut; DropStats stats;
    }

    /** 单滴可变状态（位置/方向/载荷/速度等，跨段续流保持）。 */
    private static final class DropState {
        float posX, posY, dirX, dirY, sed, spd, wat, seaFade;
        int lastIdx, stall; boolean tracking;
        int idx, ix, iy, nix, niy; float h0, ld, dh;
    }

    /** SH 对齐液滴下落。关键改进：动量场正反馈 + erf 放电反馈 + 局部 cascade + 片流 + 水下 */
    private void simulateDrop(float[] flat, int bufSize, float posX, float posY,
                              int[] bOff, float[] bWgt, int bn,
                              boolean[][] locked, int pad, int baseSize,
                              float[] dis, float[] disT,
                              float[] momX, float[] momY, float[] momXT, float[] momYT,
                              float momTransfer,
                             float erodeSpeed, float depositSpeed, int lifetime, int segLen, int disExtra,
                             int ox, int oz, HardGrid hard, CascadeScratch cas,
                             float cascadeStrength, float hs, float seaNorm,
                             float spdCap, float stallSpeed, float stallDelta,
                             RegolithGrid reg, float[] regolith, int scale,
                             ErosionLedger ledger, float[] supplyOut, DropStats stats) {
        if (grain != null) grain.beginDrop();
        DropCtx c = new DropCtx();
        c.flat = flat; c.bufSize = bufSize; c.pad = pad; c.baseSize = baseSize;
        c.ox = ox; c.oz = oz; c.bOff = bOff; c.bWgt = bWgt; c.bn = bn; c.locked = locked;
        c.dis = dis; c.disT = disT; c.momX = momX; c.momY = momY;
        c.momXT = momXT; c.momYT = momYT; c.momTransfer = momTransfer;
        c.erodeSpeed = erodeSpeed; c.depositSpeed = depositSpeed;
        c.cascadeStrength = cascadeStrength; c.hs = hs; c.seaNorm = seaNorm;
        c.spdCap = spdCap; c.stallSpeed = stallSpeed; c.stallDelta = stallDelta;
        c.hard = hard; c.cas = cas; c.reg = reg; c.regolith = regolith; c.scale = scale;
        c.ledger = ledger; c.supplyOut = supplyOut; c.stats = stats;

        DropState d = new DropState();
        d.posX = posX; d.posY = posY; d.dirX = 0; d.dirY = 0; d.sed = 0;
        d.spd = 1f; d.wat = 1f; d.seaFade = 1f;
        int spawnIx = (int) posX, spawnIy = (int) posY;
        d.lastIdx = spawnIy * bufSize + spawnIx;

        // ★ 2026-08-09 平衡态 early-exit（STALL_MAX 步）；★ 2026-08-14 湖泊溢出续流（tracking）。
        // ★ 历史“20 步接力”：默认 SEG_LEN_C/M/F=0 ⇒ segCount=1，段间接力分支不执行。
        int segCount = (segLen > 0) ? Math.max(1, lifetime / segLen) : 1;
        int stepLen = (segLen > 0) ? segLen : lifetime;
        for (int seg = 0; seg < segCount; seg++) {
            // 段末转世（首段跳过）：位置/方向延续，只重置侵蚀物理量；段界是确定性位置。
            if (seg > 0) {
                if (ledger != null) ledger.segmentReset(d.sed);
                d.spd = 1f; d.sed = 0f; d.wat = 1f; d.seaFade = 1f;
                d.stall = 0; d.tracking = false;
            }
            // ★ 2026-08-14 蚀刻/dis 解耦：st ≥ stepLen 进入 disOnly 段（只累积 dis、不蚀刻）。
            for (int st = 0; st < stepLen + disExtra; st++) {
                if (stats != null) stats.steps++;
                boolean disOnly = st >= stepLen;
                if (stepDrop(c, d, st, disOnly)) return;
            }
        }
        terminate(c, d, d.lastIdx, false, ErosionLedger.Exit.END);
    }

    /** 完成终止清理（落回余沙 → 记终止原因 → 出水账），返回 true 供 step 直接 return。 */
    private boolean terminate(DropCtx c, DropState d, int idx, boolean boundary,
                              ErosionLedger.Exit exit) {
        finishDrop(c.flat, c.bufSize, idx, d.sed, c.locked, c.pad, c.baseSize,
                c.bOff, c.bn, boundary, c.ledger);
        if (c.ledger != null) c.ledger.terminal(d.sed, exit);
        addWater(idx, d.wat);
        return true;
    }

    /** 单步：推进方向/移动（失败即终止）→ 平衡浓度与笔刷 → track/cascade/速度/蒸发。 */
    private boolean stepDrop(DropCtx c, DropState d, int st, boolean disOnly) {
        if (advanceDrop(c, d, st)) return true;
        postMoveDrop(c, d, st, disOnly);
        return false;
    }

    /**
     * 方向与移动阶段：边界检查 → 3×3 Sobel 梯度 → 惯性/动量/动量场修正 → 归一化 → 跨格移动 → 出界检查。
     *
     * @return true 表示液滴已终止（terminate 已执行），调用方直接 return
     */
    private boolean advanceDrop(DropCtx c, DropState d, int st) {
        float[] flat = c.flat;
        int bufSize = c.bufSize;
        int ix = (int) d.posX, iy = (int) d.posY;
        // P2：到达提取区边界即交给下游 tile，不在本地丢沙。
        if (ix < 1 || ix >= bufSize - 2 || iy < 1 || iy >= bufSize - 2) {
            return terminate(c, d, d.lastIdx, true, ErosionLedger.Exit.BOUNDARY);
        }
        int idx = iy * bufSize + ix;
        d.idx = idx; d.ix = ix; d.iy = iy;
        if (grain != null) grain.tick();     // W1-B：计步 + 沿程磨损

        // 双线性高度 + 3×3 Sobel 方向（对齐 SH 抗噪法线语义；2×2 梯度对尖峰敏感）。
        float fx = d.posX - ix, fy = d.posY - iy;
        float hNW = flat[idx], hNE = flat[idx + 1];
        float hSW = flat[idx + bufSize];
        float hSE = flat[idx + bufSize + 1];
        float h0 = hNW * (1 - fx) * (1 - fy) + hNE * fx * (1 - fy)
                 + hSW * (1 - fx) * fy + hSE * fx * fy;
        d.h0 = h0;
        float hN = flat[idx - bufSize];
        float hS = flat[idx + bufSize];
        float hW = flat[idx - 1], hE = flat[idx + 1];
        float hNW2 = flat[idx - bufSize - 1];
        float hNE2 = flat[idx - bufSize + 1];
        float hSW2 = flat[idx + bufSize - 1];
        float hSE2 = flat[idx + bufSize + 1];
        float gx = (hSE2 + 2 * hE + hNE2 - hSW2 - 2 * hW - hNW2) / 8f;
        float gy = (hSW2 + 2 * hS + hSE2 - hNW2 - 2 * hN - hNE2) / 8f;
        float glen = (float) Math.sqrt(gx * gx + gy * gy);

        if (glen < 1e-12f) {
            // P1 诊断：平坦区不随机漫步，直接终止落回（避免历史 chunk 边界墙）。
            if (flatDeposit && d.dirX == 0 && d.dirY == 0) {
                return terminate(c, d, idx, false, ErosionLedger.Exit.DIRECTION);
            }
            // 片流模式：梯度≈0 → 噪声驱动方向（世界坐标 hash，确定性无缝）。
            if (d.dirX == 0 && d.dirY == 0 && st > 2) {
                long nh = hash((c.ox + ix - c.pad) * 31 + 7, (c.oz + iy - c.pad) * 73 + 13);
                d.dirX = ((float)(nh & 0xFFFF) / 65536f) * 0.6f - 0.3f;
                d.dirY = ((float)((nh >>> 16) & 0xFFFF) / 65536f) * 0.6f - 0.3f;
            } else if (d.dirX == 0 && d.dirY == 0) {
                return terminate(c, d, idx, false, ErosionLedger.Exit.DIRECTION);
            }
            // 有前次惯性方向则使用
        } else {
            d.dirX = d.dirX * INERTIA - gx * (1 - INERTIA);
            d.dirY = d.dirY * INERTIA - gy * (1 - INERTIA);
        }

        // ---- 动量偏置（放电量场） ----
        float ld = c.dis[idx];
        d.ld = ld;
        if (ld > 1f) {
            float a = MOMENTUM * ld / (ld + 10f);
            d.dirX += a * gx; d.dirY += a * gy;
        }
        // ---- 动量场正反馈（SH water.h:97-99；本地近似 + 统一重新归一化） ----
        float fmx = c.momX[idx], fmy = c.momY[idx];
        float flen = (float) Math.sqrt(fmx * fmx + fmy * fmy);
        if (flen > 1e-12f && c.momTransfer > 0f) {
            float k = c.momTransfer * (fmx * d.dirX + fmy * d.dirY) / flen / (d.wat + ld);
            d.dirX += k * fmx;
            d.dirY += k * fmy;
        }
        float dlen = (float) Math.sqrt(d.dirX * d.dirX + d.dirY * d.dirY);
        if (dlen < 1e-12f) {
            return terminate(c, d, idx, false, ErosionLedger.Exit.DIRECTION);
        }
        d.dirX /= dlen; d.dirY /= dlen;

        d.spd = (float) Math.sqrt(d.spd
                + Math.abs(flat[idx] - h0) * GRAVITY);
        d.posX += d.dirX * Math.min(d.spd, c.spdCap);
        d.posY += d.dirY * Math.min(d.spd, c.spdCap);
        // 出界 return（同循环顶部）
        if (d.posX < 1 || d.posX >= bufSize - 2 || d.posY < 1 || d.posY >= bufSize - 2) {
            return terminate(c, d, d.lastIdx, true, ErosionLedger.Exit.BOUNDARY);
        }
        return false;
    }

    /**
     * 平衡浓度 / 岩性硬度 / 海岸驱动调制 → 邻域笔刷 → track 累积 → 局部 cascade → 速度与蒸发。
     *
     * <p>SH 统一平衡浓度：{@code c_eq=(1+ENTRAINMENT·flowGate)·max(0,−dh)·seaAtten}，
     * 入海按 {@code seaFade·exp(−depth/SEA_ATTEN_DEPTH_E)} 逐步衰减（2026-12-23 用户口径）。</p>
     */
    private void postMoveDrop(DropCtx c, DropState d, int st, boolean disOnly) {
        float[] flat = c.flat;
        int bufSize = c.bufSize;
        int nix = (int) d.posX, niy = (int) d.posY;
        float nfx = d.posX - nix, nfy = d.posY - niy;
        int nidx = niy * bufSize + nix;
        d.lastIdx = nidx; d.nix = nix; d.niy = niy;
        float nH0 = flat[nidx] * (1 - nfx) * (1 - nfy)
                  + flat[nidx + 1] * nfx * (1 - nfy)
                  + flat[nidx + bufSize] * (1 - nfx) * nfy
                  + flat[nidx + bufSize + 1] * nfx * nfy;
        float dh = nH0 - d.h0;
        d.dh = dh;
        float flowGate = shGate ? erfApprox(0.4f * d.ld) : d.ld / (d.ld + FLOW_SCALE);
        if (nH0 < c.seaNorm) d.seaFade *= SEA_ATTEN_PER_STEP;
        float seaDepth = Math.max(0f, c.seaNorm - d.h0);
        float seaAtten = d.seaFade * (float) Math.exp(-seaDepth / SEA_ATTEN_DEPTH_E);
        float heightDrop = Math.max(0f, -dh);
        float c_eq = (1f + ENTRAINMENT * flowGate) * heightDrop * seaAtten;
        float baseRate = c.scale == 0 ? ERODE_C : (c.scale == 1 ? ERODE_M : ERODE_F);
        float effD = RELAX_RATE * (c.erodeSpeed / baseRate);
        float delta = effD * (c_eq - d.sed);
        if (delta > 0f) {
            delta = modulateErosion(c, d, delta);
        }
        float brushDelta = delta;
        float sedBefore = d.sed;
        long diagBrushStart = DIAG ? System.nanoTime() : 0;
        if (!d.tracking && !disOnly) {
            if (DIAG) {
                diagBrushCells += c.bn;
                diagBrushCellsByScale[c.scale] += c.bn;
                diagBrushLoops++;
                if (brushDelta == 0f) diagZeroDeltaLoops++;
            }
            applyBrush(c, d, d.idx, delta, sedBefore);
        }
        if (DIAG) {
            long brushNs = System.nanoTime() - diagBrushStart;
            diagBrushNs += brushNs;
            diagBrushNsByScale[c.scale] += brushNs;
        }
        if (c.ledger != null) c.ledger.brush(d.sed - sedBefore);

        // ---- track 累积（SH water.h:113-117；disOnly 只写 disT 不写 mom） ----
        if (disOnly) {
            c.disT[d.idx] += d.wat;
        } else {
            c.disT[d.idx] += d.wat;
            c.momXT[d.idx] += d.wat * d.dirX * Math.min(d.spd, c.spdCap);
            c.momYT[d.idx] += d.wat * d.dirY * Math.min(d.spd, c.spdCap);
        }
        // ---- 局部 cascade（每 CASCADE_INTERVAL 步；tracking/disOnly 跳过） ----
        if (!d.tracking && !disOnly && c.cascadeStrength > 0 && st % CASCADE_INTERVAL == 0) {
            if (DIAG) diagCascadeCalls++;
            long diagCascadeStart = DIAG ? System.nanoTime() : 0;
            cascadeLocal(flat, bufSize, nix, niy, c.cascadeStrength, c.hs, c.cas, c.ledger);
            if (DIAG) diagCascadeNs += System.nanoTime() - diagCascadeStart;
        }
        // NaN/Inf 守卫（陡峭下坡 spd² + dh·GRAVITY < 0 → sqrt(NaN) 时降为 0.1）
        float speedSq = d.spd * d.spd + dh * GRAVITY;
        d.spd = speedSq > 1e-12f ? (float) Math.sqrt(speedSq) : 0.1f;
        if (d.spd <= 0) {
            terminate(c, d, d.lastIdx, false, ErosionLedger.Exit.SPEED);
            return;
        }
        // ★ 2026-08-14 湖泊溢出续流：STALL 达阈值转 tracking；梯度恢复则恢复侵蚀。
        if (!disOnly) {
            if (d.spd < c.stallSpeed && Math.abs(brushDelta) < c.stallDelta) {
                if (++d.stall >= STALL_MAX) d.tracking = true;
            } else {
                d.stall = 0;
                d.tracking = false;
            }
        }
        d.wat *= (1 - EVAP_RATE);
    }

    /** 侵蚀侧调制：岩性抗蚀性（风化层优先）与海岸只读驱动（只作用于 delta>0）。 */
    private float modulateErosion(DropCtx c, DropState d, float delta) {
        int hwx = c.ox + (d.idx % c.bufSize) - c.pad;
        int hwz = c.oz + (d.idx / c.bufSize) - c.pad;
        float resistance = -1f;
        if (c.regolith != null && c.regolith[d.idx] > 1e-6f && c.reg != null) {
            // 风化层优先：中心格仍有 regolith → 按松散层抗蚀性调制。
            resistance = sampleHardness(c.reg.resistance, c.reg.n, c.reg.originX, c.reg.originZ,
                    hwx, hwz);
        } else if (c.hard != null) {
            resistance = sampleHardness(c.hard.grid, c.hard.n, c.hard.originX, c.hard.originZ,
                    hwx, hwz);
        }
        if (resistance >= 0f) delta *= hardnessFactor(resistance);
        // W4b：海岸只读驱动调制同一侵蚀 delta（只作用于侵蚀侧，不改沉积）。
        if (marineEnergy != null) {
            float marine = marineEnergy[d.idx];
            if (marine > 0f) delta *= 1f + MARINE_GAIN * marine;
        }
        return delta;
    }

    /** 笔刷邻域分布 + 粒度/供给/风化层记账 + Phase 0 逐滴统计（仅 !tracking 且 !disOnly 调用）。 */
    private void applyBrush(DropCtx c, DropState d, int idx, float delta, float sedBefore) {
        float[] flat = c.flat;
        int bufSize = c.bufSize;
        int pad = c.pad;
        for (int b = 0; b < c.bn; b++) {
            int bi = idx + c.bOff[b];
            if (bi < 0 || bi >= flat.length) continue;
            if (c.locked != null) {
                int bz = bi / bufSize, bx = bi % bufSize;
                int bzL = bz - pad, bxL = bx - pad;
                if (bzL >= 0 && bzL < c.baseSize && bxL >= 0 && bxL < c.baseSize
                        && c.locked[bzL][bxL]) continue;
            }
            float weigh = delta * c.bWgt[b];
            if (weigh == 0f) continue;
            flat[bi] -= weigh;
            d.sed += weigh;
            // W1-B：同一笔进出记到粒度账本（正 = 取料，负 = 落淤）。不改高度。
            if (grain != null) grain.exchange(bi, weigh);
            if (c.supplyOut != null && weigh > 0f) c.supplyOut[bi] += weigh;
            // S2.2：把取料优先记到 regolith；耗尽后剩余才算基岩。
            if (c.regolith != null && weigh > 0f) {
                float fromRegolith = Math.min(weigh, c.regolith[bi]);
                if (fromRegolith > 0f) {
                    c.regolith[bi] -= fromRegolith;
                    if (c.ledger != null) c.ledger.regolithEroded(fromRegolith, c.scale);
                }
            }
        }
        if (c.stats != null) {
            // 一步内 delta 的符号固定、bWgt 非负 ⇒ 步净量即 Σ|weigh|。
            float stepWeigh = d.sed - sedBefore;
            c.stats.abs += Math.abs(stepWeigh);
            c.stats.net += stepWeigh;
            c.stats.cells += c.bn;
            if (d.ix >= c.stats.owLo && d.ix < c.stats.owHi
                    && d.iy >= c.stats.owLo && d.iy < c.stats.owHi) {
                c.stats.inCells += c.bn;
                c.stats.inAbs += Math.abs(stepWeigh);
                c.stats.inSteps++;
            }
            int disp = Math.max(Math.abs(d.ix - c.stats.spawnX), Math.abs(d.iy - c.stats.spawnY));
            if (disp > c.stats.maxDisplacement) c.stats.maxDisplacement = disp;
        }
    }

    /** SoilMachine seep 简化：表层水先蒸发一部分，再渗入土壤孔隙容量。 */
    private void seepWater(int bufSize, float[] regolith) {
        for (int i = 0; i < water.length; i++) {
            float w = water[i];
            if (w <= 1e-9f) continue;
            w *= (1f - WATER_EVAP);
            float cap = regolith != null
                    ? Math.max(0f, regolith[i]) * SOIL_POROSITY : SOIL_CAPACITY_FALLBACK;
            float room = Math.max(0f, cap - soilWater[i]);
            if (room > 0f) {
                float t = Math.min(w, room);
                w -= t;
                soilWater[i] += t;
            }
            water[i] = w;
        }
    }

    /**
     * P3 水层局部 cascade（SoilMachine 型）：按水面高差搬运 water，
     * 填洼后水面趋平；海/缓冲边界吸收。只操作本 tile 的 water 字段，不新建求解器。
     */
    private void cascadeWater(float[] flat, int bufSize, float seaNorm, int passes) {
        for (int p = 0; p < passes; p++) {
            boolean reverse = (p & 1) == 1;
            for (int zi = 1; zi < bufSize - 1; zi++) {
                int z = reverse ? bufSize - 1 - zi : zi;
                for (int xi = 1; xi < bufSize - 1; xi++) {
                    int x = reverse ? bufSize - 1 - xi : xi;
                    int i = z * bufSize + x;
                    float w = water[i];
                    if (w <= 1e-9f) continue;
                    float surf = flat[i] + w;
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if (dx == 0 && dz == 0) continue;
                            int nx = x + dx, nz = z + dz;
                            int nb = nz * bufSize + nx;
                            if (flat[nb] <= seaNorm) {
                                float t = Math.min(w, Math.max(0f, surf - seaNorm) * 0.5f);
                                if (t > 0f) { water[i] -= t; w -= t; surf -= t; }
                                continue;
                            }
                            float surfB = flat[nb] + water[nb];
                            float diff = surf - surfB;
                            if (diff <= 0f) continue;
                            float t = Math.min(w, diff * 0.5f);
                            if (t <= 0f) continue;
                            water[i] -= t; water[nb] += t;
                            w -= t; surf -= t;
                        }
                    }
                }
            }
        }
    }

    /** 局部 cascade：8 邻居按高度排序 + 距离加权 settling（SH 原版语义）。
     *  hs：wu→块 换算（dist 为 wu 格距，×hs 还原块距离，2026-08-10 wu 化）。
     *  cas：本次 {@code runErosionOnFlat} 独占的邻居 scratch（★ 2026-10-28 R3 分配热点修复）——
     *  由调用方一次分配、逐调用复用；<b>每次调用必须重填 num</b>，且只读 {@code [0,num)}。 */
    private void cascadeLocal(float[] flat, int bufSize, int cx, int cz, float strength, float hs,
                              CascadeScratch cas, ErosionLedger ledger) {
        // 收集 8 邻居（scratch 复用：只写 [0,num)，未用槽位不读）
        final float[] nh = cas.nh;
        final int[] ni = cas.ni;
        int num = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nidx = (cz + dz) * bufSize + (cx + dx);
                if (nidx < 0 || nidx >= flat.length) continue;
                nh[num] = flat[nidx];
                ni[num] = nidx;
                num++;
            }
        }
        if (num < 3) return;
        if (DIAG) diagCascadeSteps += num;

        // 冒泡排序（num=8 足够了）
        for (int i = 0; i < num; i++)
            for (int j = i + 1; j < num; j++)
                if (nh[i] > nh[j]) {
                    float th = nh[i]; nh[i] = nh[j]; nh[j] = th;
                    int ti = ni[i]; ni[i] = ni[j]; ni[j] = ti;
                }

        float curH = flat[cz * bufSize + cx];
        for (int i = 0; i < num; i++) {
            float diff = curH - nh[i];
            if (Math.abs(diff) < 0.001f) continue;

            float ddx = (ni[i] % bufSize) - cx;
            float ddz = (ni[i] / bufSize) - cz;
            float dist = (float) Math.sqrt(ddx * ddx + ddz * ddz);

            // SH 公式：excess = |diff| - dist * maxdiff
            // 2026-08-10 wu 化修正：dist 为 wu 格距，×hs 还原"块"距离 → 阈值不随 HS 漂移
            float excess = Math.abs(diff) - dist * CASCADE_MAXDIFF * hs;
            if (excess <= 0) continue;

            // SH 公式：transfer = settling * excess / 2 (capped at 40% of diff)
            float transfer = strength * excess * 0.5f;
            transfer = Math.min(transfer, Math.abs(diff) * 0.4f);

            if (diff > 0) {
                flat[cz * bufSize + cx] -= transfer;
                flat[ni[i]] += transfer;
            } else {
                flat[cz * bufSize + cx] += transfer;
                flat[ni[i]] -= transfer;
            }
            // W1-B：级联搬的是表层，配比跟着走。
            if (grain != null) {
                int hi = diff > 0 ? cz * bufSize + cx : ni[i];
                int lo = diff > 0 ? ni[i] : cz * bufSize + cx;
                grain.transfer(hi, lo, transfer);
            }
            if (ledger != null) ledger.cascade(transfer);
        }
    }

    // ===== 双平滑（保留，抹微断裂） =====

    private void smoothErosionResult(float[] flat, int bufSize, int pad, int sz, float seaNorm) {
        int radius = 3;
        float radiusSq = radius * radius;
        float smoothingRate = 0.4f;
        int passes = 1;
        int start = pad + radius;
        int end = pad + sz - radius;

        for (int pass = 0; pass < passes; pass++) {
            float[] smoothed = flat.clone();
            // ★ 2026-12-17：改回当前线程顺序行循环 —— 不再用并行流。
            //   ForkJoinPool.commonPool 默认有「逻辑核数-1」个线程；多个 tile 同时在
            //   ProcessRuntime/TerrainPool 上运行时，每个 tile 都再抢 commonPool，
            //   14 核机器会被 4+8+13 个线程吃满，连渲染/交互都卡死。
            //   侵蚀 tile 本身已由上层多线程并行，这里顺序执行既无嵌套并行，
            //   也逐位保持原 smoothing 结果。
            int rowsPerTask = Math.max(1, (end - start) / smoothingParallelism);
            int tasks = (end - start + rowsPerTask - 1) / rowsPerTask;
            for (int t = 0; t < tasks; t++) {
                int z0 = start + t * rowsPerTask, z1 = Math.min(end, z0 + rowsPerTask);
                for (int z = z0; z < z1; z++) {
                    for (int x = start; x < end; x++) {
                        int idx = z * bufSize + x;
                        float h = flat[idx];
                        float heightModifier;
                        if (h <= seaNorm) heightModifier = 0.0f;   // 水下不平滑——保留侵蚀痕迹（沟壑/水下峡谷）
                        else if (h >= seaNorm + 0.25f) heightModifier = 0.0f;
                        else heightModifier = 1.0f - (h - seaNorm) / 0.25f;
                        if (heightModifier <= 0.01f) continue;

                        float total = 0, weights = 0;
                        for (int dz = -radius; dz <= radius; dz++) {
                            for (int dx = -radius; dx <= radius; dx++) {
                                float dist2 = dx * dx + dz * dz;
                                if (dist2 <= radiusSq) {
                                    int ni_z = Math.max(0, Math.min(bufSize - 1, z + dz));
                                    int ni_x = Math.max(0, Math.min(bufSize - 1, x + dx));
                                    int ni = ni_z * bufSize + ni_x;
                                    float weight = 1.0f - dist2 / radiusSq;
                                    total += flat[ni] * weight;
                                    weights += weight;
                                }
                            }
                        }
                        if (weights > 0) {
                            float avg = total / weights;
                            float diff = h - avg;
                            smoothed[idx] = h - diff * smoothingRate * heightModifier;
                        }
                    }
                }
            }
            // 保留原中止语义：被中断 → 抛 CancellationException，
            // 调用方（getOrGenTile）据此丢弃半成品 tile、绝不入缓存。
            // （原先靠 latch.await 抛 InterruptedException 实现；并行流不抛，
            //   故改为显式检查中断位。）
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException("erosion aborted");
            }
            System.arraycopy(smoothed, 0, flat, 0, flat.length);
        }
    }

    private void smoothDepositionZones(float[] flat, float[] flatPre, int bufSize, int pad, int sz) {
        int start = pad + 1;
        int end = pad + sz - 1;
        float[] smoothed = flat.clone();
        // ★ 2026-12-17：同 smoothErosionResult，顺序行循环，禁止 commonPool 嵌套并行。
        int rowsPerTask = Math.max(1, (end - start) / smoothingParallelism);
        int tasks = (end - start + rowsPerTask - 1) / rowsPerTask;
        for (int t = 0; t < tasks; t++) {
            int z0 = start + t * rowsPerTask, z1 = Math.min(end, z0 + rowsPerTask);
            for (int z = z0; z < z1; z++) {
                for (int x = start; x < end; x++) {
                    int idx = z * bufSize + x;
                    float h = flat[idx];
                    float hPre = flatPre[idx];
                    if (h <= 0.05f) continue;
                    float deposition = h - hPre;
                    if (deposition <= 0.005f) continue;
                    float sum = 0;
                    int count = 0;
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if (dx == 0 && dz == 0) continue;
                            int ni_z = Math.max(0, Math.min(bufSize - 1, z + dz));
                            int ni_x = Math.max(0, Math.min(bufSize - 1, x + dx));
                            int ni = ni_z * bufSize + ni_x;
                            sum += flat[ni];
                            count++;
                        }
                    }
                    float avg = sum / count;
                    float diff = h - avg;
                    // ★ 2026-08-12 T3：只削明显孤峰（突出 >0.003e≈1 块），
                    // 保留 1-3 块级沉积微纹理（旧版无条件平均会抹掉细节）
                    if (diff <= 0.003f) continue;
                    float blend = Math.min((diff - 0.003f) * 3.0f, 0.6f);
                    smoothed[idx] = h * (1f - blend) + avg * blend;
                }
            }
        }
        // 保留原中止语义（见 smoothErosionResult 注释）
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("erosion aborted");
        }
        System.arraycopy(smoothed, 0, flat, 0, flat.length);
    }

    // NOTE: 解析流功率侵蚀（applyStreamPower / thermalDiffuse / HeightQuery）已于 2026-07-31 删除：
    // 属未接入生成管线的死代码（流功率方案未完成、早已回退液滴模拟）。多侵蚀特性后续重做。

    // ===== 工具 =====

    private static float clampF(float v, float mn, float mx) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return mn;
        return Math.max(mn, Math.min(mx, v));
    }

    private static long hash(int a, int b) {
        long h = a * 0x9e3779b9L + b * 0x9e3779b9L * 31;
        h = (h ^ (h >>> 16)) * 0x85ebca6bL;
        h = h ^ (h >>> 13);
        h = h * 0xc2b2ae35L;
        h = h ^ (h >>> 16);
        return h;
    }
}
