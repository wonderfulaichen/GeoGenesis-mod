package com.geogenesis.worldgen.terrain.v2;

/**
 * The reference planet generator's elevation stage, reproduced term by term in Java.
 *
 * <p>Source: <code>参考/terrain/planet-simulation/planet.js.txt</code> lines 214–340 (plate Voronoi,
 * boundary detection, nearest-boundary propagation, tectonic uplift, base elevation, full-resolution
 * synthesis). The uplift table is where trenches, mid-ocean ridges, island arcs and orogenic belts
 * come from; it is copied branch by branch rather than approximated.</p>
 *
 * <p>The stage works on a coarse grid (512×256 over the whole planet, one cell ≈ 0.7°), exactly as
 * the reference does, because boundary propagation and neighbour tests need a field, not a point
 * function. The grid is built once per seed and then queried bilinearly.</p>
 */
public final class V2ReferenceElevation {
    private static final double DEG_TO_RAD = Math.PI / 180.0;
    /** Reference: 512 wide is the coarse grid cap (W ≤ 544 keeps the source's own resolution). */
    public static final int GRID_WIDTH = 512;
    public static final int GRID_HEIGHT = 256;

    private V2ReferenceElevation() {
    }

    /** A finished elevation grid with bilinear sampling for the endless world. */
    public record Grid(int width, int height, float[] elevation) {
        public double elevationAt(double lonDeg, double latDeg) {
            double x = (lonDeg + 180.0) / 360.0 * width - 0.5;
            double y = (90.0 - latDeg) / 180.0 * height - 0.5;
            int x0 = (int) Math.floor(x);
            int y0 = (int) Math.floor(y);
            double tx = x - x0;
            double ty = y - y0;
            int xa = floorMod(x0, width);
            int xb = floorMod(x0 + 1, width);
            int ya = Math.max(0, Math.min(height - 1, y0));
            int yb = Math.max(0, Math.min(height - 1, y0 + 1));
            double v00 = elevation[ya * width + xa];
            double v10 = elevation[ya * width + xb];
            double v01 = elevation[yb * width + xa];
            double v11 = elevation[yb * width + xb];
            return (v00 * (1 - tx) + v10 * tx) * (1 - ty) + (v01 * (1 - tx) + v11 * tx) * ty;
        }
    }

    public static Grid build(V2ReferencePlanet.Layout layout, V2ReferencePlanet.Config cfg) {
        int cw = GRID_WIDTH;
        int ch = GRID_HEIGHT;
        int n = cw * ch;

        double[] cosLat = new double[ch];
        double[] sinLat = new double[ch];
        for (int y = 0; y < ch; y++) {
            double lat = 90.0 - (y + 0.5) / ch * 180.0;
            cosLat[y] = Math.cos(lat * DEG_TO_RAD);
            sinLat[y] = Math.sin(lat * DEG_TO_RAD);
        }
        double[] cosLon = new double[cw];
        double[] sinLon = new double[cw];
        for (int x = 0; x < cw; x++) {
            double lon = ((x + 0.5) / cw * 360.0 - 180.0) * DEG_TO_RAD;
            cosLon[x] = Math.cos(lon);
            sinLon[x] = Math.sin(lon);
        }

        // Cell positions on the unit sphere.
        double[] px = new double[n];
        double[] py = new double[n];
        double[] pz = new double[n];
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int i = y * cw + x;
                px[i] = cosLat[y] * cosLon[x];
                py[i] = cosLat[y] * sinLon[x];
                pz[i] = sinLat[y];
            }
        }

        // ---- 1. Plate Voronoi on the warped position (same warp as the crust stage) ----
        V2ReferencePlanet.Simplex3 nA = new V2ReferencePlanet.Simplex3(cfg.seed() + 11);
        V2ReferencePlanet.Simplex3 nB = new V2ReferencePlanet.Simplex3(cfg.seed() + 12);
        V2ReferencePlanet.Simplex3 nC = new V2ReferencePlanet.Simplex3(cfg.seed() + 13);
        double[][] plateSeeds = layout.plateSeeds();
        double[] plateWeights = layout.plateWeights();
        int plateCount = plateSeeds.length;
        int[] plate = new int[n];
        double[] qx = new double[n];
        double[] qy = new double[n];
        double[] qz = new double[n];
        for (int i = 0; i < n; i++) {
            double wx = px[i] + 0.32 * fbm3(nA, px[i] * 1.6, py[i] * 1.6, pz[i] * 1.6, 4, 2.0, 0.5);
            double wy = py[i] + 0.32 * fbm3(nB, px[i] * 1.6, py[i] * 1.6, pz[i] * 1.6, 4, 2.0, 0.5);
            double wz = pz[i] + 0.32 * fbm3(nC, px[i] * 1.6, py[i] * 1.6, pz[i] * 1.6, 4, 2.0, 0.5);
            double length = Math.sqrt(wx * wx + wy * wy + wz * wz);
            wx /= length;
            wy /= length;
            wz /= length;
            qx[i] = wx;
            qy[i] = wy;
            qz[i] = wz;
            double best = 1e9;
            int bestPlate = 0;
            for (int p = 0; p < plateCount; p++) {
                double[] s = plateSeeds[p];
                double d = (1.0 - (wx * s[0] + wy * s[1] + wz * s[2]))
                        / (plateWeights[p] * plateWeights[p]);
                if (d < best) {
                    best = d;
                    bestPlate = p;
                }
            }
            plate[i] = bestPlate;
        }
        // ---- 2. Boundary cells and their convergence/shear ----
        int[] boundaryOther = new int[n];
        java.util.Arrays.fill(boundaryOther, -1);
        float[] boundaryConvergence = new float[n];
        float[] boundaryShear = new float[n];
        boolean[] isBoundary = new boolean[n];
        double[][] platePoles = layout.platePoles();
        double[] plateOmega = layout.plateOmega();
        int[] neighbours = new int[4];
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int i = y * cw + x;
                int p = plate[i];
                int count = neighbours(i, y, x, cw, ch, neighbours);
                double bestConvergence = 0.0;
                int bestOther = -1;
                float bestShear = 0.0f;
                for (int k = 0; k < count; k++) {
                    int j = neighbours[k];
                    if (plate[j] == p) continue;
                    // Tangent-plane normal at i pointing towards j.
                    double nx = px[j] - px[i];
                    double ny = py[j] - py[i];
                    double nz = pz[j] - pz[i];
                    double dd = nx * px[i] + ny * py[i] + nz * pz[i];
                    nx -= dd * px[i];
                    ny -= dd * py[i];
                    nz -= dd * pz[i];
                    double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (nl == 0.0) continue;
                    nx /= nl;
                    ny /= nl;
                    nz /= nl;
                    double[] va = velocity(platePoles, plateOmega, p, px[i], py[i], pz[i]);
                    double[] vb = velocity(platePoles, plateOmega, plate[j], px[i], py[i], pz[i]);
                    double rx = va[0] - vb[0];
                    double ry = va[1] - vb[1];
                    double rz = va[2] - vb[2];
                    double conv = rx * nx + ry * ny + rz * nz;
                    double sx = rx - conv * nx;
                    double sy = ry - conv * ny;
                    double sz = rz - conv * nz;
                    double shear = Math.sqrt(sx * sx + sy * sy + sz * sz);
                    if (bestOther < 0 || Math.abs(conv) > Math.abs(bestConvergence)) {
                        bestConvergence = conv;
                        bestOther = j;
                        bestShear = (float) shear;
                    }
                }
                if (bestOther >= 0) {
                    isBoundary[i] = true;
                    boundaryOther[i] = bestOther;
                    boundaryConvergence[i] = (float) bestConvergence;
                    boundaryShear[i] = bestShear;
                }
            }
        }

        // ---- 3. Nearest boundary cell within the same plate (4-pass raster propagation) ----
        float[] distance = new float[n];
        java.util.Arrays.fill(distance, Float.POSITIVE_INFINITY);
        int[] source = new int[n];
        java.util.Arrays.fill(source, -1);
        for (int i = 0; i < n; i++) {
            if (isBoundary[i]) {
                source[i] = i;
                distance[i] = 0.0f;
            }
        }
        for (int pass = 0; pass < 4; pass++) {
            if ((pass & 1) == 0) {
                for (int y = 0; y < ch; y++) {
                    for (int x = 0; x < cw; x++) {
                        int i = y * cw + x;
                        relax(i, y * cw + (x - 1 + cw) % cw, plate, source, distance, px, py, pz);
                        if (y > 0) {
                            relax(i, i - cw, plate, source, distance, px, py, pz);
                            relax(i, (y - 1) * cw + (x - 1 + cw) % cw, plate, source, distance, px, py, pz);
                            relax(i, (y - 1) * cw + (x + 1) % cw, plate, source, distance, px, py, pz);
                        }
                    }
                }
            } else {
                for (int y = ch - 1; y >= 0; y--) {
                    for (int x = cw - 1; x >= 0; x--) {
                        int i = y * cw + x;
                        relax(i, y * cw + (x + 1) % cw, plate, source, distance, px, py, pz);
                        if (y < ch - 1) {
                            relax(i, i + cw, plate, source, distance, px, py, pz);
                            relax(i, (y + 1) * cw + (x + 1) % cw, plate, source, distance, px, py, pz);
                            relax(i, (y + 1) * cw + (x - 1 + cw) % cw, plate, source, distance, px, py, pz);
                        }
                    }
                }
            }
        }

        // ---- 4. Tectonic uplift, branch by branch as in the reference ----
        V2ReferencePlanet.Simplex3 nE = new V2ReferencePlanet.Simplex3(cfg.seed() + 15);
        V2ReferencePlanet.Simplex3 nF = new V2ReferencePlanet.Simplex3(cfg.seed() + 16);
        V2ReferencePlanet.Simplex3 nG = new V2ReferencePlanet.Simplex3(cfg.seed() + 17);
        float[] crust = new float[n];
        for (int y = 0; y < ch; y++) {
            double lat = 90.0 - (y + 0.5) / ch * 180.0;
            for (int x = 0; x < cw; x++) {
                double lon = (x + 0.5) / cw * 360.0 - 180.0;
                crust[y * cw + x] = (float) layout.crustAt(lon, lat);
            }
        }

        double mScale = Math.pow(6400.0 / cfg.radius(), 0.4)
                * new double[]{0.85, 1.0, 1.25}[cfg.interior()]
                * (0.75 + 0.25 * cfg.activity());
        float[] uplift = new float[n];
        for (int i = 0; i < n; i++) {
            int b = source[i];
            if (b < 0) continue;
            double d = angularDistance(px[i], py[i], pz[i], px[b], py[b], pz[b]);
            if (d > 14.0) continue;
            double conv = boundaryConvergence[b];
            int o = boundaryOther[b];
            boolean own = crust[b] > 0.5;
            boolean oth = crust[o] > 0.5;
            double u = 0.0;
            if (conv > 0.05) {
                double s = Math.min(1.6, conv / 0.9);
                if (own && oth) {
                    u = s * (4000.0 * bump(d, 0.6, 3.0) + 1500.0 * bump(d, 4.0, 6.0));
                } else if (own) {
                    u = s * (3900.0 * bump(d, 1.6, 2.2) - 600.0 * bump(d, 0.0, 0.6));
                } else if (oth) {
                    u = -s * 3600.0 * bump(d, 0.0, 1.1);
                } else {
                    u = plate[i] > plate[o]
                            ? s * (3700.0 * bump(d, 1.5, 1.0) - 1200.0 * bump(d, 0.0, 0.5))
                            : -s * 3800.0 * bump(d, 0.0, 0.9);
                }
            } else if (conv < -0.05) {
                double s = Math.min(1.6, -conv / 0.9);
                if (own) {
                    u = s * (-1000.0 * bump(d, 0.0, 1.2) + 450.0 * bump(d, 1.8, 1.0));
                } else {
                    u = s * 1900.0 * bump(d, 0.0, 4.5);
                }
            } else {
                u = boundaryShear[b] * 380.0 * bump(d, 0.0, 1.0)
                        * (fbm3(nF, px[i] * 6.0, py[i] * 6.0, pz[i] * 6.0, 2, 2.0, 0.5) > 0 ? 1.0 : -0.6);
            }
            uplift[i] = (float) (u * mScale);
        }

        // ---- 5. Base elevation from crust value (coarse grid) ----
        float[] base = new float[n];
        for (int i = 0; i < n; i++) {
            double c = crust[i];
            double e;
            if (c < 0.3) {
                e = -4500.0 + 700.0 * fbm3(nE, px[i] * 4.0, py[i] * 4.0, pz[i] * 4.0, 3, 2.0, 0.5);
            } else if (c < 0.45) {
                e = -4500.0 + 4340.0 * smooth(0.3, 0.45, c);
            } else if (c < 0.52) {
                e = -160.0 + 200.0 * (c - 0.45) / 0.07;
            } else {
                e = 40.0 + 520.0 * (c - 0.52) / 0.48;
            }
            if (c > 0.5) {
                double land = smooth(0.5, 0.65, c);
                if (cfg.interior() == 1) {
                    e += 1150.0 * land * smooth(0.22, 0.42,
                            fbm3(nG, px[i] * 2.4, py[i] * 2.4, pz[i] * 2.4, 4, 2.0, 0.5));
                    e -= 300.0 * land * smooth(0.25, 0.5,
                            -fbm3(nF, px[i] * 2.8, py[i] * 2.8, pz[i] * 2.8, 3, 2.0, 0.5));
                }
            }
            base[i] = (float) e;
        }

        // ---- 6. Full-resolution synthesis: warp the coarse grid, then add relief ----
        // Reference uses W=cW here (512), so the coarse grid IS the full grid; the warp still
        // bends the sample by one or two cells and breaks up straight blocky edges.
        V2ReferencePlanet.Simplex3 nW1 = new V2ReferencePlanet.Simplex3(cfg.seed() + 41);
        V2ReferencePlanet.Simplex3 nW2 = new V2ReferencePlanet.Simplex3(cfg.seed() + 42);
        V2ReferencePlanet.Simplex3 nR = new V2ReferencePlanet.Simplex3(cfg.seed() + 21);
        V2ReferencePlanet.Simplex3 nS = new V2ReferencePlanet.Simplex3(cfg.seed() + 22);
        V2ReferencePlanet.Simplex3 nT = new V2ReferencePlanet.Simplex3(cfg.seed() + 23);
        double warpAmplitude = 3.2;
        double coastDetail = new double[]{60, 120, 230}[Math.min(2, Math.max(0, cfg.coast()))];
        float[] elev = new float[n];
        for (int y = 0; y < ch; y++) {
            double cl = cosLat[y];
            double sl = sinLat[y];
            for (int x = 0; x < cw; x++) {
                int i = y * cw + x;
                double pxi = cl * cosLon[x];
                double pyi = cl * sinLon[x];
                double pzi = sl;
                double wx = (nW1.noise(pxi * 11, pyi * 11, pzi * 11) * 0.7
                        + nW1.noise(pxi * 29 + 5.1, pyi * 29, pzi * 29) * 0.3) * warpAmplitude
                        + nW1.noise(pxi * 75, pyi * 75 + 1.3, pzi * 75) * 0.9;
                double wy = (nW2.noise(pxi * 11, pyi * 11, pzi * 11) * 0.7
                        + nW2.noise(pxi * 29, pyi * 29 + 3.7, pzi * 29) * 0.3) * warpAmplitude
                        + nW2.noise(pxi * 75 + 2.2, pyi * 75, pzi * 75) * 0.9;
                double sxC = x + wx / Math.max(0.2, cl);
                double syC = y + wy;
                double b = sampleBilinear(base, sxC, syC, cw, ch);
                double u = sampleBilinear(uplift, sxC, syC, cw, ch);
                double e = b;
                double mtn = Math.min(1.0, Math.abs(u) / 1800.0);
                double rug = mtn > 0.0005
                        ? 0.5 + (ridged3(nR, pxi * 7, pyi * 7, pzi * 7, 4) - 0.5) * smooth(0.0, 0.08, mtn)
                        : 0.5;
                e += u * (0.45 + 1.05 * rug);
                double det = fbm3(nS, pxi * 16, pyi * 16, pzi * 16, 3, 2.0, 0.5);
                double near = Math.exp(-Math.abs(e) / 500.0);
                e += det * (b > 0 ? 160.0 + 260.0 * mtn : 260.0)
                        + near * coastDetail * fbm3(nT, pxi * 40, pyi * 40, pzi * 40, 2, 2.0, 0.5);
                elev[i] = (float) e;
            }
        }

        // ---- 6b. Island chains drawn at full resolution ----
        // Small islands survive even though they are smaller than one coarse cell, because they
        // are stamped onto the elevation grid directly, with noise-perturbed outlines.
        V2ReferencePlanet.Simplex3 nI = new V2ReferencePlanet.Simplex3(cfg.seed() + 31);
        double dLat = 180.0 / ch;
        double dLon = 360.0 / cw;
        for (V2ReferencePlanet.Islet islet : layout.islets()) {
            double cy = (90.0 - islet.latitudeDeg()) / dLat;
            double cx = (((islet.longitudeDeg() + 180.0) % 360.0 + 360.0) % 360.0) / dLon;
            int ry = (int) Math.ceil(islet.radiusDeg() * 1.4 / dLat) + 1;
            int rx = (int) Math.ceil(islet.radiusDeg() * 1.4 / dLon
                    / Math.max(0.25, Math.cos(islet.latitudeDeg() * DEG_TO_RAD))) + 1;
            int y0 = Math.max(0, (int) Math.floor(cy - ry));
            int y1 = Math.min(ch - 1, (int) Math.ceil(cy + ry));
            int centerX = (int) Math.floor(cx);
            double[] isletCenter = fromLatLon(islet.latitudeDeg(), islet.longitudeDeg());
            for (int yy = y0; yy <= y1; yy++) {
                for (int xo = -rx; xo <= rx; xo++) {
                    int xx = floorMod(centerX + xo, cw);
                    int i = yy * cw + xx;
                    double la = 90.0 - (yy + 0.5) * dLat;
                    double lo = (xx + 0.5) * dLon - 180.0;
                    double[] cell = fromLatLon(la, lo);
                    double d = angularDistance(cell[0], cell[1], cell[2],
                            isletCenter[0], isletCenter[1], isletCenter[2]);
                    double dn = d / islet.radiusDeg()
                            + 0.35 * fbm3(nI, cell[0] * 60, cell[1] * 60, cell[2] * 60, 3, 2.0, 0.5);
                    if (dn < 1.0) {
                        double add = islet.height() * (1.0 - dn * dn);
                        double target = Math.max(elev[i], -200.0 + add * 1.1);
                        elev[i] = (float) target;
                    }
                }
            }
        }

        // ---- 7. Sea level: area-weighted quantile so the land share matches the target ----
        double sl = seaLevelShift(elev, cw, ch, cosLat, cfg.landTarget());
        for (int i = 0; i < n; i++) elev[i] -= sl;

        // ---- 7b. Hydraulic erosion, then the sea is re-levelled ----
        int drops = Math.min(560_000, (int) (n * 0.17));
        V2ReferenceErosion.erode(elev, cw, ch, drops,
                new V2ReferencePlanet.Mulberry32(cfg.seed() + 99));
        sl = seaLevelShift(elev, cw, ch, cosLat, cfg.landTarget());
        for (int i = 0; i < n; i++) elev[i] -= sl;

        // ---- 8. Land height distribution: percentile remap to a terrestrial profile ----
        remapLandDistribution(elev, cw, ch, cosLat, cfg.interior(), cfg.activity());

        // ---- 8b. Coastal clean-up: speck removal, enclosed seas, then the near-shore shelf ----
        int[] minKeepTable = {9, 4, 1};
        int minKeep = minKeepTable[Math.min(2, Math.max(0, cfg.coast()))];
        V2ReferenceCoastal.removeSpecks(elev, cw, ch, minKeep);
        V2ReferenceCoastal.fillInlandSeas(elev, cw, ch);
        V2ReferenceCoastal.carveCoastalLandforms(elev, cw, ch, cfg.coast(), cfg.seed());
        V2ReferenceCoastal.applyNearShoreShelf(elev, cw, ch);

        // ---- 9. Extreme-height compression, as the reference does at the very end ----
        for (int i = 0; i < n; i++) {
            float e = elev[i];
            if (e > 5500.0f) {
                elev[i] = 5500.0f + (e - 5500.0f) * 0.35f;
            } else if (e < -7000.0f) {
                elev[i] = -7000.0f + (e + 7000.0f) * 0.4f;
            }
        }

        return new Grid(cw, ch, elev);
    }

    /**
     * Reference step: remap land heights by their area rank so lowlands, hills and mountains keep
     * a terrestrial proportion. The table is the reference's, per interior setting.
     *
     * <p>Package-visible so the endless tile pipeline can reuse the exact same remap instead of a
     * second copy.</p>
     */
    static void remapLandDistribution(float[] elev, int cw, int ch, double[] cosLat,
                                              int interior, double activity) {
        double[][][] tables = {
                {{0, 0}, {0.1, 25}, {0.25, 90}, {0.5, 260}, {0.75, 650}, {0.9, 1300},
                        {0.97, 2400}, {0.995, 3800}},
                {{0, 0}, {0.1, 40}, {0.25, 150}, {0.5, 420}, {0.75, 950}, {0.9, 1800},
                        {0.97, 3000}, {0.995, 4500}},
                {{0, 0}, {0.1, 70}, {0.25, 230}, {0.5, 620}, {0.75, 1300}, {0.9, 2300},
                        {0.97, 3600}, {0.995, 5000}}
        };
        double[][] table = tables[Math.min(2, Math.max(0, interior))];
        final int bins = 1400;
        double[] histogram = new double[bins];
        double total = 0.0;
        double top = 0.0;
        for (int y = 0; y < ch; y++) {
            double w = cosLat[y];
            for (int x = 0; x < cw; x++) {
                float e = elev[y * cw + x];
                if (e <= 0) continue;
                int k = Math.min(bins - 1, (int) (e / 10.0));
                histogram[k] += w;
                total += w;
                if (e > top) top = e;
            }
        }
        if (total <= 0) return;

        double[][] points = new double[table.length + 1][2];
        for (int i = 0; i < table.length; i++) {
            points[i][0] = table[i][0];
            points[i][1] = table[i][1];
        }
        points[table.length][0] = 1.0;
        points[table.length][1] = Math.max(top, table[table.length - 1][1] * 1.25);
        double act = Math.max(0.5, Math.min(1.9, activity));
        for (double[] point : points) {
            if (point[0] > 0.5) point[1] *= 1.0 + (act - 1.0) * 0.9 * (point[0] - 0.5) * 2.0;
        }

        double[] map = new double[bins + 1];
        double acc = 0.0;
        for (int k = 0; k <= bins; k++) {
            double p = Math.min(1.0, acc / total);
            int j = 1;
            while (j < points.length - 1 && points[j][0] < p) j++;
            double p0 = points[j - 1][0];
            double v0 = points[j - 1][1];
            double p1 = points[j][0];
            double v1 = points[j][1];
            map[k] = v0 + (v1 - v0) * (p1 > p0 ? (p - p0) / (p1 - p0) : 0.0);
            if (k < bins) acc += histogram[k];
        }

        for (int i = 0; i < elev.length; i++) {
            float e = elev[i];
            if (e <= 0) continue;
            double f = Math.min(bins, e / 10.0);
            int k = Math.min(bins - 1, (int) f);
            double t = f - k;
            elev[i] = (float) Math.max(1.0, map[k] + (map[k + 1] - map[k]) * t);
        }
    }

    private static double seaLevelShift(float[] elev, int cw, int ch, double[] cosLat,
                                        double landTarget) {
        double[] histogram = new double[2400];
        double total = 0.0;
        for (int y = 0; y < ch; y++) {
            double w = cosLat[y];
            total += w * cw;
            int row = y * cw;
            for (int x = 0; x < cw; x++) {
                int k = (int) Math.floor((elev[row + x] + 12000.0) / 10.0);
                k = k < 0 ? 0 : Math.min(2399, k);
                histogram[k] += (float) w;
            }
        }
        double acc = 0.0;
        int k = 2399;
        for (; k >= 0; k--) {
            acc += histogram[k];
            if (acc >= total * landTarget) break;
        }
        return k * 10.0 - 12000.0;
    }

    private static void relax(int i, int j, int[] plate, int[] source, float[] distance,
                              double[] px, double[] py, double[] pz) {
        int s0 = source[j];
        if (s0 < 0 || plate[j] != plate[i]) return;
        double d = 1.0 - (px[i] * px[s0] + py[i] * py[s0] + pz[i] * pz[s0]);
        if (d < distance[i]) {
            distance[i] = (float) d;
            source[i] = s0;
        }
    }

    private static int neighbours(int i, int y, int x, int cw, int ch, int[] out) {
        // Reference neighbour order: right, left (longitude wraps), then up and down when inside
        // the grid. The array is reused across cells, so every slot written must be counted.
        int count = 0;
        out[count++] = y * cw + (x + 1) % cw;
        out[count++] = y * cw + (x - 1 + cw) % cw;
        if (y > 0) out[count++] = i - cw;
        if (y < ch - 1) out[count++] = i + cw;
        return count;
    }

    private static double[] velocity(double[][] poles, double[] omega, int p,
                                     double x, double y, double z) {
        double[] e = poles[p];
        double w = omega[p];
        return new double[]{
                w * (e[1] * z - e[2] * y),
                w * (e[2] * x - e[0] * z),
                w * (e[0] * y - e[1] * x)
        };
    }

    private static double sampleBilinear(float[] field, double sx, double sy, int cw, int ch) {
        if (sy < 0) sy = 0;
        if (sy > ch - 1) sy = ch - 1;
        int x0 = (int) Math.floor(sx);
        int y0 = Math.min(ch - 2, (int) Math.floor(sy));
        double tx = sx - x0;
        double ty = sy - y0;
        int xa = floorMod(x0, cw);
        int xb = (xa + 1) % cw;
        int r0 = y0 * cw;
        int r1 = r0 + cw;
        return (field[r0 + xa] * (1 - tx) + field[r0 + xb] * tx) * (1 - ty)
                + (field[r1 + xa] * (1 - tx) + field[r1 + xb] * tx) * ty;
    }

    private static int floorMod(int value, int modulus) {
        int r = value % modulus;
        return r < 0 ? r + modulus : r;
    }

    private static double angularDistance(double ax, double ay, double az,
                                          double bx, double by, double bz) {
        double dot = ax * bx + ay * by + az * bz;
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
    }

    private static double[] fromLatLon(double latDeg, double lonDeg) {
        double cos = Math.cos(latDeg * DEG_TO_RAD);
        return new double[]{
                cos * Math.cos(lonDeg * DEG_TO_RAD),
                cos * Math.sin(lonDeg * DEG_TO_RAD),
                Math.sin(latDeg * DEG_TO_RAD)
        };
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.max(0.0, Math.min(1.0, (value - low) / (high - low)));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double bump(double distance, double centre, double width) {
        double t = (distance - centre) / width;
        return Math.exp(-t * t);
    }

    private static double fbm3(V2ReferencePlanet.Simplex3 noise, double x, double y, double z,
                               int octaves, double lacunarity, double persistence) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            sum += amplitude * noise.noise(x * frequency, y * frequency, z * frequency);
            norm += amplitude;
            amplitude *= persistence;
            frequency *= lacunarity;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }

    private static double ridged3(V2ReferencePlanet.Simplex3 noise, double x, double y,
                                  double z, int octaves) {
        double amplitude = 1.0;
        double frequency = 1.0;
        double sum = 0.0;
        double norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            double value = 1.0 - Math.abs(noise.noise(x * frequency, y * frequency, z * frequency));
            sum += amplitude * value * value;
            norm += amplitude;
            amplitude *= 0.5;
            frequency *= 2.0;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }
}
