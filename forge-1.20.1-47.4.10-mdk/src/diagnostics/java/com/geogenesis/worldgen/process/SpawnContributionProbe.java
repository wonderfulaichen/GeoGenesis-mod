package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.erosion.DropTrace;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Phase 0：侵蚀贡献分布测量（只读，不改产出）。
 *
 * <p><b>回答什么</b>：R005 要先知道"哪些滴贵、哪些滴对局部细节贡献低"，才决定是否值得做
 * C 尺度条件留样。本探针跑生产 {@link ParticleTile#buildTraced}，由 {@link DropTrace}
 * 收集每滴的出生特征与笔刷成本/贡献，输出分桶、集中度和离线留样粗算。</p>
 *
 * <p><b>边界</b>：只统计，不写高度；同一 seed/owner 的开/关结果逐位相同。
 * 离线留样只是粗筛——单滴贡献按出生点归属，不追踪其空间足迹，不能当效果验收。</p>
 *
 * <p>用法：{@code gradlew runSpawnContributionProbe -PprobeArgs="seed ox oz count qMin"}。</p>
 */
public final class SpawnContributionProbe {

    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int OX = 44976, OZ = -4128;
    /** 坡度桶上界（e/块）。 */
    private static final double[] SLOPE_EDGES = {0.05, 0.15, 0.30, 0.60};
    /** 降水桶上界（无降水单独一桶）。 */
    private static final double[] PRECIP_EDGES = {0.30, 0.70};
    /** 风化层桶上界（e）。 */
    private static final double[] REGOLITH_EDGES = {0.05, 0.20};

    private SpawnContributionProbe() { }

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = a.length >= 1 ? Long.parseLong(a[0]) : SEED;
        int ox = a.length >= 2 ? Integer.parseInt(a[1]) : OX;
        int oz = a.length >= 3 ? Integer.parseInt(a[2]) : OZ;
        int count = a.length >= 4 ? Math.max(1, Math.min(32, Integer.parseInt(a[3]))) : 4;
        float qMin = a.length >= 5 ? Float.parseFloat(a[4]) : 0.5f;

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, seed);
            List<Drop> drops = new ArrayList<>();
            try (BInputBlockCache cache = new BInputBlockCache(8192)) {
                for (int i = 0; i < count; i++) {
                    int x = ox + i * 48;
                    Collector collector = new Collector(drops, x, oz);
                    ErosionLedger ledger = new ErosionLedger();
                    long t0 = System.nanoTime();
                    ParticleTile.buildTraced(ctx, new TileGeometry.Owner(x, oz),
                            () -> false, ledger, collector);
                    long ms = (System.nanoTime() - t0) / 1_000_000L;
                    System.out.printf(Locale.ROOT,
                            "tile owner=%d,%d wallMs=%d drops=%d cells=%d abs=%.3f net=%.3f%n",
                            x, oz, ms, collector.drops, collector.cells,
                            collector.abs, collector.net);
                }
            }
            report(drops, seed, qMin);
        }
    }

    // ================= 收集 =================

    private record Drop(int scale, int iteration, int gx, int gz,
                        float slopeE, float precip, float regolith, float startH,
                        float hardness, float curvature,
                        long cells, double abs, double net, int steps,
                        long inCells, double inAbs, int distBucket, int maxDisp) { }

    /** 出生点距 owner 48² 的切比雪夫距离桶上界（wu）。 */
    private static final int[] DIST_EDGES = {0, 8, 16, 24, 32, 40, 48};

    private static final class Collector implements DropTrace {
        private final List<Drop> out;
        private final int ownerX, ownerZ;
        long drops, cells;
        double abs, net;

        Collector(List<Drop> out, int ownerX, int ownerZ) {
            this.out = out;
            this.ownerX = ownerX;
            this.ownerZ = ownerZ;
        }

        @Override
        public void drop(DropTrace.DropSample s) {
            int dx = Math.max(0, Math.max(ownerX - s.gx(), s.gx() - (ownerX + 47)));
            int dz = Math.max(0, Math.max(ownerZ - s.gz(), s.gz() - (ownerZ + 47)));
            int dist = Math.max(dx, dz);
            int bucket = DIST_EDGES.length;
            for (int i = 0; i < DIST_EDGES.length; i++) {
                if (dist <= DIST_EDGES[i]) { bucket = i; break; }
            }
            out.add(new Drop(s.scale(), s.iteration(), s.gx(), s.gz(),
                    s.slopeE(), s.precip(), s.regolithThickness(), s.startH(),
                    s.hardness(), s.curvature(),
                    s.brushCells(), s.brushAbs(), s.brushNet(), s.steps(),
                    s.insideCells(), s.insideAbs(), bucket, s.maxDisplacement()));
            drops++;
            cells += s.brushCells();
            abs += s.brushAbs();
            net += s.brushNet();
        }
    }

    // ================= 报告 =================

    private static void report(List<Drop> drops, long seed, float qMin) throws java.io.IOException {
        System.out.println();
        System.out.printf(Locale.ROOT, "=== 全局 drops=%d ===%n", drops.size());
        if (drops.isEmpty()) return;

        double totalAbs = 0, totalCells = 0;
        long totalSteps = 0;
        double touchedCells = 0, touchedAbs = 0, untouchedCells = 0, untouchedAbs = 0;
        long touchedDrops = 0;
        for (Drop d : drops) {
            totalAbs += d.abs();
            totalCells += d.cells();
            totalSteps += d.steps();
            if (d.inCells() > 0) {
                touchedDrops++;
                touchedCells += d.cells();
                touchedAbs += d.abs();
            } else {
                untouchedCells += d.cells();
                untouchedAbs += d.abs();
            }
        }
        System.out.printf(Locale.ROOT,
                "totalAbs=%.3f totalCells=%.0f avgSteps=%.2f gini=%.4f%n",
                totalAbs, totalCells, totalSteps / (double) drops.size(), gini(drops, totalAbs));
        topShare(drops, totalAbs);

        System.out.println();
        System.out.println("-- 按尺度 --");
        bucketBy(drops, 4, d -> d.scale(), new String[]{"C", "M", "F", "XS"});

        System.out.println();
        System.out.printf(Locale.ROOT, "-- 按坡度桶 (e/block, 上界=%s) --%n",
                Arrays.toString(SLOPE_EDGES));
        bucketBy(drops, SLOPE_EDGES.length + 1, d -> bin(d.slopeE(), SLOPE_EDGES), edgeLabel(SLOPE_EDGES));

        System.out.println();
        System.out.printf(Locale.ROOT, "-- 按降水桶 (上界=%s, -1=未启用) --%n",
                Arrays.toString(PRECIP_EDGES));
        bucketBy(drops, PRECIP_EDGES.length + 2, d -> d.precip() < 0 ? 0 : 1 + bin(d.precip(), PRECIP_EDGES),
                precipLabel());

        System.out.println();
        System.out.printf(Locale.ROOT, "-- 按风化层桶 (e, 上界=%s) --%n",
                Arrays.toString(REGOLITH_EDGES));
        bucketBy(drops, REGOLITH_EDGES.length + 1, d -> bin(d.regolith(), REGOLITH_EDGES),
                edgeLabel(REGOLITH_EDGES));

        System.out.println();
        System.out.println("-- 位移分布（出生点到轨迹最远点，wu） --");
        displacement(drops);

        System.out.println();
        System.out.printf(Locale.ROOT, "-- 按出生点距 owner 48² 的切比雪夫距离 (wu, 上界=%s) --%n",
                Arrays.toString(DIST_EDGES));
        bucketBy(drops, DIST_EDGES.length + 1, d -> d.distBucket(), distLabel());

        System.out.println();
        System.out.println("-- 按是否写入本 tile owner 48² --");
        System.out.printf(Locale.ROOT,
                "touched drops=%d (%.1f%%) cells=%.0f (%.1f%%) abs=%.3f (%.1f%%)%n",
                touchedDrops, pct(touchedDrops, drops.size()),
                touchedCells, pct(touchedCells, totalCells),
                touchedAbs, pct(touchedAbs, totalAbs));
        System.out.printf(Locale.ROOT,
                "never   drops=%d (%.1f%%) cells=%.0f (%.1f%%) abs=%.3f (%.1f%%)%n",
                drops.size() - touchedDrops, pct(drops.size() - touchedDrops, drops.size()),
                untouchedCells, pct(untouchedCells, totalCells),
                untouchedAbs, pct(untouchedAbs, totalAbs));

        System.out.println();
        System.out.printf(Locale.ROOT, "-- 离线留样粗算 qMin=%.2f（低坡度桶降采样，其余 q=1）--%n", qMin);
        replay(drops, seed, qMin, totalAbs, totalCells);
        dump(drops);
    }

    /** 可选逐滴 TSV（-Dgeogenesis.dumpDrops=相对路径，必须落在 build/ 下）。 */
    private static void dump(List<Drop> drops) throws java.io.IOException {
        String raw = System.getProperty("geogenesis.dumpDrops");
        if (raw == null) return;
        // 诊断输出只允许写 build/：规范化后校验前缀，拒绝 ../ 与绝对路径逃逸。
        java.nio.file.Path base = java.nio.file.Path.of("build").toAbsolutePath().normalize();
        java.nio.file.Path target = base.resolve(raw).normalize();
        if (!target.startsWith(base) || target.equals(base)) {
            throw new IllegalArgumentException("dumpDrops must resolve inside build/: " + raw);
        }
        java.nio.file.Files.createDirectories(target.getParent());
        try (var w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                java.nio.file.Files.newOutputStream(target), java.nio.charset.StandardCharsets.UTF_8))) {
            w.write("scale\tit\tgx\tgz\tslope\tprecip\tregolith\tstartH\thardness\tcurvature"
                    + "\tcells\tabs\tnet\tsteps\tinCells\tinAbs\tmaxDisp\tdist\n");
            for (Drop d : drops) {
                w.write(d.scale() + "\t" + d.iteration() + "\t" + d.gx() + "\t" + d.gz() + "\t"
                        + d.slopeE() + "\t" + d.precip() + "\t" + d.regolith() + "\t" + d.startH() + "\t"
                        + d.hardness() + "\t" + d.curvature() + "\t"
                        + d.cells() + "\t" + d.abs() + "\t" + d.net() + "\t" + d.steps() + "\t"
                        + d.inCells() + "\t" + d.inAbs() + "\t" + d.maxDisp() + "\t" + d.distBucket() + "\n");
            }
        }
        System.out.println("drops dumped: " + target);
    }

    /** 按一个维度分桶并打印成本/贡献。 */
    private static void bucketBy(List<Drop> drops, int buckets,
                                 java.util.function.ToIntFunction<Drop> fn, String[] labels) {
        long[] n = new long[buckets];
        double[] cells = new double[buckets];
        double[] abs = new double[buckets];
        double[] net = new double[buckets];
        double totalAbs = 0;
        for (Drop d : drops) {
            int b = Math.max(0, Math.min(buckets - 1, fn.applyAsInt(d)));
            n[b]++;
            cells[b] += d.cells();
            abs[b] += d.abs();
            net[b] += d.net();
            totalAbs += d.abs();
        }
        for (int b = 0; b < buckets; b++) {
            if (n[b] == 0) continue;
            String label = labels != null && b < labels.length ? labels[b] : "b" + b;
            System.out.printf(Locale.ROOT,
                    "  %-14s drops=%7d cells=%12.0f abs=%10.3f net=%9.3f abs/cell=%.3e absShare=%5.1f%%%n",
                    label, n[b], cells[b], abs[b], net[b],
                    cells[b] > 0 ? abs[b] / cells[b] : 0, pct(abs[b], totalAbs));
        }
    }

    /**
     * 离线重放：低坡度桶（坡度 &lt; 0.05）按 qMin 保留，其余全保留；
     * 保留滴按 1/q 加权。输出保留笔刷格数比例（≈CPU 上限）与加权贡献偏差。
     */
    private static void replay(List<Drop> drops, long seed, float qMin, double totalAbs, double totalCells) {
        double keptCells = 0, keptAbsWeighted = 0, keptAbsRaw = 0;
        double baseLowAbs = 0;
        int kept = 0;
        for (Drop d : drops) {
            boolean lowSlope = d.slopeE() < SLOPE_EDGES[0];
            float q = lowSlope ? qMin : 1f;
            if (lowSlope) baseLowAbs += d.abs();
            float r = hash01(seed, d.gx(), d.gz(), d.scale(), d.iteration());
            if (r < q) {
                kept++;
                keptCells += d.cells();
                keptAbsWeighted += d.abs() / q;
                keptAbsRaw += d.abs();
            }
        }
        System.out.printf(Locale.ROOT,
                "  keptDrops=%d (%.1f%%) keptCells=%.0f (%.1f%%)%n",
                kept, pct(kept, drops.size()), keptCells, pct(keptCells, totalCells));
        System.out.printf(Locale.ROOT,
                "  abs raw=%.3f weighted=%.3f (偏差 %+.2f%%) | 低坡度原始 abs=%.3f%n",
                keptAbsRaw, keptAbsWeighted,
                totalAbs > 0 ? (keptAbsWeighted - totalAbs) / totalAbs * 100 : 0,
                baseLowAbs);
    }

    /** 贡献集中度：按滴 abs 升序算 Gini。 */
    private static double gini(List<Drop> drops, double totalAbs) {
        if (totalAbs <= 0) return 0;
        double[] v = drops.stream().mapToDouble(Drop::abs).sorted().toArray();
        double sum = 0;
        for (int i = 0; i < v.length; i++) sum += (i + 1) * v[i];
        int n = v.length;
        return (2 * sum) / (n * totalAbs) - (n + 1.0) / n;
    }

    /** top-1%/5%/10% 液滴贡献占比（按 abs 降序）。 */
    private static void topShare(List<Drop> drops, double totalAbs) {
        if (totalAbs <= 0) return;
        double[] v = drops.stream().mapToDouble(Drop::abs).sorted().toArray();
        int n = v.length;
        for (double f : new double[]{0.01, 0.05, 0.10}) {
            int k = Math.max(1, (int) Math.ceil(n * f));
            double s = 0;
            for (int i = n - k; i < n; i++) s += v[i];
            System.out.printf(Locale.ROOT, "top%.0f%% share=%.1f%%%n", f * 100, pct(s, totalAbs));
        }
    }

    // ================= 工具 =================

    private static int bin(double v, double[] edges) {
        for (int i = 0; i < edges.length; i++) if (v < edges[i]) return i;
        return edges.length;
    }

    private static String[] edgeLabel(double[] edges) {
        String[] out = new String[edges.length + 1];
        out[0] = "<" + edges[0];
        for (int i = 1; i < edges.length; i++) out[i] = "<" + edges[i];
        out[edges.length] = ">=" + edges[edges.length - 1];
        return out;
    }

    private static String[] precipLabel() {
        return new String[]{"none", "<0.30", "<0.70", ">=0.70"};
    }

    private static String[] distLabel() {
        String[] out = new String[DIST_EDGES.length + 1];
        out[0] = "0(inside)";
        for (int i = 1; i < DIST_EDGES.length; i++) out[i] = "<=" + DIST_EDGES[i];
        out[DIST_EDGES.length] = ">" + DIST_EDGES[DIST_EDGES.length - 1];
        return out;
    }

    /** 位移分位（总体 + 按尺度），并给出能覆盖 P99 的建议 halo 下界。 */
    private static void displacement(List<Drop> drops) {
        overallDisplacement(drops, "all");
        for (int s = 0; s < 4; s++) {
            final int sc = s;
            List<Drop> sub = drops.stream().filter(d -> d.scale() == sc).toList();
            if (!sub.isEmpty()) overallDisplacement(sub, new String[]{"C", "M", "F", "XS"}[s]);
        }
    }

    private static void overallDisplacement(List<Drop> drops, String label) {
        int[] v = drops.stream().mapToInt(Drop::maxDisp).sorted().toArray();
        if (v.length == 0) return;
        int p50 = v[(int) (v.length * 0.50)], p90 = v[(int) (v.length * 0.90)];
        int p99 = v[Math.min(v.length - 1, (int) (v.length * 0.99))];
        System.out.printf(Locale.ROOT,
                "  %-4s n=%6d p50=%3d p90=%3d p99=%3d max=%3d  (halo≥p99+brushR 才安全)%n",
                label, v.length, p50, p90, p99, v[v.length - 1]);
    }

    private static double pct(double part, double total) {
        return total > 0 ? part / total * 100 : 0;
    }

    /** 与生产不同盐的世界坐标 hash，仅用于离线留样模拟。 */
    private static float hash01(long seed, int gx, int gz, int scale, int iteration) {
        long z = seed
                ^ (gx * 0x9E3779B97F4A7C15L)
                ^ (gz * 0xC2B2AE3D27D4EB4FL)
                ^ ((long) scale * 0x165667B19E3779F9L)
                ^ ((long) iteration * 0x27D4EB2F165667C5L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        return (z >>> 40) / (float) (1 << 24);
    }

    private static ProcessContext context(TerrainProbeConfig config, long seed) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(seed, "spawn-contribution", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:spawn-contribution", profile);
        return new ProcessContext(def);
    }
}
