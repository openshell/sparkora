# 实施计划：王朝小程序编辑步草稿预览

> 前置：仅在用户批准规划并执行 `task.py start` 后编码。当前文档不是实施授权。

## 0. 实施前检查

- [ ] `git status` 干净或改动范围可解释（当前仅有 1 个无关未跟踪/改动路径时确认不误提交）。
- [ ] 阅读 `prd.md`、`design.md`、`.trellis/spec/backend/byd-miniapp-push.md`、`.trellis/spec/backend/quality-guidelines.md`、`.trellis/spec/frontend/index.md`、`docs/spec/channel.md`。
- [ ] 确认 `BydDynastyPlainTextRenderer` 可见性为包私有、预览服务放入 `com.sparkora.service`。
- [ ] 记录公众号预览/发布手工基线（无需改代码，确认不触碰 `StepPreview`）。
- [ ] 确认无数据库迁移需求（本任务只读）。

## 1. 后端：预览接口

- [ ] 新增 `src/main/java/com/sparkora/web/dto/BydPreviewRequest.java`（record：title、contentMd）。
- [ ] 新增 `src/main/java/com/sparkora/service/BydDynastyPreviewService.java`：
  - `requireBydProject`（项目不存在 / 非 `byd_miniapp` 中文异常）。
  - 调 `BydDynastyPlainTextRenderer.compile` + `renderInline`。
  - 把 Block 映射为 `{type,text|mediaId|url}`，空正文返回空 blocks。
- [ ] `ProjectBydDynastyController` 增加 `POST /preview`，`@PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")`，异常映射中文 400/500。
- [ ] 确认预览方法不调用任何写服务、不注入媒体写 Mapper。

验证：

```bash
mvn -q -DskipTests compile
```

## 2. 后端：暂存图片内容接口

- [ ] `BydDynastyMediaService` 增加 `downloadForPreview(projectId, mediaId)`：
  - `requireBydProject` + `requireProjectMedia`；
  - 仅 `SOURCE_STAGED` + `STATE_READY`；
  - `resolveStoredPath` 校验位于媒体根目录内。
- [ ] `ProjectBydDynastyMediaController` 增加 `GET /{mediaId}/content`：
  - 三角色可读；返回 `ResponseEntity<Resource>`，`Content-Type` 用记录 MIME，`Content-Disposition: inline`。
  - 来源不合法 400、不存在/跨项目 404、未 READY/文件缺失 409。
  - 在方法注释中注明「二进制接口是 `R<T>` 约定的例外」。
- [ ] 确认不新增静态资源映射，不把 `BYD_MEDIA_STORAGE_DIR` 暴露为可直链目录。

验证：

```bash
mvn -q -DskipTests compile
```

## 3. 后端测试

- [ ] 新增 `src/test/java/com/sparkora/service/BydDynastyPreviewServiceTest.java`：
  - 正常 blocks 顺序与字段（text / image mediaId / image url / video mediaId）。
  - 标题清洗与空标题 → 无标题。
  - 空正文 → 空 blocks。
  - `gzh` 项目 → 中文 400。
  - `sparkora-img:` / 损坏媒体 → 中文异常。
  - 断言未调用任何写方法（服务无写依赖）。
- [ ] 扩展 `BydDynastyMediaServiceTest`：
  - READY 暂存图片可下载、MIME/文件名正确。
  - PENDING/FAILED、URL 来源、跨项目媒体被拒绝。
- [ ] 跑全量后端测试，确认推送/媒体既有用例不回归。

验证：

```bash
mvn -q -Dtest=BydDynastyPreviewServiceTest,BydDynastyMediaServiceTest test
mvn test
```

## 4. 前端 API 与预览组件

- [ ] `frontend/src/api/index.js`：
  - `bydApi.preview(projectId, {title, contentMd})`，`skipGlobalErrorToast: true`。
  - `bydMediaApi.content(projectId, mediaId)`，`responseType: 'blob'`、`skipGlobalErrorToast: true`。
- [ ] 新增 `frontend/src/components/preview/BydDraftPreview.vue`：
  - props：projectId、title、blocks、mediaStatus、loading、error。
  - 文本气泡（纯文本、pre-wrap）；图片（url 直用 / 暂存 blob）；视频卡片（文件名/时长/状态）。
  - blob 缓存 + 去重 + 移除时 revoke + 卸载时全量 revoke。
  - 非 READY 不发内容请求，展示中文占位；单图失败不影响其他消息。
  - 空正文空态；error 标签保留上次预览。
- [ ] 组件内禁止 `v-html`，禁止直接 `<img :src="/api/...">`（无鉴权头）。

验证：

```bash
cd frontend && npm run build
```

## 5. 前端：编辑步双栏集成

- [ ] `BydEditorStep.vue`：
  - 把现有编辑器块包进 `.duo`，右侧挂 `BydDraftPreview`。
  - 复制 `StepPreview` 的百分比拖拽逻辑（30%~75%，localStorage `sparkora.byd-editor.split`，键盘左右键可调）。
  - 新增 `previewTitle/previewBlocks/previewError/previewLoading`、400ms 防抖、请求序号守卫。
  - `loadContent` 成功后立即预览一次；`onBeforeUnmount` 清 timer。
  - 失败保留上次 blocks；错误文案优先取后端 `msg`。
- [ ] 调整编辑器/预览 pane 高度：双栏填满剩余空间，各自内部滚动；viewer 的只读 textarea 仍可用。
- [ ] 确认现有媒体门禁、保存、去推送、配图抽屉、路由离开确认不受影响。

验证：

```bash
cd frontend && npm run build
```

## 6. 手工联调

- [ ] `./dev.sh restart backend`（或 `./dev.sh start`），登录后进入一个 `byd_miniapp` 项目编辑步。
- [ ] 纯文本 + 多段落 + 列表：预览消息顺序与换行符合预期，标题去除 Markdown 标记。
- [ ] 上传图片：预览显示缩略图；删除 token 后消息消失、object URL 释放（DevTools Memory 无明显增长）。
- [ ] 图库插图：预览使用公网 URL 显示。
- [ ] 上传视频：显示卡片（文件名/时长），Network 中无大视频下载。
- [ ] 输入 `![](sparkora-img:abc)` 或损坏 token：预览显示中文错误并保留上次预览；推送门禁仍拦截。
- [ ] 媒体上传中（PENDING）：预览显示「准备中」占位，不报错。
- [ ] VIEWER 账号：可看预览，编辑器只读。
- [ ] 打开一个 `gzh` 项目，用浏览器/curl 直接调用预览接口，确认中文 400。
- [ ] 跨项目 mediaId 调内容接口，确认 404/400。
- [ ] 刷新页面：分栏比例保持。

## 7. 文档与收尾

- [ ] 更新 `docs/spec/channel.md`：新增预览接口、媒体内容接口、权限与二进制例外说明。
- [ ] 更新 `.trellis/spec/backend/byd-miniapp-push.md`：补充「预览与推送同源 renderer」的只读契约。
- [ ] 更新 `docs/spec/overview.md` 接口清单（如该清单维护了 BYD 子域接口）。
- [ ] 检查 `.env.example` / 配置：本任务无新增配置。
- [ ] `git status` 只包含本任务相关文件，提交信息建议 `feat(byd-miniapp): 编辑步新增草稿预览`。

## 8. 评审门与回滚

评审门：

1. 后端编译 + 新增测试通过后再动前端。
2. 前端构建通过 + 手工联调清单完成后再更新文档。
3. 文档更新后再提交。

回滚点：

- 后端：删除 preview 端点 + `BydDynastyPreviewService` + `BydPreviewRequest`；删除 content 端点 + `downloadForPreview`。
- 前端：删除 `BydDraftPreview.vue`、还原 `BydEditorStep.vue` 双栏包装、删除两个 api 方法。
- 无数据库迁移；媒体文件与任务数据不受影响。
