package com.geogenesis.worldgen.surface;

/**
 * 单列表层材料快照（S2.1，纯 Java）。
 *
 * <p><b>定位</b>：材料状态，不是高度。{@code regolithBlocks} 是当前气候/岩性下的
 * <b>可用风化层厚度</b>（块当量，稳态潜力，不是时间积分速率）；粒度分数为无量纲份额，
 * 仅在 {@code regolithBlocks > 0} 时有意义。{@code solutePotential} 是化学溶蚀的溶质潜力
 * （0..1），供后续喀斯特/溶质过程消费。</p>
 *
 * <p>本类型不参与任何高度计算；S2.1 只写材料，不写 P。</p>
 */
public record SurfaceMaterial(
        double regolithBlocks,
        double sand,
        double silt,
        double clay,
        double gravel,
        double solutePotential) {

    public static final SurfaceMaterial EMPTY =
            new SurfaceMaterial(0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

    public boolean hasRegolith() { return regolithBlocks > 0.0; }

    /** 粒度份额和（应≈1；无风化层时为 0）。 */
    public double fractionSum() { return sand + silt + clay + gravel; }

    /** 主导粒度：0=sand, 1=silt, 2=clay, 3=gravel；无风化层返回 -1。 */
    public int dominantGrain() {
        if (!hasRegolith()) return -1;
        double[] f = {sand, silt, clay, gravel};
        int best = 0;
        for (int i = 1; i < f.length; i++) if (f[i] > f[best]) best = i;
        return best;
    }
}
