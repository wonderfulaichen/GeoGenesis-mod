package com.geogenesis;

import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.GeoGenesisWorldData;
import com.geogenesis.worldgen.generator.GeoGenesisGenerator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 服务端 FORGE 总线事件：把真实世界种子喂给地形引擎。
 *
 * <p>原 {@code GeoGenesisGenerator.worldSeed} 写死 12345L，{@code setWorldSeed} 从无调用，
 * 导致游戏世界种子变更后地形不变（始终 12345 播种）。此处监听主世界 {@link LevelEvent.Load}，
 * 在主世界 ServerLevel 加载时写入真实种子，使地形随世界种子变化。
 *
 * <p>订阅不加 {@code value} 限定（即 CLIENT/DEDICATED_SERVER 两边都注册）：集成服务器在客户端进程、
 * 专用服务器在服务器进程都会触发 {@code LevelEvent.Load(ServerLevel)}，两种部署均覆盖。
 */
@Mod.EventBusSubscriber(modid = GeoGenesisMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class GeoGenesisServerEvents {

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel s && s.dimension() == Level.OVERWORLD
                && s.getChunkSource().getGenerator() instanceof GeoGenesisGenerator generator) {
            // Forge posts Load before initial spawn marks a new world's level data initialized.
            GeoGenesisWorldData data = GeoGenesisWorldData.get(s);
            boolean newWorld = !s.getServer().getWorldData().overworldData().isInitialized();
            data.initializeAlgorithm(newWorld);
            // 按存档级地形参数：读取（或首次冻结）当前世界参数，注入生成器/群系源。
            if (data.getParams() == null) {
                // 首次加载且尚无存档参数：把当前全局 toml 模板冻结进存档，实现 per-save 隔离。
                data.setParams(GeoGenesisConfig.INSTANCE.buildParams());
            }
            int expectedMinY = generator.getMinY();
            int expectedMaxY = expectedMinY + generator.getGenDepth();
            if (s.getMinBuildHeight() != expectedMinY || s.getMaxBuildHeight() != expectedMaxY) {
                throw new IllegalStateException("GeoGenesis dimension height mismatch for profile "
                        + generator.heightProfile().id() + ": generator=[" + expectedMinY + ","
                        + expectedMaxY + ") dimension=[" + s.getMinBuildHeight() + ","
                        + s.getMaxBuildHeight() + ")");
            }
            GeoGenesisGenerator.bindWorld(s.getSeed(), data.getParams(), data.usesMorphBase(),
                    generator.heightProfile());
            generator.initializeForWorld();
        }
    }

    /**
     * <b>用玩家在沙盘上选的落点作为世界出生点</b>（★ v35）。
     *
     * <p>用户：「让它真的生效 —— 这个标记应该直接决定世界生成的出生点，
     * 而不只是画个十字。」</p>
     *
     * <p>Forge 在 {@code MinecraftServer.setInitialSpawn} 里放过这个<b>可取消</b>事件，
     * 只在 {@code !isInitialized()} 时触发（即"建新世界"这一刻）。
     * 取消它 + {@code setDefaultSpawnPos} ⇒ 原版不再随机找出生点，
     * 随后 {@code prepareLevels} 直接围着所选落点生成出生点区块。</p>
     *
     * <p>委托给 {@code SpawnPositionHandler}，保持本类只做事件登记。</p>
     */
    @SubscribeEvent
    public static void onCreateSpawnPosition(LevelEvent.CreateSpawnPosition event) {
        com.geogenesis.worldgen.spawn.SpawnPositionHandler.onCreateSpawnPosition(event);
    }

    /**
     * ★ 2026-09-18：世界卸载时打一份<b>全流程诊断总计</b>。
     *
     * <p>为什么需要：全流程 profiler 的滚动汇总每 N 块打一次，<b>最后不足 N 块的那段</b>
     * 不会被包含 ⇒ 需要一次收尾总计。本方法只读统计、不改任何生成逻辑。</p>
     *
     * <p>⚠ 与 {@code GeoGenesisConfig} 的读取一样，探针/预览进程没有 Forge 生命周期
     * ⇒ 本方法只在真实服务端事件里触发，天然安全。</p>
     */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel s && s.dimension() == Level.OVERWORLD) {
            GeoGenesisGenerator.unbindWorld();
            com.geogenesis.diagnostics.WorldGenProfiler.reportNow("世界卸载总计");
            // ★ v38：世界卸载 ⇒ 重置落成动画的会话状态。
            //   ⚠ 不能放在 LevelEvent.Load 里：动画播放期间也可能触发 Load，
            //     那样会把 played 清成 false 导致动画重播。
            com.geogenesis.client.reveal.RevealScreenHook.resetSession();
        }
    }

    // #region agent log: 服务器 tick 停顿
    @SubscribeEvent
    public static void onServerTick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        com.geogenesis.diagnostics.WorldGenProfiler.stutterTick(
                event.phase == net.minecraftforge.event.TickEvent.Phase.START);
    }
    // #endregion

    private GeoGenesisServerEvents() {}
}
