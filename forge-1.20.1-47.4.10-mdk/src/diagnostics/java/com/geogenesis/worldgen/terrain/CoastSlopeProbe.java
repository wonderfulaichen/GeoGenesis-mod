package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 基于当前配置的基础地形，统计海岸、坡度与海陆构成。 */
public final class CoastSlopeProbe {
    private static final long SEED = 9139912035078620160L;
    private static final int TOP_STEEP_COUNT = 10;
    private static final double MIN_TOP_SLOPE = 0.5;

    private record TerrainSamples(double[][] elevation, TerrainClass[][] types, long elapsedMs) { }

    private record Steep(double slope, double x, double z, String axis, double e0, double e1) { }

    private record SlopeSummary(DoubleSamples land, DoubleSamples sea, DoubleSamples coast,
                                long plateauCells, long flatPairs, long totalPairs) { }

    private static final class DoubleSamples {
        private double[] values = new double[1024];
        private int size;

        private void add(double value) {
            if (size == values.length) values = Arrays.copyOf(values, values.length * 2);
            values[size++] = value;
        }

        private double[] sorted() {
            double[] copy = Arrays.copyOf(values, size);
            Arrays.sort(copy);
            return copy;
        }

        private int size() { return size; }
    }

    private CoastSlopeProbe() { }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        double half = args.length > 0 ? Double.parseDouble(args[0]) : 16000.0;
        double step = args.length > 1 ? Double.parseDouble(args[1]) : 64.0;
        if (half <= 0.0 || step <= 0.0) {
            throw new IllegalArgumentException("halfSpan and step must be positive");
        }

        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            config.printSummary(SEED);
            TerrainSamples samples = sampleTerrain(half, step, config.params());
            printReport(half, step, samples, config);
        }
    }

    private static TerrainSamples sampleTerrain(double half, double step, TerrainParams params) {
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params, -64, 320);
        int size = (int) Math.floor(2 * half / step) + 1;
        double[][] elevation = new double[size][size];
        TerrainClass[][] types = new TerrainClass[size][size];
        long started = System.nanoTime();
        for (int z = 0; z < size; z++) {
            double wz = -half + z * step;
            for (int x = 0; x < size; x++) {
                BaseColumn column = sampler.sampleColumn(-half + x * step, wz);
                elevation[z][x] = column.e;
                types[z][x] = column.terrainType;
            }
        }
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        return new TerrainSamples(elevation, types, elapsedMs);
    }

    private static void printReport(double half, double step, TerrainSamples samples,
                                    TerrainProbeConfig config) {
        double[][] elevation = samples.elevation();
        System.out.printf(Locale.ROOT, "[sampling] elapsed=%d ms%n", samples.elapsedMs());
        printComposition(half, step, elevation, samples.types(), config.params());
        SlopeSummary summary = analyzeSlopes(elevation, step, config);
        printSlopeSummary(summary, elevation.length, step, config);
        printTopSteep(elevation, half, step, config);
        System.out.printf(Locale.ROOT,
                "[resolution] slopes are average rise/run between samples, not per-block; "
                        + "features narrower than %.1f blocks may be missed.%n",
                step * config.params().horizontalScale());
    }

    private static void printComposition(double half, double step, double[][] e,
                                         TerrainClass[][] types, TerrainParams params) {
        long land = 0, shelf = 0, ocean = 0, deep = 0;
        long ridge = 0, seamount = 0, volcano = 0;
        int size = e.length;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                if (e[z][x] > 0.0) land++;
                TerrainClass type = types[z][x];
                if (type == null) continue;
                switch (type) {
                    case CONTINENTAL_SHELF -> shelf++;
                    case OCEAN -> ocean++;
                    case DEEP_OCEAN -> deep++;
                    case SUBMARINE_RIDGE -> ridge++;
                    case SEAMOUNT -> seamount++;
                    case VOLCANO -> volcano++;
                    default -> { }
                }
            }
        }
        long total = (long) size * size;
        long sea = total - land;
        System.out.printf(Locale.ROOT,
                "=== 海岸坡度 seed=%d 网格=%d×%d 视野=%.0f×%.0f wu 步长=%.1f wu (%.1f blocks) ===%n",
                SEED, size, size, 2 * half, 2 * half, step,
                step * params.horizontalScale());
        System.out.printf(Locale.ROOT, "[海陆构成] 陆地=%.2f%% 海洋=%.2f%%%n",
                100.0 * land / total, 100.0 * sea / total);
        System.out.printf(Locale.ROOT,
                "[地形类型] 陆架=%.2f%% 海洋=%.2f%% 深海=%.2f%% 洋中脊=%.2f%% "
                        + "海山=%.2f%% 陆上火山=%.2f%% (占全部采样点)%n",
                100.0 * shelf / total, 100.0 * ocean / total, 100.0 * deep / total,
                100.0 * ridge / total, 100.0 * seamount / total, 100.0 * volcano / total);
    }

    private static SlopeSummary analyzeSlopes(double[][] e, double stepWu,
                                              TerrainProbeConfig config) {
        int size = e.length;
        DoubleSamples land = new DoubleSamples();
        DoubleSamples sea = new DoubleSamples();
        DoubleSamples coast = new DoubleSamples();
        long plateauCells = 0, flatPairs = 0, totalPairs = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                double here = e[z][x];
                if (x + 1 < size) {
                    double next = e[z][x + 1];
                    double slope = blockSlope(here, next, stepWu, config);
                    totalPairs++;
                    if (slope == 0.0) flatPairs++;
                    addSlopeSample(here, next, slope, land, sea, coast);
                }
                if (z + 1 < size) {
                    double next = e[z + 1][x];
                    double slope = blockSlope(here, next, stepWu, config);
                    totalPairs++;
                    if (slope == 0.0) flatPairs++;
                    addSlopeSample(here, next, slope, land, sea, coast);
                }
                if (isPlateau(e, x, z, config)) plateauCells++;
            }
        }
        return new SlopeSummary(land, sea, coast, plateauCells, flatPairs, totalPairs);
    }

    private static void addSlopeSample(double e0, double e1, double slope,
                                       DoubleSamples land, DoubleSamples sea,
                                       DoubleSamples coast) {
        if ((e0 > 0.0) != (e1 > 0.0)) coast.add(slope);
        else if (e0 > 0.0) land.add(slope);
        else sea.add(slope);
    }

    private static boolean isPlateau(double[][] e, int x, int z, TerrainProbeConfig config) {
        int size = e.length;
        if (x == 0 || z == 0 || x + 1 == size || z + 1 == size) return false;
        double height = config.heightFromE(e[z][x]);
        return height == config.heightFromE(e[z][x - 1])
                && height == config.heightFromE(e[z][x + 1])
                && height == config.heightFromE(e[z - 1][x])
                && height == config.heightFromE(e[z + 1][x]);
    }

    private static void printSlopeSummary(SlopeSummary summary, int gridSize, double stepWu,
                                          TerrainProbeConfig config) {
        TerrainParams params = config.params();
        System.out.printf(Locale.ROOT,
                "[坡度] 单位=block/block 陆侧=%.2f blocks/e 海侧=%.2f blocks/e "
                        + "采样间距=%.1f blocks；计入横纵相邻样本%n",
                config.landBlocksPerE(), config.seaBlocksPerE(),
                stepWu * params.horizontalScale());
        printStats("land", summary.land());
        printStats("seafloor", summary.sea());
        printStats("coast-crossing", summary.coast());
        long totalCells = (long) gridSize * gridSize;
        System.out.printf(Locale.ROOT,
                "[plateaus] interiorCells=%.3f%% equalHeightNeighborPairs=%.2f%%%n",
                100.0 * summary.plateauCells() / totalCells,
                100.0 * summary.flatPairs() / Math.max(1, summary.totalPairs()));
    }

    private static void printTopSteep(double[][] e, double half, double stepWu,
                                      TerrainProbeConfig config) {
        List<Steep> steepest = new ArrayList<>(TOP_STEEP_COUNT);
        for (int z = 0; z < e.length; z++) {
            for (int x = 0; x < e.length; x++) {
                double worldX = -half + x * stepWu;
                double worldZ = -half + z * stepWu;
                if (x + 1 < e.length) {
                    retainSteepest(steepest, e[z][x], e[z][x + 1], worldX, worldZ,
                            "x", stepWu, config);
                }
                if (z + 1 < e.length) {
                    retainSteepest(steepest, e[z][x], e[z + 1][x], worldX, worldZ,
                            "z", stepWu, config);
                }
            }
        }
        steepest.sort(Comparator.comparingDouble(Steep::slope).reversed());
        System.out.println("[steepest-samples] top 10 block/block (both axes)");
        for (int i = 0; i < steepest.size(); i++) printSteep(i + 1, steepest.get(i), config);
    }

    private static void retainSteepest(List<Steep> steepest, double e0, double e1,
                                       double x, double z, String axis, double stepWu,
                                       TerrainProbeConfig config) {
        double slope = blockSlope(e0, e1, stepWu, config);
        if (slope <= MIN_TOP_SLOPE) return;
        Steep sample = new Steep(slope, x, z, axis, e0, e1);
        if (steepest.size() < TOP_STEEP_COUNT) {
            steepest.add(sample);
            return;
        }
        int shallowest = 0;
        for (int i = 1; i < steepest.size(); i++) {
            if (steepest.get(i).slope() < steepest.get(shallowest).slope()) shallowest = i;
        }
        if (slope > steepest.get(shallowest).slope()) steepest.set(shallowest, sample);
    }

    private static void printSteep(int rank, Steep sample, TerrainProbeConfig config) {
        double rise = Math.abs(config.heightFromE(sample.e1()) - config.heightFromE(sample.e0()));
        System.out.printf(Locale.ROOT,
                "  %2d. %.3f axis=%s at (%.0f,%.0f) e %.4f -> %.4f rise=%.1f blocks%n",
                rank, sample.slope(), sample.axis(), sample.x(), sample.z(),
                sample.e0(), sample.e1(), rise);
    }

    private static double blockSlope(double e0, double e1, double stepWu,
                                     TerrainProbeConfig config) {
        double rise = Math.abs(config.heightFromE(e1) - config.heightFromE(e0));
        return rise / (stepWu * config.params().horizontalScale());
    }

    private static void printStats(String name, DoubleSamples samples) {
        if (samples.size() == 0) {
            System.out.printf("[slope:%s] no samples%n", name);
            return;
        }
        double[] sorted = samples.sorted();
        System.out.printf(Locale.ROOT,
                "[slope:%s] n=%d P50=%.4f P90=%.4f P99=%.4f P99.9=%.4f max=%.4f%n",
                name, sorted.length, pct(sorted, 0.50), pct(sorted, 0.90),
                pct(sorted, 0.99), pct(sorted, 0.999), sorted[sorted.length - 1]);
    }

    private static double pct(double[] sorted, double quantile) {
        int index = (int) Math.round(quantile * (sorted.length - 1));
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
    }
}
