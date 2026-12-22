package com.geogenesis.worldgen.core;

import com.geogenesis.worldgen.climate.WhittakerType;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.terrain.OceanFeatures;
import com.geogenesis.worldgen.terrain.TerrainClass;

/** 基础阶段的中立列数据；每次查询独立所有，不含MC对象和区域后处理结果。 */
public final class BaseColumn {
    public double height, e, continent, landE, coastCoord, oceanE, oceanWeight, shape;
    public double[] typeWeights;
    public TerrainClass terrainType, variantTerrain;
    public double temperature, humidity, climateContinentality, precipitation, snowLineE, oasisNoise;
    /**
     * 湿地潜力 [0,1]（★ 2026-12-23）：低海拔、湿润、低地平原 + 斑块噪声的连续场。
     * 群系分类用它产出原版 {@code swamp}/{@code mangrove_swamp}；不改高度。
     * B 场同源字段（{@code sampleCellLight} 与完整管线都带），保证预览 = 游戏。
     */
    public double wetland;
    /**
     * 盛行风强度 [0,1]（★ 2026-12-16）：取纬度风带基准速度，不含天气扰动。
     * 供群系强风变体（风袭丘陵/森林/稀树草原）使用；不改地形。
     */
    public double windStrength;
    /** 强风变体阈值（配置注入；0.62 默认）。{@code windStrength} 超过它才切风袭群系。 */
    public double windVariantThreshold = 0.62;
    public WhittakerType biomeType;
    public boolean snow;
    public int rockLayer, rockTypeId, rockSeqPacked;
    public double rockTilt;
    /**
     * ★ 阶段六（2026-11-17）：构造特征结果——火山/熔岩台地（陆侧）与
     * 海山/洋中脊/弧沟（洋侧）。{@code null} = 该点无特征或功能关闭。
     * <p>下游 {@code Cell.landFeat}/{@code oceanFeat} 由 {@code MorphCellAdapter} 拷贝，
     * 供 {@code CellGenerator.classifyTerrain} 的火山/海洋亚型分支使用。</p>
     */
    public OceanFeatures.FeatureResult oceanFeat;

    /**
     * S2.1 材料状态：风化层厚度/粒度/溶质潜力。只写材料，不参与高度；
     * {@code sampleTerrain()} 不填（它不计算气候），完整 {@code sample()} 才填。
     */
    public SurfaceMaterial material;
}
