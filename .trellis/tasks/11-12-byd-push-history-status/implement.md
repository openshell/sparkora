# 实施计划：小程序推送状态与推送历史

> 前置：仅在用户批准规划并执行 `task.py start` 后编码。当前文档不是实施授权。

## 0. 实施前检查

- [ ] 记录 `git status`：工作区已有 `10-31-fix-imitation-create` 相关改动，本任务不得回滚。
- [ ] 阅读 `prd.md`、`design.md`、`docs/spec/channel.md`、`.trellis/spec/backend/byd-miniapp-push.md`、`.trellis/spec/frontend/index.md`。
- [ ] 确认无数据库迁移、无新增写接口。
- [ ] 确认 `PageResult` 构造签名 `(rows, total, page, size)`；MyBatis-Plus 分页插件已启用（项目列表已用）。

## 1. 后端：历史列表接口

- [ ] `BydDynastyPushService`：
  - import `Page`、`PageResult`；
  - 新增 `public PageResult<Map<String,Object>> listJobs(Long projectId, long page, long size)`；
  - `requireBydProject(projectId, false)`；
  - page/size clamp（page≥1，1≤size≤50）；
  - `QueryWrapper.eq("project_id", projectId).orderByDesc("id")`；
  - `historyMap` 摘要（jobId/versionId/agentId/status/result/errorMessage/createdAt/claimedAt/startedAt/finishedAt），**不含 payload**。
- [ ] `ProjectBydDynastyController` 新增 `GET /byd-dynasty/push-jobs`（三角色），异常映射中文 400/500。
- [ ] 确认既有 `POST /push-jobs` 与 `GET /push-jobs/{jobId}` 不受影响。

验证：

```bash
mvn -q -DskipTests compile
```

## 2. 后端测试

- [ ] `BydDynastyPushServiceTest` 增加：
  - `listJobs` 正常分页（mock `jobMapper.selectPage`），断言 rows/total/page/size、状态、result；
  - 断言 row 不含 `payload` key；
  - `gzh` 项目 → 中文异常；
  - page=0 / size=999 → 返回 page=1 / size=50。
- [ ] 如方便，补控制器端点权限/路径冒烟（MockMvc standalone 或反射），不强制。
- [ ] 全量测试无回归。

验证：

```bash
mvn -q -Dtest=BydDynastyPushServiceTest test
mvn test
```

## 3. 前端：历史列表

- [ ] `frontend/src/api/index.js`：`bydApi.listJobs(projectId, { page, size })`，`skipGlobalErrorToast: true`。
- [ ] `BydDynastyPanel.vue`：
  - 新增 history 状态与 `loadHistory(page, {notify})`；
  - `onMounted` 并行加载 state/history；
  - `createJob` 成功后 `loadHistory(1)`；
  - 轮询进入 SUCCESS/FAILED 时刷新当前页；
  - `reload()` 同时刷新状态与历史；
  - 模板新增「推送历史」表格 + 分页 + 空态 + 错误提示；
  - `historyTagType` / 草稿数 / 错误摘要 / 任务 ID 截断；
  - 不展示 payload。
- [ ] 检查样式使用现有 CSS 变量，表格在窄容器内不溢出。

验证：

```bash
cd frontend && npm run build
```

## 4. 前端：项目列表推送状态

- [ ] `ProjectList.vue`：
  - 新增 `bydPushState(row)`（失败优先 → 已推送 → 未推送，含 tooltip 文案；错误截断 120 字）；
  - 状态列 BYD 行用 `el-tooltip + el-tag` 展示派生状态；
  - `gzh` 行保持原 `statusLabel/statusTagType`；
  - 不改筛选/排序/分页。
- [ ] 检查 `fmtTime` 对 `bydDynastyPublishedAt` 的格式化（复用现有函数）。

验证：

```bash
cd frontend && npm run build
```

## 5. 手工联调

- [ ] `./dev.sh restart backend`，小程序项目推送成功一次 → 回到项目列表，状态显示「已推送」，tooltip 显示时间。
- [ ] 再次推送 → 推送页历史出现两条，时间倒序。
- [ ] 让 Agent 失败一次（或直接改任务状态模拟）→ 列表显示「推送失败」，tooltip 显示原因。
- [ ] 从未推送的项目 → 「未推送」。
- [ ] 公众号项目列表状态列不变。
- [ ] 历史翻页、空态、接口失败提示正常。
- [ ] 直接调用 `GET /api/projects/{gzhId}/byd-dynasty/push-jobs` → 中文 400。
- [ ] 跨项目 job 不可见（接口按 project_id 过滤）。

## 6. 文档与收尾

- [ ] 更新 `docs/spec/channel.md`：
  - §2 接口表新增 `GET /push-jobs` 历史列表；
  - §3.2 推送步说明新增历史列表与列表派生状态；
  - §5 验收状态追加。
- [ ] 更新 `.trellis/spec/backend/byd-miniapp-push.md`：历史列表摘要字段与 payload 不返回的约束。
- [ ] `git status` 只包含本任务文件；不要 stage `ProjectEdit.vue`、`StepBrief.vue`、`docs/spec/imitation.md`、`.trellis/tasks/10-31-fix-imitation-create/`。
- [ ] 提交建议：`feat(byd-miniapp): 推送状态与推送历史`。

## 7. 评审门与回滚

评审门：

1. 后端编译 + 服务测试通过后再动前端。
2. 前端构建通过 + 手工联调完成后再更新文档。
3. 确认 diff 不含其他任务改动后再提交。

回滚点：

- 后端：删除 `listJobs`/`historyMap` 与控制器端点。
- 前端：还原 `BydDynastyPanel` 历史块与 `ProjectList` 状态列；删除 API 方法。
- 无数据库迁移；既有任务数据不受影响。
