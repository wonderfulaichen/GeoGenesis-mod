package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.CrustPropertyField;
import com.geogenesis.worldgen.terrain.TectonicField;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 阶段三 A：板块材料与俯冲极性诊断，不改变生产高度。 */
public final class SubductionPolarityProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 701;
        int step = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        int ox = args.length > 2 ? Integer.parseInt(args[2]) : -5600;
        int oz = args.length > 3 ? Integer.parseInt(args[3]) : -5600;
        File out = new File("build/subduction");
        out.mkdirs();
        com.geogenesis.worldgen.terrain.TerrainParams params =
                com.geogenesis.worldgen.terrain.TerrainParams.defaults();
        TectonicField tect = new TectonicField(SEED, params);
        CrustPropertyField crust = new CrustPropertyField(SEED, params);
        ResultGrid grid = scan(tect, crust, size, step, ox, oz);
        writeImages(grid, out);
        writeReport(grid, out, ox, oz, step);
        printSummary(grid.regimes);
        System.out.printf(Locale.ROOT, "输出 → %s%n", out.getAbsolutePath());
    }

    private static ResultGrid scan(TectonicField tect, CrustPropertyField crust,
                                  int size, int step, int ox, int oz) {
        int[][] regime = new int[size][size];
        double[][] continental = new double[size][size];
        double[][] age = new double[size][size];
        double[][] confidence = new double[size][size];
        double[][] sinkingDelta = new double[size][size];
        List<Row> rows = new ArrayList<>();
        Map<BoundaryPhysics.Regime, Integer> regimes =
                new EnumMap<>(BoundaryPhysics.Regime.class);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double wx = ox + x * (double) step;
                double wz = oz + y * (double) step;
                TectonicField.NeighborDebug[] n = tect.neighborsDebug(wx, wz);
                CrustPropertyField.Sample m = crust.sample(wx, wz);
                continental[y][x] = m.continental01();
                age[y][x] = m.age01();
                BoundaryPhysics.Result r = BoundaryPhysics.classifyAt(tect, wx, wz);
                confidence[y][x] = r.polarityConfidence();
                sinkingDelta[y][x] = r.sinkingA() - r.sinkingB();
                regime[y][x] = r.regime().ordinal();
                regimes.merge(r.regime(), 1, Integer::sum);
                if (r.regime() != BoundaryPhysics.Regime.INTERIOR) {
                    CrustPropertyField.Sample ma = crust.sample(n[0].sx(), n[0].sz());
                    CrustPropertyField.Sample mb = crust.sample(n[1].sx(), n[1].sz());
                    rows.add(new Row(wx, wz, n[0], n[1], ma, mb, r));
                }
            }
        }
        return new ResultGrid(regime, continental, age, confidence, sinkingDelta, rows, regimes);
    }

    private static void writeImages(ResultGrid g, File out) throws Exception {
        gray(g.continental, new File(out, "plate-continental.png"));
        gray(g.age, new File(out, "plate-age.png"));
        gray(g.confidence, new File(out, "polarity-confidence.png"));
        signed(g.sinkingDelta, new File(out, "sinking-material-delta.png"));
        BufferedImage regime = new BufferedImage(g.regime[0].length, g.regime.length,
                BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < g.regime.length; y++) {
            for (int x = 0; x < g.regime[y].length; x++) {
                regime.setRGB(x, y, regimeColor(g.regime[y][x]));
            }
        }
        ImageIO.write(regime, "png", new File(out, "boundary-regime.png"));
    }

    private static void writeReport(ResultGrid g, File out, int ox, int oz, int step)
            throws Exception {
        StringBuilder text = new StringBuilder();
        text.append("wx\twz\ta_cx\ta_cz\tb_cx\tb_cz\ta_cont\tb_cont\ta_age\tb_age")
                .append("\tnormal\ttangent\tconv\tdiv\ttransform\tcollision\tocean_cont")
                .append("\tocean_ocean\tsink_a\tsink_b\tside\tconfidence\tarc\ttrench\tregime\n");
        for (Row row : g.rows) {
            CrustPropertyField.Sample ma = row.material;
            CrustPropertyField.Sample mb = row.otherMaterial;
            BoundaryPhysics.Result r = row.result;
            text.append(String.format(Locale.ROOT,
                    "%.3f\t%.3f\t%d\t%d\t%d\t%d\t%.5f\t%.5f\t%.5f\t%.5f\t"
                            + "%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%.5f\t%s\t%.5f\t%.5f\t%.5f\t%s\n",
                    row.wx, row.wz, row.a.cx(), row.a.cz(), row.b.cx(), row.b.cz(),
                    ma.continental01(), mb.continental01(), ma.age01(), mb.age01(),
                    r.normalRate(), r.tangentialRate(), r.convergence(), r.divergence(),
                    r.transform(), r.collisionScore(), r.oceanContinentScore(),
                    r.oceanOceanScore(), r.sinkingA(), r.sinkingB(), r.subductingSide(),
                    r.polarityConfidence(), r.arcScore(), r.trenchScore(), r.regime()));
        }
        Files.writeString(new File(out, "subduction.tsv").toPath(), text.toString(),
                StandardCharsets.UTF_8);
        Files.writeString(new File(out, "metadata.txt").toPath(),
                String.format(Locale.ROOT, "seed=%d origin=%d,%d step=%d size=%d%n",
                        SEED, ox, oz, step, g.regime.length), StandardCharsets.UTF_8);
    }

    private static void printSummary(Map<BoundaryPhysics.Regime, Integer> regimes) {
        System.out.println("=== SubductionPolarityProbe ===");
        for (BoundaryPhysics.Regime regime : BoundaryPhysics.Regime.values()) {
            System.out.printf(Locale.ROOT, "%s=%d%n", regime, regimes.getOrDefault(regime, 0));
        }
    }

    private static void gray(double[][] values, File file) throws Exception {
        BufferedImage image = new BufferedImage(values[0].length, values.length,
                BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < values.length; y++) {
            for (int x = 0; x < values[y].length; x++) {
                int g = (int) Math.round(255.0 * clamp01(values[y][x]));
                image.setRGB(x, y, new Color(g, g, g).getRGB());
            }
        }
        ImageIO.write(image, "png", file);
    }

    private static void signed(double[][] values, File file) throws Exception {
        BufferedImage image = new BufferedImage(values[0].length, values.length,
                BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < values.length; y++) {
            for (int x = 0; x < values[y].length; x++) {
                double v = Math.max(-1.0, Math.min(1.0, values[y][x]));
                int red = (int) Math.round(255.0 * Math.max(0.0, v));
                int blue = (int) Math.round(255.0 * Math.max(0.0, -v));
                image.setRGB(x, y, new Color(red, 32, blue).getRGB());
            }
        }
        ImageIO.write(image, "png", file);
    }

    private static int regimeColor(int ordinal) {
        BoundaryPhysics.Regime[] values = BoundaryPhysics.Regime.values();
        if (ordinal < 0 || ordinal >= values.length) return 0x202020;
        return switch (values[ordinal]) {
            case INTERIOR -> 0x202020;
            case DIVERGENT -> 0x2855D9;
            case TRANSFORM -> 0x00A9A9;
            case CONTINENT_COLLISION -> 0xD13A28;
            case OCEAN_CONTINENT_SUBDUCTION -> 0xE17C24;
            case OCEAN_OCEAN_SUBDUCTION -> 0xB12AA8;
            case AMBIGUOUS_CONVERGENCE -> 0x8A8A8A;
        };
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : (value > 1.0 ? 1.0 : value);
    }

    private record ResultGrid(int[][] regime, double[][] continental, double[][] age,
                              double[][] confidence, double[][] sinkingDelta,
                              List<Row> rows,
                              Map<BoundaryPhysics.Regime, Integer> regimes) {
    }

    private record Row(double wx, double wz, TectonicField.NeighborDebug a,
                       TectonicField.NeighborDebug b,
                       CrustPropertyField.Sample material,
                       CrustPropertyField.Sample otherMaterial,
                       BoundaryPhysics.Result result) {
    }

    private SubductionPolarityProbe() {
    }
}
