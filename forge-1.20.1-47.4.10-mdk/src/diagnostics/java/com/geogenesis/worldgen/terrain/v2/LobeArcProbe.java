package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

/**
 * 弧线折痕逐式判别（2026-12-07）：沿 lobe 弧线法向的细剖面，输出瓣场各分项，
 * 判定弧线属于「内海钳制膝部」「LOBE_KINK 线性尾」还是其他。
 *
 * <p>使用生产同源构造（V2InfiniteCrustField.feedbackDiagnostics 的漂移坐标），
 * 与 V2StageRenderProbe 的 lobe 层逐位同口径。</p>
 *
 * <p>用法：{@code gradlew runLobeArcProbe -PprobeArgs="cx,cz,nx,nz,span,steps"}。</p>
 */
public final class LobeArcProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private LobeArcProbe() {
    }

    public static void main(String[] args) {
        double cx = args.length > 0 ? Double.parseDouble(args[0]) : 4453.3;
        double cz = args.length > 1 ? Double.parseDouble(args[1]) : 9784.7;
        double nx = args.length > 2 ? Double.parseDouble(args[2]) : 0.514;
        double nz = args.length > 3 ? Double.parseDouble(args[3]) : 0.857;
        double span = args.length > 4 ? Double.parseDouble(args[4]) : 40.0;
        int steps = args.length > 5 ? Integer.parseInt(args[5]) : 400;
        double norm = Math.hypot(nx, nz);
        nx /= norm;
        nz /= norm;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            run(cx, cz, nx, nz, span, steps, config.params());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void run(double cx, double cz, double nx, double nz, double span, int steps,
                            TerrainParams params) {
        double hs = params.horizontalScale();
        com.geogenesis.worldgen.terrain.TectonicField tectonic =
                new com.geogenesis.worldgen.terrain.TectonicField(SEED, params,
                        com.geogenesis.worldgen.terrain.TectonicField.Parameters.V2_REFERENCE);
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic, hs,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        V2ContinentLobeFields lobeField = crust.continentField();

        System.out.println("t,x,z,lobeRaw,best,seaCut,val,kinkFlag,winnerQ,lobeRawD1");
        int n = Math.max(3, steps);
        double prev = Double.NaN;
        double prevT = 0;
        double maxD1 = 0;
        double maxD1t = 0;
        for (int i = 0; i < n; i++) {
            double t = -span + 2.0 * span * i / (n - 1.0);
            double x = cx + nx * t;
            double z = cz + nz * t;
            double bx = x * hs, bz = z * hs;
            V2InfiniteCrustField.FeedbackDiagnostics fd = crust.feedbackDiagnostics(bx, bz);
            double raw = fd.rawLobe();
            double[] p = lobeField.diagParts(fd.lobeX(), fd.lobeZ());
            double d1 = Double.isNaN(prev) ? 0.0 : (raw - prev) / (t - prevT);
            if (!Double.isNaN(prev)) {
                // 直接在剖面里打最大坡度突变点信息（stderr 汇总稍后由外部脚本做）
                maxD1 = Math.max(maxD1, Math.abs(d1));
                if (Math.abs(d1) == maxD1) maxD1t = t;
            }
            System.out.printf(java.util.Locale.ROOT,
                    "%.4f,%.4f,%.4f,%.9f,%.9f,%.9f,%.9f,%.0f,%.6f,%.6f%n",
                    t, x, z, raw, p[0], p[1], p[2], p[3], p[4], d1);
            prev = raw;
            prevT = t;
        }
        System.err.printf(java.util.Locale.ROOT, "max|d1|=%.6f at t=%.1f%n", maxD1, maxD1t);
    }
}
