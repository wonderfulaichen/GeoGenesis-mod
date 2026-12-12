package com.geogenesis.worldgen.surface;

import com.geogenesis.worldgen.terrain.RockType;

/**
 * S2.1 风化供料场：由气候 + 岩性给出<b>稳态风化层潜力</b>（不写高度）。
 *
 * <p>物理风化（冻融主导）：冷 + 有湿气 ⇒ 裂隙破碎；
 * 化学风化：仅碳酸盐岩（石灰岩）在暖湿条件下溶蚀，产生溶质潜力与黏土残余。
 * 其他岩性首版只做物理风化，避免把“硅酸盐化学风化”未经标定地塞进地形。</p>
 *
 * <p><b>不是时间模拟</b>：本场给的是当前气候/岩性下“可维持的风化层厚度”和粒度潜力，
 * 供 S2.2 水蚀消费；不声明质量通量速率。确定性：无随机、无全局统计。</p>
 */
public final class WeatheringField {
    private WeatheringField() {}

    /** 软岩最大风化层厚度（块当量）；硬岩按 resistance 收缩。 */
    private static final double MAX_REGOLITH_BLOCKS = 9.0;
    /** 即使最硬岩石也有薄风化层。 */
    private static final double BASE_REGOLITH_BLOCKS = 2.0;
    /** 物理/化学对总潜力的权重（首版标定值，非参考项目数值）。 */
    private static final double PHYSICAL_WEIGHT = 0.65;
    private static final double CHEMICAL_WEIGHT = 0.55;

    /**
     * S2.5e 干旱风成供沙（实验臂，默认关）：{@code -Dgeogenesis.drySandSupply=true}。
     *
     * <p>把“荒漠的沙从哪来”做成<b>岩性驱动的数据规则</b>：干区由砂质基岩（
     * {@link RockType#sandYield()}）补一层风选砂席；湿区不受影响。
     * 关掉时产出与旧口径逐位一致。打开会改变侵蚀可用的风化层厚度 ⇒ 地形基线变化，
     * 需单独 A/B（identity 另加 {@code |drySand=on}，不共用缓存）。</p>
     */
    public static final boolean DRY_SAND_SUPPLY =
            "true".equals(System.getProperty("geogenesis.drySandSupply"));

    /** 干区最大风成砂席厚度＝maxRegolith × 强度（砂岩约 1.1 块，花岗 0.7，页岩 0.3）。 */
    private static final double DRY_EOLIAN_STRENGTH = 0.25;
    /** 干燥度区间（与风蚀的干湿阈值同口径，smoothstep 渐变）。 */
    private static final double DRY_P0 = 0.25, DRY_P1 = 0.60;
    /** 风选砂席的粒度组成（风把细粒带走，留下砂；黏土很少）。 */
    private static final double EOLIAN_SAND = 0.85, EOLIAN_SILT = 0.12, EOLIAN_CLAY = 0.03;

    /**
     * @param e            地面 e（≤0 视为水下，首版不产风化层）
     * @param temperature  归一化温度 [-1,1]
     * @param humidity     归一化湿度 [-1,1]
     * @param precipitation 归一化降水 [0,1.5]
     * @param rockTypeId   {@link RockType#ordinal()}；越界按 0 处理
     * @param snow         是否积雪（仅作冻融湿润的弱增益）
     */
    public static SurfaceMaterial sample(double e, double temperature, double humidity,
                                         double precipitation, int rockTypeId, boolean snow) {
        RockType rock = rock(rockTypeId);
        double t = clamp(temperature, -1.0, 1.0);
        double wet = clamp(0.5 + 0.5 * humidity + 0.5 * (precipitation - 0.5), 0.0, 1.0);
        double freeze = smoothstepDown(0.10, -0.30, t);
        // 干热区的热机械破碎：不能只靠冻融，否则暖区全为 0。
        double thermal = (1.0 - wet) * clamp(1.0 - Math.abs(t), 0.0, 1.0) * 0.35;
        double physical = freeze * wet + thermal + (snow ? 0.05 : 0.0);
        double warmWet = clamp((t + 1.0) * 0.5, 0.0, 1.0)
                * clamp(precipitation / 0.8, 0.0, 1.0);
        // 碳酸盐溶蚀快；硅酸盐水解慢但普遍存在（暖湿区必须有基线风化层）。
        double chemical = rock == RockType.LIMESTONE ? warmWet : warmWet * 0.50;
        double potential = clamp(PHYSICAL_WEIGHT * physical + CHEMICAL_WEIGHT * chemical, 0.0, 1.0);
        double maxRegolith = BASE_REGOLITH_BLOCKS
                + (MAX_REGOLITH_BLOCKS - BASE_REGOLITH_BLOCKS) * (1.0 - rock.resistance());
        double regolith = e > 0.0 ? maxRegolith * potential : 0.0;

        double[] fresh = freshGrains(rock);
        double gravel = fresh[0], sand = fresh[1], silt = fresh[2], clay = fresh[3];
        // 化学溶蚀把粗粒残余转向细粒：溶得越多，黏土/粉砂份额越高。
        double shift = chemical * 0.5;
        double removed = (gravel + sand) * shift;
        gravel *= 1.0 - shift;
        sand *= 1.0 - shift;
        silt += removed * 0.45;
        clay += removed * 0.55;
        double sum = gravel + sand + silt + clay;
        if (sum > 0.0) { gravel /= sum; sand /= sum; silt /= sum; clay /= sum; }

        // S2.5e 干区风成砂席：按厚度加权并入（基岩砂产率 × 干燥度），粒度按风选。
        double eolian = e > 0.0 ? maxRegolith * dryEolian(precipitation, rock) : 0.0;
        if (eolian > 0.0) {
            double total = regolith + eolian;
            sand = (sand * regolith + EOLIAN_SAND * eolian) / total;
            silt = (silt * regolith + EOLIAN_SILT * eolian) / total;
            clay = (clay * regolith + EOLIAN_CLAY * eolian) / total;
            gravel = gravel * regolith / total;
            regolith = total;
        }

        return new SurfaceMaterial(regolith, sand, silt, clay, gravel, chemical * 0.8);
    }

    /** 干区风成供沙强度：干燥度 × 岩性砂产率 × 强度；湿区为 0（旧口径）。 */
    private static double dryEolian(double precipitation, RockType rock) {
        if (!DRY_SAND_SUPPLY) return 0.0;
        return (1.0 - smoothstep(DRY_P0, DRY_P1, precipitation))
                * rock.sandYield() * DRY_EOLIAN_STRENGTH;
    }

    /**
     * 基岩破碎后的粒度表：下标 = {@link RockType#ordinal()}，返回 {砾, 砂, 粉砂, 黏土} 份额。
     * 化学风化的细粒偏移之前的「新鲜碎屑」；W1-B 粒度账本在基岩被蚀穿时按它取料。
     */
    private static final double[][] FRESH = buildFreshTable();

    private static double[][] buildFreshTable() {
        RockType[] all = RockType.values();
        double[][] table = new double[all.length][];
        for (RockType rock : all) {
            table[rock.ordinal()] = switch (rock) {
                case GNEISS, GRANITE -> new double[]{0.30, 0.40, 0.20, 0.10};
                case SCHIST -> new double[]{0.20, 0.30, 0.30, 0.20};
                case SANDSTONE -> new double[]{0.05, 0.65, 0.20, 0.10};
                case SHALE -> new double[]{0.00, 0.10, 0.45, 0.45};
                case LIMESTONE -> new double[]{0.05, 0.15, 0.25, 0.55};
                case BASALT, ANDESITE -> new double[]{0.15, 0.25, 0.30, 0.30};
            };
        }
        return table;
    }

    /** 基岩新鲜碎屑的粒度份额 {砾, 砂, 粉砂, 黏土}；越界的岩性号按 0 号处理。只读，不要改。 */
    public static double[] freshGrains(RockType rock) {
        return FRESH[Math.max(0, Math.min(FRESH.length - 1, rock.ordinal()))];
    }

    /** 整张新鲜碎屑粒度表（下标 = 岩性 ordinal）。给粒度账本按格取料用；只读，不要改。 */
    public static double[][] freshTable() { return FRESH; }

    private static RockType rock(int id) {
        RockType[] all = RockType.values();
        return id >= 0 && id < all.length ? all[id] : all[0];
    }

    /** 递减 smoothstep：x≤lo 返回 1，x≥hi 返回 0。 */
    private static double smoothstepDown(double hi, double lo, double x) {
        return 1.0 - smoothstep(lo, hi, x);
    }

    private static double smoothstep(double e0, double e1, double x) {
        double t = clamp((x - e0) / Math.max(1e-9, e1 - e0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
