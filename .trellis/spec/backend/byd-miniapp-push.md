# BYD 王朝小程序推送契约（payload v2）

> Scope: `BydDynastyPushService`、BYD 媒体暂存、`BydDynastyPlainTextRenderer`、Windows Local Agent 消费 payload。
> 触发条件：修改小程序渠道判定、正文媒体、payload、Agent 下载/上传或 MMKV 草稿消息时，必须先读本文件。

## 1. 渠道不变量

- `gzh`：微信公众号，图片继续走七牛，发布继续走 wenyan-server。
- `byd_miniapp`：比亚迪王朝小程序，图片/视频先进入 Sparkora BYD 暂存，再由本机 Agent 上传比亚迪 CDN。
- 所有用户侧 BYD 接口（`state`、`createJob`、`getJob`、媒体接口）必须校验 `project.channel == byd_miniapp`；`gzh` 返回中文 400。
- 不得用 `gzh` 的 `VERSIONS_READY` / `PUBLISHED_DRAFT` 状态作为 BYD 放行条件。
- `byd_miniapp` 创建时 `topic` 必填（项目名），并以同一名称写入初始草稿版本 `title`；之后编辑标题不回写项目名。该规则只影响创建接口，不改推送 payload。

## 2. 正文媒体 token

```text
图片：![图片](sparkora-byd-media:<mediaId>)
视频：![视频](sparkora-byd-video:<mediaId>)
```

- 公众号 `sparkora-img:` token 在 BYD 正文中一律拒绝。
- `http(s)` 图片 URL 仅作为历史正文兼容，最终仍由 Agent 下载并上传比亚迪 CDN。
- token 必须映射到当前项目、未过期、类型正确的暂存媒体。

## 3. Renderer 签名

```java
sealed interface Block permits TextBlock, ImageBlock, VideoBlock
record TextBlock(String text)
record ImageBlock(String target)   // BYD mediaId 或 legacy http(s) URL
record VideoBlock(String target)   // BYD video mediaId

static List<Block> BydDynastyPlainTextRenderer.compile(String markdown)
static String BydDynastyPlainTextRenderer.renderInline(String markdown)
```

规则：

- `text` 只允许纯文本、换行和 emoji；不得出现 Markdown/HTML 标记、链接目标或裸 URL。
- `img` / `video` 按正文出现顺序插入。
- 视频最多 3 个。
- 封面不参与编译，不得作为第一条消息注入。
- 原始 `ArticleVersionEntity.contentMd` / `title` 只读，清洗不得修改实体。

## 4. 媒体暂存

表：`sparkora_byd_dynasty_media`

关键字段：`media_id`、`project_id`、`media_type(IMAGE/VIDEO)`、`source_kind(STAGED/URL)`、`storage_state(PENDING/READY/FAILED)`、`storage_path`、`source_url`、`file_name`、`mime_type`、`byte_size`、`width`、`height`、`duration_seconds`、`created_by`、`expires_at`。

- 文件根目录：`BYD_MEDIA_STORAGE_DIR`，默认 `./data/byd-staging`。
- 图片 ≤20MB；视频 ≤300MB、仅 MP4、2–120 秒；每篇最多 3 个视频。
- 用户上传使用原始流 PUT，不把 300MB 视频整体读入 JVM 内存。
- 文件先写 `.part`，校验后原子 rename；路径不得由原始文件名拼接。
- 创建 job 时延长引用媒体有效期；过期媒体不得进入 payload。
- 清理任务只删除过期且不在任务保护窗口内的记录/文件。

## 5. payload v2

```json
{
  "payloadVersion": 2,
  "title": "清洗后的标题",
  "messages": [
    {"type": "text", "content": "第一段"},
    {"type": "img", "mediaRef": "MEDIA-1"},
    {"type": "text", "content": "第二段"},
    {"type": "video", "mediaRef": "MEDIA-2"}
  ],
  "media": [
    {
      "id": "MEDIA-1",
      "mediaId": "<uuid>",
      "type": "image",
      "sourceType": "STAGED",
      "downloadPath": "/api/agent/byd-dynasty/jobs/<jobId>/media/<mediaId>",
      "fileName": "photo.jpg",
      "mimeType": "image/jpeg",
      "byteSize": 345678,
      "width": 1200,
      "height": 800
    },
    {
      "id": "MEDIA-2",
      "mediaId": "<uuid>",
      "type": "video",
      "sourceType": "STAGED",
      "downloadPath": "/api/agent/byd-dynasty/jobs/<jobId>/media/<mediaId>",
      "fileName": "clip.mp4",
      "mimeType": "video/mp4",
      "byteSize": 12345678,
      "width": 1080,
      "height": 1920,
      "durationSeconds": 12.3
    }
  ]
}
```

- `STAGED` 媒体只通过任务范围下载接口交给 Agent；`URL` 媒体仅兼容历史图库图片。
- payload 不携带 Agent Token、七牛密钥或比亚迪签名密钥。
- 不包含 `cover` / `COVER-*`。
- `messages` 顺序即最终草稿顺序。

### 5.1 Title contract（11-07）

- `title` 必须是清洗后的纯文本，长度 **5-25 个 Unicode 字符**：`strip()` 后 `codePointCount(0, length)`，emoji 算 1。
- 规则唯一实现在 `BydDynastyTitleRules`（MIN=5 / MAX=25 / `errorOf` / `requireValid`），前端对应 `frontend/src/utils/bydTitle.js`。
- `buildPayload` 先 `renderInline(title)` 再 `requireValid(cleanTitle, "标题")`，**先于**媒体解析与 `extendLifetimeForJob`；非法直接抛中文 `IllegalArgumentException`，由控制器转 400。
- 不再使用「空白标题 → 无标题」兜底（`无标题` 仅 3 字，不满足限制）。

## 6. 草稿消息

图片：

```json
{"msg_type":"img","msg_content":"<attachment>","id":"<nonce>"}
{"msg_type":"text","msg_style":{"sibling":"<img-id>"},"msg_content":"","id":"<nonce>"}
```

视频：

```json
{
  "msg_type":"video",
  "msg_content":"<attachment>|<mediapreview>|<duration>",
  "src":"<attachment>",
  "cover":"<mediapreview>",
  "id":"<nonce>",
  "loadingImg":false,
  "uploadError":false
}
{"msg_type":"text","msg_style":{"sibling":"<video-id>"},"msg_content":"","id":"<nonce>"}
```

- 图片和视频都必须保留 sibling 空文本到草稿保存。
- 视频消息不保存 `height` / `width`。
- 文章草稿不写 `materials`、不写 `surfacePlot`。
- 任一媒体下载/校验/上传失败时不得写 MMKV；写入后必须精确重新解析校验。

## 7. 比亚迪上传

```text
POST https://common-upload.bydauto.com/dynasty/App/ForUpload/upload
multipart field: buffer
```

- 图片：`module=xxl_platform`、`mediaType=image`、`session_id`；Agent 压缩 JPEG。
- 视频：`module=xxl_platform`、`mediaType=video`、`height`、`width`、`session_id`；保持 MP4，不转码。
- 图片响应至少需要 `attachment`；视频还需要 `mediapreview`，缺一即失败。

## 8. Validation / Error Matrix

| 场景 | 行为 |
| --- | --- |
| `channel != byd_miniapp` | 中文 400，不进入 BYD 链路 |
| 无当前版本/正文为空 | 中文 400，不落 job |
| `sparkora-img:` | 中文 400，提示删除或重新插入 |
| BYD token 未知/过期/跨项目 | 中文 400，不落 job |
| 媒体类型与 token 不匹配 | 中文 400 |
| 视频 >3 | 中文 400「小程序文章最多支持 3 个视频」 |
| 视频非 MP4 / <2s / >120s / >300MB | 中文 400 或 Agent 明确失败 |
| 仅文本/仅图片/仅视频 | 允许创建 payload |
| 版本有封面 | 忽略，不注入消息 |
| 标题清洗后不在 5-25 字 | 中文 400「标题需为 5-25 字」，不落 job、不延长媒体 |

## 8.1 Scenario: 固定圈子可选携带与回写

### 1. Scope / Trigger

修改 BYD 推送页圈子开关、`push-jobs` 请求、项目 `byd_dynasty_club_*` 审计字段或 Agent 草稿圈子字段时触发。用户可见业务对象是“圈子”；`clubId` / `clubTitle` 只是 BYD 草稿协议字段，不是两个独立业务选项。

### 2. Signatures

```text
GET  /api/projects/{id}/byd-dynasty/state
POST /api/projects/{id}/byd-dynasty/push-jobs
```

- `GET state` 权威字段：
  ```json
  {"circleConfigured": true, "circleId": "220", "circleTitle": "四川迪友会", "circleDisabledReason": null}
  ```
- 配置不完整时 `circleConfigured=false`、`circleId/circleTitle=null`，`circleDisabledReason` 明确提示服务端未配置完整圈子。
- 旧页面兼容字段：同一个固定圈的 `clubId` / `clubTitle`，以及 0 或 1 个 `clubTagOptions`。项目历史圈子不是第二个选项。
- 新 `POST push-jobs` 请求：
  ```json
  {"useCircle": true}
  ```
- payload v2 顶层继续保存 BYD 协议字段：
  ```json
  {"clubId": "220", "clubTitle": "四川迪友会"}
  ```
- 不携带圈子时两个 payload 字段都存在且为 `null`，用于与旧任务缺少字段的语义区分。

### 3. Contracts

- 固定圈子唯一来源是 `BydDynastyProperties.defaultClubId/defaultClubTitle`；二者都非空才算完整配置。
- `useCircle=true`：服务端读取固定圈子；前端提交的旧版 pair 若存在必须与固定圈子匹配。
- `useCircle=false`：创建显式空 pair；不得同时携带非空旧版 pair。
- `useCircle` 缺省：保留旧客户端兼容。`useClubTag=true` 的完整 pair、或仅提交的完整 pair，都必须匹配当前固定圈子；`useClubTag=false` 不得带非空 pair。没有选择字段时使用完整固定圈子，否则使用空 pair。
- 项目历史 `byd_dynasty_club_*` 只作最近一次成功任务审计，不参与 state 选项或创建请求解析。
- 成功 v2 任务将 payload 中实际圈子对回写项目；失败任务不修改；v1 成功任务缺少两个 key 时也不修改。
- Agent 必须区分“两个 key 都不存在”和“两个 key 都存在但为空”：
  - 都不存在：旧 v1 兼容，允许使用完整本地配置。
  - 都存在且为空：显式不携带圈子，禁止回退本地配置。
  - 只存在一个或只有一个非空：拒绝写 MMKV。

### 4. Validation & Error Matrix

| 条件 | 行为 |
| --- | --- |
| `useCircle=true` 且固定配置完整 | 使用服务端固定 pair |
| `useCircle=true` 且固定配置不完整 | 中文 400，不创建 job |
| `useCircle=false` | payload 的 `clubId` / `clubTitle` 均显式为 null |
| `useCircle=false` 且固定配置不完整 | 仍可创建不携带圈子的任务 |
| `useCircle=false` 但携带非空旧版 pair | 中文 400，不创建 job |
| `useCircle=true` 与旧版 pair 冲突 | 中文 400，不创建 job |
| 旧版 `useClubTag=true` 但 pair 不完整 | 中文 400，不创建 job |
| 旧版 pair 与固定圈子不一致 | 中文 400，不创建 job |
| 请求只提供 `clubId` 或只提供 `clubTitle` | 中文 400，不创建 job |
| v2 payload 的 pair key 存在但为空 | Agent 写入空圈子字段，不回退本地配置 |
| Agent 收到半套 payload 或半套本地配置 | 明确中文错误，不写 MMKV |

### 5. Good/Base/Bad Cases

- Good：配置为 `220 / 四川迪友会` 时，页面显示“圈子：四川迪友会”和默认开启的“携带圈子”开关。
- Base：关闭开关后 payload 仍包含两个空 key，Agent 写空圈子字段；成功回写会清空项目审计 pair。
- Bad：把项目历史圈子加入 state 选项，或逐字段从请求、项目、默认配置回退，产生过期或半套 pair。

### 6. Tests Required

- Java：固定圈子 state 字段、忽略项目历史、`useCircle` true/false、配置缺失、旧版 pair 匹配/冲突、半套 pair、无副作用失败、成功 v2 回写、v1 不回写。
- Agent pytest：完整 payload pair、完整本地回退、显式空 pair 覆盖本地配置、缺失 key 的 v1 兼容、半套 payload/config 拒绝且不写 MMKV。
- 前端构建：单开关、默认开启、配置缺失禁用、轮询保留/失效关闭，以及只提交 `useCircle`。

### 7. Wrong vs Correct

#### Wrong

```java
String clubId = firstNonBlank(req.getClubId(), project.getClubId(), props.getDefaultClubId());
String clubTitle = firstNonBlank(req.getClubTitle(), project.getClubTitle(), props.getDefaultClubTitle());
```

#### Correct

```java
ClubTag pair = resolveClubTag(req); // fixed config + legacy compatibility
payload.put("clubId", pair == null ? null : pair.clubId());
payload.put("clubTitle", pair == null ? null : pair.clubTitle());
```
## 8.2 Scenario: 编辑步草稿预览（同源只读）

### 1. Scope / Trigger

修改预览接口、`BydDraftPreview.vue`、暂存媒体内容读取，或任何「让作者在推送前看到草稿样子」的 UI 时触发。10-27-byd-draft-preview 起生效。

### 2. Signatures

```text
POST /api/projects/{projectId}/byd-dynasty/preview
Body: { "title"?: string, "contentMd"?: string }
Response: R<{ title: string, blocks: PreviewBlock[] }>

PreviewBlock =
  { "type": "text",  "text": string }
  { "type": "image", "mediaId": string }   // sparkora-byd-media:<mediaId>
  { "type": "image", "url": string }       // 历史 http(s) 图片
  { "type": "video", "mediaId": string }   // sparkora-byd-video:<mediaId>

GET /api/projects/{projectId}/byd-dynasty/media/{mediaId}/content
Response: 200 二进制（记录的 MIME + Content-Disposition: inline）
          400 来源/渠道不合法；404 媒体不存在或跨项目；409 未 READY / 文件缺失
```

### 3. Contracts

- 预览必须直接调用 `BydDynastyPlainTextRenderer.compile/renderInline`；禁止前端复制 Markdown 清洗规则，禁止前端二次解析。
- 三角色（ADMIN/EDITOR/VIEWER）可读；项目必须 `channel == byd_miniapp`，`gzh` 中文 400。
- **只读零副作用**：不写项目/版本/媒体/任务表，不调用 `extendLifetimeForJob`，不创建 job，不改状态机。
- 预览不调用 `mediaService.requireReadyForPush`：PENDING/缺失媒体仍返回 blocks，非 READY 只由前端叠加占位，不阻断编辑。
- 空白标题 → `无标题`；空正文 → `blocks=[]`（前端显示空态）。
- 暂存图片内容接口只允许当前项目 `source_kind=STAGED` + `storage_state=READY`；`source_kind=URL` 的图库媒体由前端直接使用其公网 `url`，不走内容接口。
- 内容接口是 `R<T>` / HTTP 200 约定的**二进制例外**，必须带 JWT；前端用 axios `responseType:'blob'` 取图并生成 object URL，不能写 `<img src="/api/...">`（img 不带 Authorization）。
- 不得新增静态资源映射暴露 `BYD_MEDIA_STORAGE_DIR`；路径解析必须 `normalize` + 根目录校验。

### 4. Validation & Error Matrix

| 条件 | 行为 |
| --- | --- |
| `channel != byd_miniapp` | 预览/内容接口中文 400 |
| 正文含 `sparkora-img:` | 预览 `R.fail(400)` 中文，提示重新插入 BYD 媒体 |
| 媒体 token 损坏 / 地址不受支持 | 预览 `R.fail(400)` 中文 |
| 空标题 | 返回 `无标题` |
| 空正文 | 返回空 blocks（HTTP 200 + code 0） |
| 媒体 PENDING / 缺失 / 过期 | 预览仍成功，前端显示中文占位 |
| 内容接口媒体为 URL 来源 | 400（前端本就不应调用） |
| 内容接口媒体跨项目 / 不存在 | 404 |
| 内容接口媒体未 READY 或文件缺失 | 409 |
| 内容文件路径越出媒体根目录 | 拒绝，不读取 |

### 5. Good/Base/Bad Cases

- Good：编辑步右侧按正文顺序显示「文本气泡 → 图片缩略图 → 文本气泡 → 视频卡片」，标题已去除 Markdown 标记。
- Base：正文含 1 个 PENDING 图片时，预览显示「准备中」占位，其余消息正常；推送门禁仍拦截。
- Bad：前端自己用正则解析 Markdown 拼预览，或直接用 `<img src="/api/projects/.../content">` 绕开鉴权头导致 401。

### 6. Tests Required

- `BydDynastyPreviewServiceTest`：blocks 顺序/字段映射、标题清洗与 `无标题`、空正文、`gzh` 400、`sparkora-img:` / 损坏 token 中文异常、无写依赖。
- `BydDynastyMediaServiceTest`：`downloadForPreview` READY 暂存成功、非 READY / URL 来源 / 跨项目 / 文件缺失拒绝、`gzh` 400。
- 前端 `npm run build`：预览组件不使用 `v-html`，blob 请求只在 READY 时发起，视频不下载字节。

### 7. Wrong vs Correct

#### Wrong

```js
// 前端自己解析 Markdown 预览（必然与推送走样）
const blocks = markdown.split(/\n\n/).map((t) => ({ type: 'text', text: t }))
```

#### Correct

```js
const res = await bydApi.preview(projectId, { title: title.value, contentMd: contentMd.value })
if (res.code !== 0) throw new Error(res.msg)
previewBlocks.value = res.data.blocks // 后端 renderer 的真值
```

## 8.3 Scenario: 推送历史（只读分页）

### 1. Scope / Trigger

修改 Web 推送历史、`push-jobs` 列表查询或项目列表推送状态展示时触发。11-12-byd-push-history-status 起生效。

### 2. Signatures

```text
GET /api/projects/{projectId}/byd-dynasty/push-jobs?page=1&size=10
Response: R<PageResult<PushJobSummary>>

PushJobSummary = {
  jobId, versionId, agentId, status,
  result, errorMessage,
  createdAt, claimedAt, startedAt, finishedAt
}
```

### 3. Contracts

- 权限三角色（ADMIN/EDITOR/VIEWER）；`requireBydProject(projectId,false)`，`gzh` 中文 400。
- 固定 `ORDER BY id DESC`；按 `project_id` 过滤，禁止跨项目。
- `page` 最小 1，`size` 限制 1-50，越界回退安全值。
- 摘要**不得包含 `payload`**（正文/媒体清单体积大）；`result` 为 Agent 上报结果（draftId/draftCount 等）。
- 只读接口：不写任务/项目/媒体，不重试、不删除。
- 项目列表 BYD 状态派生读取项目已有 `bydDynastyPublishedAt` / `bydDynastyLastError`，不写 `status` 状态机。

### 4. Validation & Error Matrix

| 条件 | 行为 |
| --- | --- |
| `gzh` 项目 | 中文 400 |
| 项目不存在 | 中文 400「项目不存在」 |
| `page<1` / `size<1` / `size>50` | 回退 1 / 1 / 50 |
| 历史为空 | `rows=[]`，前端「暂无推送记录」 |
| `result_json` 为空/损坏 | `result=null`，不影响其他字段 |
| 前端历史加载失败 | 面板内中文错误，推送功能不受影响 |

### 5. Good/Base/Bad Cases

- Good：连续推送两次 → 历史两条，最新在前，含状态/草稿数；列表显示「已推送」。
- Base：从未推送 → 历史空态；列表「未推送」。
- Bad：历史接口把 `payload_json` 返回给前端，或按最新任务覆盖旧记录。

### 6. Tests Required

- `BydDynastyPushServiceTest`：分页字段、摘要不含 `payload`、`gzh` 400 且不查任务、page/size clamp。
- 前端 `npm run build`：历史表格/分页/空态与 BYD 状态行。

### 7. Wrong vs Correct

#### Wrong

```java
data.put("payload", parseJson(job.getPayloadJson())); // 历史列表禁止
```

#### Correct

```java
PageResult<Map<String,Object>> page = service.listJobs(projectId, page, size); // historyMap 无 payload
```

## 9. Tests Required

- `BydDynastyPlainTextRendererTest`：text/image/video 顺序、BYD token、legacy URL、`sparkora-img:` 拒绝、HTML/表格/链接清洗。
- `BydDynastyPushServiceTest`：payload v2、媒体映射、无封面、视频上限、跨项目/过期/类型错误、`gzh` 400；历史 `listJobs` 分页/摘要不含 payload/gzh 400/clamp。
- `BydDynastyPreviewServiceTest`：预览 blocks 与推送同源、标题清洗、空正文、`gzh`/非法 token 中文 400、零写副作用。
- `BydDynastyMediaServiceTest`：流式上传、原子 rename、大小/类型限制、图库注册、清理、任务范围下载鉴权、预览内容读取门禁。
- `BydDynastyTitleRulesTest`：5-25 边界、emoji code point、strip 全角/EM 空格。
- `VersionServiceUpdateTitleTest`：byd 4/26 字拒绝且不更新；byd 5 字 trim 落库；gzh 空串清 null、gzh 26 字通过。
- Agent `pytest`：图片/视频上传字段、sibling、视频三段消息、失败不写 MMKV、写入校验回滚、v1 旧任务兼容。
- 前端 `npm run build`：`mediaMode` 默认 gzh 不回归，BYD token 解析正确。

## 10. Wrong vs Correct

Wrong：

```java
// 公众号逻辑混入 BYD
String url = imageService.publicUrl(coverImageId);
payload.messages.add(Map.of("type", "img", "imageRef", "COVER-" + coverImageId));
```

Correct：

```java
ArticleProjectEntity project = requireBydProject(projectId, true);
Body body = compileBody(version.getContentMd());
// 只登记正文中实际出现的 BYD media，按 messages 顺序生成 text/img/video
// 不接受封面参数，不调用七牛上传
```
