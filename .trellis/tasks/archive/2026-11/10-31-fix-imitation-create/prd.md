# 修复文章仿写创建丢失原文导致 undefined projectId

## Goal

修复文章仿写创建链路：创建 payload 漏传参考原文，后端返回业务 400，前端未校验 `code` 仍跳转 `/projects/undefined`，最终在简报页点「开始深度研究」时报「参数 projectId 格式不正确」。同时收敛仿写页的加载态与已失效的意图参数。

## Background

线上复现（nginx 日志）：

```
POST /api/projects/undefined/imitation/analyze
GET  /api/projects/undefined/brief?gen=imitation
POST /api/projects/undefined/deep/clarify/start  → 参数 projectId 格式不正确
```

根因：`ProjectEdit.vue` 的 `doSave()` 组装 payload 时未写入 `imitationText`，后端 `ArticleProjectController.create` 返回 `R.fail(400, "文章仿写必须粘贴参考原文")`（HTTP 200、无 `data`）；`doSave` 直接 `return res.data`（`undefined`），调用方据此拼出 `/projects/undefined`。id 无效导致项目加载为 null，`isImitation=false`，仿写项目被渲染成主题创作引导页并显示「开始深度研究」，点击即命中 `DeepController` 的 `@PathVariable Long projectId` 解析失败。

## Requirements

- R1 创建 payload 必须携带参考原文：仅公众号 + `genSource=IMITATION` 时提交 `imitationText`（「仅存草稿」与「创建并分析原文」共用 `doSave`，两条路径都要修复）。
- R2 `doSave` 必须校验业务码：`res.code !== 0` 时提示 `res.msg` 并抛错，不得返回 `undefined`，调用方不得继续导航。
- R3 加载态守卫：`props.project` 尚未就位时，StepBrief 不渲染任何模式相关的引导/主操作（含 header 的「开始深度研究」），统一显示骨架；project 就位后再按 `genSource` 分流。
- R4 清理死参数：移除 `ProjectEdit` 跳转中的 `?gen=imitation` 与 `StepBrief` 中仅用于删除该参数的逻辑。
- R5 不改后端契约、不改状态机、不改仿写生成/相似度逻辑。

## Acceptance Criteria

- [ ] AC1 仿写创建（创建并分析原文）请求体包含 `imitationText`，后端返回 `code=0` 与数字 id，跳转 `/projects/{id}`（无 `?gen=imitation`）。
- [ ] AC2 仿写「仅存草稿」同样提交 `imitationText`，成功后跳转 `/projects/{id}`。
- [ ] AC3 任一下拉/校验导致后端业务失败时，页面停留并显示后端中文 msg，URL 不出现 `undefined`。
- [ ] AC4 仿写项目进入详情页、project 尚未加载时只显示骨架，不出现「开始深度研究」按钮或 header 动作；加载完成后显示原文分析视图。
- [ ] AC5 `npm run build` 通过。
- [ ] AC6 手工回归：创建仿写项目 → 简报页分析原文 → 版本页生成，链路正常。

## Out of Scope

- 调整创建后“先导航再发起分析”的时序（保留失败在详情页可见重试的既有行为）。
- 改造 READY 状态自动跳转 versions 的规则（主题创作同款行为，需单独评估）。
- 后端仿写服务与相似度算法。
