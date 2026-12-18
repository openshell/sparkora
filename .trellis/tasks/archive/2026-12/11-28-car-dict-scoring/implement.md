# 参数字典三层治理（11-28-car-dict-scoring）

## 1. 为什么做

P0 事实层上线后，性价比评分只认字典里 100 个策展键，其余 **1,678 个键是 `dimension=NONE` 占位**
（回填时自动插入）。后果：

- `发动机最大功率/扭矩`（23 车系、98 版本有值）、`油箱容积`（21 车系）、`30%-80%快充时间`、
  `整备质量`、`扬声器数量`、`0-50km/h加速` 等数值项**完全不参与评分**；
- 唐DM-i（24）的 POWER 维度只靠电机与 0-100 算分，且三个版本同分（0.733）——维度内没有区分度；
- 更严重的是方向靠硬编码：`LOWER_BETTER = {"0~100km/h加速时间", ...}`（**波浪号**），而清洗键是
  `0-100km/h加速时间`（**连字符**）→ 加速时间被当成「越大越好」，**越慢的版本动力分越高**。

## 2. 方案（三层 + 数据驱动）

| 决策 | 内容 |
|---|---|
| 三层 | `scoring_tier`：1 核心 / 2 次要 / 3 长尾 / 0 排除 |
| 权重预算 | 每个维度按 tier 固定 **0.70 / 0.20 / 0.10** 归一（`DictWeights`）。维度分是加权平均，不锁预算时长尾键会稀释核心键；缺失 tier 时预算按比例并入其余 tier |
| RANGE/POWER 只收数值长尾 | 布尔「有/无」落这两维几乎都是营销功能项（`前排USB充电接口`、`23kW直流充电`、`车速感应自动上锁`），会把噪音算成续航/动力差异 |
| 方向数据化 | 新列 `higher_better` 取代 `LOWER_BETTER` 硬编码（顺带修掉上面的方向 bug） |
| 解析口径数据化 | 新列 `parse_mode`：`DIRECT` / `FIRST_NUMBER`（车身尺寸取车长）/ `MAX_NUMBER`（后备厢取最大）/ `DIGIT_SUM`（座椅布局取座位数），取代 `NUMERIC_KEYS`+`PARSE_NUMERIC` 双白名单 |
| 显式排除 | `建议零售价/权益后价格/限时超级优享价`（价格由 `sparkora_car_price` 算，避免重复计分）、`车型`（列头）、`整车质保`、`排量` → `tier=0` + `excluded_reason` |
| 长尾归类 | `ParamDictClassifier` 关键词规则（顺序 RANGE→POWER→ADAS→SPACE→COMFORT，含少量 OVERRIDES），命中不了保持 `NONE`（宁缺勿猜） |

## 3. 改动

- 迁移：`V34__car_param_dict_scoring.sql`（加列 + 100 键回填 tier/方向/口径 + 20 条高价值新键 + 别名合并 + 显式排除）、
  `V35__car_param_dict_demote_enum_range_power.sql`（回退历史上被误抓进 RANGE/POWER 的枚举键）。
- 实体：`CarParamDictEntity` 增 `higherBetter/parseMode/scoringTier/excludedReason`。
- 纯函数：`ParamDictClassifier`（关键词归类 + 排除 + 方向/口径）、`DictWeights`（tier 预算倍率）。
- 服务：`CarFactService.loadDict` 计算 tier 倍率、`metricFor` 用字典方向/口径/生效权重、`number` 支持 parse_mode、
  `insertDictPlaceholders` 改为分类器建行、新增 `reclassify()` 与 `dictStats()`。
- 接口：`POST /api/car/facts/dict/reclassify`（ADMIN，幂等）、`GET /api/car/facts/dict/stats`（只读体检）。
- Mapper：`CarParamCleanMapper.keyStats()`（键 × 版本数/车型数，用于缺口 TopN）。
- 测试：`ParamDictClassifierTest`（维度优先序/排除/口径）、`DictWeightsTest`（预算不被长尾稀释、缺失 tier 归一、单 tier 不变）。

## 4. 结果（60 车型实测，2026-11-28）

| 指标 | 治理前 | 治理后 |
|---|---|---|
| 参与评分键 | 100 | **1,011**（tier1 102 / tier2 12 / tier3 897） |
| `NONE` 键 | 1,678 | 767 |
| 显式排除 | 0 | 7 |
| 59 推荐 | 220KM超越型 0.59（+0.12） | **140KM领先型 0.66**（超越 0.39 / −0.25） |
| 61 推荐 | 465（850尊荣）+0.07 | 不变（0.716 / +0.06） |
| 24 MAX 分版本 | 125KM舒适型 0.91 | 245KM尊贵型 0.825（RANGE 真正区分 125/245） |

18 个抽样车系 top1 **10 不变 / 8 漂移**，逐条归因：

| 车系 | 旧 top1 → 新 top1 | 归因 |
|---|---|---|
| 59 秦PLUS | 220KM超越型 → 140KM领先型 | 0-100 方向修正（领先 7.5s 反而更快） |
| 52 夏 | 218KM超越型 → 100KM超越型 | 同上（方向修正） |
| 12 唐DM-i | 115KM尊贵型 → 175KM尊贵型 | RANGE 原先 115 判 1.0 / 175 判 0.0（反向），现 175 更高 |
| 24 汉DM-i | 125KM舒适型 → 245KM尊贵型 | CLTC 续航参与 RANGE |
| 54 海狮05 | 220启航版 → 305智航版 | POWER 由「无差异」变为 0-100 数值差异 |
| 25 元UP / 27 海豚 / 28 海豹06 | 相邻档互换 | POWER/ADAS 单键 min-max 极端化（0/1） |

## 5. 待决 / 已知限制

- **推荐档位规则**：现在是「价格升序取最后一档（边际 ≥0.05 且 ≥85% 最高分）」。电池阶梯交替定价（125/245km 交替）时
  会指向更贵版本（汉DM-i 199,800 雷达旗舰，而 245 舒适 169,800 分更高、边际 2.58）。建议改为「最高分」或「边际最高」的合格档，需单独决策。
- **单键极端化**：某维度只有一个键有差异时 min-max 直接给 0/1（54 的 POWER、59 的 POWER）。可考虑差异键≤1 时压缩到 [0.25,0.75]，未实施。
- `applies_to`（EV/DM）仅作标签，未在评分侧过滤（同车系按动力型式分表建模，混排极少）。
- 剩余 767 个 `NONE` 键多为长尾布尔/描述项（前照灯/主题/应用等），按「宁缺勿猜」保持不评分。

## 6. 推荐档位规则改为「综合分最高」（2026-11-29 批准）

- **决策**：`TrimScorer` 推荐不再用「价格升序 + 最后一档合格（边际 ≥0.05 且 ≥85% 最高分）」，改为**综合分最高（并列取价低）**；边际收益保留计算与展示，只用于解释「再加钱值不值」。
- **理由（汉DM-i 24 实证）**：价格 16.88 / 16.98 / 17.58 / 17.98 / 18.58 / 18.98 / 19.58 / 19.98 / 22.58 万，125km 与 245km 交替。16.88→16.98 万只差 1000 元，边际 2.58 分/万元；旧规则一路认「合格」，最后停在 **19.98 万激光雷达旗舰（0.740，全系第 4）**，而最高分是 **17.98 万尊贵型（0.825）**——它正是 +1 万把天神之眼 C 从选装变标配、加座椅通风加热/云辇-C 的甜点档。
- **改动**：`TrimScorer.score` 推荐取 argmax（并列价低）；`recommendationText` 改为「推荐 X：综合分 0.83（全系最高）；较上一档边际 +0.75 分/万元」；删除 `ABS_MIN_RATIO`，`MARGINAL_MIN` 降级为文案阈值；新增锯齿阶梯单测 `zigzagLadderRecommendsHighestScoreNotPriciestQualified`。
- **影响（18 台抽样）**：3 台改推更便宜且分数更高的版本——24 → 17.98 万尊贵、45 → 18.38 万旗舰、58 → 8.98 万活力型；59（140KM领先型）、61（850KM后驱激光尊荣型）不变。

## 7. 同步终态数据闸门（2026-11-30 批准，独立能力）

- **问题**：同步的「成功」只看完整性（空/缺/失败），不看数据本身对不对。秦PLUS 串版当时 `sync_status=SUCCESS` 存了两周，系统没有任何提示。
- **实现**：`SyncDataChecks`（纯函数）+ `CarModelService.validateCleaned()`，在 `syncOne` 清洗后执行三项只读校验，命中即追加 note → `PARTIAL`（不前进 `last_sync_at`、不删数据、不阻断增量）：
  1. 版本名续航 vs CLTC（`VersionAlign.rangeMismatch`，复合值任一数字匹配即一致）；
  2. 参数缺列：版本名不在 goodsParams「车型」行里；
  3. 配置款没有任何清洗行。
  只校验 `ACTIVE` 的 `TRIM`；「车型」行缺失时跳过缺列检查。新增 mapper `CarParamCleanMapper.countByVersion`。
- **实测（jobId=18）**：59 全量同步 → `SUCCESS`、无 note、`last_sync_at` 前进，coverage 三个版本 `nameValueMismatch=false`；11 海狮06EV → `PARTIAL`、note=「图片失败1张;4 个版本无参数（605领航版（天神之眼B）、710远航版（天神之眼B）等 4 个）」、`last_sync_at` 保持 2026-10-21 未前进。
- **边界**：`CLEAN_ONE`/`CLEAN_BACKFILL` 属运维域，不写车型状态，闸门不介入；闸门只让问题可见，不自动修复（修复靠重清洗/回源）。
