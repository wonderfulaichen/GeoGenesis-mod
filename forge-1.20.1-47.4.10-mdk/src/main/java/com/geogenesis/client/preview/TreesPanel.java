package com.geogenesis.client.preview;

import com.geogenesis.config.PanelLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;

/**
 * 「树木生成」页：目录驱动的密度/树线/坡度/总开关 + 一键打开 3D 预览。
 *
 * <p>参数消费点在 {@code GeoGenesisGenerator.refreshCustomTrees → TreeTuning}，
 * 不是只画在界面上的假开关；3D 预览与「显示与色带」页的树木窗口同一实现。</p>
 */
public class TreesPanel extends DomainPanel {

    private static final int BTN_H = UiKit.H_CONTROL;
    private static final int BTN_GAP = 10;
    private int buttonY;

    public TreesPanel() {
        super(PanelLayout.Tab.TREES, "树木生成",
                "自研树在最终地形上放置；密度/树线/坡度可调，右侧可打开 3D 预览。");
    }

    @Override
    public int getHeight() {
        return super.getHeight() + BTN_H + BTN_GAP + 8;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        super.render(g, mx, my);
        buttonY = top() + super.getHeight() + BTN_GAP;
        String label = I18n.get("geogenesis.settings.trees.open_preview");
        boolean h = drawButton(g, x, buttonY, w, BTN_H, label, false, mx, my);
        if (h) {
            hoverTooltip = net.minecraft.network.chat.Component.literal(
                    I18n.get("geogenesis.settings.trees.open_preview.tooltip"));
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn == 0 && hit(x, buttonY, w, BTN_H, mx, my)) {
            // 把当前滑块值（未点「应用」也可）同步给核心，预览立即按新密度/树线/坡度生成。
            com.geogenesis.worldgen.generator.GeoGenesisGenerator.refreshCustomTrees();
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(new com.geogenesis.client.Tree3DPreviewScreen(mc.screen));
            playClick();
            return true;
        }
        return super.mouseClicked(mx, my, btn);
    }
}
