package com.geogenesis.worldgen.hydrology.model;

import com.geogenesis.worldgen.hydrology.model.DeterministicSkeleton.Shaped;

import java.util.ArrayList;
import java.util.List;

/**
 * W2 后半：低坡宽谷段的中心线侧移（有界蛇曲）。
 *
 * <p><b>为什么需要它</b>：生产骨架的 meander 振幅只有 0.6 块（当初为消除折线感、不是造蛇曲）
 * ⇒ W2 的凹凸岸断面不对称只有 0.1~0.2 块的量级，看不见。参考 Meandering-rivers 的核心
 * 是<b>中心线迁移</b>（不让逐格偏移），这里按同一思路在<b>折线几何</b>上加一条有界的
 * 沿弧长正弦侧移：</p>
 *
 * <p><b>约束（对齐 R003 W2 节）</b></p>
 * <ol>
 *   <li><b>端点钉死</b>：源头、汇口（JOIN）、河口/湖口都在折线端点上 ⇒ 侧移在两端
 *       {@link #FADE} 块内平滑渐隐，端点坐标<b>逐位不变</b>；</li>
 *   <li><b>窄谷/急坡不动</b>：按床面坡度给自由度（{@code STEEP0..STEEP1} 渐变）；</li>
 *   <li><b>走廊守卫</b>：侧移后的床面抬升超过 {@link #MAX_BED_RISE} 就按局部衰减
 *       （贴到谷壁就收），不是硬阈值；</li>
 *   <li><b>自交守卫</b>：非相邻点间距小于 {@link #MIN_SEP} ⇒ <b>整段回退原折线</b>
 *       （"挤出走廊/自交即回退原段"）。</li>
 * </ol>
 *
 * <p><b>不动的东西</b>：不改拓扑、不改 trace/格路径、不改水位（纵向水位仍由 trace 给出）、
 * 不改宽度律；只移动<b>亚格几何</b>，下游的断面索引/落块/出水雕刻全部按新几何走。
 * 关闭时返回原表（逐位不变）。</p>
 *
 * <p><b>振幅/波长</b>：{@link #WAVE}=36 块、{@link #AMP}=3.2 块 ⇒ 曲率峰值 ≈0.097/块，
 * 配合 W2 的断面不对称（κ·半宽·2.5）在 1.5 块半宽的河上约 0.33 块的深浅差。
 * 显式不做“区域性大曲流”，那是另一项（中心线迁移需要更长的窗口与输运耦合）。</p>
 */
public final class RiverMeanderMigration {
    /** 默认随后处理阶段开；{@code -Dgeogenesis.riverMeander=false} 仅 A/B。 */
    static final boolean ENABLED =
            com.geogenesis.worldgen.surface.PostProcess.on("geogenesis.riverMeander");
    /** 侧移波长（block）与最大侧移（block）。 */
    static final double WAVE = 36.0, AMP = 3.2;
    /** 端部渐隐长度（block）：源/汇口/河口附近不动。 */
    static final double FADE = 48.0;
    /** 走廊守卫：侧移后床面允许的最大抬升（block）。 */
    static final double MAX_BED_RISE = 1.2;
    /** 走廊衰减起点（block）：抬升超过它就按 smoothstep 收幅度。 */
    static final double RISE_SOFT = 0.6;
    /** 自交守卫：非相邻点（下标差 > {@link #EXEMPT}）最小间距（block）。 */
    static final double MIN_SEP = 1.6;
    static final int EXEMPT = 8;
    /** 坡度自由度（block/block）：超过 STEEP1 完全不动。 */
    static final double STEEP0 = 0.18, STEEP1 = 0.45;
    /** 太短的折线不迁移（节点数）。 */
    static final int MIN_NODES = 8;

    private RiverMeanderMigration() { }

    /**
     * 对整表折线做中心线侧移；{@code enabled=false} 原样返回（逐位不变）。
     *
     * @param bed  管线床面（block），{@code [x*nz+z]}，原点 (ox,oz)、格距 step；null = 无守卫
     */
    public static List<Shaped> apply(List<Shaped> polys, double[] bed, int ox, int oz, int step,
                                     int nx, int nz, boolean enabled) {
        if (!enabled || polys == null) return polys;
        List<Shaped> out = new ArrayList<>(polys.size());
        boolean guard = bed != null && step > 0 && nx > 1 && nz > 1;
        for (Shaped sh : polys) {
            out.add(guard && sh.size() >= MIN_NODES
                    ? migrate(sh, bed, ox, oz, step, nx, nz)
                    : sh);
        }
        return out;
    }

    /** 单个折线的迁移；任何守卫失败 ⇒ 返回原折线。 */
    private static Shaped migrate(Shaped sh, double[] bed, int ox, int oz, int step, int nx, int nz) {
        int n = sh.size();
        double[] s = new double[n];
        for (int i = 1; i < n; i++) {
            s[i] = s[i - 1] + Math.hypot(sh.x[i] - sh.x[i - 1], sh.z[i] - sh.z[i - 1]);
        }
        double L = s[n - 1];
        if (L < 2 * FADE) return sh;                     // 太短，两端渐隐吃掉整条
        double phase = 2 * Math.PI * hash01(sh.x[0], sh.z[0]);
        double[] x = new double[n], z = new double[n];
        boolean moved = false;
        for (int i = 0; i < n; i++) {
            double fade = smooth01(s[i] / FADE) * smooth01((L - s[i]) / FADE);
            double amp = fade <= 0 ? 0 : AMP * fade * slopeFreedom(bed, ox, oz, step, nx, nz, sh.x[i], sh.z[i]);
            double offset = 0;
            if (amp > 1e-6) {
                // 归一化弧长推进相位；正弦本身有界 ⇒ 不自交（振幅 < λ/π）。
                double ph = 2 * Math.PI * s[i] / WAVE + phase;
                offset = amp * Math.sin(ph);
                // 走廊守卫：先按原法线试移，床面抬升太高就按 smoothstep 收幅度。
                double nx0 = i > 0 ? -(sh.z[i] - sh.z[i - 1]) : 0;
                double nz0 = i > 0 ? (sh.x[i] - sh.x[i - 1]) : 0;
                if (i == 0) { nx0 = -(sh.z[1] - sh.z[0]); nz0 = sh.x[1] - sh.x[0]; }
                double len = Math.hypot(nx0, nz0);
                if (len > 1e-9) {
                    nx0 /= len; nz0 /= len;
                    double px = sh.x[i] + nx0 * offset, pz = sh.z[i] + nz0 * offset;
                    double rise = sample(bed, ox, oz, step, nx, nz, px, pz)
                            - sample(bed, ox, oz, step, nx, nz, sh.x[i], sh.z[i]);
                    double keep = 1.0 - smooth01((rise - RISE_SOFT) / (MAX_BED_RISE - RISE_SOFT));
                    offset *= keep;
                }
            }
            x[i] = sh.x[i];
            z[i] = sh.z[i];
            if (offset != 0) {
                // 用切向法线（中心差分）加侧移；端点 offset=0 ⇒ 坐标逐位不变。
                int a = i > 0 ? i - 1 : i, b = i + 1 < n ? i + 1 : i;
                double tx = sh.x[b] - sh.x[a], tz = sh.z[b] - sh.z[a];
                double tl = Math.hypot(tx, tz);
                if (tl > 1e-9) {
                    x[i] += (-tz / tl) * offset;
                    z[i] += (tx / tl) * offset;
                    moved = true;
                }
            }
        }
        if (!moved) return sh;
        x[0] = sh.x[0]; z[0] = sh.z[0];
        x[n - 1] = sh.x[n - 1]; z[n - 1] = sh.z[n - 1];
        if (selfIntersects(x, z)) return sh;             // 自交 ⇒ 整段回退
        return new Shaped(x, z);
    }

    /** 非相邻点最小间距守卫（网格哈希；只查相邻桶）。返回 true = 违反。 */
    private static boolean selfIntersects(double[] x, double[] z) {
        final int B = 4;
        java.util.HashMap<Long, List<Integer>> grid = new java.util.HashMap<>();
        for (int i = 0; i < x.length; i++) {
            int gx = (int) Math.floor(x[i] / B), gz = (int) Math.floor(z[i] / B);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    List<Integer> list = grid.get(key(gx + dx, gz + dz));
                    if (list == null) continue;
                    for (int j : list) {
                        if (Math.abs(i - j) <= EXEMPT) continue;
                        if (Math.hypot(x[i] - x[j], z[i] - z[j]) < MIN_SEP) return true;
                    }
                }
            }
            grid.computeIfAbsent(key(gx, gz), k -> new ArrayList<>()).add(i);
        }
        return false;
    }

    private static long key(int gx, int gz) {
        return ((long) gx << 32) ^ (gz & 0xFFFFFFFFL);
    }

    /** 坡面自由度：平缓 = 1，陡 = 0（smoothstep 渐变）。 */
    private static double slopeFreedom(double[] bed, int ox, int oz, int step, int nx, int nz,
                                       double x, double z) {
        double h = Math.max(1.0, step);
        double gx = (sample(bed, ox, oz, step, nx, nz, x + h, z)
                - sample(bed, ox, oz, step, nx, nz, x - h, z)) / (2 * h);
        double gz = (sample(bed, ox, oz, step, nx, nz, x, z + h)
                - sample(bed, ox, oz, step, nx, nz, x, z - h)) / (2 * h);
        return 1.0 - smooth01((Math.hypot(gx, gz) - STEEP0) / (STEEP1 - STEEP0));
    }

    /** 管线床面双线性采样（blcok）；越界 clamp 到边缘。 */
    static double sample(double[] bed, int ox, int oz, int step, int nx, int nz,
                         double blockX, double blockZ) {
        double fx = (blockX - ox) / step, fz = (blockZ - oz) / step;
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        x0 = Math.max(0, Math.min(nx - 1, x0));
        z0 = Math.max(0, Math.min(nz - 1, z0));
        int x1 = Math.min(nx - 1, x0 + 1), z1 = Math.min(nz - 1, z0 + 1);
        double tx = Math.max(0, Math.min(1, fx - x0)), tz = Math.max(0, Math.min(1, fz - z0));
        double a = bed[x0 * nz + z0], b = bed[x1 * nz + z0];
        double c = bed[x0 * nz + z1], d = bed[x1 * nz + z1];
        return (a + (b - a) * tx) + ((c + (d - c) * tx) - (a + (b - a) * tx)) * tz;
    }

    private static double smooth01(double t) {
        double u = t < 0 ? 0 : (t > 1 ? 1 : t);
        return u * u * (3 - 2 * u);
    }

    /** 逐折线确定性相位（同起点 ⇒ 同相位；不受窗口/顺序影响）。 */
    static double hash01(double a, double b) {
        long h = Double.doubleToLongBits(a) ^ (Double.doubleToLongBits(b) * 0x9E3779B97F4A7C15L);
        h ^= h >>> 33; h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33; h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
