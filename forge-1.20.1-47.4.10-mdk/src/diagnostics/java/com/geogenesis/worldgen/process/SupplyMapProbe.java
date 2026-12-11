package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;

/**
 * S2.4a 供给图探针：逐格毛侵蚀 supply + 最终坡度 + 低坡候选汇叠加。
 * 只读诊断，不改高度、不改默认；用于设计 S2.4b 沉积选址。
 *
 * <p>用法：{@code gradlew runSupplyMapProbe -PprobeArgs="sizeWu cx cz [profile] [tag]"}；
 * 输出固定目录 {@code build/supply-map/}。</p>
 */
public final class SupplyMapProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    /** 低坡候选阈值（块/wu）；1wu≈2 块，0.35 ≈ 10°。 */
    private static final double SLOPE_MAX = 0.35;
    /** supply 显示上限（e），按首轮量级定。 */
    private static final double SUPPLY_MAX = 0.05;

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        int size = a.length >= 1 ? Integer.parseInt(a[0]) : 144;
        double cx = a.length >= 2 ? Double.parseDouble(a[1]) : 45000;
        double cz = a.length >= 3 ? Double.parseDouble(a[2]) : -4100;
        String profileId = a.length >= 4 ? a[3] : HeightProfile.V2_ID;
        String tag = ProbePaths.sanitizeSegment(a.length >= 5 ? a[4]
                : "size" + size + "-" + (int) cx + "-" + (int) cz);
        HeightProfile profile = HeightProfile.fromId(profileId);

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            File out = ProbePaths.outputDir("build/supply-map");
            Files.writeString(out.toPath().resolve("run.txt"),
                    "tag=" + tag + " profile=" + profileId + " sizeWu=" + size
                            + " center=" + cx + "," + cz + "\n");
            run(ctx, out, size, cx, cz, profileId);
        }
        System.out.println("S2.4a SUPPLY MAP PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "s24-supply-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:s24", profile);
        return new ProcessContext(def);
    }

    private static void run(ProcessContext ctx, File out, int size, double cx, double cz,
                            String profile) throws IOException {
        int ax0 = Math.floorDiv((int) Math.floor(cx - size / 2.0), 48) * 48;
        int az0 = Math.floorDiv((int) Math.floor(cz - size / 2.0), 48) * 48;
        int n = Math.max(1, (int) Math.ceil(size / 48.0));
        int px = 48 * n;
        double[][] h = new double[px][px];
        double[][] supply = new double[px][px];

        for (int oz = 0; oz < n; oz++) for (int ox = 0; ox < n; ox++) {
            TileGeometry.Owner owner = new TileGeometry.Owner(ax0 + ox * 48, az0 + oz * 48);
            ParticleTile tile = ParticleTile.build(ctx, owner, () -> false, "s24=supply",
                    null, null, false, true, true);
            for (int j = 0; j < 48; j++) for (int i = 0; i < 48; i++) {
                int wx = owner.x() + i, wz = owner.z() + j;
                int py = oz * 48 + j, pxx = ox * 48 + i;
                double eB = ctx.baseE(wx, wz);
                h[py][pxx] = ctx.height(eB + tile.at(wx, wz));
                supply[py][pxx] = tile.supplyAt(wx, wz);
            }
        }

        double[] slopes = new double[px * px];
        double totalSupply = 0, lowSlopeSupply = 0, candidateSupply = 0;
        int nonzero = 0, lowSlope = 0, candidates = 0, land = 0;
        BufferedImage supplyImg = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        BufferedImage slopeImg = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        BufferedImage sinkImg = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < px; y++) for (int x = 0; x < px; x++) {
            double z = h[y][x];
            boolean isLand = z > 63.0;
            if (isLand) land++;
            double dx = (h[y][Math.min(px - 1, x + 1)] - h[y][Math.max(0, x - 1)]) * 0.5;
            double dz = (h[Math.min(px - 1, y + 1)][x] - h[Math.max(0, y - 1)][x]) * 0.5;
            double slope = Math.hypot(dx, dz);
            slopes[y * px + x] = isLand ? slope : 0;
            double s = supply[y][x];
            if (s > 0) { nonzero++; totalSupply += s; }
            boolean low = isLand && slope <= SLOPE_MAX;
            boolean cand = low && s > 1e-6;
            if (low) lowSlope++;
            if (low && s > 0) lowSlopeSupply += s;
            if (cand) { candidates++; candidateSupply += s; }

            supplyImg.setRGB(x, y, supplyColor(s, z));
            int g = (int) (255 * Math.min(1.0, slope / 1.2));
            slopeImg.setRGB(x, y, (z > 63 ? ((g << 16) | (g << 8) | g)
                    : ((20 << 16) | (50 << 8) | 90)));
            int rgb;
            if (!isLand) rgb = (20 << 16) | (50 << 8) | 90;
            else if (cand) rgb = (255 << 16) | (255 << 8) | 255;
            else if (low) rgb = (40 << 16) | (90 << 8) | 220;
            else if (s > 1e-6) rgb = (200 << 16) | (40 << 8) | 40;
            else { int q = (int) (120 + 80 * Math.min(1.0, slope / 1.2)); rgb = (q << 16) | (q << 8) | q; }
            sinkImg.setRGB(x, y, rgb);
        }

        Arrays.sort(slopes);
        ImageIO.write(supplyImg, "png", new File(out, "supply.png"));
        ImageIO.write(slopeImg, "png", new File(out, "slope.png"));
        ImageIO.write(sinkImg, "png", new File(out, "sinks.png"));

        StringBuilder sb = new StringBuilder();
        sb.append("=== S2.4a supply map ===\n")
                .append("seed=").append(SEED).append(" profile=").append(profile)
                .append(" sizeWu=").append(size).append(" center=").append(cx).append(',').append(cz)
                .append(" owners=").append(n * n).append('\n')
                .append(String.format(Locale.ROOT, "land=%.1f%%  supply nonzero=%d cells total=%.6f e%n",
                        100.0 * land / (px * px), nonzero, totalSupply))
                .append(String.format(Locale.ROOT,
                        "slope p50/p90=%.3f/%.3f blocks-per-wu  lowSlope(≤%.2f)=%d cells supply=%.6f%n",
                        slopes[px * px / 2], slopes[(int) (px * px * 0.9)], SLOPE_MAX,
                        lowSlope, lowSlopeSupply))
                .append(String.format(Locale.ROOT,
                        "candidates(lowSlope+supply)=%d cells supply=%.6f (%.1f%% of total)%n",
                        candidates, candidateSupply, 100.0 * candidateSupply / Math.max(1e-12, totalSupply)))
                .append("images: supply.png / slope.png / sinks.png (white=candidate, blue=lowSlope, red=supply-only)\n");
        Files.writeString(out.toPath().resolve("summary.txt"), sb.toString());
        System.out.print(sb);
    }

    private static int supplyColor(double s, double height) {
        if (height <= 63.0) return (20 << 16) | (50 << 8) | 90;
        double t = Math.min(1.0, Math.max(0.0, s / SUPPLY_MAX));
        int r = (int) (255 * t);
        int g = (int) (40 * (1 - t));
        return (r << 16) | (g << 8) | (g << 8);
    }
}
