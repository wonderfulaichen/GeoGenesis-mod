package com.geogenesis.worldgen.climate;

/**
 * 纬向风带 + 气压调制的风场（★ 2026-12-16 重写）。
 *
 * <p><b>零 MC 依赖</b>（仅 {@code java.*}）：不 import Mojang/Forge，也<b>不复用</b>
 * {@code noise/Simplex} —— 后者引 {@code com.mojang.serialization.Codec}，会破坏本约定
 * （故类内自带极简 {@link #valueNoise}）。</p>
 *
 * <h3>为什么重写（旧实现的实际缺陷）</h3>
 * <p>旧版用<b>地转风</b>直接定方向：{@code (dPdz/f, −dPdx/f)}。气压廓线是
 * {@code −cos(3π·lat01)}，在副热带高压（lat01≈1/3）与副极地低压（≈2/3）处
 * {@code |∇P|→0}，梯度方向在那里<b>翻转</b> ⇒ 风向整带反向跳变（实测从 155° 跳到 −25°），
 * 且赤道附近由微小气压异常主导方向 ⇒ 箭头成片杂乱。参考项目（wegener）用
 * 手工纬向带 + 平滑角度过渡，正是为了避开这个问题。</p>
 *
 * <h3>现行模型（混合）</h3>
 * <ul>
 *   <li><b>方向</b>：纬向风带基准角（信风西向 → 西风东向 → 极地东风西向），
 *       用 smoothstep 连续旋转；加约 10° 倾角（信风偏南/西风偏北），按半球镜像。</li>
 *   <li><b>速度</b>：风带基准速度 × 气压梯度调制；气压异常只改速度，<b>不改方向</b>。</li>
 * </ul>
 *
 * <p><b>坐标约定</b>（MC）：{@code +x}=东、{@code -z}=北；z 为纬度轴（|z| 越大越近极）。
 * {@link Wind#x()} / {@link Wind#z()} 是<b>风的去向</b>单位向量。</p>
 */
public final class WindField {

    private WindField() {}

    /** 风：{@code (x,z)} 为<b>单位方向向量</b>（风的去向），{@code speed} 为 0..1 归一化风速。 */
    public record Wind(double x, double z, double speed) {
        /** 向东分量（方向 × 风速）。 */
        public double vx() { return x * speed; }
        /** 向南分量（MC {@code +z}）。 */
        public double vz() { return z * speed; }
    }

    /**
     * 风场参数。
     *
     * @param coriolisF        风带准直度（0.1..3）：越大，越贴近纯纬向（东西向）
     * @param frictionAngleDeg 纬向倾角（度，0..60）：信风偏南 / 西风偏北的幅度
     * @param speedGain        整体风速倍率
     * @param itczHalfWidth    ITCZ 无风带半宽（lat01）：越宽，赤道附近风速越低
     * @param anomalyAmp       天气系统速度扰动幅度（0..0.5）
     * @param anomalyFreq      天气系统空间频率（1/wu）
     */
    public record Params(double coriolisF, double frictionAngleDeg, double speedGain,
                         double itczHalfWidth, double anomalyAmp, double anomalyFreq) {
        public static Params defaults() {
            return new Params(1.0, 25.0, 1.0, 0.12, 0.15, 1.0 / 900.0);
        }
    }

    /** 梯度中心差分步长（wu）。远小于气压系统尺度（~900wu），且不过小以免放大噪声。 */
    private static final double GRAD_STEP = 8.0;

    /** 标准 smoothstep：{@code x<=a → 0}；{@code x>=b → 1}；之间 {@code 3t²−2t³}。 */
    private static double smoothstep(double a, double b, double x) {
        if (b <= a) return x < a ? 0.0 : 1.0;
        double t = (x - a) / (b - a);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    // ===================== 气压场（保留：只用于速度调制） =====================

    /**
     * 纬向平均海平面气压廓线：<b>低-高-低-高</b>
     * （赤道低压 → 副热带高压 ≈1/3 → 副极地低压 ≈2/3 → 极地高压）。
     * <p>{@code −cos(3π·lat01)} 恰在 {@code lat01 = 0, 1/3, 2/3, 1} 取极值。</p>
     */
    public static double latPressure(double lat01) {
        return -Math.cos(3.0 * Math.PI * lat01);
    }

    /** 局地气压异常（"天气系统"）：低频 value noise，代表温度异常 / 环流扰动。 */
    public static double pressureAnomaly(long seed, double wx, double wz, Params p) {
        double f = p.anomalyFreq();
        double n = valueNoise(seed ^ 0x9E3779B97F4A7C15L, wx * f, wz * f)
                 + 0.5 * valueNoise(seed ^ 0xBF58476D1CE4E5B9L, wx * f * 2.3, wz * f * 2.3);
        return p.anomalyAmp() * n / 1.5;
    }

    /** 气压场 {@code P(x,z)} = 纬向廓线 + 局地异常。 */
    public static double pressure(long seed, double wx, double wz, double latScale, Params p) {
        return latPressure(Latitude.latitude01(wz, latScale)) + pressureAnomaly(seed, wx, wz, p);
    }

    // ===================== 风 =====================

    /**
     * 纬向风带基准角（风的去向，弧度；0 = +x 东，π = −x 西）。
     *
     * <p>分段（lat01）：
     * <ul>
     *   <li>0 .. 0.28：信风带，去向西（π）</li>
     *   <li>0.28 .. 0.42：连续旋转到东（0）</li>
     *   <li>0.42 .. 0.60：西风带，去向东（0）</li>
     *   <li>0.60 .. 0.74：连续旋转回西（π）</li>
     *   <li>0.74 .. 1：极地东风，去向西（π）</li>
     * </ul>
     * 两个过渡带都经过 π/2（正南），对应真实环流的季风/信风转换区。</p>
     */
    static double bandAngle(double lat01) {
        double t = lat01 < 0.0 ? 0.0 : (lat01 > 1.0 ? 1.0 : lat01);
        double tradeToWest = smoothstep(0.28, 0.42, t);   // 0→1：信风→西风
        double westToPolar = smoothstep(0.60, 0.74, t);   // 0→1：西风→极地东风
        double base = Math.PI * (1.0 - tradeToWest);       // π → 0
        return base * (1.0 - westToPolar) + Math.PI * westToPolar; // 0 → π
    }

    /** 风带基准速度（0..1）：西风最强、信风次之、极地东风最弱。供群系风致变体读取。 */
    public static double bandSpeed(double lat01) {
        double t = lat01 < 0.0 ? 0.0 : (lat01 > 1.0 ? 1.0 : lat01);
        double tradeToWest = smoothstep(0.28, 0.42, t);
        double westToPolar = smoothstep(0.60, 0.74, t);
        double base = 0.55 + (0.90 - 0.55) * tradeToWest;   // 0.55 → 0.90
        return base * (1.0 - westToPolar) + 0.45 * westToPolar; // 0.90 → 0.45
    }

    /** 采样风（<b>纯函数、确定性</b>）。 */
    public static Wind sample(long seed, double wx, double wz, double latScale, Params p) {
        double lat01 = Latitude.latitude01(wz, latScale);
        // 半球：MC 中 -z 为北。纬度是周期量（过极点后回落），但半球仍由 z 符号决定；
        // 赤道（z=0）附近风速已被 ITCZ 衰减，方向由两侧信风自然辐合。
        double hemi = wz < 0.0 ? 1.0 : -1.0;      // 北半球 = +1

        // 1) 基准方向：风带角 + 半球倾角（信风偏南 / 西风偏北）。
        //    倾角按 coriolisF 缩放：准直度越高，越贴近纯东西向。
        double tilt = Math.toRadians(p.frictionAngleDeg()) * hemi / Math.max(0.1, p.coriolisF());
        double theta = bandAngle(lat01) - tilt;

        // 2) 气压梯度大小 → 速度调制（梯度方向不参与定方向，避免极值处翻转）。
        double s = GRAD_STEP;
        double dPdx = (pressure(seed, wx + s, wz, latScale, p)
                     - pressure(seed, wx - s, wz, latScale, p)) / (2.0 * s);
        double dPdz = (pressure(seed, wx, wz + s, latScale, p)
                     - pressure(seed, wx, wz - s, latScale, p)) / (2.0 * s);
        double gradRef = 3.0 * Math.PI / latScale;          // |dP/dlat01| 最大 = 3π
        double gradNorm = Math.min(1.0, Math.hypot(dPdx, dPdz) / gradRef);

        // 3) 速度 = 风带基准 × (气压梯度调制) × ITCZ 无风带衰减 × 天气系统扰动。
        double speed = bandSpeed(lat01) * (0.45 + 0.75 * gradNorm);
        // ITCZ：赤道附近辐合上升、近地面风弱（smoothstep 而非硬切换）。
        double itcz = smoothstep(p.itczHalfWidth() * 0.4, p.itczHalfWidth() * 2.0, lat01);
        speed *= 0.35 + 0.65 * itcz;
        // 天气系统：只调速度，不改方向（旧版把它混进方向 → 箭头杂乱）。
        double anomaly = pressureAnomaly(seed, wx, wz, p) / Math.max(1e-9, p.anomalyAmp());
        speed *= 1.0 + 0.35 * p.anomalyAmp() * anomaly;
        speed = Math.max(0.0, Math.min(1.0, speed * p.speedGain()));

        if (speed <= 0.0) return new Wind(0.0, 0.0, 0.0);
        return new Wind(Math.cos(theta), Math.sin(theta), speed);
    }

    // ===================== 极简确定性 value noise =====================

    /**
     * 2D value noise，返回 {@code [-1,1]}。
     *
     * <p>内联实现（不依赖 {@code noise/Simplex}）以保住本类<b>零 MC 依赖</b>；
     * 双线性 + smoothstep 插值，确定性由 {@code (seed, x, z)} 决定。</p>
     */
    static double valueNoise(long seed, double x, double z) {
        int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
        double fx = x - x0, fz = z - z0;
        double sx = fx * fx * (3.0 - 2.0 * fx);
        double sz = fz * fz * (3.0 - 2.0 * fz);
        double n00 = hash01(seed, x0, z0),     n10 = hash01(seed, x0 + 1, z0);
        double n01 = hash01(seed, x0, z0 + 1), n11 = hash01(seed, x0 + 1, z0 + 1);
        double a = n00 + (n10 - n00) * sx;
        double b = n01 + (n11 - n01) * sx;
        return (a + (b - a) * sz) * 2.0 - 1.0;
    }

    /** 整数格点哈希 → [0,1)（SplitMix64 变体）。 */
    private static double hash01(long seed, int xi, int zi) {
        long h = seed;
        h += xi * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h += zi * 0x94D049BB133111EBL;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return (h >>> 11) * 0x1.0p-53;
    }
}
