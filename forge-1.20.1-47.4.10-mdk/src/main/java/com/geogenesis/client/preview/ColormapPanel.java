package com.geogenesis.client.preview;

import com.geogenesis.client.preview.GeoPalette.ColormapEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 色带设置面板（「显示与色带」页内的色带子面板）：可滚动色带列表（带缩略图）+ 重置高度按钮。
 * 选中色带直接调用 {@link GeoPalette#setActiveColormap}；重置高度调用 {@link PreviewDisplay#resetHeightBounds}。
 */
public class ColormapPanel extends ConfigPanel {

    private final PreviewDisplay preview;
    private final List<ColormapOption> options = new ArrayList<>();
    private final ColormapListPanel listPanel;
    private int listH;
    /** 列表相对内容区顶部的偏移（★ v7：标题改由 ConfigPanelHost 画，不再预留 24px）。 */
    private static final int LIST_OFF = 2;
    private static final int BTN_OFF = 10;
    /** ★ v15：按钮高统一引用 UiKit。 */
    private static final int BTN_H = UiKit.H_CONTROL;

    public ColormapPanel(PreviewDisplay preview) {
        this.preview = preview;
        List<ColormapEntry> entries = GeoPalette.getColormapEntries();
        ColormapEntry active = GeoPalette.getActiveColormap();
        for (ColormapEntry e : entries) {
            boolean isActive = e.name().equals(active.name());
            options.add(new ColormapOption(e, isActive, () -> {
                GeoPalette.setActiveColormap(e);
                for (ColormapOption o : options) o.setActive(o.entry == e);
                preview.forceRefresh();
                playClick();
            }));
        }
        listPanel = new ColormapListPanel(options);
    }

    /**
     * 内容高度（★ v72：列表按内容全高展开）。
     *
     * <p>旧实现给列表一个 120~260 的固定视口，溢出部分靠内层滚轮
     * ⇒ 一个页面里出现两个滚轮目标（外层页面 + 内层列表）。
     * 现在列表展开到完整高度，滚轮只归页面。</p>
     */
    @Override
    public int getHeight() {
        return LIST_OFF + listHeightFor() + BTN_OFF + UiKit.H_CONTROL + 16;
    }

    /** 列表区高度（★ v72：render 与 getHeight 共用＝内容全高）。 */
    private int listHeightFor() {
        return Math.max(120, listPanel.naturalHeight());
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        // ★ v15：标题由 ConfigPanelHost 统一画（drawHeader 已空实现）
        UiKit.card(g, x + 2, top() + 2, w - 4, getHeight() - 6, "高程色带", null);
        int ly = top() + LIST_OFF + 4;
        listH = listHeightFor();
        listPanel.setRect(x, ly, w, listH);
        listPanel.render(g, mx, my);

        int by = ly + listH + BTN_OFF;
        boolean h = drawButton(g, x, by, 150, UiKit.H_CONTROL,
                I18n.get("geogenesis.settings.heightmap.reset"), false, mx, my);
        if (h) hoverTooltip = Component.literal(I18n.get("geogenesis.settings.heightmap.restart_hint"));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (listPanel.mouseClicked(mx, my, btn)) return true;
        int by = top() + LIST_OFF + 4 + listH + BTN_OFF;
        if (hit(x, by, 150, UiKit.H_CONTROL, mx, my)) {
            // ★ 2026-12-15：这个按钮此前只触发重绘（几何/色带都不变）⇒ 死控件。
            //   现在真正恢复定稿默认色带，并同步列表选中态。
            GeoPalette.resetElevationColormap();
            for (ColormapOption o : options) o.setActive("elevation".equals(o.entry.name()));
            preview.resetHeightBounds();
            preview.forceRefresh();
            playClick();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        return listPanel.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int btn) { return false; }

    @Override
    public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) { return false; }
}
