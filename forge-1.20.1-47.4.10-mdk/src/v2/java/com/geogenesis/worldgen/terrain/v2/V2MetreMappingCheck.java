package com.geogenesis.worldgen.terrain.v2;

import java.util.Locale;

/**
 * V2MetreToE 的纯 Java 契约检查：过原点、锚点、单调、连续、钳位、往返一致。
 *
 * <p>这不是视觉验收，只保证映射本身不会把海岸零点搬走、不会产生阶跃或越界 e。
 * 失败以非零退出码表达，供 {@code verifyV2} 门禁捕获。</p>
 */
public final class V2MetreMappingCheck {
    private static final double TOLERANCE = 1.0e-9;
    private static final double PROBE_EPSILON = 1.0e-6;

    private V2MetreMappingCheck() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        int failures = 0;
        failures += checkAnchor(0.0, 0.0, "zero");
        failures += checkAnchor(V2MetreToE.LAND_PEAK_M, V2MetreToE.LAND_PEAK_E, "land peak");
        failures += checkAnchor(-V2MetreToE.SEA_DEPTH_M, -V2MetreToE.SEA_DEPTH_E, "sea depth");
        failures += checkClamp(1.0e9, 1.0, "land clamp");
        failures += checkClamp(-1.0e9, -1.0, "sea clamp");
        failures += checkMonotonic();
        failures += checkContinuity();
        failures += checkSigns();
        failures += checkRoundTrip();
        if (failures > 0) {
            System.out.printf(Locale.ROOT, "[V2MetreMappingCheck] FAIL (%d)%n", failures);
            System.exit(1);
        }
        System.out.println("[V2MetreMappingCheck] PASS");
    }

    private static int checkAnchor(double metres, double expected, String label) {
        double actual = V2MetreToE.toE(metres);
        return report(label, Math.abs(actual - expected) <= TOLERANCE,
                "toE(" + metres + ")=" + actual + " expected=" + expected);
    }

    private static int checkClamp(double metres, double expected, String label) {
        return report(label, Math.abs(V2MetreToE.toE(metres) - expected) <= TOLERANCE,
                "clamp " + metres);
    }

    private static int checkMonotonic() {
        double previous = V2MetreToE.toE(-20_000.0);
        for (double metres = -20_000.0; metres <= 20_000.0; metres += 5.0) {
            double current = V2MetreToE.toE(metres);
            if (current + TOLERANCE < previous) {
                return report("monotonic", false, "downward at " + metres);
            }
            previous = current;
        }
        return report("monotonic", true, "[-20000, 20000]");
    }

    private static int checkContinuity() {
        double below = V2MetreToE.toE(-PROBE_EPSILON);
        double above = V2MetreToE.toE(PROBE_EPSILON);
        boolean continuousAtZero = Math.abs(below) < 1.0e-6 && Math.abs(above) < 1.0e-6;
        double left = V2MetreToE.toE(-1200.0);
        double right = V2MetreToE.toE(-1200.0 + PROBE_EPSILON);
        boolean continuous = Math.abs(left - right) < 1.0e-6;
        return report("continuity", continuousAtZero && continuous,
                "zero=" + below + "/" + above + " sample=" + left + "/" + right);
    }

    private static int checkSigns() {
        boolean positive = V2MetreToE.toE(1.0) > 0.0;
        boolean negative = V2MetreToE.toE(-1.0) < 0.0;
        return report("signs", positive && negative, "m=+1/-1");
    }

    private static int checkRoundTrip() {
        double worst = 0.0;
        for (double metres = -7358.0; metres <= 4500.0; metres += 25.0) {
            worst = Math.max(worst, Math.abs(V2MetreToE.toMetres(V2MetreToE.toE(metres)) - metres));
        }
        return report("round-trip", worst < 1.0e-6, "worst=" + worst);
    }

    private static int report(String label, boolean passed, String detail) {
        System.out.printf(Locale.ROOT, "[V2MetreMappingCheck] %-12s %s (%s)%n",
                label, passed ? "PASS" : "FAIL", detail);
        return passed ? 0 : 1;
    }
}
