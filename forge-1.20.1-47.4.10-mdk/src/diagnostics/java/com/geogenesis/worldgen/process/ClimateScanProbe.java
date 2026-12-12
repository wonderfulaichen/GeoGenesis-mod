package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 扫描种子里的干/湿陆地，给 W1 降水→侵蚀 A/B 选窗口。只读气候，不改产出。 */
public final class ClimateScanProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    public static void main(String[] args) throws Exception {
        int step = args.length > 0 ? Integer.parseInt(args[0]) : 500;
        int span = args.length > 1 ? Integer.parseInt(args[1]) : 20000;
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, HeightProfile.v2());
            record P(double x, double z, double precip) { }
            List<P> dry = new ArrayList<>(), wet = new ArrayList<>();
            for (int x = -span; x <= span; x += step) {
                for (int z = -span; z <= span; z += step) {
                    var b = ctx.sampleBase(x, z);
                    if (b.eB() <= 0.02) continue;
                    double p = ctx.samplePrecip(x, z);
                    (p < 0.22 ? dry : wet).add(new P(x, z, p));
                }
            }
            dry.sort((a, b) -> Double.compare(a.precip, b.precip));
            wet.sort((a, b) -> Double.compare(b.precip, a.precip));
            System.out.printf(Locale.ROOT, "step=%d span=%d dry=%d wet=%d%n", step, span, dry.size(), wet.size());
            System.out.println("DRY (x,z,precip):");
            for (int i = 0; i < Math.min(12, dry.size()); i++) {
                P p = dry.get(i);
                System.out.printf(Locale.ROOT, "  %d,%d,%.3f%n", (int) p.x, (int) p.z, p.precip);
            }
            System.out.println("WET (x,z,precip):");
            for (int i = 0; i < Math.min(8, wet.size()); i++) {
                P p = wet.get(i);
                System.out.printf(Locale.ROOT, "  %d,%d,%.3f%n", (int) p.x, (int) p.z, p.precip);
            }
        }
        System.out.println("CLIMATE SCAN PASS");
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "climate-scan-probe", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:climate-scan", profile);
        return new ProcessContext(def);
    }
}
