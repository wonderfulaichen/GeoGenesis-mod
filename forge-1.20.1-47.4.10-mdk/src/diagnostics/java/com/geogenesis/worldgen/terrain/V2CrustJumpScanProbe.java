package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * V2 地壳场二维跳变扫描（2026-12-06）：在给定窗口内逐点比较相邻采样格，
 * 找出 {@code crust} 与构造反馈分项的最大单步变化，用于把「图上直边/三角平台」
 * 落到具体坐标与具体项。
 *
 * <p>与 {@link V2CrustStepProbe} 的分工：那个沿用户指定线段看细节；本探针先在
 * 2D 窗口里自动找跳变位置，避免"猜错断面"（2026-12-06 曾因此漏掉真正病因）。</p>
 *
 * <p>用法：{@code gradlew runV2CrustJumpScanProbe -PprobeArgs="x0,z0,x1,z1,stepWu[,topN]"}（wu）。</p>
 */
public final class V2CrustJumpScanProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private V2CrustJumpScanProbe() {
    }

    private record Jump(double x, double z, double crust, double dx, double dz, boolean alongX) {
        double magnitude() {
            return Math.max(Math.abs(dx), Math.abs(dz));
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        String[] a = args.length >= 4 ? args : args[0].split(",");
        double x0 = Double.parseDouble(a[0]);
        double z0 = Double.parseDouble(a[1]);
        double x1 = Double.parseDouble(a[2]);
        double z1 = Double.parseDouble(a[3]);
        double step = a.length > 4 ? Double.parseDouble(a[4]) : 2.0;
        int topN = a.length > 5 ? Integer.parseInt(a[5]) : 25;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            run(x0, z0, x1, z1, Math.max(0.05, step), topN, config.params());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void run(double x0, double z0, double x1, double z1, double step, int topN,
                            TerrainParams params) {
        double hs = params.horizontalScale();
        V2InfiniteCrustField field = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                new TectonicField(SEED, params, TectonicField.Parameters.V2_REFERENCE),
                hs, V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);

        int nx = (int) Math.floor((x1 - x0) / step) + 1;
        int nz = (int) Math.floor((z1 - z0) / step) + 1;
        double[][] c = new double[nx][nz];
        for (int ix = 0; ix < nx; ix++) {
            double x = x0 + ix * step;
            for (int iz = 0; iz < nz; iz++) {
                double z = z0 + iz * step;
                c[ix][iz] = field.crust(x * hs, z * hs);
            }
        }
        List<Jump> jumps = new ArrayList<>();
        int over05 = 0, over10 = 0;
        for (int ix = 0; ix < nx; ix++) {
            for (int iz = 0; iz < nz; iz++) {
                double dx = ix + 1 < nx ? c[ix + 1][iz] - c[ix][iz] : 0.0;
                double dz = iz + 1 < nz ? c[ix][iz + 1] - c[ix][iz] : 0.0;
                double m = Math.max(Math.abs(dx), Math.abs(dz));
                if (m > 0.05) over05++;
                if (m > 0.10) over10++;
                if (m > 0.02) {
                    jumps.add(new Jump(x0 + ix * step, z0 + iz * step, c[ix][iz], dx, dz,
                            Math.abs(dx) >= Math.abs(dz)));
                }
            }
        }
        jumps.sort(Comparator.comparingDouble(Jump::magnitude).reversed());

        System.out.printf(Locale.ROOT,
                "=== V2 crust 跳变扫描 窗口 [%.0f..%.0f]×[%.0f..%.0f] wu  步长 %.2f wu  "
                        + "网格 %d×%d  采样点 %d ===%n",
                x0, x1, z0, z1, step, nx, nz, (long) nx * nz);
        System.out.printf(Locale.ROOT, "步长内 |Δcrust| > 0.05 的相邻对：%d ; > 0.10：%d ; > 0.02：%d%n",
                over05, over10, jumps.size());
        System.out.println("x0=区间起点格，z0=区间起点格；dx/dz 为沿 +x/+z 的相邻差；坐标单位 wu。");
        System.out.println();
        System.out.println("rank,x(wu),z(wu),crust,Δx,Δz,方向,"
                + "x2,z2,crust2,"
                + "dCrust1,dCrust2,sConv1,sConv2,sColl1,sColl2,wGate1,wGate2,"
                + "wDistConv1,wDistConv2,wDistColl1,wDistColl2,wDistDiv1,wDistDiv2,"
                + "comp1,comp2,margin1,margin2,div1,div2");
        int shown = Math.min(topN, jumps.size());
        for (int i = 0; i < shown; i++) {
            Jump j = jumps.get(i);
            boolean ax = j.alongX();
            double x2 = j.x() + (ax ? step : 0.0);
            double z2 = j.z() + (ax ? 0.0 : step);
            var f1 = field.feedbackDiagnostics(j.x() * hs, j.z() * hs);
            var f2 = field.feedbackDiagnostics(x2 * hs, z2 * hs);
            System.out.printf(Locale.ROOT,
                    "%d,%.1f,%.1f,%.5f,%.5f,%.5f,%s,%.1f,%.1f,%.5f,"
                            + "%.5f,%.5f,%.4f,%.4f,%.4f,%.4f,%.3f,%.3f,"
                            + "%.0f,%.0f,%.0f,%.0f,%.0f,%.0f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f%n",
                    i + 1, j.x(), j.z(), j.crust(), j.dx(), j.dz(), ax ? "+x" : "+z",
                    x2, z2, field.crust(x2 * hs, z2 * hs),
                    f1.dCrust(), f2.dCrust(), f1.strengthConv(), f2.strengthConv(),
                    f1.strengthCollision(), f2.strengthCollision(), f1.gate(), f2.gate(),
                    f1.distConv() * hs, f2.distConv() * hs, f1.distCollision() * hs,
                    f2.distCollision() * hs, f1.distDiv() * hs, f2.distDiv() * hs,
                    f1.compression(), f2.compression(),
                    f1.margin(), f2.margin(), f1.divergence(), f2.divergence());
        }
    }
}