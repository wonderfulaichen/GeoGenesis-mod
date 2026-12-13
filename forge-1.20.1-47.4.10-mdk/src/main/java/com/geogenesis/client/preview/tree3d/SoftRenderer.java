package com.geogenesis.client.preview.tree3d;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Map;

/**
 * 纯 Java 方块软渲染器（R004 §8.1）：z-buffer + 6 邻域暴露面 + 透视/正交相机。
 *
 * <p>零 MC/OpenGL 依赖，输出 {@link BufferedImage}；`runPreview` 与游戏内配置屏共用。
 * 光照用 Minecraft 风格的逐面固定亮度（顶面最亮、底面最暗），V1 不做 shadow map。</p>
 */
public final class SoftRenderer {

    private static final int SKY = 0xE8F0F8;
    private static final double NEAR = 0.5;

    /** 相机：绕 target 的球坐标；ortho=true 时用正交（伪等距）。 */
    public record Camera(double targetX, double targetY, double targetZ,
                         double distance, double yawDeg, double pitchDeg,
                         int width, int height, double fovDeg,
                         boolean ortho, double orthoScale) {

        public static Camera orbit(double tx, double ty, double tz, int size,
                                   double yawDeg, double pitchDeg, double distance) {
            return new Camera(tx, ty, tz, distance, yawDeg, pitchDeg,
                    size, size, 50.0, false, 1.0);
        }
    }

    public record Result(BufferedImage image, int faces, int triangles) {
    }

    private record Basis(double eyeX, double eyeY, double eyeZ,
                         double rx, double ry, double rz,
                         double ux, double uy, double uz,
                         double fx, double fy, double fz,
                         double focal, int width, int height,
                         boolean ortho, double orthoPxPerUnit) {
    }

    private SoftRenderer() {
    }

    public static Result render(VoxelScene scene, Camera cam) {
        int w = cam.width(), h = cam.height();
        int[] color = new int[w * h];
        float[] depth = new float[w * h];
        Arrays.fill(color, SKY);
        Arrays.fill(depth, Float.POSITIVE_INFINITY);
        Basis b = basis(cam);
        int faces = 0;
        int tris = 0;
        double[] vx = new double[4];
        double[] vy = new double[4];
        double[] vz = new double[4];
        for (Map.Entry<VoxelScene.Pos, Integer> e : scene.blocks().entrySet()) {
            VoxelScene.Pos p = e.getKey();
            int rgb = e.getValue();
            int x = p.x(), y = p.y(), z = p.z();
            // 6 面：邻居非实心才画；亮度按面朝向（MC 风格）。
            if (!scene.solid(x, y + 1, z)) {
                setQuad(vx, vy, vz, x, y + 1, z, x, y + 1, z + 1, x + 1, y + 1, z + 1, x + 1, y + 1, z);
                faces++; tris += drawQuad(color, depth, b, vx, vy, vz, rgb, 1.0);
            }
            if (!scene.solid(x, y - 1, z)) {
                setQuad(vx, vy, vz, x, y, z, x + 1, y, z, x + 1, y, z + 1, x, y, z + 1);
                faces++; tris += drawQuad(color, depth, b, vx, vy, vz, rgb, 0.45);
            }
            if (!scene.solid(x + 1, y, z)) {
                setQuad(vx, vy, vz, x + 1, y, z, x + 1, y, z + 1, x + 1, y + 1, z + 1, x + 1, y + 1, z);
                faces++; tris += drawQuad(color, depth, b, vx, vy, vz, rgb, 0.78);
            }
            if (!scene.solid(x - 1, y, z)) {
                setQuad(vx, vy, vz, x, y, z, x, y + 1, z, x, y + 1, z + 1, x, y, z + 1);
                faces++; tris += drawQuad(color, depth, b, vx, vy, vz, rgb, 0.78);
            }
            if (!scene.solid(x, y, z + 1)) {
                setQuad(vx, vy, vz, x, y, z + 1, x, y + 1, z + 1, x + 1, y + 1, z + 1, x + 1, y, z + 1);
                faces++; tris += drawQuad(color, depth, b, vx, vy, vz, rgb, 0.62);
            }
            if (!scene.solid(x, y, z - 1)) {
                setQuad(vx, vy, vz, x, y, z, x + 1, y, z, x + 1, y + 1, z, x, y + 1, z);
                faces++; tris += drawQuad(color, depth, b, vx, vy, vz, rgb, 0.62);
            }
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, color, 0, w);
        return new Result(img, faces, tris);
    }

    // ==================== 相机 ====================

    private static Basis basis(Camera cam) {
        double yaw = Math.toRadians(cam.yawDeg());
        double pitch = Math.toRadians(Math.max(-89.0, Math.min(89.0, cam.pitchDeg())));
        double eyeX = cam.targetX() + cam.distance() * Math.cos(pitch) * Math.sin(yaw);
        double eyeY = cam.targetY() + cam.distance() * Math.sin(pitch);
        double eyeZ = cam.targetZ() + cam.distance() * Math.cos(pitch) * Math.cos(yaw);
        double fx = cam.targetX() - eyeX;
        double fy = cam.targetY() - eyeY;
        double fz = cam.targetZ() - eyeZ;
        double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx /= fl; fy /= fl; fz /= fl;
        // right = normalize(cross(forward, worldUp=(0,1,0)) = (-fz, 0, fx))
        double rx = -fz, ry = 0.0, rz = fx;
        double rl = Math.sqrt(rx * rx + rz * rz);
        if (rl < 1e-9) { rx = 1.0; rz = 0.0; rl = 1.0; }
        rx /= rl; ry /= rl; rz /= rl;
        // up = cross(right, forward)
        double ux = ry * fz - rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy - ry * fx;
        double focal = (cam.height() / 2.0) / Math.tan(Math.toRadians(cam.fovDeg()) / 2.0);
        double orthoPx = cam.ortho() ? cam.height() / (2.0 * Math.max(1e-6, cam.orthoScale())) : 0.0;
        return new Basis(eyeX, eyeY, eyeZ, rx, ry, rz, ux, uy, uz, fx, fy, fz,
                focal, cam.width(), cam.height(), cam.ortho(), orthoPx);
    }

    // ==================== 面与光栅化 ====================

    private static void setQuad(double[] vx, double[] vy, double[] vz,
                                double x0, double y0, double z0,
                                double x1, double y1, double z1,
                                double x2, double y2, double z2,
                                double x3, double y3, double z3) {
        vx[0] = x0; vy[0] = y0; vz[0] = z0;
        vx[1] = x1; vy[1] = y1; vz[1] = z1;
        vx[2] = x2; vy[2] = y2; vz[2] = z2;
        vx[3] = x3; vy[3] = y3; vz[3] = z3;
    }

    /** 投影 + 两个三角形；返回实际提交的三角形数。 */
    private static int drawQuad(int[] color, float[] depth, Basis b,
                                double[] wx, double[] wy, double[] wz, int rgb, double light) {
        int[] sx = new int[4];
        int[] sy = new int[4];
        double[] sz = new double[4];
        for (int i = 0; i < 4; i++) {
            double px = wx[i] - b.eyeX;
            double py = wy[i] - b.eyeY;
            double pz = wz[i] - b.eyeZ;
            double vx = px * b.rx + py * b.ry + pz * b.rz;
            double vy = px * b.ux + py * b.uy + pz * b.uz;
            double vz = px * b.fx + py * b.fy + pz * b.fz;
            if (vz <= NEAR) return 0;
            double sxv;
            double syv;
            if (b.ortho) {
                sxv = b.width / 2.0 + vx * b.orthoPxPerUnit;
                syv = b.height / 2.0 - vy * b.orthoPxPerUnit;
            } else {
                sxv = b.width / 2.0 + vx / vz * b.focal;
                syv = b.height / 2.0 - vy / vz * b.focal;
            }
            sx[i] = (int) Math.round(sxv);
            sy[i] = (int) Math.round(syv);
            sz[i] = vz;
        }
        int shaded = shade(rgb, light);
        tri(color, depth, b.width, b.height, sx[0], sy[0], sz[0], sx[1], sy[1], sz[1],
                sx[2], sy[2], sz[2], shaded);
        tri(color, depth, b.width, b.height, sx[0], sy[0], sz[0], sx[2], sy[2], sz[2],
                sx[3], sy[3], sz[3], shaded);
        return 2;
    }

    private static void tri(int[] color, float[] depth, int w, int h,
                            double x0, double y0, double z0,
                            double x1, double y1, double z1,
                            double x2, double y2, double z2, int rgb) {
        double denom = (y1 - y2) * (x0 - x2) + (x2 - x1) * (y0 - y2);
        if (Math.abs(denom) < 1e-9) return;
        int minX = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2))));
        int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2))));
        int minY = Math.max(0, (int) Math.floor(Math.min(y0, Math.min(y1, y2))));
        int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2))));
        for (int py = minY; py <= maxY; py++) {
            for (int px = minX; px <= maxX; px++) {
                double cx = px + 0.5;
                double cy = py + 0.5;
                double w0 = ((y1 - y2) * (cx - x2) + (x2 - x1) * (cy - y2)) / denom;
                double w1 = ((y2 - y0) * (cx - x2) + (x0 - x2) * (cy - y2)) / denom;
                double w2 = 1.0 - w0 - w1;
                if (w0 < 0 || w1 < 0 || w2 < 0) continue;
                double d = w0 * z0 + w1 * z1 + w2 * z2;
                if (d <= 0) continue;
                int i = py * w + px;
                if (d < depth[i]) {
                    depth[i] = (float) d;
                    color[i] = rgb;
                }
            }
        }
    }

    private static int shade(int rgb, double light) {
        int r = (int) Math.round(((rgb >> 16) & 0xFF) * light);
        int g = (int) Math.round(((rgb >> 8) & 0xFF) * light);
        int b = (int) Math.round((rgb & 0xFF) * light);
        r = r < 0 ? 0 : r > 255 ? 255 : r;
        g = g < 0 ? 0 : g > 255 ? 255 : g;
        b = b < 0 ? 0 : b > 255 ? 255 : b;
        return (r << 16) | (g << 8) | b;
    }
}
