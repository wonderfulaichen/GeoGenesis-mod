package com.geogenesis.client.preview;

import com.geogenesis.client.SeedManager;
import com.geogenesis.client.UserPresetsStore;
import com.geogenesis.client.preview.mixer.MixerPanel;
import com.geogenesis.config.ConfigKeyCatalog;
import com.geogenesis.config.ConfigSpecRanges;
import com.geogenesis.config.GeoGenesisConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 配置预设面板（第 1 个标签，「预设」）。
 *
 * <p>★ 2026-12-16 升级（参考 FreeTerraForged 预设页）：</p>
 * <ul>
 *   <li>内置预设卡：悬停显示完整说明 + 将修改的键；当前配置匹配的档显示「当前」徽标；</li>
 *   <li>用户预设：单击选中后出现动作条「应用 / 更新 / 重命名 / 复制 / 删除 / 导出」，
 *       另有「保存当前 / 打开目录 / 刷新」入口；名称/说明按宽度裁剪；显示项数、修改时间、
 *       过期键数；当前匹配的预设显示「当前」；</li>
 *   <li>收藏种子：每条可单独重命名（原名不可改的缺陷修复），折叠态会话内记住。</li>
 * </ul>
 *
 * <p>★ v72 单滚轮模型不变：整页顺序排布、滚轮只归主屏页面滚动，没有内层滚动。</p>
 */
public class PresetsPanel extends ConfigPanel {

    /** 预设页需要的操作回调（由主屏实现：弹确认框 / 名称对话框 / 打开目录等）。 */
    public interface Actions {
        void applyUser(UserPresetsStore.UserPreset p);
        void overwriteUser(UserPresetsStore.UserPreset p);
        void renameUser(UserPresetsStore.UserPreset p);
        void copyUser(UserPresetsStore.UserPreset p);
        void deleteUser(UserPresetsStore.UserPreset p);
        void exportUser(UserPresetsStore.UserPreset p);
        void saveCurrent();
        void openPresetFolder();
        void reloadPresets();
        void renameFavorite(long seed);
    }

    private static final int SEED_ROW_H = UiKit.CHIP_H;
    private static final int ROW_H = UiKit.ROW_H;
    private static final int ROW_GAP = 3;
    private static final int CARD_H = 60;
    private static final int CARD_GAP = 10;
    private static final int GAP_M = 12;
    private static final int TITLE_H = 16;
    private static final int ACTION_ROW_H = 16;

    private final List<Preset> presets = PresetLibrary.all();
    private final LongSupplier getSeed;
    private final Consumer<Long> setSeed;
    private final Runnable onRefresh;
    private final Consumer<Preset> onApply;
    private final Consumer<AbstractWidget> addWidget;
    private final Actions actions;

    private final EditBox seedBox;
    private final int[] refreshRect = new int[4];
    private final int[] favRect = new int[4];

    private final List<Integer> favRowY = new ArrayList<>();
    private final List<Long> favRowSeed = new ArrayList<>();
    private final List<Integer> cardY = new ArrayList<>();
    /** 与 cardY 一一对应的内置预设引用（防"点 A 应用 B"）。 */
    private final List<Preset> cardRef = new ArrayList<>();

    /** 收藏种子折叠组件（会话内记住折叠态）。 */
    private static boolean favCollapsedSession = false;
    private final MixerPanel favSection;

    private final List<UserPresetsStore.UserPreset> userPresets = new ArrayList<>();
    private final List<Integer> userCardY = new ArrayList<>();
    private final List<String> userCardId = new ArrayList<>();
    private String selectedUserId;

    // 标题行动作链接命中矩形（每帧重算）
    private final int[] saveCurRect = new int[4];
    private final int[] openDirRect = new int[4];
    private final int[] reloadRect = new int[4];
    private final int[][] userActionRect = new int[6][4];
    /** 用户预设当前配置匹配缓存。 */
    private long lastMatchStamp = Long.MIN_VALUE;
    private String matchedBuiltinId;
    private String matchedUserId;

    public PresetsPanel(LongSupplier getSeed, Consumer<Long> setSeed, Runnable onRefresh,
                        Consumer<Preset> onApply, Consumer<AbstractWidget> addWidget,
                        Actions actions) {
        this.getSeed = getSeed;
        this.setSeed = setSeed;
        this.onRefresh = onRefresh;
        this.onApply = onApply;
        this.addWidget = addWidget;
        this.actions = actions;
        refreshUserPresets();
        favSection = new MixerPanel("收藏种子");
        favSection.setCollapsed(favCollapsedSession);
        favSection.setOnCollapseChanged(() -> favCollapsedSession = favSection.isCollapsed());
        favSection.setTitleColor(0xFFe0e0e0);
        favSection.setContentHeight(Math.max(ROW_H, favScrollH()));

        Font font = Minecraft.getInstance().font;
        seedBox = new EditBox(font, 0, 0, 200, SEED_ROW_H, C("种子"));
        seedBox.setMaxLength(20);
        seedBox.setFilter(s -> s.isEmpty() || s.equals("-") || s.matches("-?\\d+"));
        seedBox.setValue(String.valueOf(getSeed.getAsLong()));
        seedBox.moveCursorToEnd();
        seedBox.setResponder(s -> {
            String t = s.trim();
            if (t.isEmpty() || t.equals("-")) return;
            try { setSeed.accept(Long.parseLong(t)); } catch (NumberFormatException ignored) {}
        });
    }

    private void toggleFavorite() {
        SeedManager sm = SeedManager.getInstance();
        long s = getSeed.getAsLong();
        if (sm.isFavorite(s)) sm.removeFavorite(s); else sm.addFavorite(s, "Seed " + s);
    }

    /** 把种子输入框重新登记到屏幕（resize/折叠后 widget 被 clearWidgets 清掉时补回）。 */
    public void ensureWidgetsRegistered() {
        addWidget.accept(seedBox);
    }

    private boolean isTabActive = false;
    private long lastSeedForBox = Long.MIN_VALUE;

    public void setWidgetsVisible(boolean v) {
        this.isTabActive = v;
        if (!v) {
            seedBox.visible = false;
            seedBox.setFocused(false);
        }
    }

    private static net.minecraft.network.chat.Component C(String s) {
        return net.minecraft.network.chat.Component.literal(s);
    }

    // ------------------------------------------------------------------ 布局（单一顺序累加）

    @Override
    public int getHeight() {
        // 先按当前收藏条数同步内容高，避免加/删收藏后首帧高度沿用旧值
        favSection.setContentHeight(Math.max(ROW_H, favScrollH()));
        return 2 + SEED_ROW_H + GAP_M
             + favSection.getFullHeight() + GAP_M
             + TITLE_H + cardContentH() + GAP_M
             + TITLE_H + ACTION_ROW_H + 2 + Math.max(ROW_H, userContentH()) + GAP_M + 12;
    }

    private int seedY()            { return top() + 2; }
    private int favTopY()          { return seedY() + SEED_ROW_H + GAP_M; }
    private int favRowsTopY()      { return favTopY() + TITLE_H; }
    private int cardTitleY()       { return favTopY() + favSection.getFullHeight() + GAP_M; }
    private int cardTopY()         { return cardTitleY() + TITLE_H; }
    private int userTitleY()       { return cardTopY() + cardContentH() + GAP_M; }
    private int userActionsY()     { return userTitleY() + TITLE_H + 2; }
    private int userTopY()         { return userActionsY() + ACTION_ROW_H; }

    private int favScrollH() {
        if (favSection.isCollapsed()) return 0;
        int favCount = SeedManager.getInstance().getFavorites().size();
        if (favCount == 0) return ROW_H;
        return favCount * (ROW_H + ROW_GAP) - ROW_GAP;
    }

    private int cardContentH() {
        int n = presets.size();
        return n == 0 ? 0 : n * (CARD_H + CARD_GAP) - CARD_GAP;
    }

    private int userContentH() {
        int n = userPresets.size();
        return n == 0 ? 0 : n * (CARD_H + CARD_GAP) - CARD_GAP;
    }

    /** 从存储重新加载用户预设列表（保存/删除/重命名后调用）。 */
    public void refreshUserPresets() {
        userPresets.clear();
        userPresets.addAll(UserPresetsStore.getInstance().list());
        if (selectedUserId != null
                && userPresets.stream().noneMatch(p -> selectedUserId.equals(p.id()))) {
            selectedUserId = null;
        }
        lastMatchStamp = Long.MIN_VALUE;
    }

    private UserPresetsStore.UserPreset selectedUser() {
        if (selectedUserId == null) return null;
        for (UserPresetsStore.UserPreset p : userPresets) {
            if (selectedUserId.equals(p.id())) return p;
        }
        return null;
    }

    // ------------------------------------------------------------------ 渲染

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        renderSeedRow(g, mx, my);
        renderFavorites(g, mx, my);
        renderBuiltins(g, mx, my);
        renderUserHeader(g, mx, my);
        renderUserActions(g, mx, my);
        renderUserCards(g, mx, my);
    }

    private void renderSeedRow(GuiGraphics g, int mx, int my) {
        int sy = seedY();
        boolean widgetsInView = isTabActive && sy >= baseY;
        int labelW = 40;
        g.drawString(font(), "种子:", x, sy + (SEED_ROW_H - font().lineHeight) / 2, C_TEXT_DIM);
        int btnSize = SEED_ROW_H;
        seedBox.visible = widgetsInView;
        if (widgetsInView) {
            seedBox.setX(x + labelW); seedBox.setY(sy);
            seedBox.setWidth(w - labelW - btnSize * 2 - 20);
            int rx = x + w - btnSize * 2 - 12;
            int fx = x + w - btnSize - 8;
            refreshRect[0] = rx; refreshRect[1] = sy; refreshRect[2] = btnSize; refreshRect[3] = btnSize;
            favRect[0] = fx; favRect[1] = sy; favRect[2] = btnSize; favRect[3] = btnSize;
            drawIconButton(g, mx, my, refreshRect, "↻", false);
            boolean fav = SeedManager.getInstance().isFavorite(getSeed.getAsLong());
            drawIconButton(g, mx, my, favRect, fav ? "★" : "☆", fav);
        } else {
            refreshRect[2] = 0; favRect[2] = 0;
        }
        long curSeed = getSeed.getAsLong();
        String curStr = String.valueOf(curSeed);
        if (curSeed != lastSeedForBox) {
            lastSeedForBox = curSeed;
            if (!curStr.equals(seedBox.getValue())) {
                seedBox.setValue(curStr);
                seedBox.moveCursorToEnd();
            }
        } else if (!seedBox.isFocused() && !curStr.equals(seedBox.getValue())) {
            seedBox.setValue(curStr);
            seedBox.moveCursorToEnd();
        }
    }

    private void renderFavorites(GuiGraphics g, int mx, int my) {
        favSection.setContentHeight(Math.max(ROW_H, favScrollH()));
        favSection.setBounds(x, favTopY(), w);
        favSection.renderHeader(g, mx, my);
        favRowY.clear(); favRowSeed.clear();
        if (favSection.isCollapsed()) return;
        int top = favRowsTopY();
        int bot = top + favScrollH();
        UiKit.roundRect(g, x + 2, top, x + w - 2, bot, UiKit.RADIUS_CARD, 0xFF1A1A1A);
        List<SeedManager.SeedEntry> favs = SeedManager.getInstance().getFavorites();
        if (favs.isEmpty()) {
            g.drawString(font(), "（暂无收藏 · 点 ★ 收藏当前种子）", x + 12,
                    top + (ROW_H - font().lineHeight) / 2, C_TEXT_DIM);
            return;
        }
        long curSeed = getSeed.getAsLong();
        int y = top;
        for (SeedManager.SeedEntry e : favs) {
            boolean hover = mx >= x && mx <= x + w && my >= y && my <= y + ROW_H;
            g.fill(x + 2, y, x + w - 2, y + ROW_H, hover ? C_HOVER : C_BG_ROW);
            boolean active = e.seed() == curSeed;
            int renX = x + w - 50, delX = x + w - 22;
            int textMax = Math.max(10, renX - (x + 12) - 4);
            String label = (active ? "▶ " : "") + e.name() + "  (" + e.seed() + ")";
            g.drawString(font(), font().plainSubstrByWidth(label, textMax), x + 12,
                    y + (ROW_H - font().lineHeight) / 2, active ? C_ACCENT : C_TEXT);
            boolean renHover = mx >= renX && mx < renX + 22 && my >= y && my < y + ROW_H;
            boolean delHover = mx >= delX - 2 && mx < delX + 20 && my >= y && my < y + ROW_H;
            if (hover && !renHover && !delHover) {
                hoverTooltip = C("点击填入种子；点「应用」后重建预览");
            }
            g.drawString(font(), "改", renX + 4, y + (ROW_H - font().lineHeight) / 2,
                    renHover ? C_ACCENT : C_TEXT_DIM);
            g.drawString(font(), "✕", delX, y + (ROW_H - font().lineHeight) / 2,
                    delHover ? 0xFFFF7777 : C_TEXT_DIM);
            favRowY.add(y); favRowSeed.add(e.seed());
            y += ROW_H + ROW_GAP;
        }
    }

    private void renderBuiltins(GuiGraphics g, int mx, int my) {
        int cty = cardTitleY();
        g.drawString(font(), "内置预设（点击后确认载入，点「应用」才生效）", x, cty, C_TEXT_DIM);
        int top = cardTopY();
        int n = presets.size();
        int bot = top + cardContentH();
        if (n > 0) UiKit.roundRect(g, x + 2, top, x + w - 2, bot, UiKit.RADIUS_CARD, 0xFF1A1A1A);
        cardY.clear(); cardRef.clear();
        refreshCurrentMatch();
        int y = top;
        for (Preset p : presets) {
            int py = y;
            boolean hover = mx >= x && mx <= x + w && my >= py && my <= py + CARD_H;
            UiKit.roundRect(g, x + 4, py, x + w - 4, py + CARD_H, 4,
                    hover ? UiKit.C_CARD_HOVER : UiKit.C_CARD);
            g.fill(x + 4, py + 6, x + 6, py + CARD_H - 6, UiKit.C_ACCENT);
            boolean isCurrent = p.id.equals(matchedBuiltinId);
            int badgeW = drawCurrentBadge(g, isCurrent, x + w - 12, py + 8);
            g.drawString(font(), font().plainSubstrByWidth(p.name, w - 34 - badgeW),
                    x + 14, py + 10, UiKit.C_TXT, false);
            String desc = p.desc;
            g.drawString(font(), font().plainSubstrByWidth(desc, w - 34),
                    x + 14, py + 28, UiKit.C_TXT_DIM, false);
            if (hover) {
                hoverTooltip = C(p.name + "\n" + p.desc + "\n"
                        + (p.isDefault() ? "载入：恢复全部默认值"
                                         : "载入后将修改：" + p.applyHint()));
            }
            cardY.add(py);
            cardRef.add(p);
            y += CARD_H + CARD_GAP;
        }
    }

    /** 画「当前」徽标（右边缘对齐 rightEdge；返回需为名称预留的宽度，未显示返回 0）。 */
    private int drawCurrentBadge(GuiGraphics g, boolean on, int rightEdge, int y) {
        if (!on) return 0;
        String badge = "当前";
        int bw = font().width(badge) + 8;
        int bx = rightEdge - bw;
        UiKit.roundRect(g, bx, y, rightEdge, y + 12, 3, 0xFF2E5E36);
        g.drawString(font(), badge, bx + 4, y + 2, 0xFF9CF0A8, false);
        return bw + 6;
    }

    private void renderUserHeader(GuiGraphics g, int mx, int my) {
        int ty = userTitleY();
        String title = "我的预设 (" + userPresets.size() + ")";
        g.drawString(font(), title, x, ty, C_TEXT_DIM);
        // 右侧入口从右往左排：保存当前 / 打开目录 / 刷新
        int ax = x + w;
        ax = layoutLink(g, mx, my, "保存当前", ax, ty, saveCurRect, C_ACCENT);
        ax = layoutLink(g, mx, my, "打开目录", ax, ty, openDirRect, UiKit.C_TXT_SUB);
        layoutLink(g, mx, my, "刷新", ax, ty, reloadRect, UiKit.C_TXT_SUB);
    }

    /** 从右边界向左排一个文字链接；返回新的右边界。 */
    private int layoutLink(GuiGraphics g, int mx, int my, String label, int rightX, int y,
                           int[] rect, int color) {
        int tw = font().width(label);
        int rx = rightX - tw - 6;
        rect[0] = rx; rect[1] = y - 1; rect[2] = tw + 6; rect[3] = 14;
        boolean hover = mx >= rect[0] && mx < rect[0] + rect[2] && my >= rect[1] && my < rect[1] + rect[3];
        g.drawString(font(), label, rx + 3, y, hover ? C_ACCENT : color);
        return rx - 6;
    }

    private void renderUserActions(GuiGraphics g, int mx, int my) {
        int ay = userActionsY();
        for (int[] r : userActionRect) { r[0] = 0; r[1] = 0; r[2] = 0; r[3] = 0; }
        UserPresetsStore.UserPreset sel = selectedUser();
        if (sel == null) {
            g.drawString(font(), font().plainSubstrByWidth(
                    "（选中下方预设后可载入 / 更新 / 重命名 / 复制 / 删除 / 导出）", w),
                    x, ay, 0xFF5E5E5E);
            return;
        }
        String[] labels = {"载入", "更新", "重命名", "复制", "删除", "导出"};
        int[] colors = {C_ACCENT, C_ACCENT, C_TEXT, C_TEXT, 0xFFFF7777, C_TEXT};
        int lx = x;
        for (int i = 0; i < labels.length; i++) {
            int tw = font().width(labels[i]);
            int[] r = userActionRect[i];
            r[0] = lx; r[1] = ay - 1; r[2] = tw + 10; r[3] = 14;
            boolean hover = mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3];
            g.drawString(font(), labels[i], lx + 4, ay, hover ? C_ACCENT : colors[i]);
            lx += tw + 16;
        }
    }

    private void renderUserCards(GuiGraphics g, int mx, int my) {
        int top = userTopY();
        int n = userPresets.size();
        int bot = top + Math.max(ROW_H, userContentH());
        UiKit.roundRect(g, x + 2, top, x + w - 2, bot, UiKit.RADIUS_CARD, 0xFF1A1A1A);
        userCardY.clear(); userCardId.clear();
        if (n == 0) {
            g.drawString(font(), "（暂无 · 点右上「保存当前」把当前配置存为预设）",
                    x + 12, top + (ROW_H - font().lineHeight) / 2, C_TEXT_DIM);
            return;
        }
        int y = top;
        for (UserPresetsStore.UserPreset p : userPresets) {
            int py = y;
            boolean selected = selectedUserId != null && selectedUserId.equals(p.id());
            boolean hover = mx >= x && mx <= x + w && my >= py && my <= py + CARD_H;
            UiKit.roundRect(g, x + 4, py, x + w - 4, py + CARD_H, 4,
                    (hover || selected) ? UiKit.C_CARD_HOVER : UiKit.C_CARD);
            g.fill(x + 4, py + 6, x + 6, py + CARD_H - 6,
                    selected ? UiKit.C_ACCENT : UiKit.C_TEAL);
            boolean isCurrent = p.id().equals(matchedUserId);
            int badgeW = drawCurrentBadge(g, isCurrent, x + w - 12, py + 8);
            g.drawString(font(), font().plainSubstrByWidth(p.name() == null ? "?" : p.name(),
                            w - 34 - badgeW), x + 14, py + 8, UiKit.C_TXT, false);
            int unknown = countUnknownKeys(p);
            String meta = p.values().size() + " 项 · " + formatTime(p.lastModified())
                    + (unknown > 0 ? " · " + unknown + " 项过期" : "");
            g.drawString(font(), font().plainSubstrByWidth(meta, w - 34),
                    x + 14, py + 24, UiKit.C_TXT_DIM, false);
            String desc = p.description() == null || p.description().isBlank()
                    ? "点击选中；操作见上方动作条" : p.description();
            g.drawString(font(), font().plainSubstrByWidth(desc, w - 34),
                    x + 14, py + 40, UiKit.C_TXT_DIM, false);
            if (hover) {
                hoverTooltip = C((p.name() == null ? "" : p.name()) + "\n"
                        + p.values().size() + " 项参数 · 修改于 " + formatTime(p.lastModified())
                        + (unknown > 0 ? "\n含 " + unknown + " 个已移除版本键，载入时会忽略" : ""));
            }
            userCardY.add(py); userCardId.add(p.id());
            y += CARD_H + CARD_GAP;
        }
    }

    private int countUnknownKeys(UserPresetsStore.UserPreset p) {
        int n = 0;
        for (String k : p.values().keySet()) if (ConfigKeyCatalog.of(k) == null) n++;
        return n;
    }

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private static String formatTime(long epochMs) {
        if (epochMs <= 0) return "-";
        return TIME_FMT.format(Instant.ofEpochMilli(epochMs));
    }

    private void drawIconButton(GuiGraphics g, int mx, int my, int[] r, String icon, boolean active) {
        if (r[2] <= 0) return;
        boolean hover = mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3];
        UiKit.roundRect(g, r[0], r[1], r[0] + r[2], r[1] + r[3], 3,
                hover ? 0xFF3A3A3A : 0xFF1E1E1E);
        g.drawCenteredString(font(), icon, r[0] + r[2] / 2,
                r[1] + (r[3] - font().lineHeight) / 2 + 1,
                active ? C_ACCENT : C_TEXT_DIM);
        if (hover) {
            hoverTooltip = C("↻".equals(icon) ? "随机填入一个种子（点「应用」后重建预览）"
                    : (active ? "取消收藏当前种子" : "收藏当前种子"));
        }
    }

    // ------------------------------------------------------------------ 「当前配置匹配哪个预设」

    private void refreshCurrentMatch() {
        Map<String, Object> cur = GeoGenesisConfig.INSTANCE.captureAllValues();
        long stamp = cur.hashCode();
        if (stamp == lastMatchStamp) return;
        lastMatchStamp = stamp;
        matchedBuiltinId = null;
        matchedUserId = null;
        for (Preset p : presets) {
            if (matchesOverrides(cur, p.overrides)) { matchedBuiltinId = p.id; break; }
        }
        for (UserPresetsStore.UserPreset u : userPresets) {
            if (matchesUserValues(cur, u.values())) { matchedUserId = u.id(); break; }
        }
    }

    private static boolean matchesOverrides(Map<String, Object> cur, Map<String, Object> overrides) {
        for (String key : cur.keySet()) {
            Object expected = overrides.containsKey(key)
                    ? overrides.get(key) : ConfigSpecRanges.defaultValueOf(key);
            if (!valueMatches(key, cur.get(key), expected)) return false;
        }
        return true;
    }

    private static boolean matchesUserValues(Map<String, Object> cur, Map<String, String> values) {
        for (String key : cur.keySet()) {
            String stored = values.get(key);
            Object expected = stored != null ? stored : ConfigSpecRanges.defaultValueOf(key);
            if (!valueMatches(key, cur.get(key), expected)) return false;
        }
        return true;
    }

    /** 按键类型比较当前值/期望值（数值按 double、布尔按 boolean、枚举按名、其他 equals）。 */
    private static boolean valueMatches(String key, Object current, Object expected) {
        if (current == null || expected == null) return Objects.equals(current, expected);
        ConfigSpecRanges.Meta meta = ConfigSpecRanges.metaOf(key);
        if (meta == null) return Objects.equals(current, expected);
        switch (meta.kind()) {
            case DOUBLE, INT -> {
                Double a = toDouble(current);
                Double b = toDouble(expected);
                return a != null && b != null && Math.abs(a - b) <= 1e-9;
            }
            case BOOL -> {
                if (current instanceof Boolean cb) {
                    if (expected instanceof Boolean eb) return cb.equals(eb);
                    return cb.equals(Boolean.parseBoolean(String.valueOf(expected)));
                }
                return false;
            }
            case ENUM -> {
                return String.valueOf(current).equals(String.valueOf(expected));
            }
            default -> {
                return Objects.equals(String.valueOf(current), String.valueOf(expected));
            }
        }
    }

    private static Double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    // ------------------------------------------------------------------ 交互

    private static boolean hitRect(int[] r, double mx, double my) {
        return r[2] > 0 && hit(r[0], r[1], r[2], r[3], mx, my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn != 0) return false;
        if (hitRect(refreshRect, mx, my)) { onRefresh.run(); playClick(); return true; }
        if (hitRect(favRect, mx, my)) { toggleFavorite(); playClick(); return true; }
        if (handleFavClick(mx, my)) return true;
        if (handleUserHeaderClick(mx, my)) return true;
        if (handleUserActionClick(mx, my)) return true;
        if (handleUserCardClick(mx, my)) return true;
        if (handleBuiltinCardClick(mx, my)) return true;
        return false;
    }

    private boolean handleFavClick(double mx, double my) {
        // 标题栏命中优先（折叠/展开都必须可点，不能先被 isCollapsed 拦掉）
        if (favSection.hitTestHeader((int) mx, (int) my)) {
            return favSection.mouseClicked(mx, my, 0);
        }
        if (favSection.isCollapsed()) return false;
        SeedManager sm = SeedManager.getInstance();
        int renX = x + w - 50, delX = x + w - 22;
        for (int i = 0; i < favRowY.size(); i++) {
            int ry = favRowY.get(i);
            if (!hit(x, ry, w, ROW_H, mx, my)) continue;
            long seed = favRowSeed.get(i);
            if (mx >= delX - 2 && mx < delX + 20) {
                sm.removeFavorite(seed);
                playClick();
            } else if (mx >= renX && mx < renX + 22) {
                actions.renameFavorite(seed);
                playClick();
            } else {
                setSeed.accept(seed);
                playClick();
            }
            return true;
        }
        return false;
    }

    private boolean handleUserHeaderClick(double mx, double my) {
        if (hitRect(saveCurRect, mx, my)) { actions.saveCurrent(); playClick(); return true; }
        if (hitRect(openDirRect, mx, my)) { actions.openPresetFolder(); playClick(); return true; }
        if (hitRect(reloadRect, mx, my)) { actions.reloadPresets(); playClick(); return true; }
        return false;
    }

    private boolean handleUserActionClick(double mx, double my) {
        UserPresetsStore.UserPreset sel = selectedUser();
        if (sel == null) return false;
        for (int i = 0; i < userActionRect.length; i++) {
            if (!hitRect(userActionRect[i], mx, my)) continue;
            switch (i) {
                case 0 -> actions.applyUser(sel);
                case 1 -> actions.overwriteUser(sel);
                case 2 -> actions.renameUser(sel);
                case 3 -> actions.copyUser(sel);
                case 4 -> actions.deleteUser(sel);
                case 5 -> actions.exportUser(sel);
                default -> { }
            }
            playClick();
            return true;
        }
        return false;
    }

    private boolean handleUserCardClick(double mx, double my) {
        for (int i = 0; i < userCardY.size(); i++) {
            if (!hit(x, userCardY.get(i), w, CARD_H, mx, my)) continue;
            // ★ 2026-12-16：单击只选中，不再直接覆盖配置（应用走动作条 + 确认框）
            selectedUserId = userCardId.get(i);
            playClick();
            return true;
        }
        return false;
    }

    private boolean handleBuiltinCardClick(double mx, double my) {
        for (int i = 0; i < cardY.size(); i++) {
            if (!hit(x, cardY.get(i), w, CARD_H, mx, my)) continue;
            Preset target = i < cardRef.size() ? cardRef.get(i) : null;
            if (target == null) return true;
            onApply.accept(target);
            playClick();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        return false;
    }

    @Override public boolean mouseReleased(double mx, double my, int btn) { return false; }
    @Override public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) { return false; }
}
