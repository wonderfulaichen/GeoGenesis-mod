package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * V2 地形折痕扫描（2026-12-06）：在 2D 窗口内按二阶差分找「斜率突变线」。
 *
 * <p>与 {@link V2CrustJumpScanProbe} 分工：那个找<b>高度跳变</b>（悬崖）；
 * 本探针找<b>连续但斜率折转</b>的折痕（域扭曲折叠、线性窗口边、clamp 边）。
 * 判据 {@code |Y[x+1]-2Y[x]+Y[x-1]| / step²} 对折痕敏感、对缓坡不敏感。</p>
 *
 * <p>用法：{@code gradlew runV2CreaseScanProbe -PprobeArgs="x0,z0,x1,z1,stepWu[,topN]"}（wu）。</p>
 */
public final class V2CreaseScanProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private V2CreaseScanProbe() {
    }

    private record Crease(double x, double z, double y, double curvature, double slopeX, double slopeZ) {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        String[] a = args.length >= 4 ? args : args[0].split(",");
        double x0 = Double.parseDouble(a[0]);
        double z0 = Double.parseDouble(a[1]);
        double x1 = Double.parseDouble(a[2]);
        double z1 = Double.parseDouble(a[3]);
        double step = a.length > 4 ? Double.parseDouble(a[4]) : 1.0;
        int topN = a.length > 5 ? Integer.parseInt(a[5]) : 30;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            run(x0, z0, x1, z1, Math.max(0.25, step), topN, config.params());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void run(double x0, double z0, double x1, double z1, double step, int topN,
                            TerrainParams params) {
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params,
                HeightProfile.fromId(HeightProfile.V2_ID));
        if (!sampler.usesV2BaseProvider()) {
            throw new IllegalStateException("本探针要求 V2 整体层（profile=v2-512 或 baseProvider=v2）");
        }
        HeightCurve curve = sampler.heightCurve();
        int nx = (int) Math.floor((x1 - x0) / step) + 1;
        int nz = (int) Math.floor((z1 - z0) / step) + 1;
        double[][] y = new double[nx][nz];
        for (int ix = 0; ix < nx; ix++) {
            double x = x0 + ix * step;
            for (int iz = 0; iz < nz; iz++) {
                double z = z0 + iz * step;
                BaseColumn c = sampler.sampleColumn(x, z);
                y[ix][iz] = curve.heightFromE(c.e);
            }
        }
        List<Crease> list = new ArrayList<>();
        double s2 = step * step;
        for (int ix = 1; ix + 1 < nx; ix++) {
            for (int iz = 1; iz + 1 < nz; iz++) {
                double cx = Math.abs(y[ix + 1][iz] - 2 * y[ix][iz] + y[ix - 1][iz]) / s2;
                double cz = Math.abs(y[ix][iz + 1] - 2 * y[ix][iz] + y[ix][iz - 1]) / s2;
                double k = Math.max(cx, cz);
                if (k > 0.02) {
                    double sx = (y[ix + 1][iz] - y[ix - 1][iz]) / (2 * step);
                    double sz = (y[ix][iz + 1] - y[ix][iz - 1]) / (2 * step);
                    list.add(new Crease(x0 + ix * step, z0 + iz * step, y[ix][iz], k, sx, sz));
                }
            }
        }
        list.sort(Comparator.comparingDouble(Crease::curvature).reversed());
        System.out.printf(Locale.ROOT,
                "=== V2 折痕扫描 窗口 [%.0f..%.0f]×[%.0f..%.0f] wu 步长 %.2f 网格 %d×%d 点 %d ===%n",
                x0, x1, z0, z1, step, nx, nz, (long) nx * nz);
        System.out.printf(Locale.ROOT, "|二阶差分| > 0.02 的点：%d（列前 %d）%n", list.size(),
                Math.min(topN, list.size()));
        System.out.println("rank,x(wu),z(wu),Y,curv(格/格²),slopeX,slopeZ,slopeMag");
        for (int i = 0; i < Math.min(topN, list.size()); i++) {
            Crease c = list.get(i);
            System.out.printf(Locale.ROOT, "%d,%.1f,%.1f,%.2f,%.4f,%.4f,%.4f,%.4f%n",
                    i + 1, c.x(), c.z(), c.y(), c.curvature(), c.slopeX(), c.slopeZ(),
                    Math.hypot(c.slopeX(), c.slopeZ()));
        }
        // 折痕点的条目权重（诊断：定位是哪条配方/哪个权重在折）
        for (int i = 0; i < Math.min(5, list.size()); i++) {
            Crease c = list.get(i);
            double[] w = sampler.landField().entryWeightsAt(c.x(), c.z());
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < w.length; k++) {
                if (w[k] > 1e-4) {
                    sb.append(String.format(Locale.ROOT, " %d=%.4f", k, w[k]));
                }
            }
            double mask = sampler.landField().mask(c.x(), c.z());
            var ls = sampler.landField().sample(c.x(), c.z());
            System.out.printf(Locale.ROOT,
                    "w@%.1f,%.1f:%s | mask=%.4f alpha=%.4f region=%.4f covered=%.4f%n",
                    c.x(), c.z(), sb, mask, ls.alpha(), ls.regionHeight(), ls.coveredHeight());
        }
        // 掩码二阶差分扫描（同窗、同步长）：定位「Y 形折痕」是否来自 WorleyEdgeAdd 的
        // order-2 折线（d2=d3），它经 overlay alpha 放大成高度折痕。
        double maxMaskD2 = 0.0;
        double mx = 0.0, mz = 0.0;
        for (int ix = 1; ix + 1 < nx; ix++) {
            for (int iz = 1; iz + 1 < nz; iz++) {
                double x = x0 + ix * step;
                double z = z0 + iz * step;
                double m0 = sampler.landField().mask(x - step, z);
                double m1 = sampler.landField().mask(x, z);
                double m2 = sampler.landField().mask(x + step, z);
                double k = Math.abs(m2 - 2 * m1 + m0) / s2;
                if (k > maxMaskD2) {
                    maxMaskD2 = k;
                    mx = x;
                    mz = z;
                }
            }
        }
        System.out.printf(Locale.ROOT,
                "mask 最大二阶差分 %.4f @ (%.1f,%.1f)；对应高度曲率 %.4f%n",
                maxMaskD2, mx, mz, sampler.landField().mask(mx, mz));
    }
}