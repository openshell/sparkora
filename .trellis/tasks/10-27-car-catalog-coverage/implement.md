# 实施计划:车型目录覆盖率闭环

## 前置

- 读取 `.trellis/spec/backend/index.md`、`.trellis/spec/frontend/index.md` 相关条目(状态机/任务体系/前端组件约定)。
- 基线验证:`mvn -q -DskipTests compile`、`cd frontend && npm run build`。

## 步骤

### B1 后端 DTO + Service(只读)
1. 新建 `src/main/java/com/sparkora/car/dto/CatalogCoverageDto.java`(record + MissingItem)。
2. `CarModelService`:
   - `public CatalogCoverageDto coverage()`:一次 `client.goodsList()`,读 `id/name/salesNetworkName/price/img`,
     与 `modelMapper.selectList(select("goods_id"))` 差集。
   - `public Set<String> knownGoodsIds()`(供调度器复用,避免二次拉目录)。
3. 验证:`mvn -q -DskipTests compile`。

### B2 后端接口
4. `CarModelController` 增 `GET /catalog/coverage`(`R<CatalogCoverageDto>`,`hasAnyRole('ADMIN','EDITOR','VIEWER')`,
   异常 `CarSourceException.classify` → 500)。
5. 验证:登录后 `curl /api/car/catalog/coverage`,确认 `catalogCount=48`、`missing` 字段齐全;
   用已入库的 165/10060 确认不再出现在 missing。

### B3 调度器自检
6. `CarSyncScheduler`:
   - 字段 `volatile LocalDate lastAuditDate`。
   - `executeIncrementalOnce()`:目录只拉一次;用 `knownGoodsIds()` 算差集,`missing>0` 记 INFO
     (数量 + 前 20 名称 + `等 N 款`)。
   - `tick()` 关闭分支:当日首 tick 调 `auditCoverageQuietly()` 记 WARN,同日不重复;异常仅 WARN。
7. 验证:`CarSyncSchedulerTickTest` 扩展(关闭态审计每日一次;开启态日志/差集);`mvn test -Dtest=CarSyncSchedulerTickTest`。

### B4 后端单测
8. 新增 `src/test/java/com/sparkora/car/service/CarCatalogCoverageTest.java`:
   目录新增/库内多余/完全一致/目录异常/`goods_id` 空值 5 个用例(复用 `CarModelServiceSafetyTest` 的 mock 手法)。
9. 验证:`mvn test -Dtest='CarCatalogCoverageTest,CarSyncSchedulerTickTest'`。

### F1 前端 API + 徽标
10. `frontend/src/api/index.js` `carApi.coverage`。
11. `CarKnowledgePanel.vue`:
    - `coverage` 状态;`load()` 内并行拉取,失败静默;
    - 工具栏徽标「官网未入库 N 款」(`N>0` 才显示),点击开抽屉;
    - 任务完成/刷新后同步刷新 coverage。
12. 验证:`npm run build`。

### F2 抽屉与同步页补缺入口
13. `CarCatalogDrawer.vue`:
    - 本地算 `missing`(catalog − syncedIds);
    - footer「同步全部未入库 (N)」:确认框 → `createJob(missingIds)` → `finish`;
    - `>100` 时提示分批并中止;
    - 传 `initial-status="not"` 给 `CarCatalogGrid`。
14. `CarCatalogGrid.vue`:新增可选 prop `initialStatus`(默认 `'all'`),用于 `statusFilter` 初值。
15. `CarSync.vue`:同步栏加同款按钮(本地差集,复用 `onSync` 的并发守护)。
16. 验证:`npm run build`。

### F3 同步频率可读化(设置页)
17. 新建 `frontend/src/utils/carSyncSchedule.js`:
    - `planToCron({freq,time,weekday})`;`cronToPlan(cron)` 返回 `{freq,time,weekday,unparsed}`;
    - `describePlan(plan)` → 「每天 03:00 执行」/「每周一 03:00 执行」/「每小时整点执行」;
    - 纯函数、无 Vue 依赖。
18. 用 `node --input-type=module` 跑往返断言(daily/weekly/hourly + 非法 cron 回退),记录输出。
19. `SettingsView.vue`:
    - 「同步频率(Quartz cron)」行改为「执行计划」:频率下拉 + 时间下拉(`el-time-select` 15 分钟步长)
      + 每周模式星期下拉 + 可读预览 `el-tag`;
    - 反解失败显示 `el-alert`:「原为自定义计划,保存后按所选计划执行」;
    - `form.carSyncCron` 改为派生值,保存时 `planToCron` 生成;移除 cron 输入框与相关文案;
    - 开关开启时计划完整才允许保存。
20. 验证:`npm run build`;手工打开设置页确认无 cron 字样、保存后接口 payload 的 `carSyncCron` 正确。

### Q1 质量检查
21. `mvn -q -DskipTests compile` && `mvn test`(重点 `car` 包);
22. `cd frontend && npm run build`;
23. 手工验收(需运行环境):
    - 知识中心徽标数字 = 抽屉未入库数;
    - 点「同步全部未入库」→ 任务 RUNNING → 完成后徽标消失、`/car/models` 含新车型;
    - 停掉官网不可达场景(或 mock)时徽标隐藏、列表正常;
    - 设置页:改为「每天 04:30」保存 → `GET /api/settings` 的 `carSyncCron` = `0 30 4 * * ?`;
      再刷新页面,回显为「每天 04:30」。

## 回滚点

- 每个代码块(B1/B2/B3/F1/F2)独立可回滚;无 schema 迁移,无数据回填。

## 文档同步

- `docs/spec/knowledge/qa.md` 或车型域对应规格(若存在车型同步章节)补「目录覆盖率接口 + 差集补缺 + 定时自检」契约;
  若规格无对应章节,在 `docs/spec/knowledge/` 新增小节并在 `docs/README.md` 模块索引挂一行。
