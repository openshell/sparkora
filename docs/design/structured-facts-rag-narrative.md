# 结构化事实 + RAG 叙述：知识域目标架构（v1 提案）

> 状态：**P0 已实施（2026-11-28）**，P1/P2/P3 待做 ｜ 日期：2026-11-28
> 回链：[系统说明总览](../README.md) ｜ 相关：[车型知识域](../spec/knowledge/car.md) · [检索](../spec/retrieval.md) · [问答](../spec/knowledge/qa.md)
> 背景：第三代唐EV「不同版本有何区别」问答返回「知识库未覆盖」，根因是切块只取第一个版本（`CarChunkService:242`），
> 参数事实被整体向量化后既不完整也不可计算。本方案据此把「事实」与「叙述」分层。

---

## 0. 一页结论

1. **配置/价格事实只存关系库**，由确定性查询与预计算视图提供服务，**不进入向量空间**。
2. **向量库只保留非结构化/半结构化文本**（新闻、手册、通用知识、信源、品牌与风格规范、卖点文案），以及**带溯源的可再生差异陈述**。
3. **LLM 负责三件事**：把口语问题解析成结构化查询（意图 + 实体 + 约束）、把查询结果组织成叙述、在生成链路中受事实卡约束。
4. **每个事实都必须可回指到行**（`table:id`），答案与文章中的数值断言必须携带证据，这是 agent 化的前提。
5. **Agent 化预留**：本方案的工具层（`KnowledgeGateway`）就是未来创作 agent 的工具集；运行记录/步骤/产物/证据四类实体在 P0 就按契约定义，P3 才落地持久化。

---

## 1. 设计原则

| 原则 | 含义 | 反例（当前实现） |
|---|---|---|
| P1 单一事实源 | 配置、价格、版本只存在关系库；所有文本都是视图 | 参数表又被抄成 `PARAM_GROUP` 向量块 |
| P2 可溯源 | 块与断言都带 `ref=(table,id)` | 引用只有 `chunkText` 截断摘要，无法回查 |
| P3 确定性 | 数值、排序、筛选、比较由 SQL/预计算给出 | 用相似度回答「哪个最便宜」 |
| P4 语义只做入口 | embedding 用于实体链接、意图、非结构化召回 | 用 embedding 存事实 |
| P5 最小重建 | 内容哈希 + 视图版本，改一处只重建该处 | 改价触发全车型重嵌 |
| P6 单向派生 | 事实 → 视图 → 文本 → 向量，禁止反向写回 | —（新增约束） |

---

## 2. 目标分层

```
┌─ L5 编排层（P3，agent）─────────────── 规划 / 工具调用 / 步骤日志 / 产物与门禁
├─ L4 合成与校验层 ──────────────────── 叙述生成 · 断言抽取 · 事实校验 · 引用绑定
├─ L3 语义层（向量库，收缩后）───────── 新闻 · 手册 · 通用知识 · 信源 · 品牌/风格 · 卖点文案 ·（可选）差异陈述
├─ L2 入口层 ────────────────────────── 意图路由 · 实体链接（车型/版本/参数/别名）· 查询构造
├─ L1 事实服务层 ────────────────────── FactQuery API / FactTool（确定性、幂等、可引用、可单测）
└─ L0 事实层（关系库）───────────────── 车型/年款/配置款/参数字典/清洗值/价格 + 物化视图
```

### 2.1 L0 事实层

现有表已具备大部分基座，缺的是**版本语义、价格语义、字典与派生视图**：

| 现有 | 现状 | 缺口 |
|---|---|---|
| `sparkora_car_model` | 车系级（name/price_range/features/rights） | 价格区间只是派生展示，不能当版本事实 |
| `sparkora_car_version` | `version_name/price/price_remark/sort_order` | 无 `trim_type`（配置款/选装包/特别版）、无价格类型与时效 |
| `sparkora_car_param` + `sparkora_car_param_clean` | 已类型化：`value_type/numeric_value/unit/enum_value/list_values/raw_value/clean_method/confidence` | 无参数字典（规范键/别名/决策权重） |
| `sparkora_car_chunk` | 有 `version_id` 列但**从未写入** | 说明 schema 早已预留版本维度，是构建器未使用 |

新增（Flyway `V30+`，仅提案）：

| 表 | 关键列 | 用途 |
|---|---|---|
| `sparkora_car_param_dict` | `canonical_key`(唯一) · `display_name` · `aliases`(JSON) · `unit` · `value_type` · `group_hint` · `applies_to`(EV/DM/ALL) · `decision_weight`(0~1) | 跨年款/跨版本同名参数归一；为 diff 与「性价比」权重提供依据 |
| `sparkora_car_price` | `version_id` · `price_type`(GUIDE/LIMITED/SUBSIDIZED) · `amount` · `effective_from` · `effective_to` · `source` | 价格事实单一来源；`car_version.price` 保留为 GUIDE 的冗余快照 |
| `sparkora_car_version.trim_type` | `TRIM`/`OPTION_PACK`/`SPECIAL` | 「四驱线控选装包」不参与版本对比 |
| `sparkora_car_version.status` | `ACTIVE`/`DISCONTINUED` | 停产版本保留可查、不参与推荐 |
| `sparkora_car_source_snapshot` | `model_id/goods_id` · `fetched_at` · `payload_hash` · `raw_ref` | 抓取快照与追溯，支撑增量与复盘 |

物化视图（可先用普通视图，P1 再物化）：

| 视图 | 粒度 | 内容 |
|---|---|---|
| `v_car_trim_fact` | trim × param | 规范键、展示名、清洗值、数值/单位/枚举/列表、置信度、`param_id` |
| `v_car_trim_overview` | trim | 版本名、价格（按类型）、动力形式、年款、卖点、`trim_type/status` |
| `v_car_trim_diff` | (model, trimA, trimB, param) | 仅差异行：`base_value/compare_value/delta_numeric/unit/diff_kind` |
| `v_car_price_ladder` | model | 版本按价格排序 + 相邻价差 + 对应续航/电池 |
| `v_car_coverage` | model × trim | 参数总数/清洗数/缺失键/块数/最近构建时间 |

### 2.2 L1 事实服务层（核心新增）

一个只读、确定性、可引用的服务（`CarFactService`），**不经过向量**，供问答、简报、正文、未来 agent 共用：

| 方法 | 入参 | 出参（均带 `ref`） |
|---|---|---|
| `resolveModel(text)` | 口语车名 | `[{modelId,name,score,matchedBy:NAME|ALIAS|EMBED}]` |
| `listTrims(modelId)` | 车系 | 版本列表：名称/价格/动力/续航（关键摘要） |
| `getFacts(modelId, trimId, keys[])` | 版本 + 参数键 | `FactValue[]{key,displayName,value,unit,type,confidence,paramId}` |
| `compare(modelId, trimA, trimB, groups[]?)` | 两版本 | `DiffRow[]{key,base,compare,delta,unit,diffKind,paramId}` |
| `rank(modelId, profile, constraints)` | 权重档 + 约束（如 `range>=800`） | `RankRow[]{trimId,score,rank,breakdown[]}` |
| `coverage(modelId)` | 车系 | 缺失键、无清洗版本、无块版本 |

约定：

- **返回结构化 JSON，同时提供 `renderFactCard()`** 把结果渲染成稳定的 prompt 文本（键值 + 单位 + `fact:car_param_clean:<id>` 标记），供生成链路直接注入。
- 全部方法**幂等只读**、可单测、延迟目标 < 50ms（视图/索引后），**不调用 embedding**。
- 事实卡带 `asOf`（数据时间）与 `sourceState`（OK/EMPTY/INCOMPLETE），生成侧可据此声明时效与缺口。

### 2.3 L2 入口层

意图分类（规则优先 + LLM 结构化输出兜底），实体为车型/版本/参数/约束：

| 意图 | 触发例 | 主路径 | 兜底 |
|---|---|---|---|
| `FACT_LOOKUP` | 「730KM版电池多大」 | `getFacts` | 参数键模糊 → 字典别名 → embedding 链接键名（**只链接，不取数**） |
| `COMPARE` | 「不同版本有何区别」 | `compare`（全键 diff，决策权重排序） | 无 trim 指定 → `listTrims` 后两两 diff 摘要 |
| `RANK/RECOMMEND` | 「性价比最高」 | `rank(profile, constraints)` | 权重未定义 → 返回候选与权衡，不硬给结论 |
| `FILTER/SORT` | 「800km 以上最便宜」 | SQL 约束查询 | — |
| `NARRATIVE` | 「口碑/评测/新闻」 | 向量检索（L3） | — |
| `COMPOUND` | 「和唐L怎么选，顺便说说改款」 | facts 两段 + narrative 一段，事实优先 | 冲突记日志并以事实为准 |
| `UNKNOWN` | 模糊 | 澄清或 narrative | — |

实体链接允许用 embedding（版本别名「四驱版」「旗舰」→ trim），但其输出必须落到 `trim_id/param_id`，**事实仍从 L1 取**。

### 2.4 L3 语义层（向量库范围收缩）

| 保留进向量库 | 理由 |
|---|---|
| `sparkora_news_doc` / 用户信源 | 纯叙述，语义召回价值高 |
| `sparkora_kb_chunk`（通用知识/手册/规范） | 长文本、非结构化 |
| 品牌规范、风格样本（`sparkora_style_profile` 相关文本） | 创作 agent 的风格约束 |
| 官网卖点/介绍/选装包描述 | 人写的营销语言，数值不权威 |
| **（可选）`DIFF_STATEMENT`** | 由 `v_car_trim_diff` 生成的「A 比 B 多 X」句子；**查询时生成优先**，落库时必须带 `evidence` 且随 diff 重建 |

| 移出向量库 | 处理 |
|---|---|
| `PARAM_GROUP` 参数表块（1642 块） | 由 L1 事实卡替代；`sparkora_car_chunk` 保留历史行与 `version_id` 但不再写入/检索 |
| `MODEL_INFO` 价格区间块 | 改为 `v_car_trim_overview` 渲染 |
| `RIGHTS` 权益块 | 若为条款文本，归入 KB/叙述层并带 `model_id` 元数据 |

统一 chunk 元数据（新增字段，10-03 E1 store 的 `metadata` 已可承载）：

```
domain        CAR|KB|NEWS|SOURCE|BRAND|DIFF
refType       trim|param|news_doc|kb_chunk|style|statement
refId         对应行 id（必须）
modelId/versionId/paramId  可空，供过滤
chunkType     语义类型（仅叙述层仍用 PARAM_GROUP 之类旧值做兼容映射）
contentHash   增量重嵌依据
embeddingModel / asOf / sourceType / category / url / authorityTier（沿用）
```

### 2.5 L4 合成与校验

- 事实路径产出 `FactCard`（结构化 + 渲染文本），叙述路径产出 `NarrativeHit[]`。
- 合成顺序：**先事实结论，后叙述补充**；两者冲突时事实胜出并记 `fact_conflict` 日志。
- 引用模型升级：`Citation{kind: FACT|DOC, refType, refId, label, excerpt?}`；前端 `CitationList` 增加「参数/版本」徽标，点击可定位到车型详情对应版本。
- **断言级校验**：从生成文本抽取数值断言（正则 + LLM），逐条与 `FactCard` 比对；不一致 → `fact_risks`（现有机制延伸）或按策略阻断发布。
- 现有 `rag_citations` 字段兼容：保持 JSON 结构，新增 `kind/refType/refId`，旧消费方忽略新字段即可。

---

## 3. 清洗规范（事实层的输入质量）

| 问题 | 规范 |
|---|---|
| 复合值 `850/770（四驱）`、`7.2/4.3` | 拆 `base` + `variant` + `condition`，保留 `raw_value` |
| 区间 `910-2113L` | `value_min/value_max` + 单位 |
| `-` / `无` / `可选装` / 空 | 四态：`NA`/`NO`/`OPTIONAL`/`MISSING`，禁止统一为 null |
| 脚注 `*`/`（详见备注）` | 剥离到 `note`，不污染 `numeric_value` |
| 模块重复推送 | 按 `(trim, group, canonical_key)` 去重 |
| **模块间版本列顺序不一致** | **按版本名/id 对齐，禁止按下标**（`cleanForModel` 现按 `values_json` 下标对齐，需加名称校验） |
| 同名不同价 | 视为不同 trim（年款/销售网络区分），不合并 |

质检闸门（同步任务内执行，失败 → `PARTIAL` + 明细）：

1. **完整性**：每个 trim 的清洗参数条数应相近；某 trim 为 0 而其他正常 → 报错。
2. **对齐性**：车系内全部 trim 参数 100% 相同但价格不同 → 疑似错位，进人工复核。
3. **量纲一致性**：同 `canonical_key` 全车系统一单位。
4. **合理性**：续航/电池/整备质量/价格大致单调；0-100 与功率量级匹配。
5. **覆盖率**：`v_car_coverage` 中每个 ACTIVE trim 必须 `cleaned>0`，否则阻止该车型 `SUCCESS`。

AI 兜底（现有 `AiParamCleaner`）保留，但必须落 `clean_method=AI/FALLBACK` + `confidence`，低置信进复核队列，不允许直接成为事实。

---

## 4. 生成链路如何消费（自媒体创作）

| 环节 | 现状 | 目标 |
|---|---|---|
| 简报 | 注入 top-K 参数块 + 覆盖度声明 | 注入 `FactCard`（全量、按决策权重裁剪）+ 机器生成的缺失键清单 |
| 正文 | 事实风险靠 LLM 自评 | 数值断言与 FactCard 对照校验；每个数字可回指 `param_id` |
| 编辑 | 人工看引用摘要 | 引用面板展示「版本 + 参数 + 值 + 数据时间」，可直接跳详情页 |
| 配图 | 依赖 NEWS/图库 | 不变（叙述层） |
| 发布 | 现状门禁 | 校验策略可配：数值冲突 → 阻断/警告；证据缺失 → 警告 |

要点：**参数块不再参与生成召回**，避免「top-K 缺项 → 模型说未覆盖」与「多版本串值」两类问题同时消失。

---

## 5. Agent 化预留（重点）

本系统已有固定流水线（项目 → 简报 → 多版本 → 编辑 → 配图 → 发布）与深度研究子链路（`ResearchPlannerService` / `SubAgentRunner` / `FactSheetService` / `DeepWriterService` / `SearchToolCallbacks`）。
Agent 化不是重写，而是**把固定步骤换成工具 + 计划**，因此现在就要把契约定对。

### 5.1 工具契约（P0 定义，P1 起逐个实现）

| 工具 | 类型 | 入参要点 | 出参要点 | 成本 |
|---|---|---|---|---|
| `car.resolve` | fact | `text` | `modelId/name/confidence` | 极低 |
| `car.trims` | fact | `modelId` | 版本+价格+关键摘要 | 低 |
| `car.facts` | fact | `modelId, trimId, keys[]` | 值+单位+`paramId` | 低 |
| `car.compare` | fact | `modelId, trimA, trimB, groups[]` | 差异行+`paramId` | 低 |
| `car.rank` | fact+profile | `modelId, constraints, weights` | 排名+拆解 | 低 |
| `car.coverage` | fact | `modelId` | 缺失键/陈旧标记 | 极低 |
| `news.search` | narrative | `query, filters, k` | 命中+`docId` | 中（embedding） |
| `kb.search` | narrative | `query, k` | 命中+`chunkId` | 中 |
| `source.search` | narrative | 同上 | 同上 + `url/authorityTier` | 中 |
| `brand.guidelines` | narrative | `topic` | 规范条款+`refId` | 低 |
| `style.apply` | narrative | `profileId, draft` | 改写建议 | 高（LLM） |
| `article.draft` | generate | `briefId, styleId, anchors` | `versionId` | 高 |
| `article.verify` | verify | `versionId` | 断言×证据×冲突 | 中 |
| `publish.draft` | side-effect | `versionId` | 草稿 id | 高，需人工确认 |

统一约束：**只读工具幂等**；副作用工具必须显式授权、可重放检查、绝不自动重试（沿用 `/publish` 非幂等教训）。

### 5.2 网关抽象

```java
interface KnowledgeGateway {
    List<FactRef> facts(FactQuery q);          // L1，确定性
    List<NarrativeHit> narrate(NarrativeQuery q); // L3，语义
}
```

- 域以 provider 注册（CAR/KB/NEWS/SOURCE/BRAND），agent 与业务代码都只依赖网关，**不直接写 SQL、不直接调向量库**。
- 工具契约按 **JSON in/out、无状态、可序列化**设计；**2026-11-28 决策：暂不暴露 MCP**，后续若要外部复用（编辑器/其他 agent），加一层适配即可，无需改内部实现。
- 现有 `SearchToolCallbacks`（Spring AI ToolCallback 按需工厂）已是正确形态：**不产出全局 Tool Bean**，由编排方显式装配，避免模型意外触发工具。

### 5.3 运行模型（P0 定义，P3 落表）

| 实体 | 字段（提案） | 说明 |
|---|---|---|
| `AgentRun` | `id, goal, projectId, status, budgetTokens, budgetMs, startedAt, endedAt` | 一次创作任务 |
| `AgentStep` | `runId, seq, plan, toolName, inputJson, outputRef, tokens, latencyMs, status` | 可回放 |
| `Artifact` | `runId, kind(BRIEF/VERSION/PUBLISH/IMAGE), refId` | 复用现有实体，不重复存正文 |
| `Evidence` | `runId, claimId, refType, refId, excerpt, verified` | 断言级证据，发布门禁依据 |

与现有流水线映射：`Artifact` 直接指向 `sparkora_article_brief/version`，`ProjectStatusService` 仍是状态唯一写者；agent 只是**换一种驱动方式**，不新增状态机。

### 5.4 护栏（agent 必需）

- **事实工具永远确定性**：agent 不许用 LLM 计算结果数字。
- **证据强制**：正文数值断言无 `Evidence` → 警告；高风险断言 → 阻断发布。
- **预算**：tokens/时长/工具调用次数上限，超限降级为固定流水线。
- **幂等与重试**：读工具可重试；发布等副作用工具禁止自动重试。
- **越权**：工具按角色（ADMIN/EDITOR/VIEWER）过滤；viewer 只读。
- **可回放**：`AgentStep` 足以复现一次产出，便于审计与评测。

---

## 6. 分阶段落地

| 阶段 | 范围 | 交付 | 验收 |
|---|---|---|---|
| **P0** 事实可用 | 参数字典 + 价格表 + `v_car_trim_*` 视图 + `CarFactService` + QA 意图路由（FACT/COMPARE/RANK 先走事实） | 版本对比与性价比问题不再「未覆盖」 | model 61 三问：版本差异、某版本参数、性价比，均给出带 `paramId` 的答案；单车型参数问法零回归 |
| **P1** 质量与生成接入 | 覆盖率审计 + 对齐/合理性闸门 + 生成链路注入 FactCard + 断言校验 | 简报/正文数值可溯源 | 生成文 `fact_risks` 数值类下降；断言行 100% 有证据 |
| **P2** 向量收缩 | **直接停写**（无只读兼容期）`PARAM_GROUP`/`MODEL_INFO` 向量块并清理旧行；`sparkora_car_chunk` 仅保留叙述性块；差异陈述按需生成 | 向量库规模降一个量级 | 同一评估集语义召回不降；重嵌量下降 ≥70%；CAR 参数向量行归零 |
| **P3** Agent | 工具集全量 + `AgentRun/Step/Artifact/Evidence` + 校验门禁 + MCP 暴露 | 「选题→成稿→校验→发布」可编排 | 一次 run 可回放；无证据数值断言 0 条进入发布 |

迁移期策略：P0–P1 **双通道影子运行**（事实路径与旧 RAG 并行，记录差异），P2 再切主路径；旧 `car_chunk` 行与向量在 P2 按域清理（`VectorStoreService.deleteByRef`）。

**实施状态（2026-11-30）**：
- **P0 事实可用**：已完成（`be3e438`；之后补版本对齐修复 `8f5d476`/`911734d`、字典三层治理 `63d03a6`、推荐口径改为最高分 `f28b05e`、同步终态闸门 `4c513bc`）。
- **P1 质量与生成接入**：对齐/合理性闸门 = 同步终态闸门（`SyncDataChecks`）+ 读侧 `nameValueMismatch` 拒绝推荐；覆盖率审计 = `/api/car/facts/models/{id}/coverage` + `/api/car/facts/dict/stats`；**FactCard 注入** = `CarFactService.factCard` → `VersionService`（主题分支 user prompt）+ `KnowledgeSearchTool`（锚定车型 FACT_CARD 命中）→ 简报/深度写作 fact_sheet；**断言校验** = `NumericClaimCheck` 版本正文数值回查（未收录 → `fact_risks` high；深度写作原有 C7 白名单回查不动）。P1 基本收口。
- **P2 向量收缩**：已完成（`CarChunkService` 只切 `RIGHTS`；迁移 `V36` 清理 `vector_store` CAR 域 `PARAM_GROUP` 677 + `MODEL_INFO` 60 行与 `sparkora_car_chunk` 对应行；`CarRagService` 无核心车型块时权益块不再被 1/3 配额截断）。CAR 参数向量行归零，CAR 重嵌量从 ~1,012 块降到 ~275 块（-73%）。
- **P3 Agent**：未开始（按 §10.3 暂不暴露 MCP）。

---

## 7. 指标

| 指标 | 定义 | 目标 |
|---|---|---|
| 版本混淆率 | 答案中数值归属错误 trim 的比例 | < 1% |
| 事实错误率 | 数值断言与 FactCard 不一致比例 | 0（门禁拦截） |
| 覆盖缺口率 | 有数据的车系仍回「未覆盖」的比例 | < 2% |
| 对比题正确率 | 差异题命中全部关键差异项 | ≥ 95% |
| 事实延迟 | `CarFactService` P95 | < 50ms |
| 重嵌量 | 单次数据变更触发的 embedding 条数 | 仅变化块 |
| Agent 可回放率 | 有完整 Step/Evidence 的 run 占比 | 100% |

评估集：每车系 8–10 题 × 6 意图（查值/对比/推荐/筛选/叙述/复合），断言「引用含正确 `trimId/paramId` 且无串版本」。

---

## 8. 风险与待决

| 风险 | 缓解 |
|---|---|
| 参数字典覆盖不足，口语映射失败 | 别名表 + embedding 仅做键名链接 + 低置信澄清，不猜 |
| 物化视图陈旧 | 参数域指纹变化事件驱动刷新；`asOf` 随事实返回 |
| 双写漂移 | 严格 P6 单向派生；禁止在文本块里手改事实 |
| 纯结构化「听不懂人话」 | 意图路由兜底 narrative + 澄清；评估集覆盖口语变体 |
| 迁移期两套答案不一致 | 影子运行 + 差异日志，先比后切 |

**已决（2026-11-28）**：三项均已有结论，见 §10（性价比权重与评分规范 / P2 直接停写 / 暂不暴露 MCP）。

---

## 9. 与现有实现的差异清单（便于评估改动面）

| 现状 | 目标 | 影响文件（示例） |
|---|---|---|
| 切块只取第一个版本 | 参数不进块；版本差异由视图+服务提供 | `CarChunkService`、`CarRagService` |
| `PARAM_GROUP` 占生成召回 | FactCard 注入 | `BriefService`、`VersionService`、`KnowledgeSearchTool` |
| 引用只有 `chunkText` | 引用带 `refType/refId` | `Citation`、`CitationList.vue`、`rag_citations` 消费方 |
| 问答无意图路由 | 路由 + 事实/叙述分流 | `QaService`、新增 `IntentRouter` |
| 清洗按列下标对齐 | 按版本名对齐 + 闸门 | `CarCleanService`、`CarChunkService` |
| 无覆盖率审计 | `v_car_coverage` + 同步终态校验 | `CarSyncJobService`、知识中心 UI |

---

## 10. 决策记录（2026-11-28）

### 10.1 性价比评分规范（`car.rank`）

**范围**：只做**车系内比较**（同一 `model_id` 的 ACTIVE trim）；选装包、停售版本不参与排名；分值不跨车系横向比较。

**维度（6 个）**：用户所列 5 维中「空间」与「舒适」拆开——同车系内轴距/车长几乎相同，版本差异主要落在舒适与座舱配置；若坚持 5 维，把「舒适与座舱」并入「空间」即可（权重相加，排序不变）。

| 维度 | 组成 | 方向 |
|---|---|---|
| 价格 | 有效价（`GUIDE`/`LIMITED` 取最低在售价） | 越低越好 |
| 续航与能耗 | EV：CLTC 续航 + 百公里电耗；DM：纯电续航 + 亏电油耗 | 续航越高、能耗越低越好 |
| 动力 | 0-100（反比）+ 电机/发动机功率 + 驱动形式（四驱加分） | 越高越好 |
| 空间 | 轴距、车长、后备厢、座椅布局/座位数 | 越大越好 |
| 智驾与安全 | 辅助驾驶等级、激光雷达、领航辅助、AEB/ESA 等主动安全项 | 越全越好 |
| 舒适与座舱 | 悬架（空悬/电控减振）、座椅功能、音响、冰箱、大屏、HUD | 越全越好 |

**车型档位（profile）与权重（合计 100）**：

| profile | 判定规则（按序命中） | 价格 | 续航能耗 | 动力 | 空间 | 智驾安全 | 舒适座舱 |
|---|---|---|---|---|---|---|---|
| 家用 SUV/MPV（**默认**） | 座椅布局含 `2+2+2`/`2+2+3`（MPV）；或车高 ≥1650 且 `2+3` | 22 | 20 | 8 | 15 | **25** | 10 |
| 家用轿车/代步 | 车高 <1600 且轴距 <2800 | 30 | 25 | 15 | 12 | 13 | 5 |
| 性能/运动 | 0-100 ≤4.0s，或命名含 性能/GT/RS | 15 | 18 | **30** | 8 | 15 | 14 |
| 商务/豪华 | 命名含 商务/行政/豪华，或 MPV 且价格带 ≥30 万 | 12 | 18 | 8 | 18 | 24 | **20** |
| 越野/皮卡 | 命名含 皮卡/越野，或具备差速锁/坦克掉头等 | 18 | 15 | 25 | 18 | 15 | 9 |

**为什么家用档这么定**：家用第一诉求是安全（智驾与主动安全强相关，给最高 25）；价格给 22 但不给更高——权重过半会退化成「永远推荐最低配」；续航 20 对应纯电家用的核心焦虑；空间 15 因为同车系内差异有限；舒适 10、动力 8 属"够用即可"。

**车辆类型来源**：`car_model` 新增 `vehicle_class`（`SUV/MPV/SEDAN/PERFORMANCE/BUSINESS/OFFROAD`）+ `vehicle_class_override`（人工覆盖，优先于规则）。分类由参数推导（座椅布局、车高、轴距、0-100、命名关键词），无法判定时落**家用默认档**并在输出里标 `profileSource=RULE|OVERRIDE|DEFAULT`。

**归一化与缺失**：

- 车系内 min-max；价格反序（最低价 = 1）。
- 某维度在本车系内方差为 0（如空间完全相同）→ 该维度不参与，剩余权重重新归一化（不改变排序，只影响绝对分）。
- 缺失 → 中性 0.5 + `confidence` 标记；某维度缺失超过半数 trim → 剔除该维度并输出「数据不足」，**不静默给 0**。
- 枚举型维度按参数字典分档累加后封顶（如 天神之眼 C=0.4 / B=0.8 / A=1.0；激光雷达 +0.2；城市领航 +0.2）。

**边际性价比（解释"再加钱值不值"，不决定推荐档）**：

1. trim 按有效价升序；
2. 相邻计算 `Δ价值分 / Δ万元`；
3. **推荐 = 综合分最高的版本（并列取价低）**——11-29 决策改口径：原「边际首次跌破阈值前的最后一档 + ≥85% 最高分」在**锯齿阶梯**（两种电池交替定价）上会失真。汉DM-i 价格 16.88 → 16.98 万只差 1000 元，边际高达 2.58 分/万元；规则一路认合格，最后推到 19.98 万的激光雷达旗舰，而它只是全系第 4 名（0.740 vs 最高 0.825）；
4. 边际收益仍逐档计算并展示，用于回答「再往上加一档值不值」（如「旗舰多 2 万只换城市领航 + 激光雷达」）；「最高分」与「边际最优」不一致时，结论文本需同时说明。

**输出**：

```
{ modelId, profile, profileSource, asOf,
  ranks: [{trimId, score, rank,
           marginal: {deltaScore, deltaPrice, per10k},
           breakdown: [{dim, raw, norm, weight, contribution}],
           confidence, missingDims[]}],
  recommendation: {trimId, reason, tradeoff},
  caveats: [] }
```

**唐EV 校验（示意值，实现后回填）**——家用 SUV 档：

| 版本 | 有效价 | 关键增量 | 得分 |
|---|---|---|---|
| 730KM后驱尊贵型 | 187,900 | 天神之眼C、无激光雷达、DiLink100 | ≈0.47 |
| 850KM后驱激光尊荣型 | 207,900 | +2 万：续航+120km、电池+17.1kWh、天神之眼B+激光雷达+城市领航、巨幕屏/冰箱/隔音 | ≈0.67 |
| 850KM后驱激光旗舰型 | 219,900 | +1.2 万：空悬、零重力座椅、22 扬声器、21 寸、四驱可选 | ≈0.63 |

边际：464→465 约 **0.10 分/万元**；465→466 约 **-0.03 分/万元** → **推荐 465（850KM后驱激光尊荣型，同时也是综合分最高）**，与「家用看重安全/续航/舒适，价格不再上探」的直觉一致。

**边界**：选装包不排名但展示价格与内容；停产版本可查参数不参与推荐；单 trim 车系只给规格不排名；跨车系「谁更值」另立口径（本期不做）。

### 10.2 向量策略（已决）

- P2 **直接停写**参数/价格类向量块（`PARAM_GROUP`/`MODEL_INFO`），**无只读兼容期**；同时清理 `vector_store` 中 CAR 参数行与 `sparkora_car_chunk` 对应行（`version_id` 列保留给叙述性块）。
- P0–P1 的「双通道影子运行」只用于答案对比与差异日志，**不改变写入策略**。

### 10.3 工具暴露（已决）

- **暂不暴露 MCP**。契约仍按可序列化、无状态设计，后续开启只加适配层。

### 10.4 参数字典三层治理（11-28-car-dict-scoring，已实施）

**问题**：V33 只策展 101 键，其余 1,678 键以 `NONE` 占位 → 发动机功率/扭矩、油箱、快充、整备质量等数值项不参与评分；唐DM-i 的 POWER 维度只靠电机与 0-100，车系内三版本同分无区分度。

**决策**：
1. **三层**：`scoring_tier` 1 核心 / 2 次要 / 3 长尾 / 0 排除；每维度按 tier 固定预算 **0.70 / 0.20 / 0.10** 归一（`DictWeights`）——维度分是加权平均，必须锁预算，否则长尾键会稀释核心项。
2. **RANGE/POWER 只收数值型长尾键**：布尔「有/无」落这两维是营销功能项（`前排USB充电接口`、`23kW直流充电`），会把噪音当续航/动力差异；布尔类只在 ADAS/COMFORT 评分。
3. **方向与解析数据化**：`higher_better`、`parse_mode`（`DIRECT/FIRST_NUMBER/MAX_NUMBER/DIGIT_SUM`）入库，取代 `LOWER_BETTER`/`NUMERIC_KEYS` 硬编码——顺带修掉 `0-100km/h加速时间` 因 key 命名（连字符 vs 波浪号）未命中而**方向反转**的真实 bug。
4. **显式排除**：价格三键（与 `sparkora_car_price` 重复）、`车型`（列头）、`整车质保`、`排量`（无单调优劣）落 `tier=0` + 原因，不再反复出现在缺口清单。

**结果**：评分键 100 → 1,011，`NONE` 1,678 → 767，排除 7。18 抽样车系 top1 **10 不变 / 8 漂移**，漂移均可归因于「方向修正」与「续航真正参与评分」，但其中交替电池阶梯（125/245km 交替定价）会让「取最后一档合格」的推荐规则指向更贵版本（汉DM-i 199,800）。

**待决（P1）**：~~推荐档位规则是否从「最后一档合格」改为「最高分」或「边际收益最高」的合格档~~ → **已决（11-29）：改为「综合分最高（并列取价低）」**，边际收益保留为「加钱是否划算」的解释，不再参与档位选择。依据：汉DM-i 16.88→16.98 万只差 1000 元、边际 2.58 分/万元，锯齿阶梯会让「最后一档合格」把推荐推到 19.98 万（分数第 4）；18 台抽样里该规则有 3 台把推荐推到更贵的版本（24 汉DM-i 19.98 万、45 汉EV 19.58 万、58 海狮07 10.48 万），改后分别为 17.98 万尊贵（0.825 最高）、18.38 万旗舰、8.98 万活力型；59 秦PLUS、61 唐EV 推荐不变。

---

## 11. P0 实施计划（事实闭环）

**目标**：配置类问题（版本差异、单版本参数、性价比）由结构化事实回答，不再依赖参数向量块；叙述类问题保持现状。
**非目标**：停写向量（P2）、生成链路 FactCard 注入（P1）、引用 UI 升级（P1）、MCP（暂不做）。

| 工作流 | 产出 | 关键文件 |
|---|---|---|
| W0 数据基座 | 3 个迁移：`vehicle_class`/`trim_type`/`status`、`sparkora_car_price`、`sparkora_car_param_dict`、4 个视图、字典种子 | `db/migration/V31~V33` |
| W1 事实服务 | `CarFactService`（resolve/listTrims/getFacts/compare/rank/coverage）、`VehicleClassClassifier`、`TrimScorer`、`FactCard(+Renderer)`、`CarFactController` | `car/fact/*`、`web/controller/CarFactController` |
| W2 问答接入 | `QaIntentRouter`（规则版）+ 事实路径 + `prompts/qa/answer-fact.st` | `qa/service/*`、`resources/prompts/qa/*` |
| W3 回填与审计 | `POST /api/car/facts/backfill`（ADMIN）回填 60 车型分类/价格/字典；`v_car_coverage` 只读审计 | `CarFactService`、`CarModelService` 同步钩子 |
| W4 验证 | 单测（分类/评分/渲染/路由）+ 真机三问（61）+ 回归（59、叙述题） | `src/test/java/com/sparkora/car/fact/*`、`qa/*` |

**顺序与依赖**：W0 → W1（服务）→ W3（回填）→ W1（rank 校验）→ W2 → W4。约 6 人日。
**验收**：§6 P0 行 + 唐EV 三问带 `paramId/trimId`；叙述题 `rag_status`/citations 与现状一致；`mvn test` 全绿；事实路径零 embedding 调用。
**风险**：字典覆盖不足（未映射键仍返回但不参与评分，coverage 报 `dict_missing`）；车名歧义（精确名优先，歧义澄清不猜）；路由误判（事实为空即回退 RAG）。

**实施结论（2026-11-28）**：W0–W4 全部落地（V31–V33 + `car.fact` 包 + `CarFactController` + `QaIntentRouter` + `answer-fact.st`），`mvn test` 1453 全绿。实测校准：唐EV 464→465 边际 **+0.07 分/万元**、465→466 **-0.03**（与 §10.1 示意方向一致，绝对值因枚举饱和而下移）；发现秦PLUS（59）版本名与 CLTC 值错位，P0 只**检出并拒绝推荐**（`nameValueMismatch` + caveat），数据修复属 P1 校验层。
