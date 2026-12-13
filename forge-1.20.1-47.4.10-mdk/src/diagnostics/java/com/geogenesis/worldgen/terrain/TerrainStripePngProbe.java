package com.geogenesis.worldgen.terrain;

import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * 地形条纹「可视化导出」探针（★ 2026-09-12，第三次实测反馈后新增）。
 *
 * <h3>为什么必须做图像导出（方法论反思）</h3>
 * <p>同一条纹伪影已"定位→修复→仍存在"循环三次。根本教训：
 * <b>阈值型数值探针</b>只能证明"某个量超阈值"，无法回答"画面看起来是否正常"，
 * 而伪影的最终判据是<b>视觉</b>的。故本探针先在<b>自己的渲染里重现伪影</b>，再据此定位。
 *
 * <h3>输出（build/stripe/）</h3>
 * <ul>
 *   <li>{@code eLand_contrast.png} —— eLand 局部对比拉伸（弱纹理放大到可见）</li>
 *   <li>{@code gradmag.png} —— |∇eLand|（gamma 提亮），细线=梯度脊会极亮</li>
 *   <li>{@code type_dominant.png} —— 主导地形类型着色（定位伪影落在哪种类型）</li>
 *   <li>{@code type_*.png} —— 各类型噪声单独渲染（逐配方排查）</li>
 * </ul>
 *
 * <p>自动定位：未指定 origin 时自动扫描寻找<b>陆地 + 丘陵/高原主导</b>的区域，
 * 以复现用户截图（陆地丘陵）而非默认的海域。
 *
 * <p>用法：{@code gradlew runTerrainStripePngProbe [-PprobeArgs="seed size step originX originZ [fast] [e]"]}
 * （第 6 参数 {@code fast} = 只出 [B] 全幅合成图（hillshade / type_dominant / gradmag），
 * 跳过耗时 90% 的逐类型权重渲染与剖面段——用于"只要一张全图看效果"的场合。
 * 第 7 参数 {@code e} = 出图用<b>最终高度 {@code c.e}</b>（含海陆判定）而不是
 * {@code c.eLand}（陆形场）。见下方 ⚠ 字段语义。）</p>
 *
 * <p>⚠ <b>字段语义（2026-11-18 澄清）</b>：{@code Cell.eLand} 是<b>陆形场</b>，
 * 在海洋区域<b>也有值</b>（回答"假如这里是陆地，高度多少"）⇒ 用它出全幅图时
 * 深海会显示成"低洼绿色陆地"，肉眼像「陆地泡水」。排查陆地条纹伪影时用 eLand
 * 是对的（本探针原始用途）；要看<b>真实地形</b>（海陆分明）必须加参数 {@code e}
 * 改用 {@code c.e}。</p>
 */
public final class TerrainStripePngProbe {

    private static long seedUsed;

    /** 主导地形类型 ordinal（无数据 → -1）。 */
    private static int dominantOrdinal(Cell c) {
        if (c == null || c.typeWeights == null) return -1;
        double best = -1;
        int bi = -1;
        for (int i = 0; i < c.typeWeights.length; i++) {
            if (c.typeWeights[i] > best) { best = c.typeWeights[i]; bi = i; }
        }
        return bi;
    }

    private static int[] typeColors(int n) {
        int[] c = new int[n];
        for (int i = 0; i < n; i++) c[i] = 0x808080;
        c[TerrainClass.OCEAN.ordinal()] = 0x1E3A8A;
        c[TerrainClass.DEEP_OCEAN.ordinal()] = 0x0B1A3A;
        // ★ schema154 可读性：2026-11-17 新可达的海洋亚型 + 大陆架原先共用默认灰，
        //   全部糊成一片（正好掩盖了本次要检查的 SUBMARINE_RIDGE）。
        c[TerrainClass.CONTINENTAL_SHELF.ordinal()] = 0x4FC3F7; // 浅蓝
        c[TerrainClass.SUBMARINE_RIDGE.ordinal()] = 0xFF1744;   // 亮红（洋中脊）
        c[TerrainClass.SEAMOUNT.ordinal()] = 0xFFEB3B;          // 亮黄（海山）
        c[TerrainClass.PLAIN.ordinal()] = 0x7CB342;
        c[TerrainClass.HILLS.ordinal()] = 0xA1887F;
        c[TerrainClass.MOUNTAINS.ordinal()] = 0xD84315;
        c[TerrainClass.PLATEAU.ordinal()] = 0xC0A020;
        c[TerrainClass.BASIN.ordinal()] = 0x5C6BC0;
        // 陆上火山（schema137/138 起可达）
        c[TerrainClass.VOLCANO.ordinal()] = 0xD500F9;          // 品红
        return c;
    }

    public static void main(String[] args) throws Exception {
        // Windows gradlew.bat 会把带空格的 -PprobeArgs 拆坏 ⇒ 支持单参数逗号形式。
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        long seed = 5436529513624899584L;
        int size = 1000;
        int step = 4;
        Integer ox = null, oz = null;
        if (a.length > 0) seed = Long.parseLong(a[0]);
        if (a.length > 1) size = Integer.parseInt(a[1]);
        if (a.length > 2) step = Integer.parseInt(a[2]);
        if (a.length > 3) ox = Integer.parseInt(a[3]);
        if (a.length > 4) oz = Integer.parseInt(a[4]);
        boolean fastOnly = a.length > 5 && "fast".equalsIgnoreCase(a[5]);
        boolean useRealE = a.length > 6 && "e".equalsIgnoreCase(a[6]);

        File outDir = new File("build/stripe");
        outDir.mkdirs();
        seedUsed = seed;
        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(tp, tp.minY(), tp.maxY(), true);
        gen.seed(seed);
        GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);

        // ---------- 自动定位：地质活跃（|T5 形变| 最大）且为陆地 ----------
        //   用户明确"是地质系统问题"，故必须落在构造影响区内才能复现，
        //   否则会像第一轮那样在无地质影响的区域渲染出"一切正常"的假象。
        if (ox == null || oz == null) {
            int[] hit = "maxHeight".equals(System.getProperty("geogenesis.findMode"))
                    ? findHighestLand(terrain) : findGeologyActive(terrain, seed);
            ox = hit[0]; oz = hit[1];
            System.out.printf("自动定位(地质活跃) origin=(%d,%d)%n", ox, oz);
        }
        System.out.printf("=== TerrainStripePngProbe seed=%d size=%d step=%d origin=(%d,%d) ===%n",
                seed, size, step, ox, oz);

        // ---------- [A] 各类型权重场单独渲染（供逐分量排查）----------
        // ★ 2026-11-07：legacy TypeNoiseProvider 已随 legacy 链删除，本区块改读生产同源的
        //   类型权重场（CellGenerator.typeWeightsAt → BaseWorldSampler.sampleTerrain）。
        //   语义变化：原先是"每种类型各自的噪声配方原值"，现在是"该类型在该点的权重"。
        //   两者的伪影排查用途一致——都回答"花纹落在哪个类型的场上"。
        if (!fastOnly) {
        TerrainClass[] types = {
            TerrainClass.PLAIN, TerrainClass.HILLS, TerrainClass.MOUNTAINS,
            TerrainClass.PLATEAU, TerrainClass.BASIN
        };
        // ★ 2026-09-12 关键诊断：权重场【同时】输出原图与【高通图】。
        //   伪影是"细小幅度、沿等高线"的纹路，原图看不清，高通后必然极醒目。
        //   若某个分量的【高通图】出现与用户截图一致的花纹 ⇒ 该分量即根因。
        for (TerrainClass tc : types) {
            double[][] t = new double[size][size];
            double tmn = 1e9, tmx = -1e9;
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    double[] w = gen.typeWeightsAt(ox + px * (double) step,
                                                   oz + py * (double) step);
                    int idx = tc.ordinal();
                    double v = (w != null && idx < w.length) ? w[idx] : 0.0;
                    t[py][px] = v;
                    tmn = Math.min(tmn, v); tmx = Math.max(tmx, v);
                }
            }
            ImageIO.write(toGray(t, tmn, tmx), "png", new File(outDir, "type_" + tc + ".png"));
            // 高通：减 12wu 窗口均值（细纹尺度）；对比拉伸到满量程
            double[][] hpt = new double[size][size];
            double hpmax = 1e-12;
            int R = 12;
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    double s = 0; int c = 0;
                    for (int dy = -R; dy <= R; dy += 4) {
                        int yy = py + dy; if (yy < 0 || yy >= size) continue;
                        for (int dx = -R; dx <= R; dx += 4) {
                            int xx = px + dx; if (xx < 0 || xx >= size) continue;
                            s += t[yy][xx]; c++;
                        }
                    }
                    hpt[py][px] = t[py][px] - (c > 0 ? s / c : t[py][px]);
                    hpmax = Math.max(hpmax, Math.abs(hpt[py][px]));
                }
            }
            BufferedImage hpi = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    int g = (int) Math.round(127.5 + 127.5 * hpt[py][px] / hpmax);
                    g = Math.max(0, Math.min(255, g));
                    hpi.setRGB(px, py, (g << 16) | (g << 8) | g);
                }
            }
            ImageIO.write(hpi, "png", new File(outDir, "typeHP_" + tc + ".png"));
            System.out.printf("  type_%s: 值域=[%.4f,%.4f] 高通max=%.5f%n", tc, tmn, tmx, hpmax);
        }
        System.out.println("  写出 type_*.png / typeHP_*.png");
        }

        // ---------- [B] 完整合成场（不含侵蚀 = "大范围预览"同路径）----------
        render(terrain, outDir, ox, oz, size, step, "", 40, useRealE);
        System.out.println("输出目录: " + outDir.getAbsolutePath());
        if (fastOnly) {
            // fast 仍出最终高度图：R005 A/B 需要 _full（含侵蚀/雕刻），否则只能看粗场。
            // 用调用方的 origin，A/B 才能落在同一窗口；默认仍复现历史 (-200,-250)。
            renderFullHeight(terrain, outDir, ox, oz, 19, "_full");
            return;
        }

        // ---------- [C2] 完整管线（含侵蚀/雕刻）—— 用户坐标 (-82,-65) ----------
        //   用户实机截图显示【同心阶梯等高带】；而粗管线(不含侵蚀)在同一坐标是平滑的
        //   ⇒ 阶梯必然来自粗管线跳过的那一段。故必须渲染完整管线的真实落块高度。
        renderFullHeight(terrain, outDir, ox, oz, 19, "_full");

        // ---------- [D] 构造分量单独渲染（定位"细线"落在哪个分量）----------
        renderComponents(outDir, seed, ox, oz, size, step);

        // ---------- [G] 类型主导边界的轴对齐直段检测（★ 2026-09-13）----------
        //   `TerrainCharacterField` 种子位于**规则网格**（无抖动、`WARP_AMP=0`）
        //   ⇒ 其 Voronoi 边是**轴对齐直线**（x=k·400 / z=k·400）。
        //   本节的判据与项目既有"群区边界直线段"口径一致：最长轴对齐直段 / 采样区长度。
        //   （注意：这是**类型**边界，≠ 群区边界；后者由气候驱动，实测已各向同性。）
        //   ★ 采样区必须远大于类型网格间距（400wu）才能让"方向比"有意义：
        //     600wu 窗口只横跨 1~2 条网格边 → 比值纯属取样运气（实测 4.84 即如此）。
        //     故本段用**独立的固定采样区**（3000wu / 8wu 步），与上方沉重渲染段解耦。
        typeBoundaryAxisMetric(terrain, ox, oz, 3000, 8);

        // ---------- [F] 分量梯度排查：谁的 |∇| 里有"直线折痕"（★ 第七轮排查）----------
        //   用户 gradmag.png 显示【笔直细线段 + Y 形交汇】= Voronoi 边/顶点签名，
        //   与折叠/量化产生的"波浪等值线"几何完全不同。
        //   本节对 eLand 的每个输入分量单独求梯度幅值并统计长尾比，
        //   带"折痕线"的分量会有极端 P99.9/P50 ⇒ 一次运行直接锁定元凶。
        componentGradients(outDir, seed, ox, oz, size, step);

        // ---------- [E] 数值剖面：直接判定"细线"是台阶(量化)还是连续起伏 ----------
        //   在暗区（低梯度、细线密集处）沿 x 以 1wu 步长打印 eLand，
        //   并统计相邻差的取值集合——若收敛到离散倍数 ⇒ 值域量化（台阶）⇒ 细线即等高线台阶。
        System.out.println();
        System.out.println("--- 剖面 A: z=700, x∈[1900,2500] ---");
        dumpProfile(terrain, 1900, 2500, 700);
        System.out.println();
        System.out.println("--- 剖面 B: z=0, x∈[-200,200] ---");
        dumpProfile(terrain, -200, 200, 0);
    }

    /**
     * ★ 2026-09-13 新增 [G]：<b>类型主导边界的轴对齐直段检测</b>。
     *
     * <p><b>为何需要</b>：{@code TerrainCharacterField} 的种子在<b>规则网格</b>上
     * （{@code WARP_AMP=0}），其 Voronoi 边必然是<b>轴对齐直线</b>
     * （{@code x=k·400} / {@code z=k·400}）。而群区（生物群系）边界由气候驱动，
     * 项目既有探针已证其各向同性（{@code runClimateBiomeProbe}：最长直段 88/112wu、
     * 方向比 1.07）。故<b>必须单独量测类型边界</b>，否则会误以为整体已经自然。</p>
     *
     * <p><b>判据（与项目既有"群区边界直线段"口径一致）</b>：指标 =
     * 最长轴对齐直段 / 采样区边长 —— 接近 1.00 表示一整条贯穿直线（异常）；
     * 并统计水平走向 / 竖直走向的边界点数之比（≈1.0 = 各向同性）。
     * 规则网格 Voronoi 会出现显著大的最值 + 方向比失衡。</p>
     *
     * <p><b>★ 2026-09-16 修订：本节不再自带判定。</b>原实现只打印一句
     * <b>无数值阈值、也无 PASS/FAIL</b>的话（"最值 ≪1.00 且方向比 ≈1.00 → 类型边界无轴对齐倾向"），
     * 读者无法据此判断"0.27 / 0.32"这类读数是否合格；且 <b>0.32 显然不满足"≪1.00"</b>
     * ⇒ <b>那句"结论"由它自己的数字并不成立</b>。
     * 现本节<b>只出数</b>，判定统一交给 {@code runTypeAxisProbe}
     * （多种子×多相位聚合、三条判据、直段与方向比双口径，锚定基线写在该探针内）
     * —— <b>避免同一件事在两处各自演化出互相矛盾的阈值</b>。</p>
     *
     * <p>⚠ 口径差异勿混：本节"方向比" = 边界<b>点数</b>之比；
     * {@code runTypeAxisProbe} 的"方向比" = 最长<b>段长</b>之比。</p>
     */
    private static void typeBoundaryAxisMetric(GeoGenesisTerrain terrain,
                                               int ox, int oz, int size, int step) {
        int n = size / step;
        int[][] dom = new int[n][n];
        for (int py = 0; py < n; py++) {
            for (int px = 0; px < n; px++) {
                dom[py][px] = dominantOrdinal(
                        terrain.sampleCellCoarse(ox + px * (double) step, oz + py * (double) step));
            }
        }
        boolean[][] zChange = new boolean[n][n];   // 与上一行（z-1）类型不同 → 边界沿 x 走向
        boolean[][] xChange = new boolean[n][n];   // 与左列（x-1）类型不同 → 边界沿 z 走向
        int hPoints = 0, vPoints = 0;
        for (int py = 1; py < n; py++) {
            for (int px = 0; px < n; px++) {
                if (dom[py][px] != dom[py - 1][px]) { zChange[py][px] = true; hPoints++; }
            }
        }
        for (int py = 0; py < n; py++) {
            for (int px = 1; px < n; px++) {
                if (dom[py][px] != dom[py][px - 1]) { xChange[py][px] = true; vPoints++; }
            }
        }
        // 最长"水平走向"直段 = 固定行内 zChange 连续出现的最大游程（沿 x 延伸）
        int bestH = 0, bestHrow = 0, bestHcol = 0;
        for (int py = 0; py < n; py++) {
            int run = 0, start = 0;
            for (int px = 0; px < n; px++) {
                if (zChange[py][px]) {
                    if (run == 0) start = px;
                    run++;
                    if (run > bestH) { bestH = run; bestHrow = py; bestHcol = start; }
                } else {
                    run = 0;
                }
            }
        }
        // 最长"竖直走向"直段 = 固定列内 xChange 连续出现的最大游程（沿 z 延伸）
        int bestV = 0, bestVcol = 0, bestVrow = 0;
        for (int px = 0; px < n; px++) {
            int run = 0, start = 0;
            for (int py = 0; py < n; py++) {
                if (xChange[py][px]) {
                    if (run == 0) start = py;
                    run++;
                    if (run > bestV) { bestV = run; bestVcol = px; bestVrow = start; }
                } else {
                    run = 0;
                }
            }
        }
        System.out.println("--- [G] 类型主导边界轴对齐检测 ---");
        System.out.printf("  边界点: 水平走向=%d 竖直走向=%d 比值=%.2f (1.00=各向同性)%n",
                hPoints, vPoints, hPoints / (double) Math.max(1, vPoints));
        System.out.printf("  最长水平走向直段=%d wu (%.2f × 采样边长) @z=%d x∈[%d,%d]%n",
                bestH * step, bestH / (double) n,
                oz + bestHrow * step, ox + bestHcol * step, ox + (bestHcol + bestH) * step);
        System.out.printf("  最长竖直走向直段=%d wu (%.2f × 采样边长) @x=%d z∈[%d,%d]%n",
                bestV * step, bestV / (double) n,
                ox + bestVcol * step, oz + bestVrow * step, oz + (bestVrow + bestV) * step);
        // ★ 2026-09-16 修订：原先此处打印的是
        //   "判据：最值 ≪1.00 且方向比 ≈1.00 → 类型边界无轴对齐倾向"
        //   —— 它【没有数值阈值、没有 PASS/FAIL】，读者无法判断上面 0.27/0.32 这类
        //  读数是否合格；而 0.32 显然不满足"≪1.00" ⇒ 那句"结论"由它自己的数字并不成立。
        //   现改为【只出数 + 明确指路】：判定统一交给 runTypeAxisProbe
        //   （多种子聚合、三条判据），避免同一件事在两处各自演化出互相矛盾的阈值。
        System.out.println("  ⚠ 本节只作【单窗口快照】（随种子漂移大）"
                + "⇒ 判定请用 runTypeAxisProbe（多种子×多相位聚合，判据 1~3）。");
        System.out.println("  ⚠ 口径：本节'方向比' = 边界【点数】之比；"
                + "runTypeAxisProbe 为【段长】之比 —— 定义不同，勿混。");
        System.out.println("  ⚠ 盲区：本节只测轴向；0°/45°/90° 都可能很长"
                + "⇒ 对角盲区见 runTypeAxisProbe 判据3。");
    }

    /**
     * ★ 2026-09-12 第七轮排查：逐分量 |∇| 排查 —— 定位"直线折痕"属于哪个场。
     *
     * <p>用户 gradmag.png 的细线呈<b>笔直长段 + Y 形交汇</b>，这是 Voronoi 边/顶点的
     * 几何签名（折叠/量化产生的是波浪状等值线，不会笔直）。候选携带 Voronoi 的场：
     * 类型权重（400wu 细胞竞争）、LandFeatures（800/200wu 特征格点）、TectonicField（2000wu）。
     *
     * <p>判据：对每个分量求梯度幅值 |∇|，统计 {@code P99.9 / P50} 长尾比。
     * 平滑场该比值 ~3~8；带<b>折痕线</b>的场，线上的 |∇| 远高于线外 ⇒ 长尾比极大。
     * 比值最高者即元凶，其 {@code gmagC_<name>.png} 应与用户截图同构。</p>
     */
    private static void componentGradients(File outDir, long seed, int ox, int oz, int size, int step) throws Exception {
        TerrainParams tp = TerrainParams.defaults();
        ContinentField cont = new ContinentField(tp); cont.seed(seed);
        // ★ 2026-11-07：TypeLandShape / CoastlineField 随 legacy 链删除。
        //   typeWeights 改读生产同源的类型权重场；coast_warp 分量（legacy 海岸线位移）不复存在，已删除。
        CellGenerator genForWeights = new CellGenerator(tp, tp.minY(), tp.maxY(), true);
        genForWeights.seed(seed);
        LandFeatures lf = new LandFeatures(); lf.seed(seed);
        TectonicField tf = new TectonicField(seed);
        TectonicDeformation td = new TectonicDeformation(seed);

        record Comp(String name, java.util.function.DoubleBinaryOperator fn) {}
        java.util.List<Comp> comps = new java.util.ArrayList<>();
        comps.add(new Comp("continent_c", cont::sample));
        for (TerrainClass tc : TerrainClass.values()) {
            final TerrainClass t = tc;
            comps.add(new Comp("w_" + t, (x, z) -> {
                double[] w = genForWeights.typeWeightsAt(x, z);
                return (w != null && t.ordinal() < w.length) ? w[t.ordinal()] : 0.0;
            }));
        }
        comps.add(new Comp("landfeat", (x, z) -> lf.compute(x, z).total));
        comps.add(new Comp("tect_dist", (x, z) -> tf.sample(x, z).dist()));
        comps.add(new Comp("tect_stress", (x, z) -> tf.sample(x, z).stress()));
        comps.add(new Comp("tect_chain", (x, z) -> tf.boundaryStrengthChained(tf.sample(x, z), x, z)));
        comps.add(new Comp("tect_deform", (x, z) -> td.offset(tf.sample(x, z), x, z)));

        record Stat(String name, double p50, double p999, double max, double ratio) {}
        java.util.List<Stat> stats = new java.util.ArrayList<>();
        for (Comp comp : comps) {
            double[][] v = new double[size][size];
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    v[py][px] = comp.fn().applyAsDouble(ox + px * (double) step, oz + py * (double) step);
                }
            }
            double[][] gm = new double[size][size];
            java.util.List<Double> vals = new java.util.ArrayList<>(size * size);
            for (int py = 1; py < size - 1; py++) {
                for (int px = 1; px < size - 1; px++) {
                    double dx = (v[py][px + 1] - v[py][px - 1]) / (2.0 * step);
                    double dz = (v[py + 1][px] - v[py - 1][px]) / (2.0 * step);
                    double g = Math.hypot(dx, dz);
                    gm[py][px] = g;
                    vals.add(g);
                }
            }
            vals.sort(Double::compare);
            int n = vals.size();
            double p50 = vals.get(n / 2), p999 = vals.get((int) (n * 0.999)), mx = vals.get(n - 1);
            double ratio = p50 > 1e-12 ? p999 / p50 : Double.POSITIVE_INFINITY;
            stats.add(new Stat(comp.name(), p50, p999, mx, ratio));
            ImageIO.write(toGray(gm, 0, mx), "png", new File(outDir, "gmagC_" + comp.name() + ".png"));
        }
        stats.sort((a, b) -> Double.compare(b.ratio(), a.ratio()));
        System.out.println("--- [F] 分量梯度长尾比（P99.9/P50，高 = 含折痕线）---");
        for (Stat s : stats) {
            System.out.printf("  %-14s P50=%.6g P99.9=%.6g max=%.6g ratio=%8.1f%n",
                    s.name(), s.p50(), s.p999(), s.max(), s.ratio());
        }
    }

    /**
     * 渲染<b>侵蚀增量</b>（{@code erosionDeltaE}，e 单位）—— 用于判定条纹是否来自侵蚀层。
     *
     * <p>对比逻辑：基础场（粗管线）已证明几乎无此纹理。
     * 若本图出现同样的密集平行条纹 ⇒ 伪影确定来自侵蚀阶段。</p>
     */
    private static void renderErosionDelta(CellGenerator gen, File outDir,
                                           int ox, int oz, int size, int step, String tag) throws Exception {
        int n = size / step;
        double[][] d = new double[n][n];
        double mn = 1e9, mx = -1e9;
        for (int py = 0; py < n; py++) {
            for (int px = 0; px < n; px++) {
                double v = gen.erosionDeltaE(ox + px * (double) step, oz + py * (double) step);
                d[py][px] = v;
                mn = Math.min(mn, v);
                mx = Math.max(mx, v);
            }
        }
        ImageIO.write(toGray(d, mn, mx), "png", new File(outDir, "erosion_delta" + tag + ".png"));
        // 有符号可视化（0 = 中灰，负=暗、正=亮）便于看正负交替的脊-谷条纹
        BufferedImage signed = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        double amp = Math.max(Math.abs(mn), Math.abs(mx));
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int g = (int) Math.round(127.5 + 127.5 * d[y][x] / Math.max(1e-9, amp));
                g = Math.max(0, Math.min(255, g));
                signed.setRGB(x, y, (g << 16) | (g << 8) | g);
            }
        }
        ImageIO.write(signed, "png", new File(outDir, "erosion_delta_signed" + tag + ".png"));
        System.out.printf("  [erosion delta] %d wu @%dwu 范围=[%.5f,%.5f] e -> 写出 2 图%n",
                size, step, mn, mx);
    }

    /**
     * 完整管线（{@code getChunkCells}，含侵蚀 tile 与水文雕刻）渲染最终 {@code height}。
     *
     * <p>与粗管线（{@link GeoGenesisTerrain#sampleCellCoarse}）的差别就是"是否含侵蚀"。
     * 侵蚀层现为物理粒子（B/P），2026-11-06 起<b>已无脊-谷条纹骨架</b>
     * （{@code RidgeValleyErosion} 归档到 {@code _archive/ridge-skeleton/}），
     * 因此本路径只剩粒子下切可能带来的条纹，不再有骨架条纹来源。</p>
     */
    private static void renderFullHeight(GeoGenesisTerrain terrain, File outDir,
                                         int ox, int oz, int chunks, String tag) throws Exception {
        int px = chunks * 16;
        int baseCX = Math.floorDiv(ox, 16), baseCZ = Math.floorDiv(oz, 16);
        double[][] h = new double[px][px];
        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                Cell[] cells = terrain.getChunkCells(baseCX + cx, baseCZ + cz);
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        // X 主序：cells[lx*16+lz]（与 generateChunk 一致）
                        Cell c = cells[lx * 16 + lz];
                        h[cz * 16 + lz][cx * 16 + lx] = (c == null) ? 0 : c.height;
                    }
                }
            }
        }
        double mn = 1e9, mx = -1e9, gMax = 1e-9;
        for (int y = 0; y < px; y++) {
            for (int x = 0; x < px; x++) {
                mn = Math.min(mn, h[y][x]);
                mx = Math.max(mx, h[y][x]);
            }
        }
        // R005 A/B：可选导出原始高度（double，行主序），用于精确对拍而非只比着色。
        String dumpPath = System.getProperty("geogenesis.dumpHeights");
        if (dumpPath != null) {
            try (var w = new java.io.DataOutputStream(new java.io.BufferedOutputStream(
                    new java.io.FileOutputStream(dumpPath)))) {
                w.writeInt(px);
                w.writeInt(px);
                for (int y = 0; y < px; y++) for (int x = 0; x < px; x++) w.writeDouble(h[y][x]);
            }
            System.out.println("heights dumped: " + dumpPath);
        }
        double[][] gm = new double[px][px];
        for (int y = 1; y < px - 1; y++) {
            for (int x = 1; x < px - 1; x++) {
                double dx = (h[y][x + 1] - h[y][x - 1]) / 2.0;   // 块/wu
                double dz = (h[y + 1][x] - h[y - 1][x]) / 2.0;
                gm[y][x] = Math.hypot(dx, dz);
                gMax = Math.max(gMax, gm[y][x]);
            }
        }
        // ★ 连续高度
        ImageIO.write(toGray(h, mn, mx), "png", new File(outDir, "height_full" + tag + ".png"));
        // ★★★ 取整高度（= 游戏落块 surfaceY = floor(height)）★★★
        //   这是"人眼在游戏里真正看到的表面"。任何连续地形取整后都会产生
        //   1 格等高台阶 —— 本图用于判定"同心阶梯带"是【取整的必然结果】
        //   还是【某个边界/量化缺陷】（前者下不会比后者更严重）。
        double[][] hf = new double[px][px];
        for (int y = 0; y < px; y++) {
            for (int x = 0; x < px; x++) hf[y][x] = Math.floor(h[y][x]);
        }
        ImageIO.write(toGray(hf, Math.floor(mn), Math.floor(mx)),
                "png", new File(outDir, "height_blocky" + tag + ".png"));

        // ★★★ 1 格等高台阶（黑线白底）——判定"同心阶梯带"性质的直接证据 ★★★
        //   游戏落块 surfaceY = floor(height)，凡 floor 值变化处就是 1 格台阶（等高线）。
        //   若本图与用户截图的分层形状一致 ⇒ 阶梯是【方块取整的必然结果】，
        //   根因是"该处地形过于平滑"（缺少高频细节），而不是某个边界/量化缺陷。
        BufferedImage cont = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < px; y++) {
            for (int x = 0; x < px; x++) {
                boolean edge = false;
                if (x > 0 && hf[y][x] != hf[y][x - 1]) edge = true;
                if (y > 0 && hf[y][x] != hf[y - 1][x]) edge = true;
                cont.setRGB(x, y, edge ? 0x000000 : 0xFFFFFF);
            }
        }
        ImageIO.write(cont, "png", new File(outDir, "contours_1block" + tag + ".png"));

        // ★★★ 边界叠加图：把"所有已知边界"画成不同颜色，与 1 格等高线（浅灰）对照 ★★★
        //   若用户看到的"断裂线"与某条彩色边界重合 ⇒ 找到元凶；
        //   若只与浅灰等高线重合 ⇒ 是方块取整的必然结果（地形过于平滑）。
        //   颜色表：
        //     浅灰  = 1 格等高台阶（游戏 surfaceY = floor(height) 的必然产物）
        //     红    = 板块 Voronoi 边界（dist<3）
        //     白点  = 板块种子
        //     蓝    = 地形类型主导边界（argmax 变化）
        //     橙    = chain 噪声格点 900wu   绿 = warp 噪声格点 1600wu
        //     品红  = segmentMask 格点 1500wu 青 = 褶皱噪声格点 600wu
        //     黄    = 断块噪声格点 96wu      深灰 = 侵蚀 tile 48wu / chunk 16wu
        BufferedImage ov = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        TectonicField tfb = new TectonicField(seedUsed);
        TectonicDeformation tdb = new TectonicDeformation(seedUsed);
        int[] prevType = new int[px];
        java.util.Arrays.fill(prevType, -1);
        for (int y = 0; y < px; y++) {
            int prevTypeRow = -1;
            for (int x = 0; x < px; x++) {
                int wx = ox + x, wz = oz + y;
                int c = 0xFFFFFF;
                if (x > 0 && hf[y][x] != hf[y][x - 1]) c = 0xC8C8C8;      // 1格等高
                if (y > 0 && hf[y][x] != hf[y - 1][x]) c = 0xC8C8C8;
                TectonicField.Sample s = tfb.sample(wx, wz);
                if (s.dist() < 3.0) c = 0xFF0000;                          // 板块边界
                if ((wx % 900) == 0 || (wz % 900) == 0) c = 0xFFA500;      // chain 格点
                if ((wx % 1600) == 0 || (wz % 1600) == 0) c = 0x00B000;    // warp 格点
                if ((wx % 1500) == 0 || (wz % 1500) == 0) c = 0xFF00FF;    // mask 格点
                if ((wx % 600) == 0 || (wz % 600) == 0) c = 0x00C8C8;      // 褶皱格点
                if ((wx % 96) == 0 || (wz % 96) == 0) c = 0xC8C800;        // 断块格点
                if ((wx % 48) == 0 || (wz % 48) == 0) c = 0x606060;        // 侵蚀tile
                if ((wx % 16) == 0 || (wz % 16) == 0) c = 0x303030;        // chunk
                Cell cell = terrain.sampleCellCoarse(wx, wz);
                int t = dominantOrdinal(cell);
                if ((prevTypeRow >= 0 && t != prevTypeRow) || (prevType[x] >= 0 && t != prevType[x])) {
                    c = 0x0000FF;                                          // 类型边界
                }
                prevTypeRow = t;
                prevType[x] = t;
                ov.setRGB(x, y, c);
            }
        }
        ImageIO.write(ov, "png", new File(outDir, "boundaries" + tag + ".png"));
        BufferedImage gimg = new BufferedImage(px, px, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < px; y++) {
            for (int x = 0; x < px; x++) {
                double v = gm[y][x] / gMax;
                int g = (int) Math.round(255.0 * Math.pow(v, 0.35));
                g = Math.max(0, Math.min(255, g));
                gimg.setRGB(x, y, (g << 16) | (g << 8) | g);
            }
        }
        ImageIO.write(gimg, "png", new File(outDir, "gradmag_full" + tag + ".png"));
        System.out.printf("  [full] %d chunks (%d wu) height=[%.1f,%.1f] max|grad|=%.4f 块/wu -> 写出 2 图%n",
                chunks * chunks, px, mn, mx, gMax);

        // 阶梯检测：沿中间行统计"平台段"(相邻高度相同)占比与平台长度。
        //   "同心阶梯等高带"在数值上 = 大量等值平台 + 陡边 ⇒ 平台占比会显著偏高。
        int run = 1, plateaus = 0, longest = 1;
        StringBuilder sb = new StringBuilder();
        int row = px / 2;
        for (int x = 1; x < px; x++) {
            if (sb.length() < 150) sb.append(String.format("%.0f ", h[row][x]));
            if (Math.abs(h[row][x] - h[row][x - 1]) < 1e-9) {
                run++;
                longest = Math.max(longest, run);
            } else {
                if (run >= 2) plateaus += run;
                run = 1;
            }
        }
        System.out.printf("      中间行高度: %s%n", sb);
        System.out.printf("      平台段(相邻等高)像素占比=%.1f%%  最长平台=%d 像素%n",
                100.0 * plateaus / px, longest);
    }

    /**
     * 把构造分量各自渲染成图，用于定位"细线"落在哪个分量。
     *
     * <p>候选怀疑：T5 的 {@code slipQ = floor(blockN*3)/3} —— {@code Math.floor}
     * 会沿 {@code blockN} 的整数等值线产生<b>阶跃</b>，而等值线是一族平滑曲线
     * ⇒ 表现为"沿等高线的细线"。T1/T2 一并渲染以排除。</p>
     */
    private static void renderComponents(File outDir, long seed,
                                         int ox, int oz, int size, int step) throws Exception {
        TectonicField tf = new TectonicField(seed);
        TectonicDeformation td = new TectonicDeformation(seed);

        double[][] deform = new double[size][size];
        double[][] stress = new double[size][size];
        double[][] chain = new double[size][size];
        double dMn = 1e9, dMx = -1e9, cMn = 1e9, cMx = -1e9;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double x = ox + px * (double) step, z = oz + py * (double) step;
                TectonicField.Sample s = tf.sample(x, z);
                deform[py][px] = td.offset(s, x, z);
                stress[py][px] = s.stress();
                chain[py][px] = tf.boundaryStrengthChained(s, x, z);
                dMn = Math.min(dMn, deform[py][px]);
                dMx = Math.max(dMx, deform[py][px]);
                cMn = Math.min(cMn, chain[py][px]);
                cMx = Math.max(cMx, chain[py][px]);
            }
        }
        ImageIO.write(toGray(deform, dMn, dMx), "png", new File(outDir, "comp_deform.png"));
        // stress ∈ [-1,1] 固定映射，便于看"值域结构"
        ImageIO.write(toGray(stress, -1.0, 1.0), "png", new File(outDir, "comp_stress.png"));
        ImageIO.write(toGray(chain, cMn, cMx), "png", new File(outDir, "comp_chain.png"));
        System.out.printf("  [components] deform=[%.5f,%.5f] chain=[%.5f,%.5f] -> 写出 3 图%n",
                dMn, dMx, cMn, cMx);

        // 断层阶跃统计：沿 x 逐 1wu 找 |Δ| 突跳（floor 量化的直接证据）
        int jumps = 0, n = 0;
        double maxJump = 0;
        for (int ky = 0; ky < size; ky += 37) {
            double prev = Double.NaN;
            for (int kx = 0; kx < size; kx++) {
                double x = ox + kx * (double) step, z = oz + ky * (double) step;
                double v = td.offset(tf.sample(x, z), x, z);
                if (!Double.isNaN(prev)) {
                    double j = Math.abs(v - prev);
                    double base = 0.002 * step;   // 该尺度下"平滑"的参考步长
                    if (j > base * 4) { jumps++; maxJump = Math.max(maxJump, j); }
                    n++;
                }
                prev = v;
            }
        }
        System.out.printf("      断层阶跃: 突跳次数=%d/%d(%.3f%%) 最大=%.5f e (步长%dwu)%n",
                jumps, n, 100.0 * jumps / Math.max(1, n), maxJump, step);
    }

    /** 极简高程配色（蓝→绿→黄→白），模仿预览的高程图层观感。 */
    private static int[] elevRamp(double p) {
        p = Math.max(0.0, Math.min(1.0, p));
        int[][] stops = {{20, 60, 130}, {60, 140, 150}, {70, 150, 70}, {170, 180, 100}, {255, 255, 255}};
        double t = p * (stops.length - 1);
        int i = (int) Math.min(stops.length - 2, Math.floor(t));
        double f = t - i;
        return new int[]{
            (int) (stops[i][0] + (stops[i + 1][0] - stops[i][0]) * f),
            (int) (stops[i][1] + (stops[i + 1][1] - stops[i][1]) * f),
            (int) (stops[i][2] + (stops[i + 1][2] - stops[i][2]) * f)};
    }

    /**
     * ★ 2026-11-18：<b>测高配色（hypsometric tint）</b>——以海平面 {@code e = 0} 为锚点分段，
     * 而不是把整幅值域线性拉伸。
     *
     * <p>为什么改：旧 {@link #elevRamp} 把 {@code [mn, mx]} 归一化到 0~1 再查色带，
     * 海平面（e=0）落在 p≈0.33（取决于该幅图的值域），恰好是青绿段
     * ⇒ 浅海与陆地<b>同色</b>，整幅图像"陆地泡在汤里"（用户 2026-11-18 实指）。
     * 测高配色的正确口径是：<b>水下按水深分蓝、水上按高程分绿→褐→白</b>，
     * 两侧色相不重叠，海岸线天然是色相突变处。</p>
     *
     * @param e      最终高度（e 单位，0 = 海平面）
     * @param seaMax 图幅内最深值（正数，用于水深归一化）
     * @param landMax 图幅内最高值（用于高程归一化）
     */
    private static int[] hypoColor(double e, double seaMax, double landMax) {
        if (e < 0.0) {
            // ---- 水下：浅蓝 → 深海军蓝（色相固定在 200°~225°，不碰绿）----
            double d = Math.min(1.0, -e / Math.max(1e-6, seaMax));
            d = Math.pow(d, 0.75);   // 提亮中浅水，深水才明显变暗
            int[][] sea = {
                {120, 180, 215},   // 0.00 岸线/极浅
                {75, 145, 200},    // 0.25
                {42, 100, 165},    // 0.55
                {20, 55, 115},     // 0.80
                {10, 25, 70}       // 1.00 最深
            };
            return interpStops(sea, d);
        }
        // ---- 水上：低绿 → 草绿 → 黄绿丘陵 → 褐山地 → 灰 → 雪白 ----
        double h = Math.min(1.0, e / Math.max(1e-6, landMax));
        int[][] land = {
            {104, 150, 88},    // 0.00 低地/海岸草
            {128, 168, 92},    // 0.12
            {168, 182, 104},   // 0.32 丘陵
            {186, 158, 108},   // 0.55 山地褐
            {200, 196, 190},   // 0.80 高山灰
            {255, 255, 255}    // 1.00 雪线
        };
        return interpStops(land, h);
    }

    /** 在色标数组上线性插值（t ∈ [0,1]）。 */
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

    private static BufferedImage toGray(double[][] v, double mn, double mx) {
        int h = v.length, w = v[0].length;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        double span = Math.max(1e-12, mx - mn);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int g = (int) Math.round(255.0 * (v[y][x] - mn) / span);
                g = Math.max(0, Math.min(255, g));
                img.setRGB(x, y, (g << 16) | (g << 8) | g);
            }
        }
        return img;
    }

    /** 打印 1wu 步长的 eLand 剖面 + 相邻差统计（判定是否量化台阶）。 */
    private static void dumpProfile(GeoGenesisTerrain terrain, int x0, int x1, int z) {
        double prev = Double.NaN;
        java.util.TreeMap<Long, Integer> dHist = new java.util.TreeMap<>();
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (int x = x0; x <= x1; x++) {
            double v = terrain.sampleCellCoarse(x, z).eLand;
            if (!Double.isNaN(prev)) {
                double d = v - prev;
                // 量化后的差（×1e6 取整）做直方图
                long key = Math.round(d * 1e6);
                dHist.merge(key, 1, Integer::sum);
            }
            if (shown < 60) { sb.append(String.format("%.6f ", v)); shown++; }
            prev = v;
        }
        System.out.println("  值: " + sb);
        System.out.println("  相邻差(×1e6) 取值分布（前 20 个）: ");
        int c = 0;
        for (var e : dHist.entrySet()) {
            if (c++ >= 20) break;
            System.out.printf("    d=%d 次 出现 %d 次%n", e.getKey(), e.getValue());
        }
        System.out.println("  唯一差值个数 = " + dHist.size() + "（连续场应很多；量化台阶会很少）");
    }

    /**
     * R005 A/B 用：扫描找最高陆地（{@code -Dgeogenesis.findMode=maxHeight}）。
     * 活跃区定位（|T5| 最大）常落在低地，不能代表山地侵蚀。
     */
    private static int[] findHighestLand(GeoGenesisTerrain terrain) {
        int bx = 0, bz = 0;
        double best = Double.NEGATIVE_INFINITY;
        for (int z = -8000; z <= 8000; z += 512) {
            for (int x = -8000; x <= 8000; x += 512) {
                Cell c = terrain.sampleCellCoarse(x, z);
                if (c == null || c.eLand < 0.15 || c.height <= best) continue;
                best = c.height;
                bx = x;
                bz = z;
            }
        }
        System.out.printf("findHighestLand: height=%.1f at (%d,%d)%n", best, bx, bz);
        return new int[]{bx, bz};
    }

    /**
     * 扫描寻找<b>地质活跃</b>的陆地采样点：在陆地前提下取 |T5 形变| 最大者。
     *
     * <p>为何必须这样做：T1~T5 的影响集中在板块边界带内。若在无地质影响的
     * 区域渲染，会得到"一切正常"的假象（第一轮就吃过这个亏）。</p>
     */
    private static int[] findGeologyActive(GeoGenesisTerrain terrain, long seed) {
        TectonicField tf = new TectonicField(seed);
        TectonicDeformation td = new TectonicDeformation(seed);
        int bx = 0, bz = 0;
        double best = -1;
        for (int r = 0; r <= 24000; r += 400) {
            for (int a = 0; a < 360; a += 20) {
                double rad = Math.toRadians(a);
                int x = (int) (r * Math.cos(rad)), z = (int) (r * Math.sin(rad));
                Cell c = terrain.sampleCellCoarse(x, z);
                if (c == null || c.eLand < 0.15) continue;
                double o = Math.abs(td.offset(tf.sample(x, z), x, z));
                if (o > best) { best = o; bx = x; bz = z; }
            }
        }
        System.out.printf("  地质活跃点 |deform|=%.5f e (%.2f 块)%n", best, best * 192.0);
        return new int[]{bx, bz};
    }

    /**
     * 全幅合成场渲染。
     *
     * @param useRealE {@code true} = 用最终高度 {@code c.e}（海陆分明，看真实地形）；
     *                 {@code false} = 用陆形场 {@code c.eLand}（原始用途：排查陆地条纹伪影）。
     *                 ⚠ eLand 在海洋区<b>也有值</b> ⇒ 用它出全幅图时深海显示成低洼绿色陆地。
     */
    private static void render(GeoGenesisTerrain terrain, File outDir,
                               int ox, int oz, int size, int step, String tag,
                               int hpRadius, boolean useRealE) throws Exception {
        double[][] eLand = new double[size][size];
        int[][] dom = new int[size][size];
        int[] colors = typeColors(TerrainClass.values().length);
        double mn = 1e9, mx = -1e9;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                Cell c = terrain.sampleCellCoarse(ox + px * step, oz + py * step);
                double v = useRealE ? c.e : c.eLand;
                eLand[py][px] = v;
                mn = Math.min(mn, v);
                mx = Math.max(mx, v);
                double best = -1; int bi = -1;
                for (int i = 0; i < c.typeWeights.length; i++) {
                    if (c.typeWeights[i] > best) { best = c.typeWeights[i]; bi = i; }
                }
                dom[py][px] = bi;
            }
        }
        double span = Math.max(1e-6, mx - mn);
        BufferedImage contrast = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage grad = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        BufferedImage typeImg = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        // ★ 高通（去趋势）：减去大窗口均值 → 只留"局部纹理"。
        //   规律性条纹/台阶在整体地形里很弱，但在高通图里会【极醒目】。
        BufferedImage highpass = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        int R = hpRadius;
        double[][] hp = new double[size][size];
        double hpMax = 1e-12;
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                double s = 0; int c = 0;
                for (int dy = -R; dy <= R; dy += Math.max(1, R / 6)) {
                    int yy = py + dy;
                    if (yy < 0 || yy >= size) continue;
                    for (int dx = -R; dx <= R; dx += Math.max(1, R / 6)) {
                        int xx = px + dx;
                        if (xx < 0 || xx >= size) continue;
                        s += eLand[yy][xx]; c++;
                    }
                }
                hp[py][px] = eLand[py][px] - (c > 0 ? s / c : eLand[py][px]);
                hpMax = Math.max(hpMax, Math.abs(hp[py][px]));
            }
        }
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int g = (int) Math.round(127.5 + 127.5 * hp[py][px] / hpMax);
                g = Math.max(0, Math.min(255, g));
                highpass.setRGB(px, py, (g << 16) | (g << 8) | g);
            }
        }
        ImageIO.write(highpass, "png", new File(outDir, "eLand_highpass" + tag + ".png"));
        System.out.printf("  [%s] 高通幅值 max=%.5f e (%.2f 块)%n",
                tag.isEmpty() ? "wide" : tag, hpMax, hpMax * 192.0);

        // ★ hillshade：最接近"人眼所见"（高程配色 × 坡度阴影），用于最终视觉判定。
        //   伪影的最终判据是视觉，故必须以它为准（高通图会放大一切合法细节）。
        //
        // ★ 2026-11-18 配色重写（用户："看着依旧像泡水一样"）：
        //   旧实现 (e-mn)/span 线性拉伸 + elevRamp 连续色带 ⇒ 海平面落在青绿段，
        //   浅海与陆地同色（"陆地泡在水里"）。现按 useRealE 分两条路：
        //     · useRealE：测高配色 hypoColor —— 水下全蓝系 / 水上绿→褐→白，色相不重叠；
        //        且**只用陆地/水下各自的极值**归一化，海平面恒为色相切换点。
        //     · 否则：保留原 elevRamp（陆地条纹排查口径不变，避免影响既有诊断流程）。
        double seaMax = 1e-6, landMax = 1e-6;
        if (useRealE) {
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    double v = eLand[py][px];
                    if (v < 0) seaMax = Math.max(seaMax, -v);
                    else landMax = Math.max(landMax, v);
                }
            }
        }
        BufferedImage shade = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int[] rgb = useRealE
                        ? hypoColor(eLand[py][px], seaMax, landMax)
                        : elevRamp((eLand[py][px] - mn) / span);
                // 法线 ≈ (−dh/dx, −dh/dz, 1)；光源左上
                int x1 = Math.max(0, px - 1), x2 = Math.min(size - 1, px + 1);
                int y1 = Math.max(0, py - 1), y2 = Math.min(size - 1, py + 1);
                double gx2 = (eLand[py][x2] - eLand[py][x1]) / ((x2 - x1) * (double) step);
                double gz2 = (eLand[y2][px] - eLand[y1][px]) / ((y2 - y1) * (double) step);
                double nx = -gx2 * 192.0, ny = -gz2 * 192.0, nz = 1.0;
                double nl = Math.sqrt(nx * nx + ny * ny + 1.0);
                double lx = -0.5, lz = -0.3, ly = 1.0;
                double ll = Math.sqrt(lx * lx + lz * lz + ly * ly);
                double dot = (nx * lx + ny * lz + nz * ly) / (nl * ll);
                // 水上阴影稍强（地形起伏更立体），水下减弱（避免海底噪声抢眼）
                double relief = useRealE && eLand[py][px] >= 0 ? 0.35 : 0.22;
                double f = (1.0 - relief * 0.5) + relief * Math.max(0.0, dot);
                int r = (int) Math.min(255, rgb[0] * f);
                int g = (int) Math.min(255, rgb[1] * f);
                int b = (int) Math.min(255, rgb[2] * f);
                shade.setRGB(px, py, (r << 16) | (g << 8) | b);
            }
        }
        // ★ 海岸线描边（仅 useRealE）：e 的符号翻转处画深色细线。
        //   测高配色已让海陆色相分开，描边进一步让岸线在缩略图尺度上可辨。
        if (useRealE) {
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    double v = eLand[py][px];
                    boolean edge = false;
                    if (px > 0 && (eLand[py][px - 1] >= 0) != (v >= 0)) edge = true;
                    if (py > 0 && (eLand[py - 1][px] >= 0) != (v >= 0)) edge = true;
                    if (edge) shade.setRGB(px, py, 0x1A2E3A);
                }
            }
        }
        ImageIO.write(shade, "png", new File(outDir, "hillshade" + tag + ".png"));
        double[][] gm = new double[size][size];
        double gMax = 1e-9;
        for (int py = 1; py < size - 1; py++) {
            for (int px = 1; px < size - 1; px++) {
                double dx = (eLand[py][px + 1] - eLand[py][px - 1]) / (2.0 * step);
                double dz = (eLand[py + 1][px] - eLand[py - 1][px]) / (2.0 * step);
                gm[py][px] = Math.hypot(dx, dz);
                gMax = Math.max(gMax, gm[py][px]);
            }
        }
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int g = (int) Math.round(255.0 * (eLand[py][px] - mn) / span);
                g = Math.max(0, Math.min(255, g));
                contrast.setRGB(px, py, (g << 16) | (g << 8) | g);
                double v = gm[py][px] / gMax;
                int gg = (int) Math.round(255.0 * Math.pow(v, 0.35));
                gg = Math.max(0, Math.min(255, gg));
                grad.setRGB(px, py, (gg << 16) | (gg << 8) | gg);
                int i = dom[py][px];
                typeImg.setRGB(px, py, (i >= 0 && i < colors.length) ? colors[i] : 0xFF00FF);
            }
        }
        ImageIO.write(contrast, "png", new File(outDir, "eLand_contrast" + tag + ".png"));
        ImageIO.write(grad, "png", new File(outDir, "gradmag" + tag + ".png"));
        ImageIO.write(typeImg, "png", new File(outDir, "type_dominant" + tag + ".png"));
        System.out.printf("  [%s] eLand=[%.4f, %.4f] max|grad|=%.6f e/wu (%.2f 块/块) -> 写出 3 图%n",
                tag.isEmpty() ? "wide" : tag, mn, mx, gMax, gMax * 192.0);
    }
}
