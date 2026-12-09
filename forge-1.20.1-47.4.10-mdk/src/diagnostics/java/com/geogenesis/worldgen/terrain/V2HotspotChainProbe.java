package com.geogenesis.worldgen.terrain;

import java.util.Locale;

/**
 * 海洋大形探针（2026-12-09）：统计 v2 岛弧链峰出水与热点链在窗口内的覆盖。
 *
 * <p>只读诊断，不启动 MC。用法：
 * {@code gradlew runV2HotspotChainProbe -PprobeArgs="seed size radiusWu cx cz"}</p>
 *
 * <p>演出：用固定海床基面 e（深海 −0.30 / 弧带 −0.25）调用两个特征源，
 * 统计「有增量/有出水」的格点与峰值，判断机制是否可达、密度是否合理。
 * 真正的高度/形态仍以生产图为准。</p>
 */
public final class V2HotspotChainProbe {
    private V2HotspotChainProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 9_139_912_035_078_620_160L;
        int size = args.length > 1 ? Integer.parseInt(args[1]) : 80;
        double radius = args.length > 2 ? Double.parseDouble(args[2]) : 5_000.0;
        double cx = args.length > 3 ? Double.parseDouble(args[3]) : 4_520.0;
        double cz = args.length > 4 ? Double.parseDouble(args[4]) : 9_868.0;
        TerrainParams params = TerrainParams.defaults();
        TectonicField tectonic = new TectonicField(seed, params,
                TectonicField.Parameters.v2ReferenceParameters());
        // 真实 V2 基面（热点/弧的门控与生产同源；探针不再用固定 -0.30 近似）。
        com.geogenesis.worldgen.terrain.morph.V2BaseProvider provider =
                com.geogenesis.worldgen.terrain.morph.V2BaseProvider.create(
                        seed, params.horizontalScale(), tectonic);
        V2HotspotChainField hotspots = new V2HotspotChainField(seed,
                (x, z) -> tectonic.sample(x, z));
        OceanFeatures arcs = new OceanFeatures();
        arcs.seed(seed);
        arcs.setV2Landmarks(true);

        int hsCells = 0;
        int hsEmerge = 0;
        double hsMax = 0.0;
        int arcCells = 0;
        int arcEmerge = 0;
        double arcMax = 0.0;
        double step = 2.0 * radius / (size - 1);
        for (int j = 0; j < size; j++) {
            double z = cz - radius + j * step;
            for (int i = 0; i < size; i++) {
                double x = cx - radius + i * step;
                TectonicField.Sample ts = tectonic.sample(x, z);
                double baseE = provider.sample(x, z, null).baseE();
                double[] hs = hotspots.compute(x, z, baseE);
                if (hs[0] > 0.02) hsCells++;
                if (hs[1] > 0.0) hsEmerge++;
                hsMax = Math.max(hsMax, hs[0]);
                OceanFeatures.FeatureResult f = arcs.compute(x, z,
                        Math.min(baseE, 0.0), baseE, ts, 0.10);
                if (f.arc > 0.02) arcCells++;
                if (f.emerge > 0.0) arcEmerge++;
                arcMax = Math.max(arcMax, f.arc);
            }
        }
        double areaFrac = 1.0 / (size * size);
        System.out.printf(Locale.ROOT,
                "[窗口] %d² 中心 (%.0f, %.0f) 半径 %.0f wu 步长 %.1f%n",
                size, cx, cz, radius, step);
        System.out.printf(Locale.ROOT,
                "[热点] 有增量 %.2f%%  有出水 %.2f%%  峰值 %.3f e%n",
                hsCells * areaFrac * 100.0, hsEmerge * areaFrac * 100.0, hsMax);
        System.out.printf(Locale.ROOT,
                "[岛弧] 有增量 %.2f%%  有出水 %.2f%%  峰值 %.3f e%n",
                arcCells * areaFrac * 100.0, arcEmerge * areaFrac * 100.0, arcMax);
        System.out.println(hsCells > 0 ? "热点：窗口内可达" : "热点：窗口内没有链（换窗口或确认概率）");
        System.out.println(arcCells > 0 ? "岛弧：窗口内可达" : "岛弧：窗口内没有汇聚带");

        // 热点格命中诊断：直接看窗口覆盖的热点格是否有链、链头在哪。
        long g0x = (long) Math.floor((cx - radius) / V2HotspotChainField.HS_GRID);
        long g0z = (long) Math.floor((cz - radius) / V2HotspotChainField.HS_GRID);
        long g1x = (long) Math.floor((cx + radius) / V2HotspotChainField.HS_GRID);
        long g1z = (long) Math.floor((cz + radius) / V2HotspotChainField.HS_GRID);
        int chains = 0;
        for (long gz = g0z; gz <= g1z; gz++) {
            for (long gx = g0x; gx <= g1x; gx++) {
                double[][] ch = hotspots.debugChainAt(
                        (gx + 0.5) * V2HotspotChainField.HS_GRID,
                        (gz + 0.5) * V2HotspotChainField.HS_GRID);
                if (ch.length == 0) continue;
                chains++;
                System.out.printf(Locale.ROOT,
                        "[链] 格(%d,%d): %d 锥，链头(%.0f,%.0f) 峰 %.3f e%n",
                        gx, gz, ch.length, ch[0][0], ch[0][1], ch[0][3]);
            }
        }
        System.out.println("[链] 窗口覆盖热点格中命中 " + chains);
    }
}
