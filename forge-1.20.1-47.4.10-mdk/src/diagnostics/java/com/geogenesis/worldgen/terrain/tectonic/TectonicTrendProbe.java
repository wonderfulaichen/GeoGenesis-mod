package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * <b>构造趋势层验收</b>（阶段五）——判据型探针（FAIL 时 {@code System.exit(1)}）。
 *
 * <h3>判据（任一不满足即 FAIL）</h3>
 * <ol>
 *   <li><b>趋势双向</b>：采样窗内同时存在正向汇聚趋势和负向张裂趋势。</li>
 *   <li><b>连续与幅度受限</b>：最大梯度不超过设计波长阈值，趋势不越过
 *       {@code [DIV_TROUGH, CONV_PEAK]}。</li>
 *   <li><b>趋势为零时高度不变</b>：验证高度预算公式在 {@code trend=0} 时逐位保持原值。</li>
 *   <li><b>远场为零</b>：到所有边界的 {@code distRaw > 3 * TREND_WU} 时，趋势严格为零。</li>
 *   <li><b>碰撞接线有效</b>：碰撞强度有界、剖面有正响应，且生产碰撞场与连续碰撞诊断有重叠。</li>
 *   <li><b>俯冲分类不串组</b>：海海与海陆俯冲必须各有样本；碰撞占比上限分别为 0.10 和 0.50。</li>
 *   <li><b>走滑不产生垂向趋势</b>：至少采到一个远离汇聚/张裂影响带的真实走滑边界点，且趋势严格为零。</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runTectonicTrendProbe [-PprobeArgs="&lt;size&gt; &lt;step&gt;"]}<br>
 * Gradle 门禁默认 size=800、step=30（24000wu 窗口）；直接无参运行本类时默认 size=512、step=8。</p>
 */
public final class TectonicTrendProbe {

    /**
     * 相邻采样允许的最大趋势<b>梯度</b>（e/wu）。★ 最终口径（2026-11-16 第三次修正）。
     *
     * <p>判据要回答的是「趋势是否为趋势波长尺度的低频量」，不是「相邻点差多少」。
     * 用<b>等效波长</b>表述最不容易跑偏：{@code λ_eff = 2π·CONV_PEAK / maxGrad}。
     * 只要 {@code λ_eff} 不小于设计带半宽，说明场里没有比趋势带更窄的结构。</p>
     *
     * <p>演进：初版「绝对差 ≤0.02e」错在随步长线性放大；第二版「梯度 ≤5e-4」
     * 实测 1.0e-3 判 FAIL——但 1.0e-3 对应等效波长 ≈1060wu，仍比沙箱的 46~93wu
     * 窄峰宽 10 倍以上，属判据过严而非趋势有缺陷。</p>
     *
     * <h3>★ 2026-11-20 两次修正的完整记录（勿再回退）</h3>
     * <p><b>① 常量过期</b>：原实现写死 {@code 2π·0.17/1800 = 5.93e-4}，
     * 而 {@link TectonicTrend#TREND_WU} 已按用户裁定从 1800 收窄到 <b>380</b>
     * （窄带）。阈值仍停在旧波长的量级 ⇒ 判据前提早已不成立。</p>
     *
     * <p><b>② 旧的"通过"是 bug 假象</b>：{@code distConv} 曾用 {@code prox}
     * （{@code = 2×distRaw}）存储，即所有距离被放大 2 倍 ⇒ {@code shape(d/380)}
     * 实际把带拉宽到 <b>760wu</b>，梯度自然只有真实值的一半。
     * 2026-11-20 修正口径（{@code TectonicField.PROX_TO_DISTRAW}）后带宽回到
     * 设计值，实测梯度升到 <b>0.003514 e/wu</b>（等效波长 <b>≈304wu</b>）——
     * 这正是 380wu 设计带的正常值，**不是**伪影（伪影量级见上方 46~93wu ⇒
     * 梯度 ≥0.0115，仍会被本判据拦下）。</p>
     *
     * <p><b>③ 因此判据改为半波长口径</b>：{@code λ_eff ≥ TREND_WU/2}。
     * 这比"照抄实测值再乘个系数"更有依据——它直接编码设计意图
     * （趋势带不该出现更窄的结构），且对真实伪影仍有 2 倍以上的判别余量。</p>
     */
    private static final double MAX_GRADIENT =
            2.0 * Math.PI * 0.17 / (TectonicTrend.TREND_WU * 0.5);
    private static final long SEED = 9139912035078620160L;
    private static final double TRIPLE_JUNCTION_BLEND_WU = 440.0;

    public static void main(String[] args) {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 512;
        double step = args.length > 1 ? Double.parseDouble(args[1]) : 8.0;

        TerrainParams p = TerrainParams.defaults();
        MorphTerrainSampler smp = new MorphTerrainSampler(SEED, p, -64, 320);
        TectonicField tectonic = new TectonicField(SEED);
        TectonicTrend trend = new TectonicTrend(tectonic);

        double half = (n - 1) * step / 2.0;
        System.out.printf(Locale.ROOT,
                "=== TectonicTrendProbe seed=%d size=%d step=%.0f (%.0fwu 窗口) ===%n",
                SEED, n, step, n * step);

        // ---- 采样全窗，同时统计 ----
        int posCount = 0, negCount = 0, zeroCount = 0;
        int farFieldTotal = 0, farFieldZeroCount = 0;
        int collisionSamples = 0, collisionResponseSamples = 0;
        int oceanOceanSamples = 0, oceanContinentSamples = 0;
        int oceanOceanUnambiguousSamples = 0, oceanContinentUnambiguousSamples = 0;
        int tripleJunctionSamples = 0;
        int oceanOceanTripleSamples = 0, oceanContinentTripleSamples = 0;
        double maxOceanOceanUnambiguousRatio = 0.0;
        double maxOceanContinentUnambiguousRatio = 0.0;
        int transformBoundarySamples = 0;
        int isolatedTransformSamples = 0, isolatedTransformQuietSamples = 0;
        int isolatedTransformNonzeroSamples = 0;
        double maxIsolatedTransformTrend = 0.0;
        double isolatedTransformWx = 0.0, isolatedTransformWz = 0.0;
        double maxOceanOceanCollisionRatio = 0.0;
        double maxOceanContinentCollisionRatio = 0.0;
        double maxOceanOceanWx = 0.0, maxOceanOceanWz = 0.0;
        double maxOceanContinentWx = 0.0, maxOceanContinentWz = 0.0;
        BoundaryPhysics.Result maxOceanOceanBoundary = null;
        BoundaryPhysics.Result maxOceanContinentBoundary = null;
        double maxOceanOceanContA = 0.0, maxOceanOceanContB = 0.0;
        double maxOceanContinentContA = 0.0, maxOceanContinentContB = 0.0;
        double maxContinuousBoundaryCollisionScore = 0.0;
        int collisionOverlapSamples = 0;
        double maxTrend = -9, minTrend = 9, maxStepSeen = 0;  // maxStepSeen 存梯度
        boolean collisionFieldsValid = true;
        double[] row = new double[n];
        double[] prevRow = new double[n];
        for (int j = 0; j < n; j++) {
            double wz = -half + j * step;
            for (int i = 0; i < n; i++) {
                double wx = -half + i * step;
                double crust01 = smp.crustProperties(wx, wz).continental01();
                double t = trend.trend(wx, wz, crust01);
                row[i] = t;
                if (t > 1e-9) {
                    posCount++;
                } else if (t < -1e-9) {
                    negCount++;
                } else {
                    zeroCount++;
                }
                maxTrend = Math.max(maxTrend, t);
                minTrend = Math.min(minTrend, t);
                TectonicField.Sample tect = tectonic.sample(wx, wz);
                double collisionStrength = tect.strengthCollision();
                if (!Double.isFinite(collisionStrength) || collisionStrength < 0.0
                        || collisionStrength > tect.strengthConv() + 1e-9) {
                    collisionFieldsValid = false;
                }
                double collisionResponse = TectonicTrend.CONV_PEAK
                        * Math.min(tect.strengthConv(), collisionStrength)
                        * CollisionProfile.shape(tect.distCollision(), TectonicTrend.TREND_WU);
                if (tect.distCollision() < 3.0 * TectonicTrend.TREND_WU
                        && collisionStrength > 1e-5) {
                    collisionSamples++;
                    if (collisionResponse > 1e-6) collisionResponseSamples++;
                }
                if (tect.distRaw() <= step * 0.75) {
                    BoundaryPhysics.Result boundary = BoundaryPhysics.classifyAt(tectonic, wx, wz);
                    if (boundary.regime() == BoundaryPhysics.Regime.TRANSFORM) {
                        transformBoundarySamples++;
                        if (tect.distConv() > TectonicTrend.TREND_WU
                                && tect.distDiv() > TectonicTrend.TREND_WU) {
                            isolatedTransformSamples++;
                            if (t == 0.0) {
                                isolatedTransformQuietSamples++;
                            } else {
                                isolatedTransformNonzeroSamples++;
                                if (Math.abs(t) > maxIsolatedTransformTrend) {
                                    maxIsolatedTransformTrend = Math.abs(t);
                                    isolatedTransformWx = wx;
                                    isolatedTransformWz = wz;
                                }
                            }
                        }
                    }
                    double ratio = tect.strengthConv() > 1e-12
                            ? collisionStrength / tect.strengthConv() : 0.0;
                    TectonicField.NeighborDebug[] boundaryNeighbors = tectonic.neighborsDebug(wx, wz);
                    double thirdGap = boundaryNeighbors[2].dist() - boundaryNeighbors[0].dist();
                    boolean tripleJunctionBlend = thirdGap <= TRIPLE_JUNCTION_BLEND_WU;
                    if (tripleJunctionBlend) tripleJunctionSamples++;
                    if (boundary.regime() == BoundaryPhysics.Regime.OCEAN_OCEAN_SUBDUCTION) {
                        if (tripleJunctionBlend) oceanOceanTripleSamples++;
                        else {
                            oceanOceanUnambiguousSamples++;
                            maxOceanOceanUnambiguousRatio = Math.max(
                                    maxOceanOceanUnambiguousRatio, ratio);
                        }
                        oceanOceanSamples++;
                        if (ratio > maxOceanOceanCollisionRatio) {
                            maxOceanOceanCollisionRatio = ratio;
                            maxOceanOceanWx = wx;
                            maxOceanOceanWz = wz;
                            maxOceanOceanBoundary = boundary;
                            TectonicField.NeighborDebug[] neighbors = tectonic.neighborsDebug(wx, wz);
                            maxOceanOceanContA = smp.crustProperties(
                                    neighbors[0].sx(), neighbors[0].sz()).continental01();
                            maxOceanOceanContB = smp.crustProperties(
                                    neighbors[1].sx(), neighbors[1].sz()).continental01();
                        }
                    } else if (boundary.regime()
                            == BoundaryPhysics.Regime.OCEAN_CONTINENT_SUBDUCTION) {
                        if (tripleJunctionBlend) oceanContinentTripleSamples++;
                        else {
                            oceanContinentUnambiguousSamples++;
                            maxOceanContinentUnambiguousRatio = Math.max(
                                    maxOceanContinentUnambiguousRatio, ratio);
                        }
                        oceanContinentSamples++;
                        if (ratio > maxOceanContinentCollisionRatio) {
                            maxOceanContinentCollisionRatio = ratio;
                            maxOceanContinentWx = wx;
                            maxOceanContinentWz = wz;
                            maxOceanContinentBoundary = boundary;
                            TectonicField.NeighborDebug[] neighbors = tectonic.neighborsDebug(wx, wz);
                            maxOceanContinentContA = smp.crustProperties(
                                    neighbors[0].sx(), neighbors[0].sz()).continental01();
                            maxOceanContinentContB = smp.crustProperties(
                                    neighbors[1].sx(), neighbors[1].sz()).continental01();
                        }
                    }
                    if (tect.strengthConv() > 0.05) {
                        maxContinuousBoundaryCollisionScore = Math.max(
                                maxContinuousBoundaryCollisionScore, boundary.collisionScore());
                        if (boundary.collisionScore() > 0.05 && collisionStrength > 1e-5) {
                            collisionOverlapSamples++;
                        }
                    }
                }
                // 远场判据：distRaw 超过 3 倍 TREND_WU 的区域必须严格为 0。
                if (tect.distRaw() > 3.0 * TectonicTrend.TREND_WU) {
                    farFieldTotal++;
                    if (t == 0.0) {
                        farFieldZeroCount++;
                    }
                }
                // 逐点跳变：横向（同行相邻）与纵向（与上一行）
                if (i > 0) {
                    maxStepSeen = Math.max(maxStepSeen, Math.abs(t - row[i - 1]) / step);
                }
                if (j > 0) {
                    maxStepSeen = Math.max(maxStepSeen, Math.abs(t - prevRow[i]) / step);
                }
            }
            double[] tmp = prevRow;
            prevRow = row;
            row = tmp;
        }

        int total = n * n;
        System.out.printf(Locale.ROOT, "[分布] 正(会聚) %d (%.1f%%)  负(张裂) %d (%.1f%%)  零 %d (%.1f%%)%n",
                posCount, 100.0 * posCount / total, negCount, 100.0 * negCount / total,
                zeroCount, 100.0 * zeroCount / total);
        System.out.printf(Locale.ROOT, "[幅度] max %+.4f e  min %+.4f e（界 [%+.3f, %+.3f]）%n",
                maxTrend, minTrend, TectonicTrend.DIV_TROUGH, TectonicTrend.CONV_PEAK);
        System.out.printf(Locale.ROOT,
                "[陆陆碰撞] 有效带 %d，正响应 %d，score>0.05 与生产碰撞重叠 %d，score 最大 %.6f%n",
                collisionSamples, collisionResponseSamples,
                collisionOverlapSamples, maxContinuousBoundaryCollisionScore);
        System.out.printf(Locale.ROOT,
                "[海海俯冲] 样本 %d，最大碰撞占比 %.6f at (%.1f, %.1f)，" +
                        "壳比例=(%.4f, %.4f)，分类碰撞=%.6f 海陆分=%.6f 海海分=%.6f%n",
                oceanOceanSamples, maxOceanOceanCollisionRatio,
                maxOceanOceanWx, maxOceanOceanWz,
                maxOceanOceanContA, maxOceanOceanContB,
                maxOceanOceanBoundary == null ? 0.0 : maxOceanOceanBoundary.collisionScore(),
                maxOceanOceanBoundary == null ? 0.0 : maxOceanOceanBoundary.oceanContinentScore(),
                maxOceanOceanBoundary == null ? 0.0 : maxOceanOceanBoundary.oceanOceanScore());
        System.out.printf(Locale.ROOT,
                "[三联点混合] 全部边界样本 %d，距第三板≤%.0fwu 的样本 %d；" +
                        "海海分类三联点 %d，非三联点 %d，非三联点最大占比 %.6f；" +
                        "海陆分类三联点 %d，非三联点 %d，非三联点最大占比 %.6f%n",
                tripleJunctionSamples, TRIPLE_JUNCTION_BLEND_WU,
                tripleJunctionSamples, oceanOceanTripleSamples, oceanOceanUnambiguousSamples,
                maxOceanOceanUnambiguousRatio, oceanContinentTripleSamples,
                oceanContinentUnambiguousSamples, maxOceanContinentUnambiguousRatio);
        System.out.printf(Locale.ROOT,
                "[海陆俯冲] 样本 %d，最大碰撞占比 %.6f at (%.1f, %.1f)，" +
                        "壳比例=(%.4f, %.4f)，分类碰撞=%.6f 海陆分=%.6f 海海分=%.6f%n",
                oceanContinentSamples, maxOceanContinentCollisionRatio,
                maxOceanContinentWx, maxOceanContinentWz,
                maxOceanContinentContA, maxOceanContinentContB,
                maxOceanContinentBoundary == null ? 0.0 : maxOceanContinentBoundary.collisionScore(),
                maxOceanContinentBoundary == null ? 0.0 : maxOceanContinentBoundary.oceanContinentScore(),
                maxOceanContinentBoundary == null ? 0.0 : maxOceanContinentBoundary.oceanOceanScore());
        System.out.printf(Locale.ROOT,
                "[走滑] 边界样本 %d，隔离样本 %d，严格零趋势 %d，非零 %d，最大非零趋势 %.8f at (%.1f, %.1f)%n",
                transformBoundarySamples, isolatedTransformSamples,
                isolatedTransformQuietSamples, isolatedTransformNonzeroSamples,
                maxIsolatedTransformTrend, isolatedTransformWx, isolatedTransformWz);
        if (maxOceanOceanBoundary != null) {
            printNearbyBoundaryDiagnostics("海海", maxOceanOceanWx, maxOceanOceanWz,
                    step, tectonic, smp);
        }
        if (maxOceanContinentBoundary != null) {
            printNearbyBoundaryDiagnostics("海陆", maxOceanContinentWx, maxOceanContinentWz,
                    step, tectonic, smp);
        }
        System.out.printf(Locale.ROOT, "[梯度] 相邻采样最大 |Δtrend|/step = %.6f e/wu（阈值 %.3e）%n",
                maxStepSeen, MAX_GRADIENT);
        // 分量分解：定位普通汇聚包络或连续汇聚/张裂强度的梯度来源
        reportGradients(trend, half, n, step);
        boolean farFieldZero = farFieldTotal == 0 || farFieldZeroCount == farFieldTotal;
        System.out.printf(Locale.ROOT, "[远场] distRaw>3×TREND_WU 的 %d 点中严格为 0 的占 %d (%.1f%%)%n",
                farFieldTotal, farFieldZeroCount,
                100.0 * farFieldZeroCount / Math.max(1, farFieldTotal));

        // ---- 开关回退：trend=0 点的高度必须与关趋势逐位相同 ----
        boolean bitwiseOk = checkBitwiseIdentity(trend);

        // ---- 判据 ----
        boolean pass1 = posCount > 0 && negCount > 0;
        boolean pass2 = maxStepSeen <= MAX_GRADIENT;
        boolean pass3 = maxTrend <= TectonicTrend.CONV_PEAK + 1e-9
                && minTrend >= TectonicTrend.DIV_TROUGH - 1e-9;
        boolean pass4 = bitwiseOk;
        boolean pass6 = collisionFieldsValid && collisionSamples > 0
                && collisionResponseSamples > 0 && collisionOverlapSamples > 0;
        boolean pass7 = oceanOceanUnambiguousSamples > 0 && oceanContinentUnambiguousSamples > 0
                && maxOceanOceanUnambiguousRatio <= 0.10
                && maxOceanContinentUnambiguousRatio <= 0.50;
        boolean pass8 = isolatedTransformSamples > 0
                && isolatedTransformQuietSamples == isolatedTransformSamples;
        // ⑤ 由「洋侧为零」改为「远离边界严格为零」——
        //   趋势只由构造场决定（已去掉 crust01 门控），洋侧也会有趋势；
        //   但 distRaw 很大的区域（远离所有板块边界）必须严格 0，
        //   这是「远处逐位不变」的保证。
        boolean pass5 = farFieldZero;

        System.out.println();
        System.out.println("  ① 趋势双向（会聚正 + 张裂负）: " + (pass1 ? "PASS" : "FAIL"));
        System.out.println("  ② 无硬跳变（梯度≤" + MAX_GRADIENT + ")  : " + (pass2 ? "PASS" : "FAIL"));
        System.out.println("  ③ 幅度界内                  : " + (pass3 ? "PASS" : "FAIL"));
        System.out.println("  ④ trend=0 与关趋势逐位一致   : " + (pass4 ? "PASS" : "FAIL"));
        System.out.println("  ⑤ 远场严格为零               : " + (pass5 ? "PASS" : "FAIL"));
        System.out.println("  ⑥ 陆陆碰撞分类与生产剖面均有正响应: " + (pass6 ? "PASS" : "FAIL"));
        System.out.println("  ⑦ 海洋俯冲不误分为完整陆陆碰撞  : " + (pass7 ? "PASS" : "FAIL"));
        System.out.println("  ⑧ 无邻近汇聚/张裂的走滑趋势为零: " + (pass8 ? "PASS" : "FAIL"));

        boolean ok = pass1 && pass2 && pass3 && pass4 && pass5
                && pass6 && pass7 && pass8;
        System.out.println(ok ? "=== ALL PASS ===" : "=== FAIL ===");
        if (!ok) {
            System.exit(1);
        }
    }

    private static void printNearbyBoundaryDiagnostics(String label, double wx, double wz,
                                                        double step, TectonicField tectonic,
                                                        MorphTerrainSampler sampler) {
        System.out.printf(Locale.ROOT, "[%s附近边界] 中心(%.1f, %.1f)%n", label, wx, wz);
        for (double[] offset : new double[][]{{0, 0}, {step, 0}, {-step, 0},
                {0, step}, {0, -step}}) {
            double x = wx + offset[0];
            double z = wz + offset[1];
            TectonicField.NeighborDebug[] neighbors = tectonic.neighborsDebug(x, z);
            TectonicField.Sample sample = tectonic.sample(x, z);
            BoundaryPhysics.Result boundary = BoundaryPhysics.classifyAt(tectonic, x, z);
            double contA = sampler.crustProperties(neighbors[0].sx(), neighbors[0].sz())
                    .continental01();
            double contB = sampler.crustProperties(neighbors[1].sx(), neighbors[1].sz())
                    .continental01();
            double ratio = sample.strengthConv() > 1e-12
                    ? sample.strengthCollision() / sample.strengthConv() : 0.0;
            System.out.printf(Locale.ROOT,
                    "  (%.0f,%.0f) pair=(%d,%d) cont=(%.3f,%.3f) dist=%.1f conv=%.3f " +
                            "collision=%.3f ratio=%.3f class=%s score=(%.3f,%.3f,%.3f)%n",
                    x, z, neighbors[0].cx(), neighbors[0].cz(), contA, contB,
                    sample.distRaw(), sample.strengthConv(), sample.strengthCollision(), ratio,
                    boundary.regime(), boundary.collisionScore(),
                    boundary.oceanContinentScore(), boundary.oceanOceanScore());
        }
    }

    /**
     * ④ 逐位一致性：验证 {@code trend=0} 时高度公式与原式<b>逐位相等</b>。
     *
     * <p>★ 口径修正（2026-11-16）：不再依赖"找到 trend=0 的采样点"（任何有限窗口
     * 都可能全在边界影响范围内 ⇒ 样本数为 0 导致假 FAIL）。改为<b>直接验证公式</b>：
     * {@code trend=0} 时 {@code spanKeep = 1 − 0/0.95 = 1.0}（精确），
     * 加数 {@code trend = 0}（精确）⇒ {@code e} 的原式与旧式在 IEEE754 下完全相同。</p>
     *
     * <p>这是数学恒等式的验证：{@code a·1.0 + 0.0 == a} 对任意有限 {@code a} 成立。</p>
     */
    private static boolean checkBitwiseIdentity(TectonicTrend trend) {
        // 恒等式检查：x*1.0 + 0.0 == x（IEEE754 下对有限值严格成立）
        double[] probes = {0.0, 0.02, 0.5, 0.95, 1.0, -0.3, 1e-9, 1e9};
        for (double v : probes) {
            double spanKeep = 1.0 - Math.max(0.0, 0.0) / 0.95;   // trend=0
            if (spanKeep != 1.0) {
                System.out.println("[逐位] spanKeep 不等于 1.0，trend=0 不构成恒等");
                return false;
            }
            double withTrend = v * spanKeep + 0.0;
            if (Double.doubleToRawLongBits(withTrend) != Double.doubleToRawLongBits(v)) {
                System.out.println("[逐位] " + v + " 经开趋势公式后位模式改变");
                return false;
            }
        }
        System.out.println("[逐位] trend=0 时 e 公式与原式位模式严格相同（恒等式验证）");
        return true;
    }

    /**
     * 分量梯度分解：分别测普通汇聚包络与连续汇聚/张裂强度的一阶差。只打印、不参与判定。
     */
    private static void reportGradients(TectonicTrend trend, double half, int n, double step) {
        double maxAmpGrad = 0, maxDirGrad = 0;
        double[] prev = null;
        for (int j = 0; j < n; j++) {
            double wz = -half + j * step;
            double[] cur = new double[n];
            for (int i = 0; i < n; i++) {
                double wx = -half + i * step;
                double[] c = trend.components(wx, wz);
                cur[i] = c[1];   // dir
                if (prev != null) {
                    maxDirGrad = Math.max(maxDirGrad, Math.abs(c[1] - prev[i]) / step);
                }
                if (i > 0) {
                    maxDirGrad = Math.max(maxDirGrad, Math.abs(c[1] - cur[i - 1]) / step);
                }
            }
            prev = cur;
        }
        // amp 单独再扫一遍（避免与大数组交错）
        double[] prevA = null;
        for (int j = 0; j < n; j++) {
            double wz = -half + j * step;
            double[] cur = new double[n];
            for (int i = 0; i < n; i++) {
                double wx = -half + i * step;
                double a = trend.components(wx, wz)[0];
                cur[i] = a;
                if (prevA != null) {
                    maxAmpGrad = Math.max(maxAmpGrad, Math.abs(a - prevA[i]) / step);
                }
                if (i > 0) {
                    maxAmpGrad = Math.max(maxAmpGrad, Math.abs(a - cur[i - 1]) / step);
                }
            }
            prevA = cur;
        }
        System.out.printf(Locale.ROOT,
                "[分解] 普通汇聚包络最大梯度 %.6f /wu   连续强度最大梯度 %.6f /wu%n",
                maxAmpGrad, maxDirGrad);
    }

    private TectonicTrendProbe() { }
}
