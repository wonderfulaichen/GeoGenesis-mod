# 阶段 1 技术方案：地壳成因链

> 日期：2026-12-03
> 状态：**待确认**（尚未动代码）
> 目标：把 V2 的"纯噪声陆核"换成"**有构造成因的地壳链**"，补 `TERRAIN-PRINCIPLES.md` 的 **P1 / P7**
> 参考机制：`参考/sources/wegener` 的 `candCrust` / `eval` 第 4 段（**只借机制，不借数值**）

---

## 一、要解决的核心问题

### 1.1 现状（P7 违反）

```
V2ContinentLobeFields.value(x, z)
  → 纯噪声瓣：格点哈希 → 主瓣+副瓣+半岛+内海
  → 完全不知道板块在哪、往哪动
```

**后果**（Wegener 的判词原样适用）：
> *"装饰性场会通过验收（能满足比例、连通性等指标），却让整套地理逻辑失去意义"*

具体表现为：
- 大陆与板块**无因果关系** —— 山脉（uplift，读 `TectonicField`）可能长在"陆地中央"而不是碰撞带上
- 无法回答"这块大陆属于哪个板块、从哪漂来"
- 板块边界与海岸线**没有对应关系**（主动陆缘应有窄陆架+海沟，被动陆缘应有宽陆架）

### 1.2 目标

**同一块地壳随板块一起漂移**，具体三条：

1. 古陆场按**板块速度反向漂移**后采样 → 同一块陆地会"跟着板块走"
2. 跨板界处**按距离加权混合**两侧地壳 → 边界不硬切
3. 构造过程**反馈**到地壳：汇聚增厚 / 张裂减薄

---

## 二、Wegener 的机制（逐行对照）

### 2.1 核心代码（`MacroTerrain.candCrust` 675-686）

```java
double fx = wx - DRIFT * w.vx[a];   // ★ 按板块 a 的速度反向漂移
double fz = wz - DRIFT * w.vz[a];
double f = pangaea(w, seed, fx, fz, ...) - PANGAEA_THRESHOLD;  // 查古陆场
w.crust[a] = smoothstep(-PANGAEA_RAMP, PANGAEA_RAMP, f + coastN);
```

**关键**：`DRIFT = 1500`（格/单位速度）。查询点先"退回 1500 格前的自己"，再查古陆场。
因为不同板块速度不同，**同一世界坐标在不同板块上会读到不同的古陆场位置** —— 这就是"地壳随板块漂移"。

### 2.2 跨板界混合（`eval` 1244-1281）

```java
for (每个候选板块 a) {
    double jit = CRUST_JITTER * noise(pid[a], wx, wz, CRUST_JITTER_WL, 2);  // 板专属噪声抖动
    double dj  = delta[a] + jit;
    double om  = exp(-dj / CRUST_TAU);           // CRUST_TAU=300 的软最小
    crust += om * candCrust(...);                // 加权平均
    vbx   += om * vx[a];  vbz += om * vz[a];     // 混合速度（热点链用）
    cw    += om;
}
crust /= cw;
```

**关键**：
- `delta[a]` = 到板块 a 边界的有向距离（负=板内，正=板外）
- `exp(-δ/300)` 让板界处平滑过渡，**300 格宽**
- `CRUST_JITTER=420` 的板专属噪声让混合带**沿边界游移**（不是笔直的带）

### 2.3 构造反馈（`evalPairs` 1532/1564/1595）

```
碰撞带:  dCrust += COLL_THICKEN(0.55)
安第斯:  dCrust += ANDES_THICKEN(0.28)
快速张开: dCrust -= OPEN_THIN(1.0)
```

最终 `crust = clamp01(crust + dCrust)`。

---

## 三、我方现状可复用什么

### 3.1 生产 `TectonicField` 已提供

| 需要的量 | `TectonicField` 是否提供 | 说明 |
|---|---|---|
| 查询点所属板块 | ✅ `PairSample.first()/.second()` | 最近两板（含 id、种子坐标、速度） |
| 板块速度 | ✅ `PlateRef.vx()/.vz()` | 已有 |
| 到边界距离 | ✅ `Sample.dist()` / `distConv()` / `distDiv()` | 连续场 |
| 汇聚/离散强度 | ✅ `Sample.strengthConv()` / `strengthDiv()` | 连续场 |
| 陆陆碰撞强度 | ✅ `Sample.strengthCollision()` | 连续场 |
| **板专属噪声**（混合带游移） | ❌ 无 | 需新增（可用 `PairSample` 的板 id 做 salt） |

**结论**：**核心材料齐了**，缺的只是"按速度漂移后查古陆场"这一步和"混合带噪声"。

### 3.2 我方 `V2ContinentLobeFields` 可保留的部分

| 组件 | 是否保留 | 理由 |
|---|---|---|
| 格点 + 抖动 + 存在概率 | ✅ 保留 | 这层是"古陆场"的基础分布，本身没有错 |
| 复合瓣（主瓣+副瓣+半岛+内海） | ✅ 保留 | 它描述的是**古陆场的形状**，与漂移正交 |
| 聚合簇（3×3） | ✅ 保留 | 同上 |
| **`value(x,z)` 直接被 `rawCrust` 调用** | ❌ 要改 | 改为"按板块速度漂移后再调用" |

**关键认识**：复合瓣**本身不是装饰层**——它描述"古大陆的形状"。问题在于**它被直接当作当前地壳**，而不是"被板块搬运的古陆场"。修法是把调用点改掉，**不是重写瓣几何**。

---

## 四、改造方案

### 4.1 数据流（改造后）

```
                    TectonicField.sample(x,z)  或  samplePair(x,z)
                              │
                              ▼
                  ┌───────────────────────────┐
                  │ 取"查询点所归属的板块速度"  │  ← 关键新增
                  │   (vx, vz)                │
                  └───────────┬───────────────┘
                              │
                              ▼
              driftedX = x - DRIFT * vx
              driftedZ = z - DRIFT * vz      ← 反向漂移
                              │
                              ▼
                  ┌───────────────────────────┐
                  │ V2ContinentLobeFields      │  古陆场（不变）
                  │   .value(driftedX, driftedZ)│
                  └───────────┬───────────────┘
                              │ rawCrust
                              ▼
              + 海岸噪声 + 域扭曲 → crust ∈ [0,1]
```

### 4.2 具体改动

#### 改动 A：`V2InfiniteCrustField` 加漂移

```java
// 现状
double v = lobeField.value(wx, wz) + COAST_AMPLITUDE * fbm3(...);

// 改为
TectonicField.Sample tect = tectonicField.sample(wx / hs, wz / hs);  // 需要注入 TectonicField
// ★ 漂移量：用连续的汇聚/离散场推一个"板块位移方向"？
//   ← 这里有设计选择，见 §4.3
double dx = DRIFT_BLOCKS * driftDirX;
double dz = DRIFT_BLOCKS * driftDirZ;
double v = lobeField.value(wx - dx, wz - dz) + COAST_AMPLITUDE * fbm3(...);
```

**问题**：`Sample` 不直接给"查询点所属板块的速度"。
- `samplePair()` 给 `PlateRef`（含 vx/vz），但是**最近两板配对**——会引入我们在 Stage 2 刚消除的分片跳变
- `Sample` 给连续场，但没有速度向量

**解决方案（推荐）**：给 `TectonicField.Sample` **新增两个连续速度分量** `plateVelX` / `plateVelZ`，
用与 `strengthConv` 相同的连续加权投票构造。这样漂移方向也是连续的，不引入分片。

> ⚠ 这会改 `src/main` 的 `TectonicField`，需保证**默认不改变现有产出**
> （新增字段不影响既有 `Sample` 计算路径）。

#### 改动 B：跨板界混合带（可选，第二阶段）

Wegener 用 `exp(-δ/300)` 对多个板加权。我们已有 `strengthConv` 等连续场，
**但地壳混合需要"两侧地壳值"**，而连续场只给"强度"。

**简化方案（推荐先做）**：
不做多板加权，只做**单板漂移 + 边界平滑**：
```
crust = lobeField.value(drifted(x,z))
// 边界附近本来就有海岸噪声平滑，不额外加混合
```
理由：我们的 `V2ContinentLobeFields` 瓣本身是**连续场**（不是分片），
跨板界的"硬切"只发生在**漂移方向突变**时。而漂移方向用连续速度场后也不突变。

#### 改动 C：构造反馈（第三阶段）

```
crust = clamp01(crust + K_COLL * strengthCollision - K_OPEN * strengthDiv)
```

含义：碰撞带地壳增厚（更可能成陆+更高），张裂带减薄（更可能成海）。
这直接给出"**碰撞带侧是陆缘、离散带侧是洋盆**"的因果。

### 4.3 设计选择：漂移方向怎么定？

三个选项：

| 选项 | 做法 | 优点 | 缺点 |
|---|---|---|---|
| **A1** 用最近板的速度 | `samplePair().first().vx()` | 实现最简单 | 配对切换处分片跳变（刚消除的问题回来了） |
| **A2** 给 `Sample` 加连续速度场（**推荐**） | 同 `strengthConv` 的加权投票 | 连续、无跳变 | 需改 `src/main` |
| **A3** 不用速度，用汇聚/离散场推方向 | `drift = f(convRaw, stress)` | 不改 main | 物理意义弱（方向不是速度方向） |

**推荐 A2**，理由：这是 Wegener 的核心机制（速度真的决定漂移），
且与我们在 Stage 2 建立的"连续场"原则一致。

---

## 五、验收判据

### 5.1 定量（新增探针）

| 指标 | 判据 | 意义 |
|---|---|---|
| **大陆-板块归属一致性** | 同板块内的陆地应共享"古陆场来源" | 证明地壳真的跟着板块走 |
| **碰撞带陆性偏高** | 碰撞带 1000 格内陆地占比 > 全球平均 | 证明构造反馈生效 |
| **离散带陆性偏低** | 离散带 1000 格内陆地占比 < 全球平均 | 同上 |
| **漂移连续性** | 活跃区 `P50\|∇drift\|` 显著非零且无分片 | 与 Stage 2 同判据 |
| 陆地占比 | 35~45% | 不破坏既有目标 |

### 5.2 定性（出图）

- 古陆场图（漂移前）vs 最终地壳图（漂移后）**应明显不同** —— 证明漂移在工作
- 板块边界图叠加陆地图 —— **应能看出对应关系**（碰撞带两侧是陆、离散带是海）

### 5.3 不变式

- `verifyV2` 全 PASS（纯度 + 参数登记 + uplift 连续性）
- 出图 SHA **会变**（这是预期的），必须记录新基线并说明

---

## 六、实施顺序

1. **`TectonicField.Sample` 加连续速度场**（`src/main`，需保证默认产出不变）
2. **`V2InfiniteCrustField` 加漂移采样**（接上一步）
3. **新增探针 `runV2CrustProvenanceProbe`**：验证大陆-板块归属一致性
4. 出图对照（漂移前/后）
5. **构造反馈**（`+K_COLL*strengthCollision`）—— 先做小系数试探
6. 重新标定陆地占比（窗口一致性：D4）
7. 记录新基线 SHA + 更新 PARAMETERS-V2.md

---

## 七、风险与回退

| 风险 | 缓解 |
|---|---|
| 改 `TectonicField` 影响生产 | 新增字段不影响既有路径；`verifyBaseCore` + P1 探针守护 |
| 漂移量 `DRIFT_BLOCKS` 难定 | 先做 A/B（0 / 800 / 1500）出图选 |
| 陆地占比漂移 | 保留 `LAND_TARGET` 分位标定，但**窗口必须与验收一致**（D4） |
| 大陆形态退化 | 复合瓣几何不动，只改调用点；出图对照可立即发现 |
| 回退 | 改动集中在 2 个文件 + 1 个新探针，单次 `git revert` |

---

## 八、不做什么

- **不重写** `V2ContinentLobeFields` 的瓣几何（它描述古陆形状，是对的）
- **不引入** Wegener 的 `pangaea` 具体实现（我们有等价的复合瓣）
- **不引入** Wegener 的绝对数值（`DRIFT=1500` 需按我方尺度标定）
- **不动** 侵蚀/后处理（用户明确有独立设计）
- **不动** uplift 响应表（Stage 2 成果）

---

## 九、需要用户确认的点

1. **漂移方向方案**：A2（给 `Sample` 加连续速度场，需改 `src/main`）还是 A1/A3？
2. **漂移量初值**：按我方尺度，`DRIFT_BLOCKS` 取多少？（Wegener 是 1500 格）
3. **构造反馈是否本轮就做**：还是先只做"漂移"（改动更小、更易验证）？

我的建议：**A2 + 先只做漂移（不做构造反馈）+ DRIFT 做 A/B**。
这样本轮改动最小、可验证性最强，构造反馈留作阶段 2 与"抬升形态"一起做。
