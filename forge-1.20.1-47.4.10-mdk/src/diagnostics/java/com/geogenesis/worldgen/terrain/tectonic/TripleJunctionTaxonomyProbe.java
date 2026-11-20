package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.TectonicField;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 阶段三 A：三联点边界构型和俯冲极性诊断。 */
public final class TripleJunctionTaxonomyProbe {

    private static final long SEED = 9139912035078620160L;
    private static final double JUNCTION_EPS = 40.0;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        int size = args.length > 0 ? Integer.parseInt(args[0]) : 701;
        int step = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        int ox = args.length > 2 ? Integer.parseInt(args[2]) : -5600;
        int oz = args.length > 3 ? Integer.parseInt(args[3]) : -5600;
        TectonicField tect = new TectonicField(SEED);
        Map<String, Junction> junctions = scan(tect, size, step, ox, oz);
        File out = new File("build/triple-junction");
        out.mkdirs();
        render(junctions, size, step, ox, oz, new File(out, "junction-taxonomy.png"));
        writeReport(junctions, out);
        System.out.printf(Locale.ROOT, "三联点组合数=%d%n输出 → %s%n",
                junctions.size(), out.getAbsolutePath());
    }

    private static Map<String, Junction> scan(TectonicField tect, int size, int step,
                                               int ox, int oz) {
        Map<String, Junction> result = new LinkedHashMap<>();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double wx = ox + x * (double) step;
                double wz = oz + y * (double) step;
                TectonicField.NeighborDebug[] n = tect.neighborsDebug(wx, wz);
                if (n[2].dist() - n[0].dist() >= JUNCTION_EPS) continue;
                String key = key(n[0], n[1], n[2]);
                result.putIfAbsent(key, build(tect, wx, wz, n));
            }
        }
        return result;
    }

    private static Junction build(TectonicField tect, double wx, double wz,
                                  TectonicField.NeighborDebug[] n) {
        BoundaryPhysics.Result ab = BoundaryPhysics.classifyAt(tect, wx, wz);
        BoundaryPhysics.Result bc = BoundaryPhysics.classify(tect, n[1], n[2]);
        BoundaryPhysics.Result ca = BoundaryPhysics.classify(tect, n[2], n[0]);
        String letters = "" + BoundaryPhysics.edgeLetter(ab)
                + BoundaryPhysics.edgeLetter(bc) + BoundaryPhysics.edgeLetter(ca);
        boolean polarityConflict = hasConflictingSides(ab, bc, ca);
        return new Junction(wx, wz, n[0], n[1], n[2], letters,
                ab, bc, ca, polarityConflict);
    }

    private static boolean hasConflictingSides(BoundaryPhysics.Result... edges) {
        int a = 0;
        int b = 0;
        for (BoundaryPhysics.Result edge : edges) {
            if (edge.subductingSide() == BoundaryPhysics.Side.A) a++;
            if (edge.subductingSide() == BoundaryPhysics.Side.B) b++;
        }
        return a > 0 && b > 0;
    }

    private static void writeReport(Map<String, Junction> junctions, File out) throws Exception {
        StringBuilder text = new StringBuilder();
        text.append("key\twx\twz\tplates\tletters\tregime_ab\tregime_bc\tregime_ca")
                .append("\tside_ab\tside_bc\tside_ca\tconfidence_ab\tconfidence_bc")
                .append("\tconfidence_ca\tpolarity_conflict\n");
        for (Map.Entry<String, Junction> entry : junctions.entrySet()) {
            Junction j = entry.getValue();
            text.append(String.format(Locale.ROOT,
                    "%s\t%.3f\t%.3f\t%d,%d|%d,%d|%d,%d\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%.5f\t%.5f\t%.5f\t%s\n",
                    entry.getKey(), j.wx, j.wz,
                    j.a.cx(), j.a.cz(), j.b.cx(), j.b.cz(), j.c.cx(), j.c.cz(),
                    j.letters, j.ab.regime(), j.bc.regime(), j.ca.regime(),
                    j.ab.subductingSide(), j.bc.subductingSide(), j.ca.subductingSide(),
                    j.ab.polarityConfidence(), j.bc.polarityConfidence(),
                    j.ca.polarityConfidence(), j.polarityConflict));
        }
        Files.writeString(new File(out, "triple-junction.tsv").toPath(),
                text.toString(), StandardCharsets.UTF_8);
    }

    private static void render(Map<String, Junction> junctions, int size, int step,
                               int ox, int oz, File file) throws Exception {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) image.setRGB(x, y, 0x181818);
        }
        for (Junction j : junctions.values()) {
            int x = (int) Math.round((j.wx - ox) / (double) step);
            int y = (int) Math.round((j.wz - oz) / (double) step);
            int color = j.polarityConflict ? 0xFF2020 : lettersColor(j.letters);
            for (int dy = -4; dy <= 4; dy++) {
                for (int dx = -4; dx <= 4; dx++) {
                    if (dx * dx + dy * dy <= 20
                            && x + dx >= 0 && x + dx < size
                            && y + dy >= 0 && y + dy < size) {
                        image.setRGB(x + dx, y + dy, color);
                    }
                }
            }
        }
        ImageIO.write(image, "png", file);
    }

    private static int lettersColor(String letters) {
        int c = 0;
        for (int i = 0; i < letters.length(); i++) c += letters.charAt(i);
        return Color.HSBtoRGB((c % 360) / 360.0f, 0.85f, 0.95f) & 0xFFFFFF;
    }

    private static String key(TectonicField.NeighborDebug... n) {
        long[] values = new long[n.length];
        for (int i = 0; i < n.length; i++) values[i] = pack(n[i].cx(), n[i].cz());
        java.util.Arrays.sort(values);
        return values[0] + "|" + values[1] + "|" + values[2];
    }

    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private record Junction(double wx, double wz,
                            TectonicField.NeighborDebug a,
                            TectonicField.NeighborDebug b,
                            TectonicField.NeighborDebug c,
                            String letters,
                            BoundaryPhysics.Result ab,
                            BoundaryPhysics.Result bc,
                            BoundaryPhysics.Result ca,
                            boolean polarityConflict) {
    }

    private TripleJunctionTaxonomyProbe() {
    }
}
