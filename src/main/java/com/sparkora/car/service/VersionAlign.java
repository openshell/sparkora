package com.sparkora.car.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本名归一与「版本名 vs 参数值」一致性检查（11-28-car-facts-p0 对齐修复）。
 *
 * <p>官网 {@code goodsAttrList} 与 {@code goodsParams} 两个接口的版本列顺序**不保证一致**，
 * 参数清洗必须按「车型」列头名对齐，而不是按下标。归一规则只做安全的表面处理：
 * 去空白、统一全/半角括号、去掉末尾括注（如「(7座)」「（天神之眼B）」）。
 */
public final class VersionAlign {

    private static final Pattern RANGE_IN_NAME = Pattern.compile("(\\d{3,4})\\s*KM", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_NUM = Pattern.compile("(\\d+(?:\\.\\d+)?)");
    private static final Pattern TRAILING_PAREN = Pattern.compile("\\([^)]*\\)$");

    private VersionAlign() {
    }

    public static String normalize(String name) {
        if (name == null) return "";
        String t = name.replace('\u3000', ' ').replaceAll("\\s+", "");
        t = t.replace('（', '(').replace('）', ')');
        t = TRAILING_PAREN.matcher(t).replaceAll("");
        return t.trim();
    }

    /**
     * 版本名里的续航（如「220KM卓越型」）与 CLTC 值是否明显不一致。
     * 复合值（如「230/245(长续航模式)」「850/770（四驱）」）只要**任一数字**与版本名一致即视为一致。
     */
    public static boolean rangeMismatch(String versionName, String cltcValue) {
        if (versionName == null || versionName.isBlank() || cltcValue == null || cltcValue.isBlank()) return false;
        Matcher m = RANGE_IN_NAME.matcher(versionName);
        if (!m.find()) return false;
        double expected = Double.parseDouble(m.group(1));
        Matcher n = ANY_NUM.matcher(cltcValue.replace(",", ""));
        boolean any = false;
        while (n.find()) {
            any = true;
            if (Math.abs(Double.parseDouble(n.group(1)) - expected) <= 1) return false;
        }
        return any;
    }
}
