# 技术设计:车型目录覆盖率闭环

## 1. 背景与边界

官网目录 `GET https://cms-api.byd.com/car/byd/cn/goodsListForSearch` 返回 48 款(王朝 28 / 海洋 20),
库内 57 行。差集存在时系统无任何提示;定时增量依赖运行时开关且默认关闭。

设计原则:**只读统计 + 复用既有任务体系**。不新增同步写接口,不恢复全量同步,不改状态机。

## 2. 后端

### 2.1 DTO

新增 `com.sparkora.car.dto.CatalogCoverageDto`(record 或 Lombok @Data,与 `CarModelDetailDto` 同风格):

```java
public record CatalogCoverageDto(
    int catalogCount,      // 官网目录条数
    int modelCount,        // 库内车型行数(未逻辑删除)
    int missingCount,      // 目录 - 库内
    List<MissingItem> missing
) {
    public record MissingItem(String goodsId, String name, String salesNetworkName,
                              String price, String img) {}
}
```

字段从目录原始 `Map` 取:`id` → goodsId(字符串化)、`name`、`salesNetworkName`、`price`、`img`。
缺字段填空/null,不抛错(目录本身字段可能为空)。

### 2.2 Service

`CarModelService.coverage()`:

1. `client.goodsList()` 取目录(失败由 `BydCmsClient` 抛 `SourceUnavailableException`,**不捕获**);
2. `modelMapper.selectObjs(new QueryWrapper<CarModelEntity>().select("goods_id"))` 或 `selectList(select("goods_id"))`
   取库内 goodsId 集合(忽略 null/blank;逻辑删除由 MP 全局条件处理);
3. 差集:遍历目录,`goodsId` 不在库内集合 → 收进 `missing`,保持目录顺序;
4. 返回 DTO。**零写库**,不触图片/清洗/向量。

复用点:`catalog()` 已有 `json.convertValue` 逻辑,但本接口需要类型化字段 → 直接读 `JsonNode`
(`path("id").asText(null)` 等),避免重复整体反序列化。目录只拉一次。

### 2.3 Controller

```java
@GetMapping("/catalog/coverage")
@PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
public R<CatalogCoverageDto> coverage() {
    try { return R.ok(service.coverage()); }
    catch (Exception e) { return R.fail(500, CarSourceException.classify(e)); }
}
```

与 `catalog()` 同口径,异常不吞。

### 2.4 调度器自检

`CarSyncScheduler`:

- 新增字段 `private volatile LocalDate lastAuditDate;`
- `executeIncrementalOnce()` 中:目录已由 `modelService.catalog()` 拉取 → 改成一次拉取后
  **先算差集再建任务**,避免二次调用官网:
  - 方案:调用 `modelService.coverage()`(内部已拉目录),再用返回的 missing 组装 goodsIds?
    但 INCREMENTAL 任务必须覆盖**全量目录**(已入库车型也要做增量比对),不能只传 missing。
  - 因此:`coverage()` 与 `catalog()` 各自拉一次会翻倍调用。改为在 Scheduler 内:
    `List<Map<String,Object>> catalog = modelService.catalog();`
    `Set<String> known = modelService.goodsIdSet();`(新增包级/公开只读方法)
    差集在调度器内计算并打日志;goodsIds 仍取全量目录。
- 关闭态审计:`tick()` 在 `carSyncEnabled=false` 分支,若 `lastAuditDate != today` 则
  `auditCoverageQuietly()`:拉目录 + 库内集合,`missing>0` 记 WARN(数量 + 前 20 名称),
  `lastAuditDate = today`;异常仅 WARN。同日不重复。
- 日志样例:
  `车型目录覆盖:官网 48 款,库内 57 款,未入库 2 款[165 第三代秦PLUS DM-i, 10060 第二代海鸥]`
  名称列表截断 20 个,超出追加 `等 N 款`。

### 2.5 上限与批处理

未入库数 > `MAX_BATCH` 时,前端分批提示;后端不变(现有 400 文案已覆盖)。

## 3. 前端

### 3.1 API

`frontend/src/api/index.js` `carApi` 增:

```js
coverage: () => http.get('/car/catalog/coverage', { timeout: 30000 })
```

### 3.2 知识中心徽标(`CarKnowledgePanel.vue`)

- `const coverage = ref(null)`;`load()` 成功后 `carApi.coverage()`(独立 try/catch,失败置 null)。
- 工具栏(「同步车型」按钮旁)增 `el-tag`/`el-button`:
  `官网未入库 {{ coverage.missingCount }} 款`,仅 `missingCount > 0` 渲染,点击 `drawerVisible = true`。
- 任务完成 `onJobCreated`/`load` 后刷新 coverage(复用现有 load 调用链)。
- 不阻塞首屏:与 `carApi.list()` 并行即可,失败静默。

### 3.3 同步抽屉(`CarCatalogDrawer.vue`)

- 本地计算 `missing = catalog.filter(c => !syncedIds.has(String(c.id)))`(已有 `syncedIds` prop,无需接口)。
- footer 增「同步全部未入库 (N)」按钮:
  - `disabled`:`busy || creating || !missing.length`;
  - 点击:确认框 → `carApi.createJob(missingIds)` → 复用 `finish(jobId, 'SELECTED')`;
  - `missing.length > 100` → `ElMessage.warning('未入库 N 款,超过单次上限 100,请分批同步')` 并只取前 100?**不静默**:提示后仍取前 100 并在成功后提示剩余。简化:直接提示并中止,由用户筛选分批(避免隐式部分执行)。
- 打开抽屉时把 `CarCatalogGrid` 的 `statusFilter` 预置为 `'not'`:给 Grid 增加可选 prop `initialStatus`(默认 `'all'`),抽屉传 `'not'`;不改 Grid 其它行为。

### 3.4 同步页(`CarSync.vue`)

- 同步栏增按钮「同步全部未入库 (N)」,逻辑同抽屉(本地差集);`loading` 期间禁用。

## 4. 同步频率可读化(设置页)

### 4.1 决策:只改前端,不改 schema

`sparkora_setting.car_sync_cron` 仍是唯一权威存储,调度器/`SettingService`/DTO 零改动。
前端在「结构化计划」与「Quartz cron」之间做双向转换,转换函数独立成纯函数模块
`frontend/src/utils/carSyncSchedule.js`,便于后续单测与复用。

### 4.2 数据结构与转换

```js
// plan 三选一:freq: 'daily' | 'weekly' | 'hourly'
// time: 'HH:mm'(hourly 忽略);weekday: 0-6(0=周一, weekly 使用)
planToCron({ freq, time, weekday }) =>
  freq === 'hourly' ? '0 0 * * * ?'
  : freq === 'daily'  ? `0 ${m} ${h} * * ?`
  :                     `0 ${m} ${h} ? * ${MON..SUN}`
```

反解 `cronToPlan(cron)`:
- `^0 0 \* \* \* \?$` → `{freq:'hourly'}`
- `^0 (\d{1,2}) (\d{1,2}) \* \* \?$` → `{freq:'daily', time}`
- `^0 (\d{1,2}) (\d{1,2}) \? \* (MON|TUE|WED|THU|FRI|SAT|SUN)$` → `{freq:'weekly', time, weekday}`
- 其它 → `{freq:'daily', time:'03:00', unparsed:true}`(不展示 raw cron)

时间控件用 Element Plus `el-time-select`(15 分钟步长,`start:00:00 end:23:45 step:00:15`)
或 `el-time-picker`(format HH:mm,禁用秒)。优先 `el-time-select`(纯下拉,零输入歧义)。

### 4.3 UI 变更(`SettingsView.vue`)

- 「同步频率(Quartz cron)」行替换为「执行计划」:
  - `el-radio-group` / `el-select`:每天 / 每周 / 每小时;
  - 每天/每周:时间下拉;
  - 每周:星期下拉(周一…周日);
  - 右侧 `el-tag` 可读预览:「每天 03:00 执行」/「每周一 03:00 执行」/「每小时整点执行」;
  - 反解失败时 `el-alert`(type=warning,closable=false):「原为自定义计划,保存后按所选计划执行」。
- `form.carSyncCron` 保留为内部派生值(保存时 `planToCron` 生成),不再绑定输入框。
- 保存前校验:开关开启 → 计划必填;生成结果再由后端 `CronExpression.parse` 兜底。
- 文案去掉「Quartz cron」「0 0 3 * * ? = 每天 03:00」等解释。

### 4.4 兼容

- 数据库存量 `0 0 3 * * ?` 正常反解,无迁移。
- 非常见表达式保存后会被覆盖为用户所选计划;仅提示,不静默。
- 无时区变更:沿用「北京时间」语义(cron 由服务端按 JVM 时区解释,现状不变)。

## 5. 测试

后端:
- `CarCatalogCoverageTest`(Mockito):目录 3 款/库内 1 款 → missing 2、顺序保持;库内多余不影响;
  目录异常 → `SourceUnavailableException` 透传;库内 goods_id 为 null/空跳过。
- `CarSyncSchedulerTickTest` 扩展:关闭态当日首 tick 触发一次审计 WARN,同日第二次 tick 不重复;
  开启态执行前日志包含缺失数量(可用 ListAppender 断言或宽松断言,若项目无 log 断言基础设施则只测
  `coverage()` 与审计去重状态字段)。

前端:
- 转换纯函数 `frontend/src/utils/carSyncSchedule.js` 无现成单测基建(项目未引入 vitest):实施时用
  `node --input-type=module` 直接 import 该纯函数,跑一组 plan↔cron 往返断言并记录输出;
  再以 `npm run build` + 手工验收清单为准(不新增测试基建)。

## 6. 兼容与回滚

- 新接口纯新增,旧接口零改动;前端失败降级(徽标隐藏、按钮隐藏)不阻断。
- 调度器仅在现有 tick 内加只读调用与日志;异常被吞(与现有 tick 风格一致),不影响任务创建。
- 回滚:删除新接口/前端入口即可,无数据迁移、无 schema 变更。

## 7. 风险

| 风险 | 处理 |
|---|---|
| 覆盖统计调用官网增加限速压力 | 只在手动打开页面/每日首 tick 调用;`BydCmsClient` 已有 200ms 节流 |
| 目录 `id` 类型不一致(字符串/数字) | 统一 `String.valueOf` 后比较 |
| 徽标数字与实际任务不一致(拉取时刻差) | 文案用「官网未入库」,点击后抽屉实时重拉目录 |
| 关闭态审计日志刷屏 | `lastAuditDate` 每日一次 |
