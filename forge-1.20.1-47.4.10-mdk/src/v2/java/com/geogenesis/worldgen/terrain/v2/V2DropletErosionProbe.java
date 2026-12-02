package com.geogenesis.worldgen.terrain.v2;

/**
 * Standalone check that {@link V2DropletErosion} conserves mass and carves channels.
 *
 * <p>Two independent properties matter and they fail differently:</p>
 * <ul>
 *   <li><b>Mass conservation</b>: a droplet must put back what it picked up, or repeated runs eat
 *       the terrain. Checked as total-sum drift.</li>
 *   <li><b>Channel carving</b>: a working pass lowers ridge crests and cuts narrow valleys, which
 *       shows up as a lower peak and a heavier low tail — <i>not</i> as higher mean roughness. An
 *       earlier version scored "rougher" while only pitting the surface, hence the separate
 *       crest and trough measurements below.</li>
 * </ul>
 */
public final class V2DropletErosionProbe {
    private V2DropletErosionProbe() {
    }

    public static void main(String[] args) {
        int size = 256;
        double[] heights = ridge(size);
        double beforeMass = sum(heights);
        double beforeCrest = meanOfTop(heights, 0.10);
        double beforePits = meanOfBottom(heights, 0.10);

        int ran = V2DropletErosion.erode(heights, size, 0.0, 20261127L,
                V2DropletErosion.DEFAULT_PARAMETERS);

        double afterMass = sum(heights);
        double afterCrest = meanOfTop(heights, 0.10);
        double afterPits = meanOfBottom(heights, 0.10);
        System.out.printf("droplets run  = %d%n", ran);
        System.out.printf("mass   before=%.6f after=%.6f drift=%.8f%n",
                beforeMass, afterMass, afterMass - beforeMass);
        System.out.printf("crest  before=%.6f after=%.6f drop=%.6f%n",
                beforeCrest, afterCrest, beforeCrest - afterCrest);
        System.out.printf("pits   before=%.6f after=%.6f change=%.6f%n",
                beforePits, afterPits, afterPits - beforePits);

        boolean conserved = Math.abs(afterMass - beforeMass) < beforeMass * 1.0e-9;
        boolean crestLowered = afterCrest < beforeCrest;
        if (!conserved) throw new AssertionError("erosion did not conserve mass");
        if (!crestLowered) throw new AssertionError("erosion did not lower ridge crests");
        System.out.println("V2DropletErosionProbe PASS");
    }

    /** A long ridge over a gentle plain: carving must show along the crest. */
    private static double[] ridge(int size) {
        double[] heights = new double[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                double crest = 0.45 * Math.exp(-Math.pow((z - 128) / 30.0, 2.0));
                double texture = 0.01 * Math.sin(x * 0.21) * Math.cos(z * 0.17);
                heights[z * size + x] = 0.06 + crest + texture;
            }
        }
        return heights;
    }

    private static double sum(double[] values) {
        double total = 0.0;
        for (double value : values) total += value;
        return total;
    }

    /** Mean of the highest fraction of values; a proxy for ridge crests. */
    private static double meanOfTop(double[] values, double fraction) {
        double[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        int count = Math.max(1, (int) Math.round(sorted.length * fraction));
        double total = 0.0;
        for (int i = sorted.length - count; i < sorted.length; i++) total += sorted[i];
        return total / count;
    }

    /** Mean of the lowest fraction of values; a proxy for valley floors. */
    private static double meanOfBottom(double[] values, double fraction) {
        double[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        int count = Math.max(1, (int) Math.round(sorted.length * fraction));
        double total = 0.0;
        for (int i = 0; i < count; i++) total += sorted[i];
        return total / count;
    }
}
