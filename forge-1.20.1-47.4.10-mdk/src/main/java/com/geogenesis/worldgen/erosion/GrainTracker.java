package com.geogenesis.worldgen.erosion;

/**
 * W1-B：液滴载荷的粒度账本（纯 Java；只记账，不改高度）。
 *
 * <p>水蚀把地表搬走、又在别处放下。{@link ErosionEngine} 只记一个总质量 {@code sed}，
 * 不知道搬的是什么。本类给每个液滴配一份「按粒度分开的载荷」，给每格配一份
 * 「按粒度分开的松散层」，于是水蚀之后的表层是<b>分选过</b>的：</p>
 * <ul>
 *   <li><b>起动分选</b>：侵蚀按「厚度 × 起动性」取料 —— 砂/粉砂先走，砾石和黏土滞后，
 *       被剥蚀的坡面剩下砾石滞留面，剥穿了就露基岩。</li>
 *   <li><b>沿程磨损</b>：搬运中砾石→砂、砂→粉砂/黏土。参考 SoilMachine
 *       {@code particle/water.h:83-84} 的侵蚀链（{@code EROSIONRATE} 超过局地水流频度就
 *       {@code ERODES} 成下一级）；这里改成每步一个连续比例。</li>
 *   <li><b>沉降分选</b>：沿程沉积按「载荷 × 沉降性」落，粗的先落、细的走得远
 *       （geotransport {@code path.cu} 的 {@code att *= exp(-decay·dt)}：细粒衰减慢）。
 *       终止落回不分选，整片 footprint 同一配比。</li>
 *   <li><b>溶质</b>：基岩被蚀掉的部分里，可溶份额记为溶质随水输出，不变成碎屑
 *       （石灰岩暖湿区最多）。只记去向。</li>
 * </ul>
 *
 * <p><b>高度不归本类管</b>：搬走多少、放下多少仍由原液滴公式决定，本类只决定
 * 「哪一层被搬走、落下的是什么」。引擎在本类为 {@code null} 时不调用，产出逐位不变。</p>
 *
 * <p>单位：厚度都是 e（与引擎的高度缓冲同量纲）。调用顺序约定：
 * {@code setCell}（每格一次）→ {@code attach}（每轮一次）→ 每个液滴
 * {@code beginDrop} … {@code tick / exchange / transfer} … {@code settle / export}。</p>
 */
public final class GrainTracker {
    public static final int GRAVEL = 0, SAND = 1, SILT = 2, CLAY = 3, CLASSES = 4;
    /** 起动性：砾石要更大的拖曳力，黏土有黏性。 */
    static final float[] MOBILITY = {0.30f, 1.00f, 1.45f, 0.55f};
    /** 沉降性：粗的先从载荷里落下来。 */
    static final float[] SETTLING = {2.20f, 1.00f, 0.45f, 0.18f};
    /** 每步磨损比例：砾石→砂；砂→粉砂(3/4)+黏土(1/4)。 */
    static final float ABRASION_GRAVEL = 0.015f, ABRASION_SAND = 0.010f;
    /** 基岩溶蚀份额 = 该值 × 格上的溶质潜力（0..1）。 */
    static final double DISSOLUTION = 0.35;
    /** 松散层低于它就算剥穿（整格清零，不留永远取不完的尾数）。 */
    static final float MIN_LOOSE = 1e-7f;
    /** 沉积按液滴已走步数分箱（诊断：验证「越远越细」）。 */
    public static final int BINS = 6;
    public static final int[] BIN_EDGE = {5, 10, 15, 20, 30, Integer.MAX_VALUE};

    private final int cells;
    /** 基岩新鲜碎屑的粒度表：下标 = 岩性号 → {砾, 砂, 粉砂, 黏土}。 */
    private final double[][] fresh;
    /** 逐格松散层厚度（e），按格交错存 4 个粒度：{@code [cell*4 + grain]}。 */
    private final float[] loose;
    private final float[] solute;
    private final int[] rock;
    /** attach 时的逐格松散层厚度（e）：对账时的期初值。 */
    private final float[] initial;

    private double lGravel, lSand, lSilt, lClay;
    private int step;
    /** 当前步号对应的沉积分箱（步内不变；tick/beginDrop 时更新一次）。 */
    private int stepBin;

    double removedLoose, removedBedrock, dissolved, deposited, settled, exported, cascaded;
    final double[][] depositByStep = new double[BINS][CLASSES];

    public GrainTracker(int cells, double[][] freshGrains) {
        if (cells < 1) throw new IllegalArgumentException("cells");
        this.cells = cells;
        this.fresh = java.util.Objects.requireNonNull(freshGrains);
        loose = new float[cells * CLASSES];
        solute = new float[cells];
        rock = new int[cells];
        initial = new float[cells];
    }

    /**
     * 每格的来源配比（attach 之前调用）：基岩岩性、溶质潜力、风化层的粒度份额。
     * 份额按「单位厚度」存，真正的厚度在 {@link #attach} 里乘上去。
     */
    public void setCell(int cell, int rockId, double solutePotential,
                        double gravel, double sand, double silt, double clay) {
        if (cell < 0 || cell >= cells) throw new IndexOutOfBoundsException("cell " + cell);
        rock[cell] = rockId;
        solute[cell] = (float) solutePotential;
        int b = cell * CLASSES;
        loose[b + GRAVEL] = (float) gravel;
        loose[b + SAND] = (float) sand;
        loose[b + SILT] = (float) silt;
        loose[b + CLAY] = (float) clay;
    }

    /** 乘上每格的松散层厚度（引擎按 16wu 节点插值出的那份 regolith，e）。 */
    void attach(float[] thickness) {
        System.arraycopy(thickness, 0, initial, 0, cells);
        for (int i = 0; i < cells; i++) {
            float t = thickness[i];
            int b = i * CLASSES;
            for (int g = 0; g < CLASSES; g++) loose[b + g] *= t;
        }
    }

    // ===== 液滴生命周期 =====

    void beginDrop() {
        lGravel = 0.0; lSand = 0.0; lSilt = 0.0; lClay = 0.0;
        step = 0;
        stepBin = 0;
    }

    /** 液滴走了一步：计步 + 沿程磨损。 */
    void tick() {
        step++;
        stepBin = bin(step);
        double toSand = lGravel * ABRASION_GRAVEL;
        lGravel -= toSand;
        lSand += toSand;
        double toFine = lSand * ABRASION_SAND;
        lSand -= toFine;
        lSilt += toFine * 0.75;
        lClay += toFine * 0.25;
    }

    /**
     * 笔刷的一格：{@code signed > 0} 侵蚀（地面 → 载荷），{@code < 0} 沉积（载荷 → 地面）。
     * 沉积按沉降性分选；载荷不够时只落已有的。
     */
    void exchange(int cell, float signed) {
        if (signed > 0f) erode(cell, signed);
        else if (signed < 0f) deposit(cell, -signed, false);
    }

    private void erode(int cell, float amount) {
        int b = cell * CLASSES;
        float g0 = loose[b + GRAVEL], g1 = loose[b + SAND];
        float g2 = loose[b + SILT], g3 = loose[b + CLAY];
        float total = g0 + g1 + g2 + g3;
        float fromLoose = Math.min(amount, total);
        if (total - fromLoose < MIN_LOOSE) fromLoose = total;
        double l0 = lGravel, l1 = lSand, l2 = lSilt, l3 = lClay;
        if (fromLoose > 0f) {
            double w0 = g0 * 0.30f, w1 = g1 * 1.00f;
            double w2 = g2 * 1.45f, w3 = g3 * 0.55f;
            double sum = w0 + w1 + w2 + w3;
            if (sum <= 0.0) { w0 = g0; w1 = g1; w2 = g2; w3 = g3; sum = total; }
            double t0 = Math.min(g0, fromLoose * w0 / sum);
            double t1 = Math.min(g1, fromLoose * w1 / sum);
            double t2 = Math.min(g2, fromLoose * w2 / sum);
            double t3 = Math.min(g3, fromLoose * w3 / sum);
            loose[b + GRAVEL] = (float) (g0 - t0);
            loose[b + SAND] = (float) (g1 - t1);
            loose[b + SILT] = (float) (g2 - t2);
            loose[b + CLAY] = (float) (g3 - t3);
            l0 += t0; l1 += t1; l2 += t2; l3 += t3;
            removedLoose += t0 + t1 + t2 + t3;
        }
        float fromBedrock = amount - fromLoose;
        if (fromBedrock > 0f) {
            double[] f = fresh[Math.max(0, Math.min(fresh.length - 1, rock[cell]))];
            double dissolve = Math.min(1.0, DISSOLUTION * Math.max(0.0, solute[cell]));
            double clastic = fromBedrock * (1.0 - dissolve);
            l0 += clastic * f[0]; l1 += clastic * f[1];
            l2 += clastic * f[2]; l3 += clastic * f[3];
            removedBedrock += clastic;
            dissolved += fromBedrock * dissolve;
        }
        lGravel = l0; lSand = l1; lSilt = l2; lClay = l3;
    }

    /** 沿程沉积（分选）或终止落回（不分选）。返回实际落下的量。 */
    void deposit(int cell, double amount, boolean bulk) {
        double l0 = lGravel, l1 = lSand, l2 = lSilt, l3 = lClay;
        double have = l0 + l1 + l2 + l3;
        if (have <= 0.0) return;
        double put = Math.min(amount, have);
        double w0, w1, w2, w3;
        if (bulk) {
            w0 = l0; w1 = l1; w2 = l2; w3 = l3;
        } else {
            w0 = l0 * 2.20f; w1 = l1 * 1.00f;
            w2 = l2 * 0.45f; w3 = l3 * 0.18f;
        }
        double sum = w0 + w1 + w2 + w3;
        if (sum <= 0.0) return;
        double d0 = Math.min(l0, put * w0 / sum);
        double d1 = Math.min(l1, put * w1 / sum);
        double d2 = Math.min(l2, put * w2 / sum);
        double d3 = Math.min(l3, put * w3 / sum);
        int b = cell * CLASSES;
        loose[b + GRAVEL] += (float) d0;
        loose[b + SAND] += (float) d1;
        loose[b + SILT] += (float) d2;
        loose[b + CLAY] += (float) d3;
        lGravel = l0 - d0; lSand = l1 - d1; lSilt = l2 - d2; lClay = l3 - d3;
        double[] bin = depositByStep[stepBin];
        bin[0] += d0; bin[1] += d1; bin[2] += d2; bin[3] += d3;
        if (bulk) settled += d0 + d1 + d2 + d3;
        else deposited += d0 + d1 + d2 + d3;
    }

    /** 终止落回（整片 footprint 同一配比）。 */
    void settle(int cell, float amount) { deposit(cell, amount, true); }

    /** 局部级联：高格的表层整体滑到低格，配比不变。 */
    void transfer(int from, int to, float amount) {
        int bf = from * CLASSES, bt = to * CLASSES;
        float total = loose[bf] + loose[bf + 1] + loose[bf + 2] + loose[bf + 3];
        if (total < MIN_LOOSE) return;
        double take = Math.min(amount, total);
        double f = take / total;
        for (int g = 0; g < CLASSES; g++) {
            double d = loose[bf + g] * f;
            loose[bf + g] -= (float) d;
            loose[bt + g] += (float) d;
        }
        cascaded += take;
    }

    /** 液滴出界/被丢弃：载荷离开本 tile，记为输出。 */
    void export() {
        double have = lGravel + lSand + lSilt + lClay;
        if (have > 0.0) exported += have;
        lGravel = 0.0; lSand = 0.0; lSilt = 0.0; lClay = 0.0;
    }

    // ===== 读数 =====

    double load(int grain) {
        return switch (grain) { case GRAVEL -> lGravel; case SAND -> lSand;
            case SILT -> lSilt; case CLAY -> lClay; default -> 0.0; };
    }
    double loadTotal() { return lGravel + lSand + lSilt + lClay; }
    public float loose(int cell, int grain) { return loose[cell * CLASSES + grain]; }
    public float looseTotal(int cell) {
        int b = cell * CLASSES;
        return loose[b] + loose[b + 1] + loose[b + 2] + loose[b + 3];
    }

    /**
     * 逐类总账（e）：{期初松散层, 期末松散层, 基岩碎屑, 溶解, 沿程沉积, 落回, 级联, 输出}。
     * 守恒：期初 + 基岩碎屑 = 期末 + 沿程沉积 + 落回 + 输出（级联只在格间搬，两边抵消）。
     */
    public double[] totals() {
        double start = 0, now = 0;
        for (int i = 0; i < cells; i++) {
            start += initial[i];
            now += looseTotal(i);
        }
        return new double[]{start, now, removedBedrock, dissolved, deposited, settled, cascaded, exported};
    }

    /** 沉积按液滴步数分箱的拷贝（诊断用）。 */
    public double[][] depositByStep() {
        double[][] out = new double[BINS][];
        for (int b = 0; b < BINS; b++) out[b] = depositByStep[b].clone();
        return out;
    }

    private static int bin(int s) {
        for (int b = 0; b < BINS; b++) if (s <= BIN_EDGE[b]) return b;
        return BINS - 1;
    }
}
