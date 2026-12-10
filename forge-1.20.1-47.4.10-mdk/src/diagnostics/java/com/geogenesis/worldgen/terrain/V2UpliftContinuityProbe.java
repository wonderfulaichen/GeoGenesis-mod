package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 整体层连续性探针：基面是否<b>处处连续、非分片</b>。
 *
 * <p>⚠ 类名是历史遗留：Stage 2 时它守护的是 uplift 响应层；
 * 2026-12-03 起构造抬升已从整体层移除（山归地形类型），目标改为
 * {@code baseHeightMetres}，判据（活跃区梯度非零、非分片常数）保持不变。</p>
 *
 * <h2>判据（来自项目里已回归三次的铁证方法）</h2>
 * <p>{@code AGENTS.md}「地质系统硬约束」第 3 条记录：<b>最近邻配对</b>定义的地形场在配对
 * 切换处沿直线网阶跃，表现为<b>分片常数场</b>；实测这种场的 {@code P50|∇|} ≈ 0
 * （曾测得 {@code 7.9e-17}），而连续场的 {@code P50|∇|} 与 {@code P99.9|∇|} 同阶。</p>
 *
 * <h2>★ 2026-12-03 判据修正：只在<b>响应区内</b>统计</h2>
 * <p>第一版直接用全窗口 {@code |∇u|} 统计，得到 {@code P50 = 0}。这不是分片——uplift 是
 * <b>稀疏带响应</b>：只沿板块边界有值（reach 之外恒为 0）。全窗口中约 80% 的点落在
 * "无边界"区，梯度天然为 0，把 P50 拉到 0，判据无效。</p>
 *
 * <p>修正后的判据只在<b>响应活跃区</b>（{@code |u| > ACTIVE_EPS} 的点的邻域）统计梯度。
 * 分片场的特征是：活跃区内部<b>大片</b>梯度为 0（配对不变 ⇒ 分片常数），只有配对切换线
 * 上出现孤立尖峰；连续场的活跃区内部应当<b>处处</b>有梯度。</p>
 *
 * <p>因此新增关键指标：<b>活跃区内梯度为零的比例</b>
 * （{@code zeroGradFrac}）。分片场该值高（片内平坦），连续场该值接近 0。</p>
 *
 * <h2>PASS 判据</h2>
 * <ul>
 *   <li>{@code activeP50|∇| > 1e-4} —— 活跃区内部梯度显著非零；</li>
 *   <li>{@code zeroGradFrac < 0.20} —— 活跃区内 &lt;20% 的点梯度为零（不是分片常数）；</li>
 *   <li>非零 uplift 占比 {@code > 5%} —— 响应层确实在工作，不是死场。</li>
 * </ul>
 * <p>任一不满足 ⇒ {@code System.exit(1)}。</p>
 *
 * <p>用法：{@code gradlew runV2UpliftContinuityProbe}</p>
 */
public final class V2UpliftContinuityProbe {
    private static final long SEED = 12_345L;
    private static final double HORIZONTAL_SCALE = 2.0;
    private static final double SPACING = 3_600.0;

    /** 采样窗口（块）。取一个覆盖多条板块边界的区域。 */
    private static final double WIN_X0 = -3_000.0;
    private static final double WIN_Z0 = -3_000.0;
    private static final double WIN_SIZE = 6_000.0;
    private static final int STEPS = 300;
    private static final double STEP = WIN_SIZE / STEPS;
    /** 判定"该点有响应"的幅值阈值（米）。低于它视为边界 reach 之外。 */
    private static final double ACTIVE_EPS = 1.0;

    private V2UpliftContinuityProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        // 骨架参数取单一事实来源 TectonicField.Parameters.V2_REFERENCE（与生产 v2 模式同源）
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                TectonicField.Parameters.V2_REFERENCE);
        V2InfiniteTerrain terrain = new V2InfiniteTerrain(SEED, tectonic, HORIZONTAL_SCALE);

        checkCoastWall();
        double[][] u = new double[STEPS][STEPS];
        // 陆地掩码：深海基面<b>本来就恒定</b>（−4500），不是分片。
        // 判据只在陆地上统计梯度，否则会把设计上的平坦深海误判成"片内常数"。
        boolean[][] land = new boolean[STEPS][STEPS];
        final double LAND_CRUST = 0.62;
        for (int j = 0; j < STEPS; j++) {
            double z = WIN_Z0 + (j + 0.5) * STEP;
            for (int i = 0; i < STEPS; i++) {
                double x = WIN_X0 + (i + 0.5) * STEP;
                // ★ 2026-12-03 审查：构造抬升已从整体层移除（山归地形类型）。
                //   本探针改为守护<b>整体层基面</b>本身不是分片场 —— 这是「重引入
                //   任何近邻/分片场」的回归闸门。原意（非最近邻分片）不变。
                u[j][i] = terrain.baseHeightMetres(x, z);
                land[j][i] = terrain.crustField().crust(x, z) > LAND_CRUST;
            }
        }

        List<Double> grads = new ArrayList<>(STEPS * STEPS);
        List<Double> laplacians = new ArrayList<>(STEPS * STEPS);
        double minU = Double.POSITIVE_INFINITY;
        double maxU = Double.NEGATIVE_INFINITY;
        int nonzero = 0;
        int activeGradSamples = 0;
        int zeroGradInActive = 0;
        List<Double> activeGrads = new ArrayList<>(STEPS * STEPS);

        for (int j = 1; j < STEPS - 1; j++) {
            for (int i = 1; i < STEPS - 1; i++) {
                double v = u[j][i];
                minU = Math.min(minU, v);
                maxU = Math.max(maxU, v);
                if (Math.abs(v) > 1e-6) nonzero++;
                double gx = (u[j][i + 1] - u[j][i - 1]) / (2.0 * STEP);
                double gz = (u[j + 1][i] - u[j - 1][i]) / (2.0 * STEP);
                double g = Math.hypot(gx, gz);
                grads.add(g);
                laplacians.add(Math.abs(u[j][i + 1] + u[j][i - 1]
                        + u[j + 1][i] + u[j - 1][i] - 4.0 * v));
                // Active region = this point or any 4-neighbour carries a response.
                // 活跃区 = 本点及 4 邻域都在陆地上（深海与海岸都是设计上的平坦/陡变）
                // ★ 2026-12-09：另排除内陆饱和台面（ramp 在 c≥1 处恒为 inland=560m，
                //   是设计上的平坦，不是分片常数）。陆地尺寸类改变后窗口里这类点变多，
                //   旧判据会把设计台面误判成"片内常数"。
                boolean active = v < 500.0
                        && land[j][i] && land[j][i + 1] && land[j][i - 1]
                        && land[j + 1][i] && land[j - 1][i];
                if (active) {
                    activeGradSamples++;
                    activeGrads.add(g);
                    if (g <= 1e-9) zeroGradInActive++;
                }
            }
        }

        double p50 = percentile(grads, 0.50);
        double p90 = percentile(grads, 0.90);
        double p999 = percentile(grads, 0.999);
        double gMax = grads.stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
        double lap50 = percentile(laplacians, 0.50);
        double lap999 = percentile(laplacians, 0.999);
        double tailRatio = p50 > 1e-12 ? p999 / p50 : Double.POSITIVE_INFINITY;
        double nonzeroFrac = nonzero / (double) ((STEPS - 2) * (STEPS - 2));
        double activeP50 = activeGrads.isEmpty() ? 0.0 : percentile(activeGrads, 0.50);
        double activeP90 = activeGrads.isEmpty() ? 0.0 : percentile(activeGrads, 0.90);
        double zeroGradFrac = activeGradSamples == 0 ? 1.0
                : zeroGradInActive / (double) activeGradSamples;

        System.out.println("=== V2 整体层基面连续性（非分片回归闸门）===");
        System.out.printf(Locale.ROOT, "window  : x[%.0f,%.0f] z[%.0f,%.0f] step=%.1f  samples=%d%n",
                WIN_X0, WIN_X0 + WIN_SIZE, WIN_Z0, WIN_Z0 + WIN_SIZE, STEP, STEPS * STEPS);
        System.out.printf(Locale.ROOT, "base    : min=%.3f max=%.3f  |h|>1e-6 = %.2f%%%n",
                minU, maxU, nonzeroFrac * 100.0);
        System.out.printf(Locale.ROOT, "all  |grad|: P50=%.6f P90=%.6f P99.9=%.6f max=%.6f%n",
                p50, p90, p999, gMax);
        System.out.printf(Locale.ROOT, "tail       : P99.9/P50 = %.2f  (含大量零值区，仅参考)%n",
                tailRatio);
        System.out.printf(Locale.ROOT, "|lap|      : P50=%.6f P99.9=%.6f%n", lap50, lap999);
        System.out.println();
        System.out.printf(Locale.ROOT, "★ 活跃区（|u|>%.0e 或其邻域）: samples=%d%n",
                ACTIVE_EPS, activeGradSamples);
        System.out.printf(Locale.ROOT, "   land  |grad|: P50=%.6f P90=%.6f   zeroFrac=%.2f%%%n",
                activeP50, activeP90, zeroGradFrac * 100.0);

        boolean passActive = activeP50 > 1e-4;
        boolean passNoFlat = zeroGradFrac < 0.20;
        boolean passAlive = nonzeroFrac > 0.05;
        System.out.println();
        System.out.printf(Locale.ROOT, "[%s] active P50|grad| > 1e-4 : %.6f%n",
                passActive ? "PASS" : "FAIL", activeP50);
        System.out.printf(Locale.ROOT, "[%s] zeroGradFrac < 20%% (陆地内部不应片内平坦) : %.2f%%%n",
                passNoFlat ? "PASS" : "FAIL", zeroGradFrac * 100.0);
        System.out.printf(Locale.ROOT, "[%s] nonzero base > 5%%  : %.2f%%%n",
                passAlive ? "PASS" : "FAIL", nonzeroFrac * 100.0);

        if (!(passActive && passNoFlat && passAlive)) {
            System.out.println();
            System.out.println("RESULT: FAIL");
            System.exit(1);
        }
        System.out.println();
        System.out.println("RESULT: PASS");
    }

    private static void checkCoastWall() {
        var terrain = new V2InfiniteTerrain(9_139_912_035_078_620_160L);
        double worst = 0.0;
        double worstAtCoast = 0.0;
        int tested = 0;
        // ★ 2026-12-09：窗口按海岸位置重定。大陆格距 11500→9000 与卫星岛重做
        //   （旧卫星移回海岸）都会移动 crust=0.5 等值线；原窗口两次失效（tested=0）。
        //   ★ 2026-12-10：半岛改 3 瓣弯曲后海岸再西移，原窗口（x -5500..-5100）
        //   又把过渡带切在窗口外（实测 crossing 在 block x≈-5546, z≈-4800）。
        //   现窗口按当前海岸（block x≈-5700..-5250, z≈-4900..-4700，
        //   seed=9139912035078620160）重锚，判据不变。
        for (int z = -4900; z <= -4700; z++) {
            var previous = terrain.sample(-5701, z);
            for (int x = -5700; x <= -5250; x++) {
                var current = terrain.sample(x, z);
                if (Math.min(current.crust(), previous.crust()) <= 0.5
                        && Math.max(current.crust(), previous.crust()) > 0.5) {
                    tested++;
                    worst = Math.max(worst, Math.abs(current.metres() - previous.metres()));
                    worstAtCoast = Math.max(worstAtCoast, coastJump(terrain, x - 1, x, z, previous, current));
                }
                previous = current;
            }
        }
        System.out.printf(Locale.ROOT,
                "近岸断面：跨阈值邻点 %d，一格最大落差 %.2f 米，细分后最大落差 %.4f 米%n",
                tested, worst, worstAtCoast);
        if (tested == 0 || !Double.isFinite(worstAtCoast) || worstAtCoast > 0.5) {
            throw new AssertionError("近岸构造响应出现高度跳变或采样未覆盖过渡带");
        }
    }

    private static double coastJump(V2InfiniteTerrain terrain, double leftX, double rightX, double z,
                                    V2InfiniteTerrain.Sample left, V2InfiniteTerrain.Sample right) {
        // 将旧阈值夹到 1/4096 格内，区分有限坡度和高度阶跃。
        for (int i = 0; i < 12; i++) {
            double midX = (leftX + rightX) * 0.5;
            var mid = terrain.sample(midX, z);
            if ((mid.crust() > 0.5) == (left.crust() > 0.5)) {
                leftX = midX;
                left = mid;
            } else {
                rightX = midX;
                right = mid;
            }
        }
        double jump = Math.abs(right.metres() - left.metres());
        if (jump > 0.5) {
            System.out.printf(Locale.ROOT, "jump x=%.8f..%.8f z=%.0f left=%s right=%s%n",
                    leftX, rightX, z, left, right);
        }
        return jump;
    }

    private static double percentile(List<Double> values, double p) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(null);
        double rank = p * (sorted.size() - 1);
        int lo = (int) Math.floor(rank);
        int hi = Math.min(sorted.size() - 1, lo + 1);
        double t = rank - lo;
        return sorted.get(lo) * (1.0 - t) + sorted.get(hi) * t;
    }
}
