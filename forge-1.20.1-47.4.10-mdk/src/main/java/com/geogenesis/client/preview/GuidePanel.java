package com.geogenesis.client.preview;

import com.geogenesis.config.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 「说明」页签（参考 wegener 的插图手册：分页 + 可点击跳转）。
 *
 * <p>不新增任何配置键，只解释现有页签/参数与预览操作；正文按面板宽度自动折行，
 * 页底的「前往」胶囊直接跳到对应配置页，避免用户在一堆页签里找。</p>
 */
public class GuidePanel extends ConfigPanel {

    private static final int ROW_H = UiKit.ROW_H;
    private static final int BTN_H = UiKit.H_CONTROL;
    private static final int GAP = 6;

    /** 一页说明。 */
    private record Page(String title, String[] paragraphs, PanelLayout.Tab[] links) {
    }

    private final List<Page> pages = List.of(
            new Page("总览",
                    new String[]{
                            "配置分为左侧页签：预设、世界与尺度、气候、风场、地形形态、侵蚀与河流、"
                                    + "洞穴、矿物、树木生成、结构放置、诊断、显示与色带、缓存、群系、说明。",
                            "改动参数后需要点「应用」才会写入世界生成；「保存」把当前配置存为预设；"
                                    + "「完成」应用并退出。",
                            "在已有存档中打开时为只读（防止已生成地形断裂）；新建世界时可完整编辑。"
                    },
                    new PanelLayout.Tab[]{PanelLayout.Tab.PRESETS, PanelLayout.Tab.WORLD_SCALE}),
            new Page("参数页导览",
                    new String[]{
                            "每个页签只负责一个域：世界与尺度（大小/高低）、气候（温度/湿度/群系分布/气候缩放）、"
                                    + "风场（科氏力/摩擦/ITCZ/天气扰动）、地形形态、侵蚀与河流、洞穴、矿物、树木生成、结构放置。",
                            "滑块可拖动；右侧数值胶囊可点击直接输入；每行末尾的重置键恢复默认值。"
                    },
                    new PanelLayout.Tab[]{
                            PanelLayout.Tab.CLIMATE, PanelLayout.Tab.WIND,
                            PanelLayout.Tab.TERRAIN_SHAPE,
                            PanelLayout.Tab.EROSION, PanelLayout.Tab.CAVE,
                            PanelLayout.Tab.ORE, PanelLayout.Tab.TREES, PanelLayout.Tab.STRUCTURES}),
            new Page("预览操作",
                    new String[]{
                            "平面视图：左键拖动平移、滚轮缩放、右键复制坐标、L 折叠图例；悬停显示坐标/群系/温湿/降水/风向。",
                            "沙盘视图：左键拖动旋转、右键拖动平移、右键单击设出生点、滚轮推近/拉远、R 重置视角。",
                            "显示与色带页可打开风向箭头、色带/图层/采样，也可定位出生点、重置视角；",
                            "树木生成页可调密度/树线/坡度，并打开面板内缩略图或同源全屏 3D 预览；底部栏可切换平面/沙盘。"
                    },
                    new PanelLayout.Tab[]{PanelLayout.Tab.DISPLAY, PanelLayout.Tab.BIOMES}),
            new Page("数据与缓存",
                    new String[]{
                            "预览与游戏内共用同一份 CellCache 与磁盘缓存；参数或种子变化会重建地形实例。",
                            "「缓存」页显示已缓存区块数，可一键清空运行时与磁盘缓存。",
                            "群系页可查看分布并点击选中；颜色可在群系页内直接调色并自动保存到配置目录。",
                            "温度/湿度/降水/大陆性/风场都是后处理结果：地图按图层查看，悬停读数，风场可叠箭头。"
                    },
                    new PanelLayout.Tab[]{PanelLayout.Tab.CACHE, PanelLayout.Tab.BIOMES})
    );

    private final Consumer<PanelLayout.Tab> jump;
    private int page = 0;
    private final List<int[]> linkRects = new ArrayList<>();
    private final List<PanelLayout.Tab> linkTargets = new ArrayList<>();
    private int prevRectY, nextRectY;

    public GuidePanel(Consumer<PanelLayout.Tab> jump) {
        this.jump = jump;
    }

    private Page current() {
        return pages.get(Math.max(0, Math.min(pages.size() - 1, page)));
    }

    private int bodyTop() {
        return top() + 2;
    }

    @Override
    public int getHeight() {
        Page p = current();
        int h = 2 + UiKit.wrappedHeight("第 " + (page + 1) + " / " + pages.size() + " 页", Math.max(60, w));
        h += 6;
        for (String para : p.paragraphs) {
            h += UiKit.wrappedHeight(para, Math.max(60, w)) + 6;
        }
        h += p.links.length * (ROW_H + GAP) + 8;
        h += BTN_H + 12;
        return h + 12;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        linkRects.clear();
        linkTargets.clear();
        int y = bodyTop();
        String pager = "第 " + (page + 1) + " / " + pages.size() + " 页 · " + current().title();
        g.drawString(font(), pager, x, y, UiKit.C_ACCENT, false);
        y += font().lineHeight + 8;
        for (String para : current().paragraphs) {
            y += UiKit.drawWrapped(g, para, x, y, w, UiKit.C_TXT_SUB);
            y += 6;
        }
        y += 4;
        g.drawString(font(), "前往：", x, y, UiKit.C_TXT_DIM, false);
        y += font().lineHeight + 4;
        for (PanelLayout.Tab t : current().links) {
            boolean h = drawButton(g, x, y, Math.min(200, w), BTN_H, t.label(), false, mx, my);
            linkRects.add(new int[]{x, y, Math.min(200, w), BTN_H});
            linkTargets.add(t);
            if (h) hoverTooltip = net.minecraft.network.chat.Component.literal("打开「" + t.label() + "」页");
            y += ROW_H + GAP;
        }
        y += 4;
        int half = (w - GAP) / 2;
        prevRectY = y;
        nextRectY = y;
        drawButton(g, x, y, half, BTN_H, "‹ 上一页", false, mx, my);
        drawButton(g, x + half + GAP, y, half, BTN_H, "下一页 ›", false, mx, my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        for (int i = 0; i < linkRects.size(); i++) {
            int[] r = linkRects.get(i);
            if (hit(r[0], r[1], r[2], r[3], mx, my)) {
                if (jump != null) jump.accept(linkTargets.get(i));
                playClick();
                return true;
            }
        }
        int half = (w - GAP) / 2;
        if (hit(x, prevRectY, half, BTN_H, mx, my)) {
            if (page > 0) page--;
            playClick();
            return true;
        }
        if (hit(x + half + GAP, nextRectY, half, BTN_H, mx, my)) {
            if (page + 1 < pages.size()) page++;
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
