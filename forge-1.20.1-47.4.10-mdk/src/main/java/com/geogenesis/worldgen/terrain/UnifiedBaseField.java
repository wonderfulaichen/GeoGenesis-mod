package com.geogenesis.worldgen.terrain;

/** Combines independent background relief with continuous lithosphere properties. */
public final class UnifiedBaseField {

    private final BackgroundReliefField background;
    private final CrustPropertyField crust;

    public UnifiedBaseField(long seed, TerrainParams params) {
        background = new BackgroundReliefField(seed);
        crust = new CrustPropertyField(seed, params);
    }

    public Sample sample(double x, double z) {
        CrustPropertyField.Sample properties = crust.sample(x, z);
        double h0 = background.sample(x, z);
        CrustField.BaseSample base = CrustField.base(properties, h0);
        return new Sample(properties, h0, base.crustE(), base.eBase());
    }

    public CrustPropertyField.Sample crustProperties(double x, double z) {
        return crust.sample(x, z);
    }

    public double backgroundRelief(double x, double z) {
        return background.sample(x, z);
    }

    public record Sample(CrustPropertyField.Sample properties, double backgroundE,
                         double crustE, double eBase) {
        /**
         * ★ 2026-12-03：替换 {@code eBase}，其余分量不变。
         *
         * <p>用途：整体层可插拔（{@code BaseTerrainProvider}）。V2 的基底实现
         * 只替换 {@code eBase} 这一项，{@code properties}（陆壳占比/厚度/密度）
         * 仍走生产 —— 局部地貌（Morph）依赖 properties，而用户口径是
         * 「局部由地形类型决定」，不该被整体层替换牵连。</p>
         */
        public Sample withEBase(double newEBase) {
            return new Sample(properties, backgroundE, crustE, newEBase);
        }
    }
}
