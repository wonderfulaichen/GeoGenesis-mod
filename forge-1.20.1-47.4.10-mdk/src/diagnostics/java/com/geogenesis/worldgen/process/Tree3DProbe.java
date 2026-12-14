package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.SoftRenderer;
import com.geogenesis.client.preview.tree3d.TreeSceneFactory;
import com.geogenesis.client.preview.tree3d.VoxelScene;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.surface.visual.TreeGrammar;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * R004 V2A 单树 3D 软渲染探针：不启动 MC，直接用契约层生成代表树种的环绕视角。
 *
 * <pre>{@code
 * gradlew runTree3DProbe                 # 4 树种 × MATURE 4 视角 + OAK 四阶段对比
 * gradlew runTree3DProbe -PprobeArgs=OAK,OLD
 * }</pre>
 */
public final class Tree3DProbe {

    private static final int SIZE = 480;

    private Tree3DProbe() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String[] a = args.length == 1 && args[0].contains(",") ? args[0].split(",") : args;
        TreeSpecies only = a.length >= 1 && !a[0].isBlank()
                ? TreeSpecies.valueOf(a[0].trim().toUpperCase(Locale.ROOT)) : null;
        TreeStage stage = a.length >= 2 && !a[1].isBlank()
                ? TreeStage.valueOf(a[1].trim().toUpperCase(Locale.ROOT)) : TreeStage.MATURE;
        TreeSpecies[] all = {TreeSpecies.OAK, TreeSpecies.SPRUCE,
                TreeSpecies.JUNGLE, TreeSpecies.ACACIA};
        File out = ProbePaths.outputDir("build/tree3d");
        StringBuilder summary = new StringBuilder();
        int totalFaces = 0;
        for (TreeSpecies sp : all) {
            if (only != null && only != sp) continue;
            TreePlacement tree = TreeSceneFactory.singleTree(sp,
                    TreeGrammar.seed(0, 0, sp), stage);
            totalFaces += renderTree(tree, out, sp.name().toLowerCase(Locale.ROOT)
                    + "_" + stage.name().toLowerCase(Locale.ROOT), 4, summary);
        }
        if (only == null && stage == TreeStage.MATURE) {
            // 阶段对比：同一树种（OAK）四阶段各一张，便于检查年龄差异。
            for (TreeStage st : TreeStage.values()) {
                TreePlacement tree = TreeSceneFactory.singleTree(TreeSpecies.OAK,
                        TreeGrammar.seed(0, 0, TreeSpecies.OAK), st);
                totalFaces += renderTree(tree, out,
                        "oak_stage_" + st.name().toLowerCase(Locale.ROOT), 1, summary);
            }
        }
        if (only == null) {
            selfCheck(out, summary);
        }
        summary.append(String.format(Locale.ROOT, "totalFaces=%d%n", totalFaces));
        Files.writeString(out.toPath().resolve("summary.txt"), summary.toString());
        System.out.print(summary);
        System.out.println("TREE 3D PASS");
    }

    private static int renderTree(TreePlacement tree, File out, String prefix,
                                  int views, StringBuilder summary) throws Exception {
        VoxelScene scene = TreeSceneFactory.scene(tree);
        int[] b = TreeSceneFactory.bounds(tree);
        double cx = (b[0] + b[3]) / 2.0;
        double cy = (b[1] + b[4]) / 2.0;
        double cz = (b[2] + b[5]) / 2.0;
        double distance = TreeSceneFactory.autoDistance(b);
        int faces = 0;
        for (int i = 0; i < views; i++) {
            double yaw = 30.0 + i * 90.0;
            SoftRenderer.Result r = SoftRenderer.render(scene, SoftRenderer.Camera.orbit(
                    cx, cy, cz, SIZE, yaw, 22.0, distance));
            ImageIO.write(r.image(), "png", new File(out, "tree_" + prefix + "_" + i + ".png"));
            faces = r.faces();
            summary.append(String.format(Locale.ROOT,
                    "%s view=%d blocks=%d faces=%d tris=%d%n",
                    prefix, i, scene.size(), r.faces(), r.triangles()));
        }
        summary.append(String.format(Locale.ROOT,
                "%s stage=%s height=%d canopy=%.1f log=%d leaf=%d%n",
                prefix, tree.stage(), tree.stats().height(), tree.stats().canopyRadius(),
                tree.stats().logBlocks(), tree.stats().leafBlocks()));
        return faces;
    }

    /** 拾取 / 剖切 / 正交自检：不依赖 UI，直接验证运行层新能力。 */
    private static void selfCheck(File out, StringBuilder summary) throws Exception {
        TreePlacement tree = TreeSceneFactory.singleTree(TreeSpecies.OAK,
                TreeGrammar.seed(0, 0, TreeSpecies.OAK), TreeStage.MATURE);
        VoxelScene scene = TreeSceneFactory.scene(tree);
        int[] b = TreeSceneFactory.bounds(tree);
        double cx = (b[0] + b[3]) / 2.0;
        double cy = (b[1] + b[4]) / 2.0;
        double cz = (b[2] + b[5]) / 2.0;
        SoftRenderer.Camera cam = SoftRenderer.Camera.orbit(
                cx, cy, cz, SIZE, 30.0, 22.0, TreeSceneFactory.autoDistance(b));
        SoftRenderer.Hit hit = SoftRenderer.pick(scene, cam, SIZE / 2.0, SIZE / 2.0);
        if (hit == null) {
            summary.append("pickCenter=MISS\n");
        } else {
            summary.append(String.format(Locale.ROOT, "pickCenter=(%d,%d,%d) tag=%s d=%.2f%n",
                    hit.x(), hit.y(), hit.z(),
                    scene.tagAt(hit.x(), hit.y(), hit.z()), hit.distance()));
        }
        int hits = 0;
        for (int i = 0; i < 25; i++) {
            double px = SIZE * (0.2 + 0.6 * (i % 5) / 4.0);
            double py = SIZE * (0.2 + 0.6 * (i / 5) / 4.0);
            if (SoftRenderer.pick(scene, cam, px, py) != null) hits++;
        }
        summary.append(String.format(Locale.ROOT, "pickGridHits=%d/25%n", hits));
        SoftRenderer.Result full = SoftRenderer.render(scene, cam);
        SoftRenderer.ClipBox clip = SoftRenderer.ClipBox.fromTo(
                b[0], b[1], b[2], (b[0] + b[3]) / 2, b[4], b[5]);
        SoftRenderer.Result cut = SoftRenderer.render(scene, cam, clip);
        summary.append(String.format(Locale.ROOT,
                "clip fullFaces=%d cutFaces=%d%n", full.faces(), cut.faces()));
        SoftRenderer.Result ortho = SoftRenderer.render(scene, cam.withOrtho(true));
        summary.append(String.format(Locale.ROOT, "orthoFaces=%d%n", ortho.faces()));
        ImageIO.write(cut.image(), "png", new File(out, "tree_oak_clip.png"));
        ImageIO.write(ortho.image(), "png", new File(out, "tree_oak_ortho.png"));
    }
}
