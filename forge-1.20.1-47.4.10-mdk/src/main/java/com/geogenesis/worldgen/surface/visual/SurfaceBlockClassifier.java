package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.climate.ClimateThresholds;
import com.geogenesis.worldgen.terrain.RockType;
import com.geogenesis.worldgen.terrain.StratumField;

/**
 * R004 §2.2：地表分类 → 原版方块映射（纯 Java，无 MC 注册表）。
 *
 * <p><b>只选原版方块</b>，不新增；方块 ID 用命名空间字符串，V1 探针按它上色，
 * V2 落块层按它查 {@code Blocks}。分类由 {@link SurfaceVisualInput} 的物理字段驱动，
 * 不叠加装饰噪声。</p>
 *
 * <p><b>过渡</b>：类别分数是 smoothstep 连续的；分数接近时用逐格确定性抖动决胜
 * （与 {@code SurfaceCover} 同一手法），不沿阈值等值线产生硬边（铁律 4）。</p>
 *
 * <p><b>2026-12-17 现状</b>：本分类器已由 {@code GeoGenesisGenerator.fillTerrainColumn}
 * 接入实机落块（与 {@code BlockTerrainSceneFactory}/{@code ForestSceneFactory} 预览同源；
 * 水域/海滩在 SurfaceTile 可用时也由本分类器决定）。{@code delta} 仍由表面高度/坡度体现，
 * 未作为独立沉积量字段；ALLUVIUM 仍用“低坡 + 近水 + 细粒”近似（provisional）。</p>
 */
public final class SurfaceBlockClassifier {

    public enum SurfaceClass {
        CLIFF, SCREE, ALLUVIUM, SOIL, DRY, SNOW, WATER_BED
    }

    /** 分类结果：类别 + 主导原版方块 + 竞争分数（调试/混合用）。 */
    public record Decision(SurfaceClass surfaceClass, String blockId,
                           double cliff, double scree, double alluvium,
                           double soil, double dry, double snow) {
    }

    /** 分数接近时的逐格抖动幅度（0..1 分数单位）。 */
    public static final double TIE_JITTER = 0.10;
    /**
     * 坡度阈值（tan 坡角，block/block）：低坡平地、碎石坡起始（休止角以下的山坡土壤仍可存留）、
     * 裸岩陡崖起始。按现实地貌与 MC 体素尺度标定（用户口径：MC 里 30° 左右完全没问题）：
     * 草/土可保持到约 30°，碎石坡从约 30° 起，裸岩陡崖从约 42° 起。
     */
    public static final double SLOPE_LOW = 0.14;
    public static final double SLOPE_SCREE = 0.55;
    public static final double SLOPE_CLIFF = 0.85;

    private SurfaceBlockClassifier() {
    }

    public static Decision classify(SurfaceVisualInput in) {
        return decide(in, in.x(), in.z(), 7.0);
    }

    /**
     * 按 MC block 坐标分类：抖动噪声按 block 坐标（波长仍为 7wu）采样，
     * 让 1wu 内的 2×2 方块也能按各自块坐标决胜（配合 {@code SurfaceVisualAdapter.sampleBlock}）。
     */
    public static Decision classifyAtBlock(SurfaceVisualInput in, int blockX, int blockZ) {
        double cb = in.cellBlocks() > 0 ? in.cellBlocks() : 1.0;
        return decide(in, blockX, blockZ, 7.0 * cb);
    }

    private static Decision decide(SurfaceVisualInput in, double jitterX, double jitterZ,
                                   double jitterScale) {
        // 1) 水面是硬状态：水床类别不参与陆地竞争。
        if (in.underwater()) {
            return new Decision(SurfaceClass.WATER_BED, waterBedBlock(in),
                    0, 0, 0, 0, 0, 0);
        }
        // 1b) 海面同层干滩（e<0 但放不下海面水块）：按沙滩着色，
        // 不再按陆地竞争铺水床黏土/砾石；预览与落块共用本分类器。
        if (in.groundE() < 0.0) {
            return new Decision(SurfaceClass.ALLUVIUM, "minecraft:sand",
                    0, 0, 1, 0, 0, 0);
        }
        // 2) 积雪：e 过雪线或温度极低（与 BaseWorldSampler.isSnow 同源判据）。
        boolean snow = (in.groundE() > 0.0
                && (in.groundE() > in.snowLineE() || in.temperature() < -0.52));
        if (snow) {
            return new Decision(SurfaceClass.SNOW, snowBlock(in),
                    0, 0, 0, 0, 0, 1);
        }
        // 3) 陆上五类竞争（smoothstep 连续分数 + 抖动决胜）。
        double slope = in.slope();
        double wetW = smoothstep(-0.15, 0.35, in.humidity());
        double dryW = 1.0 - smoothstep(-0.35, 0.05, in.humidity());
        double hotW = smoothstep(0.25, 0.75, in.temperature());
        // 风化层 P50 实测约 0.36~0.52 blocks：归一化尺度放宽到 0.9 blocks，并叠加湿润植被造土潜力，
        // 避免把半米级土层整体当裸岩。湿地的有机泥炭土能保住土被，抑制碎石坡/陡崖裸岩。
        double regolithW = smoothstep(0.0, 0.9, in.regolithBlocks());
        double organicCover = in.regolithBlocks() > 0.05 ? 0.55 * wetW * (1.0 - dryW) : 0.0;
        double soilCover = Math.max(regolithW, organicCover);
        double wetlandSuppress = smoothstep(0.15, 0.45, in.wetland());
        double gravelShare = in.gravel() / Math.max(1e-9, in.gravel() + in.fines());
        double fineW = smoothstep(0.15, 0.75, in.fines());
        // 高度带：接近雪线的中高山植被覆盖降低、岩石出露增加；低地保持土被/冲积为主。
        double highland = smoothstep(in.snowLineE() - 0.40, in.snowLineE() - 0.05, in.groundE());

        double cliff = smoothstep(SLOPE_CLIFF, 1.35, slope) * (0.45 + 0.55 * (1.0 - soilCover))
                * (1.0 - 0.6 * wetlandSuppress) * (1.0 + 0.8 * highland);
        double scree = smoothstep(SLOPE_SCREE, 1.0, slope) * (0.20 + 0.80 * gravelShare)
                * (1.0 - 0.55 * soilCover) * (1.0 - 0.85 * wetlandSuppress) * (1.0 + 0.55 * highland);
        // 冲积物（ALLUVIUM）是沉积现象：集中在近水与低洼平缓地；非近水不再给 0.45 高底分（防旱地铺砾石）。
        double alluvium = (1.0 - smoothstep(0.10, 0.35, slope))
                * (in.nearWater() ? 1.0 : 0.15) * (0.35 + 0.65 * fineW) * (1.0 - 0.5 * highland);
        // 土壤随坡度缓降（陡坡水土流失增强）：约 30° 内满幅、45°+ 渐无，不在一有角度就归零。
        // 干热沙漠（与 BiomeClassifier 的 desert 门槛同源）抑制草/土覆盖，保持 desert 固定沙/陶瓦配色。
        double desertGate = smoothstep(ClimateThresholds.current().tempHot() - 0.04,
                ClimateThresholds.current().tempHot() + 0.04, in.temperature()) * dryW;
        double soil = (1.0 - smoothstep(0.55, 1.15, slope)) * soilCover
                * (0.45 + 0.55 * wetW) * (1.0 - 0.55 * highland) * (1.0 - 0.95 * desertGate);
        double dry = (1.0 - smoothstep(0.40, 0.95, slope))
                * dryW * (0.45 + 0.55 * Math.max(hotW, 0.3)) * (0.35 + 0.65 * soilCover);

        double best = cliff + jitter(jitterX, jitterZ, jitterScale, 0);
        double second = Double.NEGATIVE_INFINITY;
        SurfaceClass cls = SurfaceClass.CLIFF;
        SurfaceClass alt = SurfaceClass.SCREE;

        double v = scree + jitter(jitterX, jitterZ, jitterScale, 1);
        if (v > best) { second = best; best = v; alt = cls; cls = SurfaceClass.SCREE; }
        else if (v > second) { second = v; alt = SurfaceClass.SCREE; }

        v = alluvium + jitter(jitterX, jitterZ, jitterScale, 2);
        if (v > best) { second = best; best = v; alt = cls; cls = SurfaceClass.ALLUVIUM; }
        else if (v > second) { second = v; alt = SurfaceClass.ALLUVIUM; }

        v = soil + jitter(jitterX, jitterZ, jitterScale, 3);
        if (v > best) { second = best; best = v; alt = cls; cls = SurfaceClass.SOIL; }
        else if (v > second) { second = v; alt = SurfaceClass.SOIL; }

        v = dry + jitter(jitterX, jitterZ, jitterScale, 4);
        if (v > best) { second = best; best = v; alt = cls; cls = SurfaceClass.DRY; }
        else if (v > second) { second = v; alt = SurfaceClass.DRY; }

        // 软过渡：两类分数接近时，用空间相关斑块噪声按比例混插次类方块，避免大面积纯团块硬边。
        double ratio = best > 1e-6 ? second / best : 0.0;
        if (second > 0.0 && ratio > 0.74) {
            double p = 0.5 * smoothstep(0.74, 1.0, ratio);
            double n = VisualNoise.value01(jitterX, jitterZ, Math.max(2.0, jitterScale * 0.35), 91);
            if (n < p) cls = alt;
        }

        String block = blockForClass(cls, in, wetW, dryW, regolithW, jitterX, jitterZ, jitterScale);
        return new Decision(cls, block, cliff, scree, alluvium, soil, dry, 0);
    }

    private static String blockForClass(SurfaceClass cls, SurfaceVisualInput in, double wetW,
                                        double dryW, double regolithW,
                                        double jx, double jz, double scale) {
        return switch (cls) {
            case CLIFF -> rockBlock(in);
            case SCREE -> screeBlock(in, jx, jz, scale);
            case ALLUVIUM -> alluviumBlock(in);
            case SOIL -> soilBlock(in, wetW, regolithW);
            case DRY -> dryBlock(in, dryW);
            case SNOW -> snowBlock(in);
            case WATER_BED -> waterBedBlock(in);
        };
    }

    // ==================== 方块映射 ====================

    /**
     * 当前列出露岩性：优先读真实岩层序列 {@code rockSeqPacked}（按海拔分带偏移层号，
     * 让陡崖随高度显不同岩层条带），未知序列回退 {@code rockTypeId}。
     */
    private static RockType exposedRock(SurfaceVisualInput in) {
        if (in.rockSeqPacked() != 0) {
            int layerOffset = (int) Math.floor(Math.max(0.0, in.groundE()) * 14.0);
            return rockOf(StratumField.seqAt(in.rockSeqPacked(), in.rockLayer() + layerOffset));
        }
        return rockOf(in.rockTypeId());
    }

    /**
     * 露岩：按出露岩性与干旱程度映射原版岩块。
     * <p>贴图取色口径（原版 1.20.1 贴图实测均值）：`gravel`(131,127,126) 与 `stone`(125,125,125)
     * 几乎同色；`deepslate`(80,80,82) 过暗且原版只在地下深部出露，地表页岩出露改 `stone`；
     * 石灰岩用原版 `calcite`(223,224,220)（近石灰白，取代过花的 diorite）。</p>
     */
    public static String rockBlock(SurfaceVisualInput in) {
        RockType rock = exposedRock(in);
        boolean arid = in.humidity() < -0.25;
        return switch (rock) {
            case GNEISS -> arid ? "minecraft:terracotta" : "minecraft:stone";
            case SCHIST -> "minecraft:andesite";
            case GRANITE -> "minecraft:granite";
            case SANDSTONE -> arid ? "minecraft:red_sandstone" : "minecraft:sandstone";
            case SHALE -> "minecraft:stone";
            case LIMESTONE -> "minecraft:calcite";
            case BASALT -> "minecraft:basalt";
            case ANDESITE -> "minecraft:andesite";
        };
    }

    public static String screeBlock(SurfaceVisualInput in) {
        return screeBlock(in, in.x(), in.z(), 7.0 * Math.max(1.0, in.cellBlocks()));
    }

    /**
     * 碎石坡方块：同一色系岩块混配（`gravel`/`stone`/`andesite`/`tuff` 贴图均约 125~136 灰度），
     * 用空间相关斑块挑选，不再整片单铺 `gravel` 纹理块。
     */
    public static String screeBlock(SurfaceVisualInput in, double jx, double jz, double scale) {
        RockType rock = exposedRock(in);
        double n = VisualNoise.value01(jx, jz, Math.max(2.5, scale * 0.25), 37);
        if (rock == RockType.BASALT || rock == RockType.ANDESITE) {
            return n < 0.45 ? "minecraft:tuff" : n < 0.8 ? "minecraft:gravel" : "minecraft:andesite";
        }
        if (rock == RockType.LIMESTONE) {
            return n < 0.4 ? "minecraft:calcite" : n < 0.8 ? "minecraft:gravel" : "minecraft:stone";
        }
        if (rock == RockType.SANDSTONE) {
            return n < 0.35 ? "minecraft:sandstone" : "minecraft:gravel";
        }
        return n < 0.42 ? "minecraft:gravel" : n < 0.78 ? "minecraft:stone" : "minecraft:andesite";
    }

    /** 冲积：湿地给泥/黏土（múd/clay），普通按粒度主导与水深；材料全空兜底给泥土而非砾石。 */
    public static String alluviumBlock(SurfaceVisualInput in) {
        double gravel = in.gravel(), sand = in.sand(), silt = in.silt(), clay = in.clay();
        double total = gravel + sand + silt + clay;
        if (in.wetland() >= 0.30 && in.waterDepth() < 1.5) {
            if (clay >= silt + sand && clay >= 0.35) return "minecraft:clay";
            return "minecraft:mud";
        }
        if (total < 1e-6) {
            return in.wetland() >= 0.20 ? "minecraft:mud" : "minecraft:dirt";
        }
        if (in.waterDepth() > 3.0) {
            return clay >= silt ? "minecraft:clay" : "minecraft:mud";
        }
        if (gravel >= sand && gravel >= silt && gravel >= clay) {
            return "minecraft:gravel";
        }
        if (sand >= silt && sand >= clay) {
            RockType rock = rockOf(in.rockTypeId());
            return (in.humidity() < -0.25 && rock == RockType.SANDSTONE
                    && in.temperature() >= ClimateThresholds.current().tempHot())
                    ? "minecraft:red_sand" : "minecraft:sand";
        }
        if (clay >= silt) return "minecraft:clay";
        return "minecraft:packed_mud";
    }

    /** 土壤：冷湿针叶林 podzol、水边湿洼 moss、湿地铁草/泥炭原、薄层粗土、其余草方块。 */
    public static String soilBlock(SurfaceVisualInput in, double wetW, double regolithW) {
        if (in.temperature() >= ClimateThresholds.current().tempHot()
                && in.humidity() < -0.10 && in.wetland() < 0.30 && !in.nearWater()) {
            return "minecraft:sand";
        }
        if (in.temperature() < -0.15 && wetW > 0.35) return "minecraft:podzol";
        if (in.wetland() >= 0.30) {
            if (in.sand() >= 0.50 && regolithW < 0.25) return "minecraft:packed_mud";
            if (in.nearWater() && wetW > 0.55) return "minecraft:moss_block";
            if (regolithW < 0.18 && in.wetland() >= 0.50) return "minecraft:mud";
            return "minecraft:grass_block";
        }
        if (in.nearWater() && wetW > 0.70 && in.slope() < SLOPE_LOW) {
            return "minecraft:moss_block";
        }
        if (regolithW < 0.18 && in.humidity() < 0.05) return "minecraft:coarse_dirt";
        if (regolithW < 0.22) return "minecraft:dirt";
        return "minecraft:grass_block";
    }

    /**
     * 干旱：恶地红沙/黏土、热沙漠沙、温凉干草原粗土。
     * 与 {@link com.geogenesis.worldgen.climate.BiomeClassifier} 的 DESERT 温度门槛同源
     * （{@link com.geogenesis.worldgen.climate.ClimateThresholds#tempHot()}）：
     * 干热区才铺沙/红沙/陶瓦（对应 biome=desert），温凉干旱区铺粗土（对应干草原/plains）。
     */
    public static String dryBlock(SurfaceVisualInput in, double dryW) {
        boolean hotEnough = in.temperature() >= ClimateThresholds.current().tempHot();
        if (dryW > 0.55 && hotEnough) {
            RockType rock = rockOf(in.rockTypeId());
            if (rock == RockType.SANDSTONE) {
                return in.rockLayer() % 3 == 0 ? "minecraft:terracotta" : "minecraft:red_sand";
            }
            return "minecraft:sand";
        }
        return "minecraft:coarse_dirt";
    }

    /** 积雪/冰：陡雪坡 powder_snow，其余 snow_block。水面格由水床分支承载，不会走到这里。 */
    public static String snowBlock(SurfaceVisualInput in) {
        return in.slope() > 0.55 ? "minecraft:powder_snow" : "minecraft:snow_block";
    }

    /** 水床：湿地优先泥/黏土；普通水体深水 clay、中水 gravel、河道 gravel、浅水按沙/黏土。 */
    public static String waterBedBlock(SurfaceVisualInput in) {
        if (in.wetland() >= 0.35) {
            return in.waterDepth() > 2.5 || in.clay() >= 0.45 ? "minecraft:clay" : "minecraft:mud";
        }
        if (in.waterDepth() > 8.0) return "minecraft:clay";
        if (in.waterDepth() > 3.0) return "minecraft:gravel";
        if (in.channel()) return "minecraft:gravel";
        if (in.sand() >= in.clay() && in.sand() >= in.silt()) return "minecraft:sand";
        return in.clay() >= in.silt() ? "minecraft:clay" : "minecraft:gravel";
    }

    // ==================== 工具 ====================

    public static RockType rockOf(int rockTypeId) {
        RockType[] all = RockType.values();
        return all[Math.max(0, Math.min(all.length - 1, rockTypeId))];
    }

    /** 逐格确定性抖动（空间相关 value noise，salt 区分类别；不用逐格 hash，避免碎斑）。 */
    private static double jitter(double x, double z, double scale, int salt) {
        return VisualNoise.value(x, z, scale, salt) * (TIE_JITTER * 0.5);
    }

    public static double smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / (e1 - e0);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
}
