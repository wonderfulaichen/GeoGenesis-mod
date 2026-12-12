package com.geogenesis.diagnostics;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 诊断渲染：山体阴影底图 + 水/变化叠加。纯诊断，不参与生产。
 *
 * <p>水色只覆盖高流量格（阈值由调用方给），避免整片蓝把地形冲掉；
 * 变化图用半透明红/蓝叠在地形上（红=淤积/抬高，蓝=侵蚀/下切）。</p>
 */
public final class ShRender {
    private ShRender() { }

    public static BufferedImage hillshade(double[] y, int n, int scale, double exaggeration) {
        BufferedImage img = new BufferedImage(n * scale, n * scale, BufferedImage.TYPE_INT_RGB);
        double lx = -0.55, ly = 0.70, lz = 0.45;
        double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
        lx /= ll; ly /= ll; lz /= ll;
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int i = z * n + x;
                double dx = ((x + 1 < n ? y[i + 1] : y[i]) - (x > 0 ? y[i - 1] : y[i]))
                        * 0.5 * exaggeration;
                double dz = ((z + 1 < n ? y[i + n] : y[i]) - (z > 0 ? y[i - n] : y[i]))
                        * 0.5 * exaggeration;
                double nx = -dx, ny = 1.0, nz = -dz;
                double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
                nx /= nl; ny /= nl; nz /= nl;
                double dot = Math.max(0.0, nx * lx + ny * ly + nz * lz);
                int g = (int) Math.round(35 + 210 * (0.25 + 0.75 * dot));
                g = Math.max(0, Math.min(255, g));
                int rgb = (g << 16) | (g << 8) | g;
                fill(img, x, z, scale, rgb);
            }
        }
        return img;
    }

    /** 海/高流量水叠加；gate ∈ [0,1]，threshold 以下不画，保持地形可读。 */
    public static void water(BufferedImage img, int n, int scale, float[] gate,
                             float threshold, float seaE, double[] y, int waterRgb) {
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int i = z * n + x;
                int rgb;
                if (y[i] <= seaE) rgb = 0x1F4E79;
                else if (gate[i] >= threshold) rgb = waterRgb;
                else continue;
                blend(img, x, z, scale, rgb, y[i] <= seaE ? 0.85f : 0.65f);
            }
        }
    }

    /** 变化叠加：红=after>before（淤积/抬高），蓝=after<before（侵蚀/下切）。 */
    public static void change(BufferedImage img, int n, int scale,
                              double[] before, double[] after, float alpha) {
        double max = 1e-9;
        for (int i = 0; i < after.length; i++)
            max = Math.max(max, Math.abs(after[i] - before[i]));
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int i = z * n + x;
                double d = after[i] - before[i];
                if (Math.abs(d) < max * 0.05) continue;
                int rgb = d >= 0 ? 0xD24A4A : 0x3A6FD8;
                float a = (float) (alpha * Math.min(1.0, Math.abs(d) / max + 0.25));
                blend(img, x, z, scale, rgb, a);
            }
        }
    }

    /** 三面板：B 地形 / SH 地形+水 / 变化叠在地形。 */
    public static BufferedImage overview(double[] bY, double[] shY, byte[] bMat, byte[] shMat,
                                         float[] waterGate, float[] flowGate, float seaE,
                                         double[] before, double[] after, int n, int scale,
                                         String[] titles) {
        BufferedImage b = hillshade(bY, n, scale, 2.0);
        materials(b, bMat, n, scale, 0.45f);
        BufferedImage s = hillshade(shY, n, scale, 2.0);
        materials(s, shMat, n, scale, 0.45f);
        rivers(s, n, scale, flowGate, 0.80f, 0x00C8B4);
        water(s, n, scale, waterGate, 0.55f, seaE, shY, 0x3E8FBF);
        BufferedImage c = hillshade(shY, n, scale, 2.0);
        materials(c, shMat, n, scale, 0.35f);
        change(c, n, scale, before, after, 0.75f);
        int w = n * scale;
        int label = 30;
        BufferedImage out = new BufferedImage(w * 3, w + label, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(24, 24, 24));
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(b, 0, label, null);
        g.drawImage(s, w, label, null);
        g.drawImage(c, w * 2, label, null);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 15));
        for (int i = 0; i < 3; i++) {
            String t = i < titles.length ? titles[i] : "";
            g.drawString(t, i * w + 10, 20);
        }
        g.dispose();
        return out;
    }

    /** SoilMachine 粒度叠色：0=sand, 1=silt, 2=clay, 3=gravel, 4=rock。 */
    public static void materials(BufferedImage img, byte[] material, int n, int scale, float alpha) {
        int[] colors = {0xD8C080, 0xB08A60, 0x9A8F86, 0x8A8A8A, 0xA6A6A6};
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int type = material[z * n + x];
                int rgb = colors[Math.max(0, Math.min(colors.length - 1, type))];
                blend(img, x, z, scale, rgb, alpha);
            }
        }
    }

    /** 河道线叠加：只叠高流量格，颜色与湖区区分。 */
    public static void rivers(BufferedImage img, int n, int scale, float[] flowGate,
                              float threshold, int rgb) {
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int i = z * n + x;
                if (flowGate[i] >= threshold) blend(img, x, z, scale, rgb, 0.60f);
            }
        }
    }

    /** 单幅：地形+水。 */
    public static BufferedImage waterPanel(double[] y, float[] gate, float seaE,
                                           int n, int scale, int waterRgb) {
        BufferedImage img = hillshade(y, n, scale, 2.0);
        water(img, n, scale, gate, 0.55f, seaE, y, waterRgb);
        return img;
    }

    /** 单幅：地形+变化。 */
    public static BufferedImage changePanel(double[] y, double[] before, double[] after,
                                            int n, int scale) {
        BufferedImage img = hillshade(y, n, scale, 2.0);
        change(img, n, scale, before, after, 0.75f);
        return img;
    }

    public static void save(BufferedImage img, File file) throws Exception {
        ImageIO.write(img, "png", file);
    }

    private static void fill(BufferedImage img, int x, int z, int scale, int rgb) {
        for (int sy = 0; sy < scale; sy++)
            for (int sx = 0; sx < scale; sx++)
                img.setRGB(x * scale + sx, z * scale + sy, rgb);
    }

    private static void blend(BufferedImage img, int x, int z, int scale, int rgb, float a) {
        a = Math.max(0, Math.min(1, a));
        for (int sy = 0; sy < scale; sy++) {
            for (int sx = 0; sx < scale; sx++) {
                int px = img.getRGB(x * scale + sx, z * scale + sy);
                int pr = (px >> 16) & 255, pg = (px >> 8) & 255, pb = px & 255;
                int br = (rgb >> 16) & 255, bg = (rgb >> 8) & 255, bb = rgb & 255;
                int r = Math.round(pr + (br - pr) * a);
                int g = Math.round(pg + (bg - pg) * a);
                int bl = Math.round(pb + (bb - pb) * a);
                img.setRGB(x * scale + sx, z * scale + sy, (r << 16) | (g << 8) | bl);
            }
        }
    }
}
