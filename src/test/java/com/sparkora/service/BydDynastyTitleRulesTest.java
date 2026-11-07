package com.sparkora.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 11-07-byd-title-length-limit：小程序标题 5-25 字唯一口径。 */
class BydDynastyTitleRulesTest {

    private static final String FIVE = "新车提车记";       // 5 字
    private static final String TWENTY_FIVE = "新车提车记新车提车记新车提车记新车提车记新车提车记"; // 25 字
    private static final String TWENTY_SIX = TWENTY_FIVE + "车"; // 26 字

    @Test
    void 四字标题不合法() {
        assertEquals(4, BydDynastyTitleRules.count("新车提车"));
        assertEquals("标题需为 5-25 字", BydDynastyTitleRules.errorOf("新车提车", "标题"));
    }

    @Test
    void 五字标题合法() {
        assertEquals(5, BydDynastyTitleRules.count(FIVE));
        assertNull(BydDynastyTitleRules.errorOf(FIVE, "标题"));
        assertEquals(FIVE, BydDynastyTitleRules.requireValid(FIVE, "标题"));
    }

    @Test
    void 二十五字标题合法() {
        assertEquals(25, BydDynastyTitleRules.count(TWENTY_FIVE));
        assertNull(BydDynastyTitleRules.errorOf(TWENTY_FIVE, "标题"));
    }

    @Test
    void 二十六字标题不合法() {
        assertEquals(26, BydDynastyTitleRules.count(TWENTY_SIX));
        assertEquals("标题需为 5-25 字", BydDynastyTitleRules.errorOf(TWENTY_SIX, "标题"));
    }

    @Test
    void emoji按单个Unicode码点计数() {
        String emoji = "🚗🚗🚗🚗🚗";
        assertEquals(5, BydDynastyTitleRules.count(emoji));
        assertNull(BydDynastyTitleRules.errorOf(emoji, "标题"));
    }

    @Test
    void 首尾Unicode空白先strip再计数() {
        // 全角空格 \u3000 与 EM SPACE \u2003 都被 strip 去除,5 字仍合法。
        String wrapped = "\u3000\u2003" + FIVE + "\u3000";
        assertEquals(5, BydDynastyTitleRules.count(wrapped));
        assertNull(BydDynastyTitleRules.errorOf(wrapped, "标题"));
        assertEquals(FIVE, BydDynastyTitleRules.requireValid(wrapped, "标题"));
    }

    @Test
    void 空白与空值按0计() {
        assertEquals(0, BydDynastyTitleRules.count(null));
        assertEquals(0, BydDynastyTitleRules.count("   "));
        assertEquals("项目名需为 5-25 字", BydDynastyTitleRules.errorOf("   ", "项目名"));
    }

    @Test
    void 非法值requireValid抛中文异常() {
        IllegalArgumentException ex =
                assertThrows(IllegalArgumentException.class,
                        () -> BydDynastyTitleRules.requireValid("新车", "标题"));
        assertEquals("标题需为 5-25 字", ex.getMessage());
    }
}
