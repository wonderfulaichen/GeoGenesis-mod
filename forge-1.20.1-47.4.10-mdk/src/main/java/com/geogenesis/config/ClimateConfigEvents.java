package com.geogenesis.config;

import com.geogenesis.GeoGenesisMod;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.config.ModConfigEvent;

/** 配置加载/重载时刷新气候阈值快照（应用层事件订阅，核心不感知 Forge）。 */
@Mod.EventBusSubscriber(modid = GeoGenesisMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ClimateConfigEvents {
    private ClimateConfigEvents() { }

    @SubscribeEvent
    public static void onLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == GeoGenesisConfig.SPEC) ClimateConfigAdapter.sync();
    }

    @SubscribeEvent
    public static void onReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == GeoGenesisConfig.SPEC) ClimateConfigAdapter.sync();
    }
}
