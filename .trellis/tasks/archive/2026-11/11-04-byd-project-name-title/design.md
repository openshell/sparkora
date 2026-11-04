# 技术设计：小程序创建项目必填项目名并写入标题

> 前置：本文件是实现设计，不代表实施授权；`task.py start` 后才进入编码。

## 1. 设计原则

1. **复用字段**：项目名复用 `ProjectRequest.topic` / `sparkora_article_project.topic`，不新增数据库列或 DTO 字段。
2. **创建期一次性同源**：仅在创建时把项目名写入初始版本标题；之后标题与项目名各自独立。
3. **渠道隔离**：只收紧 `byd_miniapp`，`gzh` 的必填文案、流程、数据写入逐字不变。
4. **不触碰存量**：不为已有小程序项目回填标题，不做迁移。

## 2. 工作区约束（重要）

当前工作区存在其他任务的未提交改动：`frontend/src/views/ProjectEdit.vue`、`frontend/src/views/project/StepBrief.vue`、`docs/spec/imitation.md`，以及未跟踪的 `.trellis/tasks/10-31-fix-imitation-create/`。

- 本任务只允许在 `ProjectEdit.vue` 中做**最小增量**，不得回滚/重写已有的仿写相关改动（如 `payload.imitationText = form.imitationText`、`onSaveAndGenerate` 的仿写分支）。
- 提交时只 stage 本任务涉及的文件，禁止 `git add -A`。
- 检查/验证若发现 `StepBrief.vue`、`docs/spec/imitation.md` 的差异，视为其他任务改动，不在本任务修复范围。

## 3. 后端设计

### 3.1 创建校验与写入

文件：`src/main/java/com/sparkora/web/controller/ArticleProjectController.java#create`

当前逻辑：

```java
boolean byd = CHANNEL_BYD_MINIAPP.equals(channel);
if (!byd && (req.getTopic() == null || req.getTopic().isBlank())) {
    return R.fail(400, "主题不能为空");
}
...
e.setTopic(byd ? blankToEmpty(req.getTopic()) : req.getTopic());
...
v.setTitle("");
```

调整为：

```java
boolean byd = CHANNEL_BYD_MINIAPP.equals(channel);
String projectName = req.getTopic() == null ? "" : req.getTopic().trim();
if (projectName.isEmpty()) {
    return R.fail(400, byd ? "项目名不能为空" : "主题不能为空");
}
...
e.setTopic(byd ? projectName : req.getTopic());
...
v.setTitle(projectName);   // 仅 byd 分支；初始版本正文仍为空
```

要点：

- `byd` 的项目名必须去首尾空白；`gzh` 分支继续使用原始 `req.getTopic()`，不改其语义（避免公众号标题意外被 trim）。
- 空校验统一提前到 `genSource` 处理之前，渠道提示文案不同。
- 初始版本保持 `contentMd=""`、`wordCount=0`，`current_version_id` 仍按既有 `UpdateWrapper` 写入。
- 不新增写状态机调用，不新增事务边界。
- `blankToEmpty` 仍被 `update` 使用，保留。

### 3.2 注释同步

- `ProjectRequest.java` 类注释：`byd_miniapp 创建时 topic 必填（项目名），编辑时保持现有宽松语义`。
- `ArticleProjectController#create` 注释：小程序从「空主题」改为「必填项目名」。
- `#update` 不在本任务范围，保持「小程序允许空主题」的现状，但注释需说明这是编辑路径的既有行为。

### 3.3 兼容性

| 调用方 | 变更前 | 变更后 |
|---|---|---|
| 新前端 `channel=byd_miniapp` + 项目名 | 建项目 + 空标题版本 | 建项目 + 版本标题=项目名 |
| 旧客户端 `channel=byd_miniapp` + 空 topic | 建项目 + 空标题版本 | 中文 400「项目名不能为空」 |
| `gzh` 空 topic | 400「主题不能为空」 | 不变 |
| 存量 byd 空主题项目 | 可打开 | 不变（无迁移/回填） |
| `PUT /api/projects/{id}` | 小程序允许空 topic | 不变 |

## 4. 前端设计

文件：`frontend/src/views/ProjectEdit.vue`

### 4.1 表单区块

在 `v-if="isByd"` 的 `.byd-intro` 区块中，把「从空草稿开始」改为「项目信息」并加入必填输入：

```vue
<section v-if="isByd" class="form-sec byd-intro">
  <div class="sec-head">
    <span class="sec-index">01</span>
    <div class="sec-title">
      <div class="sec-name">项目信息</div>
      <div class="sec-desc">项目名用于项目列表展示，并作为初始文章标题</div>
    </div>
  </div>
  <el-form-item prop="topic" class="topic-item">
    <template #label>
      <span>项目名 <span class="req-mark">必填</span></span>
    </template>
    <el-input v-model="form.topic" maxlength="200" show-word-limit size="large"
              placeholder="如：王朝新车主的第一次自驾"
              @keydown.enter="onEnterSubmit" />
    <div class="form-tip">创建后进入编辑步，可继续修改文章标题与正文；项目名仍用于项目列表。</div>
  </el-form-item>
</section>
```

- 保留原有「小程序内容面向车友社区…」说明（可移到输入框下方或保留在区块底部）。
- 不新增第二个 `prop="topic"` 的表单项：`form-grid` 仅在 `!isByd` 渲染，两分支互斥。

### 4.2 校验规则

```js
const rules = computed(() => ({
  topic: [{
    required: true,
    trigger: 'blur',
    message: isByd.value ? '请输入项目名'
      : (isImitation.value ? '请输入任务名' : '请输入主题')
  }],
  // imitationText 规则保持不变
}))
```

- 由于小程序分支此前是 `[]`，现在统一 required；`gzh` 文案保持不变。
- Enter 提交复用现有 `onEnterSubmit`（含 IME 安全判断与同步重入守卫）。

### 4.3 提交

- `doSave` 中小程序分支继续 `payload.topic = form.topic || ''`；因校验已必填，实际提交非空。
- 后端负责 trim；前端不额外改写用户输入。
- 创建成功仍跳 `/projects/{id}/byd-editor`，标题由版本 `title` 回填。

### 4.4 样式

- 复用现有 `.form-sec` / `.sec-head` / `.topic-item` / `.form-tip` / `.req-mark`。
- 小程序分支保持单列，不引入双列网格。
- 只新增必要的间距（如输入下方 `form-tip`），不新增颜色常量。

## 5. 数据流

```text
ProjectEdit（byd）
  form.topic = 项目名（必填）
        │ POST /api/projects { channel:"byd_miniapp", topic:"项目名" }
        ▼
ArticleProjectController#create
  ├─ 空 → R.fail(400,"项目名不能为空")
  ├─ trim → project.topic = "项目名"
  ├─ INSERT article_version(title="项目名", content_md="", word_count=0)
  └─ project.current_version_id = version.id
        │
        ▼
编辑步 loadContent
  ├─ 标题输入框 = version.title（项目名）
  └─ 正文 = ""
```

## 6. 错误与边界

| 场景 | 行为 |
|---|---|
| byd 创建 topic 为 null / "" / "   " | 中文 400「项目名不能为空」，无插入 |
| byd 创建 topic 合法 | `topic` 与初始 `title` 均为 trim 后值 |
| gzh 创建空 topic | 中文 400「主题不能为空」（不变） |
| gzh 创建 `"  主题  "` | 继续保持原样写入（不 trim，避免行为漂移） |
| 前端 byd 留空 | 表单就地提示「请输入项目名」，不发请求 |
| 旧客户端 byd 空 topic | 收到 400，无数据写入 |
| 存量 byd 空 topic 项目 | 不受影响，可打开 |

## 7. 测试策略

后端新增 `ArticleProjectControllerCreateTest`（Mockito + MockMvc 或直接调用控制器）：

- 使用 `MockedStatic<SecurityUtil>` 提供 `CurrentUser`。
- `mapper.insert` / `versionMapper.insert` 用 `doAnswer` mock 自增 id。
- 用例：
  1. `byd_miniapp` + 空/空白 topic → `code=400`、`msg="项目名不能为空"`，`verify(mapper, never()).insert(any())`。
  2. `byd_miniapp` + `"  新车  "` → `code=0`；捕获 project：`topic="新车"`；捕获 version：`title="新车"`、`contentMd=""`、`wordCount=0`；`mapper.update` 的 `UpdateWrapper.getSqlSet()` 含 `current_version_id`。
  3. `gzh` + 空 topic → `code=400`、`msg="主题不能为空"`（回归）。
  4. 注解守卫：`create` 上 `@PreAuthorize` 含 `ADMIN`/`EDITOR`（可复用 SourceControllerContractTest 的反射断言风格）。

前端：

- `npm run build` 通过。
- 手工验证：切换渠道显隐、必填拦截、Enter 提交、创建后项目列表/编辑标题显示项目名。

## 8. 风险与回滚

| 风险 | 缓解 |
|---|---|
| 旧客户端无 topic 创建失败 | 有意收紧，PRD 已登记；文案明确「项目名不能为空」 |
| 误改公众号创建行为 | 后端按 `byd` 分支隔离；gzh 用例回归 |
| 与在途仿写任务改动冲突 | 只在 `ProjectEdit.vue` 做最小增量，不做整文件重写；提交只 stage 本任务文件 |
| 项目名与标题后续不一致（预期） | 创建时一次性同源，后续独立；PRD 明确 |

回滚：还原 `ArticleProjectController#create` 的校验/标题写入、`ProjectEdit.vue` 的 byd 表单与 rules、删除新增测试即可；无数据迁移。
