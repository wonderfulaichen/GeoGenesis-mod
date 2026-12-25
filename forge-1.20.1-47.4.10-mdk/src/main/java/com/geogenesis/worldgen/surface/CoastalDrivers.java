package com.geogenesis.worldgen.surface;

import com.geogenesis.worldgen.terrain.TerrainScale;

/**
 * W4a 海岸只读驱动场：从现有共享环境派生 {@code waveEnergy} / {@code shoreWetness}。
 *
 * <p><b>不是独立海岸模块</b>（R009 §一）：不写目标高度、不塑形、不建海岸类型、不设平行
 * 权威；只把“波浪能量 / 海岸湿润”作为连续 [0,1] 环境输入写进 {@link SurfaceTile}，供现有
 * 水蚀/风蚀在各自既有管线里消费。无全局统计、无最近邻配对，只用局地函数与有界半径采样。</p>
 *
 * <p>水陆判别固定读 <b>B 场</b>（侵蚀前高度，经 {@link SeaField} 取值）：开敞度与近海程度
 * 是区域尺度属性，用 B 保证同一世界点在任意 tile 里取值一致；格子自身高度由调用方给出
 * ——{@link SurfaceTile} 用 post-delta 地形（风蚀阶段），水蚀核用 B 高度（侵蚀前阶段）。</p>
 *
 * <p><b>阈值契约（2026-12-25 批次 B-4）</b>：e/block 阈值统一取
 * {@link TerrainScale}（{@code SEA_SOFT_E}/{@code SHORE_BAND_BLOCKS}）；本类只保留
 * 无量纲权重与采样半径（wu，见各常量注释），不再内联裸数字阈值。</p>
 */
public final class CoastalDrivers {
    /** B 场高度取值（双线性，世界 wu 坐标）；只用于判断水陆，不参与地形。 */
    @FunctionalInterface
    public interface SeaField {
        double eAt(double x, double z);
    }

    /**
     * 局部开敞度采样：16 方向 × 4 半径（wu）与半径权重。最远 36wu（≤ 提取 halo 40wu，
     * 落在 owner 四周 49wu 缓冲内）；各向平均水陆占比 ⇒ 湾内低、开敞海岸/海面高。
     */
    private static final double[] OPEN_DIST = {6.0, 14.0, 24.0, 36.0};
    private static final double[] OPEN_WEIGHT = {0.15, 0.25, 0.30, 0.30};
    private static final double[] OPEN_DX = new double[16];
    private static final double[] OPEN_DZ = new double[16];
    static {
        for (int d = 0; d < 16; d++) {
            double ang = d * (Math.PI / 8.0);
            OPEN_DX[d] = Math.cos(ang);
            OPEN_DZ[d] = Math.sin(ang);
        }
    }
    private static final double OPEN_LO = 0.04, OPEN_HI = 0.45;
    /** 风浪启动风速（归一化 0..1）的 smoothstep 区间。 */
    private static final double WIND_LO = 0.10, WIND_HI = 0.65;
    /** 水陆判别软带（e 单位），避免二值海岸线产生阶跃；数值统一登记在 {@link TerrainScale}。 */
    private static final double SEA_SOFT = TerrainScale.SEA_SOFT_E;
    /** 近海采样：8 方向 × 2 半径（wu）与权重；最远 9wu。 */
    private static final double[] PROX_DIST = {4.0, 9.0};
    private static final double[] PROX_WEIGHT = {0.70, 0.30};
    private static final double PROX_NORM = 1.0 + 8.0 * (PROX_WEIGHT[0] + PROX_WEIGHT[1]);
    private static final double[] PROX_DX = new double[8];
    private static final double[] PROX_DZ = new double[8];
    static {
        for (int d = 0; d < 8; d++) {
            double ang = d * (Math.PI / 4.0);
            PROX_DX[d] = Math.cos(ang);
            PROX_DZ[d] = Math.sin(ang);
        }
    }
    private static final double NEAR_SEA_LO = 0.04, NEAR_SEA_HI = 0.40;
    /** 湿岸高度带（block）：海平面上下多少格内渐隐；数值统一登记在 {@link TerrainScale}。 */
    private static final double SHORE_BAND_BLOCKS = TerrainScale.SHORE_BAND_BLOCKS;

    private CoastalDrivers() { }

    /**
     * 为整个 tile 派生并写入两个只读驱动量。
     *
     * @param tile 已填好 groundY/groundE/wind 的共享环境
     * @param seaE 海平面 e
     * @param seaY 海平面世界 Y（block）
     * @param sea  B 场高度取值（双线性；返回侵蚀前 e）
     */
    public static void derive(SurfaceTile tile, double seaE, double seaY, SeaField sea) {
        int n = tile.size(), ox = tile.originX(), oz = tile.originZ();
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int wx = ox + i, wz = oz + j;
                tile.setWaveEnergy(wx, wz, waveEnergy(tile.windX(wx, wz), tile.windZ(wx, wz),
                        wx, wz, seaE, sea));
                tile.setShoreWetness(wx, wz, shoreWetness(tile.groundY(wx, wz), seaY,
                        wx, wz, seaE, sea));
            }
        }
    }

    /** 波能 = 风速因子 × 局部开敞度（各向水陆占比；与风向无关，背风岸也有涌浪底能）。 */
    public static double waveEnergy(double vx, double vz, int wx, int wz, double seaE,
                                    SeaField sea) {
        double speed = Math.hypot(vx, vz);
        if (!(speed > 1e-12)) return 0.0;
        double wind = smoothstep(WIND_LO, WIND_HI, speed);
        if (!(wind > 0.0)) return 0.0;
        double open = 0.0;
        for (int d = 0; d < OPEN_DX.length; d++) {
            for (int r = 0; r < OPEN_DIST.length; r++) {
                double e = sea.eAt(wx + OPEN_DX[d] * OPEN_DIST[r],
                        wz + OPEN_DZ[d] * OPEN_DIST[r]);
                open += OPEN_WEIGHT[r] * waterness(e, seaE);
            }
        }
        open /= OPEN_DX.length;
        return clamp01(wind * smoothstep(OPEN_LO, OPEN_HI, open));
    }

    /**
     * 海岸湿润 = 近海程度 × 海平面高度带；海面浅水与低岸同时覆盖。
     *
     * @param groundY 该格地面世界 Y（block；SurfaceTile 用 post-delta，水蚀核用 B）
     */
    public static double shoreWetness(double groundY, double seaY, int wx, int wz,
                                      double seaE, SeaField sea) {
        double prox = waterness(sea.eAt(wx, wz), seaE);
        for (int d = 0; d < 8; d++) {
            for (int r = 0; r < PROX_DIST.length; r++) {
                double e = sea.eAt(wx + PROX_DX[d] * PROX_DIST[r],
                        wz + PROX_DZ[d] * PROX_DIST[r]);
                prox += PROX_WEIGHT[r] * waterness(e, seaE);
            }
        }
        prox /= PROX_NORM;
        double nearSea = smoothstep(NEAR_SEA_LO, NEAR_SEA_HI, prox);
        if (!(nearSea > 0.0)) return 0.0;
        double band = 1.0 - smoothstep(0.0, SHORE_BAND_BLOCKS,
                Math.abs(groundY - seaY));
        if (!(band > 0.0)) return 0.0;
        return clamp01(band * nearSea);
    }

    /** 水陆软判别：e 低于海平面软带 → 1（水），高于 → 0（陆）。 */
    private static double waterness(double e, double seaE) {
        return 1.0 - smoothstep(seaE - SEA_SOFT, seaE + SEA_SOFT, e);
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }

    private static double smoothstep(double a, double b, double x) {
        if (b <= a) return x < a ? 0.0 : 1.0;
        double t = (x - a) / (b - a);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }
}
