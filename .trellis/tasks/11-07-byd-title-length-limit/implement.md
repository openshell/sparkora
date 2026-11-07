# 实施计划：小程序标题统一限制 5-25 字

> 前置：仅在用户批准规划并执行 `task.py start` 后编码。当前文档不是实施授权。

## 0. 实施前检查

- [ ] 记录 `git status`：工作区已有 `10-31-fix-imitation-create` 相关改动，本任务不得回滚。
- [ ] 阅读 `prd.md`、`design.md`、`docs/spec/channel.md`、`.trellis/spec/backend/error-handling.md`、`.trellis/spec/frontend/index.md`。
- [ ] 确认无数据库迁移、无接口新增。
- [ ] 确认 `BydDynastyTitleRules` 放 `com.sparkora.service`（同包可直接被 VersionService/PushService 使用，控制器可 import）。

## 1. 后端：共享规则与三层校验

- [ ] 新增 `src/main/java/com/sparkora/service/BydDynastyTitleRules.java`（MIN=5/MAX=25、`count`、`errorOf`、`requireValid`）。
- [ ] `ArticleProjectController#create`：byd 分支在空校验后执行 `errorOf(projectName,"项目名")`，非空则 `R.fail(400, err)`；gzh 不做 5-25。
- [ ] `VersionService#updateTitle`：按项目 channel 分支；byd 用 `requireValid(title,"标题")`，gzh 保持 200 字 + 空串清除。
- [ ] `BydDynastyPushService#buildPayload`：`renderInline` 后 `requireValid(cleanTitle,"标题")`，删除「无标题」兜底。
- [ ] 确认错误文案：项目名「项目名需为 5-25 字」、标题「标题需为 5-25 字」。

验证：

```bash
mvn -q -DskipTests compile
```

## 2. 后端测试

- [ ] 新增 `BydDynastyTitleRulesTest`：4/5/25/26 字、5 个 emoji、全角空格 strip。
- [ ] 更新 `ArticleProjectControllerCreateTest`：
  - 原 `"  新车  "` 成功用例改为 5 字项目名；
  - 新增 byd 4/5/25/26 字边界（4/26 → 400，5/25 → 成功）；
  - 确认 gzh 空主题回归仍为「主题不能为空」。
- [ ] 新增 `VersionServiceUpdateTitleTest`：
  - byd 4 字 → 抛「标题需为 5-25 字」，`verify(versionMapper, never()).updateById(any())`；
  - byd 5 字 → 保存 strip 后值；
  - gzh 空串 → `title=null`；gzh 26 字 → 保存成功。
- [ ] 更新 `BydDynastyPushServiceTest`：
  - 所有 4 字标题 fixtures 改为 ≥5 字；
  - 新增「清洗后 <5 字」「清洗后 >25 字」→ 抛中文异常且不插入 job；
  - 保留标题清洗断言。
- [ ] 全量测试确认无回归。

验证：

```bash
mvn -q -Dtest=BydDynastyTitleRulesTest,ArticleProjectControllerCreateTest,VersionServiceUpdateTitleTest,BydDynastyPushServiceTest test
mvn test
```

## 3. 前端：共享 util 与三处 UI

- [ ] 新增 `frontend/src/utils/bydTitle.js`（常量 + `countBydTitleChars` + `bydTitleError`）。
- [ ] `ProjectEdit.vue`（最小增量）：
  - byd 项目名 `:maxlength="isByd ? 25 : 200"`，保留 `show-word-limit`；
  - `rules.topic` 改自定义 validator：byd 用 `bydTitleError(value,'项目名')`；gzh 保持原必填文案；
  - 不触碰仿写逻辑与提交流程。
- [ ] `BydEditorStep.vue`：
  - 标题 `maxlength="25" show-word-limit`，增加「标题需为 5-25 字」提示；
  - `titleError` computed；
  - `saveAll` / `persistTitle` / `goPush` 前置校验，非法时中文提示并中止；
  - 不改预览逻辑。
- [ ] `BydPushStep.vue`：
  - `titleError` computed + 标题警示条；
  - 传 `:title-ready="!titleError"`、`:title-block-reason="titleError"` 给 `BydDynastyPanel`。
- [ ] `BydDynastyPanel.vue`：
  - 新增 `titleReady`（默认 true）/`titleBlockReason` props；
  - 标题不合法警示条；
  - `canCreate` 增加 `titleReady`。
- [ ] 检查所有提示为中文，无 async-validator 英文默认文案。

验证：

```bash
cd frontend && npm run build
```

## 4. 手工联调

- [ ] `./dev.sh restart backend`，打开 `/projects/new`。
- [ ] 选小程序：项目名输入 4 字 → 前端提示「项目名需为 5-25 字」；26 字无法继续输入（maxlength 25）。
- [ ] 用 curl 直接 `POST /api/projects` 传 4 字/26 字 → 中文 400；5 字/25 字 → 成功。
- [ ] 进入编辑步：标题改 4 字保存 → 前端提示 + 后端 400（用 curl 验证）；改 5 字保存成功。
- [ ] 标题输入 5 个 emoji → 前端计 5，保存成功。
- [ ] 推送步：把版本标题改成 4 字后进入推送页 → 标题警示条 + 按钮禁用；直接调 `push-jobs` → 中文 400。
- [ ] 公众号创建/编辑标题仍按 200 字，空标题清除行为不变。
- [ ] 存量 4 字标题的小程序项目可打开；不保存标题时正文编辑正常。

## 5. 文档与收尾

- [ ] 更新 `docs/spec/channel.md`：
  - 创建接口项目名规则加 5-25 字；
  - 编辑标题规则（byd 5-25，gzh 200）；
  - 推送最终标题校验；
  - 验收状态追加。
- [ ] 更新 `docs/spec/project-lifecycle.md` topic 字段说明。
- [ ] `.trellis/spec/backend/byd-miniapp-push.md` 补推送标题 5-25 字契约。
- [ ] `git status` 只包含本任务文件；不要 stage `StepBrief.vue`、`docs/spec/imitation.md`、`.trellis/tasks/10-31-fix-imitation-create/`。
- [ ] 提交建议：`feat(byd-miniapp): 标题统一限制 5-25 字`。

## 6. 评审门与回滚

评审门：

1. 后端工具类 + 三层校验编译通过后再改测试。
2. 新增/更新用例与全量测试通过后再动前端。
3. 前端构建通过 + 手工联调完成后再更新文档。
4. 确认 diff 不含其他任务改动后再提交。

回滚点：

- 删除 `BydDynastyTitleRules`、`bydTitle.js`，还原三处后端校验与三处 UI 提示。
- 无数据库迁移，无存量数据处理。
