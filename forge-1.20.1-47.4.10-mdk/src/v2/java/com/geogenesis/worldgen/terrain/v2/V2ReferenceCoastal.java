package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The reference's coastal clean-up steps, reproduced in Java.
 *
 * <p>Source: <code>参考/sources/planet-simulation/planet.js.txt:380-440</code>. These run on the
 * full-resolution grid and are the difference between "noise with a coastline" and the reference's
 * clean archipelagos: speck removal, small enclosed seas filled to a shallow basin, and a near-shore
 * shelf so the zero contour never steps along a land cell's edge.</p>
 */
public final class V2ReferenceCoastal {
    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DY = {0, 0, 1, -1};

    private V2ReferenceCoastal() {
    }

    /** Drops land components smaller than {@code minKeep} cells (reference: 9 / 4 / 1 by coast). */
    public static void removeSpecks(float[] elev, int width, int height, int minKeep) {
        if (minKeep <= 1) return;
        int n = width * height;
        byte[] labelled = new byte[n];
        int[] stack = new int[n];
        for (int start = 0; start < n; start++) {
            if (elev[start] <= 0 || labelled[start] != 0) continue;
            int size = 0;
            boolean touchesBorder = false;
            stack[size++] = start;
            labelled[start] = 1;
            for (int head = 0; head < size; head++) {
                int cell = stack[head];
                int y = cell / width;
                int x = cell % width;
                if (x == 0 || x == width - 1 || y == 0 || y == height - 1) touchesBorder = true;
                for (int k = 0; k < 4; k++) {
                    int ny = y + DY[k];
                    if (ny < 0 || ny >= height) continue;
                    int nx = floorMod(x + DX[k], width);
                    int j = ny * width + nx;
                    if (elev[j] > 0 && labelled[j] == 0) {
                        labelled[j] = 1;
                        stack[size++] = j;
                    }
                }
            }
            // A component cut by the tile border continues in the neighbour tile; do not
            // delete it (that would carve a rectangular hole at the seam).
            if (size < minKeep && !touchesBorder) {
                for (int k = 0; k < size; k++) elev[stack[k]] = -15.0f;
            }
        }
    }

    /**
     * Fills small enclosed seas: smooth the water surface from its shores inward and leave a
     * shallow central basin (reference behaviour), keeping only seas at least 0.12% of the map.
     *
     * <h2>★ 2026-12-03 修「矩形纯色块」：tile 不是环面，X 不得环绕</h2>
     *
     * <p><b>症状</b>：接入连续大陆后，预览出现规整的<b>纯色矩形</b>（实测 9600 px 单一颜色
     * 118,165,88 = 344.4 m）。矩形即"被陆地围起来的一片水域"的包围圈。</p>
     *
     * <p><b>机理</b>：旧实现用 {@code floorMod(x + DX[k], width)} 做 X 环绕，把 tile 当成
     * <b>环面</b>。但这是无限世界的一个 tile —— 左右边界外是<b>别的坐标</b>，不是自己。
     * 环绕会在左右两侧"缝"出一个虚假的水体连通，使本该算"跨 tile 的开放水域"被误判为
     * <b>封闭水域</b>并整片填成同一个 {@code edgeMean}，于是渲染成纯色矩形。</p>
     *
     * <p><b>修法</b>：X 方向与 Y 一样<b>越界即跳过</b>、并标记 {@code touchesBorder}。
     * 这样任何接触 tile 边界的水体都不会被填（它确实延伸到相邻 tile）。</p>
     */
    public static void fillInlandSeas(float[] elev, int width, int height) {
        int n = width * height;
        int[] component = new int[n];
        Arrays.fill(component, -1);
        int[] list = new int[n];
        int[] componentSize = new int[Math.max(1, n / 4)];
        boolean[] componentTouchesBorder = new boolean[Math.max(1, n / 4)];
        int componentCount = 0;

        for (int start = 0; start < n; start++) {
            if (elev[start] > 0 || component[start] >= 0) continue;
            int size = 0;
            boolean touchesBorder = false;
            list[size++] = start;
            component[start] = componentCount;
            for (int head = 0; head < size; head++) {
                int cell = list[head];
                int y = cell / width;
                int x = cell % width;
                if (x == 0 || x == width - 1 || y == 0 || y == height - 1) touchesBorder = true;
                for (int k = 0; k < 4; k++) {
                    int ny = y + DY[k];
                    if (ny < 0 || ny >= height) continue;
                    // ★ tile 不是环面：X 越界即视为"跨出本 tile"，不环绕、不连通。
                    int nx = x + DX[k];
                    if (nx < 0 || nx >= width) {
                        touchesBorder = true;
                        continue;
                    }
                    int j = ny * width + nx;
                    if (elev[j] <= 0 && component[j] < 0) {
                        component[j] = componentCount;
                        list[size++] = j;
                    }
                }
            }
            componentSize[componentCount] = size;
            componentTouchesBorder[componentCount] = touchesBorder;
            componentCount++;
        }
        if (componentCount == 0) return;

        int main = 0;
        for (int k = 1; k < componentCount; k++) {
            if (componentSize[k] > componentSize[main]) main = k;
        }
        int inlandSeaMin = (int) Math.round(n * 0.0012);

        // Collect each non-main, small component and fill it. A component cut by the tile
        // border is not an enclosed sea — it continues into the neighbour tile, so filling it
        // would paint a rectangular land patch at the seam.
        for (int c = 0; c < componentCount; c++) {
            if (c == main || componentTouchesBorder[c] || componentSize[c] >= inlandSeaMin) continue;
            fillOneSea(elev, width, height, c, component);
        }
    }

    private static void fillOneSea(float[] elev, int width, int height, int target, int[] component) {
        int n = width * height;
        int[] cells = new int[n];
        int size = 0;
        for (int i = 0; i < n; i++) {
            if (component[i] == target) cells[size++] = i;
        }
        if (size == 0) return;

        boolean[] inside = new boolean[n];
        for (int k = 0; k < size; k++) inside[cells[k]] = true;

        double[] value = new double[size];
        // Shore average seeds every cell; then relax to a smooth surface.
        double edgeMean = 0.0;
        int edgeCount = 0;
        for (int k = 0; k < size; k++) {
            int cell = cells[k];
            int y = cell / width;
            int x = cell % width;
            for (int d = 0; d < 4; d++) {
                int ny = y + DY[d];
                if (ny < 0 || ny >= height) continue;
                int j = ny * width + floorMod(x + DX[d], width);
                if (!inside[j]) {
                    edgeMean += elev[j];
                    edgeCount++;
                }
            }
        }
        edgeMean = edgeCount > 0 ? edgeMean / edgeCount : 5.0;
        Arrays.fill(value, edgeMean);

        for (int iteration = 0; iteration < 120; iteration++) {
            for (int k = 0; k < size; k++) {
                int cell = cells[k];
                int y = cell / width;
                int x = cell % width;
                double sum = 0.0;
                for (int d = 0; d < 4; d++) {
                    int ny = y + DY[d];
                    if (ny < 0 || ny >= height) {
                        sum += value[k];
                        continue;
                    }
                    int j = ny * width + floorMod(x + DX[d], width);
                    if (inside[j]) {
                        sum += value[indexOf(cells, size, j)];
                    } else {
                        sum += elev[j];
                    }
                }
                value[k] = sum / 4.0;
            }
        }

        // Distance to shore → shallow central basin (about 25 m at the centre).
        int[] depth = new int[size];
        Arrays.fill(depth, -1);
        int[] queue = new int[size];
        int head = 0;
        int tail = 0;
        for (int k = 0; k < size; k++) {
            int cell = cells[k];
            int y = cell / width;
            int x = cell % width;
            for (int d = 0; d < 4; d++) {
                int ny = y + DY[d];
                if (ny < 0 || ny >= height) continue;
                int j = ny * width + floorMod(x + DX[d], width);
                if (!inside[j]) {
                    depth[k] = 1;
                    queue[tail++] = k;
                    break;
                }
            }
        }
        while (head < tail) {
            int k = queue[head++];
            int cell = cells[k];
            int y = cell / width;
            int x = cell % width;
            for (int d = 0; d < 4; d++) {
                int ny = y + DY[d];
                if (ny < 0 || ny >= height) continue;
                int j = ny * width + floorMod(x + DX[d], width);
                if (!inside[j]) continue;
                int m = indexOf(cells, size, j);
                if (m >= 0 && depth[m] < 0) {
                    depth[m] = depth[k] + 1;
                    queue[tail++] = m;
                }
            }
        }
        int maxDepth = 1;
        for (int k = 0; k < size; k++) maxDepth = Math.max(maxDepth, depth[k]);

        for (int k = 0; k < size; k++) {
            double fraction = Math.max(0, depth[k]) / (double) maxDepth;
            elev[cells[k]] = (float) Math.max(2.0, value[k] - 25.0 * Math.sqrt(fraction));
        }
    }

    private static int indexOf(int[] cells, int size, int value) {
        // Cells are stored in index order, so a scan is acceptable for the small components here.
        for (int k = 0; k < size; k++) {
            if (cells[k] == value) return k;
        }
        return -1;
    }

    /**
     * Coastal landforms by origin: headlands and bays from alternating rock resistance, fjords where
     * glacial valleys cut below sea level at high latitudes, and drowned river valleys (rias) at
     * mid latitudes. Reference: <code>planet.js.txt:390-430</code>.
     */
    public static void carveCoastalLandforms(float[] elev, int width, int height,
                                             int coast, long seed) {
        final double degToRad = Math.PI / 180.0;
        double[] cosLat = new double[height];
        double[] sinLat = new double[height];
        for (int y = 0; y < height; y++) {
            double lat = (90.0 - (y + 0.5) / height * 180.0) * degToRad;
            cosLat[y] = Math.cos(lat);
            sinLat[y] = Math.sin(lat);
        }
        double[] cosLon = new double[width];
        double[] sinLon = new double[width];
        for (int x = 0; x < width; x++) {
            double lon = ((x + 0.5) / width * 360.0 - 180.0) * degToRad;
            cosLon[x] = Math.cos(lon);
            sinLon[x] = Math.sin(lon);
        }

        V2ReferencePlanet.Simplex3 noiseA = new V2ReferencePlanet.Simplex3(seed + 7001);
        V2ReferencePlanet.Simplex3 noiseB = new V2ReferencePlanet.Simplex3(seed + 7002);
        V2ReferencePlanet.Mulberry32 random = new V2ReferencePlanet.Mulberry32(seed + 7003);
        int coastIndex = Math.min(2, Math.max(0, coast));
        double coastMultiplier = new double[]{0.55, 1.0, 1.8}[coastIndex];

        byte[] distanceToSea = bfs(elev, width, height, true, 30);
        byte[] distanceToLand = bfs(elev, width, height, false, 8);

        // 1) Headlands and bays: alternating soft/hard rock along the shore; near-shore only.
        double amplitude = new double[]{16, 30, 48}[coastIndex];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int dl = distanceToSea[i];
                int ds = distanceToLand[i];
                boolean land = elev[i] > 0;
                if (!(land ? dl <= 4 : ds <= 3)) continue;
                double d = land ? dl : ds;
                double n = spherical(noiseA, x, y, 0.06, 0.0, width, height,
                        cosLat, sinLat, cosLon, sinLon) * 0.55
                        + spherical(noiseA, x, y, 0.17, 40.0, width, height,
                        cosLat, sinLat, cosLon, sinLon) * 0.3
                        + spherical(noiseB, x, y, 0.45, 0.0, width, height,
                        cosLat, sinLat, cosLon, sinLon) * 0.15;
                elev[i] += (float) (amplitude * n * (1.0 - d / 5.0));
            }
        }
        distanceToSea = bfs(elev, width, height, true, 30);

        // 2) Fjords (high latitude, mountainous) and 3) rias (mid latitude, hilly).
        List<Integer> carved = new ArrayList<>();
        for (int y = 2; y < height - 2; y++) {
            double absoluteLatitude = Math.abs(90.0 - (y + 0.5) / height * 180.0);
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int d = distanceToSea[i];
                if (elev[i] <= 0) continue;
                if (absoluteLatitude > 48.0 && absoluteLatitude < 78.0
                        && d >= 8 && d <= 22 && elev[i] > 450.0) {
                    if (random.next() > 0.012 * coastMultiplier
                            || !spaced(carved, i, 5.0, width)) {
                        continue;
                    }
                    int[] path = descend(elev, width, height, i, 60);
                    if (path != null && path.length > 6) {
                        carve(elev, width, height, path, 26, 320.0, 25.0, 1.6, 0.7, carved);
                    }
                } else if (absoluteLatitude > 18.0 && absoluteLatitude < 52.0
                        && d >= 4 && d <= 10 && elev[i] > 110.0 && elev[i] < 1300.0) {
                    if (random.next() > 0.006 * coastMultiplier
                            || !spaced(carved, i, 4.0, width)) {
                        continue;
                    }
                    int[] path = descend(elev, width, height, i, 30);
                    if (path != null && path.length > 4) {
                        carve(elev, width, height, path, 9, 70.0, 6.0, 2.2, 0.8, carved);
                    }
                }
            }
        }
    }

    /** Breadth-first distance to the sea (fromSea) or to land (!fromSea), up to maxD cells. */
    private static byte[] bfs(float[] elev, int width, int height, boolean fromSea, int maxDepth) {
        int n = width * height;
        byte[] distance = new byte[n];
        Arrays.fill(distance, (byte) 255);
        int[] queue = new int[n];
        int head = 0;
        int tail = 0;
        for (int i = 0; i < n; i++) {
            boolean source = fromSea ? elev[i] <= 0 : elev[i] > 0;
            if (source) {
                distance[i] = 0;
                queue[tail++] = i;
            }
        }
        while (head < tail) {
            int i = queue[head++];
            if (distance[i] >= maxDepth) continue;
            int y = i / width;
            int x = i % width;
            for (int k = 0; k < 4; k++) {
                int ny = y + DY[k];
                if (ny < 0 || ny >= height) continue;
                int j = ny * width + floorMod(x + DX[k], width);
                if (distance[j] != 255) continue;
                boolean passes = fromSea ? elev[j] > 0 : elev[j] <= 0;
                if (passes) {
                    distance[j] = (byte) (distance[i] + 1);
                    queue[tail++] = j;
                }
            }
        }
        return distance;
    }

    /** Spherical 3D noise sample at a grid cell, so longitude is seamless. */
    private static double spherical(V2ReferencePlanet.Simplex3 noise, int x, int y, double frequency,
                                    double offset, int width, int height,
                                    double[] cosLat, double[] sinLat,
                                    double[] cosLon, double[] sinLon) {
        int yy = Math.max(0, Math.min(height - 1, y));
        int xx = floorMod(x, width);
        double c = cosLat[yy];
        double scale = frequency * (width / (2.0 * Math.PI));
        return noise.noise(c * cosLon[xx] * scale + offset, c * sinLon[xx] * scale,
                sinLat[yy] * scale);
    }

    /** Steepest-descent path to the sea, or null if it does not reach it within maxLen. */
    private static int[] descend(float[] elev, int width, int height, int start, int maxLen) {
        int[] path = new int[maxLen + 1];
        int length = 1;
        path[0] = start;
        int current = start;
        for (int step = 0; step < maxLen; step++) {
            int y = current / width;
            int x = current % width;
            double bestValue = elev[current];
            int best = -1;
            for (int dy = -1; dy <= 1; dy++) {
                int yy = y + dy;
                if (yy < 0 || yy >= height) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int j = yy * width + floorMod(x + dx, width);
                    if (elev[j] < bestValue) {
                        bestValue = elev[j];
                        best = j;
                    }
                }
            }
            if (best < 0) return null;
            path[length++] = best;
            current = best;
            if (elev[current] <= 0) {
                int[] result = new int[length];
                System.arraycopy(path, 0, result, 0, length);
                return result;
            }
        }
        return null;
    }

    /** Cuts a wedge-shaped bay along a path: wide at the mouth, narrowing and shoaling inland. */
    private static void carve(float[] elev, int width, int height, int[] path, int inland,
                              double deep, double shallow, double mouthRadius, double headRadius,
                              List<Integer> carved) {
        int n = Math.min(path.length - 1, inland);
        for (int k = 0; k < n; k++) {
            int cell = path[path.length - 2 - k];
            double fraction = k / (double) Math.max(1, n - 1);
            double radius = mouthRadius * (1.0 - fraction) + headRadius * fraction;
            int cy = cell / width;
            int cx = cell % width;
            int r = (int) Math.ceil(radius);
            for (int dy = -r; dy <= r; dy++) {
                int yy = cy + dy;
                if (yy < 0 || yy >= height) continue;
                for (int dx = -r; dx <= r; dx++) {
                    double d = Math.hypot(dx, dy);
                    if (d > radius) continue;
                    int j = yy * width + floorMod(cx + dx, width);
                    double target = -(shallow + (deep - shallow) * (1.0 - fraction))
                            * (1.0 - 0.75 * (d / radius) * (d / radius));
                    if (target < elev[j]) elev[j] = (float) target;
                }
            }
        }
        carved.add(path[path.length - 1]);
    }

    /** True when the candidate is at least {@code radius} cells from every already-carved mouth. */
    private static boolean spaced(List<Integer> carved, int candidate, double radius, int width) {
        int cy = candidate / width;
        int cx = candidate % width;
        for (int other : carved) {
            int oy = other / width;
            int ox = other % width;
            int dx = Math.abs(ox - cx);
            dx = Math.min(dx, width - dx);
            if (Math.hypot(dx, oy - cy) < radius) return false;
        }
        return true;
    }

    /**
     * Near-shore shelf: a sea cell touching land takes the mean height of its land neighbours (capped
     * at 60 m), and the next ring at 120 m. Keeps the zero contour between cells.
     */
    public static void applyNearShoreShelf(float[] elev, int width, int height) {
        int n = width * height;
        byte[] ring = new byte[n];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                if (elev[i] > 0) continue;
                double sum = 0.0;
                int count = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= height) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        double v = elev[yy * width + floorMod(x + dx, width)];
                        if (v > 0) {
                            sum += v;
                            count++;
                        }
                    }
                }
                if (count > 0) {
                    ring[i] = 1;
                    double cap = Math.max(2.0, Math.min(60.0, sum / count));
                    elev[i] = (float) -Math.min(-elev[i], cap);
                }
            }
        }
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                if (elev[i] > 0 || ring[i] != 0) continue;
                boolean near = false;
                for (int dy = -1; dy <= 1 && !near; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= height) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (ring[yy * width + floorMod(x + dx, width)] != 0) {
                            near = true;
                            break;
                        }
                    }
                }
                if (near) {
                    elev[i] = (float) -Math.min(-elev[i], 120.0);
                }
            }
        }
    }

    private static int floorMod(int value, int modulus) {
        int r = value % modulus;
        return r < 0 ? r + modulus : r;
    }
}
