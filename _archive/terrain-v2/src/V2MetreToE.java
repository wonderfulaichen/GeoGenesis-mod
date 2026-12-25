package com.geogenesis.worldgen.terrain.v2;

/**
 * 参考米制高度 → 生产 e 的唯一映射（2026-12-02 用户裁定）。
 *
 * <p><b>为什么必须映射、不能直接除常数</b>：参考地形的陆海不对称——陆地峰约 4500 m，
 * 海深可达 7358 m 以上；生产 {@code HeightCurve} 同样不对称（海侧 127 格/e、陆侧按
 * {@code peakHeightFraction} 缩放），两者不能共用一个比例。若直接 {@code e = m / 1000}，
 * 山脉会被压平或海洋被拉爆。</p>
 *
 * <p><b>裁定口径</b>（依据 2026-12-02 影子采样，见 R002 §10.1）：</p>
 * <ul>
 *   <li>陆地：4500 m → e = 0.92。保留参考的“低平原 + 长尾高山”，峰顶在生产
 *       {@code HeightCurve} 下约 Y=205~212（当前配置），不进软钳制区。</li>
 *   <li>海洋：7358 m → e = −0.55。海洋中位数约 Y=21、最深约 Y=7，与现行生产海洋
 *       量级接近；不按参考的 1:1 深海比例继续加深。</li>
 * </ul>
 *
 * <p><b>硬约束</b>：{@code toE(0) == 0}。海岸线必须继续由最终高度过零产生，映射不允许
 * 平移零点；因此两个分支都是过原点的比例映射，不做任何 offset。超界输入钳到
 * {@code [-1, +1]}，保证生产 {@link com.geogenesis.worldgen.terrain.HeightCurve}
 * 不会收到越界 e。</p>
 *
 * <p>⚠ 这里的 4500 / 7358 / 0.92 / 0.55 是<b>游戏尺度裁定值</b>，不是地质常数，
 * 也不是参考项目原样；改动必须同步更新 R002 并重跑影子采样。</p>
 */
public final class V2MetreToE {
    /** 参考陆地峰值（米），tile 后处理的分位表上限。 */
    public static final double LAND_PEAK_M = 4500.0;
    /** 陆地峰值对应的 e；留出生产软钳制余量。 */
    public static final double LAND_PEAK_E = 0.92;
    /** 参考海洋参考深度（米）。 */
    public static final double SEA_DEPTH_M = 7358.0;
    /** 海洋参考深度对应的 e（用户裁定：压到 55%）。 */
    public static final double SEA_DEPTH_E = 0.55;

    private V2MetreToE() {
    }

    /**
     * 把参考米制高度换算成生产 e。
     *
     * @param metres 参考地形高度（米，0 = 海平面）
     * @return e ∈ [-1, +1]，0 = 海平面
     */
    public static double toE(double metres) {
        if (!Double.isFinite(metres)) {
            throw new IllegalArgumentException("metres must be finite");
        }
        if (metres >= 0.0) {
            return Math.min(1.0, metres / LAND_PEAK_M * LAND_PEAK_E);
        }
        return Math.max(-1.0, metres / SEA_DEPTH_M * SEA_DEPTH_E);
    }

    /** 反向换算：供诊断/对拍使用；e 越界时钳位。 */
    public static double toMetres(double e) {
        if (!Double.isFinite(e)) {
            throw new IllegalArgumentException("e must be finite");
        }
        if (e >= 0.0) {
            return Math.min(1.0, e) / LAND_PEAK_E * LAND_PEAK_M;
        }
        return Math.max(-1.0, e) / SEA_DEPTH_E * SEA_DEPTH_M;
    }
}
