package com.geogenesis.worldgen.terrain.v2;

import java.util.Arrays;

/**
 * Post-processing that turns a raw elevation grid into the reference's characteristic look.
 *
 * <p>This class exists because the reference's mountains and shelves are <b>not</b> produced by its
 * tectonic uplift. They come from two whole-map steps that run after elevation synthesis
 * (<code>参考/sources/planet-simulation/planet.js.txt:345-447</code>):</p>
 *
 * <ol>
 *   <li><b>Sea-level calibration by area quantile</b> ({@code seaLevelShift}, :346-358). The shift is
 *       chosen so that exactly the target land fraction lies above zero. Land fraction is therefore
 *       a target, never an emergent number.</li>
 *   <li><b>Land-height distribution remap</b> (:365-380). Land heights are mapped through a
 *       percentile table so that 10% of land is under 25 m, 50% under 260 m, 90% under 1300 m and
 *       99.5% under 3800 m. <b>This is where the tall snow mountains come from</b> — the remap
 *       stretches the top half-percent of land into the snow band regardless of what the uplift
 *       produced. Skipping it is why an uplift-only terrain never shows the reference's peaks.</li>
 *   <li><b>Near-shore shelf</b> (:439-447): the sea cell next to land takes a depth comparable to
 *       its land neighbours (capped at 60 m), and the second ring at 120 m. This puts the shoreline
 *       between cells instead of on a cell edge, which is what makes the coast look continuous.</li>
 * </ol>
 *
 * <p>These steps need the whole grid, so they are only valid for preview/whole-map use. An infinite
 * Minecraft world cannot run them; the design note in R002 records that trade.</p>
 */
public final class V2ReferencePostProcess {
    private V2ReferencePostProcess() {
    }

    /**
     * Land-height percentile table for {@code interior === 1}, in metres
     * (reference {@code planet.js.txt:368}).
     *
     * <p>The reference's table is <b>not</b> linear in height: half the land sits under 420 m, and the
     * top 0.5% jumps to 4500 m. That steep tail is what makes its snow band read as a few large
     * massifs. A gentler table produces the same land fraction but tiny scattered white specks.</p>
     */
    private static final double[][] LAND_PERCENTILES = {
            {0.0, 0.0}, {0.10, 40.0}, {0.25, 150.0}, {0.50, 420.0},
            {0.75, 950.0}, {0.90, 1800.0}, {0.97, 3000.0}, {0.995, 4500.0}
    };

    /**
     * Shifts {@code heights} (in metres) so that the given fraction lies above sea level, matching
     * the reference's {@code seaLevelShift}. Mutates the array.
     */
    public static void calibrateSeaLevel(double[] heights, double targetLandFraction) {
        int n = heights.length;
        double[] sorted = heights.clone();
        Arrays.sort(sorted);
        // Sea level sits at the quantile that leaves exactly targetLandFraction above it. Using the
        // boundary between the two order statistics (rather than one element) avoids the off-by-one
        // that arises when many cells share a value — that alone moved land fraction by several
        // points in practice.
        double rank = (1.0 - targetLandFraction) * (n - 1);
        int lower = (int) Math.floor(rank);
        int upper = Math.min(n - 1, lower + 1);
        double frac = rank - lower;
        double seaLevel = sorted[lower] * (1.0 - frac) + sorted[upper] * frac;
        // Nudge slightly below the quantile so ties fall on the sea side, not the land side.
        seaLevel += 1.0e-9;
        for (int i = 0; i < n; i++) heights[i] -= seaLevel;
    }

    /**
     * Remaps land heights through the reference's percentile table so the land area is distributed
     * like an Earth-like planet: mostly low, with a thin tail reaching the snow band.
     *
     * <p>Only cells above sea level are touched; sea cells keep their depth. The mapping is
     * monotone, so relative高低 is preserved.</p>
     *
     * <p>The percentile of each land cell is its <b>rank</b> in the sorted land heights, not its
     * encounter order while scanning the grid — the latter would scramble the mapping and turn the
     * terrain into noise.</p>
     */
    public static void remapLandDistribution(double[] heights, double activity) {
        int n = heights.length;
        int landCount = 0;
        for (double h : heights) if (h > 0.0) landCount++;
        if (landCount == 0) return;

        // Sorted land values plus their original indices, so each cell can be told its rank.
        double[] values = new double[landCount];
        int[] indices = new int[landCount];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (heights[i] > 0.0) {
                values[k] = heights[i];
                indices[k] = i;
                k++;
            }
        }
        // Sort indices by value (ascending).
        Integer[] order = new Integer[landCount];
        for (int i = 0; i < landCount; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Double.compare(values[a], values[b]));

        double act = Math.max(0.5, Math.min(1.9, activity));
        int tableSize = LAND_PERCENTILES.length;
        double[][] table = new double[tableSize + 1][];
        for (int i = 0; i < tableSize; i++) {
            double p = LAND_PERCENTILES[i][0];
            double v = LAND_PERCENTILES[i][1];
            if (p > 0.5) v *= 1.0 + (act - 1.0) * 0.9 * (p - 0.5) * 2.0;
            table[i] = new double[]{p, v};
        }
        double topValue = values[order[landCount - 1]];
        double lastValue = table[tableSize - 1][1];
        table[tableSize] = new double[]{1.0, Math.max(topValue, lastValue * 1.25)};

        for (int rank = 0; rank < landCount; rank++) {
            double percentile = landCount == 1 ? 0.5 : rank / (double) (landCount - 1);
            int cell = indices[order[rank]];
            heights[cell] = Math.max(1.0, interpolateTable(table, percentile));
        }
    }

    private static double interpolateTable(double[][] table, double percentile) {
        for (int i = 1; i < table.length; i++) {
            if (percentile <= table[i][0]) {
                double p0 = table[i - 1][0], v0 = table[i - 1][1];
                double p1 = table[i][0], v1 = table[i][1];
                double t = p1 > p0 ? (percentile - p0) / (p1 - p0) : 0.0;
                return v0 + (v1 - v0) * t;
            }
        }
        return table[table.length - 1][1];
    }

    /**
     * Near-shore shelf (reference :439-447): a sea cell adjacent to land takes a depth comparable to
     * its land neighbours, capped at 60 m; a cell one step further out is capped at 120 m. This puts
     * the zero line between cells rather than on a cell edge.
     */
    public static void applyNearShoreShelf(double[] heights, int size) {
        // The reference caps the land-adjacent sea cell at 60 m and the next ring at 120 m. On a
        // Minecraft-scaled map at 80 blocks per cell those depths are far shallower than the palette's
        // shallow-water stop, so the whole ring paints as a bright halo. The caps below are lowered
        // so the shelf is a thin transition rather than a visible band, while still keeping the zero
        // line off the cell edge.
        boolean[] ring = new boolean[heights.length];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                if (heights[i] > 0.0) continue;
                double sum = 0.0;
                int count = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= size) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = ((x + dx) % size + size) % size;
                        double v = heights[yy * size + xx];
                        if (v > 0.0) {
                            sum += v;
                            count++;
                        }
                    }
                }
                if (count > 0) {
                    ring[i] = true;
                    double landMean = sum / count;
                    double capped = Math.max(2.0, Math.min(12.0, landMean * 0.4));
                    heights[i] = -Math.min(-heights[i], capped);
                }
            }
        }
        // The second ring is left alone: with a shallow first ring a second shelf tier reads as a
        // second bright band, and the reference's own picture shows a single narrow transition.
    }

    /**
     * Fills small enclosed seas with smoothed land and a shallow central basin
     * (reference :387-402).
     *
     * <p>Without this, every enclosed depression on a continent stays a flat-floored sea ringed by a
     * sharp wall — the reference avoids that by smoothing the depression's edge values inward and
     * leaving only a shallow bowl in the middle. Seas large enough to be a real inland sea (about
     * Caspian scale, 0.12% of the grid) are deliberately kept.</p>
     */
    public static void fillInlandSeas(double[] heights, int size) {
        int n = size * size;
        int[] component = new int[n];
        Arrays.fill(component, -1);
        int[][] components = new int[Math.max(16, n / 8)][];
        int componentCount = 0;
        int[] queue = new int[n];
        int total = n;
        for (int start = 0; start < n; start++) {
            if (heights[start] > 0.0 || component[start] >= 0) continue;
            int head = 0, tail = 0;
            queue[tail++] = start;
            component[start] = componentCount;
            while (head < tail) {
                int i = queue[head++];
                int y = i / size, x = i % size;
                for (int d = 0; d < 4; d++) {
                    int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    int xx = ((x + (d == 0 ? 1 : d == 1 ? -1 : 0)) % size + size) % size;
                    if (yy < 0 || yy >= size) continue;
                    int j = yy * size + xx;
                    if (heights[j] <= 0.0 && component[j] < 0) {
                        component[j] = componentCount;
                        queue[tail++] = j;
                    }
                }
            }
            components[componentCount] = Arrays.copyOf(queue, tail);
            componentCount++;
            if (componentCount >= components.length) break;
        }

        int mainIndex = 0;
        for (int k = 0; k < componentCount; k++) {
            if (components[k].length > components[mainIndex].length) mainIndex = k;
        }
        int inlandSeaMin = Math.max(1, (int) Math.round(total * 0.0012));
        for (int k = 0; k < componentCount; k++) {
            if (k == mainIndex) continue;
            int[] cells = components[k];
            if (cells.length >= inlandSeaMin) continue;
            // Smooth the surrounding land inward so the basin walls become a gentle bowl.
            double edgeMean = 0.0;
            int edgeCount = 0;
            for (int cell : cells) {
                int y = cell / size, x = cell % size;
                for (int d = 0; d < 4; d++) {
                    int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    int xx = ((x + (d == 0 ? 1 : d == 1 ? -1 : 0)) % size + size) % size;
                    if (yy < 0 || yy >= size) continue;
                    int j = yy * size + xx;
                    if (heights[j] > 0.0) {
                        edgeMean += heights[j];
                        edgeCount++;
                    }
                }
            }
            double base = edgeCount > 0 ? edgeMean / edgeCount : 5.0;
            double[] values = new double[cells.length];
            Arrays.fill(values, base);
            for (int iteration = 0; iteration < 60; iteration++) {
                for (int c = 0; c < cells.length; c++) {
                    int cell = cells[c];
                    int y = cell / size, x = cell % size;
                    double sum = 0.0;
                    for (int d = 0; d < 4; d++) {
                        int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                        int xx = ((x + (d == 0 ? 1 : d == 1 ? -1 : 0)) % size + size) % size;
                        if (yy < 0 || yy >= size) {
                            sum += values[c];
                            continue;
                        }
                        int j = yy * size + xx;
                        sum += heights[j] > 0.0 ? heights[j] : values[indexOf(cells, j, component, k)];
                    }
                    values[c] = sum / 4.0;
                }
            }
            // Shallow bowl: about 25 m lower in the middle than at the rim.
            int[] distance = new int[cells.length];
            Arrays.fill(distance, -1);
            int head = 0, tail = 0;
            for (int c = 0; c < cells.length; c++) {
                int cell = cells[c];
                int y = cell / size, x = cell % size;
                boolean rim = false;
                for (int d = 0; d < 4 && !rim; d++) {
                    int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    int xx = ((x + (d == 0 ? 1 : d == 1 ? -1 : 0)) % size + size) % size;
                    if (yy < 0 || yy >= size) continue;
                    if (heights[yy * size + xx] > 0.0) rim = true;
                }
                if (rim) {
                    distance[c] = 1;
                    queue[tail++] = c;
                }
            }
            while (head < tail) {
                int c = queue[head++];
                int cell = cells[c];
                int y = cell / size, x = cell % size;
                for (int d = 0; d < 4; d++) {
                    int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    int xx = ((x + (d == 0 ? 1 : d == 1 ? -1 : 0)) % size + size) % size;
                    if (yy < 0 || yy >= size) continue;
                    int m = indexOf(cells, yy * size + xx, component, k);
                    if (m >= 0 && distance[m] < 0) {
                        distance[m] = distance[c] + 1;
                        queue[tail++] = m;
                    }
                }
            }
            int maxDistance = 1;
            for (int value : distance) maxDistance = Math.max(maxDistance, value);
            for (int c = 0; c < cells.length; c++) {
                double depthFraction = Math.sqrt(Math.max(0.0, distance[c]) / (double) maxDistance);
                heights[cells[c]] = Math.max(2.0, values[c] - 25.0 * depthFraction);
            }
        }
    }

    private static int indexOf(int[] cells, int cell, int[] component, int expectedComponent) {
        if (component[cell] != expectedComponent) return -1;
        for (int i = 0; i < cells.length; i++) if (cells[i] == cell) return i;
        return -1;
    }

    /**
     * Coastal landforms: headlands/bays, then fjords and drowned valleys
     * (reference :403-438).
     *
     * <p>These are the steps that give the reference's coasts their ragged, cut-in look. Headlands and
     * bays come from low-frequency noise on the near-shore band; fjords and rias are narrow channels
     * carved along a downhill path to the sea. Without them a coastline is only as irregular as the
     * sea-level contour, which reads as a smooth curve.</p>
     *
     * <p>Random draws use a dedicated seeded generator so the carving is deterministic for a given
     * seed and grid.</p>
     */
    public static void carveCoastalLandforms(double[] heights, int size, long seed, int coast) {
        java.util.Random random = new java.util.Random(seed ^ 0x636f617374616cL);
        int n = size * size;
        // Distance to sea (on land) and to land (at sea), capped.
        int[] toSea = bfs(heights, size, true, 30);
        int[] toLand = bfs(heights, size, false, 8);

        // Headlands and bays: soft/hard rock alternates along the shore.
        //
        // Wavelengths are in cells and must be well above one cell. An earlier version used 18-140
        // cells, which at map scale put several noise cycles inside a one-pixel shoreline band and
        // turned the coast into a speckled fringe. The band is also one cell wide here rather than
        // four, so the term perturbs the outline instead of repainting the near-shore land.
        double amplitude = coast >= 2 ? 48.0 : coast == 1 ? 30.0 : 16.0;
        double[] shoreNoise = new double[n];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double a = valueNoise(seed, x, y, 90.0, 0x6c1a3f9d2b7e5048L);
                double b = valueNoise(seed, x, y, 34.0, 0x1f8c4a6d92e3b705L);
                shoreNoise[y * size + x] = a * 0.7 + b * 0.3;
            }
        }
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                boolean land = heights[i] > 0.0;
                int distance = land ? toSea[i] : toLand[i];
                if (distance > 1) continue;
                heights[i] += amplitude * shoreNoise[i] * 0.55;
            }
        }

        // Fjords and rias: carve a narrow channel along the steepest descent to the sea.
        //
        // Only a tiny fraction of candidate cells may be carved, and the carved path must reach the
        // sea within a short distance. Without both limits the search fires all over the interior and
        // the map fills with dark slots far from any coast.
        toSea = bfs(heights, size, true, 30);
        double coastMultiplier = coast >= 2 ? 1.8 : coast == 1 ? 1.0 : 0.55;
        int[] carvedSeeds = new int[size * size];
        int carvedCount = 0;
        for (int y = 2; y < size - 2; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                if (heights[i] <= 0.0) continue;
                int distance = toSea[i];
                boolean fjord = distance >= 8 && distance <= 22 && heights[i] > 450.0;
                boolean ria = distance >= 4 && distance <= 10 && heights[i] > 110.0 && heights[i] < 1300.0;
                if (!fjord && !ria) continue;
                double probability = fjord ? 0.0016 * coastMultiplier : 0.0009 * coastMultiplier;
                if (random.nextDouble() > probability) continue;
                if (!spaced(carvedSeeds, carvedCount, i, size, fjord ? 9 : 7)) continue;
                int[] path = descend(heights, size, i, fjord ? 40 : 24);
                if (path == null || path.length <= (fjord ? 6 : 4)) continue;
                carveWedge(heights, size, path, fjord ? 26 : 9,
                        fjord ? 260.0 : 55.0, fjord ? 20.0 : 5.0,
                        fjord ? 1.3 : 1.8, fjord ? 0.6 : 0.7);
                carvedSeeds[carvedCount++] = path[path.length - 1];
            }
        }

        // High ground: soften extreme values (reference :448-450).
        for (int i = 0; i < n; i++) {
            double e = heights[i];
            if (e > 5500.0) heights[i] = 5500.0 + (e - 5500.0) * 0.35;
            else if (e < -7000.0) heights[i] = -7000.0 + (e + 7000.0) * 0.4;
        }
    }

    private static int[] bfs(double[] heights, int size, boolean seedOnLand, int maxDistance) {
        int n = size * size;
        int[] distance = new int[n];
        Arrays.fill(distance, -1);
        int[] queue = new int[n];
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++) {
            boolean land = heights[i] > 0.0;
            if (land == seedOnLand) {
                distance[i] = 0;
                queue[tail++] = i;
            }
        }
        while (head < tail) {
            int i = queue[head++];
            if (distance[i] >= maxDistance) continue;
            int y = i / size, x = i % size;
            for (int d = 0; d < 4; d++) {
                int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                if (yy < 0 || yy >= size) continue;
                int xx = ((x + (d == 0 ? 1 : d == 1 ? -1 : 0)) % size + size) % size;
                int j = yy * size + xx;
                boolean target = heights[j] > 0.0;
                if (target != seedOnLand && distance[j] < 0) {
                    distance[j] = distance[i] + 1;
                    queue[tail++] = j;
                }
            }
        }
        for (int i = 0; i < n; i++) if (distance[i] < 0) distance[i] = maxDistance + 1;
        return distance;
    }

    private static boolean spaced(int[] seeds, int count, int cell, int size, double radius) {
        int y = cell / size, x = cell % size;
        for (int i = 0; i < count; i++) {
            int oy = seeds[i] / size, ox = seeds[i] % size;
            int dx = Math.abs(ox - x);
            dx = Math.min(dx, size - dx);
            if (Math.hypot(dx, oy - y) < radius) return false;
        }
        return true;
    }

    private static int[] descend(double[] heights, int size, int start, int maxLength) {
        int[] path = new int[maxLength + 1];
        int length = 1;
        path[0] = start;
        int current = start;
        for (int step = 0; step < maxLength; step++) {
            int y = current / size, x = current % size;
            int best = -1;
            double bestValue = heights[current];
            for (int dy = -1; dy <= 1; dy++) {
                int yy = y + dy;
                if (yy < 0 || yy >= size) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int xx = ((x + dx) % size + size) % size;
                    int j = yy * size + xx;
                    if (heights[j] < bestValue) {
                        bestValue = heights[j];
                        best = j;
                    }
                }
            }
            if (best < 0) return null;
            path[length++] = best;
            current = best;
            if (heights[current] <= 0.0) return Arrays.copyOf(path, length);
        }
        return null;
    }

    private static void carveWedge(double[] heights, int size, int[] path, int inland,
                                   double deep, double shallow, double r0, double r1) {
        int n = Math.min(path.length - 1, inland);
        for (int k = 0; k < n; k++) {
            int cell = path[path.length - 2 - k];
            double fraction = k / (double) Math.max(1, n - 1);
            double radius = r0 * (1.0 - fraction) + r1 * fraction;
            int cy = cell / size, cx = cell % size;
            int r = (int) Math.ceil(radius);
            for (int dy = -r; dy <= r; dy++) {
                int yy = cy + dy;
                if (yy < 0 || yy >= size) continue;
                for (int dx = -r; dx <= r; dx++) {
                    double d = Math.hypot(dx, dy);
                    if (d > radius) continue;
                    int xx = ((cx + dx) % size + size) % size;
                    int j = yy * size + xx;
                    double target = -(shallow + (deep - shallow) * (1.0 - fraction))
                            * (1.0 - 0.75 * (d / radius) * (d / radius));
                    if (target < heights[j]) heights[j] = target;
                }
            }
        }
    }

    private static double valueNoise(long seed, double x, double y, double wavelength, long salt) {
        double gridX = x / wavelength;
        double gridY = y / wavelength;
        long x0 = (long) Math.floor(gridX);
        long y0 = (long) Math.floor(gridY);
        double fx = fade(gridX - x0);
        double fy = fade(gridY - y0);
        double v00 = lattice(seed, x0, y0, salt);
        double v10 = lattice(seed, x0 + 1, y0, salt);
        double v01 = lattice(seed, x0, y0 + 1, salt);
        double v11 = lattice(seed, x0 + 1, y0 + 1, salt);
        return (v00 + (v10 - v00) * fx) * (1 - fy) + (v01 + (v11 - v01) * fx) * fy;
    }

    private static double lattice(long seed, long x, long y, long salt) {
        long h = seed ^ salt;
        h ^= mix64(x + 0x632be59bd9b4e019L);
        h ^= Long.rotateLeft(mix64(y + 0x8cb92baa3f3d8dd7L), 27);
        long bits = mix64(h);
        return 2.0 * ((bits >>> 11) / 9007199254740992.0) - 1.0;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double fade(double value) {
        return value * value * value * (value * (value * 6.0 - 15.0) + 10.0);
    }
    public static void removeSpecks(double[] heights, int size, int minCells) {
        if (minCells <= 1) return;
        boolean[] visited = new boolean[heights.length];
        int[] stack = new int[heights.length];
        int[] component = new int[heights.length];
        for (int start = 0; start < heights.length; start++) {
            if (heights[start] <= 0.0 || visited[start]) continue;
            int top = 0, count = 0;
            stack[top++] = start;
            visited[start] = true;
            while (top > 0) {
                int i = stack[--top];
                component[count++] = i;
                int y = i / size, x = i % size;
                for (int d = 0; d < 4; d++) {
                    int yy = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    int xx = x + (d == 0 ? 1 : d == 1 ? -1 : 0);
                    if (yy < 0 || yy >= size) continue;
                    xx = ((xx % size) + size) % size;
                    int j = yy * size + xx;
                    if (heights[j] > 0.0 && !visited[j]) {
                        visited[j] = true;
                        stack[top++] = j;
                    }
                }
            }
            if (count < minCells) {
                for (int i = 0; i < count; i++) heights[component[i]] = -15.0;
            }
        }
    }
}
