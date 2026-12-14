package com.geogenesis.client.preview.tree3d;

import com.geogenesis.config.BaseWorldConfigAdapter;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.config.ParticleErosionConfigAdapter;
import com.geogenesis.worldgen.process.ProcessContext;
import com.geogenesis.worldgen.process.SurfaceTileWindowLoader;
import com.geogenesis.worldgen.surface.SurfaceTile;
import com.geogenesis.worldgen.surface.visual.TreeLayouts;
import com.geogenesis.worldgen.terrain.HeightProfile;
import com.geogenesis.worldgen.terrain.TerrainParams;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingWorker;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;

/**
 * R004 V2B 小片林视图（Swing）：异步加载一个生产 {@code ParticleTile} 窗口，地形柱体 + 树群。
 *
 * <p>数据只读生产 `SurfaceTile`，树放置走生产同一 `Scanner` + `TreeLayout`；
 * 渲染与单树检查器共用 {@link SoftRenderer}。首次加载通常数十秒，后台线程完成，UI 不阻塞。</p>
 */
public final class Forest3DPanel extends JPanel {

    private static final int SIZE = 600;
    private static final int TILE_CELLS = 48;
    private static final int WINDOW_CELLS = 24;

    private final JLabel status;
    private final long seed;
    private final TerrainParams params;
    private int cx = 5000;
    private int cz = -5000;
    private boolean loading;
    private ForestSceneFactory.Result result;
    private double cellBlocks = 2.0;
    private long loadMs;
    private BufferedImage lastFrame;
    private double yaw = 35.0;
    private double pitch = 28.0;
    private double zoom = 1.0;
    private boolean ortho;
    private SoftRenderer.ClipBox clip;
    private int[] clipA;
    private int[] clipB;
    private String pickText = "";
    private VoxelScene lastScene;
    private SoftRenderer.Camera lastCam;
    private int lastX;
    private int lastY;

    Forest3DPanel(JLabel status, long seed, TerrainParams params) {
        this.status = status;
        this.seed = seed;
        this.params = params;
        setPreferredSize(new Dimension(SIZE, SIZE));
        setBackground(new Color(0xE8F0F8));
        setFocusable(true);
        addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                lastX = e.getX();
                lastY = e.getY();
                requestFocusInWindow();
            }

            @Override public void mouseClicked(MouseEvent e) {
                handleClick(e);
            }
        });
        addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseDragged(MouseEvent e) {
                yaw += (e.getX() - lastX) * 0.6;
                pitch = Math.max(-80.0, Math.min(80.0, pitch - (e.getY() - lastY) * 0.6));
                lastX = e.getX();
                lastY = e.getY();
                repaint();
            }
        });
        addMouseWheelListener(new MouseAdapter() {
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                zoom *= e.getWheelRotation() < 0 ? 0.9 : 1.1;
                zoom = Math.max(0.25, Math.min(5.0, zoom));
                repaint();
            }
        });
        addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                char c = e.getKeyChar();
                if (c == 'r' || c == 'R') {
                    load(cx, cz);
                } else if (c == 'w' || c == 'W') {
                    load(cx, cz - TILE_CELLS);
                } else if (c == 's' || c == 'S') {
                    load(cx, cz + TILE_CELLS);
                } else if (c == 'a' || c == 'A') {
                    load(cx - TILE_CELLS, cz);
                } else if (c == 'd' || c == 'D') {
                    load(cx + TILE_CELLS, cz);
                } else if (c == 'o' || c == 'O') {
                    ortho = !ortho;
                    repaint();
                } else if (c == 'c' || c == 'C') {
                    clip = null;
                    clipA = null;
                    clipB = null;
                    repaint();
                }
            }
        });
    }

    private void handleClick(MouseEvent e) {
        if (result == null || lastScene == null || lastCam == null) return;
        SoftRenderer.Hit hit = SoftRenderer.pick(lastScene, lastCam, e.getX(), e.getY());
        if (e.getButton() == MouseEvent.BUTTON3) {
            if (hit == null) {
                pickText = "剖切：未命中";
            } else if (clipA == null) {
                clipA = new int[]{hit.x(), hit.y(), hit.z()};
                clipB = null;
                clip = null;
                pickText = "剖切 A=(" + hit.x() + "," + hit.y() + "," + hit.z() + ") 右键再选 B";
            } else if (clipB == null) {
                clipB = new int[]{hit.x(), hit.y(), hit.z()};
                clip = SoftRenderer.ClipBox.fromTo(clipA[0], clipA[1], clipA[2],
                        clipB[0], clipB[1], clipB[2]);
                pickText = "剖切 A=(" + clipA[0] + "," + clipA[1] + "," + clipA[2]
                        + ") B=(" + clipB[0] + "," + clipB[1] + "," + clipB[2] + ") [C]清除";
            } else {
                clipA = new int[]{hit.x(), hit.y(), hit.z()};
                clipB = null;
                clip = null;
                pickText = "剖切重新开始 A=(" + hit.x() + "," + hit.y() + "," + hit.z() + ") 右键再选 B";
            }
            repaint();
            return;
        }
        if (e.getButton() == MouseEvent.BUTTON1) {
            if (hit == null) {
                pickText = "拾取：未命中";
            } else {
                String tag = lastScene.tagAt(hit.x(), hit.y(), hit.z());
                pickText = "拾取 (" + hit.x() + "," + hit.y() + "," + hit.z() + ") "
                        + (tag != null ? tag : "无标签");
            }
            repaint();
        }
    }

    /** 首次显示时由窗口调用；已有结果则不重复加载。 */
    public void loadDefault() {
        if (result == null && !loading) load(cx, cz);
    }

    private void load(int x, int z) {
        if (loading) return;
        loading = true;
        cx = x;
        cz = z;
        status.setText("小片林：加载生产 tile (" + x + "," + z + ") …（首次通常数十秒）");
        new SwingWorker<LoadResult, Void>() {
            @Override protected LoadResult doInBackground() throws Exception {
                long t0 = System.nanoTime();
                SurfaceTileWindowLoader.Loaded loaded =
                        SurfaceTileWindowLoader.load(x, z, context());
                SurfaceTile s = loaded.tile();
                int wx0 = s.originX() + (TILE_CELLS - WINDOW_CELLS) / 2;
                int wz0 = s.originZ() + (TILE_CELLS - WINDOW_CELLS) / 2;
                ForestSceneFactory.Result r = ForestSceneFactory.build(s, wx0, wz0,
                        WINDOW_CELLS, loaded.snowLineE(), TreeLayouts.defaultLayout());
                return new LoadResult(r, s.cellBlocks(),
                        (System.nanoTime() - t0) / 1_000_000);
            }

            @Override protected void done() {
                loading = false;
                try {
                    LoadResult lr = get();
                    result = lr.result();
                    cellBlocks = lr.cellBlocks();
                    loadMs = lr.ms();
                    zoom = 1.0;
                    repaint();
                } catch (Exception ex) {
                    ex.printStackTrace();
                    status.setText("小片林加载失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        if (result == null) {
            g2.setColor(Color.DARK_GRAY);
            g2.drawString(loading ? "加载中…" : "小片林：按 R 或等待自动加载", 20, 30);
            return;
        }
        long start = System.nanoTime();
        try {
            SoftRenderer.Camera cam = ForestSceneFactory.camera(result, cellBlocks,
                    SIZE, yaw, pitch, zoom);
            if (ortho) cam = cam.withOrtho(true);
            SoftRenderer.Result r = SoftRenderer.render(result.scene(), cam, clip);
            lastScene = result.scene();
            lastCam = cam;
            lastFrame = r.image();
            g2.drawImage(lastFrame, 0, 0, null);
            long ms = Math.max(1, (System.nanoTime() - start) / 1_000_000);
            status.setText(String.format(
                    "小片林 tile=(%d,%d)  树=%d  方块=%d  面=%d  %s%s  加载=%dms  渲染=%dms  "
                            + "[拖拽]旋转 [滚轮]缩放 [R]重载 [WASD]邻 tile [O]正交 [左键]拾取 [右键]剖切 [C]清除  %s",
                    cx, cz, result.trees().size(), result.scene().size(), r.faces(),
                    ortho ? "正交" : "透视",
                    clip != null ? " 剖切ON" : "",
                    loadMs, ms, pickText));
        } catch (Throwable t) {
            t.printStackTrace();
            if (lastFrame != null) g2.drawImage(lastFrame, 0, 0, null);
            status.setText("小片林渲染错误: " + t.getMessage());
        }
    }

    /** 应用层自行装配运行上下文（Forge 配置只在这里读取，核心/运行层不依赖）。 */
    private ProcessContext context() {
        boolean xs = false;
        double strength = 1.0;
        try { xs = GeoGenesisConfig.INSTANCE.erosionXSEnabled.get(); } catch (IllegalStateException ignored) { }
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(seed, "surface-preview-window", params,
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(), xs,
                (float) strength, true, "preview:surface-window", profile);
        return new ProcessContext(def);
    }

    private record LoadResult(ForestSceneFactory.Result result, double cellBlocks, long ms) {
    }
}
