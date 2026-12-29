package com.geogenesis.worldgen.terrain;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.geogenesis.config.GeoGenesisConfig;
import com.geogenesis.diagnostics.ProbePaths;
import com.geogenesis.worldgen.GeoGenesisWorldData;
import com.geogenesis.worldgen.terrain.morph.MorphTerrainSampler;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** P1 production Cell path; no candidate/Gallery classes and no Minecraft world writes. */
public final class P1CellRenderProbe {
    private static final long SEED = 9139912035078620160L;
    private static final int SIZE = 1401;
    /**
     * ★ 阶段五重立基准（2026-11-16，构造趋势层；schema135）。
     *
     * <p>历史值：51c2626d…（初版 distDiv-age，已否决）；d87b8629…（schema130，
     * 均衡式 eBase）；10f50a68…（schema131，平台律+构造带）；c273a3bc…（schema132，
     * 主动陆缘削减）；671ecd94…（schema133，核链初版小岛网，用户否决）；
     * e0f5e4db…（schema134）。</p>
     *
     * <p>⚠ 本次同时补记<b>两笔欠账</b>：
     * ① FBM 融合（壳值 + 1.6×FBM 塑形，用户裁定「参考 FBM 机制」）当时未重立 P1；
     * ② 阶段五构造趋势（会聚 0.17e 宽带隆起 + 票槽偏置）。
     * 两者都已并入本基准。关趋势（-Dgeogenesis.tectonicTrend=false）产出为
     * 47fe6869…/61bd91f9…，即「仅有 FBM 融合、无趋势」的中间态。</p>
     *
     * <p>★ 阶段六修正重立（2026-11-17，schema137）并入三笔：
     * ① FBM 融合补账（shapedShell 恢复 amp 1.6 + 第 5 次全域锚 {-3.327,…,2.342}）；
     * ② 火山归位类型层覆盖族（VolcanoRecipe：R=120wu / amp=0.24e / 火口 / 裙摆 /
     *    冲沟——用户目检定稿），修掉初版 {@code edifice()} 双重缩放（57 格被压成 12 格）；
     * ③ 陆上门控接线（ContinentField 原始 c &gt; 0.004 = 全可见线；缺位时 ~90% 锥顶
     *    被海岸混合带淹没）。关火山（-Dgeogenesis.tectonicFeatures=false）逐位复现
     *    schema136 中间态 4a1c19ed…/0f04e118…（landCells 585430；实测已验证——
     *    与阶段五差两笔：第 5 次锚重标 + FBM amp 1.6，不属火山开关的回退范围）。</p>
     *
     * <p>★ 阶段六修正二重立（2026-11-17，schema138；用户"像从地面挤出来，
     * 真实火山是堆积起来的"）：① 堆积基底 apron（3.4R/0.24·amp/轮廓±18%）；
     * ② 火山类型平滑过渡（VOLCANO 进 typeWeights 加权竞争 + 归一化）。
     * 137 基准留档 d7ead4d1…/63b4e7a7…（landCells 585441）；本次 landCells 585461
     * （+20：堆积扇把近岸格抬过水面）。关火山仍应复现 4a1c19ed…/0f04e118…。</p>
     *
     * <p>★ 阶段六修正三重立（2026-11-17，schema139）：海山/洋中脊归位到洋底几何层
     * （特征增量并入 crustProfile 的 deep 锚）。全图 SHA 变，<b>陆侧 SHA 与 138
     * 逐位一致</b>（585461 / 5dd95cec…）——证明归位只动海洋、陆侧零扰动。
     * 138 基准留档 1f28553a…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 A+C1 重立（2026-11-17，schema140）：洋中脊体形构造化（幅度
     * 0.18→0.05，脊带落差交给年龄律）+ 沉积平滑（丘陵振幅随 age 衰减）。
     * 全图 SHA 变，陆侧 SHA 仍与 139 逐位一致（585461 / 5dd95cec…）。
     * 139 基准留档 5032f9a5…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 B 重立（2026-11-17，schema141）：脊轴蜿蜒（共享 RidgeWander ±90wu，
     * 脊带+裂谷同偏移）+ 轴向高度分段（1100wu/−40%~+40%）。
     * 全图 SHA 变，陆侧 SHA 仍与 140 逐位一致（585461 / 5dd95cec…）。
     * 140 基准留档 f91c4f39…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 B 修正（2026-11-17，schema142）：脊轴隆起 0.05→0.09e、σ 320→200
     * （「山脊都没一点痕迹」）。全图 SHA 变，陆侧仍与 141 逐位一致。
     * 141 基准留档 8b1a42ba…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 B 二次修正（2026-11-17，schema143）：剖面图工具 + 自动选点证实
     * 洋中脊全在大陆坡斜坡上；脊轴幅度 0.09→0.15e + 峰值感知自适应压缩。
     * 全图 SHA 变，陆侧仍与 142 逐位一致。142 基准留档 fca9d346…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 B 最终落地（2026-11-17，schema144）：RidgeProfile 两段式剖面
     * （U 形地堑 half 80wu/深 0.13e + 脊肩 @300wu/0.19e + 翼部至 800wu）+
     * 删 CrustField 独立裂谷 + 删无符号距离位置偏移（会消失/裂双谷）+
     * 类型判定改用 ridgeEnvelope（地堑也算脊带成员）。
     * 全图 SHA 变，陆侧仍与 143 逐位一致。143 基准留档 dddf3171…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 B 三次修正（2026-11-17，schema145）：脊带尺度重标定
     * （420wu 半宽，匹配板块格子 2000wu）+ constitution 真值修复
     * （smoothPos 返回应力值而非 0~1）+ 地堑壁 C0 连续。
     * 全图 SHA 变，陆侧仍与 144 逐位一致。144 基准留档 dd2f20fa…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 C 重立（2026-11-17，schema146）：洋中脊<b>地质方向纠正</b>——
     * 地堑 0.13→0.045e（谷深/总起伏 0.68→0.33，真实 MAR 0.2~0.4）、
     * 脊带全宽 840→400wu、深海丘陵波长 45→900wu、离散门槛 0.12→0.30。
     * 全图 SHA 变，陆侧仍与 145 逐位一致。145 基准留档 41bd1cd5…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 D（2026-11-17，schema147）：脊抬升的浅水钳制 Math.min →
     * smoothMin（C¹ 软限）——修「点状虚线折痕」（钳制等值线两侧坡度突变，
     * hillshade 下成点链；违反弧光项注释已写明的铁律）。
     * 全图 SHA 变，陆侧仍与 146 逐位一致。146 基准留档 61e04488…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 E（2026-11-18，schema148）：水下细节噪声 PerlinRidge→Perlin
     * （折叠算子折痕 = 用户圈的「成对点状虚线」，覆盖洋中脊翼部）。
     * 全图 SHA 变，陆侧仍与 147 逐位一致。147 基准留档 bdaae378…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 F 重立（2026-11-18，schema149）：脊剖面翼部断层阶地 +
     * 轴向串珠调制（450wu ±30%）+ fabric 0.28 + 水下细节 Perlin 化（合并 148）。
     * 全图 SHA 变，陆侧仍与 148 逐位一致。148 基准留档 5bc1ea9a…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 G 重立（2026-11-18，schema150）：脊体 100wu 断块纹理
     * （Simplex ±3 格 × profile 包络）——消除「光滑带夹在粗糙海床中间」的
     * 人工观感。全图 SHA 变，陆侧仍与 149 逐位一致。
     * 149 基准留档 9a27f1f8…/5dd95cec…。</p>
     *
     * <p>★ 阶段七 H2 重立（2026-11-18，schema152）：轴向串珠波长 458→230wu
     * 幅度 ±45% + 地堑深度沿轴分段 valleyScale∈[0.55,1]（谷深缓变不断消失）
     * + 脊体断块纹理（100wu Simplex ±3 格）。全图 SHA 变，陆侧仍与 150 逐位
     * 一致。150 基准留档 041a0d5d…/5dd95cec…。</p>
     *
     * <p>★ 第 6 次锚重立（2026-11-19，schema155）：ContinentField 深海哨兵回退
     * 修复（倒置护城河悬崖 + 假岛）+ 锚第 6 次重标（陆占比 0.3227→0.3374）。
     * 全图 SHA 变；陆侧 SHA 变（岸线随 A3 重锚，landCells 585461→611280）。
     * 154 基准留档 2dd0cecd…/5dd95cec…。</p>
     *
     * <p>★ 选项二重立（2026-11-19，schema156）：TectonicField 新增边界汇聚度 conv
     * （成对相对速度连续混合），海洋侧门控换装（CrustField κ/divProx/海沟、
     * OceanFeatures 脊资格、marginFactor、oceanProfile）——种子偶极子伪大陆
     * 根源消失。全图 SHA 变；<b>陆侧 SHA 与 155 逐位一致</b>（bbf2517d…/
     * landCells 611280 不变）——证明换装纯海洋侧。155 基准留档 a35a31bf…。</p>
     *
     * <p>★ 轴带窗重立（2026-11-19，schema157）：用户裁定 L1 仍不像地质板块，
     * 剖面① 实证 age≈0 年轻带宽 1500wu（应为窄脊轴）+ 老壳被截断锯齿。
     * divProx 加 exp(−(distRaw/150)²) 轴带窗——剖面复测：窄轴 + 对称坡 +
     * 老壳平原体量恢复。全图 SHA 变；陆侧 SHA 仍 155 逐位一致。156 留档
     * 94f94fc3…。</p>
     *
     * <p>★ κ 贴边窗重立（2026-11-19，schema158）：用户给出 ProcGen 博客
     * （WorldGen 系列，让世界运转 Part1）作范式参照——高度图 = 边界<b>局部</b>
     * 更新（汇聚→山脉/海沟+岛弧链、离散→脊），边界之间的洋底保持均匀深色。
     * 旧 κ 无窗 ⇒ conv 的 700wu 衰减让每条汇聚边界拖 700~1000wu 平顶浅台，
     * 洋底成马赛克。κ 加 exp(−(distRaw/250)²) 贴边窗（KAPPA_ARC_WU）⇒
     * 洋底均匀深色 + 窄特征带（脊线/海沟线/弧台），与博客高度图同构。
     * 全图 SHA 变；陆侧 SHA 仍 155 逐位一致。157 留档 f0f6aaf1…。</p>
     */
    /**
     * ★ 第 8 次锚重立（2026-12-25，legacy-320 移除）：P1 改用新世界默认 {@code v2-512}
     * HeightProfile，旧 legacy-320 基准（0584ed82… / 42899fb8…）随分支删除，不再保留。
     * 同轮把火山陆门控对齐 V2 landWeight（VOLCANO_MIN_LAND 0.004→0.06，移除了
     * 沉水的假火山 `(3700,150)`）；本锚只证当前唯一生产链（V2）的 Cell 高度产出。
     */
    /**
     * ★ 第 9 次锚重立（2026-12-29，schema 251）：格点缓存键去碰撞（ContinentField /
     * V2ContinentLobeFields / V2ArcIslandFields / V2HotspotIslandFields / V2HotspotChainField）——
     * 旧键异或哈希非单射（(-a,b) 与 (a,-b) 同 key），缓存命中返回镜像格内容，地形随采样顺序
     * 与预热漂移。键改一一打包后 B/P 产出整体变化：landCells 621353→709027。
     * 250 基准留档 0ad9bb05…/5bf33113…。
     */
    private static final String EXPECTED =
            "14c013cb3704fdf2177173c58d1415b335750df939f0e62f52b7f9f7a5e6d763";

    /**
     * ★ 第 6 次锚重立（2026-11-19，schema155）：修 ContinentField 深海哨兵回退 bug
     * （-2.0 回退沿 s=-2.0 等值线的 ~1.0 shell 硬悬崖 + 假岛）+ 锚第 6 次重标
     * （A1=-0.292/A2=-0.183 目标分位拟合、A3=-0.098 陆占比校准 0.3374）。
     * 全图 SHA 变；陆侧 SHA 变（A3 移动 ⇒ 岸线重锚；landCells 585461→611280，
     * 陆占比 0.3227→0.3374 回到目标 0.339）。分位守护归 ContinentAnchorProbe。
     * 154 基准留档 2dd0cecd…/5dd95cec…（landCells 585461）。
     */
    /**
     * ★ 岛链重立（2026-11-19，schema159）：CrustField 洋底基准改均匀平板+岛链
     * （κ 抬升目标从陆架锚改为海面以上+链噪声）、装配器去向上钳位（岛链穿过
     * 剖面出露）、OceanFeatures 离散特征翻转成裂谷槽。landCells 611280→611397
     * （+117 = 新岛）。158 基准留档 5727dc5e…/bbf2517d…。</p>
     *
     * <p>★ 裂谷带统计修正重立（2026-11-19）：OceanFeatures 裂谷翻转后旧符号
     * 守卫 if(profile&gt;0) 把整段裂谷跳过（ridgeCells=0）——守卫改带成员判定
     * （d&lt;FOOT）、of.ridge 改幅值语义。全图 SHA ae7019d2→a8add98c（裂谷带
     * 计入剖面）；陆侧 SHA 85591538…/landCells 611397 不变。</p>
     */
    /**
     * ★ 平坦洋底重立（2026-11-19，schema160）：海侧三段剖面退役——改"平坦深海
     * 锚 + 世界距离海岸坡"（ProcGen 博客范式：final = 板块平均高度 + 边界修改
     * （按世界距离衰减）+ 噪声；参考图海洋是均匀深蓝、无宽浅海陆架）。
     * 旧三段剖面按 edge 单位取宽 ⇒ 陡处压成 5wu/31 格悬崖 + 平地拉成宽浅台
     * = 用户两轮圈出的"陆地与海洋的边被切掉/泡水"。landCells 611397→621353
     * （岸坡收窄 ⇒ 原浅海平台变陆地/深水）。159 留档 a8add98c…/85591538…。
     */
    private static final String EXPECTED_LAND = "1b7ac7256636a2a61579fb5b02f725f40138ff5b8373cef7f22b10747878a917";

    public static void main(String[] args) throws Exception {
        // ★ 2026-12-03 安全加固：输出目录**不再读外部参数**，固定为仓库内 build/p1-gate。
        //   根因：外部参数一旦流向文件写入路径，静态分析必然判为 path-traversal 污点——
        //   即使中间过了一道 ProbePaths 校验，污点链依然成立。
        //   本探针在门禁里跑，输出目录本来就是固定的，因此直接写死最稳。
        //   （曾用 args[1] + ProbePaths 校验，仍被扫描器报 high。）
        File out = ProbePaths.outputDir("build/p1-gate");
        try (CommentedFileConfig cfg = CommentedFileConfig.of(Path.of(args[0]), TomlFormat.instance())) {
            cfg.load();
            require(GeoGenesisConfig.SPEC.isCorrect(cfg), "frozen config invalid");
            GeoGenesisConfig.SPEC.setConfig(cfg);
            TerrainParams p = GeoGenesisConfig.INSTANCE.buildParams();
            requireFrozenProducingParams(p, cfg);
            System.out.println("frozenParams=" + p);
            CellGenerator gen = new CellGenerator(p, HeightProfile.v2(), true);
            GeoGenesisTerrain terrain = new GeoGenesisTerrain(gen);
            terrain.seed(SEED);
            require(terrain.usesMorphBase(), "morphBase must be on (P1 asset is the morph path)");
            require(!terrain.riversEnabled(), "riverEnabled must be false (P1 asset excludes hydrology)");
            render(terrain, p, out);
            checkChunks(terrain, gen, p, out);
            checkWorldMarkers();
            // 非正典种子/坐标的有限性自检（与 EXPECTED 无关，只证明纯函数不崩）。
            CellGenerator other = new CellGenerator(p, HeightProfile.v2(), true);
            other.seed(12345L);
            require(Double.isFinite(other.sample(0.5, 0.5).height), "noncanonical sampling");
            CellGenerator third = new CellGenerator(p, HeightProfile.v2(), true);
            third.seed(12345L);
            require(Double.isFinite(third.sample(10.5, -11.5).height), "noncanonical Cell");
            System.out.println("P1 CELL PASS: HS=2, no external erosion/hydrology, markers roundtrip");
        }
    }

    /**
     * 冻结「驱动产出」的输入，不满足就报**前置条件错误**，而不是误报 "height drift"。
     *
     * <h3>为什么必须显式断言</h3>
     * <p>{@link #EXPECTED} 是在**一组具体参数**下产生的固定资产
     * （见 {@code audit/GeoGenesis-R0-0-baseline-20261105.md} §P1 固定资产）。
     * 若只断言 {@code HS==2}，而用户在 {@code run/config} 里调过
     * {@code continentScale} / {@code peakHeightFraction} 等，探针会跑出另一个 SHA
     * 并报 "P1 height drift from verified P0" —— 让人误判成**地形算法漂移**。
     * 实测踩过：{@code continentScale} 4000→2400、{@code peakHeightFraction} 0.92→0.6
     * 时 SHA 变成 {@code 78ab19a6…}，而算法本身没变。</p>
     *
     * <p>参数集合来自 R0-0 冻结配置（{@code input-p1-frozen.toml}，SHA
     * {@code cc5d985f…}）中**实际影响高度产出**的项；纯诊断/装饰类键不在内。</p>
     */
    private static void requireFrozenProducingParams(TerrainParams p, CommentedFileConfig cfg) {
        // ---- 地形形态与量纲 ----
        require(p.horizontalScale() == 2.0,
                "frozen input: horizontalScale must be 2.0 (got " + p.horizontalScale() + ")");
        require(p.continentScale() == 4000.0,
                "frozen input: continentScale must be 4000.0 (got " + p.continentScale() + ")");
        require(p.continentFbmPersistence() == 0.6,
                "frozen input: continentFbmPersistence must be 0.6 (got "
                        + p.continentFbmPersistence() + ")");
        require(p.continentBias() == 0.31,
                "frozen input: continentBias must be 0.31 (got " + p.continentBias() + ")");
        require(p.peakHeightFraction() == 0.92,
                "frozen input: peakHeightFraction must be 0.92 (got "
                        + p.peakHeightFraction() + ")");
        require(p.snowLine() == 0.7,
                "frozen input: snowLine must be 0.7 (got " + p.snowLine() + ")");
        require(p.verticalScale() == 1.0,
                "frozen input: verticalScale must be 1.0 (got " + p.verticalScale() + ")");
        require(p.seaLevel() == 63 && p.minY() == -64 && p.maxY() == 320,
                "frozen input: TerrainParams sea/min/max defaults must be 63/-64/320 (got "
                        + p.seaLevel() + "/" + p.minY() + "/" + p.maxY() + ")");

        // ---- 过程开关：P1 资产明确排除侵蚀与水文 ----
        // 侵蚀在 generateChunkBody 里是**无条件**执行的（不受 riverEnabled 控制），
        // 只有 erosionEnabled=false 时 delta 才恒 0；否则 checkChunks 的
        // `c.height == reference.height` 必然失败。
        require(tomlBool(cfg, "erosionEnabled") == Boolean.FALSE,
                "frozen input: erosionEnabled must be false (P1 asset excludes particle erosion)");
        require(tomlBool(cfg, "riverEnabled") == Boolean.FALSE,
                "frozen input: riverEnabled must be false (P1 asset excludes hydrology)");
    }

    /**
     * 读 TOML 里的布尔开关；缺失返回 {@code null}（由调用方判负）。
     *
     * <p>用 Forge 规范的 {@link com.electronwill.nightconfig.core.Config#getOrElse} 按
     * <b>扁平路径</b>取，而不是自己遍历嵌套 map —— NightConfig 的
     * {@code valueMap()} 上层是节名字符串、下层是节内 Config，且子节（如
     * {@code [..Erosion]}）的键并不落在父节 map 里，手写遍历容易漏。</p>
     */
    private static Boolean tomlBool(CommentedFileConfig cfg, String key) {
        Object raw = findLeaf(cfg, key);
        return raw instanceof Boolean b ? b : null;
    }

    private static Object findLeaf(com.electronwill.nightconfig.core.Config cfg, String key) {
        // 深度优先：先看本层直接键，再递归子节；同时容忍扁平路径键 "a.b.c"。
        for (var e : cfg.valueMap().entrySet()) {
            if (key.equals(e.getKey())) return e.getValue();
            if (e.getValue() instanceof com.electronwill.nightconfig.core.Config sub) {
                Object v = findLeaf(sub, key);
                if (v != null) return v;
            }
        }
        for (var e : cfg.entrySet()) {
            String path = e.getKey();
            if (path != null && (path.equals(key) || path.endsWith("." + key))) return e.getValue();
        }
        return null;
    }

    private static void render(GeoGenesisTerrain terrain, TerrainParams p, File out) throws Exception {
        File file = ProbePaths.outputFile(out, "p1-cell-heights.f64be");
        // ★ 桥接 S2（2026-11-13）：陆侧逐位不变的双断言——全图 SHA（海侧变更后=新基准）
        //   与 陆侧 SHA（e>0 的单元，开关切换前后必须逐位一致）。
        MessageDigest landDigest = MessageDigest.getInstance("SHA-256");
        byte[] biomeGrid = new byte[SIZE * SIZE];
        long landCells = 0;
        try (DataOutputStream s = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file.toPath())))) {
            for (int j = 0; j < SIZE; j++) {
                for (int i = 0; i < SIZE; i++) {
                    double x = -3642.5 + i * 5.0, z = -3365.5 + j * 5.0;
                    Cell c = terrain.sampleCellCoarse(x * p.horizontalScale(), z * p.horizontalScale());
                    require(Double.isFinite(c.height), "nonfinite height");
                    require(c.eClimate == c.e && c.typeWeights.length == TerrainClass.COUNT, "Cell metadata");
                    require(c.terrainType.isOcean() == (c.e < 0), "sea classification");
                    double sum = 0;
                    for (double w : c.typeWeights) { require(w >= 0 && Double.isFinite(w), "weight"); sum += w; }
                    require(Math.abs(sum - 1) < 1e-6, "weight sum");
                    s.writeDouble(c.height);
                    biomeGrid[j * SIZE + i] = (byte) c.biomeType.ordinal();
                    if (c.e > 0) {
                        landCells++;
                        landDigest.update(java.nio.ByteBuffer.allocate(8).putDouble(c.height).array());
                    }
                }
                if (j % 200 == 0) System.out.println("P1 row=" + j);
            }
        }
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath())));
        System.out.println("productionCellSha=" + sha);
        String landSha = HexFormat.of().formatHex(landDigest.digest());
        Files.write(ProbePaths.outputFile(out, "p1-biome-ordinals.bin").toPath(), biomeGrid);
        System.out.println("landCells=" + landCells + " landCellSha=" + landSha);
        if (!EXPECTED.isEmpty()) {
            require(sha.equals(EXPECTED), "P1 height drift from verified V2 baseline");
        }
        if (!EXPECTED_LAND.isEmpty()) {
            require(landSha.equals(EXPECTED_LAND), "P1 LAND-side drift from verified V2 baseline");
        }
    }

    private static void checkChunks(GeoGenesisTerrain terrain, CellGenerator gen, TerrainParams p, File out) throws Exception {
        MessageDigest metadata = MessageDigest.getInstance("SHA-256");
        MorphTerrainSampler reference = new MorphTerrainSampler(SEED, p, HeightProfile.v2());
        int count = 0;
        float maxSlope = 0;
        for (int[] pos : new int[][]{{0, 0}, {-401, -233}, {207, 286}, {420, 33}}) {
            Cell[] cells = terrain.getChunkCells(pos[0], pos[1]);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                double bx = pos[0] * 16 + x, bz = pos[1] * 16 + z;
                double wx = bx / p.horizontalScale(), wz = bz / p.horizontalScale();
                Cell c = cells[x * 16 + z];
                require(c.height == reference.height(wx, wz), "complete chunk height drift");
                require(c.height == terrain.sampleHeightNonBlocking(bx, bz), "B nonblocking height drift");
                require(gen.terrainE(wx, wz) == c.e && c.eClimate == c.e, "terrainE/eClimate drift");
                require(gen.erosionDeltaE(wx, wz) == 0 && gen.erodedHeight(wx, wz) == c.height, "external delta");
                require(c.riverType == 0 && !c.isLake && !c.lakeMask, "hydrology leaked");
                require(Float.isFinite(c.gradient) && c.gradient >= 0, "gradient");
                maxSlope = Math.max(maxSlope, c.gradient);
                java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(256);
                for (double v : new double[]{c.height, c.e, c.eClimate, c.eLand, c.continent,
                        c.temperature, c.humidity, c.precipitation, c.snowLineE, c.rockTilt, c.oasisNoise}) b.putDouble(v);
                b.putFloat(c.gradient);
                for (int v : new int[]{c.terrainType.ordinal(), c.variantTerrain.ordinal(), c.biomeType.ordinal(),
                        c.rockLayer, c.rockTypeId, c.rockSeqPacked, c.isSnow ? 1 : 0}) b.putInt(v);
                metadata.update(b.array());
                for (double w : c.typeWeights) metadata.update(java.nio.ByteBuffer.allocate(8).putDouble(w).array());
                count++;
            }
        }
        require(maxSlope > 0, "missing slope");
        String hash = HexFormat.of().formatHex(metadata.digest());
        Files.writeString(ProbePaths.outputFile(out, "cell-metadata.sha256").toPath(), hash + "\n");
        System.out.println("completeChunkCells=" + count + " bitDifferent=0 maxSlope=" + maxSlope);
        System.out.println("cellMetadataSha=" + hash);
    }

    private static void checkWorldMarkers() {
        GeoGenesisWorldData fresh = new GeoGenesisWorldData();
        fresh.initializeAlgorithm(true);
        require(fresh.usesMorphBase(), "new world not morph");
        GeoGenesisWorldData reopened = GeoGenesisWorldData.load(fresh.save(new net.minecraft.nbt.CompoundTag()));
        reopened.initializeAlgorithm(false);
        require(reopened.usesMorphBase(), "new world reopen switched algorithm");
        GeoGenesisWorldData legacy = GeoGenesisWorldData.load(new net.minecraft.nbt.CompoundTag());
        legacy.initializeAlgorithm(true);
        require(!legacy.usesMorphBase(), "unmarked save upgraded");
        GeoGenesisWorldData oldNoData = new GeoGenesisWorldData();
        oldNoData.initializeAlgorithm(false);
        require(!oldNoData.usesMorphBase(), "existing world without saved data upgraded");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
