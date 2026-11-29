package com.sparkora.car.fact;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 车系内评分单测（纯函数）：唐EV 三档用例 + 边界。 */
class TrimScorerTest {

    private static TrimScorer.Metric num(String dim, double v, boolean higher, double w) {
        return new TrimScorer.Metric(dim, v, higher, w, false);
    }

    private static TrimScorer.Metric pre(String dim, double v, double w) {
        return new TrimScorer.Metric(dim, v, true, w, true);
    }

    private static Map<String, TrimScorer.Metric> metrics(double range, double battery, double accel,
                                                          double adas, double lidar, double city,
                                                          double drive, double comfort) {
        Map<String, TrimScorer.Metric> m = new LinkedHashMap<>();
        m.put("CLTC纯电续驶里程", num("RANGE", range, true, 1.0));
        m.put("电池电量", num("RANGE", battery, true, 0.8));
        m.put("0~100km/h加速时间", num("POWER", accel, false, 1.0));
        m.put("“天神之眼”辅助驾驶系统", pre("ADAS", adas, 1.0));
        m.put("激光雷达", num("ADAS", lidar, true, 1.0));
        m.put("城市领航辅助", pre("ADAS", city, 0.9));
        m.put("驱动型式", pre("POWER", drive, 0.8));
        m.put("云辇-A 智能空气车身控制系统", pre("COMFORT", comfort, 1.0));
        return m;
    }

    private static List<TrimScorer.TrimInput> tangEv() {
        return List.of(
                new TrimScorer.TrimInput(464L, "730KM后驱尊贵型", new BigDecimal("187900"),
                        metrics(730, 88.682, 6.4, 0.4, 0, 0, 0.6, 0)),
                new TrimScorer.TrimInput(465L, "850KM后驱激光尊荣型", new BigDecimal("207900"),
                        metrics(850, 105.792, 7.2, 0.8, 1, 1, 0.6, 0)),
                new TrimScorer.TrimInput(466L, "850KM后驱激光旗舰型", new BigDecimal("219900"),
                        metrics(850, 105.792, 7.2, 0.8, 1, 1, 1.0, 1)));
    }

    @Test
    void recommendsHighestScoringTrim() {
        TrimScorer.Result r = TrimScorer.score(tangEv(), VehicleProfile.FAMILY_SUV_MPV);
        assertEquals(3, r.ranks().size());
        // 11-29 决策：推荐 = 综合分最高（不再按「最后一档合格」沿价格上推）
        assertEquals(r.ranks().get(0).versionId(), r.recommendedTrimId());
        assertTrue(r.recommendation().contains(r.ranks().get(0).versionName()));
        assertTrue(r.recommendation().contains("全系最高"));

        // 边际收益仍照常计算：唐EV 旗舰相对尊荣的边际低于阈值
        FactModels.TrimRank flagship = r.ranks().stream()
                .filter(x -> x.versionId().equals(466L)).findFirst().orElseThrow();
        assertTrue(flagship.marginalPer10k() < TrimScorer.MARGINAL_MIN);
    }

    /**
     * 锯齿阶梯（两种电池交替定价）：更贵的版本边际为正（因为它的「上一价格档」是另一条更差的产品线），
     * 但分数不是最高 → 推荐必须落在最高分版本，而不是「最后一个合格的贵版本」。
     * 真实对照：汉DM-i 19.98 万雷达旗舰（分数第 4）vs 17.98 万尊贵（分数第 1）。
     */
    @Test
    void zigzagLadderRecommendsHighestScoreNotPriciestQualified() {
        List<TrimScorer.TrimInput> trims = List.of(
                new TrimScorer.TrimInput(1L, "245KM尊贵型", new BigDecimal("179800"),
                        metrics(245, 30, 7.5, 0.8, 0, 0, 0.6, 1)),
                new TrimScorer.TrimInput(2L, "125KM尊荣型", new BigDecimal("195800"),
                        metrics(125, 18, 9.0, 0.8, 0, 0, 0.6, 1)),
                new TrimScorer.TrimInput(3L, "245KM激光雷达旗舰型", new BigDecimal("199800"),
                        metrics(245, 30, 7.5, 0.8, 1, 1, 0.6, 1)));

        TrimScorer.Result r = TrimScorer.score(trims, VehicleProfile.FAMILY_SUV_MPV);

        assertEquals(1L, r.recommendedTrimId(), "推荐最高分版本，而不是更贵但分数更低的旗舰");
        assertTrue(r.recommendation().contains("245KM尊贵型"));
        FactModels.TrimRank flagship = r.ranks().stream()
                .filter(x -> x.versionId().equals(3L)).findFirst().orElseThrow();
        assertTrue(flagship.marginalPer10k() > TrimScorer.MARGINAL_MIN, "夹具本身要能复现旧规则误推");
        assertTrue(flagship.score() < r.ranks().get(0).score());
    }

    @Test
    void scoreTextUsesSamePrecisionAsRank() {
        // 卡片文案与排行同精度，避免「0.82 vs 0.825」被当成两个分数
        assertEquals("0.825", TrimScorer.fmtScore(0.825));
        assertEquals("0.66", TrimScorer.fmtScore(0.66));
        assertEquals("0.70", TrimScorer.fmtScore(0.7));
    }

    @Test
    void constantDimensionIsDropped() {
        TrimScorer.Result r = TrimScorer.score(tangEv(), VehicleProfile.FAMILY_SUV_MPV);
        // 夹具中没有 SPACE 指标 → 维度不该出现在 breakdown
        assertFalse(r.ranks().get(0).breakdown().stream().anyMatch(d -> "SPACE".equals(d.dimension())));
        // 权重归一后总分仍在 0~1
        for (FactModels.TrimRank rank : r.ranks()) {
            assertTrue(rank.score() >= 0 && rank.score() <= 1);
        }
    }

    @Test
    void singleTrimGetsNeutralScore() {
        TrimScorer.Result r = TrimScorer.score(List.of(tangEv().get(0)), VehicleProfile.FAMILY_SUV_MPV);
        assertEquals(1, r.ranks().size());
        assertEquals(464L, r.recommendedTrimId());
        assertEquals(0.5, r.ranks().get(0).score(), 1e-9);
    }

    @Test
    void missingMetricsFlagDimensions() {
        TrimScorer.TrimInput empty = new TrimScorer.TrimInput(1L, "空版本", null, Map.of());
        TrimScorer.Result r = TrimScorer.score(List.of(empty), VehicleProfile.FAMILY_SUV_MPV);
        assertNotNull(r.ranks());
        assertEquals(1, r.ranks().size());
    }
}
