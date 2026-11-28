package com.sparkora.car.fact;

import com.sparkora.domain.entity.CarParamDictEntity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 维度 × tier 权重预算（11-28-car-dict-scoring）：长尾键不得稀释核心键。 */
class DictWeightsTest {

    private static CarParamDictEntity row(String key, String dim, double weight, int tier) {
        CarParamDictEntity e = new CarParamDictEntity();
        e.setCanonicalKey(key);
        e.setDimension(dim);
        e.setDecisionWeight(BigDecimal.valueOf(weight));
        e.setScoringTier(tier);
        return e;
    }

    private static double share(List<CarParamDictEntity> rows, int tier) {
        Map<String, Double> f = DictWeights.tierFactors(rows);
        double sum = 0;
        for (CarParamDictEntity r : rows) {
            if (r.getScoringTier() == tier) sum += DictWeights.effectiveWeight(r, f);
        }
        return sum;
    }

    @Test
    void tierBudgetsSurviveHundredsOfTailKeys() {
        List<CarParamDictEntity> rows = new ArrayList<>(List.of(
                row("CLTC纯电续驶里程", "RANGE", 1.0, 1),
                row("电池电量", "RANGE", 0.8, 1),
                row("30%-80%快充时间", "RANGE", 0.5, 2)));
        for (int i = 0; i < 300; i++) rows.add(row("长尾键" + i, "RANGE", 0.2, 3));

        assertEquals(0.70, share(rows, 1), 1e-9);
        assertEquals(0.20, share(rows, 2), 1e-9);
        assertEquals(0.10, share(rows, 3), 1e-9);
    }

    @Test
    void missingTierBudgetIsRedistributed() {
        List<CarParamDictEntity> rows = List.of(
                row("A", "POWER", 0.5, 2),
                row("B", "POWER", 0.5, 2),
                row("C", "POWER", 0.2, 3));

        // tier1 缺席 → 预算按 0.2:0.1 归一 → 2/3 与 1/3
        assertEquals(2.0 / 3.0, share(rows, 2), 1e-9);
        assertEquals(1.0 / 3.0, share(rows, 3), 1e-9);
    }

    @Test
    void singleTierDimensionKeepsRelativeWeights() {
        List<CarParamDictEntity> rows = List.of(
                row("A", "ADAS", 1.0, 1),
                row("B", "ADAS", 0.5, 1));
        Map<String, Double> f = DictWeights.tierFactors(rows);

        double a = DictWeights.effectiveWeight(rows.get(0), f);
        double b = DictWeights.effectiveWeight(rows.get(1), f);
        assertEquals(2.0, a / b, 1e-9, "同 tier 内相对权重不变");
    }

    @Test
    void excludedRowsDoNotGetWeight() {
        List<CarParamDictEntity> rows = new ArrayList<>(List.of(
                row("建议零售价", "NONE", 0, 0),
                row("CLTC纯电续驶里程", "RANGE", 1.0, 1)));
        Map<String, Double> f = DictWeights.tierFactors(rows);
        assertTrue(DictWeights.effectiveWeight(rows.get(0), f) <= 0);
        // 维度只有 tier1 → 预算归一后系数为 1（单 tier 维度不改变相对权重）
        assertEquals(1.0, DictWeights.effectiveWeight(rows.get(1), f), 1e-9);
    }
}
