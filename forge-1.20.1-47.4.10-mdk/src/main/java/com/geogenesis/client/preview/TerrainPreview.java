package com.geogenesis.client.preview;

import com.geogenesis.client.preview.chunk.CellCache;
import com.geogenesis.client.preview.chunk.PreviewDiskCache;
import com.geogenesis.client.preview.chunk.TerrainPool;
import com.geogenesis.client.preview.chunk.TerrainQueue;
import com.geogenesis.config.GameConfigSnapshot;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.worldgen.climate.Latitude;
import com.geogenesis.worldgen.terrain.Cell;
import com.geogenesis.worldgen.terrain.GeoGenesisTerrain;
import com.geogenesis.worldgen.terrain.HeightCurve;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 独立地形预览窗口（Swing，零 MC 运行时依赖）。
 *
 * <p><b>与游戏内配置屏同源</b>：本窗口不自己实现采样，只做应用层显示。数据来自运行层
 * 唯一的生产链：精确档走 {@link TerrainQueue}/{@code getChunkCells}（含侵蚀与水文雕刻），
 * 大范围档走 {@link ProgressiveSampler}/{@code sampleCellCoarse}；两档共用游戏内同一个
 * {@link CellCache} 与 {@link PreviewDiskCache} 键。配色共用 {@link GeoPalette}。</p>
 *
 * <p>LOD 与游戏内一致：{@code scale > 16 块/像素} 走大范围档。</p>
 *
 * <p>视图：数字键 1..9/0 选图层 0..9；[ / ] 前后切换；R 水文叠加；L 在大范围/精确档往返；
 * H 坡度阴影；X 分辨率；C 清空搜索；/ 图例搜索。运行：{@code gradlew runPreview --args=98765}。</p>
 */
public final class TerrainPreview {

    private static final int PANEL = 600;
    private static final int[] QUALITY = {1, 2, 4}; // 渲染降采样（分辨率切换）
    /** 与游戏内 {@code PreviewDisplay.LARGE_AREA_ENTRY_SCALE} 同一阈值。 */
    private static final double LARGE_AREA_ENTRY_SCALE = 16.0;

    private final GeoGenesisTerrain terrain;
    private final HeightCurve heightCurve;
    private final int seaLevel, maxY, minY;
    /** 高程色阶映射的 e 区间（地形实际可达范围），供图例 Y 标签换算。 */
    private double elevEMin = -1.0, elevEMax = 1.0;
    private final long seed;
    private final GameConfigSnapshot configSnapshot;
    /** 预览参数（3D 小片林加载生产 tile 时传给运行层）。 */
    private final TerrainParams params;
    /** 运行层共享缓存：与游戏内配置屏同一份数据设施。 */
    private final CellCache cellCache = new CellCache();
    private final TerrainPool pool;
    private TerrainQueue queue;
    private int queueStride;
    private ProgressiveSampler largeSampler;
    private final long cacheKey;
    private long lastDrawnCacheVersion = -1;
    private final Timer repaintTimer;

    private double originX = 0.0, originZ = 0.0;
    private double scale = 1.0; // blocks per screen pixel（与游戏内默认 1:1 对齐）
    private boolean hydrology = true;
    private boolean largeArea = false;
    /** 坡度阴影（H 切换）：与游戏内 SHADE 同一光源与公式；大范围档与游戏内一样不画。 */
    private boolean slopeShading = true;
    /** 风向箭头叠加（W 切换）：与游戏内「显示与色带」页同一个生产风场。 */
    private boolean windArrows = false;
    /** 图例滚动态（条目超出面板高度时启用；由 drawLegend 每帧回填）。 */
    private int legendScroll = 0, legendMaxRows = 0, legendRowCount = 0;
    private int layerIndex = 0;
    private int qualityIdx = 0;
    private String search = "";

    // === Swing 组件 ===
    private final JFrame frame;
    private final JPanel canvas;
    private final JLabel info;
    private final JTextField searchBox;
    private BufferedImage lastFrame;
    private int hoverPx = -1, hoverPy = -1;
    private int lastX, lastY;

    public TerrainPreview(long seed, TerrainParams params) {
        this(seed, params, null);
    }

    public TerrainPreview(long seed, TerrainParams params, GameConfigSnapshot snapshot) {
        this.seed = seed;
        this.configSnapshot = snapshot;
        this.params = params;
        var profile = HeightProfile.v2();
        com.geogenesis.worldgen.terrain.CellGenerator gen =
                new com.geogenesis.worldgen.terrain.CellGenerator(params, profile, true);
        this.terrain = new GeoGenesisTerrain(gen);
        this.terrain.seed(seed);
        this.terrain.enableHydrologyDiskCache();
        this.heightCurve = terrain.heightCurve();
        this.seaLevel = (int) Math.round(heightCurve.seaLevelY());
        this.maxY = profile.surfaceMaxY();
        this.minY = profile.surfaceMinY();
        double[] er = params.elevationERange();
        this.elevEMin = er[0];
        this.elevEMax = er[1];
        GeoPalette.setElevationYRange(heightCurve.heightFromE(er[0]), heightCurve.heightFromE(er[1]));
        GeoPalette.setSeaLevel(seaLevel);
        com.geogenesis.client.preview.BiomeColorStore.loadIntoPalette();

        this.cacheKey = PreviewCacheKeys.of(params, terrain);
        // 预览池与 B-P-tile 共用 CPU：超过收益拐点只会抢内存带宽（见 CellGenerator.processWorkers）。
        int cores = Runtime.getRuntime().availableProcessors();
        this.pool = new TerrainPool(Math.max(2, Math.min(8, cores - 2)));
        this.queueStride = effectiveStride();
        this.queue = new TerrainQueue(cellCache, pool, terrain, queueStride, null);
        loadDiskHistory();

        frame = new JFrame("GeoGenesis Terrain Preview");
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());

        canvas = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                render((Graphics2D) g);
            }
        };
        canvas.setPreferredSize(new Dimension(PANEL, PANEL));
        canvas.setFocusable(true);

        canvas.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { lastX = e.getX(); lastY = e.getY(); }
            /** 双击定位：打开方块 3D 并聚焦到点击处（legend 区域不响应）。 */
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && e.getButton() == MouseEvent.BUTTON1
                        && e.getX() < PANEL - 156) {
                    openBlock3d(originX + e.getX() * scale, originZ + e.getY() * scale);
                }
            }
            @Override public void mouseExited(MouseEvent e) { if (hoverPx != -1) { hoverPx = hoverPy = -1; canvas.repaint(); } }
        });
        canvas.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseDragged(MouseEvent e) {
                originX -= (e.getX() - lastX) * scale; originZ -= (e.getY() - lastY) * scale;
                lastX = e.getX(); lastY = e.getY();
                canvas.repaint();
            }
            @Override public void mouseMoved(MouseEvent e) { hoverPx = e.getX(); hoverPy = e.getY(); canvas.repaint(); }
        });
        canvas.addMouseWheelListener(new MouseAdapter() {
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                if (e.getX() >= PANEL - 156 && legendRowCount > legendMaxRows && legendMaxRows > 0) {
                    int maxScroll = Math.max(0, legendRowCount - legendMaxRows);
                    legendScroll = Math.max(0, Math.min(maxScroll,
                            legendScroll + e.getWheelRotation()));
                    canvas.repaint();
                    return;
                }
                scale *= (e.getWheelRotation() < 0) ? 0.8 : 1.25;
                scale = Math.max(0.25, Math.min(512.0, scale));
                canvas.repaint();
            }
        });
        canvas.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                char c = e.getKeyChar();
                int n = GeoPalette.PreviewLayer.values().length;
                if (c >= '1' && c <= '9') {
                    layerIndex = c - '1';
                    canvas.repaint();
                } else if (c == '0') {
                    layerIndex = 9;
                    canvas.repaint();
                } else if (c == '[') {
                    layerIndex = (layerIndex - 1 + n) % n;
                    canvas.repaint();
                } else if (c == ']') {
                    layerIndex = (layerIndex + 1) % n;
                    canvas.repaint();
                } else if (c == 'r' || c == 'R') {
                    hydrology = !hydrology;
                    canvas.repaint();
                } else if (c == 'l' || c == 'L') {
                    // LOD 由 scale 自动判定；L 只是在大范围/精确档之间跳转。
                    scale = scale > LARGE_AREA_ENTRY_SCALE ? 1.0 : 32.0;
                    canvas.repaint();
                } else if (c == 'h' || c == 'H') {
                    slopeShading = !slopeShading;
                    canvas.repaint();
                } else if (c == 'w' || c == 'W') {
                    windArrows = !windArrows;
                    canvas.repaint();
                } else if (c == 'x' || c == 'X') {
                    qualityIdx = (qualityIdx + 1) % QUALITY.length;
                    canvas.repaint();
                } else if (c == 'c' || c == 'C') {
                    search = ""; searchBox.setText(""); canvas.repaint();
                } else if (c == '/') {
                    activateSearch();
                }
            }
        });

        searchBox = new JTextField();
        searchBox.setToolTipText("图例搜索过滤（按 '/' 激活，Esc 退出）");
        searchBox.setFocusable(false);
        searchBox.addKeyListener(new KeyAdapter() {
            @Override public void keyReleased(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    deactivateSearch();
                } else {
                    search = searchBox.getText().trim().toLowerCase();
                    canvas.repaint();
                }
            }
        });

        info = new JLabel();
        JButton tree3d = new JButton("树木 3D");
        tree3d.setToolTipText("打开树木 3D 单树检查器（纯 Java 软渲染；R 重生成，1-8 切树种）");
        tree3d.addActionListener(e ->
                com.geogenesis.client.preview.tree3d.TreePreviewWindow.showWindow(seed, params));
        JButton block3d = new JButton("方块 3D");
        block3d.setToolTipText("打开方块级地形 3D 预览并定位到当前视野中心（读生产 SurfaceTile；双击画布定位）");
        block3d.addActionListener(e -> openBlock3d(originX + PANEL * scale / 2,
                originZ + PANEL * scale / 2));
        JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 4, 0));
        actions.add(block3d);
        actions.add(tree3d);
        JPanel south = new JPanel(new BorderLayout());
        south.add(info, BorderLayout.CENTER);
        south.add(actions, BorderLayout.EAST);
        frame.add(searchBox, BorderLayout.NORTH);
        frame.add(canvas, BorderLayout.CENTER);
        frame.add(south, BorderLayout.SOUTH);
        frame.pack();
        canvas.requestFocusInWindow();

        // 后台采样完成/版本变化时刷新（与游戏内每帧检查 cellCache.version 等价）。
        repaintTimer = new Timer(80, e -> {
            boolean busy = pool.isBusy();
            boolean cacheChanged = cellCache.version() != lastDrawnCacheVersion;
            boolean largePending = largeArea && largeSampler != null && !largeSampler.isComplete();
            if (busy || cacheChanged || largePending) canvas.repaint();
        });
        repaintTimer.start();

        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        canvas.repaint();
    }

    // ============================================================
    // 运行层数据设施（与游戏内同一套）
    // ============================================================

    private int effectiveStride() {
        return Math.max(1, Math.min(16, (int) Math.round(scale)));
    }

    private void ensureQueueStride() {
        int s = effectiveStride();
        if (s != queueStride) {
            pool.cancelAll();
            queue = new TerrainQueue(cellCache, pool, terrain, s, null);
            queueStride = s;
        }
    }

    private void loadDiskHistory() {
        try {
            var chunks = PreviewDiskCache.readCached(seed, cacheKey);
            for (var e : chunks.entrySet()) cellCache.importHistory(e.getKey(), e.getValue());
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private void saveDiskHistory() {
        try {
            var history = cellCache.historyEntries();
            if (!history.isEmpty()) {
                // 独立进程关窗即退出：必须同步落盘，不能像游戏内那样丢给后台。
                PreviewDiskCache.writeCached(seed, cacheKey, history);
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private void shutdown() {
        repaintTimer.stop();
        pool.cancelAll();
        pool.shutdown();
        if (largeSampler != null) {
            largeSampler.stop();
            largeSampler = null;
        }
        saveDiskHistory();
        if (configSnapshot != null) configSnapshot.close();
    }

    // ============================================================
    // 视口 / 渲染
    // ============================================================

    private long viewportId() {
        long h = 37;
        h = h * 97 + (int) Math.floor(originX);
        h = h * 97 + (int) Math.floor(originZ);
        h = h * 97 + Double.doubleToLongBits(scale);
        return h;
    }

    private GeoPalette.PreviewLayer currentLayer() {
        return GeoPalette.PreviewLayer.values()[layerIndex];
    }

    /** 应用层换算：2D 画布是 block 坐标，SurfaceTile 的 wu 格 = block / horizontalScale。 */
    private void openBlock3d(double blockX, double blockZ) {
        double hs = Math.max(1.0, params.horizontalScale());
        int wx = (int) Math.floor(blockX / hs);
        int wz = (int) Math.floor(blockZ / hs);
        com.geogenesis.client.preview.tree3d.TreePreviewWindow.showBlock(seed, params, wx, wz);
    }

    private void render(Graphics2D g) {
        GeoPalette.PreviewLayer layer = currentLayer();
        int res = Math.max(1, PANEL / QUALITY[qualityIdx]);
        int blocksWide = (int) Math.round(PANEL * scale);
        int originWx = (int) Math.floor(originX);
        int originWz = (int) Math.floor(originZ);
        double blocksPerPixel = scale * PANEL / (double) res;

        boolean large = scale > LARGE_AREA_ENTRY_SCALE;
        if (large != largeArea) {
            largeArea = large;
            if (!large && largeSampler != null) {
                largeSampler.stop();
                largeSampler = null;
            }
        }
        ensureQueueStride();

        try {
            BufferedImage img = new BufferedImage(res, res, BufferedImage.TYPE_INT_RGB);
            if (largeArea) {
                paintLargeArea(img, res, originWx, originWz, blocksWide, blocksPerPixel);
            } else {
                paintPrecise(img, res, originWx, originWz, blocksWide, blocksPerPixel, layer);
            }
            g.drawImage(img, 0, 0, PANEL, PANEL, null);
            lastFrame = img;
            if (windArrows) {
                drawWindArrows(g, originWx, originWz, blocksPerPixel);
            }

            drawLegend(g, layer);
            drawTooltip(g, layer);
            info.setText(String.format(
                    "seed=%d scale=%.2f 视野=%d格 tier=%s 缓存=%d块 hydro=%s shade=%s 风=%s res=%dx%d q=%d  [1-9/0]图层 [ ]切换 [R]河 [L]大范围 [H]阴影 [W]风 [X]分辨率 [/]搜索 双击=方块3D",
                    seed, scale, blocksWide, largeArea ? "large" : "precise",
                    cellCache.chunkCount(), hydrology ? "ON" : "OFF", slopeShading ? "ON" : "OFF",
                    windArrows ? "ON" : "OFF",
                    res, res, QUALITY[qualityIdx]));
        } catch (Throwable t) {
            t.printStackTrace();
            if (lastFrame != null) g.drawImage(lastFrame, 0, 0, null);
            else { g.setColor(Color.BLACK); g.fillRect(0, 0, PANEL, PANEL); }
            g.setColor(Color.RED); g.drawString("渲染错误: " + t.getMessage(), 10, 30);
        }
    }

    /** 精确档：与游戏内同一 {@link TerrainMapRenderer}，只是像素源换成 chunk 缓存。 */
    private void paintPrecise(BufferedImage img, int res, int originWx, int originWz,
                              int blocksWide, double blocksPerPixel,
                              GeoPalette.PreviewLayer layer) {
        int centerX = originWx + blocksWide / 2;
        int centerZ = originWz + blocksWide / 2;
        queue.queueGeneration(centerX, centerZ, blocksWide, blocksWide);

        boolean shade = slopeShading && (layer == GeoPalette.PreviewLayer.ELEVATION
                || GeoPalette.getTerrainUnderlay() == GeoPalette.TerrainUnderlay.SHADE);
        int[] out = new int[res * res];
        TerrainMapRenderer.paint(res, res, originWx, originWz, blocksPerPixel,
                layer, minY, maxY, shade, hydrology,
                (px, py, wx, wz) -> cellCache.getCell(wx >> 4, wz >> 4, wx & 15, wz & 15),
                null,
                (px, py, rgb) -> out[py * res + px] = rgb);
        img.setRGB(0, 0, res, res, out, 0, res);
        lastDrawnCacheVersion = cellCache.version();
    }

    /** 大范围档：与游戏内 {@code PlanePainter.paintLargeArea} 同一个 {@link ProgressiveSampler}。 */
    private void paintLargeArea(BufferedImage img, int res, int originWx, int originWz,
                                int blocksWide, double blocksPerPixel) {
        if (largeSampler == null) {
            largeSampler = new ProgressiveSampler(ProgressiveSampler.DEFAULT_GRID,
                    ProgressiveSampler.DEFAULT_GRID);
        }
        largeSampler.reset(terrain, originWx, originWz, blocksWide, blocksWide, viewportId(), false);
        TerrainFieldData d = largeSampler.data();
        if (d == null) return;
        int gw = d.gridW, gh = d.gridH;
        GeoPalette.PreviewLayer layer = currentLayer();
        Cell reuse = new Cell();
        boolean shade = slopeShading && (layer == GeoPalette.PreviewLayer.ELEVATION
                || GeoPalette.getTerrainUnderlay() == GeoPalette.TerrainUnderlay.SHADE);
        int[] out = new int[res * res];
        TerrainMapRenderer.paint(res, res, originWx, originWz, blocksPerPixel,
                layer, minY, maxY, shade, hydrology,
                (px, py, wx, wz) -> d.toDisplayCell(
                        Math.min(gw - 1, px * gw / res),
                        Math.min(gh - 1, py * gh / res), reuse),
                null,
                (px, py, rgb) -> out[py * res + px] = rgb);
        img.setRGB(0, 0, res, res, out, 0, res);
        lastDrawnCacheVersion = cellCache.version();
    }

    // ============================================================
    // 图例
    // ============================================================

    private void drawLegend(Graphics2D g, GeoPalette.PreviewLayer layer) {
        int lx = PANEL - 150, ly = 10;
        if (layer.legendable && layer.kind == GeoPalette.Kind.DISCRETE) {
            List<GeoPalette.LegendEntry> all = GeoPalette.discreteEntries(layer);
            List<GeoPalette.LegendEntry> vis = new ArrayList<>();
            for (GeoPalette.LegendEntry e : all) {
                String label = GeoPalette.englishLabel(e.labelKey);
                if (search.isEmpty() || label.toLowerCase().contains(search)) vis.add(e);
            }
            int rowH = 16, titleH = 16, panelW = 146;
            int maxRows = Math.max(1, (PANEL - ly - titleH - 20) / rowH);
            legendMaxRows = maxRows;
            legendRowCount = vis.size();
            legendScroll = Math.max(0, Math.min(Math.max(0, vis.size() - maxRows), legendScroll));
            int shown = Math.min(maxRows, Math.max(0, vis.size() - legendScroll));
            int panelH = titleH + shown * rowH + 6 + (vis.size() > maxRows ? 10 : 0);
            g.setColor(new Color(0, 0, 0, 180)); g.fillRect(lx - 6, ly - 4, panelW, panelH);
            g.setColor(Color.CYAN);
            String title = GeoPalette.englishLabel(layer.labelKey);
            if (vis.size() > maxRows) title += "  (" + (legendScroll + 1) + "-"
                    + (legendScroll + shown) + "/" + vis.size() + " 滚轮)";
            g.drawString(title, lx, ly + 6);
            int cy = ly + titleH;
            for (int i = legendScroll; i < legendScroll + shown && i < vis.size(); i++) {
                GeoPalette.LegendEntry e = vis.get(i);
                g.setColor(new Color(e.color)); g.fillRect(lx, cy, 12, 12);
                g.setColor(Color.WHITE); g.drawString(GeoPalette.englishLabel(e.labelKey), lx + 16, cy + 11);
                cy += rowH;
            }
        } else {
            int bx = PANEL - 28, by = 12, bh = 220, bw = 14;
            for (int i = 0; i < bh; i++) {
                double p = 1.0 - (double) i / (bh - 1);
                g.setColor(new Color(GeoPalette.continuous(layer, GeoPalette.legendGradientPos(layer, p))));
                g.fillRect(bx, by + i, bw, 1);
            }
            g.setColor(Color.WHITE); g.drawRect(bx, by, bw, bh);
            String[] lbl;
            if (layer == GeoPalette.PreviewLayer.ELEVATION) {
                lbl = new String[]{"Y=" + (int) Math.round(heightFromE(elevEMax)),
                                   "Y=" + (int) Math.round(heightFromE(elevEMin))};
            } else {
                lbl = GeoPalette.continuousLegendLabels(layer, GeoPalette::englishLabel);
            }
            g.drawString(lbl[0], bx - 40, by + 8);
            g.drawString(lbl[1], bx - 40, by + bh);
        }
    }

    /** e→世界高度 Y：与游戏、B/P 和水文使用同一条曲线。 */
    private double heightFromE(double e) {
        return heightCurve.heightFromE(e);
    }

    // ============================================================
    // 风向箭头
    // ============================================================
    /** 与游戏内共用的生产风场箭头：网格采样，箭头指向风去向，长度/颜色随风速。 */
    private void drawWindArrows(Graphics2D g, int originWx, int originWz, double blocksPerPixel) {
        Color old = g.getColor();
        int step = 30;
        for (int py = step / 2; py < PANEL; py += step) {
            for (int px = step / 2; px < PANEL; px += step) {
                int wx = (int) Math.floor(originWx + px * blocksPerPixel);
                int wz = (int) Math.floor(originWz + py * blocksPerPixel);
                var wind = terrain.windAtBlock(wx, wz);
                if (wind == null || wind.speed() <= 0.02) continue;
                double len = 5.0 + 11.0 * Math.min(1.0, wind.speed());
                double dx = wind.x() * len, dz = wind.z() * len;
                int sx = px - (int) Math.round(dx * 0.5);
                int sy = py - (int) Math.round(dz * 0.5);
                int ex = px + (int) Math.round(dx * 0.5);
                int ey = py + (int) Math.round(dz * 0.5);
                Color col = wind.speed() > 0.60 ? new Color(255, 176, 48)
                        : wind.speed() > 0.30 ? new Color(232, 224, 160)
                        : new Color(184, 200, 208);
                g.setColor(new Color(0, 0, 0, 150));
                g.drawLine(sx + 1, sy + 1, ex + 1, ey + 1);
                g.setColor(new Color(col.getRed(), col.getGreen(), col.getBlue(), 220));
                g.drawLine(sx, sy, ex, ey);
                double ang = Math.atan2(dz, dx);
                for (int side = -1; side <= 1; side += 2) {
                    double a = ang + Math.PI + side * 0.45;
                    g.drawLine(ex, ey, ex + (int) Math.round(Math.cos(a) * 4), ey + (int) Math.round(Math.sin(a) * 4));
                }
            }
        }
        g.setColor(old);
    }

    // ============================================================
    // 悬停提示
    // ============================================================

    private void drawTooltip(Graphics2D g, GeoPalette.PreviewLayer layer) {
        if (hoverPx < 0 || hoverPy < 0) return;
        if (hoverPx >= PANEL || hoverPy >= PANEL) return;
        int wx = (int) Math.floor(originX + hoverPx * scale);
        int wz = (int) Math.floor(originZ + hoverPy * scale);
        Cell cell = cellAt(wx, wz);
        if (cell == null) return;
        String water = cell.lakeMask ? "湖泊" : (cell.riverType != 0 ? "河流" : "无");
        var wind = terrain.windAtBlock(wx, wz);
        String[] lines = {
                String.format("x=%d  z=%d", wx, wz),
                "图层: " + layer.labelKey,
                "高度: Y=" + (int) Math.round(cell.height),
                String.format("地形: %s  e=%.3f", englishTerrainType(cell), cell.e),
                String.format("温度=%.2f 湿度=%.2f 大陆=%.2f", cell.temperature, cell.humidity, cell.continentNoise),
                String.format("降水=%.2f 纬度=%.2f 起伏=%.2f", cell.precipitation,
                        Latitude.latitude01(wz), (cell.shape + 1) * 0.5),
                HoverLines.windLine(wind),
                "水: " + water,
        };
        int pad = 6, lh = 15, boxW = 0;
        g.setFont(g.getFont().deriveFont(11f));
        for (String ln : lines) boxW = Math.max(boxW, g.getFontMetrics().stringWidth(ln));
        int boxH = lines.length * lh + pad * 2 - 2;
        int bx = (hoverPx > PANEL / 2) ? hoverPx - boxW - pad * 2 - 12 : hoverPx + 12;
        int by = Math.min(hoverPy + 12, PANEL - boxH - 2);
        if (bx < 0) bx = 2;
        g.setColor(new Color(0, 0, 0, 190)); g.fillRect(bx, by, boxW + pad * 2, boxH);
        g.setColor(Color.WHITE); g.drawRect(bx, by, boxW + pad * 2, boxH);
        for (int i = 0; i < lines.length; i++) g.drawString(lines[i], bx + pad, by + pad + 11 + i * lh);
        g.setColor(new Color(255, 255, 0, 180));
        g.drawLine(hoverPx - 5, hoverPy, hoverPx + 5, hoverPy);
        g.drawLine(hoverPx, hoverPy - 5, hoverPx, hoverPy + 5);
    }

    /** 精确档从共享 CellCache 取；大范围档从 ProgressiveSampler 的显示数据取。 */
    private Cell cellAt(int wx, int wz) {
        if (scale > LARGE_AREA_ENTRY_SCALE) {
            if (largeSampler == null) return null;
            TerrainFieldData d = largeSampler.data();
            if (d == null) return null;
            int gx = Math.max(0, Math.min(d.gridW - 1, (int) ((wx - originX) / d.blocksPerCell())));
            int gz = Math.max(0, Math.min(d.gridH - 1, (int) ((wz - originZ) / d.blocksPerCell())));
            return d.toDisplayCell(gx, gz, new Cell());
        }
        return cellCache.getCell(wx >> 4, wz >> 4, wx & 15, wz & 15);
    }

    // ============================================================
    // 搜索
    // ============================================================

    private void activateSearch() {
        searchBox.setFocusable(true);
        searchBox.requestFocusInWindow();
        searchBox.selectAll();
    }

    private void deactivateSearch() {
        searchBox.setFocusable(false);
        canvas.requestFocusInWindow();
    }

    public void showWindow() { frame.setVisible(true); }

    // ============================================================
    // 工具
    // ============================================================

    private static String englishTerrainType(Cell c) {
        if (c.lakeMask) return "Lake";
        return switch (c.terrainType.ordinal()) {
            case 0 -> "Ocean";
            case 1 -> "Deep Ocean";
            case 2 -> "Lake";
            case 3 -> "River";
            case 4 -> "Beach";
            case 5 -> "Plain";
            case 6 -> "Hills";
            case 7 -> "Plateau";
            case 8 -> "Mountains";
            case 9 -> "Peak";
            case 10 -> "Basin";
            default -> "???";
        };
    }

    private static GameConfigSnapshot openConfigSnapshot() {
        for (Path p : new Path[]{Path.of("config/geogenesis-common.toml"),
                Path.of("run/config/geogenesis-common.toml")}) {
            try {
                if (Files.isRegularFile(p)) return GameConfigSnapshot.open(p);
            } catch (Throwable t) {
                System.err.println("[preview] failed to load config " + p.toAbsolutePath() + ": " + t);
            }
        }
        return null;
    }

    public static void main(String[] args) {
        long seed = (args != null && args.length > 0) ? Long.parseLong(args[0]) : 12345L;
        GameConfigSnapshot snapshot = openConfigSnapshot();
        TerrainParams params = snapshot != null
                ? snapshot.params()
                : GeoGenesisConfig.INSTANCE.defaultParams();
        if (snapshot == null) {
            System.out.println("[preview] geogenesis-common.toml not found; using spec defaults");
        } else {
            System.out.println("[preview] config=" + snapshot.path() + " sha256=" + snapshot.sha256());
        }
        GameConfigSnapshot snap = snapshot;
        SwingUtilities.invokeLater(() -> {
            TerrainPreview p = new TerrainPreview(seed, params, snap);
            p.showWindow();
        });
    }
}
