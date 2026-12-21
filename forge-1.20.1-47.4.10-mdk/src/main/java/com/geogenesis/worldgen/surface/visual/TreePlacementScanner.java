package com.geogenesis.worldgen.surface.visual;

import java.util.ArrayList;
import java.util.List;

/**
 * 树放置扫描器（R004 §3.7）：按世界坐标确定性扫描锚点，产出 {@link TreePlacement}。
 *
 * <p>预览、V1 探针与 MC feature 共用本扫描器 + {@link TreeLayout}，避免两套放置逻辑。
 * {@code margin} 用于跨 chunk：锚点范围外扩，树包围盒与目标范围相交才返回——
 * 两侧 chunk 会各自生成同一棵树并裁到自己的范围，边界不会随机切断。</p>
 */
public final class TreePlacementScanner {

    /** 林团/林窗聚类（与探针早期口径一致）。 */
    public static final double CLUSTER_BASE = 0.55;
    public static final double CLUSTER_AMP = 0.9;
    public static final double CLUSTER_SCALE = 11.0;

    /** 地表采样：越界/无地表返回 {@code null}。 */
    @FunctionalInterface
    public interface GroundSampler {
        SurfaceVisualInput at(int wx, int wz);
    }

    /** 群系采样（R007 §2.5）：返回群系 id 或 null；预览/无群系场景传 null 走气候兜底。 */
    @FunctionalInterface
    public interface BiomeSampler {
        String biomeIdAt(int wx, int wz);
    }

    private TreePlacementScanner() {
    }

    /**
     * @param originX/originZ 目标范围原点（wu）
     * @param cols/rows       目标范围格数
     * @param cellBlocks      单格边长（block）；wu→block 换算只在这里做一次
     * @param margin          锚点外扩格数（跨 chunk 一致用；单窗预览传 0）
     */
    public static List<TreePlacement> scan(int originX, int originZ, int cols, int rows,
                                           double cellBlocks, int margin,
                                           GroundSampler sampler, TreeLayout layout) {
        return scan(originX, originZ, cols, rows, cellBlocks, margin, sampler, null, layout);
    }

    /** 带群系采样的扫描：树态按「群系 + 气候」解析（生产放置用）。 */
    public static List<TreePlacement> scan(int originX, int originZ, int cols, int rows,
                                           double cellBlocks, int margin,
                                           GroundSampler sampler, BiomeSampler biomeSampler,
                                           TreeLayout layout) {
        List<TreePlacement> out = new ArrayList<>();
        int maxX = originX + cols - 1 + margin;
        int maxZ = originZ + rows - 1 + margin;
        int minBX = (int) Math.floor(originX * cellBlocks);
        int minBZ = (int) Math.floor(originZ * cellBlocks);
        int maxBX = (int) Math.floor((originX + cols) * cellBlocks) - 1;
        int maxBZ = (int) Math.floor((originZ + rows) * cellBlocks) - 1;
        for (int wz = originZ - margin; wz <= maxZ; wz++) {
            for (int wx = originX - margin; wx <= maxX; wx++) {
                SurfaceVisualInput ground = sampler.at(wx, wz);
                if (ground == null || !ground.land()) continue;
                double p = layout.density(ground);
                if (!(p > 0.0)) continue;
                String biomeId = biomeSampler == null ? null : biomeSampler.biomeIdAt(wx, wz);
                TreeForm form = layout.selectForm(ground, biomeId, null);
                if (form == null) continue;
                TreeSpecies species = form.palette();
                long seed = TreeGrammar.seed(wx, wz, species);
                double cluster = CLUSTER_BASE + CLUSTER_AMP
                        * VisualNoise.value01(wx, wz, CLUSTER_SCALE, 9);
                if (VisualNoise.hash01(seed) >= p * cluster) continue;
                TreePlacement placement = layout.layout(ground, form, seed);
                // 布局输出是 block 坐标，按 block 范围做相交过滤（不是 wu 范围）。
                if (!placement.intersectsBlocks(minBX, minBZ, maxBX, maxBZ)) continue;
                out.add(placement);
            }
        }
        return out;
    }
}
