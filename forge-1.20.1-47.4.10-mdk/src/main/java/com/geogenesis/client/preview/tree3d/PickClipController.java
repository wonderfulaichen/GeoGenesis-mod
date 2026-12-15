package com.geogenesis.client.preview.tree3d;

import java.awt.event.MouseEvent;

/**
 * 应用层交互小控制器：把一次鼠标点击翻译成拾取结果或两点剖切盒。
 *
 * <p>单树 / 小片林 / 方块地形三个视图共用同一套语义（左键拾取、右键两点剖切），
 * 只负责状态与提示文本，不碰渲染。</p>
 */
final class PickClipController {

    SoftRenderer.ClipBox clip;
    private int[] clipA;
    private int[] clipB;
    String text = "";

    boolean onClick(VoxelScene scene, SoftRenderer.Camera cam, MouseEvent e) {
        SoftRenderer.Hit hit = SoftRenderer.pick(scene, cam, e.getX(), e.getY());
        if (e.getButton() == MouseEvent.BUTTON3) {
            if (hit == null) {
                text = "剖切：未命中";
            } else if (clipA == null) {
                clipA = new int[]{hit.x(), hit.y(), hit.z()};
                clipB = null;
                clip = null;
                text = "剖切 A=(" + hit.x() + "," + hit.y() + "," + hit.z() + ") 右键再选 B";
            } else if (clipB == null) {
                clipB = new int[]{hit.x(), hit.y(), hit.z()};
                clip = SoftRenderer.ClipBox.fromTo(clipA[0], clipA[1], clipA[2],
                        clipB[0], clipB[1], clipB[2]);
                text = "剖切 A=(" + clipA[0] + "," + clipA[1] + "," + clipA[2]
                        + ") B=(" + clipB[0] + "," + clipB[1] + "," + clipB[2] + ") [C]清除";
            } else {
                clipA = new int[]{hit.x(), hit.y(), hit.z()};
                clipB = null;
                clip = null;
                text = "剖切重新开始 A=(" + hit.x() + "," + hit.y() + "," + hit.z() + ") 右键再选 B";
            }
            return true;
        }
        if (e.getButton() == MouseEvent.BUTTON1) {
            if (hit == null) {
                text = "拾取：未命中";
            } else {
                String tag = scene.tagAt(hit.x(), hit.y(), hit.z());
                text = "拾取 (" + hit.x() + "," + hit.y() + "," + hit.z() + ") "
                        + (tag != null ? tag : "无标签");
            }
            return true;
        }
        return false;
    }

    void clear() {
        clip = null;
        clipA = null;
        clipB = null;
    }
}
