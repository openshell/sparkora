# 技术设计：小程序标题统一限制 5-25 字

> 前置：本文件是实现设计，不代表实施授权；`task.py start` 后才进入编码。

## 1. 设计原则

1. **单一规则源**：5/25 常量与「trim + Unicode code point 计数」在后端工具类、前端 util 各一处，其余调用方只引用。
2. **三层兜底**：创建接口、保存标题接口、推送 payload 组装各自校验；前端只做即时提示，不替代后端。
3. **渠道隔离**：只对 `byd_miniapp` 生效；`gzh` 的空串清除与 200 字上限逐字不变。
4. **不迁移存量**：超范围标题仍可打开/编辑正文，只阻断保存标题与推送。

## 2. 工作区约束（重要）

当前工作区存在其他任务未提交改动：`frontend/src/views/ProjectEdit.vue`、`frontend/src/views/project/StepBrief.vue`、`docs/spec/imitation.md`、`.trellis/tasks/10-31-fix-imitation-create/`。

- 只做最小增量，不回滚/重写仿写相关逻辑。
- 提交只 stage 本任务文件/片段，禁止 `git add -A`。

## 3. 后端设计

### 3.1 共享规则工具

新增 `src/main/java/com/sparkora/service/BydDynastyTitleRules.java`：

```java
public final class BydDynastyTitleRules {
    public static final int MIN = 5;
    public static final int MAX = 25;
    private BydDynastyTitleRules() {}

    /** trim 后 Unicode code point 计数；空串按 0 计。 */
    public static int count(String value) {
        String s = value == null ? "" : value.strip();
        return s.codePointCount(0, s.length());
    }

    /** 返回中文错误；合法返回 null。label 用于「项目名」/「标题」。 */
    public static String errorOf(String value, String label) {
        int n = count(value);
        return (n < MIN || n > MAX) ? label + "需为 " + MIN + "-" + MAX + " 字" : null;
    }

    /** 非法抛 IllegalArgumentException(中文)；合法返回 strip 后的值。 */
    public static String requireValid(String value, String label) {
        String err = errorOf(value, label);
        if (err != null) throw new IllegalArgumentException(err);
        return value == null ? "" : value.strip();
    }
}
```

- `strip()` 处理全角空格等 Unicode 空白；`codePointCount` 让 emoji 计 1，与前端 `Array.from` 对齐。
- 不依赖 Spring，便于纯单测。

### 3.2 创建接口

`ArticleProjectController#create`（现有 `projectName = req.getTopic().strip()` 之后）：

```java
if (byd) {
    String err = BydDynastyTitleRules.errorOf(projectName, "项目名");
    if (err != null) return R.fail(400, err);
}
```

- 保留原「项目名不能为空 / 主题不能为空」校验；5-25 校验在其后，仅 byd。
- 合法项目名继续写入 `topic` 与初始版本 `title`。

### 3.3 保存标题

`VersionService#updateTitle`：

```java
public void updateTitle(Long projectId, Long versionId, String title) {
    ArticleProjectEntity project = projectMapper.selectById(projectId);
    boolean byd = project != null
            && "byd_miniapp".equals(project.getChannel());

    String nextTitle;
    if (byd) {
        nextTitle = BydDynastyTitleRules.requireValid(title, "标题");
    } else {
        if (title != null && title.length() > 200)
            throw new IllegalArgumentException("标题不能超过 200 字");
        nextTitle = title == null || title.isBlank() ? null : title;
    }

    ArticleVersionEntity v = versionMapper.selectById(versionId);
    if (v == null || !v.getProjectId().equals(projectId))
        throw new IllegalArgumentException("版本不存在或不属于该项目");
    v.setTitle(nextTitle);
    versionMapper.updateById(v);
}
```

- `gzh` 分支与现状逐字等价（含 `null` 清除）。
- 项目不存在时按 gzh 分支处理，最终仍由版本归属校验返回「版本不存在或不属于该项目」，与现状一致。

### 3.4 推送最终标题

`BydDynastyPushService#buildPayload`：

```java
String cleanTitle = BydDynastyPlainTextRenderer.renderInline(title);
cleanTitle = BydDynastyTitleRules.requireValid(cleanTitle, "标题");
payload.put("title", cleanTitle);
```

- 移除 `cleanTitle.isBlank() ? "无标题" : cleanTitle` 兜底。
- 校验对**清洗后**标题生效，确保 Agent 实际写入的文本符合小程序限制。
- 抛出的 `IllegalArgumentException` 由 `createJob` 既有控制器映射为中文 400。

## 4. 前端设计

### 4.1 共享 util

新增 `frontend/src/utils/bydTitle.js`：

```js
export const BYD_TITLE_MIN = 5
export const BYD_TITLE_MAX = 25

export function countBydTitleChars(value) {
  return Array.from(String(value ?? '').trim()).length
}

export function bydTitleError(value, label = '标题') {
  const n = countBydTitleChars(value)
  return n < BYD_TITLE_MIN || n > BYD_TITLE_MAX
    ? `${label}需为 ${BYD_TITLE_MIN}-${BYD_TITLE_MAX} 字`
    : ''
}
```

### 4.2 创建页

`ProjectEdit.vue`：

- byd 项目名输入：`:maxlength="isByd ? 25 : 200"`，保留 `show-word-limit`。
- `rules.topic` 改为自定义 validator：
  - byd：`bydTitleError(value, '项目名')` → `cb(new Error(err))`；
  - gzh：保持「请输入主题 / 请输入任务名」必填逻辑，不启用 5-25。
- 不改变提交字段（仍 `topic`）。

### 4.3 编辑步

`BydEditorStep.vue`：

- 标题输入 `maxlength="25"`，`show-word-limit`；下方提示「标题需为 5-25 字」。
- `const titleError = computed(() => bydTitleError(title.value, '标题'))`。
- `saveAll` 开头：`if (titleError.value) { ElMessage.error(titleError.value); return false }`（避免先保存正文再失败）。
- `persistTitle` 开头同样校验（单独调用场景兜底）。
- `goPush` 开头校验标题，不合法直接提示并停留。
- 预览保持原样（只读展示后端清洗结果）。

### 4.4 推送步

`BydPushStep.vue`：

- `const titleError = computed(() => bydTitleError(title.value, '标题'))`。
- 新增 `el-alert`：标题不合法时提示并说明「请回到编辑步将标题改为 5-25 字后再推送」。
- `BydDynastyPanel` 新增 props：
  - `titleReady: Boolean`（默认 `true`，向后兼容）
  - `titleBlockReason: String`
- Panel 内新增标题警示条；`canCreate` 增加 `titleReady` 条件。

## 5. 数据流与边界

```text
创建：项目名 → strip → 5-25 → project.topic + version.title
编辑：标题 → strip → 5-25 → version.title
推送：version.title → renderInline(清洗) → 5-25 → payload.title → Agent
```

| 场景 | 行为 |
|---|---|
| byd 项目名 4 字 / 26 字 | 400「项目名需为 5-25 字」，无插入 |
| byd 项目名 5 / 25 字（含 5 个 emoji） | 通过 |
| gzh 项目名任意（非空，≤200） | 保持原行为 |
| byd 标题 4 字保存 | 400「标题需为 5-25 字」，版本不变 |
| gzh 标题空串保存 | 清除标题（现状） |
| 推送清洗后标题 3 字（如「无标题」） | 400「标题需为 5-25 字」，不建任务 |
| 推送清洗后 5 个 emoji | 通过（code point 5） |
| 存量超范围标题 | 可打开；保存/推送前需修正 |

## 6. 测试策略

后端：

- 新增 `BydDynastyTitleRulesTest`：4/5/25/26 边界、5 个 emoji、全角空格 strip。
- 更新 `ArticleProjectControllerCreateTest`：
  - byd `"  新车  "`（2 字）现在应 400；
  - 改用 5 字项目名断言 topic/title；
  - 新增 4/5/25/26 字与 emoji 边界用例。
- 新增 `VersionServiceUpdateTitleTest`（Mockito）：
  - byd 4 字 → `IllegalArgumentException("标题需为 5-25 字")`，不调用 `updateById`；
  - byd 5 字 → 保存 strip 后标题；
  - gzh 空串 → 写 null；gzh 26 字 → 通过（≤200）。
- 更新 `BydDynastyPushServiceTest`：
  - 原 4 字标题 fixtures 改为 ≥5 字；
  - 新增清洗后 <5 / >25 抛中文异常且不写 job。
- 全量 `mvn test`。

前端：

- `npm run build`。
- 手工验证：创建页 4 字拦截、编辑步 4 字保存拦截、推送页标题警示与按钮禁用、5 个 emoji 合法。

## 7. 风险与回滚

| 风险 | 缓解 |
|---|---|
| 旧前端/旧客户端绕过前端校验 | 后端三层校验兜底 |
| AI 生成标题超范围 | 不截断；编辑/推送提示用户修改 |
| 影响 gzh 标题 | 后端按 channel 分支；gzh 用例回归 |
| 与在途仿写任务冲突 | 最小增量 + 只 stage 本任务文件 |

回滚：删除 `BydDynastyTitleRules` 与前端 util，还原 create/updateTitle/buildPayload 三处校验及 UI 提示；无数据库迁移。
