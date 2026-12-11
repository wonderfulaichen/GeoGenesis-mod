package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.erosion.ErosionLedger;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * W0 侵蚀过程账本探针（只读诊断，不改变产出）。
 *
 * <p>对同一批 production tile：
 * ① 开账本与不开账本的 delta 必须<b>逐位相同</b>；
 * ② 同一 owner 重复构建的 delta 与账本计数必须一致；
 * ③ 打印每 tile 的毛侵蚀/回填/cascade/终止悬浮沙/平滑/限幅，并检查
 * 「缓冲区高度和变化 ≈ 笔刷净施加」的封闭性。</p>
 *
 * <p>用法：{@code gradlew runErosionLedgerProbe -PprobeArgs="sizeWu cx cz [profile] [tag]"}。
 * 输出固定为 {@code build/erosion-ledger/<tag>/}。</p>
 */
public final class ErosionLedgerProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private record Row(String owner, ErosionLedger ledger, double closure) {}

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int size = a.length >= 1 ? Integer.parseInt(a[0]) : 144;
        double cx = a.length >= 2 ? Double.parseDouble(a[1]) : 45000;
        double cz = a.length >= 3 ? Double.parseDouble(a[2]) : -5600;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 5 ? a[4]
                : "size" + size + "-" + (int) cx + "-" + (int) cz);
        HeightProfile profile = HeightProfile.fromId(profileId);

        List<String> failures = new ArrayList<>();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            // 固定目录：外部参数只写入 run.txt 内容，绝不拼进路径（静态扫描要求）。
            File out = ProbePaths.outputDir("build/erosion-ledger");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            List<Row> rows = runWindow(ctx, out, size, cx, cz, failures);
            summary(out, rows, size, cx, cz, profileId, failures);
        }
        if (!failures.isEmpty()) {
            System.out.println("W0 LEDGER FAIL: " + failures);
            System.exit(1);
        }
        System.out.println("W0 LEDGER PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "w0-ledger-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:w0", profile);
        return new ProcessContext(def);
    }

    private static List<Row> runWindow(ProcessContext ctx, File out, int size, double cx, double cz,
                                       List<String> failures) throws IOException {
        int ax0 = Math.floorDiv((int) Math.floor(cx - size / 2.0), 48) * 48;
        int az0 = Math.floorDiv((int) Math.floor(cz - size / 2.0), 48) * 48;
        int n = Math.max(1, (int) Math.ceil(size / 48.0));
        List<Row> rows = new ArrayList<>();
        StringBuilder csv = new StringBuilder(
                "ownerX,ownerZ,drops,dropsStarted,c0,c1,c2,c3,eroded,deposited,cascadeMoved,"
                        + "terminalSed,terminalBoundary,direction,speed,end,segmentReset,"
                        + "sumPre,sumPostDrops,sumSmoothErosion,sumSmoothDeposit,limitRaw,limitApplied,closure\n");
        for (int oz = 0; oz < n; oz++) for (int ox = 0; ox < n; ox++) {
            TileGeometry.Owner owner = new TileGeometry.Owner(ax0 + ox * 48, az0 + oz * 48);
            ErosionLedger ledger = new ErosionLedger();
            ParticleTile withLedger = ParticleTile.build(ctx, owner, () -> false, "w0=ledger", null, ledger);
            ParticleTile baseline = ParticleTile.build(ctx, owner, () -> false, "w0=baseline");
            if (!sameDelta(withLedger, baseline, owner)) {
                failures.add("bitwise delta changed at owner " + owner.x() + "," + owner.z());
            }
            double closure = closure(ledger);
            if (Math.abs(closure) > Math.max(0.05, ledger.eroded() * 0.01)) {
                failures.add("ledger closure at " + owner.x() + "," + owner.z() + " = " + closure);
            }
            rows.add(new Row(owner.x() + "," + owner.z(), ledger, closure));
            csv.append(owner.x()).append(',').append(owner.z()).append(',')
                    .append(ledger.drops).append(',').append(ledger.dropsStarted).append(',')
                    .append(ledger.dropsByScale[0]).append(',').append(ledger.dropsByScale[1]).append(',')
                    .append(ledger.dropsByScale[2]).append(',').append(ledger.dropsByScale[3]).append(',')
                    .append(ledger.eroded()).append(',').append(ledger.deposited()).append(',')
                    .append(ledger.cascadeMoved).append(',').append(ledger.terminalSed).append(',')
                    .append(ledger.terminalBoundarySed).append(',').append(ledger.terminalDirectionSed)
                    .append(',').append(ledger.terminalSpeedSed).append(',').append(ledger.terminalEndSed)
                    .append(',').append(ledger.segmentResetSed).append(',')
                    .append(ledger.sumPre).append(',').append(ledger.sumPostDrops).append(',')
                    .append(ledger.sumPostSmoothErosion).append(',').append(ledger.sumPostSmoothDeposit)
                    .append(',').append(ledger.limitRawSum).append(',').append(ledger.limitAppliedSum)
                    .append(',').append(closure).append('\n');
        }
        Files.writeString(out.toPath().resolve("per-tile.csv"), csv.toString());
        repeatability(ctx, rows, failures);
        return rows;
    }

    /** 重复构建前 3 个 owner（含逆序），比较 delta 与账本。 */
    private static void repeatability(ProcessContext ctx, List<Row> rows, List<String> failures) {
        int check = Math.min(3, rows.size());
        for (int i = 0; i < check; i++) {
            Row row = rows.get(i);
            String[] p = row.owner().split(",");
            TileGeometry.Owner owner = new TileGeometry.Owner(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
            ErosionLedger again = new ErosionLedger();
            ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "w0=repeat", null, again);
            if (!sameDelta(tile, ParticleTile.build(ctx, owner, () -> false, "w0=repeat-base"), owner)) {
                failures.add("repeat delta changed at " + row.owner());
            }
            if (!sameLedger(row.ledger(), again)) failures.add("repeat ledger changed at " + row.owner());
        }
        for (int i = check - 1; i >= 0; i--) {
            Row row = rows.get(i);
            String[] p = row.owner().split(",");
            TileGeometry.Owner owner = new TileGeometry.Owner(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
            ErosionLedger reverse = new ErosionLedger();
            ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "w0=reverse", null, reverse);
            if (!sameDelta(tile, ParticleTile.build(ctx, owner, () -> false, "w0=reverse-base"), owner)) {
                failures.add("reverse-order delta changed at " + row.owner());
            }
            if (!sameLedger(row.ledger(), reverse)) failures.add("reverse-order ledger changed at " + row.owner());
        }
    }

    private static boolean sameDelta(ParticleTile a, ParticleTile b, TileGeometry.Owner owner) {
        int x0 = owner.originX(), z0 = owner.originZ();
        for (int z = 0; z < 128; z++) for (int x = 0; x < 128; x++) {
            float va = a.at(x0 + x, z0 + z);
            float vb = b.at(x0 + x, z0 + z);
            if (Float.floatToRawIntBits(va) != Float.floatToRawIntBits(vb)) return false;
        }
        return true;
    }

    private static boolean sameLedger(ErosionLedger a, ErosionLedger b) {
        if (a.drops != b.drops || a.dropsStarted != b.dropsStarted || a.terminalDrops != b.terminalDrops
                || a.limitCells != b.limitCells) return false;
        for (int i = 0; i < 4; i++) if (a.dropsByScale[i] != b.dropsByScale[i]) return false;
        return same(a.brushNet, b.brushNet) && same(a.brushAbs, b.brushAbs)
                && same(a.cascadeMoved, b.cascadeMoved) && same(a.terminalSed, b.terminalSed)
                && same(a.terminalBoundarySed, b.terminalBoundarySed)
                && same(a.terminalDirectionSed, b.terminalDirectionSed)
                && same(a.terminalSpeedSed, b.terminalSpeedSed) && same(a.terminalEndSed, b.terminalEndSed)
                && same(a.segmentResetSed, b.segmentResetSed) && same(a.sumPre, b.sumPre)
                && same(a.sumPostDrops, b.sumPostDrops)
                && same(a.sumPostSmoothErosion, b.sumPostSmoothErosion)
                && same(a.sumPostSmoothDeposit, b.sumPostSmoothDeposit)
                && same(a.limitRawSum, b.limitRawSum) && same(a.limitAppliedSum, b.limitAppliedSum);
    }

    private static boolean same(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    /** 缓冲区高度和变化 + 笔刷净施加 - 终止沉积（应为 0；cascade 邻域内净变化为 0）。 */
    private static double closure(ErosionLedger l) {
        return (l.sumPostDrops - l.sumPre) + l.brushNet - l.terminalDeposited;
    }

    private static void summary(File out, List<Row> rows, int size, double cx, double cz,
                                String profile, List<String> failures) throws IOException {
        double eroded = 0, deposited = 0, cascade = 0, terminal = 0;
        double terminalBoundary = 0, terminalDirection = 0, terminalSpeed = 0, terminalEnd = 0;
        double sumPre = 0, sumPost = 0, sumSmoothE = 0, sumSmoothD = 0;
        double limitRaw = 0, limitApplied = 0, closure = 0;
        long drops = 0, started = 0;
        for (Row r : rows) {
            ErosionLedger l = r.ledger();
            eroded += l.eroded(); deposited += l.deposited(); cascade += l.cascadeMoved;
            terminal += l.terminalSed; terminalBoundary += l.terminalBoundarySed;
            terminalDirection += l.terminalDirectionSed; terminalSpeed += l.terminalSpeedSed;
            terminalEnd += l.terminalEndSed;
            sumPre += l.sumPre; sumPost += l.sumPostSmoothDeposit;
            sumSmoothE += l.sumPostSmoothErosion - l.sumPostDrops;
            sumSmoothD += l.sumPostSmoothDeposit - l.sumPostSmoothErosion;
            limitRaw += l.limitRawSum; limitApplied += l.limitAppliedSum;
            closure += r.closure(); drops += l.drops; started += l.dropsStarted;
        }
        StringBuilder s = new StringBuilder();
        s.append("=== W0 erosion ledger ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz)
                .append(" owners=").append(rows.size()).append('\n')
                .append(String.format(Locale.ROOT, "drops=%d started=%d (%.1f%%)%n",
                        drops, started, 100.0 * started / Math.max(1, drops)))
                .append(String.format(Locale.ROOT, "eroded=%.6f deposited=%.6f netRemove=%.6f%n",
                        eroded, deposited, eroded - deposited))
                .append(String.format(Locale.ROOT, "terminalSed=%.6f (%.1f%% of eroded) [boundary %.6f / direction %.6f / speed %.6f / end %.6f]%n",
                        terminal, 100.0 * terminal / Math.max(1e-12, eroded),
                        terminalBoundary, terminalDirection, terminalSpeed, terminalEnd))
                .append(String.format(Locale.ROOT, "cascadeMoved=%.6f smoothing=[erosion %.6f / deposition %.6f]%n",
                        cascade, sumSmoothE, sumSmoothD))
                .append(String.format(Locale.ROOT, "bufferSum=[pre %.6f / post %.6f] change=%.6f closure=%.6f%n",
                        sumPre, sumPost, sumPost - sumPre, closure))
                .append(String.format(Locale.ROOT, "limit=[raw %.6f / applied %.6f] delta=%.6f (%.2f%%)%n",
                        limitRaw, limitApplied, limitApplied - limitRaw,
                        100.0 * (limitApplied - limitRaw) / Math.max(1e-12, Math.abs(limitRaw))))
                .append("failures=").append(failures.size()).append('\n');
        Files.writeString(out.toPath().resolve("summary.txt"), s.toString());
        System.out.print(s);
    }
}
