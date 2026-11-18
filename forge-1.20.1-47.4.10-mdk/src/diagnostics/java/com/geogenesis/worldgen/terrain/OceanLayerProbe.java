package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphOceanAssembler;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/**
 * <b>海洋地形分层渲染探针（2026-11-18）</b>——回应用户
 * 「把这张图从零到现在分阶段一步步渲染出来。我感觉现在的世界地形有点奇怪，特别是海洋地形」。
 *
 * <p>把海洋 e 的合成链拆成 7 层，<b>每层只比上一层多一件事</b>，同窗口同配色逐层出图。
 * 哪一层开始出现"怪相"，问题就出在哪一层：</p>
 *
 * <ol>
 *   <li><b>L0 大陆场</b>——{@code ContinentField c ∈[−1,1]} 灰度。所有分段的输入坐标
 *       {@code edge=(c+1)/2}。如果 c 本身有奇怪结构，下游全都会继承。</li>
 *   <li><b>L1 构造海床裸值</b>——{@code CrustField.eBase}（板块年龄律给的深海基面，
 *       无剖面无特征无噪声）。这是"构造应该给的海洋"。</li>
 *   <li><b>L2 构造海床+板块特征</b>——L1 + {@code OceanFeatures.total}
 *       （洋中脊/海山/弧沟增量，与生产同一绑定公式）。</li>
 *   <li><b>L3 参考原样缝合</b>——装配器裸构造（Perlin 深海 + 两段线性缝合接陆），
 *       历史起点对照。</li>
 *   <li><b>L4 构造接管+线性缝合</b>——deep 锚换 CrustField（纯 eBase 绑定，无特征），
 *       缝合仍是线性。看"构造接管"本身。</li>
 *   <li><b>L5 三段剖面缝合</b>——同 L4 绑定 + {@code enableCoastalDetail}
 *       （现行深海→浅海→岸三段 + cliff + oceanDetail）。看"三段替换线性"带来什么
 *       （海岸悬崖嫌疑层）。</li>
 *   <li><b>L6 生产最终</b>——{@code sampleE}（= L5 绑定再 + 特征增量 + 主动陆缘削减）。
 *       与已交付的 hillshade.png 同源，作对拍锚点。</li>
 * </ol>
 *
 * <p>逐层差值（格）随附统计：max|Δ| / 均值|Δ|，量化每层贡献。</p>
 *
 * <p>用法：{@code gradlew runOceanLayerProbe [-PprobeArgs="ox oz size step"]}<br>
 * 默认窗口与已交付全幅图一致（origin −5604,−5604 / 1401px / 8wu）。</p>
 */
public final class OceanLayerProbe {

    /** 正典种子（与 P1 / 全幅图一致）。 */
    private static final long SEED = 9139912035078620160L;
    /** 深海噪声种子偏移（{@code MorphTerrainSampler.OCEAN_SEED_OFFSET} 包私有，此处复制）。 */
    private static final long OCEAN_SEED_OFFSET = 3L;
    /** 陆侧格/e（{@code MorphOceanAssembler.BLOCKS_PER_E_LAND} 私有，复制）。 */
    private static final double BLOCKS_PER_E_LAND = 236.0;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int ox = args.length > 0 ? Integer.parseInt(args[0]) : -5604;
        int oz = args.length > 1 ? Integer.parseInt(args[1]) : -5604;
        int size = args.length > 2 ? Integer.parseInt(args[2]) : 1401;
        int step = args.length > 3 ? Integer.parseInt(args[3]) : 8;
        File outDir = new File("build/stripe/layers");
        //noinspection ResultOfMethodCallIgnored
        outDir.mkdirs();

        TerrainParams p = TerrainParams.defaults();
        MorphTerrainSampler smp = new MorphTerrainSampler(SEED, p, p.minY(), p.maxY());
        TectonicField tect = new TectonicField(SEED);
        OceanFeatures feats = new OceanFeatures();
        feats.seed(SEED);
        // 与生产一致：海山深度门控读 CrustField 裸 eBase（MorphTerrainSampler:247）
        feats.setSeamountDepthChecker((x, z) ->
                CrustField.of(tect.sample(x, z), x, z, SEED).eBase());

        // 三个装配器变体（陆地层与大陆场与生产同源）
        var legacy = new MorphOceanAssembler(smp::landE, smp::continentality, SEED + OCEAN_SEED_OFFSET);
        // L4/L5 共用的纯 eBase 绑定：bind[0] 每像素先算好（深海锚，格，钳浅水锚）
        double[] bind = new double[1];
        java.util.function.BiFunction<Double, Double, MorphOceanAssembler.CrustAnchors> pureBind =
                (x, z) -> new MorphOceanAssembler.CrustAnchors(bind[0], MorphOceanAssembler.shallowBlocks());
        var tectLinear = new MorphOceanAssembler(smp::landE, smp::continentality, SEED + OCEAN_SEED_OFFSET)
                .withCrustProfile(pureBind::apply);
        var tect3seg = new MorphOceanAssembler(smp::landE, smp::continentality, SEED + OCEAN_SEED_OFFSET)
                .enableCoastalDetail(SEED)
                .withCrustProfile(pureBind::apply);

        String[] names = {
                "L0-continent-field", "L1-crust-ebase", "L2-ebase-plus-features",
                "L3-legacy-linear-stitch", "L4-tectonic-linear-stitch",
                "L5-tectonic-3segment", "L6-final-production"};
        double[][][] layers = new double[names.length][size][size];

        long t0 = System.currentTimeMillis();
        for (int py = 0; py < size; py++) {
            double z = oz + py * (double) step;
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step;
                // L0 大陆场
                layers[0][py][px] = smp.continentality(x, z);
                // L1 构造海床裸值 / L2 +板块特征
                TectonicField.Sample ts = tect.sample(x, z);
                double eBase = CrustField.of(ts, x, z, SEED).eBase();
                layers[1][py][px] = eBase;
                var fr = feats.compute(x, z, Math.min(eBase, 0.0), eBase, ts, tect.oceanProfile(ts));
                layers[2][py][px] = eBase + fr.total;
                // L4/L5 的绑定值（深海锚，格，钳浅水锚——与生产同式，无特征无陆缘削减）
                bind[0] = Math.min(eBase * MorphOceanAssembler.BLOCKS_PER_E_SEA,
                        MorphOceanAssembler.shallowBlocks());
                // L3 / L4 / L5 装配器输出
                layers[3][py][px] = legacy.e(x, z);
                layers[4][py][px] = tectLinear.e(x, z);
                layers[5][py][px] = tect3seg.e(x, z);
                // L6 生产最终
                layers[6][py][px] = smp.sampleE(x, z);
            }
            if (py % 100 == 0) {
                long dt = System.currentTimeMillis() - t0;
                long eta = py == 0 ? 0 : dt * (size - py) / py;
                System.out.printf(Locale.ROOT, "  行 %d/%d  已用 %.0fs  预计还需 %.0fs%n",
                        py, size, dt / 1000.0, eta / 1000.0);
                System.out.flush();
            }
        }
        long dt = System.currentTimeMillis() - t0;
        System.out.printf(Locale.ROOT, "%n采样完成：%d² 点 / %.1fs%n%n", size, dt / 1000.0);

        // 逐层统计 + 相邻层差值（格）
        for (int i = 0; i < names.length; i++) {
            double mn = 1e9, mx = -1e9, sum = 0;
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    double v = layers[i][py][px];
                    mn = Math.min(mn, v); mx = Math.max(mx, v); sum += v;
                }
            }
            System.out.printf(Locale.ROOT, "%-28s  e ∈ [%+.4f, %+.4f]  均值 %+.4f%n",
                    names[i], mn, mx, sum / (size * (double) size));
            if (i > 0) printDiff(names[i - 1], names[i], layers[i - 1], layers[i], size, step);
        }

        // 出图：L0 灰度；L1/L2 纯海床（无陆地）；L3~L6 全缝合（带海岸线描边）
        renderGray(layers[0], new File(outDir, names[0] + ".png"), size);
        renderLayer(layers[1], new File(outDir, names[1] + ".png"), size, step, false);
        renderLayer(layers[2], new File(outDir, names[2] + ".png"), size, step, false);
        for (int i = 3; i < names.length; i++) {
            renderLayer(layers[i], new File(outDir, names[i] + ".png"), size, step, true);
        }
        System.out.println("\n图输出 → " + outDir.getAbsolutePath());
    }

    /** 相邻层差值统计（换算成格：海侧 127 格/e，陆侧 236 格/e，按目标层符号）。 */
    private static void printDiff(String from, String to, double[][] a, double[][] b, int size, int step) {
        double mx = 0, sum = 0;
        long n = 0;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double d = Math.abs(b[py][px] - a[py][px]);
                double blocks = d * (b[py][px] >= 0 ? BLOCKS_PER_E_LAND : MorphOceanAssembler.BLOCKS_PER_E_SEA);
                mx = Math.max(mx, blocks);
                sum += blocks;
                n++;
            }
        }
        System.out.printf(Locale.ROOT, "    Δ %-24s → %-24s  max|Δ|=%.1f 格  均值|Δ|=%.3f 格%n",
                from, to, mx, sum / n);
    }

    /** 灰度渲染（大陆场 c ∈ [−1,1] → 0~255）。 */
    private static void renderGray(double[][] f, File out, int size) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int g = (int) Math.round(127.5 + 127.5 * Math.max(-1, Math.min(1, f[py][px])));
                img.setRGB(px, py, (g << 16) | (g << 8) | g);
            }
        }
        ImageIO.write(img, "png", out);
        System.out.println("  写出 " + out.getName());
    }

    /**
     * hillshade + 测高配色渲染——与 {@code TerrainStripePngProbe.render}（useRealE 臂）
     * 同口径：hypoColor 海平面锚定配色 + 左上光源 hillshade + 海岸线描边。
     * 梯度纵向换算沿用 192 格/e（与既有 hillshade.png 一致，便于直接对拍；
     * 海侧实际 127 格/e ⇒ 海底起伏在图上略放大，不影响结构判读）。
     *
     * @param hasLand false = 纯海床层（无陆侧色，全部按水下归一化）
     */
    private static void renderLayer(double[][] f, File out, int size, int step,
                                    boolean hasLand) throws Exception {
        double seaMax = 1e-6, landMax = 1e-6;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double v = f[py][px];
                if (v < 0) seaMax = Math.max(seaMax, -v);
                else landMax = Math.max(landMax, v);
            }
        }
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int[] rgb = hypoColor(f[py][px], seaMax, landMax);
                int x1 = Math.max(0, px - 1), x2 = Math.min(size - 1, px + 1);
                int y1 = Math.max(0, py - 1), y2 = Math.min(size - 1, py + 1);
                double gx = (f[py][x2] - f[py][x1]) / ((x2 - x1) * (double) step);
                double gz = (f[y2][px] - f[y1][px]) / ((y2 - y1) * (double) step);
                double nx = -gx * 192.0, ny = -gz * 192.0, nz = 1.0;
                double nl = Math.sqrt(nx * nx + ny * ny + 1.0);
                double lx = -0.5, lz = -0.3, ly = 1.0;
                double ll = Math.sqrt(lx * lx + lz * lz + ly * ly);
                double dot = (nx * lx + ny * lz + nz * ly) / (nl * ll);
                double relief = f[py][px] >= 0 ? 0.35 : 0.22;
                double shade = (1.0 - relief * 0.5) + relief * Math.max(0.0, dot);
                int r = (int) Math.min(255, rgb[0] * shade);
                int g = (int) Math.min(255, rgb[1] * shade);
                int b = (int) Math.min(255, rgb[2] * shade);
                img.setRGB(px, py, (r << 16) | (g << 8) | b);
            }
        }
        if (hasLand) {
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    double v = f[py][px];
                    boolean edge = px > 0 && (f[py][px - 1] >= 0) != (v >= 0);
                    edge |= py > 0 && (f[py - 1][px] >= 0) != (v >= 0);
                    if (edge) img.setRGB(px, py, 0x1A2E3A);
                }
            }
        }
        ImageIO.write(img, "png", out);
        System.out.println("  写出 " + out.getName());
    }

    // ==== 测高配色（TerrainStripePngProbe.hypoColor / interpStops 复制，保持同口径）====

    private static int[] hypoColor(double e, double seaMax, double landMax) {
        if (e < 0.0) {
            double d = Math.min(1.0, -e / Math.max(1e-6, seaMax));
            d = Math.pow(d, 0.75);
            int[][] sea = {
                {120, 180, 215}, {75, 145, 200}, {42, 100, 165}, {20, 55, 115}, {10, 25, 70}};
            return interpStops(sea, d);
        }
        double h = Math.min(1.0, e / Math.max(1e-6, landMax));
        int[][] land = {
            {104, 150, 88}, {128, 168, 92}, {168, 182, 104},
            {186, 158, 108}, {200, 196, 190}, {255, 255, 255}};
        return interpStops(land, h);
    }

    private static int[] interpStops(int[][] stops, double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        double x = t * (stops.length - 1);
        int i = (int) Math.min(stops.length - 2, Math.floor(x));
        double f = x - i;
        return new int[]{
            (int) (stops[i][0] + (stops[i + 1][0] - stops[i][0]) * f),
            (int) (stops[i][1] + (stops[i + 1][1] - stops[i][1]) * f),
            (int) (stops[i][2] + (stops[i + 1][2] - stops[i][2]) * f)};
    }

    private OceanLayerProbe() { }
}
