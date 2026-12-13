package com.geogenesis.worldgen.surface.visual;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 树叶 {@code distance} 统一计算（R004 §3.7）：同格去重（原木优先）+ 6 邻域 BFS + 超距裁剪。
 *
 * <p>静态骨架与生长式布局共用；保证预览与 MC feature 的落叶行为一致
 * （{@code distance} 1..7、{@code persistent=false}）。</p>
 */
public final class LeafDistances {

    /** MC 树叶 decay 的最大距离（原版 {@code LeavesBlock} 上限）。 */
    public static final int MAX = 7;

    private LeafDistances() {
    }

    public static List<TreeBlock> assign(List<TreeBlock> raw) {
        Map<Pos, TreeBlock> merged = new LinkedHashMap<>();
        for (TreeBlock b : raw) {
            Pos p = new Pos(b.x(), b.y(), b.z());
            TreeBlock prev = merged.get(p);
            if (prev == null || (!prev.isTrunk() && b.isTrunk())) merged.put(p, b);
        }
        Map<Pos, Integer> dist = new LinkedHashMap<>();
        ArrayDeque<Pos> queue = new ArrayDeque<>();
        for (Map.Entry<Pos, TreeBlock> e : merged.entrySet()) {
            if (e.getValue().isTrunk()) {
                dist.put(e.getKey(), 0);
                queue.add(e.getKey());
            }
        }
        Pos[] neighbors = new Pos[6];
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            int d = dist.get(p);
            if (d >= MAX) continue;
            for (int i = 0; i < 6; i++) neighbors[i] = step(p, i);
            for (Pos np : neighbors) {
                if (!merged.containsKey(np) || dist.containsKey(np)) continue;
                dist.put(np, d + 1);
                queue.add(np);
            }
        }
        List<TreeBlock> out = new ArrayList<>(merged.size());
        for (Map.Entry<Pos, TreeBlock> e : merged.entrySet()) {
            TreeBlock b = e.getValue();
            int d = dist.getOrDefault(e.getKey(), -1);
            if (b.isTrunk()) {
                out.add(b);
            } else if (d >= 1 && d <= MAX) {
                out.add(new TreeBlock(b.x(), b.y(), b.z(), b.block(), b.axis(), d));
            }
            // d == -1（不连原木）或 > MAX：删除，避免落块后叶子自 decay。
        }
        return out;
    }

    private static Pos step(Pos p, int dir) {
        return switch (dir) {
            case 0 -> new Pos(p.x() + 1, p.y(), p.z());
            case 1 -> new Pos(p.x() - 1, p.y(), p.z());
            case 2 -> new Pos(p.x(), p.y() + 1, p.z());
            case 3 -> new Pos(p.x(), p.y() - 1, p.z());
            case 4 -> new Pos(p.x(), p.y(), p.z() + 1);
            default -> new Pos(p.x(), p.y(), p.z() - 1);
        };
    }

    private record Pos(int x, int y, int z) {
    }
}
