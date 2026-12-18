# PRD：车辆事实知识底座 P0（版本事实 + 问答路由）

## 背景

第三代唐EV 问答「不同版本有何区别」返回「知识库未覆盖」。根因：`CarChunkService.buildParamGroupChunks`
只取 `versions.get(0)`，参数被整体向量化且丢失版本维度（`rag_status=OK`，检索正常，是上下文本身缺版本）。
决策见 `docs/design/structured-facts-rag-narrative.md`：**事实走关系库 + 确定性服务，叙述走 RAG**。

## 目标（P0 范围）

1. 事实基座：`vehicle_class` / `trim_type` / `status` / 价格表 / 参数字典 + 视图。
2. 事实服务：`CarFactService`（resolve/listTrims/getFacts/compare/rank/coverage）+ FactCard 渲染。
3. 问答接入：规则版意图路由，FACT/COMPARE/RANK 走事实卡；叙述题仍走原 RAG；开关可回退。
4. 数据回填：60 车型分类、选装包识别、GUIDE 价格、字典种子；覆盖率只读审计。
5. 验证：单测 + 唐EV 三问真机 + 秦PLUS 回归 + 叙述题零回归。

## 非目标（后续阶段）

- 停写参数向量块（P2）；生成链路注入 FactCard（P1）；引用 UI 升级（P1）；MCP（暂不做）；FILTER 意图（P1）。

## 验收标准

- 「第三代唐EV 不同版本有何区别」：列出 3 个在售版本、价格与关键增量，citations 含 `TRIM_DIFF`。
- 「850KM 尊荣型电池多大」：精确值 + 单位（105.792kWh）。
- 「性价比最高」：推荐 465（850KM后驱激光尊荣型），给出边际收益拆解。
- 秦PLUS（model 59）同类问题正确；叙述题（如新闻/口碑）`rag_status`/citations 与改造前一致。
- 事实路径零 embedding 调用；`AI_QA_FACT_ROUTER_ENABLED=false` 时完全回到现状。
- `mvn -q -DskipTests compile`、`mvn test` 通过。

## 关键决策

- 评分只做车系内；选装包/停售不参与排名；`○可选装` 记 50%；缺失中性 0.5 并标记。
- 推荐看边际收益（0.05 分/万元阈值，绝对分 ≥ 最高分 85%），不是只看总分。
- 重复 `param_key` 去重：非空非 `-` > confidence > id 大。
