package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.TreeSceneFactory;
import com.geogenesis.worldgen.surface.visual.TreeBlock;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 树木连通性校验（R004 §3.7 硬约束）：每个树方块都必须能经 6 邻域走到主干原木。
 *
 * <p>覆盖 8 树种 × 4 生长阶段 × 多样本 seed；任何孤立方块（叶或枝）都 FAIL 并以非零退出码
 * 承载结果（避免 Gradle 假成功）。叶块额外检查 {@code leafDistance∈[1,7]} 且距主干可达。</p>
 *
 * <pre>{@code
 * gradlew runTreeConnectivityProbe
 * }</pre>
 */
public final class TreeConnectivityProbe {

    private static final int SAMPLES = 12;

    private TreeConnectivityProbe() {
    }

    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        int trees = 0;
        int badDistance = 0;
        int isolated = 0;
        for (TreeSpecies species : TreeSpecies.values()) {
            for (TreeStage stage : TreeStage.values()) {
                for (int sample = 0; sample < SAMPLES; sample++) {
                    long seed = 0x51ED ^ ((long) sample * 7919L)
                            ^ ((long) stage.ordinal() << 20);
                    TreePlacement tree = TreeSceneFactory.singleTree(species, seed, stage);
                    trees++;
                    int broken = check(tree.blocks());
                    if (broken > 0) {
                        isolated += broken;
                        System.out.println("FAIL " + species + "/" + stage
                                + " seed=" + seed + " isolated=" + broken);
                    }
                    for (TreeBlock b : tree.blocks()) {
                        if (b.isLeaves() && (b.leafDistance() < 1 || b.leafDistance() > 7)) {
                            badDistance++;
                        }
                    }
                }
            }
        }
        System.out.println("trees=" + trees + " isolatedBlocks=" + isolated
                + " badLeafDistance=" + badDistance);
        if (isolated == 0 && badDistance == 0) {
            System.out.println("TREE CONNECTIVITY PASS");
        } else {
            System.out.println("TREE CONNECTIVITY FAIL");
            System.exit(1);
        }
    }

    /** 返回不可达方块数（6 邻域 BFS，从所有主干方块出发）。 */
    private static int check(List<TreeBlock> blocks) {
        Map<Pos, TreeBlock> map = new HashMap<>();
        for (TreeBlock b : blocks) map.put(new Pos(b.x(), b.y(), b.z()), b);
        Map<Pos, Boolean> seen = new HashMap<>();
        ArrayDeque<Pos> queue = new ArrayDeque<>();
        for (TreeBlock b : blocks) {
            if (b.isTrunk()) {
                Pos p = new Pos(b.x(), b.y(), b.z());
                if (seen.putIfAbsent(p, true) == null) queue.add(p);
            }
        }
        Pos[] n = new Pos[6];
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            n[0] = new Pos(p.x() + 1, p.y(), p.z());
            n[1] = new Pos(p.x() - 1, p.y(), p.z());
            n[2] = new Pos(p.x(), p.y() + 1, p.z());
            n[3] = new Pos(p.x(), p.y() - 1, p.z());
            n[4] = new Pos(p.x(), p.y(), p.z() + 1);
            n[5] = new Pos(p.x(), p.y(), p.z() - 1);
            for (Pos np : n) {
                if (map.containsKey(np) && seen.putIfAbsent(np, true) == null) queue.add(np);
            }
        }
        return blocks.size() - seen.size();
    }

    private record Pos(int x, int y, int z) {
    }
}
