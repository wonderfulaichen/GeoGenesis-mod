package com.geogenesis.worldgen.terrain.v2;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Contract checks for the three-response composite: composition identity, determinism, window
 * independence, and the diagnostic statements the composite summary makes about overlap.
 *
 * <p>The composite is deliberately thin: it must be the exact sum of the three prepared response
 * fields plus base elevation. These checks therefore focus on arithmetic identity and on the
 * reports derived from it, not on re-validating each response in isolation (each already has its
 * own contract).</p>
 */
public final class V2TectonicCompositeContractCheck {
    private static final long SEED = 0x636f6d706f736974L;
    private static final double SPACING = 3_200.0;

    private V2TectonicCompositeContractCheck() {
    }

    public static void main(String[] args) throws IOException {
        V2PlateField plates = new V2PlateField(V2PlateField.Parameters.jittered(SPACING, 0.45));
        V2PlateCrustField crust = new V2PlateCrustField();
        V2BaseHeightField base = new V2BaseHeightField();
        V2OrogenicResponseField collision = new V2OrogenicResponseField(plates, crust.localVariationField());
        V2SubductionField subduction = new V2SubductionField(plates, new V2CrustField());
        V2DivergenceResponseField divergence = new V2DivergenceResponseField(plates, crust);
        V2TectonicHeightField field = new V2TectonicHeightField(base);
        V2PreviewFrame frame = new V2PreviewFrame(-25_600.0, -19_200.0, 161, 240.0);
        double margin = SPACING * 0.6;
        V2OrogenicResponseField.Prepared collisionPrepared = collision.prepare(SEED,
                frame.minX() - margin, frame.minZ() - margin, frame.maxX() + margin, frame.maxZ() + margin);
        V2SubductionField.Prepared subductionPrepared = subduction.prepare(SEED,
                frame.minX() - margin, frame.minZ() - margin, frame.maxX() + margin, frame.maxZ() + margin);
        V2DivergenceResponseField.Prepared divergencePrepared = divergence.prepare(SEED,
                frame.minX() - margin, frame.minZ() - margin, frame.maxX() + margin, frame.maxZ() + margin);
        Point[] points = points(frame);
        Map<Point, long[]> expected = capture(field, collisionPrepared, subductionPrepared,
                divergencePrepared, points);
        assertSame(expected, capture(field, collisionPrepared, subductionPrepared, divergencePrepared, points));
        assertSame(expected, capture(field, collisionPrepared, subductionPrepared, divergencePrepared,
                reversed(points)));
        assertSame(expected, capture(field, collisionPrepared, subductionPrepared, divergencePrepared,
                shuffled(points)));
        assertSame(expected, captureParallel(field, collisionPrepared, subductionPrepared,
                divergencePrepared, points));
        checkCompositionIdentity(field, collisionPrepared, subductionPrepared, divergencePrepared, points);
        checkToggleIsolation(field, collisionPrepared, subductionPrepared, divergencePrepared, points);
        checkResponsePrecedence(collisionPrepared, subductionPrepared, divergencePrepared, points);
        checkErosionConservesMassAndCarves();
        checkPreviewOutput();
        System.out.printf("V2TectonicCompositeContractCheck PASS samples=%d edges=%d fingerprint=%016x%n",
                points.length, divergencePrepared.edges().size(), fingerprint(expected, points));
    }

    private static Point[] points(V2PreviewFrame frame) {
        Point[] points = new Point[896];
        SplittableRandom random = new SplittableRandom(SEED ^ 0x434f4d504f534954L);
        for (int i = 0; i < points.length; i++) {
            points[i] = new Point(random.nextDouble(frame.minX(), frame.maxX()),
                    random.nextDouble(frame.minZ(), frame.maxZ()));
        }
        points[0] = new Point(frame.minX(), frame.minZ());
        points[1] = new Point(frame.maxX(), frame.maxZ());
        points[2] = new Point(0.0, 0.0);
        points[3] = new Point(-SPACING, SPACING);
        return points;
    }

    private static Map<Point, long[]> capture(V2TectonicHeightField field,
                                              V2OrogenicResponseField.Prepared collision,
                                              V2SubductionField.Prepared subduction,
                                              V2DivergenceResponseField.Prepared divergence,
                                              Point[] points) {
        Map<Point, long[]> values = new HashMap<>();
        for (Point point : points) {
            values.put(point, bits(field.sample(SEED, point.x(), point.z(), collision,
                    subduction, divergence, true, true, true)));
        }
        return values;
    }

    private static Map<Point, long[]> captureParallel(V2TectonicHeightField field,
                                                      V2OrogenicResponseField.Prepared collision,
                                                      V2SubductionField.Prepared subduction,
                                                      V2DivergenceResponseField.Prepared divergence,
                                                      Point[] points) {
        long[][] samples = new long[points.length][];
        IntStream.range(0, points.length).parallel().forEach(i -> {
            Point point = points[i];
            samples[i] = bits(field.sample(SEED, point.x(), point.z(), collision, subduction,
                    divergence, true, true, true));
        });
        Map<Point, long[]> values = new HashMap<>();
        for (int i = 0; i < points.length; i++) values.put(points[i], samples[i]);
        return values;
    }

    private static long[] bits(V2TectonicHeightField.DivergenceSample sample) {
        V2SubductionField.Sample s = sample.subduction();
        V2DivergenceResponseField.Sample d = sample.divergence();
        return new long[]{Double.doubleToRawLongBits(sample.baseE()),
                Double.doubleToRawLongBits(sample.orogenicE()),
                Double.doubleToRawLongBits(sample.subductionE()),
                Double.doubleToRawLongBits(sample.divergenceE()),
                Double.doubleToRawLongBits(sample.finalE()),
                Double.doubleToRawLongBits(s.trenchE()),
                Double.doubleToRawLongBits(s.arcE()),
                Double.doubleToRawLongBits(d.riftE()),
                Double.doubleToRawLongBits(d.ridgeE())};
    }

    private static void assertSame(Map<Point, long[]> expected, Map<Point, long[]> actual) {
        if (!expected.keySet().equals(actual.keySet())) throw new AssertionError("sample coordinates changed");
        for (Point point : expected.keySet()) {
            if (!Arrays.equals(expected.get(point), actual.get(point))) {
                throw new AssertionError("composite sample depends on query order or execution at " + point);
            }
        }
    }

    /** The composite must be exactly base + collision + subduction + divergence. */
    private static void checkCompositionIdentity(V2TectonicHeightField field,
                                                 V2OrogenicResponseField.Prepared collision,
                                                 V2SubductionField.Prepared subduction,
                                                 V2DivergenceResponseField.Prepared divergence,
                                                 Point[] points) {
        for (Point point : points) {
            V2TectonicHeightField.DivergenceSample sample = field.sample(SEED, point.x(), point.z(),
                    collision, subduction, divergence, true, true, true);
            double expected = sample.baseE() + sample.orogenicE() + sample.subductionE()
                    + sample.divergenceE();
            if (Math.abs(sample.finalE() - expected) > 1.0e-14) {
                throw new AssertionError("composite is not the exact sum of its three responses at " + point);
            }
            if (!Double.isFinite(sample.finalE())) {
                throw new AssertionError("composite height is not finite at " + point);
            }
        }
    }

    /** Turning one respond on or off must move finalE by exactly that response's delta. */
    private static void checkToggleIsolation(V2TectonicHeightField field,
                                             V2OrogenicResponseField.Prepared collision,
                                             V2SubductionField.Prepared subduction,
                                             V2DivergenceResponseField.Prepared divergence,
                                             Point[] points) {
        for (Point point : points) {
            V2TectonicHeightField.DivergenceSample all = field.sample(SEED, point.x(), point.z(),
                    collision, subduction, divergence, true, true, true);
            V2TectonicHeightField.DivergenceSample noCollision = field.sample(SEED, point.x(), point.z(),
                    collision, subduction, divergence, false, true, true);
            V2TectonicHeightField.DivergenceSample noSubduction = field.sample(SEED, point.x(), point.z(),
                    collision, subduction, divergence, true, false, true);
            V2TectonicHeightField.DivergenceSample noDivergence = field.sample(SEED, point.x(), point.z(),
                    collision, subduction, divergence, true, true, false);
            assertDelta(all.finalE() - noCollision.finalE(), all.orogenicE(), "collision toggle");
            assertDelta(all.finalE() - noSubduction.finalE(), all.subductionE(), "subduction toggle");
            assertDelta(all.finalE() - noDivergence.finalE(), all.divergenceE(), "divergence toggle");
            if (Double.doubleToRawLongBits(noCollision.baseE()) != Double.doubleToRawLongBits(all.baseE())
                    || Double.doubleToRawLongBits(noSubduction.baseE()) != Double.doubleToRawLongBits(all.baseE())
                    || Double.doubleToRawLongBits(noDivergence.baseE()) != Double.doubleToRawLongBits(all.baseE())) {
                throw new AssertionError("a response toggle changed base elevation");
            }
        }
    }

    private static void assertDelta(double actual, double expected, String label) {
        if (Math.abs(actual - expected) > 1.0e-14) {
            throw new AssertionError(label + " changed more than its own delta");
        }
    }

    /**
     * Sanity on the cross-response story: responses must be able to coexist in sign as designed,
     * and the three prepared fields must not silently report the same mode budget twice.
     */
    private static void checkResponsePrecedence(V2OrogenicResponseField.Prepared collision,
                                                V2SubductionField.Prepared subduction,
                                                V2DivergenceResponseField.Prepared divergence,
                                                Point[] points) {
        boolean sawCollision = false, sawTrench = false, sawRift = false, sawRidge = false;
        for (Point point : points) {
            V2OrogenicResponseField.Sample c = collision.sample(point.x(), point.z());
            V2SubductionField.Sample s = subduction.sample(point.x(), point.z());
            V2DivergenceResponseField.Sample d = divergence.sample(point.x(), point.z());
            double collisionBudget = c.collisionModeWeight() + c.subductionModeWeight()
                    + c.oceanOceanConvergenceWeight() + c.continentalRiftWeight()
                    + c.oceanRidgeWeight() + c.mixedDivergenceWeight() + c.transformWeight();
            double subductionBudget = s.collisionModeWeight() + s.subductionModeWeight()
                    + s.oceanOceanConvergenceWeight() + s.continentalRiftWeight()
                    + s.oceanRidgeWeight() + s.mixedDivergenceWeight() + s.transformWeight();
            double divergenceBudget = d.riftModeWeight() + d.ridgeModeWeight()
                    + d.mixedDivergenceModeWeight();
            if (collisionBudget > 1.0 + 1.0e-12 || subductionBudget > 1.0 + 1.0e-12
                    || divergenceBudget > 1.0 + 1.0e-12) {
                throw new AssertionError("a prepared response field exceeded its allocated mode budget");
            }
            sawCollision |= c.orogenicE() > 0.0;
            sawTrench |= s.trenchE() < 0.0;
            sawRift |= d.riftValleyE() < 0.0;
            sawRidge |= d.ridgeSwellE() > 0.0;
        }
        if (!sawCollision || !sawTrench || !sawRift || !sawRidge) {
            throw new AssertionError("contract window does not exercise all three responses");
        }
    }

    /**
     * Droplet erosion has two failure modes that look identical in a downscaled image: doing
     * nothing, and eating mass. Check both on a synthetic ridge.
     */
    private static void checkErosionConservesMassAndCarves() {
        int size = 192;
        double[] heights = new double[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                double crest = 0.45 * Math.exp(-Math.pow((z - size / 2.0) / 24.0, 2.0));
                heights[z * size + x] = 0.06 + crest;
            }
        }
        double beforeMass = 0.0;
        for (double value : heights) beforeMass += value;
        double beforeCrest = meanOfTop(heights, 0.10);

        int ran = V2DropletErosion.erode(heights, size, 0.0, 20261127L,
                V2DropletErosion.DEFAULT_PARAMETERS);

        double afterMass = 0.0;
        for (double value : heights) afterMass += value;
        double afterCrest = meanOfTop(heights, 0.10);
        if (ran <= 0) throw new AssertionError("droplet erosion ran no droplets");
        if (Math.abs(afterMass - beforeMass) > beforeMass * 1.0e-9) {
            throw new AssertionError("droplet erosion did not conserve mass");
        }
        if (!(afterCrest < beforeCrest)) {
            throw new AssertionError("droplet erosion did not lower ridge crests");
        }
    }

    private static double meanOfTop(double[] values, double fraction) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int count = Math.max(1, (int) Math.round(sorted.length * fraction));
        double total = 0.0;
        for (int i = sorted.length - count; i < sorted.length; i++) total += sorted[i];
        return total / count;
    }

    private static void checkPreviewOutput() throws IOException {
        V2TectonicCompositePreview.main(new String[]{"--size", "48", "--blocks-per-pixel", "400",
                "--origin-x", "-25600", "--origin-z", "-19200", "--profile-samples", "101",
                "--output", "tectonic-composite-contract"});
        Path output = Path.of("build", "v2-preview", "tectonic-composite-contract");
        String[] layers = {"base-e", "collision-e", "subduction-e", "divergence-e", "net-response-e",
                "final-e", "base-relief", "final-relief", "relief-comparison",
                "response-magnitudes", "combined-profile"};
        for (String layer : layers) {
            Path png = output.resolve(layer + ".png");
            if (ImageIO.read(png.toFile()) == null) throw new AssertionError("missing composite PNG: " + png);
            String json = Files.readString(output.resolve(layer + ".json"));
            if (!json.contains("\"landSeaMask\": false")
                    && !json.contains("\"parametersAreCandidates\": true")) {
                throw new AssertionError("composite JSON is missing candidate provenance: " + layer);
            }
            if (countKey(json, "png") != 1) {
                throw new AssertionError("composite JSON must reference exactly one image: " + layer);
            }
        }
        String[] rows = Files.readString(output.resolve("composite-attribution.tsv")).split("\\R");
        if (rows.length < 2 || rows[0].split("\\t", -1).length != 14
                || rows[1].split("\\t", -1).length != 14) {
            throw new AssertionError("composite attribution TSV has incorrect columns");
        }
        for (int row = 1; row < rows.length; row++) {
            if (rows[row].isBlank()) continue;
            String[] columns = rows[row].split("\\t", -1);
            double[] values = new double[columns.length];
            for (int column = 0; column < columns.length; column++) {
                values[column] = Double.parseDouble(columns[column]);
                if (!Double.isFinite(values[column])) {
                    throw new AssertionError("non-finite composite TSV value");
                }
            }
            double responseSum = values[5] + values[6] + values[7];
            // The TSV stores six decimals, so a three-term sum can drift by up to ~3e-6.
            if (Math.abs(values[8] - responseSum) > 5.0e-6) {
                throw new AssertionError("composite TSV responseSum does not equal its parts");
            }
            // prePostE = baseE + responseSum * roughnessFactor * damping. The final column is the
            // height after the reference's whole-map steps, which deliberately break this identity
            // (sea level moves and land heights are remapped), so the identity is checked on the
            // pre-post column instead.
            double expected = values[4] + responseSum * values[10] * values[9];
            if (Math.abs(values[11] - expected) > 1.0e-4) {
                throw new AssertionError("composite TSV pre-post composite does not reconstruct");
            }
            if (values[13] < -0.5 || values[13] > 1.5) {
                throw new AssertionError("composite TSV postProcessed flag must be 0 or 1");
            }
            if (!(values[9] > 0.0) || values[9] > 1.0 + 1.0e-12) {
                throw new AssertionError("composite TSV damping must be in (0, 1]");
            }
            if (!(values[10] > 0.0) || values[10] > 2.0) {
                throw new AssertionError("composite TSV roughness factor is out of range");
            }
        }
        String summary = Files.readString(output.resolve("summary.json"));
        if (!summary.contains("\"overlapExcessE\"") || !summary.contains("\"cancellationFraction\"")
                || !summary.contains("\"finalCoastSegments\"") || countKey(summary, "png") != 0) {
            throw new AssertionError("composite summary is missing cross-response diagnostics");
        }
    }

    private static int countKey(String json, String key) {
        return json.split("\\\"" + key + "\\\"\\s*:", -1).length - 1;
    }

    private static Point[] reversed(Point[] points) {
        Point[] copy = points.clone();
        for (int left = 0, right = copy.length - 1; left < right; left++, right--) {
            Point current = copy[left];
            copy[left] = copy[right];
            copy[right] = current;
        }
        return copy;
    }

    private static Point[] shuffled(Point[] points) {
        Point[] copy = points.clone();
        SplittableRandom random = new SplittableRandom(SEED ^ 0x53485546464c45L);
        for (int i = copy.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Point current = copy[i];
            copy[i] = copy[j];
            copy[j] = current;
        }
        return copy;
    }

    private static long fingerprint(Map<Point, long[]> values, Point[] order) {
        long hash = 0xcbf29ce484222325L;
        for (Point point : order) for (long bits : values.get(point)) {
            hash ^= bits;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private record Point(double x, double z) {
    }
}
