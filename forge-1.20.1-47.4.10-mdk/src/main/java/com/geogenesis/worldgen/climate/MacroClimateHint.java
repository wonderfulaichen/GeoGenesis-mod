package com.geogenesis.worldgen.climate;

import com.geogenesis.worldgen.noise.Frequency;
import com.geogenesis.worldgen.noise.Noises;
import com.geogenesis.worldgen.noise.Simplex;
import com.geogenesis.worldgen.terrain.TerrainParams;

/**
 * 宏观气候提示（{@code temperature}/{@code humidity}，各 ∈ [−1,1]）。
 *
 * <h2>为什么单独一份</h2>
 * <p>地形类型层需要「干湿冷暖」来选配方（例如干旱山地带更偏台地/劣地观感），
 * 但完整气候链（{@code BaseWorldSampler.sample}）依赖地形高度与降水场，
 * 而地形高度又依赖类型层 ⇒ 直接调用会形成循环依赖。</p>
 *
 * <p>这里只取<b>与地形无关</b>的宏观项：纬度 + 低频温度扰动、低频湿度噪声。
 * 它和 {@code BaseWorldSampler} 用同一组种子（501/502）与同一纬度函数，
 * 因此"同一地点大致同冷热"是一致的；区别是不含海拔降温、焚风、降水回灌
 * —— 那些本来就要等地形定稿后才能算。</p>
 *
 * <p>⚠ 本类<b>不</b>是群系气候的权威来源，只作类型层的配方提示。</p>
 */
public final class MacroClimateHint {

    private final Frequency tempWarp;
    private final Frequency humidityNoise;
    private final double latitudeScale;

    public MacroClimateHint(long seed, TerrainParams params) {
        if (params == null) throw new IllegalArgumentException("params is required");
        this.latitudeScale = params.latitudeScale();
        this.tempWarp = new Frequency(new Simplex(501), 1.0 / params.tempWarpScale());
        this.humidityNoise = new Frequency(new Simplex(502), 1.0 / params.humidityScale());
        Noises.seedAll(tempWarp, seed, 0);
        Noises.seedAll(humidityNoise, seed, 0);
    }

    /** 一次取两个宏观量。纯函数。 */
    public Sample sample(double x, double z) {
        double lat = Latitude.latitude01(z, latitudeScale);
        double temperature = clamp((1.0 - 2.0 * lat) + tempWarp.compute(x, z) * 0.15);
        double humidity = clamp(humidityNoise.compute(x, z) * 0.75);
        return new Sample(temperature, humidity);
    }

    private static double clamp(double v) {
        if (!Double.isFinite(v)) return 0.0;
        return v < -1.0 ? -1.0 : (v > 1.0 ? 1.0 : v);
    }

    /** @param temperature 冷 −1 … 热 +1；@param humidity 干 −1 … 湿 +1 */
    public record Sample(double temperature, double humidity) { }
}
