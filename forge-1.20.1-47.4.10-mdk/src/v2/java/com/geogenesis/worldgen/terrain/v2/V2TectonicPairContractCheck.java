package com.geogenesis.worldgen.terrain.v2;

import com.geogenesis.worldgen.terrain.TectonicField;

import java.util.Locale;

/**
 * Contract check for the unified plate skeleton's read-only pair API.
 *
 * <p>Verifies what the V2 uplift now relies on: deterministic pair sampling, distinct plates,
 * orthonormal normal/tangent, the signed-rate identity, finite/rotationally bounded velocities,
 * and that the default parameters still match the production defaults. It does not assert
 * continuity across Voronoi vertices — this stage still carries the nearest-pair H6 debt.</p>
 */
public final class V2TectonicPairContractCheck {
    private static final long SEED = 12_345L;
    private static final double TOLERANCE = 1.0e-9;

    private V2TectonicPairContractCheck() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        int failures = 0;
        TectonicField production = new TectonicField(SEED);
        failures += checkDefaultParameters(production);
        failures += checkDeterminism(production);
        failures += checkGeometry(production);
        failures += checkRateIdentity(production);
        failures += checkRotationBound(production);
        failures += checkWindowCoverage(production);
        if (failures > 0) {
            System.out.printf(Locale.ROOT, "[V2TectonicPairContractCheck] FAIL (%d)%n", failures);
            System.exit(1);
        }
        System.out.println("[V2TectonicPairContractCheck] PASS");
    }

    private static int checkDefaultParameters(TectonicField field) {
        TectonicField.Parameters parameters = field.parameters();
        boolean same = parameters.plateSpacingWu() == TectonicField.Parameters.DEFAULT.plateSpacingWu()
                && parameters.seedJitter() == TectonicField.Parameters.DEFAULT.seedJitter()
                && parameters.warpAmplitudeWu() == TectonicField.Parameters.DEFAULT.warpAmplitudeWu()
                && parameters.warpWavelengthWu() == TectonicField.Parameters.DEFAULT.warpWavelengthWu()
                && parameters.angularFraction() == TectonicField.Parameters.DEFAULT.angularFraction()
                && parameters.searchRadius() == TectonicField.Parameters.DEFAULT.searchRadius()
                && parameters.layoutMode() == TectonicField.Parameters.DEFAULT.layoutMode();
        return report("defaults", same, parameters.toString());
    }

    private static int checkDeterminism(TectonicField field) {
        double[] xs = {-12_345.5, 0.0, 777.25, 9_999.125, -45_678.5};
        double[] zs = {8_888.75, -333.5, 12_345.0, -7_777.0, 3_210.5};
        for (int i = 0; i < xs.length; i++) {
            TectonicField.PairSample a = field.samplePair(xs[i], zs[i]);
            TectonicField.PairSample b = field.samplePair(xs[i], zs[i]);
            if (a == null || b == null) return report("determinism", false, "null pair at " + i);
            if (a.first().id() != b.first().id() || a.second().id() != b.second().id()
                    || Math.abs(a.distRawWu() - b.distRawWu()) > TOLERANCE
                    || Math.abs(a.signedNormalRate() - b.signedNormalRate()) > TOLERANCE) {
                return report("determinism", false, "mismatch at " + xs[i] + "," + zs[i]);
            }
        }
        return report("determinism", true, xs.length + " points");
    }

    private static int checkGeometry(TectonicField field) {
        TectonicField.PairSample pair = field.samplePair(123.5, -456.25);
        if (pair == null) return report("geometry", false, "null pair");
        double nLen = Math.hypot(pair.normalX(), pair.normalZ());
        double tLen = Math.hypot(pair.tangentX(), pair.tangentZ());
        double dot = pair.normalX() * pair.tangentX() + pair.normalZ() * pair.tangentZ();
        boolean ok = Math.abs(nLen - 1.0) < 1.0e-9 && Math.abs(tLen - 1.0) < 1.0e-9
                && Math.abs(dot) < 1.0e-9 && pair.distRawWu() >= 0.0
                && pair.first().id() != pair.second().id();
        return report("geometry", ok,
                "|n|=" + nLen + " |t|=" + tLen + " n_dot_t=" + dot);
    }

    private static int checkRateIdentity(TectonicField field) {
        double[] xs = {-500.0, 0.0, 500.0, 2_600.0, 7_777.0};
        double[] zs = {400.0, -900.0, 1_300.0, -2_000.0, 3_333.0};
        double worst = 0.0;
        for (int i = 0; i < xs.length; i++) {
            TectonicField.PairSample pair = field.samplePair(xs[i], zs[i]);
            if (pair == null) continue;
            double vrx = pair.first().velocityX() - pair.second().velocityX();
            double vrz = pair.first().velocityZ() - pair.second().velocityZ();
            double normal = vrx * pair.normalX() + vrz * pair.normalZ();
            double shear = vrx * pair.tangentX() + vrz * pair.tangentZ();
            worst = Math.max(worst, Math.abs(normal - pair.signedNormalRate()));
            worst = Math.max(worst, Math.abs(shear - pair.signedShear()));
        }
        return report("rate-identity", worst <= TOLERANCE, "worst=" + worst);
    }

    private static int checkRotationBound(TectonicField production) {
        TectonicField rotated = new TectonicField(SEED,
                com.geogenesis.worldgen.terrain.TerrainParams.defaults(),
                new TectonicField.Parameters(1_300.0, 0.7, 500.0, 1000.0, 0.6, 1));
        double bound = (1.0 + 3.0 * 0.6) * TectonicField.MOTION_SPEED_MAX + 1.0e-9;
        double worst = 0.0;
        for (int gz = -3; gz <= 3; gz++) {
            for (int gx = -3; gx <= 3; gx++) {
                TectonicField.PairSample pair = rotated.samplePair(gx * 600.0, gz * 600.0);
                if (pair == null) continue;
                worst = Math.max(worst, Math.hypot(pair.first().velocityX(),
                        pair.first().velocityZ()));
                worst = Math.max(worst, Math.hypot(pair.second().velocityX(),
                        pair.second().velocityZ()));
            }
        }
        return report("rotation-bound", worst <= bound,
                "worst=" + worst + " bound=" + bound);
    }

    private static int checkWindowCoverage(TectonicField field) {
        int pairs = 0;
        for (int gz = -4; gz <= 4; gz++) {
            for (int gx = -4; gx <= 4; gx++) {
                if (field.samplePair(gx * 900.0, gz * 900.0) != null) pairs++;
            }
        }
        return report("coverage", pairs >= 40, pairs + "/81 pairs");
    }

    private static int report(String label, boolean passed, String detail) {
        System.out.printf(Locale.ROOT, "[V2TectonicPairContractCheck] %-16s %s (%s)%n",
                label, passed ? "PASS" : "FAIL", detail);
        return passed ? 0 : 1;
    }
}
