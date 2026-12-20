package com.geogenesis.worldgen.terrain;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.geogenesis.config.GameConfigSnapshot;
import com.geogenesis.config.GeoGenesisConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 读取当前游戏配置的只读快照，供地形诊断使用。 */
public final class TerrainProbeConfig implements AutoCloseable {
    private static final Path CONFIG_PATH = Path.of("run/config/geogenesis-common.toml")
            .toAbsolutePath().normalize();
    private static final int WORLD_MIN_Y = -64;
    private static final int WORLD_MAX_Y = 320;
    private static final int WORLD_SEA_LEVEL = 63;
    private static final double LAND_BASE_BLOCKS = WORLD_MAX_Y - WORLD_SEA_LEVEL;
    private static final double SEA_BASE_BLOCKS = WORLD_SEA_LEVEL - WORLD_MIN_Y;

    private final GameConfigSnapshot snapshot;
    private final TerrainParams params;

    private TerrainProbeConfig(GameConfigSnapshot snapshot) {
        this.snapshot = snapshot;
        this.params = snapshot.params();
    }

    public static TerrainProbeConfig openDefault() throws IOException {
        try {
            return new TerrainProbeConfig(GameConfigSnapshot.open(CONFIG_PATH));
        } catch (IOException mismatch) {
            // 用户 toml 的注释/值可能与当前 SPEC 不一致（常见：改过配置注释后未重新生成）。
            // 复制到临时文件并用 Forge 自身校正，绝不改动用户配置；探针仍读到用户的实际数值。
            Path tmp = Files.createTempFile("geogenesis-probe-", ".toml");
            Files.copy(CONFIG_PATH, tmp, StandardCopyOption.REPLACE_EXISTING);
            try (CommentedFileConfig cfg = CommentedFileConfig.of(tmp, TomlFormat.instance())) {
                cfg.load();
                GeoGenesisConfig.SPEC.correct(cfg, (a, p, o, n) -> { }, (a, p, o, n) -> { });
                cfg.save();
            }
            return new TerrainProbeConfig(GameConfigSnapshot.open(tmp));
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
                snapshot.sha256(), seedDescription);
        System.out.printf("[probe-config] HS=%.3f continentScale=%.1f FBM-persistence=%.3f "
                        + "peakFraction=%.3f snowLine=%.3f verticalScale=%.3f%n",
                params.horizontalScale(), params.continentScale(), params.continentFbmPersistence(),
                params.peakHeightFraction(), params.snowLine(), params.verticalScale());
        System.out.printf("[probe-config] config erosionEnabled=%s riverEnabled=%s; "
                        + "diagnostics sample base B only%n",
                snapshot.erosionEnabled(), snapshot.riverEnabled());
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
        snapshot.close();
    }
}
