package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;

import java.util.Locale;

/**
 * 阶段 2 验收：构造反馈是否让「碰撞带更陆、张裂带更海」。
 *
 * <h2>要验证什么</h2>
 * <p>阶段 2 加了三条构造反馈（{@link V2InfiniteCrustField} 的 {@code tectonicFeedback}）：</p>
 * <ul>
 *   <li>碰撞带 → 地壳增厚 → 更可能成陆</li>
 *   <li>张裂带 → 地壳减薄 → 更可能成海</li>
 * </ul>
 *
 * <h2>判据</h2>
 * <p>按查询点的连续场分类采样点：</p>
 * <ul>
 *   <li><b>强碰撞</b>（{@code strengthCollision > 0.5}）：陆地占比应 <b>高于</b>全球平均</li>
 *   <li><b>强张裂</b>（{@code strengthDiv > 0.5}）：陆地占比应 <b>低于</b>全球平均</li>
 * </ul>
 * <p>同时验证反馈关闭（strength=0）时两者差异<b>应更小</b> —— 证明差异确实来自反馈。</p>
 *
 * <p>用法：{@code gradlew runV2FeedbackProbe}</p>
 */
public final class V2FeedbackProbe {
    private static final long SEED = 12_345L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    private static final double GRID = 11_500.0;
    private static final double DRIFT = V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS;
    private static final int SAMPLES = 200;
    private static final double SPAN = 24_000.0;
    /** 判定"强碰撞/强张裂"的强度阈值。 */
    private static final double STRONG = 0.5;

    private V2FeedbackProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TectonicField tectonic = new TectonicField(SEED,
                TerrainParams.defaults(),
                new TectonicField.Parameters(SPACING / HS, 0.45, 0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));

        Stats off = measure(tectonic, 0.0);
        Stats on = measure(tectonic, 1.0);

        System.out.println("=== 阶段 2 验收：构造反馈 ===");
        System.out.printf(Locale.ROOT, "grid=%d×%d  span=±%.0f格  强强度阈值=%.1f%n%n",
                SAMPLES, SAMPLES, SPAN * 0.5, STRONG);

        print("反馈关闭", off);
        print("反馈开启", on);
        System.out.println();

        // 判据 1（反馈开启时）：碰撞带陆地率 > 全球，张裂带 < 全球
        boolean collHigher = on.collisionLandFrac > on.globalLandFrac;
        boolean divLower = on.divergenceLandFrac < on.globalLandFrac;
        // 判据 2：开启后差异比关闭时更大
        double offGap = off.collisionLandFrac - off.divergenceLandFrac;
        double onGap = on.collisionLandFrac - on.divergenceLandFrac;
        boolean gapWidened = onGap > offGap;

        System.out.printf(Locale.ROOT,
                "[%s] 碰撞带陆地率 (%.3f) > 全球 (%.3f)%n",
                collHigher ? "PASS" : "FAIL", on.collisionLandFrac, on.globalLandFrac);
        System.out.printf(Locale.ROOT,
                "[%s] 张裂带陆地率 (%.3f) < 全球 (%.3f)%n",
                divLower ? "PASS" : "FAIL", on.divergenceLandFrac, on.globalLandFrac);
        System.out.printf(Locale.ROOT,
                "[%s] 碰撞-张裂差扩大：关闭 %.4f → 开启 %.4f%n",
                gapWidened ? "PASS" : "FAIL", offGap, onGap);

        boolean pass = collHigher && divLower && gapWidened;
        if (!pass) {
            System.out.println();
            System.out.println("RESULT: FAIL");
            System.exit(1);
        }
        System.out.println();
        System.out.println("RESULT: PASS");
    }

    private record Stats(double globalLandFrac, double collisionLandFrac,
                         double divergenceLandFrac, int collisionN, int divergenceN) { }

    private static void print(String label, Stats s) {
        System.out.printf(Locale.ROOT,
                "%s: 全球陆 %.3f | 强碰撞 %.3f (n=%d) | 强张裂 %.3f (n=%d)%n",
                label, s.globalLandFrac, s.collisionLandFrac, s.collisionN,
                s.divergenceLandFrac, s.divergenceN);
    }

    private static Stats measure(TectonicField tectonic, double feedback) {
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED, GRID,
                tectonic, HS, DRIFT, feedback);
        int land = 0;
        int total = 0;
        int collLand = 0;
        int collN = 0;
        int divLand = 0;
        int divN = 0;
        double step = SPAN / SAMPLES;
        for (int j = 0; j < SAMPLES; j++) {
            double z = -SPAN * 0.5 + (j + 0.5) * step;
            for (int i = 0; i < SAMPLES; i++) {
                double x = -SPAN * 0.5 + (i + 0.5) * step;
                boolean isLand = crust.crust(x, z) > 0.5;
                total++;
                if (isLand) land++;
                TectonicField.Sample s = tectonic.sample(x / HS, z / HS);
                if (s.strengthCollision() > STRONG) {
                    collN++;
                    if (isLand) collLand++;
                } else if (s.strengthDiv() > STRONG) {
                    divN++;
                    if (isLand) divLand++;
                }
            }
        }
        return new Stats(
                land / (double) total,
                collN > 0 ? collLand / (double) collN : Double.NaN,
                divN > 0 ? divLand / (double) divN : Double.NaN,
                collN, divN);
    }
}
