package com.geogenesis.worldgen.terrain.v2;

import java.util.function.DoubleBinaryOperator;

/**
 * 陆地高度分位重映射（2026-12-03）：把原始海拔按<b>排名分位</b>映射到固定高度表。
 *
 * <h2>为什么需要它</h2>
 * <p>参考项目（planet-simulation {@code planet.js.txt:365-380}）在算完基底与构造抬升之后，
 * 会把<b>陆地</b>高度按排名分位映射到固定表
 * {@code {0:0, 0.1:40, 0.25:150, 0.5:420, 0.75:950, 0.9:1800, 0.97:3000, 0.995:4500}} 米。
 * <b>参考图里的大片白色雪山来自这一步</b> —— 它把最高的 0.5% 拉进雪线，
 * 而不是靠无上限地叠加板块抬升。</p>
 *
 * <p>没有这一步时，原始抬升会直接落地：V2 实测点函数最高约 9962 米，
 * 于是半个大陆都越过雪线变成白色雪原。这不是参数问题，是<b>漏了一层</b>。</p>
 *
 * <h2>无限世界怎么容纳</h2>
 * <p>参考在有限图上直接算全图分位。我们按项目既有口径（{@code 参考/README.md}
 * 「运行期不得依赖任何全局统计量」）改成：<b>在固定标定窗口上算一次</b>，
 * 之后固化成一张<b>按绝对高度索引</b>的单调表，运行期只做逐点查表。
 * 因为表是按绝对高度索引的，任何位置同一个高度都映射到同一个结果 ——
 * 这正是 tile 管线能跨 tile 无缝的原因（实测早期版本每 tile 各算分位会在边界出断层）。</p>
 *
 * <h2>为什么要按"采样函数"标定，而不是硬编码一张表</h2>
 * <p>tile 管线标定的是含细节噪声的最终高度，生产接入标定的是不含细节噪声的
 * {@code baseHeightMetres}。两者分布不同，必须各自标定。这里把"采样函数"作为参数传入，
 * 两处共用同一套算法，避免复制两份直方图逻辑。</p>
 *
 * <h2>空档插值</h2>
 * <p>直方图可能有空桶（某段高度没有样本）。若直接把空桶映射成 0，
 * 整段高度会被压平 —— 表现为整块同色。这里先给有样本的桶定映射值，
 * 再对空档区间做线性插值，保证映射表严格单调（除非输入高度域本来就是平的）。</p>
 */
public final class V2LandHeightRemap {

    /** 参考的高度分位表：{分位, 目标米数}。这是参考项目自己的观感标定，非我方裁定。 */
    private static final double[][] PERCENTILE_TABLE = {
            {0.0, 0}, {0.1, 40}, {0.25, 150}, {0.5, 420},
            {0.75, 950}, {0.9, 1800}, {0.97, 3000}, {0.995, 4500}
    };

    /** 直方图分箱宽度（米）。1400 箱 × 10 米 = 覆盖到 14000 米。 */
    private static final double BIN_METRES = 10.0;
    private static final int BINS = 1400;

    /** 标定窗口（格）。与 V2InfiniteCrustField.computeShift() 同口径，保持标定一致。 */
    private static final double CALIBRATION_SPAN_X = 16_000.0;
    private static final double CALIBRATION_SPAN_Z = 8_000.0;
    private static final int CALIBRATION_GRID_X = 128;
    private static final int CALIBRATION_GRID_Z = 64;

    /** 按绝对高度索引的单调映射表；{@code table[k]} 是高度 {@code k×10 米} 的目标米数。 */
    private final double[] table;

    /**
     * 用给定采样函数标定一次。
     *
     * @param sampler 高度采样函数 {@code (xBlocks, zBlocks) -> 米}；
     *                只采正高度（陆地），海侧不参与分位
     */
    public V2LandHeightRemap(DoubleBinaryOperator sampler) {
        this.table = calibrate(sampler);
    }

    /**
     * 对单个高度应用映射。
     *
     * @param metres 原始高度（米）
     * @return 映射后的高度；非正值（水面及以下）原样返回，绝不把水抬成陆
     */
    public double apply(double metres) {
        if (!(metres > 0.0)) return metres;
        double f = Math.min(BINS, metres / BIN_METRES);
        int k = Math.min(BINS - 1, (int) f);
        double t = f - k;
        double mapped = table[k] + (table[k + 1] - table[k]) * t;
        return Math.max(0.5, mapped);
    }

    private static double[] calibrate(DoubleBinaryOperator sampler) {
        double[] histogram = new double[BINS];
        double total = 0.0;
        for (int j = 0; j < CALIBRATION_GRID_Z; j++) {
            double z = (j + 0.5) / CALIBRATION_GRID_Z * CALIBRATION_SPAN_Z
                    - CALIBRATION_SPAN_Z * 0.5;
            for (int i = 0; i < CALIBRATION_GRID_X; i++) {
                double x = (i + 0.5) / CALIBRATION_GRID_X * CALIBRATION_SPAN_X
                        - CALIBRATION_SPAN_X * 0.5;
                double h = sampler.applyAsDouble(x, z);
                if (h <= 0.0) continue;
                int k = Math.min(BINS - 1, (int) (h / BIN_METRES));
                histogram[k] += 1.0;
                total += 1.0;
            }
        }
        double[] map = new double[BINS + 1];
        if (total <= 0.0) {
            // 标定窗口里全是水：退化为恒等映射（不改变高度）。
            for (int k = 0; k <= BINS; k++) map[k] = k * BIN_METRES;
            return map;
        }
        // 第一遍：给每个有样本的桶按累计分位查表。
        double[] mapped = new double[BINS + 1];
        boolean[] populated = new boolean[BINS + 1];
        double acc = 0.0;
        for (int k = 0; k <= BINS; k++) {
            double p = Math.min(1.0, acc / total);
            mapped[k] = lookupPercentile(p);
            populated[k] = k < BINS && histogram[k] > 0.0;
            if (k < BINS) acc += histogram[k];
        }
        // 第二遍：空档区间在相邻已知桶之间线性插值，避免整段压平。
        int k = 0;
        while (k <= BINS) {
            if (populated[k]) {
                map[k] = mapped[k];
                k++;
                continue;
            }
            int start = k;
            while (k <= BINS && !populated[k]) k++;
            int end = k;
            double lo = start > 0 ? mapped[start - 1] : mapped[0];
            double hi = end <= BINS ? mapped[end] : mapped[BINS];
            int span = end - start;
            for (int i = start; i < end; i++) {
                double t = span <= 0 ? 1.0 : (i - start + 1.0) / (span + 1.0);
                map[i] = lo + (hi - lo) * t;
            }
        }
        // 兜底：保证单调（样本尖峰可能让表出现倒挂）。
        for (int i = 1; i <= BINS; i++) {
            if (map[i] < map[i - 1]) map[i] = map[i - 1];
        }
        return map;
    }

    /** 在参考分位表上线性插值，返回分位 {@code p} 对应的目标米数。 */
    private static double lookupPercentile(double p) {
        int j = 1;
        while (j < PERCENTILE_TABLE.length - 1 && PERCENTILE_TABLE[j][0] < p) j++;
        double p0 = PERCENTILE_TABLE[j - 1][0];
        double v0 = PERCENTILE_TABLE[j - 1][1];
        double p1 = PERCENTILE_TABLE[j][0];
        double v1 = PERCENTILE_TABLE[j][1];
        return v0 + (v1 - v0) * (p1 > p0 ? (p - p0) / (p1 - p0) : 0.0);
    }
}