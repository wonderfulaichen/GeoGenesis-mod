package com.geogenesis.client.preview;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;

import java.util.List;

/**
 * 预览图层选择面板（参考 FTF `PresetEditorPage` 的 render mode 列表）。
 *
 * <p>用户反馈「相似类别可以合并」：这里不再把 17 个图层平铺，而是合并成
 * 地形 / 气候 / 群系 / 地表 / 水文 / 地质 / 成矿 七个类目；点击一个类目会
 * 在其子图层间循环，当前图层高亮并显示在类目名后。</p>
 */
public class LayerPanel extends ConfigPanel {

    private static final int BTN_H = UiKit.H_CONTROL;
    private static final int GAP = 6;
    private static final int HEADER_H = 14;

    private record Category(String label, List<GeoPalette.PreviewLayer> layers) { }

    private final PreviewDisplay preview;
    private final List<Category> categories = List.of(
            new Category("地形", List.of(GeoPalette.PreviewLayer.ELEVATION,
                    GeoPalette.PreviewLayer.RELIEF, GeoPalette.PreviewLayer.TERRAIN_TYPE)),
            new Category("气候", List.of(GeoPalette.PreviewLayer.TEMPERATURE,
                    GeoPalette.PreviewLayer.HUMIDITY, GeoPalette.PreviewLayer.PRECIPITATION,
                    GeoPalette.PreviewLayer.CONTINENTALITY, GeoPalette.PreviewLayer.LATITUDE,
                    GeoPalette.PreviewLayer.CLIMATE_ZONE)),
            new Category("群系", List.of(GeoPalette.PreviewLayer.BIOME)),
            new Category("地表", List.of(GeoPalette.PreviewLayer.SURFACE,
                    GeoPalette.PreviewLayer.SNOW)),
            new Category("水文", List.of(GeoPalette.PreviewLayer.RIVER_NETWORK,
                    GeoPalette.PreviewLayer.RIVER_TYPE)),
            new Category("地质", List.of(GeoPalette.PreviewLayer.ROCK_LAYER,
                    GeoPalette.PreviewLayer.ROCK_TYPE)),
            new Category("成矿", List.of(GeoPalette.PreviewLayer.VEIN_MAP))
    );

    private final int[] rowY = new int[categories.size()];

    public LayerPanel(PreviewDisplay preview) {
        this.preview = preview;
    }

    @Override
    public int getHeight() {
        return 2 + HEADER_H + categories.size() * (BTN_H + GAP) + 8;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        UiKit.card(g, x + 2, top() + 2, w - 4, getHeight() - 6, "预览图层", null);
        int y = top() + 8;
        g.drawString(font(), "预览类别（点击切换子图层）", x + 8, y, UiKit.C_TXT_DIM, false);
        y += HEADER_H;
        GeoPalette.PreviewLayer active = preview.getLayer();
        for (int i = 0; i < categories.size(); i++) {
            Category c = categories.get(i);
            rowY[i] = y;
            boolean contains = c.layers.contains(active);
            GeoPalette.PreviewLayer shown = contains ? active : c.layers.get(0);
            String label = c.label + "：" + I18n.get(shown.labelKey);
            boolean h = drawButton(g, x, y, w, BTN_H, label, contains, mx, my);
            if (h) {
                hoverTooltip = net.minecraft.network.chat.Component.literal(
                        "点击循环 " + c.label + " 的子图层（当前：" + I18n.get(shown.labelKey) + "）");
            }
            y += BTN_H + GAP;
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        GeoPalette.PreviewLayer active = preview.getLayer();
        for (int i = 0; i < categories.size(); i++) {
            if (!hit(x, rowY[i], w, BTN_H, mx, my)) continue;
            Category c = categories.get(i);
            List<GeoPalette.PreviewLayer> layers = c.layers;
            int idx = layers.indexOf(active);
            GeoPalette.PreviewLayer next = layers.get(idx < 0 ? 0 : (idx + 1) % layers.size());
            preview.setMode(next.ordinal());
            preview.needsClear = true;
            playClick();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int btn) { return false; }

    @Override
    public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) { return false; }
}