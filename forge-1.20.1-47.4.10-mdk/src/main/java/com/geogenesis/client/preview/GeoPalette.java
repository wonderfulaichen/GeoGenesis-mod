package com.geogenesis.client.preview;

import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.climate.BiomeClassifier.BiomeClass;
import com.geogenesis.worldgen.climate.ClimateZone;
import com.geogenesis.worldgen.climate.ClimateZone.Zone;
import com.geogenesis.worldgen.climate.Latitude;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.RockType;
import com.geogenesis.worldgen.terrain.StratumField;
import com.geogenesis.worldgen.terrain.TerrainClass;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Function;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 零依赖配色中枢（不 import net.minecraft，Swing 与 MC 共用）。
 *
 * <ul>
 *   <li>{@link PreviewLayer} 注册表：每个图层携带元数据（连续/离散、本地化 key、默认色带、分组、图例/默认可见）。</li>
 *   <li>内置多套色带（elevation/temperature/... + 科学色带 inferno/viridis/...），Lab 插值 {@link ColorMap} 烘焙 LUT。</li>
 *   <li>离散映射：climateZone / biome / terrainType 的 id→颜色。</li>
 *   <li>MC 侧可经 {@link #setLayerColormap}/{@link #setDiscreteColors} 覆盖默认（来自 JSON 资源 / 用户文件）。</li>
 * </ul>
 *
 * 所有颜色以 RGB(0xRRGGBB) 形式在内部流转；MC NativeImage 写入前用 {@link #toABGR} 转换，
 * Swing 直接用 RGB。分类逻辑全部在 climate 包，本类只查表，杜绝枚举/图层写死颜色。
 */
public final class GeoPalette {

    private GeoPalette() {}

    // ============================================================
    // 图层注册表
    // ============================================================

    public enum Kind { CONTINUOUS, DISCRETE }

    public enum Group { BASE, TERRAIN, CLIMATE, WATER }

    public enum PreviewLayer {
        ELEVATION(Kind.CONTINUOUS, "geogenesis.layer.elevation", "elevation", Group.TERRAIN, true, true),
        TEMPERATURE(Kind.CONTINUOUS, "geogenesis.layer.temperature", "temperature", Group.CLIMATE, true, true),
        HUMIDITY(Kind.CONTINUOUS, "geogenesis.layer.humidity", "humidity", Group.CLIMATE, true, true),
        // ★ 2026-09-11 Phase B：降水图层（纬度廓线 × 湿度 × 地形雨 × 雨影 × 温度门控）
        PRECIPITATION(Kind.CONTINUOUS, "geogenesis.layer.precipitation", "precipitation", Group.CLIMATE, true, true),
        CONTINENTALITY(Kind.CONTINUOUS, "geogenesis.layer.continentality", "continentality", Group.CLIMATE, false, false),
        RELIEF(Kind.CONTINUOUS, "geogenesis.layer.relief", "relief", Group.TERRAIN, false, false),
        LATITUDE(Kind.CONTINUOUS, "geogenesis.layer.latitude", "latitude", Group.CLIMATE, false, false),
        CLIMATE_ZONE(Kind.DISCRETE, "geogenesis.layer.climate_zone", "climateZone", Group.CLIMATE, true, true),
        BIOME(Kind.DISCRETE, "geogenesis.layer.biome", "biome", Group.BASE, true, true),
        /** 地表风化层主导粒度（FTF SurfaceSettingsPage 的 surface 预览对应项）。 */
        SURFACE(Kind.DISCRETE, "geogenesis.layer.surface", "surface", Group.BASE, true, true),
        /** 积雪覆盖（Cell.isSnow；山顶/高纬雪盖）。 */
        SNOW(Kind.DISCRETE, "geogenesis.layer.snow", "snow", Group.CLIMATE, true, true),
        TERRAIN_TYPE(Kind.DISCRETE, "geogenesis.layer.terrain_type", "terrainType", Group.TERRAIN, true, true),
        RIVER_NETWORK(Kind.CONTINUOUS, "geogenesis.layer.river_network", "river_network", Group.WATER, true, true),
        RIVER_TYPE(Kind.DISCRETE, "geogenesis.layer.river_type", "riverType", Group.WATER, true, false),
        ROCK_LAYER(Kind.DISCRETE, "geogenesis.layer.rock_layer", "rockLayer", Group.TERRAIN, false, false),
        ROCK_TYPE(Kind.DISCRETE, "geogenesis.layer.rock_type", "rockType", Group.TERRAIN, false, false),
        VEIN_MAP(Kind.DISCRETE, "geogenesis.layer.vein_map", "veinMap", Group.TERRAIN, true, false);

        public final Kind kind;
        public final String labelKey;
        public final String colormapKey;
        public final Group group;
        public final boolean legendable;
        public final boolean defaultVisible;

        PreviewLayer(Kind kind, String labelKey, String colormapKey, Group group, boolean legendable, boolean defaultVisible) {
            this.kind = kind;
            this.labelKey = labelKey;
            this.colormapKey = colormapKey;
            this.group = group;
            this.legendable = legendable;
            this.defaultVisible = defaultVisible;
        }

        public int index() {
            return ordinal();
        }
    }

    /** 图例条目（离散图层）。 */
    public static final class LegendEntry {
        public final int id;
        public final int color;       // RGB 0xRRGGBB
        public final String labelKey; // 本地化 key（MC 用 I18n，Swing 用 ENGLISH 回退）
        public LegendEntry(int id, int color, String labelKey) {
            this.id = id;
            this.color = color;
            this.labelKey = labelKey;
        }
    }

    // ============================================================
    // 内置色带（停靠点 [pos,r,g,b]∈[0,1]）
    // ============================================================

    // 高程颜色不在这里定义：唯一实现在 {@link HypsoPalette}（与既定 hillshade 探针同源）。
    // 本类只负责按当前 eMin/eMax 烘焙一条 LUT 供图例/科学色带切换使用；
    // 地图像素由 {@link TerrainMapRenderer} 直接调用 HypsoPalette（可按视口极值归一化）。
    // 高对比渐变色带：相邻色阶明显区分（用户反馈「相近色阶变化不明显」）。
    private static final float[][] S_TEMPERATURE = {
            {0.00f, 0.13f, 0.22f, 0.58f},  // 极冷 深蓝
            {0.20f, 0.20f, 0.55f, 0.85f},  // 冷 蓝
            {0.40f, 0.22f, 0.80f, 0.68f},  // 凉 青绿
            {0.55f, 0.45f, 0.82f, 0.30f},  // 温 绿
            {0.70f, 0.95f, 0.85f, 0.22f},  // 暖 黄
            {0.85f, 0.96f, 0.55f, 0.14f},  // 热 橙
            {1.00f, 0.86f, 0.18f, 0.14f},  // 极热 红
    };
    /**
     * 降水色带：干燥棕 → 绿 → 湿润蓝。
     * <p>端点语义沿用参考项目 World-Preview-TFC 的 rainfall 色带（干燥
     * {@code [0.545,0.353,0.196]} → 湿润 {@code [0.235,0.302,0.494]}），中段插绿以增强可读性。</p>
     */
    private static final float[][] S_PRECIPITATION = {
            {0.00f, 0.86f, 0.48f, 0.18f},  // 极干 橙
            {0.22f, 0.95f, 0.68f, 0.28f},  // 干 黄
            {0.45f, 0.80f, 0.85f, 0.36f},  // 中 黄绿
            {0.65f, 0.30f, 0.76f, 0.40f},  // 湿 绿
            {0.85f, 0.15f, 0.65f, 0.60f},  // 很湿 青
            {1.00f, 0.10f, 0.32f, 0.62f},  // 极湿 蓝
    };
    private static final float[][] S_HUMIDITY = {
            {0.00f, 0.80f, 0.62f, 0.30f},  // 干旱 土黄
            {0.25f, 0.62f, 0.72f, 0.28f},  // 半干 黄绿
            {0.50f, 0.38f, 0.70f, 0.34f},  // 湿润 绿
            {0.75f, 0.22f, 0.60f, 0.72f},  // 潮湿 青
            {1.00f, 0.18f, 0.42f, 0.85f},  // 极湿 蓝
    };
    // 大陆性：c<0 海洋 → c>0 内陆。深蓝（海洋）→ 青（近海）→ 橄榄（内陆）→ 棕（深内陆）。
    private static final float[][] S_CONTINENTALITY = {
            {0.00f, 0.10f, 0.30f, 0.65f},  // 海洋 深蓝
            {0.40f, 0.28f, 0.60f, 0.62f},  // 近海 青
            {0.70f, 0.60f, 0.66f, 0.38f},  // 内陆 橄榄
            {1.00f, 0.78f, 0.54f, 0.28f},  // 深内陆 棕
    };
    private static final float[][] S_RELIEF = {
            {0.00f, 0.18f, 0.30f, 0.22f},  // 平 深绿
            {0.30f, 0.35f, 0.55f, 0.28f},  // 缓起伏 绿
            {0.55f, 0.70f, 0.68f, 0.32f},  // 中起伏 黄绿
            {0.78f, 0.85f, 0.60f, 0.30f},  // 强起伏 橙棕
            {1.00f, 0.90f, 0.88f, 0.82f},  // 极强 浅灰白
    };
    private static final float[][] S_LATITUDE = {
            {0.00f, 0.40f, 0.70f, 0.35f},  // 赤道 绿
            {0.35f, 0.80f, 0.82f, 0.40f},  // 亚热带 浅黄绿
            {0.65f, 0.88f, 0.70f, 0.55f},  // 寒带 浅棕
            {1.00f, 0.93f, 0.96f, 0.99f},  // 极地 白
    };
    private static final float[][] S_RIVER_NETWORK = {
            {0.00f, 0.22f, 0.25f, 0.28f},  // 远 深灰
            {0.40f, 0.35f, 0.46f, 0.56f},  // 近河 灰蓝
            {0.70f, 0.20f, 0.56f, 0.86f},  // 河岸 蓝
            {1.00f, 0.45f, 0.92f, 1.00f},  // 河心 亮青
    };

    // 海洋深度色带（用于预览看清海底地貌）
    private static final float[][] S_OCEAN_DEPTH = {
            {0.00f, 0.10f, 0.18f, 0.40f},  // 最深洋盆 — 蓝紫，明显亮于背景
            {0.30f, 0.12f, 0.25f, 0.55f},  // 深海
            {0.55f, 0.18f, 0.40f, 0.72f},  // 大陆坡
            {0.80f, 0.28f, 0.55f, 0.82f},  // 浅海
            {1.00f, 0.50f, 0.78f, 0.92f},  // 海岸
    };

    // 科学色带（用于高程/任意连续图层的可切换色带）
    private static final float[][] S_INFERNO = {
            {0.00f, 0.001f, 0.000f, 0.014f}, {0.20f, 0.270f, 0.010f, 0.330f},
            {0.40f, 0.590f, 0.160f, 0.320f}, {0.60f, 0.860f, 0.350f, 0.180f},
            {0.80f, 0.980f, 0.660f, 0.150f}, {1.00f, 0.990f, 0.990f, 0.760f},
    };
    private static final float[][] S_VIRIDIS = {
            {0.00f, 0.267f, 0.005f, 0.329f}, {0.25f, 0.275f, 0.196f, 0.497f},
            {0.50f, 0.128f, 0.567f, 0.551f}, {0.75f, 0.369f, 0.789f, 0.383f},
            {1.00f, 0.993f, 0.906f, 0.144f},
    };
    private static final float[][] S_PLASMA = {
            {0.00f, 0.050f, 0.030f, 0.530f}, {0.25f, 0.440f, 0.160f, 0.650f},
            {0.50f, 0.790f, 0.280f, 0.510f}, {0.75f, 0.960f, 0.550f, 0.260f},
            {1.00f, 0.940f, 0.980f, 0.130f},
    };
    private static final float[][] S_MAGMA = {
            {0.00f, 0.001f, 0.000f, 0.014f}, {0.25f, 0.290f, 0.070f, 0.350f},
            {0.50f, 0.670f, 0.190f, 0.390f}, {0.75f, 0.920f, 0.400f, 0.280f},
            {1.00f, 0.990f, 0.990f, 0.760f},
    };
    private static final float[][] S_CIVIDIS = {
            {0.00f, 0.000f, 0.130f, 0.300f}, {0.50f, 0.300f, 0.430f, 0.450f},
            {1.00f, 1.000f, 0.930f, 0.280f},
    };
    private static final float[][] S_GRAYSCALE = {
            {0.00f, 0.00f, 0.00f, 0.00f}, {1.00f, 1.00f, 1.00f, 1.00f},
    };

    private static final Map<String, ColorMap> COLORMAPS = new HashMap<>();
    private static final List<String> SCIENTIFIC = Arrays.asList(
            "inferno", "viridis", "plasma", "magma", "cividis", "grayscale", "ocean_depth");

    private static double elevYMin = -64.0;
    private static double elevYMax = 320.0;
    static {
        // 高程色带按定稿 Y 锚点（HypsoPalette）构建；运行时由 setElevationYRange 适配世界高度。
        buildElevationColormap();
        register("temperature", S_TEMPERATURE);
        register("humidity", S_HUMIDITY);
        register("precipitation", S_PRECIPITATION);
        register("continentality", S_CONTINENTALITY);
        register("relief", S_RELIEF);
        register("latitude", S_LATITUDE);
        register("river_network", S_RIVER_NETWORK);
        register("inferno", S_INFERNO);
        register("viridis", S_VIRIDIS);
        register("plasma", S_PLASMA);
        register("magma", S_MAGMA);
        register("cividis", S_CIVIDIS);
        register("grayscale", S_GRAYSCALE);
        register("ocean_depth", S_OCEAN_DEPTH);
        for (ColorMap cm : COLORMAPS.values()) cm.bake(256);
    }

    private static void register(String name, float[][] stops) {
        COLORMAPS.put(name, new ColorMap(name, stops));
    }

    /** 当前高程图层使用的色带名（可被 UI/覆盖切换）。 */
    private static String elevationColormapName = "elevation";

    public static void setElevationColormap(String name) {
        if (COLORMAPS.containsKey(name)) elevationColormapName = name;
    }

    public static String getElevationColormap() {
        return elevationColormapName;
    }

    /** 恢复定稿默认高程色带（青色水面 + 绝对 Y 分档）。 */
    public static void resetElevationColormap() {
        elevationColormapName = "elevation";
    }

    /**
     * 高程图是否额外叠河/湖水域色。
     *
     * <p>定稿渲染器（2026-11-03 定稿 PNG）只有 Hypso 色带 + 光照，河流以<b>下切谷地</b>
     * 呈现。默认关闭以对齐定稿；需要突出水面时可在「显示与色带」页打开
     * （游戏内与独立预览共用这一个开关，不再各有一套）。</p>
     */
    private static boolean hydrologyOnElevation = false;

    public static boolean isHydrologyOnElevation() { return hydrologyOnElevation; }

    public static void setHydrologyOnElevation(boolean v) { hydrologyOnElevation = v; }

    public static void toggleHydrologyOnElevation() { hydrologyOnElevation = !hydrologyOnElevation; }

    /**
     * 高程图层按世界高度 Y 取色：默认色带仍走 {@link HypsoPalette} 的逐像素精确式；
     * 用户在「色带」页选了其它科学色带时，才查当前 LUT（让该控件真正生效）。
     */
    public static int colorElevationY(double y) {
        if ("elevation".equals(elevationColormapName)) return HypsoPalette.colorY(y);
        double pos = clamp((y - elevYMin) / Math.max(1e-6, elevYMax - elevYMin), 0.0, 1.0);
        return continuous(PreviewLayer.ELEVATION, pos);
    }

    public static List<String> scientificColormaps() {
        return new ArrayList<>(SCIENTIFIC);
    }

    // ============================================================
    // 高程色阶映射：按定稿 HypsoPalette 的 Y 绝对分档；图例与地图共用同一条 LUT。
    // ============================================================

    /** 海平面 Y，用于图例海陆分界标注。 */
    private static int seaLevel = 63;

    /**
     * 按定稿渲染器（{@link HypsoPalette}）把当前 Y 范围烘焙成 256 级 LUT（图例/科学色带切换用）。
     * 地图像素不查这条 LUT，而由 {@link TerrainMapRenderer} 直接调用 HypsoPalette.colorY。
     */
    private static void buildElevationColormap() {
        int n = 256;
        float[][] stops = new float[n][4];
        for (int i = 0; i < n; i++) {
            double pos = i / (double) (n - 1);
            double y = elevYMin + pos * (elevYMax - elevYMin);
            int rgb = HypsoPalette.colorY(y);
            stops[i][0] = (float) pos;
            stops[i][1] = ((rgb >> 16) & 0xFF) / 255.0f;
            stops[i][2] = ((rgb >> 8) & 0xFF) / 255.0f;
            stops[i][3] = (rgb & 0xFF) / 255.0f;
        }
        ColorMap cm = new ColorMap("elevation", stops);
        cm.bake(n);
        COLORMAPS.put("elevation", cm);
    }

    /** 设置高程色阶的 Y 范围（定稿色带按世界高度分档）。 */
    public static void setElevationYRange(double minY, double maxY) {
        if (maxY > minY) {
            elevYMin = minY;
            elevYMax = maxY;
            buildElevationColormap();
        }
    }

    /** 设置海平面 Y，用于图例海陆分界标注。 */
    public static void setSeaLevel(int sl) {
        seaLevel = sl;
    }

    // ============================================================
    // 气候图层地形底图模式（数据披地形的表现方式）
    // ============================================================

    /** OFF=纯数据色带；TINT=混入高程彩色带（旧，海洋带蓝绿调）；SHADE=仅按海拔/起伏调亮度，保留数据色相。 */
    public enum TerrainUnderlay { OFF, TINT, SHADE }
    /** 默认采用地形阴影（保留数据色相 + 地形阴影），比 TINT 染色底图更干净，属推荐优化项。 */
    private static TerrainUnderlay terrainUnderlay = TerrainUnderlay.SHADE;

    public static void setTerrainUnderlay(TerrainUnderlay m) { if (m != null) terrainUnderlay = m; }
    public static TerrainUnderlay getTerrainUnderlay() { return terrainUnderlay; }
    public static void cycleTerrainUnderlay() {
        if (terrainUnderlay == TerrainUnderlay.OFF) terrainUnderlay = TerrainUnderlay.TINT;
        else if (terrainUnderlay == TerrainUnderlay.TINT) terrainUnderlay = TerrainUnderlay.SHADE;
        else terrainUnderlay = TerrainUnderlay.OFF;
    }
    /** 地形底图模式的三种取值对应的本地化 key（★ 2026-09-11 i18n：不再硬编码中文，改用 key + 本地化回调）。 */
    private static String terrainUnderlayKey() {
        if (terrainUnderlay == TerrainUnderlay.OFF) return "geogenesis.underlay.off";
        if (terrainUnderlay == TerrainUnderlay.TINT) return "geogenesis.underlay.tint";
        return "geogenesis.underlay.shade";
    }

    /**
     * 返回当前地形底图模式的本地化显示文本。
     *
     * <p>★ 2026-09-11 i18n：MC 侧传 {@code k -> { String s = I18n.get(k); return s.equals(k) ? englishLabel(k) : s; }}，
     * Swing 侧传 {@code GeoPalette::englishLabel}，避免调用方自己拼 key。</p>
     */
    public static String terrainUnderlayLabel(Function<String, String> loc) {
        return loc.apply(terrainUnderlayKey());
    }

    /**
     * 连续图层图例的顶/底语义标签（供 MC PreviewDisplay 与 Swing TerrainPreview 共用）。
     *
     * <p>图例渐变顶部对应 pos=1、底部对应 pos=0；对多数图层 pos=(值+1)/2，故顶=+1、底=-1。
     * ELEVATION 图层由 UI 自行换算 Y 高度，不在此处理。</p>
     *
     * <p>★ 2026-09-11 i18n：不再硬编码中文，改为返回本地化后的文本。
     * MC 侧传 {@code k -> { String s = I18n.get(k); return s.equals(k) ? englishLabel(k) : s; }}，
     * Swing 侧传 {@code GeoPalette::englishLabel}。</p>
     */
    public static String[] continuousLegendLabels(PreviewLayer layer, Function<String, String> loc) {
        return switch (layer) {
            case TEMPERATURE    -> new String[]{loc.apply("geogenesis.legend.temperature.high"),
                                                loc.apply("geogenesis.legend.temperature.low")};
            case HUMIDITY       -> new String[]{loc.apply("geogenesis.legend.humidity.high"),
                                                loc.apply("geogenesis.legend.humidity.low")};
            case PRECIPITATION  -> new String[]{loc.apply("geogenesis.legend.precipitation.high"),
                                                loc.apply("geogenesis.legend.precipitation.low")};
            case CONTINENTALITY -> new String[]{loc.apply("geogenesis.legend.continentality.high"),
                                                loc.apply("geogenesis.legend.continentality.low")};
            case RELIEF         -> new String[]{loc.apply("geogenesis.legend.relief.high"),
                                                loc.apply("geogenesis.legend.relief.low")};
            case LATITUDE       -> new String[]{loc.apply("geogenesis.legend.latitude.north"),
                                                loc.apply("geogenesis.legend.latitude.south")};
            case RIVER_NETWORK  -> new String[]{loc.apply("geogenesis.legend.river_network.high"),
                                                loc.apply("geogenesis.legend.river_network.low")};
            default             -> new String[]{"1.0", "0.0"};
        };
    }

    /**
     * 形态起伏数据→pos 映射：bulk 地形 shape≈0 聚在中灰，signed-gamma(g<1) 拉伸低起伏端，
     * 使平缓丘陵与平原区分更明显，同时保持单调与 0 对称（正=高、负=低）。
     */
    public static double reliefPos(double shape) {
        double g = 0.65;
        double s = Math.signum(shape) * Math.pow(Math.abs(shape), g);
        return clamp(0.5 + 0.5 * s, 0.0, 1.0);
    }

    /**
     * 连续图层图例渐变采样位置：默认线性 p；RELIEF 改为按 shape 扫描并应用 {@link #reliefPos}，
     * 使图例颜色与地图（同 shape→同色、图例位置对应 shape）完全一致。
     */
    public static double legendGradientPos(PreviewLayer layer, double p) {
        if (layer == PreviewLayer.RELIEF) {
            double shape = -1.0 + 2.0 * p;   // p=0→shape -1(低,底), p=1→shape +1(高,顶)
            return reliefPos(shape);
        }
        return p;
    }

    // ============================================================
    // 离散映射默认色
    // ============================================================

    // TERRAIN_TYPE id 与 TerrainClass.ordinal() 严格对齐（顺序/数量必须一致！）：
    // 0 OCEAN,1 DEEP_OCEAN,2 CONTINENTAL_SHELF,3 SUBMARINE_RIDGE,4 SEAMOUNT,
    // 5 LAKE,6 RIVER,7 BEACH,8 PLAIN,9 HILLS,10 PLATEAU,11 MOUNTAINS,
    // 12 PEAK,13 BASIN,14 SNOW(已从图例移除但仍保留颜色对齐),15 VOLCANO,16 VOLCANIC_FIELD
    private static final int[] T_TERRAIN_TYPE = {
            0x2E5C8A, // 0  OCEAN 中蓝
            0x1B3F6B, // 1  DEEP_OCEAN 深蓝
            0x5A9EC8, // 2  CONTINENTAL_SHELF 浅蓝
            0x4A8A6A, // 3  SUBMARINE_RIDGE 青绿
            0x6A7A6A, // 4  SEAMOUNT 暗灰绿
            0x34B4D6, // 5  LAKE 青蓝
            0x2E6FD6, // 6  RIVER 浅蓝
            0xD9C18A, // 7  BEACH 沙黄
            0x6FA84B, // 8  PLAIN 草绿
            0x9BBF5A, // 9  HILLS 黄绿
            0xC2A04A, // 10 PLATEAU 赭黄
            0x8A7A66, // 11 MOUNTAINS 棕
            0xDDE6EE, // 12 PEAK 灰白
            0x7A6FA0, // 13 BASIN 紫灰
            0xFFFFFF, // 14 SNOW 白
            0xE0703C, // 15 VOLCANO 火山橙红（熔岩）
            0xC2603A, // 16 VOLCANIC_FIELD 火山群暗红褐
    };
    // CLIMATE_ZONE id: 与 Zone.ordinal() 对齐
    private static final int[] T_CLIMATE_ZONE = {
            0xC0413B, // TROPICAL A
            0xD9A441, // ARID B
            0x4C9A2A, // TEMPERATE C
            0x3B7DA8, // BOREAL D
            0xE8EEF2, // POLAR E
    };

    // ★ 2026-09-12 地质 Phase T4：ROCK_TYPE / ROCK_LAYER 色表（此前为空占位，无数据源）。
    // ROCK_TYPE id 与 RockType.ordinal() 严格对齐（顺序/数量必须一致！）。
    //   配色按成因分族：变质岩灰紫 / 侵入岩粉白 / 沉积岩黄褐系 / 喷出岩暗黑系。
    private static final int[] T_ROCK_TYPE = {
            0x8A8A96, // 0 GNEISS    片麻岩  变质·高级（灰紫）
            0x6E8A8A, // 1 SCHIST    片岩    变质·中级（青灰）
            0xD8B8B0, // 2 GRANITE   花岗岩  侵入（粉白）
            0xD9C18A, // 3 SANDSTONE 砂岩    沉积·粗粒（沙黄）
            0x5A6B5E, // 4 SHALE     页岩    沉积·细粒（深灰绿）
            0xC8CFC0, // 5 LIMESTONE 石灰岩  沉积·化学（浅灰白）
            0x3A3A42, // 6 BASALT    玄武岩  喷出·基性（黑灰）
            0x7A7A80, // 7 ANDESITE  安山岩  喷出·中性（中灰）
    };
    // ROCK_LAYER id = 出露层号（0=地表/最新 → 3=最深/最老），按深度递增加深
    private static final int[] T_ROCK_LAYER = {
            0xC2A878, 0xA88C64, 0x8E7050, 0x74583C };
    // BIOME id: 与 BiomeClass.ordinal() 严格对齐（顺序/数量必须一致！）。
    // 【2026-09-10】BiomeClass 改为直接绑定真实 MC 群系 ResourceKey，
    //   本表同步重写为 49 项（见 BiomeClassifier.BiomeClass 的声明顺序；新增项追加末尾）。
    // 若 BiomeClass 增删项，本数组须同步增删，否则图例离散索引越界崩溃。
    private static final int[] T_BIOME = {
            0x2E6FD6, // 0  OCEAN
            0x1B3F8F, // 1  DEEP_OCEAN
            0x43D5EE, // 2  WARM_OCEAN
            0x2E9BD6, // 3  LUKEWARM_OCEAN
            0x1B6E9E, // 4  DEEP_LUKEWARM_OCEAN
            0x2B5BA8, // 5  COLD_OCEAN
            0x1B3A78, // 6  DEEP_COLD_OCEAN
            0x7BA7D9, // 7  FROZEN_OCEAN
            0x4A6FA5, // 8  DEEP_FROZEN_OCEAN
            0x34B4D6, // 9  RIVER
            0x9AC7E8, // 10 FROZEN_RIVER
            0x4E6B2E, // 11 SWAMP
            0xE6D29A, // 12 BEACH
            0xEAEAEA, // 13 SNOWY_BEACH
            0x7CB342, // 14 PLAINS
            0x83BB6C, // 15 MEADOW
            0x3F7A2E, // 16 FOREST
            0x6E9B4E, // 17 BIRCH_FOREST
            0x8A7A66, // 18 WINDSWEPT_HILLS
            0x5E7A52, // 19 WINDSWEPT_FOREST
            0xB59A5B, // 20 WINDSWEPT_SAVANNA
            0x1E7A1E, // 21 JUNGLE
            0x4E9A3E, // 22 SPARSE_JUNGLE
            0xBFA83A, // 23 SAVANNA
            0xC2A04A, // 24 SAVANNA_PLATEAU
            0xD9C072, // 25 DESERT
            0xA9552F, // 26 BADLANDS
            0x2F6B4F, // 27 TAIGA
            0x4E8C7A, // 28 SNOWY_TAIGA
            0xDDE6EC, // 29 SNOWY_PLAINS
            0x5C8A6E, // 30 GROVE
            0xC9D6DE, // 31 SNOWY_SLOPES
            0x8A8A8A, // 32 STONY_PEAKS
            0xB0B0B0, // 33 JAGGED_PEAKS
            0xFFFFFF, // 34 FROZEN_PEAKS
            0x2A4F2A, // 35 DARK_FOREST
            0x3F8A3A, // 36 BAMBOO_JUNGLE
            0xE8A6C8, // 37 CHERRY_GROVE
            0xB05A34, // 38 ERODED_BADLANDS
            0x58A64A, // 39 FLOWER_FOREST
            0xD8E8F4, // 40 ICE_SPIKES
            0x3A6B3E, // 41 MANGROVE_SWAMP
            0x8A9B5A, // 42 OLD_GROWTH_BIRCH_FOREST
            0x466B4A, // 43 OLD_GROWTH_PINE_TAIGA
            0x3A5E4A, // 44 OLD_GROWTH_SPRUCE_TAIGA
            0x8E8B82, // 45 STONY_SHORE
            0xD9C94A, // 46 SUNFLOWER_PLAINS
            0x8A7F72, // 47 WINDSWEPT_GRAVELLY_HILLS
            0x9A5B3A, // 48 WOODED_BADLANDS
    };

    private static final Map<PreviewLayer, int[]> discreteDefaults = new EnumMap<>(PreviewLayer.class);
    private static final Map<PreviewLayer, int[]> discreteOverrides = new EnumMap<>(PreviewLayer.class);
    /** 群系调色（BiomeClass.ordinal → RGB）；只影响预览配色，不改世界数据。 */
    private static final Map<Integer, Integer> biomeColorOverrides = new HashMap<>();

    static {
        discreteDefaults.put(PreviewLayer.TERRAIN_TYPE, T_TERRAIN_TYPE);
        discreteDefaults.put(PreviewLayer.CLIMATE_ZONE, T_CLIMATE_ZONE);
        discreteDefaults.put(PreviewLayer.BIOME, T_BIOME);
        // 地表风化层：0 裸岩 / 1 sand / 2 silt / 3 clay / 4 gravel
        discreteDefaults.put(PreviewLayer.SURFACE, new int[]{
                0x8A7F70, 0xD8C08A, 0xB8A88A, 0xA66E5A, 0x9A9A9A});
        // 积雪：0 无 / 1 有
        discreteDefaults.put(PreviewLayer.SNOW, new int[]{0x5A6A70, 0xF2F6F8});
        // RIVER_TYPE：0 无 / 1 大河深蓝 / 2 中河蓝 / 3 小溪浅蓝（按河宽档）
        discreteDefaults.put(PreviewLayer.RIVER_TYPE, new int[]{
                0x3A4A5A, 0x0B2A8C, 0x2E6FD6, 0x9AD8F0});
        // ★ 2026-09-12 地质 Phase T4：填充 ROCK_TYPE / ROCK_LAYER（此前为空占位）
        discreteDefaults.put(PreviewLayer.ROCK_TYPE, T_ROCK_TYPE);
        discreteDefaults.put(PreviewLayer.ROCK_LAYER, T_ROCK_LAYER);
        // 成矿带：0 非成矿带 / 1 成矿带（真实 OreVeins 2D 门控，不伪造矿种）
        discreteDefaults.put(PreviewLayer.VEIN_MAP, new int[]{0x3A4A5A, 0xD8B34A});
    }

    // ============================================================
    // 颜色查询
    // ============================================================

        /** 连续图层单点查询：pos∈[0,1] → RGB(0xRRGGBB)。 */
        public static int continuous(PreviewLayer layer, double pos) {
            String key = (layer == PreviewLayer.ELEVATION) ? elevationColormapName : layer.colormapKey;
            ColorMap cm = COLORMAPS.get(key);
            if (cm == null) cm = COLORMAPS.get("grayscale");
            return cm.getRGB((float) pos);
        }

    /** 离散图层按 id 查询 → RGB(0xRRGGBB)。覆盖优先于默认。 */
    public static int discrete(PreviewLayer layer, int id) {
        if (layer == PreviewLayer.BIOME) {
            Integer biomeOverride = biomeColorOverrides.get(id);
            if (biomeOverride != null) return biomeOverride;
        }
        int[] override = discreteOverrides.get(layer);
        if (override != null && id >= 0 && id < override.length) return override[id];
        int[] def = discreteDefaults.get(layer);
        if (def != null && id >= 0 && id < def.length) return def[id];
        return 0xFF00FF; // 缺失映射：品红
    }

    /**
     * <b>压暗（过滤 / 未选中态）</b> —— ★ v68 提取为公共入口。
     *
     * <p>平面（{@code PlanePainter.grayTint}）与沙盘（{@code sandboxColorSource}）
     * 本来各有一份完全相同的实现。提上来是为了让"选中/过滤"这两个开关
     * <b>在两个视图里必然一致</b>：以前它只在平面生效，沙盘里点色块看不出变化。</p>
     */
    public static int dimForFilter(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int gray = (r * 30 + g * 59 + b * 11) / 100;
        gray = Math.max(48, Math.min(200, gray));
        return (gray << 16) | (gray << 8) | gray;
    }

    /** 简单工具：夹持 double 至 [lo, hi]。 */
    private static double clamp(double v, double lo, double hi) {
        return (v < lo) ? lo : (Math.min(v, hi));
    }

    /** 统一入口：根据图层类型，从 Cell 计算连续位置或离散 id → RGB。 */
    public static int color(PreviewLayer layer, Cell c, int worldX, int worldZ, int minY, int maxY) {
        int base = 0;
        if (layer == PreviewLayer.ELEVATION) {
            // 与 TerrainMapRenderer 共用唯一高程取色入口（Y 绝对分档），不再保留 e 归一化第二套。
            base = colorElevationY(c.height);
        } else if (layer == PreviewLayer.VEIN_MAP) {
            // 真实生产 2D 门控：OreVeins 的成矿带（不伪造矿种/矿量；矿种由 3D 脉体决定）。
            base = discrete(layer,
                    com.geogenesis.worldgen.ore.OreVeins.columnProspective(worldX, worldZ) ? 1 : 0);
        } else if (layer.kind == Kind.DISCRETE) {
            base = discrete(layer, discreteId(layer, c));
        } else {
            double pos = 0.0;
            switch (layer) {
                case TEMPERATURE: pos = (c.temperature + 1.0) * 0.5; break;  // [-1,1] → [0,1]
                case HUMIDITY:    pos = (c.humidity + 1.0) * 0.5; break;     // [-1,1] → [0,1]
                // ★ 2026-09-11 Phase B：降水 ∈ [0,1.5]，实测全局均值 ≈0.27（右偏分布）。
                //   用 sqrt 展宽低值端，否则整幅图挤在色带最干的一小段、看不出结构。
                //   视网上限取 1.2（≈ p99），超出即饱和；映射为非线性但**单调** →
                //   不影响"哪边更湿"的判读方向（图例端点标注为定性文字）。
                case PRECIPITATION: {
                    pos = Math.sqrt(Math.max(0.0, Math.min(1.0, c.precipitation / 1.2)));
                    break;
                }
                case CONTINENTALITY: pos = (c.continentNoise + 1.0) * 0.5; break;
                case RELIEF:      pos = reliefPos(c.shape); break;
                case LATITUDE:    pos = Latitude.latitude01(worldZ); break;
                // ★ 2026-08-14 恢复流量图层：显示粒子侵蚀 discharge 场（液滴路径累积 = 流量图）。
                //   范围 [0, +∞)，log 压缩归一化到 [0,1]（dis≈400 → 1）。
                case RIVER_NETWORK: {
                    double dis = c.riverNetDischarge;
                    pos = dis > 0 ? Math.min(1.0, Math.log1p(dis) / 6.0) : 0.0;
                    break;
                }
                default: pos = 0.0;
            }
            base = continuous(layer, pos);
        }
        // 气候连续图层叠加地形底图（数据披在地形之上，地理图常见表现手法）。
        // 注：图例仍显示纯数据色带（continuous），地形叠加是地图侧的视觉底层，
        // 与 ELEVATION 的色带错配属不同性质——后者是两套色带互不一致（真 bug）。
        if (layer.kind == Kind.CONTINUOUS && layer.group == Group.CLIMATE) {
            base = overlayTerrain(base, c, worldX, worldZ, minY, maxY);
            // 海洋也按同一套气候数据着色（参考图只是没画海洋，不屏蔽海面数据）。
        }
        return base;
    }

    public static int color(PreviewLayer layer, Cell c, int worldX, int worldZ, int minY, int maxY, boolean hydrology) {
        int base = color(layer, c, worldX, worldZ, minY, maxY);
        if (hydrology) return applyHydrology(base, c);
        return base;
    }

    /**
     * 气候图层地形底图：把数据披在地形之上。三种模式（见 {@link TerrainUnderlay}）：
     *  - OFF  : 纯数据色带（图例与地图完全一致）
     *  - TINT : 混入 35% 高程彩色带（旧行为，海洋会带蓝绿色调）
     *  - SHADE: 仅按高程/起伏调制亮度，保留数据色相，呈现干净的地形阴影观感
     */
    private static int overlayTerrain(int climateRGB, Cell c, int worldX, int worldZ, int minY, int maxY) {
        if (terrainUnderlay == TerrainUnderlay.OFF) return climateRGB;
        if (terrainUnderlay == TerrainUnderlay.SHADE) {
            // SHADE 模式：GeoPalette 只返回纯数据色；真实地形阴影由渲染器在像素级
            // 依据高度梯度（applySlopeShading）计算，避免「按高程值假明暗」造成的描边/网格感。
            return climateRGB;
        }
        // TINT：混入 35% 高程彩色带（数据色披在地形彩色之上）
        int terrainRGB = color(PreviewLayer.ELEVATION, c, worldX, worldZ, minY, maxY);
        return blendRGB(climateRGB, terrainRGB, 0.35);
    }

    /**
     * 水文叠加：在任意图层上叠加 model 发布的河/湖水面。
     *
     * <p>2026-11-06：原来只认 {@code lakeMask}，且 {@code PreviewDisplay} 两处调用都把
     * {@code hydrology} 传成 {@code false} ⇒ 游戏内预览窗口完全看不到新水文（独立
     * {@code TerrainPreview} 默认 true 才能看到）。现按 Cell 的发布字段区分：</p>
     * <ul>
     *   <li>湖：{@code lakeMask} → 湖蓝（不区分深浅，身份优先）</li>
     *   <li>河：{@code riverType != 0} 且 {@code fillWater} → 河蓝，
     *       并按计划水位相对地面的水柱厚度略调亮，使深河/浅溪可分辨</li>
     * </ul>
     * <p>{@code riverNetDischarge} 是粒子侵蚀的流量诊断场，不是权威河网，
     * 故不在此处使用（仍由 RIVER_NETWORK 图层单独显示）。</p>
     */
    public static int applyHydrology(int baseRGB, Cell c) {
        if (c.lakeMask) return blendRGB(baseRGB, 0x00B4DC, 0.55);
        // riverType != 0 本身即 column.fillWater()（GeoGenesisTerrain.applyHydrologyValley 发布）。
        if (c.riverType != 0) {
            double depth = Math.max(0.0, Math.min(3.0, c.riverSurfaceY - c.height));
            float mix = (float) (0.40 + 0.12 * depth);
            return blendRGB(baseRGB, 0x1677C8, Math.min(0.70f, mix));
        }
        return baseRGB;
    }

    /**
     * 湖泊水平面：叠在<b>已着色</b>的地表（湖床）之上。
     *
     * <p>湖 = 普通地表 + 水平面：湖床仍按地形/材料正常渲染并接受坡度光照；
     * 水面单独用水平法线受光（{@link MapRelief#flatLightFactor()}），按水深
     * 从半透明（浅水可见湖床）渐变到较实（深水更接近纯水色），不再让水面
     * 继承湖床的坡度明暗。</p>
     *
     * @param groundShadedRgb 已完成地形光照的湖床像素
     * @param depthBlocks     水深（MC block，{@code riverSurfaceY - height}）
     */
    public static int applyLakePlane(int groundShadedRgb, double depthBlocks) {
        double t = Math.min(1.0, Math.max(0.0, depthBlocks) / 4.0);
        double smooth = t * t * (3.0 - 2.0 * t);
        double alpha = 0.66 + 0.22 * smooth;
        int water = scaleRGB(0x00B4DC, MapRelief.flatLightFactor());
        return blendRGB(groundShadedRgb, water, alpha);
    }

    private static int scaleRGB(int rgb, double f) {
        int r = (int) (((rgb >> 16) & 0xFF) * f);
        int g = (int) (((rgb >> 8) & 0xFF) * f);
        int b = (int) ((rgb & 0xFF) * f);
        return (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
    }

    // ============================================================
    // 覆盖接口（MC 资源 / 用户文件）
    // ============================================================

    public static void setLayerColormap(PreviewLayer layer, ColorMap cm) {
        COLORMAPS.put(layer.colormapKey, cm);
        cm.bake(256);
    }

    public static void registerColormap(String name, ColorMap cm) {
        COLORMAPS.put(name, cm);
        cm.bake(256);
    }

    public static void setDiscreteColors(PreviewLayer layer, int[] colors) {
        discreteOverrides.put(layer, colors != null ? colors.clone() : null);
    }

    /** 按名称设置离散覆盖（来自 JSON 资源 / 用户文件）。name 与枚举/名称数组对齐。 */
    public static void setDiscreteColorsByName(PreviewLayer layer, Map<String, int[]> nameToRgb) {
        int n = countIds(layer);
        int[] arr = new int[n];
        int[] def = discreteDefaults.get(layer);
        for (int i = 0; i < n; i++) arr[i] = (def != null && i < def.length) ? def[i] : 0xFF00FF;
        for (Map.Entry<String, int[]> e : nameToRgb.entrySet()) {
            int id = nameToId(layer, e.getKey());
            if (id >= 0 && id < n) {
                int[] c = e.getValue();
                arr[id] = (c[0] << 16) | (c[1] << 8) | c[2];
            }
        }
        discreteOverrides.put(layer, arr);
    }

    private static int nameToId(PreviewLayer layer, String name) {
        switch (layer) {
            case CLIMATE_ZONE:
                try { return Zone.valueOf(name).ordinal(); } catch (IllegalArgumentException ignored) { return -1; }
            case BIOME:
                try { return BiomeClass.valueOf(name).ordinal(); } catch (IllegalArgumentException ignored) { return -1; }
            case TERRAIN_TYPE:
                for (int i = 0; i < TERRAIN_TYPE_NAMES.length; i++) if (TERRAIN_TYPE_NAMES[i].equals(name)) return i;
                return -1;
            default:
                return -1;
        }
    }

    public static void setElevationColormapStops(float[][] stops) {
        ColorMap cm = new ColorMap("elevation", stops);
        cm.bake(256);
        COLORMAPS.put("elevation", cm);
    }

    // ============================================================
    //  设置屏 API（colormap 列表 + 选中 + 群系色）
    // ============================================================

    /** 色带条目，供 {@link com.geogenesis.client.preview.ColormapPanel} 使用 */
    public record ColormapEntry(String name, ColorMap colormap) {}

    /** 获取所有可用色带条目列表 */
    public static List<ColormapEntry> getColormapEntries() {
        List<ColormapEntry> list = new ArrayList<>();
        for (Map.Entry<String, ColorMap> e : COLORMAPS.entrySet()) {
            list.add(new ColormapEntry(e.getKey(), e.getValue()));
        }
        return list;
    }

    /** 获取当前激活的色带条目 */
    public static ColormapEntry getActiveColormap() {
        ColorMap cm = COLORMAPS.get(elevationColormapName);
        return new ColormapEntry(elevationColormapName, cm);
    }

    /** 设置为激活色带（Elevation 图层） */
    public static void setActiveColormap(ColormapEntry entry) {
        elevationColormapName = entry.name();
    }

    /** 获取 BiomeClass 的离散颜色（BIOME 图层；含用户在群系页调过的颜色）。 */
    public static int colorForBiome(int biomeId) {
        Integer override = biomeColorOverrides.get(biomeId);
        if (override != null) return override;
        if (biomeId >= 0 && biomeId < T_BIOME.length) return T_BIOME[biomeId];
        return 0x888888;
    }

    /** 群系默认色（不含用户调色；用于「恢复原色」对比）。 */
    public static int defaultBiomeColor(int biomeId) {
        if (biomeId >= 0 && biomeId < T_BIOME.length) return T_BIOME[biomeId];
        return 0x888888;
    }

    /** 设置群系预览色（仅预览配色；持久化由 BiomeColorStore 负责）。 */
    public static void setBiomeColor(int biomeId, int rgb) {
        biomeColorOverrides.put(biomeId, rgb & 0xFFFFFF);
    }

    /** 恢复单个群系原色；返回是否真的有自定义色被移除。 */
    public static boolean clearBiomeColor(int biomeId) {
        return biomeColorOverrides.remove(biomeId) != null;
    }

    public static void clearAllBiomeColors() {
        biomeColorOverrides.clear();
    }

    /** 当前群系自定义色；无自定义返回 -1。 */
    public static int biomeColorOverride(int biomeId) {
        Integer v = biomeColorOverrides.get(biomeId);
        return v == null ? -1 : v;
    }

    /** 当前所有群系自定义色（ordinal → RGB）的只读快照，供持久化用。 */
    public static Map<Integer, Integer> biomeColorOverridesSnapshot() {
        return new HashMap<>(biomeColorOverrides);
    }

    // ============================================================
    // 图例
    // ============================================================

    public static List<LegendEntry> discreteEntries(PreviewLayer layer) {
        List<LegendEntry> out = new ArrayList<>();
        // 防御：图例数量以「标签枚举/名称数组」为准，避免颜色数组与枚举数量漂移时整窗崩溃。
        int count = Math.min(countIds(layer), labelCount(layer));
        for (int i = 0; i < count; i++) {
            // 【2026-08-03 用户决策】BEACH 不再作为独立地形类型 → 图例隐藏
            // 【2026-08-05 用户决策】PEAK 不再独立分类 → 图例隐藏；RIVER/LAKE 是水文状态非形态 → 图例隐藏（颜色均保留对齐）
            if (layer == PreviewLayer.TERRAIN_TYPE
                    && (i == TerrainClass.BEACH.ordinal() || i == TerrainClass.PEAK.ordinal()
                    || i == TerrainClass.LAKE.ordinal() || i == TerrainClass.RIVER.ordinal())) {
                continue;
            }
            out.add(new LegendEntry(i, discrete(layer, i), discreteLabelKey(layer, i)));
        }
        return out;
    }

    /** 各离散图层的「标签条目数」（枚举/名称数组长度），作为图例迭代上限。 */
    private static int labelCount(PreviewLayer layer) {
        return switch (layer) {
            case CLIMATE_ZONE -> Zone.values().length;
            case BIOME -> BiomeClass.values().length;
            case SURFACE -> 5;
            case SNOW -> 2;
            case TERRAIN_TYPE -> TERRAIN_TYPE_NAMES.length;
            case RIVER_TYPE -> 4; // 0 无 / 1 主河 / 2 MOUTH / 3 支流
            // ★ T4：岩性 / 地层
            case ROCK_TYPE -> RockType.values().length;
            case ROCK_LAYER -> StratumField.LAYER_COUNT;
            case VEIN_MAP -> 2;
            default -> Integer.MAX_VALUE;
        };
    }

    private static int countIds(PreviewLayer layer) {
        int[] o = discreteOverrides.get(layer);
        if (o != null) return o.length;
        int[] d = discreteDefaults.get(layer);
        return d != null ? d.length : 0;
    }

    /** Zone 枚举（A/B/C/D/E）→ 语言文件使用的描述性名称（TROPICAL/ARID/TEMPERATE/BOREAL/POLAR）。 */
    private static String zoneLabelName(Zone z) {
        return switch (z) {
            case A -> "TROPICAL";
            case B -> "ARID";
            case C -> "TEMPERATE";
            case D -> "BOREAL";
            case E -> "POLAR";
        };
    }

    private static String discreteLabelKey(PreviewLayer layer, int id) {
        switch (layer) {
            case CLIMATE_ZONE: return "geogenesis.zone." + zoneLabelName(Zone.values()[id]);
            case BIOME:        return "geogenesis.biome." + BiomeClass.values()[id].name();
            case SURFACE:     return "geogenesis.surface." + id;
            case SNOW:        return "geogenesis.snow." + id;
            case TERRAIN_TYPE: return "geogenesis.terrain_type." + TERRAIN_TYPE_NAMES[id];
            case RIVER_TYPE: return switch (id) {
                case 1 -> "geogenesis.river_type.main";
                case 2 -> "geogenesis.river_type.mouth";
                case 3 -> "geogenesis.river_type.trib";
                default -> "geogenesis.river_type.none";
            };
            // ★ T4：岩性 / 地层
            case ROCK_TYPE:  return "geogenesis.rock." + RockType.values()[id].name();
            case ROCK_LAYER: return "geogenesis.rock_layer." + id;
            case VEIN_MAP:   return "geogenesis.vein." + id;
            default: return layer.labelKey + "." + id;
        }
    }

    /**
     * TERRAIN_TYPE 图例名 —— <b>必须与 {@link TerrainClass} 的声明顺序/数量逐一对应（17 项）</b>。
     *
     * <p>★ 2026-09-11 修复：此前只有 14 项，漏了末尾的 {@code SNOW / VOLCANO / VOLCANIC_FIELD}。
     * 后果有两处：
     * <ol>
     *   <li>{@link #discreteEntries} 取 {@code min(颜色数17, 名称数14)=14} → 图例少 3 条，
     *       而地图上这 3 类<b>照样有颜色</b>（{@code T_TERRAIN_TYPE} 是齐的）→
     *       "图上有一块颜色，图例里查不到"；</li>
     *   <li>{@link #discreteLabelKey} 用本数组下标取名 → 一旦传入 id≥14（如悬停/选中 SNOW 地块）
     *       会 <b>ArrayIndexOutOfBoundsException</b>（此前因图例上限恰好 14 而侥幸未触发）。</li>
     * </ol>
     * 两处根因相同：<b>手工平行表</b>随枚举增删而漂移。已由 {@code PaletteProbe} 的
     * 「离散图层一致性自检」兜住（检查颜色数 / 名称数 / 语言 key 三方对齐）。</p>
     */
    private static final String[] TERRAIN_TYPE_NAMES = {
            "OCEAN", "DEEP_OCEAN", "CONTINENTAL_SHELF", "SUBMARINE_RIDGE", "SEAMOUNT",
            "LAKE", "RIVER", "BEACH", "PLAIN", "HILLS", "PLATEAU",
            "MOUNTAINS", "PEAK", "BASIN", "SNOW", "VOLCANO", "VOLCANIC_FIELD"
    };

    /** Swing 端图例英文回退（避免缺失翻译时显示 key）。 */
    public static String englishLabel(String labelKey) {
        return ENGLISH.getOrDefault(labelKey, labelKey);
    }

    private static final Map<String, String> ENGLISH = new HashMap<>();
    static {
        // 图层标题
        ENGLISH.put("geogenesis.layer.elevation", "Elevation");
        ENGLISH.put("geogenesis.layer.temperature", "Temperature");
        ENGLISH.put("geogenesis.layer.humidity", "Humidity");
        ENGLISH.put("geogenesis.layer.precipitation", "Precipitation");
        ENGLISH.put("geogenesis.layer.continentality", "Continentality");
        ENGLISH.put("geogenesis.layer.relief", "Relief");
        ENGLISH.put("geogenesis.layer.latitude", "Latitude");
        ENGLISH.put("geogenesis.layer.climate_zone", "Climate Zone");
        ENGLISH.put("geogenesis.layer.biome", "Biome");
        ENGLISH.put("geogenesis.layer.surface", "Surface Material");
        ENGLISH.put("geogenesis.layer.snow", "Snow Cover");
        ENGLISH.put("geogenesis.surface.0", "Bare Rock");
        ENGLISH.put("geogenesis.surface.1", "Sand");
        ENGLISH.put("geogenesis.surface.2", "Silt");
        ENGLISH.put("geogenesis.surface.3", "Clay");
        ENGLISH.put("geogenesis.surface.4", "Gravel");
        ENGLISH.put("geogenesis.snow.0", "No Snow");
        ENGLISH.put("geogenesis.snow.1", "Snow");
        ENGLISH.put("geogenesis.layer.terrain_type", "Terrain Type");
        ENGLISH.put("geogenesis.layer.river_network", "Flow Accumulation");
        ENGLISH.put("geogenesis.layer.river_type", "River Type");
        ENGLISH.put("geogenesis.river_type.none", "None");
        ENGLISH.put("geogenesis.river_type.main", "Main River");
        ENGLISH.put("geogenesis.river_type.mouth", "River Mouth");
        ENGLISH.put("geogenesis.river_type.trib", "Tributary");
        // 气候带
        ENGLISH.put("geogenesis.zone.TROPICAL", "Tropical (A)");
        ENGLISH.put("geogenesis.zone.ARID", "Arid (B)");
        ENGLISH.put("geogenesis.zone.TEMPERATE", "Temperate (C)");
        ENGLISH.put("geogenesis.zone.BOREAL", "Boreal (D)");
        ENGLISH.put("geogenesis.zone.POLAR", "Polar (E)");
        ENGLISH.put("geogenesis.terrain_type.OCEAN", "Ocean");
        ENGLISH.put("geogenesis.terrain_type.DEEP_OCEAN", "Deep Ocean");
        ENGLISH.put("geogenesis.terrain_type.CONTINENTAL_SHELF", "Continental Shelf");
        ENGLISH.put("geogenesis.terrain_type.SUBMARINE_RIDGE", "Mid-Ocean Ridge");
        ENGLISH.put("geogenesis.terrain_type.SEAMOUNT", "Seamount");
        ENGLISH.put("geogenesis.terrain_type.LAKE", "Lake");
        ENGLISH.put("geogenesis.terrain_type.RIVER", "River");
        ENGLISH.put("geogenesis.terrain_type.BEACH", "Beach");
        ENGLISH.put("geogenesis.terrain_type.PLAIN", "Plain");
        ENGLISH.put("geogenesis.terrain_type.HILLS", "Hills");
        ENGLISH.put("geogenesis.terrain_type.PLATEAU", "Plateau");
        ENGLISH.put("geogenesis.terrain_type.MOUNTAINS", "Mountains");
        ENGLISH.put("geogenesis.terrain_type.PEAK", "Peak");
        ENGLISH.put("geogenesis.terrain_type.BASIN", "Basin/Rift");
        // ★ 2026-09-11 补：TerrainClass 后 3 项此前既无图例名也无英文名
        ENGLISH.put("geogenesis.terrain_type.SNOW", "Snow");
        ENGLISH.put("geogenesis.terrain_type.VOLCANO", "Volcano");
        ENGLISH.put("geogenesis.terrain_type.VOLCANIC_FIELD", "Volcanic Field");
        ENGLISH.put("geogenesis.terrain_type.CONTINENTAL_SHELF", "Continental Shelf");
        ENGLISH.put("geogenesis.terrain_type.SUBMARINE_RIDGE", "Mid-Ocean Ridge");
        ENGLISH.put("geogenesis.terrain_type.SEAMOUNT", "Seamount");
        // 地质图层（预留）
        ENGLISH.put("geogenesis.layer.rock_layer", "Rock Layer");
        ENGLISH.put("geogenesis.layer.rock_type", "Rock Type");
        ENGLISH.put("geogenesis.layer.vein_map", "Ore Belt");
        ENGLISH.put("geogenesis.vein.0", "Outside Belt");
        ENGLISH.put("geogenesis.vein.1", "Ore Belt");
        // ★ 2026-09-12 地质 Phase T4：岩性名（8 种）
        ENGLISH.put("geogenesis.rock.GNEISS", "Gneiss");
        ENGLISH.put("geogenesis.rock.SCHIST", "Schist");
        ENGLISH.put("geogenesis.rock.GRANITE", "Granite");
        ENGLISH.put("geogenesis.rock.SANDSTONE", "Sandstone");
        ENGLISH.put("geogenesis.rock.SHALE", "Shale");
        ENGLISH.put("geogenesis.rock.LIMESTONE", "Limestone");
        ENGLISH.put("geogenesis.rock.BASALT", "Basalt");
        ENGLISH.put("geogenesis.rock.ANDESITE", "Andesite");
        // ★ T4：地层号名（0=地表/最新 → 3=最深/最老）
        ENGLISH.put("geogenesis.rock_layer.0", "Layer 1 (surface)");
        ENGLISH.put("geogenesis.rock_layer.1", "Layer 2");
        ENGLISH.put("geogenesis.rock_layer.2", "Layer 3");
        ENGLISH.put("geogenesis.rock_layer.3", "Layer 4 (deep)");
        // ★ 2026-09-11 i18n：地形底图模式 + 连续图层图例端点（中英双语文本的 key）
        ENGLISH.put("geogenesis.underlay.off", "Off");
        ENGLISH.put("geogenesis.underlay.tint", "Tinted");
        ENGLISH.put("geogenesis.underlay.shade", "Hillshade");
        ENGLISH.put("geogenesis.legend.temperature.high", "Hot +1");
        ENGLISH.put("geogenesis.legend.temperature.low", "Cold -1");
        ENGLISH.put("geogenesis.legend.humidity.high", "Wet +1");
        ENGLISH.put("geogenesis.legend.humidity.low", "Dry -1");
        ENGLISH.put("geogenesis.legend.precipitation.high", "High");
        ENGLISH.put("geogenesis.legend.precipitation.low", "Low");
        ENGLISH.put("geogenesis.legend.continentality.high", "Continental +1");
        ENGLISH.put("geogenesis.legend.continentality.low", "Oceanic -1");
        ENGLISH.put("geogenesis.legend.relief.high", "High");
        ENGLISH.put("geogenesis.legend.relief.low", "Low");
        ENGLISH.put("geogenesis.legend.latitude.north", "North");
        ENGLISH.put("geogenesis.legend.latitude.south", "South");
        ENGLISH.put("geogenesis.legend.river_network.high", "High Flow");
        ENGLISH.put("geogenesis.legend.river_network.low", "Low Flow");
        // ★ 2026-09-11 i18n：显示设置面板
        ENGLISH.put("geogenesis.settings.display.underlay", "Climate Terrain Underlay");
        ENGLISH.put("geogenesis.settings.display.cell_borders", "Cell Borders");
        ENGLISH.put("geogenesis.settings.display.tile_borders", "Erosion Tile Borders");
        ENGLISH.put("geogenesis.settings.display.drag_simplify", "Simplify While Dragging");
        ENGLISH.put("geogenesis.settings.display.filter_mode", "Type Filter Mode");
        ENGLISH.put("geogenesis.settings.display.locate_spawn", "Locate Spawn");
        ENGLISH.put("geogenesis.preview.large_area", "Wide");
        ENGLISH.put("geogenesis.biome.OCEAN", "Ocean");
        ENGLISH.put("geogenesis.biome.DEEP_OCEAN", "Deep Ocean");
        ENGLISH.put("geogenesis.biome.COLD_OCEAN", "Cold Ocean");
        ENGLISH.put("geogenesis.biome.DEEP_COLD_OCEAN", "Deep Cold Ocean");
        ENGLISH.put("geogenesis.biome.FROZEN_OCEAN", "Frozen Ocean");
        ENGLISH.put("geogenesis.biome.DEEP_FROZEN_OCEAN", "Deep Frozen Ocean");
        ENGLISH.put("geogenesis.biome.LUKEWARM_OCEAN", "Lukewarm Ocean");
        ENGLISH.put("geogenesis.biome.DEEP_LUKEWARM_OCEAN", "Deep Lukewarm Ocean");
        ENGLISH.put("geogenesis.biome.WARM_OCEAN", "Warm Ocean");
        ENGLISH.put("geogenesis.biome.BEACH", "Beach");
        ENGLISH.put("geogenesis.biome.SNOWY_BEACH", "Snowy Beach");
        ENGLISH.put("geogenesis.biome.FROZEN_PEAKS", "Frozen Peaks");
        ENGLISH.put("geogenesis.biome.STONY_PEAKS", "Stony Peaks");
        ENGLISH.put("geogenesis.biome.SNOWY_SLOPES", "Snowy Slopes");
        ENGLISH.put("geogenesis.biome.WINDSWEPT_HILLS", "Windswept Hills");
        ENGLISH.put("geogenesis.biome.WINDSWEPT_FOREST", "Windswept Forest");
        ENGLISH.put("geogenesis.biome.SNOWY_TAIGA", "Snowy Taiga");
        ENGLISH.put("geogenesis.biome.SNOWY_PLAINS", "Snowy Plains");
        ENGLISH.put("geogenesis.biome.OLD_GROWTH_PINE_TAIGA", "Old Growth Pine Taiga");
        ENGLISH.put("geogenesis.biome.TAIGA", "Taiga");
        ENGLISH.put("geogenesis.biome.PLAINS", "Plains");
        ENGLISH.put("geogenesis.biome.FOREST", "Forest");
        ENGLISH.put("geogenesis.biome.BIRCH_FOREST", "Birch Forest");
        ENGLISH.put("geogenesis.biome.DARK_FOREST", "Dark Forest");
        ENGLISH.put("geogenesis.biome.BAMBOO_JUNGLE", "Bamboo Jungle");
        ENGLISH.put("geogenesis.biome.CHERRY_GROVE", "Cherry Grove");
        ENGLISH.put("geogenesis.biome.ERODED_BADLANDS", "Eroded Badlands");
        ENGLISH.put("geogenesis.biome.FLOWER_FOREST", "Flower Forest");
        ENGLISH.put("geogenesis.biome.ICE_SPIKES", "Ice Spikes");
        ENGLISH.put("geogenesis.biome.MANGROVE_SWAMP", "Mangrove Swamp");
        ENGLISH.put("geogenesis.biome.OLD_GROWTH_BIRCH_FOREST", "Old Growth Birch Forest");
        ENGLISH.put("geogenesis.biome.OLD_GROWTH_PINE_TAIGA", "Old Growth Pine Taiga");
        ENGLISH.put("geogenesis.biome.OLD_GROWTH_SPRUCE_TAIGA", "Old Growth Spruce Taiga");
        ENGLISH.put("geogenesis.biome.STONY_SHORE", "Stony Shore");
        ENGLISH.put("geogenesis.biome.SUNFLOWER_PLAINS", "Sunflower Plains");
        ENGLISH.put("geogenesis.biome.WINDSWEPT_GRAVELLY_HILLS", "Windswept Gravelly Hills");
        ENGLISH.put("geogenesis.biome.WOODED_BADLANDS", "Wooded Badlands");
        ENGLISH.put("geogenesis.biome.DESERT", "Desert");
        ENGLISH.put("geogenesis.biome.SAVANNA", "Savanna");
        ENGLISH.put("geogenesis.biome.SAVANNA_PLATEAU", "Savanna Plateau");
        ENGLISH.put("geogenesis.biome.JUNGLE", "Jungle");
        ENGLISH.put("geogenesis.biome.SPARSE_JUNGLE", "Sparse Jungle");
        ENGLISH.put("geogenesis.biome.RIVER", "River");
        ENGLISH.put("geogenesis.biome.FROZEN_RIVER", "Frozen River");
        ENGLISH.put("geogenesis.biome.SWAMP", "Swamp");
        ENGLISH.put("geogenesis.biome.MEADOW", "Meadow");
        ENGLISH.put("geogenesis.biome.WINDSWEPT_SAVANNA", "Windswept Savanna");
        ENGLISH.put("geogenesis.biome.BADLANDS", "Badlands");
        ENGLISH.put("geogenesis.biome.GROVE", "Grove");
        ENGLISH.put("geogenesis.biome.JAGGED_PEAKS", "Jagged Peaks");
    }

    // ============================================================
    // 离散 id 计算（来自 Cell 布尔标记/分类器）
    // ============================================================

    private static int discreteId(PreviewLayer layer, Cell c) {
        switch (layer) {
            case CLIMATE_ZONE: return ClimateZone.classify(c).ordinal();
            case BIOME:        return BiomeClassifier.classify(c).ordinal();
            case SURFACE: {
                if (c.material == null || !c.material.hasRegolith()) return 0;
                int grain = c.material.dominantGrain();
                return grain < 0 ? 0 : grain + 1;
            }
            case SNOW:         return c.isSnow ? 1 : 0;
            case TERRAIN_TYPE: return terrainTypeId(c);
            case RIVER_TYPE:   return c.riverType; // 0 无 / 1 主河 / 2 MOUTH / 3 支流
            // ★ 2026-09-12 地质 Phase T4：地层/岩性（此前落 default -> 0，无数据）
            case ROCK_TYPE:    return c.rockTypeId;
            case ROCK_LAYER:   return c.rockLayer;
            default: return 0;
        }
    }

    /** 公开：计算 Cell 在指定离散图层的离散条目 id（供预览选中高亮与图例点击对齐，保证置灰与图例同 id）。 */
    public static int discreteIdForCell(PreviewLayer layer, Cell c) {
        return discreteId(layer, c);
    }

    // TERRAIN_TYPE id 与 TerrainClass.ordinal() 对齐
    // 【2026-08-05 用户决策】河流/湖泊是水文状态而非地形形态：不再用 riverMask/lakeMask
    // 覆盖显示（看水文请用 RIVER_NETWORK 图层）；游戏灌水/群系走独立字段，不受影响。
    private static int terrainTypeId(Cell c) {
        return c.terrainType.ordinal();
    }

    // ============================================================
    // 像素格式转换 / 颜色工具
    // ============================================================

    /** RGB(0xRRGGBB) → ABGR(0xAABBGGRR)，供 MC NativeImage.setPixelRGBA 使用。 */
    public static int toABGR(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return 0xFF000000 | (b << 16) | (g << 8) | r;
    }

    /** RGB(0xRRGGBB) → ARGB(0xAARRGGBB)，供 GuiGraphics.fill() 使用（MC 图形层）。 */
    public static int toARGB(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** ABGR(0xAABBGGRR) → RGB(0xRRGGBB)。 */
    public static int toRGB(int abgr) {
        int r = abgr & 0xFF;
        int g = (abgr >> 8) & 0xFF;
        int b = (abgr >> 16) & 0xFF;
        return (r << 16) | (g << 8) | b;
    }

    private static int blendRGB(int base, int overlay, double s) {
        int br = (base >> 16) & 0xFF, bg = (base >> 8) & 0xFF, bb = base & 0xFF;
        int or = (overlay >> 16) & 0xFF, og = (overlay >> 8) & 0xFF, ob = overlay & 0xFF;
        int r = (int) (br * (1 - s) + or * s);
        int g = (int) (bg * (1 - s) + og * s);
        int b = (int) (bb * (1 - s) + ob * s);
        return (r << 16) | (g << 8) | b;
    }
}
