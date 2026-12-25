package com.geogenesis.worldgen.terrain;

import java.util.Objects;

/**
 * 世界纵向范围的纯 Java profile。
 *
 * <p>世界边界负责区块可用空间，surface 边界负责自然地表的高度契约。
 * 所有 profile 统一使用 V2 自然地表高度映射（海岸斜率连续积分、接近上下界连续收束）。</p>
 */
public record HeightProfile(
        String id,
        int worldMinY,
        int worldMaxY,
        int seaLevelY,
        int surfaceMinY,
        int surfaceMaxY) {

    public static final String V2_ID = "v2-512";

    /**
     * v2：世界 -64..512；自然地表上限 496（留 16 格构建余量）。
     */
    private static final HeightProfile V2_DEFAULT =
            new HeightProfile(V2_ID, -64, 512, 63, 20, 496);

    public HeightProfile {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || worldMaxY <= worldMinY || surfaceMaxY <= surfaceMinY
                || seaLevelY < surfaceMinY || seaLevelY > surfaceMaxY) {
            throw new IllegalArgumentException("invalid height profile: " + id);
        }
        if (surfaceMinY < worldMinY || surfaceMaxY > worldMaxY) {
            throw new IllegalArgumentException("surface bounds outside world bounds: " + id);
        }
    }

    public static HeightProfile v2() {
        return V2_DEFAULT;
    }

    /**
     * 以给定世界边界构造 profile，surface 取世界边界。
     * 仅用于诊断/测试的便利构造；生产世界纵向范围由 {@code WorldHeightSettings} 派生。
     */
    public static HeightProfile range(int worldMinY, int worldMaxY, int seaLevelY) {
        return custom(worldMinY, worldMaxY, seaLevelY, worldMinY, worldMaxY);
    }

    /**
     * 自定义世界纵向设置（世界底/顶/海平面/自然地表范围）。
     *
     * <p>如果数值恰好等于内置 profile，返回规范内置实例，以保持默认世界的缓存键/产出完全一致。</p>
     */
    public static HeightProfile custom(int worldMinY, int worldMaxY, int seaLevelY,
                                       int surfaceMinY, int surfaceMaxY) {
        if (worldMinY == V2_DEFAULT.worldMinY && worldMaxY == V2_DEFAULT.worldMaxY
                && seaLevelY == V2_DEFAULT.seaLevelY
                && surfaceMinY == V2_DEFAULT.surfaceMinY
                && surfaceMaxY == V2_DEFAULT.surfaceMaxY) {
            return V2_DEFAULT;
        }
        String id = "custom:" + worldMinY + ":" + worldMaxY + ":" + seaLevelY
                + ":" + surfaceMinY + ":" + surfaceMaxY;
        return new HeightProfile(id, worldMinY, worldMaxY, seaLevelY,
                surfaceMinY, surfaceMaxY);
    }

    public static HeightProfile fromId(String id) {
        if (V2_ID.equals(id)) return V2_DEFAULT;
        if (id != null && id.startsWith("custom:")) {
            String[] p = id.split(":", -1);
            if (p.length == 6) {
                try {
                    return custom(Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                            Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]));
                } catch (NumberFormatException ignored) {
                    // fall through to explicit error
                }
            }
        }
        throw new IllegalArgumentException("Unknown GeoGenesis height profile: " + id);
    }

    public double clampNaturalSurface(double worldY) {
        if (!Double.isFinite(worldY)) return seaLevelY;
        return Math.max(surfaceMinY, Math.min(surfaceMaxY, worldY));
    }
}
