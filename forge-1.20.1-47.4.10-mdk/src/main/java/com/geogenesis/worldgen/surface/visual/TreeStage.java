package com.geogenesis.worldgen.surface.visual;

/**
 * 树木生长阶段（R004 §3.1「年龄差异、枯枝」）：同一树种不再只有成树一个状态。
 *
 * <p>由 {@link TreeStages#select} 按气候/坡度/林线 + 坐标 hash 确定性选择；
 * 形态参数（高度/冠幅/干宽/分枝/叶稀疏/枯枝）由 {@link TreeSpecies} 按阶段给出。</p>
 */
public enum TreeStage {
    /** 幼苗：1×1 干 2~4 格 + 小冠。 */
    SAPLING,
    /** 幼树：单干、冠幅约成树一半。 */
    YOUNG,
    /** 成树：树种标准高度/冠幅；2×2 树种在此阶段起用宽干。 */
    MATURE,
    /** 老树：更高、冠稀疏、部分枯枝（枯枝只用原木，不挂叶）。 */
    OLD
}
