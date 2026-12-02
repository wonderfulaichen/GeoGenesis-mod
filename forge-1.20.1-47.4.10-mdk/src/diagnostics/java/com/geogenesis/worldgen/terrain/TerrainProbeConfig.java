package com.geogenesis.worldgen.terrain;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.geogenesis.config.GeoGenesisConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** 读取当前游戏配置的只读快照，供地形诊断使用。 */
public final class TerrainProbeConfig implements AutoCloseable {
    private static final Path CONFIG_PATH = Path.of("run/config/geogenesis-common.toml")
            .toAbsolutePath().normalize();
    private static final int WORLD_MIN_Y = -64;
    private static final int WORLD_MAX_Y = 320;
    private static final int WORLD_SEA_LEVEL = 63;
    private static final double LAND_BASE_BLOCKS = WORLD_MAX_Y - WORLD_SEA_LEVEL;
    private static final double SEA_BASE_BLOCKS = WORLD_SEA_LEVEL - WORLD_MIN_Y;

    private final String sha256;
    private final CommentedFileConfig config;
    private final TerrainParams params;
    private final boolean erosionEnabled;
    private final boolean riverEnabled;

    private TerrainProbeConfig(String sha256, CommentedFileConfig config, TerrainParams params,
                               boolean erosionEnabled, boolean riverEnabled) {
        this.sha256 = sha256;
        this.config = config;
        this.params = params;
        this.erosionEnabled = erosionEnabled;
        this.riverEnabled = riverEnabled;
    }

    public static TerrainProbeConfig openDefault() throws IOException {
        if (!Files.isRegularFile(CONFIG_PATH)) {
            throw new IOException("Current game config not found: " + CONFIG_PATH);
        }

        CommentedFileConfig cfg = CommentedFileConfig.of(CONFIG_PATH, TomlFormat.instance());
        try {
            cfg.load();
            if (!GeoGenesisConfig.SPEC.isCorrect(cfg)) {
                throw new IOException("Current game config does not match GeoGenesisConfig: " + CONFIG_PATH);
            }
            GeoGenesisConfig.SPEC.setConfig(cfg);
            TerrainParams params = GeoGenesisConfig.INSTANCE.buildParams();
            boolean erosion = GeoGenesisConfig.INSTANCE.erosionEnabled.get();
            boolean rivers = GeoGenesisConfig.INSTANCE.riverEnabled.get();
            String hash = HexFormat.of().formatHex(sha256(Files.readAllBytes(CONFIG_PATH)));
            return new TerrainProbeConfig(hash, cfg, params, erosion, rivers);
        } catch (Throwable failure) {
            cfg.close();
            if (failure instanceof IOException io) throw io;
            if (failure instanceof RuntimeException runtime) throw runtime;
            throw new IOException("Failed to load current game config: " + CONFIG_PATH, failure);
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public TerrainParams params() { return params; }

    public double heightFromE(double e) {
        if (e <= 0.0) {
            double t = Math.max(0.0, Math.min(1.0, -e));
            return WORLD_SEA_LEVEL - t * SEA_BASE_BLOCKS;
        }
        double scaled = Math.max(0.0, Math.min(1.0, e * params.verticalScale()));
        return WORLD_SEA_LEVEL + scaled * LAND_BASE_BLOCKS * params.peakHeightFraction();
    }

    public double landBlocksPerE() {
        return LAND_BASE_BLOCKS * params.peakHeightFraction() * params.verticalScale();
    }

    public double seaBlocksPerE() { return SEA_BASE_BLOCKS; }

    public void printSummary(long seed) {
        printSummary(Long.toString(seed));
    }

    public void printSummary(String seedDescription) {
        System.out.printf("[probe-config] path=%s%n", CONFIG_PATH);
        System.out.printf("[probe-config] sha256=%s seed(s)=%s terrain=morph base-B%n",
                sha256, seedDescription);
        System.out.printf("[probe-config] HS=%.3f continentScale=%.1f FBM-persistence=%.3f "
                        + "peakFraction=%.3f snowLine=%.3f verticalScale=%.3f%n",
                params.horizontalScale(), params.continentScale(), params.continentFbmPersistence(),
                params.peakHeightFraction(), params.snowLine(), params.verticalScale());
        System.out.printf("[probe-config] config erosionEnabled=%s riverEnabled=%s; "
                        + "diagnostics sample base B only%n",
                erosionEnabled, riverEnabled);
        if (params.seaLevel() != WORLD_SEA_LEVEL || params.minY() != WORLD_MIN_Y
                || params.maxY() != WORLD_MAX_Y) {
            System.out.printf("[probe-config] WARNING preview height values sea/min/max=%d/%d/%d; "
                            + "production generator uses compile-time sea/min/max=%d/%d/%d%n",
                    params.seaLevel(), params.minY(), params.maxY(),
                    WORLD_SEA_LEVEL, WORLD_MIN_Y, WORLD_MAX_Y);
        }
    }

    @Override
    public void close() {
        config.close();
    }
}
