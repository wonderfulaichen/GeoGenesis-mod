package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 标准图候选选址（2026-12-26）：大范围【地形】概览图 + 每个候选窗口的陆地占比 / 起伏度。
 *
 * <p>只采<b>侵蚀前的基底高度 B</b>（{@code CellGenerator.sampleHeightNonBlocking}，不触发侵蚀 tile 生成；
 * 不能用 {@code sampleWu}——它按 tile 算侵蚀，±6000 块范围要算 1.5 万个 tile、每个约 2.4 s），
 * <b>不含侵蚀与水文</b> ⇒ 只用于挑"哪里值得出正典图"，不能当水文效果证据。选定的窗口必须再用
 * {@code runCanonicalViewProbe -Dhydro.viaProvider=true} 走生产 provider 出图，那才是"游戏会落的水"。</p>
 *
 * <p>为什么要它：V2 地形重做后，旧正典中心 {@code ViewSpec.CENTER_X/Z} 一带约 74% 变成海，
 * 旧标准图的左带河道判据失效；重立标准图先要知道陆地与水系在哪。</p>
 *
 * <pre>{@code
 * gradlew runStandardViewSurveyProbe -PprobeArgs="seed,cx,cz,half,step,tag"
 * }</pre>
 *
 * <p>输出 {@code build/standard-view/<tag>/overview.png}（海 = {@code ViewSpec.SEA_COLOR}，陆地 = 固定色标
 * 等高线，白框 = 旧正典窗口）与 {@code candidates.txt}（全部候选窗口，按综合分降序）。</p>
 */
public final class StandardViewSurveyProbe {

    /** 候选窗口之间的间距（blocks）：相邻窗口重叠一半。 */
    private static final int WINDOW_STRIDE = ViewSpec.RADIUS;
    /** 候选窗口的陆地占比下限。 */
    private static final double MIN_LAND = 0.80;
    /** 低地 = 海平面以上这么多块以内（河网多发育在此）。 */
    private static final double LOWLAND_BLOCKS = 40.0;

    private StandardViewSurveyProbe() { }

    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9139912035078620160L;
        int cx = args.length > 1 ? Integer.parseInt(args[1]) : ViewSpec.CENTER_X;
        int cz = args.length > 2 ? Integer.parseInt(args[2]) : ViewSpec.CENTER_Z;
        int half = args.length > 3 ? Integer.parseInt(args[3]) : 6000;
        int step = args.length > 4 ? Integer.parseInt(args[4]) : 10;
        String tag = args.length > 5 ? args[5] : "survey";

        CanonicalViewProbe.loadUserConfig();
        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(tp, HeightProfile.v2(), true);
        gen.seed(seed);
        double hs = tp.horizontalScale();
        double sea = gen.seaLevel();

        int n = 2 * half / step + 1;
        double[] bed = new double[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                bed[j * n + i] = gen.sampleHeightNonBlocking((cx - half + i * step) / hs, (cz - half + j * step) / hs);
            }
        }

        Path dir = Path.of("build/standard-view", tag);
        Files.createDirectories(dir);
        writeOverview(bed, n, cx, cz, half, step, sea, dir.resolve("overview.png"));

        List<double[]> cands = new ArrayList<>();     // {wcx, wcz, land, relief, lowland, slope}
        for (int wcz = cz - half + WINDOW_STRIDE; wcz <= cz + half - WINDOW_STRIDE; wcz += WINDOW_STRIDE) {
            for (int wcx = cx - half + WINDOW_STRIDE; wcx <= cx + half - WINDOW_STRIDE; wcx += WINDOW_STRIDE) {
                double[] st = windowStats(bed, n, cx, cz, half, step, wcx, wcz, sea);
                if (st != null) cands.add(st);
            }
        }
        cands.sort(Comparator.comparingDouble(StandardViewSurveyProbe::score).reversed());

        List<String> rows = new ArrayList<>();
        rows.add(String.format("seed=%d overview center=(%d,%d) half=%d step=%d blocks; window=%dx%d blocks; "
                + "land>=%.0f%%; seaLevel=%.1f", seed, cx, cz, half, step, 2 * ViewSpec.RADIUS + 1,
                2 * ViewSpec.RADIUS + 1, 100 * MIN_LAND, sea));
        rows.add("center            land   relief  lowland  slope  dist(旧中心)  score");
        for (double[] c : cands) {
            rows.add(String.format("(%6d,%6d)  %5.1f%%  %6.1f  %5.1f%%  %5.2f  %7.0f  %+6.2f",
                    (int) c[0], (int) c[1], 100 * c[2], c[3], 100 * c[4], c[5], c[6], score(c)));
        }
        Files.write(dir.resolve("candidates.txt"), rows);
        System.out.println("overview -> " + dir.resolve("overview.png").toAbsolutePath());
        for (String r : rows.subList(0, Math.min(rows.size(), 31))) System.out.println(r);
    }

    private static void writeOverview(double[] bed, int n, int cx, int cz, int half, int step, double sea,
                                      Path file) throws Exception {
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                img.setRGB(i, j, bed[j * n + i] < sea ? ViewSpec.SEA_COLOR
                        : ViewSpec.contourFixed(bed, n, i, j));
            }
        }
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        int ox = (ViewSpec.CENTER_X - ViewSpec.RADIUS - (cx - half)) / step;
        int oz = (ViewSpec.CENTER_Z - ViewSpec.RADIUS - (cz - half)) / step;
        g.drawRect(ox, oz, 2 * ViewSpec.RADIUS / step, 2 * ViewSpec.RADIUS / step);
        g.dispose();
        ImageIO.write(img, "png", file.toFile());
    }

    /**
     * 单个候选窗口的统计；完全在概览范围内才算。
     *
     * @return {@code {wcx, wcz, 陆地占比, 陆地起伏(标准差 blocks), 低地占比, 平均相邻高差(blocks/step), 到旧中心的距离}}
     */
    private static double[] windowStats(double[] bed, int n, int cx, int cz, int half, int step,
                                        int wcx, int wcz, double sea) {
        int r = ViewSpec.RADIUS;
        int i0 = (int) Math.ceil((wcx - r - (cx - half)) / (double) step);
        int i1 = (int) Math.floor((wcx + r - (cx - half)) / (double) step);
        int j0 = (int) Math.ceil((wcz - r - (cz - half)) / (double) step);
        int j1 = (int) Math.floor((wcz + r - (cz - half)) / (double) step);
        if (i0 < 0 || j0 < 0 || i1 >= n || j1 >= n) return null;
        long count = 0, land = 0, low = 0;
        double sum = 0, sumSq = 0, slope = 0;
        long slopeN = 0;
        for (int j = j0; j <= j1; j++) {
            for (int i = i0; i <= i1; i++) {
                double h = bed[j * n + i];
                count++;
                if (h < sea) continue;
                land++;
                sum += h;
                sumSq += h * h;
                if (h < sea + LOWLAND_BLOCKS) low++;
                if (i > i0) {
                    slope += Math.abs(h - bed[j * n + i - 1]);
                    slopeN++;
                }
                if (j > j0) {
                    slope += Math.abs(h - bed[(j - 1) * n + i]);
                    slopeN++;
                }
            }
        }
        double lf = land / (double) count;
        if (lf < MIN_LAND) return null;
        double mean = sum / land;
        double relief = Math.sqrt(Math.max(0.0, sumSq / land - mean * mean));
        return new double[]{wcx, wcz, lf, relief, low / (double) count, slopeN == 0 ? 0 : slope / slopeN,
                Math.hypot(wcx - ViewSpec.CENTER_X, wcz - ViewSpec.CENTER_Z)};
    }

    /**
     * 综合分（只用于排序，不是判据）：陆地越多越好；起伏越接近 {@code 15 blocks} 越好（太平汇不了流、太陡存不住湖）；
     * 离旧中心越近越好（用户熟悉的位置优先）。
     */
    private static double score(double[] c) {
        double relief = 1.0 - Math.min(1.0, Math.abs(c[3] - 15.0) / 15.0);
        double near = 1.0 - Math.min(1.0, c[6] / 8000.0);
        return 2.0 * c[2] + relief + near;
    }
}
