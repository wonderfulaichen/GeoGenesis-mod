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

    /** 造山带把低地质量迁往山地的最大比例。 */
    static final double OROGEN_SHIFT_MAX = 0.72;
    /** 碰撞带把质量迁往高原的额外比例上限（在造山偏置之后）。 */
    static final double COLLISION_PLATEAU_MAX = 0.45;
    /** 裂谷把山地/高原质量拉回低地的最大比例。 */
    static final double RIFT_PULLBACK_MAX = 0.65;
    /** 干冷气候把山地偏好转为台地/劣地的最大比例。 */
    static final double DRY_COLD_PLATEAU_MAX = 0.35;
    /** 板内（无任何构造带）把基线山地权重换成丘陵的最大比例。 */
    static final double INTERIOR_MOUNTAIN_DAMP = 0.55;
    /** 判定「板内」的构造强度上限（包络 0..1）。 */
    static final double INTERIOR_BELT_LO = 0.10;
    static final double INTERIOR_BELT_HI = 0.30;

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
        if (orogen <= 0.0 && collision <= 0.0 && rift <= 0.0) {
            // 纯板内：把基线山地权重压到丘陵（"没有造山就没有山脉"的因果口径）。
            double belt = 0.0;
            dampInteriorMountains(w, belt);
            MorphLandField.normalize(w);
            return;
        }

        // 板内过渡：构造很弱的地方也逐步压掉基线山地，避免带外长山
        double beltStrength = Math.max(orogen, Math.max(collision, rift));
        dampInteriorMountains(w, beltStrength);

        // ① 造山带：低地质量 → 山地
        double lowMass = lowlandMass(w);
        if (orogen > 0.0 && lowMass > 1e-9) {
            // 中强造山带也要明显偏山地：包络线性折算会把 0.2~0.4 压得太弱，
            // 用平方根增益抬中段（端点 0/1 不变，仍连续）。
            double gain = Math.sqrt(orogen);
            double take = Math.min(lowMass * 0.95, lowMass * OROGEN_SHIFT_MAX * gain);
            removeFromLowlands(w, lowMass, take);
            w[MorphCatalog.IDX_MOUNTAIN] += take;
        }

        // ② 强碰撞：再分一部分到高原；干冷时更偏台地/劣地（不是雪峰）
        if (collision > 0.0) {
            MacroClimateHint.Sample hint = climate.sample(x, z);
            // 干冷 → 高原观感更强（青藏/安第斯型裸岩台地），湿热 → 更多保留山地起伏
            double dryness = 0.5 - 0.5 * hint.humidity();
            double coldness = 0.5 - 0.5 * hint.temperature();
            double aridWeight = clamp01(0.5 * dryness + 0.5 * coldness);
            double plateauShare = COLLISION_PLATEAU_MAX * Math.sqrt(collision)
                    * (0.55 + 0.45 * aridWeight);
            double mountainMass = w[MorphCatalog.IDX_MOUNTAIN];
            double take = Math.min(mountainMass * 0.9, mountainMass * plateauShare);
            if (take > 0.0) {
                w[MorphCatalog.IDX_MOUNTAIN] -= take;
                w[MorphCatalog.IDX_PLATEAU] += take * (0.65 + 0.35 * aridWeight);
                w[MorphCatalog.IDX_BADLANDS] += take * 0.35 * aridWeight;
            }
        }

        // ③ 裂谷：把山地/高原质量拉回低地（谷底不是山）
        if (rift > 0.0) {
            double highMass = w[MorphCatalog.IDX_MOUNTAIN] + w[MorphCatalog.IDX_PLATEAU];
            if (highMass > 1e-9) {
                double take = Math.min(highMass * 0.95, highMass * RIFT_PULLBACK_MAX * Math.sqrt(rift));
                double mountainShare = w[MorphCatalog.IDX_MOUNTAIN] / highMass;
                w[MorphCatalog.IDX_MOUNTAIN] -= take * mountainShare;
                w[MorphCatalog.IDX_PLATEAU] -= take * (1.0 - mountainShare);
                // 拉回的质量给低地丘陵：裂谷两侧是缓坡丘陵，不是纯平原
                redistributeToLowlands(w, take);
            }
        }

        MorphLandField.normalize(w);
    }

    /**
     * 板内压山：构造越弱，越把基线山地权重换成丘陵。
     *
     * <p>只动「山地 → 丘陵」这一对，保留平原/阶地的既有分布，
     * 因此不会把内陆变成一片同质丘陵。</p>
     */
    private static void dampInteriorMountains(double[] w, double beltStrength) {
        double interior = 1.0 - smoothstep(INTERIOR_BELT_LO, INTERIOR_BELT_HI, beltStrength);
        if (interior <= 0.0) return;
        double mountainMass = w[MorphCatalog.IDX_MOUNTAIN];
        if (mountainMass <= 1e-9) return;
        double take = mountainMass * INTERIOR_MOUNTAIN_DAMP * interior;
        w[MorphCatalog.IDX_MOUNTAIN] -= take;
        // 迁到丘陵（3/4 两条），保持和不变
        w[3] += take * 0.5;
        w[4] += take * 0.5;
    }

    private static double smoothstep(double lo, double hi, double v) {
        double t = (v - lo) / Math.max(1e-9, hi - lo);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lowlandMass(double[] w) {
        double sum = 0.0;
        for (int i = 0; i < MorphCatalog.IDX_PLATEAU; i++) {
            sum += w[i];
        }
        return sum;
    }

    private static void removeFromLowlands(double[] w, double lowMass, double take) {
        for (int i = 0; i < MorphCatalog.IDX_PLATEAU; i++) {
            if (w[i] > 0.0) {
                w[i] -= w[i] / lowMass * take;
            }
        }
    }

    /** 把质量按低地既有份额还回去；丘陵条目份额加倍（裂谷两侧是丘陵，不是纯平原）。 */
    private static void redistributeToLowlands(double[] w, double mass) {
        double total = 0.0;
        for (int i = 0; i < MorphCatalog.IDX_PLATEAU; i++) {
            total += w[i] * lowlandBias(i);
        }
        if (total <= 1e-12) {
            // 低地已全空：直接补到两个丘陵条目，Σ 仍守恒
            w[3] += mass * 0.5;
            w[4] += mass * 0.5;
            return;
        }
        for (int i = 0; i < MorphCatalog.IDX_PLATEAU; i++) {
            w[i] += mass * (w[i] * lowlandBias(i) / total);
        }
    }

    /** 低地条目分配偏置：丘陵（3/4）加倍。 */
    private static double lowlandBias(int entryIndex) {
        return entryIndex == 3 || entryIndex == 4 ? 2.0 : 1.0;
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }
}
