package com.geogenesis.client.preview;

import com.geogenesis.worldgen.climate.BiomeClassifier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;

import java.util.ArrayList;
import java.util.List;

/**
 * 群系设置面板（「群系」页签）：筛选胶囊 + 群系列表 + 选中群系的调色编辑器。
 *
 * <p>参考 yardsite 的群系调色：点列表/地图选中一个群系后，可在上方直接调 R/G/B，
 * 「恢复原色 / 全部恢复」可撤销；改动只影响预览/沙盘配色，自动存到
 * {@code config/geogenesis/biome_colors.json}（{@link BiomeColorStore}），不改世界数据。</p>
 */
public class BiomesPanel extends ConfigPanel {

    private final List<BiomeEntryWidget> entries = new ArrayList<>();
    private final BiomeListPanel listPanel;
    private int filterMode = 0;

    private static final int FILTER_H = 20;
    private static final int FILTER_GAP = 4;
    private static final int FILTER_OFF = 24;
    private static final int LIST_GAP = 8;
    private static final int EDITOR_H = 104;
    private static final int EDITOR_GAP = 8;
    private static final String[] FILTER_KEYS = {
        "geogenesis.settings.biomes.filter_all",
        "geogenesis.settings.biomes.filter_land",
        "geogenesis.settings.biomes.filter_ocean",
        "geogenesis.settings.biomes.filter_cold",
        "geogenesis.settings.biomes.filter_temp",
        "geogenesis.settings.biomes.filter_hot",
        "geogenesis.settings.biomes.filter_dry"
    };

    private final PreviewDisplay preview;
    /** 面板底 y（listBottom），由 Screen 设置以填满整个面板区 */
    private int panelBottomY = 0;

    // 调色编辑器交互几何（render 时回填）
    private int dragChannel = -1;
    private final int[][] barRects = new int[3][4];
    private int[] resetRect = new int[4];
    private int[] resetAllRect = new int[4];

    public BiomesPanel(PreviewDisplay preview) {
        this.preview = preview;
        BiomeColorStore.loadIntoPalette();
        BiomeClassifier.BiomeClass[] all = BiomeClassifier.BiomeClass.values();
        for (BiomeClassifier.BiomeClass b : all) {
            int color = GeoPalette.colorForBiome(b.ordinal());
            String key = "geogenesis.biome." + b.name();
            String local = I18n.get(key);
            if (local.equals(key)) local = b.name();
            entries.add(new BiomeEntryWidget(b, color, local));
        }
        listPanel = new BiomeListPanel(entries);
        listPanel.setOnSelect(b -> preview.setSelected(GeoPalette.PreviewLayer.BIOME, b.ordinal()));
    }

    /** Screen render 前调用，告知面板底 y（listBottom）以填满整个面板区（消除底部空白） */
    public void setPanelBottom(int y) { this.panelBottomY = y; }

    private int selectedBiome() {
        if (preview.getSelectedLayer() != GeoPalette.PreviewLayer.BIOME) return -1;
        int id = preview.getSelectedId();
        return (id >= 0 && id < entries.size()) ? id : -1;
    }

    private int editorHeight() {
        return selectedBiome() >= 0 ? EDITOR_H + EDITOR_GAP : 0;
    }

    @Override
    public int getHeight() {
        int ly = listY() - top();
        return ly + listHeightFor() + 8 + 18;
    }

    private int editorY() { return top() + 2; }
    private int filterY() { return top() + 2 + editorHeight(); }
    private int listY() { return filterY() + FILTER_H + LIST_GAP; }

    private int listHeightFor() {
        listPanel.setFilter(filterMode);
        return Math.max(160, listPanel.naturalHeight());
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        int sel = selectedBiome();
        if (sel >= 0) renderEditor(g, sel, mx, my);

        int fy = filterY();
        int n = FILTER_KEYS.length;
        int fw = (w - (n - 1) * FILTER_GAP) / n;
        for (int i = 0; i < n; i++) {
            int fx = x + i * (fw + FILTER_GAP);
            drawButton(g, fx, fy, fw, FILTER_H, I18n.get(FILTER_KEYS[i]), filterMode == i, mx, my);
        }

        int ly = listY();
        int lh = listHeightFor();
        listPanel.setRect(x, ly, w, lh);
        listPanel.setFilter(filterMode);
        boolean selLayer = preview.getSelectedLayer() == GeoPalette.PreviewLayer.BIOME;
        int selId = preview.getSelectedId();
        for (BiomeEntryWidget e : entries) {
            e.setSelected(selLayer && selId >= 0 && e.biome.ordinal() == selId);
        }
        listPanel.render(g, mx, my);

        int footerY = ly + lh + 6;
        if (footerY < panelBottomY - 6 && panelBottomY > 0) {
            int shown = 0;
            for (BiomeEntryWidget e : entries) if (e.matchesFilter(filterMode)) shown++;
            String text = "共 " + shown + " / " + entries.size() + " 个群系 · 点击列表/地图选中后可调色";
            g.drawCenteredString(font(), text, x + w / 2, footerY, UiKit.C_TXT_DIM);
        }
    }

    /** 选中群系的调色条：原色/现色对照 + R/G/B 三条可拖条 + 恢复按钮。 */
    private void renderEditor(GuiGraphics g, int sel, int mx, int my) {
        int ey = editorY();
        BiomeEntryWidget entry = entries.get(sel);
        int original = GeoPalette.defaultBiomeColor(sel);
        int current = GeoPalette.colorForBiome(sel);
        String name = entry.biome.name();
        g.drawString(font(), "调色：" + name, x, ey, UiKit.C_TXT, false);
        // 原色 / 现色对照块
        int sw = 12;
        int sx = x + w - sw * 2 - 10;
        UiKit.roundRect(g, sx, ey - 1, sx + sw, ey - 1 + sw, 2, 0xFF000000 | original);
        UiKit.roundRect(g, sx + sw + 4, ey - 1, sx + sw * 2 + 4, ey - 1 + sw, 2, 0xFF000000 | current);
        if (hit(sx, ey - 1, sw, sw, mx, my)) hoverTooltip = net.minecraft.network.chat.Component.literal("原色");
        if (hit(sx + sw + 4, ey - 1, sw, sw, mx, my)) hoverTooltip = net.minecraft.network.chat.Component.literal("当前色");

        int[] ch = {(current >> 16) & 0xFF, (current >> 8) & 0xFF, current & 0xFF};
        String[] labels = {"R", "G", "B"};
        int barLabelW = 14;
        int barValW = 30;
        int barX = x + barLabelW;
        int barW = Math.max(40, w - barLabelW - barValW - 4);
        int rowY = ey + 16;
        for (int c = 0; c < 3; c++) {
            g.drawString(font(), labels[c], x, rowY + 3, UiKit.C_TXT_DIM, false);
            UiKit.roundRect(g, barX, rowY + 5, barX + barW, rowY + 11, 3, 0x30FFFFFF);
            int fillW = (int) (barW * (ch[c] / 255f));
            UiKit.roundRect(g, barX, rowY + 5, barX + Math.max(2, fillW), rowY + 11, 3,
                    0xFF000000 | (c == 0 ? 0xFF5544 : c == 1 ? 0x55FF44 : 0x4488FF));
            UiKit.roundRect(g, barX + Math.max(0, fillW - 2), rowY + 2,
                    barX + Math.min(barW, fillW + 2), rowY + 14, 2, 0xFFF2F2F2);
            g.drawString(font(), String.valueOf(ch[c]), barX + barW + 6, rowY + 3, UiKit.C_TXT_SUB, false);
            barRects[c][0] = barX;
            barRects[c][1] = rowY;
            barRects[c][2] = barW;
            barRects[c][3] = 16;
            rowY += 18;
        }
        int bw = (w - 8) / 2;
        int by = ey + EDITOR_H - 18;
        drawButton(g, x, by, bw, 18, "恢复原色", false, mx, my);
        drawButton(g, x + bw + 8, by, bw, 18, "全部恢复", false, mx, my);
        resetRect = new int[]{x, by, bw, 18};
        resetAllRect = new int[]{x + bw + 8, by, bw, 18};
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        int sel = selectedBiome();
        if (sel >= 0) {
            for (int c = 0; c < 3; c++) {
                int[] r = barRects[c];
                if (hit(r[0], r[1], r[2], r[3], mx, my)) {
                    dragChannel = c;
                    applyBar(sel, c, mx);
                    return true;
                }
            }
            if (hit(resetRect[0], resetRect[1], resetRect[2], resetRect[3], mx, my)) {
                BiomeColorStore.clear(sel);
                preview.forceRefresh();
                playClick();
                return true;
            }
            if (hit(resetAllRect[0], resetAllRect[1], resetAllRect[2], resetAllRect[3], mx, my)) {
                BiomeColorStore.clearAll();
                preview.forceRefresh();
                playClick();
                return true;
            }
        }
        int fy = filterY();
        int n = FILTER_KEYS.length;
        int fw = (w - (n - 1) * FILTER_GAP) / n;
        for (int i = 0; i < n; i++) {
            int fx = x + i * (fw + FILTER_GAP);
            if (hit(fx, fy, fw, FILTER_H, mx, my)) {
                filterMode = i;
                playClick();
                return true;
            }
        }
        return listPanel.mouseClicked(mx, my, btn);
    }

    private void applyBar(int sel, int channel, double mx) {
        int[] r = barRects[channel];
        double t = Math.max(0.0, Math.min(1.0, (mx - r[0]) / Math.max(1, r[2])));
        int value = (int) Math.round(t * 255);
        int rgb = GeoPalette.colorForBiome(sel);
        int rr = (rgb >> 16) & 0xFF, gg = (rgb >> 8) & 0xFF, bb = rgb & 0xFF;
        switch (channel) {
            case 0 -> rr = value;
            case 1 -> gg = value;
            default -> bb = value;
        }
        GeoPalette.setBiomeColor(sel, (rr << 16) | (gg << 8) | bb);
        preview.forceRefresh();
    }

    /** ★ v72：不再消费滚轮 —— 交给外层页面（列表已全高展开）。 */
    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        return false;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int btn) {
        if (dragChannel >= 0) {
            dragChannel = -1;
            BiomeColorStore.persist();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) {
        if (dragChannel >= 0) {
            int sel = selectedBiome();
            if (sel >= 0) applyBar(sel, dragChannel, mx);
            return true;
        }
        return false;
    }
}
