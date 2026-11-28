package com.sparkora.car.fact;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 字典长尾键规则归类（11-28-car-dict-scoring）。 */
class ParamDictClassifierTest {

    private static ParamDictClassifier.Decision cls(String key) {
        return ParamDictClassifier.classify(key, "ENUM");
    }

    @Test
    void numericKeysGetDimensionAndDirection() {
        ParamDictClassifier.Decision d = ParamDictClassifier.classify("30%-80%快充时间", "NUMBER");
        assertEquals("RANGE", d.dimension());
        assertEquals(3, d.tier());
        assertEquals("DIRECT", d.parseMode());
        assertFalse(d.higherBetter(), "充电时间越短越好");

        ParamDictClassifier.Decision mass = ParamDictClassifier.classify("整备质量", "NUMBER");
        assertEquals("POWER", mass.dimension());
        assertFalse(mass.higherBetter(), "整备质量越小越好");

        ParamDictClassifier.Decision power = ParamDictClassifier.classify("发动机最大功率", "NUMBER");
        assertEquals("POWER", power.dimension());
        assertTrue(power.higherBetter());
    }

    @Test
    void adasAndSpaceKeywordsWinOverComfort() {
        // 「车身稳定系统」要落 ADAS（稳定系统）而不是 SPACE（车身）
        assertEquals("ADAS", cls("车身稳定系统").dimension());
        // 「座椅布局」要落 SPACE 而不是 COMFORT（座椅）
        assertEquals("SPACE", cls("座椅布局").dimension());
        assertEquals("ADAS", cls("前向碰撞提醒").dimension());
        assertEquals("ADAS", cls("限速标志识别").dimension());
        assertEquals("COMFORT", cls("后排座椅通风加热按摩").dimension());
    }

    @Test
    void nonDecisionKeysAreExcludedWithReason() {
        ParamDictClassifier.Decision d = cls("建议零售价");
        assertTrue(d.excluded());
        assertEquals("NONE", d.dimension());
        assertTrue(d.excludedReason().contains("价格"));

        assertTrue(cls("车型").excluded());
        assertTrue(cls("整车质保").excluded());
        assertTrue(cls("发动机排量").excluded());
    }

    @Test
    void unmatchedKeysStayNoneButClassifiedAsTail() {
        ParamDictClassifier.Decision d = cls("千里眼");
        // 未命中则保持 NONE 且不排除（可展示、不评分）
        assertEquals(3, d.tier());
        assertNull(d.excludedReason());
        // 车身尺寸类即使维度未命中，也给出复合值解析口径
        assertEquals("FIRST_NUMBER", ParamDictClassifier.classify("长×宽×高", "STRING").parseMode());
    }

    @Test
    void parseModeCoversCompositeValues() {
        assertEquals("MAX_NUMBER", ParamDictClassifier.classify("后备厢容积", "STRING").parseMode());
        assertEquals("DIGIT_SUM", ParamDictClassifier.classify("座椅布局", "STRING").parseMode());
        assertEquals("FIRST_NUMBER", ParamDictClassifier.classify("长×宽×高", "STRING").parseMode());
    }
}
