package com.geogenesis.worldgen.terrain;

import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/**
 * 形态层出图（2026-12-03）：把地形拆开看每一层的<b>形状</b>，而不是数值。
 *
 * <h2>★ 2026-12-03 改：窗口改为「1~2 块大陆」，不再出全图</h2>
 * <p>此前固定出 10000 格、居中在原点。原点常常落在海上，整图左上一片深蓝，
 * 既看不出大陆轮廓也看不出山地形态 —— <b>那种全图只能看格局，不能验收形态</b>。
 * 现在默认：</p>
 * <ul>
 *   <li><b>自动找一块大陆的心脏</b>：粗网格扫描 {@code crust}，取最高值点作为窗口中心；</li>
 *   <li><b>窗口 = 2.2 个大陆格距</b>（默认格距 11500 ⇒ 约 25300 格），
 *       正好装下 1~2 块大陆及其间的海峡/洋盆；</li>
 *   <li>可用命令行覆盖：{@code <spanBlocks> [cx] [cz]}，不给 cx/cz 则自动定心。</li>
 * </ul>
 *
 * <h2>四层</h2>
 * <ol>
 *   <li>{@code crust}：大陆形状（陆核轮廓、半岛、内海）</li>
 *   <li>{@code h0}：陆侧背景起伏（与地壳无关的板内长波隆坳）</li>
 *   <li>{@code height}：最终高度</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runV2LayersShapeProbe}（默认窗口）</p>
 * <p>覆盖：{@code gradlew runV2LayersShapeProbe -Pv2Args="25300 16201 -55775"}</p>
 */
public final class V2LayersShapeProbe {
    /**
     * 默认种子 = <b>生产探针同一个种子</b>。
     *
     * <p>★ 2026-12-04 修：此前用 {@code 12345}，而 {@code WorldOverviewProbe} 用
     * {@code 9139912035078620160} —— 两张图是<b>两个不同的世界</b>，
     * 放在一起对照自然毫无关联（用户直接指出）。现在默认一致，
     * 并可用命令行第一个参数覆盖。</p>
     */
    private static final long DEFAULT_SEED = 9_139_912_035_078_620_160L;
    private static final double HS = 2.0;
    private static final double SPACING = 3_600.0;
    /** 输出图片边长（像素）。 */
    private static final int SIZE = 640;
    /** 默认窗口跨度 ÷ 大陆格距：2.2 ⇒ 装下 1~2 块大陆。 */
    private static final double DEFAULT_SPAN_PER_CONTINENT = 2.2;

    private V2LayersShapeProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        // 参数：<seed> [span] [cx] [cz]   —— seed 必须与生产图一致才能对照
        long seed = args.length >= 1 ? Long.parseLong(args[0]) : DEFAULT_SEED;
        V2InfiniteTerrain terrain = buildTerrain(seed);

        double span = args.length >= 2 ? Double.parseDouble(args[1])
                : V2InfiniteCrustField.DEFAULT_CONTINENT_GRID * DEFAULT_SPAN_PER_CONTINENT;
        double cx;
        double cz;
        if (args.length >= 4) {
            cx = Double.parseDouble(args[2]);
            cz = Double.parseDouble(args[3]);
        } else {
            double[] centre = findContinentCentre(terrain, span);
            cx = centre[0];
            cz = centre[1];
            System.out.printf(Locale.ROOT, "auto centre: (%.0f, %.0f)%n", cx, cz);
        }
        double bpp = span / SIZE;
        double half = span * 0.5;

        double[] crust = new double[SIZE * SIZE];
        // 构造带层（整体层的分布由它表达；H0 噪声已按用户口径移除）
        double[] belt = new double[SIZE * SIZE];
        double[] height = new double[SIZE * SIZE];
        // ★ 2026-12-03 诊断：不含构造趋势的基面，用于判定趋势层是不是伪影来源。
        double[] baseOnly = new double[SIZE * SIZE];
        // ★ 2026-12-03：高度图必须走<b>生产实际路径</b>，否则图不能作为验收依据。
        //
        //   生产接入（V2BaseProvider）用的是 baseHeightMetres（基底 + 生产 TectonicTrend），
        //   不含 detail/coast 细节噪声、也不做分位重映射（审查后移除，见 V2BaseProvider）。
        //   此前本探针画 terrain.height()（含细节噪声），与实机不一致。
        for (int j = 0; j < SIZE; j++) {
            double z = cz - half + (j + 0.5) * bpp;
            for (int i = 0; i < SIZE; i++) {
                double x = cx - half + (i + 0.5) * bpp;
                crust[j * SIZE + i] = terrain.crustField().crust(x, z);
                belt[j * SIZE + i] = terrain.baseComponents(
                        terrain.crustField().crust(x, z), x, z).belt();
                height[j * SIZE + i] = terrain.baseHeightMetres(x, z);
                baseOnly[j * SIZE + i] = terrain.baseComponents(
                        terrain.crustField().crust(x, z), x, z).total();
            }
        }

        // 1) crust：0=深海 1=厚陆
        write("1-crust.png", crust, v -> {
            if (v <= 0.0) return 0x14304F;
            return lerpColor(0x2C6E8F, 0x4E8A3B, Math.min(1.0, v * 1.6));
        });
        // 2) belt：蓝=裂谷沉降 红=造山抬升 灰=0
        double hMax = 1.0;
        for (double v : belt) hMax = Math.max(hMax, Math.abs(v));
        final double hAbs = hMax;
        write("2-belt.png", belt, v -> {
            double t = Math.max(-1.0, Math.min(1.0, v / hAbs));
            int m = (int) (200 * Math.abs(t));
            if (t > 0) return rgb(110 + m / 2, 110 - m / 3, 110 - m / 2);
            if (t < 0) return rgb(110 - m / 2, 110 - m / 3, 110 + m / 2);
            return 0x6E6E6E;
        });
        // 4) height：与预览同一套色带
        write("3-height.png", height, v -> {
            if (v <= 0) {
                double d = Math.min(-v, 5000.0) / 5000.0;
                if (d < 0.15) return lerpColor(0x346491, 0x264E78, d / 0.15);
                if (d < 0.5) return lerpColor(0x264E78, 0x20375C, (d - 0.15) / 0.35);
                return lerpColor(0x20375C, 0x122440, (d - 0.5) / 0.5);
            }
            double h = Math.min(v, 6000.0);
            if (h < 5) return 0xD2C8A0;
            if (h < 500) return lerpColor(0x46823E, 0x8CB464, (h - 5) / 495);
            if (h < 1500) return lerpColor(0x8CB464, 0xBEAA78, (h - 500) / 1000);
            if (h < 3000) return lerpColor(0x8C7864, 0xDCDCD7, (h - 1500) / 1500);
            return lerpColor(0xDCDCD7, 0xF5F8FA, Math.min(1.0, (h - 3000) / 3000));
        });

        // 5) hillshade：★ 唯一能看<b>形态</b>的图。
        //
        //   用户 2026-12-03 指出：前面的色带图只能看出"哪里是陆/海"，看不出起伏形态。
        //   这里用山体阴影（NW 光）叠色：陆地按高度着色再压暗/提亮，海洋按深度着色。
        //   梯度按「格」归一（bpp 已在采样步长里），所以光照不随窗口缩放变化。
        writeHillshade("4-hillshade.png", height, bpp);
        // 对照：同样的光照，但不含构造趋势 —— 若这张没有楔形/直边，伪影就来自趋势层。
        writeHillshade("5-hillshade-no-trend.png", baseOnly, bpp);
        // 基面的纯 ramp（不含构造带）—— 判定那些深色线是 ramp 还是 belt 造成的
        double[] rampOnly = new double[SIZE * SIZE];
        for (int j = 0; j < SIZE; j++) {
            double z = cz - half + (j + 0.5) * bpp;
            for (int i = 0; i < SIZE; i++) {
                double x = cx - half + (i + 0.5) * bpp;
                rampOnly[j * SIZE + i] = terrain.baseComponents(
                        terrain.crustField().crust(x, z), x, z).ramp();
            }
        }
        writeHillshade("6-hillshade-ramp-only.png", rampOnly, bpp);

        System.out.printf(Locale.ROOT,
                "=== 层形态图已输出 ===%n"
                        + "  seed: %d%n"
                        + "  窗口: 中心(%.0f, %.0f) 跨度 %.0f 格 (%.1f 格/像素)%n"
                        + "  belt: ±%.0f 米%n"
                        + "  → build/v2-preview/layers/%n",
                seed, cx, cz, span, bpp, hMax);
    }

    /**
     * 山体阴影渲染（NW 光）。陆海都参与光照，但按高度/深度着色：
     * 陆地绿→棕→白，海洋浅蓝→深蓝。这正是 Minecraft 里"看起来像什么"的近似。
     */
    private static void writeHillshade(String name, double[] data, double bpp) throws Exception {
        final double lx = -0.5;
        final double ly = 0.7;
        final double lz = 0.51;
        BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < SIZE; j++) {
            for (int i = 0; i < SIZE; i++) {
                int i0 = Math.max(0, i - 1);
                int i1 = Math.min(SIZE - 1, i + 1);
                int j0 = Math.max(0, j - 1);
                int j1 = Math.min(SIZE - 1, j + 1);
                double dhx = (data[j * SIZE + i1] - data[j * SIZE + i0]) / ((i1 - i0) * bpp);
                double dhz = (data[j1 * SIZE + i] - data[j0 * SIZE + i]) / ((j1 - j0) * bpp);
                // 垂直放大以显现缓坡（真实坡度 1:100 在阴影里几乎无差别）
                final double zScale = 8.0;
                double nx = -dhx * zScale;
                double ny = 1.0;
                double nz = -dhz * zScale;
                double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
                double d = (nx * lx + ny * ly + nz * lz) / Math.max(1e-9, len);
                double lightF = 0.35 + 0.65 * Math.max(0.0, d);
                double v = data[j * SIZE + i];
                int base = v <= 0 ? seaColor(v) : landColor(v);
                int r = (base >> 16) & 255;
                int g = (base >> 8) & 255;
                int b = base & 255;
                img.setRGB(i, j, rgb((int) (r * lightF), (int) (g * lightF), (int) (b * lightF)));
            }
        }
        File out = ProbePaths.outputFile("build/v2-preview/layers", name);
        ImageIO.write(img, "png", out);
        System.out.println("  wrote " + name);
    }

    private static int seaColor(double metres) {
        double d = Math.min(-metres, 5000.0) / 5000.0;
        if (d < 0.15) return lerpColor(0x5C8FB8, 0x2C6E96, d / 0.15);
        if (d < 0.5) return lerpColor(0x2C6E96, 0x1B4A70, (d - 0.15) / 0.35);
        return lerpColor(0x1B4A70, 0x0E2A48, (d - 0.5) / 0.5);
    }

    private static int landColor(double metres) {
        double h = Math.min(metres, 4000.0);
        if (h < 5) return 0xE0D8B0;
        if (h < 300) return lerpColor(0x4E8A3E, 0x74A85A, (h - 5) / 295);
        if (h < 900) return lerpColor(0x74A85A, 0x9CB070, (h - 300) / 600);
        if (h < 1600) return lerpColor(0x9CB070, 0xB49A78, (h - 900) / 700);
        if (h < 2600) return lerpColor(0xB49A78, 0xC8C0B8, (h - 1600) / 1000);
        return lerpColor(0xC8C0B8, 0xF2F5F8, Math.min(1.0, (h - 2600) / 1400));
    }

    private static V2InfiniteTerrain buildTerrain(long seed) {
        TectonicField tectonic = new TectonicField(seed,
                TerrainParams.defaults(),
                new TectonicField.Parameters(SPACING / HS, 0.45, 0.0, 1_000.0, 0.6, 2,
                        TectonicField.LayoutMode.V2_REFERENCE));
        return new V2InfiniteTerrain(seed, tectonic, HS,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS, 1.0);
    }

    /**
     * 粗网格扫描找一块大陆的心脏：取 {@code crust} 最高点。
     *
     * <p>扫描步长 = 1/4 大陆格距，覆盖 6×6 个格距的范围 —— 一定能命中至少一块大陆
     * （大陆格距 11500、存在概率 0.92）。扫描本身只读 crust，不改任何状态。</p>
     */
    private static double[] findContinentCentre(V2InfiniteTerrain terrain, double span) {
        double step = Math.max(200.0, V2InfiniteCrustField.DEFAULT_CONTINENT_GRID * 0.25);
        double reach = V2InfiniteCrustField.DEFAULT_CONTINENT_GRID * 3.0;
        double best = -Double.MAX_VALUE;
        double bx = 0.0;
        double bz = 0.0;
        for (double z = -reach; z <= reach; z += step) {
            for (double x = -reach; x <= reach; x += step) {
                double c = terrain.crustField().crust(x, z);
                if (c > best) {
                    best = c;
                    bx = x;
                    bz = z;
                }
            }
        }
        // 中心附近再细扫一遍，避免粗网格偏到大陆边缘。
        double fine = step * 0.25;
        for (double z = bz - step; z <= bz + step; z += fine) {
            for (double x = bx - step; x <= bx + step; x += fine) {
                double c = terrain.crustField().crust(x, z);
                if (c > best) {
                    best = c;
                    bx = x;
                    bz = z;
                }
            }
        }
        return new double[]{bx, bz};
    }

    private interface Paint {
        int color(double v);
    }

    private static void write(String name, double[] data, Paint paint) throws Exception {
        BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < SIZE; j++) {
            for (int i = 0; i < SIZE; i++) {
                int c = paint.color(data[j * SIZE + i]);
                // 颜色是 0xRRGGBB，BufferedImage.setRGB 直接用
                img.setRGB(i, j, c);
            }
        }
        File out = ProbePaths.outputFile("build/v2-preview/layers", name);
        ImageIO.write(img, "png", out);
        System.out.println("  wrote " + name);
    }

    private static int lerpColor(int a, int b, double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        int ar = (a >> 16) & 255;
        int ag = (a >> 8) & 255;
        int ab = a & 255;
        int br = (b >> 16) & 255;
        int bg = (b >> 8) & 255;
        int bb = b & 255;
        return rgb((int) Math.round(ar + (br - ar) * c),
                (int) Math.round(ag + (bg - ag) * c),
                (int) Math.round(ab + (bb - ab) * c));
    }

    private static int rgb(int r, int g, int b) {
        return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }
}