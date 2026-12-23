package com.geogenesis.worldgen.hydrology.model;

/**
 * 邻区 pass-1 的粗格 B 床面代理：粗采样 + 双线性插值，不建任何 P tile。
 *
 * <p>坐标一律为 <b>MC block</b>；高度为连续 Y（block），与
 * {@link WindowOutlets.Terrain#height} 契约一致。纯函数，不持有缓存、不写全局状态。</p>
 */
final class CoarseHydroProxy implements WindowOutlets.Terrain {
    private final int stepBlocks;
    private final int x0, z0, nx, nz;
    private final double[] height;

    private CoarseHydroProxy(int stepBlocks, int x0, int z0, int nx, int nz, double[] height) {
        this.stepBlocks = stepBlocks;
        this.x0 = x0;
        this.z0 = z0;
        this.nx = nx;
        this.nz = nz;
        this.height = height;
    }

    static CoarseHydroProxy sample(ModelTerrainInput input, int bx0, int bz0, int span,
                                   int fineStep, int coarseStep) {
        int cs = Math.max(1, coarseStep);
        int fs = Math.max(1, fineStep);
        double minX = bx0 - fs, maxX = bx0 + span + fs;
        double minZ = bz0 - fs, maxZ = bz0 + span + fs;
        int gx0 = Math.floorDiv((int) Math.floor(minX), cs) * cs;
        int gz0 = Math.floorDiv((int) Math.floor(minZ), cs) * cs;
        int gx1 = Math.floorDiv((int) Math.ceil(maxX), cs) * cs;
        int gz1 = Math.floorDiv((int) Math.ceil(maxZ), cs) * cs;
        int nx = Math.max(2, (gx1 - gx0) / cs + 1);
        int nz = Math.max(2, (gz1 - gz0) / cs + 1);
        double[] h = new double[nx * nz];
        for (int j = 0; j < nz; j++) {
            int z = gz0 + j * cs;
            for (int i = 0; i < nx; i++) {
                double v = input.coarseBaseHeightAtBlock(gx0 + i * cs, z);
                if (!Double.isFinite(v)) throw new IllegalStateException("nonfinite coarse B proxy");
                h[j * nx + i] = v;
            }
        }
        return new CoarseHydroProxy(cs, gx0, gz0, nx, nz, h);
    }

    @Override
    public double height(double bx, double bz) {
        double fx = (bx - x0) / stepBlocks;
        double fz = (bz - z0) / stepBlocks;
        double cx = Math.max(0.0, Math.min(nx - 1.0, fx));
        double cz = Math.max(0.0, Math.min(nz - 1.0, fz));
        int i0 = Math.min(nx - 2, (int) Math.floor(cx));
        int j0 = Math.min(nz - 2, (int) Math.floor(cz));
        double tx = cx - i0, tz = cz - j0;
        int a = j0 * nx + i0, b = a + nx;
        double top = height[a] + (height[a + 1] - height[a]) * tx;
        double bot = height[b] + (height[b + 1] - height[b]) * tx;
        return top + (bot - top) * tz;
    }
}
