package com.geogenesis.worldgen.climate;

import java.util.Locale;

/**
 * 风场审计：只读地打印纬度带上的气压/风向/风速，以及赤道与区域平滑性。
 *
 * <p>目的：把“风看起来不对”变成可核对的数字 —— 信风带应西向、西风带应东向、
 * 极地东风应西向；同时检查赤道两侧与气候区边界是否出现方向/速度阶跃。</p>
 *
 * <pre>{@code
 * gradlew runWindFieldAuditProbe
 * gradlew runWindFieldAuditProbe -PprobeArgs="6000 12345"
 * }</pre>
 */
public final class WindFieldAuditProbe {

    public static void main(String[] args) {
        double latScale = args.length > 0 ? Double.parseDouble(args[0]) : 6000.0;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 12345L;
        WindField.Params p = WindField.Params.defaults();
        System.out.printf(Locale.ROOT,
                "=== WindFieldAudit seed=%d latScale=%.1f coriolisF=%.2f friction=%.1f anomalyAmp=%.2f anomalyScale=%.1f ===%n",
                seed, latScale, p.coriolisF(), p.frictionAngleDeg(), p.anomalyAmp(),
                1.0 / p.anomalyFreq());

        System.out.println("-- 北半球剖面 (z<0) --");
        printBand(seed, latScale, p, -1);
        System.out.println("-- 南半球剖面 (z>0) --");
        printBand(seed, latScale, p, +1);

        System.out.println("-- 赤道两侧 (z = -600..600) --");
        for (int z = -600; z <= 600; z += 100) {
            WindField.Wind w = WindField.sample(seed, 0, z, latScale, p);
            System.out.printf(Locale.ROOT, "z=%5d lat01=%5.3f dir=(%6.3f,%6.3f) speed=%5.3f%n",
                    z, Latitude.latitude01(z, latScale), w.x(), w.z(), w.speed());
        }

        System.out.println("-- 区域平滑性：x 方向 900wu 步长扫 8 点（同纬度）--");
        double z = -latitudeDistanceFor(0.50, latScale);
        for (int i = 0; i < 8; i++) {
            double x = i * 900.0;
            WindField.Wind w = WindField.sample(seed, x, z, latScale, p);
            System.out.printf(Locale.ROOT, "x=%6.0f dir=(%6.3f,%6.3f) speed=%5.3f%n",
                    x, w.x(), w.z(), w.speed());
        }
    }

    private static void printBand(long seed, double latScale, WindField.Params p, int hemi) {
        for (double g = 0.0; g <= 0.999; g += 0.05) {
            double z = hemi * latitudeDistanceFor(g, latScale);
            WindField.Wind w = WindField.sample(seed, 0, z, latScale, p);
            double deg = Math.toDegrees(Math.atan2(w.z(), w.x()));
            System.out.printf(Locale.ROOT,
                    "g=%5.3f z=%7.1f P=%6.3f dir=(%6.3f,%6.3f) az=%7.2f speed=%5.3f%n",
                    g, z, WindField.pressure(seed, 0, z, latScale, p),
                    w.x(), w.z(), deg, w.speed());
        }
    }

    /** g=lat01 对应的 |z|（取第一个象限）：z = (scale/2)·acos(1−2g)。 */
    private static double latitudeDistanceFor(double g, double scale) {
        double v = 1.0 - 2.0 * Math.max(0.0, Math.min(1.0, g));
        return 0.5 * scale * Math.acos(v);
    }

    private WindFieldAuditProbe() { }
}
