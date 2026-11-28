package com.sparkora.car.fact;

import com.sparkora.domain.entity.CarParamDictEntity;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 维度内权重预算（11-28-car-dict-scoring）。
 *
 * <p>{@code TrimScorer} 的维度得分是**加权平均**，所以往一个维度里堆键会稀释已有的核心键
 * （不是简单叠加）。为避免「长尾键淹没有效信息」，本类把每个维度的权重按 tier 分成固定预算：
 * <pre>tier1 核心 70% / tier2 次要 20% / tier3 长尾 10%</pre>
 * 预算再按该 tier 内的声明权重（{@code decision_weight}）分配，得到每个键的倍率。
 * 缺失的 tier 其预算按比例并入其余 tier（例如只有 tier1 的维度 → 系数一致，等价于原权重）。
 *
 * <p>纯函数、无 IO：迁移后新增/调整键数量不会改变预算结构，只影响 tier 内部相对权重。
 */
public final class DictWeights {

    /** tier 1/2/3 的权重预算。tier=0（排除）不参与。 */
    static final double[] TIER_BUDGET = {0.70, 0.20, 0.10};

    private DictWeights() {
    }

    /**
     * 计算每个「维度#tier」的权重倍率。
     *
     * @return 键为 {@code "POWER#1"}，值 = 预算占比 / 该 tier 内声明权重之和
     */
    public static Map<String, Double> tierFactors(List<CarParamDictEntity> rows) {
        Map<String, double[]> declared = new LinkedHashMap<>();
        Map<String, boolean[]> present = new LinkedHashMap<>();
        for (CarParamDictEntity r : rows) {
            String dim = r.getDimension();
            if (dim == null || dim.isBlank() || "NONE".equals(dim)) continue;
            int tier = tierOf(r);
            if (tier < 1 || tier > 3) continue;
            double w = declaredWeight(r);
            if (w <= 0) continue;
            declared.computeIfAbsent(dim, k -> new double[3])[tier - 1] += w;
            present.computeIfAbsent(dim, k -> new boolean[3])[tier - 1] = true;
        }
        Map<String, Double> factors = new HashMap<>();
        for (Map.Entry<String, double[]> e : declared.entrySet()) {
            String dim = e.getKey();
            boolean[] has = present.get(dim);
            double budgetSum = 0;
            for (int i = 0; i < 3; i++) if (has[i]) budgetSum += TIER_BUDGET[i];
            if (budgetSum <= 0) continue;
            for (int i = 0; i < 3; i++) {
                if (!has[i] || e.getValue()[i] <= 0) continue;
                factors.put(dim + "#" + (i + 1), (TIER_BUDGET[i] / budgetSum) / e.getValue()[i]);
            }
        }
        return factors;
    }

    /** 生效权重 = 声明权重 × tier 倍率；倍率缺失时按原值（兼容未迁移的行）。 */
    public static double effectiveWeight(CarParamDictEntity row, Map<String, Double> factors) {
        double declared = declaredWeight(row);
        String dim = row.getDimension();
        if (dim == null) return declared;
        Double f = factors.get(dim + "#" + tierOf(row));
        return f == null ? declared : declared * f;
    }

    /** 历史行 tier 为空时按核心处理（迁移前只有策展键参与评分）。 */
    public static int tierOf(CarParamDictEntity row) {
        Integer t = row.getScoringTier();
        return t == null ? 1 : t;
    }

    static double declaredWeight(CarParamDictEntity row) {
        return row.getDecisionWeight() == null ? 0.5 : row.getDecisionWeight().doubleValue();
    }
}
