package com.sparkora.car.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 版本名归一与续航一致性检查（11-28 对齐修复）。 */
class VersionAlignTest {

    @Test
    void normalizesWhitespaceAndTrailingParens() {
        assertEquals("605领航版", VersionAlign.normalize("605领航版（天神之眼B）"));
        assertEquals("605领航版", VersionAlign.normalize("605领航版 (7座)"));
        assertEquals("662KM激光雷达卓越型", VersionAlign.normalize("662KM 激光雷达卓越型"));
        assertEquals("630KM卓越型", VersionAlign.normalize(" 630KM卓越型"));
        assertEquals("", VersionAlign.normalize(null));
    }

    @Test
    void detectsRangeMismatch() {
        assertTrue(VersionAlign.rangeMismatch("220KM卓越型", "140"));
        assertTrue(VersionAlign.rangeMismatch("140KM领先型", "220"));
        assertFalse(VersionAlign.rangeMismatch("850KM后驱激光尊荣型", "850"));
        assertFalse(VersionAlign.rangeMismatch("730KM后驱尊贵型", "730/770（四驱）"));
        assertFalse(VersionAlign.rangeMismatch("245KM舒适型", "230/245(长续航模式)"));
        assertTrue(VersionAlign.rangeMismatch("125KM舒适型", "230/245(长续航模式)"));
        assertFalse(VersionAlign.rangeMismatch("无续航标注", "140"));
    }
}
