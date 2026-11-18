package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphOceanAssembler;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * <b>点查询探针（2026-11-18）</b>——回答"这个位置到底是什么地形"，用数据而不是看图猜。
 *
 * <p>对每个查询点打印：最终高度 {@code e} / 水深（格）/ 地形类型 / 洋中脊与海山分量 /
 * 构造边界距离与应力（判别汇聚=海沟·弧 vs 离散=洋中脊）/ 年龄律基面。</p>
 *
 * <p>用法：{@code gradlew runTerrainPointProbe}
 * （默认查本会话用户圈出的若干坐标；换点用 -PprobeArgs="x1 z1 x2 z2 ..."）。</p>
 */
public final class TerrainPointProbe {

    /** 正典种子（与 P1 / 本轮全幅图一致）。 */
    private static final long SEED = 9139912035078620160L;

    /**
     * 用户圈出位置的默认查询点。
     * <p>全幅图 origin=(-5604,-5604)，1401px × 8wu/px；图像 py 向下 = 世界 z 增大。</p>
     */
    private static final double[][] DEFAULT_POINTS = {
            // 图1 红圈：竖向深色带（疑似板块边界/洋中脊或海沟）
            { 2196, -4404},
            { 1916, -1604},
            { 1596,  1196},
            // 图2 红圈：左下深水区的尖角
            {-2164,  3836},
            {-2000,  3700},
            // 图3 红圈：右下大片深水区（含条纹状纹理）
            { 3596,  3356},
            { 3100,  3100},
    };

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TerrainParams p = TerrainParams.defaults();
        MorphTerrainSampler smp = new MorphTerrainSampler(SEED, p, p.minY(), p.maxY());
        TectonicField tect = new TectonicField(SEED);

        double[][] pts = DEFAULT_POINTS;
        if (args.length >= 2) {
            int n = args.length / 2;
            pts = new double[n][2];
            for (int i = 0; i < n; i++) {
                pts[i][0] = Double.parseDouble(args[i * 2]);
                pts[i][1] = Double.parseDouble(args[i * 2 + 1]);
            }
        }

        System.out.printf("=== TerrainPointProbe seed=%d  %d 点 ===%n%n", SEED, pts.length);
        System.out.println("坐标(wu)          e        水深(格)  类型                 "
                + "ridge    seamt    包络   eBase   stress   dist  distRaw  边界类型");
        System.out.println("---------------------------------------------------------------------"
                + "-----------------------------------------------------------");

        for (double[] pt : pts) {
            double x = pt[0], z = pt[1];
            BaseColumn c = smp.sampleColumn(x, z);
            TectonicField.Sample ts = tect.sample(x, z);
            var of = c.oceanFeat;

            double depth = c.e < 0 ? -c.e * 127.0 : 0.0;   // 海侧 127 格/e
            String type = c.terrainType == null ? "?" : c.terrainType.name();
            System.out.printf(Locale.ROOT,
                    "(%7.0f,%7.0f)  %+7.4f  %7.1f  %-19s %+6.3f  %+6.3f  %5.3f  %+6.3f  %+7.3f  %5.1f  %6.1f  %s%n",
                    x, z, c.e, depth, type,
                    of == null ? 0.0 : of.ridge,
                    of == null ? 0.0 : of.seamount,
                    of == null ? 0.0 : of.ridgeEnvelope,
                    of == null ? 0.0 : of.baseE,
                    ts.stress(), ts.dist(), ts.distRaw(),
                    boundaryName(ts.btype()));
        }

        System.out.println();
        System.out.println("判读要点：");
        System.out.println("  · stress < -0.30 ⇒ 离散（扩张）边界 ⇒ 洋中脊；> +0.30 ⇒ 汇聚 ⇒ 海沟/火山弧");
        System.out.println("  · 包络(ridgeEnvelope) ≈1 且 ridge 小 ⇒ 在脊带内但谷底（类型仍应判 SUBMARINE_RIDGE）");
        System.out.println("  · 水深(格) 由 e × 127 换算（海侧不吃 verticalScale）");
    }

    private static String boundaryName(int btype) {
        return switch (btype) {
            case TectonicField.CONVERGENT -> "CONVERGENT(汇聚)";
            case TectonicField.DIVERGENT -> "DIVERGENT(离散)";
            case TectonicField.TRANSFORM -> "TRANSFORM(走滑)";
            default -> "INTERIOR(内部)";
        };
    }

    private TerrainPointProbe() { }
}
