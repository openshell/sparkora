package com.sparkora.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 生成文数值断言回查（11-30 P1）：未收录数值报出，归一后相等的不报，年份豁免。 */
class NumericClaimCheckTest {

    @Test
    void flagsNumbersMissingFromReference() {
        List<String> unknown = NumericClaimCheck.unknown(
                "续航 650km，价格 18.98 万元，零百 5.9s，另有 9999 项配置。",
                "续航 550km，价格 17.98 万元，零百 5.9s");

        assertTrue(unknown.contains("650km"));
        assertEqualsOne("18.98", unknown);
        assertTrue(unknown.contains("9999"));
        assertFalse(unknown.contains("5.9s"), "证据里有的数值不应报出");
    }

    @Test
    void normalizesWanAndThousands() {
        // 正文 20万 = 证据 200000 = 200,000，归一后一致 → 不报
        assertTrue(NumericClaimCheck.unknown("售价 20万，另 200,000 元", "价格 200000 元").isEmpty());
        // 正文 12 万、证据只有 10 万 → 报
        assertEqualsOne("12", NumericClaimCheck.unknown("售价 12 万", "价格 10 万"));
    }

    private static void assertEqualsOne(String token, List<String> got) {
        assertTrue(got.stream().anyMatch(s -> s.startsWith(token)), "应报出 " + token + "，实际 " + got);
    }

    @Test
    void yearsAreExempt() {
        assertTrue(NumericClaimCheck.unknown("2025款海狮06EV 于 2024 年上市", "海狮06EV").isEmpty());
    }

    @Test
    void percentAndSmallNumbersHandled() {
        // 1 位数字不查；百分比按归一值比较
        assertTrue(NumericClaimCheck.unknown("占比 3.5%，另有 3 个版本", "占比 3.5%").isEmpty());
        assertTrue(NumericClaimCheck.unknown("占比 9.9%", "占比 3.5%").contains("9.9%"));
    }

    @Test
    void blankContentReturnsEmpty() {
        assertTrue(NumericClaimCheck.unknown(null, "x").isEmpty());
        assertTrue(NumericClaimCheck.unknown("  ", "x").isEmpty());
    }
}
