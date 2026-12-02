package com.geogenesis.worldgen.terrain.v2;

/**
 * Continental mass from clustered core groups, following the reference generator's structure.
 *
 * <p>The reference (<code>参考/sources/planet-simulation/planet.js.txt:96-208</code>) seeds a handful
 * of continent cores <b>around one common centre</b> (a "group"), gives each a large cap radius
 * derived from the target land share, and lets heavily overlapping caps merge into one dominant
 * landmass; separate micro-continents and polar caps are added on top. Plate boundaries play no part
 * in where continents are. Two further reference mechanisms are reproduced here because they shape
 * the coast:</p>
 * <ul>
 *   <li><b>Group straits</b> (<code>planet.js.txt:187-188</code>): wherever two <i>different</i>
 *       groups contribute nearly equally, the crust value is pushed down hard, opening a strait or
 *       sea between them.</li>
 *   <li><b>Multi-scale coast noise</b> (<code>coastAmp * fbm(..., 6 octaves)</code>): the cap margin
 *       is perturbed by stacked noise, which is what turns circular caps into peninsulas, bays and
 *       offshore islets.</li>
 * </ul>
 *
 * <p>Infinite-world adaptations: cores come from a two-level jittered lattice (group cells own
 * clustered cores) instead of a global list, and the reference's whole-planet area calibration is
 * replaced by a fixed sea-level threshold — land fraction therefore varies slightly with seed and is
 * reported by the previews rather than pinned.</p>
 */
public final class V2ContinentCoreField {
    /**
     * @param groupSpacingBlocks  lattice spacing between continent groups
     * @param groupChance         probability that a group cell actually hosts a continent group
     * @param groupJitterFraction how far the group centre may sit from its cell centre
     * @param coresMin            fewest cores in one group
     * @param coresMax            most cores in one group
     * @param clusterSpreadBlocks radius of the disc inside which a group's cores are scattered
     * @param coreRadiusMin       smallest core cap radius
     * @param coreRadiusMax       largest core cap radius
     * @param microChance         probability that a group also spawns one micro-continent
     * @param microRadiusBlocks   micro-continent cap radius
     * @param channelDepth        strait depth applied where two groups compete, in margin units
     * @param channelWidth        width of that strait in margin difference
     * @param coastAmplitude      total coast-noise amplitude on the margin
     * @param coastWaveBlocks     wavelength of the coarsest coast-noise octave
     * @param seaThreshold        margin value treated as sea level; the reference sets this by
     *                            whole-planet area calibration, an infinite world pins it instead
     */
    public record Parameters(double groupSpacingBlocks, double groupChance, double groupJitterFraction,
                             int coresMin, int coresMax, double clusterSpreadBlocks,
                             double coreRadiusMin, double coreRadiusMax,
                             double microChance, double microRadiusBlocks,
                             double channelDepth, double channelWidth,
                             double coastAmplitude, double coastWaveBlocks,
                             double seaThreshold,
                             double minGroupScale, double maxGroupScale,
                             double superClusterBoost, double hubWaveBlocks,
                             double chainChance, int chainLengthMin, int chainLengthMax) {
        public Parameters {
            double[] positive = {groupSpacingBlocks, groupJitterFraction, clusterSpreadBlocks,
                    coreRadiusMin, coreRadiusMax, microRadiusBlocks, channelDepth, channelWidth,
                    coastAmplitude, coastWaveBlocks};
            for (double value : positive) {
                if (!(value > 0.0) || !Double.isFinite(value)) {
                    throw new IllegalArgumentException("continental-core parameters must be positive and finite");
                }
            }
            if (!(groupChance >= 0.0) || groupChance > 1.0) {
                throw new IllegalArgumentException("groupChance must be in [0, 1]");
            }
            if (coresMin < 1 || coresMax < coresMin) {
                throw new IllegalArgumentException("core count range is empty");
            }
            if (coreRadiusMax <= coreRadiusMin) {
                throw new IllegalArgumentException("core radius range invalid");
            }
            if (!(microChance >= 0.0) || microChance > 1.0) {
                throw new IllegalArgumentException("microChance must be in [0, 1]");
            }
            if (!(channelWidth > 0.0)) {
                throw new IllegalArgumentException("channelWidth must be positive");
            }
            if (!Double.isFinite(seaThreshold)) {
                throw new IllegalArgumentException("seaThreshold must be finite");
            }
            if (!(minGroupScale > 0.0) || !(maxGroupScale > minGroupScale)
                    || !Double.isFinite(minGroupScale) || !Double.isFinite(maxGroupScale)) {
                throw new IllegalArgumentException("group scale range invalid");
            }
            if (!(superClusterBoost >= 0.0) || !Double.isFinite(superClusterBoost)) {
                throw new IllegalArgumentException("superClusterBoost must be non-negative");
            }
            if (!(hubWaveBlocks > 0.0) || !Double.isFinite(hubWaveBlocks)) {
                throw new IllegalArgumentException("hubWaveBlocks must be positive");
            }
            if (!(chainChance >= 0.0) || chainChance > 1.0) {
                throw new IllegalArgumentException("chainChance must be in [0, 1]");
            }
            if (chainLengthMin < 1 || chainLengthMax < chainLengthMin) {
                throw new IllegalArgumentException("chain length range is empty");
            }
        }
    }

    /**
     * Candidate defaults, shaped to read like the reference's own output: one dominant clustered
     * landmass per ~24 km of world, cores large enough to overlap and merge, a strait where two
     * groups meet, and coast noise across four octaves. Radii deliberately over-cover so the
     * sea-level threshold cuts <i>through</i> the merged caps — that cut is what produces the
     * reference's fragmented interior seas and bays.
     */
    /**
     * Candidate defaults, re-derived from the reference's actual output.
     *
     * <p>Rendering the reference's own crust field (its {@code _ref_crust.png}) shows what its
     * continents really look like: <b>one broad landmass spanning most of the visible hemisphere,
     * plus a polar continent</b>, with fragmented edges. It is not a scatter of similar mid-sized
     * islands, which is what a lattice of small clusters produces.</p>
     *
     * <p>The reference reaches that shape with few cores (5-7), a wide spread, and radii derived
     * from a target <i>area</i> — so neighbouring caps overlap heavily and merge into one body. The
     * parameters below follow that: radius is a large fraction of the spacing so caps overlap, and
     * there are many cores per group so a group is one continuous mass.</p>
     */
    public static final Parameters DEFAULT_PARAMETERS =
            new Parameters(30_000.0, 1.00, 0.30, 6, 9, 5_000.0,
                    14_000.0, 18_000.0, 0.55, 1_100.0,
                    0.30, 0.06, 0.42, 1_400.0, -0.12,
                    0.88, 1.12, 1.80, 26_000.0, 0.42, 3, 6);

    private static final double MAX_EXACT_COORDINATE = 1L << 52;
    /** Blend width for the smooth maximum between cores, in margin units. */
    private static final double SMOOTH_MAX_BLEND = 0.04;
    /** Hard ceiling on cores per group; the slot array below is sized from it plus one micro. */
    private static final int MAX_CORES_PER_GROUP = 16;
    /** Extra slots reserved for the optional micro-continent and island chain of each group. */
    private static final int SLOTS_PER_GROUP = MAX_CORES_PER_GROUP + 9;

    public record Sample(double margin, double continental01, double coreDistanceBlocks,
                         int coresConsidered) {
    }

    private final Parameters parameters;

    public V2ContinentCoreField() {
        this(DEFAULT_PARAMETERS);
    }

    public V2ContinentCoreField(Parameters parameters) {
        this.parameters = java.util.Objects.requireNonNull(parameters, "parameters");
    }

    public Parameters parameters() {
        return parameters;
    }

    public Sample sample(long seed, double xBlocks, double zBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        double groupSpacing = parameters.groupSpacingBlocks();
        long cellX = floorCell(xBlocks / groupSpacing);
        long cellZ = floorCell(zBlocks / groupSpacing);

        // Groups differ enormously in size: most are small islands, a few are supercontinents. A
        // uniform lattice of equal round islands reads as an obviously artificial stamp pattern,
        // while the reference has one dominant cluster plus much smaller satellites. A strongly
        // biased scale (hash cubed) gives that imbalance. Big groups reach beyond one cell, so the
        // neighbourhood is 5×5 rather than 3×3.
        double best = Double.NEGATIVE_INFINITY;
        double bestOtherGroup = Double.NEGATIVE_INFINITY;
        long bestGroupX = 0, bestGroupZ = 0;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int considered = 0;
        int slots = 7 * 7 * SLOTS_PER_GROUP;
        double[] margins = new double[slots];
        long[] groups = new long[slots];
        int count = 0;
        // Smooth, world-coordinate growth factor applied to every core radius. Because it comes from
        // noise rather than from the cell index it varies continuously across cell borders.
        double hub = 1.0 + parameters.superClusterBoost() * hubBoost(seed, xBlocks, zBlocks);
        // Reach of one group at scale 1.0. The per-group cut below multiplies by that group's own
        // scale; an earlier version also folded maxGroupScale into this value, so the two
        // multiplied each other and groups were culled at the wrong radius, clipping land with
        // straight edges.
        double baseReach = (parameters.clusterSpreadBlocks() + parameters.coreRadiusMax()) * 1.15;
        for (long dz = -3; dz <= 3; dz++) {
            for (long dx = -3; dx <= 3; dx++) {
                long gx = cellX + dx;
                long gz = cellZ + dz;
                if (hash01(seed, gx, gz, 0x51d3a6f09c24be17L) > parameters.groupChance()) continue;
                double centreX = groupCentreX(seed, gx, gz);
                double centreZ = groupCentreZ(seed, gx, gz);
                // Cell-keyed scale is narrow (steps are small); the smooth hub factor supplies the
                // large-scale variation without introducing cell-border cliffs.
                double scale = groupScale(seed, gx, gz) * hub;
                // No distance cull here. A cull based on the group's own scale is only valid if the
                // scale bounds the whole cluster, and with per-core radius variation it does not —
                // it silently dropped entire regions (25% of sampled points had no group at all).
                // The 7x7 neighbourhood is small enough that visiting every cell is cheap.
                int coreCount = parameters.coresMin()
                        + (int) (hash01(seed, gx, gz, 0x2b7e5d94a1c6f038L)
                        * (parameters.coresMax() - parameters.coresMin() + 1));
                coreCount = Math.min(coreCount, MAX_CORES_PER_GROUP);
                for (int i = 0; i < coreCount; i++) {
                    double radius = (parameters.coreRadiusMin()
                            + (parameters.coreRadiusMax() - parameters.coreRadiusMin())
                            * hash01(seed, gx, gz, 0x3c9f81e27b54d06aL + 83 * i)) * scale;
                    double coreX;
                    double coreZ;
                    if (i == 0) {
                        // A centre core guarantees the cluster has no hole and is connected.
                        coreX = centreX;
                        coreZ = centreZ;
                    } else {
                        // Remaining cores sit on a ring with evenly spaced angles plus a small
                        // jitter. Free-floating placement left gaps between caps, so the union was
                        // far smaller than the cluster's radius and the continent came out
                        // fragmented and undersized; a ring keeps caps overlapping into one mass,
                        // which is what the reference's clustered cores produce.
                        int ring = i - 1;
                        double angle = (ring + 0.5) / (coreCount - 1.0) * Math.PI * 2.0
                                + (hash01(seed, gx, gz, 0x6d2b95e14c8a37f0L + 31 * i) - 0.5) * 0.45;
                        double distance = parameters.clusterSpreadBlocks() * scale
                                * (0.55 + 0.45 * hash01(seed, gx, gz, 0x1a7f3c9d5b2e8046L + 57 * i));
                        coreX = centreX + Math.cos(angle) * distance;
                        coreZ = centreZ + Math.sin(angle) * distance;
                    }
                    double d = Math.hypot(xBlocks - coreX, zBlocks - coreZ);
                    margins[count] = (radius - d) / radius;
                    groups[count] = (gx << 32) ^ (gz & 0xffffffffL);
                    nearestDistance = Math.min(nearestDistance, d);
                    if (margins[count] > best) {
                        best = margins[count];
                        bestGroupX = gx;
                        bestGroupZ = gz;
                    }
                    count++;
                    considered++;
                }
                // Optional micro-continent placed outside the main cluster, like the reference's
                //附属陆块: a small cap far enough away to stay separate.
                if (hash01(seed, gx, gz, 0x9e3779b97f4a7c15L) < parameters.microChance()) {
                    double angle = hash01(seed, gx, gz, 0x7f4a1c93d8b256e0L) * Math.PI * 2.0;
                    // Clear of the cluster: at least spread + largest cap, so a micro never lands
                    // inside its own group's land (the reference rejects cores that sit too close
                    // to existing ones, planet.js.txt:147-149). Otherwise the group strait term
                    // would carve a ring around it.
                    double distance = (parameters.clusterSpreadBlocks() + parameters.coreRadiusMax()
                            + parameters.microRadiusBlocks()
                            * (1.0 + 2.0 * hash01(seed, gx, gz, 0x0f2e6d84b91c7a53L))) * scale;
                    double coreX = centreX + Math.cos(angle) * distance;
                    double coreZ = centreZ + Math.sin(angle) * distance;
                    double d = Math.hypot(xBlocks - coreX, zBlocks - coreZ);
                    double microRadius = parameters.microRadiusBlocks() * scale;
                    margins[count] = (microRadius - d) / microRadius;
                    groups[count] = (gx << 32) ^ (gz & 0xffffffffL) ^ 0x5eedL;
                    nearestDistance = Math.min(nearestDistance, d);
                    if (margins[count] > best) {
                        best = margins[count];
                        bestGroupX = gx;
                        bestGroupZ = gz;
                    }
                    count++;
                    considered++;
                }
                // Island chains: a short arc of small cores outside the cluster, mirroring the
                // reference's separate islet pass (planet.js.txt:158-173). Those are drawn at full
                // resolution because they are smaller than its coarse grid; here they are ordinary
                // cores, which is what lets them survive into the final map as visible islands
                // instead of being cleaned away as specks.
                if (hash01(seed, gx, gz, 0xc1e4f70a92d8365bL) < parameters.chainChance()) {
                    double baseAngle = hash01(seed, gx, gz, 0x8a2f5d13c7e940b6L) * Math.PI * 2.0;
                    double chainDistance = (parameters.clusterSpreadBlocks()
                            + parameters.coreRadiusMax() * 0.9
                            + parameters.microRadiusBlocks() * 2.2) * scale;
                    int islandCount = parameters.chainLengthMin()
                            + (int) (hash01(seed, gx, gz, 0x4d7b90e2a615f38cL)
                            * (parameters.chainLengthMax() - parameters.chainLengthMin() + 1));
                    islandCount = Math.min(islandCount, 8);
                    for (int i = 0; i < islandCount; i++) {
                        double angle = baseAngle + (i - islandCount * 0.5) * 0.32;
                        double radius = parameters.microRadiusBlocks()
                                * (0.55 + 0.5 * hash01(seed, gx, gz, 0x73c1a85e04b9d26fL + 97L * i))
                                * scale;
                        double coreX = centreX + Math.cos(angle) * chainDistance;
                        double coreZ = centreZ + Math.sin(angle) * chainDistance;
                        double d = Math.hypot(xBlocks - coreX, zBlocks - coreZ);
                        margins[count] = (radius - d) / radius;
                        groups[count] = (gx << 32) ^ (gz & 0xffffffffL) ^ 0x15E07L;
                        nearestDistance = Math.min(nearestDistance, d);
                        if (margins[count] > best) {
                            best = margins[count];
                            bestGroupX = gx;
                            bestGroupZ = gz;
                        }
                        count++;
                        considered++;
                    }
                }
            }
        }
        // Best margin from any group other than the dominant one drives the strait term.
        for (int i = 0; i < count; i++) {
            long group = groups[i];
            long bestTag = (bestGroupX << 32) ^ (bestGroupZ & 0xffffffffL);
            if (group != bestTag && margins[i] > bestOtherGroup) bestOtherGroup = margins[i];
        }
        double margin = smoothMaxAll(margins, count);
        // Group strait: where the runner-up group competes with the winner, push the crust down so a
        // sea opens between them. Reference chanDepth 0.85, chanW 0.16.
        if (bestOtherGroup > -0.8) {
            double closeness = 1.0 - smootherstep01(0.0, parameters.channelWidth(),
                    best - bestOtherGroup);
            margin -= parameters.channelDepth() * closeness;
        }
        // Coast noise must only perturb the shoreline, never the interior.
        //
        // Its amplitude is applied to the margin, whose useful range here is roughly -0.3 to +1.0. At
        // the previous 0.42 the noise perturbed 40% of that range, so points far inside a continent
        // were pushed back below sea level — the crust field turned into a sponge of green specks
        // instead of solid land. The reference's coastAmp is small relative to its crust value for
        // exactly this reason. The amplitude is scaled down and gated so it fades out away from the
        // coast, leaving the interior solid.
        double coastWavelength = parameters.coastWaveBlocks();
        // Two octaves only, and the finer one is still 700 blocks. Four octaves reached a 175-block
        // wavelength, which is close to one map cell at overview scale and turned every coastline into
        // a speckled fringe.
        double coastNoise = 0.68 * valueNoise(seed, xBlocks, zBlocks, coastWavelength,
                0x2f8a1c3d5e7b9041L, 0.61)
                + 0.32 * valueNoise(seed, xBlocks, zBlocks, coastWavelength * 0.5,
                0x7c4e2a9b1d6f3085L, -0.33);
        double coastWeight = Math.exp(-Math.abs(margin - parameters.seaThreshold()) / 0.28);
        double perturbed = margin + parameters.coastAmplitude() * coastNoise * coastWeight;
        // Crust value ramps across a wide band centred on the sea-level threshold, matching the
        // reference's smooth(-0.3, 0.3, v - shift) (planet.js.txt:208). The band must also be wide
        // relative to how far margin reaches: core caps are large, so a point deep inside a
        // continent can sit at margin 1.0, far above the threshold. Compressing the whole inland
        // range into the ramp's top would saturate c at 1 and put all land in the highest height
        // band. The ramp below therefore spans the full inland range, which keeps a spread of crust
        // values — the reference's half-green, half-brown land.
        double threshold = parameters.seaThreshold();
        // Fixed wide ramp (0.15 below sea level to 1.05 margin): independent of the threshold, so
        // tuning sea level does not silently re-scale the crust distribution.
        double continental01 = smootherstep(threshold - 0.15, 1.05, perturbed);
        return new Sample(perturbed, continental01, nearestDistance, considered);
    }

    /**
     * Centre coordinate on one axis. {@code cell} must be the cell index of <b>that axis</b> — an
     * earlier version passed {@code gx} for both axes, which collapsed every cluster onto the
     * x = z diagonal and left all other cells empty.
     */
    private double groupCentreCoordinate(long seed, long cellX, long cellZ, long axisCell,
                                         long salt, double spacing) {
        return ((axisCell + 0.5) + hashSigned(seed, cellX, cellZ, salt)
                * parameters.groupJitterFraction()) * spacing;
    }

    /** Convenience pair holder avoided; centres are computed per axis. */
    /**
     * Centre of the group cell containing the given point, in blocks. Preview windows use this to
     * centre themselves on a landmass, matching how the reference's own picture frames its cluster.
     */
    public double[] nearestGroupCentre(long seed, double xBlocks, double zBlocks) {
        requireCoordinates(xBlocks, zBlocks);
        double spacing = parameters.groupSpacingBlocks();
        long gx = floorCell(xBlocks / spacing);
        long gz = floorCell(zBlocks / spacing);
        return new double[]{groupCentreX(seed, gx, gz), groupCentreZ(seed, gx, gz)};
    }

    /**
     * Per-group radius scale.
     *
     * <p>Deliberately narrow. Scale is keyed on the cell index, so it steps at cell borders; a wide
     * range (an earlier version used 0.45–3.6) made neighbouring cells differ by a factor of two or
     * more, which since scale multiplies core radius produced multi-kilometre height cliffs along
     * cell boundaries. Large-scale size variation is instead supplied by the smooth world-coordinate
     * {@link #hubBoost} field.</p>
     */
    private double groupScale(long seed, long gx, long gz) {
        double u = hash01(seed, gx, gz, 0x7a3d91c64e8f2051L);
        return 0.88 + 0.24 * u;
    }

    /**
     * Smooth large-scale size variation, in {@code [0, 1]}.
     *
     * <p>The reference seeds all of its cores inside one small patch of a planet, so they overlap
     * into one continent; reproducing that reading on an infinite plane needs some regions to grow
     * much larger landmasses. This is a world-coordinate noise field rather than a per-cell roll so
     * the growth fades in continuously and cannot tear the map at a cell edge.</p>
     */
    private double hubBoost(long seed, double xBlocks, double zBlocks) {
        double noise = valueNoise(seed, xBlocks, zBlocks, parameters.hubWaveBlocks(),
                0x3f8c21a75e904b6dL, 0.44);
        return smootherstep01(0.0, 1.0, (noise - 0.40) / 0.40);
    }

    private double groupCentreX(long seed, long gx, long gz) {
        return groupCentreCoordinate(seed, gx, gz, gx, 0x4b1d5c7f9a3e2681L,
                parameters.groupSpacingBlocks());
    }

    private double groupCentreZ(long seed, long gx, long gz) {
        return groupCentreCoordinate(seed, gx, gz, gz, 0x8c3f61a2d95b7043L,
                parameters.groupSpacingBlocks());
    }

    /**
     * Smooth maximum over the collected core margins. A plain {@code max} would leave a crease along
     * the equidistant line of two caps — the same class of artifact the project's terrain rules
     * forbid — so neighbours blend over a fixed margin width.
     */
    private static double smoothMaxAll(double[] values, int count) {
        double result = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            double value = values[i];
            if (result == Double.NEGATIVE_INFINITY) {
                result = value;
            } else {
                double difference = result - value;
                result = 0.5 * (result + value)
                        + 0.5 * Math.sqrt(difference * difference + SMOOTH_MAX_BLEND * SMOOTH_MAX_BLEND);
            }
        }
        return result;
    }

    private static double valueNoise(long seed, double xBlocks, double zBlocks,
                                     double wavelength, long salt, double rotation) {
        double cos = Math.cos(rotation);
        double sin = Math.sin(rotation);
        double gridX = (xBlocks * cos - zBlocks * sin) / wavelength;
        double gridZ = (xBlocks * sin + zBlocks * cos) / wavelength;
        long x0 = floorCell(gridX);
        long z0 = floorCell(gridZ);
        double fx = fade(gridX - x0);
        double fz = fade(gridZ - z0);
        double v00 = lattice(seed, x0, z0, salt);
        double v10 = lattice(seed, x0 + 1, z0, salt);
        double v01 = lattice(seed, x0, z0 + 1, salt);
        double v11 = lattice(seed, x0 + 1, z0 + 1, salt);
        return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
    }

    private static double lattice(long seed, long x, long z, long salt) {
        long h = seed ^ salt;
        h ^= mix64(x + 0x632be59bd9b4e019L);
        h ^= Long.rotateLeft(mix64(z + 0x8cb92baa3f3d8dd7L), 27);
        long bits = mix64(h);
        return 2.0 * ((bits >>> 11) / 9007199254740992.0) - 1.0;
    }

    private static double hash01(long seed, long x, long z, long salt) {
        return 0.5 + 0.5 * lattice(seed, x, z, salt);
    }

    private static double hashSigned(long seed, long x, long z, long salt) {
        return lattice(seed, x, z, salt);
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27) * 1L) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double fade(double value) {
        return value * value * value * (value * (value * 6.0 - 15.0) + 10.0);
    }

    private static double smootherstep01(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double smootherstep(double low, double high, double value) {
        return smootherstep01(low, high, value);
    }

    private static double lerp(double start, double end, double amount) {
        return start + (end - start) * amount;
    }

    private static long floorCell(double value) {
        if (!Double.isFinite(value) || value < -MAX_EXACT_COORDINATE + 2.0
                || value > MAX_EXACT_COORDINATE - 2.0) {
            throw new IllegalArgumentException("coordinate exceeds exact continental-core range");
        }
        return (long) Math.floor(value);
    }

    private static void requireCoordinates(double xBlocks, double zBlocks) {
        if (!Double.isFinite(xBlocks) || !Double.isFinite(zBlocks)) {
            throw new IllegalArgumentException("coordinates must be finite");
        }
    }
}
