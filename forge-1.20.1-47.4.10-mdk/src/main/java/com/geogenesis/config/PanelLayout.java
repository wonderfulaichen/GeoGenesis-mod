package com.geogenesis.config;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * <b>配置屏的页签布局 —— 与面板实例化顺序的唯一事实源</b>（零 MC 依赖）。
 *
 * <h2>它解决什么</h2>
 * <p>旧实现有两处平行列表：{@code GeoGenesisConfigScreen.TAB_NAMES}（字符串数组）与
 * {@code panels = new ConfigPanel[]{...}}（实例数组），靠一句注释「顺序必须严格对齐」维系。
 * 这种"两个数组 + 注释"的组合一旦错位，<b>点「地形」显示的是洞穴面板</b>，
 * 而且不会抛任何异常 —— 只能靠人眼发现。</p>
 * <p>现在两个数组都从 {@link Tab} 派生：页签名 = {@code Tab.label()}，
 * 面板 = {@code Tab} 一一对应构造。{@code ConfigPanelCoverageProbe} 再静态校验
 * 「{@code Tab.values().length} == 被构造的面板数」，错位在构建期就红。</p>
 *
 * <h2>★ 每个页签必须声明它显示哪些配置键</h2>
 * <p>这是"面板覆盖"可被机器检查的前提：探针据此断言
 * ① 这里列的每个键都真实存在且在 {@link ConfigKeyCatalog} 里；
 * ② 每个 {@code BOTH}/{@code MORPH_ONLY} 键至少出现在一个<b>非旧算法</b>页签里；
 * ③ 源码里引用到的每个键也都在某个页签里（否则就是"面板偷偷显示了一行"）。</p>
 *
 * <h2>★ 按域划分，不按旧页签</h2>
 * <p>旧页签是历史堆积的结果：{@code 世界参数} 里混着海陆偏置（旧算法）、侵蚀开关、
 * 世界纵向设置（新建世界生效、已有世界只读）。现在每页 = 一个<b>消费点一致</b>的域。
 * 详见 {@link ConfigKeyCatalog.Domain}。</p>
 */
public final class PanelLayout {

    /**
     * 页签（声明顺序 = 显示顺序 = 面板实例化顺序）。
     *
     * <p>★ 2026-12-13：legacy 链与整条样条链已删除，{@code Domain.LEGACY} 为空域；
     * 原「旧算法参数」页签与「显示旧算法参数」开关已整体移除（零内容假开关）。</p>
     */
    /** 页签所属大组：先配置模组内容，再放预览/性能/缓存等系统工具。 */
    public enum Group {
        CONTENT("模组内容"),
        SYSTEM("系统与预览");

        private final String label;
        Group(String label) { this.label = label; }
        public String label() { return label; }
    }

    public enum Tab {
        PRESETS("预设", "预设", null, Group.CONTENT),
        WORLD_SCALE("世界与尺度", "尺度", ConfigKeyCatalog.Domain.WORLD_SCALE, Group.CONTENT),
        CLIMATE("气候", "气候", ConfigKeyCatalog.Domain.CLIMATE, Group.CONTENT),
        WIND("风场", "风场", ConfigKeyCatalog.Domain.WIND, Group.CONTENT),
        TERRAIN_SHAPE("地形形态", "地形", ConfigKeyCatalog.Domain.TERRAIN_SHAPE, Group.CONTENT),
        EROSION("侵蚀与河流", "侵蚀", ConfigKeyCatalog.Domain.EROSION, Group.CONTENT),
        CAVE("洞穴", "洞穴", ConfigKeyCatalog.Domain.CAVE, Group.CONTENT),
        ORE("矿物", "矿物", ConfigKeyCatalog.Domain.ORE, Group.CONTENT),
        TREES("树木生成", "树木", ConfigKeyCatalog.Domain.TREES, Group.CONTENT),
        STRUCTURES("结构放置", "结构", ConfigKeyCatalog.Domain.STRUCTURE, Group.CONTENT),
        DISPLAY("显示与色带", "显示", ConfigKeyCatalog.Domain.DISPLAY, Group.SYSTEM),
        PERFORMANCE("性能", "性能", ConfigKeyCatalog.Domain.PERFORMANCE, Group.SYSTEM),
        DIAGNOSTIC("诊断", "诊断", ConfigKeyCatalog.Domain.DIAGNOSTIC, Group.SYSTEM),
        CACHE("缓存", "缓存", null, Group.SYSTEM),
        BIOMES("群系", "群系", null, Group.SYSTEM),
        GUIDE("说明", "说明", null, Group.SYSTEM);

        private final String label;
        private final String shortLabel;
        private final ConfigKeyCatalog.Domain domain;
        private final Group group;

        Tab(String label, String shortLabel, ConfigKeyCatalog.Domain domain, Group group) {
            this.label = label;
            this.shortLabel = shortLabel;
            this.domain = domain;
            this.group = group;
        }

        /** 所属大组（模组内容 / 系统与预览）。 */
        public Group group() { return group; }

        /** 标签条上的显示名。 */
        public String label() { return label; }

        /**
         * 窄导航栏（高 GUI Scale / 小窗口）里使用的两字简称。
         *
         * <p>1080p + Scale 4 时逻辑宽度只有 480，导航栏宽 130 —— 两列排布每列仅 ~54px，
         * 「侵蚀与河流」这类五字标签（45px）加缩进就溢出。全称在宽屏下照旧。</p>
         */
        public String shortLabel() { return shortLabel; }

        /** 该页以目录驱动渲染的域；{@code null} = 专门手工 UI（预设/缓存/群系）。 */
        public ConfigKeyCatalog.Domain domain() { return domain; }
    }

    /**
     * 由专门 UI 手工渲染的键（不在目录驱动滑块里出现）。
     *
     * <p>⚠ 这三组必须与对应面板的源码一致 —— 探针做双向校验：
     * 这里列了但面板源码没引用 = 谎报；面板源码引用了但这里没列 = 漏报。两者都 FAIL。</p>
     * <ul>
     *   <li>{@code CLIMATE}：{@code ClimateConfigPanel} 的分类色条 + 影响滑块 + 缩放滑块；</li>
     *   <li>{@code TERRAIN_SHAPE}：{@code TerrainConfigPanel} 的高度图控制点 + 类型 lo/hi 滑块 + 雪线双曲线；</li>
     *   <li>{@code CAVE} / {@code ORE}：{@code CavePanel} / {@code OrePanel} 的档位按钮与开关行。</li>
     * </ul>
     */
    private static final Set<String> SPECIALIZED_CLIMATE = setOf(
            // 温度 4 边界 + 湿度 3 边界 + 大陆性 6 边界
            "tempFrozenThreshold", "tempColdThreshold", "tempWarmThreshold", "tempHotThreshold",
            "humidityDryThreshold", "humiditySemiThreshold", "humidityWetThreshold",
            "continentDeepOceanThreshold", "continentNearOceanThreshold", "continentCoastThreshold",
            "continentTransitionalThreshold", "continentNearInlandThreshold", "continentInlandThreshold",
            // 三个影响权重
            "tempInfluence", "humidityInfluence", "continentInfluence",
            // 气候缩放
            "latitudeScale", "tempWarpScale", "humidityScale", "climateRegionSize");

    /**
     * ★ 2026-11-07：TERRAIN_SHAPE 页已从专用 {@code TerrainConfigPanel}（高度图控制点 +
     * 类型 lo/hi 滑块 + 雪线双曲线）改为目录驱动的通用 {@code DomainPanel}。
     * 那批样条键随 legacy 链删除，此页现在只承载 {@code Domain.TERRAIN_SHAPE} 的剩余键
     * （海洋控制点等，由 {@code HeightCurve} 真实消费），全部由目录渲染 ⇒ 专门集合为空。
     */
    private static final Set<String> SPECIALIZED_TERRAIN = Set.of();

    private static final Set<String> SPECIALIZED_CAVE = setOf(
            "cavePreset", "caveEnabled", "caveTunnelEnabled", "caveChamberEnabled",
            "caveLayerEnabled", "caveDensityMul", "caveSurfaceLid",
            "caveDepthMin", "caveDepthMax", "caveLithoGating", "caveBiomesEnabled");

    private static final Set<String> SPECIALIZED_ORE = setOf("oreVeinsEnabled", "oreOverrideVanilla");

    /**
     * 「世界与尺度」页的世界纵向三键（seaLevel/minY/maxY）—— 由 {@code WorldScalePanel} 内的
     * 高度子面板手工渲染：新建世界写入 dimension_type，已有世界只读；示意图紧凑显示。
     *
     * <p>★ 2026-12-16：从「显示与色带」迁来。它们量的是<b>世界纵向尺度</b>，
     * 与 {@code peakHeightFraction}/{@code verticalScale} 同一消费点；
     * 参考 FTF 也把世界高度/海平面放在 World 页。2026-12-17 起轴为 MORPH_ONLY（新建世界生效）。</p>
     */
    private static final Set<String> SPECIALIZED_WORLD_SCALE = setOf("seaLevel", "minY", "maxY");

    /**
     * 「显示与色带」页的专门键（★ 2026-12-16 已清空）。
     * <p>原先挂在这里的 {@code seaLevel/minY/maxY} 已迁到 {@link #SPECIALIZED_WORLD_SCALE}；
     * 本页现在只剩纯显示项（图层/采样/色带），不再混入世界参数。</p>
     */
    private static final Set<String> SPECIALIZED_DISPLAY = Set.of();

    /** 该页由专门 UI 渲染的键集合（目录驱动的部分 = 域内键 − 本集合）。 */
    public static Set<String> specializedKeys(Tab tab) {
        return switch (tab) {
            case CLIMATE -> SPECIALIZED_CLIMATE;
            case WORLD_SCALE -> SPECIALIZED_WORLD_SCALE;
            case TERRAIN_SHAPE -> SPECIALIZED_TERRAIN;
            case CAVE -> SPECIALIZED_CAVE;
            case ORE -> SPECIALIZED_ORE;
            case DISPLAY -> SPECIALIZED_DISPLAY;
            default -> Set.of();
        };
    }

    /**
     * 该页在目录驱动面板里显示的键（= 域内全部键 − 专门 UI 已渲染的键）。
     * 非目录驱动页返回空集。
     */
    public static Set<String> domainDrivenKeys(Tab tab) {
        ConfigKeyCatalog.Domain d = tab.domain();
        if (d == null) return Set.of();
        Set<String> specialized = specializedKeys(tab);
        Set<String> out = new LinkedHashSet<>();
        for (ConfigKeyCatalog.Entry e : ConfigKeyCatalog.all().values()) {
            if (e.domain() != d) continue;
            if (specialized.contains(e.key())) continue;
            out.add(e.key());
        }
        return out;
    }

    /** 该页显示的全部键（专门 UI + 目录驱动）。 */
    public static Set<String> allKeys(Tab tab) {
        Set<String> out = new LinkedHashSet<>(specializedKeys(tab));
        out.addAll(domainDrivenKeys(tab));
        return out;
    }

    /** 当前应显示的页签（按 {@code showLegacy} 过滤）。 */
    public static List<Tab> visibleTabs() {
        return List.of(Tab.values());
    }

    /** 兼容旧调用；legacy 页签已删除，参数不再有效果。 */
    public static List<Tab> visibleTabs(boolean ignoredLegacy) {
        return visibleTabs();
    }

    /** 全部键是否都被某个可见页签覆盖。 */
    public static List<String> uncoveredKeys() {
        Set<String> shown = new LinkedHashSet<>();
        for (Tab t : visibleTabs()) shown.addAll(allKeys(t));
        List<String> missing = new ArrayList<>();
        for (String k : ConfigKeyCatalog.all().keySet()) {
            if (!shown.contains(k)) missing.add(k);
        }
        return missing;
    }

    /** 兼容旧调用；legacy 页签已删除，参数不再有效果。 */
    public static List<String> uncoveredKeys(boolean ignoredLegacy) {
        return uncoveredKeys();
    }

    private static Set<String> setOf(String... keys) {
        Set<String> s = new LinkedHashSet<>();
        for (String k : keys) s.add(k);
        return java.util.Collections.unmodifiableSet(s);
    }

    private PanelLayout() { }
}
