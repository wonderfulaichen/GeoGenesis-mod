package com.geogenesis.worldgen.terrain;

import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import com.geogenesis.worldgen.terrain.v2.V2ContinentLobeFields;
import com.geogenesis.worldgen.terrain.v2.V2InfiniteCrustField;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * V2 分阶段成像探针：把「古陆核 → 地壳 → 基底 → morph → 最终 Y」每层各渲染一张图。
 *
 * <p>用法：{@code gradlew runV2StageRenderProbe -PprobeArgs="size,radiusWu,cx,cz"}（wu）。
 * 输出固定为 build/v2-stage/。只读诊断，不改变生产产出。</p>
 */
public final class V2StageRenderProbe {
    private static final long SEED = 9_139_912_035_078_620_160L;
    private static final String OUT_DIR = "v2-stage";

    private V2StageRenderProbe() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        String[] a = args.length >= 2 ? args : args[0].split(",");
        try (TerrainProbeConfig config = TerrainProbeConfig.openDefault()) {
            if ("grid".equals(a[0])) {
                // 网格模式：grid,size,n,cx,cz → x,z,distConv,distDiv,distColl,convRaw,dcrust,y
                grid(Integer.parseInt(a[1]), Integer.parseInt(a[2]),
                        Double.parseDouble(a[3]), Double.parseDouble(a[4]), config.params());
                return;
            }
            if ("lobegrid".equals(a[0])) {
                // 瓣网格：lobegrid,size,n,cx,cz → x,z,gap,max1,max2
                lobeGrid(Integer.parseInt(a[1]), Integer.parseInt(a[2]),
                        Double.parseDouble(a[3]), Double.parseDouble(a[4]), config.params());
                return;
            }
            if ("curv".equals(a[0])) {
                // 曲率图：curv,size,n,cx,cz → build/v2-stage/curv.png
                curvatureImage(Integer.parseInt(a[1]), Integer.parseInt(a[2]),
                        Double.parseDouble(a[3]), Double.parseDouble(a[4]), config.params());
                return;
            }
            int size = Integer.parseInt(a[0]);
            double radius = Double.parseDouble(a[1]);
            double cx = Double.parseDouble(a[2]);
            double cz = Double.parseDouble(a[3]);
            if (a.length >= 8) {
                // 剖面模式：size,radius,cx,cz,nx,nz,steps,span
                double nx = Double.parseDouble(a[4]);
                double nz = Double.parseDouble(a[5]);
                int steps = Integer.parseInt(a[6]);
                double span = Double.parseDouble(a[7]);
                profile(cx, cz, nx, nz, steps, span, config.params());
            } else {
                run(size, radius, cx, cz, config.params());
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** 瓣值网格：前两大瓣的 gap（gap=0 → 瓣间中垂线，max 合成的折线位置）。 */
    private static void lobeGrid(int size, int n, double cx, double cz, TerrainParams params) {
        double hs = params.horizontalScale();
        TectonicField tectonic = new TectonicField(SEED, params,
                TectonicField.Parameters.V2_REFERENCE);
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic, hs,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        double r = size / 2.0;
        System.out.println("x,z,gap,max1,max2");
        for (int j = 0; j < n; j++) {
            double z = cz - r + 2.0 * r * j / (n - 1.0);
            for (int i = 0; i < n; i++) {
                double x = cx - r + 2.0 * r * i / (n - 1.0);
                double[] q = crust.continentField().topTwoGap(x * hs, z * hs);
                System.out.printf(Locale.ROOT, "%.4f,%.4f,%.6f,%.6f,%.6f%n",
                        x, z, q[2], q[0], q[1]);
            }
        }
    }

    /** 距离场网格（用于画等值线，验证“等值线是否直线”）。 */
    private static void grid(int size, int n, double cx, double cz, TerrainParams params) {
        double hs = params.horizontalScale();
        TectonicField tectonic = new TectonicField(SEED, params,
                TectonicField.Parameters.V2_REFERENCE);
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic, hs,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        double r = size / 2.0;
        System.out.println("x,z,distConv,distDiv,distColl,convRaw,dcrust,crust");
        for (int j = 0; j < n; j++) {
            double z = cz - r + 2.0 * r * j / (n - 1.0);
            for (int i = 0; i < n; i++) {
                double x = cx - r + 2.0 * r * i / (n - 1.0);
                double bx = x * hs, bz = z * hs;
                V2InfiniteCrustField.FeedbackDiagnostics fd = crust.feedbackDiagnostics(bx, bz);
                System.out.printf(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f,%.4f,%.6f,%.6f,%.6f%n",
                        x, z, fd.distConv() * hs, fd.distDiv() * hs, fd.distCollision() * hs,
                        fd.convRaw(), fd.dCrust(), crust.crust(bx, bz));
            }
        }
    }

    /**
     * 曲率图：{@code |Δxx Y| + |Δzz Y|}（格/px²），p99 归一化。
     * 折痕（斜率跳变）是 1~2px 亮线；平滑脊的两翼是宽而暗的带。
     */
    private static void curvatureImage(int sizeWu, int n, double cx, double cz,
                                       TerrainParams params) {
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params,
                HeightProfile.fromId(HeightProfile.V2_ID));
        HeightCurve curve = sampler.heightCurve();
        double[][] y = new double[n][n];
        double r = sizeWu / 2.0;
        for (int j = 0; j < n; j++) {
            double z = cz - r + 2.0 * r * j / (n - 1.0);
            for (int i = 0; i < n; i++) {
                double x = cx - r + 2.0 * r * i / (n - 1.0);
                y[j][i] = curve.heightFromE(sampler.sampleColumn(x, z).e);
            }
        }
        double[][] k = new double[n][n];
        double[] all = new double[(n - 2) * (n - 2)];
        int p = 0;
        for (int j = 1; j + 1 < n; j++) {
            for (int i = 1; i + 1 < n; i++) {
                double kx = Math.abs(y[j][i + 1] - 2.0 * y[j][i] + y[j][i - 1]);
                double kz = Math.abs(y[j + 1][i] - 2.0 * y[j][i] + y[j - 1][i]);
                k[j][i] = kx + kz;
                all[p++] = k[j][i];
            }
        }
        java.util.Arrays.sort(all);
        double p99 = all[(int) Math.min(all.length - 1, all.length * 0.99)];
        if (!(p99 > 1e-12)) p99 = 1.0;
        double yMin = Double.POSITIVE_INFINITY, yMax = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                yMin = Math.min(yMin, y[j][i]);
                yMax = Math.max(yMax, y[j][i]);
            }
        }
        double yRange = Math.max(1e-9, yMax - yMin);
        BufferedImage gray = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double v = Math.min(1.0, k[j][i] / p99);
                int g = (int) Math.round(Math.pow(v, 0.5) * 255.0);
                img.setRGB(i, j, (g << 16) | (g << 8) | g);
                int gy = (int) Math.round((y[j][i] - yMin) / yRange * 255.0);
                gray.setRGB(i, j, (gy << 16) | (gy << 8) | gy);
            }
        }
        try {
            java.nio.file.Path dir = java.nio.file.Path.of("build", "v2-stage");
            java.nio.file.Files.createDirectories(dir);
            ImageIO.write(img, "png", dir.resolve("curv.png").toFile());
            ImageIO.write(gray, "png", dir.resolve("ygray.png").toFile());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        System.out.printf(Locale.ROOT,
                "curv: p50=%.4g p99=%.4g max=%.4g → build/v2-stage/curv.png%n",
                all[all.length / 2], p99, all[all.length - 1]);
    }

    /** 沿法向剖面的逐层数值（%.9f），供外部作图验证「哪一层在折痕处折转」。 */
    private static void profile(double cx, double cz, double nx, double nz, int steps, double span,
                                TerrainParams params) {
        double hs = params.horizontalScale();
        TectonicField tectonic = new TectonicField(SEED, params,
                TectonicField.Parameters.V2_REFERENCE);
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic, hs,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params,
                HeightProfile.fromId(HeightProfile.V2_ID));
        double norm = Math.hypot(nx, nz);
        nx /= norm;
        nz /= norm;
        System.out.println("t,x,z,lobe,dcrust,comp,margin,div,gate,crust,ebase,h,landlocal,e,y,"
                + "oro,col,rif,minSpanMargin,minSpanClamped,activeEntries,"
                + "kRaw,kTerrace,kBad,kErosion,kAmp,kBias,kValue,w0,"
                + "mapLo0,mapHi0,mapLo,mapHi,mapMapped,mapSpan0,"
                + "dConvW,dDivW,envConv,envDiv,alpha8,e8raw,e8left,e8right,siteWinner,sw0,sw1,sw2,"
                + "w5,w8,w15,w17,b5,b8,b15,b17,nz,wsum,tSrc,tTerr,tSurf,plateauW,mountainW,tdx,tdz,coast,"
                + "landWeight,lgGate,lgMapped,lgTrend,lgBudget,landMask,landAlpha,landRegion");
        int n = Math.max(3, steps);
        for (int i = 0; i < n; i++) {
            double t = -span + 2.0 * span * i / (n - 1.0);
            double x = cx + nx * t;
            double z = cz + nz * t;
            double bx = x * hs, bz = z * hs;
            V2InfiniteCrustField.FeedbackDiagnostics fd = crust.feedbackDiagnostics(bx, bz);
            var comps = sampler.terrainComponents(x, z);
            var ls = sampler.landField().sample(x, z);
            double[] spanState = sampler.debugTypeRangeState(x, z);
            double[] trace = sampler.landField().debugKernelTrace(x, z);
            double[] w = Arrays.copyOfRange(trace, 7, trace.length);
            double[] mapState = sampler.debugTypeMapComponents(x, z, ls.coveredHeight(), w);
            if (mapState == null) {
                mapState = new double[6];
            }
            double[] tc = sampler.landField().debugTerraceChain(x, z, w);
            var ts = tectonic.sample(x, z);   // 注意：TectonicField 采样输入是 wu
            double dConvW = ts.distConvDirect() * hs;
            double dDivW = ts.distDivDirect() * hs;
            double envConv = beltEnvelope(dConvW);
            double envDiv = beltEnvelope(dDivW);
            double[] site = sampler.landField().debugSiteState(x, z);
            double sw0 = site.length > 1 ? site[1] : 0.0;
            double sw1 = site.length > 2 ? site[2] : 0.0;
            double sw2 = site.length > 3 ? site[3] : 0.0;
            int nonzero = 0;
            double wsum = 0.0;
            for (double wv : w) {
                if (wv != 0.0) {
                    nonzero++;
                    wsum += wv;
                }
            }
            System.out.printf(Locale.ROOT,
                    "%.4f,%.4f,%.4f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,"
                            + "%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.0f,%.0f,"
                            + "%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,"
                            + "%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.3f,%.3f,%.6f,%.6f,%.9f,%.6f,%.6f,%.6f,"
                            + "%.0f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,"
                            + "%.9f,%.9f,%.9f,%.9f,%.0f,%.9f,"
                            + "%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.9f%n",
                    t, x, z, fd.rawLobe(), fd.dCrust(), fd.compression(), fd.margin(),
                    fd.divergence(), fd.gate(), crust.crust(bx, bz), comps.base().eBase(),
                    ls.coveredHeight(), comps.landLocalE(), comps.finalE(),
                    sampler.heightCurve().heightFromE(comps.finalE()),
                    spanState[0], spanState[1], spanState[2], spanState[3],
                    spanState[4], spanState[5],
                    trace[0], trace[1], trace[2], trace[3], trace[4], trace[5], trace[6], trace[7],
                    mapState[0], mapState[1], mapState[2], mapState[3], mapState[4], mapState[5],
                    dConvW, dDivW, envConv, envDiv,
                    sampler.landField().debugCompositeAlpha(8, x, z),
                    sampler.landField().debugEntryValue(8, 0, x, z),
                    sampler.landField().debugEntryValue(8, 1, x, z),
                    sampler.landField().debugEntryValue(8, 2, x, z),
                    site[0], sw0, sw1, sw2,
                    trace[12], trace[15], trace[22], trace[24],
                    sampler.landField().debugRecipeParam(5, x, z, true),
                    sampler.landField().debugRecipeParam(8, x, z, true),
                    sampler.landField().debugRecipeParam(15, x, z, true),
                    sampler.landField().debugRecipeParam(17, x, z, true),
                    (double) nonzero, wsum,
                    tc[0], tc[1], tc[2], tc[3], tc[4], tc[5], tc[6], crust.coastTerm(bx, bz),
                    comps.landWeight(), comps.morphGate(), comps.mappedE(),
                    comps.mappedWithTrendE(), comps.budget(),
                    ls.mask(), ls.alpha(), ls.regionHeight());
        }
    }

    /** 与 {@code V2InfiniteUpliftField.beltEnvelope} 同式（760 格 reach）。 */
    private static double beltEnvelope(double dW) {
        return dW >= 760.0 ? 0.0
                : Math.pow(Math.cos(Math.PI * 0.5 * dW / 760.0), 2.0);
    }

    private static void run(int n, double radius, double cx, double cz,
                            TerrainParams params) throws IOException {
        double hs = params.horizontalScale();
        TectonicField tectonic = new TectonicField(SEED, params,
                TectonicField.Parameters.V2_REFERENCE);
        V2InfiniteCrustField crust = new V2InfiniteCrustField(SEED,
                V2InfiniteCrustField.DEFAULT_CONTINENT_GRID, tectonic, hs,
                V2InfiniteCrustField.DEFAULT_DRIFT_BLOCKS);
        MorphTerrainSampler sampler = new MorphTerrainSampler(SEED, params,
                HeightProfile.fromId(HeightProfile.V2_ID));
        V2ContinentLobeFields lobeField = crust.continentField();

        double[][] lobe = new double[n][n];
        double[][] lobem1 = new double[n][n];
        double[][] lobegap = new double[n][n];
        double[][] lobev = new double[n][n];
        double[][] landMask = new double[n][n];
        double[][] landAlpha = new double[n][n];
        double[][] landRegion = new double[n][n];
        double[][] landOldP = new double[n][n];
        double[][] hmap = new double[n][n];
        double[][] mapk = new double[n][n];
        double[][] htrail = new double[n][n];
        double[][] e8rawL = new double[n][n];
        double[][] e8leftL = new double[n][n];
        double[][] e8rightL = new double[n][n];
        double[][] alpha8L = new double[n][n];
        double[][] dcrust = new double[n][n];
        double[][] comp = new double[n][n];
        double[][] margin = new double[n][n];
        double[][] div = new double[n][n];
        double[][] gate = new double[n][n];
        double[][] sConv = new double[n][n];
        double[][] sColl = new double[n][n];
        double[][] sDiv = new double[n][n];
        double[][] convRaw = new double[n][n];
        double[][] distConv = new double[n][n];
        double[][] distDiv = new double[n][n];
        double[][] distColl = new double[n][n];
        double[][] crustV = new double[n][n];
        double[][] ebase = new double[n][n];
        double[][] covered = new double[n][n];
        double[][] landLocal = new double[n][n];
        double[][] eFinal = new double[n][n];
        double[][] yv = new double[n][n];

        for (int j = 0; j < n; j++) {
            double z = cz - radius + (2.0 * radius) * j / (n - 1.0);
            for (int i = 0; i < n; i++) {
                double x = cx - radius + (2.0 * radius) * i / (n - 1.0);
                double bx = x * hs, bz = z * hs;
                V2InfiniteCrustField.FeedbackDiagnostics fd = crust.feedbackDiagnostics(bx, bz);
                lobe[j][i] = fd.rawLobe();
                double[] tt = lobeField.topTwoGap(fd.lobeX(), fd.lobeZ());
                lobem1[j][i] = tt[0];
                lobegap[j][i] = tt[2];
                lobev[j][i] = lobeField.value(fd.lobeX(), fd.lobeZ());
                var lsf = sampler.landField().sample(x, z);
                landMask[j][i] = lsf.mask();
                landAlpha[j][i] = lsf.alpha();
                landRegion[j][i] = lsf.regionHeight();
                landOldP[j][i] = lsf.alpha() > 1e-6
                        ? (lsf.coveredHeight() - (1.0 - lsf.alpha()) * lsf.regionHeight())
                                / lsf.alpha()
                        : Double.NaN;
                double[] mst = sampler.debugTypeMapComponents(x, z, lsf.coveredHeight(), lsf.weight());
                hmap[j][i] = mst == null ? Double.NaN : mst[4];
                // 实际生效增益：(mapped − lo)/(h − lo0)；生产内 k 下限锁 1。
                mapk[j][i] = mst == null ? Double.NaN
                        : (mst[4] - mst[2]) / Math.max(1e-9, lsf.coveredHeight() - mst[0]);
                htrail[j][i] = mst == null ? Double.NaN
                        : mst[2] + (lsf.coveredHeight() - mst[0]);
                e8rawL[j][i] = sampler.landField().debugEntryValue(8, 0, x, z);
                e8leftL[j][i] = sampler.landField().debugEntryValue(8, 1, x, z);
                e8rightL[j][i] = sampler.landField().debugEntryValue(8, 2, x, z);
                alpha8L[j][i] = sampler.landField().debugCompositeAlpha(8, x, z);
                dcrust[j][i] = fd.dCrust();
                comp[j][i] = fd.compression();
                margin[j][i] = fd.margin();
                div[j][i] = fd.divergence();
                gate[j][i] = fd.gate();
                sConv[j][i] = fd.strengthConv();
                sColl[j][i] = fd.strengthCollision();
                sDiv[j][i] = fd.strengthDiv();
                convRaw[j][i] = fd.convRaw();
                distConv[j][i] = fd.distConv();
                distDiv[j][i] = fd.distDiv();
                distColl[j][i] = fd.distCollision();
                crustV[j][i] = crust.crust(bx, bz);
                var comps = sampler.terrainComponents(x, z);
                ebase[j][i] = comps.base().eBase();
                var ls = sampler.landField().sample(x, z);
                covered[j][i] = ls.coveredHeight();
                landLocal[j][i] = comps.landLocalE();
                eFinal[j][i] = comps.finalE();
                yv[j][i] = sampler.heightCurve().heightFromE(comps.finalE());
            }
        }

        Path dir = Path.of("build", OUT_DIR);
        Files.createDirectories(dir);
        double blocksPerPx = (2.0 * radius / n) * hs;
        write(dir, "lobe", lobe, blocksPerPx);
        write(dir, "lobem1", lobem1, blocksPerPx);
        write(dir, "lobegap", lobegap, blocksPerPx);
        write(dir, "lobev", lobev, blocksPerPx);
        write(dir, "landmask", landMask, blocksPerPx);
        write(dir, "landalpha", landAlpha, blocksPerPx);
        write(dir, "landregion", landRegion, blocksPerPx);
        write(dir, "landoldp", landOldP, blocksPerPx);
        write(dir, "hmap", hmap, blocksPerPx);
        write(dir, "mapk", mapk, blocksPerPx);
        write(dir, "htrail", htrail, blocksPerPx);
        write(dir, "e8raw", e8rawL, blocksPerPx);
        write(dir, "e8left", e8leftL, blocksPerPx);
        write(dir, "e8right", e8rightL, blocksPerPx);
        write(dir, "alpha8", alpha8L, blocksPerPx);
        write(dir, "dcrust", dcrust, blocksPerPx);
        write(dir, "comp", comp, blocksPerPx);
        write(dir, "margin", margin, blocksPerPx);
        write(dir, "div", div, blocksPerPx);
        write(dir, "gate", gate, blocksPerPx);
        write(dir, "sconv", sConv, blocksPerPx);
        write(dir, "scoll", sColl, blocksPerPx);
        write(dir, "sdiv", sDiv, blocksPerPx);
        write(dir, "convraw", convRaw, blocksPerPx);
        write(dir, "distconv", distConv, blocksPerPx);
        write(dir, "distdiv", distDiv, blocksPerPx);
        write(dir, "distcoll", distColl, blocksPerPx);
        write(dir, "crust", crustV, blocksPerPx);
        write(dir, "ebase", ebase, blocksPerPx);
        write(dir, "h", covered, blocksPerPx);
        write(dir, "landlocal", landLocal, blocksPerPx);
        write(dir, "e", eFinal, blocksPerPx);
        write(dir, "y", yv, blocksPerPx);
        writeYMap(dir, yv, blocksPerPx, n);
        // ★ 固定物理刻度的灰阶版（不做逐层归一化）：真实幅度可见，不会造出假条带。
        writeFixed(dir, "lobe", lobe, blocksPerPx, 52.0);
        writeFixed(dir, "dcrust", dcrust, blocksPerPx, 52.0);
        writeFixed(dir, "comp", comp, blocksPerPx, 52.0);
        writeFixed(dir, "margin", margin, blocksPerPx, 52.0);
        writeFixed(dir, "div", div, blocksPerPx, 52.0);
        writeFixed(dir, "gate", gate, blocksPerPx, 20.0);
        writeFixed(dir, "crust", crustV, blocksPerPx, 52.0);
        writeFixed(dir, "ebase", ebase, blocksPerPx, 150.0);
        writeFixed(dir, "h", covered, blocksPerPx, 225.0);
        writeFixed(dir, "landlocal", landLocal, blocksPerPx, 150.0);
        writeFixed(dir, "e", eFinal, blocksPerPx, 150.0);
        writeFixed(dir, "y", yv, blocksPerPx, 1.0);
        System.out.printf(Locale.ROOT, "stages -> build/%s%n", OUT_DIR);
    }

    /** 原始数值图（对比拉伸）+ 阴影图（仅作辅助；看幅度请用 *_flat.png）。 */
    private static void write(Path dir, String name, double[][] v, double blocksPerPx)
            throws IOException {
        int n = v.length;
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (double[] row : v) {
            for (double q : row) {
                if (Double.isFinite(q)) {
                    lo = Math.min(lo, q);
                    hi = Math.max(hi, q);
                }
            }
        }
        double span = Math.max(1e-12, hi - lo);
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                // ★ 2026-12-07：Bayer 4×4 抖动 —— 截断量化会把平滑场切成 256 级
                //   等值带（用户把等值带拥挤误读为"折痕"）。抖动只改变 8-bit 呈现，
                //   不改变数值。
                double q = (v[j][i] - lo) / span * 255.0 + dither(i, j);
                int k = (int) Math.max(0, Math.min(255, q));
                img.setRGB(i, j, (k << 16) | (k << 8) | k);
            }
        }
        ImageIO.write(img, "png", dir.resolve(name + ".png").toFile());

        BufferedImage hill = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                int j0 = Math.max(0, j - 1), j1 = Math.min(n - 1, j + 1);
                // 归一化梯度（1px 内变化 1% 层幅 ≈ 2.0）再乘固定放大：与 z_map 的物理
                // 梯度观感一致，避免原式「/span 后梯度~1e-4，hill 全灰看不出结构」。
                double gx = (v[j][i1] - v[j][i0]) / span / Math.max(1e-9, i1 - i0) * 200.0;
                double gy = (v[j1][i] - v[j0][i]) / span / Math.max(1e-9, j1 - j0) * 200.0;
                double nx = -gx * 6.0, ny = -gy * 6.0;
                double len = Math.sqrt(nx * nx + ny * ny + 1.0);
                double dd = (nx * -0.5 + ny * 0.5 + 0.7071) / len;
                int k = (int) Math.max(0, Math.min(255, (0.55 + 0.45 * dd) * 255.0));
                hill.setRGB(i, j, (k << 16) | (k << 8) | k);
            }
        }
        ImageIO.write(hill, "png", dir.resolve(name + "_hill.png").toFile());
    }

    /**
     * 固定物理刻度的阶段图（<b>纯灰阶、无调色板分段</b>）：把该层换成等效 Y 格数，
     * 以 span=20 格线性映射到 0..255。近常量的层显示为平坦灰，不会出现
     * 调色板 LAND_STOPS 造成的假“色带边界”。
     */
    private static void writeFixed(Path dir, String name, double[][] v, double blocksPerPx,
                                   double factor) throws IOException {
        int n = v.length;
        double sum = 0.0;
        for (double[] row : v) {
            for (double q : row) {
                sum += q * factor;
            }
        }
        double center = sum / (n * n);
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                double t = (v[j][i] * factor - center) / 20.0;
                // 同 write()：Bayer 抖动，避免 256 级截断把平滑场切成假等值带。
                double q = 128.0 + t * 127.0 + dither(i, j);
                int k = (int) Math.max(0, Math.min(255, q));
                img.setRGB(i, j, (k << 16) | (k << 8) | k);
            }
        }
        ImageIO.write(img, "png", dir.resolve(name + "_flat.png").toFile());
    }

    /** Bayer 4×4 有序抖动（±0.5 LSB），仅用于 8-bit 诊断图呈现。 */
    private static final int[][] BAYER4 = {
            {0, 8, 2, 10}, {12, 4, 14, 6}, {3, 11, 1, 9}, {15, 7, 13, 5}};

    private static double dither(int x, int y) {
        return (BAYER4[y & 3][x & 3] / 16.0) - 0.5;
    }

    /** 最终 Y 的原样地形图（与 V2EnvelopeLayoutProbe.heightImage 同式）。 */
    private static void writeYMap(Path dir, double[][] y, double blocksPerPx, int n)
            throws IOException {
        BufferedImage out = shaded(y, blocksPerPx, "STAGE y (final) | "
                + String.format(Locale.ROOT, "%.2f", blocksPerPx) + " blocks/px");
        ImageIO.write(out, "png", dir.resolve("y_map.png").toFile());
    }

    private static BufferedImage shaded(double[][] y, double blocksPerPx, String label) {
        int n = y.length;
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                img.setRGB(i, j, V2EnvelopeLayoutProbe.colorY(y[j][i]));
            }
        }
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int i0 = Math.max(0, i - 1), i1 = Math.min(n - 1, i + 1);
                int j0 = Math.max(0, j - 1), j1 = Math.min(n - 1, j + 1);
                double gx = (y[j][i1] - y[j][i0]) / Math.max(1e-9, (i1 - i0) * blocksPerPx);
                double gy = (y[j1][i] - y[j0][i]) / Math.max(1e-9, (j1 - j0) * blocksPerPx);
                double nx = -gx * 6.0, ny = -gy * 6.0;
                double len = Math.sqrt(nx * nx + ny * ny + 1.0);
                double dd = (nx * -0.5 + ny * 0.5 + 0.7071) / len;
                double sh = 0.55 + 0.45 * dd;   // 无 clamp：避免“明暗终止线”伪影
                int c = img.getRGB(i, j);
                int r = Math.min(255, (int) (((c >> 16) & 0xFF) * sh));
                int g = Math.min(255, (int) (((c >> 8) & 0xFF) * sh));
                int b = Math.min(255, (int) ((c & 0xFF) * sh));
                img.setRGB(i, j, (r << 16) | (g << 8) | b);
            }
        }
        java.awt.Graphics2D gr = img.createGraphics();
        gr.setColor(new java.awt.Color(0, 0, 0));
        gr.fillRect(0, 0, Math.min(n, 7 * label.length()), 16);
        gr.setColor(java.awt.Color.WHITE);
        gr.drawString(label, 4, 12);
        gr.dispose();
        return img;
    }
}
