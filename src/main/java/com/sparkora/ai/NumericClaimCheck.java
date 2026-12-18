package com.sparkora.ai;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 生成文数值断言回查（11-30 P1，复用 {@link NumericSignature} 归一口径）。
 *
 * <p>用途：正文里的数值断言必须能在「允许的证据文本」（事实卡 + RAG 上下文 + 用户输入要点）里找到出处；
 * 找不到的数字标为未收录数值，随版本 `fact_risks` 落库（high），发布前人工核实或删除。
 *
 * <p>与深度写作 {@code DeepWriterService.verifyNumbers} 同口径（千分位/万/亿/百分比/带单位数值），
 * 额外排除 1900–2099 的四位年份/年款，避免「2025 款」这类写法被误报。
 */
public final class NumericClaimCheck {

    /** 数值形态：与深度写作 C7 回查一致（万/亿、千分位、≥4 位整数、小数/百分比、带单位数值）。 */
    private static final Pattern NUMBER_TOKEN = Pattern.compile(
            "\\d[\\d,\\.]*\\s*(?:万|亿)|\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d{4,}(?:\\.\\d+)?"
                    + "|\\d+\\.(?:\\d+)?%?|\\d+(?:\\.\\d+)?\\s*(?:km|kWh|kW|mm|L/100km|s)");

    private NumericClaimCheck() {
    }

    /**
     * 返回正文中「未在证据文本中出现」的原始数值 token（保序去重）。
     *
     * @param content          正文
     * @param allowedReference 允许的证据文本（事实卡 + RAG 上下文 + 输入要点）
     */
    public static List<String> unknown(String content, String allowedReference) {
        if (content == null || content.isBlank()) return List.of();
        Set<String> known = new HashSet<>(NumericSignature.numberValues(
                allowedReference == null ? "" : allowedReference));
        List<String> out = new ArrayList<>();
        Matcher m = NUMBER_TOKEN.matcher(content);
        while (m.find()) {
            String raw = m.group().trim();
            String num = raw.replaceAll("[ ,万]", "");
            if (num.length() < 2 || "0".equals(num)) continue;
            if (isYear(raw)) continue;
            List<String> sig = NumericSignature.numberValues(raw);
            String canon = sig.isEmpty() ? null : sig.get(0);
            if (canon == null || !known.contains(canon)) {
                if (!out.contains(raw)) out.add(raw);
            }
        }
        return out;
    }

    /** 1900–2099 的四位整数视为年份/年款，豁免回查。 */
    static boolean isYear(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (!t.matches("\\d{4}")) return false;
        int y = Integer.parseInt(t);
        return y >= 1900 && y <= 2099;
    }
}
