package com.geogenesis.client;

import com.geogenesis.client.preview.tree3d.SoftRenderer;
import com.geogenesis.client.preview.tree3d.TreeSceneFactory;
import com.geogenesis.client.preview.tree3d.VoxelScene;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

import java.awt.image.BufferedImage;

/**
 * R004 游戏内树木 3D 预览屏幕：由「树木生成」页缩略图/全屏入口打开。
 *
 * <p>与 `runPreview` 共用 {@link SoftRenderer}/{@link TreeSceneFactory} 与生产同一
 * {@code TreeLayout}；只在参数/交互变化时软渲染一次并上传纹理，静止时零开销。
 * 不进入世界生成、不读写方块。</p>
 */
public final class Tree3DPreviewScreen extends Screen {

    private static final int TEX = 480;
    private static final ResourceLocation TEX_ID =
            new ResourceLocation("geogenesis", "textures/tree3d_preview");

    private static DynamicTexture texture;
    private static NativeImage nativeImage;

    private final Screen parent;
    private TreeSpecies species = TreeSpecies.OAK;
    private TreeStage stage = TreeStage.MATURE;
    private long seed = 20261213L;
    private double yaw = 30.0;
    private double pitch = 22.0;
    private double distance = 0.0;
    private boolean dirty = true;
    private boolean ortho;
    private SoftRenderer.ClipBox clip;
    private int[] clipA;
    private int[] clipB;
    private String pickText = "";
    private VoxelScene lastScene;
    private SoftRenderer.Camera lastCam;
    private int lastDrawX;
    private int lastDrawY;
    private int lastDrawSize;
    private int faces;

    public Tree3DPreviewScreen(Screen parent) {
        super(Component.literal("GeoGenesis Tree 3D"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        ensureTexture();
        this.dirty = true;
    }

    /** 每次进入重建纹理，避免资源包重载后静态引用悬空。 */
    private static void ensureTexture() {
        Minecraft mc = Minecraft.getInstance();
        if (texture != null) mc.getTextureManager().release(TEX_ID);
        nativeImage = new NativeImage(TEX, TEX, false);
        texture = new DynamicTexture(nativeImage);
        mc.getTextureManager().register(TEX_ID, texture);
    }

    private void renderTree() {
        TreePlacement tree = TreeSceneFactory.singleTree(species, seed, stage);
        VoxelScene scene = TreeSceneFactory.scene(tree);
        int[] b = TreeSceneFactory.bounds(tree);
        double cx = (b[0] + b[3]) / 2.0;
        double cy = (b[1] + b[4]) / 2.0;
        double cz = (b[2] + b[5]) / 2.0;
        if (distance <= 0.0) distance = TreeSceneFactory.autoDistance(b);
        SoftRenderer.Camera cam = new SoftRenderer.Camera(
                cx, cy, cz, distance, yaw, pitch, TEX, TEX, 45.0, false, 1.0);
        if (ortho) cam = cam.withOrtho(true);
        SoftRenderer.Result r = SoftRenderer.render(scene, cam, clip);
        lastScene = scene;
        lastCam = cam;
        this.faces = r.faces();
        BufferedImage img = r.image();
        for (int y = 0; y < TEX; y++) {
            for (int x = 0; x < TEX; x++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int rr = (argb >> 16) & 0xFF;
                int gg = (argb >> 8) & 0xFF;
                int bb = argb & 0xFF;
                nativeImage.setPixelRGBA(x, y, (a << 24) | (bb << 16) | (gg << 8) | rr);
            }
        }
        texture.setPixels(nativeImage);
        texture.upload();
        this.dirty = false;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0xC0101010);
        if (dirty) renderTree();
        int size = Math.min(460, Math.min(width - 40, height - 80));
        int x = (width - size) / 2;
        int y = (height - size) / 2 + 10;
        lastDrawX = x;
        lastDrawY = y;
        lastDrawSize = size;
        g.blit(TEX_ID, x, y, 0, 0, size, size, TEX, TEX);
        g.drawString(font, "树木 3D | " + species + " / " + stage + "  seed=" + seed
                + "  faces=" + faces + "  " + (ortho ? "正交" : "透视")
                + (clip != null ? "  剖切ON" : ""), 12, 12, 0xFFFFFF);
        if (!pickText.isEmpty()) {
            g.drawString(font, pickText, 12, 28, 0xE8E8A0);
        }
        g.drawString(font, "拖拽旋转 · 滚轮缩放 · 1-8 树种 · G 阶段 · R 重生成 · O 正交 · 左键拾取 · 右键剖切 · C 清除 · ESC 返回",
                12, height - 20, 0xA0A0A0);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (lastScene == null || lastCam == null || lastDrawSize <= 0) return false;
        double sx = (mx - lastDrawX) * TEX / lastDrawSize;
        double sy = (my - lastDrawY) * TEX / lastDrawSize;
        if (sx < 0 || sy < 0 || sx >= TEX || sy >= TEX) return false;
        SoftRenderer.Hit hit = SoftRenderer.pick(lastScene, lastCam, sx, sy);
        if (button == 1) {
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
                dirty = true;
            } else {
                clipA = new int[]{hit.x(), hit.y(), hit.z()};
                clipB = null;
                clip = null;
                pickText = "剖切重新开始 A=(" + hit.x() + "," + hit.y() + "," + hit.z() + ") 右键再选 B";
                dirty = true;
            }
            return true;
        }
        if (button == 0) {
            if (hit == null) {
                pickText = "拾取：未命中";
            } else {
                String tag = lastScene.tagAt(hit.x(), hit.y(), hit.z());
                pickText = "拾取 (" + hit.x() + "," + hit.y() + "," + hit.z() + ") "
                        + (tag != null ? tag : "无标签");
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button != 0) return false;
        yaw += dx * 0.6;
        pitch = Math.max(-80.0, Math.min(80.0, pitch + dy * 0.6));
        dirty = true;
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        distance *= delta > 0 ? 0.9 : 1.1;
        distance = Math.max(6.0, Math.min(140.0, distance));
        dirty = true;
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_8) {
            species = TreeSpecies.values()[keyCode - GLFW.GLFW_KEY_1];
            distance = 0.0;
            dirty = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_G) {
            stage = TreeStage.values()[(stage.ordinal() + 1) % TreeStage.values().length];
            distance = 0.0;
            dirty = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_R) {
            seed++;
            distance = 0.0;
            dirty = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_O) {
            ortho = !ortho;
            dirty = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C) {
            clip = null;
            clipA = null;
            clipB = null;
            dirty = true;
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
