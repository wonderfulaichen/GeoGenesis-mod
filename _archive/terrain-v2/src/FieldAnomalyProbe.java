package com.geogenesis.worldgen.terrain;

import java.util.Locale;

/**
 * <b>场异常解剖探针（2026-11-19）</b>——用户在分层图上圈出两处"明显写错了"的结构：
 * L0 大陆场的锐利 Y 形带、L1 构造海床的尖锥。本探针<b>程序化定位</b>再解剖：
 *
 * <ol>
 *   <li><b>find</b>（默认）：全窗口扫 eBase（CrustField）与 shell（ContinentField）。
 *       尖锥判据 = 双向二阶差分强负（局部锥顶）；台阶判据 = 一阶差分强（硬跳变）。
 *       各列 Top10，并对最尖处自动切剖面、逐项分解。</li>
 *   <li><b>spike</b>：沿 x 切线分解 eBase 各项（年龄律 / 碰撞抬升 / 丘陵 / 海沟）。</li>
 *   <li><b>band</b>：沿 x 切线打印 shell 剖面（群间海道是否出现阶跃）。</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runFieldAnomalyProbe [-PprobeArgs="spike x z | band z x0 x1 | find ox oz size step"]}</p>
 */
public final class FieldAnomalyProbe {

    private static final long SEED = 9139912035078620160L;

    // CrustField 平台模型常量复制（私有，数值以 CrustField.java 为准）
    private static final double AGE_D0_M = 2500.0, AGE_DINF_M = 5700.0, AGE_TAU_MA = 70.0;
    private static final double AGE_TMAX_MA = 90.0, METERS_PER_E = 11000.0;
    private static final double SHELF_ANCHOR_M = -160.0;
    private static final double TRENCH_M = 3600.0, TRENCH_WU = 17.0;
    private static final double TRENCH_STRESS_LO = 0.35, TRENCH_STRESS_HI = 0.80;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        if (args.length > 0 && "spike".equals(args[0])) {
            double len = args.length > 3 ? Double.parseDouble(args[3]) : 160.0;
            double stp = args.length > 4 ? Double.parseDouble(args[4]) : 2.0;
            spike(Double.parseDouble(args[1]), Double.parseDouble(args[2]), len, stp);
        } else if (args.length > 0 && "band".equals(args[0])) {
            // band x <z0> <xa> <xb> [step]  或  band z <x0> <za> <zb> [step]
            boolean alongX = "x".equalsIgnoreCase(args[1]);
            double stp = args.length > 5 ? Double.parseDouble(args[5]) : 10.0;
            if (alongX) {
                band(Double.parseDouble(args[2]), Double.parseDouble(args[3]),
                        Double.parseDouble(args[4]), stp);
            } else {
                zband(Double.parseDouble(args[2]), Double.parseDouble(args[3]),
                        Double.parseDouble(args[4]), stp);
            }
        } else if (args.length > 0 && "plates".equals(args[0])) {
            // 板块剖面（2026-11-19，用户裁定 L1 不像地质板块 → 剖面量化）：
            //   ① 横穿一个完整板块（跨两条边界）——看 age/eBase 的 dome 与老壳体量；
            //   ② 沿一条洋中脊带（L1 图底部 light band）——看脊带连续性/断裂。
            System.out.println("========== 剖面① 横穿板块（z=-2000，x -5800→-400）==========");
            spike(-5800, -2000, 5400, 30.0);
            System.out.println();
            System.out.println("========== 剖面② 沿洋中脊带（z=4790，x -200→2400）==========");
            spike(-200, 4790, 2600, 30.0);
        } else {
            int ox = args.length > 0 ? Integer.parseInt(args[0]) : -5604;
            int oz = args.length > 1 ? Integer.parseInt(args[1]) : -5604;
            int size = args.length > 2 ? Integer.parseInt(args[2]) : 1401;
            int step = args.length > 3 ? Integer.parseInt(args[3]) : 8;
            find(ox, oz, size, step);
        }
    }

    // ==================== find：程序化定位 ====================

    private record Hit(double v, int px, int py) { }

    private static void find(int ox, int oz, int size, int step) {
        long t0 = System.currentTimeMillis();
        TectonicField tect = new TectonicField(SEED);
        ContinentField cf = new ContinentField(TerrainParams.defaults());
        cf.seed(SEED);
        int n = size;
        double[][] eBase = new double[n][n];
        double[][] shell = new double[n][n];
        for (int py = 0; py < n; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < n; px++) {
                double x = ox + px * (double) step;
                eBase[py][px] = CrustField.of(tect.sample(x, z), x, z, SEED).eBase();
                shell[py][px] = cf.shellValue(x, z);
            }
            if (py % 200 == 0) {
                System.out.printf(Locale.ROOT, "  行 %d/%d（%.0fs）%n", py, n,
                        (System.currentTimeMillis() - t0) / 1000.0);
                System.out.flush();
            }
        }

        // 尖锥：d2 = e[px+1]-2e[px]+e[px-1]，锥顶 = min(d2x, d2z) 强负
        // 比较器按 -v：poll 移除最不负的，队列保留最尖的 10 个
        java.util.PriorityQueue<Hit> cones = new java.util.PriorityQueue<>(
                java.util.Comparator.comparingDouble(h -> -h.v));
        for (int py = 1; py < n - 1; py++) {
            for (int px = 1; px < n - 1; px++) {
                double d2x = eBase[py][px + 1] - 2 * eBase[py][px] + eBase[py][px - 1];
                double d2z = eBase[py + 1][px] - 2 * eBase[py][px] + eBase[py - 1][px];
                double m = Math.min(d2x, d2z);
                if (m < -0.006) {   // ≈ −0.76 格/step²，真锥尖量级
                    cones.add(new Hit(m, px, py));
                    if (cones.size() > 10) cones.poll();
                }
            }
        }
        System.out.println("\n【L1 eBase 尖锥 Top10】（min 二阶差分，越小越尖；格=值×127）");
        java.util.List<Hit> coneList = new java.util.ArrayList<>();
        for (Hit h : cones) coneList.add(h);
        coneList.sort((a, b) -> Double.compare(a.v, b.v));
        for (Hit h : coneList) {
            System.out.printf(Locale.ROOT, "  (%7d,%7d)  world(%8.0f,%8.0f)  d2=%+.5f（%.1f 格/step²）%n",
                    h.px, h.py, ox + h.px * (double) step, oz + h.py * (double) step,
                    h.v, h.v * 127.0);
        }

        // 台阶：|Δx| 或 |Δz| 强（shell 空间的硬跳变）；比较器按 v：poll 移除最小的，保留最强的
        java.util.PriorityQueue<Hit> steps = new java.util.PriorityQueue<>(
                java.util.Comparator.comparingDouble(h -> h.v));
        for (int py = 0; py < n; py++) {
            for (int px = 0; px + 1 < n; px++) {
                double d = Math.abs(shell[py][px + 1] - shell[py][px]);
                if (d > 0.05) {
                    steps.add(new Hit(d, px, py));
                    if (steps.size() > 10) steps.poll();
                }
            }
            for (int px = 0; px < n; px++) {
                if (py + 1 < n) {
                    double d = Math.abs(shell[py + 1][px] - shell[py][px]);
                    if (d > 0.05) {
                        steps.add(new Hit(d, px, py));
                        if (steps.size() > 10) steps.poll();
                    }
                }
            }
        }
        System.out.println("\n【L0 shell 台阶 Top10】（|一阶差分|，大 = 硬跳变）");
        java.util.List<Hit> stepList = new java.util.ArrayList<>();
        for (Hit h : steps) stepList.add(h);
        stepList.sort((a, b) -> Double.compare(b.v, a.v));
        for (Hit h : stepList) {
            System.out.printf(Locale.ROOT, "  (%7d,%7d)  world(%8.0f,%8.0f)  |Δshell|=%.4f%n",
                    h.px, h.py, ox + h.px * (double) step, oz + h.py * (double) step, h.v);
        }

        // 对最尖/最跳处自动解剖
        if (!coneList.isEmpty()) {
            Hit h = coneList.get(0);
            spike(ox + h.px * (double) step, oz + h.py * (double) step, 160, 2.0);
        }
        if (!stepList.isEmpty()) {
            Hit h = stepList.get(0);
            double wx = ox + h.px * (double) step, wz = oz + h.py * (double) step;
            // 两个方向都切，总有一个穿过台阶
            band(wz, Math.max(ox, wx - 120), Math.min(ox + (n - 1) * step, wx + 120), 2.0);
            zband(wx, Math.max(oz, wz - 120), Math.min(oz + (n - 1) * step, wz + 120), 2.0);
        }
        System.out.printf(Locale.ROOT, "%n耗时 %.0fs%n", (System.currentTimeMillis() - t0) / 1000.0);
    }

    // ==================== spike：eBase 逐项分解 ====================

    /** 尖锥解剖：沿 x 方向切一条过 (x0,z0) 的线，分解 eBase 各项。 */
    private static void spike(double x0, double z0, double len, double step) {
        TectonicField tect = new TectonicField(SEED);
        System.out.printf(Locale.ROOT, "%n--- spike 过 (%.0f,%.0f)，x ±%.0fwu 步 %.0f ---\n",
                x0, z0, len / 2, step);
        System.out.println("     x        eBase   plateau  kLift   hills+res trench  |   age  kappa  stress   conv    dist distRaw");
        System.out.println("------------------------------------------------------------------------------------------------");
        for (double x = x0 - len / 2; x <= x0 + len / 2 + 1e-9; x += step) {
            TectonicField.Sample ts = tect.sample(x, z0);
            CrustField.Sample cs = CrustField.of(ts, x, z0, SEED);
            double tMa = Math.max(0.0, cs.age()) * AGE_TMAX_MA;
            double deepM = AGE_D0_M + (AGE_DINF_M - AGE_D0_M) * (1.0 - Math.exp(-tMa / AGE_TAU_MA));
            double e0 = -(deepM / METERS_PER_E);
            double kLift = (SHELF_ANCHOR_M / METERS_PER_E - e0) * cs.kappa();
            double trench = -(TRENCH_M / METERS_PER_E)
                    * sstep(TRENCH_STRESS_LO, TRENCH_STRESS_HI, ts.stress())
                    * Math.exp(-(ts.distRaw() * ts.distRaw()) / (TRENCH_WU * TRENCH_WU));
            double resid = cs.eBase() - e0 - kLift;    // hills+sediment+其余
            System.out.printf(Locale.ROOT,
                    "%8.0f  %+7.4f %+7.4f %+7.4f %+7.4f %+7.4f  | %5.3f %5.3f %+7.3f %+6.3f %6.1f %7.1f%n",
                    x, cs.eBase(), e0, kLift, resid - trench, trench,
                    cs.age(), cs.kappa(), ts.stress(), ts.conv(), ts.dist(), ts.distRaw());
        }
    }

    // ==================== band：shell 剖面 ====================

    private static void bandAt(double z0, double xa, double xb, double step) {
        ContinentField cf = new ContinentField(TerrainParams.defaults());
        cf.seed(SEED);
        System.out.printf(Locale.ROOT, "%n--- band z=%.0f，x %.0f→%.0f 步 %.0f ---\n", z0, xa, xb, step);
        System.out.println("     x     shell");
        System.out.println("----------------");
        for (double x = xa; x <= xb + 1e-9; x += step) {
            System.out.printf(Locale.ROOT, "%8.0f  %+7.4f%n", x, cf.shellValue(x, z0));
        }
    }

    /** Y 形带横切：沿 x 方向打印 shell 值剖面（大陆性 c 同步给出）。 */
    private static void band(double z0, double xa, double xb, double step) {
        ContinentField cf = new ContinentField(TerrainParams.defaults());
        cf.seed(SEED);
        System.out.printf(Locale.ROOT, "%n--- band z=%.0f，x %.0f→%.0f 步 %.0f ---\n", z0, xa, xb, step);
        System.out.println("     x     shell      c");
        System.out.println("---------------------------");
        for (double x = xa; x <= xb + 1e-9; x += step) {
            double shell = cf.shellValue(x, z0);
            double c = cf.sample(x, z0);   // sample 已返回大陆性 c ∈ [-1,1]
            System.out.printf(Locale.ROOT, "%8.0f  %+7.4f  %+6.3f%n", x, shell, c);
        }
    }

    /** 纵切：沿 z 方向打印 shell 值剖面（固定 x）。 */
    private static void zband(double x0, double za, double zb, double step) {
        ContinentField cf = new ContinentField(TerrainParams.defaults());
        cf.seed(SEED);
        System.out.printf(Locale.ROOT, "%n--- zband x=%.0f，z %.0f→%.0f 步 %.0f ---\n", x0, za, zb, step);
        System.out.println("     z     shell");
        System.out.println("----------------");
        for (double z = za; z <= zb + 1e-9; z += step) {
            System.out.printf(Locale.ROOT, "%8.0f  %+7.4f%n", z, cf.shellValue(x0, z));
        }
    }

    private static double sstep(double e0, double e1, double x) {
        double t = (x - e0) / Math.max(1e-9, e1 - e0);
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    private FieldAnomalyProbe() { }
}
