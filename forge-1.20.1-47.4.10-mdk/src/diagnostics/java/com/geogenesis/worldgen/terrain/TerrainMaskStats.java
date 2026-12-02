package com.geogenesis.worldgen.terrain;

import java.util.Arrays;

/** 对采样后的最终高度海陆掩码进行粗略描述统计。 */
public final class TerrainMaskStats {
    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 1, -1};
    private static final double MAX_STRAIT_BLOCKS = 2000.0;

    public record Summary(int componentCount, int edgeComponents, int interiorComponents,
                          long landCells, long interiorLandCells, int largestComponentCells,
                          int largestInteriorComponentCells, int openSeaCells, int straitSections,
                          double[] straitWidthsBlocks) {
        public void print(int size, double sampleStepWu, double horizontalScale) {
            double totalCells = (double) size * size;
            System.out.printf("[land-components] 4-neighbor sampled components=%d window-edge-touching=%d "
                            + "interior-components=%d (not necessarily islands)%n",
                    componentCount, edgeComponents, interiorComponents);
            System.out.printf("[land-components] landCells=%d landPct=%.2f largestPctOfLand=%.2f "
                            + "largestInteriorComponentCells=%d allInteriorComponentsPctOfLand=%.2f%n",
                    landCells, 100.0 * landCells / totalCells,
                    100.0 * largestComponentCells / Math.max(1.0, landCells),
                    largestInteriorComponentCells, 100.0 * interiorLandCells / Math.max(1.0, landCells));
            System.out.printf("[strait-samples] openSeaCells=%d candidateSections<=%.0f blocks: %d "
                            + "sampleStep=%.1f wu=%.1f blocks%n",
                    openSeaCells, MAX_STRAIT_BLOCKS, straitSections,
                    sampleStepWu, sampleStepWu * horizontalScale);
            if (straitWidthsBlocks.length > 0) {
                System.out.printf("[strait-samples] widthBlocks P10=%.1f P50=%.1f P90=%.1f "
                                + "maxWithinCandidateLimit=%.1f "
                                + "(cross-section samples, not unique straits)%n",
                        pct(straitWidthsBlocks, 0.10), pct(straitWidthsBlocks, 0.50),
                        pct(straitWidthsBlocks, 0.90), straitWidthsBlocks[straitWidthsBlocks.length - 1]);
            } else {
                System.out.println("[strait-samples] no resolved cross-sections at this sampling scale");
            }
            System.out.printf("[resolution] width estimate uses sampled water cells; boundary uncertainty is "
                            + "about one sample step (%.1f blocks). Channels narrower than one step may be missed.%n",
                    sampleStepWu * horizontalScale);
            System.out.println("[resolution] counts include only ocean-connected runs bracketed by different land components.");
        }
    }

    private TerrainMaskStats() { }

    public static Summary analyze(double[][] e, double sampleStepWu, double horizontalScale) {
        if (e.length < 3 || sampleStepWu <= 0.0 || horizontalScale <= 0.0) {
            throw new IllegalArgumentException("grid must be >=3 and scales must be positive");
        }
        int size = e.length;
        int cells = Math.multiplyExact(size, size);
        boolean[] land = new boolean[cells];
        boolean[] openSea = new boolean[cells];
        int[] component = new int[cells];
        Arrays.fill(component, -1);
        int[] queue = new int[cells];
        long landCount = 0;
        for (int z = 0; z < size; z++) {
            if (e[z].length != size) throw new IllegalArgumentException("height grid must be square");
            for (int x = 0; x < size; x++) {
                int at = z * size + x;
                land[at] = e[z][x] > 0.0;
                if (land[at]) landCount++;
            }
        }

        ComponentSummary components = labelLand(land, component, queue, size);
        int openSeaCount = labelOpenSea(land, openSea, queue, size);
        double[] widths = collectStraitSections(land, openSea, component, size,
                sampleStepWu * horizontalScale);
        return new Summary(components.count, components.edgeCount, components.interiorCount,
                landCount, components.interiorCells, components.largestCells,
                components.largestInteriorCells, openSeaCount, widths.length, widths);
    }

    private static ComponentSummary labelLand(boolean[] land, int[] labels, int[] queue,
                                               int size) {
        int count = 0, edgeCount = 0, largest = 0, largestInterior = 0;
        long interiorCells = 0;
        for (int start = 0; start < land.length; start++) {
            if (!land[start] || labels[start] >= 0) continue;
            int head = 0, tail = 0, area = 0;
            labels[start] = count;
            queue[tail++] = start;
            boolean edge = false;
            while (head < tail) {
                int at = queue[head++];
                int x = at % size, z = at / size;
                area++;
                edge |= x == 0 || z == 0 || x == size - 1 || z == size - 1;
                for (int k = 0; k < 4; k++) {
                    int nx = x + DX[k], nz = z + DZ[k];
                    if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                    int next = nz * size + nx;
                    if (land[next] && labels[next] < 0) {
                        labels[next] = count;
                        queue[tail++] = next;
                    }
                }
            }
            if (edge) edgeCount++;
            else {
                interiorCells += area;
                largestInterior = Math.max(largestInterior, area);
            }
            largest = Math.max(largest, area);
            count++;
        }
        return new ComponentSummary(count, edgeCount, count - edgeCount, interiorCells,
                largest, largestInterior);
    }

    private static int labelOpenSea(boolean[] land, boolean[] openSea, int[] queue, int size) {
        int head = 0, tail = 0;
        for (int x = 0; x < size; x++) {
            tail = addSea(x, land, openSea, queue, tail);
            tail = addSea((size - 1) * size + x, land, openSea, queue, tail);
        }
        for (int z = 1; z < size - 1; z++) {
            tail = addSea(z * size, land, openSea, queue, tail);
            tail = addSea(z * size + size - 1, land, openSea, queue, tail);
        }
        while (head < tail) {
            int at = queue[head++];
            int x = at % size, z = at / size;
            for (int k = 0; k < 4; k++) {
                int nx = x + DX[k], nz = z + DZ[k];
                if (nx < 0 || nz < 0 || nx >= size || nz >= size) continue;
                int next = nz * size + nx;
                tail = addSea(next, land, openSea, queue, tail);
            }
        }
        return tail;
    }

    private static int addSea(int at, boolean[] land, boolean[] openSea, int[] queue, int tail) {
        if (!land[at] && !openSea[at]) {
            openSea[at] = true;
            queue[tail++] = at;
        }
        return tail;
    }

    private static double[] collectStraitSections(boolean[] land, boolean[] openSea,
                                                   int[] component, int size, double blockStep) {
        DoubleBuffer widths = new DoubleBuffer(Math.max(16, size));
        for (int z = 1; z < size - 1; z++) {
            scanLine(z * size, 1, size, land, openSea, component, widths, blockStep);
        }
        for (int x = 1; x < size - 1; x++) {
            scanLine(x, size, size, land, openSea, component, widths, blockStep);
        }
        double[] result = widths.toArray();
        Arrays.sort(result);
        return result;
    }

    private static void scanLine(int start, int stride, int size, boolean[] land,
                                 boolean[] openSea, int[] component, DoubleBuffer widths,
                                 double blockStep) {
        int previousLand = -1;
        int run = 0;
        for (int i = 0; i < size; i++) {
            int at = start + i * stride;
            if (land[at]) {
                int currentLand = component[at];
                if (run > 0 && previousLand >= 0 && currentLand != previousLand) {
                    double width = run * blockStep;
                    if (width <= MAX_STRAIT_BLOCKS) widths.add(width);
                }
                previousLand = currentLand;
                run = 0;
            } else if (openSea[at]) {
                run++;
            } else {
                previousLand = -1;
                run = 0;
            }
        }
    }

    private static double pct(double[] sorted, double q) {
        int at = (int) Math.round(q * (sorted.length - 1));
        return sorted[Math.max(0, Math.min(sorted.length - 1, at))];
    }

    private record ComponentSummary(int count, int edgeCount, int interiorCount, long interiorCells,
                                    int largestCells, int largestInteriorCells) { }

    private static final class DoubleBuffer {
        private double[] values;
        private int size;

        private DoubleBuffer(int initialCapacity) {
            values = new double[initialCapacity];
        }

        private void add(double value) {
            if (size == values.length) values = Arrays.copyOf(values, values.length * 2);
            values[size++] = value;
        }

        private double[] toArray() {
            return Arrays.copyOf(values, size);
        }
    }
}
