package com.geogenesis.client;

import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.generator.GeoGenesisGenerator;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.CellGenerator;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * 游戏内 chunk 边界断裂扫描器（2026-08-12）。
 *
 * <p>用法：按 B 键（GeoGenesisForgeEvents 接线），以玩家为中心扫描 ±3 chunk 内所有
 * chunk 边界线（x=16k / z=16k），采样相邻块高度差 &gt; 4 块的位置。</p>
 *
 * <p>输出：完整结果写 latest.log（LOGGER，dev 环境 System.out 不可见），
 * 聊天框显示摘要（绿=无断裂 / 红=发现 N 处）。</p>
 *
 * <p>异步线程执行（主线程不卡）；重复按键忽略进行中的扫描。
 * 引擎按世界种子 + 当前配置本地重建，与服务器生成算法一致。</p>
 */
public final class InGameSeamScanner {
    private static final Logger LOGGER = LogManager.getLogger("geogenesis");
    private static final int RADIUS = 3 * 16;      // ±3 chunk（48 块半径，覆盖视野附近）
    private static final int STEP = 1;             // 边界线采样步长（块）——逐块扫描不漏
    private static final double THRESHOLD = 2.5;   // 高度差阈值（块），> 此值判定断裂（2026-08-13：4→2.5，捕获用户截图的 ~3 块断裂）
    private static volatile boolean running = false;

    private InGameSeamScanner() {}

    public static void scan(Minecraft mc) {
        if (running) {
            LOGGER.info("[SeamScan] 已有扫描进行中，忽略本次按键");
            return;
        }
        running = true;
        int px = (int) Math.floor(mc.player.getX());
        int pz = (int) Math.floor(mc.player.getZ());
        // 种子：单机取集成服务器 overworld（与 G 键配置屏同法）；联机时客户端无法获取
        // 服务器种子，扫描结果不匹配服务器地形 → 降级 seed=0 并告警。
        long seed;
        if (mc.getSingleplayerServer() != null) {
            seed = mc.getSingleplayerServer().overworld().getSeed();
        } else {
            seed = 0L;
            LOGGER.warn("[SeamScan] 非单机模式无法获取世界种子，扫描基于 seed=0，结果与服务器地形不符");
        }
        // HeightProfile：取当前世界真实纵向档位（v2/legacy 决定 e↔Y 高度映射），
        // 而不是用 params.minY/maxY 隐式拼一个 legacy profile。
        // 单机经集成服务器 overworld 的生成器读取，与实机生成同源；
        // 联机/非 GeoGenesis 生成器时拿不到服务端 profile → 不猜测，降级 legacy 并告警。
        HeightProfile resolvedProfile = resolveCurrentWorldHeightProfile(mc);
        if (resolvedProfile == null) {
            LOGGER.warn("[SeamScan] 无法安全获取当前世界 HeightProfile，扫描回退 legacy，结果可能与实机地形不符");
        }
        final HeightProfile heightProfile = resolvedProfile != null ? resolvedProfile : HeightProfile.legacy();
        new Thread(() -> {
            try {
                TerrainParams p = GeoGenesisConfig.INSTANCE.buildParams();
                // 参数取证：与独立探针 defaults 对比定位引擎差异
                LOGGER.info("[SeamScan] 引擎参数: profile={} hs={} erosionStrength={} dropsMul={}",
                    heightProfile.id(),
                    p.horizontalScale(),
                    GeoGenesisConfig.INSTANCE.erosionStrength.get(),
                    GeoGenesisConfig.INSTANCE.erosionDropsMul.get());
                CellGenerator gen = new CellGenerator(p, heightProfile, true);
                GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
                terrain.seed(seed);

                List<String> hits = new ArrayList<>();
                long t0 = System.currentTimeMillis();

                // X 边界线：x=16k，沿 z 采样（k 用 floorDiv，负坐标不截断错线）
                int kStart = Math.floorDiv(px - RADIUS, 16);
                int kEnd = Math.floorDiv(px + RADIUS, 16);
                for (int k = kStart; k <= kEnd; k++) {
                    int bx = k * 16;
                    for (int z = pz - RADIUS; z <= pz + RADIUS; z += STEP) {
                        double hL = terrain.sampleHeight(bx - 1, z);
                        double hR = terrain.sampleHeight(bx, z);
                        double d = Math.abs(hR - hL);
                        if (d > THRESHOLD) {
                            hits.add(String.format("X边界 x=%d z=%d: 左%.1f 右%.1f 差%.1f", bx, z, hL, hR, d));
                            // 剖面：断裂处两侧各 8 块（含侵蚀总高度），定位断裂形态
                            StringBuilder sb = new StringBuilder("  X剖面[");
                            for (int dx = -8; dx <= 8; dx++)
                                sb.append(String.format("%.1f ", terrain.sampleHeight(bx + dx, z)));
                            LOGGER.info("[SeamScan] X边界x={} z={} {}", bx, z, sb.append(']'));
                            // 基础场剖面（无侵蚀）：判断断裂在基础场还是侵蚀层
                            StringBuilder sbB = new StringBuilder("  X基础剖面[");
                            for (int dx = -8; dx <= 8; dx++) {
                                Cell bc = terrain.sampleCellLight(bx + dx, z);
                                sbB.append(String.format("%.1f ", bc != null ? bc.height : -1));
                            }
                            LOGGER.info("[SeamScan] X基础 x={} z={} {}", bx, z, sbB.append(']'));
                        }
                    }
                }
                // Z 边界线：z=16k，沿 x 采样
                for (int k = kStart; k <= kEnd; k++) {
                    int bz = k * 16;
                    for (int x = px - RADIUS; x <= px + RADIUS; x += STEP) {
                        double hT = terrain.sampleHeight(x, bz - 1);
                        double hB = terrain.sampleHeight(x, bz);
                        double d = Math.abs(hB - hT);
                        if (d > THRESHOLD) {
                            hits.add(String.format("Z边界 z=%d x=%d: 上%.1f 下%.1f 差%.1f", bz, x, hT, hB, d));
                            StringBuilder sb = new StringBuilder("  Z剖面[");
                            for (int dz = -8; dz <= 8; dz++)
                                sb.append(String.format("%.1f ", terrain.sampleHeight(x, bz + dz)));
                            LOGGER.info("[SeamScan] Z边界z={} x={} {}", bz, x, sb.append(']'));
                        }
                    }
                }

                long dt = System.currentTimeMillis() - t0;
                LOGGER.info("[SeamScan] seed={} center=({},{}) radius={} 耗时{}ms 发现{}处断裂",
                        seed, px, pz, RADIUS, dt, hits.size());
                for (String h : hits) LOGGER.info("[SeamScan] {}", h);

                int count = hits.size();
                String summary = count == 0
                        ? "§a[地形] 周围±3chunk 无>2.5块断裂 ✓"
                        : "§c[地形] 发现 " + count + " 处断裂(>2.5块)，详情见 latest.log";
                mc.execute(() -> {
                    if (mc.player != null)
                        mc.player.displayClientMessage(Component.literal(summary), false);
                });
            } catch (Exception e) {
                LOGGER.error("[SeamScan] 扫描失败", e);
            } finally {
                running = false;
            }
        }, "geogenesis-seam-scan").start();
    }

    /**
     * 只读获取当前世界真实 {@link HeightProfile}（不触发任何区块生成）。
     *
     * <p>单机：经集成服务器 overworld 的 {@code ChunkGenerator} 读取，与
     * {@code GeoGenesisServerEvents} 绑定世界时用的是同一份 profile；这也是
     * {@code GeoGenesisConfigScreen#currentGenerator} 已用的安全入口。</p>
     *
     * <p>非单机、或生成器不是 {@link GeoGenesisGenerator} 时返回 {@code null}
     * —— 客户端无法安全拿到服务端的 profile，调用方据此降级 legacy 并告警，
     * <b>不凭配置猜测</b>。</p>
     */
    private static HeightProfile resolveCurrentWorldHeightProfile(Minecraft mc) {
        try {
            var server = mc.getSingleplayerServer();
            if (server != null) {
                var level = server.overworld();
                if (level != null
                        && level.getChunkSource().getGenerator() instanceof GeoGenesisGenerator generator) {
                    return generator.heightProfile();
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[SeamScan] 读取当前世界 HeightProfile 失败", t);
        }
        return null;
    }
}
