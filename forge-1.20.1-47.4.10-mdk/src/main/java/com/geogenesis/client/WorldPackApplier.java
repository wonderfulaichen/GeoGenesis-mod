package com.geogenesis.client;

import com.geogenesis.worldgen.generator.GeoGenesisGenerator;
import com.geogenesis.worldgen.terrain.HeightProfile;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 把 {@link WorldProfileDatapack} 挂到创建世界界面的数据包列表并触发 WorldCreationContext 重载。
 *
 * <p>1.20.1 的 {@code CreateWorldScreen#getDataPackSelectionSettings} /
 * {@code #tryApplyNewDataPacks} 是私有方法，且开发环境（official）与正式环境（SRG）
 * 名称不同，因此这里按两个名称探测反射调用，避免绑定 Mixin。</p>
 */
public final class WorldPackApplier {

    private static final Logger LOGGER = LogManager.getLogger("geogenesis");

    private WorldPackApplier() { }

    /** 异步应用后会由 MC 自己回到 CreateWorldScreen；失败只记录日志，不阻断创建流程。 */
    public static boolean apply(CreateWorldScreen screen, HeightProfile profile) {
        if (screen == null || profile == null) return false;
        try {
            WorldDataConfiguration config = screen.getUiState().getSettings().dataConfiguration();
            Method getSettings = findMethod(CreateWorldScreen.class,
                    new String[]{"getDataPackSelectionSettings", "m_267637_"},
                    WorldDataConfiguration.class);
            Method applyPacks = findMethod(CreateWorldScreen.class,
                    new String[]{"tryApplyNewDataPacks", "m_269443_"},
                    PackRepository.class, boolean.class, Consumer.class);
            Method applyConfig = findMethod(CreateWorldScreen.class,
                    new String[]{"applyNewPackConfig", "m_269431_"},
                    PackRepository.class, WorldDataConfiguration.class, Consumer.class);
            if (getSettings == null || (applyPacks == null && applyConfig == null)) {
                LOGGER.warn("[WorldProfile] CreateWorldScreen datapack APIs not found; skip world height pack");
                return false;
            }
            Object pair = getSettings.invoke(screen, config);
            if (!(pair instanceof com.mojang.datafixers.util.Pair<?, ?> p)) {
                LOGGER.warn("[WorldProfile] getDataPackSelectionSettings returned null; skip world height pack");
                return false;
            }
            if (!(p.getFirst() instanceof Path dir) || !(p.getSecond() instanceof PackRepository repo)) {
                LOGGER.warn("[WorldProfile] unexpected datapack settings: {}", pair);
                return false;
            }
            Path zip = dir.resolve(WorldProfileDatapack.FILE_NAME);
            WorldProfileDatapack.write(zip, profile);
            repo.reload();
            if (!repo.addPack("file/" + zip.getFileName())) {
                // 已选中同一文件：reload 已重新读取新内容，继续应用当前选择。
                LOGGER.debug("[WorldProfile] existing pack kept selected: {}", zip);
            }
            // 数据包重载会按当前选中的维度重新编码生成器；若仍保留默认 v2-512，
            // 而 dimension_type 已来自新数据包的自定义高度，level.dat 会写入不一致的
            // generator.height_profile 与 dimension_type，服务端加载时直接崩溃。
            // 这里先把 UI 中的主世界生成器同步为本次 profile，重载后两边保持一致。
            syncOverworldProfile(screen, profile);
            Consumer<WorldDataConfiguration> done = ignored -> { };
            if (applyConfig != null) {
                // 直接走私有 applyNewPackConfig：它无条件按新配置重载数据包与世界生成注册表。
                // tryApplyNewDataPacks 在 enabled 列表未变（例如同一会话第二次点“完成”）时会短路，
                // 不重读刚改写的 zip，导致高度 profile 与 dimension_type 再次不同步。
                List<String> enabled = new ArrayList<>(repo.getSelectedIds());
                List<String> disabled = new ArrayList<>();
                for (String id : repo.getAvailableIds()) {
                    if (!enabled.contains(id)) disabled.add(id);
                }
                WorldDataConfiguration newConfig = new WorldDataConfiguration(
                        new DataPackConfig(enabled, disabled), config.enabledFeatures());
                applyConfig.invoke(screen, repo, newConfig, done);
            } else {
                applyPacks.invoke(screen, repo, false, done);
            }
            LOGGER.info("[WorldProfile] applied height profile {} via datapack {}",
                    profile.id(), WorldProfileDatapack.FILE_NAME);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[WorldProfile] failed to apply world height datapack: {}", t.toString());
            return false;
        }
    }

    private static void syncOverworldProfile(CreateWorldScreen screen, HeightProfile profile) {
        try {
            screen.getUiState().updateDimensions((registryAccess, dimensions) -> {
                ChunkGenerator current = dimensions.overworld();
                if (!(current instanceof GeoGenesisGenerator geo)) return dimensions;
                if (geo.heightProfile().equals(profile)) return dimensions;
                return dimensions.replaceOverworldGenerator(registryAccess,
                        new GeoGenesisGenerator(geo.getBiomeSource(), profile));
            });
        } catch (Throwable t) {
            LOGGER.warn("[WorldProfile] failed to sync generator height_profile: {}", t.toString());
        }
    }

    private static Method findMethod(Class<?> type, String[] names, Class<?>... params) {
        for (String name : names) {
            try {
                Method m = type.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                // try next name (official / SRG)
            }
        }
        return null;
    }
}
