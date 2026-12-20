package com.geogenesis.client.preview;

import com.geogenesis.config.ConfigKeyCatalog;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置地形配置预设库。
 *
 * <h2>★ 2026-12-16 升级：覆盖全系统 + 默认预设</h2>
 * <p>旧版 5 个预设只动高度/雪线 5 个键；现在：</p>
 * <ul>
 *   <li>新增「默认世界」档（空覆盖表 = {@code resetToDefault()}，一键回到标准配置）；</li>
 *   <li>扩充到 10 档，覆盖高度尺度、降水地形效应、湿度带、风场增益、侵蚀强度、洞穴与树木；
 *       非数值键（如 {@code cavePreset} 枚举、开关）也支持，由 {@link Preset#of} 统一校验；</li>
 *   <li>每个非默认预设都至少改动 {@code peakHeightFraction}/{@code continentScale} 等高度键，
 *       保证 {@code PresetEffectivenessProbe} 的高度行为判据仍可度量；其余系统键由
 *       {@code ConfigEffectProbe} 逐键动态验证生效。</li>
 * </ul>
 * <p>⚠ 新增/修改预设覆盖键时，{@link Preset#of} 在构造期逐键校验轴、范围、类型；
 * {@code PresetEffectivenessProbe} 另以真实生产采样证明每个预设与默认不同、彼此不同。</p>
 */
public final class PresetLibrary {

    private PresetLibrary() {}

    /** 构造覆盖表：{@code kv} 为 {@code "键名", 值, ...}（数值/布尔/枚举常量名均可）。 */
    private static Map<String, Object> overrides(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            Object v = kv[i + 1] instanceof Number n ? (Object) n.doubleValue() : kv[i + 1];
            m.put((String) kv[i], v);
        }
        return m;
    }

    public static List<Preset> all() {
        return List.of(
            // 默认世界：空覆盖表 = 恢复全部默认配置
            Preset.of("default", "默认世界",
                "恢复全部参数为标准默认值（标准高度、气候、侵蚀与洞穴）。",
                overrides()),

            // 群岛世界：大量海洋、破碎海岸、陆地低矮
            Preset.of("islands", "群岛世界",
                "广阔海洋与破碎海岸，陆地低矮、丘陵为主，沿海湿润。",
                overrides(
                    "continentScale", 2400,          // 大陆特征更小 ⇒ 更多碎岛
                    "continentFbmPersistence", 0.80, // 高频细节更强 ⇒ 海岸破碎
                    "maxY", 384,                     // 群岛世界顶压低 ⇒ 更贴海的低矮岛链
                    "peakHeightFraction", 0.60,      // 陆地侧整体压低 ⇒ 山显著变矮
                    "snowLine", 0.84,                // 雪线偏高 ⇒ 少雪
                    "precipSeaMoisture", 0.45,       // 海风回湿更强 ⇒ 海岛更湿润
                    "windSpeedGain", 1.15,           // 海风风速略强
                    "precipOroGain", 0.75,           // 群岛山地少，地形雨适中
                    "shallowLoc", -0.10,             // 浅海更宽
                    "deepOceanLoc", -0.72,           // 深海占比降低
                    "treeDensityMul", 0.85)),

            // 辽阔大陆：陆块更大、海岸平缓、中等高度
            Preset.of("continent", "辽阔大陆",
                "陆地广袤、平原辽阔，海岸平缓，山脉中等起伏。",
                overrides(
                    "continentScale", 6400,          // 大陆特征更大 ⇒ 连续陆块
                    "continentFbmPersistence", 0.42, // 高频细节弱 ⇒ 海岸平缓
                    "maxY", 512,
                    "peakHeightFraction", 0.80,
                    "snowLine", 0.74,
                    "tempWarpScale", 2000,           // 温度带更宽 → 气候变化更平缓
                    "humidityScale", 1000,           // 湿度场尺度略大
                    "windSpeedGain", 0.90,
                    "erosionStrength", 0.90,
                    "erosionIterations", 2)),

            // 高山峻岭：山显著更高、雪线偏低
            Preset.of("mountains", "高山峻岭",
                "连绵高山，整体高度显著抬升、雪线偏低，冲刷更强。",
                overrides(
                    "maxY", 640,                     // 高山模板使用更高世界顶
                    "peakHeightFraction", 1.0,       // 吃满高度余量 ⇒ 山显著更高
                    "verticalScale", 1.15,           // 再抬 15%
                    "snowLine", 0.55,                // 雪线压低 ⇒ 雪覆盖更多
                    "erosionStrength", 1.25,         // 陡坡侵蚀更强
                    "erosionIterations", 3,
                    "precipOroGain", 1.10,
                    "treeSlopeLimit", 0.40)),

            // 温和丘陵：整体低矮平缓
            Preset.of("hills", "温和丘陵",
                "整体低起伏、圆润丘陵为主，地形平缓宜居。",
                overrides(
                    "maxY", 384,                     // 丘陵模板使用较低世界顶
                    "peakHeightFraction", 0.50,      // 压到最低 ⇒ 山不再突兀
                    "snowLine", 0.90,
                    "erosionStrength", 0.80,
                    "erosionCascadeStrength", 0.65,
                    "treeDensityMul", 1.10)),

            // 原始荒野：高差极大 + 海岸破碎 + 侵蚀强烈
            Preset.of("wilderness", "原始荒野",
                "极端多样化的地形：高山深谷并存、海岸破碎、冲刷剧烈。",
                overrides(
                    "continentScale", 3200,
                    "continentFbmPersistence", 0.82,
                    "maxY", 768,                     // 荒野模板使用更高世界顶
                    "peakHeightFraction", 0.98,
                    "verticalScale", 1.10,
                    "snowLine", 0.62,
                    "erosionStrength", 1.50,
                    "erosionIterations", 3,
                    "windSpeedGain", 1.15,
                    "windAnomalyAmp", 0.25,
                    "precipOroGain", 1.10)),

            // 季风湿润带：地形雨强、海风回湿足、湿度尺度细
            Preset.of("monsoon", "湿润季风带",
                "季风气候主导：迎风坡强降水、沿海湿润，湿度带更细密。",
                overrides(
                    "continentScale", 4200,
                    "continentFbmPersistence", 0.68,
                    "peakHeightFraction", 0.78,
                    "snowLine", 0.72,
                    "precipSeaMoisture", 0.55,       // 上风海域回湿更强
                    "precipOroGain", 1.25,           // 地形雨增益更高
                    "precipFoehnWarm", 4.0,
                    "precipCellSize", 64,
                    "windSpeedGain", 1.10,
                    "humidityScale", 650,            // 湿度场更小尺度 ⇒ 干湿斑块更多
                    "biomeLocalWeight", 0.55)),      // 局地温湿权重提升

            // 干旱大陆：雨影强、海风弱、雪线高
            Preset.of("arid", "干旱大陆",
                "广袤干旱内陆：地形雨弱、背风雨影强，雪线高、降水稀少。",
                overrides(
                    "continentScale", 5200,
                    "continentFbmPersistence", 0.55,
                    "peakHeightFraction", 0.82,
                    "snowLine", 0.88,
                    "precipOroGain", 0.35,           // 地形雨增益压低
                    "precipSeaMoisture", 0.05,       // 海风回湿几乎关闭
                    "precipShadowLoss", 0.85,        // 雨影更强
                    "windSpeedGain", 0.80,
                    "treeDensityMul", 0.40,
                    "humidityScale", 1100)),         // 湿度场更平缓

            // 极地冰原：雪线极低、树线压到山腰
            Preset.of("glacial", "极地冰原",
                "寒冷冰雪世界：雪线极低、树木稀少，高山冰雪覆盖。",
                overrides(
                    "continentScale", 3600,
                    "continentFbmPersistence", 0.55,
                    "maxY", 640,
                    "peakHeightFraction", 0.85,
                    "snowLine", 0.35,                // 雪线极低
                    "snowLatitudeInfluence", 0.35,
                    "snowHumidityInfluence", 0.10,
                    "erosionStrength", 1.20,
                    "treeLineOffsetE", -0.15,        // 树线下移
                    "treeDensityMul", 0.35,
                    "treeSlopeLimit", 0.35)),        // 陡坡少树

            // 河谷湿地：河流活跃、侵蚀强、沿海较湿
            Preset.of("riverlands", "河谷湿地",
                "河流密布的高差丘陵：强侵蚀刻出河谷，湿地与冲积平原广布。",
                overrides(
                    "continentScale", 3600,
                    "continentFbmPersistence", 0.60,
                    "peakHeightFraction", 0.72,
                    "snowLine", 0.75,
                    "erosionStrength", 1.35,         // 强侵蚀
                    "erosionErodeMul", 1.30,
                    "erosionCascadeStrength", 0.75,
                    "erosionIterations", 3,          // 更多迭代次数
                    "precipOroGain", 1.15,
                    "precipSeaMoisture", 0.40,
                    "precipCellSize", 64,
                    "windSpeedGain", 1.05)),

            // 洞穴秘境：洞穴更密更深，岩层可探
            Preset.of("caverns", "洞穴秘境",
                "追求地下探索：洞穴更密更深，地表起伏略低。",
                overrides(
                    "continentScale", 4000,
                    "peakHeightFraction", 0.88,
                    "snowLine", 0.70,
                    "minY", -128,                     // 更深世界底供洞穴探索
                    "caveEnabled", true,
                    "caveTunnelEnabled", true,
                    "caveChamberEnabled", true,
                    "caveLayerEnabled", true,
                    "caveDensityMul", 1.60,          // 洞穴密度提高
                    "caveSurfaceLid", 4,
                    "caveDepthMin", 4,               // 洞穴起点更浅
                    "caveDepthMax", 180,             // 洞穴延伸更深
                    "cavePreset", "REALISTIC",       // 保持写实地质洞穴档
                    "oreVeinsEnabled", true,
                    "erosionStrength", 0.85))
        );
    }

    /**
     * 自检：每个预设的每个覆盖键都必须真的影响新世界。
     *
     * <p>由 {@code PresetEffectivenessProbe} 调用；面板构造 {@link Preset#of} 时已经强制过一遍，
     * 这里保留一个可被外部调用的入口，便于探针把校验逻辑本身也纳入门禁。</p>
     *
     * @return 问题清单，空 = 全部通过
     */
    public static List<String> auditAxes() {
        java.util.List<String> problems = new java.util.ArrayList<>();
        for (Preset p : all()) {
            for (String key : p.overrides.keySet()) {
                ConfigKeyCatalog.Entry e = ConfigKeyCatalog.of(key);
                if (e == null) {
                    problems.add(p.id + ": 未知键 " + key);
                } else if (!e.affectsNewWorld()) {
                    problems.add(p.id + ": " + key + " 轴为 " + e.axis() + "（对新世界无效）");
                }
            }
        }
        return problems;
    }
}
