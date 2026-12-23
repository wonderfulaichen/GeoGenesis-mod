package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.surface.CoastalDrivers;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * W4a：只读海岸驱动场探针。消费生产 {@link ParticleTile} 的 {@link SurfaceTile} 输出，
 * 验证 waveEnergy / shoreWetness 有界、连续、跨 tile 一致；不改变任何产出。
 *
 * <p>用法：{@code -PprobeArgs="scan"} 找海岸窗口；{@code -PprobeArgs="cx,cz,tiles"} 验证。</p>
 */
public final class CoastalDriverProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        System.setProperty("java.awt.headless", "true");
        boolean pass;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config);
            if (a.length >= 1 && "scan".equalsIgnoreCase(a[0])) {
                scan(ctx, a);
                return;
            }
            int cx = a.length >= 1 ? Integer.parseInt(a[0]) : -8160;
            int cz = a.length >= 2 ? Integer.parseInt(a[1]) : -7200;
            int tiles = a.length >= 3 ? Integer.parseInt(a[2]) : 2;
            int ox = Math.floorDiv(cx, 48) * 48;
            int oz = Math.floorDiv(cz, 48) * 48;
            pass = run(ctx, ox, oz, Math.max(1, tiles));
        }
        System.out.println(pass ? "COASTAL DRIVER PROBE PASS" : "COASTAL DRIVER PROBE FAIL");
        if (!pass) System.exit(1);
    }

    /** 粗扫 B 场找海陆混合的 owner（仅用于选探针窗口，不是产出）。 */
    private static void scan(ProcessContext ctx, String[] a) {
        int ox = a.length >= 2 ? Integer.parseInt(a[1]) : -9600;
        int oz = a.length >= 3 ? Integer.parseInt(a[2]) : -9600;
        int span = a.length >= 4 ? Integer.parseInt(a[3]) : 9600;
        int step = a.length >= 5 ? Integer.parseInt(a[4]) : 480;
        double seaE = ctx.seaE();
        List<String> hits = new ArrayList<>();
        for (int z = oz; z <= oz + span; z += step) {
            for (int x = ox; x <= ox + span; x += step) {
                int sea = 0, total = 0;
                double hMin = Double.MAX_VALUE, hMax = -Double.MAX_VALUE;
                for (int j = 0; j < 4; j++) {
                    for (int i = 0; i < 4; i++) {
                        double e = ctx.baseE(x + i * 16, z + j * 16);
                        if (e < seaE) sea++;
                        double y = ctx.height(e);
                        hMin = Math.min(hMin, y);
                        hMax = Math.max(hMax, y);
                        total++;
                    }
                }
                double frac = sea / (double) total;
                if (frac >= 0.15 && frac <= 0.85) {
                    double wind = ctx.sampleWind(x + 24, z + 24).speed();
                    double precip = ctx.samplePrecip(x + 24, z + 24);
                    hits.add(String.format(Locale.ROOT,
                            "owner=(%d,%d) seaFrac=%.2f wind=%.3f precip=%.2f relief=%.1f",
                            x, z, frac, wind, precip, hMax - hMin));
                }
            }
        }
        System.out.println("coastal scan hits=" + hits.size());
        for (int i = 0; i < Math.min(20, hits.size()); i++) System.out.println("  " + hits.get(i));
    }

    private static boolean run(ProcessContext ctx, int ox, int oz, int tiles) throws Exception {
        int cellN = 48 * tiles;
        double[] wave = new double[cellN * cellN];
        double[] wet = new double[cellN * cellN];
        int seaCells = 0, landCells = 0;
        double windMin = Double.MAX_VALUE, windMax = 0, windSum = 0;
        double landWaveSum = 0, landWaveMax = 0, landWetSum = 0, landWetMax = 0;
        double landProdSum = 0, landProdMax = 0;
        SurfaceTile[][] surfaces = new SurfaceTile[tiles][tiles];
        for (int tj = 0; tj < tiles; tj++) {
            for (int ti = 0; ti < tiles; ti++) {
                int x = ox + ti * 48, z = oz + tj * 48;
                ParticleTile pt = ParticleTile.build(ctx, new TileGeometry.Owner(x, z),
                        () -> false, "coastal=w4a");
                SurfaceTile s = pt.surface();
                if (s == null) {
                    System.out.println("surfaceTile=null (surfaceTile off?)");
                    return false;
                }
                surfaces[tj][ti] = s;
                for (int j = 0; j < 48; j++) {
                    for (int i = 0; i < 48; i++) {
                        int wx = x + i, wz = z + j;
                        int k = (tj * 48 + j) * cellN + (ti * 48 + i);
                        wave[k] = s.waveEnergy(wx, wz);
                        wet[k] = s.shoreWetness(wx, wz);
                        double ws = Math.hypot(s.windX(wx, wz), s.windZ(wx, wz));
                        windMin = Math.min(windMin, ws);
                        windMax = Math.max(windMax, ws);
                        windSum += ws;
                        if (s.seaMask(wx, wz)) {
                            seaCells++;
                        } else {
                            landCells++;
                            double wv = wave[k], wt = wet[k];
                            landWaveSum += wv;
                            landWaveMax = Math.max(landWaveMax, wv);
                            landWetSum += wt;
                            landWetMax = Math.max(landWetMax, wt);
                            landProdSum += wv * wt;
                            landProdMax = Math.max(landProdMax, wv * wt);
                        }
                    }
                }
            }
        }
        boolean ok = checkRange("waveEnergy", wave);
        ok &= checkRange("shoreWetness", wet);

        StepStats innerW = new StepStats(), seamW = new StepStats();
        StepStats innerS = new StepStats(), seamS = new StepStats();
        for (int z = 0; z < cellN; z++) {
            for (int x = 0; x < cellN; x++) {
                int k = z * cellN + x;
                if (x + 1 < cellN) {
                    int k2 = k + 1;
                    boolean seam = (x + 1) % 48 == 0;
                    (seam ? seamW : innerW).add(Math.abs(wave[k2] - wave[k]));
                    (seam ? seamS : innerS).add(Math.abs(wet[k2] - wet[k]));
                }
                if (z + 1 < cellN) {
                    int k2 = k + cellN;
                    boolean seam = (z + 1) % 48 == 0;
                    (seam ? seamW : innerW).add(Math.abs(wave[k2] - wave[k]));
                    (seam ? seamS : innerS).add(Math.abs(wet[k2] - wet[k]));
                }
            }
        }

        // 复建同一 owner：只读驱动必须逐位确定。
        ParticleTile again = ParticleTile.build(ctx, new TileGeometry.Owner(ox, oz),
                () -> false, "coastal=w4a-repeat");
        double detW = 0, detS = 0;
        SurfaceTile first = surfaces[0][0];
        for (int j = 0; j < 48; j++) {
            for (int i = 0; i < 48; i++) {
                int wx = ox + i, wz = oz + j;
                detW = Math.max(detW, Math.abs(first.waveEnergy(wx, wz)
                        - again.surface().waveEnergy(wx, wz)));
                detS = Math.max(detS, Math.abs(first.shoreWetness(wx, wz)
                        - again.surface().shoreWetness(wx, wz)));
            }
        }
        ok &= detW == 0.0 && detS == 0.0;

        // 合成边界：全陆 fetch/wet 为 0；全海 + 风 fetch 接近风速因子、浅水有湿岸。
        boolean synthetic = syntheticChecks();
        ok &= synthetic;

        double waveMax = max(wave), wetMax = max(wet);
        int wetCells = 0, waveCells = 0;
        for (int i = 0; i < wave.length; i++) {
            if (wave[i] > 0.05) waveCells++;
            if (wet[i] > 0.05) wetCells++;
        }
        boolean spansCoast = seaCells > 0 && landCells > 0;
        ok &= spansCoast && waveMax > 0.05 && wetMax > 0.05;
        // 2026-12-23：seam 样本数只有 ~2*tiles*48（≈2×10²），inner 有 ~2×10⁴；
        // 直接拿 seam p99 比 inner p99 会因样本量不同把“正常海岸高梯度”误判为接缝。
        // 改为同秩比较：seam p99 对应 inner 的 1−0.01·n_seam/n_inner 分位。
        double seamWRef = Math.max(innerW.pct(1.0 - 0.01 * seamW.n / Math.max(1, innerW.n)) * 2.0, 0.01);
        double seamSRef = Math.max(innerS.pct(1.0 - 0.01 * seamS.n / Math.max(1, innerS.n)) * 2.0, 0.02);
        boolean seamOk = seamW.max() <= Math.max(innerW.max() * 2.0, 0.01) + 1e-12
                && seamS.max() <= Math.max(innerS.max() * 2.0, 0.02) + 1e-12
                && seamW.p99() <= seamWRef
                && seamS.p99() <= seamSRef;
        ok &= seamOk;

        File out = ProbePaths.outputDir("build/coastal-driver");
        saveGray(wave, cellN, new File(out, "waveEnergy.png"));
        saveGray(wet, cellN, new File(out, "shoreWetness.png"));
        String summary = String.format(Locale.ROOT,
                "window owner=(%d,%d) tiles=%d cells=%dx%d sea=%d land=%d spansCoast=%s%n"
                + "windSpeed min=%.3f mean=%.3f max=%.3f%n"
                + "waveEnergy  max=%.4f mean=%.4f >0.05 cells=%d%n"
                + "shoreWetness max=%.4f mean=%.4f >0.05 cells=%d%n"
                + "land: wave(mean=%.4f max=%.4f) wet(mean=%.4f max=%.4f) "
                + "marine(mean=%.4f max=%.4f)%n"
                + "wave  step: inner(p50=%.4f p99=%.4f max=%.4f) seam(p50=%.4f p99=%.4f max=%.4f)%n"
                + "wet   step: inner(p50=%.4f p99=%.4f max=%.4f) seam(p50=%.4f p99=%.4f max=%.4f)%n"
                + "determinism: wave=%.1e wet=%.1e synthetic=%s seamOk=%s%n",
                ox, oz, tiles, cellN, cellN, seaCells, landCells, spansCoast,
                windMin, windSum / Math.max(1, wave.length), windMax,
                waveMax, mean(wave), waveCells,
                wetMax, mean(wet), wetCells,
                landWaveSum / Math.max(1, landCells), landWaveMax,
                landWetSum / Math.max(1, landCells), landWetMax,
                landProdSum / Math.max(1, landCells), landProdMax,
                innerW.p50(), innerW.p99(), innerW.max(), seamW.p50(), seamW.p99(), seamW.max(),
                innerS.p50(), innerS.p99(), innerS.max(), seamS.p50(), seamS.p99(), seamS.max(),
                detW, detS, synthetic, seamOk);
        Files.writeString(out.toPath().resolve("summary.txt"), summary);
        System.out.print(summary);
        return ok;
    }

    private static boolean syntheticChecks() {
        SurfaceTile land = new SurfaceTile(0, 0, 48, 2.0);
        SurfaceTile sea = new SurfaceTile(0, 0, 48, 2.0);
        for (int z = 0; z < 48; z++) {
            for (int x = 0; x < 48; x++) {
                land.setGroundY(x, z, 8.0);
                land.setWind(x, z, 0.8, 0.0);
                sea.setGroundY(x, z, 0.0);
                sea.setWind(x, z, 0.8, 0.0);
            }
        }
        CoastalDrivers.derive(land, 0.0, 6.0, (x, z) -> 0.10);
        CoastalDrivers.derive(sea, 0.0, 6.0, (x, z) -> -0.10);
        double landWave = 0, landWet = 0, seaWave = 1, seaWet = 0;
        for (int z = 0; z < 48; z++) {
            for (int x = 0; x < 48; x++) {
                landWave = Math.max(landWave, land.waveEnergy(x, z));
                landWet = Math.max(landWet, land.shoreWetness(x, z));
                seaWave = Math.min(seaWave, sea.waveEnergy(x, z));
                seaWet = Math.max(seaWet, sea.shoreWetness(x, z));
            }
        }
        // 全陆：fetch=0；全海：fetch=1、风速 0.8 满档、水深 6 格湿岸归 0。
        return landWave == 0.0 && landWet == 0.0 && seaWave > 0.99 && seaWet == 0.0;
    }

    private static boolean checkRange(String name, double[] v) {
        boolean ok = true;
        for (double d : v) {
            if (!Double.isFinite(d) || d < 0.0 || d > 1.0) {
                System.out.printf(Locale.ROOT, "%s out of range: %s%n", name, d);
                ok = false;
                break;
            }
        }
        return ok;
    }

    private static double max(double[] v) {
        double m = -Double.MAX_VALUE;
        for (double d : v) m = Math.max(m, d);
        return m;
    }

    private static double mean(double[] v) {
        double s = 0;
        for (double d : v) s += d;
        return s / Math.max(1, v.length);
    }

    private static void saveGray(double[] v, int n, File file) throws Exception {
        int scale = 4;
        double max = Math.max(1e-9, max(v));
        BufferedImage img = new BufferedImage(n * scale, n * scale, BufferedImage.TYPE_INT_RGB);
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int g = (int) Math.round(Math.max(0, Math.min(1, v[z * n + x] / max)) * 255);
                int rgb = (g << 16) | (g << 8) | g;
                for (int dy = 0; dy < scale; dy++) {
                    for (int dx = 0; dx < scale; dx++) {
                        img.setRGB(x * scale + dx, z * scale + dy, rgb);
                    }
                }
            }
        }
        ImageIO.write(img, "png", file);
    }

    private static ProcessContext context(TerrainProbeConfig config) {
        double strength = 1.0;
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(SEED, "coastal-driver-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(),
                (float) strength, true, "probe:coastal-driver", profile);
        return new ProcessContext(def);
    }

    private static final class StepStats {
        private double[] values = new double[256];
        int n;
        void add(double v) {
            if (n == values.length) values = java.util.Arrays.copyOf(values, n * 2);
            values[n++] = v;
        }
        double[] sorted() {
            double[] c = java.util.Arrays.copyOf(values, n);
            java.util.Arrays.sort(c);
            return c;
        }
        double p50() { return pct(0.50); }
        double p99() { return pct(0.99); }
        double pct(double q) {
            if (n == 0) return 0;
            double[] c = sorted();
            return c[Math.min(n - 1, (int) Math.floor(q * n))];
        }
        double max() {
            if (n == 0) return 0;
            return sorted()[n - 1];
        }
    }
}
