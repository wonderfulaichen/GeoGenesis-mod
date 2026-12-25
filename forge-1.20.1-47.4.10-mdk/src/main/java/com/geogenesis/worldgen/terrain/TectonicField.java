package com.geogenesis.worldgen.terrain;

/**
 * 构造骨架场（★ 2026-09-12，地质系统 Phase T1）。
 *
 * <p>移植自参考项目 <b>worldgen</b>（vnovak404/worldgen，MIT）的板块构造思想，
 * 核心是"<b>高程由地质边界驱动，而非由噪声驱动</b>"：
 * <pre>
 *   汇聚边界 → 造山（陆-陆）/ 海沟+火山弧（洋-陆、洋-洋）
 *   离散边界 → 洋中脊（洋） / 裂谷（陆）
 *   走滑边界 → 无垂向贡献（仅水平错动）
 * </pre>
 *
 * <h3>与 worldgen 的差异（无限平面世界适配）</h3>
 * <p>worldgen 面向<b>球面/柱面</b>，用全局 Dijkstra 生长板块，且需要全图一次性生成。
 * 本项目是<b>无限平面世界</b>，无法做全局生长（也不该——会破坏分块与缓存）。
 * 因此改用与 {@link TerrainCharacterField} 同构的<b>确定性哈希 Voronoi</b>：
 * <ul>
 *   <li>板块种子 = 网格 cell 中心 + 哈希抖动（{@link #PLATE_SPACING}）</li>
 *   <li>板块速度 = 哈希生成的方向与大小</li>
 *   <li>边界由 F1/F2（最近/次近种子）的中垂线确定 —— 与 Dijkstra 生长在<b>拓扑上等价</b>
 *       （都是"每点归属于唯一板块，边界为板块间分界"），只是边界形状是折线而非噪声轮廓。
 *       后续可加域扭曲让边界变有机（见 {@link #WARP_AMP}）。</li>
 * </ul>
 *
 * <h3>约束遵循</h3>
 * <ul>
 *   <li><b>零依赖纯函数</b>：不 import 任何 Minecraft / Forge 类（与 climate 包一致）</li>
 *   <li><b>确定性</b>：同 (seed,x,z) 恒得同结果</li>
 *   <li><b>廉价</b>：每次采样仅 3×3=9 次哈希 + 距离（纳秒级），
 *       远低于 {@code terrainEQuick}（微秒级），<b>不触发侵蚀 tile</b></li>
 * </ul>
 */
public final class TectonicField {


    // ===== 边界类型（与 worldgen src/plates/boundary.rs 一致） =====
    public static final int INTERIOR = 0;
    public static final int CONVERGENT = 1;
    public static final int DIVERGENT = 2;
    public static final int TRANSFORM = 3;

    /** 板块种子网格间距（wu）。应远大于地形类型尺度（400），以形成大尺度构造单元。 */
    /**
     * 板块种子格间距（wu）。
     *
     * <p>★ 第 2 条（2026-11-19 用户裁定「大小基本合适，再放大 20%」）：
     * 2000 → <b>2400</b>。1wu = 2 格（HS=2）⇒ 2400wu = 4800 格。</p>
     * <p>包级可见：诊断探针（PlateKinematicsProbe）需要按格间距枚举窗口覆盖的
     * 板块格子画速度箭头；只读用途，不影响任何产出。</p>
     */
    static final double PLATE_SPACING = 2400.0;
    /** 种子在 cell 内的抖动比例（0=规则网格，1=完全随机）。打散规则感。 */
    private static final double SEED_JITTER = 0.7;
    /** 邻域搜索半径：1 → 3×3 窗口（足够确定 Voronoi 归属与 F1/F2）。 */
    private static final int SEARCH_RADIUS = 1;

    // ===== 域扭曲（让 Voronoi 直线边界变有机）=====
    /**
     * 域扭曲幅度（wu）。
     *
     * <p>Voronoi 边界本质是<b>中垂线（直线，长约 2000wu）</b>，直接用会让板块格子呈
     * <b>笔直多边形</b>（用户多次反馈"平直边界 / 不自然断裂线"）。对查询点做<b>连续</b>
     * 域扭曲后边界变为有机曲线，且不影响 dist 的连续性。</p>
     *
     * <p>★ 第 3 条（2026-11-19 用户裁定）：<b>130 → 820</b>（大幅扭曲）。</p>
     *
     * <p>用户原话：「还是原来的格，扭曲加一个大幅度的扭曲，这样性能应该会比加格
     * 更好，也让板块更不规则」。⇒ <b>用域扭曲换取不规则形状</b>，不靠占据门限/
     * 加密格点：仍每格一个种子、搜索窗口仍 3×3，<b>零额外采样成本</b>。</p>
     *
     * <p>★ 实测校准：820（间距 34%）时<b>拓扑纠缠</b>——相邻板块互相穿透，
     * 图上出现大量"飞地"小块（被别的板块包围的孤立色斑）。降到 <b>500</b>
     * （间距的 21%）后飞地消失，同时格子感仍被消除。</p>
     *
     * <p>⚠ 历史教训（2026-09-12 第五次修复）：扭曲<b>幅度与频率必须配套</b>。
     * 旧参数 {@code AMP=320 / 波长1600wu} 时波长与界线同量级 ⇒ 局部视野内仍近直线。
     * 现保持<b>短波长</b>（400wu ≈ 间距的 1/6）：一条边界上有 5~6 个弯折，
     * 任何 100~400wu 视野里都呈波浪状。</p>
     */
    private static final double WARP_AMP = 500.0;
    /**
     * 域扭曲频率（1/wu）：波长 ~400 → <b>1200wu</b>（2026-11-19 用户裁定
     * 「弯曲倍频弄宽一点，现在有点高频」）。
     *
     * <p>旧值 400wu = 间距(2400)的 1/6 ⇒ 一条边界上有 5~6 个弯折，视觉上
     * <b>过于细碎</b>（像锯齿而不是板块轮廓）。1200wu = 间距的 1/2 ⇒
     * 一条边界上 1~2 个大弯，形态更像板块的自然轮廓。</p>
     *
     * <p>⚠ 与 2026-09-12 的"必须短波长"教训不矛盾：那条教训针对的是
     * <b>波长≈界线长度(2000wu) + 低幅度(320)</b> 的组合（局部仍近直线）。
     * 现幅度已提到 500（间距 21%），即使波长 1200 也足以让边界明显弯曲。</p>
     */
    private static final double WARP_FREQ = 1.0 / 1000.0;
    private static final long SALT_WARP = 0x2C6E_F1A3_84BD_9075L;

    /**
     * 法向差分步长（wu）。
     *
     * <p>取 45wu 而非小值：dist 场在 Voronoi 边界附近是<b>分段线性</b>的（±|t|），
     * 步长过小会因分段折角造成方向抖动；45wu 足以跨过折角、给出稳定方向。</p>
     */
    private static final double GRAD_EPS = 45.0;

    /**
     * stress 局部平滑的作用距离（wu）：超出则用原始值（不做 5 点平均）。
     * 取 ≈ BOUNDARY_REACH 的一半即可覆盖全部边界影响区。
     */
    private static final double STRESS_SMOOTH_REACH = 600.0;
    /** stress 平滑的十字采样步长（wu）：须跨越"配对不确定性"的尺度（约几十 wu）。 */
    private static final double STRESS_SMOOTH_EPS = 55.0;

    /**
     * <b>btype 标签</b>的影响宽度（wu）：超出此距离标为 {@link #INTERIOR}。
     *
     * <p>★ 2026-09-12 定案：此常量<b>只约束离散标签 btype/rate</b>，
     * <b>不再约束 dist 与 stress</b>（二者已改为全局连续可用）。
     * 这是解决"硬截断伪影"的正确方式：
     * <ul>
     *   <li>此前把本值由 320 扩到 1000 是为了让 T5 的 stress 在 900wu 内非零，
     *       但副作用是<b>板块间距仅 2000</b> → 几乎所有点 dist&lt;1000 →
     *       "内部"分类消失（探针实测 INTERIOR=0%）。</li>
     *   <li>现改为：dist/stress <b>不再截断</b>（T5 的形变由 beltMask 定位、自然收敛），
     *       本值退回 320 —— 恰好覆盖 T1（σ=110 高斯，320wu 处已衰减到 1.4%）
     *       与岩性（近边界才需区分）的实际需求。</li>
     * </ul>
     */
    private static final double BOUNDARY_REACH = 320.0;

    /**
     * 构造对地形类型权重的调制强度（汇聚造山 / 海沟，离散裂谷 / 洋脊）。
     *
     * <p>★ 取值由实测标定：
     * <ul>
     *   <li>1.2：造山带比值仅 1.39×（未达 1.5× 判据），山脉成带不明显。</li>
     *   <li>关键实测：<b>水文稀释与 BOOST 几乎无关</b>——BOOST 2.0 与 1.2 下
     *       Phase C 的 head 最湿桶均为 ~1.047。说明稀释源于"构造系统存在"本身
     *       （改变了地形分布），而非调制强度 → <b>可以放心加大强度换取清晰造山带</b>。</li>
     *   <li>2.5 / 1.8：造山带比值达 ~1.9×，且水文影响与 1.2 时相当。</li>
     * </ul>
     */
    public static final double CONVERGENT_BOOST = 2.5;
    public static final double DIVERGENT_BOOST = 1.8;
    /** 高斯衰减 sigma（wu）：控制山脉/海沟的宽度。 */
    private static final double PROFILE_SIGMA = 110.0;

    // ===== Phase T2：Chain modulation（山链串珠化，沿走向打破均匀脊）=====
    /**
     * Chain 噪声的特征尺度（wu）。
     *
     * <p>★ 2026-09-12 第三次回归后定案（<b>硬约束</b>）：<b>禁止用 dist 作噪声坐标</b>。
     * 原实现第二坐标为 {@code dist/PLATE_SPACING*CHAIN_ACROSS_FREQ = dist/111}
     * → 噪声沿"跨边界"方向每 <b>111wu</b> 完成一个周期
     * → 每条边界两侧出现<b>平行于边界的同心波纹</b>（用户三次反馈的"平行带"，
     * 实测周期 111wu 与 screenshot 窄带内纹理完全一致）。
     * 这与项目早已否决的 Terrace「环状台阶伪影」同源。
     * <p>★ 2026-09-14 更新：当时写的"dist 仅允许用于 decay"已<b>作废</b> ——
     * {@code TectonicDeformation} 的最后一个 {@code decay(dist)} 也已移除
     * （它同样把多边形印进地形）。现在<b>形变幅度完全不依赖 dist</b>，
     * 范围由世界坐标 {@code beltMask} 决定。</p>
     *
     * <p>取值：造山带宽度由 {@link #PROFILE_SIGMA}(110wu) 决定，故本尺度须远大于 110。
     * 取 900wu 使带内一次穿越仅覆盖 ~0.12 个噪声格 → 跨走向近似单调（无波纹），
     * 而沿走向仍可容纳多个山包 → 保留"串珠状独立山峰"的设计意图。</p>
     */
    private static final double CHAIN_SCALE = 900.0;
    /** Chain 调制下限（保留的最小强度比例）。 */
    private static final double CHAIN_MIN = 0.35;
    /** Chain 噪声盐。 */
    private static final long CHAIN_SEED = 0x51ED270B7A1C3E5FL;

    // ===== 高程偏置幅度（e 单位，[-1,1]；海平面 e=0） =====
    /**
     * 陆-陆汇聚造山幅度（e 单位）。
     *
     * <p>★ 取值教训：初版 0.13 过于激进——它抬升地形后<b>连锁增强地形雨</b>
     * （PrecipField 的 orographicGain 基于高度差），使降水全局均值 0.347→0.413，
     * 干旱区也随之变湿，稀释了 Phase C「干旱区河细」的区分度
     * （runPrecipRiverWidthProbe 的 head 最干桶 0.933→0.959，越过 0.95 阈值）。
     * 0.06 在"能看出造山带"与"不破坏既有水文/气候标定"之间取得平衡。
     * 实测：0.13 → head 最干桶 0.959（稀释 47%）；0.09 → 0.959；需 0.06 复测。</p>
     */
    private static final double MOUNTAIN_GAIN = 0.06;
    /** 洋侧俯冲海沟深度。 */
    private static final double TRENCH_DEPTH = 0.09;
    /** 陆内裂谷深度。 */
    private static final double RIFT_DEPTH = 0.05;
    /** 洋洋离散洋中脊高度。 */
    private static final double RIDGE_HEIGHT = 0.045;

    // ===== ★ 2026-09-13 Phase T6：海洋侧构造地形（海沟窄槽 + 火山弧）=====
    //
    //   【为何需要】T1 用【类型权重调制】表达海洋侧构造，只能给出<b>宽带深度趋势</b>
    //   （MOUNTAINS/DEEP_OCEAN 权重 × BOOST，宽度由 σ=110 高斯支配）。
    //   而参考项目 worldgen 的 boundary_profile 在海洋侧给出的是<b>中尺度特征形态</b>：
    //     · 俯冲侧海沟 = 窄而深的槽（gaussian(dist, 12)）
    //     · 洋-洋汇聚  = 离轴火山弧（gaussian(dist−35, 18)）
    //   两者<b>几何位置不同</b>（槽在线、弧在离轴 ~210wu），无法靠权重调制表达 ⇒ 需显式偏移。
    //
    //   【为何不会污染气候标定】T1 当初弃用高程偏移改权重调制，是因为<b>陆地</b>抬升
    //   会连锁增强地形雨（PrecipField.orographicGain 基于高度差），推高全局降水。
    //   而本函数的两个分量<b>全在水下</b>：海平面恒为 e=0，水下雨影无从产生
    //   （cell.e < 0 时 PrecipField 的迎风坡抬升无意义）⇒ 标定安全。
    //   陆侧造山/裂谷<b>仍归 T1 的权重调制</b>，本函数不碰（避免与 T1 重复）。
    /**
     * 海沟窄槽的宽度（wu）。须远窄于 PROFILE_SIGMA(110)，才能形成"槽"而非"坡"。
     *
     * <p>对齐真实地质：海沟宽 50~100 km，本项目尺度 1 wu ≈ 1.5 km
     * （PLATE_SPACING=2000wu 对应真实微板块 ~3000km）⇒ 约 33~67 wu。
     * 取 45（配合 dist 已被 blurDist 平滑）。参考项目 {@code gaussian(dist, 12px)}
     * 换算约 12~50wu，同量级。</p>
     */
    private static final double TRENCH_NOTCH_SIGMA = 45.0;
    /**
     * 海沟窄槽深度（e 单位，≈9.6 块）。
     *
     * <p><b>为何要有"槽"而不只有 T1 的宽趋势</b>：T1 把俯冲侧表达为「提升 DEEP_OCEAN 权重」，
     * 那是被 σ=110 高斯支配的<b>宽带加深</b>（缓坡）；而真实海沟是<b>紧贴边界线的窄槽</b>
     * （参考项目 {@code gaussian(dist, 12px)}）。两者叠加才构成「外隆—沟—坡」的俯冲带剖面。</p>
     *
     * <p>取值 0.05 e 而非参考项目的 -2500px（≈ -0.33 e）：本项目海域的 e 总动态范围比参考项目
     * 小（深海底约 -0.35 e），若照搬相对深度会把海床压穿世界底面。0.05 e 提供"槽"的锐利感，
     * 又不与 T1 的宽加深叠成双重深沟。</p>
     */
    private static final double TRENCH_NOTCH_DEPTH = 0.05;
    /** 火山弧的离轴距离（wu）：弧不在边界线上，而在海沟后方约 210wu 处。 */
    private static final double ARC_OFFSET = 210.0;
    /** 火山弧的半宽（wu）。 */
    private static final double ARC_SIGMA = 55.0;
    /**
     * 火山弧高度（e 单位，≈19 块）。
     *
     * <p><b>取值依据（对齐参考项目比例）</b>：参考项目洋-洋弧 = {@code 1000 × 1.5 × ms(0.6) × oro(1.5)}
     * ≈ +1350px，而其洋壳基面 -4000~-3000px ⇒ <b>弧高/深海深 ≈ 39%</b>。
     * 本项目深海底约 -0.35 e（{@code deepOceanDepth}）⇒ 同比例弧高 ≈ <b>0.14 e</b>。
     * 保守取 0.10 e（29%），仍远低于"露出水面"所需的 ~0.30 e。</p>
     *
     * <p><b>★ 弧不露头是刻意的（有证据）</b>：参考项目 {@code docs/map.png} 中海洋是连续的
     * 深浅蓝、<b>无任何裸露的岛弧链</b>；其弧顶绝对高度约 -1650m，<b>远在海平面之下</b>。
     * 故本项目的弧同样<b>只作海底隆起</b>（且在 {@code OceanFeatures} 里另用深海门控加强
     * 这一保证，见 {@code arcFade}）—— 绝不把弧写成能生成陆地的量。</p>
     */
    private static final double ARC_HEIGHT = 0.10;
    /** 海洋侧剖面的作用距离（wu）：超过则完全无贡献（远大于 ARC_OFFSET+3σ=375）。 */
    private static final double OCEAN_PROFILE_REACH = 420.0;

    // ===== 哈希盐（互不干扰） =====
    private static final long SALT_SEED = 0x9E3779B97F4A7C15L;
    /** 每板刚性速度的独立方向哈希。 */
    private static final long SALT_VEL = 0xBF58476D1CE4E5B9L;
    /** 低频构造势场：以小权重调制每板哈希速度方向。 */
    private static final long SALT_MOTION_POTENTIAL = 0x7A3B_91D4_C6E2_F805L;
    /** 低频流函数：为连续运动调制提供有限的旋转分量。 */
    private static final long SALT_MOTION_STREAM = 0xD4E1_6B80_2F9A_C537L;
    /** 每板速度模长哈希。 */
    private static final long SALT_MOTION_SPEED = 0xA1C9_4E72_8B35_F60DL;
    /** 每板角速度符号哈希（默认 angularFraction=0 时不参与速度）。 */
    private static final long SALT_SPIN = 0x6A09_E667_F3BC_C909L;

    /** 连续运动调制的波长比例：约 2.25 个板块间距（实例派生）。 */
    /** 梯度差分步长（运动场坐标单位），不使用任何 Voronoi 距离。 */
    private static final double MOTION_GRAD_STEP = 0.12;
    /** 每板哈希运动的主权重；连续势场只作小幅方向调制。 */
    static final double MOTION_HASH_WEIGHT = 0.85;
    /** 连续运动场调制权重。 */
    static final double MOTION_FIELD_WEIGHT = 0.15;
    /** 流函数旋转梯度权重：限制连续调制中的走滑分量。 */
    private static final double MOTION_STREAM_GAIN = 0.18;
    /** 最终速度模长范围；方向混合后归一化，故与哈希基础值域一致。 */
    public static final double MOTION_SPEED_MIN = 0.15;
    public static final double MOTION_SPEED_MAX = 1.05;

    public enum LayoutMode {
        /** 生产默认：格点哈希 + 低频运动场 + 每板平移。 */
        PRODUCTION,
        /** 2026-12-02 基线复刻：V2PlateField 的种子哈希/抖动/随机速度/刚性旋转。 */
        V2_REFERENCE
    }

    /**
     * 板块骨架的可注入参数（V2 骨架统一用；生产默认必须逐位不变）。
     *
     * <p>默认值与 2026-11-19 用户裁定的生产常量一致：2400wu、jitter 0.7、
     * 域扭曲 500wu / 1000wu 波长、无每板角速度。V2 以不同参数构造同一骨架，
     * 不再另写一套板块算法。</p>
     *
     * <p>{@code seedJitter} 的口径随 {@code layoutMode}：PRODUCTION 是全幅
     * （{@code (unit−0.5)·jitter}），V2_REFERENCE 是半幅（{@code (unit·2−1)·jitter}）。</p>
     */
    public record Parameters(double plateSpacingWu, double seedJitter,
                             double warpAmplitudeWu, double warpWavelengthWu,
                             double angularFraction, int searchRadius,
                             LayoutMode layoutMode) {
        public static final Parameters DEFAULT = new Parameters(
                PLATE_SPACING, SEED_JITTER, WARP_AMP, 1.0 / WARP_FREQ, 0.0,
                SEARCH_RADIUS, LayoutMode.PRODUCTION);

        /**
         * ★ 2026-12-04：V2 设计骨架的<b>单一事实来源</b>。
         *
         * <p>板间距 1800wu = 3600 格（2026-12-02 用户确认的尺度，{@code horizontalScale=2}）；
         * jitter 0.45（半幅口径）、<b>无域扭曲</b>（{@code V2InfiniteCrustField}
         * 自带一层扭曲 —— 两套骨架只允许一次扭曲，叠加会把坐标扭两次）、
         * 角速度占比 0.6、搜索半径 2、V2_REFERENCE 布局。</p>
         *
         * <p>消费方：{@code MorphTerrainSampler}（v2 模式的共享骨架）与各 V2 探针 ——
         * 此前这些地方各自手抄同一组字面量，改参数时会漂移出"审查图 ≠ 实机"。</p>
         */
        public static final Parameters V2_REFERENCE = new Parameters(
                1_800.0, 0.45, 0.0, 1_000.0, 0.6, 2, LayoutMode.V2_REFERENCE);

        /**
         * ★ 2026-12-08：V2 骨架的<b>诊断覆盖</b>入口。
         *
         * <p>默认与 {@link #V2_REFERENCE} 逐位相同；只有显式设置
         * {@code -Dgeogenesis.v2PlateSpacingWu=<wu>} 时才替换板间距。
         * 用途是尺度 A/B（3600/5400/7200 格 = 1800/2700/3600 wu）——
         * 其它参数必须保持一致，否则比较的不是"板块尺度"。</p>
         *
         * <p>属性<b>全仓只在本方法读取</b>（开关铁律 1）；两条生产链
         * （{@code MorphTerrainSampler} 与 {@code BaseWorldSampler}）都调本方法，
         * 保证岩层与地形用同一套骨架（H8）。不设属性时返回
         * {@link #V2_REFERENCE} 同一实例 ⇒ 默认产出逐位不变。</p>
         */
        public static Parameters v2ReferenceParameters() {
            String raw = System.getProperty("geogenesis.v2PlateSpacingWu");
            if (raw == null || raw.isBlank()) return V2_REFERENCE;
            double spacing;
            try {
                spacing = Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                return V2_REFERENCE;
            }
            if (!(spacing >= 400.0 && spacing <= 10_000.0) || !Double.isFinite(spacing)) {
                return V2_REFERENCE;
            }
            if (spacing == 1_800.0) return V2_REFERENCE;
            return new Parameters(spacing, 0.45, 0.0, 1_000.0, 0.6, 2,
                    LayoutMode.V2_REFERENCE);
        }

        /** 兼容构造：生产布局。 */
        public Parameters(double plateSpacingWu, double seedJitter,
                          double warpAmplitudeWu, double warpWavelengthWu,
                          double angularFraction, int searchRadius) {
            this(plateSpacingWu, seedJitter, warpAmplitudeWu, warpWavelengthWu,
                    angularFraction, searchRadius, LayoutMode.PRODUCTION);
        }

        public Parameters {
            if (!(plateSpacingWu > 0.0) || !Double.isFinite(plateSpacingWu)) {
                throw new IllegalArgumentException("plateSpacingWu must be finite and positive");
            }
            if (seedJitter < 0.0 || seedJitter >= 1.0 || !Double.isFinite(seedJitter)) {
                throw new IllegalArgumentException("seedJitter must be finite and in [0, 1)");
            }
            if (warpAmplitudeWu < 0.0 || !Double.isFinite(warpAmplitudeWu)) {
                throw new IllegalArgumentException("warpAmplitudeWu must be finite and >= 0");
            }
            if (!(warpWavelengthWu > 0.0) || !Double.isFinite(warpWavelengthWu)) {
                throw new IllegalArgumentException("warpWavelengthWu must be finite and positive");
            }
            if (angularFraction < 0.0 || angularFraction > 2.0 || !Double.isFinite(angularFraction)) {
                throw new IllegalArgumentException("angularFraction must be finite and in [0, 2]");
            }
            if (searchRadius < 1 || searchRadius > 3) {
                throw new IllegalArgumentException("searchRadius must be in [1, 3]");
            }
            if (layoutMode == null) {
                throw new IllegalArgumentException("layoutMode must not be null");
            }
        }
    }

    // ===== 格点常量缓存（★ 2026-11-12，纯加速，产出逐位不变）=====
    /**
     * 格点常量缓存开关：默认<b>开</b>；{@code -Dgeogenesis.tectonicCellCache=false} 关闭。
     *
     * <p>关闭后回退到"逐点重算格点常量"的原实现，供 A/B 对拍证明产出逐位一致。
     * 全仓仅此一处读取本属性 ⇒ 默认值口径唯一（AGENTS.md §开关四条铁律）。</p>
     */
    private static final boolean CELL_CACHE =
            !"false".equals(System.getProperty("geogenesis.tectonicCellCache"));

    /**
     * 缓存槽位数的位数：{@code 1 << 10 = 1024} 槽。
     *
     * <p>历史实测（40000 块跨度、step 8 扫描）：256 槽命中 99.17%。但 V2 分位标定
     * 每个采样点要查 9×9 邻域格，且旧槽位哈希对 {@code (1,-1)} / {@code (-1,1)}
     * 这类对称格会落到同一槽、反复互相覆盖（2026-12-14 实测 918 万次 miss）。
     * 现改为 64 位混合哈希并取 1024 槽，miss 降到约 1500；纯缓存，产出不变。</p>
     */
    private static final int CELL_BITS = 10;
    private static final int CELL_SLOTS = 1 << CELL_BITS;
    private static final int CELL_MASK = CELL_SLOTS - 1;

    private volatile long seed;
    /** 种子世代：setSeed 递增，使每线程 pair 缓存（依赖种子）随换种子失效。 */
    private volatile long seedEpoch;

    /** 本实例的骨架参数（默认构造 = 生产常量，逐位不变）。 */
    private final Parameters plateParameters;
    private final double plateSpacing;
    private final double seedJitter;
    private final double warpAmplitude;
    private final double warpFrequency;
    private final double motionWavelength;
    private final double angularFraction;
    private final int searchRadius;
    private final LayoutMode layoutMode;

    /**
     * 有界<b>直接映射</b>缓存：槽位 {@code (cx,cz)} 哈希定位，存该格点的派生常量。
     *
     * <p>为何不用无界 {@code Map}：世界无限 ⇒ 长期运行无界增长；且 {@code Long} 装箱 +
     * 树化开销更贵。实测 256 槽已达 99.17% 命中，不需要精确淘汰。</p>
     *
     * <p><b>并发</b>：本类是共享单例（多 worker 线程共用）。故槽内对象必须是
     * <b>不可变快照</b>（{@link CellConst} 为 record），一次性原子发布
     * ⇒ 读者绝不会看到"cx/cz 已更新而 sx/sz 还是旧值"的撕裂状态。
     * 冲突语义：后写者覆盖，最坏情况只是下次 miss 重算，<b>绝不返回错误格点值</b>。</p>
     */
    private final CellConst[] cellSlots;
    /** 每线程复用的采样窗口/速度数组，避免每次 sample 分配小数组。 */
    private final ThreadLocal<SampleScratch> sampleScratch;
    /** 静态类型数组元素访问：避免 {@code AtomicReferenceArray.set} 的运行时元素类型检查。 */
    private static final java.lang.invoke.VarHandle CELL_SLOT =
            java.lang.invoke.MethodHandles.arrayElementVarHandle(CellConst[].class);

    /**
     * 一个格点的派生运动常量（全 final ⇒ 可安全原子发布）。
     * 只依赖格号与种子，不携带地壳属性。
     */
    private record CellConst(
            int cx, int cz,            /** 板块种子世界坐标 X（抖动后）。 */
            double sx,
            /** 板块种子世界坐标 Z（抖动后）。 */
            double sz,
            /** 板块速度方向余弦。 */
            double cosA,
            /** 板块速度方向正弦。 */
            double sinA,
            /** 板块速度大小（每板哈希基础值 0.15~1.05）。 */
            double mag,
            /** 每板刚性角速度；默认 0 = 纯平移（生产默认逐位不变）。 */
            double omega) {
    }

    /** 每线程复用的采样窗口/速度数组；只在 {@code sample} 内使用，不跨调用保留语义。 */
    private static final class SampleScratch {
        final double[] wnD;
        final int[] wnCx, wnCz;
        final double[] v1 = new double[2], v2 = new double[2];
        /** 同一 (baseX,baseZ,continentalAt) 窗口内成对常量缓存：sn/gate/速度和/碰撞门。 */
        final boolean[] pValid;
        final double[] pSn, pGC, pGD, pVelX, pVelZ, pCol;
        boolean pairValid;
        long pairEpoch;
        int pairBaseX, pairBaseZ, pairCount;
        Object pairCont;

        SampleScratch(int seeds) {
            wnD = new double[seeds];
            wnCx = new int[seeds];
            wnCz = new int[seeds];
            int pairs = seeds * (seeds - 1) / 2;
            pValid = new boolean[pairs];
            pSn = new double[pairs];
            pGC = new double[pairs];
            pGD = new double[pairs];
            pVelX = new double[pairs];
            pVelZ = new double[pairs];
            pCol = new double[pairs];
        }
    }

    /**
     * 成对边界投票的常量部分只依赖 (baseX,baseZ,continentalAt)：板块种子几何、相对速度
     * 投影 sn、类型 gate、碰撞陆性乘积在同一 3×3 种子窗口内的所有查询点都相同。
     * 逐线程缓存最近窗口，避免每个 B 采样点重复计算 36 对；产出与逐点重算逐位一致。
     */
    private void ensurePairCache(SampleScratch sc, int baseX, int baseZ,
                                 java.util.function.DoubleBinaryOperator continentalAt, int wnCount) {
        long epoch = seedEpoch;
        if (sc.pairValid && sc.pairEpoch == epoch
                && sc.pairBaseX == baseX && sc.pairBaseZ == baseZ
                && sc.pairCont == continentalAt) {
            return;
        }
        sc.pairValid = true;
        sc.pairEpoch = epoch;
        sc.pairBaseX = baseX;
        sc.pairBaseZ = baseZ;
        sc.pairCont = continentalAt;
        int pi = 0;
        for (int a = 0; a < wnCount; a++) {
            CellConst ca = cellConst(sc.wnCx[a], sc.wnCz[a]);
            for (int b = a + 1; b < wnCount; b++, pi++) {
                CellConst cb = cellConst(sc.wnCx[b], sc.wnCz[b]);
                double cnx = cb.sx() - ca.sx(), cnz = cb.sz() - ca.sz();
                double clen = Math.sqrt(cnx * cnx + cnz * cnz);
                double magSum = ca.mag() + cb.mag();
                if (clen < 1e-9 || magSum < 1e-9) {
                    sc.pValid[pi] = false;
                    continue;
                }
                double vax = ca.cosA() * ca.mag(), vaz = ca.sinA() * ca.mag();
                double vbx = cb.cosA() * cb.mag(), vbz = cb.sinA() * cb.mag();
                double sn = Math.max(-1.0, Math.min(1.0,
                        ((vax - vbx) * cnx + (vaz - vbz) * cnz) / (clen * magSum)));
                double gC = sstep(TYPE_GATE_LO, TYPE_GATE_HI, sn);
                double gD = sstep(TYPE_GATE_LO, TYPE_GATE_HI, -sn);
                sc.pValid[pi] = true;
                sc.pSn[pi] = sn;
                sc.pGC[pi] = gC;
                sc.pGD[pi] = gD;
                sc.pVelX[pi] = vax + vbx;
                sc.pVelZ[pi] = vaz + vbz;
                sc.pCol[pi] = 0.0;
            }
        }
        sc.pairCount = pi;
    }

    public TectonicField(long seed) {
        this(seed, TerrainParams.defaults());
    }

    /**
     * @param params 大陆骨架参数——必须与 {@link UnifiedBaseField} 同一来源，
     *               否则“板块陆洋属性”和“统一基底大陆性”会来自两套不同尺度的
     *               {@link ContinentField}。诊断探针不传参时退回 {@link TerrainParams#defaults()}。
     */
    public TectonicField(long seed, TerrainParams params) {
        this(seed, params, Parameters.DEFAULT);
    }

    /**
     * 可注入骨架参数的构造（V2 骨架统一用）。默认参数必须与两参构造逐位等价。
     */
    public TectonicField(long seed, TerrainParams params, Parameters plateParameters) {
        this.plateParameters = java.util.Objects.requireNonNull(plateParameters, "plateParameters");
        this.plateSpacing = plateParameters.plateSpacingWu();
        this.seedJitter = plateParameters.seedJitter();
        this.warpAmplitude = plateParameters.warpAmplitudeWu();
        this.warpFrequency = 1.0 / plateParameters.warpWavelengthWu();
        this.motionWavelength = this.plateSpacing * 2.25;
        this.angularFraction = plateParameters.angularFraction();
        this.searchRadius = plateParameters.searchRadius();
        this.layoutMode = plateParameters.layoutMode();
        this.seed = seed;
        this.params = params;
        this.crustProperties = new CrustPropertyField(seed, params);
        this.cellSlots = CELL_CACHE ? new CellConst[CELL_SLOTS] : null;
        int convSeeds = (2 * searchRadius + 1) * (2 * searchRadius + 1);
        this.sampleScratch = ThreadLocal.withInitial(() -> new SampleScratch(convSeeds));
    }

    /** 本实例的骨架参数（只读）。 */
    public Parameters parameters() {
        return plateParameters;
    }

    /** 当前世界种子；只供同源诊断/连续场派生使用。 */
    public long seed() {
        return seed;
    }

    /**
     * 诊断只读：与 {@link #sample} 同口径（域扭曲 + 3×3 邻居）的最近板块格与种子。
     *
     * <p>不参与生成、不改缓存语义；仅供板块布局对照图使用。若 {@link #sample} 的
     * 扭曲或搜索半径改变，本方法必须同步，否则对照图会与生产板块错位。</p>
     */
    record DiagnosticOwner(int cellX, int cellZ, double seedX, double seedZ) { }

    DiagnosticOwner diagnosticOwner(double wx, double wz) {
        double wxw = wx, wzw = wz;
        if (warpAmplitude > 0.0) {
            wxw = warpX(wx, wz);
            wzw = warpZ(wx, wz);
        }
        int baseX = (int) Math.floor(wxw / plateSpacing);
        int baseZ = (int) Math.floor(wzw / plateSpacing);
        double best = Double.MAX_VALUE;
        CellConst bestCell = null;
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                CellConst c = cellConst(baseX + dx, baseZ + dz);
                double ddx = wxw - c.sx();
                double ddz = wzw - c.sz();
                double d = ddx * ddx + ddz * ddz;
                if (d < best) {
                    best = d;
                    bestCell = c;
                }
            }
        }
        return bestCell == null ? null
                : new DiagnosticOwner(bestCell.cx(), bestCell.cz(), bestCell.sx(), bestCell.sz());
    }

    private CrustPropertyField crustProperties;
    /** 大陆骨架参数（与统一基底同源；{@code setSeed} 重建物性场时沿用）。 */
    private final TerrainParams params;

    /**
     * 换世界种子（构造格局随种子改变；调用方在 {@code seed()} 时调用）。
     *
     * <p>⚠ <b>必须清空格点缓存</b>：格点常量由种子派生，不清空会让换种子后
     * "恰好命中"的格返回<b>旧种子的常量</b> ⇒ 构造格局与种子不符，
     * 且只影响部分格 ⇒ 表现为顽固的局部错误（难复现）。</p>
     */
    public void setSeed(long worldSeed) {
        this.seed = worldSeed;
        this.crustProperties = new CrustPropertyField(worldSeed, params);
        if (cellSlots != null) {
            for (int i = 0; i < CELL_SLOTS; i++) {
                CELL_SLOT.setRelease(cellSlots, i, null);
            }
        }
        // 每线程 pair 缓存同样依赖种子（CellConst 几何/速度）。只清 cellSlots 不清它
        // 会让换种子后在相同板块窗口内复用旧种子的成对常量 ⇒ 局部构造结果错误。
        seedEpoch++;
    }

    /**
     * 取/建某格点的派生常量（{@link #CELL_CACHE} 关闭时走现场重算，不进缓存）。
     *
     * <p>命中判定比对 {@code (cx,cz)} 双字段 ⇒ 哈希冲突只会 miss（重算），
     * <b>不会</b>返回别的格点的值。这是"产出逐位不变"的根本保证。</p>
     */
    private CellConst cellConst(int cx, int cz) {
        if (cellSlots == null) {
            return buildCellConst(cx, cz);
        }
        long key = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        long hash = key * 0x9E3779B97F4A7C15L;
        hash ^= hash >>> 29;
        int slot = (int) hash & CELL_MASK;
        CellConst c = (CellConst) CELL_SLOT.getAcquire(cellSlots, slot);
        if (c != null && c.cx() == cx && c.cz() == cz) {
            return c;
        }
        CellConst fresh = buildCellConst(cx, cz);
        CELL_SLOT.setRelease(cellSlots, slot, fresh); // 原子发布完整条目，无撕裂
        return fresh;
    }

    /**
     * 现场计算格点常量。
     *
     * <p>种子位置仍由原来的格点哈希决定；板块速度改为在种子位置采样一套
     * 低频、确定性的运动场。这样一个板块内部仍是常量速度，但相邻板块不再
     * 拥有彼此完全无关的随机箭头。</p>
     */
    private CellConst buildCellConst(int cx, int cz) {
        if (layoutMode == LayoutMode.V2_REFERENCE) {
            return buildV2CellConst(cx, cz);
        }
        long hs = hash(cx, cz, SALT_SEED);
        double sx = (cx + 0.5 + (unit(hs) - 0.5) * seedJitter) * plateSpacing;
        double sz = (cz + 0.5 + (unit(hs >>> 24) - 0.5) * seedJitter) * plateSpacing;
        double[] velocity = new double[2];
        fillMotionVelocity(sx, sz, cx, cz, velocity);
        double mag = Math.hypot(velocity[0], velocity[1]);
        if (mag < 1e-12) {
            velocity[0] = 1.0;
            velocity[1] = 0.0;
            mag = 1.0;
        }
        double omega = 0.0;
        if (angularFraction > 0.0) {
            // 在"一个板块间距处"的旋转速度 = angularFraction × 本板平移速度，
            // 速度上界约为 (1 + 3×angularFraction)×mag（抖动格点单板跨度 ≤3 spacing）。
            double sign = (hash(cx, cz, SALT_SPIN) & 1L) == 0L ? 1.0 : -1.0;
            omega = sign * angularFraction * mag / plateSpacing;
        }
        return new CellConst(cx, cz, sx, sz,
                velocity[0] / mag, velocity[1] / mag, mag, omega);
    }

    /**
     * V2_REFERENCE 布局：逐位复刻 V2PlateField 的种子哈希、半幅抖动、随机速度与刚性旋转。
     * 只改变本实例的格点常量；生产默认布局不受影响。
     */
    private CellConst buildV2CellConst(int cx, int cz) {
        long cellSeed = mix64(seed ^ mix64((long) cx + 0x632BE59BD9B4E019L)
                ^ Long.rotateLeft(mix64((long) cz), 27));
        double jitter = seedJitter * plateSpacing;
        double offsetX = (unit(cellSeed) * 2.0 - 1.0) * jitter;
        double offsetZ = (unit(mix64(cellSeed + 0x9E3779B97F4A7C15L)) * 2.0 - 1.0) * jitter;
        double sx = (cx + 0.5) * plateSpacing + offsetX;
        double sz = (cz + 0.5) * plateSpacing + offsetZ;
        double angle = unit(mix64(cellSeed ^ 0x94D049BB133111EBL)) * Math.PI * 2.0;
        double speed = 0.25 + 0.75 * unit(mix64(cellSeed ^ 0xBF58476D1CE4E5B9L));
        double omega = 0.0;
        if (angularFraction > 0.0) {
            // V2PlateField: ω = sign · angularFraction · maxSpeed / spacing（maxSpeed = 1）。
            double sign = unit(mix64(cellSeed ^ 0x94D049BB133111EBL)) * 2.0 - 1.0;
            omega = sign * angularFraction / plateSpacing;
        }
        return new CellConst(cx, cz, sx, sz, Math.cos(angle), Math.sin(angle), speed, omega);
    }

    /** V2PlateField 的 mix64（无 SplitMix 加常数），V2_REFERENCE 逐位复刻用。 */
    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

    private static int compareCell(CellConst a, CellConst b) {
        int x = Integer.compare(a.cx(), b.cx());
        return x != 0 ? x : Integer.compare(a.cz(), b.cz());
    }

    private static long v2CellId(int cellX, int cellZ) {
        return mix64((long) cellX * 0x9E3779B97F4A7C15L
                ^ Long.rotateLeft((long) cellZ * 0xBF58476D1CE4E5B9L, 31));
    }

    /** C¹ 过渡，供材料场使用。 */
    private static double smoothstep(double lo, double hi, double x) {
        double t = (x - lo) / Math.max(1.0e-9, hi - lo);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : (value > 1.0 ? 1.0 : value);
    }

    /**
     * 生成一个板块的确定性刚性速度向量。
     *
     * <p>每板哈希给出独立方向与基础速度，低频势场以 15% 权重提供有限的
     * 相邻板漂移相关性。速度只在板块种子处计算一次，因此板内保持恒定。</p>
     */
    private void fillMotionVelocity(double sx, double sz, int cx, int cz, double[] out) {
        double u = sx / motionWavelength;
        double v = sz / motionWavelength;
        double h = MOTION_GRAD_STEP;
        double potentialX = centralGradient(u, v, h, SALT_MOTION_POTENTIAL, true);
        double potentialZ = centralGradient(u, v, h, SALT_MOTION_POTENTIAL, false);
        double streamX = centralGradient(u, v, h, SALT_MOTION_STREAM, true);
        double streamZ = centralGradient(u, v, h, SALT_MOTION_STREAM, false);

        long directionHash = hash(cx, cz, SALT_VEL);
        double angle = unit(directionHash) * Math.PI * 2.0;
        double hashX = Math.cos(angle), hashZ = Math.sin(angle);

        double fieldX = potentialX - MOTION_STREAM_GAIN * streamZ;
        double fieldZ = potentialZ + MOTION_STREAM_GAIN * streamX;
        double fieldMag = Math.hypot(fieldX, fieldZ);
        if (fieldMag > 1e-12) {
            fieldX /= fieldMag;
            fieldZ /= fieldMag;
        } else {
            fieldX = hashX;
            fieldZ = hashZ;
        }

        double directionX = MOTION_HASH_WEIGHT * hashX + MOTION_FIELD_WEIGHT * fieldX;
        double directionZ = MOTION_HASH_WEIGHT * hashZ + MOTION_FIELD_WEIGHT * fieldZ;
        double directionMag = Math.hypot(directionX, directionZ);
        directionX /= directionMag;
        directionZ /= directionMag;

        double speed = MOTION_SPEED_MIN
                + (MOTION_SPEED_MAX - MOTION_SPEED_MIN)
                * unit(hash(cx, cz, SALT_MOTION_SPEED));
        out[0] = directionX * speed;
        out[1] = directionZ * speed;
    }

    /** 中心差分梯度；{@code xAxis=false} 时求 z 分量。 */
    private double centralGradient(double x, double z, double h, long salt, boolean xAxis) {
        if (xAxis) {
            return (valueNoise(x + h, z, salt) - valueNoise(x - h, z, salt)) / (2.0 * h);
        }
        return (valueNoise(x, z + h, salt) - valueNoise(x, z - h, salt)) / (2.0 * h);
    }


    /** Continuous crust character at a plate seed; plate identity carries no crust label. */
    private double plateContAt(int cx, int cz) {
        CellConst cell = cellConst(cx, cz);
        return crustProperties.sample(cell.sx(), cell.sz()).continental01();
    }

    // ===================== 公开工具 =====================

    /**
     * ★ 2026-09-12 第五次伪影修复：<b>平滑正部</b> {@code max(0,v)}。
     *
     * <p><b>为何必须用平滑版</b>：{@code Math.max(0, v)} 在 {@code v=0} 处<b>一阶不连续</b>
     * （斜率由 0 突变为 1）。而本项目把应力拆成「汇聚部 {@code cw}」与「离散部 {@code dw}」
     * 时到处用它 ⇒ 沿 {@code stress=0} 的等值线留下<b>折痕</b> ⇒ 等高线在折痕处挤成一条
     * <b>笔直细线</b> ⇒ 游戏里 {@code floor(height)} 后就是用户反复反馈的
     * "不自然断裂线 / 密集平行细线"（实测 {@code contours_1block.png} 的黑直线与
     * {@code comp_chain.png} 的 Voronoi 棱面完全对应）。</p>
     *
     * <p>本式 {@code f(v) = v · smoothstep(−eps, eps, v)}：
     * <ul>
     *   <li>{@code v ≥ eps} → {@code f = v}（保留全强度）</li>
     *   <li>{@code v ≤ −eps} → {@code f = 0}（完全归零）</li>
     *   <li>{@code |v| < eps} → 平滑过渡，<b>且 f(0)=0</b></li>
     * </ul>
     * <b>为何必须 f(0)=0</b>：本项目语义是"<b>纯走滑 = 无垂向形变</b>"
     * （见 {@code TectonicDeformProbe}[1]/[5]）。若用
     * {@code 0.5(v+√(v²+eps²))} 这类"只圆化不平移"的写法，{@code f(0)=eps/2≠0}
     * ⇒ 纯走滑区也会产生 ~14% 强度的形变 ⇒ 语义破坏、探针 [1] 泄漏 12 例。
     * 本式在 v=0 处恒为 0，故语义完全保留。</p>
     *
     * @param v   应力分量（−1..1）
     * @param eps 圆化半宽（应力单位）。取 {@link #STRESS_POS_EPS}
     */
    public static double smoothPos(double v, double eps) {
        double t = (v + eps) / (2.0 * eps);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return v * (t * t * (3.0 - 2.0 * t));
    }

    /**
     * 平滑最小值 {@code smoothMin(a, b, k)}：{@code min} 的 C¹ 版本（公共工具）。
     *
     * <p>直接 {@code Math.min} 在 {@code a=b} 处一阶不连续 ⇒ 沿该等值线留下<b>折痕</b>
     * （本项目已多次踩坑，见 {@link #smoothPos}）。本式是标准多项式 smooth-min：
     * {@code |a−b| ≥ k} 时精确等于 {@code min}，只在过渡带圆化
     * ⇒ <b>不改变标定，只消除折痕</b>。</p>
     *
     * <p>用途：地形护栏（如"海洋特征不得抬出海平面"的软天花板）。
     * 放在本类是因为它已是本项目"地形数学工具"的宿主（{@code smoothPos} /
     * {@code shellFromC} / {@code boundaryStrength}），供各处复用而不重复实现。</p>
     *
     * @param k 过渡宽度（&gt;0；a,b 相差 ≫k 时退化为精确 min）
     */
    public static double smoothMin(double a, double b, double k) {
        if (a - b >= k) return b;
        if (b - a >= k) return a;
        double h = (k - Math.abs(a - b)) / k;
        return Math.min(a, b) - h * h * k * 0.25;
    }

    /**
     * 平滑最大值 {@code smoothMax(a,b,k)}：{@code max} 的 C¹ 版本（公共工具）。
     *
     * <p>直接 {@code Math.max} 在 {@code a=b} 处一阶不连续 ⇒ 沿该等值线留下
     * <b>折痕</b>（与 {@link #smoothPos} 同一类坑）。本式 =
     * {@code -smoothMin(-a,-b,k)}：{@code |a−b| ≥ k} 时精确等于 {@code max}，
     * 只在过渡带圆化，不改变两侧的标定。</p>
     *
     * @param k 过渡宽度（&gt;0；a,b 相差 ≫k 时退化为精确 max）
     */
    public static double smoothMax(double a, double b, double k) {
        return -smoothMin(-a, -b, k);
    }

    /**
     * 正部圆化半宽（应力单位）。
     *
     * <p>应力范围约 [−1,1]，取 0.18：过渡带约占值域 18%——足以消除折痕，
     * 又不明显改变"纯汇聚/纯离散"区的强度（{@code |stress|>0.5} 处误差 &lt;4%）。</p>
     */
    public static final double STRESS_POS_EPS = 0.18;

    // ===================== 公开 API =====================

    /** 构造采样结果。 */
    public record Sample(
            /** 到最近板块边界的距离（wu）；内部点为一个大值。 */
            double dist,
            /** 边界类型：INTERIOR / CONVERGENT / DIVERGENT / TRANSFORM。 */
            int btype,
            /** 相对速度大小（构造活动强度，无量纲，约 0~2）。 */
            double rate,
            /**
             * 边界<b>切向</b>（沿走向）单位向量的 x 分量。
             * ★ Phase T2：供 Chain modulation 把均匀脊按走向切成独立山峰。
             * 内部点为 (1,0) 占位。
             */
            double tangentX,
            /** 边界切向单位向量的 z 分量（见 {@link #tangentX}）。 */
            double tangentZ,
            /** 连续边界运动应力 ∈[-1,1]：成对相对速度投票并按到边界距离衰减；正汇聚、负张裂。 */
            double stress,
            /**
             * ★ 2026-09-12 新增：<b>沿走向坐标的连续代理</b> = {@code (d1+d2)/2}。
             *
             * <p><b>为何需要</b>：T2(山链串珠) / T5(褶皱相位) 需要"沿边界方向的坐标"，
             * 原实现用切向投影 {@code wx·tx + wz·tz}。但 {@code tx,tz} 在最近邻配对切换处
             * 存在微小不连续（dTan&lt;1e-4），而投影用<b>绝对世界坐标</b>（|p|~1e4）
             * → 把微小角度误差放大成 ~100wu 的坐标跳变 → 噪声值跳变 → 线状疤痕 / 伪台阶。</p>
             *
             * <p>本字段基于 Voronoi 的<b>椭圆坐标</b>：对边界上的点 d1=d2，沿中垂线移动 t 后
             * {@code d1=d2=√(dist²+t²)}，故 {@code (d1+d2)/2 = √(dist²+t²)} —— 随 t <b>单调</b>，
             * 且由<b>连续的</b> d1/d2 直接得出 → <b>处处连续</b>，且<b>零额外采样成本</b>。</p>
             */
            double alongCoord,
            /**
             * ★ 2026-11-14 新增（阶段一洋底接入）：<b>未平滑的边界距离</b>（wu）
             * = {@code max(0, (d2−d1)/2)}，即 {@link #dist} 在 {@link #blurDist} 之前的原始值。
             *
             * <p><b>为何需要</b>：{@link #dist} 经 R=150wu 的环形平均平滑
             * （Voronoi 顶点折痕的修复，见 {@code sample()} 内注释），窄特征
             * ——轴部裂谷（宽 8.5wu ≈ 33km）、海沟（宽 17wu ≈ 66km）——
             * 会被抹成 150wu 的宽缓起伏。平台模型年龄律的窄带构造
             * （轴谷/海沟）必须用<b>未平滑</b>距离才能成形。</p>
             *
             * <p>连续性与 {@link #dist} 相同：d1/d2 均为连续函数 ⇒ distRaw 处处连续；
             * 配对切换处的合法跳变界与 {@code dist} 一致（≈2.2wu，见
             * TectonicContinuityProbe）。</p>
             */
            double distRaw,
            /**
             * ★ 2026-11-19（选项二）：<b>边界汇聚度</b> ∈ [−1,1]（+1 纯汇聚 / −1 纯离散）。
             *
             * <p><b>构造</b>：窗口内成对相对速度连续加权混合，语义为「这点附近的边界是汇聚还是离散」；
             * 见 {@link TectonicField#sample} 内的 CONV_* 常量注释。当前 {@link #stress} 复用其衰减结果，
             * 本字段则保留独立的三联点类型化汇聚/离散分箱，供地壳与洋底分类消费者使用。</p>
             */
            double conv,
            /**
             * 边界汇聚度的<b>未衰减</b>版本（∈[−1,1]）：语义 = 这对板块的法向
             * 相对速度本身，<b>不含距离包络</b>。
             *
             * <p>为什么需要：{@link #conv} 自带 {@code exp(−(dist/300)²)} 衰减，
             * 若消费者再乘自己的距离窗（如 TectonicTrend 的 TREND_WU），就是
             * <b>双重衰减</b> ⇒ 两处参数互相耦合、无法单独调宽窄。
             * 需要自管衰减宽度的消费者（陆地卷边）应读本字段。</p>
             */
            double convRaw,
            /** 所属板块陆/洋属性（1 = 大陆板块 / 0 = 大洋板块）。 */
            double plateContinental,
            /**
             * ★ 2026-11-20（三联点架构级修复）：<b>到最近汇聚边界的距离</b>（wu）。
             *
             * <p>与 {@link #dist}（到最近边界的距离，不分类型）的本质区别：离散
             * /走滑边界<b>不计入</b>本字段。在 Voronoi 顶点处一汇一散时，
             * {@code dist} 是共享的（两带都在）而 {@code distConv} 只跟着汇聚
             * 边界走 ⇒ 汇聚特征带可以沿自己的边界<b>独立延伸到顶点</b>，
             * 不被离散边界稀释（conv 平均的旧病）。</p>
             *
             * <p>无汇聚边界时 = {@link #TYPE_DIST_INF}（消费侧 reach 均 ≤ 500wu，
             * 等价于"不可达"，该占位处的跳变不可见）。构造式见
             * {@link TectonicField#sample} 内 TYPE_SOFT_LAMBDA 注释。</p>
             */
            double distConv,
            /** 最近汇聚边界的撞击强度 ∈[0,1]（= 那条边界法向相对速度的正部）。 */
            double strengthConv,
            /**
             * ★ 2026-11-20：<b>到最近离散边界的距离</b>（wu）。语义与
             * {@link #distConv} 对称（只计入离散边界）。
             */
            double distDiv,
            /** 最近离散边界的拉张强度 ∈[0,1]（= 那条边界法向相对速度的负部幅值）。 */
            double strengthDiv,
            /** 到最近陆陆碰撞边界的距离（wu），没有可见碰撞边界时为 {@link #TYPE_DIST_INF}。 */
            double distCollision,
            /** 汇聚强度中由陆陆碰撞边贡献的部分，按全部汇聚权重归一，故不大于 strengthConv。 */
            double strengthCollision,
            /**
             * ★ 2026-12-03 新增：<b>连续板块速度场</b>的 X 分量（wu/单位时间，与 {@code rate} 同量纲）。
             *
             * <p><b>为何需要</b>：V2 要把"古陆场按板块速度反向漂移后采样"建立
             * <b>地壳成因链</b>（参考项目 {@code candCrust} 的 {@code wx - DRIFT*vx}）。
             * 但 {@code samplePair} 给的是<b>最近两板配对</b>——配对切换处分片跳变，
             * 正是本项目硬约束第 3 条禁止的。本字段用与 {@code convRaw} 完全相同的
             * 多对加权投票权重构造，因此同样连续。</p>
             *
             * <p><b>默认不变性</b>：只在投票循环内多累加两个 double，
             * 不改变其余任何字段的计算与取值。</p>
             */
            double plateVelX,
            /** 连续板块速度场的 Z 分量，构造同 {@link #plateVelX}。 */
            double plateVelZ,
            /**
             * ★ 2026-12-06：<b>未经弱票上界混合</b>的汇聚边界距离（wu）。
             *
             * <p>与 {@link #distConv} 只差一点：distConv 用
             * {@code satC = sumC/(sumC+1e-9)} 把加权平均距离混向
             * {@code SAT_DIST_CAP = 2000wu}，用于消除「sumC 跨过 1e-12 时距离从
             * 1e6 瞬间变成有限值」的旧病。但 2026-12-06 北侧山麓实测发现：这个
             * 混合会在弱票边缘把距离<b>抬得比真实几何距离快 3~4 倍</b>——
             * 真实到边界距离 402→517 格时，distConv 由 371→805 格；760 格
             * 包络因此实际在真实 ~510 格处就归零，最后 15% 幅值被压进 ~24 格
             * ⇒ 山麓外缘出现集中坡折（用户红线）。
             *
             * <p>本字段取<b>逐对几何最小值</b>：{@code min(0.5·prox + excess)}（见
             * {@code sample} 内 gC 块）；纯汇聚边界上与旧加权平均一致，但在
             * 「本地无同类边界」处不会因幽灵远场对主导而给出虚近距离（2026-12-09）。
             * 无票时取 {@link #TYPE_DIST_INF}；
             * 供需要<b>按真实空间宽度退场</b>的消费者（V2 构造带/布局）使用。
             * 旧消费者（TectonicTrend / 地壳反馈等）继续读 {@link #distConv}，
             * 产出逐位不变。
             */
            double distConvDirect,
            /** 与 {@link #distConvDirect} 对称：未经弱票上界混合的离散边界距离（wu）。 */
            double distDivDirect,
            /**
             * ★ 2026-12-09：投票的<b>正部分</b>加权平均（0..1，非负）。
             *
             * <p>{@code convRaw} 是<b>带符号净平均</b>：在转换边界 / 三联点附近，
             * 同一窗口里同时存在汇聚票与离散票，净平均会随两侧权重此消彼长而
             * <b>穿过 0</b>。把净平均当"造山强度"用，就会沿零线把造山带切成两段
             * （用户圈图：绿色透镜被中性带切断、两段错开）。</p>
             *
             * <p>本字段 = {@code Σ w·max(0,sn) / Σ w}：只统计正票，因此不会因
             * 邻近离散边界而抵消。在纯汇聚边界上它与 {@code convRaw} 相等
             * ⇒ 既有标定不变；混合点才与净平均分道。</p>
             */
            double convPos,
            /** 与 {@link #convPos} 对称：投票的<b>负部分</b>加权平均（0..1，非负）。 */
            double convNeg
    ) {
        /**
         * 便捷构造器（诊断/测试用，2026-11-20 前的 11 参签名）：
         * 新增的类型化字段取名义值（无边界可达 / 无强度）。
         *
         * <p>生产路径请用 {@link TectonicField#sample}（它给出真实的连续量）。</p>
         */
        public Sample(double dist, int btype, double rate, double tangentX, double tangentZ,
                      double stress, double alongCoord, double distRaw, double conv,
                      double convRaw, double plateContinental) {
            this(dist, btype, rate, tangentX, tangentZ, stress, alongCoord, distRaw, conv,
                 convRaw, plateContinental,
                 TYPE_DIST_INF, 0.0, TYPE_DIST_INF, 0.0, TYPE_DIST_INF, 0.0, 0.0, 0.0,
                 TYPE_DIST_INF, TYPE_DIST_INF,
                 Math.max(convRaw, 0.0), Math.max(-convRaw, 0.0));
        }

        /** 兼容既有完整类型化签名；未提供碰撞场时视为不可达。 */
        public Sample(double dist, int btype, double rate, double tangentX, double tangentZ,
                      double stress, double alongCoord, double distRaw, double conv,
                      double convRaw, double plateContinental, double distConv,
                      double strengthConv, double distDiv, double strengthDiv) {
            this(dist, btype, rate, tangentX, tangentZ, stress, alongCoord, distRaw, conv,
                    convRaw, plateContinental, distConv, strengthConv, distDiv, strengthDiv,
                    TYPE_DIST_INF, 0.0, 0.0, 0.0, TYPE_DIST_INF, TYPE_DIST_INF,
                    Math.max(convRaw, 0.0), Math.max(-convRaw, 0.0));
        }

        /**
         * 便捷构造器（便捷/测试用）：由 {@code btype} 推导名义应力与名义汇聚度
         * （汇聚→+1、离散→−1、走滑/内部→0）。
         *
         * <p>生产路径请用 {@link TectonicField#sample}（它给出真实的连续量）。</p>
         */
        public Sample(double dist, int btype, double rate, double tangentX, double tangentZ) {
            this(dist, btype, rate, tangentX, tangentZ,
                 btype == CONVERGENT ? 1.0 : (btype == DIVERGENT ? -1.0 : 0.0),
                 dist,   // 名义样本：alongCoord 取 dist（无真实配对信息）
                 dist,   // 名义样本：distRaw 取 dist（无真实 blur 信息）
                 btype == CONVERGENT ? 1.0 : (btype == DIVERGENT ? -1.0 : 0.0),
                 btype == CONVERGENT ? 1.0 : (btype == DIVERGENT ? -1.0 : 0.0),  // convRaw
                 0.0);   // 名义样本：板块陆/洋属性
        }

        /** 是否处于板块边界影响范围内。 */
        public boolean onBoundary() {
            return btype != INTERIOR && dist < BOUNDARY_REACH;
        }
    }

    /**
     * 采样构造骨架：确定所属板块、次近板块、到边界距离、边界类型与强度。
     *
     * <p><b>dot/cross 分解</b>（移植自 worldgen boundary.rs）：
     * 设两板块速度 {@code v1,v2}，相对速度 {@code vrel = v1-v2}，
     * 边界法线 {@code n = normalize(s2-s1)}（由板块1指向板块2），则
     * <ul>
     *   <li>{@code dot = vrel·n} —— 汇聚(dot>0) / 离散(dot<0)</li>
     *   <li>{@code cross = |vrel×n|} —— 走滑</li>
     *   <li>{@code |dot| > cross ? 汇聚/离散 : 走滑}</li>
     * </ul>
     */
    public Sample sample(double wx, double wz) {
        return sample(wx, wz, null);
    }

    /** 注入板块种子处的陆性（wu），供构造投票区分陆陆碰撞与俯冲。 */
    public Sample sample(double wx, double wz, java.util.function.DoubleBinaryOperator continentalAt) {
        // ★ 2026-09-12 修复（用户反馈"岩石类型出现明显平直边界"）：
        //   Voronoi 边界本是【中垂线 = 直线】，2000wu 的板块格子被直接暴露
        //   → 岩性/构造单元的边界呈笔直多边形（方案 §3.6 早已注明"后续可加域扭曲让边界变有机"，
        //   本次补上）。对<b>查询点</b>做域扭曲（连续映射）→ 边界变有机曲线，
        //   且 dist/alongCoord 的连续性不受影响（扭曲是连续变换）。
        double wxw = wx, wzw = wz;
        if (warpAmplitude > 0.0) {
            wxw = warpX(wx, wz);
            wzw = warpZ(wx, wz);
        }
        int baseX = (int) Math.floor(wxw / plateSpacing);
        int baseZ = (int) Math.floor(wzw / plateSpacing);

        // 找最近(d1)与次近(d2)种子
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        int c1x = 0, c1z = 0, c2x = 0, c2z = 0;
        double s1x = 0, s1z = 0, s2x = 0, s2z = 0;

        // ★ 2026-11-19（选项二）：conv 成对混合需要窗口内全部种子的距离与格号。
        //   9 种子 → C(9,2)=36 对全参与（无成员制——见 conv 块的连续性注释）；
        //   与下方 d1/d2 链并存（dist 路径逐位不动）。
        SampleScratch scratch = sampleScratch.get();
        double[] wnD = scratch.wnD;
        int[] wnCx = scratch.wnCx, wnCz = scratch.wnCz;
        int wnCount = 0;

        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                int cx = baseX + dx, cz = baseZ + dz;
                // ★ 2026-11-12：种子位置走格点缓存（与 plateSeed 逐位等价）。
                CellConst c = cellConst(cx, cz);
                double ddx = wxw - c.sx(), ddz = wzw - c.sz();
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                if (d < d1) {
                    d2 = d1; c2x = c1x; c2z = c1z; s2x = s1x; s2z = s1z;
                    d1 = d; c1x = cx; c1z = cz; s1x = c.sx(); s1z = c.sz();
                } else if (d < d2) {
                    d2 = d; c2x = cx; c2z = cz; s2x = c.sx(); s2z = c.sz();
                }
                wnD[wnCount] = d; wnCx[wnCount] = cx; wnCz[wnCount] = cz; wnCount++;
            }
        }
        if (d2 == Double.MAX_VALUE) {
            // 防御性分支（9 种子窗口下不可达）：类型化字段取名义值
            return new Sample(Double.MAX_VALUE, INTERIOR, 0.0, 1.0, 0.0, 0.0,
                    Double.MAX_VALUE, Double.MAX_VALUE, 0.0, 0.0, 0.0,
                    TYPE_DIST_INF, 0.0, TYPE_DIST_INF, 0.0);
        }

        // 到 Voronoi 边界的距离 = (d2 - d1) / 2
        //
        // ★ 2026-09-12 修复（用户反馈"明显不自然的线性疤痕"）：
        //   原式 dist = |d2²−d1²| / (2·|s1−s2|) 依赖【最近邻配对 (c1,c2)】——
        //   当配对在 Voronoi 边界的延长线上切换时，分母 |s1−s2| 骤变
        //   → dist 跳变（探针实测最大 668wu ≈ 7000 块！62% 的点受影响）。
        //   跳变轨迹是线状的 → 表现为【笔直线性疤痕】+ T5 的 floor(dist) 伪断层崖。
        //
        //   改用 (d2−d1)/2：这是"到 Voronoi 边界距离"的标准定义，且
        //   d1=min 与 d2=second-min 都是【连续函数】（min 连续；second-min
        //   在两函数交叉处取值相等故亦连续）→ 距离场处处连续。
        //   实测最大跳变 668.72wu → 1.00wu（小 600 倍，≈ 0.6 块，不可见）。
        double nx = s2x - s1x, nz = s2z - s1z;
        double len = Math.sqrt(nx * nx + nz * nz);
        double dist;
        double distRaw;
        double ux, uz, tx, tz;
        if (d2 == Double.MAX_VALUE) {
            dist = Double.MAX_VALUE;
            distRaw = Double.MAX_VALUE;
            ux = 1.0; uz = 0.0; tx = 0.0; tz = 1.0;
        } else {
            // ★★★ 2026-09-12 第六次伪影修复（Voronoi 顶点折痕/扇形射线）★★★
            //   对齐参考项目 worldgen src/elevation.rs 的 Phase 2：
            //     // Smooth profiles to eliminate Voronoi ridge discontinuities.
            //     blur_grid(&mut profile_off, blur_sigma);  blur_grid(&mut mt_amp, blur_sigma);
            //   它同样使用 dist，但**对推导出的边界量做高斯模糊**以消除折痕。
            //
            //   本项目按需采样（无全图网格），故等价实现为【局部环形平均】。
            //   仅对 dist 做模糊即可：所有地形消费者（boundaryStrength 高斯 /
            //   T5 的 decay）都是 dist 的函数 ⇒ dist 平滑则全链路平滑。
            //   ★ 2026-09-13：该环形平均的 reach 处硬切换已修（改 smoothstep 渐隐，
            //     否则在 dist=420 等值线产生阶跃 → 又一条直线网）。
            //
            //   为何必要：dist = (d2−d1)/2 在 Voronoi 顶点处是"到三条边取最小"，
            //   沿三条角平分线有折痕（C¹ 断裂）⇒ 被 T1/T5 原样印成"扇形射线/竖带"。
            //   注意：传入【未扭曲】坐标 —— distAt 内部会自行做同一域扭曲
            //   （若传扭曲后坐标会二次扭曲，导致邻居采样点偏移、模糊失效）。
            distRaw = Math.max(0.0, (d2 - d1) * 0.5);
            dist = blurDist(wx, wz, distRaw);

            // 最近/次近板块法向只供 btype/rate 离散诊断分类使用。
            // 连续 stress/conv 则由后续完整种子对集合的平滑加权投票构造。
            if (len > 1e-9) {
                ux = nx / len; uz = nz / len;            // 配对法向（便宜）
            } else {
                ux = 1.0; uz = 0.0;
            }
            tx = -uz; tz = ux;                       // ★ 切向 = 法线旋转 90°（沿走向）
        }

        // btype/rate 仅为边界带内的离散诊断标签；连续构造场在下方由成对边界投票产生。
        // ===== ★ 2026-11-19（选项二）：边界汇聚度 conv —— 修「种子偶极子伪大陆」 =====
        //
        //   阶段二前 stress 用种子→点径向投影，产生种子偶极子瓣；当前 stress
        //   复用下方的边界投票结果，保留 conv 的距离衰减，避免把偶极子带回区域场。
        //
        //   conv 语义 =「这点附近的边界是汇聚还是离散」，由<b>成对相对速度</b>构造：
        //     s_ij  = (v_i−v_j)·n̂_ij / (mag_i+mag_j) ∈[−1,1]
        //           （n̂_ij = 种子 i→j 方向；汇聚>0 / 离散<0 / 走滑≈0，与 dot 同号约定）
        //     prox_ij = 圆化(|d_i−d_j|) = sqrt((d_i−d_j)²+r²)−r
        //           （到 i-j 中垂线的平滑距离；铁律 2 合规——不用裸 |·| 折痕）
        //     w_ij  = exp(−prox_ij²/2σ_edge²) · exp(−max(d_i,d_j)²/2σ_reach²)
        //           （贴边权重 × 远种子对压制——防中垂线延长线上的远端污染）
        //     conv  = (Σ w_ij·s_ij / Σ w_ij) · exp(−(dist/σ_amp)²)
        //
        //   ★★ 连续性论证（第一版 K=4 成员制在这里翻过车——务必保留教训）：
        //   初版只取 K=4 近邻构成 6 对，设想「成员切换处两种子等距 ⇒ 权重相等
        //   ⇒ 无阶跃」——错：权重相等但两对的 s 值不同，比值 Σw·s/Σw 仍跳变
        //   （实测 conv 2wu 内 −0.067→+0.514，κ 0→0.98）。这也说明连续场必须
        //   固定使用窗口内全部种子对，不能只取最近板块对。
        //   现改为<b>窗口内全部 9 种子 × 全 36 对固定参与</b>：对集合永不切换，
        //   每对权重是 p 的光滑函数 ⇒ conv 处处连续。窗口滑动时进/出的角落
        //   种子满足 maxd ≥ ~3000wu ⇒ reach 因子 exp(−28)≈0 ⇒ 贡献双侧皆为零，
        //   无阶跃。远端中垂线污染由 σ_reach 压制；中板块幅度由 σ_amp 衰减归零
        //   （κ/divProx/海沟/脊资格/陆缘门全部静默——伪大陆根源消失）。
        //   dist 只作幅度衰减（铁律 1 合规，非噪声坐标）。
        //   值域 [−1,1]：convRaw 是 [−1,1] 值的权重平均，构造有界（比值在
        //   权重极小处数值稳定——double 相对误差保留，且结果仍被 clamp 保险）。
        // ★★ 2026-11-19 重写（用户裁定「红蓝与板块碰撞没一点对得上」+ ConvCheckProbe 实证）：
        //
        //   旧实现 = 窗口内 25 个种子的 <b>300 对加权平均</b>。实测三个硬伤：
        //     ① 边界两侧符号翻转（+0.37 → −0.44，同一对板块不可能）；
        //     ② 板块内部不归零（dist=585wu 仍 −0.32，而 btype=INTERIOR）；
        //     ③ 走滑边界（rate=1.367 切向占优）却有 conv=+0.40。
        //   根因：conv 平均 300 对，而 btype 只用最近 2 块 ⇒ 两套口径必然打架。
        //
        //   现改为<b>最近两块（c1/c2）的单一配对</b>——与 btype 严格同源：
        //     s = (v_c1 − v_c2)·n̂ / (mag_c1 + mag_c2)      ← 这对板的法向相对速度
        //     conv = s × exp(−(dist/CONV_SIGMA_AMP)²)       ← 只在边界带内有效
        //   ⇒ 边界上 conv 与 btype 一致（走滑就是 0）、板块内部严格归零。
        //
        //   ⚠ 配对切换（在 Voronoi 顶点处 c1/c2 换人）会带来阶跃——这正是
        //   schema156 当初改 300 对混合的原因。缓解：配对切换只发生在<b>顶点</b>
        //   （三条边交汇），而 conv 又被 dist 衰减限死在边界带内；顶点处两条
        //   边界的 s 差异通常小于远离顶点的差异。若仍见伪影，可引入
        //   次近对的平滑过渡（权重按 |d1−d2| 渐变）。
        //
        //   ★ 2026-11-19 新增 {@code convRaw}（未衰减版）：语义=「这对板块的法向
        //   相对速度」本身，<b>不含任何距离包络</b>。消费者可据此自管衰减宽度
        //   （如 TectonicTrend 用自己的 TREND_WU），避免"双重距离衰减"导致
        //   参数互相耦合。{@link #conv} 保留衰减版供已有消费者（κ/脊/沟）。
        // ★★ 2026-11-20 重写（用户实指三板块交汇处的硬分界）：
        //   <b>多对加权混合</b>——顶点处两对自动融合，不再是"最近两块"的硬切换。
        //
        //   旧实现只取最近两块 (c1,c2) ⇒ 三板块交汇（Voronoi 顶点）处，
        //   查询点跨过顶点时配对<b>换人</b>：一侧是 (A,B)、另一侧是 (A,C)，
        //   于是 convRaw 从 +0.4 跳到 −0.5 —— 图上是红/蓝硬分界、中间无过渡
        //   （用户截图圈出）。
        //
        //   新实现：窗口内所有种子对按<b>它们的中垂线贴近程度</b>加权平均：
        //     w_ij = exp(−prox_ij² / 2σ²)      prox_ij = 圆化(|d_i − d_j|)
        //   顶点处（A-B 与 A-C 两条边的 prox 都接近 0）⇒ 两对权重都大
        //   ⇒ convRaw 是两者的<b>平滑混合</b>，红蓝之间出现过渡带。
        //
        //   σ 取 90wu：比边界半宽小得多（避开"整块板都参与"——那是
        //   schema156 第一版的错），但足以让两条边界在顶点附近重叠 ~180wu。
        //
        //   ⚠ 连续性：prox 用圆化绝对值（sqrt(x²+r²)−r，铁律 2 合规），
        //     对集合固定（窗口内全部种子对），权重是 p 的光滑函数 ⇒ C¹。
        double convSum = 0.0, convW = 0.0;
        // ★ 2026-12-03：连续板块速度场累加器。与 convSum/convW 共用同一组权重，
        //   因此同样连续（配对切换处不会分片跳变）。
        double velSumX = 0.0, velSumZ = 0.0;
        // ★ 2026-11-20 类型化聚合累加器（三联点修复）：C=汇聚侧 / D=离散侧。
        //   sumX = Σ 权重；numX = Σ 权重·s⁺（强度分子）；distX = Σ 权重·prox（距离分子）。
        double sumC = 0.0, numC = 0.0, distC = 0.0;
        double sumCollision = 0.0, numCollision = 0.0, distCollisionSum = 0.0;
        double sumD = 0.0, numD = 0.0, distD = 0.0;
        double convPosSum = 0.0, convNegSum = 0.0;
        // ★ 2026-12-09：类型化距离改用「逐对几何最小值」，不再用加权平均（见 Sample#distConvDirect）。
        double distConvMin = TYPE_DIST_INF, distDivMin = TYPE_DIST_INF;
        ensurePairCache(scratch, baseX, baseZ, continentalAt, wnCount);
        int pi = 0;
        for (int a = 0; a < wnCount; a++) {
            for (int b = a + 1; b < wnCount; b++, pi++) {
                if (!scratch.pValid[pi]) continue;
                double sn = scratch.pSn[pi];
                double gC = scratch.pGC[pi];
                double gD = scratch.pGD[pi];
                // ① 中垂线贴近度（圆化 |d_a − d_b|）——"离这条边所在的直线多近"
                double dd = wnD[a] - wnD[b];
                double prox = Math.sqrt(dd * dd + CONV_MIDLINE_R * CONV_MIDLINE_R)
                        - CONV_MIDLINE_R;
                // ★ 2026-12-09：类型化距离的逐对最小值必须在下面的权重剪枝（w<1e-6）**之前**
                //   累加。权重剪枝是速度优化，不能改变几何距离场：仅有的汇聚边界对会在
                //   excess 越过阈值时被整条丢掉 ⇒ 距离 268 → INF 硬跳变（用户圈图）。
                //   这里只读几何量与逐对 sn，不写任何生产累加器，产出逐位不变。
                double dGeo = prox * PROX_TO_DISTRAW
                        + Math.max(0.0, Math.min(wnD[a], wnD[b]) - d1);
                if (gC > 0.0) {
                    distConvMin = Math.min(distConvMin, dGeo);
                }
                if (gD > 0.0) {
                    distDivMin = Math.min(distDivMin, dGeo);
                }
                double w = Math.exp(-prox * prox / (2.0 * CONV_VERTEX_SIGMA * CONV_VERTEX_SIGMA));
                if (w < 1e-6) continue;
                // ★★ ② 2026-11-20：<b>这对边是否真的在这里</b>（归属判据，两次迭代）。
                //
                //   只判 ① 是错的（用户圈出"沿圆圈突然截断"）：中垂线是全直线，
                //   边界的<b>延长线上</b>权重仍然很大。
                //
                //   第一版（max−d1）：excess = max(d_a,d_b) − d1。能修截断，但实测
                //   （TypedFieldDiagProbe scan）仍有 1.43% 的点满足"dist>300 而
                //   distConv<27"的矛盾签名——<b>order-2 边泄漏</b>：次近+第三近种子
                //   的中垂线上 d3≈d2 ⇒ max−d1 = d2−d1 只有 300~500 ⇒ w≈0.03~0.04
                //   没被剪，而那里最近的真实边界常是走滑（gateC=0 不贡献）⇒ 泄漏对
                //   <b>独占加权平均</b> ⇒ 板块内部凭空长出红/蓝带（图上的"红刺"）。
                //
                //   现版（min−d1）：excess = min(d_a,d_b) − d1 —— "这对种子是否
                //   恰好是<b>最近的两个</b>"的直接编码：
                //     · 真实边界 (c1,c2)：min = d1 ⇒ excess=0，<b>法向任意远都满权</b>
                //       （带宽由 prox Gaussian 与消费侧 shape 决定，σ_edge 不挤压它）；
                //     · order-2 对 (c2,c3)：min = d2 > d1 ⇒ excess = d2−d1，
                //       σ_edge=57 下 300wu 就压到 e^−27 ⇒ 彻底沉底；
                //     · 顶点三对 (A,B)/(B,C)/(C,A)：三块等距 ⇒ min=d1 ⇒ 都满权
                //       ——三联点交汇场景完好；
                //     · 真实边界的延长线：若第三种子恰在延长线正后方，延长线本身就是
                //       真实 Voronoi 边（d_A=d_B<d_C）⇒ min=d1 满权 —— 特征沿它延伸
                //       是<b>正确的</b>，不是泄漏。
                //   连续性：d1/d2 连续、min/max 连续、exp 光滑 ⇒ w 处处 C¹；
                //   "最近两块"交接处（如法向远端 d2 与 d3 交叉）两对的权重此消彼长，
                //   都是 min−d1 的连续函数 ⇒ 无阶跃。
                double mind = Math.min(wnD[a], wnD[b]);
                double excess = Math.max(0.0, mind - d1);
                w *= Math.exp(-excess * excess
                        / (2.0 * CONV_EDGE_SIGMA * CONV_EDGE_SIGMA));
                if (w < 1e-6) continue;
                // ★★★ 2026-11-20 修「远场配对冒充本地边界」（红三角根因）★★★
                //
                //   【症状】地图上出现一块亮红色三角：生产 strengthConv = 0.151，
                //   但 BoundaryPhysics 在同一位置判 DIVERGENT、convergence = 0，
                //   原地 distDiv = 4.3wu（正踩在张裂边界上）⇒ 两边结论相反。
                //   TrendSeamProbe 逐对枚举抓出唯一贡献者：
                //     对(2,3)  d_i=1936wu  d_j=2232wu  prox=258.6  excess=53.2
                //     w=0.3245  sn=+0.151  gate=0.108  aC=0.000054
                //   ⇒ ΣaC = 5.4e-5，而 strengthConv = numC/sumC 是**比值**，
                //     分子分母同时缩小 ⇒ 比值原样保留 0.151。
                //
                //   【根因】上面的 excess 判据只检查 min(d_a,d_b) ≈ d1，
                //   即"这对里至少有一颗是最近的那颗"。但**两颗都极远**时
                //   （1936 / 2232wu）该判据依然满足，于是 2 千 wu 外的另一条
                //   汇聚边界被当成"本地的汇聚边界"，在张裂区里凭空造出正趋势。
                //   这违反铁律「禁止用最近邻配对定义参与地形合成的场」的精神：
                //   归一化让**远场配对的比值**获得了与近场相同的地位。
                //
                //   【修复】再乘一个"远场压制"因子：用 max(d_a,d_b) 相对 TYPE_SOFT 尺度的
                //   衰减。真边界（c1,c2）的 max ≈ d1 ≈ prox/2，通常几十~几百 wu；
                //   而 2 千 wu 外的配对会被压到 e^(−数十) ⇒ 沉底。
                //   σ 取 600wu（≈ 板块间距 2400 的 1/4）：本地边界（≤600）几乎不衰减，
                //   而 1900+ 的远场配对压到 e^−5 ≈ 0.0067 以下。
                double maxd = Math.max(wnD[a], wnD[b]);
                w *= Math.exp(-(maxd * maxd) / (2.0 * CONV_FIELD_SIGMA * CONV_FIELD_SIGMA));
                if (continentalAt == null) {
                    if (w < 1e-6) continue;
                } else {
                    // V2 的类型化距离会放大弱票。让剪枝边缘的票平滑消失。
                    w *= sstep(1e-6, 4e-6, w);
                    if (w == 0.0) continue;
                }
                convSum += w * sn;
                convW += w;
                // ★ 2026-12-09：同权重下累加正/负部分（布局带宽用，见 Sample#convPos）。
                if (sn > 0.0) {
                    convPosSum += w * sn;
                } else {
                    convNegSum += w * -sn;
                }
                // ★ 2026-12-03：同一权重下累加两板速度的均值（连续速度场）。
                //   取两板平均而非某一侧：与 convRaw 的"成对"语义一致。
                velSumX += w * 0.5 * scratch.pVelX[pi];
                velSumZ += w * 0.5 * scratch.pVelZ[pi];
                // ★★ ③ 2026-11-20 类型化聚合（三联点修复的核心）：同骨架、按 gate 分箱。
                //
                //   gate = smoothstep(TYPE_GATE_LO, TYPE_GATE_HI, s⁺/s⁻)：把这对
                //   边界归入"汇聚箱"或"离散箱"（走滑 s≈0 两箱都不进）。两箱
                //   <b>互不掺水</b> ⇒ 顶点处一汇一散时，各自的特征强度都保持满幅，
                //   不再像 conv 平均那样互相稀释（+0.5 与 −0.5 平均成 0 的旧病）。
                //
                //   soft = exp(−prox/λ)：让"最近的那条同类边界"在距离加权平均里
                //   占绝对主导（λ=40 ⇒ prox 差 200wu 时次近权重 0.7%）。
                //   加权平均距离（而非 log-sum-exp soft-min）保证无 ln(n) 低估：
                //   顶点处两条同类边界 prox 都≈0 ⇒ 平均仍≈0，特征带不虚假加宽。
                double soft = Math.exp(-prox / TYPE_SOFT_LAMBDA);
                if (gC > 0.0) {
                    double aC = w * gC * soft;
                    sumC += aC;
                    numC += aC * Math.max(0.0, sn);
                    distC += aC * prox * PROX_TO_DISTRAW;

                    // Continuously sample crust character at both seeds; cell IDs carry no material.
                    CellConst ca2 = cellConst(wnCx[a], wnCz[a]);
                    CellConst cb2 = cellConst(wnCx[b], wnCz[b]);
                    double contA = continentalAt == null
                            ? crustProperties.sample(ca2.sx(), ca2.sz()).continental01()
                            : continentalAt.applyAsDouble(ca2.sx(), ca2.sz());
                    double contB = continentalAt == null
                            ? crustProperties.sample(cb2.sx(), cb2.sz()).continental01()
                            : continentalAt.applyAsDouble(cb2.sx(), cb2.sz());
                    double collisionGate = contA * contB;
                    double aCollision = aC * collisionGate;
                    if (aCollision > 0.0) {
                        sumCollision += aCollision;
                        numCollision += aCollision * Math.max(0.0, sn);
                        distCollisionSum += aCollision * prox * PROX_TO_DISTRAW;
                    }
                }
                if (gD > 0.0) {
                    double aD = w * gD * soft;
                    sumD += aD;
                    numD += aD * Math.max(0.0, -sn);
                    distD += aD * prox * PROX_TO_DISTRAW;
                }
            }
        }
        double convRaw = convW > 1e-12 ? convSum / convW : 0.0;
        // ★ 2026-12-09：正/负部分（非负），供布局带使用 —— 净平均会在转换边界处穿 0。
        double convPos = convW > 1e-12 ? convPosSum / convW : 0.0;
        double convNeg = convW > 1e-12 ? convNegSum / convW : 0.0;
        // ★★ 2026-12-03：连续板块速度场（第四版，最终）。
        //
        //   【前几版为什么都失败】
        //   ① 用 `samplePair` 的最近两板速度：配对换人处阶跃。
        //   ② 用 `1−exp(−convW/λ)` 在投票值/最近板之间插值：兜底值本身是最近板的
        //      （离散），换人那一刻仍跳 1110 格（V2VelJumpProbe 实测 @(-5840,5380)）。
        //   ③ 用 `(velSum + ε·pairVel)/(convW + ε)`：pairVel 仍在分母小时主导 ⇒ 同样跳。
        //
        //   ⇒ **任何"最近板"量都不可用作兜底**——最近板编号是分片的。
        //
        //   【正解】只用投票累加器，并给它一个**恒定、连续**的分母下界：
        //     plateVel = velSum / max(convW, VEL_MIN_WEIGHT)
        //   · convW 大（板界）：正常投票平均，连续；
        //   · convW 小（板内）：分母被钳到常数，分子 velSum→0 ⇒ 速度平滑趋近 0。
        //     速度→0 意味着"板内不漂移"，这是可接受的物理近似（板内参考系静止），
        //     且 <b>完全连续</b>——没有分片边界。
        double plateVelX = velSumX / Math.max(convW, VEL_MIN_WEIGHT);
        double plateVelZ = velSumZ / Math.max(convW, VEL_MIN_WEIGHT);
        double conv = convRaw * Math.exp(-(dist * dist)
                / (2.0 * CONV_SIGMA_AMP * CONV_SIGMA_AMP));
        double stressCont = conv;
        // ★★★ 2026-11-20 修「类型化距离/强度的硬二分」★★★
        //
        //   【旧实现】`sumC > 1e-12 ? distC/sumC : TYPE_DIST_INF` —— 三分支硬判据：
        //   当某点的汇聚权重总和跨过 1e-12 时，distConv 从 1e6 **瞬间**变成有限值，
        //   同时 strengthConv 从 0 跳到 numC/sumC（实测 0.15，因为它是**比值**，
        //   权重整体缩小时比值不变）。
        //   ⇒ TectonicTrend 的包络在 d=1e6 取 0、在 d=84 取 ≈1 ⇒ 趋势单格跳 0.023e
        //     （相对趋势自身量程 0.034e 是 66%）。实测在 (-34436,-30302) 一线成串出现，
        //     渲染图上就是一条斜向硬边界（TrendSeamProbe / PipelineStageRender 实证）。
        //   这违反 AGENTS.md 铁律 4「任何在阈值处硬切换必须 smoothstep 渐隐」。
        //
        //   【为什么不用「插值到 INF」】如果让 dist = sat·avg + (1−sat)·1e6，
        //   sat 的斜坡区间正好压在真实边界带上 ⇒ 真实边界的距离会被推高到几千上万，
        //   特征带整体失真（数学验证：sat=0.99 时 dist 仍有 9985wu）。
        //   ⇒ **距离不做插值**，改为「平滑上界」：
        //     · 真实边界带（sumC 可观）：距离 = 加权平均，与旧行为一致；
        //     · 无边界（sumC→0）：距离平滑趋向一个**有界大值**（SAT_DIST_CAP）。
        //   由于所有消费者的 reach 都 ≤ 500wu，任何 ≥ 2000wu 的距离都等价于"不可达"
        //   ⇒ 用 2000 做上界不会改变任何消费侧的判据结果，但消除了 1e6 的阶跃。
        //
        //   【强度】用平滑饱和因子：strength = (num/sum)·sat，sat = sum/(sum+SAT_EPS)
        //
        //   ★★ 2026-11-20 教训（勿再犯）：SAT_EPS 曾试 1e-4 想压掉"幽灵远场配对"
        //     （红三角：ΣaC=5e-8 却给出 strength=0.151）。结果**全世界汇聚被灭**：
        //     实测正典窗与另一窗 strengthConv 全部 → 0（真边界带 sumC 也只有 1e-5 量级，
        //     被 1e-4 一并压掉）。⇒ **不能靠"权重总量"区分真假边界**，它们的
        //     sumC 量级相同。
        //   ⇒ SAT_EPS 回退到 1e-9：只在数值意义上避免 0/0，不参与真假判定；
        //     真假由【远场压制】w *= exp(−maxd²/2σ²) 负责（见上方 CONV_FIELD_SIGMA）。
        final double SAT_EPS = 1e-9;
        /** 无该类边界时距离平滑趋近的有界大值（wu）。≥ 任何消费者的 reach，等价于不可达。 */
        final double SAT_DIST_CAP = 2000.0;
        double satC = sumC / (sumC + SAT_EPS);
        double satD = sumD / (sumD + SAT_EPS);
        double satCol = sumCollision / (sumCollision + SAT_EPS);
        // 权重平滑：无边界时贡献自然归零（strength 不再保持 num/sum 的残余比值）
        double strengthConv = (sumC > 0.0 ? numC / sumC : 0.0) * satC;
        double strengthDiv = (sumD > 0.0 ? numD / sumD : 0.0) * satD;
        double strengthCollision = (sumC > 0.0 ? numCollision / sumC : 0.0) * satC;
        // 距离：有边界时用加权平均；无边界时平滑趋向上界。
        // 用 sat 把"平均距离"与"上界"混合，但混合的是**有界**的两个值 ⇒ 最大跳变 ≤ CAP。
        double distConv = satC * (sumC > 0.0 ? distC / sumC : SAT_DIST_CAP)
                + (1.0 - satC) * SAT_DIST_CAP;
        double distDiv = satD * (sumD > 0.0 ? distD / sumD : SAT_DIST_CAP)
                + (1.0 - satD) * SAT_DIST_CAP;
        double distCollision = satCol * (sumCollision > 0.0 ? distCollisionSum / sumCollision : SAT_DIST_CAP)
                + (1.0 - satCol) * SAT_DIST_CAP;
        // ★ 2026-12-06：同一组权重的「直算平均距离」，不向 SAT_DIST_CAP 混合。
        //   给 V2 构造带/布局的 760 格包络用（见 Sample#distConvDirect 的 javadoc）。
        //   无票时取 TYPE_DIST_INF；该处任何 ≤760 格的包络都已为 0，跳变不可见。
        // ★ 2026-12-09：类型化距离取「逐对几何最小值」。
        //   旧 distC/sumC 是权重平均：当本地没有任何同类边界时，sumC 可低到 1e-13，
        //   一个 w<1e-5 的远场幽灵对就能主导平均 ⇒ 距离在 1wu 内从 137 跳到 341
        //   （用户圈图：layout 颜色突变）。min 与权重尺度无关，幽灵由 excess 惩罚。
        double distConvDirect = distConvMin;
        double distDivDirect = distDivMin;
        if (dist >= BOUNDARY_REACH) {
            return new Sample(dist, INTERIOR, 0.0, tx, tz, stressCont, d1, distRaw, conv,
                    convRaw, plateContAt(c1x, c1z), distConv, strengthConv, distDiv, strengthDiv,
                    distCollision, strengthCollision, plateVelX, plateVelZ,
                    distConvDirect, distDivDirect, convPos, convNeg);
        }

        // 分类：dot/cross 分解（用最近两板的速度差，仅定 btype/rate 离散诊断标签）
        double[] v1 = scratch.v1, v2 = scratch.v2;
        plateVelocityAt(c1x, c1z, wxw, wzw, v1);
        plateVelocityAt(c2x, c2z, wxw, wzw, v2);
        double vrx = v1[0] - v2[0], vrz = v1[1] - v2[1];

        double dot = vrx * ux + vrz * uz;
        double cross = Math.abs(vrx * uz - vrz * ux);

        int btype;
        double rate;
        if (Math.abs(dot) > cross) {
            btype = dot > 0 ? CONVERGENT : DIVERGENT;
            rate = Math.abs(dot);
        } else {
            btype = TRANSFORM;
            rate = cross;
        }
        // 连续 stress 复用已计算的成对边界投票场；dot/cross 仍只用于 btype/rate 离散诊断标签。
        return new Sample(dist, btype, Math.min(rate, 2.0), tx, tz, stressCont, (d1 + d2) * 0.5,
                distRaw, conv, convRaw, plateContAt(c1x, c1z),
                distConv, strengthConv, distDiv, strengthDiv, distCollision, strengthCollision,
                plateVelX, plateVelZ, distConvDirect, distDivDirect, convPos, convNeg);
    }

    /**
     * 边界 profile → 高程偏置（e 单位）。移植自 worldgen elevation.rs 的 boundary_profile。
     *
     * <p><b>关键差异</b>：worldgen 区分陆-陆/陆-洋/洋-洋三种汇聚（因它有显式的
     * {@code is_continental} 板块属性）。本类暂<b>不维护板块陆/洋属性</b>（Phase T1 简化），
     * 改为由调用方传入当前点的海陆倾向 {@code isLand} 决定取造山还是海沟分支。</p>
     *
     * <p><b>★ 2026-09-13 Phase T6 现状说明（避免误用）</b>：本方法在<b>生产路径中已不再调用</b>，
     * 原因是它与 T1 的职责重叠且方式相冲突：</p>
     * <ul>
     *   <li><b>陆侧</b>（造山 {@code MOUNTAIN_GAIN} / 裂谷 {@code -RIFT_DEPTH}）—— 与 T1 的
     *       {@code applyTectonicWeights} 重复。T1 之所以改用<b>权重调制</b>而非直接加偏置，
     *       是因为直接抬升 e 会连锁增强地形雨（{@code PrecipField.orographicGain} 基于高度差）
     *       → 推高全局降水、稀释干旱区区分度（实测 head 最干桶 0.922→0.959）。</li>
     *   <li><b>海洋侧</b>——由 {@link #oceanProfile} 以<b>中尺度形态</b>（窄槽 + 离轴弧）
     *       取代；直接用本方法的宽高斯 {@code TRENCH_DEPTH/ RIDGE_HEIGHT} 会与 T1 的
     *       宽带趋势叠成"双重加深"。</li>
     * </ul>
     * <p>保留此方法的唯一用途：<b>符号语义自检</b>（{@code TectonicProbe[2]} 用它断言
     * "造山+/海沟−/裂谷−/洋脊+/走滑0" 这一与参考项目一致的<b>参考语义</b>）。
     * 若日后要恢复"显式偏移"路线，须先解决上述地形雨连锁问题。</p>
     *
     * @param isLand 当前采样点是否倾向陆地（决定造山 vs 海沟 / 裂谷 vs 洋中脊）
     * @return 高程偏置（e 单位），内部点与走滑边界返回 0
     */
    public double elevationOffset(Sample s, boolean isLand) {
        if (s.btype() == INTERIOR || s.btype() == TRANSFORM) {
            return 0.0;   // 走滑无垂向贡献（worldgen 亦为 0）
        }
        double g = Math.exp(-(s.dist() * s.dist()) / (2.0 * PROFILE_SIGMA * PROFILE_SIGMA));
        double rateFactor = Math.min(s.rate(), 2.0);
        // rate 归一化到 [0.5, 1.5]：构造活动越强，幅度越大
        double strength = 0.5 + rateFactor * 0.5;

        return switch (s.btype()) {
            case CONVERGENT -> isLand
                    ? MOUNTAIN_GAIN * strength * g
                    : -TRENCH_DEPTH * strength * g;
            case DIVERGENT -> isLand
                    ? -RIFT_DEPTH * strength * g
                    : RIDGE_HEIGHT * strength * g;
            default -> 0.0;
        };
    }

    /**
     * ★ 2026-09-13 Phase T6：<b>海洋侧构造剖面</b>（俯冲带「海沟窄槽 + 火山弧」）。
     *
     * <p>只对<b>汇聚边界</b>产出（用连续量 {@code cw = smoothPos(stress)} 加权），返回
     * <b>纯剖面值</b>（e 单位：负 = 海沟槽 / 正 = 火山弧）。海陆淡入由调用方按基面
     * {@code eOcean} 施加（与 {@code OceanFeatures} 的 {@code fade} 同款，保证连续）。</p>
     *
     * <h3>为何不能靠 T1 的权重调制</h3>
     * <p>T1 把汇聚边界表达为「提升 DEEP_OCEAN / MOUNTAINS 权重」，其空间尺度由
     * {@link #boundaryStrength} 的 σ=110 高斯支配 → 只能给出<b>宽带趋势</b>。
     * 而参考项目 {@code elevation.rs:boundary_profile} 在海洋侧给出的是<b>中尺度形态</b>：</p>
     * <pre>{@code
     *   (陆,洋) 俯冲：trench * gaussian(dist, 12.0)                       // 窄槽紧贴边界线
     *   (洋,洋) 汇聚：dist<15 → gaussian(dist, 8.0)                        // 极窄海沟
     *                 否则   → arc * gaussian(dist − 35.0, 18.0)           // ★ 离轴弧
     * }</pre>
     * <p>关键差异是「<b>离轴</b>」—— 弧不在边界线上，而在海沟<b>后方</b>
     * （俯冲板片达 ~100km 深部脱水熔融 → 弧后 ~200km 发育）。这种<b>位置偏移</b>
     * 无法用"权重调制"表达：权重只在"线性叠加"意义下抬升/压低，<b>不含空间平移</b>。</p>
     *
     * <h3>为何不需要区分「对面板块是陆是洋」</h3>
     * <p>参考项目靠 {@code is_continental[pid]} 分 (陆,洋)/(洋,洋)，因为它的
     * {@code base_elevation} 等属性绑在板块上。但<b>「海沟 + 火山弧」是俯冲带的普遍特征</b>：
     * 马里亚纳型（洋-洋）与安第斯型（洋-陆）都有（差别仅在弧发育于洋壳还是陆壳，
     * 属<b>岩性/生物群系层</b>的事，不属高程形态层）。故本项目<b>不新增板块陆/洋属性</b> ——
     * 既省一次 continent 采样，又避免与既有 {@link ContinentField} 的全球海陆场语义冲突。</p>
     *
     * <h3>连续性（不引入伪影）—— 三条硬约束，均已实测验证</h3>
     * <ol>
     *   <li><b>不用离散 {@code btype} 分支</b>：它在 {@code dist = BOUNDARY_REACH(320)} 处
     *       跳变为 INTERIOR，若据此开关本函数，会在弧高斯仍有 ~1% 幅值处<b>砍出 1 块台阶</b>。
     *       改用连续 {@code cw = smoothPos(stress)}（已保证 {@code f(0)=0} 且一阶导连续）。</li>
     *   <li><b>不用 {@code rate}（最重要的教训）</b>：{@code rate = |v1−v2|} 只依赖「最近板块对」
     *       ⇒ 是<b>分片常数</b>，在三板块交汇（<b>Voronoi 顶点</b>）处跳变。若用它做幅度因子，
     *       跳变轨迹正是顶点处发散的 <b>Y 形细直线</b>（实测 {@code arc_gradmag} max=7.4e-3，
     *       与总场 7.7e-3 同量级 ⇒ 该分量贡献了<b>全部</b>残余细线；而 {@code dist_gradmag}
     *       仅 1.40 ≈ √2，属正常顶点折痕而非跳变 ⇒ 排除 dist）。
     *       这与项目既有铁律一致：{@code btype/rate} 是<b>离散标签</b>（供岩性等用途），
     *       <b>不得参与地形合成</b>（{@code boundaryStrength} 的注释已记同一教训）。
     *       参考项目之所以能用 {@code rate}，是因为它对整张 profile 网格先算后
     *       {@code blur_grid} 模糊（{@code elevation.rs} Phase 2）—— 本项目按需采样、
     *       无全图模糊步骤，故直接弃用。</li>
     *   <li>{@link #OCEAN_PROFILE_REACH} 处早退：该处弧高斯值 &lt; 1e-6 e
     *       （1 块 = 0.0079 e）⇒ 截断不可见。</li>
     * </ol>
     *
     * <h3>尺度标定（本项目 wu 体系，非参考项目的像素体系）</h3>
     * <pre>
     *   PROFILE_SIGMA = 110（既有，boundaryStrength 的高斯）→ T1 的宽带趋势
     *   本函数：海沟 σ=45 窄槽（紧贴边界）、火山弧 = ARC_OFFSET(210) 处 σ=55 的隆起
     * </pre>
     *
     * @param s 构造采样（<b>只用连续量</b> {@code dist} / {@code stress}）
     * @return 海洋侧高程偏置（e 单位）；内部点 / 走滑 / 非汇聚 / 超出作用距离均返回 0
     */
    public double oceanProfile(Sample s) {
        double d = s.dist();
        if (d >= OCEAN_PROFILE_REACH) return 0.0;      // 早退：此处弧高斯 < 1e-6 e（不可见）
        // ★ 2026-11-19（选项二）：改用 conv（边界汇聚度）。旧 stress 在种子周围有
        //   偶极子瓣——汇聚边界若落在某个 − 瓣里，海沟/弧会被漏掉，反之 + 瓣
        //   里的离散边界会凭空长弧。conv 语义 =「这条边界是汇聚吗」，直接对齐。
        double cw = smoothPos(s.conv(), STRESS_POS_EPS);
        if (cw <= 0.0) return 0.0;                     // 非汇聚（连续量，无跳变）
        double trench = -TRENCH_NOTCH_DEPTH * gaussian(d, TRENCH_NOTCH_SIGMA);
        double arc = ARC_HEIGHT * gaussian(d - ARC_OFFSET, ARC_SIGMA);
        return (trench + arc) * cw;
    }

    /** 高斯核 {@code exp(−d²/2σ²)}（移植自 worldgen {@code elevation.rs} 的同名函数）。 */
    private static double gaussian(double d, double sigma) {
        return Math.exp(-(d * d) / (2.0 * sigma * sigma));
    }

    /**
     * ★ 2026-09-13 Phase T7(P4)：<b>俯冲带火山活动强度</b> ∈ [0,1]（<b>区域场</b>）。
     *
     * <h3>用途：让陆地火山"沿俯冲带富集"而非随机散布</h3>
     * <p>{@link LandFeatures} 原先把陆上火山布点做成<b>纯随机哈希</b>（800wu 格 3% / 掩码区 12%），
     * 与任何地质过程无关 —— 而真实地球的陆上火山<b>几乎全部发育在俯冲带</b>
     * （安第斯、喀斯喀特、日本、爪哇），其余（板内火山）稀少。</p>
     *
     * <h3>★ 为何【不含】Voronoi 距离 {@code dist}（实测教训，务必保留）</h3>
     * <p>初版实现为 {@code cw × gaussian(dist − ARC_OFFSET, ARC_SIGMA)}
     * （想复用海中火山弧的"离轴带"几何）。但它有<b>致命副作用</b>：
     * {@code dist = (d2−d1)/2} 在远离 Voronoi 顶点处是<b>线性函数</b>
     * ⇒ 其等值线是<b>直线</b>（平行于板块边界）⇒ {@code boost} 沿直线变化
     * ⇒ 火山格点的"激活阈值"与火山区掩码阈值都<b>沿直线翻转</b>
     * ⇒ 用户实机看到"火山区域边界有一条笔直斜线"（实测截图，坐标 1077,-833）。</p>
     * <p>这是本项目反复出现的同一类坑（参见 {@code CHAIN_SCALE} 的<b>硬约束</b>
     * "禁止用 dist 作噪声/门控坐标"、以及 {@code oceanProfile} 弃用 {@code rate}）。
     * <b>结论：陆地火山门控只能用区域连续量。</b></p>
     *
     * <p>阶段二后应力只在边界影响带内显著，火山活动强度仍由该连续区域场门控；
     * 线状的弧轴几何只保留给<b>水下</b>地形剖面（{@code oceanProfile}）。</p>
     *
     * @return 0 = 无俯冲带火山活动 / 1 = 最强（俯冲带核心区）
     */
    public double arcVolcanism(Sample s) {
        return smoothPos(s.stress(), STRESS_POS_EPS);
    }

    // ===== ★ 2026-09-13 Phase T7(P0)：板块壳属性（陆壳 / 洋壳）=====
    /**
     * 壳属性过渡半宽（{@code c} 值域单位）。
     *
     * <p>{@code c} 是 {@link ContinentField} 的多倍频 FBM：{@code c≤−w} → 洋壳 0、
     * {@code c≥+w} → 陆壳 1、中间 smoothstep 过渡。</p>
     *
     * <p>取 0.15（{@code c} 值域 ±1 的 15%）：使"海岸附近"（|c| 小）有一个
     * 平滑的过渡带，而大陆内部（c≈+0.5）恒为 1、深海（c≈−0.5）恒为 0。
     * 该过渡带无需刻意很窄 —— 它所在的位置本来就处于海陆过渡，
     * 造山/海沟的切换在那里发生是<b>地质上应然</b>的（大陆坡）。</p>
     */
    private static final double SHELL_BLEND = 0.15;

    /**
     * ★ 2026-09-13 Phase T7(P0)：<b>壳属性</b> ∈ [0,1]（0 = 洋壳 / 1 = 陆壳）。
     *
     * <h3>为何需要（对照参考项目 worldgen）</h3>
     * <p>参考项目 {@code elevation.rs:boundary_profile} 决定"造山还是海沟"的关键一行是：
     * <pre>{@code
     *   if plates.is_continental[current_pid] {   // ← 用【当前点】的壳属性
     *       offset = peak * gaussian(dist, mw);   // 陆侧 → 造山
     *   } else {
     *       let trench = -2500.0 * ...;           // 洋侧 → 海沟
     *   }
     * }</pre>
     * 注意用的是 {@code current_pid}（<b>当前点</b>），而非配对字段 {@code pa/pb} ——
     * 配对属性只用于<b>选择分支类型</b>（陆-陆/陆-洋/洋-洋）。</p>
     * <p>本项目此前用 {@code landW/oceanW}（来自<b>形态学</b>类型场）代替该判据，
     * 等于<b>用形态冒充地质</b>：类型场与 {@code c} 场可互相矛盾
     * （实测出现"火山弧把 eLand≈0 的点抬出水面"—— 因为该点 c 说海、类型场说陆）。</p>
     *
     * <h3>★ 为何用 {@code c} 而不是"板块常数壳属性"（实测否决）</h3>
     * <p>曾尝试"壳属性 = 所属板块的常数"（更贴近参考项目的 {@code is_continental[pid]}），
     * 但 {@code TectonicProbe[8]} <b>实测否决</b>：本项目 {@code PLATE_SPACING=2000wu}
     * 而 {@code c} 基频波长 ≈4000wu ⇒ <b>一个大陆仅约 2 个板块</b>
     * （参考项目是 ~10 个微板块/大陆）⇒ 相邻板块壳属性差
     * {@code P50=0.41 / max=1.0}、<b>48.4% 的相邻板块"一陆一洋"</b>
     * ⇒ 等效高程阶跃达 <b>96 块</b>，必然印出 Voronoi 直线网
     * （正是本项目历史上反复出现的"边界线伪影"）。</p>
     * <p>改用 {@code c} 则有三个决定性优点：</p>
     * <ol>
     *   <li><b>与海陆严格同源</b>：海陆本来就由 {@code c} 决定 ⇒ 判据与结果不可能矛盾，
     *       从构造上消除"形态与地质打架"（含那个"弧造陆"）。</li>
     *   <li><b>绝对连续</b>：{@code c} 是多倍频 FBM，处处 C¹ ⇒ <b>不可能产生阶跃/直线网</b>。</li>
     *   <li>与参考项目的 {@code current_pid} 语义<b>等价</b>（都是"当前点在海侧还是陆侧"），
     *       只是用连续场表达而非板块常量 —— 在其自身尺度下二者近似一致。</li>
     * </ol>
     *
     * <h3>与 {@code oceanW} 的区别（为何必须换掉旧的）</h3>
     * <p>{@code oceanW} 与 {@code c} 都是连续量、都不产生阶跃，差别只在<b>是否与海陆同源</b>。
     * 旧实现在"两场矛盾"的点上把海沟/造山放错侧；用 {@code c} 后<b>从定义上</b>不可能放错。</p>
     *
     * @param c 大陆性（{@code ContinentField.sample}）
     * @return 0 = 洋壳 / 1 = 陆壳（连续过渡）
     */
    public static double shellFromC(double c) {
        if (c <= -SHELL_BLEND) return 0.0;
        if (c >= SHELL_BLEND) return 1.0;
        double t = (c + SHELL_BLEND) / (2.0 * SHELL_BLEND);
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * 边界影响强度（0~1）：边界线上最大，{@code BOUNDARY_REACH} 处衰减到 ~0。
     * 供调用方按"距边界多近"平滑地施加构造影响（地形类型权重调制等）。
     */
    public static double boundaryStrength(Sample s) {
        // ★★★ 2026-09-12 第五次伪影修复（残留细线 / 串珠状虚线）★★★
        //
        //   原式带 {@code if (s.btype() == INTERIOR) return 0.0;} —— 这是**硬截断**：
        //   {@code btype} 在 {@code dist >= BOUNDARY_REACH(320)} 处跳变为 INTERIOR，
        //   使本函数沿 {@code dist≈320} 的**环**由 exp(−320²/2σ²)=0.0146 <b>骤降为 0</b>。
        //   该跳变量再乘上沿环变化的 chain 噪声 ⇒ 地形上一条<b>亮度随位置起伏的环状线</b>
        //   ⇒ 用户看到的"<b>串珠状虚线</b>"（实测 {@code gradmag.png} 三条孤立细线）。
        //
        //   正解：<b>只依赖连续量 dist</b>。高斯本身在 320wu 处已衰减到 1.5%，
        //   内部区本就自然≈0，无需再用离散标签去"截断"（截断反而制造了伪影）。
        //   （`btype` 仅用于岩性等**离散**用途，不参与地形合成。）
        return Math.exp(-(s.dist() * s.dist()) / (2.0 * PROFILE_SIGMA * PROFILE_SIGMA));
    }

    /**
     * ★ Phase T2：带 Chain modulation 的边界强度（仅汇聚边界生效）。
     *
     * <p>汇聚造山带在沿走向方向被切成"串珠状"独立山峰（{@link #chainModulation}），
     * 而离散（裂谷/洋中脊）保持连续——真实裂谷系统是连续线状的，不应串珠化。
     *
     * <p>这是<b>实例方法</b>（chain 采样需要世界坐标，且用实例种子）。
     */
    public double boundaryStrengthChained(Sample s, double wx, double wz) {
        double g = boundaryStrength(s);
        // ★ 2026-09-12 性能修复：**先判衰减再算 chain**。
        //   boundaryStrength 是 σ=110 的高斯，在 330wu 处已降到 1%；
        //   而"非 INTERIOR" 的区域面积随 d² 增长 → 若不早退，chainModulation
        //   （含 1 次 valueNoise ≈ 4 哈希）会在远大于实际影响区的范围被白算。
        //   此处 `g` 已算出，直接用阈值早退。
        //   ★ 阈值降到 1e-6：任何"提前 return"都是跳变源，故阈值必须低到**不可见**。
        //     1e-6 × combined(≤2) × BOOST(2.5) ≈ 5e-6 → e 变化约 1.6e-7（远小于 1 块的 1/192≈0.005e）。
        if (g <= 1e-6) return 0.0;
        // ★ 连续应力 + **平滑正部**（消除 stress=0 等值线上的折痕 → 笔直断裂线根因）
        double cw = smoothPos(s.stress(), STRESS_POS_EPS);
        double dw = smoothPos(-s.stress(), STRESS_POS_EPS);
        // 汇聚部分串珠化（chain），离散部分保持连续（真实裂谷系统是线状）
        double combined = cw * chainModulation(wx, wz, s) + dw;
        return g * combined;
    }

    /**
     * ★ 2026-09-12 Phase T2：<b>Chain modulation</b>（移植自 worldgen elevation.rs）。
     *
     * <p>把沿边界均匀延伸的山脊<b>打破成一个个独立山峰</b>：
     * 在<b>沿走向</b>方向用低频（山链长）、<b>垂直走向</b>方向用高频（山链窄）
     * 采样 ridged 噪声 → 形成"串珠状"山峰，而非一条均匀的墙。
     *
     * <p><b>为何要沿走向旋转坐标</b>：若在固定世界轴上采样，山链会被切成
     * 与走向无关的斑块，"走向"就白做了。旋转后噪声随走向对齐，
     * 山峰才真正沿造山带排列。
     *
     * @return 调制系数，约 [0.25, 1.0]（不改变符号，只压弱部分区段）
     */
    private double chainModulation(double wx, double wz, Sample s) {
        // ★★★ 2026-09-12 第三次回归修复（用户反馈"若干条平行带"，且"更明显了"）★★★
        //
        //   【根因】原实现第二坐标为 s.dist()：`a*CHAIN_ACROSS_FREQ = dist/2000*18 = dist/111`
        //   → 噪声沿"跨边界"方向每 111wu 一个周期（实测 d=19 谷 0.3131 / d=60 峰 0.5328）。
        //   dist 的等值线平行于 Voronoi 边界且绕板块闭合 → 波纹即【平行于边界的同心环带】。
        //
        //   【历史】此问题在 087698c 明确修过（commit 原文："高程密集同心波纹 …
        //   等值线绕板块格子闭合成同心环 == 项目当初否决 Terrace 的『环状台阶伪影』同源。
        //   改为沿走向波：褶皱 sin(dist)→sin(along)"），但 8e51a08 为修"每块独立生成"
        //   又改回 dist 基准 → 波纹回归；60e182f 平滑 stress 后由"断续疤痕"变"规整波纹"
        //   → 视觉上更明显。本轮彻底消除，并写下硬约束（见 CHAIN_SCALE javadoc）。
        //
        //   【正解】跨走向<b>不允许</b>任何周期性：
        //     · "平行于边界成带"这一几何由 boundaryStrength 的 σ=110 高斯承担；
        //     · chain 的职责只是把带内强度沿走向切成独立山峰 → 只需<b>单变量</b>调制。
        //   故此处只用【世界坐标】做低频起伏（全局连续、无 per-cell 依赖、
        //   与边界法向无关 → 不会形成平行带），dist 完全不参与噪声坐标。
        //
        //   性能：由 2 次 ridgedNoise（8+ 哈希）降为 1 次 valueNoise（4 哈希）。
        double n = valueNoise(wx / CHAIN_SCALE, wz / CHAIN_SCALE, CHAIN_SEED);   // [-1,1]
        // 映射到 [0.25, 1.0]：保留大部分强度，只在"谷"处压低 → 山峰分明
        return CHAIN_MIN + (1.0 - CHAIN_MIN) * clamp01(n * 0.5 + 0.5);
    }

    /**
     * 2D value noise，返回约 [-1,1]。
     *
     * <p>★★★ 2026-09-12 第六次伪影修复（Voronoi 顶点扇形射线）★★★</p>
     *
     * <p><b>旧实现（双线性 + smootherstep）为何产生扇形直线</b>：双线性插值
     * 在 2D 只有 <b>C⁰</b>——
     * <pre>
     *   ∂f/∂x = lerp((v10−v00)·sx′, (v11−v01)·sx′, sz)
     * </pre>
     * 跨 <b>z 格线</b>时上下两行的 {@code (v10−v00)} 不同 ⇒ {@code ∂f/∂x} <b>跳变</b>
     * ⇒ 等值线在格线处出现折角 ⇒ 在格点附近聚成一族<b>扇形直线段</b>；
     * 而 {@code faultOffsetUnit} 又对它做 smoothstep 陡坎 ⇒ 折角被放大成可见"射线"。</p>
     *
     * <p><b>参考项目做法</b>：{@code worldgen} 全程使用 fBm/ridged_fbm（基于连续噪声），
     * 不存在格点折角；本项目手写噪声必须自行保证阶数。</p>
     *
     * <p><b>本实现：Catmull-Rom 双三次插值</b>（4×4 邻域）——全局 <b>C¹</b>，
     * 等值线处处切线连续 ⇒ 折角/扇形从构造上消失。
     * 权重和恒为 1（不引入整体偏移）。代价：每点 16 次哈希（原 4 次）。</p>
     */
    private double valueNoise(double x, double z, long salt) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        // Catmull-Rom 基函数权重（和一为 1）
        double fx2 = fx * fx, fx3 = fx2 * fx;
        double wx0 = -0.5 * fx3 + fx2 - 0.5 * fx;
        double wx1 = 1.5 * fx3 - 2.5 * fx2 + 1.0;
        double wx2 = -1.5 * fx3 + 2.0 * fx2 + 0.5 * fx;
        double wx3 = 0.5 * fx3 - 0.5 * fx2;
        double fz2 = fz * fz, fz3 = fz2 * fz;
        double wz0 = -0.5 * fz3 + fz2 - 0.5 * fz;
        double wz1 = 1.5 * fz3 - 2.5 * fz2 + 1.0;
        double wz2 = -1.5 * fz3 + 2.0 * fz2 + 0.5 * fz;
        double wz3 = 0.5 * fz3 - 0.5 * fz2;
        // 先沿 z 对 4 个 x 列各插值一次，再沿 x 合成（4×4=16 次哈希，无分配）
        double r0 = cellNoise(ix - 1, iz - 1, salt) * wz0 + cellNoise(ix - 1, iz, salt) * wz1
                  + cellNoise(ix - 1, iz + 1, salt) * wz2 + cellNoise(ix - 1, iz + 2, salt) * wz3;
        double r1 = cellNoise(ix, iz - 1, salt) * wz0 + cellNoise(ix, iz, salt) * wz1
                  + cellNoise(ix, iz + 1, salt) * wz2 + cellNoise(ix, iz + 2, salt) * wz3;
        double r2 = cellNoise(ix + 1, iz - 1, salt) * wz0 + cellNoise(ix + 1, iz, salt) * wz1
                  + cellNoise(ix + 1, iz + 1, salt) * wz2 + cellNoise(ix + 1, iz + 2, salt) * wz3;
        double r3 = cellNoise(ix + 2, iz - 1, salt) * wz0 + cellNoise(ix + 2, iz, salt) * wz1
                  + cellNoise(ix + 2, iz + 1, salt) * wz2 + cellNoise(ix + 2, iz + 2, salt) * wz3;
        return r0 * wx0 + r1 * wx1 + r2 * wx2 + r3 * wx3;
    }

    /** 格点随机值 [-1,1]。 */
    private double cellNoise(int ix, int iz, long salt) {
        return unit(hash(ix, iz, salt)) * 2.0 - 1.0;
    }

    /** Hermite smoothstep（类型化聚合的类型门用；与项目其余部分同式）。 */
    private static double sstep(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    // ===================== 内部工具 =====================

    // ===== ★ 2026-11-19（选项二）：conv 边界汇聚度的混合参数 =====
    /** 贴边交叉淡化宽度（wu）：conv 在边界带内换 对混合的过渡尺度。 */
    static final double CONV_SIGMA_EDGE = 55.0;
    /**
     * 远种子对压制尺度（wu）：|d_i−d_j|≈0 但两种子都远的中垂线延长线不构成 p 的边界。
     *
     * <p>★ 2026-11-19 用户裁定「板块之间碰撞不对劲」：250 → 55。
     * 旧 σ_edge=250wu 在 2400wu 的板块上意味着"离边界 250wu 内的<b>所有</b>板块对
     * 都在参与平均" ⇒ conv 变成"周边一大片区域的平均运动趋势"，而不是
     * "我这一对板块撞没撞"。结果是：明明两块正面相撞，被周围其他板块对稀释成
     * 弱值甚至符号翻转。收窄后只有<b>真正贴着这条边界</b>的那一对占主导。</p>
     */
    static final double CONV_SIGMA_REACH = 300.0;
    /** 圆化半径（wu）：中垂线距离在 ±r 内视为「贴边」（铁律 2 合规的平滑 |·|）。 */
    static final double CONV_MIDLINE_R = 40.0;
    /**
     * 顶点混合宽度（wu）：决定"两条边界在 Voronoi 顶点附近重叠多宽"。
     *
     * <p>取 90：远小于板块间距 2400（避免整块板都参与平均——schema156 第一版
     * 的错），又足够让相邻两条边界在顶点 ~180wu 范围内平滑过渡。
     * 这是修复"三板块交汇处红蓝硬分界"的关键参数。</p>
     */
    static final double CONV_VERTEX_SIGMA = 220.0;

    /**
     * ★ 2026-12-03：<b>连续速度场</b>的归一分母下界。
     *
     * <p>投票权重 {@code convW} 在板内深处趋近 0。若直接除，数值不稳；若改成"落到
     * 最近板速度"，则最近板编号的<b>分片性</b>会重新引入阶跃（实测 1110 格/20 格，
     * V2VelJumpProbe @(-5840,5380)）。</p>
     *
     * <p>因此把分母钳到常数：{@code velSum / max(convW, VEL_MIN_WEIGHT)}。板内速度
     * 平滑趋近 0（"板内参考系静止"），板界取投票平均，全程连续。</p>
     */
    static final double VEL_MIN_WEIGHT = 0.01;
    /**
     * <b>边界归属</b>惩罚宽度（wu）：{@code min(d_a,d_b)} 比最近距离 d1 大多少
     * 就认为"这对种子不是最近的两块"（见 sample() 内归属判据注释）。
     *
     * <p>★ 2026-11-20 两参数同改：判据 max→min、160 → <b>57</b>。旧组合
     * （max−d1, σ=160）在 order-2 边上漏 1.43%（TypedFieldDiagProbe scan 实测）；
     * 新组合下 order-2 对的 excess=300~500 ⇒ w=e^−27~e^−76，
     * <b>彻底沉底</b>。σ_edge 只压制"非最近两块"的对——真实边界带 (c1,c2)
     * 的 min 恒=d1、法向任意远都满权，故收窄不影响特征带宽。</p>
     */
    static final double CONV_EDGE_SIGMA = 57.0;
    /**
     * ★ 2026-11-20：<b>远场压制尺度</b>（wu）—— 判定"这对板块是否属于本地这条边界"。
     *
     * <p>上面的 {@code CONV_EDGE_SIGMA} 只检查 {@code min(d_a,d_b) ≈ d1}
     * （"这对里有一颗是最近的"），但**两颗都极远**时它依然满足 ⇒ 2 千 wu 外的
     * 另一条汇聚边界会被当成"本地的"（实测：{@code d=1936/2232} 的配对贡献了
     * {@code strengthConv=0.151}，在张裂区里造出正趋势 = 地图上的红三角）。</p>
     *
     * <p>本因子用 {@code max(d_a,d_b)} 做高斯压制：本地边界（几百 wu）几乎不衰减，
     * 远场配对沉底。取 600wu ≈ 板块间距(2400) 的 1/4，与 {@code TREND_WU=380}、
     * {@code OCEAN_PROFILE_REACH=420} 同一量级 —— 边界特征带本来就只在这个尺度内。</p>
     */
    static final double CONV_FIELD_SIGMA = 600.0;
    /** 边界距离衰减（wu）：中板块 conv 归零 ⇒ κ/divProx 静默（伪大陆根源消失）。 */
    static final double CONV_SIGMA_AMP = 300.0;

    // ===== ★ 2026-11-20：类型化距离场（三联点架构级修复）=====
    //
    //   【问题】conv 是单一标量，但 Voronoi 顶点处有三条<b>性质不同</b>的边界。
    //   convRaw = 三条 s 值的加权平均：一条汇聚(+0.5) + 一条离散(−0.5) + 一条走滑(0)
    //   → 平均 = 0 ⇒ 顶点附近一片灰，三条边界各自的地质特征在接近顶点时
    //   <b>互相稀释消失</b>（用户实测「三板块交汇依旧没解决」）。
    //
    //   【正解】按边界类型分别建「距离场 + 强度场」：
    //     distConv  = 到最近<b>汇聚</b>边界的距离；strengthConv = 那条边界的撞击强度
    //     distDiv   = 到最近<b>离散</b>边界的距离；strengthDiv  = 那条边界的拉张强度
    //   顶点处两条边界（一汇一散）<b>各自</b>的距离场都到达顶点 ⇒ 各自的特征带
    //   （造山带 / 裂谷）沿自己的边界延伸到顶点、在那里交汇——正如真实地质图
    //   （洋中脊、海沟、造山带是三种不同的线，各自连续、各自交汇）。
    //   ★ 关键：gate（类型门）把汇聚对与离散对<b>分箱</b>，二者的聚合互不掺水
    //   ⇒ 汇聚带的强度不再被附近的离散边界平均稀释。
    //
    //   【聚合式】加权平均距离（不用 log-sum-exp soft-min）：
    //     a_ij  = w_ij(归属) × gate(类型) × exp(−prox_ij/λ)
    //     distX = Σ a_ij·prox_ij / Σ a_ij      （无该类边界 → INF）
    //     strengthX = Σ a_ij·s_ij⁺ / Σ a_ij
    //   单边界主导时 ≈ 该边界的真实 prox（soft 因子让近边界主导）；顶点处
    //   两条同类边界 prox 都 ≈0 ⇒ 平均仍 ≈0，<b>无 ln(n) 低估</b>（soft-min
    //   会给出 prox−λ·ln(n)，顶点处特征带被虚假加宽）。λ 取 40：prox 差
    //   200wu 时次近边界权重 e^{−5}≈0.007 ⇒ 平均距离仅偏 1.3wu。
    /**
     * 聚合的近边界主导尺度（wu）：exp(−prox/λ) 让"最近的那条边界"在
     * 加权平均距离里占绝对主导。取 40（远小于 TREND_WU=380 / OCEAN reach 420）。
     */
    static final double TYPE_SOFT_LAMBDA = 40.0;
    /** 类型门的下/上沿（s_ij 值）：s 高于下沿才开始计入该类，到上沿满权。 */
    static final double TYPE_GATE_LO = 0.10;
    static final double TYPE_GATE_HI = 0.35;
    /** 海洋板块陆壳度自然趋近 0，因此乘积连续排除海洋俯冲。 */
    /**
     * ★ 2026-11-20：{@code prox} → {@code distRaw} 的口径换算（0.5）。
     *
     * <p><b>为什么必须有这一项</b>：两类距离的定义不同——
     * <ul>
     *   <li>{@code distRaw = (d2 − d1) / 2} —— 到 Voronoi 边界的<b>真实几何距离</b>
     *       （「到两枚种子中垂线的距离」）；</li>
     *   <li>{@code prox} = 圆化后的 {@code |d_i − d_j|}，是<b>同一个量的 2 倍</b>
     *       （{@code d2 − d1 = 2 × distRaw}）。</li>
     * </ul>
     * 类型化聚合是按 {@code prox} 累加的，而<b>所有消费方都是按 {@code distRaw}
     * 单位标定的</b>（{@code RidgeProfile.FOOT=200wu}、{@code TectonicTrend.TREND_WU=380wu}、
     * {@code CrustField} 海沟窗等）。若不换算就直接存 {@code prox}，
     * 每个消费者看到的距离都<b>翻倍</b> ⇒ 特征带宽度、趋势带宽全部被腰斩，
     * 表现为「洋中脊只剩中线一条缝」「碰撞趋势带太窄」。</p>
     *
     * <p>2026-11-20 实测证据：{@code RidgeViewProbe} 剖面显示脊分量只延伸到
     * ±50~100wu（设计 FOOT=200wu）；{@code TypedFieldDiagProbe} 同点
     * {@code distRaw=75.9 / distDiv=16.0}（换算前口径不一致）。
     * 换算只作用于<b>存储口径</b>，聚合权重与类型门逻辑不动。</p>
     */
    static final double PROX_TO_DISTRAW = 0.5;
    /** 无该类边界时的占位大距离（wu）：所有消费者的 reach 都 ≤ 500，此值等价于"不可达"。 */
    static final double TYPE_DIST_INF = 1.0e6;

    // ===== dist 空间模糊（对齐 worldgen elevation.rs 的 blur_grid）=====
    /**
     * dist 模糊的环形采样半径（wu）。
     *
     * <p>须覆盖"Voronoi 顶点折痕"的尺度：折痕从顶点沿角平分线延伸，
     * 在 ~150wu 内曲率最大。取 150 可有效抹平。</p>
     */
    private static final double DIST_BLUR_RADIUS = 150.0;
    /** dist 模糊环形采样点数（等角分布）。4 点已足以打散三条角平分线折痕。 */
    private static final int DIST_BLUR_SAMPLES = 4;
    /**
     * 模糊作用距离（wu）：dist 超过此值直接返回原值（该处已远离折痕，且省性能）。
     *
     * <p>取 3× 高斯影响宽度（σ=110）——更远处 boundaryStrength 已 &lt; 0.01。</p>
     */
    private static final double DIST_BLUR_REACH = 420.0;

    /**
     * 对 {@code dist} 做局部环形平均（= 参考项目 {@code blur_grid} 的按需等价实现）。
     *
     * <p>数学性质：对<b>线性</b>场，环形平均恒等于中心值 ⇒ 远离折痕处<b>结果不变</b>；
     * 只在折痕（C¹ 断裂）处把尖角抹圆 ⇒ <b>精确消除伪影而不改变标定</b>。</p>
     *
     * <p>★★★ 2026-09-12 第七次伪影修复（笔直线段 + Y 形交汇网）★★★</p>
     *
     * <p><b>根因</b>：原实现 {@code if (center >= DIST_BLUR_REACH) return center;}
     * 是<b>硬切换</b> —— {@code dist<420} 走 5 点环形平均、{@code dist≥420} 走原值，
     * 两分支<b>数值不相等</b>（环形平均可偏离中心上百 wu）⇒ {@code dist} 沿
     * <b>{@code dist=420} 等值线产生阶跃</b>。而 {@code dist} 的等值线是
     * <b>平行于 Voronoi 边的多边形偏移线</b>（直边 + 顶点交汇）⇒ 这套多边形网经
     * {@code boundaryStrength}(σ=110) → T1 类型权重（BOOST 2.5）被印进 eLand，
     * 形成用户截图的「笔直长线段 + Y 形交汇」（实测 eLand max|grad|=0.00245 e/wu，
     * 与阶跃传导的理论值 ~0.002 精确吻合；{@code tect_dist} 的 max|∇|=37.7 ——
     * 距离场物理上不可能超过 ~2.4 —— 即阶跃的直接证据）。</p>
     *
     * <p><b>正解</b>：与 {@link #smoothStress} 同款手法 —— 混合权重 {@code t}
     * 用 smoothstep 在 reach 处<b>渐隐到 0</b>（一阶导也为 0）⇒ 两分支 C¹ 衔接，
     * 阶跃从构造上消失；近边界（center→0）仍是全量模糊，抹平折痕的能力不变。</p>
     */
    private double blurDist(double wxw, double wzw, double center) {
        if (center >= DIST_BLUR_REACH) return center;
        double t = 1.0 - center / DIST_BLUR_REACH;
        t = t * t * (3.0 - 2.0 * t);            // center→reach 时 t→0（C¹），无硬切换
        double sum = center;
        for (int k = 0; k < DIST_BLUR_SAMPLES; k++) {
            double a = k * (2.0 * Math.PI / DIST_BLUR_SAMPLES);
            sum += distAt(wxw + DIST_BLUR_RADIUS * Math.cos(a),
                          wzw + DIST_BLUR_RADIUS * Math.sin(a));
        }
        double blurred = sum / (DIST_BLUR_SAMPLES + 1);
        return center + (blurred - center) * t;
    }

    /**
     * 轻量采样：只求"到 Voronoi 边界的距离"（<b>含域扭曲</b>，与 {@link #sample} 口径一致）。
     *
     * <p>与 {@link #sample} 的区别：不求种子坐标、不求速度、不建 Sample 对象 ⇒ 更廉价，
     * 专供 {@link #blurDist} 的邻居采样使用。</p>
     */
    private double distAt(double wx, double wz) {
        double wxw = wx, wzw = wz;
        if (warpAmplitude > 0.0) {
            wxw = warpX(wx, wz);
            wzw = warpZ(wx, wz);
        }
        int baseX = (int) Math.floor(wxw / plateSpacing);
        int baseZ = (int) Math.floor(wzw / plateSpacing);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                // ★ 2026-11-12：只用种子位置，走格点缓存（与 plateSeed 逐位等价）。
                CellConst c = cellConst(baseX + dx, baseZ + dz);
                double ddx = wxw - c.sx(), ddz = wzw - c.sz();
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                if (d < d1) { d2 = d1; d1 = d; } else if (d < d2) { d2 = d; }
            }
        }
        return d2 == Double.MAX_VALUE ? Double.MAX_VALUE : Math.max(0.0, (d2 - d1) * 0.5);
    }

    /**
     * 仅求"到 Voronoi 边界距离" = {@code (d2−d1)/2}（<b>不含域扭曲</b>）。
     *
     * <p>与 {@link #sample} 的内联循环相比，本方法只求最近/次近距离，
     * 不求种子坐标与速度，因而更轻。</p>
     */
    private double edgeDistRaw(double wx, double wz) {
        int baseX = (int) Math.floor(wx / plateSpacing);
        int baseZ = (int) Math.floor(wz / plateSpacing);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                // ★ 2026-11-12：只用种子位置，走格点缓存（与 plateSeed 逐位等价）。
                CellConst c = cellConst(baseX + dx, baseZ + dz);
                double ddx = wx - c.sx(), ddz = wz - c.sz();
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                if (d < d1) { d2 = d1; d1 = d; } else if (d < d2) { d2 = d; }
            }
        }
        return d2 == Double.MAX_VALUE ? Double.MAX_VALUE : Math.max(0.0, (d2 - d1) * 0.5);
    }

    /**
     * 域扭曲 X 分量（查询点位移）—— {@link #sample} / {@link #distAt} /
     * {@link #neighborsDebug} 三处共用的<b>唯一实现</b>。
     *
     * <p>表达式与原先内联式<b>逐字相同</b> ⇒ 抽方法不改变任何浮点结果
     * （P1 SHA 对拍守护）。新增消费者一律走本方法，禁止再内联第三份扭曲式。</p>
     */
    private double warpX(double wx, double wz) {
        return wx + warpAmplitude * valueNoise(wx * warpFrequency, wz * warpFrequency, SALT_WARP);
    }

    /** 域扭曲 Z 分量（见 {@link #warpX}）。 */
    private double warpZ(double wx, double wz) {
        return wz + warpAmplitude * valueNoise(wx * warpFrequency + 17.3,
                wz * warpFrequency + 31.7, SALT_WARP + 1);
    }

    // ===================== ★ 2026-11-20 诊断访问器（只读，不参与生产合成） =====================
    //
    //   目的：板块运动诊断层（用户批准的阶段一）需要直接采样【生产】板块数据：
    //   种子位置、速度向量、窗口内全部种子距离（三联点识别）。此前探针各自复算
    //   域扭曲/种子哈希（CrustTrendProbe 的 plateAt 用双线性噪声，与生产双三次
    //   valueNoise 不同）⇒ 图上边界/顶点与生产错位。现在统一从生产类取数。

    /** 诊断记录：某板块格子的种子位置（wu）与速度向量（vx, vz）。 */
    public record PlateDebug(int cx, int cz, double sx, double sz, double vx, double vz) { }

    /**
     * 诊断访问器：某板块格子的种子位置与速度。与生产 {@code cellConst} 同源同缓存
     * ⇒ 数值与 {@code sample()} 内部使用的完全一致。
     */
    public PlateDebug plateDebug(int cx, int cz) {
        CellConst c = cellConst(cx, cz);
        return new PlateDebug(c.cx(), c.cz(), c.sx(), c.sz(),
                c.cosA() * c.mag(), c.sinA() * c.mag());
    }

    /** 诊断记录：查询点窗口内一颗种子的格号、距离（扭曲坐标）与种子世界坐标。 */
    public record NeighborDebug(int cx, int cz, double dist, double sx, double sz) { }

    /**
     * 诊断访问器：该查询点 3×3 窗口内<b>全部种子</b>的距离与坐标，按距离升序。
     *
     * <p>与 {@link #sample} <b>同一扭曲口径</b>（warpX/warpZ）⇒ 边界与三联点
     * 位置和生产采样逐点一致。三联点判定：{@code nb[2].dist() − nb[0].dist()}
     * 足够小（三颗种子近乎等距，即 Voronoi 顶点）。仅供诊断探针使用，
     * 不参与任何生产合成。</p>
     */
    public NeighborDebug[] neighborsDebug(double wx, double wz) {
        double wxw = wx, wzw = wz;
        if (warpAmplitude > 0.0) {
            wxw = warpX(wx, wz);
            wzw = warpZ(wx, wz);
        }
        int baseX = (int) Math.floor(wxw / plateSpacing);
        int baseZ = (int) Math.floor(wzw / plateSpacing);
        NeighborDebug[] out =
                new NeighborDebug[(2 * searchRadius + 1) * (2 * searchRadius + 1)];
        int n = 0;
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                CellConst c = cellConst(baseX + dx, baseZ + dz);
                double ddx = wxw - c.sx(), ddz = wzw - c.sz();
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                out[n++] = new NeighborDebug(c.cx(), c.cz(), d, c.sx(), c.sz());
            }
        }
        java.util.Arrays.sort(out, java.util.Comparator.comparingDouble(NeighborDebug::dist));
        return out;
    }

    /** 确定性哈希：cell 坐标 → 抖动后的种子世界坐标。 */
    private void plateSeed(int cx, int cz, double[] out) {
        long h = hash(cx, cz, SALT_SEED);
        double jx = unit(h);
        double jz = unit(h >>> 24);
        out[0] = (cx + 0.5 + (jx - 0.5) * seedJitter) * plateSpacing;
        out[1] = (cz + 0.5 + (jz - 0.5) * seedJitter) * plateSpacing;
    }

    /** 确定性板块速度：与 {@link #buildCellConst} 共用同一运动场公式。 */
    private void plateVelocity(int cx, int cz, double[] out) {
        long hs = hash(cx, cz, SALT_SEED);
        double sx = (cx + 0.5 + (unit(hs) - 0.5) * seedJitter) * plateSpacing;
        double sz = (cz + 0.5 + (unit(hs >>> 24) - 0.5) * seedJitter) * plateSpacing;
        fillMotionVelocity(sx, sz, cx, cz, out);
    }

    /**
     * 查询点处的板块速度（含每板刚性旋转）。默认 {@code angularFraction==0}
     * 时走旧 {@link #plateVelocity}，保证生产默认逐位不变。
     */
    private void plateVelocityAt(int cx, int cz, double wx, double wz, double[] out) {
        if (angularFraction == 0.0) {
            plateVelocity(cx, cz, out);
            return;
        }
        CellConst c = cellConst(cx, cz);
        double vx = c.cosA() * c.mag();
        double vz = c.sinA() * c.mag();
        if (c.omega() != 0.0) {
            vx -= c.omega() * (wz - c.sz());
            vz += c.omega() * (wx - c.sx());
        }
        out[0] = vx;
        out[1] = vz;
    }

    /** 只读板引用：V2 骨架统一用的配对输入。 */
    public record PlateRef(long id, int cellX, int cellZ, double seedX, double seedZ,
                           double velocityX, double velocityZ, double angularVelocity) { }

    /**
     * 最近两板的只读配对样本（生产默认不消费；V2 骨架统一用）。
     *
     * <p>距离用<b>未平滑</b>的 {@code (d2−d1)/2}（wu），窄特征直接可用；法向由
     * 两板种子差归一化，切向为法向旋转 90°。速度在查询点求值（含角速度）。
     * 本方法与 {@link #sample()} 共用同一域扭曲与 {@code cellConst} 缓存，
     * 但不改变 {@code sample()} 的任何返回。</p>
     */
    public record PairSample(PlateRef first, PlateRef second,
                             double distRawWu, double boundaryDistanceWu,
                             double normalX, double normalZ,
                             double tangentX, double tangentZ,
                             double signedNormalRate, double signedShear,
                             double alongCoord, double warpedX, double warpedZ) { }

    /** 最近两板配对采样；窗口内找不到第二块板时返回 {@code null}。 */
    public PairSample samplePair(double wx, double wz) {
        double wxw = wx, wzw = wz;
        if (warpAmplitude > 0.0) {
            wxw = warpX(wx, wz);
            wzw = warpZ(wx, wz);
        }
        int baseX = (int) Math.floor(wxw / plateSpacing);
        int baseZ = (int) Math.floor(wzw / plateSpacing);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        CellConst c1 = null, c2 = null;
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                CellConst c = cellConst(baseX + dx, baseZ + dz);
                double ddx = wxw - c.sx(), ddz = wzw - c.sz();
                double d = Math.sqrt(ddx * ddx + ddz * ddz);
                // 等距时按 (cellX, cellZ) 定序，保证配对身份与遍历顺序无关
                // （V2PlateField 的 tie-break 同式）。
                if (d < d1 || (d == d1 && c1 != null && compareCell(c, c1) < 0)) {
                    d2 = d1; c2 = c1;
                    d1 = d; c1 = c;
                } else if (d < d2 || (d == d2 && c2 != null && compareCell(c, c2) < 0)) {
                    d2 = d; c2 = c;
                }
            }
        }
        if (c1 == null || c2 == null) return null;

        double nx = c2.sx() - c1.sx(), nz = c2.sz() - c1.sz();
        double len = Math.hypot(nx, nz);
        if (len < 1e-12) return null;
        nx /= len;
        nz /= len;
        double tx = -nz, tz = nx;

        double[] v1 = new double[2], v2 = new double[2];
        plateVelocityAt(c1.cx(), c1.cz(), wxw, wzw, v1);
        plateVelocityAt(c2.cx(), c2.cz(), wxw, wzw, v2);
        double vrx = v1[0] - v2[0], vrz = v1[1] - v2[1];
        double normalRate = vrx * nx + vrz * nz;
        double shear = vrx * tx + vrz * tz;

        double mx = (c1.sx() + c2.sx()) * 0.5;
        double mz = (c1.sz() + c2.sz()) * 0.5;
        double boundaryDistance = Math.abs((wxw - mx) * nx + (wzw - mz) * nz);
        return new PairSample(
                ref(c1, v1), ref(c2, v2),
                Math.max(0.0, (d2 - d1) * 0.5), boundaryDistance,
                nx, nz, tx, tz, normalRate, shear,
                (d1 + d2) * 0.5, wxw, wzw);
    }

    private PlateRef ref(CellConst c, double[] velocity) {
        long id = layoutMode == LayoutMode.V2_REFERENCE
                ? v2CellId(c.cx(), c.cz())
                : ((long) c.cx() << 32) ^ (c.cz() & 0xFFFFFFFFL);
        return new PlateRef(id, c.cx(), c.cz(), c.sx(), c.sz(),
                velocity[0], velocity[1], c.omega());
    }

    private long hash(int x, int z, long salt) {
        long h = (long) x * 374761393L + (long) z * 668265263L + salt + seed * 0x9E3779B9L;
        h = (h ^ (h >>> 16)) * 1274126177L;
        return h ^ (h >>> 16);
    }

    /** 哈希 → [0,1)。 */
    private static double unit(long h) {
        return (h & 0xFFFFFFL) / (double) 0x1000000L;
    }
}
