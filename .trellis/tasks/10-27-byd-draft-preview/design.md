# 技术设计：王朝小程序编辑步草稿预览

> 前置：本文件是实现设计，不代表实施授权；`task.py start` 后才进入编码。

## 1. 设计原则

1. **推送同源**：预览不解析 Markdown，只展示 `BydDynastyPlainTextRenderer.compile(contentMd)` 的有序块。渲染规则只存在一处。
2. **预览零副作用**：预览接口只读项目 channel 与内存中的 Markdown，不写库、不延长媒体、不创建任务。
3. **媒体按需鉴权读取**：暂存图片通过 JWT 鉴权的内容接口取 blob；不暴露直链，不把大文件塞进 JSON。
4. **失败保留上次成果**：编译/网络错误只影响本次刷新，上一次成功预览继续显示，避免边打字边闪白。

## 2. 后端设计

### 2.1 新增 DTO

`src/main/java/com/sparkora/web/dto/BydPreviewRequest.java`

```java
public record BydPreviewRequest(String title, String contentMd) {}
```

- 两个字段都可空；`null` 与空串等价。
- 不做 `@Valid` 必填校验（预览允许空正文/空标题）。

### 2.2 新增服务

`src/main/java/com/sparkora/service/BydDynastyPreviewService.java`

```java
@Service
public class BydDynastyPreviewService {
    private final ArticleProjectMapper projectMapper;

    public Map<String, Object> preview(Long projectId, BydPreviewRequest req) {
        ArticleProjectEntity project = requireBydProject(projectId);
        List<BydDynastyPlainTextRenderer.Block> blocks =
                BydDynastyPlainTextRenderer.compile(req == null ? "" : safe(req.contentMd()));
        ...
    }
}
```

- `requireBydProject`：项目不存在 → `IllegalArgumentException("项目不存在")`；`channel != byd_miniapp` → `IllegalArgumentException("仅比亚迪王朝小程序项目可执行该操作")`。与 `BydDynastyPushService` / `BydDynastyMediaService` 同口径（三处一致的小片段，暂不额外抽 guard bean）。
- 块映射：
  - `TextBlock` → `{"type":"text","text":...}`
  - `ImageBlock`，target 以 `sparkora-byd-media:` 开头 → `{"type":"image","mediaId":...}`
  - `ImageBlock`，target 为 `http(s)`（历史兼容） → `{"type":"image","url":...}`
  - `VideoBlock` → `{"type":"video","mediaId":...}`
- 标题：`BydDynastyPlainTextRenderer.renderInline(title)`，空 → `"无标题"`（与 payload 一致）。
- 返回：

```json
{
  "title": "清洗后的标题",
  "blocks": [
    {"type": "text", "text": "第一段"},
    {"type": "image", "mediaId": "abc123"},
    {"type": "video", "mediaId": "vid001"},
    {"type": "image", "url": "https://..."}
  ]
}
```

- `compile` 抛出的 `IllegalArgumentException`（公众号 token、损坏媒体地址）不吞掉，由控制器转中文 `R.fail(400, msg)`。
- 空正文返回 `blocks: []`，由前端显示空态（不抛错）。

### 2.3 控制器

`ProjectBydDynastyController` 新增：

| 方法 | 路径 | 权限 | 请求 | 响应 |
|---|---|---|---|---|
| POST | `/api/projects/{projectId}/byd-dynasty/preview` | ADMIN/EDITOR/VIEWER | `{title?, contentMd?}` | `R<{title, blocks[]}>`；编译失败 `R.fail(400, 中文原因)` |

- 与既有 BYD 接口一致：`IllegalArgumentException`/`IllegalStateException` → `R.fail(400, ...)`，其他异常 → `R.fail(500, "生成小程序预览失败: ...")`。
- `SecurityUtil.require()` 不需要（只读），但仍走 Security 的 JWT 过滤链。

### 2.4 媒体内容读取

`BydDynastyMediaService` 新增只读方法：

```java
public MediaDownload downloadForPreview(Long projectId, String mediaId) {
    requireBydProject(projectId);
    BydDynastyMediaEntity row = requireProjectMedia(projectId, mediaId);
    if (!SOURCE_STAGED.equals(row.getSourceKind())) {
        throw new IllegalArgumentException("该媒体不是暂存文件，不能通过内容接口读取");
    }
    if (!STATE_READY.equals(row.getStorageState())) {
        throw new IllegalStateException("媒体尚未准备完成");
    }
    Path file = resolveStoredPath(row);
    if (!Files.isRegularFile(file)) throw new IllegalStateException("媒体文件不存在");
    return new MediaDownload(new FileSystemResource(file), row.getFileName(), row.getMimeType(), Files.size(file));
}
```

`ProjectBydDynastyMediaController` 新增：

| 方法 | 路径 | 权限 | 响应 |
|---|---|---|---|
| GET | `/api/projects/{projectId}/byd-dynasty/media/{mediaId}/content` | ADMIN/EDITOR/VIEWER | `200` 二进制（`Content-Type=媒体 MIME`、`Content-Disposition: inline`）；`400` 渠道/来源不合法；`404` 媒体不存在或不属于项目；`409` 未 READY/文件缺失 |

- **约定例外**：该接口返回 `ResponseEntity<Resource>`，不使用 `R<T>` 包装，以便浏览器/axios 按 blob 读取并正确设置 MIME。
- 不支持 Range（预览不播放视频；图片无需 Range）。若未来要播放视频再单独加 `ResourceRegion`。
- 鉴权依赖 `Authorization: Bearer`，因此前端用 axios 取 blob，不能直接用 `<img src="/api/...">`（img 不带请求头）。

### 2.5 与推送链路的边界

- 预览不调用 `mediaService.requireReadyForPush`，因此 PENDING/缺失媒体不会让预览接口失败；状态由前端叠加展示。
- 预览不校验视频数量上限（推送门禁保持不变）；预览里出现第 4 个视频时仍展示，但编辑步/推送步会拦截。
- 预览不调用 `extendLifetimeForJob`。

## 3. 前端设计

### 3.1 API

`frontend/src/api/index.js`

```js
export const bydApi = {
  ...,
  preview: (projectId, payload) =>
    http.post(`/projects/${projectId}/byd-dynasty/preview`, payload || {}, { skipGlobalErrorToast: true })
}

export const bydMediaApi = {
  ...,
  content: (projectId, mediaId) =>
    http.get(`/projects/${projectId}/byd-dynasty/media/${bydMediaIdPath(mediaId)}/content`,
      { responseType: 'blob', skipGlobalErrorToast: true, timeout: 30000 })
}
```

- `http` 响应拦截器返回 `resp.data`；blob 请求成功时拿到 `Blob`，失败时 axios reject。
- 复用现有 `bydMediaIdPath` 做 id 校验。

### 3.2 预览组件

新增 `frontend/src/components/preview/BydDraftPreview.vue`

Props：

```js
{
  projectId: [String, Number],
  title: String,          // 后端清洗后的标题
  blocks: Array,          // 后端返回的 blocks
  mediaStatus: Object,    // mediaId -> 现有媒体快照
  loading: Boolean,
  error: String
}
```

结构：

```text
pane-head：小程序草稿预览 | loading 指示 | error 小标签
mini-phone
  ├─ 顶部条：王朝小程序 · 草稿
  ├─ 标题
  ├─ v-for blocks
  │    ├─ text  → 纯文本气泡（white-space: pre-wrap）
  │    ├─ image → 缩略图 / 加载骨架 / 状态占位
  │    └─ video → 视频卡片（图标 + 文件名 + 时长 + 状态）
  └─ 空态：正文为空
```

媒体解析规则：

1. `block.url` 存在（历史 http 图）→ 直接作为 `<img src>`。
2. `block.mediaId` 且 `mediaStatus[mediaId].url` 存在（图库来源）→ 用该公网 URL。
3. `block.mediaId` 且来源为暂存 → 调 `bydMediaApi.content` 取 blob，`URL.createObjectURL` 后作为 `src`。
4. 状态非 `READY`：不发内容请求，显示占位与中文原因（待准备/缺失/过期/类型不符）。
5. 请求失败：显示「图片加载失败」占位，不影响其他消息。

Object URL 生命周期：

- 组件内 `Map<mediaId, string>` 缓存；同一 mediaId 只请求一次。
- `watch(blocks)` 后清理本次已不存在的 mediaId，`URL.revokeObjectURL`。
- `onBeforeUnmount` 全部释放。
- 不用图片缓存穿透到全局，避免跨项目串图。

视频卡片字段：`mediaStatus[mediaId]` 的 `fileName`、`durationSeconds`、`storageState`；缺失时显示「视频」+ 状态。

### 3.3 编辑步集成

`frontend/src/views/project/BydEditorStep.vue`

- 将现有 `.editor-pane` 包进双栏容器：

```html
<div ref="splitRef" class="duo" :class="{ dragging: isSplitDragging }">
  <div class="pane pane-left" :style="{ flex: `0 0 ${splitPercent}%` }">
    <!-- 现有 editor-pane 内容 -->
  </div>
  <div class="splitter" role="separator" ... />
  <BydDraftPreview class="pane pane-right"
                   :project-id="projectId" :title="previewTitle" :blocks="previewBlocks"
                   :media-status="mediaStatus" :loading="previewLoading" :error="previewError" />
</div>
```

- 分栏逻辑复制 `StepPreview.vue` 的百分比拖拽（30%~75%、localStorage key `sparkora.byd-editor.split`），不抽新公共 composable（现有 `useSplitPane` 是 px 侧栏语义，不匹配）。
- viewer 只读时左侧仍渲染只读 textarea，右侧预览照常工作。

状态与请求：

```js
const previewTitle = ref('')
const previewBlocks = ref([])
const previewError = ref('')
const previewLoading = ref(false)
let previewTimer = null
let previewSeq = 0

const refreshPreview = async () => {
  const seq = ++previewSeq
  previewLoading.value = true
  try {
    const res = await bydApi.preview(projectId.value, { title: title.value, contentMd: contentMd.value })
    if (seq !== previewSeq) return
    if (res.code !== 0) throw new Error(res.msg || '预览生成失败')
    previewTitle.value = res.data?.title || ''
    previewBlocks.value = res.data?.blocks || []
    previewError.value = ''
  } catch (e) {
    if (seq !== previewSeq) return
    previewError.value = e?.response?.data?.msg || e?.message || '预览生成失败'
    // 保留 previewBlocks / previewTitle，不闪白
  } finally {
    if (seq === previewSeq) previewLoading.value = false
  }
}

watch([title, contentMd], () => {
  if (!loaded.value) return
  clearTimeout(previewTimer)
  previewTimer = setTimeout(refreshPreview, 400)
})
```

- `loadContent` 成功后立即 `refreshPreview()` 一次（不等 400ms）。
- `onBeforeUnmount` 清 timer。
- 不做滚动同步（小程序消息流与源码行号无稳定映射）。

### 3.4 样式

- 手机框：圆角 + 边框 + 阴影，宽度自适应右栏；消息区 `overflow-y: auto`。
- 文本气泡：浅灰底、圆角、`white-space: pre-wrap`、`word-break: break-word`；不使用 `v-html`。
- 图片：`max-width: 100%`、`border-radius`、`max-height: 280px`、`object-fit: cover`。
- 视频卡片：横向布局，图标 + 元信息；`cursor: default`（不可播放）。
- 全部使用现有 CSS 变量，不引入新主题色。

## 4. 数据流

```text
CodeMirror contentMd/title
        │ 400ms debounce
        ▼
POST /byd-dynasty/preview {title, contentMd}
        │
        ▼
BydDynastyPreviewService.preview
        ├─ requireBydProject(channel=byd_miniapp)
        ├─ BydDynastyPlainTextRenderer.compile(contentMd)
        └─ renderInline(title)
        │
        ▼
{title, blocks[]}
        │
        ▼
BydDraftPreview
        ├─ text  → 纯文本气泡
        ├─ image → mediaStatus.url / GET media content(blob)
        └─ video → 卡片（只读 mediaStatus）
```

## 5. 兼容性与降级

- 后端 renderer 抛错：接口 400，前端保留上次预览 + 错误标签。
- `mediaStatus` 尚未加载：图片先显示骨架/占位，状态到达后按 READY 取图；视频卡片先显示「检查中」。
- 图片内容接口失败：单条消息显示加载失败占位，不阻塞其他消息。
- localStorage 不可用：分栏使用默认比例，不抛异常。
- 宽屏 1280：默认左 62% / 右 38%，保证编辑器仍可用。

## 6. 测试策略

后端：

- `BydDynastyPreviewServiceTest`（Mockito）：
  - 正常项目 + 文本/图片/视频顺序映射。
  - 标题清洗（Markdown/链接去除）与空标题兜底。
  - 空正文返回空 blocks。
  - `gzh` 项目 400 中文。
  - 公众号 token / 损坏媒体地址抛中文异常。
- `BydDynastyMediaServiceTest` 增补：
  - `downloadForPreview` 返回 READY 暂存文件。
  - 非 READY、URL 来源、跨项目媒体分别拒绝。

前端：

- `npm run build` 必须通过。
- 人工验证清单见 `implement.md`。

## 7. 风险与回滚

| 风险 | 缓解 |
|---|---|
| 预览接口频繁调用增加后端压力 | 400ms 防抖 + 响应序号丢弃旧结果；接口纯内存编译，无 DB 写 |
| 图片较多时 blob 占内存 | 仅图片、单次缓存、移除即 revoke；视频不加载 |
| 内容接口鉴权被绕过 | 项目 + channel + 归属 + READY 四重校验；不暴露静态目录 |
| 预览与推送出现偏差 | 预览直接复用 renderer；renderer 测试覆盖两种消费方 |
| 影响公众号链路 | 新接口/新组件全部挂 BYD 子域；不改公众号 StepPreview |

回滚：删除新增端点与组件、还原 `BydEditorStep` 双栏包装即可；无数据库迁移，无数据回滚成本。
