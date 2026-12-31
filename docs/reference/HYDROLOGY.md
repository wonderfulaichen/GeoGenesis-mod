# 水文系统 —— 历史基线 / 待重核（2026-10-09 重建，2026-11-22 效力降级）

> ⚠ **效力声明（2026-11-22；数值口径 2026-12-13 更新）**：本文成文于 2026-10 月，当时
> `CACHE_SCHEMA_VERSION` 为 106~108（2026-11-22 为 176；**现值以代码常量为准，2026-12-26 已到 238**）。
> 期间地形统一基底重构（`56a2970`/`d6a7706`）与水文多轮推进，本文的**具体数值/基准图/SHA 多为历史快照**。
> 以下仍可采信：**§〇 用户口径**（用户裁定，不随代码过期）、§二"生产唯一链"的
> 方向性结论、§三铁律。**其余数值一律以当前代码 + 现跑探针为准**：
> 生产链看 `forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/hydrology/model/`，
> 开关默认值看 `GeoGenesisConfig.java` / `ModelHydrologyProvider.java`，
> 现行门禁红项看 `runWorldgenGate`。原文保留作历史基线，引用前必须重核。
>
> **本文件替代根目录原有 12 份水文文档**（已归档至 `_archive/hydrology/`）。
> 归档原因：那些文档彼此矛盾、多数已过时，继续放在根目录会误导接手者 —— 本项目已因此连续出错多轮。
>
> **怎么读**：§〇 用户口径（最高优先级）→ §二 生产唯一链 → §三 铁律 → §四 正典规格 → §〇b* 最近三轮实施记录 → §七 接手须知。
> **逐日实验记录**（2026-10-17 ~ 10-25 的候选链、被取代方案、失败关卡）已移出正文，只在本文件保留「编号 + 一句话结论」，全文见 [`_archive/hydrology/HYDROLOGY-history-20261028.md`](../../_archive/hydrology/HYDROLOGY-history-20261028.md)。
> 那些段落大多以「未迁生产 / 未验收 / 失败 / 已撤回」收尾，**不要把过程当现状**。

## 〇、⛔ 用户口径（最高优先级，2026-10-09 用户第三次重申）

> **这三条推翻了我此前多次的错误表述。任何人（含 AI）动手前必须先读本节，
> 不得再用旧说法。**

### ① 参照图是 **model 链**跑的，不是 legacy

`canonical-1791351869529`（用户多次引用的那张"目标图"）的 `metrics.txt` 实测：

```
river model = D8 (streamSamples=600000)      ← model 链（HydrologyPipeline, RiverModel.D8）
radius 700 => 1401x1401
sea=452778 lake=71340 (3.63%) channel=25503
```

**⚠ 我此前反复说"参照图是 legacy 出的"、"legacy 的湖是对的" —— 都是错的。**
用户的判定是：**legacy 的湖泊也不完全对**。

### ② 河流必须做成 **确定性骨架**，宽度等细节**后续解决**

- **目标形态 = 骨架**（确定性、与窗口无关）
- **宽度/深度等细节是后续议题**，不要因为"宽度不对"就否定骨架方向
- **理由（用户的硬需求）**：只有确定性骨架才能**无限世界生成**

⇒ 判据首选「骨架是否正确/连续/位置对」，**不要**先纠结宽度。

### ③ **model 链是 legacy 链的升级版**

- 不是"两条平行的可选方案"，而是 **model 取代 legacy** 的关系
- 因此：**legacy 的既有优点（如跨区机制）必须被 model 继承**，而不是丢掉
- 我此前"先回退到 legacy"的做法方向错了

### ④ 单位书写规则（2026-12-24 用户要求）

方案、文档、讨论中任何精度/步长/窗口/半径数字都必须明确单位：**`MC block`（方块格）、`wu`、
水文网格格** 不得只写「2格」。水文现行口径示例（以代码常量为准）：
`STEP = 2 blocks`（默认 `horizontalScale = 2 blocks/wu` ⇒ 水文格距 = 1 wu）、
`REGION = 512 blocks`、`HALO = 96 blocks`、`RADIUS = REGION/2 + HALO = 352 blocks`。

### ⇒ 由此推出的正确工作方向

1. **让 model 链进游戏并能跑**（`hydrologyModelPipelineEnabled=true`），
   而不是停在"legacy 是默认"的现状
2. **把 model 链的骨架改成与窗口无关的确定性生成**
   （参考 DW 的**共享锚点**：本区汇点 = 邻区源点，同公式 ⇒ 逐位相同）
3. 宽度/深度在骨架正确之后再处理

---

## 〇b、★ 系统总账：模组里到底有几套河流/湖泊（2026-10-09 盘点；2026-10-28 按代码复核更新）

> **背景**：用户要求「我要确定现在模组里面有多少套河流与湖泊。不然老是被你搞乱。」
> 本节 = 逐条核实 `src/main` 生产调用关系后的权威盘点。**以后任何讨论先读本节。**
>
> ⚠ **2026-10-28 更新**：本节 2026-10-09 的原稿写「两条链由开关二选一、当前游戏跑 legacy」，**那与代码相反**。legacy 链已于 2026-10-20 整体删除（git 留档）：
> `HydrologyChunkEngine.usesModelPipeline()` 恒 `return true`；完整结果接口 `calculate()` 与
> 地形合成的高度快照接口 `calculateColumns()` 共用 model provider 列判定。TOML 残留的
> `hydrologyModelPipelineEnabled` 键**已无代码读取**，改它没有任何效果（详见 §二）。
> 下面的 legacy 表仅作考古，不表示仍在生产。

### 生产实现只有 1 套：model（原始高度快照与公开重采样共用列计算）

```
GeoGenesisTerrain.getChunkCells()   ← 游戏/生产预览
  └─ 侵蚀前 height 快照 → HydrologyChunkEngine.calculateColumns()
       └─ ModelHydrologyProvider.columnsForHeights() → 同一列判定

HydrologyChunkEngine.calculate()   ← 公开完整结果接口，保留独立 originalCells
  └─ 原始重采样 → ModelHydrologyProvider.columnsFor() → 同一列判定
```

两入口共用 `columnsForBody`，不是两条水文链。快照只在原始坐标表达式等价的 `hs>0.01` 时复用；特殊 hs 保留原重采样回落。

### 链 A：legacy（❌ 已于 2026-10-20 删除，下表仅考古）

| 组件 | 文件 | 状态 |
| --- | --- | --- |
| 河网 + 湖 | `riverline/RiverLineNetwork`（\~5000 行） | ❌ 已删除 |
| 河道骨架来源 | `flow/TerrainFlowSim`（块分辨率流体模拟） | ❌ 已删除 |
| 汇流累积 | `flowaccum/FlowField`（D8 + 降水加权） | ❌ 已删除 |
| 落块 | `HydrologyBlockCarver.carveChunk` | ❌ 已删除 |
| 门面 | `HydrologyExperimentEngine` | ❌ 已删除 |

### 链 B：model（唯一生产实现）

| 组件 | 文件 | 状态 |
| --- | --- | --- |
| 窗口管线 | `model/HydrologyPipeline` | ✅ 在用 |
| 区域适配 | `model/ModelHydrologyProvider`（region 缓存 + columnsFor） | ✅ 在用 |
| 河网 | `model/RiverNetwork`（D8，默认）/ `ContinuousRiverNetwork` | ✅ 在用（`-Dgeogenesis.modelRiverModel` 切换） |
| 湖 | `model/EquilibriumWater` + `LakeWaterBalance` | ✅ 在用 |
| 中心线 | `model/RiverCenterlines` | ✅ 在用 |

### 死代码（无生产调用点，勿再接回）

| 组件 | 说明 |
| --- | --- |
| `model/WaterField` | **零调用点**。闭式水位场接线三版全部实测失败后回退，注释明写"勿重走"。类保留只作历史 |
| `hydrology/sim/` 包 | **main 里不存在**（早期 sim 原型已删）。`infinite-hydrology-rebuild.plan.md` 规划的 `HydroTile*` 新核心**从未落地**，只有 `_archive` 探针残留 |
| `riverline/MidpointDisplacement.generate()` | 死方法；但 `Node`/`ElevationSampler` 是生产类型，**类不能删**（AGENTS.md 既有警告） |

### 结论（一句话）

**生产实际只有 1 套**：model 链（无分支）。legacy 已删除；
model 链内部有 D8/CONTINUOUS 两个模型变体；`WaterField` 是死代码；**不存在第二套**。

### 当前开关一览（生产语义）

| 开关 | 默认 | 作用 |
| --- | --- | --- |
| `hydrologyModelPipelineEnabled`（config） | — | ⚠ **已无代码读取**，改它无效果（legacy 已删） |
| `geogenesis.modelRiverModel`（-D） | d8 | model 链内部 D8 / CONTINUOUS |
| `geogenesis.boundaryPorts`（-D） | true | 跨区端口/typed 接力/双 pass；`false` 退回旧行为 |
| `geogenesis.riverCrossSection`（-D） | **true**（2026-10-28 起） | 按河宽定深；`false` 退回旧断面 A/B |
| `geogenesis.riverBankHeight`（-D） | false | 坡度岸水高差候选（下移河面 0—1 格） |
| `geogenesis.modelRegion/modelHalo/modelStep`（-D） | 512/96/2 | model 窗口参数（诊断用；`STEP=2 blocks=1 wu`） |
| `geogenesis.riverThresholdFrac`（-D） | 0 | model 成河阈值面积比（0=关） |
| `geogenesis.sourceSpacing`（-D） | 24 | model 中心线源头间距裁剪（0=关） |
| `geogenesis.inlandResolved` | **true**（代码默认） | model 链内陆窗口可信判据（`e952901` 起默认开） |
| `hydro.viaProvider`（-D，探针） | false | 正典图走生产 provider（出图必开，§三） |
| `geogenesis.wetlandPools`（-D） | **true**（2026-12-27 起） | 湿地丘-洼与积水坑（`false` 为基线关闭臂：无洼深/无坑） |

---

> **以下为已归档的逐日记录**（2026-10-17 ~ 2026-10-25）。每行保留原编号与一句话结论，全文见 `_archive/hydrology/HYDROLOGY-history-20261028.md`（同名 §编号）。
> 这些段落里**绝大多数**以「未迁生产 / 未验收 / 失败 / 已撤回」收尾，个别标注「已落地 / 已修」的其结论已并入 §二 等正文。**一律不作为当前生产事实引用**；引用前先确认结论是否已被后续段落推翻。

- **§〇c** · 2026-10-17 实验 —— 世界盆体净流接进 HIER 骨架分支；WorldDrainage / WorldBasinRouting / WorldBasinFlow 不是第三条链，非分层分支未迁移 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇c
- **§〇d** · G48 —— DemandFlow 显式队列展开唯一前驱树，区分 EXACT / AT_LEAST / UNKNOWN；工作集仍 32768，不提升流量预算 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇d
- **§〇e** · G49 —— 共享整数鞍点：不可变 Outlet 裁决替代布尔单口；严格平局与分离鞍点仍 UNKNOWN → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇e
- **§〇f** · G50 —— 仅 model 普通计划水面用源水，legacy 与瀑布段不动；schema93 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇f
- **§〇g** · G51 归因 —— 18 个地下新增水格来自 SpringFeature + FlowingFluid.spread，7 个地表水来自 StructureTemplate → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇g
- **§〇h** · G52 —— 新增 WorldLakeSurface 做逐块湖面；大图随后暴露异盆争同列冲突，未收口 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇h
- **§〇i** · G53/G54 —— 旧「18 条可见河绕岸」表述撤回；盆内廊道实测抬水 15 次 → 0 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇i
- **§〇j** · G54/G55 —— 生产大图 TRUE_FAILURE（620827 像素 / 31.63%）；修 storage tree 后 schema97 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇j
- **§〇k** · G56 —— 门禁 12 探针 11 绿 1 红；整数拓扑原型只到 build 评估 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇k
- **§〇l** · G57 —— 统一图候选拒绝迁入生产：227 处双后继、6149 个起点入环 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇l
- **§〇m** · 局部流实验 —— LocalFlow* 系列证明有限寿命输运可行，未接生产 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇m
- **§〇n** · G42 —— 世界有限出生事件接线，诊断推进 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇n
- **§〇o** · 接口交接 —— 块证书与粗格谓词层级不同，containment 对空集也返回 true，生产接口缺口未闭合 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇o
- **§〇p** · 已落地 —— legacy 线移除第一阶段：骨架成为唯一生产河网线；结论已并入 §二 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇p
- **§〇q** · 已修 —— 跨区接缝边界带四侧不对称已修 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇q
- **§〇r** · 未修 —— JOIN 自汇：绕回自己被记成汇流 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇r
- **§〇s** · 已实现 —— M2 接力起点容错，本样例未触发 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇s
- **§〇t** · 否证 —— 「精度太高」假设逐项核对后不成立，未据此改参数 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇t
- **§〇u** · 归因 —— 15.5% 的「汇流」其实是绕回自己 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇u
- **§〇v** · 否决 —— 单点删自汇反而变差 ⇒ 默认关闭 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇v
- **§〇w** · 未修 —— 找回机制但修不动，如实记录 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇w
- **§〇x** · 否证 —— 洼地出口三个假设全部被否证 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇x
- **§〇y** · 口径审计 —— 生产图口径与边界补覆盖回归的隔离归因 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇y
- **§〇z** · 口径修正 —— 出图同参与放水口径修正，建立完整 A/B 基准 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇z
- **§〇aa** · 被拒 —— 边框显式交接候选被完整端口审计拒绝 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇aa
- **§〇ab** · 停止的候选 —— 边框/溢流一体候选按计划触发停止条件 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ab
- **§〇ac** · 停止的候选 —— 边界接力第二轮隔离修复；跨窗溢流仍未覆盖 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ac
- **§〇ad** · 失败关卡 —— 条件 D8 四区独立发现关卡实测失败，不迁生产（本轮投入最大的一段） → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ad
- **§〇ae** · 检查点 —— 本地未完成检查点提交（用户批注13） → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ae
- **§〇af** · 隔离组件 —— 带历史 JOIN 的反向候选范围：半径 2 反查覆盖已验，仍不能证明清单完整 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇af
- **§〇ag** · 隔离组件 —— 上下文前缀与 typed 早退校验：前缀可回放但不足以发布几何 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ag
- **§〇ah** · 反例 —— 最终 shape 也依赖较晚入流，前缀回放不能单独作为可发布几何 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ah
- **§〇ai** · 隔离试验 —— 参考机制回查与普通端口候选覆盖 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ai
- **§〇aj** · 取证 —— 前缀存在性与真实生产路径钉点对照 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇aj
- **§〇ak** · 收敛 —— 按用户要求收敛回现有 D8，核对生产输入与短段图 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ak
- **§〇al** · 隔离修复 —— 排除守卫误杀、修正同层边界过拒 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇al
- **§〇am** · 隔离剪枝 —— 用户允许舍弃极短河与不通水支系（覆盖此前「不删河」限制） → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇am
- **§〇an** · 仅诊断 —— 两处 incoming 单次求解捕获与真实湿前缀核验 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇an
- **§〇ao** · 隔离候选 —— halo 源组件统一准入；用户选定「一致舍弃」，未验收 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ao

### 〇ap、用户裁定南部长直为地形路线；保存隔离候选检查点（2026-10-24）

用户明确说明：**南部长直不需要解决，之前已测试物理路线，同样如此，是地形导致的河流路线，不是bug。** 此结论覆盖〇am—〇ao中将该外观作为待改善或未验收现象的措辞；历史图与观察保留，但不再据此安排修复、调弯曲度或改变地形。该物理路线对照为用户既有验证，本轮未重新运行。

本次按用户“先提交”保存当前隔离halo一致舍弃候选、949对照源码、独立测试与关键验证摘要；不迁生产、不升缓存、不推送。已有其他研究/发现探针/旧交接改动保留，不混入本次候选提交。大图、批量raw、class、运行缓存仍保留本地，不整目录强制入库。

下一步只围绕保留河系的正确性：先补足其余25条受pin撤销影响的河线湿列/真实JOIN保护，区分合理局部重采样与实际断流；再核验保留端口的接收、共同后继与湖海终点。随后补多seed/负大坐标/下游先查/缓存淘汰/并发取消重试，关卡通过后才迁生产、升缓存、跑门禁与Forge验收。原shape逐字比较的失败证据保留，不把它自动视为断流，也不为凑逐字一致而保留失效交接pin。南部长直不在后续修复清单。

### 〇aq、用户再次确认全周期、连续终点与简单性（2026-10-24，后续验收硬条件）

用户认可〇ap后续顺序，并再次强调：**水文全周期；河流结束必须入湖/入海，不能非正常结束；河流骨架从头到尾连续不中断；不能过度复杂化。**

执行口径：

1. 每条保留河系沿真实有向后继核验源头、支流JOIN、跨区接力直到湖/海；JOIN、BOUNDARY_EXIT、临时ACCEPTED、pending=0和本地有向过滤PASS都不单独充当完整终点证书。UNRESOLVED、EXHAUSTED或DOMAIN_PENDING不能当闭盆、干涸或合法终止。
2. 入湖是河段合法终点，不等于水文生命周期全部完成。复核既有湖泊来水、蓄水/蒸发、水量平衡和达到既定条件后的溢口出流，继续核验出湖河直到下一湖/海。真实无溢出的终端湖可以是合法终点，不能为了“最终到海”强造出流；未认证边界不冒充真实终端湖。
3. 保留骨架连续且真实生产水列不在源—JOIN—接力—河口间残留缺口；像素局部4/8连通只作定位，不替代全链/流体验收。允许舍弃的极短/孤立支系必须几何、端口及可借前缀整体一致消失，不以删除长河局部短连接换绿。
4. 沿现有model D8与已有湖/接力机制收尾，不另建水文/世界图，不递归邻final、不重复pass2、不加预算、不改宽深或惯性掩盖断头；南部长直按〇ap非缺陷处理。

当前固定检查点为`faf3acc503918bb94bd2530587f55afede5ee8b9`，未推送；上述硬条件尚未整体通过。本轮先启动其余25处pin变化的真实生产列A/B，只读取固定候选并新增隔离探针，不改产出规则。端口后继及湖泊全周期核验接着进行，不混用早期world分支历史绿灯。

- **§〇ar** · 未改产出 —— 按全周期口径继续验收：25 处局部回归与 57 端口接收 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ar
- **§〇as** · 仅诊断 —— 两个 core 湖盆出口定点捕获：回到原湖与短湖间连接被删 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇as
- **§〇at** · 未通过 —— 出口根因隔离修复，但真实水柱仍红 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇at
- **§〇au** · 未通过 —— 实际湖面到出湖河头的最小前缀：隔离样本通过，整体仍红 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇au
- **§〇av** · 归因 —— 7 处河段纵向断接归因到逐列取整与未发布 lip；该方向随后被 §〇aw 叫停 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇av

### 〇aw、用户纠偏：体素台阶不等于骨架中断，停止lip方向（2026-10-24）

用户明确指出MC体素地形出现台阶正常，要求停止偏离骨架目标的水方块工作、直接出当前水文效果图。**覆盖〇au/〇av的错误验收解释：** 7处已有同trace有序相邻段的水柱无六邻共享面，只能说明初始水块离散形态，不能据此判河流骨架断裂，也不能将其作为必须补lip的依据。原始测量和exit1报告保留，但这些报告不再直接充当骨架连续性失败证书；流体tick效果未实测，不猜测会或不会自行连接。

此前受限lip方案曾获同意，随后已被用户明确叫停。`lip-candidate-1792847183851`与`lip-wet-1792847183851`只保留为停止的隔离实验，不纳入本次出图、不迁生产，不声称已通过。当前出图组合为`outlet-prefix-nearest-1792842919611`及其既有出口候选依赖，沿用原seed/中心/半径700、1401×1401逐块生产`getChunkCells`入口，不改变水方块规则、宽深、惯性或预算。范围外4条后继与1处端口身份变化仍未认证；不能把本次纠偏变成全周期已完成。南部长直按用户确认是地形路线，不处理。

**本次完整出图已生成：** [production.png](forge-1.20.1-47.4.10-mdk/build/hydro-production/prod-1792855942489/production.png)，seed9139912035078620160、中心(-140,137)、1401×1401、step1。真实getChunkCells完成8281chunk、uncovered=0；湖91336、海452661、河37304。对上次halo整图：湖海掩码逐像素不变，2150列干→河、634列河→干，河净增1516；其余干地灰阶未变化，不把面积增加当全周期已通过。加载来源核实为nearest-prefix provider与outlet-candidate骨架，无lip候选；1704个源码/配置/依赖class保护哈希未变，原TOML哈希保持。编译/绘图自检/实际渲染均exit0。后处理初次读取混合编码console日志报错，未重跑求解，只修runner日志读取并对已生成原图完成核验，结果见 [results.json](forge-1.20.1-47.4.10-mdk/build/d8-spill-contract/pruning/current-view-1792855900486/results.json)。本图是隔离候选的生产路径离线效果，不是main默认、不是Forge运行后验收；未迁生产、未升schema、未提交推送。

- **§〇ax** · 隔离候选 —— 三类可见缺陷的三补丁，未迁生产（后继 §〇ay 才迁入 src/main） → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇ax

### 〇ay、★ 迁移入库（2026-10-25，**已进 src/main，用户实机确认一致**）

〇ax 的三处修复与之前多轮隔离实验，此前只存在于 `build/`（被 `.gitignore` 忽略，git 无法保护）。
用户确认目标效果后，本轮把它们迁入 `src/main` 并验证。

**迁移清单（10 个生产类 + 1 个缓存版本）：**

| 文件 | 变化 |
|---|---|
| `DeterministicSkeleton` | 覆盖（含补丁②溢口短段下限、③末端延伸限制） |
| `ModelHydrologyProvider` | 覆盖（含湖岸前缀 attach）；`BOUNDARY_PORTS` 默认由关改为**开** |
| `LakeWaterBalance` | 覆盖 —— 出口算法由「边界最低 bed」改为 `drainageOutlet`（八邻 parent 见证） |
| `GeoGenesisTerrain` | 覆盖（含补丁①湖岸出水判据） |
| `OutletLakePrefix` / `OrderedSpillSearch` / `BoundaryPort` / `WireIn` / `WireReject` / `PortEgress` | **新增**（此前 src/main 缺失的依赖类） |
| `PreviewDisplay.CACHE_SCHEMA_VERSION` | 106 → **107** |

**迁移是真的等价，不是"编译过了"：**

- 10 个生产类逐个用 `javac` 默认选项重编 ⇒ class 字节与目标图所用版本**逐字节相同**。
- 用同一方式重建后出图：`production.png` SHA256 = `74e9dc00…b456e3`、
  `columnsSHA256` = `7f21a5cf…f61879e`，与用户确认的目标图**两者皆逐位相同**。
- 湖 105182 / 河 37270 / 海 452661 / 8281 chunk / uncovered=0。
- 用户已在 `runClient` 新建世界实机目检：效果与图一致。

**⚠ 迁移过程中我踩的两个坑（防重犯）：**

1. **class 哈希不同 ≠ 行为不同。** Gradle 默认带 `-g`（全调试信息），目标图用 javac 默认选项
   ⇒ 同一份源码产物字节也不同。判据应是「**用相同编译选项能否逐字节复现**」，不是直接比哈希。
   实测：默认选项 → 82304 B（与目标一致）；`-g` → 102857 B。
2. **`provenance.txt` 只记录 5 个类，其余同包类会被候选目录静默覆盖。**
   首轮迁移漏了 `LakeWaterBalance`（出口算法不同），出图河 37270→24868。
   必须**按 classpath 顺序全量比对**，不能只看 provenance 里列出的那几个。

**分支与标签：** 主线就是 **`main`**。
> ⚠ 2026-11-06（最终理顺）：本仓库长期以 `feat/hydrology-target` 为事实主线
> （2026-10-25 由 `backup/pre-legacy-chain-removal-20261020` 改名而来；该旧名分支
> 同为历史遗留，`e336ec1` 已在 `main` 历史内，**同日一并删除**），
> 而 `main` 一度停在 2026-09-30 的 sim 线、**与主线分叉**。
> 当天已收口：
>
> | 动作 | 结果 |
> |---|---|
> | `main` 对齐主线 | 强推至主线提交（`--force-with-lease`），sim 线节点不再被 `main` 引用 |
> | 本地分支改名 | `feat/hydrology-target` → `main`，upstream 改为 `origin/main` |
> | GitHub 默认分支 | `gh repo edit --default-branch main`；已核验：API `default_branch=main` + `ls-remote --symref origin HEAD → refs/heads/main` |
> | 远端 `feat/hydrology-target` | **已删除**（删前校验与 `main` SHA 相同：`fc815bea`） |
> | 远端 `backup/pre-legacy-chain-removal-20261020` | **已删除**（`e336ec1`，`main` 的祖先、0 个独有提交；删后远端分支只剩 `main`） |
>
> ⇒ **今后 `git push` 默认推 `main`**；历史上任何「`main` 是旧的、必须检出
> `feat/hydrology-target`」的说法（多见于 `handoff/GeoGenesis-20261103-*.md`）
> **自 2026-11-06 起失效**，见 `handoff/README.md` 顶部说明。
>
> 同期删除的本地安全标签（名字没了；相关提交要么在 `main` 历史内，要么已按用户裁定放弃）：
>
> | 已删标签 | 指向 | 处置 |
> |---|---|---|
> | `archive/pre-hydrology-target-20261025` | `99ce354` | 在 `main` 历史内，无需保留 |
> | `backup-main-20260930` | `2853a09` | sim 线节点，随 sim 线一并放弃 |
> | `archive/local-main-20261028` · `archive/stash-2026-08-03` | `2853a09` | sim 线存档（两者同提交），放弃 |
> | `archive/old-sim-line-20261028` | `50d5291` | sim 线存档，放弃 |
> | `recovery/p0-baseline` · `recovery/pre-rename-simcore` · `recovery/pre-stageD-legacy` | `186af8c` 等 | sim 线节点，放弃 |
> | `safety/docs-cleanup-2026-10-05` | `6808a22` | sim 线支线，放弃 |
>
> **用户裁定**：「sim 线并没有实际落地过」，故不再留任何远端/本地存档引用。
> 删除前已打 bundle（`%TEMP%\sim-line-archive-20261106.bundle`，612 KB，
> 含 `archive/local-main-20261028` 与 `archive/old-sim-line-20261028` 两个 tip，
> `git bundle verify` 通过），需要时 `git fetch <bundle>` 即可复活；
> 该文件在系统临时目录，不在仓库内。
>
> 现存 ref：**分支只剩 `main`**（唯一主线）；
> tag `v0.0.1` / `backup-before-rewrite`（两者均为 `main` 的祖先，作发布与历史标记）。

**仍未做：** 完整 `runWorldgenGate`；多 seed；负坐标 / 下游先查 / 缓存淘汰 / 并发取消矩阵。
用户已指出仍有细节待后续调整 —— 不声称"全周期完成"。

### 〇bf、换对话前的状态与纠偏（2026-10-26；优先于下方〇az—〇bd旧稿）

冷启动入口：[handoffs/GeoGenesis-handoff-20261026.md](../../handoff/handoffs/GeoGenesis-handoff-20261026.md)。
旧机制研究全文：[legacy-river-mechanism-20261026.md](../../handoff/research/legacy-river-mechanism-20261026.md)。

- 用户要求水文全周期：**每条保留的有向河最终到湖/海，骨架从头到尾连续**。JOIN/端口不是最终终点；无向分量任一点触水不是证明。南部长直是地形路线，不作为bug修改。不另建水文、不加预算、不动宽深默认值、不复杂化。
- 当前生产只有model链。`dbd97a8`是宽度链检查点，**不是完整河道已验收版本**。此后新增`River`与两个只读访问器将按未完成功能保存，shape/宽深仍消费traces；当前`buildRivers`在中段JOIN时误拼下游前缀，尚未修复或接入生产消费。不得从River数量压缩率宣布连续性完成。
- 旧机制实质从main移到diagnostics。五个核心文件与`07e7983`旧快照blob一致；可借鉴节点属性随几何插值、真实汇入索引、跨区沿程状态，以及独立断面职责；**不整体恢复旧链**。
- **撤回“覆盖段数×半宽=河宽”的归因**：当前nearest/IDW不是半宽求和，完全相同集合整体复制不会改变平均值或布尔并集。局部重复/偏移的实际影响仍需定点证明；旧smin也并非幂等。
- **撤回“239组逐点完全重复”的表述**：旧签名round到0.1并排序，丢失节点顺序与方向，只证明该签名相同，不能用来删除生产几何。
- **撤回颜色切换与HALO分布推导的断流根因**：`degree==2`异色只是定位线索，未证明有向断裂或宽深重置；68%分布不是因果证据。A1/A2/A3去重方案不再作为已选修复，未获实施授权。
- **撤回448/452作为全周期证明、外圈4分量必为假孤立的说法**：粗格水体+无向并集不能证明每条源到湖海，外框样本仍待追查。有JOIN owner也不证明接到正确下游后缀。
- **更正断面归因**：half不在最终列结构不等于断面必未计算；应看实际公式。当前生产仍为固定depth加兜底，没有随横向距离变浅的断面；这是未完成功能，但尚未证明它是所有“一节节”现象的唯一原因。
- 当前优先级是先继承**局部连接契约**，不是强制全局River ID。下一轮先验证中段JOIN有序后缀，再选同区JOIN与跨区接力各一处，核对真实接点两侧的Q/半宽/深度/水面。仅整理提交不授权继续实现。
- 本次不改路由、配置或缓存schema（当时代码 108；**现值以 `PreviewDisplay.CACHE_SCHEMA_VERSION` 为准**，2026-11-22 已是 176）。旧25处/57端口及确定性矩阵、全门禁与Forge全周期验收不能凭历史PASS或本次编译绿宣告完成。

### 〇bg、River局部连接修正与定点取证（2026-10-26；未接河道消费）

用户批准局部连接方案后实施；本节更新〇bf中“中段JOIN未修”的检查点状态，不改变其它纠偏。

- `River`改为局部有向单元：唯一首尾串联才合并；中段/多支流共享下游用`downstreamRiver + downstreamNode`指向真实后缀，保留下游前缀，不由`used`抢走共同后继。缺失、歧义、环和空路径单列状态，不伪装入湖/海。索引仅在当前`Result.rivers`内有效，不是全局ID。
- 生产shape、SegmentIndex、宽深仍消费traces；本次没有接入新的属性策略、修改D8路线/预算/默认宽深。缓存schema保持当时值 108（**现值以代码为准**），因为未改变实际地形/水文列产出。新聚合仍有分配开销，未做性能基准。
- `RiverConnectionProbe`实际Java断言1137项通过，覆盖中段/首点JOIN、多支流共享、32次输入顺序变化、环/缺失/歧义、相邻重复尾节点及1万段串联。隔离编译本次修改前HEAD `82f731a`的骨架类覆盖classpath，反向测试在中段JOIN断言失败（不是编译失败）。
- 同seed `9139912035078620160`、同TOML副本，region(0,0)，默认与显式`-Dgeogenesis.boundaryPorts=true`分组取证。每组分别与隔离旧骨架对照：pipe/traces/shaped/segIndex/boundary/采样列的64位指纹逐项相同。默认合计`-2639223944564017712`，显式组`-2789750574405632679`。这是局部非改产出检查，不是全世界逐块证明或完整出图验收。
- 默认组同区JOIN：trace2→trace0，第16个粗格节点，格坐标(132,-94)；支流实际shaped尾(131.472803467,-93.320006528)到已确认接收折线投影距离0.028761；支流尾段半宽0.878390、接收投影半宽0.879058，而生产`propagateConfluence`仍取承接链首0.878279。只能证明引用位置不同，不能由最终值反推压缩量。接点前/接点/后所采列均有水；不由三列宣布整河连续。
- **开关不一致新证据（★2026-10-29 已在〇bu修复）**：provider的`BOUNDARY_PORTS`默认true，骨架`PORT_EGRESS=Boolean.getBoolean(...)`默认false。未显式设属性的本次默认组无typed端口；显式组有7个邻区pass1承诺被`mergeEvidence`以同anchor、同next审计接入base。显式组不是当前游戏启动参数的证明。**后续在〇bu量化为"旧默认会吃掉整条左侧水系"（左带河道 24824→10771），已把骨架默认改为开。**
- 显式组样本：发送(-1,-1)→接收(0,0)，anchor(2,96)、next(2,98)，接收base trace8第26格，`mergeNext==port.next`、审计`RESOLVED:WATER_SEA`。发送pass1 Q10.6512、接收Q11.0736；发送/接收粗水面均131.390213。anchor列fill=true且水柱1，next列fill=false、erosion=0。这证明该采样下拓扑审计与实际湿列不等价；**不等于骨架中心线中断，不据此改路线**。发送侧最终半宽/深度尚未采，跨区属性连续仍未验收。
- `RiverJunctionEvidenceProbe`只读现有缓存与生产列；按目标trace的Shaped坐标定位段，**粗格节点序号不能当重采样节点序号**。本轮早期`evidence/`及`v2-*`半宽取证已作废，不能使用；有效结果是MDK `build/river-local-contract/final-default/`、`final-typed/`及对应`baseline-*`。列采样允许既有边缘惰性邻区求解，JSON记录新增final键，未改依赖架构。
- TOML原件SHA256仍`CC5D985F7554E4CFB316708E88373530241B9520E4CE983F745A6DEFCF50C16F`。`SkeletonProbe synthetic`本次与隔离旧骨架均复现溢口(4,6)未覆盖及`traceOne`反射签名异常，后续断言未执行；不称全绿。未跑全门禁/Forge/新大图/多seed和并发矩阵，未提交或push。

运行新探针（MDK目录，Java21）：

```powershell
.\gradlew.bat --offline --console=plain -I tools/local-flow-reassessment.gradle runRiverConnectionProbe
.\gradlew.bat --offline --console=plain -I tools/local-flow-reassessment.gradle runRiverJunctionEvidenceProbe -PprobeArgs="9139912035078620160 0 0 build/river-local-contract/new-default"
# 显式端口对照，非默认实机证据：
.\gradlew.bat --offline --console=plain -I tools/local-flow-reassessment.gradle runRiverJunctionEvidenceProbe -PjunctionTypedPorts=true -PprobeArgs="9139912035078620160 0 0 build/river-local-contract/new-typed"
```

后续：先核实游戏/JVM实际端口开关，再决定是否统一默认；以现有接点证据设计沿程属性衔接，不能直接照搬旧累积公式或用附近max Q掩盖；正式断面及改变河道产出的A/B仍在后续范围。

**用户再次明确的出图契约（同日，优先）**：骨架仅是路线，中心线必须固定1像素；截面形态、宽度、深度属于河道落地生成，不能混入骨架图。用户指的是后期骨架、关闭宽度但保留其它内容，不是早期迁移版本，也不是同时关蜿蜒的`OFF_all`。因此下述默认开关的带宽度生产图**撤回作为骨架对照**，它只能证明该组条件下非改产出，不能代表用户指定基线。新骨架对照显式保留`boundaryPorts=true`、不覆盖`skeletonMeanderAmp`，关闭`widthFromAnchors/widthBlend/bankJitter/widthMonotone/widthSmooth`；渲染只消费生产`shapedPolys`的坐标，不读湿列/half/depth，不用宽度缩成细河冒充中心线。原生图无抗锯齿、无膨胀，湖海底色来自同次pipe、不是方块放水验收。

**正确口径骨架图已补齐**：MDK `build/river-local-contract/skeleton-width-off/`下`before/after`各跑36区，均1720条trace，未关闭蜿蜒；直接对生产shape作无抗锯齿Bresenham单像素栅格化。全幅3269²、正典裁图1401²；全幅中心线135426像素，两臂掩码及着色/底色差异均0，shape.csv SHA256均`eb1841d6ae88c282b67c71a0e38a8d1a08cdcf9436b2e5967d08813b5987cb13`。与保留的后期`dump-out/polys.csv`按原存储3位小数、保留每条折线节点顺序及方向逐条比对一致（28个非空区/1720折线；其余8区无线），不是早期版本。图见[骨架A/B](forge-1.20.1-47.4.10-mdk/build/river-local-contract/skeleton-width-off/skeleton-ab.png)、[修复前全幅](forge-1.20.1-47.4.10-mdk/build/river-local-contract/skeleton-width-off/before/skeleton-full.png)、[修复后全幅](forge-1.20.1-47.4.10-mdk/build/river-local-contract/skeleton-width-off/after/skeleton-full.png)。结果证明本轮连接表示修正未改变这批shape路线，不代表全周期已通过。没有改生产默认值或TOML。

**先前后补图记录（非骨架验收）**：已用当时现有的`ProductionViewProbe`（该探针 2026-11-06 已随旧 tile 管线归档到 `_archive/old-tile-pipeline/`，要复跑须先恢复）生产`GeoGenesisTerrain.getChunkCells`入口重跑修改前/后各1401²正典大图（同seed/中心/当前TOML、默认JVM开关）。每臂8281 chunk、uncovered=0；PNG逐像素差异`0 / 1962801`，两臂PNG SHA256均`1226674f61bd31681eb535ac7cbfd4083f33cc1af2cdb3766747a9ba51a52257`，列SHA256均`ae92afd33d6a6fef30979f13032576ef6d7746335d07c7901ba599cc46a626e2`。没有复用旧目标图。结果见[生产A/B](forge-1.20.1-47.4.10-mdk/build/river-local-contract/visual-20261026/production-ab.png)、[Java合成反例连接A/B](forge-1.20.1-47.4.10-mdk/build/river-local-contract/visual-20261026/connection-ab.png)及同目录metrics/provenance；后者不是游戏效果图。修复后首轮出图被后台线程`Comparison method violates its general contract`异常经PowerShell Stop中断，没有有效PNG；保留日志，未修改生产代码，同参数重跑退出0并完成对照。异常根因及归属未定，不宣称已修。

### 〇bv、★ 源头按比例均匀抽稀（2026-10-29；**用户实机认可，schema 119 = 现行标准图**）

**用户诉求（原话）**：「源头似乎有点密集，感觉每个沟壑出现河流的概率有点高」→
「我的要求是随机减少几条密集支流源头而已」→「不然太密集了」。

**关键约束**：只减少源头<u>数量</u>，**不动**成河门限、间距判据、掩码或河道几何。

#### 为什么不能用现有三个"减密度"旋钮（全部实测否决）

| 旋钮 | 实测结果 | 否决原因 |
|---|---|---|
| `minSourceSpacingCells` 24→28 | 左带河道 **24507→10142（−58.6%）**，最大连通分量 43770→24368（−44%），另新增 8789 px 改道 | 按**距离**成片判负。海岸平原那排天然间距 24~30 block 的平行支流被**整群同时**丢掉；24→28 之间是**悬崖**不是斜坡（28 与 40 的结果几乎相同） |
| `maxSources`（每区上限） | 本文件 2026-10-10 已有实测：最大连通分量 4252→1823（−57%） | 主干链被数量上限切断 |
| `minSourceAccum` 40→80 | 源头仅 **−9.8%**（且 50/60 档非单调） | 它改的是"多小的沟算河"，会动河道形态，且对数量几乎无效 |

#### 实现

`DeterministicSkeleton.SOURCE_KEEP_FRAC`（`-Dgeogenesis.sourceKeepFrac`，默认 **0.7**）。
在 `collectSources` 之后调用 `thinSources`：按世界坐标哈希决定该源头是否起链。

- **哈希键必须是世界坐标**，不能用窗内索引：同一世界格会出现在相互重叠的多个窗口
  （HALO 重叠、pass1/pass2）里，窗内索引会算出不同结论 ⇒ 接缝"这边有河那边没有"。
- 落点是"这条支流要不要追"，被丢弃的源头**整条不追**，其余完全走原路径。
- `1.0` = 全保留（旧产出，供 A/B）；默认 `0.7`。

#### 效果（1401² 生产图，seed `9139912035078620160`，同 TOML）

| 指标 | keep=1.0 | **keep=0.7（新默认）** | 变化 |
|---|---:|---:|---:|
| 源头数 | 1119 | ~783 | **−30%** |
| 全图河道列 | 58918 | 52286 | −11.3% |
| 左带河道像素 | 24507 | 23064 | **−5.9%** |
| 最大连通分量 | 43770 | 43173 | **−1.4%** |
| 改道像素 | — | 2946 | 1.8% |
| PNG SHA256 | `c15e5f32…` | `2309e45f…` | — |
| columns SHA256 | `d611419f…` | `17b17bc6…` | — |

**解读**：源头 −30% 而河道像素只 −11.3%，是**正确**的 —— 减掉的是短的源头段，
河道像素主要由长主干贡献。最大连通分量基本不动 = 主干完整、只少支流，正是用户要的效果。

图：[A/B 对比](forge-1.20.1-47.4.10-mdk/build/source-dist/AB-keep.png)、
[差异高亮](forge-1.20.1-47.4.10-mdk/build/source-dist/diff-keep.png)。
版本库留档：[A/B](handoff/attachments/source-thinning-ab-keep.png)、
[差异](handoff/attachments/source-thinning-diff-keep.png)、
[基准全图](handoff/attachments/baseline-schema119-production.png)。

#### ★ 验收结论（2026-10-29，实机）—— 本图成为现行「标准图」

用户实机（`runClient`，**不带任何 `-D`**，同种子 `9139912035078620160`）原话：
「左侧水系看起来正常了，支流源头比之前稀一点，密度可以。**这个效果就这样定下来吧**。」

⇒ `SOURCE_KEEP_FRAC = 0.7` 定稿；**`2309e45f…` / river=52286 / lake=104341 取代
`20bde1c8…` / river=59250 成为新的对比基准**。此后任何水文改动的对拍，
必须与本节这张图比，**不得再引用 `20bde1c8…` 当基准**（它是抽稀前口径）。

**完整可复现口径**（按 AGENTS.md「出图对照的正确口径」要求写全）：
`python build/bisect/verify-default.py`｜**无任何 `-D`**｜
config `build/hydrology-perf/baseline/config-input.toml`
SHA256 `cc5d985f…`（与 `run/config/geogenesis-common.toml` 同哈希）｜
seed/center/radius/step = `9139912035078620160` / `(-140,137)` / `700` / `1`。
PNG SHA256 `2309e45ff73e7635f5fe521eeb05288080616c183255598af7e1dc9a2a208ffa`，
columns SHA256 `17b17bc6170ce0e1507b0188ab7ee292c35d70834fab0b0c0a0162b058fa4ada`，
chunks=8281 uncovered=0 dry=1353342 sea=452832。
元数据全文 + 实机日志佐证：[baseline-schema119-metadata-20261029.txt](handoff/attachments/baseline-schema119-metadata-20261029.txt)。

**实机佐证（同一次启动的 `run/logs/latest.log`）**：`role=SECOND_PASS` 9 条（ports=8/10）、
`role=PRIMARY` 42 条且 ports min=2/max=18/均 10.1（**无一条 ports=0**）、
`HYDRO-WIRE-MERGE` 16 条（PORT_EXIT 8 / WATER_LAKE 5 / WATER_SEA 3，mergedIncoming=3）、
`HYDRO-SKELETON DEAD_END=0 unresolved=0` ⇒ 端口半接线问题在默认启动下确认不复现。

**仍未覆盖**：旧已生成区块不会自动重雕（本基准只描述新生成区域）；门禁红项
`CenterlineCrossSectionProbe` 照旧（既有，与本项无关）。

#### 附带交付：源头分布取证探针

`runSourceDistributionProbe`（[SourceDistributionProbe.java](forge-1.20.1-47.4.10-mdk/src/diagnostics/java/com/geogenesis/worldgen/hydrology/model/SourceDistributionProbe.java)）
—— 只读取生产 `regionFor` 的源头坐标（已去重），输出密度、最近邻、**轴对齐比**
（与同数量均匀随机点对比）、相位直方图、散点 CSV、32 格占用图。用于量化用户报告的
"源头成排"：

```
gradlew runSourceDistributionProbe -PprobeArgs="<toml> [seed] [半径] [tol] [k=v ...]"
```

**已成排的量化结论（改前基线）**：轴对齐比 **3.33**（判据 >1.5），水平同行 3000 对 vs
竖直同列 1587 对（水平是竖直的 1.9×），z 相位 32 block 周期偏离 **+62%**。
单变量关掉间距过滤后比值仍 3.32 ⇒ 成排来自**河网掩码的几何上游边界**（D8 入度为 0 的等值线），
不是筛选规则造成的。**该问题本轮未修**，见下一节。

**未做**：未跑 Forge 流体 tick；「成排」问题本轮未修（见上）。旧已生成区块不会自动重雕。
实机验收已补，见本节前面「★ 验收结论（2026-10-29，实机）」。

### 〇bu、★ 端口开关默认相反导致游戏默认水系残缺（2026-10-29；已修，schema 118）

**用户口径先行**：本轮（2026-10-29 白天）对拍的"标准图"是 `20bde1c8…`（river=59250、lake=105766、左带河道 24824）。
本轮全部结论以这张图为准，**不以 `ab404ad7…` 为准**。
⚠ **该标准图已被 §〇bv 取代**：源头抽稀 0.7（schema 119）经用户实机认可后，
现行基准是 `2309e45f…`（river=52286）。本节数字只对"抽稀前口径"成立，**不要再拿它当对拍基准**。

**根因（证据链，非推断）**：同一个系统属性 `geogenesis.boundaryPorts` 被两处读取，默认值相反：

| 位置 | 表达式 | 不带 `-D` 时 |
|---|---|---|
| `ModelHydrologyProvider.BOUNDARY_PORTS` | `!"false".equals(getProperty(...))` | **true** |
| `DeterministicSkeleton.PORT_EGRESS` | `Boolean.getBoolean(...)` | **false** |

游戏正常启动不带该属性 ⇒ Provider 按"端口开"走双 pass + typed 接力，
骨架却从不发出窗口端口 ⇒ 半接线。**这是 `〇bg` 已记录但一直标"未修"的那条。**

**量化（1401² 正典图，seed `9139912035078620160`、中心(-140,137)、r=700、同 TOML `cc5d985f…`）**：

| 臂 | river 列 | 左带河道像素 | 全图河道像素 | PNG SHA256 |
|---|---:|---:|---:|---|
| 标准（`be4ea61`/`82948bf`/`0cf5cc2` + 开关开） | **59250** | **24824** | **165016** | `20bde1c8…` |
| 修复前游戏默认（开关关） | 41928 | 10771 | 146420 | `ab404ad7…` |
| 修复后默认（本轮） | 58918 | 24507 | 163231 | `c15e5f32…` |

- 相对标准图：修复前丢 **28074** 河道像素（左带 14960，成片消失并出现平行直线束）；
  修复后只剩 **2867**（左带 352），且为沿湖岸/河岸的零散单像素，**无成片丢失**。
- 逐提交二分（**带正确开关**）确认：`be4ea61`/`82948bf`/`0cf5cc2` 三提交**逐字节等于标准图**；
  `ff3239a` 起偏移（river 59250→58918，lake 105766→104313），HEAD 与之一致。
  即 `ff3239a` 还有一层约 0.2% 的既有差异，与本次开关修复是两件事，尚未处理。

**修法**：`DeterministicSkeleton.PORT_EGRESS` 改为与 Provider 同式
`!"false".equals(System.getProperty(...))`，默认开；`-Dgeogenesis.boundaryPorts=false`
仍是逐位回退到旧行为的开关。`CACHE_SCHEMA_VERSION` 117→**118**（产出变，必须失效旧缓存）。

**验证**：
- 编译当前工作树（180 源）后**不带任何 `-D`** 出图 = `c15e5f32…`、river=58918，与"提交版 + 显式开关"逐字节相同
  ⇒ 修复生效，且**此前的性能无损优化结论仍成立**（同一开关口径下零差）。
- 门禁 `runWorldgenGate`：11 项全绿。唯一红项 `CenterlineCrossSectionProbe`
  用**旧默认变体类覆盖**（`build/bisect/oldport/`）重跑，输出数字逐项相同
  （连通 119→153、拆分 25、孤立 7→9，exit 1）⇒ 是 `ff3239a` 起的既存红，与本次无关。
- 图：[三臂全图](forge-1.20.1-47.4.10-mdk/build/bisect/flagrange/fix-three-arm-full.png)、
  [左带对比](forge-1.20.1-47.4.10-mdk/build/bisect/flagrange/fix-left-band.png)、
  [修复后残差高亮](forge-1.20.1-47.4.10-mdk/build/bisect/flagrange/fix-diff-after.png)。

**★★ 口径纠正（重要）**：`〇bt` 与更早各节把 `ab404ad7…` 当作正典产出图，
**那是开关关（=旧游戏默认）的几何，不是用户认可的标准图**。
此后凡引用"正典大图 SHA"必须先确认该臂是否显式带 `-Dgeogenesis.boundaryPorts=true`；
不带而产出的 `ab404ad7…` 只能代表旧的半接线几何。

**同批清理（2026-10-29，消除"注释说谎"，产出零变）**：
- 删 `ModelHydrologyProvider.collectIncomingTyped` / `collectIncomingWires`（零调用，
  注释却写"生产内部用"；生产入口是 `assembleIncomingWires`）。
- 删 `DeterministicSkeleton.auditedDownstream` / `joinAudited`（零调用的旧布尔审计链，
  已被带证据载荷的 `auditEvidence` 取代）；"v1 缺陷④ JOIN≠通向水体"的知识
  已并入 `auditEvidence` javadoc。
- `solveHier` else 分支注释曾称"接力：本区粗层主干源头 + 邻区粗层主干端口"，
  实际传 `List.of()`（恒空）⇒ 已改为如实说明该分支不做跨区接力，
  并标注 `hierIncomingSeeds` 仅被 `SharedLakeSeamProbe` 反射调用。
  > ⚠ **这句话只描述 `solveHier` 的 else 分支，不要说成"生产不做跨区接力"。**
  > `solveHier` 整体只在 `-Dgeogenesis.hierarchicalHydrology=true` 时才跑（`HIER`，默认 **false**）；
  > 默认生产走 `solveProduction`（`ModelHydrologyProvider:3469`），
  > 那里的 `incoming` 由 `typedIncomingPorts` + `assembleIncomingWires` 按 8 邻 pass-1 端口填充
  > （`L3656-3664`），**跨区接力是开着的**（`CROSS_PASS` / `BOUNDARY_PORTS` 默认均 true，
  > `L1294-1295` / `L1330-1331`）。
  > 判据：§〇bu 记录的 `boundaryPorts` 半接线事故——若中继机制不存在，
  > 端口开关不可能造成"左侧水系成片消失（24824→10771）"。
- 过时默认值注释三处已修：`meander`（实为默认开 amp=0.6）、`v2 typed 接力`、`ports 模块`。
- `geogenesis.channelMinCells` 一属性两义（世界排水 150 / 骨架源门限 40）⇒ 骨架侧
  拆出 `geogenesis.skeletonSourceCells`（默认仍 40，已纳入实验键指纹）。
- `TerrainCharacterField.BlendResult.lo/hi` 删除：自 v8 走三层嵌套样条后恒 0.0，
  但 `DiscontinuityProbe`（`runProbe`）仍用它反推 `typeWeighted=(eLand-lo)/range`
  ⇒ range=0 ⇒ 该图层恒 0.5，**打印出一整列假梯度统计**。已删字段并去掉该假图层，
  探针改为只输出真实量。
  清理后连跑两次 1401² 图仍为 `c15e5f32…` / columnsSHA `d611419f…` / river=58918 ⇒ **逐字节零变**。

**防再犯规则已写入 [`AGENTS.md`](../../AGENTS.md) §「开关（`-D`）四条铁律」**：
同一属性名只许一个默认值、一属性只表达一件事、注释默认值必须与代码同源、
默认值一变必升 schema 并重出图对拍。

**未验收**：未进游戏实机、未验新世界生成、未跑 Forge 流体 tick；本次只做离线生产图 + 门禁。
旧已生成区块不会自动重雕。

### 〇bt、水文无损性能优化（2026-10-28；分配量下降，尚未证明实机加载提速）

用户批准方案后实施；基线为 `8adfb40`（生产源码与 `ff3239a` 一致）。**不改骨架、宽深、水位、采样精度、搜索/迭代预算、正式 TOML 或存档。** 本节只报告本轮新采证据，不把旧实机认可当成本轮验收。

**实际保留的改动**：
- R2：`SegmentIndex.segmentMeetsBlock` 去掉两份 `double[4]`，保留四面裁剪顺序、比较和除法；未改距离公式、候选顺序或覆盖规则。
- R3：每次 `runErosionOnFlat` 独占一份 8 邻居工作区，向下传递；每次级联重填有效区段，不放到 static/实例共享字段，不改液滴、排序或更新顺序。
- R1-a：chunk 原采样后、侵蚀就地改写前保存 `double[256]` 高度，传入同一 provider 列判定，省掉第二次完整 Cell/气候采样。公开 `calculate()` 仍返回完整、独立的 `originalCells`；特殊 hs 保留重采样回落。原始高度的 `/hs` 与侵蚀的 `*(1/hs)` 没有强行统一。
- 加入默认关闭的 `HydrologyMetrics` 阶段/缓存观测及独立诊断入口；不替换原日志或宽度追加文件。关闭仍有类初始化/调用/分支成本，不宣称零开销。

**评估后保原**：C4 宽度后继图复用无稳定收益，已撤回；C1 逐窗采样缓存保留已有默认，开关 A/B 不支持关闭后稳定更快。侵蚀高度复用、chunk 单飞、细候选桶、D8 末轮复用、湖盆静态缓存与 pass1 丢弃载荷均未落地。pass1 失败校验及诊断 I/O 语义不变，不为清单强改架构。

**最终 v2 隔离测量**：每样本新 JVM、同冻结 runner、Java 17.0.17、`-Xms512m -Xmx3g`、真实 TOML 副本；AB/BA 串行，共31样本、15对，逐 chunk 全字段摘要均相等。分配是请求线程/worker累计字节，**不是进程 RSS**；CPU 同样不是进程总 CPU。下表 MB/GB 用十进制，wall 是整次工作负载，不是每个 chunk 耗时。

| 负载 | 每臂样本 | wall 中位数，前→后 | 分配中位数，前→后 | 结论 |
|---|---:|---:|---:|---|
| 冷区首 chunk | 5 | 23905.46→23839.48 ms | 6.918→2.740 GB（-60.39%） | wall -0.28%，配对有正有负，不能宣称稳定提速 |
| 热 region、24个 chunk 缓存 miss | 5 | 469.61→463.65 ms | 217.313→19.706 MB（-90.93%） | wall -1.27%，配对 -9.70%～+23.81%，不能宣称稳定提速 |
| 完整 chunk 缓存命中负载 | 2 | 4.611→4.455 ms | 0.480176→0.480288 MB | 样本少且量级小，不作稳定收益依据 |
| 同 chunk，8线程 | 1 | 23808.03→24552.66 ms | 5.693→1.847 GB | wall +3.13%，单对只作观测 |
| 相邻 chunk，2线程 | 1 | 24160.40→24388.08 ms | 7.802→2.543 GB | wall +0.94%，单对只作观测 |
| 远隔 chunk，2线程 | 1 | 43158.30→42832.12 ms | 10.752→4.437 GB | wall -0.76%，单对只作观测 |

冷区 GC 次数中位数60→25，GC记录耗时218→108ms。**本轮已证实的是分配/GC压力降低，不是已证实实机加载更快。** 初版 v1 的60样本（含1/2/4/8线程）与最终 v2 分开保存，不混算，也不拿带 JFR 的基线全图耗时与无 JFR 的候选图相减报提速。

基线 JFR 执行采样指向噪声/侵蚀算术，分配采样突出 `cascadeLocal` 两个小数组和河段裁剪数组；这支持选 R2/R3，不等于精确 CPU 占比。最终开启观测的热区样本中，24次生成448.01ms、provider列计划156.89ms、后台13次tile求解累计456.56ms；**阶段存在嵌套、跨线程和窗口外后台任务，不能相加或除wall当CPU占比**。快照差的 `maxNs` 也不是本窗口最大值。原始样本：[summary.json](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/isolated-v2/summary.json)、[results.json](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/isolated-v2/results.json)。

**效果与契约证据**：
- 默认、岸高差ON、深度OFF三组，各五固定窗：Cell/列30份raw文件逐字节相同；骨架、shape、宽深、limits和端口摘要亦同。[quality-v2](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/quality-v2/results.json)。三组各自对基线，不互相混算。
- 正典1401×1401生产图走 `getChunkCells`：8281chunk、uncovered=0，1962801像素零差；PNG SHA256 `ab404ad7c2183f3dab9d869125160e9b40596cb46b1bd4631b273402e4f1c70a`，columns SHA256 `0be06550c7da004221f6a2d75ed994a2532a1ac9ba1dac255a927857c7f7c524` 两臂相同。[全图A/B](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/final-v2/production-ab.png)、[对照结果](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/final-v2/production-comparison.json)。这是生产路径离线图，非Forge截图。⚠ **该 `ab404ad7` 是未带 `-Dgeogenesis.boundaryPorts=true` 时旧默认几何（见〇bu），零差结论本身成立，但不能当作用户认可的标准图。**
- 裁剪独立oracle338613检查通过；侵蚀真实TOML下21矩阵例、同engine4线程、预置取消/清位后fresh-buffer重试及两种变异反控通过（共36检查）。[checks-v2](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/checks-v2/results.json)。
- 最新高度快照探针Java17自检18项、真实TOML轻+heavy161项通过，包含57水列、256列全字段、公开结果独立性、新旧入口异常类型及旧长度异常文案。hs=1/2/1.3/0.5/8覆盖的是原始采样映射，只有真实hs=2跑了整列水文；特殊hs仅镜像门控，不能扩大结论。鲜shell的两个Gradle入口及性能探针137项自检通过。[最终探针契约](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/final-probe-contract/complete.json)。正式计时继续使用原冻结runner，后续仅修正诊断scope文案，不回写旧样本。
- 湖缝725检查/0失败，55282列patch（22689湖列）的seams/patches CSV与本轮基线逐字节相同；HardnessRace 8线程48tile无异常、singleflight、缓存原子性3×48000检查、height-only369点及8线程对拍与反控均退出0。[补充回归](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/extra-contract-v2/complete.json)、[湖缝对照](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/extra-contract-v2/lake-baseline-comparison.json)。这些是各探针声明的局部契约，不证明整个provider取消生命周期或Forge效果。
- 两seed的正序、倒序、下游先查和完成chunk受控清理后重建摘要一致。[orders-v2](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/orders-v2/complete.json)。只证明本矩阵；不是自然LRU/provider/tile淘汰或任意取消阶段全周期证明。
- 断面、深度profile/六子JVM集成、汇流、宽度、连接、覆盖、岸高差与生产放水自检均退出0。[final-v2](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/final-v2/quality-complete.json)。
- 完整 `runWorldgenGate` 的12项均实际执行：11绿、1红，Gradle退出1。唯一红项 `CenterlineCrossSectionProbe` 的报告及三图与冻结基线重放逐字节相同（连通119→153、拆分25、孤立7→9），非本轮新增差异；没有放宽或移除门禁。[门禁结果](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/gate-v2-offline/result.json)。首轮停在ForgeGradle联网预检的日志与线程转储保留于 `gate-v2`；仅重跑命令加插件官方 `-Dnet.minecraftforge.gradle.check.certs=false` 跳过联网预检，依赖仍离线、探针仍Java17，未改仓库配置。

**身份与剩余边界**：冻结baseline1200项、candidate-v1的1243项、candidate-v2的1778项保护哈希复核均未变化；最终交付复核当前180个生产Java源码、516个生产class与冻结候选一致，30份raw文件及原图再次对拍相同。[交付核对](forge-1.20.1-47.4.10-mdk/build/hydrology-perf/delivery-check.json)。按有效classpath全量比对，最终候选有36个生产class变化（含内嵌类/新增观测类），不是“只有3个类不同”。正式TOML SHA256仍 `cc5d985f7554e4cfb316708e88373530241b9520e4ce983f745a6defcf50c16f`，缓存schema保持117，未改产出规则所以不靠升版本清缓存。**Forge新区域/WGP、实际方块/洞穴/装饰/流体tick、非默认hs的整链侵蚀水文及完整自然淘汰/取消矩阵仍未验收**，不把局部/离线相等扩大为全世界实机已完成。未提交、未推送、未启动或重启游戏。

**Forge验收入口核查（只读，未运行）**：现有 `runAcceptance` 硬编码 `hierarchicalHydrology=true/expectHier=true`（[build.gradle:2697-2705](forge-1.20.1-47.4.10-mdk/build.gradle#L2697-L2705)），不是当前默认路径；其隔离TOML还开启WGP、保留旧model键与额外旧骨架键。当前验收类依赖水策略参考臂及背景元数据匹配（[ForgeHydrologyAcceptance.java:500-537](forge-1.20.1-47.4.10-mdk/src/acceptance/java/com/geogenesis/acceptance/ForgeHydrologyAcceptance.java#L500-L537)），不是直接给优化前后两臂跑一次就能复用：缺参考会判红，设置referencePolicy又会要求旧水策略。固定6点/36chunk的FULL+200tick只做水计划落块回读，没有洞穴/装饰相等断言或性能门禁；既有调试还向仓库根绝对路径追加日志。故本轮未擅自启动旧入口、未更改它或放宽判据；后续须先适配同默认参数的独立验收入口及基线，再做Forge对照。

### 〇bs、普通河水越地形、陡坡补挖与窄河深度（2026-10-28；局部生产验证完成，待修后实机）

用户已明确实机认可前两项（跨区湖面、岸水高差）解决；保留该目检结论，不因开关取证倒推撤销。新范围只有：① 普通河水不得填到原地形上方；② 陡坡河道额外下挖1格；③ 全宽3—4格的普通河心约2格深。骨架、宽度、湖盆水位与预算不改，不恢复Level2或流速模型。

**实际启动与根因证据**：本次测试世界的终端命令是普通 `runClient --offline`，未发现深度/岸高差的显式JVM属性；旧代码两项默认关闭。存档副本附近290个可比普通河列，默认生产水顶/床顶floor全部与真实方块相符，而显式两项ON只41列相符。因此本节A/B均以普通启动默认路径为主，不用ON图冒充该实机状态。世界种子 `9139912035078620160`、冻结参数与当前TOML相同；原存档与正式配置未改。

- 水幕样本 `(276,-513)` 为普通河、非湖：雕刻前 `E=193.1952`，旧河面 `S=208.7713`，存档连续16格源水柱；邻干岸约192.61。列生成只保证床面不抬高，却未限制普通河水面，非湖格的逃逸高程因此被当成悬空填水高度。不是正常瀑布的既定语义。
- 陡坡窗 `center=(-955,-345), radius=48`：原314河列中4对相邻列之间空1整层水（高侧床floor高于低侧水顶floor）；不是所有竖直面接触都已认证。

**窄修实现**（schema117）：
- `columnsFor`本区、惰性借河及湖岸退回河道最终共用出口，先令普通河 `S=min(S,E)`，再算床面；真湖在上方提前返回，海水仍由落块层独立补灌。
- 从既有侵蚀网格中央差分得到四角梯度并双线性插值，不用最近格坡度制造阶跃，也不新增地形采样。坡率≤0.5不补挖、≥1补1格，中间smoothstep。补挖放在湿床整数保护之后，只降床、不抬水，深度ON/OFF两个分支均覆盖。
- 宽深指数由0.75校准为0.64444259751338：W1→1、W3→2、W4→2.2986、W12→4；仍是连续U形断面，不量化噪声或河宽。`riverCrossSection`改默认开启，否则普通启动根本不消费宽深标定；显式false保留旧断面作A/B。`riverBankHeight`仍默认关，未顺带切换；两个键原已纳入策略指纹。

**实际验证**（MDK `build/river-water-fix/`）：
- main/diagnostics编译成功；断面2150、profile370、宽度176、连接1137、岸高差15259项通过，覆盖查询、汇流断面、生产放水自检亦退出0。深度集成新增DEFAULT无属性子JVM，与ON/OFF及jitter0/0.25共六组通过；平面/二次面梯度独立期望覆盖step1/2/4。
- 水幕窗4225列：209个原河列全部保留，超地形河列145→0；目标列16→1块水，非河地形/湖海分类不变。陡坡窗9409列：314河全部保留，4处整层空隙→0；显式旧深度OFF分支亦无整层空隙、无超地形河水。
- 窄河窗9409列：765河全部保留、非河地形不变。真实名义全宽3.056格的 `(247,92)` 河心，连续水深1.0013→2.0082，整数水柱1→2。小数水面相位已加合成验证；W4的2.2986连续目标可能落成2或3块，不承诺每列固定2块。
- 湖接缝探针725检查通过；55282列patch中22689个湖列的所有CSV字段、湖掩码与前版完全相同。入海窗1367海列床/水/水柱完全相同；248河保留。岸高差显式ON回归4435原河列无丢失，因本次水面cap和深度标定不声称水面/深度逐位不变。
- 同参region(0,0)默认组及显式boundaryPorts组各自前后 `shape.csv/widths.csv`逐字节相同。两组彼此不是同一几何：provider默认BOUNDARY_PORTS=true与骨架PORT_EGRESS默认false的旧差异在〇bg已记，本次未改，不能把显式组当默认启动。新seed12345局部2401列含16河，超地形与整层空隙均0，只是补充样本。
- 三个build副本变异（去水面cap、去陡坡补挖、恢复旧指数）均先编译成功，再被对应独立断言抓红退出1；不是编译失败冒充检出。
- [方块剖面A/B](forge-1.20.1-47.4.10-mdk/build/river-water-fix/river-water-sections-ab.png)、[生产俯视A/B](forge-1.20.1-47.4.10-mdk/build/river-water-fix/river-water-production-ab.png)均从本节默认生产CSV绘制；前者按真实整数放水公式还原，非游戏截图、非认证法向。完整判据与哈希在 `comparison-final.json` / `image-manifest.json`。

**必须保留的边界**：131对河湖邻列中，`(-555,-144)`普通河因原地形仅166.9078，不能保留旧167.3589河面；邻湖167.3533保持权威，水顶因此新增1层差（连续差0.4455格）。这是满足“不超地形”后的明确接口变化，不标成接口全不变，也不为消除它抬高普通河水。额外1格仅修已测整层空隙，不证明任意悬崖四邻水面接触、无反坡或全周期。未运行新Forge世界/流体tick/全门禁或全图；未提交、未push，旧已生成区块不会自动重雕。默认新增逐河列梯度算术及深度剖面成本，未做隔离性能基准，不称零开销。

**★ 2026-10-29 补测（〇bu 二分副产品）**：在**正确开关**（`-Dgeogenesis.boundaryPorts=true`）下，本节是最后一个改变全图产出的提交——`0cf5cc2` 仍逐字节等于用户标准图 `20bde1c8…`，本节起变为 `c15e5f32…`：river 59250→58918、lake 105766→104313、全图差 4030 像素（其中河道丢失 2867、左带仅 352 且为沿湖岸/河岸的零散单像素）。这不是本次开关修复引入的，是本节改动本身的既有代价。已用 `-Dgeogenesis.riverCrossSection=false` 单独回退断面（river→59333、`27ab9a86…`）也回不到标准图，说明差异不只来自断面开关；**具体归因（水面 cap / 陡坡补挖 / 宽深指数）尚未隔离**，未据此改任何判据。

### 〇br、坡度岸水高差候选（2026-10-28；历史实施记录，用户后续实机认可见〇bs）

用户批准只处理水面贴岸顶，并选择“随坡度0—1格”，不做流速模型、路线/牛轭湖或Level2。基线包含上一节已修湖面，未提交。原测试存档附近 `center=(-1270,295), radius=96, seed=9139912035078620160` 生产37249列中4435河列：水面减雕刻前地面中位0，3143对河/干岸相邻样本有3043对顶块Y相同（不是唯一列数或精确液面网格高差）。

**规则与实现**：新增包内 `RiverBankHeight`，从既有侵蚀网格以±8block中心差分量地形梯度；坡度≤0.02不降、≥0.10下降1格，中间smoothstep。这是游戏尺度候选，不是流速或水力学公式；梯度含横坡，未单独重建沿河纵坡。邻近湖海16格范围平滑减为0，水格及其两格保护带不下移；海平面不得被降低。`columnsFor`仅在已有河道命中且湖列分支结束后应用，沿用既有湿宽和深度断面，用新水面同步确定河床。深度候选关闭时沿用原基线床面下挖量后加同样下移量。候选开关 `-Dgeogenesis.riverBankHeight=true`，默认关；纳入策略指纹，缓存schema116。原TOML、运行客户端与存档未动。

**接点回归与修正**：第一版只看本区湖海掩码，遇邻区借湖时131对紧邻样本中7对新增整数水顶错开，已否决。final仅在已有双pass生产路径读取固定8邻pass1掩码并转换同一世界格，合并作渐隐保护；不读邻区final、不新增pass2，不改湖域。这增加网格合并/距离计算及一个逐区double场，尚无隔离性能基准，不能称零开销或任意生成顺序下免费命中缓存。关闭boundaryPorts/crossPass或HIER实验未纳入生产泛化。

**final实测**（MDK `build/river-bank/`）：
- `compile-v2.log`编译通过；`RiverBankHeightProbe`15259检查/0失败，覆盖step1/2/4、平地/坡地、借湖世界坐标、渐隐和只降水面。隔离将MAX_LOWERING改0：编译0、探针退出1（10096断言失败），反控有牙齿。断面2092、深度profile370、宽度176、连接1137及距离查询/覆盖探针均退出0。
- 原位置A/B2：4435河列全部保留、非河列变化0，采集连续水深不变；水面下移P50=0.8361格。相邻岸地面减水面中位0.0042→0.8848格；最大水面下移1，不等于所有岸水高差≤1（原横坡仍在）。横切中心(-1290,323)下移0.8466格、深度3.1926不变；(-1297,350)下移约0.27格。
- 新挖量必然增加：maxCut3.2697→4.1756，161列cut>4；目标水深上限未改，不将旧cut≤4误当新水深约束。
- `lake-final`725检查/0失败；与〇bq的verified对照，22689湖列及湖标记逐位一致，969原河列无退水，131对河湖紧邻河水面原样保留，无新增整数错层。
- `coast-A/B`含1367原海列，床面/水面/水柱逐列一致；248河列保留，原湿列无退水。额外两处519/96、-670/660样本虽绿但实际不含海，不能称入海口验收。
- `bank-sections-ab.png` / `bank-production-ab.png`来自final B2生产CSV，非游戏截图；横切为X向采样非认证法向。无需全图重跑。

**未验收**：修后Forge流体tick、全世界/多seed/跨窗口连续性及方向性水面不反坡。湖边保护属于空间渐隐，不等同于认证的沿河回水纵剖面。默认尚未开启、不提交或push；游戏须在用户决定后用新进程/新世界观察，旧区块不会自动修复。

### 〇bq、跨区湖列的水位来源修正（2026-10-28；历史实施记录，用户后续实机认可见〇bs）

用户实机报告湖面沿直线整齐错层；深度候选已先本地提交为 `0cf5cc2`。本轮只修湖泊填水，不处理河岸高差，不改骨架/宽度/深度或湖盆求解，不重启运行中的客户端。

**取证**：对测试存档副本读取真实水块，并用同种子 `9139912035078620160`、冻结参数（与当前TOML一致）复算生产列。`(-300,-513)/(-300,-512)` 在 `z=-512` 边界水面为 `175.472792/167.569432`，存档源水顶块 Y 为175/167；`(-513,-170)/(-512,-170)` 在 `x=-512` 边界为 `164.872942/168.816483`，源水顶块Y为164/168。深度OFF/ON原数据的这些湖列相同，故不是新深度公式导致的回归。

**两处同类错误与修法**：
- 邻区命中只提升 `isLakeBlock=true`，却仍用本区非湖格的逃逸水位填湖。改为同时保留命中湖格的 `waterSurface`，湖岸兜底判定与湖列输出都使用它。
- 本区湖岸使用双线性采样时会混入非湖格的逃逸高程。湖列改取所在湖格的单平面水位；河列仍使用原来的插值结果，不因湖岸退回河道而泄漏借来的水位。
- 原世界/共享湖权威规则不变，没有开启旧实验或新建跨区求解；缓存schema升115。

**验证（只限已测范围）**：
- `compileJava/compileDiagnosticsJava`通过；断面纯函数、深度剖面、距离查询集成、宽度剖面、连接、覆盖及放水口径自检均退出0。
- 新 `LakeColumnSeamProbe` 先在旧版四处接缝12检查中失败8项、退出1；修后含整行与独立湖/干地对照共725检查、0失败、退出0。
- 两片同参 `GeoGenesisTerrain.getChunkCells` 生产patch合计55282列：254对相邻湿湖列水位差均0；原8格/4格台阶消失。四个独立湖水位保留，943个前后均判为河道的列床面/水面/水柱一致。
- 湖岸归属不是逐位不变：1213列湖标记变化（288湖→干、889干→湖、10河→湖、26湖→河），源于使用正确湖平面后重新沿用既有岸线/出水判据，不可宣传为“整个图零副作用”。
- 证据在MDK `build/lake-step-fix/`：`verified/`、`verification-manifest.json`、`patch-comparison-final.json`及 `lake-level-ab-1/2.png`、`lake-surface-lines-ab.png`。图表对应最终验证CSV逐字节一致。

**未验证**：全世界所有跨区盆地、多窗口都已判湖却水位各异的其它情形、Forge修后流体tick与装饰。旧区块不会自动修水；尚未提交本轮修复，未修改原存档或TOML。第2项河岸高差保持搁置。

### 〇bp、骨架软约束平滑 + 连续惯性（2026-10-27；骨架折线定稿，用户验收）

**用户判据（决定性）**：「让节点不再是骨架线段的格心，而是变成一个牵引力引导。这样只有起点和终点是确定重叠在节点上。」「**只要节点不动必然出现折线**。」

上一轮把折线当成"平滑算法没跑"，方向错了。真因是**约束类型**：`catmullRomResample` 的控制点是邻居节点的凸组合，**必然落在折线上**；三节点共线 ⇒ 4 个控制点全共线 ⇒ 三次贝塞尔退化成直线，任何参数化都救不回来。

**三次被实测否决的路线（均"节点不动"）**

| 方案 | 结果 |
|---|---|
| meander 纯几何偏移 `skeletonMeanderAmp=3.0` | ≥28° 折角 6.3%→8.7%（更差）；0.6 时肉眼不可见 |
| 矢量钢笔贝塞尔手柄（`a68907e`，端点=节点） | P99 54.6°→45.0°、≥28%→3.7%，**仍是"直线段+折角"**；叠加软约束后 P90 5.0°→15.3°，已删代码 |
| 落格滞回 `landingHysteresis` 0.12 / 0.35 | 横向往返仅 260→251，受影响 trace 不变（仍 30.1%），且节点少 920（路线被明显改变）；已删代码 |

**定稿方案（`DeterministicSkeleton`）**

① **软约束平滑** `softenAnchors`（默认开）：节点降级为牵引力目标，求解

```
minimize  Σ w·|p_i − t_i|²  +  Σ |p_{i+1} − 2p_i + p_{i−1}|²
迭代      p_i ← ( w·t_i + p_{i−1} + p_{i+1} ) / ( w + 2 )      固定 16 轮 Jacobi
硬钉      p_0 , p_{m−1} , 以及所有【跨链共享锚点】
```

台阶的相邻点均值落在对角线上 ⇒ 迭代把它拉过去；本来就是直线的一段均值等于自身 ⇒ 完全不动。这正是硬插值做不到的。共享锚点（`anchorTable` 已登记）必须硬钉并回写，否则两条链各自平滑出不同坐标 ⇒ 新缝隙。

② **连续惯性** `CONTINUOUS_INERTIA`（默认开）：`lastDir` 原来被赋成**整数格差**归一化值 ⇒ 只能是 8 个方向之一 ⇒ `keep=max(0,u·dir)` 只有 3 档，惯性退化成开关量。改为使用 `vectorTraceNext` 已算好的**连续合成方向** `stepDirOut`（与 `−∇bed` 同量纲），落点仍由 nearest-8-neighbour 决定 ⇒ 落实「条件连续、命中 D8」。wire/spill/溢口无向量结果时退回格步方向（循环顶部先清零，避免沿用上一步残留）。

> ⚠ 连续惯性首测（当时无软约束）折角反而变多（P90 22.8°→24.8°）已回退；软约束上线后重测转正。**两者必须同开**。

**数据（9 区 45757 节点）**

| | P50 | P90 | P99 | ≥28° | 横向往返 | 受影响 trace |
|---|---|---|---|---|---|---|
| 基线 | 2.02° | 22.8° | 54.6° | 6.3% | 475 | 41.2% |
| 软约束 0.45 + 连续惯性 | 1.30° | **5.1°** | **13.9°** | **0.3%** | **260** | **30.1%** |

全图生产 `prod-1793114874402`：河 56914→59250 像素，`degree=1` 悬空端点 609→485。
36 区契约 `EXIT=0`：端口 124 项 gap=0、224755 节点零越限、729 接口零越界。
`-Dgeogenesis.softAnchor=false` 时 `(-1,-1)` 单区 3718 行节点数据逐行相同（逐位可回退）。

**剩余（如实）**：30% 的 trace 仍有横向往返，形态上表现为小钩子。已定位为 D8 格心路由的下限——落点被限在 8 邻格里，接近垂直且带侧偏的流向必然在相邻两列间跳（实测 `(-1,1) poly1` node125–133 在格 (74,·)/(75,·) 间来回）。滞回只能局部修补，**要根治须「位置驱动格」**（`pos += dir`、`cell = round(pos)`，见 `shape()` 中注释"正确做法（未实现）"），那会改路线本身，未开工。

**未验证**：Forge 实机、正式河道断面、多种子矩阵。

### 〇bo、河宽规则链定稿：终点反推起点（2026-10-27；优先于〇bn，用户验收通过）

用户指出「**明明我说的很多内容都是描述同一个要求**」，并把规则收敛为**一条链**。此前〇bm/〇bn 的 P0–P6 表把同一要求拆成多条、彼此冲突（出湖量被当成整条河上限、逐节点单调与汇流契约互相打回），本轮全部推翻并删除。

**唯一规则链（`RiverWidthProfile` 类头即文档）**

```
① 定终点   接收水体在该接口的尺度
           入湖 = 接收湖横向尺度（LakeWidthEnvelope 的 LAKE_MOUTH 测量）
           入海 = 本河末端天然宽度，再由 RiverMouthMorphology 以河口前
                  64 blocks 内最大半宽为基准，在末端 32 blocks 内 smoothstep 展宽到 ×2
                  （SCHEMA 259；受 widthLimits/maxHalf 钳制）
② 定起点候选  真源头 = 1 格全宽
             出湖   = 湖泊尺度（随湖大小变化），全宽 ≤ 6 格
③ 反推起点  起点 = min(候选, 终点)      ← 任何情况都由终点反推，起点不得超过终点
④ 连线     中间节点 = 起点↔终点 按弧长线性插值，不逐节点压制
⑤ 钳制     全宽 ∈ [1,12]
```

> ★ SCHEMA 259 补充：河口展宽只在最终硬 pin 之前、全部汇流/湖泊/上游≤下游约束之后应用；
> 它不改变②–⑤的起点/沿程规则，也不覆盖端口/JOIN 的精确宽度契约；`pipe == null` 时跳过。

用户原话：「**是任何时候都是终点反推起点，不是在什么情况下。我之前就说了，起点除非是真起点才1格。**」「**起点的宽度不能超过终点的宽度啊。**」「**这个是看湖泊大小变化的。但不会超过6格的最大宽度。**」

**接缝契约**（与宽度走向无关，只在端点生效）：跨区 typed 端口双方一致；串联共用断面；汇流后 ≥ 任一入流。

**已删除的三处错误实现**
1. `feasibleStartHalf` 的"斜率预算" `终点 + 1/32×弧长` —— 它让长河起点合法地粗于终点（poly16 即 6.00→1.38）。改为纯 `min(候选, 终点)`，**结果与弧长无关**。
2. `enforceDownstreamMonotone` 及 `isPinned` —— 逐节点单调扫描。三次实错：全局运行最小压平 370 条汇流树；单 trace 逐节点封顶造成 106–114 处汇流违约；而禁用后同区契约全绿。
3. 出湖量 `Math.min` 铺满整条 trace —— 压平 101 条河（如 `(0,-1) trace24` 11.19→2.20 恒定）。出湖量只是**起点取值**。

**实测结果**
- `(-1,-1) poly16`（用户点名的 (-198,-257) 河段）：`6.00 → 1.38`（倒挂）变为 **`1.38 → 1.31`**（不倒挂）。
- 全图「起 > 尾 + 0.5」：30 → **9**（1597 条 ≥20 节点河道）。
- 36 区 `final-rule-36`：**843/843 汇流、137/137 端口、227894 节点零越限、732 接口零越界、contractFailures=0、allGreen=true**。
- 探针：宽度 **176 断言**全通过（`testFeasibleStartPriority` 重写为端点反推契约）；连接 1137、覆盖探针通过。
- 生产图 `prod-1793064504828`：8281 chunk、uncovered=0、河 57983（上一版 61702；整条变细符合"起点被终点压低"的预期）。

交付：[全图 A/B](forge-1.20.1-47.4.10-mdk/build/river-width-trend/rule-production-ab.png)、[点名区域 A/B](forge-1.20.1-47.4.10-mdk/build/river-width-trend/rule-point-ab.png)。用户已确认「很好，就这样，达到我要求了」。

未测：Forge 实机、完整 worldgen 门禁、隔离性能基准。

- **§〇bn** · 已被取代 —— 宽度约束优先级表 + 过渡可行性 P4 —— 已被 §〇bo 取代 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bn
- **§〇bm** · 被取代 —— 出湖宽度改为上限 + 顺流不得变窄 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bm
- **§〇bl** · 已被推翻 —— 出湖宽度跨窗口一致；其 "floor" 语义已被 §〇bm 推翻 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bl
- **§〇bk** · 被取代 —— 河湖海接点尺度匹配候选 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bk
- **§〇bj** · 被取代 —— 真河源沿程线性展宽 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bj
- **§〇bi** · 被取代 —— 真源头起宽与跨段重置修正候选 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bi
- **§〇bh** · 被取代 —— 河道宽度候选：总体趋宽、局部浮动与接点连续 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bh
- **§〇az** · 归因（不完整） —— 「宽度变宽 = 同一条链自折返叠加」；后被 §〇bc-2 补正，跨区重复叠加是更主要来源 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇az

### 〇ba、★ 分层纠正：骨架只负责路线，宽度/深度属于「河道生成」层（2026-10-25，长期有效）

用户原话（必须长期遵守）：

> 「我记得我设计的骨架是作为河流的路线使用的，最终是不负责落块河道生成。测试中落块是方便
> 游戏观察实际路线正常不正常。但现在已经完成骨架了，骨架路线完成后的下一步河道生成
> （最终落块），河道就是实际游戏看到的东西，有宽度深度等信息。」

**这解释了为什么「骨架有没有宽度」这个问题本身是错的**：

- 骨架 = 中心线折线。判据只能是**位置/连续/终点**，不该有宽度。
- 我在诊断图里画 `Cell`（落块河格）⇒ `Cell.fillWater` 依赖 `half` ⇒ **宽度混进"骨架图"**，
  这是用户三次点名的同一个错误（"为什么这骨架还是有宽度的？"）。
  **诊断出图必须画 `shape()` 的浮点中心线，1 像素**。
- 旧版（legacy `HydrologyBlockCarver`）也是这个分层：骨架选线，落块层做断面
  （`t = dist/width`、`profile = 1-t`、`bedTarget = carveSurfaceY - depth*profile`）。

**当前代码与这个分层的差距（事实，未修）：**

`ModelHydrologyProvider` 落块时
`out.add(new HydrologyBlockCarvedColumn(x, z, original, carved, surface, surface, depth, 1.0, fill, false, null, NaN))`
—— **`half` 根本没进落块列**，只用于判 `fill`（布尔）。即"河道断面层"从未落地，
宽度只影响"这块算不算河"，不影响"河有多深"。⇒ 这正是用户说的「宽度变成一节节」的上游原因。

- **§〇bb** · 量化 —— 「一条河被切成多段」中折线归属层只占 0.37% → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bb
- **§〇bc** · 已作废数字 —— 448/452 分量触水；1401² 窗口测到的 13 个「孤儿」因窗口硬边作废 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bc
- **§〇bc-2** · 仅取证 —— 跨 region 重复发布：29.2% 的 trace 几何重复，只解释宽度叠加、不解释身份切分 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇bc-2
- **§〇be** · 归因 —— 身份切分真因：68% 切点落在 HALO 区、50% 是跨 region 交接；A1/A2/A3 均未实施 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §〇be

### 〇bd、诊断出图与测量的正确做法（本轮踩的坑，防重犯）

| 坑 | 后果 | 正解 |
|---|---|---|
| 用 `Cell.riverType` 画"骨架图" | 宽度混进图里，用户三次纠正 | 画 `shape()` 的浮点折线，`Math.rint` 到 1 px |
| `getRGB()==0x202020` 比较背景 | `TYPE_INT_RGB` 的 `getRGB` 返回 **ARGB**，判据恒 false ⇒ `pixelsA=0` 两张图全废 | 改用 `getRGB(...) & 0xFFFFFF` 或按颜色分量判 |
| 反射读 `STEP` 时误写成 `step = rf.getInt(null)` | 读成 `REGION=512`，水体坐标放大 256 倍 ⇒ 掩码只剩 4 个像素 | `step` 从 `pipe.cellBlocks()` 取 |
| `polys.csv` 写全局 trace id，`trace-river-map.csv` 写局部 `ti` | 两表对不上，B 图只有第一个 region 上色 | 两表统一写**全局**下标 |
| 用"颜色切换总数"判"河被切断" | 把汇流点（合法变色）算进去 ⇒ 数字虚高 | 只在 `degree==2` 的像素上判 |
| 每次改判据都重跑求解（6~10 分钟） | 迭代极慢 | 一次导出 `polys/rivers/traces/join-downstream/water` 五张 CSV，之后全在 Python 里做 |

证据目录：`forge-1.20.1-47.4.10-mdk/build/d8-spill-contract/pruning/lake-edge-1792872387157/dump-out/`
（`polys.csv`、`rivers.csv`、`traces.csv`、`trace-river-map.csv`、`join-downstream.csv`、
`water.csv`、`A-trace.png`、`B-river.png`、`AB-skeleton.png`、`AB-skeleton-zoom.png`、
`cutpoints.png`、`verdict-full.png`）。

**未做**：A 的后半段（宽度/深度/水面按 River 求值）；把上面五张 CSV 的导出固化成可复跑探针。

⚠ 本节原把「宽度变粗」全归给自折返，**已被〇bc 修正** —— 更主要来源是跨 region 重复发布。

</details>

- **§一** · 旧快照 —— 当前状态表（仍写「未推送 是」），现状看 §二 与 §〇b* → `_archive/hydrology/HYDROLOGY-history-20261028.md` §一

## 二、生产只有一条链（legacy 已于 2026-10-20 删除）

> ⚠ **本节曾写「两条链由开关二选一」，那是过时描述。**
> legacy 链（`HydrologyBlockCarver` / `riverline/*`）已整体删除（git 留档），
> `HydrologyChunkEngine.usesModelPipeline()` 恒 `return true`，
> `calculate()` 保留完整原始 Cell 重采样；游戏路径可通过 `calculateColumns()` 复用侵蚀前高度。
> 两入口最终调用同一 provider 列判定，完整调用图见 §〇b。
> TOML 里残留的 `hydrologyModelPipelineEnabled` 键**已无代码读取**，改它不会有任何效果。

下表是 legacy 与 model 的**历史语义对照**，仅供考古，不表示 legacy 仍存在：

|  | legacy 链（已删除） | model 链（唯一实现） |
| --- | --- | --- |
| 入口 | `HydrologyBlockCarver.carveChunk` | `ModelHydrologyProvider.columnsFor` |
| 河网 | `riverline/RiverLineNetwork`（region 640wu，D8 追踪 + 跨区续流 `OutletSeed`） | `model/HydrologyPipeline`（窗口 + 多 region 拼接） |
| 湖 | `RiverLineRegion.LakeNode` + `spill` 溢出高程 | `EquilibriumWater`（priority-flood）+ `LakeWaterBalance`（水量平衡） |
| 定位 | **被 model 链取代的旧版**（已删除） | ★ **唯一实现（默认）** —— 见 §〇③ |
| 默认 | ❌（已删除，不再存在） | ✅（model 是唯一链） |

⚠ **legacy 链已删除**（见上表），现网唯一生产实现是 model 链（§〇③ 的取代关系已完成）；
"legacy 是旧版、model 是目标"是历史背景，不是待办。

**model 链内部还有两个模型**（`HydrologyPipeline.RiverModel`）：

|  | D8（默认） | CONTINUOUS |
| --- | --- | --- |
| 算法 | priority-flood + D8 拓扑累积，**确定性** | 蒙特卡洛流线积分（5 万条随机起点） |
| 耗时 | 快 \~3× | 慢 |
| 开关 | 默认 | `-Dgeogenesis.modelRiverModel=continuous` |

---

### 二·补、邻区 pass-1 粗格代理（2026-12-24 起默认开）

- `ModelHydrologyProvider.COARSE_NEIGHBORS` 默认开；`-Dgeogenesis.hydroCoarseNeighbors=false` 回退细格基线。
- 邻区 pass-1 床面用 `CoarseHydroProxy`（16 blocks = 8 wu 粗采 B + 双线性，零 P tile），
  本区 pass-1 与最终 region 仍为 `STEP = 2 blocks`（1 wu）；端口/出口种子由粗骨架给出。
- 实测（seed `9139912035078620160`，V2）：1 chunk 135.8s→61.8s（2.20×），P tile 625→196；
  W4 四窗口 3/4 逐像素一致、w2 ≤0.02% 像素差；256×256 精确图 0.28% 像素差（局部河缘）。
- 策略指纹包含 `hydroCoarseNeighbors` / `hydroCoarseNeighborStep`；预览 `SCHEMA_VERSION=232`（2026-12-26 现值 238）。
- 详细 A/B 见 `audit/performance/GeoGenesis-流式地形架构与性能评估-20261223.md` §5.2/§5.4/§5.5。

---

### 二·补2、湖岸贴岸连通扩张（2026-12-26 起默认开）

- **治什么**：湖身份取自 `STEP = 2 blocks` 粗格的最近格点；岸线所在粗格的格点采到岸（如 120.7 blocks）时，
  同格旁边那块（如 116.9 blocks）虽在水下却被整格判干 ⇒ 湖水贴着低 1~3 块的干地（直立水墙）。
- **实现**：`ModelHydrologyProvider.buildShoreFlood` 在 region 求解时算一张洪泛表，随 `RegionData` 缓存；
  `decideColumn` 对非湖、非河列查表并入。`-Dgeogenesis.lakeShoreFlood=false` 为 A/B 关闭臂（默认开），
  已进 `EXPERIMENT_KEYS` / `ModelPolicyIdentity` / 水文列磁盘缓存键 / 预览 `SCHEMA_VERSION`（238）。
- **规则**：低于 `floor(湖面)` 的非湖、非河、非海块，经 4 邻连通到本 region 的**基准湖块**即成候选；
  但只有**并入后不新增任何外露**的候选才保留（自己的水块四面不露，也不把邻格的干墙换成落差墙），
  迭代到不动点；湖面升序处理，水位之间保留干隔。邻格的"实心顶"：干地 = 地面、它水位湖 = 湖面、
  河 = 发布水面（与 `decideColumn` 河列分支同式）、海 = 海平面。只用真实湖面，不用逃逸高程。
- **边界带**：region 边界带（`HALO = 96 blocks`）内的湖格常只被邻区管线判湖（"借来的湖"），
  本区洪泛表里没有这个源 ⇒ 与"借湖"同源，改查同一邻区的表（本区表查不到时；4 邻有本区河段则不并入）。
  不加这一步时 seed 42 整个 region 残留 14 对 1 块高的干墙，全部落在东边界带。
- **为什么不是「闭合洪泛」**：低于湖面且连通的干地可以延伸到别的流域——粗格上两湖之间有 ≥ 湖面的
  分水脊，脊在块级有缺口 ⇒ 闭合洪泛穿过去，把下游两湖之间的鞍部淹成上游水位
  （实测落差墙 0→323 对、最高 9 块、湖面积 +12.4%，已否决；固定半径同样只是把墙推远）。
- **实测（2026-12-26，`LakeShoreWallMetrics` 落块口径，每个湖格用自己的水面）**：

  | 窗口 | 干墙 | 落差墙 | 湖格 |
  |---|---|---|---|
  | seed 12345 湖窗 192² chunks | 192 对 / 249 块（最高 3 块）→ **0** | 0 → 0 | 12889 → 13077（+1.46%），5 个湖各自单水位不变 |
  | seed `9139912035078620160` 河网窗 192² chunks | 14 对 → **0** | 0 → 0 | 56 → 77 |
  | 同 seed 内陆窗 192² chunks（含海） | 0 → 0 | 0 → 0 | Cell SHA 不变（本来无墙） |
  | seed 42 整个 region 512×512 blocks（10 个湖 + 河口 + 边界带） | 14 对 → **0** | 0 → 0 | 22000 → 22024 |
  | seed 42 跨 region 北缝窗 96² chunks | 0 | 0 | — |
  | 正典 1401² 图（seed `9139912035078620160`，中心 `(-140,137)`，r = 700 blocks） | 未单测 | 未单测 | 湖格 44110 → 44325（+0.49%） |

  关闭臂三窗口 Cell SHA 与改动前逐位一致。正典图两臂逐像素差 **215 个，全部是"干地→湖"**
  （河道格 19588、海 1069766 一个没变）；放大对比图在 `forge-1.20.1-47.4.10-mdk/build/shore-flood/canonical-shore-ab.png`
  （`build/` 下，未入库；用 `build/cmp_png.py` 可重出）。
  同一位置的剖面（seed 12345，`z = -40106`）：改前 `湖床 119.41 水 125 | 干 122.66（3 块直立水墙）| 干 125.58`
  ⇒ 改后 `湖床 119.41 水 125 | 湖 122.66 水 125 | 干 125.58`（水被 y = 125 的实心块挡住）。
- **性能**：洪泛表在 region 求解时算一次并随 `RegionData` 缓存。正典图 18 个 region 的求解墙钟合计
  94.4s → 97.6s（+3.2s，约 +3%）；整图 8281 chunk 199.5s → 202.9s。
- **守门**：`gradlew runLakeShoreWallProbe`（已入 `runWorldgenGate`，默认跑"大湖窗 + 边界带窗 + 跨缝窗 +
  标准图 A 河道窗"四个窗口，同时判湖墙与河墙（河段见 §二·补3）；判据 = 外露对数 0 + 该水类格数下限 +
  尺子自测负控；关闭臂实测会红：192 对）；
  ⚠ 参照 `CenterlineCrossSectionProbe`（门禁内）：它默认取 `ViewSpec.CENTER`，2026-12-26 中心改到 A 后
  默认窗跟着换，r=400 出 ③ 拆分数=1 / ⑦ 孤立块 2→5（对照的 legacy `RiverCenterlines.build` 已退出生产；
  旧窗 `(-140,137)` 同参 ALL PASS）⇒ 门禁任务已把窗口固定到验证窗 `(-140,137)`（未改判据）；
  `runMcRuntimeGate` 追加两个 3×3 chunk 湖岸窗口做**方块级读回**（含河口、跨缝；湖列计划水块的 4 邻同 Y
  不得是**可穿透且不含流体**的方块；`gradlew runMcRuntimeGate -Dgeogenesis.lakeShoreFlood=false` 跑关闭臂）。
  ⚠ 读回判据只写"非液体方块"会误报：含水植物（海草 / 海带，`waterlogged`）不是液体方块但里面是水——
  2026-12-26 实测 850 个"外露"全是湖面顶层海草、没有一个真水墙，沿链路打印邻列 Cell + 实际方块才定位到。
  读回实测：默认臂两个窗口共 1962 个计划水块、外露 **0**（整条 runtime gate 2m28s PASS）；关闭臂外露 4
  （邻列干、实心顶 y152 对水面 y153），跨缝窗湖列 401 → 405——多出的 4 列正好是补掉这 4 个水墙的列。
  `runWorldgenGate` 全量 18m19s / 51 tasks PASS；`deltaSha = e6ee1b9f…` 不变；P1 高度 SHA 不变（无需重锚）。
- **边界（如实）**：本规则**不改湖水位**，只把低于本湖水面的岸块并入本湖。
  该探针的"干墙"是连续高度经验阈值（邻格高度 < 水位 − 0.5），贴岸扩张后剩的
  5 个高差全是 0.50~0.52、落块后同层被实心块挡住 ⇒ 亚块级误报；判水墙以 `runLakeShoreWallProbe` 为准。
- **湖水位没有问题（2026-12-26 取证，曾疑"水位高于出口"已排除）**：`runWaterPhysicsProbe` 原先报
  "水位比出口高 +7~+30 块"，原因是它的出口按**床面口径**算（障碍一律取雕刻后地面）——把最优路径还原出来，
  它**全程待在湖里**（湖顶到窗口边）或沿出水河底走，读数是湖底鞍部而不是岸口。改为**水面口径**
  （干格取地面、湿格取 max(地面, 水面)）后：seed 12345 与 seed 42 各两种窗口（±48 wu / ±96 wu）里，
  所有水体的"水位 − 出口"都在 **−0.17 ~ +0.49 块**之间 ⇒ 湖正好蓄到各自盆地的最低岸口，符合短板设计，
  不需要改生产代码。
  ⚠ 用这个探针要注意：① **窗口要装得下整个湖**——湖顶到窗口边时检验是空的（读数恒等于水位），探针会把这类
  水体列在 `[收敛]` 行，须把 `halfWu` 加倍重跑；② 它旧的"逐格点态收敛测试"已删除：`HydrologyBlockCarver.carveColumnAt`
  是实验路径不是生产路径（同一格床/水面读 99.72/104.32，生产 `getChunkCells` 为 124.79/125.54，差 21 块）。
- **对拍基准说明**：现行代码（关闭臂 = 改动前）的正典图读数是湖 44110 / 河道格 19588 / 海 1069766（54.5%），
  PNG `fac0625c…`；左带（x < 430, y 500..1390）现为 海 135254 / 干地 242217 / 河道 3033 / 湖 2196
  ⇒ §〇bu 的"现行标准图"（2026-10-29，schema 119：左带河道 23064）已不适用于 V2 地形（左带约 74% 是海）。
  默认臂 PNG `97993287…`。本次只与同代码关闭臂对拍。
  口径：`gradlew runCanonicalViewProbe -Dhydro.viaProvider=true`（关闭臂再加 `-Dgeogenesis.lakeShoreFlood=false`），
  配置 = `run/config/geogenesis-common.toml`（SHA `e04136b9…`），其余 `-D` 一个不带。
> ⚠ **2026-12-29 schema 251（格点缓存键去碰撞）后地形/水文产出已整体变化**：以下 schema 238/241 的
> 标准图数字与 PNG 仅作历史基线；修复前同种子冷/热启动产出不一致（`ContinentField` /
> `V2ContinentLobeFields` / `V2ArcIslandFields` / `V2HotspotIslandFields` / `V2HotspotChainField`
> 的格点缓存键非单射导致缓存命中返回镜像格内容）。
> **schema 251 候选标准图（2026-12-29，待用户认可）**：同口径重出 1401²，PNG `c7896aed…`、
> 湖格 49333 (2.51%) / 河道格 59398 (3.03%)、chunks 8190 / 716.3s（湖数下降含 schema 249 湖泊规则改动）。
> ⚠ **schema 252（2026-12-29）：水面最高方块严格对齐原版 `y < level`**（`TerrainScale.waterTopBlock`
> = `ceil(level)-1`；海平面 63 的最高水方块为 62、水顶面 Y=63.0）；`SurfaceColumnWater` /
> `WaterSurfaceUnifier` / `AcceptanceProbe` / 河床与湖岸约束 / `getBaseColumn` 同步 strict。
> 已同口径重出 **schema 252 候选标准图（2026-12-29，待用户认可）**：中心 `(-540, 1137)`、PNG `c7896aed…`、
> 湖格 49333 (2.51%) / 河道格 59398 (3.03%)、chunks 8190 / 610.5s（指标与 schema 251 相同）。
> ⚠ **schema 253（2026-12-29）**：结构底座整平保护水文水体列（`Cell.isHydrologyWater()`，跳过
> 海洋/湖泊/湿地池/河流），改完陆地高度后刷新 `SurfaceTile` 地面事实，避免结构附近河湖被地表方块截断
> 与纹理错配；FEATURES 阶段 `WaterSafeStructureManager` 过滤覆盖内陆水文水体的 `SURFACE_STRUCTURES`
> start（整座结构跳过，海洋结构放行），阻止结构件本体压河。同时自研树水平伸展 ≤16 blocks + 河道排斥
> （详见 R004 §8.24）。水文求解与标准图渲染层本改动不涉及；标准图候选仍以 schema 252 `c7896aed…` 为准。
> ⚠ **schema 254（2026-12-30）**：`TerrainScale.waterTopBlock` 从 `ceil(P)-1` 改为最近整数顶面
> `floor(P+0.5)-1`（整数 63.0 → 62 仍与原版 `y < level` 一致）；修复河口 63.05 → 63 与海面 63.0 → 62
> 的整格错位（河水高出一格向 62.x 干滩/海面溢流）。`SurfaceColumnWater` / `WaterSurfaceUnifier` /
> `ShoreFloodBuilder.resolve` 的海洋列改为“放得下海面最高水块”（`seaTop > floor(ground)`），
> 贴海面干滩 e<0 但无水块按沙滩铺 SAND；`capRiverTops`/`levelOfTop` 改用同层代表水面
> `TerrainScale.waterSurfaceForTopBlock(T)=T+1.0`。`ModelHydrologyProvider` 版本与 `SCHEMA_VERSION` 升 254。
> 已同口径重出 **schema 254 候选标准图（2026-12-30，待用户认可）**：中心 `(-540, 1137)`、PNG `e19223d0…`、
> 湖格 49314 (2.51%) / 河道格 59398 (3.03%)、chunks 8190 / 648.4s（河道格不变；湖格较 49333 少 19 为
> 贴海面同层干滩不再算湿列）。
> ⚠ **schema 255（2026-12-30）**：`ModelTerrainInput.seaMaskLevel()` 定义海格/河口掩码阈值
> （整数海平面 L → 最高水块 L-1；`ground < seaMaskLevel` 才放得下海面水块）；`HydrologyPipeline`
> 排水终端/`WindowOutlets.build(drainLevel)`、`WorldDrainage`、`DeterministicSkeleton` 窗外续流、
> `ModelHydrologyProvider.decideColumn` 湿池/海床判据改用该阈值，`seaLevel()` 仅保留海面水位。
> 河网不再把旧岸线干滩当海而提前入海，河床沿 XZ 实际延伸到渲染色海水块（河口连通）。
> 已同口径重出 **schema 255 候选标准图（2026-12-30，待用户认可）**：中心 `(-540, 1137)`、PNG `2e44135c…`、
> 湖格 49310 (2.51%) / 河道格 59678 (3.04%)、chunks 8190 / 650.6s（较 254 河道格 +280：河口延伸至实际海面水块）。
> ⚠ **schema 256（2026-12-30；cap 口径已被 schema 258 改为段级，见下）**：河道列水面加纵向单调上限 `riverCap`：`solveProduction` 用
> `buildRiverMonotoneCap` 扫本区完整求解窗口（含 HALO）中「本区河道段覆盖、非粗格湖、非贴岸并入湖、
> `eroded ≥ seaMask`」的每粗格最小侵蚀地面，再沿 `parent` 森林从上游向下游传播取最小；`decideColumn`
> 在 `containedSurface` 后取 `min(surface, riverCap)`，**仅对本区段索引命中的河列生效**（边界带仅由
> 邻区段索引给出的河列保持原逐列 `containedSurface`，不跨区借 cap；邻区窗口/父链口径不同，混入会造新抬升）。
> 初值排除粗格湖与贴岸并入湖的湖床低点，避免湖床把下游河道整体拉低成湖岸落差墙。修掉逐列
> `min(eroded, surface)` 跟随侵蚀河床微起伏导致的下游方向抬升（原始粗格 `waterSurface` 与双线性插值
> 本身已单调），仍严格满足普通河水 ≤ 本列侵蚀地面。生产探针（seed `9139912035078620160`）：内区窗
> `(700,300)` / `(-800,800)` `colRises=0/topRises=0/containViol=0`；跨区窗 `(510,522)` pairs 1810
> `topRises=0/containViol=0`（仅边界带 38 对 0.002–0.274 blocks 亚格起伏）。`SCHEMA_VERSION`/
> `MODEL_OUTPUT_VERSION` 升 256；当时未重出标准图（后续候选见下（最新 schema 259））。
> ⚠ **schema 257（2026-12-30 河口入海过渡）**：新增纯 Java 数值契约 `RiverMouthTransition`
> （`worldgen/hydrology/model/RiverMouthTransition.java`）：① `seaFlowDistance` 沿粗格 `parent` 链
> 计算到海格的累计距离（单位 MC block；海格=0，不能到海或下游经湖=NaN，湖是屏障）；
> ② `fade` 在 `TerrainScale.RIVER_MOUTH_TAPER_BLOCKS=16 blocks` 内 smoothstep（河口 0→上游 1）；
> ③ `surface` 把海连通河面归一到 ≥ 海平面（低洼河段并入海面，高河段按 fade 降到海面）；
> ④ `targetDepth` 按同一 fade 渐隐目标水深（保留 `MIN_CONNECT_DEPTH_BLOCKS=0.5 blocks` 正目标保证
> `wetBed` 留一格连通水柱）；⑤ `finalSurface` 在下切后统一发布水面（包括连接器补切之后）。
> `ModelHydrologyProvider` 在 `solveProduction` 预计算 `mouthDistance[]` 并存入 `RegionData`；
> `decideColumn` 的河列分支先应用统一河口水面/深度目标，再在 `columnsForBody` 发布前按最终 `carved`
> 归一；只动河口段，不改骨架/宽度主规则。实测河口 `(327,237)`：`eroded=62.266` 下切床面
> `61.000 → 61.999999`，与相邻海床 `61.984` 台阶约 `1.74 → 0.016 blocks`；河口回归探针
> `runRiverMouthTransitionProbe` 在 64² 窗口 257 个低海面河口列 `mismatch=0 / belowSeaSurface=0`
> （已纳入 `runWorldgenGate`）。`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 257；
> 当时未重出标准图（后续候选见下（最新 schema 259））。
> ⚠ **schema 258（2026-12-30 河面连续性：段级统一 + Trace 源→口段序）**：用户实机反馈截图窗
> `(280,76,320)` / `(628,97,697)` 上下游河格仍有水面抬升。取证发现 schema 256 的 `riverCap`
> 按**粗格各自 parent 链**计算：同一河段横断面/相邻粗格 cap 可差 2–3 blocks（如 `72.59` vs `74.75`），
> 沿 `parent` 配对看似单调但实际相邻河格出现明显台阶。改为 **SegmentIndex 段级统一 cap**：每段取覆盖格
> 侵蚀地面 `E` 的段内最小值，按骨架 `Trace` 源→口顺序（段号递增）做沿程 running-min（`parent` 中点投票
> 不可靠，曾误把低口值倒灌上游拖出 14 blocks 湖岸墙，已弃用）；JOIN 接收段后缀继承上游末段 cap；
> 缝合 bridge 段（`SegmentIndex.BRIDGE_NEIGHBOR_BLOCKS=4.0 blocks`）继承邻近折线段较小 cap 并向下游传播。
> `decideColumn` 仅在**本区段命中**（`ownSegRiver`）时应用 `Hit.riverCap`：同一段所有列共享同一 cap；
> 邻区几何列不套 cap，防止边界带被深挖形成湖岸墙；本区段命中但段 cap 缺失时才回退**本区**粗格 cap。
> 新增强制回归探针 `runRiverSurfaceContinuityProbe`
> （已入 `runWorldgenGate`）：两实机窗分别 `segments=49/79, crossSpread=0, pathRises=0`；
> 湖边 `(-1093,1019)` 复测水面 `84.108`/下切 `82.975`（未再被拖到 70），`LakeShoreWallProbe` 四窗 PASS。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 258。
> 已同口径重出 **schema 258 候选标准图（2026-12-30，待用户认可）**：中心 `(-540, 1137)`、PNG `f73defc8…`、
> 湖格 49310 (2.51%) / 河道格 59867 (3.05%)、chunks 8190 / 731.3s（湖格与 schema 255 相同，河道格 +189）。
> ⚠ **schema 259（2026-12-30 河口宽度形态）**：新增纯 Java `RiverMouthMorphology`
> （`worldgen/hydrology/model/RiverMouthMorphology.java`）：对以 `Trace.end == MOUTH_SEA` 结束的折线，
> 在末端 `TerrainScale.RIVER_MOUTH_WIDEN_BLOCKS = 32 blocks` 内按 smoothstep 向
> `TerrainScale.RIVER_MOUTH_WIDEN_FACTOR = 2.0` 倍展宽（以河口前 `2 × 32 = 64 blocks` 内
> 最大半宽为基准；短折线回看整条折线，源头仍为 ×1）；
> 目标同时受节点 `widthLimits` 与全局 `maxHalf = 6 blocks` 钳制。接入点
> `RiverWidthProfile.buildDetailed`：在汇流/湖泊/上游≤下游约束之后、最终硬 pin 写回之前调用 ⇒
> 端口/JOIN 的精确宽度契约优先，河口展宽只抬高末端，不改变骨架/水位/湖泊宽度规则；`pipe == null`
> 时跳过，保持原“全最小可见宽”。生产回归 `runRiverMouthMorphologyProbe`（已入 `runWorldgenGate`）：
> 纯函数自测 + 合成 MOUTH_SEA 集成 + 生产 region (0,0) seed 9139 实测
> `mouths=13 widened=13 maxEndHalf=6.0000 limitViolations=0`；`runRiverWidthProfileContractProbe` 176 PASS；
> `runRiverMouthTransitionProbe` 同窗 `mouthCols=568 mismatch=0 belowSeaSurface=0 focusHeight=62.0000`；
> `runRiverSurfaceContinuityProbe` 两窗 `crossSpread=0/pathRises=0`；`runLakeShoreWallProbe` PASS。
> `runWorldgenGate` PASS（37m15s / 56 tasks；含上述两个新增探针）。
> `runMcRuntimeGate` ALL CHECKS PASS（7m53s；`waterPlanned=66 waterTopOk=66 waterTopBad=0`，
> 湖岸 `waterBlocks=24530 exposedSides=0`）。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 259。已同口径重出 **schema 259 候选标准图（2026-12-31，
> 待用户认可）**：中心 `(-540, 1137)`、PNG `47c4734c…`、湖格 49247 (2.51%) / 河道格 62522 (3.19%)、
> chunks 8190 / 754.5s（较 schema 258：湖格 −63，河道格 +2655，来自河口宽度展宽）。
> 生产 `getChunkCells` WaterView（seed 9139、中心 128,128、r=350，`build/waterview/water_view.png`）
> 目检：13/13 入海口相对 32 blocks 上游展宽（ratio 2.2–4.5，受 `maxHalf=6 blocks`/limits 截断者封顶），
> 逐行宽度跳变 0 处。
> ⚠ **schema 260（2026-12-31 河湖一体回水：贴岸河面抬到湖面）**：用户实机反馈 `(384,106,722)`
> 河湖链接高度错位。取证：湖格 `(385,722)` 水面 `104.568`，紧邻河格 `(385,721)` 水面 `103.433`，
> 同窗 6 对 1 块落差墙（`LakeShoreWallProbe` 可直接复现 FAIL）。根因：`ShoreFloodBuilder.riverTop`
> 预测河顶时只算 `containedSurface + bankLowering`，漏了 schema 256/258 的 `riverCap` ⇒ 贴岸洪泛
> 把该河格按“顶面 `104` 不低于湖顶 `104`”排除；随后 `decideColumn` 真正应用 `riverCap` 把河面压到
> `103.433`，形成落差。修复：① `solveProduction` 先按原表算 `riverCap`，再以 `riverCap` 重建第二遍
> shore flood，`riverTop` 与 `decideColumn` 同式；② `exposed` 对“本身已是低于湖面的河列”不再因
> 更高水邻而拒绝（并入只会缩小既有落差）；③ `decideColumn` 对贴岸湖回水的河列保留河道雕刻，
> 仅把发布水面抬到湖面（`riverLakeBackwater`），不把原地形高于湖面的列误改成湖列。
> 实测焦点 `(385,721)` 发布水面 `103.433 → 104.568`、`carved=102.323`；该窗湖/河干墙=0、落差墙=0。
> 已将该窗加入 `LakeShoreWallProbe` 默认回归（`user-385-721`，seed 9139 / 中心 385,721 / 64²）；
> 全部五窗 PASS（14m42s）。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 260；本轮未重出 1401² 标准图（最新候选仍为 schema 259
> `47c4734c…`，待用户认可）。
> ⚠ **schema 261（2026-12-31 跨 region 河面接缝）**：用户实机反馈 `(889,82,1025)` 附近河流上下游
> 仍出现高度错位（前一处 `(385,721)` 已修）。用与实机同源生产 Cell 的 `RiverLocalStepProbe` 实测：
> `(900..904,1023)` 河面 `74.002`、紧邻 `(900..904,1024)` 河面 `78.288`，**4.2858 blocks 断崖**，
> 位置正好在 region 分界 `z=1024`（z=1 / z=2）。根因：`decideColumn` 邻区河段命中时只取
> `half/depth`，未取邻区 `Hit.riverCap`；本区侧被段级 cap 压到 74.002，邻区侧用未 cap 的 eroded
> 水位 78.288，形成接缝台阶。修复：邻区命中时记录 `neighborRiverCap`（优先 `h2.riverCap`，缺失回退
> 邻区粗格 `riverCap`），河列分支在 `!ownSegRiver` 时应用该 cap；湖岸 4 邻粗格有湖时豁免
> （由湖面/贴岸洪泛裁决，避免旧边界 `(-1019,987)` 类湖岸落差墙回归）。实测同窗 `RiverLocalStepProbe`
> `pairs>0.05` 由 **199 降到 0**（最大差 4.2858→0），`(900,1024)` 发布水面与 `(900,1023)` 对齐到
> `74.002`。`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 261；本轮未重出 1401² 标准图（最新候选仍为
> schema 259 `47c4734c…`）；定点湖岸回归 `runLakeShoreWallProbe`（`user-385-721` + `old-boundary -1019,987`）PASS（4m34s，两窗湖/河墙均 0）。
> ⚠ **schema 262（2026-12-31 短河近湖过滤 + 942,712 异常取证）**：用户要求移除“长度很短且距湖不远”
> 的河流（约 64 blocks 内）；同时反馈 `(942,712)` 水面/河道奇怪。实现：
> `DeterministicSkeleton.filterShortNearLake` 在骨架构建后、shape 前运行（仅 `!HIER`），
> 以 `TerrainScale.RIVER_SHORT_NEAR_LAKE_MAX_BLOCKS=64 blocks` 为统一阈值——trace 长度
> （cell 中心连线 × STEP）与到最近湖格距离（lakeMask 4 邻 BFS 格距 × STEP）**都 ≤64 blocks**
> 才整条移除，并重建 `rivers/ports/exitSeeds` 保持拓扑一致；日志 `[SHORT-LAKE] dropped=…`。
> 实测 region(1,1)：traces 53→42（dropped=11）；`LakeShoreWallProbe` 用户窗 `385,721` 仍 PASS。
> 异常点 `(942,712)` 取证：生产 Cell 窗内无湖、359 河格，水面在相邻列出现 `63.0/64.2/65.0/65.3`
> 多层；骨架仅 1 条经过该点的 `poly#2`，`fromOutlet=true`（湖出口长河，源 `(960,726)`、入海口
> `(852,684)`、shape 190 节点），不是短河，故不在 64-block 过滤范围；其紧弯折返 + 宽河面让相邻列
> 落到同一折线不同弧长段（不同水面），形成阶梯状观感（独立问题，待后续处理）。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 262；本轮未重出 1401² 标准图（最新候选仍为 schema 259
> `47c4734c…`）。
>
> ⚠ **schema 263（2026-12-31 内陆河床海床下限 / 942,712 体素水墙）**：用户指出 `(942,712)` 不是高度问题，
> 而是「河道边缘还有一格高的水、水面没达成 MC 体素化平面平衡」。按 3D 水柱取证（新增
> `RiverLocalStepProbe` 打印水柱顶面/床面/侵蚀地面图）定位：窗内侵蚀地面 65–66，低水列水面恒为
> **63.0（top 62）**，高水列 64.9–65.2（top 64），相邻列形成 2 格水墙；`DECIDE-WATCH` 显示两列在
> cap/湖面回水后水面仍是 64.92/65.19，63.0 是更晚一步产生的。根因：`RIVER_CROSS_SECTION` 的
> 目标水深把内陆河床切到 `seaMaskLevel()`（海面最高水块 62）以下，落块层 `SurfaceColumnWater.plan`
> 只看床面（`seaTopBlock > floor(groundY)`）就把整列判为海洋并灌到海平面，与 `riverSurfaceY` 无关
> ⇒ 同一河道内 63.0/64.9 交替。
> 修复：河面高于海平面时（`surface > mappedSeaLevel`），深度钳制为 `bed ≥ seaMaskLevel()+1e-6`，
> 内陆深槽不再切穿海面水块层；河面=海平面的河口/海床列（`eroded < seaMaskLevel`，depth=0）不受影响。
> 定点实测（`runRiverLocalStepProbe`，seed 9139912035078620160）：`(942,712)` 窗 367 河格
> `seaLevelMisclassified 4→0`、`topGap≥2 232→0`，最大相邻连续水面差 2.19→0.65 blocks；
> `(900,1024)` 接缝窗与 `(385,721)` 湖岸窗均 PASS（`(385,721)` 仍有 5 对 109.17→104.57 的
> 段边界瀑布，属下游向湖的单调跌水，非海平面误判）。`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 263；
> 本轮未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
>
> ⚠ **schema 264（2026-12-31 短河近水体过滤含海）**：用户指出 SCHEMA 262 的短河过滤“入海的河流
> 没算进去”。`DeterministicSkeleton.filterShortNearWater` 将距离掩码扩为 `lakeMask ∪ seaMask`：
> trace 总长度与到最近「湖格或海格」的块距都 ≤ `TerrainScale.RIVER_SHORT_NEAR_WATER_MAX_BLOCKS=64 blocks`
> 时整条移除（常量由 `RIVER_SHORT_NEAR_LAKE_MAX_BLOCKS` 改名）。入海短河嘴部邻海 ⇒ 海距 0，只要长度
> ≤64 blocks 即移除；近海短河同样生效。实测 region(1,1)（origin 416,416）`[SHORT-WATER] dropped=19`
> （原仅近湖 11，新增 8 条入海/近海短河）；邻区 origin(-96,416) dropped=1；`(385,721)` 定点窗 PASS。
> `SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 264；本轮未重出 1401² 标准图（最新候选仍 schema 259
> `47c4734c…`）。
>
> ⚠ **schema 265（2026-12-31 移除自由起伏两级域扭曲）**：用户目检 4096×4096 blocks 大陆预览图，
> 发现地形有明显“被扭曲带动”的带状现象。根因：SCHEMA 229 在 `V2InfiniteTerrain.freeReliefE`
> 加的两级域扭曲位移幅度（450wu=900 blocks / 130wu=260 blocks）相对波长（1500wu=3000 blocks /
> 450wu=900 blocks）过大，坐标映射被拉弯。修复：删除 `freeReliefE` 的两级 warp、
> `freeWarpX/freeWarpZ` 与 `FREE_WARP_*` 常量，自由起伏直接采样 6-octave fBm（参数不变）。
> 地形 B/P 产出变化，水文列缓存随地形失效；`SCHEMA_VERSION`/`MODEL_OUTPUT_VERSION` 升 265。
> 同口径重出 4096 预览图（`build/previewmap/elevation-265-1400.jpg`）确认带状扭曲消失。
> 本轮未重出 1401² 标准图（最新候选仍 schema 259 `47c4734c…`）。
>
> 同轮性能续（A 方案零产出并行预取）：`ShoreFloodBuilder.prefetchGround()` 在 `buildWetlandPools`
> 进入 Dijkstra 前用共享低优先级 `ForkJoinPool` 并行填充 `ground[]`（仅 `NaN` 槽，调用与串行
> `resolve` 完全相同的 `input.processHeightAtBlock`，每下标单写者）；默认线程数
> `min(8, max(2, cores/2))`，`-Dgeogenesis.wetlandGroundThreads=N` 可 A/B。产出逐位不变：
> FullChainProbe seed `9139912035078620160`、窗口 `2800,-269` 2×2、profile v2 同窗
> `cellHash=e17be8bfc6388514` 不变，冷启动 42.9s→29.7s，region(87,-9) `POOL-TIME resolve` 15.7s→3.8s。
> 诊断：`-Dgeogenesis.stageTiming=true` 打印 `[POOL-TIME]`/`[REGION-TIME]`。
>
> ⚠ **schema 266（2026-12-31 结构生成修复）**：① `StructurePlacementAdapter` 新增覆盖范围群系校验
> （每个 piece 中心+四角地表群系须属于 `structure.biomes()`，避免村庄等大结构跨出匹配群系斑块）；
> ② `applySurfaceStructureFoundations` 跳过与 FEATURES 阶段 `WaterSafeStructureManager` 相同判据命中
> 内陆水体的 start，避免整平底座后结构被整体跳过留下空平台；③ 多底座重叠区目标高度由“最大权重者
> 获胜”改为权重连续混合，修复相邻列在底座目标间跳变导致 `terrain_matching` 道路出现 2+ 格断崖。
> 仅应用层结构/底座/地物产出变化，水文列未变（`MODEL_OUTPUT_VERSION` 保持 265）；
> `PreviewCacheKeys.SCHEMA_VERSION=266`。
>
> ⚠ **schema 267（2026-12-31 统一单一气候源）**：删除 `applyBiomeClimateOverlay` 视觉专用气候，
> 将原 overlay 的纬度尺度（1000 wu）、湿度纬向降水廓线并入 `BaseWorldSampler.sample` 物理气候；
> 温度/湿度/降水同时驱动地形、风化/侵蚀、水文与群系/地表上色（`latitudeScale` 默认 6000→1000 wu）。
> `CellGenerator.sample`/`SurfaceColumn` 不再二次叠加气候；`PreviewCacheKeys.SCHEMA_VERSION=267`，
> `MODEL_OUTPUT_VERSION` 保持 265。地形/侵蚀/水文/生物群系与地表材质按统一气候重算。
> 同轮对齐 desert 群系与地表配色：只有温度 ≥ `ClimateThresholds.tempHot()` 的干热区落
> `minecraft:desert`（surface dry→sand/red_sand/terracotta，SOIL 草皮被抑制）；温凉干旱区落
> `plains`（HILLS→windswept_hills，coarse_dirt/草），避免草坡上生成沙漠村庄（参考 wegener
> ClimateZone 将 DESERT 与 TEMPERATE_STEPPE 按温度分开）。

- **现行标准图（2026-12-26 用户选定 A，取代 schema 119 旧图）**：中心 `(-540, 1137)`、
  seed `9139912035078620160`、r = 700、`-Dhydro.viaProvider=true`、配置 SHA `e04136b9…`；
  PNG `275f2b4f…`，sea 1822 / lake 184316 / river 47408 / dry 1729255（陆地 99.9%，chunks 8190，247.9s），
  河道分量 155 / 最大 6224 / 湖 52 / 海岸 216。元数据
  [`baseline-schema238-metadata-20261226.txt`](handoff/attachments/baseline-schema238-metadata-20261226.txt)。
  ⚠ SCHEMA 241 湿地积水坑形态修正后的新候选：lake 199415 / river 47408 / sea 1822、PNG `1ff7ce37…`
  （见 §二·补4 实测；用户实机认可前不改上述基线 PNG）。
  选址用 `runStandardViewSurveyProbe`（只看基底高度 B，仅用于选址、不作效果证据；对照板
  `build/standard-view/candidates-sheet.png`，备选 D `(860, 3237)`）。`ViewSpec.CENTER_X/Z` 已改 -540 / 1137。
  形态基线 `handoff/attachments/baseline-schema238-morphology-20261226.txt`（同窗 1401² blocks，`cellsSha=2a831cb3…`；
  注意其"河"含湿地浅水塘，不与河道格 47408 混比）；参考 PNG `handoff/attachments/baseline-schema238-A.png`；
  **一键对拍** `python tools/standard-view-check.py`（重出正典图比参考 SHA256，不同则打印分类计数/差异转移并出
  `build/standard-view/check-diff.png`；`--png x.png` 只比已有图）。
- **取证工具**：`runHydrologyEvidenceProbe`（可给焦点坐标：该格列计划、沿 x/z 的粗格剖面、±64 块中尺度图）、
  `runHydroVisualBaselineProbe`（水体形态指标 + Cell SHA）、`runStandardViewSurveyProbe`（标准图选址：
  基底地形概览 + 候选窗口陆地占比 / 起伏度）。
  ⚠ 读**实验路径**的旧探针清单见 `handoff/attachments/legacy-path-probes-20261226.txt`（`HydrologyExperimentEngine` /
  `HydrologyBlockCarver.carveColumnAt` 引用 64 个、`HydrologyPipeline.run` 直调 35 个、riverline 包 67 个；
  main 侧只命中注释、生产不调用；与生产同格可差 21 块 ⇒ 这些读数不能当游戏效果证据；门禁内 3 个在测组件契约）。

---

### 二·补3、河面岸顶约束（2026-12-26 起默认开）

> ⚠ 2026-12-29 schema 252 / 2026-12-30 schema 254：最高水方块改用最近整数顶面量化
> `floor(P+0.5)-1`（整数与原版 `y < level` 一致）；下文 `floor(surface)` 是 251 及以前的口径表述，
> 规则方块层关系在新口径下按 `ShoreFloodBuilder.top` 计算。

- **治什么**：河列水面来自 `STEP = 2 blocks` 粗格骨架 + 断面目标；块级水面常只比岸高 0.03~0.3 块
  （实测 0.027~0.284，个别 ~1.1），落块却是整块（`floor(surface)`）⇒ 邻格实心顶（`floor(ground)`）
  低一整块，河面顶层水块侧面整块外露（1 块高直立水墙）。实测标准图 A 河道窗 192² blocks（中心
  `(-184,1013)`，3725 个河格）：**70 对 / 最大 1 块**；seed 42 边境窗 96² blocks：15/74；
  seed 12345 湖窗：2/124。
- **实现**：`ModelHydrologyProvider.ShoreFloodBuilder.capRiverTops` 在 region 求解时对画布所有河格
  （`riverOf` = `seg.nearest().half > 0`）算一次，结果写进 `ShoreFloodTable.capAt`（与湖洪泛同表）；
  `decideColumn` 河列分支（`containedSurface` 之后、`RIVER_CROSS_SECTION` 之前）`surface = min(surface, cap)`。
  开关 `geogenesis.riverTopCap`（默认开，`=false` 为关闭臂），进 `EXPERIMENT_KEYS` / `ModelPolicyIdentity` /
  水文列磁盘缓存键 / 预览 `SCHEMA_VERSION`（239）。
- **规则**：河格整数水面 `T = floor(surface)`；4 邻中**干格**（非河/湖/海）的整块顶面 `floor(ground)`
  最小值 `minDry` 恰为 `T − 1` ⇒ 压到 `T − 1`（水面与岸齐平：水顶整块 y = T−1 与岸实心顶同层）。
  邻格是湖（基准湖/并入湖）且水面 ≥ T 时不压（否则把湖的干墙换成落差墙）；邻河 / 邻海不算干邻；
  贴 region 画布边（邻格未采样）不压。**只压 1 块差这一档**：`minDry ≤ T − 2`（崖边）不压，留给探针报出。
- **为什么不是“河岸并入”**：实测墙的干邻外侧全是 `T − 1` 的谷底平地（标准图 A 河道窗 70 对**可单步并入 0 对**）
  ——并入只会把墙往外挪一格，要真并入就得把整片谷底淹成 1 块水（就是已否决的闭合洪泛）。
- **边界带**：块由哪个 region 的 ctx 决定 ≠ 河段属哪个 region 的骨架 ⇒ 与“借来的湖”同源，
  `decideColumn` 邻区循环里同时借邻区表的 `capAt`（取最低）。seed 12345 湖窗 124 河格 / seed 42
  跨缝窗 115 河格 / 标准图 A 河道窗 3725 河格全部归零。**已知残留 1 对**：seed 42 边境窗
  `(-8267,-10383)` —— 同一河格两区口径不一致（邻区段目标水面 114.x 对 本区双线性 115.0，缝上既有问题），
  该窗口河格 74 < 200 不判河（湖照判）。⚠ 湿地浅水塘（`applyWetlandWater`）不是河列：`Cell.wetlandWater`
  标记，河段尺子排除；其自身墙面未纳入本规则。
- **实测**（落块口径尺子 `LakeShoreWallMetrics.measureRivers`，水面 = 发布 `riverSurfaceY`）：

  | 窗口 | 河格 | 河干墙 |
  |---|---|---|
  | 标准图 A 河道窗 192² blocks（中心 (-184,1013)） | 3725 | 70 对 → **0** |
  | seed 42 边境窗 96² blocks | 74 | 15 对 → 1（缝口径残留） |
  | seed 42 跨缝窗 96² blocks | 115 | 0 → 0 |
  | seed 12345 湖窗 192² blocks | 124 | 2 对 → 0 |

  关闭臂 `-Dgeogenesis.riverTopCap=false`：门禁探针 FAIL（`RIVER_TOP_CAP` 默认关即红 + stdA 河道窗 70 对）。
  湖墙（`measure`）四窗口保持 0。**正典图 A 默认臂逐字节不变**（`275f2b4f…`）——只改水面高度，
  河/湖/海掩码与等高线不动。region 求解墙钟：16 个 region 合计 178.84s → 179.67s（+0.5%，噪声级）。
- **守门**：`runLakeShoreWallProbe`（已在 `runWorldgenGate`）默认五窗口（schema 260 起加 `user-385-721`）；湖/河各自按格数下限判定
  （湖 ≥ 200 格才判湖、河 ≥ 200 格才判河；被判定水类的外露对必须为 0，任一窗口两水类都不达下限即红）；
  尺子自测负控 6 例（湖 4 + 河 2）。

---

### 二·补4、湿地积水坑（WETLAND_POOLS，2026-12-27 起默认开，SCHEMA 241）

**背景**：2026-12-23 的沼泽水潭是"水膜"（`applyWetlandWater`：逐列下挖 1~2 格、水面 =
floor(地)+0.9，无盆地/无水位）——用户实测指出它不是地形积水。2026-12-27 用户批准方案 A
（"水潭和湖泊同理，是密集、大小深浅不一的积水坑"；根因是旧实现没按现实沼泽成因落地）。

**现行实现（三段，缺一不可；下列数字为 2026-12-28 实测/常量记录，现值以代码常量为准）**：

1. **地形洼坑**（`BaseWorldSampler.wetlandHollow`，纯 Java 核心）：
   - 三个 `Frequency(Simplex(507/508/509))`，波长 20 / 10 / 5 wu（= 40 / 20 / 10 blocks），
     碗形 smoothstep 阈值 −0.10 / −0.25 / −0.25、宽 0.32 / 0.30 / 0.30，幅度
     4.2 / 2.4 / 1.5 blocks（叠加上限 8.1 blocks，再受海平面余量截断）⇒ 叠加后大小/深浅不一，坑缘收 0。
     ⚠ 2026-12-28 前是 16/8/3 wu（32/16/6 blocks）：3 wu 高频小坑天然尺度仅 1~2 blocks，
     会在侵蚀微起伏上产出大量单格水点（沼泽窗 411 分量 / P50 面积 2 blocks / 254 个 ≤2 格），已移除。
   - 湿地带闸门：16 wu（=32 blocks）粗格双线性 `sample().wetland` → `smoothstep(0.05, 0.30)`。
   - **坡度闸门**（同场）：基础 B 高度 ±2 wu 差分测坡度（blocks/block），≤0.22 满幅、≥0.50 收 0
     （坡地坑一侧敞开，会与低处河/海成落差墙/干墙）。
   - 坑底不低过海平面：洼深 ≤ `height(x,z) − seaLevelY − 1.5`。
   - 开关 `-Dgeogenesis.wetlandPools=false`（默认开）为关闭臂；`ProcessContext.wetlandHollow` 暴露。

2. **水位/地形分离原则**（★ 本批关键）：
   - `ProcessModelTerrainInput.processHeightAtBlock` / `pipelineHeightAtBlock` **不吃洼深**
     （= 原始 P 侵蚀高度）⇒ 现有河网/湖面/岸线/湖岸贴岸扩张/河面岸顶约束的几何**逐位保持基线**；
     `deltaSha` 保持 `e6ee1b9f…` 不变。`ModelTerrainInput.wetlandHollowAtBlock` 单独提供洼深。
   - `CellGenerator.applyTileDelta` / `erodedHeight` 也不减洼深（基线诊断/侵蚀资产不变）。

3. **块级逃逸高程积水**（`ModelHydrologyProvider.ShoreFloodBuilder#buildWetlandPools`，region 级一次算）：
   - 画布 = 粗格窗口（`nx × STEP`，region ± HALO=96 blocks），块级数组：`ground = eroded − hollow`。
   - 出口种子（固定水体不降）：海 = 海平面；河 = 落块水面整数顶（`riverTop`/capRiverTops 同式 `solid`）；
     粗格湖块（SOURCE/JOINED）= 湖面；画布边 = 该块地面。
   - minimax Dijkstra：`L[v] = max(L[u], ground[v])`（按 L 升序，索引堆）。
   - 水格：先取 `hollow >= 0.5 blocks`（`POOL_SEED_MIN_HOLLOW`）且 `ground < L` 的洼内格作种子
     （浅洼边缘只随盆地扩张成水，不单独起水点），再沿同 L（±1e-6）且 `ground < L` 的四邻扩到整个盆地
     （非洼低格一并湿，不留低于水面的干邻壁）；烘进 `ShoreFloodTable.poolAt`（新增 poolKeys/poolLevels）。
   - **水安全取消**（`poolCancel` → 表 `blockedKeys`，决定列 `hollowBlockedAt`）：
     ① 积水坑组分若紧贴顶面 ≠ 自身顶面的固定水体（更高会造落差墙 / 更低会泄高水）⇒ 整组分取消；
     ② 干格若洼深把地面压到 < 邻接固定水体顶面（或更高积水坑顶面）⇒ 取消该格洼深；
     ③ 组分含本 region 边界行列外格 ⇒ 取消（边界外由邻区裁决，两侧粗格湖源/河段可能不同；
        另：近边界只借邻区表的"取消"标志 `borrowedBlocked`，**不借水位**——邻区粗格湖源/湖面不同，
        借低水位会在基线湖旁造落差墙）；
     ④ 干格 4 邻粗格 `p.channel()`/`p.lake()` 为真（`coarseWaterAdjacent`）⇒ 不施加洼深；
     ⑤ 积水坑连通分量面积 < 4 blocks（`POOL_MIN_AREA`）⇒ 整组分取消（1~3 格孤立水点不成潭）。
   - 发布：`decideColumn` 在湖列之后、河道之前：`!hollowBlocked && half<=0 && eroded>=sea` 时查 `poolAt`，
     有值且 `ground = eroded − hollow < poolSurf − eps` ⇒ `ColumnPlan.pool`（`carved = -∞` 哨兵，
     `applyLakeMorphology` 跳过；`depth = hollow` 经 `publishColumn` → `column.erosion` →
     `applyLakeColumn` 的 `height -= erosion` 得吃洼深的真实地面）。普通列 `ColumnPlan.plain` 新增
     `groundDrop`（同样的 hollow，经 `column.erosion` 落到 `applyRiverColumn`，被取消/海面/粗格水邻时为 0）。
   - 湖/河列优先级不变：湖列、河列、海面永不被池覆盖；池只出现在非湖非河非海的陆地块。

**旧实现删除**：`GeoGenesisTerrain.applyWetlandWater` / `writeWetlandSurface`、`Cell.wetlandWater`
（`LakeShoreWallMetrics.river()` 恢复为非湖非海 riverType!=0 且 wet）；`PreviewCacheKeys.SCHEMA_VERSION`
241。`ModelPolicyIdentity`/`EXPERIMENT_KEYS` 登记 `geogenesis.wetlandPools`。

**实测（2026-12-28）**：
- `runErosionDeltaHashProbe`：`deltaSha=e6ee1b9fc8e27bec50fbdb657a30d78aea4ccb5d1e70a24615c2083f5c5f87b2`（不变）。
- 形态对拍（seed `9139912035078620160`，中心 `(-300,850)`，192² blocks，region 内部无边界取消）：
  旧 `16/8/3 wu` 方案全窗湖/坑 7151 格、431 分量、面积 P50=2 blocks / P90=11 / 最大 5132、1~2 格散点 254
  （`wetland>=0.03` 内 411 分量 / P50=2 / 240 个 ≤2 格、均深 0.96 blocks）；
  新 `20/10/5 wu` + 最小种子/面积方案全窗 7221 格、95 分量、P50=11 / P90=62 / 最大 4959、1~2 格散点 0
  （分量直方图 3-5 / 6-15 / 16-31 / 32-63 / 64-255 / >=256 = 17 / 45 / 13 / 11 / 8 / 1）、均深 1.03 blocks / max 4.74；
  总水面积基本持平，单格噪点清除。
- `runLakeShoreWallProbe`：
  - 默认四窗（lake-12345 / border-42 / seam-42 / stdA-riv）**PASS**（墙 0/0）；
  - 沼泽内窗（中心 `(-300,850)`，192² blocks）：湖 7221 格 墙 0/0、河 1978 格 墙 0/0，**OK**；
  - 原沼泽跨区窗（中心 `(-1048,-88)`，192² blocks，跨 region 边界 x=-1024）：湖 8808 格 墙 0/0；
    河 552 格 干墙 3/4（与关闭臂基线相同、非本改动引入；该窗口历史上就不作为门禁窗）。
- 正典图 A 重出（`runCanonicalViewProbe -Dhydro.viaProvider=true`，同一 seed/中心/配置）：
  river **47408**、sea **1822** 与基线逐数不变；lake **199415** vs 基线 184316（+15099，全部为
  新 lake 块，dry 同步 −15099）；PNG `1ff7ce37…`（`275f2b4f…` 的差异仅来自湿地池，待用户实机认可
  后可作为新基线；`tools/standard-view-check.py --png` 可复现差异图）。
- 全量门禁（2026-12-28）：`runFullGate` **PASS**（39m34s，60 tasks）——
  `runWorldgenGate`（含 `verifyBaseCore`、`runBiomeFormProbe`、`runConfigKeyGuardProbe`、`runLakeShoreWallProbe` 等）、
  `runMcRuntimeGate`（`ALL CHECKS PASS`，lakeShore water=2040 exposed=0，chunks failed=0）、
  `runConfigEffectProbeAll`（`ALL PASS`）；`PreviewCacheKeys.SCHEMA_VERSION=241`（探针 `schema=241`）。
  另 `runTreeConnectivityProbe`（trees=384 / isolatedBlocks=0 / badLeafDistance=0）与 `runTree3DProbe` PASS。
- 已知口径：跨 region 边界/贴边界行列的积水坑组分被取消（避免与邻区粗格湖源/河段错位）；每个
  region 内部（除 1 块边行）照常生成，因此湿地恰好跨区时边界带无坑。

### 二·补5、灌水列整数水块对齐（2026-12-28，SCHEMA 246）

**现象**：河道/湖/积水坑中出现与水面齐平的干梁（用户截图 `(-1023, 93, 982)`），连续地面明明低于水面，却落 0 格水。

**根因**：`applyLakeColumn` 已把湖/池床压到水面下，但随后 `depositSediment` 把床高加回上限
`waterSurfaceY - 0.75`。当水面为 `N.小数值`（如 88.8）、床被抬到 88.05 时，`floor(床)=88=floor(水面)`，
列发布只按整数层比较 ⇒ 水柱 `(surfaceY, waterTopY]` 为空。该窗实测 787 列，全部是同整数层（`sameFloor`）的
lake/pool 列，不是河列。

**修法**：在 `depositSediment` **之后**调用 `GeoGenesisTerrain.alignFloodedWaterColumns(cells)`：凡
`riverType != 0`、连续 `height < spill`、且 `height >= floor(spill) - 1e-9` 的列，把床压到
`min(spill - 0.75, floor(spill) - 1e-9)`，保证 `floor(height) < floor(spill)`。只改床高，不改 `riverType`/水位/掩码。

**验证**：
- `ProductionSurfaceProbe` 同窗（完整 `getChunkCells` + 水文写回 + `SurfaceColumnWater`）：
  `unfillableWaterCols 787 → 0`，实际水柱 `3549 → 4336`（+787），`WATER_BED` 同步 1:1。
- `runMcRuntimeGate`（SCHEMA 247）：`waterPlanned=66 waterTopOk=59 waterTopBad=0 waterTopStructure=7`；
  7 列均为村庄道路 `dirt_path` 覆盖水顶（结构在 terrain 之后生成，属结构覆盖，单列统计），
  非结构覆盖的水顶缺口为 0；两个湖岸附加窗 `lakeShore waterBlocks=2000 exposedSides=0`。
- 旧存档已生成区块不重算；新世界/未探索区块生效。

### 二·补6、湿地水潭群系同源与湖泊缺失取证（2026-12-28，SCHEMA 248）

**湿地水潭不跟沼泽群系**：旧 `wetlandPoolGate` 用 `smoothstep(0.05, 0.30, wetland)`，而沼泽群系
`BiomeClassifier.wetlandVariant` 阈值是 `wetland >= 0.03`，两套阈值/粗格二次采样错位 ⇒ 群系是沼泽
但无水潭（实测某湿地窗 `wetland>=0.03` 占 66.7%，其中仅 12.2% 成湖/坑）。现由
`BaseWorldSampler.WETLAND_BIOME_THRESHOLD = 0.03` 单一定义，群系与积水坑闸门共用，闸门
`smoothstep(0.03, 0.15, w)`（群系边缘起浅坑、核心满幅成潭）；16wu 粗格双线性保留。

**湖泊缺失取证（用户反馈“四周最低谷没有湖”）**：
- `LakeWaterBalance.Result` 增 `dryDepth/dryArea/dryBalance/dryPlaya`；`[HYDRO-MODEL]` 区域日志追加
  `dryWhy=[depth=… area=… balance=… playa=…]`。
- 已知坐标窗 `(-1023,982)` 周边（128² blocks）实测：33 个封闭洼地只有 2 个有湖；所有 `dry` 均为
  `depth`（`area/balance/playa=0`）；两个“深度≥1、面积≥11 但无湖”的洼地都落在河道上
  （中心 `(-1057,958)` 面积 79 深 1.31；`(-1003,976)` 面积 33 深 1.52，低点 `riverType=1`），其余为
  0.05~0.8 blocks 浅洼。
- ~~修法（保守）：…把湖水位抬到 `lowest + MIN_VISIBLE_DEPTH`~~ —— **2026-12-28 已在 SCHEMA 249 撤回**：
  该兜底绕过水量平衡，会把河流来水不足的湖强行放大，违反「湖泊必须有河流汇入、湖面由河流大小/条数决定」，
  见 §二·补7。
- 新增诊断 `runMissingLakeAuditProbe -PprobeArgs="seed,cx,cz,size"`：只读生产 `Cell` +
  priority-flood 列无湖洼地（中心/面积/最大深度/是否落在 `riverType=1`/`lakeMask`）。

### 二·补7、湖泊规则纠偏：必须有河流汇入、湖面由河道来水决定（2026-12-28，SCHEMA 249）

**用户口径（2026-12-28 实机纠正）**：湖泊不能随便判定，必须有河流汇入，并根据河流大小和条数决定湖泊
填水区域；湖泊不能与河流脱离，不能另搞独立造湖。

**根因（两处旧口径 + 本轮错误兜底）**：
1. `HydrologyPipeline.buildDischarge` 的入湖账本 `capture` 旧写法给盆地内**每格**计入 `localRunoff`
   （`captureOut[k]=localRunoff*runoffWeight`）⇒ 没有河流汇入的封闭洼地也有 inflow，按
   `solveLevel` 就能算出湖面；这是“独立湖/湖与河脱离”的主来源。
2. `LakeWaterBalance.assumeFullWhenUnfed=true` 把无来水盆地直接按鞍口满湖发布。
3. SCHEMA 248 加的「实际湖深不足 1 block 抬到最低可见深度」兜底绕过水量平衡，会放大来水不足的湖，
   **已撤回**。

**改法**：
- `capture` 只统计**盆地外河道格**（`res.channel()[c]` 为真）流向盆地（`parent[c]` 为盆地内格）的
  `res.discharge()[c]`；自环回灌扣除逻辑保留；盆地内本地径流不再计入湖来水。
- 生产 `HydrologyPipeline` 构造 `LakeWaterBalance` 时 `.assumeFullWhenUnfed(false)`：无河流来水 ⇒
  `fed=false` ⇒ `solveLevel(inflow=0)` 判干（区域日志 `dryWhy.balance` 计数）。
- 有河流来水时仍走原 `solveLevel`：`requiredArea = inflow / (evaporation × cellArea)`，水位按
  `bed <= level` 抬到所需面积；**来水越大/汇入河道条数越多（流量求和）⇒ 湖面越大**，不额外造湖。
- `LakeWaterBalance` 保留原 `MIN_VISIBLE_DEPTH` 盆地潜力过滤，不再对实际水位做任何抬高。

**验证**：截图坐标周边（seed `9139912035078620160`，center `(-920,1000)`，192² blocks）改后仍有 2 个湖
（66 格中心 `(-1013,978)`、38 格中心 `(-884,975)`），分别有 8/5 个相邻河道格且河面同层；区域日志
`dryWhy=[depth=.. area=0 balance=4..9 playa=..]`，无河来水洼地由 `balance` 判干。

---

## 三、★★ 铁律：预览必须等于游戏

**用户核心要求**：「渲染出图必须和游戏实机一样」。

**历史教训**：此前预览探针（`CanonicalViewProbe`）**直接调 `HydrologyPipeline.run`（单窗口）**，
而游戏走 `ModelHydrologyProvider`（**按 region 分次求解再拼接**）
⇒ 两条完全不同的执行模型 ⇒ 用户反复发现"图上有的、游戏里没有"。

**⇒ 现行做法**：预览必须走**生产 provider**：

```bash
# 正典规格图（1401×1401）走生产路径 —— 产出的图 = 游戏会落的水
gradlew runCanonicalViewProbe -Dhydro.viaProvider=true -Dgeogenesis.inlandResolved=true
```

**判据也必须与游戏落块层逐字一致**（`GeoGenesisGenerator:781`）：

```
湖 = column.lakePlan()
河 = column.fillWater() && column.waterSurfaceY() > column.carvedGroundY()
```

⚠ **不要用 `erosion() > 0` 判河道** —— `erosion()` 在 legacy 链含**整个河谷**
（河床+岸坡+谷壁），实测会虚报（9.86% vs 真实 3.06%）。

---

## 四、★ 正典规格（定稿，勿改）

| 参数 | 值 | 说明 |
| --- | --- | --- |
| `radius` | **700** | ⇒ 1401×1401 |
| `step` | **1** | 1 像素 = 1 方块 |
| `seed` | `9139912035078620160` |  |
| 中心 | `(-540, 1137)` | 2026-12-26 改（旧 `(-140, 137)`） |
| 底图 | 无光照等高线 | **hillshade 会把谷画成脊**（已误判两次） |
| 色标 | 固定（`ViewSpec.BAND_BASE/BAND_BLOCKS`） | 跨图可比 |

**唯一来源**：`diagnostics/.../model/ViewSpec.java`。
`ViewSpec.assertCanonicalRadius` 会硬断言 —— 传错半径的图**不可与正典图互相印证**。

> **2026-12-26**：中心由 `(-140, 137)` 改为 `(-540, 1137)`（用户从 4 个候选中选定 A；旧中心在 V2 地形下约
> 54.5% 是海，旧标准图不可复现）。现行基准与统计见 §二·补2「现行标准图」与
> `handoff/attachments/baseline-schema238-metadata-20261226.txt`。

---

## 五、参考项目：四家一致的答案（★ 重要）

`参考/hydrology/` 下四个项目**全部不需要跨区水量传递**，做法一致：

| 项目 | 单元尺寸 | 保证"任意位置单独查询都连续"的机制 | 跨区传水 |
| --- | --- | --- | --- |
| **FTF** | \~12000 格 | 边界按构造落在**海里**（edge 函数边框恒 0） | **无** |
| **PL-RGA** | \~6667 单位 | `border_safe`/`lake_safe`：河/湖被挡在离边界 margin 外 | **无** |
| **DW** | **640 格（与我们同）** | **共享锚点**：本区汇点 = 邻区源点（同种子公式 ⇒ 逐位相同） | **无** |
| **Streams** | 8×8 区块 | 接口水位 = **海平面常数** + 固定截面表；下游**复制**上游截面 | **无** |

**共同点**：

1. **水位是【局部量】**（位置纯函数 / 出口高 + 固定比降 / 常数），**不是流域累积量**
2. **单元尺寸 ≥ 流域尺度**（否则边界落在陆地上 ⇒ 照抄会直接得到"边界断河"）

### 核实状态（2026-10-09，逐条回源码验证过）

| 断言 | 证据 |
| --- | --- |
| DW `REGION_SIZE=640` | `HydrologyManager.txt:3`（山地河 `:9` = 256） |
| **DW 零汇流累积** | 全仓搜 `accum\|discharge\|catchment\|watershed` ⇒ **命中 0 文件** |
| PL-RGA `border_safe`/`lake_safe` | `flat_infinite/src/terrain.cpp:319-320`，`border_margin = border_margin × plate_scale` |
| PL-RGA 河道不离 plate | `config.hpp:14` 注释原文 "so river channels never leave their plate"；`river_border_distance=100`（`:63`）、`river_lake_radius=150`（`:65`） |
| Streams 主干水位 = 海平面 | `Segment.scala:27` `lazy val surfaceLevel: BlockY = generator.minSurfaceLevel` |
| FTF 边框 edge 恒 0 | `EdgeFunction` 的 `DISTANCE_2_DIV`（`distance2 - 1.0`）⇒ 边框处 `distance==distance2` ⇒ 值 0 |

**对我们的启示**：

- **★ 骨架必须确定性、与窗口无关**（§〇②）—— 这是用户的硬需求（无限世界）。
  DW 的**共享锚点**是直接可借鉴的正解：本区汇点 = 邻区源点（同种子公式 ⇒ 逐位相同）。
- legacy 链**已有**跨区机制（`sampleAll` 3×3 邻区 + `OutletSeed`），与 DW/Streams 同源
  ⇒ 这是 **model 链（升级版）必须继承的既有优点**（§〇③），不是"legacy 的专利"
- model 链**丢了这两个机制**（只用本区、内陆窗口失效）⇒ 这是"进实机就断"的根因
- **湖水位局部化**：DW/Streams 干脆不做物理湖；我们保留物理湖（但要解决其窗口依赖）

---

- **§六** · 历史 —— 2026-10-07~09 本轮改动：已修真 bug、断流归因、诊断旋钮、验收基线 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §六
- **§六b** · 历史 —— 2026-10-10 确定性骨架 + 三项形态修复的量化记录 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §六b
- **§六c** · 历史 —— 2026-10-10 深夜两处伪影的定性与修复，含有界粒子代价 → `_archive/hydrology/HYDROLOGY-history-20261028.md` §六c

## 七、接手须知（血泪教训）

1. **修任何水文问题前，先跑 `-Dhydro.viaProvider=true` 出图** ——
   否则你看到的不是游戏会落的水。
2. **不要用"湖面积占比"对比不同窗口的图** —— 湖量随窗口大小变化（物理量本就依赖流域）。
   有意义的判据是**覆盖率/精确率**（见 §六基线表）。
3. **出图半径是硬断言** —— `ProductionViewProbe` 传非正典半径会**直接抛异常**
   （因为我在同一轮里重复用 `r=300` 与用户的 `r=700` 参照图对比，被用户两次指出）。
   确需小窗探索：`-Dhydro.allowNonCanonicalRadius=true`。
   ⚠ 2026-11-06：该探针已归档到 `_archive/old-tile-pipeline/`，但**这条口径仍然有效** ——
   换成任何出图工具同理，非正典半径的图不能与 `r=700` 参照图直接对比。
4. **判据必须与游戏落块层逐字一致**（§三）。
5. **"平行线"是地形冲沟，不是缺陷** —— 项目已多处记录
   （`CenterlineCrossSectionProbe:155`「用户已确认是地形正确形态，不得判失败」）。
6. **不要用"跨区一致性"当验收口径，除非比较窗口【边界带】**
   —— 我写过一个探针比较两窗口重叠区，但两中心只差 120 块、半径 252
   ⇒ 重叠区全在窗口深处、本来就一致 ⇒ 对照组与实验组结果无差别（0.00% vs 0.05%），
   **验收无效**。（原提交的 1456/1458 比较的是 `margin=320` 的边界带。）
7. **改地形/水文产出必须升 `PreviewDisplay.CACHE_SCHEMA_VERSION`**。
8. **`docs/` 已受版本保护（`.gitignore` 仅忽略 `docs/_local-legacy/` 与 `参考/`）** ⇒ 新文档按 `docs/README.md` 登记入库。
9. **判断水边现象必须用尺子并沿链路取证，不能只看渲染图**（2026-12-26 用户纠正）——
   大湖成团、暗带、无河等首先是地形、门限、设计宽度的结果；先沿
   地形 → 侵蚀 → 水文求解 → 列发布 → Cell → 落块逐段查证（`runHydrologyEvidenceProbe`），再下结论。
   量湖岸水墙一律用 `LakeShoreWallMetrics` 的定义（每个湖格用**自己的**水面；干墙 + 落差墙）——
   把多水位连通分量当单平面湖去量岸会得到假数字。改 `buildShoreFlood` / `decideColumn` 的湖判定后
   必跑 `runLakeShoreWallProbe`。

---

*本文为水文系统的唯一事实来源。历史文档见 `_archive/hydrology/`（只读，仅供考古）。*
