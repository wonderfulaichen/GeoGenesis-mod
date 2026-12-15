package com.geogenesis.client.preview;

import com.geogenesis.config.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;

/**
 * 「诊断」页签：诊断键（目录驱动，默认折叠语义）。
 *
 * <p>★ 2026-12-13：legacy 链与样条链已删除，{@code DOMAIN.LEGACY} 为空域，
 * 原「显示旧算法参数」开关已移除（零内容假开关）。页面只保留诊断键的只读警示。</p>
 */
public class DiagnosticPanel extends DomainPanel {

    public DiagnosticPanel() {
        super(PanelLayout.Tab.DIAGNOSTIC, "诊断",
                "只影响日志与自检，不改变地形产出。默认折叠，展开才占用界面。");
    }

    /** 底部警示文字（独立成常量，供 extraHeight 与绘制共用同一份）。 */
    private static final String NOTE = "诊断只影响日志与耗时统计，不改变地形产出；默认关闭，关闭时零开销。";

    @Override
    protected int extraHeight() {
        return 14 + UiKit.wrappedHeight(NOTE, Math.max(60, w)) + 6;
    }

    @Override
    protected void renderExtra(GuiGraphics g, int mx, int my, int y) {
        int noteY = y + 10;
        // 去 emoji（字体缺少该字形，实机是空框）+ 折行
        UiKit.drawWrapped(g, NOTE, x + 2, noteY, Math.max(60, w - 4), 0xFFFFAA00);
    }
}
