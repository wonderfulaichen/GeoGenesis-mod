package com.geogenesis.worldgen.process;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainProbeConfig;

import java.security.MessageDigest;
import java.util.HexFormat;

/** A/B 用：对固定 owner 的 ParticleTile delta 做逐位 SHA-256（不引用 W0 账本 API）。 */
public final class ErosionDeltaHashProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    /** no-op trace：证明 Phase 0 观测接缝开/关逐位相同。 */
    private static final com.geogenesis.worldgen.erosion.DropTrace NOOP =
            (a, b, c, d, e, f, g, h, i, j, k, l, m, n, o) -> { };

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        String profileId = a.length >= 1 ? a[0] : HeightProfile.V2_ID;
        int ox0 = a.length >= 2 ? Integer.parseInt(a[1]) : 44976;
        int oz0 = a.length >= 3 ? Integer.parseInt(a[2]) : -4128;
        int nx = a.length >= 4 ? Integer.parseInt(a[3]) : 3;
        int nz = a.length >= 5 ? Integer.parseInt(a[4]) : 3;
        boolean traced = Boolean.getBoolean("geogenesis.dropTrace");
        HeightProfile profile = HeightProfile.fromId(profileId);
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            ProcessContext ctx = context(config, profile);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder rows = new StringBuilder();
            for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
                TileGeometry.Owner owner = new TileGeometry.Owner(ox0 + x * 48, oz0 + z * 48);
                ParticleTile tile = traced
                        ? ParticleTile.buildTraced(ctx, owner, () -> false, null, NOOP)
                        : ParticleTile.build(ctx, owner, () -> false, "ab=hash");
                int x0 = owner.originX(), z0 = owner.originZ();
                for (int j = 0; j < 128; j++) for (int i = 0; i < 128; i++) {
                    md.update((byte) Float.floatToRawIntBits(tile.at(x0 + i, z0 + j)));
                }
                rows.append(owner.x()).append(',').append(owner.z()).append(';');
            }
            System.out.println("profile=" + profileId + " traced=" + traced + " owners=" + rows);
            System.out.println("deltaSha=" + HexFormat.of().formatHex(md.digest()));
        }
    }

    private static ProcessContext context(TerrainProbeConfig config, HeightProfile profile) {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        var def = new ProcessContext.Definition(SEED, "ab-hash", config.params(),
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "probe:ab", profile);
        return new ProcessContext(def);
    }
}
