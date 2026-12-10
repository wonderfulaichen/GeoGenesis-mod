# V2 大陆形态改造方案（借鉴 wegener）

> 状态：**待用户确认**（尚未动代码）
> 日期：2026-12-03
> 参考项目：`参考/terrain/wegener`（MIT 协议，Minecraft 1.21.1 NeoForge，99 文件 / 5.6 万行）
> 触发动机：V2 出图为"一堆孤立圆岛"，与参考项目"整块大陆 + 半岛 + 内海"差距明显

---

## 一、问题定性

### 1.1 症状（已用 A/B 探针证实）

`V2InfiniteCrustField` 的核心半径从 400 调到 1100（2.75 倍），陆地占比从 6.49% 升到 36.27%，
**但形态始终是"一堆等大圆点平铺"**，无法形成连续大陆。

### 1.2 根因（三条，缺一不可）

| # | 根因 | 我们的值 | wegener 的值 | 后果 |
|---|---|---|---|---|
| ① | **陆核格距过小** | `GROUP_CELL = 2500` | `PANGAEA_GRID = 11500` | 每 2500 格就独立生成一组核 ⇒ 永远平铺 |
| ② | **单个陆核是纯圆** | 只有 `sqrt(area·share/π)` 一种形状 | 主瓣 + 2 副瓣 + 0~2 半岛瓣 + 0~1 内海负瓣 + 收尖 | 没有半岛、海湾、内海、狭长大陆 |
| ③ | **无聚合机制** | 无 | `AGG_CELL=3, AGG_PROB=0.65, AGG_PULL=0.30` 把 3×3 相邻核拉近 | 相邻核不会拼成超大陆 |

### 1.3 附带问题：海岸过硬

`V2InfiniteTerrain.baseElevation()` 是**硬分段**（`if c<0.3 ... else if c<0.45 ...`），
实测 150 格内落差 4700 米。wegener 用的是 4 段 `smoothstep` 连续过渡。

---

## 二、改造设计

### 2.1 参数映射（保留用户已定的数值，只改形态机制）

| 参数 | 现值（用户已定，**不动**） | 说明 |
|---|---|---|
| 海平面 | 63 | 与 wegener 一致 |
| 世界 Y 范围 | −64 ~ 320 | 生产常量 |
| 陆地占比目标 | 35~45% | 与 wegener 一致 |
| 板块骨架 | `TectonicField`，间距 3600 格 | 已接入，不动 |

| 参数 | 现值 | 改为 | 依据 |
|---|---|---|---|
| 陆核格距 `GROUP_CELL` | 2500 | **11500** | wegener `PANGAEA_GRID`（"大陆尺寸接近地球"） |
| 陆核半径 | 固定 400 × √share | **0.24~0.55 × 格距**（u² 重尾） | wegener `PANGAEA_R_MIN/MAX` |
| 陆核存在概率 | 100% | **0.92** | wegener `PANGAEA_EXIST`，8% 格点作大洋盆 |
| 陆核形状 | 圆 | **主瓣 + 2 副瓣 + 半岛 + 内海** | wegener `contSite` |

> ⚠ **格距 2500 → 11500 是本次唯一大改的尺度值**。
> 理由：这是"形态机制"参数而非"世界尺度"参数 —— 它只决定"一块大陆多大"，
> 不改变海平面、Y 范围、整体陆地占比。改后大陆直径约 5500~11000 格，
> 在 MC 里约等于"跨 3~7 个 512 区块"。若你需要大陆更小，调此值即可，
> 其他机制不受影响。

### 2.2 陆核形状（照搬 wegener `contSite`）

每个陆核格点生成一组"瓣"（lobe）：

```
主瓣:     中心 (sx,sz)，半径 r = lerp(0.24,0.55, u²) × GRID
副瓣 ×2:  偏移 0.6~1.1×r，半径 0.35~0.70×r     → 大陆由几块拼成
半岛 ×0~2: 半径 0.35~0.55×r，扁率 0.45~0.60，根部在陆缘 → 意大利/朝鲜型
内海 ×0~1: 半径 0.24~0.42×r，偏陆缘(0.45~0.95×r)，深度 0.32 → 黑海/哈德逊湾型
每瓣可:   旋转角、扁率 el=0.6~1.0、收尖 tk=0~0.75 → 南美/非洲型
```

**瓣值函数**（wegener `lobeVal`）：
```
局部坐标 (u,v) 经旋转 + 扁率缩放 + 收尖
val = 1 − q / R   (q = 椭圆范数)
```

**合成**：`pangaea = max_k(lobeVal_k) + 轮廓扰动`，`>0` 为陆核内。
**内海负瓣**参与 max 时取负贡献（压低成海湾/内海）。

### 2.3 聚合簇（照搬 wegener `contSite` 的 AGG 段）

```
每 3×3 个陆核格点构成一簇
簇有 0.65 概率"活跃"：簇内各核向簇心拉拢 30%，位移上限 0.30×格距
⇒ 相邻核重叠 → 拼成超大陆（欧亚+非洲型）；不活跃的簇之间留大洋
```

### 2.4 高程基面（照搬 wegener 4 段 smoothstep）

替换 `V2InfiniteTerrain.baseElevation()` 的硬分段：

```java
double base = ABYSS                                  // -40 深海平原
    + (SHELF_BREAK - ABYSS) * smoothstep(0.04, cb, c)    // 陆坡
    + (COAST0     - SHELF_BREAK) * smoothstep(cb, 0.56, cs) // 陆架
    + (LOWLAND    - COAST0) * smoothstep(0.53, 0.68, cs)    // 海岸平原 66
    + (INLAND     - LOWLAND) * smoothstep(0.64, 0.95, c);   // 内陆 67
```

其中 `cb` 因活动/被动陆缘而异（`SHELF_CB_ACTIVE=0.52` / `PASSIVE=0.34`），
被动陆缘需读"离板块边界距离"（`TectonicField.Sample.dist()`）。

**这直接消除"150 格落差 4700 米"的硬海岸**。

### 2.5 改动文件清单

| 文件 | 改动 |
|---|---|
| `V2InfiniteCrustField.java` | **重写核心**：格距、复合瓣、聚合簇、存在概率 |
| `V2InfiniteTerrain.java` | `baseElevation()` 改 4 段 smoothstep；接 `dist()` 做被动陆缘 |
| `V2InfiniteUpliftField.java` | 不动（Stage 2 已完成） |
| 新增 `V2ContinentLobeField.java` | 把瓣几何独立成纯函数类，便于单测 |

---

## 三、验收判据（新增探针）

### 3.1 `runV2ContinentShapeProbe`（新增）

| 指标 | 判据 | 依据 |
|---|---|---|
| 陆地占比 | 35~45% | SPEC |
| **最大连通陆块面积** | **> 总陆地 40%** | 参考图是"一整块大陆"，碎岛时该值 <10% |
| **连通陆块数量** | **< 12 个**（占陆地 >1% 的块） | 碎岛时会有几十上百个 |
| 海岸坡度 P99 | **< 0.15** | 现行 4700m/150格 ≈ 31（tan），严重超标 |
| 海岸坡度 P50 | 0.02~0.08 | 与参考图一致的缓坡 |

### 3.2 保留现有判据

- `runV2UpliftContinuityProbe`：仍须 PASS（Stage 2 成果不回退）
- `runV2MetreMappingCheck`：仍须 PASS

### 3.3 出图对照

- `runV2ChosenScaleTilePreview` 出 500×500 与 900×900 两张
- 与 `参考/terrain/planet-simulation/_ref_preview.png` 并排目视对比

---

## 四、实施顺序

1. **新增 `V2ContinentLobeField`**（纯函数：瓣几何 + max 合成）
2. **重写 `V2InfiniteCrustField`** 接上它，改格距/存在概率/聚合簇
3. **改 `baseElevation`** 为 4 段 smoothstep
4. **新增 `runV2ContinentShapeProbe`** 并跑通
5. 出图对照，用户目视验收
6. 验收通过后提交；`CACHE_SCHEMA_VERSION` 按需升版

---

## 五、风险与回退

| 风险 | 说明 | 缓解 |
|---|---|---|
| 大陆过大 | 格距 11500 在 MC 里约 7 个区块宽，可能显单调 | 可用 `-Dgeogenesis.v2ContinentGrid=...` 临时调；缺省 11500 |
| 陆地占比漂移 | 形态改造会改变面积统计 | 保留 `LAND_TARGET` 分位标定，自动拉回 35~45% |
| uplift 与新基底不匹配 | 响应表按旧基底标定 | 先出图看，必要时小幅调 `maxUpliftE`（不改响应表形状） |
| 回退 | 全部改动集中在 3 个文件 | `git revert` 单次提交即可 |

---

## 六、不在本方案范围

- 水文（河流/湖泊）
- 侵蚀
- 气候/群系
- 洞穴/矿脉
- 接入生产 `sampleE`（仍属后续 Stage）
