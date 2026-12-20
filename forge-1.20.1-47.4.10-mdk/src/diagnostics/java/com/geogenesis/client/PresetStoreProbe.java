package com.geogenesis.client;

import com.geogenesis.client.preview.Preset;
import com.geogenesis.client.preview.PresetLibrary;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 用户预设存储 + 预设构造校验的行为探针（纯 Java，不启动 MC）。
 *
 * <p>验证 2026-12-16 升级后的约定：</p>
 * <ol>
 *   <li>每预设一文件（{@code config/geogenesis/presets/<id>.json}），含 schemaVersion / lastModified；</li>
 *   <li>名称实时校验（空/过长/非法字符/重名大小写不敏感）；创建重名抛异常不静默覆盖；</li>
 *   <li>overwrite 保留 id/名称刷新值；rename/duplicate/delete/export 文件级正确；</li>
 *   <li>旧单文件 {@code user_presets.json} 自动迁移并保留 .migrated 备份；</li>
 *   <li>{@link Preset#of} 的轴/范围/类型/枚举校验；内置库含默认档且全部通过轴审计。</li>
 * </ol>
 *
 * <p>用法：{@code gradlew runPresetStoreProbe}（失败 System.exit(1)）。</p>
 */
public final class PresetStoreProbe {

    private PresetStoreProbe() {}

    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Path root = Path.of("build", "tmp", "preset-store-probe");
        deleteTree(root);
        Files.createDirectories(root);
        try {
            testNameValidationAndCrud(root.resolve("crud"));
            testLegacyMigration(root.resolve("legacy"));
            testPresetValidation();
        } finally {
            deleteTree(root);
        }
        System.out.println("=== PRESET STORE PROBE ===");
        if (!failures.isEmpty()) {
            for (String f : failures) System.out.println("  FAIL " + f);
            System.out.println("PRESET STORE PROBE FAIL");
            System.exit(1);
        }
        System.out.println("  ALL PASS");
        System.exit(0);
    }

    private static void check(boolean cond, String msg) {
        if (!cond) failures.add(msg);
        else System.out.println("  ok   " + msg);
    }

    private static void testNameValidationAndCrud(Path base) throws IOException {
        System.out.println("-- crud / naming --");
        UserPresetsStore store = new UserPresetsStore(base, true);
        String errEmpty = store.validateName("   ", null);
        String errLong = store.validateName("x".repeat(41), null);
        String errBad = store.validateName("a/b", null);
        check(errEmpty != null && errLong != null && errBad != null,
                "validateName 拒绝 空/超长/非法字符");

        Map<String, Object> vals = new LinkedHashMap<>();
        vals.put("snowLine", 0.8);
        vals.put("caveDepthMax", 120);
        vals.put("erosionEnabled", true);
        vals.put("cavePreset", "REALISTIC");
        UserPresetsStore.UserPreset a = store.create("群岛 试验", vals);
        Path fileA = base.resolve("presets").resolve(a.id() + ".json");
        check(Files.isRegularFile(fileA), "create 写入 presets/<id>.json");
        check("群岛 试验".equals(a.name()) && a.values().size() == 4
                && a.schemaVersion() == UserPresetsStore.SCHEMA_VERSION && a.lastModified() > 0,
                "create 字段/schemaVersion/lastModified 正确");
        check(store.validateName("群岛 试验", null) != null
                && store.validateName(" 群岛 试验 ", "other") != null,
                "validateName 大小写/首尾空格后查重生效");

        boolean threw = false;
        try {
            store.create("群岛 试验", vals);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "create 重名抛异常而非静默覆盖");

        Map<String, Object> vals2 = new LinkedHashMap<>(vals);
        vals2.put("snowLine", 0.55);
        check(store.overwrite(a.id(), vals2), "overwrite 返回 true");
        check(store.overwrite("missing", vals2) == false, "overwrite 未知 id 返回 false");
        UserPresetsStore.UserPreset after = store.list().get(0);
        check("0.55".equals(after.values().get("snowLine"))
                && after.id().equals(a.id()) && after.name().equals("群岛 试验"),
                "overwrite 保留 id/名称并刷新值");

        check(store.rename(a.id(), "改名后"), "rename 成功");
        check(!store.rename(a.id(), "  "), "rename 空名拒绝");
        String dupName = store.duplicate(a.id(), "改名后");
        check(dupName != null && dupName.equals("改名后 (2)"), "duplicate 自动避让重名: " + dupName);
        check(store.list().size() == 2, "list 数量 = 2 且排序可返回");

        Path exported = store.exportPreset(a.id());
        check(exported != null && Files.isRegularFile(exported)
                && exported.getFileName().toString().equals("改名后.json"),
                "exportPreset 写 exports/改名后.json");
        String exportedTxt = exported == null ? "" : Files.readString(exported, StandardCharsets.UTF_8);
        check(exportedTxt.contains("\"schemaVersion\"") && exportedTxt.contains("\"snowLine\": \"0.55\""),
                "导出 JSON 含 schemaVersion 与值");

        // 新实例回读磁盘（持久化）
        UserPresetsStore reopened = new UserPresetsStore(base, true);
        check(reopened.list().size() == 2, "新实例从磁盘回读 2 个预设");

        check(store.delete(a.id()), "delete 返回 true");
        check(!Files.exists(fileA), "delete 同时删除文件");
        check(store.list().size() == 1, "delete 后列表减少");

        // 外部修改目录后 reload
        Path copyFile = base.resolve("presets").resolve("external_1.json");
        UserPresetsStore.UserPreset ext = new UserPresetsStore.UserPreset(
                "external_1", "外部导入", new LinkedHashMap<>(Map.of("snowLine", "0.7")));
        Files.writeString(copyFile, new GsonBuilder().setPrettyPrinting().create().toJson(ext),
                StandardCharsets.UTF_8);
        store.reload();
        check(store.list().stream().anyMatch(p -> "外部导入".equals(p.name())),
                "reload 扫描到外部放入的预设文件");
    }

    private static void testLegacyMigration(Path base) throws IOException {
        System.out.println("-- legacy migration --");
        Files.createDirectories(base);
        Map<String, String> vals = new LinkedHashMap<>();
        vals.put("snowLine", "0.8");
        List<Map<String, Object>> legacy = new ArrayList<>();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", "user_1700000000000");
        item.put("name", "旧版预设");
        item.put("values", vals);
        legacy.add(item);
        Files.writeString(base.resolve("user_presets.json"),
                new Gson().toJson(legacy), StandardCharsets.UTF_8);

        UserPresetsStore store = new UserPresetsStore(base, true);
        List<UserPresetsStore.UserPreset> list = store.list();
        check(list.size() == 1 && "旧版预设".equals(list.get(0).name())
                && list.get(0).schemaVersion() == UserPresetsStore.SCHEMA_VERSION,
                "旧 user_presets.json 自动迁移为每预设文件");
        check(Files.isRegularFile(base.resolve("presets").resolve("user_1700000000000.json")),
                "迁移文件名为 presets/<旧id>.json");
        check(!Files.exists(base.resolve("user_presets.json"))
                && Files.isRegularFile(base.resolve("user_presets.json.migrated")),
                "旧文件改名为 .migrated 备份");
        // 再次构造不应重复迁移/报错
        UserPresetsStore again = new UserPresetsStore(base, true);
        check(again.list().size() == 1, "重复构造不重复迁移");
    }

    private static void testPresetValidation() {
        System.out.println("-- preset validation --");
        List<String> axes = PresetLibrary.auditAxes();
        check(axes.isEmpty(), "PresetLibrary.auditAxes 全过（" + axes + "）");
        List<Preset> all = PresetLibrary.all();
        check(all.stream().anyMatch(Preset::isDefault), "内置库包含默认档");
        check(all.stream().anyMatch(p -> "mountains".equals(p.id)), "内置库保留高山峻岭");

        check(throwsIae(() -> Preset.of("x", "x", "x", mapOf("noSuchKey", 1.0))),
                "未知键抛异常");
        check(!throwsIae(() -> Preset.of("x", "x", "x", mapOf("seaLevel", 64.0))),
                "世界纵向键 seaLevel 可被预设覆盖（新建世界生效）");
        check(throwsIae(() -> Preset.of("x", "x", "x", mapOf("worldgenProfilerEnabled", true))),
                "DIAGNOSTIC 键抛异常（不影响新世界）");
        check(throwsIae(() -> Preset.of("x", "x", "x", mapOf("peakHeightFraction", 5.0))),
                "超出 defineInRange 抛异常");
        check(throwsIae(() -> Preset.of("x", "x", "x", mapOf("erosionEnabled", "yes"))),
                "布尔键类型错误抛异常");
        check(throwsIae(() -> Preset.of("x", "x", "x", mapOf("cavePreset", "NOT_A_CONSTANT"))),
                "枚举键非法常量抛异常");
        Preset ok = Preset.of("ok", "ok", "ok", mapOf("erosionEnabled", false, "cavePreset", "MINIMAL"));
        check(ok.overrides.get("erosionEnabled").equals(Boolean.FALSE)
                && "MINIMAL".equals(ok.overrides.get("cavePreset")),
                "合法布尔/枚举值通过构造校验");
    }

    private static Map<String, Object> mapOf(String k1, Object v1) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(k1, v1);
        return m;
    }

    private static Map<String, Object> mapOf(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> m = mapOf(k1, v1);
        m.put(k2, v2);
        return m;
    }

    private static boolean throwsIae(Runnable r) {
        try {
            r.run();
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) { }
            });
        }
    }
}
