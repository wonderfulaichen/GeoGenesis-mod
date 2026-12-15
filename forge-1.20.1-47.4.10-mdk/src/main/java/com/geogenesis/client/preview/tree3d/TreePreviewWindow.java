package com.geogenesis.client.preview.tree3d;

import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;
import com.geogenesis.worldgen.terrain.TerrainParams;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;

/**
 * R004 V2A/V2B：树木 3D 预览（纯 Swing，零 MC 依赖）。
 *
 * <p>单树检查器 + 小片林两个视图；渲染走 {@link SoftRenderer}，树布局走生产同一
 * {@code TreeLayouts.defaultLayout()}（预览不另造树）。小片林异步加载生产 `SurfaceTile`。
 * 交互：拖拽旋转、滚轮缩放、左键拾取、右键两点剖切、`O` 正交/透视、`C` 清剖切。</p>
 */
public final class TreePreviewWindow {

    private static TreePreviewWindow instance;

    private final JFrame frame;
    private final CardLayout cards = new CardLayout();
    private final JPanel cardsPanel = new JPanel(cards);
    private final Tree3DPanel treePanel;
    private final Forest3DPanel forestPanel;
    private final BlockPreviewPanel blockPanel;

    private TreePreviewWindow(long seed, TerrainParams params) {
        frame = new JFrame("GeoGenesis 3D Preview");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setLayout(new BorderLayout());
        JLabel status = new JLabel();
        treePanel = new Tree3DPanel(status);
        forestPanel = new Forest3DPanel(status, seed, params);
        blockPanel = new BlockPreviewPanel(status, seed, params);
        cardsPanel.add(treePanel, "tree");
        cardsPanel.add(forestPanel, "forest");
        cardsPanel.add(blockPanel, "block");

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton treeBtn = new JButton("单树");
        JButton forestBtn = new JButton("小片林");
        JButton blockBtn = new JButton("方块地形");
        treeBtn.addActionListener(e -> {
            cards.show(cardsPanel, "tree");
            treePanel.requestFocusInWindow();
        });
        forestBtn.addActionListener(e -> {
            cards.show(cardsPanel, "forest");
            forestPanel.loadDefault();
            forestPanel.requestFocusInWindow();
        });
        blockBtn.addActionListener(e -> {
            cards.show(cardsPanel, "block");
            blockPanel.loadDefault();
            blockPanel.requestFocusInWindow();
        });
        bar.add(treeBtn);
        bar.add(forestBtn);
        bar.add(blockBtn);

        frame.add(bar, BorderLayout.NORTH);
        frame.add(cardsPanel, BorderLayout.CENTER);
        frame.add(status, BorderLayout.SOUTH);
        frame.pack();
        frame.setLocationRelativeTo(null);
        treePanel.requestFocusInWindow();
    }

    /** 单例窗口：重复点击「树木 3D」只前置，不叠窗。 */
    public static void showWindow(long seed, TerrainParams params) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showWindow(seed, params));
            return;
        }
        if (instance == null) instance = new TreePreviewWindow(seed, params);
        instance.frame.setVisible(true);
        instance.frame.toFront();
        instance.treePanel.requestFocusInWindow();
    }

    /** 2D 俯视联动：打开方块地形视图并定位到指定 wu 坐标。 */
    public static void showBlock(long seed, TerrainParams params, int wx, int wz) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showBlock(seed, params, wx, wz));
            return;
        }
        if (instance == null) instance = new TreePreviewWindow(seed, params);
        instance.frame.setVisible(true);
        instance.frame.toFront();
        instance.cards.show(instance.cardsPanel, "block");
        instance.blockPanel.focus(wx, wz);
        instance.blockPanel.requestFocusInWindow();
    }

    private static final class Tree3DPanel extends JPanel {

        private static final int SIZE = 600;

        private final JLabel status;
        private TreeSpecies species = TreeSpecies.OAK;
        private TreeStage stage = TreeStage.MATURE;
        private long seed = 20261213L;
        private double yaw = 30.0;
        private double pitch = 22.0;
        private double distance;
        private boolean autoView = true;
        private boolean ortho;
        private SoftRenderer.ClipBox clip;
        private int[] clipA;
        private int[] clipB;
        private String pickText = "";
        private int lastX;
        private int lastY;
        private BufferedImage lastFrame;
        private VoxelScene lastScene;
        private SoftRenderer.Camera lastCam;

        Tree3DPanel(JLabel status) {
            this.status = status;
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
                    if (autoView || distance <= 0) distance = 30.0;
                    autoView = false;
                    distance *= e.getWheelRotation() < 0 ? 0.9 : 1.1;
                    distance = Math.max(6.0, Math.min(120.0, distance));
                    repaint();
                }
            });
            addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    char c = e.getKeyChar();
                    if (c == 'r' || c == 'R') {
                        seed++;
                        autoView = true;
                        repaint();
                    } else if (c >= '1' && c <= '8') {
                        species = TreeSpecies.values()[c - '1'];
                        autoView = true;
                        repaint();
                    } else if (c == 'g' || c == 'G') {
                        stage = TreeStage.values()[(stage.ordinal() + 1) % TreeStage.values().length];
                        autoView = true;
                        repaint();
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
            if (lastScene == null || lastCam == null) return;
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

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            long start = System.nanoTime();
            try {
                TreePlacement tree = TreeSceneFactory.singleTree(species, seed, stage);
                VoxelScene scene = TreeSceneFactory.scene(tree);
                int[] b = TreeSceneFactory.bounds(tree);
                double cx = (b[0] + b[3]) / 2.0;
                double cy = (b[1] + b[4]) / 2.0;
                double cz = (b[2] + b[5]) / 2.0;
                if (autoView) distance = TreeSceneFactory.autoDistance(b);
                SoftRenderer.Camera cam = new SoftRenderer.Camera(
                        cx, cy, cz, distance, yaw, pitch, SIZE, SIZE, 45.0, false, 1.0);
                if (ortho) cam = cam.withOrtho(true);
                SoftRenderer.Result r = SoftRenderer.render(scene, cam, clip);
                lastScene = scene;
                lastCam = cam;
                lastFrame = r.image();
                g2.drawImage(lastFrame, 0, 0, null);
                long ms = Math.max(1, (System.nanoTime() - start) / 1_000_000);
                status.setText(String.format(
                        "%s/%s  seed=%d  h=%d  blocks=%d  faces=%d  %s%s  %dms  "
                                + "[拖拽]旋转 [滚轮]缩放 [R]重生成 [1-8]树种 [G]阶段 [O]正交 [左键]拾取 [右键]剖切 [C]清除  %s",
                        species, seed, tree.stats().height(), scene.size(), r.faces(),
                        ortho ? "正交" : "透视",
                        clip != null ? " 剖切ON" : "",
                        ms, pickText));
            } catch (Throwable t) {
                t.printStackTrace();
                if (lastFrame != null) g2.drawImage(lastFrame, 0, 0, null);
                status.setText("渲染错误: " + t.getMessage());
            }
        }
    }
}
