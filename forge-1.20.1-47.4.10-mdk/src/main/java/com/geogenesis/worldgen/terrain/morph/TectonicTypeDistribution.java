package com.geogenesis.worldgen.terrain.morph;

import com.geogenesis.worldgen.climate.MacroClimateHint;

/**
 * 把 V2 构造布局与宏观气候提示转成「地形配方偏好」。
 *
 * <h2>职责边界（用户口径）</h2>
 * <ul>
 *   <li><b>构造决定位置</b>：造山带/碰撞带/裂谷在哪里，由 V2 连续包络给出；</li>
 *   <li><b>类型决定形态</b>：本类只把 18 条 recipe 的概率质量在既有 Voronoi 权重上
 *       重新分配 —— 山地偏置去造山带、高原偏置去强碰撞宽缓区、低地偏置去裂谷；</li>
 *   <li><b>气候只调配方</b>：冷/干只改变同一构造带内部偏山地还是偏台地/劣地观感，
 *       绝不移动构造带位置，也不引入最终高度或群系作为输入（避免循环依赖）。</li>
 * </ul>
 *
 * <h2>为什么不加高度</h2>
 * <p>构造高度已由 V2 uplift 给出。若本类再叠一次，就是双计（历史上已踩过）。
 * 这里只改「选哪个配方」，配方自身负责把山脊/台地/低地形态造出来。</p>
 */
final class TectonicTypeDistribution implements MorphLandField.TerrainDistributionFn {

    /** 造山带到满幅时山地的目标份额。 */
    static final double OROGEN_SHARE_MAX = 0.72;
    /** 强碰撞带高原的目标份额上限。 */
    static final double COLLISION_SHARE_MAX = 0.45;
    /** 强碰撞 + 干冷时劣地的目标份额上限。 */
    static final double BADLANDS_SHARE_MAX = 0.18;
    /** 裂谷把山地/高原份额压回低地的最大比例。 */
    static final double RIFT_PULLBACK_MAX = 0.85;
    /** 三个构造目标份额之和的上限（其余留给低地配方）。 */
    static final double TARGET_SUM_CAP = 0.92;
    /** 板内把山地/高原换成丘陵的最大比例。 */
    static final double INTERIOR_DAMP_MAX = 0.85;
    /** 判定「板内」的构造强度上限（包络 0..1）。 */
    static final double INTERIOR_BELT_LO = 0.06;
    static final double INTERIOR_BELT_HI = 0.22;

    private final V2BaseProvider provider;
    private final MacroClimateHint climate;

    TectonicTypeDistribution(V2BaseProvider provider, MacroClimateHint climate) {
        this.provider = provider;
        this.climate = climate;
    }

    @Override
    public void distribute(double x, double z, double[] w) {
        BaseTerrainProvider.Layout layout = provider.layout(x, z);
        double orogen = layout.orogen();
        double collision = layout.collision();
        double rift = layout.rift();
        double beltStrength = Math.max(orogen, Math.max(collision, rift));

        // 板内：把基线山地/高原换成丘陵（"没有造山就没有山脉"）。
        if (beltStrength <= 0.0) {
            dampInterior(w, 0.0);
            MorphLandField.normalize(w);
            return;
        }
        dampInterior(w, beltStrength);

        // ★ 目标份额式（不是增量迁移）：基础 Voronoi 可能整块都是高原配方，
        //   没有低地质量可迁 ⇒ 必须直接按构造带设定目标占比，再缩放其余配方。
        double aridity = aridity(x, z);
        double mountainTarget = OROGEN_SHARE_MAX * Math.sqrt(orogen);
        // 强碰撞 + 干冷 → 高原；湿热碰撞保留更多山地起伏。
        double plateauTarget = COLLISION_SHARE_MAX * Math.sqrt(collision) * (0.55 + 0.45 * aridity);
        double badlandsTarget = BADLANDS_SHARE_MAX * Math.sqrt(collision) * aridity;

        // 裂谷压回低地：三个目标同乘衰减
        double riftKeep = 1.0 - RIFT_PULLBACK_MAX * Math.sqrt(rift);
        mountainTarget *= riftKeep;
        plateauTarget *= riftKeep;
        badlandsTarget *= riftKeep;

        // 目标之和不超过 0.92，给低地配方留位置
        double targetSum = mountainTarget + plateauTarget + badlandsTarget;
        if (targetSum > TARGET_SUM_CAP) {
            double k = TARGET_SUM_CAP / targetSum;
            mountainTarget *= k;
            plateauTarget *= k;
            badlandsTarget *= k;
            targetSum = TARGET_SUM_CAP;
        }

        // 其余 18 条按既有比例缩放到剩余质量（保持和 = 1）
        double remaining = 1.0 - targetSum;
        double restMass = 0.0;
        for (int i = 0; i < w.length; i++) {
            if (i != MorphCatalog.IDX_MOUNTAIN
                    && i != MorphCatalog.IDX_PLATEAU
                    && i != MorphCatalog.IDX_BADLANDS) {
                restMass += w[i];
            }
        }
        if (restMass > 1e-12) {
            double k = remaining / restMass;
            for (int i = 0; i < w.length; i++) {
                if (i != MorphCatalog.IDX_MOUNTAIN
                        && i != MorphCatalog.IDX_PLATEAU
                        && i != MorphCatalog.IDX_BADLANDS) {
                    w[i] *= k;
                }
            }
        } else {
            // 其余全空：剩余质量给丘陵（裂谷/山麓是缓坡）
            w[3] += remaining * 0.5;
            w[4] += remaining * 0.5;
        }
        w[MorphCatalog.IDX_MOUNTAIN] = mountainTarget;
        w[MorphCatalog.IDX_PLATEAU] = plateauTarget;
        w[MorphCatalog.IDX_BADLANDS] = badlandsTarget;

        MorphLandField.normalize(w);
    }

    /** 干冷程度 0..1（湿度低且温度低时更接近 1）。 */
    private double aridity(double x, double z) {
        MacroClimateHint.Sample hint = climate.sample(x, z);
        double dryness = 0.5 - 0.5 * hint.humidity();
        double coldness = 0.5 - 0.5 * hint.temperature();
        return clamp01(0.5 * dryness + 0.5 * coldness);
    }

    /**
     * 板内压山：构造越弱，越把山地/高原换成丘陵。
     *
     * <p>只动山地/高原 → 丘陵，保留平原/阶地既有分布。</p>
     */
    private static void dampInterior(double[] w, double beltStrength) {
        double interior = 1.0 - smoothstep(INTERIOR_BELT_LO, INTERIOR_BELT_HI, beltStrength);
        if (interior <= 0.0) return;
        double high = Math.max(0.0, w[MorphCatalog.IDX_MOUNTAIN])
                + Math.max(0.0, w[MorphCatalog.IDX_PLATEAU]);
        if (high <= 1e-9) return;
        double take = high * INTERIOR_DAMP_MAX * interior;
        double mShare = Math.max(0.0, w[MorphCatalog.IDX_MOUNTAIN]) / high;
        w[MorphCatalog.IDX_MOUNTAIN] -= take * mShare;
        w[MorphCatalog.IDX_PLATEAU] -= take * (1.0 - mShare);
        w[3] += take * 0.5;
        w[4] += take * 0.5;
    }

    private static double smoothstep(double lo, double hi, double v) {
        double t = (v - lo) / Math.max(1e-9, hi - lo);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }
}
