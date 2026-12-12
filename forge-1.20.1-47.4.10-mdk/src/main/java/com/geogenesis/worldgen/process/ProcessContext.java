package com.geogenesis.worldgen.process;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.core.BaseWorldSettings;
import com.geogenesis.worldgen.erosion.ParticleErosionParams;
import com.geogenesis.worldgen.surface.SurfaceMaterial;
import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.RockType;
import com.geogenesis.worldgen.terrain.TerrainParams;
import java.util.Objects;

/** Frozen, isolated B/P definition. No application/global configuration is read here. */
public final class ProcessContext {
    public enum Mode { OFF, PARTICLE }

    /**
     * W0.5 实验开关：内部终止时把余沙沉积，缓冲边界退出记 outflux。
     * 2026-12-11 用户判定“效果一般”，默认撤回为丢弃（与既有产出一致）；
     * 需要实验时用 {@code -Dgeogenesis.erosionTerminalDeposit=true} 打开。
     */
    static final boolean TERMINAL_DEPOSIT_DEFAULT =
            "true".equals(System.getProperty("geogenesis.erosionTerminalDeposit"));

    /** 预览磁盘缓存隔离用：策略不同不得共用缓存。 */
    public static boolean terminalDepositDefault() { return TERMINAL_DEPOSIT_DEFAULT; }

    /**
     * S2.2 默认：水蚀按 regolith 厚度先耗风化层、耗尽后用基岩硬度。
     * 默认开；{@code -Dgeogenesis.regolithErosion=false} 退回纯基岩硬度。
     */
    static final boolean REGOLITH_EROSION_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.regolithErosion"));

    public static boolean regolithErosionDefault() { return REGOLITH_EROSION_DEFAULT; }

    /**
     * P1 生产升级臂：平坦区仍按概率撒点（C20/M30/F45/XS50），并在 footprint 内
     * 终止落回余沙。2026-12-12 用户目检接受，**默认开**；
     * {@code -Dgeogenesis.erosionFlatCoverage=false} 退回旧基线（坡度闸门 + 终止丢弃）。
     * identity 固定写入 {@code |flatCoverage=on|off}，两种策略不共用磁盘缓存。
     */
    static final boolean FLAT_COVERAGE_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.erosionFlatCoverage"));

    public static boolean flatCoverageDefault() { return FLAT_COVERAGE_DEFAULT; }

    /**
     * W1：用降水调制液滴撒点概率（湿区多、干区少），不改侵蚀/沉积公式。
     * 2026-12-12 用户目检接受，**默认开**；
     * {@code -Dgeogenesis.erosionClimate=false} 退回不按降水撒点的旧臂。
     * identity 固定写入 {@code |climate=on|off}，两种策略不共用磁盘缓存。
     */
    static final boolean EROSION_CLIMATE_DEFAULT =
            !"false".equals(System.getProperty("geogenesis.erosionClimate"));

    public static boolean erosionClimateDefault() { return EROSION_CLIMATE_DEFAULT; }

    /**
     * 配置开关 → 运行模式。<b>唯一的映射点</b>，不许在调用方各写一份反过来的三元表达式
     * （{@code erosionEnabled=false} 却跑粒子，是静默且昂贵的错误）。
     *
     * <p>OFF 的语义（见 {@link #assemble}）：{@code eP == eB}、零 tile 构建
     * ⇒ 整个 P 层退化为纯 B 地形，水文看到的也是同一份 B。</p>
     */
    public static Mode modeFor(boolean erosionEnabled) {
        return erosionEnabled ? Mode.PARTICLE : Mode.OFF;
    }
    public record Definition(long seed, String baseAlgorithm, TerrainParams terrain,
                             BaseWorldSettings settings, int minY, int maxY,
                             Mode mode, ParticleErosionParams particle, boolean xs,
                             float strength, boolean material, String parameterSource,
                             HeightProfile heightProfile) {
        public Definition(long seed, String baseAlgorithm, TerrainParams terrain,
                          BaseWorldSettings settings, int minY, int maxY,
                          Mode mode, ParticleErosionParams particle, boolean xs,
                          float strength, boolean material, String parameterSource) {
            this(seed, baseAlgorithm, terrain, settings, minY, maxY, mode, particle, xs,
                    strength, material, parameterSource,
                    HeightProfile.legacy(minY, maxY, terrain.seaLevel()));
        }

        public Definition {
            Objects.requireNonNull(baseAlgorithm);
            Objects.requireNonNull(terrain);
            Objects.requireNonNull(settings);
            Objects.requireNonNull(mode);
            Objects.requireNonNull(particle);
            Objects.requireNonNull(parameterSource);
            Objects.requireNonNull(heightProfile);
            if (baseAlgorithm.isBlank() || maxY <= minY || !Float.isFinite(strength)
                    || strength < 0 || !(terrain.horizontalScale() > 0)) {
                throw new IllegalArgumentException("invalid process definition");
            }
            double[] finite = {particle.dropsMul(), particle.erodeMul(), particle.cascadeStrength(),
                    particle.momentumTransfer(), particle.lrate()};
            for (double v : finite) if (!Double.isFinite(v) || v < 0) {
                throw new IllegalArgumentException("invalid particle parameter");
            }
            if (particle.iterations() < 0) throw new IllegalArgumentException("iterations");
        }
    }
    public record BaseSample(String identity, double x, double z, double eB, double yB) {}
    public static final String ALGORITHM = "BP-particle-v1;wu-grid=1;owner=48;halo=40;pad=9;"
            + "input=float(max(B,-.05));delta=float(clamped-post-minus-input);limit=.22;"
            + "blend=legacy-float-bilinear-double-symmetric10;softcap=legacy-second;"
            + "hardness=B-G-rock-at-16wu-center;hardgrid=16/11;coupling=.6;kernel=R0b;split=8";
    private final Definition definition;
    private final BaseWorldSampler base;
    private final HeightCurve curve;
    private final String baseIdentity, identity;
    private volatile com.geogenesis.worldgen.core.BaseCacheDiagnostics baseCacheDiag;

    com.geogenesis.worldgen.core.BaseCacheDiagnostics baseCacheDiagnostics() {
        if (!com.geogenesis.diagnostics.WorldGenProfiler.stutterEnabled()) return null;
        var diag = baseCacheDiag;
        if (diag != null) return diag;
        synchronized (this) {
            if (baseCacheDiag == null) baseCacheDiag = new com.geogenesis.worldgen.core.BaseCacheDiagnostics();
            return baseCacheDiag;
        }
    }

    public ProcessContext(Definition definition) {
        this.definition = Objects.requireNonNull(definition);
        // TerrainParams and its spline children are scalar/nested immutable records.
        base = new BaseWorldSampler(definition.seed(), definition.terrain(), definition.heightProfile(),
                definition.settings());
        curve = new HeightCurve(definition.terrain(), definition.heightProfile());
        String heightIdentity = definition.heightProfile().isV2()
                ? definition.heightProfile().toString()
                : definition.minY() + "|" + definition.maxY();
        baseIdentity = "B|" + definition.seed() + "|" + definition.baseAlgorithm() + "|"
                + definition.terrain() + "|" + definition.settings() + "|" + heightIdentity
                + "|horizontal=wu;vertical=e->HeightCurveY"
                // ★ 2026-12-04 骨架归位：v2 模式（-Dgeogenesis.baseProvider=v2）下整体层
                //   换成 V2 成因链 ⇒ 同一 identity 下的地形输入不同，缓存必须按模式隔离。
                //   生产模式不加后缀 —— identity 逐字符不变，生产缓存零失效。
                //   ★ 2026-12-05 阶段 4：v2 动态高度范围 + 站点级类型布局 ⇒ 再换后缀。
                + (base.usesV2BaseProvider() ? "|base=v2-envelope-37" : "");
        // Full canonical identity, not a short digest; execution budgets deliberately absent.
        identity = baseIdentity + "|P|" + ALGORITHM + "|terminal="
                + (TERMINAL_DEPOSIT_DEFAULT ? "interiorDeposit+boundaryOutflux" : "discard")
                + "|regolith=" + (REGOLITH_EROSION_DEFAULT ? "on" : "off")
                + "|flatCoverage=" + (FLAT_COVERAGE_DEFAULT ? "on" : "off")
                + "|climate=" + (EROSION_CLIMATE_DEFAULT ? "on" : "off")
                + "|" + definition.mode() + "|"
                + definition.particle() + "|xs=" + definition.xs() + "|strength="
                + Float.toHexString(definition.strength()) + "|material=" + definition.material()
                + "|seaE=" + Float.toHexString((float) curve.seaE())
                + "|source=" + definition.parameterSource();
    }
    public Definition definition() { return definition; }
    public String identity() { return identity; }
    public String baseIdentity() { return baseIdentity; }
    public boolean baseUsesV2Provider() { return base.usesV2BaseProvider(); }
    String baseCacheSamplerId() { return Integer.toHexString(System.identityHashCode(base)); }
    public BaseSample sampleBase(double x, double z) {
        TileGeometry.checkPoint(x, z);
        return baseSample(x, z, baseE(x, z));
    }
    BaseSample baseSample(double x, double z, double e) {
        double y = curve.heightFromE(e);
        if (definition.heightProfile().naturalSurfaceBounds()) {
            y = curve.clampNaturalSurface(y);
        }
        return new BaseSample(baseIdentity, x, z, e, y);
    }
    BaseSample sampleBase(double x, double z, com.geogenesis.worldgen.core.BaseCacheDiagnostics.Input input) {
        TileGeometry.checkPoint(x, z);
        return baseSample(x, z, base.sampleE(x, z, baseCacheDiagnostics(), input));
    }
    public double sampleBaseHeight(double x, double z) { return sampleBase(x, z).yB(); }
    double baseE(double x, double z) { return base.sampleE(x, z, baseCacheDiagnostics(), null); }
    double baseInputE(double x, double z, com.geogenesis.worldgen.core.BaseCacheDiagnostics diag,
                      com.geogenesis.worldgen.core.BaseCacheDiagnostics.Input input) {
        return base.sampleE(x, z, diag, input);
    }
    /** W1：单个世界点的降水（0..1）；只在 tile 级粗网格调用，不逐液滴采样。 */
    float samplePrecip(double x, double z) {
        return (float) base.sample(x, z).precipitation;
    }
    double height(double e) {
        double y = curve.heightFromE(e);
        return definition.heightProfile().naturalSurfaceBounds()
                ? curve.clampNaturalSurface(y) : y;
    }
    float seaE() { return (float) curve.seaE(); }
    double resistance(double x, double z) {
        double sx = (Math.floor(x / 16) + .5) * 16;
        double sz = (Math.floor(z / 16) + .5) * 16;
        // Value extraction only: never publish the mutable BaseColumn or its arrays.
        int rock = base.sampleTerrain(sx, sz).rockTypeId;
        return RockType.values()[rock].resistance();
    }

    /**
     * S2.2：regolith 厚度（e 单位）+ 风化层抗蚀性。out[0]=thicknessE, out[1]=resistance。
     * 只在 regolith 侵蚀实验臂调用；不改变基础高度采样。
     */
    void sampleRegolith(double x, double z, float[] out) {
        BaseColumn c = base.sample(x, z);
        SurfaceMaterial m = c.material;
        if (m == null || c.e <= 0.0 || m.regolithBlocks() <= 0.0) {
            out[0] = 0f;
            out[1] = 0.10f;
            return;
        }
        double y0 = c.height;
        double y1 = y0 + m.regolithBlocks();
        double thick = curve.eFromHeightF(y1) - curve.eFromHeightF(y0);
        out[0] = (float) Math.max(0.0, thick);
        out[1] = (float) regolithResistance(m);
    }

    /** 粒度 → 风化层抗蚀性；黏土/粉砂略高于砂砾，但整体远软于基岩。 */
    static double regolithResistance(SurfaceMaterial m) {
        return 0.05 * m.sand() + 0.10 * m.silt() + 0.15 * m.clay() + 0.05 * m.gravel();
    }
    double assemble(double eB, double delta) {
        if (definition.mode() == Mode.OFF) return eB;
        double e = eB + delta;
        if (definition.heightProfile().naturalSurfaceBounds()) {
            // v2 预设：HeightCurve 自身对 e→Y 连续收束（旧斜率 + 上界渐近），不再压 e。
            return e;
        }
        if (e <= 0) return Math.max(-1, e);
        double hi = com.geogenesis.worldgen.terrain.TerrainParams.MAX_LAND_HI_E;
        double start = hi * .97;
        if (e <= start) return e;
        double span = hi * .98 - start;
        return start + span * (1 - 1 / (1 + (e - start) / span));
    }
}
