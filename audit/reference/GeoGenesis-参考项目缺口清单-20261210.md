# 参考项目缺口清单（wegener 对照，2026-12-10）

> **这是什么**：把参考项目 `参考/terrain/wegener`（只读、许可证纪律见 `参考/README.md`）
> 的子系统逐个对照当前 V2 生产链，记录「参考有、我们无 / 部分」的缺口与候选批次。
>
> **这不是承诺清单**：只记录事实与候选，不代表已排期。实现一项后**必须回来改对应行**，
> 否则本表会像旧 `AGENTS.md` 一样落后于代码。
>
> **许可证纪律**：只借**机制/公式/量级/观感**，不复制代码文本；引用参考时给文件路径。

---

## 一、已覆盖（参考有、V2 已有对应物，不构成缺口）

| wegener 子系统 | 参考文件 | 作用 | V2 对应 | 状态 |
|---|---|---|---|---|
| 宏观地形/密度 | `terrain/macro/MacroTerrain.java`、`WegenerMacroDensity.java` | 板块→大陆核→地壳→高程 | `V2InfiniteTerrain` / `V2InfiniteCrustField` / `V2ContinentLobeFields` | ★现行（commit `25f48cf5` 等） |
| 气候 | `climate/MacroClimate.java`、`ClimateZone.java` | 温度/降水/风带 | `worldgen/climate/**` + `PrecipField` | ★现行 |
| 水系骨架 | `hydro/MacroHydro.java` | D8 汇流树 + priority-flood 湖 + 河道 | `worldgen/hydrology/model/**`（口径以 `docs/reference/HYDROLOGY.md` 为准） | ★现行（用户口径：湖也不完全对） |
| 流量定律 | `hydro/Discharge.java` | 流量→宽深 | `model/**` 内的河道宽度律（细节以 HYDROLOGY.md 为准） | ★现行（部分） |
| 粒子侵蚀 | `erosion/**` 的公共部分 | 水力侵蚀 + 材料守恒 | `worldgen/erosion/ErosionEngine`（SimpleHydrology 型） | ★现行 |
| 坡度限制 | `erosion/SlopeLimiter.java` | 崖壁/坡度审计 | `ErosionEngine.cascadeLocal`（塌落） | 部分（无独立审计门禁） |

**已完成的参考机制（2026-12-08 ~ 12-10）**：洋中脊/海沟/海山/火山弧/热点链、岛弧链峰出水、
热点与弧岛「小型陆块尺寸类」、环礁地形、岛架浅滩与海岸线过零（详见
`docs/reference/PARAMETERS-V2.md` §5.23~§5.26）。

---

## 二、缺口清单（参考有、V2 生产没有或只有半套）

> 「规模」是我按参考实现估的**相对工作量**（S/M/L），不是排期承诺。
> 所有项都必须满足项目铁律：无限世界确定性、不依赖全局统计、不新建方块。

### 2.1 小尺度地表水与侵蚀地貌（wegener `erosion/` 包）

| 项 | 参考文件 | 参考做什么 | V2 现状 | 规模 | 备注 |
|---|---|---|---|---|---|
| 小湖（Ponds） | `erosion/Ponds.java` | 粗格大湖之下的中小湖泊，修正「几乎全是超级大湖」 | **无**（现有湖来自水文 model 链，粒度粗） | M | 依赖水文/洼地数据；确定性单元内生成 |
| 小溪（Creeks） | `erosion/Creeks.java` | 粗格河网之下的支流；在河格附近撒溪源沿最终地形汇入 | **无**（只有干流级河网） | M | 与现有河网共用流量/水位口径 |
| 牛轭湖（Oxbows） | `erosion/Oxbows.java` | 冲积平原缓弯主河的废弃河曲 + 多代遗迹弧 | **无** | M | 依赖河网弯曲/泛滥平原识别 |
| 盐滩（SaltPlayas） | `erosion/SaltPlayas.java` | 极旱内流盆地的干盐湖/盐盘（Playa/Salar） | **无** | S~M | 依赖气候（降水<0.22）与封闭洼地 |
| 喀斯特湖（KarstTarns） | `erosion/KarstTarns.java` | 暖湿碳酸盐台地的封闭岩溶溶潭（天坑水池） | **无** | S~M | 依赖岩性（碳酸盐）与封闭圈闭校验 |
| 冰斗/冰斗湖（GlacialCirques） | `erosion/GlacialCirques.java` | 雪线以上湿冷高山的冰斗、终碛坝与冰斗湖 | **无**（只有海拔雪线着色） | M | 依赖雪线/温度/降水（已有） |
| 冲积扇/三角洲/山麓碎屑坡（MacroErosion） | `erosion/MacroErosion.java` | 沉积填方：出山口冲积扇、河口三角洲、山麓坡 | **无**（粒子侵蚀只做切割） | M~L | 与河网终点/坡折联动 |
| 山体解剖（A3Dissection） | `erosion/A3Dissection.java` | 两尺度山体切割细节 | **无** | L | 参考自身标注「待集成」；优先级低 |

### 2.2 海岸动力学与海蚀形态

| 项 | 参考文件 | 参考做什么 | V2 现状 | 规模 | 备注 |
|---|---|---|---|---|---|
| 海岸动力学（CoastalDynamics） | `erosion/CoastalDynamics.java` | 风浪能×盛行风×岸线凹凸×陆缘类型×岩性×河流供沙 → 连续地貌权重 + C1 塑形 | **无**（V2 海岸由最终高度过零；旧 sandbox 的【海岸 5 类】（沙岸/崖岸/礁盘/潮滩/三角洲）未接生产，`terrain/candidate/*` 仅诊断） | L | 需先定分类驱动量（波浪/潮差/沉积物/岩性），会改海岸高度带，风险中高 |
| 海蚀竖向形态 | `erosion/CoastalDynamics.java` 的竖向部分 | 海蚀崖/柱/洞/栈道 | **无**（只有连续 `cliffFactor` 的旧三段，且 V2 已退役三段剖面） | M~L | 需与原版洞穴/装饰边界协调 |

### 2.3 海洋微地貌

| 项 | 参考文件 | 参考做什么 | V2 现状 | 规模 | 备注 |
|---|---|---|---|---|---|
| 蓝洞/平顶海山精细形态（OceanLandforms） | `erosion/OceanLandforms.java` | 蓝洞竖井、Guyot 平顶台地与碎屑裙 | **部分**：已有海山/洋中脊/海沟/弧/热点（`OceanFeatures`），无蓝洞与 Guyot 精细形态 | M | 加性，不动大形 |
| 珊瑚环礁生态（CoralAtolls） | `erosion/CoralAtolls.java` | 热带热点链环礁：礁盘 + 通海水道 + Motu 沙岛 + 潟湖 | **部分**：已有环礁**地形形状**（热点 j≥2「外盘−内海负瓣」），无礁盘/水道/生态 | S~M | 不新建方块 → 只能用原版珊瑚/暖海群系 |
| 冻洋分区（FrozenOceanPlanner） | `worldgen/FrozenOceanPlanner.java` | 近岸固定冰、挤压冰脊、浮冰盘、冰间水道 | **部分**：原版 `freeze_top_layer` 按群系温度结冰 | M | 需要海冰方块（原版已有） |

### 2.4 地下与地热

| 项 | 参考文件 | 参考做什么 | V2 现状 | 规模 | 备注 |
|---|---|---|---|---|---|
| 深层洞穴系统（DeepCaverns） | `worldgen/DeepCaverns.java` | 地质驱动洞穴 + 喀斯特充水溶洞/暗河 + 熔岩管 + 构造裂隙 + 封闭含水层 | **无**（现有 `CaveShape`/`CaveCarver` 只做隧道/空腔/层调制） | L | 与现有洞穴叠加需控制，防重复/穿模 |
| 地热（Geothermal） | `terrain/Geothermal.java` | 破火山口热泉/间歇泉/泥泉、钙华阶地 | **无** | M | 原版方块可实现（水/岩浆/雪）；与火山地形联动 |
| 火山熔岩流（VolcanicLavaFlows） | `worldgen/VolcanicLavaFlows.java` | 活火山山坡熔岩通道、冷却玄武岩堤 | **无**（火山只有地形形态，`VolcanoRecipe` 覆盖族） | M | 原版方块（岩浆/黑曜石/玄武岩） |

### 2.5 明确不做（原版已提供 / 项目规则禁止重复实现）

| 项 | 原因 |
|---|---|
| `FloraClusterField` / `TreeEcology` / `WegenerTreeFeatures` | 植被簇/树生态交给原版装饰（`AGENTS.md`「原版复用边界」） |
| 新增方块/物品 | 用户约束：不新建任何方块/物品 |

---

## 三、候选批次（供后续讨论，未排期）

> ⚠ **2026-12-23 更正（高于本节）**：本节 A 批把池塘/小溪/牛轭湖列为待实现项，与
> [`R003 §〇.0`](../../docs/requirements/stage2-surface-processes.md)（2026-12-13 收敛）冲突，**A 批的“按现象立项”已作废**。
> 用户再次强调：池塘、小溪、牛轭湖等都是既有变化计算（盆地水量平衡 / 确定性骨架 / 侵蚀沉积）的**输出现象**，不是独立子系统；不得为现象新写检测器/窗口扫描或单列成形项。本表仅作历史参考，不再作为排期依据。

| 批次 | 内容 | 理由 | 风险 |
|---|---|---|---|
| **A. 地表水细类** | Ponds → Creeks → Oxbows → SaltPlayas → KarstTarns → GlacialCirques | 加性、局部、不动大形与海陆格局；可逐个小步验收；确定性易保证 | 每项都依赖水文/气候/岩性数据，需先定共用口径 |
| **B. 海岸 5 类 + 海蚀形态** | 沙岸/崖岸/礁盘/潮滩/三角洲 + 海蚀崖/柱/洞 | 价值最高的一块未完成需求（sandbox 已验证配方）；海陆交界观感提升最大 | 会改海岸高度带；需先定分类驱动量与 V2 高度对应；回归面大 |
| **C. 深层洞穴** | DeepCaverns 式大洞穴/暗河/熔岩管 | 地下探索体验 | 与现有 `CaveCarver` 叠加控制 |
| **D. 地热/熔岩流** | 热泉/间歇泉/钙华 + 火山熔岩流 | 视觉突出，与火山/地质联动 | 需原版方块方案与火山识别 |

**我的建议顺序**：A（先池塘/小溪，最小可验收）→ B（海岸 5 类，需专门设计）→ C/D 视玩法优先级。
理由：A 不动已认可的大形，出错成本最低；B 改海岸高度带，必须先出方案再动码（用户规则「先案后码」）。

---

## 四、开放问题（讨论时先定）

1. **海岸 5 类的驱动量**：波浪能（盛行风+fetch）？潮差？沉积物供给？岩性抗蚀？——需要一套可离线确定的连续量，且不依赖全局统计。
2. **与现有链的关系**：细类是否消费同一份水文流量/水位（`HYDROLOGY.md` 的生产链）？还是各自独立局部场？
3. **可观测性优先级**：哪些细类最常见（池塘/小溪）vs 稀有（盐滩/冰斗/喀斯特）？
4. **方块约束**：熔岩流/热泉/礁盘只能用原版方块，形态受方块集限制。

---

## 五、维护纪律

- 本表是 **2026-12-10 快照**；每实现一项，把对应行的「V2 现状」改为「★现行（commit/参数文档 §）」。
- 引用参考必须写**文件路径 + 行号**；不得把参考代码搬进 `src/`。
- 与 `docs/reference/PARAMETERS-V2.md` §六 待办、`AGENTS.md`「原版复用边界」冲突时，以那两处为准。
