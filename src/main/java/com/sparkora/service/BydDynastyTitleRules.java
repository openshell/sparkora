package com.sparkora.service;

/**
 * 王朝小程序标题长度规则（11-07-byd-title-length-limit）。
 *
 * <p>小程序草稿标题在比亚迪侧限制为 5-25 字。创建项目名、编辑步标题、推送最终标题
 * 三处共用本类，保证口径唯一：先 strip 首尾 Unicode 空白，再按 Unicode code point 计数
 * （emoji 计 1），与前端 {@code Array.from(...).length} 等价。</p>
 *
 * <p>纯工具类，不依赖 Spring，便于单测。仅对 {@code channel == byd_miniapp} 生效；
 * 公众号 200 字上限与空串清除语义保持不变。</p>
 */
public final class BydDynastyTitleRules {

    public static final int MIN = 5;
    public static final int MAX = 25;

    private BydDynastyTitleRules() {
    }

    /** trim 后 Unicode code point 计数；空串按 0 计。 */
    public static int count(String value) {
        String s = value == null ? "" : value.strip();
        return s.codePointCount(0, s.length());
    }

    /** 合法返回 null；不合法返回中文错误。label 用于「项目名」/「标题」。 */
    public static String errorOf(String value, String label) {
        int n = count(value);
        return (n < MIN || n > MAX) ? label + "需为 " + MIN + "-" + MAX + " 字" : null;
    }

    /** 非法抛 IllegalArgumentException（中文）；合法返回 strip 后的值。 */
    public static String requireValid(String value, String label) {
        String err = errorOf(value, label);
        if (err != null) throw new IllegalArgumentException(err);
        return value == null ? "" : value.strip();
    }
}
