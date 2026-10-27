# 车型目录差集覆盖:未入库提示 + 一键补缺 + 定时自检

## Goal

官网目录(`goodsListForSearch`)已上架、库内没有的车型不会自动入库,且系统不提示,导致静默遗漏。
实测:目录 48 款含 `165 第三代秦PLUS DM-i` / `10060 第二代海鸥`,库内长期缺失;原因是全量同步入口已移除
(`CarModelController.syncAll` 返回 400)、唯一兜底 `CarSyncScheduler` 的定时增量受
`sparkora_setting.car_sync_enabled`(默认 `FALSE`,当前实例为 false)关闭,且知识中心不展示差集。

本任务建立「目录覆盖率」闭环:**可见(差集提示)→ 可补(一键同步未入库)→ 可发现(定时任务差集自检 + 日志告警)**。

## Requirements

### R1 后端覆盖统计接口
- 新增 `GET /api/car/catalog/coverage`(`ADMIN/EDITOR/VIEWER` 可读,`R<...>` 包装)。
- 返回:目录总数、库内车型数、未入库数、未入库明细(至少 `goodsId/name/salesNetworkName/price/img`)。
- 以 `goodsId` 为差集键;目录 `id` 字段即 `goodsId`(字符串)。
- 目录接口失败时按现有口径 `CarSourceException.classify` 转 500,**不返回空差集冒充成功**。

### R2 一键补缺
- 同步抽屉(`CarCatalogDrawer`)与车型同步页(`CarSync.vue`)提供「同步全部未入库」入口。
- 未入库清单 = 官网目录 − 库内 `goodsId` 集合;复用现有 `POST /api/car/sync/jobs`(SELECTED 任务),不新增写接口。
- 未入库数 > 单次上限(`CarSyncJobService.MAX_BATCH=100`)时不静默截断:提示分批。
- 任务运行中(`jobBusy`)禁用入口;冲突/无权限沿用现有 409/403 文案。

### R3 可见性
- 知识中心车型面板工具栏展示「官网未入库 N 款」徽标(仅 `N>0` 时出现,点击打开同步抽屉)。
- 覆盖统计接口失败时徽标静默隐藏,不阻断车型列表。
- 抽屉内默认高亮/筛选未入库车型,降低漏选概率。

### R4 定时自检
- `CarSyncScheduler` 每次到点执行前比对「目录 vs 库内」,`missing>0` 时记 INFO(数量 + 前 20 个名称),任务明细仍按现有 INCREMENTAL 语义执行。
- 定时同步开关为关闭(`car_sync_enabled=false`)时,每个自然日首次 tick 记一条 WARN:官网目录 N 款、库内 M 款、缺 K 款(前 20 个),避免「开关关着 + 无人看页面」的静默遗漏。
- 自检失败(目录不可用)只记 WARN,不抛错、不影响 tick。

### R5 同步频率改为可读设置(不暴露 cron)
- 设置页「车型库同步 → 同步频率」不再展示/要求用户填写 Quartz cron。
- 改为结构化选择:**频率**(每天 / 每周 / 每小时)+ **时间**(时:分,每小时模式隐藏)+ 每周模式下的**星期**。
- 保存时由前端生成 Quartz cron 写入现有 `carSyncCron` 字段(后端契约与调度器零改动)。
- 回显时把常见 cron 反解为结构化控件:
  - `0 m h * * ?` → 每天 h:m
  - `0 m h ? * MON..SUN` → 每周 h:m
  - `0 0 * * * ?` → 每小时
  - 其它形态(历史自定义表达式)→ 回显为「每天 03:00」并在旁边提示「原为自定义计划,保存后按所选计划执行」,不再展示原始 cron。
- 保存前给出可读预览(如「每天 03:00 执行」);开关开启且时间缺省时校验拦截。
- 后端 `CronExpression.parse` 校验与 400 文案保留(非法值仍可被接口层拒绝)。

## Constraints

- 不恢复全量同步同步接口;补缺仍走异步任务体系(`start*/@Async` 范式),不引入阻塞长请求。
- 差集统计只读,不写业务表、不触清洗/向量/图片域。
- 前端仅 Element Plus + 现有组件,不新增 UI 框架;PC-only 桌面工作台。
- 目录接口每次调用有限速(200ms),覆盖统计一次 tick 只调用一次 `catalog()`。
- 后端代码/注释/commit 用中文,commit 风格 `feat(knowledge-car): ...`。

## Acceptance Criteria

- [ ] `GET /api/car/catalog/coverage` 返回 `catalogCount/modelCount/missingCount/missing[]`,`missing[]` 仅含官网有、库内无的 `goodsId`;目录含 48 款、库内已全量时 `missingCount=0`。
- [ ] 目录接口异常时返回 500 + 分类中文文案,不返回 `missingCount=0`。
- [ ] 知识中心在存在未入库车型时显示「官网未入库 N 款」;点击打开同步抽屉;接口失败时徽标不显示且车型列表正常。
- [ ] 抽屉「同步全部未入库」创建 SELECTED 任务,任务完成后 `goodsId` 全部入库;`missingCount` 归零。
- [ ] `CarSyncJobService.MAX_BATCH` 超限时前端明确提示分批,不静默丢车型。
- [ ] 定时 tick:`car_sync_enabled=true` 且目录有新品 → 创建 INCREMENTAL 任务并记 INFO;`false` → 当日首 tick 记 WARN(含缺失数与前 20 名称),同日不重复刷屏。
- [ ] 后端单测覆盖差集计算(目录新增/库内多余/两边一致/目录异常)与 WARN 每日一次;`mvn -q -DskipTests compile` 通过。
- [ ] 设置页同步频率以「每天/每周/每小时 + 时间(+星期)」呈现,页面上不出现 cron 表达式输入框;
      保存后 `sparkora_setting.car_sync_cron` 为对应 Quartz 表达式(如每天 03:00 → `0 0 3 * * ?`)。
- [ ] 已有 `0 0 3 * * ?` 等常见表达式回显为对应结构化控件;非常见表达式不展示原始 cron,提示将按所选计划覆盖。
- [ ] 前端 `npm run build` 通过;现有车型同步/任务轮询流程无回归。

## Notes

- 复现证据:job 13(`goodsId=165`)SUCCESS、job 14(`goodsId=10060`)PARTIAL(仅图片失败 1 张),说明补同步链路本身可用,缺的是发现与提示。
- 差集键不区分 `salesNetworkName`,同名跨网络由 `goodsId` 唯一区分。
