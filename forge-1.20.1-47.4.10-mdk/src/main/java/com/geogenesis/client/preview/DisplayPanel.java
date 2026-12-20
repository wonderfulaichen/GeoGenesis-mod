package com.geogenesis.client.preview;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

/**
 * 显示设置面板（「显示」页签）：帧时间/玩家/风向/边框/过滤/底图/定位等运行时显示开关。
 *
 * <p>★ 2026-12-17 布局升级（按用户「不必都排成一排，可用卡片」）：
 * 改为 3 张圆角分组卡片，卡片内开关按 2 列网格排布（窄面板自动退化为 1 列），
 * 按钮类项也在卡片内独占一组；绘制与命中仍由同一份 {@link #place(int[][], int[][])} 几何计算。</p>
 */
public class DisplayPanel extends ConfigPanel {

    private final PreviewDisplay preview;

    // 条目 id（0..10 连续）
    private static final int ITEM_FRAMETIME = 0;
    private static final int ITEM_PLAYER = 1;
    private static final int ITEM_CELL_BORDERS = 2;
    private static final int ITEM_TILE_BORDERS = 3;
    private static final int ITEM_DRAG_SIMPLIFY = 4;
    private static final int ITEM_FILTER_MODE = 5;
    private static final int ITEM_UNDERLAY = 6;
    private static final int ITEM_LOCATE_SPAWN = 7;
    private static final int ITEM_RESET_VIEW = 8;
    private static final int ITEM_WIND_ARROWS = 9;
    private static final int ITEM_ELEVATION_WATER = 10;
    private static final int ITEM_COUNT = 11;

    /** 分组：每张卡片包含的条目 id。 */
    private static final int[][] GROUP_ITEMS = {
            {ITEM_FRAMETIME, ITEM_PLAYER, ITEM_WIND_ARROWS, ITEM_CELL_BORDERS, ITEM_TILE_BORDERS},
            {ITEM_DRAG_SIMPLIFY, ITEM_FILTER_MODE, ITEM_ELEVATION_WATER, ITEM_UNDERLAY},
            {ITEM_LOCATE_SPAWN, ITEM_RESET_VIEW}
    };
    private static final String[] GROUP_TITLES = {"标记与叠加", "渲染效果", "视角与定位"};

    private static final int TOP_PAD = 6;
    private static final int CARD_TITLE_H = 20;
    private static final int CARD_PAD = 4;
    private static final int CARD_GAP = 8;
    private static final int COL_GAP = 8;
    private static final int ROW_H = UiKit.ROW_H;

    public DisplayPanel(PreviewDisplay preview) { this.preview = preview; }

    // ------------------------------------------------------------------ 几何（单一来源）

    /**
     * 计算各条目/卡片的绝对矩形。
     *
     * @param rects 输出：按条目 id 的 {x,y,w,h}；可为 null（只量高度时）
     * @param cards 输出：每张卡片 {x,y,w,h}（按组索引）；可为 null
     * @return 到所有卡片结束处的 y（不含底部留白）
     */
    private int place(int[][] rects, int[][] cards) {
        int cur = top() + TOP_PAD;
        int cardX0 = x + 2, cardX1 = x + w - 2;
        int innerX = cardX0 + 6;
        int innerW = Math.max(80, cardX1 - cardX0 - 12);
        int cols = innerW >= 260 ? 2 : 1;
        int colW = cols == 2 ? (innerW - COL_GAP) / 2 : innerW;
        for (int g = 0; g < GROUP_ITEMS.length; g++) {
            int cardTop = cur;
            cur += CARD_TITLE_H;
            int[] items = GROUP_ITEMS[g];
            for (int i = 0; i < items.length; i++) {
                int ix = innerX + (i % cols) * (colW + COL_GAP);
                int iy = cur + (i / cols) * ROW_H;
                if (rects != null) {
                    rects[items[i]] = new int[]{ix, iy, colW, ROW_H};
                }
            }
            int rows = (items.length + cols - 1) / cols;
            cur += rows * ROW_H + CARD_PAD;
            if (cards != null) {
                cards[g] = new int[]{cardX0, cardTop, cardX1 - cardX0, cur - cardTop};
            }
            cur += CARD_GAP;
        }
        return cur;
    }

    @Override
    public int getHeight() {
        int end = place(null, null);
        return (end - top()) + 12;
    }

    // ------------------------------------------------------------------ 条目属性

    private String labelOf(int id) {
        return switch (id) {
            case ITEM_FRAMETIME -> I18n.get("geogenesis.settings.general.show_frametime");
            case ITEM_PLAYER -> I18n.get("geogenesis.settings.general.show_player");
            case ITEM_CELL_BORDERS -> I18n.get("geogenesis.settings.display.cell_borders");
            case ITEM_TILE_BORDERS -> I18n.get("geogenesis.settings.display.tile_borders");
            case ITEM_DRAG_SIMPLIFY -> I18n.get("geogenesis.settings.display.drag_simplify");
            case ITEM_FILTER_MODE -> I18n.get("geogenesis.settings.display.filter_mode");
            case ITEM_UNDERLAY -> I18n.get("geogenesis.settings.display.underlay") + ": "
                    + GeoPalette.terrainUnderlayLabel(this::localize);
            case ITEM_LOCATE_SPAWN -> I18n.get("geogenesis.settings.display.locate_spawn");
            case ITEM_RESET_VIEW -> I18n.get("geogenesis.settings.display.reset_view");
            case ITEM_WIND_ARROWS -> I18n.get("geogenesis.settings.display.wind_arrows");
            case ITEM_ELEVATION_WATER -> I18n.get("geogenesis.settings.display.elevation_water");
            default -> "";
        };
    }

    private String tooltipOf(int id) {
        String key = switch (id) {
            case ITEM_FRAMETIME -> "geogenesis.settings.general.show_frametime.tooltip";
            case ITEM_PLAYER -> "geogenesis.settings.general.show_player.tooltip";
            case ITEM_CELL_BORDERS -> "geogenesis.settings.display.cell_borders.tooltip";
            case ITEM_TILE_BORDERS -> "geogenesis.settings.display.tile_borders.tooltip";
            case ITEM_DRAG_SIMPLIFY -> "geogenesis.settings.display.drag_simplify.tooltip";
            case ITEM_FILTER_MODE -> "geogenesis.settings.display.filter_mode.tooltip";
            case ITEM_UNDERLAY -> "geogenesis.settings.display.underlay.tooltip";
            case ITEM_LOCATE_SPAWN -> "geogenesis.settings.display.locate_spawn.tooltip";
            case ITEM_RESET_VIEW -> "geogenesis.settings.display.reset_view.tooltip";
            case ITEM_WIND_ARROWS -> "geogenesis.settings.display.wind_arrows.tooltip";
            case ITEM_ELEVATION_WATER -> "geogenesis.settings.display.elevation_water.tooltip";
            default -> null;
        };
        return key == null ? null : I18n.get(key);
    }

    private boolean isButton(int id) {
        return id == ITEM_UNDERLAY || id == ITEM_LOCATE_SPAWN || id == ITEM_RESET_VIEW;
    }

    private boolean stateOf(int id) {
        return switch (id) {
            case ITEM_FRAMETIME -> preview.showFrameTime;
            case ITEM_PLAYER -> preview.showPlayerMarkers;
            case ITEM_CELL_BORDERS -> preview.showCellBorders;
            case ITEM_TILE_BORDERS -> preview.showTileBorders;
            case ITEM_DRAG_SIMPLIFY -> preview.dragSimplify;
            case ITEM_FILTER_MODE -> preview.filterMode;
            case ITEM_UNDERLAY -> true;
            case ITEM_WIND_ARROWS -> preview.showWindArrows;
            case ITEM_ELEVATION_WATER -> GeoPalette.isHydrologyOnElevation();
            default -> false;
        };
    }

    /** 执行点击并返回是否消费。 */
    private boolean clickItem(int id) {
        switch (id) {
            case ITEM_FRAMETIME -> preview.showFrameTime = !preview.showFrameTime;
            case ITEM_PLAYER -> preview.showPlayerMarkers = !preview.showPlayerMarkers;
            case ITEM_CELL_BORDERS -> {
                preview.showCellBorders = !preview.showCellBorders;
                preview.needsClear = true;
            }
            case ITEM_TILE_BORDERS -> {
                preview.showTileBorders = !preview.showTileBorders;
                preview.needsClear = true;
            }
            case ITEM_DRAG_SIMPLIFY -> {
                preview.dragSimplify = !preview.dragSimplify;
                preview.needsClear = true;
            }
            case ITEM_FILTER_MODE -> {
                preview.filterMode = !preview.filterMode;
                preview.filterIds.clear();
                preview.needsClear = true;
            }
            case ITEM_UNDERLAY -> {
                GeoPalette.cycleTerrainUnderlay();
                preview.needsClear = true;
            }
            case ITEM_LOCATE_SPAWN -> preview.centerOnSpawn();
            case ITEM_RESET_VIEW -> preview.resetView();
            case ITEM_WIND_ARROWS -> {
                preview.showWindArrows = !preview.showWindArrows;
                preview.needsClear = true;
            }
            case ITEM_ELEVATION_WATER -> {
                GeoPalette.toggleHydrologyOnElevation();
                preview.needsClear = true;
            }
            default -> { return false; }
        }
        playClick();
        return true;
    }

    // ------------------------------------------------------------------ 渲染 / 交互

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        int[][] rects = new int[ITEM_COUNT][];
        int[][] cards = new int[GROUP_ITEMS.length][];
        place(rects, cards);
        for (int gi = 0; gi < GROUP_ITEMS.length; gi++) {
            int[] c = cards[gi];
            UiKit.roundRect(g, c[0], c[1], c[0] + c[2], c[1] + c[3],
                    UiKit.RADIUS_CARD, UiKit.C_CARD);
            g.fill(c[0] + 6, c[1] + 7, c[0] + 8, c[1] + 17, UiKit.C_ACCENT);
            g.drawString(font(), GROUP_TITLES[gi], c[0] + 14, c[1] + 7,
                    UiKit.C_TXT_SUB, false);
        }
        for (int id = 0; id < ITEM_COUNT; id++) {
            int[] r = rects[id];
            if (r == null) continue;
            boolean hover;
            if (isButton(id)) {
                int bh = UiKit.H_CONTROL;
                hover = hit(r[0], r[1] + (r[3] - bh) / 2, r[2], bh, mx, my);
                UiKit.button(g, r[0], r[1] + (r[3] - bh) / 2, r[2], bh,
                        labelOf(id), stateOf(id), hover);
            } else {
                hover = drawToggleRow(g, r[0], r[1], r[2], r[3], labelOf(id),
                        stateOf(id), mx, my);
            }
            if (hover) {
                String tip = tooltipOf(id);
                if (tip != null) hoverTooltip = Component.literal(tip);
            }
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn != 0) return false;
        int[][] rects = new int[ITEM_COUNT][];
        place(rects, null);
        for (int id = 0; id < ITEM_COUNT; id++) {
            int[] r = rects[id];
            if (r == null) continue;
            int ry = isButton(id) ? r[1] + (r[3] - UiKit.H_CONTROL) / 2 : r[1];
            int rh = isButton(id) ? UiKit.H_CONTROL : r[3];
            if (hit(r[0], ry, r[2], rh, mx, my)) {
                return clickItem(id);
            }
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int btn) { return false; }

    @Override public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) { return false; }

    /** 本地化：优先 I18n，缺失则回退英文表。 */
    private String localize(String key) {
        String s = I18n.get(key);
        return s.equals(key) ? GeoPalette.englishLabel(key) : s;
    }
}
