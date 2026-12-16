package com.geogenesis.config;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 一次性工具：用 Forge 自己的 spec 校正 run/config 的 TOML（补齐注释/删残留键）。
 *
 * <p>只用于开发期把用户配置对齐到最新 spec；校正结果直接写回<b>固定的</b>
 * {@code run/config/geogenesis-common.toml}。不接受外部路径参数
 * （避免把写文件目标变成污点输入）。</p>
 *
 * <pre>{@code
 * gradlew runConfigAlign
 * }</pre>
 */
public final class ConfigAlignProbe {

    /** 固定目标：只允许这一个文件，杜绝路径穿越。 */
    private static final Path TARGET = Path.of("run/config/geogenesis-common.toml")
            .toAbsolutePath().normalize();

    public static void main(String[] args) throws Exception {
        if (!Files.isRegularFile(TARGET)) {
            throw new IllegalStateException("config not found: " + TARGET);
        }
        try (var cfg = com.electronwill.nightconfig.core.file.CommentedFileConfig
                .of(TARGET, com.electronwill.nightconfig.toml.TomlFormat.instance())) {
            cfg.load();
            boolean correct = GeoGenesisConfig.SPEC.isCorrect(cfg);
            System.out.println("isCorrect(before)=" + correct);
            if (!correct) {
                GeoGenesisConfig.SPEC.correct(cfg,
                        (a, p, o, n) -> System.out.println("  WRONG " + p + " : " + o + " -> " + n),
                        (a, p, o, n) -> System.out.println("  COMMENT " + p));
                cfg.save();
                System.out.println("saved");
            }
            System.out.println("isCorrect(after)=" + GeoGenesisConfig.SPEC.isCorrect(cfg));
        }
    }

    private ConfigAlignProbe() { }
}
