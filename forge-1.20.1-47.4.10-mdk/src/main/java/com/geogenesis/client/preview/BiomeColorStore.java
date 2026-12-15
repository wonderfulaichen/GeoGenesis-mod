package com.geogenesis.client.preview;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 群系预览调色的客户端持久化（参考 yardsite 的 {@code SiteEditorPrefs}）。
 *
 * <p>只影响预览/沙盘的群系颜色，<b>不改世界生成、不改群系本身</b>。
 * 存到 {@code config/geogenesis/biome_colors.json}，按 {@code BiomeClass.ordinal}
 * 记录（避免加载时触碰 MC 注册表）；改完即时生效，下次进入仍在。</p>
 */
public final class BiomeColorStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static boolean loaded;

    private BiomeColorStore() {
    }

    private static Path file() {
        Path p1 = Path.of("config", "geogenesis", "biome_colors.json");
        // 正式运行：工作目录就是游戏目录，config/ 已存在
        if (Files.isDirectory(p1.getParent().getParent())) return p1;
        // 开发环境：MC 配置目录在 run/config
        Path p2 = Path.of("run", "config", "geogenesis", "biome_colors.json");
        if (Files.isDirectory(p2.getParent().getParent())) return p2;
        return p1;
    }

    /** 首次使用前读入并应用到 {@link GeoPalette}；文件缺失/损坏时保持默认色。 */
    public static void loadIntoPalette() {
        if (loaded) return;
        loaded = true;
        Path f = file();
        if (!Files.isRegularFile(f)) return;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return;
            JsonElement colors = root.getAsJsonObject().get("biomeColors");
            if (colors == null || !colors.isJsonObject()) return;
            GeoPalette.clearAllBiomeColors();
            for (Map.Entry<String, JsonElement> e : colors.getAsJsonObject().entrySet()) {
                try {
                    int id = Integer.parseInt(e.getKey());
                    String hex = e.getValue().getAsString().replace("#", "").trim();
                    int rgb = Integer.parseUnsignedInt(hex, 16) & 0xFFFFFF;
                    GeoPalette.setBiomeColor(id, rgb);
                } catch (RuntimeException ignored) {
                    // 单条损坏不影响其余条目
                }
            }
        } catch (Exception ignored) {
            // 文件损坏时保持默认配色，不阻断配置屏
        }
    }

    /** 写入一个群系的自定义色并落盘。 */
    public static void set(int biomeId, int rgb) {
        loadIntoPalette();
        GeoPalette.setBiomeColor(biomeId, rgb);
        save();
    }

    /** 恢复一个群系原色并落盘。 */
    public static void clear(int biomeId) {
        loadIntoPalette();
        GeoPalette.clearBiomeColor(biomeId);
        save();
    }

    /** 全部恢复原色并落盘。 */
    public static void clearAll() {
        loadIntoPalette();
        GeoPalette.clearAllBiomeColors();
        save();
    }

    /** 把当前调色快照落盘（拖拽松手/按钮点击后调用）。 */
    public static void persist() {
        save();
    }

    private static void save() {
        JsonObject root = new JsonObject();
        JsonObject colors = new JsonObject();
        for (Map.Entry<Integer, Integer> e : GeoPalette.biomeColorOverridesSnapshot().entrySet()) {
            colors.addProperty(String.valueOf(e.getKey()),
                    String.format(java.util.Locale.ROOT, "%06X", e.getValue() & 0xFFFFFF));
        }
        root.add("biomeColors", colors);
        Path f = file();
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // 写盘失败不阻断交互
        }
    }
}
