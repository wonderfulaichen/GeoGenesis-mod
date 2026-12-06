package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * V2 地形横断面探针（2026-12-06；同日扩展为「山麓归因」版）。
 *
 * <p>沿两点连线逐点采样<b>生产路径</b>（{@link MorphTerrainSampler#sampleColumn} 与
 * {@link MorphTerrainSampler#terrainComponents}），把最终 Y 拆成四段可加项：</p>
 *
 * <pre>
 *   Y = Y_ramp + Y_belt + Y_morph + Y_ocean
 *   Y_ramp  = H(rampE)                        基面（不含构造带）
 *   Y_belt  = H(eBase) − H(rampE)             构造带基底项
 *   Y_morph = H(eBase + landEff) − H(eBase)   Morph 局部项（已乘 landWeight）
 *   Y_ocean = Y − H(eBase + landEff)          海侧/混合余项
 * </pre>
 *
 * <p>同时输出生产同一点、同一骨架的 {@code distConv / distDiv / distRaw}（块），
 * 用来判断「名义 760 格包络」在真实空间里到底走了多宽。另给两个单因素反事实：</p>
 * <ul>
 *   <li>{@code Ynobelt = H(e − beltE)}：只去掉构造基底带，其余输入原样；</li>
 *   <li>{@code Ynomorph = H(e − landEffE)}：只去掉 Morph 局部项。</li>
 * </ul>
 *
 * <p>末行汇总：构造基底项与 Morph 项各自的 10%–90% 退场宽度（按真实方块弧长）、
 * 最大分量坡度、最大二阶差分。用于回答「肩线是谁造成的、有多宽」。</p>
 *
 * <p>用法：{@code gradlew runV2SlopeSectionProbe -PprobeArgs="x0,z0,x1,z1,steps[,profileId]"}（wu）。</p>
 */
public final class V2SlopeSectionProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private V2SlopeSectionProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        // 兼容两种传参：单个逗号串（"x0,z0,x1,z1,steps"）或 Gradle 逗号拆分后的多个参数。
        String[] a = args.length >= 4 ? args : args[0].split(",");
        double x0 = Double.parseDouble(a[0]);
        double z0 = Double.parseDouble(a[1]);
        double x1 = Double.parseDouble(a[2]);
        double z1 = Double.parseDouble(a[3]);
        int steps = a.length > 4 ? Integer.parseInt(a[4]) : 60;
        String profileId = a.length > 5 ? a[5] : HeightProfile.V2_ID;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();   // 读真实 toml（与出图探针同口径）
            config.printSummary(SEED);
            System.out.printf(Locale.ROOT,
                    "JVM: baseProvider=%s v2Envelope=%s v2TypeBias=%s v2SiteTypes=%s "
                            + "tectonicFeatures=%s tectonicTrend=%s%n",
                    System.getProperty("geogenesis.baseProvider", "<profile>"),
                    System.getProperty("geogenesis.v2Envelope", "true"),
                    System.getProperty("geogenesis.v2TypeBias", "true"),
                    System.getProperty("geogenesis.v2SiteTypes", "false"),
                    System.getProperty("geogenesis.tectonicFeatures", "true"),
                    System.getProperty("geogenesis.tectonicTrend", "true"));

            MorphTerrainSampler sampler = new MorphTerrainSampler(
                    SEED, params, HeightProfile.fromId(profileId));
            if (!sampler.usesV2BaseProvider()) {
                throw new IllegalStateException("本探针要求 V2 整体层：profile 应为 v2-512，"
                        + "或显式 -Dgeogenesis.baseProvider=v2");
            }
            HeightCurve curve = sampler.heightCurve();
            double hs = params.horizontalScale();
            // 布局（与采样器内部同一骨架参数）：定位「距离包络」这类硬切来源。
            TectonicField tectonic = new TectonicField(SEED, params,
                    TectonicField.Parameters.V2_REFERENCE);
            com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain v2 =
                    new com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain(SEED, tectonic, hs);

            int n = Math.max(2, steps);
            double[] arc = new double[n];        // 真实弧长（块）
            double[] belt = new double[n];       // 构造基底项（e）
            double[] morph = new double[n];      // Morph 局部项 × landWeight（e）
            double[] y = new double[n];          // 最终 Y
            double[] yBelt = new double[n];      // 构造基底项的 Y 贡献
            double[] yMorph = new double[n];     // Morph 项的 Y 贡献

            System.out.println("t,x(wu),z(wu),Y,h,region,eBase,landLocal,e,orogen,collision,rift,"
                    + "beltE,select,alpha,dom,active,w1,w2,type,ΔY/step,ds,slopeDeg,"
                    + "rampE,landW,landEffE,oceanEffE,Yramp,Ybelt,Ymorph,Yocean,"
                    + "Ynobelt,Ynomorph,distConvBlk,distDivBlk,distRawBlk,convRaw,"
                    + "distConvDirBlk,distDivDirBlk");
            double prevY = Double.NaN;
            double prevX = Double.NaN;
            double prevZ = Double.NaN;
            double prevSlope = Double.NaN;
            double maxD2 = 0.0;
            double totalArc = 0.0;
            double sumAbs = 0.0;
            for (int i = 0; i < n; i++) {
                double t = i / (double) (n - 1);
                double x = x0 + (x1 - x0) * t;
                double z = z0 + (z1 - z0) * t;
                BaseColumn c = sampler.sampleColumn(x, z);
                var comps = sampler.terrainComponents(x, z);
                var ls = sampler.landField().sample(x, z);
                double eBase = comps.base().eBase();
                double landW = comps.landWeight();
                double landEff = landW * comps.landLocalE();
                double oceanEff = c.e - eBase - landEff;

                // 构造基底项：生产 V2 路径上 ramp 与 belt 都是米制、正部经 toE 线性映射
                // （belt ≤ 831 m、ramp ≤ 560 m，合计远低于 4500 m 标定点 ⇒ 无钳制）。
                double bx = x * hs;
                double bz = z * hs;
                double crust = v2.crustField().crust(bx, bz);
                var layout = v2.tectonicLayout(crust, bx, bz);
                double beltE = v2.baseComponents(crust, bx, bz).belt() / v2.METRES_PER_E;
                double rampE = eBase - beltE;
                double yRamp = curve.heightFromE(rampE);
                double yBase = curve.heightFromE(eBase);
                double yLand = curve.heightFromE(eBase + landEff);
                double yBeltContrib = yBase - yRamp;
                double yMorphContrib = yLand - yBase;
                double yOcean = curve.heightFromE(c.e) - yLand;

                TectonicField.Sample ts = tectonic.sample(x, z);

                double dx = Double.isNaN(prevX) ? 0.0 : (x - prevX) * hs;
                double dz = Double.isNaN(prevZ) ? 0.0 : (z - prevZ) * hs;
                double ds = Math.hypot(dx, dz);
                double dY = Double.isNaN(prevY) ? 0.0 : curve.heightFromE(c.e) - prevY;
                double slope = ds > 1e-9 ? Math.toDegrees(Math.atan(dY / ds)) : 0.0;
                if (!Double.isNaN(prevSlope) && ds > 1e-9) {
                    double d2 = Math.abs(slope - prevSlope) / ds;
                    maxD2 = Math.max(maxD2, d2);
                }
                if (!Double.isNaN(prevY)) {
                    sumAbs += Math.abs(dY);
                }
                arc[i] = Double.isNaN(prevX) ? 0.0 : totalArc + ds;
                if (!Double.isNaN(prevX)) totalArc = arc[i];
                belt[i] = beltE;
                morph[i] = landEff;
                y[i] = curve.heightFromE(c.e);
                yBelt[i] = yBeltContrib;
                yMorph[i] = yMorphContrib;

                int top = 0;
                double[] w = ls.weight();
                for (int k = 1; k < w.length; k++) if (w[k] > w[top]) top = k;
                double w1 = w[top];
                double w2 = 0.0;
                for (int k = 0; k < w.length; k++) if (k != top) w2 = Math.max(w2, w[k]);

                System.out.printf(Locale.ROOT,
                        "%.3f,%.1f,%.1f,%.2f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,"
                                + "%.3f,%.3f,%d,%d,%.3f,%.3f,%s,%.3f,%.2f,%.2f,%.4f,%.3f,%.4f,"
                                + "%.4f,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.1f,%.1f,%.1f,%.4f,%.1f,%.1f%n",
                        t, x, z, y[i], ls.coveredHeight(), ls.regionHeight(), eBase,
                        comps.landLocalE(), c.e, layout.orogen(), layout.collision(),
                        layout.rift(), beltE, ls.mask(), ls.alpha(), top, ls.activeEntries(),
                        w1, w2, c.terrainType, dY, ds, slope,
                        rampE, landW, landEff, oceanEff, yRamp, yBeltContrib,
                        yMorphContrib, yOcean,
                        curve.heightFromE(c.e - beltE), curve.heightFromE(c.e - landEff),
                        ts.distConv() * hs, ts.distDiv() * hs, ts.distRaw() * hs, ts.convRaw(),
                        ts.distConvDirect() * hs, ts.distDivDirect() * hs);

                prevX = x;
                prevZ = z;
                prevY = curve.heightFromE(c.e);
                prevSlope = slope;
            }

            double stepWu = Math.hypot(x1 - x0, z1 - z0);
            double meanSlope = Math.toDegrees(Math.atan((sumAbs / (n - 1))
                    / Math.max(1e-9, (stepWu * hs) / (n - 1))));
            System.out.printf(Locale.ROOT,
                    "=== 段长 %.1f wu（%.1f 格）/ %d 步；平均坡度 %.1f°；最大斜率变化 |Δslope|/ds=%.4f°/格%n",
                    stepWu, stepWu * hs, n, meanSlope, maxD2);

            // —— 分项退场宽度（右支：从峰值向断面终点） ——
            widthLine("构造基底", belt, arc, n);
            widthLine("Morph局部", morph, arc, n);
            widthLine("Y贡献·构造", yBelt, arc, n);
            widthLine("Y贡献·Morph", yMorph, arc, n);
            derivativeLine("构造", yBelt, arc, n);
            derivativeLine("Morph", yMorph, arc, n);
            derivativeLine("合计Y", y, arc, n);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * 打印某分项从峰值向右的 90% / 50% / 10% / 1% 退场位置与宽度（按真实弧长，块）。
     * 用相邻点线性插值，避免采样步长直接决定读数。
     *
     * <p>以断面末尾 5% 点的中位数为「带外背景」：Morph 项即使构造影响归零，仍含
     * 类型场自身的低地起伏（约 2~5 格），不减掉这个基线会把退场宽度误判为 censored。</p>
     */
    private static void widthLine(String label, double[] v, double[] arc, int n) {
        double[] tail = new double[Math.max(3, n / 20)];
        for (int k = 0; k < tail.length; k++) {
            tail[k] = v[n - 1 - k];
        }
        java.util.Arrays.sort(tail);
        double baseline = tail[tail.length / 2];
        int imax = 0;
        double peak = 0.0;
        for (int i = 0; i < n; i++) {
            double a = Math.abs(v[i] - baseline);
            if (a > peak) {
                peak = a;
                imax = i;
            }
        }
        if (peak <= 1e-9) {
            System.out.printf(Locale.ROOT, "[退场] %-10s 峰值≈0（无明显分项）%n", label);
            return;
        }
        double s90 = crossing(v, baseline, arc, n, imax, peak * 0.90);
        double s50 = crossing(v, baseline, arc, n, imax, peak * 0.50);
        double s10 = crossing(v, baseline, arc, n, imax, peak * 0.10);
        double s01 = crossing(v, baseline, arc, n, imax, peak * 0.01);
        System.out.printf(Locale.ROOT,
                "[退场] %-10s 峰值 %.4f（背景 %.4f）@ i=%d (s=%.0f 格)  s90=%.0f  s50=%.0f"
                        + "  s10=%.0f  s1=%.0f  ⇒ 90–10%% 宽 %.0f 格（50%% 宽 %.0f 格）%n",
                label, v[imax], baseline, imax, arc[imax],
                Double.isNaN(s90) ? Double.NaN : s90 - arc[imax],
                Double.isNaN(s50) ? Double.NaN : s50 - arc[imax],
                Double.isNaN(s10) ? Double.NaN : s10 - arc[imax],
                Double.isNaN(s01) ? Double.NaN : s01 - arc[imax],
                (Double.isNaN(s90) || Double.isNaN(s10)) ? Double.NaN : Math.abs(s10 - s90),
                (Double.isNaN(s50)) ? Double.NaN : Math.abs(s50 - arc[imax]));
    }

    /** 从 imax 向右找到首次跌破（相对背景的）阈值的位置（线性插值），返回弧长。 */
    private static double crossing(double[] v, double baseline, double[] arc, int n, int imax,
                                   double threshold) {
        for (int i = imax + 1; i < n; i++) {
            double a = Math.abs(v[i] - baseline);
            if (a <= threshold) {
                double p = Math.abs(v[i - 1] - baseline);
                double denom = p - a;
                double f = denom > 1e-12 ? (p - threshold) / denom : 0.0;
                f = Math.max(0.0, Math.min(1.0, f));
                return arc[i - 1] + (arc[i] - arc[i - 1]) * f;
            }
        }
        return Double.NaN;
    }

    /** 打印分项沿剖面每格的最大斜率（格/格）及位置。 */
    private static void derivativeLine(String label, double[] v, double[] arc, int n) {
        double max = 0.0;
        int at = 0;
        for (int i = 1; i < n; i++) {
            double ds = arc[i] - arc[i - 1];
            if (ds <= 1e-9) continue;
            double slope = Math.abs((v[i] - v[i - 1]) / ds);
            if (slope > max) {
                max = slope;
                at = i;
            }
        }
        System.out.printf(Locale.ROOT,
                "[坡度] %-10s max|dY/ds|=%.3f 格/格（%.1f°）@ s=%.0f 格%n",
                label, max, Math.toDegrees(Math.atan(max)), arc[at]);
    }
}