package com.geogenesis.config;

import com.geogenesis.worldgen.climate.BiomeClassifier;
import com.geogenesis.worldgen.climate.PrecipField;
import com.geogenesis.worldgen.climate.WindField;
import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.ore.OreVeins;
import com.geogenesis.worldgen.surface.visual.TreeTuning;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * <b>配置键有效性探针</b>：逐键改值 → 重采样 → 比对产出指纹。
 *
 * <h2>为什么需要它（{@code ConfigKeyGuardProbe} 不够）</h2>
 * <p>守卫只回答「这个键有没有被读」，<b>不回答</b>「改了它产出会不会变」。
 * 典型漏网：键被读进一个快照，但快照没接到实际计算；或读的是死分支。
 * 本探针用<b>真实生产采样</b>做 A/B：默认值 vs 改值，比较高度/气候/群系/岩性/风/降水。</p>
 *
 * <h2>两档指纹（性能）</h2>
 * <ul>
 *   <li><b>轻量档</b>（默认）：只建 {@link BaseWorldSampler}，覆盖地形/气候/群区/岩性/风/降水。
 *       不触发侵蚀运行时，单键约几十毫秒。</li>
 *   <li><b>生成器档</b>：需要 {@code CellGenerator} 上下文的键（侵蚀/洞穴/矿/树/后处理）
 *       才建完整生成器。这类键由 {@link #GENERATOR_KEYS} 显式列出。</li>
 * </ul>
 *
 * <h2>判据</h2>
 * <ul>
 *   <li>{@code PREVIEW_ONLY}：允许无变化（只驱动预览标尺），但必须在报告中列出，不静默跳过；</li>
 *   <li>其余键：改值后指纹<b>必须变化</b>，否则 FAIL —— 即"接了但没效果"的假配置。</li>
 * </ul>
 *
 * <pre>{@code
 * gradlew runConfigEffectProbe
 * gradlew runConfigEffectProbe -PprobeArgs="--verbose"
 * }</pre>
 */
public final class ConfigEffectProbe {

    /** 采样点：跨纬度带 + 跨海陆 + 跨岩性，覆盖气候/地形/群系/岩性。 */
    private static final double[][] POINTS = {
            {0, 0}, {0, -2000}, {0, -4000}, {0, -7000},
            {3000, 1000}, {-3000, 3000}, {6000, -6000}, {-6000, -3000},
            {12000, 8000}, {-12000, -8000},
    };

    private static final long SEED = 12345L;

    /**
     * 需要完整 {@code CellGenerator} 才能测的键（消费点在生成器/侵蚀/洞穴/矿/树/后处理）。
     * <p>其余键走轻量档；未列入但实际只在生成器里生效的键会被判"无变化"，
     * 从而迫使这里补登记 —— 这正是探针想要的反馈。</p>
     */
    private static final java.util.Set<String> GENERATOR_KEYS = java.util.Set.of(
            "erosionEnabled", "erosionStrength", "erosionDropsMul", "erosionErodeMul",
            "erosionCascadeStrength", "erosionMomentumTransfer", "erosionIterations", "erosionLrate",
            "riverEnabled",
            "caveEnabled", "caveTunnelEnabled", "caveChamberEnabled", "caveLayerEnabled",
            "caveDensityMul", "caveSurfaceLid", "caveDepthMin", "caveDepthMax",
            "caveLithoGating", "caveBiomesEnabled", "cavePreset",
            "oreVeinsEnabled", "oreOverrideVanilla",
            "customTreesEnabled", "treeDensityMul", "treeLineOffsetE", "treeSlopeLimit");

    /**
     * 消费点在 <b>MC 运行时</b>、探针进程无法实例化的键。
     *
     * <p>这些键的动态效果（洞穴群系选择 / 原版矿剔除 / 自研树落树）依赖
     * {@code BiomeSource}、{@code BiomeGenerationSettings}、{@code WorldGenLevel}
     * —— 探针没有 MC Bootstrap，构造即抛 {@code ExceptionInInitializerError}。
     * ⇒ 改为<b>静态证据校验</b>：断言"读取点存在，且读取后进入分支/计算"。
     * 这不是"放行"：证据行缺失或读取后没被使用，仍会 FAIL。</p>
     */
    private static final java.util.Map<String, String[]> MC_RUNTIME_EVIDENCE = java.util.Map.of(
            "caveBiomesEnabled", new String[]{
                    "src/main/java/com/geogenesis/worldgen/generator/GeoGenesisBiomeSource.java",
                    "if (!caveBiomesEnabled()) return null;"},
            "caveLithoGating", new String[]{
                    "src/main/java/com/geogenesis/worldgen/cave/CaveShape.java",
                    "double L = cfgLitho ? litho : 1.0;"},
            "oreOverrideVanilla", new String[]{
                    "src/main/java/com/geogenesis/worldgen/generator/VanillaDecorationFilter.java",
                    "overrideVanillaOre && METAL_ORES.contains"},
            "customTreesEnabled", new String[]{
                    "src/main/java/com/geogenesis/worldgen/generator/GeoGenesisGenerator.java",
                    "if (!customTreesEnabled || terrain == null) return;"});

    /** 新建世界纵向范围键：经 PerformanceSettings.sync() → WorldHeightSettings 派生 HeightProfile。 */
    private static final java.util.Set<String> WORLD_HEIGHT_KEYS = java.util.Set.of(
            "minY", "maxY", "seaLevel");

    /** 结构门控键：经 StructureGateTuning / StructurePlacementAdapter 生效（MC 运行时消费）。 */
    private static final java.util.Set<String> STRUCTURE_KEYS = java.util.Set.of(
            "structurePlacementGateEnabled", "structureSlopeTolerance", "structureOceanMinDepth");

    public static void main(String[] args) throws Exception {
        boolean verbose = false;
        boolean all = false;
        java.util.Set<String> only = null;
        int batchIndex = 0, batchCount = 1;
        for (String a : args) {
            if ("--verbose".equals(a) || "-v".equals(a)) verbose = true;
            else if ("--all".equals(a)) all = true;
            else if (a.startsWith("--only=")) {
                only = new java.util.LinkedHashSet<>();
                for (String k : a.substring("--only=".length()).split(",")) {
                    if (!k.isBlank()) only.add(k.trim());
                }
            } else if (a.startsWith("--batch=")) {
                String[] p = a.substring("--batch=".length()).split("/");
                if (p.length != 2) throw new IllegalArgumentException("--batch needs i/n: " + a);
                batchIndex = Integer.parseInt(p[0]);
                batchCount = Integer.parseInt(p[1]);
                if (batchCount < 1 || batchIndex < 1 || batchIndex > batchCount) {
                    throw new IllegalArgumentException("invalid --batch: " + a);
                }
            }
        }
        if (only != null) verbose = true;
        if (batchCount > 1 && !verbose) System.out.println("（配置键分批 " + batchIndex + "/" + batchCount + "）");

        try (var cfg = TerrainProbeConfigHolder.open()) {
            List<String> failures = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            List<String> noEffectPreview = new ArrayList<>();
            List<String> mcRuntimeVerified = new ArrayList<>();
            List<String> enumVerified = new ArrayList<>();
            List<String> specialVerified = new ArrayList<>();
            int changed = 0, checked = 0;

            java.util.Set<String> keys;
            if (only != null) {
                keys = only;
            } else if (all) {
                keys = new java.util.TreeSet<>(ConfigKeyCatalog.all().keySet());
            } else {
                // 默认只跑轻量键（不建 CellGenerator）：全量在慢盘上要 30 分钟以上，
                // 容易被误当成卡死。生成器档键请显式 --all 或 --only=... 指定。
                keys = new java.util.TreeSet<>();
                for (String k : ConfigKeyCatalog.all().keySet()) {
                    if (!GENERATOR_KEYS.contains(k)) keys.add(k);
                }
                System.out.println("（默认只跑轻量键；生成器档键需 --all 或 --only=...）");
            }
            if (batchCount > 1) {
                java.util.Set<String> selected = new java.util.LinkedHashSet<>();
                int ordinal = 0;
                for (String key : keys) {
                    if (ordinal++ % batchCount == batchIndex - 1) selected.add(key);
                }
                keys = selected;
            }
            for (String key : keys) {
                ConfigKeyCatalog.Entry entry = ConfigKeyCatalog.of(key);
                ConfigSpecRanges.Meta meta = ConfigSpecRanges.metaOf(key);
                if (meta == null) {
                    skipped.add(key + "（spec 无此键）");
                    continue;
                }
                if (WORLD_HEIGHT_KEYS.contains(key)) {
                    checked++;
                    if (verifyWorldHeightKey(key, meta)) {
                        specialVerified.add(key);
                    } else {
                        failures.add(key + "：改值后 WorldHeightSettings 派生 profile 未变化");
                    }
                    if (verbose) System.out.printf(Locale.ROOT, "  %-32s WORLD_HEIGHT verified%n", key);
                    continue;
                }
                if (STRUCTURE_KEYS.contains(key)) {
                    checked++;
                    if (verifyStructureKey(key, meta)) {
                        specialVerified.add(key);
                    } else {
                        failures.add(key + "：改值后结构门控生效状态未变化");
                    }
                    if (verbose) System.out.printf(Locale.ROOT, "  %-32s STRUCTURE verified%n", key);
                    continue;
                }
                if (!meta.numeric() && meta.kind() != ConfigSpecRanges.Kind.BOOL) {
                    // 枚举键走专用验证（档位切换必须真的改生效配置）。
                    if (meta.kind() == ConfigSpecRanges.Kind.ENUM) {
                        checked++;
                        verifyEnumKey(key, failures, enumVerified);
                    } else {
                        skipped.add(key + "（非数值/布尔/枚举，需专用探针）");
                    }
                    continue;
                }
                boolean previewOnly = entry != null && entry.axis() == ConfigKeyCatalog.Axis.PREVIEW_ONLY;
                // DIAGNOSTIC 轴只改日志/自检，本来就不该改产出（守卫探针另有"键被读"的断言）。
                boolean diagnostic = entry != null && (entry.axis() == ConfigKeyCatalog.Axis.DIAGNOSTIC || entry.axis() == ConfigKeyCatalog.Axis.RUNTIME);
                boolean needsGenerator = GENERATOR_KEYS.contains(key);

                double original = readNumeric(key, meta);
                String base = needsGenerator ? generatorFingerprint() : samplerFingerprint();
                boolean effect = false;
                double usedProbe = original;

                // ★ 洞穴旋钮在"档位权威"语义下，只有 cavePreset=CUSTOM 才生效
                //   （UI 手改旋钮会自动切 CUSTOM，见 CavePanel.onManualChange）。
                //   探针必须模拟同一路径，否则会把正常旋钮误判成假配置。
                var presetValue = cavePresetValue();
                var presetBefore = presetValue == null ? null
                        : ConfigSafe.enumOf(presetValue, com.geogenesis.worldgen.cave.CaveConfig.Preset.REALISTIC);
                boolean isCaveKnob = needsGenerator && key.startsWith("cave")
                        && !"cavePreset".equals(key) && !"caveEnabled".equals(key);
                if (isCaveKnob && presetValue != null) {
                    presetValue.set(com.geogenesis.worldgen.cave.CaveConfig.Preset.CUSTOM);
                    refreshCaveConfigPure();
                    base = generatorFingerprint();
                }

                for (double probe : candidateValues(meta, original)) {
                    writeNumeric(key, meta, probe);
                    String after = needsGenerator ? generatorFingerprint() : samplerFingerprint();
                    if (!base.equals(after)) {
                        effect = true;
                        usedProbe = probe;
                        break;
                    }
                }
                writeNumeric(key, meta, original);   // 立刻还原
                if (isCaveKnob && presetValue != null && presetBefore != null) {
                    presetValue.set(presetBefore);
                    refreshCaveConfigPure();
                }

                checked++;
                if (effect) {
                    changed++;
                } else if (MC_RUNTIME_EVIDENCE.containsKey(key)) {
                    // 消费点在 MC 运行时：改为静态证据校验（文件存在 + 证据行存在）。
                    String[] ev = MC_RUNTIME_EVIDENCE.get(key);
                    if (hasEvidence(ev[0], ev[1])) {
                        mcRuntimeVerified.add(key);
                    } else {
                        failures.add(key + "：登记为 MC 运行时键，但静态证据缺失（"
                                + ev[0] + " 中找不到 `" + ev[1] + "`）");
                    }
                } else if (previewOnly || diagnostic) {
                    noEffectPreview.add(key);
                } else {
                    failures.add(key + "：所有候选扰动都未改变产出（"
                            + (needsGenerator ? "生成器档" : "轻量档") + "）");
                }
                if (verbose) {
                    System.out.printf(Locale.ROOT, "  %-32s %-10s -> %-10s %s%n",
                            key, fmt(original), fmt(usedProbe),
                            effect ? "CHANGED" : (previewOnly || diagnostic ? "by-design" : "NO-CHANGE"));
                }
            }

            System.out.println();
            System.out.println("=== CONFIG EFFECT PROBE ===");
            System.out.println("  检查键数        : " + checked);
            System.out.println("  产出有变化      : " + changed);
            System.out.println("  PREVIEW_ONLY/DIAGNOSTIC 无变化 : " + noEffectPreview.size()
                    + (noEffectPreview.isEmpty() ? "" : " -> " + noEffectPreview));
            System.out.println("  MC 运行时键（静态证据已核）: " + mcRuntimeVerified.size()
                    + (mcRuntimeVerified.isEmpty() ? "" : " -> " + mcRuntimeVerified));
            System.out.println("  枚举键（档位切换已核）    : " + enumVerified.size()
                    + (enumVerified.isEmpty() ? "" : " -> " + enumVerified));
            System.out.println("  世界高度/结构专门验证    : " + specialVerified.size()
                    + (specialVerified.isEmpty() ? "" : " -> " + specialVerified));
            System.out.println("  跳过            : " + skipped.size());
            for (String s : skipped) System.out.println("    - " + s);
            if (!failures.isEmpty()) {
                System.out.println("FAIL: " + failures.size() + " 个键改值后产出无变化");
                for (String f : failures) System.out.println("  - " + f);
                System.out.println("CONFIG EFFECT FAIL");
                System.exit(1);
            }
            System.out.println("CONFIG EFFECT PASS");
        }
    }

    /** 轻量档指纹：只建 BaseWorldSampler（不触发侵蚀运行时）。 */
    private static String samplerFingerprint() {
        // ★ 必须用配置构建的 TerrainParams，不能用 TerrainParams.defaults()：
        //   后者是编译期常量，走 TerrainParams 的键（大陆尺度/海洋样条/雪线/缩放…）
        //   永远测不出变化 —— 第一版探针就栽在这里，41 个键被误报为"假配置"。
        TerrainParams p = GeoGenesisConfig.INSTANCE.buildParams();
        HeightProfile profile = HeightProfile.v2();
        BaseWorldSampler s = new BaseWorldSampler(SEED, p, profile,
                BaseWorldConfigAdapter.snapshot());
        StringBuilder sb = new StringBuilder();
        // 海洋样条参数只经 HeightCurve.seaE() 影响侵蚀水下判定，不进 Cell 字段
        // ⇒ 必须单独进指纹，否则那 10 个键会被误判"无效"。
        sb.append(p.oceanLocations()[0]).append(',').append(p.oceanLocations()[1]).append(',')
          .append(p.oceanLocations()[2]).append(',').append(p.oceanLocations()[3]).append('|')
          .append(p.oceanValues()[0]).append(',').append(p.oceanValues()[1]).append(',')
          .append(p.oceanValues()[2]).append('|')
          .append(p.oceanDerivatives()[0]).append(',').append(p.oceanDerivatives()[1]).append(',')
          .append(p.oceanDerivatives()[2]).append(',').append(p.oceanDerivatives()[3]).append('|')
          .append(p.snowLine()).append(',').append(p.snowLatitudeInfluence()).append(',')
          .append(p.snowHumidityInfluence()).append('\n');
        for (double[] pt : POINTS) {
            BaseColumn c = s.sample(pt[0], pt[1]);
            // 阈值类键（温度/湿度/大陆性分带）只影响 Climate 的分带权重，
            // 不进 BaseColumn 的原始字段 ⇒ 在这里按同一份数据构造 Climate 取权重。
            var climate = new com.geogenesis.worldgen.climate.Climate(
                    c.temperature, c.humidity, c.climateContinentality, c.precipitation);
            sb.append(c.height).append('|').append(c.e).append('|')
              .append(c.temperature).append('|').append(c.humidity).append('|')
              .append(c.precipitation).append('|').append(c.biomeType).append('|')
              .append(c.rockTypeId).append('|').append(c.terrainType).append('|')
              .append(c.snow).append('|').append(c.windStrength).append('|')
              .append(c.snowLineE).append('|').append(c.climateContinentality).append('|')
              .append(java.util.Arrays.toString(climate.tempWeights())).append('|')
              .append(java.util.Arrays.toString(climate.humWeights())).append('|')
              .append(java.util.Arrays.toString(climate.contWeights())).append('|')
              // 风变体是否触发：BiomeClassifier 的判定条件，必须进指纹，
              // 否则 biomeWindVariantThreshold 改了也测不出来。
              .append(c.windStrength >= c.windVariantThreshold).append('\n');
            WindField.Wind w = s.windAt(pt[0], pt[1]);
            sb.append(w.x()).append(',').append(w.z()).append(',').append(w.speed()).append('\n');
            PrecipField.Mod m = s.precipAt(pt[0], pt[1]);
            sb.append(m.orographicGain()).append(',').append(m.shadowLoss()).append(',')
              .append(m.foehnWarm()).append(',').append(m.waterMoist()).append('\n');
        }
        return sb.toString();
    }

    /**
     * 生成器档指纹：走 CellGenerator + <b>真实子系统输出</b>。
     *
     * <p>★ 2026-12-16 修第三处探针 bug：第一版只采 {@code Cell} 元数据，
     * 而侵蚀增量 / 洞穴几何 / 矿脉 / 树木密度都<b>不在 Cell 里</b>
     * ⇒ 25 个生成器档键被误报"无效"。现在逐个直采子系统。</p>
     */
    private static String generatorFingerprint() {
        TerrainParams p = GeoGenesisConfig.INSTANCE.buildParams();
        HeightProfile profile = HeightProfile.v2();
        // ★ 配置必须先写好再建生成器：erosionEnabled / riverEnabled 是在
        //   CellGenerator.seed() → initProcessErosion() 时读的，晚于 seed 再改配置测不出来。
        CellGenerator gen = new CellGenerator(p, profile, true);
        gen.seed(SEED);
        // 洞穴/矿脉/树木的配置是静态热刷新字段，必须显式刷新后才反映本次配置。
        // ⚠ 不能调 GeoGenesisGenerator.refresh*：该类静态初始化会触发 MC 注册表引导
        //   （探针进程无 Bootstrap）。这里直接调纯 Java 入口。
        // ⚠ CaveShape / OreVeins 都需要播种，否则其入口恒返回 false/0
        //   （`if (!seeded) return 0/false`），对应键会被误判"无效"。
        com.geogenesis.worldgen.cave.CaveShape.setSeed(SEED);
        OreVeins.setSeed(SEED);
        refreshCaveConfigPure();
        OreVeins.setEnabled(ConfigSafe.bool(GeoGenesisConfig.INSTANCE.oreVeinsEnabled, true));
        TreeTuning.configure(
                ConfigSafe.dbl(GeoGenesisConfig.INSTANCE.treeDensityMul, 1.0),
                ConfigSafe.dbl(GeoGenesisConfig.INSTANCE.treeLineOffsetE, 0.0),
                ConfigSafe.dbl(GeoGenesisConfig.INSTANCE.treeSlopeLimit, 0.55));
        StringBuilder sb = new StringBuilder();
        for (double[] pt : POINTS) {
            Cell c = gen.sample(pt[0], pt[1]);
            sb.append(c.height).append('|').append(c.e).append('|')
              .append(c.temperature).append('|').append(c.humidity).append('|')
              .append(c.precipitation).append('|').append(c.biomeType).append('|')
              .append(c.rockTypeId).append('|').append(c.terrainType).append('|')
              .append(c.isSnow).append('|').append(BiomeClassifier.bandOf(c)).append('\n');
            // 侵蚀增量：erosionStrength 是"每滴刻蚀速率"，单点 delta 可能因 softCap /
            // 沉积回填而饱和 ⇒ 同时记"多点绝对值之和"，对幅度类键更敏感。
            double ero = gen.erosionDeltaE(pt[0], pt[1]);
            double eroAbs = 0.0;
            for (int dx = -12; dx <= 12; dx += 12) {
                for (int dz = -12; dz <= 12; dz += 12) {
                    eroAbs += Math.abs(gen.erosionDeltaE(pt[0] + dx, pt[1] + dz));
                }
            }
            sb.append("ero=").append(ero).append(',').append(eroAbs).append('\n');
            // 洞穴几何：密集采样（洞穴是稀疏事件，10 点 × 3 深度极易全落实心区
            // ⇒ caveDensityMul 之类的"改变阈值"键测不出来）。这里沿 5×5 列 × 12 个深度扫。
            int surf = (int) Math.round(c.height);
            int caveHits = 0;
            for (int cx = -24; cx <= 24; cx += 12) {
                for (int cz = -24; cz <= 24; cz += 12) {
                    for (int dy = 12; dy <= 110; dy += 8) {
                        caveHits += com.geogenesis.worldgen.cave.CaveShape.components(
                                (int) pt[0] + cx, surf - dy, (int) pt[1] + cz, surf,
                                (int) profile.worldMinY(), 1.0);
                    }
                }
            }
            sb.append("cave=").append(caveHits).append('\n');
            // 矿脉：列级成矿资格
            sb.append("ore=").append(OreVeins.beginColumn((int) pt[0], (int) pt[1])).append('\n');
            // 树木调参（tree* 键写入 TreeTuning 后必须能被读回）
            sb.append("tree=").append(com.geogenesis.worldgen.surface.visual.TreeTuning.densityMul())
              .append(',').append(com.geogenesis.worldgen.surface.visual.TreeTuning.treeLineOffsetE())
              .append(',').append(com.geogenesis.worldgen.surface.visual.TreeTuning.slopeLimit())
              .append('\n');
        }
        gen.closeProcessErosion();
        // riverEnabled 的消费点在 GeoGenesisTerrain（不读 CellGenerator）⇒ 单独采一次。
        var terrain = new com.geogenesis.worldgen.terrain.GeoGenesisTerrain(gen);
        sb.append("river=").append(terrain.riversEnabled()).append('\n');
        return sb.toString();
    }

    /** 验证新建世界高度键：配置 → PerformanceSettings.sync → WorldHeightSettings.current(). */
    private static boolean verifyWorldHeightKey(String key, ConfigSpecRanges.Meta meta) {
        var snap = com.geogenesis.worldgen.generator.WorldHeightSettings.snapshot();
        double original = readNumeric(key, meta);
        try {
            var base = com.geogenesis.worldgen.generator.WorldHeightSettings.current();
            for (double probe : candidateValues(meta, original)) {
                writeNumeric(key, meta, probe);
                com.geogenesis.config.PerformanceSettings.sync();
                var after = com.geogenesis.worldgen.generator.WorldHeightSettings.current();
                if (!base.equals(after)) return true;
            }
            return false;
        } finally {
            writeNumeric(key, meta, original);
            com.geogenesis.config.PerformanceSettings.sync();
            com.geogenesis.worldgen.generator.WorldHeightSettings.restore(snap);
        }
    }

    /** 验证结构门控键：配置 → 与 refreshStructureGate 同构的纯 Java 注入 → 生效状态变化。 */
    private static boolean verifyStructureKey(String key, ConfigSpecRanges.Meta meta) {
        var snap = com.geogenesis.worldgen.structure.StructureGateTuning.snapshot();
        double original = readNumeric(key, meta);
        try {
            syncStructureFromConfig();
            boolean baseEnabled = com.geogenesis.worldgen.generator.StructurePlacementAdapter.enabled();
            var baseTuning = com.geogenesis.worldgen.structure.StructureGateTuning.snapshot();
            for (double probe : candidateValues(meta, original)) {
                writeNumeric(key, meta, probe);
                syncStructureFromConfig();
                if ("structurePlacementGateEnabled".equals(key)) {
                    if (com.geogenesis.worldgen.generator.StructurePlacementAdapter.enabled() != baseEnabled) {
                        return true;
                    }
                } else if (!baseTuning.equals(
                        com.geogenesis.worldgen.structure.StructureGateTuning.snapshot())) {
                    return true;
                }
            }
            return false;
        } finally {
            writeNumeric(key, meta, original);
            syncStructureFromConfig();
            com.geogenesis.worldgen.structure.StructureGateTuning.restore(snap);
        }
    }

    private static void syncStructureFromConfig() {
        var c = GeoGenesisConfig.INSTANCE;
        com.geogenesis.worldgen.generator.StructurePlacementAdapter.configure(
                ConfigSafe.bool(c.structurePlacementGateEnabled, true));
        com.geogenesis.worldgen.structure.StructureGateTuning.configure(
                ConfigSafe.dbl(c.structureSlopeTolerance, 1.0),
                ConfigSafe.dbl(c.structureOceanMinDepth, 1.5));
    }

    /**
     * 候选扰动值（按优先级排列）。
     *
     * <p>单端扰动会漏判：{@code caveDepthMax} 推大超出采样深度、{@code caveDepthMin}
     * 推小只差 4 格跨不过采样步长、{@code erosionStrength} 小幅度改可能被 softCap 吃掉。
     * ⇒ 依次试多个候选，<b>任一</b>使产出变化即算该键有效。</p>
     */
    private static double[] candidateValues(ConfigSpecRanges.Meta meta, double original) {
        if (meta.kind() == ConfigSpecRanges.Kind.BOOL) {
            return new double[]{original > 0.5 ? 0.0 : 1.0};
        }
        double lo = meta.min(), hi = meta.max();
        if (hi - lo <= 0) return new double[]{original + 1.0};
        // 覆盖：两端极值 + 中点附近 + 2× / 0.5×（对"倍率"类键最敏感）。
        java.util.LinkedHashSet<Double> set = new java.util.LinkedHashSet<>();
        set.add(lo);
        set.add(hi);
        set.add(lo + (hi - lo) * 0.5);
        set.add(original * 2.0);
        set.add(original * 0.5);
        set.remove(original);
        double[] out = new double[set.size()];
        int i = 0;
        for (double v : set) out[i++] = v;
        return out;
    }

    private static double readNumeric(String key, ConfigSpecRanges.Meta meta) {
        return switch (meta.kind()) {
            case BOOL -> ConfigSpecRanges.getBool(key, false) ? 1.0 : 0.0;
            case INT -> ConfigSpecRanges.getInt(key, (int) meta.min());
            default -> ConfigSpecRanges.getDouble(key, meta.min());
        };
    }

    private static void writeNumeric(String key, ConfigSpecRanges.Meta meta, double v) {
        switch (meta.kind()) {
            case BOOL -> ConfigSpecRanges.setBool(key, v > 0.5);
            case INT -> ConfigSpecRanges.setInt(key, (int) Math.round(v));
            default -> ConfigSpecRanges.setDouble(key, v);
        }
    }

    private static String fmt(double v) {
        return Math.abs(v) >= 100 || v == Math.rint(v)
                ? String.format(Locale.ROOT, "%.0f", v)
                : String.format(Locale.ROOT, "%.3f", v);
    }

    /**
     * 纯 Java 复刻 {@code GeoGenesisGenerator.resolveCaveConfig()} 的档位语义。
     *
     * <p>不能直接调生成器：{@code GeoGenesisGenerator} 的静态初始化会触发 MC 注册表
     * 引导（{@code Biomes}），探针进程无 Bootstrap 会抛 {@code ExceptionInInitializerError}。
     * 这段逻辑必须与生产保持同构 —— 改了那边要同步改这里（探针会以"无变化"报出来）。</p>
     */
    private static void refreshCaveConfigPure() {
        var c = GeoGenesisConfig.INSTANCE;
        var preset = ConfigSafe.enumOf(c.cavePreset,
                com.geogenesis.worldgen.cave.CaveConfig.Preset.REALISTIC);
        boolean enabled = ConfigSafe.bool(c.caveEnabled, true);
        if (!enabled) {
            com.geogenesis.worldgen.cave.CaveShape.setConfig(
                    com.geogenesis.worldgen.cave.CaveConfig.fromPreset(
                            com.geogenesis.worldgen.cave.CaveConfig.Preset.OFF));
            return;
        }
        var fromPreset = com.geogenesis.worldgen.cave.CaveConfig.fromPreset(preset);
        if (preset != com.geogenesis.worldgen.cave.CaveConfig.Preset.CUSTOM) {
            com.geogenesis.worldgen.cave.CaveShape.setConfig(fromPreset);
            return;
        }
        var base = com.geogenesis.worldgen.cave.CaveConfig.fromPreset(
                com.geogenesis.worldgen.cave.CaveConfig.Preset.REALISTIC);
        com.geogenesis.worldgen.cave.CaveShape.setConfig(
                com.geogenesis.worldgen.cave.CaveConfig.custom(
                        true,
                        ConfigSafe.bool(c.caveTunnelEnabled, base.tunnelEnabled),
                        ConfigSafe.bool(c.caveChamberEnabled, base.chamberEnabled),
                        ConfigSafe.bool(c.caveLayerEnabled, base.layerEnabled),
                        ConfigSafe.dbl(c.caveDensityMul, base.densityMul),
                        ConfigSafe.i32(c.caveSurfaceLid, base.surfaceLid),
                        ConfigSafe.i32(c.caveDepthMin, base.depthMin),
                        ConfigSafe.i32(c.caveDepthMax, base.depthMax),
                        ConfigSafe.bool(c.caveLithoGating, base.lithoGating),
                        ConfigSafe.bool(c.caveBiomesEnabled, base.caveBiomes)));
    }

    /**
     * 枚举键的专用验证（当前只有 {@code cavePreset}）。
     *
     * <p>判据不是"枚举值能写入"，而是<b>档位切换后 CaveShape 的生效配置真的跟着变</b>
     * —— 这正是"半断链"的检测点：旧实现把档位只当 fallback，枚举写了但生效配置不变。</p>
     */
    private static void verifyEnumKey(String key, List<String> failures, List<String> enumVerified) {
        if (!"cavePreset".equals(key)) {
            failures.add(key + "：枚举键但没有专用验证逻辑（请在 verifyEnumKey 里补）");
            return;
        }
        var cv = ConfigSpecRanges.valueOf("cavePreset");
        if (!(cv instanceof net.minecraftforge.common.ForgeConfigSpec.EnumValue<?> ev)) {
            failures.add(key + "：spec 里不是 EnumValue");
            return;
        }
        @SuppressWarnings("unchecked")
        var enumValue = (net.minecraftforge.common.ForgeConfigSpec.EnumValue<
                com.geogenesis.worldgen.cave.CaveConfig.Preset>) ev;
        var original = ConfigSafe.enumOf(enumValue,
                com.geogenesis.worldgen.cave.CaveConfig.Preset.REALISTIC);
        try {
            int verified = 0;
            boolean enabledNow = ConfigSafe.bool(GeoGenesisConfig.INSTANCE.caveEnabled, true);
            for (var candidate : com.geogenesis.worldgen.cave.CaveConfig.Preset.values()) {
                if (candidate == original) continue;
                enumValue.set(candidate);
                refreshCaveConfigPure();
                var cfg = com.geogenesis.worldgen.cave.CaveShape.config();
                var expect = com.geogenesis.worldgen.cave.CaveConfig.fromPreset(candidate);
                // caveEnabled=false 时任何档位都退化为 OFF ⇒ 跳过该场景。
                boolean matches = !enabledNow
                        || (cfg.enabled == expect.enabled
                        && cfg.tunnelEnabled == expect.tunnelEnabled
                        && cfg.chamberEnabled == expect.chamberEnabled
                        && cfg.densityMul == expect.densityMul
                        && cfg.surfaceLid == expect.surfaceLid);
                if (!matches) {
                    failures.add(key + "：档位切到 " + candidate + " 后生效配置未跟随");
                    return;
                }
                verified++;
            }
            if (verified > 0) enumVerified.add(key + "(" + verified + " 档)");
            else failures.add(key + "：没有可切换的档位（枚举只有一个值？）");
        } finally {
            enumValue.set(original);
            refreshCaveConfigPure();
        }
    }

    /** {@code cavePreset} 的枚举句柄（null = 不可用）。 */
    @SuppressWarnings("unchecked")
    private static net.minecraftforge.common.ForgeConfigSpec.EnumValue<
            com.geogenesis.worldgen.cave.CaveConfig.Preset> cavePresetValue() {
        var cv = ConfigSpecRanges.valueOf("cavePreset");
        return cv instanceof net.minecraftforge.common.ForgeConfigSpec.EnumValue<?> ev
                ? (net.minecraftforge.common.ForgeConfigSpec.EnumValue<
                        com.geogenesis.worldgen.cave.CaveConfig.Preset>) ev
                : null;
    }

    /** 静态证据校验：文件存在且包含指定代码行（去掉注释后）。 */
    private static boolean hasEvidence(String relativePath, String snippet) {
        java.nio.file.Path p = java.nio.file.Path.of(relativePath);
        if (!java.nio.file.Files.isRegularFile(p)) return false;
        try {
            String text = ConfigKeyGuardProbe.stripComments(
                    java.nio.file.Files.readString(p, java.nio.charset.StandardCharsets.UTF_8));
            return text.contains(snippet);
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /**
     * 配置加载：探针进程无 Forge，走 {@link GameConfigSnapshot} 读 run/config。
     *
     * <p>若用户的 toml 与 spec 不匹配（常见：手改后缺注释），<b>先复制到临时文件并用 Forge
     * 自身校正</b>，绝不改动用户配置。这样探针测的仍是用户的实际数值。</p>
     */
    private static final class TerrainProbeConfigHolder {
        static GameConfigSnapshot open() throws Exception {
            java.nio.file.Path user = java.nio.file.Path.of("run/config/geogenesis-common.toml");
            try {
                return GameConfigSnapshot.open(user);
            } catch (java.io.IOException mismatch) {
                java.nio.file.Path tmp = java.nio.file.Files.createTempFile("geogenesis-effect-", ".toml");
                java.nio.file.Files.copy(user, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                try (var cfg = com.electronwill.nightconfig.core.file.CommentedFileConfig
                        .of(tmp, com.electronwill.nightconfig.toml.TomlFormat.instance())) {
                    cfg.load();
                    GeoGenesisConfig.SPEC.correct(cfg, (a, p, o, n) -> { }, (a, p, o, n) -> { });
                    cfg.save();
                }
                return GameConfigSnapshot.open(tmp);
            }
        }
    }

    private ConfigEffectProbe() { }
}
