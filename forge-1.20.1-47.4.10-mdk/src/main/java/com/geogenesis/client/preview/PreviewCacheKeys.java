package com.geogenesis.client.preview;

import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.hydrology.model.ModelHydrologyProvider;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.surface.PostProcess;
import com.geogenesis.worldgen.surface.WeatheringField;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.TerrainParams;

/**
 * 预览磁盘缓存的唯一键源。
 *
 * <p>游戏内配置屏与独立预览窗口必须用同一个键：参数、配置指纹、水文策略、
 * 地形算法/高度剖面、侵蚀开关、后处理位与 schema 版本共同隔离缓存。
 * 此前公式写在 {@link PreviewDisplay} 私有方法里，独立窗口无法复用 ⇒ 两条链的
 * 磁盘缓存天然不共享。抽到这里后两个应用层窗口调用同一个函数，游戏内行为不变。</p>
 */
public final class PreviewCacheKeys {
    /**
     * 预览缓存 schema。改动地形/水文/后处理默认产出时必须递增。
     * <p>223（2026-12-16）：v2 高度曲线改 512 预算（surfaceMaxY 400→496、陆地斜率不再沿用 320）；
     * 风场改为纬向带方向 + 气压调速度；群系气候改为区域/局地混合并加入强风变体。</p>
     * <p>224（2026-12-23）：新增 B 场 {@code wetland} 潜力 → 原版沼泽/红树林沼泽群系可达。</p>
     * <p>225（2026-12-23）：海滩群系改为 B 场几何判定（低海拔 PLAIN），恢复 beach/stony_shore/snowy_beach。</p>
     * <p>226（2026-12-23）：W4b 海岸过程（waveEnergy/shoreWetness 调制水蚀/风蚀，默认开；
     * {@code -Dgeogenesis.coastalProcess=false} 为 A/B 关闭臂）。</p>
     * <p>227（2026-12-23）：V2 默认改为自由海岸高度（去固定 c 海岸锚/浅滩地板），
     * B 高度整体变化；旧固定海岸臂为 {@code -Dgeogenesis.freeCoast=false}。</p>
     * <p>228（2026-12-23）：按用户剖面反馈，海岸斜率过渡带 0.10e→0.02e（消除固定浅台），
     * 独立起伏改为 e 空间三档（不再被海侧米→e 压缩）；自由海岸 B 高度再变。</p>
     * <p>229（2026-12-23，P0+P1）：统一 e 空间高度尺度——自由基面改 C¹ Hermite（无固定
     * c 折点）、HeightCurve 改斜率积分（过渡带 ±0.12e，无导数下凹）、独立起伏改为
     * 6-octave fBm（4000→~78wu、pers 0.70、总幅 0.38e）+ 两级域扭曲；
     * 去掉旧分段压缩与线性浅台。</p>
     * <p>230（2026-12-23，P2）：解除侵蚀核 {@code max(eB,-0.05)} 海床钳制并加
     * {@code seaAtten=exp(-depth/0.08)} 入海逐步衰减；V2 海陆局部权重改由高度域
     * {@code base.eBase} 派生（不再读 c）；P 层高度再变。</p>
     * <p>231（2026-12-24）：{@code V2ReferencePlanet.Simplex3} 在 simplex 面附近将
     * 非共享角贡献平滑归零，消除固定 {@code z=0} 采样时 x/整数（1500wu 周期）的人为竖线；
     * B 场面附近微小变化，P 层随之变化。</p>
     * <p>232（2026-12-24）：邻区 pass-1 粗格 B 代理切为默认开（W4 四窗口目检后）；
     * 局部河缘/端口种子有微差，水文产出变化。</p>
     * <p>233（2026-12-25）：V2 物性/年龄改由活跃 V2 链派生（age=构造年龄代理，crust=V2 实际陆壳），
     * B 海床丘陵幅度随年龄变化，B 高度与水文随之变化。</p>
     * <p>234（2026-12-25）：V2 岩性/地层/侵蚀硬度改用 V2 域扭曲构造采样（与高度/地壳同源），
     * 岩性带沿真实扭曲板界分布，抗蚀变化传导到 P 层高度/材料。</p>
     * <p>235（2026-12-25）：V2 非汇聚洋壳岩序改按 V2 年龄选（年轻洋脊玄武岩 vs 老洋壳沉积盖层），
     * 洋壳层厚随年龄调制；陆壳岩序/层厚不变。</p>
     * <p>236（2026-12-25）：V2 站点类型布局改用与高度/地壳同源的扭曲板界（默认开），
     * 类型份额/局部高度随真实构造带对齐。</p>
     * <p>237（2026-12-25）：删除 legacy-320 高度兼容分支；所有 profile 统一走 V2 链，
     * 自定义 HeightProfile 的高度映射从此与 V2 基底/类型布局同源。</p>
     * <p>238（2026-12-26）：湖岸贴岸连通扩张（{@code -Dgeogenesis.lakeShoreFlood}，默认开；
     * {@code =false} 为 A/B 关闭臂）——低于湖面的非河块经 4 邻连通到基准湖、且并入后不新增任何
     * 外露（自身水块不露、不把邻格干墙换成落差墙）才并入湖，消除湖岸 1~3 块的直立水墙；
     * 迭代到不动点，湖面积小幅增加。</p>
     * <p>239（2026-12-26）：河面岸顶约束（{@code -Dgeogenesis.riverTopCap}，默认开；{@code =false}
     * 为 A/B 关闭臂）——河格整数水面高过 4 邻干格整块顶面 1 块时把该格水面压到岸顶（与岸齐平），
     * 消除河道 1 块直立干墙；只改水面不改河格掩码。</p>
     * <p>240（2026-12-27）：湿地丘-洼（{@code -Dgeogenesis.wetlandPools}，默认开；{@code =false}
     * 为 A/B 关闭臂）——湿地平坦低地叠加多尺度洼坑（BaseWorldSampler.wetlandHollow），
     * 由块级逃逸高程 minimax 积水（ShoreFloodBuilder#buildWetlandPools → ColumnPlan.pool/plain drop）
     * 蓄水；河/湖基线几何不吃洼深；删除旧"湿地水膜"补丁（applyWetlandWater/writeWetlandSurface）。</p>
     */
    public static final int SCHEMA_VERSION = 240;

    private PreviewCacheKeys() { }

    /** 与 {@code PreviewDisplay.cacheSchemaHash} 原公式逐位相同。 */
    public static long of(TerrainParams params, GeoGenesisTerrain terrain) {
        long cfg = GeoGenesisConfig.configFingerprint();
        long strategy = ModelHydrologyProvider.outputStrategyFingerprint();
        long algorithm = terrain.usesMorphBase() ? 2L : 0L;
        long height = terrain.heightCurve().profile().hashCode();
        long terminal = ProcessContext.terminalDepositDefault() ? 1L : 0L;
        long regolith = ProcessContext.regolithErosionDefault() ? 1L : 0L;
        long flatCoverage = ProcessContext.flatCoverageDefault() ? 1L : 0L;
        long climate = ProcessContext.erosionClimateDefault() ? 1L : 0L;
        long hash = (((((((params.hashCode() * 31L + cfg) * 31L + strategy) * 31L + algorithm) * 31L
                + height) * 31L + terminal) * 31L + regolith) * 31L + flatCoverage) * 31L
                + SCHEMA_VERSION;
        long post = (PostProcess.ON ? 1L : 0L)
                + (ProcessContext.surfaceTileDefault() ? 2L : 0L)
                + (ProcessContext.windErosionDefault() ? 4L : 0L)
                + (ProcessContext.grainTransportDefault() ? 8L : 0L)
                + (ProcessContext.basinSedimentDefault() ? 16L : 0L)
                + (WeatheringField.DRY_SAND_SUPPLY ? 32L : 0L)
                + (PostProcess.on("geogenesis.surfaceCover") ? 64L : 0L)
                + (ProcessContext.coastalProcessDefault() ? 128L : 0L)
                // 自由海岸（默认）/旧固定海岸臂隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain.FREE_COAST ? 256L : 0L)
                // V2 物性来源（默认 V2；=false 回退 legacy）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2CrustPropertiesEnabled() ? 512L : 0L)
                // V2 岩性构造采样（默认扭曲；=false 回退原始）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2RockTectonicEnabled() ? 1024L : 0L)
                // V2 洋壳年龄岩序（默认 V2；=false 回退 btype）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler
                        .v2RockSequenceEnabled() ? 2048L : 0L)
                // V2 站点类型布局扭曲板界（默认开；=false 回退未扭曲）隔离预览缓存。
                + (com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain.SITE_LAYOUT_WARPED ? 4096L : 0L);
        hash = hash * 31L + post;
        return climate != 0L ? hash * 31L + 1L : hash;
    }
}
