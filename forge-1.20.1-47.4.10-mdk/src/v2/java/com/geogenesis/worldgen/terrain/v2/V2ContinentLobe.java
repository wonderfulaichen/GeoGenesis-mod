package com.geogenesis.worldgen.terrain.v2;

/**
 * 大陆瓣几何（纯函数，无状态）。
 *
 * <p><b>来源</b>：{@code 参考/sources/wegener}（MIT）的
 * {@code MacroTerrain.lobeVal} 与 {@code contSite} 的瓣构造段。数学原样保留，
 * 只把内部 {@code LOBE_STRIDE} 紧凑数组换成本类的 {@link Lobe} 记录，便于阅读与单测。</p>
 *
 * <h2>瓣是什么</h2>
 * <p>一个"陆核"不是一个圆，而是若干<b>瓣</b>的并集：</p>
 * <ul>
 *   <li><b>主瓣</b>：椭圆 + 可旋转 + 可收尖；</li>
 *   <li><b>副瓣</b>：从主瓣错开一段距离，拼出大陆的凹凸轮廓；</li>
 *   <li><b>半岛瓣</b>：极扁（{@code el≈0.45~0.60}）且长，一端收尖 ⇒ 意大利/朝鲜型；</li>
 *   <li><b>内海瓣</b>：{@code sea=true}，参与合成时<b>压低</b>地形 ⇒ 黑海/哈德逊湾型。</li>
 * </ul>
 *
 * <h2>瓣值函数</h2>
 * <p>把采样点变换到瓣的局部系（旋转 + 扁率 + 收尖），算归一化椭圆范数 {@code q}，
 * 返回 {@code m·(1−q)}（{@code m} 是瓣的"有效权重"，窄瓣自动变小）。
 * {@code q=1} 时值恰为 0，即瓣的边缘就是海岸线。</p>
 *
 * <h2>为什么需要"光滑下限" {@code LOBE_M_MIN}</h2>
 * <p>窄瓣（半岛/收尖端）若不做下限，{@code m→0} 会让值域塌到 0，梯度在瓣尖出现尖点。
 * 取 {@code hypot(m0, MIN)} 后，梯度至多约为普通瓣的 2 倍，且作用半径有界。</p>
 */
final class V2ContinentLobe {
    /**
     * 光滑下限（wegener {@code LOBE_M_MIN = 0.2}）：防止窄瓣在尖端产生尖点梯度。
     */
    static final double LOBE_M_MIN = 0.2;
    /**
     * 瓣值转折（wegener {@code LOBE_KINK = -0.45}）：低于此值时值改为线性拖尾，
     * 保证"远离瓣"的方向连续下降，不会因 max 合成在远处粘连。
     */
    static final double LOBE_KINK = -0.45;

    private V2ContinentLobe() {
    }

    /**
     * 一个瓣。
     *
     * @param x        中心世界坐标 X
     * @param z        中心世界坐标 Z
     * @param r        名义半径（块）
     * @param cos      轴向余弦（瓣自身旋转）
     * @param sin      轴向正弦
     * @param el       扁率（{@code 1 = 圆}；{@code <1} 沿轴拉长）
     * @param taper    收尖量 {@code 0~0.75}（{@code >0} 时 +轴一端变窄）
     * @param sea      {@code true} = 内海负瓣（合成时取负贡献）
     * @param refR     参考半径（主瓣的 {@code r}，用于窄瓣归一）
     */
    record Lobe(double x, double z, double r, double cos, double sin,
                double el, double taper, boolean sea, double refR) {

        /** 诊断只读（2026-12-07）：{@code [q, kinkFlag]}，kinkFlag=1 表示走线性尾分支。 */
        double[] diagQ(double px, double pz) {
            double dx = px - x;
            double dz = pz - z;
            double proj = dx * cos + dz * sin;
            double perp = -dx * sin + dz * cos;
            double u = proj * el;
            double wf = 1.0;
            if (taper > 0.0) {
                double t = u / r;
                wf = 1.0 - taper * t / Math.sqrt(1.0 + t * t);
            }
            double v = perp / (el * wf);
            double q = Math.sqrt(u * u + v * v) / r;
            double m0 = r * el * wf / refR;
            double m = Math.sqrt(m0 * m0 + LOBE_M_MIN * LOBE_M_MIN);
            double val = m * (1.0 - q);
            if (q < 1.0) {
                double u1 = 1.0 - q;
                val += (1.0 - m) * smoothstep(0.35, 0.6, m) * u1 * u1 * u1;
            }
            return new double[]{q, val < LOBE_KINK ? 1.0 : 0.0};
        }

        /**
         * 瓣值：{@code >0} 在瓣内，{@code =0} 恰在瓣边缘，{@code <0} 在瓣外。
         *
         * <p>与 wegener {@code lobeVal} 逐行等价（含内部抬升项与转折拖尾）。</p>
         */
        double valueAt(double px, double pz) {
            double dx = px - x;
            double dz = pz - z;
            double proj = dx * cos + dz * sin;
            double perp = -dx * sin + dz * cos;
            double u = proj * el;
            double wf = 1.0;
            if (taper > 0.0) {
                double t = u / r;
                wf = 1.0 - taper * t / Math.sqrt(1.0 + t * t);
            }
            double v = perp / (el * wf);
            double q = Math.sqrt(u * u + v * v) / r;
            double m0 = r * el * wf / refR;
            double m = Math.sqrt(m0 * m0 + LOBE_M_MIN * LOBE_M_MIN);
            double val = m * (1.0 - q);
            if (q < 1.0) {
                // 主体瓣内部抬回 ~1；窄瓣（半岛/收尖端）不抬，否则过渡带变陡。
                double u1 = 1.0 - q;
                val += (1.0 - m) * smoothstep(0.35, 0.6, m) * u1 * u1 * u1;
            }
            if (val < LOBE_KINK) {
                val = LOBE_KINK - (q - (1.0 - LOBE_KINK / m));
            }
            return val;
        }

        /**
         * 到瓣边的近似径向距离（块）：瓣内为负、瓣外为正，仅供「陆架带宽」使用。
         *
         * <p>用 {@code (q−1)·r} 代替真实欧氏距离：椭圆/收尖会让它偏大或偏小，
         * 但浅滩带宽只需要「沿法向一致的有限带宽」，不需要精确几何距离。</p>
         */
        double edgeDistance(double px, double pz) {
            double dx = px - x;
            double dz = pz - z;
            double proj = dx * cos + dz * sin;
            double perp = -dx * sin + dz * cos;
            double u = proj * el;
            double wf = 1.0;
            if (taper > 0.0) {
                double t = u / r;
                wf = 1.0 - taper * t / Math.sqrt(1.0 + t * t);
            }
            double v = perp / (el * wf);
            double q = Math.sqrt(u * u + v * v) / r;
            return (q - 1.0) * r;
        }

        /** 该瓣可能影响的最远距离（用于剪枝：超出即可跳过）。 */
        double reach() {
            double wfMax = 1.0 + taper;
            return r * wfMax / Math.min(el, 1.0 / (el * wfMax));
        }
    }

    /** Hermite smoothstep，{@code edge0 >= edge1} 时返回阶跃。 */
    static double smoothstep(double edge0, double edge1, double x) {
        if (edge1 <= edge0) return x < edge0 ? 0.0 : 1.0;
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
