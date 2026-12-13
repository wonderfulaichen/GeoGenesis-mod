package com.geogenesis.worldgen.erosion;

/**
 * Phase 0 侵蚀贡献分布的<b>只读</b>逐滴观测接缝。
 *
 * <p><b>为什么存在</b>：R005 要求先量化"哪些滴贵、哪些细节不能丢"，再决定是否做条件留样。
 * 逐滴数据只能由生产 {@link ErosionEngine} 自己产出；在探针里另跑一套模拟会脱离生产链
 * （违反"诊断必须消费生产输出"）。</p>
 *
 * <p><b>边界</b>：
 * <ul>
 *   <li>生产与常规探针传 {@code null} ⇒ 热循环只剩一个可预测的 null 判断；</li>
 *   <li>实现方<b>不得</b>改写 {@code flat}、随机数消费、液滴顺序或浮点计算；</li>
 *   <li>只允许累加统计。回调在单滴结束后发生，不在每步热循环内做对象分配。</li>
 * </ul>
 *
 * <p>产出口径与 {@link ErosionLedger} 一致：{@code brushAbs/brushNet} 是笔刷实际施加量
 * （{@code sed} 的步级变化），正 = 取料、负 = 落淤；{@code brushCells} 是笔刷访问格数。</p>
 */
public interface DropTrace {

    /**
     * 一颗门控通过并已跑完的液滴。
     *
     * @param scale             0=C 1=M 2=F 3=XS
     * @param iteration         SH 轮次（默认 2 轮）
     * @param gx/gz             出生单元的世界整数坐标（wu）
     * @param slopeE            出生点物理坡度（e/块，已 ×horizontalScale）
     * @param precip            出生点降水（0–1；未启用降水时为 -1）
     * @param regolithThickness 出生格风化层厚度（e；未启用时为 0）
     * @param startH            出生格高度（e）
     * @param brushCells        笔刷访问格数（Σ 每步笔刷格数）
     * @param brushAbs          Σ|步级笔刷施加量|（毛工作量）
     * @param brushNet          Σ 步级笔刷施加量（带符号净量）
     * @param steps             实际推进步数
     * @param insideCells       其中落在本 tile owner 48² 输出区内的笔刷格数
     * @param insideAbs         其中落在 owner 内的毛工作量
     * @param maxDisplacement   相对出生点的最大切比雪夫位移（wu）
     */
    void drop(int scale, int iteration, int gx, int gz,
              float slopeE, float precip, float regolithThickness, float startH,
              long brushCells, double brushAbs, double brushNet, int steps,
              long insideCells, double insideAbs, int maxDisplacement);
}
