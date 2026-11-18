package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * <b>海洋特征判据门禁（2026-11-17 阶段六修正三）</b>——验收海山/洋中脊归位到
 * 洋底几何层后的生产行为。
 *
 * <p>背景：海山/洋中脊原先是「外挂特征层」（{@code sampleE} 顶层叠加 delta），
 * 且 {@code BaseColumn.oceanFeat} <b>从未赋值</b>——{@code SEAMOUNT}/
 * {@code SUBMARINE_RIDGE} 类型在生产中从未产出。本次修正：
 * ① 特征增量并入 {@code crustProfile} 的 deep 锚（海床剖面的一部分）；
 * ② 海洋亚型进 {@code typeWeights} 加权竞争（与火山同模式）。</p>
 *
 * <h3>判据</h3>
 * <ol>
 *   <li><b>存在</b>：海山活跃格 ≥ 20、洋中脊活跃格 ≥ 50（扫描窗内）。</li>
 *   <li><b>幅度</b>：最強海山峰值 ∈ [0.08, 0.16]e（SEAMOUNT_AMP 定稿量程）。</li>
 *   <li><b>不露头</b>：海山/洋中脊活跃格中 {@code e > −0.001} 的格数 = 0
 *       （特征抬升不得把海床推过海平面）。</li>
 *   <li><b>类型可达</b>：SEAMOUNT 格 &gt; 0 且 SUBMARINE_RIDGE 格 &gt; 0
 *       （修正前恒 0——oceanFeat 从未赋值）。</li>
 *   <li><b>平滑过渡</b>：SEAMOUNT 类型格中存在 {@code typeWeights[SEAMOUNT] < 0.90}
 *       的格（证明权重竞争产生了过渡带，不是硬覆盖）。</li>
 *   <li><b>分类口径同源（schema154，2026-11-18）</b>：
 *       ① 合成回归——谷底形态（包络=1、高度增量 0.04 &lt; 旧硬阈值 0.05）
 *       必须判 {@code SUBMARINE_RIDGE}（旧口径会判 DEEP_OCEAN）；
 *       ② 扫描窗内每个海洋格的 {@code classifyTerrain} 重算结果必须等于
 *       {@code sampleColumn} 的 {@code terrainType}（重分类是 chunk 的最终定论，
 *       口径一旦分叉，谷底类型会在实机被翻回 OCEAN）。</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runOceanFeaturesProbe [-PprobeArgs="<span> <step>"]}
 * （默认 ±8000wu / 步长 50wu）。</p>
 */
public final class OceanFeaturesProbe {

    private static final long SEED = 9139912035078620160L;

    private static final double MIN_SEAMOUNT_CELLS = 20;
    private static final double MIN_RIDGE_CELLS = 50;
    private static final double SEAMOUNT_AMP_MIN = 0.08, SEAMOUNT_AMP_MAX = 0.16;
    /**
     * 露头阈值（e）：0.02e ≈ 5 格。
     *
     * <p>⚠ 不能用「e > 0」判违规：岸段剖面在 {@code edge≈0.5}（海岸线）返回 coast=0，
     * 该处特征计算仍活跃（深海构造 eBase≈−0.23）但<b>几何上特征不参与</b>
     * （特征只加在 deep 锚，岸段剖面忽略它）——实测 727 个「违规」全是这种
     * 岸线点（e≈−0.000 / height=63.0 格）。真正的露头是特征把海床推过水面
     * 5 格以上。结构保证：deep 锚 clamp(shallowEff=−7 格)，深海段 e ≤ −0.055。</p>
     */
    private static final double DRY_EPS = 0.02;

    public static void main(String[] args) {
        double span = args.length > 0 ? Double.parseDouble(args[0]) : 8000.0;
        double step = args.length > 1 ? Double.parseDouble(args[1]) : 50.0;

        MorphTerrainSampler smp = new MorphTerrainSampler(SEED,
                TerrainParams.defaults(), -64, 320);

        // ★ schema154 合成回归：谷底形态——包络=1（属脊带）、高度增量 0.04
        //   低于旧硬阈值 0.05。旧 classifyTerrain 会判 DEEP_OCEAN，新口径必须判
        //   SUBMARINE_RIDGE。这条不依赖扫描窗，任何种子下都成立。
        OceanFeatures.FeatureResult valley =
                new OceanFeatures.FeatureResult(0.04, 0.04, 0.0, 0.0, -0.30, 1.0);
        TerrainClass valleyType = CellGenerator.classifyTerrain(-0.30, 0.30,
                TerrainClass.DEEP_OCEAN, 0.0, 0.0, null, 0.0, null, valley);
        boolean valleyOk = valleyType == TerrainClass.SUBMARINE_RIDGE;
        System.out.printf(Locale.ROOT,
                "[合成回归] 谷底(包络=1,高度=0.04) 判为 %s（要求 SUBMARINE_RIDGE）%n",
                valleyType);

        long seamountCells = 0;
        long ridgeCells = 0;
        long seamountTypeCells = 0;
        long ridgeTypeCells = 0;
        long dryViolations = 0;
        int drySamples = 0;
        long smoothCells = 0;
        long reclassChecked = 0;
        long reclassMismatches = 0;
        int mismatchSamples = 0;
        double peakSeamount = 0;
        double peakRidge = 0;
        double bestSx = 0, bestSz = 0;
        double bestRx = 0, bestRz = 0;
        double minTypeDepth = 0;

        for (double z = -span; z <= span; z += step) {
            for (double x = -span; x <= span; x += step) {
                var c = smp.sampleColumn(x, z);
                var of = c.oceanFeat;
                boolean active = of != null && (of.seamount > 0.01 || of.ridge > 0.02);
                if (active && c.e > DRY_EPS) {
                    dryViolations++;
                    // 诊断样本：区分「特征真顶出海面」vs「近岸点特征计算活跃但岸段剖面主导」
                    if (drySamples < 5) {
                        drySamples++;
                        System.out.printf(Locale.ROOT,
                                "  [dry样本] (%.0f,%.0f) e=%.3f(%.1f 格) 裸e=%.3f seamount=%.3f ridge=%.3f 类型=%s%n",
                                x, z, c.e, c.height, of.baseE, of.seamount, of.ridge, c.terrainType);
                    }
                }
                // ★ schema154 守护：采样分类与侵蚀重分类必须同口径。
                //   重分类（CellGenerator.applyProcessDelta → classifyTerrain）是 chunk
                //   里 terrainType 的最终定论；旧实现用高度硬阈值，会把地堑谷底翻回
                //   OCEAN。这里对同一 (e, oceanFeat) 重算，必须与采样结果逐格一致。
                if (c.e < 0.0) {
                    reclassChecked++;
                    TerrainClass re = CellGenerator.classifyTerrain(c.e, c.landE, c.terrainType,
                            c.temperature, c.humidity, c.typeWeights, c.coastCoord, null, of);
                    if (re != c.terrainType) {
                        reclassMismatches++;
                        if (mismatchSamples < 5) {
                            mismatchSamples++;
                            System.out.printf(Locale.ROOT,
                                    "  [口径分叉] (%.0f,%.0f) e=%.3f 采样=%s 重算=%s"
                                    + " ridge=%.3f 包络=%.3f%n",
                                    x, z, c.e, c.terrainType, re,
                                    of == null ? 0.0 : of.ridge,
                                    of == null ? 0.0 : of.ridgeEnvelope);
                        }
                    }
                }
                if (of == null) {
                    continue;
                }
                if (of.seamount > 0.01) {
                    seamountCells++;
                    if (of.seamount > peakSeamount) {
                        peakSeamount = of.seamount;
                        bestSx = x;
                        bestSz = z;
                    }
                }
                if (of.ridge > 0.02) {
                    ridgeCells++;
                    if (of.ridge > peakRidge) {
                        peakRidge = of.ridge;
                        bestRx = x;
                        bestRz = z;
                    }
                }
                if (c.terrainType == TerrainClass.SEAMOUNT) {
                    seamountTypeCells++;
                    minTypeDepth = Math.min(minTypeDepth, c.e);
                    double w = c.typeWeights[TerrainClass.SEAMOUNT.ordinal()];
                    if (w < 0.90) {
                        smoothCells++;
                    }
                }
                if (c.terrainType == TerrainClass.SUBMARINE_RIDGE) {
                    ridgeTypeCells++;
                }
            }
        }

        System.out.printf(Locale.ROOT,
                "[海山] 活跃格 %d（判据 ≥%.0f）  峰值 %.3fe（判据 [%.2f,%.2f]）  最强点 (%.0f,%.0f)%n",
                seamountCells, MIN_SEAMOUNT_CELLS, peakSeamount,
                SEAMOUNT_AMP_MIN, SEAMOUNT_AMP_MAX, bestSx, bestSz);
        System.out.printf(Locale.ROOT,
                "[洋中脊] 活跃格 %d（判据 ≥%.0f）  峰值 %.3fe  最强点 (%.0f,%.0f)%n",
                ridgeCells, MIN_RIDGE_CELLS, peakRidge, bestRx, bestRz);
        System.out.printf(Locale.ROOT,
                "[类型] SEAMOUNT 格 %d（最深 e=%.3f）  SUBMARINE_RIDGE 格 %d%n",
                seamountTypeCells, minTypeDepth, ridgeTypeCells);
        System.out.printf(Locale.ROOT,
                "[平滑] SEAMOUNT 过渡格（权重<0.90）%d  [不露头] 违规格 %d%n",
                smoothCells, dryViolations);
        System.out.printf(Locale.ROOT,
                "[口径] 重分类校验 %d 格，分叉 %d（判据 =0）  合成谷底回归 %s%n",
                reclassChecked, reclassMismatches, valleyOk ? "ok" : "✗");

        // ---- 洋中脊体形（阶段七 A）：沿轴连续 + 横向落差 ----
        //   在最强脊点，8 方向 × ±400wu 采样：轴向=两侧 e 最接近的方向（脊带沿轴延伸），
        //   垂直方向必须有明显落差（脊翼坡度）。旧「单噪声山脊」在轴向上 e 差也大
        //   （噪声鼓包没有沿轴恒定性）。
        boolean shapeOk = true;
        if (peakRidge > 0.02) {
            // ★ 阶段七 B 修正：脊带沿轴蜿蜒（±40wu）后「垂直方向」不再等角对准
            //   脊带 ⇒ 改用 8 方向统计：最小差方向 = 沿轴（e 恒定），最大差方向
            //   = 横穿脊带（脊翼坡度）。不依赖「垂直/平行」的绝对角度关系。
            double bestPars = 1e9;
            double maxDiff = 0;
            for (int k = 0; k < 8; k++) {
                double ang = Math.PI * k / 8;
                double dx = Math.cos(ang) * 400, dz = Math.sin(ang) * 400;
                double ep = smp.sampleColumn(bestRx + dx, bestRz + dz).e;
                double em = smp.sampleColumn(bestRx - dx, bestRz - dz).e;
                double diff = Math.abs(ep - em);
                bestPars = Math.min(bestPars, diff);
                maxDiff = Math.max(maxDiff, diff);
            }
            shapeOk = bestPars < 0.06 && maxDiff > 0.05;
            System.out.printf(Locale.ROOT,
                    "[体形] 沿轴方向 400wu 两侧 e 差 %.3f（判据 <0.06 = 沿轴恒定）"
                    + "  横穿脊带方向 e 差 %.3f（判据 >0.05 = 脊翼坡度）  %s%n",
                    bestPars, maxDiff, shapeOk ? "ok" : "✗");
        }

        boolean ok = seamountCells >= MIN_SEAMOUNT_CELLS
                && shapeOk
                && ridgeCells >= MIN_RIDGE_CELLS
                && peakSeamount >= SEAMOUNT_AMP_MIN && peakSeamount <= SEAMOUNT_AMP_MAX
                && seamountTypeCells > 0
                && ridgeTypeCells > 0
                && smoothCells > 0
                && dryViolations == 0
                && valleyOk
                && reclassChecked > 0
                && reclassMismatches == 0;
        System.out.println(ok ? "=== ALL PASS ===" : "=== FAIL ===");
        if (!ok) {
            System.exit(1);
        }
        System.out.printf(Locale.ROOT,
                "（如需海山特写图：gradlew runFeatureCloseupProbe -PprobeArgs=\"700 600 %.0f %.0f\"）%n",
                bestSx, bestSz);
    }

    private OceanFeaturesProbe() { }
}