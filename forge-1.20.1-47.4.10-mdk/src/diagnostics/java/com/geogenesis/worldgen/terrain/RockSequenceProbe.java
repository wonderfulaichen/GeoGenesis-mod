package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseWorldSampler;
import com.geogenesis.worldgen.core.BaseWorldSettings;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * V2 洋壳年龄岩序守门探针（2026-12-25，SCHEMA 235）。
 *
 * <ol>
 *   <li>合成口径：年轻非汇聚洋壳 → 纯玄武岩洋脊序列；老洋壳 → 灰岩盖层+玄武岩；
 *       汇聚海洋 → 俯冲序列；陆壳序列不受年龄影响；陆壳打包与 legacy 逐位相同。</li>
 *   <li>层厚：洋壳老壳平均层厚 > 年轻壳；陆壳层厚因子恒 1。</li>
 *   <li>生产一致性：{@code BaseWorldSampler.sampleTerrain} 的 rockTypeId 与
 *       rockSeqPacked 中第 rockLayer 层一致；开关开时洋壳有差异且陆壳零差异，
 *       开关关时与 legacy 零差异。</li>
 * </ol>
 */
public final class RockSequenceProbe {
    private static boolean pass = true;

    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 12345L;
        StratumField strata = new StratumField(seed);

        TectonicField.Sample oceanInterior = new TectonicField.Sample(0, TectonicField.INTERIOR, 1, 0, 1);
        TectonicField.Sample oceanConvergent = new TectonicField.Sample(0, TectonicField.CONVERGENT, 1, 0, 1);
        TectonicField.Sample landCraton = new TectonicField.Sample(0, TectonicField.INTERIOR, 1, 0, 1);
        TectonicField.Sample landRift = new TectonicField.Sample(0, TectonicField.DIVERGENT, 1, 0, 1);

        for (int layer = 0; layer < StratumField.LAYER_COUNT; layer++) {
            check(StratumField.rockTypeIdV2(oceanInterior, false, layer, 0.10)
                    == RockType.BASALT.ordinal(), "young ocean must be basalt at layer " + layer);
        }
        check(StratumField.rockTypeIdV2(oceanInterior, false, 0, 0.90) == RockType.LIMESTONE.ordinal(),
                "old ocean top cover limestone");
        check(StratumField.rockTypeIdV2(oceanInterior, false, 1, 0.90) == RockType.BASALT.ordinal(),
                "old ocean basement basalt");
        check(StratumField.rockTypeIdV2(oceanConvergent, false, 0, 0.10) == RockType.SHALE.ordinal(),
                "convergent ocean trench shale");
        check(StratumField.rockTypeIdV2(oceanConvergent, false, 1, 0.10) == RockType.ANDESITE.ordinal(),
                "convergent ocean arc andesite");
        check(StratumField.rockTypeIdV2(landCraton, true, 0, 0.05)
                        == StratumField.rockTypeIdV2(landCraton, true, 0, 0.95),
                "land sequence independent of ocean age");
        check(StratumField.rockTypeIdV2(landRift, true, 0, 0.05) == RockType.SANDSTONE.ordinal(),
                "rift land sandstone");

        double youngThick = 0, oldThick = 0, landMismatch = 0;
        for (int i = 0; i < 128; i++) {
            double x = i * 137.0, z = i * 91.0;
            int yp = strata.packSequenceV2(oceanInterior, false, x, z, 0.05);
            int op = strata.packSequenceV2(oceanInterior, false, x, z, 0.95);
            int lp = strata.packSequenceV2(landCraton, true, x, z, 0.3);
            int legacyLand = strata.packSequence(landCraton, true, x, z);
            if (lp != legacyLand) landMismatch++;
            for (int k = 0; k < StratumField.LAYER_COUNT; k++) {
                youngThick += StratumField.thickLevelAt(yp, k);
                oldThick += StratumField.thickLevelAt(op, k);
            }
        }
        check(oldThick > youngThick * 1.3, "old ocean layer thickness > young");
        check(landMismatch == 0, "land packed sequence bit-identical to legacy");
        System.out.printf(Locale.ROOT, "[1-2] synthetic ok; ocean thickness level mean young=%.2f old=%.2f landMismatch=%d%n",
                youngThick / (128 * 4), oldThick / (128 * 4), (int) landMismatch);

        // 生产扫描：陆壳岩性/打包与 legacy 完全一致；开关开时洋壳必须出现差异，关时全零。
        TerrainParams params = TerrainParams.defaults();
        BaseWorldSampler base = new BaseWorldSampler(seed, params, HeightProfile.v2(),
                BaseWorldSettings.defaults());
        StratumField legacyStrata = new StratumField(seed);
        int total = 0, landN = 0, seaN = 0, landDiff = 0, seaDiff = 0, packMismatch = 0;
        final int n = 41;
        final double step = 1200.0;
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                double x = (ix - n / 2) * step, z = (iz - n / 2) * step;
                var c = base.sampleTerrain(x, z);
                TectonicField.Sample ts = base.tectonicSample(x, z);
                boolean land = c.e >= 0.0;
                int layer = c.rockLayer;
                int seqId = StratumField.seqAt(c.rockSeqPacked, layer);
                if (seqId != c.rockTypeId) packMismatch++;
                int legacyRock = StratumField.rockTypeId(ts, land, layer);
                total++;
                if (land) {
                    landN++;
                    if (c.rockTypeId != legacyRock) landDiff++;
                    if (c.rockSeqPacked != legacyStrata.packSequence(ts, true, x, z)) landDiff++;
                } else {
                    seaN++;
                    if (c.rockTypeId != legacyRock) seaDiff++;
                }
            }
        }
        boolean enabled = MorphTerrainSampler.v2RockSequenceEnabled();
        check(packMismatch == 0, "production rockTypeId matches packed sequence at rockLayer");
        if (enabled) {
            check(base.v2RockSequenceActive(), "v2RockSequence expected active");
            check(seaN > 0 && seaDiff > 0, "V2 sequence changes ocean rock types");
            check(landDiff == 0, "V2 sequence leaves land rock & packing unchanged");
        } else {
            check(!base.v2RockSequenceActive(), "v2RockSequence expected inactive");
            check(seaDiff == 0 && landDiff == 0, "fallback switch-off equals legacy everywhere");
        }
        System.out.printf(Locale.ROOT,
                "[3] production n=%d land=%d sea=%d packMismatch=%d landDiff=%d seaDiff=%d enabled=%s%n",
                total, landN, seaN, packMismatch, landDiff, seaDiff, enabled);

        // 广域洋壳年龄分布（41×41 @ 8000wu 步长，覆盖 ±160,000wu，只读）：防年轻玄武岩退化/泛滥。
        int nonConvSea = 0, youngSea = 0, convSea = 0;
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                double x = (ix - n / 2) * 8000.0, z = (iz - n / 2) * 8000.0;
                if (base.sampleE(x, z) >= 0.0) continue;
                TectonicField.Sample ts = base.tectonicSample(x, z);
                if (ts.btype() == TectonicField.CONVERGENT) {
                    convSea++;
                    continue;
                }
                nonConvSea++;
                if (CrustField.ageProxy01(ts) < StratumField.V2_OCEAN_RIDGE_AGE_MAX) youngSea++;
            }
        }
        double youngFrac = nonConvSea == 0 ? 0.0 : (double) youngSea / nonConvSea;
        System.out.printf(Locale.ROOT,
                "[4] wide ocean (step=8000wu): nonConvSea=%d youngSea=%d (%.2f%%) convSea=%d%n",
                nonConvSea, youngSea, youngFrac * 100.0, convSea);
        check(nonConvSea > 100 && youngFrac > 0.01 && youngFrac < 0.80,
                "young ocean fraction non-degenerate");

        System.out.println(pass ? "ROCK SEQUENCE PASS" : "ROCK SEQUENCE FAIL");
        if (!pass) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            pass = false;
            System.out.println("FAIL: " + what);
        }
    }

    private RockSequenceProbe() { }
}
