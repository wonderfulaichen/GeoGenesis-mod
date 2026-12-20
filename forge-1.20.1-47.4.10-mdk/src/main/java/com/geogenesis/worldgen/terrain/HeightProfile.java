package com.geogenesis.worldgen.terrain;

import java.util.Objects;

/**
 * 世界纵向范围的纯 Java profile。
 *
 * <p>世界边界负责区块可用空间，surface 边界负责自然地表的高度契约。
 * 旧构造器会创建 legacy profile，保持历史高度映射不变。</p>
 */
public record HeightProfile(
        String id,
        int worldMinY,
        int worldMaxY,
        int seaLevelY,
        int surfaceMinY,
        int surfaceMaxY,
        boolean naturalSurfaceBounds) {

    public static final String LEGACY_ID = "legacy-320";
    public static final String V2_ID = "v2-512";

    private static final HeightProfile LEGACY_DEFAULT =
            new HeightProfile(LEGACY_ID, -64, 320, 63, -64, 320, false);
    /**
     * v2：世界 -64..512；自然地表上限 496（留 16 格构建余量）。
     * <p>★ 2026-12-16：陆地斜率改用 512 预算（旧版仍用 legacy 320 预算，
     * 导致 v2 实际峰顶只有约 200–270，与“512 世界 / 峰顶 300+”口径冲突）。</p>
     */
    private static final HeightProfile V2_DEFAULT =
            new HeightProfile(V2_ID, -64, 512, 63, 20, 496, true);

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

    public static HeightProfile legacy() {
        return LEGACY_DEFAULT;
    }

    /** 保留诊断/旧 API 可传入的任意世界边界，同时使用历史映射语义。 */
    public static HeightProfile legacy(int minY, int maxY, int seaLevel) {
        if (minY == -64 && maxY == 320 && seaLevel == 63) return LEGACY_DEFAULT;
        return new HeightProfile(LEGACY_ID, minY, maxY, seaLevel, minY, maxY, false);
    }

    public static HeightProfile v2() {
        return V2_DEFAULT;
    }

    /**
     * 自定义世界纵向设置（新建世界的世界底/顶/海平面/自然地表范围）。
     *
     * <p>与 {@code v2-512} 相同语义：{@code naturalSurfaceBounds=true}，海侧用软收束、
     * 陆侧按当前世界顶部预算；如果数值恰好等于内置 profile，返回规范内置实例，
     * 以保持默认世界的缓存键/产出完全一致。</p>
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
                surfaceMinY, surfaceMaxY, true);
    }

    public static HeightProfile fromId(String id) {
        if (V2_ID.equals(id)) return V2_DEFAULT;
        if (LEGACY_ID.equals(id) || id == null || id.isBlank()) return LEGACY_DEFAULT;
        if (id.startsWith("custom:")) {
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

    public boolean isV2() {
        return V2_ID.equals(id);
    }

    public double clampNaturalSurface(double worldY) {
        if (!Double.isFinite(worldY)) return seaLevelY;
        return Math.max(surfaceMinY, Math.min(surfaceMaxY, worldY));
    }
}
