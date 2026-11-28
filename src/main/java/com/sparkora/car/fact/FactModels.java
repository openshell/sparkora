package com.sparkora.car.fact;

import java.math.BigDecimal;
import java.util.List;

/**
 * 车辆事实模型（11-28-car-facts-p0）。全部为只读投影，不落库；
 * 事实来源仍是关系库（car_model/car_version/car_param_clean/car_price/param_dict）。
 */
public final class FactModels {

    private FactModels() {
    }

    /** 单条参数事实。 */
    public record FactValue(String key, String displayName, String value, String unit,
                            String valueType, Long paramId, BigDecimal confidence) {
    }

    /** 版本摘要（含少量关键参数）。 */
    public record TrimBrief(Long versionId, String versionName, BigDecimal price, String priceRemark,
                            String trimType, String status, List<FactValue> keySpecs) {
    }

    /**
     * 版本差异行。{@code valuesByTrim} 已是可读串，如
     * {@code 730KM后驱尊贵型=730km；850KM后驱激光尊荣型=850km}。
     */
    public record DiffLine(String key, String displayName, String valuesByTrim, Long paramId) {
    }

    /** 单维度得分明细（可解释性输出）。 */
    public record DimScore(String dimension, double score, double weight, double contribution) {
    }

    /** 版本排名。 */
    public record TrimRank(Long versionId, String versionName, double score, int rank,
                           double marginalPer10k, List<DimScore> breakdown, List<String> missingDims) {
    }

    /** 事实卡（渲染前的结构化形态）。 */
    public record FactCard(Long modelId, String modelName, String salesNetwork,
                           String vehicleClass, String profile, String dataDate,
                           List<TrimBrief> trims, List<DiffLine> diffs, List<TrimRank> ranks,
                           String recommendation, List<String> caveats) {
    }

    /** 问题类型：查值 / 对比 / 推荐。 */
    public enum QuestionType { LOOKUP, COMPARE, RANK }

    /** 结构化事实问题（由意图路由产出）。 */
    public record FactQuestion(QuestionType type, Long modelId, List<Long> trimIds, List<String> keys) {
    }
}
