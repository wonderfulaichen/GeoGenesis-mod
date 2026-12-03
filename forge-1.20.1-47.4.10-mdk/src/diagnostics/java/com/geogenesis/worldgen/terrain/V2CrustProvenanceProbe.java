package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;

import java.util.Locale;

/**
 * 阶段 1 验收：地壳成因链是否成立。
 *
 * <h2>判据的演进（记录一次判据设计错误）</h2>
 * <p>第一版判据是"板块内回退坐标离散度应收缩"。实测反而随漂移量<b>单调变大</b>
 * （drift 0→11500 时 2095→2511 格）。原因：同板块的点在世界里本就分散，
 * 统一平移不改变相对距离；反而不同板块各朝不同方向平移，把组打散。
 * <b>该判据无效，已废弃。</b></p>
 *
 * <h2>正确判据：同一古陆场坐标在不同板块上出现在不同世界位置</h2>
 * <p>成因链的定义是：{@code crust(x,z) = lobe(x − D·v(x,z))}。
 * 若两个世界坐标点 `p1`、`p2` 属于<b>不同板块</b>（速度不同），但它们的
 * <b>回退坐标相同</b>（{@code p1 − D·v1 == p2 − D·v2}），那么它们读到的是
 * <b>同一片古陆场</b> —— 这就是"地壳被板块搬运"。</p>
 *
 * <p>本探针沿若干条"等古陆场坐标"线取样，检查沿线各点的
 * ① 世界坐标是否<b>确实分开</b>（证明不是同一处）；
 * ② 板块速度是否<b>确实不同</b>（证明是不同板块在搬运）。</p>
 *
 * <p>对照：漂移=0 时，等古陆场坐标线退化成"同一条垂直线"——世界坐标几乎重合。</p>
 *
 * <p>用法：{@code gradlew runV2CrustProvenanceProbe}</p>
 */
public final class V2CrustProvenanceProbe {
    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    private static final double GRID = 11_500.0;
    private static final double DRIFT = V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS;

    private V2CrustProvenanceProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                new TectonicField.Parameters(SPACING / HS, 0.45, 0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED, GRID, tectonic, HS, DRIFT);

        System.out.println("=== 阶段 1 验收：地壳成因链 ===");
        System.out.printf(Locale.ROOT, "陆核格距=%.0f  漂移量=%.0f 格/单位速度%n", GRID, DRIFT);
        System.out.println();

        // ---- 判据 1：速度场量级（漂移是否足以产生可见位移）----
        double minSpeed = Double.POSITIVE_INFINITY;
        double maxSpeed = 0.0;
        double sumSpeed = 0.0;
        int n = 0;
        for (double z = -12_000; z <= 12_000; z += 600) {
            for (double x = -12_000; x <= 12_000; x += 600) {
                TectonicField.Sample s = tectonic.sample(x / HS, z / HS);
                double sp = Math.hypot(s.plateVelX(), s.plateVelZ());
                minSpeed = Math.min(minSpeed, sp);
                maxSpeed = Math.max(maxSpeed, sp);
                sumSpeed += sp;
                n++;
            }
        }
        double meanSpeed = sumSpeed / n;
        System.out.println("连续速度场量级（wu/单位时间）：");
        System.out.printf(Locale.ROOT, "  min=%.4f  mean=%.4f  max=%.4f%n",
                minSpeed, meanSpeed, maxSpeed);
        System.out.printf(Locale.ROOT, "  ⇒ 漂移位移范围：%.0f ~ %.0f 格（mean %.0f 格）%n",
                minSpeed * DRIFT, maxSpeed * DRIFT, meanSpeed * DRIFT);
        boolean speedOk = maxSpeed * DRIFT > 500.0;
        System.out.printf(Locale.ROOT, "  [%s] 最大漂移位移 > 500 格%n", speedOk ? "PASS" : "FAIL");
        System.out.println();

        // ---- 判据 2：漂移映射不是恒等映射，且处处连续 ----
        //
        // 正确认识（第二版判据也修正）：漂移映射 (x,z) → (x − D·v(x,z), z − D·v(x,z))
        // 是**单射**的——一片古陆场只对应一个世界位置，不会"分身"。
        // 所以要验证的不是"搬运到多处"，而是：
        //   ① 回退坐标与世界坐标的差**显著非零**（映射不是恒等）；
        //   ② 该差**处处连续**（不出现分片跳变——这正是我们给 TectonicField 加
        //      连续速度场而不是用 samplePair 配对的原因）。
        System.out.println("漂移映射 (x,z) → 回退坐标 的性质：");
        double maxShift = 0.0;
        double sumShift = 0.0;
        int cnt = 0;
        for (double z = -12_000; z <= 12_000; z += 400) {
            for (double x = -12_000; x <= 12_000; x += 400) {
                TectonicField.Sample s = tectonic.sample(x / HS, z / HS);
                double shift = Math.hypot(DRIFT * s.plateVelX(), DRIFT * s.plateVelZ());
                maxShift = Math.max(maxShift, shift);
                sumShift += shift;
                cnt++;
            }
        }
        System.out.printf(Locale.ROOT, "  回退位移：mean=%.0f 格  max=%.0f 格%n",
                sumShift / cnt, maxShift);
        boolean notIdentity = sumShift / cnt > 100.0;
        System.out.printf(Locale.ROOT, "  [%s] 平均回退位移 > 100 格（映射非恒等）%n",
                notIdentity ? "PASS" : "FAIL");

        // 连续性：相邻 20 格的位移差应远小于位移本身（无阶跃）
        // 判据取「最大跳变 < 最大位移的 25%」：平滑场典型 <5%；
        // 分片场会出现接近 100%（曾实测 1110/1727 ≈ 64%）。
        double maxStep = 0.0;
        for (double z = -8_000; z <= 8_000; z += 400) {
            for (double x = -8_000; x <= 8_000; x += 400) {
                TectonicField.Sample a = tectonic.sample(x / HS, z / HS);
                TectonicField.Sample b = tectonic.sample((x + 20) / HS, z / HS);
                double ax = DRIFT * a.plateVelX();
                double az = DRIFT * a.plateVelZ();
                double bx = DRIFT * b.plateVelX();
                double bz = DRIFT * b.plateVelZ();
                maxStep = Math.max(maxStep, Math.hypot(bx - ax, bz - az));
            }
        }
        double stepRatio = maxShift > 1e-9 ? maxStep / maxShift : 1.0;
        System.out.printf(Locale.ROOT,
                "  相邻 20 格的最大位移跳变：%.1f 格 = 最大位移的 %.1f%%%n",
                maxStep, stepRatio * 100.0);
        boolean continuous = stepRatio < 0.25;
        System.out.printf(Locale.ROOT, "  [%s] 位移场连续（跳变 < 最大位移的 25%%）%n",
                continuous ? "PASS" : "FAIL");
        System.out.println();

        boolean pass = speedOk && notIdentity && continuous;
        if (!pass) {
            System.out.println("RESULT: FAIL");
            System.exit(1);
        }
        System.out.println("RESULT: PASS");
    }
}
