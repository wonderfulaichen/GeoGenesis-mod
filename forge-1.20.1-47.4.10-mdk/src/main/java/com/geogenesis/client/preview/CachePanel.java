package com.geogenesis.client.preview;

import com.geogenesis.client.preview.chunk.PreviewDiskCache;
import com.geogenesis.worldgen.hydrology.HydrologyColumnDiskCache;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 缓存设置面板（「缓存」页签）：内存/预览磁盘/水文磁盘三类缓存统计 + 分项清理。
 *
 * <p>2026-12-17 重排：使用卡片布局，按钮与统计同源几何；清理全部覆盖所有 seed 的
 * preview_*.bin / .tmp 与 hydro_cache 整套目录。</p>
 */
public class CachePanel extends ConfigPanel {

    private final PreviewDisplay preview;
    private static final int BTN_H = UiKit.H_CONTROL;
    private static final int CARD_TITLE_H = 20;
    private static final int CARD_PAD = 6;
    private static final int CARD_GAP = 8;
    private static final int ROW_H = 18;
    private static final int TOP_PAD = 6;

    /** 磁盘统计绝不能放在渲染线程：hydro_cache 可能数以万计文件，walk 会卡死。 */
    private final ExecutorService statsExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GeoGenesis-CacheStats");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final AtomicBoolean statsRunning = new AtomicBoolean(false);
    private volatile PreviewDiskCache.Stats previewStats = PreviewDiskCache.Stats.EMPTY;
    private volatile HydrologyColumnDiskCache.Stats hydroStats = HydrologyColumnDiskCache.Stats.EMPTY;
    private volatile boolean statsReady = false;
    private volatile long lastStatsRequestMs = 0L;

    public CachePanel(PreviewDisplay preview) { this.preview = preview; }

    private void requestStats(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastStatsRequestMs < 2000L) return;
        if (!statsRunning.compareAndSet(false, true)) return;
        lastStatsRequestMs = now;
        statsExecutor.execute(() -> {
            try {
                previewStats = PreviewDiskCache.stats();
                hydroStats = HydrologyColumnDiskCache.stats();
                statsReady = true;
            } finally {
                statsRunning.set(false);
            }
        });
    }

    @Override
    public int getHeight() {
        return (layout(null, null) - top()) + 12;
    }

    /**
     * 单一几何来源：返回内容底边 y。
     * @param cards 每张卡片 {x,y,w,h} 输出，可为 null
     * @param buttons 按钮 {x,y,w,h} 输出，可为 null
     */
    private int layout(int[][] cards, int[][] buttons) {
        int cur = top() + TOP_PAD;
        int x0 = x + 2, w0 = w - 4;
        String[] titles = {"内存缓存", "预览磁盘缓存", "水文磁盘缓存"};
        int[] rowCounts = {1, 1, 1};
        for (int i = 0; i < 3; i++) {
            int cardTop = cur;
            cur += CARD_TITLE_H;
            cur += rowCounts[i] * ROW_H;
            cur += CARD_PAD;
            if (cards != null) cards[i] = new int[]{x0, cardTop, w0, cur - cardTop};
            cur += CARD_GAP;
        }
        String[] labels = {"清空预览缓存", "清空水文缓存", "全部清空"};
        int bw = Math.max(90, w0);
        for (int i = 0; i < 3; i++) {
            if (buttons != null) buttons[i] = new int[]{x0 + 4, cur, bw - 8, BTN_H};
            cur += BTN_H + 6;
        }
        cur += UiKit.wrappedHeight(TIP, Math.max(60, w)) + 6;
        return cur;
    }

    private static final String TIP =
            "清空后预览会按当前视口重新采样；旧 seed 文件、.tmp 与水文缓存都会删除。";

    private static String mb(long bytes) {
        if (bytes < 1024L * 1024L) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        requestStats(false);
        int[][] cards = new int[3][];
        int[][] buttons = new int[3][];
        layout(cards, buttons);
        String[] titles = {"内存缓存", "预览磁盘缓存", "水文磁盘缓存"};
        PreviewDiskCache.Stats ps = previewStats;
        HydrologyColumnDiskCache.Stats hs = hydroStats;
        String[] values = {
                preview.cellCache.chunkCount() + " 区块",
                statsReady ? ps.files() + " 文件 · " + mb(ps.bytes()) : "统计中...",
                statsReady ? hs.files() + " 文件 · " + mb(hs.bytes()) : "统计中..."
        };
        for (int i = 0; i < 3; i++) {
            int[] c = cards[i];
            UiKit.roundRect(g, c[0], c[1], c[0] + c[2], c[1] + c[3],
                    UiKit.RADIUS_CARD, UiKit.C_CARD);
            g.fill(c[0] + 6, c[1] + 7, c[0] + 8, c[1] + 17, UiKit.C_ACCENT);
            g.drawString(font(), titles[i], c[0] + 14, c[1] + 7, UiKit.C_TXT_SUB, false);
            int rowY = c[1] + CARD_TITLE_H;
            g.drawString(font(), UiKit.clip("当前占用", c[2] - 18), c[0] + 10, rowY,
                    UiKit.C_TXT_DIM, false);
            String v = UiKit.clip(values[i], c[2] - 18);
            g.drawString(font(), v, c[0] + c[2] - 8 - font().width(v), rowY,
                    UiKit.C_TXT, false);
        }
        int tipY = buttons[2][1] + BTN_H + 6;
        UiKit.drawWrapped(g, TIP, x, tipY, Math.max(60, w), UiKit.C_TXT_DIM);
        for (int i = 0; i < 3; i++) {
            int[] r = buttons[i];
            boolean hover = hit(r[0], r[1], r[2], r[3], mx, my);
            String label = new String[]{"清空预览缓存", "清空水文缓存", "全部清空"}[i];
            UiKit.button(g, r[0], r[1], r[2], r[3], label, i == 2, hover);
            if (hover) hoverTooltip = Component.literal(switch (i) {
                case 0 -> "清空内存 CellCache 与全部 preview_*.bin/.tmp，取消运行中的采样。";
                case 1 -> "清空 config/geogenesis/hydro_cache 下全部水文列缓存。";
                default -> "清空预览内存/磁盘缓存与全部水文磁盘缓存。";
            });
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn != 0) return false;
        int[][] buttons = new int[3][];
        layout(null, buttons);
        for (int i = 0; i < 3; i++) {
            int[] r = buttons[i];
            if (!hit(r[0], r[1], r[2], r[3], mx, my)) continue;
            switch (i) {
                case 0 -> preview.clearPreviewCaches();
                case 1 -> preview.clearHydrologyCaches();
                default -> preview.clearAllCaches();
            }
            statsReady = false;
            requestStats(true);
            playClick();
            return true;
        }
        return false;
    }

    @Override public boolean mouseReleased(double mx, double my, int btn) { return false; }
    @Override public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) { return false; }
}
