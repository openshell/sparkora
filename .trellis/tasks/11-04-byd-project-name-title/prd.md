# 小程序创建项目必填项目名并写入标题

## Goal

创建 `byd_miniapp`（王朝小程序）项目时，强制输入**项目名**；项目名在创建时同时写入项目 `topic` 和初始空草稿版本的 `title`，让用户进入编辑步就能看到文章标题、项目列表也能立即识别该项目。

项目名与文章标题只在**创建那一刻**同源，之后在编辑步修改标题不会反向修改项目名。

## 背景

- 当前 `ProjectEdit.vue` 对小程序渠道只显示「从空草稿开始」说明，没有项目名输入框，`topic` 允许为空。
- 后端 `ArticleProjectController#create` 对 `byd_miniapp` 跳过主题必填校验，并以 `title=""` 创建初始版本。
- 结果是：项目列表出现「未命名小程序文章」，编辑步标题为空，用户无法在创建阶段给文章命名。

## Requirements

### R1：创建页必填项目名

- `channel == byd_miniapp` 时，创建页展示「项目名」输入框（单行，`maxlength=200`，显示字数），并在标签明确标记「必填」。
- 输入框说明需表达：项目名用于项目列表展示，并作为初始文章标题。
- 校验规则：项目名为空/纯空白时阻止提交，提示「请输入项目名」；复用现有 `el-form` 的 `rules` 与 Enter 提交路径。
- 提交仍走既有 `POST /api/projects` 的 `topic` 字段，不新增前端接口字段。
- 公众号（`gzh`）创建页与校验必须零变化。

### R2：后端创建校验与标题写入

- `POST /api/projects` 且渠道为 `byd_miniapp` 时：`topic` 为空/纯空白 → `R.fail(400, "项目名不能为空")`，不插入项目/版本。
- 合法项目名先去除首尾空白，再写入 `sparkora_article_project.topic`。
- 创建初始草稿版本时，`title` 写入该（去除首尾空白后的）项目名，`content_md=""`、`word_count=0`，并把 `current_version_id` 指向该版本。
- `gzh` 渠道的既有校验（「主题不能为空」）和创建流程保持逐字不变。
- 不得修改存量 `byd_miniapp` 项目或为其回填标题；无数据库迁移。

### R3：展示与后续行为

- 项目列表继续以 `topic` 展示项目名，无需改列表逻辑。
- 编辑步加载当前版本后，标题输入框显示创建时写入的项目名。
- 创建后再次编辑文章标题（`PUT /versions/{id}/title`）只改版本标题，不回写项目 `topic`；本次不实现项目重命名。
- 后续「生成」步产生新版本时，按既有逻辑使用生成标题并切换 `current_version_id`，不回写项目名。

### R4：接口兼容

- 旧客户端若创建 `byd_miniapp` 项目时不传 `topic`，现在会收到中文 400（有意的行为收紧）。
- 旧客户端传合法 `topic` 时行为兼容：项目名与初始版本标题都会被写入。
- `PUT /api/projects/{id}` 不在本次改动范围，保持现状。

## Non-goals

- 不实现项目重命名入口，不做 `topic` 与版本标题的双向同步。
- 不修改生成步/推送步逻辑，不改 payload、Agent、MMKV。
- 不新增数据库字段或迁移。
- 不改公众号创建页布局与文案。

## Acceptance Criteria

- [ ] 选择「王朝小程序」渠道时，创建页出现「项目名」必填输入框，留空提交被拦下并提示「请输入项目名」。
- [ ] 填入项目名后创建成功，项目列表显示该项目名。
- [ ] 进入编辑步后，标题输入框显示创建时填写的项目名；正文为空。
- [ ] 数据库 `sparkora_article_project.topic` 与初始 `sparkora_article_version.title` 均为去空白后的项目名，`content_md` 为空。
- [ ] `gzh` 创建流程、空主题 400 文案与编辑页显示不变。
- [ ] 直接调用 `POST /api/projects`（`channel=byd_miniapp`、空 `topic`）返回中文 400「项目名不能为空」，且不产生项目/版本行。
- [ ] 存量 `byd_miniapp` 空主题项目可正常打开，不被强制回填或阻断。
- [ ] 新增后端契约测试通过；`mvn test` 全量通过；`npm run build` 通过。

## Constraints

- 复用现有 `ProjectRequest.topic` 与创建接口，不新增 DTO 字段。
- 前端沿用 Element Plus 表单/校验与现有 CSS 变量；小程序分支保持单列布局。
- 后端沿用 `R<T>` + 中文错误约定。
- 注意工作区存在其他未提交任务（`10-31-fix-imitation-create` 相关改动），实施与提交只能包含本任务文件。
