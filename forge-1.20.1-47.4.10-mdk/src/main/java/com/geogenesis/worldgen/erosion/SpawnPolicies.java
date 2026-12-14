package com.geogenesis.worldgen.erosion;

/**
 * {@link SpawnPolicy} 的内置实现。全部无状态或不可变，可安全跨线程共享。
 */
public final class SpawnPolicies {

    private SpawnPolicies() { }

    /** 全保留、权重 1 —— 未引入策略前的逐位行为。 */
    private static final SpawnPolicy PASS = (scale, iteration, gx, gz, ctx) -> 1f;

    public static SpawnPolicy passThrough() {
        return PASS;
    }

    /**
     * 等概率留样：只作用于一个尺度，保留概率 q，权重 1/q。
     * 与密度/门控 hash 使用不同盐，且只读世界坐标 ⇒ tile 无关。
     */
    public static SpawnPolicy uniformKeep(float q, int scale) {
        if (!(q > 0f) || q >= 1f) return PASS;
        return new UniformKeep(q, scale);
    }

    /** `geogenesis.spawnKeepC` 的兼容入口：q=1 时为直通。 */
    public static SpawnPolicy fromKeep(float q, int scale) {
        return uniformKeep(q, scale);
    }

    /**
     * 厚风化层分层：Phase 0 实测（4 tile）风化层 &gt;{@code THICK_E} 的滴占 54% 笔刷格、
     * 只贡献 30% 毛侵蚀，效率约为薄层的 1/2.7（C/M/F 一致）。只对 C/M/F 生效，XS 不动。
     *
     * @param thickKeep 厚层保留概率 (0,1)；1 = 直通
     */
    public static SpawnPolicy regolithStratified(float thickKeep) {
        if (!(thickKeep > 0f) || thickKeep >= 1f) return PASS;
        return new RegolithStratified(thickKeep);
    }

    /** 厚层阈值（e）：Phase 0 分布的自然断点在 0.001e（≈0.24 块）。 */
    public static final float THICK_E = 0.001f;

    private record RegolithStratified(float thickKeep) implements SpawnPolicy {
        @Override
        public boolean needsContext() {
            return true;
        }

        @Override
        public float keepProbability(int scale, int iteration, int gx, int gz, Context context) {
            if (scale == 3 || context == null) return 1f;
            return context.regolithThickness() >= THICK_E ? thickKeep : 1f;
        }
    }

    private record UniformKeep(float q, int scale) implements SpawnPolicy {
        @Override
        public float keepProbability(int scale, int iteration, int gx, int gz, Context context) {
            return scale == this.scale ? q : 1f;
        }
    }
}
