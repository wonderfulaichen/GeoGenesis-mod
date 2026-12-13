package com.geogenesis.worldgen.surface.visual;

import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.terrain.RockType;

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
 * <p><b>V1 provisional</b>：{@code delta}（P1 冲刷-沉积）尚未进入 {@code SurfaceTile}，
 * ALLUVIUM 先由“低坡 + 近水 + 细粒”近似；P4 材料搬运写回后再替换。</p>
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
    /** 坡度零点：block / 格（一格 = {@code cellBlocks} 方块，45° ≈ 1.0）。 */
    public static final double SLOPE_LOW = 0.12;
    public static final double SLOPE_SCREE = 0.22;
    public static final double SLOPE_CLIFF = 0.45;

    private SurfaceBlockClassifier() {
    }

    public static Decision classify(SurfaceVisualInput in) {
        // 1) 水面是硬状态：水床类别不参与陆地竞争。
        if (in.underwater()) {
            return new Decision(SurfaceClass.WATER_BED, waterBedBlock(in),
                    0, 0, 0, 0, 0, 0);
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
        // 风化层厚度是稳态潜力（块当量，实测 P50≈0.5），归一化到 0..0.6 才有区分度。
        double regolithW = smoothstep(0.0, 0.6, in.regolithBlocks());
        double gravelShare = in.gravel() / Math.max(1e-9, in.gravel() + in.fines());
        double fineW = smoothstep(0.15, 0.75, in.fines());
        double wetW = smoothstep(-0.15, 0.35, in.humidity());
        double dryW = 1.0 - smoothstep(-0.35, 0.05, in.humidity());
        double hotW = smoothstep(0.25, 0.75, in.temperature());

        double cliff = smoothstep(SLOPE_CLIFF, 0.95, slope) * (0.35 + 0.65 * (1 - regolithW));
        double scree = smoothstep(SLOPE_SCREE, 0.55, slope) * (0.30 + 0.70 * gravelShare);
        double alluvium = (1 - smoothstep(SLOPE_LOW, 0.40, slope))
                * (in.nearWater() ? 1.0 : 0.45) * (0.35 + 0.65 * fineW);
        double soil = (1 - smoothstep(SLOPE_LOW, 0.42, slope))
                * regolithW * (0.25 + 0.75 * wetW);
        double dry = (1 - smoothstep(0.25, 0.55, slope))
                * dryW * (0.45 + 0.55 * Math.max(hotW, 0.3)) * (0.35 + 0.65 * regolithW);

        double best = cliff + jitter(in, 0);
        SurfaceClass cls = SurfaceClass.CLIFF;
        double v = scree + jitter(in, 1);
        if (v > best) { cls = SurfaceClass.SCREE; best = v; }
        v = alluvium + jitter(in, 2);
        if (v > best) { cls = SurfaceClass.ALLUVIUM; best = v; }
        v = soil + jitter(in, 3);
        if (v > best) { cls = SurfaceClass.SOIL; best = v; }
        v = dry + jitter(in, 4);
        if (v > best) { cls = SurfaceClass.DRY; best = v; }

        String block = switch (cls) {
            case CLIFF -> rockBlock(in);
            case SCREE -> screeBlock(in);
            case ALLUVIUM -> alluviumBlock(in);
            case SOIL -> soilBlock(in, wetW, regolithW);
            case DRY -> dryBlock(in, dryW, hotW);
            case SNOW -> snowBlock(in);
            case WATER_BED -> waterBedBlock(in);
        };
        return new Decision(cls, block, cliff, scree, alluvium, soil, dry, 0);
    }

    // ==================== 方块映射 ====================

    /** 露岩：按 {@link RockType} 与干旱程度；只用原版完整方块。 */
    public static String rockBlock(SurfaceVisualInput in) {
        RockType rock = rockOf(in.rockTypeId());
        boolean arid = in.humidity() < -0.25;
        return switch (rock) {
            case GNEISS -> arid ? "minecraft:terracotta" : "minecraft:stone";
            case SCHIST -> "minecraft:andesite";
            case GRANITE -> "minecraft:granite";
            case SANDSTONE -> arid ? "minecraft:red_sandstone" : "minecraft:sandstone";
            case SHALE -> "minecraft:deepslate";
            case LIMESTONE -> "minecraft:diorite";
            case BASALT -> "minecraft:basalt";
            case ANDESITE -> "minecraft:andesite";
        };
    }

    /** 岩屑坡：火山岩区用 tuff，其余用 gravel。 */
    public static String screeBlock(SurfaceVisualInput in) {
        RockType rock = rockOf(in.rockTypeId());
        return switch (rock) {
            case BASALT, ANDESITE -> "minecraft:tuff";
            default -> "minecraft:gravel";
        };
    }

    /** 冲积：按粒度主导与水深；恶地给红沙。 */
    public static String alluviumBlock(SurfaceVisualInput in) {
        if (in.waterDepth() > 3.0) {
            return in.clay() >= in.silt() ? "minecraft:clay" : "minecraft:mud";
        }
        double gravel = in.gravel();
        double sand = in.sand();
        double silt = in.silt();
        double clay = in.clay();
        if (gravel >= sand && gravel >= silt && gravel >= clay) {
            return "minecraft:gravel";
        }
        if (sand >= silt && sand >= clay) {
            RockType rock = rockOf(in.rockTypeId());
            return (in.humidity() < -0.25 && rock == RockType.SANDSTONE)
                    ? "minecraft:red_sand" : "minecraft:sand";
        }
        if (clay >= silt) return "minecraft:clay";
        return "minecraft:packed_mud";
    }

    /** 土壤：冷湿针叶林 podzol、水边湿洼 moss、几乎无风化层 coarse_dirt、其余草方块。 */
    public static String soilBlock(SurfaceVisualInput in, double wetW, double regolithW) {
        if (in.temperature() < -0.15 && wetW > 0.35) return "minecraft:podzol";
        if (in.nearWater() && wetW > 0.70 && in.slope() < SLOPE_LOW) {
            return "minecraft:moss_block";
        }
        if (regolithW < 0.25) return "minecraft:coarse_dirt";
        return "minecraft:grass_block";
    }

    /** 干旱：恶地红沙/黏土、热沙漠沙、半干旱粗土。 */
    public static String dryBlock(SurfaceVisualInput in, double dryW, double hotW) {
        RockType rock = rockOf(in.rockTypeId());
        if (dryW > 0.55 && rock == RockType.SANDSTONE) {
            return in.rockLayer() % 3 == 0 ? "minecraft:terracotta" : "minecraft:red_sand";
        }
        if (hotW > 0.55 && dryW > 0.55) return "minecraft:sand";
        return "minecraft:coarse_dirt";
    }

    /** 积雪/冰：陡雪坡 powder_snow，其余 snow_block。水面格由水床分支承载，不会走到这里。 */
    public static String snowBlock(SurfaceVisualInput in) {
        return in.slope() > 0.55 ? "minecraft:powder_snow" : "minecraft:snow_block";
    }

    /** 水床：深水 clay、中水 gravel、河道 gravel、浅水按沙/黏土。 */
    public static String waterBedBlock(SurfaceVisualInput in) {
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
    private static double jitter(SurfaceVisualInput in, int salt) {
        return VisualNoise.value(in.x(), in.z(), 7.0, salt) * (TIE_JITTER * 0.5);
    }

    public static double smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / (e1 - e0);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** 材料份额和≈1 时按份额；材料缺失时全 0，调用方用 {@code opportunism} 区分。 */
    public static double share(SurfaceMaterial m, int grain) {
        if (m == null || m.fractionSum() <= 1e-9) return 0.0;
        return switch (grain) {
            case 0 -> m.sand();
            case 1 -> m.silt();
            case 2 -> m.clay();
            default -> m.gravel();
        };
    }
}
