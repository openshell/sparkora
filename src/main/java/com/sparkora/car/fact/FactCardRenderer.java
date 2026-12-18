package com.sparkora.car.fact;

import java.math.BigDecimal;

/**
 * 事实卡渲染器（11-28-car-facts-p0）。
 *
 * <p>输出为**确定性文本**（无 LLM、无随机），直接作为问答/生成的知识上下文；
 * 每条事实后附 {@code [fact:<table>:<id>]} 证据引用，供前端与后续断言校验回溯。
 * 文本长度上限 6000 字符，超出按行截断并标注。
 */
public final class FactCardRenderer {

    /** 单次注入事实卡的上限（字符），控制 prompt token。1M 上下文模型下放宽到 24000（约 1.8 万字）。 */
    public static final int MAX_CHARS = 24000;

    private FactCardRenderer() {
    }

    public static String render(FactModels.FactCard c) {
        if (c == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("【事实卡】").append(nvl(c.modelName()));
        if (notBlank(c.salesNetwork())) sb.append(" ｜ ").append(c.salesNetwork());
        if (notBlank(c.vehicleClass())) sb.append(" ｜ ").append(c.vehicleClass());
        if (notBlank(c.profile())) sb.append(" ｜ 档位 ").append(c.profile());
        if (notBlank(c.dataDate())) sb.append(" ｜ 数据时间 ").append(c.dataDate());
        sb.append('\n');

        if (!c.trims().isEmpty()) {
            sb.append("在售版本（").append(c.trims().size()).append("）：\n");
            for (FactModels.TrimBrief t : c.trims()) {
                sb.append("- ").append(nvl(t.versionName()));
                if (t.price() != null) {
                    sb.append("：").append(money(t.price())).append(" 元起");
                } else if (notBlank(t.priceRemark())) {
                    sb.append("：").append(t.priceRemark());
                }
                if (t.keySpecs() != null && !t.keySpecs().isEmpty()) {
                    sb.append(" ｜ ");
                    for (int i = 0; i < t.keySpecs().size(); i++) {
                        if (i > 0) sb.append("；");
                        FactModels.FactValue v = t.keySpecs().get(i);
                        sb.append(v.displayName()).append(" ").append(withUnit(v.value(), v.unit()));
                    }
                }
                sb.append(" [fact:car_version:").append(t.versionId()).append("]\n");
            }
        }

        if (!c.diffs().isEmpty()) {
            sb.append("【版本差异】\n");
            for (FactModels.DiffLine d : c.diffs()) {
                sb.append("- ").append(nvl(d.displayName())).append("：").append(nvl(d.valuesByTrim()));
                if (d.paramId() != null) {
                    sb.append(" [fact:car_param_clean:").append(d.paramId()).append("]");
                }
                sb.append('\n');
            }
        }

        if (!c.ranks().isEmpty()) {
            sb.append("【性价比】\n");
            for (FactModels.TrimRank r : c.ranks()) {
                sb.append("- 第").append(r.rank()).append("名 ").append(nvl(r.versionName()))
                  .append("：综合分 ").append(TrimScorer.fmtScore(r.score()));
                if (r.marginalPer10k() != 0) {
                    sb.append("，边际 ").append(r.marginalPer10k() > 0 ? "+" : "")
                      .append(fmt(r.marginalPer10k())).append(" 分/万元");
                }
                if (r.missingDims() != null && !r.missingDims().isEmpty()) {
                    sb.append("（数据不足：").append(String.join("/", r.missingDims())).append("）");
                }
                sb.append(" [fact:car_version:").append(r.versionId()).append("]\n");
            }
        }

        if (notBlank(c.recommendation())) {
            sb.append("【推荐】").append(c.recommendation()).append('\n');
        }
        for (String caveat : c.caveats()) {
            sb.append("（注意：").append(caveat).append("）\n");
        }

        String text = sb.toString();
        if (text.length() > MAX_CHARS) {
            int cut = text.lastIndexOf('\n', MAX_CHARS);
            text = (cut > 0 ? text.substring(0, cut) : text.substring(0, MAX_CHARS)) + "\n（事实卡过长已截断）";
        }
        return text;
    }

    /** 值 + 单位（值里已带单位则不重复拼接）。 */
    public static String withUnit(String value, String unit) {
        if (value == null) return "";
        String v = value.trim();
        if (unit == null || unit.isBlank() || v.contains(unit)) return v;
        return v + unit;
    }

    static String money(BigDecimal amount) {
        if (amount == null) return "";
        return amount.stripTrailingZeros().toPlainString();
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
