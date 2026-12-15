package com.geogenesis.client.preview;

import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.climate.Latitude;
import com.geogenesis.worldgen.terrain.Cell;
import net.minecraft.client.resources.language.I18n;

/**
 * <b>悬停信息文案 —— 平面与沙盘的唯一来源</b>（★ v68）。
 *
 * <h2>为什么需要它（用户 2026-11-11）</h2>
 * <blockquote>
 *   「我只是想看看有什么还可以统一的内容，这样就减少重复造轮子
 *    也避免重复计算采样等内容。」
 * </blockquote>
 *
 * <p>同一格子在两个视图里读到的信息原来不一样：</p>
 * <ul>
 *   <li>平面 tooltip（{@code PlanePainter.drawHoverInfo}）：六行
 *       —— 坐标/高度、群系+地形、温湿大陆性、纬度+起伏、水体、操作提示；</li>
 *   <li>沙盘常驻浮层（{@code SandboxHud.drawHover}）：<b>两行</b>
 *       —— 只有方块坐标与高度。</li>
 * </ul>
 * <p>那不是"排布不同"，是<b>信息量不同</b> —— 沙盘里根本看不到群系与气候。</p>
 *
 * <h2>本类的边界</h2>
 * <p>只负责"给定坐标与 Cell，该显示哪几行"。<b>不画</b>、不管排布、
 * 不管跟随光标还是常驻 —— 那些是各视图自己的事（平面跟随光标、沙盘常驻左下）。
 * 于是两个视图共用同一份文案实现，排版各自保留。</p>
 */
public final class HoverLines {

    private HoverLines() { }

    /**
     * 生成悬停信息的所有行（顺序即显示顺序）。
     *
     * @param worldX/Z 世界坐标
     * @param heightY  该格地表/顶面高度（Y，方块）
     * @param c        该格的 Cell；null 时退化为"只有坐标"的版本
     * @return 至少一行、永不为 null
     */
    public static String[] forWorld(int worldX, int worldZ, double heightY, Cell c) {
        return forWorld(worldX, worldZ, heightY, c, null);
    }

    /** 带风场版本的悬停行：风与气候同属后处理结果，和温/湿一起显示。 */
    public static String[] forWorld(int worldX, int worldZ, double heightY, Cell c,
                                    com.geogenesis.worldgen.climate.WindField.Wind wind) {
        String windText = wind == null
                ? label("geogenesis.preview.wind", "风") + " —"
                : windLineLocalized(wind);
        if (c == null) {
            return new String[]{coordLine(worldX, worldZ, heightY), windText};
        }
        return new String[]{
                coordLine(worldX, worldZ, heightY),
                biomeLine(c) + "  " + typeLine(c),
                String.format(java.util.Locale.ROOT, "%s %.2f  %s %.2f  %s %.2f",
                        label("geogenesis.layer.temperature", "温度"), c.temperature,
                        label("geogenesis.layer.humidity", "湿度"), c.humidity,
                        label("geogenesis.layer.continentality", "大陆性"), c.continentNoise),
                String.format(java.util.Locale.ROOT, "%s %.2f  %s %.2f  %s %.2f",
                        label("geogenesis.layer.precipitation", "降水"), c.precipitation,
                        label("geogenesis.layer.latitude", "纬度"), Latitude.latitude01(worldZ),
                        label("geogenesis.layer.relief", "起伏"), (c.shape + 1) * 0.5),
                windText,
                waterLine(c)
        };
    }

    /** 水体状态：湖泊 / 河流 / 无（不再显示裸「—」）。 */
    private static String waterLine(Cell c) {
        String water = label("geogenesis.preview.water", "水体");
        if (c.lakeMask) return water + ": " + label("geogenesis.preview.lake", "湖泊");
        if (c.riverType != 0) return water + ": " + label("geogenesis.preview.river", "河流");
        return water + ": " + label("geogenesis.river_type.none", "无");
    }

    /** 本地化标签；缺失时回退到传入的中文，避免界面出现裸 key。 */
    private static String label(String key, String fallback) {
        String s = I18n.get(key);
        return s.equals(key) ? fallback : s;
    }

    /** 风：八方位 + 归一化风速（供游戏内 UI，走语言文件）。 */
    private static String windLineLocalized(com.geogenesis.worldgen.climate.WindField.Wind w) {
        if (w == null || w.speed() <= 1e-6) {
            return label("geogenesis.preview.wind", "风") + " "
                    + label("geogenesis.preview.wind.calm", "无风");
        }
        String[] keys = {"north", "northeast", "east", "southeast",
                "south", "southwest", "west", "northwest"};
        String[] fallback = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
        double bearing = Math.toDegrees(Math.atan2(w.x(), -w.z()));
        if (bearing < 0) bearing += 360.0;
        int idx = (int) Math.floor((bearing + 22.5) / 45.0) % 8;
        return label("geogenesis.preview.wind", "风") + " "
                + label("geogenesis.preview.wind.toward", "吹向")
                + label("geogenesis.direction." + keys[idx], fallback[idx])
                + String.format(java.util.Locale.ROOT, " %.2f", w.speed());
    }

    /** 风：八方位 + 归一化风速（独立 Swing 预览使用；不依赖 MC 语言管理器）。 */
    public static String windLine(com.geogenesis.worldgen.climate.WindField.Wind w) {
        if (w == null || w.speed() <= 1e-6) return "风 无风";
        double bearing = Math.toDegrees(Math.atan2(w.x(), -w.z()));
        if (bearing < 0) bearing += 360.0;
        String[] names = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
        int idx = (int) Math.floor((bearing + 22.5) / 45.0) % 8;
        return String.format(java.util.Locale.ROOT, "风 吹向%s %.2f", names[idx], w.speed());
    }

    /** 最后一行（操作提示）—— 两种视图触发方式相同，用同一文案。 */
    public static String hint(boolean discreteLayer) {
        return discreteLayer
                ? "左键选中色块 · 右键复制坐标"
                : "右键复制坐标";
    }

    private static String coordLine(int worldX, int worldZ, double heightY) {
        String y = Double.isNaN(heightY) ? "—" : String.valueOf((int) Math.round(heightY));
        return String.format(java.util.Locale.ROOT, "X=%d  Z=%d  Y=%s", worldX, worldZ, y);
    }

    /** 群系名（有本地化用本地化，否则用枚举名）。 */
    public static String biomeLine(Cell c) {
        BiomeClassifier.BiomeClass biome = BiomeClassifier.classify(c);
        if (biome == null) return "—";
        String key = "geogenesis.biome." + biome.name();
        String localized = I18n.get(key);
        return localized.equals(key) ? biome.name() : localized;
    }

    /** 地形类型名。 */
    public static String typeLine(Cell c) {
        return switch (c.terrainType) {
            case OCEAN -> I18n.get("geogenesis.preview.type.ocean");
            case DEEP_OCEAN -> I18n.get("geogenesis.preview.type.deep_ocean");
            case CONTINENTAL_SHELF -> I18n.get("geogenesis.preview.type.continental_shelf");
            case SUBMARINE_RIDGE -> I18n.get("geogenesis.preview.type.submarine_ridge");
            case SEAMOUNT -> I18n.get("geogenesis.preview.type.seamount");
            case BEACH -> I18n.get("geogenesis.preview.type.beach");
            case PLAIN -> I18n.get("geogenesis.preview.type.plain");
            case HILLS -> I18n.get("geogenesis.preview.type.hills");
            case PLATEAU -> I18n.get("geogenesis.preview.type.plateau");
            case MOUNTAINS -> I18n.get("geogenesis.preview.type.mountains");
            case PEAK -> I18n.get("geogenesis.preview.type.peak");
            case BASIN -> I18n.get("geogenesis.preview.type.basin");
            case RIVER -> I18n.get("geogenesis.preview.type.river");
            case LAKE -> I18n.get("geogenesis.preview.type.lake");
            case SNOW -> I18n.get("geogenesis.preview.type.snow");
            default -> I18n.get("geogenesis.preview.type.land");
        };
    }
}