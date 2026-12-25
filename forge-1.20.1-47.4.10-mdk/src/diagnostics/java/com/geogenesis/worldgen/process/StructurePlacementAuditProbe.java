package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.cave.CaveBiomeSelector;
import com.geogenesis.worldgen.cave.CaveShape;
import com.geogenesis.worldgen.generator.StructurePlacementAdapter;
import com.geogenesis.worldgen.structure.StructureSuitability;
import com.geogenesis.worldgen.structure.StructurePlacementRules;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * R007 结构放置盘点探针（2026-12-21，只读，纯 Java）：
 *
 * <p>直接读取原版数据包（client-extra.jar 的 {@code data/minecraft/worldgen/structure_set}、
 * {@code structure}、{@code tags/worldgen/biome}），在本项目地形/群系分类器上统计每个
 * 结构集的候选点与地形画像：</p>
 * <ol>
 *   <li>按原版 {@code random_spread} / frequency 算法计算候选 chunk；</li>
 *   <li>用 {@link BiomeClassifier} 取候选点中心群系，按结构 JSON 的 biomes（含 tag）过滤；</li>
 *   <li>输出高度/坡度/水域/湖泊/河流/地形类型/群系分布，供后续「结构放置接管」定规则。</li>
 * </ol>
 *
 * <p>不生成区块、不写世界；不依赖 MC bootstrap（避开 Forge 网络通道初始化）。
 * {@code concentric_rings}（要塞）单独走环算法：按原版 ring 随机数得到锚点，并在
 * ±112 格内用本项目的群系分类查 preferred_biomes；偏好群系取首个命中（审计近似，
 * 位置与原版蓄水池随机可能差少量格）。</p>
 *
 * <pre>
 * gradlew runStructureAuditProbe -PprobeArgs="12345 2048"
 * </pre>
 */
public final class StructurePlacementAuditProbe {

    private StructurePlacementAuditProbe() {
    }

    public static void main(String[] args) throws Exception {
        String[] a = args.length == 1 ? args[0].trim().split("[ ,]+") : args;
        long seed = a.length > 0 && !a[0].isBlank() ? Long.parseLong(a[0].trim()) : 12345L;
        int sizeBlocks = a.length > 1 && !a[1].isBlank() ? Integer.parseInt(a[1].trim()) : 2048;
        int centerX = a.length > 2 && !a[2].isBlank() ? Integer.parseInt(a[2].trim()) : 0;
        int centerZ = a.length > 3 && !a[3].isBlank() ? Integer.parseInt(a[3].trim()) : 0;
        System.out.printf("=== StructurePlacementAudit seed=%d area=%dx%d blocks center=(%d,%d) ===%n",
                seed, sizeBlocks, sizeBlocks, centerX, centerZ);

        bootstrapWithoutForgeNetwork();
        Datapack dp = Datapack.open();
        if (dp == null) {
            System.out.println("FAIL: 找不到原版数据包 jar（classpath 中无 worldgen/structure_set/villages.json）");
            System.exit(2);
        }

        TerrainParams tp = TerrainParams.defaults();
        // 与新建世界的默认高度剖面对齐：V2（-64..512）。
        // 旧版用 tp.minY()/tp.maxY() 构造 profile，海陆分布与实机 v2-512 不一致。
        HeightProfile heightProfile = HeightProfile.v2();
        CellGenerator gen = new CellGenerator(tp, heightProfile, true);
        gen.seed(seed);
        GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);

        int minChunk = Math.floorDiv(centerX - sizeBlocks / 2, 16);
        int maxChunk = Math.floorDiv(centerX + sizeBlocks / 2, 16);
        int minChunkZ = Math.floorDiv(centerZ - sizeBlocks / 2, 16);
        int maxChunkZ = Math.floorDiv(centerZ + sizeBlocks / 2, 16);
        System.out.printf("chunk window: x[%d..%d] z[%d..%d] (%d chunks)%n",
                minChunk, maxChunk, minChunkZ, maxChunkZ,
                (maxChunk - minChunk + 1) * (maxChunkZ - minChunkZ + 1));

        List<Row> rows = new ArrayList<>();
        for (Map.Entry<String, JsonObject> e : dp.structureSets.entrySet()) {
            String setName = e.getKey();
            JsonObject set = e.getValue();
            JsonObject placement = set.getAsJsonObject("placement");
            String type = str(placement, "type", "");
            List<String> structureIds = new ArrayList<>();
            List<StructureDef> defs = new ArrayList<>();
            for (JsonElement se : set.getAsJsonArray("structures")) {
                JsonObject so = se.getAsJsonObject();
                String sid = str(so, "structure", "");
                structureIds.add(sid);
                StructureDef def = dp.structure(sid);
                if (def != null) defs.add(def);
            }
            if (defs.isEmpty()) {
                rows.add(new Row(setName, type, structureIds, 0, List.of(), "无可用结构定义"));
                continue;
            }
            if ("minecraft:concentric_rings".equals(type)) {
                rows.add(auditConcentricRings(dp, terrain, tp, seed, setName,
                        placement, structureIds, defs));
                continue;
            }
            if (!"minecraft:random_spread".equals(type)) {
                rows.add(new Row(setName, type, structureIds, 0, defs,
                        "unsupported placement type: " + type));
                continue;
            }
            int spacing = intVal(placement, "spacing", 1);
            int separation = intVal(placement, "separation", 0);
            int salt = intVal(placement, "salt", 0);
            double frequency = dbl(placement, "frequency", 1.0);
            String freqMethod = str(placement, "frequency_reduction_method", "default");
            String spreadType = str(placement, "spread_type", "linear");

            List<List<Integer>> candidates = randomSpreadCandidates(seed, spacing, separation, salt,
                    frequency, freqMethod, spreadType, minChunk, maxChunk, minChunkZ, maxChunkZ);
            Row row = new Row(setName, type, structureIds, candidates.size(), defs, null);
            for (List<Integer> c : candidates) {
                int cx = c.get(0), cz = c.get(1);
                int bx = cx * 16 + 8;
                int bz = cz * 16 + 8;
                Cell cell = terrain.sampleCellLight(bx, bz);
                if (cell == null) continue;
                var key = BiomeClassifier.pickKey(cell);
                String biomeId = key == null ? "?" : key.location().toString();
                StructureDef match = null;
                boolean deepDarkMatch = false;
                for (StructureDef def : defs) {
                    if (def.biomes.contains(biomeId)) { match = def; break; }
                    // 地下结构（如远古城市）按起始高度的 3D 深暗带校验，不能只看地表群系。
                    if (def.startY != null && def.biomes.contains("minecraft:deep_dark")
                            && CaveShape.config().caveBiomes && CaveShape.isEnabled()
                            && CaveBiomeSelector.isDeepDarkZone(
                                    (int) Math.floor(cell.height), def.startY)) {
                        match = def;
                        deepDarkMatch = true;
                        break;
                    }
                }
                if (match == null) {
                    row.biomeRejected++;
                    continue;
                }
                if (deepDarkMatch) biomeId = "minecraft:deep_dark";
                row.biomeAccepted++;
                // sampleCellLight 不算梯度；用 ±8 格高度差估算坡度（tan）。
                double hx0 = heightAt(terrain, bx - 8, bz);
                double hx1 = heightAt(terrain, bx + 8, bz);
                double hz0 = heightAt(terrain, bx, bz - 8);
                double hz1 = heightAt(terrain, bx, bz + 8);
                double slope = Math.sqrt(Math.pow((hx1 - hx0) / 16.0, 2)
                        + Math.pow((hz1 - hz0) / 16.0, 2));
                StructureSuitability.Profile profile =
                        StructurePlacementAdapter.profileAt(terrain, bx, bz, tp.seaLevel());
                StructureSuitability.Verdict verdict =
                        StructureSuitability.evaluate(match.traits(), profile);
                if (verdict.allowed()) {
                    row.gateAccepted++;
                    row.scaleCounts.merge(String.valueOf(verdict.scalePercent()), 1, Integer::sum);
                } else {
                    row.gateRejected++;
                    row.rejectReasons.merge(verdict.reason(), 1, Integer::sum);
                }
                row.samples.add(new Sample(cx, cz, cell.height, slope,
                        cell.isWater(), cell.isLake, cell.riverNetDischarge,
                        cell.terrainType.name(), biomeId, match.id,
                        verdict.allowed(), verdict.reason(), verdict.scalePercent()));
            }
            rows.add(row);
        }

        rows.sort(Comparator.comparingInt((Row r) -> -r.biomeAccepted)
                .thenComparing(r -> r.setName));
        for (Row row : rows) {
            printRow(row);
        }
    }

    /**
     * 仅做 MC 静态注册表引导（BiomeClassifier 需要 {@code Biomes} 注册表）。
     * Forge 的 {@code Bootstrap.bootStrap()} 末尾会调 {@code NetworkHooks.init()}，
     * 独立 JVM 下 EventBus 无 NetworkEvent 构造器而抛错；这里按原版顺序执行其余步骤并跳过网络通道。
     */
    private static void bootstrapWithoutForgeNetwork() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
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
        try {
            Class<?> tabs = Class.forName("net.minecraft.world.item.CreativeModeTabs");
            var m = tabs.getDeclaredMethod("validate");
            m.setAccessible(true);
            m.invoke(null);
        } catch (Throwable ignored) { }
        try {
            Class<?> reg = Class.forName("net.minecraftforge.registries.GameData");
            var m = reg.getDeclaredMethod("vanillaSnapshot");
            m.setAccessible(true);
            m.invoke(null);
        } catch (Throwable ignored) { }
    }

    private static double heightAt(GeoGenesisTerrain terrain, int bx, int bz) {
        Cell c = terrain.sampleCellLight(bx, bz);
        return c == null ? 0.0 : c.height;
    }

    /**
     * 要塞 {@code concentric_rings} 候选审计：按原版 ring 随机数推进重建 128 个 ring 锚点，
     * 并在锚点 ±112 格内寻找 preferred_biomes（强于原版的全量蓄水池抽样：取搜索路径上
     * 第一个命中群系，位置近似但拓扑/环数/角度与原版一致；纯审计用，不参与生产放置）。
     */
    private static Row auditConcentricRings(Datapack dp, GeoGenesisTerrain terrain,
                                             TerrainParams tp, long seed, String setName,
                                             JsonObject placement, List<String> structureIds,
                                             List<StructureDef> defs) {
        int distance = intVal(placement, "distance", 32);
        int spread = intVal(placement, "spread", 3);
        int count = intVal(placement, "count", 128);
        String preferredRef = str(placement, "preferred_biomes", "");
        Set<String> preferred = new HashSet<>();
        if (!preferredRef.isEmpty()) dp.collectBiomeRef(preferredRef, preferred, new HashSet<>());
        List<int[]> rings = ringCandidates(seed, distance, spread, count, terrain, preferred);
        Row row = new Row(setName, "minecraft:concentric_rings", structureIds,
                rings.size(), defs, null);
        for (int[] ring : rings) {
            int cx = ring[0], cz = ring[1];
            int bx = cx * 16 + 8, bz = cz * 16 + 8;
            Cell cell = terrain.sampleCellLight(bx, bz);
            if (cell == null) continue;
            var key = BiomeClassifier.pickKey(cell);
            String biomeId = key == null ? "?" : key.location().toString();
            StructureDef match = null;
            for (StructureDef def : defs) {
                if (def.biomes.contains(biomeId)) { match = def; break; }
            }
            if (match == null) {
                row.biomeRejected++;
                continue;
            }
            row.biomeAccepted++;
            double hx0 = heightAt(terrain, bx - 8, bz);
            double hx1 = heightAt(terrain, bx + 8, bz);
            double hz0 = heightAt(terrain, bx, bz - 8);
            double hz1 = heightAt(terrain, bx, bz + 8);
            double slope = Math.sqrt(Math.pow((hx1 - hx0) / 16.0, 2)
                    + Math.pow((hz1 - hz0) / 16.0, 2));
            StructureSuitability.Profile profile =
                    StructurePlacementAdapter.profileAt(terrain, bx, bz, tp.seaLevel());
            StructureSuitability.Verdict verdict =
                    StructureSuitability.evaluate(match.traits(), profile);
            if (verdict.allowed()) {
                row.gateAccepted++;
                row.scaleCounts.merge(String.valueOf(verdict.scalePercent()), 1, Integer::sum);
            } else {
                row.gateRejected++;
                row.rejectReasons.merge(verdict.reason(), 1, Integer::sum);
            }
            row.samples.add(new Sample(cx, cz, cell.height, slope,
                    cell.isWater(), cell.isLake, cell.riverNetDischarge,
                    cell.terrainType.name(), biomeId, match.id,
                    verdict.allowed(), verdict.reason(), verdict.scalePercent()));
        }
        return row;
    }

    /**
     * 原版 ChunkGeneratorStructureState.generateRingPositions 的纯 Java 复刻。
     * 注意 {@code RandomSource.fork()} 会消耗父随机数的 nextLong，这里同样消耗以保持
     * 后续 ring 角度/半径一致。
     */
    private static List<int[]> ringCandidates(long seed, int distance, int spread, int count,
                                              GeoGenesisTerrain terrain, Set<String> preferred) {
        List<int[]> out = new ArrayList<>(Math.max(0, count));
        if (count <= 0) return out;
        Lcg rnd = new Lcg();
        rnd.setSeed(seed);
        double angle = rnd.nextDouble() * Math.PI * 2.0;
        int withinRing = 0;
        int ringIndex = 0;
        int stepLen = Math.max(1, spread);
        for (int j1 = 0; j1 < count; j1++) {
            double dist = (double) (4 * distance + distance * withinRing * 6)
                    + (rnd.nextDouble() - 0.5D) * (double) distance * 2.5D;
            int approxCx = (int) Math.round(Math.cos(angle) * dist);
            int approxCz = (int) Math.round(Math.sin(angle) * dist);
            rnd.nextLong(); // fork() 消耗
            int[] found = preferred.isEmpty() ? null
                    : findPreferredBiome(terrain, preferred, approxCx * 16 + 8, approxCz * 16 + 8, 112);
            if (found != null) out.add(new int[]{found[0], found[1]});
            else out.add(new int[]{approxCx, approxCz});
            angle += Math.PI * 2.0 / (double) stepLen;
            ringIndex++;
            if (ringIndex == stepLen) {
                withinRing++;
                ringIndex = 0;
                stepLen += 2 * stepLen / (withinRing + 1);
                stepLen = Math.min(stepLen, count - j1);
                angle += rnd.nextDouble() * Math.PI * 2.0;
            }
        }
        return out;
    }

    /** 与 BiomeSource.findBiomeHorizontal(..., radius=112) 同路径：quart 网格由内向外找首个偏好群系。 */
    private static int[] findPreferredBiome(GeoGenesisTerrain terrain, Set<String> preferred,
                                            int centerBlockX, int centerBlockZ, int radiusBlocks) {
        int qx = Math.floorDiv(centerBlockX, 4);
        int qz = Math.floorDiv(centerBlockZ, 4);
        int radiusQuart = Math.max(0, radiusBlocks / 4);
        for (int k = 0; k <= radiusQuart; k++) {
            for (int dz = -k; dz <= k; dz++) {
                for (int dx = -k; dx <= k; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != k) continue;
                    int bx = (qx + dx) * 4;
                    int bz = (qz + dz) * 4;
                    Cell c = terrain.sampleCellLight(bx, bz);
                    if (c == null) continue;
                    var key = BiomeClassifier.pickKey(c);
                    if (key != null && preferred.contains(key.location().toString())) {
                        return new int[]{Math.floorDiv(bx, 16), Math.floorDiv(bz, 16)};
                    }
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 原版随机散布算法

    private static List<List<Integer>> randomSpreadCandidates(long seed, int spacing, int separation,
                                                               int salt, double frequency,
                                                               String freqMethod, String spreadType,
                                                               int minChunkX, int maxChunkX,
                                                               int minChunkZ, int maxChunkZ) {
        List<List<Integer>> out = new ArrayList<>();
        int sp = Math.max(1, spacing);
        int range = Math.max(1, sp - separation);
        boolean triangular = "triangular".equals(spreadType);
        int minRx = Math.floorDiv(minChunkX, sp);
        int maxRx = Math.floorDiv(maxChunkX, sp);
        int minRz = Math.floorDiv(minChunkZ, sp);
        int maxRz = Math.floorDiv(maxChunkZ, sp);
        for (int rz = minRz; rz <= maxRz; rz++) {
            for (int rx = minRx; rx <= maxRx; rx++) {
                Lcg rnd = new Lcg();
                rnd.setSeed(seed + (long) rx * 341873128712L
                        + (long) rz * 132897987541L + salt);
                int ox = triangular
                        ? (rnd.nextInt(range) + rnd.nextInt(range)) / 2
                        : rnd.nextInt(range);
                int oz = triangular
                        ? (rnd.nextInt(range) + rnd.nextInt(range)) / 2
                        : rnd.nextInt(range);
                int cx = rx * sp + ox;
                int cz = rz * sp + oz;
                if (cx < minChunkX || cx > maxChunkX || cz < minChunkZ || cz > maxChunkZ) continue;
                if (frequency < 1.0 && !frequencyAllows(seed, salt, cx, cz, frequency, freqMethod)) {
                    continue;
                }
                out.add(List.of(cx, cz));
            }
        }
        return out;
    }

    private static boolean frequencyAllows(long seed, int salt, int cx, int cz,
                                            double frequency, String method) {
        Lcg rnd = new Lcg();
        switch (method) {
            case "legacy_type_1" -> { // pillager outpost
                int i = cx >> 4;
                int j = cz >> 4;
                rnd.setSeed((long) (i ^ j << 4) ^ seed);
                rnd.nextInt();
                return rnd.nextInt((int) (1.0F / frequency)) == 0;
            }
            case "legacy_type_2" -> {
                rnd.setSeed(seed + (long) cx * 341873128712L
                        + (long) cz * 132897987541L + 10387320);
                return rnd.nextFloat() < frequency;
            }
            case "legacy_type_3" -> {
                rnd.setLargeFeatureSeed(seed, cx, cz);
                return rnd.nextDouble() < frequency;
            }
            default -> {
                rnd.setSeed(seed + (long) cx * 341873128712L
                        + (long) cz * 132897987541L + salt);
                return rnd.nextFloat() < frequency;
            }
        }
    }

    /** LegacyRandomSource / WorldgenRandom 的最小逐位复刻（Java LCG）。 */
    private static final class Lcg {
        private long seed;

        void setSeed(long s) {
            seed = (s ^ 25214903917L) & 281474976710655L;
        }

        void setLargeFeatureSeed(long worldSeed, int chunkX, int chunkZ) {
            setSeed(worldSeed);
            long i = nextLong();
            long j = nextLong();
            long k = (long) chunkX * i ^ (long) chunkZ * j ^ worldSeed;
            setSeed(k);
        }

        int next(int bits) {
            seed = (seed * 25214903917L + 11L) & 281474976710655L;
            return (int) (seed >>> (48 - bits));
        }

        int nextInt() {
            return next(32);
        }

        int nextInt(int bound) {
            if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
            if ((bound & (bound - 1)) == 0) {
                return (int) ((long) bound * next(31) >> 31);
            }
            int bits, val;
            do {
                bits = next(31);
                val = bits % bound;
            } while (bits - val + (bound - 1) < 0);
            return val;
        }

        long nextLong() {
            return ((long) next(32) << 32) + next(32);
        }

        float nextFloat() {
            return (float) next(24) * 5.9604645E-8F;
        }

        double nextDouble() {
            return (double) (((long) next(26) << 27) + next(27)) * 0x1.0p-53;
        }
    }

    // ------------------------------------------------------------------ 输出

    private static void printRow(Row row) {
        System.out.printf("%n[%s] placement=%s structures=%s%n",
                row.setName, row.placementType, row.structureIds);
        if (row.note != null) {
            System.out.println("  " + row.note);
            return;
        }
        System.out.printf("  candidates(placement)=%d  biomeOK=%d  biomeRejected=%d%n",
                row.candidates, row.biomeAccepted, row.biomeRejected);
        if (row.biomeAccepted > 0) {
            System.out.printf("  suitabilityGate: accepted=%d  rejected=%d  scales=%s  reasons=%s%n",
                    row.gateAccepted, row.gateRejected,
                    top(row.scaleCounts, 6), top(row.rejectReasons, 5));
        }
        if (row.samples.isEmpty()) return;
        double avgH = 0, avgSlope = 0;
        int water = 0, lake = 0, river = 0;
        Map<String, Integer> biomeCounts = new HashMap<>();
        Map<String, Integer> terrainCounts = new HashMap<>();
        Map<String, Integer> structCounts = new HashMap<>();
        double minH = Double.MAX_VALUE, maxH = Double.MIN_VALUE;
        for (Sample s : row.samples) {
            avgH += s.height;
            avgSlope += s.gradient;
            if (s.water) water++;
            if (s.lake) lake++;
            if (s.river > 0.0) river++;
            minH = Math.min(minH, s.height);
            maxH = Math.max(maxH, s.height);
            biomeCounts.merge(s.biome, 1, Integer::sum);
            terrainCounts.merge(s.terrainClass, 1, Integer::sum);
            structCounts.merge(s.matchedStructure, 1, Integer::sum);
        }
        int n = row.samples.size();
        avgH /= n;
        avgSlope /= n;
        System.out.printf("  terrain: h avg=%.1f [%.0f..%.0f]  slope avg=%.3f  water=%.0f%% lake=%.0f%% river=%.0f%%%n",
                avgH, minH, maxH, avgSlope, 100.0 * water / n,
                100.0 * lake / n, 100.0 * river / n);
        System.out.println("  matched: " + top(structCounts, 5));
        System.out.println("  biomes: " + top(biomeCounts, 5));
        System.out.println("  terrainClass: " + top(terrainCounts, 5));
        int shown = Math.min(3, row.samples.size());
        for (int i = 0; i < shown; i++) {
            Sample s = row.samples.get(i);
            System.out.printf("  e.g. chunk(%d,%d) block(%d,%d) y=%.1f slope=%.3f water=%s lake=%s biome=%s struct=%s gate=%s%s%n",
                    s.cx, s.cz, s.cx * 16 + 8, s.cz * 16 + 8, s.height, s.gradient,
                    s.water, s.lake, s.biome, s.matchedStructure,
                    s.gateAllowed ? ("ALLOW(" + s.gateScale + "%)") : "REJECT",
                    s.gateAllowed ? "" : "(" + s.gateReason + ")");
        }
    }

    private static String top(Map<String, Integer> map, int n) {
        return map.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(n)
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + ", " + b).orElse("-");
    }

    // ------------------------------------------------------------------ 数据载体

    private static final class Row {
        final String setName;
        final String placementType;
        final List<String> structureIds;
        final int candidates;
        final List<StructureDef> defs;
        final String note;
        int biomeAccepted;
        int biomeRejected;
        int gateAccepted;
        int gateRejected;
        final Map<String, Integer> rejectReasons = new HashMap<>();
        final Map<String, Integer> scaleCounts = new HashMap<>();
        final List<Sample> samples = new ArrayList<>();

        Row(String setName, String placementType, List<String> structureIds, int candidates,
            List<StructureDef> defs, String note) {
            this.setName = setName;
            this.placementType = placementType;
            this.structureIds = structureIds;
            this.candidates = candidates;
            this.defs = defs;
            this.note = note;
        }
    }

    private record StructureDef(String id, Set<String> biomes, Integer startY,
                                StructurePlacementRules.Traits traits) {
    }

    private record Sample(int cx, int cz, double height, double gradient,
                          boolean water, boolean lake, double river, String terrainClass,
                          String biome, String matchedStructure,
                          boolean gateAllowed, String gateReason, int gateScale) {
    }

    // ------------------------------------------------------------------ 数据包读取

    private static final class Datapack {
        final Map<String, JsonObject> structureSets = new LinkedHashMap<>();
        final Map<String, JsonObject> structures = new HashMap<>();
        final Map<String, JsonObject> biomeTags = new HashMap<>();
        final Map<String, Set<String>> tagCache = new HashMap<>();
        final Map<String, StructureDef> defCache = new HashMap<>();

        static Datapack open() {
            List<File> jars = candidateJars();
            for (File jar : jars) {
                try (ZipFile zf = new ZipFile(jar)) {
                    ZipEntry probe = zf.getEntry("data/minecraft/worldgen/structure_set/villages.json");
                    if (probe == null) continue;
                    Datapack dp = new Datapack();
                    var en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        String n = e.getName();
                        if (!n.endsWith(".json")) continue;
                        if (n.startsWith("data/minecraft/worldgen/structure_set/")) {
                            String id = "minecraft:" + n.substring(
                                    "data/minecraft/worldgen/structure_set/".length(), n.length() - 5);
                            dp.structureSets.put(id, parse(zf, e));
                        } else if (n.startsWith("data/minecraft/worldgen/structure/")) {
                            String id = "minecraft:" + n.substring(
                                    "data/minecraft/worldgen/structure/".length(), n.length() - 5);
                            dp.structures.put(id, parse(zf, e));
                        } else if (n.startsWith("data/minecraft/tags/worldgen/biome/")) {
                            String id = "minecraft:" + n.substring(
                                    "data/minecraft/tags/worldgen/biome/".length(), n.length() - 5);
                            dp.biomeTags.put(id, parse(zf, e));
                        }
                    }
                    return dp;
                } catch (Throwable ignored) {
                    // try next jar
                }
            }
            return null;
        }

        private static List<File> candidateJars() {
            List<File> out = new ArrayList<>();
            String cp = System.getProperty("java.class.path", "");
            for (String part : cp.split(File.pathSeparator)) {
                if (part.endsWith(".jar")) out.add(new File(part));
            }
            return out;
        }

        private static JsonObject parse(ZipFile zf, ZipEntry e) {
            try (InputStream in = zf.getInputStream(e);
                 InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(r).getAsJsonObject();
            } catch (Throwable t) {
                return new JsonObject();
            }
        }

        StructureDef structure(String id) {
            if (id == null) return null;
            if (defCache.containsKey(id)) return defCache.get(id);
            JsonObject o = structures.get(id);
            if (o == null) {
                defCache.put(id, null);
                return null;
            }
            Set<String> biomes = new HashSet<>();
            JsonElement b = o.get("biomes");
            if (b != null) {
                if (b.isJsonPrimitive()) {
                    collectBiomeRef(b.getAsString(), biomes, new HashSet<>());
                } else if (b.isJsonArray()) {
                    for (JsonElement x : b.getAsJsonArray()) {
                        if (x.isJsonPrimitive()) collectBiomeRef(x.getAsString(), biomes, new HashSet<>());
                    }
                }
            }
            Integer startY = null;
            if (o.has("start_height") && o.get("start_height").isJsonObject()) {
                JsonObject sh = o.getAsJsonObject("start_height");
                if (sh.has("absolute") && sh.get("absolute").isJsonPrimitive()) {
                    startY = sh.get("absolute").getAsInt();
                }
            }
            String type = str(o, "type", "");
            String step = str(o, "step", "");
            StructurePlacementRules.TerrainAdaptation adaptation = adaptationOf(
                    str(o, "terrain_adaptation", "none"));
            boolean beached = o.has("is_beached") && o.get("is_beached").isJsonPrimitive()
                    && o.get("is_beached").getAsBoolean();
            StructurePlacementRules.Traits traits =
                    new StructurePlacementRules.Traits(type, step, adaptation, beached);
            StructureDef def = new StructureDef(id, biomes, startY, traits);
            defCache.put(id, def);
            return def;
        }

        void collectBiomeRef(String ref, Set<String> out, Set<String> visiting) {
            if (ref == null || ref.isEmpty()) return;
            if (ref.startsWith("#")) {
                String tagId = ref.substring(1);
                if (!tagId.contains(":")) tagId = "minecraft:" + tagId;
                if (!visiting.add(tagId)) return;
                Set<String> resolved = tagCache.get(tagId);
                if (resolved == null) {
                    resolved = new HashSet<>();
                    JsonObject tag = biomeTags.get(tagId);
                    if (tag != null && tag.has("values")) {
                        for (JsonElement v : tag.getAsJsonArray("values")) {
                            if (v.isJsonPrimitive()) {
                                collectBiomeRef(v.getAsString(), resolved, visiting);
                            } else if (v.isJsonObject() && v.getAsJsonObject().has("id")) {
                                collectBiomeRef(str(v.getAsJsonObject(), "id", ""), resolved, visiting);
                            }
                        }
                    }
                    tagCache.put(tagId, resolved);
                }
                out.addAll(resolved);
            } else {
                String biomeId = ref.contains(":") ? ref : "minecraft:" + ref;
                out.add(biomeId);
            }
        }
    }

    private static StructurePlacementRules.TerrainAdaptation adaptationOf(String s) {
        if (s == null) return StructurePlacementRules.TerrainAdaptation.NONE;
        return switch (s.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "beard_thin" -> StructurePlacementRules.TerrainAdaptation.BEARD_THIN;
            case "beard_box" -> StructurePlacementRules.TerrainAdaptation.BEARD_BOX;
            case "bury" -> StructurePlacementRules.TerrainAdaptation.BURY;
            case "encapsulate" -> StructurePlacementRules.TerrainAdaptation.ENCAPSULATE;
            default -> StructurePlacementRules.TerrainAdaptation.NONE;
        };
    }

    private static String str(JsonObject o, String k, String def) {
        try {
            return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static int intVal(JsonObject o, String k, int def) {
        try {
            return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static double dbl(JsonObject o, String k, double def) {
        try {
            return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsDouble() : def;
        } catch (Throwable t) {
            return def;
        }
    }
}
