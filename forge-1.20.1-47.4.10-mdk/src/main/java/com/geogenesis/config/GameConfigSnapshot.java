package com.geogenesis.config;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * 运行层配置快照：把 {@code geogenesis-common.toml} 装载进 {@link GeoGenesisConfig#SPEC}，
 * 再用与游戏内完全相同的 {@link GeoGenesisConfig#buildParams()} 解析参数。
 *
 * <p><b>为什么要单独抽出来</b>：独立预览窗口（{@code runPreview}）不启动 Forge，
 * 旧实现用 {@code GeoGenesisConfig.INSTANCE.defaultParams()} 读 spec 默认值，
 * 用户改过的 TOML 完全不生效 ⇒ 同一 seed 下独立窗口与游戏内配置屏看到的不是同一套参数。
 * 本类把诊断探针里已经验证过的装载方式上提到 main，供探针与独立窗口共用。</p>
 *
 * <p><b>作用域</b>：{@code SPEC.setConfig(...)} 是进程级全局状态，只在独立进程
 * （探针 / runPreview）里使用；游戏内仍由 Forge 自己装载配置，不受影响。</p>
 */
public final class GameConfigSnapshot implements AutoCloseable {
    private final Path path;
    private final String sha256;
    private final CommentedFileConfig config;
    private final TerrainParams params;
    private final boolean erosionEnabled;
    private final boolean riverEnabled;

    private GameConfigSnapshot(Path path, String sha256, CommentedFileConfig config,
                               TerrainParams params, boolean erosionEnabled, boolean riverEnabled) {
        this.path = path;
        this.sha256 = sha256;
        this.config = config;
        this.params = params;
        this.erosionEnabled = erosionEnabled;
        this.riverEnabled = riverEnabled;
    }

    /**
     * 从指定 TOML 装载配置。文件不存在或与 {@link GeoGenesisConfig#SPEC} 不匹配时抛
     * {@link IOException}，调用方应回退到 {@link GeoGenesisConfig#defaultParams()} 并明确标注。
     */
    public static GameConfigSnapshot open(Path configPath) throws IOException {
        Path path = configPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new IOException("Game config not found: " + path);
        }
        CommentedFileConfig cfg = CommentedFileConfig.of(path, TomlFormat.instance());
        try {
            cfg.load();
            if (!GeoGenesisConfig.SPEC.isCorrect(cfg)) {
                throw new IOException("Game config does not match GeoGenesisConfig: " + path);
            }
            GeoGenesisConfig.SPEC.setConfig(cfg);
            TerrainParams params = GeoGenesisConfig.INSTANCE.buildParams();
            boolean erosion = GeoGenesisConfig.INSTANCE.erosionEnabled.get();
            boolean rivers = GeoGenesisConfig.INSTANCE.riverEnabled.get();
            String hash = HexFormat.of().formatHex(sha256(Files.readAllBytes(path)));
            return new GameConfigSnapshot(path, hash, cfg, params, erosion, rivers);
        } catch (Throwable failure) {
            cfg.close();
            if (failure instanceof IOException io) throw io;
            if (failure instanceof RuntimeException runtime) throw runtime;
            throw new IOException("Failed to load game config: " + path, failure);
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public Path path() { return path; }
    public String sha256() { return sha256; }
    public TerrainParams params() { return params; }
    public boolean erosionEnabled() { return erosionEnabled; }
    public boolean riverEnabled() { return riverEnabled; }

    @Override
    public void close() {
        config.close();
    }
}
