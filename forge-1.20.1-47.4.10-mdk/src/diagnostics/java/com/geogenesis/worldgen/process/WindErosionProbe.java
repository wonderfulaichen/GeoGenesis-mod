package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.diagnostics.ShRender;
import com.geogenesis.worldgen.surface.SurfaceCover;
import com.geogenesis.worldgen.surface.SurfaceHalo;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.WindErosion;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * S2.5c：生产 SurfaceTile 上的风蚀 A/B（材料 only；不改地形高度）。
 *
 * <p>消费生产 {@link ParticleTile}（含 SurfaceTile），不自己重跑地形。k×k 个 owner 拼成
 * 一张图：同时看风带形态与 owner 边界有无网格感。每个参数组都从同一份构建态恢复后再跑。</p>
 *
 * <p>用法：{@code gradlew runWindErosionProbe -Dgeogenesis.surfaceTile=true
 * -PprobeArgs="cx,cz,k,tag"}。带 {@code -Dgeogenesis.windErosion=true} 时 SurfaceTile 已由
 * 生产钩子跑过风蚀，此时 default 组不手动跑，只打印 materialHash 供两臂核对。</p>
 */
public final class WindErosionProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final int OWNER = 48;
    private static final int HALO = 40;
    private static final int[] CLASS_RGB = {0xE0C878, 0xB08A60, 0x9A8F86, 0x8A8A8A, 0xB4B4B4};
    private static final int SEA_RGB = 0x3E8FBF;

    /** 计时 halo：区分「采样气候链」与「粒子循环」各占多少。 */
    private record TimedHalo(SurfaceHalo inner, long[] ns, int[] count) implements SurfaceHalo {
        @Override public Column column(int x, int z) {
            long t0 = System.nanoTime();
            try { return inner.column(x, z); } finally { ns[0] += System.nanoTime() - t0; count[0]++; }
        }
    }

    /** 一个生产 tile 及其风蚀输入；before 是构建态材料（未跑风蚀）。 */
    private record Work(TileGeometry.Owner owner, ParticleTile tile, SurfaceHalo halo,
                        SurfaceMaterial[] before, long buildMs, long[] haloNs, int[] haloCount,
                        double[][] scratch) {
        int domainOriginX() { return owner.x() - HALO; }
        int domainOriginZ() { return owner.z() - HALO; }
    }

    /** k×k 个 owner 拼出的区域数组。 */
    private static final class Region {
        final int k, n, startX, startZ, scale;
        final double[] y, precip, windX, windZ, fineBefore, fineAfter;
        /** W1-A：共享环境的汇流场（格单位；未收集时全 0）。 */
        final double[] dis;
        /** 风蚀净高度变化（块，与风蚀净质量同量纲）；每跑一组前清零。 */
        final double[] heightDelta;
        final boolean[] sea;
        /** after 材料类别（红蓝变化图的底色）。 */
        final byte[] clsAfter;
        /** 逐格材料（before = 构建态；after = 跑完风蚀），供 S2.5d 方块覆盖预览。 */
        final SurfaceMaterial[] matBefore, matAfter;

        Region(int k, int startX, int startZ) {
            this.k = k;
            this.n = OWNER * k;
            this.startX = startX;
            this.startZ = startZ;
            this.scale = Math.max(2, Math.min(8, 780 / n));
            int cells = n * n;
            y = new double[cells];
            precip = new double[cells];
            windX = new double[cells];
            windZ = new double[cells];
            fineBefore = new double[cells];
            fineAfter = new double[cells];
            dis = new double[cells];
            heightDelta = new double[cells];
            sea = new boolean[cells];
            clsAfter = new byte[cells];
            matBefore = new SurfaceMaterial[cells];
            matAfter = new SurfaceMaterial[cells];
        }

        int index(int wx, int wz) { return (wz - startZ) * n + (wx - startX); }

        /** before=构建态地形；after=叠加风蚀净高度变化后的地形。 */
        double[] yFor(boolean after) {
            if (!after) return y;
            double[] out = new double[n * n];
            for (int i = 0; i < out.length; i++) out[i] = y[i] + heightDelta[i];
            return out;
        }

        void read(Work w, boolean after) {
            SurfaceTile s = w.tile().surface();
            for (int j = 0; j < OWNER; j++) for (int i = 0; i < OWNER; i++) {
                int wx = s.originX() + i, wz = s.originZ() + j, k0 = index(wx, wz);
                if (!after) {
                    y[k0] = s.groundY(wx, wz);
                    precip[k0] = s.precipitation(wx, wz);
                    windX[k0] = s.windX(wx, wz);
                    windZ[k0] = s.windZ(wx, wz);
                    sea[k0] = s.seaMask(wx, wz);
                    dis[k0] = s.discharge(wx, wz);
                }
                (after ? fineAfter : fineBefore)[k0] = fine(s, wx, wz);
                if (after) clsAfter[k0] = cls(s, wx, wz);
                (after ? matAfter : matBefore)[k0] = material(s, wx, wz);
            }
        }
    }

    private record Run(WindErosion.Result r, long ms, long haloNs, int haloCount) { }

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int cx = a.length >= 1 ? Integer.parseInt(a[0]) : 14500;
        int cz = a.length >= 2 ? Integer.parseInt(a[1]) : 7500;
        int k = Math.max(1, Math.min(4, a.length >= 3 ? Integer.parseInt(a[2]) : 2));
        String tag = a.length >= 4 ? a[3] : "wind";
        boolean hook = ProcessContext.windErosionDefault();
        System.setProperty("java.awt.headless", "true");

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            int baseX = Math.floorDiv(cx, OWNER) * OWNER, baseZ = Math.floorDiv(cz, OWNER) * OWNER;
            int startX = baseX - ((k - 1) / 2) * OWNER, startZ = baseZ - ((k - 1) / 2) * OWNER;
            List<Work> works = build(ctx, startX, startZ, k);
            Region region = new Region(k, startX, startZ);
            for (Work w : works) {
                if (w.tile().surface() == null) {
                    System.out.println("surfaceTile=null (run with -Dgeogenesis.surfaceTile=true)");
                    System.out.println("WIND EROSION PASS");
                    return;
                }
                region.read(w, false);
            }
            File out = ProbePaths.outputDir("build/wind-erosion");
            StringBuilder text = new StringBuilder();
            text.append(String.format(Locale.ROOT,
                    "window=%d,%d owners=%dx%d cells=%d productionHook=%b%n",
                    startX, startZ, k, k, region.n * region.n, hook));
            describe(region, works, ctx, text);
            text.append(approxError(works, ctx));

            // S2.5d 方块预览：本窗是干旱区（precip < 0.03），群系基线全部"已露土"
            // ⇒ 直接按材料出覆盖方块即可；湿润区在游戏里仍由群系植被覆盖。
            text.append(coverStats("before", region, false));
                Map<String, WindErosion.Params> sets = sets();
                List<BufferedImage> panels = new ArrayList<>();
                String[] titles = new String[sets.size() * 3];
                int t = 0;
                for (var entry : sets.entrySet()) {
                    String name = entry.getKey();
                    WindErosion.Params p = entry.getValue();
                    Run run = hook && name.equals("default") ? null
                            : runAll(works, p, name.equals("default"), region);
                    for (Work w : works) region.read(w, true);
                    text.append(stats(name, p, run, region, works, hook));
                    text.append(coverStats(name, region, true));
                    panels.add(coverPanel(region, true));
                    titles[t++] = name + ": surface blocks (S2.5d)";
                    panels.add(changePanel(region));
                    titles[t++] = name + ": red=deposition blue=deflation";
                    panels.add(stepPanel(region));
                    titles[t++] = name + ": block step red=+1 blue=-1";
                    if (run != null && k > 1) text.append(crossCheck(works, p));
                    // scratch 只在 default 组导出，所以一致性核对也只对该组做
                    if (run != null && name.equals("default")) text.append(virtualOwnerCheck(works.get(0), p));
                }
            BufferedImage sheet = sheet(List.of(coverPanel(region, false), driverPanel(region)),
                    new String[]{"before: surface blocks (no wind)", "driver: dryness x wind"},
                    panels, titles, region);
            ShRender.save(sheet, new File(out, tag + ".png"));
            Files.writeString(out.toPath().resolve("summary-" + tag + ".txt"), text);
            System.out.print(text);
        }
        System.out.println("WIND EROSION PASS");
    }

    /**
     * 逐个构建生产 tile，共用一个 B 输入块缓存（与生产同款；该缓存不允许并发使用，所以不并行）。
     */
    private static List<Work> build(ProcessContext ctx, int startX, int startZ, int k) throws Exception {
        List<Work> works = new ArrayList<>();
        try (BInputBlockCache cache = new BInputBlockCache(256)) {
            for (int dz = 0; dz < k; dz++) for (int dx = 0; dx < k; dx++) {
                TileGeometry.Owner owner = new TileGeometry.Owner(startX + dx * OWNER, startZ + dz * OWNER);
                long t0 = System.nanoTime();
                ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "wind=probe", cache);
                long buildMs = (System.nanoTime() - t0) / 1_000_000L;
                float[] pre = ParticleTile.buildInput(ctx, owner, () -> false, "wind=probe", cache);
                SurfaceMaterial[] before = new SurfaceMaterial[OWNER * OWNER];
                SurfaceTile s = tile.surface();
                if (s != null) for (int j = 0; j < OWNER; j++) for (int i = 0; i < OWNER; i++) {
                    int wx = s.originX() + i, wz = s.originZ() + j;
                    before[j * OWNER + i] = new SurfaceMaterial(s.regolithBlocks(wx, wz), s.sand(wx, wz),
                            s.silt(wx, wz), s.clay(wx, wz), s.gravel(wx, wz), s.solutePotential(wx, wz));
                }
                int side = OWNER + 2 * HALO;
                double[][] scratch = new double[3][side * side];
                long[] haloNs = new long[1];
                int[] haloCount = new int[1];
                works.add(new Work(owner, tile,
                        new TimedHalo(tile.surfaceHalo(ctx, pre), haloNs, haloCount),
                        before, buildMs, haloNs, haloCount, scratch));
            }
        }
        return works;
    }

    /** 恢复构建态材料，保证每个参数组从同一份状态出发；capture 时导出全域终态。 */
    private static Run runAll(List<Work> works, WindErosion.Params p, boolean capture, Region g) {
        double removed = 0, deposited = 0, toWater = 0, exported = 0, net = 0, sumAbs = 0, max = 0;
        double ownerRemoved = 0, ownerDeposited = 0;
        long steps = 0, haloNs = 0;
        int changed = 0, cells = 0, haloCount = 0;
        java.util.Arrays.fill(g.heightDelta, 0.0);
        long t0 = System.nanoTime();
        for (Work w : works) {
            SurfaceTile s = w.tile().surface();
            for (int j = 0; j < OWNER; j++) for (int i = 0; i < OWNER; i++) {
                int wx = s.originX() + i, wz = s.originZ() + j;
                SurfaceMaterial m = w.before()[j * OWNER + i];
                s.setMaterial(wx, wz, m.regolithBlocks() <= 0 ? SurfaceMaterial.EMPTY : m);
            }
            w.haloNs()[0] = 0;
            w.haloCount()[0] = 0;
            double[] netMass = new double[128 * 128];
            WindErosion.Result r = WindErosion.apply(s, p, SEED, w.halo(), null,
                    capture ? w.scratch() : null, netMass);
            // 风蚀净质量 → 高度变化（同量纲）；与生产 ParticleTile 的 delta 回灌一致
            for (int j = 0; j < OWNER; j++) for (int i = 0; i < OWNER; i++) {
                g.heightDelta[g.index(s.originX() + i, s.originZ() + j)] =
                        netMass[(j + HALO) * 128 + i + HALO];
            }
            removed += r.removed(); deposited += r.deposited(); toWater += r.toWater();
            exported += r.exported(); net += r.ownerDelta(); sumAbs += r.meanAbsDelta() * OWNER * OWNER;
            max = Math.max(max, r.maxDelta()); steps += r.steps();
            ownerRemoved += r.ownerRemoved(); ownerDeposited += r.ownerDeposited();
            changed += r.changed(); cells += OWNER * OWNER;
            haloNs += w.haloNs()[0]; haloCount += w.haloCount()[0];
        }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        return new Run(new WindErosion.Result(changed, net, sumAbs / cells, max,
                removed, deposited, toWater, exported, ownerRemoved, ownerDeposited, steps),
                ms, haloNs, haloCount);
    }

    /**
     * 跨 tile 一致性：tile i 的仿真域覆盖了邻居 j 的 owner，它的 scratch 终态应与 j 自己
     * 写回的终态逐格相同（同一批粒子、同一次序）。只统计「i 的域内离上风域边 ≥ reach」
     * 的格——靠近 i 域边的格 i 缺少域外来沙，本来就不该一致，也轮不到 i 写回。
     */
    private static String crossCheck(List<Work> works, WindErosion.Params p) {
        int compared = 0, same = 0;
        double maxDiff = 0, sumDiff = 0;
        int reach = p.reach();
        int side = OWNER + 2 * HALO;
        for (Work i : works) for (Work j : works) {
            if (i == j) continue;
            for (int wz = j.owner().z(); wz < j.owner().z() + OWNER; wz++) {
                for (int wx = j.owner().x(); wx < j.owner().x() + OWNER; wx++) {
                    int lx = wx - i.domainOriginX(), lz = wz - i.domainOriginZ();
                    if (lx < reach || lz < reach || lx >= side - reach || lz >= side - reach) continue;
                    int a = lz * side + lx;
                    double va = i.scratch()[0][a] + i.scratch()[1][a] + i.scratch()[2][a];
                    var col = j.tile().surface().column(wx, wz);
                    double vb = col.regolithBlocks() * (col.sand() + col.silt() + col.clay());
                    double d = Math.abs(va - vb);
                    compared++;
                    if (d < 1e-9) same++;
                    maxDiff = Math.max(maxDiff, d);
                    sumDiff += d;
                }
            }
        }
        return String.format(Locale.ROOT,
                "  xcheck(neighbour scratch vs owner write-back): cells=%d identical=%d (%.1f%%)"
                        + " meanDiff=%.3e maxDiff=%.3e%n",
                compared, same, compared == 0 ? 0 : 100.0 * same / compared,
                compared == 0 ? 0 : sumDiff / compared, maxDiff);
    }

    /**
     * 逐位一致性（强判据）：把 owner 平移 12 格造一个「虚拟 owner」，用同一份 SurfaceInput
     * 从初始态重跑风蚀，再与原 tile 仿真域内的终态（scratch）对比。
     *
     * <p>离仿真域四边都超过 2·reach 的格，因果锥内的粒子两个仿真都完整包含
     * ⇒ 应当逐位相同。真实 owner 离域边恰好 halo = 2·reach，所以这正好证明
     * 「一个 tile 给自己 owner 写回的结果，等于信息充分的邻居算出来的结果」。</p>
     */
    private static String virtualOwnerCheck(Work w, WindErosion.Params p) {
        SurfaceTile real = w.tile().surface();
        int vx = w.owner().x() + 12, vz = w.owner().z() + 12;
        SurfaceTile virtual = new SurfaceTile(vx, vz, OWNER, real.cellBlocks());
        for (int z = 0; z < OWNER; z++) for (int x = 0; x < OWNER; x++) {
            int wx = vx + x, wz = vz + z;
            SurfaceHalo.Column c = w.halo().column(wx, wz);
            virtual.setGroundY(wx, wz, c.groundY());
            virtual.setWind(wx, wz, c.windX(), c.windZ());
            virtual.setPrecipitation(wx, wz, c.precipitation());
            virtual.setMaterial(wx, wz, c.material());
            virtual.setDischarge(wx, wz, c.discharge());
            if (c.water()) {
                virtual.setSeaMask(wx, wz, true);
                virtual.setWaterKind(wx, wz, SurfaceTile.WATER_SEA);
            }
        }
        WindErosion.apply(virtual, p, SEED, w.halo(), null);
        int side = OWNER + 2 * HALO, margin = 2 * p.reach() + 4;
        int deep = 0, deepSame = 0, all = 0, allSame = 0;
        double deepMax = 0, allMax = 0, sumAbs = 0;
        for (int z = 0; z < OWNER; z++) for (int x = 0; x < OWNER; x++) {
            int wx = vx + x, wz = vz + z;
            int lx = wx - w.domainOriginX(), lz = wz - w.domainOriginZ();
            int a = lz * side + lx;
            double va = w.scratch()[0][a] + w.scratch()[1][a] + w.scratch()[2][a];
            var col = virtual.column(wx, wz);
            double vb = col.regolithBlocks() * (col.sand() + col.silt() + col.clay());
            double d = Math.abs(va - vb);
            all++;
            if (d < 1e-12) allSame++;
            allMax = Math.max(allMax, d);
            sumAbs += d;
            if (lx >= margin && lz >= margin && lx < side - margin && lz < side - margin) {
                deep++;
                if (d < 1e-12) deepSame++;
                deepMax = Math.max(deepMax, d);
            }
        }
        return String.format(Locale.ROOT,
                "  xcheck(virtual owner +12): deep cells (>%d from every domain edge)=%d identical=%d"
                        + " maxDiff=%.1e | all owner cells=%d identical=%d meanDiff=%.2e%n",
                margin, deep, deepSame, deepMax, all, allSame, sumAbs / all);
    }

    private static String stats(String name, WindErosion.Params p, Run run, Region g,
                                List<Work> works, boolean hook) {
        long hash = 0;
        for (Work w : works) hash = 31 * hash + materialHash(w.tile().surface());
        String head;
        if (run == null) {
            head = String.format(Locale.ROOT,
                    "set=%s (production hook) materialHash=%016x -- compare with the manual arm%n",
                    name, hash);
        } else {
            WindErosion.Result r = run.r();
            double residual = r.removed() - r.deposited() - r.toWater() - r.exported();
            double ownerResidual = r.ownerDelta() - (r.ownerDeposited() - r.ownerRemoved());
            int particles = p.particlesPerCell() * (OWNER + 2 * p.halo()) * (OWNER + 2 * p.halo()) * works.size();
            head = String.format(Locale.ROOT,
                    "set=%s particles/cell=%d reach=%d ms=%d (halo samples=%d, %dms; particles %dms)"
                            + " materialHash=%016x%n"
                            + "  changed=%d/%d meanAbs=%.5f maxAbs=%.5f netOwner=%.4f%n"
                            + "  conserve removed=%.4f deposited=%.4f toWater=%.4f exported=%.4f"
                            + " residual=%.1e%n"
                            + "  owner removed=%.4f deposited=%.4f netExport=%.4f residual=%.1e"
                            + " meanSteps=%.1f%n",
                    name, p.particlesPerCell(), p.reach(), run.ms(), run.haloCount(), run.haloNs() / 1_000_000L,
                    run.ms() - run.haloNs() / 1_000_000L, hash,
                    r.changed(), g.n * g.n, r.meanAbsDelta(), r.maxDelta(), r.ownerDelta(),
                    r.removed(), r.deposited(), r.toWater(), r.exported(), residual,
                    r.ownerRemoved(), r.ownerDeposited(), r.ownerRemoved() - r.ownerDeposited(), ownerResidual,
                    (double) r.steps() / particles);
        }
        double border = 0, inner = 0, landAbs = 0;
        int nb = 0, ni = 0, land = 0, valley = 0;
        double valleyAbs = 0;
        double hAbs = 0, hMax = 0;
        int hSteps = 0;
        for (int z = 0; z < g.n; z++) for (int x = 0; x < g.n; x++) {
            int i = z * g.n + x;
            if (g.sea[i]) continue;                       // 海面不参与风蚀，也不该稀释统计
            double d = Math.abs(g.fineAfter[i] - g.fineBefore[i]);
            landAbs += d;
            land++;
            if (g.dis[i] >= 4.0) { valley += d > 0 ? 1 : 0; valleyAbs += d; }
            double dh = g.heightDelta[i];
            hAbs += Math.abs(dh);
            hMax = Math.max(hMax, Math.abs(dh));
            if (Math.floor(g.y[i] + dh) != Math.floor(g.y[i])) hSteps++;
            int lx = x % OWNER, lz = z % OWNER;
            if (lx < 4 || lx >= OWNER - 4 || lz < 4 || lz >= OWNER - 4) { border += d; nb++; }
            else { inner += d; ni++; }
        }
        return head + String.format(Locale.ROOT,
                "  meanAbs(land)=%.5f  height mean|dh|=%.4f max=%.4f blockStep=%d (%.1f%%)%n"
                        + "  band mean|delta|: owner-edge=%.5f interior=%.5f edge/interior=%.2f%n"
                        + "  wetbank: valley(dis>=4) cells=%d meanAbs=%.5f  rest meanAbs=%.5f%n",
                landAbs / Math.max(1, land), hAbs / Math.max(1, land), hMax,
                hSteps, 100.0 * hSteps / Math.max(1, land),
                border / Math.max(1, nb), inner / Math.max(1, ni),
                (border / Math.max(1, nb)) / Math.max(1e-12, inner / Math.max(1, ni)),
                valley, valleyAbs / Math.max(1, valley),
                (landAbs - valleyAbs) / Math.max(1, land - valley));
    }

    private static void describe(Region g, List<Work> works, ProcessContext ctx, StringBuilder text) {
        int dry = 0, wet = 0, land = 0;
        double pMin = 1, pMax = 0, sMin = 1, sMax = 0, wx = 0, wz = 0, fine = 0, reliefMin = 1e9, reliefMax = -1e9;
        for (int i = 0; i < g.n * g.n; i++) {
            if (g.sea[i]) continue;
            land++;
            fine += g.fineBefore[i];
            pMin = Math.min(pMin, g.precip[i]); pMax = Math.max(pMax, g.precip[i]);
            double s = Math.hypot(g.windX[i], g.windZ[i]);
            sMin = Math.min(sMin, s); sMax = Math.max(sMax, s);
            wx += g.windX[i]; wz += g.windZ[i];
            if (g.precip[i] < 0.22) dry++; else if (g.precip[i] > 0.6) wet++;
            reliefMin = Math.min(reliefMin, g.y[i]); reliefMax = Math.max(reliefMax, g.y[i]);
        }
        double inv = 1.0 / Math.max(1, land);
        long buildMs = 0;
        for (Work w : works) buildMs += w.buildMs();
        // 单点成本：决定 halo 能不能逐格跑气候链
        int x0 = g.startX + 10, z0 = g.startZ + 10;
        long t0 = System.nanoTime();
        for (int i = 0; i < 400; i++) ctx.sampleSurfaceColumn(x0 + i * 0.37, z0 + i * 0.11);
        long fullNs = (System.nanoTime() - t0) / 400;
        t0 = System.nanoTime();
        for (int i = 0; i < 2000; i++) ctx.resistance(x0 + i * 7.31, z0 + i * 3.17);
        long terrainNs = (System.nanoTime() - t0) / 2000;
        t0 = System.nanoTime();
        for (int i = 0; i < 20000; i++) ctx.sampleBaseHeight(x0 + i * 0.01, z0 + i * 0.01);
        long baseENs = (System.nanoTime() - t0) / 20000;
        text.append(String.format(Locale.ROOT,
                "land=%d dry(<0.22)=%d wet(>0.6)=%d precip=[%.3f,%.3f] windSpeed=[%.3f,%.3f]%n"
                        + "meanWind=(%.3f,%.3f) reliefY=[%.1f,%.1f] meanFineMass=%.4f tileBuildSumMs=%d%n"
                        + "perCall: sampleSurfaceColumn=%dus sampleTerrain=%dus baseE=%dus%n",
                land, dry, wet, pMin, pMax, sMin, sMax, wx * inv, wz * inv,
                reliefMin, reliefMax, fine * inv, buildMs,
                fullNs / 1_000, terrainNs / 1_000, baseENs));
    }

    /**
     * 格子化近似的代价：把 SurfaceTile（9×9 气候点阵 + 16wu 块中心岩性）与逐格精确列对比。
     * 逐格精确列约 0.8 ms/点，所以只在全部 owner 上做一次（约 4×2304 点）。
     */
    private static String approxError(List<Work> works, ProcessContext ctx) {
        int cells = 0, rockDiff = 0, grainDiff = 0, regZeroDiff = 0;
        double pAbs = 0, tAbs = 0, hAbs = 0, regRel = 0, pMax = 0, regMaxRel = 0;
        for (Work w : works) {
            SurfaceTile s = w.tile().surface();
            for (int j = 0; j < OWNER; j++) for (int i = 0; i < OWNER; i++) {
                int wx = s.originX() + i, wz = s.originZ() + j;
                ProcessContext.SurfaceColumn c = ctx.sampleSurfaceColumn(wx, wz);
                double dp = Math.abs(c.precipitation() - s.precipitation(wx, wz));
                pAbs += dp; tAbs += Math.abs(c.temperature() - s.temperature(wx, wz));
                hAbs += Math.abs(c.humidity() - s.humidity(wx, wz));
                pMax = Math.max(pMax, dp);
                if (c.rockTypeId() != s.rockTypeId(wx, wz)) rockDiff++;
                double exact = c.material() == null ? 0 : c.material().regolithBlocks();
                double approx = s.regolithBlocks(wx, wz);
                if ((exact <= 1e-9) != (approx <= 1e-9)) regZeroDiff++;
                double rel = exact > 1e-6 ? Math.abs(exact - approx) / exact : Math.abs(exact - approx);
                regRel += rel; regMaxRel = Math.max(regMaxRel, rel);
                if (dominant(c.material()) != dominant(material(s, wx, wz))) grainDiff++;
                cells++;
            }
        }
        return String.format(Locale.ROOT,
                "lattice vs exact (%d cells = all owners): precip meanAbs=%.4f maxAbs=%.4f"
                        + " temp meanAbs=%.4f humid meanAbs=%.4f%n"
                        + "  rockTypeId(16wu center) differs in %d cells (%.2f%%);"
                        + " regolith meanRel=%.3f maxRel=%.3f; zero-regolith flips=%d;"
                        + " dominant grain differs in %d (%.2f%%)%n",
                cells, pAbs / cells, pMax, tAbs / cells, hAbs / cells,
                rockDiff, 100.0 * rockDiff / cells, regRel / cells, regMaxRel, regZeroDiff,
                grainDiff, 100.0 * grainDiff / cells);
    }

    private static SurfaceMaterial material(SurfaceTile s, int wx, int wz) {
        return new SurfaceMaterial(s.regolithBlocks(wx, wz), s.sand(wx, wz), s.silt(wx, wz),
                s.clay(wx, wz), s.gravel(wx, wz), s.solutePotential(wx, wz));
    }

    private static int dominant(SurfaceMaterial m) {
        if (m == null || !m.hasRegolith()) return -1;
        return m.dominantGrain();
    }

    private static double fine(SurfaceTile s, int wx, int wz) {
        return s.regolithBlocks(wx, wz) * (s.sand(wx, wz) + s.silt(wx, wz) + s.clay(wx, wz));
    }

    /** 0=sand 1=silt 2=clay 3=gravel 4=rock（无风化层）。 */
    private static byte cls(SurfaceTile s, int wx, int wz) {
        if (s.regolithBlocks(wx, wz) <= 1e-9) return 4;
        double[] f = {s.sand(wx, wz), s.silt(wx, wz), s.clay(wx, wz), s.gravel(wx, wz)};
        int best = 0;
        for (int i = 1; i < f.length; i++) if (f[i] > f[best]) best = i;
        return (byte) best;
    }

    private static long materialHash(SurfaceTile s) {
        long h = 17;
        for (int j = 0; j < s.size(); j++) for (int i = 0; i < s.size(); i++) {
            int wx = s.originX() + i, wz = s.originZ() + j;
            h = 31 * h + Double.hashCode(s.regolithBlocks(wx, wz));
            h = 31 * h + Double.hashCode(s.sand(wx, wz));
            h = 31 * h + Double.hashCode(s.silt(wx, wz));
            h = 31 * h + Double.hashCode(s.clay(wx, wz));
            h = 31 * h + Double.hashCode(s.gravel(wx, wz));
        }
        return h;
    }

    // ===================== 渲染 =====================

    /** S2.5d 方块预览：露土格按材料出覆盖方块（本窗为干旱区，群系基线全部露土）。 */
    private static BufferedImage coverPanel(Region g, boolean after) {
        BufferedImage img = ShRender.hillshade(g.yFor(after), g.n, g.scale, 2.0);
        for (int z = 0; z < g.n; z++) for (int x = 0; x < g.n; x++) {
            int i = z * g.n + x;
            if (g.sea[i]) { blend(img, x, z, g.scale, SEA_RGB, 0.85f); continue; }
            blend(img, x, z, g.scale, coverColor(coverAt(g, i, after)), 0.85f);
        }
        return img;
    }

    private static int coverColor(SurfaceCover.Cover cover) {
        return switch (cover) {
            case SAND -> 0xE8D8A0;          // 沙（恶地在游戏里用红沙）
            case SILT -> 0xB08A60;          // 粗泥（粉砂席）
            case CLAY -> 0x9AA3AC;          // 黏土坪
            case GRAVEL -> 0x808080;        // 砾石滞留面
            case BARE_ROCK -> 0xB8B8C0;     // 裸岩（游戏里按地层岩性）
            case VEGETATED -> 0x6FA84E;     // 本窗不出现；湿润区仍由群系植被覆盖
        };
    }

    /** S2.5d：覆盖类别（与落块层同一判定；本窗 exposure 恒真）。 */
    private static SurfaceCover.Cover coverAt(Region g, int i, boolean after) {
        int x = i % g.n, z = i / g.n;
        return SurfaceCover.classify(after ? g.matAfter[i] : g.matBefore[i], true,
                SurfaceCover.cellKey(g.startX + x, g.startZ + z));
    }

    /** 覆盖类别计数（陆地）：方块层面的结果，看风蚀改变了多少地表格。 */
    private static String coverStats(String tag, Region g, boolean after) {
        int[] n = new int[SurfaceCover.Cover.values().length];
        int land = 0, changed = 0;
        for (int i = 0; i < g.n * g.n; i++) {
            if (g.sea[i]) continue;
            land++;
            SurfaceCover.Cover c = coverAt(g, i, after);
            n[c.ordinal()]++;
            if (after && c != coverAt(g, i, false)) changed++;
        }
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT,
                "  cover %s(land=%d):", tag, land));
        for (SurfaceCover.Cover c : SurfaceCover.Cover.values()) {
            if (n[c.ordinal()] > 0) b.append(' ').append(c).append('=').append(n[c.ordinal()]);
        }
        if (after) b.append("  cellsChanged=").append(changed);
        return b.append('\n').toString();
    }

    /** 地形底 + 材料类别 + 红/蓝变化（固定标尺，跨窗口可比）。 */
    private static BufferedImage changePanel(Region g) {
        BufferedImage img = ShRender.hillshade(g.yFor(true), g.n, g.scale, 2.0);
        for (int z = 0; z < g.n; z++) for (int x = 0; x < g.n; x++) {
            int i = z * g.n + x;
            if (g.sea[i]) { blend(img, x, z, g.scale, SEA_RGB, 0.85f); continue; }
            blend(img, x, z, g.scale, CLASS_RGB[g.clsAfter[i]], 0.50f);
        }
        double ref = 0.04;
        for (int z = 0; z < g.n; z++) for (int x = 0; x < g.n; x++) {
            int i = z * g.n + x;
            if (g.sea[i]) continue;
            double d = g.fineAfter[i] - g.fineBefore[i];
            float alpha = (float) Math.min(0.85, Math.abs(d) / ref);
            if (alpha < 0.04f) continue;
            blend(img, x, z, g.scale, d >= 0 ? 0xD24A4A : 0x3A6FD8, alpha);
        }
        return img;
    }

    /** 驱动场：干燥度 × 风速（黄=强），带风向箭头与 owner 边界。 */
    private static BufferedImage driverPanel(Region g) {
        BufferedImage img = ShRender.hillshade(g.y, g.n, g.scale, 2.0);
        for (int z = 0; z < g.n; z++) for (int x = 0; x < g.n; x++) {
            int i = z * g.n + x;
            if (g.sea[i]) { blend(img, x, z, g.scale, SEA_RGB, 0.85f); continue; }
            double e = (1.0 - smooth(0.25, 0.60, g.precip[i]))
                    * smooth(0.30, 0.60, Math.hypot(g.windX[i], g.windZ[i]));
            blend(img, x, z, g.scale, 0xE8C020, (float) (0.75 * e));
        }
        Graphics2D gr = img.createGraphics();
        gr.setColor(Color.WHITE);
        gr.setStroke(new BasicStroke(1.4f));
        int step = 12;
        for (int z = step / 2; z < g.n; z += step) for (int x = step / 2; x < g.n; x += step) {
            int i = z * g.n + x;
            if (g.sea[i]) continue;
            double px = x * g.scale + g.scale / 2.0, pz = z * g.scale + g.scale / 2.0;
            int len = g.scale * 7;
            gr.drawLine((int) px, (int) pz, (int) Math.round(px + g.windX[i] * len),
                    (int) Math.round(pz + g.windZ[i] * len));
        }
        gr.setColor(new Color(255, 255, 255, 90));
        for (int i = 1; i < g.k; i++) {
            int p = i * OWNER * g.scale;
            gr.drawLine(p, 0, p, img.getHeight());
            gr.drawLine(0, p, img.getWidth(), p);
        }
        gr.dispose();
        return img;
    }

    private static BufferedImage stepPanel(Region g) {
        BufferedImage img = ShRender.hillshade(g.yFor(true), g.n, g.scale, 2.0);
        for (int z = 0; z < g.n; z++) for (int x = 0; x < g.n; x++) {
            int i = z * g.n + x;
            if (g.sea[i]) { blend(img, x, z, g.scale, SEA_RGB, 0.85f); continue; }
            int step = (int) (Math.floor(g.y[i] + g.heightDelta[i]) - Math.floor(g.y[i]));
            if (step == 0) continue;
            float a = (float) Math.min(0.85, 0.45 + 0.4 * Math.abs(step));
            blend(img, x, z, g.scale, step > 0 ? 0xD24A4A : 0x3A6FD8, a);
        }
        return img;
    }

    private static BufferedImage sheet(List<BufferedImage> head, String[] headTitles,
                                       List<BufferedImage> panels, String[] titles, Region g) {
        int cols = 3;
        int w = g.n * g.scale, label = 26;
        int rows = 1 + titles.length / cols;
        BufferedImage out = new BufferedImage(w * cols, (w + label) * rows, BufferedImage.TYPE_INT_RGB);
        Graphics2D gr = out.createGraphics();
        gr.setColor(new Color(24, 24, 24));
        gr.fillRect(0, 0, out.getWidth(), out.getHeight());
        gr.setFont(new Font("SansSerif", Font.BOLD, 14));
        gr.setColor(Color.WHITE);
        for (int i = 0; i < head.size(); i++) {
            gr.drawImage(head.get(i), i * w, 0, null);
            gr.drawString(headTitles[i], i * w + 8, w + label - 8);
        }
        for (int i = 0; i < panels.size(); i++) {
            int row = 1 + i / cols, col = i % cols;
            int oy = row * (w + label);
            gr.drawImage(panels.get(i), col * w, oy, null);
            gr.drawString(titles[i], col * w + 8, oy + w + label - 8);
        }
        gr.dispose();
        return out;
    }

    private static void blend(BufferedImage img, int x, int z, int scale, int rgb, float a) {
        int br = (rgb >> 16) & 255, bg = (rgb >> 8) & 255, bb = rgb & 255;
        for (int sz = 0; sz < scale; sz++) for (int sx = 0; sx < scale; sx++) {
            int px = img.getRGB(x * scale + sx, z * scale + sz);
            int r = (px >> 16) & 255, g = (px >> 8) & 255, b = px & 255;
            img.setRGB(x * scale + sx, z * scale + sz,
                    (Math.round(r + (br - r) * a) << 16) | (Math.round(g + (bg - g) * a) << 8)
                            | Math.round(b + (bb - b) * a));
        }
    }

    private static double smooth(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** 参数组：首项 default 与生产钩子同参，其余是对照。 */
    private static Map<String, WindErosion.Params> sets() {
        Map<String, WindErosion.Params> m = new LinkedHashMap<>();
        m.put("default", WindErosion.Params.defaults());
        // 微风档（旧标定）：高度只有 ~0.03 块，方块量化下几乎不可见；留作对照。
        m.put("light", WindErosion.Params.builder()
                .particlesPerCell(24).capacity(0.05).strength(0.05).build());
        // 更重的深时档：供沙开时高度 max ~0.73、方块台阶 ~12%，风道刮到基岩更多。
        m.put("heavy", WindErosion.Params.builder()
                .particlesPerCell(64).capacity(0.15).strength(0.30).build());
        return m;
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "wind-erosion-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:wind-erosion", profile);
        return new ProcessContext(def);
    }
}
