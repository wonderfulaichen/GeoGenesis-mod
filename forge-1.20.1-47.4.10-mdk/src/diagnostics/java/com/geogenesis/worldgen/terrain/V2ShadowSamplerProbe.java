package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTileTerrain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * 影子采样：同一坐标同时取「V2 参考米制高度」和「生产 e / Y」，只做统计，不改任何生产链。
 *
 * <p>用途是回答 R002 §10.1 的第一条硬前置：参考米怎么换成生产 e。探针输出三组数据：</p>
 * <ol>
 *   <li>V2 原始米制分布（陆地/海洋分位数、陆地占比）；</li>
 *   <li>四个候选映射下的世界 Y 分布（陆地 p50/p90/p99/max、海底深度）；</li>
 *   <li>与现行生产的对照（海陆符号一致率、Pearson 相关、生产地形类型计数）。</li>
 * </ol>
 *
 * <p>所有映射都强制 {@code m=0 → e=0}，因为海岸线必须仍由最终高度过零产生；改变零点
 * 会把整条海岸线平移。候选映射只是诊断口径，不代表已批准的规格。</p>
 *
 * <p>⚠ 两套世界的陆地位置本来就不同（V2 独立撒核），所以「海陆一致率」低是预期现象，
 * 不是 bug；它用来量化接入后类型/群系会大面积换位，而不是用来选映射。</p>
 *
 * <p>用法：{@code gradlew runV2ShadowSamplerProbe -PshadowArgs="--half=16000 --step=512"}。
 * 加 {@code --tile} 则改用已经跑侵蚀/海岸/重映射的 tile 版高度（慢，建议小窗口）。</p>
 */
public final class V2ShadowSamplerProbe {
    private static final int SEA_LEVEL_Y = 63;
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    /** V2 参考地形点函数实测峰值（米）；映射只认这个固定参考，不随窗口滑动。 */
    private static final double REF_LAND_PEAK_M = 4500.0;
    private static final double REF_SEA_DEPTH_M = 7358.0;
    /** 参考映射把陆地峰放到 e≈0.92（生产理论峰 Y≈280），留出软钳制余量。 */
    private static final double REF_LAND_PEAK_E = 0.92;
    private static final double SHALLOW_SEA_FRACTION = 0.55;
    private static final double COMPACT_LAND_PEAK_E = 0.37;
    private static final double COMPACT_SEA_FRACTION = 0.65;

    private V2ShadowSamplerProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Options options = Options.parse(args);
        TerrainParams params = loadParams();
        System.out.printf(Locale.ROOT, "[shadow] seed=%d mode=%s origin=(%.0f,%.0f) "
                        + "half=%.0f step=%.0f%n",
                options.seed, options.tile ? "tile" : "point",
                options.originX, options.originZ, options.half, options.step);

        Samples samples = sample(options, params);
        Report report = Report.of(samples, params);
        report.print(samples);
        writeOutputs(options, samples, report);
    }

    private static TerrainParams loadParams() throws IOException {
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            config.printSummary("shadow");
            return config.params();
        } catch (IOException missing) {
            System.out.printf(Locale.ROOT, "[shadow] WARNING config unavailable (%s); using defaults%n",
                    missing.getMessage());
            return TerrainParams.defaults();
        }
    }

    private static Samples sample(Options options, TerrainParams params) {
        MorphTerrainSampler production = new MorphTerrainSampler(options.seed, params, MIN_Y, MAX_Y);
        V2InfiniteTerrain point = options.tile ? null : new V2InfiniteTerrain(options.seed);
        V2InfiniteTileTerrain tile = options.tile ? new V2InfiniteTileTerrain(options.seed) : null;
        double horizontalScale = params.horizontalScale();

        int size = (int) Math.floor(2.0 * options.half / options.step) + 1;
        int total = size * size;
        Samples samples = new Samples(total);
        long started = System.nanoTime();
        int index = 0;
        for (int gz = 0; gz < size; gz++) {
            double z = options.originZ - options.half + gz * options.step;
            for (int gx = 0; gx < size; gx++) {
                double x = options.originX - options.half + gx * options.step;
                BaseColumn column = production.sampleColumn(x / horizontalScale, z / horizontalScale);
                samples.x[index] = x;
                samples.z[index] = z;
                samples.v2Metres[index] = tile != null ? tile.height(x, z) : point.height(x, z);
                samples.productionE[index] = column.e;
                samples.productionY[index] = productionY(column.e, params);
                samples.terrainType[index] = column.terrainType == null ? "NULL" : column.terrainType.name();
                index++;
            }
        }
        samples.sampleMs = (System.nanoTime() - started) / 1_000_000L;
        samples.size = size;
        return samples;
    }

    private static double productionY(double e, TerrainParams params) {
        if (e <= 0.0) {
            return SEA_LEVEL_Y - Math.min(1.0, -e) * (SEA_LEVEL_Y - MIN_Y);
        }
        double scaled = Math.max(0.0, Math.min(1.0, e * params.verticalScale()));
        return SEA_LEVEL_Y + scaled * (MAX_Y - SEA_LEVEL_Y) * params.peakHeightFraction();
    }

    private static void writeOutputs(Options options, Samples samples, Report report) throws IOException {
        Path directory = Path.of("build", "v2-preview", "shadow",
                options.tile ? "tile" : "point").toAbsolutePath().normalize();
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("summary.json"), report.toJson(), StandardCharsets.UTF_8);
        StringBuilder tsv = new StringBuilder(
                "x\tz\tv2_m\tv2_land\tproduction_e\tproduction_y\tproduction_land\tproduction_type\n");
        for (int i = 0; i < samples.size * samples.size; i++) {
            tsv.append(String.format(Locale.ROOT, "%.0f\t%.0f\t%.3f\t%d\t%.6f\t%.3f\t%d\t%s%n",
                    samples.x[i], samples.z[i], samples.v2Metres[i],
                    samples.v2Metres[i] > 0.0 ? 1 : 0, samples.productionE[i],
                    samples.productionY[i], samples.productionE[i] > 0.0 ? 1 : 0,
                    samples.terrainType[i]));
        }
        Files.writeString(directory.resolve("samples.tsv"), tsv.toString(), StandardCharsets.UTF_8);
        System.out.printf(Locale.ROOT, "[shadow] wrote %s%n", directory);
    }

    private record Options(long seed, double originX, double originZ, double half, double step,
                           boolean tile) {
        static Options parse(String[] args) {
            // 允许 -PshadowArgs=--tile,--half=3000（Gradle 只给一个带空格的参数时会被 cmd 拆坏）。
            String[] expanded = Arrays.stream(args)
                    .flatMap(arg -> Arrays.stream(arg.split(",")))
                    .filter(arg -> !arg.isEmpty())
                    .toArray(String[]::new);
            args = expanded;
            long seed = 12345L;
            double originX = 0.0;
            double originZ = 0.0;
            double half = 16000.0;
            double step = 512.0;
            boolean halfProvided = false;
            boolean stepProvided = false;
            boolean tile = false;
            for (String arg : args) {
                if (arg.equals("--tile")) {
                    tile = true;
                } else if (arg.startsWith("--seed=")) {
                    seed = Long.parseLong(arg.substring("--seed=".length()));
                } else if (arg.startsWith("--origin-x=")) {
                    originX = Double.parseDouble(arg.substring("--origin-x=".length()));
                } else if (arg.startsWith("--origin-z=")) {
                    originZ = Double.parseDouble(arg.substring("--origin-z=".length()));
                } else if (arg.startsWith("--half=")) {
                    half = Double.parseDouble(arg.substring("--half=".length()));
                    halfProvided = true;
                } else if (arg.startsWith("--step=")) {
                    step = Double.parseDouble(arg.substring("--step=".length()));
                    stepProvided = true;
                } else {
                    throw new IllegalArgumentException("unknown argument: " + arg);
                }
            }
            if (tile && !halfProvided) half = 2000.0;
            if (tile && !stepProvided) step = 128.0;
            if (tile && half > 3000.0) {
                throw new IllegalArgumentException("--tile is slow; keep --half <= 3000");
            }
            if (half <= 0.0 || step <= 0.0) {
                throw new IllegalArgumentException("--half and --step must be positive");
            }
            return new Options(seed, originX, originZ, half, step, tile);
        }
    }

    private static final class Samples {
        final double[] x;
        final double[] z;
        final double[] v2Metres;
        final double[] productionE;
        final double[] productionY;
        final String[] terrainType;
        int size;
        long sampleMs;

        Samples(int total) {
            x = new double[total];
            z = new double[total];
            v2Metres = new double[total];
            productionE = new double[total];
            productionY = new double[total];
            terrainType = new String[total];
        }
    }

    private record Mapping(String name, double landPeakM, double landPeakE,
                           double seaDepthM, double seaDepthE) {
        double toE(double metres) {
            if (metres >= 0.0) {
                return Math.min(1.0, metres / landPeakM * landPeakE);
            }
            return Math.max(-1.0, metres / seaDepthM * seaDepthE);
        }
    }

    private record Report(double v2LandFraction, double v2LandP50, double v2LandP90,
                          double v2LandP99, double v2LandMax, double v2SeaP1,
                          double v2SeaP50, double v2SeaMin, double productionLandFraction,
                          double productionLandP50, double productionLandP90,
                          double productionSeaP50, double productionSeaP1,
                          double productionSeaMin, double signAgreement, double pearson,
                          double bothLandFraction, double bothSeaFraction,
                          double v2LandProductionSea, double v2SeaProductionLand,
                          double[] mappings, String[] types) {

        static Report of(Samples samples, TerrainParams params) {
            int n = samples.size * samples.size;
            double[] v2Land = new double[n];
            double[] v2Sea = new double[n];
            double[] prodLand = new double[n];
            double[] prodSea = new double[n];
            int v2LandCount = 0;
            int v2SeaCount = 0;
            int prodLandCount = 0;
            int prodSeaCount = 0;
            int bothLand = 0;
            int bothSea = 0;
            int v2LandProdSea = 0;
            int v2SeaProdLand = 0;
            double sumV2 = 0.0;
            double sumProd = 0.0;
            double sumV2Sq = 0.0;
            double sumProdSq = 0.0;
            double sumCross = 0.0;
            for (int i = 0; i < n; i++) {
                double metres = samples.v2Metres[i];
                double e = samples.productionE[i];
                boolean v2LandHere = metres > 0.0;
                boolean prodLandHere = e > 0.0;
                if (v2LandHere) v2Land[v2LandCount++] = metres; else v2Sea[v2SeaCount++] = metres;
                if (prodLandHere) prodLand[prodLandCount++] = e; else prodSea[prodSeaCount++] = e;
                if (v2LandHere && prodLandHere) bothLand++;
                if (!v2LandHere && !prodLandHere) bothSea++;
                if (v2LandHere && !prodLandHere) v2LandProdSea++;
                if (!v2LandHere && prodLandHere) v2SeaProdLand++;
                sumV2 += metres;
                sumProd += e;
                sumV2Sq += metres * metres;
                sumProdSq += e * e;
                sumCross += metres * e;
            }
            double[] sortedLand = sort(v2Land, v2LandCount);
            double[] sortedSea = sort(v2Sea, v2SeaCount);
            double[] sortedProdLand = sort(prodLand, prodLandCount);
            double[] sortedProdSea = sort(prodSea, prodSeaCount);
            double meanV2 = sumV2 / n;
            double meanProd = sumProd / n;
            double varV2 = sumV2Sq / n - meanV2 * meanV2;
            double varProd = sumProdSq / n - meanProd * meanProd;
            double cov = sumCross / n - meanV2 * meanProd;
            double pearson = varV2 > 0.0 && varProd > 0.0 ? cov / Math.sqrt(varV2 * varProd) : 0.0;

            double[] mappings = mappingRows(samples, sortedLand, sortedSea,
                    sortedProdLand, sortedProdSea, params);
            String[] types = typeCounts(samples);
            int agreed = bothLand + bothSea;
            return new Report(
                    v2LandCount * 100.0 / n,
                    pct(sortedLand, 0.50), pct(sortedLand, 0.90),
                    pct(sortedLand, 0.99), sortedLand.length == 0 ? Double.NaN
                    : sortedLand[sortedLand.length - 1],
                    pct(sortedSea, 0.01), pct(sortedSea, 0.50),
                    sortedSea.length == 0 ? Double.NaN : sortedSea[0],
                    prodLandCount * 100.0 / n,
                    pct(sortedProdLand, 0.50), pct(sortedProdLand, 0.90),
                    pct(sortedProdSea, 0.50), pct(sortedProdSea, 0.01),
                    sortedProdSea.length == 0 ? Double.NaN : sortedProdSea[0],
                    agreed * 100.0 / n, pearson,
                    bothLand * 100.0 / n, bothSea * 100.0 / n,
                    v2LandProdSea * 100.0 / n, v2SeaProdLand * 100.0 / n,
                    mappings, types);
        }

        private static double[] mappingRows(Samples samples, double[] sortedLand, double[] sortedSea,
                                            double[] sortedProdLand, double[] sortedProdSea,
                                            TerrainParams params) {
            double[] rows = new double[20];
            Mapping[] mappings = {
                    new Mapping("reference", REF_LAND_PEAK_M, REF_LAND_PEAK_E,
                            REF_SEA_DEPTH_M, 1.0),
                    new Mapping("shallow-sea", REF_LAND_PEAK_M, REF_LAND_PEAK_E,
                            REF_SEA_DEPTH_M, SHALLOW_SEA_FRACTION),
                    new Mapping("compact", REF_LAND_PEAK_M, COMPACT_LAND_PEAK_E,
                            REF_SEA_DEPTH_M, COMPACT_SEA_FRACTION),
                    fitMapping(sortedLand, sortedSea, sortedProdLand, sortedProdSea)
            };
            int row = 0;
            for (Mapping mapping : mappings) {
                Stats stats = mappedStats(samples, mapping, params);
                rows[row * 5] = stats.landY50;
                rows[row * 5 + 1] = stats.landY99;
                rows[row * 5 + 2] = stats.landYMax;
                rows[row * 5 + 3] = stats.seaY50;
                rows[row * 5 + 4] = stats.seaYMin;
                row++;
            }
            return rows;
        }

        private static Mapping fitMapping(double[] v2Land, double[] v2Sea,
                                          double[] prodLand, double[] prodSea) {
            double landRatio = v2Land.length > 0 && pct(v2Land, 0.90) > 0.0
                    ? pct(prodLand, 0.90) / pct(v2Land, 0.90) : REF_LAND_PEAK_E / REF_LAND_PEAK_M;
            double seaRatio = v2Sea.length > 0 && pct(v2Sea, 0.50) < 0.0
                    ? pct(prodSea, 0.50) / pct(v2Sea, 0.50) : 1.0 / REF_SEA_DEPTH_M;
            return new Mapping("fit-production", 1.0, Math.max(1.0e-6, landRatio),
                    1.0, Math.max(1.0e-6, seaRatio));
        }

        private static Stats mappedStats(Samples samples, Mapping mapping, TerrainParams params) {
            int n = samples.size * samples.size;
            double[] landY = new double[n];
            double[] seaY = new double[n];
            int landCount = 0;
            int seaCount = 0;
            for (int i = 0; i < n; i++) {
                double y = mappedY(samples.v2Metres[i], mapping, params);
                if (samples.v2Metres[i] > 0.0) landY[landCount++] = y; else seaY[seaCount++] = y;
            }
            Arrays.sort(landY, 0, landCount);
            Arrays.sort(seaY, 0, seaCount);
            return new Stats(pct(landY, landCount, 0.50), pct(landY, landCount, 0.99),
                    landCount == 0 ? Double.NaN : landY[landCount - 1],
                    pct(seaY, seaCount, 0.50), seaCount == 0 ? Double.NaN : seaY[0]);
        }

        private static double mappedY(double metres, Mapping mapping, TerrainParams params) {
            double e = mapping.toE(metres);
            if (e <= 0.0) {
                return SEA_LEVEL_Y - Math.min(1.0, -e) * (SEA_LEVEL_Y - MIN_Y);
            }
            double scaled = Math.min(1.0, e * params.verticalScale());
            return SEA_LEVEL_Y + scaled * (MAX_Y - SEA_LEVEL_Y) * params.peakHeightFraction();
        }

        private static String[] typeCounts(Samples samples) {
            java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
            for (int i = 0; i < samples.size * samples.size; i++) {
                counts.merge(samples.terrainType[i], 1, Integer::sum);
            }
            String[] rows = new String[counts.size()];
            int i = 0;
            for (java.util.Map.Entry<String, Integer> entry : counts.entrySet()) {
                rows[i++] = entry.getKey() + "=" + entry.getValue();
            }
            return rows;
        }

        void print(Samples samples) {
            System.out.printf(Locale.ROOT,
                    "[shadow] samples=%d sampleMs=%d land=%.2f%%%n",
                    samples.size * samples.size, samples.sampleMs, v2LandFraction);
            System.out.printf(Locale.ROOT,
                    "[shadow] V2 land m: p50=%.1f p90=%.1f p99=%.1f max=%.1f%n",
                    v2LandP50, v2LandP90, v2LandP99, v2LandMax);
            System.out.printf(Locale.ROOT,
                    "[shadow] V2 sea m: p1=%.1f p50=%.1f min=%.1f%n",
                    v2SeaP1, v2SeaP50, v2SeaMin);
            System.out.printf(Locale.ROOT,
                    "[shadow] production e: land=%.2f%% landP50=%.3f landP90=%.3f "
                            + "seaP50=%.3f seaP1=%.3f seaMin=%.3f%n",
                    productionLandFraction, productionLandP50, productionLandP90,
                    productionSeaP50, productionSeaP1, productionSeaMin);
            System.out.printf(Locale.ROOT,
                    "[shadow] agreement: sign=%.2f%% pearson=%.3f bothLand=%.2f%% bothSea=%.2f%% "
                            + "v2LandProdSea=%.2f%% v2SeaProdLand=%.2f%%%n",
                    signAgreement, pearson, bothLandFraction, bothSeaFraction,
                    v2LandProductionSea, v2SeaProductionLand);
            String[] names = {"reference", "shallow-sea", "compact", "fit-production"};
            for (int i = 0; i < 4; i++) {
                System.out.printf(Locale.ROOT,
                        "[shadow] map=%-16s landY p50=%.1f p99=%.1f max=%.1f "
                                + "seaY p50=%.1f min=%.1f%n",
                        names[i], mappings[i * 5], mappings[i * 5 + 1], mappings[i * 5 + 2],
                        mappings[i * 5 + 3], mappings[i * 5 + 4]);
            }
            System.out.printf(Locale.ROOT, "[shadow] production types:");
            for (String type : types) System.out.printf(Locale.ROOT, " %s", type);
            System.out.println();
        }

        String toJson() {
            return "{\n"
                    + "  \"v2LandFraction\": " + v2LandFraction + ",\n"
                    + "  \"v2LandMetres\": {\"p50\": " + v2LandP50 + ", \"p90\": " + v2LandP90
                    + ", \"p99\": " + v2LandP99 + ", \"max\": " + v2LandMax + "},\n"
                    + "  \"v2SeaMetres\": {\"p1\": " + v2SeaP1 + ", \"p50\": " + v2SeaP50
                    + ", \"min\": " + v2SeaMin + "},\n"
                    + "  \"productionLandFraction\": " + productionLandFraction + ",\n"
                    + "  \"productionLandE\": {\"p50\": " + productionLandP50
                    + ", \"p90\": " + productionLandP90 + "},\n"
                    + "  \"productionSeaE\": {\"p50\": " + productionSeaP50
                    + ", \"p1\": " + productionSeaP1 + ", \"min\": " + productionSeaMin + "},\n"
                    + "  \"signAgreement\": " + signAgreement + ",\n"
                    + "  \"pearson\": " + pearson + ",\n"
                    + "  \"confusionPercent\": {\"bothLand\": " + bothLandFraction
                    + ", \"bothSea\": " + bothSeaFraction
                    + ", \"v2LandProductionSea\": " + v2LandProductionSea
                    + ", \"v2SeaProductionLand\": " + v2SeaProductionLand + "},\n"
                    + "  \"mappings\": [\n"
                    + mappingJson(0, "reference") + ",\n"
                    + mappingJson(1, "shallow-sea") + ",\n"
                    + mappingJson(2, "compact") + ",\n"
                    + mappingJson(3, "fit-production") + "\n"
                    + "  ],\n"
                    + "  \"note\": \"CANDIDATE ONLY: m=0 maps to e=0; fit-production is a "
                    + "window-local diagnostic, not a spec\"\n"
                    + "}\n";
        }

        private String mappingJson(int index, String name) {
            return "    {\"name\": \"" + name + "\", \"landY50\": " + mappings[index * 5]
                    + ", \"landY99\": " + mappings[index * 5 + 1]
                    + ", \"landYMax\": " + mappings[index * 5 + 2]
                    + ", \"seaY50\": " + mappings[index * 5 + 3]
                    + ", \"seaYMin\": " + mappings[index * 5 + 4] + "}";
        }

        private record Stats(double landY50, double landY99, double landYMax,
                             double seaY50, double seaYMin) {
        }
    }

    private static double[] sort(double[] values, int count) {
        double[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        return sorted;
    }

    private static double pct(double[] sorted, double p) {
        return pct(sorted, sorted.length, p);
    }

    private static double pct(double[] sorted, int count, double p) {
        if (count <= 0) return Double.NaN;
        double rank = p * (count - 1);
        int low = (int) Math.floor(rank);
        int high = Math.min(count - 1, low + 1);
        double fraction = rank - low;
        return sorted[low] * (1.0 - fraction) + sorted[high] * fraction;
    }
}
