package com.geogenesis.worldgen.surface.visual;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 树放置扫描器（R004 §3.7）：确定性全局邻域竞争 + 冠幅感知最小树距。
 *
 * <p>旧实现按 wu 格独立抽概率，候选之间互不排斥 ⇒ 相邻格同时出树时树干只隔 ~2 blocks、
 * 树冠却 10~16 blocks，出现严重重叠与团块。现改为<b>确定性优先级 + 最小间距贪心选择</b>：
 * 所有候选的优先级只由世界坐标与 seed 决定，彼此无依赖 ⇒ 任意 chunk 扫描同一候选集得到同一入选集，
 * 跨 chunk 一致且不产生无树带；入选后再按<b>锚点唯一归属</b>过滤到目标方块范围。</p>
 */
public final class TreePlacementScanner {

    /** 林团/林窗聚类（与探针早期口径一致）。 */
    public static final double CLUSTER_BASE = 0.55;
    public static final double CLUSTER_AMP = 0.9;
    public static final double CLUSTER_SCALE = 11.0;

    /** 最小中心距系数（乘平均冠幅）：保证树冠只有边缘轻触/少量重叠，主干不会挤成一团。 */
    private static final double MIN_DISTANCE_FACTOR = 1.25;
    /** 最小间距绝对下限（MC blocks）：即便小树/幼树也不贴干。 */
    private static final double MIN_DISTANCE_FLOOR_BLOCKS = 4.5;
    /** 邻域搜索最大半径（MC blocks）：需覆盖最大冠幅形态的对间距离。 */
    private static final double MAX_SEARCH_RADIUS_BLOCKS = 16.0;
    private static final int BUCKET_BLOCKS = 16;

    private record Candidate(TreePlacement placement, double priority, double minDist) {
    }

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
        double cb = cellBlocks > 0 ? cellBlocks : 1.0;
        int searchMarginWu = (int) Math.ceil(MAX_SEARCH_RADIUS_BLOCKS / cb) + 1;
        int extMargin = Math.max(margin, searchMarginWu);
        int minBX = (int) Math.floor(originX * cb);
        int minBZ = (int) Math.floor(originZ * cb);
        int maxBX = (int) Math.floor((originX + cols) * cb) - 1;
        int maxBZ = (int) Math.floor((originZ + rows) * cb) - 1;

        List<Candidate> candidates = collectCandidates(
                originX - extMargin, originZ - extMargin, cols + 2 * extMargin, rows + 2 * extMargin,
                cb, sampler, biomeSampler, layout);
        // 全局确定性优先级排序（值唯一或坐标决胜 ⇒ 与扫描窗口/chunk 顺序无关）。
        candidates.sort((a, b) -> {
            int c = Double.compare(b.priority(), a.priority());
            if (c != 0) return c;
            c = Integer.compare(a.placement().anchorBlockX(), b.placement().anchorBlockX());
            return c != 0 ? c : Integer.compare(a.placement().anchorBlockZ(), b.placement().anchorBlockZ());
        });

        Map<Long, List<Candidate>> acceptedBuckets = new HashMap<>();
        List<TreePlacement> out = new ArrayList<>();
        for (Candidate c : candidates) {
            if (isTooClose(c, acceptedBuckets)) continue;
            addToBucket(c, acceptedBuckets);
            int ax = c.placement().anchorBlockX(), az = c.placement().anchorBlockZ();
            // 锚点归属唯一 chunk/窗口（树冠可跨边界，但只由锚点所属者放置一次）。
            if (ax >= minBX && ax <= maxBX && az >= minBZ && az <= maxBZ) {
                out.add(c.placement());
            }
        }
        return out;
    }

    private static List<Candidate> collectCandidates(int originX, int originZ, int cols, int rows,
                                                     double cellBlocks, GroundSampler sampler,
                                                     BiomeSampler biomeSampler, TreeLayout layout) {
        List<Candidate> out = new ArrayList<>();
        int maxX = originX + cols - 1, maxZ = originZ + rows - 1;
        for (int wz = originZ; wz <= maxZ; wz++) {
            for (int wx = originX; wx <= maxX; wx++) {
                SurfaceVisualInput ground = sampler.at(wx, wz);
                if (ground == null) continue;
                String biomeId = biomeSampler == null ? null : biomeSampler.biomeIdAt(wx, wz);
                TreeForm form = layout.selectForm(ground, biomeId, null);
                if (form == null) continue;
                if (!ground.land() && form.maxShallowWaterDepth() <= 0.0) continue;
                double p = layout.density(ground, form);
                if (!(p > 0.0)) continue;
                TreeSpecies species = form.palette();
                long seed = TreeGrammar.seed(wx, wz, species);
                double cluster = CLUSTER_BASE + CLUSTER_AMP * VisualNoise.value01(wx, wz, CLUSTER_SCALE, 9);
                if (VisualNoise.hash01(seed) >= p * cluster) continue;
                TreePlacement placement = layout.layout(ground, form, seed);
                double minDist = Math.max(MIN_DISTANCE_FLOOR_BLOCKS,
                        form.canopyRadius() * MIN_DISTANCE_FACTOR);
                double priority = VisualNoise.hash01(seed ^ 0x5DEECE66DL) * 0.99 + (cluster - CLUSTER_BASE) * 0.01;
                out.add(new Candidate(placement, priority, minDist));
            }
        }
        return out;
    }

    private static boolean isTooClose(Candidate c, Map<Long, List<Candidate>> buckets) {
        int ax = c.placement().anchorBlockX(), az = c.placement().anchorBlockZ();
        int bx0 = Math.floorDiv(ax - BUCKET_BLOCKS, BUCKET_BLOCKS);
        int bx1 = Math.floorDiv(ax + BUCKET_BLOCKS, BUCKET_BLOCKS);
        int bz0 = Math.floorDiv(az - BUCKET_BLOCKS, BUCKET_BLOCKS);
        int bz1 = Math.floorDiv(az + BUCKET_BLOCKS, BUCKET_BLOCKS);
        for (int bz = bz0; bz <= bz1; bz++) {
            for (int bx = bx0; bx <= bx1; bx++) {
                List<Candidate> list = buckets.get(((long) bx << 32) ^ (bz & 0xFFFFFFFFL));
                if (list == null) continue;
                for (Candidate o : list) {
                    double dx = ax - o.placement().anchorBlockX();
                    double dz = az - o.placement().anchorBlockZ();
                    double limit = Math.max(c.minDist(), o.minDist());
                    if (dx * dx + dz * dz < limit * limit) return true;
                }
            }
        }
        return false;
    }

    private static void addToBucket(Candidate c, Map<Long, List<Candidate>> buckets) {
        int ax = c.placement().anchorBlockX(), az = c.placement().anchorBlockZ();
        long key = ((long) Math.floorDiv(ax, BUCKET_BLOCKS) << 32) ^ (Math.floorDiv(az, BUCKET_BLOCKS) & 0xFFFFFFFFL);
        buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(c);
    }
}
