# 实施计划：小程序创建项目必填项目名并写入标题

> 前置：仅在用户批准规划并执行 `task.py start` 后编码。当前文档不是实施授权。

## 0. 实施前检查

- [ ] 记录 `git status`：工作区已有 `10-31-fix-imitation-create` 相关改动（`ProjectEdit.vue`、`StepBrief.vue`、`docs/spec/imitation.md`、未跟踪任务目录），本任务不得回滚它们。
- [ ] 阅读 `prd.md`、`design.md`、`docs/spec/channel.md`、`.trellis/spec/backend/error-handling.md`、`.trellis/spec/frontend/index.md`。
- [ ] 确认 `ProjectEdit.vue` 当前仿写提交逻辑（`payload.imitationText`）已存在，只做增量。
- [ ] 确认无数据库迁移、无接口新增。

## 1. 后端：创建校验与标题写入

- [ ] `ArticleProjectController#create`：
  - 提前计算 `projectName = req.getTopic() == null ? "" : req.getTopic().trim()`。
  - 空 → `R.fail(400, byd ? "项目名不能为空" : "主题不能为空")`。
  - `byd` 分支 `e.setTopic(projectName)`；`gzh` 仍 `e.setTopic(req.getTopic())`。
  - `byd` 初始版本 `v.setTitle(projectName)`；`contentMd=""`、`wordCount=0` 不变。
  - 更新注释，删除「小程序允许空主题」的过时表述。
- [ ] `ProjectRequest.java` 类注释同步：创建时 byd 必填项目名，编辑路径保持宽松。
- [ ] 确认 `update` 分支未改动。
- [ ] 确认 `blankToEmpty` 仍被 `update` 使用。

验证：

```bash
mvn -q -DskipTests compile
```

## 2. 后端测试

- [ ] 新增 `src/test/java/com/sparkora/web/controller/ArticleProjectControllerCreateTest.java`：
  - Mockito + `MockedStatic<SecurityUtil>`；mock 四个构造器依赖。
  - `mapper.insert` / `versionMapper.insert` 用 `doAnswer` 写入自增 id。
  - 用例：
    1. byd 空/空白 topic → 400「项目名不能为空」，`verify(mapper, never()).insert(...)`。
    2. byd `"  新车  "` → 200/code 0；project.topic=`"新车"`、version.title=`"新车"`、contentMd=""、wordCount=0；UpdateWrapper 含 `current_version_id`。
    3. gzh 空 topic → 400「主题不能为空」。
    4. `create` 方法 `@PreAuthorize` 含 ADMIN/EDITOR（反射断言）。
- [ ] 跑新增测试与全量测试，确认推送/预览等既有用例不回归。

验证：

```bash
mvn -q -Dtest=ArticleProjectControllerCreateTest test
mvn test
```

## 3. 前端：小程序创建页项目名

- [ ] `ProjectEdit.vue`：
  - `rules.topic` 改为所有渠道 required；byd 文案「请输入项目名」，gzh 保持「请输入主题」/「请输入任务名」。
  - `v-if="isByd"` 区块加入 `el-form-item prop="topic"`：标签「项目名 必填」、`maxlength=200`、`show-word-limit`、`size="large"`、placeholder、`@keydown.enter="onEnterSubmit"`。
  - 说明文字表达「项目名用于项目列表展示，并作为初始文章标题」。
  - 保留原有车友社区/推送说明与底部 CTA 文案。
  - 不触碰仿写分支、`onSaveAndGenerate` 公众号逻辑、渠道 radio。
- [ ] 检查 `form-grid` 与 byd 区块互斥，页面只出现一个 `prop="topic"` 表单项。
- [ ] 检查 Enter 提交仍走 IME 安全 + 重入守卫的 `onEnterSubmit`。

验证：

```bash
cd frontend && npm run build
```

## 4. 手工联调

- [ ] `./dev.sh restart backend`，打开 `/projects/new`。
- [ ] 选择「王朝小程序」：出现项目名输入框；留空点「创建并进入编辑器」被表单拦下并提示「请输入项目名」。
- [ ] 输入项目名回车/点击创建：进入编辑步，标题输入框显示项目名，正文为空。
- [ ] 返回项目列表：该项目显示项目名（不再是「未命名小程序文章」）。
- [ ] 用 curl 直接 `POST /api/projects`，`channel=byd_miniapp`、`topic=""` → 中文 400「项目名不能为空」；确认列表无新增。
- [ ] 选择「微信公众号」：主题必填文案仍为「请输入主题」，空主题仍 400「主题不能为空」。
- [ ] 打开一个存量空主题小程序项目：可正常打开，无报错/回填。

## 5. 文档与收尾

- [ ] 更新 `docs/spec/channel.md`：
  - 项目创建接口行：`byd_miniapp` 的 `topic` 改为「必填项目名」。
  - 数据模型/三步工作台说明：创建即用项目名写入初始版本标题，后续标题独立。
- [ ] 如 `.trellis/spec/**` 存在对应渠道/创建契约，补充一行（不新增章节）。
- [ ] `git status` 只包含本任务文件；**不要** stage `StepBrief.vue`、`docs/spec/imitation.md`、`.trellis/tasks/10-31-fix-imitation-create/`。
- [ ] 提交建议：`feat(byd-miniapp): 创建项目必填项目名并写入文章标题`。

## 6. 评审门与回滚

评审门：

1. 后端编译 + 新增用例通过后再动前端。
2. 前端构建通过 + 手工联调完成后再更新文档。
3. 确认 diff 不含其他任务改动后再提交。

回滚点：

- 后端：还原 `ArticleProjectController#create` 的校验/`setTopic`/`setTitle`，还原 `ProjectRequest` 注释。
- 前端：还原 `rules.topic` 与 byd 区块，删除新增测试文件。
- 无数据库迁移，无存量数据处理。
