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
