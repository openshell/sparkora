package com.sparkora.qa.service;

import com.sparkora.car.fact.CarFactService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 问答意图路由（11-28-car-facts-p0，P0 为规则版）。
 *
 * <p>只做三件事：识别车名/版本/参数键 + 判定意图（查值/对比/推荐/叙述/无）。
 * 不做 LLM 抽取、不做检索——命中事实意图时交给 {@link CarFactService}；
 * 无法判定或事实为空时由调用方回退现有 RAG（零回归）。
 *
 * <p>规则刻意保守：**不猜**。车名歧义（同名长度多命中）时 {@code resolveModelId} 返回空，
 * 路由落到 NONE → 走 RAG。
 */
@Component
public class QaIntentRouter {

    public enum Intent { FACT_LOOKUP, COMPARE, RANK, NARRATIVE, NONE }

    /** 路由结果；modelId 可空（NARRATIVE）。 */
    public record Route(Intent intent, Long modelId, List<Long> trimIds, List<String> keys) {
        public boolean isFact() {
            return intent == Intent.FACT_LOOKUP || intent == Intent.COMPARE || intent == Intent.RANK;
        }

        public static Route none() {
            return new Route(Intent.NONE, null, List.of(), List.of());
        }
    }

    private static final List<String> COMPARE_WORDS = List.of(
            "区别", "差别", "差异", "对比", "比较", "有何不同", "差在哪", "怎么选", "选哪", "哪个更");

    private static final List<String> RANK_WORDS = List.of(
            "性价比", "最值得", "最划算", "最值", "推荐哪", "买哪", "哪款更值");

    private static final List<String> NARRATIVE_WORDS = List.of(
            "新闻", "口碑", "评测", "资讯", "销量", "发布会", "车评", "品牌故事");

    private static final List<String> FACT_WORDS = List.of(
            "续航", "电池", "轴距", "功率", "扭矩", "尺寸", "后备厢", "后备箱", "加速", "零百",
            "快充", "油耗", "价格", "多少钱", "轮毂", "音响", "冰箱", "激光雷达", "智驾",
            "座椅", "悬架", "屏幕", "参数", "配置");

    private final CarFactService factService;

    public QaIntentRouter(CarFactService factService) {
        this.factService = factService;
    }

    public Route route(String text) {
        if (text == null || text.isBlank()) return Route.none();
        Optional<Long> modelId = factService.resolveModelId(text);
        if (modelId.isEmpty()) return Route.none();

        List<Long> trimIds = factService.matchTrimIds(modelId.get(), text);
        // 推荐优先：RANK 的事实卡同时包含关键差异与推荐结论，能覆盖「区别 + 哪个值」的复合问法
        if (containsAny(text, RANK_WORDS)) {
            return new Route(Intent.RANK, modelId.get(), trimIds, List.of());
        }
        if (containsAny(text, COMPARE_WORDS)) {
            return new Route(Intent.COMPARE, modelId.get(), trimIds, List.of());
        }
        List<String> keys = factService.matchKeys(text);
        if (!keys.isEmpty() || containsAny(text, FACT_WORDS)) {
            return new Route(Intent.FACT_LOOKUP, modelId.get(), trimIds, keys);
        }
        if (containsAny(text, NARRATIVE_WORDS)) {
            return new Route(Intent.NARRATIVE, modelId.get(), List.of(), List.of());
        }
        return Route.none();
    }

    private static boolean containsAny(String text, List<String> words) {
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }

    /** 供单测/观测：命中的关键词（不参与路由决策）。 */
    static List<String> hits(String text, List<String> words) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String w : words) if (text.contains(w)) out.add(w);
        return out;
    }
}
