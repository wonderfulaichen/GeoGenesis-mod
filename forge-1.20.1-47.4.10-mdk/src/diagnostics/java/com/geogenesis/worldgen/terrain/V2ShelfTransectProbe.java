package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteTerrain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 浅滩外缘剖面（2026-12-10，只读诊断）：沿指定线段打印各分量，用来定位
 * 用户圈出的「浅滩平台机械切线」到底来自哪一层。
 *
 * <p>用法：{@code gradlew runV2ShelfTransectProbe -PprobeArgs="tag x0 z0 x1 z1 steps [seed] [profileId]"}</p>
 * <p>输出终端表格 + {@code build/v2-shelf-transect-<tag>.csv}。</p>
 *
 * <p>列含义：
 * <ul>
 *   <li>{@code d} —— 沿线累计距离（格，从起点算）；</li>
 *   <li>{@code c} —— V2 地壳值（陆壳占比），决定 {@code ramp()} 的陆架坡折位置；</li>
 *   <li>{@code bank} —— 岛架浅滩掩膜权重（{@code bankValueAt}，0..1），决定
 *       {@code bankFloor()} 是否把海床抬到浅滩地板；</li>
 *   <li>{@code baseM} —— 整体层基面（米，{@code V2InfiniteTerrain.sample}），
 *       即落块前、含 bankFloor/shelfRelief 的最终基面；</li>
 *   <li>{@code Y} —— {@code HeightCurve.heightFromE} 后的世界 Y（出图分层设色依据）。</li>
 * </ul>
 *
 * <p>判据：若浅色平台边缘处的跳变发生在 {@code bank 1→0}、而 {@code c} 平缓
 * ⇒ 来自 bank 掩膜；若 {@code bank≈0} 且 {@code c} 跨过坡折 ⇒ 来自 ramp。</p>
 */
public final class V2ShelfTransectProbe {
    private static final long DEFAULT_SEED = 9_139_912_035_078_620_160L;

    private V2ShelfTransectProbe() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        String tag = args[0];
        int off = 1;
        double x0 = Double.parseDouble(args[off]);
        double z0 = Double.parseDouble(args[off + 1]);
        double x1 = Double.parseDouble(args[off + 2]);
        double z1 = Double.parseDouble(args[off + 3]);
        int steps = args.length > off + 4 ? Integer.parseInt(args[off + 4]) : 120;
        long seed = args.length > off + 5 ? Long.parseLong(args[off + 5]) : DEFAULT_SEED;
        HeightProfile profile = HeightProfile.fromId(
                args.length > off + 6 ? args[off + 6] : "v2-512");

        StringBuilder csv = new StringBuilder("i,d,x,z,c,bank,baseM,Y,pvx,pvz,distRaw,convRaw,along\n");
        StringBuilder table = new StringBuilder();
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            TerrainParams params = config.params();
            config.printSummary(seed);
            MorphTerrainSampler sampler = new MorphTerrainSampler(seed, params, profile);
            V2InfiniteTerrain v2 = new V2InfiniteTerrain(seed,
                    new TectonicField(seed, params,
                            TectonicField.Parameters.v2ReferenceParameters()),
                    params.horizontalScale());
            double hs = params.horizontalScale();
            double len = Math.hypot(x1 - x0, z1 - z0);
            table.append(String.format(Locale.ROOT,
                    "%4s %8s %10s %10s %6s %6s %8s %7s %6s %6s%n",
                    "i", "d", "x", "z", "c", "bank", "baseM", "Y", "pvx", "pvz"));
            double prevBank = -1.0;
            double prevX = 0.0;
            double prevZ = 0.0;
            int cuts = 0;
            for (int i = 0; i <= steps; i++) {
                double t = (double) i / steps;
                double wx = x0 + (x1 - x0) * t;
                double wz = z0 + (z1 - z0) * t;
                double d = len * t;
                double bx = wx * hs;
                double bz = wz * hs;
                double c = v2.crustField().crust(bx, bz);
                double bank = v2.crustField().bankValueAt(bx, bz);
                double baseM = v2.sample(bx, bz).metres();
                double y = sampler.heightCurve().heightFromE(sampler.sampleColumn(wx, wz).e);
                TectonicField.Sample ts = v2.warpedTectonicSample(wx, wz);
                csv.append(String.format(Locale.ROOT,
                        "%d,%.1f,%.1f,%.1f,%.5f,%.5f,%.2f,%.2f,%.4f,%.4f,%.2f,%.4f,%.2f%n",
                        i, d, wx, wz, c, bank, baseM, y,
                        ts.plateVelX(), ts.plateVelZ(), ts.distRaw(), ts.convRaw(),
                        ts.alongCoord()));
                if (i % 2 == 0) {
                    table.append(String.format(Locale.ROOT,
                            "%4d %8.1f %10.1f %10.1f %6.3f %6.3f %8.1f %7.1f %6.3f %6.3f%n",
                            i, d, wx, wz, c, bank, baseM, y,
                            ts.plateVelX(), ts.plateVelZ()));
                }
                // 每 100 格打一次合成分解（只读诊断）：确认岛/陆相邻处的门控与各路场值。
                if (i % 10 == 0) {
                    double[] p = v2.crustField().debugBankParts(bx, bz);
                    double cont = v2.crustField().debugContinentValue(bx, bz);
                    double hot = v2.crustField().debugHotspotValue(bx, bz);
                    double arc = v2.crustField().debugArcValue(bx, bz);
                    double gt = Math.max(0.0, Math.min(1.0, (cont - 0.05) / 0.25));
                    double gate = 1.0 - gt * gt * (3.0 - 2.0 * gt);
                    table.append(String.format(Locale.ROOT,
                            "P@ x=%.0f z=%.0f cont=%.3f hot=%.3f arc=%.3f gate=%.3f "
                                    + "[bankL=%.3f bankA=%.3f bankH=%.3f]%n",
                            wx, wz, cont, hot, arc, gate, p[0], p[1], p[2]));
                }
                // 硬断处打印 bank 内部状态（只读诊断）：每边约 10 格掉 >0.15 权重。
                if (prevBank > 0.2 && prevBank - bank > 0.15 && cuts < 2) {
                    cuts++;
                    double[] p0 = v2.crustField().debugBankParts(prevX * hs, prevZ * hs);
                    double[] p1 = v2.crustField().debugBankParts(bx, bz);
                    table.append(String.format(Locale.ROOT,
                            "=== CUT x=%.0f z=%.0f -> x=%.0f z=%.0f%n"
                                    + "PARTS before=[%.3f, %.3f, %.3f] after=[%.3f, %.3f, %.3f]%n",
                            prevX, prevZ, wx, wz,
                            p0[0], p0[1], p0[2], p1[0], p1[1], p1[2]));
                    table.append(String.format(Locale.ROOT,
                            "--- TRACE BEFORE x=%.0f z=%.0f bank=%.3f%n", prevX, prevZ, prevBank));
                    table.append(v2.crustField().debugBankTrace(prevX * hs, prevZ * hs));
                    table.append(String.format(Locale.ROOT,
                            "--- TRACE AFTER  x=%.0f z=%.0f bank=%.3f%n", wx, wz, bank));
                    table.append(v2.crustField().debugBankTrace(bx, bz));
                }
                prevBank = bank;
                prevX = wx;
                prevZ = wz;
            }
        }
        Path out = Path.of("build", "v2-shelf-transect-" + tag + ".csv");
        Files.createDirectories(out.getParent());
        Files.writeString(out, csv.toString());
        System.out.print(table);
        System.out.println("[CSV] " + out.toAbsolutePath());
    }
}
