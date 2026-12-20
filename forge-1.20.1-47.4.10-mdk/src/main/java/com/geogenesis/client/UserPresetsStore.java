package com.geogenesis.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 用户自定义预设存储（单例）——<b>每预设一个 JSON 文件</b>（参考 FreeTerraForged 的
 * {@code config/rtf/presets} 做法，2026-12-16 升级）。
 *
 * <h2>文件布局</h2>
 * <pre>
 *   config/geogenesis/presets/&lt;id&gt;.json   单个 UserPreset（含 name/description/values/lastModified/schemaVersion）
 *   config/geogenesis/exports/            导出目录（由 PresetsPanel「导出」写入）
 *   config/geogenesis/user_presets.json   旧版单文件列表；首次加载时自动迁移并重命名为 .migrated
 * </pre>
 *
 * <h2>为什么拆文件</h2>
 * <ul>
 *   <li>与参考项目一致：单个预设可分享/备份/手改，坏一个不连坐全部；</li>
 *   <li>文件名用稳定 id（不含中文/特殊字符），改名不搬文件，不会出现文件系统非法名；</li>
 *   <li>旧的单文件自动迁移并保留备份，不丢用户已有预设。</li>
 * </ul>
 */
public final class UserPresetsStore {

    private static final Logger LOGGER = LogManager.getLogger("geogenesis");
    private static final Path BASE_DIR = Path.of("config/geogenesis");
    private final Path dirBase;
    private final Path dirPresets;
    private final Path dirExports;
    private final Path fileLegacy;
    private static final Type LEGACY_LIST_TYPE = new TypeToken<List<UserPreset>>() {}.getType();

    /** 预设文件 schema 版本：增删配置键后可据此识别旧文件。 */
    public static final int SCHEMA_VERSION = 1;
    /** 预设名称最大长度（字符）。 */
    public static final int MAX_NAME_LEN = 40;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static UserPresetsStore INSTANCE;

    private final List<UserPreset> presets = new ArrayList<>();

    /** 用户预设：id + 名称 + 描述(可空) + 字段名→字符串值 + 修改时间 + schema 版本。 */
    public static class UserPreset {
        public String id;
        public String name;
        public String description;
        public Map<String, String> values;
        public long lastModified;
        public int schemaVersion;

        public UserPreset() {
        }

        public UserPreset(String id, String name, Map<String, String> values) {
            this.id = id;
            this.name = name;
            this.values = values;
            this.lastModified = System.currentTimeMillis();
            this.schemaVersion = SCHEMA_VERSION;
        }

        public String id() { return id; }
        public String name() { return name; }
        public String description() { return description; }
        public Map<String, String> values() { return values == null ? Map.of() : values; }
        public long lastModified() { return lastModified; }
        public int schemaVersion() { return schemaVersion; }
    }

    private UserPresetsStore(Path baseDir) {
        this.dirBase = baseDir;
        this.dirPresets = baseDir.resolve("presets");
        this.dirExports = baseDir.resolve("exports");
        this.fileLegacy = baseDir.resolve("user_presets.json");
        migrateLegacyIfNeeded();
        loadAll();
    }

    /** 探针/测试用：独立目录实例（不碰真实 config 目录）。 */
    public UserPresetsStore(Path baseDir, boolean isolated) {
        this(baseDir);
    }

    public static synchronized UserPresetsStore getInstance() {
        if (INSTANCE == null) INSTANCE = new UserPresetsStore(BASE_DIR);
        return INSTANCE;
    }

    /** 预设目录（打开目录用）。 */
    public static Path presetsDir() { return BASE_DIR.resolve("presets"); }

    /** 导出目录（导出预设用）。 */
    public static Path exportsDir() { return BASE_DIR.resolve("exports"); }

    /** 返回当前所有用户预设（排序：修改时间升序，新在上/后）。 */
    public synchronized List<UserPreset> list() {
        List<UserPreset> out = new ArrayList<>(presets);
        out.sort(Comparator.comparingLong(UserPreset::lastModified)
                .thenComparing(p -> p.name() == null ? "" : p.name()));
        return out;
    }

    /** 重新扫描磁盘（导入/外部改动后可用）。 */
    public synchronized void reload() {
        migrateLegacyIfNeeded();
        loadAll();
    }

    /**
     * 名称校验（统一入口：UI 实时校验与此处最终校验共用）。
     *
     * @param raw       用户输入
     * @param excludeId 查重时排除的预设 id（重命名自身时为该 id）
     * @return 错误说明；合法返回 {@code null}
     */
    public synchronized String validateName(String raw, String excludeId) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) return "名称不能为空";
        if (name.length() > MAX_NAME_LEN) return "名称过长（最多 " + MAX_NAME_LEN + " 字符）";
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch < 0x20 || ch == 0x7f) return "名称含控制字符";
            if ("\\/:*?\"<>|".indexOf(ch) >= 0) return "名称不能包含 \\ / : * ? \" < > |";
        }
        for (UserPreset p : presets) {
            if (p.id != null && p.id.equals(excludeId)) continue;
            if (p.name != null && p.name.equalsIgnoreCase(name)) return "名称已存在";
        }
        return null;
    }

    /** 新建用户预设（名称非法/重名抛 IllegalArgumentException）。 */
    public synchronized UserPreset create(String name, Map<String, Object> values) {
        String err = validateName(name, null);
        if (err != null) throw new IllegalArgumentException(err);
        UserPreset p = new UserPreset(newId(), name.trim(), stringify(values));
        p.lastModified = System.currentTimeMillis();
        p.schemaVersion = SCHEMA_VERSION;
        presets.add(p);
        savePreset(p);
        LOGGER.info("Created user preset '{}' ({} params)", p.name, p.values.size());
        return p;
    }

    /** 用当前配置覆盖某个已存在预设（保留 id 与名称，仅刷新值与修改时间）。 */
    public synchronized boolean overwrite(String id, Map<String, Object> values) {
        UserPreset p = find(id);
        if (p == null) return false;
        p.values = stringify(values);
        p.lastModified = System.currentTimeMillis();
        p.schemaVersion = SCHEMA_VERSION;
        savePreset(p);
        LOGGER.info("Overwrote user preset '{}' ({} params)", p.name, p.values.size());
        return true;
    }

    /** 按 id 删除一个预设（同时删文件）。 */
    public synchronized boolean delete(String id) {
        UserPreset p = find(id);
        if (p == null) return false;
        presets.remove(p);
        try {
            Files.deleteIfExists(fileOf(id));
        } catch (IOException e) {
            LOGGER.warn("Failed to delete preset file {}: {}", id, e.getMessage());
        }
        LOGGER.info("Deleted user preset {} ('{}')", id, p.name);
        return true;
    }

    /** 重命名（名称非法/重名返回 false，由 UI 提示具体原因）。 */
    public synchronized boolean rename(String id, String newName) {
        UserPreset p = find(id);
        if (p == null) return false;
        String err = validateName(newName, id);
        if (err != null) return false;
        p.name = newName.trim();
        p.lastModified = System.currentTimeMillis();
        savePreset(p);
        LOGGER.info("Renamed user preset {} -> '{}'", id, p.name);
        return true;
    }

    /** 复制一个预设（自动避让重名；来源不存在返回 null）。 */
    public synchronized String duplicate(String id, String requestedName) {
        UserPreset src = find(id);
        if (src == null) return null;
        String base = requestedName == null ? "" : requestedName.trim();
        if (base.isEmpty()) base = src.name == null || src.name.isBlank() ? "preset" : src.name;
        String name = uniqueName(base);
        UserPreset copy = new UserPreset(newId(), name,
                new LinkedHashMap<>(src.values == null ? Map.of() : src.values));
        copy.description = src.description;
        copy.lastModified = System.currentTimeMillis();
        copy.schemaVersion = SCHEMA_VERSION;
        presets.add(copy);
        savePreset(copy);
        LOGGER.info("Copied user preset {} -> '{}'", id, name);
        return name;
    }

    /**
     * 导出一个预设到 {@code config/geogenesis/exports/<安全名称>.json}。
     *
     * @return 导出文件路径；预设不存在或写失败返回 {@code null}
     */
    public synchronized Path exportPreset(String id) {
        UserPreset p = find(id);
        if (p == null) return null;
        try {
            Files.createDirectories(dirExports);
            String fileBase = sanitizeFileName(p.name == null || p.name.isBlank() ? "preset" : p.name);
            Path out = dirExports.resolve(fileBase + ".json");
            Files.writeString(out, GSON.toJson(p), StandardCharsets.UTF_8);
            LOGGER.info("Exported user preset '{}' -> {}", p.name, out);
            return out;
        } catch (Exception e) {
            LOGGER.warn("Failed to export preset {}: {}", id, e.getMessage());
            return null;
        }
    }

    /** 文件名安全化（保留中文，替换 Windows 非法字符；避免空名与尾随点）。 */
    public static String sanitizeFileName(String name) {
        String s = name == null ? "" : name.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_");
        while (s.endsWith(".") || s.endsWith(" ")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty()) s = "preset";
        if (s.length() > 60) s = s.substring(0, 60);
        return s;
    }

    // ------------------------------------------------------------------ 内部

    private UserPreset find(String id) {
        for (UserPreset p : presets) {
            if (p.id != null && p.id.equals(id)) return p;
        }
        return null;
    }

    private String uniqueName(String base) {
        String candidate = base;
        int n = 2;
        while (hasName(candidate, null)) candidate = base + " (" + n++ + ")";
        return candidate;
    }

    private boolean hasName(String name, String excludeId) {
        for (UserPreset p : presets) {
            if (p.id != null && p.id.equals(excludeId)) continue;
            if (p.name != null && p.name.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static String newId() {
        return "p_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static Map<String, String> stringify(Map<String, Object> values) {
        Map<String, String> str = new LinkedHashMap<>();
        if (values == null) return str;
        for (Map.Entry<String, Object> e : values.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                str.put(e.getKey(), String.valueOf(e.getValue()));
            }
        }
        return str;
    }

    private Path fileOf(String id) {
        return dirPresets.resolve(id + ".json");
    }

    private void savePreset(UserPreset p) {
        try {
            Files.createDirectories(dirPresets);
            Path target = fileOf(p.id);
            Path tmp = dirPresets.resolve(p.id + ".json.tmp");
            Files.writeString(tmp, GSON.toJson(p), StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOGGER.warn("Failed to save user preset '{}': {}", p.name, e.getMessage());
        }
    }

    private void loadAll() {
        presets.clear();
        if (!Files.isDirectory(dirPresets)) return;
        try (Stream<Path> files = Files.list(dirPresets)) {
            files.filter(f -> f.getFileName().toString().endsWith(".json"))
                    .forEach(f -> {
                        try {
                            String txt = Files.readString(f, StandardCharsets.UTF_8);
                            UserPreset p = GSON.fromJson(txt, UserPreset.class);
                            if (p == null || p.id == null || p.name == null || p.values == null) {
                                LOGGER.warn("Skip invalid preset file {}", f);
                                return;
                            }
                            if (p.schemaVersion <= 0) p.schemaVersion = SCHEMA_VERSION;
                            // 文件即事实源：id 以文件内为准，但必须与文件名一致，避免重复加载
                            String stem = f.getFileName().toString().replaceFirst("\\.json$", "");
                            if (!stem.equals(p.id)) {
                                LOGGER.warn("Preset file {} id mismatch ({}); skip", f, p.id);
                                return;
                            }
                            presets.add(p);
                        } catch (Exception e) {
                            LOGGER.warn("Failed to read preset file {}: {}", f, e.getMessage());
                        }
                    });
        } catch (IOException e) {
            LOGGER.warn("Failed to scan presets folder: {}", e.getMessage());
        }
    }

    /** 旧版单文件（config/geogenesis/user_presets.json）→ 每文件迁移，并保留 .migrated 备份。 */
    private void migrateLegacyIfNeeded() {
        if (!Files.isRegularFile(fileLegacy)) return;
        try {
            String txt = Files.readString(fileLegacy, StandardCharsets.UTF_8);
            List<UserPreset> legacy = GSON.fromJson(txt, LEGACY_LIST_TYPE);
            int migrated = 0;
            Files.createDirectories(dirPresets);
            if (legacy != null) {
                for (UserPreset p : legacy) {
                    if (p == null || p.name == null || p.values == null) continue;
                    if (p.id == null || p.id.isBlank() || !p.id.matches("[A-Za-z0-9_\\-]+")) {
                        p.id = newId();
                    }
                    Path f = fileOf(p.id);
                    if (Files.exists(f)) continue;
                    if (p.schemaVersion <= 0) p.schemaVersion = SCHEMA_VERSION;
                    if (p.lastModified <= 0) p.lastModified = System.currentTimeMillis();
                    Files.writeString(f, GSON.toJson(p), StandardCharsets.UTF_8);
                    migrated++;
                }
            }
            Path backup = dirBase.resolve("user_presets.json.migrated");
            if (Files.exists(backup)) {
                backup = dirBase.resolve("user_presets.json.migrated." + System.currentTimeMillis());
            }
            Files.move(fileLegacy, backup, StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("Migrated {} legacy user preset(s) to per-file storage; backup at {}",
                    migrated, backup);
        } catch (Exception e) {
            LOGGER.warn("Legacy preset migration failed (old file kept): {}", e.getMessage());
        }
    }
}
