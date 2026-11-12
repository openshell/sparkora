# 技术设计：小程序推送状态与推送历史

> 前置：本文件是实现设计，不代表实施授权；`task.py start` 后才进入编码。

## 1. 设计原则

1. **不改状态机**：小程序推送目标是小程序草稿箱，项目 `status` 继续留在 `DRAFT`；列表展示用推送结果字段派生。
2. **历史只读**：新增分页查询接口，不提供删除/重试/取消；历史来源是既有 `sparkora_byd_dynasty_push_job`。
3. **摘要不传 payload**：历史列表不返回 `payload_json`，避免正文/媒体清单与体积问题。
4. **项目隔离**：历史接口必须校验项目 channel，并按 `project_id` 过滤。

## 2. 工作区约束（重要）

当前工作区存在其他任务未提交改动：`frontend/src/views/ProjectEdit.vue`、`frontend/src/views/project/StepBrief.vue`、`docs/spec/imitation.md`、`.trellis/tasks/10-31-fix-imitation-create/`。

- 本任务不改 `ProjectEdit.vue` / `StepBrief.vue`。
- 提交只 stage 本任务文件，禁止 `git add -A`。

## 3. 后端设计

### 3.1 历史接口

`BydDynastyPushService#listJobs`：

```java
public PageResult<Map<String, Object>> listJobs(Long projectId, long page, long size) {
    requireBydProject(projectId, false);
    long safePage = Math.max(1, page);
    long safeSize = Math.min(50, Math.max(1, size));
    Page<BydDynastyPushJobEntity> p = new Page<>(safePage, safeSize);
    QueryWrapper<BydDynastyPushJobEntity> qw = new QueryWrapper<>();
    qw.eq("project_id", projectId).orderByDesc("id");
    Page<BydDynastyPushJobEntity> result = jobMapper.selectPage(p, qw);
    List<Map<String, Object>> rows = result.getRecords().stream().map(this::historyMap).toList();
    return new PageResult<>(rows, result.getTotal(), safePage, safeSize);
}
```

`historyMap`（不包含 payload）：

```java
private Map<String, Object> historyMap(BydDynastyPushJobEntity job) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("jobId", job.getJobId());
    data.put("versionId", job.getVersionId());
    data.put("agentId", job.getAgentId());
    data.put("status", job.getStatus());
    data.put("result", job.getResultJson() == null ? null : parseJson(job.getResultJson()));
    data.put("errorMessage", job.getErrorMessage());
    data.put("createdAt", job.getCreatedAt());
    data.put("claimedAt", job.getClaimedAt());
    data.put("startedAt", job.getStartedAt());
    data.put("finishedAt", job.getFinishedAt());
    return data;
}
```

- 复用 `requireBydProject`（项目不存在 / 非 `byd_miniapp` → 中文 `IllegalArgumentException`）。
- 需要新增 import：`com.baomidou.mybatisplus.extension.plugins.pagination.Page`、`com.sparkora.domain.dto.PageResult`。
- `size` 上限 50、`page` 下限 1；非法/越界回退到安全值，不报错。
- 排序固定 `id desc`，不提供用户排序参数。

### 3.2 控制器

`ProjectBydDynastyController` 新增：

| 方法 | 路径 | 权限 | 请求 | 响应 |
|---|---|---|---|---|
| GET | `/api/projects/{projectId}/byd-dynasty/push-jobs` | ADMIN/EDITOR/VIEWER | `page=1&size=10` | `R<PageResult<Map>>`；`gzh`/非法项目 → 中文 400 |

- 与既有 `GET /push-jobs/{jobId}` 共存（路径不含 `{jobId}` 时命中列表）。
- 异常映射沿用：`IllegalArgumentException|IllegalStateException → R.fail(400, msg)`；其他 → `R.fail(500, "查询 BYD 推送历史失败: ...")`。
- 不新增写接口，不改变 `createJob/state/getJob`。

### 3.3 列表推送状态（后端无改动）

`GET /api/projects` 已返回完整 `ArticleProjectEntity`，包含：
`bydDynastyPublishedAt`、`bydDynastyLastError`、`bydDynastyLastDraftCount`。

前端派生规则：

```text
bydDynastyLastError 非空        → 推送失败 / danger / tooltip=错误摘要
否则 bydDynastyPublishedAt 非空 → 已推送 / success / tooltip=最近成功时间
否则                            → 未推送 / info / tooltip=尚未推送
```

- 不修改 `status` 列、不写库、不改状态机。
- `gzh` 继续使用 `statusLabel/statusTagType`。

## 4. 前端设计

### 4.1 API

`frontend/src/api/index.js`：

```js
export const bydApi = {
  ...,
  listJobs: (projectId, params = {}) =>
    http.get(`/projects/${projectId}/byd-dynasty/push-jobs`, {
      params,
      skipGlobalErrorToast: true
    })
}
```

### 4.2 推送页历史

`frontend/src/components/publish/BydDynastyPanel.vue`：

新增状态：

```js
const historyRows = ref([])
const historyTotal = ref(0)
const historyPage = ref(1)
const historySize = 10
const historyLoading = ref(false)
const historyError = ref('')
```

新增方法：

```js
async function loadHistory(page = historyPage.value, { notify = false } = {}) {
  historyLoading.value = true
  historyError.value = ''
  try {
    const res = await bydApi.listJobs(props.projectId, { page, size: historySize })
    if (res.code !== 0) throw new Error(res.msg || '查询推送历史失败')
    historyRows.value = res.data?.rows || []
    historyTotal.value = res.data?.total || 0
    historyPage.value = res.data?.page || page
  } catch (error) {
    historyError.value = error.response?.data?.msg || error.message || '查询推送历史失败'
    if (notify) ElMessage.error(historyError.value)
  } finally {
    historyLoading.value = false
  }
}
```

刷新时机：

- `onMounted`：`loadState(true)` + `loadHistory(1)` + `startPolling()`。
- `createJob` 成功后：`await loadHistory(1)`。
- 轮询任务进入 `SUCCESS`/`FAILED` 时：`stopPolling()` 后 `loadHistory()`。
- `reload()`：同时刷新状态与历史（保留 `loadState(true)` 语义）。

模板（放在「最近任务」之后）：

```vue
<div class="history">
  <div class="history-head">
    <span class="panel-title">推送历史</span>
    <span class="panel-hint">每次推送都会新增记录，草稿箱会被覆盖</span>
  </div>
  <el-alert v-if="historyError" type="error" :closable="false" show-icon
            title="推送历史加载失败" :description="historyError" />
  <el-table v-else v-loading="historyLoading" :data="historyRows" size="small" class="history-table">
    <el-table-column label="时间" width="150">
      <template #default="{ row }">{{ shortTime(row.createdAt) }}</template>
    </el-table-column>
    <el-table-column label="状态" width="90">
      <template #default="{ row }">
        <el-tag size="small" effect="plain" :type="historyTagType(row.status)">
          {{ statusLabel(row.status) }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column label="草稿数" width="80">
      <template #default="{ row }">{{ row.result?.draftCount ?? '-' }}</template>
    </el-table-column>
    <el-table-column label="结果 / 错误" min-width="180">
      <template #default="{ row }">
        <span :class="{ 'history-error': row.status === 'FAILED' }">
          {{ row.errorMessage || (row.status === 'SUCCESS' ? '已写入草稿箱' : '-') }}
        </span>
      </template>
    </el-table-column>
    <el-table-column label="任务 ID" width="110">
      <template #default="{ row }"><code>{{ (row.jobId || '').slice(0, 8) }}</code></template>
    </el-table-column>
  </el-table>
  <el-empty v-if="!historyLoading && !historyRows.length && !historyError"
            description="暂无推送记录" :image-size="60" />
  <el-pagination v-if="historyTotal > historySize" small background
                 layout="prev, pager, next, total"
                 :total="historyTotal" :page-size="historySize"
                 :current-page="historyPage"
                 @current-change="(p) => loadHistory(p, { notify: true })" />
</div>
```

- `historyTagType(status)`：SUCCESS→success、FAILED→danger、RUNNING→warning、PENDING→info、其他→info。
- 不展示 payload、媒体清单、本机路径。
- 现有「最近任务」块与成功时间/失败原因保留。

### 4.3 项目列表推送状态

`frontend/src/views/ProjectList.vue`：

```js
const bydPushState = (row) => {
  if (!isBydProject(row)) return null
  const err = (row.bydDynastyLastError || '').trim()
  if (err) return { label: '推送失败', tagType: 'danger', tip: err }
  if (row.bydDynastyPublishedAt) {
    return { label: '已推送', tagType: 'success', tip: `最近成功：${fmtTime(row.bydDynastyPublishedAt)}` }
  }
  return { label: '未推送', tagType: 'info', tip: '尚未推送到小程序草稿箱' }
}
```

模板状态列：

```vue
<template #default="{ row }">
  <el-tooltip v-if="isBydProject(row)" :content="bydPushState(row).tip" placement="top">
    <el-tag :type="bydPushState(row).tagType" effect="light" round>
      {{ bydPushState(row).label }}
    </el-tag>
  </el-tooltip>
  <el-tag v-else :type="statusTagType(row.status)" effect="light" round>
    {{ statusLabel(row.status) }}
  </el-tag>
</template>
```

- 底层状态与筛选不动；仅 BYD 行替换展示。
- tooltip 内容为中文；失败时截断过长错误（可在 `bydPushState` 中截断 120 字）。

## 5. 数据流

```text
推送成功/失败
   → sparkora_byd_dynasty_push_job（历史，多次）
   → sparkora_article_project.byd_dynasty_published_at / last_error
        ├─ 项目列表：派生 未推送/已推送/推送失败
        └─ 推送页：GET push-jobs 分页历史
```

## 6. 错误与边界

| 场景 | 行为 |
|---|---|
| `gzh` 项目调历史接口 | 中文 400 |
| 项目不存在 | 中文 400「项目不存在」 |
| `page<1` / `size<1` / `size>50` | 回退安全值，不报错 |
| 历史为空 | `rows=[]`，前端「暂无推送记录」 |
| 历史接口失败 | 面板内中文错误，推送功能不受影响 |
| 旧任务 `result_json` 为空/解析失败 | `result=null`，列表显示 `-` |
| 项目从未推送 | 列表「未推送」 |
| 最近一次失败但历史有成功 | 列表「推送失败」（`last_error` 优先） |
| 多次推送 | 历史多条，id 倒序 |

## 7. 测试策略

后端：

- `BydDynastyPushServiceTest`：
  - `listJobs` 正常分页：mock `jobMapper.selectPage` 返回 1 条，断言 `PageResult` 的 total/page/size 与摘要字段；
  - 断言摘要不含 `payload`；
  - `gzh` 项目 → 中文异常；
  - 页码/每页大小越界回退（例如 page=0、size=999 → 1/50）。
- 全量 `mvn test`。
- 控制器端点存在性/权限可用反射或轻量 MockMvc（可选）。

前端：

- `npm run build`。
- 手工：推送成功 → 列表「已推送」+ tooltip 时间；制造失败 → 「推送失败」；推送页历史出现多条、可翻页。

## 8. 风险与回滚

| 风险 | 缓解 |
|---|---|
| 历史接口返回 payload 导致响应过大 | `historyMap` 显式不含 payload |
| 状态显示与底层 status 不一致造成误解 | tooltip 明确「草稿箱」语义；不写状态机 |
| 分页参数异常 | 服务端 clamp |
| 影响 gzh | 仅 BYD 分支新增接口/DTO/前端派生；gzh 用例回归 |

回滚：删除历史接口与前端历史块，还原 ProjectList 状态列；无数据库迁移。
