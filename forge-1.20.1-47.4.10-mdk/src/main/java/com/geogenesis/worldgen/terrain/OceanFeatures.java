package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.noise.*;
import java.util.function.DoubleBinaryOperator;

/**
 * 海洋特征计算器 — 在深海区域叠加地质特征（洋中脊、海山等）。
 *
 * <p>在 CellGenerator.sample() 中 eOcean 计算后、eOcean+eLand 合并前调用。
 * 只返回 delta（≥0，仅抬升海床），由调用方叠加到 eOcean 并 clamp。
 * 仅在 eOcean < 0 时生效，不触及陆地。
 *
 * <p>海山中心水深检查（v2 新增）：每个潜在海山在生成前检查中心点的真实 eOcean
 * （不含海山增量）。若中心点水深不足（eOcean > -0.20），则跳过该海山。
 *
 * <p>海山形状（去圆化重构）：改用共享 VolcanicShape 库，含域扭曲 + 各向异性 +
 * 三种剖面（锥形 / 平顶 guyot / 环状 caldera）。修复旧 48 位哈希截断导致
 * radius 恒为 70、amp 与 chance 位重叠污染的 bug（形状 / 几何改用独立 64 位哈希）。
 */
public final class OceanFeatures {

    // ===== 海山/海底火山：粗格点高斯鼓包 + 域扭曲去圆化 =====
    private final Noise seamountWarpX, seamountWarpZ; // 海山域扭曲 @1/200

    // ===== ★ 阶段七 B（2026-11-17）：脊轴分段感——沿走向的蜿蜒 + 分段高度 =====
    /**
     * 轴向高度分段（波长 1100wu）：段间脊轴高度差 ±40%——真实 MOR 的分段性。
     *
     * <p>蜿蜒偏移<b>不在这里</b>：脊带与轴部裂谷必须用<b>同一个</b>偏移函数
     * 但<b>不能</b>用「给无符号距离加偏移」的方式平移脊轴（会消失/裂双谷）——
     * 详见 {@code compute} 的脊段注释。</p>
     */
    private final Noise axSegment;
    /** ★ 2026-12-09 v2 岛弧链调制（620/1500wu 两频段）与弧轴摆动（760wu）。 */
    private final Noise arcChainA, arcChainB, arcWobble;
    /** v2 岛弧火山岛的域扭曲噪声与格点种子。 */
    private final Noise arcShapeNoise;
    private long arcIslandSeed;
    /** v2 岛弧出水开关：仅 v2 生产打开；关闭时本类逐行为与旧版一致。 */
    private boolean v2Landmarks;
    /** 世界种子（轴向分段/海山撒点用）。 */
    private long worldSeed;
    /** 粗格点间距（块）。每个格子约 20% 概率生成一座海山。
     *  2026-08-06 调稀：用户反馈海山太多。网格保持 500（相位/深度过滤不变），概率 40%→20%
     *  → 数量线性降为原来的 52%。曾试 800/650 网格（相位漂移+深度区重合不确定）与 15%
     *  （4096 区域期望 <1 座、波动到 0）——20% 为"少一半且可见"的平衡点。 */
    private static final double SEAMOUNT_GRID = 500.0;
    /** 海山生成概率（0~65535 阈值） */
    private static final int SEAMOUNT_CHANCE = (int) (0.20 * 65536);
    /** 海山半径范围 [min, max) */
    private static final double SEAMOUNT_RADIUS_MIN = 70.0;
    private static final double SEAMOUNT_RADIUS_RANGE = 80.0; // 70~150
    /** 海山抬升幅度范围 [min, max)（e 单位） */
    private static final double SEAMOUNT_AMP_MIN = 0.08;
    private static final double SEAMOUNT_AMP_RANGE = 0.08; // 0.08~0.16
    private long seamountSeed;

    /**
     * 海山中心水深检查器。
     * 接受 (centerX, centerZ) → 该点的 eOcean（不含海山增量）。
     * 若返回的 eOcean > -0.20，海山中心不够深 -> 跳过。
     */
    private DoubleBinaryOperator seamountCenterDepthCheck;
    /**
     * 海山中心深度检查的纯记忆化缓存（键 = 中心点 floor 坐标）。
     * 中心位置只由 (cx,cz) 的确定性哈希给出，同一座海山的深度检查会被附近所有
     * 世界点重复调用；缓存后每座海山只算一次，产出逐位不变。
     */
    private final java.util.concurrent.ConcurrentHashMap<Long, Double> seamountDepthCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    public OceanFeatures() {
        // ★ 2026-11-18：ridgeNoise（Ridge 1/600 + Warp 200）与 blockNoise（100wu）已删除。
        //   它们是「脊带专属纹理」——只带内有值 ⇒ 与带外的 CrustField 丘陵场
        //   在 FOOT=200 处质感突变，读成人工分界线（用户截图圈出）。
        //   （更早它们承担的「脊线蜿蜒/轴向细节」职责，蜿蜒已证否——
        //     给无符号距离加偏移会让谷消失或裂成双谷，见 compute 脊段注释。）
        //   统一纹理方案：全洋底共用 CrustField 丘陵场（已加 150/75wu 细倍频），
        //   脊增量只提供光滑海拔剖面，不再自带纹理。
        // 海山域扭曲（去圆化）：低频 Simplex @1/200，幅度由每座 radius 缩放
        this.seamountWarpX = new Frequency(new Simplex(705), 1.0 / 200.0);
        this.seamountWarpZ = new Frequency(new Simplex(706), 1.0 / 200.0);
        // ★ 阶段七 B：轴向分段（1100wu）——沿轴高度变化（蜿蜒位置偏移已证否）
        this.axSegment = new Frequency(new Simplex(708), 1.0 / 1100.0);
        // ★ 2026-12-09 v2 岛弧：沿走向的链调制（两频段叠加，避免规则正弦/等距点列）。
        //   波长回到 chain-10 的 620/1500wu（改用 2D 坐标采样，不再用会跳变的 alongCoord）。
        this.arcChainA = new Frequency(new Simplex(709), 1.0 / 620.0);
        this.arcChainB = new Frequency(new Simplex(710), 1.0 / 1500.0);
        // 弧轴位置/宽度摆动：让出水海岸线破碎，而不是两条平行的等距线。
        this.arcWobble = new Frequency(new Simplex(711), 1.0 / 760.0);
        // v2 岛弧：火山岛域扭曲（幅度随岛半径缩放）。
        this.arcShapeNoise = new Frequency(new Simplex(712), 1.0 / 550.0);
        // 默认：无检查（向后兼容）
        this.seamountCenterDepthCheck = null;
    }

    /**
     * 设置海山中心水深检查器。由 CellGenerator 注入。
     * @param checker (centerX, centerZ) → 该点的预海山 eOcean 值
     */
    public void setSeamountDepthChecker(DoubleBinaryOperator checker) {
        this.seamountCenterDepthCheck = checker;
        seamountDepthCache.clear();
    }

    /**
     * v2 岛弧模式：弧高放大、沿走向链调制、链峰局部出水。
     *
     * <p>只由 {@code MorphTerrainSampler} 在 v2 模式打开；默认关闭时
     * {@link #compute} 完全走旧路径（生产 P1 逐位不变）。</p>
     */
    public void setV2Landmarks(boolean enabled) {
        this.v2Landmarks = enabled;
    }

    /** 海洋特征计算结果（分离各分量，供 CellGenerator 分类用） */
    public static final class FeatureResult {
        public final double total;     // 总增量
        public final double ridge;     // 洋中脊增量
        public final double seamount;  // 海山增量
        /**
         * ★ 2026-09-13 Phase T6：俯冲带剖面增量（{@link TectonicField#oceanProfile} 透传），
         * <b>正部</b> = 火山弧（离轴隆起，分类时可作 {@code SEAMOUNT}）。
         * 海沟由 {@link CrustField} 单独负责，不再通过本字段重复写入 deep 锚。
         */
        public final double arc;
        public final double baseE;     // 预特征基面 e（分类深度判定用，避免特征抬升自相矛盾）
        /**
         * ★ 阶段七 B：洋中脊<b>带成员资格</b> ∈[0,1]（与高度增量解耦）。
         *
         * <p>为什么需要：脊剖面里地堑谷底的高度增量低于脊肩（谷是下沉的），
         * 若用 {@code ridge}（高度）做类型判定，地堑会被排除在 SUBMARINE_RIDGE
         * 之外——但地堑是洋中脊的一部分。本字段只表达「在不在脊带内」。</p>
         */
        public final double ridgeEnvelope;
        /**
         * ★ 2026-12-09 v2：本点允许高出海平面的额外余量（e 单位，≥0）。
         * 只由岛弧链峰/热点最年轻锥给出；生产（非 v2）恒 0，
         * 供 {@code MorphTerrainSampler} 的海床守护分账。
         */
        public final double emerge;
        public FeatureResult(double total, double ridge, double seamount, double baseE) {
            this(total, ridge, seamount, 0.0, baseE, ridge > 0 ? 1 : 0);
        }
        public FeatureResult(double total, double ridge, double seamount, double arc, double baseE) {
            this(total, ridge, seamount, arc, baseE, ridge > 0 ? 1 : 0);
        }
        public FeatureResult(double total, double ridge, double seamount, double arc,
                             double baseE, double ridgeEnvelope) {
            this(total, ridge, seamount, arc, baseE, ridgeEnvelope, 0.0);
        }
        public FeatureResult(double total, double ridge, double seamount, double arc,
                             double baseE, double ridgeEnvelope, double emerge) {
            this.ridgeEnvelope = ridgeEnvelope;
            this.emerge = emerge;
            this.total = total;
            this.ridge = ridge;
            this.seamount = seamount;
            this.arc = arc;
            this.baseE = baseE;
        }
    }

    /** 播种所有噪声节点 + 海山种子偏移 */
    public void seed(long worldSeed) {
        Noises.seedAll(seamountWarpX, worldSeed, 0);
        Noises.seedAll(seamountWarpZ, worldSeed, 0);
        Noises.seedAll(axSegment, worldSeed, 0);
        Noises.seedAll(arcChainA, worldSeed, 0);
        Noises.seedAll(arcChainB, worldSeed, 0);
        Noises.seedAll(arcWobble, worldSeed, 0);
        Noises.seedAll(arcShapeNoise, worldSeed, 0);
        this.arcIslandSeed = worldSeed + 555_121L;
        this.worldSeed = worldSeed;
        this.seamountSeed = worldSeed + 987654321L;
        seamountDepthCache.clear();
    }

    /**
     * 计算海洋特征增量 delta。
     *
     * <p>★ 2026-09-13 Phase T6：洋中脊的<b>位置</b>改由构造场驱动（{@code tect}），
     * 火山弧由 {@link TectonicField#oceanProfile} 的<b>正部</b>透传。详见各段注释。</p>
     *
     * @param wx      世界 X 坐标
     * @param wz      世界 Z 坐标
     * @param eOcean  当前海洋基面 e ∈ [-1, 0]
     * @param cBiased 偏置大陆性（仅保留签名兼容，未用）
     * @param tect    构造采样结果（{@code null} 时退回"无构造版"：洋中脊无门控、无火山弧，
     *                与 T6 接入前等价，便于回滚与对照）
     * @param arcProf {@link TectonicField#oceanProfile} 的剖面值（正=火山弧），由调用方
     *                传入。本方法只取正部作离轴火山弧；海沟由 {@link CrustField}
     *                负责，避免同一 deep 锚被重复开挖。
     */
    public FeatureResult compute(double wx, double wz, double eOcean, double cBiased,
                                 TectonicField.Sample tect, double arcProf) {
        // 修复：原版 `if (eOcean >= 0) return 0` 是硬阈值，在 eOcean=0 的海岸线产生跳变
        // （火山贡献最高 0.16 e ≈ 41 blocks → 大断裂面）。改用 smoothstep 淡入，
        // 保证海陆过渡带地形连续。海岸线上 eOcean=0 → fade=0，仍无海山贡献。
        // 2026-08-06 修复：fade 语义 = "深海 1 / 近岸 0"（x 越低值越大）→ 必须 1-smoothstep(low,high,x)。
        // 原 smoothstep(0,-0.05,...) 区间反转与平滑版（无 1-）都会使 fade 恒 0，海山/洋中脊从未生成
        // （探针实测 maxSeamountAmp=0）。
        double fade = eOcean < 0 ? 1.0 - smoothstep(-0.05, 0.0, eOcean) : 0.0;
        if (fade <= 0.0) return new FeatureResult(0, 0, 0, 0, eOcean);

        double ridgeDelta = 0.0;
        double seamountDelta = 0.0;
        double arcDelta = 0.0;
        double ridgeEnvelope = 0.0;

        // 1. 洋中脊：smoothstep 平滑淡入（eOcean ≥ -0.08 无脊，≤ -0.25 全幅）
        // 2026-08-06 修复：ridgeFade 语义 = "深海 1 / 浅海 0" → 1-smoothstep(-0.25,-0.08,eOcean)。
        // 原实现（区间反转 / 无 1-）ridgeFade 恒 0，洋中脊从未生效。
        double ridgeFade = eOcean < -0.08 ? 1.0 - smoothstep(-0.25, -0.08, eOcean) : 0.0;
        if (ridgeFade > 0) {
            double ridgeOut = 0.0;
            if (tect != null) {
                // ★★ 2026-11-20：洋中脊门控改用类型化离散场。
            //   strengthDiv 是最近离散边界的连续拉张强度，distDiv 是到该类
            //   边界的连续距离；二者分工明确：前者决定构造资格，后者决定
            //   脊带横剖面。汇聚/走滑边界不会再通过 conv 混合污染脊资格。
            //
            //   ★ 门槛按【实测分布】标定，不照抄旧 conv 的 0.18/0.42：
            //     StrengthDistributionProbe 在正典种子 ±7000wu 上统计
            //     「distDiv<50wu 的离散边界带内」strengthDiv 分位：
            //       P50=0.295  P75=0.556  P90=0.651  mean=0.363
            //     旧门槛（0.10, 0.35）要 0.35 才满权 ⇒ 中位边界只拿 0.45 资格
            //     （RidgeViewProbe 剖面实测 constitution=0.45，脊肩只有 0.028e
            //     而设计 SHOULDER_H=0.085e）⇒ 脊"位置对但几乎看不见"。
            //     现门槛 (0.05, 0.30)：P50 处 ≈满权、P25 附近仍明显衰减，
            //     既恢复设计幅度，又保留「弱拉张脊更低」的区分度。
            // ★ 2026-12-09（v2）：ridge 资格改用 {@code max(0,−convRaw)}（全对加权平均，
            //   连续），不再用 {@code strengthDiv}（"最近离散边界"的强度——候选
            //   切换时 1~2 格内可从 0.3 跳到 0，脊带随之被切断）。与 2026-12-06
            //   地壳"拉薄"改用 convRaw 是同一类修复。生产保留 strengthDiv。
            double constitution = v2Landmarks
                    ? smoothstep(0.05, 0.30, Math.max(0.0, -tect.convRaw()))
                    : smoothstep(0.05, 0.30, tect.strengthDiv());
            // ★ 2026-11-20：判据由「distDiv < TYPE_DIST_INF」改为「constitution > 0」。
            //   原因：类型化距离不再用 1e6 表示"无边界"，而是平滑趋向有界上界 2000wu
            //   （消除硬二分，见 TectonicField 收尾段）。`distDiv < 1e6` 在新口径下恒真，
            //   会退化成「任何地方都长洋中脊」。而 constitution 已由 strengthDiv 平滑门控
            //   （strengthDiv 本身在无离散边界时平滑趋 0）⇒ 只靠它就够，且语义更直接：
            //   "这条边界是不是离散型"由**强度**回答，不该由距离的哨兵值回答。
            if (constitution > 0.0) {
                double along = tect.alongCoord();
                // distDiv 只作为到最近离散边界的单调距离包络，不作为噪声坐标。
                // 无离散边界时为 TYPE_DIST_INF，RidgeProfile 与包络自然归零。
                //
                // ★★ 2026-12-09（v2）：脊带断面距离改用 {@code distRaw}
                //   （未平滑的原始距离 = max(0,(d2−d1)/2)）。dist/distDiv 在
                //   「边界影响带边缘」会从有限值直接跳到内部大值，20wu 内可跳
                //   ~65wu ⇒ 脊带被切断（用户圈图，ridge 0.062→0）。
                //   distRaw 处处连续，只在配对切换处有 ≤2.2wu 的合法跳变。
                //   资格仍由 constitution（strengthDiv）门控 ⇒ 汇聚边界处不会长脊。
                //   生产（非 v2）保持原字段。
                double d = v2Landmarks ? tect.distRaw() : tect.distDiv();
                    // ★★ 第 4 条（2026-11-19 用户裁定「这个可以修正」）：
                    //   <b>洋中脊改回隆起</b>——schema159 按博客原文
                    //   "divergent boundaries lower terrain" 翻成了"裂谷槽（向下）"，
                    //   那是<b>游戏化简化</b>，与地质事实相反：
                    //   NOAA《What is a mid-ocean ridge?》原文实测：脊顶平均水深
                    //   2500m，深海平原 4000~6000m ⇒ <b>洋中脊比周围高 2~3km</b>。
                    //   机制 = 拉张时地幔物质上涌、新洋壳生成把地形顶起来。
                    //   ⇒ 用回 RidgeProfile.height()：脊肩隆起 + 轴部 U 形谷
                    //   （SHOULDER_H=0.085e 脊肩、RIFT_DEPTH=0.090e 轴谷——
                    //   对应 NOAA 说的"慢速扩张脊有深裂谷"；我们不分速率，
                    //   统一取慢速脊形态）。
                    //   沿轴 segment/串珠/谷深分段机制全部保留（调制起伏）。
                    // ★ 地堑深度沿轴分段（2026-11-18）：部分段谷深趋零（无谷段）
                    //   ——真实 MOR 的轴谷深度沿轴强烈变化，有的段几乎无谷。
                    //   没有它，中央暗线就是一条贯通的直线（用户圈出的「平滑曲线」）。
                    double valleyScale = 0.55 + 0.45 * smoothstep(-0.6, 0.6,
                            axSegment.compute(along * 1.4 + 21.4, 0.0));
                    double profile = RidgeProfile.height(d, valleyScale);   // ★ 第 4 条：隆起剖面
                    if (d < RidgeProfile.FOOT) {
                        // 轴向高度分段：段间 ±35%（真实 MOR segment 尺度 800~1500wu）
                        double segment = 0.78 + 0.45 * axSegment.compute(along, 0.0);
                        // ★ 轴向串珠（2026-11-18 v2）：500wu 波长肩高调制 ±15%——
                        //   沿轴<b>连续</b>缓起伏（不断成碎段）。
                        double beads = 0.925 + 0.15 * axSegment.compute(along * 2.2 + 9.7, 0.0);
                        // ★★ 2026-11-18 统一纹理（用户："山脊与其他地形的衔接"仍见分界线）：
                        //   fabric/breakUp/rough 与 blockTex <b>全部删除</b>。它们是
                        //   「脊带专属纹理」——只带内有值、带外恒 0，与 CrustField
                        //   丘陵场在 FOOT=200 处质感突变 ⇒ 俯视图上脊带边缘是
                        //   一条人工分界线（海拔 C¹ 也救不了质感跳变）。
                        //   现在脊增量 = 纯光滑海拔剖面（profile×segment×beads），
                        //   纹理全部由 CrustField 丘陵场统一提供（全洋底同一套）。
                        // ★★ 2026-11-17 修「点状虚线折痕」（用户截图圈出）：
                        //   旧实现 scale = min(1, maxAdd/add) 是<b>硬钳制</b>——
                        //   add == maxAdd 的等值线是一条绕脊肩的曲线，线上下
                        //   坡度突变（一侧削平台地、一侧正常斜坡）⇒ hillshade
                        //   放大后成一圈圈<b>点状虚线</b>，且被噪声调制碎成点链。
                        //   这违反项目铁律（本类弧光项注释原话：「用 smoothMin
                        //   而非 Math.min：后者一阶不连续会留折痕」——同一段代码
                        //   里海沟项早就用了 smoothMin，我却给脊项用了 Math.min）。
                        //   现改为 C¹ 软钳制 smoothMin（宽 0.04e ≈ 5 格）。
                        double add = profile * segment * beads;
                        double maxAdd = Math.max(0.0, -eOcean - RIDGE_SEA_MARGIN);
                        double capped = add > 0
                                ? TectonicField.smoothMin(add, maxAdd, 0.04) : add;
                        ridgeOut = capped * constitution;
                        // 类型包络：脊带成员资格（谷底也算——地堑是洋中脊的一部分）。
                        //   用 distRaw 判定：d < FOOT 全带。
                        ridgeEnvelope = constitution * (1.0 - smoothstep(
                                RidgeProfile.FOOT * 0.75, RidgeProfile.FOOT, d));
                    }
                }
            }
            ridgeDelta = ridgeOut * ridgeFade;
        }

        // 2. 海山/海底火山（域扭曲去圆化 + 共享 VolcanicShape 形状）
        seamountDelta = seamountCompute(wx, wz);

        // 3. ★ Phase T6：俯冲带剖面（火山弧 + 海沟窄槽）
        //   剖面值 arcProf 由 TectonicField.oceanProfile 给出：
            //   正部 = 离轴火山弧（dist≈210），负部由 CrustField 的窄海沟负责。
            //   OceanFeatures 只保留正部，避免同一 deep 锚重复开挖。
        //
        //   ★ 为何用【独立的 arcFade】而非上面那个 fade：
        //     fade = 1−smoothstep(−0.05, 0, eOcean) 的语义是"只要 eOcean<0 就几乎满值"
        //     —— 浅海（eOcean≈−0.05）也拿 ~0.6。这对**海山**是设计意图（浅海也有海底丘），
        //     但把 +0.10 e 的弧放在浅海上会**抬出水面造岛**（本项目的海陆边界由类型权重
        //     竞争决定，一旦弧把某个 OCEAN 权重点的 e 推过 0，就会长出一块**非预期小岛**）。
        //     故弧/槽用"深海才满值"的 arcFade。
        //
        //   ★ 门槛取值有实测依据（初版设 −0.30~−0.12 是错的）：
        //     剖线实测（OceanTypeProbe 的 [PROFILE]）显示【汇聚边界处的 eOcean 典型值 ≈ −0.20】，
        //     而初版渐变带中心恰是 −0.21 ⇒ 典型汇聚点被压到 **0.39 倍**
        //     （实测弧峰仅 0.0075 e ≈ 1.4 块、海沟仅 −0.0058 e）—— 门控把该服务的位置压死了。
        //     现值 −0.16~−0.10：−0.20 处 arcFade=1（满值），−0.15 处 ≈0.93，−0.10 以上为 0。
        //
        //   ★ 安全性证明（为何仍绝不露头）：满值区 eOcean ≤ −0.16，弧峰 0.10
        //     ⇒ 最高 −0.06 < 0；渐变区 arcFade=k 时 eOcean ∈[−0.16,−0.10]，
        //     叠加 ≤ k×0.10 ⇒ 最高 ≤ −0.16+k×0.16−… 恒 < 0。故**数学上不可能抬出海平面**。
        double arcEmerge = 0.0;
        double arcFade = eOcean < -0.10 ? 1.0 - smoothstep(-0.16, -0.10, eOcean) : 0.0;
        if (arcFade > 0.0) {
            {
            double v = Math.max(0.0, arcProf) * arcFade;
            // ★ 软天花板：限制弧相对【基面 eOcean】的抬升量（防浅海露头）
            //     arc ≤ cap = (−eOcean) − MARGIN
            //   深海（|eOcean|≈0.35）cap ≫ 弧幅(0.10) ⇒ **完全不生效**，弧形态不变；
            //   浅海/近岸（cap 小）才压缩 —— 那里 arcFade 本就≈0，此限是**双保险**。
            //   用 smoothMin 而非 Math.min：后者一阶不连续会留折痕（项目铁律）。
            //
            //   ★ 诚实记录（实测，勿误信为"已杜绝造岛"）：本限**只约束弧相对基面的量**，
            //     无法约束 eLand。探针差分归因实测仍有 **1 例**（602 弧作用点中）出现
            //     "无弧为海、有弧为陆" —— 该点 eOcean=−0.250（深海，门控通过）但
            //     **eLand=−0.0033**（类型场与 c 场不一致，陆形场几乎恰在海平面），
            //     此时任何正值海床特征（含既有的**洋中脊**，同类 21 例）都会把它抬出水面。
            //     ⇒ 这是**本架构的既有特性**（正值特征 × oceanW 软加权于 eLand≈0 处），
            //       **非 T6 引入**；弧（1 例）实际比洋中脊（21 例）还轻。
            //     彻底消除需改"海陆判定由类型场与 c 场双场决定"这一用户既定架构，超出本次范围。
            if (v > 0.0) {
                double cap = -eOcean - ARC_SEA_MARGIN;
                arcDelta = cap <= 0.0 ? 0.0 : TectonicField.smoothMin(v, cap, ARC_SOFT_SAT);
            } else {
                arcDelta = 0.0;       // 负部海沟由 CrustField 单独负责
            }
            }
        }

        double total = (ridgeDelta + seamountDelta) * fade + arcDelta;
        // ★ 2026-11-19（裂谷范式）：of.ridge 语义 = 脊带强度（≥0 的带成员度量），
        //   裂谷翻转后 ridgeDelta 为负 ⇒ 取幅值。生产无直接消费（类型判定走
        //   ridgeEnvelope）；探针门禁以 of.ridge>0.02 统计脊带活跃格。
        return new FeatureResult(total, Math.abs(ridgeDelta) * fade, seamountDelta * fade,
                                 arcDelta, eOcean, ridgeEnvelope * fade, arcEmerge);
    }

    /**
     * v2 岛弧的离散火山岛（对象式）：3×3 格点哈希 + conv 门控 + 复合锥。
     *
     * <p>构造场只用于「这一格能否长岛」（conv 门控）；岛体是局部锥，
     * 位置/半径/峰高/朝向/扁率全部由格点哈希抖动，主锥外带 2 个寄生锥。
     * 因此不依赖任何距离场的连续性 —— 配对切换处最多让某座岛出现/消失，
     * 不会在地形上留下沿等值线的直边。</p>
     *
     * @return {高度增量 e, 出水配额 e}
     */
    private double[] arcIsland(double wx, double wz, TectonicField.Sample tect) {
        double gate = smoothstep(0.15, 0.55, tect.conv());
        if (gate <= 0.0) return new double[]{0.0, 0.0};
        long gx = (long) Math.floor(wx / V2_ARC_ISLAND_GRID);
        long gz = (long) Math.floor(wz / V2_ARC_ISLAND_GRID);
        double best = 0.0;
        double emerge = 0.0;
        for (long dz = -1; dz <= 1; dz++) {
            for (long dx = -1; dx <= 1; dx++) {
                long cgx = gx + dx;
                long cgz = gz + dz;
                long cell = hashCell64(cgx, cgz, arcIslandSeed);
                if ((cell & 0xFFFFL)
                        >= (long) (V2_ARC_ISLAND_PROB * gate * 65536.0)) {
                    continue;
                }
                double cx = (cgx + 0.5 + 0.7 * (f01(cell, 1) - 0.5)) * V2_ARC_ISLAND_GRID;
                double cz = (cgz + 0.5 + 0.7 * (f01(cell, 2) - 0.5)) * V2_ARC_ISLAND_GRID;
                double r = lerp(V2_ARC_ISLAND_R_MIN, V2_ARC_ISLAND_R_MAX, f01(cell, 3))
                        * (0.78 + 0.44 * f01(cell, 4));
                double peak = V2_ARC_ISLAND_PEAK_E * (0.70 + 0.55 * f01(cell, 5));
                double ang = 2.0 * Math.PI * f01(cell, 6);
                double asx = 0.62 + 0.72 * f01(cell, 7);
                double asz = 0.62 + 0.72 * f01(cell, 8);
                best = smoothMax(best,
                        arcCone(wx, wz, cx, cz, r, peak, ang, asx, asz), 0.01);
                emerge = smoothMax(emerge, V2_ARC_EMERGE_MAX
                        * coneApex(wx, wz, cx, cz, r, ang, asx, asz), 0.005);
                // 寄生锥 ×2：让岛形有肩部/侧峰，不是单圆盘。
                for (int k = 0; k < 2; k++) {
                    long ck = cell ^ (0x77L + k * 37L);
                    double pa = 2.0 * Math.PI * f01(ck, 9 + k);
                    double off = r * (0.25 + 0.55 * f01(ck, 11 + k));
                    double pr = r * (0.28 + 0.34 * f01(ck, 13 + k));
                    double pp = peak * (0.28 + 0.45 * f01(ck, 15 + k));
                    double pang = 2.0 * Math.PI * f01(ck, 17 + k);
                    double pasx = 0.62 + 0.72 * f01(ck, 19 + k);
                    double pasz = 0.62 + 0.72 * f01(ck, 21 + k);
                    double pxx = cx + off * Math.cos(pa);
                    double pzz = cz + off * Math.sin(pa);
                    best = smoothMax(best,
                            arcCone(wx, wz, pxx, pzz, pr, pp, pang, pasx, pasz), 0.01);
                    emerge = smoothMax(emerge, 0.4 * V2_ARC_EMERGE_MAX
                            * coneApex(wx, wz, pxx, pzz, pr, pang, pasx, pasz), 0.005);
                }
            }
        }
        return new double[]{best, emerge};
    }

    /** 单座火山岛的锥形增量（域扭曲 + 各向异性，边缘平滑归零）。 */
    private double arcCone(double wx, double wz, double cx, double cz, double r, double peak,
                           double ang, double asx, double asz) {
        double wamp = r * 0.35;
        double x = wx + arcShapeNoise.compute(wx, wz) * wamp;
        double z = wz + arcShapeNoise.compute(wx + 31.7, wz) * wamp;
        double[] local = VolcanicShape.anisoRotate(x - cx, z - cz, ang, asx, asz);
        double d = Math.hypot(local[0], local[1]) / r;
        return d >= 1.0 ? 0.0 : VolcanicShape.profile(VolcanicShape.CONE, d, peak);
    }

    /** 岛顶出水权重（只给峰顶，随 d 平滑衰减）。 */
    private double coneApex(double wx, double wz, double cx, double cz, double r,
                            double ang, double asx, double asz) {
        double[] local = VolcanicShape.anisoRotate(wx - cx, wz - cz, ang, asx, asz);
        double d = Math.hypot(local[0], local[1]) / r;
        return 1.0 - smoothstep(0.12, 0.55, d);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** 确定性 0..1 哈希（独立 salt）。 */
    private static double f01(long seed, int salt) {
        long v = seed + salt * 0x9E3779B97F4A7C15L;
        v ^= v >>> 27;
        v *= 0x94D049BB133111EBL;
        v ^= v >>> 31;
        return ((v >>> 11) & 0x1FFFFF) / 2097152.0;
    }

    /** C¹ 平滑 max（多锥叠加处不能硬取最大）。 */
    private static double smoothMax(double a, double b, double k) {
        return -TectonicField.smoothMin(-a, -b, k);
    }

    /** v2 岛弧的链调制 ∈[0.16,1]：世界坐标 2D 噪声，峰谷不规则且处处连续。 */
    private double arcChain(double x, double z) {
        double n = 0.65 * arcChainA.compute(x, z)
                + 0.35 * arcChainB.compute(x + 137.0, z);
        double gate = smoothstep(0.22, 0.60, n);
        return V2_ARC_CHAIN_MIN + (1.0 - V2_ARC_CHAIN_MIN) * gate;
    }

    /**
     * 洋中脊幅度上限（e 单位）——<b>轴部额外凸起</b>，≈19 格（0.15e）。
     *
     * <p>⚠ 2026-11-17 三次定标：0.05（6 格）→「山脊没一点痕迹」；0.09（11 格）
     * 在特写图上仍看不出（自动选点探针实测：全图<b>没有一段</b>「两侧深海夹一脊」
     * ——洋中脊全部落在大陆坡斜坡上，脊梁被斜坡掩盖 ⇒ 剖面是单调上升的斜坡）。
     * 0.15e 使脊梁在斜坡上也明显；真实 MOR 轴部 vs 深海平原 ≈ 2500m ≈ 0.25e
     * （其中 0.08e 由年龄律提供，ridge 项负责剩余部分）。
     * 实际幅度还受<b>浅水余量</b>自适应压缩（见 compute 的 amp 计算），
     * 不会把轴部顶穿水面。</p>
     *
     * <p>⚠ 2026-11-17 二次定标：先取 0.05（"轴部凸起 500m"）——实测特写图上
     * 脊轴与两侧只有 ~6 格落差、8 级色带不换色、光照算不出坡 ⇒ 用户反馈
     * 「明显看不到，山脊都没一点痕迹」。回 0.09 + 收窄 σ（320→200）做陡坡，
     * 配合探针光照的视觉放大，脊梁在图上与实机都能看出来。</p>
     *
     * <p>⚠ 定标修正（2026-11-17 阶段七 A）：旧值 0.18 是「脊轴相对深海平原的
     * <b>总</b>抬升」，但<b>年龄律已经提供这部分</b>（CrustField 平台模型
     * D0=2500m → D∞=5700m：age=0 的洋壳本身就是最浅的）。归位到洋底层后
     * 再叠 0.18 等于重复叠加：实测轴部 eBase(−0.225) + ridge(0.19) = −0.034，
     * 直接顶穿浅水锚（−7 格）并叠上海床细节 ⇒ 轴部离水面只剩 3.4 格。
     * 现在只保留「轴部高地/脊肩」的额外起伏（~500m），总脊带落差由年龄律
     * 提供（深海 −0.40 → 轴部 −0.175 ≈ 24 格水下，视觉上仍是明显的宽脊）。</p>
     */
    private static final double RIDGE_AMPLITUDE = 0.15;
    /**
     * 洋中脊带的半宽（wu）：{@code gaussian(dist, σ)} 的 σ。
     *
     * <p>取 130wu ≈ 3.5 块 ≈ 中心带 ~20 块宽。参考项目用 35px（其世界 ~2048 宽 ⇒
     * 约 1.7% 世界宽）；本项目板块间距 2000wu ⇒ 同比例约 35~100wu。
     * 130 稍宽是因为本项目的 {@code dist} 已被 {@code blurDist} 平滑过
     * （折痕被抹圆 ⇒ 有效带宽略涨）。</p>
     */
    private static final double RIDGE_BAND_SIGMA = 130.0;

    /**
     * ★ 阶段七 A（2026-11-17）：洋中脊脊翼半宽（wu）——高斯剖面的 σ。
     *
     * <p>用户观察：「你这个洋山脊好像是单噪声山脊？」——旧实现把体形交给
     * {@code Ridge(1/600)} 单频噪声（等值线是噪声网络：闭合圈、分叉），
     * 位置虽是构造的，形态却是「噪声鼓包」。真实洋中脊是<b>离轴距离的
     * 确定性剖面</b>：轴部最高、两翼对称热沉降（等深线天然平行脊轴），
     * 噪声只应负责表面粗糙度。</p>
     *
     * <p>尺度：320wu 半宽 ⇒ 脊翼总宽 ~1280wu（板块间距 2000+wu 的 64%），
     * 轴部 0.09e≈11 格、200wu 处 61%、400wu 处 14%、远处并入热沉降。
     * σ 从 320 收到 200：更陡的轴部高地（真实 MOR 的 axial high 比整个
     * 热沉降翼窄得多）。</p>
     */
    private static final double RIDGE_WING_SIGMA = 200.0;
    /** 脊轴到海平面的最小余量（e）：自适应幅度的下限保护（≈7.6 格）。 */
    private static final double RIDGE_SEA_MARGIN = 0.06;

    // ===== ★ 2026-09-13 Phase T6：火山弧"永不露头"的软天花板 =====
    /** 弧顶与海平面之间的最小余量（e 单位，≈3.8 块）。 */
    private static final double ARC_SEA_MARGIN = 0.02;
    /** 软饱和的过渡宽度（e 单位）：在此宽度内平滑逼近天花板（一阶连续，无折痕）。 */
    private static final double ARC_SOFT_SAT = 0.03;

    // ===== ★ 2026-12-09 v2：岛弧链峰出水（仅 v2 模式）=====
    /** v2 弧高（e）：旧 0.10 只在水下；v2 要 0.62 才能在深海汇聚带抬出链峰。 */
    private static final double V2_ARC_HEIGHT = 0.62;
    /** 链调制下限（谷段仍留 16% 弧，保持水下弧脊连续）。 */
    private static final double V2_ARC_CHAIN_MIN = 0.16;
    /** 弧轴在 conv 上的位置与半宽：弧带 = conv 的 cos² 窗（连续，不用距离场）。 */
    private static final double V2_ARC_CONV_CENTER = 0.50;
    private static final double V2_ARC_CONV_HALF = 0.70;

    // ===== ★ 2026-12-09 v2 岛弧：对象式离散火山岛（不依赖任何距离场）=====
    /** 岛格点间距（块）与格点成岛概率（再乘 conv 门控）。 */
    private static final double V2_ARC_ISLAND_GRID = 900.0;
    private static final double V2_ARC_ISLAND_PROB = 0.55;
    /** 岛主锥底半径范围（块）与峰高（e）。 */
    private static final double V2_ARC_ISLAND_R_MIN = 150.0;
    private static final double V2_ARC_ISLAND_R_MAX = 350.0;
    private static final double V2_ARC_ISLAND_PEAK_E = 0.62;
    /** 峰顶短波纹理（±35%），让单个出水段的轮廓也碎。 */
    private static final double V2_ARC_PEAK_TEX = 0.35;
    /** 弧峰最大出水高度（e，≈23 格）：只露峰顶，不整条带出水。 */
    private static final double V2_ARC_EMERGE_MAX = 0.18;

    // （smoothMin 已上移到 TectonicField 作为公共工具，供地面护栏等复用，
    //   避免两处各写一份 —— 见 TectonicField.smoothMin 的注释。）

    /**
     * 海山场：粗格点确定性鼓包，域扭曲去圆化 + 各向异性 + 三剖面。
     * 搜索邻域 3×3 格子叠加贡献；海山中心深水检查（仅深水中心才生成）。
     */
    private double seamountCompute(double wx, double wz) {
        long cx = (long) Math.floor(wx / SEAMOUNT_GRID);
        long cz = (long) Math.floor(wz / SEAMOUNT_GRID);

        double total = 0.0;
        for (long dx = -1; dx <= 1; dx++) {
            for (long dz = -1; dz <= 1; dz++) {
                long h = hashCell(cx + dx, cz + dz);
                if ((h & 0xFFFF) >= SEAMOUNT_CHANCE) continue;
                double centerX = cellCenter(cx + dx, (h >>> 16) & 0xFFFF);
                double centerZ = cellCenter(cz + dz, (h >>> 32) & 0xFFFF);

                // 海山中心水深检查：只有深水中心才允许生成
                if (seamountCenterDepthCheck != null) {
                    long ck = (((long) Math.floor(centerX)) << 32)
                            | ((long) Math.floor(centerZ) & 0xffffffffL);
                    Double cached = seamountDepthCache.get(ck);
                    double eOceanAtCenter;
                    if (cached != null) {
                        eOceanAtCenter = cached;
                    } else {
                        eOceanAtCenter = seamountCenterDepthCheck.applyAsDouble(centerX, centerZ);
                        if (seamountDepthCache.size() > 8192) seamountDepthCache.clear();
                        seamountDepthCache.put(ck, eOceanAtCenter);
                    }
                    if (eOceanAtCenter > -0.20) continue;
                }

                // 形状 / 几何：独立 64 位哈希（修复旧 48 位截断 radius 恒 70 的 bug）
                long hg = hashCell64(cx + dx, cz + dz, seamountSeed + 9001L);
                int shapeType = (int) (hg & 0x3) % 3; // 0 CONE, 1 GUYOT, 2 CALDERA
                double ang = ((hg >>> 2) & 0x3FF) / 1024.0 * Math.PI;
                double asx = 0.6 + ((hg >>> 12) & 0xFF) / 255.0 * 0.8;
                double asz = 0.6 + ((hg >>> 20) & 0xFF) / 255.0 * 0.8;
                double radius = SEAMOUNT_RADIUS_MIN + ((hg >>> 28) & 0xFFFF) / 65536.0 * SEAMOUNT_RADIUS_RANGE;
                double amp = SEAMOUNT_AMP_MIN + ((hg >>> 44) & 0xFF) / 255.0 * SEAMOUNT_AMP_RANGE;

                // 域扭曲（幅度正比 radius，频率固定 1/200 防 Jacobian 折叠）
                double wamp = radius * 0.4;
                double wx2 = wx + seamountWarpX.compute(wx, wz) * wamp;
                double wz2 = wz + seamountWarpZ.compute(wx, wz) * wamp;
                double[] local = VolcanicShape.anisoRotate(wx2 - centerX, wz2 - centerZ, ang, asx, asz);
                double d = Math.hypot(local[0], local[1]) / radius;
                if (d >= 1.0) continue;
                double contrib = VolcanicShape.profile(shapeType, d, amp); // caldera 已 clamp≥0
                if (contrib > 0.0) total += contrib;
            }
        }
        return total;
    }

    /** 格子内中心位置抖动（±30% 格子范围） */
    private static double cellCenter(long cell, long bits) {
        return cell * SEAMOUNT_GRID + (bits / 65536.0 - 0.5) * SEAMOUNT_GRID * 0.6;
    }

    /** smoothstep 平滑过渡：x 在 [edge0, edge1] 间做 Hermite 插值 */
    private static double smoothstep(double edge0, double edge1, double x) {
        double t = x <= edge0 ? 0.0 : (x >= edge1 ? 1.0 : (x - edge0) / (edge1 - edge0));
        return t * t * (3.0 - 2.0 * t);
    }

    /** 确定性哈希（48 位，混合世界种子；仅用于 chance/center，行为保持旧分布） */
    private long hashCell(long cx, long cz) {
        long h = seamountSeed + cx * 374761393L + cz * 668265263L;
        h = h ^ (h >>> 13);
        h = h * 1274126177L;
        h = h ^ (h >>> 16);
        return h & 0x0000FFFFFFFFFFFFL;
    }

    /** 确定性 64 位哈希（独立 salt，供形状 / 几何，无截断） */
    private static long hashCell64(long cx, long cz, long salt) {
        long h = salt + cx * 374761393L + cz * 668265263L;
        h = h ^ (h >>> 13);
        h = h * 1274126177L;
        h = h ^ (h >>> 16);
        return h;
    }
}
