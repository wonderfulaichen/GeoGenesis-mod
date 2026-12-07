package com.geogenesis.worldgen.terrain.morph;

/**
 * HILLS_2 噪声树逐节点剖面（2026-12-07）：定位「第⑧→⑨步双折痕」在树里的起源节点。
 *
 * <p>背景：500wu 窗口 (4520,9868) 的 landLocal/e/y 上有一对平行坡度台阶
 * （B2 剖面 t=-41.1 与 -24.7，间隔 16.4wu，中间为缓坡带）。合成层已排除
 * （alpha8 无台阶、w8=1 单条目），台阶在 entry[4]=HILLS2 的 raw 里。</p>
 *
 * <p>本探针按 {@code MorphCatalog.hills2()} 的完全相同构造（smoothWindows=false，
 * familySeed = SEED+OFF_HILLS2）复刻树，并沿与 B2 相同的剖面线逐节点输出，
 * 使「台阶最早出现在哪个节点」可判。</p>
 *
 * <p>用法：{@code gradlew runV2Hills2FoldProbe}（输出 CSV 到 stdout）。</p>
 */
public final class V2Hills2FoldProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;

    private V2Hills2FoldProbe() {
    }

    public static void main(String[] args) {
        if (args.length >= 6) {
            // 半径模式：cx,cz,nx,nz,span,steps → 打印 ridge 内部各量（含 weight clamp 状态）
            ridgeInternals(Double.parseDouble(args[0]), Double.parseDouble(args[1]),
                    Double.parseDouble(args[2]), Double.parseDouble(args[3]),
                    Double.parseDouble(args[4]), Integer.parseInt(args[5]));
            return;
        }
        double cx = args.length >= 4 ? Double.parseDouble(args[0]) : 4547.8;
        double cz = args.length >= 4 ? Double.parseDouble(args[1]) : 9840.2;
        double nx = args.length >= 4 ? Double.parseDouble(args[2]) : -0.657;
        double nz = args.length >= 4 ? Double.parseDouble(args[3]) : 0.756;
        double norm = Math.hypot(nx, nz);
        nx /= norm;
        nz /= norm;
        double span = 60.0;
        int steps = 300;

        long familySeed = SEED + MorphCatalog.OFF_HILLS2;
        int base = (int) (familySeed ^ (familySeed >>> 32));
        int[] cursor = {base};
        java.util.function.IntSupplier next = () -> cursor[0]++;

        // ---- 与 HillsRecipe.build(HILLS_2, next, smoothWindows=false) 逐行同构 ----
        MorphNoise.Node cubic = MorphNoise.Cubic.ofScale(next.getAsInt(), 128f, 2, 2f, 0.5f);
        MorphNoise.Node perlin32 = MorphNoise.Perlin.ofScale(next.getAsInt(), 32f, 4);
        MorphNoise.Node scaler1 = new MorphNoise.AlphaMix(perlin32, 0.075f);
        MorphNoise.Node mul1 = new MorphNoise.Mul(cubic, scaler1);
        int warp1Seed = next.getAsInt();
        MorphNoise.Node warp1X = MorphNoise.Perlin.ofScale(warp1Seed, 30f, 3);
        MorphNoise.Node warp1Z = MorphNoise.Perlin.ofScale(warp1Seed + 1, 30f, 3);
        MorphNoise.Node warped1 = new MorphNoise.Warped(mul1, warp1X, warp1Z, 20f);
        int warp2Seed = next.getAsInt();
        MorphNoise.Node warp2X = MorphNoise.Perlin.ofScale(warp2Seed, 400f, 3);
        MorphNoise.Node warp2Z = MorphNoise.Perlin.ofScale(warp2Seed + 1, 400f, 3);
        MorphNoise.Node warped2 = new MorphNoise.Warped(warped1, warp2X, warp2Z, 200f);
        int ridgeSeed = next.getAsInt();
        MorphNoise.Node ridge = MorphNoise.PerlinRidge.ofScale(ridgeSeed, 512f, 2);
        MorphNoise.Node scaler2 = new MorphNoise.AlphaMix(ridge, 0.8f);
        MorphNoise.Node body = new MorphNoise.Mul(warped2, scaler2);

        System.out.println("t,x,z,cubic,scaler1,mul1,warpOX1,warpOZ1,warped1,warpOX2,warpOZ2,"
                + "warped2,ridge,scaler2,body");
        int n = Math.max(3, steps);
        double[] t = new double[n];
        double[][] v = new double[15][n];
        for (int i = 0; i < n; i++) {
            double tt = -span + 2.0 * span * i / (n - 1.0);
            double x = cx + nx * tt, z = cz + nz * tt;
            t[i] = tt;
            float fx = (float) x, fz = (float) z;
            double ox1 = (warp1X.compute(fx, fz) - 0.5f) * 20f;
            double oz1 = (warp1Z.compute(fx, fz) - 0.5f) * 20f;
            // warp2 的偏移在 warped1 内部坐标系评估：复刻 Warped.compute 的组合
            double p1x = x + ox1, p1z = z + oz1;
            double ox2 = (warp2X.compute((float) p1x, (float) p1z) - 0.5f) * 200f;
            double oz2 = (warp2Z.compute((float) p1x, (float) p1z) - 0.5f) * 200f;
            v[0][i] = cubic.compute(fx, fz);
            v[1][i] = scaler1.compute(fx, fz);
            v[2][i] = mul1.compute(fx, fz);
            v[3][i] = ox1;
            v[4][i] = oz1;
            v[5][i] = warped1.compute(fx, fz);
            v[6][i] = ox2;
            v[7][i] = oz2;
            v[8][i] = warped2.compute(fx, fz);
            v[9][i] = ridge.compute(fx, fz);
            v[10][i] = scaler2.compute(fx, fz);
            v[11][i] = body.compute(fx, fz);
            System.out.printf(java.util.Locale.ROOT,
                    "%.4f,%.4f,%.4f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f%n",
                    tt, x, z, v[0][i], v[1][i], v[2][i], v[3][i], v[4][i], v[5][i],
                    v[6][i], v[7][i], v[8][i], v[9][i], v[10][i], v[11][i]);
        }

        // 逐节点坡度台阶扫描（t=-41.1 与 -24.7）
        String[] names = {"cubic", "scaler1", "mul1", "warpOX1", "warpOZ1", "warped1",
                "warpOX2", "warpOZ2", "warped2", "ridge", "scaler2", "body"};
        int[] idxMap = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
        System.err.println("=== slope step scan (d1/wu) ===");
        for (int k = 0; k < names.length; k++) {
            double[] vv = v[idxMap[k]];
            double[] d1 = new double[n - 1];
            for (int i = 0; i < n - 1; i++) d1[i] = (vv[i + 1] - vv[i]) / (t[i + 1] - t[i]);
            double maxDev = 0;
            double at = 0;
            for (int i = 2; i < n - 3; i++) {
                double[] win = java.util.Arrays.copyOfRange(d1, Math.max(0, i - 8), Math.min(n - 1, i + 8));
                java.util.Arrays.sort(win);
                double baseMed = win[win.length / 2];
                double dev = Math.abs(d1[i] - baseMed);
                if (dev > maxDev) {
                    maxDev = dev;
                    at = t[i];
                }
            }
            System.err.printf(java.util.Locale.ROOT, "%-9s maxDev=%.3e at t=%.1f%n", names[k], maxDev, at);
        }
    }

    /**
     * ridge 内部量剖面：{@code PerlinRidge.compute} 两倍频的
     * {@code n/a/signal/weight} 逐值打印，检查 {@code weight=clamp(2·signal,0,1)}
     * 的钳制边界（signal=0.5 ⇔ a≈0.293 等值线）是否落在折痕上。
     */
    private static void ridgeInternals(double cx, double cz, double nx, double nz,
                                       double span, int steps) {
        double norm = Math.hypot(nx, nz);
        nx /= norm;
        nz /= norm;
        long familySeed = SEED + MorphCatalog.OFF_HILLS2;
        int base = (int) (familySeed ^ (familySeed >>> 32));
        int[] cursor = {base};
        java.util.function.IntSupplier next = () -> cursor[0]++;
        next.getAsInt(); // cubic seed
        next.getAsInt(); // perlin32 seed
        int warp1Seed = next.getAsInt();
        int warp2Seed = next.getAsInt();
        int ridgeSeed = next.getAsInt();
        MorphNoise.Node w1x = MorphNoise.Perlin.ofScale(warp1Seed, 30f, 3);
        MorphNoise.Node w1z = MorphNoise.Perlin.ofScale(warp1Seed + 1, 30f, 3);
        MorphNoise.Node w2x = MorphNoise.Perlin.ofScale(warp2Seed, 400f, 3);
        MorphNoise.Node w2z = MorphNoise.Perlin.ofScale(warp2Seed + 1, 400f, 3);
        float f = 1f / 512f;
        System.out.println("t,x,z,p2x,p2z,n1,a1,sig1,w1Clamped,n2,sig2,ridgeUnrounded,ridgeRounded");
        int n = Math.max(3, steps);
        for (int i = 0; i < n; i++) {
            double tt = -span + 2.0 * span * i / (n - 1.0);
            double x = cx + nx * tt, z = cz + nz * tt;
            float fx = (float) x, fz = (float) z;
            double ox1 = (w1x.compute(fx, fz) - 0.5f) * 20f;
            double oz1 = (w1z.compute(fx, fz) - 0.5f) * 20f;
            double p1x = x + ox1, p1z = z + oz1;
            double ox2 = (w2x.compute((float) p1x, (float) p1z) - 0.5f) * 200f;
            double oz2 = (w2z.compute((float) p1x, (float) p1z) - 0.5f) * 200f;
            double p2x = p1x + ox2, p2z = p1z + oz2;
            // 手动展开 PerlinRidge.compute（2 倍频，频率 1/512，lac=2，gain=0.975）
            float xf = (float) p2x * f, zf = (float) p2z * f;
            double valueU = 0, valueR = 0;
            double weightU = 1, weightR = 1;
            double amp = 2.0;
            double n1 = 0, a1 = 0, sig1 = 0, w1 = 0, n2 = 0, sig2 = 0;
            for (int o = 0; o < 2; o++) {
                float nv = MorphNoise.Perlin.sample(xf, zf, ridgeSeed + o, true);
                double au = Math.abs(nv);
                double ar = Math.sqrt(nv * nv + (double) BILLOW_ROUND * BILLOW_ROUND) - BILLOW_ROUND;
                double su = (1 - au) * (1 - au) * weightU;
                double sr = (1 - ar) * (1 - ar) * weightR;
                if (o == 0) {
                    n1 = nv;
                    a1 = au;
                    sig1 = su;
                    weightU = Math.min(1.0, Math.max(0.0, su * amp));
                    weightR = Math.min(1.0, Math.max(0.0, sr * amp));
                    w1 = weightU;
                } else {
                    n2 = nv;
                    sig2 = su;
                }
                valueU += su * (o == 0 ? 1.0 : 0.5);
                valueR += sr * (o == 0 ? 1.0 : 0.5);
                xf *= 2f;
                zf *= 2f;
                amp *= 0.975;
            }
            System.out.printf(java.util.Locale.ROOT,
                    "%.4f,%.4f,%.4f,%.4f,%.4f,%.5f,%.5f,%.6f,%.0f,%.5f,%.6f,%.6f,%.6f%n",
                    tt, x, z, p2x, p2z, n1, a1, sig1, weightU >= 0.999999 ? 1.0 : 0.0,
                    n2, sig2, valueU, valueR);
        }
    }

    /** 与 HillsRecipe.BILLOW_ROUND 一致（0.02）。 */
    private static final float BILLOW_ROUND = 0.02f;
}
