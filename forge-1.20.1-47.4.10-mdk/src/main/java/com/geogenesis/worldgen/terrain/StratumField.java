package com.geogenesis.worldgen.terrain;

/**
 * 地层场（★ 2026-09-12，地质系统 Phase T4）。
 *
 * <p>建立"<b>构造环境 → 地层序列 → 出露岩性</b>"的推理链，为 {@code ROCK_LAYER} /
 * {@code ROCK_TYPE} 预览图层提供此前完全缺失的数据源
 * （此前这两个图层在 {@code GeoPalette.discreteId} 落到 {@code default -> 0}，无数据）。
 *
 * <h3>核心设计：岩性由构造环境决定，而非随机分配</h3>
 * <p>真实地质中岩性受构造环境严格控制。本实现据此建表
 * （{@code LAYER_COUNT=4} 层，序列<b>循环</b>取用）：
 *
 * <table border="1">
 *   <caption>构造环境 → 地层序列（浅 → 深）</caption>
 *   <tr><th>构造环境</th><th>地层序列</th><th>地质依据</th></tr>
 *   <tr><td>板块内部 · 陆地（克拉通/地盾）</td><td>片麻岩 → 花岗岩 → 片岩</td><td>古老结晶基底</td></tr>
 *   <tr><td>板块内部 · 海洋（深海平原）</td><td>石灰岩 → 玄武岩</td><td>远洋沉积盖层覆于洋壳之上</td></tr>
 *   <tr><td>汇聚 · 陆地（造山带）</td><td>片岩 → 片麻岩 → 花岗岩</td><td>区域变质 + 深成侵入</td></tr>
 *   <tr><td>汇聚 · 海洋（俯冲带）</td><td>页岩 → 安山岩 → 玄武岩</td><td>海沟浊积 → 火山弧 → 洋壳</td></tr>
 *   <tr><td>离散 · 陆地（裂谷）</td><td>砂岩 → 页岩 → 石灰岩 → 玄武岩</td><td>裂谷沉积充填（底部见基性岩浆）</td></tr>
 *   <tr><td>离散 · 海洋（洋中脊）</td><td>玄武岩（无沉积盖层）</td><td>新生洋壳</td></tr>
 *   <tr><td>走滑</td><td>同"板块内部"</td><td>无垂向构造，不产生特征岩性</td></tr>
 * </table>
 *
 * <p><b>2026-12-25 V2 年龄补充</b>（{@code -Dgeogenesis.v2RockSequence} 默认开，仅 V2 模式）：
 * 陆壳仍按上表构造环境；非汇聚洋壳改为按 V2 年龄选序列——{@code age01 < V2_OCEAN_RIDGE_AGE_MAX}
 * （0.35）→ 洋脊玄武岩序列，否则 → 深海平原灰岩盖层+玄武岩；汇聚洋壳仍走俯冲序列。
 * 洋壳层厚随年龄 0.65×~1.35× 缩放，陆壳层厚不变。</p>
 *
 * <h3>出露层（rockLayer）</h3>
 * <p>由<b>低频噪声</b>决定（代表剥蚀深度）：剥蚀越深，出露越深部的岩层。
 * 同一构造单元内 {layer} 随空间变化 → 不同岩层交替出露，形成<b>地层感</b>。
 *
 * <h3>约束</h3>
 * <ul>
 *   <li><b>零依赖纯函数</b>（不 import Minecraft / Forge）</li>
 *   <li><b>确定性</b>：同 (seed,x,z) 恒得同结果</li>
 *   <li><b>廉价</b>：仅 1 次低频 value noise，纳秒级；且<b>复用</b>调用方已取得的
 *       {@link TectonicField.Sample}（不重复采样构造场）</li>
 * </ul>
 *
 * <p><b>Phase T4 范围</b>：建立数据层（岩性标签、供预览图层与后续地质系统消费）。
 *
 * <p><b>★ 2026-09-14 Phase T8(P3) 已完成"岩性 → 侵蚀耦合"</b>：
 * {@link #resistanceAt} 把 {@link RockType#resistance()} 暴露给侵蚀引擎
 * （经 {@code CellGenerator.rockResistanceAt} 注入 {@code ErosionEngine}），
 * 侵蚀量按抗蚀性调制 ⇒ <b>软岩成谷、硬岩成脊</b>。
 * 见 {@link #resistanceAt} 的 javadoc。
 */
public final class StratumField {

    /** 地层数（序列循环取用）。 */
    public static final int LAYER_COUNT = 4;

    /** 剥蚀深度噪声频率（1/wu）：低频 → 岩性成片，而非碎斑。 */
    private static final double DEPTH_FREQ = 1.0 / 900.0;
    private static final long DEPTH_SALT = 0x4C1D_7A3E_9B02_5F81L;

    // ===== 构造环境 → 地层序列（浅 → 深） =====
    /**
     * 克拉通/地盾（板块内部陆地）。
     *
     * <p>★ 2026-09-14 T9b 修订：原为 {@code 片麻岩 → 花岗岩 → 片岩}，但
     * <b>最浅层是片麻岩</b>（高级变质、深部专属性）⇒ 在 Y≥0 的浅部触发
     * 方块层的"MC 设定回退"（实测 142/282 列受影响 ⇒ 大片石头，岩层白做）。
     * 且地质上也反了：<b>克拉通地表常出露花岗岩</b>（如华南花岗岩体），
     * 片麻岩才是更深的结晶基底 ⇒ 正序为 {@code 花岗岩 → 片麻岩 → 片岩}。</p>
     */
    private static final RockType[] CRATON = {
            RockType.GRANITE, RockType.GNEISS, RockType.SCHIST };

    /**
     * 造山带（汇聚边界陆地）。
     *
     * <p>★ 2026-09-14 T9b 修订：原为 {@code 片岩 → 片麻岩 → 花岗岩}（最浅=片岩，
     * 同样触发浅部回退）。地质上造山带<b>核部常出露花岗岩</b>（深成岩体抬升），
     * 向外/向下变质程度递增 ⇒ 正序为 {@code 花岗岩 → 片岩 → 片麻岩}。</p>
     */
    private static final RockType[] OROGENIC = {
            RockType.GRANITE, RockType.SCHIST, RockType.GNEISS };

    /**
     * 裂谷（离散边界陆地）：沉积充填，底部见基性岩浆。
     *
     * <p>★ 2026-09-14 T9b 修订：原为 {@code 砂岩 → 页岩 → 石灰岩 → 玄武岩}，
     * 但石灰岩（→方解石，深部专属）在<b>第 3 层</b>，若该层落在 Y≥0 会触发回退。
     * 现把石灰岩下移到最深处之前（地质上灰岩也常见于较深的海相层位），
     * 使浅两层（砂岩/页岩 → 砂岩块/凝灰岩）都是"浅部成因岩"。</p>
     */
    private static final RockType[] RIFT = {
            RockType.SANDSTONE, RockType.SHALE, RockType.BASALT, RockType.LIMESTONE };

    // —— 海洋序列：真实海底 = 玄武岩基底 + 沉积盖层（盖层厚度随环境不同）——
    /** 深海平原：远洋软泥/灰岩覆盖在洋壳玄武岩之上。 */
    private static final RockType[] ABYSSAL = {
            RockType.LIMESTONE, RockType.BASALT };
    /** 洋中脊：新生洋壳，几乎无沉积盖层。 */
    private static final RockType[] RIDGE = {
            RockType.BASALT };
    /** 俯冲带（汇聚海洋）：海沟浊积 → 火山弧（安山岩）→ 洋壳。 */
    private static final RockType[] SUBDUCTION = {
            RockType.SHALE, RockType.ANDESITE, RockType.BASALT };

    private long seed;

    public StratumField(long seed) {
        this.seed = seed;
    }

    /** 换世界种子（地层深度分布随之改变）。 */
    public void setSeed(long worldSeed) {
        this.seed = worldSeed;
    }

    /**
     * 出露层号（0 = 地表/最新，{@code LAYER_COUNT-1} = 最深/最老）。
     * 由低频噪声决定，代表剥蚀深度。
     */
    public int layerAt(double wx, double wz) {
        double n = valueNoise(wx * DEPTH_FREQ, wz * DEPTH_FREQ, DEPTH_SALT);  // [-1,1]
        double t = n * 0.5 + 0.5;                                            // [0,1]
        int layer = (int) (t * LAYER_COUNT);
        return layer >= LAYER_COUNT ? LAYER_COUNT - 1 : Math.max(0, layer);
    }

    /**
     * 按构造环境与层号取岩性。
     *
     * @param s      构造采样（由 {@link TectonicField#sample} 提供；调用方通常已持有）
     * @param isLand 该点是否倾向陆地
     * @param layer  出露层号（{@link #layerAt}）
     * @return 岩性在 {@link RockType#ordinal()} 中的 id
     */
    public static int rockTypeId(TectonicField.Sample s, boolean isLand, int layer) {
        RockType[] seq = sequenceFor(s.btype(), isLand);
        return seq[Math.floorMod(layer, seq.length)].ordinal();
    }

    /**
     * V2 洋壳年龄上限（0..1，越小越年轻）：低于此值的非汇聚洋壳仍属新生洋脊玄武岩序列，
     * 达到后进入深海灰岩沉积盖层 + 玄武岩基底序列。陆壳序列不由洋壳年龄决定。
     */
    public static final double V2_OCEAN_RIDGE_AGE_MAX = 0.35;

    /**
     * V2 岩性：陆壳按构造环境（btype），洋壳非汇聚段按 V2 年龄选洋脊/深海平原序列。
     * 与 {@link #packSequenceV2} 共用同一 {@link #sequenceForV2}，保证出露岩性与打包序列一致。
     */
    public static int rockTypeIdV2(TectonicField.Sample s, boolean isLand, int layer, double age01) {
        RockType[] seq = sequenceForV2(s.btype(), isLand, age01);
        return seq[Math.floorMod(layer, seq.length)].ordinal();
    }

    /**
     * ★ 2026-09-14 Phase T8(P3)：<b>该点出露岩性的抗蚀性</b> ∈ [0,1]（越大越难蚀）。
     *
     * <h3>用途：软岩成谷、硬岩成脊（岩性 → 侵蚀耦合）</h3>
     * <p>P3 之前所有岩石"一样硬"（侵蚀引擎完全不感知岩性）。本方法把
     * {@link RockType#resistance()}（地质学硬度序）暴露给侵蚀引擎，
     * 使侵蚀量按抗蚀性调制：页岩(0.30) 比花岗岩(0.90) 易蚀 3 倍
     * ⇒ 同坡度下软岩区被下切成谷、硬岩区残留成脊（真实地貌的核心机制）。</p>
     *
     * <p><b>为何合并为单一标量</b>：调用方（{@code ErosionEngine} 预构建的硬度网格）
     * 只需要"这一个数字"，不必知道岩性枚举/地层序列 —— 保持侵蚀引擎不依赖地质细节。</p>
     *
     * @param s      构造采样（由调用方持有，复用避免重复采样）
     * @param isLand 该点是否倾向陆地
     * @param layer  出露层号（{@link #layerAt}）
     * @return 抗蚀性 ∈ [0,1]（{@link RockType#resistance()} 的值）
     */
    public static double resistanceAt(TectonicField.Sample s, boolean isLand, int layer) {
        return RockType.values()[rockTypeId(s, isLand, layer)].resistance();
    }

    /**
     * ★ 2026-09-14 Phase T9：<b>该列的地层序列</b>（{@link RockType#ordinal()}，浅 → 深）。
     *
     * <h3>用途：让岩性在游戏里【看得见】（垂直岩层）</h3>
     * <p>P3 之前岩性只是"地形形成机制的输入"（影响侵蚀抗性），玩家挖下去看到的
     * 仍全是 {@code STONE}。本方法把整条地层序列交给方块层（{@code GeoGenesisGenerator}），
     * 使其能按<b>深度</b>逐层取用 ⇒ 同一列从上到下依次是
     * {@code seq[layer], seq[layer+1], seq[layer+2] …}（序列循环）——
     * 即真实地质的<b>层序叠置</b>（老在下、新在上）。</p>
     *
     * <p><b>为何返回整条序列而非单一岩性</b>：{@link #rockTypeId} 只给"地表出露的那一种"，
     * 不足以表达垂直分层。方块层需要"往下是什么"，故必须给出完整序列
     * （深度 → 序列下标由方块层按层厚换算）。</p>
     *
     * <p><b>与侵蚀的关系</b>：侵蚀是<b>地表过程</b>，抗蚀性取最表层岩性
     * （{@code seq[layer]} = {@link #rockTypeId}）—— 与 {@link #resistanceAt} 一致。</p>
     *
     * @param s      构造采样
     * @param isLand 该点是否倾向陆地
     * @return 地层序列的 ordinal 数组（浅 → 深）；调用方按深度循环取用
     */
    public static byte[] sequenceIds(TectonicField.Sample s, boolean isLand) {
        RockType[] seq = sequenceFor(s.btype(), isLand);
        byte[] ids = new byte[seq.length];
        for (int i = 0; i < seq.length; i++) ids[i] = (byte) seq[i].ordinal();
        return ids;
    }

    /** 每层占用的位数（8 种岩性 → 3 bit；{@code RockType.values().length ≤ 8} 必须成立）。 */
    private static final int SEQ_BITS = 3;
    private static final int SEQ_MASK = (1 << SEQ_BITS) - 1;

    // ===== ★ 2026-09-14 Phase T9b：地层【厚度】可变（非固定）=====
    /**
     * 层厚噪声频率（1/wu）。
     *
     * <p>★ 用户反馈"现实里面的岩层不可能固定厚度的"。真实地层厚度随沉积环境
     * 剧烈变化（几十米到上千米）⇒ 必须<b>随空间变化</b>，且边界平滑
     * （地层界面是起伏曲面，不是锯齿断面）。</p>
     *
     * <p>取 1/650：地层单元的水平延伸尺度通常在数百 wu（与构造单元同量级），
     * 故厚度变化尺度取 650wu ⇒ 同一地层内可容纳数层，跨区域厚度显著不同。</p>
     */
    private static final double THICK_FREQ = 1.0 / 650.0;
    private static final long THICK_SALT = 0x7A31_C4E9_2B60_5D13L;

    /** 层厚级别 0~31 对应的块数范围（线性映射）。5 块薄夹层 ~ 42 块主岩体。 */
    public static final int THICK_MIN = 5, THICK_MAX = 42;

    /** 每层厚度级别占用的位数（5 bit → 0~31）。 */
    private static final int THK_BITS = 5;
    private static final int THK_MASK = (1 << THK_BITS) - 1;
    /** 厚度级别在打包 int 中的起始位（岩性占低 12 位 = 4 层 × 3 bit）。 */
    private static final int THK_SHIFT = LAYER_COUNT * SEQ_BITS;

    /**
     * 取第 {@code layerIdx} 层的<b>厚度级别</b>（0~31，噪声驱动 ⇒ 随空间变化）。
     *
     * <p>用 layerIdx 偏移使各层厚度<b>互不相关</b>（真实地层不会所有层同步增厚）。</p>
     */
    private int thicknessLevel(double wx, double wz, int layerIdx) {
        double n = valueNoise(wx * THICK_FREQ + layerIdx * 41.3,
                              wz * THICK_FREQ + layerIdx * 17.9, THICK_SALT);
        double t = n * 0.5 + 0.5;                       // [0,1]
        int lv = (int) Math.round(t * THK_MASK);
        return lv < 0 ? 0 : (lv > THK_MASK ? THK_MASK : lv);
    }

    // ===== ★ 2026-09-14 Phase T10/T10b：地层【倾斜/褶皱】偏移（水平层用）=====
    /**
     * 倾斜噪声的<b>多尺度</b>频率（1/wu）与幅度（块）。
     *
     * <p><b>为何必须多尺度（T10b 修复）</b>：T10 初版只用单一 1/1200 低频（±30 块）
     * ⇒ 在玩家视野（约 100 块）内该噪声仅变化约 2.5 块 ⇒ <b>局部看起来层界是
     * 一根绝对平直的直线</b>（用户实机反馈"你这个岩层没点轻微浮动吗？"，
     * 截图层界完全水平）。</p>
     *
     * <p>这与本项目反复出现的"单一低频噪声在大尺度上看似良好、局部仍成直线"
     * 是同一类问题。正解：按地形噪声的做法做<b>多倍频叠加</b> ——
     * 每个尺度都在层界上留下起伏，任何视野范围内都能看到波动：</p>
     * <ul>
     *   <li><b>区域倾斜</b> 1/1200 ±30 块 —— 大范围缓倾（褶皱趋势）</li>
     *   <li><b>局部起伏</b> 1/220 ±7 块 —— 中尺度褶皱（视野内可见）</li>
     *   <li><b>细节摆动</b> 1/55 ±2.5 块 —— 小尺度波状（消除平直感的关键）</li>
     * </ul>
     *
     * <p>各层用不同 salt ⇒ 互不相关（真实：不同尺度的构造变形独立叠加）。</p>
     */
    private static final double[] TILT_FREQ = {1.0 / 1200.0, 1.0 / 220.0, 1.0 / 55.0};
    private static final double[] TILT_AMP = {30.0, 7.0, 2.5};
    private static final long TILT_SALT = 0x5F3A_9C21_7E44_B1D6L;

    /**
     * 该点地层的<b>垂直偏移</b>（块）：多尺度叠加，模拟区域倾斜 + 褶皱 + 局部摆动。
     *
     * <p>与层厚噪声独立（不同 salt）⇒ 倾斜与厚度变化不相关（真实：褶皱幅度和
     * 沉积厚度是两回事）。</p>
     *
     * <p>注意：{@code valueNoise} 是 smootherstep 双线性插值 ⇒ C¹ 连续，
     * 叠加后<b>不会产生折角/台阶</b>（层界是平滑起伏曲面）。</p>
     */
    public double tiltAt(double wx, double wz) {
        double t = 0.0;
        for (int i = 0; i < TILT_FREQ.length; i++) {
            t += valueNoise(wx * TILT_FREQ[i], wz * TILT_FREQ[i], TILT_SALT + i * 0x9E37L) * TILT_AMP[i];
        }
        return t;
    }

    /** 厚度级别 → 块数。 */
    public static int thicknessOf(int level) {
        int lv = level < 0 ? 0 : (level > THK_MASK ? THK_MASK : level);
        return THICK_MIN + (int) Math.round(lv * (THICK_MAX - THICK_MIN) / (double) THK_MASK);
    }

    /**
     * ★ 2026-09-14 Phase T9b：打包【地层序列 + 各层厚度】进一个 {@code int}（零分配）。
     *
     * <p>位布局（共 32 bit）：</p>
     * <pre>
     *   bit 0..11  ：4 层岩性 ordinal（各 3 bit，浅 → 深）
     *   bit 12..31 ：4 层厚度级别（各 5 bit，浅 → 深）
     * </pre>
     *
     * @param wx/wz 世界坐标（厚度随空间变化）
     */
    public int packSequence(TectonicField.Sample s, boolean isLand, double wx, double wz) {
        return packSequenceWith(isLand, wx, wz, sequenceFor(s.btype(), isLand), 1.0);
    }

    /**
     * V2 地层打包：序列与 {@link #rockTypeIdV2} 同源；洋壳层厚随年龄（厚度来源）连续缩放
     * （年轻 0.65×、老洋壳 1.35×，仍在 0..31 级内），陆壳层厚因子恒 1（与旧打包逐位一致）。
     */
    public int packSequenceV2(TectonicField.Sample s, boolean isLand, double wx, double wz, double age01) {
        double thicknessScale = isLand ? 1.0 : 0.65 + 0.70 * clamp01Local(age01);
        return packSequenceWith(isLand, wx, wz, sequenceForV2(s.btype(), isLand, age01), thicknessScale);
    }

    private int packSequenceWith(boolean isLand, double wx, double wz,
                                 RockType[] seq, double thicknessScale) {
        int packed = 0;
        // ★ 必须【循环填充到 LAYER_COUNT】—— 序列长度不一（洋中脊仅 1 项、克拉通 3 项、
        //   裂谷 4 项）。若只写实际长度，{@link #seqAt} 按 LAYER_COUNT 取模会读到未写入的
        //   零位 ⇒ 第 2~3 层恒为 ordinal 0（片麻岩），产生错误岩层。
        for (int i = 0; i < LAYER_COUNT; i++) {
            packed |= (seq[i % seq.length].ordinal() & SEQ_MASK) << (i * SEQ_BITS);
            int lv = (int) Math.round(thicknessLevel(wx, wz, i) * thicknessScale);
            if (lv < 0) lv = 0;
            else if (lv > THK_MASK) lv = THK_MASK;
            packed |= (lv & THK_MASK) << (THK_SHIFT + i * THK_BITS);
        }
        return packed;
    }

    /** 从打包序列取第 {@code index} 层的<b>厚度级别</b>（自动按 LAYER_COUNT 循环）。 */
    public static int thickLevelAt(int packed, int index) {
        int i = Math.floorMod(index, LAYER_COUNT);
        return (packed >>> (THK_SHIFT + i * THK_BITS)) & THK_MASK;
    }

    /** 从打包序列取第 {@code index} 层岩性 ordinal（自动按序列长度循环）。 */
    public static int seqAt(int packed, int index) {
        int i = Math.floorMod(index, LAYER_COUNT);
        return (packed >>> (i * SEQ_BITS)) & SEQ_MASK;
    }

    private static RockType[] sequenceForV2(int btype, boolean isLand, double age01) {
        if (isLand) return sequenceFor(btype, true);
        if (btype == TectonicField.CONVERGENT) return SUBDUCTION;
        return age01 < V2_OCEAN_RIDGE_AGE_MAX ? RIDGE : ABYSSAL;
    }

    private static double clamp01Local(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }

    /** 按构造环境选地层序列。走滑/内部归入"板块内部"。 */
    private static RockType[] sequenceFor(int btype, boolean isLand) {
        return switch (btype) {
            // 汇聚：陆地→造山带（区域变质）；海洋→俯冲带（海沟沉积+火山弧+洋壳）
            case TectonicField.CONVERGENT -> isLand ? OROGENIC : SUBDUCTION;
            // 离散：陆地→裂谷沉积充填；海洋→洋中脊（新生洋壳，无沉积盖层）
            case TectonicField.DIVERGENT -> isLand ? RIFT : RIDGE;
            // 内部与走滑（走滑无垂向构造，不产生特征岩性 → 按内部处理）：
            //   陆地→克拉通结晶基底；海洋→深海平原（远洋沉积盖层 + 洋壳）
            default -> isLand ? CRATON : ABYSSAL;
        };
    }

    // ===================== 零依赖极简 value noise =====================

    private double valueNoise(double x, double z, long salt) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double sx = fx * fx * (3.0 - 2.0 * fx);
        double sz = fz * fz * (3.0 - 2.0 * fz);
        double v00 = cell(ix, iz, salt),     v10 = cell(ix + 1, iz, salt);
        double v01 = cell(ix, iz + 1, salt), v11 = cell(ix + 1, iz + 1, salt);
        double a = v00 + (v10 - v00) * sx;
        double b = v01 + (v11 - v01) * sx;
        return a + (b - a) * sz;
    }

    private double cell(int ix, int iz, long salt) {
        long h = (long) ix * 374761393L + (long) iz * 668265263L + salt + seed * 0x9E3779B9L;
        h = (h ^ (h >>> 16)) * 1274126177L;
        h ^= (h >>> 16);
        return ((h & 0xFFFFFFL) / (double) 0x1000000L) * 2.0 - 1.0;
    }
}
