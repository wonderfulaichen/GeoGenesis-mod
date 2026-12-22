package com.geogenesis.worldgen.surface;

/**
 * owner 之外的同源环境（只读）。跨 tile 的输运过程（风蚀等）用它读 halo：
 * 上游 tile 的来沙才能进入本 tile，结果不出现 tile 接缝。
 *
 * <p>参数是世界 wu 整数格坐标。超出可用范围时 {@link Column#groundY()} 返回 NaN，
 * 调用方须把该格当作"无数据"。水面 = 海/河/湖：不可蚀，且吞下来沙。</p>
 */
public interface SurfaceHalo {

    /** halo 单格的全部输入；一次采样给齐，避免同一格重复跑气候链。 */
    record Column(double groundY, double precipitation,
                  double windX, double windZ, SurfaceMaterial material, boolean water,
                  double discharge, double shoreWetness) { }

    Column column(int x, int z);
}
