package com.geogenesis.worldgen.terrain.morph;

/**
 * V2 站点级类型布局（2026-12-05，阶段 4b）。
 *
 * <p>⚠ <b>2026-12-06 起默认关闭</b>（仍可用 {@code -Dgeogenesis.v2SiteTypes=true} 打开）：
 * 同窗 A/B 证明「按站点硬换条目」会让带缘形成整片同类型省份，省界读作分离感。
 * 现行默认链路是 {@link MorphLandField#setTypeBias} 的<b>配方质量偏置</b>
 * （继承旧版 biasByTrend 的平滑衔接），见 {@code PARAMETERS-V2.md} §5.9。
 * 本类保留作对照实验，勿再当生产口径引用。</p>
 *
 * <h2>用户口径</h2>
 * <p>「地形类型生成位置要跟大陆轮廓 / 山带走向 / 海岸分布走，不是随机叠加」；
 * 「山地跟造山带、高原跟碰撞、裂谷压低山地」；
 * 但<b>不许</b>再沿构造包络逐点重分配权重（那会在包络等值线处出现生硬分界线，
 * 且多配方 raw 混糊 —— 2026-12-04 已被用户否决两次）。</p>
 *
 * <h2>做法：在「稳定站点」上做一次决定</h2>
 * <ul>
 *   <li>每个 Voronoi 站点（Morph 的格，约 1200wu）在<b>建 tile 时</b>选一次最终条目，
 *       格内所有点共用 ⇒ 类型切换只发生在格边界，走原生 ±120 权重带（与旧产出同机制）；</li>
 *   <li>站点的随机数用<b>票槽下标</b>（{@code (slot+0.5)/45}，与条目无关的均匀量），
 *       不引入任何新噪声、不依赖查询窗口或遍历顺序；</li>
 *   <li>构造强度取「站点固定邻域」口径（{@link V2BaseProvider#siteLayout}）：
 *       构造带真实半宽只有 760 格，比格窄得多，只按格心判会让带从格角穿过而不触发；
 *       邻域取 {@link #SITE_REACH_FRACTION}×区域尺度，保证窄带被连续格链覆盖。</li>
 * </ul>
 *
 * <h2>决策（连续强度 → 概率，无阈值硬切换）</h2>
 * <pre>
 *   造山：山地份额 0.60×o，高原 0.12×o
 *   碰撞：高原份额 0.45×k，山地 0.30×k ×(1−0.55k)   ← 碰撞带以高原为主
 *   裂谷：份额整体 ×(1−0.85r)；残余台地/山地按 r 压回平地/低丘（谷底）
 *   板内：抽到山地的站点一半改丘陵族（"没有造山就没有大山"）；带内不降
 * </pre>
 * <p>份额只决定「这个站点抽到哪种配方」，不逐点改权重 ⇒ 不会糊、不会切线。</p>
 *
 * <h2>裂谷用拉张距离</h2>
 * <p>布局里的 rift 包络由 {@code distDiv}（到最近离散边界的距离）给出，
 * 见 {@code V2InfiniteUpliftField.siteLayoutOf} —— 此前裂谷与造山共用汇聚距离，
 * 离散边界旁根本不成带。</p>
 */
final class V2SiteTypeSelector implements MorphLandField.SiteEntryFn {
    /** 站点固定邻域半径 ÷ 区域尺度（1200wu ⇒ 336wu ≈ 672 格）。 */
    static final double SITE_REACH_FRACTION = 0.28;
    /** 造山带站点抽到山地的份额。 */
    static final double MOUNTAIN_SHARE_OROGEN = 0.60;
    /** 碰撞带站点抽到山地的份额（基础值，再被碰撞抑制项压低）。 */
    static final double MOUNTAIN_SHARE_COLLISION = 0.30;
    /** 造山带站点抽到高原的份额。 */
    static final double PLATEAU_SHARE_OROGEN = 0.12;
    /** 碰撞带站点抽到高原的份额（「高原跟碰撞」的主项）。 */
    static final double PLATEAU_SHARE_COLLISION = 0.45;
    /** 碰撞越强，山地份额让位给高原越多（0.55 ⇒ 碰撞核心山地份额 ×0.45）。 */
    static final double COLLISION_MOUNTAIN_SUPPRESS = 0.55;
    /** 裂谷把残余台地/山地压回谷底的份额（最强时 85%）。 */
    static final double RIFT_PULLBACK = 0.85;
    /** 板内抽到山地的站点改丘陵族的比例。 */
    static final double INTERIOR_DAMP = 0.50;
    /**
     * ★ 2026-12-06（用户第二次圈图）：带内低地站点改丘陵族的份额。
     *
     * <p>问题：平原/草原配方几乎无起伏（h≈0.03），而带内增益把山地放大 2.4 倍 ⇒
     * 带内出现「一整片玻璃板低地」紧贴「山脊面」，读作类型分离感。
     * 带内低地改成丘陵族后，低地自带起伏、与山地过渡自然；保留 (1-份额) 的平原
     * 提供谷地变化；裂谷核心除外（谷底就该平）。</p>
     */
    static final double BELT_LOWLAND_TO_HILLS = 0.85;

    /**
     * ★ 丘陵过渡带的邻域倍数：低地→丘陵的判定用 {@code 2×} 站点邻域。
     *
     * <p>原因：站点级类型的邻域（0.28×区域尺度）只覆盖「格心离带较近」的格；
     * 紧贴带边缘、格心在邻域外的低地格仍会保持纯平原 ⇒ 出现「山脊面/玻璃板」
     * 直接相邻的分离感。2× 邻域（≈0.56×区域尺度）把这一圈也纳入丘陵过渡带。</p>
     */
    static final double LOWLAND_HALO_FACTOR = 2.0;

    /** 丘陵族条目（含丘陵的复合条目）：板内压山与裂谷斜坡用。 */
    private static final int[] HILLS_FAMILY = {3, 4, 7, 8, 10, 11, 12, 13, 14};
    /** 谷底族条目（平地/草原及其复合）：裂谷谷底用。 */
    private static final int[] RIFT_FLOOR_FAMILY = {0, 1, 5, 6, 9};

    private final V2BaseProvider provider;
    private final double siteReachBlocks;

    V2SiteTypeSelector(V2BaseProvider provider, double siteReachBlocks) {
        if (provider == null) throw new IllegalArgumentException("provider is required");
        if (!(siteReachBlocks > 0.0) || !Double.isFinite(siteReachBlocks)) {
            throw new IllegalArgumentException("site reach must be finite and > 0");
        }
        this.provider = provider;
        this.siteReachBlocks = siteReachBlocks;
    }

    @Override
    public int entryOf(int cellX, int cellZ, double worldX, double worldZ, int slot, int baseEntry) {
        BaseTerrainProvider.Layout belt = provider.siteLayout(worldX, worldZ, siteReachBlocks);
        double orogen = belt.orogen();
        double collision = belt.collision();
        double rift = belt.rift();
        // 完全板内且本来就是低地：直接沿用（保持旧分布，别动已认可的部分）。
        if (!isHighland(baseEntry) && orogen <= 0.0 && collision <= 0.0 && rift <= 0.0) {
            return baseEntry;
        }
        double u = (slot + 0.5) / MorphCatalog.SLOT_COUNT;   // 与条目无关的均匀 [0,1)
        double riftKeep = 1.0 - RIFT_PULLBACK * rift;
        // ★ 中等强度带抬升：份额按 sqrt(强度)，否则带边缘（o≈0.3~0.5）只有零星山地，
        //   整条带看起来仍是「随机类型 + 局部山」。sqrt 不改变核心值（1→1）。
        double orogenSqrt = Math.sqrt(orogen);
        double collisionSqrt = Math.sqrt(collision);
        double mountainShare = (MOUNTAIN_SHARE_OROGEN * orogenSqrt
                + MOUNTAIN_SHARE_COLLISION * collisionSqrt)
                * (1.0 - COLLISION_MOUNTAIN_SUPPRESS * collisionSqrt) * riftKeep;
        double plateauShare = (PLATEAU_SHARE_OROGEN * orogenSqrt
                + PLATEAU_SHARE_COLLISION * collisionSqrt) * riftKeep;
        if (u < mountainShare) return MorphCatalog.IDX_MOUNTAIN;
        if (u < mountainShare + plateauShare) return MorphCatalog.IDX_PLATEAU;
        if (!isHighland(baseEntry)) {
            // ★ 带内/带缘低地 → 丘陵族：避免「玻璃板平原」与山脊直接相邻（类型分离感）。
            //   判定用 2× 邻域（丘陵过渡带），裂谷核心保留平地（谷底本来就该平）。
            BaseTerrainProvider.Layout halo =
                    provider.siteLayout(worldX, worldZ, siteReachBlocks * LOWLAND_HALO_FACTOR);
            double haloBelt = Math.max(Math.sqrt(halo.orogen()), Math.sqrt(halo.collision()))
                    * (1.0 - halo.rift());
            if (u < mountainShare + plateauShare + BELT_LOWLAND_TO_HILLS * haloBelt) {
                return HILLS_FAMILY[pick(cellX, cellZ, HILLS_FAMILY.length)];
            }
            return baseEntry;
        }
        double rest = 1.0 - mountainShare - plateauShare;
        // 裂谷：残余台地/山地压回谷底。
        if (rest > 0.0 && u < mountainShare + plateauShare + RIFT_PULLBACK * rift * rest) {
            return RIFT_FLOOR_FAMILY[pick(cellX, cellZ, RIFT_FLOOR_FAMILY.length)];
        }
        // 板内压山：越远离构造带，越把「抽到山地」改成丘陵族；带内不降（sqrt 同口径）。
        double beltStrength = Math.max(orogenSqrt, collisionSqrt);
        if (rest > 0.0 && baseEntry == MorphCatalog.IDX_MOUNTAIN
                && u < mountainShare + plateauShare + rest * INTERIOR_DAMP * (1.0 - beltStrength)) {
            return HILLS_FAMILY[pick(cellX, cellZ, HILLS_FAMILY.length)];
        }
        return baseEntry;
    }

    private static boolean isHighland(int entry) {
        return entry == MorphCatalog.IDX_MOUNTAIN
                || entry == MorphCatalog.IDX_PLATEAU
                || entry == MorphCatalog.IDX_BADLANDS;
    }

    /** 站点自身决定的族内选择（纯函数：同站点永远同一结果）。 */
    private static int pick(int cellX, int cellZ, int count) {
        int h = cellX * 0x9E3779B1 ^ cellZ * 0x85EBCA77;
        h ^= h >>> 13;
        h *= 0xC2B2AE3D;
        h ^= h >>> 16;
        return (h & 0x7FFFFFFF) % count;
    }
}