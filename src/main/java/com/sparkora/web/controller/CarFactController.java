package com.sparkora.web.controller;

import com.sparkora.car.fact.CarFactService;
import com.sparkora.car.fact.FactModels;
import com.sparkora.car.fact.TrimScorer;
import com.sparkora.common.R;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 结构化事实服务接口（11-28-car-facts-p0）。
 *
 * <p>只读、确定性、可引用：配置/价格事实不经过向量库。问答的事实路径与后续生成链路复用同一服务；
 * 权限沿用车型域三角色矩阵，回填为 ADMIN。
 */
@RestController
@RequestMapping("/api/car/facts")
public class CarFactController {

    private final CarFactService factService;

    public CarFactController(CarFactService factService) {
        this.factService = factService;
    }

    /** 版本列表（含选装包标记；关键参数摘要）。 */
    @GetMapping("/models/{id}/trims")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<List<FactModels.TrimBrief>> trims(@PathVariable Long id) {
        return R.ok(factService.listTrims(id));
    }

    /** 版本差异：a、b 都给 → 两两对比；缺省 → 全部在售配置款。 */
    @GetMapping("/models/{id}/compare")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<List<FactModels.DiffLine>> compare(@PathVariable Long id,
                                                @RequestParam(required = false) Long a,
                                                @RequestParam(required = false) Long b) {
        return R.ok(factService.compare(id, a, b));
    }

    /** 车系内性价比排名（profile 为空 → 按车辆类型选档）。 */
    @GetMapping("/models/{id}/rank")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<TrimScorer.Result> rank(@PathVariable Long id,
                                     @RequestParam(required = false) String profile) {
        return R.ok(factService.rank(id, profile));
    }

    /** 事实卡（查值）：keys 逗号分隔，可空。 */
    @GetMapping("/models/{id}/facts")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> facts(@PathVariable Long id,
                                        @RequestParam(required = false) Long trimId,
                                        @RequestParam(required = false) String keys) {
        List<String> keyList = (keys == null || keys.isBlank()) ? List.of()
                : java.util.Arrays.stream(keys.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        List<Long> trimIds = trimId == null ? List.of() : List.of(trimId);
        CarFactService.FactAnswer ans = factService.answer(new FactModels.FactQuestion(
                FactModels.QuestionType.LOOKUP, id, trimIds, keyList));
        return R.ok(Map.of(
                "ok", ans.ok(),
                "text", ans.text(),
                "citations", ans.citations()));
    }

    /** 覆盖率审计（只读）：缺失清洗的版本、字典未映射键、缺价版本。 */
    @GetMapping("/models/{id}/coverage")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> coverage(@PathVariable Long id) {
        return R.ok(factService.coverage(id));
    }

    /** 回填车辆类型/选装包/指导价/字典占位（幂等，ADMIN）。 */
    @PostMapping("/backfill")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Map<String, Object>> backfill() {
        return R.ok(factService.backfill());
    }

    /** 字典重分类（幂等，ADMIN）：长尾键补维度/方向/解析口径，策展键不动。 */
    @PostMapping("/dict/reclassify")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Map<String, Object>> reclassify() {
        return R.ok(factService.reclassify());
    }

    /** 字典质量体检（只读）：维度/tier 分布、缺口 TopN、排除清单。 */
    @GetMapping("/dict/stats")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> dictStats() {
        return R.ok(factService.dictStats());
    }
}
