package com.geogenesis.worldgen.terrain.v2;

import java.util.ArrayList;
import java.util.List;

/**
 * The reference planet generator's continental-crust stage, reproduced term by term in Java.
 *
 * <p>Source of truth: <code>参考/terrain/planet-simulation/planet.js.txt</code> lines 61–208 and the
 * noise primitives in <code>_noise.cjs</code>. Nothing here is an approximation of that algorithm:
 * the same random-call order (the plate stage consumes numbers before the cores are placed, so it is
 * replayed even though plates are not used here), the same core sharing, the same group merge with
 * short-circuit random draws, the same six-octave simplex coast noise, the same strait term, the
 * same polar handling and the same area calibration.</p>
 *
 * <p>This exists so the result can be checked against the reference's own crust dump. The separate
 * {@link V2TileContinentField} then repeats this planet on an endless plane.</p>
 */
public final class V2ReferencePlanet {
    /** Polar treatment, matching the reference's three-way switch. */
    public static final int POLAR_LAND = 0;
    public static final int POLAR_OCEAN = 1;
    public static final int POLAR_SEPARATE = 2;

    private static final double DEG_TO_RAD = Math.PI / 180.0;
    /** Reference: land*0.97 is the share accumulated before the sea-level value is read. */
    private static final double CALIBRATION_SHARE = 0.97;
    /** Reference: the calibrated sea level lands on raw value 0.008. */
    private static final double SEA_VALUE = 0.008;

    /**
     * Reference run configuration. Defaults are the ones used to produce the reference picture
     * (<code>_run_reference.cjs</code>), so the same seed gives the same planet.
     */
    public record Config(long seed, int plates, int coresMin, int coresMax, double coreSpreadDeg,
                         double landTarget, int coast, int structIdx, String northPole,
                         String southPole, String newWorld, double polarAreaNorthPercent,
                         double polarAreaSouthPercent, int interior, double activity,
                         double radius, double coreCentreLonMin, double coreCentreLonMax) {
        public Config {
            if (plates < 1 || coresMin < 1 || coresMax < coresMin
                    || !(coreSpreadDeg > 0.0) || !(landTarget > 0.0) || landTarget >= 1.0
                    || coast < 0 || coast > 2 || structIdx < 0 || structIdx > 2
                    || interior < 0 || interior > 2 || !(activity > 0.0) || !(radius > 0.0)
                    || !(coreCentreLonMin < coreCentreLonMax)) {
                throw new IllegalArgumentException("invalid reference-planet config");
            }
        }

        /** The exact configuration behind the reference pictures (full longitude range). */
        public static Config reference(long seed) {
            return new Config(seed, 9, 5, 7, 100.0, 0.35, 1, 1,
                    "random", "random", "random", -1.0, -1.0, 1, 1.0, 6400.0, -180.0, 180.0);
        }

        /**
         * Endless mode: the continent group's centre is kept inside ±60° so the group (spread
         * 100°) never reaches the ±180° seam. Tiles then meet ocean-to-ocean and stay seamless
         * while each tile uses its own seed.
         */
        public static Config infinite(long seed) {
            return new Config(seed, 9, 5, 7, 100.0, 0.35, 1, 1,
                    "random", "random", "random", -1.0, -1.0, 1, 1.0, 6400.0, -60.0, 60.0);
        }
    }

    /** One continental core on the unit sphere. */
    private static final class Core {
        final double x;
        final double y;
        final double z;
        final boolean isNew;
        final double share;
        final boolean polar;
        final int polarKind;
        double radiusDeg;
        double fixedArea = -1.0;
        int group;

        Core(double x, double y, double z, boolean isNew, double share,
             boolean polar, int polarKind) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.isNew = isNew;
            this.share = share;
            this.polar = polar;
            this.polarKind = polarKind;
        }
    }

    /** A small island from the reference's island-chain / archipelago stage. */
    public record Islet(double latitudeDeg, double longitudeDeg, double radiusDeg, double height) {
    }

    /** The planet: cores plus the calibrated sea-level shift and the noise tables. */
    public static final class Layout {
        private final List<Core> cores;
        private final int polarNorth;
        private final int polarSouth;
        private final double coastAmplitude;
        private final int coastMode;
        private final int structIdx;
        private final double shift;
        private final Simplex3 coastNoise;
        private final Simplex3 extraNoise;
        private final Simplex3 polarWarp;
        private final Simplex3 polarBump;
        private final Simplex3 warpX;
        private final Simplex3 warpY;
        private final Simplex3 warpZ;
        // Plate data, consumed by the elevation stage (Voronoi, boundary detection and uplift).
        private final double[][] plateSeeds;
        private final double[] plateWeights;
        private final double[][] platePoles;
        private final double[] plateOmega;
        private final List<Islet> islets;

        Layout(List<Core> cores, int polarNorth, int polarSouth, double coastAmplitude,
               int coastMode, int structIdx, double shift, Simplex3 coastNoise,
               Simplex3 extraNoise, Simplex3 polarWarp, Simplex3 polarBump,
               Simplex3 warpX, Simplex3 warpY, Simplex3 warpZ,
               double[][] plateSeeds, double[] plateWeights,
               double[][] platePoles, double[] plateOmega, List<Islet> islets) {
            this.cores = cores;
            this.polarNorth = polarNorth;
            this.polarSouth = polarSouth;
            this.coastAmplitude = coastAmplitude;
            this.coastMode = coastMode;
            this.structIdx = structIdx;
            this.shift = shift;
            this.coastNoise = coastNoise;
            this.extraNoise = extraNoise;
            this.polarWarp = polarWarp;
            this.polarBump = polarBump;
            this.warpX = warpX;
            this.warpY = warpY;
            this.warpZ = warpZ;
            this.plateSeeds = plateSeeds;
            this.plateWeights = plateWeights;
            this.platePoles = platePoles;
            this.plateOmega = plateOmega;
            this.islets = islets;
        }

        public List<Islet> islets() {
            return islets;
        }

        public double[][] plateSeeds() {
            return plateSeeds;
        }

        public double[] plateWeights() {
            return plateWeights;
        }

        public double[][] platePoles() {
            return platePoles;
        }

        public double[] plateOmega() {
            return plateOmega;
        }

        public int coreCount() {
            return cores.size();
        }

        /** Diagnostics: every core as text, to diff against the reference's own core list. */
        public String describeCores() {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < cores.size(); i++) {
                Core core = cores.get(i);
                double lat = Math.toDegrees(Math.asin(core.z));
                double lon = Math.toDegrees(Math.atan2(core.y, core.x));
                text.append(String.format(java.util.Locale.ROOT,
                        "%d lat=%.2f lon=%.2f share=%.4f isNew=%s r=%.2f group=%d polar=%s%n",
                        i, lat, lon, core.share, core.isNew, core.radiusDeg, core.group,
                        core.polar));
            }
            return text.toString();
        }

        public double shift() {
            return shift;
        }

        /**
         * Calibrated crust value at a sphere position, exactly the reference's formula.
         *
         * @param lonDeg longitude in degrees (any value; trigonometry wraps it)
         * @param latDeg latitude in degrees, clamped to ±90
         */
        public double crustAt(double lonDeg, double latDeg) {
            return smooth(-0.3, 0.3, rawCrustAt(lonDeg, latDeg) - shift);
        }

        /**
         * Raw (unshifted) crust value. The area calibration sorts these values, so it must see the
         * same quantity the sampler later shifts.
         */
        public double rawCrustAt(double lonDeg, double latDeg) {
            double lat = Math.max(-90.0, Math.min(90.0, latDeg));
            double latRad = lat * DEG_TO_RAD;
            double lonRad = lonDeg * DEG_TO_RAD;
            double px = Math.cos(latRad) * Math.cos(lonRad);
            double py = Math.cos(latRad) * Math.sin(lonRad);
            double pz = Math.sin(latRad);

            // Reference plate stage: the sample point is bent by 0.32 of four-octave simplex noise
            // before anything else is measured. Core distance and the polar latitude use the bent
            // point (qx/qy/qz); the coast noise keeps the original point (px/py/pz). Missing this
            // warp was the last structural difference: it is what makes the reference's coastlines
            // organic instead of circular.
            double wx = px + 0.32 * fbm3(warpX, px * 1.6, py * 1.6, pz * 1.6, 4, 2.0, 0.5);
            double wy = py + 0.32 * fbm3(warpY, px * 1.6, py * 1.6, pz * 1.6, 4, 2.0, 0.5);
            double wz = pz + 0.32 * fbm3(warpZ, px * 1.6, py * 1.6, pz * 1.6, 4, 2.0, 0.5);
            double warpLength = Math.sqrt(wx * wx + wy * wy + wz * wz);
            wx /= warpLength;
            wy /= warpLength;
            wz /= warpLength;

            double best = -9.0;
            int bestGroup = Integer.MIN_VALUE;
            for (Core core : cores) {
                double s = (core.radiusDeg - angularDistance(wx, wy, wz, core)) / core.radiusDeg;
                if (s > best) {
                    best = s;
                    bestGroup = core.group;
                }
            }
            double second = -9.0;
            for (Core core : cores) {
                if (core.group == bestGroup) continue;
                double s = (core.radiusDeg - angularDistance(wx, wy, wz, core)) / core.radiusDeg;
                if (s > second) second = s;
            }

            double v = best + coastAmplitude * fbm3(coastNoise,
                    px * 2.6, py * 2.6, pz * 2.6, 6, 2.1, 0.55);
            // Reference: the strait cut applies only when a *different group* is still close.
            if (second > -0.8) {
                v -= 0.85 * (1.0 - smooth(0.0, 0.16, best - second));
            }
            if (coastMode == 2) {
                v += 0.16 * fbm3(extraNoise, px * 8.0, py * 8.0, pz * 8.0, 3, 2.0, 0.5);
            }

            double latDegrees = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, wz))));
            double warped = latDegrees
                    + 7.0 * fbm3(polarWarp, px * 2.2, py * 2.2, pz * 2.2, 3, 2.0, 0.5)
                    + 2.5 * fbm3(extraNoise, px * 6.0, py * 6.0, pz * 6.0, 2, 2.0, 0.5);
            if (warped > 0 && polarNorth == POLAR_OCEAN) {
                v -= 1.4 * smooth(58.0, 74.0, warped);
            }
            if (warped < 0 && polarSouth == POLAR_OCEAN) {
                v -= 1.4 * smooth(58.0, 74.0, -warped);
            }
            if (warped > 0 && polarNorth == POLAR_SEPARATE) {
                v -= 1.6 * bump(warped, 60.0,
                        4.0 + 2.5 * (0.5 + 0.5 * fbm3(polarBump, px * 3.0, py * 3.0, pz * 3.0, 2, 2.0, 0.5)));
            }
            if (warped < 0 && polarSouth == POLAR_SEPARATE) {
                v -= 1.6 * bump(-warped, 60.0,
                        4.0 + 2.5 * (0.5 + 0.5 * fbm3(polarBump, px * 3.0, py * 3.0, pz * 3.0, 2, 2.0, 0.5)));
            }
            return v;
        }
    }

    private V2ReferencePlanet() {
    }

    public static Layout build(Config cfg) {
        Mulberry32 rnd = new Mulberry32(cfg.seed());
        double spread = cfg.coreSpreadDeg();

        // ---- 1. Plate seeding: also consumed by the elevation stage ----
        int plateCount = cfg.plates();
        double[][] plateSeeds = new double[plateCount][];
        double[] plateWeights = new double[plateCount];
        for (int p = 0; p < plateCount; p++) {
            double[] seed = null;
            boolean ok = false;
            for (int t = 0; t < 60 && !ok; t++) {
                seed = randUnit(rnd);
                ok = true;
                for (int q = 0; q < p; q++) {
                    if (angularDistance(seed, plateSeeds[q]) < 140.0 / Math.sqrt(plateCount)) {
                        ok = false;
                        break;
                    }
                }
            }
            plateSeeds[p] = seed;
            plateWeights[p] = 0.72 + 0.6 * rnd.next();
        }
        double[][] platePoles = new double[plateCount][];
        double[] plateOmega = new double[plateCount];
        for (int p = 0; p < plateCount; p++) {
            platePoles[p] = randUnit(rnd);
            plateOmega[p] = (0.35 + 0.85 * rnd.next()) * cfg.activity();
        }

        // ---- 2. Continental cores ----
        int kMin = cfg.coresMin();
        int kMax = cfg.coresMax();
        int k = kMin + (int) (rnd.next() * (kMax - kMin + 1));
        double c0lat = -15.0 + rnd.next() * 40.0;
        double c0lon = cfg.coreCentreLonMin() + rnd.next()
                * (cfg.coreCentreLonMax() - cfg.coreCentreLonMin());
        double[] c0 = fromLatLon(c0lat, c0lon);

        int polarNorth = polarFrom(cfg.northPole(), rnd);
        int polarSouth = polarFrom(cfg.southPole(), rnd);

        boolean newWorld = cfg.newWorld().equals("random")
                ? rnd.next() < 0.5 : Boolean.parseBoolean(cfg.newWorld());
        int nNew = newWorld ? (k >= 6 ? 2 : 1) : 0;
        double oldSpread = newWorld ? Math.min(spread, 75.0) : spread;

        List<Core> cores = new ArrayList<>();
        for (int c = 0; c < k; c++) {
            boolean isNew = c >= k - nNew;
            double[] position = null;
            for (int t = 0; t < 400; t++) {
                double la;
                double lo;
                if (isNew) {
                    la = -35.0 + rnd.next() * 70.0;
                    lo = c0lon + 180.0 + (rnd.next() - 0.5) * 70.0;
                } else {
                    la = c0lat + (rnd.next() - 0.5) * 2.0 * oldSpread * 0.75;
                    lo = c0lon + (rnd.next() - 0.5) * 2.0 * oldSpread;
                }
                if (!latitudeLimit(la, polarNorth, polarSouth)) continue;
                double[] v = fromLatLon(la, lo);
                if (!isNew && angularDistance(v, c0) > oldSpread) continue;
                boolean ok = true;
                for (Core other : cores) {
                    if (angularDistance(v, new double[]{other.x, other.y, other.z})
                            < 13.0 + 6.0 / Math.sqrt(k)) {
                        ok = false;
                        break;
                    }
                }
                if (ok || t > 380) {
                    position = v;
                    break;
                }
            }
            double share = 0.4 + rnd.next() * (isNew ? 1.6 : 1.2);
            cores.add(new Core(position[0], position[1], position[2], isNew, share, false, -1));
        }

        // ---- Polar continents ----
        double polarAreaNorth = 0.0;
        double polarAreaSouth = 0.0;
        if (polarNorth == POLAR_LAND || polarNorth == POLAR_SEPARATE) {
            polarAreaNorth = cfg.polarAreaNorthPercent() > 0
                    ? cfg.polarAreaNorthPercent() / 100.0
                    : 0.02 + 0.03 * rnd.next();
            Core northCore = new Core(0.0, 0.0, 1.0, false, 0.0, true, 1);
            northCore.fixedArea = polarAreaNorth;
            cores.add(northCore);
        }
        if (polarSouth == POLAR_LAND || polarSouth == POLAR_SEPARATE) {
            polarAreaSouth = cfg.polarAreaSouthPercent() > 0
                    ? cfg.polarAreaSouthPercent() / 100.0
                    : 0.02 + 0.03 * rnd.next();
            Core southCore = new Core(0.0, 0.0, -1.0, false, 0.0, true, 2);
            southCore.fixedArea = polarAreaSouth;
            cores.add(southCore);
        }

        // ---- Core groups ----
        int pMerge = new int[]{75, 30, 10}[cfg.structIdx()];
        int[] group = new int[cores.size()];
        for (int i = 0; i < group.length; i++) group[i] = i;
        for (int i = 0; i < cores.size(); i++) {
            for (int j = i + 1; j < cores.size(); j++) {
                Core a = cores.get(i);
                Core b = cores.get(j);
                if (a.polar || b.polar || a.isNew != b.isNew) continue;
                // Short-circuit exactly like the reference: the random draw happens only when the
                // pair is close, so consuming it unconditionally would desynchronise the sequence.
                if (angularDistance(new double[]{a.x, a.y, a.z}, new double[]{b.x, b.y, b.z}) < 32.0
                        && rnd.next() < pMerge / 100.0) {
                    int ra = find(group, i);
                    int rb = find(group, j);
                    if (ra != rb) group[rb] = ra;
                }
            }
        }
        for (int i = 0; i < cores.size(); i++) group[i] = find(group, i);
        for (int i = 0; i < cores.size(); i++) cores.get(i).group = group[i];

        // ---- Detached micro-continents ----
        int fragmentCount = new int[]{1, 3, 8}[cfg.structIdx()];
        for (int f = 0; f < fragmentCount; f++) {
            int baseIndex = (int) (rnd.next() * cores.size());
            Core base = cores.get(baseIndex);
            if (base.polar) continue;
            for (int t = 0; t < 60; t++) {
                // Reference: latitude of the fragment's base, 90 - acos(z) in degrees.
                double la = Math.max(-58.0, Math.min(58.0,
                        90.0 - Math.toDegrees(Math.acos(base.z)) + (rnd.next() - 0.5) * 70.0));
                double lo = Math.toDegrees(Math.atan2(base.y, base.x)) + (rnd.next() - 0.5) * 80.0;
                double[] v = fromLatLon(la, lo);
                boolean tooClose = false;
                for (Core other : cores) {
                    if (angularDistance(v, new double[]{other.x, other.y, other.z}) < 16.0) {
                        tooClose = true;
                        break;
                    }
                }
                if (tooClose) continue;
                double share = 0.08 + rnd.next() * 0.12;
                Core fragment = new Core(v[0], v[1], v[2], base.isNew, share, false, -1);
                fragment.group = 1000 + f;
                cores.add(fragment);
                break;
            }
        }

        // ---- Core radii from area share ----
        double shareSum = 0.0;
        for (Core core : cores) {
            if (core.fixedArea < 0.0) shareSum += core.share;
        }
        double restArea = Math.max(0.08, cfg.landTarget() - polarAreaNorth - polarAreaSouth);
        for (Core core : cores) {
            double a = core.fixedArea >= 0.0
                    ? core.fixedArea
                    : restArea * core.share / shareSum * 1.32;
            core.radiusDeg = Math.toDegrees(Math.acos(1.0 - 2.0 * a));
        }

        // ---- Island chains / archipelagos, exactly the reference's placement ----
        // Near-shore archipelagos hug the coast; distant arcs (35% of clusters) sit offshore.
        List<Islet> islets = new ArrayList<>();
        int[] clusterTable = {3, 12, 36};
        int clusterCount = clusterTable[Math.min(2, Math.max(0, cfg.coast()))];
        for (int cluster = 0; cluster < clusterCount; cluster++) {
            int baseIndex = (int) (rnd.next() * cores.size());
            Core base = cores.get(baseIndex);
            if (base.polar) continue;
            boolean oceanic = rnd.next() < 0.35;
            double offset = oceanic
                    ? base.radiusDeg + 8.0 + rnd.next() * 18.0
                    : base.radiusDeg * (0.85 + rnd.next() * 0.35) + 1.0;
            double azimuth = rnd.next() * Math.PI * 2;
            double baseLat = Math.toDegrees(Math.asin(base.z));
            double baseLon = Math.toDegrees(Math.atan2(base.y, base.x));
            double latitude = baseLat + Math.cos(azimuth) * offset;
            double longitude = baseLon + Math.sin(azimuth) * offset
                    / Math.max(0.3, Math.cos(baseLat * DEG_TO_RAD));
            if (Math.abs(latitude) > 66.0) continue;
            int chainLength = 3 + (int) (rnd.next() * (oceanic ? 9 : 7));
            double heading = rnd.next() * Math.PI * 2;
            double curve = (rnd.next() - 0.5) * 0.25;
            double y = latitude;
            double x = longitude;
            for (int isletIndex = 0; isletIndex < chainLength; isletIndex++) {
                double r = (oceanic ? 0.18 : 0.22)
                        + rnd.next() * rnd.next() * (oceanic ? 0.7 : 1.1);
                islets.add(new Islet(Math.max(-70.0, Math.min(70.0, y)), x, r,
                        900.0 + rnd.next() * 1600.0));
                double step = 2.0 * r + 0.5 + rnd.next() * 1.4;
                y += Math.cos(heading) * step;
                x += Math.sin(heading) * step / Math.max(0.3, Math.cos(y * DEG_TO_RAD));
                heading += curve + (rnd.next() - 0.5) * 0.4;
            }
        }

        // ---- Noise tables, exactly the reference's seeds ----
        // nA/nB/nC drive the plate stage's domain warp; the crust is measured on the bent point.
        Simplex3 nA = new Simplex3(cfg.seed() + 11);
        Simplex3 nB = new Simplex3(cfg.seed() + 12);
        Simplex3 nC = new Simplex3(cfg.seed() + 13);
        Simplex3 nD = new Simplex3(cfg.seed() + 14);
        Simplex3 nE = new Simplex3(cfg.seed() + 15);
        Simplex3 nF = new Simplex3(cfg.seed() + 16);
        Simplex3 nG = new Simplex3(cfg.seed() + 17);

        // Coast amplitude by the reference's three-way switch.
        double[] coastAmpTable = {0.3, 0.36, 0.42};
        int coastMode = cfg.coast() < 0 ? 0 : Math.min(2, cfg.coast());
        double coastAmplitude = coastAmpTable[coastMode];

        Layout partial = new Layout(cores, polarNorth, polarSouth, coastAmplitude, coastMode,
                cfg.structIdx(), 0.0, nD, nE, nF, nG, nA, nB, nC,
                plateSeeds, plateWeights, platePoles, plateOmega, islets);
        double shift = calibrate(partial, cfg.landTarget());
        return new Layout(cores, polarNorth, polarSouth, coastAmplitude, coastMode,
                cfg.structIdx(), shift, nD, nE, nF, nG, nA, nB, nC,
                plateSeeds, plateWeights, platePoles, plateOmega, islets);
    }

    /**
     * Reference area calibration: sort the raw values by area (cos-latitude weighted), accumulate
     * until {@code land*0.97}, and put sea level at that value minus 0.008.
     */
    private static double calibrate(Layout layout, double landTarget) {
        int width = 512;
        int height = 256;
        double[] values = new double[width * height];
        double[] weights = new double[width * height];
        int index = 0;
        double totalWeight = 0.0;
        for (int y = 0; y < height; y++) {
            double lat = 90.0 - (y + 0.5) / height * 180.0;
            double cosLat = Math.cos(lat * DEG_TO_RAD);
            for (int x = 0; x < width; x++) {
                double lon = (x + 0.5) / width * 360.0 - 180.0;
                // Same quantity the sampler later shifts — computed through the exact same method,
                // so calibration can never drift from sampling.
                values[index] = layout.rawCrustAt(lon, lat);
                weights[index] = cosLat;
                totalWeight += cosLat;
                index++;
            }
        }
        Integer[] order = new Integer[values.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        final double[] sortable = values;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(sortable[b], sortable[a]));

        double accumulated = 0.0;
        double quantile = values[order[0]];
        for (int i : order) {
            accumulated += weights[i];
            quantile = values[i];
            if (accumulated >= totalWeight * landTarget * CALIBRATION_SHARE) break;
        }
        return quantile - SEA_VALUE;
    }

    // ------------------------------------------------------------------ noise

    private static final int[][] GRAD3 = {
            {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
            {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
            {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}
    };

    /** mulberry32, reproduced with Java's 32-bit integer wrap-around. */
    static final class Mulberry32 {
        private int state;

        Mulberry32(long seed) {
            state = (int) seed;
        }

        double next() {
            state += 0x6D2B79F5;
            int t = state ^ (state >>> 15);
            t = t * (1 | state);
            t = (t + ((t ^ (t >>> 7)) * (61 | t))) ^ t;
            return Integer.toUnsignedLong(t ^ (t >>> 14)) / 4294967296.0;
        }
    }

    /** Standard 3D simplex noise (Ken Perlin), same table build and gradients as the reference. */
    static final class Simplex3 {
        /**
         * 面附近角贡献的渐隐宽度（simplex 噪声坐标，非 wu）。
         *
         * <p>标准 3D simplex 的半径 0.6 会让"当前 simplex 的非共享角"在面外仍有非零贡献：
         * 相邻两个 simplex 在面上取到不同的角，函数值因此有约 1e-4 量级的跳变。固定
         * {@code z=0} 的 2D 采样会把该跳变面拉成 x=整数 / y=整数 / x-y=整数 的整条直线，
         * 经 MapRelief 坡度光照放大后成为可见的人为竖线。这里在面附近把 corner1/corner2
         * 的贡献按重心间隙平滑归零：面上两分支只剩共享角（连续），离开面 ≥ 本宽度后
         * 与原实现逐位一致。</p>
         */
        private static final double FACE_FADE = 0.004;

        private final int[] perm;
        private final int[] permMod12;

        Simplex3(long seed) {
            Mulberry32 rnd = new Mulberry32(seed);
            int[] p = new int[256];
            for (int i = 0; i < 256; i++) p[i] = i;
            for (int i = 255; i > 0; i--) {
                int j = (int) (rnd.next() * (i + 1));
                int swap = p[i];
                p[i] = p[j];
                p[j] = swap;
            }
            perm = new int[512];
            permMod12 = new int[512];
            for (int i = 0; i < 512; i++) {
                perm[i] = p[i & 255];
                permMod12[i] = perm[i] % 12;
            }
        }

        double noise(double xin, double yin, double zin) {
            final double f3 = 1.0 / 3.0;
            final double g3 = 1.0 / 6.0;
            double s = (xin + yin + zin) * f3;
            int i = (int) Math.floor(xin + s);
            int j = (int) Math.floor(yin + s);
            int k = (int) Math.floor(zin + s);
            double t = (i + j + k) * g3;
            double x0 = xin - (i - t);
            double y0 = yin - (j - t);
            double z0 = zin - (k - t);
            int i1;
            int j1;
            int k1;
            int i2;
            int j2;
            int k2;
            if (x0 >= y0) {
                if (y0 >= z0) {
                    i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
                } else if (x0 >= z0) {
                    i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 0; k2 = 1;
                } else {
                    i1 = 0; j1 = 0; k1 = 1; i2 = 1; j2 = 0; k2 = 1;
                }
            } else {
                if (y0 < z0) {
                    i1 = 0; j1 = 0; k1 = 1; i2 = 0; j2 = 1; k2 = 1;
                } else if (x0 < z0) {
                    i1 = 0; j1 = 1; k1 = 0; i2 = 0; j2 = 1; k2 = 1;
                } else {
                    i1 = 0; j1 = 1; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
                }
            }
            double x1 = x0 - i1 + g3;
            double y1 = y0 - j1 + g3;
            double z1 = z0 - k1 + g3;
            double x2 = x0 - i2 + 2.0 * g3;
            double y2 = y0 - j2 + 2.0 * g3;
            double z2 = z0 - k2 + 2.0 * g3;
            double x3 = x0 - 1.0 + 3.0 * g3;
            double y3 = y0 - 1.0 + 3.0 * g3;
            double z3 = z0 - 1.0 + 3.0 * g3;
            int ii = i & 255;
            int jj = j & 255;
            int kk = k & 255;
            double n = 0.0;
            // 两个非共享角在 simplex 面（两坐标相等、重心间隙为 0）上的贡献必须归零，否则换分支时跳变。
            double mx = Math.max(x0, Math.max(y0, z0));
            double mn = Math.min(x0, Math.min(y0, z0));
            double md = x0 + y0 + z0 - mx - mn;
            double fade1 = faceFade(mx - md);
            double fade2 = faceFade(md - mn);
            double t0 = 0.6 - x0 * x0 - y0 * y0 - z0 * z0;
            if (t0 > 0) {
                int g = permMod12[ii + perm[jj + perm[kk]]];
                t0 *= t0;
                n += t0 * t0 * (GRAD3[g][0] * x0 + GRAD3[g][1] * y0 + GRAD3[g][2] * z0);
            }
            double t1 = 0.6 - x1 * x1 - y1 * y1 - z1 * z1;
            if (t1 > 0 && fade1 > 0) {
                int g = permMod12[ii + i1 + perm[jj + j1 + perm[kk + k1]]];
                t1 *= t1;
                n += fade1 * t1 * t1 * (GRAD3[g][0] * x1 + GRAD3[g][1] * y1 + GRAD3[g][2] * z1);
            }
            double t2 = 0.6 - x2 * x2 - y2 * y2 - z2 * z2;
            if (t2 > 0 && fade2 > 0) {
                int g = permMod12[ii + i2 + perm[jj + j2 + perm[kk + k2]]];
                t2 *= t2;
                n += fade2 * t2 * t2 * (GRAD3[g][0] * x2 + GRAD3[g][1] * y2 + GRAD3[g][2] * z2);
            }
            double t3 = 0.6 - x3 * x3 - y3 * y3 - z3 * z3;
            if (t3 > 0) {
                int g = permMod12[ii + 1 + perm[jj + 1 + perm[kk + 1]]];
                t3 *= t3;
                n += t3 * t3 * (GRAD3[g][0] * x3 + GRAD3[g][1] * y3 + GRAD3[g][2] * z3);
            }
            return 32.0 * n;
        }

        /** 重心间隙 → 面附近平滑权重：0 在面上，≥ FACE_FADE 后为 1（远离面逐位不变）。 */
        private static double faceFade(double gap) {
            if (gap >= FACE_FADE) return 1.0;
            if (gap <= 0.0) return 0.0;
            double u = gap / FACE_FADE;
            return u * u * (3.0 - 2.0 * u);
        }
    }

    private static double fbm3(Simplex3 noise, double x, double y, double z,
                               int octaves, double lacunarity, double persistence) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise.noise(x * frequency, y * frequency, z * frequency);
            norm += amplitude;
            amplitude *= persistence;
            frequency *= lacunarity;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }

    // ------------------------------------------------------------------ geometry

    private static double[] randUnit(Mulberry32 rnd) {
        double z = 2.0 * rnd.next() - 1.0;
        double t = 2.0 * Math.PI * rnd.next();
        double s = Math.sqrt(1.0 - z * z);
        return new double[]{s * Math.cos(t), s * Math.sin(t), z};
    }

    private static double[] fromLatLon(double latDeg, double lonDeg) {
        double cos = Math.cos(latDeg * DEG_TO_RAD);
        return new double[]{
                cos * Math.cos(lonDeg * DEG_TO_RAD),
                cos * Math.sin(lonDeg * DEG_TO_RAD),
                Math.sin(latDeg * DEG_TO_RAD)
        };
    }

    private static double angularDistance(double[] a, double[] b) {
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
    }

    private static double angularDistance(double px, double py, double pz, Core core) {
        double dot = px * core.x + py * core.y + pz * core.z;
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
    }

    private static int polarFrom(String setting, Mulberry32 rnd) {
        switch (setting) {
            case "land": return POLAR_LAND;
            case "ocean": return POLAR_OCEAN;
            case "separate": return POLAR_SEPARATE;
            case "random":
            default:
                return (int) (rnd.next() * 3);
        }
    }

    private static boolean latitudeLimit(double latDeg, int polarNorth, int polarSouth) {
        if (latDeg > 0 && polarNorth == POLAR_SEPARATE) return latDeg < 46.0;
        if (latDeg < 0 && polarSouth == POLAR_SEPARATE) return latDeg > -46.0;
        return Math.abs(latDeg) < 62.0;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double bump(double distance, double centre, double width) {
        double t = (distance - centre) / width;
        return Math.exp(-t * t);
    }
}
