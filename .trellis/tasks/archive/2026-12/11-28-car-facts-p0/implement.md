# 实施记录：车辆事实知识底座 P0（11-28-car-facts-p0）

## 交付

### 迁移（V31–V33，已应用）

- `V31__car_fact_base.sql`：`car_model.vehicle_class/vehicle_class_override`、`car_version.trim_type/status`、
  `sparkora_car_price`、`sparkora_car_param_dict`、`(model_id, version_id)` 索引。
- `V32__car_fact_views.sql`：`v_car_trim_overview` / `v_car_trim_fact` / `v_car_price_ladder` / `v_car_coverage`。
- `V33__car_fact_dict_seed.sql`：101 个参数字典种子（维度/权重/别名）。

### 后端

| 文件 | 作用 |
|---|---|
| `car/fact/FactModels.java` | 事实 DTO（FactValue/TrimBrief/DiffLine/TrimRank/FactQuestion…） |
| `car/fact/VehicleClass.java`、`VehicleProfile.java` | 车辆类型枚举与档位权重（22/20/8/15/25/10 家用默认） |
| `car/fact/VehicleClassClassifier.java` | 纯函数分类：MPV→性能→越野→商务→SUV(≥1650)→轿车(<1600)→轴距兜底→默认 |
| `car/fact/TrimScorer.java` | 纯函数评分：min-max + 维度权重 + 边际收益（≥0.05 分/万元 & ≥85% 最高分） |
| `car/fact/FactCardRenderer.java` | 确定性事实卡文本 + `fact:<table>:<id>` 证据 + 6000 字截断 |
| `car/fact/CarFactService.java` | resolve/listTrims/compare/rank/coverage/answer/backfill；重复键去重、复合值取基础值、错位检出 |
| `web/controller/CarFactController.java` | `/api/car/facts/*`（三角色读，ADMIN 回填） |
| `qa/service/QaIntentRouter.java` | 规则路由：RANK > COMPARE > FACT_LOOKUP > NARRATIVE > NONE |
| `qa/service/QaService.java` | 事实路径分支 + `answer-fact.st` + 事实路径 16384 tokens（普通 8192）；失败/无数据回退 RAG |
| `prompts/qa/answer-fact.st` | 事实卡专用提示词（禁止跨版本合并、对比用表格、900 字内） |
| `config/AiProperties.java`、`application.yml`、`.env.example` | `AI_QA_FACT_ROUTER_ENABLED`（默认 true，一键回滚） |

### 测试

- `VehicleClassClassifierTest`(7)、`TrimScorerTest`(4)、`FactCardRendererTest`(2)、
  `CarFactServiceTest`(9)、`QaIntentRouterTest`(6)。全仓 `mvn test` **1453 全绿**。

## 真机验收（本地 5662 + 共享 DB）

| 用例 | 结果 |
|---|---|
| 唐EV（61）「不同版本有何区别？性价比最高？」 | 事实路径；3 版本 + 12 项差异表；推荐 **465 850KM后驱激光尊荣型**（0.72，边际 +0.07 分/万元）；citations 含 TRIM_FACT/TRIM_DIFF/TRIM_RECOMMEND |
| 唐EV「850KM尊荣型电池多大」 | 105.792kWh + 版本名；正确区分「850KM尊荣型」与全名 |
| 秦PLUS（59）「哪个版本性价比最高」 | 检出 `220KM卓越型=140km`、`140KM领先型=220km` 错位 → caveat + **拒绝给推荐结论** |
| 叙述题「唐EV 最近新闻」 | 仍走 RAG（NEWS_BODY/MODEL_INFO/PARAM_GROUP），零回归 |
| `POST /api/car/facts/backfill` | 60 车型：分类 51、选装包 2、GUIDE 价 241、字典占位 1677 |

## 关键取舍

- 车名解析取「最长命中」；同长多命中返回空（不猜）→ 回退 RAG。
- 事实卡复用 `RagResult` 载体，`QaService` 下游（落库/配图/引用）零改动。
- `RANK` 优先于 `COMPARE`：推荐卡本身含关键差异，覆盖复合问法。
- 对比题事实卡限 40 项差异、答案 max_tokens 16384：原 2048 实测被 `finish_reason=length` 截断。

## 已知问题 / 后续

1. **P1**：秦PLUS 类「版本名 ↔ 参数列」错位需在清洗/校验层按版本名对齐 + 门禁修复（P0 只检出）。
2. **P1**：生成链路（简报/正文）尚未注入 FactCard。
3. **P2**：`CarChunkService` 仍只切第一个版本；参数向量块停写与清理未做（问答已不依赖）。
4. 字典 1677 个占位键仍为 `dimension=NONE`，需按需补维度/权重（coverage 可观测）。

## 版本-参数错位修复（2026-11-28，后续提交）

- 根因：`goodsAttrList` 与 `goodsParams` 的版本列顺序不一致（秦PLUS 59：attrs `[卓越,领先,超越]`，params「车型」行 `[领先,超越,卓越]`）；`persistVersions` 按 attrs 写 `sort_order`，`cleanForModel` 按 `values_json` 下标对齐 → 整列串版。
- 代码：`cleanForModel` 按「车型」列头名建立「版本→值列」映射（缺失回退下标 + WARN）；`persistVersions` 按列头重排 `sort_order`；清洗后校验「版本名续航 vs CLTC」（复合值任一数字匹配即一致）。
- 范围：61 台中 17 台真实顺序不一致；其余为命名/空格差异。
- 数据修复：`CLEAN_BACKFILL(force=true)` 重跑 50 台（逻辑删旧 + 插新，active 43,627 行）；`VECTOR_REBUILD` 定向 17 台成功 17/17。
- 验证：17 台 `coverage.nameValueMismatch` 全 0；59 推荐 **220KM超越型**（0.59，边际 +0.12 分/万元）；61 仍推荐 465。
- 例外：2026款海狮06EV（11）的 4 个「天神之眼B」版本在 params「车型」行没有对应列（源缺列），无参数可清洗，非错位。

## 版本展示顺序（2026-11-28，后续提交）

- 现象：`/car/59` 版本条依次为「220KM卓越型、140KM领先型、220KM超越型」，与价格顺序不符。
- 根因：`sort_order` 的语义是数据源 goodsParams「车型」行**列顺序**（清洗按列名对齐的兜底依据），与价格无关；详情页 `detail()` 与事实层都直接 `orderByAsc("sort_order")` 展示。存量行还停留在修复前的 attrs 顺序（`CLEAN_BACKFILL` 不重写版本表），两层原因叠加。
- 修复：新增 `CarVersionOrder.BY_PRICE_ASC`（价格升序 → 无价格最后 → `sort_order` → `id`），`CarModelService.detail` 与 `CarFactService.versions()` 统一采用；`sort_order` 保留为源列顺序，展示不再依赖。详情页默认选中 = 最低价版本（`versions[0]`）。
- 验证：59 → 140KM领先型(7.99万)/220KM超越型(9.09万)/220KM卓越型(10.09万)；61、24、11 均为价格升序；`rank` 推荐结论不变（59 仍推荐 220KM超越型 0.59 / +0.12 分·万元）。

## P2 向量收缩 + P1 生成接入（2026-11-30 收尾）

### P2：停写参数/车型信息向量块
- `CarChunkService` 只切 `RIGHTS`（购车权益）；删除 MODEL_INFO / PARAM_GROUP 构造逻辑与不再需要的依赖（groupMapper/cleanMapper/versionMapper）；「参数切块只取第一个版本」的历史限制消失。
- 迁移 `V36__car_vectors_p2_stop_param.sql`：物理删 `vector_store` CAR 域 `PARAM_GROUP`(677)/`MODEL_INFO`(60) 行；逻辑删 `sparkora_car_chunk` 对应行（保留历史）。
- `CarRagService`：车型域只剩权益块（core 为空）时不再按 1/3 配额截断（统一检索 + `applyQuota` 两处）。
- 预期：CAR 参数向量行归零，CAR 块 1,012 → 275（-73%）。

### P1：事实卡注入生成链路 + 数值断言回查
- `CarFactService.factCard(modelId)`：RANK 视角事实卡（版本一览/关键差异/评分/推荐）+ 车型名。
- `VersionService`（主题分支）：锚定车型事实卡注入 user prompt【结构化事实卡】（16k 上限；仿写分支不注入）；字段注入可选，单测 `new` 时为 null 不注入。
- `KnowledgeSearchTool.search`：锚定车型追加 `KB` 命中「车型·FACT_CARD」（snippet 8000 上限；RAG 无命中/低置信时也返回；字段注入可选）。
- `NumericClaimCheck.unknown(content, reference)`（`com.sparkora.ai`，与深度写作 C7 同口径，年份 1900–2099 豁免）：版本正文数值回查，未收录 → `fact_risks` high（与 `DeepWriterService` C7 同形状）。
- 单测：`NumericClaimCheckTest`（5）、`KnowledgeSearchToolTest.anchoredModelInjectsFactCardEvenWhenRagEmpty`；`CarChunkTransactionTest` 夹具改为 RIGHTS 权益车型。
- 全量测试 1,488 全绿。
