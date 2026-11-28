package com.sparkora.car.fact;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 事实卡渲染单测：结构、证据引用、截断。 */
class FactCardRendererTest {

    private static FactModels.FactCard card() {
        return new FactModels.FactCard(61L, "第三代唐EV", "王朝", "SUV", "家用 SUV/MPV", "2026-11-28",
                List.of(
                        new FactModels.TrimBrief(464L, "730KM后驱尊贵型", new BigDecimal("187900"),
                                "187,900起", "TRIM", "ACTIVE",
                                List.of(new FactModels.FactValue("CLTC纯电续驶里程", "CLTC纯电续驶里程",
                                        "730", "km", "NUMBER", 100L, null))),
                        new FactModels.TrimBrief(465L, "850KM后驱激光尊荣型", new BigDecimal("207900"),
                                "207,900起", "TRIM", "ACTIVE", List.of())),
                List.of(new FactModels.DiffLine("CLTC纯电续驶里程", "CLTC纯电续驶里程",
                        "730KM后驱尊贵型=730km；850KM后驱激光尊荣型=850km", 200L)),
                List.of(new FactModels.TrimRank(465L, "850KM后驱激光尊荣型", 0.63, 1, 0.10,
                        List.of(new FactModels.DimScore("RANGE", 1.0, 20, 0.23)), List.of())),
                "推荐 850KM后驱激光尊荣型：综合分 0.63（最高 0.63）",
                List.of("四驱线控选装包 不参与排名"));
    }

    @Test
    void rendersTrimsDiffsRanksAndEvidence() {
        String text = FactCardRenderer.render(card());
        assertTrue(text.contains("【事实卡】第三代唐EV"));
        assertTrue(text.contains("187900 元起"));
        assertTrue(text.contains("[fact:car_version:464]"));
        assertTrue(text.contains("【版本差异】"));
        assertTrue(text.contains("[fact:car_param_clean:200]"));
        assertTrue(text.contains("【性价比】"));
        assertTrue(text.contains("【推荐】"));
        assertTrue(text.contains("（注意：四驱线控选装包 不参与排名）"));
    }

    @Test
    void capsLength() {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 4000; i++) huge.append("这是一条很长的差异行，用于触发截断保护。");
        FactModels.FactCard big = new FactModels.FactCard(61L, "第三代唐EV", "王朝", "SUV",
                "家用 SUV/MPV", "2026-11-28", List.of(),
                List.of(new FactModels.DiffLine("k", "参数", huge.toString(), 1L)),
                List.of(), null, List.of());
        String text = FactCardRenderer.render(big);
        assertTrue(text.length() <= FactCardRenderer.MAX_CHARS + 40);
        assertTrue(text.contains("事实卡过长已截断"));
    }
}
