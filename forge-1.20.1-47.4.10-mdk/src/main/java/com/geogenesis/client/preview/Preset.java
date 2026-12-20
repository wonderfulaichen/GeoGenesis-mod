package com.geogenesis.client.preview;

import com.geogenesis.config.ConfigKeyCatalog;
import com.geogenesis.config.ConfigSpecRanges;
import com.geogenesis.config.GeoGenesisConfig;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 地形配置预设 = <b>一份命名覆盖表 + 一条可复现的应用路径</b>。
 *
 * <h2>★ 2026-12-16 升级：支持非数值键（bool / enum）</h2>
 * <p>旧版 {@link #of} 只允许数值键，内置预设因此只能改高度/雪线几个数 ——
 * 风场、降水、群系、洞穴、矿脉、侵蚀等域完全无法进入预设。现在覆盖值可为：</p>
 * <ul>
 *   <li>{@code Double}/{@code Integer}（数值键，按 {@code defineInRange} 校验范围）；</li>
 *   <li>{@code Boolean}（开关键，如 {@code erosionEnabled}）；</li>
 *   <li>{@code String}（枚举键的常量名，如 {@code cavePreset="OFF"}，须是真实常量）。</li>
 * </ul>
 * <p>校验仍在构造期完成（{@link #of}）：键必须存在于 {@link ConfigKeyCatalog}、
 * 轴必须影响新世界（{@code BOTH}/{@code MORPH_ONLY}）、类型与范围/枚举常量必须合法；
 * 否则<b>直接抛异常</b> —— 不允许"预设里写了一个不生效的键"静默存活。</p>
 *
 * <h2>空覆盖表 = 默认预设</h2>
 * <p>{@link #isDefault()} 为真的预设（覆盖表为空）语义是「恢复全部标准默认值」，
 * 由 {@link #applyTo} 的 {@code resetToDefault()} 实现。</p>
 */
public class Preset {

    /** 稳定 ID（用于持久化/去重）。 */
    public final String id;
    /** 展示名。 */
    public final String name;
    /** 一句话描述（卡片副标题）。 */
    public final String desc;
    /**
     * 覆盖表：键名 → 目标值（{@code Double} 数值 / {@code Boolean} 开关 / {@code String} 枚举常量）。
     * 只允许 {@code BOTH}/{@code MORPH_ONLY} 键。
     */
    public final Map<String, Object> overrides;

    private Preset(String id, String name, String desc, Map<String, Object> overrides) {
        this.id = id;
        this.name = name;
        this.desc = desc;
        this.overrides = Collections.unmodifiableMap(new LinkedHashMap<>(overrides));
    }

    /** 默认预设：覆盖表为空，应用即恢复全部默认值。 */
    public boolean isDefault() {
        return overrides.isEmpty();
    }

    /**
     * 构造预设并校验每个覆盖键/值。
     *
     * @throws IllegalArgumentException 键不存在、不影响新世界、类型不符、超出范围或非法枚举常量
     */
    public static Preset of(String id, String name, String desc, Map<String, Object> overrides) {
        Map<String, Object> canon = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : overrides.entrySet()) {
            String key = e.getKey();
            Object val = e.getValue();
            ConfigKeyCatalog.Entry ce = ConfigKeyCatalog.of(key);
            if (ce == null) {
                throw new IllegalArgumentException("preset '" + id + "' overrides unknown key: " + key);
            }
            if (!ce.affectsNewWorld()) {
                throw new IllegalArgumentException(
                        "preset '" + id + "' overrides " + key + " whose axis is " + ce.axis()
                        + " — it does NOT affect a new world (morph-base-p1). "
                        + "Only BOTH/MORPH_ONLY keys are allowed in built-in presets.");
            }
            ConfigSpecRanges.Meta meta = ConfigSpecRanges.metaOf(key);
            if (meta == null) {
                throw new IllegalArgumentException("preset '" + id + "' overrides unknown config key: " + key);
            }
            switch (meta.kind()) {
                case DOUBLE, INT -> {
                    if (!(val instanceof Number n)) {
                        throw new IllegalArgumentException(
                                "preset '" + id + "' sets numeric key " + key + " to non-number: " + val);
                    }
                    double v = n.doubleValue();
                    if (v < meta.min() || v > meta.max()) {
                        throw new IllegalArgumentException(
                                "preset '" + id + "' sets " + key + "=" + v
                                + " outside its defineInRange [" + meta.min() + ", " + meta.max() + "]");
                    }
                    canon.put(key, v);
                }
                case BOOL -> {
                    if (!(val instanceof Boolean b)) {
                        throw new IllegalArgumentException(
                                "preset '" + id + "' sets boolean key " + key + " to: " + val);
                    }
                    canon.put(key, b);
                }
                case ENUM -> {
                    if (!(val instanceof String s) || !ConfigSpecRanges.isValidEnumConstant(key, s)) {
                        throw new IllegalArgumentException(
                                "preset '" + id + "' sets enum key " + key + " to invalid constant: " + val);
                    }
                    canon.put(key, s);
                }
                default -> throw new IllegalArgumentException(
                        "preset '" + id + "' overrides unsupported key kind " + meta.kind() + ": " + key);
            }
        }
        return new Preset(id, name, desc, canon);
    }

    /**
     * 应用本预设：<b>先回默认，再写覆盖表</b>。
     *
     * <p>顺序不可换：只写覆盖表会让上一次预设的残留值留在没被覆盖的键上，
     * 于是"连续点两个预设"的结果取决于点击顺序（不可复现）。</p>
     */
    public void applyTo(GeoGenesisConfig config) {
        config.resetToDefault();
        for (Map.Entry<String, Object> e : overrides.entrySet()) {
            String key = e.getKey();
            ConfigSpecRanges.Meta meta = ConfigSpecRanges.metaOf(key);
            if (meta == null) continue;
            Object v = e.getValue();
            switch (meta.kind()) {
                case INT -> ConfigSpecRanges.setInt(key, (int) Math.round(((Number) v).doubleValue()));
                case DOUBLE -> ConfigSpecRanges.setDouble(key, ((Number) v).doubleValue());
                case BOOL -> ConfigSpecRanges.setBool(key, (Boolean) v);
                case ENUM -> ConfigSpecRanges.setEnum(key, (String) v);
                default -> { }
            }
        }
    }

    /** 「应用预设」确认框里那句话（把覆盖项的可读名列出来，让用户知道将改什么）。 */
    public String applyHint() {
        if (overrides.isEmpty()) return "恢复全部参数为标准默认值";
        StringBuilder sb = new StringBuilder();
        for (String key : overrides.keySet()) {
            if (sb.length() > 0) sb.append('、');
            sb.append(KeyText.label(key));
        }
        return sb.toString();
    }
}
