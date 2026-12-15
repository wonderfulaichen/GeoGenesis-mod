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
 * 方块级地形 3D 面板（Swing，应用层）：异步读一个生产 {@code ParticleTile} 窗口，
 * 由 {@link BlockTerrainSceneFactory} 装配成 1 方块柱体 + 水面 + 树，复用 {@link SoftRenderer}。
 *
 * <p>窗口 16/24/32 格可调（`-`/`=`），WASD 平移窗口（换区块，生产 tile 热了以后很快）；
 * 拖拽旋转、滚轮缩放、左键拾取、右键两点剖切、`O` 正交、`C` 清剖切、`R` 重载。
 * 数据只读生产 `SurfaceTile`，不进入世界生成。</p>
 */
public final class BlockPreviewPanel extends JPanel {

    private static final int SIZE = 600;
    private static final int[] WINDOW_CELLS = {16, 24, 32};

    private final JLabel status;
    private final long seed;
    private final TerrainParams params;
    private int sizeIdx = 1;
    private int centerX = 5000;
    private int centerZ = -5000;
    private int winX;
    private int winZ;
    private boolean loading;
    private BlockTerrainSceneFactory.Result result;
    private long loadMs;
    private boolean queuedReload;
    private BufferedImage lastFrame;
    private double yaw = 35.0;
    private double pitch = 30.0;
    private double zoom = 1.0;
    private boolean ortho;
    private final PickClipController pick = new PickClipController();
    private VoxelScene lastScene;
    private SoftRenderer.Camera lastCam;
    private int lastX;
    private int lastY;

    BlockPreviewPanel(JLabel status, long seed, TerrainParams params) {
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
                if (lastScene == null || lastCam == null) return;
                if (pick.onClick(lastScene, lastCam, e)) repaint();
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
                zoom = Math.max(0.25, Math.min(6.0, zoom));
                repaint();
            }
        });
        addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                int n = windowCells();
                switch (e.getKeyChar()) {
                    case 'r', 'R' -> load(centerX, centerZ);
                    case 'w', 'W' -> load(centerX, centerZ - n);
                    case 's', 'S' -> load(centerX, centerZ + n);
                    case 'a', 'A' -> load(centerX - n, centerZ);
                    case 'd', 'D' -> load(centerX + n, centerZ);
                    case 'o', 'O' -> { ortho = !ortho; repaint(); }
                    case 'c', 'C' -> { pick.clear(); repaint(); }
                    default -> { }
                }
                if (e.getKeyCode() == KeyEvent.VK_MINUS) changeSize(-1);
                if (e.getKeyCode() == KeyEvent.VK_EQUALS) changeSize(+1);
            }
        });
    }

    /** 2D 俯视点击定位：把窗口中心移到 wu 坐标并加载。 */
    public void focus(int wx, int wz) {
        centerX = wx;
        centerZ = wz;
        if (loading) queuedReload = true;
        else load(wx, wz);
    }

    public void loadDefault() {
        if (result == null && !loading) load(centerX, centerZ);
    }

    private int windowCells() {
        return WINDOW_CELLS[sizeIdx];
    }

    private void changeSize(int dir) {
        int next = Math.max(0, Math.min(WINDOW_CELLS.length - 1, sizeIdx + dir));
        if (next == sizeIdx) return;
        sizeIdx = next;
        load(centerX, centerZ);
    }

    private void load(int x, int z) {
        if (loading) return;
        loading = true;
        centerX = x;
        centerZ = z;
        int n = windowCells();
        status.setText("方块地形：加载生产 tile (" + x + "," + z + ") 窗口 " + n + " 格 …（首次通常数十秒）");
        new SwingWorker<LoadResult, Void>() {
            @Override protected LoadResult doInBackground() throws Exception {
                long t0 = System.nanoTime();
                SurfaceTileWindowLoader.Loaded loaded =
                        SurfaceTileWindowLoader.load(x, z, context());
                SurfaceTile s = loaded.tile();
                int wx0 = clamp(x - n / 2, s.originX(), s.originX() + s.size() - n);
                int wz0 = clamp(z - n / 2, s.originZ(), s.originZ() + s.size() - n);
                BlockTerrainSceneFactory.Result r = BlockTerrainSceneFactory.build(
                        s, wx0, wz0, n, loaded.snowLineE(), TreeLayouts.defaultLayout());
                return new LoadResult(r, wx0, wz0, (System.nanoTime() - t0) / 1_000_000);
            }

            @Override protected void done() {
                loading = false;
                try {
                    LoadResult lr = get();
                    result = lr.result();
                    loadMs = lr.ms();
                    winX = lr.wx0();
                    winZ = lr.wz0();
                    centerX = winX + windowCells() / 2;
                    centerZ = winZ + windowCells() / 2;
                    zoom = 1.0;
                    repaint();
                    if (queuedReload) {
                        queuedReload = false;
                        load(centerX, centerZ);
                    }
                } catch (Exception ex) {
                    ex.printStackTrace();
                    status.setText("方块地形加载失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        if (result == null) {
            g2.setColor(Color.DARK_GRAY);
            g2.drawString(loading ? "加载中…" : "方块地形：按 R 或等待自动加载", 20, 30);
            return;
        }
        long start = System.nanoTime();
        try {
            SoftRenderer.Camera cam = BlockTerrainSceneFactory.camera(
                    result, SIZE, yaw, pitch, zoom);
            if (ortho) cam = cam.withOrtho(true);
            SoftRenderer.Result r = SoftRenderer.render(result.scene(), cam, pick.clip);
            lastScene = result.scene();
            lastCam = cam;
            lastFrame = r.image();
            g2.drawImage(lastFrame, 0, 0, null);
            long ms = Math.max(1, (System.nanoTime() - start) / 1_000_000);
            status.setText(String.format(
                    "方块地形 window=(%d,%d) %d格 树=%d 方块=%d 面=%d Y=%d..%d %s%s "
                            + "加载=%dms 渲染=%dms  [拖拽]旋转 [滚轮]缩放 [WASD]平移 [-/=]窗口 "
                            + "[O]正交 [左键]拾取 [右键]剖切 [C]清除  %s",
                    winX, winZ, result.cells(), result.trees().size(), result.scene().size(),
                    r.faces(), result.minGround(), result.maxGround(),
                    ortho ? "正交" : "透视",
                    pick.clip != null ? " 剖切ON" : "",
                    loadMs, ms, pick.text));
        } catch (Throwable t) {
            t.printStackTrace();
            if (lastFrame != null) g2.drawImage(lastFrame, 0, 0, null);
            status.setText("方块地形渲染错误: " + t.getMessage());
        }
    }

    /** 应用层自行装配运行上下文（Forge 配置只在这里读取）。 */
    private ProcessContext context() {
        double strength = 1.0;
        try { strength = GeoGenesisConfig.INSTANCE.erosionStrength.get(); } catch (IllegalStateException ignored) { }
        HeightProfile profile = HeightProfile.v2();
        var def = new ProcessContext.Definition(seed, "block-preview-window", params,
                BaseWorldConfigAdapter.snapshot(), profile.worldMinY(), profile.worldMaxY(),
                ProcessContext.Mode.PARTICLE, ParticleErosionConfigAdapter.snapshot(),
                (float) strength, true, "preview:block-window", profile);
        return new ProcessContext(def);
    }

    private record LoadResult(BlockTerrainSceneFactory.Result result, int wx0, int wz0, long ms) {
    }
}
