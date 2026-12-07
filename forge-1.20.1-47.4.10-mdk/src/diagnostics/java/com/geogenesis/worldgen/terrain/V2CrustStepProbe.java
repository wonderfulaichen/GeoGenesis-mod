package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;

import java.util.Locale;

/**
 * V2 地壳场跳变定位探针（2026-12-06）：沿线段逐点打印 crust 与陆核场/构造分项，
 * 用于定位「地形硬边」的根因（地壳场自身跳变 vs 构造反馈 vs 漂移）。
 *
 * <p>用法：{@code gradlew runV2CrustStepProbe -PprobeArgs="x0,z0,x1,z1,steps"}（wu）。</p>
 */
public final class V2CrustStepProbe {
    private V2CrustStepProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        String[] a = args.length >= 4 ? args : args[0].split(",");
        double x0 = Double.parseDouble(a[0]);
        double z0 = Double.parseDouble(a[1]);
        double x1 = Double.parseDouble(a[2]);
        double z1 = Double.parseDouble(a[3]);
        int steps = a.length > 4 ? Integer.parseInt(a[4]) : 40;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            run(a, x0, z0, x1, z1, steps, config.params());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void run(String[] a, double x0, double z0, double x1, double z1, int steps,
                            TerrainParams params) {
        double hs = params.horizontalScale();
        V2InfiniteCrustField crustField = new V2InfiniteCrustField(
                9_139_912_035_078_620_160L,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                new TectonicField(9_139_912_035_078_620_160L, params,
                        TectonicField.Parameters.V2_REFERENCE),
                hs, V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        // 对照：关掉构造反馈（feedbackStrength=0）的一路，用于确认跳变来自反馈项。
        V2InfiniteCrustField noFeedback = new V2InfiniteCrustField(
                9_139_912_035_078_620_160L, V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                new TectonicField(9_139_912_035_078_620_160L, params,
                        TectonicField.Parameters.V2_REFERENCE),
                hs, V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS, 0.0);

        System.out.println("t,x(wu),crust,noFeedback,lobeDrift,sConvCb,sCollCb,sDivCb,distConvCb,distCollCb,gate,Δcrust,"
                + "wX,wZ,rawLobe,wStrConv,wStrColl,wDistConv,wDistColl,wConvRaw,wDist,wDistDiv,wStrDiv,wGate,comp,margin,div,dCrust");
        TectonicField tectonicCb = new TectonicField(9_139_912_035_078_620_160L, params,
                TectonicField.Parameters.V2_REFERENCE);
        double prev = Double.NaN;
        int n = Math.max(2, steps);
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1);
            double x = x0 + (x1 - x0) * t;
            double z = z0 + (z1 - z0) * t;
            double bx = x * hs;
            double bz = z * hs;
            double c = crustField.crust(bx, bz);
            V2InfiniteCrustField.FeedbackDiagnostics fd = crustField.feedbackDiagnostics(bx, bz);
            TectonicField.Sample plain = new TectonicField(9_139_912_035_078_620_160L, params,
                    TectonicField.Parameters.V2_REFERENCE).sample(x, z);
            double lx = bx - V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS * plain.plateVelX();
            double lz = bz - V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS * plain.plateVelZ();
            double lobeDrift = crustField.continentField().value(lx, lz);
            // 带回调的构造采样（与 V2 地壳内部同口径：种子处陆性 = 漂移前陆核场）。
            TectonicField.Sample s = tectonicCb.sample(x, z, (wx, wz) -> {
                double v = crustField.continentField().value(wx * hs, wz * hs);
                double u = Math.max(0.0, Math.min(1.0, (v + 0.45) / 0.9));
                return u * u * (3.0 - 2.0 * u);
            });
            double gate = smooth01(-0.55, 0.10, lobeDrift);
            double d = Double.isNaN(prev) ? 0.0 : c - prev;
            System.out.printf(Locale.ROOT,
                    "%.4f,%.2f,%.6f,%.6f,%.6f,%.4f,%.4f,%.4f,%.2f,%.2f,%.3f,%.6f,"
                            + "%.2f,%.2f,%.4f,%.4f,%.4f,%.2f,%.2f,%.4f,%.1f,%.1f,%.4f,%.3f,%.4f,%.4f,%.4f,%.4f%n",
                    t, x, c, noFeedback.crust(bx, bz), lobeDrift,
                    s.strengthConv(), s.strengthCollision(), s.strengthDiv(),
                    s.distConv() * hs, s.distCollision() * hs, gate, d,
                    fd.warpedX(), fd.warpedZ(), fd.rawLobe(), fd.strengthConv(),
                    fd.strengthCollision(), fd.distConv() * hs, fd.distCollision() * hs,
                    fd.convRaw(), fd.distToBoundary() * hs, fd.distDiv() * hs, fd.strengthDiv(),
                    fd.gate(), fd.compression(), fd.margin(),
                    fd.divergence(), fd.dCrust());
            prev = c;
        }
    }

    private static double smooth01(double low, double high, double v) {
        double u = Math.max(0.0, Math.min(1.0, (v - low) / (high - low)));
        return u * u * (3.0 - 2.0 * u);
    }
}