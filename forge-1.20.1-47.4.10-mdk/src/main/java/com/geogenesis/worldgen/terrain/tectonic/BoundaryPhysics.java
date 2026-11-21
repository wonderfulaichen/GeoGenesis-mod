package com.geogenesis.worldgen.terrain.tectonic;

import com.geogenesis.worldgen.terrain.CrustPropertyField;
import com.geogenesis.worldgen.terrain.TectonicField;

/**
 * 阶段三 A：边界成因诊断模型。
 *
 * <p>本类只把生产板块的速度和材料属性转换为可解释的边界语义，
 * 不参与当前高度、水文或火山生产。所有分数均为连续量；离散侧别只用于
 * 报告，侧别不确定时由 {@link Result#polarityConfidence()} 表示。</p>
 */
public final class BoundaryPhysics {

    private static final double POLARITY_LO = 0.03;
    private static final double POLARITY_HI = 0.25;
    private static final double SCORE_EPS = 0.08;

    public enum Side { NONE, A, B }

    public enum Regime {
        INTERIOR,
        DIVERGENT,
        TRANSFORM,
        CONTINENT_COLLISION,
        OCEAN_CONTINENT_SUBDUCTION,
        OCEAN_OCEAN_SUBDUCTION,
        AMBIGUOUS_CONVERGENCE
    }

    /** 两侧边界诊断结果。 */
    public record Result(
            double normalRate,
            double tangentialRate,
            double convergence,
            double divergence,
            double transform,
            double collisionScore,
            double oceanContinentScore,
            double oceanOceanScore,
            double sinkingA,
            double sinkingB,
            Side subductingSide,
            Side overridingSide,
            double polarityConfidence,
            double arcScore,
            double trenchScore,
            Regime regime) {
    }

    private BoundaryPhysics() {
    }

    /** 在查询点使用生产最近/次近板块计算边界成因。 */
    public static Result classifyAt(TectonicField tect, double wx, double wz) {
        if (!tect.sample(wx, wz).onBoundary()) {
            return empty();
        }
        TectonicField.NeighborDebug[] neighbors = tect.neighborsDebug(wx, wz);
        return classify(tect, neighbors[0], neighbors[1]);
    }

    /** 根据一对种子的顺序返回 A→B 的单位法向。 */
    public static double[] normal(TectonicField.NeighborDebug a,
                                  TectonicField.NeighborDebug b) {
        double dx = b.sx() - a.sx();
        double dz = b.sz() - a.sz();
        double length = Math.hypot(dx, dz);
        return length < 1.0e-9 ? new double[]{1.0, 0.0}
                : new double[]{dx / length, dz / length};
    }

    /**
     * 以 C/D/T 字母表示边界运动类型，供三联点报告使用。
     */
    public static char edgeLetter(Result result) {
        if (result.divergence() >= result.convergence()
                && result.divergence() >= result.transform()) {
            return 'D';
        }
        if (result.transform() > result.convergence()
                && result.transform() > result.divergence()) {
            return 'T';
        }
        return result.convergence() > SCORE_EPS ? 'C' : 'T';
    }

    /** 根据生产板块种子对计算边界成因，不读取任何高度结果。 */
    public static Result classify(TectonicField tect,
                                  TectonicField.NeighborDebug a,
                                  TectonicField.NeighborDebug b) {
        TectonicField.PlateDebug pa = tect.plateDebug(a.cx(), a.cz());
        TectonicField.PlateDebug pb = tect.plateDebug(b.cx(), b.cz());
        CrustPropertyField properties = new CrustPropertyField(tect.seed(),
                com.geogenesis.worldgen.terrain.TerrainParams.defaults());
        CrustPropertyField.Sample ma = properties.sample(a.sx(), a.sz());
        CrustPropertyField.Sample mb = properties.sample(b.sx(), b.sz());
        double nx = b.sx() - a.sx();
        double nz = b.sz() - a.sz();
        double length = Math.hypot(nx, nz);
        if (length < 1.0e-9) {
            return empty();
        }
        nx /= length;
        nz /= length;
        double magSum = Math.hypot(pa.vx(), pa.vz()) + Math.hypot(pb.vx(), pb.vz());
        double vrx = pa.vx() - pb.vx();
        double vrz = pa.vz() - pb.vz();
        double normal = magSum < 1.0e-9 ? 0.0 : (vrx * nx + vrz * nz) / magSum;
        double tangent = magSum < 1.0e-9 ? 0.0 : Math.abs(vrx * nz - vrz * nx) / magSum;
        double convergence = smoothPositive(normal);
        double divergence = smoothPositive(-normal);
        double transform = smoothPositive(tangent - Math.abs(normal));
        double sinkA = sinkingScore(ma);
        double sinkB = sinkingScore(mb);
        double oceanA = 1.0 - ma.continental01();
        double oceanB = 1.0 - mb.continental01();
        double collision = convergence * ma.continental01() * mb.continental01();
        double oceanCont = convergence * (oceanA * mb.continental01()
                + ma.continental01() * oceanB);
        double oceanOcean = convergence * oceanA * oceanB;
        Side side = subductingSide(oceanCont, oceanOcean, sinkA, sinkB,
                ma.continental01(), mb.continental01());
        double confidence = polarityConfidence(oceanCont, oceanOcean,
                sinkA, sinkB, ma.continental01(), mb.continental01());
        Side overriding = opposite(side);
        Regime regime = regime(convergence, divergence, transform, collision,
                oceanCont, oceanOcean, confidence);
        double arc = (oceanCont + oceanOcean) * confidence;
        double trench = (oceanCont + oceanOcean) * (0.35 + 0.65 * confidence);
        return new Result(normal, tangent, convergence, divergence, transform,
                collision, oceanCont, oceanOcean, sinkA, sinkB, side, overriding,
                confidence, arc, trench, regime);
    }

    private static Side subductingSide(double oc, double oo, double sinkA, double sinkB,
                                       double contA, double contB) {
        if (oc > oo && oc > SCORE_EPS) {
            double delta = contA - contB;
            if (Math.abs(delta) < POLARITY_LO) return Side.NONE;
            return delta < 0.0 ? Side.A : Side.B;
        }
        if (oo > SCORE_EPS) {
            double delta = sinkA - sinkB;
            if (Math.abs(delta) < POLARITY_LO) return Side.NONE;
            return delta > 0.0 ? Side.A : Side.B;
        }
        return Side.NONE;
    }

    private static double polarityConfidence(double oc, double oo,
                                             double sinkA, double sinkB,
                                             double contA, double contB) {
        if (oc >= oo && oc > SCORE_EPS) {
            return clamp01(oc);
        }
        if (oo <= SCORE_EPS) return 0.0;
        double materialContrast = smoothstep(POLARITY_LO, POLARITY_HI,
                Math.abs(sinkA - sinkB));
        return clamp01(oo * materialContrast);
    }

    private static Regime regime(double convergence, double divergence, double transform,
                                 double collision, double oceanCont, double oceanOcean,
                                 double confidence) {
        if (divergence >= convergence && divergence >= transform && divergence > SCORE_EPS) {
            return Regime.DIVERGENT;
        }
        if (transform > convergence && transform > divergence && transform > SCORE_EPS) {
            return Regime.TRANSFORM;
        }
        if (collision > oceanCont && collision > oceanOcean && collision > SCORE_EPS) {
            return Regime.CONTINENT_COLLISION;
        }
        if (oceanCont >= oceanOcean && oceanCont > SCORE_EPS && confidence > 0.0) {
            return Regime.OCEAN_CONTINENT_SUBDUCTION;
        }
        if (oceanOcean > SCORE_EPS && confidence > 0.0) {
            return Regime.OCEAN_OCEAN_SUBDUCTION;
        }
        return convergence > SCORE_EPS ? Regime.AMBIGUOUS_CONVERGENCE : Regime.INTERIOR;
    }

    private static double sinkingScore(CrustPropertyField.Sample material) {
        double buoyancy = material.thickness() * (0.95 - material.density());
        return clamp01(0.45 * material.age01()
                + 0.30 * material.density()
                + 0.15 * material.thickness()
                + 0.10 * (1.0 - clamp01(buoyancy)));
    }

    private static double smoothPositive(double value) {
        return value * smoothstep(-SCORE_EPS, SCORE_EPS, value);
    }

    private static double smoothstep(double lo, double hi, double value) {
        double t = (value - lo) / Math.max(1.0e-9, hi - lo);
        t = t < 0.0 ? 0.0 : (t > 1.0 ? 1.0 : t);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : (value > 1.0 ? 1.0 : value);
    }

    private static Side opposite(Side side) {
        return side == Side.A ? Side.B : side == Side.B ? Side.A : Side.NONE;
    }

    private static Result empty() {
        return new Result(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                0.0, 0.0, Side.NONE, Side.NONE, 0.0, 0.0, 0.0,
                Regime.INTERIOR);
    }
}
