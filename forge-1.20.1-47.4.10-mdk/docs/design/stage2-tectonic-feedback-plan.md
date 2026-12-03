# 阶段 2 技术方案：构造反馈 + 抬升形态细节

> 日期：2026-12-03
> 状态：**待确认**
> 前置：阶段 1 已完成（地壳成因链 — 古陆场随板块漂移）
> 目标：让构造过程**反馈**到地壳，并补齐抬升的形态细节（补 P1 的"构造→地壳"闭环）

---

## 一、阶段 2 要做什么

阶段 1 打通了「陆核随板块漂移」，但**构造过程还没反馈回地壳**：
- 碰撞带地壳应该**增厚**（更可能成陆、海拔更高）
- 快速张裂带地壳应该**减薄**（更可能成海）

同时抬升层缺几种形态细节（Wegener 有、我们没有）：
- 双层山麓缓坡裙
- 高原推离主脊
- 弧前陡坡

---

## 二、改动 A：地壳构造反馈（核心）

### 2.1 Wegener 的做法（`MacroTerrain` 1532/1564/1595）

```java
// 碰撞带：地壳增厚，钟形包络在距边界 COLL_CENTER 处最强
pc += ww * COLL_THICKEN(0.55) * bell(|s - COLL_CENTER(560)| / COLL_THICKEN_W(3300));

// 安第斯型（陆-洋汇聚）：增厚
pc += ww * ANDES_THICKEN(0.28) * bell((s - ANDES_CENTER(1080)) / 2250);

// 快速张开：减薄
pc -= wOpen * OPEN_THIN(1.0) * (1 - smoothstep(0.25*openW, openW, eJ));
```

最终 `crust = clamp01(crust + dCrust)`。

**关键**：`s` 是到边界的有符号距离，钟形 `bell` 让增厚发生在**边界旁的一段距离**（不是边界线上）。
物理含义：碰撞带的挤压作用有一定空间范围，峰值在离边界几百格处。

### 2.2 我方的映射

我们已有连续场（`TectonicField.Sample`）：

| Wegener | 我方对应 | 说明 |
|---|---|---|
| `ww`（权重） | `strengthCollision` | 陆陆碰撞强度（按汇聚权重归一） |
| `s`（到边界距离） | `distCollision` / `distConv` | 已有连续距离 |
| 碰撞增厚 | `+COLL_THICKEN * bell(distCollision / W)` | 同构 |
| 安第斯增厚 | `+ANDES_THICKEN * bell((distConv - C) / W)` | 同构 |
| 快速张开减薄 | `-OPEN_THIN * strengthDiv * 窗` | 同构 |

**具体公式（建议初值）**：

```java
// 在 V2InfiniteCrustField.rawCrust 里，漂移采样之后
double dCrust = 0.0;

// 碰撞增厚：钟形峰值在离碰撞边界 ~600 格处，宽 ~3000 格
if (s.strengthCollision() > 1e-4) {
    double t = (s.distCollision() * hs - COLL_CENTER_BLOCKS) / COLL_WIDTH_BLOCKS;
    dCrust += COLL_THICKEN * s.strengthCollision() * Math.exp(-t * t);
}
// 安第斯型增厚（俯冲侧陆缘，用 distConv 的中间带）
if (s.strengthConv() > 1e-4) {
    double t = (s.distConv() * hs - ANDES_CENTER_BLOCKS) / ANDES_WIDTH_BLOCKS;
    dCrust += ANDES_THICKEN * s.strengthConv() * Math.exp(-t * t);
}
// 快速张裂减薄
if (s.strengthDiv() > 1e-4) {
    dCrust -= OPEN_THIN * s.strengthDiv();
}

// 只影响"已经靠岸"的区域：深海不应被凭空抬成陆
double c = /* 漂移采样得到的原始 crust 值 */;
c = clamp(c + dCrust * 权重);
```

**⚠ 关键约束**：`dCrust` 只在**已接近海岸的地带**生效，否则深海会被抬成陆。
建议乘一个门控：`gate = smoothstep(-0.35, 0.02, rawCrust)` —— 只在近岸/陆地生效。

### 2.3 参数初值（待 A/B 标定）

| 参数 | 初值 | 来源 |
|---|---|---|
| `COLL_THICKEN` | 0.35 | 借鉴 wegener 0.55，但按我方 `LAND_TARGET` 先保守 |
| `COLL_CENTER_BLOCKS` | 600 | 借鉴 wegener 560 |
| `COLL_WIDTH_BLOCKS` | 3000 | 借鉴 wegener 3300 |
| `ANDES_THICKEN` | 0.18 | 借鉴 0.28，保守 |
| `ANDES_CENTER_BLOCKS` | 1100 | 借鉴 1080 |
| `ANDES_WIDTH_BLOCKS` | 2250 | 借鉴 |
| `OPEN_THIN` | 0.5 | 借鉴 1.0，保守 |

---

## 三、改动 B：抬升形态细节（三选一或全做）

### B1 双层山麓缓坡裙

现：单层宽肩 `1500 * bump(d, 4.0, 6.0)`。
Wegener：内核 `COLL_H` + **两层**山麓（`COLL_FOOT_SHARE=0.20`，内 3200 外 1950）。

改：在 `V2InfiniteUpliftField` 的碰撞分支加第三层：

```java
u = s * (4000 * bump(d, 0.6, 3.0)       // 现有核心
       + 1500 * bump(d, 4.0, 6.0)       // 现有宽肩
       + 400  * bump(d, 8.0, 5.0));     // 新增山麓裙（幅度按 4000×0.10）
```

### B2 高原推离主脊

Wegener：高原从 `PLATEAU_START=1050` 格之后才起，直到 `PLATEAU_FADE_HI=3950`。
现：我们无高原。

改：碰撞分支加一项 —— 在核心外侧 1000~3800 格处抬出一个平台：

```java
if (s.strengthCollision() > 0.5 && d > 2.0 && d < 7.5) {
    u += 800 * smoothstep(2.0, 3.0, d) * (1 - smoothstep(6.0, 7.5, d));
}
```

### B3 弧前陡坡

Wegener：`FOREARC_D=22`（深度），在弧前 ~900 格内。
现：我们无。

改：俯冲分支在核心内侧加一段下陷：

```java
u -= 300 * bump(d, 0.8, 1.2) * subductionStrength;
```

---

## 四、验收判据

### 4.1 构造反馈（新增探针）

| 指标 | 判据 |
|---|---|
| 碰撞带陆地占比 | **> 全球平均 × 1.2** |
| 张裂带陆地占比 | **< 全球平均 × 0.8** |
| 陆地占比总量 | 35~45% |

### 4.2 形态细节（出图目检 + 定量）

| 指标 | 判据 |
|---|---|
| 山麓过渡宽度 | 剖面图上从核心到平原的过渡 > 2000 格 |
| 高原存在 | 碰撞带外侧出现 800m 级平台 |
| 弧前下陷 | 俯冲侧核心内侧出现 -300m 局部凹陷 |

### 4.3 不变式

- `verifyV2` 全 PASS
- `runV2CrustProvenanceProbe` 仍 PASS（漂移未被破坏）
- 出图 SHA 会变（预期），记录新基线

---

## 五、实施顺序

1. **改动 A（构造反馈）** —— 价值最高，先做
2. 出图 + 新探针验证"碰撞带陆性偏高"
3. **B1 山麓裙** —— 视觉改善明显，成本低
4. B2/B3 —— 视需要
5. 重新标定陆地占比（D4：标定窗口必须覆盖验收窗口）
6. 记录新基线 + 更新 PARAMETERS-V2.md

---

## 六、风险

| 风险 | 缓解 |
|---|---|
| 增厚让陆占比爆表 | 参数量偏保守 + 门控只作用于近岸 + 分位标定兜底 |
| 构造反馈产生新的分片 | 全部用连续场（`strength*`/`dist*`），无配对 |
| 高原/山麓让地形太"几何" | 幅度小 + 后续用噪声调制边缘 |
| 漂移与反馈耦合出异常 | 出图前后对照，先只做反馈不做形态 |

---

## 七、不做什么

- 不做 Wegener 的**褶皱冲断带**（`foldDev` 那套，依赖前陆盖层厚度，我们没有）
- 不做**前陆/后陆回溯采样**（`candCrust` 在对面 300 格处的二次采样，成本高）
- 不动侵蚀/后处理
