# 实施计划:正文去 AI 味(P0 + few-shot 增量)

## 前置

- 读 `.trellis/spec/backend/ai-rag-guidelines.md`(Prompt 资产化/结构化输出)与 `quality-guidelines.md`(验证不改生产数据)。
- 基线:`mvn -q -DskipTests compile`;记录 `mvn test` 当前 510 用例基线。
- 不改前端、不改接口/表结构;仿写链路不动。

## 步骤

### B1 人味规则模板 + 写作 system 注入
1. 新增 `src/main/resources/prompts/shared/prose-rules.st`(按 design D1 七条,`# version: v1`)。
2. `DeepWriterService.write`:
   - system 拼接顺序:`base + kind + layoutRule + layout + readerRules + proseRules + 投影硬约束`。
   - 使用 `PromptTemplateLoader.render("shared/prose-rules.st", Map.of())`,与 reader-rules 同范式。
3. 验证:`mvn -q -DskipTests compile`。

### B2 投影素材去元数据 + 标题改写 + 缺口禁写
4. `buildBlueprintSections`:
   - 头部只留 `全文主张:<thesis>`(删除 audienceAngle/「写作蓝图」字样)。
   - 节块改 `第 N 节(建议主题:<heading>,需改写为面向读者的具体小标题)` + `- 本节要讲清:<claim>`;
     删除 角色/叙述意图/与全文关系。
5. `write` 投影硬约束第 1 条:按顺序组织;节数以排版铁律为准,相近节可合并;
   标题必须重写;禁止照抄建议主题;禁止「边界/还缺哪些数据/行动清单」等元叙述标题。
   第 3 条:证据不足就不写/可跳过,禁止向读者交代缺口。
6. `coverageInstruction`:按 design D3 改写 PARTIAL/MISSING 文案。
7. 验证:`mvn -q -DskipTests compile`。

### B3 排版、风格、数值密度
8. `prompts/deep/write-system-layout.st`:加粗全文≤4 处、段落长短错落。
9. `DeepWriterService.layoutRule`:追加「蓝图节次与本节数冲突时以本节数为准,合并相近的节」。
10. `prompts/shared/style-enforce.st`:改为自然融入、不得堆砌/生硬模仿、事实优先。
11. 数值密度写进 `prose-rules.st`(单段≤3 个数字、能合并则合并、禁照抄配置表)。
12. 验证:`mvn -q -DskipTests compile`。

### B4 蓝图 prompt 与假设文案
13. `prompts/brief/blueprint-system.st`:
    - 增加 `目标分节数:{{sectionRange}}` 与「节数以该档位为准」。
    - heading 禁元叙述标题、禁以数据缺口单设一节;COUNTER/CONCLUSION 去模板化。
    - 删除「一律以『资料未给出』表述」约束,改为「未覆盖内容不写」。
14. `BlueprintService`:
    - `render` 传 `sectionRange = LayoutRules.sectionSpec(p.getWordCountTarget()).headings()`。
    - `buildUserPrompt` 增加 `目标分节数:` 行。
    - `hypothesesBlock` 去掉「回应是否被手册证实或推翻」,改为禁止研究用语。
15. 验证:`mvn -q -DskipTests compile`。

### B5 单测
16. 更新因契约变化失配的断言(不得削弱,改为新契约):
    - `DeepWriterServicePromptTest`:排版铁律文案、system 含人味规则。
    - `DeepWriterServiceProjectionTest`:节标题块改为「建议主题/需改写」;coverage 指令新文案;
      prompt 不含 `本节角色/叙述意图/与全文关系/读者切入/写作蓝图`。
    - `BlueprintServiceTest`:目标分节数与假设文案(如已有断言)。
17. 新增反向断言:
    - 投影 prompt 不出现 `本节角色`、`叙述意图`、`与全文关系`、`读者切入`、`写作蓝图`。
    - 投影 prompt 含「需改写」与「禁止照抄」。
    - coverage=MISSING 文案不含「定性陈述」诱导,而含「整节跳过/不得凑节」。
    - system 不含「每节至少一处」,含「全文最多 4 处」。
18. 验证:
    `mvn -q test -Dtest='DeepWriterServicePromptTest,DeepWriterServiceProjectionTest,DeepWriterServiceBatchTest,DeepWriterServiceRetryTest,BlueprintServiceTest'`

### B6 规格文档
19. `docs/spec/brief-generation.md` §6:投影模式写作契约更新(标题改写、素材去元数据、缺口禁写、人味规则)。
20. `docs/spec/version-generation.md` §5:共用 prompt 契约段落补充 `prose-rules.st` 与「去元数据」。
21. `docs/article-generation-flow.md` §3「写作按证据映射取用」补充标题改写/缺口不落正文。
22. 核对文档与实现逐字一致(命令/字段/文案)。

### B8 首轮验证后的 claim 级补强
27. `blueprint-system.st`:claim 规则与 heading 同强度(禁取证说明/缺口单节)。
28. `DeepWriterService.buildBlueprintSections`:`META_CLAIM` 命中时替换 claim 注入文案(不动 heading/entryKeys/coverage)。
29. `prose-rules.st`:增补信息状态交代与「而不是/A,不是B」模板禁令。
30. 补单测(claim 替换、system 新禁令),更新文档;重建容器后重跑 project 68 验证。

### B7 回归验证
23. 全量:`mvn test`(510+ 用例)。
24. Prompt 快照:本地跑目标测试,人工确认捕获的 system/user 片段符合 design。
25. 端到端(用户门):在 UI 对 project 68 重新生成一版,按 PRD 验收项逐条核对:
    无元叙述标题、无模板句、加粗≤4、破折号≤2、节数 3~5、`factRisks` 不新增。
26. 记录结果到任务 research/(或 prd Notes):通过/进入后续 P1(brief 瘦身/两遍改写)。

### B9 few-shot 语感样本与注入(P1 增量;已并入 B12-B17 完整功能)
31. 新增 `src/main/resources/prompts/deep/write-fewshot-a.st` / `-b.st`:
    - 各 2 组 bad→good + 1 段约 150 字节奏样本;非汽车题材、无阿拉伯数字/品牌/车型。
    - 头部声明「只学语气/节奏/转写方式;不得复用事实、数字、比喻、专有名词;与铁律冲突时以铁律为准」。
32. `DeepWriterService.write`:
    - 在 `write-system-layout.st` 之后、`shared/reader-rules.st` 之前注入一套(开关关闭则跳过)。
    - 选择:`Math.floorMod((styleName + "|" + stylePrompt).hashCode(), 2)`;空风格用「深度」。
33. 配置:`application.yml` 增 `sparkora.deep.fewshot-enabled: ${DEEP_FEWSHOT_ENABLED:true}`;
    `.env.example` 增 `DEEP_FEWSHOT_ENABLED=true`;代码用 `@Value` 读取,默认 true。
34. 验证:`mvn -q -DskipTests compile`。

### B10 few-shot 单测与文档
35. 单测:
    - 两个样本文件可渲染、含「只学语气」「不得复用」、无 `\d`、无汽车品牌/车型。
    - system 恰好一套;顺序 `layout → few-shot → reader-rules → prose-rules`。
    - 两个不同风格命中不同套(A/B);开关关闭时 system 不含「语感样本」。
36. 文档:`version-generation.md` §5、`brief-generation.md` §6、`article-generation-flow.md` §3
    补 few-shot 位置/轮换/开关/与 prose-rules 的主从关系;`.env.example` 同步。
37. 验证:
    `mvn -q test -Dtest='DeepWriterServicePromptTest,DeepWriterServiceProjectionTest,DeepWriterServiceBatchTest,DeepWriterServiceRetryTest,BlueprintServiceTest,PromptTemplateLoaderTest'`

### B11 few-shot A/B 回归
38. 全量 `mvn test`;`docker compose up -d --build` 后 backend healthy。
39. project 68 同 brief 82 / style 1 连跑 2 次(version 56/57),与 v55 对比:
    - 硬指标:禁词/元标题/加粗/破折号/节数/新增数字/`factRisks`
    - 软指标:配置清单是否转成叙述、句长是否错落、收尾是否具体
40. 结果写回 `prd.md` Notes/Acceptance;若无改善,`DEEP_FEWSHOT_ENABLED=false` 并记录原因。

### B12 写作简报投影 + kind 规则
41. 新增 `deep/service/WriterBriefProjector.java`:
    - 输入 blueprint/factSheet/taskBrief/WriteOptions;输出 sections/stats/warnings(D9.1)。
    - 元叙述无证据节删除;超档合并;compact=6/standard=10;去 confidence/source;snippet 截断去重。
42. 新增 `deep/service/FactKindRules.java`:value/key 含数字→param,否则 background;
    `FactSheetService` 新数据与 projector 历史数据共用。
43. `LayoutRules` 增 `maxSections(Integer)`(解析 `3~5` 的右端),补单测。
44. 新增 `WriterBriefProjectorTest`:brief 82 41/21/6 fixture → compact 4 节、每节 ≤6、stats;
    standard=10;legacy 等价旧投影;kind/去重/合并边界。
45. 验证:`mvn -q test -Dtest='WriterBriefProjectorTest,LayoutRulesTest'`。

### B13 生成选项 +写作档案 + few-shot 接入
46. `WriteOptions` record + 校验(compact|standard|legacy;auto|A|B;默认 compact/true/auto)。
47. `DeepProperties` 增 `fewshotEnabled=true`;`application.yml` 增
    `sparkora.deep.fewshot-enabled: ${DEEP_FEWSHOT_ENABLED:true}`;`.env.example` 同步。
48. `DeepWriterService`:
    - `startBatch/startBatchLegacy` 增 options 重载(旧签名委托默认值);
    - `runBatch` 透传;`write` 用 projector 构造 user prompt,legacy 回旧路径;
    - few-shot 选择/开关按 D8/D9.4;实际 set 写档案。
49. Flyway `V30__article_version_write_profile.sql` 加 `write_profile TEXT`;
    `ArticleVersionEntity.writeProfile`;落库 JSON(D9.3)。
50. 单测:options 默认/非法、prompt 无 confidence/source、few-shot 顺序/轮换/开关、writeProfile 落库。
51. 验证:`mvn -q test -Dtest='DeepWriterServicePromptTest,DeepWriterServiceProjectionTest,DeepWriterServiceBatchTest,DeepWriterServiceRetryTest'`。

### B14 预览与选项接口
52. `DeepController`:
    - `POST /deep/write-brief/preview`(body briefId/writingBlueprint?/writeOptions?,只读,roles 全部);
    - `GET /deep/write-options`(defaults/caps/fewShotAvailable/sets);
    - `POST /deep/generate` 解析并透传 writeOptions,非法 400。
53. `WriterBriefPreview` DTO(不暴露原始 prompt);预览与写作用同一 projector。
54. 单测:preview 不落库、编辑后蓝图生效、非法 options 400、旧客户端默认值。
55. 验证:`mvn -q test -Dtest='DeepControllerTest,DeepWriterServiceBatchTest'`(按实际测试类名调整)。

### B15 前端交互
56. `api/index.js`:`generateDeep` 增 writeOptions;新增 `previewWriterBrief`、`getWriteOptions`。
57. 新增 `deep/WriterSettings.vue`:样本开关、素材密度、高级 A/B、摘要;按项目 sessionStorage。
58. 新增 `deep/WriterBriefDrawer.vue`:stats/sections/facts/warnings;只读;加载/失败态。
59. 新增 `deep/ReadabilityChips.vue` + `composables/useReadability.js`:节数/加粗/破折号/模板词/元标题;
    popover 列命中;版本卡加 `writeProfile` 标签与事实风险入口。
60. `BlueprintReview.vue` 加「写作准备」卡 + 预览入口;`StepVersions.vue` 接入设置/请求/档案/可读性;
    生成中提示带模式;PC 1280 不溢出。
61. 验证:`npm run build`(frontend/);手工走查预览抽屉/开关/刷新后档案。

### B16 文档
62. `docs/spec/version-generation.md`:writeOptions/write_profile/可读性/迁移字段。
63. `docs/spec/brief-generation.md` §6:WriterBrief 投影/清洗/预览接口。
64. `docs/article-generation-flow.md` §3:写作准备→设置→写作→档案/可读性。
65. `.env.example`、`db/migration/README.md`(如列版本)同步;核对字段/文案。

### B17 回归
66. 全量 `mvn test`;`npm run build`;`docker compose up -d --build` 后 healthy。
67. project 68 brief 82/style 1 用 compact+few-shot 连跑 2 次(version 56/57),与 v55 对比硬/软指标;
    记录到 `prd.md` Notes;无改善则 `DEEP_FEWSHOT_ENABLED=false` 并保留投影/档案。
68. 可选 Playwright:预览抽屉打开、设置切换、版本卡档案/可读性渲染。

## 评审门

- B2 完成后自查:确认没有把「全文主张」写成新的作者指令;确认历史蓝图仍可出稿。
- B5 完成后自查:测试断言是否只是「换个字符串通过」,是否覆盖反向(不该出现的字段确实不出现)。
- B7 前自查:`git diff` 只含本任务文件;未触碰 car 域未提交改动。

## 命令汇总

```bash
mvn -q -DskipTests compile
mvn -q test -Dtest='WriterBriefProjectorTest,LayoutRulesTest,DeepWriterServicePromptTest,DeepWriterServiceProjectionTest,DeepWriterServiceBatchTest,DeepWriterServiceRetryTest,BlueprintServiceTest,PromptTemplateLoaderTest'
mvn test
cd frontend && npm run build
docker compose up -d --build
```

## 回滚点

- 每个 B 步骤后代码可编译;任一步失败,回退该步文件即可。
- 无 DB 迁移、无接口变更,回滚无数据副作用。
- few-shot 回滚:`DEEP_FEWSHOT_ENABLED=false` 即回到 P0 prompt;也可移除两套样本与注入代码。
- P1a 回滚:请求传 `materialMode=legacy` 回旧投影;UI 不暴露该值;V30 列保留不删。
- 前端回滚:移除 WriterSettings/WriterBriefDrawer/ReadabilityChips 与 StepVersions 接入,后端接口保留兼容。
