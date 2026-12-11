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

        double gravel, sand, silt, clay;
        switch (rock) {
            case GNEISS, GRANITE -> { gravel = 0.30; sand = 0.40; silt = 0.20; clay = 0.10; }
            case SCHIST -> { gravel = 0.20; sand = 0.30; silt = 0.30; clay = 0.20; }
            case SANDSTONE -> { gravel = 0.05; sand = 0.65; silt = 0.20; clay = 0.10; }
            case SHALE -> { gravel = 0.00; sand = 0.10; silt = 0.45; clay = 0.45; }
            case LIMESTONE -> { gravel = 0.05; sand = 0.15; silt = 0.25; clay = 0.55; }
            case BASALT, ANDESITE -> { gravel = 0.15; sand = 0.25; silt = 0.30; clay = 0.30; }
            default -> { gravel = 0.10; sand = 0.30; silt = 0.30; clay = 0.30; }
        }
        // 化学溶蚀把粗粒残余转向细粒：溶得越多，黏土/粉砂份额越高。
        double shift = chemical * 0.5;
        double removed = (gravel + sand) * shift;
        gravel *= 1.0 - shift;
        sand *= 1.0 - shift;
        silt += removed * 0.45;
        clay += removed * 0.55;
        double sum = gravel + sand + silt + clay;
        if (sum > 0.0) { gravel /= sum; sand /= sum; silt /= sum; clay /= sum; }

        return new SurfaceMaterial(regolith, sand, silt, clay, gravel, chemical * 0.8);
    }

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
