# 小程序推送状态与推送历史

## Goal

1. 小程序项目列表不再显示误导性的通用状态「草稿」，改为按最近推送结果显示 **未推送 / 已推送 / 推送失败**。
2. 推送页新增 **推送历史**：展示每次推送的时间、任务状态、草稿数、失败原因，支持分页。推送本身仍可执行多次。

## 背景

- 小程序推送任务已写入 `sparkora_byd_dynasty_push_job`，每次推送都会新增一条任务记录，但 Web 端只展示「最近一次任务」。
- 项目 `status` 仍为 `DRAFT`（推送目标是小程序草稿箱，不是公众号发布），列表状态列因此显示「草稿」，用户无法判断是否推送成功。
- 项目表已有 `byd_dynasty_published_at`（最近成功时间）、`byd_dynasty_last_error`（最近失败原因），但没有历史任务列表接口/UI。
- Windows Agent 控制面板有本地推送历史，但 Web 端看不到服务端任务记录。

## Requirements

### R1：项目列表推送状态（前端展示派生，不改底层状态）

- 当 `channel == byd_miniapp` 时，列表「状态」列不再显示 `project.status` 的通用文案，改为：
  - `bydDynastyLastError` 非空 → 「推送失败」（危险色，tooltip 显示错误摘要）；
  - 否则 `bydDynastyPublishedAt` 非空 → 「已推送」（成功色，tooltip 显示最近成功时间）；
  - 否则 → 「未推送」（普通色）。
- 底层 `sparkora_article_project.status` 保持原值（通常 DRAFT），不进入状态机，不写 `PUBLISHED_DRAFT`。
- `gzh` 项目状态列保持现有 `statusLabel/statusTagType` 行为，零变化。
- 列表状态筛选仍按服务端 `status` 过滤；不新增「推送状态」筛选（本次不做）。

### R2：推送历史接口

- 新增只读接口：`GET /api/projects/{projectId}/byd-dynasty/push-jobs?page=1&size=10`。
- 权限：ADMIN / EDITOR / VIEWER。
- 校验项目存在且 `channel == byd_miniapp`；`gzh` 返回中文 400。
- 按任务 id 倒序（最新在前），返回分页结果 `{rows, total, page, size}`。
- 每条历史只返回摘要字段：`jobId`、`versionId`、`status`、`createdAt`、`claimedAt`、`startedAt`、`finishedAt`、`errorMessage`、`result`（含 `draftId`/`draftCount` 等 Agent 上报结果）；**不返回 payload**（体积大且含正文/媒体清单）。
- `size` 限制在 1-50，`page` 最小 1；非法值回退默认。
- 不新增删除/重试/取消接口；历史仅审计展示。

### R3：推送页历史列表

- `BydDynastyPanel.vue` 在「最近任务」区块下方新增「推送历史」：
  - 列：推送时间、状态（待领取/执行中/成功/失败）、草稿数、结果/错误、任务 ID（可截断展示）。
  - 分页（默认每页 10 条，可翻页）；无记录时显示「暂无推送记录」。
  - 加载失败显示中文错误，不阻塞推送面板其他功能。
- 进入推送页时加载第 1 页；创建新任务后刷新第 1 页；任务进入 SUCCESS/FAILED（轮询结束）后刷新当前页；「刷新状态」按钮同时刷新历史。
- 状态颜色：SUCCESS=success、FAILED=danger、RUNNING=warning、PENDING=info。
- 草稿数优先取 `result.draftCount`，缺失显示 `-`；失败原因取 `errorMessage`。
- 不展示 payload 原文、媒体清单或本地路径。

### R4：多次推送与兼容

- 允许多次推送；每次推送新增一条历史记录，不覆盖旧记录。
- 存量任务记录（含旧 payload v1/v2）应正常出现在历史中；摘要解析失败时仅缺字段，不影响列表。
- 不新增数据库字段/迁移，不修改 Agent / MMKV 协议。
- 推送页现有「最近任务」/成功时间/失败原因展示保留。

## Non-goals

- 不改变小程序项目底层状态机，不写入 `PUBLISHED_DRAFT`。
- 不实现推送记录删除、重试、取消或详情页。
- 不新增推送状态筛选、排序或导出。
- 不修改 Windows Agent 控制面板的本地历史。
- 不改变推送次数限制或草稿覆盖语义。

## Acceptance Criteria

- [ ] 小程序项目列表：从未推送的项目显示「未推送」；成功推送后显示「已推送」；最近一次失败后显示「推送失败」。
- [ ] 列表中的「已推送/推送失败」tooltip 显示对应时间/错误摘要。
- [ ] `gzh` 项目列表状态列与现状一致。
- [ ] 推送页出现「推送历史」，成功后刷新可见新记录（时间/状态/草稿数/任务 ID）。
- [ ] 多次推送后历史按时间倒序展示多条记录，可翻页。
- [ ] 历史项不包含 payload、媒体清单或本机路径。
- [ ] `gzh` 项目调用历史接口返回中文 400。
- [ ] 历史接口按项目隔离，不能读取其他项目的任务。
- [ ] 新增/更新后端用例通过；`mvn test` 全量通过；`npm run build` 通过。

## Constraints

- 复用现有 `sparkora_byd_dynasty_push_job` 表与 `BydDynastyPushService`，不新增迁移。
- 后端沿用 `R<T>` + `PageResult<T>` + 中文错误约定。
- 前端沿用 Element Plus 与现有 CSS 变量；历史表格放在 `BydDynastyPanel.vue` 内。
- 工作区存在其他任务（`10-31-fix-imitation-create`）未提交改动，实施/提交只能包含本任务文件。
