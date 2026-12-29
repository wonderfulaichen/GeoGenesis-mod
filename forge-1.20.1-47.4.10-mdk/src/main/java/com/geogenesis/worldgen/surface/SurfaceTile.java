package com.geogenesis.worldgen.surface;

/**
 * 第二阶段共享环境（I0 骨架，纯 Java，无 MC/Forge）。
 *
 * <p>一个 tile 只有这一份状态：地形、水面、材料、气候、掩膜、supply。
 * 风化/水蚀/水文/沉积/风沙/海底都应读写同一实例，禁止模块私有副本。
 * 水文写回水面/掩膜/水深（{@code GeoGenesisTerrain.writeSurfaceWater}）并把雕刻/沉积后的
 * 地面回写 {@code groundY/groundE}（{@code writeSurfaceGround}）；风蚀会就地改材料；
 * 地表方块映射与植被预览共同读取本实例。后处理各过程默认随 {@code PostProcess.ON} 开启，
 * 仅指定 {@code -Dgeogenesis.<name>=false} 用于 A/B 关闭。</p>
 */
public final class SurfaceTile {
    public static final byte WATER_NONE = 0;
    public static final byte WATER_RIVER = 1;
    public static final byte WATER_LAKE = 2;
    public static final byte WATER_SEA = 3;

    private final int originX;
    private final int originZ;
    private final int size;
    /** 单格边长（block）与水平面积（block²）。水文体积/深度换算只在这里发生。 */
    private final double cellBlocks;
    private final double cellArea;

    private final double[] groundE;
    private final double[] groundY;
    /** 水量：block³（格内水体体积），不是深度。深度用 {@link #waterDepth}。 */
    private final double[] waterVolume;
    private final double[] waterSurfaceY;
    private final byte[] waterKind;
    /** 共享流向：单位向量 + 相对流量（只由水场写入，侵蚀/沉积只读）。 */
    private final double[] flowX;
    private final double[] flowZ;
    private final double[] discharge;
    private final int[] rockTypeId;
    private final int[] rockLayer;
    private final double[] regolithBlocks;
    private final double[] sand;
    private final double[] silt;
    private final double[] clay;
    private final double[] gravel;
    private final double[] solutePotential;
    private final double[] temperature;
    private final double[] humidity;
    private final double[] precipitation;
    private final double[] windX;
    private final double[] windZ;
    private final boolean[] channelMask;
    private final boolean[] lakeMask;
    private final boolean[] seaMask;
    private final boolean[] lockedMask;
    private final double[] supplyC;
    private final double[] supplyM;
    private final double[] supplyF;
    private final double[] supplyWeathering;
    /** W4a 只读海岸驱动量（0..1）：波浪/风浪能量与海岸带湿润权重。 */
    private final double[] waveEnergy;
    private final double[] shoreWetness;

    public SurfaceTile(int originX, int originZ, int size) {
        this(originX, originZ, size, 1.0);
    }

    /**
     * @param cellBlocks 单格边长（block）。生产 V2 的 wu→block 比例是
     *                   {@code TerrainParams.horizontalScale()}（当前 2.0）。
     */
    public SurfaceTile(int originX, int originZ, int size, double cellBlocks) {
        if (size <= 0) throw new IllegalArgumentException("size");
        if (!(cellBlocks > 0) || !Double.isFinite(cellBlocks)) {
            throw new IllegalArgumentException("cellBlocks");
        }
        this.originX = originX;
        this.originZ = originZ;
        this.size = size;
        this.cellBlocks = cellBlocks;
        this.cellArea = cellBlocks * cellBlocks;
        int n = size * size;
        groundE = new double[n];
        groundY = new double[n];
        waterVolume = new double[n];
        waterSurfaceY = new double[n];
        waterKind = new byte[n];
        flowX = new double[n];
        flowZ = new double[n];
        discharge = new double[n];
        rockTypeId = new int[n];
        rockLayer = new int[n];
        regolithBlocks = new double[n];
        sand = new double[n];
        silt = new double[n];
        clay = new double[n];
        gravel = new double[n];
        solutePotential = new double[n];
        temperature = new double[n];
        humidity = new double[n];
        precipitation = new double[n];
        windX = new double[n];
        windZ = new double[n];
        channelMask = new boolean[n];
        lakeMask = new boolean[n];
        seaMask = new boolean[n];
        lockedMask = new boolean[n];
        supplyC = new double[n];
        supplyM = new double[n];
        supplyF = new double[n];
        supplyWeathering = new double[n];
        waveEnergy = new double[n];
        shoreWetness = new double[n];
    }

    public int originX() { return originX; }
    public int originZ() { return originZ; }
    public int size() { return size; }

    public int index(int x, int z) {
        int ix = x - originX, iz = z - originZ;
        if (ix < 0 || iz < 0 || ix >= size || iz >= size) {
            throw new IllegalArgumentException("out of tile: " + x + "," + z);
        }
        return iz * size + ix;
    }

    public double groundE(int x, int z) { return groundE[index(x, z)]; }
    public void setGroundE(int x, int z, double v) { groundE[index(x, z)] = v; }
    public double groundY(int x, int z) { return groundY[index(x, z)]; }
    public void setGroundY(int x, int z, double v) { groundY[index(x, z)] = v; }

    public double cellBlocks() { return cellBlocks; }
    public double cellArea() { return cellArea; }

    public double waterVolume(int x, int z) { return waterVolume[index(x, z)]; }
    public void setWaterVolume(int x, int z, double v) { waterVolume[index(x, z)] = v; }
    /** 水深（block）= 水量 / 格面积。 */
    public double waterDepth(int x, int z) { return waterVolume[index(x, z)] / cellArea; }
    public void setWaterDepth(int x, int z, double depth) {
        waterVolume[index(x, z)] = Math.max(0.0, depth) * cellArea;
    }
    public double waterSurfaceY(int x, int z) { return waterSurfaceY[index(x, z)]; }
    public void setWaterSurfaceY(int x, int z, double v) { waterSurfaceY[index(x, z)] = v; }
    public byte waterKind(int x, int z) { return waterKind[index(x, z)]; }
    public void setWaterKind(int x, int z, byte v) { waterKind[index(x, z)] = v; }

    public double flowX(int x, int z) { return flowX[index(x, z)]; }
    public double flowZ(int x, int z) { return flowZ[index(x, z)]; }
    public void setFlow(int x, int z, double fx, double fz) {
        int i = index(x, z); flowX[i] = fx; flowZ[i] = fz;
    }
    public double discharge(int x, int z) { return discharge[index(x, z)]; }
    public void setDischarge(int x, int z, double q) { discharge[index(x, z)] = q; }

    public int rockTypeId(int x, int z) { return rockTypeId[index(x, z)]; }
    public void setRockTypeId(int x, int z, int v) { rockTypeId[index(x, z)] = v; }
    public int rockLayer(int x, int z) { return rockLayer[index(x, z)]; }
    public void setRockLayer(int x, int z, int v) { rockLayer[index(x, z)] = v; }

    public double regolithBlocks(int x, int z) { return regolithBlocks[index(x, z)]; }
    public double sand(int x, int z) { return sand[index(x, z)]; }
    public double silt(int x, int z) { return silt[index(x, z)]; }
    public double clay(int x, int z) { return clay[index(x, z)]; }
    public double gravel(int x, int z) { return gravel[index(x, z)]; }
    public double solutePotential(int x, int z) { return solutePotential[index(x, z)]; }

    // ---- 连续 wu 坐标投影（应用层把 wu 场投影到 MC block 时用；不改 wu 网格数据）----
    /**
     * 连续 wu 坐标双线性采样（端点钳制到本 tile）。
     * <p>应用层以 {@code wu = block / horizontalScale} 逐 block 取样 —— 避免把 1wu 格
     * 直接复制成 {@code hs×hs} 的方块（2026-12-28 实机 2×2 材质马赛克）。</p>
     */
    private double bilinear(double wuX, double wuZ, double[] field) {
        if (size <= 1) return field[0];
        double lx = wuX - originX, lz = wuZ - originZ;
        if (lx <= 0.0) lx = 0.0; else if (lx >= size - 1) lx = size - 1.0;
        if (lz <= 0.0) lz = 0.0; else if (lz >= size - 1) lz = size - 1.0;
        int x0 = (int) Math.floor(lx), z0 = (int) Math.floor(lz);
        if (x0 >= size - 1) x0 = size - 2;
        if (z0 >= size - 1) z0 = size - 2;
        double tx = lx - x0, tz = lz - z0;
        int i00 = z0 * size + x0;
        int i10 = i00 + 1, i01 = i00 + size, i11 = i01 + 1;
        double top = field[i00] + (field[i10] - field[i00]) * tx;
        double bottom = field[i01] + (field[i11] - field[i01]) * tx;
        return top + (bottom - top) * tz;
    }

    public double groundEAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, groundE); }
    public double groundYAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, groundY); }
    public double waterDepthAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, waterVolume) / cellArea; }
    public double regolithBlocksAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, regolithBlocks); }
    public double sandAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, sand); }
    public double siltAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, silt); }
    public double clayAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, clay); }
    public double gravelAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, gravel); }
    public double solutePotentialAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, solutePotential); }
    public double temperatureAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, temperature); }
    public double humidityAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, humidity); }
    public double precipitationAt(double wuX, double wuZ) { return bilinear(wuX, wuZ, precipitation); }

    // ---- 跨 tile 连续采样与坡度插值（应用层投影用，消除单 tile 端点钳制与坡度锯齿）----
    @FunctionalInterface
    public interface FieldSource {
        SurfaceTile tile(int wuX, int wuZ);
    }

    @FunctionalInterface
    public interface NodeValue {
        double value(SurfaceTile tile, int x, int z);
    }

    /**
     * 跨 tile 的双线性插值：节点值通过 {@link FieldSource} 取真实全局 wu 节点，
     * 不在单个 tile 边缘钳制。邻 tile 确实不存在时才回落到 {@code fallback} 内钳制。
     */
    public static double bilinearAcross(FieldSource src, SurfaceTile fallback,
                                        double wuX, double wuZ, NodeValue f) {
        int x0 = (int) Math.floor(wuX), z0 = (int) Math.floor(wuZ);
        double tx = wuX - x0, tz = wuZ - z0;
        double v00 = nodeValue(src, fallback, x0, z0, f);
        double v10 = nodeValue(src, fallback, x0 + 1, z0, f);
        double v01 = nodeValue(src, fallback, x0, z0 + 1, f);
        double v11 = nodeValue(src, fallback, x0 + 1, z0 + 1, f);
        double top = v00 + (v10 - v00) * tx;
        double bottom = v01 + (v11 - v01) * tx;
        return top + (bottom - top) * tz;
    }

    private static double nodeValue(FieldSource src, SurfaceTile fallback,
                                    int x, int z, NodeValue f) {
        SurfaceTile t = src != null ? src.tile(x, z) : null;
        if (t == null) t = fallback;
        if (t == null) return 0.0;
        int cx = Math.max(t.originX(), Math.min(x, t.originX() + t.size() - 1));
        int cz = Math.max(t.originZ(), Math.min(z, t.originZ() + t.size() - 1));
        return f.value(t, cx, cz);
    }

    private static double groundYNode(FieldSource src, SurfaceTile fallback, int x, int z) {
        return nodeValue(src, fallback, x, z, (t, nx, nz) -> t.groundY(nx, nz));
    }

    /**
     * 坡度插值（x 分量）：先在整数 wu 节点用中心差分求坡度，再对坡度值双线性插值。
     *
     * <p>不能先双线性插值 groundY 再差分：分段线性函数的导数在格点处阶跃，
     * 对插值场求差分会把阶跃放大成随 block 位置跳变的锯齿坡度（2026-12-28 实机网格）。</p>
     */
    public static double bilinearSlopeX(FieldSource src, SurfaceTile fallback,
                                        double wuX, double wuZ) {
        return bilinearAcross(src, fallback, wuX, wuZ, (t, nx, nz) -> {
            double cb = t.cellBlocks();
            double gx = (groundYNode(src, t, nx + 1, nz) - groundYNode(src, t, nx - 1, nz)) / (2.0 * cb);
            return Double.isFinite(gx) ? gx : 0.0;
        });
    }

    /** 坡度插值（z 分量），口径同 {@link #bilinearSlopeX}。 */
    public static double bilinearSlopeZ(FieldSource src, SurfaceTile fallback,
                                        double wuX, double wuZ) {
        return bilinearAcross(src, fallback, wuX, wuZ, (t, nx, nz) -> {
            double cb = t.cellBlocks();
            double gz = (groundYNode(src, t, nx, nz + 1) - groundYNode(src, t, nx, nz - 1)) / (2.0 * cb);
            return Double.isFinite(gz) ? gz : 0.0;
        });
    }

    /** 将连续 wu 坐标钳制到本 tile 内的整格坐标（离散字段最近邻读取用）。 */
    public int cellX(double wuX) {
        int v = (int) Math.floor(wuX);
        int hi = originX + size - 1;
        return v < originX ? originX : Math.min(v, hi);
    }

    public int cellZ(double wuZ) {
        int v = (int) Math.floor(wuZ);
        int hi = originZ + size - 1;
        return v < originZ ? originZ : Math.min(v, hi);
    }

    public void setMaterial(int x, int z, SurfaceMaterial m) {
        int i = index(x, z);
        if (m == null) {
            regolithBlocks[i] = 0;
            sand[i] = silt[i] = clay[i] = gravel[i] = solutePotential[i] = 0;
            return;
        }
        regolithBlocks[i] = m.regolithBlocks();
        sand[i] = m.sand(); silt[i] = m.silt(); clay[i] = m.clay(); gravel[i] = m.gravel();
        solutePotential[i] = m.solutePotential();
    }

    public double temperature(int x, int z) { return temperature[index(x, z)]; }
    public void setTemperature(int x, int z, double v) { temperature[index(x, z)] = v; }
    public double humidity(int x, int z) { return humidity[index(x, z)]; }
    public void setHumidity(int x, int z, double v) { humidity[index(x, z)] = v; }
    public double precipitation(int x, int z) { return precipitation[index(x, z)]; }
    public void setPrecipitation(int x, int z, double v) { precipitation[index(x, z)] = v; }
    public double windX(int x, int z) { return windX[index(x, z)]; }
    public double windZ(int x, int z) { return windZ[index(x, z)]; }
    public void setWind(int x, int z, double vx, double vz) {
        int i = index(x, z); windX[i] = vx; windZ[i] = vz;
    }

    public boolean channelMask(int x, int z) { return channelMask[index(x, z)]; }
    public void setChannelMask(int x, int z, boolean v) { channelMask[index(x, z)] = v; }
    public boolean lakeMask(int x, int z) { return lakeMask[index(x, z)]; }
    public void setLakeMask(int x, int z, boolean v) { lakeMask[index(x, z)] = v; }
    public boolean seaMask(int x, int z) { return seaMask[index(x, z)]; }
    public void setSeaMask(int x, int z, boolean v) { seaMask[index(x, z)] = v; }
    public boolean lockedMask(int x, int z) { return lockedMask[index(x, z)]; }
    public void setLockedMask(int x, int z, boolean v) { lockedMask[index(x, z)] = v; }

    public double supplyC(int x, int z) { return supplyC[index(x, z)]; }
    public double supplyM(int x, int z) { return supplyM[index(x, z)]; }
    public double supplyF(int x, int z) { return supplyF[index(x, z)]; }
    public double supplyWeathering(int x, int z) { return supplyWeathering[index(x, z)]; }

    public void setSupply(int x, int z, double c, double m, double f, double weathering) {
        int i = index(x, z);
        supplyC[i] = c; supplyM[i] = m; supplyF[i] = f; supplyWeathering[i] = weathering;
    }

    /** W4a 波浪/风浪能量（0..1，只读派生量；不是地形/水位权威）。 */
    public double waveEnergy(int x, int z) { return waveEnergy[index(x, z)]; }
    public void setWaveEnergy(int x, int z, double v) { waveEnergy[index(x, z)] = v; }
    /** W4a 海岸带湿润/过渡权重（0..1，只读派生量）。 */
    public double shoreWetness(int x, int z) { return shoreWetness[index(x, z)]; }
    public void setShoreWetness(int x, int z, double v) { shoreWetness[index(x, z)] = v; }

    /** 只读列视图，供诊断/应用层使用；不复制数组。 */
    public record Column(
            int x, int z, double groundE, double groundY,
            double waterVolume, double waterDepth, double waterSurfaceY, byte waterKind,
            double flowX, double flowZ, double discharge,
            int rockTypeId, int rockLayer, double regolithBlocks,
            double sand, double silt, double clay, double gravel, double solutePotential,
            double temperature, double humidity, double precipitation,
            double windX, double windZ,
            boolean channelMask, boolean lakeMask, boolean seaMask, boolean lockedMask,
            double supplyC, double supplyM, double supplyF, double supplyWeathering) { }

    public Column column(int x, int z) {
        int i = index(x, z);
        return new Column(x, z, groundE[i], groundY[i], waterVolume[i],
                waterVolume[i] / cellArea, waterSurfaceY[i], waterKind[i],
                flowX[i], flowZ[i], discharge[i],
                rockTypeId[i], rockLayer[i], regolithBlocks[i],
                sand[i], silt[i], clay[i], gravel[i], solutePotential[i], temperature[i],
                humidity[i], precipitation[i], windX[i], windZ[i], channelMask[i], lakeMask[i],
                seaMask[i], lockedMask[i], supplyC[i], supplyM[i], supplyF[i],
                supplyWeathering[i]);
    }
}
