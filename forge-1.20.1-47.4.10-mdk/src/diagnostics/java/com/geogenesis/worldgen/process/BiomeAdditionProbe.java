package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.cave.CaveBiomeSelector;
import com.geogenesis.worldgen.cave.CaveConfig;
import com.geogenesis.worldgen.cave.CaveShape;
import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.climate.Climate;
import com.geogenesis.worldgen.climate.WhittakerType;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.TerrainClass;
import com.geogenesis.worldgen.terrain.TerrainParams;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

/**
 * R008 §3.3 缺失群系补齐守门探针（纯 Java + ResourceKey 比较）。
 *
 * <p>验证：① 湿润温带森林被分类为 {@code dark_forest}、普通湿度仍为 {@code forest}；
 * ② 深地下满足深暗带阈值（用于 ancient_city 定位），浅层不受影响；
 * ③ 气候扫描中 {@code dark_forest} 确实会出现（不是只存在于映射表）。
 * 任一 FAIL 以非零退出。</p>
 */
public final class BiomeAdditionProbe {

    private static int fails = 0;

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        bootstrapWithoutForgeNetwork();

        Cell wetForest = lowlandForest(0.5);
        ResourceKey<Biome> wetKey = BiomeClassifier.pickKey(wetForest);
        check(Biomes.DARK_FOREST.equals(wetKey), "wet temperate forest -> dark_forest (" + keyName(wetKey) + ")");

        Cell normalForest = lowlandForest(0.05);
        ResourceKey<Biome> normalKey = BiomeClassifier.pickKey(normalForest);
        check(Biomes.FOREST.equals(normalKey), "ordinary temperate forest -> forest (" + keyName(normalKey) + ")");

        check(CaveBiomeSelector.isDeepDarkZone(63, -27), "deep_dark zone covers ancient city y=-27");
        check(!CaveBiomeSelector.isDeepDarkZone(63, 0), "deep_dark zone does not start at y=0");
        check(!CaveBiomeSelector.isDeepDarkZone(120, 80), "deep_dark zone not at shallow 40 depth");

        // ★ 2026-12-22：补齐的主世界结构群系逐个合成回归（不依赖扫描窗口是否恰好命中）。
        checkKey(Biomes.BAMBOO_JUNGLE, cell(TerrainClass.PLAIN, TerrainClass.HILLS,
                WhittakerType.TROPICAL_RAINFOREST, 0.0, 0.4, 0.7, -1, 0.0, 0.0),
                "HILLS + tropical rainforest -> bamboo_jungle");
        checkKey(Biomes.CHERRY_GROVE, cell(TerrainClass.PLAIN, TerrainClass.PLAIN,
                WhittakerType.TEMPERATE_FOREST, 0.0, 0.3, 0.7, -1, 0.0, 0.0, 0.55),
                "SUBALPINE temperate forest -> cherry_grove");
        checkKey(Biomes.ERODED_BADLANDS, cell(TerrainClass.PLAIN, TerrainClass.HILLS,
                WhittakerType.DESERT, 0.0, 0.7, 0.7, -1, 0.9, 0.0),
                "HILLS + desert + noise -> eroded_badlands");
        checkKey(Biomes.FLOWER_FOREST, cell(TerrainClass.PLAIN, TerrainClass.PLAIN,
                WhittakerType.TEMPERATE_FOREST, 0.0, 0.2, 0.7, 5, 0.9, 0.0),
                "calcareous temperate forest -> flower_forest");
        checkKey(Biomes.ICE_SPIKES, cell(TerrainClass.PLAIN, TerrainClass.PLAIN,
                WhittakerType.ICE, 0.0, -0.95, 0.7, -1, 0.8, 0.0),
                "extreme cold snowy plains -> ice_spikes");
        Cell lake = cell(TerrainClass.LAKE, TerrainClass.LAKE, WhittakerType.TROPICAL_RAINFOREST,
                0.4, 0.8, 0.7, -1, 0.0, 0.0);
        lake.e = 0.03;
        checkKey(Biomes.MANGROVE_SWAMP, lake, "coastal hot lake -> mangrove_swamp");
        Cell inlandLake = cell(TerrainClass.LAKE, TerrainClass.LAKE, WhittakerType.TROPICAL_RAINFOREST,
                0.4, 0.8, 0.7, -1, 0.0, 0.0);
        inlandLake.e = 0.20;
        checkKey(Biomes.SWAMP, inlandLake, "inland hot lake -> swamp");
        checkKey(Biomes.OLD_GROWTH_BIRCH_FOREST, cell(TerrainClass.PLAIN, TerrainClass.PLATEAU,
                WhittakerType.TEMPERATE_FOREST, 0.0, 0.2, 0.7, -1, 0.0, 0.0),
                "plateau temperate forest -> old_growth_birch_forest");
        checkKey(Biomes.OLD_GROWTH_PINE_TAIGA, cell(TerrainClass.PLAIN, TerrainClass.PLATEAU,
                WhittakerType.TAIGA, 0.0, -0.1, 0.7, -1, 0.0, 0.0),
                "plateau taiga -> old_growth_pine_taiga");
        checkKey(Biomes.OLD_GROWTH_SPRUCE_TAIGA, cell(TerrainClass.PLAIN, TerrainClass.HILLS,
                WhittakerType.TAIGA, 0.0, -0.1, 0.7, -1, 0.0, 0.0),
                "hills taiga -> old_growth_spruce_taiga");
        Cell shore = cell(TerrainClass.BEACH, TerrainClass.BEACH, WhittakerType.TEMPERATE_FOREST,
                0.0, -0.3, 0.7, -1, 0.0, 0.0);
        checkKey(Biomes.STONY_SHORE, shore, "cold non-frozen beach -> stony_shore");
        Cell sun = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.GRASSLAND,
                0.0, 0.2, 0.7, 5, 0.9, 0.0);
        checkKey(Biomes.SUNFLOWER_PLAINS, sun, "calcareous plains -> sunflower_plains");
        Cell gravelly = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.GRASSLAND,
                0.0, 0.2, 0.7, -1, 0.8, 0.9);
        checkKey(Biomes.WINDSWEPT_GRAVELLY_HILLS, gravelly,
                "windswept + noise -> windswept_gravelly_hills");
        Cell wooded = cell(TerrainClass.PLAIN, TerrainClass.PLATEAU, WhittakerType.DESERT,
                0.0, 0.7, 0.7, -1, 0.9, 0.0);
        checkKey(Biomes.WOODED_BADLANDS, wooded, "badlands + noise -> wooded_badlands");
        Cell swamp = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.GRASSLAND,
                0.0, 0.2, 0.7, -1, 0.0, 0.0);
        swamp.wetland = 0.9;
        checkKey(Biomes.SWAMP, swamp, "wetland (temperate) -> swamp");
        Cell mangrove = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.TROPICAL_RAINFOREST,
                0.5, 0.7, 0.7, -1, 0.0, 0.0);
        mangrove.wetland = 0.9;
        mangrove.e = 0.06;   // > BEACH_MAX_E(0.03)、≤ COASTAL_WETLAND_MAX_E(0.08)：非海滩的滨海湿地
        checkKey(Biomes.MANGROVE_SWAMP, mangrove, "coastal wetland (hot) -> mangrove_swamp");
        Cell inlandMangrove = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.TROPICAL_RAINFOREST,
                0.5, 0.7, 0.7, -1, 0.0, 0.0);
        inlandMangrove.wetland = 0.9;
        inlandMangrove.e = 0.20;
        checkKey(Biomes.SWAMP, inlandMangrove, "inland wetland (hot) -> swamp");
        Cell dryPlain = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.GRASSLAND,
                0.0, 0.2, 0.7, -1, 0.0, 0.0);
        dryPlain.wetland = 0.0;
        checkKey(Biomes.PLAINS, dryPlain, "non-wetland plain stays plains");
        Cell beach = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.GRASSLAND,
                0.1, 0.2, 0.7, -1, 0.0, 0.0, 0.01);
        beach.e = 0.01;
        checkKey(Biomes.BEACH, beach, "coastal lowland plain -> beach");
        Cell snowyBeach = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.TUNDRA,
                0.1, -0.8, 0.7, -1, 0.0, 0.0, 0.01);
        snowyBeach.e = 0.01;
        checkKey(Biomes.SNOWY_BEACH, snowyBeach, "cold coastal lowland -> snowy_beach");
        Cell stonyShore = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.TAIGA,
                0.1, -0.3, 0.7, -1, 0.0, 0.0, 0.01);
        stonyShore.e = 0.01;
        checkKey(Biomes.STONY_SHORE, stonyShore, "cold non-frozen coast -> stony_shore");
        Cell inland = cell(TerrainClass.PLAIN, TerrainClass.PLAIN, WhittakerType.GRASSLAND,
                0.1, 0.2, 0.7, -1, 0.0, 0.0, 0.05);
        inland.e = 0.05;
        checkKey(Biomes.PLAINS, inland, "inland plain (e=0.05) is not beach");

        // 扫描赤道到极地：dark_forest 必须在真实气候分布里出现。
        TerrainParams tp = TerrainParams.defaults();
        CellGenerator gen = new CellGenerator(tp, tp.minY(), tp.maxY(), true);
        gen.seed(42L);
            int land = 0, dark = 0, forest = 0, windsweptForest = 0, swampCount = 0, mangroveCount = 0;
            int beachCount = 0, snowyBeachCount = 0, stonyShoreCount = 0;
            int pool45 = 0, pool65 = 0, pool85 = 0;
            double maxWetland = 0.0;
            double wetHSum = 0, wetHMax = -1e9; int wetHN = 0, highWet = 0;
            String highWetExample = "";
            java.util.Map<String, Integer> keyCounts = new java.util.HashMap<>();
        for (int wz = -8000; wz <= 12000; wz += 200) {
            for (int wx = -8000; wx <= 8000; wx += 200) {
                Cell c = gen.sample(wx, wz);
                if (c == null || c.terrainType.isWater() || c.terrainType == TerrainClass.LAKE) continue;
                if (c.wetland > maxWetland) maxWetland = c.wetland;
                if (c.wetland >= 0.45) pool45++;
                if (c.wetland >= 0.65) pool65++;
                if (c.wetland >= 0.85) pool85++;
                ResourceKey<Biome> k = BiomeClassifier.pickKey(c);
                land++;
                keyCounts.merge(keyName(k), 1, Integer::sum);
                if (Biomes.DARK_FOREST.equals(k)) dark++;
                if (Biomes.FOREST.equals(k)) forest++;
                if (Biomes.WINDSWEPT_FOREST.equals(k)) windsweptForest++;
                if (Biomes.SWAMP.equals(k)) swampCount++;
                if (Biomes.MANGROVE_SWAMP.equals(k)) mangroveCount++;
                if (Biomes.SWAMP.equals(k) || Biomes.MANGROVE_SWAMP.equals(k)) {
                    wetHN++; wetHSum += c.height; wetHMax = Math.max(wetHMax, c.height);
                    if (c.height > 120) {
                        highWet++;
                        if (highWetExample.isEmpty()) {
                            highWetExample = String.format(java.util.Locale.ROOT,
                                    "(%d,%d) h=%.1f e=%.3f wetland=%.3f temp=%.2f", wx, wz,
                                    c.height, c.e, c.wetland, c.temperature);
                        }
                    }
                }
                if (Biomes.BEACH.equals(k)) beachCount++;
                if (Biomes.SNOWY_BEACH.equals(k)) snowyBeachCount++;
                if (Biomes.STONY_SHORE.equals(k)) stonyShoreCount++;
            }
        }
        System.out.printf("  scan: land=%d forest=%d windswept_forest=%d dark_forest=%d"
                        + " swamp=%d mangrove_swamp=%d maxWetland=%.3f%n",
                land, forest, windsweptForest, dark, swampCount, mangroveCount, maxWetland);
        System.out.printf("  beachScan: beach=%d snowy_beach=%d stony_shore=%d%n",
                beachCount, snowyBeachCount, stonyShoreCount);
        System.out.printf("  wetlandPool: >=.45=%d >=.65=%d >=.85=%d%n",
                pool45, pool65, pool85);
        System.out.printf("  swampHeight: n=%d avg=%.1f max=%.1f high(>120)=%d example=%s%n",
                wetHN, wetHN == 0 ? 0 : wetHSum / wetHN, wetHMax, highWet, highWetExample);
        System.out.println("  biomes(top): " + top(keyCounts));
        check(dark > 0, "dark_forest appears in world climate scan");
        check(forest + windsweptForest > 0,
                "ordinary forest family still appears after dark_forest variant");
        check(highWet == 0, "swamp/mangrove not on high hillside (Y>120)");
        check(swampCount + mangroveCount > 0, "swamp family appears in world climate scan");
        check(swampCount + mangroveCount < Math.max(1, land / 5),
                "swamp family does not flood the land (" + (swampCount + mangroveCount) + "/" + land + ")");
        check(beachCount + snowyBeachCount + stonyShoreCount > 0,
                "beach family appears in world climate scan");
        check(beachCount + snowyBeachCount + stonyShoreCount < Math.max(1, land / 5),
                "beach family stays coastal (" + (beachCount + snowyBeachCount + stonyShoreCount)
                        + "/" + land + ")");

        // 洞穴几何相关配置保持默认可用（deep_dark 只在洞穴群系开启时返回）。
        check(CaveShape.config().caveBiomes, "default cave biomes enabled");
        check(CaveConfig.DEFAULT.caveBiomes, "default CaveConfig caveBiomes=true");

        System.out.println(fails == 0 ? "BIOME ADDITION PASS" : "BIOME ADDITION FAIL(" + fails + ")");
        System.exit(fails == 0 ? 0 : 1);
    }

    /**
     * 仅做 MC 静态注册表引导（BiomeClassifier 需要 {@code Biomes} 注册表）。
     * 与 StructurePlacementAuditProbe 同款：跳过 Forge 的 NetworkHooks 初始化。
     */
    private static void bootstrapWithoutForgeNetwork() throws Exception {
        java.lang.reflect.Field f = net.minecraft.server.Bootstrap.class
                .getDeclaredField("isBootstrapped");
        f.setAccessible(true);
        f.setBoolean(null, true);
        Class<?> bir = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
        bir.getField("REGISTRY").get(null);
        String[] bootstraps = {
                "net.minecraft.world.level.block.FireBlock",
                "net.minecraft.world.level.block.ComposterBlock",
                "net.minecraft.world.item.alchemy.PotionBrewing",
                "net.minecraft.commands.arguments.selector.options.EntitySelectorOptions",
                "net.minecraft.core.dispenser.DispenseItemBehavior",
                "net.minecraft.core.cauldron.CauldronInteraction",
                "net.minecraft.core.registries.BuiltInRegistries"
        };
        for (String cn : bootstraps) {
            try {
                Class<?> c = Class.forName(cn);
                var m = c.getDeclaredMethod("bootStrap");
                m.setAccessible(true);
                m.invoke(null);
            } catch (NoSuchMethodException ignored) {
                // 版本方法名差异不阻塞其余步骤
            }
        }
    }

    private static Cell lowlandForest(double humidity) {
        Cell c = new Cell();
        c.terrainType = TerrainClass.PLAIN;
        c.variantTerrain = TerrainClass.PLAIN;
        c.biomeType = WhittakerType.TEMPERATE_FOREST;
        c.eClimate = 0.20;
        c.snowLineE = 0.70;
        c.climate = new Climate(0.1, humidity, 0.1, 0.8);
        c.humidity = humidity;
        c.windStrength = 0.0;
        c.windVariantThreshold = 0.62;
        c.rockTypeId = -1;
        return c;
    }

    private static String top(java.util.Map<String, Integer> m) {
        return m.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(12)
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static Cell cell(TerrainClass terrain, TerrainClass variant, WhittakerType wt,
                             double humidity, double temperature, double snowLineE,
                             int rockTypeId, double oasisNoise, double wind) {
        return cell(terrain, variant, wt, humidity, temperature, snowLineE, rockTypeId,
                oasisNoise, wind, 0.20);
    }

    private static Cell cell(TerrainClass terrain, TerrainClass variant, WhittakerType wt,
                             double humidity, double temperature, double snowLineE,
                             int rockTypeId, double oasisNoise, double wind, double eClimate) {
        Cell c = new Cell();
        c.terrainType = terrain;
        c.variantTerrain = variant;
        c.biomeType = wt;
        c.eClimate = eClimate;
        c.snowLineE = snowLineE;
        c.climate = new Climate(temperature, humidity, 0.1, 0.8);
        c.humidity = humidity;
        c.windStrength = wind;
        c.windVariantThreshold = 0.62;
        c.rockTypeId = rockTypeId;
        c.oasisNoise = oasisNoise;
        return c;
    }

    private static void checkKey(ResourceKey<Biome> expected, Cell cell, String msg) {
        ResourceKey<Biome> actual = BiomeClassifier.pickKey(cell);
        check(expected.equals(actual), msg + " -> " + keyName(actual));
    }

    private static String keyName(ResourceKey<Biome> key) {
        return key == null ? "null" : key.location().toString();
    }

    private static void check(boolean ok, String msg) {
        System.out.println((ok ? "  OK   " : "  FAIL ") + msg);
        if (!ok) fails++;
    }

    private BiomeAdditionProbe() {
    }
}
