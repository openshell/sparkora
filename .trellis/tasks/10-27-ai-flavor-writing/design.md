# 设计:正文去 AI 味(P0)

## 1. 问题结构

正文生成链路(深度写作)当前是:

```
writing_blueprint(planner LLM 产出,含 heading/role/narrativeIntent/argumentRelation/gaps)
  → DeepWriterService.write
      system = 事实铁律 + kind 分组 + 排版铁律(节数/每节加粗/段≤5行) + 读者禁词 [+ 风格]
      user   = 目标字数/读者/内容描述
               + 写作蓝图(thesis;读者切入) + 每节(## heading + 角色/论点/叙述意图/与全文关系)
               + 【本节可用证据】 + 【本节约束】
               + 用户锁定需求 + 选定标题 + 禁写断言
  → MetaLeakCleaner(仅 15 条词表)
```

四个叠加效应:

1. **计划书朗读**:写作期被要求逐字沿用 planner 的 heading 与节次,planner 的 AI 腔成为文章骨架。
2. **作者侧元数据入稿**:role/narrativeIntent/argumentRelation/thesis/audienceAngle 是写给作者的,
   模型会「解释自己的论证」,产出「被证实的一半」「另一半不成立」。
3. **缺口章节化**:gaps 通过 COUNTER 节 + coverage 定性指令进入正文,变成「这份结论的边界:还缺哪些数据」。
4. **机械节奏**:固定段数 + 每节至少一处加粗 + 段≤5 行,配合「多用参数」风格,产出均匀的参数罗列与金句。

## 2. 设计原则

- **写作权回归写作模型**:planner 只给「讲什么」,不给「怎么讲」;标题由写作期重写。
- **作者侧与读者侧物理隔离**:作者侧元数据不得进入 user prompt;缺口只进 `gaps`/质量面板。
- **规则分层**:人味规则是跨链路的共享模板(`shared/prose-rules.st`),与 `reader-rules.st` 同范式,
  保持「基础层不反向依赖 deep」的包依赖约定。
- **不改契约**:仅 prompt 内容与 prompt 组装;无 API/DB/配置改动,可直接回滚。

## 3. 详细设计

### D1 新增 `prompts/shared/prose-rules.st`

内容(人味铁律,中文,`# version: v1`):

1. 正文不得把「资料/素材/证据/检索/手册/蓝图/文章本身/结论边界」当叙述对象;禁止交代「哪些数据没有」。
2. 禁模板句:不是 A 而是 B、真正的 X 不是…而是…、先说结论、一句话、换句话说、说到底、值得注意的是、
   这意味着、本质上、核心在于、打个折。
3. 每节不要用加粗金句收尾;不写「行动清单/给读者的建议」式结尾;全文加粗最多 4 处。
4. 句子长短错落,段落 1~4 句皆可,不要每段都是「判断句 + 解释句」。
5. 破折号全文最多 2 处。
6. 参数只在支撑判断时出现,单段最多 3 个数字;能合成一句的不要拆成罗列;禁止照抄配置表/参数表。
7. 用具体主语与动作写;少用「这/它/该车」开头的空泛评述,少用「真正的变量/成熟的组合」这类空转评价。

注入位置:`DeepWriterService.write` 的 system,放在 `layout-rules` 之后、投影硬约束之前。
`VersionService` 主题分支为死路径(410),本轮不接;仿写链路不接。

### D2 投影模式去元数据(`buildBlueprintSections`)

- 头部:`写作蓝图(thesis:…;读者切入:…)` → `全文主张:<thesis>`;`audienceAngle` 不再注入。
- 每节:`## <heading>` + `- 本节角色/本节论点/叙述意图/与全文关系`
  → `第 N 节(建议主题:heading,需改写为面向读者的具体小标题)`
  + `- 本节要讲清:claim`。
- 保留 `【本节可用证据】` 与 coverage 指令(见 D3)。
- 不注入 `role`、`narrativeIntent`、`argumentRelation`(其中含「回应研究假设」)。

### D3 缺口不落正文

- `coverageInstruction`:
  - PARTIAL:「本节只写有证据支撑的部分;未列出的内容不写,不得向读者解释缺口。」
  - MISSING:「本节证据不足:只写能定性说清的内容,不写数字;若没有可写内容,整节跳过,
    不得用『资料未给出/待补齐/无法确认』凑节。」
- 投影硬约束第 1 条重写:按顺序组织;节数以排版铁律为准,相近节可合并;
  标题必须自行改写;禁止照抄建议主题;禁止元叙述标题。
- 投影硬约束第 3 条改为上述「不写缺口」语义。

### D4 蓝图 prompt 侧

`prompts/brief/blueprint-system.st`:

- 新增 `目标分节数:{{sectionRange}}`,节数以该档位为准(3~5 / 5~8 / 8~12,由 `LayoutRules.sectionSpec` 计算)。
- heading 规则:面向读者的具体表达;禁止「边界/还缺哪些数据/不确定/行动清单」式标题;
  不得以交代数据缺口单设一节(缺口只写 `gaps`)。
- COUNTER:用于实质反方论点/风险权衡,不得写成免责声明。
- CONCLUSION:收束到具体判断/事实,不写「行动清单/三种预算/给读者的建议」模板。
- constraints 中「凡手册未覆盖的一律以『资料未给出』表述」删除,改为「手册未覆盖的内容不写;
  确需提及用不带资料来源说明的定性表述一句带过」。

`BlueprintService`:

- `render(...)` 增加 `sectionRange` 参数(取 `LayoutRules.sectionSpec(p.getWordCountTarget()).headings()`)。
- `buildUserPrompt` 增加 `目标分节数:<range>` 行。
- `hypothesesBlock` 文案由「请在论证结构中回应其是否被手册证实或推翻」
  改为「用于判断选题价值;不得在 heading/claim 中出现『假设/证实/推翻』等研究用语」。

### D5 排版与风格

`prompts/deep/write-system-layout.st`:

- 原文「关键数据、核心结论用 **加粗** 突出,每节至少一处;单段不超过 5 行,长段拆分。」
- 改为「关键判断可用 **加粗** 强调,全文最多 4 处,不要每节都加;单段不超过 5 行,长段拆分;段落长短错落。」

`DeepWriterService.layoutRule`:

- 保留节数档位文案,追加「蓝图节次与本节数冲突时,以本节数为准,合并相近的节」。

`prompts/shared/style-enforce.st`:

- 「以上语气、句式、结构与用词特征必须在正文中充分体现,不得只在部分段落贴合。」
- 改为「以上风格自然融入正文即可,不得为体现风格而堆砌参数或生硬模仿;与事实铁律冲突时以事实为准。」

### D6 数值密度

在 `prose-rules.st` 第 6 条与投影硬约束第 2 条之间不新增冲突:数值仍须逐字出手册;
新增的只是「引用时机与密度」限制(单段 ≤3 个数字、能合并则合并、禁照抄配置表)。

### D3b claim 级元话语过滤(首轮验证后补)

- `BlueprintService` 的 `blueprint-system.st`:claim 与 heading 同规则,禁止取证说明,证据不足换论点或省略。
- `DeepWriterService.buildBlueprintSections`:命中 `META_CLAIM`(资料/手册/未给出/未公布/无法确认/只能给出/
  判断规则/数据缺口/证据边界/站不住脚/悬着)的 claim 不下发原文,替换为
  「本节只写有证据支撑的判断;未覆盖的版本或参数不写,也不要解释为什么没写」。
  headings、entryKeys、coverage 判定不变(过滤只作用于注入文案)。
- `prose-rules.st` 第 1/2 条增补:禁信息状态交代与「而不是 / A,不是B」对仗变体。

### D7 兼容与回滚

- 历史蓝图(如 project 68 的 6 节、含元叙述 heading)不迁移:
  写作期按新硬约束重写标题、合并节、跳过纯缺口节,仍能出稿。
- 旧版本正文不重写;`MetaLeakCleaner` 不变(本轮不加新模式)。
- 回滚 = 还原 prompt 模板与 `DeepWriterService`/`BlueprintService` 的组装代码;无数据副作用。

### D8 few-shot 语感样本(P1 增量)

定位:prose-rules 管「不许做什么」,few-shot 管「可以怎么写」;两者叠加,不放宽任何硬约束。

- 文件:`prompts/deep/write-fewshot-a.st` / `write-fewshot-b.st`,各 2 组 bad→good + 1 段约 150 字节奏样本。
- 题材:咖啡机/扫地机/通勤/租房等非汽车、无阿拉伯数字;每组 ≤120 字,整文件 ≤800 字。
- 每组示范一个最小动作:
  1. 参数清单 → 有主语的叙述;
  2. 「换句话说/不是 A 而是 B」→ 具体判断;
  3. 长短句错落、段落 1~4 句的节奏样本。
- 注入顺序:`base + kind + layoutRule + layout + fewshot + readerRules + proseRules + 硬约束 + style`。
  few-shot 在前、规则在后,保证规则近因优先;style 仍在最后。
- 选择:按 `styleName|stylePrompt` 哈希在 A/B 间确定;同一风格稳定,避免同批风格全部同腔。
- 开关:`sparkora.deep.fewshot-enabled` ← `DEEP_FEWSHOT_ENABLED` 默认 true;
  关闭时不注入,可秒级回滚/做 AB。
- 防污染:样本无数字/品牌/车型;模板内显式禁止复用;数值白名单、`MetaLeakCleaner`、投影逻辑均不变。
- 测试:两个文件无 `\d`、无禁用专名;system 恰好一套且顺序正确;A/B 轮换;开关关闭不含样本。

### D9 P1a 完整功能:写作准备 / 写作档案 / 可读性

定位:把「写作模型实际拿到的素材」变成可预览、可调、可复查的产品能力;不引入第二遍 AI 调用。

#### D9.1 写作简报投影(`WriterBriefProjector`)

输入:`blueprint`、`fact_sheet`、`taskBrief`、`WriteOptions`。输出:

```text
WriterBrief {
  readerQuestion?, thesis,
  sections[{sectionId, role, heading, takeaway, coverage, facts[]}],
  stats{sourceSections, keptSections, mergedSections, droppedSections,
        sourceFacts, usedFacts, omittedFacts, perSectionCap},
  warnings[]
}
Fact {key, value?, snippet?, kind: param|background}
```

确定性规则(按顺序):

1. **kind 重算**:`value`(空则 `key`)含数字 → `param`,否则 → `background`。历史 41/41 param 不再直接沿用。
2. **节清洗**:heading/claim 命中 `META_SECTION`(边界/还缺/行动清单/三种预算/不确定/资料/证据缺口/未给出/判断规则/证实/推翻)
   且无映射证据 → 删除;**heading 命中且有证据 → 并入前一节**(不单列,避免写作模型写「边界/方法」节,计入 mergedSections),
   无前置节时保留并标记需改写标题;**仅 claim 命中且有证据 → 保留该节**,claim 由 `writerClaim` 替换为中性指令;
   非元叙述但无证据的节,仅保留最后一节且 role=CONCLUSION 的收束,其余删除。
3. **节数封顶**:`LayoutRules.sectionSpec(target)` 的上限(如 3~5 → 5);超出时从尾部合并相邻非 HOOK 节:
   claim 以「;」拼接、facts 合并后重新限流、保留靠前 heading,记录 mergedSections。
4. **事实限流**:每节 compact=6 / standard=10;按 evidenceMap 原顺序去重后截断;
   输出去掉 confidence/source/alternatives;`snippet` 截 120 字,若与 key/value 重复则丢弃;
   `sourceFacts` = 事实手册总条数,`omittedFacts = sourceFacts - usedFacts`(含未映射到任何节的事实)。
5. **读者问题**:从 `taskBrief.purpose` 取一句;缺失则 null(UI 不渲染该行)。
6. **warnings**:记录被删/合并/截断的 sectionId,供预览抽屉展示,不进入写作 prompt。
7. **legacy**:`materialMode=legacy` 直接走旧 `buildBlueprintSections`,用于回滚;UI 不暴露。

`DeepWriterService.write` 改用 `WriterBrief` 构造 user prompt(逐节 heading/takeaway/facts),
`buildBlueprintSections` 保留为 legacy/测试入口;数值白名单仍按蓝图全量 `entryKeys` 计算。

#### D9.2 选项与接口

`WriteOptions(materialMode, fewShot, fewShotSet)`:

- 默认 `compact / true / auto`;`materialMode` 仅接受 `compact|standard|legacy`,
  `fewShotSet` 仅接受 `auto|A|B`,非法 → 400。
- `auto`:按 `styleName|stylePrompt` 哈希在 A/B 间轮换;显式 A/B 时所有风格同一套。

接口:

- `POST /api/projects/{projectId}/deep/generate`
  body 增 `writeOptions`(可空,空=默认);透传到异步 `runBatch`,逐风格使用。
- `POST /api/projects/{projectId}/deep/write-brief/preview`
  body `{briefId, writingBlueprint?, writeOptions?}`;不落库;ADMIN/EDITOR/VIEWER 可读;
  返回 `WriterBrief` + `stats` + `warnings` + `fewShot{enabled,set}`;错误 400/404。
- `GET /api/projects/{projectId}/deep/write-options`
  返回 `{defaults, materialModes, caps{compact,standard}, fewShotAvailable, fewShotSets}`;
  前端初始化设置与全局开关状态。
- `GET /versions` 仍返回实体,新增 `writeProfile` 字段(JSON 字符串)。

#### D9.3 版本写作档案

Flyway `V30__article_version_write_profile.sql`:

```sql
ALTER TABLE sparkora_article_version ADD COLUMN write_profile TEXT;
```

`ArticleVersionEntity.writeProfile`;`DeepWriterService` 落库:

```json
{"materialMode":"compact","fewShot":true,"fewShotSet":"A",
 "stats":{"sourceSections":6,"keptSections":4,"mergedSections":2,"droppedSections":0,
          "sourceFacts":21,"usedFacts":18,"omittedFacts":3,"perSectionCap":6}}
```

旧版本为 null;前端显示「旧版」。档案是生成时快照,不随正文编辑回写。

#### D9.4 few-shot 注入

- 文件 `prompts/deep/write-fewshot-a.st` / `-b.st`(见 D8)。
- system 顺序:`layout` → few-shot → `reader-rules` → `prose-rules` → 硬约束 → style。
- `fewShot=false` 或全局 `sparkora.deep.fewshot-enabled=false` → 不注入;档案写 false。
- 实际 set 写入 `writeProfile.fewShotSet`;预览接口无 style 时返回 `"auto"`。

#### D9.5 前端交互

**蓝图评审页(`BlueprintReview.vue`)**

- 质量信号下新增「写作准备」卡:
  - 一行文案:「将按精简素材投影:每节 ≤6 条事实;样本按风格自动轮换」
  - 主按钮「预览写作简报」→ `WriterBriefDrawer`
  - 确认后卡片保留,提示「可在下一步调整写作设置」。
- `WriterBriefDrawer.vue`(720px 抽屉):
  - 顶部 stats:保留节数/合并/省略事实/每节上限/样本;
  - 每节:建议主题、本节要讲清、可用事实列表(key + value + snippet);
  - 折叠「未进入写作的事实 N 条」+ warnings;
  - 只读;文案「这份预览就是写作模型看到的素材,不会修改蓝图或事实手册」。

**版本页(`StepVersions.vue`)**

- 风格选择区新增 `WriterSettings.vue`:
  - 开关「去 AI 味语感样本」+ tooltip(用示例教模型把参数写成叙述,不替代事实/结构规则);
  - 分段「素材密度」:精简(每节≤6条,推荐)/ 标准(每节≤10条);
  - 「高级」popover:样本选择 自动/A/B(默认自动,用于对比);
  - 摘要行:「本次:精简素材 · 样本按风格自动」;
  - 设置按项目存 `sessionStorage`,追加生成复用;`/deep/write-options` 失败时用默认值。
- 生成请求带 `writeOptions`;生成中提示追加模式文案。
- 版本卡新增:
  - `writeProfile` 标签:去味 A · 精简 / 标准素材 / 旧版;
  - `ReadabilityChips.vue`:节数、加粗、破折号、模板词、元标题、事实风险;
    有问题时 warning 色 + popover 列出命中短语/标题,只给「删除/改写」提示,不自动改文。
- 可读性用 `useReadability.js` 从 `contentMd` 确定性计算;模板词表与 `prose-rules.st` 同步维护。

#### D9.6 兼容 / 回滚

- 旧客户端不带 `writeOptions` → compact + fewShot + auto;行为变化可接受(本功能默认开启)。
- `materialMode=legacy` 回到旧投影;`DEEP_FEWSHOT_ENABLED=false` 关闭样本。
- V30 只加可空列,回滚代码不删列;旧版本显示「旧版」。
- 预览接口无副作用,可随时下线;UI 只读,不写 brief/version。

#### D9.7 验证

- `WriterBriefProjectorTest`:用 brief 82 的 41 条/21 映射/6 节 fixture,断言 compact 后 4 节、
  S5 无证据元叙述被删、S6 行动清单被删/合并、每节 ≤6、stats 正确;standard=10;legacy 等价旧投影。
- kind:有 value 数字→param、无数字→background;历史全 param 输入也按新规则输出。
- snippet 去重/截断、key 去重、合并后 facts 不超限。
- `DeepWriterServicePromptTest`:prompt 使用投影、无 confidence/source、few-shot 顺序/轮换/开关。
- `DeepController`/`DeepWriterServiceBatchTest`:options 透传、非法值 400、preview 不落库。
- 版本:`writeProfile` 落库并由 `/versions` 返回;旧版 null。
- 前端:`npm run build`;Playwright 可选:预览抽屉打开、设置切换、版本卡档案/可读性渲染。
- 回归:project 68 compact+few-shot 连跑 2 次,对比 v55 硬指标 + 人工盲读。

## 4. 影响面

| 层 | 文件 | 变更 |
|---|---|---|
| prompt | `prompts/shared/prose-rules.st` | 新增 |
| prompt | `prompts/deep/write-fewshot-a.st` / `-b.st` | 新增(P1 few-shot) |
| prompt | `prompts/deep/write-system-layout.st` | 加粗上限/段落节奏 |
| prompt | `prompts/shared/style-enforce.st` | 降调 |
| prompt | `prompts/brief/blueprint-system.st` | heading/gaps/节数/结论约束 |
| Java | `deep/service/DeepWriterService.java` | system 注入 + 投影素材去元数据 + coverage 文案 + few-shot 选择/开关 + writeProfile |
| Java | `deep/service/WriterBriefProjector.java` | 新增:写作简报投影/清洗/限流/stats |
| Java | `deep/service/FactKindRules.java` | 新增:value 型 kind 判定(与 FactSheetService 共用) |
| Java | `web/controller/DeepController.java` | generate options / write-brief preview / write-options |
| DB | `db/migration/V30__article_version_write_profile.sql` | 新增 `write_profile` |
| Domain | `domain/entity/ArticleVersionEntity.java` | `writeProfile` |
| config | `.env.example` / `application.yml` / `DeepProperties` | `DEEP_FEWSHOT_ENABLED`(默认 true) |
| Frontend | `StepBrief.vue` / `BlueprintReview.vue` | 「写作准备」卡 + 预览入口 |
| Frontend | `deep/WriterBriefDrawer.vue` | 新增:写作简报预览抽屉 |
| Frontend | `StepVersions.vue` / `deep/WriterSettings.vue` | 新增:生成设置 + 档案/可读性 |
| Frontend | `deep/ReadabilityChips.vue` / `composables/useReadability.js` | 新增:确定性可读性检查 |
| Frontend | `api/index.js` | generate options / preview / write-options |
| Java | `deep/service/BlueprintService.java` | sectionRange 注入 + 假设文案 |
| Test | `DeepWriterServicePromptTest` / `ProjectionTest` / `BlueprintServiceTest` | 契约断言更新 + 新增反向断言 + few-shot 样本/顺序/轮换/开关断言 |
| Docs | `brief-generation.md` §6 / `version-generation.md` §5 / `article-generation-flow.md` §3 | 契约同步 |

## 5. 验证策略

- 静态:`mvn -q -DskipTests compile`。
- 单测:目标用例 + 全量 `mvn test`。
- Prompt 快照(Mockito 捕获):断言不含元数据字段、含人味规则、含标题改写与缺口禁写指令。
- 线上样本回归:用户在当前实例对 project 68 重新生成一版;人工核对 PRD 验收项
  (标题/模板句/加粗/破折号/节数/数值风险)。
- P1a 投影:用 project 68 brief 82 的 41 条/21 映射/6 节 fixture 单测 compact=4 节、每节 ≤6、stats 正确。
- few-shot A/B:rules-only(v55 基线) vs rules+few-shot(同 brief 连跑 2 次);
  硬指标不劣化 + 人工盲读至少一项改善才保留,否则 `DEEP_FEWSHOT_ENABLED=false`。
- 交互:预览抽屉与写作 prompt 同源(同一 projector);设置切换后请求带参;刷新后版本档案仍在;
  PC 1280 无横向溢出;`npm run build` 通过。
- 若回归仍不达标,进入后续 P1(brief 瘦身/两遍改写),不在本任务内继续加规则。

## 6. 风险

- **规则过严导致内容变薄**:缺口语化禁令可能让模型不敢下判断。用「证据不足就不写」而非「不得下结论」,
  并在验收中保留「判断明确」的人工检查。
- **历史蓝图与新规则冲突**:允许合并/跳过纯缺口节;若用户已确认蓝图,仍以可读性优先。
- **few-shot 同质化/照搬**:所有文章被带成同一腔,或复用样本中的比喻/事实。用 A/B 两套轮换 +
  「只学语气」声明 + 样本零数字/零品牌 + 数值白名单兜底;不达标就关开关。
- **few-shot 与规则冲突**:示例可能暗示违反 prose-rules 的写法。few-shot 放在规则之前,
  并显式写「与下方铁律冲突时以铁律为准」;测试断言规则仍在 system 末尾附近。
- **prompt 变长**:每个样本 ≤800 字,首 token 成本略增;相比第二遍调用可忽略。
- **投影删节过度**:无证据节被删可能损失观点。仅删除「无证据 + 元叙述」;非元叙述无证据的收束保留一节,
  并在预览抽屉展示 warnings;用户可在蓝图阶段改 claim/绑定。
- **设置与预览不一致**:预览必须调用与写作同一个 projector,禁止前端另写规则;单测断言同源。
- **V30 迁移**:只加可空列,旧数据不受影响;回滚代码不删列。提交前跑 Flyway 校验。
- **测试脆弱**:现有测试大量断言 prompt 逐字文案;本次只改被设计变更覆盖的断言,其余不动,
  新断言优先断言语义标记而非整段文案。
