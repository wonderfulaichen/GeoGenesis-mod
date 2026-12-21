package com.geogenesis.client.preview;

import com.geogenesis.client.preview.tree3d.SoftRenderer;
import com.geogenesis.client.preview.tree3d.TreeSceneFactory;
import com.geogenesis.client.preview.tree3d.VoxelScene;
import com.geogenesis.config.PanelLayout;
import com.geogenesis.worldgen.surface.visual.TreePlacement;
import com.geogenesis.worldgen.surface.visual.TreeSpecies;
import com.geogenesis.worldgen.surface.visual.TreeStage;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.awt.image.BufferedImage;
import java.util.Locale;

/**
 * 「树木生成」页：目录驱动的密度/树线/坡度/总开关 + 面板内 3D 缩略预览。
 *
 * <p>缩略图复用 {@link SoftRenderer} / {@link TreeSceneFactory}；只在树种、阶段、随机种子或视角
 * 变化时重绘，静止时零开销。参数消费点在 {@code GeoGenesisGenerator.refreshCustomTrees → TreeTuning}。</p>
 */
public class TreesPanel extends DomainPanel {

    private static final int BTN_H = UiKit.H_CONTROL;

    // ---- 面板内缩略 3D 预览 ----
    private static final int THUMB_TEX = 160;
    private static final int THUMB_PAD = 8;
    private static final int PREVIEW_HEAD = 22;
    private static final int PREVIEW_BTN_GAP = 6;
    private TreeSpecies previewSpecies = TreeSpecies.OAK;
    private TreeStage previewStage = TreeStage.MATURE;
    private long previewSeed = 20261213L;
    private double previewYaw = 30.0;
    private double previewPitch = 22.0;
    private double previewDistance = 0.0;
    private boolean previewDirty = true;
    private VoxelScene cachedScene;
    private int[] cachedBounds;
    private TreeSpecies cachedSpecies;
    private TreeStage cachedStage;
    private long cachedSeed = Long.MIN_VALUE;
    /**
     * 进程内共享缩略图纹理：始终不主动释放，避免旧屏幕/返回切换时上传已关闭图像。
     * ⚠ 不要在 upload() 前调用 {@code previewTexture.setPixels(previewImage)}——
     * 传的就是 DynamicTexture.pixels 同一对象，setPixels 会先 close() 它自己，
     * 导致 upload 抛 {@code Image is not allocated}（2026-12-21 实机崩溃根因）。
     */
    private static NativeImage previewImage;
    private static DynamicTexture previewTexture;
    private static final ResourceLocation PREVIEW_TEX_ID =
            new ResourceLocation("geogenesis", "tree3d_inline");
    private int previewImgX, previewImgY, previewImgSize;
    private int previewTop;
    private int[][] previewBtnRects;
    private boolean draggingPreview;

    public TreesPanel() {
        super(PanelLayout.Tab.TREES,
                tr("geogenesis.trees.page.title", "树木生成"),
                tr("geogenesis.trees.page.subtitle",
                        "自研树在最终地形上放置；密度/树线/坡度可调，面板内可直接预览 3D 树形。"));
        ensurePreviewTexture();
    }

    /**
     * 本地化取词：缺键时回退到中文原文，避免语言文件未加载时界面出现裸 key。
     * （配置面板其余文案仍是硬编码中文，见 {@code KeyText}；此处先覆盖树木页。）
     */
    private static String tr(String key, String fallback) {
        String s = Component.translatable(key).getString();
        return s.equals(key) ? fallback : s;
    }

    private static void ensurePreviewTexture() {
        if (previewTexture != null && previewImage != null) return;
        Minecraft mc = Minecraft.getInstance();
        previewImage = new NativeImage(THUMB_TEX, THUMB_TEX, false);
        previewTexture = new DynamicTexture(previewImage);
        mc.getTextureManager().register(PREVIEW_TEX_ID, previewTexture);
    }

    /** 兼容旧调用：共享纹理保持存活，不再主动释放（关闭/返回时避免上传已释放图像）。 */
    public void releasePreview() {
        // 有意留空：固定 160×160 缩略图纹理仅约 100KB，进程内复用一次。
    }

    private int previewHeight() {
        return PREVIEW_HEAD + THUMB_TEX + 4 + BTN_H + THUMB_PAD;
    }

    private int previewCardTop() {
        return top() + super.getHeight() + 4;
    }

    @Override
    public int getHeight() {
        return super.getHeight() + 4 + previewHeight() + 8;
    }

    private void renderPreview() {
        if (!previewDirty) return;
        ensurePreviewTexture();
        if (previewTexture == null || previewImage == null) return;
        if (cachedScene == null || cachedSpecies != previewSpecies
                || cachedStage != previewStage || cachedSeed != previewSeed) {
            TreePlacement tree = TreeSceneFactory.singleTree(previewSpecies, previewSeed, previewStage);
            cachedScene = TreeSceneFactory.scene(tree, false);
            cachedBounds = TreeSceneFactory.bounds(tree);
            cachedSpecies = previewSpecies;
            cachedStage = previewStage;
            cachedSeed = previewSeed;
            previewDistance = 0.0;
        }
        int[] b = cachedBounds;
        double cx = (b[0] + b[3]) / 2.0;
        double cy = (b[1] + b[4]) / 2.0;
        double cz = (b[2] + b[5]) / 2.0;
        if (previewDistance <= 0.0) previewDistance = TreeSceneFactory.autoDistance(b);
        SoftRenderer.Camera cam = new SoftRenderer.Camera(
                cx, cy, cz, previewDistance, previewYaw, previewPitch,
                THUMB_TEX, THUMB_TEX, 45.0, false, 1.0);
        SoftRenderer.Result r = SoftRenderer.render(cachedScene, cam, null);
        BufferedImage img = r.image();
        for (int y = 0; y < THUMB_TEX; y++) {
            for (int x = 0; x < THUMB_TEX; x++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int rr = (argb >> 16) & 0xFF;
                int gg = (argb >> 8) & 0xFF;
                int bb = argb & 0xFF;
                previewImage.setPixelRGBA(x, y, (a << 24) | (bb << 16) | (gg << 8) | rr);
            }
        }
        previewTexture.upload();
        previewDirty = false;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my) {
        super.render(g, mx, my);

        // ---- 面板内 3D 缩略预览卡片 ----
        previewTop = previewCardTop();
        int cardH = previewHeight();
        UiKit.card(g, x + 2, previewTop, w - 4, cardH,
                tr("geogenesis.trees.preview.title", "树木 3D 预览"),
                speciesLabel(previewSpecies) + " / " + stageLabel(previewStage));
        previewImgSize = Math.min(THUMB_TEX, Math.max(80, w - 24));
        previewImgX = x + (w - previewImgSize) / 2;
        previewImgY = previewTop + PREVIEW_HEAD;
        renderPreview();
        if (previewTexture != null) {
            g.blit(PREVIEW_TEX_ID, previewImgX, previewImgY, 0, 0,
                    previewImgSize, previewImgSize, THUMB_TEX, THUMB_TEX);
        }
        int by = previewImgY + previewImgSize + 4;
        int totalW = w - 16;
        int bw = (totalW - PREVIEW_BTN_GAP * 2) / 3;
        String[] labels = {
                tr("geogenesis.trees.preview.species", "树种"),
                tr("geogenesis.trees.preview.stage", "阶段"),
                tr("geogenesis.trees.preview.random", "随机")
        };
        previewBtnRects = new int[3][];
        for (int i = 0; i < 3; i++) {
            int bx = x + 8 + i * (bw + PREVIEW_BTN_GAP);
            previewBtnRects[i] = new int[]{bx, by, bw, BTN_H};
            drawButton(g, bx, by, bw, BTN_H, labels[i], false, mx, my);
        }
        // 拖拽提示
        g.drawString(font(), tr("geogenesis.trees.preview.drag", "拖拽旋转缩略图"),
                x + 10, previewTop + cardH - 12, UiKit.C_TXT_DIM, false);
    }

    private static String speciesLabel(TreeSpecies species) {
        return tr("geogenesis.trees.species." + species.name().toLowerCase(Locale.ROOT),
                species.name());
    }

    private static String stageLabel(TreeStage stage) {
        String fallback = switch (stage) {
            case SAPLING -> "幼树";
            case YOUNG -> "青年";
            case MATURE -> "成熟";
            case OLD -> "老树";
        };
        return tr("geogenesis.trees.stage." + stage.name().toLowerCase(Locale.ROOT), fallback);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn != 0) return super.mouseClicked(mx, my, btn);
        ensurePreviewTexture();
        if (previewBtnRects != null) {
            for (int i = 0; i < previewBtnRects.length; i++) {
                int[] r = previewBtnRects[i];
                if (r == null || !hit(r[0], r[1], r[2], r[3], mx, my)) continue;
                if (i == 0) {
                    TreeSpecies[] vals = TreeSpecies.values();
                    previewSpecies = vals[(previewSpecies.ordinal() + 1) % vals.length];
                } else if (i == 1) {
                    TreeStage[] vals = TreeStage.values();
                    previewStage = vals[(previewStage.ordinal() + 1) % vals.length];
                } else {
                    previewSeed++;
                }
                previewDistance = 0.0;
                previewDirty = true;
                playClick();
                return true;
            }
        }
        if (previewImgSize > 0 && hit(previewImgX, previewImgY, previewImgSize, previewImgSize, mx, my)) {
            draggingPreview = true;
            return true;
        }
        return super.mouseClicked(mx, my, btn);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) {
        if (draggingPreview && btn == 0) {
            previewYaw += dx * 0.8;
            previewPitch = Math.max(-80.0, Math.min(80.0, previewPitch + dy * 0.8));
            previewDirty = true;
            return true;
        }
        return super.mouseDragged(mx, my, btn, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int btn) {
        if (draggingPreview) {
            draggingPreview = false;
            return true;
        }
        return super.mouseReleased(mx, my, btn);
    }
}
