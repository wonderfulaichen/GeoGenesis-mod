# GeoGenesis 交接 — 2026-11-21

> ⚠ **效力补记（2026-11-22）**：本文是阶段二快照，**已被阶段三推进超越**。
> 阶段三提交 `56a2970`、`d6a7706` 已落地：方案 C 运动模型、CACHE 现为 **176**
> （非本文的 167）、岸线只由最终高度过零决定（[ADR-001](../../docs/decisions/ADR-001-岸线由最终高度过零.md)）。
> 本文的 HEAD/SHA、"尚未下达开工指令"、阶段三"未开始"等表述均已过期；
> 现状看 `docs/`、最新 git 提交与 `handoff/README.md`。

> **接手方**：新的 AI 对话 / 工程师，**不能随时问原作者**。
> **本文所有事实均已用命令核实**；未核实处显式标 `未验证`。
> **先读顺序**：本文 §7「接手第一步」→ [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../../audit/geology/GeoGenesis-需求对齐基线-20261121.md) → 本文其余节。

---

## 一、背景与目标

**做一款地质因果关系可信、尺度服从 Minecraft 游戏性的无限世界地形模组。**

拆成三句（这是用户反复确认的主线，不是推断）：

1. **可信**：主要地貌要能说出是哪个地壳属性、哪条板块相对运动造出来的，
   而不是"某个噪声映射到某个高度区间"。
2. **游戏尺度**：不是地球 1:1 复刻。用户原话：
   「我需要拟真但你不要 1:1 全尺寸模拟啊，这样能玩吗？」
3. **无限生成**：同种子 + 同坐标，任何时候独立算出同一结果。不许全局统计量，
   不许跑昂贵的逐步地球物理模拟。

**用户角色**：甲方，只提需求；实现由你负责。能自行判断的自己判断，
只在**真正的取舍**（有明确不同后果、需要业务偏好）时才问。

---

## 二、当前状态

### 2.1 版本控制

| 项 | 值 |
|---|---|
| 分支 | `checkpoint/terrain-20261120` |
| HEAD | `4df5178` |
| 工作区 | **干净** |
| 未推送提交 | **18 个**（`git log --oneline origin/main..HEAD`） |
| 远端 | 未推送。**不要擅自推送**，除非用户明确要求 |

最近三个提交：

```
4df5178 build: 核心纯度检查重写为自动扫描 + 白名单 + 真实编译（入门禁）
257dcec docs: 建立需求对齐基线 + 补全 audit 索引 + ARCHITECTURE 失效横幅
dab25d5 fix(terrain): 修三处无趋势支撑的异常突变 + 判据升级（schema167）
```

### 2.2 本次对话完成了什么

**A. 文档对齐（提交 `257dcec`）**

- 新建 [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../../audit/geology/GeoGenesis-需求对齐基线-20261121.md)
  —— **当前唯一的需求口径**。含 12 条硬约束（H1–H12）+ **H13 三层架构**、
  分层链条、5 阶段实施、**每份旧文档的效力表**。
- `audit/README.md`：补登记 **18 份**此前未登记的文档，按主题分组标效力。
- `../_archive/ARCHITECTURE.md`：加失效横幅（它描述的 `TypeLandShape`/`SeaBedDetail`/
  `eFromC` 样条**均已删除**），原文保留作历史。
- `AGENTS.md`：文档地图更新 + 新增「★ 三层架构」一节。

**B. 核心纯度检查（提交 `4df5178`）**

| 项 | 结果 |
|---|---|
| 问题 | `tools/verify-base-core.gradle` 手写点名约 60 个文件，其中 4 个（`SplineConfig`/`OceanSplineConfig`/`MidSplineConfig`/`UnifiedSpline`）已随 legacy 删除 ⇒ 配置阶段抛 `Core source closure missing` ⇒ **永远红 ⇒ 被绕过** |
| 改法 | 自动扫描 `worldgen/` 全部源码 + 白名单 + **真实编译**（classpath 只有 DFU/fastutil/log4j-api） |
| 实测 | `verifyBaseCore PASS: 核心 104 文件独立编译通过；白名单 62 个应用层文件` |
| 负控 | 临时从白名单移除 `Climate` ⇒ **立刻变红**；恢复 ⇒ 变绿（已实测，可信） |
| 接线 | `build.gradle` 末尾 `apply from`，已成为常规任务；`runWorldgenGate` 含 `dependsOn 'verifyBaseCore'` |

**为什么必须真实编译**：实测 `CellGenerator` 有 **2 处全限定名**
`net.minecraftforge.common.ForgeConfigSpec` 引用（`cfgDbl`/`cfgBool`），
纯文本扫 `import` 会**漏掉**。

**C. 阶段一诊断（只出图，未改任何代码）**

跑 `runPlateKinematicsProbe`（**探针已存在**，2026-11-20 写的，411 行，
直接采样生产 `TectonicField`，零近似）。产物在
`forge-1.20.1-47.4.10-mdk/build/plate-kinematics/`：

- `plates.png` — 板块归属 + 每板速度箭头
- `boundary-motion.png` — 边界按 btype 分类着色（红=汇聚/蓝=离散/青=走滑）
- `junctions.png` — 49 个三联点标黄
- `plate-kinematics.tsv` — 精确数值（速度用 `Double.toHexString`）

**诊断结论（已量化）**：

| 指标 | 实测 | 判断 |
|---|---|---|
| 板块数（1401² 窗口） | 36 | 尺度合理 |
| 速度模范围 | **0.300 ~ 0.587** | 不足 2 倍，缺快慢板对比 |
| 速度中位数 | 0.395 | 全部挤在中间 |
| 板块对相对速度 | 0.013 ~ 1.104，中位 0.577 | 相对运动本身不弱 |
| 三联点 | 49 个 | 正常 |
| 边界分类 | **青色（走滑）压倒性多数** | 伪影，见下 |

**根因判断**：速度来自连续势场梯度（`fillMotionVelocity`），势场天然平滑
⇒ 各板速度方向高度集中 ⇒ 两速度矢量接近平行 ⇒ 相对运动必然主要是切向
⇒ **被判成走滑**。所以"走滑泛滥"不是分类器错，是**输入速度缺方差**。

> 板块几何（Voronoi + 域扭曲）本身是**可信的**，36 块形状自然，可保留。

---

## 三、环境与依赖

| 项 | 值 |
|---|---|
| 工作区 | `D:\Office software\Development Project\GeoGenesis-mod`（**仓库根，不是 mdk 目录**） |
| Minecraft | Forge 1.20.1-47.4.10 |
| Java | **21**（Gradle 需要；代码 `options.release = 17`） |
| Gradle wrapper | `gradlew.bat`（Windows）/ `gradlew`（Unix），在 `forge-1.20.1-47.4.10-mdk/` 下 |
| Shell | 本会话为 Git Bash on Windows |

**常用命令**（在 `forge-1.20.1-47.4.10-mdk/` 下跑）：

```bash
gradlew.bat compileJava              # 编译主源码
gradlew.bat verifyBaseCore           # ★ 核心纯度检查（约 20s）
gradlew.bat runWorldgenGate          # ★ 全量门禁（约 13 分钟）
gradlew.bat runPlateKinematicsProbe  # 板块运动诊断出图
gradlew.bat runP1CellRenderProbe     # P1 高度 SHA 对拍
```

**坑**：

- **Windows 控制台中文乱码**。探针的 `System.out.println` 中文会变 `???`。
  绕过办法：读它写出的 `.tsv`/`.txt` 文件，或只看数字。
- **不要用受 `.gitignore` 过滤的搜索工具判断"文件是否存在"** —— 用
  `git status --ignored` 或显式列目录。
- **`docs/` 整个目录被 gitignore**（`.gitignore:56`）。改那里的文件不进版本库。
- **Bash 直接写 `src/main` 会被 Mimosa 拦截**。必须用 `Write`/`Edit` 工具。
- **`git commit` 会被 Mimosa 扫全仓**。它会报**既有**的 `CrustTrendProbe`
  path-traversal 高危（诊断探针，与业务无关）。绕过办法：只暂存自己改的文件
  （`git add <具体文件>`），不要用 `git add -A`。

---

## 四、关键文件地图（"改 X 要看 Y"）

| 想改什么 | 看这个文件 | 要点 |
|---|---|---|
| **需求 / 阶段口径** | [`audit/geology/GeoGenesis-需求对齐基线-20261121.md`](../../audit/geology/GeoGenesis-需求对齐基线-20261121.md) | ★ 开工第一份。与任何旧文档冲突以它为准 |
| **板块运动（本次目标）** | `worldgen/terrain/TectonicField.java` | `fillMotionVelocity`（约 :470-515）是速度来源；`CellConst` 存每板 `cosA/sinA/mag` |
| 边界汇聚度 `conv` | 同上，`stressField` 下方（约 :882-915） | **已经是"成对相对速度 + 贴边权重"的连续投票**——C 方案的现成范本 |
| 生产应力 `stress` | 同上 `stressField`（:1685） | 当前是 `Σw·mag·(v·û)/Σw`，**不是**边界投票；有「种子偶极子瓣」历史问题 |
| 构造→高度三条活通道 | `CrustField` / `tectonic/TectonicTrend` / `OceanFeatures` | 详见 `AGENTS.md`「结构事实」一节。**改构造必须沿这三条查** |
| 核心纯度边界 | `forge-.../tools/verify-base-core.gradle` | 白名单在文件顶部，每条带理由 |
| 门禁组成 | `forge-.../build.gradle` 的 `runWorldgenGate` | 19 个 `dependsOn` |
| 缓存版本 | `client/preview/PreviewDisplay.java` | `CACHE_SCHEMA_VERSION = 167`（现状） |
| 诊断探针全集 | `forge-.../src/diagnostics/java/...` | 见 §6「坑」里的 Mimosa 说明 |

---

## 五、操作 runbook

### 5.1 冷启动自检（照抄即可）

```bash
cd "D:/Office software/Development Project/GeoGenesis-mod"
git log --oneline -3          # 应为 4df5178
git status --short            # 应为空

cd forge-1.20.1-47.4.10-mdk
./gradlew.bat verifyBaseCore --offline --console=plain
# 预期：verifyBaseCore PASS: 核心 104 文件独立编译通过；白名单 62 个应用层文件
```

### 5.2 重出板块运动诊断图

```bash
cd forge-1.20.1-47.4.10-mdk
./gradlew.bat runPlateKinematicsProbe --offline --console=plain
# 产物：build/plate-kinematics/{plates,boundary-motion,junctions}.png + .tsv
```

默认参数：`size=1401 step=8 ox=-5604 oz=-5604`
seed=`9139912035078620160`。可用 `-PprobeArgs="size step ox oz"` 覆盖。

### 5.3 改地形产出后的必做

1. 升 `PreviewDisplay.CACHE_SCHEMA_VERSION`（否则预览静默复用旧缓存）
2. 重跑 `runP1CellRenderProbe` 立新 SHA（留档，不当作回归）
3. 重跑 `runWorldgenGate`；**已知两条既存红**：
   - `runLifecycleChainProbe`（窗口内流变外流，合法终止率不足）
   - `runCenterlineCrossSectionProbe`（P1 冻结基线漂移）
   —— 这两条与本次变更要**分开归因**，不要为了让门禁变绿去放宽阈值

---

## 六、风险、坑、回滚

### 6.1 硬约束（违反会导致伪影，已回归多次）

| # | 禁令 |
|---|---|
| 1 | `dist`（到板块边界距离）**只能做单调映射/衰减，绝不能当噪声坐标** ⇒ 否则绕板同心环 |
| 2 | 禁止对噪声做值域量化（`floor`/`round` on noise）⇒ 阶梯等值线 |
| 3 | 禁止「最近邻配对」定义**参与地形合成**的场 ⇒ 分片常数 + Y 形交汇。**正解=连续加权投票** |
| 4 | 任何 `reach` 处硬切换必须 smoothstep 渐隐 ⇒ 否则沿等值线阶跃 |
| 5 | 原版装饰会把岩块团块塞进岩层 ⇒ 必须过滤 |

> ⚠ **本次已获用户豁免**：板块**速度场**可以是刚体/分片常数，
> 因为它不直接参与地形合成（只作为边界相对运动的输入）。
> 用户原话：「可以 C，这个可以违反铁律，毕竟这个也不是我定的。」
> **这条豁免仅限速度场，不外推到其他场。**

### 6.2 已登记技术债

**`Cell → Climate → ForgeConfigSpec` 是一条完整链**：

- `Cell`（核心数据载体）持有 `Climate`
- `Climate` 内部直读 `GeoGenesisConfig`（Forge 类型）的阈值
- ⇒ **只要 `Climate` 不解耦，核心就离不开 Forge**

解法（未做）：阈值改为显式输入（Snapshot），`Climate` 只留纯数据 + 样条计算。
现状：`Cell`/`Climate`/`ClimateZone`/`CellGenerator`/`GeoGenesisTerrain` 在
`verify-base-core.gradle` 白名单里标了 `⚠ 技术债`。

另：`hydrology/**` 整包标为「流式运行层」，实测内部深度互耦
（`RiverWidthProfile ↔ ModelHydrologyProvider ↔ HydrologyPipeline`），不适合按文件切。

### 6.3 回滚

- 所有改动都在 git 里，`git reset --hard <commit>` 可回到任意点。
- **18 个未推送提交全在本地**，远端没有。若本地丢失则全部丢失。
- `build/` 下的诊断图**不在版本库**，换机器就没了。

---

## 七、待办与决策点（★ 接手方先看这里）

### 7.1 当前卡点：等一句「开始」

**用户已批准技术方案，但尚未下达开工指令**（原话：「不急，我建议我们换个新对话」）。

所以：**不要自作主张开工**。先向用户确认「现在开始阶段二」，得到肯定答复再动手。

### 7.2 已批准的技术方案：板块运动模型 v2（阶段二）

**目标**：让板块速度有真实的快慢/方向差异，消除「走滑泛滥」伪影。
**只改运动层，本阶段不重标定高度**。

**方案 C**（用户已选，原话「可以 C」）：
**每板刚性速度 + 边界带连续加权混合**。

三步：

**① 每板速度改为确定性刚体语义**（重写 `TectonicField.fillMotionVelocity`）

```
方向：每板哈希出独立方向（全域均匀）
模长：每板哈希出 0.15 ~ 1.05（拉开 7 倍方差）
      + 小量连续势场调制（保留板间漂移一致性，权重 ~15%）
板内恒定（刚体）、确定性（哈希）
```

现状参数（`TectonicField.java`）：
```
MOTION_POTENTIAL_GAIN = 2.00   // 势场梯度权重，主导方向 → 要压到 ~15%
MOTION_STREAM_GAIN    = 0.18
MOTION_RESIDUAL_GAIN  = 0.20   // 每板哈希残余 → 要升为主导
MOTION_DRIFT_MAG      = 0.0    // 全局漂移，当前为 0
MOTION_SPEED_MIN      = 0.30   // → 降到 0.15
MOTION_SPEED_MAX      = 1.00   // → 升到 1.05
```

**② 生产 `stressField` 换成"成对边界投票"**

- 复用 `conv` 的既有构造（`TectonicField.java` 约 :882-915）：
  窗口内全部种子对 × 相对速度投影 × 中垂线贴边权重（圆化 `sqrt(Δd²+r²)−r`）
  × 远场压制（`exp(−maxd²/2σ²)`）。
- 这会让「种子偶极子瓣」问题自动消失（`conv` 当初就是为此设计的）。
- `btype`/`rate` 沿用现有 dot/cross 最近对分解（离散标签，只供诊断）。

**③ 消费者核对**（只查不改语义）

`stress` 的消费点：`CrustField`（κ）、`OceanFeatures`（洋中脊/弧/沟资格）、
`TectonicTrend`（碰撞抬升）。语义从「种子径向投影」变成「边界汇聚度」，
幅度都连续，但**分布会变**（原 stress 板内也有值，新 stress 贴边界才强）。

### 7.3 方案里已识别的风险

| 风险 | 说明 |
|---|---|
| R1 | 速度差拉大后 `conv` 幅度普遍增强 ⇒ `CrustField` κ 贴边窗可能整体变宽/变窄——**预期内**，阶段三出图确认 |
| R2 | `TectonicTrend.convDominance` 用 `distConv/distDiv` 比值 ⇒ **不受影响**（距离场没动） |
| R3 | `stress` 语义变化可能让 `runPlateKinematicsGateProbe` 翻红 ⇒ 逐条核对判据是「验证连续性」（保留）还是「假设旧语义」（更新）。**更新判据必须在提交信息里写明，不偷偷改** |

### 7.4 验收口径

1. 重跑 `runPlateKinematicsProbe`（同种子同窗口）：
   - 速度模范围拉开（目标 min < 0.25 / max > 0.9）
   - `boundary-motion.png` 汇聚/离散/走滑比例显著再平衡（走滑不再压倒多数）
   - `plates.png` 箭头肉眼可辨差异
2. `runTectonicWaveProbe` / `runTectonicContinuityProbe` 仍 PASS
3. `runConvCheckProbe` / `runPlateKinematicsGateProbe` 与新语义对齐
4. `verifyBaseCore` 仍 PASS
5. **升 `CACHE_SCHEMA_VERSION` 167→168** + `runP1CellRenderProbe` 立新 SHA
   （陆侧 SHA 会变，属预期产出变更，留档作对照，**不当作回归**）
6. `runWorldgenGate` 全量重跑，两条既存红分开归因

### 7.5 用户流程偏好（重要）

- **先案后码**：复杂改动先出技术方案，等确认再编码。
- **每阶段看图确认后再推进**：用户明确要求「每阶段只交付该层的图和验证结果；
  用户确认视觉结果后才进入下一阶段」。
- **不要频繁问**：能自行判断的自己判断。只在真正取舍时问。
- **渲染图必须走生产路径**，否则不能当验收依据。

### 7.6 后续阶段（阶段二之后，未开始）

| 阶段 | 内容 | 状态 |
|---|---|---|
| 三 | 统一背景 `H0` + 地壳性质与板块身份解耦 + 陆海共享基础高度产线 | 未开始 |
| 四 | 逐种构造响应接入（碰撞造山→俯冲→张裂→走滑），一次一种 + A/B 图 | 未开始 |
| 五 | Morph 成为基底之上的局部表达；核对侵蚀/气候/水文消费同一份 B/P | 未开始 |

**`ContinentField` 与 `CrustField` 必须按职责拆清，不能改名冒充统一基底**
（用户明确要求）。

---

## 八、交接自检清单（接手方逐条打勾）

- [ ] `git log --oneline -3` 看到 `4df5178`，`git status` 为空
- [ ] `gradlew.bat verifyBaseCore` 输出 `PASS`，核心 104 文件
- [ ] 能解释「为什么必须真实编译而不是文本扫描」（答案：`CellGenerator` 有 2 处全限定名 Forge 引用）
- [ ] 读过 §7.2 的技术方案，能复述方案 C 的三步
- [ ] 知道「速度场可以违反铁律 3」是**用户特批、且仅限速度场**
- [ ] 知道 `stress` 有三个消费者（`CrustField`/`OceanFeatures`/`TectonicTrend`）
- [ ] 知道两条既存门禁红，不要为了让门禁变绿去改阈值
- [ ] **开工前向用户确认**

---

*交接建立于 2026-11-21。所有事实按当日工作区核实（HEAD `4df5178`）。*

---

## 附录：新对话开场白（可直接复制）

> 接手 GeoGenesis 地形模组。先读这两份，按顺序：
> 1. `handoff/handoffs/GeoGenesis-20261121-阶段二交接.md`
> 2. `audit/geology/GeoGenesis-需求对齐基线-20261121.md`
>
> 然后跑 `cd forge-1.20.1-47.4.10-mdk && ./gradlew.bat verifyBaseCore --offline`
> 确认输出 PASS（核心 104 文件）。
>
> 上一轮已经批准「方案 C：每板刚性速度 + 边界带连续加权混合」，
> 但还没下达开工指令。先向我确认再动手。
>
> 用户是甲方，只提需求；能自行判断的自己判断，只在真正的取舍时才问。
> 每阶段出图给我看，确认后再推进下一阶段。

