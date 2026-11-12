# 渠道化工作台（公众号 / 王朝小程序）

> 回链：[系统说明总览](../README.md)
> 关联：[publish.md](publish.md)（公众号发布）、[preview.md](preview.md)（预览编辑区）、[project-lifecycle.md](project-lifecycle.md)（项目字段）

职责：项目按**发布渠道**分流到两套工作台。渠道在创建时选定并绑定项目，内容域互不污染：

| 渠道 | `channel` | 工作台形态 | 推送目标 |
|---|---|---|---|
| 微信公众号 | `gzh`（默认） | 现有四步向导：简报 → 版本 → 预览（自由编辑区）→ 发布 | 公众号草稿箱（wenyan-server，[publish.md](publish.md)） |
| 比亚迪王朝小程序 | `byd_miniapp` | 三步：生成（可选）→ 编辑（自由编辑区）→ 推送 | 王朝小程序草稿箱（Server 编排 + 本机 Windows Agent） |

> 背景（10-19-channel-editor-publish）：公众号内容面向公众，小程序内容面向比亚迪车友社区，属性不同。此前发布步把两个渠道揉在一起、小程序推送直接复用公众号版本内容，用户没有为小程序独立编辑内容的入口。

---

## 1. 数据模型

Flyway `V24__project_channel.sql`（main 已占用 V21~V23）：

```sql
ALTER TABLE sparkora_article_project
    ADD COLUMN channel VARCHAR(20) NOT NULL DEFAULT 'gzh';
```

10-20 起新增 BYD 媒体暂存表（实施时按仓库当前最大迁移号落地）：

```sql
CREATE TABLE sparkora_byd_dynasty_media (
    media_id         VARCHAR(64) PRIMARY KEY,
    project_id       BIGINT NOT NULL,
    media_type       VARCHAR(10) NOT NULL, -- IMAGE / VIDEO
    source_kind      VARCHAR(10) NOT NULL, -- STAGED / URL
    storage_state    VARCHAR(20) NOT NULL,
    storage_path     VARCHAR(500),
    source_url       TEXT,
    file_name        VARCHAR(255) NOT NULL,
    mime_type        VARCHAR(100) NOT NULL,
    byte_size        BIGINT NOT NULL,
    width            INTEGER,
    height           INTEGER,
    duration_seconds NUMERIC(8,3),
    created_by       BIGINT NOT NULL,
    created_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at       TIMESTAMP NOT NULL
);
```

- 存量项目自动 `gzh`，行为不变；无需回填。
- `byd_miniapp` 项目**创建时必须填写项目名**（`topic`，去首尾空白后保存），并以同一项目名创建初始空草稿版本（`title=<项目名>`、`content_md=""`、`word_count=0`），`current_version_id` 指向该版本——方式一（自由手写）从空正文开始，但文章标题已有初值。之后在编辑步修改标题不会回写项目名。
- **标题长度（11-07 起）**：`byd_miniapp` 的项目名、版本标题、推送前清洗后的最终标题统一限制为 **5-25 个 Unicode 字符**（`strip()` 后按 code point 计数，emoji 算 1）；`gzh` 仍为 200 字上限。存量超范围标题可打开，但保存标题/推送前需修正。
- 小程序推送结果继续写既有 `byd_dynasty_*` 列（10-16 已隔离），与公众号 `publish_*` / `published_at` 互不相扰。
- 小程序编辑保存正文只写版本表（不改项目 `status`），因此仅 `channel == byd_miniapp` 且「有当前版本 + 正文非空 + Agent 在线/预检通过」时可推送；`gzh` 不得进入 BYD 接口，公众号项目仍按原状态机要求版本就绪。

---

## 2. 接口契约（全部 `R<T>` 包装；HTTP 200）

| 方法 | 路径 | 权限 | 请求 | 响应/说明 |
|---|---|---|---|---|
| POST | `/api/projects` | ADMIN/EDITOR | `ProjectRequest` + `channel`（可选，缺省 `gzh`；只允许 `gzh`/`byd_miniapp`） | `R<Long>` 项目 id。`gzh`：`topic` 必填、仿写约束生效；`byd_miniapp`：`topic` 必填（**项目名**，空/纯空白 → `R.fail(400,"项目名不能为空")`；去空白后非 5-25 字 → `R.fail(400,"项目名需为 5-25 字")`），忽略仿写参数；创建后用项目名写入初始草稿版本 `title` 并指向 `current_version_id` |
| PUT | `/api/projects/{id}/versions/{versionId}/title` | ADMIN/EDITOR | `{title}` | 保存版本标题。`byd_miniapp`：去空白后必须 5-25 字，否则 `R.fail(400,"标题需为 5-25 字")`；`gzh`：保持 0-200 字，空串清除 |
| POST | `/api/projects/{id}/byd-dynasty/generate` | ADMIN/EDITOR | `{activityBrief ≤20000, personalInfo ≤5000}`，均必填 | `{started:true, status:"GENERATING_VERSIONS"}`；非小程序项目/字段缺失/生成中 → `R.fail(400)` 中文原因 |
| GET | `/api/projects/{id}/byd-dynasty/generate-state` | 三角色 | — | `{generating, lastError?, currentVersionId}`；生成完成后 `currentVersionId` 指向新版本 |
| POST | `/api/projects/{id}/byd-dynasty/preview` | 三角色 | `{title?, contentMd?}`（两字段均可空） | `{title, blocks[]}`。`blocks` 为 `{type:"text",text}` / `{type:"image",mediaId}`（BYD token）/ `{type:"image",url}`（历史 http 图）/ `{type:"video",mediaId}`；**直接调用 `BydDynastyPlainTextRenderer.compile/renderInline`，与推送同源**；只读零副作用（不落库、不延长媒体、不建任务）；空白标题 → `无标题`，空正文 → 空 blocks；`gzh` 项目、`sparkora-img:`、损坏媒体地址 → 中文 400 |
| GET | `/api/projects/{id}/byd-dynasty/state` | 三角色 | — | 返回 Agent 预检/最近任务，以及 `circleConfigured`、`circleId`、`circleTitle`、`circleDisabledReason`。固定圈子唯一来源是服务端 `BYD_DYNASTY_CLUB_ID` / `BYD_DYNASTY_CLUB_TITLE`；项目历史不作为第二选项。兼容字段 `clubId` / `clubTitle` 与 0/1 个 `clubTagOptions` 仅服务旧页面。 |
| POST | `/api/projects/{id}/byd-dynasty/push-jobs` | ADMIN/EDITOR | `{useCircle: boolean}`；旧客户端兼容 `{useClubTag?: boolean, clubId?: string, clubTitle?: string}` | Server 从 `current_version_id` 编译 payload v2（`text/img/video` + media 清单），本机 Agent 领取执行。`useCircle=true` 使用服务端固定圈子；`false` 写入显式空 pair。旧版 pair 只能匹配当前固定圈子，冲突拒绝。成功 v2 任务才将实际圈子对回写项目审计字段。**严格门禁**：仅 `channel == byd_miniapp` 可调用；`gzh` 一律中文 400。payload 不注入封面。 |
| GET | `/api/projects/{id}/byd-dynasty/push-jobs` | 三角色 | `page=1&size=10` | 推送历史分页（`PageResult`）：按 `id desc`，仅返回摘要 `jobId/versionId/agentId/status/result/errorMessage/createdAt/claimedAt/startedAt/finishedAt`，**不含 payload**；`gzh` 中文 400；`page≥1`、`1≤size≤50`（越界回退安全值） |

### 2.1 活动发文生成（方式二）

- 异步范式：`BydDynastyGenerateService.startGenerate` 经 `ProjectStatusService` 原子抢占置 `GENERATING_VERSIONS`（生成中互斥），随后 `@Async runGenerate` 调 `AiClient.structured` 产出 `{title, content}`；成功**新建版本**（不覆盖用户已编辑内容）→ 指向 `current_version_id` → `VERSIONS_READY`；失败走 `failVersionsToReady` 写 `last_version_error`（中文，≤1000）。
- Prompt 资产：`src/main/resources/prompts/byd/generate-system.st` / `generate-user.st`。约束：面向车主社区、第一人称口语化、**分段纯文本**（不使用 Markdown 标题/表格/链接）——推送 payload 是 `messages[text|img|video]` 流，Markdown 语法会原样进入文本消息。
- 幂等：每次生成创建新版本，重复触发安全（生成中并发被状态机拒绝）。

### 2.2 BYD 媒体暂存与 Agent 下载

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/projects/{id}/byd-dynasty/media` | ADMIN/EDITOR | 预留图片/视频元数据，返回 `mediaId` 和原始流 `uploadPath` |
| PUT | `/api/projects/{id}/byd-dynasty/media/{mediaId}/content` | ADMIN/EDITOR | 原始字节流写入暂存文件，先写 `.part` 再原子 rename |
| POST | `/api/projects/{id}/byd-dynasty/media/from-image` | ADMIN/EDITOR | 将已有图库图片注册为 `source_kind=URL` 的 BYD 媒体 |
| GET | `/api/projects/{id}/byd-dynasty/media/{mediaId}` | 三角色 | 查询媒体状态和元数据 |
| GET | `/api/projects/{id}/byd-dynasty/media/{mediaId}/content` | 三角色 | 编辑步预览缩略图：仅当前项目 `STAGED + READY` 暂存文件可读；返回二进制 + 记录 MIME + `Content-Disposition: inline`。来源不合法 400、不存在/跨项目 404、未 READY/文件缺失 409。**该二进制接口是 `R<T>` / HTTP 200 约定的例外**；必须带 JWT，浏览器 `<img>` 不能直链，前端用 axios `responseType:'blob'` 取图 |
| DELETE | `/api/projects/{id}/byd-dynasty/media/{mediaId}` | ADMIN/EDITOR | 删除占位后的尽力清理 |
| GET | `/api/agent/byd-dynasty/jobs/{jobId}/media/{mediaId}` | Agent Token | 任务范围流式下载；校验 job 归属、状态和 payload 引用 |

- 用户侧接口统一校验 `channel == byd_miniapp`；`gzh` 返回中文 400。
- 图片 ≤20MB；视频仅 MP4、≤300MB、2–120 秒；每篇最多 3 个视频。
- 文件根目录使用 `BYD_MEDIA_STORAGE_DIR`（默认 `./data/byd-staging`），由现有 `./data:/app/data` 卷持久化。
- 大视频使用原始流上传，Nginx 只对 BYD 上传 location 设置 `client_max_body_size 310m` 和 `proxy_request_buffering off`，不提高全局 `/api/` 上限。
- 正文图片 token 为 `sparkora-byd-media:<mediaId>`，视频 token 为 `sparkora-byd-video:<mediaId>`；不得复用公众号 `sparkora-img:`。
- payload v2 的 `messages` 按正文顺序排列；图片和视频均由本机 Agent 上传比亚迪 CDN，文章草稿不写 `materials` / `surfacePlot`，不把封面作为第一条消息。

---

## 3. 前端

### 3.1 路由

| 路径 | name | 组件 |
|---|---|---|
| `/projects/:id/byd-generate` | `project-byd-generate` | `views/project/BydGenerateStep.vue` |
| `/projects/:id/byd-editor` | `project-byd-editor` | `views/project/BydEditorStep.vue` |
| `/projects/:id/byd-push` | `project-byd-push` | `views/project/BydPushStep.vue` |

`ProjectLayout.vue` 按 `project.channel` 切换步骤条（gzh 四步 / byd 三步）并在项目加载后做渠道路由纠偏：byd 项目误入公众号步骤 → 回编辑步；gzh 项目误入小程序步骤 → 回状态机对应步骤。

### 3.2 三步工作台

- **生成步（可选）**：官方活动要求 + 我的情况两个 textarea，提交后 2s 轮询 `generate-state`，成功后跳编辑步；「跳过，直接进入编辑器」= 方式一。
- **编辑步（自由编辑区）**：标题 + `MarkdownEditor` 正文 + 配图/视频入口。`MarkdownEditor` 增加 `mediaMode`（默认 `gzh`，BYD 传 `byd`）；BYD 粘贴图片/选择 MP4 后上传 BYD 暂存并插入专用 token，不再调用 `usePendingImageFlush` 或七牛上传。视频在前端先读时长/宽高并做第一层限制校验。配图抽屉在 BYD 模式下不设置封面。保存仍走既有 `PUT /versions/{id}/content` 与 `/title`。BYD 标题输入最多 25 字并展示「5-25 字」提示；`saveAll`/`persistTitle`/`goPush` 前置校验，非法时中文提示且不落库。
- **编辑步草稿预览（10-27-byd-draft-preview）**：右侧 `BydDraftPreview.vue` 与编辑器组成双栏（30%~75% 可拖拽，`localStorage sparkora.byd-editor.split`），标题/正文变化 400ms 防抖调 `POST /byd-dynasty/preview`，按后端 blocks 渲染小程序草稿消息流：顶部清洗后标题、纯文本气泡（`white-space: pre-wrap`，无 `v-html`）、图片缩略图（图库 URL 直用 / 暂存媒体经鉴权 blob）、视频卡片（图标 + 文件名 + 时长 + 状态，**不请求视频字节**）。`mediaStatus` 非 READY 显示中文占位；编译/网络失败保留上一次成功预览并显示中文错误标签。VIEWER 可看预览，编辑控件仍只读。预览不落库、不延长媒体有效期、不创建任务。
- **推送步**：标题/字数/图片数/视频数/待准备媒体摘要 + `BydDynastyPanel.vue`。有未解析 token、媒体未 READY、视频超过 3 个、正文为空或**最终清洗标题不在 5-25 字**时阻断推送；服务端 `push-jobs` 对清洗后标题再次校验（非法 → 中文 400，不创建任务）；创建任务后展示服务端 v2 payload 的媒体结果。面板新增**推送历史**（分页）：时间/状态/草稿数/结果或错误/任务 ID，创建任务、任务终态与「刷新状态」时刷新；空态「暂无推送记录」，历史不展示 payload。

### 3.3 其它入口

- `ProjectEdit.vue`：顶部「发布渠道」单选（默认公众号）；选小程序隐藏公众号生成参数区，改为展示必填「项目名」输入，创建后直达 `/byd-editor`。项目名写入项目 `topic` 与初始版本 `title`，后续标题可独立修改。
- `ProjectList.vue`：小程序项目显示「王朝小程序」标签；空主题兜底「未命名小程序文章」。**状态列（11-12 起）**：BYD 行改为按推送结果派生「未推送 / 已推送 / 推送失败」（`bydDynastyLastError` 优先，其次 `bydDynastyPublishedAt`；tooltip 显示错误摘要或最近成功时间），底层 `project.status` 仍为 `DRAFT`；`gzh` 行保持通用状态文案。

---

## 4. 兼容与回滚

- 所有旧接口签名不变；`channel` 缺省 `gzh`，存量项目与公众号四步向导零回归。
- `BydDynastyPushService` / Agent 升级为 payload v2：内容源仍是 `current_version_id` 对应版本，但图片/视频改为 BYD 暂存 + Agent 上传比亚迪 CDN；Agent 保留一版 v1 读取路径用于排空旧任务。公众号 `gzh` 的七牛/wenyan 路径不变。
- 回滚：V24 列保留无碍（向后兼容）；前端新增路由/组件可单独回退；`BydDynastyPanel` 若要回迁发布页，还原 `StepPublish.vue` 的 import 与模板即可。

## 5. 验收状态

- [x] 接口冒烟（2026-10-19，dev 后端 5662）：byd 空主题创建成功且自动建空版本；`gzh` 空主题 400；非法渠道 400；generate 缺字段 400 中文；generate-state 正常。
- [x] 活动发文真机链路：输入活动要求+个人情况 → 新版本生成（标题/正文中文、`version_label=BYD`）→ `currentVersionId` 切换、状态 `VERSIONS_READY`。
- [x] 编辑保存：`PUT /versions/{id}/content|title` 成功（正文未变化时前端跳过 content 写入，允许先存标题）。
- [x] 推送门禁：`byd_miniapp` 项目 DRAFT 状态（手动编辑路径）可直接建推送任务；`gzh` 项目仍要求 `VERSIONS_READY`（单测锁定）。
- [x] `mvn test` 用例全绿；`npm run build` 通过。
- [x] 10-27 编辑步草稿预览：预览接口与推送同源 renderer、媒体内容接口鉴权/渠道/READY 门禁、双栏实时预览与错误保留单测通过（`BydDynastyPreviewServiceTest` 5 + `BydDynastyMediaServiceTest` 16；全量 1355 tests 全绿；`npm run build` 通过）。
- [x] 11-04 创建项目必填项目名：`POST /api/projects` 对 `byd_miniapp` 空/纯空白 `topic` 返回中文 400「项目名不能为空」，合法项目名（Unicode trim）写入 `topic` 与初始版本 `title`；`gzh` 空主题文案/写入不变；`ArticleProjectControllerCreateTest` 6 用例 + 全量 1400 tests 全绿，`npm run build` 通过。
- [x] 11-07 标题统一 5-25 字：创建项目名 / 编辑保存标题 / 推送最终清洗标题三层校验（Unicode code point，emoji 算 1）；`BydDynastyTitleRulesTest` 8 + 全量 1422 tests 全绿，`npm run build` 通过；`gzh` 200 字与空串清除不变。
- [x] 11-12 推送状态与历史：`GET /api/projects/{id}/byd-dynasty/push-jobs` 分页摘要（不含 payload）、项目列表派生未推送/已推送/推送失败、推送页历史表格；`BydDynastyPushServiceTest` 48 + 全量 1425 tests 全绿，`npm run build` 通过；底层状态机与 `gzh` 行为不变。
- [ ] 11-12 推送状态/历史浏览器真机验收（推送成功→列表已推送；多次推送→历史多条可翻页）→ 留用户联调确认。
- [ ] 11-07 标题 5-25 字浏览器真机验收（创建 4 字拦截 → 编辑 4 字保存拦截 → 推送按钮禁用）→ 留用户联调确认。
- [ ] 11-04 创建页/编辑步浏览器真机验收（留空拦截 → 填名创建 → 编辑标题显示项目名）→ 留用户联调确认。
- [ ] 10-27 预览浏览器真机验收（编辑 → 图片/视频 token → 预览消息流）→ 留用户联调确认。
- [ ] 前端浏览器真机验收（建 byd 项目 → 编辑 → 生成/跳过 → 推送面板）→ 留用户联调确认。
- [ ] 10-20 媒体修复待实施：BYD 图片/视频不进入七牛；图片 sibling、视频 `attachment|mediapreview|duration`、草稿无 `materials`/`surfacePlot`；`gzh` 调用 BYD 用户侧接口均 400。
