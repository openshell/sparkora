package com.sparkora.car.service;

import com.sparkora.domain.entity.SettingEntity;
import com.sparkora.service.SettingService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 车型定时同步调度器(10-15-car-image-backfill R3:运行时设置驱动,替代 .env 直读)。
 *
 * 改造说明:原实现 @Scheduled(cron = "${sparkora.car.sync-cron:...}") 直读 CarProperties,
 * 开关/频率改配置需重启;现改为 {@code @Scheduled(cron = "0 * * * * ?")} 每分钟 tick:
 *   1. 读 SettingService.get()(自带内存缓存,tick 无逐分钟 DB 压力)→ carSyncEnabled=false 时
 *      仅做每日一次目录覆盖自检(auditCoverageIfNeeded)后早退;
 *   2. 维护 nextRunAt:CronExpression.parse(carSyncCron).next(now) 计算到点,
 *      cron 字符串变化(或首次装载)即重算(装载轮不开跑);
 *   3. 到点执行增量的「原逻辑」编排(markStaleRunningAsFailed → hasFreshRunning 防重叠 →
 *      官网目录取 goodsId 列表(目录只拉一次,执行前算差集记 INFO)→ 创建 INCREMENTAL 增量任务),
 *      完成后顺延下一拍(跳过/失败也顺延,避免同拍重复触发);任何异常 log.error 不中断 tick。
 *
 * 增量分派语义(跳过/轻回填/全量)见 CarModelService.dispatchIncremental;
 * 设置改动免重启生效(下一 tick 重算);.env 的 CAR_SYNC_ENABLED/CRON 降级为遗留种子,不再被读取。
 */
@Slf4j
@Component
public class CarSyncScheduler {

    private final SettingService settingService;
    private final CarSyncJobService jobService;
    private final CarModelService modelService;

    /** 下一拍执行时刻(由运行时设置 car_sync_cron 推算;内存内维护,重启后按首轮装载重算)。 */
    private volatile LocalDateTime nextRunAt;

    /** 当前已装载的 cron(与设置值比对,变化即重算 nextRunAt)。 */
    private volatile String activeCron;

    /** 关闭态目录覆盖自检的最近执行日(每个自然日首次 tick 一次,同日不重复刷屏)。 */
    private volatile LocalDate lastAuditDate;

    public CarSyncScheduler(SettingService settingService, CarSyncJobService jobService, CarModelService modelService) {
        this.settingService = settingService;
        this.jobService = jobService;
        this.modelService = modelService;
    }

    /** 每分钟 tick(固定分钟网格;是否真正执行由运行时设置开关 + cron 到点判定)。 */
    @Scheduled(cron = "0 * * * * ?")
    public void scheduledSync() {
        tick(LocalDateTime.now());
    }

    /** tick 主体(now 由真实时钟注入;包级可见便于单测传入虚拟时刻,免真实等待)。 */
    void tick(LocalDateTime now) {
        try {
            SettingEntity setting = settingService.get();   // SettingService 内存缓存,读多无 DB 压力
            if (!Boolean.TRUE.equals(setting.getCarSyncEnabled())) {
                // 10-27 R4:开关关着 + 无人看页面时也要能发现官网新增车型;
                // 每个自然日首次 tick 做一次只读覆盖自检(失败仅 WARN,不影响 tick)。
                auditCoverageIfNeeded(now.toLocalDate());
                return;
            }
            String cron = setting.getCarSyncCron();
            if (cron == null || cron.isBlank()) {
                log.warn("车型库定时同步未配置 cron,本轮跳过");
                return;
            }
            String cronTrim = cron.trim();
            if (!cronTrim.equals(activeCron) || nextRunAt == null) {
                // cron 变化(或首次装载):重算下一拍,本轮不开跑
                try {
                    nextRunAt = CronExpression.parse(cronTrim).next(now);
                    activeCron = cronTrim;
                    log.info("车型库定时同步已装载 cron={} 下一拍={}", activeCron, nextRunAt);
                } catch (IllegalArgumentException e) {
                    log.error("车型库定时同步 cron 非法,本轮跳过: {} ({})", cronTrim, e.getMessage());
                    nextRunAt = null;
                    activeCron = null;
                }
                return;
            }
            if (now.isBefore(nextRunAt)) return;
            // 到点执行;无论成败(跳过/异常)均顺延下一拍(按本次到点基准推算),避免同拍重复触发;
            // 执行超长跨拍时 nextRunAt 已过 → 下一 tick 立即补跑(有 hasFreshRunning 防重叠守护)
            try {
                executeIncrementalOnce();
            } finally {
                try {
                    nextRunAt = activeCron == null ? null : CronExpression.parse(activeCron).next(now);
                } catch (IllegalArgumentException e) {
                    log.error("车型库定时同步顺延下一拍失败: {}", e.getMessage());
                    nextRunAt = null;
                }
            }
        } catch (Exception e) {
            log.error("车型库定时同步 tick 失败: {}", e.getMessage(), e);
        }
    }

    /** 到点执行一次增量同步(先清陈旧 RUNNING 自愈,再判未过期重叠,最后按官网目录全量建 INCREMENTAL 任务)。 */
    private void executeIncrementalOnce() {
        // 先清理进程死亡遗留的陈旧 RUNNING(超 60 分钟),否则定时增量会被永久阻塞
        jobService.markStaleRunningAsFailed();
        if (jobService.hasFreshRunning()) {
            log.warn("定时车型增量同步跳过:已有运行中的同步任务");
            return;
        }
        // 10-27 R4:目录只拉一次;执行前先与库内 goodsId 对比,缺失时记 INFO(不改变 INCREMENTAL 全量目录语义)
        List<Map<String, Object>> catalog = modelService.catalog();
        List<String> goodsIds = new ArrayList<>();
        for (Map<String, Object> item : catalog) {
            Object id = item == null ? null : item.get("id");   // 官网目录主键即 goodsId
            if (id != null && !String.valueOf(id).isBlank()) goodsIds.add(String.valueOf(id));
        }
        if (goodsIds.isEmpty()) {
            log.warn("定时车型增量同步跳过:官网目录为空");
            return;
        }
        Set<String> known = modelService.knownGoodsIds();
        logCoverage("车型目录覆盖(定时增量执行前)", catalog, known, false);
        Long jobId = jobService.createJob(goodsIds, "INCREMENTAL");
        log.info("定时车型增量同步已创建任务 jobId={} 车型数={}", jobId, goodsIds.size());
    }

    /**
     * 关闭态目录覆盖自检:每个自然日首次 tick 一次(同日不重复刷屏)。
     * 目录/库内读取失败只 WARN,不抛错、不影响 tick;失败日也记已自检,避免每分钟刷日志。
     */
    void auditCoverageIfNeeded(LocalDate today) {
        if (today == null || today.equals(lastAuditDate)) return;
        lastAuditDate = today;
        try {
            List<Map<String, Object>> catalog = modelService.catalog();
            Set<String> known = modelService.knownGoodsIds();
            logCoverage("车型目录覆盖自检(定时同步关闭)", catalog, known, true);
        } catch (Exception e) {
            log.warn("车型目录覆盖自检失败(定时同步关闭,忽略): {}", e.getMessage());
        }
    }

    /** 差集 >0 时记日志:官网 N 款、库内 M 款、未入库 K 款 + 前 20 个「id 名称」。 */
    private void logCoverage(String scene, List<Map<String, Object>> catalog, Set<String> known, boolean warn) {
        List<String> missing = missingNames(catalog, known);
        if (missing.isEmpty()) return;
        String line = String.format("%s:官网 %d 款,库内 %d 款,未入库 %d 款[%s]",
                scene, catalog == null ? 0 : catalog.size(), known == null ? 0 : known.size(),
                missing.size(), summarize(missing));
        if (warn) log.warn(line);
        else log.info(line);
    }

    /** 目录 − 库内 goodsId 的差集(保持目录顺序,条目格式「id 名称」)。包级可见便于单测。 */
    static List<String> missingNames(List<Map<String, Object>> catalog, Set<String> known) {
        List<String> out = new ArrayList<>();
        if (catalog == null) return out;
        Set<String> knownIds = known == null ? Set.of() : known;
        for (Map<String, Object> item : catalog) {
            Object id = item == null ? null : item.get("id");
            String goodsId = id == null ? null : String.valueOf(id).trim();
            if (goodsId == null || goodsId.isEmpty() || knownIds.contains(goodsId)) continue;
            Object name = item.get("name");
            String nameText = name == null ? "" : String.valueOf(name).trim();
            out.add(nameText.isEmpty() ? goodsId : goodsId + " " + nameText);
        }
        return out;
    }

    /** 前 20 个名称,超出追加「等 N 款」。 */
    private static String summarize(List<String> names) {
        if (names.size() <= 20) return String.join(", ", names);
        return String.join(", ", names.subList(0, 20)) + ", 等 " + names.size() + " 款";
    }
}
