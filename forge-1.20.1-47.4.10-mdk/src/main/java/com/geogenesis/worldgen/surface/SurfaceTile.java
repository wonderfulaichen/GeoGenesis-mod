package com.geogenesis.worldgen.surface;

/**
 * 第二阶段共享环境（I0 骨架，纯 Java，无 MC/Forge）。
 *
 * <p>一个 tile 只有这一份状态：地形、水面、材料、气候、掩膜、supply。
 * 风化/水蚀/水文/沉积/风沙/海底都应读写同一实例，禁止模块私有副本。
 * 当前只做只读适配骨架，不接生产默认。</p>
 */
public final class SurfaceTile {
    public static final byte WATER_NONE = 0;
    public static final byte WATER_RIVER = 1;
    public static final byte WATER_LAKE = 2;
    public static final byte WATER_SEA = 3;

    private final int originX;
    private final int originZ;
    private final int size;

    private final double[] groundE;
    private final double[] groundY;
    private final double[] waterVolume;
    private final double[] waterSurfaceY;
    private final byte[] waterKind;
    private final int[] rockTypeId;
    private final int[] rockLayer;
    private final double[] regolithBlocks;
    private final double[] sand;
    private final double[] silt;
    private final double[] clay;
    private final double[] gravel;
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

    public SurfaceTile(int originX, int originZ, int size) {
        if (size <= 0) throw new IllegalArgumentException("size");
        this.originX = originX;
        this.originZ = originZ;
        this.size = size;
        int n = size * size;
        groundE = new double[n];
        groundY = new double[n];
        waterVolume = new double[n];
        waterSurfaceY = new double[n];
        waterKind = new byte[n];
        rockTypeId = new int[n];
        rockLayer = new int[n];
        regolithBlocks = new double[n];
        sand = new double[n];
        silt = new double[n];
        clay = new double[n];
        gravel = new double[n];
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

    public double waterVolume(int x, int z) { return waterVolume[index(x, z)]; }
    public void setWaterVolume(int x, int z, double v) { waterVolume[index(x, z)] = v; }
    public double waterSurfaceY(int x, int z) { return waterSurfaceY[index(x, z)]; }
    public void setWaterSurfaceY(int x, int z, double v) { waterSurfaceY[index(x, z)] = v; }
    public byte waterKind(int x, int z) { return waterKind[index(x, z)]; }
    public void setWaterKind(int x, int z, byte v) { waterKind[index(x, z)] = v; }

    public int rockTypeId(int x, int z) { return rockTypeId[index(x, z)]; }
    public void setRockTypeId(int x, int z, int v) { rockTypeId[index(x, z)] = v; }
    public int rockLayer(int x, int z) { return rockLayer[index(x, z)]; }
    public void setRockLayer(int x, int z, int v) { rockLayer[index(x, z)] = v; }

    public double regolithBlocks(int x, int z) { return regolithBlocks[index(x, z)]; }
    public double sand(int x, int z) { return sand[index(x, z)]; }
    public double silt(int x, int z) { return silt[index(x, z)]; }
    public double clay(int x, int z) { return clay[index(x, z)]; }
    public double gravel(int x, int z) { return gravel[index(x, z)]; }

    public void setMaterial(int x, int z, SurfaceMaterial m) {
        int i = index(x, z);
        if (m == null) {
            regolithBlocks[i] = 0; sand[i] = silt[i] = clay[i] = gravel[i] = 0;
            return;
        }
        regolithBlocks[i] = m.regolithBlocks();
        sand[i] = m.sand(); silt[i] = m.silt(); clay[i] = m.clay(); gravel[i] = m.gravel();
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

    /** 只读列视图，供诊断/应用层使用；不复制数组。 */
    public record Column(
            int x, int z, double groundE, double groundY,
            double waterVolume, double waterSurfaceY, byte waterKind,
            int rockTypeId, int rockLayer, double regolithBlocks,
            double sand, double silt, double clay, double gravel,
            double temperature, double humidity, double precipitation,
            double windX, double windZ,
            boolean channelMask, boolean lakeMask, boolean seaMask, boolean lockedMask,
            double supplyC, double supplyM, double supplyF, double supplyWeathering) { }

    public Column column(int x, int z) {
        int i = index(x, z);
        return new Column(x, z, groundE[i], groundY[i], waterVolume[i], waterSurfaceY[i],
                waterKind[i], rockTypeId[i], rockLayer[i], regolithBlocks[i],
                sand[i], silt[i], clay[i], gravel[i], temperature[i], humidity[i],
                precipitation[i], windX[i], windZ[i], channelMask[i], lakeMask[i],
                seaMask[i], lockedMask[i], supplyC[i], supplyM[i], supplyF[i],
                supplyWeathering[i]);
    }
}
