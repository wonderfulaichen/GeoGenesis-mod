package com.geogenesis.worldgen.terrain.v2;

import java.util.SplittableRandom;

/**
 * Lightweight droplet erosion for V2 preview grids.
 *
 * <p>The production {@code ErosionEngine} lives in the application layer and reads Forge-side
 * parameter objects, so a V2 prototype cannot depend on it without breaking the core-purity rule.
 * This class is the minimal honest alternative: a fixed, deterministic droplet simulation over an
 * in-memory grid, following the same idea as the reference implementation (each droplet carries
 * sediment downhill and drops it where its capacity falls).</p>
 *
 * <p>It is meant to carve ridges and valleys into an already-shaped terrain, not to be a
 * physically calibrated erosion model. Droplets are seeded from a fixed offset so a given
 * (seed, grid size) pair always produces the same output.</p>
 */
public final class V2DropletErosion {
    /**
     * @param droplets        droplet budget; scaled internally by grid area
     * @param inertia         0 = follow steepest descent, higher = keep momentum
     * @param capacityFactor  sediment capacity per unit of slope and speed
     * @param minCapacity     floor so nearly flat ground still erodes slightly
     * @param erodeRate       fraction of the capacity deficit removed per step
     * @param depositRate     fraction of excess sediment dropped per step
     * @param evaporate       water loss per step, which shrinks capacity along the path
     * @param gravity         speed gain per unit of descent
     * @param maxLifetime     steps per droplet
     * @param initialSpeed    starting speed
     */
    public record Parameters(int droplets, double inertia, double capacityFactor,
                             double minCapacity, double erodeRate, double depositRate,
                             double evaporate, double gravity, int maxLifetime,
                             double initialSpeed) {
        public Parameters {
            if (droplets < 0 || inertia < 0.0 || inertia >= 1.0
                    || !(capacityFactor > 0.0) || !(minCapacity > 0.0)
                    || !(erodeRate > 0.0) || erodeRate > 1.0
                    || !(depositRate > 0.0) || depositRate > 1.0
                    || !(evaporate > 0.0) || evaporate >= 1.0
                    || !(gravity > 0.0) || maxLifetime < 1 || !(initialSpeed > 0.0)
                    || !Double.isFinite(inertia) || !Double.isFinite(capacityFactor)
                    || !Double.isFinite(minCapacity) || !Double.isFinite(erodeRate)
                    || !Double.isFinite(depositRate) || !Double.isFinite(evaporate)
                    || !Double.isFinite(gravity) || !Double.isFinite(initialSpeed)) {
                throw new IllegalArgumentException("invalid droplet-erosion parameters");
            }
        }
    }

    /**
     * Candidate defaults. {@code minCapacity} is deliberately tiny: a large floor makes every
     * droplet "over capacity" on gentle ground, so it scatters sediment instead of carving a
     * channel. {@code erodeRate} is also kept below the deposit rate, so a droplet picks up
     * material along its path rather than immediately dropping what it holds.
     */
    public static final Parameters DEFAULT_PARAMETERS = new Parameters(
            420_000, 0.05, 9.0, 0.00002, 0.35, 0.28, 0.012, 6.0, 56, 0.6);

    private V2DropletErosion() {
    }

    /**
     * Erodes {@code heights} in place. The grid is treated as a square of {@code size} cells on a
     * torus in x only, matching the reference implementation's wrap-around so droplets do not pile
     * sediment against an artificial wall.
     *
     * @param heights square grid, row-major, {@code size * size} entries, in e units
     * @param seaE    sea level in the same units; droplets stop when they reach it
     * @return the number of droplets that actually ran
     */
    public static int erode(double[] heights, int size, double seaE, long seed,
                            Parameters parameters) {
        if (heights.length != size * size) {
            throw new IllegalArgumentException("height grid does not match its declared size");
        }
        if (parameters.droplets() == 0) return 0;
        // Scale the budget with area so a small contract window does not get the full 1401² cost.
        double areaScale = (double) (size * size) / (1401.0 * 1401.0);
        int droplets = Math.max(1, (int) Math.round(parameters.droplets() * areaScale));

        SplittableRandom random = new SplittableRandom(seed ^ 0x65726f73696f6eL);
        double[] speed = new double[1];
        int ran = 0;
        for (int i = 0; i < droplets; i++) {
            // Start on land only: droplets spawned in the sea have nothing to carve.
            int startX = random.nextInt(size);
            int startZ = random.nextInt(size);
            if (heights[startZ * size + startX] <= seaE) continue;
            runDroplet(heights, size, seaE, startX + 0.5, startZ + 0.5, random, parameters, speed);
            ran++;
        }
        return ran;
    }

    private static void runDroplet(double[] heights, int size, double seaE,
                                   double x, double z, SplittableRandom random,
                                   Parameters p, double[] speed) {
        double sediment = 0.0;
        int cellX = (int) Math.floor(x);
        int cellZ = (int) Math.floor(z);
        double fx = x - cellX;
        double fz = z - cellZ;
        double dirX = 0.0, dirZ = 0.0;
        double water = 1.0;
        speed[0] = p.initialSpeed();
        for (int step = 0; step < p.maxLifetime(); step++) {
            cellX = (int) Math.floor(x);
            cellZ = (int) Math.floor(z);
            if (cellZ < 0 || cellZ >= size - 1) break;
            cellX = wrap(cellX, size);
            fx = x - Math.floor(x);
            fz = z - Math.floor(z);

            double h00 = heights[cellZ * size + cellX];
            double h10 = heights[cellZ * size + wrap(cellX + 1, size)];
            double h01 = heights[(cellZ + 1) * size + cellX];
            double h11 = heights[(cellZ + 1) * size + wrap(cellX + 1, size)];

            // Bilinear gradient; this is the direction water would flow on this patch.
            double gradX = (h10 - h00) * (1.0 - fz) + (h11 - h01) * fz;
            double gradZ = (h01 - h00) * (1.0 - fx) + (h11 - h10) * fx;
            double here = bilinear(h00, h10, h01, h11, fx, fz);

            dirX = dirX * p.inertia() - gradX * (1.0 - p.inertia());
            dirZ = dirZ * p.inertia() - gradZ * (1.0 - p.inertia());
            double length = Math.hypot(dirX, dirZ);
            if (!(length > 1.0e-12)) {
                // Local pit: nudge in a random direction so the droplet can leave a flat basin.
                double angle = random.nextDouble() * Math.PI * 2.0;
                dirX = Math.cos(angle);
                dirZ = Math.sin(angle);
                length = 1.0;
            }
            dirX /= length;
            dirZ /= length;

            double nextX = x + dirX;
            double nextZ = z + dirZ;
            if (nextZ < 0.0 || nextZ >= size - 1) break;
            int nextCellX = wrap((int) Math.floor(nextX), size);
            int nextCellZ = (int) Math.floor(nextZ);
            double nextH = heights[nextCellZ * size + nextCellX];

            double deltaH = nextH - here;
            speed[0] = Math.sqrt(Math.max(0.0, speed[0] * speed[0] - deltaH * p.gravity()));
            double capacity = Math.max(-deltaH * speed[0] * water * p.capacityFactor(),
                    p.minCapacity());

            if (sediment > capacity || deltaH > 0.0) {
                // Uphill or over capacity: drop sediment at the current cell.
                double amount = deltaH > 0.0
                        ? Math.min(deltaH, sediment)
                        : (sediment - capacity) * p.depositRate();
                sediment -= amount;
                deposit(heights, size, cellX, cellZ, fx, fz, amount);
            } else {
                // Under capacity: pick up material from the current patch. The amount is capped by
                // the downslope drop so a droplet cannot dig a hole deeper than the step it just
                // took, which is what keeps channels smooth instead of pitted.
                double amount = Math.min((capacity - sediment) * p.erodeRate(), -deltaH);
                double taken = 0.0;
                double[][] weights = {
                        {(1.0 - fx) * (1.0 - fz), fx * (1.0 - fz), (1.0 - fx) * fz, fx * fz}};
                int[] cells = {
                        cellZ * size + cellX,
                        cellZ * size + wrap(cellX + 1, size),
                        (cellZ + 1) * size + cellX,
                        (cellZ + 1) * size + wrap(cellX + 1, size)};
                for (int k = 0; k < 4; k++) {
                    double take = Math.min(heights[cells[k]], amount * weights[0][k]);
                    heights[cells[k]] -= take;
                    taken += take;
                }
                sediment += taken;
            }
            water *= 1.0 - p.evaporate();
            x = nextX;
            z = nextZ;
            if (heights[wrap((int) x, size) + (int) z * size] <= seaE) break;
        }
        // Whatever the droplet still carries must be put back, otherwise repeated runs silently
        // remove mass from the world and every later statistic is measured on a shrinking surface.
        if (sediment > 0.0) {
            int depositX = wrap((int) Math.floor(x), size);
            int depositZ = Math.max(0, Math.min(size - 2, (int) Math.floor(z)));
            deposit(heights, size, depositX, depositZ, x - Math.floor(x), z - Math.floor(z), sediment);
        }
    }

    private static void deposit(double[] heights, int size, int cellX, int cellZ,
                                double fx, double fz, double amount) {
        if (!(amount > 0.0)) return;
        heights[cellZ * size + cellX] += amount * (1.0 - fx) * (1.0 - fz);
        heights[cellZ * size + wrap(cellX + 1, size)] += amount * fx * (1.0 - fz);
        heights[(cellZ + 1) * size + cellX] += amount * (1.0 - fx) * fz;
        heights[(cellZ + 1) * size + wrap(cellX + 1, size)] += amount * fx * fz;
    }

    private static double bilinear(double h00, double h10, double h01, double h11,
                                   double fx, double fz) {
        return h00 * (1.0 - fx) * (1.0 - fz) + h10 * fx * (1.0 - fz)
                + h01 * (1.0 - fx) * fz + h11 * fx * fz;
    }

    private static int wrap(int value, int size) {
        int wrapped = value % size;
        return wrapped < 0 ? wrapped + size : wrapped;
    }
}
