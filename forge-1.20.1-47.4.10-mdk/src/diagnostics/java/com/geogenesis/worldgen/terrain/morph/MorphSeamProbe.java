package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.terrain.ContinentField;
import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.tectonic.TectonicTrend;

import java.util.Locale;

/**
 * <b>morph 接缝归因探针</b>（诊断型，不判 PASS/FAIL）。
 *
 * <h3>要回答什么</h3>
 * <p>{@code HeightSeamProbe} 实测：生产 {@code Cell.eLand} 在单块水平距离内跳 15~52 格，
 * 形成"孤立台地 + 四周垂直断崖"，而地形类型、1024 tile 边界、构造趋势均已排除。</p>
 *
 * <h3>★ 构造必须与生产<b>逐字同构</b></h3>
 * <p>此前裸建 {@code new MorphLandField(catalog)} 得到的值比生产低 0.52，
 * 因为生产还注入了 trendFn（\u0026火山门控）。对照值不同源 ⇒ 结论无效。
 * 本类按 {@code MorphTerrainSampler} 构造器的同一条链复刻：
 * <pre>
 *   catalog   = new MorphCatalog(seed)
 *   assembly  = MorphAssembly.of(seed)
 *   kernel    = new MorphKernel(MorphLandRecipe.all(catalog), catalog.seed(), true)
 *   trendFn   = (x,z,_) -&gt; trend.trend(x, z, crust01Of(x,z))
 *   land.setVolcanoLandProbe(continent::sample)
 * </pre>
 *
 * <h3>打印的三层中间量</h3>
 * <ul>
 *   <li>{@code region} —— 覆盖层之前的区域高度（morph 引擎输出）</li>
 *   <li>{@code covered} —— 覆盖层之后（台地/火山 alpha 混合）</li>
 *   <li>{@code alpha} / {@code mask} —— 覆盖层阈值与混合系数</li>
 *   <li>{@code trend} —— 构造趋势（已确认连续，保留作对照）</li>
 *   <li>{@code e} —— 最终 morph e（= max(GROUND_E + covered·E_SPAN, 0) 经 headroom 加 trend）</li>
 * </ul>
 * <p>哪一项在断崖处跳，就是哪一层的缺陷。</p>
 *
 * <p>用法：{@code gradlew runMorphSeamProbe [-PprobeArgs="seed ax az bx bz steps"]}<br>
 * 坐标单位 = <b>块</b>（内部换算 wu = 块 / horizontalScale）。</p>
 */
public final class MorphSeamProbe {

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9139912035078620160L;
        double ax = args.length > 1 ? Double.parseDouble(args[1]) : -34070;
        double az = args.length > 2 ? Double.parseDouble(args[2]) : -31564;
        double bx = args.length > 3 ? Double.parseDouble(args[3]) : -34060;
        double bz = args.length > 4 ? Double.parseDouble(args[4]) : -31564;
        int steps = args.length > 5 ? Integer.parseInt(args[5]) : 20;

        TerrainParams p = TerrainParams.defaults();

        // ===== 与 MorphTerrainSampler 构造器逐字同构 =====
        MorphCatalog catalog = new MorphCatalog(seed);
        MorphAssembly assembly = MorphAssembly.of(seed);
        ContinentField continent = new ContinentField(p);
        continent.seed(seed);
        TectonicField tectonic = new TectonicField(seed);
        TectonicTrend trend = new TectonicTrend(tectonic);
        MorphLandField.TrendFn trendFn =
                (x, z, ignored) -> trend.trend(x, z, (continent.sample(x, z) + 1.0) * 0.5);
        MorphLandField land = new MorphLandField(catalog, assembly,
                MorphAssembly.REGION_SCALE,
                new MorphKernel(MorphLandRecipe.all(catalog), catalog.seed(), true),
                trendFn);
        land.setVolcanoLandProbe(continent::sample);

        // ★★ 2026-11-21 修正：land 只是【陆地场】，生产的世界高度走的是
        //   MorphTerrainSampler.sampleE —— 它会经 MorphOceanAssembler 做海陆装配。
        //   之前只对照 land.e() 得出"morph 连续"的结论是错的（陆地在海里也有值，
        //   而生产在海岸处切到海床剖面）。必须用完整 sampler 对照。
        MorphTerrainSampler sampler = new MorphTerrainSampler(
                seed, p, p.minY(), p.maxY(), MorphAssembly.REGION_SCALE);

        // ===== 共享台地（覆盖层）+ 其 Terrace 算子：定位台阶量化 =====
        //   与 MorphAssembly.of() 同一条链：PlateauRecipe(REF).seed(seed + OFF_PLATEAU)
        PlateauRecipe plateau = new PlateauRecipe(PlateauRecipe.Variant.REF);
        plateau.seed(seed + MorphCatalog.OFF_PLATEAU);

        // ★ 核对：探针自建的 plateau 节点与生产覆盖层是否同一套 Terrace 参数。
        if (plateau.terraceNode() instanceof MorphNoise.Terrace tt) {
            System.out.printf(Locale.ROOT,
                    "=== 台地 Terrace 参数：indexBySpacing=%s steps=%d ramp=%.2f cliff=%.2f"
                            + " rampHeight=%.2f blendRange=%.2f in=[%.2f, %.2f] ===%n",
                    tt.indexBySpacing(), tt.steps(), tt.ramp(), tt.cliff(),
                    tt.rampHeight(), tt.blendRange(), tt.inMin(), tt.inMax());
        }

        System.out.printf(Locale.ROOT,
                "=== MorphSeamProbe seed=%d  (%.1f,%.1f)→(%.1f,%.1f)  %d 步（块坐标）===%n",
                seed, ax, az, bx, bz, steps);
        System.out.println("   s     x       z     edge      |∇edge|  terrIn   terrace  region   select  covered   生产e   Δe");

        double prevE = Double.NaN;
        double prevTerr = Double.NaN;
        double prevProd = Double.NaN;
        for (int s = 0; s <= steps; s++) {
            double t = steps == 0 ? 0 : s / (double) steps;
            double bxw = ax + (bx - ax) * t, bzw = az + (bz - az) * t;
            double wux = bxw / p.horizontalScale(), wuz = bzw / p.horizontalScale();

            MorphLandField.Sample smp = land.sample(wux, wuz);
            double prod = sampler.sampleE(wux, wuz);
            double edge = (continent.sample(wux, wuz) + 1.0) * 0.5;
            final double hh = 40.0;
            double gx = ((continent.sample(wux + hh, wuz) + 1.0) * 0.5
                    - (continent.sample(wux - hh, wuz) + 1.0) * 0.5) / (2 * hh);
            double gz = ((continent.sample(wux, wuz + hh) + 1.0) * 0.5
                    - (continent.sample(wux, wuz - hh) + 1.0) * 0.5) / (2 * hh);
            double grad = Math.hypot(gx, gz);
            double terrIn = plateau.debugBase(wux, wuz);

            String flag = "";
            if (!Double.isNaN(prevProd)) {
                double dP = prod - prevProd;
                if (Math.abs(dP) > 0.01) {
                    flag = String.format(Locale.ROOT,
                            "  <<< 生产 e 跳 %+.4f（≈%.1f 格）", dP, dP * 236);
                }
            }
            System.out.printf(Locale.ROOT,
                    "  %3d %8.1f %8.1f  %.6f  %.3e  %.5f  %.5f  %.5f  %.4f  %.5f  %+.6f%s%n",
                    s, bxw, bzw, edge, grad, terrIn,
                    plateau.debugTerrace(wux, wuz), smp.regionHeight(), smp.mask(),
                    smp.coveredHeight(), prod, flag);

            prevE = smp.e();
            prevProd = prod;
        }
    }

    private MorphSeamProbe() { }
}
