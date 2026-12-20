package com.geogenesis.client.preview;

import com.geogenesis.client.ParamSlider;
import com.geogenesis.client.preview.mixer.WorldHeightBar;
import com.geogenesis.config.ConfigKeyCatalog;
import com.geogenesis.config.ConfigSpecRanges;
import com.geogenesis.config.GeoGenesisConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 世界纵向设置面板 —— {@code seaLevel} / {@code minY} / {@code maxY} 三个新建世界键。
 *
 * <h2>★ 2026-11-07 重构：这个类的职责被大幅收窄（459 行 → 本文件）</h2>
 * <p>它以前叫「参数」页，塞了四类互不相干的东西：</p>
 * <ol>
 *   <li>海陆偏置 / 海岸线位移 / 语义亲和度…（<b>全是 {@code LEGACY_ONLY}</b>，对新世界零效果）；</li>
 *   <li>侵蚀开关（已迁到「侵蚀与河流」页）；</li>
 *   <li>大陆 FBM / 峰高比例 / 水平垂直缩放（已迁到「世界与尺度」页，且现在有真实上下限）；</li>
 *   <li>世界高度标尺（{@code seaLevel/minY/maxY}）。</li>
 * </ol>
 * <p>★ 2026-12-17：这三个键已从 {@code PREVIEW_ONLY} 升级为真实世界纵向设置
 * （{@code [MORPH_ONLY]}）：新建世界时由 {@code WorldHeightSettings} 生成
 * {@code HeightProfile}，并通过 {@code WorldProfileDatapack} 写入
 * {@code dimension_type} 与 generator 数据包；预览与生成共用同一 profile。
 * 已有世界使用存档持久化的 profile，游戏内打开本页只读。</p>
 */
public class ParameterConfigPanel extends ConfigPanel {

    // ★ v14：行高统一引用 UiKit
    private static final int ROW_H = UiKit.SLIDER_H;
    private static final int BAR_H = 92;
    private static final int CARD_HEAD = 22;
    private static final int CARD_PAD = 8;
    private boolean readOnly = false;

    /** 世界纵向设置三键（顺序即 WorldHeightBar 的标记顺序：顶 / 海面 / 底）。 */
    private static final String[] MARK_KEYS = {"maxY", "seaLevel", "minY"};
    private static final String[] MARK_LABELS = {"世界顶", "海平面", "世界底"};
    private static final int[] MARK_COLORS = {0xFFFF4444, 0xFF4488FF, 0xFF888888};

    private final List<ParamSlider> sliders = new ArrayList<>();
    private final WorldHeightBar heightBar = new WorldHeightBar();
    /** 三个标尺值变化时同步给预览（高度条/图例）；世界生成不受影响。 */
    private Runnable onScaleChanged = () -> {};

    public void setOnScaleChanged(Runnable r) { if (r != null) onScaleChanged = r; }

    public ParameterConfigPanel() {
        // ★ v16：示意图只读 ⇒ 不再需要 onMarkDirty 回调（改值只走上方的滑块）
        for (int i = 0; i < MARK_KEYS.length; i++) {
            sliders.add(makeSlider(i));
        }
        heightBar.setMarks(List.of(
            new WorldHeightBar.Mark(MARK_LABELS[0], MARK_COLORS[0],
                () -> ConfigSpecRanges.getInt("maxY", 512),
                v -> { ConfigSpecRanges.setInt("maxY", snap16(v)); onScaleChanged.run(); onMarkDirty.run(); }),
            new WorldHeightBar.Mark(MARK_LABELS[1], MARK_COLORS[1],
                () -> ConfigSpecRanges.getInt("seaLevel", 63),
                v -> { ConfigSpecRanges.setInt("seaLevel", v); onScaleChanged.run(); onMarkDirty.run(); }),
            new WorldHeightBar.Mark(MARK_LABELS[2], MARK_COLORS[2],
                () -> ConfigSpecRanges.getInt("minY", -64),
                v -> { ConfigSpecRanges.setInt("minY", snap16(v)); onScaleChanged.run(); onMarkDirty.run(); })
        ));
    }

    private ParamSlider makeSlider(int idx) {
        String key = MARK_KEYS[idx];
        ConfigSpecRanges.Meta meta = ConfigSpecRanges.metaOf(key);
        int min = meta != null ? (int) meta.min() : -512;
        int max = meta != null ? (int) meta.max() : 1024;
        int cur = ConfigSpecRanges.getInt(key, (int) Math.round((min + max) / 2.0));
        ParamSlider[] holder = new ParamSlider[1];
        holder[0] = new ParamSlider(0, 0, 100, min, max, cur, v -> {
            int val = clampOrder(idx, (int) Math.round(v));
            ConfigSpecRanges.setInt(key, val);
            holder[0].setCurrentValue(val);
            heightBar.refreshFromConfig();
            onScaleChanged.run();
            onMarkDirty.run();
        }, (Function<Double, String>) v -> String.valueOf((int) Math.round(v)));
        holder[0].setDefaultValue(meta != null ? Math.round(parse(meta.defaultText(), cur)) : cur);
        holder[0].setTooltipText(KeyText.tooltip(key)
                + "\n新建世界写入 dimension_type 与生成器 height_profile；已有世界只读。");
        holder[0].setOnReset(() -> { heightBar.refreshFromConfig(); onScaleChanged.run(); onMarkDirty.run(); });
        return holder[0];
    }

    /** 高度顺序约束 + 16 格对齐：世界顶 > 海平面 > 世界底；世界顶/底按维度高度要求 16 对齐。 */
    private static int clampOrder(int idx, int val) {
        int maxY = ConfigSpecRanges.getInt("maxY", 512);
        int sea = ConfigSpecRanges.getInt("seaLevel", 63);
        int minY = ConfigSpecRanges.getInt("minY", -64);
        return switch (idx) {
            case 0 -> {
                int v = Math.max(snap16(sea + 16), snap16(val));
                yield Math.max(v, snap16(minY) + 64);
            }
            case 1 -> Math.max(minY + 8, Math.min(maxY - 17, val));
            default -> {
                int v = Math.min(snap16(sea - 1), snap16(val));
                yield Math.min(v, snap16(maxY) - 64);
            }
        };
    }

    private static int snap16(int v) {
        return Math.floorDiv(v + 8, 16) * 16;
    }

    private static double parse(String s, double fallback) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    @Override
    public int getHeight() {
        int[] geo = layoutRows();
        int bottom = geo[0] + sliders.size() * ROW_H + CARD_PAD;
        return bottom - top() + 10;
    }

    /** 底栏固定区绘制：世界高度剖面移到下方，与尺度示意并排，不占配置滚动区。 */
    public void renderPinnedChart(GuiGraphics g, int mx, int my, int px, int py, int pw, int ph) {
        heightBar.setBounds(px, py, pw, ph);
        heightBar.render(g, mx, my);
    }

    private int contentX() { return x + CARD_PAD; }
    private int contentW() { return Math.max(60, w - CARD_PAD * 2); }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        // ★ v8：标题由 ConfigPanelHost 统一画；行区几何来自 layoutRows()
        int[] geo = layoutRows();
        UiKit.card(g, x + 2, top() + 2, w - 4, getHeight() - 6,
                "世界纵向设置", readOnly ? "当前世界只读" : "新世界生效");
        int curY = top() + 2 + CARD_HEAD;

        // 世界纵向设置：新建世界写入 dimension_type 与生成器 height_profile；
        // 已有世界只读。说明折行绘制，避免被面板右缘裁掉。
        UiKit.drawWrapped(g, WARN, contentX(), curY, contentW(), 0xFFFFAA00);

        curY = geo[0];
        // ★★ v9【修"控件右侧大片空白"】★★
        //   旧式 `slW = w - 150` 是<b>凭感觉估的</b>：标签占 62px 之后，
        //   滑块右端距面板右缘还剩一大截（用户截图里半行都是空的）。
        //   现在按「标签列 → 滑块吃满剩余」算，数值胶囊由 ParamSlider 内部再扣。
        int[] sl = sliderLayout();
        int labelW = sl[0] - contentX();
        for (int i = 0; i < sliders.size(); i++) {
            ParamSlider ps = sliders.get(i);
            int rowY = curY + i * ROW_H;
            // ★ v13：悬停底色彻底去掉，改用文字提亮
            boolean hoverRow = mx >= contentX() && mx < contentX() + contentW() && my >= rowY && my < rowY + ROW_H;
            g.drawString(font(), UiKit.clip(MARK_LABELS[i], labelW - 8),
                    contentX() + 4, rowY + (ROW_H - font().lineHeight) / 2,
                    hoverRow ? UiKit.C_TXT : UiKit.C_TXT_SUB, false);
            ps.setX(sl[0]);
            ps.setY(rowY + 2);
            ps.setWidth(sl[1]);
            ps.render(g, mx, my, 0);
        }
        for (ParamSlider ps : sliders) ps.renderTooltip(g, mx, my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn != 0) return false;
        // ★ v8/v9：与 render 共用 layoutRows() + 同一套滑块几何（labelW/slW）
        int[] geo = layoutRows();
        int curY = geo[0];
        for (int i = 0; i < sliders.size(); i++) {
            ParamSlider ps = sliders.get(i);
            int[] sl = sliderLayout();
            ps.setX(sl[0]);
            ps.setY(curY + i * ROW_H + 2);
            ps.setWidth(sl[1]);
        }
        for (ParamSlider ps : sliders) {
            if (ps.isHoveringReset((int) mx, (int) my)) { ps.resetToDefault(); return true; }
            if (ps.isMouseOver(mx, my)) {
                boolean h = ps.mouseClicked(mx, my, btn);
                if (h) requestValueEdit(ps, "世界纵向设置", onMarkDirty);
                return h;
            }
        }
        return false;
    }

    /**
     * 滑块的水平几何（★ v9 单一来源：render 与 mouseClicked 共用）。
     *
     * @return {@code {滑块 x, 滑块宽}}
     */
    private int[] sliderLayout() {
        int labelW = 62;
        return new int[]{contentX() + labelW, Math.max(60, contentW() - labelW - 6)};
    }

    /** 顶部警示文字（render 与 layoutRows 共用同一份）。 */
    private static final String WARN =
            "世界纵向范围：新建世界生效（写入 dimension_type 与生成器 height_profile）；已有世界只读。";

    /**
     * 行区与标尺栏的 y（★ v8 单一来源，render 与 mouseClicked 共用）。
     *
     * @return {@code {滑块区起点 y, 标尺栏 y}}
     */
    private int[] layoutRows() {
        int warnH = UiKit.wrappedHeight(WARN, contentW()) + 4;
        int curY = top() + 2 + CARD_HEAD + warnH;
        return new int[]{curY};
    }

    @Override
    public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) {
        for (ParamSlider ps : sliders) if (ps.isFocused()) { ps.mouseDragged(mx, my, btn, dx, dy); return true; }
        if (mx >= x && mx <= x + w && my >= top() && my <= top() + getHeight()) {
            return heightBar.mouseDragged(mx, my, btn, dx, dy);
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int btn) {
        for (ParamSlider ps : sliders) if (ps.isFocused()) ps.mouseReleased(mx, my, btn);
        heightBar.mouseReleased(mx, my, btn);
        buildFromConfig();
        return false;
    }

    /** 回读配置（外部改过预设/重置后调用）。 */
    public void buildFromConfig() {
        for (int i = 0; i < sliders.size(); i++) {
            sliders.get(i).setCurrentValue(
                    ConfigSpecRanges.getInt(MARK_KEYS[i], (int) sliders.get(i).getCurrentValue()));
        }
        heightBar.refreshFromConfig();
    }

    /** 只读模式下禁用（游戏内不改配置）。 */
    public void setReadOnly(boolean ro) {
        this.readOnly = ro;
        for (ParamSlider ps : sliders) ps.active = !ro;
    }

    /**
     * 通用 Y 滑块构造器（getter/setter 模式）—— static 供 {@link TerrainConfigPanel} 的雪线双曲线复用。
     *
     * <p>⚠ 保留在此类而非抽新文件：它被 {@code TerrainConfigPanel} 直接静态调用，
     * 移动会制造无意义的 diff。它不读任何配置，只负责造控件。</p>
     */
    static void addYSlider(List<ParamSlider> list, String label,
                           java.util.function.DoubleSupplier getter,
                           java.util.function.DoubleConsumer setter,
                           double min, double max, Function<Double, String> fmt) {
        ParamSlider ps = new ParamSlider(0, 0, 100, min, max, getter.getAsDouble(), setter::accept, fmt);
        ps.setTooltipText(label);
        list.add(ps);
    }
}
