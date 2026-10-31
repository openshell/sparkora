package com.sparkora.deep.service;

/**
 * 10-27-ai-flavor-writing P1a(R11):事实条目 kind 的确定性判定。
 *
 * <p>历史 {@code fact_sheet} 的 kind 继承自「产出该 fact 的研究问题类型」,导致 project 68 的
 * 41 条事实全部是 {@code param}(正文照抄参数表)。P1a 起按<b>值本身</b>重算:
 * {@code value}(为空则 {@code key})含阿拉伯数字 → {@code param},否则 → {@code background}。
 *
 * <p>纯静态、无状态、无 Spring 依赖,供 {@link FactSheetService}(新数据)与
 * {@link WriterBriefProjector}(历史数据)共用,避免两处规则漂移。
 */
public final class FactKindRules {

    public static final String PARAM = "param";
    public static final String BACKGROUND = "background";

    private FactKindRules() {}

    /** 按 value(为空则 key)是否含数字判定 kind;绝不返回 null。 */
    public static String kindOf(String key, String value) {
        String text = value == null || value.isBlank() ? key : value;
        return containsDigit(text) ? PARAM : BACKGROUND;
    }

    /** 是否含阿拉伯数字(全角数字也视为数字)。 */
    public static boolean containsDigit(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= '０' && c <= '９')) return true;
        }
        return false;
    }
}
