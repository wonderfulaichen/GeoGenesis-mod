package com.geogenesis.worldgen.terrain.morph;

/**
 * V2「动态高度范围」：整体层的连续构造环境 → 局部形态（Morph）可用的起伏增益。
 * （2026-12-05，方案第 4 步；用户口径：整体层给范围，起伏由地形类型负责。）
 *
 * <h2>它解决什么</h2>
 * <p>此前 V2 把构造带高度加进基底（造山 +0.17e / 裂谷 −0.025e），然后又用
 * {@code budget = 0.95 − eBase} 压缩 Morph 起伏 ⇒ <b>带越强、Morph 的山反而越矮</b>，
 * 两层起伏互相挤压（1702db45 实测带内 Morph 余量被压到 0.20，山带变平坦白台地）。</p>
 *
 * <h2>做法：输出侧一次保序映射</h2>
 * <pre>
 *   landLocal = gate × [ gain × relief × MORPH_LOCAL_SCALE × budget
 *                      + min(gain, VOLCANO_GAIN_MAX) × volcanoEdifice ]
 *   gain      = 1 + GAIN_OROGEN·orogen + GAIN_COLLISION·collision − GAIN_RIFT·rift
 *   budget    = LAND_E_CAP − 基面（<b>不含</b>构造带区域抬升）
 * </pre>
 * <ul>
 *   <li>gain 只是一个<b>正的乘数</b> ⇒ 山脊仍是山脊、谷地仍是谷地（严格保序）；
 *       Morph 配方、台地覆盖、±120 权重带全部原样保留，只在输出侧换一把尺子；</li>
 *   <li>带内 gain 变大 = 该处各类型「可用的高度范围」整体抬升：
 *       同一份山地配方在带内能长得更高，板内则被限制在较低范围；</li>
 *   <li>火山与类型起伏乘同一个 gain（放大封顶 {@link #VOLCANO_GAIN_MAX}），
 *       并受同一个岸线门控 ⇒ 火山在有效范围之内，不再是预算之外的裸加项，
 *       也不会在带内长成失控尖塔；</li>
 *   <li>板内（orogen=collision=rift=0）gain = 1 ⇒ 与接入前同式（唯一差别是预算
 *       不再扣构造带高度 —— 那正是本次要消除的挤压）。</li>
 * </ul>
 *
 * <h2>标定（`MorphEntryRangeProbe` 实测 h 值域）</h2>
 * <p>{@code h} = 条目输出（不含 GROUND/SPAN 外壳）；板内起伏 = h×1.5×0.55×budget，
 * （下表按 2026-12-05 的 gain 2.6 标定；2026-12-06 已降到 1.6，造山带核心列的起伏部分
 * 按比例缩小，板内列不变。留表作 h 值域档案。）下表的「格」以<b>默认参数</b>（peakFraction 0.92，
 * 236.44 格/e）为例；用户配置若改了峰高比例，按比例缩放（增益是比例，不受影响）：</p>
 * <table border="1">
 *   <caption>相对基底的起伏</caption>
 *   <tr><th>配方</th><th>h 中位</th><th>h P99</th><th>板内 Y</th><th>造山带核心 Y</th></tr>
 *   <tr><td>平原</td><td>0.038</td><td>0.079</td><td>96 / 103</td><td>146 / 164</td></tr>
 *   <tr><td>丘陵</td><td>0.195</td><td>0.345</td><td>122 / 146</td><td>213 / 277</td></tr>
 *   <tr><td>山地</td><td>0.239</td><td>0.49</td><td>129 / 170</td><td>232 / 331</td></tr>
 * </table>
 * <p>带基底 +0.17e（≈40 格）已含在上表；台地覆盖极值（gain 2.6 档）约 Y≈395，
 * 降增益后同步下降。板内山地与谷地只差二三十格 ⇒ 山脉只在造山带里长大；
 * 峰顶由 HeightCurve 渐近收束，永不触顶。</p>
 */
final class V2LandEnvelope {

    /** 造山带核心：起伏范围放大 60%（gain 1.6）—— 2026-12-06 由 160%/2.6 下调。 */
    static final double GAIN_OROGEN = 0.60;
    /** 陆陆碰撞带：额外放大 25%（厚地壳 ⇒ 高原/高山）。 */
    static final double GAIN_COLLISION = 0.25;
    /** 裂谷核心：起伏范围压缩 50%（gain 0.5）—— 谷底更平、山地被压低。 */
    static final double GAIN_RIFT = 0.50;
    /** 火山山体的放大上限：保持用户验收过的火山尺度（57 格），不随带内增益失控。 */
    static final double VOLCANO_GAIN_MAX = 1.50;
    /** 增益下界（防极端叠加把起伏压没；裂谷最强时 0.35 远高于此）。 */
    static final double MIN_GAIN = 0.25;

    private V2LandEnvelope() {
    }

    /**
     * 该点的起伏增益（≥ {@link #MIN_GAIN}，正常范围 0.35 … 2.75）。
     *
     * @param layout 整体层连续构造布局（0..1；{@link BaseTerrainProvider.Layout#NONE} ⇒ 1.0）
     */
    static double reliefGain(BaseTerrainProvider.Layout layout) {
        double gain = 1.0 + GAIN_OROGEN * layout.orogen()
                + GAIN_COLLISION * layout.collision()
                - GAIN_RIFT * layout.rift();
        return gain < MIN_GAIN ? MIN_GAIN : gain;
    }

    /** 火山山体用的增益（封顶 {@link #VOLCANO_GAIN_MAX}）。 */
    static double volcanoGain(double reliefGain) {
        return Math.min(reliefGain, VOLCANO_GAIN_MAX);
    }
}