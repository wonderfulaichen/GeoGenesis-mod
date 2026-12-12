package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.process.ProcessRuntime;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * W2 后半：中心线侧移的 A/B（诊断）。
 *
 * <p>消费生产 {@link ModelHydrologyProvider} 的 region 求解与 {@code shape()} 折线
 * （{@code shapedNodesWorldForProbe}），把每条折线的世界坐标逐点写出：</p>
 * <ul>
 *   <li>同一窗口分别在 {@code -Dgeogenesis.riverMeander=true|false} 两个 JVM 里跑；</li>
 *   <li>两次输出的节点数应完全相同（迁移只挪内部点，不增删节点）；</li>
 *   <li>逐点对比可验证：端点逐位相同、内部点位移 ≤ {@link RiverMeanderMigration#AMP}、
 *       曲率/弯曲度上升。</li>
 * </ul>
 * <p>用法：{@code gradlew runRiverMeanderProbe [-Dgeogenesis.riverMeander=true]
 * -PprobeArgs="cx,cz,tag"}（cx/cz 为 wu）。</p>
 */
public final class RiverMeanderProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 22500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -2050;
        String tag = a.length >= 3 ? a[2] : (RiverMeanderMigration.ENABLED ? "on" : "off");
        System.setProperty("java.awt.headless", "true");

        if (!syntheticSelfCheck()) {
            System.out.println("RIVER MEANDER FAIL (synthetic)");
            System.exit(2);
        }

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            try (ProcessRuntime runtime = new ProcessRuntime(ctx,
                    new ProcessRuntime.Budget(8, 512, 2048));
                 ProcessModelTerrainInput input = new ProcessModelTerrainInput(runtime)) {
                double hs = input.params().horizontalScale();
                int bcx = (int) Math.round(cx * hs), bcz = (int) Math.round(cz * hs);
                var provider = new ModelHydrologyProvider(input, ctx.definition().seed());
                var pipe = provider.pipeForProbe(bcx, bcz);           // region 求解（冷启动较慢）
                double[][] nodes = provider.shapedNodesWorldForProbe(bcx, bcz);

                StringBuilder text = new StringBuilder();
                text.append(String.format(Locale.ROOT,
                        "arm=%s enabled=%b windowWU=%d,%d blockCenter=%d,%d polylines=%d%n",
                        tag, RiverMeanderMigration.ENABLED, cx, cz, bcx, bcz, nodes.length));
                StringBuilder dump = new StringBuilder();
                long endpointHash = 17;
                double sinuositySum = 0, lengthSum = 0;
                int polylines = 0, totalNodes = 0, moved = 0;
                double maxDev = 0;
                for (int i = 0; i < nodes.length; i++) {
                    double[] pts = nodes[i];
                    int n = pts.length / 2;
                    if (n < 2) continue;
                    polylines++;
                    totalNodes += n;
                    dump.append("poly ").append(i).append(" n=").append(n).append('\n');
                    double length = 0;
                    for (int k = 0; k < n; k++) {
                        dump.append(String.format(Locale.ROOT, "%.4f %.4f%n", pts[2 * k], pts[2 * k + 1]));
                        if (k > 0) length += Math.hypot(pts[2 * k] - pts[2 * k - 2],
                                pts[2 * k + 1] - pts[2 * k - 1]);
                    }
                    double chord = Math.hypot(pts[2 * n - 2] - pts[0], pts[2 * n - 1] - pts[1]);
                    sinuositySum += chord > 1e-6 ? length / chord : 1.0;
                    lengthSum += length;
                    endpointHash = 31 * endpointHash + Double.hashCode(pts[0]);
                    endpointHash = 31 * endpointHash + Double.hashCode(pts[1]);
                    endpointHash = 31 * endpointHash + Double.hashCode(pts[2 * n - 2]);
                    endpointHash = 31 * endpointHash + Double.hashCode(pts[2 * n - 1]);
                }
                text.append(String.format(Locale.ROOT,
                        "polylines(n>=2)=%d totalNodes=%d endpointHash=%016x%n"
                                + "sinuosity sum=%.4f mean=%.4f totalLength=%.1f%n",
                        polylines, totalNodes, endpointHash, sinuositySum,
                        sinuositySum / Math.max(1, polylines), lengthSum));
                // 与另一臂的节点文件逐点对比由外部脚本完成（本探针只保证格式稳定）。
                File out = ProbePaths.outputDir("build/river-meander");
                Files.writeString(out.toPath().resolve("nodes-" + tag + ".txt"), dump.toString());
                Files.writeString(out.toPath().resolve("summary-" + tag + ".txt"), text.toString());
                System.out.print(text);
                System.out.println("nodes -> build/river-meander/nodes-" + tag + ".txt");
                // 引用一次 pipe 的规模，确认这次是生产管线而不是空窗。
                System.out.println("pipe=" + HydrologyPipeline.summarize(pipe));
            }
        }
        System.out.println("RIVER MEANDER PASS");
    }

    /** 合成自检：端点钉死、位移上限、平坦/谷壁两床的响应差异、关闭时逐位不变。 */
    private static boolean syntheticSelfCheck() {
        final int nx = 128, nz = 128, step = 2, ox = 0, oz = 0;
        int n = 300;
        double[] x = new double[n], z = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = 10.0 + i;
            z[i] = 64.0;
        }
        DeterministicSkeleton.Shaped line = newShaped(x, z);
        double[] flat = new double[nx * nz];
        java.util.Arrays.fill(flat, 70.0);
        // 谷壁床：z>64 一侧每格抬 0.8 块（3 格到 +2.4），谷宽只有约 6 块。
        double[] walled = flat.clone();
        for (int gx = 0; gx < nx; gx++) for (int gz = 0; gz < nz; gz++) {
            double wz = oz + gz * step;
            if (wz > 64.0) walled[gx * nz + gz] = 70.0 + Math.min(3.0, (wz - 64.0) * 0.8);
        }
        var off = RiverMeanderMigration.apply(java.util.List.of(line), flat, ox, oz, step, nx, nz, false);
        if (!same(off.get(0), line)) return false;                       // 关闭 = 逐位不变
        var flatRun = RiverMeanderMigration.apply(java.util.List.of(line), flat, ox, oz, step, nx, nz, true).get(0);
        var wallRun = RiverMeanderMigration.apply(java.util.List.of(line), walled, ox, oz, step, nx, nz, true).get(0);
        if (flatRun.size() != n || wallRun.size() != n) return false;
        if (!sameEndpoints(flatRun, line) || !sameEndpoints(wallRun, line)) return false;
        double maxDev = 0, wallDev = 0, sumDev = 0;
        for (int i = 1; i < n - 1; i++) {
            double d = Math.hypot(flatRun.x[i] - x[i], flatRun.z[i] - z[i]);
            maxDev = Math.max(maxDev, d);
            sumDev += d;
            wallDev += Math.hypot(wallRun.x[i] - x[i], wallRun.z[i] - z[i]);
        }
        if (maxDev > RiverMeanderMigration.AMP + 1e-6) return false;     // 有界
        if (!(sumDev > 10.0)) return false;                              // 平坦床确实动了
        if (!(sumDev > wallDev * 1.15)) return false;                    // 谷壁床被明显收幅
        System.out.printf(Locale.ROOT,
                "synthetic: flat maxDev=%.3f sumDev=%.2f | wall sumDev=%.2f (corridor guard)%n",
                maxDev, sumDev, wallDev);
        return true;
    }

    private static DeterministicSkeleton.Shaped newShaped(double[] x, double[] z) {
        // Shaped 的构造是包内可见的；本探针与骨架同包。
        return new DeterministicSkeleton.Shaped(x, z);
    }

    private static boolean same(DeterministicSkeleton.Shaped a, DeterministicSkeleton.Shaped b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (Double.doubleToRawLongBits(a.x[i]) != Double.doubleToRawLongBits(b.x[i])) return false;
            if (Double.doubleToRawLongBits(a.z[i]) != Double.doubleToRawLongBits(b.z[i])) return false;
        }
        return true;
    }

    private static boolean sameEndpoints(DeterministicSkeleton.Shaped a, DeterministicSkeleton.Shaped b) {
        int n = a.size();
        return Double.doubleToRawLongBits(a.x[0]) == Double.doubleToRawLongBits(b.x[0])
                && Double.doubleToRawLongBits(a.z[0]) == Double.doubleToRawLongBits(b.z[0])
                && Double.doubleToRawLongBits(a.x[n - 1]) == Double.doubleToRawLongBits(b.x[n - 1])
                && Double.doubleToRawLongBits(a.z[n - 1]) == Double.doubleToRawLongBits(b.z[n - 1]);
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "river-meander-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:river-meander", profile);
        return new ProcessContext(def);
    }
}
