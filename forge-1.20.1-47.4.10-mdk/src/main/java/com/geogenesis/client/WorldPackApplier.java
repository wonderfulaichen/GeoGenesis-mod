package com.geogenesis.client;

import com.geogenesis.worldgen.terrain.HeightProfile;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.WorldDataConfiguration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Method;
import java.nio.file.Path;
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
            if (getSettings == null || applyPacks == null) {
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
            Consumer<WorldDataConfiguration> done = ignored -> { };
            applyPacks.invoke(screen, repo, false, done);
            LOGGER.info("[WorldProfile] applied height profile {} via datapack {}",
                    profile.id(), WorldProfileDatapack.FILE_NAME);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[WorldProfile] failed to apply world height datapack: {}", t.toString());
            return false;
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
