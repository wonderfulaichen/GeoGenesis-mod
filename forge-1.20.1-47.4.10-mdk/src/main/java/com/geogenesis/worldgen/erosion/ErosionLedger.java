package com.geogenesis.worldgen.erosion;

/**
 * 单次 {@code runErosionOnFlat} 的只读过程账本（W0）。
 *
 * <p><b>定位</b>：诊断专用的旁路累加器。写入它<b>不参与任何回灌</b>——液滴、笔刷、cascade 与平滑
 * 的数值路径不读这里的任何字段，因此开启账本不得改变产出。生产调用传 {@code null}，
 * 不产生累加开销。</p>
 *
 * <p><b>单位</b>：所有高度量都是 {@code e}（输入 flat 的单位）；{@code brushNet/brushAbs}
 * 是「按笔刷权重实际落在格点上的高度和」，不是质量。要换算质量，必须再乘网格面积与材料计量口径，
 * 本账本不负责这个换算。</p>
 *
 * <p><b>并发</b>：一个实例只属于一次 tile 构建，单线程写；不要跨 tile 共享。</p>
 */
public final class ErosionLedger {

    public enum Exit { BOUNDARY, DIRECTION, SPEED, END }

    /** 出生单元判定通过的总尝试数（含随后被海平面/坡度/锁定拒绝的）。 */
    public long drops;
    /** 真正进入 {@code simulateDrop} 的液滴数。 */
    public long dropsStarted;
    /** 按尺度：0=C，1=M，2=F，3=XS。 */
    public final long[] dropsByScale = new long[4];

    /** 笔刷实际施加量的带符号和（正=从地图取料，负=向地图放料）。 */
    public double brushNet;
    /** 笔刷实际施加量的绝对值和。 */
    public double brushAbs;
    /** cascade 的毛输送量（每次 transfer 累加；邻域内净变化应为 0）。 */
    public double cascadeMoved;

    /** S2.2：从 regolith 取走的厚度（e）；按尺度 0=C/1=M/2=F/3=XS。 */
    public double regolithEroded;
    public final double[] regolithErodedByScale = new double[4];

    /** 液滴终止时仍携带的悬浮泥沙总量（已从地图取走）。 */
    public double terminalSed;
    /** 其中按终止结算规则放回地图的部分；discarded = terminalSed - terminalDeposited。 */
    public double terminalDeposited;
    /** 单格最大终止沉积增量（e）。 */
    public double terminalDepositMax;
    public long terminalDrops;
    public double terminalBoundarySed;
    public double terminalDirectionSed;
    public double terminalSpeedSed;
    public double terminalEndSed;
    /** 分段接力时丢弃的悬浮泥沙（生产默认 segLen=0，不触发）。 */
    public double segmentResetSed;

    /** 缓冲区的 flat 和：侵蚀前、液滴后、第一段平滑后、第二段平滑后。 */
    public double sumPre;
    public double sumPostDrops;
    public double sumPostSmoothErosion;
    public double sumPostSmoothDeposit;

    /** 发布前 tanh 限幅：提取区 raw 和与限幅后和。 */
    public double limitRawSum;
    public double limitAppliedSum;
    public long limitCells;

    public void spawnAttempt() { drops++; }

    public void spawnStarted(int scale) {
        dropsStarted++;
        if (scale >= 0 && scale < dropsByScale.length) dropsByScale[scale]++;
    }

    public void brush(float weigh) {
        brushNet += weigh;
        brushAbs += Math.abs(weigh);
    }

    public void cascade(float transfer) { cascadeMoved += transfer; }

    public void regolithEroded(float e, int scale) {
        regolithEroded += e;
        if (scale >= 0 && scale < regolithErodedByScale.length) regolithErodedByScale[scale] += e;
    }

    public void terminal(float sed, Exit exit) {
        terminalSed += sed;
        terminalDrops++;
        switch (exit) {
            case BOUNDARY -> terminalBoundarySed += sed;
            case DIRECTION -> terminalDirectionSed += sed;
            case SPEED -> terminalSpeedSed += sed;
            case END -> terminalEndSed += sed;
        }
    }

    public void segmentReset(float sed) { segmentResetSed += sed; }

    public void terminalDeposit(float sed) { terminalDeposited += sed; }

    public void terminalDepositCell(float cell) {
        if (cell > terminalDepositMax) terminalDepositMax = cell;
    }

    public void limit(double rawSum, double appliedSum, long cells) {
        limitRawSum += rawSum;
        limitAppliedSum += appliedSum;
        limitCells += cells;
    }

    /** 笔刷毛取料量（含之后回填的部分）。 */
    public double eroded() { return (brushAbs + brushNet) * 0.5; }

    /** 笔刷毛回填量。 */
    public double deposited() { return (brushAbs - brushNet) * 0.5; }
}
