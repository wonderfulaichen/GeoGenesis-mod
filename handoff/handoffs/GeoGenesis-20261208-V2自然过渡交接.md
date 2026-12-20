# GeoGenesis V2 地形「全链自然过渡」交接（2026-12-08）

> 本文是**当时那一刻**的快照：HEAD、缓存号、图路径都会过期，引用前按文末 §9 自检。
> 当前事实源：根 `AGENTS.md`、`docs/reference/PARAMETERS-V2.md`（§5.15 逐轮修复）、
> `audit/geology/GeoGenesis-需求对齐基线-20261121.md`（唯一需求口径）。

---

## 1. 一句话

用户完成 V2 地形「整个世界像地形类型那样自然过渡」的验收：清除全链的**机械/规律过渡**，
覆盖复合配方内部、类型高度映射、海陆交界；生产路径逐位不变（P1 双 SHA 不变），
V2 缓存 203 / `v2-envelope-23`（当轮）；同日海洋、大陆尺度与群岛修正后为 **207 / `v2-envelope-27`**，
2026-12-09 布局带切断修复后为 **208 / `v2-envelope-28`**，陆地尺寸类（小型陆块）后为 **209 / `v2-envelope-29`**（见 §10）。
两提交已入库；**2026-12-08 已推送并合并到 `main`**。

## 2. 仓库状态（建立时）

| 项 | 值 |
|---|---|
| 分支 | `redesign/terrain-v2` 与 `main` 均已推送且同点（2026-12-08 快进合并）；后续开发仍建议在 `redesign/terrain-v2` |
| HEAD | `6144e26b`（文档维护）；代码提交 `bde29cd9`（全链自然过渡清理） |
| 工作区 | 干净 |
| 缓存 | 建立时 `CACHE_SCHEMA_VERSION=203`、`v2-envelope-23`；海洋、大陆尺度与群岛修正后为 **207 / `v2-envelope-27`**；布局带切断修复后 **208 / `v2-envelope-28`**；陆地尺寸类（小型陆块）后 **209 / `v2-envelope-29`**（§10） |
| 生产 SHA | `productionCellSha=0584ed82aead0b6bca1e402328e28bdc64af165c1adb2cf95838110f2426ce67`；`landCells=572736`、`landCellSha=42899fb8578e8e49f9b93dfe62ab8624f1abb6cec998e69415f1e6d7659561de`（本轮零漂移） |

## 3. 用户口径（本轮最高优先级，不要忘记）

1. **「整个世界（无论海陆、海陆交界）的地形过渡都要像我们的地形类型过渡那样自然」**
   ——不接受硬钳制、不接受机械/规律带；
2. **「地形类型平滑过渡机制只有一个」**（站点级软份额 + 原生 ±120 格边界带，
   `V2SiteTypeSelector` → `MorphBoundaryGeometry`）——不要把复合配方内部交叉渐变
   混称为「类型过渡」；
3. 判断折痕不能只看 C⁰/C¹ 断裂：用户圈的多处是**起伏被规律压弱/切分**，
   按断裂判据测不到 ≠ 没问题；
4. 调试不得污染视觉判断（AGENTS 用户规则 9）：诊断图自身的 8-bit 量化带曾造成假折痕。

## 4. 本轮修复（均已入 `bde29cd9`）

| # | 位置 | 病因（用户圈图后逐层定位） | 修复（全部仅 V2，生产逐位不变） |
|---|---|---|---|
| 1 | `V2TypeHeightRange.components()` | 仿射增益 `k=(hi−lo)/span0` 在造山→裂谷过渡带从 1.9 降到 0.78 ⇒ 起伏被等比压平 | 增益下限抬到 1，用 **C∞ 软下限** `gain=1+softPos(k−1, 0.15)`（初版 `max(1,k)` 被用户指出有硬切线，已改） |
| 2 | `MorphCatalog.buildComposites()` | 复合选择器 `Perlin(600, 1 倍频)` ⇒ alpha 等值线是 300+wu 平滑长条（规律带） | 3 倍频（600/300/150）+ **RMS 归一 ×0.875** ⇒ 边界有机斑块；曾误按峰值 ×0.571 归一导致 alpha 几乎全 0，已纠正（缓存 203） |
| 3 | `HeightCurve.naturalSurfaceFromE()` | 海侧 127 ↔ 陆侧 236 格/e，水线处导数跳变 86%（沿岸坡度折痕） | \|e\|<0.10 内 smoothstep C¹ 过渡，两端斜率不变 |
| 4 | `MorphNoise` PerlinRidge/Billow | 倍频权重反馈 `clamp(signal·amp,0,1)` 边界=沿 \|n\|≈0.293 的规律等值线 | `softSaturate01(x, 0.10)` softplus 差式软饱和 |
| 5 | `MorphCatalog.hills1()/hills2()` | 构造 `HillsRecipe` 未传 `smoothRecipeWindows`，191 号注释记录的 \|n\| 圆化恒不生效 | 传 `smoothRecipeWindows(=v2Mode)` |
| 6 | 诊断 `V2StageRenderProbe.write()/writeFixed()` | 8-bit 截断量化把平滑场切成假等值带（违反用户规则 9） | Bayer 4×4 抖动（只改呈现，不改数值） |

**审计确认无问题的环节**（不要重复查）：站点权重跨站点单步最大跳变 0.006（连续混合）、
`siteEnvelope`（cos² 平段 C¹）、`composeUnifiedE`（线性混合）、`feedbackEnvelope`（tanh 渐隐）、
`TectonicField.smoothPos/smoothMin`、`V2InfiniteCrustField/InfiniteTerrain.smooth`（smoothstep 端点导数为 0）。
`TectonicTypeDistribution`（构造重分配配方权重）已于 2026-12-04 停用、无调用。

## 5. 验证结果（建立时）

| 项 | 结果 |
|---|---|
| `runP1CellRenderProbe` | PASS，双 SHA 见 §2，生产零漂移 |
| `runWorldgenGate` | ALL PASS（13 项，0 FAIL） |
| `runV2EnvelopeLayoutProbe local500final 900 250 4520 9868` | PASS：非有限值 0、越界 0；陆地坡度平均 3.2° / P95 9.8° / 无 >45° |
| `runV2EnvelopeLayoutProbe coast4000/coast8000` | PASS，海岸线/沙滩/陆海过渡目检自然 |
| 完整阶段链拼图 | `stages-chain-203.png`（17 层，新增 mask/alpha/region/hMapped/mapk/alpha8 等此前漏掉的环节） |

## 6. 关键产物路径（build/ 未进 git，换机器需重跑）

```
forge-1.20.1-47.4.10-mdk/build/v2-stage/stages-chain-203.png   # 完整阶段链拼图
forge-1.20.1-47.4.10-mdk/build/v2-envelope/local500final/height.png  # 500wu 最终
forge-1.20.1-47.4.10-mdk/build/v2-envelope/coast2000/height.png       # 2000wu 海岸
forge-1.20.1-47.4.10-mdk/build/v2-envelope/coast4000/height.png       # 4000wu
forge-1.20.1-47.4.10-mdk/build/v2-envelope/coast8000/height.png       # 8000wu 大陆尺度
forge-1.20.1-47.4.10-mdk/build/v2-stage/hills2fold.csv / profile*.csv  # 逐节点剖面
```

## 7. Runbook（复现关键操作）

```bash
cd "D:/Office software/Development Project/GeoGenesis-mod/forge-1.20.1-47.4.10-mdk"
./gradlew runV2StageRenderProbe -PprobeArgs="900,250,4520,9868"        # 全链 17 层 PNG
./gradlew runV2EnvelopeLayoutProbe -PprobeArgs="local500final 900 250 4520 9868"
./gradlew runV2EnvelopeLayoutProbe -PprobeArgs="coast8000 900 4000 4520 9868"
./gradlew runP1CellRenderProbe                                          # 生产 SHA
./gradlew runWorldgenGate                                              # 全门禁（约 8 分钟）
# 改地形产出必做：升 PreviewDisplay.CACHE_SCHEMA_VERSION + ProcessContext 的 v2-envelope-N
```

## 8. 踩过的坑（按代价排序）

1. **判断折痕的判据必须匹配病因**：C⁰/C¹ 断裂判据测不到「规律压弱/机械过渡」；
   用户连续 3 轮圈出的都是后者，别再用 d2 缩放表示"没问题"。
2. **多倍频归一化按 RMS 不按峰值**：按峰值 ×0.571 让 alpha 几乎全 0（整窗纯 PLAIN）。
3. **不要在长任务运行中途改源码**：门禁跑到 `StratumProbe` 时改类文件会导致
   `NoClassDefFoundError: CellGenerator`（增量编译竞争），非代码回归。
4. **Edit 工具偶尔静默不落盘**：改完必须 `grep -c` 验证；diagnostics 文件必要时用脚本写。
5. **Mimosa 钩子**：Bash 直接写 `src/v2` 会被拒，用 Write/Edit 工具。
6. **中文提交信息**：用 `git commit -F file.txt`（UTF-8），别用 `python -c` 传中文
   （GBK 破坏写入，曾产生乱码行，已撤销重写）。
7. **macOS/Windows 换行**：git 会警告 LF→CRLF，属正常。

## 9. 接手自检清单

```bash
git log --oneline -3                    # 确认 HEAD 是否仍是 6144e26b/bde29cd9
git status -sb                          # 分支与工作区
grep -n "CACHE_SCHEMA_VERSION" forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/client/preview/PreviewDisplay.java
grep -n "v2-envelope-" forge-1.20.1-47.4.10-mdk/src/main/java/com/geogenesis/worldgen/process/ProcessContext.java
```
若以上与 §2 不符，以代码为准并更新本文。

## 10. 待办 / 未决

- [x] 2026-12-08：已推送 `redesign/terrain-v2`，并快进合并到 `main`；两分支均已推送且指向同一提交。
- [ ] 大范围海岸（8000wu）用户已口头认可「看着正常」，但未做实机 `runClient` 目检。
- [ ] 遗留低影响问题：`Simplex3` 在 z=0 退化切片有真值跳变（~0.0025 格，不可见）；
      2D 替换会让 V2 契约「带内外 Y 差 ≥30」降到 27.9，此前已回退。
- [x] 2026-12-08：v2 海洋局部层恢复（`OceanFeatures` + `oceanLocalDelta`），
      此前 v2Mode 两边同时关闭导致海底只剩 ramp；缓存已升 203→204 / `v2-envelope-23`→24。
- [x] 2026-12-08 第二轮：海底形态纠偏 —— 去 250wu 岛链宽带、海洋特征改用
      同源扭曲板界、海洋 e 映射 0.55→0.32（原值超出 v2-512 可用深度、深海触底）；
      平顶点 555→0。缓存 204→205 / `v2-envelope-24`→25；详见 PARAMETERS-V2 §5.17。
- [x] 2026-12-08 第三轮：大陆格距 11500→9000（用户裁定，板块保持 3600格）；
      coast8000 窗口陆地 52.2%→43.2%。缓存 205→206 / `v2-envelope-25`→26；
      详见 PARAMETERS-V2 §5.18。
- [x] 2026-12-08 第四轮：V2 群岛按“小号大陆”实现 —— 在 `V2ContinentLobeFields`
      增加卫星微瓣与独立微陆格点，复用同一 Lobe/海岸噪声/过零判据；
      并按 Wegener 的被动/活动陆缘补 `ramp(c,passive)` 陆架（SHELF_CB_* / SLOPE_C0），
      岛屿与大陆都有可辨陆架。缓存 206→207 / `v2-envelope-26`→27；
      详见 PARAMETERS-V2 §5.19-5.20。岛弧与热点链尚未实现。
- [x] 2026-12-09 第五轮：修 `layout.png` 红圈的造山带透镜状切断/错开与颜色突变 ——
      三层根因：① 布局强度用带符号净平均 `convRaw`（转换边界处穿 0，切断造山带）；
      ② `distConvDirect` 用权重平均，被远场幽灵对主导（亮绿透镜本身是幽灵）；
      ③ 权重剪枝把唯一真实边界对在 excess 阈值处整条丢掉（距离 268→INF 硬跳）。
      现改为 `convPos/convNeg` + 逐对几何最小值 `min(0.5·prox+excess)`（剪枝之前累加）。
      缓存 207→208 / `v2-envelope-27`→28；详见 PARAMETERS-V2 §5.21。
- [x] 2026-12-09 第六轮：群岛改为**陆地生成机制的小尺寸类**（用户两次纠正）——
      不再有"大陆海岸外的卫星瓣/起伏叠加"这类另造对象；`buildLobes` 对每个陆核格先判
      尺寸类：`ISLAND_SITE_PROB=0.40` 走小型陆块群（3~6 枚、半径约 315~1260 格、
      格内散布），其余走原大陆路径；两者共用同一套**复合瓣组装**
      （主瓣+副瓣+半岛，`addCompositeLandmass`）/ 海岸噪声 / 陆架 / 气候，
      因此岛轮廓有岬角/海湾，不再是圆点。另加"岛架浅滩地板"：平台掩膜内把海床
      抬到 -150m（只改高度、不进地壳场），小岛有肉眼可辨的宽陆架，且不改全局海陆标定。
      缓存 208→209 / `v2-envelope-28`→29；详见 PARAMETERS-V2 §5.22。
      岛弧与热点链仍未实现。
- [x] 2026-12-09 第七轮：岛架带宽改为**固定尺度**（`ISLAND_BANK_BAND_OF_R=0.8`，
      夹在 180~420 格）—— `bankCache` 直接存岛体瓣（主瓣/副瓣/半岛），
      `bankValue` 用 `edgeDistance=(q−1)·r` 从真实轮廓向外 smoothstep 衰减；
      不再用 2×extent 包围（大岛浅滩≈岛半径，用户：太宽、对比大陆不自然）。
      缓存 210→211 / `v2-envelope-30`→31；详见 PARAMETERS-V2 §5.23。
- [x] 2026-12-09 第八轮：海洋大形 —— ① 岛弧链峰出水（`OceanFeatures` v2 分支：
      弧高 0.62e、620/1500wu 链调制改用**世界坐标 2D 噪声**（`alongCoord` 在板块
      配对切换处会跳 350wu，是弧带直边的根因）、弧轴 95wu 摆动、弧宽 0.55~1.55σ、
      链峰最多出水 0.18e，只露峰顶）；② 新增 `V2HotspotChainField`（热点格
      11000/0.55、6 座/链、间距 1800wu、沿板块速度方向、域扭曲 0.35r、
      年轻锥 3 寄生锥、最新锥出水 0.30e、老锥下沉成 Guyot；矩形剪枝 1.25r→1.5r
      修「机械横直线」）；③ v2 洋中脊断面距离改 `distRaw`、资格改
      `max(0,−convRaw)`，修配对切换处的直线切断。海沟/深海丘陵保持原参数。
      生产非 v2 逐位不变。缓存 211→212 / `v2-envelope-31`→32；详见 §5.24。
- [x] 2026-12-10 第九轮：热点岛/弧岛统一为「小型陆块尺寸类」——用户裁定它们必须与
      群岛同一套机制与尺寸。新增 `V2HotspotIslandFields`（热点格沿板速 6 座复合瓣、
      r 900~1300、refR 递增使老锥沉没、浅滩同群岛）与重写 `V2ArcIslandFields`
      （汇聚带 2600 格点、r 315~900、复合瓣、浅滩同群岛）；删除 VolcanicShape
      热点锥与 `OceanFeatures` 弧带出水。三者同走 `lobe → c → ramp → 海岸/类型`。
      缓存 212→213 / `v2-envelope-32`→33；详见 §5.24。
- [x] 2026-12-10 第十轮：热点/弧岛坐标修正 + 海洋门控 + 环礁 ——
      热点/弧岛改用「未扭曲、未漂移」的世界坐标（原被 warp/drift 移到设计位置外，
      图上完全看不到）；大陆 lobe 高处平滑淡出（不与大陆重叠）；热点 j≥2 改为
      「外盘 − 内海负瓣」环礁（中央潟湖），j≥4 refR 放大沉没。
      缓存 213→214 / `v2-envelope-33`→34；详见 §5.24。
- [x] 2026-12-10 第十一轮：**浅滩剪枝硬断崖修复 + 外缘自然化**（用户圈图并确认
      图中位置：overview px≈(420,845) / wu≈(44468,1424) / block≈(88936,2848)）——
      诊断为**轴对齐剪枝盒硬断**：环礁分支写死 `extent=r×1.15` 未覆盖扰动瓣
      （最远 1.35r），`bankValue` 盒边从权重 0.913 处切 0，10 格内 bank 0.91→0、
      海床 −627→−3444 m（三条不同 z 剖面同一条 x≈88910 竖线）。修复：
      ① 剪枝半径改 `bankPruneReach`（按每瓣 `中心距+(r+band)·max(1/el, el·(1+taper))`，
      环礁不再写死 extent）；② 三处 bank 外缘加 `bankEdgeWarp`（620/266 格、±0.34 带）
      自然扰动。只进高度掩膜，地壳/海陆逐位不变（P1 `landCellSha` 不变）。
      另重锚 `V2UpliftContinuityProbe.checkCoastWall` 窗口（半岛弯曲使海岸移出旧窗口）。
      缓存 214→215 / `v2-envelope-34`→35；详见 §5.26。
- [x] 2026-12-10 第十二轮：**热点链排布去规则化**（用户圈出四条直线链，叠加图确认
      全部是热点岛链）——旧实现链方向只在格心采一次板速、间距近线性、横向 ±0.09
      链距、格心无抖动 ⇒ 等距同尺寸的直线链且相邻链平行。参考 wegener
      `MacroTerrain.hotspotSite`：格心 ±0.4 格距抖动 + 每座火山位置用自身所在点的
      板速做 3 次固定点迭代（链随速度场弯曲）。实现：格心抖动、逐点速度迭代、
      逐段间距积分抖动（0.82~1.18×TRAIL）、横向散布 ±0.15 链距；环礁/沉没保留。
      `hotspot-chain-29` vs `30` 对比确认直链变弧链。缓存 215→216 /
      `v2-envelope-35`→36；详见 §5.27。
- [x] 2026-12-10 第十三轮：**陆块场统一 + 陆架桥**（用户纠正「做成小号大陆≠独立」）——
      热点岛/弧岛不再各自成场（原 `lobeValue=max(land, isl×海洋门控)`、bank 三路硬 max），
      改为 `WorldLobeSource` 注册进同一个 `V2ContinentLobeFields`，与大陆/群岛共用
      同一套 top-two smoothMax / 内海规则 / 海床下限；删除海洋门控（陆上热点自然融合）。
      另补**陆架桥**：高度层按统一场尾部邻近度把岛—陆之间抬成连续浅海陆架
      （接合剖面基面 −4465→−1517/−1020/−967，最深处约 12 格，不再是深渊）。
      环礁内海改用统一 `SEA_DEPTH=0.32`（瓣 refR×0.5 补深）。缓存 216→217 /
      `v2-envelope-36`→37；详见 §5.28。
- [ ] 缓存版本会继续增长：下次改地形产出记得升 217→218 与 `v2-envelope-37`→38。
