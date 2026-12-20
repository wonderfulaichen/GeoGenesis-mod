package com.geogenesis.client.preview.tree3d;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 纯 Java 方块软渲染器（R004 §8.1）：z-buffer + 6 邻域暴露面 + 透视/正交相机。
 *
 * <p>零 MC/OpenGL 依赖，输出 {@link BufferedImage}；`runPreview` 与游戏内配置屏共用。
 * 光照用 Minecraft 风格的逐面固定亮度（顶面最亮、底面最暗）。
 *
 * <p>2026-12-15 预览增强（借鉴 territory 的预览机制，全部在现有管线内扩展）：
 * 共面贪心合并（同色同平面合并矩形）、视锥粗剔除、剖切盒 {@link ClipBox}、
 * DDA 射线拾取 {@link #pick}、透视/正交（{@link Camera#ortho()} 已存在）。</p>
 */
public final class SoftRenderer {

    private static final int SKY = 0xE8F0F8;
    private static final double NEAR = 0.5;
    private static final double MAX_PICK_DISTANCE = 4096.0;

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

        /** 切换正交/透视：保持画面比例（正交半高 ≈ 透视可见半高）。 */
        public Camera withOrtho(boolean value) {
            if (value == ortho) return this;
            double scale = ortho ? 1.0 : Math.max(1.0, distance * Math.tan(Math.toRadians(fovDeg) / 2.0));
            return new Camera(targetX, targetY, targetZ, distance, yawDeg, pitchDeg,
                    width, height, fovDeg, value, scale);
        }
    }

    public record Result(BufferedImage image, int faces, int triangles) {
    }

    /** 拾取命中：方块坐标 + 沿射线距离。 */
    public record Hit(int x, int y, int z, double distance) {
    }

    /** 剖切盒（世界 block 坐标，含端点）：盒内方块不绘制，且对相邻面视为空气。 */
    public record ClipBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        public static ClipBox fromTo(int x0, int y0, int z0, int x1, int y1, int z1) {
            return new ClipBox(Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                    Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1));
        }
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
        return render(scene, cam, null);
    }

    /**
     * @param clip 剖切盒；null = 不剖切
     */
    public static Result render(VoxelScene scene, Camera cam, ClipBox clip) {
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
        // 6 方向：0=+X,1=-X,2=+Y,3=-Y,4=+Z,5=-Z；每个方向按平面贪心合并同色暴露面。
        for (int d = 0; d < 6; d++) {
            int axis = d / 2;
            boolean positive = (d % 2) == 0;
            int uAxis = axis == 0 ? 1 : 0;
            int vAxis = axis == 2 ? 1 : 2;
            double light = switch (d) {
                case 2 -> 1.0;
                case 3 -> 0.45;
                case 0, 1 -> 0.78;
                default -> 0.62;
            };
            Map<Integer, Map<Long, Integer>> planes = collectFaces(scene, clip, b,
                    axis, positive, uAxis, vAxis);
            for (Map.Entry<Integer, Map<Long, Integer>> pe : planes.entrySet()) {
                int plane = pe.getKey();
                Map<Long, Integer> cells = pe.getValue();
                Set<Long> used = new HashSet<>();
                List<Long> keys = new ArrayList<>(cells.keySet());
                Collections.sort(keys);
                for (long k : keys) {
                    if (used.contains(k)) continue;
                    Integer rgbBox = cells.get(k);
                    if (rgbBox == null) continue;
                    int rgb = rgbBox;
                    int u = (int) (k >> 32);
                    int v = (int) k;
                    int v1 = v;
                    while (true) {
                        long nk = key(u, v1 + 1);
                        if (!rgbBox.equals(cells.get(nk)) || used.contains(nk)) break;
                        v1++;
                    }
                    int u1 = u;
                    outer:
                    while (true) {
                        int nu = u1 + 1;
                        for (int vv = v; vv <= v1; vv++) {
                            long nk = key(nu, vv);
                            if (!rgbBox.equals(cells.get(nk)) || used.contains(nk)) break outer;
                        }
                        u1 = nu;
                    }
                    for (int uu = u; uu <= u1; uu++) {
                        for (int vv = v; vv <= v1; vv++) used.add(key(uu, vv));
                    }
                    emitQuad(vx, vy, vz, axis, plane, uAxis, vAxis, u, v, u1 + 1, v1 + 1);
                    faces++;
                    tris += drawQuad(color, depth, b, vx, vy, vz, rgb, light);
                }
            }
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, color, 0, w);
        return new Result(img, faces, tris);
    }

    /** 收集某方向的暴露面：plane → ((u,v) → rgb)；剖切盒内方块视为空气。 */
    private static Map<Integer, Map<Long, Integer>> collectFaces(VoxelScene scene, ClipBox clip,
                                                                 Basis b, int axis, boolean positive,
                                                                 int uAxis, int vAxis) {
        Map<Integer, Map<Long, Integer>> planes = new HashMap<>();
        for (Map.Entry<Long, Integer> e : scene.blocks().entrySet()) {
            long packed = e.getKey();
            int x = VoxelScene.keyX(packed);
            int y = VoxelScene.keyY(packed);
            int z = VoxelScene.keyZ(packed);
            if (clip != null && clip.contains(x, y, z)) continue;
            if (!visible(b, x, y, z)) continue;
            int nx = x, ny = y, nz = z;
            if (axis == 0) nx += positive ? 1 : -1;
            else if (axis == 1) ny += positive ? 1 : -1;
            else nz += positive ? 1 : -1;
            if (occupied(scene, clip, nx, ny, nz)) continue;
            int plane = (axis == 0 ? x : axis == 1 ? y : z) + (positive ? 1 : 0);
            int u = uAxis == 0 ? x : uAxis == 1 ? y : z;
            int v = vAxis == 0 ? x : vAxis == 1 ? y : z;
            planes.computeIfAbsent(plane, k -> new HashMap<>()).put(key(u, v), e.getValue());
        }
        return planes;
    }

    /** 该坐标是否是不透明实体（剖切盒内视为空气）。 */
    private static boolean occupied(VoxelScene scene, ClipBox clip, int x, int y, int z) {
        if (!scene.solid(x, y, z)) return false;
        return clip == null || !clip.contains(x, y, z);
    }

    private static long key(int u, int v) {
        return ((long) u << 32) ^ (v & 0xFFFFFFFFL);
    }

    /** 粗剔除：方块中心完全在视锥外（含方块对角线余量）才跳过；保守，不裁可见像素。 */
    private static boolean visible(Basis b, int x, int y, int z) {
        double px = x + 0.5 - b.eyeX;
        double py = y + 0.5 - b.eyeY;
        double pz = z + 0.5 - b.eyeZ;
        double vx = px * b.rx + py * b.ry + pz * b.rz;
        double vy = px * b.ux + py * b.uy + pz * b.uz;
        double vz = px * b.fx + py * b.fy + pz * b.fz;
        if (vz < -2.0) return false;
        double sx;
        double sy;
        double margin;
        if (b.ortho) {
            sx = b.width / 2.0 + vx * b.orthoPxPerUnit;
            sy = b.height / 2.0 - vy * b.orthoPxPerUnit;
            margin = b.orthoPxPerUnit * 2.0;
        } else {
            double zSafe = Math.max(vz, NEAR);
            sx = b.width / 2.0 + vx / zSafe * b.focal;
            sy = b.height / 2.0 - vy / zSafe * b.focal;
            margin = b.focal * 2.0 / zSafe;
        }
        return sx >= -margin && sx <= b.width + margin
                && sy >= -margin && sy <= b.height + margin;
    }

    // ==================== 拾取（DDA 射线步进） ====================

    /**
     * 屏幕坐标 → 场景射线 → DDA 体素步进，返回首个实体方块（territory {@code View::intersect} 同法）。
     *
     * @param sx 渲染图像素坐标（0..width），sy 同
     * @return 首个命中方块；未命中返回 null
     */
    public static Hit pick(VoxelScene scene, Camera cam, double sx, double sy) {
        Basis b = basis(cam);
        double ox;
        double oy;
        double oz;
        double dx;
        double dy;
        double dz;
        if (b.ortho) {
            double ux = (sx - b.width / 2.0) / b.orthoPxPerUnit;
            double uy = (b.height / 2.0 - sy) / b.orthoPxPerUnit;
            ox = b.eyeX + b.rx * ux + b.ux * uy;
            oy = b.eyeY + b.ry * ux + b.uy * uy;
            oz = b.eyeZ + b.rz * ux + b.uz * uy;
            dx = b.fx;
            dy = b.fy;
            dz = b.fz;
        } else {
            double nx = (sx - b.width / 2.0) / b.focal;
            double ny = (b.height / 2.0 - sy) / b.focal;
            ox = b.eyeX;
            oy = b.eyeY;
            oz = b.eyeZ;
            dx = b.fx + b.rx * nx + b.ux * ny;
            dy = b.fy + b.ry * nx + b.uy * ny;
            dz = b.fz + b.rz * nx + b.uz * ny;
            double l = Math.sqrt(dx * dx + dy * dy + dz * dz);
            dx /= l;
            dy /= l;
            dz /= l;
        }
        return raycast(scene, ox, oy, oz, dx, dy, dz);
    }

    private static Hit raycast(VoxelScene scene, double ox, double oy, double oz,
                               double dx, double dy, double dz) {
        int x = (int) Math.floor(ox);
        int y = (int) Math.floor(oy);
        int z = (int) Math.floor(oz);
        int stepX = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int stepY = dy > 0 ? 1 : dy < 0 ? -1 : 0;
        int stepZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : (stepX > 0 ? (x + 1 - ox) : (ox - x)) * tDeltaX;
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY
                : (stepY > 0 ? (y + 1 - oy) : (oy - y)) * tDeltaY;
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : (stepZ > 0 ? (z + 1 - oz) : (oz - z)) * tDeltaZ;
        double t = 0.0;
        while (t <= MAX_PICK_DISTANCE) {
            if (scene.solid(x, y, z)) return new Hit(x, y, z, t);
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                if (stepX == 0) break;
                x += stepX;
                t = tMaxX;
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                if (stepY == 0) break;
                y += stepY;
                t = tMaxY;
                tMaxY += tDeltaY;
            } else {
                if (stepZ == 0) break;
                z += stepZ;
                t = tMaxZ;
                tMaxZ += tDeltaZ;
            }
        }
        return null;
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

    /** 合并矩形（u∈[u0,u1), v∈[v0,v1)）→ 4 个世界顶点（按平面/两轴映射）。 */
    private static void emitQuad(double[] vx, double[] vy, double[] vz,
                                 int axis, int plane, int uAxis, int vAxis,
                                 int u0, int v0, int u1, int v1) {
        for (int i = 0; i < 4; i++) {
            int u = (i == 1 || i == 2) ? u1 : u0;
            int v = (i == 2 || i == 3) ? v1 : v0;
            vx[i] = axis == 0 ? plane : uAxis == 0 ? u : vAxis == 0 ? v : 0;
            vy[i] = axis == 1 ? plane : uAxis == 1 ? u : vAxis == 1 ? v : 0;
            vz[i] = axis == 2 ? plane : uAxis == 2 ? u : vAxis == 2 ? v : 0;
        }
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
        double inv = 1.0 / denom;
        double a0 = (y1 - y2) * inv;
        double b0 = (x2 - x1) * inv;
        double c0 = (-a0 * x2 - b0 * y2) + (a0 + b0) * 0.5;
        double a1 = (y2 - y0) * inv;
        double b1 = (x0 - x2) * inv;
        double c1 = (-a1 * x2 - b1 * y2) + (a1 + b1) * 0.5;
        int minX = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2))));
        int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2))));
        int minY = Math.max(0, (int) Math.floor(Math.min(y0, Math.min(y1, y2))));
        int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2))));
        if (minX > maxX || minY > maxY) return;
        for (int py = minY; py <= maxY; py++) {
            double w0Row = a0 * minX + b0 * py + c0;
            double w1Row = a1 * minX + b1 * py + c1;
            int idx = py * w + minX;
            for (int px = minX; px <= maxX; px++, idx++) {
                double w0 = w0Row;
                double w1 = w1Row;
                w0Row += a0;
                w1Row += a1;
                if (w0 < 0 || w1 < 0 || w0 + w1 > 1.0) continue;
                double d = w0 * z0 + w1 * z1 + (1.0 - w0 - w1) * z2;
                if (d <= 0) continue;
                if (d < depth[idx]) {
                    depth[idx] = (float) d;
                    color[idx] = rgb;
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
