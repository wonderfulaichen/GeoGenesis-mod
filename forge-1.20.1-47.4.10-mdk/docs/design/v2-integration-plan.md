# V2 整体层接入生产链 —— 技术方案

> 日期：2026-12-03
> 状态：**待确认**
> 路线：用户已选 **A**（V2 整体层并入生产，局部层继续用 `Morph*`）

---

## 一、接入点（已核实）

`MorphTerrainSampler.terrainSample(x, z)`（`MorphTerrainSampler.java:305-340+`）是**唯一的
e 合成入口**，内部四块：

```
① UnifiedBaseField.sample()          → 基底（浮力 + H0）
② tectonic.sample() + oceanProfile() → 海沟/火山弧/洋中脊
   + CrustField.oceanLocalDelta()    → 海侧局部起伏
   + OceanFeatures.compute()         → 海山/洋脊/弧沟特征
③ land.sample()                      → Morph 局部地貌（山/高原/丘陵...）
④ 合成 e = f(①②③)
```

**V2 替换目标：① 和 ②**（整体层）。
**③ 保持不动**（用户口径：局部由地形类型决定）。

---

## 二、V2 提供什么

`V2InfiniteTerrain` 的产线：

```
crust(x,z)          → 地壳值（复合瓣 + 漂移 + 构造反馈）
uplift(x,z)         → 构造抬升（连续场驱动）
baseElevation(c)    → 基底（4 段 smoothstep）
+ 细节噪声
→ 米制高度
```

**这正是 ①+② 的整体层内容**，且比生产多了两个东西：
- **成因链**：地壳随板块漂移 + 碰撞增厚/张裂减薄
- **无分片**：uplift 用连续场而非最近两板配对

---

## 三、接入方式（三步）

### 步骤 1：抽出"整体层接口"

新增接口（放在 `terrain/` 下，纯 Java 核心）：

```java
public interface BaseTerrainProvider {
    /**
     * 整体层的高度贡献（e 单位，0 = 海平面）。
     * 只包含：基底 + 构造抬升 + 海洋特征。
     * 不含局部地貌（由 Morph 负责）。
     */
    double baseE(double wuX, double wuZ);
}
```

生产侧实现（包装现有三段）：
```java
final class ProductionBaseProvider implements BaseTerrainProvider {
    public double baseE(double x, double z) {
        // 现在 terrainSample 里 ①② 的逻辑
    }
}
```

V2 侧实现（包装 `V2InfiniteTerrain`）：
```java
final class V2BaseProvider implements BaseTerrainProvider {
    private final V2InfiniteTerrain terrain;
    private final double metresToE;   // 米 → e 的换算
    public double baseE(double wuX, double wuZ) {
        // V2 的 height（米）→ e
        // 只取基底+uplift 部分（不含细节噪声，那些留给 Morph）
    }
}
```

### 步骤 2：`MorphTerrainSampler` 接受注入

```java
public MorphTerrainSampler(long seed, TerrainParams params, int minY, int maxY) {
    this(seed, params, minY, maxY, new ProductionBaseProvider(...));
}
public MorphTerrainSampler(..., BaseTerrainProvider baseProvider) { ... }
```

`terrainSample` 里 ①② 改为 `baseProvider.baseE(x, z)`，③ 保持。

### 步骤 3：A/B 开关 + 出图对照

- `-Dgeogenesis.baseProvider=v2` 切换到 V2
- 默认为 `production`（产出逐位不变）
- 出图对照：生产 / V2 两版

---

## 四、必须先解决的前提问题

### 4.1 单位换算

V2 输出**米**，生产要 **e**。
已有的裁定口径（`V2MetreToE`，已归档但常量有效）：
- 陆地 4500 m → e = 0.92
- 海洋 7358 m → e = −0.55

但**这个口径是否适合接入生产？**需要确认：
- 生产 `HeightCurve`：陆侧 236 格/e、海侧 127 格/e
- e=0.92 → Y ≈ 63 + 217 ≈ 280（合理）
- e=−0.55 → Y ≈ 63 − 70 ≈ −7（合理）

⇒ 口径可用，但需要实测校准。

### 4.2 V2 没有 `UnifiedBaseField` 的 H0 背景起伏

生产 `UnifiedBaseField` = 浮力基底 + `BackgroundReliefField`（4 层独立起伏）。
V2 的 `baseElevation` 没有独立 H0。

**决定**：接入时 V2 是
- (a) 自己生成 H0，还是
- (b) 复用生产的 `BackgroundReliefField`？

我建议 **(b)** —— H0 是"跟板块身份无关的独立起伏"，本来就该独立，复用更合理。

### 4.3 V2 没有 `CrustField.oceanLocalDelta`

生产海侧有额外的局部起伏（`CrustField.oceanLocalDelta`）。
V2 的海洋细节只有 `baseElevation` 的 fbm。

**决定**：先不接，看 A/B 图差异再补。

---

## 五、验收判据

### 5.1 必须通过

| 检查 | 判据 |
|---|---|
| 默认行为不变 | `baseProvider=production` 时出图 SHA 与接入前逐位一致 |
| V2 模式能跑 | 出图不崩、无 NaN |
| 局部层不受影响 | Morph 山形/高原仍在（目检） |

### 5.2 对比观察

| 指标 | 生产 | V2 | 期望 |
|---|---|---|---|
| 大陆形状 | 核晶格 | 复合瓣 | V2 更"大陆" |
| 构造抬升 | 趋势（预算式） | 连续场 | V2 更"成片" |
| 海沟/弧/脊 | 有 | 无 | **V2 会退化** ← 需要补 |
| 局部地貌 | Morph 6 配方 | 同（不换） | 一致 |

> ⚠ **关键预期**：V2 的 uplift 目前**只有 3 类**（碰撞/俯冲/裂谷），
> 缺海沟/弧/洋脊/走滑。接入后生产现有的海沟/火山弧会**消失**。
> 这是接入时必须同步补的（否则是倒退）。

---

## 六、实施顺序

1. **抽接口 + 生产实现**（零行为变化）
2. **加 V2 实现**（用 V2 的 height 换算 e）
3. **注入 + A/B 开关**
4. **出图对照**：生产 vs V2，看整体层差异
5. **补 V2 缺的构造响应**（海沟/弧/脊/走滑）—— 这一步才是真正的"设计"，不是抄参考
6. 反复 4↔5 直到整体层达标
7. 之后才谈替换默认值

---

## 七、不做什么

- **不动** `Morph*` 局部层（用户口径：局部由地形类型决定）
- **不动** 侵蚀/水文/气候（各自阶段）
- **不改** 默认行为（A/B 开关，默认生产）
- **不追求** 与参考项目数值一致（wu 是尺度无关单位）
