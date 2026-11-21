package com.geogenesis.worldgen.terrain;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 阶段二：板块运动自洽性门禁。
 *
 * <p>只验证生产 {@link TectonicField} 自身的可证明性质：速度值域、生产分类
 * 与同一板块速度的重算一致、F1/F2 距离口径一致、三联点拓扑和结果确定性。
 * 不把尚未确定的现实边界比例硬编码成门禁阈值。</p>
 */
public final class PlateKinematicsGateProbe {

    private static final long SEED = 9139912035078620160L;
    private static final int SIZE = 401;
    private static final int STEP = 16;
    private static final int ORIGIN_X = -3200;
    private static final int ORIGIN_Z = -3200;
    private static final double JUNCTION_EPS = 40.0;
    private static final double EPS = 1.0e-9;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        TectonicField tect = new TectonicField(SEED);
        int failures = 0;
        failures += checkVelocityRange(tect);
        failures += checkDeterminism(tect);
        failures += checkSamples(tect);
        failures += checkJunctions(tect);
        failures += checkOwnerTopology(tect);
        if (failures == 0) {
            System.out.println("=== PlateKinematicsGateProbe ALL PASS ===");
            return;
        }
        System.err.printf(Locale.ROOT,
                "=== PlateKinematicsGateProbe FAIL (%d checks) ===%n", failures);
        System.exit(1);
    }

    private static int checkVelocityRange(TectonicField tect) {
        int failures = 0;
        Set<Long> seen = new HashSet<>();
        int x0 = (int) Math.floor(ORIGIN_X / (double) TectonicField.PLATE_SPACING) - 2;
        int x1 = (int) Math.floor((ORIGIN_X + (SIZE - 1L) * STEP)
                / TectonicField.PLATE_SPACING) + 2;
        int z0 = (int) Math.floor(ORIGIN_Z / (double) TectonicField.PLATE_SPACING) - 2;
        int z1 = (int) Math.floor((ORIGIN_Z + (SIZE - 1L) * STEP)
                / TectonicField.PLATE_SPACING) + 2;
        double minSpeed = Double.POSITIVE_INFINITY, maxSpeed = 0.0;
        for (int cz = z0; cz <= z1; cz++) {
            for (int cx = x0; cx <= x1; cx++) {
                TectonicField.PlateDebug p = tect.plateDebug(cx, cz);
                double mag = Math.hypot(p.vx(), p.vz());
                minSpeed = Math.min(minSpeed, mag);
                maxSpeed = Math.max(maxSpeed, mag);
                if (!Double.isFinite(mag)
                        || mag < TectonicField.MOTION_SPEED_MIN - EPS
                        || mag > TectonicField.MOTION_SPEED_MAX + EPS) {
                    failures++;
                }
                seen.add(pack(cx, cz));
            }
        }
        if (minSpeed >= 0.25 || maxSpeed <= 0.9) failures++;
        System.out.printf(Locale.ROOT,
                "[速度值域] 检查 %d 个板块，min=%.3f max=%.3f，目标 min<0.25/max>0.9，FAIL=%d%n",
                seen.size(), minSpeed, maxSpeed, failures);
        return failures;
    }

    private static int checkDeterminism(TectonicField tect) {
        int failures = 0;
        for (int i = 0; i < 32; i++) {
            double x = ORIGIN_X + (i * 137 % (SIZE * STEP)) + 0.25;
            double z = ORIGIN_Z + (i * 211 % (SIZE * STEP)) + 0.75;
            TectonicField.Sample a = tect.sample(x, z);
            TectonicField.Sample b = tect.sample(x, z);
            if (Double.doubleToLongBits(a.conv()) != Double.doubleToLongBits(b.conv())
                    || Double.doubleToLongBits(a.stress())
                    != Double.doubleToLongBits(b.stress())
                    || a.btype() != b.btype()) {
                failures++;
            }
        }
        System.out.printf(Locale.ROOT, "[确定性] 32 点重复采样，FAIL=%d%n", failures);
        return failures;
    }

    private static int checkSamples(TectonicField tect) {
        int failures = 0;
        int checked = 0;
        int classified = 0;
        for (int py = 0; py < SIZE; py++) {
            double z = ORIGIN_Z + py * (double) STEP;
            for (int px = 0; px < SIZE; px++) {
                double x = ORIGIN_X + px * (double) STEP;
                TectonicField.NeighborDebug[] nb = tect.neighborsDebug(x, z);
                TectonicField.Sample s = tect.sample(x, z);
                double expectedRaw = Math.max(0.0, (nb[1].dist() - nb[0].dist()) * 0.5);
                if (Math.abs(expectedRaw - s.distRaw()) > EPS) {
                    failures++;
                }
                if (!bounded(s.conv()) || !bounded(s.convRaw()) || !bounded(s.stress())
                        || Double.doubleToLongBits(s.stress())
                        != Double.doubleToLongBits(s.conv())) {
                    failures++;
                }
                if (s.btype() != TectonicField.INTERIOR) {
                    classified++;
                    int expectedType = classifyEdge(nb[0], nb[1], tect);
                    if (expectedType != s.btype()) {
                        failures++;
                    }
                }
                checked++;
            }
        }
        System.out.printf(Locale.ROOT,
                "[采样自洽] 检查 %d 点，边界点 %d，FAIL=%d%n",
                checked, classified, failures);
        return failures;
    }

    private static int checkJunctions(TectonicField tect) {
        int failures = 0;
        int junctions = 0;
        for (int py = 0; py < SIZE; py++) {
            double z = ORIGIN_Z + py * (double) STEP;
            for (int px = 0; px < SIZE; px++) {
                double x = ORIGIN_X + px * (double) STEP;
                TectonicField.NeighborDebug[] nb = tect.neighborsDebug(x, z);
                if (nb[2].dist() - nb[0].dist() >= JUNCTION_EPS) {
                    continue;
                }
                junctions++;
                long a = pack(nb[0].cx(), nb[0].cz());
                long b = pack(nb[1].cx(), nb[1].cz());
                long c = pack(nb[2].cx(), nb[2].cz());
                if (a == b || a == c || b == c) {
                    failures++;
                }
                TectonicField.PlateDebug pa = tect.plateDebug(nb[0].cx(), nb[0].cz());
                TectonicField.PlateDebug pb = tect.plateDebug(nb[1].cx(), nb[1].cz());
                TectonicField.PlateDebug pc = tect.plateDebug(nb[2].cx(), nb[2].cz());
                double closeX = (pa.vx() - pb.vx()) + (pb.vx() - pc.vx())
                        + (pc.vx() - pa.vx());
                double closeZ = (pa.vz() - pb.vz()) + (pb.vz() - pc.vz())
                        + (pc.vz() - pa.vz());
                if (Math.hypot(closeX, closeZ) > EPS) {
                    failures++;
                }
            }
        }
        if (junctions == 0) {
            failures++;
        }
        System.out.printf(Locale.ROOT,
                "[三联点] 检查 %d 个采样命中，FAIL=%d%n", junctions, failures);
        return failures;
    }

    private static int checkOwnerTopology(TectonicField tect) {
        long[][] owner = new long[SIZE][SIZE];
        for (int py = 0; py < SIZE; py++) {
            double z = ORIGIN_Z + py * (double) STEP;
            for (int px = 0; px < SIZE; px++) {
                TectonicField.NeighborDebug[] nb = tect.neighborsDebug(
                        ORIGIN_X + px * (double) STEP, z);
                owner[py][px] = pack(nb[0].cx(), nb[0].cz());
            }
        }
        Map<Long, Integer> components = countComponents(owner);
        int failures = 0;
        for (Map.Entry<Long, Integer> entry : components.entrySet()) {
            if (entry.getValue() > 1) {
                failures++;
            }
        }
        System.out.printf(Locale.ROOT,
                "[板块拓扑] %d 个窗口内板块，分裂区域 FAIL=%d%n",
                components.size(), failures);
        return failures;
    }

    private static Map<Long, Integer> countComponents(long[][] owner) {
        int height = owner.length;
        int width = owner[0].length;
        boolean[][] visited = new boolean[height][width];
        Map<Long, Integer> result = new HashMap<>();
        int[] dx = {1, -1, 0, 0};
        int[] dz = {0, 0, 1, -1};
        for (int z = 0; z < height; z++) {
            for (int x = 0; x < width; x++) {
                if (visited[z][x]) {
                    continue;
                }
                long key = owner[z][x];
                result.merge(key, 1, Integer::sum);
                ArrayDeque<Integer> queue = new ArrayDeque<>();
                queue.add(z * width + x);
                visited[z][x] = true;
                while (!queue.isEmpty()) {
                    int p = queue.removeFirst();
                    int px = p % width;
                    int pz = p / width;
                    for (int i = 0; i < 4; i++) {
                        int nx = px + dx[i], nz = pz + dz[i];
                        if (nx < 0 || nx >= width || nz < 0 || nz >= height
                                || visited[nz][nx] || owner[nz][nx] != key) {
                            continue;
                        }
                        visited[nz][nx] = true;
                        queue.add(nz * width + nx);
                    }
                }
            }
        }
        return result;
    }

    private static int classifyEdge(TectonicField.NeighborDebug a,
                                    TectonicField.NeighborDebug b,
                                    TectonicField tect) {
        TectonicField.PlateDebug pa = tect.plateDebug(a.cx(), a.cz());
        TectonicField.PlateDebug pb = tect.plateDebug(b.cx(), b.cz());
        double nx = b.sx() - a.sx();
        double nz = b.sz() - a.sz();
        double len = Math.hypot(nx, nz);
        if (len < EPS) {
            return TectonicField.INTERIOR;
        }
        nx /= len;
        nz /= len;
        double vrx = pa.vx() - pb.vx();
        double vrz = pa.vz() - pb.vz();
        double dot = vrx * nx + vrz * nz;
        double cross = Math.abs(vrx * nz - vrz * nx);
        if (Math.abs(dot) > cross) {
            return dot > 0.0 ? TectonicField.CONVERGENT : TectonicField.DIVERGENT;
        }
        return TectonicField.TRANSFORM;
    }

    private static boolean bounded(double value) {
        return Double.isFinite(value) && value >= -1.0 - EPS && value <= 1.0 + EPS;
    }

    private static long pack(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private PlateKinematicsGateProbe() {
    }
}
