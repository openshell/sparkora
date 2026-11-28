package com.sparkora.car.fact;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 车系内版本性价比评分（11-28-car-facts-p0，规则见设计文档 §10.1）。
 *
 * <p>纯函数、无 IO、无 Spring 依赖：
 * <ol>
 *   <li>数值键在车系内 min-max 归一（价格反向）；枚举键由调用方预先归一（0~1）；</li>
 *   <li>维度得分 = 维度内键的权重加权平均（缺失键记中性 0.5）；</li>
 *   <li>车系内方差为 0 的维度剔除并重新归一化权重（不改变排序）；</li>
 *   <li>推荐看边际收益：按价格升序，取「边际 ≥ 0.05 分/万元 且绝对分 ≥ 最高分 85%」的最后一档，
 *       否则取绝对分最高。</li>
 * </ol>
 */
public final class TrimScorer {

    /** 阈值：边际收益（价值分/万元）低于该值视为「不值再加钱」。 */
    public static final double MARGINAL_MIN = 0.05;
    /** 推荐档位的绝对分下限（相对最高分）。 */
    public static final double ABS_MIN_RATIO = 0.85;

    private TrimScorer() {
    }

    /**
     * 单指标。
     *
     * @param dimension      PRICE/RANGE/POWER/SPACE/ADAS/COMFORT
     * @param value          preNormalized=true 时为 0~1 分；否则为原始数值
     * @param higherBetter   数值越大越好（false=越小越好，如 0-100、油耗）
     * @param weight         维度内权重 0~1
     * @param preNormalized  枚举分（已归一）为 true，数值为 false
     */
    public record Metric(String dimension, double value, boolean higherBetter,
                         double weight, boolean preNormalized) {
    }

    public record TrimInput(Long versionId, String versionName, BigDecimal price,
                            Map<String, Metric> metrics) {
    }

    public record Result(List<FactModels.TrimRank> ranks, Long recommendedTrimId, String recommendation) {
    }

    public static Result score(List<TrimInput> inputs, VehicleProfile profile) {
        if (inputs == null || inputs.isEmpty()) {
            return new Result(List.of(), null, "");
        }
        int n = inputs.size();
        Set<String> dims = new LinkedHashSet<>();
        for (TrimInput t : inputs) {
            for (Metric m : t.metrics().values()) dims.add(m.dimension());
        }
        if (inputs.stream().anyMatch(t -> t.price() != null)) dims.add("PRICE");

        // 1) 逐维度计算得分
        Map<String, double[]> dimScores = new LinkedHashMap<>();
        Map<Long, List<String>> missingDims = new LinkedHashMap<>();
        for (String dim : dims) {
            double[] scores = "PRICE".equals(dim)
                    ? priceScores(inputs)
                    : metricDimScores(inputs, dim, missingDims);
            dimScores.put(dim, scores);
        }

        // 2) 方差为 0 的维度剔除（不改变排序，只影响绝对分）
        List<String> kept = new ArrayList<>();
        for (Map.Entry<String, double[]> e : dimScores.entrySet()) {
            double[] v = e.getValue();
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (double x : v) {
                min = Math.min(min, x);
                max = Math.max(max, x);
            }
            if (max - min > 1e-9) kept.add(e.getKey());
        }
        double weightSum = 0;
        for (String d : kept) weightSum += profile.weightOf(d);
        if (weightSum <= 0) kept = new ArrayList<>();   // 维度权重全为 0（未知维度）：退化为中性分

        // 3) 总分 + 明细
        double[] total = new double[n];
        List<List<FactModels.DimScore>> breakdown = new ArrayList<>();
        for (int i = 0; i < n; i++) breakdown.add(new ArrayList<>());
        for (int i = 0; i < n; i++) {
            double sum = 0;
            for (String d : kept) {
                double w = profile.weightOf(d);
                double s = dimScores.get(d)[i];
                double contribution = w * s / weightSum;
                sum += contribution;
                breakdown.get(i).add(new FactModels.DimScore(d, round(s), round(w), round(contribution)));
            }
            total[i] = kept.isEmpty() ? 0.5 : sum;
        }

        // 4) 排名（分数降序；同分按价格升序）
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> {
            int c = Double.compare(total[b], total[a]);
            if (c != 0) return c;
            return comparePrice(inputs.get(a).price(), inputs.get(b).price());
        });

        // 5) 边际收益（按价格升序）
        Integer[] byPrice = new Integer[n];
        for (int i = 0; i < n; i++) byPrice[i] = i;
        boolean priceKnown = inputs.stream().allMatch(t -> t.price() != null);
        if (priceKnown) {
            java.util.Arrays.sort(byPrice, Comparator.comparing(t -> inputs.get(t).price()));
        }
        double[] marginal = new double[n];
        java.util.Arrays.fill(marginal, Double.NaN);
        if (priceKnown && n > 1) {
            for (int k = 1; k < n; k++) {
                int cur = byPrice[k];
                int prev = byPrice[k - 1];
                double deltaPrice = inputs.get(cur).price().subtract(inputs.get(prev).price()).doubleValue();
                if (deltaPrice > 0) {
                    marginal[cur] = (total[cur] - total[prev]) / (deltaPrice / 10000.0);
                }
            }
        }

        // 6) 推荐
        int maxIdx = 0;
        for (int i = 1; i < n; i++) if (total[i] > total[maxIdx]) maxIdx = i;
        int rec = maxIdx;
        if (priceKnown) {
            for (int k = 1; k < n; k++) {
                int cur = byPrice[k];
                if (!Double.isNaN(marginal[cur])
                        && marginal[cur] >= MARGINAL_MIN
                        && total[cur] >= ABS_MIN_RATIO * total[maxIdx]) {
                    rec = cur;
                }
            }
        }

        List<FactModels.TrimRank> ranks = new ArrayList<>();
        for (int pos = 0; pos < n; pos++) {
            int i = order[pos];
            List<String> miss = missingDims.getOrDefault(inputs.get(i).versionId(), List.of());
            ranks.add(new FactModels.TrimRank(
                    inputs.get(i).versionId(), inputs.get(i).versionName(), round(total[i]), pos + 1,
                    Double.isNaN(marginal[i]) ? 0 : round(marginal[i]), breakdown.get(i), miss));
        }
        return new Result(ranks, inputs.get(rec).versionId(), recommendationText(inputs.get(rec), total[rec], total[maxIdx], marginal[rec]));
    }

    private static String recommendationText(TrimInput rec, double score, double max, double marginal) {
        StringBuilder sb = new StringBuilder();
        sb.append("推荐 ").append(rec.versionName())
          .append("：综合分 ").append(fmt(score)).append("（最高 ").append(fmt(max)).append("）");
        if (!Double.isNaN(marginal) && Math.abs(marginal) >= 0.005) {
            sb.append("；较上一档边际 ").append(marginal > 0 ? "+" : "").append(fmt(marginal)).append(" 分/万元");
        }
        return sb.toString();
    }

    private static double[] priceScores(List<TrimInput> inputs) {
        int n = inputs.size();
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (TrimInput t : inputs) {
            if (t.price() == null) continue;
            double p = t.price().doubleValue();
            min = Math.min(min, p);
            max = Math.max(max, p);
        }
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            BigDecimal p = inputs.get(i).price();
            if (p == null || max - min <= 1e-9) {
                out[i] = 0.5;
            } else {
                out[i] = (max - p.doubleValue()) / (max - min);
            }
        }
        return out;
    }

    private static double[] metricDimScores(List<TrimInput> inputs, String dim,
                                            Map<Long, List<String>> missingDims) {
        int n = inputs.size();
        double[] acc = new double[n];
        double[] weightSum = new double[n];
        Set<String> keys = new LinkedHashSet<>();
        for (TrimInput t : inputs) {
            for (Map.Entry<String, Metric> e : t.metrics().entrySet()) {
                if (dim.equals(e.getValue().dimension())) keys.add(e.getKey());
            }
        }
        for (String key : keys) {
            Metric[] ms = new Metric[n];
            int present = 0;
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                ms[i] = inputs.get(i).metrics().get(key);
                if (ms[i] != null) {
                    present++;
                    min = Math.min(min, ms[i].value());
                    max = Math.max(max, ms[i].value());
                }
            }
            if (present == 0) continue;
            double w = 0;
            for (Metric m : ms) if (m != null) { w = m.weight(); break; }
            if (w <= 0) continue;
            for (int i = 0; i < n; i++) {
                double s;
                Metric m = ms[i];
                if (m == null) {
                    s = 0.5;   // 缺失记中性，并标记
                } else if (m.preNormalized()) {
                    s = clamp(m.value());
                } else if (max - min <= 1e-9) {
                    continue;  // 该键无差异：不贡献（避免稀释其他键）
                } else {
                    s = (m.value() - min) / (max - min);
                    if (!m.higherBetter()) s = 1 - s;
                    s = clamp(s);
                }
                acc[i] += w * s;
                weightSum[i] += w;
            }
        }
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            if (weightSum[i] > 0) {
                out[i] = acc[i] / weightSum[i];
            } else {
                out[i] = 0.5;
                // 只有「该版本完全没有此维度指标」才算数据不足；指标存在但无差异不算
                boolean has = inputs.get(i).metrics().values().stream()
                        .anyMatch(m -> dim.equals(m.dimension()));
                if (!has) {
                    missingDims.computeIfAbsent(inputs.get(i).versionId(), k -> new ArrayList<>()).add(dim);
                }
            }
        }
        return out;
    }

    private static int comparePrice(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) return 0;
        if (a == null) return 1;
        if (b == null) return -1;
        return a.compareTo(b);
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }
}
