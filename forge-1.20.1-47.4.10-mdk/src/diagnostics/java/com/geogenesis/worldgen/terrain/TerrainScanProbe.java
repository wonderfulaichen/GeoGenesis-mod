package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.core.BaseColumn;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;

import java.util.Locale;

/**
 * <b>剖面扫描探针（2026-11-18）</b>——横穿用户圈出的区域，逐点打印 e / 类型 / 构造量，
 * 用于回答"这条深色带是板块边界吗""这个尖角是什么"。
 *
 * <p>用法：{@code gradlew runTerrainScanProbe -PprobeArgs="x0 z0 x1 z1 steps"}<br>
 * 沿 (x0,z0)→(x1,z1) 均匀取 {@code steps} 个点。</p>
 */
public final class TerrainScanProbe {

    private static final long SEED = 9139912035078620160L;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        double x0 = args.length > 0 ? Double.parseDouble(args[0]) : 2500;
        double z0 = args.length > 1 ? Double.parseDouble(args[1]) : -5000;
        double x1 = args.length > 2 ? Double.parseDouble(args[2]) : 1500;
        double z1 = args.length > 3 ? Double.parseDouble(args[3]) : 3000;
        int steps = args.length > 4 ? Integer.parseInt(args[4]) : 40;

        TerrainParams p = TerrainParams.defaults();
        MorphTerrainSampler smp = new MorphTerrainSampler(SEED, p, p.minY(), p.maxY());
        TectonicField tect = new TectonicField(SEED);

        System.out.printf("=== TerrainScanProbe (%.0f,%.0f) -> (%.0f,%.0f) %d 点 ===%n",
                x0, z0, x1, z1, steps);
        System.out.println("   x        z        e     水深  类型              ridge  包络  stress   distRaw  btype");
        System.out.println("-------------------------------------------------------------------------------------");

        String prevType = "";
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double x = x0 + (x1 - x0) * t;
            double z = z0 + (z1 - z0) * t;
            BaseColumn c = smp.sampleColumn(x, z);
            TectonicField.Sample ts = tect.sample(x, z);
            var of = c.oceanFeat;
            String type = c.terrainType == null ? "?" : c.terrainType.name();
            double depth = c.e < 0 ? -c.e * 127.0 : 0.0;
            boolean mark = !type.equals(prevType);
            System.out.printf(Locale.ROOT,
                    "%8.0f %8.0f  %+7.4f %6.1f  %-17s %+6.3f %5.2f  %+7.3f %7.1f  %-6s%s%n",
                    x, z, c.e, depth, type,
                    of == null ? 0 : of.ridge,
                    of == null ? 0 : of.ridgeEnvelope,
                    ts.stress(), ts.distRaw(),
                    bt(ts.btype()), mark ? "   <<< 类型切换" : "");
            prevType = type;
        }
    }

    private static String bt(int b) {
        return switch (b) {
            case TectonicField.CONVERGENT -> "汇聚";
            case TectonicField.DIVERGENT -> "离散";
            case TectonicField.TRANSFORM -> "走滑";
            default -> "内部";
        };
    }

    private TerrainScanProbe() { }
}
