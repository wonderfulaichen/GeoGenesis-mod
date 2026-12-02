package com.geogenesis.worldgen.terrain.v2;

/**
 * The reference generator's hydraulic erosion, reproduced term by term.
 *
 * <p>Source: <code>参考/sources/planet-simulation/planet.js.txt:507-545</code>. A droplet walks
 * downhill with inertia, carrying sediment within a capacity set by slope and water, depositing it
 * when it slows and dropping it on the shelf when it reaches the sea. Parameters are copied, not
 * tuned: inertia 0.12, capacity 5, erosion 0.3, deposition 0.3, evaporation 0.02, gravity 4,
 * lifetime 48 steps, 5×5 brush with distance weights.</p>
 */
public final class V2ReferenceErosion {
    private V2ReferenceErosion() {
    }

    /** @param count number of droplets; the reference uses {@code 0.17 × cells}, capped at 560 000 */
    public static void erode(float[] elevation, int width, int height, int count,
                             V2ReferencePlanet.Mulberry32 random) {
        erode(elevation, width, height, count, random, 0, height);
    }

    /**
     * @param coreY0 start of the core region in Y (default 0); brush writes are confined to [coreY0, coreY1)
     * @param coreY1 end of the core region in Y (default height)
     */
    public static void erode(float[] elevation, int width, int height, int count,
                             V2ReferencePlanet.Mulberry32 random, int coreY0, int coreY1) {
        final float scale = 1.0f / 40000.0f;
        float[] field = new float[elevation.length];
        for (int i = 0; i < field.length; i++) field[i] = elevation[i] * scale;

        final int radius = 2;
        int brushCount = 0;
        int[] offsets = new int[25 * 2];
        float[] weights = new float[25];
        double weightSum = 0.0;
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                double distance = Math.hypot(dx, dy);
                if (distance < radius + 0.01) {
                    offsets[brushCount * 2] = dx;
                    offsets[brushCount * 2 + 1] = dy;
                    float weight = (float) Math.max(0.01, 1.0 - distance / (radius + 0.5));
                    weights[brushCount] = weight;
                    weightSum += weight;
                    brushCount++;
                }
            }
        }
        for (int k = 0; k < brushCount; k++) weights[k] /= (float) weightSum;

        final double inertia = 0.12;
        final double capacityFactor = 5.0;
        final double minCapacity = 0.002;
        final double erosionSpeed = 0.3;
        final double depositionSpeed = 0.3;
        final double evaporation = 0.02;
        final double gravity = 4.0;
        final int lifetime = 48;
        final double seaLimit = -2.0 * scale;

        for (int drop = 0; drop < count; drop++) {
            double px;
            double py;
            int startIndex;
            int tries = 0;
            do {
                px = random.next() * width;
                py = 2.0 + random.next() * (height - 4);
                startIndex = (int) py * width + (int) px;
                tries++;
            } while (field[startIndex] <= 0 && tries < 6);
            if (field[startIndex] <= 0) continue;

            double dx = 0.0;
            double dy = 0.0;
            double speed = 1.0;
            double water = 1.0;
            double sediment = 0.0;

            for (int step = 0; step < lifetime; step++) {
                int xi = (int) px;
                int yi = (int) py;
                double cx = px - xi;
                double cy = py - yi;
                int x1 = xi + 1 == width ? 0 : xi + 1;
                int i00 = yi * width + xi;
                int i10 = yi * width + x1;
                int i01 = i00 + width;
                int i11 = i10 + width;
                double a = field[i00];
                double b = field[i10];
                double c = field[i01];
                double e = field[i11];
                double gx = (b - a) * (1 - cy) + (e - c) * cy;
                double gy = (c - a) * (1 - cx) + (e - b) * cx;
                double ht = a * (1 - cx) * (1 - cy) + b * cx * (1 - cy)
                        + c * (1 - cx) * cy + e * cx * cy;
                dx = dx * inertia - gx * (1 - inertia);
                dy = dy * inertia - gy * (1 - inertia);
                double len = Math.hypot(dx, dy);
                if (len < 1e-12) break;
                dx /= len;
                dy /= len;
                px += dx;
                py += dy;
                if (px < 0) px += width;
                else if (px >= width) px -= width;
                if (py < 1 || py >= height - 2) break;

                int nx = (int) px;
                int ny = (int) py;
                double ncx = px - nx;
                double ncy = py - ny;
                int nx1 = nx + 1 == width ? 0 : nx + 1;
                int j00 = ny * width + nx;
                int j10 = ny * width + nx1;
                double nh = field[j00] * (1 - ncx) * (1 - ncy) + field[j10] * ncx * (1 - ncy)
                        + field[j00 + width] * (1 - ncx) * ncy
                        + field[j10 + width] * ncx * ncy;
                double dh = nh - ht;

                if (nh < 0) {
                    // Reached the sea: drop the load on the shelf, never above sea level.
                    double deposit = sediment * 0.5;
                    double[] areaWeights = {(1 - ncx) * (1 - ncy), ncx * (1 - ncy),
                            (1 - ncx) * ncy, ncx * ncy};
                    int[] cells = {j00, j10, j00 + width, j10 + width};
                    for (int k = 0; k < 4; k++) {
                        int cell = cells[k];
                        if (field[cell] < seaLimit) {
                            field[cell] = (float) Math.min(seaLimit,
                                    field[cell] + deposit * areaWeights[k]);
                        }
                    }
                    break;
                }

                double capacity = Math.max(-dh * speed * water * capacityFactor, minCapacity);
                if (sediment > capacity || dh > 0) {
                    double amount = dh > 0
                            ? Math.min(dh, sediment)
                            : (sediment - capacity) * depositionSpeed;
                    sediment -= amount;
                    field[i00] += (float) (amount * (1 - cx) * (1 - cy));
                    field[i10] += (float) (amount * cx * (1 - cy));
                    field[i01] += (float) (amount * (1 - cx) * cy);
                    field[i11] += (float) (amount * cx * cy);
                } else {
                    double amount = Math.min((capacity - sediment) * erosionSpeed, -dh);
                    for (int k = 0; k < brushCount; k++) {
                        int bx = xi + offsets[k * 2];
                        int by = yi + offsets[k * 2 + 1];
                        if (by < 0 || by >= height) continue;
                        // Confine brush writes to the core region [coreY0, coreY1) to prevent
                        // bleeding into padding, which would create phantom seas in adjacent tiles.
                        if (by < coreY0 || by >= coreY1) continue;
                        if (bx < 0) bx += width;
                        else if (bx >= width) bx -= width;
                        int cell = by * width + bx;
                        // Never dig the sea floor. The reference stops a droplet at the sea, but its
                        // 5×5 brush still touches sea cells; because heights are normalised by
                        // 1/40000 here, a tiny normalised cut becomes kilometres of sea-floor
                        // erosion and paints a whole tile as an abyss.
                        if (field[cell] <= 0.0f) continue;
                        double moved = amount * weights[k];
                        field[cell] -= (float) moved;
                        sediment += moved;
                    }
                }

                speed = Math.sqrt(Math.max(0.0, speed * speed - dh * gravity));
                water *= 1.0 - evaporation;
            }
        }

        for (int i = 0; i < field.length; i++) elevation[i] = field[i] / scale;
    }
}
